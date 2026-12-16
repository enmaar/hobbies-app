package com.hobbies.tracker.cloud

import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The emailed sign-in link is only taken when this phone asked for it (LoginLink, D340 + closeout F01-F05). */
class LoginLinkTest {
    private val now = 1_800_000_000_000L
    private val waiting = CloudSession(pendingEmail = "me@example.com")

    // --- precheck and the request ---

    @Test fun requestedRecentlyAndSignedOutIsChecked() {
        assertNull(LoginLink.precheck(waiting, now - 60_000, now))
        assertNull(LoginLink.precheck(waiting, now - LoginLink.PENDING_MAX_MS, now))
    }

    @Test fun noRequestOnThisPhoneIsRefused() {
        assertEquals(LoginLink.NOT_REQUESTED, LoginLink.precheck(CloudSession(), 0L, now))
        assertEquals(LoginLink.NOT_REQUESTED, LoginLink.precheck(CloudSession(), now - 1_000, now))
    }

    @Test fun oldOrUndatedRequestIsRefused() {
        assertEquals(LoginLink.EXPIRED, LoginLink.precheck(waiting, now - LoginLink.PENDING_MAX_MS - 1, now))
        assertEquals(LoginLink.EXPIRED, LoginLink.precheck(waiting, 0L, now))
        assertEquals(LoginLink.EXPIRED, LoginLink.precheck(waiting, now + LoginLink.CLOCK_SLACK_MS + 1, now))
        assertNull(LoginLink.precheck(waiting, now + LoginLink.CLOCK_SLACK_MS, now))
    }

    @Test fun signedInPhoneNeverTakesALink() {
        val signedIn = CloudSession(userId = "u1", email = "me@example.com", refresh = "r", pendingEmail = "me@example.com")
        assertEquals(LoginLink.ALREADY_SIGNED_IN, LoginLink.precheck(signedIn, now - 1_000, now))
        assertEquals(LoginLink.ALREADY_SIGNED_IN, LoginLink.precheck(CloudSession(userId = "u1", pendingEmail = "x@y.z"), now, now))
    }

    @Test fun aRequestWithoutIdCountsAsTooOld() {
        // Saved by a build before the request id existed.
        assertEquals(LoginLink.EXPIRED, refused { LoginLink.refuseUnlessRequested(LoginLink.State(waiting, now - 1_000, ""), now) })
        assertEquals(LoginLink.Request("me@example.com", "id-1"), LoginLink.refuseUnlessRequested(LoginLink.State(waiting, now - 1_000, "id-1"), now))
    }

    @Test fun confirmedEmailMustMatchTheRequest() {
        assertTrue(LoginLink.sameEmail("me@example.com", "me@example.com"))
        assertTrue(LoginLink.sameEmail(" Me@Example.com", "me@example.COM "))
        assertFalse(LoginLink.sameEmail("me@example.com", "someone@example.com"))
        assertFalse(LoginLink.sameEmail("me@example.com", null))
        assertFalse(LoginLink.sameEmail("me@example.com", ""))
        assertFalse(LoginLink.sameEmail("", ""))
    }

    // --- F05: strict link parameters ---

    @Test fun linkParamsAreDecoded() {
        val p = LoginLink.params("access_token=a.b.c&refresh_token=r1&expires_in=3600&type=magiclink")!!
        assertEquals("r1", p["refresh_token"])
        assertEquals("Email link is invalid or has expired", LoginLink.params("error=x&error_description=Email+link+is+invalid+or+has+expired")!!["error_description"])
        assertEquals(emptyMap<String, String>(), LoginLink.params(null))
        assertEquals(emptyMap<String, String>(), LoginLink.params(""))
    }

    @Test fun damagedOrAmbiguousLinksAreRefusedWhole() {
        assertNull(LoginLink.params("refresh_token=%zz"))                 // bad escape
        assertEquals("", LoginLink.params("refresh_token=r1&sb")!!["sb"])   // a bare flag is an empty value, not damage
        assertNull(LoginLink.params("=v&refresh_token=r1"))               // empty name
        assertNull(LoginLink.params("refresh_token=r1&refresh_token=r2")) // two refresh tokens: never guessed between
        assertNull(LoginLink.params("refresh_token=r1&refresh%5Ftoken=r2")) // the same name, spelled encoded
        assertNull(LoginLink.params("refresh_token=r1&"))                 // a trailing empty part
    }

    // --- F02: strict server answer ---

    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject
    private val goodAnswer = """{"access_token":"a1","refresh_token":"r2","expires_in":3600,"user":{"id":"u-1","email":"me@example.com"}}"""

    @Test fun aCompleteServerAnswerIsAccepted() {
        assertEquals(LoginLink.Session("a1", "r2", "u-1", "me@example.com", 3600), LoginLink.session(json(goodAnswer)))
        // No email: accepted here, refused by the email check.
        assertEquals(null, LoginLink.session(json("""{"access_token":"a1","refresh_token":"r2","expires_in":3600,"user":{"id":"u-1"}}"""))!!.email)
    }

    @Test fun anIncompleteOrOddServerAnswerIsRefused() {
        val bad = listOf(
            """{"refresh_token":"r2","expires_in":3600,"user":{"id":"u-1"}}""",                      // no access token
            """{"access_token":" ","refresh_token":"r2","expires_in":3600,"user":{"id":"u-1"}}""",   // blank access token
            """{"access_token":"a1","expires_in":3600,"user":{"id":"u-1"}}""",                       // no refresh token
            """{"access_token":"a1","refresh_token":"","expires_in":3600,"user":{"id":"u-1"}}""",    // blank refresh token
            """{"access_token":"a1","refresh_token":null,"expires_in":3600,"user":{"id":"u-1"}}""",  // null refresh token
            """{"access_token":"a1","refresh_token":"r2","expires_in":3600}""",                      // no user
            """{"access_token":"a1","refresh_token":"r2","expires_in":3600,"user":{"email":"me@example.com"}}""", // no user id
            """{"access_token":"a1","refresh_token":"r2","expires_in":3600,"user":{"id":""}}""",     // blank user id
            """{"access_token":"a1","refresh_token":"r2","expires_in":3600,"user":{"id":42}}""",     // user id not text
            """{"access_token":"a1","refresh_token":"r2","user":{"id":"u-1"}}""",                    // no expiry
            """{"access_token":"a1","refresh_token":"r2","expires_in":"3600","user":{"id":"u-1"}}""", // expiry as text
            """{"access_token":"a1","refresh_token":"r2","expires_in":0,"user":{"id":"u-1"}}""",     // zero
            """{"access_token":"a1","refresh_token":"r2","expires_in":-5,"user":{"id":"u-1"}}""",    // negative
            """{"access_token":"a1","refresh_token":"r2","expires_in":3600.5,"user":{"id":"u-1"}}""", // not whole
            """{"access_token":"a1","refresh_token":"r2","expires_in":9223372036854775807,"user":{"id":"u-1"}}""", // overflow
            """{"access_token":"a1","refresh_token":"r2","expires_in":${LoginLink.MAX_EXPIRES_IN_S + 1},"user":{"id":"u-1"}}""",
        )
        bad.forEach { assertNull(it, LoginLink.session(json(it))) }
        assertNotNull(LoginLink.session(json("""{"access_token":"a1","refresh_token":"r2","expires_in":${LoginLink.MAX_EXPIRES_IN_S},"user":{"id":"u-1"}}""")))
    }

    // --- the whole link decision (LoginLink.take) with a fake store and a fake server ---

    private class Fake(var state: LoginLink.State, val answer: LoginLink.Session?) {
        var exchanges = 0
        var saved: Pair<LoginLink.Session, LoginLink.Request>? = null
        var onExchange: () -> Unit = {}
    }

    private val goodLink = "access_token=x.y.z&refresh_token=r1&expires_in=3600&type=magiclink"
    private fun answerFor(email: String?) = LoginLink.Session("a1", "r2", "u-1", email, 3600)

    private fun run(f: Fake, raw: String? = goodLink): String? = runBlocking {
        try {
            LoginLink.take(
                raw, { now }, { f.state },
                exchange = { f.exchanges++; f.onExchange(); f.answer ?: throw CloudError(LoginLink.GENERIC) },
                save = { s, r -> f.saved = s to r },
            )
            null
        } catch (e: CloudError) { e.message }
    }

    private fun requested(email: String = "me@example.com", at: Long = now - 60_000, id: String = "id-1") =
        LoginLink.State(CloudSession(pendingEmail = email), at, id)

    @Test fun requestedLinkForTheSameEmailIsSaved() {
        val f = Fake(requested(), answerFor("ME@example.com"))
        assertNull(run(f))
        assertEquals(1, f.exchanges)
        assertEquals(answerFor("ME@example.com") to LoginLink.Request("me@example.com", "id-1"), f.saved)
    }

    @Test fun theServersRealLinkShapeIsTaken() {
        // The fragment the sign-in server sends today (with its `sb=` marker), and with a bare `sb` flag.
        for (raw in listOf(
            "access_token=a.b.c&expires_at=1800003600&expires_in=3600&refresh_token=r1&sb=&token_type=bearer&type=magiclink",
            "access_token=a.b.c&expires_at=1800003600&expires_in=3600&refresh_token=r1&sb&token_type=bearer&type=magiclink",
        )) {
            val f = Fake(requested(), answerFor("me@example.com"))
            assertNull(raw, run(f, raw)); assertNotNull(f.saved)
        }
    }

    @Test fun unrequestedExpiredOrSignedInNeverReachTheServer() {
        for ((state, why) in listOf(
            LoginLink.State(CloudSession(), 0L, "") to LoginLink.NOT_REQUESTED,
            requested(at = now - LoginLink.PENDING_MAX_MS - 1) to LoginLink.EXPIRED,
            requested(id = "") to LoginLink.EXPIRED,
            LoginLink.State(CloudSession(userId = "u1", refresh = "r", pendingEmail = "me@example.com"), now, "id-1") to LoginLink.ALREADY_SIGNED_IN,
        )) {
            val f = Fake(state, answerFor("me@example.com"))
            assertEquals(why, run(f))
            assertEquals(0, f.exchanges); assertNull(f.saved)
        }
    }

    @Test fun linkForAnotherAccountIsRefusedAfterTheServerSaysWho() {
        val f = Fake(requested(), answerFor("someone-else@example.com"))
        assertEquals(LoginLink.OTHER_ACCOUNT, run(f))
        assertEquals(1, f.exchanges); assertNull(f.saved)
        val g = Fake(requested(), answerFor(null))
        assertEquals(LoginLink.OTHER_ACCOUNT, run(g)); assertNull(g.saved)
    }

    @Test fun aNewOrCancelledRequestDuringTheExchangeWins() {
        // F01: cancelled and asked again for the SAME email while the server answers: a new request, so the old link is refused.
        val same = Fake(requested(), answerFor("me@example.com"))
        same.onExchange = { same.state = requested(at = now, id = "id-2") }
        assertEquals(LoginLink.REPLACED, run(same)); assertNull(same.saved)
        // Switched to another email.
        val other = Fake(requested(), answerFor("me@example.com"))
        other.onExchange = { other.state = requested(email = "other@example.com", at = now, id = "id-2") }
        assertEquals(LoginLink.REPLACED, run(other)); assertNull(other.saved)
        // Cancelled.
        val gone = Fake(requested(), answerFor("me@example.com"))
        gone.onExchange = { gone.state = LoginLink.State(CloudSession(), 0L, "") }
        assertEquals(LoginLink.NOT_REQUESTED, run(gone)); assertNull(gone.saved)
    }

    @Test fun linkErrorsShowAFixedTextOnlyWhenRequested() {
        val err = "error=access_denied&error_description=Any+text+a+page+chose"
        assertEquals(LoginLink.NOT_REQUESTED, run(Fake(LoginLink.State(CloudSession(), 0L, ""), null), err))
        val f = Fake(requested(), answerFor("me@example.com"))
        assertEquals(LoginLink.LINK_FAILED, run(f, err))
        for (key in listOf("error", "error_description", "error_code")) assertEquals(key, LoginLink.LINK_FAILED, run(f, "$goodLink&$key=x"))
        assertEquals(LoginLink.INCOMPLETE, run(f, "access_token=x.y.z"))
        assertEquals(LoginLink.INCOMPLETE, run(f, "refresh_token="))
        assertEquals(LoginLink.INCOMPLETE, run(f, null))
        assertEquals(0, f.exchanges); assertNull(f.saved)
    }

    @Test fun damagedLinksNeverReachTheServer() {
        val f = Fake(requested(), answerFor("me@example.com"))
        assertEquals(LoginLink.MALFORMED, run(f, "refresh_token=r1&refresh_token=r2"))
        assertEquals(LoginLink.MALFORMED, run(f, "refresh_token=%zz"))
        assertEquals(LoginLink.MALFORMED, run(f, "$goodLink&&type=x"))
        assertEquals(0, f.exchanges); assertNull(f.saved)
        // Unrequested damaged link: still the request refusal first.
        assertEquals(LoginLink.NOT_REQUESTED, run(Fake(LoginLink.State(CloudSession(), 0L, ""), null), "refresh_token=%zz"))
    }

    @Test fun serverFailureSavesNothing() {
        val f = Fake(requested(), null)
        assertEquals(LoginLink.GENERIC, run(f))
        assertEquals(1, f.exchanges); assertNull(f.saved)
    }

    @Test fun theStoreWriteChecksTheSameRequestOnceMore() {
        val req = LoginLink.Request("me@example.com", "id-1")
        LoginLink.mayStore(requested(), now, req)
        // F01: same email, new request (cancel + send again) at the last moment: refused.
        assertEquals(LoginLink.REPLACED, refused { LoginLink.mayStore(requested(at = now, id = "id-2"), now, req) })
        assertEquals(LoginLink.REPLACED, refused { LoginLink.mayStore(requested(email = "other@example.com", id = "id-1"), now, req) })
        assertEquals(LoginLink.NOT_REQUESTED, refused { LoginLink.mayStore(LoginLink.State(CloudSession(), 0L, ""), now, req) })
        val signedIn = LoginLink.State(CloudSession(userId = "u1", refresh = "r", pendingEmail = "me@example.com"), now, "id-1")
        assertEquals(LoginLink.ALREADY_SIGNED_IN, refused { LoginLink.mayStore(signedIn, now, req) })
    }

    // --- F04: what reaches the error log ---

    @Test fun unexpectedErrorsReachTheLogWithoutTheirWording() {
        val secretish = "plain-refresh-value-123"
        val e = IllegalArgumentException("Unexpected JSON near '{\"refresh_token\":\"$secretish\"' body me@example.com", RuntimeException(secretish))
        val logged = LoginLink.forLog(e)
        assertNull(logged.cause)
        assertEquals("sign-in link failed: IllegalArgumentException", logged.message)
        val entry = CrashLog.entryText("t", "signin-link", logged.stackTraceToString())
        assertFalse(entry.contains(secretish)); assertFalse(entry.contains("example.com"))
    }

    @Test fun refusalCodesAreFixedWords() {
        assertEquals("NOT_REQUESTED", LoginLink.code(LoginLink.NOT_REQUESTED))
        assertEquals("REPLACED", LoginLink.code(LoginLink.REPLACED))
        assertEquals("OTHER", LoginLink.code("anything else"))
    }

    @Test fun eachBuildOnlyAnswersItsOwnScheme() {
        assertEquals("hobbies-test", BuildConfig.LOGIN_SCHEME)
        assertFalse(CloudConfig.isSetUp)
    }

    private fun refused(block: () -> Unit): String? = try { block(); null } catch (e: CloudError) { e.message }
}

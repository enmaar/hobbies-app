package com.hobbies.tracker.cloud

import com.hobbies.tracker.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlinx.coroutines.runBlocking

/** The emailed sign-in link is only taken when this phone asked for it (LoginLink). */
class LoginLinkTest {
    private val now = 1_800_000_000_000L
    private val waiting = CloudSession(pendingEmail = "me@example.com")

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
        // A request saved by an older build has no time.
        assertEquals(LoginLink.EXPIRED, LoginLink.precheck(waiting, 0L, now))
        // A request time far in the future (clock moved) is not trusted either.
        assertEquals(LoginLink.EXPIRED, LoginLink.precheck(waiting, now + LoginLink.CLOCK_SLACK_MS + 1, now))
        assertNull(LoginLink.precheck(waiting, now + LoginLink.CLOCK_SLACK_MS, now))
    }

    @Test fun signedInPhoneNeverTakesALink() {
        val signedIn = CloudSession(userId = "u1", email = "me@example.com", refresh = "r", pendingEmail = "me@example.com")
        assertEquals(LoginLink.ALREADY_SIGNED_IN, LoginLink.precheck(signedIn, now - 1_000, now))
        // Half a session (user id without refresh) still counts as signed in.
        assertEquals(LoginLink.ALREADY_SIGNED_IN, LoginLink.precheck(CloudSession(userId = "u1", pendingEmail = "x@y.z"), now, now))
    }

    @Test fun confirmedEmailMustMatchTheRequest() {
        assertTrue(LoginLink.sameEmail("me@example.com", "me@example.com"))
        assertTrue(LoginLink.sameEmail(" Me@Example.com", "me@example.COM "))
        assertFalse(LoginLink.sameEmail("me@example.com", "someone@example.com"))
        assertFalse(LoginLink.sameEmail("me@example.com", null))
        assertFalse(LoginLink.sameEmail("me@example.com", ""))
        assertFalse(LoginLink.sameEmail("", ""))
    }

    @Test fun linkParamsAreDecodedAndBadPartsSkipped() {
        val p = LoginLink.params("access_token=a.b.c&refresh_token=r1&expires_in=3600&type=magiclink")
        assertEquals("r1", p["refresh_token"])
        assertEquals("3600", p["expires_in"])
        assertEquals("Email link is invalid or has expired", LoginLink.params("error=x&error_description=Email+link+is+invalid+or+has+expired")["error_description"])
        val bad = LoginLink.params("refresh_token=%zz&=v&novalue&ok=1")
        assertNull(bad["refresh_token"])
        assertEquals(mapOf("ok" to "1"), bad)
        assertTrue(LoginLink.params(null).isEmpty())
    }

    @Test fun eachBuildOnlyAnswersItsOwnScheme() {
        // Unit tests run on Hobbies Test: its links use its own scheme, and it has no online profile to sign in to.
        assertEquals("hobbies-test", BuildConfig.LOGIN_SCHEME)
        assertFalse(CloudConfig.isSetUp)
    }

    // --- The whole link decision (LoginLink.take) with a fake store and a fake server. ---

    private class Fake(var state: LoginLink.State, val serverEmail: String?) {
        var exchanges = 0
        var saved: Pair<String, String>? = null
        var onExchange: () -> Unit = {}
    }

    private val goodLink = mapOf("access_token" to "x.y.z", "refresh_token" to "r1", "expires_in" to "3600")

    private fun run(f: Fake, params: Map<String, String> = goodLink): String? = runBlocking {
        try {
            LoginLink.take(
                params, { now }, { f.state },
                exchange = { refresh -> f.exchanges++; f.onExchange(); "answer-for-$refresh" to f.serverEmail },
                save = { a, expected -> f.saved = a to expected },
            )
            null
        } catch (e: CloudError) { e.message }
    }

    private fun requested(email: String = "me@example.com", at: Long = now - 60_000) =
        LoginLink.State(CloudSession(pendingEmail = email), at)

    @Test fun requestedLinkForTheSameEmailIsSaved() {
        val f = Fake(requested(), "ME@example.com")
        assertNull(run(f))
        assertEquals(1, f.exchanges)
        assertEquals("answer-for-r1" to "me@example.com", f.saved)
    }

    @Test fun unrequestedLinkNeverReachesTheServer() {
        val f = Fake(LoginLink.State(CloudSession(), 0L), "someone-else@example.com")
        assertEquals(LoginLink.NOT_REQUESTED, run(f))
        assertEquals(0, f.exchanges); assertNull(f.saved)
    }

    @Test fun expiredRequestNeverReachesTheServer() {
        val f = Fake(requested(at = now - LoginLink.PENDING_MAX_MS - 1), "me@example.com")
        assertEquals(LoginLink.EXPIRED, run(f))
        assertEquals(0, f.exchanges); assertNull(f.saved)
    }

    @Test fun signedInPhoneNeverReachesTheServer() {
        val f = Fake(LoginLink.State(CloudSession(userId = "u1", refresh = "r", pendingEmail = "me@example.com"), now), "me@example.com")
        assertEquals(LoginLink.ALREADY_SIGNED_IN, run(f))
        assertEquals(0, f.exchanges); assertNull(f.saved)
    }

    @Test fun linkForAnotherAccountIsRefusedAfterTheServerSaysWho() {
        val f = Fake(requested(), "someone@example.com")
        assertEquals(LoginLink.OTHER_ACCOUNT, run(f))
        assertEquals(1, f.exchanges); assertNull(f.saved)
        // No email in the server's answer is refused too.
        val g = Fake(requested(), null)
        assertEquals(LoginLink.OTHER_ACCOUNT, run(g)); assertNull(g.saved)
    }

    @Test fun changeOfMindDuringTheExchangeIsRespected() {
        // The owner switches to another email while the server answers: the first link no longer fits.
        val f = Fake(requested(), "me@example.com")
        f.onExchange = { f.state = requested(email = "other@example.com", at = now) }
        assertEquals(LoginLink.OTHER_ACCOUNT, run(f)); assertNull(f.saved)
        // The owner cancels while the server answers.
        val g = Fake(requested(), "me@example.com")
        g.onExchange = { g.state = LoginLink.State(CloudSession(), 0L) }
        assertEquals(LoginLink.NOT_REQUESTED, run(g)); assertNull(g.saved)
    }

    @Test fun linkErrorsShowAFixedTextOnlyWhenRequested() {
        val err = mapOf("error" to "access_denied", "error_description" to "Any text a page chose")
        // Not requested: the link can't choose what the app says.
        assertEquals(LoginLink.NOT_REQUESTED, run(Fake(LoginLink.State(CloudSession(), 0L), null), err))
        // Requested: a fixed text, never the link's own wording.
        val f = Fake(requested(), "me@example.com")
        assertEquals(LoginLink.LINK_FAILED, run(f, err))
        assertEquals(0, f.exchanges)
        assertEquals(LoginLink.INCOMPLETE, run(f, mapOf("access_token" to "x.y.z")))
        assertEquals(LoginLink.INCOMPLETE, run(f, mapOf("refresh_token" to "")))
        assertEquals(0, f.exchanges); assertNull(f.saved)
    }

    @Test fun serverFailureSavesNothing() {
        val f = Fake(requested(), "me@example.com")
        val msg = runBlocking {
            try {
                LoginLink.take(goodLink, { now }, { f.state }, exchange = { throw CloudError(LoginLink.LINK_FAILED) }, save = { _: String, _ -> fail("must not save") })
                null
            } catch (e: CloudError) { e.message }
        }
        assertEquals(LoginLink.LINK_FAILED, msg)
    }

    @Test fun anyOneErrorKeyIsEnough() {
        for (key in listOf("error", "error_description", "error_code")) {
            val f = Fake(requested(), "me@example.com")
            assertEquals(key, LoginLink.LINK_FAILED, run(f, goodLink + (key to "x")))
            assertEquals(0, f.exchanges); assertNull(f.saved)
        }
    }

    @Test fun theStoreWriteChecksOnceMore() {
        // Still waiting for the same email, recently, signed out: allowed.
        LoginLink.mayStore(requested(), now, "me@example.com")
        // Cancelled, switched email, or signed in at the last moment: refused (the write then changes nothing).
        assertEquals(LoginLink.NOT_REQUESTED, refused { LoginLink.mayStore(LoginLink.State(CloudSession(), 0L), now, "me@example.com") })
        assertEquals(LoginLink.OTHER_ACCOUNT, refused { LoginLink.mayStore(requested(email = "other@example.com"), now, "me@example.com") })
        val signedIn = LoginLink.State(CloudSession(userId = "u1", refresh = "r", pendingEmail = "me@example.com"), now)
        assertEquals(LoginLink.ALREADY_SIGNED_IN, refused { LoginLink.mayStore(signedIn, now, "me@example.com") })
    }

    private fun refused(block: () -> Unit): String? = try { block(); null } catch (e: CloudError) { e.message }
}

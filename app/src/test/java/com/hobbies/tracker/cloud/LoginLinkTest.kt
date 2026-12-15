package com.hobbies.tracker.cloud

import com.hobbies.tracker.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}

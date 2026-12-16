package com.hobbies.tracker.system

import com.hobbies.tracker.cloud.StatusParts
import com.hobbies.tracker.sync.HttpError
import com.hobbies.tracker.sync.Psn
import com.hobbies.tracker.sync.PsnSignInError
import com.hobbies.tracker.sync.Sync
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7-09 PRIV-3 rest (sync problem texts, status upload) and PRIV-6 (crash log keeps where, not what), with the P7-09c
 * ChatGPT fixes F01-F05. Behavioural tests on made-up values only.
 */
class P709SyncTextsTest {
    private val key = "ABCDEF0123456789ABCDEF0123456789"
    private val provider = "MADEUP_PROVIDER_VALUE"

    // ---------------------------------------------------------------- F01: PlayStation and background sync wording

    @Test fun psnReasonFromTheProviderNeverShows() {
        val e = PsnSignInError("Sony said \"$provider\"")
        assertFalse(Psn.checkText(e).contains(provider))
        assertEquals("Didn't work: sign-in not accepted", Psn.checkText(e))
        assertFalse(Sync.friendly("psn", e).contains(provider))
    }

    @Test fun psnOwnReasonsStay() {
        assertEquals("Didn't work: code no longer valid", Psn.checkText(PsnSignInError("code no longer valid")))
        assertEquals("Didn't work: Sony refused the sign-in (HTTP 400)", Psn.checkText(PsnSignInError("Sony refused the sign-in (HTTP 400)")))
        assertEquals("Didn't work: Sony didn't accept the code", Psn.checkText(PsnSignInError("Sony didn't accept the code")))
        assertEquals("PlayStation sign-in failed: no code saved. Paste a fresh code in Settings › Connected apps.", Sync.friendly("psn", PsnSignInError("no code saved")))
    }

    @Test fun psnCheckEveryBranchIsFixedWording() {
        assertEquals("No internet right now", Psn.checkText(java.net.UnknownHostException(provider)))
        assertEquals("Didn't work (HTTP 503). Try again later.", Psn.checkText(HttpError(503, provider)))
        assertEquals("Didn't work. Try again later.", Psn.checkText(IllegalStateException("$provider https://x.invalid/?key=$key")))
    }

    @Test fun backgroundSyncUnknownErrorShowsOnlyItsType() {
        val e = RuntimeException("Failed to connect to https://api.example.invalid/v1/?key=$key&steamid=1 $provider")
        val t = Sync.friendly("steam", e)
        assertFalse(t.contains(key))
        assertFalse(t.contains(provider))
        assertEquals("Something went wrong (RuntimeException). Try Sync now again later.", t)
    }

    @Test fun friendlyKnownTextsStay() {
        assertEquals("No internet right now.", Sync.friendly("rawg", java.net.UnknownHostException("x")))
        assertEquals("Not found. Check the user name or ID.", Sync.friendly("anilist", HttpError(404, provider)))
    }

    @Test fun ownSetupHintsStillShow() {
        assertEquals("Your Trakt profile is private. On trakt.tv: Settings › Privacy › turn off Private.",
            Sync.friendly("trakt", com.hobbies.tracker.sync.SyncHint("Your Trakt profile is private. On trakt.tv: Settings › Privacy › turn off Private.")))
        assertEquals("The service answered with an error (HTTP 503). Try Sync now again later.", Sync.friendly("rawg", HttpError(503, provider)))
    }

    @Test fun aHintWithOtherWordingFallsBackToTheGenericText() {
        val t = Sync.friendly("trakt", com.hobbies.tracker.sync.SyncHint("$provider says no"))
        assertFalse(t.contains(provider))
        assertEquals("Something went wrong (SyncHint). Try Sync now again later.", t)
    }

    @Test fun loneCarriageReturnCannotPoseAsAFrame() {
        val t = CrashLog.trim(CrashLog.traceOf(IllegalStateException("one\r\tat fake.Frame.x(F.kt:1)")))
        assertFalse(t.lines().any { it.startsWith("\tat fake.Frame") })
    }

    // ---------------------------------------------------------------- F03 / F05: read boundary and phone status

    @Test fun oldStatusLinesAreSafeInTheUploadedJson() {
        val old = mapOf(
            "steam" to "12:00|⚠️ GET https://x.invalid/?key=$key",
            "trakt" to "12:00|⚠️ bad answer\nJSON input: [{\"title\":\"MADEUP-OLD-TITLE\"}]",
            "anilist" to "12:00|✓ 3 updated",
        )
        val json = Json.parseToJsonElement(StatusParts.lastLinkSync(old).toString()).jsonObject
        assertEquals(setOf("steam", "trakt", "anilist"), json.keys)
        assertFalse(json.toString().contains(key))
        assertFalse(json.toString().contains("MADEUP-OLD-TITLE"))
        assertEquals("12:00|✓ 3 updated", json.getValue("anilist").jsonPrimitive.content)
    }

    @Test fun readBoundaryHidesAndCuts() {
        val m = Redact.lines(mapOf("psn" to "12:00|⚠️ PlayStation sign-in failed: x madeup.person@example.invalid"))
        assertFalse(m.getValue("psn").contains("madeup.person"))
    }

    // ---------------------------------------------------------------- F02: crash log from the Throwable

    @Test fun fakeCausedByInsideQuotedInputDoesNotEndTheCut() {
        val e = IllegalArgumentException("Unexpected JSON token at offset 3 at path: \$.a\nJSON input: {\"a\":\"X\nCaused by: fake\n MADEUP-AFTER-1\"}")
        val t = CrashLog.traceOf(e)
        assertFalse(t.contains("MADEUP-AFTER-1"))
        assertFalse(t.contains("Caused by: fake"))
        assertTrue(t.contains("at path: \$.a"))
        assertTrue(t.contains("\tat com.hobbies.tracker.system.P709SyncTextsTest."))  // the real frames stay
    }

    @Test fun fakeFrameInsideQuotedInputDoesNotEndTheCut() {
        val e = IllegalStateException("bad\nJSON input: {\"a\":\"X\n\tat fake.Frame.x(F.kt:1)\n MADEUP-AFTER-2\"}")
        val t = CrashLog.entryText("2026 · v1", "library", CrashLog.traceOf(e))
        assertFalse(t.contains("MADEUP-AFTER-2"))
        assertFalse(t.contains("fake.Frame"))
        assertTrue(t.contains("P709SyncTextsTest"))
    }

    @Test fun fakeMoreLineInsideQuotedInputDoesNotEndTheCut() {
        val cause = IllegalStateException("JSON input: [\"X\n\t... 3 more\n MADEUP-AFTER-3\"]")
        val t = CrashLog.traceOf(RuntimeException("outer", cause))
        assertFalse(t.contains("MADEUP-AFTER-3"))
        assertTrue(t.contains("Caused by: java.lang.IllegalStateException: ‹quoted input cut›"))
    }

    @Test fun oldFlattenedFileFailsClosedFromTheQuoteOn() {
        val old = "2026 · v1 · library\nx.JsonDecodingException: bad\nJSON input: {\"a\":\"X\n\tat fake.F.x(F.kt:1)\nCaused by: y\n MADEUP-OLD\"}\n\tat a.b.C.d(C.kt:1)"
        val t = CrashLog.trim(Redact.text(old))
        assertFalse(t.contains("MADEUP-OLD"))
        assertTrue(t.endsWith("‹quoted input cut›"))
        assertTrue(t.startsWith("2026 · v1 · library\nx.JsonDecodingException: bad"))
    }

    @Test fun messageCannotPoseAsAFrame() {
        val t = CrashLog.traceOf(IllegalStateException("line one\n\tat fake.Frame.x(F.kt:1)"))
        assertFalse(t.lines().any { it.startsWith("\tat fake.Frame") })
    }

    @Test fun privateMarkerStillDecidedOnTheFullTrace() {
        val t = CrashLog.entryText("2026 · v1", "home", "java.lang.X: y", raw = "at com.hobbies.tracker.privatebox.BoxEngine.read")
        assertTrue(t.contains("BOX-CRASH"))
    }

    // Hide first, then cut: a secret straddling the cut is still hidden whole.
    @Test fun aSecretAcrossTheCutIsStillHidden() {
        val pad = "x".repeat(236)  // the secret starts at index 288; the cut keeps 299 characters
        val quoted = CrashLog.entryText("2026 · v1", "cloud", "java.lang.IllegalStateException: $pad{\"refresh_token\": \"MADEUPSECRET0123456789\"}")
        assertFalse(quoted.contains("MADEUPS"))
        assertTrue(quoted.contains(Redact.HIDDEN))
        val mail = CrashLog.entryText("2026 · v1", "cloud", "java.lang.IllegalStateException: ${"y".repeat(255)} madeup.person@example.invalid")  // starts at column 290
        assertFalse(mail.contains("madeup.per"))
    }

    // ---------------------------------------------------------------- F04: line length

    @Test fun longLinesAreExactly300WithTheEllipsis() {
        val t = CrashLog.trim("java.lang.IllegalStateException: " + "x".repeat(2000) + "\n\tat a.b.C.d(C.kt:1)")
        val first = t.lines().first()
        assertEquals(300, first.length)
        assertTrue(first.endsWith("…"))
        assertEquals(300, CrashLog.trim("z".repeat(300)).length)  // exactly 300 stays whole
        assertEquals("z".repeat(300), CrashLog.trim("z".repeat(300)))
        assertTrue(t.endsWith("at a.b.C.d(C.kt:1)"))
    }

    @Test fun ordinaryTracesAreUnchanged() {
        val trace = "java.lang.NullPointerException\n\tat a.b.C.d(C.kt:1)\nCaused by: java.io.IOException: x\n\t... 3 more"
        assertEquals(trace, CrashLog.trim(trace))
    }
}

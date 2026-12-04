package com.hobbies.tracker.system

import com.hobbies.tracker.data.SecretMove
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** B05a: keys, tokens and e-mail addresses never reach the crash/error text that Settings shows and the status sends. */
class RedactTest {
    private fun hidden(input: String, vararg secrets: String) {
        val out = Redact.text(input)
        secrets.forEach { assertFalse("'$it' still in: $out", it in out) }
        assertTrue(out, Redact.HIDDEN in out || "‹e-mail hidden›" in out)
    }

    @Test fun keysInWebAddresses() {
        hidden("java.io.FileNotFoundException: https://api.rawg.io/api/games?key=abcd1234SECRET&search=zelda&page_size=6", "abcd1234SECRET")
        hidden("GET https://api.steampowered.com/IPlayerService/GetOwnedGames/v1/?key=STEAMKEY99&steamid=1", "STEAMKEY99")
        hidden("POST body grant_type=refresh_token&refresh_token=rt-123456&client_secret=cs-987", "rt-123456", "cs-987")
        hidden("npsso=NPSSO-TOKEN-VALUE was rejected", "NPSSO-TOKEN-VALUE")
    }

    @Test fun keysInJsonAndHeaders() {
        hidden("""{"access_token":"at-SECRET-1","refresh_token":"rt-SECRET-2","expires_in":3600}""", "at-SECRET-1", "rt-SECRET-2")
        hidden("Authorization: Bearer abcdefghijklmnop.qrstu", "abcdefghijklmnop")
        hidden("token eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U in error",
            "eyJhbGciOiJIUzI1NiJ9")
        hidden("https://x.supabase.co/functions/v1/hobbies-mcp/AbCdEfGhIjKlMnOpQrStUvWx", "AbCdEfGhIjKlMnOpQrStUvWx")
        hidden("Sign-in failed for someone@example.com", "someone@example.com")
    }

    @Test fun ordinaryStackTracesStayReadable() {
        val trace = "2026-12-01 10:00:00 · v1.0.140 · cloud sync\njava.net.SocketTimeoutException: timeout\n\tat com.hobbies.tracker.cloud.HttpRemote.call(HttpRemote.kt:42)\n\tat kotlinx.coroutines.DispatchedTask.run(DispatchedTask.kt:108)"
        assertEquals(trace, Redact.text(trace))
        assertEquals("HTTP 404 for https://api.tvmaze.com/search/shows?q=the%20boys", Redact.text("HTTP 404 for https://api.tvmaze.com/search/shows?q=the%20boys"))
    }

    @Test fun rawgKeyMovesOutOfTheBackedUpSettingsOnce() {
        // Old key, nothing in the secrets yet: moved, and removed from the settings.
        assertEquals(SecretMove.Plan("old-key", true), SecretMove.plan(" old-key ", ""))
        // A key already in the secrets wins; the old copy is only removed.
        assertEquals(SecretMove.Plan(null, true), SecretMove.plan("old-key", "new-key"))
        // Nothing saved: nothing to do (every later start).
        assertEquals(SecretMove.Plan(null, false), SecretMove.plan(null, "new-key"))
        assertEquals(SecretMove.Plan(null, false), SecretMove.plan(null, ""))
        // An empty leftover is cleaned up.
        assertEquals(SecretMove.Plan(null, true), SecretMove.plan("", ""))
    }

    // B11 (carry-forward from B05a): credentials in the part of a web address after '#' (the fragment).
    @Test fun credentialsInUrlFragments() {
        hidden("Sign-in failed: hobbies://login#access_token=AT-FRAG-111&expires_in=3600&refresh_token=RT-FRAG-222&token_type=bearer&type=magiclink",
            "AT-FRAG-111", "RT-FRAG-222")
        hidden("https://hobby-tracker.pages.dev/#access_token=eyJhbGciOi-not-a-jwt-AT333&refresh_token=RT444", "not-a-jwt-AT333", "RT444")
        hidden("https://example.com/cb#code=AUTHCODE-555&state=xyz", "AUTHCODE-555")
        hidden("https://example.com/cb#provider_token=PT-666&provider_refresh_token=PRT-777", "PT-666", "PRT-777")
        hidden("https://example.com/cb#token_hash=TH-888&type=recovery", "TH-888")
        hidden("https://example.com/cb?state=1#authorization_code=AC-999", "AC-999")
        hidden("https://example.com/cb#auth_code=AC-000", "AC-000")
    }

    @Test fun credentialsInEncodedFragments() {
        hidden("redirect_to=hobbies%3A%2F%2Flogin%23access_token%3DENC-AT-1%26refresh_token%3DENC-RT-2%26type%3Dmagiclink",
            "ENC-AT-1", "ENC-RT-2")
        hidden("next=https%3A%2F%2Fx.dev%2Fcb%3Fcode%3DENC-CODE-3", "ENC-CODE-3")
    }

    @Test fun fragmentsWithoutCredentialsStayReadable() {
        val keep = listOf(
            "https://hobby-tracker.pages.dev/#/library?moment=CAR",
            "https://example.com/cb#error=access_denied&error_description=Email+link+is+invalid+or+has+expired",
            "Steps: see issue #12 and section #intro",
            "hobbies://login#type=magiclink&expires_in=3600",
        )
        keep.forEach { assertEquals(it, Redact.text(it)) }
        // Only the credential is hidden; the rest of the address stays useful for fixing the problem.
        assertEquals("hobbies://login#access_token=${Redact.HIDDEN}&expires_in=3600&type=magiclink",
            Redact.text("hobbies://login#access_token=SECRET&expires_in=3600&type=magiclink"))
    }

    // B11 review fix 1: encoded credentials whose value itself holds percent escapes.
    @Test fun encodedValuesWithPercentEscapes() {
        hidden("redirect_to=hobbies%3A%2F%2Flogin%23access_token%3DAB%2BCD%2FEF%3D%3D%26type%3Dmagiclink", "AB%2BCD")
        hidden("next=https%3A%2F%2Fx.dev%2Fcb%3Fcode%3Dc0de%2D99%25x%26state%3D1", "c0de%2D99")
        // Encoded twice (an address inside an address inside an address).
        hidden("u=a%253Fx%253D1%2526refresh_token%253DRT%252BSECRET%252F7%2526type%253Drecovery", "RT%252BSECRET", "SECRET%252F7")
        // Raw fragment with escapes in the value: the whole value goes, the next pair stays.
        assertEquals("hobbies://login#access_token=${Redact.HIDDEN}&type=magiclink", Redact.text("hobbies://login#access_token=ab%2Bcd%3D%3D&type=magiclink"))
    }

    @Test fun encodedTextAfterTheCredentialStaysReadable() {
        assertEquals("r=x%23access_token%3D${Redact.HIDDEN}%26error_description%3DLink%2520expired",
            Redact.text("r=x%23access_token%3DAT%2B1%26error_description%3DLink%2520expired"))
        assertEquals("r=x%2523code%253D${Redact.HIDDEN}%2526type%253Drecovery",
            Redact.text("r=x%2523code%253DC%252B2%2526type%253Drecovery"))
        val keep = "redirect_to=https%3A%2F%2Fhobby-tracker.pages.dev%2F%23%2Flibrary%3Fmoment%3DCAR%26error%3Daccess_denied"
        assertEquals(keep, Redact.text(keep))
    }
}


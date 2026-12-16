package com.hobbies.tracker.system

/**
 * B05a: hides keys, tokens, passwords and e-mail addresses in text that leaves the phone's private storage
 * (the last crash / last error, which Settings shows and the phone status sends to the online profile).
 * Error texts can contain a whole web address, and some services take their key in the address (`?key=…`).
 */
object Redact {
    const val HIDDEN = "‹hidden›"

    /** Names whose value is a credential: keys, sign-in tokens (also Supabase's provider tokens) and authorization codes. */
    private const val NAMES = "(?:api[_-]?)?key|apikey|access_token|refresh_token|id_token|provider_token|provider_refresh_token|" +
        "token|token_hash|npsso|client_secret|secret|password|passwd|code|auth_code|authorization_code|otp|sig|signature"

    private val rules: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        // key=…, api_key=…, access_token=…, npsso=… in web addresses (query AND fragment, B11) and form bodies.
        // Sign-in links put their tokens after '#' (…/login#access_token=…&refresh_token=…), so '#' starts a pair too.
        Regex("""(?i)([?&;#\s"']|^)($NAMES)=([^&\s"'#]+)""") to
            { m -> "${m.groupValues[1]}${m.groupValues[2]}=$HIDDEN" },
        // B11: the same pairs inside an encoded web address, e.g. redirect_to=hobbies%3A%2F%2Flogin%23access_token%3D…
        // (also encoded twice: %2523…%253D). The value may itself hold percent escapes (%2B, %2F, %3D, %252B …); it ends at
        // an encoded '&', '#' or ';' (%26, %23, %3B, or %2526, %2523, %253B), so the text after it stays readable.
        Regex("""(?i)(%(?:25)?(?:23|26|3F|3B))($NAMES)(%(?:25)?3D)(?:[A-Za-z0-9._~+/=!*()-]|%(?!26|23|3B|2526|2523|253B)[0-9A-F]{2})+""") to
            { m -> "${m.groupValues[1]}${m.groupValues[2]}${m.groupValues[3]}$HIDDEN" },
        // "access_token": "…" and similar in JSON
        Regex("""(?i)("(?:access_token|refresh_token|id_token|token|npsso|client_secret|secret|password|apikey|api_key|key|authorization)"\s*:\s*)"[^"]*"""") to
            { m -> "${m.groupValues[1]}\"$HIDDEN\"" },
        // Authorization: Bearer …
        Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}""") to { m -> "${m.groupValues[1]} $HIDDEN" },
        // JSON Web Tokens (sign-in tokens, Supabase keys)
        Regex("""\beyJ[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{5,}""") to { _ -> HIDDEN },
        // The secret part of a Claude connector link (…/hobbies-mcp/<secret>)
        Regex("""(hobbies-mcp/)[A-Za-z0-9_-]{16,}""") to { m -> "${m.groupValues[1]}$HIDDEN" },
        // e-mail addresses
        Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""") to { _ -> "‹e-mail hidden›" },
    )

    fun text(s: String): String = rules.fold(s) { acc, (re, f) -> re.replace(acc) { f(it) } }

    /**
     * P7-09 PRIV-3: every value of a map of status lines, hidden the same way, then cut like the crash log (a quoted answer
     * saved before P7-09c). The keys are fixed source names and stay.
     */
    fun lines(m: Map<String, String>): Map<String, String> = m.mapValues { CrashLog.trim(text(it.value)) }
}

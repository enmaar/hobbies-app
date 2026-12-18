package com.hobbies.tracker.data

import java.security.SecureRandom
import java.util.Random

/**
 * P4-06 (D125–D130): the ID registry. Pure Kotlin; the web version (web/ids.js) and the Claude connector
 * (supabase/functions/hobbies-mcp/ids.ts) follow the same rules, checked by the shared cases in
 * test-fixtures/p4-06/ids-golden.json.
 *
 * - D125: every id that exists keeps its exact spelling forever (titles, sessions, operations, reward/claim ids, run
 *   records, online row keys). The legacy mapping is identity: nothing here re-keys anything.
 * - D126: title and session numbers are whole numbers from 1 to [MAX_SAFE] (the largest number JavaScript holds exactly),
 *   spelled as plain digits. Anything else is not a title or session number and is set aside, never rounded.
 * - D128: new kinds of records (from P4-07 on) get text ids, derived from stable sources or minted once.
 */
object Ids {
    /** 2^53 − 1: the largest whole number a web browser or the Claude connector holds exactly. */
    const val MAX_SAFE = 9_007_199_254_740_991L
    /** Phone numbers stay below this (the web version and Claude have used numbers from here up since B04b). */
    const val PHONE_END = 100_000_000_000_000L
    /** D126: new web/Claude numbers are random from 2^52 up, above every web/Claude number made before P4-06. */
    const val WEB_NEW_START = 4_503_599_627_370_496L
    /** D43: after a recovery the phone continues in the next block of this size above every online phone number. */
    const val PHONE_BLOCK = 1_000_000_000L

    /** D129: the version of the online row/operation contract this app speaks (master-kit/WIRE_CONTRACT.md). */
    const val WIRE = 2

    enum class Band { PHONE, WEB_LEGACY, WEB }

    /**
     * D126: the title or session number spelled by [s], or null when [s] is not one: only plain digits without a leading
     * zero, 1 to [MAX_SAFE]. So "007", "7.0", "1e3", "+7", " 7", "-7" and 2^53 are all refused (never read as 7 or rounded).
     */
    fun number(s: String?): Long? {
        if (s == null || s.isEmpty() || s.length > 16 || s[0] !in '1'..'9') return null
        for (c in s) if (c !in '0'..'9') return null
        val n = s.toLongOrNull() ?: return null
        return if (n <= MAX_SAFE) n else null
    }

    fun isSafe(n: Long): Boolean = n in 1..MAX_SAFE

    fun band(n: Long): Band? = when {
        !isSafe(n) -> null
        n < PHONE_END -> Band.PHONE
        n < WEB_NEW_START -> Band.WEB_LEGACY
        else -> Band.WEB
    }

    /**
     * D43 + D126: the first number of the next phone block above [above] (the highest phone number used anywhere), or null
     * when a whole block would not fit below [PHONE_END] (then the phone must not continue numbering: syncing pauses).
     */
    fun phoneBlock(above: Long): Long? {
        if (above < 0) return null
        val next = (above / PHONE_BLOCK + 1) * PHONE_BLOCK
        return if (next + PHONE_BLOCK <= PHONE_END) next else null
    }

    /** D126: a fresh web/Claude-band number (52 random bits above 2^52). The phone never makes these; tests and fixtures do. */
    fun webNumber(random: Random = secure): Long = WEB_NEW_START + (random.nextLong() and (WEB_NEW_START - 1))

    // ------------------------------------------------------------------ D128: text ids for new kinds of records

    /** The kinds of new records that get text ids (registered before use; a new kind is a recorded decision). */
    // P4-09b (D136): apr / fint / fatt / frec are the financial journal's minted ids (separate journal database only,
    // never in sync rows or saves); registered so no other record reuses the names.
    // P5-01 (D170): the story canon's kinds (story.db and the Hobbies backup only, never synced; the web and Claude
    // lists carry them too, so no other record reuses the names): arc / sent / choice / unlock derived, snd (story node) / fact minted.
    // P5-02b (D180, D183): goal = a personal goal (minted `goal_<32 hex>`, in the hero file, read-only for web and Claude).
    // P5-04a (D191): hid = the universal hero's identity (minted `hid_<32 hex>` once per save, in the hero file; web and
    // Claude only read it, so their id modules don't mint or check it).
    // P5-05a (D200): wlk = a wardrobe evolution look (minted `wlk_<32 hex>`, in the hero file, or for a fitness look only in
    // the private box; web and Claude only read the worn pointer, so their id modules don't mint or check it).
    // P5-06a (D321): stage = a boss stage of an encounter (derived `stage:<item>[:r<k>]:s<ord>:<n>`, I04 entitlement only,
    // never paid or stored by the web or Claude, so their id modules don't mint or check it).
    // P5-08a (D215, D216, D219, D322): cmp = a title's companion (`cmp:<item>`), cfm = a form it reached (`cfm:<item>:<form>`; not `evo:`, which is the wardrobe's entitlement prefix `evo:<hid>:v<v>:<trigger>`),
    // cml = a companion life event (`cml:<item>:<n>`, P5-09), exp = an expedition (`exp:<log id>`, P5-10). All derived, in the
    // hero file only; the web and Claude only read the companions, so (like hid / wlk / stage) their id modules don't mint
    // or check them and the connector is not touched (rule 8).
    // P5-11 (D225, D335): crd = a new (non-sticker) card, minted-shape `crd_<32 hex>` but DERIVED from its entitlement id
    // (`ent:card:<kind>:<item>:r<run>:<ord>`, kind `ent`); hero file only, read-only online, so (like hid) Kotlin only.
    // P6-04a save part (D244, D403): mem = a character's memory (minted `mem_<32 hex>`, story.db and the Hobbies backup only,
    // never synced or sent), so (like hid) Kotlin only: the web and Claude never see memories.
    // P6-11b (D686): asc = an ascension rank's title id `asc:<rank>` (derived from the hero's marks, never a claim), Kotlin only.
    // P6-09 (D262): col = a collection milestone claim `col:<slug>:<key>` (derived; claims in the hero only), Kotlin only.
    val KINDS: Set<String> = setOf("run", "enc", "rwd", "ent", "ast", "job", "imp", "apr", "fint", "fatt", "frec",
        "arc", "sent", "snd", "fact", "choice", "unlock", "goal", "hid", "wlk", "stage", "cmp", "cfm", "cml", "exp", "crd", "mem", "col", "asc")

    private val partRegex = Regex("[a-z0-9-]{1,64}")
    private val mintedRegex = Regex("([a-z]{2,4})_([0-9a-f]{32})")

    /**
     * A derived id: `<kind>:<part>[:<part>…]`, the same every time it is built from the same stable sources (a retry,
     * restore or replay pays once). Each part is a title/session number ([isSafe]), another whole number ≥ 0 (a run,
     * ordinal or rule version) or plain `[a-z0-9-]` text. Throws on anything else, so an id can't be spelled two ways.
     */
    fun derived(kind: String, vararg parts: Any): String {
        require(kind in KINDS) { "unknown id kind: $kind" }
        require(parts.isNotEmpty()) { "a derived id needs at least one part" }
        val spelled = parts.map { p ->
            when (p) {
                is Long -> { require(p >= 0) { "negative part" }; p.toString() }
                is Int -> { require(p >= 0) { "negative part" }; p.toString() }
                is String -> { require(partRegex.matches(p) && canonicalPart(p)) { "part must be [a-z0-9-], digits without a leading zero: $p" }; p }
                else -> throw IllegalArgumentException("unsupported part: $p")
            }
        }
        return kind + ":" + spelled.joinToString(":")
    }

    /** A minted id: `<kind>_<32 hex>` (128 random bits), for a record with no stable source. Made once, stored before use. */
    fun minted(kind: String, random: Random = secure): String {
        require(kind in KINDS) { "unknown id kind: $kind" }
        val b = ByteArray(16).also { random.nextBytes(it) }
        return kind + "_" + b.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** Whether [id] is a well-formed D128 id (derived or minted) of a registered kind. */
    fun isNewKindId(id: String): Boolean {
        mintedRegex.matchEntire(id)?.let { return it.groupValues[1] in KINDS }
        val parts = id.split(':')
        if (parts.size < 2 || parts[0] !in KINDS) return false
        return parts.drop(1).all { partRegex.matches(it) && canonicalPart(it) }
    }

    /** A part made only of digits is a number and has one spelling: no leading zero ("0" itself is fine). */
    private fun canonicalPart(p: String): Boolean = p[0] != '0' || p == "0" || !p.all(Char::isDigit)

    /**
     * P4-06 review round 1: the next number for a new title or session on the phone, given the phone's own floor (the
     * highest phone number ever given out or reserved), the table's SQLite sequence and the highest phone-band number in
     * the table. A sequence raised past the phone band by a row pulled from the web is ignored, so pulling web rows never
     * moves the phone into the web band. Null when no number is left below [PHONE_END].
     */
    fun phoneNext(floor: Long?, tableSeq: Long?, maxPhone: Long?): Long? {
        val phoneMax = maxPhone?.takeIf { it < PHONE_END } ?: 0L
        // Round 2: the first number after updating a phone whose sequence already went past the band (it pulled a web
        // row) has no floor yet, and numbers above [phoneMax] may have been used and deleted (tombstones online). It
        // starts a fresh D43 block above every phone number in the table instead of reusing one of them.
        if (floor == null && tableSeq != null && tableSeq >= PHONE_END) return phoneBlock(phoneMax)
        val top = maxOf(floor ?: 0L, tableSeq?.takeIf { it < PHONE_END } ?: 0L, phoneMax)
        val next = top + 1
        return if (next in 1 until PHONE_END) next else null
    }

    /**
     * P4-06 closeout (correction 2): where the phone's own floor starts when it has none yet (the first new number after
     * updating to P4-06, on a cold start too). [seenOnline] is the highest phone-band number of that table this phone's
     * saved sync state knows online (deleted ones included). A table sequence already past the phone band (it pulled a
     * web row) hides which numbers were used and deleted here, so a fresh D43 block starts above everything known.
     * Null when no number is left below [PHONE_END]. [seenOnline] null = unknown (the saved state can't be read): a fresh
     * D43 block above everything here. The floor is the highest number already given out: next = floor + 1.
     */
    fun phoneFloorStart(tableSeq: Long?, maxPhone: Long?, seenOnline: Long?): Long? {
        val phoneMax = maxPhone?.takeIf { it < PHONE_END } ?: 0L
        // P4-06 closeout round 2 (review A F4): what is known online can't be read (an unreadable sync state): a fresh
        // D43 block above everything on this phone, like a phone that may have missed numbers.
        if (seenOnline == null) return phoneBlock(maxOf(tableSeq?.takeIf { it < PHONE_END } ?: 0L, phoneMax))?.let { it - 1 }
        val seen = seenOnline.takeIf { it in 0 until PHONE_END } ?: 0L
        if (tableSeq != null && tableSeq >= PHONE_END) return phoneBlock(maxOf(phoneMax, seen))?.let { it - 1 }
        val top = maxOf(tableSeq ?: 0L, phoneMax, seen)
        return if (top + 1 < PHONE_END) top else null
    }

    /** Reward-id kinds whose second part is a title number (D125 spellings, kept exactly: `kill:7`, `drop:7:r2:1`; `boss:` is a
     *  next-reward key today, included only in case it is ever claimed; P5-06b: `enc:7:s2:win`, a paid catch-up win). */
    private val ITEM_CLAIMS = setOf("kill", "drop", "boss", "enc")
    /** Reward-id kinds whose second part is a session number (`chest:12`, `crit:12`, `lucky:12`, P5-10 `exp:12`; `s:` is a seed key today). */
    private val LOG_CLAIMS = setOf("s", "chest", "crit", "lucky", "exp")

    /**
     * P4 safety closeout (DEFERRED "P4-06 extra check"): the highest phone-band title and session numbers named by the
     * hero's claimed reward ids. A backup does not carry the phone's number floor, so after a restore the floors are raised
     * past these: a new title or session can never get a number an old reward was already paid for. Ids of other kinds,
     * web-band numbers and anything that isn't a canonical number are ignored. (items, logs), 0 when none.
     */
    fun claimedFloors(claimed: Collection<String>): Pair<Long, Long> {
        var items = 0L; var logs = 0L
        for (id in claimed) {
            val kind = id.substringBefore(':', "")
            val n = number(id.substringAfter(':', "").substringBefore(':'))?.takeIf { it < PHONE_END } ?: continue
            if (kind in ITEM_CLAIMS) items = maxOf(items, n) else if (kind in LOG_CLAIMS) logs = maxOf(logs, n)
        }
        return items to logs
    }

    /** The highest phone-band number among sync keys of [kind] ("item" or "log", e.g. "log:7"; tombstones included), or 0. */
    fun maxPhoneKey(keys: Collection<String>, kind: String): Long =
        keys.asSequence().filter { it.startsWith("$kind:") }
            .mapNotNull { number(it.substringAfter(':')) }.filter { it < PHONE_END }.maxOrNull() ?: 0L

    /** The wire version a profile head asks for: missing or null = 1; a whole number or its digits; anything else blocks. */
    fun wireMin(e: kotlinx.serialization.json.JsonElement?): Long {
        if (e == null || e is kotlinx.serialization.json.JsonNull) return 1
        val p = e as? kotlinx.serialization.json.JsonPrimitive ?: return Long.MAX_VALUE
        if (!p.isString) { // a JSON number: whole values only (1.0 = 1, as JavaScript reads it)
            val d = p.content.toDoubleOrNull() ?: return Long.MAX_VALUE
            return if (d >= 0 && d <= 999_999_999 && d == Math.floor(d)) d.toLong() else Long.MAX_VALUE
        }
        return p.content.takeIf { Regex("[0-9]{1,9}").matches(it) }?.toLong() ?: Long.MAX_VALUE
    }

    private val secure = SecureRandom()
}

package com.hobbies.tracker.story

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * P6-01 proof (P6-01p, design §3.1 "Validator before commit"): what a writer (the mock now, a model later) may hand back
 * for one planned node, and the checks it must pass before anything is stored. Pure Kotlin; no save format change (the
 * text lands through the existing [StoryRules.prepare]). The draft has NO field for XP, gold, items, activity,
 * entitlements, unlocks or choices, and decoding is strict: an unknown field refuses the whole draft (field whitelist).
 */
@Serializable
data class DraftLine(val speaker: String, val text: String)

@Serializable
data class DraftPanel(val picture: String, val caption: String = "", val lines: List<DraftLine> = emptyList())

@Serializable
data class ProposedDraft(
    val text: String,
    val panels: List<DraftPanel> = emptyList(),
    /** Fact ids the text relies on (structured, so the check is mechanical). */
    val cites: List<String> = emptyList(),
    /** Who speaks: "hero", "companion" or a character fact id. */
    val speakers: List<String> = emptyList(),
    /** The furthest media position of the node's title the text relies on (null = none). */
    val reach: Double? = null,
    /** New facts this node introduces (canon, by this node). */
    val facts: List<DraftFact> = emptyList(),
)

object DraftCheck {
    const val MAX_TEXT = 12_000
    const val MAX_PANELS = 12
    const val MAX_CAPTION = 200
    const val MAX_LINE = 140
    const val MAX_FACTS = 3
    const val MAX_FACT = 240
    val BASE_SPEAKERS = setOf("hero", "companion")

    /** Strict: unknown keys (a "xp" or "unlock" field) refuse the draft; nothing is coerced. */
    private val strict = Json { ignoreUnknownKeys = false; isLenient = false; coerceInputValues = false }

    /**
     * P6-01a: the validator's rule version. It goes with every stored text as provenance (the D241 `src` field, written
     * in the save-chain turn) so a later correction (C05) knows which rules a text passed. Bump it when a rule changes.
     */
    const val VERSION = 2

    /**
     * P6-01a (C05, D341): words a story text never uses. Game mechanics (a chapter can't announce or invent a payout)
     * and guilt aimed at the owner (the story is never hostile or nagging; characters may still grieve each other). Fixed
     * list; literary words stay allowed ("gold", "shards", "level", "loot", "a purse of gold coins"); only counted payouts
     * ("50 gold", "3 shards", "XP") and game phrases are refused.
     */
    private val gameWords = Regex(
        "\\b(\\d*\\s*x\\s?p|experience points?|loot ?box(es)?|level(l)?(ed|ing)[-\\s]+up|levels?[-\\s]+up|skill points?|" +
            "achievement unlocked|reward(s|ed)? (you|the player)|bonus (xp|gold)|\\d+\\s*(gold|shards?|stickers?))\\b", RegexOption.IGNORE_CASE)
    /** Guilt aimed at the owner: checked outside quoted speech only (characters may ask each other anything, D341). */
    private val guiltWords = Regex(
        "\\b(you (abandoned|forgot|neglected) (us|me|the road|your hero)|where have you been|you never come( back)? anymore|" +
            "you('ve| have) been away too long)\\b", RegexOption.IGNORE_CASE)
    private val quoted = Regex("\"[^\"]*\"|\u201C[^\u201D]*\u201D|\u2018[^\u2019]*\u2019|(?<![A-Za-z])'[^']*'(?![A-Za-z])")

    /** NFKC (fullwidth letters become plain) so a lookalike spelling can't slip past the word lists. */
    private fun norm(t: String) = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFKC)

    /** Fixed codes only (a decoder message could quote story text). */
    fun decode(raw: String): Pair<ProposedDraft?, String?> = try {
        if (raw.length > MAX_TEXT * 2) null to "too-big"
        // P6-01a (DEFERRED P6-01p): a repeated key ({"text":"a","text":"b"}) is refused, never "the last one wins".
        else if (repeatedKey(raw)) null to "fields"
        else strict.decodeFromString(ProposedDraft.serializer(), raw) to null
    } catch (e: kotlinx.serialization.SerializationException) {
        null to (if (e.message?.contains("Encountered an unknown key") == true) "fields" else "malformed")
    } catch (e: IllegalArgumentException) { null to "malformed" }

    /**
     * Texts that must not appear in anything shown before they unlock: every fact version the spoiler wall does not let
     * out (draft and future versions), by their name part ("Name: description" → "Name") and whole text, plus [extra].
     */
    fun lockedPhrases(s: StoryState, extra: List<String> = emptyList()): List<String> {
        val out = mutableSetOf<String>()
        for (f in s.facts) {
            val shown = StoryRules.visibleFact(s, f.id)
            for (v in f.versions) {
                if (shown != null && v.v <= shown.v) continue
                // A name another visible version already shows is not a secret (only its newer description is).
                val name = v.text.substringBefore(": ", "").trim()
                val shownName = shown?.text?.substringBefore(": ", "")?.trim()
                if (name.length in 3..40 && name != shownName) out += name
                out += v.text
            }
        }
        out += extra.filter { it.isNotBlank() }
        return out.sorted()
    }

    /**
     * Why [d] can't be stored for node [nodeId], as fixed codes (empty = it passes). [locked] = [lockedPhrases]; what this
     * node or its own dependencies introduce is exempt (they are read before or with it).
     */
    fun problems(s: StoryState, nodeId: String, d: ProposedDraft, locked: List<String>): List<String> {
        val n = s.node(nodeId) ?: return listOf("no-node")
        val out = mutableListOf<String>()
        if (n.state != StoryRules.PLANNED && n.state != StoryRules.PREPARED) out += "node-state"
        if (d.text.isBlank()) out += "empty"
        if (d.text.length > MAX_TEXT) out += "too-long"
        when (n.kind) {
            "PANELS" -> if (d.panels.isEmpty() || d.panels.size > MAX_PANELS) out += "panels"
            else -> if (d.panels.size > MAX_PANELS) out += "panels"
        }
        if (d.panels.any { p -> p.caption.length > MAX_CAPTION || p.picture.isBlank() || p.lines.any { it.text.isBlank() || it.text.length > MAX_LINE || '\n' in it.text } }) out += "panel-text"
        // Chronology: only facts the reader can already see, ones this node or its own dependencies bring, or ones the
        // node itself needs (it can't unlock before they are visible).
        val ownChain = chain(s, n)
        val citable = s.facts.filter { f -> StoryRules.visibleFact(s, f.id) != null || f.id in n.facts ||
            f.versions.any { it.by in ownChain && it.vis != StoryRules.DRAFT } }.map { it.id }.toSet()
        if (d.cites.any { it !in citable }) out += "cite"
        if (n.facts.any { it !in d.cites }) out += "cite-missing"
        // Speakers: the hero, the companion, or a character fact the text may cite.
        val characters = s.facts.filter { it.kind == "character" && it.id in citable }.map { it.id }.toSet()
        if (d.speakers.any { it !in BASE_SPEAKERS && it !in characters }) out += "speaker"
        if (d.panels.any { p -> p.lines.any { it.speaker !in d.speakers } }) out += "speaker"
        // Frontier: nothing past the owner's logged position of that title (and nothing at all without one).
        d.reach?.let { r ->
            val m = n.media
            val itemId = m?.itemId ?: s.arcs.firstOrNull { it.id == n.arc }?.itemId
            val f = itemId?.let { s.frontier(it, m?.run ?: 1) }
            if (r.isNaN() || r < 0 || f == null || r > f) out += "frontier"
        }
        if (d.facts.size > MAX_FACTS || d.facts.any { it.kind !in StoryRules.FACT_KINDS || it.text.isBlank() || it.text.length > MAX_FACT }) out += "facts"
        // A canon fact a draft would contradict: a proposed fact reusing a visible fact's name with another description.
        val visibleNames = s.facts.mapNotNull { StoryRules.visibleFact(s, it.id)?.text }.associateBy { it.substringBefore(": ", "") }
        if (d.facts.any { pf -> val nm = pf.text.substringBefore(": ", ""); nm.isNotBlank() && visibleNames[nm]?.let { it != pf.text } == true }) out += "contradiction"
        val shown = buildList { add(d.text); d.panels.forEach { p -> add(p.caption); p.lines.forEach { add(it.text) } }; d.facts.forEach { add(it.text) } }
        // What this node or a node it waits for introduces is read before (or with) it, so it may be said; draft
        // (foreshadowing) versions stay secret everywhere. A fact the node needs is visible by then (its first canon version).
        val needed = s.facts.filter { it.id in n.facts }.mapNotNull { f -> f.versions.firstOrNull { it.vis != StoryRules.DRAFT } }.toSet()
        val own = s.facts.flatMap { f -> f.versions.filter { (it.by in ownChain || it in needed) && it.vis != StoryRules.DRAFT }.flatMap { listOf(it.text, it.text.substringBefore(": ", "")) } }.toSet()
        if (locked.filter { it !in own }.any { p -> shown.any { mentions(it, p) } }) out += "locked"
        out += contentProblems(d)
        return out.distinct()
    }

    /**
     * True when [text] says the locked phrase [p] (case ignored). P5-15 low: a number at the phrase's edge must not run on
     * into another digit, so "Side tale 1" no longer refuses a draft that names "Side tale 12". Letters still match inside
     * longer words ("Kael" in "Kaels"): too strict is safe, a plural must never slip past the spoiler wall.
     */
    internal fun mentions(text: String, p: String): Boolean {
        if (p.isEmpty()) return false
        var i = text.indexOf(p, 0, ignoreCase = true)
        while (i >= 0) {
            val end = i + p.length
            val before = i > 0 && p.first().isDigit() && text[i - 1].isDigit()
            val after = end < text.length && p.last().isDigit() && text[end].isDigit()
            if (!before && !after) return true
            i = text.indexOf(p, i + 1, ignoreCase = true)
        }
        return false
    }

    /**
     * True when any JSON object in [raw] has the same key twice. A small scanner over the raw text (strings with escapes,
     * nesting); anything it can't follow is left to the strict decoder, which refuses malformed input anyway.
     */
    fun repeatedKey(raw: String): Boolean {
        val keys = ArrayDeque<MutableSet<String>?>()  // null = an array level
        var i = 0; var expectKey = false
        while (i < raw.length) {
            when (raw[i]) {
                '{' -> { keys.addLast(mutableSetOf()); expectKey = true }
                '[' -> { keys.addLast(null); expectKey = false }
                '}', ']' -> { keys.removeLastOrNull(); expectKey = false }
                ',' -> expectKey = keys.lastOrNull() != null
                ':' -> expectKey = false
                '"' -> {
                    val sb = StringBuilder(); i++
                    while (i < raw.length && raw[i] != '"') {
                        if (raw[i] == '\\' && i + 1 < raw.length) { sb.append(raw[i]).append(raw[i + 1]); i += 2 } else { sb.append(raw[i]); i++ }
                    }
                    // Keys compare by their decoded text (review: "te\u0078t" is the same key as "text").
                    if (expectKey) { val set = keys.lastOrNull(); if (set != null && !set.add(unescape(sb.toString()))) return true; expectKey = false }
                }
            }
            i++
        }
        return false
    }

    /** A JSON string body's text; on a bad escape the raw spelling (the strict decoder then refuses the draft). */
    private fun unescape(raw: String): String = if ('\\' !in raw) raw else
        try { (Json.parseToJsonElement("\"" + raw + "\"") as kotlinx.serialization.json.JsonPrimitive).content } catch (e: Exception) { raw }

    /** P6-01a content rules on everything a draft would show (fixed codes). */
    fun contentProblems(d: ProposedDraft): List<String> {
        val shown = buildList { add(d.text); d.panels.forEach { p -> add(p.caption); add(p.picture); p.lines.forEach { add(it.text) } }; d.facts.forEach { add(it.text) } }
        val out = mutableListOf<String>()
        // Control characters and invisible format characters (bidi marks, zero-width spaces): never in a story text.
        if (shown.any { t -> t.any { ch -> (ch < ' ' && ch != '\n') || Character.getType(ch) == Character.FORMAT.toInt() } }) out += "control"
        if (shown.any { gameWords.containsMatchIn(norm(it)) }) out += "game-words"
        // Panel dialogue lines are a character speaking (no quote marks there): only narration, captions and facts count.
        val narration = buildList { add(d.text); d.panels.forEach { p -> add(p.caption) }; d.facts.forEach { add(it.text) } }
        if (narration.any { guiltWords.containsMatchIn(norm(it).replace(quoted, " ")) }) out += "guilt"
        return out
    }

    /** The node and every node it depends on, transitively. */
    private fun chain(s: StoryState, n: Node): Set<String> {
        val out = mutableSetOf(n.id); val todo = ArrayDeque(n.deps)
        while (todo.isNotEmpty()) { val d = todo.removeFirst(); if (out.add(d)) s.node(d)?.deps?.let { todo.addAll(it) } }
        return out
    }
}

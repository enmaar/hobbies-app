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

    /** Fixed codes only (a decoder message could quote story text). */
    fun decode(raw: String): Pair<ProposedDraft?, String?> = try {
        if (raw.length > MAX_TEXT * 2) null to "too-big" else strict.decodeFromString(ProposedDraft.serializer(), raw) to null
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
        if (locked.filter { it !in own }.any { p -> shown.any { it.contains(p, ignoreCase = true) } }) out += "locked"
        return out.distinct()
    }

    /** The node and every node it depends on, transitively. */
    private fun chain(s: StoryState, n: Node): Set<String> {
        val out = mutableSetOf(n.id); val todo = ArrayDeque(n.deps)
        while (todo.isNotEmpty()) { val d = todo.removeFirst(); if (out.add(d)) s.node(d)?.deps?.let { todo.addAll(it) } }
        return out
    }
}

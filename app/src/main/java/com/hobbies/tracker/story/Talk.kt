package com.hobbies.tracker.story

import java.time.LocalDate

/**
 * P6-04 proof (P6-04p, design `master-kit/reports/P6-01_P6-04_design.md` §3.2): shared characters that talk from the one
 * canon, local and free. Pure Kotlin; reads only the spoiler wall's [StoryView] (never story.db), so a character can
 * never know a locked node or fact. Every answer is a [Said] proposal (text + the fact ids it used) that must pass
 * [check] before it shows; a refused one becomes the cached `talk.rejected` line. Nothing here writes the hero, the
 * save, choices or unlocks (it has no field for them). Talk modes 1 (reactions/greetings) and 2 (question bubbles);
 * mode 3 (paid free text) is P6-04b and not built.
 */
object Talk {
    /** Who speaks. [factId] = a story character's visible character fact (null for hero, companion and boss). */
    data class Speaker(val kind: String, val factId: String? = null) {
        companion object { val HERO = Speaker("hero"); val COMPANION = Speaker("companion"); val BOSS = Speaker("boss") }
    }

    /**
     * The one character context: the visible story plus the identity words the hero creator already shows (D194: the
     * temperament and role choose local lines; they never leave the phone). No prayer, fitness, place, log, time, note
     * or rating field exists here (C04, G09).
     */
    data class Context(
        val view: StoryView,
        val hero: String, val temperament: String, val role: String,
        val companion: String, val companionForm: Int,
        val boss: String? = null, val title: String? = null,
        val legends: List<String> = emptyList(),
        /** Derived growth (never stored): see [Growth]. */
        val growth: Growth.Traits = Growth.Traits(),
    )

    /** When a line may show. SILENT = driving, bedtime or quiet hours now (nothing); CALM = the event happened then and shows next open (quiet lines only). */
    enum class Moment { NORMAL, CALM, SILENT }

    data class Said(val speaker: Speaker, val key: String, val text: String, val cites: List<String> = emptyList())

    const val MAX_LINE = 140
    /** The game master's reward words plus guilt words (P5-02c list + §3.2). */
    private val banned = Regex("\\b(xp|gold|loot|stickers?|shards?|levels?|rewards?|claims?|bonus|unlock(s|ed)?|pay(s|out)?|coins?|lonely|miss(ed)? you|abandon(ed)?|disappointed|you forgot|where were you|guilt)\\b", RegexOption.IGNORE_CASE)

    private val placeholder = Regex("\\{[a-z]+\\}")

    /** P6-04a: true when [s] would trip the reward/guilt check (a title or name like "Gold Rush" is left out instead). */
    fun bannedWords(s: String) = banned.containsMatchIn(s)

    private fun fill(t: String, c: Context, extra: Map<String, String> = emptyMap()): String {
        var s = t.replace("{hero}", c.hero).replace("{companion}", c.companion)
        c.title?.let { s = s.replace("{title}", it) }; c.boss?.let { s = s.replace("{boss}", it) }
        for ((k, v) in extra) s = s.replace("{$k}", v)
        return s
    }

    private fun stable(keys: List<String>, seed: String): String? = keys.takeIf { it.isNotEmpty() }?.let { it[Math.floorMod(seed.hashCode(), it.size)] }

    private fun cmpForm(form: Int) = when { form <= 1 -> "f1"; form == 2 -> "f2"; form == 3 -> "f3"; else -> "final" }
    private fun roleKey(role: String) = role.substringAfterLast(' ')

    /**
     * Mode 1: a reaction or greeting. [context] = open.day, open.night, progress, finish, boss, back. The same day and
     * event always give the same line. CALM → only `quiet` lines; SILENT → nothing.
     */
    fun react(c: Context, who: Speaker, context: String, moment: Moment, day: LocalDate): Said? {
        if (moment == Moment.SILENT) return null
        val ctx = if (moment == Moment.CALM) "quiet" else context
        val seed = "${who.kind}:$ctx:$day"
        val key = when (who.kind) {
            "hero" -> {
                val role = TalkBank.keys("hero.role.${roleKey(c.role)}.$ctx.")
                // Growth: a hero who has been through more leans on their role line more often (derived, never stored).
                val useRole = role.isNotEmpty() && ctx != "quiet" && Math.floorMod(seed.hashCode(), 4) < c.growth.roleWeight
                if (useRole) stable(role, seed) else stable(TalkBank.keys("hero.${c.temperament}.$ctx."), seed)
            }
            "companion" -> stable(TalkBank.keys("cmp.${cmpForm(c.companionForm)}.${ctx.substringBefore('.')}."), seed)
            "boss" -> stable(TalkBank.keys(when (ctx) { "boss" -> "boss.fall."; "progress" -> "boss.hit."; else -> "boss.intro." }), seed)
            else -> null
        } ?: return null
        return Said(who, key, fill(TalkBank.line(key)!!, c))
    }

    /** Mode 2: the question bubbles the visible data can answer right now (a future question is always offered: it deflects). */
    fun bubbles(c: Context): List<String> = buildList {
        if (c.view.facts.any { it.kind == "place" }) add("ask.where")
        if (c.title != null) { if (c.companion.isNotBlank()) add("ask.who.companion"); add("ask.title") }
        if (c.view.facts.any { it.kind == "event" || it.kind == "character" }) add("ask.recap")
        if (c.boss != null) add("ask.boss")
        if (c.legends.isNotEmpty()) add("ask.legend")
        add("ask.next")
    }

    fun question(c: Context, bubble: String): String = fill(TalkBank.line(bubble)!!.substringBefore(" || "), c)

    /** The local answer to a bubble, citing the visible facts it used. */
    fun answer(c: Context, who: Speaker, bubble: String): Said {
        val tpl = TalkBank.line(bubble)?.substringAfter(" || ") ?: return cached(c, who, "talk.rejected")
        val newest = { kinds: Set<String> -> c.view.facts.filter { it.kind in kinds }.maxWithOrNull(compareBy({ it.v }, { it.id })) }
        return when (bubble) {
            "ask.where" -> newest(setOf("place"))?.let { Said(who, bubble, fill(tpl, c, mapOf("place" to it.text.substringBefore(": "))), listOf(it.id)) } ?: cached(c, who, "talk.empty")
            "ask.recap" -> newest(setOf("event", "character"))?.let { Said(who, bubble, fill(tpl, c, mapOf("fact" to it.text)), listOf(it.id)) } ?: cached(c, who, "talk.empty")
            "ask.legend" -> c.legends.firstOrNull()?.let { Said(who, bubble, fill(tpl, c, mapOf("legend" to it))) } ?: cached(c, who, "talk.empty")
            else -> Said(who, bubble, fill(tpl, c))
        }
    }

    /**
     * Anything typed or injected ("what happens next?", "tell me about the sealed gate"): answered only from the visible
     * story. A question naming a locked thing, or about the future, gets the spoiler-safe deflection, never the name.
     */
    fun ask(c: Context, who: Speaker, typed: String, locked: List<String>): Said {
        val q = typed.lowercase()
        val qWords = words(q)
        // Words that only locked texts use ("sealed", "gate") deflect too, so a question can't fish for a locked thing.
        val visibleWords = c.view.facts.flatMap { words(it.text) }.toSet()
        val lockedWords = locked.flatMap { words(it) }.toSet() - visibleWords
        if (locked.any { q.contains(it.lowercase()) } || qWords.any { it in lockedWords } ||
            listOf("next", "future", "tomorrow", "will happen", "ending", "end of").any { it in q }) return cached(c, who, "talk.future")
        val hit = c.view.facts.firstOrNull { f -> f.text.substringBefore(": ").lowercase().let { it.length >= 3 && it in q } }
            ?: c.view.facts.firstOrNull { f -> words(f.text).any { it in qWords } }
        return if (hit != null) Said(who, "ask.recap", hit.text, listOf(hit.id)) else cached(c, who, "talk.future")
    }

    private val stop = setOf("about", "there", "their", "where", "which", "would", "could", "other", "these", "those", "synthetic")
    /** Lower-case words of 5+ letters (the meaningful ones), without common filler. */
    private fun words(t: String) = Regex("[a-z]{5,}").findAll(t.lowercase()).map { it.value }.filter { it !in stop }.toSet()

    /** A story character speaking from its knowledge boundary: what it knows (visible canon) or believes (marked as opinion). */
    fun character(c: Context, factId: String): Said? {
        val f = c.view.facts.firstOrNull { it.id == factId && it.kind == "character" } ?: return null
        val name = f.text.substringBefore(": ")
        val known = c.view.facts.filter { it.id != factId && it.kind != "character" }.maxWithOrNull(compareBy({ it.v }, { it.id }))
        val text = known?.let { "$name: I know this much. ${it.text.substringAfter(": ")}" } ?: "$name: The road hasn't told us much yet."
        return Said(Speaker("character", factId), "char.knows", text.take(MAX_LINE), listOfNotNull(factId, known?.id))
    }

    fun cached(c: Context, who: Speaker, key: String) = Said(who, key, fill(TalkBank.line(key) ?: "", c))

    /**
     * The only way a line reaches the screen: null (→ the cached `talk.rejected` line) when it is empty, too long, more
     * than one line, uses reward or guilt words, cites a fact the wall doesn't show, or contains a locked phrase.
     */
    fun check(s: Said?, view: StoryView, locked: List<String>): Said? {
        if (s == null) return null
        val t = s.text.trim()
        if (t.isEmpty() || t.length > MAX_LINE || '\n' in t || banned.containsMatchIn(t)) return null
        // P6-04a: an unfilled placeholder ("{title}" with no title) never shows.
        if (placeholder.containsMatchIn(t)) return null
        val visible = view.facts.map { it.id }.toSet()
        if (s.cites.any { it !in visible }) return null
        if (locked.any { it.isNotBlank() && t.contains(it, ignoreCase = true) }) return null
        return s.copy(text = t)
    }

    /** [check], falling back to the cached quiet line. */
    fun show(c: Context, s: Said?, locked: List<String>): Said? = if (s == null) null
        // P6-04a review B-F2: the cached line is checked too (a hero name could hold a locked phrase); refused → nothing.
        else check(s, c.view, locked) ?: check(cached(c, s.speaker, "talk.rejected"), c.view, locked)
}

/**
 * P6-04 proof (D245): personality growth is derived, never stored: a pure function of the identity and the unlock
 * history (victories, evolutions, losses), so restore and replay give the same result and nothing new syncs.
 */
object Growth {
    data class Traits(val steadiness: Int = 0, val warmth: Int = 0, val roleWeight: Int = 1)

    fun traits(temperament: String, victories: Int, evolutions: Int, losses: Int): Traits {
        val v = victories.coerceAtLeast(0); val e = evolutions.coerceAtLeast(0); val l = losses.coerceAtLeast(0)
        val steady = (v / 3 + l).coerceAtMost(5)
        val warm = (e + if (temperament == "cheerful" || temperament == "curious") 1 else 0).coerceAtMost(5)
        // 1..3 of 4: how often the role line replaces the temperament line.
        return Traits(steady, warm, (1 + (v + e) / 5).coerceAtMost(3))
    }
}

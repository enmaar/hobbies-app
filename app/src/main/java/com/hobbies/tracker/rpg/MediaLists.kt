package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Media cards C1/C2 (design `reports/MEDIA_CARDS_C_design.md` §4 and §8, D650–D657): how a title's card list is asked
 * for, read and settled before part A freezes it ([MediaCards.install]). Pure (no Android, no network).
 *
 * - The request carries only the title's name and its media type ([briefFields]); the server's `cardlist` recipe adds the
 *   fixed tier guide (P5-PICb2 §4, rule 16).
 * - The answers are read strictly at the recipe's own limits ([parseList], [parseCheck]); anything malformed refuses the
 *   whole answer, except a bad source link, which is only dropped.
 * - D547 / D652 / D657: draft and check are settled per card ([settle]; two tiers or more apart: the lower tier stands,
 *   there is no re-ask); then the Deity / Legendary caps step extra ones down one tier, and D656 marks spoilers ([cards]).
 */
object MediaLists {
    const val MAX_CARDS = MediaCards.MAX_CARDS
    const val MAX_NAME = MediaCards.MAX_NAME
    const val MAX_TITLE = 200
    const val MAX_ANSWER = 98_304

    /** D656: a Legendary or Deity card at this story position or later is a spoiler card. */
    const val SPOILER_AT = 50

    // ------------------------------------------------------------------ the request

    /** The recipe's media word for each of the app's types (m2: all six; an e-book is a `book`). */
    fun mediaOf(t: MediaType): String = when (t) {
        MediaType.AUDIOBOOK -> "audiobook"
        MediaType.MANGA -> "manga"
        MediaType.EBOOK -> "book"
        MediaType.GAME -> "game"
        MediaType.ANIME -> "anime"
        MediaType.SERIES -> "series"
    }

    private val BAD = Regex("[\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}]")

    /**
     * The title as it may go out (m2): control and format characters become spaces, runs of spaces one, trimmed, at most
     * [MAX_TITLE] characters, never a cut surrogate pair. Null when nothing is left.
     */
    fun cleanTitle(title: String): String? {
        var t = BAD.replace(title, " ").replace(Regex("\\s+"), " ").trim()
        if (t.length > MAX_TITLE) {
            var end = MAX_TITLE
            if (Character.isHighSurrogate(t[end - 1])) end--
            t = t.substring(0, end).trim()
        }
        return t.ifEmpty { null }
    }

    /** D651/D657: the `cardlist` brief's fields: the title and the media word, nothing else. Null = nothing to ask. */
    fun briefFields(title: String, type: MediaType): Map<String, String>? =
        cleanTitle(title)?.let { mapOf("title" to it, "media" to mediaOf(type)) }

    /**
     * D657 (supersedes D651's daily retry): the titles that may get a NEW list request now: started (part A's start) and
     * not finished, no list yet, not [blocked] (a refusal marker, or a list/check that ended failed or cancelled), room
     * left under [MediaCards.MAX_TITLES]; oldest id first.
     */
    fun wanted(st: RpgState, items: List<Item>, blocked: Set<Long> = emptySet()): List<Item> {
        val sets = st.cards.media.sets
        val room = (MediaCards.MAX_TITLES - sets.size).coerceAtLeast(0)
        return items.filter { it.id > 0 && it.id !in sets && it.id !in blocked && it.status != Status.FINISHED && it.finishedAt == null && MediaCards.stepOf(it) != null }
            .sortedBy { it.id }.take(room)
    }

    // ------------------------------------------------------------------ the answers

    /** One card as the recipe answers it. [at] = its story position (0–100 %), [src] = 0–2 links. */
    data class Entry(
        val name: String, val tier: Rarity, val at: Int, val why: String, val src: List<String>,
        val role: String = "", val scene: String = "",
    ) {
        fun json() = JsonObject(mapOf(
            "name" to JsonPrimitive(name), "role" to JsonPrimitive(role), "scene" to JsonPrimitive(scene), "tier" to JsonPrimitive(tier.name),
            "at" to JsonPrimitive(at), "why" to JsonPrimitive(why), "sources" to JsonArray(src.map { JsonPrimitive(it) }),
        ))
    }

    /** One verdict of the second check. */
    data class Verdict(val name: String, val tier: Rarity, val agree: Boolean, val why: String, val src: List<String>)

    sealed interface Parsed<out T> {
        data class Ok<T>(val value: T) : Parsed<T>
        data class Bad(val why: String) : Parsed<Nothing>
    }


    private class Refused(val why: String) : Exception()

    private val CONTROL = Regex("[\\x00-\\x1f\\x7f]")
    private val INVISIBLE = Regex("\\p{Cf}")
    private val SPACES = Regex("[\\p{Z}\\s]+")

    /**
     * Review C2 (both reviewers): the gateway's recipe check refuses only control characters, so a paid answer may carry
     * invisible format characters, line/paragraph separators or stray spaces. They are tidied here (removed, runs of
     * spaces one, trimmed), never a reason to throw a paid answer away; control characters still refuse (as the recipe).
     */
    internal fun norm(t: String): String = SPACES.replace(INVISIBLE.replace(t, ""), " ").trim()

    private fun JsonObject.text(key: String, max: Int, empty: Boolean = false): String {
        val p = this[key] as? JsonPrimitive ?: throw Refused("a card without its $key")
        if (!p.isString) throw Refused("a card whose $key is not text")
        // ChatGPT F04: a raw control character (an escaped LF, CR or tab too) refuses before any tidying, as the recipe.
        if (CONTROL.containsMatchIn(p.content)) throw Refused("a card with a control character in its $key")
        val t = norm(p.content)
        if (t.length > max || BAD.containsMatchIn(t) || (!empty && t.isEmpty())) throw Refused("a card with an invalid $key")
        return t
    }

    private fun JsonObject.tier(): Rarity {
        val p = this["tier"] as? JsonPrimitive ?: throw Refused("a card without a tier")
        if (!p.isString) throw Refused("a card whose tier is not text")
        return Rarity.entries.firstOrNull { it.name == p.content } ?: throw Refused("a card with an unknown tier")
    }

    /** m1: a bad link is dropped (as the gateway's check does), never fatal; duplicates once; at most 2 kept. */
    private fun JsonObject.sources(): List<String> {
        val a = this["sources"] as? JsonArray ?: throw Refused("a card without its sources")
        if (a.size > 2) throw Refused("a card with too many sources")
        return a.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { s -> MediaCards.sourceOk(s) } }.distinct()   // ChatGPT F03: the shared rule
    }

    private fun JsonObject.exactly(vararg keys: String) { if (this.keys != keys.toSet()) throw Refused("a card with other fields") }

    private fun root(text: String, arrayKey: String): JsonArray {
        if (text.length > MAX_ANSWER) throw Refused("answer too long")
        val o = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: throw Refused("not a JSON object")
        if (o.keys != setOf("v", arrayKey)) throw Refused("an answer with other fields")
        val v = o["v"] as? JsonPrimitive
        if (v == null || v.isString || v.intOrNull != 1) throw Refused("an answer of another version")
        return o[arrayKey] as? JsonArray ?: throw Refused("no $arrayKey")
    }

    /** A strict reading of a `cardlist` answer (P5-PICb2 §4): 1–30 entries, Deity ≤ 3, Legendary ≤ 4, unique names. */
    fun parseList(text: String): Parsed<List<Entry>> = try {
        val arr = root(text, "entries")
        if (arr.size !in 1..MAX_CARDS) throw Refused("wrong number of cards")
        val out = arr.map { e ->
            val o = e as? JsonObject ?: throw Refused("a card that isn't an object")
            o.exactly("name", "role", "scene", "tier", "at", "why", "sources")
            // Review C2: a whole number as JavaScript sees one (`40` and `40.0` alike, as the recipe's Number.isInteger).
            val at = (o["at"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it == Math.floor(it) && !it.isInfinite() }?.toInt()
                ?: throw Refused("a card without a whole story position")
            if (at !in 0..100) throw Refused("a story position out of range")
            Entry(o.text("name", MAX_NAME), o.tier(), at, o.text("why", MediaCards.MAX_WHY), o.sources(),
                o.text("role", MediaCards.MAX_ROLE, empty = true), o.text("scene", MediaCards.MAX_SCENE, empty = true))
        }
        if (out.map { it.name.lowercase() }.toSet().size != out.size) throw Refused("a repeated card")
        if (out.count { it.tier == Rarity.DEITY } > MediaCards.MAX_DEITY || out.count { it.tier == Rarity.LEGENDARY } > MediaCards.MAX_LEGENDARY) throw Refused("too many top cards")
        Parsed.Ok(out)
    } catch (r: Refused) { Parsed.Bad(r.why) }

    /** A strict reading of a `cardcheck` answer: one verdict per [draft] card, same order, exact names, `agree` = same tier. */
    fun parseCheck(text: String, draft: List<Entry>): Parsed<List<Verdict>> = try {
        val arr = root(text, "verdicts")
        if (arr.size != draft.size) throw Refused("a check of another list")
        val out = arr.mapIndexed { i, e ->
            val o = e as? JsonObject ?: throw Refused("a verdict that isn't an object")
            o.exactly("name", "tier", "agree", "why", "sources")
            val agree = (o["agree"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: throw Refused("a verdict without agree")
            val v = Verdict(o.text("name", MAX_NAME), o.tier(), agree, o.text("why", MediaCards.MAX_WHY), o.sources())
            if (v.name != draft[i].name) throw Refused("a check of another list")
            if (agree != (v.tier == draft[i].tier)) throw Refused("a verdict that contradicts itself")
            v
        }
        Parsed.Ok(out)
    } catch (r: Refused) { Parsed.Bad(r.why) }

    // ------------------------------------------------------------------ settle and freeze

    /**
     * D547 step 3 / D652 / D657. Same tier: stands. One tier apart: the check's tier (with its reason and sources) only
     * when it cites a source, else the draft's. Two or more apart: the lower tier stands (no re-ask recipe exists).
     * Position, role and scene always come from the draft. [check] must match [draft] ([parseCheck] made sure).
     */
    fun settle(draft: List<Entry>, check: List<Verdict>): List<Entry> {
        require(check.size == draft.size)
        return draft.indices.map { i ->
            val d = draft[i]; val c = check[i]
            val gap = kotlin.math.abs(d.tier.ordinal - c.tier.ordinal)
            when {
                gap == 0 -> d
                gap == 1 -> if (c.src.isNotEmpty()) d.copy(tier = c.tier, why = c.why, src = c.src) else d
                c.tier.ordinal < d.tier.ordinal -> d.copy(tier = c.tier, why = c.why, src = c.src)
                else -> d
            }
        }
    }

    /**
     * A settled list as part A's frozen cards: story order (position, then the answer's order), ords 1..n, the step is the
     * 20 % floor of the position, at most [MediaCards.MAX_DEITY] Deity and [MediaCards.MAX_LEGENDARY] Legendary (each extra
     * one steps down ONE tier: the earliest real Legendary first, a stepped-down Deity only when none is left), D656
     * spoilers by the capped tier. Routes are set by [MediaCards.install] (D633).
     */
    fun cards(entries: List<Entry>): List<MediaCard> {
        val ordered = entries.withIndex().sortedWith(compareBy({ it.value.at }, { it.index })).map { it.value }.take(MAX_CARDS)
        val down = HashSet<Int>()
        fun cap(list: List<Entry>, r: Rarity, max: Int): List<Entry> {
            val extra = list.count { it.tier == r } - max
            if (extra <= 0) return list
            val idx = list.withIndex().filter { it.value.tier == r }.map { it.index }
            val pick = (idx.filter { it !in down } + idx.filter { it in down }).take(extra).toSet()
            down += pick
            return list.mapIndexed { i, e -> if (i in pick) e.copy(tier = Rarity.entries[r.ordinal - 1]) else e }
        }
        val capped = cap(cap(ordered, Rarity.DEITY, MediaCards.MAX_DEITY), Rarity.LEGENDARY, MediaCards.MAX_LEGENDARY)
        return capped.mapIndexed { i, e ->
            MediaCard(i + 1, e.name, e.tier.name, (e.at / 20) * 20, MediaCards.EARNED,
                spoiler = e.tier.ordinal >= Rarity.LEGENDARY.ordinal && e.at >= SPOILER_AT,
                why = e.why, src = e.src, role = e.role, scene = e.scene)
        }
    }
}

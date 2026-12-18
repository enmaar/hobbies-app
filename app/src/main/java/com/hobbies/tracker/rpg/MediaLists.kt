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
 * Media cards C1 (design `reports/MEDIA_CARDS_C_design.md`, D650–D655): how a title's card list is asked for, checked and
 * settled before part A freezes it ([MediaCards.install]). Pure (no Android, no network), every rule unit-tested.
 *
 * - The request carries only the title's name, its media type and the fixed tier guide (D651, rule 16).
 * - An answer is strict JSON; anything malformed refuses the whole answer ([parse]).
 * - D547 / D652: a draft and an independent check are settled per card ([settle]); a gap of two tiers or more is asked
 *   again once, then the lower tier stands; then the Deity / Legendary caps step extra ones down a tier ([cards]).
 */
object MediaLists {
    const val MIN_CARDS = 5
    const val MAX_REASON = 160
    const val MAX_LINK = 300
    const val MAX_LINKS = 2
    const val MAX_ANSWER = 64_000

    /** D547: the fixed tier guide sent with every list request (the tier says how big the figure is in its own story). */
    val GUIDE: String = listOf(
        "COMMON: main cast and everyday faces met early (party members, regular allies, early bosses and grunts).",
        "RARE: notable side characters, named henchmen, mid-story bosses, a party member with special story weight.",
        "VERY_RARE: key supporting figures and major bosses that shape a story arc.",
        "EPIC: turning-point figures, the strongest helpers or summons, late major bosses, secret heroes.",
        "LEGENDARY: the main villain(s) and their true forms, figures the whole story turns on, top optional bosses (at most 4).",
        "DEITY: at most 3: the strongest beings in that world (the final form, the hardest optional bosses, gods).",
    ).joinToString("\n")

    /**
     * The draft request (D535 + D547 step 1). [name] and [type] are the only facts about the owner that leave the phone.
     * The answer format is fixed here and checked by [parse].
     */
    fun draftBrief(name: String, type: MediaType): String = """
        |Look up the ${type.label.lowercase()} "${clean(name)}" on the web. List its characters, creatures and bosses as
        |collectible cards: 5 to 30 entries (fewer for a small story, never filler), in story order.
        |Tier guide:
        |$GUIDE
        |Answer with JSON only: {"cards":[{"name":"...","tier":"COMMON|RARE|VERY_RARE|EPIC|LEGENDARY|DEITY",
        |"pos":0-100 (story position where the figure first matters),"spoiler":true|false,"why":"one line","src":["link"]}]}
        """.trimMargin()

    /** The check request (D547 step 2): the same guide and the draft; an independent lookup of every tier. */
    fun checkBrief(name: String, type: MediaType, draft: List<Entry>): String = """
        |Check these card tiers for the ${type.label.lowercase()} "${clean(name)}" with your own web lookup.
        |Tier guide:
        |$GUIDE
        |Draft: ${Json.encodeToString(JsonArray.serializer(), JsonArray(draft.map { it.json() }))}
        |Answer with JSON only, the same entries in the same order with your tier, reason and sources.
        """.trimMargin()

    /** D547 step 3: the re-ask for entries two tiers or more apart, with both reasons. */
    fun reaskBrief(name: String, type: MediaType, gaps: List<Pair<Entry, Entry>>): String = """
        |For the ${type.label.lowercase()} "${clean(name)}", two checks disagree strongly on these tiers. Decide each once.
        |Tier guide:
        |$GUIDE
        |${gaps.joinToString("\n") { (a, b) -> "- ${a.name}: ${a.tier} (${a.why}) vs ${b.tier} (${b.why})" }}
        |Answer with JSON only: {"cards":[...]} with exactly these entries, in this order.
        """.trimMargin()

    /** D651 rule 1: the stable key of a title's list request (round 1, or 2 after a malformed answer). */
    fun listKey(item: Long, round: Int): String = "media-list.$item.r$round"

    /**
     * D651 rule 1: the titles that want a list now: started (part A's start) and not finished (review C1: a finished
     * backlog never asks), no list yet, room left under
     * [MediaCards.MAX_TITLES], oldest id first. A title asked today ([lastTry] = its last try's day) waits for tomorrow.
     */
    fun wanted(st: RpgState, items: List<Item>, day: String, lastTry: Map<Long, String> = emptyMap()): List<Item> {
        val sets = st.cards.media.sets
        val room = (MediaCards.MAX_TITLES - sets.size).coerceAtLeast(0)
        return items.filter { it.id > 0 && it.id !in sets && it.status != Status.FINISHED && it.finishedAt == null && MediaCards.stepOf(it) != null && lastTry[it.id] != day }
            .sortedBy { it.id }.take(room)
    }

    private fun clean(s: String) = s.replace(Regex("[\\p{Cntrl}\"]"), " ").trim().take(120)

    /** One card as an AI answered it. [pos] = the story position (0–100 %), [src] = 0–2 links. */
    data class Entry(val name: String, val tier: Rarity, val pos: Int, val spoiler: Boolean, val why: String, val src: List<String>) {
        fun json() = JsonObject(mapOf(
            "name" to JsonPrimitive(name), "tier" to JsonPrimitive(tier.name), "pos" to JsonPrimitive(pos),
            "spoiler" to JsonPrimitive(spoiler), "why" to JsonPrimitive(why), "src" to JsonArray(src.map { JsonPrimitive(it) }),
        ))
    }

    sealed interface Parsed {
        data class Ok(val entries: List<Entry>) : Parsed
        data class Bad(val why: String) : Parsed
    }

    // Review C1: also Unicode format and line/paragraph separators (bidi overrides, zero-width marks).
    private val CTRL = Regex("[\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}]")
    private val LINK = Regex("^https://[^\\s\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}]{4,}$")

    /**
     * A strict reading of an answer (D651 rule 3): an object with `cards`, 1..30 entries (a draft needs at least
     * [MIN_CARDS]), every field present and in range, names unique (ignoring case). Anything else refuses the whole answer.
     */
    fun parse(text: String, min: Int = MIN_CARDS): Parsed {
        if (text.length > MAX_ANSWER) return Parsed.Bad("answer too long")
        val root = runCatching { Json.parseToJsonElement(text.trim()) }.getOrNull() as? JsonObject ?: return Parsed.Bad("not a JSON object")
        val arr = root["cards"] as? JsonArray ?: return Parsed.Bad("no cards")
        if (arr.size < min || arr.size > MediaCards.MAX_CARDS) return Parsed.Bad("wrong number of cards")
        val out = ArrayList<Entry>()
        for (e in arr) {
            val o = e as? JsonObject ?: return Parsed.Bad("a card that isn't an object")
            val name = (o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return Parsed.Bad("a card without a name")
            if (name.isEmpty() || name.length > MediaCards.MAX_NAME || CTRL.containsMatchIn(name)) return Parsed.Bad("a card with an invalid name")
            val tierText = (o["tier"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return Parsed.Bad("a card without a tier")
            val tier = Rarity.entries.firstOrNull { it.name == tierText } ?: return Parsed.Bad("a card with an unknown tier")
            val pos = (o["pos"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: return Parsed.Bad("a card without a story position")
            if (pos !in 0..100) return Parsed.Bad("a story position out of range")
            val spoiler = (o["spoiler"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: return Parsed.Bad("a card without its spoiler flag")
            val why = (o["why"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return Parsed.Bad("a card without a reason")
            if (why.isEmpty() || why.length > MAX_REASON || CTRL.containsMatchIn(why)) return Parsed.Bad("a card with an invalid reason")
            val srcArr = o["src"] as? JsonArray ?: return Parsed.Bad("a card without sources")
            if (srcArr.size > MAX_LINKS) return Parsed.Bad("a card with too many sources")
            val src = srcArr.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return Parsed.Bad("an invalid source") }
            if (src.any { it.length > MAX_LINK || !LINK.matches(it) }) return Parsed.Bad("an invalid source")
            out += Entry(name, tier, pos, spoiler, why, src)
        }
        if (out.map { it.name.lowercase() }.toSet().size != out.size) return Parsed.Bad("a repeated card")
        return Parsed.Ok(out)
    }

    /** The result of [settle]: the settled list, or the entries (draft, check) that must be asked again once. */
    sealed interface Settled {
        data class Done(val entries: List<Entry>) : Settled
        data class Ask(val gaps: List<Pair<Entry, Entry>>) : Settled
        data class Bad(val why: String) : Settled
    }

    /**
     * D547 step 3 / D652. [check] must name the same cards in the same order (else refused: asked again as a whole).
     * Same tier: stands. One tier apart: the check's tier only when it cites a source, else the draft's. Two or more apart:
     * asked again once ([reask] = that answer, same entries in order); without a usable answer, the lower tier stands.
     * Position, spoiler and name always come from the draft (the check only judges tiers).
     */
    fun settle(draft: List<Entry>, check: List<Entry>, reask: List<Entry>? = null): Settled {
        if (check.size != draft.size || check.zip(draft).any { (c, d) -> !c.name.equals(d.name, ignoreCase = true) }) return Settled.Bad("the check names other cards")
        val gaps = draft.indices.filter { kotlin.math.abs(draft[it].tier.ordinal - check[it].tier.ordinal) >= 2 }
        if (gaps.isNotEmpty() && reask == null) return Settled.Ask(gaps.map { draft[it] to check[it] })
        val again = reask?.takeIf { r -> r.size == gaps.size && r.zip(gaps).all { (a, i) -> a.name.equals(draft[i].name, ignoreCase = true) } }
        return Settled.Done(draft.indices.map { i ->
            val d = draft[i]; val c = check[i]
            val gap = kotlin.math.abs(d.tier.ordinal - c.tier.ordinal)
            when {
                gap == 0 -> d
                gap == 1 -> if (c.src.isNotEmpty()) d.copy(tier = c.tier, why = c.why, src = c.src) else d
                else -> {
                    val a = again?.get(gaps.indexOf(i))
                    // Review C1: the re-ask decides between the two verdicts (clamped to their range), never a third tier.
                    if (a != null) d.copy(tier = Rarity.entries[a.tier.ordinal.coerceIn(minOf(d.tier.ordinal, c.tier.ordinal), maxOf(d.tier.ordinal, c.tier.ordinal))], why = a.why, src = a.src.ifEmpty { d.src })
                    else if (c.tier.ordinal < d.tier.ordinal) d.copy(tier = c.tier, why = c.why, src = c.src) else d
                }
            }
        })
    }

    /**
     * A settled list as part A's frozen cards: story order (position, then the answer's order), ords 1..n, the step is the
     * 20 % floor of the position, at most [MediaCards.MAX_DEITY] Deity and [MediaCards.MAX_LEGENDARY] Legendary (the
     * earliest extra ones in story order step down a tier, D652). Routes are set by [MediaCards.install] (D633).
     */
    fun cards(entries: List<Entry>): List<MediaCard> {
        val ordered = entries.withIndex().sortedWith(compareBy({ it.value.pos }, { it.index })).map { it.value }.take(MediaCards.MAX_CARDS)
        // Review C1: each extra card steps down ONE tier only: the Legendary cap steps the list's own Legendary cards first
        // (earliest first) and a Deity that was just stepped down only when no other Legendary is left.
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
            MediaCard(i + 1, e.name, e.tier.name, (e.pos / 20) * 20, MediaCards.EARNED, spoiler = e.spoiler)
        }
    }
}

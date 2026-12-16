package com.hobbies.tracker.museum

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StickerSet
import com.hobbies.tracker.rpg.Stickers
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * P6-08 (save-free part of P6-08+09; design `reports/P6-08-09_design.md` §3.3, FQ02, D08, D262): the permanent themed
 * collections. The catalog is a versioned file (`assets/collections/catalog.json`): each set has a slug (its future
 * stable id `col:<slug>`) and a definition version `v`. Progress is DERIVED from saved history every time, never stored,
 * so there is no start, end, deadline or season, and offline time or a clock change loses nothing (B43-T01).
 *
 * Nothing here claims, pays, stamps or stores anything. The P6-09 save-chain build adds the `col:<slug>:<milestone>`
 * claims from `stable.collectionsFrom`, the `colDone` completion marks, the opt-out field and the gold gift (D263); it
 * reuses these counting rules so they exist once. Rules for that build (D441):
 * - Only things the owner can't change after the fact count: finishes, real boss wins, replays, owned cards, grown
 *   companions. A rating, note or favourite never counts (B38-T01: editing them pays nothing), so there is no rule kind
 *   for them.
 * - A milestone is named by its [Set.keys] entry (`col:<slug>:<key>`): a number for counted milestones, `all` for an
 *   "every member" set, so a set whose size changes in a later app version (more card pictures) keeps the same id and
 *   never pays twice; changing which members count needs a new definition version `v`.
 * - Rule 5: claims only for events at or after `collectionsFrom`; kinds without event dates (owned cards, companion
 *   forms) need the activation baseline that design §3.3 describes, never the live count alone.
 */
object Collections {
    /** The file a phone reads (inside the app's assets). */
    const val ASSET = "collections/catalog.json"

    /** The monument a complete set will raise in the village (shape only; tier glow from the set's size). */
    enum class Monument(val label: String) { OBELISK("Obelisk"), STATUE("Statue"), ARCH("Arch"), SHRINE("Shrine"), TOWER("Tower") }

    @Serializable
    data class Rule(
        val kind: String,
        val type: String? = null,
        val types: List<String> = emptyList(),
        val set: String? = null,
    )

    @Serializable
    data class Def(
        val slug: String,
        val v: Int,
        val name: String,
        val blurb: String,
        val rule: Rule,
        val milestones: List<Int> = emptyList(),
        /** True: one milestone = every member (its size comes from the game's own data, e.g. a card set's size). */
        val all: Boolean = false,
        val monument: String = "OBELISK",
    ) {
        /** The future stable id (D262): `col:<slug>`; the definition version is separate, so claims survive a v2. */
        val id: String get() = "col:$slug"
    }

    @Serializable
    data class Catalog(val version: Int, val sets: List<Def>)

    /** A set with its resolved milestones (ascending, at least one) and monument. */
    data class Set(val def: Def, val milestones: List<Int>, val monument: Monument) {
        /** Stable milestone keys (parallel to [milestones]): the number itself, or `all` for an "every member" set. */
        val keys: List<String> get() = if (def.all) listOf(ALL) else milestones.map { it.toString() }
    }

    data class Progress(val set: Set, val have: Int) {
        val need: Int get() = set.milestones.last()
        val complete: Boolean get() = have >= need
        val crossed: List<Int> get() = set.milestones.filter { it <= have }
        val next: Int? get() = set.milestones.firstOrNull { it > have }
        /** Display tier of the set (and its monument's glow), from its size. Display only: pays nothing. */
        val tier: Rarity get() = when {
            need >= 25 -> Rarity.DEITY; need >= 10 -> Rarity.LEGENDARY; need >= 6 -> Rarity.EPIC
            need >= 4 -> Rarity.VERY_RARE; need >= 2 -> Rarity.RARE; else -> Rarity.COMMON
        }
    }

    const val KIND_FINISH = "finish"; const val KIND_MOMENTS = "moments"; const val KIND_BOSS = "boss"
    const val KIND_REPLAY = "replay"; const val KIND_COMPANIONS = "companions"; const val KIND_CARDS = "cards"
    /** No kind reads ratings, notes or favourites: those are freely editable and must never count (B38-T01). */
    val KINDS = setOf(KIND_FINISH, KIND_MOMENTS, KIND_BOSS, KIND_REPLAY, KIND_COMPANIONS, KIND_CARDS)
    const val ALL = "all"

    /** Core moments only: Kobo can be switched off (D100), so it never blocks a set. */
    val CORE_MOMENTS = listOf(Moment.CAR, Moment.QUICK, Moment.DECK, Moment.BIG_SCREEN, Moment.BEDTIME)

    private val slugRx = Regex("[a-z0-9]+(-[a-z0-9]+)*")
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): Catalog = json.decodeFromString(Catalog.serializer(), text)

    /**
     * Problems in a catalog file (empty = fine). Checked by a unit test on the shipped file; at run time a set with a
     * problem is left out (never shown half-working) instead of breaking the museum.
     */
    fun problems(c: Catalog): List<String> {
        val out = ArrayList<String>()
        if (c.version < 1) out += "catalog version"
        c.sets.groupBy { it.slug }.filterValues { it.size > 1 }.keys.forEach { out += "duplicate $it" }
        c.sets.forEach { d -> problem(d)?.let { out += "${d.slug}: $it" } }
        return out
    }

    fun problem(d: Def): String? = when {
        !slugRx.matches(d.slug) || d.slug.length > 40 -> "slug"
        d.v < 1 -> "version"
        d.name.isBlank() -> "name"
        d.rule.kind !in KINDS -> "rule kind"
        d.all == d.milestones.isNotEmpty() -> "milestones or all (one of them)"
        d.milestones.any { it < 1 } || d.milestones != d.milestones.distinct().sorted() -> "milestones must rise"
        runCatching { Monument.valueOf(d.monument) }.isFailure -> "monument"
        (d.rule.types + listOfNotNull(d.rule.type)).any { t -> MediaType.entries.none { it.name == t } } -> "type"
        d.rule.kind == KIND_CARDS && StickerSet.entries.none { it.name == d.rule.set } -> "card set"
        d.all && d.rule.kind !in setOf(KIND_MOMENTS, KIND_CARDS) -> "all needs a known size"
        else -> null
    }

    /**
     * The sets that can be shown, in catalog order. Fails closed per set: a set with a problem is left out, and so is
     * EVERY set whose slug appears more than once (which one is meant can't be known, and its future claim id would be
     * ambiguous).
     */
    fun sets(c: Catalog): List<Set> {
        val dup = c.sets.groupBy { it.slug }.filterValues { it.size > 1 }.keys
        return c.sets.filter { it.slug !in dup && problem(it) == null }.map { d -> resolve(d) }
    }

    private fun resolve(d: Def): Set {
        val size = when (d.rule.kind) {
            KIND_MOMENTS -> CORE_MOMENTS.size
            KIND_CARDS -> StickerSet.entries.first { it.name == d.rule.set }.let { Stickers.inSet(it).size }.coerceAtLeast(1)
            else -> 0
        }
        return Set(d, if (d.all) listOf(size) else d.milestones, Monument.valueOf(d.monument))
    }

    /**
     * Derived progress of every set. Pure: the same saved history always gives the same numbers, whenever and wherever
     * it runs. Counts only real achievements: titles finished at least once (also while a replay runs), real boss wins
     * (no catch-up wins, no rollout-made fights), kept replay records, owned cards, companions in their final form.
     */
    fun progress(sets: List<Set>, items: List<Item>, hero: RpgState?): List<Progress> {
        val fin = HistoryIndex.finishedTitles(items, hero)
        val done = fin.map { it.item }
        val bossWins = hero?.stable?.encounters?.values?.flatten()?.count { it.state == Encounters.WON && it.cause != Encounters.CATCH_UP && !it.legacy } ?: 0
        val replays = hero?.stable?.runs?.values?.sumOf { tr -> tr.records.count { it.run > 1 && !it.withdrawn } } ?: 0
        val grown = hero?.stable?.companions?.values?.count { Companions.drawable(it) && it.form == it.forms - 1 } ?: 0
        val owned = hero?.stickers.orEmpty().filterValues { it > 0 }.keys
        return sets.map { s ->
            val r = s.def.rule
            val have = when (r.kind) {
                KIND_FINISH -> {
                    val types = (r.types + listOfNotNull(r.type)).toSet()
                    done.count { types.isEmpty() || it.type.name in types }
                }
                KIND_MOMENTS -> CORE_MOMENTS.count { m -> done.any { it.moment == m } }
                KIND_BOSS -> bossWins
                KIND_REPLAY -> replays
                KIND_COMPANIONS -> grown
                KIND_CARDS -> StickerSet.entries.first { it.name == r.set }.let { set -> Stickers.inSet(set).count { it.id in owned } }
                else -> 0
            }
            Progress(s, have)
        }
    }
}

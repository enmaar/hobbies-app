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
 * - Claim ids (P6-09, [com.hobbies.tracker.rpg.CollectionBook]): `col:<slug>:<n>` for a counted milestone on the way and
 *   `col:<slug>:done` for the completion, so a set whose size changes in a later app version (more card pictures) keeps
 *   its completion id and never pays twice; changing which members count needs a new definition version `v`.
 *   ([Set.keys] stays the display key: a number, or `all` for an "every member" set.)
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
    fun progress(sets: List<Set>, items: List<Item>, hero: RpgState?): List<Progress> =
        sets.zip(times(sets, items, hero)) { s, t -> Progress(s, t.size) }

    /**
     * P6-09 (D441, rule 5): for every set, the moment each counted member was achieved, oldest first; 0 = not known
     * (counts as "before records": it never makes a milestone pay). Milestone m of a set was crossed at `times[m - 1]`.
     * The same members as [progress], always: a finish is its title's first known finish (the earliest of the title's
     * own finish time and its kept run records), a moment its earliest finished title, a boss win its win time, a replay
     * its record's finish, a companion its first final-form evolution, a card its earliest record or fold (0 when that is an
     * import, an Undo's spare or a legacy count: ChatGPT F02/F05).
     */
    fun times(sets: List<Set>, items: List<Item>, hero: RpgState?): List<List<Long>> {
        val recs = hero?.stable?.runs?.values?.flatMap { it.records }.orEmpty().filter { !it.withdrawn }.groupBy { it.itemId }
        // P6-09 reviews A-F1 / B-F1: a title is dated by its EARLIEST known finish, withdrawn records included, so moving
        // an old finished title back to reading and finishing it again never re-dates it after the collection clock.
        val everRecs = hero?.stable?.runs?.values?.flatMap { it.records }.orEmpty().groupBy { it.itemId }
        val fin = HistoryIndex.finishedTitles(items, hero)
        fun firstFinish(i: Item): Long {
            val known = listOfNotNull(i.finishedAt?.takeIf { it > 0 }) + everRecs[i.id].orEmpty().map { it.finishedAt }.filter { it > 0 }
            // A title finished with no known time counts as before records.
            return if (i.status == com.hobbies.tracker.data.Status.FINISHED && i.finishedAt == null && recs[i.id].isNullOrEmpty()) 0L else known.minOrNull() ?: 0L
        }
        val finishAt = fin.associate { it.item to firstFinish(it.item) }
        val bossWins = hero?.stable?.encounters?.values?.flatten().orEmpty()
            .filter { it.state == Encounters.WON && it.cause != Encounters.CATCH_UP && !it.legacy }.map { it.wonAt.coerceAtLeast(0) }
        val replays = hero?.stable?.runs?.values?.flatMap { tr -> tr.records.filter { it.run > 1 && !it.withdrawn } }.orEmpty().map { it.finishedAt.coerceAtLeast(0) }
        val grown = hero?.stable?.companions?.values.orEmpty().filter { Companions.drawable(it) && it.form == it.forms - 1 }
            .map { c -> c.evos.filter { it.form == c.forms - 1 }.minOfOrNull { it.at }?.takeIf { e -> e > 0 && c.evos.none { it.form == c.forms - 1 && it.base } } ?: 0L }
        val owned = hero?.stickers.orEmpty().filterValues { it > 0 }.keys
        val book = hero?.cards
        // ChatGPT F02 / F05: a card is dated by its EARLIEST evidence. Copies that were not earned here (an `import` or
        // reconcile after a replacement or restore, an Undo giving spares back, legacy counts) are "unknown, before
        // records": when one of them is the earliest evidence, the card is 0. Folded gains keep their first date.
        fun cardAt(id: String): Long {
            if (book == null || book.from <= 0 || (book.legacy[id] ?: 0) > 0) return 0L
            val ev = book.acq.filter { it.card == id }.map { it.src to it.at } +
                book.folded.filter { it.card == id && it.n > 0 && !it.src.startsWith("-") }.map { it.src to it.first }
            val first = ev.minByOrNull { it.second } ?: return 0L
            return if (first.first in UNKNOWN_CARD_SOURCES || first.second <= 0) 0L else first.second
        }
        return sets.map { s ->
            val r = s.def.rule
            val t: List<Long> = when (r.kind) {
                KIND_FINISH -> {
                    val types = (r.types + listOfNotNull(r.type)).toSet()
                    finishAt.filterKeys { types.isEmpty() || it.type.name in types }.values.toList()
                }
                KIND_MOMENTS -> CORE_MOMENTS.mapNotNull { m -> finishAt.filterKeys { it.moment == m }.values.minOrNull() }
                KIND_BOSS -> bossWins
                KIND_REPLAY -> replays
                KIND_COMPANIONS -> grown
                KIND_CARDS -> StickerSet.entries.first { it.name == r.set }.let { set -> Stickers.inSet(set).filter { it.id in owned }.map { cardAt(it.id) } }
                else -> emptyList()
            }
            t.sorted()
        }
    }

    /** Card sources that are not an earning here (their time is when they were booked, not earned): never a date. */
    val UNKNOWN_CARD_SOURCES = setOf("import", "undo", "legacy")

    /**
     * P6-09: the catalog the phone ships, parsed once at start-up ([com.hobbies.tracker.HobbiesApp]); empty until then and
     * in tests that don't set it. The reward round reads it: no catalog = no collection rewards (fails closed).
     */
    @Volatile var shipped: List<Set> = emptyList()

    /** Reads the shipped catalog into [shipped] (app start). */
    fun loadShipped(ctx: android.content.Context) {
        shipped = sets(parse(ctx.assets.open(ASSET).bufferedReader().use { it.readText() }))
    }
}

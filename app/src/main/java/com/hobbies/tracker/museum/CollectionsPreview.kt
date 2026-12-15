package com.hobbies.tracker.museum

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StickerSet
import com.hobbies.tracker.rpg.Stickers

/**
 * P6-08p (proof, Hobbies Test only; design P6-09 §3.3): a few permanent themed sets with their progress DERIVED from
 * saved history. Proof only: nothing is claimed, paid or stored (the real P6-09 adds `col:<slug>` claims from
 * `collectionsFrom` and `colDone` marks; D262/D263). No start, end or deadline exists (FQ02).
 */
object CollectionsPreview {
    /** A milestone: [need] members done. The last milestone completes the set. */
    data class Set(val slug: String, val name: String, val blurb: String, val milestones: List<Int>, val monument: Monument)

    /** The village monument shown once a set is complete (shape and tier are display only). */
    enum class Monument(val label: String) { OBELISK("Obelisk"), STATUE("Statue"), ARCH("Arch"), SHRINE("Shrine"), TOWER("Tower") }

    data class Progress(val set: Set, val have: Int, val crossed: List<Int>) {
        val need: Int get() = set.milestones.last()
        val complete: Boolean get() = have >= need
        val next: Int? get() = set.milestones.firstOrNull { it > have }
        /** The monument's display tier grows with the set's size (proof mapping, numbers card D263 decides later). */
        val tier: Rarity get() = when {
            need >= 20 -> Rarity.DEITY; need >= 10 -> Rarity.LEGENDARY; need >= 6 -> Rarity.EPIC
            need >= 4 -> Rarity.VERY_RARE; need >= 2 -> Rarity.RARE; else -> Rarity.COMMON
        }
    }

    /** Core moments only: Kobo can be switched off (D100), so it never blocks a set. */
    private val coreMoments = listOf(Moment.CAR, Moment.QUICK, Moment.DECK, Moment.BIG_SCREEN, Moment.BEDTIME)

    fun catalog(): List<Set> = listOf(
        Set("manga-shelf", "Manga shelf", "Finish manga, any time", listOf(1, 3, 5, 10), Monument.TOWER),
        Set("every-corner", "Every corner", "Finish a title in each moment", listOf(coreMoments.size), Monument.ARCH),
        Set("boss-hunter", "Boss hunter", "Win boss fights", listOf(1, 5, 10), Monument.STATUE),
        Set("five-stars", "Five-star shelf", "Titles you rated ★★★★★", listOf(1, 3, 10), Monument.SHRINE),
        Set("second-run", "Second run", "Finish a title again", listOf(1, 3), Monument.OBELISK),
    ) + StickerSet.entries.map { s ->
        Set("cards-${s.name.lowercase()}", s.title, "Every ${s.short} card", listOf(Stickers.inSet(s).size.coerceAtLeast(1)), Monument.SHRINE)
    }

    /** Derived progress of every set. Pure: no time limit, no stored state. */
    fun progress(items: List<Item>, hero: RpgState?): List<Progress> {
        // Titles finished at least once (a title being replayed keeps counting).
        val fin = HistoryIndex.finishedTitles(items, hero)
        val done = fin.map { it.item }
        // Real boss wins only: no catch-up wins, no rollout-made (legacy) fights.
        val bossWins = hero?.stable?.encounters?.values?.flatten()?.count { it.state == Encounters.WON && it.cause != Encounters.CATCH_UP && !it.legacy } ?: 0
        val replays = hero?.stable?.runs?.values?.sumOf { tr -> tr.records.count { it.run > 1 && !it.withdrawn } } ?: 0
        val owned = hero?.stickers.orEmpty().filterValues { it > 0 }.keys
        return catalog().map { set ->
            val have = when (set.slug) {
                "manga-shelf" -> done.count { it.type == MediaType.MANGA }
                "every-corner" -> coreMoments.count { m -> done.any { it.moment == m } }
                "boss-hunter" -> bossWins
                "five-stars" -> fin.count { it.rating == 5 }
                "second-run" -> replays
                else -> StickerSet.entries.firstOrNull { "cards-${it.name.lowercase()}" == set.slug }?.let { s -> Stickers.inSet(s).count { it.id in owned } } ?: 0
            }
            Progress(set, have, set.milestones.filter { it <= have })
        }
    }
}

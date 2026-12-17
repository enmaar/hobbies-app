package com.hobbies.tracker.museum

import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.story.StoryView
import com.hobbies.tracker.story.VisibleFact
import com.hobbies.tracker.story.VisibleNode

/**
 * P6-08 (save-free part of P6-08+09; design `reports/P6-08-09_design.md` §3.1–3.2, D261, D264, D265): the museum's
 * read model. Everything here is a pure function of what is already saved: it never writes, pays, claims or stores, and
 * editing a rating, note, quote or favourite changes what is SHOWN only (no reward reads these).
 *
 * **Switch:** the museum replaces the Hall of Fame where [enabled]. The P6-08+09 save part switches it on in the real app
 * together with the collection rewards ([com.hobbies.tracker.rpg.CollectionBook.ON]): one switch, so the real app never
 * shows collections without their rewards, or the other way round.
 */
object Museum {
    val enabled: Boolean get() = enabledFor(BuildConfig.IS_TEST)
    fun enabledFor(isTest: Boolean): Boolean = isTest || com.hobbies.tracker.rpg.CollectionBook.ON

    // ------------------------------------------------------------------ totals (B39-T02)

    /**
     * Reward totals as the museum shows them. [fromLedger] is the ledger's own sum (checkpoint + every entry) and
     * [balances] is the hero as saved: the museum shows the ledger's numbers and says plainly when the two differ
     * ([balanced] false), never hiding or "fixing" a difference. [beforeRecords]: gold earned before the ledger started
     * (its checkpoint), shown as "before records" instead of being spread over invented dates.
     */
    data class Totals(
        val started: Boolean,
        val goldEarned: Int,
        val beforeRecords: Int,
        val cards: Int,
        val shards: Int,
        val rewards: Int,
        val corrections: Int,
        val finished: Int,
        /** Real boss wins (true finishes); catch-up wins are counted apart, like the galleries and "Boss hunter". */
        val bossWins: Int,
        val catchUps: Int,
        val balanced: Boolean,
        /** Older entries were folded into the checkpoint: [beforeRecords] then also holds summarised records. */
        val folded: Boolean = false,
    )

    fun totals(items: List<Item>, hero: RpgState?): Totals {
        val finished = HistoryIndex.finishedTitles(items, hero).size
        val won = hero?.stable?.encounters?.values?.flatten()?.filter { it.state == Encounters.WON && !it.legacy }.orEmpty()
        val wins = won.count { it.cause != Encounters.CATCH_UP }
        val catchUps = won.size - wins
        if (hero == null || hero.ledger.version < Ledger.VERSION)
            return Totals(false, hero?.goldEarned ?: 0, hero?.goldEarned ?: 0, 0, 0, 0, 0, finished, wins, catchUps, true)
        val l = hero.ledger
        val sum = Ledger.expected(l)
        val audit = Ledger.audit(hero)
        val gained = l.entries.sumOf { e -> e.d.stickers.values.filter { it > 0 }.sum() }
        return Totals(
            started = true,
            goldEarned = sum.earned,
            beforeRecords = l.cp?.bal?.earned ?: 0,
            cards = gained,
            shards = sum.shards,
            rewards = l.entries.count { it.cls != Ledger.SPEND && it.cls != Ledger.CORRECTION && it.cls != Ledger.DRIFT && it.cls != Ledger.COMP && it.link == null },
            corrections = l.entries.count { it.cls == Ledger.CORRECTION || it.link != null },
            finished = finished,
            bossWins = wins,
            catchUps = catchUps,
            balanced = audit.ok && audit.overPaid.isEmpty() && audit.unclaimed.isEmpty(),
            folded = (l.cp?.folded ?: 0) > 0,
        )
    }

    // ------------------------------------------------------------------ favourites (personal shelves, no competition)

    /**
     * The personal favourites shelf: titles the owner marked as favourite (the existing item flag, backup v8; no new
     * stored data) that were finished at least once, best rated first, then the newest finish. No ranking against
     * anyone else, no score.
     */
    fun favourites(items: List<Item>, hero: RpgState?): List<HistoryIndex.Finished> =
        HistoryIndex.finishedTitles(items, hero).filter { it.item.isFavorite }
            .sortedWith(compareByDescending<HistoryIndex.Finished> { it.rating ?: 0 }.thenByDescending { lastFinish(it.item, hero) }.thenBy { it.item.id })

    /** The newest finish of a title (its own, or its newest kept completion record while a replay runs); 0 if unknown. */
    fun lastFinish(i: Item, hero: RpgState?): Long =
        maxOf(i.finishedAt ?: 0L, hero?.stable?.runs?.get(i.id.toString())?.records?.filter { !it.withdrawn }?.maxOfOrNull { it.finishedAt } ?: 0L)

    // ------------------------------------------------------------------ trophy room sort/filter (B38-T02)

    enum class Sort(val label: String) { NEWEST("Newest"), OLDEST("Oldest"), RATING("Rating"), TITLE("A–Z") }

    fun trophies(items: List<Item>, hero: RpgState?, sort: Sort, family: com.hobbies.tracker.data.MediaType? = null, minRating: Int? = null): List<HistoryIndex.Finished> {
        val base = HistoryIndex.finishedTitles(items, hero).filter { (family == null || it.item.type == family) && (minRating == null || (it.rating ?: 0) >= minRating) }
        // Unknown finish times go last in both date orders (never guessed); ties by id, so the order is stable.
        val known = compareBy<HistoryIndex.Finished> { if (lastFinish(it.item, hero) == 0L) 1 else 0 }
        return base.sortedWith(when (sort) {
            Sort.NEWEST -> known.thenByDescending { lastFinish(it.item, hero) }.thenBy { it.item.id }
            Sort.OLDEST -> known.thenBy { lastFinish(it.item, hero) }.thenBy { it.item.id }
            Sort.RATING -> compareByDescending<HistoryIndex.Finished> { it.rating ?: 0 }.thenByDescending { lastFinish(it.item, hero) }.thenBy { it.item.id }
            Sort.TITLE -> compareBy<HistoryIndex.Finished> { it.item.title.lowercase() }.thenBy { it.item.id }
        })
    }

    /** True for an item that the trophy room counts (finished now, or with a kept completion record). */
    fun isTrophy(i: Item, hero: RpgState?): Boolean =
        i.status == Status.FINISHED || hero?.stable?.runs?.get(i.id.toString())?.records?.any { !it.withdrawn } == true

    // ------------------------------------------------------------------ codex (spoiler wall, AC 4)

    /** Codex sections in reading order; a fact of an unknown kind goes to "Other" (never dropped silently). */
    val CODEX_SECTIONS = listOf(
        "character" to "Characters", "place" to "Places", "faction" to "Factions", "magic" to "Magic",
        "artifact" to "Artifacts", "event" to "Events", "mystery" to "Mysteries",
    )

    data class CodexSection(val kind: String, val title: String, val facts: List<VisibleFact>)

    /**
     * The story encyclopedia, built ONLY from [StoryView] (the spoiler wall, P5-01 D170): a locked fact or chapter is not
     * in the view, so it can never be listed, searched or exported here. [query] searches the same visible text only.
     */
    fun codex(view: StoryView, query: String = ""): List<CodexSection> {
        val q = query.trim().lowercase()
        val facts = view.facts.filter { q.isEmpty() || it.text.lowercase().contains(q) }
        val known = CODEX_SECTIONS.map { it.first }.toSet()
        val out = CODEX_SECTIONS.map { (k, t) -> CodexSection(k, t, facts.filter { it.kind == k }.sortedBy { it.text.lowercase() }) }
            .filter { it.facts.isNotEmpty() }
        val other = facts.filter { it.kind !in known }.sortedBy { it.text.lowercase() }
        return if (other.isEmpty()) out else out + CodexSection("other", "Other", other)
    }

    /** Unlocked chapters (from the same view), in story order. */
    fun chapters(view: StoryView): List<VisibleNode> = view.nodes
}

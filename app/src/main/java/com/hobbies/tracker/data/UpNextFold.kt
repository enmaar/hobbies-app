package com.hobbies.tracker.data

/**
 * D973 (owner pick 10, 2026-12-24): Up next shows the top 3 of each moment's queue; the rest waits folded under
 * "Later (n)", one tap away. Fewer choices, faster pick. Nothing moves, nothing is deleted: the queue order is unchanged
 * and every title stays reachable (unfold, search, filters). Display only.
 */
object UpNextFold {
    const val SHOWN = 3

    /** (shown, later): Up next titles past the first [SHOWN] of their own moment's queue go to later; the rest keep their place and order. */
    fun split(list: List<Item>): Pair<List<Item>, List<Item>> {
        val later = list.filter { it.place == Place.UP_NEXT }.groupBy { it.moment }
            .flatMap { (_, q) -> q.sortedBy { it.queueOrder }.drop(SHOWN) }.map { it.id }.toSet()
        if (later.isEmpty()) return list to emptyList()
        return list.filterNot { it.id in later } to list.filter { it.id in later }
    }

    /** What TalkBack says for the fold button. */
    fun spoken(n: Int, open: Boolean): String = if (open) "Show only the top $SHOWN Up next titles" else "Show $n more Up next titles"

    /** "Later (21)". */
    fun label(n: Int, open: Boolean): String = if (open) "Show only the top $SHOWN" else "Later ($n)"
}

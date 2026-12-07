package com.hobbies.tracker.data

/**
 * B13: which moments Home shows and in what order. Pure, so it is unit-tested. It only decides the display: no title
 * is moved, changed or deleted, every moment keeps its one current title and its Up next queue, and hidden moments
 * stay in Library and search.
 */
object HomeOrder {
    /**
     * The moments Home shows, top to bottom. Smart: [recommended] (the moment that fits right now) first when it is
     * visible, then your order. Your order: exactly your order. Hidden moments are left out.
     */
    fun visible(ui: UiPrefs, recommended: Moment?): List<Moment> {
        val shown = ui.moments.filter { it !in ui.outMoments } // P4-03: switched-off moments too
        return if (ui.order == HomeOrderMode.SMART && recommended != null && recommended in shown) listOf(recommended) + (shown - recommended)
        else shown
    }

    /** Your order with [m] moved [delta] places (−1 = up, +1 = down), kept inside the list. */
    fun move(ui: UiPrefs, m: Moment, delta: Int): UiPrefs {
        val list = ui.moments.toMutableList()
        val from = list.indexOf(m)
        val to = (from + delta).coerceIn(0, list.lastIndex)
        if (from < 0 || from == to) return ui
        list.add(to, list.removeAt(from))
        return ui.copy(momentOrder = list.map { it.name })
    }

    /** Your order set to [order] (e.g. after a drag). Anything missing is added at the end, duplicates are dropped. */
    fun reorder(ui: UiPrefs, order: List<Moment>): UiPrefs = ui.copy(momentOrder = (order + Moment.entries).distinct().map { it.name })

    /** Shows or hides [m]. The last visible moment can't be hidden (Home is never empty). */
    fun setHidden(ui: UiPrefs, m: Moment, hide: Boolean): UiPrefs {
        val now = ui.hiddenMoments
        val next = if (hide) now + m else now - m
        if ((next + ui.offMoments).size >= Moment.entries.size) return ui
        return ui.copy(hidden = ui.moments.filter { it in next }.map { it.name })
    }

    /** True when [m] may be hidden now (it is not the last one shown). */
    fun canHide(ui: UiPrefs, m: Moment): Boolean = m in ui.hiddenMoments || (ui.hiddenMoments + ui.offMoments + m).size < Moment.entries.size

    /** Back to the classic order, Smart, everything shown. */
    fun reset(ui: UiPrefs): UiPrefs = ui.copy(homeOrder = HomeOrderMode.SMART.name, momentOrder = UiPrefs.DEFAULT_ORDER, hidden = emptyList())

    /** The moments the Continue bar may suggest: the ones with a current title that are not hidden or switched off (P4-03). */
    fun continueCandidates(ui: UiPrefs, activeMoments: Set<Moment>): Set<Moment> = activeMoments - ui.outMoments
}

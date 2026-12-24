package com.hobbies.tracker.data

/**
 * P4-03 (D100/D101): a moment that is switched off (only Kobo reading can be; off by default) keeps all its titles, but
 * none of them is a current pick or in Up next. Pure and deterministic, so it is unit-tested and shared (in spirit) by the
 * web and the Claude connector (test-fixtures/p4-03/eligibility-cases.json).
 *
 * - **Off:** the current pick moves to the Archived shelf as [Shelf.ARCHIVED_PICK], every Up next title as
 *   [Shelf.ARCHIVED] (status ON_HOLD, queue order kept). Someday, Paused, Caught up, Abandoned and Finished titles are not
 *   touched. Nothing is deleted, no id changes, no log is written: history, stats, XP and claimed rewards stay as they are.
 * - **On:** exactly back: [Shelf.ARCHIVED_PICK] becomes the current pick again (if the moment has none meanwhile, else
 *   the front of Up next), [Shelf.ARCHIVED] goes back to Up next in its old order. No log is written, so nothing is paid
 *   again.
 * - **The switch wins (D101):** [reconcile] is idempotent and works on whatever the save holds, so a current pick or Up next
 *   title that appears while the moment is off (an older backup, an older web page or Claude, a sync) is archived again,
 *   and archived titles left over while the moment is on are put back.
 *
 * A shelf that is cleared is stored as "" (not null), so the change reaches the online profile (as in B18).
 */
object MomentSwitch {
    /** The moments that can be switched off. */
    val SWITCHABLE: Set<Moment> = setOf(Moment.KOBO)

    /** True when [m] is switched on in [ui]. Moments without a switch are always on. */
    fun isOn(m: Moment, ui: UiPrefs): Boolean = m !in ui.offMoments

    /**
     * P4-03 closeout F04: the current picks that may be offered anywhere (scroll catcher, What now, shortcuts): ACTIVE, not
     * set aside, and not of a switched-off moment. Between a switch going off and [reconcile] archiving its titles (or when
     * an older client writes one), a current pick of an off moment can briefly exist; it is never offered.
     */
    fun eligibleActive(items: List<Item>, off: Set<Moment>): List<Item> =
        items.filter { it.status == Status.ACTIVE && !it.setAside && it.moment !in off }

    /**
     * P4-03 closeout F05: [items] as they are once the switch has settled ([reconcile] applied in memory, nothing saved).
     * The reward round works on this view, so a current pick of a switched-off moment that is still settling (or that an
     * older client wrote) never fixes a new day's quest or golden day for that moment. On a settled save it is [items].
     */
    fun settledView(items: List<Item>, off: Set<Moment>): List<Item> {
        val changed = reconcile(items, off).associateBy { it.id }
        return if (changed.isEmpty()) items else items.map { changed[it.id] ?: it }
    }

    /**
     * P4-03 final F05-R: reads [read] (the reward round's history) together with the switch that was in force during the
     * WHOLE read, without taking any lock: the switch is read before and after, and the read is repeated when a toggle
     * landed in between. The switch is written before its titles are saved, so "same switch before and after" means the
     * history read belongs to that switch (or is about to be settled to it, which [settledView] already shows). Null when
     * the switch kept changing [tries] times: the caller skips this round (rewards come from history, so nothing is lost;
     * the next round pays it).
     */
    suspend fun <T> readSettled(off: suspend () -> Set<Moment>, read: suspend () -> T, tries: Int = 3): Pair<Set<Moment>, T>? {
        var before = off()
        repeat(tries) {
            val v = read()
            val after = off()
            if (after == before) return after to v
            before = after
        }
        return null
    }

    /** A remembered manual moment choice (What now chips) that is still allowed: null once its moment is switched off. */
    fun manualOrNull(manual: Moment?, off: Set<Moment>): Moment? = manual?.takeIf { it !in off }

    /** The plain words shown wherever a switched-off moment refuses something. */
    fun offText(m: Moment): String = "${m.label} is switched off. Turn it on in Settings › Home & moments."

    /**
     * The titles to save so [items] match the switch: archived when their moment is in [off], put back when it is not.
     * Returns only changed titles (empty = nothing to do). Never changes anything but status, shelf and (for a title that
     * goes back) its queue order.
     */
    fun reconcile(items: List<Item>, off: Set<Moment>): List<Item> {
        val out = ArrayList<Item>()
        for (m in SWITCHABLE) {
            val mine = items.filter { it.moment == m }
            if (m in off) out += archive(mine) else out += restore(mine)
        }
        return out
    }

    /** True when [items] already match the switch (nothing for [reconcile] to do). */
    fun settled(items: List<Item>, off: Set<Moment>): Boolean = reconcile(items, off).isEmpty()

    /**
     * Closeout F02: the ORIGINAL former pick keeps [Shelf.ARCHIVED_PICK]. A current pick that shows up while the moment is
     * off and a former pick is already archived (an older client made another title the pick) is archived as Up next
     * ([Shelf.ARCHIVED]) at the front, so switching on brings the original pick back, whatever the ids. Only the first
     * archive of a moment (no archived pick yet) remembers a pick; if, unusually, several picks arrive together, the one
     * that was picked first (earliest start, then lowest id) is the pick.
     */
    private fun archive(mine: List<Item>): List<Item> {
        val hasArchivedPick = mine.any { it.status == Status.ON_HOLD && it.shelf == Shelf.ARCHIVED_PICK }
        val picks = mine.filter { it.status == Status.ACTIVE }.sortedWith(compareBy<Item>({ it.startedAt ?: Long.MAX_VALUE }, { it.id }))
        val keep = if (hasArchivedPick) null else picks.firstOrNull()
        val extras = picks.filter { it.id != keep?.id }
        val front = (mine.filter { it.status == Status.UP_NEXT || (it.status == Status.ON_HOLD && it.shelf == Shelf.ARCHIVED) }
            .minOfOrNull { it.queueOrder } ?: 0) - 1
        return mine.mapNotNull { i ->
            when {
                i.id == keep?.id -> i.copy(status = Status.ON_HOLD, shelf = Shelf.ARCHIVED_PICK)
                i.status == Status.ACTIVE -> i.copy(status = Status.ON_HOLD, shelf = Shelf.ARCHIVED, queueOrder = front - (extras.size - 1 - extras.indexOf(i)))
                i.status == Status.UP_NEXT -> i.copy(status = Status.ON_HOLD, shelf = Shelf.ARCHIVED)
                else -> null
            }
        }
    }

    private fun restore(mine: List<Item>): List<Item> {
        val archived = mine.filter { it.status == Status.ON_HOLD && Shelf.isArchived(it.shelf) }
        if (archived.isEmpty()) return emptyList()
        val hasPick = mine.any { it.status == Status.ACTIVE }
        // The book that was the current pick comes back as the pick. Since closeout F02 a moment has at most one archived
        // pick; saves from Hobbies Test 234-237 may hold several: then the one picked first (earliest start, then lowest id).
        val pick = if (hasPick) null else archived.filter { it.shelf == Shelf.ARCHIVED_PICK }.minWithOrNull(compareBy<Item>({ it.startedAt ?: Long.MAX_VALUE }, { it.id }))
        val front = (mine.filter { it.status == Status.UP_NEXT }.minOfOrNull { it.queueOrder } ?: 0).coerceAtMost(archived.minOf { it.queueOrder }) - 1
        // Other former picks (only when a pick exists meanwhile) go to the front of Up next, in id order.
        val extraPicks = archived.filter { it.shelf == Shelf.ARCHIVED_PICK && it.id != pick?.id }.sortedWith(compareBy<Item>({ it.startedAt ?: Long.MAX_VALUE }, { it.id }))
        val back = archived.map { i ->
            when {
                i.id == pick?.id -> i.copy(status = Status.ACTIVE, shelf = "")
                i.shelf == Shelf.ARCHIVED_PICK -> i.copy(status = Status.UP_NEXT, shelf = "", queueOrder = front - (extraPicks.size - 1 - extraPicks.indexOf(i)))
                else -> i.copy(status = Status.UP_NEXT, shelf = "")
            }
        }
        if (hasPick || pick != null) return back
        // D965 (owner 2026-12-24): the former pick was finished or moved away while the moment was off, so none comes back:
        // the front of Up next (lowest queue order, then oldest, then lowest id) becomes the pick, like after finishing (D60);
        // only its status changes here (its start date is set by its first progress, as for any pick).
        val upNext = back.filter { it.status == Status.UP_NEXT } + mine.filter { it.status == Status.UP_NEXT }
        val first = upNext.minWithOrNull(compareBy<Item>({ it.queueOrder }, { it.addedAt }, { it.id })) ?: return back
        val promoted = first.copy(status = Status.ACTIVE)
        return if (back.any { it.id == first.id }) back.map { if (it.id == first.id) promoted else it } else back + promoted
    }

    /**
     * Where a new title of [moment] goes (D102): while the moment is switched off, never the current pick or Up next but
     * Someday (it waits there with the note [offText]); otherwise the place that was asked for.
     */
    fun addPlace(moment: Moment, ui: UiPrefs, wanted: Place): Place =
        if (!isOn(moment, ui) && (wanted == Place.NOW || wanted == Place.UP_NEXT)) Place.SOMEDAY else wanted

    /**
     * True when moving a title of [moment] to [to] must be refused (D102): a switched-off moment gets no current pick and
     * no Up next, and nothing is moved into the Archived shelf by hand (only the switch does that).
     */
    fun refuses(moment: Moment, ui: UiPrefs, to: Place): Boolean =
        to == Place.ARCHIVED || (!isOn(moment, ui) && (to == Place.NOW || to == Place.UP_NEXT))
}

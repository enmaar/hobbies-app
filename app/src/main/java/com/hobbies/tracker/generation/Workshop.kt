package com.hobbies.tracker.generation

/**
 * P4-13b (D160): what the AI Workshop page shows, as plain data (pure Kotlin, unit-tested).
 *
 * Spoiler-safe by construction: every text comes from the fixed tables below (category label, status words), never from a
 * job's target asset, entitlement, job ID, key, reason text or picture. Today every job is for an entitlement that is
 * already earned (preparation horizon 0), so its category is no spoiler. Phase 5 obligation (DEFERRED): a job planned
 * before its reward is earned or revealed shows only as "New picture".
 */
object Workshop {
    /** CANCELLED is quiet: the owner chose it, so it doesn't count as "needs you" (review B-6). */
    enum class Section { NEEDS_YOU, ON_ITS_WAY, READY, CANCELLED }

    data class Line(
        val jobId: String,
        val label: String,
        val status: String,
        val section: Section,
        val ownerFirst: Boolean,
        /** "Do this first" / "Back to normal order" can be used. */
        val canPrioritize: Boolean,
        val canCancel: Boolean,
        val canTryAgain: Boolean,
    ) {
        /** What a screen reader says for the line: the same fixed words. */
        val spoken: String get() = "$label, $status" + if (ownerFirst) ", done first" else ""
    }

    data class View(val lines: List<Line>, val otherSave: Int, val waitingBudget: Int = 0) {
        fun section(s: Section) = lines.filter { it.section == s }
        val summary: String get() {
            val ready = section(Section.READY).size; val way = section(Section.ON_ITS_WAY).size; val you = section(Section.NEEDS_YOU).size
            if (lines.isEmpty()) return "No pictures in the queue."
            return listOfNotNull(
                "$ready ready".takeIf { ready > 0 }, "$way on ${if (way == 1) "its" else "their"} way".takeIf { way > 0 },
                "$you ${if (you == 1) "needs" else "need"} you".takeIf { you > 0 },
            ).joinToString(" · ")
        }
    }

    private fun eur(c: Long) = if (c % 100 == 0L) "€${c / 100}" else "€%d.%02d".format(c / 100, c % 100)

    /** P5-PICa (D132/D133): the calm EUR 8 line of the month (amounts only), or null. */
    fun budgetNote(b: GenBudget?): String? {
        if (b == null || !b.open || !b.notice8) return null
        // Closeout F06: say what part is not final yet (sent and not settled, or held while the bill is checked).
        val open = b.reservedCents + b.heldCents
        return "This month's pictures: ${eur(b.committedCents)} of ${eur(b.ceilingCents)} used" +
            (if (open > 0) " (${eur(open)} of it still being settled)." else ".")
    }

    /** P5-PICa (D306): ask "Allow up to EUR N this month?" when the month is full or a picture waits for the budget. */
    // Review B-3: waiting jobs alone never ask (e.g. December's jobs on 1 January, a fresh month): only with less than
    // EUR 1 usable left this month (a waiting picture's worst-case price no longer fits).
    fun askRaise(b: GenBudget?, v: View): Boolean = b != null && b.open && b.offers.isNotEmpty() &&
        (b.askRaise || (v.waitingBudget > 0 && b.usableLeftCents < ASK_BELOW_CENTS))
    const val ASK_BELOW_CENTS = 100L

    fun raiseText(b: GenBudget): String =
        "This month's picture budget (${eur(b.ceilingCents)}) is used up. Allow more this month? Only this month; next month starts at €10 again."

    fun offerLabel(c: Long) = "Allow up to ${eur(c)}"

    /** P5-PICa: a picture whose server copy is gone and that no backup copy could bring back. */
    const val LOST_TEXT = "Lost: no copy left. Try again buys it again"

    /** The words after "Check now" (null run = there is no queue here). */
    fun checkMessage(r: GenQueue.Run?): String = when {
        r == null -> "Not available here."
        r.unreachable -> "The art service can't be reached. Nothing is lost; it asks again later."
        r.rejected != null -> "The art service's answer wasn't accepted. Nothing is lost; it asks again later."
        else -> "Checked."
    }

    fun label(category: String): String = when (category) {
        "hero" -> "Hero picture"
        "boss" -> "Boss victory picture"
        "companion" -> "Companion evolution"
        else -> "New picture"
    }

    fun status(s: GenState): String = when (s) {
        GenState.PLANNED, GenState.RESERVED, GenState.DISPATCHED -> "Your art is on its way"
        GenState.RESULT_RECEIVED, GenState.VALIDATED, GenState.STORED -> "Almost there: checking and saving"
        GenState.READY -> "Your art is ready"
        GenState.DEFERRED_BUDGET -> "Waiting for this month's picture budget"
        GenState.OFFLINE_WAIT -> "Waiting: the art service is offline"
        GenState.NEEDS_REVIEW -> "Waiting for an answer"
        GenState.RETRYABLE_FAILURE -> "Didn't work; one more try is on its way"
        // Also a refusal on the first answer or a picture the library refused: no "two tries" claim (review B-1).
        GenState.PERMANENT_FAILURE -> "Couldn't be made"
        GenState.CANCELLED_UNRELEASED -> "Cancelled"
        GenState.STALE_DEPENDENCY -> "From another save"
    }

    fun sectionOf(s: GenState): Section = when (s) {
        GenState.READY -> Section.READY
        GenState.PERMANENT_FAILURE -> Section.NEEDS_YOU
        GenState.CANCELLED_UNRELEASED -> Section.CANCELLED
        else -> Section.ON_ITS_WAY
    }

    /**
     * The page for the current save [history]. Jobs of another save are only counted ([View.otherSave]). Lines in queue order
     * ([GenRules.ORDER]: the owner's "Do this first", then hero, boss victories, companion evolutions, the rest).
     */
    fun view(jobs: List<GenJob>, history: String?): View {
        val mine = jobs.filter { history != null && it.history == history && it.state != GenState.STALE_DEPENDENCY }
        // One line per request: after the owner's "Try again" only the newest ordinal of the SAME request (everything in its
        // request key but the ordinal: target, entitlement, save, identity/canon versions, profile) is shown (review B-2).
        val newest = mine.groupBy { it.requestKey.substringBeforeLast('#') }.values.map { g -> g.maxBy { it.ordinal } }
        val lines = newest.sortedWith(GenRules.ORDER).map { j ->
            val waiting = !j.state.final && j.state !in GenQueue.DELIVERED_STEPS
            Line(
                jobId = j.jobId, label = label(j.category), status = if (j.reason == GenQueue.LOST) LOST_TEXT else status(j.state), section = sectionOf(j.state),
                ownerFirst = j.priority == GenRules.OWNER_FIRST, canPrioritize = waiting, canCancel = waiting,
                canTryAgain = j.state == GenState.PERMANENT_FAILURE || j.state == GenState.CANCELLED_UNRELEASED,
            )
        }
        return View(lines, jobs.count { history == null || it.history != history || it.state == GenState.STALE_DEPENDENCY },
            waitingBudget = mine.count { it.state == GenState.DEFERRED_BUDGET })
    }
}

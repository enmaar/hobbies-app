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
    enum class Section { NEEDS_YOU, ON_ITS_WAY, READY }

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

    data class View(val lines: List<Line>, val otherSave: Int) {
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
        GenState.PERMANENT_FAILURE -> "Didn't work after two tries"
        GenState.CANCELLED_UNRELEASED -> "Cancelled"
        GenState.STALE_DEPENDENCY -> "From another save"
    }

    fun sectionOf(s: GenState): Section = when (s) {
        GenState.READY -> Section.READY
        GenState.PERMANENT_FAILURE, GenState.CANCELLED_UNRELEASED -> Section.NEEDS_YOU
        else -> Section.ON_ITS_WAY
    }

    /**
     * The page for the current save [history]. Jobs of another save are only counted ([View.otherSave]). Lines in queue order
     * ([GenRules.ORDER]: the owner's "Do this first", then hero, boss victories, companion evolutions, the rest).
     */
    fun view(jobs: List<GenJob>, history: String?): View {
        val mine = jobs.filter { history != null && it.history == history && it.state != GenState.STALE_DEPENDENCY }
        // One line per picture: after the owner's "Try again" only the newest request (highest ordinal) is shown.
        val newest = mine.groupBy { Triple(it.category, it.targetAsset, it.entitlementRef) }.values.map { g -> g.maxBy { it.ordinal } }
        val lines = newest.sortedWith(GenRules.ORDER).map { j ->
            val waiting = !j.state.final && j.state !in GenQueue.DELIVERED_STEPS
            Line(
                jobId = j.jobId, label = label(j.category), status = status(j.state), section = sectionOf(j.state),
                ownerFirst = j.priority == GenRules.OWNER_FIRST, canPrioritize = waiting, canCancel = waiting,
                canTryAgain = j.state == GenState.PERMANENT_FAILURE || j.state == GenState.CANCELLED_UNRELEASED,
            )
        }
        return View(lines, jobs.count { history == null || it.history != history || it.state == GenState.STALE_DEPENDENCY })
    }
}

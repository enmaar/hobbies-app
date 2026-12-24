package com.hobbies.tracker.data

/**
 * Pop-up deal (D1000): "1 chapter first, then 5 minutes free". Pure: no Android, no clock, no saving.
 *
 * You take the deal on the scroll pop-up; the title opens. The next time you open a time-sink app:
 * - your step is already logged (a +1, timer session, finish or linked-app report on that title since the deal): the
 *   pop-up leaves you alone for [FREE_MS] ([Verdict.GRANT]);
 * - nothing logged yet: the pop-up reminds you of the deal and asks "Done?" ([Verdict.ASK]);
 * - the deal is older than [KEEP_MS], or it is night: the deal is gone and the pop-up is the normal one ([Verdict.DROP]).
 * Never at night: no deal is offered after bedtime and an open deal never pays out then (D1001).
 * The deal lives in this phone's settings only (not in the Hobbies backup or sync, like the pop-up's own snooze).
 */
object ScrollDeal {
    /** The free time you earn (owner 2026-12-24: 5 minutes, not 15). */
    const val FREE_MS = 5 * 60_000L
    /** A deal you never came back to expires quietly. */
    const val KEEP_MS = 3 * 3600_000L

    data class Deal(val itemId: Long, val at: Long)

    enum class Verdict { NONE, GRANT, ASK, DROP }

    /** Only small steps get a deal: a game's +1 is a whole hour, so a game never gets one. */
    fun offered(i: Item?): Boolean = i != null && i.type != MediaType.GAME

    /** "1 chapter", "1 episode", "a few pages" (an e-book's +1 is 5 %). */
    fun step(t: MediaType): String = when (t) {
        MediaType.MANGA, MediaType.AUDIOBOOK -> "1 chapter"
        MediaType.ANIME, MediaType.SERIES -> "1 episode"
        MediaType.EBOOK -> "a few pages"
        MediaType.GAME -> "a bit"
    }

    /** The deal button: "1 chapter, then 5 min free". */
    fun label(i: Item): String = "${step(i.type).replaceFirstChar { it.uppercase() }}, then ${FREE_MS / 60_000} min free"

    /** What the catcher does with an open deal when you open a time-sink app. */
    fun verdict(deal: Deal?, logs: List<LogEntry>, now: Long, night: Boolean): Verdict = when {
        deal == null -> Verdict.NONE
        night || now - deal.at > KEEP_MS || now < deal.at -> Verdict.DROP
        kept(deal, logs, now) -> Verdict.GRANT
        else -> Verdict.ASK
    }

    /** The step was done: real activity on the deal's title, dated after the deal (and not in the future). */
    fun kept(deal: Deal, logs: List<LogEntry>, now: Long): Boolean =
        logs.any { it.itemId == deal.itemId && it.at in deal.at..now && ScrollLearning.counts(it) }
}

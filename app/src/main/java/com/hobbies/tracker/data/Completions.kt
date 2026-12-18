package com.hobbies.tracker.data

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/**
 * B17: the "Boss defeated" recaps waiting to be shown, and the "Did you finish it?" questions a linked app raised.
 *
 * Every completion (a finish on this phone, on the web, in Claude, after a restore of a fresh save...) ends up as a
 * FINISHED title with a `finishedAt`. Recaps are DERIVED from that: [reconcile] compares the library with the
 * completions it already knows ([InboxState.seen], keyed `itemId:finishedAt`) and queues one recap for each new one.
 * So there is one path for all ways of finishing, a completion is never celebrated twice (the key stays known, also
 * after a restart), and a completion whose recap was lost in a crash is found again on the next start.
 *
 * Pure: no Android, no clock, no saving ([CompletionInbox] saves it on the phone).
 */
@Serializable
data class Recap(
    val itemId: Long,
    val finishedAt: Long,
    val moment: Moment,
    /** Finished at bedtime (the Bedtime moment, or during quiet hours): shown only from the next game day on. */
    val bedtime: Boolean,
    /** This title had a recap before (finished again after "Start again"): a small, quiet card, no fanfare. */
    val again: Boolean = false,
    /**
     * B17 closeout F02: when the recap first opened on screen (null = never). A recap stays queued until it is
     * acknowledged ([CompletionRules.shown]); one that was open when the app stopped comes back once more as a quiet card
     * (no confetti or fanfare again), with the same rewards, and its Bedtime promotion still happens when it is closed.
     */
    val opened: Long? = null,
) {
    val key: String get() = CompletionRules.key(itemId, finishedAt)
}

/**
 * A linked app reported the last chapter / episode / 100%: ask once whether it's finished. [at] = when the question was
 * recorded (closeout F05: BEFORE the report is saved, so a stop in between can't lose it); "Yes" finishes the title at the
 * time of its last activity (the report itself).
 */
@Serializable
data class FinishAsk(
    val itemId: Long,
    val at: Long,
    /**
     * B21 closeout F04: the linked app reached the newest chapter / episode that is OUT of a title still running: the
     * question is "Caught up?" (wait for more / keep it as my pick / it's really finished), never "Did you finish it?".
     */
    val caughtUp: Boolean = false,
)

@Serializable
data class InboxState(
    val version: Int = 1,
    /** When B17 first ran on this phone. Titles finished before it never get a recap (old history stays quiet). 0 = not yet. */
    val from: Long = 0,
    /** Every completion already handled (recap queued, shown, or skipped as too old). */
    val seen: List<String> = emptyList(),
    /** Titles that already had a recap shown once ([Recap.again]). */
    val shownItems: List<Long> = emptyList(),
    val recaps: List<Recap> = emptyList(),
    val asks: List<FinishAsk> = emptyList(),
    /** B17 closeout F05: titles whose question was answered "Not yet": never asked again until they are finished. */
    val declined: List<Long> = emptyList(),
)

object CompletionRules {
    /** A completion that reaches this phone later than this (an old backup, a long time offline) is recorded without a recap. */
    const val WINDOW_MS = 3L * 24 * 3600_000
    /** How many known completions are remembered (far more than will ever be finished within [WINDOW_MS]). */
    const val KEEP = 600
    /** F05: a question recorded just before its report was saved stays this long even if the report didn't arrive (yet). */
    const val ASK_GRACE_MS = 10L * 60_000

    fun key(itemId: Long, finishedAt: Long) = "$itemId:$finishedAt"

    /**
     * Brings [st] up to date with the library [items] at [now].
     * - First run ([InboxState.from] 0): everything already finished is recorded as known; nothing is queued.
     * - [silent] (the save was just replaced by a restore or a recovered profile): new completions are recorded, not celebrated.
     * - A queued recap whose title is no longer finished at that time (Start again, Put back in the queue, deleted) is
     *   dropped; its key stays known, so it never comes back.
     * - [silent] also drops every recap still waiting (closeout F02): after a restore, nothing from before it is celebrated.
     * - A question from a linked app is dropped once the title is finished or deleted, or when the title is not at its end
     *   (its report never arrived) after [ASK_GRACE_MS]. A "Not yet" is remembered until the title is finished.
     * [quietAt] says whether a moment in time was during quiet hours.
     */
    fun reconcile(st: InboxState, items: List<Item>, now: Long, silent: Boolean = false, quietAt: (Long) -> Boolean): InboxState {
        val finished = items.filter { it.status == Status.FINISHED && it.finishedAt != null }
        if (st.from == 0L) return st.copy(from = now, seen = trim(st.seen + finished.map { key(it.id, it.finishedAt!!) }), recaps = emptyList())
        val byId = items.associateBy { it.id }
        val known = st.seen.toHashSet()
        val seen = st.seen.toMutableList()
        val recaps = (if (silent) emptyList() else st.recaps).filter { r -> byId[r.itemId]?.let { it.status == Status.FINISHED && it.finishedAt == r.finishedAt } == true }.toMutableList()
        for (i in finished.sortedBy { it.finishedAt }) {
            val k = key(i.id, i.finishedAt!!)
            if (k in known) continue
            known += k; seen += k
            // P7-08 (D351/D720): an imported finish is history, recorded quietly (never a Boss defeated recap).
            if (silent || i.finishedAt < st.from || now - i.finishedAt > WINDOW_MS || backfilled(i) || com.hobbies.tracker.importx.Imports.importedFinish(i) ||
                // Round 2 (A): an imported finish reopened and finished again by hand is still history (no recap).
                com.hobbies.tracker.importx.Imports.baseOf(i)?.fin == true && com.hobbies.tracker.importx.Imports.dormant(i, emptyList())) continue
            recaps += Recap(i.id, i.finishedAt, i.moment, bedtime = i.moment == Moment.BEDTIME || quietAt(i.finishedAt), again = i.id in st.shownItems)
        }
        // B21 final closeout C02: each kind of question has its own rules ([keep]).
        val asks = st.asks.filter { a -> keep(a, byId[a.itemId], st.declined, now) }.distinctBy { it.itemId }
        val declined = st.declined.filter { id -> byId[id]?.let { it.status != Status.FINISHED } == true }
        val out = st.copy(seen = trim(seen), recaps = recaps.distinctBy { it.key }, asks = asks, declined = declined)
        return if (out == st) st else out
    }

    /**
     * B21 final closeout C02: whether a recorded question stays.
     * - "Caught up?": while the title is still running, not finished, not already on the Caught up shelf, and at the
     *   newest chapter / episode out (B20's look-up counts included, which [Progress.atEnd] doesn't know), or within
     *   [ASK_GRACE_MS] of being recorded (its report may not be saved yet). A "Not yet" given to an earlier "Did you
     *   finish it?" doesn't touch it. It waits through quiet hours and restarts like any question.
     * - "Did you finish it?": as before (B17 closeout F05), and dropped once a look-up says the title is still running
     *   (D66: a running title is never asked whether it is finished). A dropped question is never brought back.
     */
    fun keep(a: FinishAsk, i: Item?, declined: List<Long>, now: Long): Boolean =
        if (a.caughtUp) askNow(a, i) != AskNow.DROP && (CaughtUp.atLatest(i!!) || now - a.at < ASK_GRACE_MS)
        else i != null && i.status != Status.FINISHED && !CaughtUp.ongoing(i) && a.itemId !in declined && (Progress.atEnd(i) || now - a.at < ASK_GRACE_MS)

    /** Whether [r] may be shown now: bedtime recaps wait for the next game day (04:00); the screen rules come on top. */
    fun due(r: Recap, now: Long, zone: ZoneId): Boolean = !r.bedtime || now >= DayRules.nextReset(r.finishedAt, zone)

    /** The recap to show next (one that was open when the app stopped first, then the oldest that is due), or null. */
    fun next(st: InboxState, now: Long, zone: ZoneId): Recap? =
        st.recaps.filter { due(it, now, zone) }.minWithOrNull(compareBy<Recap> { it.opened == null }.thenBy { it.finishedAt })

    /** F02: [r] is about to be on screen (saved first). Its celebration plays only the first time ([Recap.opened] was null). */
    fun opened(st: InboxState, r: Recap, now: Long): InboxState =
        st.copy(recaps = st.recaps.map { if (it.key == r.key && it.opened == null) it.copy(opened = now) else it })

    /**
     * [r] was acknowledged (closed, after its rating and Bedtime promotion were saved): it leaves the queue for good (also
     * after a restart) and its title counts as celebrated.
     */
    fun shown(st: InboxState, r: Recap): InboxState =
        st.copy(recaps = st.recaps.filterNot { it.key == r.key }, shownItems = (st.shownItems.filterNot { it == r.itemId } + r.itemId).takeLast(KEEP))

    enum class AskNow { ASK, WAIT, DROP }

    /**
     * Final closeout C04: what to do now with a recorded question about [item] (read fresh): DROP when the title is gone
     * or already finished, WAIT while its linked-app report isn't saved yet (not at its end), else ASK. The screen calls
     * this again every time the title changes, so a WAIT turns into ASK the moment the report is saved.
     */
    fun askNow(item: Item?): AskNow = when {
        item == null || item.status == Status.FINISHED -> AskNow.DROP
        !Progress.atEnd(item) -> AskNow.WAIT
        else -> AskNow.ASK
    }

    /**
     * B21 closeout F04: the same for a "Caught up?" question: DROP when the title is gone, finished, already on the
     * Caught up shelf or no longer known to be running; WAIT while its report isn't saved yet (not at the newest
     * chapter / episode out); else ASK.
     */
    fun askNow(ask: FinishAsk, item: Item?): AskNow = if (!ask.caughtUp) {
        // C02: a finish question about a title a look-up now says is still running is obsolete.
        if (item != null && CaughtUp.ongoing(item)) AskNow.DROP else askNow(item)
    } else when {
        item == null || item.status == Status.FINISHED || item.place == Place.CAUGHT_UP || !CaughtUp.ongoing(item) -> AskNow.DROP
        !CaughtUp.atLatest(item) -> AskNow.WAIT
        else -> AskNow.ASK
    }

    /**
     * B21 closeout F04: a linked app reached what is out of a running title [itemId] at [at]: ask "Caught up?" once (a
     * repeated or newer report while it is asked doesn't ask twice; a "Did you finish it?" already asked stays).
     */
    fun askCaughtUp(st: InboxState, itemId: Long, at: Long): InboxState =
        if (st.asks.any { it.itemId == itemId }) st else st.copy(asks = st.asks + FinishAsk(itemId, at, caughtUp = true))

    /** A linked app reached the end of [itemId] at [at]: ask once (a newer report doesn't ask twice). */
    fun ask(st: InboxState, itemId: Long, at: Long): InboxState =
        if (st.asks.any { it.itemId == itemId } || itemId in st.declined) st else st.copy(asks = st.asks + FinishAsk(itemId, at))

    /** "Yes": called only once the finish was saved (F05), so an interrupted finish keeps the question. */
    fun answered(st: InboxState, itemId: Long): InboxState = st.copy(asks = st.asks.filterNot { it.itemId == itemId })

    /** "Not yet": the question goes and is not asked again for this title until it is finished. */
    fun declined(st: InboxState, itemId: Long): InboxState =
        st.copy(asks = st.asks.filterNot { it.itemId == itemId }, declined = (st.declined.filterNot { it == itemId } + itemId).takeLast(KEEP))

    /**
     * P4-07 (D142, DEF-19): a title whose finish is not after the moment it was added (added already finished, e.g. through
     * Claude or the web, with a past date or "now") is recorded quietly, without a Boss defeated recap. Its rewards are
     * unchanged (D140). P4-07 closeout (finding 6): exactly the approved boundary, no grace period (the connector stamps a
     * title added as finished with a finish time no later than its added time).
     */
    fun backfilled(i: Item): Boolean = i.finishedAt != null && i.finishedAt <= i.addedAt

    /** Quiet hours at the phone's clock time of [t]. */
    fun quietAt(t: Long, zone: ZoneId): Boolean =
        com.hobbies.tracker.system.QuietHours.isQuiet(Instant.ofEpochMilli(t).atZone(zone).toLocalTime())

    private fun trim(l: List<String>) = l.distinct().takeLast(KEEP)
}

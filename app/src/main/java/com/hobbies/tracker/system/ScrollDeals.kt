package com.hobbies.tracker.system

import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ScrollDeal
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.repo
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.sync.withLock

/**
 * Pop-up deal (D1000): the open deal in this phone's settings (not in the Hobbies backup or sync) and what the catcher and the
 * pop-up do with it. The rules themselves are in [ScrollDeal] (pure, unit-tested).
 */
object ScrollDeals {
    /** Bedtime to 04:00, read like the pop-up's own night card ([Suggest.interceptMoment]). */
    suspend fun night(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        val s = c.repo.prefs.get()
        val t = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalTime()
        return Suggest.interceptMoment(t, s.bedtimeHour, s.bedtimeMinute, false) != Moment.QUICK
    }

    suspend fun current(c: Context): ScrollDeal.Deal? {
        val s = c.repo.prefs.get()
        return if (s.dealItem > 0) ScrollDeal.Deal(s.dealItem, s.dealAt) else null
    }

    /**
     * Looks at the open deal when a time-sink app opens: kept (GRANT: the free minutes start and the deal ends), still to
     * do (ASK), or gone (DROP: night, too old, or its title can't be suggested any more; the deal is ended). NONE: no
     * deal, or you are driving (review: the car card stays calm; the deal waits). Never throws: on any error NONE, so the
     * normal pop-up still shows.
     * [night] is read from the clock and your bedtime unless given (Hobbies Test checks both by day and at night).
     */
    suspend fun check(c: Context, now: Long = System.currentTimeMillis(), night: Boolean? = null): ScrollDeal.Verdict = runCatching {
        val deal = current(c) ?: return@runCatching ScrollDeal.Verdict.NONE
        val repo = c.repo
        val s = repo.prefs.get()
        if (com.hobbies.tracker.ui.fx.Motion.driving(s, now)) return@runCatching ScrollDeal.Verdict.NONE
        // A step already done counts first (a finish makes the title FINISHED, so it can't be suggested any more);
        // only a deal still to do on a title that can't be suggested is dropped.
        val v0 = ScrollDeal.verdict(deal, repo.allLogsOnce(), now, night ?: night(c, now))
        val v = if (v0 == ScrollDeal.Verdict.ASK && eligible(c, deal.itemId) == null) ScrollDeal.Verdict.DROP else v0
        when (v) {
            ScrollDeal.Verdict.GRANT -> repo.prefs.grantDeal(now + ScrollDeal.FREE_MS)
            ScrollDeal.Verdict.DROP -> repo.prefs.setDeal(0, 0)
            else -> Unit
        }
        v
    }.getOrDefault(ScrollDeal.Verdict.NONE)

    /** The deal's title while it can still be suggested on a card: a current pick you could start now (D1002 rules). */
    suspend fun eligible(c: Context, itemId: Long): Item? {
        val s = c.repo.prefs.get()
        return com.hobbies.tracker.data.MomentSwitch.eligibleActive(c.repo.activeNow(), s.ui.offMoments)
            .firstOrNull { it.id == itemId && it.moment != Moment.CAR && it.moment !in s.ui.hiddenMoments && ScrollDeal.offered(it) }
    }

    /** You took the deal on [item]. */
    suspend fun start(c: Context, item: Item, now: Long = System.currentTimeMillis()) = c.repo.prefs.setDeal(item.id, now)

    private val keepLock = kotlinx.coroutines.sync.Mutex()

    /**
     * "Done" on the deal card. Review round 1: the deal is checked again first, one tap at a time. Already logged some
     * other way (widget, notification): only the free minutes, no second +1. Not this title's deal any more (ended,
     * dropped, night): nothing. Otherwise the usual +1, and the free minutes only when that +1 really saved a new log
     * (a refused double tap or a title at its end gives nothing). True: the free minutes were given.
     */
    suspend fun keep(c: Context, item: Item, now: Long = System.currentTimeMillis(), night: Boolean? = null): Boolean = keepLock.withLock {
        val deal = current(c)?.takeIf { it.itemId == item.id } ?: return@withLock false
        val repo = c.repo
        // Review verification: past bedtime "Done" still logs the +1 you asked for (once), but gives no free minutes.
        if (night ?: night(c, now)) {
            if (!ScrollDeal.kept(deal, repo.allLogsOnce(), now)) repo.plusOne(item.id)
            repo.prefs.setDeal(0, 0)
            return@withLock false
        }
        when (ScrollDeal.verdict(deal, repo.allLogsOnce(), now, false)) {
            ScrollDeal.Verdict.GRANT -> { repo.prefs.grantDeal(now + ScrollDeal.FREE_MS); return@withLock true }
            ScrollDeal.Verdict.ASK -> Unit
            else -> { repo.prefs.setDeal(0, 0); return@withLock false }
        }
        val before = repo.allLogsOnce().count { it.itemId == item.id }
        repo.plusOne(item.id) ?: return@withLock false
        if (repo.allLogsOnce().count { it.itemId == item.id } <= before) return@withLock false
        repo.prefs.grantDeal(now + ScrollDeal.FREE_MS)
        true
    }

    suspend fun drop(c: Context) = c.repo.prefs.setDeal(0, 0)
}

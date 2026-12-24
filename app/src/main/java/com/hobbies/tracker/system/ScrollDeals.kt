package com.hobbies.tracker.system

import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ScrollDeal
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.repo
import java.time.Instant
import java.time.ZoneId

/**
 * Pop-up deal (D1000): the open deal in this phone's settings (never in a backup or sync) and what the catcher and the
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
     * do (ASK), or gone (DROP: night, too old, or its title was deleted; the deal is ended). NONE: no deal.
     * [night] is read from the clock and your bedtime unless given (Hobbies Test checks both by day and at night).
     */
    suspend fun check(c: Context, now: Long = System.currentTimeMillis(), night: Boolean? = null): ScrollDeal.Verdict {
        val deal = current(c) ?: return ScrollDeal.Verdict.NONE
        val repo = c.repo
        val item = repo.allItemsOnce().firstOrNull { it.id == deal.itemId }
        val v = if (item == null) ScrollDeal.Verdict.DROP else ScrollDeal.verdict(deal, repo.allLogsOnce(), now, night ?: night(c, now))
        when (v) {
            ScrollDeal.Verdict.GRANT -> repo.prefs.grantDeal(now + ScrollDeal.FREE_MS)
            ScrollDeal.Verdict.DROP -> repo.prefs.setDeal(0, 0)
            else -> Unit
        }
        return v
    }

    /** You took the deal on [item]. */
    suspend fun start(c: Context, item: Item, now: Long = System.currentTimeMillis()) = c.repo.prefs.setDeal(item.id, now)

    /** "Done": the usual +1 on the deal's title, then the free minutes. False: the +1 didn't go through (nothing granted). */
    suspend fun keep(c: Context, item: Item, now: Long = System.currentTimeMillis()): Boolean {
        val r = c.repo.plusOne(item.id) ?: return false
        c.repo.prefs.grantDeal(now + ScrollDeal.FREE_MS)
        return r.item.id == item.id
    }

    suspend fun drop(c: Context) = c.repo.prefs.setDeal(0, 0)
}

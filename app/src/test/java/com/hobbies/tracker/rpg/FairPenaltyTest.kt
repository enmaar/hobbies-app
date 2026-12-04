package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.PauseDays
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FairPenaltyTest {

    @Test fun missedDaysNeverCostALevel() {
        // Level 12 starts at 6600 XP. 7739 XP with 20 unpaid missed days would drop far below that.
        assertEquals(12, Rpg.levelFor(7739))
        val xp = Rpg.fairXp(7739, owedDays = 20)
        assertEquals(Rpg.xpFor(12), xp)
        assertEquals(12, Rpg.levelFor(xp))
    }

    @Test fun oneMissedDayCostsSeventyFiveXp() {
        assertEquals(7739 - 75, Rpg.fairXp(7739, owedDays = 1))
        assertEquals(7739, Rpg.fairXp(7739, owedDays = 0))
    }

    @Test fun ironSkinCutsTheLoss() {
        assertEquals(7739 - 30, Rpg.fairXp(7739, owedDays = 1, ironCut = 0.4))
    }

    // ---------- break days ----------

    private fun logOn(d: LocalDate, id: Long) = LogEntry(
        id = id, itemId = 1, moment = Moment.QUICK, type = MediaType.MANGA,
        at = d.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), minutes = 6, units = 1.0, kind = "PLUS",
    )

    @Test fun breakDaysKeepTheStreak() {
        val today = LocalDate.now()
        // Active 6 and 5 days ago, then a 4-day break, then active yesterday and today.
        val logs = listOf(6L, 5L, 1L, 0L).mapIndexed { i, back -> logOn(today.minusDays(back), i.toLong()) }
        // Pinned to the same day as the logs: between midnight and 04:00 the real game day is still yesterday.
        val broken = Snapshot(emptyList(), logs, freeze = false, asOf = today)
        assertEquals(2, broken.currentStreak)
        val withBreak = Snapshot(emptyList(), logs, freeze = false, pauseDays = PauseDays.range(today.minusDays(4), today.minusDays(2)), asOf = today)
        assertEquals(4, withBreak.currentStreak)
        assertEquals(4, withBreak.bestStreak)
    }

    @Test fun ongoingBreakCoversUntilToday() {
        val today = LocalDate.of(2026, 12, 10)
        val s = Settings(pauseDays = "2026-11-01,2026-11-02", pausedSince = "2026-12-08")
        val days = PauseDays.of(s, today)
        assertEquals(5, days.size)
        assertEquals(setOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9), today), days.filter { it.month.value == 12 }.toSet())
    }

    @Test fun pauseDaysRoundTrip() {
        val days = PauseDays.range(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 2))
        assertEquals("2026-11-30,2026-12-01,2026-12-02", PauseDays.format(days))
        assertEquals(days, PauseDays.parse(PauseDays.format(days)))
        assertEquals(emptySet<LocalDate>(), PauseDays.parse(""))
    }
}

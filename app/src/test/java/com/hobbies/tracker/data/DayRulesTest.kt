package com.hobbies.tracker.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * B03b: the one day rule itself ([DayRules], [DayClock]), with deterministic timestamps only (no device clock).
 * Numbers in the test names follow the B03b prompt, section 14.
 */
class DayRulesTest {
    private val bxl = ZoneId.of("Europe/Brussels")
    private fun at(local: String, zone: ZoneId = bxl) = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
    private fun d(s: String) = LocalDate.parse(s)

    @Serializable data class Case(val name: String, val zone: String, val at: Long, val local: String, val calendarDay: String, val gameDay: String, val legacyGameDay: String)
    @Serializable data class Cases(val description: String, val resetHour: Int, val cases: List<Case>)

    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()

    @Test fun n29_sharedCasesGiveTheSameAnswersAsWebAndConnector() {
        // The same file is checked for web/dayrules.js and the connector's dayrules.ts by scripts/day-rules-check.mjs (CI).
        val fx = Json { ignoreUnknownKeys = true }.decodeFromString(Cases.serializer(), fixture("b03b/day-rules.json"))
        assertEquals(DayRules.RESET_HOUR, fx.resetHour)
        assertTrue(fx.cases.size >= 20)
        for (c in fx.cases) {
            val z = ZoneId.of(c.zone)
            assertEquals(c.name, d(c.calendarDay), DayRules.calendarDay(c.at, z))
            assertEquals(c.name, d(c.gameDay), DayRules.gameDay(c.at, z))
            assertEquals(c.name, d(c.legacyGameDay), DayRules.legacyGameDay(c.at, z))
        }
    }

    @Test fun n01_n04_minutesAroundMidnightAndTheReset() {
        assertEquals(d("2026-12-01"), DayRules.gameDay(at("2026-12-01T23:59"), bxl))
        assertEquals(d("2026-12-01"), DayRules.gameDay(at("2026-12-02T00:00"), bxl))
        assertEquals(d("2026-12-01"), DayRules.gameDay(at("2026-12-02T03:59:59"), bxl))
        assertEquals(d("2026-12-02"), DayRules.gameDay(at("2026-12-02T04:00"), bxl))
        // The calendar day moves at midnight, not at 04:00.
        assertEquals(d("2026-12-01"), DayRules.calendarDay(at("2026-12-01T23:59"), bxl))
        assertEquals(d("2026-12-02"), DayRules.calendarDay(at("2026-12-02T00:00"), bxl))
        assertEquals(d("2026-12-02"), DayRules.calendarDay(at("2026-12-02T03:59"), bxl))
    }

    @Test fun n18_springDaylightSavingDay() {
        // 29 March 2026: 02:00 becomes 03:00. The game day of the 28th lasts 23 hours.
        assertEquals(d("2026-03-28"), DayRules.gameDay(at("2026-03-29T03:30"), bxl))
        assertEquals(d("2026-03-29"), DayRules.gameDay(at("2026-03-29T04:00"), bxl))
        assertEquals(d("2026-03-29"), DayRules.gameDay(at("2026-03-29T04:30"), bxl))
        // The pre-B03b rule ("4 hours earlier") got this hour wrong; it is kept only for days settled before B03b.
        assertEquals(d("2026-03-28"), DayRules.legacyGameDay(at("2026-03-29T04:30"), bxl))
        val len = DayRules.gameDayStart(d("2026-03-29"), bxl) - DayRules.gameDayStart(d("2026-03-28"), bxl)
        assertEquals(23 * 3_600_000L, len)
        assertEquals(DayRules.gameDayStart(d("2026-03-29"), bxl), DayRules.nextReset(at("2026-03-28T12:00"), bxl))
    }

    @Test fun n19_autumnDaylightSavingDay() {
        // 25 October 2026: 03:00 becomes 02:00 again. 02:30 happens twice; both belong to the 24th. That day lasts 25 hours.
        val first = at("2026-10-25T02:30") // summer time (the earlier of the two)
        val second = first + 3_600_000L
        assertEquals(d("2026-10-24"), DayRules.gameDay(first, bxl))
        assertEquals(d("2026-10-24"), DayRules.gameDay(second, bxl))
        val threeThirty = at("2026-10-25T03:30")
        assertEquals(d("2026-10-24"), DayRules.gameDay(threeThirty, bxl))
        assertEquals("the old rule moved 03:00-04:00 to the next day", d("2026-10-25"), DayRules.legacyGameDay(threeThirty, bxl))
        assertEquals(25 * 3_600_000L, DayRules.gameDayStart(d("2026-10-25"), bxl) - DayRules.gameDayStart(d("2026-10-24"), bxl))
    }

    @Test fun n26_widgetRefreshAndQuietHoursAroundTheBoundaries() {
        // One alarm: a minute after midnight and a minute after 04:00, whichever comes first (DST-safe).
        assertEquals(at("2026-12-02T00:01"), DayRules.nextRefresh(at("2026-12-01T23:00"), bxl))
        assertEquals(at("2026-12-02T04:01"), DayRules.nextRefresh(at("2026-12-02T00:01"), bxl))
        assertEquals(at("2026-12-03T00:01"), DayRules.nextRefresh(at("2026-12-02T04:01"), bxl))
        assertEquals(at("2026-03-29T04:01"), DayRules.nextRefresh(at("2026-03-29T00:01"), bxl))
        assertEquals(at("2026-10-25T04:01"), DayRules.nextRefresh(at("2026-10-25T00:01"), bxl))
        // Quiet hours keep their own times (21:00 to 04:00) and don't follow the day rule.
        val q = com.hobbies.tracker.system.QuietHours
        assertTrue(q.isQuiet(LocalTime.of(3, 59))); assertFalse(q.isQuiet(LocalTime.of(4, 0)))
        assertTrue(q.isQuiet(LocalTime.of(21, 0))); assertFalse(q.isQuiet(LocalTime.of(20, 59)))
        assertTrue(q.isQuiet(LocalTime.of(0, 30)))
    }

    @Test fun n17_weeksRunFromMonday0400AndTheNewYearWeekIsOneWeek() {
        // Monday 02:00 still belongs to Sunday's game day, so to the week before.
        val mon2 = DayRules.gameDay(at("2026-12-07T02:00"), bxl)
        assertEquals(d("2026-12-06"), mon2)
        assertEquals(d("2026-11-30"), DayRules.weekStart(mon2))
        assertEquals(d("2026-12-07"), DayRules.weekStart(DayRules.gameDay(at("2026-12-07T04:00"), bxl)))
        // ISO week 2026-W53 runs 28 Dec 2026 to 3 Jan 2027: one week for the B03b rule, two for the old numbering.
        assertEquals(DayRules.weekId(d("2026-12-29")), DayRules.weekId(d("2027-01-02")))
        assertTrue(DayRules.legacyWeekId(d("2026-12-29")) != DayRules.legacyWeekId(d("2027-01-02")))
    }

    @Test fun n20_dayClockUsesTheZoneOfTheMomentAndKeepsSettledDays() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val since = at("2026-12-01T12:00")
        val lateEvening = at("2026-12-01T23:30") // Brussels; 07:30 on the 2nd in Tokyo
        val trip = at("2026-12-02T10:00")
        val clock = DayClock(listOf(ZoneMark(0, "Europe/Brussels"), ZoneMark(trip, "Asia/Tokyo")), since, tokyo)
        assertEquals("settled in Brussels before the trip", d("2026-12-01"), clock.gameDay(lateEvening))
        assertEquals("the plain current zone would move it", d("2026-12-02"), DayRules.gameDay(lateEvening, tokyo))
        val inTokyo = trip + 3_600_000L // 19:00 in Tokyo
        assertEquals(d("2026-12-02"), clock.gameDay(inTokyo))
        assertEquals(tokyo, clock.zoneAt(inTokyo))
        assertEquals("before the first mark: the first zone, nothing invented", bxl, clock.zoneAt(-5))
        // Before the switch-over the old rule and old week numbers are kept.
        val springOld = DayClock(listOf(ZoneMark(0, "Europe/Brussels")), at("2026-04-10T12:00"), bxl)
        assertEquals(d("2026-03-28"), springOld.gameDay(at("2026-03-29T04:30")))
        assertTrue(springOld.isLegacyDay(d("2026-03-29")))
        assertEquals(DayRules.legacyWeekId(d("2026-03-29")), springOld.weekId(d("2026-03-29")))
        val springNew = DayClock(listOf(ZoneMark(0, "Europe/Brussels")), at("2026-03-01T12:00"), bxl)
        assertEquals(d("2026-03-29"), springNew.gameDay(at("2026-03-29T04:30")))
        assertEquals("a broken zone id falls back", bxl, DayClock(listOf(ZoneMark(0, "Not/AZone")), 0, bxl).zoneAt(1))
    }

    @Test fun n05_calendarStatisticsAndGameDaysStayApart() {
        val logs = listOf(
            LogEntry(1, 1, Moment.BEDTIME, MediaType.SERIES, at("2026-12-01T22:00"), 45, 1.0, "PLUS"),
            LogEntry(2, 1, Moment.BEDTIME, MediaType.SERIES, at("2026-12-02T00:30"), 45, 1.0, "PLUS"),
        )
        val snap = Snapshot(emptyList(), logs, freeze = false, dayClock = DayClock(fallback = bxl), asOf = d("2026-12-01"))
        val oldZone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Brussels"))
            val s = snap.copy()
            // Calendar: one episode on each date (history, heatmap, recap).
            assertEquals(d("2026-12-02"), s.dayOf(logs[1].at))
            assertEquals(45, s.minutesOn(d("2026-12-01"))); assertEquals(45, s.minutesOn(d("2026-12-02")))
            // Game day: both belong to the 1st (streak, daily goal).
            assertEquals(setOf(d("2026-12-01")), s.activeDays)
            assertEquals(2, s.today.size)
            assertEquals(1, s.currentStreak)
            // The timestamp itself is never changed.
            assertEquals(at("2026-12-02T00:30"), s.logs[1].at)
        } finally { java.util.TimeZone.setDefault(oldZone) }
    }
}

package com.hobbies.tracker.data

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

/**
 * B03b: the one place that says what "a day" is in Hobbies. Pure Kotlin, no Android, fully unit tested.
 * The web version (`web/dayrules.js`) and the Claude connector (`supabase/functions/hobbies-mcp/dayrules.ts`) implement
 * the same rules, checked against the same cases in `test-fixtures/b03b/day-rules.json`.
 *
 * Three kinds of time, kept apart on purpose:
 * 1. **Calendar day** ([calendarDay]): starts at local midnight. History screens, heatmaps, the weekly recap, the monthly
 *    recap, "minutes today vs scrolling" and timestamps use it.
 * 2. **Game day** ([gameDay]): starts at 04:00 local time and ends at 04:00 the next day. Everything with a daily rule uses
 *    it: the streak (Home, Hero, Stats, widgets, online snapshot), the daily goal, streak freezes, missed days, HP and home
 *    damage, daily quests, the 3-surprises-a-day cap, pity, golden days and the weekly RPG boundaries. An episode at 00:30
 *    counts for the game day before, while its timestamp and calendar date stay what they are.
 *    The **RPG week** runs from Monday 04:00 to the next Monday 04:00 (the ISO week of the game day).
 * 3. **Quiet hours and bedtime** (system/QuietHours, WindDown, Stats.bedtimeEpisodesTonight, the bedtime reminder): their
 *    own clock times, unrelated to either day. They are not moved to 04:00.
 *
 * Which zone: an event's day is worked out in the time zone the phone was in when it happened ([DayClock]); the hero
 * remembers zone changes it sees, so travelling later never moves a settled day. Times are compared as local clock time
 * (never "24 hours later"), so daylight-saving days of 23 or 25 hours are handled.
 */
object DayRules {
    /** The game day starts at 04:00 local time. Not configurable (B03b). */
    const val RESET_HOUR = 4

    fun calendarDay(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    /** The game day of moment [t]: local clock time before 04:00 belongs to the day before. DST-safe. */
    fun gameDay(t: Long, zone: ZoneId): LocalDate {
        val local = Instant.ofEpochMilli(t).atZone(zone).toLocalDateTime()
        return if (local.hour < RESET_HOUR) local.toLocalDate().minusDays(1) else local.toLocalDate()
    }

    /**
     * The rule used before B03b: "4 hours earlier, then the date". Equal to [gameDay] except for one hour on the two
     * daylight-saving days a year. Kept only so days settled before B03b keep exactly the result they had ([DayClock.since]).
     */
    fun legacyGameDay(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t - RESET_HOUR * 3_600_000L).atZone(zone).toLocalDate()

    /** When game day [d] starts (04:00 local; if a DST jump skips 04:00, the first moment after it). */
    fun gameDayStart(d: LocalDate, zone: ZoneId): Long = d.atTime(RESET_HOUR, 0).atZone(zone).toInstant().toEpochMilli()

    /** The next reset after [now]. */
    fun nextReset(now: Long, zone: ZoneId): Long = gameDayStart(gameDay(now, zone).plusDays(1), zone)

    /** The next moment widgets should refresh: a minute after midnight or a minute after the reset, whichever is first. */
    fun nextRefresh(now: Long, zone: ZoneId): Long {
        val midnight = calendarDay(now, zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 60_000L
        return minOf(midnight, nextReset(now, zone) + 60_000L)
    }

    /** The RPG week a game day belongs to (ISO week-based year * 100 + week). */
    fun weekId(d: LocalDate): Int = d.get(IsoFields.WEEK_BASED_YEAR) * 100 + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

    /**
     * The week number the hero's day walk used before B03b (calendar year * 100 + ISO week). It splits the ISO week that
     * spans New Year in two, so the free weekly freeze could be used twice that week. Kept for days before B03b only.
     */
    fun legacyWeekId(d: LocalDate): Int = d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) + d.year * 100

    /** Monday of the week of [d] (game days: the RPG week; calendar days: the recap week). */
    fun weekStart(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun zoneOf(id: String?, fallback: ZoneId): ZoneId = id?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: fallback
}

/** From moment [from] on, the phone was in time zone [zone] (as the hero saw it). */
@Serializable
data class ZoneMark(val from: Long, val zone: String)

/**
 * Turns moments into game days the same way every time (B03b).
 * - [marks]: the time zones the phone was in, oldest first. A moment uses the zone of the last mark at or before it;
 *   a moment before the first mark uses the first mark's zone (the zone when B03b arrived: history before it has no
 *   zone, and none is invented). Without marks: [fallback] (the phone's current zone).
 * - [since]: the B03b switch-over moment. Days before it keep the rules they were settled with ([DayRules.legacyGameDay],
 *   [DayRules.legacyWeekId]) and, for the visible streak, the calendar days the old streak counted too. 0 = new rules only.
 */
data class DayClock(
    val marks: List<ZoneMark> = emptyList(),
    val since: Long = 0L,
    val fallback: ZoneId = ZoneId.systemDefault(),
) {
    private val zones: List<Pair<Long, ZoneId>> by lazy { marks.map { it.from to DayRules.zoneOf(it.zone, fallback) } }

    fun zoneAt(t: Long): ZoneId {
        val z = zones
        if (z.isEmpty()) return fallback
        var out = z.first().second
        for ((from, zone) in z) if (from <= t) out = zone else break
        return out
    }

    fun gameDay(t: Long): LocalDate = if (t < since) DayRules.legacyGameDay(t, zoneAt(t)) else DayRules.gameDay(t, zoneAt(t))

    fun calendarDay(t: Long): LocalDate = DayRules.calendarDay(t, zoneAt(t))

    /** The first game day under the B03b rules, or null when there was nothing before ([since] = 0). */
    val ruleDay: LocalDate? by lazy { if (since > 0) DayRules.gameDay(since, zoneAt(since)) else null }

    fun isLegacyDay(d: LocalDate): Boolean = ruleDay?.let { d.isBefore(it) } ?: false

    /** The week number of a game day for the free weekly freeze: the old numbering before [ruleDay], ISO weeks after. */
    fun weekId(d: LocalDate): Int = if (isLegacyDay(d)) DayRules.legacyWeekId(d) else DayRules.weekId(d)
}

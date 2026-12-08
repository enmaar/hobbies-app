package com.hobbies.tracker.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * One week of hobbies (Monday to Sunday, calendar days of the phone's zone). B24 (D81): hobby time is split into timed
 * and estimated; the pop-up count is only a count (the old "each catch = 10 minutes of scrolling saved" guess is gone).
 */
data class WeekSummary(
    val start: LocalDate,
    val end: LocalDate,
    val minutes: Int,
    val minutesWeekBefore: Int,
    val perMoment: Map<Moment, Int>,
    val activeDays: Set<LocalDate>,
    val chapters: Int,
    val episodes: Int,
    val gameHours: Double,
    val audiobookChapters: Int,
    val finished: List<Item>,
    /** Pop-ups the scroll catcher and the Shorts blocker showed this week (a count, nothing more). */
    val caught: Int,
    val streak: Int,
    val freezeUsed: Boolean,
    /** B24: timed vs estimated from progress. */
    val time: Wellbeing.HobbyTime = Wellbeing.HobbyTime(0, 0),
    /** B24: the moment with the most time (ties: more days, then the moment order). */
    val bestMoment: Moment? = null,
    /** B24: up to 3 highlights (finished titles first, then the biggest progress). */
    val highlights: List<String> = emptyList(),
    /** B24: the moments enjoyed this week (for the goal suggestion). */
    val moments: Set<Moment> = emptySet(),
) {
    companion object {
        /** [weeksBack] 0 is this week, 1 is last week. */
        fun of(s: Snapshot, settings: Settings, weeksBack: Int = 0, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): WeekSummary {
            val start = today.minusWeeks(weeksBack.toLong()).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val end = start.plusDays(6)
            return build(s.items, s.logs, start, end, zone,
                caught = WeekCount.caughtIn(WeekCount.weekOf(start), settings),
                streak = s.currentStreak,
                freezeUsed = s.frozenDays.any { !it.isBefore(start) && !it.isAfter(end) })
        }

        /** Pure part of [of] (tests). */
        fun build(items: List<Item>, allLogs: List<LogEntry>, start: LocalDate, end: LocalDate, zone: ZoneId, caught: Int = 0, streak: Int = 0, freezeUsed: Boolean = false, now: Long = System.currentTimeMillis()): WeekSummary {
            // P4-04 (D117, DEF-32): logs and finishes dated after [now] are not counted yet.
            val all = Wellbeing.notFuture(allLogs, now)
            val r = start..end
            val before = start.minusWeeks(1)..end.minusWeeks(1)
            val logs = all.filter { Wellbeing.dayOf(it.at, zone) in r }
            val steps = logs.filter { it.kind != ProgressRules.KIND_FINISH }
            return WeekSummary(
                start = start,
                end = end,
                minutes = logs.sumOf { it.minutes },
                minutesWeekBefore = all.filter { Wellbeing.dayOf(it.at, zone) in before }.sumOf { it.minutes },
                perMoment = Moment.entries.associateWith { m -> logs.filter { it.moment == m }.sumOf { it.minutes } }.filterValues { it > 0 },
                activeDays = logs.map { Wellbeing.dayOf(it.at, zone) }.toSet(),
                chapters = steps.filter { it.type == MediaType.MANGA }.sumOf { it.units }.toInt(),
                episodes = steps.filter { it.type == MediaType.ANIME || it.type == MediaType.SERIES }.sumOf { it.units }.toInt(),
                gameHours = steps.filter { it.type == MediaType.GAME }.sumOf { it.units },
                audiobookChapters = steps.filter { it.type == MediaType.AUDIOBOOK }.sumOf { it.units }.toInt(),
                finished = items.filter { Wellbeing.finishedBy(it, now) && Wellbeing.dayOf(it.finishedAt!!, zone) in r },
                caught = caught,
                streak = streak,
                freezeUsed = freezeUsed,
                time = Wellbeing.hobbyTime(logs),
                bestMoment = Wellbeing.bestMoment(logs, zone),
                highlights = Wellbeing.highlights(items, logs, r, zone, now = now),
                moments = steps.map { it.moment }.toSet(),
            )
        }
    }
}

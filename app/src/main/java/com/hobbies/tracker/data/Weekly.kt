package com.hobbies.tracker.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** One week of hobbies (Monday to Sunday) next to the scrolling the app caught. */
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
    val caught: Int,
    val streak: Int,
    val freezeUsed: Boolean,
) {
    /** A rough guess of scrolling avoided: each catch counts as [MINUTES_PER_CATCH] minutes. */
    val scrollMinutesSaved: Int get() = caught * MINUTES_PER_CATCH

    companion object {
        const val MINUTES_PER_CATCH = 10

        /** [weeksBack] 0 is this week, 1 is last week. */
        fun of(s: Snapshot, settings: Settings, weeksBack: Int = 0): WeekSummary {
            val start = LocalDate.now().minusWeeks(weeksBack.toLong()).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val end = start.plusDays(6)
            fun inRange(d: LocalDate, a: LocalDate, b: LocalDate) = !d.isBefore(a) && !d.isAfter(b)
            val logs = s.logs.filter { inRange(s.dayOf(it.at), start, end) }
            val before = s.logs.filter { inRange(s.dayOf(it.at), start.minusWeeks(1), end.minusWeeks(1)) }
            val steps = logs.filter { it.kind != "FINISH" }
            return WeekSummary(
                start = start,
                end = end,
                minutes = logs.sumOf { it.minutes },
                minutesWeekBefore = before.sumOf { it.minutes },
                perMoment = Moment.entries.associateWith { m -> logs.filter { it.moment == m }.sumOf { it.minutes } }.filterValues { it > 0 },
                activeDays = logs.map { s.dayOf(it.at) }.toSet(),
                chapters = steps.filter { it.type == MediaType.MANGA }.sumOf { it.units }.toInt(),
                episodes = steps.filter { it.type == MediaType.ANIME || it.type == MediaType.SERIES }.sumOf { it.units }.toInt(),
                gameHours = steps.filter { it.type == MediaType.GAME }.sumOf { it.units },
                audiobookChapters = steps.filter { it.type == MediaType.AUDIOBOOK }.sumOf { it.units }.toInt(),
                finished = s.items.filter { it.finishedAt != null && inRange(s.dayOf(it.finishedAt), start, end) },
                caught = WeekCount.caughtIn(WeekCount.weekOf(start), settings),
                streak = s.currentStreak,
                freezeUsed = s.frozenDays.any { inRange(it, start, end) },
            )
        }
    }
}

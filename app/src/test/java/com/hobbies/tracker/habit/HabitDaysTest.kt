package com.hobbies.tracker.habit

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** P6-10 AC5 (D268): a private-box fixture reaches the year in review only as one count of days. */
class HabitDaysTest {
    private fun mark(habit: String, d: LocalDate, slot: String, live: Boolean = true) =
        Mark(HabitIds.eventId(habit, d, slot), habit, d, slot, d.atTime(6, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), live)

    @Test fun countsDistinctLiveDaysOfThatYearOnly() {
        val marks = listOf(
            mark("prayer", LocalDate.of(2026, 1, 2), "fajr"), mark("prayer", LocalDate.of(2026, 1, 2), "isha"),
            mark("fitness", LocalDate.of(2026, 3, 9), "visit"), mark("prayer", LocalDate.of(2026, 4, 1), "dhuhr", live = false),
            mark("prayer", LocalDate.of(2025, 12, 31), "fajr"), mark("fitness", LocalDate.of(2026, 8, 20), "visit"),
        )
        assertEquals(3, HabitDays.kept(marks, 2026))
        assertEquals(1, HabitDays.kept(marks, 2025))
        assertEquals(0, HabitDays.kept(marks, 2024))
        assertEquals(0, HabitDays.kept(emptyList(), 2026))
    }
}

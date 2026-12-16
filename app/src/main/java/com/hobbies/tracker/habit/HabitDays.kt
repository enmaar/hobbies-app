package com.hobbies.tracker.habit

/**
 * P6-10 (D268): the days of a year with at least one habit kept (live marks of any habit, by the date the habit itself
 * uses). A count only: which habit, slot, time or place is never part of it. The year in review gets only this number.
 */
object HabitDays {
    fun kept(marks: Collection<Mark>, year: Int): Int = marks.filter { it.live && it.date.year == year }.map { it.date }.toSet().size
}

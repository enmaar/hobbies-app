package com.hobbies.tracker.habit

import com.hobbies.tracker.prayer.PrayerHabit
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** P4-15a review fix F8/B-F7: the day rules are enforced by Habits itself, not only by the screen. Public sample place. */
class HabitsRulesTest {
    private val zone = ZoneId.of("Europe/London")
    private val d = LocalDate.of(2026, 6, 10)
    private val on = PrayerHabit.Settings(on = true).withSetup(PrayerHabit.Setup(lat = 51.5, lng = -0.1), d.minusDays(30))
    private fun view(s: PrayerHabit.Settings) =
        HabitView(emptyMap(), mapOf(PrayerHabit.ID to Json.encodeToString(PrayerHabit.Settings.serializer(), s)), emptyMap(), 1)
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(d, java.time.LocalTime.of(h, m), zone).toInstant().toEpochMilli()

    @Test fun markingFollowsTheWindowsAndDates() {
        val v = view(on)
        val t = PrayerHabit.times(on.setup, d)!!
        assertNull(Habits.refuse(d, "dhuhr", zone, t.of("dhuhr") + 60_000, marking = true, v = v))
        assertEquals("HABIT-E01", Habits.refuse(d, "asr", zone, t.of("dhuhr") + 60_000, marking = true, v = v)!!.code) // not open yet
        assertEquals("HABIT-E01", Habits.refuse(d.plusDays(1), "fajr", zone, at(14), marking = true, v = v)!!.code) // future date
        assertEquals("HABIT-E01", Habits.refuse(d.minusDays(3), "dhuhr", zone, at(14), marking = true, v = v)!!.code) // too old
        assertNull(Habits.refuse(d.minusDays(2), "dhuhr", zone, at(14), marking = true, v = v))
        assertEquals("HABIT-E01", Habits.refuse(d, "nope", zone, at(23), marking = true, v = v)!!.code) // not tracked
    }

    @Test fun unmarkingFollowsTheDatesAndNothingWorksWhileOff() {
        val v = view(on)
        assertNull(Habits.refuse(d.minusDays(2), "dhuhr", zone, at(14), marking = false, v = v))
        assertEquals("HABIT-E01", Habits.refuse(d.minusDays(3), "dhuhr", zone, at(14), marking = false, v = v)!!.code)
        val off = view(on.copy(on = false))
        assertEquals("HABIT-OFF", Habits.refuse(d, "dhuhr", zone, at(14), marking = true, v = off)!!.code)
        assertEquals("HABIT-OFF", Habits.refuse(d, "dhuhr", zone, at(14), marking = false, v = off)!!.code)
    }
}

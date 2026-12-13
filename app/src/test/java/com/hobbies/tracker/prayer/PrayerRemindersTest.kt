package com.hobbies.tracker.prayer

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** P4-15b (D166): the reminder rules. Public sample places only (London), synthetic dates. */
class PrayerRemindersTest {
    private val london = PrayerHabit.Setup(lat = 51.5, lng = -0.1)
    private val zone = ZoneId.of("Europe/London")
    private val d = LocalDate.of(2026, 6, 10)
    private val min = 60_000L
    private val never: (LocalDate, String) -> Boolean = { _, _ -> false }

    private fun settings(on: List<String>, delay: Int = 0, setup: PrayerHabit.Setup = london, testUntil: Long? = null) =
        PrayerHabit.Settings(on = true, reminders = PrayerReminders.Settings(on, delay, testUntil)).withSetup(setup, d.minusDays(30))

    private fun at(date: LocalDate, h: Int, m: Int) = ZonedDateTime.of(date, LocalTime.of(h, m), zone).toInstant().toEpochMilli()
    private fun open(s: PrayerHabit.Settings, date: LocalDate, p: String) = PrayerHabit.plan(s.setup, date)!!.windows.getValue(p).open
    private fun close(s: PrayerHabit.Settings, date: LocalDate, p: String) = PrayerHabit.plan(s.setup, date)!!.windows.getValue(p).close

    @Test fun offByDefaultNothingIsScheduledOrShown() {
        val s = PrayerHabit.Settings(on = true).withSetup(london, d)
        assertTrue(s.reminders.prayers.isEmpty())
        assertNull(PrayerReminders.next(s, at(d, 6, 0), zone, false))
        assertNull(PrayerReminders.due(s, at(d, 13, 30), zone, false, never))
        // Tracking off: even switched-on reminders stay quiet.
        val off = settings(listOf("dhuhr")).copy(on = false)
        assertNull(PrayerReminders.next(off, at(d, 6, 0), zone, false))
    }

    @Test fun aReminderComesAtTheStartOfItsPrayersTimePlusTheDelay() {
        val s = settings(listOf("dhuhr"))
        val n = PrayerReminders.next(s, at(d, 6, 0), zone, false)!!
        assertEquals(d, n.date); assertEquals(listOf("dhuhr"), n.group)
        assertEquals(open(s, d, "dhuhr"), n.at); assertEquals(close(s, d, "dhuhr"), n.end)
        val late = settings(listOf("dhuhr"), delay = 10)
        assertEquals(open(s, d, "dhuhr") + 10 * min, PrayerReminders.next(late, at(d, 6, 0), zone, false)!!.at)
        // An unknown delay is held to the largest choice.
        val odd = settings(listOf("dhuhr"), delay = 999)
        assertEquals(open(s, d, "dhuhr") + 30 * min, PrayerReminders.next(odd, at(d, 6, 0), zone, false)!!.at)
    }

    @Test fun nextIsStrictlyLaterSoAFiredReminderIsNeverScheduledAgain() {
        val s = settings(listOf("dhuhr", "maghrib"))
        val first = PrayerReminders.next(s, at(d, 6, 0), zone, false)!!
        val second = PrayerReminders.next(s, first.at, zone, false)!!
        assertEquals(listOf("maghrib"), second.group)
        val third = PrayerReminders.next(s, second.at, zone, false)!!
        assertEquals(d.plusDays(1), third.date); assertEquals(listOf("dhuhr"), third.group)
    }

    @Test fun aClockSetBackNeverRepeatsAShownReminder() {
        val s = settings(listOf("dhuhr", "maghrib"))
        val dhuhr = PrayerReminders.next(s, at(d, 6, 0), zone, false)!!
        // Shown at its start, then the clock goes back a few minutes: the next alarm is the following reminder, not dhuhr again.
        val back = dhuhr.at - 5 * min
        assertEquals(dhuhr.at, PrayerReminders.next(s, back, zone, false)!!.at)
        assertEquals(listOf("maghrib"), PrayerReminders.next(s, back, zone, false, shownUpTo = dhuhr.at)!!.group)
    }

    @Test fun aCombinedGroupGetsOneReminderAtTheGroupStart() {
        val g = london.copy(groups = listOf(listOf("dhuhr", "asr"), listOf("maghrib", "isha")))
        val s = settings(listOf("asr"), setup = g)
        val day = PrayerReminders.ofDate(s, d)
        assertEquals(1, day.size)
        assertEquals(listOf("dhuhr", "asr"), day[0].group)
        assertEquals(open(s, d, "dhuhr"), day[0].at)
        assertEquals("Dhuhr and Asr", PrayerReminders.label(day[0].group))
    }

    @Test fun anUntrackedPrayerNeverReminds() {
        val s = settings(listOf("fajr"), setup = london.copy(groups = listOf(listOf("dhuhr"), listOf("asr"))))
        assertTrue(PrayerReminders.ofDate(s, d).isEmpty())
        assertFalse(PrayerReminders.active(s, at(d, 6, 0), false))
        assertNull(PrayerReminders.next(s, at(d, 6, 0), zone, false))
    }

    @Test fun noPlaceNoTimesNoReminder() {
        val s = PrayerHabit.Settings(on = true, setup = PrayerHabit.Setup(), reminders = PrayerReminders.Settings(listOf("dhuhr")))
        assertTrue(PrayerReminders.ofDate(s, d).isEmpty())
        assertNull(PrayerReminders.next(s, at(d, 6, 0), zone, false))
    }

    @Test fun dueShowsOnlyWhileTheTimeIsOpenAndNotMarked() {
        val s = settings(listOf("dhuhr"))
        val o = open(s, d, "dhuhr"); val e = close(s, d, "dhuhr")
        assertNull(PrayerReminders.due(s, o - min, zone, false, never)) // not yet
        assertEquals(o, PrayerReminders.due(s, o, zone, false, never)!!.at)
        assertNotNull(PrayerReminders.due(s, e - min, zone, false, never)) // a delayed alarm still shows inside the time
        assertNull(PrayerReminders.due(s, e, zone, false, never)) // the time ended: nothing (no "missed")
        assertNull(PrayerReminders.due(s, o + min, zone, false) { date, p -> date == d && p == "dhuhr" }) // already marked
    }

    @Test fun aCombinedGroupStillRemindsWhileOneOfItsPrayersIsUnmarked() {
        val g = london.copy(groups = listOf(listOf("dhuhr", "asr")))
        val s = settings(listOf("dhuhr"), setup = g)
        val o = open(s, d, "dhuhr")
        assertNotNull(PrayerReminders.due(s, o + min, zone, false) { _, p -> p == "dhuhr" })
        assertNull(PrayerReminders.due(s, o + min, zone, false) { _, p -> p == "dhuhr" || p == "asr" })
    }

    @Test fun lateEveningPastMidnightBelongsToTheEveningsDate() {
        val s = settings(listOf("isha"))
        val e = close(s, d, "isha")
        val now = e - 5 * min
        assertTrue("June in London: the night's middle is after civil midnight", now > at(d.plusDays(1), 0, 0))
        val r = PrayerReminders.due(s, now, zone, false, never)!!
        assertEquals(d, r.date); assertEquals(listOf("isha"), r.group)
        assertNull(PrayerReminders.due(s, now, zone, false) { date, p -> date == d && p == "isha" })
    }

    @Test fun dstDaysUseTheSameInstantsAsThePrayerScreen() {
        for (day in listOf(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25))) {
            val s = settings(listOf("fajr", "dhuhr"))
            val n = PrayerReminders.next(s, at(day.minusDays(1), 22, 0), zone, false)!!
            assertEquals(day, n.date)
            assertEquals(open(s, day, "fajr"), n.at)
            assertEquals(open(s, day, "dhuhr"), PrayerReminders.next(s, n.at, zone, false)!!.at)
        }
    }

    @Test fun aZoneChangeKeepsTheSameInstants() {
        val s = settings(listOf("dhuhr"))
        val now = at(d, 6, 0)
        val tokyo = PrayerReminders.next(s, now, ZoneId.of("Asia/Tokyo"), false)!!
        assertEquals(PrayerReminders.next(s, now, zone, false)!!.at, tokyo.at)
        assertEquals(open(s, tokyo.date, "dhuhr"), tokyo.at)
        assertTrue(tokyo.at > now)
    }

    @Test fun hobbiesTestRunsOnlyInsideTheFourteenDayWindow() {
        val now = at(d, 6, 0)
        val none = settings(listOf("dhuhr"))
        assertFalse(PrayerReminders.active(none, now, true))
        assertNull(PrayerReminders.next(none, now, zone, true))
        val on = settings(listOf("dhuhr"), testUntil = now + PrayerReminders.TEST_WINDOW_MS)
        assertNotNull(PrayerReminders.next(on, now, zone, true))
        // Nothing is scheduled past the window's end, and nothing shows once it ended.
        val ending = settings(listOf("dhuhr"), testUntil = open(on, d, "dhuhr") - min)
        assertNull(PrayerReminders.next(ending, now, zone, true))
        assertNull(PrayerReminders.due(ending, open(on, d, "dhuhr") + min, zone, true, never))
        // The real app ignores the test window.
        assertNotNull(PrayerReminders.next(none, now, zone, false))
    }

    @Test fun toggleOpensAndClosesTheTestWindow() {
        val now = at(d, 6, 0)
        val s = settings(emptyList())
        val on = PrayerReminders.toggle(s, listOf("dhuhr"), true, now, isTest = true)
        assertEquals(listOf("dhuhr"), on.reminders.prayers)
        assertEquals(now + PrayerReminders.TEST_WINDOW_MS, on.reminders.testUntil)
        assertTrue(PrayerReminders.isOn(on, listOf("dhuhr"), now, true))
        // A second switch keeps the same window.
        val two = PrayerReminders.toggle(on, listOf("asr"), true, now + min, isTest = true)
        assertEquals(on.reminders.testUntil, two.reminders.testUntil)
        // The last switch off closes it (the kill switch).
        val off = PrayerReminders.toggle(PrayerReminders.toggle(two, listOf("asr"), false, now, true), listOf("dhuhr"), false, now, true)
        assertTrue(off.reminders.prayers.isEmpty()); assertNull(off.reminders.testUntil)
        // After the window ended the old switches show off; switching one on starts fresh with only that one.
        val later = now + PrayerReminders.TEST_WINDOW_MS + min
        assertFalse(PrayerReminders.isOn(two, listOf("dhuhr"), later, true))
        val again = PrayerReminders.toggle(two, listOf("maghrib"), true, later, true)
        assertEquals(listOf("maghrib"), again.reminders.prayers)
        assertEquals(later + PrayerReminders.TEST_WINDOW_MS, again.reminders.testUntil)
        // The real app never sets a window.
        val real = PrayerReminders.toggle(s, listOf("dhuhr"), true, now, isTest = false)
        assertNull(real.reminders.testUntil)
        assertTrue(PrayerReminders.isOn(real, listOf("dhuhr"), now, false))
    }

    @Test fun anOlderBoxWithoutRemindersReadsAsOffAndOldCodeIgnoresTheField() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val old = """{"habit":"prayer","on":true,"setup":{"lat":51.5,"lng":-0.1},"history":[],"showOnHome":false}"""
        val s = json.decodeFromString(PrayerHabit.Settings.serializer(), old)
        assertTrue(s.on); assertEquals(PrayerReminders.Settings(), s.reminders)
        val withR = json.encodeToString(PrayerHabit.Settings.serializer(), settings(listOf("dhuhr"), delay = 5))
        assertTrue(withR.contains("\"reminders\""))
        assertEquals(PrayerReminders.Settings(listOf("dhuhr"), 5), json.decodeFromString(PrayerHabit.Settings.serializer(), withR).reminders)
    }

    @Test fun silentAtNightAndWhileDriving() {
        assertTrue(PrayerReminders.silent(at(d, 22, 0), zone, false))
        assertTrue(PrayerReminders.silent(at(d, 3, 30), zone, false))
        assertFalse(PrayerReminders.silent(at(d, 13, 0), zone, false))
        assertTrue(PrayerReminders.silent(at(d, 13, 0), zone, true))
    }

    @Test fun theWordingNeverNamesAPrayerATimeOrACount() {
        val text = (PrayerReminders.TITLE + " " + PrayerReminders.TEXT).lowercase()
        (PrayerHabit.PRAYERS + PrayerHabit.LABELS.values.map { it.lowercase() } + listOf("prayer", "salat", "pray", "missed")).forEach {
            assertFalse(it, text.contains(it))
        }
        assertFalse(text.any { it.isDigit() })
    }
}

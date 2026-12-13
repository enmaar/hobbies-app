package com.hobbies.tracker.prayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** P4-15 (D161): prayer as a habit. Public sample places only. */
class PrayerHabitTest {
    private val london = PrayerHabit.Setup(lat = 51.5, lng = -0.1)
    private val zone = ZoneId.of("Europe/London")
    private val d = LocalDate.of(2026, 6, 10)

    @Test fun separatePrayersOpenAtTheirOwnTimeAndCloseAtTheNext() {
        val t = PrayerHabit.times(london, d)!!
        val p = PrayerHabit.plan(london, d)!!
        assertEquals(PrayerHabit.PRAYERS, p.windows.keys.toList())
        assertEquals(t.of("fajr"), p.windows["fajr"]!!.open); assertEquals(t.of("sunrise"), p.windows["fajr"]!!.close)
        assertEquals(t.of("asr"), p.windows["dhuhr"]!!.close)
        assertEquals(t.of("midnight"), p.windows["isha"]!!.close)
        p.windows.values.forEach { assertTrue(it.open < it.close) }
    }

    @Test fun aCombinedGroupOpensAllItsPrayersAtTheGroupStart() {
        val s = london.copy(groups = listOf(listOf("dhuhr", "asr"), listOf("maghrib", "isha")))
        val t = PrayerHabit.times(s, d)!!
        val p = PrayerHabit.plan(s, d)!!
        assertEquals(listOf("dhuhr", "asr", "maghrib", "isha"), p.windows.keys.toList())
        assertEquals(t.of("dhuhr"), p.windows["asr"]!!.open)
        assertEquals(t.of("maghrib"), p.windows["dhuhr"]!!.close)
        assertEquals(t.of("maghrib"), p.windows["isha"]!!.open)
        assertEquals(t.of("midnight"), p.windows["maghrib"]!!.close)
        assertEquals(listOf("dhuhr", "asr", "maghrib", "isha"), s.tracked)
    }

    @Test fun lateEveningStillBelongsToTheEveningsDate() {
        val p = PrayerHabit.plan(london, d)!!
        val close = p.lastClose!!
        assertEquals(d, PrayerHabit.prayerDate(london, close - 60_000, zone))
        assertEquals(d.plusDays(1), PrayerHabit.prayerDate(london, close + 60_000, zone))
        val noon = ZonedDateTime.of(d, java.time.LocalTime.NOON, zone).toInstant().toEpochMilli()
        assertEquals(d, PrayerHabit.prayerDate(london, noon, zone))
        // In June the middle of the night is past civil midnight: 00:10 still belongs to the day before.
        val after = ZonedDateTime.of(d.plusDays(1), java.time.LocalTime.of(0, 10), zone).toInstant().toEpochMilli()
        if (after < close) assertEquals(d, PrayerHabit.prayerDate(london, after, zone))
    }

    @Test fun dstDaysKeepTheRealInstants() {
        // Times are UTC instants: the day the clocks change, local times shift by the hour but the sun does not.
        val before = PrayerHabit.times(london, LocalDate.of(2026, 3, 28))!!
        val after = PrayerHabit.times(london, LocalDate.of(2026, 3, 29))!!
        val dayMs = 86_400_000L
        assertTrue(kotlin.math.abs(after.of("dhuhr") - before.of("dhuhr") - dayMs) < 60_000)
        val localBefore = java.time.Instant.ofEpochMilli(before.of("dhuhr")).atZone(zone).toLocalTime()
        val localAfter = java.time.Instant.ofEpochMilli(after.of("dhuhr")).atZone(zone).toLocalTime()
        assertEquals(localBefore.hour + 1, localAfter.hour)
    }

    @Test fun problemsAreFoundBeforeAnyTime() {
        assertEquals("Set your place first.", PrayerHabit.problem(PrayerHabit.Setup()))
        assertNull(PrayerHabit.problem(london))
        assertNotNull(PrayerHabit.problem(london.copy(groups = listOf(listOf("asr"), listOf("asr")))))
        assertNotNull(PrayerHabit.problem(london.copy(groups = listOf(listOf("lunch")))))
        assertNotNull(PrayerHabit.problem(london.copy(method = "nope")))
        assertNotNull(PrayerHabit.problem(london.copy(lat = 70.0)))
        assertNotNull(PrayerHabit.problem(london.copy(offsets = mapOf("asr" to 31))))
        assertNotNull(PrayerHabit.problem(london.copy(groups = emptyList())))
        assertNull(PrayerHabit.plan(PrayerHabit.Setup(), d))
        PrayerTimes.methods.forEach { m -> assertNotNull(m.id, PrayerHabit.plan(london.copy(method = m.id), d)) }
    }

    @Test fun placesAreRounded() {
        assertEquals(51.5, PrayerHabit.round(51.5123), 1e-9)
        assertEquals(-0.1, PrayerHabit.round(-0.1234), 1e-9)
        assertEquals(139.7, PrayerHabit.round(139.6917), 1e-9)
    }

    @Test fun settingsHistoryNeverRewritesPastDays() {
        val s0 = PrayerHabit.Settings(on = true).withSetup(london, d)
        assertEquals(PrayerHabit.PRAYERS.toSet(), s0.trackedOn(d))
        assertTrue(s0.trackedOn(d.minusDays(1)).isEmpty())
        val four = london.copy(groups = listOf(listOf("dhuhr"), listOf("asr"), listOf("maghrib"), listOf("isha")))
        val s1 = s0.withSetup(four, d.plusDays(5))
        assertEquals(PrayerHabit.PRAYERS.toSet(), s1.trackedOn(d.plusDays(4)))
        assertEquals(four.tracked.toSet(), s1.trackedOn(d.plusDays(5)))
        // A grouping-only or method change adds no history version.
        val s2 = s1.withSetup(four.copy(method = "ISNA", groups = listOf(listOf("dhuhr", "asr"), listOf("maghrib", "isha"))), d.plusDays(6))
        assertEquals(s1.history, s2.history)
        // Two changes on one day keep one version for that day.
        val s3 = s2.withSetup(london, d.plusDays(6)).withSetup(four, d.plusDays(6))
        assertEquals(s2.history, s3.history.filter { it.from != d.plusDays(6).toString() })
        assertEquals("prayer", s3.habit)
    }

    @Test fun travelHintWhenTheZoneIsFarFromThePlace() {
        val now = ZonedDateTime.of(d, java.time.LocalTime.NOON, zone).toInstant().toEpochMilli()
        assertFalse(PrayerHabit.zoneLooksFar(london, now, zone))
        assertTrue(PrayerHabit.zoneLooksFar(london, now, ZoneId.of("Asia/Tokyo")))
    }

    @Test fun noWindowIsEverEmptyOrInverted() {
        // Every method, Asr setting and high-latitude rule, extreme offsets, both groupings, a whole year at far-north and
        // tropical sample places: each tracked window opens before it closes (review fix A-F4/B-F3).
        val places = listOf(64.1 to -21.9, 59.9 to 10.8, 51.5 to -0.1, 21.4 to 39.8, -33.9 to 151.2)
        val groupings = listOf(listOf(listOf("fajr"), listOf("dhuhr"), listOf("asr"), listOf("maghrib"), listOf("isha")),
            listOf(listOf("dhuhr", "asr"), listOf("maghrib", "isha")))
        val offsets = listOf(emptyMap(), mapOf("isha" to 30, "midnight" to -30, "maghrib" to 30), mapOf("fajr" to 30, "sunrise" to -30))
        var checked = 0
        for ((lat, lng) in places) for (m in PrayerTimes.methods) for (hl in PrayerTimes.HighLat.values()) for (g in groupings) for (o in offsets) {
            val s = PrayerHabit.Setup(groups = g, method = m.id, highLat = hl.name, lat = lat, lng = lng, offsets = o)
            var day = LocalDate.of(2026, 1, 1)
            while (day.year == 2026) {
                val p = PrayerHabit.plan(s, day)!!
                p.windows.forEach { (k, w) -> assertTrue("$k $lat ${m.id} ${hl.name} $day $o", w.open < w.close) }
                // The moment the last prayer opens, it still belongs to its own date (also when it opens after midnight).
                val z = java.time.ZoneOffset.ofHours(Math.round(lng / 15.0).toInt())
                val last = p.windows.values.maxOf { it.open }
                assertEquals("$lat ${m.id} ${hl.name} $day $o", day, PrayerHabit.prayerDate(s, last + 60_000, z))
                checked++
                day = day.plusDays(15)
            }
        }
        assertTrue(checked > 1000)
    }

    @Test fun travelHintFoldsAroundTheDateLine() {
        val now = ZonedDateTime.of(d, java.time.LocalTime.NOON, zone).toInstant().toEpochMilli()
        // UTC+13 at longitude -179.9 is one hour away across the date line, not 25.
        assertFalse(PrayerHabit.zoneLooksFar(london.copy(lng = -179.9), now, ZoneId.of("Pacific/Auckland")))
        assertFalse(PrayerHabit.zoneLooksFar(london.copy(lng = -157.4), now, ZoneId.of("Pacific/Kiritimati")))
        assertTrue(PrayerHabit.zoneLooksFar(london.copy(lng = 120.0), now, ZoneId.of("America/New_York")))
    }
}

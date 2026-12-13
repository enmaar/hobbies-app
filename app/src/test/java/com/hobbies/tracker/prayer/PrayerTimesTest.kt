package com.hobbies.tracker.prayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs

/** P4-15 (D161) acceptance row 1: every method against an independent implementation, public sample places, 0°–65°. */
class PrayerTimesTest {
    private fun rows() = javaClass.getResourceAsStream("/prayer/reference.csv")!!.bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }

    @Test fun matchesReferenceWithinAMinute() {
        var worst = 0.0; var n = 0
        for (line in rows()) {
            val f = line.split(",")
            val m = PrayerTimes.method(f[0])
            assertEquals(f[0], m.id)
            val hl = when (f[1]) { "AngleBased" -> PrayerTimes.HighLat.ANGLE; "NightMiddle" -> PrayerTimes.HighLat.MIDDLE; else -> PrayerTimes.HighLat.SEVENTH }
            val asr = if (f[2] == "Hanafi") 2 else 1
            val h = PrayerTimes.hours(LocalDate.parse(f[6]), f[4].toDouble(), f[5].toDouble(), m, asr, hl).all()
            val ref = f.drop(7).map { it.toDouble() }
            h.zip(ref).forEachIndexed { i, (a, b) ->
                val d = abs(a - b) * 60
                worst = maxOf(worst, d); n++
                assertTrue("$line time $i: $a vs $b (${"%.2f".format(d)} min)", d <= 1.0)
            }
        }
        assertTrue("checked $n times, worst ${"%.2f".format(worst)} min", n > 5000)
    }

    @Test fun everyPlaceAndDateUpTo65DegreesHasTimes() {
        for (lat in listOf(-65.0, -50.0, -30.0, 0.0, 30.0, 50.0, 60.0, 65.0)) for (d in listOf("2026-06-21", "2026-12-21", "2026-03-20"))
            for (m in PrayerTimes.methods) for (hl in PrayerTimes.HighLat.entries)
                assertNotNull("$lat $d ${m.id} $hl", PrayerTimes.day(LocalDate.parse(d), lat, 10.0, m, 1, hl))
    }

    @Test fun ordered() {
        val d = PrayerTimes.day(LocalDate.parse("2026-06-21"), 51.5, -0.13, PrayerTimes.method("MWL"))!!
        assertTrue(d.fajr < d.sunrise && d.sunrise < d.dhuhr && d.dhuhr < d.asr && d.asr < d.sunset && d.sunset <= d.maghrib && d.maghrib < d.isha && d.isha < d.midnight)
    }

    @Test fun offsetsMoveOnlyThatTime() {
        val day = LocalDate.parse("2026-01-15")
        val a = PrayerTimes.day(day, 21.42, 39.83, PrayerTimes.method("MWL"))!!
        val b = PrayerTimes.day(day, 21.42, 39.83, PrayerTimes.method("MWL"), offsets = mapOf("asr" to 3))!!
        assertEquals(a.asr + 180_000, b.asr); assertEquals(a.dhuhr, b.dhuhr)
    }

    @Test fun polarDayHasNoTimes() {
        assertEquals(null, PrayerTimes.day(LocalDate.parse("2026-06-21"), 78.2, 15.6, PrayerTimes.method("MWL")))
    }
}

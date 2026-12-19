package com.hobbies.tracker.fitness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7-09 proper BAT-3 (D771): background gym detection leaves the separate GPS try out when the fused provider is there,
 * and a stay whose readings can't decide (indoors) is re-checked every 10 minutes during the first hour after it reached
 * its time, then every 30 minutes. Counting is unchanged: a confirmed reading still counts the day the stay began.
 */
class P709BatteryProperTest {
    private val t0 = 1_800_000_000_000L
    private val stay = PresenceBody("spot_test0000001", t0, "Europe/Brussels")
    private val unsure = Presence.Reading(inside = true, accuracyOk = false, mock = false)
    private val inside = Presence.Reading(inside = true, accuracyOk = true, mock = false)

    @Test fun backgroundSkipsGpsOnlyWhenFusedExists() {
        assertEquals(listOf("fused", "network"), Presence.providersFor(listOf("fused", "network", "gps"), background = true))
        assertEquals(listOf("network", "gps"), Presence.providersFor(listOf("network", "gps"), background = true))
        assertEquals(listOf("gps"), Presence.providersFor(listOf("gps"), background = true))
        assertEquals(listOf("fused", "network", "gps"), Presence.providersFor(listOf("fused", "network", "gps"), background = false))
    }

    @Test fun inconclusiveReadingsSlowDownAfterTheFirstHour() {
        val early = t0 + Presence.STAY_MS + 10 * 60_000L
        val w1 = Presence.onAlarm(stay, early, unsure) as Presence.Next.Wait
        assertEquals(early + Presence.RETRY_MS, w1.at)
        val late = t0 + Presence.STAY_MS + 90 * 60_000L
        val w2 = Presence.onAlarm(stay, late, unsure) as Presence.Next.Wait
        assertEquals(late + 3 * Presence.RETRY_MS, w2.at)
        // Never past the stay's expiry.
        val nearEnd = t0 + Presence.EXPIRY_MS - 5 * 60_000L
        assertEquals(t0 + Presence.EXPIRY_MS, (Presence.onAlarm(stay, nearEnd, null) as Presence.Next.Wait).at)
    }

    @Test fun aLongUnsureStayTakesAboutHalfTheReadings() {
        var at = t0 + Presence.STAY_MS
        var readings = 0
        while (true) {
            val next = Presence.onAlarm(stay, at, unsure)
            readings++
            if (next !is Presence.Next.Wait) break
            if (next.at <= at) break
            at = next.at
            if (at > t0 + Presence.EXPIRY_MS) break
        }
        assertTrue("readings $readings", readings in 8..14)
    }

    @Test fun countingIsUnchanged() {
        val late = t0 + Presence.STAY_MS + 90 * 60_000L
        assertEquals(Presence.Next.Count(Presence.dayOf(stay)), Presence.onAlarm(stay, late, inside))
    }
}

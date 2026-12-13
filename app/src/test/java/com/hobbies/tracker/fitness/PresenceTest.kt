package com.hobbies.tracker.fitness

import com.hobbies.tracker.fitness.Presence.Next
import com.hobbies.tracker.fitness.Presence.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.ZoneId

/** P4-16 (D162 §3.2 V6): automatic stay detection: only a fresh confirming reading after 30 minutes counts. */
class PresenceTest {
    private val zone = "America/New_York"
    private fun t(h: Int, m: Int = 0, d: Int = 11) = ZonedDateTime.of(2027, 1, d, h, m, 0, 0, ZoneId.of(zone)).toInstant().toEpochMilli()
    private val inside = Reading(inside = true, accuracyOk = true, mock = false)
    private val outside = Reading(inside = false, accuracyOk = true, mock = false)
    private val vague = Reading(inside = true, accuracyOk = false, mock = false)
    private val fake = Reading(inside = true, accuracyOk = true, mock = true)

    private fun enter(at: Long) = (Presence.onEnter(null, "spot_a", at, zone) as Next.Wait).body

    @Test fun aConfirmedStayCountsOnItsGameDay() {
        val p = enter(t(18))
        assertEquals(Next.Count(LocalDate.of(2027, 1, 11)), Presence.onAlarm(p, t(18, 31), inside))
        // Too early: wait until 30 minutes.
        val w = Presence.onAlarm(p, t(18, 20), inside) as Next.Wait
        assertEquals(t(18, 30), w.at)
    }

    @Test fun passByWithMissedOrLateExitNeverCounts() {
        val p = enter(t(18))
        assertEquals(Next.Close, Presence.onAlarm(p, t(18, 31), outside))
        // A late exit with a reading outside, then the alarm after the jitter time: closed.
        val ex = Presence.onExit(p, t(18, 10), outside) as Next.Wait
        assertEquals(Next.Close, Presence.onAlarm(ex.body, t(18, 16), null))
    }

    @Test fun jitterExitWithinFiveMinutesKeepsTheStay() {
        val p = enter(t(18))
        assertEquals(Next.Ignore, Presence.onExit(p, t(18, 10), inside))
        val ex = Presence.onExit(p, t(18, 10), outside) as Next.Wait
        val back = Presence.onEnter(ex.body, "spot_a", t(18, 13), zone) as Next.Wait
        assertEquals(t(18), back.body.enteredAt)
        assertEquals(Next.Count(LocalDate.of(2027, 1, 11)), Presence.onAlarm(back.body, t(18, 35), inside))
        // Back after more than 5 minutes: a new stay.
        val late = Presence.onEnter(ex.body, "spot_a", t(18, 20), zone) as Next.Wait
        assertEquals(t(18, 20), late.body.enteredAt)
    }

    @Test fun noFixRetriesUntilExpiryAndBadReadingsNeverCount() {
        val p = enter(t(18))
        assertEquals(t(18, 40), (Presence.onAlarm(p, t(18, 30), null) as Next.Wait).at)
        assertTrue(Presence.onAlarm(p, t(18, 31), vague) is Next.Wait)
        assertTrue(Presence.onAlarm(p, t(18, 31), fake) is Next.Wait)
        assertEquals(Next.Close, Presence.onAlarm(p, t(22, 1), inside)) // stale after 4 hours (phone died at the gym)
    }

    @Test fun aStayCrossingFourAmCountsForTheDayItReachedThirtyMinutes() {
        val p = enter(t(3, 40, d = 12)) // 03:40 Tuesday = Monday's game day; 30 min later 04:10 = Tuesday
        assertEquals(Next.Count(LocalDate.of(2027, 1, 12)), Presence.onAlarm(p, t(4, 15, d = 12), inside))
        val q = enter(t(3, 0, d = 18)) // Monday 03:00 -> 03:30 still Sunday's game day (previous RPG week)
        assertEquals(Next.Count(LocalDate.of(2027, 1, 17)), Presence.onAlarm(q, t(3, 45, d = 18), inside))
    }

    @Test fun duplicateEnterIsIgnored() {
        val p = enter(t(18))
        assertEquals(Next.Ignore, Presence.onEnter(p, "spot_a", t(18, 5), zone))
        assertEquals(Next.Ignore, Presence.onAlarm(null, t(18, 5), inside))
    }

    @Test fun distanceAndChecks() {
        val s = Spot("spot_a", "Sample", 51.5007, -0.1246) // a public landmark, synthetic test spot
        assertTrue(Presence.checks(listOf(s), 51.5010, -0.1240, 20f, false))
        assertFalse(Presence.checks(listOf(s), 51.5100, -0.1246, 20f, false)) // ~1 km
        assertFalse(Presence.checks(listOf(s), 51.5010, -0.1240, 500f, false))
        assertFalse(Presence.checks(listOf(s), 51.5010, -0.1240, 20f, true))
        assertTrue(Presence.reading(s, 51.5010, -0.1240, 20f, false).confirmsInside)
        assertEquals(111_195.0, Presence.distance(0.0, 0.0, 1.0, 0.0), 50.0)
    }
}

package com.hobbies.tracker.fitness

import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.FakeWrapper
import com.hobbies.tracker.privatebox.MemRows
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

/**
 * P7-09 BAT-1 / BAT-2 (DEFERRED "Closeout B L1"): automatic gym detection never takes a location reading it doesn't need,
 * and a write that keeps failing is retried more and more slowly and then stops, instead of every 10 minutes forever.
 * Nothing about counting changes: a failed write still keeps the stay, and a later good write still counts it.
 */
class P709GymBatteryTest {
    private lateinit var tmp: File
    private val zone = ZoneId.of("America/New_York")
    private var now = java.time.ZonedDateTime.of(2027, 1, 5, 18, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun today(): LocalDate = com.hobbies.tracker.data.DayRules.gameDay(now, zone)
    private val spot = Spot("spot_test0000001", "Gym", 51.5033, -0.1196)
    private val inside = Presence.Reading(inside = true, accuracyOk = true, mock = false)
    private val autoOk: (FitnessSettings, Long) -> Boolean = { s, _ -> s.on && s.auto && s.spots.isNotEmpty() }
    private var reads = 0

    @Before fun setUp() { tmp = Files.createTempDirectory("p709g").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    private inner class Phone {
        val rows = MemRows()
        val engine = BoxEngine(rows, File(tmp, "p").apply { mkdirs() }, FakeWrapper(), "test", clock = { now }, freeBytes = { 10L shl 30 })
        val store = FitnessStore(engine, { now })
        init {
            runBlocking {
                val n = engine.beginSetup()
                assertTrue(engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
                assertTrue(store.setOn(true, today(), null).ok)
                assertTrue(store.editSettings(null, today()) { it.copy(spots = listOf(spot), auto = true) }.ok)
            }
        }
        fun view() = runBlocking { store.fresh(today())!! }
        fun event(kind: String, r: Presence.Reading? = inside) = runBlocking {
            FitnessDetect.event(store, spot.id, kind, { now }, ::today, zone.id, autoOk) { reads++; r }
        }
    }

    // ---------------------------------------------------------------- the retry schedule (pure)

    @Test fun retriesEvery10MinutesWhileTheStayCanCount() {
        val t0 = 1_000_000L
        assertEquals(t0 + 60_000 + Presence.RETRY_MS, Presence.retryAt(t0, t0 + 60_000))
        assertEquals(t0 + Presence.EXPIRY_MS + Presence.RETRY_MS, Presence.retryAt(t0, t0 + Presence.EXPIRY_MS))
    }

    @Test fun afterTheStayEndedTheWaitGrowsAndIsCapped() {
        val t0 = 0L
        val hour = 60 * 60_000L
        // 5 h in: 1 h past expiry -> wait 1 h. 6 h in: 2 h -> wait 2 h (the cap). 20 h in: still 2 h.
        assertEquals(5 * hour + hour, Presence.retryAt(t0, 5 * hour))
        assertEquals(6 * hour + 2 * hour, Presence.retryAt(t0, 6 * hour))
        assertEquals(20 * hour + Presence.RETRY_MAX_MS, Presence.retryAt(t0, 20 * hour))
        // Just past expiry the wait is never shorter than the old 10 minutes.
        assertEquals(Presence.EXPIRY_MS + 1 + Presence.RETRY_MS, Presence.retryAt(t0, Presence.EXPIRY_MS + 1))
    }

    @Test fun retriesStopAfterADay() {
        assertNull(Presence.retryAt(0L, Presence.RETRY_GIVE_UP_MS))
        assertNull(Presence.retryAt(0L, Presence.RETRY_GIVE_UP_MS + 1))
        assertNotNull(Presence.retryAt(0L, Presence.RETRY_GIVE_UP_MS - 1))
    }

    @Test fun aKeepsFailingCloseWritePlansABoundedNumberOfAlarms() {
        // Simulates the old endless loop: every alarm fails. Old code: 144 alarms a day, forever.
        var t = 0L
        var alarms = 0
        while (true) {
            val at = Presence.retryAt(0L, t) ?: break
            alarms++; t = at
            assertTrue("never more than a day of retries", alarms < 100)
        }
        assertTrue("about two dozen alarms at most, then none ($alarms)", alarms in 20..45)
    }

    @Test fun readingIsNeededOnlyWhenItDecides() {
        val p = PresenceBody(spot.id, 0L, zone.id)
        assertFalse("enter never reads", Presence.needsReading("enter", null, 1))
        assertFalse("exit with no stay (a pass-by) never reads", Presence.needsReading("exit", null, 1))
        assertFalse("alarm with no stay never reads", Presence.needsReading("alarm", null, 1))
        assertTrue("exit of an open stay reads (jitter check)", Presence.needsReading("exit", p, 1))
        assertTrue("alarm on a live stay reads", Presence.needsReading("alarm", p, Presence.EXPIRY_MS))
        assertFalse("alarm on a stale stay closes without a reading", Presence.needsReading("alarm", p, Presence.EXPIRY_MS + 1))
    }

    // ---------------------------------------------------------------- the real store

    @Test fun drivingPastASpotTakesNoReading() {
        val p = Phone()
        reads = 0
        assertEquals("ignore", p.event("exit").code)
        assertEquals("ignore", p.event("alarm").code)
        assertEquals(0, reads)
    }

    @Test fun aStaleStayClosesWithoutAReading() {
        val p = Phone()
        assertEquals("wait", p.event("enter", null).code)
        now += Presence.EXPIRY_MS + 60_000
        reads = 0
        assertEquals("close", p.event("alarm").code)
        assertEquals(0, reads)
        assertNull(p.view().presence[spot.id])
    }

    @Test fun aCloseThatKeepsFailingStopsAfterADayAndTheStayIsKept() {
        val p = Phone()
        assertEquals("wait", p.event("enter", null).code)
        now += Presence.EXPIRY_MS + 60_000
        reads = 0
        p.rows.failNextApply = true
        val o = p.event("alarm")
        assertTrue(o.code, o.code.startsWith("retry:"))
        val at = (o.alarm as FitnessDetect.Alarm.Set).at
        assertTrue("past the stay the retry waits at least 10 minutes", at - now >= Presence.RETRY_MS)
        now += Presence.RETRY_GIVE_UP_MS
        p.rows.failNextApply = true
        val stop = p.event("alarm")
        assertTrue(stop.code, stop.code.startsWith("retry-stopped:"))
        assertEquals(FitnessDetect.Alarm.Cancel, stop.alarm)
        assertEquals("no location reading for a stay that can no longer count", 0, reads)
        assertNotNull("a failed write uses nothing up: the stay record is still there", p.view().presence[spot.id])
        // The box works again: the next re-arm alarm closes it, still without a reading.
        assertEquals("close", p.event("alarm").code)
        assertNull(p.view().presence[spot.id])
        assertEquals(0, reads)
    }

    @Test fun aFailedCountStillRetriesSoonAndCountsLater() {
        val p = Phone()
        assertEquals("wait", p.event("enter", null).code)
        now += Presence.STAY_MS + 60_000
        p.rows.failNextApply = true
        val o = p.event("alarm")
        assertEquals(now + Presence.RETRY_MS, (o.alarm as FitnessDetect.Alarm.Set).at)
        assertTrue(p.event("alarm").code.startsWith("count"))
        assertEquals(1, p.view().visits.size)
    }
}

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
 * P4-16 ChatGPT closeout (F01–F04): automatic detection and its cleanup decide on the box as read, wait for a location
 * reading (no box lock held), and only then write. Whatever landed in between (a restore, auto-off, a removed spot, a newer
 * stay, a newly switched-on test window) must win; a count and the end of its stay are one write.
 */
class P416CloseoutTest {
    private lateinit var tmp: File
    private val zone = ZoneId.of("America/New_York")
    private var now = java.time.ZonedDateTime.of(2027, 1, 5, 18, 0, 0, 0, zone).toInstant().toEpochMilli() // a Tuesday evening
    private fun today(): LocalDate = com.hobbies.tracker.data.DayRules.gameDay(now, zone)
    private val spot = Spot("spot_test0000001", "Gym", 51.5033, -0.1196)
    private val inside = Presence.Reading(inside = true, accuracyOk = true, mock = false)
    private val autoOk: (FitnessSettings, Long) -> Boolean = { s, t ->
        s.on && s.auto && s.spots.isNotEmpty() && (s.testUntil == null || t < s.testUntil)
    }

    @Before fun setUp() { tmp = Files.createTempDirectory("p416c").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    inner class Phone {
        val rows = MemRows()
        val engine = BoxEngine(rows, File(tmp, "p").apply { mkdirs() }, FakeWrapper(), "test", clock = { now }, freeBytes = { 10L shl 30 })
        val store = FitnessStore(engine, { now })
        fun on(testUntil: Long? = null) = runBlocking {
            val n = engine.beginSetup()
            assertTrue(engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
            assertTrue(store.setOn(true, today(), null).ok)
            assertTrue(store.editSettings(null, today()) { it.copy(spots = listOf(spot), auto = true, testUntil = testUntil) }.ok)
        }
        fun view() = runBlocking { store.fresh(today())!! }
        fun liveVisits() = view().visits.keys
        fun copy(): ByteArray = runBlocking {
            assertTrue(engine.writeCopies(null, true).ok)
            File(engine.copiesDir, engine.pointerForSnapshot()!!.name).readBytes()
        }
        fun restore(bytes: ByteArray) = runBlocking {
            assertTrue(engine.commit((engine.prepare(bytes, null) as BoxEngine.Prep.Ready).prepared).ok)
        }
        suspend fun event(kind: String, read: suspend (Spot) -> Presence.Reading?) =
            FitnessDetect.event(store, spot.id, kind, { now }, ::today, zone.id, autoOk, read)
        /** Enters now, then the clock moves past the stay time: the next alarm would count. */
        fun enteredLongEnough() = runBlocking {
            assertEquals("wait", event("enter") { null }.code)
            now += Presence.STAY_MS + 60_000
        }
    }

    // ---------------------------------------------------------------- F01: a suspended reading across other changes

    @Test fun aReadingSuspendedAcrossARestoreCountsNothing() = runBlocking {
        val p = Phone(); p.on()
        val before = p.copy() // a copy without the stay and without a visit
        p.enteredLongEnough()
        val o = p.event("alarm") { p.restore(before); inside }
        assertFalse(o.code, o.code.startsWith("count"))
        assertTrue("the restored box gets no visit", p.liveVisits().isEmpty())
        assertTrue("and no stay record", p.view().presence.isEmpty())
    }

    @Test fun aReadingSuspendedAcrossAutoOffCountsNothing() = runBlocking {
        val p = Phone(); p.on()
        p.enteredLongEnough()
        val o = p.event("alarm") { p.store.editSettings(null, today()) { it.copy(auto = false) }; inside }
        assertFalse(o.code, o.code.startsWith("count"))
        assertTrue(p.liveVisits().isEmpty())
    }

    @Test fun aReadingSuspendedAcrossASpotRemovalCountsNothing() = runBlocking {
        val p = Phone(); p.on()
        p.enteredLongEnough()
        val o = p.event("alarm") {
            p.store.editSettings(null, today()) { it.copy(spots = emptyList()) }; p.store.presence(spot.id, null, today()); inside
        }
        assertFalse(o.code, o.code.startsWith("count"))
        assertTrue(p.liveVisits().isEmpty())
        assertTrue("no stay record comes back for the removed spot", p.view().presence.isEmpty())
    }

    @Test fun aReadingSuspendedAcrossANewerStayNeverOverwritesIt() = runBlocking {
        val p = Phone(); p.on()
        p.enteredLongEnough()
        val newer = PresenceBody(spot.id, now, zone.id)
        val o = p.event("alarm") { p.store.presence(spot.id, newer, today()); inside }
        assertFalse(o.code, o.code.startsWith("count"))
        assertTrue(p.liveVisits().isEmpty())
        assertEquals("the newer stay stays exactly", newer, p.view().presence[spot.id])
    }

    @Test fun anExitReadingSuspendedAcrossARestoreWritesNoStay() = runBlocking {
        val p = Phone(); p.on()
        val before = p.copy()
        assertEquals("wait", p.event("enter") { null }.code)
        now += 60_000
        p.event("exit") { p.restore(before); null }
        assertTrue("the restored box keeps its own (no) stay record", p.view().presence.isEmpty())
    }

    // ---------------------------------------------------------------- F02: cleanup bound to what it decided on

    @Test fun anExpiryCleanupInterruptedByARestoreKeepsTheRestoredSettings() = runBlocking {
        val p = Phone(); p.on(testUntil = now + 10 * 86_400_000L) // a valid test window, copied
        val restoredSpot = Spot("spot_restored001", "Gym 2", 48.8584, 2.2945)
        p.store.editSettings(null, today()) { it.copy(spots = listOf(spot, restoredSpot)) }
        val bytes = p.copy()
        p.store.editSettings(null, today()) { it.copy(spots = listOf(spot), testUntil = now - 1) } // window ended here
        val seen = p.view()
        p.restore(bytes) // ... a restore lands before the cleanup writes
        val (_, ids) = FitnessDetect.cleanup(p.store, seen, wipe = true, today = today())
        val s = p.view().settings
        assertEquals("the restored spots stay", setOf(spot.id, restoredSpot.id), s.spots.map { it.id }.toSet())
        assertTrue("the restored test window stays on", s.auto && s.testUntil != null)
        assertTrue("no alert of the restored box is removed by a cleanup that wrote nothing", ids.isEmpty())
    }

    @Test fun anExpiryCleanupNeverEndsANewlyStartedTestWindow() = runBlocking {
        val p = Phone(); p.on(testUntil = now - 1) // the old window ended
        val seen = p.view()
        val fresh = now + 14 * 86_400_000L
        p.store.editSettings(null, today()) { it.copy(auto = true, testUntil = fresh) } // switched on again meanwhile
        FitnessDetect.cleanup(p.store, seen, wipe = true, today = today())
        val s = p.view().settings
        assertEquals(fresh, s.testUntil); assertTrue(s.auto); assertEquals(1, s.spots.size)
    }

    @Test fun anExpiryCleanupOnTheBoxItReadWipesOnce() = runBlocking {
        val p = Phone(); p.on(testUntil = now - 1)
        assertTrue(p.store.presence(spot.id, PresenceBody(spot.id, now - 60_000, zone.id), today()).ok) // a stay left open
        val (r, ids) = FitnessDetect.cleanup(p.store, p.view(), wipe = true, today = today())
        assertTrue(r.ok)
        val s = p.view().settings
        assertTrue(s.spots.isEmpty() && !s.auto && s.testUntil == null)
        assertTrue(p.view().presence.isEmpty())
        assertEquals(listOf(spot.id), ids)
    }

    // ---------------------------------------------------------------- F03: count + end of the stay in one write

    @Test fun aFailedCountWriteLosesNothingAndRetries() = runBlocking {
        val p = Phone(); p.on()
        p.enteredLongEnough()
        p.rows.failNextApply = true
        val failed = p.event("alarm") { inside }
        assertTrue("nothing counted", p.liveVisits().isEmpty())
        assertNotNull("the stay is not used up by a failed write", p.view().presence[spot.id])
        assertTrue("a retry is planned", failed.alarm is FitnessDetect.Alarm.Set)
        val ok = p.event("alarm") { inside }
        assertTrue(ok.code, ok.code.startsWith("count"))
        assertEquals(1, p.liveVisits().size)
        assertNull("the stay ended with the count", p.view().presence[spot.id])
    }

    @Test fun anUndoneAutomaticVisitNeverComesBack() = runBlocking {
        val p = Phone(); p.on()
        p.enteredLongEnough()
        assertTrue(p.event("alarm") { inside }.code.startsWith("count"))
        val day = p.liveVisits().single()
        assertTrue(p.store.unvisit(day, today(), null).ok)
        assertEquals("ignore", p.event("alarm") { inside }.code) // a late duplicate alarm
        assertTrue(p.liveVisits().isEmpty())
    }

    // ---------------------------------------------------------------- F04: no continuity after a confirmed exit

    @Test fun backInsideAfterTheExitGraceRestartsTheStay() {
        val t0 = 1_000_000_000L
        val stay = PresenceBody(spot.id, t0, "UTC", pendingExit = t0 + 26 * 60_000L)
        val at = stay.pendingExit!! + Presence.JITTER_MS + 60_000L // past the grace, and past the stay time from t0
        val next = Presence.onAlarm(stay, at, inside)
        assertTrue(at >= t0 + Presence.STAY_MS) // the old rule would count here, from t0
        assertFalse("never counted from the original entrance", next is Presence.Next.Count)
        assertTrue(next is Presence.Next.Wait)
        val w = next as Presence.Next.Wait
        assertEquals("the stay starts again now", at, w.body.enteredAt)
        assertNull(w.body.pendingExit)
        assertEquals(at + Presence.STAY_MS, w.at)
    }

    @Test fun backInsideWithinTheGraceKeepsTheStay() {
        val t0 = 1_000_000_000L
        val stay = PresenceBody(spot.id, t0, "UTC", pendingExit = t0 + 40 * 60_000L)
        val at = stay.pendingExit!! + 60_000L
        assertEquals(Presence.Next.Count(Presence.dayOf(stay)), Presence.onAlarm(stay, at, inside))
    }
}

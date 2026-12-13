package com.hobbies.tracker.fitness

import com.hobbies.tracker.habit.BoxHabitStore
import com.hobbies.tracker.habit.HabitIds
import com.hobbies.tracker.habit.HabitView
import com.hobbies.tracker.privatebox.BoxContents
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.FakeWrapper
import com.hobbies.tracker.privatebox.MemRows
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** P4-16 (D162): gym visits on the real P4-12b box: one visit a day, claims decided by one reconcile, paid once. */
class FitnessStoreTest {
    private lateinit var tmp: File
    private var now = 1_000_000L
    private val m0 = LocalDate.of(2027, 1, 4) // Monday
    private fun wk(n: Int, d: Long = 0) = m0.plusDays(n * 7L + d)

    @Before fun setUp() { tmp = Files.createTempDirectory("p416").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    inner class Phone(name: String) {
        val rows = MemRows()
        val engine = BoxEngine(rows, File(tmp, name).apply { mkdirs() }, FakeWrapper(), "test", clock = { now }, freeBytes = { 10L shl 30 })
        val store = FitnessStore(engine, { now })
        fun on() = runBlocking {
            val n = engine.beginSetup()
            assertTrue(engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
            assertTrue(store.setOn(true, m0, null).ok)
        }
        fun hv() = runBlocking { HabitView.of(engine.read()!!.content, engine.read()!!.gen) }
        fun fv(today: LocalDate) = FitnessView.of(hv(), today)
        fun xp(today: LocalDate) = hv().privateXp(today)
        fun claims() = rows.claims.keys.toSet()
    }

    @Test fun offOrBoxOffWritesNothing() = runBlocking {
        val p = Phone("a")
        assertEquals("BOX-OFF", p.store.visit(m0, "tap", "UTC", now, m0, null).code)
        val n = p.engine.beginSetup(); assertTrue(p.engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
        assertEquals("FIT-OFF", p.store.visit(m0, "tap", "UTC", now, m0, null).code)
        assertTrue(p.rows.records.isEmpty() && p.rows.claims.isEmpty())
    }

    @Test fun oneVisitPerDayWhateverTheRoute() = runBlocking {
        val p = Phone("a"); p.on()
        listOf(
            async { p.store.visit(m0, "auto", "UTC", now, m0, null) },
            async { p.store.visit(m0, "checked", "UTC", now, m0, null) },
            async { p.store.visit(m0, "tap", "UTC", now, m0, null) },
        ).awaitAll()
        val visits = p.rows.records.values.filter { it.kind == HabitIds.KIND_MARK }
        assertEquals(1, visits.size)
        assertEquals(1, p.claims().count { it.endsWith(":visit") })
        assertEquals(FitnessRules.VISIT_XP, p.xp(m0))
        assertTrue(FitnessIds.FIRST_ON in p.claims())
    }

    @Test fun racingMarksNeverMissTheThirdVisitBonus() = runBlocking {
        val p = Phone("a"); p.on()
        val today = wk(1, 4)
        listOf(wk(1, 2), wk(1, 3), wk(1, 4)).map { d -> async { p.store.visit(d, "tap", "UTC", now, today, null) } }.awaitAll()
        assertTrue(FitnessIds.bonus3(wk(1)) in p.claims())
        assertEquals(3 * FitnessRules.VISIT_XP + FitnessRules.BONUS3_XP, p.xp(today))
    }

    @Test fun anyTapOrderGivesTheSameTotalAndNothingPaysTwice() = runBlocking {
        val today = wk(2, 2)
        val days = listOf(wk(1, 0), wk(1, 1), wk(1, 2), wk(2, 0), wk(2, 1))
        // Each visit is tapped on its own day; only the ORDER differs between the two phones.
        fun play(order: List<LocalDate>): Pair<Long, Set<String>> {
            val p = Phone("o" + order.hashCode()); p.on()
            for (d in order) runBlocking { assertTrue(p.store.visit(d, "tap", "UTC", now, d, null).ok) }
            runBlocking { p.store.reconcile(today) }
            return p.xp(today) to p.claims()
        }
        val a = play(days.sortedDescending().let { listOf(it[2], it[3], it[4], it[0], it[1]) })
        val b = play(days.sorted())
        assertEquals(a, b)
        // Unmark the 3rd visit of week 1 inside the window, then mark it again: the bonus stops, then counts again once.
        val p = Phone("u"); p.on()
        days.filter { it.isBefore(wk(2)) }.forEach { d -> p.store.visit(d, "tap", "UTC", now, d, null) }
        val before = p.xp(wk(1, 3)); val claims = p.rows.claims.size
        assertTrue(p.store.unvisit(wk(1, 2), wk(1, 3), null).ok)
        assertEquals(before - FitnessRules.VISIT_XP - FitnessRules.BONUS3_XP, p.xp(wk(1, 3)))
        assertTrue(p.store.visit(wk(1, 2), "tap", "UTC", now, wk(1, 3), null).ok)
        assertEquals(before, p.xp(wk(1, 3)))
        assertEquals(claims, p.rows.claims.size)
    }

    @Test fun editWindowIsEnforcedOnTheBox() = runBlocking {
        val p = Phone("a"); p.on()
        assertEquals("FIT-E01", p.store.visit(wk(1, 0), "tap", "UTC", now, wk(1, 3), null).code)
        assertEquals("FIT-E01", p.store.visit(m0.minusDays(1), "tap", "UTC", now, m0, null).code)
        assertEquals("FIT-E01", p.store.visit(wk(0, 3), "tap", "UTC", now, wk(0, 2), null).code) // future
    }

    @Test fun restCapIsEnforcedAndOnlyInsideTheWindow() = runBlocking {
        val p = Phone("a"); p.on()
        for (w in 1..6) assertTrue(p.store.rest(wk(w), true, wk(w, 1), null).ok)
        assertEquals("FIT-E03", p.store.rest(wk(7), true, wk(7, 1), null).code)
        assertEquals("FIT-E02", p.store.rest(wk(5), true, wk(7, 3), null).code)
        assertEquals(6, FitnessRules.restUsed(p.fv(wk(7, 1)).result, 2027))
    }

    @Test fun switchOffOnAndDeleteNeverMakeANewFirstWeek() = runBlocking {
        val p = Phone("a"); p.on()
        assertTrue(p.store.setOn(false, wk(1), null).ok)
        assertTrue(p.store.setOn(true, wk(3), null).ok)
        assertEquals(m0, p.fv(wk(3)).firstOn)
        assertTrue(p.store.delete(null).ok)
        assertTrue(p.store.setOn(true, wk(5), null).ok)
        assertEquals(m0, p.fv(wk(5)).firstOn)
    }

    @Test fun deleteRemovesXpKeepsStagesAndClaims() = runBlocking {
        val p = Phone("a"); p.on()
        // Four met weeks, all final by week 5's Wednesday.
        for (w in 0..3) for (d in 0L..1L) p.store.visit(wk(w, d), "tap", "UTC", now, wk(w, d), null)
        assertTrue(p.store.reconcile(wk(5, 2)).ok)
        assertTrue(FitnessIds.muscle(1) in p.claims())
        assertEquals(1, p.fv(wk(5, 2)).stage)
        assertTrue(p.xp(wk(5, 2)) > 0)
        val n = p.rows.claims.size
        assertTrue(p.store.delete(null).ok)
        assertEquals(0L, p.xp(wk(5, 2)))
        assertEquals(1, p.fv(wk(5, 2)).stage)
        assertEquals(n, p.rows.claims.size)
        assertTrue(p.rows.records.values.filter { it.kind.startsWith("habit.") }.all { it.deleted && it.body == "{}" })
    }

    @Test fun spotsChangeNeverTouchesHistory() = runBlocking {
        val p = Phone("a"); p.on()
        p.store.editSettings(null, m0) { it.copy(spots = listOf(Spot("spot_1", "A", 51.5007, -0.1246))) }
        p.store.visit(m0, "auto", "UTC", now, m0, null)
        val visitBody = p.rows.records.values.first { it.kind == HabitIds.KIND_MARK }.body
        assertFalse(visitBody.contains("spot") || visitBody.contains("51.5"))
        p.store.editSettings(null, m0) { it.copy(spots = listOf(Spot("spot_2", "B", 48.8584, 2.2945))) }
        assertEquals(mapOf(m0 to "auto"), p.fv(m0).visits)
        // Prayer marks keep their exact old JSON (no "method" field appears).
        val prayer = BoxHabitStore(p.engine) { now }
        prayer.mark("prayer", m0, "asr", "UTC", 8, null)
        assertFalse(p.rows.records.values.first { it.body.contains("\"prayer\"") }.body.contains("method"))
    }

    @Test fun presenceRecordsHoldNoCoordinates() = runBlocking {
        val p = Phone("a"); p.on()
        p.store.presence("spot_1", PresenceBody("spot_1", now, "UTC"), m0)
        val r = p.rows.records.values.first { it.kind == FitnessIds.KIND_PRESENCE }
        assertFalse(Regex("\\d+\\.\\d{3,}").containsMatchIn(r.body))
        assertEquals(1, p.fv(m0).presence.size)
        p.store.presence("spot_1", null, m0)
        assertEquals(0, p.fv(m0).presence.size)
        assertEquals("{}", p.rows.records.values.first { it.kind == FitnessIds.KIND_PRESENCE }.body)
    }

    @Test fun restoreOfAnOlderCopyKeepsClaimsAndNeverPaysTwice() = runBlocking {
        val p = Phone("a"); p.on()
        p.store.visit(m0, "tap", "UTC", now, m0, null)
        val old = p.rows.content()
        p.store.visit(m0.plusDays(1), "tap", "UTC", now, m0.plusDays(1), null)
        val restored = BoxContents.restored(p.rows.content(), old)
        val v = HabitView.of(restored, 0)
        // The older copy has one live visit; the second visit's claim stays (union) but doesn't count.
        assertEquals(FitnessRules.VISIT_XP, v.privateXp(m0.plusDays(1)))
        assertTrue(restored.claims.any { it.eventId == FitnessIds.visit(m0.plusDays(1)) })
    }
}

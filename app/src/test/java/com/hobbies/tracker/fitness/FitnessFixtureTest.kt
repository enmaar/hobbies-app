package com.hobbies.tracker.fitness

import com.hobbies.tracker.habit.HabitView
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.FakeWrapper
import com.hobbies.tracker.privatebox.MemRows
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/**
 * P4-16 (D162 §3.7, G13 "realistic test fixture"): a synthetic 20-week gym history (automatic, checked and tapped visits,
 * a 3rd-visit week, missed weeks, a rest week, an unmarked visit, a DST week) played through the REAL store on a real box,
 * visit by visit on its own day, then read back: week states, streak, stage and XP must be exactly the fixture's.
 */
class FitnessFixtureTest {
    @Serializable data class V(val day: String, val method: String, val zone: String)
    @Serializable data class Sw(val day: String, val on: Boolean)
    @Serializable data class E(val states: List<String>, val streak: Int, val finalMet: Int, val stage: Int, val liveVisits: Int,
                               val trainClaims: Int, val bonus3: Int, val xp: Long)
    @Serializable data class Fx(val firstOn: String, val today: String, val switches: List<Sw>, val visits: List<V>,
                                val unmarked: List<String>, val rests: List<String>, val expect: E)

    private fun fixture(): Fx {
        val f = listOf(File("../test-fixtures/p416/fitness-20-weeks.json"), File("test-fixtures/p416/fitness-20-weeks.json")).first { it.exists() }
        return Json { ignoreUnknownKeys = true }.decodeFromString(Fx.serializer(), f.readText())
    }

    @Test fun theTwentyWeekHistoryReadsBackExactly() = runBlocking {
        val fx = fixture()
        val tmp = Files.createTempDirectory("p416fx").toFile()
        try {
            var now = 1_000_000L
            val engine = BoxEngine(MemRows(), tmp, FakeWrapper(), "test", clock = { now }, freeBytes = { 10L shl 30 })
            val n = engine.beginSetup(); assertTrue(engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
            val store = FitnessStore(engine, { now })
            assertTrue(store.setOn(true, LocalDate.parse(fx.firstOn), null).ok)
            // Each visit on its own day; the unmarked visit tapped and undone the same day; the rest week set in its week.
            val events = fx.visits.map { LocalDate.parse(it.day) to it } + fx.unmarked.map { LocalDate.parse(it) to null }
            val rests = fx.rests.map(LocalDate::parse)
            for ((d, v) in events.sortedBy { it.first }) {
                now += 1000
                rests.filter { FitnessRules.monday(d) == it || (it.isBefore(d) && it.plusDays(7).isAfter(d)) }.forEach { store.rest(it, true, d, null) }
                if (v != null) assertTrue(store.visit(d, v.method, v.zone, now, d, null).ok)
                else { assertTrue(store.visit(d, "tap", "UTC", now, d, null).ok); assertTrue(store.unvisit(d, d, null).ok) }
            }
            // The rest week has no visits at all: set it on its own Monday.
            rests.forEach { store.rest(it, true, it, null) }
            val today = LocalDate.parse(fx.today)
            assertTrue(store.reconcile(today).ok)
            val v = HabitView.of(engine.read()!!.content, 0)
            val fv = FitnessView.of(v, today)
            val e = fx.expect
            assertEquals(e.states, fv.result.weeks.map { it.state.name })
            assertEquals(e.streak, fv.result.streak)
            assertEquals(e.finalMet, fv.result.finalMet)
            assertEquals(e.stage, fv.stage)
            assertEquals(e.liveVisits, fv.visits.size)
            assertEquals(e.trainClaims, v.claims.keys.count { it.endsWith(":train") && it in fv.result.holding })
            assertEquals(e.bonus3, v.claims.keys.count { it.endsWith(":bonus3") && it in fv.result.holding })
            // The unmarked 3rd visit's week bonus was paid once when it held and stays as provenance, but no longer counts.
            assertEquals(e.bonus3 + 1, v.claims.keys.count { it.endsWith(":bonus3") })
            assertEquals(e.xp, fv.xp)
            assertEquals(e.xp, v.privateXp(today))
            // Stage claims were written once each, never more than earned.
            assertEquals((1..e.stage).map { FitnessIds.muscle(it) }.toSet(), v.claims.keys.filter { it.contains(":muscle:") }.toSet())
        } finally { tmp.deleteRecursively() }
    }
}

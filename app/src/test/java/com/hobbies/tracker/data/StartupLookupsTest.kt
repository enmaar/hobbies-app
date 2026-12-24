package com.hobbies.tracker.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** D968: start-up's cover look-ups share one time budget, so a slow network never keeps start-up busy for long. */
class StartupLookupsTest {
    @Test fun stopsWhenTheBudgetIsUsedUp() = runBlocking {
        var clock = 0L
        val budget = StartupLookups.budget(ms = 12_000) { clock }
        val tried = mutableListOf<Int>()
        // Every look-up takes 5 s (a slow network): the third starts at 10 s, the fourth would start at 15 s.
        val r = StartupLookups.run((1..10).toList(), budget) { id, _ -> tried += id; clock += 5_000; true }
        assertEquals(listOf(1, 2, 3), tried)
        assertEquals(StartupLookups.Result(found = 3, cutShort = true, left = 7), r)
    }

    @Test fun eachLookUpGetsOnlyTheTimeLeft() = runBlocking {
        var clock = 0L
        val given = mutableListOf<Long>()
        StartupLookups.run(listOf(1, 2, 3), StartupLookups.budget(ms = 12_000) { clock }) { _, left -> given += left; clock += 5_000; false }
        assertEquals(listOf(12_000L, 7_000L, 2_000L), given)
    }

    @Test fun aFastNetworkDoesEverything() = runBlocking {
        var clock = 0L
        val r = StartupLookups.run((1..30).toList(), StartupLookups.budget(now = { clock })) { id, _ -> clock += 100; id % 2 == 0 }
        assertEquals(StartupLookups.Result(found = 15, cutShort = false), r)
    }

    @Test fun aFailedLookupCountsAsNotFoundAndGoesOn() = runBlocking {
        val r = StartupLookups.run(listOf(1, 2, 3), StartupLookups.NO_LIMIT) { id, _ -> if (id == 2) error("offline") else true }
        assertEquals(2, r.found); assertFalse(r.cutShort)
    }

    @Test fun aRestoreStopsWithoutCountingAsCutShort() = runBlocking {
        var n = 0
        val r = StartupLookups.run((1..5).toList(), StartupLookups.NO_LIMIT, stop = { n >= 2 }) { _, _ -> n++; true }
        assertEquals(StartupLookups.Result(found = 2, cutShort = false), r)
    }

    @Test fun startUpPassesOneBudgetToBothLookUpsAndCapsEachOne() {
        val src = File(listOf("src/main/java", "app/src/main/java").first { File(it).exists() }, "com/hobbies/tracker")
        val app = File(src, "HobbiesApp.kt").readText()
        assertTrue(app.contains("val lookups = com.hobbies.tracker.data.StartupLookups.budget()"))
        assertTrue(app.contains("repo.seedOnce(lookups)"))
        assertTrue(app.contains("repo.enrichPrefillOnce(lookups)"))
        // Covers still finish before start-up says it is done.
        assertTrue(app.indexOf("repo.enrichPrefillOnce(lookups)") < app.indexOf("startupDone.complete(Unit)"))
        val repo = File(src, "data/Repository.kt").readText()
        // A cut-short fill is not marked done, so the titles left without a cover are tried again at the next start.
        assertTrue(repo.contains("if (r.found > 0 && !r.cutShort) prefs.setEnriched()"))
        // Both pass the time left to enrich, whose network part is abandoned (never written) once that time is up.
        assertEquals(2, Regex("""\{ id, left -> enrich\(id, left\) \}""").findAll(repo).count())
        assertTrue(repo.contains("withTimeoutOrNull(withinMs) { scope.async(kotlinx.coroutines.Dispatchers.IO) { lookUp(i) }.await() }"))
        assertTrue(repo.contains("return full != null && applyLookup(i, gen, full)"))
    }
}

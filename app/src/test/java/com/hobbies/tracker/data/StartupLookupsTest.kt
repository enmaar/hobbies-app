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
        val timeLeft = StartupLookups.budget(ms = 12_000) { clock }
        val tried = mutableListOf<Int>()
        // Every look-up takes 5 s (a slow network): the third starts at 10 s, the fourth would start at 15 s.
        val r = StartupLookups.run((1..10).toList(), timeLeft) { tried += it; clock += 5_000; true }
        assertEquals(listOf(1, 2, 3), tried)
        assertEquals(StartupLookups.Result(found = 3, cutShort = true, left = 7), r)
    }

    @Test fun aFastNetworkDoesEverything() = runBlocking {
        var clock = 0L
        val r = StartupLookups.run((1..30).toList(), StartupLookups.budget(now = { clock })) { clock += 100; it % 2 == 0 }
        assertEquals(StartupLookups.Result(found = 15, cutShort = false), r)
    }

    @Test fun aFailedLookupCountsAsNotFoundAndGoesOn() = runBlocking {
        val r = StartupLookups.run(listOf(1, 2, 3), StartupLookups.NO_LIMIT) { if (it == 2) error("offline") else true }
        assertEquals(2, r.found); assertFalse(r.cutShort)
    }

    @Test fun aRestoreStopsWithoutCountingAsCutShort() = runBlocking {
        var n = 0
        val r = StartupLookups.run((1..5).toList(), StartupLookups.NO_LIMIT, stop = { n >= 2 }) { n++; true }
        assertEquals(StartupLookups.Result(found = 2, cutShort = false), r)
    }

    @Test fun startUpPassesOneBudgetToBothLookUps() {
        val app = File(listOf("src/main/java", "app/src/main/java").first { File(it).exists() }, "com/hobbies/tracker/HobbiesApp.kt").readText()
        assertTrue(app.contains("val lookups = com.hobbies.tracker.data.StartupLookups.budget()"))
        assertTrue(app.contains("repo.seedOnce(lookups)"))
        assertTrue(app.contains("repo.enrichPrefillOnce(lookups)"))
        // The budget starts before the seed's look-ups, and covers still finish before start-up says it is done.
        assertTrue(app.indexOf("repo.enrichPrefillOnce(lookups)") < app.indexOf("startupDone.complete(Unit)"))
        val repo = File(listOf("src/main/java", "app/src/main/java").first { File(it).exists() }, "com/hobbies/tracker/data/Repository.kt").readText()
        // A cut-short fill is not marked done, so the titles left without a cover are tried again at the next start.
        assertTrue(repo.contains("if (r.found > 0 && !r.cutShort) prefs.setEnriched()"))
    }
}

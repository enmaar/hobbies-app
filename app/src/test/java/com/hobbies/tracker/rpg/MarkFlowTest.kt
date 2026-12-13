package com.hobbies.tracker.rpg

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4-14b ChatGPT closeout F01 and F04: the order of one mark ([MarkFlow], used by [RpgStore.mark]).
 *
 * [Phone] models what the mark touches on a phone: the saved hero, the restore guard and its generation, the progress
 * lock that every +1 takes ([com.hobbies.tracker.data.ProgressOps.lock]) and [RpgStore.process] with its two restore
 * checks (at the start and inside the locked save).
 */
class MarkFlowTest {
    private val mark = ModeMark(1L, true)
    private fun RpgState.withMark() = copy(stable = stable.copy(modes = stable.modes + mark))
    private fun RpgState.marks() = stable.modes.size + stable.favs.size + stable.looks.size

    inner class Phone(var hero: RpgState) {
        var restoring = false
        var gen = 7L
        val progress = Mutex()
        val log = mutableListOf<String>()
        var copies = 0
        /** Runs at the named step of the mark, once (a restore finishing there, or a +1 arriving). */
        val at = HashMap<String, suspend () -> Unit>()
        suspend fun step(name: String) { at.remove(name)?.invoke() }

        /** A restore that completes: a new generation and the backup's hero. */
        fun restoreTo(backup: RpgState) { restoring = true; hero = backup; gen++; restoring = false; log += "restore" }

        /** RpgStore.process: stops when a restore runs or [expectGen] is not this generation; the save is locked. */
        suspend fun process(expectGen: Long?, then: (RpgState) -> RpgState): Boolean {
            step("round-start")
            if (restoring) return false
            val g = gen
            if (expectGen != null && g != expectGen) return false
            log += "snapshot"
            step("between-snapshot-and-commit")
            if (restoring || gen != g) return false // the locked save's check
            hero = then(hero); log += "commit"
            return true
        }

        suspend fun run(): RpgStore.MarkResult = MarkFlow.run(
            allowed = { !restoring },
            generation = { if (restoring) null else gen },
            hasMarks = { hero.marks() > 0 },
            safetyCopy = { copies++; log += "copy"; step("after-copy") },
            progressPaused = { block -> progress.withLock { block() } },
            round = { g, then -> step("before-round"); process(g, then) },
            apply = { it.withMark() },
        )
    }

    private val original = RpgState(heroClass = "MONK", name = "Original", seed = 1L)
    private val backup = RpgState(heroClass = "MAGE", name = "Backup", seed = 2L)

    @Test fun f01_aRestoreCompletingAfterTheSafetyCopy_neverGetsTheMark() = runBlocking {
        val p = Phone(original)
        p.at["after-copy"] = { p.restoreTo(backup) }
        val r = p.run()
        assertNotEquals(RpgStore.MarkResult.DONE, r)
        assertEquals("the restored hero is exactly the backup", backup, p.hero)
        assertEquals(1, p.copies)
    }

    @Test fun f01_aRestoreCompletingBeforeTheRound_whenTheHeroAlreadyHasMarks_neverGetsTheMark() = runBlocking {
        val p = Phone(original.withMark()) // no safety copy is made for a hero that has marks
        p.at["before-round"] = { p.restoreTo(backup) }
        val r = p.run()
        assertNotEquals(RpgStore.MarkResult.DONE, r)
        assertEquals(backup, p.hero)
        assertEquals(0, p.copies)
    }

    @Test fun f01_aRestoreBetweenTheRoundsSnapshotAndItsSave_isCaughtAtTheLockedSave() = runBlocking {
        val p = Phone(original)
        p.at["between-snapshot-and-commit"] = { p.restoreTo(backup) }
        assertNotEquals(RpgStore.MarkResult.DONE, p.run())
        assertEquals(backup, p.hero)
    }

    @Test fun f01_withoutARestore_theMarkIsSaved() = runBlocking {
        val p = Phone(original)
        assertEquals(RpgStore.MarkResult.DONE, p.run())
        assertEquals(1, p.hero.marks())
        assertEquals(listOf("copy", "snapshot", "commit"), p.log)
    }

    @Test fun f04_aPlusOneArrivingMidRound_waitsUntilTheMarkIsSaved() = runBlocking {
        val p = Phone(original)
        val arrived = CompletableDeferred<Unit>()
        p.at["between-snapshot-and-commit"] = {
            // A +1 is tapped now: it takes the progress lock (ProgressOps) like every progress change.
            launch { arrived.complete(Unit); p.progress.withLock { p.log += "plus" } }
            arrived.await(); repeat(5) { yield() }
        }
        val r = async { p.run() }
        assertEquals(RpgStore.MarkResult.DONE, r.await())
        repeat(5) { yield() }
        // The +1's minutes are not in the round's snapshot, so they must land after the mark (new rate), never inside the
        // round (where they would be booked at the new rate although the round read the history without them).
        assertEquals(listOf("copy", "snapshot", "commit", "plus"), p.log)
        assertTrue(p.hero.marks() == 1)
    }

    // ------------------------------------------------------------------ re-review F01-R: online-profile recovery

    /**
     * The real [MarkGuard] (as [RpgStore] uses it) with the restore epoch, and a recovery from the online profile as
     * SyncEngine.recoverOnline does it: under the progress lock (local.exclusive), the hero replaced through
     * [RpgStore.replaceFromCloud], which tells the guard first. The round checks the token at its start and in its save.
     */
    inner class Recovering(var hero: RpgState) {
        val epoch = com.hobbies.tracker.data.RestoreEpoch()
        val guard = MarkGuard(epoch)
        val progress = Mutex()
        val at = HashMap<String, suspend () -> Unit>()
        suspend fun step(name: String) { at.remove(name)?.invoke() }

        /** RpgStore.replaceFromCloud: the guard is told, then the hero is replaced. */
        suspend fun replaceFromCloud(online: RpgState) { guard.replacing { hero = online } }
        suspend fun recover(online: RpgState) = progress.withLock { replaceFromCloud(online) }

        suspend fun process(expectGen: MarkGuard.Token, then: (RpgState) -> RpgState): Boolean {
            if (epoch.active || !guard.still(expectGen)) return false
            step("between-snapshot-and-commit")
            if (epoch.active || !guard.still(expectGen)) return false
            hero = then(hero); return true
        }

        suspend fun run(): RpgStore.MarkResult = MarkFlow.run(
            allowed = { !epoch.active },
            generation = { guard.current() },
            hasMarks = { hero.marks() > 0 },
            safetyCopy = { step("after-copy") },
            progressPaused = { block -> progress.withLock { block() } },
            round = { g, then -> process(g, then) },
            apply = { it.withMark() },
        )
    }

    @Test fun f01R_aRecoveryFromTheOnlineProfileDuringAMark_neverGetsTheMark() = runBlocking {
        val p = Recovering(original)
        p.at["after-copy"] = { p.recover(backup) } // the recovery runs while the mark waits for the progress lock
        assertNotEquals(RpgStore.MarkResult.DONE, p.run())
        assertEquals("the recovered hero is exactly the online one", backup, p.hero)
    }

    @Test fun f01R_aHeroWithMarks_replacedByAnotherPhonesHeroMidRound_neverGetsTheMark() = runBlocking {
        val p = Recovering(original.withMark())
        // heroLost / a read-only sync replace the hero without the progress lock: caught in the round's save.
        p.at["between-snapshot-and-commit"] = { p.replaceFromCloud(backup) }
        assertNotEquals(RpgStore.MarkResult.DONE, p.run())
        assertEquals(backup, p.hero)
    }

    @Test fun f01R_withoutARecovery_theMarkIsSaved() = runBlocking {
        val p = Recovering(original)
        assertEquals(RpgStore.MarkResult.DONE, p.run())
        assertEquals(1, p.hero.marks())
    }

    // ------------------------------------------------------------------ final check F01-R: token vs hero swap timing

    /**
     * A mark that starts in the middle of a replacement (after the guard was told, before the new hero is published)
     * still shows the old hero: it must never take a token that is valid for the new hero. [Recovering.recoverVia] swaps
     * the hero through the real [MarkGuard.replacing], as [RpgStore.replaceFromCloud] does.
     */
    @Test fun f01R_aMarkStartingMidReplacement_neverLandsOnTheNewHero() = runBlocking {
        val p = Recovering(original)
        var result: RpgStore.MarkResult? = null
        val tokenTaken = CompletableDeferred<Unit>()
        p.at["after-copy"] = { tokenTaken.complete(Unit) }
        p.progress.withLock { // the recovery holds the progress lock (local.exclusive), as SyncEngine.recoverOnline does
            p.guard.replacing {
                // Between the guard being told and the new hero being published, the user taps the Cozy switch.
                launch { result = p.run(); tokenTaken.complete(Unit) }
                tokenTaken.await()
                p.hero = backup // published
            }
        }
        while (result == null) yield()
        assertNotEquals(RpgStore.MarkResult.DONE, result)
        assertEquals("the recovered hero is exactly the online one", backup, p.hero)
    }

    @Test fun f01R_aMarkStartingAfterTheReplacement_isSavedOnTheNewHero() = runBlocking {
        val p = Recovering(original)
        p.progress.withLock { p.guard.replacing { p.hero = backup } }
        assertEquals(RpgStore.MarkResult.DONE, p.run())
        assertEquals(1, p.hero.marks())
        assertEquals("MAGE", p.hero.heroClass)
    }
}

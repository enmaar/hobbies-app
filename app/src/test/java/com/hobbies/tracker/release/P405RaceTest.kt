package com.hobbies.tracker.release

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ReleaseAnswer
import com.hobbies.tracker.data.ReleaseChecker
import com.hobbies.tracker.data.ReleaseFile
import com.hobbies.tracker.data.ReleaseInfo
import com.hobbies.tracker.data.ReleaseLink
import com.hobbies.tracker.data.ReleaseStoreCore
import com.hobbies.tracker.data.Releases
import com.hobbies.tracker.data.RestoreEpoch
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * P4-05 closeout, correction 1 (and the store / timing parts of 5 and 6): a restore that overtakes a release check.
 * Each scenario suspends a checker after it has read save A (or while its provider answer is on the way), restores
 * save B, lets B's links, switch and queue change, then resumes A, and proves B's memory, queue and digest survive.
 * Deterministic: one event loop, explicit gates, no sleeps (the store-publication case uses two threads and latches).
 */
class P405RaceTest {
    private val zone: ZoneId = ZoneId.of("Europe/Brussels")
    private fun at(d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(2026, 12, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private val t0 = at(8, 12)
    private val digestAt = at(8, 18, 30)

    // Save A: Frieren under number 1. Save B: Dandadan under number 1 (another title) and Kaiju under number 2.
    private val a1 = Item(1, "Frieren", MediaType.ANIME, Moment.BEDTIME, Status.ON_HOLD, shelf = Shelf.CAUGHT_UP, episode = 10, source = "anilist", externalId = "154587", addedAt = 1_000L)
    private val b1 = Item(1, "Dandadan", MediaType.ANIME, Moment.BEDTIME, Status.ACTIVE, episode = 4, source = "anilist", externalId = "171018", addedAt = 77_000L)
    private val b2 = Item(2, "Kaiju No. 8", MediaType.ANIME, Moment.BEDTIME, Status.UP_NEXT, episode = 0, source = "anilist", externalId = "178754", addedAt = 78_000L)
    private val saveA = listOf(a1)
    private val saveB = listOf(b1, b2)
    private val linkA = ReleaseLink("anilist", "154587", auto = true)
    private val linkB = ReleaseLink("anilist", "171018")

    private fun ani(out: Int) = ReleaseInfo(out = out, latest = "Episode $out")

    /** The phone: the library, the restore generation, the file on disk, and where a checker should stop. */
    private inner class Phone(var items: List<Item>, var disk: ReleaseFile, val guard: RestoreEpoch = RestoreEpoch()) {
        var clock = t0
        val epoch: () -> Long? = { guard.current() }
        val store = ReleaseStoreCore({ disk }, { disk = it; true }, epoch)
        val answers = HashMap<String, ArrayDeque<Int>>()

        /** Set to stop the next library read that returns save [stopOn] (after the read) until [gate] opens. */
        var stopOn: List<Item>? = null
        /** Set to stop the next provider question for [askStopId] until [gate] opens. */
        var askStopId: String? = null
        val reached = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()

        val checker = ReleaseChecker(
            store = store,
            epoch = epoch,
            items = {
                val snap = items
                if (stopOn != null && snap === stopOn) { stopOn = null; reached.complete(Unit); gate.await() }
                snap
            },
            hasRawg = { false },
            ask = { _, l ->
                if (l.id == askStopId) { askStopId = null; reached.complete(Unit); gate.await() }
                ReleaseAnswer.Ok(ani(answers[l.id]!!.removeFirst()))
            },
            zone = { zone },
        )

        fun answer(id: String, vararg n: Int) { answers.getOrPut(id) { ArrayDeque() }.addAll(n.toList()) }

        /** What Backups.restore does: guard on (generation up), the library is replaced, guard off, then reconcile. */
        suspend fun restore(to: List<Item>) {
            guard.active = true
            items = to
            guard.active = false
            checker.reconcile()
        }

        /** You use save B right after the restore: link its title 1, switch title 2 off, and a release of B is queued. */
        suspend fun useSaveB() {
            store.update { Releases.pick(it, b1, linkB) }
            store.update { Releases.setFollow(it, b2, false) }
            answer("171018", 5, 6)
            checker.checkOne(b1, linkB) { clock }
            checker.checkOne(b1, linkB) { clock }
        }

        /** B's memory, switch, queue and digest are all there. */
        suspend fun assertSaveBSurvived() {
            val f = store.get()
            assertEquals("B's link", linkB, f.watch(b1).link)
            assertEquals("B's switch", false, f.watch(b2).follow)
            assertEquals("B's queue", listOf("anilist:171018:ep:6"), f.pending.map { it.id })
            assertEquals("disk = memory", disk, f)
            val d = checker.digest(digestAt, quiet = false, driving = false)
            assertTrue("B's digest: $d", d is ReleaseChecker.Digest.Post)
            assertEquals(listOf("Dandadan: Episode 6 is out"), (d as ReleaseChecker.Digest.Post).plan.lines)
        }
    }

    /** Save A with Frieren's baseline (10 out) and New releases on. */
    private fun phoneOnA(): Phone {
        val p = Phone(saveA, ReleaseFile(enabled = true, version = Releases.FILE_VERSION))
        runBlocking { p.answer("154587", 10); p.checker.check({ p.clock }) }
        return p
    }

    @Test fun checkStoppedAfterReadingSaveAThenRestoreB() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 11)
        p.stopOn = saveA
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        p.restore(saveB)
        p.useSaveB()
        p.gate.complete(Unit); job.join()
        p.assertSaveBSurvived()
    }

    @Test fun answerForSaveAArrivingAfterRestoreBIsDropped() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 11)
        p.askStopId = "154587"
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        p.restore(saveB)
        p.useSaveB()
        p.gate.complete(Unit); job.join()
        p.assertSaveBSurvived()
        assertFalse(p.store.get().pending.any { it.id.startsWith("anilist:154587") })
    }

    /** The same save restored (same title, same fingerprint): an answer asked for before the restore is still dropped. */
    @Test fun answerAcrossARestoreOfTheSameSaveIsDropped() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 11)
        p.askStopId = "154587"
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        val older = listOf(a1.copy(episode = 3))
        p.restore(older)
        p.gate.complete(Unit); job.join()
        assertTrue(p.store.get().pending.isEmpty())
        assertEquals(10, p.store.get().watch(a1).high)
    }

    @Test fun startupOrRecoveryReconcileStoppedAfterReadingSaveA() = runBlocking {
        val p = phoneOnA()
        p.stopOn = saveA
        val job = launch { p.checker.reconcile() }
        p.reached.await()
        p.restore(saveB)
        p.useSaveB()
        p.gate.complete(Unit); job.join()
        p.assertSaveBSurvived()
    }

    @Test fun manualLinkCheckForSaveAArrivingAfterRestoreBIsDropped() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 12)
        p.askStopId = "154587"
        val job = launch { p.checker.checkOne(a1, linkA) { p.clock } }
        p.reached.await()
        p.restore(saveB)
        p.useSaveB()
        p.gate.complete(Unit); job.join()
        p.assertSaveBSurvived()
    }

    @Test fun digestStoppedAfterReadingSaveAThenRestoreB() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 11)
        p.checker.check({ p.clock })
        assertEquals(1, p.store.get().pending.size)
        p.stopOn = saveA
        val job = launch { p.checker.digest(digestAt, quiet = false, driving = true) }
        p.reached.await()
        p.restore(saveB)
        p.useSaveB()
        p.gate.complete(Unit); job.join()
        // The stale run neither posted, nor wrote a driving retry into B's state.
        assertEquals(0L, p.store.get().retryAt)
        p.assertSaveBSurvived()
    }

    // ------------------------------------------------------------------ correction 5 at the checker level

    @Test fun titleLeavingAndReturningBetweenChecksStaysSilentThenAlerts() = runBlocking {
        val p = phoneOnA()
        // You finish Frieren, then put it back on Caught up, both between two checks (the library observer runs each time).
        p.items = listOf(a1.copy(status = Status.FINISHED)); p.checker.reconcile()
        p.items = saveA; p.checker.reconcile()
        p.answer("154587", 12, 13)
        p.checker.check({ p.clock })
        assertTrue("released while away: silent", p.store.get().pending.isEmpty())
        p.checker.check({ p.clock })
        assertEquals(listOf("anilist:154587:ep:13"), p.store.get().pending.map { it.id })
    }

    @Test fun answerCrossingPerTitleOffOnIsDropped() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 10)
        p.askStopId = "154587"
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        p.store.update { Releases.setFollow(it, a1, false) }
        p.store.update { Releases.setFollow(it, a1, true) }
        p.gate.complete(Unit); job.join()
        // Episodes 11 and 12 came out while it was off: silent. 13 is new: announced.
        p.answer("154587", 12, 13)
        p.checker.check({ p.clock })
        assertTrue(p.store.get().pending.isEmpty())
        p.checker.check({ p.clock })
        assertEquals(listOf("anilist:154587:ep:13"), p.store.get().pending.map { it.id })
    }

    @Test fun answerCrossingGlobalOffOnIsDropped() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 10)
        p.askStopId = "154587"
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        p.store.update { Releases.setEnabled(it, false) }
        p.store.update { Releases.setEnabled(it, true) }
        p.gate.complete(Unit); job.join()
        p.answer("154587", 12, 13)
        p.checker.check({ p.clock })
        assertTrue(p.store.get().pending.isEmpty())
        p.checker.check({ p.clock })
        assertEquals(listOf("anilist:154587:ep:13"), p.store.get().pending.map { it.id })
    }

    @Test fun answerForATitleThatLeftDuringTheWaitIsRefused() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 12)
        p.askStopId = "154587"
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        p.items = listOf(a1.copy(status = Status.FINISHED))
        p.gate.complete(Unit); job.join()
        assertTrue(p.store.get().pending.isEmpty())
        assertEquals(10, p.store.get().watch(a1).high)
    }

    // ------------------------------------------------------------------ correction 6: first publication vs a claim

    /**
     * A screen opens the store for the first time (a cold read from disk) while the digest claims its ids on another
     * thread. The cold read must never publish the older file over the claim (that would bring released ids back and
     * let the next write undo the claim).
     */
    @Test fun coldUiReadOverlappingAClaimNeverPublishesTheOlderFile() {
        val start = ReleaseFile(enabled = true, version = Releases.FILE_VERSION, pending = listOf(com.hobbies.tracker.data.PendingRelease("anilist:1:ep:2", 1, "x", t0)))
        var disk = start
        val uiRead = CountDownLatch(1)
        val uiGo = CountDownLatch(1)
        val store = ReleaseStoreCore({
            val snap = disk
            if (Thread.currentThread().name == "ui") { uiRead.countDown(); uiGo.await(5, TimeUnit.SECONDS) }
            snap
        }, { disk = it; true }, { 1L })
        val ui = Thread({ store.state() }, "ui")
        ui.start()
        assertTrue(uiRead.await(5, TimeUnit.SECONDS))
        var claimed: String? = null
        val worker = Thread({
            claimed = runBlocking { store.claim { f -> f.copy(pending = emptyList(), notified = listOf("anilist:1:ep:2")) to "posted" } }
        }, "worker")
        worker.start()
        // Let the claim run (or wait for the screen's read, if publication is serialized), then let the screen finish.
        val until = System.currentTimeMillis() + 2000
        while (worker.state != Thread.State.BLOCKED && worker.state != Thread.State.WAITING && worker.isAlive && System.currentTimeMillis() < until) Thread.sleep(5)
        uiGo.countDown()
        ui.join(5000); worker.join(5000)
        assertEquals("posted", claimed)
        assertEquals(listOf("anilist:1:ep:2"), disk.notified)
        assertNotNull(store.state().value)
        assertEquals("what the screen sees = what is on disk", disk, store.state().value)
        // And the next write starts from the claim, not from the older file.
        runBlocking { store.update { it.copy(digestMinute = 5) } }
        assertEquals(listOf("anilist:1:ep:2"), disk.notified)
        assertTrue(disk.pending.isEmpty())
    }

    // ------------------------------------------------------------------ internal review round 1

    /**
     * Review B-F1: a reader that lands exactly while the guard turns on (between its two writes) must never get the
     * new generation with the guard still off: then work that read save A would pass the check against save B.
     */
    @Test fun readingTheGenerationWhileTheGuardTurnsOnNeverPassesAfterTheRestore() = runBlocking {
        var inWindow: Long? = -1
        var p: Phone? = null
        val guard = RestoreEpoch(between = { inWindow = p!!.epoch() })
        p = Phone(saveA, ReleaseFile(enabled = true, version = Releases.FILE_VERSION), guard)
        p.answer("154587", 10); p.checker.check({ p.clock })
        p.restore(saveB)
        p.useSaveB()
        // Work that captured the window value now tries to apply save A's reconcile: it must change nothing.
        val stale = inWindow
        if (stale != null) p.store.update(stale) { Releases.reconcile(it, saveA) }
        p.assertSaveBSurvived()
    }

    /** Review A-F2: a title that leaves and comes back between checks also loses its old queue (like switching it back on). */
    @Test fun titleLeavingAndReturningDropsItsOldQueue() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 11); p.checker.check({ p.clock })
        assertEquals(1, p.store.get().pending.size)
        p.items = listOf(a1.copy(status = Status.FINISHED)); p.checker.reconcile()
        p.items = saveA; p.checker.reconcile()
        assertTrue(p.store.get().pending.isEmpty())
        assertTrue(p.checker.digest(digestAt, quiet = false, driving = false) is ReleaseChecker.Digest.None)
        p.answer("154587", 12, 13)
        p.checker.check({ p.clock })
        assertTrue(p.store.get().pending.isEmpty())
        p.checker.check({ p.clock })
        assertEquals(listOf("anilist:154587:ep:13"), p.store.get().pending.map { it.id })
    }
}

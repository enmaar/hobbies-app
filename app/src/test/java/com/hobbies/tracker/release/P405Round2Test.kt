package com.hobbies.tracker.release

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.PendingRelease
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
import com.hobbies.tracker.data.TitleWatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * P4-05 closeout round 2 (external verification 8.8, corrections 1–3): failing-first regressions.
 * 1. A title action (snooze, end snooze, switch, link, unlink, the notification's Snooze) made for save A's title never
 *    lands on save B's title that reuses its number.
 * 2. B25 files: an already-announced TVmaze episode whose last answer rolled back, and a first cancelled AniList answer.
 * 3. Leaving and coming back without the library observer, and a first-ever request crossing New releases off → on.
 * Deterministic: one event loop, explicit gates, no sleeps.
 */
class P405Round2Test {
    private val zone: ZoneId = ZoneId.of("Europe/Brussels")
    private fun at(d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(2026, 12, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private val t0 = at(8, 12)
    private val digestAt = at(8, 18, 30)
    private val week = 7 * 24 * 3600_000L

    // Save A: Frieren under number 1. Save B: Dandadan under number 1 (another title) and Kaiju under number 2.
    private val a1 = Item(1, "Frieren", MediaType.ANIME, Moment.BEDTIME, Status.ON_HOLD, shelf = Shelf.CAUGHT_UP, episode = 10, source = "anilist", externalId = "154587", addedAt = 1_000L)
    private val b1 = Item(1, "Dandadan", MediaType.ANIME, Moment.BEDTIME, Status.ACTIVE, episode = 4, source = "anilist", externalId = "171018", addedAt = 77_000L)
    private val b2 = Item(2, "Kaiju No. 8", MediaType.ANIME, Moment.BEDTIME, Status.UP_NEXT, episode = 0, source = "anilist", externalId = "178754", addedAt = 78_000L)
    private val saveA = listOf(a1)
    private val saveB = listOf(b1, b2)
    private val linkA = ReleaseLink("anilist", "154587", auto = true)
    private val linkA2 = ReleaseLink("anilist", "999999")
    private val linkB = ReleaseLink("anilist", "171018")

    private fun ani(out: Int?, cancelled: Boolean = false) = ReleaseInfo(out = out, latest = out?.let { "Episode $it" }, cancelled = cancelled, ended = cancelled)

    private inner class Phone(var items: List<Item>, var disk: ReleaseFile, val guard: RestoreEpoch = RestoreEpoch()) {
        var clock = t0
        val epoch: () -> Long? = { guard.current() }
        val store = ReleaseStoreCore({ disk }, { disk = it; true }, epoch)
        val answers = HashMap<String, ArrayDeque<Int>>()
        var stopOn: List<Item>? = null
        var askStopId: String? = null
        val reached = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()

        val checker = ReleaseChecker(
            store = store, epoch = epoch,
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

        suspend fun restore(to: List<Item>) { guard.active = true; items = to; guard.active = false; checker.reconcile() }

        /** You change a title in the library: the write hook runs first, then the row changes (no observer run). */
        suspend fun write(new: Item) {
            val old = items.firstOrNull { it.id == new.id }
            checker.titleWrite(old, new)
            items = items.map { if (it.id == new.id) new else it }
        }

        /** You use save B: link title 1, switch title 2 off and snooze it, and a release of B is queued. */
        suspend fun useSaveB() {
            store.update { Releases.pick(it, b1, linkB) }
            store.update { Releases.setFollow(it, b2, false) }
            store.update { Releases.snooze(it, b2, t0 + week) }
            answer("171018", 5, 6)
            checker.checkOne(b1, linkB) { clock }
            checker.checkOne(b1, linkB) { clock }
        }

        suspend fun assertSaveBSurvived() {
            val f = store.get()
            assertEquals("B's manual link", linkB, f.watch(b1).link)
            assertEquals("B's switch", false, f.watch(b2).follow)
            assertEquals("B's snooze", t0 + week, f.watch(b2).snoozeUntil)
            assertEquals("B's title 1 not snoozed", 0L, f.watch(b1).snoozeUntil)
            assertEquals("B's queue", listOf("anilist:171018:ep:6"), f.pending.map { it.id })
            assertEquals("disk = memory", disk, f)
            val d = checker.digest(digestAt, quiet = false, driving = false)
            assertTrue("B's digest: $d", d is ReleaseChecker.Digest.Post)
            assertEquals(listOf("Dandadan: Episode 6 is out"), (d as ReleaseChecker.Digest.Post).plan.lines)
        }
    }

    private fun phoneOnA(): Phone {
        val p = Phone(saveA, ReleaseFile(enabled = true, version = Releases.FILE_VERSION))
        runBlocking { p.answer("154587", 10); p.checker.check({ p.clock }) }
        return p
    }

    // ------------------------------------------------------------------ correction 1: title actions keep their title

    private val actions: List<Pair<String, (ReleaseFile, Item) -> ReleaseFile>> = listOf(
        "snooze" to { f, i -> Releases.snooze(f, i, t0 + week) },
        "end snooze" to { f, i -> Releases.snooze(f, i, 0) },
        "switch off" to { f, i -> Releases.setFollow(f, i, false) },
        "switch on" to { f, i -> Releases.setFollow(f, i, true) },
        "link" to { f, i -> Releases.pick(f, i, linkA2) },
        "unlink" to { f, i -> Releases.unpick(f, i) },
    )

    /** A's action is held after it read save A; B is restored and used; A resumes: nothing of B changes. */
    @Test fun heldTitleActionOfSaveANeverChangesSaveB() = runBlocking {
        for ((name, act) in actions) {
            val p = phoneOnA()
            p.stopOn = saveA
            val since = p.epoch()
            val job = async { p.checker.act(a1, since, act) }
            p.reached.await()
            p.restore(saveB)
            p.useSaveB()
            p.gate.complete(Unit)
            assertFalse("$name was applied", job.await())
            p.assertSaveBSurvived()
        }
    }

    /** A screen still showing save A's title after B is active: its action is refused. */
    @Test fun staleTitleActionAfterBIsActiveChangesNothing() = runBlocking {
        for ((name, act) in actions) {
            val p = phoneOnA()
            p.restore(saveB)
            p.useSaveB()
            assertFalse("$name was applied", p.checker.act(a1, p.epoch(), act))
            p.assertSaveBSurvived()
        }
    }

    /** Control: the same title's own action still works. */
    @Test fun ownTitleActionStillWorks() = runBlocking {
        val p = phoneOnA()
        assertTrue(p.checker.act(a1, p.epoch()) { f, i -> Releases.snooze(f, i, t0 + week) })
        assertEquals(t0 + week, p.store.get().watch(a1).snoozeUntil)
    }

    /** Tapping "Snooze 7 days" on save A's old notification after save B is active changes nothing of B. */
    @Test fun oldNotificationSnoozeAfterBIsActiveChangesNothing() = runBlocking {
        val p = phoneOnA()
        p.restore(saveB)
        p.useSaveB()
        assertFalse(p.checker.snoozeFromNotification(a1.id, Releases.fingerprint(a1), t0 + week))
        // A notification from before this version carried no title identity: refused too.
        assertFalse(p.checker.snoozeFromNotification(a1.id, null, t0 + week))
        p.assertSaveBSurvived()
        // B's own notification snoozes B's title.
        assertTrue(p.checker.snoozeFromNotification(b1.id, Releases.fingerprint(b1), t0 + week))
        assertEquals(t0 + week, p.store.get().watch(b1).snoozeUntil)
        assertEquals("B's link kept", linkB, p.store.get().watch(b1).link)
    }

    // ------------------------------------------------------------------ correction 3: leave / return without the observer

    @Test fun rapidLeaveAndReturnWithoutTheObserverStaysSilentThenAlerts() = runBlocking {
        val p = phoneOnA()
        p.write(a1.copy(status = Status.FINISHED, shelf = null))
        p.write(a1)
        p.answer("154587", 12, 13)
        p.checker.check({ p.clock })
        assertTrue("released while away: silent", p.store.get().pending.isEmpty())
        p.checker.check({ p.clock })
        assertEquals(listOf("anilist:154587:ep:13"), p.store.get().pending.map { it.id })
    }

    @Test fun rapidLeaveAndReturnDuringTheProviderWaitDropsTheAnswer() = runBlocking {
        val p = phoneOnA()
        p.answer("154587", 12)
        p.askStopId = "154587"
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        p.write(a1.copy(status = Status.FINISHED, shelf = null))
        p.write(a1)
        p.gate.complete(Unit); job.join()
        assertTrue("answer from before the return: dropped", p.store.get().pending.isEmpty())
        p.answer("154587", 12, 13)
        p.checker.check({ p.clock })
        assertTrue(p.store.get().pending.isEmpty())
        p.checker.check({ p.clock })
        assertEquals(listOf("anilist:154587:ep:13"), p.store.get().pending.map { it.id })
    }

    /** A title with no memory yet: its first automatic request crosses New releases off → on. */
    @Test fun firstEverRequestCrossingGlobalOffOnIsDropped() = runBlocking {
        val p = Phone(listOf(b2), ReleaseFile(enabled = true, version = Releases.FILE_VERSION))
        p.answer("178754", 3)
        p.askStopId = "178754"
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        p.store.update { Releases.setEnabled(it, false) }
        p.store.update { Releases.setEnabled(it, true) }
        p.gate.complete(Unit); job.join()
        // Episodes 4 and 5 came out while it was off: silent. 6 is new: announced.
        p.answer("178754", 5, 6)
        p.checker.check({ p.clock })
        assertTrue(p.store.get().pending.isEmpty())
        p.checker.check({ p.clock })
        assertEquals(listOf("anilist:178754:ep:6"), p.store.get().pending.map { it.id })
    }

    /** A title with no memory yet leaves and comes back while its first request is on the way. */
    @Test fun firstEverRequestCrossingALeaveAndReturnIsDropped() = runBlocking {
        val p = Phone(listOf(b2), ReleaseFile(enabled = true, version = Releases.FILE_VERSION))
        p.answer("178754", 3)
        p.askStopId = "178754"
        val job = launch { p.checker.check({ p.clock }) }
        p.reached.await()
        p.write(b2.copy(status = Status.FINISHED))
        p.write(b2)
        p.gate.complete(Unit); job.join()
        p.answer("178754", 5, 6)
        p.checker.check({ p.clock })
        assertTrue(p.store.get().pending.isEmpty())
        p.checker.check({ p.clock })
        assertEquals(listOf("anilist:178754:ep:6"), p.store.get().pending.map { it.id })
    }

    // ------------------------------------------------------------------ correction 2: B25 migration

    private val on = ReleaseFile(enabled = true, version = Releases.FILE_VERSION)
    private val series = Item(2, "The Boys", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = 1, episode = 1, source = "tvmaze", externalId = "15299", addedAt = 2_000L)
    private val tvLink = ReleaseLink("tvmaze", "15299", auto = true)
    private val anime = a1
    private fun tv(vararg per: Int) = ReleaseInfo(out = per.sum(), perSeason = per.toList(), latest = "S${per.size} E${per.last()}")

    private fun feed(i: Item, f0: ReleaseFile, link: ReleaseLink, answers: List<ReleaseInfo>): Pair<ReleaseFile, List<List<PendingRelease>>> {
        var f = f0
        val added = answers.mapIndexed { n, a ->
            val (w, ev) = Releases.evaluate(i, f.watch(i), a, link, t0 + n * 1000L, zone)
            val before = f.pending.map { it.id }.toSet()
            f = Releases.enqueue(f.withWatch(i, w), ev)
            f.pending.filter { it.id !in before }
        }
        return f to added
    }

    /** B25 announced episode 4; TVmaze's last answer before the update had rolled back to 3. */
    @Test fun b25AnnouncedTvmazeEpisodeWhoseLastAnswerRolledBackIsNotAnnouncedAgain() {
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("2" to TitleWatch(link = tvLink, info = tv(3))), notified = listOf("tvmaze:15299:ep:4")))
        val (_, q) = feed(series, f, tvLink, listOf(tv(3), tv(4), tv(5)))
        assertEquals(listOf(0, 0, 1), q.map { it.size })
        assertEquals("tvmaze:15299:s1e5", q[2].single().id)
        assertEquals("The Boys: S1 E5 is out", q[2].single().text)
    }

    /** The same, with B25's episode 4 still queued (not yet in a digest): it stays queued, nothing is added. */
    @Test fun b25QueuedTvmazeEpisodeWhoseLastAnswerRolledBackStaysQueuedOnce() {
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("2" to TitleWatch(link = tvLink, info = tv(3))),
            pending = listOf(PendingRelease("tvmaze:15299:ep:4", 2, "The Boys: Episode 4 is out", t0))))
        val (g, q) = feed(series, f, tvLink, listOf(tv(4), tv(5)))
        assertEquals(listOf(0, 1), q.map { it.size })
        assertEquals(listOf("tvmaze:15299:ep:4", "tvmaze:15299:s1e5"), g.pending.map { it.id })
    }

    /** A B25 watch holding only a first cancelled AniList answer with a count: not a baseline. */
    @Test fun b25FirstCancelledAniListAnswerWithACountIsNotABaseline() {
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("1" to TitleWatch(link = linkA, info = ani(5, cancelled = true)))))
        val (_, q) = feed(anime.copy(episode = 5), f, linkA, listOf(ani(7), ani(8)))
        assertEquals("first trusted answer is the silent baseline", listOf(0, 1), q.map { it.size })
        assertEquals("anilist:154587:ep:8", q[1].single().id)
    }

    /** Control: trustworthy announced history next to a cancelled answer is kept (nothing announced twice). */
    @Test fun b25AnnouncedHistoryNextToACancelledAnswerIsKept() {
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("1" to TitleWatch(link = linkA, info = ani(5, cancelled = true))), notified = listOf("anilist:154587:ep:6")))
        val (_, q) = feed(anime.copy(episode = 6), f, linkA, listOf(ani(6), ani(7)))
        assertEquals(listOf(0, 1), q.map { it.size })
        assertEquals("anilist:154587:ep:7", q[1].single().id)
    }

    /** Round-2 review M1: a B25 series whose last answer had no season sizes is not held back. */
    @Test fun b25SeriesWithoutSeasonSizesIsNeverHeldBack() {
        val noSizes = ReleaseInfo(out = 4, latest = "S1 E4")
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("2" to TitleWatch(link = tvLink, info = noSizes)), notified = listOf("tvmaze:15299:ep:4")))
        val (_, q) = feed(series, f, tvLink, listOf(tv(4), tv(5)))
        assertEquals(listOf(0, 1), q.map { it.size })
    }

    /** Round-2 review D-M1: a rolled-back B25 episode meeting answers without season sizes is still never announced twice. */
    @Test fun rolledBackB25EpisodeMeetingUnsizedAnswersIsNotAnnouncedTwice() {
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("2" to TitleWatch(link = tvLink, info = tv(10, 2))), notified = listOf("tvmaze:15299:ep:13")))
        val unsized = { e: Int -> ReleaseInfo(out = null, latest = "S2 E$e") }
        val (_, q) = feed(series, f, tvLink, listOf(unsized(2), tv(10, 3), unsized(3), tv(10, 4)))
        assertEquals(listOf(0, 0, 0, 1), q.map { it.size })
        assertEquals("tvmaze:15299:s2e4", q[3].single().id)
    }

    /** Round-2 review C-L2: TVmaze grows an earlier season after the update: S2 E3 (covered by B25's count) is not repeated. */
    @Test fun earlierSeasonGrowingAfterTheUpdateDoesNotRepeatTheB25Episode() {
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("2" to TitleWatch(link = tvLink, info = tv(10, 2))), notified = listOf("tvmaze:15299:ep:13")))
        val (_, q) = feed(series, f, tvLink, listOf(tv(11, 3), tv(11, 4)))
        assertEquals(listOf(0, 1), q.map { it.size })
        assertEquals("tvmaze:15299:s2e4", q[1].single().id)
    }

    /** Round-2 review L1: a library replaced without a restore (online profile), not reconciled yet: B's memory isn't overwritten. */
    @Test fun actionOnALibraryReplacedWithoutARestoreNeverOverwritesOtherMemory() = runBlocking {
        val p = phoneOnA()
        p.restore(saveB)
        p.useSaveB()
        // "Use my online profile" brings save A's list back without a restore generation; no reconcile has run yet.
        p.items = saveA
        assertFalse(p.checker.act(a1, p.epoch()) { f, i -> Releases.unpick(f, i) })
        assertEquals(linkB, p.store.get().titles["1"]?.link)
        // After the reconcile the title is A's again and its own actions work.
        p.checker.reconcile()
        assertTrue(p.checker.act(a1, p.epoch()) { f, i -> Releases.snooze(f, i, t0 + week) })
    }
}

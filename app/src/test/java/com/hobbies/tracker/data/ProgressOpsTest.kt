package com.hobbies.tracker.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * B04a: the phone's progress operations ([ProgressOps], the code behind every +1, timer, linked-app sync, finish and Undo)
 * on an in-memory database with real transaction semantics ([FakeProgressStore]). Numbers follow the B04a prompt §13.
 */
class ProgressOpsTest {
    private val t0 = 1_796_167_800_000L // 2026-12-02 00:30 Brussels
    private var now = t0
    private fun manga(id: Long = 1, ch: Int = 10, status: Status = Status.ACTIVE, moment: Moment = Moment.QUICK, order: Int = 0) =
        Item(id, "Test Manga $id", MediaType.MANGA, moment, status, queueOrder = order, chapter = ch, addedAt = t0 - 1000 * id)
    private fun ebook(id: Long = 5, pct: Int = 12, total: Int? = 600) = Item(id, "Test Book", MediaType.EBOOK, Moment.KOBO, Status.ACTIVE, percent = pct, totalMinutes = total, addedAt = t0)
    private fun game(id: Long = 7, h: Double = 2.0) = Item(id, "Test Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = h, addedAt = t0)
    private fun show(id: Long = 9, ep: Int = 3, status: Status = Status.ACTIVE, order: Int = 0) = Item(id, "Test Show $id", MediaType.SERIES, Moment.BEDTIME, status, queueOrder = order, episode = ep, addedAt = t0 - id)
    private fun ops(store: FakeProgressStore) = ProgressOps(store) { now }
    private fun done(r: ProgressOps.Result) = r as ProgressOps.Result.Done
    private fun refused(r: ProgressOps.Result) = (r as ProgressOps.Result.Refused).reason

    @Test fun b04a_01_02_03_plusOnChaptersEpisodesAndEbooks() = runBlocking {
        val s = FakeProgressStore(listOf(manga(), show(), ebook(), game()))
        val o = ops(s)
        done(o.plus(1, null)); now += 1000
        done(o.plus(9, null)); now += 1000
        val e = done(o.plus(5, null))
        assertEquals(11, s.items[1]!!.chapter)
        assertEquals(4, s.items[9]!!.episode)
        assertEquals(17, s.items[5]!!.percent)
        val logs = s.logs.values.associateBy { it.itemId }
        assertEquals(6, logs[1]!!.minutes); assertEquals(1.0, logs[1]!!.units, 0.0)
        assertEquals(45, logs[9]!!.minutes)
        assertEquals("e-book +5% = 20 estimated minutes (web and Claude now log the same)", 20, logs[5]!!.minutes)
        assertEquals(5.0, logs[5]!!.units, 0.0)
        assertEquals("PLUS", logs[5]!!.kind)
        assertEquals(e.logId, logs[5]!!.id)
    }

    @Test fun b04a_04_05_06_partialFinalStepLimitsAndUnknownTotals() = runBlocking {
        val s = FakeProgressStore(listOf(ebook(pct = 98), ebook(id = 6, pct = 100), ebook(id = 8, pct = 40, total = null).copy(minutesLeft = 300), manga(id = 2, ch = 99).copy(totalChapters = 100)))
        val o = ops(s)
        val r = done(o.plus(5, null))
        assertEquals(100, r.after.percent); assertTrue(r.reachedEnd)
        assertEquals(2.0, s.logs.values.single().units, 0.0); assertEquals(8, s.logs.values.single().minutes)
        assertEquals("already at 100%: nothing logged", ProgressRules.Reason.AT_END, refused(o.plus(6, null)))
        assertEquals(1, s.logs.size)
        done(o.plus(8, null))
        assertEquals("unknown total: time left untouched", 300, s.items[8]!!.minutesLeft)
        val m = done(o.plus(2, null))
        assertEquals(100, m.after.chapter); assertTrue(m.reachedEnd)
        now += 1000
        assertEquals("chapters keep counting past an estimated total", 101, done(o.plus(2, null)).after.chapter)
    }

    @Test fun b04a_07_invalidZeroAndNegativeInputChangeNothing() = runBlocking {
        val s = FakeProgressStore(listOf(manga(), game()))
        val o = ops(s)
        for (bad in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, 1e9)) {
            assertEquals("$bad", ProgressRules.Reason.INVALID, refused(o.plus(1, bad)))
            assertEquals("$bad", ProgressRules.Reason.INVALID, refused(o.plus(7, bad)))
        }
        assertEquals(ProgressRules.Reason.INVALID, refused(o.timer(7, 0)))
        assertEquals(ProgressRules.Reason.INVALID, refused(o.timer(7, -5)))
        assertEquals(ProgressRules.Reason.NOT_FOUND, refused(o.plus(404, null)))
        assertEquals(10, s.items[1]!!.chapter); assertEquals(2.0, s.items[7]!!.hoursPlayed, 0.0)
        assertTrue(s.logs.isEmpty())
    }

    @Test fun b04a_08_measuredTimerVersusEstimatedPlus() = runBlocking {
        val s = FakeProgressStore(listOf(game(), manga()))
        val o = ops(s)
        done(o.timer(7, 37)); done(o.plus(1, null))
        val timer = s.logs.values.first { it.itemId == 7L }
        val plus = s.logs.values.first { it.itemId == 1L }
        assertEquals("TIMER", timer.kind); assertEquals("measured minutes are kept exactly", 37, timer.minutes)
        assertEquals(37 / 60.0, timer.units, 1e-9)
        assertEquals("PLUS", plus.kind); assertEquals("estimated", 6, plus.minutes)
    }

    @Test fun b04a_09_10_timerCompletionCancellationAndDuplicateSubmission() = runBlocking {
        val s = FakeProgressStore(listOf(game()))
        val o = ops(s)
        val op = "timer:7:${t0 - 3_600_000}"
        done(o.timer(7, 60, op))
        assertEquals("the same session sent twice is saved once", ProgressRules.Reason.DUPLICATE, refused(o.timer(7, 60, op)))
        assertEquals(1, s.logs.size); assertEquals(3.0, s.items[7]!!.hoursPlayed, 1e-9)
        // A different session (another start time) is legitimate.
        done(o.timer(7, 30, "timer:7:${t0}"))
        assertEquals(2, s.logs.size)
        // Cancelling a timer never reaches the operations (Timer.cancel only clears it): nothing is written.
    }

    @Test fun b04a_11_sessionAcrossMidnightAnd0400IsOneLogAtItsEnd() = runBlocking {
        val z = ZoneId.of("Europe/Brussels")
        val s = FakeProgressStore(listOf(game()))
        now = 1_796_184_000_000L // 2026-12-02 05:00, the timer started 2026-12-01 23:00
        done(o(s).timer(7, 360))
        val l = s.logs.values.single()
        assertEquals(now, l.at)
        assertEquals("one log, on the game day of its end", "2026-12-02", DayRules.gameDay(l.at, z).toString())
        assertEquals(360, l.minutes)
    }
    private fun o(s: FakeProgressStore) = ops(s)

    @Test fun b04a_12_distinctMomentGoal() {
        val z = ZoneId.of("Europe/Brussels")
        val logs = listOf(
            LogEntry(1, 1, Moment.QUICK, MediaType.MANGA, t0 - 7_200_000, 6, 1.0, "PLUS"),
            LogEntry(2, 1, Moment.QUICK, MediaType.MANGA, t0 - 3_600_000, 6, 1.0, "PLUS"),
            LogEntry(3, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS"),
        )
        val today = DayRules.gameDay(t0, z)
        assertEquals("three logs of one moment are one moment", 1, ProgressRules.momentsToday(logs) { DayRules.gameDay(it, z) == today })
        val more = logs + LogEntry(4, 9, Moment.BEDTIME, MediaType.SERIES, t0, 45, 1.0, "PLUS")
        assertEquals(2, ProgressRules.momentsToday(more) { DayRules.gameDay(it, z) == today })
        // The phone's Snapshot counts the same thing.
        val snap = Snapshot(emptyList(), more, false, 0, emptySet(), asOf = today, dayClock = DayClock(since = 0, fallback = z))
        assertEquals(2, snap.momentsToday)
    }

    @Test fun b04a_13_14_15_finishWithAndWithoutQueue() = runBlocking {
        val q1 = manga(2, status = Status.UP_NEXT, order = 2); val q2 = manga(3, status = Status.UP_NEXT, order = 1)
        val s = FakeProgressStore(listOf(manga(), q1, q2))
        val r = done(ops(s).finish(1))
        assertEquals(Status.FINISHED, r.after.status); assertEquals(now, r.after.finishedAt)
        val fin = s.logs.values.single()
        assertEquals("FINISH", fin.kind); assertEquals(0, fin.minutes); assertEquals(0.0, fin.units, 0.0)
        // Without a promote rule (B17: the phone passes ProgressRules.phonePromotesOnFinish) nothing is promoted.
        assertEquals(Status.UP_NEXT, s.items[3]!!.status)
        assertEquals("the suggestion is the first of Up next", 3L, ProgressRules.nextAfterFinish(r.before, s.items.values.toList(), false, now)!!.id)
        // Empty queue.
        val lone = FakeProgressStore(listOf(game()))
        val r2 = done(ops(lone).finish(7))
        assertEquals(100, r2.after.percent)
        assertNull(ProgressRules.nextAfterFinish(r2.before, lone.items.values.toList(), true, now))
    }

    @Test fun b04a_16_bedtimeFinishStartsNothing() = runBlocking {
        val s = FakeProgressStore(listOf(show(), show(10, status = Status.UP_NEXT)))
        val r = done(ops(s).finish(9))
        assertFalse(ProgressRules.promotesOnFinish(Moment.BEDTIME))
        val next = ProgressRules.nextAfterFinish(r.before, s.items.values.toList(), ProgressRules.promotesOnFinish(Moment.BEDTIME), now)!!
        assertEquals("the next show waits in Up next", Status.UP_NEXT, next.status)
        assertEquals(Status.UP_NEXT, s.items[10]!!.status)
    }

    @Test fun b04a_17_duplicateFinishRequests() = runBlocking {
        val s = FakeProgressStore(listOf(manga(), manga(2, status = Status.UP_NEXT)))
        val o = ops(s)
        val results = (1..5).map { async(Dispatchers.Default) { o.finish(1) } }.awaitAll()
        assertEquals(1, results.count { it is ProgressOps.Result.Done })
        assertTrue(results.filterIsInstance<ProgressOps.Result.Refused>().all { it.reason == ProgressRules.Reason.ALREADY_FINISHED })
        assertEquals("one FINISH log", 1, s.logs.values.count { it.kind == "FINISH" })
        val finishedAt = s.items[1]!!.finishedAt
        now += 60_000
        assertEquals(ProgressRules.Reason.ALREADY_FINISHED, refused(o.finish(1)))
        assertEquals("the first finish time stays", finishedAt, s.items[1]!!.finishedAt)
        // Promotion is computed from the finished title as it was: once finished, nothing is promoted any more.
        assertNull(ProgressRules.nextAfterFinish(s.items[1]!!, s.items.values.toList(), true, now))
    }

    @Test fun b04a_18_titleAndLogAreAtomicUnderInjectedFailure() = runBlocking {
        val s = FakeProgressStore(listOf(manga(), game(), show()))
        val o = ops(s)
        s.failOnInsertLog = true
        for (call in listOf<suspend () -> Any>({ o.plus(1, null) }, { o.timer(7, 30) }, { o.finish(9) }, { o.sync(s.items[1]!!, s.items[1]!!.copy(chapter = 20), 60, 10.0) })) {
            val r = runCatching { call() }
            assertTrue("the failure reaches the caller", r.isFailure)
        }
        assertEquals("no progress without its log", 10, s.items[1]!!.chapter)
        assertEquals(2.0, s.items[7]!!.hoursPlayed, 0.0)
        assertEquals("no finish without its log", Status.ACTIVE, s.items[9]!!.status)
        assertTrue(s.logs.isEmpty())
        s.failOnInsertLog = false
        // Undo: the title goes back only together with removing its log.
        val r = done(o.plus(1, null))
        s.failOnDeleteLog = true
        assertTrue(runCatching { o.undo(UndoData(r.before, r.logId!!, r.after)) }.isFailure)
        assertEquals(11, s.items[1]!!.chapter); assertEquals(1, s.logs.size)
        // After a failure the lock is free again and the next change works (immediately, not as a double tap: an amount).
        s.failOnDeleteLog = false
        done(o.plus(1, 1.0))
        assertEquals(12, s.items[1]!!.chapter)
    }

    @Test fun b04a_19_concurrentProgressActions() = runBlocking {
        val s = FakeProgressStore(listOf(manga(), game()))
        val o = ops(s)
        val jobs = (1..200).map { n -> async(Dispatchers.Default) { if (n % 2 == 0) o.plus(1, 1.0) else o.timer(7, 6) } }
        jobs.awaitAll().forEach { assertTrue(it is ProgressOps.Result.Done) }
        assertEquals(110, s.items[1]!!.chapter)
        assertEquals(2.0 + 100 * 0.1, s.items[7]!!.hoursPlayed, 1e-6)
        assertEquals(200, s.logs.size)
        assertEquals("log ids unique", 200, s.logs.keys.toSet().size)
    }

    @Test fun b04a_20_21_retriedOperationsVersusLegitimateConsecutivePlusOnes() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        done(o.plus(1, null))
        now += 200
        assertEquals("a double tap (200 ms) counts once", ProgressRules.Reason.DUPLICATE, refused(o.plus(1, null)))
        now += 700
        done(o.plus(1, null)); now += 700
        done(o.plus(1, null))
        assertEquals("three deliberate +1 in a row", 13, s.items[1]!!.chapter)
        assertEquals(3, s.logs.size)
        // A retried operation with the same id (e.g. a notification button delivered twice) adds nothing.
        done(o.plus(1, 2.0, opId = "op-a"))
        assertEquals(ProgressRules.Reason.DUPLICATE, refused(o.plus(1, 2.0, opId = "op-a")))
        assertEquals(15, s.items[1]!!.chapter)
        // Concurrent double tap: many +1 at the same moment count once.
        now += 5000
        val burst = (1..20).map { async(Dispatchers.Default) { o.plus(1, null) } }.awaitAll()
        assertEquals(1, burst.count { it is ProgressOps.Result.Done })
        assertEquals(16, s.items[1]!!.chapter)
    }

    @Test fun b04a_22_undoAfterANewerChangeIsRefused() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        val first = done(o.plus(1, null))
        now += 1000
        done(o.plus(1, null)) // newer change
        assertEquals(ProgressRules.Reason.STALE, refused(o.undo(UndoData(first.before, first.logId!!, first.after))))
        assertEquals("the newer +1 stays", 12, s.items[1]!!.chapter)
        assertEquals(2, s.logs.size)
        // After a finish, undoing the +1 before it is refused too.
        now += 1000
        val third = done(o.plus(1, null))
        done(o.finish(1))
        assertEquals(ProgressRules.Reason.STALE, refused(o.undo(UndoData(third.before, third.logId!!, third.after))))
        assertEquals(Status.FINISHED, s.items[1]!!.status); assertEquals(13, s.items[1]!!.chapter)
        // A cover found meanwhile is kept by an allowed undo.
        val t = FakeProgressStore(listOf(manga()))
        val ot = ops(t)
        val r = done(ot.plus(1, null))
        t.items[1] = t.items[1]!!.copy(coverUrl = "https://example.invalid/c.jpg")
        val u = done(ot.undo(UndoData(r.before, r.logId!!, r.after)))
        assertEquals(10, u.after.chapter); assertEquals("https://example.invalid/c.jpg", u.after.coverUrl)
        assertTrue(t.logs.isEmpty())
        // Undo twice: the second finds nothing (log gone).
        assertEquals(ProgressRules.Reason.NOTHING_TO_UNDO, refused(ot.undo(UndoData(r.before, r.logId!!, r.after))))
        // Undo notes from before B04a (no "after") are refused instead of guessed.
        val legacy = done(ot.plus(1, 1.0))
        assertEquals(ProgressRules.Reason.NOTHING_TO_UNDO, refused(ot.undo(UndoData(legacy.before, legacy.logId!!))))
    }

    @Test fun b04a_24_repeatedLinkedAppSyncOfUnchangedProgress() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        val read = s.items[1]!!
        done(o.sync(read, read.copy(chapter = 12), 12, 2.0))
        // The same report again (retry, or two sync jobs that read the title at the same time): stale, nothing added.
        assertEquals(ProgressRules.Reason.STALE, refused(o.sync(read, read.copy(chapter = 12), 12, 2.0)))
        assertEquals(12, s.items[1]!!.chapter); assertEquals(1, s.logs.size)
        // A fresh read of unchanged source data: nothing changes, no time: nothing to do.
        val fresh = s.items[1]!!
        assertEquals(ProgressRules.Reason.DUPLICATE, refused(o.sync(fresh, fresh, 0, 0.0)))
        // A +1 between the sync's read and its write: no double count (the next sync reads again).
        val before = s.items[1]!!
        now += 1000
        done(o.plus(1, null))
        assertEquals(ProgressRules.Reason.STALE, refused(o.sync(before, before.copy(chapter = 13), 6, 1.0)))
        assertEquals(13, s.items[1]!!.chapter); assertEquals(2, s.logs.size)
    }

    @Test fun b04a_25_delayedAndOfflineActivityKeepsItsOwnTime() {
        // Late phone logs are written when they happen; web/Claude logs carry their own `at`. Day attribution always
        // uses the log's `at` (when it happened), never when it was processed (B03b).
        val z = ZoneId.of("Europe/Brussels")
        val happened = 1_796_158_800_000L // 2026-12-01 22:00
        val processed = happened + 10 * 3_600_000L // next morning
        val log = ProgressRules.plus(manga(), null, happened).let { (it as ProgressRules.Plan.Apply).log!! }
        assertEquals(happened, log.at)
        assertEquals("2026-12-01", DayRules.gameDay(log.at, z).toString())
        assertFalse(DayRules.gameDay(log.at, z) == DayRules.gameDay(processed, z))
    }

    @Test fun b04a_26_importedIdsAndLaterLocalIds() = runBlocking {
        // Room uses AUTOINCREMENT: after a large id imported from the web/Claude (time-based, ~1.8e15), the phone's next
        // id is one higher. Web and Claude ids are now*1000+random, so they grow ~1000 per millisecond and stay far
        // above anything the phone counts up to; all stay below 2^53 so JavaScript keeps them exact.
        val s = FakeProgressStore(listOf(manga()))
        val webId = 1_796_167_800_000L * 1000 + 417
        s.import(LogEntry(webId, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS"))
        val r = done(ops(s).plus(1, 1.0))
        assertEquals(webId + 1, r.logId)
        assertTrue("existing ids unchanged", s.logs.containsKey(webId))
        assertTrue(r.logId!! < (1L shl 53))
        // 10,000 more phone logs right after that stay below the web's next id one second later.
        val webOneSecondLater = (t0 + 1000) * 1000
        assertTrue(r.logId!! + 10_000 < webOneSecondLater)
        // The web/Claude id scheme itself stays below 2^53 until the year ~2255.
        val year2100 = Instant.parse("2100-01-01T00:00:00Z").toEpochMilli()
        assertTrue(year2100 * 1000 + 999 < (1L shl 53))
    }

    @Test fun b04a_19b_onlyOnePickPerMomentWhenFinishAndPromoteRace() {
        val cur = manga(1); val a = manga(2, status = Status.UP_NEXT, order = 1); val b = manga(3, status = Status.UP_NEXT, order = 2)
        val promoted = ProgressRules.nextAfterFinish(cur, listOf(cur, a, b), true, now)!!
        // A second finish processed on the state after the first (the title is finished, a pick exists): nothing more.
        val after = listOf(cur.copy(status = Status.FINISHED), promoted, b)
        assertNull(ProgressRules.nextAfterFinish(after[0], after, true, now))
        // Even a stale copy of the finished title (still ACTIVE) can't add a second pick while one exists.
        assertNull(ProgressRules.nextAfterFinish(cur, after, true, now))
        assertEquals(1, after.count { it.status == Status.ACTIVE })
        assertNotNull(promoted)
    }
}

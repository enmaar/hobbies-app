package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UndoData
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * B04a: the progress operations ([ProgressOps]) together with the B03a/B03b reward round, on synthetic data.
 * Undo/redo through the real operations never re-rolls a surprise or pays twice (#23); a progress change that fails
 * half-way leaves nothing for the reward round to pay (#28); earned XP and settled rewards are unchanged by B04a.
 */
class ProgressRewardsTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC

    inner class Phone(items: List<Item>, logs: List<LogEntry> = emptyList()) {
        var now = t0
        val db = FakeProgressStore(items, logs)
        val ops = ProgressOps(db) { now }
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 2000)
        val paid = mutableListOf<RpgEvent>()

        private fun date(): LocalDate = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        private fun snap() = Snapshot(db.items.values.toList(), db.logs.values.toList(), true, 0, emptySet(), asOf = date()).let { it.copy(savedDays = Rpg.savedDays(it, st, true, now)) }
        fun process(firstTime: Boolean = false): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            st = s; paid += ev
            return ev
        }
        fun xp() = Rpg.hero(snap(), st, emptySet(), true, now).xp
    }

    private fun manga(id: Long = 1) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 5000, addedAt = t0 - 30 * day)

    @Test fun b04a_23_undoRedoThroughTheOperationsNeverRerollsOrPaysTwice() = runBlocking {
        val p = Phone(listOf(manga()))
        p.process(firstTime = true)
        var checked = 0
        repeat(60) {
            val from = p.paid.size
            val r = p.ops.plus(1, 1.0) as ProgressOps.Result.Done
            p.process()
            val first = p.paid.drop(from).filter { Surprises.isSurprise(it.id) }.map { it.id }
            p.now += 60_000
            assertTrue(p.ops.undo(UndoData(r.before, r.logId!!, r.after)) is ProgressOps.Result.Done)
            p.process()
            p.now += 60_000
            val from2 = p.paid.size
            val again = p.ops.plus(1, 1.0) as ProgressOps.Result.Done
            p.process()
            val redo = p.paid.drop(from2).filter { Surprises.isSurprise(it.id) }
            // B03a: Undo takes the surprise back; the redo pays the SAME roll again (same id), never a new one.
            assertTrue("the redo reuses the first roll: $redo vs $first", redo.all { it.id in first || it.pity })
            assertTrue("no new roll for the redo's log", redo.none { it.id.endsWith(":${again.logId}") && !it.pity })
            if (first.isNotEmpty()) checked++
            p.now += 2 * hour
        }
        assertTrue("never more than 3 surprises a game day", p.st.stable.surpriseDays.values.all { it.count <= Surprises.DAILY_CAP })
        assertEquals("claims are unique", p.st.claimed.size, p.st.claimed.toSet().size)
        assertTrue("some rolls had surprises ($checked)", checked > 0)
    }

    @Test fun b04a_28_interruptedProgressLeavesNothingToPayAndPaysOnceAfterwards() = runBlocking {
        val p = Phone(listOf(manga()))
        p.process(firstTime = true)
        repeat(5) { p.ops.plus(1, 1.0); p.process(); p.now += hour }
        val stBefore = p.st; val xpBefore = p.xp()
        p.db.failOnInsertLog = true
        assertTrue(runCatching { p.ops.plus(1, 1.0) }.isFailure)
        p.db.failOnInsertLog = false
        assertTrue("nothing to pay for an interrupted change", p.process().isEmpty())
        assertEquals(stBefore.claimed, p.st.claimed); assertEquals(stBefore.gold, p.st.gold); assertEquals(xpBefore, p.xp())
        // A "backup" taken now (titles, logs, hero) holds no half-done change; restoring it and running again pays nothing.
        val items = p.db.items.values.toList(); val logs = p.db.logs.values.toList(); val hero = p.st
        val restored = Phone(items, logs).also { it.st = hero; it.now = p.now }
        assertTrue(restored.process().isEmpty())
        // The retried change is paid normally, once.
        val r = p.ops.plus(1, 1.0) as ProgressOps.Result.Done
        p.process()
        val ids = p.paid.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertEquals(6, r.after.chapter)
    }

    @Test fun b04a_ebookCorrectionDoesNotRewriteHistoryOrXp() = runBlocking {
        // A save with old web e-book logs (4 minutes per +5%, the bug B04a fixes) keeps them and their XP exactly.
        val book = Item(5, "Test Book", MediaType.EBOOK, Moment.KOBO, Status.ACTIVE, percent = 15, totalMinutes = 600, addedAt = t0 - 30 * day)
        val oldWeb = (1..3).map { LogEntry(1_795_000_000_000_000L + it, 5, Moment.KOBO, MediaType.EBOOK, t0 - (4 - it) * day, 4, 5.0, "PLUS") }
        val p = Phone(listOf(book), oldWeb)
        p.process(firstTime = true)
        val xp = p.xp(); val st = p.st
        assertTrue(p.process().isEmpty())
        assertEquals("old logs untouched", oldWeb, p.db.logs.values.filter { it.id in oldWeb.map { l -> l.id } })
        assertEquals("no XP added or removed by the correction itself", xp, p.xp())
        assertEquals(st.claimed, p.st.claimed)
        // From now on a +5% logs 20 minutes (and earns XP for them as any new progress does).
        val r = p.ops.plus(5, null) as ProgressOps.Result.Done
        assertEquals(20, p.db.logs[r.logId]!!.minutes)
    }
}

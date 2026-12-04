package com.hobbies.tracker.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B04b: durable operation ids on the phone. A "restart" is a new [ProgressOps] on the same save (everything in memory
 * is gone, the save stays), as when Android kills the app between two deliveries of the same action.
 */
class DurableOpsTest {
    private val t0 = 1_800_000_000_000L
    private var now = t0
    private fun manga(id: Long = 1, ch: Int = 10) = Item(id, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = ch, totalChapters = 100, addedAt = t0)
    private var ids = 0
    private fun ops(s: FakeProgressStore) = ProgressOps(s, { "id-${++ids}" }) { now }

    @Test fun b04b_1_timerSessionIdIsDurableAcrossRestart() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val n = TimerNote(1, t0)
        assertTrue(ops(s).timer(1, 30, ProgressOps.timerOpId(n)) is ProgressOps.Result.Done)
        now += 60_000
        val again = ops(s).timer(1, 31, ProgressOps.timerOpId(n)) // after a restart; Stop measured a bit more
        assertEquals(ProgressRules.Reason.DUPLICATE, (again as ProgressOps.Result.Refused).reason)
        assertEquals(1, s.logs.size)
        assertEquals(1, s.outbox.size)
    }

    @Test fun b04b_2_killedBetweenSavingTheSessionAndClearingTheNote() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val note = object : PendingNote<TimerNote> {
            var value: TimerNote? = TimerNote(1, t0)
            var failClear = true
            override suspend fun peek() = value
            override suspend fun clearIf(expected: TimerNote) { if (failClear) throw IllegalStateException("killed") ; if (value == expected) value = null }
        }
        runCatching { ops(s).stopTimer(note) { 30 } }        // saved, then "killed" before the note was cleared
        assertEquals(1, s.logs.size)
        note.failClear = false
        val r = ops(s).stopTimer(note) { 45 }                 // the app opens again and Stop runs again
        assertEquals(ProgressRules.Reason.DUPLICATE, (r as ProgressOps.Result.Refused).reason)
        assertEquals(1, s.logs.size)
        assertEquals(null, note.value)
    }

    @Test fun b04b_3_sameNotificationButtonDeliveredAgainAfterRestart() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        ops(s).plus(1, null, "notif:3:1:1800000000000")
        now += 10_000
        val r = ops(s).plus(1, null, "notif:3:1:1800000000000")
        assertTrue(r is ProgressOps.Result.Refused)
        assertEquals(11, s.items[1]!!.chapter)
        // A new notification (new id) is a new tap.
        now += 10_000
        assertTrue(ops(s).plus(1, null, "notif:3:1:1800000020000") is ProgressOps.Result.Done)
        assertEquals(12, s.items[1]!!.chapter)
    }

    @Test fun b04b_6_sameIdForADifferentRequestIsRefusedNotTakenAsDone() = runBlocking {
        val s = FakeProgressStore(listOf(manga(1), manga(2)))
        ops(s).plus(1, null, "claude:abc")
        val r = ops(s).plus(2, null, "claude:abc")
        assertEquals(ProgressRules.Reason.OP_MISMATCH, (r as ProgressOps.Result.Refused).reason)
        assertEquals(10, s.items[2]!!.chapter)
        val r2 = ops(s).plus(1, 5.0, "claude:abc") // same title, other amount
        assertEquals(ProgressRules.Reason.OP_MISMATCH, (r2 as ProgressOps.Result.Refused).reason)
    }

    @Test fun b04b_12_progressLogOperationAndOutboxAreOneTransaction() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        s.failOnInsertLog = true
        runCatching { ops(s).plus(1, null, "x") }
        assertEquals(10, s.items[1]!!.chapter)
        assertEquals(0, s.logs.size); assertEquals(0, s.ops.size); assertEquals(0, s.outbox.size)
        s.failOnInsertLog = false
        assertTrue(ops(s).plus(1, null, "x") is ProgressOps.Result.Done) // nothing was remembered from the failed try
        assertEquals(1, s.outbox.size)
        assertEquals("x", s.logs.values.single().opId)
    }

    @Test fun b04b_undoOfAWaitingPlusTakesItOutOfTheOutbox_undoOfASentOneQueuesAnUndo() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        val d = o.plus(1, null) as ProgressOps.Result.Done
        o.undo(UndoData(d.before, d.logId!!, d.after))
        assertEquals(0, s.outbox.size)
        now += 5_000
        val e = o.plus(1, null) as ProgressOps.Result.Done
        s.outbox.clear()                                      // sent and confirmed
        o.undo(UndoData(e.before, e.logId!!, e.after))
        assertEquals(listOf("UNDO"), s.outbox.map { it.kind })
        assertEquals(10, s.items[1]!!.chapter)
    }

    @Test fun b04b_correctionTypedInIsASetOperation_otherEditsAreNot() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        o.set(s.items[1]!!.copy(note = "just a note"))
        assertEquals(0, s.outbox.size)
        o.set(s.items[1]!!.copy(chapter = 40))
        assertEquals(listOf("SET"), s.outbox.map { it.kind })
        assertEquals(40, s.items[1]!!.chapter)
    }

    @Test fun b04b_withoutAnOnlineProfileNothingIsQueued() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        s.outboxOn = false
        ops(s).plus(1, null)
        assertEquals(0, s.outbox.size)
        assertEquals(1, s.ops.size) // the operation is still remembered (no double count)
    }
}

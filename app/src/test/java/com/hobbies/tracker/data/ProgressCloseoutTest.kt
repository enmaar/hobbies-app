package com.hobbies.tracker.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * B04a closeout (independent review 9.3/10): the five targeted checks.
 * c1: a timer or Undo note is never lost when its save fails or is interrupted (failing first: before the fix the note
 *     was taken BEFORE the save). c2: the 600 ms double-tap guard only catches a repeated +1. c3: three-way Undo when a
 *     newer change goes away and comes back.
 */
class ProgressCloseoutTest {
    private val t0 = 1_796_167_800_000L
    private var now = t0
    private fun manga(id: Long = 1, ch: Int = 10) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = ch, addedAt = t0)
    private fun book(id: Long = 2, ch: Int = 5, left: Int? = 300) = Item(id, "Test Audiobook", MediaType.AUDIOBOOK, Moment.CAR, Status.ACTIVE, chapter = ch, minutesLeft = left, addedAt = t0)
    private fun ops(s: FakeProgressStore) = ProgressOps(s) { now }
    private fun done(r: ProgressOps.Result?) = r as ProgressOps.Result.Done
    private fun refused(r: ProgressOps.Result?) = (r as ProgressOps.Result.Refused).reason

    /** Like the phone's settings: one stored note. */
    class Note<T : Any>(var value: T?) : PendingNote<T> {
        var cleared = 0
        override suspend fun peek() = value
        override suspend fun clearIf(expected: T) { if (value == expected) { value = null; cleared++ } }
    }

    private fun undoNote(r: ProgressOps.Result.Done, at: Long = now) =
        UndoNote(UndoData(r.before, r.logId!!, r.after), at, "undo:${r.logId}")

    @Test fun closeout_c1_timerSessionIsKeptWhenTheSaveFails() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        val note = Note(TimerNote(1, t0 - 25 * 60_000))
        s.failOnInsertLog = true
        try { o.stopTimer(note) { 25 }; fail("the injected failure should reach the caller") } catch (e: IllegalStateException) { }
        assertTrue("nothing saved", s.logs.isEmpty())
        assertNotNull("the running timer is still there, Stop can be tapped again", note.value)
        s.failOnInsertLog = false
        done(o.stopTimer(note) { 25 })
        assertEquals(1, s.logs.size); assertEquals(25, s.logs.values.single().minutes)
        assertNull(note.value)
        assertNull("a second Stop finds nothing", o.stopTimer(note) { 25 })
        assertEquals(1, s.logs.size)
    }

    @Test fun closeout_c1_timerInterruptedBeforeTheSaveKeepsTheSession() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        val note = Note(TimerNote(1, t0 - 10 * 60_000))
        // Cancelled (screen closed, app stopped) after reading the note but before the transaction committed.
        try { o.stopTimer(note) { throw CancellationException("interrupted") }; fail() } catch (e: CancellationException) { }
        assertNotNull(note.value); assertTrue(s.logs.isEmpty())
        done(o.stopTimer(note) { 10 })
        assertEquals(1, s.logs.size)
    }

    @Test fun closeout_c1_twoStopsOfTheSameSessionSaveItOnce() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        val n = TimerNote(1, t0 - 15 * 60_000)
        // Notification button and the app both read the note before either cleared it.
        val a = Note(n); val b = Note(n)
        done(o.stopTimer(a) { 15 })
        assertEquals(ProgressRules.Reason.DUPLICATE, refused(o.stopTimer(b) { 15 }))
        assertEquals(1, s.logs.size)
        assertNull("the duplicate also clears its note", b.value)
        // A title deleted meanwhile: the note is cleared (nothing can ever be saved), no crash.
        val gone = Note(TimerNote(99, t0))
        assertEquals(ProgressRules.Reason.NOT_FOUND, refused(o.stopTimer(gone) { 5 }))
        assertNull(gone.value)
    }

    @Test fun closeout_c1_undoNoteIsKeptWhenTheSaveFails() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        val r = done(o.plus(1, null))
        val note = Note(undoNote(r))
        s.failOnDeleteLog = true
        try { o.undoFromNote(note, 5 * 60_000); fail() } catch (e: IllegalStateException) { }
        assertEquals("nothing undone", 11, s.items[1]!!.chapter); assertEquals(1, s.logs.size)
        assertNotNull("the still-valid Undo is kept", note.value)
        s.failOnDeleteLog = false
        assertEquals(10, done(o.undoFromNote(note, 5 * 60_000)).after.chapter)
        assertTrue(s.logs.isEmpty()); assertNull(note.value)
        assertNull("a second Undo does nothing", o.undoFromNote(note, 5 * 60_000))
    }

    @Test fun closeout_c1_twoUndoTapsUndoOnceAndANewerNoteStays() = runBlocking {
        val s = FakeProgressStore(listOf(manga()))
        val o = ops(s)
        val r = done(o.plus(1, null))
        val n = undoNote(r)
        val a = Note(n); val b = Note(n)
        done(o.undoFromNote(a, 5 * 60_000))
        assertEquals(ProgressRules.Reason.NOTHING_TO_UNDO, refused(o.undoFromNote(b, 5 * 60_000)))
        assertEquals(10, s.items[1]!!.chapter)
        // Undo note replaced by a newer +1 while the old one was being undone: the newer one is not cleared.
        now += 5_000
        val r2 = done(o.plus(1, null))
        val shared = Note(undoNote(r2))
        val stale = undoNote(r2).copy(raw = "older")
        shared.clearIf(stale)
        assertNotNull(shared.value)
        // Too old: cleared, nothing undone.
        now += 6 * 60_000
        assertNull(o.undoFromNote(shared, 5 * 60_000))
        assertNull(shared.value); assertEquals(11, s.items[1]!!.chapter)
        // Unreadable note: cleared, nothing undone.
        val bad = Note(UndoNote(null, now, "{"))
        assertNull(o.undoFromNote(bad, 5 * 60_000)); assertNull(bad.value)
    }

    @Test fun closeout_c2_doubleTapGuardOnlyCatchesARepeatedPlusOne() = runBlocking {
        val s = FakeProgressStore(listOf(manga(), book()))
        val o = ops(s)
        done(o.plus(1, null))
        now += 100
        assertEquals("a chosen amount right after +1 counts", 13, done(o.plus(1, 2.0)).after.chapter)
        now += 100
        done(o.plus(2, null)) // another title right away counts
        now += 100
        done(o.timer(2, 20)) // another kind of action right away counts
        now += 100
        done(o.finish(2))    // and so does finishing
        assertEquals(2, s.logs.values.count { it.itemId == 1L })
        assertEquals("+1, timer and finish all saved", 3, s.logs.values.count { it.itemId == 2L })
        // +1, Undo, +1 within 600 ms: the second +1 is a new, intended tap (failing first: it used to be swallowed).
        now += 1_000
        val r = done(o.plus(1, null))
        now += 150
        done(o.undo(UndoData(r.before, r.logId!!, r.after)))
        now += 150
        assertEquals(14, done(o.plus(1, null)).after.chapter)
        // A real double tap is still caught.
        now += 100
        assertEquals(ProgressRules.Reason.DUPLICATE, refused(o.plus(1, null)))
        assertEquals(14, s.items[1]!!.chapter)
    }

    @Test fun closeout_c3_undoWhenANewerChangeComesBackToTheSameValue() = runBlocking {
        // A linked app moves the chapter on and then corrects it back: the chapter is the same again, but the newer
        // activity moved lastActivityAt, so Undo is refused and both newer logs stay.
        val s = FakeProgressStore(listOf(book()))
        val o = ops(s)
        val r = done(o.plus(2, null)) // 5 -> 6
        now += 60_000
        val cur = s.items[2]!!
        done(o.sync(cur, cur.copy(chapter = 7), 15, 1.0)) // 6 -> 7
        now += 60_000
        val cur2 = s.items[2]!!
        done(o.sync(cur2, cur2.copy(chapter = 6), 0, 0.0)) // corrected back to 6 (no time: no log, only the title changes)
        assertEquals(6, s.items[2]!!.chapter)
        assertEquals(ProgressRules.Reason.STALE, refused(o.undo(UndoData(r.before, r.logId!!, r.after))))
        assertEquals(6, s.items[2]!!.chapter); assertEquals(2, s.logs.size)

        // Listening time without progress (no field +1 changed): Undo puts the chapter back and keeps that newer log.
        val t = FakeProgressStore(listOf(book()))
        val ot = ops(t)
        val p = done(ot.plus(2, null))
        now += 60_000
        val c = t.items[2]!!
        done(ot.sync(c, c.copy(minutesLeft = 280), 20, 0.0))
        val u = done(ot.undo(UndoData(p.before, p.logId!!, p.after)))
        assertEquals(5, u.after.chapter); assertEquals("the newer listening time stays", 280, u.after.minutesLeft)
        assertEquals(1, t.logs.size); assertEquals(20, t.logs.values.single().minutes)

        // A field +1 changed is edited away and back with no new activity (e.g. typed 12, then 11 again): the title is
        // exactly as +1 left it, so Undo is allowed and nothing newer is lost.
        val e = FakeProgressStore(listOf(manga()))
        val oe = ops(e)
        val q = done(oe.plus(1, null))
        e.items[1] = e.items[1]!!.copy(chapter = 12)
        e.items[1] = e.items[1]!!.copy(chapter = 11, note = "kept")
        val v = done(oe.undo(UndoData(q.before, q.logId!!, q.after)))
        assertEquals(10, v.after.chapter); assertEquals("kept", v.after.note)
    }
}

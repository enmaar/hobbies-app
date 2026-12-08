package com.hobbies.tracker.data

import com.hobbies.tracker.backup.EditGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4-03 closeout F01: the moment switch's transitions through the real [EditGate] and one exclusive lock with a
 * rolled-back transaction: restore vs toggle, rapid ON/OFF/ON, sync vs reconciliation, a stale setting, and recovery from
 * an interrupted transition. The setting store sits outside the transaction, as DataStore does next to Room.
 */
class MomentSwitchCoordinatorTest {
    private fun book(id: Long, status: Status, q: Int = 0, shelf: String? = null) =
        Item(id, "Book $id", MediaType.EBOOK, Moment.KOBO, status, queueOrder = q, shelf = shelf, percent = 30 + id.toInt(), addedAt = id, startedAt = if (status == Status.ACTIVE) 1L else null)
    private val lib = listOf(book(10, Status.ACTIVE), book(11, Status.UP_NEXT, 2), book(12, Status.UP_NEXT, 1), book(13, Status.ON_HOLD, shelf = Shelf.SOMEDAY))

    private class FakeStore(start: List<Item>, var ui0: UiPrefs) : MomentSwitchCoordinator.Store {
        val lock = Mutex()
        var items = start.associateBy { it.id }.toMutableMap()
        var ui = ui0
        var writeDelayMs = 0L
        var failOnWrite = -1 // fail on the n-th title write in a transaction (0-based), -1 = never
        var changes = 0
        override suspend fun <T> exclusive(block: suspend () -> T): T = lock.withLock {
            val snapshot = items.toMutableMap()
            try { block() } catch (e: Throwable) { items = snapshot; throw e }
        }
        override suspend fun ui() = ui
        override suspend fun updateUi(change: (UiPrefs) -> UiPrefs) { ui = change(ui) }
        override suspend fun items(): List<Item> = items.values.sortedBy { it.id }
        private var writes = 0
        override suspend fun update(item: Item) {
            if (writeDelayMs > 0) delay(writeDelayMs)
            if (failOnWrite >= 0 && writes++ == failOnWrite) { writes = 0; throw IllegalStateException("app stopped") }
            items[item.id] = item
        }
        override suspend fun changed() { changes++ }
        fun settled() = MomentSwitch.settled(items.values.toList(), ui.offMoments)
        fun archivedIds() = items.values.filter { Shelf.isArchived(it.shelf) && it.status == Status.ON_HOLD }.map { it.id }.toSet()
    }

    @Volatile private var restoring = false
    private val gate = EditGate { restoring }

    @Test fun f01_aToggleDuringARestoreChangesNothing_notEvenTheSetting() = runBlocking {
        val s = FakeStore(lib, UiPrefs(kobo = true)); val c = MomentSwitchCoordinator(gate, s)
        restoring = true
        assertEquals(MomentSwitchCoordinator.REFUSED, c.set(Moment.KOBO, false))
        assertTrue("setting untouched", s.ui.kobo)
        assertEquals(lib.associateBy { it.id }, s.items)
        assertEquals(0, c.settle())
        restoring = false
        assertTrue(s.settled())
    }

    @Test fun f01_aRestoreWaitsForAToggleInFlight_soItNeverStartsHalfway() = runBlocking {
        val s = FakeStore(lib, UiPrefs(kobo = true)); s.writeDelayMs = 30
        val c = MomentSwitchCoordinator(gate, s)
        withContext(Dispatchers.Default) {
            val toggle = async { c.set(Moment.KOBO, false) }
            delay(10) // the toggle is inside the gate, writing titles
            restoring = true // the restore switches the gate first, then waits for edits in flight
            assertTrue(gate.awaitIdle(5_000))
            // When the restore may start, the toggle is complete: setting and titles agree.
            assertFalse(s.ui.kobo); assertTrue(s.settled()); assertEquals(setOf(10L, 11L, 12L), s.archivedIds())
            assertEquals(3, toggle.await())
        }
        restoring = false
    }

    @Test fun f01_rapidOnOffOn_theLastFlipWins_whateverOrderTheyRun() = runBlocking {
        val s = FakeStore(lib, UiPrefs(kobo = true)); val c = MomentSwitchCoordinator(gate, s)
        val t1 = c.ticket(); val t2 = c.ticket(); val t3 = c.ticket() // OFF, ON, OFF flipped in this order
        // They reach the lock in a different order: the newest first.
        c.set(Moment.KOBO, false, t3)
        assertEquals(0, c.set(Moment.KOBO, true, t2)); assertEquals(0, c.set(Moment.KOBO, false, t1))
        assertFalse(s.ui.kobo); assertTrue(s.settled())
        // And ON / OFF / ON concurrently, tickets in order.
        withContext(Dispatchers.Default) {
            val ts = listOf(true, false, true).map { it to c.ticket() }
            ts.map { (on, t) -> launch { c.set(Moment.KOBO, on, t) } }.forEach { it.join() }
        }
        assertTrue(s.ui.kobo); assertTrue(s.settled())
        assertEquals("exactly back", lib.map { it.status to it.queueOrder }, s.items().map { it.status to it.queueOrder })
    }

    @Test fun f01_theSettleNeverDecidesOnAStaleSetting() = runBlocking {
        val s = FakeStore(lib, UiPrefs(kobo = true)); s.writeDelayMs = 5
        val c = MomentSwitchCoordinator(gate, s)
        withContext(Dispatchers.Default) {
            val a = launch { repeat(20) { c.settle() } }
            val b = launch { for (i in 0 until 10) c.set(Moment.KOBO, i % 2 == 1) }
            a.join(); b.join()
        }
        // The last set was ON; whatever settles ran in between, titles match the final setting.
        assertTrue(s.ui.kobo); assertTrue(s.settled()); assertTrue(s.archivedIds().isEmpty())
    }

    @Test fun f01_syncSavingFromOnline_andTheSettleNeverInterleave() = runBlocking {
        val s = FakeStore(lib, UiPrefs()); val c = MomentSwitchCoordinator(gate, s)
        c.settle() // Kobo off by default: archived
        withContext(Dispatchers.Default) {
            gate.pause {
                // The sync writes an older client's Kobo pick while edits wait; a settle started now must wait too.
                val waiting = launch { c.settle() }
                delay(30)
                s.items[11] = s.items.getValue(11).copy(status = Status.ACTIVE, shelf = "")
                assertFalse("the settle waited for the sync", s.settled())
                waiting
            }.join()
        }
        assertTrue(s.settled())
        assertEquals("the original pick keeps its place (F02)", listOf(10L), s.items.values.filter { it.shelf == Shelf.ARCHIVED_PICK }.map { it.id })
    }

    @Test fun f01_anInterruptedTransitionIsRepairedByTheNextSettle() = runBlocking {
        val s = FakeStore(lib, UiPrefs()); val c = MomentSwitchCoordinator(gate, s)
        c.settle()
        val archived = s.items.toMap()
        s.failOnWrite = 1 // the app stops while bringing the titles back: the title writes roll back, the setting stays
        runCatching { c.set(Moment.KOBO, true) }
        assertTrue(s.ui.kobo); assertEquals("titles rolled back as one", archived, s.items.toMap())
        s.failOnWrite = -1
        assertEquals(3, c.settle()) // start-up or the collector
        assertTrue(s.settled())
        assertEquals(lib.map { it.status to it.queueOrder }, s.items().map { it.status to it.queueOrder })
        // From any half-done state the settle ends in the same place.
        for (k in 0..3) {
            val half = lib.mapIndexed { i, it -> if (i < k) MomentSwitch.reconcile(listOf(it), setOf(Moment.KOBO)).firstOrNull() ?: it else it }
            val s2 = FakeStore(half, UiPrefs()); MomentSwitchCoordinator(gate, s2).settle()
            val s3 = FakeStore(lib, UiPrefs()); MomentSwitchCoordinator(gate, s3).settle()
            assertEquals("k=$k", s3.items().map { it.status to it.shelf }, s2.items().map { it.status to it.shelf })
        }
    }
}

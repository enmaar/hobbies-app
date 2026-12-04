package com.hobbies.tracker.backup

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/**
 * B02b closeout: keeps library edits (add, finish, reorder, rate, delete, covers…) out of a restore.
 *
 * Every edit counts itself in before it reads anything and out when it is done. While [blocked] is true
 * (a restore or recovery is running), a new edit changes nothing. A restore first switches [blocked] on and then
 * waits until the edits that had already started are finished ([awaitIdle]); only then does it make the safety copy.
 * So an edit can never write an item it read before the restore on top of the restored save.
 *
 * Counting in happens before checking [blocked], and the restore switches [blocked] on before it counts, so one of
 * the two always sees the other. No locks: an edit inside an edit is fine. Pure and unit tested.
 */
class EditGate(@PublishedApi internal val blocked: () -> Boolean) {
    @PublishedApi internal val running = AtomicInteger(0)
    /** B04b: true while the cloud sync saves changes from online; new edits wait (they are not skipped). */
    @PublishedApi internal val paused = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pauseLock = kotlinx.coroutines.sync.Mutex()

    val inFlight: Int get() = running.get()

    /** Runs [block], or returns [skip] without doing anything while a restore is running. */
    suspend inline fun <T> run(skip: T, block: () -> T): T {
        running.incrementAndGet()
        try {
            if (blocked()) return skip
            // B04b: wait (uncounted) while the sync saves changes from online, so an edit never writes a title it read
            // before those changes on top of them. Counting in before checking, as with [blocked].
            while (paused.get()) {
                running.decrementAndGet()
                delay(10)
                running.incrementAndGet()
            }
            if (blocked()) return skip
            return block()
        } finally {
            running.decrementAndGet()
        }
    }

    /** Waits until no edit is running. False if they didn't finish within [timeoutMs]. */
    suspend fun awaitIdle(timeoutMs: Long = 10_000): Boolean {
        val until = System.currentTimeMillis() + timeoutMs
        while (running.get() > 0) {
            if (System.currentTimeMillis() > until) return false
            delay(20)
        }
        return true
    }

    /**
     * B04b: runs [block] while no edit is running and new ones wait. Edits that already started are waited for (at most
     * [timeoutMs]; an edit started inside another edit while paused waits until [block] is done, so it can't deadlock).
     */
    suspend fun <T> pause(timeoutMs: Long = 3_000, block: suspend () -> T): T = pauseLock.withLock {
        paused.set(true)
        try {
            awaitIdle(timeoutMs)
            block()
        } finally {
            paused.set(false)
        }
    }
}

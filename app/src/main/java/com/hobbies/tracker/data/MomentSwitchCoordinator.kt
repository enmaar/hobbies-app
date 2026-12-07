package com.hobbies.tracker.data

import com.hobbies.tracker.backup.EditGate
import java.util.concurrent.atomic.AtomicLong

/**
 * P4-03 closeout F01: every moment-switch transition (the Settings toggle, the start-up / collector settle) runs through
 * the app's existing coordination, in this order, so a restore, a sync or another toggle can never interleave with it:
 *
 * 1. the [EditGate]: refused (nothing written, not even the setting) while a restore runs; waits while the sync saves
 *    changes from online; a restore waits for a transition already in flight before it starts;
 * 2. the save's one exclusive lock + transaction ([Store.exclusive]): the setting is written and read, and the titles are
 *    archived or brought back, inside it, so the decision is never made on a stale setting.
 *
 * No nested locks: [set] and [settle] each take the lock once and call only plain reads/writes inside it.
 *
 * **Rapid ON/OFF/ON:** each toggle takes a ticket ([ticket]) when the switch is flipped, before any waiting; a toggle whose
 * ticket is older than one already applied changes nothing, so the last flip always wins whatever order they reach the lock.
 *
 * **Interrupted transitions:** the setting is the source of truth. If the app stops after the setting was saved but
 * before the titles were changed (the transaction rolls back), the next [settle] (start-up, or the collector) makes the
 * titles match it; [MomentSwitch.reconcile] works from any in-between state and is idempotent.
 */
class MomentSwitchCoordinator(private val gate: EditGate, private val store: Store) {
    interface Store {
        suspend fun <T> exclusive(block: suspend () -> T): T
        suspend fun ui(): UiPrefs
        suspend fun updateUi(change: (UiPrefs) -> UiPrefs)
        suspend fun items(): List<Item>
        suspend fun update(item: Item)
        /** Tells the rest of the app (widgets, sync) that titles changed. Called outside the lock. */
        suspend fun changed()
    }

    private val tickets = AtomicLong(0)
    @Volatile private var applied = 0L

    /** Taken when the switch is flipped (on the caller's thread, before any waiting). */
    fun ticket(): Long = tickets.incrementAndGet()

    /** Makes the titles match the setting as it is now (read inside the lock). Returns how many changed; 0 when refused. */
    suspend fun settle(): Int {
        val n = gate.run(0) { store.exclusive { apply(store.ui().offMoments) } }
        if (n > 0) store.changed()
        return n
    }

    /**
     * Switches [m] on or off and settles, in one transaction. Returns how many titles changed, 0 when an older flip, or
     * [REFUSED] while a restore runs (nothing written: the switch shows the saved setting again).
     */
    suspend fun set(m: Moment, on: Boolean, ticket: Long = ticket()): Int {
        if (m !in MomentSwitch.SWITCHABLE) return 0
        val n = gate.run(REFUSED) {
            store.exclusive {
                if (ticket < applied) 0
                else {
                    applied = ticket
                    store.updateUi { if (m == Moment.KOBO) it.copy(kobo = on) else it }
                    apply(store.ui().offMoments)
                }
            }
        }
        if (n > 0) store.changed()
        return n
    }

    private suspend fun apply(off: Set<Moment>): Int = MomentSwitch.reconcile(store.items(), off).onEach { store.update(it) }.size

    companion object { const val REFUSED = -1 }
}

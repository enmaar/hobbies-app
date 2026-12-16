package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.RestoreEpoch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * P4-14b: the save a favourite, look or Cozy mark belongs to ([MarkFlow]). A [Token] is taken when the mark starts; the
 * mark's reward round saves it only while [still] holds: no backup restore started since (the restore generation) and
 * no hero replacement from the online profile (recovery, another phone's hero) started since ([replacing]).
 *
 * Final check F01-R: while a replacement runs there is no token at all, and the generation moves both when it starts
 * and after the new hero is published. So a mark that starts before or during a replacement (it still shows the old
 * hero) can never hold a token that is valid for the new hero; only a mark started after the new hero is published can.
 */
class MarkGuard(private val epoch: RestoreEpoch) {
    data class Token(val restore: Long, val hero: Long)

    private val gen = AtomicLong()
    private val running = AtomicInteger()

    /** The token to tie a mark to, or null while a restore or a hero replacement runs. */
    fun current(): Token? {
        val g = gen.get()
        if (running.get() > 0) return null
        val restore = epoch.current() ?: return null
        // A replacement that started (or ended) between the two reads moved the generation: no token then.
        if (gen.get() != g) return null
        return Token(restore, g)
    }

    /**
     * Runs [replace] (the hero swapped for one from the online profile, published when it returns). Marks started
     * before it are invalidated; no mark can start until it has finished.
     */
    suspend fun <R> replacing(replace: suspend () -> R): R {
        // Order matters: [running] goes up BEFORE [gen]. Once a replacement has started, [current] can never return a
        // token, and any older token stops holding ([still]).
        running.incrementAndGet(); gen.incrementAndGet()
        try { return replace() } finally { gen.incrementAndGet(); running.decrementAndGet() }
    }

    fun still(t: Token): Boolean = current() == t
}

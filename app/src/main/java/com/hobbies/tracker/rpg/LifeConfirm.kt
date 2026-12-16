package com.hobbies.tracker.rpg

/**
 * P5-09 (D218) + ChatGPT F02/F03: the owner's confirm that a companion falls, as one operation bound to the save the
 * dialog was opened on. Used by the app ([com.hobbies.tracker.ui.AppState]) and the Hobbies Test hooks alike.
 *
 * Abandon with the companion's dialog: refused at once when the save changed since the dialog opened (a restore or an
 * online hero replacement: the token no longer holds), so nothing moves. Otherwise, inside the library's edit gate (a
 * restore waits for it; an online title sync waits at most its own short timeout, which is why every step below checks
 * again), the title moves to Abandoned and then, under the progress lock with the title still Abandoned, the one fall is
 * written with the same token (checked again under the hero lock). A replacement landing between the move and the fall
 * voids only the fall: the title stays abandoned and the companion waits ([Outcome.MOVED_WAITING]; the Waiting list can
 * let it go).
 */
object LifeConfirm {
    enum class Outcome { FELL, STALE, MOVED_WAITING, NOT_ABANDONED, REFUSED, FAILED }

    interface Ports {
        /** The dialog's save still holds (no restore or online hero replacement since). */
        fun still(token: MarkGuard.Token): Boolean
        /** Runs [block] inside the library's edit gate, or returns [skip] while a restore runs. */
        suspend fun <T> gate(skip: T, block: suspend () -> T): T
        /** Moves the title to Abandoned (the usual move, with its prompt or toast). */
        suspend fun abandon(itemId: Long)
        /** Runs [block] while the title is Abandoned with no other title change in between, or null when it isn't. */
        suspend fun <T> whileAbandoned(itemId: Long, block: suspend () -> T): T?
        /** Writes the fall with [token] (checked again under the hero lock). */
        suspend fun fall(itemId: Long, token: MarkGuard.Token): RpgStore.IdentityResult
    }

    /** Abandon confirmed in the dialog that names the companion. */
    suspend fun abandon(p: Ports, itemId: Long, token: MarkGuard.Token?): Outcome {
        if (token == null || !p.still(token)) return Outcome.STALE
        return p.gate(Outcome.STALE) {
            if (!p.still(token)) return@gate Outcome.STALE
            p.abandon(itemId)
            // Verification r1: the title has moved; any fall that doesn't happen now leaves the companion waiting.
            when (val o = fallNow(p, itemId, token)) {
                Outcome.FELL, Outcome.NOT_ABANDONED -> o
                else -> Outcome.MOVED_WAITING
            }
        }
    }

    /** A waiting companion (its title was abandoned elsewhere) is let go after the owner confirmed it on the phone. */
    suspend fun letGo(p: Ports, itemId: Long, token: MarkGuard.Token?): Outcome {
        if (token == null || !p.still(token)) return Outcome.STALE
        return p.gate(Outcome.STALE) { fallNow(p, itemId, token) }
    }

    private suspend fun fallNow(p: Ports, itemId: Long, token: MarkGuard.Token): Outcome =
        p.whileAbandoned(itemId) {
            when (p.fall(itemId, token)) {
                RpgStore.IdentityResult.SAVED -> Outcome.FELL
                RpgStore.IdentityResult.BLOCKED -> Outcome.STALE
                RpgStore.IdentityResult.FAILED -> Outcome.FAILED
                else -> Outcome.REFUSED
            }
        } ?: Outcome.NOT_ABANDONED

    /** The short line the app shows for [o] (null: nothing to say). */
    fun words(o: Outcome): String? = when (o) {
        Outcome.FELL -> null
        Outcome.STALE -> "Nothing changed: the save changed while the question was open."
        Outcome.MOVED_WAITING -> "Abandoned. Its companion is waiting: you can let it go from the Waiting list."
        Outcome.NOT_ABANDONED -> "That title isn't abandoned any more."
        Outcome.REFUSED -> "That companion can't fall now."
        Outcome.FAILED -> "Couldn't save. Nothing changed."
    }
}

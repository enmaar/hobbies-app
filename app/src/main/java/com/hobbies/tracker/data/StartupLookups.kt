package com.hobbies.tracker.data

/**
 * D968: the cover look-ups that start-up does itself (new seed titles, the one-time fill of titles without a cover) get
 * one shared time budget. Each look-up is a network call, and on a slow or missing network (a name look-up that hangs is
 * covered by no socket timeout) the old loop could keep start-up busy for a minute or more. A look-up gets only the time
 * that is left: one that runs over is abandoned and writes nothing. The rest is left for the next start (titles without
 * a cover are tried again then) or for "Find info" by hand. Start-up still finishes its look-ups before the Hobbies Test
 * hooks run, so a check never races a cover write.
 */
object StartupLookups {
    /** Total time start-up may spend on cover look-ups. */
    const val BUDGET_MS = 12_000L

    /** How much time is left (ms, 0 = none). */
    fun interface Budget { fun left(): Long }

    /** A budget of [ms], started now. */
    fun budget(ms: Long = BUDGET_MS, now: () -> Long = { System.nanoTime() / 1_000_000 }): Budget {
        val end = now() + ms
        return Budget { (end - now()).coerceAtLeast(0) }
    }

    /** No limit (look-ups started by hand or in the background). */
    val NO_LIMIT = Budget { Long.MAX_VALUE }

    /**
     * Runs [lookup] for each of [ids] in order while time is left and not [stop]; each look-up is given the time left
     * (it must give up by then). Returns how many found a cover and whether some were left out because the time was up.
     */
    suspend fun <T> run(ids: List<T>, budget: Budget, stop: () -> Boolean = { false }, lookup: suspend (T, Long) -> Boolean): Result {
        var ok = 0
        for ((n, id) in ids.withIndex()) {
            if (stop()) return Result(ok, cutShort = false)
            val left = budget.left()
            if (left <= 0) return Result(ok, cutShort = true, left = ids.size - n)
            if (runCatching { lookup(id, left) }.getOrDefault(false)) ok++
        }
        return Result(ok, cutShort = false)
    }

    data class Result(val found: Int, val cutShort: Boolean, val left: Int = 0)
}

package com.hobbies.tracker.data

/**
 * D968: the cover look-ups that start-up does itself (new seed titles, the one-time fill of titles without a cover) get
 * one shared time budget. Each look-up is a network call (up to 8 s to connect and 10 s to read), so on a slow or
 * missing network the old loop could keep start-up busy for a minute or more. Once the budget is used up, the rest is
 * left for the next start (titles without a cover are tried again then) or for "Find info" by hand. Start-up still
 * finishes its look-ups before the Hobbies Test hooks run, so a check never races a cover write.
 */
object StartupLookups {
    /** Total time start-up may spend on cover look-ups. A look-up already running finishes (its own timeouts apply). */
    const val BUDGET_MS = 12_000L

    /** A clock that says whether time is left, started now. */
    fun budget(ms: Long = BUDGET_MS, now: () -> Long = { System.nanoTime() / 1_000_000 }): () -> Boolean {
        val end = now() + ms
        return { now() < end }
    }

    /** No limit (look-ups started by hand or in the background). */
    val NO_LIMIT: () -> Boolean = { true }

    /**
     * Runs [lookup] for each of [ids] in order while [timeLeft] and not [stop]. Returns how many found a cover and
     * whether some were left out because the time was up.
     */
    suspend fun <T> run(ids: List<T>, timeLeft: () -> Boolean, stop: () -> Boolean = { false }, lookup: suspend (T) -> Boolean): Result {
        var ok = 0
        for ((n, id) in ids.withIndex()) {
            if (stop()) return Result(ok, cutShort = false)
            if (!timeLeft()) return Result(ok, cutShort = true, left = ids.size - n)
            if (runCatching { lookup(id) }.getOrDefault(false)) ok++
        }
        return Result(ok, cutShort = false)
    }

    data class Result(val found: Int, val cutShort: Boolean, val left: Int = 0)
}

package com.hobbies.tracker.rpg

/**
 * P4-14b: the order of one favourite, look or Cozy mark ([RpgStore.setFavourite], [RpgStore.setCozy],
 * [RpgStore.changeClass]), kept apart from Android so a JVM test can drive every step.
 */
internal object MarkFlow {
    /**
     * @param allowed       the controls may be used now (no restore, not read-only, a set-up hero).
     * @param generation    the save the mark belongs to now ([MarkGuard.current]), or null while a restore runs.
     * @param hasMarks      the hero already carries a mark (then no new safety copy is made).
     * @param safetyCopy    writes the checked safety copy; throws when it couldn't.
     * @param progressPaused runs its block while no progress change (+1, timer, sync) can land.
     * @param round         one reward round ([RpgStore.process]) for the given restore generation; [then] is added in its
     *                      locked save. True when that save is on disk.
     * @param apply         the mark itself.
     */
    suspend fun <T : Any> run(
        allowed: () -> Boolean,
        generation: () -> T?,
        hasMarks: () -> Boolean,
        safetyCopy: suspend () -> Unit,
        progressPaused: suspend (suspend () -> Boolean) -> Boolean,
        round: suspend (expectGen: T, then: (RpgState) -> RpgState) -> Boolean,
        apply: (RpgState) -> RpgState,
        onCopyFailed: (Throwable) -> Unit = {},
    ): RpgStore.MarkResult {
        if (!allowed()) return RpgStore.MarkResult.BLOCKED
        // ChatGPT closeout F01: the whole mark belongs to the save it started on. The restore generation is taken first;
        // a restore finishing at any later step (after the safety copy, before or during the round) makes the round
        // refuse, at its start and again inside its locked save, so the mark never lands on a restored hero.
        val gen = generation() ?: return RpgStore.MarkResult.BLOCKED
        if (!hasMarks()) {
            val copy = runCatching { safetyCopy() }
            if (copy.isFailure) { runCatching { onCopyFailed(copy.exceptionOrNull()!!) }; return RpgStore.MarkResult.NO_BACKUP }
        }
        var ran = false
        // ChatGPT closeout F04: no +1 (or other progress change) can land between the round's history read and its save,
        // so every minute logged before the mark is booked at the old rate and every later one at the new rate.
        val ok = progressPaused { generation() == gen && round(gen) { st -> ran = true; apply(st) } }
        return when {
            ok && ran -> RpgStore.MarkResult.DONE
            generation() != gen -> RpgStore.MarkResult.BLOCKED
            else -> RpgStore.MarkResult.FAILED
        }
    }
}

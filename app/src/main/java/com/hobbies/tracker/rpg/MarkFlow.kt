package com.hobbies.tracker.rpg

/**
 * P4-14b: the order of one favourite, look or Cozy mark ([RpgStore.setFavourite], [RpgStore.setCozy],
 * [RpgStore.changeClass]), kept apart from Android so a JVM test can drive every step.
 */
internal object MarkFlow {
    /**
     * @param allowed       the controls may be used now (no restore, not read-only, a set-up hero).
     * @param generation    the restore generation now, or null while a restore or its recovery holds the guard.
     * @param hasMarks      the hero already carries a mark (then no new safety copy is made).
     * @param safetyCopy    writes the checked safety copy; throws when it couldn't.
     * @param progressPaused runs its block while no progress change (+1, timer, sync) can land.
     * @param round         one reward round ([RpgStore.process]) for the given restore generation; [then] is added in its
     *                      locked save. True when that save is on disk.
     * @param apply         the mark itself.
     */
    suspend fun run(
        allowed: () -> Boolean,
        generation: () -> Long?,
        hasMarks: () -> Boolean,
        safetyCopy: suspend () -> Unit,
        progressPaused: suspend (suspend () -> Boolean) -> Boolean,
        round: suspend (expectGen: Long?, then: (RpgState) -> RpgState) -> Boolean,
        apply: (RpgState) -> RpgState,
        onCopyFailed: (Throwable) -> Unit = {},
    ): RpgStore.MarkResult {
        if (!allowed()) return RpgStore.MarkResult.BLOCKED
        if (!hasMarks()) {
            val copy = runCatching { safetyCopy() }
            if (copy.isFailure) { runCatching { onCopyFailed(copy.exceptionOrNull()!!) }; return RpgStore.MarkResult.NO_BACKUP }
        }
        var ran = false
        val ok = round(null) { st -> ran = true; apply(st) }
        return if (ok && ran) RpgStore.MarkResult.DONE else RpgStore.MarkResult.FAILED
    }
}

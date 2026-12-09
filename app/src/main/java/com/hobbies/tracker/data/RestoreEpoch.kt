package com.hobbies.tracker.data

/**
 * P4-05 closeout (internal review B-F1): the restore guard's state without Android ([com.hobbies.tracker.backup.RestoreGuard]
 * keeps one). [active] turns ON before [generation] goes up, so a reader can never see the new generation with the guard
 * still off: [current] then either sees the guard on (null) or an older generation that no longer matches once the
 * restore has started. [between] is for tests only: it runs between the two writes when the guard turns on.
 */
class RestoreEpoch(private val between: () -> Unit = {}) {
    @Volatile private var on = false
    @Volatile var generation: Long = 0
        private set

    var active: Boolean
        get() = on
        set(v) {
            on = v
            if (v) { between(); generation++ }
        }

    /** The generation work may tie itself to, or null while a restore or a needed recovery runs. */
    fun current(): Long? {
        val g = generation
        return if (on || generation != g) null else g
    }
}

package com.hobbies.tracker.system

import android.app.Notification

/**
 * P7-09f (PRIV-7, D717, owner card 2026-12-18 "Follow phone setting"): what the locked phone may show. Pure rules,
 * used by [Notifier.lockSafe] and [HobbyTileService]; unit-tested in P709fLockScreenTest.
 */
object LockScreen {
    const val PUBLIC_TITLE = "Hobbies"

    /** A notification gets the neutral public version unless it already has its own rule (secret, or its own public version). */
    fun needsPublicVersion(visibility: Int, hasPublicVersion: Boolean): Boolean =
        visibility != Notification.VISIBILITY_SECRET && !hasPublicVersion

    /** The neutral lock-screen line: never a title, progress, count or time. */
    fun publicText(ongoing: Boolean): String = if (ongoing) "Running. Unlock to see it." else "Unlock to see it."

    /**
     * The quick tile's second line: the title and progress only while the phone is unlocked. Locked, it says nothing
     * about what you're on (the +1 itself still works, so a tap in the car stays one tap).
     */
    fun tileSubtitle(locked: Boolean, title: String, progress: String): String =
        if (locked) "Unlock to see the title" else "${title.take(18)} · $progress"
}

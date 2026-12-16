package com.hobbies.tracker.system

import java.time.LocalTime

/**
 * Night calm: from 21:00 until 04:00 the app makes no sounds,
 * shows no full-screen celebrations and posts no reward notifications.
 * Rewards are still saved; celebrations wait until the next time you open the app in the day.
 *
 * B03b: quiet hours are their own clock times. They end at 04:00 like the game day today, but they are not tied to it
 * ([com.hobbies.tracker.data.DayRules] does not use them, and changing one never moves the other).
 */
object QuietHours {
    const val START_HOUR = 21
    const val END_HOUR = 4

    /**
     * P6-03: Hobbies Test checks only (set by the debug test hooks, never by app code): the clock the quiet-hours rule
     * reads, so an emulator run at any time of day can check both the lively and the quiet case. Null = the real clock.
     */
    // D437 (P5-15 full run): a plain StateFlow, never a Compose state in this lazily created object. A Compose state made
    // on first use inside one snapshot and read from another crashed the app at start-up ("Reading a state that was
    // created after the snapshot was taken"). Screens observe [clockForTestFlow] with collectAsState.
    private val clockFlow = kotlinx.coroutines.flow.MutableStateFlow<LocalTime?>(null)
    val clockForTestFlow: kotlinx.coroutines.flow.StateFlow<LocalTime?> get() = clockFlow
    var clockForTest: LocalTime?
        get() = clockFlow.value
        set(value) { clockFlow.value = value }

    fun isQuiet(now: LocalTime = clockForTest ?: LocalTime.now()): Boolean = now.hour >= START_HOUR || now.hour < END_HOUR
}

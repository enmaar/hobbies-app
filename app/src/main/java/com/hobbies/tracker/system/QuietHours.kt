package com.hobbies.tracker.system

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
    var clockForTest by androidx.compose.runtime.mutableStateOf<LocalTime?>(null)

    fun isQuiet(now: LocalTime = clockForTest ?: LocalTime.now()): Boolean = now.hour >= START_HOUR || now.hour < END_HOUR
}

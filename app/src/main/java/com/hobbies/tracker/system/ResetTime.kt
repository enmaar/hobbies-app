package com.hobbies.tracker.system

import android.content.Context
import com.hobbies.tracker.data.DayRules
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** B03b: the game-day reset as the phone shows times ("04:00", or "4:00 AM" on a 12-hour phone). */
fun resetTime(c: Context): String =
    LocalTime.of(DayRules.RESET_HOUR, 0).format(DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm a"))

package com.hobbies.tracker.prayer

import com.hobbies.tracker.habit.DayPlan
import com.hobbies.tracker.habit.Window
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * P4-15 (D161): prayer as a habit. Generic: any person picks which daily prayers to track, how they are grouped (each alone,
 * or several together in a group), the method and the place. Those choices are kept only in the private box.
 * Plain Kotlin (no Android), unit-tested.
 */
object PrayerHabit {
    const val ID = "prayer"

    /** Private XP per salat (owner numbers card 2026-12-13, D161 amendment). Frozen in each claim; a later change is prospective. */
    const val XP = 8L

    /** Fixed slot keys, one per named prayer (never a position), in the order of the day. */
    val PRAYERS = listOf("fajr", "dhuhr", "asr", "maghrib", "isha")
    val LABELS = mapOf("fajr" to "Fajr", "dhuhr" to "Dhuhr", "asr" to "Asr", "maghrib" to "Maghrib", "isha" to "Isha")

    /** When each prayer's own time ends (the next time of the day; the last one at the method's midnight). */
    private const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L
    private val END = mapOf("fajr" to "sunrise", "dhuhr" to "asr", "asr" to "maghrib", "maghrib" to "isha", "isha" to "midnight")

    /** Places are kept rounded to this many degrees (a few km; under a minute of difference in the times). */
    const val PLACE_STEP = 0.05
    fun round(v: Double) = Math.round(v / PLACE_STEP) * PLACE_STEP

    /**
     * The setup chosen in the app. [groups]: the tracked prayers, in groups shown together; a group of two or more is
     * COMBINED (all its prayers open at the group's start and close at its end).
     */
    @Serializable
    data class Setup(
        val groups: List<List<String>> = PRAYERS.map { listOf(it) },
        val method: String = "MWL",
        val asrFactor: Int = 1,
        val highLat: String = "ANGLE",
        val lat: Double? = null,
        val lng: Double? = null,
        val offsets: Map<String, Int> = emptyMap(),
    ) {
        val tracked: List<String> get() = PRAYERS.filter { p -> groups.any { p in it } }
        val hasPlace get() = lat != null && lng != null
    }

    /** One version of the tracked set, valid from [from] (the settings history: a later change never rewrites a past day). */
    @Serializable
    data class TrackedFrom(val from: String, val tracked: List<String>)

    /** Everything about prayer kept in the box (one settings record). */
    @Serializable
    data class Settings(
        /** Which habit these settings belong to (the box keeps every habit's settings as the same kind of record). */
        val habit: String = ID,
        val on: Boolean = false,
        val setup: Setup = Setup(),
        val history: List<TrackedFrom> = emptyList(),
        /** A neutral "Habits" card on Home (off by default). Kept here, never in the synced UI choices. */
        val showOnHome: Boolean = false,
        /** The phone-only hero scene effect shown (an unlocked one), or null. */
        val cosmetic: String? = null,
        /** P4-15b (D166): optional reminders (off by default; an older box without them reads as off). */
        val reminders: PrayerReminders.Settings = PrayerReminders.Settings(),
    ) {
        /** The prayers tracked on [date] (from the history; empty before the first setup). */
        fun trackedOn(date: LocalDate): Set<String> =
            history.filter { !LocalDate.parse(it.from).isAfter(date) }.maxByOrNull { it.from }?.tracked?.toSet() ?: emptySet()

        /** The same settings with [s] as the setup from [today] on (the history gets a version only when the tracked set changes). */
        fun withSetup(s: Setup, today: LocalDate): Settings {
            val last = history.maxByOrNull { it.from }
            val h = if (last?.tracked == s.tracked) history
                else history.filter { it.from != today.toString() } + TrackedFrom(today.toString(), s.tracked)
            return copy(setup = s, history = h)
        }
    }

    /** A problem with a setup, or null. */
    fun problem(s: Setup): String? = when {
        s.groups.isEmpty() || s.groups.any { it.isEmpty() } -> "Choose at least one prayer."
        s.groups.flatten().any { it !in PRAYERS } -> "Unknown prayer."
        s.groups.flatten().toSet().size != s.groups.flatten().size -> "A prayer is in two groups."
        s.method !in PrayerTimes.methods.map { it.id } -> "Unknown method."
        s.asrFactor !in 1..2 -> "Unknown Asr setting."
        runCatching { PrayerTimes.HighLat.valueOf(s.highLat) }.isFailure -> "Unknown high-latitude rule."
        !s.hasPlace -> "Set your place first."
        s.lat!! !in -65.0..65.0 || s.lng!! !in -180.0..180.0 -> "This place is too close to a pole for prayer times."
        s.offsets.any { it.key !in PRAYERS + listOf("sunrise", "midnight") || it.value !in -30..30 } -> "Offsets go from -30 to +30 minutes."
        else -> null
    }

    fun times(s: Setup, date: LocalDate): PrayerTimes.Day? {
        if (problem(s) != null) return null
        return PrayerTimes.day(date, s.lat!!, s.lng!!, PrayerTimes.method(s.method), s.asrFactor, PrayerTimes.HighLat.valueOf(s.highLat), s.offsets)
    }

    /** The tracked prayers' windows on [date], in the order of the day (null when there are no times). */
    fun plan(s: Setup, date: LocalDate): DayPlan? {
        val t = times(s, date) ?: return null
        val nextFajr by lazy { times(s, date.plusDays(1))?.of("fajr") ?: (t.of("fajr") + DAY_MS) }
        val w = LinkedHashMap<String, Window>()
        for (p in s.tracked) {
            val g = s.groups.first { p in it }
            val open = if (g.size > 1) g.minOf { t.of(it) } else t.of(p)
            val close = if (g.size > 1) g.maxOf { t.of(END.getValue(it)) } else t.of(END.getValue(p))
            // Near the high-latitude limits (or with large offsets) an end can fall on or before its start: never leave an empty
            // or inverted window, keep it open until the next day's dawn (at least one hour).
            w[p] = Window(open, if (close > open) close else maxOf(nextFajr, open + HOUR_MS))
        }
        return DayPlan(date, w)
    }

    /**
     * The prayer date at [now]: the calendar date in [zone], or the day before while that day's last tracked prayer is still
     * open (a late evening group can run past civil midnight and still belongs to the evening's date).
     */
    fun prayerDate(s: Setup, now: Long, zone: ZoneId): LocalDate {
        val d = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val prev = plan(s, d.minusDays(1))?.lastClose ?: return d
        return if (now < prev) d.minusDays(1) else d
    }

    /** True when the phone's zone looks far from the saved longitude (travel): the screen suggests updating the place. */
    fun zoneLooksFar(s: Setup, now: Long, zone: ZoneId): Boolean {
        val lng = s.lng ?: return false
        val offH = zone.rules.getOffset(Instant.ofEpochMilli(now)).totalSeconds / 3600.0
        val diff = ((offH - lng / 15.0) % 24.0 + 36.0) % 24.0 - 12.0 // folded into -12..12 (date line)
        return kotlin.math.abs(diff) > 3.0
    }
}

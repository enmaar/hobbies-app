package com.hobbies.tracker.prayer

import com.hobbies.tracker.system.QuietHours
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * P4-15b (D166): optional prayer reminders, the rules. Plain Kotlin (no Android), unit-tested; the alarm and the
 * notification are in [PrayerReminderAlarms].
 *
 * Off by default. One reminder per switched-on prayer (a combined group: one at the group's start) per day, at the start of
 * that prayer's own time plus an optional delay. Never for a prayer already marked, never after its time ended, never a
 * second time, no "missed" anything (D161: no guilt, no penalty). The wording is discreet (owner card 2026-12-13, D166): it
 * never names a prayer, a time or a count.
 */
object PrayerReminders {
    /** The delay choices in minutes after the time begins. */
    val DELAYS = listOf(0, 5, 10, 15, 30)

    /** Hobbies Test (C09): background reminders run only for this long after the owner's test switch, then stop by themselves. */
    const val TEST_WINDOW_MS = 14L * 24 * 60 * 60_000L

    /** The discreet wording (D166): no prayer name, time or count anywhere in the notification. */
    const val TITLE = "A gentle reminder"
    const val TEXT = "Tap to open."

    /**
     * The reminder settings, kept in the private box inside the prayer settings record. An older box without them reads as
     * this default (off). [prayers]: the prayers whose reminder is on (a combined group is on when any of its prayers is).
     * [testUntil]: Hobbies Test only, the end of the 14-day test window (null = not switched on in Hobbies Test).
     */
    @Serializable
    data class Settings(
        val prayers: List<String> = emptyList(),
        val delayMin: Int = 0,
        val testUntil: Long? = null,
    )

    /** One reminder: the group (tracked prayers shown together) of [date], shown at [at] until its time ends at [end]. */
    data class Reminder(val date: LocalDate, val group: List<String>, val at: Long, val end: Long)

    /** True when reminders may run at [now]: tracking on, at least one tracked prayer switched on, and in Hobbies Test inside the window. */
    fun active(s: PrayerHabit.Settings, now: Long, isTest: Boolean): Boolean =
        s.on && s.reminders.prayers.any { it in s.setup.tracked } &&
            (!isTest || (s.reminders.testUntil != null && now < s.reminders.testUntil))

    /** The day's reminders in the order of the day (none without times, e.g. polar days, or with nothing switched on). */
    fun ofDate(s: PrayerHabit.Settings, date: LocalDate): List<Reminder> {
        val on = s.reminders.prayers.toSet()
        if (on.isEmpty()) return emptyList()
        val plan = PrayerHabit.plan(s.setup, date) ?: return emptyList()
        val delay = s.reminders.delayMin.coerceIn(0, DELAYS.last()) * 60_000L
        return s.setup.groups.mapNotNull { g ->
            val tracked = g.filter { it in plan.windows }
            if (tracked.isEmpty() || tracked.none { it in on }) return@mapNotNull null
            val w = plan.windows.getValue(tracked.first()) // a combined group: every prayer has the group's window
            val at = w.open + delay
            if (at >= w.close) null else Reminder(date, tracked, at, w.close)
        }.sortedBy { it.at }
    }

    private fun around(s: PrayerHabit.Settings, now: Long, zone: ZoneId): List<Reminder> {
        val d = PrayerHabit.prayerDate(s.setup, now, zone)
        return (-1L..2L).flatMap { ofDate(s, d.plusDays(it)) }.sortedBy { it.at }
    }

    /**
     * The next reminder strictly after [now] and after [shownUpTo] (the start of the last reminder shown, so a clock set back
     * never repeats it; review B F4), or null. In Hobbies Test only inside the window.
     */
    fun next(s: PrayerHabit.Settings, now: Long, zone: ZoneId, isTest: Boolean, shownUpTo: Long? = null): Reminder? {
        if (!active(s, now, isTest)) return null
        val after = maxOf(now, shownUpTo ?: Long.MIN_VALUE)
        return around(s, now, zone).firstOrNull { it.at > after && active(s, it.at, isTest) }
    }

    /**
     * The reminder to show at [now]: the latest one that has started and whose time hasn't ended, if a prayer of it is still
     * unmarked ([marked] answers per date and prayer). Null = nothing to show (and a shown one is removed).
     */
    fun due(s: PrayerHabit.Settings, now: Long, zone: ZoneId, isTest: Boolean, marked: (LocalDate, String) -> Boolean): Reminder? {
        if (!active(s, now, isTest)) return null
        val r = around(s, now, zone).lastOrNull { it.at <= now } ?: return null
        if (now >= r.end) return null
        return if (r.group.all { marked(r.date, it) }) null else r
    }

    /** Calm (rule 10): no sound or vibration during quiet hours or while driving. */
    fun silent(now: Long, zone: ZoneId, driving: Boolean): Boolean =
        driving || QuietHours.isQuiet(Instant.ofEpochMilli(now).atZone(zone).toLocalTime())

    /** A display name of a group for the settings screen only (never in a notification). */
    fun label(group: List<String>): String = group.joinToString(" and ") { PrayerHabit.LABELS[it] ?: it }

    /** [s] with the reminder of [group] switched [on]; Hobbies Test: the first switch-on opens a new 14-day window, the last switch-off closes it. */
    fun toggle(s: PrayerHabit.Settings, group: List<String>, on: Boolean, now: Long, isTest: Boolean): PrayerHabit.Settings {
        val r = s.reminders
        val windowOpen = isTest && r.testUntil != null && now < r.testUntil
        val base = if (isTest && !windowOpen) emptyList() else r.prayers
        val prayers = (if (on) base + group else base - group.toSet()).distinct().filter { it in PrayerHabit.PRAYERS }
        val anyOn = prayers.any { it in s.setup.tracked }
        val until = when {
            !isTest || !anyOn -> null
            windowOpen -> r.testUntil
            else -> now + TEST_WINDOW_MS
        }
        return s.copy(reminders = r.copy(prayers = prayers, testUntil = until))
    }

    /** The prayer switched on in the settings screen: on only while reminders can run (Hobbies Test: inside the window). */
    fun isOn(s: PrayerHabit.Settings, group: List<String>, now: Long, isTest: Boolean): Boolean =
        group.any { it in s.reminders.prayers } && (!isTest || (s.reminders.testUntil != null && now < s.reminders.testUntil))
}

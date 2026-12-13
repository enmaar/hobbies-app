package com.hobbies.tracker.prayer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.appScope
import com.hobbies.tracker.habit.HabitView
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.privatebox.PrivateBox
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.Notifier
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/**
 * P4-15b (D166): the one alarm for the next prayer reminder and the discreet notification. The alarm carries no data (no
 * prayer, date or time in its intent): when it fires the app reads the private box again and works out what is due
 * ([PrayerReminders.due]). Nothing here logs, syncs or sends; errors stay inside [PrivateBox.guarded].
 *
 * Re-armed after: app start, every habit change (settings, mark, unmark, delete; [Habits]), a private box restore or delete,
 * a reboot / app update / time or zone change ([com.hobbies.tracker.system.BootReceiver]) and after each reminder. Hobbies
 * Test (C09): nothing is scheduled unless the owner's 14-day test switch is on ([PrayerReminders.active]).
 */
object PrayerReminderAlarms {
    const val ACTION_FIRE = "com.hobbies.tracker.prayer.REMIND"
    const val ACTION_TEST = "com.hobbies.tracker.prayer.REMIND_TEST"
    private const val REQ_FIRE = 5410
    private const val REQ_TEST = 5411

    /** Hobbies Test hooks only: a virtual clock; while set, no system alarm is registered (the hooks fire by hand). */
    @Volatile var testClock: (() -> Long)? = null
    private fun clock(): Long = testClock?.invoke() ?: System.currentTimeMillis()

    /** The time of the alarm set last (null = none). Only for the Hobbies Test hooks' checks; never shown or saved. */
    @Volatile var armedAt: Long? = null
        private set

    /** Whether the last reminder shown was silent (quiet hours or driving). Only for the Hobbies Test hooks' checks. */
    @Volatile var lastSilent: Boolean? = null
        private set

    private val lock = Mutex()

    private fun marked(v: HabitView): (java.time.LocalDate, String) -> Boolean {
        val live = v.live(PrayerHabit.ID).map { it.date to it.slot }.toSet()
        return { d, p -> (d to p) in live }
    }

    private fun alarm(c: Context, action: String, req: Int, create: Boolean): PendingIntent? =
        PendingIntent.getBroadcast(c, req, Intent(c, PrayerReminderReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE))

    /** On time where Android allows exact alarms (D166); otherwise a Doze-allowed inexact alarm (can be a few minutes late). */
    fun exactAllowed(c: Context): Boolean {
        val am = c.getSystemService(AlarmManager::class.java) ?: return false
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    private fun set(c: Context, at: Long, pi: PendingIntent) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        try {
            if (exactAllowed(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancelAlarm(c: Context) {
        armedAt = null
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        alarm(c, ACTION_FIRE, REQ_FIRE, false)?.let { am.cancel(it); it.cancel() }
    }

    /** Is a system alarm registered now? (Hobbies Test hooks.) */
    fun alarmRegistered(c: Context): Boolean = alarm(c, ACTION_FIRE, REQ_FIRE, false) != null

    /**
     * Sets the alarm for the next reminder, or cancels it; removes a shown reminder whose prayer was marked, whose time
     * ended or whose switch went off. Reads the habit view as it is (callers refresh it first).
     */
    suspend fun rearm(c: Context) = lock.withLock { rearmLocked(c) }

    private fun rearmLocked(c: Context) {
        val now = clock()
        val zone = ZoneId.systemDefault()
        val v = if (PrivateBox.isOn(c)) Habits.view.value else HabitView.EMPTY
        val s = Habits.prayer(v)
        if (PrayerReminders.due(s, now, zone, BuildConfig.IS_TEST, marked(v)) == null) Notifier.cancel(c, Notifier.ID_PERSONAL)
        val n = PrayerReminders.next(s, now, zone, BuildConfig.IS_TEST)
        if (n == null) { cancelAlarm(c); return }
        armedAt = n.at
        if (testClock != null) return
        alarm(c, ACTION_FIRE, REQ_FIRE, true)?.let { set(c, n.at, it) }
    }

    /** The alarm fired: shows the due reminder (if any, and not marked), then sets the next alarm. True = a reminder was shown. */
    suspend fun fire(c: Context): Boolean = lock.withLock {
        Habits.refresh(c)
        val now = clock()
        val zone = ZoneId.systemDefault()
        val v = if (PrivateBox.isOn(c)) Habits.view.value else HabitView.EMPTY
        val r = PrayerReminders.due(Habits.prayer(v), now, zone, BuildConfig.IS_TEST, marked(v))
        var shown = false
        if (r != null && Notifier.canPost(c)) {
            val driving = runCatching { com.hobbies.tracker.ui.fx.Motion.driving(c.repo.prefs.get(), now) }.getOrDefault(false)
            val silent = PrayerReminders.silent(now, zone, driving)
            shown = Notifier.personalReminder(c, PrayerReminders.TITLE, PrayerReminders.TEXT, silent, r.end - now)
            if (shown) lastSilent = silent
        }
        rearmLocked(c)
        shown
    }

    /** Hobbies Test only: a sample reminder in [delayMs] (the phone test needn't wait for a prayer time). */
    fun testIn(c: Context, delayMs: Long = 60_000L) {
        if (!BuildConfig.IS_TEST) return
        alarm(c, ACTION_TEST, REQ_TEST, true)?.let { set(c, System.currentTimeMillis() + delayMs, it) }
    }

    /** The Hobbies Test sample reminder: the same discreet notification, shown for 10 minutes. */
    suspend fun fireTest(c: Context): Boolean {
        if (!BuildConfig.IS_TEST || !Notifier.canPost(c)) return false
        val now = System.currentTimeMillis()
        val driving = runCatching { com.hobbies.tracker.ui.fx.Motion.driving(c.repo.prefs.get(), now) }.getOrDefault(false)
        return Notifier.personalReminder(c, PrayerReminders.TITLE, PrayerReminders.TEXT, PrayerReminders.silent(now, ZoneId.systemDefault(), driving), 10 * 60_000L)
    }
}

/** The reminder alarms (not exported: only the app's own PendingIntents reach it). Every reminder reads the box again. */
class PrayerReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != PrayerReminderAlarms.ACTION_FIRE && action != PrayerReminderAlarms.ACTION_TEST) return
        val pending = goAsync()
        context.appScope.launch {
            try {
                PrivateBox.guarded(context, Unit) {
                    if (action == PrayerReminderAlarms.ACTION_FIRE) PrayerReminderAlarms.fire(context) else PrayerReminderAlarms.fireTest(context)
                    Unit
                }
            } finally { pending.finish() }
        }
    }
}

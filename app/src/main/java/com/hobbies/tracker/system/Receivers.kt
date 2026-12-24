package com.hobbies.tracker.system

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.ContextCompat
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import kotlinx.coroutines.launch

/** Runs a suspend block from a receiver without being killed halfway. */
private fun BroadcastReceiver.work(context: Context, block: suspend () -> Unit) {
    val pending = goAsync()
    context.appScope.launch {
        try { block() } finally { pending.finish() }
    }
}

class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val PLUS_ONE = "com.hobbies.tracker.PLUS_ONE"
        const val TIMER_STOP = "com.hobbies.tracker.TIMER_STOP"
        const val LOG_TIME = "com.hobbies.tracker.LOG_TIME"
        const val UNDO = "com.hobbies.tracker.UNDO"
        /** B25: "Snooze 7 days" on a release digest. */
        const val SNOOZE_RELEASE = "com.hobbies.tracker.SNOOZE_RELEASE"
        /** D984: the quiet "Still playing?" check of a running timer (alarm), and its "Still playing" button. */
        const val TIMER_NUDGE = "com.hobbies.tracker.TIMER_NUDGE"
        const val TIMER_SURE = "com.hobbies.tracker.TIMER_SURE"
        /** D984: the start of the timer an alarm or button belongs to (an older timer's is ignored). */
        const val EXTRA_START = "start"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_ITEM = "item"
        const val EXTRA_NOTIF = "notif"
        /** B04a: one id per offered session, so the button firing twice saves it once. */
        const val EXTRA_OP = "op"
        /** P4-05 closeout round 2: the release digest's title fingerprint (Releases.fingerprint). */
        const val EXTRA_KEY = "key"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PLUS_ONE -> work(context) {
                val id = intent.getLongExtra(EXTRA_ITEM, -1)
                val res = context.repo.addProgress(id, null, intent.getStringExtra(EXTRA_OP)) ?: return@work
                when (intent.getIntExtra(EXTRA_NOTIF, -1)) {
                    Notifier.ID_CAR -> Notifier.car(context, res.item, context.repo.prefs.get().listenPackage)
                    Notifier.ID_BEDTIME -> Notifier.bedtime(context, res.item)
                    Notifier.ID_DRIVE_END -> Notifier.cancel(context, Notifier.ID_DRIVE_END)
                    Notifier.ID_TIMER -> {
                        val s = context.repo.prefs.get()
                        Notifier.timer(context, res.item, s.timerStart)
                    }
                }
            }
            // D966 + D985: a forgotten timer (over 6 h, or over 4 h since the last sign of play) isn't saved from the
            // notification: it asks in the app first.
            TIMER_STOP -> work(context) {
                if (Timer.needsCheck(context)) Timer.askInNotification(context)
                else Timer.stop(context)
            }
            TIMER_NUDGE -> work(context) { Timer.nudge(context, intent.getLongExtra(EXTRA_START, -1)) }
            TIMER_SURE -> work(context) { Timer.stillPlaying(context, intent.getLongExtra(EXTRA_START, -1)) }
            LOG_TIME -> work(context) {
                val id = intent.getLongExtra(EXTRA_ITEM, -1)
                val minutes = intent.getIntExtra(EXTRA_MINUTES, 0)
                if (id > 0 && minutes > 0) context.repo.logTime(id, minutes, intent.getStringExtra(EXTRA_OP))
                Notifier.cancel(context, intent.getIntExtra(EXTRA_NOTIF, Notifier.ID_DRIVE_END))
            }
            UNDO -> work(context) { context.repo.undoLast() }
            SNOOZE_RELEASE -> work(context) {
                val id = intent.getLongExtra(EXTRA_ITEM, -1)
                // Closeout round 2 (correction 1): only the title this notification was posted for (another save's title
                // under the same number, or a notification without a fingerprint, is left alone).
                if (id > 0) ReleaseAlerts.snoozeFromNotification(context, id, intent.getStringExtra(EXTRA_KEY))
                Notifier.cancel(context, Notifier.ID_RELEASES)
            }
        }
    }
}

class BluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return
        val device: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
        val address = try { device.address } catch (_: SecurityException) { return }
        work(context) {
            val s = context.repo.prefs.get()
            if (s.carBtAddress == null || !s.carBtAddress.equals(address, ignoreCase = true)) return@work
            // Bug hunt D922: the drive always ends on disconnect, also when the car title was finished during the drive
            // (no CAR pick left); before, driveStart stayed set and "driving" kept everything calm for up to 4 hours.
            if (intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {
                Notifier.cancel(context, Notifier.ID_CAR)
                val started = s.driveStart
                context.repo.prefs.setDriveStart(0)
                com.hobbies.tracker.widget.WidgetUpdater.update(context)
                val item = context.repo.activeNow().firstOrNull { it.moment == Moment.CAR } ?: return@work
                val minutes = if (started > 0) ((System.currentTimeMillis() - started) / 60_000L).toInt().coerceIn(0, 600) else 0
                if (s.driveEndPrompt) Notifier.driveEnded(context, item, minutes)
                return@work
            }
            val item = context.repo.activeNow().firstOrNull { it.moment == Moment.CAR } ?: return@work
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    context.repo.prefs.setDriveStart(System.currentTimeMillis())
                    com.hobbies.tracker.widget.WidgetUpdater.update(context)
                    Notifier.cancel(context, Notifier.ID_DRIVE_END)
                    Notifier.car(context, item, s.listenPackage)
                    if (s.autoOpenListen && AndroidSettings.canDrawOverlays(context)) {
                        Launcher.launchIntent(context, s.listenPackage)?.let {
                            runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                    }
                }
            }
        }
    }
}

class BedtimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = work(context) {
        val s = context.repo.prefs.get()
        if (s.bedtimeEnabled) {
            val item = context.repo.activeNow().firstOrNull { it.moment == Moment.BEDTIME }
            Notifier.bedtime(context, item)
        }
        Bedtime.schedule(context)
    }
}

/**
 * After a restart or an app update, and (B03b) when the time zone or the clock is changed: every daily alarm is worked out
 * again in local time (each alarm replaces its old one, so nothing fires twice), the hero notes a new time zone from this
 * moment on (settled days never move), and the widgets show the right day.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // P7-09 S-3: only the system broadcasts it is registered for (like FitnessBootReceiver); anything else does nothing.
        if (intent.action !in ACTIONS) return
        run(context, intent)
    }

    private fun run(context: Context, intent: Intent) = work(context) {
        Midnight.schedule(context)
        // Hobbies Test has no background reminders (as at app start, HobbiesApp.onCreate).
        if (!com.hobbies.tracker.BuildConfig.IS_TEST) {
            Bedtime.schedule(context)
            WeeklyRecap.schedule(context)
            runCatching { ReleaseAlerts.reschedule(context) }
            // P7-02: the next ritual window (one alarm; nothing when no ritual is on).
            runCatching { com.hobbies.tracker.rituals.RitualEngine.reschedule(context) }
        }
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED || intent.action == Intent.ACTION_TIME_CHANGED) {
            runCatching { (context.applicationContext as com.hobbies.tracker.HobbiesApp).rpg.process() }
            com.hobbies.tracker.widget.WidgetUpdater.update(context)
        }
        // P4-15b (D166): the next prayer reminder after a reboot, an app update or a time / zone change. Safe in Hobbies Test:
        // nothing is scheduled there unless the owner's 14-day test switch is on.
        runCatching { com.hobbies.tracker.habit.Habits.refresh(context); com.hobbies.tracker.prayer.PrayerReminderAlarms.rearm(context) }
        // Bug hunt D921: a Do Not Disturb we switched on before the restart still gets ended in the morning.
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) runCatching { WindDown.afterBoot(context) }
        val s = context.repo.prefs.get()
        if (s.timerItemId > 0) context.repo.get(s.timerItemId)?.let { Notifier.timer(context, it, s.timerStart) }
        // D984: alarms don't survive a restart; the "Still playing?" check is set again (it fires at once if overdue).
        if (s.timerItemId > 0) runCatching { Timer.armNudge(context) }
    }

    companion object {
        /** The manifest's intent filter, word for word. */
        val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)
    }
}

/** Refreshes widgets just after midnight (new day, streak) and turns bedtime Do Not Disturb back off in the morning. */
class MidnightReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = work(context) {
        when (intent.action) {
            WindDown.ACTION_MORNING -> WindDown.morning(context)
            WeeklyRecap.ACTION -> WeeklyRecap.fire(context)
            ReleaseAlerts.ACTION_DIGEST -> ReleaseAlerts.fire(context)
            // P7-02: the ritual window alarm and the nudge's "Not today" button.
            com.hobbies.tracker.rituals.RitualEngine.ACTION_FIRE -> runCatching { com.hobbies.tracker.rituals.RitualEngine.fire(context) }
            // A "Not today" from an older day's nudge does nothing (review: it would quiet the wrong day).
            com.hobbies.tracker.rituals.RitualEngine.ACTION_NOT_TODAY -> intent.getStringExtra(com.hobbies.tracker.rituals.RitualEngine.EXTRA_KEY)
                ?.takeIf { com.hobbies.tracker.rituals.Rituals.KEY.matches(it) }
                ?.let { runCatching { com.hobbies.tracker.rituals.RitualEngine.notToday(context, it, forDay = intent.getStringExtra(com.hobbies.tracker.rituals.RitualEngine.EXTRA_DAY)) } }
            else -> {
                com.hobbies.tracker.widget.WidgetUpdater.update(context)
                Midnight.schedule(context)
                // P4-16 (D162 §3.2 finality tick): weeks that became final unlock their claims without waiting for a tap.
                runCatching { com.hobbies.tracker.fitness.FitnessApp.onDayChange(context) }
                // P4-15b review A F4: a daily safety net, so a failed re-arm never stops prayer reminders for long.
                runCatching { com.hobbies.tracker.habit.Habits.refresh(context); com.hobbies.tracker.prayer.PrayerReminderAlarms.rearm(context) }
                // P7-02 review: the same daily safety net for the ritual alarm (nothing in Hobbies Test, nothing with no ritual).
                runCatching { com.hobbies.tracker.rituals.RitualEngine.reschedule(context) }
            }
        }
    }
}

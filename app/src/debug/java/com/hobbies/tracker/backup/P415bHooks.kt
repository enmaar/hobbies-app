package com.hobbies.tracker.backup

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.prayer.PrayerHabit
import com.hobbies.tracker.prayer.PrayerReminderAlarms
import com.hobbies.tracker.prayer.PrayerReminders
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.Notifier
import java.time.ZoneId

/**
 * P4-15b (D166), Hobbies Test only. Prayer reminders through the real alarm code, notification and private box (switch the
 * box on with test_p412b and set up prayer with test_p415 first: a PUBLIC sample place). A virtual clock replaces waiting;
 * while it is set no system alarm is registered. KEY=value lines; never prints settings, places, times or dates.
 * Commands, comma-separated, in order:
 *   remind:<p1-p2..>   : switches those prayers' reminders on (as the screen does: Hobbies Test opens the 14-day window).
 *   off                : every reminder switch off (the kill switch).
 *   delay:<min>        : the "When" choice.
 *   clock:<slot>:<min> : the virtual clock at today's (prayer date) start of <slot>'s time + <min> minutes (may be negative).
 *   clockexpired       : the virtual clock just after the 14-day test window ended.
 *   realclock          : back to the real clock (rearm then registers a real system alarm).
 *   rearm, fire        : the app's re-arm and the alarm's work, as the receiver runs it.
 *   expect:<slot>      : ARMED_MATCH = the alarm is set for today's (or the next day's) start of <slot>'s time + delay.
 *   mark:<slot>        : marks <slot> on the virtual clock's prayer date (the hook skips the window check).
 *   driving:on|off     : the car rule (drive started now / no drive).
 *   afterchange        : what the app runs after a private box restore or delete.
 *   testreminder       : the Hobbies Test sample reminder, now.
 *   testin             : the "test reminder" button's alarm (in 10 minutes here); clear: removes a shown reminder.
 *   get                : always printed last.
 */
object P415bHooks {
    private var clockAt: Long? = null

    private fun shown(c: Context): Notification? =
        c.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull { it.id == Notifier.ID_PERSONAL }?.notification

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val zone = ZoneId.systemDefault()
        fun now() = clockAt ?: System.currentTimeMillis()
        fun setClock(at: Long?) { clockAt = at; PrayerReminderAlarms.testClock = at?.let { v -> { v } } }
        fun date() = PrayerHabit.prayerDate(Habits.prayer().setup, now(), zone)
        fun openOf(slot: String, d: java.time.LocalDate = date()) = PrayerHabit.plan(Habits.prayer().setup, d)?.windows?.get(slot)?.open
        Habits.refresh(app)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val p = cmd.split(':')
            when {
                p[0] == "remind" -> {
                    var s = Habits.prayer()
                    p.getOrNull(1).orEmpty().split('-').filter { it.isNotEmpty() }.forEach { slot ->
                        val g = s.setup.groups.firstOrNull { slot in it } ?: listOf(slot)
                        s = PrayerReminders.toggle(s, g, true, System.currentTimeMillis(), com.hobbies.tracker.BuildConfig.IS_TEST)
                    }
                    line("REMIND", Habits.savePrayer(app, s, Habits.view.value.gen).code)
                }
                cmd == "off" -> {
                    var s = Habits.prayer()
                    s.setup.groups.forEach { g -> s = PrayerReminders.toggle(s, g, false, System.currentTimeMillis(), com.hobbies.tracker.BuildConfig.IS_TEST) }
                    line("OFF", Habits.savePrayer(app, s, Habits.view.value.gen).code)
                }
                p[0] == "delay" -> {
                    val s = Habits.prayer()
                    line("DELAY", Habits.savePrayer(app, s.copy(reminders = s.reminders.copy(delayMin = p.getOrNull(1)?.toIntOrNull() ?: 0)), Habits.view.value.gen).code)
                }
                p[0] == "clock" -> {
                    setClock(null) // the prayer date of the real "now", then the virtual time on it
                    val o = openOf(p.getOrNull(1).orEmpty())
                    setClock(o?.let { it + (p.getOrNull(2)?.toLongOrNull() ?: 0L) * 60_000L })
                    line("CLOCK", o != null)
                }
                cmd == "clockexpired" -> { val u = Habits.prayer().reminders.testUntil; setClock(u?.let { it + 60_000L }); line("CLOCK", u != null) }
                cmd == "realclock" -> { setClock(null); line("CLOCK", "real") }
                cmd == "rearm" -> PrayerReminderAlarms.rearm(app)
                cmd == "fire" -> line("FIRED", PrayerReminderAlarms.fire(app))
                p[0] == "expect" -> {
                    val slot = p.getOrNull(1).orEmpty()
                    val delay = Habits.prayer().reminders.delayMin * 60_000L
                    val a = PrayerReminderAlarms.armedAt
                    line("ARMED_MATCH", a != null && (a == openOf(slot)?.plus(delay) || a == openOf(slot, date().plusDays(1))?.plus(delay)))
                }
                p[0] == "mark" -> line("MARK", Habits.markPrayer(app, date(), p.getOrNull(1).orEmpty(), zone, date(), enforce = false, now = now(), gen = Habits.view.value.gen).code)
                p[0] == "driving" -> app.repo.prefs.setDriveStart(if (p.getOrNull(1) == "on") now() else 0L) // the virtual clock (review F1)
                cmd == "afterchange" -> com.hobbies.tracker.ui.screens.afterPrivateBoxChange(app)
                cmd == "testreminder" -> line("TEST_REMINDER", PrayerReminderAlarms.fireTest(app))
                cmd == "testin" -> PrayerReminderAlarms.testIn(app, 10 * 60_000L)
                cmd == "clear" -> Notifier.cancel(app, Notifier.ID_PERSONAL)
                cmd == "get" -> {}
                else -> line("UNKNOWN", cmd)
            }
        }
        Habits.refresh(app)
        val s = Habits.prayer()
        val n = shown(app)
        line("REM_ON", s.setup.groups.any { PrayerReminders.isOn(s, it, now(), com.hobbies.tracker.BuildConfig.IS_TEST) })
        line("TEST_WINDOW", s.reminders.testUntil?.let { now() < it } == true)
        line("ARMED", PrayerReminderAlarms.armedAt != null)
        line("ALARM_REGISTERED", PrayerReminderAlarms.alarmRegistered(app))
        line("TEST_ALARM_REGISTERED", PrayerReminderAlarms.testAlarmRegistered(app))
        line("SHOWN", n != null)
        if (n != null) {
            val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            line("NEUTRAL", title == PrayerReminders.TITLE && text == PrayerReminders.TEXT)
            line("SECRET", n.visibility == Notification.VISIBILITY_SECRET)
            line("LOCAL_ONLY", (n.flags and Notification.FLAG_LOCAL_ONLY) != 0)
        }
        line("SILENT", PrayerReminderAlarms.lastSilent)
    }
}

package com.hobbies.tracker.system

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.Json
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

object Launcher {
    fun launchIntent(c: Context, pkg: String): Intent? = c.packageManager.getLaunchIntentForPackage(pkg)

    /** Opens the app, or its Play Store page if it isn't installed. */
    fun open(c: Context, pkg: String) {
        val i = launchIntent(c, pkg)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { c.startActivity(i) }.onFailure {
            runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun isInstalled(c: Context, pkg: String) = launchIntent(c, pkg) != null
}

object Timer {
    /** D966: why a timer did or didn't start. */
    enum class Start { STARTED, REFUSED, CHECK_FIRST }

    /** Starts a session timer. B18 closeout F04: refused (false) for a Someday or Abandoned title; stopping is always allowed. */
    suspend fun start(c: Context, itemId: Long): Boolean = begin(c, itemId) == Start.STARTED

    /**
     * Like [start], with the reason when it doesn't start. D966: a running timer over 6 hours is never saved by starting
     * another one (CHECK_FIRST: its question is asked first; nothing changes).
     */
    suspend fun begin(c: Context, itemId: Long): Start {
        val repo = c.repo
        val item = repo.get(itemId) ?: return Start.REFUSED
        if (item.setAside) return Start.REFUSED
        val running = repo.runningTimerMinutes()
        if (running != null && needsCheck(c)) return Start.CHECK_FIRST
        // Bug hunt D924: when the running timer can't be saved yet (a restore is running), the new timer is refused
        // instead of overwriting the old one's start, which lost that session's minutes.
        if (!mayReplace(running != null) { stop(c) }) return Start.REFUSED
        val now = System.currentTimeMillis()
        repo.prefs.setTimer(itemId, now)
        Notifier.timer(c, item, now)
        com.hobbies.tracker.data.TimerNudge.forget(c)
        armNudge(c)
        settleNote(c, now)
        return Start.STARTED
    }

    /**
     * D966 + D985: the running timer must be checked before it is saved: over 6 hours, or more than 4 hours since its
     * start / the last "Still playing" tap (the quiet note went unanswered for an hour).
     */
    suspend fun needsCheck(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        val n = c.repo.runningTimer() ?: return false
        val minutes = com.hobbies.tracker.data.TimerLength.elapsed(n.start, now)
        return com.hobbies.tracker.data.TimerLength.of(minutes) != com.hobbies.tracker.data.TimerLength.Kind.NORMAL ||
            com.hobbies.tracker.data.TimerNudge.askAtStop(n.start, com.hobbies.tracker.data.TimerNudge.sureAt(c, n.start), now)
    }

    /** D984: wakes the app (inexactly: roughly on time, later when an idle phone dozes) when the quiet note is due. */
    suspend fun armNudge(c: Context) {
        val n = c.repo.runningTimer() ?: return
        // The next quiet note, but never later than the D966 6-hour note.
        val sixHours = n.start + (com.hobbies.tracker.data.TimerLength.ASK_ABOVE_MINUTES + 1) * 60_000L
        armAt(c, n.start, minOf(com.hobbies.tracker.data.TimerNudge.dueAt(n.start, com.hobbies.tracker.data.TimerNudge.sureAt(c, n.start)), sixHours))
    }

    private fun nudgeIntent(c: Context, start: Long?, flags: Int): PendingIntent? {
        val i = Intent(c, ActionReceiver::class.java).setAction(ActionReceiver.TIMER_NUDGE)
        if (start != null) i.putExtra(ActionReceiver.EXTRA_START, start)
        return PendingIntent.getBroadcast(c, 4002, i, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun armAt(c: Context, start: Long, at: Long) {
        val pi = nudgeIntent(c, start, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        runCatching { c.getSystemService(AlarmManager::class.java).setWindow(AlarmManager.RTC_WAKEUP, maxOf(at, System.currentTimeMillis() + 60_000L), 10 * 60_000L, pi) }
    }

    /** No timer left: the nudge alarm and the "Still playing" memory go too. */
    fun forgetNudge(c: Context) {
        nudgeIntent(c, null, PendingIntent.FLAG_NO_CREATE)?.let { pi ->
            runCatching { c.getSystemService(AlarmManager::class.java).cancel(pi) }
            pi.cancel()
        }
        com.hobbies.tracker.data.TimerNudge.forget(c)
    }

    /** A note was posted for the timer that started at [start]: if that timer stopped or changed meanwhile, the note is put right. */
    private suspend fun settleNote(c: Context, start: Long) {
        val now = c.repo.runningTimer()
        if (now == null) Notifier.cancel(c, Notifier.ID_TIMER)
        else if (now.start != start) c.repo.get(now.itemId)?.let { Notifier.timer(c, it, now.start) }
    }

    /**
     * D984: the alarm fired. Only for the timer it was set for, and only when the note is really due: over 6 hours the
     * D966 "check the time" note, else the quiet "Still playing?" note (no sound, same notification), and a last wake
     * when the timer passes 6 hours so the D966 note replaces it.
     */
    suspend fun nudge(c: Context, start: Long, now: Long = System.currentTimeMillis()) {
        val n = c.repo.runningTimer() ?: return
        if (n.start != start) { armNudge(c); return }
        val sure = com.hobbies.tracker.data.TimerNudge.sureAt(c, n.start)
        val minutes = com.hobbies.tracker.data.TimerLength.elapsed(n.start, now)
        val over = com.hobbies.tracker.data.TimerLength.of(minutes) != com.hobbies.tracker.data.TimerLength.Kind.NORMAL
        // Over 6 hours the D966 note is due whatever the last tap; before that only once the quiet note is due.
        if (!over && now < com.hobbies.tracker.data.TimerNudge.dueAt(n.start, sure) - 60_000L) { armNudge(c); return }
        val item = c.repo.get(n.itemId) ?: return
        if (over) Notifier.timerCheck(c, item, n.start, minutes)
        else {
            Notifier.timerStill(c, item, n.start, minutes)
            armAt(c, n.start, n.start + (com.hobbies.tracker.data.TimerLength.ASK_ABOVE_MINUTES + 1) * 60_000L)
        }
        settleNote(c, n.start)
    }

    /**
     * D984: "Still playing" on the note: remembered for this timer, the normal note is back, the next check in 3 hours.
     * Past 6 hours a tap can't vouch for the whole time (D966): nothing is remembered and the "check the time" note stays.
     */
    suspend fun stillPlaying(c: Context, start: Long, now: Long = System.currentTimeMillis()) {
        val n = c.repo.runningTimer()
        if (n == null) { Notifier.cancel(c, Notifier.ID_TIMER); return }
        if (n.start != start) return
        val item = c.repo.get(n.itemId) ?: return
        val minutes = com.hobbies.tracker.data.TimerLength.elapsed(n.start, now)
        if (com.hobbies.tracker.data.TimerLength.of(minutes) != com.hobbies.tracker.data.TimerLength.Kind.NORMAL) { Notifier.timerCheck(c, item, n.start, minutes); settleNote(c, n.start); return }
        com.hobbies.tracker.data.TimerNudge.markSure(c, n.start, now)
        Notifier.timer(c, item, n.start)
        armNudge(c)
        settleNote(c, n.start)
    }

    /** D966: the timer note asks to check a forgotten timer in the app (from a tile, shortcut or notification). */
    suspend fun askInNotification(c: Context) {
        val s = c.repo.prefs.get()
        val minutes = c.repo.runningTimerMinutes() ?: return
        val item = c.repo.get(s.timerItemId)
        if (item != null) Notifier.timerCheck(c, item, s.timerStart, minutes) else cancel(c) // deleted title: nothing left to save it on
    }

    /** True when a new timer may start: nothing runs, or the running one was saved first ([stopRunning] not null). */
    suspend fun mayReplace(running: Boolean, stopRunning: suspend () -> Int?): Boolean = !running || stopRunning() != null

    /** Stops the running timer and saves the time. Returns minutes saved (0: nothing to save), null: not saved yet. */
    suspend fun stop(c: Context, typed: Int? = null, expected: com.hobbies.tracker.data.TimerNote? = null): Int? {
        // B04a closeout: the session is saved first and the timer cleared after; a second Stop (double tap,
        // notification + app) is recognised by its operation id and saves nothing. If the save fails or a restore
        // is running, the timer keeps running (null) so nothing is lost.
        val minutes = c.repo.stopTimer(typed, expected) ?: return null
        Notifier.cancel(c, Notifier.ID_TIMER)
        if (c.repo.runningTimer() == null) forgetNudge(c)
        return minutes
    }

    suspend fun cancel(c: Context) {
        c.repo.prefs.clearTimer()
        Notifier.cancel(c, Notifier.ID_TIMER)
        forgetNudge(c)
    }
}

object Bedtime {
    suspend fun schedule(c: Context) {
        val s = c.repo.prefs.get()
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c, 5000, Intent(c, BedtimeReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        am.cancel(pi)
        if (!s.bedtimeEnabled) return
        var next = LocalDateTime.now().withHour(s.bedtimeHour).withMinute(s.bedtimeMinute).withSecond(0).withNano(0)
        if (!next.isAfter(LocalDateTime.now().plusSeconds(30))) next = next.plusDays(1)
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        // A 5 minute window needs no special alarm permission and is battery friendly.
        am.setWindow(AlarmManager.RTC_WAKEUP, at, 5 * 60 * 1000L, pi)
    }
}

/** Older entry points, kept for callers and tests. The real work is in backup/Backups.kt (B02b). */
object Backup {
    val json = com.hobbies.tracker.backup.BackupFormat.json
    const val KEEP_DAILY = 7

    /** The file name offered when saving a backup. Hobbies Test uses its own name so it never
     *  suggests (and overwrites) the real app's backup file. */
    val suggestedName: String get() = if (com.hobbies.tracker.BuildConfig.IS_TEST) "hobbies-TEST-backup.json" else "hobbies-backup.json"

    fun encode(data: BackupData): String = com.hobbies.tracker.backup.BackupFormat.encode(data)

    /** Reads every format: v1 (items and history), v2 (+ hero) and v3 (+ settings, label and seal). */
    fun decode(text: String): BackupData = com.hobbies.tracker.backup.BackupFormat.decode(text)

    /** A safety copy of everything on the phone, before something replaces or merges data. */
    suspend fun safetyCopy(c: Context, tag: String) = com.hobbies.tracker.backup.Backups.safetyCopy(c, tag)

    /** Which files to delete: daily copies beyond the newest [KEEP_DAILY], and safety copies (per kind) beyond the newest 3. */
    internal fun pruneOld(files: List<java.io.File>): List<java.io.File> {
        val daily = files.filter { it.name.startsWith("hobbies-") && it.name.endsWith(".json") }.sortedByDescending { it.name }
        val safety = files.filter { it.name.startsWith("before-") && it.name.endsWith(".json") }
            .groupBy { it.name.substringBeforeLast('-') }
            .values.flatMap { group -> group.sortedByDescending { it.name }.drop(3) }
        return daily.drop(KEEP_DAILY) + safety
    }
}

/**
 * Once a day: a checked copy on the phone and, if a folder was chosen, a new dated file there (B02b).
 * The old single picked file is no longer overwritten. A failure is saved and shown in Settings.
 */
class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (com.hobbies.tracker.backup.RestoreGuard.active) return Result.retry()
        return if (com.hobbies.tracker.backup.Backups.backupNow(applicationContext).isSuccess) Result.success()
        else if (runAttemptCount < 2) Result.retry() else Result.success()
    }

    companion object {
        fun ensureScheduled(c: Context) {
            val req = PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("daily-backup", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/**
 * Wakes the app a minute after midnight (new calendar day) and a minute after 04:00 (new game day: streak, "today is
 * saved", quests) so the widgets show the new day (B03b). One inexact alarm, rescheduled each time; no exact-alarm
 * permission. Rescheduled too when the time zone or the clock changes ([BootReceiver]).
 */
object Midnight {
    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c, 5100, Intent(c, MidnightReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val next = com.hobbies.tracker.data.DayRules.nextRefresh(System.currentTimeMillis(), ZoneId.systemDefault())
        am.setWindow(AlarmManager.RTC, next, 10 * 60 * 1000L, pi)
    }
}

/** "Two episodes, then sleep": says goodnight after tonight's episodes and can switch on Do Not Disturb until morning. */
object WindDown {
    const val ACTION_MORNING = "com.hobbies.tracker.MORNING"

    fun isNight(now: LocalDateTime = LocalDateTime.now()) = now.hour >= 19 || now.hour < 5

    fun hasDndAccess(c: Context) = c.getSystemService(android.app.NotificationManager::class.java).isNotificationPolicyAccessGranted

    suspend fun afterEpisode(c: Context) {
        val s = c.repo.prefs.get()
        if (!s.windDown || !isNight()) return
        val tonight = c.repo.snapshotNow().bedtimeEpisodesTonight
        if (tonight != s.bedtimeEpisodes) return
        var dnd = false
        if (s.windDownDnd && hasDndAccess(c)) {
            val nm = c.getSystemService(android.app.NotificationManager::class.java)
            if (nm.currentInterruptionFilter == android.app.NotificationManager.INTERRUPTION_FILTER_ALL) {
                runCatching { nm.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY) }.onSuccess {
                    dnd = true
                    c.repo.prefs.setDndByUs(true)
                    scheduleMorning(c)
                }
            }
        }
        Notifier.goodnight(c, s.bedtimeEpisodes, dnd)
    }

    /** Bug hunt D921: Android drops alarms on a restart but keeps Do Not Disturb. True = the 07:00 morning has already
     *  passed for the night we switched DND on, so end it now; false = still that night, so set the 07:00 alarm again. */
    fun endDndNowAfterBoot(now: java.time.LocalTime): Boolean = now.hour in 7..18

    /** After a restart: a DND we switched on is ended (past 07:00) or its 07:00 alarm is set again (still night). */
    suspend fun afterBoot(c: Context, now: LocalDateTime = LocalDateTime.now()) {
        if (!c.repo.prefs.get().dndByUs) return
        if (endDndNowAfterBoot(now.toLocalTime())) morning(c) else scheduleMorning(c)
    }

    private fun scheduleMorning(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            c, 5200, Intent(c, MidnightReceiver::class.java).setAction(ACTION_MORNING),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        var at = LocalDateTime.now().withHour(7).withMinute(0).withSecond(0).withNano(0)
        if (!at.isAfter(LocalDateTime.now())) at = at.plusDays(1)
        am.setWindow(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 10 * 60 * 1000L, pi)
    }

    suspend fun morning(c: Context) {
        if (!c.repo.prefs.get().dndByUs) return
        c.repo.prefs.setDndByUs(false)
        if (hasDndAccess(c)) runCatching {
            c.getSystemService(android.app.NotificationManager::class.java).setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
        }
    }
}

/** Every Sunday at 19:00: a short recap of the week (B24: best moment, highlights, measured scrolling, the optional goal). */
object WeeklyRecap {
    const val ACTION = "com.hobbies.tracker.WEEKLY_RECAP"

    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            c, 5300, Intent(c, MidnightReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val at = com.hobbies.tracker.data.Wellbeing.nextRecapAt(LocalDateTime.now())
        am.setWindow(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 15 * 60 * 1000L, pi)
    }

    suspend fun fire(c: Context) {
        schedule(c)
        val s = c.repo.prefs.get()
        if (!s.weeklyRecap) return
        val snap = c.repo.snapshotNow()
        val week = com.hobbies.tracker.data.WeekSummary.of(snap, s)
        val zone = ZoneId.systemDefault()
        // B24 (D81): scrolling only as Android measured it (null without usage access); never estimated.
        val scroll = ScrollTime.minutesBetween(c, s.scrollApps, com.hobbies.tracker.data.Wellbeing.startOf(week.start, zone))
        // B24 (D83): how this week's kept goal went (phone-only file); no reward or penalty.
        val goal = WeekGoals.get(c).forWeek(week.start.toString())
        val goalLine = goal?.let { g -> com.hobbies.tracker.data.Wellbeing.goalResult(g, snap.logs, zone)?.let { com.hobbies.tracker.data.Wellbeing.goalLine(g, it) } }
        Notifier.weeklyRecap(c, week, scroll, goalLine, silent = QuietHours.isQuiet() || com.hobbies.tracker.ui.fx.Motion.driving(s))
    }
}

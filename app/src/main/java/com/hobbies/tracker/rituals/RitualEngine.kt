package com.hobbies.tracker.rituals

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.MidnightReceiver
import com.hobbies.tracker.system.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * P7-02 (design P7-01-02 §3, D274 A): the Android side of [Rituals]. One phone-only file (D271), one lock, one alarm.
 *
 *  - Every action first SETTLES older nudges (ignored / logged), then acts (P7-02p final review: settle before acting).
 *  - [fire] (the window alarm): decides, SAVES "nudged today" first, then posts one silent notification (C09, deferred F2).
 *    Notifications off = nothing posted; the in-app card on Home records itself only when drawn ([inAppCard]).
 *  - Driving: tried again 30 minutes later while the window is open (like B25). Quiet hours, bedtime, "one a day",
 *    "already done today" and "Not today" are re-checked when the alarm rings.
 *  - Hobbies Test has no background reminders: [fire] never posts and [reschedule] arms nothing there; the test hooks
 *    drive the same rules with their own clock.
 * Nothing here writes a title, a log, the hero or a reward (AC9): the minimum adventure counts only when really logged.
 */
object RitualEngine {
    /**
     * The screens' copy of the saved state. D580 (P5-15 DEFERRED, the QuietHours start-up crash class, D437): a plain
     * [StateFlow], never a Compose state in this lazily created object, which the real app first touches on a background
     * coroutine at start-up (`HobbiesApp`). A Compose state made there and then read by a composition whose snapshot was
     * taken earlier crashes ("Reading a state that was created after the snapshot was taken"). Screens observe
     * [stateFlow] with collectAsState.
     */
    private val flow = MutableStateFlow(Rituals.State())
    val stateFlow: StateFlow<Rituals.State> get() = flow
    var state: Rituals.State
        get() = flow.value
        set(value) { flow.value = value }
    @Volatile var posted = 0
    private val lock = Mutex()
    const val ACTION_FIRE = "com.hobbies.tracker.RITUAL_FIRE"
    const val ACTION_NOT_TODAY = "com.hobbies.tracker.RITUAL_NOT_TODAY"
    const val EXTRA_KEY = "ritual_key"
    const val EXTRA_DAY = "ritual_day"
    const val DRIVE_RETRY_MS = 30 * 60_000L

    fun store(c: Context) = RitualStore(File(c.applicationContext.filesDir, RitualStore.FILE))
    val zone: ZoneId get() = ZoneId.systemDefault()

    /** Everything the rules read, from the saved library and settings (read only). */
    suspend fun world(c: Context, now: Long = System.currentTimeMillis(), canNotify: Boolean? = null): Rituals.World {
        val app = c.applicationContext
        val snap = app.repo.snapshotNow()
        val s = app.repo.prefs.get()
        val notify = canNotify ?: Notifier.ritualsCanPost(app)
        val w = Rituals.World(now, zone, snap.items, snap.logs, com.hobbies.tracker.ui.fx.Motion.driving(s, now), s.bedtimeEnabled, s.bedtimeHour * 60 + s.bedtimeMinute, s.ui.outMoments, notify)
        return testWorld?.invoke(w) ?: w
    }

    /** Hobbies Test hooks only: replace parts of the world (sample titles, driving, notifications) for device checks. */
    @Volatile var testWorld: ((Rituals.World) -> Rituals.World)? = null
        set(v) { if (BuildConfig.IS_TEST) field = v }

    /** Reads, settles and keeps the file in step; for the Settings page and Home. */
    suspend fun load(c: Context, now: Long = System.currentTimeMillis()): Rituals.State = change(c, now) { s, _ -> s }

    /** One locked read-settle-change-write; the result is saved before anything is shown or posted. */
    private suspend fun change(c: Context, now: Long, canNotify: Boolean? = null, f: (Rituals.State, Rituals.World) -> Rituals.State): Rituals.State = lock.withLock {
        val app = c.applicationContext
        val w = world(app, now, canNotify)
        val old = withContext(Dispatchers.IO) { store(app).read() }
        val next = Rituals.trimmed(f(Rituals.settle(old, w), w), w.gameDay)
        if (next != old) withContext(Dispatchers.IO) { store(app).write(next) }
        withContext(Dispatchers.Main) { state = next }
        next
    }

    // ---------- the owner's actions ----------

    /** Makes a ritual. Returns the refusal (plain words) or null. */
    suspend fun add(c: Context, moment: Moment, days: Set<DayOfWeek>, start: Int, end: Int, label: String, now: Long = System.currentTimeMillis()): String? {
        var refusal: String? = null
        change(c, now) { s, w ->
            refusal = Rituals.refuse(moment, days, start, end, w.bedtimeOn, w.bedtimeMin)
                ?: if (s.rituals.size >= MAX_RITUALS) "That's plenty: at most $MAX_RITUALS rituals." else null
            if (refusal != null || s.rituals.any { it.moment == moment && it.days == days && it.startMin == start && it.endMin == end }) s
            else s.copy(rituals = s.rituals + Rituals.Ritual(Rituals.newKey(), moment, days, start, end, label.trim().take(80), createdDay = w.gameDay))
        }
        reschedule(c)
        return refusal
    }

    const val MAX_RITUALS = 6

    suspend fun setOn(c: Context, key: String, on: Boolean) { change(c, System.currentTimeMillis()) { s, _ -> s.copy(rituals = s.rituals.map { if (it.key == key) it.copy(on = on) else it }) }; reschedule(c) }
    suspend fun resume(c: Context, key: String) { change(c, System.currentTimeMillis()) { s, _ -> Rituals.resume(s, key) }; reschedule(c) }
    /** Review A2 (proof): the day's nudge marks stay, so removing a ritual never lifts the one-a-day limit. */
    suspend fun remove(c: Context, key: String) { change(c, System.currentTimeMillis()) { s, _ -> s.copy(rituals = s.rituals.filterNot { it.key == key }) }; reschedule(c) }

    suspend fun notToday(c: Context, key: String, now: Long = System.currentTimeMillis(), forDay: String? = null) {
        if (forDay != null && forDay != com.hobbies.tracker.data.DayRules.gameDay(now, zone).toString()) { Notifier.cancel(c, Notifier.ID_RITUAL); return }
        change(c, now) { s, w -> Rituals.notToday(s, key, w) }
        Notifier.cancel(c, Notifier.ID_RITUAL)
    }

    /** The owner opened the nudge (notification tap or the in-app card's Open). */
    suspend fun opened(c: Context, key: String, now: Long = System.currentTimeMillis()) {
        change(c, now) { s, w -> Rituals.answered(s, key, w.gameDay, Rituals.Outcome.OPENED) }
    }

    // ---------- the alarm ----------

    /** What the alarm did, for the hooks: the decision, and whether it was handed to Android. */
    data class Fired(val decision: Rituals.Decision, val posted: Boolean, val retryAt: Long?)

    /**
     * The window alarm. [post] is false in Hobbies Test (no background reminders) and in the hooks. The "nudged today"
     * mark is saved BEFORE posting, so a duplicate alarm or a crash between the two can never nudge twice.
     */
    suspend fun fire(c: Context, now: Long = System.currentTimeMillis(), post: Boolean = !BuildConfig.IS_TEST, canNotify: Boolean? = null): Fired {
        var d: Rituals.Decision = Rituals.Decision.Quiet(Rituals.Hold.NONE_MADE, null, "")
        change(c, now, canNotify) { s, w -> Rituals.decideAndMark(s, w).also { d = it.first }.second }
        val dd = d
        var shown = false
        if (dd is Rituals.Decision.Nudge && !dd.inAppOnly && post) {
            val day = com.hobbies.tracker.data.DayRules.gameDay(now, zone)
            // Wall-clock end (fix check N2: right on a daylight-saving day too).
            val end = day.atTime(java.time.LocalTime.MIN).plusMinutes(dd.ritual.endMin.toLong()).atZone(zone).toInstant().toEpochMilli()
            shown = Notifier.ritual(c, dd, day, end - now)
            // Review: Android refused it (permission or channel switched off just now): take the mark back, so the
            // day is not counted as a nudge nobody saw; Home's in-app card can still offer it.
            if (!shown) change(c, now) { s, _ -> Rituals.unmark(s, dd.ritual.key, day, now) }
        }
        if (shown) posted++
        val retry = if (dd is Rituals.Decision.Quiet && dd.hold == Rituals.Hold.DRIVING) now + DRIVE_RETRY_MS else null
        if (post) reschedule(c, now, retry, fromAlarm = true)
        return Fired(dd, shown, retry)
    }

    // ---------- the in-app card (AC8) ----------

    /**
     * Home's card: today's drawn-and-unanswered in-app nudge (the same suggestion after a restart), or a new one when
     * notifications are off and a ritual is due now. Recorded only here, when it is really drawn.
     */
    suspend fun inAppCard(c: Context, now: Long = System.currentTimeMillis(), canNotify: Boolean? = null): Rituals.Decision.Nudge? {
        // Review: Home draws this on every visit; with no ritual on (the default, D274 A) it stops at one small file read.
        if (withContext(Dispatchers.IO) { store(c.applicationContext).read() }.rituals.none { it.active }) return null
        var card: Rituals.Decision.Nudge? = null
        change(c, now, canNotify) { s, w ->
            val open = Rituals.openInApp(s, w.gameDay)
            if (open != null) {
                val r = s.rituals.firstOrNull { it.key == open.key && it.active }
                if (r != null && Rituals.step(r.moment, w.items) != null && !Rituals.doneToday(r.moment, w.logs, w.gameDay, w.zone)) {
                    card = Rituals.nudge(r, w, s).copy(inAppOnly = true)
                }
                s
            } else {
                val d = Rituals.decide(s, w)
                if (d is Rituals.Decision.Nudge && d.inAppOnly) { card = d; Rituals.markInApp(s, d, w) } else s
            }
        }
        return card
    }

    // ---------- scheduling (real app only) ----------

    private fun pending(c: Context) = PendingIntent.getBroadcast(
        c, 5500, Intent(c, MidnightReceiver::class.java).setAction(ACTION_FIRE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * The next alarm time: a drive retry, else the next window start of an active ritual (8 days ahead), else none.
     * [keepRetry] (every caller but the alarm itself): while a window is open today and nothing was nudged or skipped yet,
     * one more try 30 minutes later stays armed, so a held (driving) nudge is not lost when another change re-arms the
     * alarm (review). A spare try only re-checks the rules; it never nudges twice.
     */
    fun nextAlarm(s: Rituals.State, now: Long, retry: Long? = null, zone: ZoneId = this.zone, keepRetry: Boolean = false): Long? {
        val from = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
        val plan = Rituals.plan(s, from, 8).map { it.at.atZone(zone).toInstant().toEpochMilli() }.filter { it > now }
        // On fixed slots (window start + k × 30 min, fix check N1): repeated re-arms (each app start) give the same
        // time, so they can never push the try past the window.
        val again = if (keepRetry && retry == null) Rituals.nextSlot(s, now, zone, DRIVE_RETRY_MS) else null
        return listOfNotNull(retry, again, plan.minOrNull()).minOrNull()
    }

    /** One alarm at a time (it replaces the last one); nothing when no ritual is on (D274 A) and never in Hobbies Test. */
    suspend fun reschedule(c: Context, now: Long = System.currentTimeMillis(), retry: Long? = null, fromAlarm: Boolean = false) {
        if (BuildConfig.IS_TEST) return
        val app = c.applicationContext
        val s = withContext(Dispatchers.IO) { store(app).read() }
        val am = app.getSystemService(AlarmManager::class.java)
        val at = nextAlarm(s, now, retry, keepRetry = !fromAlarm)
        if (at == null) { am.cancel(pending(app)); return }
        // A 10-minute window needs no exact-alarm permission and is battery friendly (like the release digest).
        am.setWindow(AlarmManager.RTC_WAKEUP, at, 10 * 60_000L, pending(app))
    }

    /** Test hooks: forget the screen copy (the file is handled by the caller). */
    fun resetMemory() { state = Rituals.State(); posted = 0; testWorld = null }
}

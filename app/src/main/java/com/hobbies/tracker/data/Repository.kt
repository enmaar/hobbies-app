package com.hobbies.tracker.data

import androidx.room.withTransaction
import kotlinx.coroutines.sync.withLock

import android.content.Context
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.Metadata
import com.hobbies.tracker.system.Notifier
import com.hobbies.tracker.system.WindDown
import kotlinx.serialization.json.Json
import com.hobbies.tracker.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * [reachedEnd]: looks finished ("Did you finish it?"). B21 (D66): [caughtUp] instead when the title is still running and
 * the step reached what is out ("Caught up?"): never both.
 */
data class PlusResult(val item: Item, val reachedEnd: Boolean, val caughtUp: Boolean = false)

/** B21 (D67): the outcome of a replay request. */
sealed interface ReplayResult {
    data class Started(val item: Item) : ReplayResult
    data class Refused(val why: com.hobbies.tracker.rpg.Runs.Refusal) : ReplayResult
}

/** B17: a finished title, the title that became the new current pick in the same save (or null), and else the first of Up next. */
data class FinishResult(val finished: Item, val promoted: Item?, val suggested: Item?)

const val NOTE_MAX = 140
const val QUOTE_MAX = 280

/** P4-06: the phone's own number floor per table, kept as an extra row of sqlite_sequence (see Repository.insertItem). */
const val PHONE_FLOOR_PREFIX = "p406_phone_"

class Repository(
    private val context: Context,
    private val db: AppDatabase,
    val prefs: Prefs,
    private val scope: CoroutineScope,
) {
    private val items = db.items()
    private val logs = db.logs()

    /**
     * P7-09 PERF-13: one shared titles query for the whole app (four background collectors and the Library, Fame and
     * release screens each ran their own). Shared while anyone collects it and 5 s after; no value kept once nobody does
     * (a later collector never starts on an old list). Every collector is long-lived; one-off reads use [allItemsOnce].
     */
    val allItems: Flow<List<Item>> = items.all()
        // Like [snapshot]: a failing read is logged and started again (at most a minute apart), never ends the shared copy.
        .retryWhen { e, n ->
            if (e is kotlinx.coroutines.CancellationException) return@retryWhen false
            runCatching { com.hobbies.tracker.system.CrashLog.error(context, "titles", e) }
            kotlinx.coroutines.delay(minOf(1_000L shl n.toInt().coerceAtMost(6), 60_000L)); true
        }
        .shareIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)
    val activeItems: Flow<List<Item>> = items.active()
    val allLogs: Flow<List<LogEntry>> = logs.all()
    /** P7-09d (PERF-9): only [itemId]'s logs, for the title page (not the whole table). */
    fun logsFor(itemId: Long): Flow<List<LogEntry>> = logs.forItem(itemId)
    /** The hero's state, read when collected (the hero store is made after this repository). */
    private val heroFlow: Flow<com.hobbies.tracker.rpg.RpgState?> = kotlinx.coroutines.flow.flow {
        val app = context.applicationContext as? com.hobbies.tracker.HobbiesApp
        if (app == null) emit(null) else emitAll(app.rpg.state)
    }
    /**
     * Worked out off the main thread: the B03a freeze walk reads the whole history (and migrates an older hero once).
     * P7-09 PERF-1: ONE shared copy for the whole app. Before, every screen and widget that collected it ran its own full
     * titles + history query and history walk on every change (about a dozen at once). Shared while anyone collects it and
     * for 5 s after (a screen turn or tab switch doesn't start it again); the last value is dropped when nobody collects
     * (replay expiry 0), so a later collector never sees an old one first. Every collector is a long-lived screen or widget
     * collector; one-off reads use [snapshotNow], which always reads the database itself.
     */
    val snapshot: Flow<Snapshot> = combine(allItems, allLogs, prefs.flow, heroFlow, dayTick()) { i, l, p, h, _ -> withSavedDays(Snapshot(i, l, p.streakFreeze, p.choseHobby, PauseDays.of(p)), h, p.dayRuleAt) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
        // P7-09a review: a failing read (Room or DataStore I/O) must not end the one shared copy for the rest of the
        // process: it is logged and started again, a little later each time (at most a minute apart).
        .retryWhen { e, n ->
            if (e is kotlinx.coroutines.CancellationException) return@retryWhen false
            runCatching { com.hobbies.tracker.system.CrashLog.error(context, "snapshot", e) }
            kotlinx.coroutines.delay(minOf(1_000L shl n.toInt().coerceAtMost(6), 60_000L)); true
        }
        // Review B5: a slow collector (moment switch, release memory) never holds the newest list back from the others.
        .conflate()
        .shareIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)

    /**
     * P7-09a review (F1): a new [Snapshot] when the calendar day, the game day or the time zone changes, even with no new
     * log. Its date values ("today", streak, tonight's episodes) are worked out once per Snapshot, and the shared copy can
     * outlive midnight while a screen keeps it running; checked once a minute, emits only on a change.
     */
    private fun dayTick(): Flow<String> = kotlinx.coroutines.flow.flow {
        while (true) {
            val zone = java.time.ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            // The bedtime "tonight" count has its own 05:00 boundary (Stats.bedtimeEpisodesTonight).
            emit("${java.time.LocalDate.now(zone)}|${DayRules.gameDay(now, zone)}|${zone.id}|${java.time.LocalTime.now(zone).hour < 5}")
            kotlinx.coroutines.delay(60_000L)
        }
    }.distinctUntilChanged()

    fun item(id: Long): Flow<Item?> = items.byId(id)
    suspend fun get(id: Long) = items.get(id)
    suspend fun activeNow() = items.activeOnce()
    /**
     * [inTransaction] runs first INSIDE the read's database transaction (P5-15 ChatGPT F01-R): the reward round takes its
     * read-order tick there, so the tick order is the order of the snapshots. Room runs every write and this read as
     * serialised transactions holding the database's write lock (BEGIN IMMEDIATE in WAL mode, BEGIN EXCLUSIVE otherwise; the
     * few raw writes need the same connection), so no write lands between the tick and the read.
     */
    suspend fun snapshotNow(inTransaction: () -> Unit = {}, settings: Settings? = null): Snapshot {
        // P7-06 C1 ChatGPT closeout F02-R: a caller that already read the settings (today's row, whose change key names
        // them) passes them, so the snapshot uses exactly those, never a second read that may differ.
        val p = settings ?: prefs.get()
        val hero = runCatching { (context.applicationContext as com.hobbies.tracker.HobbiesApp).rpg.state.value }.getOrNull()
        // Final closeout C01: titles, logs and the replay operation records are read in ONE database transaction, so the
        // reward round never sees a replay's operation record without its title reset (or the other way round).
        val readAt = System.currentTimeMillis()
        val (all, history, replays) = db.withTransaction { inTransaction(); Triple(items.allOnce(), logs.allOnce(), opDao.replayOps().toSet()) }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { snapshotOf(p, all, history, replays, readAt, hero) }
    }

    /**
     * B03a: days the hero's streak freezes saved count in the streak everywhere (Home, Stats, widgets, Hero),
     * so a bought freeze really protects it. B03b: the streak also uses the hero's day clock (game days 04:00 to 04:00,
     * in the zone each moment happened), so every screen counts exactly the days the hero counts.
     * Without a hero: game days in the phone's current zone, no saved days, and the same switch-over rule as a hero
     * (from [Settings.dayRuleAt]), so the update never shrinks a streak there either.
     */
    companion object {
        /** The snapshot of these rows under exactly these settings [p] (shared by [snapshotNow] and its tests). */
        fun snapshotOf(p: Settings, all: List<Item>, history: List<LogEntry>, replays: Set<String>, readAt: Long,
                       hero: com.hobbies.tracker.rpg.RpgState?): Snapshot =
            withSavedDays(Snapshot(all, history, p.streakFreeze, p.choseHobby, PauseDays.of(p), replays = replays, readAt = readAt), hero, p.dayRuleAt)

        private fun withSavedDays(s: Snapshot, hero: com.hobbies.tracker.rpg.RpgState?, dayRuleAt: Long): Snapshot {
            if (hero?.cls == null) return s.copy(dayClock = Snapshot.herolessClock(dayRuleAt))
            // P4-14b: also the hero's Cozy days, counted like break days (D157).
            return runCatching { com.hobbies.tracker.rpg.Rpg.streakView(s, hero, s.freeze) }.getOrNull() ?: s
        }
    }

    private val undoJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private suspend fun changed() {
        WidgetUpdater.update(context)
    }

    // ---------- Progress ----------

    suspend fun plusOne(id: Long): PlusResult? = addProgress(id, null)

    private val opDao = db.ops()

    /**
     * B04b: whether progress operations go to the outbox (this phone syncs with an online profile). A small file, so it
     * is known at once, also when a widget or notification starts the app. Switched by [com.hobbies.tracker.cloud.CloudSync].
     */
    private val outboxFlag = java.io.File(context.filesDir, "cloud_outbox_on")
    fun setOutbox(on: Boolean) { if (on) runCatching { outboxFlag.writeText("1") } else outboxFlag.delete() }
    val outboxOn: Boolean get() = outboxFlag.exists()

    /** B04a: title + log in one Room transaction, one change at a time (see [ProgressOps]). B04b: with durable operation ids and the outbox. */
    private val ops = ProgressOps(object : ProgressStore {
        override suspend fun <T> transaction(block: suspend () -> T): T = db.withTransaction { block() }
        override suspend fun item(id: Long) = items.get(id)
        override suspend fun update(item: Item) = items.update(item)
        override suspend fun insertLog(log: LogEntry) = insertLogRow(log)
        override suspend fun logExists(id: Long) = logs.count(id) > 0
        override suspend fun deleteLog(id: Long) = logs.deleteById(id)
        override suspend fun log(id: Long) = logs.get(id)
        override suspend fun findOp(opId: String) = opDao.get(opId)
        override suspend fun saveOp(r: OpRecord) { opDao.insert(r) }
        override suspend fun enqueue(e: OutboxEntry) { if (outboxOn) opDao.enqueue(e) }
        override suspend fun cancelQueuedPlus(logId: Long) = opDao.cancelPlus(logId) > 0
        override suspend fun pickAndQueue(moment: Moment) = items.byMomentStatus(moment, Status.ACTIVE) + items.byMomentStatus(moment, Status.UP_NEXT)
    })

    /** B04b: the operations waiting for the online profile. */
    val outboxCount: Flow<Int> = opDao.outboxCount()

    /**
     * B02b closeout: library edits count themselves in here. A restore or recovery first stops new ones
     * ([com.hobbies.tracker.backup.RestoreGuard]) and then waits for the ones already running ([awaitEditsDone]).
     */
    val edits = com.hobbies.tracker.backup.EditGate { com.hobbies.tracker.backup.RestoreGuard.active }

    suspend fun awaitEditsDone(timeoutMs: Long = 10_000): Boolean = edits.awaitIdle(timeoutMs)

    /**
     * Adds progress. [amount] is in the item's own unit (chapters, %, hours, episodes);
     * null means the usual +1 step. Remembers the change so it can be undone for a little while.
     * A double tap returns the title unchanged; an e-book at 100% logs nothing and returns it as finished-looking.
     */
    suspend fun addProgress(id: Long, amount: Double?, opId: String? = null): PlusResult? {
        // B04b: the moment of the tap, taken before waiting for an earlier +1 to finish (its rewards can take a moment), so a
        // double tap is still recognised as one when the first tap is slow.
        val tapAt = System.currentTimeMillis()
        return edits.run(null) {
        when (val r = ops.plus(id, amount, opId, tapAt)) {
            is ProgressOps.Result.Refused -> when (r.reason) {
                // D925 review: a double tap answers like the first tap did (that one asked only if it reached the end, so
                // the second one never asks); a +1 refused at the end (e-book at 100 %) still asks.
                ProgressRules.Reason.DUPLICATE -> r.current?.let { PlusResult(it, false, CaughtUp.atLatest(it)) }
                ProgressRules.Reason.AT_END -> r.current?.let { PlusResult(it, Progress.atEnd(it) && !CaughtUp.ongoing(it), CaughtUp.atLatest(it)) }
                else -> null
            }
            is ProgressOps.Result.Done -> {
                val logId = r.logId ?: return null
                prefs.setUndo(undoJson.encodeToString(UndoData.serializer(), UndoData(r.before, logId, r.after)), Progress.short(r.after))
                // Bug hunt D923: every +1 (app, notification, tile, shortcut, widget) hides the widgets' Undo again after
                // its 12 s, not only a widget's own +1 (before, the pill stayed until some later change).
                scope.launch { kotlinx.coroutines.delay(12_500); runCatching { prefs.touchWidget() } }
                checkMilestones(r.before, r.after)
                afterLog()
                if (r.before.moment == Moment.BEDTIME) WindDown.afterEpisode(context)
                val caught = CaughtUp.reached(r.before, r.after)
                PlusResult(r.after, PlusAsk.finish(r.before, r.after, r.reachedEnd), caught)
            }
        }
    } }

    private val undoNote = object : PendingNote<UndoNote> {
        override suspend fun peek(): UndoNote? = prefs.peekUndo()?.let { (json, at) ->
            UndoNote(runCatching { undoJson.decodeFromString(UndoData.serializer(), json) }.getOrNull(), at, json)
        }
        override suspend fun clearIf(expected: UndoNote) { prefs.clearUndoIf(expected.raw, expected.at) }
    }

    /**
     * Puts the item back the way it was before the last +1, if that was in the last few minutes and nothing changed
     * the same fields since (B04a: otherwise the newer change wins and nothing is undone). Two Undo taps undo once
     * (the second finds the log gone). B04a closeout: the note is cleared only after Undo is settled, so a failed or
     * interrupted save keeps a still-valid Undo.
     */
    suspend fun undoLast(maxAgeMs: Long = 5 * 60_000L): Item? { return edits.run(null) {
        val r = ops.undoFromNote(undoNote, maxAgeMs) as? ProgressOps.Result.Done ?: return null
        changed()
        // B03a: the reward round sees the log is gone (frees the surprise slot, keeps the roll for a redo).
        rpgUpdate()
        return r.after
    } }

    suspend fun clearUndo() = prefs.setUndo(null, null)

    /** Little celebrations along the way: every 100 manga chapters, 10 game hours, a quarter of a book, a season. */
    private suspend fun checkMilestones(old: Item, new: Item) {
        val hit: Pair<String, String>? = when (new.type) {
            MediaType.MANGA -> (new.chapter / 100).takeIf { it > old.chapter / 100 && new.chapter >= 100 }?.let { "🥊" to "Chapter ${it * 100} of ${new.title}" }
            MediaType.AUDIOBOOK -> (new.chapter / 10).takeIf { it > old.chapter / 10 && new.chapter >= 10 }?.let { "🎧" to "${it * 10} chapters into ${new.title}" }
            MediaType.GAME -> (new.hoursPlayed / 10).toInt().takeIf { it > (old.hoursPlayed / 10).toInt() && new.hoursPlayed >= 10 }?.let { "⚔️" to "${it * 10} hours in ${new.title}" }
            MediaType.EBOOK -> (new.percent / 25).takeIf { it > old.percent / 25 && new.percent in 25..99 }?.let { "📚" to "${it * 25}% through ${new.title}" }
            MediaType.ANIME, MediaType.SERIES -> if (new.season > old.season) "🎬" to "Season ${old.season} of ${new.title} done" else null
        }
        hit?.let { (emoji, text) ->
            prefs.addMilestone(emoji, text)
            Notifier.milestone(context, emoji, text, new.moment, driving = com.hobbies.tracker.ui.fx.Motion.driving(prefs.get()))
        }
    }

    /**
     * Progress that came from a linked app (Steam, PlayStation, AniList, Trakt, Listen). [old] is the title as the
     * sync read it. B04a: written onto the current title in one transaction; if the same fields changed meanwhile
     * (a +1, Undo, or the same report already applied) nothing is written and the next sync reads again.
     */
    suspend fun recordSync(old: Item, new: Item, minutes: Int, units: Double) { edits.run(Unit) {
        // B21 (D67): after a replay, reports still at the old run's progress are stale (the app wasn't reset yet): ignored,
        // so they can't jump the new run ahead, log old minutes again or finish it twice. Closeout F05: a lower report
        // opens the gate only once it was really saved, and only the gate of the run it was read for.
        val app = runCatching { context.applicationContext as com.hobbies.tracker.HobbiesApp }.getOrNull()
        val rpg = app?.rpg
        var opens: Pair<Int, Double>? = null
        if (rpg != null) {
            val tr = rpg.runsOf(new.id)
            // Final closeout C01: a replay between its title reset and the new run's commit: the report waits.
            if (com.hobbies.tracker.rpg.Runs.holdsSync(tr)) return@run
            val g = tr?.syncGate
            if (tr != null && g != null) {
                val (accept, _) = com.hobbies.tracker.rpg.Runs.gate(tr, new)
                if (!accept) return@run
                opens = tr.run to g
            }
        }
        // B21 (D66): a title still running is never asked "Did you finish it?" for reaching what is out; closeout F04:
        // it is asked "Caught up?" instead (once; a repeated or stale report at the same place asks nothing).
        val ongoing = CaughtUp.ongoing(new)
        val now = System.currentTimeMillis()
        // B17 closeout F05: the question is recorded BEFORE the report is saved, so a stop in between can't lose it. If
        // the report isn't saved (refused, or the app stopped first), the question is dropped again by the next look at
        // the library (CompletionRules.askNow: the title isn't at its end / at what is out) and is never shown.
        if (!ongoing && new.status != Status.FINISHED && Progress.atEnd(new) && !Progress.atEnd(old))
            runCatching { app?.completions?.ask(new.id, now) }
        if (CaughtUp.reached(old, new)) runCatching { app?.completions?.askCaughtUp(new.id, now) }
        when (val r = ops.sync(old, new, minutes, units)) {
            is ProgressOps.Result.Refused -> Unit
            is ProgressOps.Result.Done -> {
                opens?.let { (run, gate) -> runCatching { rpg?.openGate(new.id, run, gate) } }
                if (r.logId != null) {
                    checkMilestones(r.before, r.after)
                    afterLog()
                } else changed()
                // B17: a sync never finishes a title by itself; "Yes" goes through the same finish as every other path.
                // (A title that reached its end some other way is asked about too: once, and never again after "Not yet".)
                if (!CaughtUp.ongoing(r.after) && r.after.status != Status.FINISHED && Progress.atEnd(r.after) && !Progress.atEnd(r.before))
                    runCatching { app?.completions?.ask(r.after.id, now) }
                if (CaughtUp.reached(r.before, r.after)) runCatching { app?.completions?.askCaughtUp(r.after.id, now) }
            }
        }
    } }

    /** Links an item to a title in another app, so syncing finds it even when the names differ. */
    suspend fun link(id: Long, source: String?, linkId: String?) { edits.run(Unit) {
        // Bug hunt D926: read and written inside the progress lock (like toggleFavorite), so a +1 or sync landing at the
        // same moment is never overwritten by this older copy of the title.
        ops.exclusive { items.get(id)?.let { items.update(it.copy(linkSource = source, linkId = linkId)) } } ?: return
        changed()
    } }

    suspend fun allNow() = items.allOnce()

    /**
     * Session timer finished (measured minutes): one TIMER log at the end time, and for games the hours played.
     * [opId] makes a repeated submission of the same session (a notification button firing twice) count once.
     */
    suspend fun logTime(id: Long, minutes: Int, opId: String? = null) { edits.run(Unit) {
        if (ops.timer(id, minutes, opId) is ProgressOps.Result.Done) afterLog()
    } }

    /** The running timer (which title, since when), or null when no timer runs. */
    suspend fun runningTimer(): TimerNote? = prefs.timerNote.peek()

    /** The running timer's measured minutes so far (at least 1), or null when no timer runs. */
    suspend fun runningTimerMinutes(): Int? = runningTimer()?.let { TimerLength.elapsed(it.start, System.currentTimeMillis()) }

    /**
     * Stops the running session timer and saves its minutes (B04a closeout: the timer is cleared only once the session is
     * saved, so a failed or interrupted save never loses it). Returns the minutes saved, 0 if there was nothing to save or
     * it is already saved, null if it could not be saved now (the timer keeps running).
     * D966 (owner 2026-12-24): [typed] = the minutes the owner typed for a forgotten timer; [expected] = the timer the
     * question was about (any other timer is left alone). A measured time over 24 h is never saved (null): it is asked
     * about in the app. The time is read once, so the check and the saved minutes always agree.
     */
    suspend fun stopTimer(typed: Int? = null, expected: TimerNote? = null): Int? { return edits.run(null) {
        if (typed != null && typed !in 1..ProgressRules.MAX_REPORTED_MINUTES) return null
        val peek = prefs.timerNote.peek() ?: return 0
        if (expected != null && peek != expected) return null
        val minutes = typed ?: TimerLength.elapsed(peek.start, System.currentTimeMillis())
        if (TimerLength.of(minutes) == TimerLength.Kind.TOO_LONG) return null
        // A timer that changed in between is never saved here (0 = refused, its note stays): Stop can be tapped again.
        val r = ops.stopTimer(prefs.timerNote) { n -> if (n == peek) minutes else 0 }
        when {
            r is ProgressOps.Result.Done -> { afterLog(); minutes }
            r is ProgressOps.Result.Refused && r.reason == ProgressRules.Reason.INVALID -> null
            else -> 0
        }
    } }

    /** D966: "Stop without saving" for exactly the timer that was asked about (a newer timer is never touched). */
    suspend fun discardTimer(expected: TimerNote): Boolean = edits.run(false) {
        if (prefs.timerNote.peek() != expected) return@run false
        prefs.timerNote.clearIf(expected)
        true
    }

    /** B04b: a changed progress field (a typed correction) also goes to the online profile as an operation. */
    suspend fun save(item: Item) { edits.run(Unit) {
        ops.set(item)
        changed()
    } }

    private suspend fun afterLog() {
        changed()
        checkAchievements()
        rpgUpdate()
    }

    /** Hands out RPG rewards (loot, kills, quests, level-ups) for the new progress. */
    suspend fun rpgUpdate() {
        runCatching { (context.applicationContext as com.hobbies.tracker.HobbiesApp).rpg.process() }
    }

    suspend fun checkAchievements() {
        val s = snapshotNow()
        val already = prefs.get().unlocked
        val newly = Achievements.all.filter { it.id !in already && it.unlocked(s) }
        if (newly.isNotEmpty()) {
            prefs.addUnlocked(newly.map { it.id }.toSet())
            val driving = com.hobbies.tracker.ui.fx.Motion.driving(prefs.get())
            newly.forEach { Notifier.achievement(context, it, driving) }
        }
    }

    // ---------- Status & queue ----------

    /** P4-03 (D100): the moments switched off right now (Kobo unless switched on; off when the settings can't be read). */
    suspend fun offMoments(): Set<Moment> = runCatching { prefs.get().ui.offMoments }.getOrDefault(MomentSwitch.SWITCHABLE)

    private suspend fun isOff(m: Moment) = m in offMoments()

    /** P4-03 closeout F01: the moment switch's transitions, through the edit gate and the one exclusive lock. */
    private val momentSwitch = MomentSwitchCoordinator(edits, object : MomentSwitchCoordinator.Store {
        override suspend fun <T> exclusive(block: suspend () -> T): T = ops.exclusive { block() }
        override suspend fun ui(): UiPrefs = prefs.get().ui
        override suspend fun updateUi(change: (UiPrefs) -> UiPrefs) { prefs.updateUi(change) }
        override suspend fun items(): List<Item> = items.allOnce()
        override suspend fun update(item: Item) { items.update(item) }
        override suspend fun changed() { this@Repository.changed() }
    })

    /**
     * P4-03 (D101): makes the save match the moment switch (setting read inside the lock): while a moment is off its
     * current pick and Up next are archived, while it is on its archived titles come back exactly ([MomentSwitch.reconcile]).
     * Idempotent; writes no log (so nothing is paid or taken away). Refused (0) while a backup is being restored; it runs
     * again right after. Returns how many titles changed.
     */
    suspend fun settleMomentSwitch(): Int = momentSwitch.settle()

    /** Closeout F01: taken when the switch is flipped, so the last flip wins (see [MomentSwitchCoordinator]). */
    fun momentSwitchTicket(): Long = momentSwitch.ticket()

    /**
     * P4-03 (D100): Settings › Home & moments › Kobo reading. Saves the choice (it syncs) and archives or brings back in
     * one transaction; [MomentSwitchCoordinator.REFUSED] while a restore runs (nothing saved).
     */
    suspend fun setMomentOn(m: Moment, on: Boolean, ticket: Long = momentSwitch.ticket()): Int = momentSwitch.set(m, on, ticket)

    /** Adds a title. If the moment has nothing active yet it becomes the active pick, otherwise it joins the end of the queue. */
    suspend fun add(title: String, type: MediaType, moment: Moment, meta: MetaResult? = null, someday: Boolean = false): Long { return edits.run(-1L) {
        // B04a: checking for a current pick and adding happen together, so two quick adds never make two picks.
        val id = ops.exclusive { addLocked(title, type, moment, meta, someday) }
        changed()
        return id
    } }

    private suspend fun addLocked(title: String, type: MediaType, moment: Moment, meta: MetaResult?, someday: Boolean = false): Long {
        // P4-03 (D102): while the moment is switched off a new title waits on Someday (never pick or Up next).
        @Suppress("NAME_SHADOWING") val someday = someday || isOff(moment)
        // B18: a Someday title goes to the wishlist, never to Up next and never becomes the current pick.
        val hasActive = someday || items.byMomentStatus(moment, Status.ACTIVE).isNotEmpty()
        val queue = items.byMomentStatus(moment, Status.UP_NEXT)
        val base = Item(
            title = title.trim(),
            type = type,
            moment = moment,
            status = if (someday) Status.ON_HOLD else if (hasActive) Status.UP_NEXT else Status.ACTIVE,
            shelf = if (someday) Shelf.SOMEDAY else null,
            queueOrder = (queue.maxOfOrNull { it.queueOrder } ?: 0) + 1,
            startedAt = if (hasActive) null else System.currentTimeMillis(),
            chapter = if (type == MediaType.AUDIOBOOK || type == MediaType.MANGA) 0 else 0,
            episode = 0,
        )
        return insertItem(meta?.let { applyMeta(base, it) } ?: base)
    }

    /** B19: the outcome of a Quick Add. */
    sealed class QuickResult {
        data class Added(val ids: List<Long>) : QuickResult()
        /**
         * The duplicates of [title] are not exactly the ones the person confirmed (one was added or synced meanwhile, or
         * removed), or it repeats another title of the same save without confirmation: nothing was saved (B19 F02).
         */
        data class NewDuplicate(val title: String) : QuickResult()
        /** A backup is being restored: nothing was saved. */
        object Busy : QuickResult()
    }

    /**
     * B19: saves the titles confirmed in Quick Add, all in ONE locked transaction (all or nothing). Right before writing,
     * every title is checked again against the whole library and against the other titles of this save
     * ([QuickAddRules.saveProblem], closeout F02): its duplicates must be exactly the ones the person confirmed with
     * "Add anyway", so a duplicate is never made silently, and no title is skipped or saved partly. The widget refresh
     * after the commit can't turn a saved result into an error (F04).
     * Uses the same rules as every add ([QuickAddRules.place]); no existing title's progress, history or info changes,
     * except that "Now" moves the old current pick to the top of Up next (as "Make current").
     */
    suspend fun quickAdd(saves: List<QuickAddRules.Save>): QuickResult { return edits.run(QuickResult.Busy) {
        if (saves.isEmpty()) return QuickResult.Added(emptyList())
        val result = ops.exclusive<QuickResult> {
            val all = items.allOnce()
            QuickAddRules.saveProblem(all, saves)?.let { return@exclusive QuickResult.NewDuplicate(it) }
            val ids = mutableListOf<Long>()
            val off = offMoments()
            for (s0 in saves) {
                // P4-03 (D102): a title for a switched-off moment goes to Someday instead of Now / Up next.
                val s = if (s0.moment in off && s0.dest != QuickDest.SOMEDAY) s0.copy(dest = QuickDest.SOMEDAY) else s0
                val inMoment = Status.entries.flatMap { items.byMomentStatus(s.moment, it) }
                val base = Item(title = s.title.trim().take(200), type = s.type, moment = s.moment)
                val (new, demoted) = QuickAddRules.place(inMoment, s.meta?.let { applyMeta(base, it, keepTitle = true) } ?: base, s.dest, System.currentTimeMillis())
                demoted.forEach { items.update(it) }
                ids += insertItem(new)
            }
            QuickResult.Added(ids)
        }
        if (result is QuickResult.Added && result.ids.isNotEmpty()) runCatching { changed() }
        return result
    } }

    // ---------- P7-08: history import (D351, D353, D720-D724) ----------

    sealed class ImportResult {
        data class Done(val importId: String, val ids: List<Long>, val copy: String) : ImportResult()
        /** The library changed since the preview (a +1, a sync, an edit): nothing was written; preview again. */
        object Stale : ImportResult()
        /** A restore is running: nothing was written. */
        object Busy : ImportResult()
        /** Nothing ticked: nothing written. */
        object Empty : ImportResult()
        /** The safety copy (or the write) failed: nothing was written. */
        data class Failed(val why: String) : ImportResult()
    }

    /**
     * Writes the confirmed import (D353): the titles of [picks] of [plan] ([com.hobbies.tracker.importx.ImportCommit]), all
     * or none, as dormant history that pays nothing ([com.hobbies.tracker.importx.Imports]). First a checked safety copy
     * (required: without it nothing is written); then, inside the edit gate and the one exclusive lock, the library is read
     * again and must still be the one the preview was made from (titles and logs only, M5); then one Room transaction
     * gives every title its phone number (floors only rise, R5) and inserts them. A crash leaves the old library or the
     * whole import. Nothing is written to the hero: an import changes no reward, so a reward round running at the same
     * time reads the same result either way (D722). The new titles go online by the normal sync, each with its marker.
     */
    suspend fun importHistory(plan: com.hobbies.tracker.importx.ImportPlan, picks: Set<Int>, now: Long = System.currentTimeMillis(), importId: String = Ids.minted("imp")): ImportResult {
        if (picks.isEmpty()) return ImportResult.Empty
        // ChatGPT F04: the safety copy is of this save; a restore after it (or one still running) makes the write stale.
        val gen = com.hobbies.tracker.backup.RestoreGuard.generation
        if (com.hobbies.tracker.backup.RestoreGuard.active) return ImportResult.Busy
        val copy = runCatching { com.hobbies.tracker.backup.Backups.safetyCopy(context, "history-import") }.getOrElse {
            return ImportResult.Failed(com.hobbies.tracker.system.Redact.text(it.message ?: "the safety copy failed"))
        }
        return edits.run<ImportResult>(ImportResult.Busy) {
            val out = ops.exclusive<ImportResult> {
                if (!sameSave(gen)) return@exclusive ImportResult.Stale
                val titles = com.hobbies.tracker.importx.ImportCommit.titles(plan, picks, importId, now)
                runCatching {
                    db.withTransaction {
                        val fp = com.hobbies.tracker.importx.ImportPlan.fingerprint(items.allOnce(), logs.allOnce())
                        if (fp != plan.fingerprint) return@withTransaction null
                        titles.map { t -> items.insert(t.copy(id = newPhoneId("items"))) }
                    }
                }.fold({ ids -> if (ids == null) ImportResult.Stale else ImportResult.Done(importId, ids, copy) },
                    { ImportResult.Failed(com.hobbies.tracker.system.Redact.text(it.message ?: "the write failed")) })
            }
            if (out is ImportResult.Done) runCatching { changed() }
            out
        }
    }

    /** What [undoImport] did: the titles removed, and the ones kept because they were used or changed since the import. */
    sealed class UndoImportResult {
        data class Done(val removed: Int, val kept: List<String>) : UndoImportResult()
        object Busy : UndoImportResult()
        /** A backup was restored since the safety copy (or is being restored): nothing was changed. */
        object Stale : UndoImportResult()
        data class Failed(val why: String) : UndoImportResult()
    }

    /**
     * Undo of one import (D353): a checked safety copy, then in one Room transaction the titles of [importId] that are still
     * dormant and untouched ([com.hobbies.tracker.importx.Imports.untouched]: no log, owner-editable fields as imported) are
     * deleted. Used or edited titles stay (listed). They had no logs, run records or rewards, so nothing is left behind and
     * nothing is paid or taken away. Deletes go online by the normal sync.
     */
    suspend fun undoImport(importId: String): UndoImportResult {
        val gen = com.hobbies.tracker.backup.RestoreGuard.generation
        if (com.hobbies.tracker.backup.RestoreGuard.active) return UndoImportResult.Busy
        val copy = runCatching { com.hobbies.tracker.backup.Backups.safetyCopy(context, "history-undo") }
        if (copy.isFailure) return UndoImportResult.Failed(com.hobbies.tracker.system.Redact.text(copy.exceptionOrNull()?.message ?: "the safety copy failed"))
        return edits.run<UndoImportResult>(UndoImportResult.Busy) {
            val out = ops.exclusive<UndoImportResult> {
                // ChatGPT F04: the safety copy must be of the save this changes: a restore since then = nothing changed.
                if (!sameSave(gen)) return@exclusive UndoImportResult.Stale
                runCatching {
                    db.withTransaction {
                        val mine = items.allOnce().filter { it.importId == importId }
                        val byItem = logs.allOnce().groupBy { it.itemId }
                        val (gone, kept) = mine.partition { com.hobbies.tracker.importx.Imports.untouched(it, byItem[it.id].orEmpty()) }
                        gone.forEach { i -> opDao.clearOutboxFor(i.id); items.delete(i) }
                        UndoImportResult.Done(gone.size, kept.map { it.title }.sorted())
                    }
                }.getOrElse { UndoImportResult.Failed(com.hobbies.tracker.system.Redact.text(it.message ?: "the undo failed")) }
            }
            if (out is UndoImportResult.Done && out.removed > 0) runCatching { changed() }
            out
        }
    }

    /** ChatGPT F04: still the save a safety copy was made of (no restore since [gen], none running). */
    private fun sameSave(gen: Long) = com.hobbies.tracker.backup.RestoreGuard.generation == gen && !com.hobbies.tracker.backup.RestoreGuard.active

    /** Adds many titles at once and fills in their covers in the background. */
    suspend fun addMany(titles: List<String>, type: MediaType, moment: Moment, someday: Boolean = false): Int {
        val clean = titles.map { it.trim().trimStart('-', '•', '*', ' ').trim() }.filter { it.isNotEmpty() }.distinct()
        val ids = clean.map { add(it, type, moment, someday = someday) }
        scope.launch {
            ids.forEach { id -> runCatching { enrich(id) } }
            changed()
        }
        return ids.size
    }

    /** Looks up the clear match online and fills cover and info, keeping the user's progress. */
    /**
     * Looks up the clear match online and fills cover and info, keeping the user's progress. D968: with [withinMs] the
     * network part gets only that long; a look-up that runs over is abandoned (it may finish in the background, but its
     * answer is dropped, so nothing is written after the time is up).
     */
    suspend fun enrich(id: Long, withinMs: Long = Long.MAX_VALUE): Boolean {
        val i = items.get(id) ?: return false
        val gen = com.hobbies.tracker.backup.RestoreGuard.generation
        val full = if (withinMs == Long.MAX_VALUE) lookUp(i)
            else kotlinx.coroutines.withTimeoutOrNull(withinMs) { scope.async(kotlinx.coroutines.Dispatchers.IO) { lookUp(i) }.await() }
        return full != null && applyLookup(i, gen, full)
    }

    /** The clear match for [i] with its details, or null. */
    private suspend fun lookUp(i: Item): MetaResult? {
        val results = Metadata.search(i.title, i.type, prefs.secrets.get().rawgKey)
        // P4-04 (D112, DEF-22): only a clear match fills in cover and info by itself; several possible titles = nothing
        // filled (the title page's "Find info" lets the person choose).
        val best = QuickAddRules.clearMatch(i.title, results) ?: return null
        return Metadata.details(best)
    }

    suspend fun attachMeta(id: Long, meta: MetaResult) {
        val i = items.get(id) ?: return
        val gen = com.hobbies.tracker.backup.RestoreGuard.generation
        val full = Metadata.details(meta)
        if (applyLookup(i, gen, full)) changed()
    }

    /**
     * Writes the result of a cover/info lookup that was started for [before] (read when the lookup began, restore
     * generation [gen]). The title is read again right before writing (the lookup can take a while, B02b closeout), and
     * B04b closeout: nothing is written if a restore happened meanwhile or the title under this id is now another one
     * (a lookup for the old save must never land on a restored title that happens to have the same id). See [MetaGuard].
     */
    // P4-04 closeout: never renames a saved title or replaces a number already saved ([MetaGuard.merge]).
    suspend fun applyLookup(before: Item, gen: Long, full: MetaResult): Boolean = edits.run(false) {
        val cur = items.get(before.id) ?: return false
        if (!MetaGuard.stillFor(before, cur, gen, com.hobbies.tracker.backup.RestoreGuard.generation)) return false
        items.update(MetaGuard.merge(cur, full))
        true
    }

    /** D968: [budget] is start-up's shared look-up budget ([StartupLookups]); cut short = tried again at the next start. */
    suspend fun enrichPrefillOnce(budget: StartupLookups.Budget = StartupLookups.NO_LIMIT) {
        if (prefs.get().enrichedPrefill) return
        // B04b closeout: the list is from this moment's save; if a backup is restored meanwhile, the rest is left for the
        // next start (it would be the old save's list).
        val gen = com.hobbies.tracker.backup.RestoreGuard.generation
        // D968 review: a random order each start, so titles that never match can't use up the budget ahead of the others
        // every time (titles that got a cover drop out of the list).
        val r = StartupLookups.run(items.allOnce().filter { it.coverUrl == null }.map { it.id }.shuffled(), budget,
            stop = { com.hobbies.tracker.backup.RestoreGuard.generation != gen || com.hobbies.tracker.backup.RestoreGuard.active }) { id, left -> enrich(id, left) }
        if (r.found > 0 && !r.cutShort) prefs.setEnriched()
        changed()
    }

    /** Adds the user's lists once (see [Seed]) and fetches covers in the background. */
    suspend fun seedOnce(budget: StartupLookups.Budget = StartupLookups.NO_LIMIT) {
        if (prefs.get().seedVersion >= Seed.VERSION) return
        if (com.hobbies.tracker.backup.RestoreGuard.active) return // tried again at the next start
        // DEFERRED (P7-09): the writes run inside the edit gate, so a restore that starts meanwhile waits for them (or they
        // are skipped and tried again at the next start); the guard check above alone could race a restore.
        val added = edits.run(emptyList<Long>()) { seedLocked() }
        // D968: within start-up's look-up budget. A new title left without a cover is tried by enrichPrefillOnce on a phone
        // whose one-time fill isn't done yet (a first install), otherwise by "Find info" (DEFERRED: retry after a seed bump).
        StartupLookups.run(added, budget) { id, left -> enrich(id, left) }
        if (added.isNotEmpty()) changed()
    }

    private suspend fun seedLocked(): List<Long> {
        if (prefs.get().seedVersion >= Seed.VERSION) return emptyList()
        fun norm(t: String) = t.lowercase().filter { it.isLetterOrDigit() }
        // Version 1 put the Kobo books in the car queue: move them to Kobo reading.
        val kobo = Seed.entries.filter { it.moment == Moment.KOBO }
        val koboTitles = kobo.associateBy { norm(it.title) }
        items.allOnce().filter { it.moment == Moment.CAR && it.status == Status.UP_NEXT && norm(it.title) in koboTitles }.forEach { old ->
            items.delete(old)
        }
        val existing = items.allOnce().map { norm(it.title) }.toMutableSet()
        val added = mutableListOf<Long>()
        for (e in Seed.entries) {
            if (norm(e.title) in existing) continue
            existing += norm(e.title)
            val queue = items.byMomentStatus(e.moment, Status.UP_NEXT)
            val hasActive = items.byMomentStatus(e.moment, Status.ACTIVE).isNotEmpty()
            val left = e.hoursToGo?.let { it * 60 }
            val total = if (left != null && e.percentRead != null && e.percentRead < 100)
                (left / (1 - e.percentRead / 100.0)).toInt() else null
            added += insertItem(
                Item(
                    title = e.title, type = e.type, moment = e.moment, creator = e.creator,
                    status = if (hasActive) Status.UP_NEXT else Status.ACTIVE,
                    queueOrder = (queue.maxOfOrNull { it.queueOrder } ?: 0) + 1,
                    minutesLeft = left, totalMinutes = total, percent = e.percentRead ?: 0, chapter = e.chapter,
                )
            )
        }
        for ((title, ch) in Seed.chapterFixes) {
            items.allOnce().firstOrNull { norm(it.title) == norm(title) && it.chapter < ch }?.let { items.update(it.copy(chapter = ch)) }
        }
        prefs.setSeedVersion(Seed.VERSION)
        changed()
        return added
    }


    /** Info for a title being ADDED (nothing saved yet to protect). Saved titles go through [MetaGuard.merge]. */
    private fun applyMeta(i: Item, m: MetaResult, keepTitle: Boolean = false) = i.copy(
        title = if (keepTitle) i.title else m.title,
        coverUrl = m.coverUrl ?: i.coverUrl,
        bannerUrl = m.bannerUrl ?: i.bannerUrl,
        description = m.description ?: i.description,
        creator = m.creator ?: i.creator,
        year = m.year ?: i.year,
        source = m.source,
        externalId = m.externalId,
        totalChapters = m.totalChapters ?: i.totalChapters,
        seasonEpisodes = m.seasonEpisodes?.joinToString(",") ?: i.seasonEpisodes,
        episodeMinutes = m.episodeMinutes ?: i.episodeMinutes,
    )

    /** B04a: the old pick moves to Up next and this one becomes the pick in one transaction (never two picks). */
    suspend fun makeActive(id: Long) { edits.run(Unit) {
        val off = offMoments()
        val done = ops.exclusive {
            val i = items.get(id) ?: return@exclusive false
            if (i.moment in off) return@exclusive false // P4-03 (D102): a switched-off moment gets no current pick
            val current = items.byMomentStatus(i.moment, Status.ACTIVE)
            val queue = items.byMomentStatus(i.moment, Status.UP_NEXT)
            val front = (queue.minOfOrNull { it.queueOrder } ?: 0) - 1
            current.filter { it.id != id }.forEach { items.update(it.copy(status = Status.UP_NEXT, queueOrder = front)) }
            items.update(i.copy(status = Status.ACTIVE, shelf = if (i.shelf != null) "" else null, startedAt = i.startedAt ?: System.currentTimeMillis(), finishedAt = null))
            true
        }
        if (done) changed()
    } }

    /**
     * B17: the one completion path on the phone (Detail, "looks finished" after a +1 or a linked app, every screen).
     * Title, FINISH log and (outside Bedtime, D34 rev. B17) the next Up next title as the new current pick are saved in ONE
     * transaction ([ProgressOps.finish]); nothing is opened or played. [at]: when it was really finished (default now).
     * Finishing an already finished title does nothing and returns null. The Boss defeated recap is derived afterwards
     * from the library ([CompletionInbox]), the same way for finishes made on the web or in Claude.
     */
    suspend fun finish(id: Long, at: Long? = null): FinishResult? { return edits.run(null) {
        // P4-03 closeout F06: finishing a title of a switched-off moment never makes a new current pick (a pick that is
        // still settling, or one an older client wrote); the moment switch archives anything left over.
        // Final F06-R: the switch is read INSIDE the finish lock + transaction. The switch is only written under that same
        // lock (MomentSwitchCoordinator via ops.exclusive, and the cloud sync via withProgressPaused), so a toggle lands
        // either wholly before this decision or wholly after it (and then settles the result). No second lock is taken.
        var off: Set<Moment> = MomentSwitch.SWITCHABLE
        val r = ops.finish(id, at) { m -> off = offMoments(); ProgressRules.phonePromotesOnFinish(m) && m !in off } as? ProgressOps.Result.Done ?: return null
        // The recap is queued before the reward round runs, so the round can hand its boss rewards to that recap.
        runCatching { (context.applicationContext as com.hobbies.tracker.HobbiesApp).completions.reconcile(items.allOnce()) }
        afterLog()
        val suggested = if (r.next == null && r.before.moment !in off && !isOff(r.before.moment)) suggestNext(r.before.moment) else null
        return FinishResult(r.after, r.next, suggested)
    } }

    /**
     * B17: after a Bedtime title's recap (the next day), the first Up next show becomes the current pick, if the moment
     * has none yet. Never opens or plays anything. Returns the new pick, or null.
     */
    suspend fun promoteNext(moment: Moment, restoreGen: Long? = null): Item? { return edits.run(null) {
        // Final closeout C02: from a recap, only on the save the recap was shown on (no restore since).
        if (restoreGen != null && restoreGen != com.hobbies.tracker.backup.RestoreGuard.generation) return null
        if (isOff(moment)) return null // P4-03 (D102)
        val next = ops.exclusive {
            val all = items.byMomentStatus(moment, Status.ACTIVE) + items.byMomentStatus(moment, Status.UP_NEXT)
            ProgressRules.promoteAfterRecap(all, moment, System.currentTimeMillis())?.also { items.update(it) }
        }
        if (next != null) changed()
        return next
    } }

    /** Pauses the current pick without losing it. Returns the suggested next pick. */
    suspend fun putOnHold(id: Long): Item? { return edits.run(null) {
        // B18: "Put on hold" = Paused (never Someday or Abandoned, even if an old shelf value is left over).
        // Bug hunt D926: read and written inside the progress lock, so a +1 landing at the same moment isn't undone.
        val i = ops.exclusive { items.get(id)?.also { items.update(it.copy(status = Status.ON_HOLD, shelf = if (it.shelf != null) "" else null)) } } ?: return null
        changed()
        return suggestNext(i.moment)
    } }

    /**
     * B18: moves a title to another place of its moment (Now, Up next, Someday, Paused, Abandoned) in one locked step:
     * still one current pick per moment, nothing launched, progress and history untouched. Finishing goes through
     * [finish]. Returns the suggested next pick when the current pick left (as [putOnHold]), else null.
     */
    suspend fun moveTo(id: Long, to: Place, top: Boolean = false): Item? { return edits.run(null) {
        val ui = runCatching { prefs.get().ui }.getOrDefault(UiPrefs())
        val moved = ops.exclusive {
            val i = items.get(id) ?: return@exclusive null
            // P4-03 (D102): no pick or Up next in a switched-off moment, and nothing is archived by hand.
            if (MomentSwitch.refuses(i.moment, ui, to)) return@exclusive null
            val all = Status.entries.flatMap { items.byMomentStatus(i.moment, it) }
            val changes = PlaceRules.move(all, id, to, System.currentTimeMillis(), top)
            changes.forEach { items.update(it) }
            if (changes.isEmpty()) null else i
        } ?: return null
        changed()
        return if (moved.status == Status.ACTIVE && to != Place.NOW) suggestNext(moved.moment) else null
    } }

    /**
     * Fresh-eyes idea 8 (D982): "Swap" on the "Still into it?" question. [newId] (the first Up next title) becomes the
     * pick and [oldId] goes to the end of Up next, in one locked step ([QuietTitles.swap]). False when nothing changed
     * (the titles moved meanwhile, or the moment is switched off).
     */
    suspend fun swapPick(oldId: Long, newId: Long): Boolean { return edits.run(false) {
        val off = offMoments()
        val done = ops.exclusive {
            val old = items.get(oldId) ?: return@exclusive false
            if (old.moment in off) return@exclusive false
            val all = Status.entries.flatMap { items.byMomentStatus(old.moment, it) }
            val changes = QuietTitles.swap(all, oldId, newId, System.currentTimeMillis())
            changes.forEach { items.update(it) }
            changes.isNotEmpty()
        }
        if (done) changed()
        return done
    } }

    /**
     * P5-09+10 ChatGPT F02/F03: runs [block] while title [id] is Abandoned, inside the edit gate and the progress lock, so
     * no other title change (a resume, a sync write) lands between the check and [block]'s save; null when it isn't
     * Abandoned (or a restore runs).
     */
    suspend fun <T> whileAbandoned(id: Long, block: suspend () -> T): T? = edits.run(null) {
        ops.exclusive { if (items.get(id)?.place == Place.ABANDONED) block() else null }
    }

    /** B18: the Up next queue of [moment] in the order of [ids] (a drag in the Library). */
    suspend fun reorderQueue(moment: Moment, ids: List<Long>) { edits.run(Unit) {
        val changes = ops.exclusive { PlaceRules.reorder(items.byMomentStatus(moment, Status.UP_NEXT), ids).onEach { items.update(it) } }
        if (changes.isNotEmpty()) changed()
    } }

    /** B18: favourite on or off. Never changes anything else. */
    /**
     * B20 (D63): set a title's length (a confirmed look-up, a typed length, or clearing your own). Read and written inside
     * the progress lock and transaction, so a +1 or finish landing at the same time is never overwritten. Lengths never
     * change rewards directly: the boss keeps its HP and only spreads what is left over the new length (D64).
     */
    suspend fun setLength(id: Long, change: (Item) -> Item) { edits.run(Unit) {
        ops.exclusive { items.get(id)?.let { items.update(change(it)) } } ?: return
        changed()
        rpgUpdate()
    } }

    /** B20: the keys for length look-ups (all optional, from the secrets store). */
    suspend fun lengthKeys(): com.hobbies.tracker.net.Lengths.Keys = runCatching {
        prefs.secrets.get().let { com.hobbies.tracker.net.Lengths.Keys(it.rawgKey, it.igdbId, it.igdbSecret) }
    }.getOrDefault(com.hobbies.tracker.net.Lengths.Keys())

    /**
     * B22 (D74): toggles one tag on a title (adds it, or removes it when it is there). Read and written inside the progress
     * lock like [toggleFavorite], so a +1 or a move landing at the same time is never overwritten. Never touches rewards.
     */
    suspend fun toggleTag(id: Long, tag: String) { edits.run(Unit) {
        ops.exclusive { items.get(id)?.let { cur -> Tags.toggle(cur, tag).also { if (it != cur) items.update(it) } } } ?: return
        changed()
    } }

    suspend fun toggleFavorite(id: Long) { edits.run(Unit) {
        // B18 closeout F02: read and write inside the progress lock and transaction, so a +1, a finish or a move that
        // lands at the same time is never overwritten by an older copy of the title.
        ops.exclusive { items.get(id)?.let { items.update(PlaceRules.toggleFavorite(it)) } } ?: return
        changed()
    } }

    /**
     * B17: rating (1-5 or null), short note and favourite quote of a title. Never changes its status, finish time or
     * rewards; can be changed again at any time. A quote that was set and is cleared is stored as "" (see [Item.quote]).
     */
    suspend fun rate(id: Long, rating: Int?, note: String?, quote: String? = null, finishedAt: Long? = null, restoreGen: Long? = null) { edits.run(Unit) {
        // Final closeout C02: from a recap, only on the save it was shown on and only on that same completion.
        if (restoreGen != null && restoreGen != com.hobbies.tracker.backup.RestoreGuard.generation) return
        // Bug hunt D926: read and written inside the progress lock, so a +1 or finish landing at the same moment is kept.
        val saved = ops.exclusive {
            val i = items.get(id) ?: return@exclusive false
            if (finishedAt != null && (i.status != Status.FINISHED || i.finishedAt != finishedAt)) return@exclusive false
            val q = quote?.trim()?.take(QUOTE_MAX)?.takeIf { it.isNotEmpty() } ?: if (i.quote != null) "" else null
            val updated = i.copy(rating = rating?.takeIf { it in 1..5 }, note = note?.trim()?.take(NOTE_MAX)?.takeIf { it.isNotEmpty() }, quote = q)
            if (updated == i) return@exclusive false
            items.update(updated)
            true
        }
        if (!saved) return
        checkAchievements()
        changed()
    } }

    /** Swaps a random title from the queue in as the current pick. */
    suspend fun randomQueued(moment: Moment): Item? = items.byMomentStatus(moment, Status.UP_NEXT).randomOrNull()

    suspend fun queued(moment: Moment): List<Item> = items.byMomentStatus(moment, Status.UP_NEXT)

    suspend fun suggestNext(moment: Moment): Item? = items.byMomentStatus(moment, Status.UP_NEXT).firstOrNull()

    suspend fun move(id: Long, up: Boolean) { edits.run(Unit) {
        val moved = ops.exclusive { // Bug hunt D926: inside the progress lock
            val i = items.get(id) ?: return@exclusive false
            val queue = items.byMomentStatus(i.moment, Status.UP_NEXT).toMutableList()
            val idx = queue.indexOfFirst { it.id == id }
            val target = if (up) idx - 1 else idx + 1
            if (idx < 0 || target !in queue.indices) return@exclusive false
            queue.add(target, queue.removeAt(idx))
            queue.forEachIndexed { n, it -> if (it.queueOrder != n) items.update(it.copy(queueOrder = n)) }
            true
        }
        if (!moved) return
        changed()
    } }

    suspend fun moveToTop(id: Long) { edits.run(Unit) {
        ops.exclusive { // Bug hunt D926: inside the progress lock
            items.get(id)?.let { i ->
                val queue = items.byMomentStatus(i.moment, Status.UP_NEXT)
                items.update(i.copy(queueOrder = (queue.minOfOrNull { it.queueOrder } ?: 0) - 1))
            }
        } ?: return
        changed()
    } }

    suspend fun backToQueue(id: Long) { edits.run(Unit) {
        // Bug hunt D926: the check and the write inside the progress lock, so neither a +1 nor a Kobo switch-off landing
        // at the same moment is overwritten (P4-03 D102: no Up next in a switched-off moment).
        ops.exclusive {
            val i = items.get(id) ?: return@exclusive null
            if (isOff(i.moment)) return@exclusive null
            val queue = items.byMomentStatus(i.moment, Status.UP_NEXT)
            items.update(i.copy(status = Status.UP_NEXT, shelf = if (i.shelf != null) "" else null, finishedAt = null, queueOrder = (queue.minOfOrNull { it.queueOrder } ?: 0) - 1))
        } ?: return
        changed()
    } }

    /** B18 closeout F01: Someday, Paused and Abandoned titles keep their place in the new moment ([PlaceRules.changeMoment]). */
    suspend fun changeMoment(id: Long, moment: Moment) { edits.run(Unit) {
        val off = offMoments()
        ops.exclusive {
            val i = items.get(id) ?: return@exclusive null
            if (i.moment == moment) return@exclusive null
            val target = items.byMomentStatus(moment, Status.ACTIVE) + items.byMomentStatus(moment, Status.UP_NEXT)
            val moved = PlaceRules.changeMoment(i, moment, target)
            // P4-03 (D102): a title can't become the pick or Up next of a switched-off moment (Someday etc. may move).
            if (moment in off && (moved.status == Status.ACTIVE || moved.status == Status.UP_NEXT)) return@exclusive null
            // Leaving a switched-off moment: an archived title becomes plain Paused in its new moment, never "archived".
            (if (Shelf.isArchived(moved.shelf)) moved.copy(shelf = "") else moved).also { items.update(it) }
        } ?: return
        changed()
    } }

    /**
     * B21 (D67/D68): Replay / Reread / Rewatch a finished title: run n+1 with progress back to the start, as the current
     * pick. The run is saved in the hero first, then the title is reset in one transaction; the reward round commits it.
     * [opId] makes a double tap or a retry open one run only. Undo, corrections and syncs never come here.
     */
    suspend fun replay(id: Long, opId: String = "phone:replay:" + java.util.UUID.randomUUID()): ReplayResult { return edits.run(ReplayResult.Refused(com.hobbies.tracker.rpg.Runs.Refusal.BUSY)) {
        val i = items.get(id) ?: return ReplayResult.Refused(com.hobbies.tracker.rpg.Runs.Refusal.NOT_FINISHED)
        // P4-03 (D102): a replay becomes the current pick, which a switched-off moment can't have.
        if (isOff(i.moment)) return ReplayResult.Refused(com.hobbies.tracker.rpg.Runs.Refusal.MOMENT_OFF)
        // Closeout F01: this phone already saved this replay (its operation record, kept for the life of the save).
        if (opDao.get(opId) != null) return ReplayResult.Refused(com.hobbies.tracker.rpg.Runs.Refusal.DONE)
        val now = System.currentTimeMillis()
        val app = context.applicationContext as com.hobbies.tracker.HobbiesApp
        // The hero answers first, so the same request again (double tap, retry) says DONE even though the title is no
        // longer finished; only then is "not finished" the answer.
        when (val o = app.rpg.openReplay(i, logs.forItemOnce(id), opId, now)) {
            is com.hobbies.tracker.rpg.Runs.Open.No -> return ReplayResult.Refused(o.why)
            is com.hobbies.tracker.rpg.Runs.Open.Ok -> Unit
        }
        val from = i.finishedAt
        // F01: the reset and the replay's operation record are one transaction; if it fails or is refused, the pending
        // run is forgotten at once (and would be dropped anyway: without that record it is never committed).
        val after = if (from == null) null else runCatching { ops.replay(id, from, opId) { com.hobbies.tracker.rpg.Runs.reset(it, now) } }.getOrNull()
        if (after == null) {
            app.rpg.cancelReplay(id, opId)
            return ReplayResult.Refused(com.hobbies.tracker.rpg.Runs.Refusal.NOT_FINISHED)
        }
        // The recap of the finished run (if still waiting) goes; its key stays known, so it never comes back.
        runCatching { app.completions.reconcile(items.allOnce()) }
        changed()
        rpgUpdate()
        return ReplayResult.Started(after)
    } }

    /** D69: deleting keeps the title's completion history unless [eraseHistory]. */
    suspend fun delete(id: Long, eraseHistory: Boolean = false) { edits.run(Unit) {
        val i = items.get(id) ?: return
        db.withTransaction {
            logs.deleteForItem(id)
            // B04b: its waiting progress operations go too (the deletion itself is sent to the online profile).
            opDao.clearOutboxFor(id)
            items.delete(i)
        }
        // B21 closeout F03: the history is erased only after the deletion itself was saved (a failed delete keeps both).
        if (eraseHistory && items.get(id) == null) runCatching { (context.applicationContext as com.hobbies.tracker.HobbiesApp).rpg.eraseHistory(id) }
        changed()
    } }

    /**
     * D905 review: the Add page's Undo. Deletes a title just added only while it is still that title, has no log and no
     * restore came in between; the check and the delete are one locked step, so a +1 that lands first keeps it.
     */
    suspend fun undoFreshAdd(id: Long, title: String, restoreGen: Long): Boolean { return edits.run(false) {
        val gone = ops.exclusive {
            if (com.hobbies.tracker.backup.RestoreGuard.active || com.hobbies.tracker.backup.RestoreGuard.generation != restoreGen) return@exclusive false
            db.withTransaction {
                val i = items.get(id)
                if (i == null || i.title != title || logs.forItemOnce(id).isNotEmpty()) false
                else { opDao.clearOutboxFor(id); items.delete(i); true }
            }
        }
        if (gone) changed()
        gone
    } }

    // ---------- Backup ----------
    suspend fun allItemsOnce(): List<Item> = items.allOnce()
    suspend fun allLogsOnce(): List<LogEntry> = logs.allOnce()
    suspend fun allOpsOnce(): List<OpRecord> = opDao.all()
    suspend fun addOps(ops: List<OpRecord>) = opDao.insertAll(ops)
    suspend fun outboxOnce(): List<OutboxEntry> = opDao.outbox()
    /** Closeout §3: the unsent operations of the save that was put back (rollback of a failed or interrupted restore). */
    suspend fun putBackOutbox(entries: List<OutboxEntry>) { if (entries.isNotEmpty()) db.withTransaction { opDao.putBack(entries) } }

    /**
     * P4-06 (D126, review round 1): a new title or session gets an explicit phone number from [Ids.phoneNext], never
     * Room's AUTOINCREMENT: SQLite would number the next row above the highest id in the table, which after syncing a
     * title from the web (10^14 and up) is in the web band. The phone's own floor (the highest phone number ever given
     * out or reserved) is kept as an extra row of sqlite_sequence, so a deleted number is not given out again and a
     * restored older save still gets numbers above every one used before. Number and insert are one transaction.
     */
    private suspend fun insertItem(i: Item): Long =
        if (i.id != 0L) items.insert(i) else db.withTransaction { items.insert(i.copy(id = newPhoneId("items"))) }

    private suspend fun insertLogRow(l: LogEntry): Long =
        if (l.id != 0L) logs.insert(l) else db.withTransaction { logs.insert(l.copy(id = newPhoneId("logs"))) }

    private fun newPhoneId(table: String): Long {
        val floor = phoneFloor(table)
        val next = Ids.phoneNext(floor, seqOf(table), maxPhoneIn(table)) ?: throw IllegalStateException(com.hobbies.tracker.cloud.SyncEngine.NUMBERS_USED_UP)
        setFloor(table, next)
        return next
    }

    private fun one(sql: String, vararg args: Any): Long? =
        db.openHelper.writableDatabase.query(sql, args).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    private fun seqOf(table: String) = one("SELECT seq FROM sqlite_sequence WHERE name = ?", table)
    private fun maxPhoneIn(table: String) = one("SELECT MAX(id) FROM $table WHERE id < ?", Ids.PHONE_END)
    private fun setFloor(table: String, n: Long) {
        val w = db.openHelper.writableDatabase
        val name = PHONE_FLOOR_PREFIX + table
        w.execSQL("DELETE FROM sqlite_sequence WHERE name = ?", arrayOf<Any>(name))
        w.execSQL("INSERT INTO sqlite_sequence(name, seq) VALUES (?, ?)", arrayOf<Any>(name, n))
    }

    /**
     * P4-06 closeout (correction 2): the phone's own floor for [table], set up first if this phone has none yet (the first
     * new number after updating, on a cold start too): from the table, its sequence and every phone number the saved sync
     * state knows online ([com.hobbies.tracker.cloud.SyncEngine.seenFloors], read from the file, no network). So setting
     * the floor up is part of giving out the number itself: nothing has to have run before. Call inside a transaction.
     */
    private fun phoneFloor(table: String): Long {
        one("SELECT seq FROM sqlite_sequence WHERE name = ?", PHONE_FLOOR_PREFIX + table)?.let { return it }
        val seen = com.hobbies.tracker.cloud.SyncEngine.seenFloorsIn(java.io.File(context.filesDir, "cloud_sync_state.json"))
        val start = Ids.phoneFloorStart(seqOf(table), maxPhoneIn(table), seen?.let { if (table == "items") it.first else it.second })
            ?: throw IllegalStateException(com.hobbies.tracker.cloud.SyncEngine.NUMBERS_USED_UP)
        setFloor(table, start)
        return start
    }

    /**
     * P4-06: new numbers of [table] go above [n] (a phone number seen online). The floor is set up first if missing
     * ([phoneFloor]) and never lowered. One transaction.
     */
    suspend fun raisePhoneFloor(table: String, n: Long) = db.withTransaction {
        val f = phoneFloor(table)
        if (n in (f + 1) until Ids.PHONE_END) setFloor(table, n)
    }

    /** Replaces items and history in one Room transaction: if anything fails, neither changes. */
    suspend fun replaceAll(newItems: List<Item>, newLogs: List<LogEntry>, newOps: List<OpRecord>? = null) {
        db.withTransaction {
            logs.clear(); items.clear()
            items.insertAll(newItems)
            logs.insertAll(newLogs)
            // B04b: operations waiting to be sent belong to the save that was replaced: never sent into the new one.
            opDao.clearOutbox()
            if (newOps != null) opDao.insertAll(newOps)
        }
        changed()
    }

    /** Runs [block] while no +1, timer or other progress change can happen (used by restore). */
    suspend fun <T> withProgressPaused(block: suspend () -> T): T = ops.lock.withLock { block() }
}

@kotlinx.serialization.Serializable
data class BackupData(
    val version: Int,
    val items: List<Item>,
    val logs: List<LogEntry>,
    /** Hero, gear, gold, stickers (rpg_state.json). Missing in backups made before version 2. */
    val rpg: kotlinx.serialization.json.JsonElement? = null,
    // Version 3 (B02b), see backup/BackupFormat.kt. All optional so older files still read.
    val format: String? = null,
    /** "production" (the real app) or "test" (Hobbies Test). */
    val environment: String? = null,
    val createdAt: Long = 0,
    val appVersion: String? = null,
    val settings: com.hobbies.tracker.backup.PortableSettings? = null,
    /** Room for future sections (appearance, seasons, companions, ...): name -> data. */
    val extras: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
    /** SHA-256 over everything above (with checksum = null). */
    val checksum: String? = null,
) {
    companion object { const val VERSION = 4 }
}

/** Bug hunt D925: "Did you finish it?" after a +1 is asked once, when the +1 REACHES the end (like a linked-app sync);
 *  a title already past its listed length (more is out than the look-up knew) isn't asked again at every further +1. */
internal object PlusAsk {
    fun finish(before: Item, after: Item, reachedEnd: Boolean): Boolean = reachedEnd && !Progress.atEnd(before) && !CaughtUp.ongoing(after)
}

/** D966 (owner 2026-12-24): forgotten timers. Up to 6 h is saved as measured; above 6 h the app asks first; above 24 h
 *  the measured time is never saved (type the real time or discard the session). */
object TimerLength {
    const val ASK_ABOVE_MINUTES = 6 * 60
    enum class Kind { NORMAL, ASK, TOO_LONG }
    fun elapsed(start: Long, now: Long): Int = ((now - start) / 60000.0).roundToInt().coerceAtLeast(1)
    fun of(minutes: Int): Kind = when {
        minutes > ProgressRules.MAX_REPORTED_MINUTES -> Kind.TOO_LONG
        minutes > ASK_ABOVE_MINUTES -> Kind.ASK
        else -> Kind.NORMAL
    }
    /** "7 h 5" / "26 h" style for the question. */
    fun typedMinutes(hours: String, mins: String): Int? {
        val h = hours.trim().ifEmpty { "0" }.toIntOrNull() ?: return null
        val m = mins.trim().ifEmpty { "0" }.toIntOrNull() ?: return null
        if (h < 0 || m < 0 || m > 59) return null
        return (h * 60 + m).takeIf { it in 1..ProgressRules.MAX_REPORTED_MINUTES }
    }
}


package com.hobbies.tracker.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.AppLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

sealed interface Prompt {
    /** The +1 reached the end at [at]: ask whether it's finished (B17: "Yes" finishes it at that time). */
    data class LooksDone(val item: Item, val at: Long = System.currentTimeMillis()) : Prompt
    /**
     * B21 (D66): the +1 reached the newest chapter/episode that is out of a title still running: "Caught up?" (wait for
     * more / keep it as my pick / it's really finished). Never a completion by itself.
     */
    data class CaughtUp(val item: Item, val at: Long = System.currentTimeMillis()) : Prompt
    /** Put on hold: suggest the next pick from the queue. (B17: finishing has its own Boss defeated recap.) */
    data class Next(val finished: Item, val next: Item?, val paused: Boolean = false, val abandoned: Boolean = false, val caughtUp: Boolean = false) : Prompt
    /**
     * Fresh-eyes idea 8 (D980): "Still into it?" after [days] days without progress on the current pick: Keep, Swap for
     * [next] (the first Up next title, null = no Swap) or Rest it in Someday. Asked once per quiet stretch.
     */
    data class StillInto(val item: Item, val next: Item?, val days: Int) : Prompt
}

/** D970: the open "How far?" question: the title and its progress when we asked. */
data class HowFar(val item: Item, val mark: String)

class AppState(val context: Context, val scope: CoroutineScope) {
    val snackbar = SnackbarHostState()
    var prompt by mutableStateOf<Prompt?>(null)
    var showWhatNow by mutableStateOf(false)
    /** D966: a forgotten timer (over 6 h) waiting for "save / type the real time / discard". */
    var timerCheck by mutableStateOf<TimerCheck?>(null)
    /** The item whose "+ how much?" sheet is open (long-press on +1). */
    var amountFor by mutableStateOf<Item?>(null)
    /** B14: the moment card at the top of Home (mostly on screen), so the Continue bar doesn't repeat it. */
    var homeTopMoment by mutableStateOf<Moment?>(null)
    /** D983: Home is the screen on show (set by MainActivity); "Still into it?" is asked only there. Not saved. */
    var onHome = false
    /**
     * Wave 1 (D786): the title whose running session the bottom dock shows right now (-1 = none). Home then hides
     * the same Stop and +1 on that title's card, so one action is never on screen twice. Not saved anywhere.
     */
    var dockTimerId by mutableStateOf(-1L)
    /** Wave 1: the dock also shows that session's +1 (not in its one-line size). */
    var dockTimerPlus by mutableStateOf(false)
    /**
     * B1b (Sanctuary Home): the current title of Home's top moment (the focus panel), or -1. The Home dock binds its
     * resting [Timer] [+1] [More] to exactly this title. Not saved anywhere.
     */
    var homeFocusItemId by mutableStateOf(-1L)
    /**
     * B1b: the title whose resting +1 and timer the dock carries right now (-1 = none). Home's focus panel then leaves
     * out its own +1 and timer button (one of each on screen, never zero). Not saved anywhere.
     */
    var dockRestId by mutableStateOf(-1L)
    /**
     * B1b round 2 (F01): whether the focus panel's title is fully readable on screen right now (not under the status-bar
     * shade, not cut by the list's edge, laid out at all). While it isn't, the resting dock names the title on its +1.
     * Not saved anywhere.
     */
    var focusTitleReadable by mutableStateOf(true)
    /** Which dock (Home/Hero bar or the village's) last set the values above; only that one clears them. */
    var dockOwner: Any? = null
    /** D970: the "How far?" question after coming back from Mihon or Nuvio (null = none). Not saved anywhere. */
    var howFar by mutableStateOf<HowFar?>(null)
    /** D970: the question whose "Other amount" opened the amount sheet, so the chosen amount is checked again too. */
    var amountAsked: HowFar? = null
    /** D974: the manga whose big button waits on the "switch on the helper" note (Mihon can't open it exactly without it). */
    var mihonHelp by mutableStateOf<Item?>(null)
    /** B15: a part of the Hero screen to open (deep link "hero/<part>"); the Hero screen takes it once. */
    var heroSection by mutableStateOf<com.hobbies.tracker.ui.screens.HeroSection?>(null)

    private val repo get() = context.repo
    /** B2a: one +1 at a time takes its "before" picture and saves (memory only), and which +1 is the newest. */
    private val plusLock = kotlinx.coroutines.sync.Mutex()
    private var plusSeq = 0
    private companion object { const val HIT_WAIT_MS = 400L; const val SYNC_WAIT_MS = 6_000L }

    fun toast(msg: String) = scope.launch { snackbar.showSnackbar(msg) }

    fun plusOne(item: Item) = addAmount(item, null)

    /**
     * Adds progress and offers an Undo in the feedback lane. Phase 8 B2a (D792): the lane says what was saved and, when
     * this +1 hit the title's own fight, the boss and the HP it lost (both worked out by the existing engine from the
     * history before and after; display only, nothing new is saved).
     */
    fun addAmount(item: Item, amount: Double?) = scope.launch {
        val seq = ++plusSeq
        // Review B F1: an older lane's Undo goes at once (it would otherwise undo this newer +1 while its lane is made).
        snackbar.currentSnackbarData?.takeIf { it.visuals is com.hobbies.tracker.ui.screens.LaneVisuals }?.dismiss()
        // The "before" and "after" pictures and the save go together, so a quick second +1 never counts the first one's HP.
        data class Saved(val before: com.hobbies.tracker.data.Snapshot?, val rpgBefore: com.hobbies.tracker.rpg.RpgState, val res: com.hobbies.tracker.data.PlusResult?,
            val after: com.hobbies.tracker.data.Snapshot?, val rpgAfter: com.hobbies.tracker.rpg.RpgState)
        val sv = plusLock.withLock {
            val snap = runCatching { repo.snapshotNow() }.getOrNull()
            val st = context.rpgStore.state.value
            val r = repo.addProgress(item.id, amount)
            // The "after" picture only when the lane could show an HP line (not at night, bedtime or driving, a hero exists).
            val wantHp = r != null && !r.caughtUp && !r.reachedEnd && st.cls != null && item.moment != Moment.BEDTIME && !com.hobbies.tracker.system.QuietHours.isQuiet()
            Saved(snap, st, r, if (wantHp) runCatching { repo.snapshotNow() }.getOrNull() else null, context.rpgStore.state.value)
        }
        val before = sv.before; val rpgBefore = sv.rpgBefore; val after = sv.after; val rpgAfter = sv.rpgAfter
        val res = sv.res ?: return@launch
        val firstToday = before?.today?.isEmpty() ?: false
        if (firstToday) runCatching {
            // The first moment of the day keeps the streak going: a little flame banner.
            val streak = repo.snapshotNow().currentStreak
            if (streak >= 2) com.hobbies.tracker.ui.fx.FxBus.emit(com.hobbies.tracker.ui.fx.FxEvent.StreakKept(streak))
        }
        if (res.caughtUp) { prompt = Prompt.CaughtUp(res.item, res.item.lastActivityAt ?: System.currentTimeMillis()); return@launch }
        if (res.reachedEnd) { prompt = Prompt.LooksDone(res.item, res.item.lastActivityAt ?: System.currentTimeMillis()); return@launch }
        val settings = runCatching { repo.prefs.get() }.getOrNull()
        val quiet = item.moment == Moment.BEDTIME || com.hobbies.tracker.system.QuietHours.isQuiet()
        val driving = settings?.let { com.hobbies.tracker.ui.fx.Motion.driving(it) } ?: false
        // The HP line is worked out on a detached job and waited for at most a moment (final review F1: the engine never
        // checks for cancellation, so only a detached job keeps the cap): if it is slower, the lane comes with line 1
        // only and the strip plays nothing, so Undo is never held back. Display only.
        val job = if (quiet || driving || before == null || after == null || settings == null || rpgBefore.cls == null) null
        else scope.async(kotlinx.coroutines.Dispatchers.Default) {
            // Final check F1: coroutineScope keeps a failing engine pass inside this runCatching (never cancels the app's scope).
            runCatching { kotlinx.coroutines.coroutineScope {
                val b0 = async { com.hobbies.tracker.rpg.Rpg.hero(before, rpgBefore, settings.unlocked, settings.streakFreeze).bosses.firstOrNull { it.item.id == item.id && it.fighting } }
                val h1 = com.hobbies.tracker.rpg.Rpg.hero(after, rpgAfter, settings.unlocked, settings.streakFreeze)
                val b1 = h1.bosses.firstOrNull { it.item.id == item.id }
                val b0v = b0.await()
                com.hobbies.tracker.ui.screens.BossHit.damage(b0v, b1)?.let { d ->
                    Triple(com.hobbies.tracker.ui.screens.BossHit.Hit(com.hobbies.tracker.ui.screens.BossHit.key(b1!!), b0v!!.hp, b1.hp, System.currentTimeMillis()),
                        com.hobbies.tracker.ui.screens.bossWords(context, b1, rpgAfter, h1.asOf), d)
                }
            } }.getOrNull()
        }
        val hit = job?.let { j -> kotlinx.coroutines.withTimeoutOrNull(HIT_WAIT_MS) { j.await() }.also { if (it == null) j.cancel() } }
        // A newer +1 started meanwhile: its own lane (and Undo) and hit follow; this older one shows neither.
        // (If that newer +1 then ends in a question instead of a lane, this +1 stays saved and Undo is in its details.)
        if (seq != plusSeq) return@launch
        // The Home strip plays exactly this hit (this fight, this HP change), once, matching line 2 of the lane.
        hit?.let { com.hobbies.tracker.ui.screens.BossHit.hits.value = it.first }
        val l1 = com.hobbies.tracker.ui.screens.BossHit.line1(res.item, amount, quiet, driving)
        val l2 = com.hobbies.tracker.ui.screens.BossHit.line2(hit?.second, hit?.third, quiet, driving)
        snackbar.currentSnackbarData?.dismiss()
        val r = snackbar.showSnackbar(com.hobbies.tracker.ui.screens.LaneVisuals(l1, l2))
        if (r == SnackbarResult.ActionPerformed) repo.undoLast()
    }

    /**
     * B17: finishes [item] (at [at], default now) through the one completion transaction. The Boss defeated recap
     * ([com.hobbies.tracker.ui.screens.CompletionRecaps]) then follows from the library, as for a finish on the web or
     * in Claude. At bedtime (the Bedtime moment, or quiet hours) the recap and the rating wait for the next day; the
     * toast says "Saved. Goodnight." only in quiet hours (a Bedtime title by day: "Saved.", D892). While driving: just "Saved."; the recap waits until you've parked.
     */
    fun finish(item: Item, at: Long? = null) = scope.launch { finishNow(item, at) }

    /**
     * The finish itself, for callers that must know it was saved before going on (closeout F05: "Yes" on a linked-app
     * question is forgotten only after this returns). Null when the title was already finished (nothing changed).
     */
    suspend fun finishNow(item: Item, at: Long? = null): com.hobbies.tracker.data.FinishResult? {
        val r = repo.finish(item.id, at)
        if (r == null) { toast("${item.title} is already finished"); return null }
        // Boss Motion 03 (D883): the confirmed completion, for the Home actor's final hit and ending (display only).
        com.hobbies.tracker.ui.bossmotion.BossMotion.finished(item.id)
        val settings = repo.prefs.get()
        when {
            // Small fix (D892): "Goodnight" only in the quiet hours; a Bedtime title finished by day stays just as calm.
            com.hobbies.tracker.system.QuietHours.isQuiet() -> toast("🌙 Saved. Goodnight.")
            item.moment == Moment.BEDTIME -> toast("🌙 Saved.")
            com.hobbies.tracker.ui.fx.Motion.driving(settings) -> toast("✓ Saved.")
        }
        return r
    }

    fun hold(item: Item) = scope.launch {
        val next = repo.putOnHold(item.id)
        prompt = Prompt.Next(item, next, paused = true)
    }

    /**
     * B18: moves a title to another place of its moment (Someday, Up next, Abandoned, Now…). When the current pick leaves,
     * the usual "what next?" suggestion appears (as for Pause); nothing is started or opened by itself.
     */
    fun moveTo(item: Item, to: com.hobbies.tracker.data.Place) = scope.launch { moveToNow(item, to) }

    /**
     * P5-09 (D218): Abandon confirmed in the dialog that names the title's companion. ChatGPT F02: the whole operation is
     * bound to the save the dialog was opened on ([com.hobbies.tracker.rpg.LifeConfirm]): a restore or online replacement
     * since then changes nothing; the move and the fall run inside the edit gate, the fall only while the title is still
     * Abandoned. Cancel in the dialog never calls this, so nothing changes.
     */
    fun abandonWithFall(item: Item, token: com.hobbies.tracker.rpg.MarkGuard.Token?) = scope.launch {
        val o = com.hobbies.tracker.rpg.LifeConfirm.abandon(lifePorts(item), item.id, token)
        com.hobbies.tracker.rpg.LifeConfirm.words(o)?.let { toast(it) }
    }

    /** P5-09: a waiting companion (its title was abandoned elsewhere) falls after the owner confirmed it on the phone. */
    fun letFall(itemId: Long, token: com.hobbies.tracker.rpg.MarkGuard.Token?) = scope.launch {
        val o = com.hobbies.tracker.rpg.LifeConfirm.letGo(lifePorts(null), itemId, token)
        com.hobbies.tracker.rpg.LifeConfirm.words(o)?.let { toast(it) }
    }

    private fun lifePorts(item: Item?) = context.rpgStore.lifePorts(repo) { if (item != null) moveToNow(item, com.hobbies.tracker.data.Place.ABANDONED) }

    private suspend fun moveToNow(item: Item, to: com.hobbies.tracker.data.Place) {
        val next = repo.moveTo(item.id, to)
        when {
            item.status == com.hobbies.tracker.data.Status.ACTIVE && to != com.hobbies.tracker.data.Place.NOW ->
                prompt = Prompt.Next(item, next, paused = true, abandoned = to == com.hobbies.tracker.data.Place.ABANDONED, caughtUp = to == com.hobbies.tracker.data.Place.CAUGHT_UP)
            to == com.hobbies.tracker.data.Place.NOW -> toast("${item.moment.emoji} Now the current ${item.moment.label.lowercase()} pick")
            else -> toast("${item.title} → ${to.label}")
        }
    }

    /**
     * Fresh-eyes idea 8 (D980/D983): on Home, at most once a day, asks about the quietest current pick that had no
     * progress for a long stretch. Never at night (quiet hours), while driving, or over another question.
     */
    fun checkQuiet() = scope.launch {
        val Q = com.hobbies.tracker.data.QuietTitles
        fun calm(driving: Boolean) = Q.canAsk(onHome, com.hobbies.tracker.system.QuietHours.isQuiet(), driving, prompt != null,
            com.hobbies.tracker.ui.screens.RecapGate.showing)
        if (!calm(false) || Q.mutedForTest(context)) {
            Q.lastCheckForTest = "not calm: home=$onHome night=${com.hobbies.tracker.system.QuietHours.isQuiet()} prompt=${prompt != null} recap=${com.hobbies.tracker.ui.screens.RecapGate.showing} muted=${Q.mutedForTest(context)}"
            return@launch
        }
        val settings = runCatching { repo.prefs.get() }.getOrNull() ?: return@launch
        if (com.hobbies.tracker.ui.fx.Motion.driving(settings)) { Q.lastCheckForTest = "driving"; return@launch }
        // Review A4/B8: the reads and the small memory write stay off the main thread; nothing at all once asked today.
        val data = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (Q.askedToday(context)) { Q.lastCheckForTest = "asked today"; null }
            else runCatching { repo.allItemsOnce() to Q.lastLogs(repo.allLogsOnce()) }.getOrNull()
        } ?: return@launch
        val (items, lastLog) = data
        Q.lastCheckForTest = "no title"
        Q.next(context, items, settings.ui.offMoments, lastLog, settings.timerItemId) { a ->
            // Review A5: still on Home and still calm when the answer is ready.
            if (!calm(com.hobbies.tracker.ui.fx.Motion.driving(settings))) { Q.lastCheckForTest = "not calm at show"; false } else {
                Q.lastCheckForTest = "shown ${a.item.id}"
                val next = items.filter { it.moment == a.item.moment && it.status == com.hobbies.tracker.data.Status.UP_NEXT }.minByOrNull { it.queueOrder }
                prompt = Prompt.StillInto(a.item, next, a.days); true
            }
        }
    }

    /** "Keep it": nothing changes; this quiet stretch is never asked about again. */
    fun keepQuiet(item: Item) = toast("Kept ${item.title}. I'll only ask again after a new quiet stretch.")

    /** "Swap": [next] becomes the pick, [item] waits at the end of Up next with its progress. */
    fun swapQuiet(item: Item, next: Item) = scope.launch {
        if (repo.swapPick(item.id, next.id)) toast("${item.moment.emoji} Now: ${next.title}. ${item.title} waits in Up next.")
        else toast("Something changed meanwhile. Nothing was moved.")
    }

    /**
     * B21 (D67): Replay / Reread / Rewatch: a new run of a finished title, as the current pick, progress from the start.
     * Earlier runs, their dates, memories and loot stay as they are.
     */
    fun replay(item: Item) = scope.launch {
        when (val r = repo.replay(item.id)) {
            is com.hobbies.tracker.data.ReplayResult.Started -> toast("${item.moment.emoji} ${replayWord(item).replaceFirstChar { it.uppercase() }} #${runOf(item) ?: 2} started: ${item.title}")
            is com.hobbies.tracker.data.ReplayResult.Refused -> toast(when (r.why) {
                com.hobbies.tracker.rpg.Runs.Refusal.TODAY -> "You already started a new ${replayWord(item)} of ${item.title} today"
                com.hobbies.tracker.rpg.Runs.Refusal.DONE -> "Already started"
                com.hobbies.tracker.rpg.Runs.Refusal.BUSY -> "Not right now. Try again in a moment"
                com.hobbies.tracker.rpg.Runs.Refusal.NOT_FINISHED -> "${item.title} isn't finished"
                com.hobbies.tracker.rpg.Runs.Refusal.MOMENT_OFF -> com.hobbies.tracker.data.MomentSwitch.offText(item.moment)
                com.hobbies.tracker.rpg.Runs.Refusal.NO_HERO -> "Make your hero first (Hero tab): it keeps the history of every ${replayWord(item)}"
            })
        }
    }

    private fun runOf(item: Item): Int? = runCatching { context.rpgStoreRuns(item.id) }.getOrNull()

    /** B21 (D66): a caught-up title goes to the top of Up next (D60 makes it the pick at the next finish). */
    fun resume(item: Item) = scope.launch {
        repo.moveTo(item.id, com.hobbies.tracker.data.Place.UP_NEXT, top = true)
        toast("${item.title} is first in Up next")
    }

    fun startNext(next: Item, quiet: Boolean = false) = scope.launch {
        repo.makeActive(next.id)
        toast(if (quiet) "${next.title} is ready for tomorrow" else "${next.moment.emoji} Now playing: ${next.title}")
    }

    /**
     * The one-tap start from the Continue bar: opens Mihon, Nuvio or Listen where you left off,
     * or, for games and the Kobo (no app to open), starts the session timer.
     */
    fun start(item: Item) = scope.launch {
        if (item.setAside) return@launch // B18 closeout F04
        if (item.moment.externalAppName() != null) {
            AppLinks.open(context, item.moment, item)
        } else startTimerNow(item.id, "${item.moment.emoji} Timer on for ${item.title}. Stop it here when you're done.")
    }

    /** Starts a session timer from a screen (Home, the title page): says why when it can't start. */
    fun startTimer(itemId: Long) = scope.launch { startTimerNow(itemId, "Timer started. It keeps running in your notifications.") }

    private suspend fun startTimerNow(itemId: Long, started: String) {
        when (com.hobbies.tracker.system.Timer.begin(context, itemId)) {
            com.hobbies.tracker.system.Timer.Start.STARTED -> toast(started)
            // D966: a forgotten timer (over 6 h) is checked first instead of being saved by the new start.
            com.hobbies.tracker.system.Timer.Start.CHECK_FIRST -> askAboutRunningTimer(null, fromStart = true)
            com.hobbies.tracker.system.Timer.Start.REFUSED -> toast(NOT_SAVED) // D924: the running timer couldn't be saved yet
        }
    }

    /**
     * D970 (owner pick 1): Home's big button for Mihon and Nuvio. Notes where you were (outside the save) and opens the
     * app; [checkReturn] asks "How far?" when you come back. Never for a Someday or Abandoned title (B18 F04).
     */
    fun startFirst(item: Item, skipHelp: Boolean = false) = scope.launch {
        if (item.setAside) return@launch
        // Read again: the note must hold the title's progress as it is now, not as the button last drew it.
        val cur = repo.get(item.id) ?: return@launch
        // D974: without the scroll catcher Mihon can only search all sources, so first say once how to switch it on.
        if (!skipHelp && cur.moment == Moment.QUICK && !com.hobbies.tracker.data.StartFirstStore.helpDone(context) &&
            !com.hobbies.tracker.system.ScrollCatcherService.isEnabled(context)) { mihonHelp = cur; return@launch }
        com.hobbies.tracker.data.StartFirstStore.put(context, com.hobbies.tracker.data.StartFirst.Away(cur.id, System.currentTimeMillis(), com.hobbies.tracker.data.StartFirst.mark(cur)))
        AppLinks.open(context, cur.moment, cur)
    }

    /**
     * D970 review F1: an answer to "How far?" (null amount = Other amount). Added only when the title is still where it
     * was when we asked; a linked app (Trakt, also from the TV) that moved it meanwhile already counted it.
     */
    fun answerHowFar(h: HowFar, amount: Double?) {
        if (howFar !== h && amountAsked !== h) return // already answered: a second quick tap adds nothing
        howFar = null; amountAsked = null
        scope.launch { addAnswer(h, amount) }
    }

    private suspend fun addAnswer(h: HowFar, amount: Double?) {
        val cur = repo.get(h.item.id)
        when {
            !com.hobbies.tracker.data.StartFirst.stillAsked(h.mark, cur) ->
                cur?.let { toast("✓ Already counted: ${com.hobbies.tracker.data.ProgressView.of(it).main}") }
            amount == null -> { amountAsked = h; amountFor = cur }
            else -> addAmount(cur!!, amount)
        }
    }

    /**
     * D970: back in Hobbies after [startFirst]. Linked apps sync first (at most a few seconds: Trakt also counts what you
     * watched on the TV, AniList what Mihon read), so a title they already moved is reported instead of asked about.
     * A slow sync can land after the question; the answer is then checked again ([answerHowFar]). Otherwise the "How far?" question opens. One question per trip; the note is forgotten here.
     */
    fun checkReturn() {
        // D974: back from Settings with the helper switched on: the waiting note gives way to the manga itself.
        mihonHelp?.let { m -> if (com.hobbies.tracker.system.ScrollCatcherService.isEnabled(context)) { mihonHelp = null; startFirst(m, skipHelp = true); return } }
        val store = com.hobbies.tracker.data.StartFirstStore
        if (!store.pending(context)) return
        val away = store.take(context) ?: return
        // Hobbies' own scope (not this screen's), so the short sync wait is never cut off. A rotation during that wait can
        // still drop the question (this screen's state is new then); nothing is counted twice or lost from the save.
        context.appScope.launch {
            val gone = System.currentTimeMillis() - away.at
            if (gone < com.hobbies.tracker.data.StartFirst.MIN_AWAY_MS || gone > com.hobbies.tracker.data.StartFirst.MAX_AWAY_MS) { store.setLast(context, "NONE"); return@launch }
            // The normal sync of all linked apps runs first, on its own (never cut off half way), and we wait for it a few
            // seconds. Trakt or AniList can still land later: an answer is checked again when given.
            val sync = context.appScope.launch { runCatching { com.hobbies.tracker.sync.Sync.syncAll(context) } }
            kotlinx.coroutines.withTimeoutOrNull(SYNC_WAIT_MS) { sync.join() }
            val item = runCatching { repo.get(away.itemId) }.getOrNull()
            when (val o = com.hobbies.tracker.data.StartFirst.onReturn(away, item, System.currentTimeMillis())) {
                is com.hobbies.tracker.data.StartFirst.Outcome.Ask -> { howFar = HowFar(o.item, away.mark); store.setLast(context, "ASKED") }
                is com.hobbies.tracker.data.StartFirst.Outcome.Counted -> { toast("✓ Already counted: ${o.now}"); store.setLast(context, "COUNTED") }
                com.hobbies.tracker.data.StartFirst.Outcome.None -> store.setLast(context, "NONE")
            }
        }
    }

    /**
     * Stops the running session timer and saves the time. D966 (owner 2026-12-24): a timer that ran over 6 hours is asked
     * about first (save it, type the real time, or stop without saving); over 24 hours it can't be saved as measured.
     */
    fun stopTimer(title: String? = null) = scope.launch {
        if (askAboutRunningTimer(title)) return@launch
        com.hobbies.tracker.ui.screens.DoneCard.stop(context, title) { toast(it) } // D990: the done card (the toast in the car)
    }

    /**
     * Shows the forgotten-timer question when the running timer needs a check (D966: over 6 hours; D985: over 4 hours
     * since its start or the last "Still playing" tap); true when it did. D986: with an "about X" offer when shorter.
     * [fromStart]: asked because another timer was started; "Keep running" then only leaves the old timer alone.
     */
    private suspend fun askAboutRunningTimer(title: String?, fromStart: Boolean = false): Boolean {
        val note = runCatching { context.repo.runningTimer() }.getOrNull() ?: return false
        val now = System.currentTimeMillis()
        if (!runCatching { com.hobbies.tracker.system.Timer.needsCheck(context, now) }.getOrDefault(false)) return false
        val minutes = com.hobbies.tracker.data.TimerLength.elapsed(note.start, now)
        val item = runCatching { context.repo.get(note.itemId) }.getOrNull()
        val name = title ?: item?.title ?: "a title"
        val about = item?.let { i ->
            val recent = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { context.repo.allLogsOnce() } }.getOrDefault(emptyList())
                .filter { it.itemId == i.id && it.kind == "TIMER" }.sortedBy { it.at }.map { it.minutes }
            com.hobbies.tracker.data.TimerNudge.about(note.start, com.hobbies.tracker.data.TimerNudge.sureAt(context, note.start), minutes, recent, i.type)
        }
        timerCheck = TimerCheck(name, minutes, note, about, fromStart)
        return true
    }

    /**
     * D984: "Keep running" on the question counts as "Still playing": no new question for the next 3 hours (not past
     * 6 hours, see Timer.stillPlaying). Asked because another timer was started, it only closes the question: the next
     * Start must ask again instead of saving the forgotten time.
     */
    fun keepTimerRunning() {
        val check = timerCheck ?: return
        timerCheck = null
        if (check.fromStart) return
        scope.launch { runCatching { com.hobbies.tracker.system.Timer.stillPlaying(context, check.note.start) } }
    }

    /** D966: the answer to [timerCheck]: [minutes] to save (the measured or the typed time), or null to stop without saving.
     *  It applies only to the timer that was asked about; a timer started since is left alone. */
    fun answerTimerCheck(minutes: Int?) {
        val check = timerCheck ?: return
        timerCheck = null // at once, so a second tap can't answer twice
        scope.launch {
            if (minutes == null) {
                val done = runCatching { context.repo.discardTimer(check.note) }.getOrDefault(false)
                if (done) {
                    com.hobbies.tracker.system.Notifier.cancel(context, com.hobbies.tracker.system.Notifier.ID_TIMER)
                    if (runCatching { context.repo.runningTimer() }.getOrNull() == null) com.hobbies.tracker.system.Timer.forgetNudge(context)
                }
                toast(if (done) "Timer stopped. Nothing was saved." else "That timer already stopped.")
                return@launch
            }
            val m = com.hobbies.tracker.system.Timer.stop(context, minutes, check.note)
            toast(when { m == null -> "That timer already stopped, or it can't be saved right now."; m == 0 -> "That timer already stopped."; else -> "Saved ${Progress.duration(m)}" })
        }
    }

    /**
     * Opens Listen, Mihon or Nuvio, as close to where you left off as that app allows. D970 review F2: the current Mihon
     * or Nuvio pick goes through [startFirst], so every in-app "open" of it asks "How far?" on the way back.
     */
    @Suppress("UNUSED_PARAMETER")
    fun openExternal(moment: Moment, s: Settings, item: Item? = null) {
        if (item?.setAside == true) return // B18 closeout F04: never launched from Someday or Abandoned
        if (item != null && item.status == com.hobbies.tracker.data.Status.ACTIVE && com.hobbies.tracker.data.StartFirst.opensApp(item.moment)) { startFirst(item); return }
        scope.launch { AppLinks.open(context, moment, item) }
    }
}

fun Moment.externalAppName(): String? = when (this) {
    Moment.CAR -> "Listen"
    Moment.QUICK -> "Mihon"
    Moment.BEDTIME -> "Nuvio"
    else -> null
}

/** B04a closeout: the timer keeps running when its session couldn't be saved yet (e.g. during a restore). */
const val NOT_SAVED = "Not saved yet. The timer keeps running; tap Stop again in a moment."

/** B21: the word for a new run of this kind of title. */
fun replayWord(i: Item): String = when (i.type) {
    com.hobbies.tracker.data.MediaType.GAME -> "replay"
    com.hobbies.tracker.data.MediaType.ANIME, com.hobbies.tracker.data.MediaType.SERIES -> "rewatch"
    com.hobbies.tracker.data.MediaType.AUDIOBOOK -> "relisten"
    else -> "reread"
}

private fun Context.rpgStoreRuns(itemId: Long): Int? = (applicationContext as com.hobbies.tracker.HobbiesApp).rpg.runsOf(itemId)?.let { it.run + (if (it.pending != null) 1 else 0) }

/** D966: the forgotten-timer question: which title, and how long the timer ran (minutes). */
data class TimerCheck(val title: String, val minutes: Int, val note: com.hobbies.tracker.data.TimerNote, val about: Int? = null, val fromStart: Boolean = false)


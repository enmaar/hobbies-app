package com.hobbies.tracker.ui

import android.content.Context
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.AppLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface Prompt {
    /** The +1 reached the end at [at]: ask whether it's finished (B17: "Yes" finishes it at that time). */
    data class LooksDone(val item: Item, val at: Long = System.currentTimeMillis()) : Prompt
    /** Put on hold: suggest the next pick from the queue. (B17: finishing has its own Boss defeated recap.) */
    data class Next(val finished: Item, val next: Item?, val paused: Boolean = false, val abandoned: Boolean = false) : Prompt
}

class AppState(val context: Context, val scope: CoroutineScope) {
    val snackbar = SnackbarHostState()
    var prompt by mutableStateOf<Prompt?>(null)
    var showWhatNow by mutableStateOf(false)
    /** The item whose "+ how much?" sheet is open (long-press on +1). */
    var amountFor by mutableStateOf<Item?>(null)
    /** B14: the moment card at the top of Home (mostly on screen), so the Continue bar doesn't repeat it. */
    var homeTopMoment by mutableStateOf<Moment?>(null)
    /** B15: a part of the Hero screen to open (deep link "hero/<part>"); the Hero screen takes it once. */
    var heroSection by mutableStateOf<com.hobbies.tracker.ui.screens.HeroSection?>(null)

    private val repo get() = context.repo

    fun toast(msg: String) = scope.launch { snackbar.showSnackbar(msg) }

    fun plusOne(item: Item) = addAmount(item, null)

    /** Adds progress and offers an Undo in the snackbar. */
    fun addAmount(item: Item, amount: Double?) = scope.launch {
        val firstToday = runCatching { repo.snapshotNow().today.isEmpty() }.getOrDefault(false)
        val res = repo.addProgress(item.id, amount) ?: return@launch
        if (firstToday) runCatching {
            // The first moment of the day keeps the streak going: a little flame banner.
            val streak = repo.snapshotNow().currentStreak
            if (streak >= 2) com.hobbies.tracker.ui.fx.FxBus.emit(com.hobbies.tracker.ui.fx.FxEvent.StreakKept(streak))
        }
        if (res.reachedEnd) { prompt = Prompt.LooksDone(res.item, res.item.lastActivityAt ?: System.currentTimeMillis()); return@launch }
        snackbar.currentSnackbarData?.dismiss()
        val r = snackbar.showSnackbar("${item.moment.emoji} ${Progress.short(res.item)}", actionLabel = "Undo", duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) repo.undoLast()
    }

    /**
     * B17: finishes [item] (at [at], default now) through the one completion transaction. The Boss defeated recap
     * ([com.hobbies.tracker.ui.screens.CompletionRecaps]) then follows from the library, as for a finish on the web or
     * in Claude. At bedtime (the Bedtime moment, or quiet hours) only "Saved. Goodnight." shows; the recap and the
     * rating wait for the next day. While driving: just "Saved."; the recap waits until you've parked.
     */
    fun finish(item: Item, at: Long? = null) = scope.launch { finishNow(item, at) }

    /**
     * The finish itself, for callers that must know it was saved before going on (closeout F05: "Yes" on a linked-app
     * question is forgotten only after this returns). Null when the title was already finished (nothing changed).
     */
    suspend fun finishNow(item: Item, at: Long? = null): com.hobbies.tracker.data.FinishResult? {
        val r = repo.finish(item.id, at)
        if (r == null) { toast("${item.title} is already finished"); return null }
        val settings = repo.prefs.get()
        when {
            item.moment == Moment.BEDTIME || com.hobbies.tracker.system.QuietHours.isQuiet() -> toast("🌙 Saved. Goodnight.")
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
    fun moveTo(item: Item, to: com.hobbies.tracker.data.Place) = scope.launch {
        val next = repo.moveTo(item.id, to)
        when {
            item.status == com.hobbies.tracker.data.Status.ACTIVE && to != com.hobbies.tracker.data.Place.NOW ->
                prompt = Prompt.Next(item, next, paused = true, abandoned = to == com.hobbies.tracker.data.Place.ABANDONED)
            to == com.hobbies.tracker.data.Place.NOW -> toast("${item.moment.emoji} Now the current ${item.moment.label.lowercase()} pick")
            else -> toast("${item.title} → ${to.label}")
        }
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
        } else {
            com.hobbies.tracker.system.Timer.start(context, item.id)
            toast("${item.moment.emoji} Timer on for ${item.title}. Stop it here when you're done.")
        }
    }

    /** Stops the running session timer and saves the time. */
    fun stopTimer(title: String) = scope.launch {
        val m = com.hobbies.tracker.system.Timer.stop(context)
        toast(if (m == null) NOT_SAVED else "Saved ${Progress.duration(m)} for $title")
    }

    /** Opens Listen, Mihon or Nuvio, as close to where you left off as that app allows. */
    @Suppress("UNUSED_PARAMETER")
    fun openExternal(moment: Moment, s: Settings, item: Item? = null) {
        if (item?.setAside == true) return // B18 closeout F04: never launched from Someday or Abandoned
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

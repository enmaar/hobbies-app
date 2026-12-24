package com.hobbies.tracker.data

import android.content.Context

/**
 * D970 / D971 (owner picks 1 and 9, 2026-12-24): start first, log after.
 * - Manga (Mihon) and shows (Nuvio): Home's big button opens the app. When you come back, Hobbies asks "How far?"
 *   (+1, +2, not yet). If a linked app (Trakt for Nuvio, also on the TV; AniList for Mihon) already moved the title
 *   meanwhile, it says so instead and asks nothing, so nothing is counted twice.
 * - Games: the big button starts the session timer, and the time runs on the button itself (tap it again to save).
 * Only the "away" note (which title, when, and how far it was) is kept, in a small private file outside the save and
 * every backup; it is forgotten as soon as you are back. Rules here are pure and unit-tested.
 */
object StartFirst {
    /** Shorter than this away (an accidental tap, a quick look) asks nothing. */
    const val MIN_AWAY_MS = 60_000L
    /** Longer than this (left it overnight) asks nothing: too old to answer honestly. */
    const val MAX_AWAY_MS = 8 * 60 * 60_000L

    /** The moments whose big button opens their app (Mihon, Nuvio). */
    fun opensApp(m: Moment): Boolean = m == Moment.QUICK || m == Moment.BEDTIME

    /** The moments whose big button is a session timer that runs on the button. */
    fun timesOnButton(m: Moment): Boolean = m == Moment.DECK || m == Moment.BIG_SCREEN

    /**
     * Whether Home's resting dock carries this moment's timer (its Timer box, or a game's big button). Mihon and Nuvio
     * give that box to +1, so their focus card keeps its own timer button (one of each on screen, never zero).
     */
    fun dockHasTimer(m: Moment): Boolean = !opensApp(m)

    /** What you left Hobbies with. [mark] is the title's progress in words at that moment. */
    data class Away(val itemId: Long, val at: Long, val mark: String)

    /** The title's progress in words; any change (a +1 anywhere, a linked app) changes it. */
    fun mark(i: Item): String = ProgressView.of(i).main

    sealed interface Outcome {
        /** Nothing to ask (too short, too long, the title left, or nothing was away). */
        data object None : Outcome
        /** A linked app or another +1 already moved it: say so, ask nothing. */
        data class Counted(val item: Item, val now: String) : Outcome
        /** Ask "How far?". */
        data class Ask(val item: Item) : Outcome
    }

    fun onReturn(away: Away?, item: Item?, now: Long): Outcome {
        if (away == null || item == null || item.id != away.itemId) return Outcome.None
        if (item.status != Status.ACTIVE || item.setAside) return Outcome.None
        val gone = now - away.at
        if (gone < MIN_AWAY_MS || gone > MAX_AWAY_MS) return Outcome.None
        val m = mark(item)
        return if (m != away.mark) Outcome.Counted(item, m) else Outcome.Ask(item)
    }

    /** The "How far?" choices: (label, amount in the title's unit). */
    fun choices(t: MediaType): List<Pair<String, Double>> = when (t) {
        MediaType.ANIME, MediaType.SERIES -> listOf("+1 episode" to 1.0, "+2 episodes" to 2.0)
        MediaType.MANGA, MediaType.AUDIOBOOK -> listOf("+1 chapter" to 1.0, "+2 chapters" to 2.0)
        else -> listOf(t.plusLabel to 1.0)
    }

    /** The big button's words. [named]: the title is out of sight, so the button names it. */
    fun openWords(m: Moment, title: String?, named: Boolean): String {
        val app = when (m) { Moment.QUICK -> "Mihon"; Moment.BEDTIME -> "Nuvio"; else -> "" }
        val verb = if (m == Moment.QUICK) "Read in" else "Watch in"
        return if (named && title != null) "▶ $app · $title" else "▶ $verb $app"
    }

    /** The running timer on the game button: "0:42:10". */
    fun elapsed(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    }
}

/** The one "away" note (D970): a tiny private preferences file, never in the save, a backup or the cloud. */
object StartFirstStore {
    private const val FILE = "start_first"
    private fun p(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun put(c: Context, a: StartFirst.Away) {
        p(c).edit().putLong("item", a.itemId).putLong("at", a.at).putString("mark", a.mark).apply()
    }

    /** Reads and forgets the note (one question per trip away). */
    fun take(c: Context): StartFirst.Away? {
        val sp = p(c)
        val id = sp.getLong("item", -1L)
        if (id < 0) return null
        val a = StartFirst.Away(id, sp.getLong("at", 0L), sp.getString("mark", "").orEmpty())
        sp.edit().clear().apply()
        return a
    }

    /** True while a trip away is noted (without forgetting it). */
    fun pending(c: Context): Boolean = p(c).getLong("item", -1L) >= 0
}

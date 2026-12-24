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

    /** What you left Hobbies with. [mark] is the title's progress at that moment ([mark]). */
    data class Away(val itemId: Long, val at: Long, val mark: String)

    /**
     * The title's progress itself (never its totals or words): any +1 anywhere or a linked app changes it; a filled-in
     * total or a renamed title does not.
     */
    fun mark(i: Item): String = "${i.season}:${i.episode}:${i.chapter}:${i.percent}:${i.hoursPlayed}"

    /** The linked app that can move this moment's titles by itself, synced first on the way back. */
    fun source(m: Moment): String? = when (m) { Moment.BEDTIME -> "trakt"; Moment.QUICK -> "anilist"; else -> null }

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
        return if (mark(item) != away.mark) Outcome.Counted(item, ProgressView.of(item).main) else Outcome.Ask(item)
    }

    /**
     * At the moment of an answer to "How far?": add it only if the title is still where it was when we asked. A linked
     * app (Trakt, also from the TV) that moved it while the question was open already counted it.
     */
    fun stillAsked(askedMark: String, now: Item?): Boolean = now != null && now.status == Status.ACTIVE && !now.setAside && mark(now) == askedMark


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

    /** How soon after the tap Hobbies must leave the screen for the note to count (the app really opened). */
    const val LEAVE_MS = 15_000L

    /** D974: "Open Mihon now" on the helper note: the note never asks again (the helper may be paused for banking). */
    fun helpDone(c: Context): Boolean = p(c).getBoolean("mihon_help_done", false)
    fun setHelpDone(c: Context) { p(c).edit().putBoolean("mihon_help_done", true).apply() }

    fun put(c: Context, a: StartFirst.Away, left: Boolean = false) {
        p(c).edit().putLong("item", a.itemId).putLong("at", a.at).putString("mark", a.mark).putBoolean("left", left).apply()
    }

    /**
     * Hobbies left the screen (ON_STOP). Arms the note only right after the tap, so a Mihon/Nuvio that couldn't start
     * never makes a later, unrelated return ask "How far?".
     */
    fun markLeft(c: Context, now: Long = System.currentTimeMillis()) {
        val sp = p(c)
        if (sp.getLong("item", -1L) < 0 || sp.getBoolean("left", false)) return
        if (now - sp.getLong("at", 0L) in 0..LEAVE_MS) sp.edit().putBoolean("left", true).apply()
        else sp.edit().remove("item").remove("at").remove("mark").remove("left").apply()
    }

    /** Reads and forgets an armed note (one question per trip away). An unarmed one stays for its ON_STOP. */
    fun take(c: Context): StartFirst.Away? {
        val sp = p(c)
        val id = sp.getLong("item", -1L)
        if (id < 0 || !sp.getBoolean("left", false)) return null
        val a = StartFirst.Away(id, sp.getLong("at", 0L), sp.getString("mark", "").orEmpty())
        sp.edit().remove("item").remove("at").remove("mark").remove("left").apply()
        return a
    }

    /** True while a trip away is noted (without forgetting it). */
    fun pending(c: Context): Boolean = p(c).getLong("item", -1L) >= 0

    /** The last way back, for the Hobbies Test run: ASKED, COUNTED, NONE. */
    fun setLast(c: Context, v: String) { p(c).edit().putString("last", v).apply() }
    fun last(c: Context): String = p(c).getString("last", "").orEmpty()
    fun forget(c: Context) { p(c).edit().clear().apply() }
}

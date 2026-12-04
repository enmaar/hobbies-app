@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.hobbies.tracker.data

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * B20 (D63): a length estimate for a whole title, kept on the title ([Item.length]). All values are whole minutes.
 * - [minutes] is the best estimate; [low] / [high] the honest range when the source gives one (IGDB: "hastily" to
 *   "completely"), else null (= the single value).
 * - [source]: `manual` (typed by you; always wins and is never replaced by a look-up), `igdb`, `rawg`, `anilist`,
 *   `tvmaze`, `pages` (from a page count), `listen`.
 * - [confidence]: HIGH, MEDIUM or LOW (see [Confidence]). [at]: when it was looked up or typed (stale after 180 days).
 * - [ongoing]: the source says more episodes or chapters are still coming (catch-up time instead of "finish").
 * Never set = null (left out of backups and online rows). Clearing a set value stores [CLEARED] (minutes 0), so the
 * removal also reaches the online profile; a cleared or zero value means "unknown", never "0 minutes".
 */
@Serializable
data class LengthEstimate(
    val minutes: Int = 0,
    val low: Int? = null,
    val high: Int? = null,
    val source: String = "",
    val confidence: String = "",
    val at: Long = 0,
    val ongoing: Boolean? = null,
    /** A short note from the source, e.g. "main story" or "average of RAWG players". Plain text. */
    val note: String? = null,
    /**
     * B20 closeout F01: the counts the source also knows. They live HERE and are never copied into your own fields
     * (chapters, episodes per season, minutes per episode), so a look-up can never change earned XP, boss tiers or
     * loot (those read only your own fields). Lengths and pace use them only where you entered nothing.
     * [episodes]: episodes that have AIRED, per season. [planned]: episodes planned in all (when the source says; more
     * than the aired ones while a show is still airing). [chapters]: chapters out so far.
     *
     * Final closeout C01: these fields (and [found]) are left out of every encoding while unset (never `"x": null`), so a
     * format 9 backup made by build 192, before they existed, has exactly the same canonical spelling and its seal
     * (checksum) still matches when a newer build reads it.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val episodes: List<Int>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val planned: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val episodeMinutes: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val chapters: Int? = null,
    /**
     * Final closeout C03: with your own length ([isManual]), the look-up it overrides (its minutes, range and source),
     * so "Clear mine" brings that back instead of "unknown". The counts and [ongoing] are kept on your own length too.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val found: LengthEstimate? = null,
) {
    val isSet: Boolean get() = minutes > 0 && source.isNotBlank()
    val isManual: Boolean get() = isSet && source == MANUAL

    companion object {
        const val MANUAL = "manual"
        val CLEARED = LengthEstimate()
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
        fun encode(v: LengthEstimate?): String? = v?.let { json.encodeToString(serializer(), it) }
        fun decode(s: String?): LengthEstimate? = s?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }

        /**
         * A length you type yourself (hours and minutes); null when it isn't a sensible positive length. Final closeout
         * C03: what the source knows besides the length ([prev]'s aired / planned episodes, minutes per episode,
         * chapters, "still running") is kept, and the look-up it overrides is remembered in [found] for "Clear mine".
         * Only the minutes are yours.
         */
        fun manual(minutes: Int?, now: Long, prev: LengthEstimate? = null): LengthEstimate? =
            minutes?.takeIf { it in 1..MAX_MINUTES }?.let {
                val lookUp = if (prev?.source == MANUAL) prev.found else prev?.takeIf { p -> p.source.isNotBlank() }
                LengthEstimate(
                    minutes = it, source = MANUAL, confidence = Confidence.HIGH.name, at = now,
                    ongoing = prev?.ongoing, episodes = prev?.episodes, planned = prev?.planned,
                    episodeMinutes = prev?.episodeMinutes, chapters = prev?.chapters,
                    found = lookUp?.copy(found = null),
                )
            }

        /** "Clear mine" (C03): back to the look-up your length overrode, else unknown ([CLEARED]). */
        fun clearManual(cur: LengthEstimate?): LengthEstimate = cur?.takeIf { it.source == MANUAL }?.found ?: CLEARED

        /** 2000 hours: anything above is a typo, not a length. */
        const val MAX_MINUTES = 2000 * 60
    }
}

/** How much an estimate can be trusted, in plain words. */
enum class Confidence(val label: String) {
    HIGH("reliable"),
    MEDIUM("fair estimate"),
    LOW("rough guess");

    companion object { fun of(s: String?): Confidence = entries.firstOrNull { it.name == s } ?: LOW }
}

/** A length or time span in minutes with its honest range ([low] ≤ [minutes] ≤ [high]). */
data class Span(val minutes: Int, val low: Int, val high: Int) {
    val isRange: Boolean get() = high - low >= max(30, minutes / 10)
    fun scaled(f: Double): Span = Span((minutes * f).roundToInt(), (low * f).roundToInt(), (high * f).roundToInt())

    companion object {
        fun of(minutes: Int, low: Int? = null, high: Int? = null): Span {
            val lo = (low ?: minutes).coerceAtMost(minutes)
            val hi = (high ?: minutes).coerceAtLeast(minutes)
            return Span(minutes, lo, hi)
        }
    }
}

/** B20: what the app knows about a title's whole length. */
data class LengthInfo(
    val whole: Span,
    /** Where it comes from, in words: "IGDB time to beat", "your own estimate", "12 chapters × about 6 min". */
    val source: String,
    val confidence: Confidence,
    val manual: Boolean,
    /** A looked-up value older than [Durations.STALE_DAYS] days: "may be out of date". */
    val stale: Boolean,
    val ongoing: Boolean,
    /**
     * Final closeout C03: a show still airing whose planned episodes nobody knows: [whole] is only what has aired so
     * far, never the length of the complete series (the title page says "so far", the Library counts it as unknown).
     */
    val soFar: Boolean = false,
)

/** B20: time left, by what it means. Each part is null when it can't be said honestly. */
data class TimeLeft(
    /** The whole title (for shows: the whole series, or this season when the rest is unknown). */
    val left: Span?,
    /** Shows: what is left of the current season. */
    val season: Span?,
    /** Shows: what is left of all known seasons. */
    val series: Span?,
    /** Ongoing shows: time to reach the latest known episode. */
    val catchUp: Span?,
    /** Played longer than the estimate without a completion %: no "time left" is invented. */
    val pastEstimate: Boolean = false,
)

/**
 * B20: lengths and time left. Pure and Android-free, so every rule is unit-tested.
 * Unknown stays unknown (null), never 0. A typed estimate ([LengthEstimate.isManual]) always wins.
 */
object Durations {
    const val STALE_DAYS = 180L
    private const val DAY = 86_400_000L

    /** Rough reading minutes per chapter (manga) when nothing measured is known: about 6, between 4 and 8. */
    private const val MANGA_MIN = 6; private const val MANGA_LO = 4; private const val MANGA_HI = 8
    /** Rough listening minutes per audiobook chapter when only the chapter count is known (as the Library always used). */
    private const val BOOK_CH_MIN = 30; private const val BOOK_CH_LO = 20; private const val BOOK_CH_HI = 40

    // B20 closeout F01/F03: the counts used for lengths and pace. Yours always win; the look-up's only fill what you left
    // empty, and only here (never written into the title, so XP, tiers and loot can't move).

    /** Episodes per season: yours when you entered them, else the aired episodes the look-up found. */
    fun seasonCounts(i: Item): List<Int?> = ProgressView.bySeason(i.seasonEpisodes).ifEmpty {
        i.length?.episodes?.takeIf { l -> l.isNotEmpty() && l.all { it > 0 } } ?: emptyList()
    }
    private fun yourCounts(i: Item) = ProgressView.bySeason(i.seasonEpisodes).isNotEmpty()
    fun episodeMinutes(i: Item): Int? = i.episodeMinutes?.takeIf { it > 0 } ?: i.length?.episodeMinutes?.takeIf { it in 1..600 }
    fun chapters(i: Item): Int? = i.totalChapters?.takeIf { it > 0 } ?: i.length?.chapters?.takeIf { it > 0 }

    fun whole(i: Item, now: Long): LengthInfo? {
        val est = i.length?.takeIf { it.isSet }
        // A look-up may only say "still running" (shows, manga) without a length of its own: that is kept too.
        val meta = i.length?.takeIf { it.source.isNotBlank() && it.source != LengthEstimate.MANUAL }
        val stale = meta != null && meta.at > 0 && now - meta.at > STALE_DAYS * DAY
        // C03: "still running" is the source's, so it stays true under your own length too.
        val ongoing = i.length?.ongoing == true
        val isShow = i.type == MediaType.ANIME || i.type == MediaType.SERIES
        // C03: a show still airing without a known plan (and without your own counts or length): aired so far only.
        val soFar = isShow && ongoing && !yourCounts(i) && i.length?.planned == null
        fun stored(e: LengthEstimate) = LengthInfo(Span.of(e.minutes, e.low, e.high), sourceLabel(e), Confidence.of(e.confidence), e.isManual, stale && !e.isManual, ongoing, soFar && !e.isManual)
        if (est != null && est.isManual) return stored(est)
        return when (i.type) {
            MediaType.GAME -> when {
                est != null -> stored(est)
                // Your own speed: hours played divided by the completion % (only once there is a meaningful %).
                i.percent in 5..99 && i.hoursPlayed > 0 -> {
                    val m = (i.hoursPlayed * 60 / (i.percent / 100.0)).roundToInt()
                    LengthInfo(Span.of(m), "from your playtime and %", Confidence.MEDIUM, false, false, false)
                }
                else -> null
            }
            MediaType.AUDIOBOOK -> when {
                (i.totalMinutes ?: 0) > 0 -> LengthInfo(Span.of(i.totalMinutes!!), if (i.linkSource == "listen") "from Listen" else "the length you entered", Confidence.HIGH, false, false, false)
                est != null -> stored(est)
                // F03: the same rough rule the Library has always used (chapters × about 30 min), now said honestly.
                (i.totalChapters ?: 0) > 0 -> i.totalChapters!!.let { c ->
                    LengthInfo(Span.of(c * BOOK_CH_MIN, c * BOOK_CH_LO, c * BOOK_CH_HI), "$c chapters × about $BOOK_CH_MIN min", Confidence.LOW, false, false, false)
                }
                else -> null
            }
            MediaType.EBOOK -> when {
                (i.totalMinutes ?: 0) > 0 -> LengthInfo(Span.of(i.totalMinutes!!), "from your reading time", Confidence.MEDIUM, false, false, false)
                est != null -> stored(est)
                else -> null
            }
            MediaType.MANGA -> {
                // F04: no "personal" minutes per chapter: the timer records time only, so a per-chapter speed can't be
                // measured honestly. Always the rough 4–8 minutes, said as a rough guess.
                val total = chapters(i) ?: return est?.let(::stored)
                LengthInfo(Span.of(total * MANGA_MIN, total * MANGA_LO, total * MANGA_HI), "$total chapters × about $MANGA_MIN min", Confidence.LOW, false, stale, ongoing)
            }
            MediaType.ANIME, MediaType.SERIES -> {
                val counts = seasonCounts(i)
                if (counts.isEmpty() || counts.any { it == null }) return est?.let(::stored)
                val aired = counts.sumOf { it!! }
                // F03: a show still airing is as long as its PLANNED episodes when the source knows them.
                val eps = (if (!yourCounts(i)) i.length?.planned?.takeIf { it >= aired } else null) ?: aired
                val per = episodeMinutes(i)
                val m = eps * (per ?: i.type.defaultMinutes)
                val src = (est?.source?.let(::serviceName) ?: i.source?.let(::serviceName))?.let { " ($it)" } ?: ""
                if (per != null) LengthInfo(Span.of(m), "$eps episodes × $per min$src", Confidence.HIGH, false, stale, ongoing, soFar)
                else LengthInfo(Span.of(m, (m * 0.8).roundToInt(), (m * 1.2).roundToInt()), "$eps episodes × about ${i.type.defaultMinutes} min", Confidence.MEDIUM, false, stale, ongoing, soFar)
            }
        }
    }

    fun serviceName(s: String): String? = when (s) {
        "igdb" -> "IGDB"; "rawg" -> "RAWG"; "anilist" -> "AniList"; "tvmaze" -> "TVmaze"; "listen" -> "Listen"
        "openlibrary" -> "Open Library"; "googlebooks" -> "Google Books"; "pages" -> "page count"; "steam" -> "Steam"
        else -> null
    }

    fun sourceLabel(e: LengthEstimate): String = when (e.source) {
        LengthEstimate.MANUAL -> "your own estimate"
        "igdb" -> "IGDB time to beat"
        "rawg" -> "RAWG average playtime"
        "pages" -> "from the page count" + (e.note?.let { " ($it)" } ?: "")
        else -> serviceName(e.source) ?: e.source
    }

    /** What is left, by meaning (whole title, this season, whole series, catch-up). */
    fun left(i: Item, now: Long): TimeLeft {
        if (i.status == Status.FINISHED) return TimeLeft(null, null, null, null)
        val info = whole(i, now)
        val w = info?.whole
        return when (i.type) {
            MediaType.GAME -> {
                if (w == null) return TimeLeft(null, null, null, null)
                when {
                    i.percent in 1..99 -> TimeLeft(w.scaled(1 - i.percent / 100.0), null, null, null)
                    i.percent >= 100 -> TimeLeft(Span.of(0), null, null, null)
                    else -> {
                        val played = (i.hoursPlayed * 60).roundToInt()
                        if (played >= w.minutes) TimeLeft(null, null, null, null, pastEstimate = true)
                        else TimeLeft(Span(w.minutes - played, max(0, w.low - played), max(0, w.high - played)), null, null, null)
                    }
                }
            }
            MediaType.AUDIOBOOK -> when {
                i.minutesLeft != null && (i.totalMinutes ?: 0) > 0 -> TimeLeft(Span.of(i.minutesLeft.coerceAtLeast(0)), null, null, null)
                w == null -> TimeLeft(null, null, null, null)
                (i.totalChapters ?: 0) > 0 -> TimeLeft(w.scaled((1 - i.chapter.toDouble() / i.totalChapters!!).coerceIn(0.0, 1.0)), null, null, null)
                i.chapter == 0 -> TimeLeft(w, null, null, null)
                else -> TimeLeft(null, null, null, null)
            }
            MediaType.EBOOK -> when {
                i.minutesLeft != null -> TimeLeft(Span.of(i.minutesLeft.coerceAtLeast(0)), null, null, null)
                w == null -> TimeLeft(null, null, null, null)
                else -> TimeLeft(w.scaled((1 - i.percent / 100.0).coerceIn(0.0, 1.0)), null, null, null)
            }
            MediaType.MANGA -> {
                val total = chapters(i)
                when {
                    w == null -> TimeLeft(null, null, null, null)
                    total != null -> TimeLeft(w.scaled(((total - i.chapter).coerceAtLeast(0)).toDouble() / total), null, null, null)
                    i.chapter == 0 -> TimeLeft(w, null, null, null)
                    else -> TimeLeft(null, null, null, null)
                }
            }
            MediaType.ANIME, MediaType.SERIES -> episodesLeft(i, info)
        }
    }

    /**
     * B20 closeout F03/F04: episodes still to watch, by meaning. [season]: the rest of this season. [series]: the rest of
     * the whole show; for a show that is still airing only when the source knows how many episodes are planned (episodes
     * not made yet are not time you can know). [catchUp]: episodes that are out now and not watched yet (ongoing shows).
     */
    data class Episodes(val season: Int?, val series: Int?, val catchUp: Int?, val ongoing: Boolean)

    fun episodes(i: Item, info: LengthInfo? = whole(i, 0L)): Episodes {
        val counts = seasonCounts(i)
        val s = i.season.coerceAtLeast(1); val e = i.episode.coerceAtLeast(0)
        val before = counts.take(s - 1)
        val watched = if (counts.size >= s - 1 && before.all { it != null }) before.sumOf { it!! } + e else null
        val total = if (counts.isNotEmpty() && counts.all { it != null }) counts.sumOf { it!! } else null
        val ongoing = info?.ongoing == true
        val lookedUp = !yourCounts(i)
        val planned = if (lookedUp) i.length?.planned?.takeIf { p -> total == null || p >= total } else null
        val season = counts.getOrNull(s - 1)?.let { (it - e).coerceAtLeast(0) }
        val series = when {
            watched == null -> null
            ongoing && lookedUp -> planned?.let { (it - watched).coerceAtLeast(0) }
            else -> (planned ?: total)?.let { (it - watched).coerceAtLeast(0) }
        }
        // What has aired: the look-up's aired counts (yours may include planned episodes).
        val aired = i.length?.episodes?.takeIf { l -> l.isNotEmpty() && l.all { it > 0 } }?.sum()
        val catchUp = if (ongoing && aired != null && watched != null) (aired - watched).coerceAtLeast(0) else null
        return Episodes(season, series, catchUp, ongoing)
    }

    private fun episodesLeft(i: Item, info: LengthInfo?): TimeLeft {
        val ep = episodes(i, info)
        val counts = seasonCounts(i)
        val all = if (counts.isNotEmpty() && counts.all { it != null }) counts.sumOf { it!! } else null
        val wholeEps = (if (!yourCounts(i)) i.length?.planned?.takeIf { p -> all == null || p >= all } else null) ?: all
        val per = episodeMinutes(i)
        // C03: your own whole-series length on a show still airing whose plan nobody knows. Spreading it over the episodes
        // out so far would invent a minutes-per-episode; instead the episodes out (this season, catch-up) use the
        // source's minutes per episode, and "whole series" is your length minus what you watched.
        val openEnded = info?.manual == true && ep.ongoing && !yourCounts(i) && i.length?.planned == null
        if (openEnded) {
            fun epSpan(eps: Int): Span = if (per != null) Span.of(eps * per) else { val m = eps * i.type.defaultMinutes; Span.of(m, (m * 0.8).roundToInt(), (m * 1.2).roundToInt()) }
            val watched = counts.take(i.season.coerceAtLeast(1) - 1).takeIf { it.all { c -> c != null } }?.sumOf { it!! }?.plus(i.episode.coerceAtLeast(0))
            val seriesLeft = watched?.let { w -> Span.of((info!!.whole.minutes - w * (per ?: i.type.defaultMinutes)).coerceAtLeast(0)) }
            val season = ep.season?.let(::epSpan); val catchUp = ep.catchUp?.let(::epSpan)
            return TimeLeft(seriesLeft ?: catchUp ?: season, season, seriesLeft, catchUp)
        }
        // F03: your own whole-series length is spread over all episodes, so every line below respects it.
        val perManual = if (info?.manual == true && wholeEps != null && wholeEps > 0) info.whole.minutes.toDouble() / wholeEps else null
        fun span(eps: Int): Span = when {
            perManual != null -> Span.of((eps * perManual).roundToInt())
            per != null -> Span.of(eps * per)
            else -> { val m = eps * i.type.defaultMinutes; Span.of(m, (m * 0.8).roundToInt(), (m * 1.2).roundToInt()) }
        }
        val season = ep.season?.let(::span)
        val series = ep.series?.let(::span)
        val catchUp = ep.catchUp?.let(::span)
        // Your own length without episode counts: the whole show, scaled by the share already watched (when known).
        if (info != null && info.manual && perManual == null) {
            val f = Progress.fraction(i)?.toDouble()
            val s = i.season.coerceAtLeast(1)
            return TimeLeft(if (f != null) info.whole.scaled(1 - f) else if (s == 1 && i.episode <= 0) info.whole else null, season, null, catchUp)
        }
        return TimeLeft(series ?: catchUp ?: season, season, series, catchUp)
    }

    // ------------------------------------------------------------------ text

    /** "about 25 h", "20–30 h", "45 min". Rounded so it never looks more exact than it is. */
    fun text(sp: Span): String {
        if (!sp.isRange) return "about ${fmt(sp.minutes)}"
        val lo = fmt(sp.low); val hi = fmt(sp.high)
        return if (lo.endsWith(" h") && hi.endsWith(" h")) "${lo.removeSuffix(" h")}–$hi" else if (lo.endsWith(" min") && hi.endsWith(" min")) "${lo.removeSuffix(" min")}–$hi" else "$lo–$hi"
    }

    /** 5-minute steps under an hour, half hours under 10 hours, whole hours above. */
    fun fmt(m: Int): String = when {
        m < 60 -> "${max(5, (m / 5.0).roundToInt() * 5).coerceAtMost(55)} min"
        m < 10 * 60 -> { val h = (m / 30.0).roundToInt() / 2.0; (if (h % 1.0 == 0.0) "${h.toInt()}" else "$h") + " h" }
        else -> "${(m / 60.0).roundToInt()} h"
    }
}

/** B20 (D65): how a title is going and when it may be done. Nothing here is stored. */
enum class PaceState {
    /** A date can be given. */
    OK,
    /** Finished: nothing to estimate. */
    FINISHED,
    /** Paused (on hold), Someday or Abandoned: no date. */
    PAUSED,
    /** In Up next: starts when it becomes the pick. */
    NOT_STARTED,
    /** Fewer than 3 sessions on 3 days, or under an hour in the last 4 weeks. */
    NOT_ENOUGH_HISTORY,
    /** Nothing logged for 14 days. */
    NO_RECENT_ACTIVITY,
    /** No length known (or played past the estimate). */
    NO_LENGTH,
}

data class FinishRange(val earliest: LocalDate, val latest: LocalDate)

data class Pace(
    val state: PaceState,
    /** Progress units per day, at your measured pace (null unless [state] is OK). */
    val perDay: Double? = null,
    val finish: FinishRange? = null,
    /** The days the estimate is based on (sessions, distinct days, logged minutes in the window). */
    val sessions: Int = 0,
    val days: Int = 0,
    val minutes: Int = 0,
    /** B20 closeout F04: a show still airing: the date is when you catch up with what is out, not when it ends. */
    val catchUp: Boolean = false,
)

object PaceRules {
    const val WINDOW_DAYS = 28
    const val SHORT_WINDOW_DAYS = 14
    const val MIN_SESSIONS = 3
    const val MIN_DAYS = 3
    const val MIN_MINUTES = 60
    const val INACTIVE_DAYS = 14
    /** Further away than this is "more than a year at this pace", never a date. */
    const val MAX_DAYS = 365

    /**
     * The progress unit of a title and how many are left: chapters, episodes, e-book percent, game hours (from the
     * estimate's range), or audiobook minutes when time left is known. [first] ≤ [second]. Null when unknown.
     * Shows still airing count the episodes that are out and not watched yet (catch-up), see [isCatchUp].
     */
    fun unitsLeft(i: Item, now: Long): Pair<Double, Double>? = when (i.type) {
        MediaType.MANGA -> Durations.chapters(i)?.let { (it - i.chapter).coerceAtLeast(0).toDouble().let { d -> d to d } }
        MediaType.AUDIOBOOK -> when {
            byMinutes(i) -> i.minutesLeft!!.coerceAtLeast(0).toDouble().let { it to it }
            else -> i.totalChapters?.takeIf { it > 0 }?.let { (it - i.chapter).coerceAtLeast(0).toDouble().let { d -> d to d } }
        }
        MediaType.EBOOK -> (100 - i.percent).coerceAtLeast(0).toDouble().let { it to it }
        MediaType.ANIME, MediaType.SERIES -> {
            val ep = Durations.episodes(i, Durations.whole(i, now))
            (if (ep.ongoing) ep.catchUp else ep.series ?: ep.season)?.toDouble()?.let { it to it }
        }
        MediaType.GAME -> Durations.left(i, now).left?.let { it.low / 60.0 to it.high / 60.0 }
    }

    /** True when the date for this title would be the catch-up with what is out (a show still airing). */
    fun isCatchUp(i: Item, now: Long): Boolean =
        (i.type == MediaType.ANIME || i.type == MediaType.SERIES) && Durations.episodes(i, Durations.whole(i, now)).ongoing

    private fun byMinutes(i: Item) = i.type == MediaType.AUDIOBOOK && i.minutesLeft != null && (i.totalMinutes ?: 0) > 0

    /**
     * One log as progress units. B20 closeout F04: only what was really recorded. A +1 records its units; a timer
     * records time only (units 0) except for games (hours) and audiobooks whose time left it lowers (minutes). A timer
     * session on a manga, a show or an e-book moves no progress, so it adds no units (it still counts as a session
     * and as time for the history rules).
     */
    fun unitsOf(i: Item, l: LogEntry): Double {
        val per = ProgressRules.minutesPerUnit(i).toDouble().coerceAtLeast(1.0)
        if (byMinutes(i)) return if (l.units > 0) l.units * per else if (l.kind == ProgressRules.KIND_TIMER) l.minutes.toDouble() else 0.0
        return if (l.units > 0) l.units else 0.0
    }

    fun of(i: Item, logs: List<LogEntry>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Pace {
        when {
            i.status == Status.FINISHED -> return Pace(PaceState.FINISHED)
            i.status == Status.ON_HOLD -> return Pace(PaceState.PAUSED)
            i.status == Status.UP_NEXT -> return Pace(PaceState.NOT_STARTED)
        }
        val today = DayRules.gameDay(now, zone)
        val mine = logs.filter { it.itemId == i.id && it.kind != "FINISH" && it.at <= now }
        val last = mine.maxOfOrNull { it.at }
        if (last == null || ChronoUnit.DAYS.between(DayRules.gameDay(last, zone), today) >= INACTIVE_DAYS)
            return Pace(if (last == null) PaceState.NOT_ENOUGH_HISTORY else PaceState.NO_RECENT_ACTIVITY)
        val from = today.minusDays((WINDOW_DAYS - 1).toLong())
        val window = mine.filter { !DayRules.gameDay(it.at, zone).isBefore(from) }
        val days = window.map { DayRules.gameDay(it.at, zone) }.toSet()
        val minutes = window.sumOf { it.minutes }
        val base = Pace(PaceState.NOT_ENOUGH_HISTORY, sessions = window.size, days = days.size, minutes = minutes)
        if (window.size < MIN_SESSIONS || days.size < MIN_DAYS || minutes < MIN_MINUTES) return base
        // D65 (closeout F04): a date only with a known length.
        if (Durations.whole(i, now) == null) return base.copy(state = PaceState.NO_LENGTH)
        val left = unitsLeft(i, now) ?: return base.copy(state = PaceState.NO_LENGTH)
        val catchUp = isCatchUp(i, now)
        // Two windows (4 weeks and 2 weeks), each from your first session in it, at least 7 days long: the range between
        // them is how much your pace varies. Days with nothing logged count (that is real life, not a deadline).
        fun rate(w: Int): Double? {
            val f = today.minusDays((w - 1).toLong())
            val ls = window.filter { !DayRules.gameDay(it.at, zone).isBefore(f) }
            if (ls.isEmpty()) return null
            val first = ls.minOf { DayRules.gameDay(it.at, zone) }
            val span = (ChronoUnit.DAYS.between(first, today) + 1).coerceIn(7, w.toLong())
            return ls.sumOf { unitsOf(i, it) } / span
        }
        val rates = listOfNotNull(rate(WINDOW_DAYS), rate(SHORT_WINDOW_DAYS)).filter { it > 0 && it.isFinite() }
        if (rates.isEmpty()) return base
        val fast = rates.max(); val slow = rates.min()
        val soon = ceil(left.first / fast).toLong().coerceAtLeast(0)
        val late = ceil(left.second / slow).toLong().coerceAtLeast(soon)
        if (soon > MAX_DAYS) return base.copy(state = PaceState.OK, perDay = rates.first(), finish = null, catchUp = catchUp)
        return base.copy(state = PaceState.OK, perDay = rates.first(), catchUp = catchUp, finish = FinishRange(today.plusDays(soon), today.plusDays(late.coerceAtMost(MAX_DAYS.toLong() * 2))))
    }

    // ------------------------------------------------------------------ words

    private val months = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
    private fun part(d: LocalDate) = when { d.dayOfMonth <= 10 -> "early"; d.dayOfMonth <= 20 -> "mid"; else -> "late" }
    private fun named(d: LocalDate, today: LocalDate) = "${part(d)}-${months[d.monthValue - 1]}" + if (d.year != today.year) " ${d.year}" else ""

    /**
     * The finish in words, at week precision at most: "this week", "in about 2 weeks (mid-January)", "between mid-January and
     * early March". Never an exact day, never a deadline.
     */
    fun finishText(p: Pace, today: LocalDate): String? {
        if (p.state != PaceState.OK) return null
        val f = p.finish ?: return "More than a year at this pace"
        val soon = ChronoUnit.DAYS.between(today, f.earliest)
        val late = ChronoUnit.DAYS.between(today, f.latest)
        val done = if (p.catchUp) "Caught up" else "Done"
        if (late <= 6) return if (p.catchUp) "Likely caught up this week at your pace" else "Likely done this week at your pace"
        if (late > MAX_DAYS) return "More than a year at this pace"
        val a = named(f.earliest, today); val b = named(f.latest, today)
        val weeks = if (late - soon <= 7) {
            val w = max(1, ((soon + late) / 2.0 / 7).roundToInt())
            "in about $w week" + if (w == 1) "" else "s"
        } else "in ${max(1, (soon / 7.0).roundToInt())}–${max(2, (late / 7.0).roundToInt())} weeks"
        return if (a == b) "$done around $a ($weeks at your pace)" else "$done between $a and $b ($weeks at your pace)"
    }

    /** Why there is no date, in plain words (null when there is a date or nothing to say). */
    fun whyNoDate(p: Pace, pastEstimate: Boolean = false): String? = when (p.state) {
        PaceState.OK, PaceState.FINISHED, PaceState.NOT_STARTED -> null
        PaceState.PAUSED -> "Paused: no finish date"
        PaceState.NOT_ENOUGH_HISTORY -> "Not enough history yet for a finish date (3 sessions on 3 days)"
        PaceState.NO_RECENT_ACTIVITY -> "No activity for 2 weeks: no finish date"
        PaceState.NO_LENGTH -> if (pastEstimate) "Played past the estimate: add a % or a new length for a finish date" else "Length unknown: no finish date"
    }
}

/** B20: the words for the title page and the Home card. Pure, so the wording is unit-tested. */
object LengthText {
    data class Lines(
        /** "About 30 h" / "22–48 h" / "Length unknown". */
        val length: String,
        /** "IGDB time to beat · reliable" (+ " · may be out of date"); null when unknown. */
        val source: String?,
        /** Time left by meaning: "Time left: 20–40 h", or for shows "This season: …", "Whole series: …", "Catch up: …". */
        val left: List<String>,
        /** "Done around mid-January (in about 6 weeks at your pace)". */
        val finish: String?,
        /** Why there is no date, when that is worth saying. */
        val why: String?,
    )

    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    fun of(i: Item, logs: List<LogEntry>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Lines {
        val info = Durations.whole(i, now)
        val tl = Durations.left(i, now)
        // C03: a show still airing without a known plan is never shown as the complete series.
        val length = info?.let { cap(Durations.text(it.whole)) + if (it.soFar) " aired so far" else if (i.type == MediaType.SERIES || i.type == MediaType.ANIME) " in all" else "" } ?: "Length unknown"
        val source = info?.let { listOfNotNull(it.source, it.confidence.label, if (it.stale) "may be out of date" else null, if (it.ongoing) "still running" else null).joinToString(" · ") }
        val left = buildList {
            if (i.status == Status.FINISHED) return@buildList
            if (i.type == MediaType.SERIES || i.type == MediaType.ANIME) {
                tl.season?.let { add("This season: " + leftText(it)) }
                tl.series?.let { if (it != tl.season) add("Whole series: " + leftText(it)) }
                tl.catchUp?.let { add("Catch up to the latest episode: " + leftText(it)) }
                if (isEmpty()) tl.left?.let { add("Time left: " + leftText(it)) }
            } else tl.left?.let { add("Time left: " + leftText(it)) }
            if (tl.pastEstimate) add("Played longer than the estimate")
        }
        val pace = PaceRules.of(i, logs, now, zone)
        val today = DayRules.gameDay(now, zone)
        return Lines(length, source, left, PaceRules.finishText(pace, today), PaceRules.whyNoDate(pace, tl.pastEstimate))
    }

    fun leftText(sp: Span): String = if (sp.high <= 0) "nothing left" else Durations.text(sp)

    /** One short line for a Home card, only when a finish can be said; otherwise nothing (no clutter). */
    fun home(i: Item, logs: List<LogEntry>, now: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
        if (i.status != Status.ACTIVE) return null
        val p = PaceRules.of(i, logs, now, zone)
        if (p.state != PaceState.OK) return null
        val f = p.finish ?: return null
        val today = DayRules.gameDay(now, zone)
        val late = ChronoUnit.DAYS.between(today, f.latest)
        if (late > PaceRules.MAX_DAYS) return null
        val done = if (p.catchUp) "Caught up" else "Done"
        if (late <= 6) return if (p.catchUp) "Likely caught up this week" else "Likely done this week"
        val soon = ChronoUnit.DAYS.between(today, f.earliest)
        val w1 = max(1, (soon / 7.0).roundToInt()); val w2 = max(w1, (late / 7.0).roundToInt())
        return if (w1 == w2) "$done in about $w1 week${if (w1 == 1) "" else "s"}" else "$done in $w1–$w2 weeks"
    }
}

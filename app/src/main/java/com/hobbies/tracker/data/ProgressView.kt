package com.hobbies.tracker.data

import kotlin.math.roundToInt

/** B13: whether the completion of a title is known, zero (not started) or unknown. */
enum class Completion { KNOWN, ZERO, UNKNOWN }

/**
 * B13: one clear way to show progress, used on Home, the Continue bar and the title page.
 * - Series and anime: the bar is the CURRENT SEASON ("This season (S2): 3 of 8 episodes"); the whole series is a separate line
 *   ("Whole series: 11 of 40 episodes · 28%"), or says what is unknown.
 * - Unknown completion (no total) has no bar fill and says so; zero ("Not started") is an empty bar with 0%.
 * - Games without a completion % show the playtime instead.
 * - Watched/read ("current") and the next episode or chapter ("next") are always named the same way.
 * Pure and Android-free, so every rule is unit-tested. It never changes the title.
 */
data class ProgressView(
    /** The main progress line: "Season 2 · Episode 3 of 8", "Chapter 731", "12h 30m played". */
    val main: String,
    /** The bar: 0..1, or null when the total is unknown. */
    val fraction: Float?,
    /** What the bar means, in words (also read by TalkBack): "This season (S2): 3 of 8 episodes · 38%". */
    val barLabel: String,
    val completion: Completion,
    /** What you watched/read last: "Watched S2 E3", "Read chapter 731", or null when not started. */
    val current: String?,
    /** The very next step: "Next episode: S2 E4", "Next chapter: 732", or null (games, e-books, finished). */
    val next: String?,
    /** A second fact: series progress for shows, time left for books, playtime for games with a %. */
    val extra: String?,
    /** A short one-line form for small places (Compact cards, the Continue bar): "S2 E3 of 8 · next E4". */
    val short: String,
) {
    companion object {
        fun of(i: Item): ProgressView = when (i.type) {
            MediaType.ANIME, MediaType.SERIES -> episodes(i)
            MediaType.MANGA -> chapters(i, "Read", "chapter")
            MediaType.AUDIOBOOK -> chapters(i, "Listened to", "chapter")
            MediaType.EBOOK -> ebook(i)
            MediaType.GAME -> game(i)
        }

        private fun pct(f: Float): Int = (f * 100).roundToInt().coerceIn(0, 100)

        /** B13-C01: episode counts per season by position; an empty, "?", zero or unreadable entry is unknown (null). */
        fun bySeason(seasonEpisodes: String?): List<Int?> =
            seasonEpisodes?.takeIf { it.isNotBlank() }?.split(",")?.map { it.trim().toIntOrNull()?.takeIf { n -> n > 0 } } ?: emptyList()

        private fun episodes(i: Item): ProgressView {
            // B13 closeout (B13-C01): the episode counts per season by position, with gaps and "?" kept as unknown (null),
            // so a missing season never shifts the others: "8,?,12" = S1 8, S2 unknown, S3 12. Every line below uses this
            // one list (this season, last season, next episode, whole series). Display only: the engine is unchanged.
            val bySeason: List<Int?> = bySeason(i.seasonEpisodes)
            val s = i.season.coerceAtLeast(1)
            val thisSeason = bySeason.getOrNull(s - 1)
            val e = i.episode.coerceAtLeast(0)
            val multi = i.type == MediaType.SERIES || s > 1 || bySeason.size > 1
            val seasonDone = thisSeason != null && e >= thisSeason
            // The last season by position (a known number of seasons, even when one of them has an unknown length).
            val lastSeason = bySeason.isNotEmpty() && s >= bySeason.size
            val main = buildString {
                if (multi) append("Season $s · ")
                append("Episode $e")
                thisSeason?.let { append(" of $it") }
            }
            val current = if (e > 0) "Watched S$s E$e" else if (s > 1) "Season ${s - 1} finished" else null
            val next = when {
                seasonDone && lastSeason -> null
                seasonDone -> "Next episode: S${s + 1} E1 (new season)"
                else -> "Next episode: S$s E${e + 1}"
            }
            val completion = when {
                s == 1 && e == 0 -> Completion.ZERO
                thisSeason == null -> Completion.UNKNOWN
                else -> Completion.KNOWN
            }
            // Zero always has an empty bar (0 %), unknown never has a fill, known is this season's share.
            val fraction = when (completion) {
                Completion.ZERO -> 0f
                Completion.UNKNOWN -> null
                Completion.KNOWN -> (e.toFloat() / thisSeason!!).coerceIn(0f, 1f)
            }
            // The bar is always THIS SEASON; its label says so whenever there is more than one season.
            val season = if (multi) "This season (S$s): " else ""
            val barLabel = when (completion) {
                Completion.ZERO -> "Not started · " + (thisSeason?.let { "0 of $it episodes · 0%" } ?: "0% · length unknown")
                Completion.UNKNOWN -> if (multi) "${season}length unknown" else "Length unknown"
                Completion.KNOWN -> "$season$e of $thisSeason episodes · ${pct(fraction!!)}%"
            }
            // The whole series is its own line, never the bar. Known only when every season up to the last is known.
            val beforeKnown = s == 1 || (bySeason.size >= s - 1 && bySeason.take(s - 1).all { it != null })
            val allKnown = bySeason.isNotEmpty() && bySeason.size >= s && bySeason.all { it != null }
            val total = if (allKnown) bySeason.sumOf { it!! } else 0
            val extra = when {
                !multi || (bySeason.size == 1 && s == 1 && allKnown) -> null
                allKnown && total > 0 -> {
                    val watched = (bySeason.take(s - 1).sumOf { it!! } + e).coerceAtMost(total)
                    "Whole series: $watched of $total episodes · ${pct(watched.toFloat() / total)}%"
                }
                beforeKnown && (s > 1 || e > 0) -> "Whole series: ${bySeason.take(s - 1).sumOf { it ?: 0 } + e} episodes watched · total unknown"
                else -> "Whole series: total unknown"
            }
            val short = when {
                seasonDone && lastSeason -> "S$s E$e · all caught up"
                seasonDone -> "S$s done · next S${s + 1} E1"
                else -> "S$s E$e" + (thisSeason?.let { " of $it" } ?: "") + " · next E${e + 1}"
            }
            return ProgressView(main, fraction, barLabel, completion, current, next, extra, short)
        }

        private fun chapters(i: Item, did: String, unit: String): ProgressView {
            val c = i.chapter.coerceAtLeast(0)
            val total = i.totalChapters?.takeIf { it > 0 }
            // Audiobooks: time left is the better measure when it is known.
            val byTime = i.type == MediaType.AUDIOBOOK && i.minutesLeft != null && (i.totalMinutes ?: 0) > 0
            val fraction = when {
                byTime -> (1f - i.minutesLeft!!.toFloat() / i.totalMinutes!!).coerceIn(0f, 1f)
                total != null -> (c.toFloat() / total).coerceIn(0f, 1f)
                else -> null
            }
            val main = if (c == 0) "Not started" + (total?.let { " · $it chapters" } ?: "") else "Chapter $c" + (total?.let { " of $it" } ?: "")
            val done = total != null && c >= total
            val completion = when {
                c == 0 && (fraction == null || fraction == 0f) -> Completion.ZERO
                fraction == null -> Completion.UNKNOWN
                else -> Completion.KNOWN
            }
            val verb = if (i.type == MediaType.AUDIOBOOK) "listened" else "read"
            val barLabel = when {
                completion == Completion.ZERO -> "Not started · 0%"
                fraction == null -> "Total chapters unknown"
                else -> "${pct(fraction)}% $verb"
            }
            val left = i.minutesLeft?.let { "${Progress.duration(it)} left" }
            return ProgressView(
                main = main, fraction = if (completion == Completion.ZERO && fraction == null) 0f else fraction, barLabel = barLabel, completion = completion,
                current = if (c > 0) "$did $unit $c" else null,
                next = if (done) null else "Next $unit: ${c + 1}",
                extra = left,
                short = (if (c == 0) "Not started" else "Ch $c" + (total?.let { "/$it" } ?: "")) +
                    (left?.let { " · $it" } ?: if (done) "" else " · next ${c + 1}"),
            )
        }

        private fun ebook(i: Item): ProgressView {
            val p = i.percent.coerceIn(0, 100)
            val left = i.minutesLeft?.let { "${Progress.duration(it)} left" }
            return ProgressView(
                main = if (p == 0) "Not started" else "$p% read",
                fraction = p / 100f,
                barLabel = if (p == 0) "Not started · 0%" else "$p% read",
                completion = if (p == 0) Completion.ZERO else Completion.KNOWN,
                current = null, next = null, extra = left,
                short = (if (p == 0) "Not started" else "$p% read") + (left?.let { " · $it" } ?: ""),
            )
        }

        private fun game(i: Item): ProgressView {
            val played = Progress.hours(i.hoursPlayed)
            val p = i.percent.coerceIn(0, 100)
            return when {
                p > 0 -> ProgressView(
                    main = "$p% complete", fraction = p / 100f, barLabel = "$p% complete", completion = Completion.KNOWN,
                    current = null, next = null, extra = played, short = "$p% · $played",
                )
                i.hoursPlayed > 0.0 -> ProgressView(
                    // Completion unknown: the playtime is the progress.
                    main = played, fraction = null, barLabel = "Completion unknown · $played", completion = Completion.UNKNOWN,
                    current = null, next = null, extra = null, short = "$played · % unknown",
                )
                else -> ProgressView(
                    main = "Not started", fraction = 0f, barLabel = "Not started · 0h played", completion = Completion.ZERO,
                    current = null, next = null, extra = null, short = "Not started",
                )
            }
        }
    }
}

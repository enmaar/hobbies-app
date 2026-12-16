package com.hobbies.tracker.widget

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.rpg.DayWins

/**
 * P7-07 (D463): one shared wording table for widgets and the progress notifications, design §3 "Wording":
 * "12 of 40 chapters", "about 3 h left (estimated)", "measured by Steam". Plain Kotlin, so unit tests can check it.
 *
 * Privacy (rule 16, design §3): it only ever reads a hobby [Item] or the streak tier, never a habit, prayer or private-box
 * record, and never story text, so nothing private or past the canon can reach a home screen.
 */
object WidgetWording {
    /** How far along: "12 of 40 chapters", "Chapter 12", "34% read", "12 h played", "S2 · Episode 5 of 12". */
    fun progress(i: Item): String = when (i.type) {
        MediaType.AUDIOBOOK, MediaType.MANGA ->
            i.totalChapters?.takeIf { it > 0 }?.let { "${i.chapter} of $it ${plural(it, "chapter")}" } ?: "Chapter ${i.chapter}"
        MediaType.EBOOK -> if (i.percent <= 0) "Not started" else "${i.percent.coerceAtMost(100)}% read"
        MediaType.GAME -> if (i.hoursPlayed <= 0.0) "Not started"
            else "${hours(i.hoursPlayed)} played" + (i.percent.takeIf { it in 1..100 }?.let { " · $it%" } ?: "")
        MediaType.ANIME, MediaType.SERIES -> buildString {
            if (i.type == MediaType.SERIES || i.season > 1 || i.seasonCounts.size > 1) append("S${i.season} · ")
            append("Episode ${i.episode}")
            i.episodesThisSeason?.takeIf { it > 0 }?.let { append(" of $it") }
        }
    }

    /**
     * Time left. A stored figure ([Item.minutesLeft], typed or synced) is shown as it is ("3 h 10 min left"); otherwise an
     * estimate from what is left times the usual minutes per step, always marked: "about 3 h left (estimated)".
     * Null when nothing is known (games, no total).
     */
    fun left(i: Item): String? {
        i.minutesLeft?.takeIf { it >= 0 }?.let { return "${exact(it)} left" }
        val units: Double = when (i.type) {
            MediaType.AUDIOBOOK, MediaType.MANGA -> i.totalChapters?.let { (it - i.chapter).toDouble() } ?: return null
            MediaType.EBOOK -> (100 - i.percent).toDouble()
            MediaType.ANIME, MediaType.SERIES -> i.episodesThisSeason?.let { (it - i.episode).toDouble() } ?: return null
            MediaType.GAME -> return null
        }
        if (units <= 0.0) return null
        val minutes = (units * ProgressRules.minutesPerUnit(i)).toInt()
        return "about ${rounded(minutes)} left (estimated)"
    }

    /**
     * The one progress line widgets and notifications show (D463): how far along, then the time left when known
     * ("4 of 10 chapters · 2 h 5 min left", "34% read · about 1.5 h left (estimated)", "12 h played · 40%").
     */
    fun line(i: Item): String = listOfNotNull(progress(i), left(i)).joinToString(" · ")

    /** Where a number comes from, when an app measured it: "measured by Steam". Null for what the owner logged. */
    fun source(i: Item): String? = when (i.linkSource) {
        "steam" -> if (i.type == MediaType.GAME) "measured by Steam" else null
        "psn" -> if (i.type == MediaType.GAME) "measured by PlayStation" else null
        "listen" -> "from Listen"
        "trakt" -> "from Trakt"
        "anilist" -> "from AniList"
        else -> null
    }

    /**
     * The streak line (I12 consumer). Only version [DayWins.RULE_VERSION] of the tier is understood; any other version
     * (a newer app's rules) shows the plain day count, never a wrong badge (design §3).
     */
    fun streak(t: DayWins.StreakTier): String {
        val days = "🔥 ${t.days} ${plural(t.days, "day")}"
        if (t.version != DayWins.RULE_VERSION || t.tier == DayWins.Tier.NONE) return days
        return "$days · ${t.tier.emoji} ${t.tier.label}"
    }

    /** Just the badge, for tight spots ("🥈 Silver"); null without a tier or with a newer rule version. */
    fun tierBadge(t: DayWins.StreakTier): String? =
        if (t.version != DayWins.RULE_VERSION || t.tier == DayWins.Tier.NONE) null else "${t.tier.emoji} ${t.tier.label}"

    fun plural(n: Int, word: String) = if (n == 1) word else word + "s"

    /** "45 min", "3 h", "3 h 10 min". */
    fun exact(minutes: Int): String {
        val h = minutes / 60; val m = minutes % 60
        return when { h == 0 -> "$m min"; m == 0 -> "$h h"; else -> "$h h $m min" }
    }

    /** An estimate is never shown more precisely than it is: under an hour to 5 min, then to the half hour. */
    fun rounded(minutes: Int): String = when {
        minutes < 60 -> "${((minutes + 4) / 5 * 5).coerceAtLeast(5)} min"
        else -> {
            val halves = (minutes + 15) / 30
            if (halves % 2 == 0) "${halves / 2} h" else "${halves / 2}.5 h"
        }
    }

    /** "12 h", "1.5 h", "40 min" played. */
    fun hours(h: Double): String = when {
        h < 1.0 -> "${(h * 60).toInt()} min"
        h < 10.0 && (h * 2).toInt() % 2 == 1 -> "${(h * 2).toInt() / 2}.5 h"
        else -> "${h.toInt()} h"
    }
}

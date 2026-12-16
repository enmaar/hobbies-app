package com.hobbies.tracker.data

import kotlin.math.roundToInt

object Progress {
    /** 0..1 when we know the total, otherwise null. */
    fun fraction(i: Item): Float? = when (i.type) {
        MediaType.AUDIOBOOK -> when {
            i.minutesLeft != null && (i.totalMinutes ?: 0) > 0 ->
                1f - i.minutesLeft.toFloat() / i.totalMinutes!!
            (i.totalChapters ?: 0) > 0 -> i.chapter.toFloat() / i.totalChapters!!
            else -> null
        }
        MediaType.MANGA -> i.totalChapters?.takeIf { it > 0 }?.let { i.chapter.toFloat() / it }
        MediaType.EBOOK -> i.percent / 100f
        MediaType.GAME -> if (i.percent > 0) i.percent / 100f else null
        MediaType.ANIME, MediaType.SERIES -> {
            val counts = i.seasonCounts
            if (counts.isNotEmpty() && counts.sum() > 0) {
                val watched = counts.take((i.season - 1).coerceAtLeast(0)).sum() + i.episode
                watched.toFloat() / counts.sum()
            } else i.episodesThisSeason?.let { i.episode.toFloat() / it }
        }
    }?.coerceIn(0f, 1f)

    fun main(i: Item): String = when (i.type) {
        MediaType.AUDIOBOOK -> buildString {
            append("Chapter ${i.chapter}")
            i.totalChapters?.let { append(" of $it") }
        }
        MediaType.EBOOK -> if (i.percent == 0) "Not started" else "${i.percent}% read"
        MediaType.MANGA -> buildString {
            append("Chapter ${i.chapter}")
            i.totalChapters?.let { append(" of $it") }
        }
        MediaType.GAME -> buildString {
            append(hours(i.hoursPlayed))
            if (i.percent > 0) append(" · ${i.percent}%")
        }
        MediaType.ANIME, MediaType.SERIES -> buildString {
            if (i.type == MediaType.SERIES || i.season > 1 || i.seasonCounts.size > 1) append("Season ${i.season} · ")
            append("Episode ${i.episode}")
            i.episodesThisSeason?.let { append(" of $it") }
        }
    }

    fun short(i: Item): String = when (i.type) {
        MediaType.AUDIOBOOK -> i.minutesLeft?.let { "Ch ${i.chapter} · ${duration(it)} left" } ?: "Ch ${i.chapter}" + (i.totalChapters?.let { "/$it" } ?: "")
        MediaType.EBOOK -> "${i.percent}%" + (i.minutesLeft?.let { " · ${duration(it)} left" } ?: "")
        MediaType.MANGA -> "Ch ${i.chapter}" + (i.totalChapters?.let { "/$it" } ?: "")
        MediaType.GAME -> hours(i.hoursPlayed) + if (i.percent > 0) " · ${i.percent}%" else ""
        MediaType.ANIME, MediaType.SERIES -> "S${i.season} E${i.episode}" + (i.episodesThisSeason?.let { "/$it" } ?: "")
    }

    fun extra(i: Item): String? = when (i.type) {
        MediaType.AUDIOBOOK, MediaType.EBOOK -> i.minutesLeft?.let { "${duration(it)} left" }
        else -> null
    }

    fun hours(h: Double): String {
        if (h <= 0.0) return "Not started"
        // Round the total minutes first, so 1.999 h carries to "2h played", never "1h 60m" (DEFERRED T-1).
        val total = (h * 60).roundToInt()
        val whole = total / 60
        val mins = total % 60
        return when {
            whole == 0 -> "${mins}m played"
            mins == 0 -> "${whole}h played"
            else -> "${whole}h ${mins}m played"
        }
    }

    fun duration(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }

    /** True when the item looks complete after the latest step. */
    fun atEnd(i: Item): Boolean = when (i.type) {
        MediaType.AUDIOBOOK -> (i.totalChapters != null && i.chapter >= i.totalChapters) || (i.minutesLeft == 0)
        MediaType.MANGA -> i.totalChapters != null && i.chapter >= i.totalChapters
        MediaType.EBOOK -> i.percent >= 100
        MediaType.GAME -> i.percent >= 100
        MediaType.ANIME, MediaType.SERIES -> {
            val counts = i.seasonCounts
            val thisSeason = i.episodesThisSeason
            counts.isNotEmpty() && i.season >= counts.size && thisSeason != null && i.episode >= thisSeason
        }
    }
}

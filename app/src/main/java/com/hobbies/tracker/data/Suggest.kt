package com.hobbies.tracker.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Picks the moment that fits right now. It learns from when you actually logged each moment
 * (same part of the day, weekday vs weekend, last 60 days) and falls back to sensible clock rules.
 */
object Suggest {
    data class Pick(val moment: Moment, val reason: String, val learned: Boolean)

    fun pick(active: Set<Moment>, logs: List<LogEntry>, now: LocalDateTime = LocalDateTime.now(), nowMillis: Long = System.currentTimeMillis()): Pick {
        val candidates = active - Moment.CAR // you can't read a suggestion while driving
        learned(candidates, logs, now, nowMillis)?.let { return it }
        val m = clockGuess(candidates.ifEmpty { active }, now)
        return Pick(m, reason(m), false)
    }

    /**
     * P4-03 (D103, DEF-27): [pick] that never falls back to a moment outside [moments]: null when there is nothing but the
     * car (or nothing at all), so no hidden, switched-off or car moment is ever guessed. [moments] must already be the
     * eligible ones ([WhatNow.suggestable]).
     */
    fun pickOrNull(moments: Set<Moment>, logs: List<LogEntry>, now: LocalDateTime = LocalDateTime.now(), nowMillis: Long = System.currentTimeMillis()): Pick? =
        if ((moments - Moment.CAR).isEmpty()) null
        // P4-03 closeout F04: the answer is always one of [moments] (pick() already guarantees it for a non-empty set;
        // this keeps it true by construction, whatever pick() becomes).
        else pick(moments - Moment.CAR, logs, now, nowMillis).takeIf { it.moment in moments && it.moment != Moment.CAR }

    private fun isWeekend(t: LocalDateTime) = t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY

    private fun learned(candidates: Set<Moment>, logs: List<LogEntry>, now: LocalDateTime, nowMillis: Long): Pick? {
        if (candidates.isEmpty()) return null
        val zone = ZoneId.systemDefault()
        val since = nowMillis - 60L * 24 * 3600 * 1000
        val weekend = isWeekend(now)
        val score = mutableMapOf<Moment, Double>()
        for (l in logs) {
            if (l.at < since || l.kind == "FINISH" || l.moment !in candidates) continue
            val t = Instant.ofEpochMilli(l.at).atZone(zone).toLocalDateTime()
            val diff = Math.floorMod(t.hour - now.hour + 12, 24) - 12 // -12..11 hours apart
            if (kotlin.math.abs(diff) > 1) continue
            val w = (if (diff == 0) 1.0 else 0.5) * (if (isWeekend(t) == weekend) 1.0 else 0.4)
            score[l.moment] = (score[l.moment] ?: 0.0) + w
        }
        val best = score.maxByOrNull { it.value } ?: return null
        if (best.value < 3.0) return null
        val m = best.key
        val part = when (now.hour) { in 5..11 -> "in the morning"; in 12..17 -> "in the afternoon"; in 18..21 -> "in the evening"; else -> "around this time" }
        val what = when (m) {
            Moment.QUICK -> "read some manga"
            Moment.KOBO -> "read on your Kobo"
            Moment.DECK -> "play on the Steam Deck"
            Moment.BIG_SCREEN -> "play on the big screen"
            Moment.BEDTIME -> "watch an episode"
            Moment.CAR -> "listen in the car"
        }
        return Pick(m, "You usually $what $part${if (weekend) " on weekends" else ""}.", true)
    }

    fun clockGuess(active: Set<Moment>, now: LocalDateTime): Moment {
        val h = now.hour
        val order = when {
            h >= 21 || h < 4 -> listOf(Moment.BEDTIME, Moment.KOBO, Moment.QUICK)
            isWeekend(now) && h in 12..20 -> listOf(Moment.BIG_SCREEN, Moment.DECK, Moment.QUICK)
            h in 17..20 -> listOf(Moment.DECK, Moment.BIG_SCREEN, Moment.QUICK)
            else -> listOf(Moment.QUICK, Moment.KOBO, Moment.DECK)
        }
        return order.firstOrNull { it in active } ?: active.firstOrNull() ?: order.first()
    }

    /** The very next step of a title, in its own unit: "Chapter 732", "S5 E2", "41% read". */
    fun nextStep(i: Item): String = when (i.type) {
        MediaType.MANGA, MediaType.AUDIOBOOK -> "Chapter ${i.chapter + 1}"
        MediaType.ANIME, MediaType.SERIES -> {
            val inSeason = i.episodesThisSeason
            val nextSeason = inSeason != null && i.episode >= inSeason && i.season < i.seasonCounts.size
            if (nextSeason) "S${i.season + 1} E1" else "S${i.season} E${i.episode + 1}"
        }
        MediaType.EBOOK -> if (i.percent == 0) "Start reading" else "${i.percent}% read"
        MediaType.GAME -> if (i.hoursPlayed <= 0.0) "First session" else Progress.hours(i.hoursPlayed)
    }

    /** About how long one step takes, so a small start feels small. */
    fun stepMinutes(i: Item): Int = when (i.type) {
        MediaType.ANIME, MediaType.SERIES -> i.episodeMinutes ?: i.type.defaultMinutes
        else -> i.type.defaultMinutes
    }

    /** One line that pulls you into the story: "Chapter 732 · about 6 min". */
    fun story(i: Item): String = when (i.type) {
        MediaType.GAME -> "${nextStep(i)} · pick up where you left off"
        MediaType.EBOOK -> "${nextStep(i)} · about ${stepMinutes(i)} min a session"
        else -> "${nextStep(i)} · about ${stepMinutes(i)} min"
    }

    /**
     * Which hobby the scroll pop-ups offer. By day that's always your manga.
     * From your bedtime until the 04:00 reset it's your Kobo book, or simply putting the phone down,
     * so the pop-up never pulls you into more screen time at night.
     */
    fun interceptMoment(now: java.time.LocalTime, bedtimeHour: Int, bedtimeMinute: Int, hasKobo: Boolean): Moment {
        val mins = now.hour * 60 + now.minute
        val bed = bedtimeHour * 60 + bedtimeMinute
        val night = mins < 4 * 60 || (bed >= 12 * 60 && mins >= bed)
        return when {
            !night -> Moment.QUICK
            hasKobo -> Moment.KOBO
            else -> Moment.BEDTIME
        }
    }

    fun reason(m: Moment): String = when (m) {
        Moment.BEDTIME -> "It's getting late. Get cozy for an episode or two."
        Moment.BIG_SCREEN -> "You've got time. Fire up a game from the shelf."
        Moment.DECK -> "Evening at home: perfect for some RPG on the Deck."
        Moment.QUICK -> "A few minutes free? A chapter beats a scroll."
        Moment.KOBO -> "Some quiet time? Curl up with your Kobo."
        Moment.CAR -> "On the road? Pick up your audiobook."
    }
}

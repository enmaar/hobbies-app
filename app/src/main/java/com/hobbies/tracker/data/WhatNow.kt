package com.hobbies.tracker.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.min

/**
 * B22 (D75/D76): the adaptive "What now?". It ranks your current picks (one per moment, never anything else) and says
 * in one or two plain reasons why the top one fits. Pure and deterministic: everything it looks at is passed in.
 *
 * Parts of the score:
 * - **Habit**: when you usually log each moment (last 60 days, same hour ±1, weekday vs weekend), plus a weak clock prior.
 * - **Time** (only when you pick a time chip): does one step of the title fit?
 * - **Mood** (only when you pick a mood chip): the title's tags ([Tags]).
 * - **Momentum**: progress in the last 3 days. **Almost done**: 85 %+ through or 3 steps or fewer left.
 * - **Gentle return**: only a tiny nudge for a pick untouched for 14+ days.
 * Nothing pushes variety: without "Something new" the same habit wins every time.
 *
 * Safety (D76): the car is never a candidate; moments hidden from Home are left out; set-aside titles never count;
 * from bedtime until the 04:00 reset only Bedtime and Kobo are ranked (when one of them has a pick).
 * P4-03 (D102/D103): switched-off moments (Kobo by default) are left out like hidden ones (callers pass
 * [UiPrefs.outMoments]); when nothing is eligible the answer is "nothing", never a guess outside the eligible set.
 */
object WhatNow {
    enum class Time(val minutes: Int, val label: String) {
        M5(5, "5 min"), M15(15, "15 min"), M30(30, "30 min"), H1(60, "1 h+"),
    }

    enum class Mood(val emoji: String, val label: String) {
        COZY("😌", "Cozy"), INTENSE("🔥", "Intense"), LIGHT("😂", "Light"), TIRED("🥱", "Tired"), NEW("✨", "Something new"),
    }

    /** What you told the sheet (nothing is ever saved). */
    data class Ask(val time: Time? = null, val mood: Mood? = null)

    data class Ranked(val item: Item, val score: Double, val reasons: List<String>) {
        val moment: Moment get() = item.moment
        val reason: String get() = reasons.joinToString(" · ")
    }

    private const val DAY = 24L * 3600 * 1000
    /** A mood you asked for weighs a bit more than the strongest habit (max 3.2), so asking really changes the pick. */
    private const val MATCH = 3.5

    /**
     * P4-03 (D102): the one eligibility rule. The moments that may be suggested at all: they have a current pick that is
     * not set aside, they are not the car, and they are not in [out] (hidden from Home or switched off). Every one-tap
     * pick (Continue bar, What now with Smart on or off, Now widget, Quick Settings tile) uses exactly this set.
     */
    fun suggestable(items: List<Item>, out: Set<Moment>): Set<Moment> =
        items.filter { it.status == Status.ACTIVE && !it.setAside && it.moment != Moment.CAR && it.moment !in out }.map { it.moment }.toSet()

    /** The moments that may be suggested now (car and hidden moments out; at night only Bedtime/Kobo when they have a pick). */
    fun candidates(items: List<Item>, hidden: Set<Moment>, now: LocalDateTime, bedtimeMinutes: Int?): List<Item> {
        val picks = items.filter { it.status == Status.ACTIVE && !it.setAside && it.moment != Moment.CAR && it.moment !in hidden }
            .groupBy { it.moment }.map { (_, l) -> l.minByOrNull { it.id }!! }
        if (!isNight(now, bedtimeMinutes)) return picks
        val calm = picks.filter { it.moment == Moment.BEDTIME || it.moment == Moment.KOBO }
        return calm.ifEmpty { picks }
    }

    /** From bedtime (an evening time; otherwise 21:00) until the 04:00 reset. */
    fun isNight(now: LocalDateTime, bedtimeMinutes: Int?): Boolean {
        val mins = now.hour * 60 + now.minute
        val bed = bedtimeMinutes?.takeIf { it >= 18 * 60 } ?: (21 * 60)
        return mins < 4 * 60 || mins >= bed
    }

    fun rank(
        items: List<Item>,
        logs: List<LogEntry>,
        ask: Ask = Ask(),
        now: LocalDateTime,
        nowMillis: Long,
        zone: ZoneId,
        hidden: Set<Moment> = emptySet(),
        bedtimeMinutes: Int? = null,
    ): List<Ranked> {
        val cands = candidates(items, hidden, now, bedtimeMinutes)
        if (cands.isEmpty()) return emptyList()
        val habit = habitScores(cands.map { it.moment }.toSet(), logs, now, nowMillis, zone)
        val prior = clockPrior(now)
        val lastByItem = HashMap<Long, Long>()
        val recentCount = HashMap<Long, Int>()
        for (l in logs) {
            if (l.kind == "FINISH") continue
            if (l.at > (lastByItem[l.itemId] ?: Long.MIN_VALUE)) lastByItem[l.itemId] = l.at
            if (l.at in (nowMillis - 3 * DAY)..nowMillis) recentCount[l.itemId] = (recentCount[l.itemId] ?: 0) + 1
        }
        return cands.map { i ->
            val parts = ArrayList<Pair<Double, String?>>() // points, reason (null = no reason to show)
            val h = habit[i.moment] ?: 0.0
            parts += min(h, 8.0) * 0.4 to (if (h >= 3.0) habitReason(i.moment, now) else null)
            parts += (prior[i.moment] ?: 0.0) to null

            val last = listOfNotNull(lastByItem[i.id], i.lastActivityAt).maxOrNull()
            val idleDays = last?.let { (nowMillis - it) / DAY }
            val step = stepNeed(i)

            ask.time?.let { t ->
                // A little slack (a 6-minute chapter still fits "5 min"); clearly too long drops strongly, never out.
                parts += when {
                    step * 4 <= t.minutes * 5 -> 2.0 to "Fits ${t.label.removeSuffix("+")}"
                    step * 4 <= t.minutes * 7 -> -1.0 to null
                    else -> -4.0 to null
                }
            }

            ask.mood?.let { m -> parts += moodPoints(i, m, step, idleDays) }

            if (ask.mood != Mood.NEW && (recentCount[i.id] ?: 0) > 0) parts += 1.0 to "You're on a roll"

            almostDone(i, nowMillis)?.let { parts += 1.5 to it }

            if (idleDays != null && idleDays >= 14 && ask.mood != Mood.NEW) parts += 0.3 to "Been a while. Pick it back up?"

            val score = parts.sumOf { it.first }
            val reasons = parts.filter { it.first > 0 && it.second != null }.sortedByDescending { it.first }.map { it.second!! }.distinct().take(2)
            Ranked(i, score, reasons.ifEmpty { listOf(Suggest.reason(i.moment)) })
        }.sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.moment.ordinal })
    }

    /** Minutes one sitting needs: a chapter, an episode, a reading session, a game session. */
    fun stepNeed(i: Item): Int = when {
        i.moment == Moment.BIG_SCREEN -> 60
        i.type == MediaType.GAME -> 30
        i.type == MediaType.EBOOK -> 15
        // P4-04 (D115, DEF-28): a show's looked-up minutes per episode when you entered none (yours always win).
        i.type == MediaType.ANIME || i.type == MediaType.SERIES -> Durations.episodeMinutes(i) ?: i.type.defaultMinutes
        else -> Suggest.stepMinutes(i)
    }

    private fun moodPoints(i: Item, m: Mood, step: Int, idleDays: Long?): Pair<Double, String?> {
        val tags = Tags.parse(i.tags)
        fun has(vararg t: String) = t.any { it in tags }
        val own = Tags.normalize(m.label) in tags
        return when (m) {
            Mood.COZY -> when {
                has("cozy", "comfort rewatch") || own -> MATCH to "Nice and cozy"
                has("intense") -> -1.5 to null
                else -> 0.0 to null
            }
            Mood.INTENSE -> if (has("intense") || own) MATCH to "Something intense" else 0.0 to null
            Mood.LIGHT -> when {
                has("funny", "short", "light") || own -> MATCH to "Light and easy"
                has("intense", "emotional") -> -1.5 to null
                else -> 0.0 to null
            }
            Mood.TIRED -> {
                var p = 0.0
                if (has("cozy", "comfort rewatch", "short", "funny") || own) p += 2.5
                if (has("intense")) p -= 3.0
                if (step <= 25) p += 1.0
                if (step >= 30) p -= 0.5 // a whole game session asks more of a tired mind than an episode
                p to (if (p > 0) "Easy on a tired mind" else null)
            }
            Mood.NEW -> when {
                own -> MATCH to "Something fresh"
                Progress.fraction(i)?.let { it <= 0f } ?: (i.chapter == 0 && i.episode == 0 && i.hoursPlayed <= 0.0 && i.percent == 0) -> MATCH to "Something fresh"
                idleDays == null || idleDays >= 7 -> MATCH to "Something fresh"
                idleDays <= 1 -> -1.5 to null
                else -> 0.0 to null
            }
        }
    }

    /**
     * "Only 2 chapters left" / "Almost done" when 3 steps or fewer, or 85 % or more, remain to the known end.
     *
     * P4-04 (D115, DEF-28): your own numbers decide first, exactly as before. Only when they say nothing, the B20 look-up
     * data is used ([Durations]): chapters out (not while the source says more are coming), the aired / planned episodes
     * (a show still airing without a known plan never gets a count), and for games a whole length that is your own or
     * a HIGH / MEDIUM confidence look-up. A missing or LOW-confidence length makes no claim (unknown stays unknown).
     */
    fun almostDone(i: Item, now: Long = System.currentTimeMillis()): String? {
        if (i.status == Status.FINISHED) return null
        val unit = when (i.type) {
            MediaType.ANIME, MediaType.SERIES -> "episode"
            else -> "chapter"
        }
        fun leftText(left: Int?): String? = if (left != null && left in 1..3) "Only $left $unit${if (left == 1) "" else "s"} left" else null
        fun fractionText(f: Float?): String? = if (f != null && f >= 0.85f && f < 1f) "Almost done" else null

        // 1. Your own numbers (the B22 rule, unchanged).
        val ownLeft: Int? = when (i.type) {
            MediaType.MANGA, MediaType.AUDIOBOOK -> i.totalChapters?.takeIf { it > 0 }?.let { it - i.chapter }
            MediaType.ANIME, MediaType.SERIES -> i.seasonCounts.takeIf { it.isNotEmpty() && it.sum() > 0 }?.let { c -> c.sum() - (c.take((i.season - 1).coerceAtLeast(0)).sum() + i.episode) }
            else -> null
        }
        leftText(ownLeft)?.let { return it }
        val ownFraction = Progress.fraction(i)
        fractionText(ownFraction)?.let { return it }
        if (ownLeft != null || ownFraction != null) return null

        // 2. Nothing of your own: the look-up data, honestly.
        val ongoing = i.length?.ongoing == true
        return when (i.type) {
            MediaType.MANGA, MediaType.AUDIOBOOK -> {
                val total = i.length?.chapters?.takeIf { it > 0 && !ongoing } ?: return null
                leftText(total - i.chapter) ?: fractionText(i.chapter.toFloat() / total)
            }
            MediaType.ANIME, MediaType.SERIES -> {
                val series = Durations.episodes(i, Durations.whole(i, now)).series ?: return null
                leftText(series)
            }
            MediaType.GAME -> {
                val info = Durations.whole(i, now) ?: return null
                if (!info.manual && info.confidence == Confidence.LOW) return null
                val whole = info.whole.minutes.takeIf { it > 0 } ?: return null
                fractionText((i.hoursPlayed * 60 / whole).toFloat())
            }
            MediaType.EBOOK -> null
        }
    }

    private fun isWeekend(t: LocalDateTime) = t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY

    /** The existing 60-day habit learning (B07), as a score per moment. */
    fun habitScores(moments: Set<Moment>, logs: List<LogEntry>, now: LocalDateTime, nowMillis: Long, zone: ZoneId): Map<Moment, Double> {
        val since = nowMillis - 60 * DAY
        val weekend = isWeekend(now)
        val score = HashMap<Moment, Double>()
        for (l in logs) {
            if (l.at < since || l.at > nowMillis || l.kind == "FINISH" || l.moment !in moments) continue
            val t = Instant.ofEpochMilli(l.at).atZone(zone).toLocalDateTime()
            val diff = Math.floorMod(t.hour - now.hour + 12, 24) - 12
            if (abs(diff) > 1) continue
            val w = (if (diff == 0) 1.0 else 0.5) * (if (isWeekend(t) == weekend) 1.0 else 0.4)
            score[l.moment] = (score[l.moment] ?: 0.0) + w
        }
        return score
    }

    /** A weak prior from the clock (the old fallback order), so no history still gives a sensible pick. */
    private fun clockPrior(now: LocalDateTime): Map<Moment, Double> {
        val h = now.hour
        val order = when {
            h >= 21 || h < 4 -> listOf(Moment.BEDTIME, Moment.KOBO, Moment.QUICK)
            isWeekend(now) && h in 12..20 -> listOf(Moment.BIG_SCREEN, Moment.DECK, Moment.QUICK)
            h in 17..20 -> listOf(Moment.DECK, Moment.BIG_SCREEN, Moment.QUICK)
            else -> listOf(Moment.QUICK, Moment.KOBO, Moment.DECK)
        }
        return order.mapIndexed { n, m -> m to (1.2 - 0.4 * n) }.toMap()
    }

    private fun habitReason(m: Moment, now: LocalDateTime): String {
        val part = when (now.hour) { in 5..11 -> "in the morning"; in 12..17 -> "in the afternoon"; in 18..21 -> "in the evening"; else -> "around this time" }
        val what = when (m) {
            Moment.QUICK -> "read some manga"
            Moment.KOBO -> "read on your Kobo"
            Moment.DECK -> "play on the Steam Deck"
            Moment.BIG_SCREEN -> "play on the big screen"
            Moment.BEDTIME -> "watch an episode"
            Moment.CAR -> "listen in the car"
        }
        return "You usually $what $part${if (isWeekend(now)) " on weekends" else ""}"
    }

    /**
     * The one-tap pick (Continue bar, shortcut, widget): the smart ranker with no questions when [smart] is on,
     * otherwise exactly the pre-B22 suggestion (moment habit + clock rule). null when nothing can be suggested.
     */
    fun quickPick(
        items: List<Item>, logs: List<LogEntry>, smart: Boolean, hidden: Set<Moment>, bedtimeMinutes: Int?,
        now: LocalDateTime = LocalDateTime.now(), nowMillis: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
    ): Suggest.Pick? {
        if (!smart) {
            // P4-03 (D103, DEF-27/29): the pre-B22 suggestion over exactly the eligible moments (never the car, a hidden or a
            // switched-off moment); nothing eligible = nothing suggested.
            return Suggest.pickOrNull(suggestable(items, hidden), logs, now, nowMillis)
        }
        val top = rank(items, logs, Ask(), now, nowMillis, zone, hidden, bedtimeMinutes).firstOrNull() ?: return null
        return Suggest.Pick(top.moment, top.reason.trimEnd('.') + ".", true)
    }

    /** True when [i]'s tags fit [m] (used by "Surprise me" to prefer matching queued titles). "Something new" matches none. */
    fun tagsFit(i: Item, m: Mood): Boolean {
        val tags = Tags.parse(i.tags)
        if (Tags.normalize(m.label) in tags) return true
        return when (m) {
            Mood.COZY -> "cozy" in tags || "comfort rewatch" in tags
            Mood.INTENSE -> "intense" in tags
            Mood.LIGHT -> "funny" in tags || "short" in tags || "light" in tags
            Mood.TIRED -> "intense" !in tags && listOf("cozy", "comfort rewatch", "short", "funny").any { it in tags }
            Mood.NEW -> false
        }
    }

    /** The queued titles "Surprise me" draws from: with a mood, the ones whose tags fit (all of them when none fit). */
    fun surprisePool(queued: List<Item>, mood: Mood?): List<Item> =
        if (mood == null) queued else queued.filter { tagsFit(it, mood) }.ifEmpty { queued }

    /** Bedtime in minutes after midnight when the bedtime routine is on (the night window starts there), else null. */
    fun bedtimeOf(s: Settings): Int? = if (s.bedtimeEnabled) s.bedtimeHour * 60 + s.bedtimeMinute else null

    /** [quickPick] with the saved choices: Smart What now on/off, hidden and switched-off moments (P4-03), bedtime. */
    fun quickPick(items: List<Item>, logs: List<LogEntry>, s: Settings, now: LocalDateTime = LocalDateTime.now()): Suggest.Pick? =
        quickPick(items, logs, s.ui.smartWhatNow, s.ui.outMoments, bedtimeOf(s), now)
}

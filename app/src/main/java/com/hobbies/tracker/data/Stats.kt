package com.hobbies.tracker.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.IsoFields

data class Snapshot(
    val items: List<Item>,
    val logs: List<LogEntry>,
    /** One missed day per week doesn't break the streak. */
    val freeze: Boolean = true,
    /** Times the scroll catcher sent you to a hobby instead. */
    val choseHobby: Int = 0,
    /** Break days (holiday, sick): they neither count nor break the streak. */
    val pauseDays: Set<LocalDate> = emptySet(),
    /**
     * B03a: missed days the hero's streak freezes saved (the free weekly one or a bought one), from
     * [com.hobbies.tracker.rpg.Rpg.savedDays]. They keep the streak going, like a break day that counts.
     */
    val savedDays: Set<LocalDate> = emptySet(),
    /** The game day to count "today" from (tests); null = the real current game day. */
    val asOf: LocalDate? = null,
    /**
     * B03b: how moments become game days (the hero's time-zone history and switch-over moment, see [DayClock]).
     * Without a hero: the phone's current zone and the new rules only.
     */
    val dayClock: DayClock = DayClock(),
    /**
     * B21 closeout F01: the replay operations whose title reset this phone saved (their operation records, written in
     * the same transaction as the reset). Only a replay listed here (or a title carrying that replay's start time) ever
     * opens a new run.
     */
    val replays: Set<String> = emptySet(),
    /**
     * P5-02b closeout F03: when the history was read (wall clock; 0 = not known, as in tests built by hand). A personal goal
     * created or changed after it is never settled from this copy (a title added after the read is not missing).
     */
    val readAt: Long = 0,
    /** P5-03a: the moments switched off while this copy was read (Kobo off, D100); a combo never counts them. */
    val offMoments: Set<Moment> = emptySet(),
) {
    companion object {
        /** B03b: the day clock of a save without a hero: the phone's zone, and the switch-over moment kept in the settings. */
        fun herolessClock(dayRuleAt: Long, zone: ZoneId = ZoneId.systemDefault()) = DayClock(since = maxOf(0L, dayRuleAt), fallback = zone)
    }

    private fun now(): LocalDate = asOf ?: dayClock.gameDay(System.currentTimeMillis())
    private val zone = ZoneId.systemDefault()
    /** The calendar day of a moment (midnight to midnight), for history, heatmaps and recaps. */
    fun dayOf(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
    /** The game day of a moment (04:00 to 04:00), for the streak and the daily goal. */
    fun gameDayOf(t: Long): LocalDate = dayClock.gameDay(t)

    /**
     * Game days with at least one log: the streak counts these (B03b; before it the streak used calendar days).
     * Switch-over: every log made before B03b arrived ([DayClock.since]) also counts for its calendar day, as the old rule
     * counted it, so a streak earned before the update never shrinks (also when the update arrives between 00:00 and 04:00,
     * after an after-midnight episode). Logs from the switch-over on count only for their game day.
     */
    val activeDays: Set<LocalDate> by lazy {
        val out = HashSet<LocalDate>()
        val rule = dayClock.ruleDay
        logs.forEach { l ->
            out += gameDayOf(l.at)
            if (rule != null && l.at < dayClock.since) out += dayOf(l.at)
        }
        out
    }

    /** The streak as the app counted it before B03b (calendar days). Only the B03a migration needs it (old XP rates). */
    val legacyCalendarStreak: Int by lazy { streakWalk(logs.map { dayOf(it.at) }.toSet(), asOf ?: LocalDate.now(zone)).first }

    private fun weekOf(d: LocalDate) = d.get(IsoFields.WEEK_BASED_YEAR) * 100 + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

    /** Days of the current streak that were saved by a streak freeze. */
    val frozenDays: Set<LocalDate> by lazy { streakWalk(activeDays, now()).second }

    /** Game days in a row with at least one logged moment. Today (until 04:00) not done yet keeps the streak alive. */
    val currentStreak: Int by lazy { streakWalk(activeDays, now()).first }

    private fun streakWalk(activeDays: Set<LocalDate>, today: LocalDate): Pair<Int, Set<LocalDate>> {
        var day = today
        if (day !in activeDays) day = day.minusDays(1)
        var n = 0
        val frozen = mutableSetOf<LocalDate>()
        val usedWeeks = mutableSetOf<Int>()
        while (true) {
            if (day in activeDays) { n++; day = day.minusDays(1); continue }
            if (day in pauseDays) { day = day.minusDays(1); continue }
            // A day a streak freeze saved (B03a): it counts, so a bought freeze really protects the streak.
            if (day in savedDays) { frozen += day; n++; day = day.minusDays(1); continue }
            // A single missed day, with activity on the day before, can be frozen once per week.
            val before = day.minusDays(1)
            if (freeze && n > 0 && before in activeDays && weekOf(day) !in usedWeeks) {
                usedWeeks += weekOf(day); frozen += day; n++; day = before; continue
            }
            break
        }
        return n to frozen
    }

    val freezeUsedThisWeek: Boolean by lazy { frozenDays.any { weekOf(it) == weekOf(now()) } }

    val bestStreak: Int by lazy {
        val first = activeDays.minOrNull() ?: return@lazy 0
        var best = 0; var run = 0
        val used = mutableSetOf<Int>()
        var d = first
        val end = now()
        while (!d.isAfter(end)) {
            when {
                d in activeDays -> run++
                d in pauseDays -> {}
                d in savedDays -> run++
                freeze && run > 0 && d.plusDays(1) in activeDays && weekOf(d) !in used -> { used += weekOf(d); run++ }
                else -> { run = 0; used.clear() }
            }
            best = maxOf(best, run)
            d = d.plusDays(1)
        }
        maxOf(best, currentStreak)
    }

    /** Minutes per moment on a given calendar day (for the heatmap). */
    /** P4-04 review round 1 (D117): logs dated later than [now] count once their time has come. */
    fun momentsOn(day: LocalDate, now: Long = System.currentTimeMillis()): Map<Moment, Int> =
        logs.filter { it.at <= now && dayOf(it.at) == day }.groupBy { it.moment }.mapValues { (_, l) -> l.sumOf { it.minutes } }

    /** Bedtime episodes watched tonight (a "night" starts at 17:00 and runs until 05:00). */
    val bedtimeEpisodesTonight: Int by lazy {
        val now = LocalDateTime.now()
        val start = (if (now.hour < 5) now.toLocalDate().minusDays(1) else now.toLocalDate()).atTime(17, 0)
        val from = start.atZone(zone).toInstant().toEpochMilli()
        logs.filter { it.moment == Moment.BEDTIME && it.at >= from && it.kind != "FINISH" && it.kind != "TIMER" }.sumOf { it.units }.toInt()
    }

    /** P7-08 (D351/D720): the titles achievements count (dormant imported titles never count). */
    private val counted: List<Item> by lazy { com.hobbies.tracker.importx.Imports.awake(items, logs) }
    fun rated() = counted.count { it.rating != null && !com.hobbies.tracker.importx.Imports.isImported(it) }

    /** Logs of the current game day (04:00 to 04:00): "today is saved", the daily goal. */
    val today: List<LogEntry> by lazy { val t = now(); logs.filter { gameDayOf(it.at) == t } }
    /** Logs of the current calendar day (since midnight): compared with today's scrolling time, which counts from midnight. */
    val calendarToday: List<LogEntry> by lazy { val t = LocalDate.now(zone); logs.filter { dayOf(it.at) == t } }
    /** Distinct moments enjoyed this game day, which is what the daily goal counts. */
    val momentsToday: Int by lazy { today.map { it.moment }.toSet().size }

    fun minutesBy(moment: Moment, sinceDays: Int? = null): Int {
        val since = sinceDays?.let { LocalDate.now().minusDays(it.toLong() - 1) }
        return logs.filter { it.moment == moment && (since == null || !dayOf(it.at).isBefore(since)) }.sumOf { it.minutes }
    }

    /** Minutes on a calendar day (charts). */
    fun minutesOn(day: LocalDate, now: Long = System.currentTimeMillis()): Int = logs.filter { it.at <= now && dayOf(it.at) == day }.sumOf { it.minutes }

    fun finished(type: MediaType? = null) = counted.count { it.status == Status.FINISHED && (type == null || it.type == type) }

    fun units(type: MediaType) = logs.filter { it.type == type && it.kind != "FINISH" }.sumOf { it.units }
    fun logsIn(moment: Moment) = logs.count { it.moment == moment && it.kind != "FINISH" }
    val totalMinutes: Int by lazy { logs.sumOf { it.minutes } }
    val longestTimer: Int by lazy { logs.filter { it.kind == "TIMER" }.maxOfOrNull { it.minutes } ?: 0 }
    val maxMomentsInADay: Int by lazy { logs.groupBy { dayOf(it.at) }.values.maxOfOrNull { l -> l.map { it.moment }.toSet().size } ?: 0 }
}

data class Achievement(
    val id: String,
    val emoji: String,
    val title: String,
    val description: String,
    val target: Double,
    val value: (Snapshot) -> Double,
) {
    fun progress(s: Snapshot) = (value(s) / target).coerceIn(0.0, 1.0)
    fun unlocked(s: Snapshot) = value(s) >= target
}

object Achievements {
    val all: List<Achievement> = listOf(
        Achievement("first", "✨", "First step", "Log your first hobby moment", 1.0) { it.logs.size.toDouble() },
        Achievement("streak3", "🔥", "Warming up", "3-day streak", 3.0) { it.bestStreak.toDouble() },
        Achievement("streak7", "🔥", "On fire", "7-day streak", 7.0) { it.bestStreak.toDouble() },
        Achievement("streak30", "☄️", "Unstoppable", "30-day streak", 30.0) { it.bestStreak.toDouble() },
        Achievement("streak100", "👑", "Legend", "100-day streak", 100.0) { it.bestStreak.toDouble() },
        Achievement("finish1", "🏁", "The end", "Finish your first title", 1.0) { it.finished().toDouble() },
        Achievement("finish10", "🏆", "Completionist", "Finish 10 titles", 10.0) { it.finished().toDouble() },
        Achievement("allsix", "🌈", "Full day", "Enjoy all six moments in one day", 6.0) { it.maxMomentsInADay.toDouble() },
        Achievement("manga50", "📖", "Page turner", "Read 50 manga chapters", 50.0) { it.units(MediaType.MANGA) },
        Achievement("manga500", "🥊", "Never give up", "Read 500 manga chapters", 500.0) { it.units(MediaType.MANGA) },
        Achievement("car25", "🚗", "Road warrior", "Listen to 25 chapters in the car", 25.0) { it.units(MediaType.AUDIOBOOK) },
        Achievement("book3", "🎧", "Story collector", "Finish 3 audiobooks", 3.0) { it.finished(MediaType.AUDIOBOOK).toDouble() },
        Achievement("ebook3", "📚", "Bookworm", "Finish 3 books on your Kobo", 3.0) { it.finished(MediaType.EBOOK).toDouble() },
        Achievement("games25", "🎮", "Adventurer", "Play 25 hours of games", 25.0) { it.units(MediaType.GAME) },
        Achievement("games100", "⚔️", "Hero of legend", "Play 100 hours of games", 100.0) { it.units(MediaType.GAME) },
        Achievement("bed20", "🌙", "Night owl", "Watch 20 bedtime episodes", 20.0) { it.units(MediaType.ANIME) + it.units(MediaType.SERIES) },
        Achievement("timer60", "⏱️", "Deep focus", "One timed session of an hour or more", 60.0) { it.longestTimer.toDouble() },
        Achievement("scroll10", "🛡️", "Scroll slayer", "Pick a hobby over scrolling 10 times", 10.0) { it.choseHobby.toDouble() },
        Achievement("critic5", "⭐", "Critic", "Rate 5 finished titles", 5.0) { it.rated().toDouble() },
        Achievement("hours10", "🌱", "Taking it back", "10 hours of hobbies logged", 600.0) { it.totalMinutes.toDouble() },
        Achievement("hours50", "💜", "Scroll-free", "50 hours of hobbies logged", 3000.0) { it.totalMinutes.toDouble() },
        Achievement("hours200", "🌌", "Life well spent", "200 hours of hobbies logged", 12000.0) { it.totalMinutes.toDouble() },
    )
}

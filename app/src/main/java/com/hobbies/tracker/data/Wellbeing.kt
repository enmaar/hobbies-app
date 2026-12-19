package com.hobbies.tracker.data

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * B24 (D81–D83): honest statistics and the Sunday recap. Pure: everything is worked out from the logs and titles it is
 * given, in calendar days of [zone] (a 23- or 25-hour DST day is still one day). Three kinds of number are kept apart:
 * hobby time (timed vs estimated from progress), scrolling time measured by Android (passed in, never estimated here)
 * and the B23 pop-up outcomes. Nothing here is stored except the optional weekly goal ([WeekGoal], phone-only).
 */
object Wellbeing {
    /** Hobby time from the logs: timer sessions are timed; +1s and linked apps are estimated from progress. */
    data class HobbyTime(val timed: Int, val estimated: Int) {
        val total: Int get() = timed + estimated
    }

    fun isTimed(l: LogEntry) = l.kind == ProgressRules.KIND_TIMER

    fun hobbyTime(logs: List<LogEntry>) = HobbyTime(logs.filter { isTimed(it) }.sumOf { it.minutes }, logs.filterNot { isTimed(it) }.sumOf { it.minutes })

    /** "5h 20m of hobbies · 1h 10m timed, 4h 10m estimated from progress" (the parts only when there is time). */
    fun timeLine(t: HobbyTime): String = when {
        t.total == 0 -> "No hobby time logged"
        t.estimated == 0 -> "${Progress.duration(t.total)} of hobbies · all timed"
        t.timed == 0 -> "${Progress.duration(t.total)} of hobbies · estimated from progress"
        else -> "${Progress.duration(t.total)} of hobbies · ${Progress.duration(t.timed)} timed, ${Progress.duration(t.estimated)} estimated from progress"
    }

    enum class Period(val label: String) { WEEK("Week"), MONTH("Month"), YEAR("Year"), ALL("All time") }

    /** The calendar range of [p] that holds [today] (week = Monday to Sunday); ALL starts at the first log. */
    fun range(p: Period, today: LocalDate, first: LocalDate?): ClosedRange<LocalDate> = when (p) {
        Period.WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { it..it.plusDays(6) }
        Period.MONTH -> today.withDayOfMonth(1).let { it..it.plusMonths(1).minusDays(1) }
        Period.YEAR -> today.withDayOfYear(1).let { it..it.plusYears(1).minusDays(1) }
        Period.ALL -> (first?.takeIf { !it.isAfter(today) } ?: today)..today
    }

    fun dayOf(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
    fun startOf(d: LocalDate, zone: ZoneId): Long = d.atStartOfDay(zone).toInstant().toEpochMilli()

    data class TitleTime(val itemId: Long, val title: String, val moment: Moment, val minutes: Int)

    data class Summary(
        val period: Period,
        val range: ClosedRange<LocalDate>,
        val time: HobbyTime,
        val activeDays: Int,
        /** Days of the range up to today (the denominator of the active days). */
        val daysSoFar: Int,
        val finished: Int,
        val perMoment: Map<Moment, Int>,
        val topTitles: List<TitleTime>,
    )

    /**
     * P4-04 (D117, DEF-32): a log or finish dated later than [now] (a wrong clock, another device) is not counted yet. It is
     * never changed or deleted; it counts once its time has come.
     */
    fun notFuture(logs: List<LogEntry>, now: Long): List<LogEntry> = logs.filter { it.at <= now }
    /** P7-08 (D720): an imported finish is history from before Hobbies, never a finish of the week or period. */
    fun finishedBy(i: Item, now: Long): Boolean = i.finishedAt != null && i.finishedAt <= now && !com.hobbies.tracker.importx.Imports.importedFinish(i)

    fun summary(p: Period, items: List<Item>, allLogs: List<LogEntry>, today: LocalDate, zone: ZoneId, now: Long = System.currentTimeMillis()): Summary {
        val logs = notFuture(allLogs, now)
        val first = logs.minOfOrNull { it.at }?.let { dayOf(it, zone) }
        val r = range(p, today, first)
        val inRange = logs.filter { dayOf(it.at, zone) in r }
        val titles = items.associateBy { it.id }
        val top = inRange.groupBy { it.itemId }.mapValues { (_, l) -> l.sumOf { it.minutes } }.filterValues { it > 0 }
            .entries.sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenBy { it.key }).take(5)
            .map { (id, m) ->
                val i = titles[id]
                TitleTime(id, i?.title ?: "Deleted title", i?.moment ?: inRange.first { it.itemId == id }.moment, m)
            }
        val end = if (r.endInclusive.isAfter(today)) today else r.endInclusive
        return Summary(
            period = p,
            range = r,
            time = hobbyTime(inRange),
            activeDays = inRange.map { dayOf(it.at, zone) }.toSet().size,
            daysSoFar = (java.time.temporal.ChronoUnit.DAYS.between(r.start, end) + 1).toInt().coerceAtLeast(1),
            finished = items.count { finishedBy(it, now) && dayOf(it.finishedAt!!, zone) in r },
            perMoment = Moment.entries.associateWith { m -> inRange.filter { it.moment == m }.sumOf { it.minutes } }.filterValues { it > 0 },
            topTitles = top,
        )
    }

    // ---- The Sunday recap (D83) ----

    /** Most time; ties: more active days, then the moment order. Null in an empty week. */
    fun bestMoment(weekLogs: List<LogEntry>, zone: ZoneId): Moment? {
        val per = weekLogs.groupBy { it.moment }
        return per.entries.filter { (_, l) -> l.sumOf { it.minutes } > 0 || l.any { it.kind != ProgressRules.KIND_FINISH } }
            .sortedWith(
                compareByDescending<Map.Entry<Moment, List<LogEntry>>> { e -> e.value.sumOf { it.minutes } }
                    .thenByDescending { e -> e.value.map { dayOf(it.at, zone) }.toSet().size }
                    .thenBy { it.key.ordinal },
            ).firstOrNull()?.key
    }

    private fun unitText(t: MediaType, n: Double): String = when (t) {
        MediaType.GAME -> "${fmt(n)} hour${if (n == 1.0) "" else "s"} of"
        MediaType.EBOOK -> "${fmt(n)} % of"
        MediaType.AUDIOBOOK, MediaType.MANGA -> "${fmt(n)} chapter${if (n == 1.0) "" else "s"} of"
        MediaType.ANIME, MediaType.SERIES -> "${fmt(n)} episode${if (n == 1.0) "" else "s"} of"
    }

    private fun fmt(n: Double) = if (n == Math.floor(n)) n.toLong().toString() else "%.1f".format(Locale.ROOT, n)

    /** Up to [max] highlights: titles finished this week first, then the biggest progress per title (by time). */
    fun highlights(items: List<Item>, weekLogs: List<LogEntry>, range: ClosedRange<LocalDate>, zone: ZoneId, max: Int = 3, now: Long = Long.MAX_VALUE): List<String> {
        val byId = items.associateBy { it.id }
        val out = ArrayList<String>()
        items.filter { finishedBy(it, now) && dayOf(it.finishedAt!!, zone) in range }.sortedBy { it.finishedAt }
            .forEach { out += "🏁 Finished ${it.title}" }
        weekLogs.filter { it.kind != ProgressRules.KIND_FINISH && it.units > 0 }.groupBy { it.itemId }
            .entries.sortedWith(compareByDescending<Map.Entry<Long, List<LogEntry>>> { e -> e.value.sumOf { it.minutes } }.thenBy { it.key })
            .forEach { (id, l) ->
                val i = byId[id] ?: return@forEach
                if (finishedBy(i, now) && dayOf(i.finishedAt!!, zone) in range) return@forEach
                out += "${i.moment.emoji} ${unitText(i.type, l.sumOf { it.units })} ${i.title}"
            }
        return out.take(max)
    }

    /** What the goal counts. DAYS: active days; MOMENT: sessions (non-finish logs) in [WeekGoal.moment]. */
    enum class GoalKind { DAYS, MOMENT }

    /** B24 (D83): the optional small goal for a week. Kept only in a phone-only file; no reward, streak or reminder. */
    @Serializable
    data class WeekGoal(
        /** The Monday of the week the goal is for. */
        val week: String,
        val kind: String,
        val target: Int,
        val moment: String? = null,
        val title: String? = null,
        val setAt: Long = 0,
    ) {
        val text: String get() = when (kind) {
            GoalKind.MOMENT.name -> {
                val m = runCatching { Moment.valueOf(moment ?: "") }.getOrNull()
                "One ${m?.label ?: "hobby"} session" + (title?.let { " ($it)" } ?: "")
            }
            else -> "Enjoy a hobby on $target day${if (target == 1) "" else "s"}"
        }
    }

    /**
     * The suggestion for the week starting [nextMonday], from the week just ending: fewer than 5 active days → one day
     * more (at least 2); otherwise a moment with a current pick that got no time (never the car, never hidden moments);
     * otherwise the same number of days again. Always small.
     */
    fun suggestGoal(lastWeekActiveDays: Int, lastWeekMoments: Set<Moment>, actives: List<Item>, hidden: Set<Moment>, nextMonday: LocalDate): WeekGoal {
        val w = nextMonday.toString()
        if (lastWeekActiveDays < 5) return WeekGoal(w, GoalKind.DAYS.name, (lastWeekActiveDays + 1).coerceIn(2, 7))
        val skipped = actives.filter { it.status == Status.ACTIVE && it.moment != Moment.CAR && it.moment !in hidden && it.moment !in lastWeekMoments }
            .minByOrNull { it.moment.ordinal }
        if (skipped != null) return WeekGoal(w, GoalKind.MOMENT.name, 1, skipped.moment.name, skipped.title)
        return WeekGoal(w, GoalKind.DAYS.name, lastWeekActiveDays.coerceAtMost(7))
    }

    data class GoalResult(val done: Int, val target: Int) {
        val reached: Boolean get() = done >= target
    }

    /** How a goal went, from the logs of its own week (Monday to Sunday). */
    fun goalResult(g: WeekGoal, logs: List<LogEntry>, zone: ZoneId, now: Long = System.currentTimeMillis()): GoalResult? {
        val start = runCatching { LocalDate.parse(g.week) }.getOrNull() ?: return null
        val r = start..start.plusDays(6)
        // P4-04 review round 1 (D117): a log dated later than now counts once its time has come.
        val l = notFuture(logs, now).filter { dayOf(it.at, zone) in r }
        val done = when (g.kind) {
            GoalKind.MOMENT.name -> l.count { it.moment.name == g.moment && it.kind != ProgressRules.KIND_FINISH }
            else -> l.map { dayOf(it.at, zone) }.toSet().size
        }
        return GoalResult(done, g.target)
    }

    fun goalLine(g: WeekGoal, r: GoalResult): String = when {
        r.reached -> "Goal: ${g.text} · ${minOf(r.done, r.target)} of ${r.target} ✓"
        r.done == 0 -> "Goal: ${g.text} · not yet. Plenty of week left, or just let it go."
        else -> "Goal: ${g.text} · ${r.done} of ${r.target}. Nice going."
    }

    /** The goal's week result for a finished week (used by the next recap): never a penalty. */
    fun lastGoalLine(g: WeekGoal, r: GoalResult): String = when {
        r.reached -> "Last week's goal: ${g.text} · done ✓"
        r.done == 0 -> "Last week's goal: ${g.text} · it didn't happen, and that's fine."
        else -> "Last week's goal: ${g.text} · ${r.done} of ${r.target}, nice try."
    }

    /** Scrolling measured by Android: the exact words, or the honest "not measured". */
    fun scrollLine(measured: Int?, period: String, approximate: Boolean = false): String = when {
        measured == null -> "Scrolling time: not measured (needs usage access)"
        approximate -> "Scrolling apps $period: about ${Progress.duration(measured)} (measured by Android in whole days or weeks, so the edges are approximate)"
        else -> "Scrolling apps $period: ${Progress.duration(measured)} (measured by Android)"
    }

    /**
     * B24-F01: Android keeps per-day usage detail for only about a week; older ranges come from its weekly or monthly
     * buckets, whose edges don't line up with the period. A range that starts more than [DETAIL_DAYS] days before [now]
     * is therefore labelled approximate.
     */
    const val DETAIL_DAYS = 7L
    fun scrollApproximate(from: Long, now: Long): Boolean = now - from > DETAIL_DAYS * 24 * 3_600_000L

    /**
     * B24-F02: the pop-up outcome rate of the daytime pop-ups shown in [from, to). Outcomes are worked out over the
     * complete retained history first (so a pop-up just before the range still takes the logs it owns, D79), and only
     * then filtered to the range. Waiting pop-ups are left out. Returns (followed by a hobby, finished pop-ups).
     */
    fun popupRate(records: List<Catch>, logs: List<LogEntry>, now: Long, from: Long, to: Long): Pair<Int, Int> {
        val out = ScrollLearning.outcomes(records, logs, now)
        val done = records.filter { !it.night && it.at >= from && it.at < to && out[it.id] != null && out[it.id] != ScrollLearning.Outcome.WAITING }
        return done.count { out[it.id] == ScrollLearning.Outcome.SUGGESTED || out[it.id] == ScrollLearning.Outcome.OTHER_HOBBY } to done.size
    }

    // ---- Screen-reader text for the charts (D82) ----

    fun heatmapDescription(minutesByDay: Map<LocalDate, Int>, weeks: Int): String {
        val days = minutesByDay.size
        val active = minutesByDay.count { it.value > 0 }
        val top = minutesByDay.filter { it.value > 0 }.maxWithOrNull(compareBy<Map.Entry<LocalDate, Int>> { it.value }.thenBy { it.key })
        return "Last $weeks weeks: hobbies on $active of $days days" +
            (top?.let { ", most time on ${dayName(it.key)}, ${Progress.duration(it.value)}" } ?: "") + "."
    }

    fun barsDescription(minutesByDay: Map<LocalDate, Int>): String {
        val total = minutesByDay.values.sum()
        val top = minutesByDay.filter { it.value > 0 }.maxWithOrNull(compareBy<Map.Entry<LocalDate, Int>> { it.value }.thenBy { it.key })
        return "Last ${minutesByDay.size} days: ${Progress.duration(total)} in total" +
            (top?.let { ", busiest ${dayName(it.key)}, ${Progress.duration(it.value)}" } ?: "") + "."
    }

    private fun dayName(d: LocalDate) = "${d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}"

    /** The recap's text (pure, for tests): one fact per line, no cause-and-effect claims. */
    fun weeklyText(w: WeekSummary, scrollMinutes: Int?, goalLine: String?): String = buildList {
        add(buildList {
            add("${w.activeDays.size} of 7 days")
            w.bestMoment?.let { add("best moment: ${it.emoji} ${it.label}") }
            if (w.streak > 0) add("🔥 ${w.streak} day streak")
        }.joinToString(" · "))
        if (w.time.total > 0) add(timeLine(w.time))
        addAll(w.highlights)
        if (scrollMinutes != null) add("Scrolling apps this week: ${Progress.duration(scrollMinutes)} (measured by Android)")
        if (w.caught > 0) add("${w.caught} scroll pop-up${if (w.caught == 1) "" else "s"} shown")
        goalLine?.let { add(it) }
        add("A small goal for next week is ready in your recap (optional).")
    }.joinToString("\n")

    /** The next Sunday 19:00 strictly after [now] (local wall clock, so a DST week still gets its recap at 19:00). */
    fun nextRecapAt(now: java.time.LocalDateTime): java.time.LocalDateTime {
        val at = now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).atTime(19, 0)
        return if (at.isAfter(now)) at else at.plusWeeks(1)
    }

    /** The monthly share card's subtitle (D83): hobby facts only, never scrolling or pop-up data. */
    fun monthSubtitle(activeDays: Int) = "of hobbies · $activeDays active days"
}

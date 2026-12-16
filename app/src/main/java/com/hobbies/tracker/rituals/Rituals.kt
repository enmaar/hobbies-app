package com.hobbies.tracker.rituals

import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.system.QuietHours
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * P7-02 (proof P7-02p, build 2026-12-16): gentle rituals ("manga after dinner"), explainable nudges, a forgiving return
 * and a tiny "minimum adventure". Pure rules: no Android, no clock of its own, no writes. [RitualEngine] feeds it the
 * owner's items and logs (read only) plus the clock, saves its answer in the phone-only file and posts at most one nudge.
 *
 * Rules (design P7-01-02 §3 + AC7–AC9, defaults of D274 option A):
 *  - a ritual = one hobby moment + chosen weekdays + a time window (the place context is "never while driving", always on);
 *  - at most ONE ritual nudge per game day (04:00 reset, [DayRules]) across all rituals;
 *  - never in quiet hours (21:00–04:00, [QuietHours]), never after bedtime, never while driving, never for the car or
 *    the bedtime moment (the car can't read; bedtime has its own reminder);
 *  - no nudge when that moment was already logged today: the step is done, nothing to remind;
 *  - 3 ignored nudges in a row pause the ritual ("paused, turn back on any time"); a log or a tap resets the count,
 *    "Not today" is explicit feedback and never counts as ignored;
 *  - the "already nudged today" mark is saved BEFORE posting ([decideAndMark]), so a duplicate alarm can't nudge twice;
 *  - the minimum adventure is the smallest real step of the current pick; it counts only when it is really logged.
 *    No XP, quest or reward is added here: rewards still come only from real logs (rule 5);
 *  - the wording never warns about streaks or loss, and never names private habits (prayer, fitness live elsewhere).
 */
object Rituals {
    /** Moments a ritual may use: never the car (can't read while driving) or bedtime (has its own reminder). */
    val ALLOWED: List<Moment> = listOf(Moment.QUICK, Moment.KOBO, Moment.DECK, Moment.BIG_SCREEN)
    const val MAX_IGNORES = 3
    /**
     * Review B2: this many of the ritual's OWN days missed in a row (since the last real log) turn the nudge into a
     * "welcome back". A weekend off a weekday ritual is not a gap.
     */
    const val RETURN_MISSED = 2
    /** Words a ritual text must never contain (guilt, streak pressure, loss). Checked by the unit tests. */
    val NEVER_SAY = listOf("streak", "lose", "lost", "miss", "missed", "don't break", "behind", "failed", "shame", "guilt", "hurry")

    /** True when [text] uses none of [NEVER_SAY] as a word ("closed" is fine, "lose" is not). */
    fun calm(text: String): Boolean = NEVER_SAY.none { Regex("\\b" + Regex.escape(it) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }

    /** Why a ritual is quiet right now. Every hold has a plain sentence ([holdText]). */
    enum class Hold { NONE_MADE, ALL_PAUSED, NOT_TODAY, BEFORE_WINDOW, AFTER_WINDOW, ALREADY_NUDGED, ALREADY_DONE, QUIET_HOURS, AFTER_BEDTIME, DRIVING, MOMENT_OFF, NO_PICK, SKIPPED_TODAY }

    data class Ritual(
        /** `rit_<32 hex>`: local key, never on the wire, not in Ids.KINDS (design §3, D271). */
        val key: String,
        val moment: Moment,
        val days: Set<DayOfWeek>,
        /** Window in minutes after midnight, start < end, both inside 04:00–21:00. */
        val startMin: Int,
        val endMin: Int,
        /** The owner's own words for when: "after dinner". Shown back in the nudge ("You chose: ..."). */
        val label: String,
        val on: Boolean = true,
        val ignores: Int = 0,
        val paused: Boolean = false,
        /** The game day it was made (P7-02p final review): days before it never count as "missed". */
        val createdDay: LocalDate? = null,
    ) {
        val active: Boolean get() = on && !paused
    }

    /** What happened to one nudge; kept in the proof's memory only. */
    enum class Outcome { SHOWN, OPENED, LOGGED, NOT_TODAY, IGNORED }
    /**
     * [shown] = false for an in-app "Not today" given before any nudge came: it quiets that ritual only.
     * [inApp] = the nudge was an in-app card (notifications off); it is recorded only when the card was really drawn.
     */
    data class Nudged(val day: LocalDate, val key: String, val at: Long, val outcome: Outcome, val shown: Boolean = true, val inApp: Boolean = false)

    data class State(val rituals: List<Ritual> = emptyList(), val nudges: List<Nudged> = emptyList()) {
        fun lastNudgeDay(): LocalDate? = nudges.maxOfOrNull { it.day }
        fun nudgedOn(day: LocalDate): Boolean = nudges.any { it.day == day && it.shown }
        fun skipped(day: LocalDate, key: String): Boolean = nudges.any { it.day == day && it.key == key && it.outcome == Outcome.NOT_TODAY }
    }

    /** Everything the rules look at, read only. */
    data class World(
        val now: Long,
        val zone: ZoneId,
        val items: List<Item>,
        val logs: List<LogEntry>,
        val driving: Boolean = false,
        val bedtimeOn: Boolean = true,
        val bedtimeMin: Int = 22 * 60 + 30,
        val offMoments: Set<Moment> = emptySet(),
        /** Android notification permission; when false a nudge becomes an in-app card only (AC8). */
        val canNotify: Boolean = true,
    ) {
        val local: LocalDateTime get() = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
        val gameDay: LocalDate get() = DayRules.gameDay(now, zone)
    }

    /** The smallest real step of a moment's current pick. Counts only once it is logged ([doneToday]). */
    data class Step(val item: Item?, val text: String, val minutes: Int, val fromQueue: Boolean)

    sealed interface Decision {
        data class Nudge(val ritual: Ritual, val title: String, val text: String, val why: String, val step: Step, val welcomeBack: Boolean, val inAppOnly: Boolean) : Decision
        data class Quiet(val hold: Hold, val ritual: Ritual?, val text: String) : Decision
    }

    /**
     * The daytime bedtime limit in minutes, or null when there is none: bedtime off, or a bedtime after midnight
     * (before 12:00 means "after midnight", like [Suggest.interceptMoment]); quiet hours (21:00) already cover that night.
     */
    fun bedCap(bedtimeOn: Boolean, bedtimeMin: Int): Int? = bedtimeMin.takeIf { bedtimeOn && it >= 12 * 60 }

    // ---------- keys and creation ----------

    /** A ritual key from [seed] (deterministic; unit tests and the practice fortnight). */
    fun keyFor(seed: String): String = "rit_" + MessageDigest.getInstance("SHA-256").digest(seed.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    private val random = java.security.SecureRandom()

    /** A new local ritual key, `rit_<32 hex>` from SecureRandom (minted once on this phone; never on the wire). */
    fun newKey(): String = "rit_" + ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    val KEY = Regex("^rit_[0-9a-f]{32}$")

    /** Why a ritual can't be made, or null when it is fine. */
    fun refuse(moment: Moment, days: Set<DayOfWeek>, startMin: Int, endMin: Int, bedtimeOn: Boolean = true, bedtimeMin: Int = 22 * 60 + 30): String? = when {
        moment == Moment.CAR -> "Not for the car: nothing asks for your attention while driving."
        moment == Moment.BEDTIME -> "Bedtime already has its own gentle reminder."
        moment !in ALLOWED -> "This moment can't have a ritual."
        days.isEmpty() -> "Pick at least one day."
        startMin >= endMin -> "The window must end after it starts."
        endMin - startMin < 15 -> "Give it at least 15 minutes."
        startMin < DayRules.RESET_HOUR * 60 || endMin > QuietHours.START_HOUR * 60 -> "Rituals stay between 04:00 and 21:00 (quiet hours)."
        bedCap(bedtimeOn, bedtimeMin)?.let { endMin > it } == true -> "The window must end before your bedtime."
        else -> null
    }

    // ---------- the minimum adventure ----------

    fun step(moment: Moment, items: List<Item>): Step? {
        val pick = items.firstOrNull { it.moment == moment && it.status == Status.ACTIVE && !it.setAside && it.place != Place.SOMEDAY }
        if (pick != null) return Step(pick, smallest(pick), minutesOf(pick), false)
        val next = items.filter { it.moment == moment && it.status == Status.UP_NEXT && !it.setAside }.minByOrNull { it.queueOrder } ?: return null
        return Step(next, "Start ${next.title}: ${smallest(next).replaceFirstChar { it.lowercase() }}", minutesOf(next), true)
    }

    /** "One chapter (Chapter 733, about 6 min)", "One episode (S2 E5, about 24 min)", "10 minutes". */
    fun smallest(i: Item): String = when (i.type) {
        MediaType.MANGA, MediaType.AUDIOBOOK -> "One chapter (${Suggest.nextStep(i)}, about ${minutesOf(i)} min)"
        MediaType.ANIME, MediaType.SERIES -> "One episode (${Suggest.nextStep(i)}, about ${minutesOf(i)} min)"
        MediaType.EBOOK, MediaType.GAME -> "Just ${minutesOf(i)} minutes"
    }

    fun minutesOf(i: Item): Int = when (i.type) {
        MediaType.EBOOK, MediaType.GAME -> 10
        else -> Suggest.stepMinutes(i)
    }

    /** True when the moment has a real log (a +1 or timed session, not a finish-only mark) in game day [day]. */
    fun doneToday(moment: Moment, logs: List<LogEntry>, day: LocalDate, zone: ZoneId): Boolean =
        logs.any { it.moment == moment && real(it) && DayRules.gameDay(it.at, zone) == day }

    /** Game days since the moment was last really logged (null = never). */
    fun gapDays(moment: Moment, logs: List<LogEntry>, today: LocalDate, zone: ZoneId): Long? =
        logs.filter { it.moment == moment && real(it) }.maxOfOrNull { it.at }
            ?.let { java.time.temporal.ChronoUnit.DAYS.between(DayRules.gameDay(it, zone), today) }

    /**
     * The ritual's own days between the last real log of its moment and [today] (both left out); null = never logged.
     * Days before the ritual was made ([Ritual.createdDay]) and days the owner said "Not today" ([skipped]) never count
     * (P7-02p final review: no "welcome back" on a ritual made today).
     */
    fun missedDays(r: Ritual, logs: List<LogEntry>, today: LocalDate, zone: ZoneId, skipped: Set<LocalDate> = emptySet()): Int? {
        val last = logs.filter { it.moment == r.moment && real(it) }.maxOfOrNull { DayRules.gameDay(it.at, zone) } ?: return null
        var n = 0
        var d = last.plusDays(1)
        r.createdDay?.let { if (it > d) d = it }
        while (d < today) { if (d.dayOfWeek in r.days && d !in skipped) n++; d = d.plusDays(1) }
        return n
    }

    /** A real step: a +1 or a timed session with something in it, not a finish-only mark. */
    fun real(l: LogEntry): Boolean = l.kind != "FINISH" && (l.units > 0 || l.minutes > 0)

    // ---------- the decision ----------

    /**
     * What would happen at [w]'s time: at most one nudge for the first ritual (by window start) that is due, or the
     * reason the app stays quiet. Never writes; [decideAndMark] is the version that records the nudge.
     */
    fun decide(s: State, w: World): Decision {
        if (s.rituals.isEmpty()) return Decision.Quiet(Hold.NONE_MADE, null, holdText(Hold.NONE_MADE, null))
        val active = s.rituals.filter { it.active }
        if (active.isEmpty()) return Decision.Quiet(Hold.ALL_PAUSED, null, holdText(Hold.ALL_PAUSED, null))
        val t = w.local
        val mins = t.hour * 60 + t.minute
        val day = w.gameDay
        // Global calm first: these win over every ritual.
        if (QuietHours.isQuiet(t.toLocalTime())) return Decision.Quiet(Hold.QUIET_HOURS, null, holdText(Hold.QUIET_HOURS, null))
        if (bedCap(w.bedtimeOn, w.bedtimeMin)?.let { mins >= it } == true) return Decision.Quiet(Hold.AFTER_BEDTIME, null, holdText(Hold.AFTER_BEDTIME, null))
        if (s.nudgedOn(day)) return Decision.Quiet(Hold.ALREADY_NUDGED, null, holdText(Hold.ALREADY_NUDGED, null))
        // Per ritual: the first that is due wins; otherwise the most useful reason of the closest one.
        var best: Pair<Hold, Ritual>? = null
        for (r in active.sortedBy { it.startMin }) {
            val hold = holdFor(r, s, w, mins, day)
            if (hold == null) return nudge(r, w, s)
            if (best == null || rank(hold) > rank(best.first)) best = hold to r
        }
        // Review A9: a later window of another ritual is the more useful answer than "already done" of the first.
        val upcoming = active.sortedBy { it.startMin }.firstOrNull { holdFor(it, s, w, mins, day) == Hold.BEFORE_WINDOW }
        val (h, r) = if (upcoming != null && best!!.first != Hold.DRIVING) Hold.BEFORE_WINDOW to upcoming else best!!
        return Decision.Quiet(h, r, holdText(h, r))
    }

    /** Which reason says the most: "already done" beats "not today" beats "later". */
    private fun rank(h: Hold): Int = when (h) {
        Hold.ALREADY_DONE -> 9; Hold.DRIVING -> 8; Hold.SKIPPED_TODAY -> 7; Hold.NO_PICK -> 6; Hold.MOMENT_OFF -> 5
        Hold.BEFORE_WINDOW -> 4; Hold.AFTER_WINDOW -> 3; Hold.NOT_TODAY -> 2; else -> 1
    }

    private fun holdFor(r: Ritual, s: State, w: World, mins: Int, day: LocalDate): Hold? = when {
        r.moment in w.offMoments || r.moment !in ALLOWED -> Hold.MOMENT_OFF
        // The days are the GAME day's weekday (a 02:00 Saturday still belongs to Friday), but quiet hours hold those anyway.
        day.dayOfWeek !in r.days -> Hold.NOT_TODAY
        doneToday(r.moment, w.logs, day, w.zone) -> Hold.ALREADY_DONE
        s.skipped(day, r.key) -> Hold.SKIPPED_TODAY
        mins < r.startMin -> Hold.BEFORE_WINDOW
        mins >= r.endMin -> Hold.AFTER_WINDOW
        w.driving -> Hold.DRIVING  // the window stays open: tried again after the drive (like B25)
        step(r.moment, w.items) == null -> Hold.NO_PICK
        else -> null
    }

    /** The nudge's words for [r] (also used again for today's in-app card after a restart: the same wording, AC8). */
    fun nudge(r: Ritual, w: World, s: State): Decision.Nudge {
        val st = step(r.moment, w.items)!!
        val skipped = s.nudges.filter { it.key == r.key && it.outcome == Outcome.NOT_TODAY }.map { it.day }.toSet()
        val back = (missedDays(r, w.logs, w.gameDay, w.zone, skipped) ?: 0) >= RETURN_MISSED
        val title = if (back) "Welcome back" else what(r.moment).replaceFirstChar { it.uppercase() }
        val text = if (back) "No catching up needed. ${st.text} is plenty." else "${st.text}. That's all it takes."
        val why = "You chose: ${what(r.moment)} ${r.label}."
        return Decision.Nudge(r, title, text, why, st, back, inAppOnly = !w.canNotify)
    }

    /**
     * [decide], and when it nudges, the state that marks today as nudged FIRST (design §3 "already shown saved before
     * posting"; deferred row F2). The caller saves the returned state, then posts. A second call the same day is quiet.
     */
    fun decideAndMark(s: State, w: World): Pair<Decision, State> {
        val d = decide(s, w)
        if (d !is Decision.Nudge) return d to s
        // P7-02p final review: an in-app card is recorded only when it is really drawn ([markInApp]), so days with the
        // app closed never count as ignored nudges.
        if (d.inAppOnly) return d to s
        return d to s.copy(nudges = s.nudges + Nudged(w.gameDay, d.ritual.key, w.now, Outcome.SHOWN))
    }

    /** The in-app card for [d] was drawn: record it (once a day) so it counts like a posted nudge. */
    fun markInApp(s: State, d: Decision.Nudge, w: World): State =
        if (s.nudgedOn(w.gameDay)) s else s.copy(nudges = s.nudges + Nudged(w.gameDay, d.ritual.key, w.now, Outcome.SHOWN, inApp = true))

    /** Android refused the nudge: take back the "nudged today" mark [decideAndMark] saved for it at [at]. */
    fun unmark(s: State, key: String, day: LocalDate, at: Long): State =
        s.copy(nudges = s.nudges.filterNot { it.key == key && it.day == day && it.at == at && it.outcome == Outcome.SHOWN && !it.inApp })

    /**
     * True while an active ritual's window is open now (its game day and weekday), with no nudge shown and no
     * "Not today" yet today: the alarm should look again later (a drive may have held it).
     */
    fun windowOpen(s: State, now: Long, zone: ZoneId): Boolean {
        val day = DayRules.gameDay(now, zone)
        if (s.nudgedOn(day)) return false
        val t = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime()
        val mins = java.time.Duration.between(day.atStartOfDay(), t).toMinutes()
        return s.rituals.any { it.active && day.dayOfWeek in it.days && !s.skipped(day, it.key) && mins >= it.startMin && mins < it.endMin }
    }

    /**
     * The next fixed try while a window is open ([windowOpen]): the first "window start + k × [stepMs]" after [now] that is
     * still inside an open window, or null. Fixed slots, so re-arming again and again gives the same time.
     */
    fun nextSlot(s: State, now: Long, zone: ZoneId, stepMs: Long): Long? {
        if (!windowOpen(s, now, zone)) return null
        val day = DayRules.gameDay(now, zone)
        val step = stepMs / 60_000
        return s.rituals.filter { it.active && day.dayOfWeek in it.days && !s.skipped(day, it.key) }.mapNotNull { r ->
            generateSequence(r.startMin.toLong()) { it + step }.takeWhile { it < r.endMin }
                .map { day.atTime(java.time.LocalTime.MIN).plusMinutes(it).atZone(zone).toInstant().toEpochMilli() }
                .firstOrNull { it > now }
        }.minOrNull()
    }

    /** Today's in-app card that was drawn and not yet answered (shown again after a restart: the same suggestion, AC8). */
    fun openInApp(s: State, day: LocalDate): Nudged? = s.nudges.firstOrNull { it.day == day && it.inApp && it.outcome == Outcome.SHOWN }

    /** Keeps the record short: nudges older than [keepDays] game days are dropped (they are settled long before). */
    fun trimmed(s: State, today: LocalDate, keepDays: Long = 60): State = s.copy(nudges = s.nudges.filter { it.day >= today.minusDays(keepDays) })

    // ---------- feedback ----------

    /** The owner tapped the nudge or logged the moment: count of ignores back to 0. */
    fun answered(s: State, key: String, day: LocalDate, outcome: Outcome): State = s.copy(
        rituals = s.rituals.map { if (it.key == key) it.copy(ignores = 0) else it },
        nudges = s.nudges.map { if (it.key == key && it.day == day && it.outcome == Outcome.SHOWN) it.copy(outcome = outcome) else it },
    )

    /** "Not today": explicit feedback, never an ignore. Also marks the day if no nudge was shown yet (in-app button). */
    fun notToday(s: State, key: String, w: World): State {
        val day = w.gameDay
        val shown = s.nudges.any { it.key == key && it.day == day && it.outcome == Outcome.SHOWN }
        return if (shown) answered(s, key, day, Outcome.NOT_TODAY)
        else s.copy(nudges = s.nudges + Nudged(day, key, w.now, Outcome.NOT_TODAY, shown = false))
    }

    /**
     * Settles shown nudges of game days before today: a nudge whose moment was really logged that day counts as answered;
     * one with no log and no tap counts as ignored. The third ignore in a row pauses the ritual. Idempotent.
     */
    fun settle(s: State, w: World): State {
        var rituals = s.rituals
        val done = s.nudges.toMutableList()
        // Oldest first, so "in a row" is counted in time order.
        s.nudges.withIndex().filter { (_, n) -> n.outcome == Outcome.SHOWN && n.day < w.gameDay }.sortedBy { it.value.day }.forEach { (i, n) ->
            val r = rituals.firstOrNull { it.key == n.key }
            if (r == null) { done[i] = n.copy(outcome = Outcome.IGNORED); return@forEach }
            if (doneToday(r.moment, w.logs, n.day, w.zone)) {
                rituals = rituals.map { if (it.key == r.key) it.copy(ignores = 0) else it }
                done[i] = n.copy(outcome = Outcome.LOGGED)
            } else {
                // Review A3: a real log of the moment on its own since the previous ignore breaks the row.
                val prev = done.filter { it.key == r.key && it.outcome == Outcome.IGNORED && it.day < n.day }.maxOfOrNull { it.day }
                val base = if (prev != null && w.logs.any { it.moment == r.moment && real(it) && DayRules.gameDay(it.at, w.zone).let { d -> d > prev && d < n.day } }) 0 else r.ignores
                rituals = rituals.map { if (it.key == r.key) it.copy(ignores = base + 1, paused = it.paused || base + 1 >= MAX_IGNORES) else it }
                done[i] = n.copy(outcome = Outcome.IGNORED)
            }
        }
        return s.copy(rituals = rituals, nudges = done)
    }

    fun resume(s: State, key: String): State = s.copy(rituals = s.rituals.map { if (it.key == key) it.copy(paused = false, ignores = 0) else it })

    // ---------- the scheduler plan (what the real build would arm; the proof arms nothing) ----------

    data class Alarm(val at: LocalDateTime, val ritual: Ritual)

    /**
     * The window starts the real build would arm over the next [days] game days (exact-ish alarms, re-armed at boot and
     * after restore). Quiet-hours, bedtime and "one a day" are checked again when the alarm fires ([decide]).
     */
    fun plan(s: State, from: LocalDateTime, days: Int = 7): List<Alarm> {
        val out = mutableListOf<Alarm>()
        val firstDay = if (from.hour < DayRules.RESET_HOUR) from.toLocalDate().minusDays(1) else from.toLocalDate()
        for (d in 0 until days) {
            val day = firstDay.plusDays(d.toLong())
            s.rituals.filter { it.active && day.dayOfWeek in it.days }.sortedBy { it.startMin }.forEach { r ->
                val at = day.atStartOfDay().plusMinutes(r.startMin.toLong())
                if (at.isAfter(from)) out += Alarm(at, r)
            }
        }
        return out
    }

    // ---------- learned suggestions (from the owner's real history, read only) ----------

    /** [sessions] = different days with a real step inside the window. */
    data class Idea(val moment: Moment, val days: Set<DayOfWeek>, val startMin: Int, val endMin: Int, val label: String, val sessions: Int, val why: String)

    /**
     * Ritual ideas from when the owner really logged each moment in the last 60 days, split weekdays / weekend (by game
     * day): the hour with the most DIFFERENT days, then a window around it; the idea needs real steps on at least
     * [IDEA_MIN_DAYS] different days INSIDE that window (review B3: one long evening is not a habit). Never the car or
     * bedtime; never inside quiet hours or after bedtime; never a moment that already has a ritual.
     */
    fun ideas(logs: List<LogEntry>, existing: List<Ritual>, now: Long, zone: ZoneId, offMoments: Set<Moment> = emptySet(), bedtimeMin: Int? = 22 * 60 + 30): List<Idea> {
        val since = now - 60L * 24 * 3600 * 1000
        val taken = existing.map { it.moment }.toSet()
        val out = mutableListOf<Idea>()
        val weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
        val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val endCap = minOf(QuietHours.START_HOUR * 60, bedtimeMin ?: (24 * 60))
        for (m in ALLOWED) {
            if (m in taken || m in offMoments) continue
            // (game day, local time) of each real step outside quiet hours
            val ts = logs.filter { it.moment == m && it.at >= since && it.at <= now && real(it) }
                .map { DayRules.gameDay(it.at, zone) to Instant.ofEpochMilli(it.at).atZone(zone).toLocalDateTime() }
                .filter { !QuietHours.isQuiet(it.second.toLocalTime()) }
            for ((set, name) in listOf(weekdays to "on weekdays", weekend to "at the weekend")) {
                val inSet = ts.filter { it.first.dayOfWeek in set }
                val daysByHour = inSet.groupBy { it.second.hour }.mapValues { (_, v) -> v.map { it.first }.toSet().size }
                val (hour, _) = daysByHour.maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { -it.key }) ?: continue
                val start = (hour * 60 - 30).coerceAtLeast(DayRules.RESET_HOUR * 60)
                val end = (hour * 60 + 90).coerceAtMost(endCap)
                if (end - start < 15) continue
                val days = inSet.filter { (_, t) -> (t.hour * 60 + t.minute) in start until end }.map { it.first }.toSet().size
                if (days < IDEA_MIN_DAYS) continue
                out += Idea(m, set, start, end, partOfDay(hour), days, "You did ${what(m)} on $days different days between ${hhmm(start)} and ${hhmm(end)} $name (last 60 days).")
            }
        }
        return out.sortedByDescending { it.sessions }
    }

    const val IDEA_MIN_DAYS = 3

    fun partOfDay(hour: Int): String = when (hour) {
        in 4..8 -> "in the early morning"; in 9..11 -> "in the morning"; in 12..13 -> "at lunch"
        in 14..16 -> "in the afternoon"; in 17..18 -> "after work"; else -> "in the evening"
    }

    fun what(m: Moment): String = when (m) {
        Moment.QUICK -> "manga"; Moment.KOBO -> "Kobo reading"; Moment.DECK -> "Steam Deck"
        Moment.BIG_SCREEN -> "a big-screen game"; Moment.BEDTIME -> "an episode"; Moment.CAR -> "the audiobook"
    }

    fun holdText(h: Hold, r: Ritual?): String = when (h) {
        Hold.NONE_MADE -> "No rituals yet. Nothing will ever remind you until you make one."
        Hold.ALL_PAUSED -> "Every ritual is paused. Turn one back on any time."
        Hold.NOT_TODAY -> "Today isn't a ${r?.let { what(it.moment) } ?: "ritual"} day."
        Hold.BEFORE_WINDOW -> "Later: the ${r?.let { what(it.moment) } ?: "ritual"} window opens at ${r?.let { hhmm(it.startMin) }}."
        Hold.AFTER_WINDOW -> "The window closed at ${r?.let { hhmm(it.endMin) }}. Nothing more today."
        Hold.ALREADY_NUDGED -> "Already one gentle nudge today. That's the limit."
        Hold.ALREADY_DONE -> "${r?.let { what(it.moment).replaceFirstChar { c -> c.uppercase() } } ?: "It"}: already done today. Nothing to remind."
        Hold.QUIET_HOURS -> "Quiet hours (21:00–04:00): the app stays silent."
        Hold.AFTER_BEDTIME -> "After bedtime: waits until tomorrow."
        Hold.DRIVING -> "Driving: waits until you've parked (the window stays open)."
        Hold.MOMENT_OFF -> "That moment is switched off."
        Hold.NO_PICK -> "Nothing picked or queued for that moment yet."
        Hold.SKIPPED_TODAY -> "You said \"Not today\". See you next time."
    }

    fun hhmm(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

    fun dayLetters(days: Set<DayOfWeek>): String = when (days) {
        DayOfWeek.entries.toSet() -> "Every day"
        setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY) -> "Weekdays"
        setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> "Weekends"
        else -> DayOfWeek.entries.filter { it in days }.joinToString(" ") { it.name.take(2).lowercase().replaceFirstChar { c -> c.uppercase() } }
    }
}

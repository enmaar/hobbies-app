package com.hobbies.tracker.rituals

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * P7-02 proof: a practice fortnight on SAMPLE data (never the owner's list), run through the real [Rituals] rules with a
 * virtual clock. It shows, day by day, when a nudge would come, why it stays quiet, and what the owner did. Used by the
 * proof page (timeline) and the unit tests (AC7: one a day, opt-out, pause after 3 ignores, nothing while driving,
 * in quiet hours or after bedtime; AC9: nothing counts without a real log).
 */
object RitualSim {
    val ZONE: ZoneId = ZoneId.of("Europe/Brussels")
    /** A Monday. */
    val START: LocalDate = LocalDate.of(2027, 1, 4)

    enum class Kind { NUDGE, IN_APP, HELD, LOG, NOT_TODAY, IGNORED, PAUSED, RESUMED, DRIVE }
    data class Event(val at: LocalDateTime, val kind: Kind, val moment: Moment?, val text: String)
    data class Day(val n: Int, val date: LocalDate, val note: String, val events: List<Event>)
    data class Result(val days: List<Day>, val state: Rituals.State, val logs: List<LogEntry>) {
        val nudgesPerDay: Map<LocalDate, Int> get() = days.associate { d -> d.date to d.events.count { it.kind == Kind.NUDGE || it.kind == Kind.IN_APP } }
    }

    /** What the owner does on a sample day. Times are minutes after midnight. */
    data class Script(
        val note: String,
        val logAt: List<Pair<Moment, Int>> = emptyList(),
        /** After a nudge: log this many minutes later (null = no log because of the nudge). */
        val answerLogAfter: Int? = null,
        val notToday: Boolean = false,
        val driveFrom: Int? = null,
        val driveTo: Int? = null,
        val canNotify: Boolean = true,
        val resumeAt: Int? = null,
        /** Extra checks (minutes after midnight) outside the window, e.g. one in quiet hours. */
        val extraChecks: List<Int> = emptyList(),
    )

    val manga = Item(id = 9001, title = "Sample manga", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 41)
    val game = Item(id = 9002, title = "Sample RPG", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, hoursPlayed = 12.0)
    val items = listOf(manga, game)

    val weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    val rituals = listOf(
        Rituals.Ritual(Rituals.keyFor("sample:manga"), Moment.QUICK, weekdays, 19 * 60, 20 * 60 + 30, "after dinner"),
        Rituals.Ritual(Rituals.keyFor("sample:deck"), Moment.DECK, setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), 14 * 60, 17 * 60, "on weekend afternoons"),
    )

    /** The fortnight: every rule shows up at least once. */
    val fortnight = listOf(
        Script("Nudge, one chapter read; a late check at 21:30 stays quiet", answerLogAfter = 10, extraChecks = listOf(21 * 60 + 30)),
        Script("Read at lunch, so no nudge", logAt = listOf(Moment.QUICK to 12 * 60 + 30)),
        Script("Driving at 19:00: waits, nudges after parking", driveFrom = 18 * 60 + 45, driveTo = 19 * 60 + 40, answerLogAfter = 15),
        Script("\"Not today\" (not counted as ignored)", notToday = true),
        Script("Nudge ignored (1 of 3)"),
        Script("Deck nudge, played", answerLogAfter = 20),
        Script("Deck nudge ignored (only 1, stays on)"),
        Script("Manga nudge ignored (2 of 3)"),
        Script("Manga nudge ignored (3 of 3)"),
        Script("Paused: the app stays quiet"),
        Script("Turned back on: \"Welcome back\", no catching up", resumeAt = 9 * 60, answerLogAfter = 5),
        Script("Notifications off: an in-app card only", canNotify = false, answerLogAfter = 30),
        Script("Deck nudge, played", answerLogAfter = 0),
        Script("Played in the morning, so no nudge", logAt = listOf(Moment.DECK to 11 * 60)),
    )

    private fun ms(t: LocalDateTime) = t.atZone(ZONE).toInstant().toEpochMilli()

    fun run(script: List<Script> = fortnight, start: LocalDate = START, rs: List<Rituals.Ritual> = rituals): Result {
        var state = Rituals.State(rs)
        val logs = mutableListOf<LogEntry>()
        var nextLogId = 1L
        // Review B5: each log moves the sample title on (next chapter / more hours), like a real +1 would.
        var cur = items
        fun log(m: Moment, at: LocalDateTime) {
            val item = cur.first { it.moment == m }
            logs += LogEntry(id = nextLogId++, itemId = item.id, moment = m, type = item.type, at = ms(at), minutes = Rituals.minutesOf(item), units = 1.0, kind = "PLUS")
            cur = cur.map { if (it.id == item.id) (if (it.type == MediaType.GAME) it.copy(hoursPlayed = it.hoursPlayed + 0.5) else it.copy(chapter = it.chapter + 1)) else it }
        }
        val days = script.mapIndexed { i, sc ->
            val date = start.plusDays(i.toLong())
            val ev = mutableListOf<Event>()
            fun world(t: LocalDateTime) = Rituals.World(
                now = ms(t), zone = ZONE, items = cur, logs = logs.toList(),
                driving = sc.driveFrom != null && t.hour * 60 + t.minute in sc.driveFrom until (sc.driveTo ?: 0),
                canNotify = sc.canNotify,
            )
            // The day starts at 04:00: yesterday's unanswered nudges are settled (ignored -> maybe paused).
            val dayStart = date.atTime(4, 0)
            val before = state.rituals.filter { it.paused }.map { it.key }.toSet()
            state = Rituals.settle(state, world(dayStart))
            state.nudges.filter { it.outcome == Rituals.Outcome.IGNORED && it.day == date.minusDays(1) }.forEach { n ->
                val r = state.rituals.first { it.key == n.key }
                ev += Event(dayStart, Kind.IGNORED, r.moment, "Yesterday's ${Rituals.what(r.moment)} nudge counted as ignored (${r.ignores} of ${Rituals.MAX_IGNORES})")
            }
            state.rituals.filter { it.paused && it.key !in before }.forEach { r ->
                ev += Event(dayStart, Kind.PAUSED, r.moment, "Paused after ${Rituals.MAX_IGNORES} ignored nudges. Turn back on any time.")
            }
            sc.resumeAt?.let { m -> state.rituals.filter { it.paused }.forEach { r -> state = Rituals.resume(state, r.key); ev += Event(date.atStartOfDay().plusMinutes(m.toLong()), Kind.RESUMED, r.moment, "Turned back on") } }
            if (sc.driveFrom != null) ev += Event(date.atStartOfDay().plusMinutes(sc.driveFrom.toLong()), Kind.DRIVE, null, "Driving until ${Rituals.hhmm(sc.driveTo ?: 0)}")
            // Scheduled own logs (not because of a nudge).
            val own = sc.logAt.map { (m, at) -> m to date.atStartOfDay().plusMinutes(at.toLong()) }
            // The alarm fires at each window start; the real build re-checks every 30 min while the window is open after
            // a hold for driving (like B25's drive retry); the sim simply re-checks every 30 min (review A7).
            val checks = state.rituals.filter { it.active && date.dayOfWeek in it.days }
                .flatMap { r -> (r.startMin until r.endMin step 30).map { date.atStartOfDay().plusMinutes(it.toLong()) } }
                .plus(own.map { it.second }).plus(sc.extraChecks.map { date.atStartOfDay().plusMinutes(it.toLong()) }).distinct().sorted()
            var answered = false
            for (t in checks) {
                own.filter { it.second == t }.forEach { (m, at) -> log(m, at); ev += Event(at, Kind.LOG, m, "Logged ${Rituals.what(m)} on their own") }
                if (own.any { it.second == t }) continue
                val (d, next) = Rituals.decideAndMark(state, world(t))
                state = next
                when (d) {
                    is Rituals.Decision.Nudge -> {
                        // The in-app card is drawn (the owner opens the app): recorded like the real Home card does.
                        if (d.inAppOnly) state = Rituals.markInApp(state, d, world(t))
                        ev += Event(t, if (d.inAppOnly) Kind.IN_APP else Kind.NUDGE, d.ritual.moment, "${d.title}: ${d.text}")
                        if (sc.notToday) {
                            state = Rituals.notToday(state, d.ritual.key, world(t))
                            ev += Event(t, Kind.NOT_TODAY, d.ritual.moment, "Tapped \"Not today\"")
                        } else if (sc.answerLogAfter != null && !answered) {
                            val at = t.plusMinutes(sc.answerLogAfter.toLong())
                            log(d.ritual.moment, at)
                            state = Rituals.answered(state, d.ritual.key, date, Rituals.Outcome.LOGGED)
                            ev += Event(at, Kind.LOG, d.ritual.moment, "Did it: ${d.step.text}")
                            answered = true
                        }
                    }
                    is Rituals.Decision.Quiet -> if (d.hold != Rituals.Hold.ALREADY_NUDGED || ev.none { it.kind == Kind.NUDGE || it.kind == Kind.IN_APP }) {
                        // Only the reasons worth showing: one line per reason per day.
                        if (ev.none { it.kind == Kind.HELD && it.text == d.text }) ev += Event(t, Kind.HELD, d.ritual?.moment, d.text)
                    }
                }
            }
            Day(i + 1, date, sc.note, ev.sortedBy { it.at })
        }
        // Settle the last day too, so the summary is complete.
        state = Rituals.settle(state, Rituals.World(ms(start.plusDays(script.size.toLong()).atTime(4, 0)), ZONE, cur, logs.toList()))
        return Result(days, state, logs.toList())
    }
}

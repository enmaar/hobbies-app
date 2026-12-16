package com.hobbies.tracker.fitness

import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.habit.HabitIds
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * P4-16 (D162, option F): gym visits as a private habit. Plain Kotlin (no Android, no storage), so every rule is
 * unit-tested. Everything about fitness lives only in the P4-12b private box; nothing here is ever sent anywhere.
 *
 * Generic on purpose: which gym a person goes to and when are their own settings, kept only in the private box.
 */
object FitnessIds {
    const val HABIT = "fitness"
    const val SLOT = "visit"
    const val KIND_REST = "habit.rest"
    const val KIND_PRESENCE = "habit.presence"
    /** Version of the strength-stage and milestone producer (I02); a later rule change gets a new version, old ids stay. */
    const val VERSION = "v1"

    /** One visit per game day (the shared habit grammar `habit:<habit>:<date>:<slot>`). */
    fun visit(day: LocalDate) = HabitIds.eventId(HABIT, day, SLOT)
    fun train(day: LocalDate) = visit(day) + ":train"
    fun bonus3(monday: LocalDate) = "habit:$HABIT:week:$monday:bonus3"
    fun met(monday: LocalDate) = "habit:$HABIT:week:$monday:met"
    fun muscle(stage: Int) = "habit:$HABIT:muscle:$VERSION:$stage"
    fun milestone(id: String) = HabitIds.milestoneId(HABIT, "$VERSION:$id")
    fun level(n: Int) = HabitIds.levelId(HABIT, n)
    /** The first-ever switch-on, kept as a 0-XP claim (claims survive every restore by union), its game day in the note. */
    const val FIRST_ON = "habit:$HABIT:firston"
    fun restKey(monday: LocalDate) = "habit:$HABIT:rest:$monday"
    fun presenceKey(spotId: String) = "habit:$HABIT:presence:$spotId"
    val settingsKey get() = HabitIds.settingsKey(HABIT)
}

/** A fitness switch change on game day [day] (the settings keep the history; the order in the list is the order of events). */
@Serializable
data class SwitchAt(val day: String, val on: Boolean)

object FitnessRules {
    /** Owner numbers card (P4-16 simulation). Frozen in each claim at first write; a later change is prospective only. */
    const val VISIT_XP = 40L
    const val TRAIN_PERCENT = 25L
    const val BONUS3_XP = 100L
    const val TARGET = 2
    /**
     * Rest weeks that count per year. Order of the cap ([evaluate], P4-16 review B F7): weeks are judged in date order
     * and each rest week takes the next free slot of its year; the year is the year of the week's Monday; a rest record
     * on a week that was met (or is the first, or off) uses no slot. So never more than 6 rest weeks count in a year,
     * and nothing is paid twice.
     */
    const val REST_CAP = 6
    /** Stage n (1..5) unlocks at this many FINAL met weeks. */
    val STAGES = listOf(4, 12, 26, 52, 104)

    enum class State { MET, REST, OFF, FIRST, MISSED, RUNNING }

    data class Week(val monday: LocalDate, val state: State, val visits: Int, val train: Boolean, val ended: Boolean, val final: Boolean)

    data class Rates(val visit: Long = VISIT_XP, val trainPercent: Long = TRAIN_PERCENT, val bonus3: Long = BONUS3_XP) {
        val train: Long get() = (visit * trainPercent + 50) / 100
    }

    data class Input(
        /** Game days with a live visit. */
        val visits: Set<LocalDate>,
        /** Mondays with a live rest mark. */
        val rests: Set<LocalDate>,
        val switches: List<SwitchAt>,
        /** Game day of the first-ever switch-on (the [FitnessIds.FIRST_ON] claim), or null: fitness was never on. */
        val firstOn: LocalDate?,
        val today: LocalDate,
    )

    data class Result(
        val weeks: List<Week>,
        /** Consecutive met weeks back from the last ended week (rest, off and the first week are skipped). */
        val streak: Int,
        /** Final met weeks still on record (progress toward the next stage). */
        val finalMet: Int,
        /** The claims whose condition holds now, with the amount a NEW claim gets (an existing one keeps its own). */
        val holding: Map<String, Long>,
    ) {
        fun week(monday: LocalDate) = weeks.firstOrNull { it.monday == monday }
    }

    fun monday(d: LocalDate): LocalDate = DayRules.weekStart(d)

    /** Is fitness on at any moment of the week starting [monday]? */
    private fun onDuring(switches: List<SwitchAt>, monday: LocalDate): Boolean {
        val end = monday.plusDays(6)
        var on = false
        for (s in switches) {
            val d = LocalDate.parse(s.day)
            if (d.isBefore(monday)) on = s.on
            else if (!d.isAfter(end) && s.on) return true
        }
        return on
    }

    fun evaluate(i: Input, rates: Rates = Rates()): Result {
        val first = i.firstOn ?: return Result(emptyList(), 0, 0, emptyMap())
        val firstMonday = monday(first)
        val thisMonday = monday(i.today)
        // Visits before the first-ever switch-on day or in the future are not part of fitness (can't be made by the app).
        val visits = i.visits.filter { !it.isBefore(first) && !it.isAfter(i.today) }.toSet()
        val byWeek = visits.groupBy { monday(it) }
        val restUsed = HashMap<Int, Int>()
        val weeks = ArrayList<Week>()
        var m = firstMonday
        while (!m.isAfter(thisMonday)) {
            val n = byWeek[m]?.size ?: 0
            val ended = !i.today.isBefore(m.plusDays(7))
            val final = !i.today.isBefore(m.plusDays(9))
            val state = when {
                n >= TARGET -> State.MET
                m == firstMonday -> State.FIRST
                n == 0 && !onDuring(i.switches, m) -> State.OFF
                m in i.rests && (restUsed[m.year] ?: 0) < REST_CAP -> { restUsed[m.year] = (restUsed[m.year] ?: 0) + 1; State.REST }
                ended -> State.MISSED
                else -> State.RUNNING
            }
            weeks += Week(m, state, n, false, ended, final)
            m = m.plusDays(7)
        }
        // Training bonus: the nearest earlier week that is not rest, off or the first week is met.
        var lastJudged: State? = null
        val withTrain = weeks.map { w ->
            val t = lastJudged == State.MET
            if (w.state == State.MET || w.state == State.MISSED) lastJudged = w.state
            w.copy(train = t)
        }
        var streak = 0
        for (w in withTrain.asReversed()) {
            if (!w.ended) continue
            when (w.state) {
                State.MET -> streak++
                State.MISSED -> break
                else -> {}
            }
        }
        val finalMet = withTrain.count { it.final && it.state == State.MET }
        val h = LinkedHashMap<String, Long>()
        val wk = withTrain.associateBy { it.monday }
        for (d in visits.sorted()) {
            h[FitnessIds.visit(d)] = rates.visit
            if (wk[monday(d)]?.train == true) h[FitnessIds.train(d)] = rates.train
        }
        for (w in withTrain) {
            if (w.visits >= 3) h[FitnessIds.bonus3(w.monday)] = rates.bonus3
            if (w.final && w.state == State.MET) h[FitnessIds.met(w.monday)] = 0
        }
        STAGES.forEachIndexed { idx, t -> if (finalMet >= t) h[FitnessIds.muscle(idx + 1)] = 0 }
        for (ms in MILESTONES) if ((if (ms.weeks) finalMet else visits.size) >= ms.threshold) h[FitnessIds.milestone(ms.id)] = 0
        return Result(withTrain, streak, finalMet, h)
    }

    /** Claims that pay XP (visit, training bonus, 3rd visit): they count only while their condition holds. */
    fun paying(eventId: String) = eventId.startsWith("habit:${FitnessIds.HABIT}:") &&
        (eventId.endsWith(":${FitnessIds.SLOT}") || eventId.endsWith(":train") || eventId.endsWith(":bonus3"))

    /** Private fitness XP now: the frozen amounts of the existing paying claims whose condition holds. */
    fun countedXp(r: Result, claimed: Map<String, Long>): Long = r.holding.keys.filter(::paying).sumOf { claimed[it] ?: 0L }

    /** The strength stage (0-5): unlocked stages never go away (their claims stay), also after "Delete fitness data". */
    fun stage(claimedIds: Collection<String>, r: Result): Int {
        val fromClaims = (1..STAGES.size).filter { FitnessIds.muscle(it) in claimedIds }.maxOrNull() ?: 0
        val now = STAGES.count { r.finalMet >= it }
        return maxOf(fromClaims, now)
    }

    data class Milestone(val id: String, val weeks: Boolean, val threshold: Int, val label: String)
    val MILESTONES = listOf(10, 25, 50, 100, 250, 500).map { Milestone("visits-$it", false, it, "$it visits") } +
        listOf(4, 12, 26, 52, 104).map { Milestone("weeks-$it", true, it, "$it weeks on target") }

    // ------------------------------------------------------------------ edit rules

    /** Today and the 2 game days before it, never the future, never before the first-ever switch-on day. */
    fun canEditVisit(day: LocalDate, today: LocalDate, firstOn: LocalDate?): Boolean =
        !day.isAfter(today) && ChronoUnit.DAYS.between(day, today) <= EDIT_DAYS && (firstOn == null || !day.isBefore(firstOn))

    const val EDIT_DAYS = 2L

    /** A rest week can be set or cleared for the current week, or the last ended week while it is still editable. */
    fun canEditRest(monday: LocalDate, today: LocalDate, firstOn: LocalDate?): Boolean {
        val cur = monday(today)
        if (monday != cur && monday != cur.minusDays(7)) return false
        if (monday == cur.minusDays(7) && !today.isBefore(monday.plusDays(9))) return false
        return firstOn != null && !monday.isBefore(monday(firstOn))
    }

    /** Rest weeks of [year] already used (weeks that ended up `rest`). */
    fun restUsed(r: Result, year: Int) = r.weeks.count { it.state == State.REST && it.monday.year == year }
}

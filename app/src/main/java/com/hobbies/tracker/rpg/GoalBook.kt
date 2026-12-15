package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Moment
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * P5-02b (D180): a personal goal. [id] is minted once (`goal_<32 hex>`, D128 kind `goal`) and never re-keyed.
 * Progress counts only work LOGGED from [vfrom] (the current version's start): no retro credit for history, and typed
 * position edits never count. Nothing here ever costs gold, XP, streak or HP.
 */
@Serializable
data class PersonalGoal(
    val id: String,
    /** [GoalBook.FINISH], [GoalBook.AMOUNT], [GoalBook.TIME] or [GoalBook.CUSTOM]. */
    val kind: String,
    /** The owner's own words (custom goals); stays in the hero file, never in logs or error texts. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val name: String = "",
    /** The title it is about (finish / amount; optional for time). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val item: Long? = null,
    /** The hobby it is about (time goals without a title). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val moment: String? = null,
    /** Units (amount) or minutes (time); 1 for finish / custom. */
    val amount: Double = 1.0,
    /** "once" or "week" (time goals only: X minutes every RPG week). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val period: String = GoalBook.ONCE,
    /** Optional target date (ISO game day), display only: missing it costs nothing. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val due: String? = null,
    val created: Long = 0,
    val version: Int = 1,
    val vfrom: Long = 0,
    /** "active", "paused", "done" or "skipped". */
    val state: String = GoalBook.ACTIVE,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val doneAt: Long = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val pinned: Boolean = false,
)

/**
 * P5-02b (D180): personal goals. Pure. D180: measured goals pay once and custom goals pay nothing; the amount, the
 * minimum logged work and the weekly cap come from the owner's numbers card (G05), so until then [PAYS] is false and no
 * goal pays anything (progress, done and every edit already work). Hobby moments only: no prayer or fitness goals.
 */
object GoalBook {
    const val FINISH = "finish"
    const val AMOUNT = "amount"
    const val TIME = "time"
    const val CUSTOM = "custom"
    const val ONCE = "once"
    const val WEEK = "week"
    const val ACTIVE = "active"
    const val PAUSED = "paused"
    const val DONE = "done"
    const val SKIPPED = "skipped"
    /**
     * D291 (numbers card "Balanced", 2026-12-15 00:11 UTC): measured goals pay [GOLD] gold + [SHARDS] shard, once by id,
     * with at least [MIN_MINUTES] of logged work since the version start and at most [WEEK_CAP] paid goals per RPG
     * week. Rule 5 "from" stamp: only goals created from [PAY_FROM] on pay, so no goal made before the card ever does.
     */
    const val PAYS = true
    const val PAY_FROM = 1_797_292_800_000L // 2026-12-15T00:00:00Z
    const val GOLD = 40
    const val SHARDS = 1
    const val MIN_MINUTES = 60
    const val WEEK_CAP = 2
    const val MAX_GOALS = 30
    val KINDS = setOf(FINISH, AMOUNT, TIME, CUSTOM)

    /** How far a goal got: (progress, target) in its own unit (minutes for time goals). */
    fun progress(g: PersonalGoal, logs: List<LogEntry>, today: LocalDate, dayOf: (Long) -> LocalDate): Pair<Double, Double> {
        if (g.kind == CUSTOM) return (if (g.state == DONE) 1.0 else 0.0) to 1.0
        if (g.kind == FINISH) return (if (g.state == DONE || logs.any { it.itemId == g.item && it.kind == "FINISH" && it.at >= g.vfrom }) 1.0 else 0.0) to 1.0
        val weekFrom = if (g.period == WEEK) DayRules.weekStart(today) else null
        val mine = logs.filter { l ->
            l.at >= g.vfrom && l.kind != "FINISH" && (weekFrom == null || !dayOf(l.at).isBefore(weekFrom)) &&
                (if (g.item != null) l.itemId == g.item else l.moment.name == g.moment)
        }
        val p = if (g.kind == TIME) mine.sumOf { it.minutes }.toDouble() else mine.sumOf { it.units }
        return p to g.amount
    }

    private fun mine(g: PersonalGoal, l: LogEntry) = l.at >= g.vfrom && l.kind != "FINISH" &&
        (if (g.item != null) l.itemId == g.item else l.moment.name == g.moment)

    /**
     * D291: the goal rewards earned so far, each once by id: `goal:<hex>` for a done once-goal, `goal:<hex>:<monday>`
     * for a week a weekly time goal was reached (judged up to [Stable.QUEST_WINDOW_DAYS] days after the week, like the
     * raid). Custom goals never pay. A week pays at most [WEEK_CAP]: rewards already claimed in it use the room first
     * (claims are never removed), the rest go in order.
     */
    fun events(goals: List<PersonalGoal>, logs: List<LogEntry>, claimed: Set<String>, today: LocalDate, dayOf: (Long) -> LocalDate, g: (Int) -> Int): List<RpgEvent> {
        if (!PAYS) return emptyList()
        data class C(val id: String, val week: LocalDate, val at: Long, val label: String)
        val cands = mutableListOf<C>()
        for (x in goals) {
            if (x.kind == CUSTOM || x.created < PAY_FROM || x.state == SKIPPED) continue
            // Review A6/B5: a paused weekly goal earns nothing while paused (a done once-goal is never paused).
            if (x.state == PAUSED) continue
            val hex = x.id.removePrefix("goal_")
            if (x.period == ONCE) {
                if (x.state != DONE || x.doneAt <= 0) continue
                if (logs.filter { mine(x, it) && it.at <= x.doneAt }.sumOf { it.minutes } < MIN_MINUTES) continue
                cands += C("goal:$hex", DayRules.weekStart(dayOf(x.doneAt)), x.doneAt, "Personal goal reached")
            } else if (x.kind == TIME && x.period == WEEK) {
                // D292: only the current RPG week is judged (a missed week is gone); ChatGPT F04: the minimum is on the
                // work actually logged that week, whatever the goal's own target.
                val w = DayRules.weekStart(today)
                val e = w.plusDays(6)
                val got = logs.filter { mine(x, it) && dayOf(it.at).let { d -> !d.isBefore(w) && !d.isAfter(e) } }.sumOf { it.minutes }
                if (got >= x.amount && got >= MIN_MINUTES) cands += C("goal:$hex:$w", w, DayRules.gameDayStart(w.plusDays(7), java.time.ZoneId.systemDefault()), "Weekly goal reached")
            }
        }
        // The week of every goal claim already paid, also one no longer earned (undone logs): it keeps using its room.
        fun weekOf(id: String): LocalDate? {
            val parts = id.split(':')
            if (parts.size == 3) return runCatching { LocalDate.parse(parts[2]) }.getOrNull()
            val x = goals.firstOrNull { it.id == "goal_" + parts.getOrNull(1) } ?: return null
            return if (x.doneAt > 0) DayRules.weekStart(dayOf(x.doneAt)) else null
        }
        val goalClaims = claimed.filter { it.startsWith("goal:") }
        val claimedWeeks = goalClaims.mapNotNull { weekOf(it) }.groupingBy { it }.eachCount()
        // Review A5: a claim whose week can't be known (its goal is not in this copy) uses room in every week, so the
        // cap can only pay less, never more.
        val unknown = goalClaims.count { weekOf(it) == null }
        val out = mutableListOf<RpgEvent>()
        // D292 (owner card "Only this week counts"): goals pay only in the RPG week they are reached, which is the week
        // the reward round pays them, so no RPG week ever pays more than [WEEK_CAP] goals and nothing piles up late.
        val thisWeek = DayRules.weekStart(today)
        for ((week, list) in cands.filter { it.week == thisWeek }.groupBy { it.week }) {
            val paid = list.filter { it.id in claimed }.map { it.id }.toSet()
            val room = (WEEK_CAP - (claimedWeeks[week] ?: 0) - unknown).coerceAtLeast(0)
            val pick = list.filter { it.id in paid } + list.filter { it.id !in paid }.sortedWith(compareBy({ it.at }, { it.id })).take(room)
            pick.forEach { out += RpgEvent(it.id, "goal", g(GOLD), SHARDS, null, it.label) }
        }
        return out
    }

    /** A new goal, or null when its fields are not valid. Minted id; progress starts now. */
    fun create(kind: String, name: String, item: Item?, moment: Moment?, amount: Double, period: String, due: String?, now: Long, existing: List<PersonalGoal>): PersonalGoal? {
        if (kind !in KINDS || existing.size >= MAX_GOALS) return null
        val hobby = Moment.entries.filter { it in QuestBook.KEYS }
        when (kind) {
            FINISH -> if (item == null || item.moment !in hobby) return null
            AMOUNT -> if (item == null || item.moment !in hobby || amount <= 0 || amount > 100_000) return null
            TIME -> if ((item == null && moment !in hobby) || (item != null && item.moment !in hobby) || amount <= 0 || amount > 100_000) return null
            CUSTOM -> if (name.isBlank() || name.length > 80) return null
        }
        if (period != ONCE && !(period == WEEK && kind == TIME)) return null
        if (due != null && runCatching { LocalDate.parse(due) }.isFailure) return null
        return PersonalGoal(
            id = Ids.minted("goal"), kind = kind, name = name.trim().take(80), item = item?.id,
            moment = if (kind == TIME && item == null) moment?.name else null,
            amount = if (kind == FINISH || kind == CUSTOM) 1.0 else amount, period = period, due = due,
            created = now, vfrom = now,
        )
    }

    /** A new target: raising it keeps the progress, lowering it restarts the count from [now] (no farming). */
    fun edit(g: PersonalGoal, amount: Double, now: Long): PersonalGoal? {
        if (g.state == DONE || g.state == SKIPPED || g.kind == FINISH || g.kind == CUSTOM || amount <= 0 || amount > 100_000) return null
        return g.copy(amount = amount, version = g.version + 1, vfrom = if (amount < g.amount) now else g.vfrom)
    }

    fun update(st: RpgState, id: String, f: (PersonalGoal) -> PersonalGoal?): RpgState? {
        val s = st.stable
        val g = s.goals.firstOrNull { it.id == id } ?: return null
        val n = f(g) ?: return null
        val goals = s.goals.map { if (it.id == id) n else if (n.pinned && it.pinned) it.copy(pinned = false) else it }
        return st.copy(stable = s.copy(goals = goals))
    }

    fun pause(g: PersonalGoal) = if (g.state == ACTIVE) g.copy(state = PAUSED) else null
    fun resume(g: PersonalGoal) = if (g.state == PAUSED) g.copy(state = ACTIVE) else null
    /**
     * D291 / ChatGPT F05: a weekly goal resumed at [now] counts work from the start of the current RPG week (or its own
     * later start): progress already logged this week is kept, and only the current week is ever judged (D292), so a
     * paused week can't pay later. No new saved field.
     */
    fun resume(g: PersonalGoal, now: Long, dayOf: (Long) -> LocalDate = { Rpg.gameDay(it) }) = resume(g)?.let {
        if (it.period != WEEK) it
        else it.copy(vfrom = maxOf(it.vfrom, DayRules.gameDayStart(DayRules.weekStart(dayOf(now)), java.time.ZoneId.systemDefault())))
    }
    fun skip(g: PersonalGoal) = if (g.state == ACTIVE || g.state == PAUSED) g.copy(state = SKIPPED, pinned = false) else null
    fun pin(g: PersonalGoal, on: Boolean) = if (g.state == ACTIVE || g.state == PAUSED || !on) g.copy(pinned = on) else null
    /** Custom goals only: ticked by hand (pays nothing, D180). */
    fun tick(g: PersonalGoal, now: Long) = if (g.kind == CUSTOM && g.state == ACTIVE) g.copy(state = DONE, doneAt = now) else null

    /**
     * Keeps the goals honest on each reward round: a measured once-goal that reached its target is marked done (once;
     * never undone), and an open goal whose title was deleted is skipped (a done one stays done; ids never re-keyed).
     */
    fun settle(goals: List<PersonalGoal>, items: List<Item>, logs: List<LogEntry>, today: LocalDate, now: Long, dayOf: (Long) -> LocalDate, readAt: Long = 0): List<PersonalGoal> {
        if (goals.isEmpty()) return goals
        val ids = items.map { it.id }.toSet()
        val out = goals.map { g ->
            when {
                g.state != ACTIVE && g.state != PAUSED -> g
                // Closeout F03: a goal made or changed after the history was read is not judged by that older copy.
                readAt > 0 && maxOf(g.created, g.vfrom) >= readAt -> g
                g.item != null && g.item !in ids -> g.copy(state = SKIPPED, pinned = false)
                g.state == ACTIVE && g.kind != CUSTOM && g.period == ONCE -> {
                    val (p, t) = progress(g, logs, today, dayOf)
                    if (p >= t) g.copy(state = DONE, doneAt = now) else g
                }
                else -> g
            }
        }
        return if (out == goals) goals else out
    }
}

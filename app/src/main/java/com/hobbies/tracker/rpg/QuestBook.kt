package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Moment
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** P5-02b: one saved quest slot of a day. [key] resolves against the frozen pool ([Rpg.questPool]). */
@Serializable
data class QuestSlot(
    val key: String,
    val tier: String = QuestBook.ADVENTURE,
    val target: Double = 0.0,
    val moment: String = "",
    /** "open", "replaced" (never pays) or "skipped" (hidden, never pays, no penalty). Done is worked out from the logs. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val state: String = QuestBook.OPEN,
    /** Only logs from this moment on count (a replacement counts only logs made after the replace). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val since: Long = 0,
    /** True for a replacement: it can't be replaced again (not rerollable). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val swap: Boolean = false,
)

/** P5-02b: a game day's saved quests. [closed]: pays nothing more (rebuilt from claims, or a key this app doesn't know). */
@Serializable
data class DayAssign(
    val rule: Int = QuestBook.RULE,
    val slots: List<QuestSlot> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val closed: Boolean = false,
)

/** P5-02b: an RPG week's saved raid targets (D179: different hobbies = those going at the week's start, at most 3). */
@Serializable
data class WeekAssign(
    val rule: Int = QuestBook.RULE,
    val minutes: Int = QuestBook.RAID_MINUTES,
    val moments: Int = 3,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val closed: Boolean = false,
)

/**
 * P5-02b (D177, D179, D182): saved daily quests and weekly raids, and the clean switch-over to them.
 *
 * - Switch-over ([switchOver]): new quest rules from the NEXT game day, new raid rules from the NEXT RPG week, stamped as
 *   day/week keys (not timestamps, so a clock or zone change can't move them). Set once, by a reward round.
 * - Days before [StableRewards.questsFrom] keep their old `quests` record and the old pool; weeks before the switch-over
 *   week are never judged again; the switch-over week itself stays on the old rule (6 h, 3 hobbies) until it closes.
 * - From the switch-over on, each day gets at most one quest per hobby that has an active pick (no quest needs variety;
 *   one session can never finish two paying quests), written once and never rewritten.
 * - A day or week with no record but with claimed ids (an older backup restored, claims joined from online) is rebuilt
 *   from those claims and closed: it never pays more than 3 quests + 1 bonus, a week never more than one raid.
 * - Until the owner's numbers card (G05) every slot keeps today's fixed size and pay; easy tier and busy day are off.
 * Pure (no Android): the phone and the unit tests run exactly this code.
 */
object QuestBook {
    const val RULE = 1
    const val ADVENTURE = "adventure"
    const val EPIC = "epic"
    const val OPEN = "open"
    const val REPLACED = "replaced"
    const val SKIPPED = "skipped"
    /** Shown on a quest of a closed day (Hero.quests only). */
    const val CLOSED = "closed"
    const val RAID_MINUTES = 6 * 60
    const val RAID_KEEP_WEEKS = 6L

    /** The keys a hobby can get from the switch-over on (first = its usual one). Kept to moment-bound keys only. */
    val KEYS: Map<Moment, List<String>> = mapOf(
        Moment.QUICK to listOf("manga", "manga5"),
        Moment.CAR to listOf("listen"),
        Moment.BEDTIME to listOf("episode"),
        Moment.DECK to listOf("deck"),
        Moment.BIG_SCREEN to listOf("big"),
        Moment.KOBO to listOf("kobo"),
    )

    fun tierOf(key: String) = if (key == "manga5") EPIC else ADVENTURE

    private fun def(key: String) = Rpg.questPool.firstOrNull { it.key == key }

    private fun parse(s: String): LocalDate? = runCatching { LocalDate.parse(s) }.getOrNull()

    fun switched(s: StableRewards) = s.questsFrom.isNotEmpty()

    /** True when [d] is on the new quest rules. */
    fun isNew(s: StableRewards, d: LocalDate): Boolean = parse(s.questsFrom)?.let { !d.isBefore(it) } ?: false

    /** The switch-over stamp (once): the next game day and the next RPG week. */
    fun switchOver(s: StableRewards, today: LocalDate): StableRewards {
        if (switched(s) || s.version < Stable.VERSION) return s
        return s.copy(questsFrom = Stable.dayKey(today.plusDays(1)), raidsFrom = Stable.dayKey(DayRules.weekStart(today).plusDays(7)))
    }

    /** A fresh assignment for [d]: one slot per hobby going (favourite first when it is going), at most 3. */
    fun assignDay(d: LocalDate, eligible: Set<Moment>, fav: Moment?): DayAssign {
        val order = KEYS.keys.filter { it in eligible }.shuffled(java.util.Random(d.toEpochDay() * 7919 + 1))
        val moments = (listOfNotNull(fav?.takeIf { it in order }) + order).distinct().take(3)
        return DayAssign(slots = moments.map { m ->
            val k = KEYS.getValue(m).first()
            QuestSlot(k, tierOf(k), def(k)!!.target, m.name)
        })
    }

    private fun claimedKeys(claimed: Set<String>, d: LocalDate): List<String> {
        val p = "quest:$d:"
        return claimed.filter { it.startsWith(p) }.map { it.removePrefix(p) }.sorted()
    }

    /**
     * Brings the saved days and weeks up to date (called by [Rpg.hero] on a migrated hero): drops closed days and weeks,
     * rebuilds a day or week that has claims but no record (closed), and writes the assignment of each open new day.
     */
    fun fix(s: StableRewards, start: LocalDate, today: LocalDate, eligible: Set<Moment>, fav: Moment?, claimed: Set<String>): StableRewards {
        val from = Stable.openQuestFrom(s, start, today)
        // Closeout F01 (+ final verification N1): a saved day dropped from the window is never planned again: the floor
        // moves just past the newest dropped record and never back, so a clock set back can't reopen it. It moves only
        // past records really dropped (not to the window's edge), so a clock set far FORWARD by mistake and corrected
        // costs at most the days whose records it dropped (today), never the days after.
        // Once switched, old-rule days (`quests`, read before [Stable.fixQuests] drops them) count too.
        val dropped = (s.assign.keys + (if (switched(s)) s.quests.keys else emptySet())).mapNotNull { parse(it) }.filter { it.isBefore(from) }.maxOrNull()
        val floor = listOfNotNull(parse(s.questFloor), dropped?.plusDays(1)).maxOrNull()?.let { Stable.dayKey(it) } ?: s.questFloor
        val a = s.assign.filterKeys { k -> parse(k)?.let { !it.isBefore(from) } ?: false }.toMutableMap()
        var d = from
        while (!d.isAfter(today)) {
            val k = Stable.dayKey(d)
            if (k !in a && k !in s.quests) {
                val got = claimedKeys(claimed, d)
                when {
                    got.isNotEmpty() || "questall:$d" in claimed -> a[k] = DayAssign(slots = got.map { QuestSlot(it, tierOf(it), def(it)?.target ?: 0.0, def(it)?.moment?.name ?: "") }, closed = true)
                    isNew(s, d) -> a[k] = assignDay(d, eligible, fav)
                }
            }
            d = d.plusDays(1)
        }
        var out = if (a == s.assign && floor == s.questFloor) s else s.copy(assign = a, questFloor = floor)
        // Raids from the switch-over week on.
        val raidsFrom = parse(s.raidsFrom)
        if (raidsFrom != null) {
            val keepFrom = DayRules.weekStart(today).minusWeeks(RAID_KEEP_WEEKS)
            val r = s.raids.filterKeys { k -> parse(k)?.let { !it.isBefore(keepFrom) } ?: false }.toMutableMap()
            // Closeout F01: the same for weeks: a dropped week is never planned again with today's hobbies.
            val droppedWeek = s.raids.keys.mapNotNull { parse(it) }.filter { it.isBefore(keepFrom) }.maxOrNull()
            val raidFloor = listOfNotNull(parse(s.raidFloor), droppedWeek?.plusWeeks(1)).maxOrNull()
            var w = listOfNotNull(raidsFrom, DayRules.weekStart(from), raidFloor).max()
            val now = DayRules.weekStart(today)
            while (!w.isAfter(now)) {
                val k = Stable.dayKey(w)
                if (k !in r) r[k] = if ("raid:$w" in claimed) WeekAssign(closed = true) else WeekAssign(moments = eligible.count { it in KEYS }.coerceIn(1, 3))
                w = w.plusWeeks(1)
            }
            val rf = raidFloor?.let { Stable.dayKey(it) } ?: s.raidFloor
            if (r != s.raids || rf != s.raidFloor) out = out.copy(raids = r, raidFloor = rf)
        }
        return out
    }

    /** True when the day can't pay any more (closed, or a saved key this app doesn't know). */
    fun closed(a: DayAssign): Boolean = a.closed || a.slots.any { def(it.key) == null }

    /** The quests of a saved day as shown (replaced slots left out) and how far [logs] got them. */
    fun quests(d: LocalDate, a: DayAssign, logs: List<LogEntry>, titles: Map<Moment, String>, dayOf: (Long) -> LocalDate): List<Quest> {
        val dayLogs = logs.filter { dayOf(it.at) == d }
        val shut = closed(a)
        return a.slots.filter { it.state != REPLACED }.mapNotNull { sl ->
            val q = def(sl.key) ?: return@mapNotNull null
            val title = q.moment?.let { titles[it] }
            val text = if (title != null && q.story != null) q.story.invoke(Rpg.shortTitle(title)) else q.text
            Quest("quest:$d:${sl.key}", text, q.emoji, q.measure(dayLogs.filter { it.at >= sl.since }), sl.target,
                state = if (shut) CLOSED else sl.state, tier = sl.tier)
        }
    }

    /**
     * True when the all-quests bonus can still be earned on this day: not closed, no slot skipped, and (D182, until the
     * owner's numbers card) three quests to do, as today, so a day with fewer hobbies never makes the bonus cheaper.
     */
    fun bonusPossible(a: DayAssign): Boolean = !closed(a) && a.slots.none { it.state == SKIPPED } && a.slots.count { it.state == OPEN } >= BONUS_QUESTS

    /** D182: the all-quests bonus needs three quests (today's rule) until the numbers card. */
    const val BONUS_QUESTS = 3

    /** Keys of [d] that are done or already paid (review F1: a paid quest stays locked even if its logs are undone). */
    fun lockedKeys(d: LocalDate, done: Set<String>, claimed: Set<String>): Set<String> =
        done + claimed.filter { it.startsWith("quest:$d:") }.map { it.removePrefix("quest:$d:") }

    /** The rewards a saved day pays (each once by id; today's gold rules until the numbers card). */
    fun events(d: LocalDate, a: DayAssign, logs: List<LogEntry>, dayOf: (Long) -> LocalDate, claimed: Set<String> = emptySet(), g: (Int) -> Int): List<RpgEvent> {
        if (closed(a)) return emptyList()
        val qs = quests(d, a, logs, emptyMap(), dayOf).filter { it.state == OPEN }
        // Closeout F02: a day pays at most [DAY_QUESTS] quests whatever the saved record says: quest claims of this day
        // that came from elsewhere (joined online, an older backup) use up the room first. Claims are never removed.
        val paid = claimed.filter { it.startsWith("quest:$d:") }.toSet()
        val room = (DAY_QUESTS - paid.size).coerceAtLeast(0)
        val done = qs.filter { it.done }
        val out = (done.filter { it.id in paid } + done.filter { it.id !in paid }.take(room))
            .map { RpgEvent(it.id, "quest", g(25), 0, "daily", "Quest done: ${it.text}") }.toMutableList()
        // The bonus only when every quest of the saved day is done AND paid through this record (never on joined claims).
        val all = qs.isNotEmpty() && qs.all { it.done } && paid.all { p -> qs.any { it.id == p } } && qs.size <= DAY_QUESTS
        if (bonusPossible(a) && all) out += RpgEvent("questall:$d", "questall", g(50), 1, null, "All daily quests done")
        return out
    }

    /** Closeout F02: the most quests one game day pays (plus one all-quests bonus, paid once by its id). */
    const val DAY_QUESTS = 3

    /** The raid of the week starting [monday] under its saved targets. */
    fun raid(monday: LocalDate, w: WeekAssign, logs: List<LogEntry>, dayOf: (Long) -> LocalDate): Raid {
        val old = Rpg.raid(monday, logs, dayOf)
        return old.copy(targetMinutes = w.minutes, targetMoments = w.moments, closed = w.closed)
    }

    // ------------------------------------------------------------------ replace and skip (no gold, XP, streak or HP change)

    /**
     * Replaces today's open slot [key] once (free, deterministic from the day, not rerollable): another eligible quest of
     * the same size if there is one, else any other; it counts only logs made from [now]. Null when not allowed.
     */
    fun replace(s: StableRewards, d: LocalDate, key: String, eligible: Set<Moment>, doneKeys: Set<String>, now: Long): StableRewards? {
        val a = s.assign[Stable.dayKey(d)] ?: return null
        if (closed(a)) return null
        val sl = a.slots.firstOrNull { it.key == key && it.state == OPEN } ?: return null
        if (sl.swap || key in doneKeys) return null
        val c = candidate(d, a, sl, eligible) ?: return null
        val slots = a.slots.map { if (it === sl) it.copy(state = REPLACED) else it } + QuestSlot(c, tierOf(c), def(c)!!.target, momentOf(c)!!.name, since = now, swap = true)
        return s.copy(assign = s.assign + (Stable.dayKey(d) to a.copy(slots = slots)))
    }

    /** Hides today's open slot [key]: no penalty; the all-quests bonus of that day is then out of reach. */
    fun skip(s: StableRewards, d: LocalDate, key: String, doneKeys: Set<String>): StableRewards? {
        val a = s.assign[Stable.dayKey(d)] ?: return null
        if (closed(a) || key in doneKeys) return null
        val sl = a.slots.firstOrNull { it.key == key && it.state == OPEN } ?: return null
        val slots = a.slots.map { if (it === sl) it.copy(state = SKIPPED) else it }
        return s.copy(assign = s.assign + (Stable.dayKey(d) to a.copy(slots = slots)))
    }

    private fun momentOf(key: String): Moment? = KEYS.entries.firstOrNull { key in it.value }?.key

    /** The replacement for [sl]: a key not used that day, on a hobby going and not held by another open slot. */
    fun candidate(d: LocalDate, a: DayAssign, sl: QuestSlot, eligible: Set<Moment>): String? {
        val used = a.slots.map { it.key }.toSet()
        val held = a.slots.filter { it !== sl && it.state != REPLACED }.map { it.moment }.toSet()
        val pool = KEYS.filterKeys { it in eligible && it.name !in held }.values.flatten().filter { it !in used }
            .shuffled(java.util.Random(d.toEpochDay() * 7919 + 2))
        return pool.firstOrNull { tierOf(it) == sl.tier } ?: pool.firstOrNull()
    }
}

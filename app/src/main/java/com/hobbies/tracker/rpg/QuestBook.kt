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
    /**
     * D291 (numbers card "Balanced"): a day or week planned from this rule on is sized from the owner's own history and
     * pays by size. It is the "from" stamp of rule 5: days saved under [RULE] keep their fixed size and 25 gold forever.
     */
    const val SIZED = 2
    /** D291: a slot turned easy by "Busy day" (sized and paid as easy; that day's all-quests bonus is then out of reach). */
    const val BUSY = "busy"
    const val EASY = "easy"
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

    /**
     * A fresh assignment for [d]: one slot per hobby going (favourite first when it is going), at most 3. With [typ]
     * (D291) the day is [SIZED]: the slots are normal, easy and hard in that order, each sized from its hobby's
     * typical day before [d]; without it, today's fixed sizes ([RULE]).
     */
    fun assignDay(d: LocalDate, eligible: Set<Moment>, fav: Moment?, typ: ((Moment) -> Double?)? = null): DayAssign {
        val order = KEYS.keys.filter { it in eligible }.shuffled(java.util.Random(d.toEpochDay() * 7919 + 1))
        val moments = (listOfNotNull(fav?.takeIf { it in order }) + order).distinct().take(3)
        if (typ != null) return DayAssign(rule = SIZED, slots = moments.mapIndexed { i, m ->
            val tier = SIZED_TIERS[i]
            QuestSlot(KEYS.getValue(m).first(), tier, QuestSizes.target(m, tier, typ(m), QuestSizes.BALANCED), m.name)
        })
        return DayAssign(slots = moments.map { m ->
            val k = KEYS.getValue(m).first()
            QuestSlot(k, tierOf(k), def(k)!!.target, m.name)
        })
    }

    /** D291: the sizes of a [SIZED] day's slots, in slot order (favourite first). */
    val SIZED_TIERS = listOf(ADVENTURE, EASY, EPIC)

    /**
     * D291: a hobby's typical day before [d]: the median amount (in its quest's unit) of its active game days among the
     * [QuestSizes.WINDOW] days before [d]; null with fewer than [QuestSizes.MIN_DAYS] such days (then today's size).
     */
    fun typical(m: Moment, d: LocalDate, logs: List<LogEntry>, dayOf: (Long) -> LocalDate): Double? {
        val q = def(KEYS[m]?.first() ?: return null) ?: return null
        val from = d.minusDays(QuestSizes.WINDOW.toLong())
        val byDay = logs.filter { l -> dayOf(l.at).let { !it.isBefore(from) && it.isBefore(d) } }.groupBy { dayOf(it.at) }
        return QuestSizes.typical(byDay.values.map { q.measure(it) })
    }

    /** D291: the minutes of each of the 4 RPG weeks before the week starting [monday] (the raid's typical week). */
    fun weekMinutes(monday: LocalDate, logs: List<LogEntry>, dayOf: (Long) -> LocalDate): List<Int> = (1..4).map { k ->
        val s = monday.minusWeeks(k.toLong())
        val e = s.plusDays(6)
        logs.filter { l -> dayOf(l.at).let { !it.isBefore(s) && !it.isAfter(e) } }.sumOf { it.minutes }
    }

    private fun claimedKeys(claimed: Set<String>, d: LocalDate): List<String> {
        val p = "quest:$d:"
        return claimed.filter { it.startsWith(p) }.map { it.removePrefix(p) }.sorted()
    }

    /**
     * Brings the saved days and weeks up to date (called by [Rpg.hero] on a migrated hero): drops closed days and weeks,
     * rebuilds a day or week that has claims but no record (closed), and writes the assignment of each open new day.
     */
    fun fix(
        s: StableRewards, start: LocalDate, today: LocalDate, eligible: Set<Moment>, fav: Moment?, claimed: Set<String>,
        logs: List<LogEntry>? = null, dayOf: (Long) -> LocalDate = { Rpg.gameDay(it) },
    ): StableRewards {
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
                    // D291: only today is planned sized; a missed earlier day of the window keeps today's fixed rule.
                    isNew(s, d) -> a[k] = assignDay(d, eligible, fav, if (logs != null && d == today) { m -> typical(m, d, logs, dayOf) } else null)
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
                if (k !in r) r[k] = when {
                    "raid:$w" in claimed -> WeekAssign(closed = true)
                    // D291: the current week (only) is sized from the 4 weeks before it.
                    logs != null && w == now -> WeekAssign(rule = SIZED, minutes = QuestSizes.raidMinutes(weekMinutes(w, logs, dayOf), QuestSizes.BALANCED), moments = eligible.count { it in KEYS }.coerceIn(1, 3))
                    else -> WeekAssign(moments = eligible.count { it in KEYS }.coerceIn(1, 3))
                }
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
            val text = if (a.rule >= SIZED) sizedText(sl, title?.let { Rpg.shortTitle(it) })
                else if (title != null && q.story != null) q.story.invoke(Rpg.shortTitle(title)) else q.text
            Quest("quest:$d:${sl.key}", text, q.emoji, q.measure(dayLogs.filter { it.at >= sl.since }), sl.target,
                state = if (shut) CLOSED else sl.state, tier = sl.tier, gold = goldOf(a, sl))
        }
    }

    /**
     * True when the all-quests bonus can still be earned on this day: not closed, no slot skipped, and (D182, until the
     * owner's numbers card) three quests to do, as today, so a day with fewer hobbies never makes the bonus cheaper.
     */
    fun bonusPossible(a: DayAssign): Boolean = !closed(a) && a.slots.none { it.state == SKIPPED || it.tier == BUSY } && a.slots.count { it.state == OPEN } >= BONUS_QUESTS

    /** D182: the all-quests bonus needs three quests (today's rule) until the numbers card. */
    const val BONUS_QUESTS = 3

    /**
     * Whether the screen offers Swap/Skip for [q]: an open slot that is not done and not paid. A quest paid and then
     * undone is locked ([lockedKeys]) and [skip] would refuse it, so it shows no Skip (DEFERRED P5-02b r2 B-N1).
     */
    fun canAct(q: Quest, claimed: Set<String>): Boolean = !q.done && q.state == OPEN && q.id !in claimed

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
            .map { RpgEvent(it.id, "quest", g(it.gold), 0, "daily", "Quest done: ${it.text}") }.toMutableList()
        // The bonus only when every quest of the saved day is done AND paid through this record (never on joined claims).
        val all = qs.isNotEmpty() && qs.all { it.done } && paid.all { p -> qs.any { it.id == p } } && qs.size <= DAY_QUESTS
        if (bonusPossible(a) && all) out += RpgEvent("questall:$d", "questall", g(50), 1, null, "All daily quests done")
        return out
    }

    /** D291: a slot's gold: by size on a [SIZED] day, today's 25 on a day saved under the fixed rule. */
    fun goldOf(a: DayAssign, sl: QuestSlot): Int = if (a.rule >= SIZED) QuestSizes.BALANCED.tier(sl.tier).gold else 25

    /** D291: the wording of a sized quest, from its hobby and target. */
    fun sizedText(sl: QuestSlot, title: String?): String {
        val n = sl.target
        fun num(x: Double) = if (x % 1.0 == 0.0) x.toInt().toString() else String.format(java.util.Locale.ROOT, "%.1f", x)
        fun time(min: Double): String {
            val m = min.toInt()
            return when {
                m < 60 -> "$m minutes"
                m % 60 == 0 -> "${m / 60} hour" + (if (m == 60) "" else "s")
                else -> "${m / 60} h ${m % 60} min"
            }
        }
        val of = title?.let { " of $it" } ?: ""
        return when (Moment.entries.firstOrNull { it.name == sl.moment }) {
            Moment.QUICK -> "Read ${num(n)} chapter${if (n == 1.0) "" else "s"}" + (title?.let { " of $it" } ?: " of manga")
            Moment.CAR -> "Listen to ${time(n)}" + (title?.let { " of $it" } ?: " of your audiobook")
            Moment.BEDTIME -> "Watch ${num(n)} episode${if (n == 1.0) "" else "s"}$of"
            Moment.DECK -> "Play ${time(n)}" + (title?.let { " of $it" } ?: " on the Steam Deck")
            Moment.BIG_SCREEN -> "Play ${time(n)}" + (title?.let { " of $it" } ?: " on the big screen")
            Moment.KOBO -> "Read ${num(n)}%" + (title?.let { " of $it" } ?: " of your Kobo book")
            null -> def(sl.key)?.text ?: ""
        }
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
    fun replace(s: StableRewards, d: LocalDate, key: String, eligible: Set<Moment>, doneKeys: Set<String>, now: Long, typ: ((Moment) -> Double?)? = null): StableRewards? {
        val a = s.assign[Stable.dayKey(d)] ?: return null
        if (closed(a)) return null
        val sl = a.slots.firstOrNull { it.key == key && it.state == OPEN } ?: return null
        if (sl.swap || key in doneKeys) return null
        val c = candidate(d, a, sl, eligible) ?: return null
        val m = momentOf(c)!!
        // D291: on a sized day the replacement keeps the slot's size, measured on the new hobby's typical day.
        val next = if (a.rule >= SIZED) QuestSlot(c, sl.tier, QuestSizes.target(m, sl.tier, typ?.invoke(m), QuestSizes.BALANCED), m.name, since = now, swap = true)
            else QuestSlot(c, tierOf(c), def(c)!!.target, m.name, since = now, swap = true)
        val slots = a.slots.map { if (it === sl) it.copy(state = REPLACED) else it } + next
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

    /**
     * D291 "Busy day": on today's [SIZED] day, turns every open slot that isn't done into its easy version ([BUSY]),
     * counting only logs from [now]. Done slots keep their pay; the all-quests bonus of that day is then out of reach.
     * No gold, XP, streak or HP change. Null when nothing would change.
     */
    fun busyDay(s: StableRewards, d: LocalDate, doneKeys: Set<String>, now: Long, typ: (Moment) -> Double?): StableRewards? {
        val a = s.assign[Stable.dayKey(d)] ?: return null
        if (closed(a) || a.rule < SIZED) return null
        var changed = false
        val slots = a.slots.map { sl ->
            val m = Moment.entries.firstOrNull { it.name == sl.moment }
            // Review A3/B7: a slot that is already easy keeps its progress (nothing to make smaller).
            if (sl.state != OPEN || sl.key in doneKeys || sl.tier == BUSY || sl.tier == EASY || m == null) sl
            else { changed = true; sl.copy(tier = BUSY, target = QuestSizes.target(m, BUSY, typ(m), QuestSizes.BALANCED), since = now) }
        }
        return if (!changed) null else s.copy(assign = s.assign + (Stable.dayKey(d) to a.copy(slots = slots)))
    }

    /** D291: true when "Busy day" can still change today's saved day. */
    fun busyPossible(a: DayAssign, doneKeys: Set<String>): Boolean =
        !closed(a) && a.rule >= SIZED && a.slots.any { it.state == OPEN && it.key !in doneKeys && it.tier != BUSY && it.tier != EASY }

    private fun momentOf(key: String): Moment? = KEYS.entries.firstOrNull { key in it.value }?.key

    /** The replacement for [sl]: a key not used that day, on a hobby going and not held by another open slot. */
    fun candidate(d: LocalDate, a: DayAssign, sl: QuestSlot, eligible: Set<Moment>): String? {
        val used = a.slots.map { it.key }.toSet()
        val held = a.slots.filter { it !== sl && it.state != REPLACED }.map { it.moment }.toSet()
        // D291: a sized day offers each hobby's usual key only (the size comes from the slot, not the key).
        val pool = KEYS.filterKeys { it in eligible && it.name !in held }.values.map { if (a.rule >= SIZED) it.take(1) else it }.flatten().filter { it !in used }
            .shuffled(java.util.Random(d.toEpochDay() * 7919 + 2))
        return pool.firstOrNull { tierOf(it) == sl.tier } ?: pool.firstOrNull()
    }
}

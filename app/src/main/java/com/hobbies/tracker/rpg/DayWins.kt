package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Moment

/**
 * P5-03a (D184–D186, design `master-kit/reports/P5-03_design.md` §3.1–3.3): the day's first win, the quiet combo and
 * the visible streak tiers.
 *
 * - **First win** `first:<gameDay>`: the first qualifying hobby log of a game day (the surprise rule, [Surprises.eligible]:
 *   a `PLUS` or `TIMER` log with progress from any source; never `SYNC`, `FINISH`, prayer or gym) pays once. It sits
 *   inside the surprise cap of 3 a day, after owed pity chests and before the log's own rolls ([Surprises.rollOne]). On a
 *   full day it waits for the next qualifying log with room that same day; a day that ends full has no first win.
 * - **Combo** `combo2:<gameDay>` / `combo3:<gameDay>` (D185: on, quiet, never nudges): 2 and then 3 different switched-on
 *   moments with qualifying activity that game day. Own class, outside the surprise cap. Nothing ever asks for one.
 * - Both start only from [StableRewards.winsFrom] (rule 5), stamped at ACTIVATION ([activate]: 04:00 of the next game day,
 *   after a checked safety copy; owner numbers card D291), never retroactively: until then (0) nothing is paid. Amounts are frozen
 *   per id in the day record ([SurpriseDay.wins]), so an Undo and redo pays exactly the same.
 * - Undo: the gift keeps its paying log ([SurpriseGift.log]); a first win stays while any qualifying log of its day is
 *   live (it moves to that log), a combo while its day still has enough live distinct moments ([SurpriseGift.need]).
 * - **Streak tiers** (D186: 3 / 7 / 30 days): shown beside the flame, derived from the same visible streak; they pay and
 *   take nothing (I12 producer: [tier]).
 */
object DayWins {
    const val FIRST = "first"
    const val COMBO = "combo"
    const val RULE_VERSION = 1

    /** Amounts, owner numbers card D291 "Balanced" (2026-12-15). Gold perks apply once, when the amount is first frozen. */
    const val FIRST_GOLD_MIN = 10
    const val FIRST_GOLD_SPREAD = 11
    const val COMBO2_GOLD = 15
    const val COMBO3_GOLD = 25

    fun firstId(day: String) = "$FIRST:$day"
    fun comboId(n: Int, day: String) = "$COMBO$n:$day"
    fun isFirst(id: String) = id.startsWith("$FIRST:")
    fun isCombo(id: String) = id.startsWith("${COMBO}2:") || id.startsWith("${COMBO}3:")
    fun isWin(id: String) = isFirst(id) || isCombo(id)

    /** How many distinct moments a combo id needs (0 for anything else). */
    fun need(id: String): Int = when {
        id.startsWith("${COMBO}2:") -> 2
        id.startsWith("${COMBO}3:") -> 3
        else -> 0
    }

    /**
     * P5-03a activation (D184, owner numbers card D291 "Balanced"): stamps [StableRewards.winsFrom] once, at 04:00 of the
     * game day after [today] (so the day it switches never pays a "first" win for a later log). Only on a migrated hero;
     * a stamp is never moved. The caller passes only a round whose checked safety copy succeeded (fail closed).
     */
    fun activate(s: StableRewards, today: java.time.LocalDate, zone: java.time.ZoneId): StableRewards {
        if (s.winsFrom > 0 || s.version < Stable.VERSION) return s
        val at = com.hobbies.tracker.data.DayRules.gameDayStart(today.plusDays(1), zone)
        return s.copy(winsFrom = at)
    }

    /** P5-03a closeout F02: [day] (ISO) can still pay a first win or combo (not before [StableRewards.winsFloor]). */
    fun open(s: StableRewards, day: String) = s.winsFloor.isEmpty() || day >= s.winsFloor

    /** The game day (ISO) of a first-win or combo id. */
    fun dayOf(id: String): String = id.substringAfter(':')

    /**
     * P5-03a closeout F02: an Undo shortfall is kept while its reward can still be paid again. Ordinary surprises keep the
     * P4-07 two days; a first win or combo keeps it as long as its day is open ([open]), so a late log can't pay it twice.
     */
    fun keepShort(s: StableRewards, id: String, short: UndoShort, now: Long) =
        now - short.at < UndoShort.KEEP_MS || (isWin(id) && open(s, dayOf(id)))

    /** True when rule 5's start has been stamped and [at] is on or after it. */
    fun on(s: StableRewards, at: Long) = s.winsFrom > 0 && at >= s.winsFrom

    /** The first win's raw gold for [day] (seeded once per day; frozen by the caller). */
    fun firstGold(seed: Long, day: String): Int = FIRST_GOLD_MIN + Surprises.rnd(seed, firstId(day)).nextInt(FIRST_GOLD_SPREAD)

    fun comboGold(n: Int) = if (n >= 3) COMBO3_GOLD else COMBO2_GOLD

    fun firstEvent(day: String, gold: Int, log: Long) =
        RpgEvent(firstId(day), FIRST, gold, 0, null, "First win of the day", 1, day = day, log = log)

    fun comboEvent(n: Int, day: String, gold: Int, log: Long) =
        RpgEvent(comboId(n, day), COMBO, gold, 0, null, if (n >= 3) "Three hobbies today" else "Two hobbies today", 1, day = day, log = log)

    /** What a combo counts for a log: its moment, or "" when that moment is switched off (Kobo off, D100). */
    fun momentKey(m: Moment, off: Set<Moment>) = if (m in off) "" else m.name

    /** Distinct switched-on moments among the live qualifying logs of a day. */
    fun liveMoments(rec: SurpriseDay?, live: Set<Long>): Int =
        rec?.moms.orEmpty().filter { (id, m) -> id in live && m.isNotEmpty() }.values.distinct().size

    /**
     * The log that still earns a first win or combo [id] after Undo, or null when it is no longer earned (taken back).
     * A first win moves to another live qualifying log of its day (so an undone +1 among several never takes it back).
     */
    fun liveLog(id: String, gift: SurpriseGift, rec: SurpriseDay?, live: Set<Long>): Long? {
        if (isFirst(id)) {
            gift.log?.takeIf { it in live }?.let { return it }
            return rec?.moms.orEmpty().keys.filter { it in live }.minOrNull()
        }
        return if (liveMoments(rec, live) >= gift.need.coerceAtLeast(need(id))) (gift.log ?: 0L) else null
    }

    // ------------------------------------------------------------------ streak tiers (D186, I12)

    enum class Tier(val label: String, val emoji: String, val days: Int) {
        NONE("", "", 0), BRONZE("Bronze", "🥉", 3), SILVER("Silver", "🥈", 7), GOLD("Gold", "🥇", 30)
    }

    /** The I12 producer value (widgets, P7-07, consume it later; version 1 = these thresholds). */
    data class StreakTier(val tier: Tier, val days: Int, val version: Int = RULE_VERSION)

    fun tierOf(days: Int): Tier = Tier.entries.last { days >= it.days }

    fun tier(days: Int) = StreakTier(tierOf(days.coerceAtLeast(0)), days.coerceAtLeast(0))

    /** " · 🥈 Silver" beside a flame, or "" below bronze. */
    fun tierSuffix(days: Int): String = tierOf(days).let { if (it == Tier.NONE) "" else " · ${it.emoji} ${it.label}" }
}

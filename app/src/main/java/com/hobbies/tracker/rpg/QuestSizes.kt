package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Moment
import kotlin.math.ceil
import kotlin.math.floor

/**
 * P5-02b numbers follow-up (D182, G05): adaptive quest and raid sizes from the owner's own history. Pure.
 * A moment's "typical day" is the median amount of its active game days in the [WINDOW] days before the day; a tier
 * scales it, then floors and caps hold it in a sane range. With too little history the fixed size of today is used.
 * The values in [Params] are the owner's numbers card; the simulator (test code) compares candidate sets.
 */
object QuestSizes {
    const val WINDOW = 28
    const val MIN_DAYS = 4

    /** Today's fixed adventure size per moment, in the quest's own unit (chapters, minutes, episodes, percent). */
    val FIXED: Map<Moment, Double> = mapOf(
        Moment.QUICK to 3.0, Moment.CAR to 30.0, Moment.BEDTIME to 1.0,
        Moment.DECK to 60.0, Moment.BIG_SCREEN to 60.0, Moment.KOBO to 10.0,
    )

    /** The smallest step a target moves in (minutes in quarter hours, Kobo in 5 %). */
    val STEP: Map<Moment, Double> = mapOf(
        Moment.QUICK to 1.0, Moment.CAR to 15.0, Moment.BEDTIME to 1.0,
        Moment.DECK to 15.0, Moment.BIG_SCREEN to 15.0, Moment.KOBO to 5.0,
    )

    data class Tier(val scale: Double, val floor: Double, val cap: Double, val gold: Int)

    /** Floors and caps are multiples of today's fixed size; [gold] is the pay of one quest of that tier. */
    data class Params(
        val easy: Tier, val adventure: Tier, val epic: Tier,
        val raidScale: Double, val raidFloorMin: Int, val raidCapMin: Int,
        val bonusGold: Int = 50,
    ) {
        /** A busy-day slot ([QuestBook.BUSY]) is sized and paid as an easy one. */
        fun tier(t: String) = when (t) { QuestBook.EASY, QuestBook.BUSY -> easy; QuestBook.EPIC -> epic; else -> adventure }
    }

    /**
     * The owner's numbers card "Balanced" (D291, 2026-12-15 00:11 UTC): easy / normal / hard quests at 0.5 / 1.0 / 1.25
     * of the hobby's typical day (floors 1/3, 1, 1.25 and caps 1, 2, 2.5 of today's fixed size) paying 25 / 30 / 45 gold;
     * the all-quests bonus stays 50 gold + 1 shard; the raid is 75 % of the typical week, 3 to 10 hours (pay unchanged).
     */
    val BALANCED = Params(Tier(0.5, 1.0 / 3, 1.0, 25), Tier(1.0, 1.0, 2.0, 30), Tier(1.25, 1.25, 2.5, 45), 0.75, 180, 600)

    /** The median of a moment's active days (amount > 0); null when it has fewer than [MIN_DAYS]. */
    fun typical(days: List<Double>): Double? {
        val a = days.filter { it > 0 }.sorted()
        if (a.size < MIN_DAYS) return null
        return if (a.size % 2 == 1) a[a.size / 2] else (a[a.size / 2 - 1] + a[a.size / 2]) / 2
    }

    /** The target of a [tier] quest on [m] for a moment whose typical day is [typ] (null = not enough history). */
    fun target(m: Moment, tier: String, typ: Double?, p: Params): Double {
        val fixed = FIXED.getValue(m)
        val step = STEP.getValue(m)
        val t = p.tier(tier)
        val raw = (typ ?: fixed) * t.scale
        val v = raw.coerceIn(fixed * t.floor, fixed * t.cap)
        // ChatGPT F03: rounding up to a whole step never goes past the cap (rounds down to the last step under it).
        val top = (floor(fixed * t.cap / step + 1e-6) * step).coerceAtLeast(step)
        return (ceil(v / step - 1e-6) * step).coerceAtMost(top).coerceAtLeast(step)
    }

    /**
     * The raid's hobby-time target: the typical week (median of the past weeks' minutes, quiet weeks included as 0,
     * ChatGPT F01) scaled, floored and capped; in half hours, never past the cap.
     */
    fun raidMinutes(weeks: List<Int>, p: Params): Int {
        if (weeks.isEmpty()) return QuestBook.RAID_MINUTES
        val a = weeks.sorted()
        val typ = if (a.size % 2 == 1) a[a.size / 2].toDouble() else (a[a.size / 2 - 1] + a[a.size / 2]) / 2.0
        val v = (typ * p.raidScale).coerceIn(p.raidFloorMin.toDouble(), p.raidCapMin.toDouble())
        return (ceil(v / 30 - 1e-9) * 30).toInt()
    }
}

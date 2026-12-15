package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Moment
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/**
 * Small surprises on top of the steady rewards, so logging never feels the same twice:
 * a critical hit, a mystery chest (guaranteed at least every [PITY] logs), a rare lucky find,
 * and one golden day a week with double the chance for one hobby.
 *
 * Fair and calm by design:
 * - Only your own +1 and timer logs count (not syncs), and only those made after this feature
 *   arrived ([RpgState.surprisesFrom]), so old history never pays out all at once.
 * - At most [DAILY_CAP] surprises per game day (04:00 to 04:00), so tapping +1 for show doesn't pay.
 * - Every roll is seeded from your hero seed and the log id, so the same log always gives the same result.
 */
object Surprises {
    const val CRIT = 0.12
    const val CHEST = 0.08
    const val LUCKY = 0.01
    const val PITY = 12
    const val DAILY_CAP = 3

    /** Moments that can have a golden day. Never the car (eyes on the road) or bedtime (no reason to stay up). */
    val goldenMoments = listOf(Moment.QUICK, Moment.KOBO, Moment.DECK, Moment.BIG_SCREEN)

    fun rnd(seed: Long, key: String): java.util.Random =
        java.util.Random(seed * 1_000_003L + key.hashCode().toLong() * 7919L + key.length)

    /** The golden day of the week that [day] is in, and its moment. Same answer on every call. */
    fun golden(seed: Long, day: LocalDate, active: Set<Moment>): Pair<LocalDate, Moment>? {
        val options = goldenMoments.filter { it in active }
        if (options.isEmpty()) return null
        val week = day.get(IsoFields.WEEK_BASED_YEAR) * 100 + day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        val r = rnd(seed, "golden:$week")
        val monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return monday.plusDays(r.nextInt(7).toLong()) to options[r.nextInt(options.size)]
    }

    fun goldenToday(seed: Long, today: LocalDate, active: Set<Moment>): Moment? =
        golden(seed, today, active)?.takeIf { it.first == today }?.second

    /** Size of a 10% loot drop: usually normal, sometimes double, now and then a rich vein. */
    fun dropMultiplier(seed: Long, dropId: String): Int {
        val x = rnd(seed, "size:$dropId").nextDouble()
        return when { x < 0.05 -> 5; x < 0.30 -> 2; else -> 1 }
    }

    /** What's inside a mystery chest. */
    enum class Prize { STICKER, SHARDS, GOLD, FREEZE }

    fun prize(r: java.util.Random): Prize {
        val x = r.nextDouble()
        return when { x < 0.45 -> Prize.STICKER; x < 0.70 -> Prize.SHARDS; x < 0.90 -> Prize.GOLD; else -> Prize.FREEZE }
    }

    /** Only your own +1 and timer logs with some progress count (not syncs or finishes). */
    fun eligible(l: LogEntry) = (l.kind == "PLUS" || l.kind == "TIMER") && (l.units > 0 || l.minutes > 0)

    /** The golden date of [day]'s week (the same for every hobby). */
    fun goldenDate(seed: Long, day: LocalDate): LocalDate {
        val week = day.get(IsoFields.WEEK_BASED_YEAR) * 100 + day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        val monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return monday.plusDays(rnd(seed, "golden:$week").nextInt(7).toLong())
    }

    /** The inputs of one log's roll, fixed when it is rolled (B03a): golden day, boss tier, title and day. */
    data class Roll(val seed: Long, val log: LogEntry, val golden: Moment?, val tier: Int, val title: String, val day: String)

    data class Rolled(val events: List<RpgEvent>, val sinceChest: Int, val pityOwed: Int)

    /**
     * Rolls one log. [count] surprises were already given that day, [sinceChest] logs passed since the last chest and
     * [pityOwed] guaranteed chests are waiting. The odds are the same as before B03a; what changed (decision D05):
     * - The cap of [DAILY_CAP] per day holds for everything, the guaranteed (pity) chest too.
     * - A guarantee that comes due on a full day is kept ([Rolled.pityOwed]) and paid on the next log with room,
     *   instead of breaking the cap. That log's own chest roll is then skipped (one chest per log); its crit and lucky
     *   rolls still happen if there is room left.
     */
    /*
     * P5-03a (D184, C05 cap order): [first] is the day's first win when it is still owed. It is paid after an owed pity
     * chest and before this log's own chest / crit / lucky rolls, inside the same cap of [DAILY_CAP]. Without it (null,
     * and always while first wins are off) the roll is exactly the B03a/D05 roll.
     */
    fun rollOne(r: Roll, count: Int, sinceChest: Int, pityOwed: Int, gold: (Int) -> Int = { it }, first: RpgEvent? = null): Rolled {
        val l = r.log
        val rr = rnd(r.seed, "s:${l.id}")
        val goldenBoost = if (r.golden == l.moment) 2.0 else 1.0
        val xChest = rr.nextDouble(); val xCrit = rr.nextDouble(); val xLucky = rr.nextDouble()
        val out = mutableListOf<RpgEvent>()
        var n = count; var since = sinceChest; var owed = pityOwed
        fun room() = n < DAILY_CAP
        fun chest(pity: Boolean) {
            n++; since = 0
            val pr = rnd(r.seed, "chest:${l.id}")
            val t = r.tier
            out += when (prize(pr)) {
                Prize.STICKER -> RpgEvent("chest:${l.id}", "chest", 0, 0, "daily", "Mystery chest: a sticker", t, day = r.day, pity = pity)
                Prize.SHARDS -> RpgEvent("chest:${l.id}", "chest", 0, 2, null, "Mystery chest: 2 gear pieces", t, day = r.day, pity = pity)
                Prize.GOLD -> { val g = gold((20 + pr.nextInt(61)) * t); RpgEvent("chest:${l.id}", "chest", g, 0, null, "Mystery chest: $g gold", t, day = r.day, pity = pity) }
                Prize.FREEZE -> RpgEvent("chest:${l.id}", "chest", 0, 0, null, "Mystery chest: a streak freeze", t, freezes = 1, day = r.day, pity = pity)
            }
        }
        val pityPaid = owed > 0 && room()
        if (pityPaid) { owed--; chest(pity = true) }
        if (first != null && room()) { n++; out += first }
        if (!pityPaid) when {
            xChest < CHEST * goldenBoost && room() -> chest(pity = false)
            since + 1 >= PITY -> if (room()) chest(pity = true) else { owed++; since = 0 }
            else -> since++
        }
        if (xCrit < CRIT * goldenBoost && room()) {
            n++
            val g = gold((15 * r.tier * goldenBoost).roundToInt())
            out += RpgEvent("crit:${l.id}", "crit", g, 0, null, "Critical hit on ${r.title}", r.tier, day = r.day)
        }
        if (xLucky < LUCKY && room()) {
            n++
            out += RpgEvent("lucky:${l.id}", "lucky", 0, 0, "lucky", "Lucky find while on ${r.title}", r.tier, day = r.day)
        }
        return Rolled(out, since, owed)
    }

    /**
     * Every surprise that [logs] since [from] earn when rolled one by one in order, from a fresh start
     * (0 = feature not started yet, so none). Used by tests and simulations; the app rolls each log once
     * through [Stable.rollSurprises]. [tierOf] gives the boss tier (1..5) of an item, [titleOf] its title,
     * [gold] applies gold perks.
     */
    fun events(
        logs: List<LogEntry>,
        from: Long,
        seed: Long,
        active: Set<Moment>,
        dayOf: (Long) -> LocalDate,
        tierOf: (Long) -> Int,
        titleOf: (Long) -> String,
        gold: (Int) -> Int = { it },
    ): List<RpgEvent> {
        if (from <= 0) return emptyList()
        val out = mutableListOf<RpgEvent>()
        val perDay = HashMap<LocalDate, Int>()
        var since = 0; var owed = 0
        val eligible = logs.filter { it.at >= from && eligible(it) }.sortedWith(compareBy<LogEntry> { it.at }.thenBy { it.id })
        for (l in eligible) {
            val day = dayOf(l.at)
            val r = Roll(seed, l, goldenToday(seed, day, active), tierOf(l.itemId).coerceIn(1, 5), Rpg.shortTitle(titleOf(l.itemId)), day.toString())
            val res = rollOne(r, perDay[day] ?: 0, since, owed, gold)
            perDay[day] = (perDay[day] ?: 0) + res.events.size
            since = res.sinceChest; owed = res.pityOwed
            out += res.events
        }
        return out
    }

    fun isSurprise(id: String) = id.startsWith("crit:") || id.startsWith("chest:") || id.startsWith("lucky:") || DayWins.isWin(id) || Expeditions.isExp(id)

    /** The log a surprise came from, so Undo can take it back. */
    fun logIdOf(id: String): Long? = id.substringAfter(':').toLongOrNull()

    /** How long Undo can take a surprise back. */
    const val UNDO_WINDOW_MS = 10 * 60_000L

    /**
     * A surprise whose log was undone is taken back (its gold, gear, freeze and sticker),
     * so tapping +1 and Undo can't farm chests. Older surprises are forgotten and stay yours.
     *
     * P4-07 closeout (finding 1, final verification 1): [protect] are the surprises paid by another round after this
     * round started reading the history [logIds] came from (an order kept by [HeroBook], never the wall clock, which can
     * jump). Such a surprise can't be in that history, so a missing log says nothing about it: it is kept, and the next
     * round, which reads the history again, decides.
     */
    fun revokeUndone(st: RpgState, logIds: Set<Long>, now: Long, protect: Set<String> = emptySet()): RpgState {
        if (st.recentSurprises.isEmpty()) return st
        var s = st
        val keep = mutableMapOf<String, SurpriseGift>()
        val dropped = mutableSetOf<String>()
        var stable = s.stable
        fun takeBack(id: String, gift: SurpriseGift) {
            val before = s
            val stickers = s.stickers.toMutableMap()
            gift.sticker?.let { sid -> val n = (stickers[sid] ?: 0) - 1; if (n > 0) stickers[sid] = n else stickers.remove(sid) }
            // Final verification 1: lifetime gold earned goes down by the gold really taken back (the part already
            // spent stays earned; the redo then pays only the rest), so one surprise adds its value exactly once.
            val takenGold = minOf(gift.gold, s.gold)
            s = s.copy(
                gold = s.gold - takenGold, goldEarned = (s.goldEarned - takenGold).coerceAtLeast(0),
                shards = (s.shards - gift.shards).coerceAtLeast(0), freezesBought = (s.freezesBought - gift.freezes).coerceAtLeast(0),
                stickers = stickers,
            )
            // P4-07 closeout (finding 1): what was already spent and couldn't be taken back is kept off a redo.
            // (Plus what this payment itself held back for an earlier short Undo: still owed.)
            val shortGold = gift.gold - (before.gold - s.gold) + gift.held
            val shortShards = gift.shards - (before.shards - s.shards) + gift.heldShards
            if (shortGold > 0 || shortShards > 0) stable = stable.copy(undoShort = stable.undoShort + (id to UndoShort(now, shortGold, shortShards)))
            // P4-07 (D140): the take-back is a correction entry linked to the surprise it undoes (its exact change,
            // never below 0). A later redo reuses the frozen roll and is a new payment of the same id.
            val nth = before.ledger.entries.count { it.cls == Ledger.CORRECTION && it.link == id } + 1
            s = Ledger.record(before, s, "undo:$id:$nth", Ledger.CORRECTION, now, link = id)
            dropped += id
            // B03a: the freeze from the chest goes, the day's slot is free again, and a guaranteed chest is owed again
            // (it was earned by the logs before, so Undo must not throw it away). The log stays "rolled".
            // P5-03a: a combo is outside the cap, so it frees no slot.
            if (gift.freezes > 0) stable = stable.copy(tokens = stable.tokens.filterNot { it.id == id })
            // P5-10: an expedition gift has its own cap (counted from claims), so it frees no surprise slot either.
            if (!DayWins.isCombo(id) && !Expeditions.isExp(id)) gift.day?.let { d -> stable.surpriseDays[d]?.let { rec -> stable = stable.copy(surpriseDays = stable.surpriseDays + (d to rec.copy(count = (rec.count - 1).coerceAtLeast(0)))) } }
            if (gift.pity) stable = stable.copy(pityOwed = stable.pityOwed + 1)
        }
        for ((id, gift) in s.recentSurprises) {
            val logId = Surprises.logIdOf(id)
            when {
                now - gift.at >= UNDO_WINDOW_MS -> Unit // old enough: it is yours to keep
                id in protect -> keep[id] = gift // paid after this round's history was read
                // P5-03a: a first win stays while any qualifying log of its day is live (it moves to that log); a combo
                // while its day keeps enough distinct live moments. Found through the stored log, never the day id.
                DayWins.isWin(id) -> {
                    val rec = gift.day?.let { stable.surpriseDays[it] }
                    // Closeout F01: without its day record (closed while the gift was new) a win can't be judged: it is
                    // kept, never taken back for a missing record (the closed day can't pay it again: winsFloor).
                    if (rec == null) { keep[id] = gift; continue }
                    val live = DayWins.liveLog(id, gift, rec, logIds)
                    if (live != null) keep[id] = if (DayWins.isFirst(id)) gift.copy(log = live) else gift else takeBack(id, gift)
                }
                logId != null && logId !in logIds -> takeBack(id, gift)
                else -> keep[id] = gift
            }
        }
        return s.copy(recentSurprises = keep, claimed = s.claimed - dropped, stable = stable)
    }

}

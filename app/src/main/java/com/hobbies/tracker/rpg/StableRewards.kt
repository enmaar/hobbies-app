package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.DayClock
import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * B03a: the few reward inputs that must not change after the fact, saved inside the hero file (rpg_state.json, and so in
 * every backup). Everything else is still worked out from your hobby history, as before (decision D20: no full ledger).
 *
 * What is kept, and why:
 * - [tokens]: every streak freeze with the moment you got it, so a freeze only protects days from then on.
 * - [xp]: per title, the XP already earned and at which rate, so a class or perk change only affects new progress.
 * - [peakLevel]: the highest level reached; a correction can lower XP but never the level.
 * - [quests] and [golden]: a day's quests and a week's golden day, fixed once they are chosen.
 * - [tiers]: a boss's tier when it first gave loot.
 * - surprise bookkeeping ([surpriseDays], [sinceChest], [pityOwed]): each log is rolled once; pity waits for room.
 *
 * [version] 0 means "not migrated yet": the first reward round after the update (or after restoring an older backup)
 * migrates the hero once, from that moment ([from]); see [Stable.migrate].
 */
@Serializable
data class StableRewards(
    val version: Int = 0,
    /** The migration moment: rules from B03a apply to activity from here on. */
    val from: Long = 0,
    val fromDay: String = "",
    val peakLevel: Int = 0,
    /** XP that the old formula gave and that no title accounts for (moved titles, logs of deleted titles). */
    val xpAdjust: Double = 0.0,
    /** Item id -> XP earned by that title. */
    val xp: Map<String, ItemXp> = emptyMap(),
    val tokens: List<FreezeToken> = emptyList(),
    /** Frost Ward ranks that have already given their freeze. */
    val frostGranted: Int = 0,
    /** Game day (ISO) -> the keys of that day's three quests. */
    val quests: Map<String, List<String>> = emptyMap(),
    /** Week ("2026-W49") -> "golden date|MOMENT" (or "date|" when no hobby could have one). */
    val golden: Map<String, String> = emptyMap(),
    /** Item id -> boss tier when it first gave loot. */
    val tiers: Map<String, Int> = emptyMap(),
    /** Logs before this moment are never rolled for surprises. Moves forward with a 7-day window. */
    val surpriseFloor: Long = 0,
    /** Game day (ISO) -> logs already rolled and surprises given that day. */
    val surpriseDays: Map<String, SurpriseDay> = emptyMap(),
    /** Logs since the last mystery chest. */
    val sinceChest: Int = 0,
    /** Guaranteed chests that came due on a full day and wait for the next day with room. */
    val pityOwed: Int = 0,
    /** What the migration found, kept as evidence (and for an owner-approved freeze compensation). */
    val migration: MigrationNote? = null,
    /**
     * B03b one day rule: 1 once the hero uses [com.hobbies.tracker.data.DayRules] (game day 04:00 to 04:00, DST-safe,
     * each moment in the zone the phone was in). [dayRuleAt] is the switch-over moment: days before it keep the results
     * they were settled with, and the visible streak still counts the calendar days it counted then ([DayClock.since]).
     */
    val dayRule: Int = 0,
    val dayRuleAt: Long = 0,
    /** Time zones the phone was in, oldest first (B03b). The first one stands for all history before B03b. */
    val zones: List<com.hobbies.tracker.data.ZoneMark> = emptyList(),
    /**
     * B20 (D64): item id -> its boss run. Made once from the boss as it is (so nothing moves at the switch-over); from then
     * on the max HP is fixed, and a new length estimate keeps the HP where it is and spreads the rest over the new length.
     */
    val bosses: Map<String, BossRun> = emptyMap(),
    /**
     * B21 (D67): item id -> its runs and completion records (history; kept when the title is deleted, D69). Boss runs and
     * tiers of a replay use the key `<id>:r<n>` ([Runs.key]); the first run keeps the plain item id.
     */
    val runs: Map<String, TitleRuns> = emptyMap(),
    /** B21: when the runs were first set up on this hero (0 = not yet; then every finished title gets its run-1 record). */
    val runsFrom: Long = 0,
    /** P4-07 (D143): replay runs of audiobooks that start from this moment count the book position (up to 2× the time). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val speedFrom: Long = 0,
    /**
     * P4-07 closeout (finding 1, owner choice): surprise id -> what its Undo could not take back (already spent). A redo of
     * that surprise pays that much less, so a surprise is never worth more than once. Kept for [UndoShort.KEEP_MS].
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val undoShort: Map<String, UndoShort> = emptyMap(),
    /**
     * P4-14b (D157, D158): every favourite-hobby pick, oldest first, with the class the hero had then (the class ->
     * favourite mapping record, G11). Empty = no favourite yet: the class bonus applies, exactly as before.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val favs: List<FavMark> = emptyList(),
    /** P4-14b: every class (look) change from P4-14b on, oldest first (class history, D155). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val looks: List<LookMark> = emptyList(),
    /**
     * P4-14b (D157): every Cozy on/off switch, oldest first. Never trimmed: the day walk reads it from the hero's first day,
     * so dropping a mark would bring old penalties back. Empty = Adventure since the start.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val modes: List<ModeMark> = emptyList(),
    /**
     * P5-02b (D179, D182): the saved daily quests from [questsFrom] on, game day (ISO) -> its slots. Written once, at the
     * first reward round that sees the day; never rewritten by later hobby, title, favourite or Cozy changes. Days before
     * [questsFrom] keep using [quests] exactly as before. Same 35-day window.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val assign: Map<String, DayAssign> = emptyMap(),
    /** P5-02b: the saved weekly raids from [raidsFrom] on, Monday (ISO) -> its targets. Kept 6 weeks. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val raids: Map<String, WeekAssign> = emptyMap(),
    /** P5-02b switch-over: the first game day (ISO) on the new quest rules ("" = not switched yet). Set once. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val questsFrom: String = "",
    /** P5-02b switch-over: the first RPG week (its Monday, ISO) on the new raid rules ("" = not switched yet). Set once. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val raidsFrom: String = "",
    /** P5-02b (D180): the owner's personal goals (ids `goal_<32 hex>`, D128 kind `goal`). Never hard-deleted. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val goals: List<PersonalGoal> = emptyList(),
    /**
     * P5-02b closeout F01: the day after the newest saved quest day dropped from the 35-day window, never moved back (ISO
     * day; "" = none yet): a clock set back can't reopen a day whose saved record was already dropped.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val questFloor: String = "",
    /** P5-02b closeout F01: the same for raid weeks (the Monday after the newest dropped week; never moved back). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val raidFloor: String = "",
    /**
     * P5-03a (D184, rule 5): first wins and combos ([DayWins]) count qualifying logs from this moment on. 0 = not active.
     * Stamped once at ACTIVATION (after the owner's numbers card and a checked safety copy), never at install; P5-03a
     * itself never stamps it, so it ships switched off.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val winsFrom: Long = 0,
    /**
     * P5-03a closeout F02: the oldest game day (ISO) that can still pay a first win or combo; "" = none set yet. It is the
     * day after the newest surprise-day record dropped from the window, and never moves back, so a clock set back can't
     * reopen a closed day. While a day is on or after it, the day's Undo shortfall ([undoShort]) is kept, so a late log can't pay it twice.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val winsFloor: String = "",
    /**
     * P5-06a (D205–D208): item id -> its fights ([Encounter]), oldest first; never removed (a won fight stays won). Online
     * read-only with the rest of the hero (rule 6). Empty (not written) in every older hero.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val encounters: Map<String, List<Encounter>> = emptyMap(),
    /**
     * P5-06a: encounters count from this moment on. 0 = off. Stamped once at ACTIVATION (P5-06b, after the D209 numbers
     * card and a checked safety copy), never moved; P5-06a itself never stamps it, so it ships switched off.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val encountersFrom: Long = 0,
    /**
     * P5-08a (D215, D216, D322): item id -> its one companion ([CompanionRec]), for all runs; never removed (a deleted title
     * keeps its companion's history). Phone only writer; online read-only with the rest of the hero (rule 6). Empty (not
     * written) in every older hero.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val companions: Map<String, CompanionRec> = emptyMap(),
    /** P5-08a: companions count from this moment (the rollout, after its checked safety copy). 0 = not rolled out yet. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val companionsFrom: Long = 0,
    /** P5-10 (D219): expedition gifts pay only from this moment (stamped by P5-10's activation). 0 = off; P5-08a never stamps it. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val giftsFrom: Long = 0,
    /**
     * P6-09 (D262, D265, D430; backup format 29): permanent collections. [collectionsFrom] = the activation moment (rule 5:
     * only milestones crossed at or after it pay, claims `col:<slug>:<key>` in [RpgState.claimed]); [colDone] = one mark per
     * set the first time it is seen complete (never trimmed; its monument comes from the mark); [collectionsOff] = the
     * owner's opt-out (hides progress, pauses claims and marks; earned ones stay). See [CollectionBook].
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val collectionsFrom: Long = 0,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val colDone: List<CollDone> = emptyList(),
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val collectionsOff: Boolean = false,
    /**
     * P6-11b (D269 A, D685–D687; backup format 32): the owner's opt-in ascension marks, append-only and never trimmed
     * (a cancel is its own mark). Looks only: no claim, gold or number. See [Ascension].
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val ascend: List<AscMark> = emptyList(),
)

/** P6-09: a set first seen complete at [at]; [paid] = completed at or after `collectionsFrom` (false: "before records"). */
@Serializable
data class CollDone(val slug: String, val at: Long, val paid: Boolean)

/** P4-14b: a favourite-hobby pick. [moment] and [cls] are names kept as text (an unknown name never breaks the hero). */
@Serializable
data class FavMark(val at: Long, val moment: String, val cls: String? = null)

/** P4-14b: a class (look) change. */
@Serializable
data class LookMark(val at: Long, val cls: String)

/** P4-14b: Cozy switched on ([cozy] true) or off. */
@Serializable
data class ModeMark(val at: Long, val cozy: Boolean)

/** P4-07 closeout: the part of a surprise its Undo could not take back ([at] = when). */
@Serializable
data class UndoShort(val at: Long, val gold: Int = 0, val shards: Int = 0) {
    /**
     * P5-03a closeout F02: kept one day longer than the surprise window (was 2 days), so a late log that replays an undone
     * roll inside the window can never be paid in full again. (First wins and combos: also while their day is open.)
     */
    companion object { const val KEEP_MS = (Stable.SURPRISE_WINDOW_DAYS + 1) * 24 * 3_600_000L }
}

/**
 * B20 (D64), closeout F02: one boss run. [maxHp] is fixed for the run.
 *
 * Progress is measured in the title's own unit ([kind]: "pct" %, "ch" chapters, "left" audiobook minutes done,
 * "ep:<counts>" episodes watched with those season counts, "min:<minutes per unit>" minutes of work) against a
 * denominator [den] in that unit; [p] is the progress last seen. Until the first change of the denominator
 * ([anchored] false) the damage is exactly the old progress fraction (as before B20).
 *
 * When the denominator changes (a new length, new chapter or episode counts), progress that happened at the same time
 * is first counted under the OLD denominator, then that damage becomes the anchor: at progress [p0] the damage was [d0],
 * and the rest of the HP is spread over [rest] more units of work. Below the anchor (an undo or a correction) the damage
 * goes straight back to 0. So the HP never comes back from an estimate change, never jumps, and real progress always hits.
 */
@Serializable
data class BossRun(
    val maxHp: Int,
    val kind: String = "",
    val den: Double = 0.0,
    val p: Double = 0.0,
    val anchored: Boolean = false,
    val p0: Double = 0.0,
    val d0: Double = 0.0,
    val rest: Double = 0.0,
) {
    val pristine: Boolean get() = !anchored

    /** The damage (0..0.99 of the max HP; 1 only when finished) at progress [x] in this run's unit. */
    fun damage(x: Double): Double = when {
        !anchored -> if (den > 0) x / den else 0.0
        x >= p0 -> if (rest > 0) d0 + (1 - d0) * ((x - p0) / rest).coerceAtMost(1.0) else d0
        p0 <= 0.0 -> d0
        else -> d0 * x / p0
    }.coerceIn(0.0, 0.99)
}

/**
 * XP of one title. [hiMin] is the most minutes ever credited and [hiXp] the XP they earned (each minute at the rate of
 * the moment it was first credited). Now [min] minutes count: below the high-water mark XP scales down proportionally
 * (a correction or undo), and only minutes beyond it earn new XP, at the rate of that moment.
 */
@Serializable
data class ItemXp(val hiMin: Double = 0.0, val hiXp: Double = 0.0, val min: Double = 0.0) {
    val xp: Double get() = if (hiMin <= 0.0) 0.0 else hiXp * (min.coerceIn(0.0, hiMin) / hiMin)
}

/** One streak freeze. It can protect a missed game day on or after the day it was got ([at] 0 = any day, legacy). */
@Serializable
data class FreezeToken(val id: String, val at: Long)

/**
 * One game day of surprises: the logs already rolled ([seen]) and how many surprises the day gave ([count]).
 * B03a corrections: [items] remembers each rolled log's title, and [replays] which new log stands in for an undone one
 * (new log id -> the id whose roll it reuses), so undoing a +1 and adding it again can't roll the dice again.
 */
@Serializable
data class SurpriseDay(
    val seen: List<Long> = emptyList(),
    val count: Int = 0,
    val items: Map<Long, Long> = emptyMap(),
    val replays: Map<Long, Long> = emptyMap(),
    val rolls: Map<Long, FrozenRoll> = emptyMap(),
    /** B03b: when each rolled log happened, so a redo just after the 04:00 reset can still find its undone log. */
    val times: Map<Long, Long> = emptyMap(),
    /**
     * P5-03a: every log of the day rolled while first wins and combos were on -> its moment ("" = a switched-off moment,
     * which never counts for a combo). Undo reads it to see whether a first win or combo is still earned.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val moms: Map<Long, String> = emptyMap(),
    /** P5-03a: first win / combo id -> the gold frozen at its first payment (a redo pays exactly this, never more). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val wins: Map<String, Int> = emptyMap(),
)

/**
 * The inputs of a first roll that can change later (B03a closeout): whether it was a golden-day log and the gold each
 * surprise paid. A replay after undo reuses them, so moving the title to the golden moment or buying a gold perk in
 * between can't make the same roll pay more. (The boss tier is already fixed per title in [StableRewards.tiers].)
 */
@Serializable
data class FrozenRoll(val tier: Int = 1, val golden: Boolean = false, val gold: Map<String, Int> = emptyMap())

@Serializable
data class MigrationNote(
    val at: Long,
    val xp: Int,
    val level: Int,
    val lastLevel: Int,
    val freezesOwned: Int,
    val freezesSpentOnPastDays: Int,
    val freezesLeft: Int,
    val missedDays: Int,
)

object Stable {
    const val VERSION = 1
    /** Quests are checked for today and the 35 days before; older days are closed. */
    const val QUEST_WINDOW_DAYS = 35L
    /** A log is rolled for surprises if it arrives within 7 days (web or Claude logs can arrive late). */
    const val SURPRISE_WINDOW_DAYS = 7L
    const val GOLDEN_KEEP_WEEKS = 8L
    /** The migration keeps yesterday open (as well as today) for rewards that may still be owed. */
    const val PENDING_DAYS = 1L
    /** Claim id of the one-time freeze compensation (decision D29). */
    const val COMP_FREEZE_ID = "comp:freeze:b03a"
    /** B03b: the version of the one day rule ([StableRewards.dayRule]). */
    const val DAY_RULE = 1
    /**
     * B03b: an undone +1 from the game day before can be "redone" by a log of the same title made at most this long after
     * it (Undo itself only works for 5 minutes). The redo reuses the first roll and counts for the first log's day, so
     * crossing 04:00 never gives a fresh roll. A log made later than this is new activity with its own roll.
     */
    const val REDO_WINDOW_MS = 60 * 60_000L

    /** B03b: shown after buying a freeze (RpgStore.buyFreeze). A freeze covers the current game day or a later one. */
    const val FREEZE_READY = "Streak freeze ready ❄️ It protects a missed day from today on (days end at 04:00)."

    fun dayKey(d: LocalDate) = d.toString()
    fun weekKey(d: LocalDate) = "${d.get(IsoFields.WEEK_BASED_YEAR)}-W${d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}"

    // ------------------------------------------------------------------ freezes and missed days

    /** The result of walking the days since the hero was made, up to (not including) today. */
    data class DayWalk(
        val missed: List<LocalDate>,
        /** Missed days saved by the free weekly freeze or a streak freeze (shared with the visible streak). */
        val covered: Set<LocalDate>,
        val usedTokens: Map<LocalDate, String>,
        val tokensLeft: Int,
        val hp: Int,
    )

    /**
     * Walks every day from [start] to yesterday. A day without activity or break is saved by the free weekly freeze
     * (when on, after an active day, once per week), else by the oldest unused freeze that was got on or before that day,
     * else it is missed. Pure: the same history and freezes always give the same answer, so a freeze is never spent twice.
     */
    fun walk(
        start: LocalDate, today: LocalDate, activeDays: Set<LocalDate>, pauseDays: Set<LocalDate>, freezeOn: Boolean,
        tokens: List<FreezeToken>, ironCut: Double, dayOf: (Long) -> LocalDate,
        weekId: (LocalDate) -> Int = DayRules::legacyWeekId,
        newRulesFrom: LocalDate? = null,
    ): DayWalk {
        val pool = tokens.sortedWith(compareBy<FreezeToken> { it.at }.thenBy { it.id })
        val from = pool.map { if (it.at <= 0) LocalDate.MIN else dayOf(it.at) }
        val used = BooleanArray(pool.size)
        val missed = mutableListOf<LocalDate>()
        val covered = mutableSetOf<LocalDate>()
        val usedTokens = mutableMapOf<LocalDate, String>()
        val usedWeeks = HashSet<Int>()
        // B03b closeout: the RPG (ISO) weeks in which a free freeze was used. In the week of the switch-over, days before it
        // keep their old week numbers (settled), which can differ around New Year; a day after it may only use the free
        // freeze if none was used in that whole ISO week, so the switch never adds one.
        val usedIsoWeeks = HashSet<Int>()
        var hp = 100
        var d = start
        while (d.isBefore(today)) {
            if (d in activeDays) hp = min(100, hp + 25)
            else if (d in pauseDays) { /* a break day: nothing lost, nothing healed */ }
            else {
                val week = weekId(d)
                val prevActive = d.minusDays(1) in activeDays
                val t = pool.indices.firstOrNull { !used[it] && !from[it].isAfter(d) }
                when {
                    freezeOn && prevActive && week !in usedWeeks && (newRulesFrom == null || d.isBefore(newRulesFrom) || DayRules.weekId(d) !in usedIsoWeeks) -> {
                        usedWeeks += week; usedIsoWeeks += DayRules.weekId(d); covered += d
                    }
                    t != null -> { used[t] = true; covered += d; usedTokens[d] = pool[t].id }
                    else -> { missed += d; hp = max(0, hp - (30 * ironCut).roundToInt()) }
                }
            }
            d = d.plusDays(1)
        }
        return DayWalk(missed, covered, usedTokens, used.count { !it }, hp)
    }

    /** Before B03a every freeze could protect any day (the bug): the hero's freezes as such tokens. */
    fun legacyTokens(st: RpgState): List<FreezeToken> =
        List(st.freezesBought + st.perk(Perk.FROST)) { FreezeToken("legacy:${it + 1}", 0) }

    fun tokensOf(st: RpgState): List<FreezeToken> = if (st.stable.version >= VERSION) st.stable.tokens else legacyTokens(st)

    /** A new Frost Ward rank gives its freeze from the moment it is learned. */
    fun grantFrost(st: RpgState, now: Long): RpgState {
        val s = st.stable
        if (s.version < VERSION) return st
        val ranks = st.perk(Perk.FROST)
        if (ranks <= s.frostGranted) return st
        val add = (s.frostGranted + 1..ranks).map { FreezeToken("frost:$it", now) }
        return st.copy(stable = s.copy(tokens = s.tokens + add, frostGranted = ranks))
    }

    // ------------------------------------------------------------------ B03b: the one day rule

    /**
     * Brings a hero up to date before any reward is worked out: the B03a migration (once), Frost Ward freezes, and the
     * B03b day rule ([adoptDayRules]). Pure: the same inputs always give the same state.
     */
    fun upToDate(st: RpgState, snap: Snapshot, freezeOn: Boolean, now: Long, zone: ZoneId): RpgState =
        adoptDayRules(grantFrost(migrate(st, snap, freezeOn, now, zone), now), now, zone)

    /**
     * Switches a migrated hero to the B03b day rule once ([StableRewards.dayRule]), and afterwards records a new time zone
     * when the phone is in one. Nothing is paid or taken away here; earlier days keep their settled results.
     */
    fun adoptDayRules(st: RpgState, now: Long, zone: ZoneId): RpgState {
        val s = st.stable
        if (s.version < VERSION) return st
        if (s.dayRule < DAY_RULE) {
            return st.copy(stable = s.copy(dayRule = DAY_RULE, dayRuleAt = now, zones = listOf(com.hobbies.tracker.data.ZoneMark(0, zone.id))))
        }
        val last = s.zones.lastOrNull()
        if (last != null && last.zone == zone.id) return st
        // A new zone counts from now (never earlier, so a settled day can't move). Marks stay in time order.
        // P4-14b closeout F02: and only after every favourite, look and Cozy mark (the phone clock may have been set back
        // since one was stamped), so no mark's game day is read in the new zone and no settled day is forgiven or revived.
        val lastMark = maxOf(s.favs.lastOrNull()?.at ?: Long.MIN_VALUE, s.looks.lastOrNull()?.at ?: Long.MIN_VALUE, s.modes.lastOrNull()?.at ?: Long.MIN_VALUE)
        val at = maxOf(now, last?.from ?: 0, if (lastMark == Long.MIN_VALUE) Long.MIN_VALUE else lastMark + 1)
        return st.copy(stable = s.copy(zones = s.zones + com.hobbies.tracker.data.ZoneMark(at, zone.id)))
    }

    /** How this hero turns moments into game days. A hero without the day rule (no class yet) uses the new rule. */
    fun clockOf(st: RpgState, zone: ZoneId): DayClock {
        val s = st.stable
        return if (s.version >= VERSION && s.dayRule >= DAY_RULE) DayClock(s.zones, s.dayRuleAt, zone) else DayClock(fallback = zone)
    }

    // ------------------------------------------------------------------ XP

    /** Minutes each title has earned: its logs, or its own progress when that is more (progress from before the app). */
    fun credited(snap: Snapshot, runs: Map<String, TitleRuns> = emptyMap()): Map<String, Pair<Moment, Double>> {
        val byItem = snap.logs.groupBy { it.itemId }
        val out = LinkedHashMap<String, Pair<Moment, Double>>()
        snap.items.forEach { i ->
            val logged = byItem[i.id]?.sumOf { it.minutes }?.toDouble() ?: 0.0
            out[i.id.toString()] = i.moment to (logged + legacyOf(i, logged, byItem[i.id].orEmpty(), runs[i.id.toString()]))
        }
        // Logs of a title that no longer exists (deleted elsewhere) still count, as before.
        byItem.forEach { (id, l) ->
            if (out[id.toString()] == null) out[id.toString()] = l.maxBy { it.at }.moment to l.sumOf { it.minutes }.toDouble()
        }
        return out
    }

    /**
     * B21 (D68): progress minutes no log covers. In a replay (run 2+) the earlier runs' share is frozen ([TitleRuns.frozenMin])
     * and the current run only counts its own logs against its own progress, so going back to the start never lowers XP.
     */
    fun legacyOf(i: com.hobbies.tracker.data.Item, logged: Double, logs: List<LogEntry>, tr: TitleRuns?): Double {
        if (tr == null || tr.run <= 1 || i.type == com.hobbies.tracker.data.MediaType.GAME) return Rpg.legacyMinutes(i, logged) + (tr?.frozenMin ?: 0.0)
        val inRun = logs.filter { it.at >= tr.runStart }.sumOf { it.minutes }.toDouble()
        // P7-08 (D720): a replay run starts again from 0, so an imported title's imported part is not left out of it.
        return tr.frozenMin + Rpg.legacyMinutes(i, inRun, imported = false)
    }

    /**
     * XP per minute right now: +20 % for the favourite hobby (P4-14b, D157) or, while none was ever picked, for the
     * class's moments (as before); then Scholar and (on a 3+ day streak) Flame Keeper.
     */
    fun rate(m: Moment, st: RpgState, streak: Int): Double {
        val bonus = if (st.stable.favs.isNotEmpty()) {
            if (favourite(st) == m) FAVOURITE_BONUS else 1.0
        } else {
            val cls = st.cls
            if (cls != null && m in cls.bonusMoments) FAVOURITE_BONUS else 1.0
        }
        return bonus * (1 + 0.05 * st.perk(Perk.SCHOLAR) + (if (streak >= 3) 0.05 * st.perk(Perk.FLAME) else 0.0))
    }

    // ------------------------------------------------------------------ P4-14b: favourite hobby and Cozy (D157, D158)

    const val FAVOURITE_BONUS = 1.2
    /** Favourite picks and class changes kept (only the last one drives a rule). [StableRewards.modes] is never trimmed. */
    const val MARKS_KEEP = 200

    /** The favourite hobby now (the last pick), or null: none picked yet, or a name this version doesn't know. */
    fun favourite(st: RpgState): Moment? = st.stable.favs.lastOrNull()?.let { f -> Moment.entries.firstOrNull { it.name == f.moment } }

    /** True when Cozy is on now. */
    fun cozyNow(st: RpgState): Boolean = st.stable.modes.lastOrNull()?.cozy == true

    /**
     * When a new mark is stamped: never before a moment the hero has already seen, so setting the phone clock back can't
     * make a switch count for days that were already settled (review round 1, A-F3 / B-B4). The floor is the latest of:
     * every earlier mark, zone mark, freeze, ledger entry and checkpoint, the set-up and day-rule moments, and the start
     * of the newest game day a reward round has fixed quests for (that round settled every day before it).
     */
    fun markTime(st: RpgState, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val s = st.stable
        val questDay = (s.quests.keys + s.assign.keys).mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.maxOrNull()
        val questStart = questDay?.atTime(DayRules.RESET_HOUR, 0)?.atZone(zone)?.toInstant()?.toEpochMilli() ?: 0L
        return maxOf(
            maxOf(now, s.favs.lastOrNull()?.at ?: 0L, s.looks.lastOrNull()?.at ?: 0L, s.modes.lastOrNull()?.at ?: 0L, s.zones.lastOrNull()?.from ?: 0L),
            maxOf(s.tokens.maxOfOrNull { it.at } ?: 0L, st.ledger.entries.maxOfOrNull { it.at } ?: 0L, st.ledger.cp?.at ?: 0L, s.from, s.dayRuleAt),
            questStart,
        )
    }

    /** True while marks may be written: a hero with a class that finished its one-time B03a set-up. */
    fun canMark(st: RpgState): Boolean = st.cls != null && st.stable.version >= VERSION

    fun withFavourite(st: RpgState, m: Moment, now: Long): RpgState {
        if (!canMark(st) || favourite(st) == m) return st
        val s = st.stable
        return st.copy(stable = s.copy(favs = (s.favs + FavMark(markTime(st, now), m.name, st.heroClass)).takeLast(MARKS_KEEP)))
    }

    fun withLook(st: RpgState, cls: HeroClass, now: Long): RpgState {
        if (!canMark(st) || st.heroClass == cls.name) return st
        val s = st.stable
        return st.copy(heroClass = cls.name, stable = s.copy(looks = (s.looks + LookMark(markTime(st, now), cls.name)).takeLast(MARKS_KEEP)))
    }

    fun withCozy(st: RpgState, on: Boolean, now: Long): RpgState {
        if (!canMark(st) || cozyNow(st) == on) return st
        val s = st.stable
        return st.copy(stable = s.copy(modes = s.modes + ModeMark(markTime(st, now), on)))
    }

    /**
     * The game days from [start] to [today] on which Cozy was on at some moment (D157 break-day rule: such a day without
     * hobby time loses nothing, uses no freeze and keeps the streak). Switching on counts from that game day; switching
     * off counts from the next one. Pure: the same marks always give the same days.
     */
    fun cozyDays(st: RpgState, start: LocalDate, today: LocalDate, dayOf: (Long) -> LocalDate): Set<LocalDate> {
        val marks = st.stable.modes
        if (marks.isEmpty() || today.isBefore(start)) return emptySet()
        val out = HashSet<LocalDate>()
        fun add(a: LocalDate, b: LocalDate) {
            var d = maxOf(a, start)
            val end = minOf(b, today)
            while (!d.isAfter(end)) { out += d; d = d.plusDays(1) }
        }
        var onFrom: LocalDate? = null
        for (m in marks) {
            if (m.cozy) { if (onFrom == null) onFrom = dayOf(m.at) }
            else onFrom?.let { add(it, dayOf(m.at)); onFrom = null }
        }
        onFrom?.let { add(it, today) }
        return out
    }

    fun advanceXp(book: Map<String, ItemXp>, credited: Map<String, Pair<Moment, Double>>, st: RpgState, streak: Int): Map<String, ItemXp> {
        val out = LinkedHashMap(book)
        val keys = book.keys + credited.keys
        for (k in keys) {
            val (m, minutes) = credited[k] ?: (null to 0.0)
            val e = out[k] ?: ItemXp()
            out[k] = if (m != null && minutes > e.hiMin + 1e-9) {
                ItemXp(minutes, e.hiXp + (minutes - e.hiMin) * rate(m, st, streak), minutes)
            } else e.copy(min = minutes)
        }
        return out
    }

    fun rawXp(s: StableRewards): Double = s.xpAdjust + s.xp.values.sumOf { it.xp }

    /** The pre-B03a XP formula, used once by the migration so that nothing earned is lost. */
    fun legacyRawXp(snap: Snapshot, st: RpgState, streak: Int): Double {
        val cls = st.cls
        val loggedByItem = snap.logs.groupBy { it.itemId }.mapValues { (_, l) -> l.sumOf { it.minutes }.toDouble() }
        val minutesByMoment = HashMap<Moment, Double>()
        snap.logs.forEach { minutesByMoment[it.moment] = (minutesByMoment[it.moment] ?: 0.0) + it.minutes }
        snap.items.forEach { i -> minutesByMoment[i.moment] = (minutesByMoment[i.moment] ?: 0.0) + Rpg.legacyMinutes(i, loggedByItem[i.id] ?: 0.0) }
        var xpD = 0.0
        minutesByMoment.forEach { (m, min) -> xpD += min * (if (cls != null && m in cls.bonusMoments) 1.2 else 1.0) }
        return xpD * (1 + 0.05 * st.perk(Perk.SCHOLAR) + (if (streak >= 3) 0.05 * st.perk(Perk.FLAME) else 0.0))
    }

    // ------------------------------------------------------------------ migration

    /**
     * Migrates a hero made before B03a, once ([StableRewards.version] 0 -> 1). Running it again changes nothing.
     * Nothing earned is taken away and nothing old pays out again:
     * - XP, level, missed days and HP stay exactly what the old rules showed at this moment (XP per title is recorded
     *   at the old rates; the small difference from moved titles goes to [StableRewards.xpAdjust]).
     * - Freezes: the old rules already spent some freezes on past missed days; those stay spent on the same days
     *   (the purchase dates were never recorded, so which of them were spent wrongly can't be known). The freezes that are
     *   left keep working, from now on only. [MigrationNote] records the numbers for an owner-approved compensation.
     * - Quests and surprises before this moment are closed: today's quests are fixed as they are now; surprises count
     *   only logs from now on, with the pity counter and today's count taken from the rewards really given.
     * - Bosses that already gave loot keep their current tier.
     */
    fun migrate(st: RpgState, snap: Snapshot, freezeOn: Boolean, now: Long, zone: ZoneId = ZoneId.systemDefault()): RpgState {
        if (st.stable.version >= VERSION || st.cls == null) return st
        // B03b: the migration repeats the old engine exactly, so it uses the old day rule (and the old calendar streak).
        val gameDay = { t: Long -> DayRules.legacyGameDay(t, zone) }
        val today = gameDay(now)
        val start = if (st.startedAt > 0) gameDay(st.startedAt) else today
        val activeDays = snap.logs.map { gameDay(it.at) }.toSet()
        val ironCut = 1 - 0.3 * st.perk(Perk.IRON)
        // The old streak (without the hero's saved days), as the old Flame Keeper bonus used it.
        val oldStreak = snap.copy(savedDays = emptySet()).legacyCalendarStreak

        // Freezes: replay the old rule, then keep the spent ones on their days and the rest from now on.
        val legacy = legacyTokens(st)
        val old = walk(start, today, activeDays, snap.pauseDays, freezeOn, legacy, ironCut, gameDay)
        val spent = legacy.size - old.tokensLeft
        val tokens = List(spent) { FreezeToken("legacy:${it + 1}", 0) } + List(old.tokensLeft) { FreezeToken("legacy:${spent + it + 1}", now) }

        // XP: per title at the old rate; the rest of the old total in xpAdjust.
        val oldRaw = legacyRawXp(snap, st, oldStreak)
        val credited = credited(snap)
        val book = credited.mapValues { (_, v) -> ItemXp(v.second, v.second * rate(v.first, st, oldStreak), v.second) }
        val adjust = oldRaw - book.values.sumOf { it.xp }
        val owed = old.missed.count { m -> activeDays.count { it.isAfter(m) && !it.isAfter(today) } < Rpg.COMEBACK_DAYS }
        val oldXp = Rpg.fairXp(max(0, oldRaw.roundToInt()), owed, ironCut)
        val oldLevel = Rpg.levelFor(oldXp)

        // Bosses that already gave loot keep the tier they have now.
        val tiers = snap.items.filter { i -> st.claimed.any { it == "kill:${i.id}" || it.startsWith("drop:${i.id}:") } }
            .associate { it.id.toString() to Rpg.tier(it) }

        // Quests of today and yesterday, fixed as the old rules chose them (they may still be owed: a save can be taken
        // between a +1 and its reward round); earlier days are closed.
        val active = snap.items.filter { it.status == com.hobbies.tracker.data.Status.ACTIVE }.map { it.moment }.toSet()
        val openFrom = maxOf(start, today.minusDays(PENDING_DAYS))
        val quests = generateSequence(openFrom) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }
            .associate { dayKey(it) to Rpg.questKeys(it, active) }

        // Surprises: logs of today and yesterday may still be owed theirs, so they are rolled (the same log always rolls
        // the same; what was already given is in claimed and isn't paid again). Older logs are closed. The pity counter
        // and each open day's count come from the surprises really given.
        val floor = openFrom.atTime(DayRules.RESET_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        val eligible = snap.logs.filter { st.surprisesFrom > 0 && it.at >= st.surprisesFrom && it.at < floor && Surprises.eligible(it) }
            .sortedWith(compareBy<LogEntry> { it.at }.thenBy { it.id })
        val lastChest = eligible.indexOfLast { "chest:${it.id}" in st.claimed }
        val sinceChest = min(Surprises.PITY - 1, eligible.size - 1 - lastChest)
        val openDays = snap.logs.filter { st.surprisesFrom > 0 && it.at >= st.surprisesFrom && it.at >= floor && Surprises.eligible(it) }
            .groupBy { dayKey(gameDay(it.at)) }
            .mapValues { (_, ls) -> ls.sumOf { l -> listOf("chest", "crit", "lucky").count { k -> "$k:${l.id}" in st.claimed } } }
            .filterValues { it > 0 }

        val note = MigrationNote(now, oldXp, oldLevel, st.lastLevel, legacy.size, spent, old.tokensLeft, old.missed.size)
        val s = StableRewards(
            version = VERSION, from = now, fromDay = dayKey(openFrom), peakLevel = max(st.lastLevel, oldLevel),
            xpAdjust = adjust, xp = book, tokens = tokens, frostGranted = st.perk(Perk.FROST),
            quests = quests, tiers = tiers, surpriseFloor = floor,
            surpriseDays = openDays.mapValues { SurpriseDay(count = it.value) },
            sinceChest = sinceChest, migration = note,
            // P4-14b: marks are only written on a migrated hero, but a mark must never be erased by this set-up.
            favs = st.stable.favs, looks = st.stable.looks, modes = st.stable.modes,
        )
        return st.copy(stable = s)
    }

    // ------------------------------------------------------------------ quests and golden days

    /** Fixes the quests of every open day that has none yet (with the hobbies active now) and drops closed days. */
    fun fixQuests(s: StableRewards, start: LocalDate, today: LocalDate, active: Set<Moment>): StableRewards {
        val from = openQuestFrom(s, start, today)
        val q = s.quests.filterKeys { runCatching { !LocalDate.parse(it).isBefore(from) }.getOrDefault(false) }.toMutableMap()
        var d = from
        // P5-02b (D182): a day with a saved assignment (from the switch-over on, or rebuilt from its claims) gets no
        // `quests` entry: the assignment is the only record read for it.
        while (!d.isAfter(today)) { if (dayKey(d) !in s.assign) q.getOrPut(dayKey(d)) { Rpg.questKeys(d, active) }; d = d.plusDays(1) }
        return if (q == s.quests) s else s.copy(quests = q)
    }

    fun openQuestFrom(s: StableRewards, start: LocalDate, today: LocalDate): LocalDate {
        val fromDay = runCatching { LocalDate.parse(s.fromDay) }.getOrDefault(today)
        val floor = runCatching { LocalDate.parse(s.questFloor) }.getOrNull()
        return listOfNotNull(start, fromDay, today.minusDays(QUEST_WINDOW_DAYS), floor).max()
    }

    /** Fixes the golden day of [day]'s week once that day has come (or a log on it is rolled). */
    fun fixGolden(s: StableRewards, seed: Long, day: LocalDate, active: Set<Moment>): StableRewards {
        val key = weekKey(day)
        // Weeks older than 8 are dropped (they can't matter any more: surprises are rolled within 7 days).
        val cutoff = day.minusWeeks(GOLDEN_KEEP_WEEKS)
        val kept = s.golden.filterValues { v -> runCatching { !LocalDate.parse(v.substringBefore('|')).isBefore(cutoff) }.getOrDefault(false) }
        val pruned = if (kept.size == s.golden.size) s else s.copy(golden = kept)
        if (kept[key] != null) return pruned
        val date = Surprises.goldenDate(seed, day)
        if (day.isBefore(date)) return pruned
        val m = Surprises.golden(seed, day, active)?.second
        return s.copy(golden = kept + (key to "$date|${m?.name ?: ""}"))
    }

    /** The golden moment of [day], if [day] is its week's golden day and it has been fixed. */
    fun goldenOn(s: StableRewards, day: LocalDate): Moment? {
        val v = s.golden[weekKey(day)] ?: return null
        val (date, m) = v.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        if (date != dayKey(day) || m.isEmpty()) return null
        return runCatching { Moment.valueOf(m) }.getOrNull()
    }

    // ------------------------------------------------------------------ surprises

    /** Logs that may still be rolled for surprises, oldest first. */
    fun newSurpriseLogs(logs: List<LogEntry>, st: RpgState, today: LocalDate, dayOf: (Long) -> LocalDate): List<LogEntry> {
        val s = st.stable
        if (st.surprisesFrom <= 0) return emptyList()
        val windowStart = today.minusDays(SURPRISE_WINDOW_DAYS)
        // B03b: a log rolled once is never rolled again, whichever day record holds it (a redo after 04:00 is kept with
        // the first log's day; a moved clock or time zone can't make an old log look new).
        val seen = s.surpriseDays.values.flatMapTo(HashSet()) { it.seen }
        return logs.filter { l ->
            Surprises.eligible(l) && l.at >= st.surprisesFrom && l.at >= s.surpriseFloor && l.id !in seen &&
                !dayOf(l.at).isBefore(windowStart)
        }.sortedWith(compareBy<LogEntry> { it.at }.thenBy { it.id })
    }

    /**
     * The roll ids that still have a log: every live log, plus the undone log each live replay stands in for. A surprise
     * whose roll id is not in here was undone and is taken back ([Surprises.revokeUndone]).
     */
    fun liveRollIds(s: StableRewards, logIds: Set<Long>): Set<Long> =
        logIds + s.surpriseDays.values.flatMap { d -> d.replays.filterKeys { it in logIds }.values }

    /**
     * An undone log of the same title on the same game day that [l] can stand in for, or null. Undo and add again
     * reuses that roll (same dice, same rewards), so it can't be used to roll again; a genuinely new +1 beyond the undone
     * ones gets its own roll. Returns the id whose roll is reused (the first log of a chain of undos).
     */
    fun replayOf(rec: SurpriseDay, l: LogEntry, liveIds: Set<Long>, window: Long? = null): Long? {
        val taken = rec.replays.filterKeys { it in liveIds }.values.toSet()
        val undone = rec.seen.filter { it !in liveIds && rec.items[it] == l.itemId }
            // B03b: from the day before, only an undo just before the reset counts (see [REDO_WINDOW_MS]).
            .filter { id -> window == null || rec.times[id]?.let { l.at - it in 0..window } == true }
        val roots = undone.map { rec.replays[it] ?: it }.distinct()
        return roots.firstOrNull { it !in taken && it !in liveIds }
    }

    /**
     * Rolls [fresh] logs once each and returns the new state and the surprises they gave. [liveIds] are the logs that
     * exist now (to find undone ones); surprises already in [claimed] don't count towards the day again.
     */
    fun rollSurprises(
        fresh: List<LogEntry>, st: RpgState, today: LocalDate, active: Set<Moment>, dayOf: (Long) -> LocalDate,
        tierOf: (Long) -> Int, titleOf: (Long) -> String, gold: (Int) -> Int,
        liveIds: Set<Long> = fresh.map { it.id }.toSet(), claimed: Set<String> = st.claimed,
        off: Set<Moment> = emptySet(),
    ): Pair<StableRewards, List<RpgEvent>> {
        var s = st.stable
        val days = s.surpriseDays.toMutableMap()
        var since = s.sinceChest
        var owed = s.pityOwed
        val out = mutableListOf<RpgEvent>()
        // P5-03a: first wins and combos already handed out by this call (each id once).
        val given = HashSet<String>()
        for (l in fresh) {
            val day = dayOf(l.at)
            s = fixGolden(s, st.seed, day, active)
            val golden = goldenOn(s, day)
            // Undo and add again: the new log reuses the undone log's roll (its id is the dice), and the pity counter,
            // which that roll already moved, doesn't move again.
            val sameDay = replayOf(days[dayKey(day)] ?: SurpriseDay(), l, liveIds)
            // B03b: an undo just before 04:00 and the redo just after it is the same action. The redo reuses that roll and
            // is booked on the first log's game day (its cap, its record), so crossing the reset never rolls again.
            val crossDay = if (sameDay != null) null else days[dayKey(day.minusDays(1))]?.let { replayOf(it, l, liveIds, REDO_WINDOW_MS) }
            val root: Long? = sameDay ?: crossDay
            val recDay = if (crossDay != null) day.minusDays(1) else day
            val rec = days[dayKey(recDay)] ?: SurpriseDay()
            val rolled = if (root != null) l.copy(id = root) else l
            // P5-03a (D184): the day's first win, while it is owed (not paid, or taken back by Undo). Frozen gold per id.
            val dk = dayKey(recDay)
            // (A redo reuses its undone log's time, so a redo just after the activation stamp can't make the day before pay.)
            val winsOn = DayWins.on(s, l.at) && DayWins.on(s, root?.let { rec.times[it] } ?: l.at) && DayWins.open(s, dk)
            val firstId = DayWins.firstId(dk)
            val firstEv = if (winsOn && firstId !in claimed && firstId !in given)
                DayWins.firstEvent(dk, rec.wins[firstId] ?: gold(DayWins.firstGold(st.seed, dk)), l.id) else null
            // A replay uses the first roll's inputs (tier, golden day) and never pays more gold than the first roll did.
            val frozen = root?.let { rec.rolls[it] }
            val tier = frozen?.tier ?: tierOf(l.itemId).coerceIn(1, 5)
            val g = if (frozen != null) (if (frozen.golden) rolled.moment else null) else golden
            val r = Surprises.Roll(st.seed, rolled, g, tier, Rpg.shortTitle(titleOf(l.itemId)), dayKey(recDay))
            // (A replay rolls as if the counter were where the undone roll found it, so it can't reach the guarantee early.)
            val res0 = Surprises.rollOne(r, rec.count, if (root != null) max(0, since - 1) else since, owed, gold, firstEv)
            val res = if (frozen == null) res0 else res0.copy(events = res0.events.map { e ->
                if (DayWins.isFirst(e.id)) return@map e // its own frozen amount (rec.wins)
                val cap = frozen.gold[e.id]
                if (cap != null && e.gold > cap) e.copy(gold = cap) else e
            })
            out += res.events
            // P5-10 (D219, D224): the logged title's companion may come back from an expedition: rolled from the root log id
            // (a redo reuses it), apart from the surprise cap, at most [Expeditions.DAILY_CAP] a game day, gold frozen.
            val rid = root ?: l.id
            val expId = Expeditions.id(rid)
            val comp = s.companions[l.itemId.toString()]
            val expEv = if (Expeditions.on(s, l.at) && Expeditions.on(s, root?.let { rec.times[it] } ?: l.at) && comp != null &&
                Companions.drawable(comp) && !Companions.fallen(comp) && expId !in claimed && expId !in given &&
                Expeditions.paidOn(rec, claimed, given) < Expeditions.DAILY_CAP)
                Expeditions.roll(st.seed, rid)?.let { g ->
                    val raw = if (g.kind == Expeditions.GiftKind.GOLD) gold(g.gold) else 0
                    Expeditions.event(comp, g, rid, dk, frozen?.gold?.get(expId)?.let { minOf(it, raw) } ?: raw)
                } else null
            if (expEv != null) { out += expEv; given += expEv.id }
            // P5-03a (D185): combos, quiet and outside the cap: 2 and 3 distinct switched-on moments that day.
            val moms = if (winsOn) rec.moms + (l.id to DayWins.momentKey(l.moment, off)) else rec.moms
            val distinct = DayWins.liveMoments(rec.copy(moms = moms), liveIds)
            val combos = (2..3).mapNotNull { n ->
                val id = DayWins.comboId(n, dk)
                if (winsOn && distinct >= n && id !in claimed && id !in given) DayWins.comboEvent(n, dk, rec.wins[id] ?: gold(DayWins.comboGold(n)), l.id) else null
            }
            out += combos
            val wins = (res.events.filter { DayWins.isFirst(it.id) } + combos)
            given += wins.map { it.id }
            val chest = res.events.any { it.kind == "chest" }
            since = if (root != null && !chest) since else res.sinceChest
            owed = res.pityOwed
            days[dayKey(recDay)] = rec.copy(
                seen = rec.seen + l.id,
                times = rec.times + (l.id to l.at),
                count = rec.count + res.events.count { it.id !in claimed },
                items = rec.items + (l.id to l.itemId),
                replays = if (root != null) rec.replays + (l.id to root) else rec.replays,
                moms = moms,
                wins = rec.wins + wins.filter { it.id !in rec.wins }.associate { it.id to it.gold },
                rolls = if (root == null || frozen == null) rec.rolls + ((root ?: l.id) to FrozenRoll(
                    tier, golden != null && golden == rolled.moment,
                    (res.events + listOfNotNull(expEv)).filter { it.gold > 0 }.associate { it.id to it.gold })) else rec.rolls,
            )
        }
        // Keep only the window; older logs are closed.
        val windowStart = today.minusDays(SURPRISE_WINDOW_DAYS)
        // P5-03a closeout F01: a day whose first win or combo is still inside its Undo window keeps its record until that
        // gift is settled ([Surprises.revokeUndone] needs the day's moments), so closing the day never takes a valid win back.
        // (Also the wins this call paid: one paid for the day just before the window, by a redo across 04:00.)
        val held = st.recentSurprises.filterKeys { DayWins.isWin(it) }.values.mapNotNullTo(HashSet()) { it.day } +
            out.filter { DayWins.isWin(it.id) }.mapNotNull { it.day }
        val kept = days.filterKeys { it in held || runCatching { !LocalDate.parse(it).isBefore(windowStart) }.getOrDefault(false) }
        // P5-03a closeout F02: a day whose record is dropped is closed for wins for good: the floor moves to the day after
        // the newest dropped record and never back (only past records actually dropped, like questFloor, so a clock once
        // set forward can't close real days that never had a record).
        val dropped = days.keys.filter { it !in kept }.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.maxOrNull()
        val floor = if (s.winsFrom > 0 && dropped != null) maxOf(s.winsFloor, dayKey(dropped.plusDays(1))) else s.winsFloor
        return s.copy(surpriseDays = kept, sinceChest = since, pityOwed = owed, winsFloor = floor) to out
    }
}

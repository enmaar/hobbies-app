package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Achievements
import com.hobbies.tracker.data.DayClock
import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A title seen as a boss: total HP from how long it is, damage from how far you are. */
data class Boss(
    val item: Item,
    val maxHp: Int,
    val hp: Int,
    val fraction: Float,
    val tier: Int,
    val drops: Int,
    val dead: Boolean,
    /** B21 (D68): which run of the title this boss is (1 = the first time through; 2+ = a replay, its own reward ids). */
    val run: Int = 1,
    /** P5-06a: which fight of the run this boss is (1 = the title's own boss; 2+ = a new-season segment, its own ids). */
    val seg: Int = 1,
    /** P5-06a: a fight frozen when the next segment opened pays drops only up to here (9 = no cap). */
    val dropCap: Int = 9,
) {
    /** The id of this boss's [n]th 10 % drop (segment 1 keeps today's ids). */
    fun dropId(n: Int): String = Runs.dropId(item.id, run, n, seg)

    /** Still to beat. B21: a finished replay that didn't qualify for a kill is neither fighting nor defeated. */
    val fighting: Boolean get() = !dead && item.status != Status.FINISHED
    val tierName get() = Rpg.tierNames[tier - 1]
}

data class Quest(
    val id: String, val text: String, val emoji: String, val progress: Double, val target: Double,
    /** P5-02b: the slot's state on a saved day ("open", "skipped"); "" for a day on the old rules. */
    val state: String = "",
    /** P5-02b: today's open slot that can still be replaced (once, not done, a different eligible quest exists). */
    val canReplace: Boolean = false,
    /** P5-02b: the slot's size ("adventure", "epic"); "" on the old rules. */
    val tier: String = "",
    /** D291: the gold this quest pays (by size on a sized day; 25 on the fixed rule); 0 when not on a saved day. */
    val gold: Int = 0,
) {
    val done get() = progress >= target
    val skipped get() = state == QuestBook.SKIPPED
    /** The slot key ("manga", "listen"…): the last part of the id. */
    val key get() = id.substringAfterLast(':')
}

data class Raid(val id: String, val minutes: Int, val moments: Int, val targetMinutes: Int, val targetMoments: Int, val endsOn: LocalDate, val closed: Boolean = false) {
    val done get() = minutes >= targetMinutes && moments >= targetMoments
}

data class Title(val id: String, val text: String, val from: String)

/** Everything the hero screen and the widget show, worked out from your hobby history plus [RpgState]. */
data class Hero(
    val state: RpgState,
    val cls: HeroClass?,
    val level: Int,
    val xp: Int,
    val xpThisLevel: Int,
    val xpForNext: Int,
    val stats: Map<Stat, Int>,
    val hp: Int,
    val maxHp: Int,
    val missedDays: List<LocalDate>,
    val homeDamaged: Boolean,
    val bosses: List<Boss>,
    val quests: List<Quest>,
    val raid: Raid,
    /** P5-02b: false when today's all-quests bonus is out of reach (a slot skipped, or the day closed). */
    val questBonusOpen: Boolean = true,
    /** D291: "Busy day" can still turn today's open quests easy. */
    val questBusyOpen: Boolean = false,
    /** D291: today's quests are sized (planned on the new rule): their size and pay are shown. */
    val questsSized: Boolean = false,
    /** P5-02b: goal id -> (progress, target) in its own unit, from logged work since the goal's version start. */
    val goalProgress: Map<String, Pair<Double, Double>> = emptyMap(),
    val weaponTier: Int,
    val armorTier: Int,
    val skillPoints: Int,
    val titles: List<Title>,
    val completedSets: List<StickerSet>,
    val streak: Int,
    val freezesLeft: Int,
    /** Something was logged this game day (04:00 to 04:00), so the missed-day penalty can't hit today. */
    val dayDone: Boolean = false,
    /** Today's golden day moment (double surprise chance), if today is the week's golden day. */
    val golden: Moment? = null,
    /** B03a: surprises earned by logs that weren't rolled yet (paid once by RpgStore.process, which saves [state]). */
    val newSurprises: List<RpgEvent> = emptyList(),
    /** The moment this was worked out for. */
    val asOf: Long = System.currentTimeMillis(),
    /**
     * D30 level floor: a correction (or missed days) put the fair XP this much below the start of the highest level
     * reached. The level stays; new activity first makes up this gap, then the bar moves again.
     */
    val xpGap: Int = 0,
    /** B03b: how this hero turns moments into game days (zones it saw, switch-over moment). */
    val clock: DayClock = DayClock(),
    /** P5-06a: earlier fights of titles with a new-season fight (not shown; they pay only up to their frozen drops). */
    val hiddenBosses: List<Boss> = emptyList(),
) {
    val weapon get() = (cls ?: HeroClass.KNIGHT).weapons[weaponTier]
    val armor get() = Gear.armor[armorTier]
    val homeName get() = Gear.homes[state.home]
    val titleText: String? get() = titles.firstOrNull { it.id == state.title }?.text
}

/** One reward that is given once: a loot drop, a boss kill, a quest, a raid or a level-up. */
data class RpgEvent(
    val id: String, val kind: String, val gold: Int, val shards: Int, val pull: String?, val label: String, val tier: Int = 1, val freezes: Int = 0,
    /** Surprises only: the game day they count for, and whether a chest was a guaranteed (pity) one. */
    val day: String? = null, val pity: Boolean = false,
    /** P5-03a: the log that paid a first win or combo (Undo finds it here, not by parsing a day-keyed id). */
    val log: Long? = null,
)

object Rpg {
    val tierNames = listOf("Minion", "Elite", "Champion", "Warlord", "Titan")
    private val zone get() = ZoneId.systemDefault()

    /**
     * A day lasts from 04:00 to 04:00, so a late episode still counts for the day before (B03b: [DayRules], DST-safe,
     * in the phone's current zone). The hero itself uses its [DayClock], which also knows the zones it was in.
     */
    fun gameDay(t: Long): LocalDate = DayRules.gameDay(t, zone)
    fun today(): LocalDate = gameDay(System.currentTimeMillis())

    /** Total XP needed to reach a level: 100, 300, 600, 1000, … */
    fun xpFor(level: Int): Int = 50 * (level - 1) * level
    fun levelFor(xp: Int): Int { var l = 1; while (xpFor(l + 1) <= xp) l++; return l }

    // ------------------------------------------------------------------ bosses

    /**
     * B04a note: the EBOOK branch here is never reached (e-books use [totalMinutes]: a 600-minute book = 6 minutes per
     * percent when the length is unknown). Logged e-book time is 4 minutes per percent ([com.hobbies.tracker.data.ProgressRules]).
     * The two are kept as they are on purpose: this fallback only sizes bosses and values progress that no log covers,
     * and changing it would move earned XP and boss tiers retroactively (B03a: no retroactive XP changes).
     */
    internal fun minutesPerUnit(i: Item): Double = when (i.type) {
        MediaType.SERIES, MediaType.ANIME -> (i.episodeMinutes ?: i.type.defaultMinutes).toDouble()
        MediaType.EBOOK -> (i.totalMinutes?.let { it / 100.0 } ?: (i.type.defaultMinutes / 5.0))
        MediaType.GAME -> 60.0
        else -> i.type.defaultMinutes.toDouble()
    }

    /** How long the whole title is, in minutes (a guess when the total isn't known). */
    fun totalMinutes(i: Item): Double = when (i.type) {
        MediaType.AUDIOBOOK -> (i.totalMinutes ?: ((i.totalChapters ?: max(30, i.chapter + 5)) * 30)).toDouble()
        MediaType.MANGA -> (i.totalChapters ?: max(100, (ceil(i.chapter * 1.25 / 50.0) * 50).toInt())) * 6.0
        MediaType.EBOOK -> (i.totalMinutes ?: 600).toDouble()
        MediaType.GAME -> {
            val est = if (i.moment == Moment.DECK) 50.0 else 35.0
            val hours = if (i.percent in 5..99) i.hoursPlayed / (i.percent / 100.0) else max(est, i.hoursPlayed * 1.15)
            hours * 60
        }
        MediaType.ANIME, MediaType.SERIES -> {
            val eps = i.seasonCounts.sum().takeIf { it > 0 } ?: max(12, i.episode + 2) * max(1, i.season)
            eps * minutesPerUnit(i)
        }
    }

    /**
     * B20 (D63): the length a boss is sized by. A game's length estimate (a confirmed look-up or your own) and any length
     * you typed yourself win; everything else keeps the old guess ([totalMinutes]). XP never uses this (B03a: lengths must
     * not move earned XP), only boss size, tier and the share of a game played without a %.
     */
    fun bossMinutes(i: Item): Double =
        i.length?.takeIf { it.isSet && (i.type == MediaType.GAME || it.isManual) }?.minutes?.toDouble() ?: totalMinutes(i)

    fun fraction(i: Item): Float {
        if (i.status == Status.FINISHED) return 1f
        Progress.fraction(i)?.let { if (i.type != MediaType.GAME || i.percent > 0) return it.coerceIn(0f, 0.99f) }
        val done = when (i.type) {
            MediaType.AUDIOBOOK, MediaType.MANGA -> i.chapter * minutesPerUnit(i)
            MediaType.GAME -> i.hoursPlayed * 60
            MediaType.EBOOK -> i.percent / 100.0 * totalMinutes(i)
            MediaType.ANIME, MediaType.SERIES -> i.episode * minutesPerUnit(i)
        }
        return (done / bossMinutes(i)).toFloat().coerceIn(0f, 0.99f)
    }

    /**
     * Longer works are tougher bosses: under 5 h, 15 h, 40 h, 100 h, and beyond. B20 closeout F01: the tier keeps the
     * accepted B03a rule exactly ([totalMinutes], your own fields only); a length estimate never changes a tier or the
     * gold a drop pays.
     */
    fun tier(i: Item): Int = tierOfHours(totalMinutes(i) / 60)

    private fun tierOfHours(h: Double): Int = when { h < 5 -> 1; h < 15 -> 2; h < 40 -> 3; h < 100 -> 4; else -> 5 }

    /**
     * B03a: the tier a boss pays out at. Once it has given loot its tier is fixed ([frozen]): raising the estimate later
     * doesn't raise it, unless your real progress itself has reached a higher tier (long manga whose length is a guess
     * that grows as you read); lowering the estimate (a correction) can lower it.
     */
    fun effectiveTier(i: Item, frozen: Int?): Int {
        val now = tier(i)
        if (frozen == null) return now
        return min(now, max(frozen, tierOfHours(doneMinutes(i) / 60))) // P7-08: the progress itself (legacyMinutes leaves an import out)
    }

    private fun maxHpOf(total: Double) = (total * 10).roundToInt().coerceAtLeast(100)
    internal fun maxHpOfMinutes(total: Double) = maxHpOf(total)

    /** B20 closeout F02: how progress is measured right now (unit, progress, denominator); [fraction] is p / den. */
    internal data class Parts(val kind: String, val p: Double, val den: Double)

    internal fun parts(i: Item): Parts {
        val mpu = minutesPerUnit(i)
        fun work(p: Double) = Parts("min:$mpu", p, bossMinutes(i))
        return when (i.type) {
            MediaType.AUDIOBOOK -> when {
                i.minutesLeft != null && (i.totalMinutes ?: 0) > 0 -> Parts("left", (i.totalMinutes!! - i.minutesLeft).toDouble(), i.totalMinutes.toDouble())
                (i.totalChapters ?: 0) > 0 -> Parts("ch", i.chapter.toDouble(), i.totalChapters!!.toDouble())
                else -> work(i.chapter * mpu)
            }
            MediaType.MANGA -> if ((i.totalChapters ?: 0) > 0) Parts("ch", i.chapter.toDouble(), i.totalChapters!!.toDouble()) else work(i.chapter * mpu)
            MediaType.EBOOK -> Parts("pct", i.percent.toDouble(), 100.0)
            MediaType.GAME -> if (i.percent > 0) Parts("pct", i.percent.toDouble(), 100.0) else work(i.hoursPlayed * 60)
            MediaType.ANIME, MediaType.SERIES -> {
                val counts = i.seasonCounts
                if (counts.isNotEmpty() && counts.sum() > 0) Parts("ep:" + counts.joinToString(","), (counts.take(i.seasonsBefore).sum() + i.episode).toDouble(), counts.sum().toDouble())
                else work(i.episode * mpu)
            }
        }
    }

    /**
     * Progress of [i] measured in an earlier unit [kind] (to count it under the old denominator); null if it can't be.
     * Final closeout C02: audiobooks with time left count what was really listened to: the old total ([den]) minus the
     * time left now. A corrected total (Listen or you fixing the book's length) is never minutes "listened".
     */
    internal fun progressIn(i: Item, kind: String, den: Double? = null): Double? = when {
        kind == "pct" -> i.percent.toDouble()
        kind == "ch" -> i.chapter.toDouble()
        kind == "left" -> if (i.minutesLeft != null && (i.totalMinutes ?: 0) > 0) ((den?.takeIf { it > 0 } ?: i.totalMinutes!!.toDouble()) - i.minutesLeft) else null
        kind.startsWith("ep:") -> kind.removePrefix("ep:").split(',').mapNotNull { it.toIntOrNull() }.let { c ->
            if (i.seasonsBefore <= c.size) (c.take(i.seasonsBefore).sum() + i.episode).toDouble() else null
        }
        kind.startsWith("min:") -> kind.removePrefix("min:").toDoubleOrNull()?.let { mpu ->
            when (i.type) {
                MediaType.GAME -> i.hoursPlayed * 60
                MediaType.AUDIOBOOK, MediaType.MANGA -> i.chapter * mpu
                MediaType.ANIME, MediaType.SERIES -> i.episode * mpu
                MediaType.EBOOK -> null
            }
        }
        else -> null
    }

    /**
     * B20 (D64): with a [run] the max HP is the run's (fixed) and the damage follows [BossRun.damage]; while the run has
     * seen no denominator change this is exactly the old formula (same HP, same 10% loot steps). Without a run (a hero
     * not migrated yet) the old formula is used.
     */
    fun boss(i: Item, frozenTier: Int? = null, run: BossRun? = null): Boss {
        val f = fraction(i)
        val maxHp = run?.maxHp ?: maxHpOf(bossMinutes(i))
        val d: Float = if (run == null || run.pristine || i.status == Status.FINISHED) f
            else run.damage(progressIn(i, run.kind, run.den) ?: run.p).toFloat()
        return Boss(i, maxHp, (maxHp * (1 - d)).roundToInt(), d, effectiveTier(i, frozenTier), (d * 10).toInt().coerceAtMost(9), i.status == Status.FINISHED)
    }

    /**
     * B20 (D64), closeout F02: brings the boss runs up to date. A title that becomes a boss gets its run from how it is
     * now. When its denominator changed since the last round (a new length, new chapter or episode counts, even when the
     * total minutes stay equal), progress made at the same time (a sync, another screen) is first counted under the old
     * denominator; the damage that gives becomes the anchor and the rest of the HP is spread over the work still to do.
     * When the new estimate is already below what was done, the boss keeps the work it still had before (or, without
     * one, 15% of what was done: the headroom the old game guess always used, [totalMinutes]). Same inputs, same result.
     */
    fun advanceRuns(runs: Map<String, BossRun>, bossItems: List<Item>, keyOf: (Item) -> String = { it.id.toString() }): Map<String, BossRun> {
        val out = runs.toMutableMap()
        bossItems.filter { it.status == Status.ACTIVE }.forEach { i ->
            val k = keyOf(i)
            val pt = parts(i)
            val r = out[k]
            out[k] = when {
                // New, or a run from a test build before the closeout (no unit yet): start from how it is now.
                r == null || r.kind.isEmpty() -> BossRun(r?.maxHp ?: maxHpOf(bossMinutes(i)), pt.kind, pt.den, pt.p)
                r.kind == pt.kind && abs(r.den - pt.den) < 1e-6 -> if (r.p != pt.p) r.copy(p = pt.p) else r
                else -> reanchor(r, pt, progressIn(i, r.kind, r.den) ?: r.p)
            }
        }
        return out
    }

    /**
     * The denominator of [r] changed: count [pOld] (progress under the old denominator) first, then anchor there and spread
     * the rest of the HP over the work still to do under [pt] (P5-06a: shared with the segment runs of [Encounters]).
     */
    internal fun reanchor(r: BossRun, pt: Parts, pOld: Double): BossRun {
        val before = r.damage(pOld)
        // Final closeout C02: the work the boss really still had, in its own unit. An anchored run's is what
        // was left of its spread ([BossRun.rest] minus the progress since the anchor), never its raw
        // denominator (which may itself be an estimate below what was done, e.g. 35 h -> 2 h -> 1 h).
        val stillHad = if (r.kind != pt.kind) null else if (!r.anchored) r.den - pOld
            else if (pOld >= r.p0) r.rest - (pOld - r.p0) else r.rest + (r.p0 - pOld)
        // The work still to do under the new denominator. A new estimate that is already below what was
        // done can't be right ("played longer than the estimate"): the boss then keeps the work it still had
        // (same unit), else the 15% headroom of the old game guess. Never a burst of loot from a correction.
        val rest = when {
            pt.den - pt.p > 0 -> pt.den - pt.p
            stillHad != null && stillHad > 0 -> stillHad
            pt.p > 0 -> 0.15 * pt.p
            else -> pt.den
        }
        return BossRun(r.maxHp, pt.kind, pt.den, pt.p, anchored = true, p0 = pt.p, d0 = before, rest = rest)
    }

    /**
     * Minutes of progress already in an item that no log covers (from before the app, or from the seed lists).
     * P7-08 (D351/D720): an imported title's imported part never counts ([Imports.importedMinutes]); with [imported] false
     * (a replay run's own progress, which starts again from 0) it does not apply.
     */
    internal fun legacyMinutes(i: Item, logged: Double, imported: Boolean = true): Double {
        val skip = if (imported) com.hobbies.tracker.importx.Imports.importedMinutes(i) else 0.0
        return max(0.0, doneMinutes(i) - skip - logged)
    }

    /** P7-08: the minutes of progress in an item (its own fields, no logs). */
    internal fun doneMinutes(i: Item): Double {
        return when (i.type) {
            MediaType.AUDIOBOOK, MediaType.MANGA -> i.chapter * minutesPerUnit(i)
            MediaType.GAME -> i.hoursPlayed * 60
            MediaType.EBOOK -> i.percent / 100.0 * totalMinutes(i)
            MediaType.ANIME, MediaType.SERIES -> {
                val earlier = i.seasonCounts.take(i.seasonsBefore).sum()
                (earlier + i.episode) * minutesPerUnit(i)
            }
        }
    }

    // ------------------------------------------------------------------ quests

    fun dayStart(d: LocalDate): Long = DayRules.gameDayStart(d, zone)

    /**
     * [text] is the plain quest; [story] names the title you're on ("Read 3 chapters of Hajime no Ippo").
     * Only the wording changes with the title. The quest id stays "quest:<day>:<key>", so rewards never repeat or vanish.
     */
    internal data class QuestDef(val key: String, val emoji: String, val text: String, val target: Double, val moment: Moment?, val story: ((String) -> String)? = null, val measure: (List<LogEntry>) -> Double)

    /**
     * The quest pool. P5-02b (D182): FROZEN. Days before the switch-over resolve their saved keys against it forever, so
     * no key is ever removed or changed here; new kinds of quests get new keys.
     */
    internal val questPool = listOf(
        QuestDef("manga", "📖", "Read 3 manga chapters", 3.0, Moment.QUICK, { t -> "Read 3 chapters of $t" }) { l -> l.filter { it.type == MediaType.MANGA && it.kind != "FINISH" }.sumOf { it.units } },
        QuestDef("listen", "🎧", "Listen to 30 minutes of your audiobook", 30.0, Moment.CAR, { t -> "Listen to 30 minutes of $t" }) { l -> l.filter { it.moment == Moment.CAR }.sumOf { it.minutes }.toDouble() },
        QuestDef("episode", "🌙", "Watch an episode", 1.0, Moment.BEDTIME, { t -> "Watch an episode of $t" }) { l -> l.filter { (it.type == MediaType.ANIME || it.type == MediaType.SERIES) && it.kind != "FINISH" }.sumOf { it.units } },
        QuestDef("deck", "🎮", "Play an hour on the Steam Deck", 60.0, Moment.DECK, { t -> "Play an hour of $t" }) { l -> l.filter { it.moment == Moment.DECK }.sumOf { it.minutes }.toDouble() },
        QuestDef("big", "📺", "Play an hour on the big screen", 60.0, Moment.BIG_SCREEN, { t -> "Play an hour of $t" }) { l -> l.filter { it.moment == Moment.BIG_SCREEN }.sumOf { it.minutes }.toDouble() },
        QuestDef("kobo", "📚", "Read 10% of your Kobo book", 10.0, Moment.KOBO, { t -> "Read 10% of $t" }) { l -> l.filter { it.type == MediaType.EBOOK && it.kind != "FINISH" }.sumOf { it.units } },
        QuestDef("two", "🌈", "Enjoy two different hobbies", 2.0, null) { l -> l.filter { it.kind != "FINISH" }.map { it.moment }.toSet().size.toDouble() },
        QuestDef("hour", "⏳", "Spend an hour on hobbies", 60.0, null) { l -> l.sumOf { it.minutes }.toDouble() },
        QuestDef("manga5", "🥊", "Read 5 manga chapters", 5.0, Moment.QUICK, { t -> "Read 5 chapters of $t" }) { l -> l.filter { it.type == MediaType.MANGA && it.kind != "FINISH" }.sumOf { it.units } },
    )

    /** Three quests for a day, picked the same way on every device, only for hobbies you have going. */
    fun quests(day: LocalDate, logs: List<LogEntry>, activeMoments: Set<Moment>, titles: Map<Moment, String> = emptyMap(), dayOf: (Long) -> LocalDate = ::gameDay): List<Quest> =
        questsFor(day, logs, questKeys(day, activeMoments), titles, dayOf)

    /** Which three quests a day gets with these hobbies going (B03a fixes the answer once per day). */
    fun questKeys(day: LocalDate, activeMoments: Set<Moment>): List<String> {
        val pool = questPool.filter { it.moment == null || it.moment in activeMoments }
        val rnd = java.util.Random(day.toEpochDay() * 7919)
        return pool.shuffled(rnd).distinctBy { it.moment ?: it.key }.take(3).map { it.key }
    }

    /** The quests with these [keys] and how far [logs] got them on [day]. */
    fun questsFor(day: LocalDate, logs: List<LogEntry>, keys: List<String>, titles: Map<Moment, String> = emptyMap(), dayOf: (Long) -> LocalDate = ::gameDay): List<Quest> {
        // B03b: a log counts for the quests of its own game day (the same rule as the streak and the surprise cap).
        val dayLogs = logs.filter { dayOf(it.at) == day }
        val picked = keys.mapNotNull { k -> questPool.firstOrNull { it.key == k } }
        return picked.map { q ->
            val title = q.moment?.let { titles[it] }
            val text = if (title != null && q.story != null) q.story.invoke(shortTitle(title)) else q.text
            Quest("quest:$day:${q.key}", text, q.emoji, q.measure(dayLogs), q.target)
        }
    }

    /** "Dungeon Crawler Carl: Book 2" -> "Dungeon Crawler Carl", so a quest line stays short. */
    fun shortTitle(t: String): String {
        val base = t.substringBefore(':').substringBefore(" - ").trim().ifEmpty { t }
        return if (base.length <= 28) base else base.take(27).trimEnd() + "…"
    }

    /** The weekly raid of [day]'s RPG week: Monday 04:00 to the next Monday 04:00 (game days Monday to Sunday). */
    fun raid(day: LocalDate, logs: List<LogEntry>, dayOf: (Long) -> LocalDate = ::gameDay): Raid {
        val monday = DayRules.weekStart(day)
        val end = monday.plusDays(6)
        val l = logs.filter { dayOf(it.at).let { d -> !d.isBefore(monday) && !d.isAfter(end) } }
        return Raid("raid:$monday", l.sumOf { it.minutes }, l.filter { it.kind != "FINISH" }.map { it.moment }.toSet().size, 6 * 60, 3, monday.plusDays(6))
    }

    /**
     * B21 (D68, owner option A): a replay boss pays at the same rates as the first time, but only for progress LOGGED in
     * this run (+1, timer, linked app). Closeout F02: its damage is the run's own D64 boss (fixed max HP and anchors),
     * capped by the progress the run's logs record over the run's goal ([TitleRuns.goal], fixed when the replay began,
     * in the unit those logs record). It is defeated (kill reward) only when the title is finished and that logged
     * progress covers [Runs.KILL_SHARE] of the goal. A new length or count, typing progress in, a time-only session or
     * marking a fresh replay finished never unlocks a drop or the kill.
     */
    fun replayBoss(b: Boss, logged: Double, goal: Double, run: Int): Boss {
        val g = goal.coerceAtLeast(1.0)
        val cap = (logged / g).toFloat().coerceIn(0f, 0.99f)
        val qualifies = b.item.status == Status.FINISHED && logged >= Runs.KILL_SHARE * g
        val d = if (qualifies) 1f else minOf(b.fraction, cap)
        return b.copy(hp = (b.maxHp * (1 - d)).roundToInt(), fraction = d, drops = (d * 10).toInt().coerceAtMost(9), dead = qualifies, run = run)
    }

    // ------------------------------------------------------------------ the hero

    /**
     * Everything the hero screen shows, for the moment [now]. B03a: first the hero is migrated once (if it is older) and the
     * stable inputs are brought up to date ([Stable]); the result is in [Hero.state] and the same on every call, and
     * [RpgStore.process] saves it. Nothing here writes anything.
     */
    fun hero(snapIn: Snapshot, st0: RpgState, unlocked: Set<String>, freezeOn: Boolean, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Hero {
        // P7-08 (D351/D720): dormant imported titles take no part in the hero (bosses, XP, stats, runs, encounters, ...).
        val snap0 = com.hobbies.tracker.importx.Imports.rewardView(snapIn)
        // B03b: migrated (once), Frost Ward, the one day rule; then every day below comes from the hero's own clock.
        val st1 = Stable.upToDate(st0, snap0, freezeOn, now, zone)
        val clock = Stable.clockOf(st1, zone)
        val gameDay = clock::gameDay
        val snap = if (snap0.dayClock == clock) snap0 else snap0.copy(dayClock = clock)
        val today = gameDay(now)
        val logs = snap.logs
        val items = snap.items
        val activeDays = logs.map { gameDay(it.at) }.toSet()
        // The same streak number as Home and the widgets (with weekly freeze, break days and the hero's saved days).
        val streak = snap.currentStreak
        val stable = st1.stable.version >= Stable.VERSION
        var sr = st1.stable
        val cls = st1.cls
        val start = if (st1.startedAt > 0) gameDay(st1.startedAt) else today
        val ironCut = 1 - 0.3 * st1.perk(Perk.IRON)
        // B21 (D67): runs and completion records follow the library (first time: run-1 records for finished titles).
        if (stable) sr = Runs.reconcile(sr, items, logs, now, snap.replays)
        val runs = if (stable) sr.runs else emptyMap()

        // Missed days (since the hero was made, before today): HP and XP loss, unless a freeze saves the day.
        // A bought freeze only protects days from the day you got it (B03a).
        // P4-14b (D157): Cozy days count as break days (no HP or XP lost, no freeze used, the streak keeps going).
        val pause = snap.pauseDays + Stable.cozyDays(st1, start, today, gameDay)
        val walk = Stable.walk(start, today, activeDays, pause, freezeOn, Stable.tokensOf(st1), ironCut, gameDay, clock::weekId, clock.ruleDay)
        val missed = walk.missed
        var hp = walk.hp
        if (today in activeDays) hp = min(100, hp + 10)

        // XP: one per minute of hobby time, with class and perk bonuses. Progress from before the app counts too.
        // B03a: each title keeps the XP it earned at the rate of that moment, so class and perk changes only count from now.
        val rawD = if (stable) {
            sr = sr.copy(xp = Stable.advanceXp(sr.xp, Stable.credited(snap, runs), st1, streak))
            Stable.rawXp(sr)
        } else Stable.legacyRawXp(snap, st1, streak)
        // A missed day costs XP, but never a level, and three active days after it give it back.
        val rawXp = max(0, rawD.roundToInt())
        val owed = missed.count { m -> activeDays.count { it.isAfter(m) && !it.isAfter(today) } < COMEBACK_DAYS }
        // A correction (lower progress, undo, a deleted title) can lower XP, but never below the highest level reached.
        val fair = fairXp(rawXp, owed, ironCut)
        val xp = max(fair, xpFor(max(1, sr.peakLevel)))
        // D30: XP that new activity first makes up before the bar moves again (after a correction or missed days).
        val xpGap = max(0, xp - fair)
        val level = levelFor(xp)
        if (stable) sr = sr.copy(peakLevel = max(sr.peakLevel, level))
        val homeDamaged = missed.lastOrNull() == today.minusDays(1) && today !in activeDays

        // Stats: one point per hour in that hobby, plus 1.
        val loggedByItem = logs.groupBy { it.itemId }.mapValues { (_, l) -> l.sumOf { it.minutes }.toDouble() }
        val minutesByMoment = HashMap<Moment, Double>()
        logs.forEach { minutesByMoment[it.moment] = (minutesByMoment[it.moment] ?: 0.0) + it.minutes }
        val logsByItem = logs.groupBy { it.itemId }
        items.forEach { i -> minutesByMoment[i.moment] = (minutesByMoment[i.moment] ?: 0.0) + Stable.legacyOf(i, loggedByItem[i.id] ?: 0.0, logsByItem[i.id].orEmpty(), runs[i.id.toString()]) }
        val stats = Stat.entries.associateWith { s -> 1 + (minutesByMoment.filterKeys { Stat.of(it) == s }.values.sum() / 60).toInt() }

        val active = items.filter { it.status == Status.ACTIVE }.map { it.moment }.toSet()
        // Bosses. B03a: a boss's tier is fixed when it first gives loot (a 10% drop, a kill or a surprise on its log).
        val fresh = if (stable) Stable.newSurpriseLogs(logs, st1, today, gameDay) else emptyList()
        val freshItems = fresh.map { it.itemId }.toSet()
        // B21 (D68): a replay (run 2+) is its own boss under its own key, sized from the run's view of the title.
        val bossItems = items.filter { it.status == Status.ACTIVE || it.status == Status.FINISHED }
        val keyOf = { i: Item -> Runs.key(i.id, Runs.runOf(runs, i.id)) }
        val views = bossItems.map { Runs.view(it, runs[it.id.toString()]) }
        if (stable) {
            val tiers = sr.tiers.toMutableMap()
            views.forEach { i ->
                val k = keyOf(i)
                if (tiers[k] == null && (i.status == Status.FINISHED || fraction(i) >= 0.1f || i.id in freshItems)) tiers[k] = tier(i)
            }
            sr = sr.copy(tiers = tiers)
        }
        if (stable) sr = sr.copy(bosses = advanceRuns(sr.bosses, views, keyOf))
        val bosses1 = views.map { v ->
            val k = keyOf(v)
            val b = boss(v, if (stable) sr.tiers[k] else null, if (stable) sr.bosses[k] else null)
            val tr = runs[v.id.toString()]
            if (tr == null || tr.run <= 1) b else replayBoss(b, Runs.runProgress(logs, v, tr, sr.speedFrom), tr.goal, tr.run)
        }.sortedWith(compareBy<Boss> { it.dead }.thenByDescending { it.item.lastActivityAt ?: 0L })
        // P5-06a (D205–D208): encounters, only once `encountersFrom` is stamped (P5-06b activation; off until then). A title
        // with a new-season fight shows that fight; its earlier fights stay as hidden bosses that pay only up to their cap.
        var hidden = emptyList<Boss>()
        val bosses = if (!stable || !Encounters.on(sr, now)) bosses1 else {
            val seg1 = bosses1.associateBy { it.item.id }
            // Review F1: segment 1's reached drops whatever the title's status (a new season is usually seen while the title
            // waits on the Caught up shelf, ON_HOLD, outside `bosses1`), and never below the highest drop already paid.
            fun seg1Reached(v: Item, run: Int): Int {
                val k = keyOf(v)
                val b0 = boss(v, sr.tiers[k], sr.bosses[k])
                val tr = runs[v.id.toString()]
                val b = if (tr == null || tr.run <= 1) b0 else replayBoss(b0, Runs.runProgress(logs, v, tr, sr.speedFrom), tr.goal, tr.run)
                val paid = (1..9).lastOrNull { Runs.dropId(v.id, run, it) in st1.claimed } ?: 0
                return max(if (b.dead) 9 else b.drops, paid)
            }
            // ChatGPT closeout F04: a replay's new-season fight follows the D68 replay rules too: its damage never runs ahead
            // of the episodes LOGGED in this run past the fight's start (1 = no limit outside a replay).
            fun replayCap(v: Item, e: Encounter, r: BossRun): Float {
                val tr = runs[v.id.toString()]
                if (e.run <= 1 || tr == null || tr.run != e.run) return 1f
                val logged = if (tr.goalUnit == "ep") (Runs.runProgress(logs, v, tr, sr.speedFrom) - e.from).coerceAtLeast(0.0) else 0.0
                return (logged / maxOf(r.den, e.size, 1.0)).toFloat()
            }
            fun segBoss(v: Item, e: Encounter, tier: Int): Boss? {
                val r = sr.bosses[Encounters.runKey(v.id, e.run, e.ord)] ?: return null
                val b = Encounters.segmentBoss(v, e, r, tier) ?: return null
                if (e.frozenDrops >= 0) return b
                val cap = replayCap(v, e, r)
                if (cap >= 1f) return b
                // Beaten only with KILL_SHARE of it logged (as [replayBoss]); otherwise never past what was logged.
                val dead = b.dead && cap >= Runs.KILL_SHARE
                val d = if (dead) 1f else minOf(b.fraction, cap.coerceIn(0f, 0.99f))
                return b.copy(hp = (b.maxHp * (1 - d)).roundToInt(), fraction = d, drops = (d * 10).toInt().coerceAtMost(9), dead = dead)
            }
            // ChatGPT closeout F05: what a fight 2+ had reached when the next season opens: never below the drops it reached at
            // its catch-up win (`to`, within the replay limit) or the highest of its drops already paid, so a correction made
            // before the freeze never lowers its cap.
            fun segReached(v: Item, e: Encounter): Int {
                val r = sr.bosses[Encounters.runKey(v.id, e.run, e.ord)] ?: return 0
                val live = segBoss(v, e, 1)?.drops ?: 0
                val atWin = e.to?.let { to -> (minOf(r.damage((to - e.from).coerceAtLeast(0.0)).toFloat(), replayCap(v, e, r).coerceAtMost(0.99f)) * 10).toInt().coerceIn(0, 9) } ?: 0
                val paid = (1..9).lastOrNull { Runs.dropId(v.id, e.run, it, e.ord) in st1.claimed } ?: 0
                return maxOf(live, atWin, paid)
            }
            val allViews = items.map { Runs.view(it, runs[it.id.toString()]) }
            sr = Encounters.advance(sr, allViews, now,
                reached = { e -> allViews.firstOrNull { it.id == e.item }?.let { v -> if (e.ord <= 1) seg1Reached(v, e.run) else segReached(v, e) } ?: 0 },
                tierOf = { v -> seg1[v.id]?.tier ?: effectiveTier(v, sr.tiers[keyOf(v)]) })
            sr = Encounters.advanceSegRuns(sr, allViews, now)
            val hide = mutableListOf<Boss>()
            val shown = bosses1.map { b1 ->
                val fights = sr.encounters[b1.item.id.toString()].orEmpty().filter { it.run == b1.run }.sortedBy { it.ord }
                if (fights.size <= 1) {
                    val cap = fights.firstOrNull()?.frozenDrops ?: -1
                    if (cap >= 0) b1.copy(dropCap = cap) else b1
                } else {
                    fights.dropLast(1).forEach { e ->
                        // F05: a frozen fight owes exactly the drops it had reached (its cap), whatever its live progress now.
                        if (e.ord <= 1) hide += e.frozenDrops.takeIf { it >= 0 }?.let { c -> b1.copy(dropCap = c, drops = c) } ?: b1
                        else segBoss(b1.item, e, b1.tier)?.let { hide += it }
                    }
                    val last = fights.last()
                    // Review F3: a missing segment run never lifts segment 1's frozen cap.
                    segBoss(b1.item, last, b1.tier)
                        ?: b1.copy(dropCap = fights.first().frozenDrops.takeIf { it >= 0 } ?: 9)
                }
            }
            hidden = hide
            shown
        }

        // Quests and the golden day: fixed once chosen (B03a), so changing your hobbies never rewrites a past day.
        val titlesNow = items.filter { it.status == Status.ACTIVE }.associate { it.moment to it.title }
        if (stable) {
            // P5-02b (D182): saved days and weeks first (claims rebuild, new assignments), then the old record for the
            // days before the switch-over; goals settled (done once; deleted title -> skipped).
            sr = QuestBook.fix(sr, start, today, active, Stable.favourite(st1), st1.claimed, logs, gameDay)
            sr = Stable.fixQuests(sr, start, today, active)
            sr = Stable.fixGolden(sr, st1.seed, today, active)
            sr = sr.copy(goals = GoalBook.settle(sr.goals, items, logs, today, now, gameDay, snap.readAt))
        }
        val todayAssign = if (stable) sr.assign[Stable.dayKey(today)] else null
        val quests = when {
            todayAssign != null -> QuestBook.quests(today, todayAssign, logs, titlesNow, gameDay).map { q ->
                val slot = todayAssign.slots.firstOrNull { it.key == q.key && it.state == QuestBook.OPEN }
                // Review F1: a quest already paid stays locked, even if its logs were undone.
                if (slot != null && !slot.swap && !q.done && "quest:$today:${q.key}" !in st1.claimed && q.state == QuestBook.OPEN && QuestBook.candidate(today, todayAssign, slot, active) != null) q.copy(canReplace = true) else q
            }
            stable -> questsFor(today, logs, sr.quests[Stable.dayKey(today)] ?: questKeys(today, active), titlesNow, gameDay)
            else -> quests(today, logs, active, titlesNow, gameDay)
        }
        val raidNow = sr.raids[Stable.dayKey(DayRules.weekStart(today))]?.takeIf { stable }
            ?.let { QuestBook.raid(DayRules.weekStart(today), it, logs, gameDay) } ?: raid(today, logs, gameDay)
        val golden = if (stable) Stable.goldenOn(sr, today) else Surprises.goldenToday(st1.seed, today, active)

        // Surprises: each new log is rolled once, with its inputs fixed at that moment.
        var surprises = emptyList<RpgEvent>()
        if (stable && fresh.isNotEmpty()) {
            val tiers = bosses.associate { it.item.id to it.tier }
            val titles = items.associate { it.id to it.title }
            val goldMult = 1 + 0.15 * st1.perk(Perk.TREASURE)
            val (sr2, ev) = Stable.rollSurprises(
                fresh, st1.copy(stable = sr), today, active, gameDay,
                tierOf = { tiers[it] ?: sr.tiers[it.toString()] ?: 1 }, titleOf = { titles[it] ?: "your boss" }, gold = { (it * goldMult).roundToInt() },
                liveIds = logs.map { it.id }.toSet(), claimed = st1.claimed, off = snap.offMoments,
            )
            sr = sr2; surprises = ev
        }

        val st = st1.copy(stable = sr)
        val weaponTier = Gear.shardSteps.indexOfLast { st.shards >= it }.coerceIn(0, 9)
        val armorTier = min(9, (level - 1) / 3)

        // Titles: achievements become titles; levels and full sticker sets add more.
        val titles = buildList {
            add(Title("lvl1", "the Novice", "Start your journey"))
            listOf(5 to "the Adventurer", 10 to "the Veteran", 20 to "the Champion", 30 to "the Hero", 40 to "the Legend", 50 to "the Immortal").forEach { (l, t) ->
                if (level >= l) add(Title("lvl$l", t, "Reach level $l"))
            }
            Achievements.all.filter { it.id in unlocked }.forEach { a -> add(Title("ach:${a.id}", achievementTitle(a.id, a.title), a.description)) }
        }
        val owned = st.stickers.keys
        val completed = StickerSet.entries.filter { set -> Stickers.inSet(set).all { it.id in owned } }
        val allTitles = titles + completed.map { Title("set:${it.name}", it.title, "Complete the ${it.label} sticker set") }
            // P5-14b (D238): a completed card pack set's cosmetic title, when its pack names one.
            .plus(PackCatalog.setTitles(owned).map { (id, t, d) -> Title(id, t, d) })
            // P5-06a: family titles (display only; no number bonus, so any hobby can beat any boss).
            .plus(if (stable && Encounters.on(sr, now)) Encounters.titles(sr) else emptyList())
            // P6-09 (D263 "looks"): a collection's title, from its completion mark (paid marks only: a set completed before
            // the records started keeps its monument but earns nothing, design §3.3). A mark never leaves, so neither does it.
            .plus(CollectionBook.titles(st, com.hobbies.tracker.museum.Collections.shipped))
            // P6-11b (D269 A): one looks-only title per held ascension rank (from the marks; an Undo takes only the title back).
            .plus(Ascension.titles(st))

        return Hero(
            state = st, cls = cls, level = level, xp = xp, xpThisLevel = xp - xpFor(level), xpForNext = xpFor(level + 1) - xpFor(level),
            stats = stats, hp = hp, maxHp = 100, missedDays = missed, homeDamaged = homeDamaged, bosses = bosses,
            quests = quests, raid = raidNow, questBonusOpen = todayAssign?.let { QuestBook.bonusPossible(it) } ?: true,
            questsSized = (todayAssign?.rule ?: 0) >= QuestBook.SIZED,
            questBusyOpen = todayAssign?.let { a -> QuestBook.busyPossible(a, QuestBook.lockedKeys(today, quests.filter { it.done }.map { it.key }.toSet(), st1.claimed)) } ?: false,
            goalProgress = sr.goals.filter { it.state != GoalBook.SKIPPED }.associate { it.id to GoalBook.progress(it, logs, today, gameDay) },
            weaponTier = weaponTier, armorTier = armorTier,
            skillPoints = max(0, (level - 1) - st.perks.values.sum()),
            titles = allTitles, completedSets = completed, streak = streak, freezesLeft = walk.tokensLeft,
            dayDone = today in activeDays,
            golden = golden,
            newSurprises = surprises, asOf = now, xpGap = xpGap, clock = clock, hiddenBosses = hidden,
        )
    }

    /**
     * Days the hero's freezes saved (the free weekly one and bought ones), as game days. Home, Stats and the widgets
     * count them in the visible streak, so a bought freeze really protects it (B03a).
     */
    fun savedDays(snap: Snapshot, st0: RpgState, freezeOn: Boolean, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Set<LocalDate> =
        streakInputs(snap, st0, freezeOn, now, zone).second

    /**
     * B03b: what the visible streak needs from the hero: its day clock (so Home, Stats, widgets and the online snapshot
     * count the same game days as the hero) and the days its freezes saved. Without a hero: the plain clock, no days.
     */
    fun streakInputs(snap: Snapshot, st0: RpgState, freezeOn: Boolean, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Pair<DayClock, Set<LocalDate>> {
        if (st0.cls == null) return DayClock(fallback = zone) to emptySet()
        val st = Stable.upToDate(st0, snap, freezeOn, now, zone)
        val clock = Stable.clockOf(st, zone)
        val today = clock.gameDay(now)
        val start = if (st.startedAt > 0) clock.gameDay(st.startedAt) else today
        val pause = snap.pauseDays + Stable.cozyDays(st, start, today, clock::gameDay)
        return clock to Stable.walk(start, today, snap.logs.map { clock.gameDay(it.at) }.toSet(), pause, freezeOn, Stable.tokensOf(st), 1.0, clock::gameDay, clock::weekId, clock.ruleDay).covered
    }

    /**
     * P4-14b (D157): the snapshot as every screen counts the streak with this hero: its day clock, the days its freezes
     * saved, and its Cozy days added to the break days. Without a hero (or before its set-up) nothing is added.
     */
    fun streakView(snap: Snapshot, st0: RpgState, freezeOn: Boolean, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Snapshot {
        if (st0.cls == null) return snap
        val st = Stable.upToDate(st0, snap, freezeOn, now, zone)
        val clock = Stable.clockOf(st, zone)
        val today = clock.gameDay(now)
        val start = if (st.startedAt > 0) clock.gameDay(st.startedAt) else today
        val cozy = Stable.cozyDays(st, start, today, clock::gameDay)
        val pause = snap.pauseDays + cozy
        val saved = Stable.walk(start, today, snap.logs.map { clock.gameDay(it.at) }.toSet(), pause, freezeOn, Stable.tokensOf(st), 1.0, clock::gameDay, clock::weekId, clock.ruleDay).covered
        return snap.copy(dayClock = clock, savedDays = saved, pauseDays = pause)
    }

    /** RPG names for the existing achievements. */
    private fun achievementTitle(id: String, fallback: String): String = when (id) {
        "first" -> "the Awakened"
        "streak3" -> "the Kindled"
        "streak7" -> "Flamebearer"
        "streak30" -> "the Unbroken"
        "streak100" -> "Eternal Flame"
        "finish1" -> "Slayer"
        "finish10" -> "Bane of Bosses"
        "allsix" -> "Master of All Trades"
        "manga50" -> "Scroll Seeker"
        "manga500" -> "Sage of a Thousand Pages"
        "car25" -> "Road Bard"
        "book3" -> "Keeper of Tales"
        "ebook3" -> "the Well-Read"
        "games25" -> "the Adventurer of Worlds"
        "games100" -> "Hero of Legend"
        "bed20" -> "Night Watcher"
        "timer60" -> "the Focused"
        "scroll10" -> "Scroll Slayer"
        "critic5" -> "the Discerning"
        "hours10" -> "Time Reclaimer"
        "hours50" -> "Freed from the Feed"
        "hours200" -> "Master of Time"
        else -> fallback
    }

    /** Active days after a missed day that give its lost XP back. */
    const val COMEBACK_DAYS = 3
    const val MISSED_DAY_XP = 75

    /** XP after unpaid missed days: never below the start of the level reached without them. */
    fun fairXp(rawXp: Int, owedDays: Int, ironCut: Double = 1.0): Int {
        val floor = xpFor(levelFor(rawXp))
        return max(floor, (rawXp - owedDays * MISSED_DAY_XP * ironCut).roundToInt())
    }

    // ------------------------------------------------------------------ rewards

    /** Every reward earned so far. Each one is given once (see [RpgState.claimed]). */
    fun events(hero: Hero, snap: Snapshot): List<RpgEvent> {
        val st = hero.state
        val out = mutableListOf<RpgEvent>()
        val goldMult = 1 + 0.15 * st.perk(Perk.TREASURE)
        fun g(v: Int) = (v * goldMult).roundToInt()
        for (b in hero.bosses + hero.hiddenBosses) {
            val t = b.tier
            // P5-06a: a fight frozen when the next season's fight opened pays no drop past its cap ([Boss.dropCap]).
            val drops = minOf(if (b.dead) 9 else b.drops, b.dropCap)
            for (n in 1..drops) {
                // Each 10% still drops loot (a steady milestone), but the size varies: x1, sometimes x2, now and then x5.
                val id = b.dropId(n)
                val size = Surprises.dropMultiplier(st.seed, id)
                val tag = when (size) { 5 -> " · rich vein ×5"; 2 -> " · double loot"; else -> "" }
                out += RpgEvent(id, "drop", g(10 * t * size), 1, null, "${n * 10}% loot from ${b.item.title}$tag", t)
            }
            if (b.dead && b.seg <= 1) out += RpgEvent(Runs.killId(b.item.id, b.run), "kill", g(100 * t), 3 + st.perk(Perk.LOOT), "kill$t", "Defeated ${b.item.title}", t)
        }
        // P5-06b (D209): a catch-up win pays like a boss kill of its size (fixed at the win), once per `enc:…:win`.
        if (st.stable.version >= Stable.VERSION) for (e in Encounters.paidWins(st.stable)) {
            out += RpgEvent(Encounters.winId(e), Encounters.WIN_KIND, g(100 * e.tier), 3 + st.perk(Perk.LOOT), "kill${e.tier}", "Defeated ${e.boss.name.ifEmpty { "your boss" }}", e.tier)
        }
        // Quests and raids count from the day the hero was made. B03a: each day's quests are the ones fixed for it, and days
        // before the migration (or more than 35 days ago) are closed, so old days never pay out again.
        val clock = hero.clock
        val today = clock.gameDay(hero.asOf)
        val start = if (st.startedAt > 0) clock.gameDay(st.startedAt) else today
        val sr = st.stable
        if (sr.version >= Stable.VERSION) {
            var d = Stable.openQuestFrom(sr, start, today)
            while (!d.isAfter(today)) {
                val keys = sr.quests[Stable.dayKey(d)]
                val saved = sr.assign[Stable.dayKey(d)]
                // P5-02b: a saved day pays from its saved slots only (closed days pay nothing more).
                if (saved != null) out += QuestBook.events(d, saved, snap.logs, clock::gameDay, st.claimed, ::g)
                else if (keys != null) {
                    val qs = questsFor(d, snap.logs, keys, dayOf = clock::gameDay)
                    qs.filter { it.done }.forEach { out += RpgEvent(it.id, "quest", g(25), 0, "daily", "Quest done: ${it.text}") }
                    if (qs.isNotEmpty() && qs.all { it.done }) out += RpgEvent("questall:$d", "questall", g(50), 1, null, "All daily quests done")
                }
                d = d.plusDays(1)
            }
        } else {
            val active = snap.items.filter { it.status == Status.ACTIVE }.map { it.moment }.toSet()
            var d = start
            while (!d.isAfter(today)) {
                val qs = quests(d, snap.logs, active, dayOf = clock::gameDay)
                qs.filter { it.done }.forEach { out += RpgEvent(it.id, "quest", g(25), 0, "daily", "Quest done: ${it.text}") }
                if (qs.isNotEmpty() && qs.all { it.done }) out += RpgEvent("questall:$d", "questall", g(50), 1, null, "All daily quests done")
                d = d.plusDays(1)
            }
        }
        val raidsFrom = runCatching { LocalDate.parse(sr.raidsFrom) }.getOrNull()?.takeIf { sr.version >= Stable.VERSION }
        if (raidsFrom == null) {
            var d = start
            while (!d.isAfter(today)) {
                if (d.dayOfWeek == DayOfWeek.MONDAY || d == start) {
                    val r = raid(d, snap.logs, clock::gameDay)
                    if (r.done) out += RpgEvent(r.id, "raid", g(200), 2, "raid", "Weekly raid cleared")
                }
                d = d.plusDays(1)
            }
        } else {
            // P5-02b (D182): weeks before the switch-over week are never judged again. The switch-over week stays on the
            // old rule (6 h, 3 hobbies) until it ends plus the late-log window; later weeks use their saved targets.
            val sw = raidsFrom.minusWeeks(1)
            val swDay = maxOf(sw, start)
            if (!swDay.isAfter(sw.plusDays(6)) && !today.isAfter(sw.plusDays(6 + Stable.QUEST_WINDOW_DAYS))) {
                val r = raid(swDay, snap.logs, clock::gameDay)
                if (r.done) out += RpgEvent(r.id, "raid", g(200), 2, "raid", "Weekly raid cleared")
            }
            for ((k, w) in sr.raids.toSortedMap()) {
                val monday = runCatching { LocalDate.parse(k) }.getOrNull() ?: continue
                if (w.closed || monday.isBefore(raidsFrom) || monday.isAfter(today) || today.isAfter(monday.plusDays(6 + Stable.QUEST_WINDOW_DAYS))) continue
                val r = QuestBook.raid(monday, w, snap.logs, clock::gameDay)
                if (r.done) out += RpgEvent(r.id, "raid", g(200), 2, "raid", "Weekly raid cleared")
            }
        }
        // D291: personal goals (paid once by id, capped per RPG week; custom goals never pay).
        if (sr.version >= Stable.VERSION) out += GoalBook.events(sr.goals, snap.logs, st.claimed, today, clock::gameDay, ::g)
        for (l in 2..hero.level) out += RpgEvent("level:$l", "level", g(20 * l), 0, null, "Reached level $l")
        // D29: the freezes the old rules spent on past missed days are given back once, as new freezes from now on
        // (no gold). Paid once per save history: the claim id stays in the hero, so restarts, syncs, repeated rounds
        // and restoring a save that already has it never pay it again.
        sr.migration?.freezesSpentOnPastDays?.takeIf { it > 0 && sr.version >= Stable.VERSION }?.let { n ->
            out += RpgEvent(Stable.COMP_FREEZE_ID, "comp", 0, 0, null, "$n streak freeze${if (n == 1) "" else "s"} given back", freezes = n)
        }
        // Surprises: critical hits, mystery chests and lucky finds on your own new logs (rolled once each, see [hero]).
        out += hero.newSurprises
        return out
    }

    // ------------------------------------------------------------------ sticker pulls

    /** The odds per rarity for a kind of pull, as weights. */
    fun odds(pull: String, lucky: Int): Map<Rarity, Double> {
        val base: Map<Rarity, Double> = when {
            pull == "daily" || pull == "pack" -> mapOf(Rarity.COMMON to 70.0, Rarity.RARE to 25.0, Rarity.VERY_RARE to 5.0)
            pull == "lucky" -> mapOf(Rarity.VERY_RARE to 70.0, Rarity.EPIC to 22.0, Rarity.LEGENDARY to 6.5, Rarity.DEITY to 1.5)
            pull == "raid" -> mapOf(Rarity.RARE to 40.0, Rarity.VERY_RARE to 33.0, Rarity.EPIC to 19.0, Rarity.LEGENDARY to 6.5, Rarity.DEITY to 1.5)
            pull.startsWith("kill") -> {
                val t = pull.removePrefix("kill").toIntOrNull() ?: 1
                mapOf(Rarity.COMMON to 30.0, Rarity.RARE to 32.0, Rarity.VERY_RARE to 22.0, Rarity.EPIC to 10.0 + 3 * t, Rarity.LEGENDARY to 1.0 + 1.5 * t, Rarity.DEITY to 0.25 * t)
            }
            else -> mapOf(Rarity.COMMON to 100.0)
        }
        if (lucky == 0) return base
        // Lucky Star moves a share of the common and rare odds up to the best rarities this pull allows.
        val top = base.keys.maxBy { it.ordinal }
        val shift = 0.08 * lucky
        val m = base.toMutableMap()
        var moved = 0.0
        listOf(Rarity.COMMON, Rarity.RARE).forEach { r -> m[r]?.let { v -> val x = v * shift; m[r] = v - x; moved += x } }
        val ups = m.keys.filter { it.ordinal >= Rarity.VERY_RARE.ordinal }
        ups.forEach { r ->
            val share = if (ups.size == 1) 1.0 else if (r == top) 0.2 else 0.8 / (ups.size - 1)
            m[r] = (m[r] ?: 0.0) + moved * share
        }
        return m
    }

    /**
     * One sticker pull. P5-14b (D238): [extra] = the card pack cards of a rarity in the pool for this event (its moment's
     * drop steps); appended after the built-in cards, so the rarity roll and a pool without pack cards are exactly as before.
     */
    fun roll(pull: String, lucky: Int, rnd: java.util.Random, extra: (Rarity) -> List<Sticker> = { emptyList() }): Sticker {
        val o = odds(pull, lucky)
        var x = rnd.nextDouble() * o.values.sum()
        var rarity = o.keys.first()
        for ((r, w) in o) { if (x < w) { rarity = r; break }; x -= w }
        val pool = (Stickers.ofRarity(rarity) + extra(rarity)).ifEmpty { Stickers.all }
        return pool[rnd.nextInt(pool.size)]
    }
}

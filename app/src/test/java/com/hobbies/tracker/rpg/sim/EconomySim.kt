package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Gear
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.HeroClass
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.Perk
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Shop
import com.hobbies.tracker.rpg.Stable
import com.hobbies.tracker.rpg.Stat
import com.hobbies.tracker.rpg.StickerSet
import com.hobbies.tracker.rpg.Sticker
import com.hobbies.tracker.rpg.Stickers
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Random
import java.util.TimeZone

/**
 * P4-14a: the economy simulator. It runs the phone's REAL reward code ([RewardRound.prepare] + [RewardRound.pay],
 * [Shop], [Ledger.guard], the sticker roll of RpgStore) day by day on made-up histories. Nothing here copies a reward
 * formula: every number in the report comes out of the app's own engine. Test code only; it changes nothing in the app.
 *
 * Reproducible: a run is fully decided by (profile, run seed, variant, class). The activity [Plan] is drawn first from
 * its own seeded random and never depends on rewards, so every variant and class replays exactly the same history.
 */
object EconomySim {
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
    /** Monday 2026-11-30 12:00 UTC (the clock of the B03a tests). Day 0 of every run. */
    const val T0 = 1_796_040_000_000L

    // ------------------------------------------------------------------ inputs

    /** How often a moment is enjoyed: chance per game day, and how many +1 taps (chapters, hours, episodes) then. */
    data class Habit(val moment: Moment, val pDay: Double, val minUnits: Int, val maxUnits: Int)

    enum class Special { NONE, MISSED_WEEKS, BUSY_WEEKS, ONGOING_MANGA, FAST_AUDIO, LONG_GAMES, ZONE_TRIP }

    data class Profile(
        val id: String, val label: String, val habits: List<Habit>, val days: Int = 365,
        val specials: Set<Special> = emptySet(), val cls: HeroClass = HeroClass.MONK,
    )

    /** What one game day holds: +1 taps per moment (in this order), a replay request, or a break. */
    data class DayPlan(val day: Int, val taps: List<Pair<Moment, Int>>, val zone: String? = null)

    enum class Difficulty { ADVENTURE, COZY }

    enum class Spending { HOMES_FIRST, STICKERS_FIRST }

    data class Config(
        val difficulty: Difficulty = Difficulty.ADVENTURE,
        val spending: Spending = Spending.HOMES_FIRST,
        val cls: HeroClass? = null,
        /** Days at which the hero is measured (level, gold, tiers). */
        val checkpoints: List<Int> = listOf(30, 90, 180, 365, 730, 1095),
        /** G11 evidence: the class is changed (as RpgStore.changeClass does) at the start of this day. */
        val switchDay: Int? = null,
        val switchTo: HeroClass? = null,
        /** P4-14b (D157): the favourite hobby picked right after the hero's set-up (null = keep the class rule). */
        val favourite: Moment? = null,
        /** P5-14 sim: false = the gold-bought random pack is retired (D230); leftover gold then waits or goes to crafting. */
        val packs: Boolean = true,
        /** P5-14 sim: a candidate crafting rule (null = no crafting, as today). */
        val craft: Craft? = null,
        /** P5-14 sim: a candidate duplicate protection for earned drops (null = none, as today). */
        val protect: Protect? = null,
    )

    /**
     * P5-14 sim (D229): a candidate crafting rule. Pick a missing card, pay [gold] plus [spares] spare copies of that
     * rarity, get exactly that card. Spares are copies above one (the last copy of a card is never taken); spending them
     * gives no gold back. A set with at most [nearMissing] cards left costs [nearFactor] of the gold (near-complete fallback).
     * Only rarities in [craftable] can be crafted.
     */
    data class Craft(
        val id: String, val gold: Map<Rarity, Int>, val spares: Map<Rarity, Int>,
        val nearMissing: Int = 0, val nearFactor: Double = 1.0, val craftable: Set<Rarity> = Rarity.entries.toSet(),
    )

    /**
     * P5-14 sim: duplicate protection for EARNED drops (quests, raids, surprises, kills; packs are retired). After [after]
     * duplicates of one rarity in a row, the next duplicate of that rarity becomes a missing card of the same rarity
     * (rarity never changes, odds unchanged). [after] = 0 protects every duplicate (reference only).
     */
    data class Protect(val id: String, val after: Int)

    /** Gold the sim player keeps back when crafting (as the 500 kept back when buying packs). */
    const val CRAFT_RESERVE = 500

    /** The activity of a whole run. Drawn from [seed] only: rewards never change what is played. */
    fun plan(p: Profile, seed: Long): List<DayPlan> {
        val r = Random(seed * 31 + p.id.hashCode())
        val out = ArrayList<DayPlan>(p.days)
        // Missed weeks: two quiet weeks a year (holiday without hobbies, a sick week). Busy weeks: four weeks a year with
        // only the favourite hobby, at half the usual chance.
        val quiet = HashSet<Int>()
        val busy = HashSet<Int>()
        val years = (p.days + 364) / 365
        repeat(years) { y ->
            if (Special.MISSED_WEEKS in p.specials) repeat(2) { val s = y * 365 + 20 + r.nextInt(320); (s until s + 7).forEach { quiet += it } }
            if (Special.BUSY_WEEKS in p.specials) repeat(4) { val s = y * 365 + 10 + r.nextInt(340); (s until s + 7).forEach { busy += it } }
        }
        val favourite = p.habits.maxBy { it.pDay }.moment
        for (d in 0 until p.days) {
            val taps = mutableListOf<Pair<Moment, Int>>()
            if (d !in quiet) for (h in p.habits) {
                if (d in busy && h.moment != favourite) continue
                val chance = if (d in busy) h.pDay * 0.5 else h.pDay
                if (r.nextDouble() < chance) taps += h.moment to (h.minUnits + r.nextInt(h.maxUnits - h.minUnits + 1))
            }
            val zone = if (Special.ZONE_TRIP in p.specials && d in 100..113) "America/New_York" else null
            out += DayPlan(d, taps, zone)
        }
        return out
    }

    // ------------------------------------------------------------------ titles

    /** Made-up titles, drawn per moment from their own seeded random (never real names). */
    class Shelf(seed: Long, private val specials: Set<Special>) {
        private val r = Random(seed * 7_919 + 17)
        private var next = 1L
        fun newTitle(m: Moment, now: Long): Item {
            val id = next++
            val base = Item(id = id, title = "Title $id", type = m.types.first(), moment = m, status = Status.ACTIVE, addedAt = now, startedAt = now)
            return when (m) {
                Moment.CAR -> r.nextInt(31).let { base.copy(totalChapters = 30 + it, totalMinutes = (30 + it) * 30) }
                Moment.QUICK -> if (Special.ONGOING_MANGA in specials && r.nextInt(3) > 0) base
                    else base.copy(totalChapters = 120 + r.nextInt(281))
                Moment.KOBO -> base.copy(totalMinutes = 400 + r.nextInt(400))
                Moment.DECK -> base.also { lengths[id] = if (Special.LONG_GAMES in specials) 80 + r.nextInt(71) else 25 + r.nextInt(41) }
                Moment.BIG_SCREEN -> base.also { lengths[id] = if (Special.LONG_GAMES in specials) 40 + r.nextInt(61) else 10 + r.nextInt(26) }
                Moment.BEDTIME -> if (r.nextBoolean()) {
                    val seasons = 1 + r.nextInt(3)
                    base.copy(type = MediaType.SERIES, seasonEpisodes = List(seasons) { 6 + r.nextInt(5) }.joinToString(","), episodeMinutes = 45)
                } else {
                    base.copy(type = MediaType.ANIME, seasonEpisodes = List(1 + r.nextInt(2)) { 12 }.joinToString(","), episodeMinutes = 24)
                }
            }
        }
        /** Game lengths in hours (the sim decides when a game is finished; the app only sees hours and %). */
        val lengths = HashMap<Long, Int>()
    }

    // ------------------------------------------------------------------ one run

    /** What a run measured. Everything is counted from the app's own results. */
    class Run(val profile: String, val seed: Long, val config: Config) {
        val levelAt = LinkedHashMap<Int, Int>()
        val goldAt = LinkedHashMap<Int, Int>()
        val xpAt = LinkedHashMap<Int, Int>()
        val homeDay = IntArray(10) { -1 }
        val weaponDay = IntArray(10) { -1 }
        val armorDay = IntArray(10) { -1 }
        var allPerksDay = -1
        val goldBySource = LinkedHashMap<String, Long>()
        val spent = LinkedHashMap<String, Long>()
        /** Duplicate-sticker refunds from packs the player bought (gold recycled by the shop, not a reward). */
        var packRefunds = 0L
        /** P6-11s: [packRefunds] so far at each checkpoint (reward gold = goldEarned − refunds). */
        val refundsAt = LinkedHashMap<Int, Long>()
        /** Each moment's XP without the class bonus (exact: the bonus moments earned at 1.2x). */
        val baseXpByMoment = LinkedHashMap<Moment, Double>()
        /** The first integrity problems seen (empty in a clean run). */
        val problems = ArrayList<String>()
        /** The end state (for tests). */
        var finalState: RpgState? = null
        var surprises = 0
        var pity = 0
        var finished = 0
        var started = 0
        var kills = 0
        var missedDays = 0
        var maxXpGap = 0
        var activeDays = 0
        var logs = 0
        var minutes = 0L
        var ledgerChecks = 0
        var ledgerFailures = 0
        var duplicatePaid = 0
        var lostItems = 0
        var stickersDistinct = 0
        var stickersTotal = 0
        var setsDone = 0
        var bonusMomentXp = 0.0
        var totalRawXp = 0.0
        val statHours = LinkedHashMap<Stat, Int>()
        /** Active game days per RPG week (Monday to Sunday), for the weekly-consistency proposal. */
        val weekActive = ArrayList<Int>()
        /** 25 % milestones of titles crossed (for the candidate card source). */
        var quarterMilestones = 0
        var finalLevel = 0
        var finalXp = 0
        var finalGold = 0
        var finalShards = 0
        var finalHome = 0
        /** A stable fingerprint of the end state (determinism test). */
        var fingerprint = ""
        /** The same fingerprint at every checkpoint (state at the end of the day before it). */
        val fingerprintAt = LinkedHashMap<Int, String>()
        /** Each title's XP record at the end (title id -> XP), to compare runs. */
        val xpByTitle = LinkedHashMap<String, Double>()
        /** Titles finished, with the day they were finished. */
        val finishedOn = LinkedHashMap<Long, Int>()
        // ---- P5-14 sim (cards)
        /** Distinct cards owned at each checkpoint day. */
        val distinctAt = LinkedHashMap<Int, Int>()
        /** First day each sticker set was complete (absent = never). */
        val setDay = LinkedHashMap<StickerSet, Int>()
        /** Cards crafted per rarity, gold spent on crafting, spare copies used. */
        val crafted = IntArray(Rarity.entries.size)
        var craftGold = 0L
        var sparesUsed = 0
        /** Must stay 0: crafts that took the last copy of a card, or changed gold by anything but the price (count of events). */
        var lastCopyTaken = 0
        var craftRefund = 0L
        /** Earned duplicates turned into a missing card by the protection rule. */
        var protectedDrops = 0
        /** Duplicate copies gained from earned drops (after protection). */
        var earnedDuplicates = 0
        /** Milestone crossings that would be card entitlements (P5-11 kinds): q25, q50, q75, season, finish:<TYPE>. */
        val milestones = LinkedHashMap<String, Int>()
        /** Distinct cards per rarity at the end. */
        val ownedByRarity = IntArray(Rarity.entries.size)
        /** P6-09s: what each finished title was (moment, type), keyed like [finishedOn]. Days in [finishedOn], [killDays] and
         *  [setDoneDay] are (time − T0) / DAY, as [finishedOn] always was: T0 is 12:00, so morning events read as the day before. */
        val finishedWhat = LinkedHashMap<Long, Pair<Moment, MediaType>>()
        /** P6-09s: the day of every boss kill paid (one entry per kill). */
        val killDays = ArrayList<Int>()
        /** P6-09s: the first day each card set was complete. */
        val setDoneDay = LinkedHashMap<StickerSet, Int>()
    }

    /** Runs [p] once with [seed] under [cfg]. The time zone is UTC unless the plan travels (restored afterwards). */
    fun run(p: Profile, seed: Long, cfg: Config = Config()): Run {
        val oldTz = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        try { return runIn(p, seed, cfg) } finally { TimeZone.setDefault(oldTz) }
    }

    private fun runIn(p: Profile, seed: Long, cfg: Config): Run {
        val out = Run(p.id, seed, cfg)
        val plan = plan(p, seed)
        val shelf = Shelf(seed, p.specials)
        val cls = cfg.cls ?: p.cls
        val items = LinkedHashMap<Long, Item>()
        val logs = ArrayList<LogEntry>()
        var nextLog = 1L
        val released = HashMap<Long, Int>()
        val momentsUsed = p.habits.map { it.moment }.toSet()
        for (m in momentsUsed) shelf.newTitle(m, T0).let { items[it.id] = it; out.started++ }
        items.values.filter { it.totalChapters == null && it.type == MediaType.MANGA }.forEach { released[it.id] = 40 }

        var st = RpgState(heroClass = cls.name, name = "Sim", startedAt = T0, seed = seed * 1_000_003L + 7)
        val pause = HashSet<LocalDate>()
        val watch = Integrity()
        var first = true
        var hero: Hero? = null

        fun snapAt(now: Long): Snapshot {
            val base = Snapshot(items.values.toList(), logs.toList(), true, 0, pause.toSet(), asOf = Rpg.gameDay(now))
            // P4-14b: as Repository.snapshotNow: the hero's clock, saved days and Cozy days.
            return Rpg.streakView(base, st, true, now)
        }

        fun spend(now: Long) {
            val h = hero ?: return
            fun points(x: RpgState) = maxOf(0, (h.level - 1) - x.perks.values.sum())
            val order = listOf(Perk.SCHOLAR, Perk.TREASURE, Perk.LOOT, Perk.FLAME, Perk.LUCKY, Perk.FROST, Perk.IRON)
            var changed = true
            while (changed) {
                changed = false
                for (pk in order) {
                    val n = Shop.perkIfAllowed(st, pk, now) { points(it) } ?: continue
                    st = Ledger.guard(st, n, now); changed = true; break
                }
            }
            fun home(): Boolean {
                val cost = Gear.homeCost.getOrNull(st.home) ?: return false
                val n = Shop.home(st, now) ?: return false
                st = Ledger.guard(st, n, now); out.spent.merge("home", cost.toLong(), { a, b -> a + b }); return true
            }
            fun pack(): Boolean {
                val r = Random(st.seed * 17 + st.packsOpened * 7919L + 3)
                val (n, _) = Shop.pack(st, now) { Rpg.roll("pack", st.perk(Perk.LUCKY), r) } ?: return false
                out.packRefunds += n.gold - (st.gold - Gear.PACK_COST)
                st = Ledger.guard(st, n, now); out.spent.merge("pack", Gear.PACK_COST.toLong(), { a, b -> a + b }); return true
            }
            fun craftOne(): Boolean {
                val c = cfg.craft ?: return false
                val owned = { id: String -> (st.stickers[id] ?: 0) > 0 }
                // The sim player takes the cheapest missing card it can pay for (lowest rarity first, then by id).
                val missing = Stickers.all.filter { !owned(it.id) && it.rarity in c.craftable }.sortedWith(compareBy({ it.rarity.ordinal }, { it.id }))
                for (card in missing) {
                    val r = card.rarity
                    val left = Stickers.inSet(card.set!!).count { !owned(it.id) }
                    val base = c.gold.getValue(r)
                    val gold = if (c.nearMissing > 0 && left <= c.nearMissing) (base * c.nearFactor).toInt() else base
                    val need = c.spares[r] ?: 0
                    if (st.gold < gold + CRAFT_RESERVE) continue
                    // Spare copies of this rarity, the most-copied card first; never the last copy of any card.
                    val spares = st.stickers.filter { (id, n) -> n > 1 && Stickers.byId[id]?.rarity == r }.toList().sortedWith(compareBy({ -it.second }, { it.first }))
                    if (spares.sumOf { it.second - 1 } < need) continue
                    val next = st.stickers.toMutableMap()
                    var todo = need
                    for ((id, n) in spares) { if (todo == 0) break; val take = minOf(todo, n - 1); next[id] = n - take; todo -= take; watch.spent(id, take) }
                    if (next.any { (id, n) -> (st.stickers[id] ?: 0) > 0 && n < 1 }) out.lastCopyTaken++
                    next[card.id] = 1
                    val n = st.copy(gold = st.gold - gold, stickers = next)
                    val before = st
                    st = Ledger.guard(st, Ledger.record(st, n, "craft:${out.crafted.sum() + 1}", Ledger.SPEND, now), now)
                    if (st.goldEarned != before.goldEarned || st.gold != before.gold - gold) out.craftRefund++
                    out.crafted[r.ordinal]++; out.craftGold += gold; out.sparesUsed += need
                    out.spent.merge("craft", gold.toLong(), { a, b -> a + b })
                    return true
                }
                return false
            }
            fun extras() { if (cfg.craft != null) while (craftOne()) Unit else if (cfg.packs) while (st.gold >= Gear.PACK_COST + 500 && pack()) Unit }
            when (cfg.spending) {
                Spending.HOMES_FIRST -> { while (home()) Unit; if (st.home >= Gear.homes.size - 1) extras() }
                Spending.STICKERS_FIRST -> { if (cfg.craft != null || !cfg.packs) extras() else while (st.gold >= Gear.PACK_COST && pack()) Unit }
            }
        }

        fun auditNow() {
            out.ledgerChecks++
            val bad = watch.ledger(st)
            if (bad.isNotEmpty()) { out.ledgerFailures++; if (out.problems.size < 20) out.problems += bad }
            val gone = hero?.let { watch.lost(st, it.copy(state = st)) } ?: emptyList()
            out.lostItems += gone.size
            if (gone.isNotEmpty() && out.problems.size < 20) out.problems += gone.map { "lost: $it" }
        }

        // P5-14 sim: duplicates in a row per rarity (the `pity` counter the design keeps in the cards block).
        val dupRun = IntArray(Rarity.entries.size)
        fun protectDrop(got: Sticker, id: String, s: RpgState, picked: MutableSet<String>): Sticker {
            val owned = (s.stickers[got.id] ?: 0) > 0 || got.id in picked
            if (!owned) { picked += got.id; dupRun[got.rarity.ordinal] = 0; return got }
            val p = cfg.protect
            if (p == null || dupRun[got.rarity.ordinal] < p.after) { dupRun[got.rarity.ordinal]++; out.earnedDuplicates++; return got }
            val miss = Stickers.ofRarity(got.rarity).filter { (s.stickers[it.id] ?: 0) == 0 && it.id !in picked }.sortedBy { it.id }
            if (miss.isEmpty()) { out.earnedDuplicates++; return got }
            val x = miss[Random((s.seed xor id.hashCode().toLong()) * 131 + 17).nextInt(miss.size)]
            dupRun[got.rarity.ordinal] = 0; picked += x.id; out.protectedDrops++
            return x
        }

        fun round(now: Long) {
            val snap = snapAt(now)
            val (h, ev) = RewardRound.prepare(st, snap, emptySet(), true, now)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) {
                val before = s
                val picked = HashSet<String>()
                val pay = RewardRound.pay(s, ev, now, first) { pull, id ->
                    val got = Rpg.roll(pull, s.perk(Perk.LUCKY), Random((s.seed xor id.hashCode().toLong()) * 31 + id.length))
                    protectDrop(got, id, s, picked)
                }
                out.duplicatePaid += ev.size - ev.distinctBy { it.id }.size + ev.count { it.id in before.claimed }
                // What was actually paid: never an id that was already claimed before this round, never one id twice.
                out.duplicatePaid += pay.got.count { (e, _) -> e.id in before.claimed } + (pay.got.size - pay.got.distinctBy { it.first.id }.size)
                for ((e, _) in pay.got) {
                    out.goldBySource.merge(e.kind, e.gold.toLong(), { a, b -> a + b })
                    if (e.kind in setOf("crit", "chest", "lucky")) out.surprises++
                    if (e.pity) out.pity++
                    if (e.kind == "kill") { out.kills++; out.killDays += ((now - T0) / DAY).toInt() }
                }
                pay.refunds.values.forEach { out.goldBySource.merge("refund", it.toLong(), { a, b -> a + b }) }
                s = Ledger.guard(before, pay.state.copy(lastLevel = h.level), now)
            }
            val wasFirst = first
            first = false
            st = s
            // P4-14b: the real marks, written right after the set-up round (as RpgStore.create / setCozy do).
            if (wasFirst) {
                cfg.favourite?.let { st = Stable.withFavourite(st, it, now) }
                if (cfg.difficulty == Difficulty.COZY) st = Stable.withCozy(st, true, now)
            }
            hero = h.copy(state = st)
            h.completedSets.forEach { out.setDoneDay.putIfAbsent(it, ((now - T0) / DAY).toInt()) }
            spend(now)
            auditNow()
        }

        fun finish(i: Item, now: Long) {
            val plan1 = ProgressRules.finish(i, now) as? ProgressRules.Plan.Apply ?: return
            items[i.id] = plan1.after
            plan1.log?.let { logs += it.copy(id = nextLog++) }
            out.finished++
            out.milestones.merge("finish:${i.type}", 1) { a, b -> a + b }
            out.finishedOn[i.id] = ((now - T0) / DAY).toInt()
            out.finishedWhat[i.id] = i.moment to i.type
            val n = shelf.newTitle(i.moment, now)
            items[n.id] = n; out.started++
            if (n.type == MediaType.MANGA && n.totalChapters == null) released[n.id] = 20 + Random(seed + n.id).nextInt(60)
        }

        var weekCount = 0
        fun plus(m: Moment, now: Long): Boolean {
            val cur = items.values.firstOrNull { it.moment == m && it.status == Status.ACTIVE } ?: return false
            val (next, minutes, units) = when (cur.type) {
                MediaType.MANGA -> {
                    val cap = released[cur.id]
                    if (cap != null && cur.chapter >= cap) return false
                    Triple(cur.copy(chapter = cur.chapter + 1, lastActivityAt = now), 6, 1.0)
                }
                MediaType.GAME -> {
                    val len = shelf.lengths[cur.id] ?: 30
                    val h = cur.hoursPlayed + 1
                    Triple(cur.copy(hoursPlayed = h, percent = minOf(99, (h * 100 / len).toInt()), lastActivityAt = now), 60, 1.0)
                }
                MediaType.AUDIOBOOK -> Triple(cur.copy(chapter = cur.chapter + 1, lastActivityAt = now), if (Special.FAST_AUDIO in p.specials) 15 else 30, 1.0)
                MediaType.EBOOK -> Triple(cur.copy(percent = minOf(100, cur.percent + 5), lastActivityAt = now), 20, 5.0)
                MediaType.ANIME, MediaType.SERIES -> {
                    val counts = cur.seasonCounts
                    val inSeason = counts.getOrElse(cur.season - 1) { 10 }
                    val n = if (cur.episode >= inSeason && cur.season < counts.size) cur.copy(season = cur.season + 1, episode = 1) else cur.copy(episode = cur.episode + 1)
                    Triple(n.copy(lastActivityAt = now), cur.episodeMinutes ?: 24, 1.0)
                }
            }
            val q0 = (Rpg.fraction(cur) * 4).toInt()
            items[cur.id] = next
            logs += LogEntry(nextLog++, cur.id, m, cur.type, now, minutes, units, "PLUS")
            out.logs++; out.minutes += minutes
            val q1 = (Rpg.fraction(next) * 4).toInt()
            if (q1 > q0) out.quarterMilestones += q1 - q0
            for (k in (q0 + 1)..minOf(q1, 3)) out.milestones.merge("q${25 * k}", 1) { a, b -> a + b }
            if (next.season > cur.season) out.milestones.merge("season", 1) { a, b -> a + b }
            if (atEnd(next)) finish(next, now + 60_000)
            return true
        }

        fun fp(h: Hero) = listOf(h.level, h.xp, st.gold, st.goldEarned, st.shards, st.home, st.perks.toSortedMap(), st.stickers.toSortedMap(), st.claimed.size, st.ledger.entries.size, out.surprises, out.pity).joinToString("|")
        for (dp in plan) {
            if (cfg.switchDay == dp.day && cfg.switchTo != null) st = st.copy(heroClass = cfg.switchTo.name)
            dp.zone?.let { TimeZone.setDefault(TimeZone.getTimeZone(it)) } ?: TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val dayStart = T0 + dp.day * DAY
            // Ongoing manga: one chapter a week, and now and then a burst of ten (a new volume).
            if (dp.day % 7 == 0) released.keys.forEach { k -> released[k] = released[k]!! + 1 + if (Random(seed + k * 31 + dp.day).nextInt(10) == 0) 10 else 0 }
            var t = dayStart - 3 * HOUR // 09:00 UTC
            var any = false
            for ((m, n) in dp.taps) repeat(n) { if (plus(m, t)) { any = true; t += 20 * 60_000L } }
            // P4-14b: Cozy now runs through the hero's own Cozy mark (Stable.cozyDays), not hand-made break days.
            if (any) out.activeDays++
            weekCount += if (any) 1 else 0
            if (dp.day % 7 == 6) { out.weekActive += weekCount; weekCount = 0 }
            if (any || dp.day == 0 || (dp.day + 1) in cfg.checkpoints || dp.day == plan.size - 1) round(t + 60_000)
            val h = hero
            if (h != null) {
                out.maxXpGap = maxOf(out.maxXpGap, h.xpGap)
                if (st.home in 1..9 && out.homeDay[st.home] < 0) out.homeDay[st.home] = dp.day
                for (k in 1..9) if (h.weaponTier >= k && out.weaponDay[k] < 0) out.weaponDay[k] = dp.day
                for (k in 1..9) if (h.armorTier >= k && out.armorDay[k] < 0) out.armorDay[k] = dp.day
                if (out.allPerksDay < 0 && st.perks.values.sum() >= Perk.entries.sumOf { it.max }) out.allPerksDay = dp.day
                for (set in StickerSet.entries) if (set !in out.setDay && Stickers.inSet(set).isNotEmpty() && Stickers.inSet(set).all { (st.stickers[it.id] ?: 0) > 0 }) out.setDay[set] = dp.day
                if ((dp.day + 1) in cfg.checkpoints) out.distinctAt[dp.day + 1] = st.stickers.count { it.value > 0 }
                if ((dp.day + 1) in cfg.checkpoints) { out.levelAt[dp.day + 1] = h.level; out.goldAt[dp.day + 1] = st.goldEarned; out.refundsAt[dp.day + 1] = out.packRefunds; out.xpAt[dp.day + 1] = h.xp; out.fingerprintAt[dp.day + 1] = fp(h) }
            }
        }
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val h = hero!!
        out.missedDays = h.missedDays.size
        out.finalLevel = h.level; out.finalXp = h.xp; out.finalGold = st.gold; out.finalShards = st.shards; out.finalHome = st.home
        out.stickersDistinct = st.stickers.size
        st.stickers.forEach { (id, n) -> if (n > 0) Stickers.byId[id]?.let { out.ownedByRarity[it.rarity.ordinal]++ } }
        out.stickersTotal = Stickers.all.size
        out.setsDone = h.completedSets.size
        h.stats.forEach { (k, v) -> out.statHours[k] = v - 1 }
        // The class bonus share, exactly: each title's XP was earned at its moment's rate, the bonus moments at 1.2x.
        val momentOf = items.mapValues { it.value.moment }
        out.totalRawXp = Stable.rawXp(st.stable)
        for ((k, v) in st.stable.xp) {
            val m = momentOf[k.toLongOrNull()] ?: continue
            out.baseXpByMoment.merge(m, if (m in cls.bonusMoments) v.xp / 1.2 else v.xp) { a, b -> a + b }
        }
        out.finalState = st
        out.bonusMomentXp = st.stable.xp.entries.filter { (k, _) -> momentOf[k.toLongOrNull()]?.let { it in cls.bonusMoments } == true }.sumOf { it.value.xp }
        out.fingerprint = fp(h)
        st.stable.xp.forEach { (k, v) -> out.xpByTitle[k] = v.xp }
        return out
    }

    /** The sim's own end-of-title rule (the app asks "Looks finished?"; here the player always says yes). */
    private fun atEnd(i: Item): Boolean = when (i.type) {
        MediaType.AUDIOBOOK, MediaType.MANGA -> i.totalChapters?.let { i.chapter >= it } ?: false
        MediaType.EBOOK -> i.percent >= 100
        MediaType.GAME -> i.percent >= 99 && i.hoursPlayed >= 1
        MediaType.ANIME, MediaType.SERIES -> i.seasonCounts.let { c -> c.isNotEmpty() && i.season >= c.size && i.episode >= c.last() }
    }

    /**
     * Review round 1: everything the run checks after each write, in one place so a test can show it fires.
     * Ledger: balances vs entries (drift), a reward paid twice net, a reward paid but not claimed, a new ledger issue.
     * Nothing earned is lost: sticker counts, perk ranks, home, level, weapon and armor tier never go down.
     */
    class Integrity {
        private val stickers = HashMap<String, Int>()
        private val perks = HashMap<String, Int>()
        private var home = 0; private var level = 0; private var weapon = 0; private var armor = 0
        private var issues = 0
        /** P5-14 sim: spare copies a craft used are a spend, not a loss. */
        fun spent(id: String, n: Int) { stickers[id] = (stickers[id] ?: 0) - n }
        fun ledger(st: RpgState): List<String> {
            val a = Ledger.audit(st)
            val out = ArrayList<String>()
            if (!a.ok) out += "balances differ from the ledger"
            if (st.ledger.drift > 0) out += "drift entries: ${st.ledger.drift}"
            a.overPaid.forEach { out += "paid twice: $it" }
            a.unclaimed.forEach { out += "paid, not claimed: $it" }
            if (st.ledger.issues.size > issues) out += "new ledger issue: ${st.ledger.issues.last()}"
            issues = st.ledger.issues.size
            return out
        }
        fun lost(st: RpgState, h: Hero): List<String> {
            val out = ArrayList<String>()
            st.stickers.forEach { (k, v) -> if (v < (stickers[k] ?: 0)) out += "sticker $k"; stickers[k] = maxOf(v, stickers[k] ?: 0) }
            stickers.keys.filter { it !in st.stickers && stickers[it]!! > 0 }.toList().forEach { out += "sticker $it"; stickers[it] = 0 }
            st.perks.forEach { (k, v) -> if (v < (perks[k] ?: 0)) out += "perk $k"; perks[k] = maxOf(v, perks[k] ?: 0) }
            perks.keys.filter { k -> k !in st.perks && perks[k]!! > 0 }.toList().forEach { out += "perk $it"; perks[it] = 0 }
            if (st.home < home) out += "home"; home = maxOf(home, st.home)
            if (h.level < level) out += "level"; level = maxOf(level, h.level)
            if (h.weaponTier < weapon) out += "weapon"; weapon = maxOf(weapon, h.weaponTier)
            if (h.armorTier < armor) out += "armor"; armor = maxOf(armor, h.armorTier)
            return out
        }
    }

    // ------------------------------------------------------------------ the profiles (kit §1 simulation matrix)

    private fun h(m: Moment, p: Double, a: Int, b: Int) = Habit(m, p, a, b)

    val ordinary = Profile("ordinary", "Ordinary: a few sessions a week, all five moments",
        listOf(h(Moment.CAR, 0.45, 1, 2), h(Moment.QUICK, 0.45, 2, 5), h(Moment.DECK, 0.25, 1, 2), h(Moment.BIG_SCREEN, 0.12, 1, 2), h(Moment.BEDTIME, 0.5, 1, 2)))
    val ownerMix = Profile("five-moments", "Five moments often, manga in short bursts (no Kobo)",
        listOf(h(Moment.CAR, 0.7, 1, 2), h(Moment.QUICK, 0.6, 3, 8), h(Moment.DECK, 0.35, 1, 3), h(Moment.BIG_SCREEN, 0.15, 1, 2), h(Moment.BEDTIME, 0.8, 1, 2)))
    val busy = Profile("busy-one", "Busy: mostly one favourite hobby, busy weeks",
        listOf(h(Moment.QUICK, 0.6, 2, 6), h(Moment.BEDTIME, 0.15, 1, 1)), specials = setOf(Special.BUSY_WEEKS))
    val high = Profile("high", "High volume: almost every day, long sessions",
        listOf(h(Moment.CAR, 0.9, 2, 3), h(Moment.QUICK, 0.9, 5, 15), h(Moment.DECK, 0.7, 2, 4), h(Moment.BIG_SCREEN, 0.4, 2, 3), h(Moment.BEDTIME, 0.9, 2, 3)))
    val longGames = Profile("long-games", "Long games only (80-150 h RPGs)",
        listOf(h(Moment.DECK, 0.5, 1, 3), h(Moment.BIG_SCREEN, 0.2, 1, 2)), specials = setOf(Special.LONG_GAMES), cls = HeroClass.KNIGHT)
    val ongoing = Profile("ongoing-manga", "Ongoing manga with weekly chapters and release bursts",
        listOf(h(Moment.QUICK, 0.7, 2, 6), h(Moment.BEDTIME, 0.3, 1, 1)), specials = setOf(Special.ONGOING_MANGA))
    val fastAudio = Profile("fast-audio", "Audiobooks at double speed",
        listOf(h(Moment.CAR, 0.8, 1, 3)), specials = setOf(Special.FAST_AUDIO), cls = HeroClass.MAGE)
    val zoneTrip = Profile("zone-trip", "Ordinary, with a two-week trip in another time zone",
        ordinary.habits, specials = setOf(Special.ZONE_TRIP))
    val missed = Profile("missed-weeks", "Ordinary, with two fully missed weeks a year and recovery",
        ordinary.habits, specials = setOf(Special.MISSED_WEEKS))
    val threeYears = Profile("three-years", "Long-term: three years of ordinary play (legacy high level, big inventory)",
        ordinary.habits, days = 3 * 365, specials = setOf(Special.MISSED_WEEKS))

    val all = listOf(ordinary, ownerMix, busy, high, longGames, ongoing, fastAudio, zoneTrip, missed, threeYears)

    /** Run seeds: 1, 2, 3 … (fixed, so anyone gets the same numbers). */
    fun seeds(n: Int) = (1..n).map { it.toLong() }

    fun dateOf(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(ZoneId.of("UTC")).toLocalDate()
}

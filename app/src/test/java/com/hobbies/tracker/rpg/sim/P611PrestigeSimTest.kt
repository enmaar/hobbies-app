package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.sim.EconomySim.Config
import com.hobbies.tracker.rpg.sim.EconomySim.Profile
import com.hobbies.tracker.rpg.sim.EconomySim.Run
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * P6-11s (D266): endgame simulation for the prestige / ascension numbers card D269. Test code only: it runs the
 * phone's real reward engine through [EconomySim] for several years and measures when candidate ascension thresholds
 * (on lifetime XP) would be reached, how far the level curve slows down, and when every existing unlock is bought.
 * Nothing in the app changes. Small checks always; the full report only with HOBBIES_SIM_611=1
 * [HOBBIES_SIM_RUNS=n] [HOBBIES_SIM_YEARS=y] (writes build/sim/P6-11_simulation.md). A separate switch from
 * HOBBIES_SIM so the long P4-14 matrix does not run with it.
 */
class P611PrestigeSimTest {
    companion object {
        @BeforeClass @JvmStatic fun stickers() {
            val root = File("src/main/assets/stickers")
            val found = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { d ->
                File(d, "stickers.json").takeIf { it.exists() }?.let { Stickers.parse(it.readText(), "stickers/${d.name}") }
            }.filter { it.second.isNotEmpty() }.toMap()
            Stickers.apply(found)
        }
        @AfterClass @JvmStatic fun back() { Stickers.apply(emptyMap()) }

        /** Furthest the report extrapolates (years); later unlocks read "never (30+ y)". */
        const val HORIZON_YEARS = 30

        /** Candidate threshold sets: lifetime XP for ranks 1..5. */
        data class Ranks(val id: String, val label: String, val xp: List<Int>)

        val levelGates = Ranks("L", "level gates 40 / 60 / 80 / 100 / 125", listOf(40, 60, 80, 100, 125).map { Rpg.xpFor(it) })
        val roundXp = Ranks("X", "round XP 100k / 250k / 500k / 1M / 2M", listOf(100_000, 250_000, 500_000, 1_000_000, 2_000_000))

        /**
         * The day lifetime XP first reaches [target]. [xp] = (day, xp) checkpoints in day order. Past the last
         * checkpoint it extrapolates at the XP rate of the last 365 days (or of the whole run if shorter): returns
         * (day, extrapolated). Null when the rate is zero or the day lies past [HORIZON_YEARS].
         */
        fun unlockDay(xp: List<Pair<Int, Int>>, target: Int): Pair<Int, Boolean>? {
            xp.firstOrNull { it.second >= target }?.let { return it.first to false }
            val (endDay, endXp) = xp.lastOrNull() ?: return null
            val from = xp.lastOrNull { it.first <= endDay - 365 } ?: xp.first()
            val span = endDay - from.first
            if (span <= 0) return null
            val rate = (endXp - from.second).toDouble() / span
            if (rate <= 0.0) return null
            val day = endDay + Math.ceil((target - endXp) / rate).toInt()
            return if (day > HORIZON_YEARS * 365) null else day to true
        }

        /** Hero level after [days] if an XP bonus of [bonus] applied from [fromDay] on (never stacked, rule 5). */
        fun levelWithBonus(xp: List<Pair<Int, Int>>, fromDay: Int, days: Int, bonus: Double): Int {
            val at = xp.lastOrNull { it.first <= days }?.second ?: 0
            val start = xp.lastOrNull { it.first <= fromDay }?.second ?: 0
            if (fromDay >= days) return Rpg.levelFor(at)
            return Rpg.levelFor(start + ((at - start) * (1 + bonus)).toInt())
        }
    }

    private fun f1(d: Double) = String.format(Locale.ROOT, "%.1f", d)
    private fun years(day: Int) = f1(day / 365.0)
    private fun med(xs: List<Int>) = xs.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }
    private fun spread(xs: List<Int>) = xs.sorted().let { if (it.isEmpty()) "–" else "${it.first()} / ${it[it.size / 2]} / ${it.last()}" }

    private fun weekly(days: Int) = (7..days step 7).toList() + days
    private fun series(r: Run) = r.xpAt.entries.map { it.key to it.value }.sortedBy { it.first }

    /** Median unlock cell over the runs of one profile: "2.4 y", "≈ 7.9 y" (extrapolated) or "never (30+ y)". */
    private fun cell(runs: List<Run>, target: Int): String {
        val hits = runs.map { unlockDay(series(it), target) }
        val reached = hits.filterNotNull()
        if (reached.size * 2 <= hits.size) return "never (30+ y)"
        val sorted = reached.sortedBy { it.first }
        // The median among all runs (nulls count as "later than everything").
        val all = hits.map { it?.first ?: Int.MAX_VALUE }.sorted()
        val m = all[all.size / 2]
        val ext = sorted.first { it.first == m }.second
        return (if (ext) "≈ " else "") + years(m) + " y"
    }

    // ------------------------------------------------------------------ always-on checks (fast)

    @Test fun unlockDay_findsTheFirstCheckpoint_andExtrapolatesAtTheLastYearsRate() {
        val xp = listOf(0 to 0, 365 to 36_500, 730 to 73_000)
        assertEquals(365 to false, unlockDay(xp, 30_000))
        assertEquals(730 to false, unlockDay(xp, 73_000))
        // 100 XP a day over the last year: 27 000 more XP = 270 days after day 730.
        assertEquals(1000 to true, unlockDay(xp, 100_000))
        assertEquals("past the horizon", null, unlockDay(xp, 10_000_000))
        assertEquals("no growth, no unlock", null, unlockDay(listOf(0 to 500, 400 to 500), 1_000))
    }

    @Test fun bonus_appliesOnlyFromTheOptInDay() {
        val xp = listOf(0 to 0, 100 to 10_000, 200 to 20_000)
        assertEquals(Rpg.levelFor(20_000), levelWithBonus(xp, 200, 200, 0.10))
        assertEquals(Rpg.levelFor(10_000 + 11_000), levelWithBonus(xp, 100, 200, 0.10))
    }

    @Test fun thresholdSets_areStrictlyRising() {
        for (s in listOf(levelGates, roundXp)) assertTrue(s.id, s.xp.zipWithNext().all { (a, b) -> b > a })
    }

    @Test fun shortRun_recordsAWeeklyXpCurve_withACleanLedger() {
        val days = 70
        val r = EconomySim.run(EconomySim.ordinary.copy(days = days), 1, Config(checkpoints = weekly(days)))
        assertEquals(0, r.ledgerFailures); assertEquals(0, r.duplicatePaid); assertEquals(0, r.lostItems)
        val s = series(r)
        assertEquals(weekly(days).distinct().size, s.size)
        assertTrue("XP grows", s.last().second > s.first().second)
    }

    // ------------------------------------------------------------------ the report (HOBBIES_SIM_611=1)

    @Test fun prestige_writesTheReport() {
        if (System.getenv("HOBBIES_SIM_611") != "1") return
        val n = System.getenv("HOBBIES_SIM_RUNS")?.toIntOrNull() ?: 3
        val yrs = System.getenv("HOBBIES_SIM_YEARS")?.toIntOrNull() ?: 5
        // The engine's cost per day grows with the history, so the busiest profiles get fewer years (their later
        // ranks are extrapolated at their own last-year rate). Runs go in parallel; each run is independent.
        val profiles: List<Profile> = listOf(EconomySim.ordinary to yrs, EconomySim.ownerMix to minOf(yrs, 3),
            EconomySim.busy to yrs, EconomySim.high to minOf(yrs, 2), EconomySim.longGames to yrs,
            EconomySim.fastAudio to yrs, EconomySim.missed to yrs).map { (p, y) -> p.copy(days = y * 365) }
        val t0 = System.currentTimeMillis()
        val out = File("build/sim").apply { mkdirs() }
        val log = File(out, "P6-11_progress.log").apply { writeText("") }
        val threads = System.getenv("HOBBIES_SIM_THREADS")?.toIntOrNull() ?: 3
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        val jobs = profiles.flatMap { p -> EconomySim.seeds(n).map { s ->
            p to pool.submit<Run> {
                EconomySim.run(p, s, Config(checkpoints = weekly(p.days))).also {
                    synchronized(log) { log.appendText("${p.id} seed $s done after ${(System.currentTimeMillis() - t0) / 1000} s\n") }
                }
            }
        } }
        val runs = LinkedHashMap<Profile, List<Run>>()
        try { for (p in profiles) runs[p] = jobs.filter { it.first === p }.map { it.second.get() } } finally { pool.shutdownNow() }

        // Time-paced set T: the ordinary player's median lifetime XP after years 1, 2, 3 (simulated) and 5, 8
        // (simulated if the run is that long, else extrapolated), rounded down to 5 000.
        val ord = runs.entries.first { it.key.id == "ordinary" }.value
        fun xpAtYear(y: Int): Int = med(ord.map { r ->
            val s = series(r); val d = y * 365
            s.lastOrNull { it.first <= d && d <= s.last().first }?.second ?: run {
                val from = s.lastOrNull { it.first <= s.last().first - 365 } ?: s.first()
                val rate = (s.last().second - from.second).toDouble() / (s.last().first - from.first)
                (s.last().second + rate * (d - s.last().first)).toInt()
            }
        }) / 5_000 * 5_000
        val timePaced = Ranks("T", "time-paced (ordinary player: ranks at about years 1, 2, 3, 5, 8)", listOf(1, 2, 3, 5, 8).map(::xpAtYear))
        val sets = listOf(levelGates, roundXp, timePaced)

        val sb = StringBuilder()
        fun line(s: String = "") { sb.append(s).append('\n') }
        val all = runs.values.flatten()
        line("# P6-11s: prestige and endgame simulation (numbers for owner card D269)")
        line()
        line("Generated by `app/src/test/java/com/hobbies/tracker/rpg/sim/P611PrestigeSimTest.kt` on top of the P4-14a simulator")
        line("(`EconomySim`: the phone's real reward code, made-up histories only, Adventure difficulty, \"homes first\" spending).")
        line("**$n seeds per profile, up to $yrs simulated years** (busiest profiles fewer, see §2), weekly checkpoints. Lifetime XP = the hero's XP as the Hero screen")
        line("shows it (hobby XP; prayer and gym XP live on the Hero screen only and are **not** included, D161/D162).")
        line("Cells are lowest / median / highest run unless said otherwise. \"≈\" = extrapolated past the simulated years at")
        line("the XP rate of the last simulated year (habits held steady); \"never\" = not within $HORIZON_YEARS years.")
        line("Runtime ${(System.currentTimeMillis() - t0) / 1000} s. Re-running gives the same numbers.")
        line()
        line("## 1. Integrity (must be zero)")
        line()
        line("| Ledger checks | Rounds with a ledger problem | Reward ids paid twice | Earned items lost |")
        line("|---|---|---|---|")
        line("| ${all.sumOf { it.ledgerChecks }} | ${all.sumOf { it.ledgerFailures }} | ${all.sumOf { it.duplicatePaid }} | ${all.sumOf { it.lostItems }} |")
        line()
        line("## 2. Level and lifetime XP per year")
        line()
        val ys = (1..yrs).toList()
        fun simYears(p: Profile) = p.days / 365
        line("| Profile | " + ys.joinToString(" | ") { "Level y$it" } + " | Years simulated | XP at the end | XP per year (last year) |")
        line("|---|" + ys.joinToString("") { "---|" } + "---|---|---|")
        for ((p, rs) in runs) {
            val lv = ys.map { y -> if (y > simYears(p)) "–" else spread(rs.map { r -> Rpg.levelFor(series(r).last { it.first <= y * 365 }.second) }) }
            val end = spread(rs.map { series(it).last().second })
            val rate = med(rs.map { r -> val s = series(r); s.last().second - (s.lastOrNull { it.first <= s.last().first - 365 } ?: s.first()).second })
            line("| ${p.id} | " + lv.joinToString(" | ") + " | ${simYears(p)} | $end | $rate |")
        }
        line()
        line("## 3. How slow levels get (at the end of each profile's run, median run)")
        line()
        line("The curve `xpFor(level) = 50·(level−1)·level` has no maximum level: the next level costs 100 × level XP, so at a")
        line("steady pace each level takes a little longer than the one before. This is the gap an endgame fills.")
        line()
        line("| Profile | Level end | XP per day (last year) | Days for one level at this level | Levels in the last year |")
        line("|---|---|---|---|---|")
        for ((p, rs) in runs) {
            val r = rs.sortedBy { series(it).last().second }[rs.size / 2]
            val s = series(r); val end = s.last()
            val from = s.lastOrNull { it.first <= end.first - 365 } ?: s.first()
            val perDay = (end.second - from.second).toDouble() / (end.first - from.first)
            val lvl = Rpg.levelFor(end.second)
            // A whole level at this level costs xpFor(lvl + 1) − xpFor(lvl) = 100 × lvl XP.
            val next = if (perDay > 0) f1((Rpg.xpFor(lvl + 1) - Rpg.xpFor(lvl)) / perDay) else "–"
            line("| ${p.id} | $lvl | ${f1(perDay)} | $next | ${lvl - Rpg.levelFor(from.second)} |")
        }
        line()
        line("## 4. When everything in today's shop is done (median day; homes 9, weapon 9, armor 9, all perks)")
        line()
        line("After this day gold keeps coming but only sticker packs are left to buy: the second gap an endgame fills.")
        line()
        line("| Profile | Home 9 | Weapon 9 | Armor 9 | All perks | All done | Gold earned after all done (median) | Stickers owned / total (end) |")
        line("|---|---|---|---|---|---|---|---|")
        fun dayCell(xs: List<Int>): String { val ok = xs.filter { it >= 0 }; return if (ok.size * 2 <= xs.size) "not in run" else years(med(xs.map { if (it < 0) Int.MAX_VALUE else it })) + " y" }
        for ((p, rs) in runs) {
            val done = rs.map { r -> listOf(r.homeDay[9], r.weaponDay[9], r.armorDay[9], r.allPerksDay).let { if (it.any { d -> d < 0 }) -1 else it.max() } }
            val idleGold = rs.zip(done).filter { it.second >= 0 }.map { (r, d) ->
                val g = r.goldAt.entries.sortedBy { it.key }
                (g.last().value - (g.firstOrNull { it.key >= d }?.value ?: g.last().value))
            }
            line("| ${p.id} | ${dayCell(rs.map { it.homeDay[9] })} | ${dayCell(rs.map { it.weaponDay[9] })} | ${dayCell(rs.map { it.armorDay[9] })} | " +
                "${dayCell(rs.map { it.allPerksDay })} | ${dayCell(done)} | ${if (idleGold.isEmpty()) "–" else med(idleGold).toString()} | " +
                "${med(rs.map { it.stickersDistinct })} / ${rs.first().stickersTotal} |")
        }
        line()
        line("## 5. When each rank would unlock (median over seeds)")
        line()
        for (s in sets) {
            line("### Set ${s.id}: ${s.label}")
            line()
            line("Thresholds (lifetime XP): " + s.xp.mapIndexed { i, x -> "★${i + 1} ${x} (level ${Rpg.levelFor(x)})" }.joinToString(", ") + ".")
            line()
            line("| Profile | ★1 | ★2 | ★3 | ★4 | ★5 |")
            line("|---|---|---|---|---|---|")
            for ((p, rs) in runs) line("| ${p.id} | " + s.xp.joinToString(" | ") { cell(rs, it) } + " |")
            line()
        }
        line("## 6. Option C only: what a capped XP bonus would do (set T, bonus from ★1 opt-in, never stacked)")
        line()
        line("Level at the end of the run without and with a bonus applied only to XP earned after the ★1 opt-in day (rule 5).")
        line("Gold, quests and loot are not re-simulated here (the bonus would touch XP only).")
        line()
        line("| Profile | ★1 day | Level at end (no bonus) | +5 % | +10 % |")
        line("|---|---|---|---|---|")
        for ((p, rs) in runs) {
            val r = rs.sortedBy { series(it).last().second }[rs.size / 2]
            val s = series(r)
            val d1 = unlockDay(s, timePaced.xp[0])
            if (d1 == null || d1.second) { line("| ${p.id} | not in run | ${Rpg.levelFor(s.last().second)} | – | – |"); continue }
            line("| ${p.id} | ${years(d1.first)} y | ${levelWithBonus(s, p.days, p.days, 0.0)} | ${levelWithBonus(s, d1.first, p.days, 0.05)} | ${levelWithBonus(s, d1.first, p.days, 0.10)} |")
        }
        line()
        line("## 7. Option B only: what the optional display projection would show (set T, ordinary median run)")
        line()
        line("\"Level of this ascent\" = the level the XP earned since the last rank threshold would give on its own. The real")
        line("level and stored data never change; switching the projection off shows the plain level.")
        line()
        line("| Year | Real level | Rank | Level of this ascent |")
        line("|---|---|---|---|")
        run {
            val r = ord.sortedBy { series(it).last().second }[ord.size / 2]
            val s = series(r)
            for (y in ys) {
                val xp = s.last { it.first <= y * 365 }.second
                val rank = timePaced.xp.count { xp >= it }
                val base = if (rank == 0) 0 else timePaced.xp[rank - 1]
                line("| $y | ${Rpg.levelFor(xp)} | ${if (rank == 0) "–" else "★$rank"} | ${Rpg.levelFor(xp - base)} |")
            }
        }
        line()
        File(out, "P6-11_simulation.md").writeText(sb.toString())
        log.appendText("report written after ${(System.currentTimeMillis() - t0) / 1000} s\n")
        assertEquals("ledger problems", 0, all.sumOf { it.ledgerFailures })
        assertEquals("paid twice", 0, all.sumOf { it.duplicatePaid })
        assertEquals("lost", 0, all.sumOf { it.lostItems })
    }
}

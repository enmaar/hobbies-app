package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.Rarity.COMMON
import com.hobbies.tracker.rpg.Rarity.DEITY
import com.hobbies.tracker.rpg.Rarity.EPIC
import com.hobbies.tracker.rpg.Rarity.LEGENDARY
import com.hobbies.tracker.rpg.Rarity.RARE
import com.hobbies.tracker.rpg.Rarity.VERY_RARE
import com.hobbies.tracker.rpg.StickerSet
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.sim.EconomySim.Config
import com.hobbies.tracker.rpg.sim.EconomySim.Craft
import com.hobbies.tracker.rpg.sim.EconomySim.Protect
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * P5-14 sim (paper + tool, D229/D230, B36-T03): candidate crafting costs, duplicate protection and the near-complete
 * fallback, run through the app's REAL reward code on the P4-14a histories ([EconomySim]). Crafting is modelled as the
 * design says (gold + spare copies, last copy kept, no gold back, one SPEND ledger entry) so the ledger audit still
 * checks every write. Test code only; the app is unchanged. Small checks always; the full tables with HOBBIES_SIM=1
 * (app/build/sim/P5-14_simulation.md, HOBBIES_SIM_RUNS seeds per profile, default 4).
 */
class P514CraftSimTest {
    companion object {
        @BeforeClass @JvmStatic fun stickers() {
            val root = File("src/main/assets/stickers")
            val found = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { d ->
                File(d, "stickers.json").takeIf { it.exists() }?.let { Stickers.parse(it.readText(), "stickers/${d.name}") }
            }.filter { it.second.isNotEmpty() }.toMap()
            Stickers.apply(found)
        }
        @AfterClass @JvmStatic fun back() { Stickers.apply(emptyMap()) }

        private fun r(c: Int, ra: Int, v: Int, e: Int, l: Int, d: Int) = mapOf(COMMON to c, RARE to ra, VERY_RARE to v, EPIC to e, LEGENDARY to l, DEITY to d)
        val cheap = Craft("cheap", r(30, 90, 250, 600, 1500, 3000), r(1, 1, 1, 1, 1, 1))
        val mid = Craft("mid", r(60, 180, 500, 1200, 3000, 6000), r(2, 2, 2, 1, 1, 1))
        val strict = Craft("strict", r(120, 360, 1000, 2400, 6000, 12000), r(3, 3, 3, 2, 2, 2))
        val midNear = mid.copy(id = "mid+near", nearMissing = 3, nearFactor = 0.5)
        val midNoTop = mid.copy(id = "mid, no Legendary/Deity", craftable = setOf(COMMON, RARE, VERY_RARE, EPIC))
        val pity5 = Protect("pity 5", 5)
        val always = Protect("always", 0)

        /** The variants of the report, in order. Today = packs still sold, nothing else. */
        val variants: List<Pair<String, Config>> = listOf(
            "today (packs)" to Config(),
            "packs retired, nothing else" to Config(packs = false),
            "craft cheap" to Config(packs = false, craft = cheap),
            "craft mid" to Config(packs = false, craft = mid),
            "craft strict" to Config(packs = false, craft = strict),
            "craft mid + pity 5" to Config(packs = false, craft = mid, protect = pity5),
            "craft mid + pity 5 + near-complete ½" to Config(packs = false, craft = midNear, protect = pity5),
            "craft mid, Legendary/Deity not craftable, pity 5" to Config(packs = false, craft = midNoTop, protect = pity5),
            "no craft, protect every duplicate (reference)" to Config(packs = false, protect = always),
        )

        /** Milestone rarity candidates (P5-11 numbers card). Deity stays reserved for achievements in both. */
        val ruleA = mapOf("q25" to COMMON, "q50" to RARE, "q75" to VERY_RARE, "season" to RARE, "finish" to EPIC)
        val ruleB = mapOf("q25" to RARE, "q50" to RARE, "q75" to VERY_RARE, "season" to VERY_RARE, "finish" to EPIC, "finish-long" to LEGENDARY)
    }

    private fun short(p: EconomySim.Profile, days: Int) = p.copy(days = days)

    @Test fun crafting_keepsTheLedgerExact_neverTakesTheLastCopy_givesNoGoldBack() {
        // The rules that move cards (one run each, short: the full matrix with HOBBIES_SIM=1 checks the same on every run).
        val moving = variants.filter { (n, _) -> n.startsWith("craft mid") || n.startsWith("no craft") }
        for ((name, cfg) in moving) for (p in listOf(EconomySim.high)) {
            val r = EconomySim.run(short(p, 100), 1, cfg)
            assertEquals("$name/${p.id} ledger ${r.problems}", 0, r.ledgerFailures)
            assertEquals("$name/${p.id} paid twice", 0, r.duplicatePaid)
            assertEquals("$name/${p.id} lost ${r.problems}", 0, r.lostItems)
            assertEquals("$name/${p.id} last copy", 0, r.lastCopyTaken)
            assertEquals("$name/${p.id} refund", 0L, r.craftRefund)
            assertTrue("$name/${p.id} every count >= 1", r.finalState!!.stickers.values.all { it >= 1 })
        }
        // The high-volume player really crafts under the mid rule (the test is not vacuous).
        val h = EconomySim.run(short(EconomySim.high, 100), 1, Config(packs = false, craft = mid))
        assertTrue("crafted ${h.crafted.toList()}", h.crafted.sum() > 0)
        assertTrue(h.craftGold > 0 && h.sparesUsed > 0)
    }

    @Test fun protection_keepsRarityAndOdds_andIsReproducible() {
        val a = EconomySim.run(short(EconomySim.high, 100), 2, Config(packs = false, protect = pity5))
        val b = EconomySim.run(short(EconomySim.high, 100), 2, Config(packs = false, protect = pity5))
        assertEquals(a.fingerprint, b.fingerprint)
        assertEquals(a.protectedDrops, b.protectedDrops)
        // Same history, same reward events: protection only changes WHICH card of a rarity, so per-rarity gains match.
        val none = EconomySim.run(short(EconomySim.high, 100), 2, Config(packs = false))
        fun gains(r: EconomySim.Run) = r.finalState!!.ledger.entries.filter { it.cls != "spend" }.flatMap { e -> e.d.stickers.map { (id, n) -> Stickers.byId[id]!!.rarity to n } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
        assertEquals(gains(none), gains(a))
        assertTrue(a.protectedDrops > 0)
        assertTrue(a.finalState!!.stickers.size >= none.finalState!!.stickers.size)
    }

    @Test fun milestones_areCounted() {
        val r = EconomySim.run(short(EconomySim.ordinary, 120), 1)
        assertTrue(r.milestones.toString(), (r.milestones["q25"] ?: 0) > 0 && r.milestones.keys.any { it.startsWith("finish:") })
    }

    @Test fun fullTables_writeTheReport() {
        if (System.getenv("HOBBIES_SIM") != "1") return
        val runs = System.getenv("HOBBIES_SIM_RUNS")?.toIntOrNull() ?: 4
        val commit = System.getenv("HOBBIES_SIM_COMMIT") ?: "local"
        val dir = File("build/sim").also { it.mkdirs() }
        val text = Report(runs, commit).build()
        File(dir, "P5-14_simulation.md").writeText(text)
        println(text)
    }

    /** The tables (cells p10 / median / p90 over the seeds). */
    class Report(private val runs: Int, private val commit: String) {
        private val sb = StringBuilder()
        private fun line(s: String = "") { sb.append(s).append('\n') }
        private fun f0(d: Double) = String.format(Locale.ROOT, "%.0f", d)
        private fun q(xs: List<Double>, p: Double): Double {
            if (xs.isEmpty()) return Double.NaN
            val s = xs.sorted(); val i = p * (s.size - 1); val lo = i.toInt(); val hi = minOf(lo + 1, s.size - 1)
            return s[lo] + (s[hi] - s[lo]) * (i - lo)
        }
        private fun dist(xs: List<Double>) = if (xs.isEmpty()) "–" else "${f0(q(xs, 0.1))} / ${f0(q(xs, 0.5))} / ${f0(q(xs, 0.9))}"
        private fun med(xs: List<Double>) = if (xs.isEmpty()) "–" else f0(q(xs, 0.5))
        private fun dayOr(rs: List<EconomySim.Run>, f: (EconomySim.Run) -> Int?): String {
            val got = rs.mapNotNull(f)
            return if (got.isEmpty()) "never" else "${med(got.map { it.toDouble() })} (${got.size}/${rs.size})"
        }

        private var checks = 0L; private var bad = 0L
        private fun runAll(p: EconomySim.Profile, cfg: Config, n: Int): List<EconomySim.Run> {
            val seeds = EconomySim.seeds(n)
            val out = if (EconomySim.Special.ZONE_TRIP in p.specials) seeds.map { EconomySim.run(p, it, cfg) } else {
                val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(1, 8))
                try { pool.invokeAll(seeds.map { s -> java.util.concurrent.Callable { EconomySim.run(p, s, cfg) } }).map { it.get() } } finally { pool.shutdown() }
            }
            out.forEach { r -> checks += r.ledgerChecks; bad += r.ledgerFailures + r.duplicatePaid + r.lostItems + r.lastCopyTaken + r.craftRefund }
            return out
        }

        fun build(): String {
            val total = Stickers.all.size
            val byR = Rarity.entries.associateWith { Stickers.ofRarity(it).size }
            val profiles = listOf(EconomySim.ordinary, EconomySim.ownerMix, EconomySim.busy, EconomySim.high, EconomySim.longGames, EconomySim.ongoing, EconomySim.fastAudio)
            val res = LinkedHashMap<Pair<String, String>, List<EconomySim.Run>>()
            for (p in profiles) for ((name, cfg) in variants) res[p.id to name] = runAll(p, cfg, runs)
            val three = EconomySim.threeYears
            val threeVariants = variants.filter { it.first in setOf("today (packs)", "packs retired, nothing else", "craft mid", "craft mid + pity 5 + near-complete ½") }
            for ((name, cfg) in threeVariants) res[three.id to name] = runAll(three, cfg, 1)

            line("# P5-14 sim: crafting, duplicate protection and milestone-card numbers")
            line()
            line("Generated by `app/src/test/java/com/hobbies/tracker/rpg/sim/P514CraftSimTest.kt` on the P4-14a histories (`EconomySim`, the app's real")
            line("reward code, synthetic players only). Commit `$commit`. **n = $runs seeds per profile** (three-year profile n = 1). Spending: homes first,")
            line("then the variant's extras (packs today; otherwise crafting the cheapest missing card it can pay for, keeping ${EconomySim.CRAFT_RESERVE} gold back).")
            line("Cells are p10 / median / p90 over the seeds. Re-running the same commit gives the same numbers. Catalog: $total cards (" +
                Rarity.entries.joinToString(", ") { "${byR[it]} ${it.label}" } + "), sets " + StickerSet.entries.joinToString(", ") { "${it.short} ${Stickers.inSet(it).size}" } + ".")
            line()
            line("## 1. Integrity (must be zero)")
            line()
            line("Every write checked as in P4-14a (ledger vs balances, reward paid twice, earned item lost), plus: a craft that took the last copy of a")
            line("card or gave gold back. Spare copies used by a craft are booked as a spend, not as a loss.")
            line()
            line("| Checks | Problems |")
            line("|---|---|")
            line("| $checks | $bad |")
            line()
            line("## 2. Distinct cards owned (of $total)")
            line()
            line("| Profile | Variant | Day 90 | Day 180 | Day 365 | Day 1095 | Sets complete at end | First full set (day; runs) | All 3 sets (day; runs) |")
            line("|---|---|---|---|---|---|---|---|---|")
            for ((k, rs) in res) {
                val (pid, name) = k
                line("| $pid | $name | ${dist(rs.mapNotNull { it.distinctAt[90]?.toDouble() })} | ${dist(rs.mapNotNull { it.distinctAt[180]?.toDouble() })} | ${dist(rs.mapNotNull { it.distinctAt[365]?.toDouble() })} | " +
                    "${dist(rs.mapNotNull { it.distinctAt[1095]?.toDouble() })} | ${dist(rs.map { it.setDay.size.toDouble() })} | ${dayOr(rs) { it.setDay.values.minOrNull() }} | " +
                    "${dayOr(rs) { if (it.setDay.size == StickerSet.entries.size) it.setDay.values.max() else null }} |")
            }
            line()
            line("## 3. What crafting and protection cost (end of run)")
            line()
            line("| Profile | Variant | Crafted (C/R/VR/E/L/D, median) | Craft gold | Spares used | Protected drops | Earned duplicates | Gold left at end | Home at end |")
            line("|---|---|---|---|---|---|---|---|---|")
            for ((k, rs) in res) {
                val (pid, name) = k
                val crafted = Rarity.entries.joinToString("/") { r -> med(rs.map { it.crafted[r.ordinal].toDouble() }) }
                line("| $pid | $name | $crafted | ${dist(rs.map { it.craftGold.toDouble() })} | ${dist(rs.map { it.sparesUsed.toDouble() })} | " +
                    "${dist(rs.map { it.protectedDrops.toDouble() })} | ${dist(rs.map { it.earnedDuplicates.toDouble() })} | ${dist(rs.map { it.finalGold.toDouble() })} | ${dist(rs.map { it.finalHome.toDouble() })} |")
            }
            line()
            line("## 4. Missing cards per rarity at day 365 (median; variant → C/R/VR/E/L/D of ${Rarity.entries.joinToString("/") { "${byR[it]}" }})")
            line()
            line("| Profile | " + variants.joinToString(" | ") { it.first } + " |")
            line("|---|" + variants.joinToString("") { "---|" })
            for (p in profiles) {
                line("| ${p.id} | " + variants.joinToString(" | ") { (name, _) ->
                    val rs = res[p.id to name]!!
                    Rarity.entries.joinToString("/") { r -> med(rs.map { (byR[r]!! - it.ownedByRarity[r.ordinal]).toDouble() }) }
                } + " |")
            }
            line()
            line("## 5. Milestone card entitlements per year (P5-11 kinds; same history for every variant)")
            line()
            line("Crossings the P5-11 rules would turn into cards (25/50/75 %, season end, true finish; volume and arc ends are not in the sim's")
            line("histories, so real numbers are a bit higher for manga/anime). Rule A: q25 Common, q50 Rare, q75 Very rare, season Rare, finish Epic.")
            line("Rule B: q25/q50 Rare, q75 Very rare, season Very rare, finish Epic, finish of a Deck/big-screen game Legendary. Deity never (achievements only).")
            line()
            line("| Profile | q25 | q50 | q75 | Season ends | Finishes | Rule A cards (C/R/VR/E/L) | Rule B cards (C/R/VR/E/L) |")
            line("|---|---|---|---|---|---|---|---|")
            for (p in profiles) {
                val rs = res[p.id to "today (packs)"]!!
                fun m(r: EconomySim.Run, k: String) = (r.milestones[k] ?: 0).toDouble()
                fun fin(r: EconomySim.Run) = r.milestones.filterKeys { it.startsWith("finish:") }.values.sum().toDouble()
                fun longFin(r: EconomySim.Run) = (r.milestones["finish:GAME"] ?: 0).toDouble()
                fun cards(r: EconomySim.Run, rule: Map<String, Rarity>): DoubleArray {
                    val a = DoubleArray(5)
                    for (k in listOf("q25", "q50", "q75", "season")) rule[k]?.let { a[it.ordinal] += m(r, k) }
                    val lf = if ("finish-long" in rule) longFin(r) else 0.0
                    a[rule.getValue("finish").ordinal] += fin(r) - lf
                    rule["finish-long"]?.let { a[it.ordinal] += lf }
                    return a
                }
                fun ruleCell(rule: Map<String, Rarity>) = (0 until 5).joinToString("/") { i -> med(rs.map { cards(it, rule)[i] }) }
                line("| ${p.id} | ${dist(rs.map { m(it, "q25") })} | ${dist(rs.map { m(it, "q50") })} | ${dist(rs.map { m(it, "q75") })} | ${dist(rs.map { m(it, "season") })} | ${dist(rs.map { fin(it) })} | ${ruleCell(ruleA)} | ${ruleCell(ruleB)} |")
            }
            line()
            line("Candidate cost tables (gold + spare copies of the same rarity, C/R/VR/E/L/D):")
            for (c in listOf(cheap, mid, strict)) line("- **${c.id}:** gold " + Rarity.entries.joinToString("/") { "${c.gold[it]}" } + "; spares " + Rarity.entries.joinToString("/") { "${c.spares[it]}" })
            line("- **near-complete ½:** a set with 3 or fewer cards missing costs half the gold. **pity 5:** after 5 duplicates of one rarity in a row, the next duplicate of that rarity is a missing card of the same rarity.")
            line("- Today's pack: ${com.hobbies.tracker.rpg.Gear.PACK_COST} gold for 3 random cards (70 % Common, 25 % Rare, 5 % Very rare); duplicate refunds " + Rarity.entries.joinToString("/") { "${it.refund}" } + ".")
            return sb.toString()
        }
    }
}

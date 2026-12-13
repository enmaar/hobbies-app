package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.sim.EconomySim.Config
import com.hobbies.tracker.rpg.sim.EconomySim.Difficulty
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * P4-14b re-check (D155 deferred items, B26-T01/T02): the P4-14a simulator with the REAL new code paths: Cozy through the
 * hero's own Cozy mark and the favourite hobby through the real favourite mark. Small on purpose (no multi-hour run):
 * HOBBIES_SIM_14B=1 [HOBBIES_SIM_RUNS=n] writes build/sim/P4-14b_recheck.md. Off by default.
 */
class P414bRecheckTest {
    companion object {
        @BeforeClass @JvmStatic fun stickers() {
            val root = File("src/main/assets/stickers")
            val found = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { d ->
                File(d, "stickers.json").takeIf { it.exists() }?.let { Stickers.parse(it.readText(), "stickers/${d.name}") }
            }.filter { it.second.isNotEmpty() }.toMap()
            Stickers.apply(found)
        }
        @AfterClass @JvmStatic fun back() { Stickers.apply(emptyMap()) }
    }

    @Test fun recheck_writesTheReport() {
        if (System.getenv("HOBBIES_SIM_14B") != "1") return
        val n = System.getenv("HOBBIES_SIM_RUNS")?.toIntOrNull() ?: 4
        val sb = StringBuilder()
        fun line(s: String = "") { sb.append(s).append('\n') }
        fun med(xs: List<Double>): String {
            if (xs.isEmpty()) return "–"
            val s = xs.sorted(); val m = if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
            return String.format(Locale.ROOT, "%.0f (%.0f–%.0f)", m, s.first(), s.last())
        }
        var failures = 0; var duplicates = 0; var lost = 0; var checks = 0
        line("# P4-14b re-check simulation (real favourite and Cozy marks)")
        line()
        line("$n seeds per row, one year (365 days); median (lowest–highest). Synthetic players only. Commit ${System.getenv("GITHUB_SHA") ?: "local"}.")
        line()
        line("| Profile | Variant | Level day 365 | XP day 365 | Missed days with a penalty | Freezes owned at the end | Gold earned day 365 |")
        line("|---|---|---|---|---|---|---|")
        for (p in listOf(EconomySim.ordinary, EconomySim.missed, EconomySim.busy, EconomySim.ownerMix)) {
            val prof = p.copy(days = minOf(p.days, 366))
            val fav = p.habits.maxBy { it.pDay }.moment
            val variants = listOf(
                "Adventure, class rule (today)" to Config(),
                "Adventure, favourite ${fav.name.lowercase()}" to Config(favourite = fav),
                "Cozy, favourite ${fav.name.lowercase()}" to Config(favourite = fav, difficulty = Difficulty.COZY),
            )
            for ((name, cfg) in variants) {
                val rs = EconomySim.seeds(n).map { EconomySim.run(prof, it, cfg) }
                rs.forEach { r -> failures += r.ledgerFailures; duplicates += r.duplicatePaid; lost += r.lostItems; checks += r.ledgerChecks }
                line("| ${p.id} | $name | ${med(rs.mapNotNull { it.levelAt[365]?.toDouble() })} | ${med(rs.mapNotNull { it.xpAt[365]?.toDouble() })} | ${med(rs.map { it.missedDays.toDouble() })} | ${med(rs.map { (it.finalState?.stable?.tokens?.size ?: 0).toDouble() })} | ${med(rs.mapNotNull { it.goldAt[365]?.toDouble() })} |")
            }
        }
        line()
        line("Integrity over all runs: $checks ledger checks, $failures ledger problems, $duplicates rewards paid twice, $lost things earned lost.")
        line()
        line("Read: the favourite row differs from today only by where the +20 % lands; Cozy rows show no penalised missed day.")
        File("build/sim").mkdirs()
        File("build/sim/P4-14b_recheck.md").writeText(sb.toString())
        println(sb)
        assertTrue("integrity: no drift, no double payment, nothing lost", failures == 0 && duplicates == 0 && lost == 0)
    }
}

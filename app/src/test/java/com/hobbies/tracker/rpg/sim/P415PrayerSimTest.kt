package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.sim.EconomySim.Config
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.random.Random

/**
 * P4-15 (D161, option R "shown together, saved apart"): what private XP per salat does to the level the Hero SCREEN shows
 * (hobby XP from the real P4-14a simulator + private XP; nothing saved or synced changes). Synthetic players only, generic
 * schedule of 4 tracked slots a day. Small on purpose: HOBBIES_SIM_15=1 [HOBBIES_SIM_RUNS=n] writes build/sim/P4-15_prayer.md.
 */
class P415PrayerSimTest {
    companion object {
        @BeforeClass @JvmStatic fun stickers() {
            val root = File("src/main/assets/stickers")
            val found = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { d ->
                File(d, "stickers.json").takeIf { it.exists() }?.let { Stickers.parse(it.readText(), "stickers/${d.name}") }
            }.filter { it.second.isNotEmpty() }.toMap()
            Stickers.apply(found)
        }
        @AfterClass @JvmStatic fun back() { Stickers.apply(emptyMap()) }
        const val SLOTS = 4
    }

    /** Slots marked per day for a pattern (seeded): "all" every slot every day, "most" each slot 80 %, "some" each 50 %. */
    private fun marksUpTo(day: Int, p: Double, seed: Long): Int {
        val r = Random(seed * 7919 + 15)
        var n = 0
        repeat(day) { repeat(SLOTS) { if (r.nextDouble() < p) n++ } }
        return n
    }

    @Test fun prayer_writesTheReport() {
        if (System.getenv("HOBBIES_SIM_15") != "1") return
        val n = System.getenv("HOBBIES_SIM_RUNS")?.toIntOrNull() ?: 2
        val days = listOf(30, 90, 180, 365)
        val rates = listOf(3, 5, 8)
        val patterns = listOf("every salat" to 1.0, "most (80 %)" to 0.8, "about half" to 0.5)
        val sb = StringBuilder()
        fun line(s: String = "") { sb.append(s).append('\n') }
        line("# P4-15 prayer XP simulation (option R: shown on the Hero screen only)")
        line()
        line("$n seeds per profile, one year. Hobby XP from the real reward code (P4-14a simulator, Adventure, class rule);")
        line("private XP = rate x salats marked (4 tracked a day). Cells: Hero-screen level hobby only -> with prayer XP")
        line("(median over seeds). Synthetic players only. Gold, armor, skill points and the online hero never change (D161).")
        line()
        for (prof0 in listOf(EconomySim.busy, EconomySim.ordinary, EconomySim.ownerMix, EconomySim.high)) {
            val prof = prof0.copy(days = minOf(prof0.days, 366))
            val runs = EconomySim.seeds(n).map { EconomySim.run(prof, it, Config()) }
            line("## ${prof.id}: ${prof.label}")
            line()
            line("| Rate | Marked | " + days.joinToString(" | ") { "Level day $it" } + " | Prayer share of XP day 365 |")
            line("|---|---|" + days.joinToString("|") { "---" } + "|---|")
            for (rate in rates) for ((pName, p) in patterns) {
                val cells = days.map { d ->
                    val pairs = runs.mapIndexed { i, r ->
                        val hobby = r.xpAt[d] ?: 0
                        val priv = rate * marksUpTo(d, p, i + 1L)
                        Rpg.levelFor(hobby) to Rpg.levelFor(hobby + priv)
                    }.sortedBy { it.second }
                    val m = pairs[pairs.size / 2]
                    "${m.first} -> ${m.second}"
                }
                val share = runs.mapIndexed { i, r ->
                    val hobby = (r.xpAt[365] ?: 0).toDouble(); val priv = rate * marksUpTo(365, p, i + 1L).toDouble()
                    if (hobby + priv == 0.0) 0.0 else 100 * priv / (hobby + priv)
                }.sorted()[runs.size / 2]
                line("| $rate | $pName | " + cells.joinToString(" | ") + " | " + String.format(Locale.ROOT, "%.0f %%", share) + " |")
            }
            line()
        }
        line("Milestones (counted, never reset; 4 salats a day): 10 salats ~day 3, 100 ~day 25, 1000 ~day 250 when every salat is marked; about half: 1000 ~day 500.")
        File("build/sim").mkdirs()
        File("build/sim/P4-15_prayer.md").writeText(sb.toString())
        println(sb)
    }
}

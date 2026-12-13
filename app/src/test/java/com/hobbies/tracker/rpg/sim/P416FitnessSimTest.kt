package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.fitness.FitnessRules
import com.hobbies.tracker.fitness.SwitchAt
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.sim.EconomySim.Config
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlin.random.Random

/**
 * P4-16 (D162, option F): what private gym XP does to the level the Hero SCREEN shows. Gym XP comes from the REAL
 * [FitnessRules.evaluate] on made-up visit histories; hobby XP from the P4-14a simulator; prayer XP at the approved 8 XP
 * (most salats). Nothing saved or synced changes. Synthetic players only.
 * Off by default: HOBBIES_SIM_16=1 [HOBBIES_SIM_RUNS=n] writes build/sim/P4-16_fitness.md.
 */
class P416FitnessSimTest {
    companion object {
        @BeforeClass @JvmStatic fun stickers() {
            val root = File("src/main/assets/stickers")
            val found = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { d ->
                File(d, "stickers.json").takeIf { it.exists() }?.let { Stickers.parse(it.readText(), "stickers/${d.name}") }
            }.filter { it.second.isNotEmpty() }.toMap()
            Stickers.apply(found)
        }
        @AfterClass @JvmStatic fun back() { Stickers.apply(emptyMap()) }
        /** A Monday: day 0 of every gym history. */
        val START: LocalDate = LocalDate.of(2027, 1, 4)
    }

    /** A gym history: visits per week (by week index), rest weeks, weeks switched off. Visit days spread Mon/Wed/Fri/Sat. */
    data class Gym(val id: String, val label: String, val perWeek: (Int, Random) -> Int, val rest: Set<Int> = emptySet(), val off: Set<Int> = emptySet())

    val gyms = listOf(
        Gym("steady-2", "2 visits every week", { _, _ -> 2 }),
        Gym("steady-3", "3 visits every week", { _, _ -> 3 }),
        Gym("irregular", "Irregular: 0-3 a week (mostly 2)", { _, r -> r.nextDouble().let { if (it < 0.15) 0 else if (it < 0.35) 1 else if (it < 0.75) 2 else 3 } }),
        Gym("miss-6", "2 a week, one missed week every 6 weeks", { w, _ -> if (w % 6 == 5) 1 else 2 }),
        Gym("rest", "2 a week, 5 rest weeks (holidays, ill)", { w, _ -> if (w in setOf(10, 11, 30, 31, 45)) 0 else 2 }, rest = setOf(10, 11, 30, 31, 45)),
        Gym("break", "2 a week, 8 weeks switched off mid-year", { w, _ -> if (w in 22..29) 0 else 2 }, off = (22..29).toSet()),
    )

    private fun input(g: Gym, seed: Long, today: LocalDate): FitnessRules.Input {
        val r = Random(seed * 104729 + 16)
        val visits = HashSet<LocalDate>()
        val weeks = (java.time.temporal.ChronoUnit.DAYS.between(START, today) / 7).toInt()
        for (w in 0..weeks) {
            val n = g.perWeek(w, r).coerceIn(0, 4)
            listOf(0L, 2L, 4L, 5L).take(n).forEach { d -> START.plusDays(w * 7L + d).takeIf { !it.isAfter(today) }?.let(visits::add) }
        }
        val sw = ArrayList<SwitchAt>()
        sw += SwitchAt(START.toString(), true)
        if (g.off.isNotEmpty()) {
            sw += SwitchAt(START.plusDays(g.off.min() * 7L - 1).toString(), false)
            sw += SwitchAt(START.plusDays((g.off.max() + 1) * 7L).toString(), true)
        }
        return FitnessRules.Input(visits, g.rest.map { START.plusDays(it * 7L) }.toSet(), sw, START, today)
    }

    private fun gymXp(g: Gym, seed: Long, day: Int, rates: FitnessRules.Rates): Pair<Long, FitnessRules.Result> {
        val res = FitnessRules.evaluate(input(g, seed, START.plusDays(day.toLong() - 1)), rates)
        return res.holding.filterKeys(FitnessRules::paying).values.sum() to res
    }

    private fun prayerXp(day: Int, seed: Long): Long {
        val r = Random(seed * 7919 + 15)
        var n = 0L
        repeat(day) { repeat(4) { if (r.nextDouble() < 0.8) n++ } }
        return 8 * n
    }

    @Test fun fitness_writesTheReport() {
        if (System.getenv("HOBBIES_SIM_16") != "1") return
        val n = System.getenv("HOBBIES_SIM_RUNS")?.toIntOrNull() ?: 2
        val presets = listOf(
            "small" to FitnessRules.Rates(20, 25, 50),
            "medium" to FitnessRules.Rates(40, 25, 100),
            "large" to FitnessRules.Rates(60, 25, 150),
        )
        val sb = StringBuilder()
        fun line(s: String = "") { sb.append(s).append('\n') }
        line("# P4-16 gym XP simulation (option F: shown on the Hero screen only)")
        line()
        line("$n seeds per profile, one year. Gym XP from the real P4-16 rules (`FitnessRules.evaluate`); hobby XP from the")
        line("P4-14a simulator (Adventure); prayer XP at the approved 8 XP for most salats (80 % of 4 a day). Synthetic players")
        line("only. Gold, armor, skill points and the online hero never change (D162).")
        line()
        line("Presets: small = 20 XP a visit, +25 % training bonus (5), 3rd visit +50; medium = 40, +25 % (10), +100;")
        line("large = 60, +25 % (15), +150.")
        line()
        line("## 1. Gym XP in one year, and where it comes from (medium preset)")
        line()
        line("| Gym pattern | Visits | Weeks on target | Streak at the end | Gym XP (small / medium / large) | Training bonus share | 3rd-visit share | Strength stage day 365 |")
        line("|---|---|---|---|---|---|---|---|")
        for (g in gyms) {
            val med = gyms.indexOf(g).let { (1..n).map { s -> gymXp(g, s.toLong(), 365, presets[1].second) } }.sortedBy { it.first }[n / 2]
            val res = med.second
            val visits = res.holding.keys.count { it.endsWith(":visit") }
            val train = res.holding.filterKeys { it.endsWith(":train") }.values.sum()
            val b3 = res.holding.filterKeys { it.endsWith(":bonus3") }.values.sum()
            val xps = presets.map { (_, rt) -> (1..n).map { s -> gymXp(g, s.toLong(), 365, rt).first }.sorted()[n / 2] }
            val stage = FitnessRules.stage(emptyList(), res)
            line("| ${g.label} | $visits | ${res.finalMet} | ${res.streak} | ${xps.joinToString(" / ")} | " +
                pct(train, med.first) + " | " + pct(b3, med.first) + " | $stage |")
        }
        line()
        for (prof0 in listOf(EconomySim.ownerMix, EconomySim.busy)) {
            val prof = prof0.copy(days = minOf(prof0.days, 366))
            val runs = EconomySim.seeds(n).map { EconomySim.run(prof, it, Config()) }
            line("## 2. Hero-screen level: ${prof.label}")
            line()
            line("Cells: hobby only -> + prayer -> + prayer + gym (median over seeds).")
            line()
            line("| Gym pattern | Preset | Day 30 | Day 90 | Day 180 | Day 365 | Gym share of XP day 365 |")
            line("|---|---|---|---|---|---|---|")
            for (g in gyms.filter { it.id in setOf("steady-2", "steady-3", "irregular", "miss-6") }) for ((pn, rt) in presets) {
                val cells = listOf(30, 90, 180, 365).map { d ->
                    runs.mapIndexed { i, r ->
                        val hobby = r.xpAt[d] ?: 0
                        val pr = prayerXp(d, i + 1L).toInt()
                        val gy = gymXp(g, i + 1L, d, rt).first.toInt()
                        Triple(Rpg.levelFor(hobby), Rpg.levelFor(hobby + pr), Rpg.levelFor(hobby + pr + gy))
                    }.sortedBy { it.third }[runs.size / 2].let { "${it.first} -> ${it.second} -> ${it.third}" }
                }
                val share = runs.mapIndexed { i, r ->
                    val hobby = (r.xpAt[365] ?: 0).toDouble(); val pr = prayerXp(365, i + 1L).toDouble(); val gy = gymXp(g, i + 1L, 365, rt).first.toDouble()
                    100 * gy / (hobby + pr + gy)
                }.sorted()[runs.size / 2]
                line("| ${g.label} | $pn | " + cells.joinToString(" | ") + " | " + String.format(Locale.ROOT, "%.0f %%", share) + " |")
            }
            line()
        }
        line("## 3. Strength stages (4 / 12 / 26 / 52 / 104 final weeks on target)")
        line()
        line("| Gym pattern | Stage 1 | Stage 2 | Stage 3 | Stage 4 |")
        line("|---|---|---|---|---|")
        for (g in gyms) {
            val at = (1..4).map { st ->
                (1..730).firstOrNull { d -> FitnessRules.stage(emptyList(), gymXp(g, 1, d, presets[1].second).second) >= st }
                    ?.let { "week ${(it + 6) / 7}" } ?: "not in 2 years"
            }
            line("| ${g.label} | " + at.joinToString(" | ") + " |")
        }
        line()
        File("build/sim").mkdirs()
        File("build/sim/P4-16_fitness.md").writeText(sb.toString())
        println(sb)
    }

    private fun pct(a: Long, b: Long) = if (b == 0L) "0 %" else String.format(Locale.ROOT, "%.0f %%", 100.0 * a / b)
}

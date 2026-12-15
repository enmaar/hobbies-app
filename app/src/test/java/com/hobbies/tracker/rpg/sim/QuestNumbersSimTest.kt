package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.QuestBook
import com.hobbies.tracker.rpg.QuestSizes
import com.hobbies.tracker.rpg.QuestSizes.Params
import com.hobbies.tracker.rpg.QuestSizes.Tier
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P5-02b numbers follow-up: compares candidate quest/raid sizes (the app's real [QuestSizes]) on the P4-14a activity
 * histories ([EconomySim.plan]). Behaviour is drawn without knowing the quests, so completion is a floor (a real player
 * nudged by a quest does a bit more). Small check always; the full table with HOBBIES_SIM=1 (app/build/sim/numbers.md).
 */
class QuestNumbersSimTest {
    /** One +1 tap in the quest's unit (matches EconomySim.plus). */
    private fun unit(m: Moment, fast: Boolean) = when (m) {
        Moment.QUICK, Moment.BEDTIME -> 1.0
        Moment.CAR -> if (fast) 15.0 else 30.0
        Moment.DECK, Moment.BIG_SCREEN -> 60.0
        Moment.KOBO -> 5.0
    }
    private fun minutes(m: Moment, fast: Boolean) = when (m) {
        Moment.QUICK -> 6; Moment.BEDTIME -> 24; Moment.CAR -> if (fast) 15 else 30
        Moment.DECK, Moment.BIG_SCREEN -> 60; Moment.KOBO -> 20
    }

    private val today = Params(Tier(1.0, 1.0, 1.0, 25), Tier(1.0, 1.0, 1.0, 25), Tier(1.0, 1.0, 1.0, 25), 1.0, 360, 360)
    val gentle = Params(Tier(0.5, 0.34, 1.0, 20), Tier(1.0, 1.0, 2.0, 25), Tier(1.25, 1.25, 2.5, 35), 0.75, 180, 600)
    val middle = Params(Tier(0.5, 0.34, 1.0, 25), Tier(1.0, 1.0, 2.0, 30), Tier(1.25, 1.25, 2.5, 45), 0.75, 180, 600)
    val stretch = Params(Tier(0.67, 0.5, 1.0, 20), Tier(1.0, 1.0, 2.0, 25), Tier(1.5, 1.5, 3.0, 45), 0.9, 240, 720)

    data class Out(var days: Int = 0, val tried: IntArray = IntArray(3), val done: IntArray = IntArray(3),
                   var gold: Long = 0, var bonus: Int = 0, var slotDays: Int = 0, var raids: Int = 0, var raidWon: Int = 0,
                   var winGold: Long = 0, var comboGold: Long = 0, var twoDays: Int = 0)

    private val TIERS = listOf(QuestBook.ADVENTURE, QuestBook.EASY, QuestBook.EPIC)

    fun run(p: EconomySim.Profile, seed: Long, par: Params, fixed: Boolean): Out {
        val fast = EconomySim.Special.FAST_AUDIO in p.specials
        val plan = EconomySim.plan(p, seed)
        val amt = plan.map { d -> d.taps.groupBy { it.first }.mapValues { (m, l) -> l.sumOf { it.second } * unit(m, fast) } }
        val mins = plan.map { d -> d.taps.sumOf { (m, n) -> n * minutes(m, fast) } }
        val fav = p.habits.maxBy { it.pDay }.moment
        val moments = p.habits.map { it.moment }
        val o = Out()
        for (d in 28 until plan.size) {
            o.days++
            val order = (listOf(fav) + moments.filter { it != fav }.shuffled(java.util.Random(d * 7919L + 1))).take(3)
            var all = true
            order.forEachIndexed { i, m ->
                val tier = if (fixed) QuestBook.ADVENTURE else TIERS[i]
                val typ = if (fixed) null else QuestSizes.typical((d - 28 until d).map { amt[it][m] ?: 0.0 })
                val t = QuestSizes.target(m, tier, typ, par)
                val ti = if (fixed) 0 else i
                o.tried[ti]++
                if ((amt[d][m] ?: 0.0) >= t) { o.done[ti]++; o.gold += par.tier(tier).gold } else all = false
            }
            o.slotDays += order.size
            if (order.size >= 3 && all) { o.bonus++; o.gold += par.bonusGold }
            val n = amt[d].keys.size
            if (n > 0) o.winGold += 15
            if (n >= 2) o.comboGold += 15
            if (n >= 3) o.comboGold += 25
            if (n >= 2) o.twoDays++
            if (d % 7 == 0 && d + 7 <= plan.size) {
                val weeks = (1..4).map { k -> (d - 7 * k until d - 7 * k + 7).sumOf { mins[it] } }
                val target = if (fixed) 360 else QuestSizes.raidMinutes(weeks, par)
                val got = (d until d + 7).sumOf { mins[it] }
                val variety = (d until d + 7).flatMap { amt[it].keys }.toSet().size
                o.raids++
                if (got >= target && variety >= minOf(3, moments.size)) o.raidWon++
            }
        }
        return o
    }

    private fun pct(a: Int, b: Int) = if (b == 0) "-" else "${a * 100 / b} %"

    fun table(seeds: Int): String {
        val sb = StringBuilder("| Profile | Set | Adventure done | Easy done | Epic done | All-3 bonus days | Quest gold / week | Raid won |\n|---|---|---|---|---|---|---|---|\n")
        val sb2 = StringBuilder("| Profile | Days with 2+ hobbies | First-win gold / week | Combo gold / week |\n|---|---|---|---|\n")
        for (p in EconomySim.all.filter { it.id != "zone-trip" && it.id != "three-years" }) {
            for ((name, par, fixed) in listOf(Triple("today", today, true), Triple("A gentle", gentle, false), Triple("B middle", middle, false), Triple("C stretch", stretch, false))) {
                val rs = (1..seeds).map { run(p, it.toLong(), par, fixed) }
                fun s(f: (Out) -> Int) = rs.sumOf(f)
                val weeks = s { it.days } / 7.0
                sb.append("| ${p.id} | $name | ${pct(s { it.done[0] }, s { it.tried[0] })} | ${if (fixed) "-" else pct(s { it.done[1] }, s { it.tried[1] })} | ${if (fixed) "-" else pct(s { it.done[2] }, s { it.tried[2] })} | ${pct(s { it.bonus }, s { it.days })} | ${"%.0f".format(rs.sumOf { it.gold } / weeks)} | ${pct(s { it.raidWon }, s { it.raids })} |\n")
                if (fixed) sb2.append("| ${p.id} | ${pct(s { it.twoDays }, s { it.days })} | ${"%.0f".format(rs.sumOf { it.winGold } / weeks)} | ${"%.0f".format(rs.sumOf { it.comboGold } / weeks)} |\n")
            }
        }
        return sb.toString() + "\n" + sb2
    }

    @Test fun sizes_stayInsideFloorsAndCaps() {
        for (par in listOf(gentle, middle, stretch)) for (m in QuestSizes.FIXED.keys) {
            val f = QuestSizes.FIXED.getValue(m)
            for (typ in listOf(null, 0.5, 1.0, 3.0, 30.0, 500.0)) {
                assertTrue(QuestSizes.target(m, QuestBook.ADVENTURE, typ, par) >= f)
                assertTrue(QuestSizes.target(m, QuestBook.EPIC, typ, par) <= f * par.epic.cap + QuestSizes.STEP.getValue(m))
                assertTrue(QuestSizes.target(m, QuestBook.EASY, typ, par) <= QuestSizes.target(m, QuestBook.ADVENTURE, typ, par))
            }
        }
        assertTrue(table(1).contains("five-moments"))
    }

    @Test fun fullTable() {
        if (System.getenv("HOBBIES_SIM") != "1") return
        File("build/sim").mkdirs()
        File("build/sim/numbers.md").writeText(table(5))
    }
}

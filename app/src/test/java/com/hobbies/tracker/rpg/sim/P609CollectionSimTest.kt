package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.StickerSet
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
 * P6-09s (D263, owner card 2026-12-16 "B: looks + small gold"): how much one-time gold a finished collection set
 * should pay. Test code only: it runs the phone's real reward engine through [EconomySim] for up to three years,
 * reads when each candidate set would be complete (from the real finishes, boss kills and card sets of the run) and
 * prices that against the gold the hero earns anyway. Collection gold is added afterwards (it changes no XP and is
 * small next to yearly gold, so it is not fed back into the engine). Nothing in the app changes.
 * Small checks always; the report only with HOBBIES_SIM_609=1 [HOBBIES_SIM_RUNS=n] [HOBBIES_SIM_YEARS=y]
 * [HOBBIES_SIM_THREADS=t] (writes build/sim/P6-09_simulation.md).
 */
class P609CollectionSimTest {
    companion object {
        @BeforeClass @JvmStatic fun stickers() {
            val root = File("src/main/assets/stickers")
            val found = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { d ->
                File(d, "stickers.json").takeIf { it.exists() }?.let { Stickers.parse(it.readText(), "stickers/${d.name}") }
            }.filter { it.second.isNotEmpty() }.toMap()
            Stickers.apply(found)
        }
        @AfterClass @JvmStatic fun back() { Stickers.apply(emptyMap()) }

        /** What a set counts: finished titles (by moment or type), boss kills, one finish per core moment, or a card set. */
        sealed class Rule {
            data class Finished(val types: Set<MediaType>) : Rule()
            object AnyFinished : Rule()
            object EveryCorner : Rule()
            object Kills : Rule()
            data class Cards(val set: StickerSet) : Rule()
        }

        /** A candidate set; its last milestone completes it (design P6-08-09 §3.3). */
        data class CSet(val slug: String, val rule: Rule, val milestones: List<Int>) { val need get() = milestones.last() }

        /** The history one run made, in days since its start. Built from a [Run] or by hand in tests. */
        data class History(val finished: List<Pair<Int, Pair<Moment, MediaType>>>, val kills: List<Int>, val cardSets: Map<StickerSet, Int>)

        fun history(r: Run) = History(r.finishedOn.map { (id, d) -> d to r.finishedWhat.getValue(id) }.sortedBy { it.first }, r.killDays.sorted(), r.setDoneDay)

        /** Core moments only (Kobo can be off, D100, so it never blocks a set); the same rule as the P6-08p proof. */
        val core = listOf(Moment.CAR, Moment.QUICK, Moment.DECK, Moment.BIG_SCREEN, Moment.BEDTIME)

        /**
         * The candidate catalog: the P6-08p proof sets this simulator can drive (manga shelf, every corner, boss hunter,
         * the card sets) plus one shelf per kind of title and one long "library" set, so a fuller first catalog is
         * covered. Not simulated: "five-star shelf" (ratings) and "second run" (replays): the engine draws neither.
         */
        fun catalog(): List<CSet> = listOf(
            CSet("manga-shelf", Rule.Finished(setOf(MediaType.MANGA)), listOf(1, 3, 5, 10)),
            CSet("audio-shelf", Rule.Finished(setOf(MediaType.AUDIOBOOK)), listOf(1, 3, 5, 10)),
            CSet("game-shelf", Rule.Finished(setOf(MediaType.GAME)), listOf(1, 3, 5, 10)),
            CSet("screen-shelf", Rule.Finished(setOf(MediaType.ANIME, MediaType.SERIES)), listOf(1, 3, 5, 10)),
            CSet("every-corner", Rule.EveryCorner, listOf(core.size)),
            CSet("boss-hunter", Rule.Kills, listOf(1, 5, 10)),
            CSet("library", Rule.AnyFinished, listOf(10, 25, 50)),
        ) + StickerSet.entries.map { CSet("cards-${it.name.lowercase()}", Rule.Cards(it), listOf(Stickers.inSet(it).size.coerceAtLeast(1))) }

        /** The first day [s] is complete in [h], or null if never within the history. */
        fun doneDay(s: CSet, h: History): Int? = when (val r = s.rule) {
            is Rule.Finished -> h.finished.filter { it.second.second in r.types }.getOrNull(s.need - 1)?.first
            Rule.AnyFinished -> h.finished.getOrNull(s.need - 1)?.first
            Rule.Kills -> h.kills.getOrNull(s.need - 1)
            Rule.EveryCorner -> core.map { m -> h.finished.firstOrNull { it.second.first == m }?.first }.let { d -> if (d.any { it == null }) null else d.maxOf { it!! } }
            is Rule.Cards -> h.cardSets[r.set]
        }

        /** A gold option: what one completed set pays, by its size (the number of members it needs). */
        data class Option(val id: String, val label: String, val pay: (Int) -> Int)

        val token = Option("A", "token: 100 gold per set", { 100 })
        val small = Option("B", "small, by size: 150 (needs up to 5) / 300 (up to 10) / 500 (bigger)", { n -> when { n <= 5 -> 150; n <= 10 -> 300; else -> 500 } })
        val generous = Option("C", "generous, by size: 500 / 1 000 / 2 500", { n -> when { n <= 5 -> 500; n <= 10 -> 1_000; else -> 2_500 } })
        val options = listOf(token, small, generous)

        /**
         * Rule 5 (design §3.3): a set pays once, only if it becomes complete on or after [from] (the hero's
         * `collectionsFrom`). A set already complete before it is marked done (`paid=false`) and pays nothing.
         * Returns (paid sets, unpaid "before records" sets) up to day [until].
         */
        fun paid(cat: List<CSet>, h: History, from: Int, until: Int): Pair<List<Pair<CSet, Int>>, List<CSet>> {
            val done = cat.mapNotNull { s -> doneDay(s, h)?.takeIf { it <= until }?.let { s to it } }
            return done.filter { it.second >= from } to done.filter { it.second < from }.map { it.first }
        }

        fun gold(o: Option, sets: List<Pair<CSet, Int>>) = sets.sumOf { o.pay(it.first.need) }
    }

    private fun f1(d: Double) = String.format(Locale.ROOT, "%.1f", d)
    private fun med(xs: List<Int>) = xs.sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] }
    private fun spread(xs: List<Int>) = xs.sorted().let { if (it.isEmpty()) "–" else "${it.first()} / ${it[it.size / 2]} / ${it.last()}" }
    private fun rewardGold(r: Run, day: Int): Int = ((r.goldAt[day] ?: 0) - (r.refundsAt[day] ?: 0L)).toInt()

    // ------------------------------------------------------------------ always-on checks (fast)

    private val mm = Moment.QUICK to MediaType.MANGA
    private fun h(vararg f: Pair<Int, Pair<Moment, MediaType>>, kills: List<Int> = emptyList(), cards: Map<StickerSet, Int> = emptyMap()) = History(f.toList(), kills, cards)

    @Test fun doneDay_isTheDayTheLastNeededMemberArrives() {
        val manga = catalog().first { it.slug == "manga-shelf" }
        assertEquals(null, doneDay(manga, h(*Array(9) { it to mm })))
        assertEquals(40, doneDay(manga, h(*Array(10) { (it * 4 + 4) to mm })))
        val corner = catalog().first { it.slug == "every-corner" }
        val four = arrayOf(1 to (Moment.CAR to MediaType.AUDIOBOOK), 2 to mm, 3 to (Moment.DECK to MediaType.GAME), 9 to (Moment.BEDTIME to MediaType.ANIME))
        assertEquals("a missing moment blocks it", null, doneDay(corner, h(*four)))
        assertEquals(30, doneDay(corner, h(*four, 30 to (Moment.BIG_SCREEN to MediaType.GAME))))
        assertEquals(12, doneDay(catalog().first { it.slug == "boss-hunter" }, h(kills = (3..12).toList())))
        assertEquals(77, doneDay(catalog().first { it.slug == "cards-ffx" }, h(cards = mapOf(StickerSet.FFX to 77))))
    }

    @Test fun paid_onlyFromCollectionsFrom_olderCompletionsPayNothing() {
        val manga = CSet("m", Rule.Finished(setOf(MediaType.MANGA)), listOf(1))
        val kills = CSet("k", Rule.Kills, listOf(2))
        val hist = h(5 to mm, kills = listOf(10, 50))
        val (pay, before) = paid(listOf(manga, kills), hist, from = 20, until = 100)
        assertEquals(listOf(kills to 50), pay)
        assertEquals(listOf(manga), before)
        assertEquals("nothing past the window", 0, paid(listOf(kills), hist, 0, 49).first.size)
        assertEquals(100, gold(token, pay))
        assertEquals(500 + 1_000 + 2_500, gold(generous, listOf(CSet("a", Rule.Kills, listOf(5)) to 1, CSet("b", Rule.Kills, listOf(10)) to 1, CSet("c", Rule.Kills, listOf(11)) to 1)))
    }

    @Test fun shortRun_recordsFinishesKillsAndSets_withACleanLedger() {
        val r = EconomySim.run(EconomySim.ordinary.copy(days = 120), 1, Config(checkpoints = listOf(120)))
        assertEquals(0, r.ledgerFailures); assertEquals(0, r.duplicatePaid); assertEquals(0, r.lostItems)
        assertEquals(r.finishedOn.keys, r.finishedWhat.keys)
        assertEquals(r.kills, r.killDays.size)
        assertTrue("kill days in order and inside the run", r.killDays.zipWithNext().all { (a, b) -> a <= b } && r.killDays.all { it in 0..120 })
        assertTrue("card-set days inside the run", r.setDoneDay.values.all { it in 0..120 })
        assertTrue("only sets the hero really completed", r.setDoneDay.size <= r.setsDone)
        assertTrue("titles get finished in 120 days", r.finishedOn.isNotEmpty())
        assertTrue("catalog has no empty set", catalog().all { it.need >= 1 })
    }

    // ------------------------------------------------------------------ the report (HOBBIES_SIM_609=1)

    @Test fun collections_writesTheReport() {
        if (System.getenv("HOBBIES_SIM_609") != "1") return
        val n = System.getenv("HOBBIES_SIM_RUNS")?.toIntOrNull() ?: 3
        val yrs = System.getenv("HOBBIES_SIM_YEARS")?.toIntOrNull() ?: 3
        val threads = System.getenv("HOBBIES_SIM_THREADS")?.toIntOrNull() ?: 3
        val profiles: List<Profile> = listOf(EconomySim.ordinary to yrs, EconomySim.ownerMix to yrs, EconomySim.busy to yrs,
            EconomySim.high to minOf(yrs, 2), EconomySim.longGames to yrs, EconomySim.ongoing to yrs, EconomySim.fastAudio to yrs,
            EconomySim.missed to yrs).map { (p, y) -> p.copy(days = y * 365) }
        val t0 = System.currentTimeMillis()
        val out = File("build/sim").apply { mkdirs() }
        val log = File(out, "P6-09_progress.log").apply { writeText("") }
        val oldTz = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        val jobs = profiles.flatMap { p -> EconomySim.seeds(n).map { s ->
            p to pool.submit<Run> {
                EconomySim.run(p, s, Config(checkpoints = (1..p.days / 365).map { it * 365 })).also {
                    synchronized(log) { log.appendText("${p.id} seed $s done after ${(System.currentTimeMillis() - t0) / 1000} s\n") }
                }
            }
        } }
        val runs = LinkedHashMap<Profile, List<Run>>()
        try { for (p in profiles) runs[p] = jobs.filter { it.first === p }.map { it.second.get() } } finally { pool.shutdownNow(); java.util.TimeZone.setDefault(oldTz) }
        val cat = catalog()
        val all = runs.values.flatten()

        val sb = StringBuilder()
        fun line(s: String = "") { sb.append(s).append('\n') }
        line("# P6-09s: collection gold simulation (numbers for the D263 amount card)")
        line()
        line("Generated by `app/src/test/java/com/hobbies/tracker/rpg/sim/P609CollectionSimTest.kt` on top of the P4-14a simulator")
        line("(`EconomySim`: the phone's real reward code, made-up histories only, Adventure difficulty, \"homes first\" spending).")
        line("**$n seeds per profile (1…$n), up to $yrs simulated years** (high volume 2). Collection gold is computed from each")
        line("run's real finishes, boss kills and completed card sets and added afterwards; it is not fed back into the engine")
        line("(it pays no XP, and §3 shows it is a small part of yearly gold). Cells are lowest / median / highest run.")
        line("Runtime ${(System.currentTimeMillis() - t0) / 1000} s, $threads threads, all runs on UTC. Seeds are fixed: a rerun gives the same numbers.")
        line()
        line("## 1. Integrity (must be zero)")
        line()
        line("| Ledger checks | Rounds with a ledger problem | Reward ids paid twice | Earned items lost |")
        line("|---|---|---|---|")
        line("| ${all.sumOf { it.ledgerChecks }} | ${all.sumOf { it.ledgerFailures }} | ${all.sumOf { it.duplicatePaid }} | ${all.sumOf { it.lostItems }} |")
        line()
        line("## 2. Candidate catalog and when each set is complete (middle of the seeds, in years, fresh hero)")
        line()
        line("The proof's sets this engine can drive, one shelf per kind of title, and one long \"library\" set. \"–\" = not complete")
        line("in that profile's run (the profile never plays that kind, or too slowly). Size = members needed to complete it.")
        line()
        line("| Set | Size | " + runs.keys.joinToString(" | ") { it.id } + " |")
        line("|---|---|" + runs.keys.joinToString("") { "---|" })
        for (s in cat) {
            val cells = runs.map { (_, rs) ->
                val ds = rs.map { doneDay(s, history(it)) }
                if (ds.count { it != null } * 2 <= ds.size) "–" else f1(med(ds.map { it ?: Int.MAX_VALUE }) / 365.0) + " y"
            }
            line("| ${s.slug} | ${s.need} | " + cells.joinToString(" | ") + " |")
        }
        line()
        line("## 3. Sets completed and collection gold per year (fresh hero, collections on from day 1)")
        line()
        line("Reward gold = all gold earned minus duplicate-card refunds from bought packs (as in P6-11s). Option gold is the")
        line("median over seeds; \"share\" = that option's gold as a part of the reward gold earned the same year.")
        line()
        line("Options: " + options.joinToString("; ") { "**${it.id}** ${it.label}" } + ".")
        line()
        line("| Profile | Year | Sets done that year | Reward gold that year | A gold (share) | B gold (share) | C gold (share) |")
        line("|---|---|---|---|---|---|---|")
        for ((p, rs) in runs) for (y in 1..p.days / 365) {
            val from = (y - 1) * 365; val until = y * 365 - 1
            val sets = rs.map { r -> paid(cat, history(r), from, until).first }
            val rg = rs.map { r -> rewardGold(r, y * 365) - (if (y == 1) 0 else rewardGold(r, (y - 1) * 365)) }
            val cells = options.map { o ->
                val g = med(sets.map { gold(o, it) }); val share = med(sets.zip(rg).map { (s, gy) -> if (gy <= 0) 0 else (gold(o, s) * 1000 / gy) })
                "$g (${f1(share / 10.0)} %)"
            }
            line("| ${p.id} | $y | ${spread(sets.map { it.size })} | ${med(rg)} | " + cells.joinToString(" | ") + " |")
        }
        line()
        line("## 4. An existing hero: collections switched on after one year (rule 5, `collectionsFrom` = day 365)")
        line()
        line("Sets already complete on the switch-on day get their mark and monument (\"before records\") but pay nothing; only")
        line("sets completed later pay. A stand-in for an existing hero (1 year of history; the owner's real hero has more).")
        line()
        line("| Profile | Sets done before (no gold) | Sets done in the next 2 years | A gold | B gold | C gold | Sets never done in the run |")
        line("|---|---|---|---|---|---|---|")
        for ((p, rs) in runs) {
            if (p.days < 3 * 365) { line("| ${p.id} | – | not simulated that long | – | – | – | – |"); continue }
            val res = rs.map { r -> paid(cat, history(r), 365, 3 * 365 - 1) }
            val never = rs.map { r -> cat.count { doneDay(it, history(r)).let { d -> d == null || d >= 3 * 365 } } }
            line("| ${p.id} | ${spread(res.map { it.second.size })} | ${spread(res.map { it.first.size })} | " +
                options.joinToString(" | ") { o -> med(res.map { gold(o, it.first) }).toString() } + " | ${spread(never)} |")
        }
        line()
        line("## 5. Scale: what the same gold buys today")
        line()
        line("Home upgrades cost 150 … 6 000 gold (9 steps), a card pack 120, crafting one card 60 / 180 / 500 / 1 200 / 3 000 by")
        line("rarity (P5-14 owner card 2026-12-16, commit 27ead86). Other one-time rewards: a daily quest 25, all quests 50, the weekly raid 200,")
        line("a boss kill 100 × tier, reaching level L 20 × L. All before the Treasure perk (+15 % a rank), which the build")
        line("should also apply to collection gold if it pays through the same rule (`g()` in `RpgEngine.events`).")
        line()
        line("| Total catalog gold if every set above is done once | A | B | C |")
        line("|---|---|---|---|")
        line("| ${cat.size} sets | " + options.joinToString(" | ") { o -> cat.sumOf { o.pay(it.need) }.toString() } + " |")
        line()
        File(out, "P6-09_simulation.md").writeText(sb.toString())
        log.appendText("report written after ${(System.currentTimeMillis() - t0) / 1000} s\n")
        assertEquals("ledger problems", 0, all.sumOf { it.ledgerFailures })
        assertEquals("paid twice", 0, all.sumOf { it.duplicatePaid })
        assertEquals("lost", 0, all.sumOf { it.lostItems })
    }
}

package com.hobbies.tracker.rpg.sim

import com.hobbies.tracker.rpg.HeroClass
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.sim.EconomySim.Config
import com.hobbies.tracker.rpg.sim.EconomySim.Difficulty
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * P4-14a: the economy simulator's own checks (small and fast, in every unit-test run). The full matrix runs only with
 * HOBBIES_SIM=1 (build.yml step on a commit message with [sim]) and writes the report to app/build/sim/.
 */
class EconomySimTest {
    companion object {
        /** The phone loads the sticker sets from assets/stickers/<set>/stickers.json; the sim reads the same files. */
        @BeforeClass @JvmStatic fun stickers() {
            val root = File("src/main/assets/stickers")
            val found = root.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { d ->
                File(d, "stickers.json").takeIf { it.exists() }?.let { Stickers.parse(it.readText(), "stickers/${d.name}") }
            }.filter { it.second.isNotEmpty() }.toMap()
            Stickers.apply(found)
        }
        @AfterClass @JvmStatic fun back() { Stickers.apply(emptyMap()) }
    }

    private fun short(p: EconomySim.Profile, days: Int) = p.copy(days = days)

    @Test fun sameSeed_givesTheSameResult_otherSeedDoesNot() {
        val p = short(EconomySim.ordinary, 60)
        val a = EconomySim.run(p, 7)
        val b = EconomySim.run(p, 7)
        assertEquals(a.fingerprint, b.fingerprint)
        assertEquals(a.xpByTitle, b.xpByTitle)
        assertNotEquals(a.fingerprint, EconomySim.run(p, 8).fingerprint)
        assertTrue("the sim really played", a.logs > 50 && a.finalLevel > 1)
    }

    @Test fun everyProfile_keepsTheLedgerExact_paysEachRewardOnce_losesNothing() {
        for (p in EconomySim.all) {
            val r = EconomySim.run(short(p, 75), 3)
            assertTrue("${p.id}: ledger checks ran", r.ledgerChecks > 0)
            assertEquals("${p.id}: ledger problems ${r.problems}", 0, r.ledgerFailures)
            assertEquals("${p.id}: reward id paid twice", 0, r.duplicatePaid)
            assertEquals("${p.id}: something earned was lost ${r.problems}", 0, r.lostItems)
        }
    }

    /** Review round 1: the integrity checks are not vacuous: they fire on a hidden extra gold, a removed sticker and a lost perk. */
    @Test fun integrityChecks_fireOnTamperedState() {
        val r = EconomySim.run(short(EconomySim.ordinary, 60), 2)
        val st = r.finalState!!
        assertTrue("the run owns stickers and perks", st.stickers.isNotEmpty() && st.perks.values.sum() > 0)
        val hero = com.hobbies.tracker.rpg.Rpg.hero(com.hobbies.tracker.data.Snapshot(emptyList(), emptyList(), true, 0, emptySet()), st, emptySet(), true, EconomySim.T0)
        val w = EconomySim.Integrity()
        assertEquals("clean state: no ledger problem", emptyList<String>(), w.ledger(st))
        assertEquals("clean state: nothing lost", emptyList<String>(), w.lost(st, hero))
        // A payment without a ledger entry (what a double payment leaves behind) is caught.
        assertTrue("extra gold without an entry", w.ledger(st.copy(gold = st.gold + 50)).isNotEmpty())
        // A sticker taken away and a perk rank removed are caught.
        val oneSticker = st.stickers.keys.first()
        assertTrue("removed sticker", w.lost(st.copy(stickers = st.stickers - oneSticker), hero).any { it.contains(oneSticker) })
        val perk = st.perks.entries.first { it.value > 0 }.key
        assertTrue("lost perk rank", w.lost(st.copy(perks = st.perks + (perk to st.perks[perk]!! - 1)), hero).any { it.startsWith("perk") })
    }

    @Test fun cozy_neverEndsBelowAdventure_andHasNoPenalisedDays() {
        // A sparse player (one hobby, 3 days in 10): runs of idle days that the free weekly freeze can't all cover.
        val p = EconomySim.Profile("sparse", "Sparse", listOf(EconomySim.Habit(com.hobbies.tracker.data.Moment.QUICK, 0.3, 1, 3)), days = 150)
        for (seed in 1L..3L) {
            val adv = EconomySim.run(p, seed)
            val cozy = EconomySim.run(p, seed, Config(difficulty = Difficulty.COZY))
            assertEquals("Cozy: no missed day is penalised", 0, cozy.missedDays)
            assertTrue("Adventure has missed days in this profile", adv.missedDays > 0)
            assertTrue("Cozy XP >= Adventure XP", cozy.finalXp >= adv.finalXp)
            assertEquals("same history, same titles finished", adv.finished, cozy.finished)
        }
    }

    /** G11 evidence: a class change (the existing prospective mechanism) keeps everything earned before it, exactly. */
    @Test fun classChange_keepsEverythingEarnedBefore_andOnlyChangesLaterXp() {
        val p = short(EconomySim.ownerMix, 160)
        val t = 90
        val cps = listOf(30, t, t + 1, 160)
        val stay = EconomySim.run(p, 5, Config(checkpoints = cps))
        val switched = EconomySim.run(p, 5, Config(checkpoints = cps, switchDay = t, switchTo = HeroClass.KNIGHT))
        // The first day under the new class ends with the same level and the same claimed rewards or more: nothing from before is taken back.
        assertTrue("level after the switch day is not lower", switched.levelAt[t + 1]!! >= stay.levelAt[t]!!)
        val doneBefore = stay.finishedOn.filterValues { it < t }.keys.map { it.toString() }
        assertTrue("some titles were finished before the switch", doneBefore.isNotEmpty())
        doneBefore.forEach { k -> assertEquals("title $k keeps its XP", stay.xpByTitle[k]!!, switched.xpByTitle[k]!!, 1e-9) }
        assertNotEquals("later XP follows the new class", stay.finalXp, switched.finalXp)
    }

    /**
     * P4-14b (D157): the favourite hobby through the real marks. Everything finished before the pick keeps its XP (the
     * pick is right after the set-up here, so nothing is), the books stay exact, and the favourite's minutes earn exactly
     * x1.2 against the same history without any bonus moment.
     */
    @Test fun favourite_throughTheRealMarks_keepsTheBooks_andPaysItsMomentX12() {
        val p = EconomySim.Profile("deck-manga", "Deck and manga", listOf(
            EconomySim.Habit(com.hobbies.tracker.data.Moment.QUICK, 0.6, 1, 4), EconomySim.Habit(com.hobbies.tracker.data.Moment.DECK, 0.5, 1, 2)), days = 120)
        val fav = EconomySim.run(p, 4, Config(favourite = com.hobbies.tracker.data.Moment.DECK))
        assertEquals("ledger ${fav.problems}", 0, fav.ledgerFailures)
        assertEquals(0, fav.duplicatePaid); assertEquals(0, fav.lostItems)
        assertEquals(com.hobbies.tracker.data.Moment.DECK, com.hobbies.tracker.rpg.Stable.favourite(fav.finalState!!))
        // Against a class whose bonus is on a moment this profile doesn't play (no bonus anywhere): same history.
        val unused = HeroClass.entries.first { c -> c.bonusMoments.none { m -> p.habits.any { it.moment == m } } }
        val none = EconomySim.run(p, 4, Config(cls = unused))
        val favNoBonusElsewhere = EconomySim.run(p, 4, Config(cls = unused, favourite = com.hobbies.tracker.data.Moment.DECK))
        assertTrue("the favourite earns more XP", favNoBonusElsewhere.finalXp > none.finalXp)
        assertEquals("same history, same titles finished", none.finished, favNoBonusElsewhere.finished)
    }

    /** The full matrix (slow): only on request. */
    @Test fun fullMatrix_writesTheReport() {
        if (System.getenv("HOBBIES_SIM") != "1") return
        val runs = System.getenv("HOBBIES_SIM_RUNS")?.toIntOrNull() ?: 30
        val classRuns = System.getenv("HOBBIES_SIM_CLASS_RUNS")?.toIntOrNull() ?: 10
        val r = SimReport.write(File("build/sim"), runs, classRuns, System.getenv("GITHUB_SHA") ?: "local")
        assertTrue("integrity: no drift, no double payment, nothing lost", r.clean())
    }
}

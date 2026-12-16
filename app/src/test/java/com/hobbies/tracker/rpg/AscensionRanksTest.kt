package com.hobbies.tracker.rpg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P6-11 (D269 A): ranks from the saved hero's level, looks only (set R = level 30 / 40 / 50 / 65 / 80). */
class AscensionRanksTest {
    @Test fun thresholdsAreSetR() {
        assertEquals(listOf(30, 40, 50, 65, 80), AscensionRanks.LEVELS)
        // The lifetime XP of P6-11s report: 43 500 / 78 000 / 122 500 / 208 000 / 316 000.
        assertEquals(listOf(43_500, 78_000, 122_500, 208_000, 316_000), AscensionRanks.ALL.map { it.xp })
        assertEquals(AscensionRanks.LEVELS.size, AscensionRanks.NAMES.size)
        assertEquals(AscensionRanks.LEVELS, AscensionRanks.LEVELS.sorted())
    }

    @Test fun rankStartsExactlyAtTheLevelStart() {
        assertEquals(0, AscensionRanks.rankOf(1))
        assertEquals(0, AscensionRanks.rankOf(29))
        assertEquals(1, AscensionRanks.rankOf(30))
        assertEquals(1, AscensionRanks.rankOf(39))
        assertEquals(2, AscensionRanks.rankOf(40))
        assertEquals(3, AscensionRanks.rankOf(64))
        assertEquals(4, AscensionRanks.rankOf(65))
        assertEquals(5, AscensionRanks.rankOf(80))
        assertEquals(5, AscensionRanks.rankOf(500))
        // Level starts through the real XP curve: one XP short of level 30 is still no rank.
        assertEquals(0, AscensionRanks.rankOf(Rpg.levelFor(Rpg.xpFor(30) - 1)))
        assertEquals(1, AscensionRanks.rankOf(Rpg.levelFor(Rpg.xpFor(30))))
    }

    @Test fun peakLevelKeepsTheRankAfterAnXpDip() {
        // A missed day can lower XP, never below the highest level reached: the rank never flickers.
        val v = AscensionRanks.view(level = 49, peakLevel = 50)
        assertEquals(3, v.reached)
        assertEquals(50, v.level)
        assertEquals(3, AscensionRanks.view(level = 50, peakLevel = 0).reached)
    }

    @Test fun highLevelFixtures() {
        for (l in listOf(50, 100, 200)) {
            val v = AscensionRanks.view(l, l)
            assertEquals(if (l == 50) 3 else 5, v.reached)
        }
        val top = AscensionRanks.view(200, 200)
        assertNull(top.next)
        assertNull(AscensionRanks.nextLine(top))
        assertTrue(AscensionRanks.spoken(top).contains("Highest rank reached"))
    }

    @Test fun badgeAndWordsAreCalm() {
        val none = AscensionRanks.view(12, 12)
        assertNull(AscensionRanks.badge(none))
        assertEquals("Next rank, Awakened, starts at hobby level 30.", AscensionRanks.nextLine(none))
        assertEquals("★★ Tempered · rank 2 of 5", AscensionRanks.badge(AscensionRanks.view(45, 45)))
        val words = AscensionRanks.ALL.flatMap { r -> val v = AscensionRanks.view(r.level, 0); listOfNotNull(AscensionRanks.badge(v), AscensionRanks.nextLine(v), AscensionRanks.spoken(v)) } +
            listOfNotNull(AscensionRanks.nextLine(none), AscensionRanks.spoken(none))
        // No pressure words (D178 style): never "almost", "so close", "only", "hurry", "lose".
        words.forEach { w -> listOf("almost", "so close", "only", "hurry", "lose", "missed").forEach { bad -> assertTrue("$w has $bad", !w.lowercase().contains(bad)) } }
    }

    @Test fun switchIsOffByDefault() {
        assertEquals(false, com.hobbies.tracker.data.Settings().ranks)
    }

    @Test fun badLevelsAreSafe() {
        assertEquals(0, AscensionRanks.view(0, 0).reached)
        assertEquals(0, AscensionRanks.view(-5, -1).reached)
        assertEquals(1, AscensionRanks.view(0, 0).level)
    }
}

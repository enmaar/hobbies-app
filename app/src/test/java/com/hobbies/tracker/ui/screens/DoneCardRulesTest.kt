package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.MotionPref
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpg.VaultEntry
import com.hobbies.tracker.ui.screens.DoneCardRules.Action
import com.hobbies.tracker.ui.screens.DoneCardRules.Mode
import com.hobbies.tracker.ui.screens.DoneCardRules.Nums
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** D990-D993: the done card's rules (presentation only; it pays, marks and takes nothing). */
class DoneCardRulesTest {
    private fun e(id: String, cls: String, at: Long, state: String = Vault.READY, rarity: String? = null, title: String = "T $id") =
        VaultEntry("vault:$id", id, cls, at, state, Vault.PREVIEW, title, "", rarity)

    @Test
    fun driveNeverShowsTheCardAndCalmSettingsWinOverNight() {
        assertEquals(Mode.NONE, DoneCardRules.mode(driving = true, night = true, systemOff = false, pref = MotionPref.FULL))
        assertEquals(Mode.NONE, DoneCardRules.mode(driving = true, night = false, systemOff = true, pref = MotionPref.OFF))
        assertEquals(Mode.STILL, DoneCardRules.mode(driving = false, night = true, systemOff = true, pref = MotionPref.FULL))
        assertEquals(Mode.STILL, DoneCardRules.mode(driving = false, night = false, systemOff = false, pref = MotionPref.REDUCED))
        assertEquals(Mode.CALM, DoneCardRules.mode(driving = false, night = true, systemOff = false, pref = MotionPref.FULL))
        assertEquals(Mode.FULL, DoneCardRules.mode(driving = false, night = false, systemOff = false, pref = MotionPref.FULL))
    }

    @Test
    fun findsAreOnlyThisSessionsAndNeverUndoneOnes() {
        val list = listOf(
            e("old", "surprise", 900), e("new", "sticker", 1_000), e("undone", "surprise", 1_100, state = Vault.REVOKED),
            e("lvl", "level", 1_200), e("freeze", "freeze", 1_300), e("boss", "kill", 1_400),
        )
        assertEquals(listOf("new", "boss"), DoneCardRules.finds(list, 1_000).map { it.reward })
    }

    @Test
    fun linesShowOnlyWhatIsRealInAFixedOrder() {
        val before = Nums(level = 11, xp = 6000, xpThisLevel = 500, xpForNext = 1100, gold = 1750, streak = 7)
        val after = Nums(level = 11, xp = 6120, xpThisLevel = 620, xpForNext = 1100, gold = 1785, streak = 8)
        val lines = DoneCardRules.lines(before, after, listOf(e("c", "sticker", 1, rarity = "EPIC", title = "Ignis")))
        assertEquals(listOf("xp", "gold", "found", "streak"), lines.map { it.kind })
        assertEquals("+120 XP", lines[0].title)
        assertEquals("+35 gold", lines[1].title)
        assertTrue(lines[2].rare)
        assertEquals("Day 8 kept", lines[3].title)
    }

    @Test
    fun spentGoldNoXpAndNoHeroGiveNoInventedLines() {
        val n = Nums(3, 400, 100, 300, gold = 50, streak = 0)
        assertEquals(emptyList<DoneCardRules.Line>(), DoneCardRules.lines(n, n.copy(gold = 20), emptyList()))
        assertEquals(emptyList<DoneCardRules.Line>(), DoneCardRules.lines(null, null, emptyList()))
        // Hero read failed before the save: no XP or gold difference is guessed.
        assertEquals(emptyList<String>(), DoneCardRules.lines(null, n, emptyList()).map { it.kind })
    }

    @Test
    fun aLevelUpReplacesTheXpLineAndManyFindsFold() {
        val before = Nums(11, 6000, 1050, 1100, 0, 1)
        val after = Nums(12, 6120, 70, 1200, 0, 1)
        val finds = (1..4).map { e("f$it", "surprise", it.toLong()) }
        val lines = DoneCardRules.lines(before, after, finds)
        assertEquals(listOf("level", "found", "found", "more", "streak"), lines.map { it.kind })
        assertEquals("Level 12!", lines[0].title)
        assertEquals("+ 2 more", lines[3].title)
        assertEquals("Day 1 of a new streak", lines[4].title)
    }

    @Test
    fun theHeroMomentFitsWhatHappened() {
        val found = DoneCardRules.Line("found", "x", "y")
        assertEquals(Action.LANTERN, DoneCardRules.action(true, listOf(found)))
        assertEquals(Action.CHEST, DoneCardRules.action(false, listOf(found)))
        assertEquals(Action.VICTORY, DoneCardRules.action(false, listOf(DoneCardRules.Line("level", "x", "y"))))
        assertEquals(Action.VICTORY, DoneCardRules.action(false, listOf(found.copy(rare = true))))
        assertEquals(Action.PRIZE, DoneCardRules.action(false, emptyList()))
    }

    @Test
    fun timesHeadersAndBeats() {
        assertEquals("45 min", DoneCardRules.minutes(45))
        assertEquals("1 h 05", DoneCardRules.minutes(65))
        assertEquals(0, DoneCardRules.showMs(Mode.STILL))
        assertTrue(DoneCardRules.showMs(Mode.CALM) in 1 until DoneCardRules.showMs(Mode.FULL))
        assertEquals("Round clear", DoneCardRules.header(0, false).first)
        assertEquals("Lanterns lit", DoneCardRules.header(1, true).first)
        assertEquals("Orbit complete", DoneCardRules.header(2, false).first)
        assertEquals(0f, DoneCardRules.beat(0.1f, 0.2f, 0.1f), 0f)
        assertEquals(1f, DoneCardRules.beat(0.9f, 0.2f, 0.1f), 0f)
    }

    @Test
    fun nightWithReducedMotionIsStillButKeepsTheNightWords() {
        // D991: quiet hours or Bedtime + Reduced motion = no movement, but the night wording and lantern stay.
        assertEquals(Mode.STILL, DoneCardRules.mode(driving = false, night = true, systemOff = false, pref = MotionPref.REDUCED))
        assertEquals(Mode.STILL, DoneCardRules.mode(driving = false, night = true, systemOff = true, pref = MotionPref.FULL))
        assertEquals("Good night", DoneCardRules.header(0, true).first)
        assertEquals(Action.LANTERN, DoneCardRules.action(true, listOf(DoneCardRules.Line("level", "x", "y", rare = true))))
    }

    @Test
    fun atNightASurpriseKeptForTheMorningIsNotNamed() {
        val n = Nums(3, 300, 30, 200, 10, 2)
        val finds = listOf(e("w", "surprise", 5, state = Vault.WAITING, title = "Secret"), e("r", "sticker", 6, title = "Shown"))
        val night = DoneCardRules.lines(n, n.copy(xp = 320, xpThisLevel = 50), finds, night = true)
        assertEquals(listOf("xp", "found", "waiting", "streak"), night.map { it.kind })
        assertTrue(night.none { it.title == "Secret" })
        assertEquals("1 surprise waits", night[2].title)
        val day = DoneCardRules.lines(n, n.copy(xp = 320, xpThisLevel = 50), finds)
        // The vault decided at the save; a card shown just after 04:00 still keeps it secret.
        assertEquals(listOf("xp", "found", "waiting", "streak"), day.map { it.kind })
    }
}

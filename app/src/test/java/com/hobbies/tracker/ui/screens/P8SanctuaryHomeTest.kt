package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.CardDensity
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Boss
import com.hobbies.tracker.rpg.BossStages
import com.hobbies.tracker.rpg.EncounterBoss
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Phase 8 B1a Sanctuary Home (D788): the window's size rules and the Home boss strip's words (display only). */
class P8SanctuaryHomeTest {
    private val manga = Item(id = 7, title = "Paper Fists", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 40, totalChapters = 100)
    private fun hb(hp: Int, max: Int, stages: Int, locked: Boolean = true) = HomeBoss(
        Boss(manga, max, hp, 1f - hp.toFloat() / max, 3, 4, false),
        null,
        BossStages.View(if (stages == 0) 0 else 2, stages, if (stages == 0) 0 else 15, if (stages == 0) null else 45, locked, emptyList()),
    )

    @Test fun windowIsAboutAFifthOfAPortraitPhone() {
        assertEquals(155, HomeWindow.viewHeightDp(411, 915, 1f, CardDensity.NORMAL))
    }

    @Test fun windowShrinksForBigTextNarrowPhonesAndDensityButNeverBelowItsFloor() {
        val normal = HomeWindow.viewHeightDp(411, 915, 1f, CardDensity.NORMAL)
        assertTrue(HomeWindow.viewHeightDp(411, 915, 1.3f, CardDensity.NORMAL) < normal)
        assertTrue(HomeWindow.viewHeightDp(411, 915, 1.5f, CardDensity.NORMAL) < HomeWindow.viewHeightDp(411, 915, 1.3f, CardDensity.NORMAL))
        assertTrue(HomeWindow.viewHeightDp(360, 780, 1f, CardDensity.NORMAL) < normal)
        assertTrue(HomeWindow.viewHeightDp(411, 915, 1f, CardDensity.LARGE) < normal)
        assertTrue(HomeWindow.viewHeightDp(411, 915, 1f, CardDensity.COMPACT) < normal)
        assertEquals(88, HomeWindow.viewHeightDp(360, 740, 1.5f, CardDensity.LARGE))
        // Short phones lose the window so the boss strip stays above the dock.
        assertEquals(0, HomeWindow.viewHeightDp(360, 640, 1.0f, CardDensity.NORMAL))
        assertEquals(0, HomeWindow.viewHeightDp(320, 590, 1.0f, CardDensity.NORMAL))
    }

    @Test fun noWindowAtVeryBigText() {
        assertEquals(0, HomeWindow.viewHeightDp(411, 915, 2f, CardDensity.NORMAL))
        assertEquals(0, HomeWindow.viewHeightDp(360, 780, 1.8f, CardDensity.NORMAL))
    }

    @Test fun noWindowInLandscapeOrOnVeryShortScreens() {
        assertEquals(0, HomeWindow.viewHeightDp(915, 411, 1f, CardDensity.NORMAL))
        assertEquals(0, HomeWindow.viewHeightDp(411, 500, 1f, CardDensity.NORMAL))
    }

    @Test fun paintedFrameKeepsItsTwoToOneShapeButNeverGrowsPastTheSizeRules() {
        assertEquals(172, HomeWindow.artHeightDp(411, 40, 183, frame = true))
        assertEquals(40 + 110, HomeWindow.artHeightDp(411, 40, 110, frame = true))
        assertEquals(40 + 183, HomeWindow.artHeightDp(411, 40, 183, frame = false))
    }

    /** Round 2 (Art Director F01/F02): the drawn window heights (status bar 24 dp, painted frame) per case land in the asked ranges. */
    @Test fun roundTwoWindowHeightsLandInTheArtDirectorsRanges() {
        fun art(w: Int, h: Int, f: Float, d: CardDensity) = HomeWindow.artHeightDp(w, 24, HomeWindow.viewHeightDp(w, h, f, d), frame = true)
        assertTrue(art(411, 915, 1f, CardDensity.NORMAL) in 168..176)
        assertTrue(art(360, 800, 1f, CardDensity.NORMAL) in 128..140)
        assertTrue(art(411, 915, 1f, CardDensity.COMPACT) in 148..160)
        assertTrue(art(411, 915, 1f, CardDensity.LARGE) in 136..152)
        assertTrue(art(411, 915, 1.3f, CardDensity.NORMAL) in 120..144)
    }

    @Test fun loreReadsAnBeforeAVowelOnScreenOnly() {
        assertEquals("An Elite-sized wyrm", loreArticle("A Elite-sized wyrm"))
        assertEquals("A Small-sized wyrm", loreArticle("A Small-sized wyrm"))
        assertEquals("Ancient ink", loreArticle("Ancient ink"))
        assertEquals("A", loreArticle("A"))
    }

    @Test fun stripNamesItsSourceInsideThePanelAndOnItsOwn() {
        assertEquals("Boss of this title", homeBossSource(hb(2400, 6000, 7), inPanel = true))
        assertEquals("Paper Fists · Quick moments", homeBossSource(hb(2400, 6000, 7), inPanel = false))
    }

    @Test fun hpIsTheSnapshotsRealNumbersWithGrouping() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("2,400 / 6,000 HP", homeBossHp(hb(2400, 6000, 7).boss))
        } finally { Locale.setDefault(old) }
    }

    @Test fun spokenLineStartsWithBossAndSaysHpAndStageOnce() {
        val s = homeBossSpoken(hb(2400, 6000, 7), inPanel = false)
        assertTrue(s.startsWith("Boss "))
        assertTrue(s.contains("of Paper Fists, Quick moments"))
        assertTrue(s.contains("HP 2400 of 6000"))
        assertTrue(s.contains("Stage 2 of 7"))
        assertFalse(s.contains("(preview)"))
        assertTrue(homeBossSpoken(hb(2400, 6000, 7, locked = false), inPanel = true).contains("(preview)"))
    }

    @Test fun unknownLengthSaysSoHonestly() {
        assertTrue(homeBossSpoken(hb(6000, 6000, 0), inPanel = true).endsWith("Length unknown · won on the finish"))
    }

    @Test fun nameWithoutAFightIsTheTierAndNeverSaysBossTwice() {
        assertEquals("Very big boss".let { homeBossName(hb(2400, 6000, 7)) }, "${hb(2400, 6000, 7).boss.tierName} boss")
        assertFalse(homeBossSpoken(hb(2400, 6000, 7), inPanel = true).contains("Boss Boss"))
        assertTrue(homeBossSpoken(hb(2400, 6000, 7), inPanel = true).startsWith("Boss of this title"))
        assertTrue(homeBossTier(hb(2400, 6000, 7).boss).startsWith("★★★ "))
        assertTrue(homeBossTier(hb(2400, 6000, 7).boss).endsWith(" · Manga"))
    }

    @Test fun bundledBossArtSlotFollowsArtRequestR3Names() {
        assertEquals("boss/boss_ink_wyrm_1.webp", BundledBossArt.path("Ink Wyrm", 1))
        assertEquals("boss/boss_save_point_warden_4.webp", BundledBossArt.path("Save-Point Warden", 9))
    }

    @Test fun encounterNameIsUsedWithoutItsTitle() {
        val f = com.hobbies.tracker.rpg.Encounter(id = "e1", item = 7, boss = EncounterBoss(name = "Ink Wyrm of Paper Fists", kind = "Ink Wyrm"))
        assertEquals("Ink Wyrm", homeBossName(hb(2400, 6000, 7).copy(fight = f)))
    }
}

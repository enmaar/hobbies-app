package com.hobbies.tracker.ui

import com.hobbies.tracker.ui.screens.HeroCounts
import com.hobbies.tracker.ui.screens.HeroSection
import com.hobbies.tracker.ui.screens.HeroSections
import com.hobbies.tracker.ui.screens.NavBarRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** B15: Hero navigation tiles, deep links and the tab bar with big system text. */
class HeroSectionsTest {
    private val counts = HeroCounts(bossesAlive = 4, questsDone = 1, questsTotal = 3, stickersOwned = 12, stickersTotal = 140, skillPoints = 2, gold = 350)

    @Test fun allSixPartsOfTheHeroScreenStay() {
        // The six RPG destinations from before B15 (Hero overview, Bosses, Quests, Shop, Skills, Stickers) all remain.
        assertEquals(listOf("overview", "bosses", "quests", "stickers", "skills", "shop", "wardrobe", "companions"), HeroSection.entries.map { it.key })
    }

    @Test fun tilesShowTheirCountsDirectly() {
        assertEquals("12 of 140", HeroSections.badge(HeroSection.STICKERS, counts))
        assertEquals("2 points to spend", HeroSections.badge(HeroSection.SKILLS, counts))
        assertEquals("1 point to spend", HeroSections.badge(HeroSection.SKILLS, counts.copy(skillPoints = 1)))
        assertEquals("No points yet", HeroSections.badge(HeroSection.SKILLS, counts.copy(skillPoints = 0)))
        assertEquals("4 to fight", HeroSections.badge(HeroSection.BOSSES, counts))
        assertEquals("None right now", HeroSections.badge(HeroSection.BOSSES, counts.copy(bossesAlive = 0)))
        assertEquals("1/3 today", HeroSections.badge(HeroSection.QUESTS, counts))
        assertEquals("🪙 350", HeroSections.badge(HeroSection.SHOP, counts))
    }

    @Test fun unspentSkillPointsAreHighlightedInWordsToo() {
        assertTrue(HeroSections.highlight(HeroSection.SKILLS, counts))
        assertFalse(HeroSections.highlight(HeroSection.SKILLS, counts.copy(skillPoints = 0)))
        assertFalse(HeroSections.highlight(HeroSection.SHOP, counts))
    }

    @Test fun talkBackReadsNameCountAndState() {
        assertEquals("Sticker book, 12 of 140, showing", HeroSections.spoken(HeroSection.STICKERS, counts, selected = true))
        assertEquals("Skills, 2 points to spend", HeroSections.spoken(HeroSection.SKILLS, counts, selected = false))
    }

    @Test fun tilesWrapInsteadOfRunningOffTheScreen() {
        // A normal phone (about 328 dp for the tiles): three per row at normal text.
        assertEquals(3, HeroSections.columns(328f, 1.0f))
        // Bigger text: fewer per row, down to one tile per row at the largest sizes.
        assertEquals(2, HeroSections.columns(328f, 1.3f))
        assertEquals(1, HeroSections.columns(328f, 2.0f))
        // Narrow phone (288 dp): two per row.
        assertEquals(2, HeroSections.columns(288f, 1.0f))
        // Never more than three, never fewer than one.
        assertEquals(3, HeroSections.columns(900f, 0.85f))
        assertEquals(1, HeroSections.columns(100f, 3f))
    }

    @Test fun heroDeepLinks() {
        assertTrue(HeroSections.allowedRoute("hero"))
        assertTrue(HeroSections.allowedRoute("hero/stickers"))
        assertTrue(HeroSections.allowedRoute("hero/skills"))
        assertFalse(HeroSections.allowedRoute("hero/nope"))
        assertFalse(HeroSections.allowedRoute("heroes"))
        assertEquals(HeroSection.STICKERS, HeroSections.sectionOfRoute("hero/stickers"))
        assertNull(HeroSections.sectionOfRoute("hero"))
        assertNull(HeroSection.of("STICKERS"))
    }

    @Test fun tabLabelsStayOnOneLineButIconsGrow() {
        // The label on screen grows with the text size up to 1.3x and stops there.
        assertEquals(12f, NavBarRules.shownLabelSp(1.0f), 0.01f)
        assertEquals(15.6f, NavBarRules.shownLabelSp(1.3f), 0.01f)
        assertEquals(15.6f, NavBarRules.shownLabelSp(2.0f), 0.01f)
        assertEquals(10.2f, NavBarRules.shownLabelSp(0.85f), 0.01f)
        assertEquals(24, NavBarRules.iconDp(1.0f))
        assertEquals(26, NavBarRules.iconDp(1.3f))
        assertEquals(28, NavBarRules.iconDp(2.0f))
    }

    @Test fun heroScreenHasNoSidewaysScrollingTabsAnymore() {
        val src = listOf("src/main/java/com/hobbies/tracker/ui/screens/Hero.kt", "app/src/main/java/com/hobbies/tracker/ui/screens/Hero.kt")
            .map { File(it) }.first { it.exists() }.readText()
        assertFalse("the clipped chip row is gone", src.contains("HeroTab.entries"))
        assertFalse("sticker book games wrap instead of scrolling sideways", src.contains(".horizontalScroll("))
        // The current look: Back returns to the overview first. Screen fix 5 (D890): the Mythic tools leave in one step.
        assertTrue("Back returns to the overview first", src.contains("BackHandler(enabled = tab != HeroSection.OVERVIEW && !mythicTools)"))
        assertTrue("the open part survives leaving the tab and a restart", src.contains("rememberSaveable { mutableStateOf(if (mythicTools && !details) HeroSection.QUESTS.key else HeroSection.OVERVIEW.key) }"))
        assertTrue("the Mythic tools exist only in a new skin, on the tools route", src.contains("val mythicTools = onBack != null && Mythic.on"))
    }
}

package com.hobbies.tracker.system

import com.hobbies.tracker.ui.fx.CelebrationStyle
import com.hobbies.tracker.ui.fx.Feedback
import com.hobbies.tracker.ui.fx.HeroMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.fx.NavGuard
import com.hobbies.tracker.ui.fx.NavMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** B16: motion and celebration polish. */
class MotionPolishTest {
    @Test fun routineScreenChangesAreShortAndFollowTheMotionChoice() {
        for (detail in listOf(true, false)) {
            MotionLevel.entries.forEach { l -> assertTrue(NavMotion.durationMs(l, detail) <= NavMotion.MAX_MS) }
            assertEquals(0, NavMotion.durationMs(MotionLevel.OFF, detail))
            assertEquals(150, NavMotion.durationMs(MotionLevel.CALM, detail))
        }
        assertEquals(280, NavMotion.durationMs(MotionLevel.FULL, detail = true))
        assertEquals(200, NavMotion.durationMs(MotionLevel.FULL, detail = false))
        // Only FULL grows a title's page out of its card; calm and off never grow or slide.
        assertTrue(NavMotion.grows(MotionLevel.FULL, detail = true))
        assertFalse(NavMotion.grows(MotionLevel.FULL, detail = false))
        assertFalse(NavMotion.grows(MotionLevel.CALM, detail = true))
        assertFalse(NavMotion.grows(MotionLevel.OFF, detail = true))
    }

    @Test fun tabsAndDetailScreens() {
        listOf("home", "hero", "library?moment={moment}", "stats", "settings").forEach { assertFalse(it, NavMotion.isDetail(it)) }
        listOf("item/{id}", "settings/{page}", "add?moment={moment}&attach={attach}", "hall", "week").forEach { assertTrue(it, NavMotion.isDetail(it)) }
        assertFalse(NavMotion.isDetail(null))
    }

    @Test fun aDoubleTapOpensATitleOnce() {
        assertFalse(NavGuard.shouldOpenItem("item/{id}", 7L, 7L))
        assertTrue(NavGuard.shouldOpenItem("item/{id}", 7L, 8L))
        assertTrue(NavGuard.shouldOpenItem("home", 0L, 7L))
        assertTrue(NavGuard.shouldOpenItem(null, null, 7L))
    }

    @Test fun heroMomentsOnlyWithFullMotionAndOnlyForRealChanges() {
        assertTrue(HeroMotion.weaponFlies(2, 3, MotionLevel.FULL))
        assertFalse("not after a restart (nothing seen yet)", HeroMotion.weaponFlies(null, 3, MotionLevel.FULL))
        assertFalse("not when nothing changed", HeroMotion.weaponFlies(3, 3, MotionLevel.FULL))
        assertFalse("not after a correction lowered it", HeroMotion.weaponFlies(4, 3, MotionLevel.FULL))
        assertFalse("not at night or in the car", HeroMotion.weaponFlies(2, 3, MotionLevel.CALM))
        assertFalse("not with Motion Off / Remove animations", HeroMotion.weaponFlies(2, 3, MotionLevel.OFF))
        assertTrue(HeroMotion.levelGlow(9, 10, MotionLevel.FULL))
        assertFalse(HeroMotion.levelGlow(9, 10, MotionLevel.CALM))
        assertFalse(HeroMotion.levelGlow(null, 10, MotionLevel.FULL))
        assertEquals(0, HeroMotion.artFadeMs(MotionLevel.OFF))
        assertEquals(0, HeroMotion.barFillMs(MotionLevel.OFF))
        assertTrue(HeroMotion.artFadeMs(MotionLevel.CALM) <= 300)
        assertTrue(HeroMotion.barFillMs(MotionLevel.CALM) <= 300)
    }

    @Test fun soundAndBuzzAreOptionalAndNeverAtNightInTheCarOrOnSilent() {
        val full = CelebrationStyle.FULL
        assertTrue(Feedback.allowSound(switchOn = true, nightOrDriving = false, ringerNormal = true, celebration = full))
        assertFalse("switched off", Feedback.allowSound(false, false, true, full))
        assertFalse("night or driving", Feedback.allowSound(true, true, true, full))
        assertFalse("phone on silent/vibrate", Feedback.allowSound(true, false, false, full))
        assertFalse("quiet still card", Feedback.allowSound(true, false, true, CelebrationStyle.QUIET))
        assertFalse("waiting", Feedback.allowSound(true, false, true, CelebrationStyle.WAIT))
        assertTrue(Feedback.allowVibration(switchOn = true, nightOrDriving = false, celebration = full))
        assertFalse(Feedback.allowVibration(false, false, full))
        assertFalse(Feedback.allowVibration(true, true, full))
        assertFalse(Feedback.allowVibration(true, false, CelebrationStyle.QUIET))
    }

    private fun src(path: String): String =
        listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }.readText()

    @Test fun predictiveBackIsOnAndCelebrationsCanBeSkipped() {
        assertTrue(src("AndroidManifest.xml").contains("android:enableOnBackInvokedCallback=\"true\""))
        val celebrate = src("java/com/hobbies/tracker/rpg/Celebrate.kt")
        assertTrue("Back skips a big moment", celebrate.contains("BackHandler { onDone() }"))
        assertTrue("tap skips a big moment", celebrate.contains("indication = null) { onDone() }"))
        // The sound and buzz settings are phone-only: never part of a Hobbies backup or the online profile.
        assertFalse(src("java/com/hobbies/tracker/backup/BackupFormat.kt").contains("fx_local"))
        assertFalse(src("java/com/hobbies/tracker/cloud/SyncEngine.kt").contains("fx_local"))
    }

    @Test fun eachHouseUpgradeShowsItsOwnOldAndNewHouse() {
        // Two upgrades in a row each name their own new home; the old one is the step before it.
        assertEquals(1, com.hobbies.tracker.rpg.HouseMoment.newHome("You moved into your Wooden Cabin."))
        assertEquals(4, com.hobbies.tracker.rpg.HouseMoment.newHome("You moved into your Manor."))
        assertEquals(9, com.hobbies.tracker.rpg.HouseMoment.newHome("You moved into your Sky Castle."))
        // Anything that can't be told safely gets the plain castle, never a wrong picture.
        assertEquals(null, com.hobbies.tracker.rpg.HouseMoment.newHome("You moved into your Straw Hut."))
        assertEquals(null, com.hobbies.tracker.rpg.HouseMoment.newHome("Something else."))
        assertEquals(null, com.hobbies.tracker.rpg.HouseMoment.newHome("You moved into your Igloo."))
    }

    @Test fun reviewFixesB16F01toF03() {
        val main = src("java/com/hobbies/tracker/MainActivity.kt")
        assertTrue("F01: checked again before each queued moment", main.contains("LaunchedEffect(head)") && main.contains("ready?.takeIf { it == head }"))
        val celebrate = src("java/com/hobbies/tracker/rpg/Celebrate.kt")
        assertTrue("F01: sound/buzz use the full policy right now", celebrate.contains("val now = com.hobbies.tracker.ui.fx.Motion.celebrationNow(ctx)"))
        assertTrue("F02: the player is always released", celebrate.contains("} finally {") && celebrate.contains("t.release()"))
        val hero = src("java/com/hobbies/tracker/ui/screens/Hero.kt")
        assertTrue("F03: stops and clears when motion gets calmer, no replay", hero.contains("pose = null; flyDone = true") && hero.contains("glow.snapTo(0f); glowDone = true"))
    }
}

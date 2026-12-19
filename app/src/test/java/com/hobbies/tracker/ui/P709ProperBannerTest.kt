package com.hobbies.tracker.ui

import com.hobbies.tracker.ui.fx.BannerStyle
import com.hobbies.tracker.ui.fx.FxEvent
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.fx.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * P7-09 proper A11Y-8 (D771): with Motion Reduced/Off or Android's "Remove animations", loot and streak news show as a
 * still banner (read out by TalkBack) instead of nothing. Night and driving stay quiet, and a surprise is never shown
 * there (it keeps waiting in the reward vault: its onShown bookkeeping is untouched).
 */
class P709ProperBannerTest {
    private val loot = FxEvent.Loot("x", 50, 10, 1)
    private val streak = FxEvent.StreakKept(3)
    private val surprise = FxEvent.Surprise("chest", 0, "t", "s") { error("must not be shown") }

    @Test fun fullMotionMovesAsBefore() {
        for (e in listOf(loot, streak, surprise)) assertEquals(BannerStyle.MOVING, Motion.banner(MotionLevel.FULL, false, e))
    }

    @Test fun calmOrOffShowsNewsStill() {
        for (lvl in listOf(MotionLevel.CALM, MotionLevel.OFF)) {
            assertEquals(BannerStyle.STILL, Motion.banner(lvl, false, loot))
            assertEquals(BannerStyle.STILL, Motion.banner(lvl, false, streak))
            assertEquals(BannerStyle.DROP, Motion.banner(lvl, false, surprise))
        }
    }

    @Test fun nightAndDrivingStayQuiet() {
        for (lvl in listOf(MotionLevel.CALM, MotionLevel.OFF)) for (e in listOf(loot, streak, surprise))
            assertEquals(BannerStyle.DROP, Motion.banner(lvl, true, e))
    }

    @Test fun bannerTimeFollowsThePhone() {
        assertEquals(1_700L, Motion.bannerMs(null, still = false))
        assertEquals(4_000L, Motion.bannerMs(null, still = true))
        assertEquals(10_000L, Motion.bannerMs(10_000, still = false))
        assertEquals(4_000L, Motion.bannerMs(1_000, still = true))
    }
}

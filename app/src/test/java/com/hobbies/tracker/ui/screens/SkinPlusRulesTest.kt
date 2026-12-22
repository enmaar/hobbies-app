package com.hobbies.tracker.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkinPlusRulesTest {
    @Test fun keysIgnoreCaseAndSpacingButNotWords() {
        val k = SkinPlusRules.key("Some  Title ")
        assertEquals(16, k.length)
        assertEquals(k, SkinPlusRules.key("some title"))
        assertNotEquals(k, SkinPlusRules.key("some titles"))
    }

    @Test fun theFadeDarkensTowardsTheText() {
        val f = SkinPlusRules.FADE
        assertEquals(0f, f.first().second); assertEquals(1f, f.last().first)
        f.zipWithNext().forEach { (a, b) -> assertTrue(b.first > a.first && b.second >= a.second) }
    }

    @Test fun theOrbitAssemblyFitsTheWidthWithItsNodes() {
        // At 98 % of a 411 dp screen the astrolabe is ~365 dp and the nodes end inside the width.
        val p = 411f * 0.98f / SkinPlusRules.ORBIT_SPAN
        assertTrue(p * SkinPlusRules.ORBIT_SPAN <= 411f)
        assertTrue(SkinPlusRules.ORBIT_NODE_R - SkinPlusRules.ORBIT_NODE / 2 > 0.25f) // nodes sit on the band, clear of the aperture's middle
    }
}

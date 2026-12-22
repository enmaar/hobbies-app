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

    @Test fun constellationNodesStayOnTheStageWithRoomForLabels() {
        for (n in 3..7) (0 until n).forEach { i ->
            val (x, y) = SkinPlusRules.constellationNode(i, n)
            val r = SkinPlusRules.C_NODE_SEL / 2
            assertTrue(x - r >= 0f && x + r <= SkinPlusRules.C_W)
            assertTrue(y - r >= 60f && y + r + 30f <= SkinPlusRules.C_H) // under the status bar, label room at the bottom
        }
        assertEquals(354f to 171f, SkinPlusRules.constellationNode(0, 5)) // Car at the top
    }

    @Test fun onlyTheNearHalfOfAnOrbitPassesInFrontAndItStaysBelowTheFace() {
        val o = SkinPlusRules.C_ORBITS.single { it.front }
        val near = SkinPlusRules.orbitPoints(o, true)
        // Across the face's columns (about 35-55 % of the width) the near half runs well below eye height (~41 %).
        near.filter { (x, _) -> x in 250f..390f }.forEach { (_, y) -> assertTrue(y > SkinPlusRules.C_H * 0.55f) }
        val far = SkinPlusRules.orbitPoints(o, false); assertTrue(far[far.size / 2].second < o.cy && near[near.size / 2].second > o.cy) // far half above, near half below
    }

    @Test fun aWaistUpFigureFillsTheStageWithItsHeadLeftOfCentre() {
        val b = FigureBounds.B(68, 9, 842, 1109, 330, 900, 1125)
        val (src, d) = FigureBounds.place(b, 709f, 799f, FigureCrop.WAIST)
        assertEquals(listOf(68, 9, 774, 1100), src.toList())
        assertEquals((799 * FigureBounds.WAIST_TOP).toInt(), d[1])
        assertTrue(d[3] > 799 - d[1]) // waist-up: the legs run past the frame, which clips and fades them
        val head = d[0] + (330 - 68) * d[2] / 774f
        assertTrue("${d.toList()}", head in 709 * 0.30f - 1..709 * 0.70f + 1)
        // A very wide creature is shrunk to fit.
        val (_, w) = FigureBounds.place(FigureBounds.B(0, 300, 1000, 600, 500, 1000, 1000), 709f, 799f, FigureCrop.WAIST)
        assertTrue(w[2] <= 709 * FigureBounds.WAIST_MAX_W + 1)
    }
}

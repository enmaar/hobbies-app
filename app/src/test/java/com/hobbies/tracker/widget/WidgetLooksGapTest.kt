package com.hobbies.tracker.widget

import com.hobbies.tracker.data.Moment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Test-gap pass 2 (tests only): WidgetLooks' pure parts. A look a widget doesn't offer draws (and counts) as Cozy dark,
 * the evidence counters the Hobbies Test hook reads, and the D461 rule that only the car pick hides +1 while driving.
 * (The picture-byte fallback itself needs real bitmaps; WidgetStyle.effective covers its rule in WidgetLabTest.)
 */
class WidgetLooksGapTest {
    @Before fun setUp() { WidgetLooks.reset(); WidgetLooks.capOverride = null }
    @After fun tearDown() { WidgetLooks.reset(); WidgetLooks.capOverride = null }

    @Test fun aLookTheWidgetDoesNotOfferDrawsAndCountsAsCozy() {
        assertEquals(WidgetStyle.COZY, WidgetLooks.draw(WidgetKind.STREAK, WidgetStyle.COVER, emptyList()))
        assertEquals(1, WidgetLooks.renders["streak:cozy"])
        assertEquals(null, WidgetLooks.renders["streak:cover"])
        assertEquals(0, WidgetLooks.fallbacks)
    }

    @Test fun everyOfferedLookDrawsAsItselfWithoutPictures() {
        for (k in WidgetKind.entries) for (s in k.looks) {
            assertEquals("$k $s", s, WidgetLooks.draw(k, s, emptyList()))
            assertEquals(1, WidgetLooks.renders["${k.key}:${s.key}"])
        }
        assertEquals(0, WidgetLooks.fallbacks)
        // Minimal sends no pictures: its payload is recorded as 0.
        assertEquals(0L, WidgetLooks.payload["now:minimal"])
    }

    @Test fun rendersAccumulateAndResetClearsEverything() {
        repeat(3) { WidgetLooks.draw(WidgetKind.NOW, WidgetStyle.GLASS, emptyList()) }
        WidgetLooks.countPlus(true); WidgetLooks.countPlus(false); WidgetLooks.countPlus(false)
        assertEquals(3, WidgetLooks.renders["now:glass"])
        assertEquals(1, WidgetLooks.plusShown); assertEquals(2, WidgetLooks.plusHidden)
        HeroSceneEvidence.payload = 5; HeroSceneEvidence.lastError = "x"
        WidgetLooks.reset()
        assertTrue(WidgetLooks.renders.isEmpty()); assertTrue(WidgetLooks.payload.isEmpty())
        assertEquals(0, WidgetLooks.plusShown); assertEquals(0, WidgetLooks.plusHidden); assertEquals(0, WidgetLooks.fallbacks)
        assertEquals(0L, HeroSceneEvidence.payload); assertEquals("none", HeroSceneEvidence.lastError)
    }

    @Test fun theCapOverrideOnlyLowersTheCapWhileSet() {
        val normal = WidgetLooks.cap()
        WidgetLooks.capOverride = 1000
        assertEquals(1000L, WidgetLooks.cap())
        WidgetLooks.capOverride = null
        assertEquals(normal, WidgetLooks.cap())
        assertEquals(WidgetPayload.CAP_BYTES.toLong(), normal)
    }

    @Test fun onlyTheCarPickHidesPlusOneWhileDriving() {
        for (m in Moment.entries) {
            assertTrue("$m parked", WidgetLooks.showPlus(m, driving = false))
            assertEquals("$m driving", m != Moment.CAR, WidgetLooks.showPlus(m, driving = true))
        }
    }

    @Test fun noPicturesMeansNoBytes() {
        assertEquals(0L, WidgetLooks.distinctBytes(emptyList()))
        assertEquals(0L, WidgetLooks.distinctBytes(listOf(null, null)))
        assertFalse(WidgetLooks.sampleUsed)
    }
}

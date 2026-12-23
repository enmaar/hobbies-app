package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.Moment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Motion VI.2 (D873): the loop seam, the recipe order and the supplied placement numbers. */
class Vi2FxTest {
    @Test fun loopIsExactlyEightSecondsWithAClosedSeam() {
        assertEquals(0f, Vi2Fx.loop(8f), 1e-5f)
        assertEquals(Vi2Fx.loop(1.25f), Vi2Fx.loop(9.25f), 1e-4f)
        assertEquals(0f, Vi2Fx.loop(0f), 0f)
        assertTrue(Vi2Fx.loop(7.999f) < 8f)
    }

    @Test fun recipeNoiseIsDeterministicAndInRange() {
        for (i in 0..500) {
            val r = Vi2Fx.rnd(i)
            assertTrue(r in 0.0..1.0)
            assertEquals(r, Vi2Fx.rnd(i), 0.0)
        }
    }

    @Test fun momentsMapToTheRecipeOrderAndKoboHasNoPicture() {
        assertEquals(0, Vi2Fx.index(Moment.CAR)); assertEquals(1, Vi2Fx.index(Moment.QUICK)); assertEquals(2, Vi2Fx.index(Moment.DECK))
        assertEquals(3, Vi2Fx.index(Moment.BIG_SCREEN)); assertEquals(4, Vi2Fx.index(Moment.BEDTIME)); assertEquals(-1, Vi2Fx.index(Moment.KOBO))
    }

    @Test fun placementsAreTheSuppliedOnes() {
        // placements.json: Archipelago Car already includes the 85 % reduction (never applied twice).
        assertEquals(listOf(199.875, 342.125, 310.25, 233.75), Vi2Place.ISLES[0].toList())
        assertEquals(listOf(-4.0, 236.0, 224.0, 184.0), Vi2Place.ISLES[3].toList()) // TV runs 4 units off the left edge
        assertEquals(listOf(549.0, 259.0, 128.0, 116.0), Vi2Place.arena(1).toList())
        assertEquals(138.0, Vi2Place.orbitD(1), 0.0)
        assertEquals(130.0, Vi2Place.orbitD(0), 0.0)
    }

    @Test fun orbitRingsSitOnTheExistingConstellationNodes() {
        // The VI.2 ring centres are the approved Constellation node places (D840): nothing moves.
        for (i in 0 until 5) {
            val (x, y) = SkinPlusRules.constellationNode(i, 5)
            assertEquals(x.toDouble(), Vi2Fx.RINGS[i][0], 1.5)
            assertEquals(y.toDouble(), Vi2Fx.RINGS[i][1], 1.5)
        }
    }
}

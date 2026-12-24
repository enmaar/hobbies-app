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
        // Placements: Archipelago Car already includes the 85 % reduction (never applied twice).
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

    @Test fun archipelagoPicturesKeepTheirPlaceAndNeverStretch() {
        // Own place on a 709 x 660 stage: exactly the supplied rectangle.
        val own = Vi2Place.fit(Vi2Place.ISLES[0], 0, 1f, 1f)
        assertEquals(listOf(199.875f, 342.125f, 310.25f, 233.75f), own.toList())
        // The Car on the Manga place (owner's order): fits inside, own proportions, on the same base line and centre.
        val slot = Vi2Place.ISLES[1]
        val moved = Vi2Place.fit(slot, 0, 1f, 1f)
        assertEquals(310.25 / 233.75, (moved[2] / moved[3]).toDouble(), 1e-3)
        assert(moved[2] <= slot[2] + 1e-3 && moved[3] <= slot[3] + 1e-3)
        assertEquals((slot[1] + slot[3]).toFloat(), moved[1] + moved[3], 1e-3f)
        assertEquals((slot[0] + slot[2] / 2).toFloat(), moved[0] + moved[2] / 2, 1e-3f)
        // A taller stage moves places by the height fraction; sizes follow the width only.
        val tall = Vi2Place.fit(Vi2Place.ISLES[0], 0, 1f, 1.2f)
        assertEquals(233.75f, tall[3], 1e-3f)
        assertEquals(((342.125 + 233.75) * 1.2).toFloat(), tall[1] + tall[3], 1e-2f)
    }

    @Test fun lightCachesMakeOneValuePerKeyAndKeepThem() {
        // D940: the halo brushes and stroke widths are looked up without boxing; each key is made once and kept.
        var made = 0
        val cache = ColorCache { c -> made++; c.value }
        val colors = listOf(Vi2Fx.SUN, Vi2Fx.ICE, Vi2Fx.VIOLET, Vi2Fx.GOLD, Vi2Fx.WHITE, androidx.compose.ui.graphics.Color(0xFF123456),
            androidx.compose.ui.graphics.Color(0xFF654321), androidx.compose.ui.graphics.Color(0x80FFFFFF), androidx.compose.ui.graphics.Color(0xFF000001), androidx.compose.ui.graphics.Color.Red)
        repeat(3) { for (c in colors) assertEquals(c.value, cache[c]) }
        assertEquals(colors.size, made)
        var widths = 0
        val f = FloatCache { w -> widths++; w * 2 }
        repeat(3) { for (w in listOf(1.25f, 2f, 0.5f, 3f, 4f, 1.25f)) assertEquals(w * 2, f[w], 0f) }
        assertEquals(5, widths)
    }
}

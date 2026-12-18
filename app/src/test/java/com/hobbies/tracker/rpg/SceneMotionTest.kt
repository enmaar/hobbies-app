package com.hobbies.tracker.rpg

import com.hobbies.tracker.ui.fx.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** D146 free motion test (P4-10m): the living Hero scene's numbers. */
class SceneMotionTest {
    private val gentle = SceneMotion.tuning(SceneStyle.GENTLE, MotionLevel.FULL)!!
    private val lively = SceneMotion.tuning(SceneStyle.LIVELY, MotionLevel.FULL)!!
    private val times = (0..2400).map { it * 0.05f } // two minutes in 50 ms steps

    @Test fun stillMeansTheOldPicture() {
        assertNull(SceneMotion.tuning(SceneStyle.STILL, MotionLevel.FULL))
        assertNull(SceneMotion.tuning(SceneStyle.STILL, MotionLevel.CALM))
    }

    @Test fun onlyAnAllowedBuildShowsTheLivingScene() {
        assertEquals(SceneStyle.STILL, SceneMotion.effective(SceneStyle.LIVELY, allowed = false))
        assertEquals(SceneStyle.STILL, SceneMotion.effective(SceneStyle.GENTLE, allowed = false))
        assertEquals(SceneStyle.STILL, SceneMotion.effective(SceneStyle.CINEMATIC, allowed = false))
        assertEquals(SceneStyle.CINEMATIC, SceneMotion.effective(SceneStyle.CINEMATIC, allowed = true))
        assertEquals(SceneStyle.LIVELY, SceneMotion.effective(SceneStyle.LIVELY, allowed = true))
    }

    @Test fun removeAnimationsGivesOneStillFrameWithTheSameLook() {
        for (s in listOf(SceneStyle.GENTLE, SceneStyle.LIVELY, SceneStyle.CINEMATIC)) {
            val full = SceneMotion.tuning(s, MotionLevel.FULL)!!
            val off = SceneMotion.tuning(s, MotionLevel.OFF)!!
            assertEquals(0f, off.speed)
            assertEquals(full.copy(speed = 0f), off)
        }
    }

    @Test fun nightAndDrivingAreCalmerNeverLivelier() {
        for (s in listOf(SceneStyle.GENTLE, SceneStyle.LIVELY, SceneStyle.CINEMATIC)) {
            val full = SceneMotion.tuning(s, MotionLevel.FULL)!!
            val calm = SceneMotion.tuning(s, MotionLevel.CALM)!!
            assertTrue(calm.speed < full.speed)
            assertTrue(calm.breath < full.breath)
            assertTrue(calm.camera < full.camera)
            assertTrue(calm.particles < full.particles)
            assertTrue(calm.rays < full.rays)
            assertTrue(calm.rim <= full.rim && calm.grade <= full.grade)
        }
    }

    @Test fun livelyIsStrongerThanGentle() {
        assertTrue(lively.breath > gentle.breath && lively.camera > gentle.camera && lively.particles > gentle.particles)
        assertTrue(lively.farBlur > gentle.farBlur && lively.foreground && !gentle.foreground)
    }

    @Test fun breathingStaysSmall() {
        for (tun in listOf(gentle, lively)) for (t in times) {
            val (sx, sy) = SceneMotion.heroScale(t, tun)
            assertTrue("x $sx", abs(sx - 1f) <= 0.01f)
            assertTrue("y $sy", abs(sy - 1f) <= 0.015f)
            assertTrue("sway", abs(SceneMotion.sway(t, tun)) <= 0.6f)
        }
    }

    @Test fun theCameraNeverShowsAnEdge() {
        // The far layer slides at most FAR * drift; the base zoom must cover the strongest slide of any layer that
        // fills the picture (far background) with room to spare.
        for (tun in listOf(gentle, lively)) for (t in times) {
            val (cx, cy) = SceneMotion.camera(t, tun)
            val z = SceneMotion.zoom(t, tun)
            val margin = (z - 1f) / 2f / z
            assertTrue("x at $t", abs(cx) * SceneMotion.FAR <= margin)
            assertTrue("y at $t", abs(cy) * SceneMotion.FAR <= margin)
            assertTrue(z >= SceneMotion.BASE_ZOOM && z <= 1.06f)
        }
    }

    @Test fun motionIsSmoothNoJumps() {
        for (tun in listOf(gentle, lively)) for (i in 1 until times.size) {
            val a = SceneMotion.camera(times[i - 1], tun); val b = SceneMotion.camera(times[i], tun)
            assertTrue(abs(a.first - b.first) < 0.001f && abs(a.second - b.second) < 0.001f)
            assertTrue(abs(SceneMotion.breath(times[i]) - SceneMotion.breath(times[i - 1])) < 0.08f)
        }
    }

    @Test fun particlesStayInsideAndAreRepeatable() {
        for (sky in listOf("dawn", "day", "dusk", "night")) for (i in 0 until lively.particles) for (t in times.filterIndexed { k, _ -> k % 20 == 0 }) {
            val m = SceneMotion.mote(i, t, sky)
            assertTrue("$sky $i x ${m.x}", m.x in 0f..1f)
            assertTrue("$sky $i y ${m.y}", m.y in 0f..1f)
            assertTrue(m.alpha in 0f..1f && m.size > 0f)
            assertEquals(m, SceneMotion.mote(i, t, sky)) // the same moment always draws the same frame
        }
    }

    @Test fun particlesActuallyMove() {
        val a = SceneMotion.mote(3, 0f, "night"); val b = SceneMotion.mote(3, 2f, "night")
        assertNotEquals(a.x to a.y, b.x to b.y)
        val d1 = SceneMotion.mote(4, 0f, "day"); val d2 = SceneMotion.mote(4, 3f, "day")
        assertTrue(d2.y != d1.y) // dust rises
    }

    @Test fun firefliesAtDuskAndNightDustByDay() {
        assertTrue(SceneMotion.fireflies("dusk") && SceneMotion.fireflies("night"))
        assertFalse(SceneMotion.fireflies("day") || SceneMotion.fireflies("dawn"))
        // Fireflies keep low (over the ground), dust can be anywhere in the light.
        for (i in 0 until 30) assertTrue(SceneMotion.mote(i, 5f, "night").y >= 0.38f)
    }

    @Test fun lightComesFromTheRightSidePerSky() {
        assertTrue(SceneMotion.light("dawn").x < 0.5f && SceneMotion.light("day").x < 0.5f)
        assertTrue(SceneMotion.light("dusk").x > 0.5f && SceneMotion.light("night").x > 0.5f)
        assertFalse(SceneMotion.light("night").warm)
        assertTrue(SceneMotion.light("night").strength < SceneMotion.light("day").strength)
        assertEquals(SceneMotion.light("night"), SceneMotion.light("anything else"))
    }

    @Test fun raysStayInRange() {
        for (tun in listOf(gentle, lively)) for (i in 0 until 5) for (t in times) {
            val a = SceneMotion.rayAlpha(i, t, tun)
            assertTrue(a in 0f..tun.rays)
        }
    }

    @Test fun frameCapIsAboutThirtyPerSecond() {
        val step = 1_000_000_000L / 60 // a 60 Hz screen
        var last = 0L; var drawn = 0
        for (k in 1..600) { val now = k * step; if (SceneMotion.frameDue(now, last)) { last = now; drawn++ } }
        assertTrue("drawn $drawn in 10 s", drawn in 290..310)
        assertTrue(SceneMotion.frameDue(5L, 0L)) // the first frame is always drawn
    }

    @Test fun theLoopSleepsBetweenFramesOnFastScreens() {
        // The frame loop: wait for a screen refresh, draw if due, then sleep FRAME_SLEEP_MS. On 60, 90 and 120 Hz
        // screens it must still draw about 30 frames a second and must not wake on (nearly) every refresh.
        for (hz in listOf(60, 90, 120)) {
            val step = 1_000_000_000L / hz
            var now = 0L; var last = 0L; var drawn = 0; var wakes = 0
            val end = 10_000_000_000L
            while (now < end) {
                now = (now / step + 1) * step // the next refresh
                wakes++
                if (SceneMotion.frameDue(now, last)) { last = now; drawn++ }
                now += SceneMotion.FRAME_SLEEP_MS * 1_000_000L
            }
            assertTrue("$hz Hz drew $drawn", drawn in 270..310)
            assertTrue("$hz Hz woke $wakes times for $drawn frames", wakes <= drawn * 13 / 10)
        }
        assertTrue(SceneMotion.FRAME_SLEEP_MS in 1L until 1000L / SceneMotion.FPS)
    }

    @Test fun stylesCycleForTheTestChips() {
        assertEquals(SceneStyle.GENTLE, SceneStyle.STILL.next())
        assertEquals(SceneStyle.LIVELY, SceneStyle.GENTLE.next())
        assertEquals(SceneStyle.CINEMATIC, SceneStyle.LIVELY.next())
        assertEquals(SceneStyle.STILL, SceneStyle.CINEMATIC.next())
    }

    private val cine = SceneMotion.tuning(SceneStyle.CINEMATIC, MotionLevel.FULL)!!

    @Test fun cinematicIsTheBoldFinishOnLivelysMotion() {
        // Same movement as Lively (breathing, camera), a much stronger lens blur, haze, grade, bokeh and a thicker front.
        assertEquals(lively.breath, cine.breath); assertEquals(lively.camera, cine.camera); assertEquals(lively.particles, cine.particles)
        assertTrue(cine.farBlur > lively.farBlur * 1.5f)
        assertTrue(cine.haze > 0f && cine.tone > 0f && cine.bokeh > 0 && cine.foreground)
        assertTrue(cine.frontTop < lively.frontTop && cine.vignette > lively.vignette && cine.rays >= lively.rays)
        // The older looks keep their finish exactly (no haze, tone or bokeh).
        for (t in listOf(gentle, lively)) assertTrue(t.haze == 0f && t.tone == 0f && t.bokeh == 0 && t.frontTop == 0.86f)
    }

    @Test fun cinematicCalmsDownAtNightAndWhileDriving() {
        val calm = SceneMotion.tuning(SceneStyle.CINEMATIC, MotionLevel.CALM)!!
        assertTrue(calm.bokeh < cine.bokeh && calm.speed < cine.speed && calm.rays < cine.rays)
        assertEquals(cine.copy(speed = 0f), SceneMotion.tuning(SceneStyle.CINEMATIC, MotionLevel.OFF))
    }

    @Test fun bokehNeverCoversTheHeroAndStaysInside() {
        for (i in 0 until 20) for (t in times.filterIndexed { k, _ -> k % 40 == 0 }) {
            val b = SceneMotion.bokeh(i, t)
            // The whole disc (centre minus radius, radius in widths for the 720x400 scene, the widest drift and the
            // camera zoom) stays right of the hero, who never reaches past ~0.42 of the width.
            val radiusW = b.size * SceneMotion.BOKEH_RADIUS * 400f / 720f
            assertTrue("bokeh $i at $t touches the hero: ${b.x} r=$radiusW", b.x - radiusW > 0.42f * SceneMotion.BASE_ZOOM)
            assertTrue(b.x in 0f..1f && b.y in 0f..1f && b.alpha in 0f..0.5f && b.size in 0.009f..0.025f)
            assertEquals(b, SceneMotion.bokeh(i, t))
        }
        assertNotEquals(SceneMotion.bokeh(2, 0f), SceneMotion.bokeh(2, 6f))
    }

    @Test fun splitToneIsANoOpAtZeroAndLeansVioletInShadowsWarmInHighlights() {
        fun apply(m: FloatArray, r: Float, g: Float, b: Float): FloatArray =
            FloatArray(3) { row -> m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 4] }
        val id = SceneMotion.splitTone(0f)
        assertEquals(listOf(100f, 150f, 200f), apply(id, 100f, 150f, 200f).toList())
        assertEquals(1f, id[18])
        val m = SceneMotion.splitTone(1f)
        val dark = apply(m, 0f, 0f, 0f)
        assertTrue("shadows lean violet", dark[2] > dark[1] && dark[0] > dark[1])
        val light = apply(m, 255f, 255f, 255f)
        assertTrue("highlights lean warm", light[0] > light[2])
        // Small: never more than about 10 % of the range.
        for (v in dark + light.map { it - 255f }) assertTrue(kotlin.math.abs(v) <= 26f)
    }

    // P6-12 (D711): battery saver = fewer particles and light dots, softer rays, half the frames; the look stays.
    @Test fun batterySaverIsCalmerWithTheSameLook() {
        for (s in listOf(SceneStyle.GENTLE, SceneStyle.LIVELY, SceneStyle.CINEMATIC)) {
            for (level in listOf(MotionLevel.FULL, MotionLevel.CALM, MotionLevel.OFF)) {
                val t = SceneMotion.tuning(s, level)!!
                val b = SceneMotion.saver(t)
                assertTrue(b.particles <= t.particles * 2 / 5 && b.particles < t.particles.coerceAtLeast(1))
                assertEquals(0, b.bokeh)
                assertTrue(b.rays <= t.rays * 0.5f + 1e-6f)
                // Nothing that is baked into the layers or moves the clock changes: no rebuild, a still frame stays still.
                assertEquals(t.copy(particles = b.particles, bokeh = 0, rays = b.rays), b)
                assertEquals(t.speed, b.speed)
            }
        }
    }

    @Test fun batterySaverHalvesTheFrameCap() {
        assertEquals(SceneMotion.FPS / 2, SceneMotion.SAVER_FPS)
        assertEquals(SceneMotion.FRAME_SLEEP_MS, SceneMotion.frameSleepMs(SceneMotion.FPS))
        val ms = 1_000_000L
        // 30 fps: a frame every ~33 ms; 15 fps: not before ~65 ms.
        assertTrue(SceneMotion.frameDue(1_000 * ms + 33 * ms, 1_000 * ms))
        assertFalse(SceneMotion.frameDue(1_000 * ms + 33 * ms, 1_000 * ms, SceneMotion.SAVER_FPS))
        assertTrue(SceneMotion.frameDue(1_000 * ms + 66 * ms, 1_000 * ms, SceneMotion.SAVER_FPS))
        assertTrue(SceneMotion.frameDue(5 * ms, 0L, SceneMotion.SAVER_FPS)) // the first frame is always due
        assertTrue(SceneMotion.frameSleepMs(SceneMotion.SAVER_FPS) > SceneMotion.FRAME_SLEEP_MS)
    }
}

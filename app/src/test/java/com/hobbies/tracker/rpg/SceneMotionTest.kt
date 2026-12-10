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
        assertEquals(SceneStyle.LIVELY, SceneMotion.effective(SceneStyle.LIVELY, allowed = true))
    }

    @Test fun removeAnimationsGivesOneStillFrameWithTheSameLook() {
        for (s in listOf(SceneStyle.GENTLE, SceneStyle.LIVELY)) {
            val full = SceneMotion.tuning(s, MotionLevel.FULL)!!
            val off = SceneMotion.tuning(s, MotionLevel.OFF)!!
            assertEquals(0f, off.speed)
            assertEquals(full.copy(speed = 0f), off)
        }
    }

    @Test fun nightAndDrivingAreCalmerNeverLivelier() {
        for (s in listOf(SceneStyle.GENTLE, SceneStyle.LIVELY)) {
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
        assertEquals(SceneStyle.STILL, SceneStyle.LIVELY.next())
    }
}

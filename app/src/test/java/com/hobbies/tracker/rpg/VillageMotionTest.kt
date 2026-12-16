package com.hobbies.tracker.rpg

import com.hobbies.tracker.rpg.VillageMotion.STRIP_W
import com.hobbies.tracker.rpg.VillageMotion.VIEW_W
import com.hobbies.tracker.ui.screens.SettingsRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** P6-05p village proof (D255/D256): the village's rules, without Android. */
class VillageMotionTest {

    @Test fun the_strip_is_three_screens_and_the_camera_never_shows_an_edge() {
        assertEquals(3 * VIEW_W, STRIP_W, 0f)
        assertEquals(0f, VillageMotion.cameraFor(0f), 0f)
        assertEquals(STRIP_W - VIEW_W, VillageMotion.cameraFor(STRIP_W), 0f)
        assertEquals(STRIP_W / 2 - VIEW_W / 2, VillageMotion.cameraFor(STRIP_W / 2), 0f)
        // Every layer is wide enough for the camera's whole range at its depth.
        for (d in listOf(VillageMotion.SKY, VillageMotion.FAR, VillageMotion.MID, VillageMotion.NEAR)) {
            val maxShift = VillageMotion.layerShift(STRIP_W - VIEW_W, d)
            assertTrue("depth $d", maxShift + VIEW_W <= VillageMotion.layerWidth(d) + 0.01f)
        }
        // Parallax order: sky slowest, foreground fastest.
        assertTrue(VillageMotion.SKY < VillageMotion.FAR && VillageMotion.FAR < VillageMotion.MID && VillageMotion.MID < VillageMotion.NEAR)
    }

    @Test fun the_camera_follows_smoothly_and_settles() {
        var cam = 0f
        val target = 900f
        var last = cam
        repeat(240) { cam = VillageMotion.follow(cam, target, 1f / 30f); assertTrue(cam >= last); assertTrue(cam <= target); last = cam }
        assertEquals(target, cam, 0.01f)
        // Frame-rate independent: one 0.2 s step lands near ten 0.02 s steps.
        val big = VillageMotion.follow(0f, 100f, 0.2f)
        var small = 0f; repeat(10) { small = VillageMotion.follow(small, 100f, 0.02f) }
        assertEquals(big, small, 0.5f)
        assertEquals(5f, VillageMotion.follow(5f, 100f, 0f), 0f)
    }

    @Test fun the_hero_walks_to_a_tap_and_arrives_exactly_without_overshoot() {
        var w = VillageMotion.Walker(500f, VillageMotion.clampTarget(800f), 1f, 0f)
        var steps = 0
        while (w.walking && steps < 1000) {
            val before = w.x
            w = VillageMotion.step(w, 1f / 30f)
            assertTrue(w.x >= before && w.x <= 800f)
            steps++
        }
        assertEquals(800f, w.x, 0f)
        assertFalse(w.walking)
        // About (300 / speed) seconds of frames.
        assertEquals(300f / VillageMotion.WALK_SPEED * 30f, steps.toFloat(), 2f)
        // Walking left faces left; the stride advances with distance.
        val left = VillageMotion.step(VillageMotion.Walker(800f, 600f, 1f, 0f), 0.5f)
        assertEquals(-1f, left.facing, 0f)
        assertEquals(VillageMotion.WALK_SPEED * 0.5f / VillageMotion.STRIDE, left.phase, 0.001f)
        // A big frame gap never overshoots.
        assertEquals(600f, VillageMotion.step(VillageMotion.Walker(610f, 600f, 1f, 0f), 5f).x, 0f)
    }

    @Test fun taps_outside_the_strip_are_clamped_and_motion_off_simply_arrives() {
        assertEquals(VillageMotion.EDGE, VillageMotion.clampTarget(-500f), 0f)
        assertEquals(STRIP_W - VillageMotion.EDGE, VillageMotion.clampTarget(99_999f), 0f)
        val w = VillageMotion.arrive(VillageMotion.Walker(1000f, 400f, 1f, 3f))
        assertEquals(400f, w.x, 0f); assertEquals(-1f, w.facing, 0f); assertFalse(w.walking)
    }

    @Test fun walking_bobs_and_standing_breathes() {
        val walk = VillageMotion.Walker(100f, 900f, 1f, 0f)
        val lifts = (0 until 40).map { VillageMotion.body(walk.copy(phase = it * 0.05f), 0f).dy }
        assertTrue("the hero lifts on each step", lifts.min() < -3f && lifts.max() <= 0.001f)
        val stand = VillageMotion.Walker(100f, 100f, 1f, 0f)
        val sy = (0 until 40).map { VillageMotion.body(stand, it * 0.2f).sy }
        assertTrue("breathing", sy.max() - sy.min() > 0.01f)
        assertEquals(0f, VillageMotion.body(stand, 1f).dy, 0f)
    }

    @Test fun the_tour_goes_end_to_end_and_back() {
        val atStart = VillageMotion.Walker(200f, 200f, 1f, 0f)
        assertTrue(VillageMotion.tourTarget(atStart) > STRIP_W * 0.8f)
        val atEnd = VillageMotion.Walker(STRIP_W - 200f, STRIP_W - 200f, 1f, 0f)
        assertTrue(VillageMotion.tourTarget(atEnd) < STRIP_W * 0.2f)
        // While walking, the target stays.
        assertEquals(700f, VillageMotion.tourTarget(VillageMotion.Walker(200f, 700f, 1f, 0f)), 0f)
    }

    @Test fun companions_follow_behind_the_hero_and_settle_facing_him() {
        var f = VillageMotion.Follower(300f, 1f, false)
        val hero = VillageMotion.Walker(1000f, 1000f, 1f, 0f)
        repeat(300) { f = VillageMotion.follow(f, hero, 70f, 1f / 30f) }
        assertEquals(930f, f.x, 1f)
        assertFalse(f.moving)
        assertEquals(1f, f.facing, 0f) // the hero is to its right
        // Walking left: it trails on the right side.
        val heroLeft = VillageMotion.Walker(1000f, 500f, -1f, 0f)
        var g = VillageMotion.Follower(1000f, 1f, false)
        repeat(300) { g = VillageMotion.follow(g, heroLeft, 70f, 1f / 30f) }
        assertEquals(1070f, g.x, 1f)
        // Never past the strip's ends.
        var e = VillageMotion.Follower(0f, 1f, false)
        repeat(300) { e = VillageMotion.follow(e, VillageMotion.Walker(VillageMotion.EDGE, VillageMotion.EDGE, 1f, 0f), 200f, 1f / 30f) }
        assertTrue(e.x >= VillageMotion.EDGE - 30f - 0.01f)
    }

    @Test fun the_crowd_is_deterministic_stays_on_the_strip_and_some_walk() {
        val a = (0 until 500).map { VillageMotion.villager(it, 12.5f) }
        val b = (0 until 500).map { VillageMotion.villager(it, 12.5f) }
        assertEquals(a, b)
        assertTrue(a.all { it.x in 20f..STRIP_W - 20f && it.lane in 0f..1f })
        val walking = a.count { it.walking }
        assertTrue("some walk, some stand ($walking)", walking in 100..450)
        // A walking villager really moves over time.
        val mover = (0 until 50).first { VillageMotion.villager(it, 0f).walking }
        assertTrue(abs(VillageMotion.villager(mover, 0f).x - VillageMotion.villager(mover, 1f).x) > 1f)
        // Spread along the whole strip (each third has a share).
        for (third in 0 until 3) assertTrue(a.count { (it.x / (STRIP_W / 3)).toInt().coerceAtMost(2) == third } > 100)
    }

    @Test fun culling_keeps_only_what_is_near_the_view() {
        val cam = 720f
        assertTrue(VillageMotion.visible(cam + 10f, 30f, cam))
        assertTrue(VillageMotion.visible(cam - VillageMotion.CULL_MARGIN - 20f, 30f, cam)) // in the margin
        assertFalse(VillageMotion.visible(cam - VillageMotion.CULL_MARGIN - 31f, 30f, cam))
        assertFalse(VillageMotion.visible(cam + VIEW_W + VillageMotion.CULL_MARGIN + 31f, 30f, cam))
        // With 500 villagers, roughly half or more are skipped from any camera spot (the view is a third of the strip).
        val visible = (0 until 500).count { VillageMotion.visible(VillageMotion.villager(it, 3f).x, 30f, cam) }
        assertTrue("visible $visible", visible in 100..300)
    }

    @Test fun lanes_put_the_back_further_up_and_smaller() {
        assertTrue(VillageMotion.laneY(0f) < VillageMotion.laneY(1f))
        assertTrue(VillageMotion.laneScale(0f) < VillageMotion.laneScale(1f))
        assertEquals(1f, VillageMotion.laneScale(1f), 0f)
        assertEquals(VillageMotion.laneY(1f), VillageMotion.laneY(5f), 0f)
    }

    @Test fun weather_is_fictional_seeded_by_date_and_mostly_clear() {
        assertEquals(VillageMotion.weatherFor(20_000L), VillageMotion.weatherFor(20_000L))
        val year = (0L until 365L).map { VillageMotion.weatherFor(20_000L + it) }
        val clear = year.count { it == VillageMotion.Weather.CLEAR }
        assertTrue("clear $clear", clear in 140..230)
        assertTrue(VillageMotion.Weather.entries.all { w -> year.any { it == w } })
        for (i in 0 until 30) for (t in listOf(0f, 3.3f, 100f)) {
            val p = VillageMotion.petal(i, t); val r = VillageMotion.rain(i, t)
            assertTrue(p.x in 0f..1f && p.y in 0f..1f && r.x in 0f..1f && r.y in 0f..1f)
        }
    }

    @Test fun particles_are_anchored_to_the_world() {
        assertEquals(0.5f, VillageMotion.anchored(0.5f, 0f, 1f), 1e-6f)
        // Moving the camera one view to the right shifts a mid-depth mote by a whole view (wraps to the same spot).
        assertEquals(0.5f, VillageMotion.anchored(0.5f, VIEW_W, 1f), 1e-4f)
        assertEquals(0.25f, VillageMotion.anchored(0.5f, VIEW_W / 4, 1f), 1e-4f)
        assertEquals(0.9f, VillageMotion.wrap(-0.1f), 1e-6f)
    }

    @Test fun places_use_derived_ids_the_home_is_central_and_the_gate_at_the_east_end() {
        val p = VillageMotion.places(12)
        assertEquals(p.size, p.map { it.id }.toSet().size)
        assertTrue(p.all { it.id.startsWith("bld:") || it.id.startsWith("dec:") || it.id.startsWith("rgn:") })
        val home = p.single { it.kind == VillageMotion.Kind.HOME }
        assertEquals(STRIP_W / 2, home.x, 0f); assertEquals(9, home.tier) // tier clamped
        val gate = p.single { it.kind == VillageMotion.Kind.GATE }
        assertTrue(gate.x > STRIP_W * 0.85f && gate.id == "rgn:east-gate")
        assertTrue(p.all { it.x in 0f..STRIP_W })
        // The same tier gives the same village (derived, not stored).
        assertEquals(VillageMotion.places(3), VillageMotion.places(3))
    }

    @Test fun frame_stats_average_percentile_and_worst() {
        val s = VillageMotion.FrameStats(10)
        assertEquals(0f, s.avg(), 0f)
        (1..20).forEach { s.add(it.toFloat()) } // keeps the last 10: 11..20
        assertEquals(10, s.count())
        assertEquals(15.5f, s.avg(), 0.001f)
        assertEquals(20f, s.max(), 0f)
        assertEquals(19f, s.p95(), 0f)
        s.reset(); assertEquals(0, s.count())
    }

    @Test fun a_tap_lands_where_the_picture_shows_it() {
        assertEquals(0f, VillageMotion.tapToWorld(0f, 0f, 1080f), 0f)
        assertEquals(VIEW_W, VillageMotion.tapToWorld(0f, 1080f, 1080f), 0.01f)
        assertEquals(700f + VIEW_W / 2, VillageMotion.tapToWorld(700f, 540f, 1080f), 0.01f)
        assertEquals(700f, VillageMotion.tapToWorld(700f, 10f, 0f), 0f) // no size yet: nothing moves
    }

    @Test fun the_map_has_home_in_front_regions_far_and_locked_places_by_rule() {
        val open = VillageMotion.mapPlaces(4, gateLocked = false)
        val locked = VillageMotion.mapPlaces(4, gateLocked = true)
        assertEquals(open.map { it.id }, locked.map { it.id }) // derived, stable ids
        assertEquals(open.size, open.map { it.id }.toSet().size)
        val home = open.single { it.kind == VillageMotion.Kind.HOME }
        assertTrue("home is the nearest place", open.all { it === home || it.y < home.y })
        assertEquals(4, home.tier)
        assertTrue(open.all { it.x in 0f..VIEW_W && it.y in VillageMotion.HORIZON..VillageMotion.VIEW_H })
        assertTrue(locked.single { it.id == "rgn:east-gate" }.locked)
        assertFalse(open.single { it.id == "rgn:east-gate" }.locked)
        // Two regions stay locked whatever the gate chip says (spoiler wall shown at all times in the proof).
        assertEquals(2, open.count { it.locked })
        // Depth: far is smaller, near is full size.
        assertTrue(VillageMotion.depthScale(VillageMotion.HORIZON) < VillageMotion.depthScale(300f))
        assertEquals(1f, VillageMotion.depthScale(VillageMotion.VIEW_H), 1e-6f)
        assertTrue(VillageMotion.placeHeight(home) > VillageMotion.placeHeight(open.first { it.kind == VillageMotion.Kind.HOUSE }))
    }

    @Test fun a_tap_on_a_place_selects_it_and_the_nearer_place_wins() {
        val places = VillageMotion.mapPlaces(5, gateLocked = true)
        val home = places.single { it.id == "bld:home" }
        assertEquals("bld:home", VillageMotion.hit(places, home.x, home.y - VillageMotion.placeHeight(home) / 2)?.id)
        for (p in places) assertEquals(p.id, VillageMotion.hit(places, p.x, p.y - 4f)?.id)
        assertNull(VillageMotion.hit(places, 5f, 5f)) // the sky
        assertNull(VillageMotion.hit(places, home.x, home.y + 40f)) // below the home
        // An overlap: a point inside both a far region's box and the nearer cottage's box picks the cottage.
        val cottage = places.single { it.id == "bld:neighbour-west" }
        val far = places.single { it.id == "rgn:reading-hill" }
        val y = cottage.y - VillageMotion.placeHeight(cottage) + 2f
        if (y in far.y - VillageMotion.placeHeight(far)..far.y + 8f) assertEquals(cottage.id, VillageMotion.hit(places, (cottage.x + far.x) / 2, y)?.id)
    }

    @Test fun the_map_camera_pushes_in_gently_and_never_past_the_edges() {
        assertEquals(VillageMotion.MAP_HOME_CAM, VillageMotion.mapCamFor(null))
        for (p in VillageMotion.mapPlaces(5, false)) {
            val c = VillageMotion.mapCamFor(p)
            assertTrue(c.zoom > 1f && c.zoom < 1.5f)
            val halfW = VIEW_W / (2 * c.zoom); val halfH = VillageMotion.VIEW_H / (2 * c.zoom)
            assertTrue(c.fx - halfW >= -0.01f && c.fx + halfW <= VIEW_W + 0.01f)
            assertTrue(c.fy - halfH >= -0.01f && c.fy + halfH <= VillageMotion.VIEW_H + 0.01f)
        }
        var cam = VillageMotion.MAP_HOME_CAM
        val target = VillageMotion.mapCamFor(VillageMotion.mapPlaces(5, false).first())
        repeat(200) { cam = VillageMotion.follow(cam, target, 1f / 30f) }
        assertEquals(target.zoom, cam.zoom, 0.01f); assertEquals(target.fx, cam.fx, 0.1f)
    }

    @Test fun map_spirits_and_cloud_shadows_stay_on_the_ground() {
        for (i in 0 until 300) {
            val v = VillageMotion.mapVillager(i, 7f)
            val y = VillageMotion.mapLaneY(v.lane)
            assertTrue(v.x in 0f..VIEW_W && y > VillageMotion.HORIZON && y <= VillageMotion.VIEW_H)
        }
        for (i in 0 until 3) for (t in listOf(0f, 50f, 999f)) {
            val (x, y, r) = VillageMotion.cloudShadow(i, t)
            assertTrue(x in -200f..VIEW_W + 200f && y > VillageMotion.HORIZON && r > 0f)
        }
        // Clouds drift.
        assertTrue(VillageMotion.cloudShadow(0, 0f).first != VillageMotion.cloudShadow(0, 5f).first)
    }

    @Test fun the_village_page_exists_only_in_the_hobbies_test() {
        assertEquals("village", SettingsRoutes.pageKey("village", isTest = true, workshopOn = false))
        assertNull(SettingsRoutes.pageKey("village", isTest = false, workshopOn = true))
        assertFalse(SettingsRoutes.allowedRoute("settings/village", isTest = false, workshopOn = true))
    }
}

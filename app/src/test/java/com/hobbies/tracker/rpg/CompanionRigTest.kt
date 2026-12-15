package com.hobbies.tracker.rpg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** P5-08p rig proof (D217): the companion rig's rules, without Android. */
class CompanionRigTest {
    private val times = (0 until 60).map { it * 0.1f }

    @Test fun every_action_really_moves_pieces_over_time() {
        for (plan in BodyPlan.entries) for (action in CompanionAction.entries) {
            val poses = times.map { CompanionRig.pose(plan, action, it) }
            val moving = CompanionRig.parts(plan).count { part -> poses.map { it.turn[part] ?: 0f }.let { v -> (v.max() - v.min()) > 1f } }
            val bodyMoves = poses.map { listOf(it.dx, it.dy, it.sx, it.sy, it.tilt) }.distinct().size > 1
            assertTrue("$plan $action: the body moves (never a floating still)", bodyMoves)
            // Pieces turn on their joints too; sleep only breathes, every other action moves limbs.
            if (action != CompanionAction.SLEEP) assertTrue("$plan $action: at least two pieces turn", moving >= 2)
        }
    }

    @Test fun walking_moves_the_legs_or_hops_and_strolls_both_ways() {
        val quad = times.map { CompanionRig.pose(BodyPlan.QUAD, CompanionAction.WALK, it) }
        val legs = quad.map { it.turn.getValue(Part.LEG_FRONT_NEAR) }
        assertTrue(legs.max() > 20f && legs.min() < -20f)
        // Near front and far front legs swing opposite (a real gait, not all legs together).
        quad.forEach { assertEquals(-(it.turn.getValue(Part.LEG_FRONT_NEAR)), it.turn.getValue(Part.LEG_FRONT_FAR), 0.001f) }
        val stroll = (0 until 80).map { CompanionRig.pose(BodyPlan.QUAD, CompanionAction.WALK, it * 0.1f) }
        assertTrue(stroll.any { it.facing > 0 } && stroll.any { it.facing < 0 })
        assertTrue(stroll.all { abs(it.dx) <= CompanionRig.WALK_RANGE / 2 + 1e-4f })
        val bird = times.map { CompanionRig.pose(BodyPlan.BIRD, CompanionAction.WALK, it) }
        assertTrue("the bird hops off the ground", bird.minOf { it.dy } < -0.1f)
    }

    @Test fun poses_are_deterministic() {
        for (plan in BodyPlan.entries) for (action in CompanionAction.entries)
            assertEquals(CompanionRig.pose(plan, action, 2.37f), CompanionRig.pose(plan, action, 2.37f))
    }

    @Test fun sleep_closes_the_eyes_and_jump_leaves_the_ground_and_lands() {
        assertTrue(times.all { CompanionRig.pose(BodyPlan.QUAD, CompanionAction.SLEEP, it).let { p -> p.eyesClosed == 1f && p.zzz } })
        val jump = (0 until 160).map { CompanionRig.pose(BodyPlan.QUAD, CompanionAction.JUMP, it * 0.01f) }
        assertTrue(jump.minOf { it.dy } < -0.5f)
        assertEquals(0f, CompanionRig.pose(BodyPlan.QUAD, CompanionAction.JUMP, 0f).dy, 0f)
        assertTrue("signature glows at its peak", (0 until 24).maxOf { CompanionRig.pose(BodyPlan.BIRD, CompanionAction.SIGNATURE, it * 0.1f).glow } > 0.9f)
    }

    @Test fun the_look_is_the_same_in_every_form_and_stable_per_seed() {
        val a = CompanionRig.look(42L)
        assertEquals(a, CompanionRig.look(42L))
        assertNotEquals(a, CompanionRig.look(43L))
        // Forms only change shape; the look is not an input of form(), so markings and palette cannot drift.
        for (n in CompanionRig.FORM_COUNTS) {
            val shapes = (0 until n).map { CompanionRig.form(it, n) }
            assertTrue("forms grow", shapes.zipWithNext().all { (x, y) -> y.scale > x.scale && y.tail > x.tail && y.span > x.span })
            assertEquals("only the final form has the aura", listOf(1f), shapes.map { it.aura }.filter { it > 0f })
            assertEquals(shapes.last().scale, CompanionRig.form(2, 3).scale, 1e-5f)
            assertEquals(0f, shapes.first().horns, 0f)
        }
        assertTrue(a.spots.size in 3..5)
        assertEquals(0xFF000000.toInt(), a.base and 0xFF000000.toInt())
    }

    @Test fun hsv_matches_known_colours() {
        assertEquals(0xFFFF0000.toInt(), CompanionRig.hsv(0f, 1f, 1f))
        assertEquals(0xFF00FF00.toInt(), CompanionRig.hsv(120f, 1f, 1f))
        assertEquals(0xFF0000FF.toInt(), CompanionRig.hsv(240f, 1f, 1f))
        assertEquals(0xFFFFFFFF.toInt(), CompanionRig.hsv(77f, 0f, 1f))
    }

    @Test fun thresholds_put_the_final_form_only_at_a_true_finish() {
        assertEquals(listOf(0f, 0.5f, 1f), CompanionRig.thresholds(3))
        assertEquals(listOf(0f, 1f / 3, 2f / 3, 1f), CompanionRig.thresholds(4))
        for (n in CompanionRig.FORM_COUNTS) {
            assertEquals(n - 2, CompanionRig.formAt(1f, n, finished = false))
            assertEquals(n - 1, CompanionRig.formAt(0.2f, n, finished = true))
            assertEquals(0, CompanionRig.formAt(0f, n, finished = false))
        }
        assertEquals(1, CompanionRig.formAt(0.34f, 4, false))
        assertEquals(2, CompanionRig.formAt(0.7f, 4, false))
    }

    @Test fun the_evolution_clip_glows_swaps_and_ends_in_about_three_seconds() {
        val start = CompanionRig.clip(0f)
        assertEquals(0f, start.mix, 0f)
        val mid = CompanionRig.clip(CompanionRig.CLIP_S / 2)
        assertTrue(mid.glow > 0.9f && mid.mix in 0.4f..0.6f)
        assertTrue(CompanionRig.clip(CompanionRig.CLIP_S).done)
        assertEquals(1f, CompanionRig.clip(CompanionRig.CLIP_S * 0.9f).mix, 0f)
        assertEquals(3f, CompanionRig.CLIP_S, 0f)
    }

    @Test fun companions_stay_inside_the_picture() {
        // Painted hero (feet 0.24 w, height 0.74 h) and the fallback hero (0.30 w, 0.56 h) in a 720 x 400 picture.
        for ((feetX, heroH) in listOf(0.24f * 720 to 0.74f * 400, 0.30f * 720 to 0.56f * 400, 0f to 296f)) {
            for (offset in listOf(-0.62f, 0.45f, 0.95f, 3f)) {
                val unit = heroH * 0.34f
                val x = CompanionRig.place(feetX, heroH, offset, 720f, unit)
                assertTrue("left edge inside ($feetX, $offset)", x - CompanionRig.REACH * unit >= 0f)
                assertTrue("right edge inside ($feetX, $offset)", x + CompanionRig.REACH * unit <= 720f)
            }
        }
        assertEquals(50f, CompanionRig.place(0f, 1000f, 0f, 100f, 400f), 0f)
    }
}

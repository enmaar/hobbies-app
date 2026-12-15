package com.hobbies.tracker.rpg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P5-08p lab part (D313): the painted pieces' rig table in the Hobbies Test assets fits the rig. */
class CompanionArtTest {
    private val dir = listOf(File("src/debug/assets/lab/p5-08p"), File("app/src/debug/assets/lab/p5-08p")).first { it.isDirectory }
    private val specs = CompanionArt.parse(File(dir, "rig.tsv").readText())

    @Test fun eight_painted_forms_each_with_a_body_and_only_rig_parts() {
        val forms = specs.groupBy { it.form }
        assertEquals((1..4).map { "quad$it" } + (1..4).map { "bird$it" }, forms.keys.toList())
        for ((key, rows) in forms) {
            val plan = if (key.startsWith("quad")) BodyPlan.QUAD else BodyPlan.BIRD
            assertEquals("$key: one body", 1, rows.count { it.part == Part.BODY })
            assertTrue("$key: only parts of its rig", rows.all { it.part in CompanionRig.parts(plan) })
            assertEquals("$key: each part once", rows.size, rows.map { it.part }.distinct().size)
        }
    }

    @Test fun every_picture_exists_and_numbers_are_sane() {
        for (s in specs) {
            assertTrue("${s.file} exists", File(dir, s.file).isFile)
            assertTrue("${s.file}: anchor inside the picture", s.ax in 0f..1f && s.ay in 0f..1f)
            assertTrue("${s.file}: size", s.w in 0.05f..1.5f && s.h in 0.05f..1.5f)
        }
    }

    @Test fun legs_reach_the_ground_and_the_body_stands_above_it() {
        for (s in specs) {
            val bottom = s.y + (1f - s.ay) * s.h
            if (s.part.name.startsWith("LEG")) assertTrue("${s.form} ${s.part}: feet on the ground ($bottom)", bottom in -0.06f..0.02f)
            if (s.part == Part.BODY) assertTrue("${s.form}: body above the ground", bottom < 0f && s.y < -0.2f)
        }
    }

    @Test fun three_and_five_forms_reuse_the_four_paintings_from_first_to_last() {
        assertEquals(listOf("quad1", "quad2", "quad3", "quad4"), (0..3).map { CompanionArt.key(BodyPlan.QUAD, it, 4) })
        assertEquals(listOf("bird1", "bird3", "bird4"), (0..2).map { CompanionArt.key(BodyPlan.BIRD, it, 3) })
        val five = (0..4).map { CompanionArt.key(BodyPlan.QUAD, it, 5) }
        assertEquals("quad1", five.first()); assertEquals("quad4", five.last())
        assertEquals(five, five.sorted())
    }

    @Test fun a_malformed_row_is_refused() {
        var threw = false
        try { CompanionArt.parse("quad1\tBODY\tx.webp\t0\t0\n") } catch (e: IllegalArgumentException) { threw = true }
        assertTrue(threw)
    }
}

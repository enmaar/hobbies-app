package com.hobbies.tracker.ui

import com.hobbies.tracker.ui.screens.ArtLab
import com.hobbies.tracker.ui.screens.SettingsRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P4-10 Art lab: Hobbies Test-only route, picture names, boss stages, sprite frames, and the files really exist. */
class ArtLabTest {
    @Test fun artLabOnlyInHobbiesTest() {
        assertEquals("artlab", SettingsRoutes.pageKey("artlab", isTest = true, workshopOn = true))
        assertNull(SettingsRoutes.pageKey("artlab", isTest = false, workshopOn = false))
        assertTrue(SettingsRoutes.allowedRoute("settings/artlab", isTest = true, workshopOn = true))
        assertFalse(SettingsRoutes.allowedRoute("settings/artlab", isTest = false, workshopOn = false))
    }

    @Test fun generationQueueOnlyInHobbiesTest() {
        // P4-13a review B-F4: the real app never opens the Generation queue page.
        assertEquals("genqueue", SettingsRoutes.pageKey("genqueue", isTest = true, workshopOn = true))
        assertNull(SettingsRoutes.pageKey("genqueue", isTest = false, workshopOn = false))
        assertFalse(SettingsRoutes.allowedRoute("settings/genqueue", isTest = false, workshopOn = false))
    }

    @Test fun eighteenPicturesPerRunAndUnknownNamesRefused() {
        assertEquals(18, ArtLab.KEYS.size)
        assertEquals(18, ArtLab.KEYS.toSet().size)
        assertEquals("lab/p4-10/cheap-boss-1-pristine.webp", ArtLab.path("cheap", "boss-1-pristine"))
        listOf("cheap" to "../x", "rich" to "nope", "other" to "id-card").forEach { (s, k) ->
            assertTrue(runCatching { ArtLab.path(s, k) }.isFailure)
        }
    }

    @Test fun bossStages() {
        assertEquals(1, ArtLab.bossStage(100)); assertEquals(1, ArtLab.bossStage(75))
        assertEquals(2, ArtLab.bossStage(74)); assertEquals(2, ArtLab.bossStage(26))
        assertEquals(3, ArtLab.bossStage(25)); assertEquals(3, ArtLab.bossStage(1))
        assertEquals(4, ArtLab.bossStage(0)); assertEquals(4, ArtLab.bossStage(-5))
        assertEquals(listOf("boss-1-pristine", "boss-2-damaged", "boss-3-critical", "boss-4-defeated"), ArtLab.BOSS)
    }

    @Test fun spriteFramesLoop() {
        assertEquals(0, ArtLab.frameAt(0, 8, 6))
        assertEquals(1, ArtLab.frameAt(125, 8, 6))
        assertEquals(0, ArtLab.frameAt(750, 8, 6))
        assertEquals(0, ArtLab.frameAt(-1, 8, 6)); assertEquals(0, ArtLab.frameAt(500, 0, 6))
        assertEquals(0 to 192, ArtLab.frameRect(1152, 6, 0))
        assertEquals(960 to 192, ArtLab.frameRect(1152, 6, 5))
        assertEquals(960 to 192, ArtLab.frameRect(1152, 6, 9))
    }

    @Test fun everyPictureIsBundledInHobbiesTestOnly() {
        val root = listOf(File("src"), File("app/src")).first { it.isDirectory }
        ArtLab.SETS.forEach { s -> ArtLab.KEYS.forEach { k ->
            assertTrue("missing $s/$k", File(root, "debug/assets/" + ArtLab.path(s, k)).isFile)
            assertFalse("in the real app: $s/$k", File(root, "main/assets/" + ArtLab.path(s, k)).exists())
        } }
    }
}

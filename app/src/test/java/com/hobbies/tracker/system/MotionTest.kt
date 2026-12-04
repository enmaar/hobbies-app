package com.hobbies.tracker.system

import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.fx.Seen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MotionTest {
    private val hour = 3600_000L

    @Test fun drivingOnlyWhileTheCarWasConnectedRecently() {
        val now = 10 * 24 * hour
        assertFalse(Motion.driving(Settings(driveStart = 0), now))
        assertTrue(Motion.driving(Settings(driveStart = now - hour), now))
        assertFalse(Motion.driving(Settings(driveStart = now - 5 * hour), now))
    }

    @Test fun seenRemembersTheLastNumber() {
        assertNull(Seen.get("test-boss"))
        Seen.put("test-boss", 40)
        Seen.put("test-boss", 31)
        assertEquals(31, Seen.get("test-boss"))
    }

    @Test fun everyAnimationFileIsThere() {
        val dir = listOf(File("src/main/assets/fx"), File("app/src/main/assets/fx")).first { it.exists() }
        for (name in listOf("chest", "level_up", "boss_kill", "flame", "home")) {
            val text = File(dir, "$name.json").readText()
            assertTrue(name, text.startsWith("{\"v\":") && text.contains("\"layers\""))
        }
    }
}

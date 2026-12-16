package com.hobbies.tracker.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P7-09 PRIV-4: the screen-privacy flag is counted per window, and every private screen uses the one helper. */
class SecureWindowTest {
    @Test fun firstHolderSetsAndLastHolderClears() {
        val w = Any()
        assertTrue(SecureCount.acquire(w))   // Habits settings page: set
        assertFalse(SecureCount.acquire(w))  // recovery code over it: already set
        assertFalse(SecureCount.release(w))  // code layer closes: the page underneath stays protected
        assertEquals(1, SecureCount.count(w))
        assertTrue(SecureCount.release(w))   // page closes: clear
        assertEquals(0, SecureCount.count(w))
    }

    @Test fun releaseWithoutHoldChangesNothing() {
        val w = Any()
        assertFalse(SecureCount.release(w))
        assertTrue(SecureCount.acquire(w))
        assertTrue(SecureCount.release(w))
        assertFalse(SecureCount.release(w))
    }

    @Test fun windowsAreCountedApart() {
        val a = Any(); val b = Any()
        assertTrue(SecureCount.acquire(a))
        assertTrue(SecureCount.acquire(b))
        assertTrue(SecureCount.release(a))
        assertEquals(1, SecureCount.count(b))
        assertTrue(SecureCount.release(b))
    }

    private val main = listOf(File("src/main/java/com/hobbies/tracker"), File("app/src/main/java/com/hobbies/tracker")).first { it.isDirectory }
    private fun src(path: String) = File(main, path).readText()

    @Test fun privateScreensUseTheHelper() {
        assertTrue(src("ui/screens/Habits.kt").substringAfter("fun HabitsScreen(").substringBefore("LaunchedEffect").contains("SecureWindow()"))
        assertTrue(src("ui/screens/SettingsScreen.kt").contains("if (page == SettingsPage.HABITS) com.hobbies.tracker.ui.components.SecureWindow()"))
        assertTrue(src("ui/screens/PrayerSetup.kt").substringAfter("fun RecoveryCodeHost()").substringBefore("BackHandler").contains("SecureWindow()"))
        assertTrue(src("ui/screens/PrivateBoxPage.kt").substringAfter("fun LazyListScope.privateBoxItems()").contains("SecureWindow()"))
    }

    @Test fun onlyTheHelperTouchesTheFlag() {
        val users = main.walkTopDown().filter { it.isFile && it.extension == "kt" && it.readText().contains("FLAG_SECURE)") }
            .map { it.relativeTo(main).path.replace('\\', '/') }.toList()
        assertEquals(listOf("ui/components/SecureWindow.kt"), users)
    }

    @Test fun heroSceneLogsNoTrace() {
        assertFalse(src("ui/screens/HeroScene.kt").contains("android.util.Log."))
    }
}

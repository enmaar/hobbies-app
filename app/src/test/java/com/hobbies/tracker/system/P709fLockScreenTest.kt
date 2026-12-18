package com.hobbies.tracker.system

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P7-09f (PRIV-7, D717 "Follow phone setting"; D718 widget set-up check): what the locked phone shows. */
class P709fLockScreenTest {
    @Test fun everyHobbyNotificationGetsTheNeutralPublicVersion() {
        assertTrue(LockScreen.needsPublicVersion(Notification.VISIBILITY_PRIVATE, hasPublicVersion = false))
        assertTrue("an explicitly public one is made private too", LockScreen.needsPublicVersion(Notification.VISIBILITY_PUBLIC, hasPublicVersion = false))
    }

    @Test fun aNotificationWithItsOwnRuleIsLeftAlone() {
        assertFalse("the secret personal reminder stays secret", LockScreen.needsPublicVersion(Notification.VISIBILITY_SECRET, hasPublicVersion = false))
        assertFalse("its own public version is kept", LockScreen.needsPublicVersion(Notification.VISIBILITY_PRIVATE, hasPublicVersion = true))
    }

    @Test fun thePublicLineNamesNothing() {
        for (ongoing in listOf(true, false)) {
            val t = LockScreen.publicText(ongoing)
            assertFalse(t, Regex("[0-9]").containsMatchIn(t))
            assertTrue(t, t.contains("Unlock"))
        }
        assertEquals("Hobbies", LockScreen.PUBLIC_TITLE)
    }

    @Test fun theTileShowsTheTitleOnlyWhileUnlocked() {
        val title = "A Made Up Title That Is Long"
        assertEquals("A Made Up Title Th · ch 3", LockScreen.tileSubtitle(locked = false, title = title, progress = "ch 3"))
        val locked = LockScreen.tileSubtitle(locked = true, title = title, progress = "ch 3")
        assertFalse(locked.contains("Made Up"))
        assertFalse(locked.contains("ch 3"))
    }

    /** Every notification the app posts goes through [Notifier.lockSafe] (a new direct notify() would skip the rule). */
    @Test fun everyPostedNotificationPassesLockSafe() {
        val root = File("src/main/java/com/hobbies/tracker")
        val direct = root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> Regex("""\.notify\(""").containsMatchIn(l) && !l.contains("lockSafe(") }
                .map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }.toList()
        assertTrue("notify() without lockSafe: $direct", direct.isEmpty())
        // Review F6: a foreground service's notification would skip Notifier.post; there is none today.
        val fg = root.walkTopDown().filter { it.extension == "kt" }.filter { Regex("""\b(startForeground|setForeground|ForegroundInfo)\(""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertTrue("foreground notification without lockSafe: $fg", fg.isEmpty())
        assertTrue(File(root, "system/Notifier.kt").readText().contains("notify(id, lockSafe(c, n))"))
    }

    /** D718: the "One moment" set-up screen closes for a widget number that isn't one of its own widgets. */
    @Test fun widgetSetUpChecksTheWidgetIsItsOwn() {
        val src = File("src/main/java/com/hobbies/tracker/widget/MoreWidgets.kt").readText()
        assertTrue(src.contains("!isOwnMomentWidget(appWidgetId)) { finish(); return }"))
        assertTrue(src.contains("ComponentName(this, MomentWidgetReceiver::class.java)"))
    }
}

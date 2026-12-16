package com.hobbies.tracker.system

import android.view.accessibility.AccessibilityEvent
import com.hobbies.tracker.ui.screens.plusSpoken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** P7-09 save-free hardening: blocker events (BAT-5), the shortcut token (S-2), redacted sync errors (PRIV-3), +1 labels (A11Y-1/2). */
class P709HardeningTest {
    // ---------------------------------------------------------------- BAT-5

    @Test fun tapsAndScreenChangesAlwaysLook() {
        for (t in listOf(AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOWS_CHANGED)) {
            assertTrue(ShortsBurst.opens(t))
            assertTrue(ShortsBurst.looks(t, now = 10_000, burstUntil = 0, confirming = false))
        }
    }

    @Test fun plainScrollingLooksOnlyInsideABurstOrWhileConfirming() {
        for (t in listOf(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.TYPE_VIEW_SCROLLED)) {
            assertFalse(ShortsBurst.opens(t))
            assertFalse("idle scrolling: the watchdog looks instead", ShortsBurst.looks(t, now = 10_000, burstUntil = 5_000, confirming = false))
            assertTrue("right after a tap", ShortsBurst.looks(t, now = 10_000, burstUntil = 10_000 + 1, confirming = false))
            assertTrue("a Short seen once is still confirmed", ShortsBurst.looks(t, now = 10_000, burstUntil = 0, confirming = true))
        }
    }

    // ---------------------------------------------------------------- S-2

    @Test fun shortcutTokensAreRandom32Hex() {
        val a = QuickActionActivity.newToken()
        val b = QuickActionActivity.newToken()
        assertTrue(QuickActionActivity.valid(a))
        assertNotEquals(a, b)
        assertFalse(QuickActionActivity.valid("short"))
        assertFalse(QuickActionActivity.valid("Z".repeat(32)))
    }

    @Test fun onlyTheExactTokenRunsAShortcut() {
        val t = QuickActionActivity.newToken()
        assertTrue(QuickActionActivity.matches(t, t))
        assertFalse("no token (another app)", QuickActionActivity.matches(t, null))
        assertFalse(QuickActionActivity.matches(t, ""))
        assertFalse(QuickActionActivity.matches(t, t.dropLast(1)))
        assertFalse(QuickActionActivity.matches(t, QuickActionActivity.newToken()))
    }

    // ---------------------------------------------------------------- PRIV-3

    @Test fun keysInLinkedAppErrorsAreHidden() {
        val steam = "Unable to resolve host: https://api.steampowered.com/IPlayerService/GetOwnedGames/v1/?key=ABCDEF0123456789&steamid=1"
        val rawg = "timeout https://api.rawg.io/api/games?key=0123456789abcdef&search=x"
        for (m in listOf(steam, rawg)) {
            val r = Redact.text(m)
            assertFalse(r, r.contains("ABCDEF0123456789") || r.contains("0123456789abcdef"))
            assertTrue(r.contains(Redact.HIDDEN))
        }
        // The saved status line keeps its shape (time | mark text).
        assertEquals("12:00|⚠️ ok", Redact.text("12:00|⚠️ ok"))
    }

    // ---------------------------------------------------------------- A11Y-1/2

    @Test fun plusButtonsSayWhatTheyDoAndForWhichTitle() {
        assertEquals("Add 1 chapter to One Piece", plusSpoken("+1 chapter", "One Piece"))
        assertEquals("Add 5% to Dune", plusSpoken("+5%", "Dune"))
        assertEquals("Add 1 episode", plusSpoken("+1 episode", null))
        assertEquals("Add 1 hour", plusSpoken("+1 hour", " "))
        assertEquals("Add progress", plusSpoken("+", null))
    }
}

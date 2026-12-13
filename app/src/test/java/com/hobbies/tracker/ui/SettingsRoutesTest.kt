package com.hobbies.tracker.ui

import com.hobbies.tracker.ui.screens.SettingsRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B11 review fix 2: the Design system page is a Hobbies Test-only route; the real app refuses it everywhere. */
class SettingsRoutesTest {
    @Test fun designPageOnlyInHobbiesTest() {
        assertEquals("design", SettingsRoutes.pageKey("design", isTest = true, workshopOn = true))
        assertNull(SettingsRoutes.pageKey("design", isTest = false, workshopOn = false))
        assertTrue(SettingsRoutes.allowedRoute("settings/design", isTest = true, workshopOn = true))
        assertFalse(SettingsRoutes.allowedRoute("settings/design", isTest = false, workshopOn = false))
    }

    @Test fun everyUserPageWorksInBothApps() {
        listOf("profile", "appearance", "home", "goals", "car", "bedtime", "scroll", "notifications", "apps", "widgets", "backup", "about").forEach { k ->
            assertEquals(k, SettingsRoutes.pageKey(k, isTest = false, workshopOn = false))
            assertTrue(SettingsRoutes.allowedRoute("settings/$k", isTest = false, workshopOn = false))
        }
        assertTrue(SettingsRoutes.allowedRoute("settings", isTest = false, workshopOn = false))
    }

    @Test fun unknownRoutesAreRefused() {
        listOf("settings/", "settings/nope", "settings/../hero", "settingsx", "item/1").forEach {
            assertFalse(it, SettingsRoutes.allowedRoute(it, isTest = true, workshopOn = true))
        }
        assertNull(SettingsRoutes.pageKey(null, isTest = true, workshopOn = true))
    }
}

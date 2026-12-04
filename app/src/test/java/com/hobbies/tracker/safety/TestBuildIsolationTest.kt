package com.hobbies.tracker.safety

import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.cloud.CloudConfig
import com.hobbies.tracker.system.Backup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B02a: unit tests run against the debug build, which is the separate "Hobbies Test" app.
 * These checks fail the build if the test app could ever replace the real app or reach the real online profile.
 */
class TestBuildIsolationTest {
    @Test fun testAppHasItsOwnPackage() {
        assertEquals("com.hobbies.tracker.test", BuildConfig.APPLICATION_ID)
        assertTrue(BuildConfig.IS_TEST)
        assertTrue(BuildConfig.VERSION_NAME.endsWith("-test"))
    }

    @Test fun testAppHasNoOnlineProfile() {
        assertEquals("", BuildConfig.SUPABASE_URL)
        assertEquals("", BuildConfig.SUPABASE_KEY)
        assertEquals("", BuildConfig.WEB_URL)
        assertFalse(CloudConfig.isSetUp)
    }

    @Test fun loginLinksGoToTheTestAppOnly() {
        // The real app answers hobbies://login; Hobbies Test must never ask for or catch that link.
        assertEquals("hobbies-test", BuildConfig.LOGIN_SCHEME)
        assertEquals("hobbies-test://login", CloudConfig.REDIRECT)
    }

    @Test fun backupFilesHaveTheirOwnName() {
        // Saving a backup in Hobbies Test must never suggest the real app's backup file.
        assertEquals("hobbies-TEST-backup.json", Backup.suggestedName)
    }
}

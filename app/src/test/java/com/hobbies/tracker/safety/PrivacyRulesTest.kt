package com.hobbies.tracker.safety

import com.hobbies.tracker.data.Settings
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B05a: the privacy rules that are plain files or plain data, checked on every build.
 * - Google's device backup (cloud backup and device-to-device transfer) never copies the secrets or the online-profile
 *   sign-in, and only copies what is listed (an include list).
 * - The settings (which that backup copies) have no field for a key, token or password any more.
 */
class PrivacyRulesTest {
    private fun res(name: String) = listOf(File("src/main/res/xml/$name"), File("app/src/main/res/xml/$name")).first { it.exists() }.readText()

    @Test fun deviceBackupLeavesOutSecretsAndSignIn() {
        val extraction = res("data_extraction_rules.xml")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = extraction.substringAfter("<$section>").substringBefore("</$section>")
            assertTrue("$section excludes the secrets", "<exclude domain=\"file\" path=\"datastore/secrets.preferences_pb\"/>" in body)
            assertTrue("$section excludes the online-profile sign-in", "<exclude domain=\"file\" path=\"datastore/cloud.preferences_pb\"/>" in body)
            assertTrue("$section only includes what it lists", "<include " in body)
            assertTrue("$section never includes shared_prefs (linked-app caches)", "sharedpref" !in body)
        }
        val legacy = res("backup_rules.xml") // Android 11 and older
        assertTrue("old-style rules exclude the secrets", "path=\"datastore/secrets.preferences_pb\"" in legacy.substringAfter("<exclude"))
        assertTrue("old-style rules exclude the sign-in", "datastore/cloud.preferences_pb\"/>" in legacy)
        // Files with sync state, test-server settings or error texts are not on the include list.
        listOf("cloud_sync_state.json", "test_cloud.json", "last_crash.txt", "last_error.txt", "sync_cache.json").forEach {
            assertTrue("$it is not backed up", it !in extraction && it !in legacy)
        }
    }

    @Test fun backedUpSettingsHoldNoSecrets() {
        val fields = Settings::class.java.declaredFields.map { it.name.lowercase() }
        listOf("key", "token", "password", "secret", "npsso").forEach { bad ->
            assertTrue("Settings has no field like '$bad': $fields", fields.none { bad in it })
        }
    }
}

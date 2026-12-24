package com.hobbies.tracker.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** D967 (owner 2026-12-24): Backup history lists every automatic safety copy, not only the five named kinds. */
class BackupHistoryListTest {
    @Test fun namedKindsKeepTheirLabel() {
        assertEquals(RecoveryPoint.Kind.DAILY, RecoveryPoint.kindOf("hobbies-2026-12-24.json"))
        assertEquals(RecoveryPoint.Kind.BEFORE_RESTORE, RecoveryPoint.kindOf("before-restore-1.json"))
        assertEquals(RecoveryPoint.Kind.BEFORE_IMPORT, RecoveryPoint.kindOf("before-import-1.json"))
        assertEquals(RecoveryPoint.Kind.BEFORE_RECOVER, RecoveryPoint.kindOf("before-recover-1.json"))
        assertEquals(RecoveryPoint.Kind.BEFORE_SIGNIN, RecoveryPoint.kindOf("before-signin-1.json"))
    }

    @Test fun otherSafetyCopiesAreListed() {
        for (n in listOf("before-p611-1766530000000.json", "before-history-import-1.json", "before-p508a-3.json"))
            assertEquals(n, RecoveryPoint.Kind.BEFORE_CHANGE, RecoveryPoint.kindOf(n))
    }

    @Test fun nonBackupsStayOut() {
        assertNull(RecoveryPoint.kindOf("recovery-x.json")) // cloud recovery copies are not backups
        assertNull(RecoveryPoint.kindOf("before-p611-1.json.tmp"))
        assertNull(RecoveryPoint.kindOf("notes.json"))
    }

    @Test fun everyTagTheAppUsesLandsInTheList() {
        val src = File(listOf("src/main/java", "app/src/main/java").first { File(it).exists() })
            .walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        val literal = Regex("""safetyCopy\([^,]+,\s*"([a-z0-9-]+)"""").findAll(src).map { it.groupValues[1] } +
            Regex("""safetyBackup\("([a-z0-9-]+)"""").findAll(src).map { it.groupValues[1] }
        val consts = Regex("""const val \w+_TAG = "([a-z0-9-]+)"""").findAll(src).map { it.groupValues[1] }
        val tags = (literal + consts).toSet()
        assertTrue("expected tags in the source", tags.size >= 5)
        val named = mapOf(
            "restore" to RecoveryPoint.Kind.BEFORE_RESTORE, "signin" to RecoveryPoint.Kind.BEFORE_SIGNIN,
            "import" to RecoveryPoint.Kind.BEFORE_IMPORT, "recover" to RecoveryPoint.Kind.BEFORE_RECOVER,
        )
        // Each tag gets exactly its own label: a named kind for the five named tags, "Before an update or a big change"
        // for every other one (a new tag that starts like a named one, e.g. "import-x", would get the wrong label here).
        tags.forEach { assertEquals(it, named[it] ?: RecoveryPoint.Kind.BEFORE_CHANGE, RecoveryPoint.kindOf("before-$it-1.json")) }
        assertTrue("history-import is a big change, not an import", RecoveryPoint.kindOf("before-history-import-1.json") == RecoveryPoint.Kind.BEFORE_CHANGE)
    }
}

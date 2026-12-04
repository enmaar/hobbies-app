package com.hobbies.tracker.safety

import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.system.Backup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** B02a: the synthetic save for Hobbies Test must stay loadable by the app's own backup reader. */
class FixtureSaveTest {
    private fun fixture(): File = listOf(File("../test-fixtures/synthetic-save-v2.json"), File("test-fixtures/synthetic-save-v2.json")).first { it.exists() }

    @Test fun syntheticSaveDecodes() {
        val data = Backup.decode(fixture().readText())
        assertEquals(2, data.version)
        assertEquals(10, data.items.size)
        assertNull(data.rpg)
        // Every moment has exactly one active title, as in the real app.
        Moment.entries.forEach { m -> assertEquals("active in $m", 1, data.items.count { it.moment == m && it.status == Status.ACTIVE }) }
        val ids = data.items.map { it.id }.toSet()
        assertTrue("every log belongs to a title", data.logs.all { it.itemId in ids })
        assertTrue("only made-up titles", data.items.all { it.title.startsWith("Test ") })
    }
}

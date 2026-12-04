package com.hobbies.tracker.system

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.isDoubleTap
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalTime

class QuickWinsTest {

    // ---------- night calm ----------

    @Test fun quietFromNineInTheEveningUntilFour() {
        assertFalse(QuietHours.isQuiet(LocalTime.of(20, 59)))
        assertTrue(QuietHours.isQuiet(LocalTime.of(21, 0)))
        assertTrue(QuietHours.isQuiet(LocalTime.of(23, 30)))
        assertTrue(QuietHours.isQuiet(LocalTime.of(3, 59)))
        assertFalse(QuietHours.isQuiet(LocalTime.of(4, 0)))
        assertFalse(QuietHours.isQuiet(LocalTime.of(12, 0)))
    }

    // ---------- double tap ----------

    @Test fun secondTapWithinAMomentIsIgnored() {
        assertFalse(isDoubleTap(null, 1_000))
        assertTrue(isDoubleTap(1_000, 1_300))
        assertTrue(isDoubleTap(1_000, 1_599))
        assertFalse(isDoubleTap(1_000, 1_600))
        assertFalse(isDoubleTap(1_000, 5_000))
        // Clock moved backwards: never block a real tap.
        assertFalse(isDoubleTap(5_000, 1_000))
    }

    // ---------- car texts ----------

    @Test fun shortTitleKeepsTheMainName() {
        assertEquals("Dungeon Crawler Carl", Notifier.shortTitle("Dungeon Crawler Carl: Book 2"))
        assertEquals("Dune", Notifier.shortTitle("Dune"))
        val long = Notifier.shortTitle("A Really Very Long Audiobook Title That Goes On")
        assertTrue(long.length <= 28)
        assertTrue(long.endsWith("…"))
    }

    // ---------- backups ----------

    private val sample = listOf(
        Item(id = 1, title = "Hajime no Ippo", type = MediaType.MANGA, moment = Moment.QUICK, chapter = 731),
        Item(id = 2, title = "The Boys", type = MediaType.SERIES, moment = Moment.BEDTIME, season = 5, episode = 1),
    )
    private val sampleLogs = listOf(LogEntry(id = 7, itemId = 1, moment = Moment.QUICK, type = MediaType.MANGA, at = 123L, minutes = 6, units = 1.0, kind = "PLUS"))

    @Test fun oldBackupWithoutHeroStillReads() {
        val old = """{"version":1,"items":[{"id":1,"title":"Hajime no Ippo","type":"MANGA","moment":"QUICK","chapter":731}],"logs":[]}"""
        val data = Backup.decode(old)
        assertEquals(1, data.version)
        assertEquals(1, data.items.size)
        assertEquals(731, data.items[0].chapter)
        assertNull(data.rpg)
    }

    @Test fun newBackupKeepsEverythingIncludingHero() {
        val rpg = buildJsonObject { put("gold", 1925); put("name", "Hero") }
        val data = BackupData(BackupData.VERSION, sample, sampleLogs, rpg)
        val back = Backup.decode(Backup.encode(data))
        assertEquals(sample, back.items)
        assertEquals(sampleLogs, back.logs)
        assertNotNull(back.rpg)
        assertEquals("1925", back.rpg!!.jsonObject["gold"]!!.jsonPrimitive.content)
    }

    @Test fun keepsSevenDailyCopiesAndThreeImportCopies() {
        val daily = (1..10).map { File("hobbies-2026-11-%02d.json".format(it)) }
        val imports = (1..5).map { File("before-import-$it.json") } + (1..4).map { File("before-signin-$it.json") }
        val other = listOf(File("notes.txt"), File("hobbies-2026-11-30.json.tmp"))
        val delete = Backup.pruneOld(daily + imports + other).map { it.name }.toSet()
        assertEquals(setOf("hobbies-2026-11-01.json", "hobbies-2026-11-02.json", "hobbies-2026-11-03.json"), delete.filter { it.startsWith("hobbies") }.toSet())
        assertEquals(setOf("before-import-1.json", "before-import-2.json", "before-signin-1.json"), delete.filter { it.startsWith("before") }.toSet())
        assertFalse("notes.txt" in delete)
    }
}

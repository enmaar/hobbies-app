package com.hobbies.tracker.backup

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UiPrefs
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * P4-03 closeout F07 (C08, owner-approved format bump 2026-12-07): backups that can carry `kobo` and the archived shelves
 * are format 12. An app that reads up to format 11 (Hobbies Test 231–237) refuses them before anything changes, instead of
 * reading them without `kobo` (which would silently turn "Kobo on" into off). Every format-11 file such an app wrote still
 * restores exactly on this app, archived shelves included; a format-11 look without `kobo` means Kobo off. Synthetic data.
 */
class KoboBackupFormatTest {
    private lateinit var dir: File
    @Before fun setUp() { dir = Files.createTempDirectory("p403f07").toFile() }

    private class Stores(var items: List<Item>, var ui: String) : SaveStores {
        var logs: List<LogEntry> = emptyList()
        var settings = PortableSettings(dailyGoal = 2)
        var hero = RpgState()
        var writes = 0
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) { writes++; this.items = items; this.logs = logs }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { writes++; settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { writes++; hero = s }
        override suspend fun readUi(): String? = ui
        override suspend fun writeUi(text: String) { writes++; ui = UiPrefs.encode(UiPrefs.decode(text)) }
    }

    private var tick = 0L
    private fun engine(s: SaveStores) = RestoreEngine(s, dir, true, "test", clock = { 1_800_000_000_000L + tick++ })
    private fun book(id: Long, status: Status, shelf: String? = null, order: Int = 0) =
        Item(id, "Book $id", MediaType.EBOOK, Moment.KOBO, status, addedAt = id, startedAt = if (status == Status.ACTIVE || shelf == Shelf.ARCHIVED_PICK) 100L + id else null, queueOrder = order, shelf = shelf)
    private val kobo = listOf(book(1, Status.ACTIVE), book(2, Status.UP_NEXT, order = 1), book(3, Status.UP_NEXT, order = 2))
    private val archived = listOf(book(1, Status.ON_HOLD, Shelf.ARCHIVED_PICK), book(2, Status.ON_HOLD, Shelf.ARCHIVED, 1), book(3, Status.ON_HOLD, Shelf.ARCHIVED, 2))
    private fun manga() = Item(10, "Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, addedAt = 10L)

    @Test fun f07_aKoboOnBackupIsFormat12_andAFormat11AppRefusesItBeforeAnythingChanges() = runBlocking {
        val phone = Stores(kobo + manga(), UiPrefs.encode(UiPrefs(kobo = true)))
        val text = BackupFormat.encode(engine(phone).snapshot())
        val d = BackupFormat.decode(text)
        assertEquals(BackupFormat.CURRENT, d.version) // 12 at P4-03; P4-07: 13
        assertTrue("the file carries the choice", BackupFormat.uiOf(d)!!.contains("\"kobo\""))
        // An app that reads up to format 11 (Hobbies Test 231–237): refused, "made by a newer version".
        val asOld = BackupCheck.inspect(text, true, current = 11)
        assertTrue(asOld is Inspection.Problem)
        assertTrue((asOld as Inspection.Problem).reason.contains("newer version"))
        // ...and nothing on that phone changes (the app only restores what passed the check).
        val old = Stores(listOf(manga()), "{}"); val w0 = old.writes
        if (asOld !is Inspection.Problem) error("unreachable")
        assertEquals(w0, old.writes); assertEquals(listOf(manga()), old.items); assertEquals("{}", old.ui)
    }

    @Test fun f07_aFormat12KoboOnBackupRestoresExactly_choiceAndTitles() = runBlocking {
        val phone = Stores(kobo + manga(), UiPrefs.encode(UiPrefs(kobo = true)))
        val text = BackupFormat.encode(engine(phone).snapshot())
        val target = Stores(listOf(manga()), "{}")
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertTrue(UiPrefs.decode(target.ui).kobo)
        assertEquals((kobo + manga()).sortedBy { it.id }, target.items.sortedBy { it.id })
    }

    @Test fun f07_aFormat12KoboOffBackupWithArchivesRestoresExactly() = runBlocking {
        val phone = Stores(archived + manga(), "{}")
        val text = BackupFormat.encode(engine(phone).snapshot())
        assertEquals(BackupFormat.CURRENT, BackupFormat.decode(text).version) // 12 at P4-03; P4-07: 13
        val target = Stores(listOf(manga()), UiPrefs.encode(UiPrefs(kobo = true)))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertFalse("the file's choice (off) wins over the phone's", UiPrefs.decode(target.ui).kobo)
        assertEquals((archived + manga()).sortedBy { it.id }, target.items.sortedBy { it.id })
    }

    /** What Hobbies Test 231–237 wrote: format 11, archived shelves possible (234–237), a look without `kobo`. */
    @Test fun f07_everyFormat11FileFromAnOlderTestAppStillRestoresExactly_withoutLoss() = runBlocking {
        for ((name, items) in listOf("231–233 (no archives)" to kobo + manga(), "234–237 (archived Kobo titles)" to archived + manga())) {
            val src = Stores(items, UiPrefs.encode(UiPrefs(accent = "ROSE")))
            val v12 = engine(src).snapshot()
            val v11 = BackupFormat.seal(v12.copy(version = 11, checksum = null))
            assertFalse(name, BackupFormat.uiOf(v11)!!.contains("\"kobo\""))
            val text = BackupFormat.encode(v11)
            val ok = BackupCheck.inspect(text, true) as Inspection.Ok
            assertEquals(11, ok.data.version)
            val target = Stores(listOf(manga()), UiPrefs.encode(UiPrefs(kobo = true)))
            assertTrue(name, engine(target).restore(ok.data) is RestoreResult.Restored)
            assertEquals("$name: every title exactly, shelves included", items.sortedBy { it.id }, target.items.sortedBy { it.id })
            assertEquals("$name: the look exactly; no kobo field = Kobo off", UiPrefs(accent = "ROSE"), UiPrefs.decode(target.ui))
            assertEquals(name, setOf(Moment.KOBO), UiPrefs.decode(target.ui).offMoments)
        }
    }
}

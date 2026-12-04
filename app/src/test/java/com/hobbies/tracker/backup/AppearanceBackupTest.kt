package com.hobbies.tracker.backup

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UiPrefs
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * B12: the look travels in `extras.ui` of a backup and restores exactly; a backup without it (every older backup)
 * keeps the current look; the backup format number and the seal of older backups don't change. Synthetic data only.
 */
class AppearanceBackupTest {
    private lateinit var dir: File
    @Before fun setUp() { dir = Files.createTempDirectory("b12").toFile() }

    private class Stores(var items: List<Item>, var ui: String, var settings: PortableSettings = PortableSettings(dailyGoal = 2)) : SaveStores {
        var logs: List<LogEntry> = emptyList()
        var hero = RpgState()
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) { this.items = items; this.logs = logs }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { hero = s }
        override suspend fun readUi(): String? = ui
        override suspend fun writeUi(text: String) { ui = UiPrefs.encode(UiPrefs.decode(text)) }
    }

    private var tick = 0L
    private fun engine(s: SaveStores) = RestoreEngine(s, dir, true, "test", clock = { 1_800_000_000_000L + tick++ })
    private val item = Item(1, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, addedAt = 1L)
    private val compact = UiPrefs(density = "COMPACT", accent = "ROSE", covers = false, motion = "REDUCED", holo = "SOFT", textSize = "LARGER", startTab = "HERO")

    @Test fun theLookIsInTheBackupAndRestoresExactly() = runBlocking {
        val phone = Stores(listOf(item), UiPrefs.encode(compact))
        val backup = engine(phone).snapshot()
        assertEquals(BackupFormat.CURRENT, backup.version)
        assertEquals(UiPrefs.encode(compact), BackupFormat.uiOf(backup))
        // Round trip through the file text, as a real restore does.
        val text = BackupFormat.encode(backup)
        val ok = BackupCheck.inspect(text, isTestApp = true) as Inspection.Ok
        phone.ui = "{}"
        val r = engine(phone).restore(ok.data)
        assertTrue(r.toString(), r is RestoreResult.Restored)
        assertEquals(compact, UiPrefs.decode(phone.ui))
    }

    @Test fun anOlderBackupWithoutALookKeepsTheCurrentLook() = runBlocking {
        val phone = Stores(listOf(item), UiPrefs.encode(compact))
        val old = engine(phone).snapshot().let { BackupFormat.seal(it.copy(extras = it.extras - BackupFormat.EXTRA_UI)) }
        assertNull(BackupFormat.uiOf(old))
        val r = engine(phone).restore(old)
        assertTrue(r.toString(), r is RestoreResult.Restored)
        assertEquals(compact, UiPrefs.decode(phone.ui))
    }

    @Test fun theDefaultLookIsAnEmptyObjectAndOlderSealsStayValid() = runBlocking {
        val phone = Stores(listOf(item), "{}")
        val b = engine(phone).snapshot()
        assertEquals("{}", b.extras[BackupFormat.EXTRA_UI].toString())
        // A backup made before B12 (no extras.ui) still passes every check.
        val before = BackupFormat.seal(b.copy(extras = b.extras - BackupFormat.EXTRA_UI))
        assertTrue(BackupCheck.inspect(BackupFormat.encode(before), isTestApp = true) is Inspection.Ok)
    }

    @Test fun aLookFromANewerAppIsReadTolerantly() {
        val fromNewer = kotlinx.serialization.json.Json.parseToJsonElement("""{"density":"LARGE","sparkle":"MAX"}""")
        val d = BackupFormat.seal(com.hobbies.tracker.data.BackupData(version = BackupFormat.CURRENT, items = emptyList(), logs = emptyList(), extras = mapOf(BackupFormat.EXTRA_UI to fromNewer)))
        assertEquals("""{"density":"LARGE"}""", BackupFormat.uiOf(d))
    }

    @Test fun homeOrderAndHiddenMomentsRestoreExactly_titlesAndSettingsUnchanged() = runBlocking {
        val home = compact.copy(homeOrder = "PINNED", momentOrder = listOf("BEDTIME", "CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN"), hidden = listOf("DECK", "KOBO"))
        val phone = Stores(listOf(item), UiPrefs.encode(home))
        val ok = BackupCheck.inspect(BackupFormat.encode(engine(phone).snapshot()), isTestApp = true) as Inspection.Ok
        phone.ui = "{}"; phone.settings = PortableSettings(dailyGoal = 2)
        assertTrue(engine(phone).restore(ok.data) is RestoreResult.Restored)
        val back = UiPrefs.decode(phone.ui)
        assertEquals(home.normalized(), back)
        assertEquals(listOf("KOBO", "DECK"), back.hidden) // stored in your order
        assertEquals(listOf(item), phone.items)
        assertEquals(2, phone.settings.dailyGoal)
    }
}

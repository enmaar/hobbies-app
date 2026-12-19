package com.hobbies.tracker.backup

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * B04a #27 and the B03b carry-forward: the one-day-rule switch-over moment of a save WITHOUT a hero
 * (`Settings.dayRuleAt`) now travels in backups (in `extras`, no new format number), restores exactly, and older
 * backups keep the phone's current moment. Also: imported ids are kept exactly by a restore.
 */
class ProgressBackupTest {
    private lateinit var dir: File
    private var tick = 0L
    @Before fun setUp() { dir = Files.createTempDirectory("b04a").toFile() }

    private class Stores(
        val base: BackupRestoreTest.FakeStores,
        var dayRuleAt: Long,
    ) : SaveStores by base {
        override suspend fun readDayRuleAt() = dayRuleAt
        override suspend fun writeDayRuleAt(at: Long) { dayRuleAt = at }
    }

    private fun engine(s: SaveStores) = RestoreEngine(s, dir, true, "test", clock = { 1_800_000_000_000L + tick++ })
    private val webLogId = 1_796_167_800_000L * 1000 + 417
    private fun library() = listOf(Item(1, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 12, addedAt = 1_790_000_000_000))
    private fun history() = listOf(
        LogEntry(3, 1, Moment.QUICK, MediaType.MANGA, 1_795_000_000_000, 6, 1.0, "PLUS"),
        LogEntry(webLogId, 1, Moment.QUICK, MediaType.MANGA, 1_796_000_000_000, 6, 1.0, "PLUS"),
        LogEntry(webLogId + 1, 1, Moment.QUICK, MediaType.MANGA, 1_796_000_100_000, 6, 1.0, "PLUS"),
    )

    @Test fun b04a_27_herolessSwitchOverMomentIsBackedUpAndRestoredExactly() = runBlocking {
        val phone = Stores(BackupRestoreTest.FakeStores(library(), history(), PortableSettings(dailyGoal = 2), RpgState()), dayRuleAt = 1_796_100_000_000)
        val backup = engine(phone).snapshot()
        assertEquals(1_796_100_000_000, BackupFormat.dayRuleAtOf(backup))
        assertEquals("no new format number in B04a; B04b raised it to 6 (operations), the B17 closeout to 7 (F06), B18 to 8 (shelf, favourite), B20 to 9 (length), B21 to 10 (runs), B22 to 11 (tags), P4-03 to 12 (kobo), P4-07 to 13 (ledger), P4-12a to 14 (pictures), P4-14b to 15 (favourite/Cozy marks), P5-01 to 16 (story), P5-02b to 17 (saved quests, goals), P5-03a to 18 (first wins, combos), P5-03b to 19 (reward vault), P5-04a to 20 (hero identity), P5-05a to 21 (wardrobe), P5-06a to 22 (encounters), P5-08a to 23 (companions), P5-11 to 24 (cards), P5-14b to 26 (card packs; 25 = paid picture import), P6-01a turn 2 to 27 (story version 2), P6-04a to 28 (story version 3, memories), P6-09 to 29 (collections), media cards A to 30 (cards.media), media cards C2 to 31 (card backs), P6-11b to 32 (ascension marks), P7-08 to 33 (import marks)", 33, backup.version)
        val text = BackupFormat.encode(backup)
        // A fresh install (B03b marks its own first start) gets the backup's moment back.
        val fresh = Stores(BackupRestoreTest.FakeStores(), dayRuleAt = 1_799_000_000_000)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertTrue(engine(fresh).restore(ok.data) is RestoreResult.Restored)
        assertEquals(1_796_100_000_000, fresh.dayRuleAt)
        // Imported (large, time-based) ids are kept exactly; nothing is re-keyed.
        assertEquals(history().map { it.id }, fresh.base.logs.map { it.id })
        assertEquals(backup.logs, fresh.base.logs)
    }

    @Test fun closeout_c4_restoringAndBackingUpAgainKeepsTheMoment() = runBlocking {
        // Restore a B04a backup, then make a new backup from the restored save: the moment is in it again, unchanged.
        val phone = Stores(BackupRestoreTest.FakeStores(library(), history(), PortableSettings(dailyGoal = 2), RpgState()), dayRuleAt = 1_796_100_000_000)
        val first = BackupFormat.encode(engine(phone).snapshot())
        val other = Stores(BackupRestoreTest.FakeStores(), dayRuleAt = 1_799_000_000_000)
        assertTrue(engine(other).restore((BackupCheck.inspect(first, true) as Inspection.Ok).data) is RestoreResult.Restored)
        val again = engine(other).snapshot()
        assertEquals(1_796_100_000_000, BackupFormat.dayRuleAtOf(again))
        assertEquals(33, again.version) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: format 20; P5-03b: format 19; P5-03a: format 18; P5-02b: format 17; P5-01: format 16; P4-14b: format 15; B17 closeout F06: format 7; B18: format 8; B20: format 9; B21: format 10; B22: format 11; P4-03: format 12; P4-07: format 13; P4-12a: format 14
        // A third device restores the re-exported file: still the same moment.
        val third = Stores(BackupRestoreTest.FakeStores(), dayRuleAt = 1_800_500_000_000)
        assertTrue(engine(third).restore((BackupCheck.inspect(BackupFormat.encode(again), true) as Inspection.Ok).data) is RestoreResult.Restored)
        assertEquals(1_796_100_000_000, third.dayRuleAt)
    }

    @Test fun b04a_27_olderBackupWithoutTheMomentKeepsTheCurrentOne() = runBlocking {
        val old = BackupFormat.make(library(), history(), RpgState(), PortableSettings(), true, "test", 1_799_000_000_000)
        assertEquals(null, BackupFormat.dayRuleAtOf(old))
        val phone = Stores(BackupRestoreTest.FakeStores(), dayRuleAt = 1_797_000_000_000)
        assertTrue(engine(phone).restore(old) is RestoreResult.Restored)
        assertEquals(1_797_000_000_000, phone.dayRuleAt)
    }

    @Test fun b04a_27_b03bReadersStillOpenTheFile() {
        // B03b builds use the same BackupData layout: `extras` is a map they keep as it is, so the seal they
        // recompute matches and they restore the file (without using the moment, as before B04a). Checked here by
        // decoding the text, re-encoding it field by field and comparing the seal, exactly as BackupCheck does.
        val data = BackupFormat.make(library(), history(), RpgState(), PortableSettings(), true, "test", 1_799_000_000_000, BackupFormat.dayRuleExtras(1_796_100_000_000))
        val text = BackupFormat.encode(data)
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString(BackupData.serializer(), text)
        assertEquals(data.checksum, BackupFormat.checksumOf(decoded))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
        val raw = Json.parseToJsonElement(text).jsonObject
        assertEquals("the moment sits in extras", "1796100000000", (raw["extras"] as JsonObject)["dayRuleAt"].toString())
        // The BackupData fields are the ones B03b knew (no new top-level field that an older reader would drop).
        assertEquals(setOf("version", "items", "logs", "rpg", "format", "environment", "createdAt", "appVersion", "settings", "extras", "checksum"), raw.keys)
    }

    @Test fun b04a_27_restoreFailureAfterTheMomentRollsBackEverything() = runBlocking {
        val phone = Stores(BackupRestoreTest.FakeStores(library(), history().take(1), PortableSettings(dailyGoal = 4), RpgState()), dayRuleAt = 1_797_000_000_000)
        val before = phone.base.fp()
        val incoming = BackupFormat.make(library().map { it.copy(chapter = 40) }, history(), RpgState(), PortableSettings(dailyGoal = 1), true, "test", 1_799_000_000_000, BackupFormat.dayRuleExtras(1_796_100_000_000))
        phone.base.failAt = "hero"
        val r = engine(phone).restore(incoming)
        assertTrue("$r", r is RestoreResult.RolledBack)
        assertEquals(before, phone.base.fp())
        assertEquals("the moment is put back too", 1_797_000_000_000, phone.dayRuleAt)
    }
}

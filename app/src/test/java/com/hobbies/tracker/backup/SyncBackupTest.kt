package com.hobbies.tracker.backup

import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.OpRecord
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * B04b #25, #29 and "a backup taken during a partly finished sync": the phone's operation records travel in the
 * backup (format 6, `extras.operations`), so a restored save still recognises operations it already applied; the
 * outbox (changes not yet sent) never travels and never crosses a restore.
 */
class SyncBackupTest {
    private lateinit var dir: File
    private var tick = 0L
    private val t0 = 1_800_000_000_000L
    private var now = t0
    @Before fun setUp() { dir = Files.createTempDirectory("b04b").toFile() }

    /** A phone's save on a [FakeProgressStore], as the restore engine sees it. */
    private class Phone(val store: FakeProgressStore) : SaveStores {
        /** Fault injection: the next hero write fails (the restore then has to be undone). */
        var failHeroWrites = 0
        var hero = RpgState()
        var settings = PortableSettings(dailyGoal = 2)
        override suspend fun readItems() = store.items.values.toList()
        override suspend fun readLogs() = store.logs.values.toList()
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) {
            // As Repository.replaceAll: one transaction, and operations waiting to be sent belong to the old save.
            store.items.clear(); store.logs.clear(); store.outbox.clear()
            items.forEach { store.items[it.id] = it }; logs.forEach { store.import(it) }
        }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { if (failHeroWrites-- > 0) throw IllegalStateException("simulated failure"); hero = s }
        override suspend fun readOutbox() = store.outbox.toList()
        override suspend fun putBackOutbox(entries: List<com.hobbies.tracker.data.OutboxEntry>) {
            entries.forEach { e -> store.outbox.removeAll { it.seq == e.seq }; store.outbox += e }; store.outbox.sortBy { it.seq }
        }
        override suspend fun readOps() = store.ops.values.toList()
        override suspend fun addOps(ops: List<OpRecord>) { ops.forEach { store.ops.putIfAbsent(it.opId, it) } }
    }

    private fun engine(s: SaveStores) = RestoreEngine(s, dir, true, "test", clock = { t0 + tick++ })
    private fun manga(ch: Int = 10) = Item(1, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = ch, totalChapters = 100, addedAt = t0)
    private var ids = 0
    private fun ops(s: FakeProgressStore) = ProgressOps(s, { "id-${++ids}" }) { now }

    @Test fun b04b_25_operationRecordsAreBackedUpAndARestoredSaveStillRefusesTheSameOperation() = runBlocking {
        val phone = Phone(FakeProgressStore(listOf(manga())))
        ops(phone.store).plus(1, null, "notif:3:1:1800000000000")
        assertEquals(11, phone.store.items[1]!!.chapter)
        val backup = engine(phone).snapshot()
        assertEquals(BackupFormat.CURRENT, backup.version)
        assertEquals(33, backup.version) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: format 17 (saved quests, goals); P5-01: format 16 (story); P4-14b: format 15 (marks); P4-12a: format 14 (pictures); B17 closeout F06: format 7; B18: format 8 (shelf, favourite); B20: format 9 (length); B21: format 10 (runs); B22: format 11 (tags); P4-03: format 12 (kobo); P4-07: format 13 (ledger)
        assertEquals(phone.store.ops.values.toList(), BackupFormat.opsOf(backup))
        val text = BackupFormat.encode(backup)
        val raw = Json.parseToJsonElement(text).jsonObject
        assertTrue("operations sit in extras", (raw["extras"] as JsonObject).containsKey("operations"))
        assertFalse("the outbox never goes into a backup", text.contains("\"outbox\""))

        // Another phone (or this one after a reset) restores the file: same titles, sessions and operation records.
        val other = Phone(FakeProgressStore())
        assertTrue(engine(other).restore((BackupCheck.inspect(text, true) as Inspection.Ok).data) is RestoreResult.Restored)
        assertEquals(phone.store.ops.keys, other.store.ops.keys)
        assertEquals("the session keeps its operation id", "notif:3:1:1800000000000", other.store.logs.values.single().opId)
        // The same notification button delivered again after the restore: recognised, nothing added.
        now += 10_000
        val r = ops(other.store).plus(1, null, "notif:3:1:1800000000000")
        assertEquals(ProgressRules.Reason.DUPLICATE, (r as ProgressOps.Result.Refused).reason)
        assertEquals(11, other.store.items[1]!!.chapter)
        assertEquals(1, other.store.logs.size)
    }

    @Test fun b04b_25_29_backupTakenDuringAPartlyFinishedSync() = runBlocking {
        // Three changes are saved; one was confirmed online, two still wait in the outbox when the backup is made.
        val phone = Phone(FakeProgressStore(listOf(manga())))
        val o = ops(phone.store)
        o.plus(1, null, "op-a"); now += 5_000; o.plus(1, null, "op-b"); now += 5_000; o.plus(1, null, "op-c")
        phone.store.outbox.removeAt(0) // op-a confirmed
        assertEquals(2, phone.store.outbox.size)
        val text = BackupFormat.encode(engine(phone).snapshot())

        // Later the phone goes on (two more changes waiting), then the backup is restored on the same phone.
        now += 5_000; o.plus(1, null, "op-d")
        assertEquals(3, phone.store.outbox.size)
        assertTrue(engine(phone).restore((BackupCheck.inspect(text, true) as Inspection.Ok).data) is RestoreResult.Restored)
        // The restored save is exact (13 chapters, 3 sessions), and nothing waiting from either history is replayed into it:
        // the online profile is reconciled by an explicit choice after the restore (sync is held), not by old outbox rows.
        assertEquals(13, phone.store.items[1]!!.chapter)
        assertEquals(3, phone.store.logs.size)
        assertEquals(0, phone.store.outbox.size)
        // Operation records are only ever added: what the backup knew and what the phone did after it are both kept,
        // so op-d can't apply twice if its notification arrives again, and op-a..c are still recognised.
        assertEquals(setOf("op-a", "op-b", "op-c", "op-d"), phone.store.ops.keys)
        now += 5_000
        assertTrue(ops(phone.store).plus(1, null, "op-b") is ProgressOps.Result.Refused)
        assertEquals(13, phone.store.items[1]!!.chapter)
    }

    @Test fun b04b_25_aBackupWithoutOperationRecordsStillRestores_thePhonesRecordsStay() = runBlocking {
        val old = BackupFormat.make(listOf(manga(12)), emptyList(), RpgState(), PortableSettings(), true, "test", t0)
        assertEquals(null, BackupFormat.opsOf(old))
        val phone = Phone(FakeProgressStore(listOf(manga())))
        ops(phone.store).plus(1, null, "op-x")
        assertTrue(engine(phone).restore(old) is RestoreResult.Restored)
        assertEquals(12, phone.store.items[1]!!.chapter)
        assertEquals("the phone's own records are kept (never removed)", setOf("op-x"), phone.store.ops.keys)
    }

    class Killed : Error("killed")

    /** Closeout §3: two unsent +1s and a backup of an older moment, to restore over them. */
    private fun phoneWithUnsent(): Pair<Phone, String> {
        val phone = Phone(FakeProgressStore(listOf(manga())))
        val text = BackupFormat.encode(runBlocking { engine(phone).snapshot() })
        val o = ops(phone.store)
        runBlocking { o.plus(1, null, "op-1"); now += 5_000; o.plus(1, null, "op-2") }
        assertEquals(2, phone.store.outbox.size)
        return phone to text
    }

    @Test fun closeout3_aFailedRestoreLeavesTheUnsentChangesExactlyAsTheyWere() = runBlocking {
        val (phone, text) = phoneWithUnsent()
        val outboxBefore = phone.store.outbox.toList()
        val logsBefore = phone.store.logs.toMap()
        phone.failHeroWrites = 1
        val r = engine(phone).restore((BackupCheck.inspect(text, true) as Inspection.Ok).data)
        assertTrue("$r", r is RestoreResult.RolledBack)
        assertEquals("the save is back", 12, phone.store.items[1]!!.chapter)
        assertEquals(logsBefore, phone.store.logs.toMap())
        assertEquals("the changes waiting to be sent are back, same order and ids", outboxBefore, phone.store.outbox.toList())
        // and they are the ones that belong to this save: each points at a session that exists.
        assertTrue(phone.store.outbox.all { e -> phone.store.logs.values.any { it.opId == e.opId } })
    }

    @Test fun closeout3_aRestoreKilledBeforeItFinishedPutsBackTheSaveAndItsUnsentChangesOnTheNextStart() = runBlocking {
        for (at in listOf("journal-written")) {
            val (phone, text) = phoneWithUnsent()
            val outboxBefore = phone.store.outbox.toList()
            val killer = RestoreEngine(phone, dir, true, "test", clock = { t0 + tick++ }, checkpoint = { if (it == at) throw Killed() })
            try { killer.restore((BackupCheck.inspect(text, true) as Inspection.Ok).data); org.junit.Assert.fail() } catch (_: Killed) {}
            // The process died; whatever the stores hold now, the next start undoes the restore.
            phone.store.outbox.clear()
            assertTrue(engine(phone).recoverIfNeeded() is RestoreResult.RolledBack)
            assertEquals(12, phone.store.items[1]!!.chapter)
            assertEquals(outboxBefore, phone.store.outbox.toList())
        }
    }

    @Test fun closeout3_aRestoreKilledWhilePuttingTheSaveBackStillRecoversItAll() = runBlocking {
        val (phone, text) = phoneWithUnsent()
        val outboxBefore = phone.store.outbox.toList()
        phone.failHeroWrites = 1
        // Killed right after the save was put back but before the journal was removed: the journal still holds the outbox.
        val killer = RestoreEngine(phone, dir, true, "test", clock = { t0 + tick++ }, checkpoint = { if (it == "rolled-back") throw Killed() })
        try { killer.restore((BackupCheck.inspect(text, true) as Inspection.Ok).data); org.junit.Assert.fail() } catch (_: Killed) {}
        assertTrue(engine(phone).recoverIfNeeded() is RestoreResult.RolledBack)
        assertEquals(12, phone.store.items[1]!!.chapter)
        assertEquals("no duplicates, nothing lost", outboxBefore, phone.store.outbox.toList())
    }

    @Test fun closeout3_aSuccessfulRestoreNeverReplaysTheAbandonedChanges_andAKillAfterCommitKeepsItThatWay() = runBlocking {
        val (phone, text) = phoneWithUnsent()
        val killer = RestoreEngine(phone, dir, true, "test", clock = { t0 + tick++ }, checkpoint = { if (it == "committed") throw Killed() })
        try { killer.restore((BackupCheck.inspect(text, true) as Inspection.Ok).data); org.junit.Assert.fail() } catch (_: Killed) {}
        assertTrue(engine(phone).recoverIfNeeded() is RestoreResult.Restored)
        assertEquals(10, phone.store.items[1]!!.chapter)
        assertEquals("the abandoned history's changes are not sent into the restored save", 0, phone.store.outbox.size)
        // They are still recoverable: the safety copy holds the save they belong to (12 chapters, both sessions).
        val safety = dir.listFiles()!!.single { it.name.startsWith("before-restore-") }
        val kept = (BackupCheck.inspect(safety.readText(), true) as Inspection.Ok).data
        assertEquals(12, kept.items.single().chapter)
        assertEquals(setOf("op-1", "op-2"), kept.logs.mapNotNull { it.opId }.toSet())
    }
}

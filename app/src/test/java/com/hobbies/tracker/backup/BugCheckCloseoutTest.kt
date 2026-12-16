package com.hobbies.tracker.backup

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * PR #133 ChatGPT closeout (Bug Check dry run D380, findings F01, F03, F04): deterministic evidence for the atomic replace,
 * the failed-snapshot backup and the bedtime clamp. The private box part (F02) is in privatebox/BoxUpkeepTest.
 */
class BugCheckCloseoutTest {
    private lateinit var dir: File
    private val oldRename = LocalFiles.rename
    private val oldMove = LocalFiles.atomicMove

    @Before fun setUp() { dir = Files.createTempDirectory("d380c").toFile() }
    @After fun tearDown() { LocalFiles.rename = oldRename; LocalFiles.atomicMove = oldMove; dir.deleteRecursively() }

    // ------------------------------------------------------------------ F01 atomic replace

    private fun original(name: String): Pair<File, ByteArray> {
        val f = File(dir, name)
        LocalFiles.writeAtomic(f, "original contents é\n")
        return f to f.readBytes()
    }

    @Test fun f01_firstRenameFailsThenTheAtomicMoveReplacesTheFile() {
        val (f, _) = original("journal.json")
        var moves = 0
        LocalFiles.rename = { _, _ -> false }
        LocalFiles.atomicMove = { a, b -> moves++; oldMove(a, b) }
        LocalFiles.writeAtomic(f, "new contents")
        assertEquals(1, moves)
        assertEquals("new contents", f.readText())
        assertFalse(File(f.path + ".tmp").exists())
    }

    @Test fun f01_firstRenameAndAtomicMoveBothFailTheOriginalStaysByteForByte() {
        val (f, before) = original("journal.json")
        LocalFiles.rename = { _, _ -> false }
        LocalFiles.atomicMove = { _, _ -> throw java.nio.file.AtomicMoveNotSupportedException("a", "b", "test") }
        try { LocalFiles.writeAtomic(f, "new contents"); fail("expected a failure") } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("journal.json"))
        }
        assertArrayEquals(before, f.readBytes())
        // The checked new version stays next to it (never half-written over the original).
        assertEquals("new contents", File(f.path + ".tmp").readText())
    }

    @Test fun f01_aVerifiedBackupWriteKeepsTheOriginalWhenTheReplaceFails() {
        val f = File(dir, "hobbies-2026-12-16.json")
        val good = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(Settings()), true, "t", 1L))
        LocalFiles.writeVerified(f, good, true)
        val before = f.readBytes()
        LocalFiles.rename = { _, _ -> false }
        LocalFiles.atomicMove = { _, _ -> throw java.io.IOException("power cut") }
        val newer = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(Settings()), true, "t", 2L))
        assertTrue(runCatching { LocalFiles.writeVerified(f, newer, true) }.isFailure)
        assertArrayEquals(before, f.readBytes())
        assertTrue(BackupCheck.inspect(f.readText(), true) is Inspection.Ok)
    }

    @Test fun f01_theTargetIsNeverDeletedBeforeTheReplace() {
        val (f, before) = original("journal.json")
        var targetSeenBeforeMove = false
        LocalFiles.rename = { _, _ -> false }
        LocalFiles.atomicMove = { a, b -> targetSeenBeforeMove = b.readBytes().contentEquals(before); oldMove(a, b) }
        LocalFiles.writeAtomic(f, "new")
        assertTrue(targetSeenBeforeMove)
    }

    // ------------------------------------------------------------------ F03 failed snapshot

    /** The phone's backup folder and backup health, in memory; a daily file is written for real in [dir]. */
    private inner class FakeIo(var snap: () -> BackupData) : Backups.GameBackupIo {
        var error: String? = null
        var last: Long? = null
        var localWrites = 0
        override suspend fun snapshot() = snap()
        override fun writeLocal(text: String) { localWrites++; LocalFiles.writeVerified(File(dir, "hobbies-today.json"), text, true) }
        override suspend fun folder(): String? = null
        override fun writeFolder(folder: String, text: String, data: BackupData) = error("no folder")
        // Like Prefs: a successful backup time clears the error line.
        override suspend fun backupError(why: String) { error = why }
        override suspend fun backedUp(at: Long) { last = at; error = null }
        override suspend fun folderError(why: String) {}
        override suspend fun folderBackedUp(at: Long) {}
    }

    private fun data(at: Long) = BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(Settings()), true, "t", at)

    @Test fun f03_aSnapshotFailureIsAFailedBackupNothingIsWrittenAndTheErrorIsRedacted() = runBlocking {
        val io = FakeIo { data(1L) }
        assertTrue(Backups.runGameBackup(io) { 100L }.isSuccess)
        val kept = File(dir, "hobbies-today.json").readBytes()
        io.snap = { throw java.io.IOException("read failed for https://example.test/x?access_token=SECRETVALUE123") }
        val r = Backups.runGameBackup(io) { 200L }
        assertTrue(r.isFailure)
        assertEquals(1, io.localWrites)
        assertArrayEquals(kept, File(dir, "hobbies-today.json").readBytes())
        assertEquals(100L, io.last) // health keeps the last good time and now shows the problem
        assertTrue(io.error!!.startsWith("The backup on this phone failed"))
        assertFalse(io.error!!.contains("SECRETVALUE123"))
    }

    @Test fun f03_cancellationIsPassedOnAndNotRecorded() = runBlocking {
        val io = FakeIo { throw CancellationException("stopped") }
        try { Backups.runGameBackup(io) { 1L }; fail("expected cancellation") } catch (_: CancellationException) {}
        assertNull(io.error)
        assertNull(io.last)
        assertEquals(0, io.localWrites)
    }

    @Test fun f03_aRetryAfterAFailedSnapshotRecovers() = runBlocking {
        var fail = true
        val io = FakeIo { if (fail) throw IllegalStateException("Your save kept changing") else data(5L) }
        assertTrue(Backups.runGameBackup(io) { 10L }.isFailure)
        assertTrue(io.error != null)
        fail = false
        assertTrue(Backups.runGameBackup(io) { 20L }.isSuccess)
        assertNull(io.error)
        assertEquals(20L, io.last)
        assertTrue(BackupCheck.inspect(File(dir, "hobbies-today.json").readText(), true) is Inspection.Ok)
    }

    @Test fun f03_boxUpkeepNeverChangesAFailedResultAndNeverThrows() = runBlocking {
        var pruned = 0
        val failed = Result.failure<Unit>(IllegalStateException("x"))
        assertEquals(Backups.BoxUpkeep.SKIPPED_BACKUP_FAILED, Backups.maintainBox(failed, emptySet(), { emptySet() }) { _, _ -> pruned++ })
        assertEquals(0, pruned)
        assertEquals(Backups.BoxUpkeep.FAILED, Backups.maintainBox(Result.success(Unit), emptySet(), { emptySet() }) { _, _ -> throw IllegalStateException("prune") })
        assertEquals(Backups.BoxUpkeep.SKIPPED_UNCERTAIN, Backups.maintainBox(Result.success(Unit), emptySet(), { throw java.io.IOException("offline") }) { _, _ -> pruned++ })
        assertEquals(0, pruned)
    }

    // ------------------------------------------------------------------ F04 bedtime

    @Test fun f04_theStoredBedtimeIsReadAsARealTimeOfDay() {
        assertEquals(22, Settings.clockHour(null)); assertEquals(30, Settings.clockMinute(null))
        assertEquals(0, Settings.clockHour(0)); assertEquals(23, Settings.clockHour(23)); assertEquals(7, Settings.clockHour(7))
        assertEquals(23, Settings.clockHour(99)); assertEquals(0, Settings.clockHour(-1))
        assertEquals(59, Settings.clockMinute(59)); assertEquals(59, Settings.clockMinute(60)); assertEquals(0, Settings.clockMinute(-5))
    }

    @Test fun f04_aPhoneWithAnOldOutOfRangeBedtimeStillMakesValidBackups() {
        // What Prefs builds from a stored hour 99 / minute 75 (old web or Claude value).
        val s = Settings(bedtimeHour = Settings.clockHour(99), bedtimeMinute = Settings.clockMinute(75))
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(s), true, "t", 1L))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
        val f = File(dir, "before-restore-1.json")
        LocalFiles.writeVerified(f, text, true) // the same check every daily backup and safety copy passes
        assertTrue(f.isFile)
    }
}

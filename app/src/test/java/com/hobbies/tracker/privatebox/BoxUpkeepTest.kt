package com.hobbies.tracker.privatebox

import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Backups
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * PR #133 ChatGPT closeout F02 (Bug Check dry run D380): private box pruning after a game backup is skipped outright
 * whenever the roots are uncertain (zero deletions), and still prunes normally when they are known.
 */
class BoxUpkeepTest {
    private lateinit var tmp: File

    @Before fun setUp() { tmp = Files.createTempDirectory("d380box").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    private fun backup(extras: Map<String, JsonElement> = emptyMap()) = BackupFormat.encode(
        BackupFormat.make(emptyList(), emptyList(), RpgState(), PortableSettings.from(Settings()), true, "t", 1L, extras))
    private fun files(vararg named: Pair<String, String>): Array<File> {
        val d = File(tmp, "backups-${System.nanoTime()}").apply { mkdirs() }
        named.forEach { (n, t) -> File(d, n).writeText(t) }
        return d.listFiles()!!
    }

    // ------------------------------------------------------------------ the local roots

    @Test fun localRoots_normal() {
        val p = BoxPointer("b1", "k1", 7L, "00")
        val names = Backups.localBoxNames(files("hobbies-a.json" to backup(BackupFormat.privateBoxExtras(p)), "hobbies-b.json" to backup(), "notes.txt" to "x"))
        assertEquals(setOf(p.name), names)
    }

    @Test fun localRoots_failedEnumerationIsUncertain() = assertNull(Backups.localBoxNames(null))

    @Test fun localRoots_malformedJsonIsUncertain() = assertNull(Backups.localBoxNames(files("hobbies-a.json" to backup(), "before-restore-1.json" to "{ not json")))

    @Test fun localRoots_unreadableBackupIsUncertain() {
        val d = File(tmp, "unreadable").apply { mkdirs() }
        File(d, "hobbies-a.json").mkdirs() // a name we own that can't be opened as a file
        assertNull(Backups.localBoxNames(d.listFiles()))
    }

    @Test fun localRoots_invalidPointerIsUncertain() {
        assertNull(Backups.localBoxNames(files("hobbies-a.json" to backup(mapOf(BackupFormat.EXTRA_PRIVATE_BOX to JsonPrimitive("damaged"))))))
    }

    // ------------------------------------------------------------------ with a real box

    private fun box(): BoxEngine {
        val e = BoxEngine(MemRows(), File(tmp, "box"), FakeWrapper(), "test", freeBytes = { 10L shl 30 }, keyAges = false)
        runBlocking { val n = e.beginSetup(); assertTrue(e.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok) }
        return e
    }
    private fun copies(e: BoxEngine) = e.copiesDir.listFiles().orEmpty().map { it.name }.toSet()

    @Test fun uncertainRootsDeleteNothing() = runBlocking {
        val e = box()
        repeat(BoxEngine.LOG_KEEP + 6) { e.writeCopies(null, true); e.pointerForSnapshot() }
        val before = copies(e)
        val ok = Result.success(Unit)
        var calls = 0
        val prune: suspend (Set<String>, Set<String>) -> Unit = { l, r -> calls++; e.prune(null, l, true, r) }
        assertEquals(Backups.BoxUpkeep.SKIPPED_UNCERTAIN, Backups.maintainBox(ok, Backups.localBoxNames(null), { emptySet() }, prune))
        assertEquals(Backups.BoxUpkeep.SKIPPED_UNCERTAIN, Backups.maintainBox(ok, emptySet(), { null }, prune))
        assertEquals(Backups.BoxUpkeep.SKIPPED_BACKUP_FAILED, Backups.maintainBox(Result.failure(IllegalStateException()), emptySet(), { emptySet() }, prune))
        assertEquals(0, calls)
        assertEquals(before, copies(e))
    }

    @Test fun knownRootsPruneNormallyAndKeepWhatABackupNames() = runBlocking {
        val e = box()
        val named = (1..(BoxEngine.LOG_KEEP + 6)).map { e.writeCopies(null, true); e.pointerForSnapshot()!! }.first()
        val before = copies(e)
        val local = Backups.localBoxNames(files("hobbies-a.json" to backup(BackupFormat.privateBoxExtras(named))))!!
        val r = Backups.maintainBox(Result.success(Unit), local, { emptySet() }) { l, roots -> e.prune(null, l, true, roots) }
        assertEquals(Backups.BoxUpkeep.PRUNED, r)
        val after = copies(e)
        assertTrue("some copies were pruned", after.size < before.size)
        assertTrue("the copy a phone backup names stays", named.name in after)
    }
}

package com.hobbies.tracker.pictures

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.BackupRestoreTest.FakeStores
import com.hobbies.tracker.backup.BackupRestoreTest.Killed
import com.hobbies.tracker.backup.DocStore
import com.hobbies.tracker.backup.FolderBackup
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PictureCopies
import com.hobbies.tracker.backup.PictureRestore
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.backup.RestoreEngine
import com.hobbies.tracker.backup.RestoreResult
import com.hobbies.tracker.backup.SaveStores
import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.pictures.PictureLibraryTest.Companion.png
import com.hobbies.tracker.pictures.PictureLibraryTest.Companion.sha
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** A backup folder in memory, with picture subfolders (the same contract as the SAF folder on the phone). */
open class MemFolder : DocStore {
    val docs = linkedMapOf<String, Pair<String, ByteArray>>()
    val subs = linkedMapOf<String, MemFolder>()
    private var n = 0
    var failWrite = false
    override fun list() = docs.map { DocStore.Doc(it.key, it.value.first, it.value.second.size.toLong()) }
    override fun create(name: String): DocStore.Doc { val id = "d${n++}"; docs[id] = name to ByteArray(0); return DocStore.Doc(id, name) }
    override fun write(id: String, bytes: ByteArray) { if (failWrite) throw IOException("disk full"); docs[id] = docs.getValue(id).first to bytes }
    override fun read(id: String) = String(docs.getValue(id).second, Charsets.UTF_8)
    override fun delete(id: String) { docs.remove(id) }
    override fun readBytes(id: String, limit: Long): ByteArray {
        val b = docs[id]?.second ?: throw IOException("gone")
        if (b.size > limit) throw IOException("too big")
        return b
    }
    override fun subfolder(name: String, create: Boolean): DocStore? = subs[name] ?: if (create) MemFolder().also { subs[name] = it } else null
    /** Closeout F03: the provider says this listing may be incomplete. */
    var incomplete = false
    override fun listComplete(): List<DocStore.Doc>? = if (incomplete) null else list()
    fun pics() = subs[PictureCopies.TEST_FOLDER]
    fun copyOf(sha: String) = pics()!!.docs.entries.first { PictureCopies.shaOf(it.value.first) == sha }
}

/**
 * P4-12a (D153): pictures in backups and exact restore. C03 R01–R06 with the real [RestoreEngine], the real
 * [PictureLibrary] (files in a temp folder) and the real [FolderBackup] / [PictureCopies] / [PictureRestore] code.
 */
class PictureBackupTest {
    private lateinit var dir: File
    private var free = 10L shl 30
    private var tick = 0L

    @Before fun setUp() { dir = Files.createTempDirectory("p412").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    /** One phone: a save (FakeStores) plus its picture library and the backup folder it can read pictures from. */
    inner class Phone(name: String, var folder: DocStore? = null) : SaveStores {
        val base = FakeStores(
            items = listOf(Item(id = 1, title = "Test Manga", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE)),
            settings = PortableSettings(dailyGoal = 3), hero = RpgState(heroClass = "MONK", name = "Pic Monk", gold = 5),
        )
        val root = File(dir, name)
        val store = MemoryLibraryStore()
        val files = mutableMapOf<String, ByteArray>()
        val lib = PictureLibrary(root = File(root, "library"), store = store,
            source = { ref -> AssetSource { r -> ByteArrayInputStream(files[r] ?: throw IOException("404")) } },
            freeBytes = { free }, generation = { gen }, now = { 1_000L })
        var gen: Long? = 0L
        val backups = File(root, "backups").apply { mkdirs() }
        var checkpoint: (String) -> Unit = {}
        // One engine per phone (like the app's shared restore lock): a backup and a restore on the same phone meet.
        private val eng by lazy { RestoreEngine(this, backups, true, "test", clock = { 1_800_000_000_000L + tick++ }, checkpoint = { checkpoint(it) }) }
        fun engine() = eng
        /** Closeout F02/F04: runs right after the titles were replaced (a barrier), and counts store replacements. */
        var onReplaceItems: suspend () -> Unit = {}
        var replaceCount = 0

        override suspend fun readItems() = base.readItems()
        override suspend fun readLogs() = base.readLogs()
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<com.hobbies.tracker.data.LogEntry>) {
            base.replaceItemsAndLogs(items, logs); replaceCount++; onReplaceItems()
        }
        override suspend fun readSettings() = base.readSettings()
        override suspend fun writeSettings(s: PortableSettings) = base.writeSettings(s)
        override suspend fun readHero() = base.readHero()
        override suspend fun writeHero(s: RpgState) = base.writeHero(s)
        override suspend fun writeHero(s: RpgState, imported: Boolean) = base.writeHero(s, imported)
        override suspend fun clearRestoreMark() = base.clearRestoreMark()
        override suspend fun readLibrary() = lib.manifest()
        override suspend fun replaceLibrary(entries: List<PictureEntry>) = lib.replaceForRestore(entries)
        override suspend fun preparePictures(entries: List<PictureEntry>) =
            if (PictureManifest.neededFiles(entries).isEmpty()) null else PictureRestore.prepare(lib, entries, { folder }, true)
        override suspend fun pictureFilesProblem(entries: List<PictureEntry>) = lib.bytesProblem(entries)
        override suspend fun checkPictureFiles() { lib.verifyAll() }

        /** Registers and downloads a picture (the P4-11 path). */
        suspend fun own(id: String, bytes: ByteArray, w: Int = 64, h: Int = 48, ready: Boolean = true): AssetVersion {
            val v = AssetVersion(assetId = id, version = 1, kind = "test", sha256 = sha(bytes), bytes = bytes.size.toLong(), mime = "image/png",
                width = w, height = h, source = "test:$id", createdAt = 7L, refs = setOf("ledger:e-$id"))
            files["test:$id"] = bytes
            assertTrue(lib.register(v) is Registered.New)
            if (ready) assertTrue(lib.fetch(id, 1) is Fetched.Ready)
            return store.get(id, 1)!!
        }

        suspend fun fp() = base.fp() + "|" + PictureManifest.fingerprint(readLibrary())
        fun journal() = File(backups, RestoreEngine.JOURNAL).exists()
        fun blobs() = File(root, "library/blobs").listFiles()?.filter { it.isFile }?.size ?: 0
        /** "A new phone": the files move aside, the rows go (test only). */
        suspend fun wipe() {
            lib.paused {
                File(root, "library/blobs").renameTo(File(root, "aside-${tick++}"))
                lib.replaceForRestore(emptyList())
            }
        }
        fun plan(data: BackupData) = PictureCopies.Plan(
            needed = PictureManifest.neededFiles(BackupFormat.libraryOf(data).orEmpty()),
            localFile = { s -> lib.blobFile(s).takeIf { it.isFile }?.inputStream() },
            localNeeded = emptySet(),
            localOk = { s -> lib.blobFile(s).let { it.isFile && PictureLibrary.sha256(it) == s } },
        )
        suspend fun backupTo(f: MemFolder, now: Long = 1_795_000_000_000 + tick++ * 60_000): BackupData {
            val d = engine().snapshot()
            FolderBackup.write(f, BackupFormat.encode(d), "hobbies-TEST-backup", true, 7, now = now, random = { tick.toInt() }, pictures = plan(d))
            return d
        }
    }

    private fun ok(text: String) = BackupCheck.inspect(text, true) as? Inspection.Ok ?: throw AssertionError("${BackupCheck.inspect(text, true)}")
    private fun newest(f: MemFolder) = ok(f.docs.values.filter { it.first.endsWith(".json") }.maxByOrNull { it.first }!!.second.toString(Charsets.UTF_8)).data

    // ------------------------------------------------------------------ format and manifest

    @Test fun format14_carries_the_manifest_and_a_format13_app_refuses_it() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1)); p.own("world.b", png(32, 32, 2), w = 32, h = 32); p.own("card.c", png(64, 48, 3), ready = false)
        val d = p.engine().snapshot()
        assertEquals(33, d.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17; P5-01: 16 (story); P4-14b: 15 (marks); the manifest is unchanged
        val lib = BackupFormat.libraryOf(d)!!
        assertEquals(listOf("card.c", "hero.a", "world.b"), lib.map { it.assetId })
        assertEquals(listOf("PENDING", "BYTES", "BYTES"), lib.map { it.need })
        val text = BackupFormat.encode(d)
        val i = ok(text)
        assertEquals(3, i.preview.pictures); assertEquals(2, i.preview.pictureFiles)
        val old = BackupCheck.inspect(text, true, current = 13)
        assertTrue(old is Inspection.Problem && old.reason.contains("newer version"))
        // The bytes are never inside the backup file.
        assertFalse(text.contains("\"blob\"")); assertTrue(text.length < 20_000)
    }

    @Test fun manifest_fields_are_exactly_the_owned_record_no_device_bookkeeping_no_secrets() {
        val e = PictureEntry("a.b", 1, "k", "0".repeat(64), 1, "image/png", 1, 1, "test:a", createdAt = 1, refs = listOf("r"), need = "BYTES")
        val keys = (PictureManifest.encode(listOf(e)) as kotlinx.serialization.json.JsonArray)[0].let { (it as kotlinx.serialization.json.JsonObject).keys }
        assertEquals(setOf("assetId", "version", "kind", "sha256", "bytes", "mime", "width", "height", "source", "provider", "model",
            "promptVersion", "jobRef", "createdAt", "spoiler", "revealed", "canonical", "refs", "need"), keys)
    }

    /**
     * DEFERRED closeout B-6 (P4-17a): [PictureCopies.ensure] itself, called directly, refuses a picture that is missing on
     * this phone or damaged there (no copy left in the folder), and reuses a good copy the folder already has.
     */
    @Test fun ensure_refuses_a_missing_or_damaged_phone_picture_and_reuses_a_good_copy() {
        val b = png(64, 48, 7)
        val e = PictureEntry("a.b", 1, "k", sha(b), b.size.toLong(), "image/png", 64, 48, "test:a", createdAt = 1, refs = listOf("r"), need = "BYTES")
        val folder = MemFolder()
        val sub = folder.subfolder(PictureCopies.TEST_FOLDER, true)!!
        val missing = runCatching { PictureCopies.ensure(sub, mapOf(e.sha256 to e)) { null } }.exceptionOrNull()
        assertTrue("missing: ${missing?.message}", missing?.message?.contains("missing on this phone") == true)
        val damaged = runCatching { PictureCopies.ensure(sub, mapOf(e.sha256 to e)) { b.copyOf().also { it[100] = (it[100] + 1).toByte() }.inputStream() } }.exceptionOrNull()
        assertTrue("damaged: ${damaged?.message}", damaged?.message?.contains("damaged") == true)
        assertEquals("nothing is left in the folder after a refusal", 0, sub.list().size)
        val made = PictureCopies.ensure(sub, mapOf(e.sha256 to e)) { b.inputStream() }
        assertEquals(1, sub.list().size)
        // The copy is reused, even when the phone's own file has gone since.
        assertEquals(made, PictureCopies.ensure(sub, mapOf(e.sha256 to e)) { null })
        assertEquals(1, sub.list().size)
    }

    @Test fun a_save_without_pictures_writes_no_section_and_old_seals_are_unchanged() = runBlocking {
        val p = Phone("a")
        val d = p.engine().snapshot()
        assertNull(d.extras[BackupFormat.EXTRA_LIBRARY])
        assertEquals(emptyList<PictureEntry>(), BackupFormat.libraryOf(d))
        // A format-13 file says nothing about pictures.
        val v13 = BackupFormat.seal(d.copy(version = 13, checksum = null))
        assertNull(BackupFormat.libraryOf(v13))
        assertTrue(BackupCheck.inspect(BackupFormat.encode(v13), true) is Inspection.Ok)
    }

    @Test fun a_damaged_or_odd_pictures_section_is_refused_before_anything_changes() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        val d = p.engine().snapshot()
        fun with(e: kotlinx.serialization.json.JsonElement) = BackupFormat.encode(BackupFormat.seal(d.copy(extras = d.extras + (BackupFormat.EXTRA_LIBRARY to e), checksum = null)))
        val good = BackupFormat.libraryOf(d)!!
        val cases = mapOf(
            "not a list" to kotlinx.serialization.json.JsonPrimitive("x"),
            "duplicate" to PictureManifest.encode(good + good),
            "unknown need" to PictureManifest.encode(good.map { it.copy(need = "MAYBE") }),
            "bad sha" to PictureManifest.encode(good.map { it.copy(sha256 = "zz") }),
            "no owner" to PictureManifest.encode(good.map { it.copy(refs = emptyList()) }),
            "one file two ways" to PictureManifest.encode(good + good.map { it.copy(assetId = "hero.b", width = 65) }),
        )
        for ((why, e) in cases) assertTrue(why, BackupCheck.inspect(with(e), true) is Inspection.Problem)
        // An unknown field (a newer manifest) is refused, never half-read.
        val extra = kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonObject(
            (PictureManifest.encode(good) as kotlinx.serialization.json.JsonArray)[0].let { it as kotlinx.serialization.json.JsonObject } +
                ("future" to kotlinx.serialization.json.JsonPrimitive(1)))))
        assertTrue(BackupCheck.inspect(with(extra), true) is Inspection.Problem)
    }

    @Test fun format34_is_refused() = runBlocking { // P7-08: 33 is today's format; P6-11b: 32; Media cards C2: 31; Media cards A: 30, so the next one is refused (P6-09: 29; P6-04a: 28)
        val p = Phone("a")
        val d = p.engine().snapshot()
        val r = BackupCheck.inspect(BackupFormat.encode(BackupFormat.seal(d.copy(version = 34, checksum = null))), true)
        assertTrue(r is Inspection.Problem && r.reason.contains("newer version"))
    }

    // ------------------------------------------------------------------ folder copies

    @Test fun picture_copies_are_written_once_checked_and_reused() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1)); p.own("world.b", png(64, 48, 2)); p.own("dup.c", png(64, 48, 1)) // same bytes as hero.a
        val f = MemFolder()
        p.backupTo(f)
        assertEquals(2, f.pics()!!.docs.size) // one file per picture, shared bytes once
        p.backupTo(f)
        assertEquals(2, f.pics()!!.docs.size) // reused, not copied again
        assertEquals(2, f.docs.values.count { it.first.endsWith(".json") })
        f.pics()!!.docs.values.forEach { (name, b) -> assertEquals(name, sha(b)) }
    }

    @Test fun a_failed_picture_copy_writes_no_backup_file() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        val f = MemFolder()
        f.subfolder(PictureCopies.TEST_FOLDER, true)
        f.pics()!!.failWrite = true
        try { p.backupTo(f); fail() } catch (_: Exception) {}
        assertEquals(0, f.docs.values.count { it.first.endsWith(".json") })
        assertEquals(0, f.pics()!!.docs.size) // the half-written copy was removed
        // A picture missing on the phone never makes a file pointing to nothing (closeout F01: the backup's own check
        // finds it first: no longer ready, recorded as pending, so the backup carries no bytes for it).
        f.pics()!!.failWrite = false
        File(p.root, "library/blobs").listFiles()!!.forEach { it.renameTo(File(p.root, it.name)) }
        val d = p.backupTo(f)
        assertEquals(listOf(PictureEntry.NEED_PENDING), BackupFormat.libraryOf(d)!!.map { it.need })
        assertEquals(DownloadState.BROKEN, p.store.get("hero.a", 1)!!.state)
        assertEquals(0, f.pics()!!.docs.size)
        assertEquals(1, f.docs.values.count { it.first.endsWith(".json") }) // that backup is whole: it needs no picture bytes
    }

    @Test fun a_damaged_copy_of_another_size_gets_a_new_copy_beside_it() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1))
        val f = MemFolder()
        p.backupTo(f)
        val (id, pair) = f.copyOf(v.sha256)
        f.pics()!!.docs[id] = pair.first to pair.second.copyOf(100)
        p.backupTo(f)
        assertEquals(setOf(v.sha256, "${v.sha256}.1"), f.pics()!!.docs.values.map { it.first }.toSet())
    }

    // ------------------------------------------------------------------ R05: a new phone restores everything

    @Test fun r05_new_phone_offline_restore_brings_every_picture_back_checksum_exact() = runBlocking {
        val p = Phone("a")
        val owned = listOf(p.own("hero.a", png(64, 48, 1)), p.own("world.b", png(64, 48, 2)), p.own("dup.c", png(64, 48, 1)))
        p.own("card.d", png(64, 48, 4), ready = false)
        val f = MemFolder()
        val d = p.backupTo(f)
        val before = p.fp()
        // Another phone: nothing, no source reachable (provider gone), only the backup folder.
        val q = Phone("b", folder = f)
        q.files.clear()
        val r = q.engine().restore(newest(f))
        assertTrue("$r", r is RestoreResult.Restored)
        assertEquals(before.substringAfter("|"), q.fp().substringAfter("|"))
        assertEquals(PictureManifest.fingerprint(BackupFormat.libraryOf(d)!!), PictureManifest.fingerprint(q.lib.manifest()))
        owned.forEach { v ->
            val file = q.lib.openReady(v.assetId, 1)!!
            assertEquals(v.sha256, PictureLibrary.sha256(file)); assertEquals(v.bytes, file.length())
        }
        assertEquals(DownloadState.QUEUED, q.store.get("card.d", 1)!!.state) // pending stays pending, owned
        assertEquals(setOf("ledger:e-card.d"), q.store.get("card.d", 1)!!.refs)
        assertEquals(2, q.blobs())
        assertFalse(q.journal())
        // The same phone after "a new phone" wipe: the same.
        p.wipe(); p.folder = f
        assertTrue(p.engine().restore(newest(f)) is RestoreResult.Restored)
        assertEquals(before, p.fp())
    }

    // ------------------------------------------------------------------ R02: nothing changes when a picture can't be had

    @Test fun r02_missing_damaged_cut_no_space_no_folder_refuse_with_the_save_untouched() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1)); p.own("world.b", png(64, 48, 2))
        val f = MemFolder()
        p.backupTo(f)
        val data = newest(f)
        val q = Phone("b", folder = f)
        q.own("other.z", png(64, 48, 9))
        val before = q.fp()
        fun expectRefused(why: String, contains: String) = runBlocking {
            val r = q.engine().restore(data)
            assertTrue("$why: $r", r is RestoreResult.NotStarted)
            assertTrue("$why: ${(r as RestoreResult.NotStarted).why}", r.why.contains(contains))
            assertEquals(why, before, q.fp()); assertFalse(why, q.journal())
            assertEquals(why, 0, File(q.root, "library/staging").listFiles()?.size ?: 0)
        }
        val (id, pair) = f.copyOf(v.sha256)
        f.pics()!!.docs.remove(id)
        expectRefused("missing", "not in your backup folder")
        f.pics()!!.docs[id] = pair.first to pair.second.copyOf().also { it[3000] = (it[3000] + 1).toByte() }
        expectRefused("damaged", "damaged")
        f.pics()!!.docs[id] = pair.first to pair.second.copyOf(pair.second.size / 2)
        expectRefused("cut", "cut off")
        f.pics()!!.docs[id] = pair.first to pair.second + byteArrayOf(1, 2, 3)
        expectRefused("longer", "longer than declared")
        f.pics()!!.docs[id] = pair
        free = 1000
        expectRefused("no space", "free space")
        free = 10L shl 30
        q.folder = null
        expectRefused("no folder", "Choose your backup folder")
        q.folder = MemFolder()
        expectRefused("folder without pictures", "no hobbies-TEST-pictures folder")
        // Wrong bytes were set aside in quarantine, never attached; then a good copy restores.
        assertTrue((File(q.root, "library/quarantine").listFiles()?.size ?: 0) >= 3)
        q.folder = f
        assertTrue(q.engine().restore(data) is RestoreResult.Restored)
    }

    @Test fun r02_a_picture_file_damaged_on_the_phone_is_replaced_from_the_folder() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1))
        val f = MemFolder(); p.folder = f
        p.backupTo(f)
        java.io.RandomAccessFile(p.lib.blobFile(v.sha256), "rw").use { it.seek(3000); it.write(0) }
        assertTrue(p.engine().restore(newest(f)) is RestoreResult.Restored)
        assertEquals(v.sha256, PictureLibrary.sha256(p.lib.blobFile(v.sha256)))
        assertEquals(1, File(p.root, "library/quarantine").listFiles()!!.size) // the damaged file was set aside, not deleted
    }

    // ------------------------------------------------------------------ R01: crash at every step

    @Test fun r01_a_kill_at_every_step_gives_one_whole_save_old_or_new_never_mixed() = runBlocking {
        val steps = listOf("pictures-prepared", "journal-written", "stores-written", "committed")
        for (step in steps) {
            val p = Phone("src-$step")
            p.own("hero.a", png(64, 48, 1)); p.own("world.b", png(64, 48, 2))
            val f = MemFolder()
            p.backupTo(f)
            val want = p.fp()
            val q = Phone("dst-$step", folder = f)
            q.base.items = listOf(Item(id = 7, title = "Other", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE))
            q.own("other.z", png(64, 48, 9))
            val old = q.fp()
            q.checkpoint = { if (it == step) throw Killed() }
            try { q.engine().restore(newest(f)); fail(step) } catch (_: Killed) {}
            q.checkpoint = {}
            q.engine().recoverIfNeeded()
            val now = q.fp()
            assertTrue("$step: whole old or whole new", now == old || now == want)
            assertEquals("$step: committed rolls forward, earlier rolls back", if (step == "committed") want else old, now)
            assertFalse(step, q.journal())
            // Every ready picture of whichever save is there opens, checked.
            assertNull(step, q.lib.bytesProblem(q.lib.manifest()))
        }
    }

    @Test fun r01_a_failing_picture_row_write_puts_everything_back() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        val f = MemFolder(); p.backupTo(f)
        val q = Phone("b", folder = f)
        q.own("other.z", png(64, 48, 9))
        val old = q.fp()
        q.store.failReplace = IllegalStateException("disk error")
        val r = q.engine().restore(newest(f))
        assertTrue("$r", r is RestoreResult.RolledBack)
        assertEquals(old, q.fp())
        // Killed inside the picture write: the next start puts the old save back.
        q.store.failReplace = Killed()
        try { q.engine().restore(newest(f)); fail() } catch (_: Killed) {}
        q.engine().recoverIfNeeded()
        assertEquals(old, q.fp())
    }

    @Test fun r01_a_restored_picture_that_fails_its_readback_check_is_not_a_success() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1))
        val f = MemFolder(); p.backupTo(f)
        val q = Phone("b", folder = f)
        val old = q.fp()
        // Damage the file between "prepared" and the readback (as a failing disk would).
        q.checkpoint = { if (it == "stores-written") java.io.RandomAccessFile(q.lib.blobFile(v.sha256), "rw").use { raf -> raf.seek(100); raf.write(0) } }
        val r = q.engine().restore(newest(f))
        assertTrue("$r", r is RestoreResult.RolledBack)
        assertTrue((r as RestoreResult.RolledBack).why.contains("pictures"))
        assertEquals(old, q.fp())
    }

    // Review round 1 (A-F1 / B-H1): a file of the phone's own save that was already damaged before the restore (same
    // length, so P4-11's quick start-up check didn't see it) never blocks the way back.
    @Test fun r01_an_already_damaged_file_of_the_old_save_never_blocks_the_rollback_or_the_recovery() = runBlocking {
        for (step in listOf("journal-written", "stores-written", "readback")) {
            val p = Phone("src-$step")
            val v = p.own("hero.a", png(64, 48, 1))
            val f = MemFolder(); p.backupTo(f)
            val q = Phone("dst-$step", folder = f)
            q.base.items = listOf(Item(id = 7, title = "Other", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE))
            val z = q.own("other.z", png(64, 48, 9))
            q.own("other.y", png(64, 48, 8))
            val old = q.fp()
            java.io.RandomAccessFile(q.lib.blobFile(z.sha256), "rw").use { raf -> raf.seek(100); raf.write(0x5a) }
            if (step == "readback") {
                // The restore itself fails its readback: the result is RolledBack, never NeedsRecovery.
                q.checkpoint = { if (it == "stores-written") java.io.RandomAccessFile(q.lib.blobFile(v.sha256), "rw").use { raf -> raf.seek(100); raf.write(0) } }
                val r = q.engine().restore(newest(f))
                assertTrue("$step: $r", r is RestoreResult.RolledBack)
            } else {
                q.checkpoint = { if (it == step) throw Killed() }
                try { q.engine().restore(newest(f)); fail(step) } catch (_: Killed) {}
                q.checkpoint = {}
                val r = q.engine().recoverIfNeeded()
                assertTrue("$step: $r", r is RestoreResult.RolledBack)
            }
            assertEquals("$step: the old save is back exactly (rows included)", old, q.fp())
            assertFalse(step, q.journal())
            // The library's own check still finds the damaged file (P4-11: BROKEN, set aside, never deleted).
            assertNotNull(step, q.lib.bytesProblem(q.lib.manifest()))
            // And a new restore can start (no stuck restore notes).
            q.checkpoint = {}
            assertTrue(step, q.engine().restore(newest(f)) is RestoreResult.Restored)
        }
    }

    // ------------------------------------------------------------------ review round 1: folder copies re-checked, one backup at a time, preview

    @Test fun a_backup_whose_picture_copy_vanishes_before_its_file_is_written_is_not_kept() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        // Another backup's clean-up removing a copy at the worst moment (the mutex prevents this; this is the second guard).
        val f = object : MemFolder() {
            override fun create(name: String): DocStore.Doc {
                if (name.endsWith(".json")) pics()?.docs?.clear()
                return super.create(name)
            }
        }
        try { p.backupTo(f); fail() } catch (e: Exception) { assertTrue(e.message!!, e.message!!.contains("went missing")) }
        assertEquals(0, f.docs.values.count { it.first.endsWith(".json") })
    }

    // Owner phone test of Hobbies Test 344 (Google Drive): Drive's folder listing can lag behind files it just made, or
    // show them under another id. The guard must read the copies it made by their id, not trust the listing.
    @Test fun a_drive_folder_whose_listing_lags_behind_new_files_still_backs_up_and_restores() = runBlocking {
        class Laggy : MemFolder() {
            val fresh = HashSet<String>()
            override fun list() = super.list().filter { it.id !in fresh }
            override fun create(name: String) = super.create(name).also { fresh += it.id }
            override fun subfolder(name: String, create: Boolean): DocStore? = subs[name] ?: if (create) Laggy().also { subs[name] = it } else null
            fun settle() { fresh.clear(); subs.values.forEach { (it as Laggy).settle() } }
        }
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        p.own("hero.b", png(32, 32, 2), 32, 32)
        val f = Laggy()
        p.backupTo(f)
        assertEquals(1, f.docs.values.count { it.first.endsWith(".json") })
        assertEquals(2, f.pics()!!.docs.size)
        f.settle()
        // External verification follow-up 2: a fresh phone restores from the JSON actually saved in the folder, once Drive
        // has caught up: exactly the same pictures, every file's bytes matching its SHA-256.
        restoresExactly(p, f)
        // A copy really deleted during the backup is still caught (read by id fails, nothing listed).
        val g = object : MemFolder() {
            override fun create(name: String): DocStore.Doc {
                if (name.endsWith(".json")) pics()?.docs?.clear()
                return super.create(name)
            }
        }
        try { p.backupTo(g); fail() } catch (e: Exception) { assertTrue(e.message!!, e.message!!.contains("went missing")) }
    }

    /** A fresh phone restores [f]'s newest saved JSON: same picture list as [p], same hashes, every file checked. */
    private suspend fun restoresExactly(p: Phone, f: MemFolder) {
        val saved = newest(f)
        val q = Phone("restored", folder = f)
        assertTrue(q.engine().restore(saved) is RestoreResult.Restored)
        val want = p.lib.manifest().sortedBy { it.assetId }
        val got = q.lib.manifest().sortedBy { it.assetId }
        assertEquals(want.size, got.size)
        assertEquals(want.map { it.assetId to it.sha256 }, got.map { it.assetId to it.sha256 })
        assertEquals(PictureManifest.neededFiles(want).keys, PictureManifest.neededFiles(got).keys)
        assertTrue(q.lib.missingFiles(got).isEmpty())
        assertNull(q.lib.bytesProblem(got))
    }

    /** Drive giving the picture copies new ids once the backup file is created ([corrupt]: one comes back damaged). */
    private class ReIdFolder(val corrupt: Boolean) : MemFolder() {
        override fun create(name: String): DocStore.Doc {
            if (name.endsWith(".json")) pics()?.let { pf ->
                val old = pf.docs.toList(); pf.docs.clear()
                old.forEachIndexed { i, (id, v) ->
                    pf.docs["drive-$id"] = if (corrupt && i == 0) v.first to v.second.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() } else v
                }
            }
            return super.create(name)
        }
    }

    // External verification follow-up 1: Drive changes a copy's id. The old id can't be read any more; the listed copy
    // under its new id is fully checked and used. A damaged copy under the new id is refused and no backup file is kept.
    @Test fun a_drive_folder_that_changes_copy_ids_backs_up_and_restores_and_refuses_a_damaged_replacement() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        p.own("hero.b", png(32, 32, 2), 32, 32)
        val f = ReIdFolder(corrupt = false)
        p.backupTo(f)
        assertEquals(1, f.docs.values.count { it.first.endsWith(".json") })
        assertTrue(f.pics()!!.docs.keys.all { it.startsWith("drive-") })
        assertEquals(2, f.pics()!!.docs.size)
        restoresExactly(p, f)

        val bad = ReIdFolder(corrupt = true)
        try { p.backupTo(bad); fail() } catch (e: Exception) {
            assertTrue(e.message!!, e.message!!.contains("went missing") || e.message!!.contains("stopped passing its check"))
        }
        assertEquals(0, bad.docs.values.count { it.first.endsWith(".json") })
    }

    // Verification N1: a new phone has no library folder yet; free space is measured on its nearest existing folder.
    @Test fun a_new_phone_without_a_library_folder_measures_real_free_space_and_restores() = runBlocking {
        val missingDir = File(dir, "new-phone/files/library")
        assertFalse(missingDir.exists())
        assertEquals(0L, missingDir.usableSpace) // what the old code read
        assertTrue(LibraryRules.usableSpace(missingDir) > 0)
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        val f = MemFolder(); val d = p.backupTo(f)
        val entries = BackupFormat.libraryOf(d)!!
        // The library's own default free-space reading (no override), on a folder that doesn't exist yet.
        val fresh = PictureLibrary(root = missingDir, store = MemoryLibraryStore(), source = { null })
        val why = PictureRestore.availability(fresh, entries, { f }, true)!!
        if (LibraryRules.usableSpace(dir) > LibraryRules.RESERVE_BYTES + (1L shl 20)) {
            assertFalse(why, why.contains("free space"))
            assertNull(PictureRestore.prepare(fresh, entries, { f }, true))
            assertNull(fresh.bytesProblem(entries))
        }
    }

    @Test fun the_preview_says_where_the_picture_files_are() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1)); p.own("world.b", png(64, 48, 2))
        val f = MemFolder(); val d = p.backupTo(f)
        val entries = BackupFormat.libraryOf(d)!!
        assertEquals("all 2 picture files are on this phone and pass their check", PictureRestore.availability(p.lib, entries, { f }, true))
        val q = Phone("b", folder = f)
        assertEquals("0 of 2 picture files on this phone, 2 to copy from your backup folder (1 MB)", PictureRestore.availability(q.lib, entries, { f }, true))
        free = 0
        assertTrue(PictureRestore.availability(q.lib, entries, { f }, true)!!.endsWith("Not enough free space: the restore will be refused, nothing changes"))
        free = 10L shl 30
        f.pics()!!.docs.remove(f.copyOf(v.sha256).key)
        assertTrue(PictureRestore.availability(q.lib, entries, { f }, true)!!.endsWith("1 can't be found: the restore will be refused, nothing changes"))
        assertTrue(PictureRestore.availability(q.lib, entries, { null }, true)!!.contains("2 can't be found (choose the backup folder with the pictures first)"))
    }

    // ------------------------------------------------------------------ R03: late deliveries and the paused library (A-L3)

    @Test fun r03_a_download_waits_while_the_library_is_paused_and_never_attaches_to_a_replaced_save() = runBlocking {
        val p = Phone("a")
        p.own("late.a", png(64, 48, 5), ready = false)
        val f = MemFolder()
        val other = Phone("o"); other.own("hero.a", png(64, 48, 1)); other.backupTo(f)
        p.folder = f
        val entered = CompletableDeferred<Unit>()
        val fetch = async(kotlinx.coroutines.Dispatchers.Default) { entered.await(); p.lib.fetch("late.a", 1) }
        val r = p.lib.paused {
            entered.complete(Unit)
            delay(200)
            assertFalse("no download runs while the library is paused", fetch.isCompleted)
            p.gen = null // the restore guard is on
            val res = p.engine().restore(newest(f))
            p.gen = 1L // a new restore generation
            res
        }
        assertTrue("$r", r is RestoreResult.Restored)
        val late = withTimeout(5_000) { fetch.await() }
        assertTrue("the late download finds the restored save, without its picture: $late", late is Fetched.Unknown)
        assertNull(p.store.get("late.a", 1))
        assertEquals(1, p.blobs()) // only the restored picture's file
    }

    @Test fun r03_inside_a_paused_library_its_own_calls_go_straight_through() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        val m = withTimeout(5_000) { p.lib.paused { p.lib.manifest().also { p.lib.verifyAll() } } }
        assertEquals(1, m.size)
    }

    // ------------------------------------------------------------------ R04 / R06

    @Test fun r04_pruning_removes_only_copies_no_kept_backup_needs_and_never_the_only_copy() = runBlocking {
        val p = Phone("a")
        val a = p.own("hero.a", png(64, 48, 1))
        val f = MemFolder()
        p.backupTo(f)
        // The save drops hero.a (a restore of another save); its file stays on the phone.
        val b = PictureEntry.of(p.own("world.b", png(64, 48, 2)))
        p.lib.paused { p.lib.replaceForRestore(listOf(b)) }
        // 1 old backup still needs hero.a: kept.
        p.backupTo(f)
        assertEquals(2, f.pics()!!.docs.size)
        // Seven newer backups push the old one out (keep 7): now nobody needs hero.a, and it is on the phone: removed.
        repeat(7) { p.backupTo(f) }
        assertEquals(7, f.docs.values.count { it.first.endsWith(".json") })
        assertEquals(setOf(b.sha256), f.pics()!!.docs.values.map { it.first }.toSet())
        // A copy still needed by a phone backup is kept; so is one whose phone file is gone.
        val g = MemFolder()
        p.lib.paused { p.lib.replaceForRestore(listOf(PictureEntry.of(a.copy(state = DownloadState.READY)), b)) }
        p.backupTo(g)
        p.lib.paused { p.lib.replaceForRestore(listOf(b)) }
        val keepA = p.plan(p.engine().snapshot()).let { PictureCopies.Plan(it.needed, it.localFile, setOf(a.sha256), it.localOk) }
        assertEquals(0, PictureCopies.prune(MemFolder(), g.pics()!!, true, keepA))
        val noLocal = p.plan(p.engine().snapshot()).let { PictureCopies.Plan(it.needed, it.localFile, emptySet(), localOk = { false }) }
        assertEquals(0, PictureCopies.prune(MemFolder(), g.pics()!!, true, noLocal))
        // One of our backups can't be read: nothing is removed at all.
        val h = MemFolder(); p.backupTo(h)
        h.docs[h.docs.keys.first { h.docs[it]!!.first.endsWith(".json") }] = h.docs.values.first { it.first.endsWith(".json") }.first to "{broken".toByteArray()
        h.pics()!!.docs["x"] = a.sha256 to png(64, 48, 1)
        assertEquals(0, PictureCopies.prune(h, h.pics()!!, true, p.plan(p.engine().snapshot())))
        // Unknown phone backups (null) = nothing removed.
        assertEquals(0, PictureCopies.prune(MemFolder(), g.pics()!!, true, PictureCopies.Plan(emptyMap(), { null }, null, { true })))
    }

    @Test fun r06_an_older_backup_leaves_the_pictures_exactly_as_they_are() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1)); p.own("card.b", png(64, 48, 2), ready = false)
        p.store.setState("card.b", 1, DownloadState.FAILED, 3, "test", null)
        val rowsBefore = p.store.all()
        val d = p.engine().snapshot()
        val v13 = BackupFormat.seal(d.copy(version = 13, extras = d.extras - BackupFormat.EXTRA_LIBRARY, checksum = null,
            items = listOf(Item(id = 9, title = "Other", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE))))
        val r = p.engine().restore(ok(BackupFormat.encode(v13)).data)
        assertTrue("$r", r is RestoreResult.Restored)
        assertEquals(rowsBefore, p.store.all()) // not even rewritten (attempts, errors, states unchanged)
        assertEquals(listOf(9L), p.base.items.map { it.id })
    }

    @Test fun r06_no_partial_success_when_a_picture_vanishes_after_the_check() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1))
        val f = MemFolder(); p.backupTo(f)
        val q = Phone("b", folder = f)
        val old = q.fp()
        q.checkpoint = { if (it == "stores-written") q.lib.blobFile(v.sha256).renameTo(File(q.root, "gone")) }
        val r = q.engine().restore(newest(f))
        assertFalse("$r", r is RestoreResult.Restored)
        assertEquals(old, q.fp())
    }

    @Test fun backups_never_hold_keys_tokens_or_the_spending_journal() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        val text = BackupFormat.encode(p.engine().snapshot()).lowercase()
        // ("tokens" alone is a game word here: the hero's streak-freeze tokens. Credentials are spelled out below.)
        listOf("apikey", "api_key", "access_token", "accesstoken", "refresh_token", "refreshtoken", "bearer", "secret",
            "password", "journal", "reservation", "keystore").forEach {
            assertFalse(it, text.contains(it))
        }
    }

    // ================================================================== ChatGPT closeout (7.9): F01–F06, failing first

    /** A copy changed in place (same length) outside its weekly re-check day: a backup that says it succeeded restores. */
    @Test fun f01_every_successful_backup_restores_on_a_new_phone_even_after_same_length_damage() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1)); p.own("world.b", png(64, 48, 2))
        val f = MemFolder()
        p.backupTo(f)
        val (id, pair) = f.copyOf(v.sha256)
        f.pics()!!.docs[id] = pair.first to pair.second.copyOf().also { it[100] = (it[100] + 1).toByte() }
        p.backupTo(f) // default plan: not the re-check day
        val q = Phone("b", folder = f)
        val r = q.engine().restore(newest(f))
        assertTrue("a backup reported as successful must restore: $r", r is RestoreResult.Restored)
        assertNull(q.lib.bytesProblem(q.lib.manifest()))
    }

    /** A backup folder that already holds a damaged copy (same name, same size) before this phone's first backup. */
    @Test fun f01_a_damaged_copy_already_in_the_folder_is_not_trusted() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1))
        val f = MemFolder()
        val sub = f.subfolder(PictureCopies.TEST_FOLDER, create = true)!!
        val good = p.lib.blobFile(v.sha256).readBytes()
        val doc = sub.create(v.sha256); sub.write(doc.id, good.copyOf().also { it[100] = (it[100] + 1).toByte() })
        p.backupTo(f)
        val q = Phone("b", folder = f)
        val r = q.engine().restore(newest(f))
        assertTrue("$r", r is RestoreResult.Restored)
    }

    private suspend fun twoDifferentSaves(): Pair<Phone, MemFolder> {
        val p = Phone("src")
        p.base.logs = listOf(com.hobbies.tracker.data.LogEntry(id = 11, itemId = 1, moment = Moment.QUICK, type = MediaType.MANGA, at = 1_790_000_000_000, minutes = 0, units = 2.0, kind = "PLUS"))
        p.own("hero.a", png(64, 48, 1)); p.own("world.b", png(64, 48, 2))
        val f = MemFolder(); p.backupTo(f)
        val q = Phone("dst", folder = f)
        q.base.items = listOf(Item(id = 7, title = "Other", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE))
        q.base.logs = listOf(com.hobbies.tracker.data.LogEntry(id = 21, itemId = 7, moment = Moment.BEDTIME, type = MediaType.ANIME, at = 1_791_000_000_000, minutes = 24, units = 1.0, kind = "PLUS"))
        q.base.hero = RpgState(heroClass = "MONK", name = "Other Monk", gold = 99)
        q.base.settings = PortableSettings(dailyGoal = 7)
        q.own("other.z", png(64, 48, 9))
        return q to f
    }

    private fun whole(d: BackupData) = listOf(d.items.map { it.title }, d.logs.map { it.id }, d.rpg?.let { BackupFormat.decodeHero(it).name },
        d.settings?.dailyGoal, BackupFormat.libraryOf(d)?.map { it.assetId })

    /** A backup taken while a restore is halfway (titles replaced, hero and pictures not yet) is one whole save. */
    @Test fun f02_a_backup_during_a_restore_is_one_whole_save() = runBlocking {
        val (q, f) = twoDifferentSaves()
        val src = newest(f)
        val oldWhole = whole(q.engine().snapshot())
        val inside = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        q.onReplaceItems = { if (!inside.isCompleted) { inside.complete(Unit); release.await() } }
        val restore = async { q.engine().restore(src) }
        inside.await()
        val backup = async { q.engine().snapshot() }
        repeat(20) { yield() }
        release.complete(Unit)
        val r = restore.await(); val snap = backup.await()
        assertTrue("$r", r is RestoreResult.Restored)
        val newWhole = whole(q.engine().snapshot())
        assertNotEquals(oldWhole, newWhole)
        assertTrue("the backup is the old or the new save, never a mix: ${whole(snap)}", whole(snap) == oldWhole || whole(snap) == newWhole)
        assertEquals(newWhole, whole(snap))
    }

    /** The same while the next start puts the old save back after a crash. */
    @Test fun f02_a_backup_during_a_recovery_is_one_whole_save() = runBlocking {
        val (q, f) = twoDifferentSaves()
        val oldWhole = whole(q.engine().snapshot())
        q.checkpoint = { if (it == "stores-written") throw Killed() }
        try { q.engine().restore(newest(f)); fail() } catch (_: Killed) {}
        q.checkpoint = {}
        val inside = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        q.onReplaceItems = { if (!inside.isCompleted) { inside.complete(Unit); release.await() } }
        val rec = async { q.engine().recoverIfNeeded() }
        inside.await()
        val backup = async { q.engine().snapshot() }
        repeat(20) { yield() }
        release.complete(Unit)
        assertTrue(rec.await() is RestoreResult.RolledBack)
        assertEquals(oldWhole, whole(backup.await()))
    }

    /** A kept manual backup that can't be read right now, or a file that doesn't inspect: no picture copy is removed. */
    @Test fun f03_an_unreadable_manual_backup_or_an_odd_json_stops_all_pruning() = runBlocking {
        for (case in listOf("unreadable", "odd")) {
            val p = Phone("a-$case")
            val a = p.own("hero.a", png(64, 48, 1)); val b = p.own("world.b", png(64, 48, 2))
            val f = object : MemFolder() {
                var unreadable: String? = null
                override fun read(id: String) = if (id == unreadable) throw IOException("provider error") else super.read(id)
            }
            val d = p.backupTo(f)
            // A kept manual copy needing B; the dated backup is gone.
            val dated = f.docs.entries.first { it.value.first.endsWith(".json") }
            f.docs.remove(dated.key)
            val manual = f.create("My copy.json"); f.write(manual.id, BackupFormat.encode(d).toByteArray())
            if (case == "unreadable") f.unreadable = manual.id
            else { val odd = f.create("notes.json"); f.write(odd.id, "{ not a backup".toByteArray()) }
            // A new backup that needs only A, with B still checked on this phone: B's copy may only go if nothing is uncertain.
            val onlyA = PictureCopies.Plan(mapOf(a.sha256 to p.plan(d).needed.getValue(a.sha256)), p.plan(d).localFile, emptySet(), p.plan(d).localOk)
            val dA = BackupFormat.seal(d.copy(extras = d.extras + BackupFormat.libraryExtras(BackupFormat.libraryOf(d)!!.filter { it.assetId == "hero.a" }), checksum = null))
            FolderBackup.write(f, BackupFormat.encode(dA), "hobbies-TEST-backup", true, 7, now = 1_797_000_000_000, random = { 5 }, pictures = onlyA)
            assertTrue("$case: B's copy is kept", f.pics()!!.docs.values.any { PictureCopies.shaOf(it.first) == b.sha256 })
        }
    }

    /** A file on this phone with the right bytes but another declared type or size: refused before anything changes. */
    @Test fun f04_a_local_file_that_does_not_match_its_description_is_refused_at_step_0() = runBlocking {
        for (change in listOf("width", "mime")) {
            val p = Phone("a-$change")
            p.own("hero.a", png(64, 48, 1))
            val d = p.engine().snapshot()
            val lib = BackupFormat.libraryOf(d)!!.map { if (change == "width") it.copy(width = 65) else it.copy(mime = "image/webp") }
            val odd = BackupFormat.seal(d.copy(extras = d.extras + BackupFormat.libraryExtras(lib), checksum = null))
            val before = p.fp(); p.replaceCount = 0
            val r = p.engine().restore(ok(BackupFormat.encode(odd)).data)
            assertTrue("$change: $r", r is RestoreResult.NotStarted)
            assertEquals(change, 0, p.replaceCount)
            assertFalse(change, p.journal())
            assertEquals(change, before, p.fp())
            assertNull("the valid shared file stays", p.lib.bytesProblem(p.lib.manifest()))
            assertTrue(change, PictureRestore.availability(p.lib, lib, { null }, true)!!.contains("refused"))
        }
    }

    /** A-L3: nothing changes the library while it is paused, also not "reveal" from another coroutine. */
    @Test fun f05_reveal_waits_while_the_library_is_paused() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        val outer = this
        var job: kotlinx.coroutines.Job? = null
        p.lib.paused {
            job = outer.launch { p.lib.reveal("hero.a", 1) }
            repeat(20) { yield() }
            assertFalse("reveal ran during the pause", p.store.get("hero.a", 1)!!.revealed)
        }
        job!!.join()
        assertTrue(p.store.get("hero.a", 1)!!.revealed)
    }

    /** Format 14 is strict: numbers and booleans must be JSON numbers and booleans, not strings. */
    @Test fun f06_quoted_numbers_and_booleans_are_refused() = runBlocking {
        val p = Phone("a")
        p.own("hero.a", png(64, 48, 1))
        val d = p.engine().snapshot()
        val section = d.extras.getValue(BackupFormat.EXTRA_LIBRARY) as kotlinx.serialization.json.JsonArray
        val entry = section[0] as kotlinx.serialization.json.JsonObject
        assertEquals(1, PictureManifest.decode(section).size) // the valid one still reads
        for ((k, v) in listOf("version" to "1", "width" to "64", "bytes" to entry.getValue("bytes").toString(), "revealed" to "false", "canonical" to "false", "createdAt" to "7")) {
            val bad = kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonObject(entry + (k to kotlinx.serialization.json.JsonPrimitive(v)))))
            try { PictureManifest.decode(bad); fail("$k as a string was accepted") } catch (e: AssertionError) { throw e } catch (_: Exception) {}
            val sealed = BackupFormat.encode(BackupFormat.seal(d.copy(extras = d.extras + (BackupFormat.EXTRA_LIBRARY to bad), checksum = null)))
            assertFalse(k, BackupCheck.inspect(sealed, true) is Inspection.Ok)
        }
    }

    /** F01: a damaged file on this phone (same length) is found by the backup's own check: never carried as ready. */
    @Test fun f01_a_damaged_local_file_is_never_carried_as_ready_and_every_successful_backup_restores() = runBlocking {
        val p = Phone("a")
        val a = p.own("hero.a", png(64, 48, 1)); p.own("world.b", png(64, 48, 2))
        java.io.RandomAccessFile(p.lib.blobFile(a.sha256), "rw").use { raf -> raf.seek(100); raf.write(0x5a) }
        val f = MemFolder()
        val d = p.backupTo(f)
        assertEquals(mapOf("hero.a" to PictureEntry.NEED_PENDING, "world.b" to PictureEntry.NEED_BYTES), BackupFormat.libraryOf(d)!!.associate { it.assetId to it.need })
        assertEquals(DownloadState.BROKEN, p.store.get("hero.a", 1)!!.state)
        val q = Phone("b", folder = f)
        assertTrue(q.engine().restore(newest(f)) is RestoreResult.Restored)
        assertEquals(DownloadState.QUEUED, q.store.get("hero.a", 1)!!.state) // owned, downloads again
        assertEquals(DownloadState.READY, q.store.get("world.b", 1)!!.state)
    }

    /** F01: the publication guard re-checks every copy it relies on, not only its name. */
    @Test fun f01_a_copy_damaged_while_the_backup_file_is_written_fails_the_backup() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1))
        val f = object : MemFolder() {
            override fun create(name: String): DocStore.Doc {
                if (name.endsWith(".json")) pics()?.let { pf -> val (id, pair) = copyOf(v.sha256); pf.docs[id] = pair.first to pair.second.copyOf().also { it[100] = (it[100] + 1).toByte() } }
                return super.create(name)
            }
        }
        try { p.backupTo(f); fail() } catch (e: Exception) { assertTrue("$e", e.message.orEmpty().contains("stopped passing its check")) }
        assertEquals(0, f.docs.values.count { it.first.endsWith(".json") })
    }

    /** F03: an incomplete listing of either folder, or of the phone's own backups: nothing is removed. */
    @Test fun f03_an_incomplete_listing_stops_all_pruning_and_a_certain_one_still_prunes() = runBlocking {
        val p = Phone("a")
        val a = p.own("hero.a", png(64, 48, 1))
        val g = MemFolder(); p.backupTo(g)
        val b = PictureEntry.of(p.own("world.b", png(64, 48, 2)))
        p.lib.paused { p.lib.replaceForRestore(listOf(b)) }
        val plan = p.plan(p.engine().snapshot()) // needs only world.b; hero.a is still checked on the phone
        val empty = MemFolder()
        empty.incomplete = true
        assertEquals(0, PictureCopies.prune(empty, g.pics()!!, true, plan))
        empty.incomplete = false
        g.pics()!!.incomplete = true
        assertEquals(0, PictureCopies.prune(empty, g.pics()!!, true, plan))
        g.pics()!!.incomplete = false
        assertEquals(0, PictureCopies.prune(empty, g.pics()!!, true, PictureCopies.Plan(plan.needed, plan.localFile, null, plan.localOk)))
        assertTrue(g.pics()!!.docs.values.any { it.first == a.sha256 })
        // Everything certain: the copy no kept backup needs goes (positive case kept).
        assertEquals(1, PictureCopies.prune(empty, g.pics()!!, true, plan))
        assertFalse(g.pics()!!.docs.values.any { it.first == a.sha256 })
    }

    /** F05: a registration (same ID, new version) also waits while the library is paused. */
    @Test fun f05_a_registration_waits_while_the_library_is_paused() = runBlocking {
        val p = Phone("a")
        val v = p.own("hero.a", png(64, 48, 1))
        val outer = this
        var job: kotlinx.coroutines.Job? = null
        p.lib.paused {
            job = outer.launch { p.lib.register(v.copy(version = 2, state = DownloadState.QUEUED)) }
            repeat(20) { yield() }
            assertNull("a registration ran during the pause", p.store.get("hero.a", 2))
        }
        job!!.join()
        assertNotNull(p.store.get("hero.a", 2))
    }

    // ------------------------------------------------------------------ P4-11 carry-overs

    @Test fun n1_a_source_sending_more_than_declared_counts_as_wrong_bytes() = runBlocking {
        val p = Phone("a")
        val b = png(64, 48, 1)
        p.own("hero.a", b, ready = false)
        p.files["test:hero.a"] = b + byteArrayOf(1, 2, 3)
        val r = p.lib.fetch("hero.a", 1)
        assertTrue("$r", r is Fetched.Failed && r.reason.contains("longer than declared"))
        assertEquals(1, File(p.root, "library/quarantine").listFiles()!!.size)
        repeat(2) { p.lib.fetch("hero.a", 1) }
        assertEquals(DownloadState.FAILED, p.store.get("hero.a", 1)!!.state) // wrong bytes, not endless network retries
    }

    @Test fun bf7_an_unknown_state_from_a_newer_build_reads_as_queued() {
        assertEquals(DownloadState.QUEUED, stateOf("SOMETHING_NEW"))
        assertEquals(DownloadState.READY, stateOf("READY"))
    }

    @Test fun static_the_restore_pauses_the_library_and_recovery_too() {
        val t = File("src/main/java/com/hobbies/tracker/backup/Backups.kt").readText()
        assertTrue(t.contains("withPicturesPaused(c, needed) { engine(c).restore(data, beforeRelease) }"))
        assertTrue(t.contains("withPicturesPaused(c, needed = false) { e.recoverIfNeeded() }"))
        // Android's own backup still leaves the library out (its 25 MB limit; rows without files).
        listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml").forEach {
            assertTrue(File(it).readText().contains("<exclude domain=\"database\" path=\"library.db\"/>"))
        }
    }

    @Test fun manifest_round_trip_and_fingerprint_are_stable() {
        val e1 = PictureEntry("b.b", 1, "k", "1".repeat(64), 10, "image/png", 2, 2, "test:b", createdAt = 1, refs = listOf("r1", "r2"), need = "BYTES")
        val e2 = e1.copy(assetId = "a.a", need = "PENDING")
        assertEquals(PictureManifest.fingerprint(listOf(e1, e2)), PictureManifest.fingerprint(listOf(e2, e1)))
        assertEquals(listOf(e2, e1), PictureManifest.decode(PictureManifest.encode(listOf(e1, e2))))
        assertNotEquals(PictureManifest.fingerprint(listOf(e1)), PictureManifest.fingerprint(listOf(e1.copy(revealed = true))))
        assertTrue(PictureManifest.problem(listOf(e1.copy(refs = listOf("r2", "r1")))) != null)
    }
}

package com.hobbies.tracker.pictures

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import com.hobbies.tracker.backup.DocStore
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

/** The rows in memory, with the same contract as [RoomLibraryStore] (atomic calls; rows leave only by an exact restore). */
class MemoryLibraryStore : LibraryStore {
    val rows = linkedMapOf<String, AssetVersion>()
    val events = mutableListOf<Triple<String, String, String>>()
    private fun k(id: String, v: Int) = "$id@$v"
    override suspend fun get(assetId: String, version: Int) = rows[k(assetId, version)]
    override suspend fun all() = rows.values.toList()
    override suspend fun insert(v: AssetVersion) { require(rows[v.key] == null) { "duplicate primary key" }; rows[v.key] = v }
    override suspend fun addRefs(assetId: String, version: Int, refs: Set<String>): Int {
        val v = rows.getValue(k(assetId, version)); val added = refs - v.refs
        rows[v.key] = v.copy(refs = v.refs + refs); return added.size
    }
    override suspend fun setState(assetId: String, version: Int, state: DownloadState, attempts: Int, lastError: String?, verifiedAt: Long?) {
        val v = rows.getValue(k(assetId, version))
        rows[v.key] = v.copy(state = state, attempts = attempts, lastError = lastError, verifiedAt = verifiedAt)
    }
    override suspend fun setRevealed(assetId: String, version: Int, revealed: Boolean) {
        val v = rows.getValue(k(assetId, version)); rows[v.key] = v.copy(revealed = revealed)
    }
    override suspend fun event(at: Long, kind: String, key: String, detail: String) { events += Triple(kind, key, detail) }
    override suspend fun removeUncommitted(assetId: String, version: Int, sha256: String, ref: String): Boolean {
        val v = rows[k(assetId, version)] ?: return false
        if (v.sha256 != sha256 || v.refs != setOf(ref)) return false
        rows.remove(v.key); return true
    }
    /** Tests may make the restore's row write fail (or "kill" the app) to prove the way back. */
    var failReplace: Throwable? = null
    override suspend fun replaceAllForRestore(rows: List<AssetVersion>) {
        failReplace?.let { failReplace = null; throw it }
        this.rows.clear(); rows.forEach { this.rows[it.key] = it }
    }
}

class PictureLibraryTest {
    private lateinit var dir: File
    private lateinit var store: MemoryLibraryStore
    private var free = 10L shl 30
    private var gen: Long? = 0L
    private val files = mutableMapOf<String, ByteArray>()
    /** Optional per-ref behaviour (cut, corrupt, change the generation while reading…). */
    private val behaviour = mutableMapOf<String, (ByteArray) -> InputStream>()
    private var opens = 0
    private lateinit var lib: PictureLibrary

    @Before fun setUp() {
        dir = Files.createTempDirectory("plib").toFile()
        store = MemoryLibraryStore()
        lib = newLib()
    }
    @After fun tearDown() { dir.deleteRecursively() }

    private var openOut: (File) -> java.io.OutputStream = { java.io.FileOutputStream(it) }
    private fun newLib() = PictureLibrary(
        root = File(dir, "library"), store = store, openOut = { openOut(it) },
        source = { ref -> AssetSource { r -> opens++; val b = files[r] ?: throw IOException("404"); behaviour[r]?.invoke(b) ?: ByteArrayInputStream(b) } },
        freeBytes = { free }, generation = { gen }, now = { 1_000L },
    )

    companion object {
        fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        /** A minimal PNG: real signature and IHDR (all the library reads), then filler bytes. */
        fun png(w: Int, h: Int, fill: Int, size: Int = 4000): ByteArray {
            val b = ByteArray(size) { (it * 31 + fill).toByte() }
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(b, 0)
            byteArrayOf(0, 0, 0, 13, 'I'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte()).copyInto(b, 8)
            intArrayOf(w, h).forEachIndexed { i, v -> for (j in 0..3) b[16 + i * 4 + j] = (v ushr (24 - 8 * j)).toByte() }
            return b
        }
    }

    private fun entry(id: String, bytes: ByteArray, w: Int = 64, h: Int = 48, refs: Set<String> = setOf("ledger:e-$id"), ref: String = "test:$id") =
        AssetVersion(assetId = id, version = 1, kind = "test", sha256 = sha(bytes), bytes = bytes.size.toLong(), mime = "image/png",
            width = w, height = h, source = ref, createdAt = 5L, refs = refs).also { files[ref] = bytes }

    private fun stagingCount() = File(dir, "library/staging").listFiles()?.size ?: 0
    private fun blobCount() = File(dir, "library/blobs").listFiles()?.size ?: 0
    private fun quarantineCount() = File(dir, "library/quarantine").listFiles()?.size ?: 0

    @Test fun register_new_same_conflict_invalid() = runBlocking {
        val b = png(64, 48, 1)
        assertTrue(lib.register(entry("hero.a", b)) is Registered.New)
        val same = lib.register(entry("hero.a", b, refs = setOf("ledger:e-hero.a", "ledger:other")))
        assertTrue(same is Registered.Same); assertEquals(1, (same as Registered.Same).addedRefs)
        assertEquals(setOf("ledger:e-hero.a", "ledger:other"), store.get("hero.a", 1)!!.refs)
        val conflict = lib.register(entry("hero.a", png(64, 48, 2)))
        assertTrue(conflict is Registered.Conflict)
        assertEquals(sha(b), store.get("hero.a", 1)!!.sha256) // the accepted version is never overwritten
        assertTrue(lib.register(entry("Hero A", b)) is Registered.Invalid)
        assertTrue(lib.register(entry("hero.b", b, refs = emptySet())) is Registered.Invalid)
        assertTrue(lib.register(entry("hero.c", b).copy(bytes = LibraryRules.MAX_BYTES + 1)) is Registered.Invalid)
        assertTrue(lib.register(entry("hero.d", b).copy(mime = "image/svg+xml")) is Registered.Invalid)
        assertTrue(lib.register(entry("hero.e", b).copy(width = 5000)) is Registered.Invalid)
    }

    @Test fun download_checks_then_ready_with_content_addressed_file() = runBlocking {
        val b = png(64, 48, 3)
        lib.register(entry("boss.1", b))
        val r = lib.fetch("boss.1", 1)
        assertTrue(r is Fetched.Ready)
        val v = store.get("boss.1", 1)!!
        assertEquals(DownloadState.READY, v.state); assertEquals(1000L, v.verifiedAt); assertEquals(1, v.attempts)
        val f = lib.openReady("boss.1", 1)!!
        assertEquals(sha(b), f.name); assertTrue(f.readBytes().contentEquals(b))
        assertEquals(0, stagingCount())
        assertTrue(lib.fetch("boss.1", 1) is Fetched.AlreadyReady)
        assertEquals(1, opens)
    }

    @Test fun interrupted_download_attaches_nothing_and_requeues() = runBlocking {
        val b = png(64, 48, 4, size = 200_000)
        lib.register(entry("boss.2", b))
        behaviour["test:boss.2"] = { bytes -> object : InputStream() {
            var i = 0
            override fun read(): Int = if (i >= 100_000) throw IOException("connection reset") else bytes[i++].toInt() and 0xff
        } }
        val r = lib.fetch("boss.2", 1)
        assertTrue(r is Fetched.Failed)
        val v = store.get("boss.2", 1)!!
        assertEquals(DownloadState.QUEUED, v.state); assertEquals(setOf("ledger:e-boss.2"), v.refs)
        assertEquals(0, stagingCount()); assertEquals(0, blobCount()); assertNull(lib.openReady("boss.2", 1))
        behaviour.clear()
        assertTrue(lib.fetch("boss.2", 1) is Fetched.Ready)
    }

    @Test fun process_death_mid_download_is_recovered_on_start() = runBlocking {
        val b = png(64, 48, 5)
        lib.register(entry("world.1", b))
        // What a killed process leaves behind: a half staging file and a DOWNLOADING row.
        File(dir, "library/staging").mkdirs()
        File(dir, "library/staging/${sha(b)}-1-1.part").writeBytes(b.copyOf(100))
        store.setState("world.1", 1, DownloadState.DOWNLOADING, 0, null, null)
        val again = newLib()
        assertEquals(PictureLibrary.Recovery(stagingCleaned = 1, requeued = 1, broken = 0), again.recover())
        assertEquals(DownloadState.QUEUED, store.get("world.1", 1)!!.state)
        assertEquals(0, stagingCount())
        assertTrue(again.fetch("world.1", 1) is Fetched.Ready)
    }

    @Test fun crash_after_rename_before_ready_reuses_the_verified_file() = runBlocking {
        val b = png(64, 48, 6)
        lib.register(entry("card.1", b))
        File(dir, "library/blobs").mkdirs()
        File(dir, "library/blobs/${sha(b)}").writeBytes(b) // renamed, but the row never turned READY
        store.setState("card.1", 1, DownloadState.DOWNLOADING, 0, null, null)
        val again = newLib(); again.recover()
        free = 0 // reusing an identical verified file needs no new space
        val r = again.fetch("card.1", 1)
        assertTrue(r is Fetched.Ready && r.deduplicated)
        assertEquals(0, opens)
    }

    @Test fun low_space_waits_deletes_nothing_and_resumes() = runBlocking {
        val first = png(64, 48, 7); val second = png(64, 48, 8)
        lib.register(entry("a.1", first)); lib.fetch("a.1", 1)
        lib.register(entry("a.2", second))
        free = LibraryRules.RESERVE_BYTES + second.size - 1 // one byte short of the reserve
        val r = lib.fetch("a.2", 1)
        assertTrue(r is Fetched.WaitingSpace)
        assertEquals(DownloadState.WAITING_SPACE, store.get("a.2", 1)!!.state)
        assertEquals(setOf("ledger:e-a.2"), store.get("a.2", 1)!!.refs)
        assertNotNull(lib.openReady("a.1", 1)) // nothing owned was touched to make room
        assertEquals(1, blobCount()); assertEquals(0, stagingCount())
        free = 10L shl 30
        val drained = lib.drain()
        assertTrue(drained.single() is Fetched.Ready)
        assertEquals(DownloadState.READY, store.get("a.2", 1)!!.state)
    }

    @Test fun disk_full_during_write_waits_instead_of_failing() = runBlocking {
        val b = png(64, 48, 9, size = 100_000)
        lib.register(entry("a.3", b))
        behaviour["test:a.3"] = { _ -> object : InputStream() { override fun read(): Int = throw IOException("write failed: ENOSPC (No space left on device)") } }
        val r = lib.fetch("a.3", 1)
        assertTrue(r is Fetched.WaitingSpace)
        assertEquals(0, store.get("a.3", 1)!!.attempts) // not counted as a bad download
        assertEquals(0, stagingCount())
    }

    @Test fun drain_stops_at_the_first_space_problem() = runBlocking {
        listOf(1, 2, 3).forEach { lib.register(entry("q.$it", png(64, 48, 20 + it))) }
        free = 0
        val r = lib.drain()
        assertEquals(1, r.size); assertTrue(r[0] is Fetched.WaitingSpace)
    }

    @Test fun corrupt_checksum_is_refused_then_failed_after_three_then_manual_retry() = runBlocking {
        val b = png(64, 48, 10)
        lib.register(entry("c.1", b))
        behaviour["test:c.1"] = { bytes -> ByteArrayInputStream(bytes.copyOf().also { it[2000] = (it[2000] + 1).toByte() }) }
        repeat(2) { assertTrue(lib.fetch("c.1", 1) is Fetched.Failed); assertEquals(DownloadState.QUEUED, store.get("c.1", 1)!!.state) }
        assertTrue(lib.fetch("c.1", 1) is Fetched.Failed)
        val v = store.get("c.1", 1)!!
        assertEquals(DownloadState.FAILED, v.state); assertEquals("checksum mismatch", v.lastError); assertEquals(3, v.attempts)
        assertEquals(0, blobCount()); assertEquals(0, stagingCount())
        assertEquals(3, quarantineCount()) // review M1: wrong bytes are set aside, never deleted
        assertTrue(lib.retry("c.1", 1)); behaviour.clear()
        assertTrue(lib.fetch("c.1", 1) is Fetched.Ready)
    }

    @Test fun truncated_too_long_wrong_type_and_wrong_size_are_refused() = runBlocking {
        val b = png(64, 48, 11)
        lib.register(entry("t.short", b)); behaviour["test:t.short"] = { ByteArrayInputStream(it.copyOf(it.size - 10)) }
        assertTrue((lib.fetch("t.short", 1) as Fetched.Failed).reason.startsWith("length"))
        lib.register(entry("t.long", png(64, 48, 12))); behaviour["test:t.long"] = { ByteArrayInputStream(it + byteArrayOf(1, 2, 3)) }
        assertTrue((lib.fetch("t.long", 1) as Fetched.Failed).reason.contains("longer than declared"))
        val notPng = ByteArray(4000) { 7 }
        lib.register(entry("t.type", notPng))
        assertEquals("metadata mismatch: not a picture", (lib.fetch("t.type", 1) as Fetched.Failed).reason)
        lib.register(entry("t.dims", png(64, 48, 13), w = 65))
        assertTrue((lib.fetch("t.dims", 1) as Fetched.Failed).reason.startsWith("metadata mismatch: size"))
        lib.register(entry("t.mime", png(64, 48, 14)).copy(assetId = "t.mime2", mime = "image/webp", source = "test:t.mime"))
        assertTrue((lib.fetch("t.mime2", 1) as Fetched.Failed).reason.startsWith("metadata mismatch: type"))
        // Right bytes, wrong declared metadata: a retry would bring the same bytes, so FAILED at once (closeout fix 1).
        for (id in listOf("t.type", "t.dims", "t.mime2")) assertEquals(id, DownloadState.FAILED, store.get(id, 1)!!.state)
        assertEquals(0, blobCount()); assertEquals(0, stagingCount())
    }

    @Test fun duplicate_bytes_one_file_two_owned_assets() = runBlocking {
        val b = png(64, 48, 15)
        lib.register(entry("dup.a", b)); lib.register(entry("dup.b", b, ref = "test:other-place"))
        assertTrue((lib.fetch("dup.a", 1) as Fetched.Ready).deduplicated.not())
        val second = lib.fetch("dup.b", 1)
        assertTrue(second is Fetched.Ready && second.deduplicated)
        assertEquals(1, blobCount())
        assertEquals(lib.openReady("dup.a", 1), lib.openReady("dup.b", 1))
        assertEquals(setOf("ledger:e-dup.a"), store.get("dup.a", 1)!!.refs) // ownership never merged
        assertEquals(setOf("ledger:e-dup.b"), store.get("dup.b", 1)!!.refs)
    }

    @Test fun concurrent_fetches_of_the_same_bytes_are_serialized() = runBlocking {
        val b = png(64, 48, 16)
        lib.register(entry("p.a", b)); lib.register(entry("p.b", b, ref = "test:p2"))
        val r = listOf(async { lib.fetch("p.a", 1) }, async { lib.fetch("p.b", 1) }, async { lib.fetch("p.a", 1) }).awaitAll()
        assertTrue(r.all { it is Fetched.Ready || it is Fetched.AlreadyReady })
        assertEquals(1, blobCount()); assertEquals(0, stagingCount())
    }

    @Test fun a_restore_during_the_download_quarantines_the_late_bytes() = runBlocking {
        val b = png(64, 48, 17)
        lib.register(entry("s.1", b))
        behaviour["test:s.1"] = { bytes -> gen = 1L; ByteArrayInputStream(bytes) } // a restore starts mid-download
        val r = lib.fetch("s.1", 1)
        assertTrue(r is Fetched.Stale)
        assertEquals(DownloadState.QUEUED, store.get("s.1", 1)!!.state)
        assertEquals(0, blobCount())
        assertEquals(1, File(dir, "library/quarantine").listFiles()!!.size)
        behaviour.clear()
        assertTrue(lib.fetch("s.1", 1) is Fetched.Ready) // the next download (new generation) attaches normally
    }

    @Test fun nothing_is_written_while_a_restore_runs() = runBlocking {
        val b = png(64, 48, 18)
        lib.register(entry("s.2", b))
        gen = null
        assertEquals(Fetched.Paused, lib.fetch("s.2", 1))
        assertEquals(DownloadState.QUEUED, store.get("s.2", 1)!!.state); assertEquals(0, opens)
    }

    @Test fun missing_file_becomes_broken_never_removed_and_check_repairs_or_quarantines() = runBlocking {
        val b = png(64, 48, 19)
        lib.register(entry("m.1", b)); lib.fetch("m.1", 1)
        val blob = File(dir, "library/blobs/${sha(b)}")
        val saved = blob.readBytes(); assertTrue(blob.delete()) // the test, not the library, removes it
        assertEquals(1, newLib().recover().broken)
        val v = store.get("m.1", 1)!!
        assertEquals(DownloadState.BROKEN, v.state); assertEquals(setOf("ledger:e-m.1"), v.refs)
        assertNull(lib.openReady("m.1", 1))
        blob.writeBytes(saved)
        assertEquals(1, lib.verifyAll().repaired)
        assertEquals(DownloadState.READY, store.get("m.1", 1)!!.state)
        blob.writeBytes(saved.copyOf().also { it[3000] = 0 }) // same size, damaged inside
        val check = lib.verifyAll()
        assertEquals(1, check.broken)
        assertFalse(blob.exists()); assertEquals(1, File(dir, "library/quarantine").listFiles()!!.size) // set aside, kept
        assertTrue(lib.fetch("m.1", 1) is Fetched.Ready) // re-download heals it
        assertEquals(1, store.rows.size)
    }

    // ChatGPT review (P4-11 closeout, fix 1): a reused or re-checked blob must match the row's declared type and size,
    // not only its length and SHA-256. A metadata mismatch never becomes or stays READY; the shared good blob and every
    // owner are kept (nothing goes to quarantine because one row declares the wrong metadata).

    private suspend fun sharedReady(b: ByteArray) {
        lib.register(entry("good.1", b))
        assertTrue(lib.fetch("good.1", 1) is Fetched.Ready)
    }
    private suspend fun assertSharedBlobKept(b: ByteArray) {
        assertEquals(DownloadState.READY, store.get("good.1", 1)!!.state)
        assertEquals(setOf("ledger:e-good.1"), store.get("good.1", 1)!!.refs)
        assertTrue(File(dir, "library/blobs/${sha(b)}").readBytes().contentEquals(b))
        assertEquals(0, quarantineCount())
        assertNotNull(lib.openReady("good.1", 1))
    }

    @Test fun reused_blob_with_wrong_dimensions_is_never_ready() = runBlocking {
        val b = png(64, 48, 30); sharedReady(b)
        lib.register(entry("bad.dims", b, w = 128, h = 48))
        val r = lib.fetch("bad.dims", 1)
        assertTrue("$r", r is Fetched.Failed)
        val v = store.get("bad.dims", 1)!!
        assertEquals(DownloadState.FAILED, v.state); assertEquals(setOf("ledger:e-bad.dims"), v.refs)
        assertNull(lib.openReady("bad.dims", 1))
        assertSharedBlobKept(b)
        assertEquals(1, opens) // only good.1 downloaded; the mismatch is found on the reused blob
    }

    @Test fun reused_blob_with_wrong_mime_is_never_ready() = runBlocking {
        val b = png(64, 48, 31); sharedReady(b)
        lib.register(entry("bad.mime", b).copy(mime = "image/webp"))
        assertTrue(lib.fetch("bad.mime", 1) is Fetched.Failed)
        assertEquals(DownloadState.FAILED, store.get("bad.mime", 1)!!.state)
        assertNull(lib.openReady("bad.mime", 1))
        assertSharedBlobKept(b)
    }

    @Test fun normal_dedup_still_reuses_a_matching_shared_blob() = runBlocking {
        val b = png(64, 48, 32); sharedReady(b)
        lib.register(entry("twin.1", b))
        val r = lib.fetch("twin.1", 1)
        assertTrue(r is Fetched.Ready && r.deduplicated)
        assertEquals(1, opens); assertEquals(1, blobCount())
        assertSharedBlobKept(b)
    }

    @Test fun check_all_takes_ready_away_from_a_row_with_wrong_metadata() = runBlocking {
        val b = png(64, 48, 33); sharedReady(b)
        lib.register(entry("old.dims", b, w = 64, h = 99)); lib.register(entry("old.mime", b).copy(mime = "image/jpeg"))
        // As if certified by an older build: READY although the declared metadata does not match the bytes.
        store.setState("old.dims", 1, DownloadState.READY, 1, null, 7L)
        store.setState("old.mime", 1, DownloadState.READY, 1, null, 7L)
        assertNull(lib.openReady("old.mime", 1)) // a mismatched file is never handed out, even while the row says READY
        assertTrue(lib.fetch("old.dims", 1) !is Fetched.AlreadyReady) // the quick path checks the metadata too
        store.setState("old.dims", 1, DownloadState.READY, 1, null, 7L)
        val check = lib.verifyAll()
        assertEquals(3, check.checked); assertEquals(1, check.ok); assertEquals(2, check.mismatched); assertEquals(0, check.broken)
        for (id in listOf("old.dims", "old.mime")) {
            assertEquals(id, DownloadState.FAILED, store.get(id, 1)!!.state)
            assertNull(lib.openReady(id, 1)); assertEquals(setOf("ledger:e-$id"), store.get(id, 1)!!.refs)
        }
        assertSharedBlobKept(b)
    }

    @Test fun broken_row_with_wrong_metadata_is_not_repaired_to_ready() = runBlocking {
        val b = png(64, 48, 34); sharedReady(b)
        lib.register(entry("br.dims", b, w = 10, h = 10)); lib.register(entry("br.ok", b))
        store.setState("br.dims", 1, DownloadState.BROKEN, 1, "file missing", 7L)
        store.setState("br.ok", 1, DownloadState.BROKEN, 1, "file missing", 7L)
        val check = lib.verifyAll()
        assertEquals(1, check.repaired); assertEquals(1, check.mismatched)
        assertEquals(DownloadState.READY, store.get("br.ok", 1)!!.state)
        assertEquals(DownloadState.FAILED, store.get("br.dims", 1)!!.state)
        assertNull(lib.openReady("br.dims", 1))
        assertSharedBlobKept(b)
    }

    @Test fun unreferenced_files_are_listed_never_deleted() = runBlocking {
        File(dir, "library/blobs").mkdirs()
        val stray = File(dir, "library/blobs/${"a".repeat(64)}").apply { writeBytes(byteArrayOf(1)) }
        lib.recover(); lib.verifyAll()
        assertEquals(listOf("a".repeat(64)), lib.unreferencedBlobs())
        assertTrue(stray.exists())
    }

    @Test fun spoiler_versions_are_not_showable_until_revealed() = runBlocking {
        val b = png(64, 48, 22)
        lib.register(entry("story.1", b).copy(spoiler = "chapter-3"))
        assertFalse(store.get("story.1", 1)!!.showable)
        lib.reveal("story.1", 1)
        assertTrue(store.get("story.1", 1)!!.showable)
        assertTrue(entry("plain.1", b).showable)
    }

    @Test fun reserve_and_id_rules() {
        assertTrue(LibraryRules.roomFor(LibraryRules.RESERVE_BYTES + 10, 10))
        assertFalse(LibraryRules.roomFor(LibraryRules.RESERVE_BYTES + 9, 10))
        assertEquals(1L shl 30, LibraryRules.RESERVE_BYTES)
        assertTrue(LibraryRules.validId("lab.p4-10.cheap-id-card"))
        assertFalse(LibraryRules.validId("../etc")); assertFalse(LibraryRules.validId("a/b")); assertFalse(LibraryRules.validId(""))
        assertFalse(LibraryRules.validSha("ABC")); assertTrue(LibraryRules.validSha("0".repeat(64)))
        assertFalse(LibraryRules.validRef("a b")); assertFalse(LibraryRules.validRef("x/../y"))
    }

    @Test fun only_https_sources() {
        assertTrue(HttpsSource.allowed("https://example.org/x.webp"))
        assertFalse(HttpsSource.allowed("http://example.org/x.webp"))
        assertFalse(HttpsSource.allowed("file:///data/x"))
        assertFalse(HttpsSource.allowed("not a url"))
        try { HttpsSource.open("http://example.org/x"); error("must refuse") } catch (e: IOException) { assertEquals("only https sources are allowed", e.message) }
    }


    // ---- review round 1 (M1/F2, M2, F4, F5, E1, E2, L2) ----

    @Test fun wrong_bytes_for_a_version_are_quarantined_and_the_accepted_version_is_untouched() = runBlocking {
        val one = png(64, 48, 30); val two = png(64, 48, 31)
        lib.register(entry("v.x", one)); lib.fetch("v.x", 1)
        lib.register(entry("v.x", two).copy(version = 2, source = "test:v.x2")); files["test:v.x2"] = one // version 2 is served version 1's bytes
        val r = lib.fetch("v.x", 2)
        assertEquals("checksum mismatch", (r as Fetched.Failed).reason)
        assertEquals(1, quarantineCount())
        assertEquals(DownloadState.READY, store.get("v.x", 1)!!.state)
        assertTrue(lib.openReady("v.x", 1)!!.readBytes().contentEquals(one))
        assertNull(lib.openReady("v.x", 2)); assertEquals(sha(two), store.get("v.x", 2)!!.sha256)
        // A READY version is never downloaded again, so it can never be replaced by other bytes.
        files["test:v.x"] = two
        assertTrue(lib.fetch("v.x", 1) is Fetched.AlreadyReady)
        assertTrue(lib.openReady("v.x", 1)!!.readBytes().contentEquals(one))
    }

    @Test fun any_other_error_cleans_up_and_requeues_and_drain_retries() = runBlocking {
        val b = png(64, 48, 32, size = 100_000)
        lib.register(entry("e.1", b))
        behaviour["test:e.1"] = { bytes -> object : InputStream() {
            var i = 0
            override fun read(): Int = if (i >= 30_000) throw IllegalStateException("boom") else bytes[i++].toInt() and 0xff
        } }
        val r = lib.fetch("e.1", 1)
        assertTrue(r is Fetched.Failed)
        assertEquals(DownloadState.QUEUED, store.get("e.1", 1)!!.state); assertEquals(0, stagingCount())
        behaviour.clear()
        assertTrue(lib.drain().single() is Fetched.Ready)
    }

    @Test fun a_failure_while_attaching_never_leaves_the_row_downloading() = runBlocking {
        val failing = object : LibraryStore by store {
            var armed = true
            override suspend fun setState(assetId: String, version: Int, state: DownloadState, attempts: Int, lastError: String?, verifiedAt: Long?) {
                if (armed && state == DownloadState.READY) { armed = false; throw IllegalStateException("disk I/O error") }
                store.setState(assetId, version, state, attempts, lastError, verifiedAt)
            }
        }
        val l = PictureLibrary(File(dir, "library"), failing, { AssetSource { r -> ByteArrayInputStream(files.getValue(r)) } }, { free }, { gen }, { 1_000L })
        val b = png(64, 48, 33)
        l.register(entry("e.2", b))
        assertTrue(l.fetch("e.2", 1) is Fetched.Failed)
        assertEquals(DownloadState.QUEUED, store.get("e.2", 1)!!.state); assertEquals(0, stagingCount())
        val again = l.fetch("e.2", 1) // the verified file is already in place: reused
        assertTrue(again is Fetched.Ready && again.deduplicated)
    }

    @Test fun network_problems_never_make_a_picture_failed_and_errors_are_redacted() = runBlocking {
        val b = png(64, 48, 34)
        lib.register(entry("n.1", b))
        behaviour["test:n.1"] = { _ -> throw IOException("GET https://store.example/x?key=SECRET123 failed") }
        repeat(5) { assertTrue(lib.fetch("n.1", 1) is Fetched.Failed) }
        val v = store.get("n.1", 1)!!
        assertEquals(DownloadState.QUEUED, v.state); assertEquals(5, v.attempts)
        assertFalse(v.lastError!!, v.lastError!!.contains("SECRET123"))
        assertTrue(store.events.none { it.third.contains("SECRET123") })
    }

    @Test fun a_real_write_failure_for_lack_of_space_waits() = runBlocking {
        val b = png(64, 48, 35, size = 200_000)
        lib.register(entry("w.1", b))
        openOut = { f -> object : java.io.FileOutputStream(f) {
            var n = 0
            override fun write(buf: ByteArray, off: Int, len: Int) {
                n += len; if (n > 70_000) throw IOException("write failed: ENOSPC (No space left on device)")
                super.write(buf, off, len)
            }
        } }
        val r = lib.fetch("w.1", 1)
        assertTrue(r is Fetched.WaitingSpace)
        assertEquals(0, stagingCount()); assertEquals(0, blobCount()); assertEquals(0, store.get("w.1", 1)!!.attempts)
    }

    @Test fun fetches_really_run_one_at_a_time_across_threads() = runBlocking {
        val b = png(64, 48, 36)
        val active = java.util.concurrent.atomic.AtomicInteger(0); var most = 0
        val threaded = PictureLibrary(File(dir, "library"), store, {
            AssetSource { r ->
                val now = active.incrementAndGet(); synchronized(this@PictureLibraryTest) { most = maxOf(most, now) }
                Thread.sleep(60); active.decrementAndGet(); ByteArrayInputStream(files.getValue(r))
            }
        }, { free }, { gen }, { 1_000L })
        (1..4).forEach { threaded.register(entry("t.$it", png(64, 48, 40 + it), ref = "test:t$it")) }
        threaded.register(entry("t.5", b))
        (1..5).map { i -> async(kotlinx.coroutines.Dispatchers.Default) { threaded.fetch("t.$i", 1) } }.awaitAll()
        assertEquals(1, most)
        assertEquals(5, store.all().count { it.state == DownloadState.READY })
    }

    @Test fun quarantine_never_overwrites_with_the_same_name_and_clock() = runBlocking {
        val b = png(64, 48, 37)
        lib.register(entry("q.s", b))
        repeat(2) {
            behaviour["test:q.s"] = { bytes -> gen = (gen ?: 0L) + 1; ByteArrayInputStream(bytes) }
            assertTrue(lib.fetch("q.s", 1) is Fetched.Stale)
        }
        assertEquals(2, quarantineCount()) // fixed clock, same sha: both kept
        assertEquals(2, lib.stats().quarantineCount)
    }

    @Test fun sources_are_stable_references_never_secret_urls() {
        assertTrue(LibraryRules.validSource("https://cdn.example.org/a/b.webp"))
        assertTrue(LibraryRules.validSource("lab:cheap-id-card.webp"))
        assertFalse(LibraryRules.validSource("https://cdn.example.org/a.webp?X-Amz-Signature=abc"))
        assertFalse(LibraryRules.validSource("https://cdn.example.org/a.webp#t"))
        assertFalse(LibraryRules.validSource("https://user:pw@cdn.example.org/a.webp"))
        assertFalse(LibraryRules.validSource("http://cdn.example.org/a.webp"))
        assertFalse(LibraryRules.validSource("file:/data/x"))
        assertFalse(LibraryRules.validSource("lab:../x"))
        assertFalse(LibraryRules.validSource(""))
    }

    /**
     * D152 "no eviction": the library has exactly one file delete (unfinished staging files). P4-12a (D153, owner-approved
     * design): its database has exactly one place where rows leave, the exact-restore transaction, called from exactly one
     * place ([PictureLibrary.replaceForRestore]); no picture file is ever deleted.
     */
    @Test fun static_no_delete_paths() {
        val src = File("src/main/java/com/hobbies/tracker/pictures")
        val lib = File(src, "PictureLibrary.kt").readText()
        assertEquals(1, Regex("\\.delete\\(\\)").findAll(lib).count())
        assertTrue(lib.contains("if (f.parentFile?.canonicalFile != staging.canonicalFile) return false\n        return f.delete()"))
        assertFalse(lib.contains("deleteRecursively")); assertFalse(lib.contains("Files.delete"))
        src.listFiles()!!.forEach { f ->
            val t = f.readText()
            val deletes = Regex("DELETE FROM", RegexOption.IGNORE_CASE).findAll(t).count()
            if (f.name == "LibraryDb.kt") {
                // Exactly the two clears of the restore transaction, used only inside replaceAllForRestore, and (P5-14b
                // ChatGPT F08) the two one-row deletes of removeIfOnly, used only there.
                assertEquals(f.name, 4, deletes)
                assertTrue(t.contains("@Query(\"DELETE FROM asset_refs WHERE assetId = :id AND version = :version\") abstract suspend fun deleteRefsOf("))
                assertTrue(t.contains("@Query(\"DELETE FROM asset_versions WHERE assetId = :id AND version = :version\") abstract suspend fun deleteRowOf("))
                assertEquals(2, Regex("deleteRefsOf\\(").findAll(t).count()) // declared + the one call
                assertEquals(2, Regex("deleteRowOf\\(").findAll(t).count())
                assertTrue(t.contains("@Query(\"DELETE FROM asset_refs\") abstract suspend fun clearRefsForRestore()"))
                assertTrue(t.contains("@Query(\"DELETE FROM asset_versions\") abstract suspend fun clearRowsForRestore()"))
                assertEquals(2, Regex("clearRefsForRestore\\(\\)").findAll(t).count()) // declared + the one call
                assertEquals(2, Regex("clearRowsForRestore\\(\\)").findAll(t).count())
            } else assertEquals(f.name, 0, deletes)
            assertFalse(f.name, t.contains("@Delete"))
            assertFalse(f.name, t.contains("deleteRecursively"))
        }
        // The restore transaction is reached only through replaceForRestore (and the store method behind it).
        val all = File("src/main/java").walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
        val callers = all.filter { Regex("\\.replaceAllForRestore\\(").containsMatchIn(it.readText()) }.map { it.name }.sorted()
        assertEquals(listOf("LibraryDb.kt", "PictureLibrary.kt"), callers)
        // An unfinished card pack install's own rows are the only other way out (CardPackStore, by its journal).
        val removers = all.filter { Regex("\\.removeUncommitted\\(").containsMatchIn(it.readText()) }.map { it.name }.sorted()
        assertEquals(listOf("CardPackStore.kt", "PictureLibrary.kt"), removers)
        assertEquals(1, Regex("dao\\.removeIfOnly\\(").findAll(File(src, "LibraryDb.kt").readText()).count())
    }

    @Test fun the_library_is_left_out_of_androids_own_backup() {
        listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml").forEach { p ->
            val t = File(p).readText()
            listOf("library.db", "library.db-shm", "library.db-wal", "library.db-journal").forEach {
                assertTrue("$p $it", t.contains("<exclude domain=\"database\" path=\"$it\"/>"))
            }
            assertFalse(p, t.contains("path=\"library/\""))
        }
    }

    // ---- P5-PICa: P4-13a final closeout F04 (mandatory before any remote download) ----

    /** Runs [block] from inside a download (the source's read). If the library lock were held there, this would hang. */
    private fun duringDownload(block: suspend () -> Unit): (ByteArray) -> InputStream = { bytes ->
        runBlocking { kotlinx.coroutines.withTimeout(5_000) { block() } }
        ByteArrayInputStream(bytes)
    }

    @Test fun review_B1_repair_from_the_backup_folder_reads_the_copy_outside_the_library_lock() = runBlocking {
        val b = png(64, 48, 43)
        val e = entry("rep.a", b)
        lib.register(e)
        var restored = false
        val folder = object : MemFolder() {
            override fun readBytes(id: String, limit: Long): ByteArray {
                // A slow folder (Drive): a restore must be able to finish meanwhile (would time out under the lock).
                runBlocking { kotlinx.coroutines.withTimeout(5_000) { lib.paused { restored = true } } }
                return super.readBytes(id, limit)
            }
        }
        folder.docs["c1"] = e.sha256 to b
        assertEquals(true, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.a", 1, folder))
        assertTrue("the restore finished during the folder read", restored)
        assertEquals(DownloadState.READY, store.get("rep.a", 1)!!.state)
    }

    @Test fun review_B2_repair_says_unavailable_only_when_the_folder_cannot_be_read() = runBlocking {
        val b = png(64, 48, 44)
        val e = entry("rep.b", b)
        lib.register(e)
        assertEquals("no folder chosen", false, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.b", 1, null))
        assertEquals("no copy in the folder", false, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.b", 1, MemFolder()))
        val unreadable = object : MemFolder() { override fun readBytes(id: String, limit: Long): ByteArray = throw java.io.IOException("drive offline") }
        unreadable.docs["c1"] = e.sha256 to b
        assertEquals("a copy that can't be read now", null, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.b", 1, unreadable))
        val loading = MemFolder().apply { docs["c1"] = e.sha256 to b; incomplete = true }
        assertEquals("a listing that may be incomplete (Drive loading)", null, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.b", 1, loading))
        val unlisted = object : MemFolder() { override fun list(): List<DocStore.Doc> = throw java.io.IOException("drive offline") }
        assertEquals("a folder that can't be listed now", null, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.b", 1, unlisted))
        assertTrue(store.get("rep.b", 1)!!.state != DownloadState.READY)
    }

    // ---- P5-PICa ChatGPT closeout (7.4): failing-first F03, F04 ----

    @Test fun closeout_F03_a_temporary_adopt_failure_is_never_a_confirmed_absence() = runBlocking {
        val b = png(64, 48, 45)
        val e = entry("rep.c", b)
        lib.register(e)
        val folder = MemFolder().apply { docs["c1"] = e.sha256 to b }
        free = 0L                                                   // no room right now
        assertEquals("no space now = try later, never lost", null, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.c", 1, folder))
        free = 10L shl 30
        assertEquals("a row that isn't here (yet) = try later", null, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.missing", 1, folder))
        assertEquals(true, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.c", 1, folder))
    }

    @Test fun closeout_F04_a_restore_during_the_folder_read_writes_nothing_and_attaches_nothing() = runBlocking {
        val b = png(64, 48, 46)
        val e = entry("rep.d", b)
        lib.register(e)
        val folder = object : MemFolder() {
            override fun readBytes(id: String, limit: Long): ByteArray { gen = (gen ?: 0L) + 1; return super.readBytes(id, limit) }
        }
        folder.docs["c1"] = e.sha256 to b
        assertEquals(null, com.hobbies.tracker.backup.PictureRepair.one(lib, "rep.d", 1, folder))
        assertTrue(store.get("rep.d", 1)!!.state != DownloadState.READY)
        assertFalse("no file adopted for a save that is no longer current", lib.blobFile(e.sha256).exists())
    }

    @Test fun closeout_F08_inside_a_restore_a_remote_picture_is_never_downloaded_under_the_lock() = runBlocking {
        val b = png(64, 48, 47)
        val e = entry("rem.a", b, ref = "gen:remote-a")
        files["gen:remote-a"] = b
        lib.register(e)
        val before = opens
        val during = lib.paused { lib.fetch("rem.a", 1) }
        assertTrue("not now: $during", during is Fetched.Paused)
        assertEquals("the server was never asked during the restore", before, opens)
        assertEquals(DownloadState.QUEUED, store.get("rem.a", 1)!!.state)
        assertEquals(0, stagingCount())
        assertTrue(lib.fetch("rem.a", 1) is Fetched.Ready)          // afterwards, outside the lock, as normal
        // A local source still works inside a restore (unchanged).
        val l = png(64, 48, 48); files["test:loc.a"] = l
        lib.register(entry("loc.a", l))
        assertTrue(lib.paused { lib.fetch("loc.a", 1) } is Fetched.Ready)
    }

    @Test fun f04_a_slow_download_never_holds_the_library_lock_and_a_restore_meanwhile_gets_no_late_bytes() = runBlocking {
        val b = png(64, 48, 41)
        lib.register(entry("f04.a", b))
        var restored = false
        // A restore runs to its end WHILE the bytes are still coming in (it would time out if the lock were held).
        behaviour["test:f04.a"] = duringDownload { lib.paused { gen = 7L; restored = true } }
        val r = lib.fetch("f04.a", 1)
        assertTrue("the restore finished during the download", restored)
        assertTrue(r is Fetched.Stale)
        assertEquals(DownloadState.QUEUED, store.get("f04.a", 1)!!.state)
        assertEquals(0, blobCount()); assertEquals(1, quarantineCount()); assertEquals(0, stagingCount())
        behaviour.clear()
        assertTrue(lib.fetch("f04.a", 1) is Fetched.Ready) // the next download belongs to the new generation
    }

    @Test fun f04_other_library_work_runs_during_a_download_and_a_replaced_row_is_never_touched() = runBlocking {
        val b = png(64, 48, 42); val other = png(64, 48, 43)
        lib.register(entry("f04.b", b))
        // During the download: another picture registers, and an exact restore replaces this row with other bytes.
        behaviour["test:f04.b"] = duringDownload {
            assertTrue(lib.register(entry("f04.c", other)) is Registered.New)
            lib.paused { lib.replaceForRestore(listOf(PictureEntry.of(entry("f04.b", other).copy(state = DownloadState.QUEUED)))) }
        }
        val r = lib.fetch("f04.b", 1)
        assertTrue(r is Fetched.Stale)
        val row = store.get("f04.b", 1)!!
        assertEquals(sha(other), row.sha256)  // the restored row is left exactly as the restore wrote it
        assertEquals(DownloadState.QUEUED, row.state)
        assertEquals(0, blobCount()); assertEquals(1, quarantineCount())
    }

    @Test fun f04_fetchIf_checks_the_callers_save_again_when_the_bytes_arrive() = runBlocking {
        val b = png(64, 48, 44)
        lib.register(entry("f04.d", b))
        var ours = true
        behaviour["test:f04.d"] = duringDownload { ours = false }   // the save changed while the bytes came in
        val r = lib.fetchIf("f04.d", 1, 0L) { ours }
        assertTrue(r is Fetched.Stale)
        assertEquals(DownloadState.QUEUED, store.get("f04.d", 1)!!.state); assertEquals(0, blobCount())
        assertNull(lib.fetchIf("f04.d", 1, 0L) { false })            // not ours before the start: nothing is read
    }

    @Test fun f04_drain_downloads_one_by_one_without_holding_the_lock() = runBlocking {
        val a = png(64, 48, 45); val c = png(64, 48, 46)
        lib.register(entry("f04.e", a)); lib.register(entry("f04.f", c))
        var checked = false
        behaviour["test:f04.e"] = duringDownload { checked = lib.verifyAll().checked >= 0 }   // a library check runs meanwhile
        val r = lib.drain()
        assertTrue(checked)
        assertEquals(2, r.count { it is Fetched.Ready })
        assertEquals(0, stagingCount())
    }

    @Test fun f04_a_cancelled_download_leaves_no_staging_file_and_no_downloading_row() = runBlocking {
        val b = png(64, 48, 47)
        lib.register(entry("f04.g", b))
        behaviour["test:f04.g"] = { throw kotlinx.coroutines.CancellationException("closed") }
        val r = runCatching { lib.fetch("f04.g", 1) }
        assertTrue(r.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(DownloadState.QUEUED, store.get("f04.g", 1)!!.state); assertEquals(0, stagingCount())
    }
}

class PictureRouteTest {
    @Test fun the_picture_library_page_is_hobbies_test_only() {
        val r = com.hobbies.tracker.ui.screens.SettingsRoutes
        assertEquals("pictures", r.pageKey("pictures", isTest = true, workshopOn = true))
        assertNull(r.pageKey("pictures", isTest = false, workshopOn = false))
        assertTrue(r.allowedRoute("settings/pictures", isTest = true, workshopOn = true))
        assertFalse(r.allowedRoute("settings/pictures", isTest = false, workshopOn = false))
    }
}

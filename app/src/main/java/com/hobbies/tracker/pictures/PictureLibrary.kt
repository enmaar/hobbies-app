package com.hobbies.tracker.pictures

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * The library's rows. Each call is atomic on its own (Room on the phone, a map in tests). Rows are never deleted, with two
 * exceptions: an exact restore ([replaceAllForRestore]) and an unfinished card pack install's own new rows ([removeUncommitted]).
 */
interface LibraryStore {
    suspend fun get(assetId: String, version: Int): AssetVersion?
    suspend fun all(): List<AssetVersion>
    /** Inserts a new row with its refs in one transaction. */
    suspend fun insert(v: AssetVersion)
    /** Adds ownership refs; returns how many were new. */
    suspend fun addRefs(assetId: String, version: Int, refs: Set<String>): Int
    suspend fun setState(assetId: String, version: Int, state: DownloadState, attempts: Int, lastError: String?, verifiedAt: Long?)
    suspend fun setRevealed(assetId: String, version: Int, revealed: Boolean)
    suspend fun event(at: Long, kind: String, key: String, detail: String)
    /**
     * P4-12a (D153): an exact restore replaces every row and owner ref with [rows], in one transaction. The only way rows
     * leave the library, used only by a restore while the library is paused (the replaced rows stay in the restore's
     * safety copy, and no picture file is ever deleted).
     */
    suspend fun replaceAllForRestore(rows: List<AssetVersion>)
    /**
     * P5-14b ChatGPT F08: removes the row [assetId]@[version] (and its refs) only when it still holds [sha256] and its only
     * owner is [ref]; returns whether it went. Used only for rows an unfinished card pack install added (its journal names
     * them and its registry never did). The picture file stays (content-addressed, maybe shared).
     */
    suspend fun removeUncommitted(assetId: String, version: Int, sha256: String, ref: String): Boolean
}

/** Where the bytes come from. P4-11 has no real online provider yet (D152); tests and Hobbies Test use local sources. */
fun interface AssetSource {
    /** Opens the bytes for [ref]. Throws [IOException] on any failure. */
    fun open(ref: String): InputStream
}

/**
 * P4-11 (D152): the permanent picture library on the phone.
 *
 * Layout under [root]: `blobs/<sha256>` (content-addressed, immutable), `staging/` (unfinished `.part` downloads, the
 * only files this class ever deletes), `quarantine/` (bytes set aside, never attached, kept).
 *
 * A download: free-space reserve check → stream into a staging file while counting and hashing → fsync → check length,
 * SHA-256, real type and pixel size → atomic rename into `blobs/` (or reuse an identical verified blob) → only then the
 * row turns READY. A crash at any point leaves either the old state or a re-queued row; never a READY row without its
 * verified file. Nothing here deletes a blob or a row: a missing file makes the row BROKEN (still owned).
 */
class PictureLibrary(
    val root: File,
    private val store: LibraryStore,
    private val source: (String) -> AssetSource?,
    /** Free bytes on the library's disk (the phone: `File.usableSpace`). */
    private val freeBytes: () -> Long = { LibraryRules.usableSpace(root) },
    /** The restore generation (RestoreGuard), or null while a restore or recovery runs. */
    private val generation: () -> Long? = { 0L },
    private val now: () -> Long = System::currentTimeMillis,
    private val reserve: () -> Long = { LibraryRules.RESERVE_BYTES },
    /** How staging files are written (tests inject a disk that fails mid-write). */
    private val openOut: (File) -> java.io.OutputStream = { FileOutputStream(it) },
) {
    val blobs = File(root, "blobs")
    val staging = File(root, "staging")
    val quarantine = File(root, "quarantine")
    private val lock = Mutex()

    /** P4-12a (A-L3): marks a coroutine that holds this library's lock through [paused], so library calls inside it don't wait on themselves. */
    private class Held(val lib: PictureLibrary) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
        companion object Key : kotlin.coroutines.CoroutineContext.Key<Held>
    }

    // Inline, so the callers' early returns keep working exactly as they did with withLock.
    private suspend inline fun <T> locked(block: () -> T): T =
        if (kotlin.coroutines.coroutineContext[Held]?.lib === this) block() else lock.withLock { block() }

    /**
     * P4-12a (A-L3, D153): runs [block] with the library paused. It waits for a running download to finish (or set its
     * bytes aside as stale), and no download, check or repair starts until [block] ends. Restores and their start-up
     * recovery run inside this. Library calls made from inside [block] go straight through.
     */
    suspend fun <T> paused(block: suspend () -> T): T = lock.withLock {
        kotlinx.coroutines.withContext(Held(this)) { block() }
    }

    private fun dirs() { blobs.mkdirs(); staging.mkdirs(); quarantine.mkdirs() }
    fun blobFile(sha: String): File { require(LibraryRules.validSha(sha)); return File(blobs, sha) }

    suspend fun register(v: AssetVersion): Registered = locked { registerLocked(v) }

    /** The restore generation right now, or null while a restore or recovery runs (P4-13a closeout F04). */
    fun generationNow(): Long? = generation()

    /**
     * P4-13a closeout (external review F04): registers [v] only if no restore started since generation [g0] and
     * [stillOurs] (the save the work belongs to is still the current save) holds, checked under the library lock in the
     * same step as the registration. A restore takes this lock for its whole run, so it can't slip in between. Null =
     * not registered (the caller keeps its result aside for its own save).
     */
    suspend fun registerIf(v: AssetVersion, g0: Long, stillOurs: () -> Boolean): Registered? = locked {
        if (generation() != g0 || !stillOurs()) null else registerLocked(v)
    }

    private suspend fun registerLocked(v: AssetVersion): Registered {
        LibraryRules.problem(v)?.let { return Registered.Invalid(it) }
        val old = store.get(v.assetId, v.version)
        if (old == null) {
            val row = v.copy(state = DownloadState.QUEUED, attempts = 0, lastError = null, verifiedAt = null, createdAt = v.createdAt)
            store.insert(row)
            store.event(now(), "register", row.key, row.sha256)
            return Registered.New(row)
        }
        if (old.sha256 != v.sha256 || old.bytes != v.bytes || old.mime != v.mime || old.width != v.width || old.height != v.height) {
            store.event(now(), "conflict", old.key, "offered ${v.sha256}")
            return Registered.Conflict(old, v.sha256)
        }
        val added = store.addRefs(v.assetId, v.version, v.refs)
        return Registered.Same(store.get(v.assetId, v.version) ?: old, added)
    }

    /** Downloads one version (or confirms it). Safe to call again at any time. */
    suspend fun fetch(assetId: String, version: Int): Fetched = fetchStaged(assetId, version, null)!!

    /**
     * P4-13a closeout (internal verification B-3): downloads only for the save the caller works for: no restore since
     * generation [g0] and [stillOurs] holds, checked under the lock before the download starts AND again in the step that
     * attaches the bytes. Null = not fetched (a restore ran before it started).
     */
    suspend fun fetchIf(assetId: String, version: Int, g0: Long, stillOurs: () -> Boolean): Fetched? =
        fetchStaged(assetId, version, Guard(g0, stillOurs))

    /** Downloads everything that is owned but not READY, in order; stops at the first space problem. Each download runs on its own (F04). */
    suspend fun drain(): List<Fetched> {
        val out = mutableListOf<Fetched>()
        val todo = locked { store.all().filter { it.state in setOf(DownloadState.QUEUED, DownloadState.WAITING_SPACE, DownloadState.BROKEN) } }
        for (v in todo) {
            val r = fetch(v.assetId, v.version)
            out += r
            if (r is Fetched.WaitingSpace || r is Fetched.Paused) break
        }
        return out
    }

    private class Guard(val g0: Long, val ours: () -> Boolean)
    private sealed interface Step {
        class Done(val f: Fetched?) : Step
        class Download(val v: AssetVersion, val g0: Long, val part: File) : Step
    }

    /**
     * Downloads still run one at a time (P4-11: bounded disk and network use; a second download of the same bytes then
     * reuses the verified blob), but on their OWN lock: the library lock is free while bytes come in (F04).
     */
    private val downloads = Mutex()

    /**
     * P5-PICa (P4-13a final closeout F04, mandatory before any remote download): the library lock is never held while
     * bytes come over the network. Step 1 (locked): checks, quick paths, space, row → DOWNLOADING. Step 2 (NOT locked):
     * the source's bytes are streamed into an app-private staging file, counted and hashed. Step 3 (locked): the restore
     * generation, [guard] and the row are checked again in the same step that verifies and attaches; bytes that arrive
     * after a restore (or for a row that changed meanwhile) are set aside in quarantine, never attached. A slow download
     * therefore never makes a restore wait, and a restore never receives late bytes. Inside [paused] (a restore's own
     * work) the steps run under the restore's lock as before.
     */
    private suspend fun fetchStaged(assetId: String, version: Int, guard: Guard?): Fetched? {
        val held = kotlin.coroutines.coroutineContext[Held]?.lib === this
        if (held) return fetchSteps(assetId, version, guard, held = true)
        return downloads.withLock { fetchSteps(assetId, version, guard, held = false) }
    }

    /** Closeout F08: a source that goes over the network (a generated picture's server copy, an https link). */
    private fun remote(source: String) = source.startsWith("gen:") || source.startsWith("http:") || source.startsWith("https:")

    private suspend fun fetchSteps(assetId: String, version: Int, guard: Guard?, held: Boolean): Fetched? {
        val step: Step = locked {
            val g0 = generation() ?: return@locked Step.Done(Fetched.Paused)
            if (guard != null && (g0 != guard.g0 || !guard.ours())) return@locked Step.Done(null)
            val v = store.get(assetId, version) ?: return@locked Step.Done(Fetched.Unknown("$assetId@$version"))
            dirs()
            val part = File(staging, "${v.sha256}-${now()}-${seq.incrementAndGet()}.part")
            try {
                prepare(v, g0, part)
            } catch (e: Throwable) {
                // Review B-6: a cancel after the row turned DOWNLOADING puts it back in the queue (lock already held here).
                if (e is kotlinx.coroutines.CancellationException) { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { cleanUp(v, part, "cancelled") }; throw e }
                cleanUp(v, part, "error: ${e.javaClass.simpleName}")
                Step.Done(Fetched.Failed(store.get(v.assetId, v.version) ?: v, "error: ${e.javaClass.simpleName}"))
            }
        }
        if (step is Step.Done) return step.f
        val d = step as Step.Download
        val v = d.v; val part = d.part
        // Closeout F08: inside a restore's own work ([paused]: the library lock is held by the caller) a picture is never
        // downloaded over the network: that would make the restore wait on a slow server. It goes back to the queue (the
        // next normal pass downloads it, outside the lock); local sources still work as before.
        if (held && remote(v.source)) { cleanUp(v, part, "later: not during a restore"); return Fetched.Paused }
        // Step 2, outside the lock: the only place a picture's bytes are read from its source.
        val got: Result<Staged> = try {
            val src = source(v.source) ?: throw IOException("no source for this picture")
            Result.success(src.open(v.source).use { input -> writeStaged(input, part, v.bytes) })
        } catch (e: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { locked { cleanUp(v, part, "cancelled") } }; throw e
        } catch (e: Throwable) { Result.failure(e) }
        return try {
            locked { commit(v, d.g0, part, got, guard) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { locked { cleanUp(v, part, "cancelled") } }; throw e
        } catch (e: Throwable) {
            locked { cleanUp(v, part, "error: ${e.javaClass.simpleName}") }
            Fetched.Failed(store.get(v.assetId, v.version) ?: v, "error: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun cleanUp(v: AssetVersion, part: File, reason: String) {
        deleteStaging(part)
        val cur = store.get(v.assetId, v.version)
        if (cur != null && cur.sha256 == v.sha256 && cur.state == DownloadState.DOWNLOADING) {
            store.setState(v.assetId, v.version, DownloadState.QUEUED, cur.attempts, reason, cur.verifiedAt)
            store.event(now(), "requeued", v.key, reason)
        }
    }

    /** Step 1 (locked): the quick paths that need no download, the space check, and the row turned DOWNLOADING. */
    private suspend fun prepare(v: AssetVersion, g0: Long, part: File): Step {
        val blob = blobFile(v.sha256)
        if (v.state == DownloadState.READY && blob.isFile && blob.length() == v.bytes) {
            // Closeout fix 1: the quick path also checks the declared type and size against the file.
            return Step.Done(fileMetaProblem(blob, v)?.let { mismatch(v, it) } ?: Fetched.AlreadyReady(v))
        }
        val free = freeBytes()
        // An identical verified blob costs no new space, so it never waits for space.
        val reuse = bytesGood(blob, v)
        if (!reuse && !LibraryRules.roomFor(free, v.bytes, reserve())) return Step.Done(waitSpace(v, free))
        if (reuse) {
            // Closeout fix 1: same bytes are not enough; this row's declared type and size must match them too. The shared
            // blob is right for its other owners, so it is never quarantined for this; only this row is refused.
            fileMetaProblem(blob, v)?.let { return Step.Done(mismatch(v, it)) }
            return Step.Done(attach(v, g0, staged = null))
        }
        store.setState(v.assetId, v.version, DownloadState.DOWNLOADING, v.attempts, v.lastError, v.verifiedAt)
        return Step.Download(v, g0, part)
    }

    /** Step 3 (locked): the download's outcome, checked again against the restore generation, the caller's save and the row. */
    private suspend fun commit(v0: AssetVersion, g0: Long, part: File, got: Result<Staged>, guard: Guard?): Fetched {
        val cur = store.get(v0.assetId, v0.version)
        // A restore (or the caller's save changing, or the row being replaced) happened while the bytes came in: whatever
        // arrived is set aside, never attached. The row, if it is still this picture, goes back to the queue.
        if (generation() != g0 || (guard != null && !guard.ours()) || cur == null || cur.sha256 != v0.sha256) {
            if (part.isFile) moveToQuarantine(part, "stale-${v0.sha256}")
            if (cur != null && cur.sha256 == v0.sha256 && cur.state == DownloadState.DOWNLOADING) {
                store.setState(cur.assetId, cur.version, DownloadState.QUEUED, cur.attempts, "stale delivery (restore)", cur.verifiedAt)
            }
            store.event(now(), "stale", v0.key, "restore generation, save or row changed during the download")
            return Fetched.Stale(cur ?: v0, "restore generation changed")
        }
        val v = cur
        val result = got.getOrElse { e ->
            when (e) {
                // P4-11 verification N1 (P4-12a): more bytes than declared are wrong bytes, not a network problem.
                is TooLong -> { moveToQuarantine(part, "rejected-${v.sha256}"); return fail(v, "longer than declared", badBytes = true) }
                is IOException -> {
                    deleteStaging(part)
                    val low = !LibraryRules.roomFor(freeBytes(), v.bytes, reserve()) || isNoSpace(e)
                    // Review F5: a network or disk problem never makes a picture FAILED; only wrong bytes count.
                    return if (low) waitSpace(v, freeBytes()) else fail(v, "download: ${e.message ?: e.javaClass.simpleName}", badBytes = false)
                }
                else -> throw e
            }
        }
        val problem = when {
            result.count != v.bytes -> "length ${result.count} != ${v.bytes}"
            result.sha != v.sha256 -> "checksum mismatch"
            else -> headerProblem(result.head, v)
        }
        // Review M1/F2: wrong bytes are set aside in quarantine (capped at the declared size), never attached, never deleted.
        if (problem != null) {
            moveToQuarantine(part, "rejected-${v.sha256}")
            // The right bytes with the wrong declared type/size: retrying brings the same bytes, so FAILED at once.
            val rightBytes = result.count == v.bytes && result.sha == v.sha256
            return if (rightBytes) mismatch(v, problem) else fail(v, problem, badBytes = true)
        }
        return attach(v, g0, staged = part)
    }

    /** Moves verified staged bytes into place (or reuses the identical blob) and marks the row READY. */
    private suspend fun attach(v: AssetVersion, g0: Long, staged: File?): Fetched {
        val blob = blobFile(v.sha256)
        // A restore started while this ran: set the bytes aside, attach nothing, keep the row owned and queued.
        if (generation() != g0) {
            if (staged != null) moveToQuarantine(staged, "stale-${v.sha256}")
            store.setState(v.assetId, v.version, DownloadState.QUEUED, v.attempts, "stale delivery (restore)", v.verifiedAt)
            store.event(now(), "stale", v.key, "restore generation changed")
            return Fetched.Stale(v, "restore generation changed")
        }
        var dedup = false
        if (staged != null) {
            if (blob.isFile && blob.length() == v.bytes && sha256(blob) == v.sha256) {
                deleteStaging(staged); dedup = true
            } else {
                if (blob.exists()) moveToQuarantine(blob, "damaged-${v.sha256}")
                Files.move(staged.toPath(), blob.toPath(), StandardCopyOption.ATOMIC_MOVE)
                syncDir(blobs) // Review L1: the rename itself is durable before the row says READY
            }
        } else dedup = true
        if (generation() != g0) {
            // The verified blob stays (content-addressed, harmless); the row stays queued and the next fetch reuses it.
            store.setState(v.assetId, v.version, DownloadState.QUEUED, v.attempts, "stale delivery (restore)", v.verifiedAt)
            store.event(now(), "stale", v.key, "restore generation changed after write")
            return Fetched.Stale(v, "restore generation changed")
        }
        val t = now()
        store.setState(v.assetId, v.version, DownloadState.READY, v.attempts + 1, null, t)
        store.event(t, if (dedup) "ready-dedup" else "ready", v.key, v.sha256)
        return Fetched.Ready(store.get(v.assetId, v.version)!!, dedup)
    }

    /** Why [head] (a file's first bytes) does not match the row's declared type and pixel size, or null when it does. */
    private fun headerProblem(head: ByteArray, v: AssetVersion): String? {
        val h = ImageHeader.read(head)
        return when {
            h == null -> "not a picture"
            h.mime != v.mime -> "type ${h.mime} != ${v.mime}"
            h.width != v.width || h.height != v.height -> "size ${h.width}x${h.height} != ${v.width}x${v.height}"
            else -> null
        }
    }

    private fun fileMetaProblem(f: File, v: AssetVersion): String? {
        val head = ByteArray(HEAD)
        val n = FileInputStream(f).use { s -> var off = 0; while (off < HEAD) { val r = s.read(head, off, HEAD - off); if (r < 0) break; off += r }; off }
        return headerProblem(head.copyOf(n), v)
    }

    /** Length and SHA-256 match the row (the bytes are the right bytes). */
    private fun bytesGood(f: File, v: AssetVersion): Boolean = f.isFile && f.length() == v.bytes && sha256(f) == v.sha256

    /**
     * Closeout fix 1: the bytes are right but this row declares another type or size. The row can never be READY with
     * these bytes (a new download would bring the same bytes), so it turns FAILED at once; its owners stay, the shared
     * blob stays, nothing is quarantined. A manual retry re-queues it.
     */
    private suspend fun mismatch(v: AssetVersion, problem: String): Fetched {
        val clean = "metadata mismatch: $problem"
        store.setState(v.assetId, v.version, DownloadState.FAILED, v.attempts + 1, clean, v.verifiedAt)
        store.event(now(), "mismatch", v.key, clean)
        return Fetched.Failed(store.get(v.assetId, v.version)!!, clean)
    }

    private suspend fun waitSpace(v: AssetVersion, free: Long): Fetched {
        store.setState(v.assetId, v.version, DownloadState.WAITING_SPACE, v.attempts, "waiting for free space", v.verifiedAt)
        store.event(now(), "waiting-space", v.key, "free $free, need ${v.bytes} + reserve ${reserve()}")
        return Fetched.WaitingSpace(store.get(v.assetId, v.version)!!, free, v.bytes + reserve())
    }

    private suspend fun fail(v: AssetVersion, reason: String, badBytes: Boolean): Fetched {
        val clean = com.hobbies.tracker.system.Redact.text(reason).take(200)
        val n = v.attempts + 1
        val st = if (badBytes && n >= LibraryRules.MAX_ATTEMPTS) DownloadState.FAILED else DownloadState.QUEUED
        store.setState(v.assetId, v.version, st, n, clean, v.verifiedAt)
        store.event(now(), "failed", v.key, clean)
        return Fetched.Failed(store.get(v.assetId, v.version)!!, clean)
    }

    /** A manual retry: FAILED, BROKEN or WAITING_SPACE go back to the queue with a fresh attempt count. */
    suspend fun retry(assetId: String, version: Int): Boolean = locked {
        val v = store.get(assetId, version) ?: return false
        if (v.state !in setOf(DownloadState.FAILED, DownloadState.BROKEN, DownloadState.WAITING_SPACE)) return false
        store.setState(assetId, version, DownloadState.QUEUED, 0, null, v.verifiedAt)
        store.event(now(), "retry", v.key, v.state.name)
        true
    }

    /** P5-14b ChatGPT F08: see [LibraryStore.removeUncommitted]. No file is deleted. */
    suspend fun removeUncommitted(assetId: String, version: Int, sha256: String, ref: String): Boolean = locked {
        val gone = store.removeUncommitted(assetId, version, sha256, ref)
        if (gone) store.event(now(), "removed", "$assetId@$version", "an unfinished card pack install")
        gone
    }

    data class Recovery(val stagingCleaned: Int, val requeued: Int, val broken: Int)

    /** On start: clean unfinished staging files, re-queue interrupted downloads, flag READY rows whose file is gone. */
    suspend fun recover(): Recovery = locked {
        dirs()
        var cleaned = 0
        staging.listFiles()?.forEach { if (deleteStaging(it)) cleaned++ }
        var requeued = 0; var broken = 0
        for (v in store.all()) {
            when (v.state) {
                DownloadState.DOWNLOADING -> {
                    store.setState(v.assetId, v.version, DownloadState.QUEUED, v.attempts, "interrupted", v.verifiedAt)
                    store.event(now(), "requeued", v.key, "interrupted download"); requeued++
                }
                DownloadState.READY -> {
                    val f = blobFile(v.sha256)
                    if (!f.isFile || f.length() != v.bytes) {
                        store.setState(v.assetId, v.version, DownloadState.BROKEN, v.attempts, "file missing or wrong size", v.verifiedAt)
                        store.event(now(), "broken", v.key, "file missing or wrong size"); broken++
                    }
                }
                else -> Unit
            }
        }
        Recovery(cleaned, requeued, broken)
    }

    data class Check(val checked: Int, val ok: Int, val broken: Int, val repaired: Int, val mismatched: Int = 0)

    /** Full checksum (and declared type/size check) of every READY and BROKEN row's file. A damaged file is set aside in quarantine (never deleted). */
    suspend fun verifyAll(): Check = locked {
        dirs()
        var checked = 0; var ok = 0; var broken = 0; var repaired = 0; var mismatched = 0
        for (v in store.all().filter { it.state == DownloadState.READY || it.state == DownloadState.BROKEN }) {
            checked++
            val f = blobFile(v.sha256)
            val good = bytesGood(f, v)
            // Closeout fix 1: right bytes with the wrong declared type or size never stay or become READY.
            val meta = if (good) fileMetaProblem(f, v) else null
            when {
                meta != null -> { mismatch(v, meta); mismatched++ }
                good && v.state == DownloadState.READY -> ok++
                good -> {
                    store.setState(v.assetId, v.version, DownloadState.READY, v.attempts, null, now())
                    store.event(now(), "repaired", v.key, "file verified again"); repaired++; ok++
                }
                v.state == DownloadState.READY -> {
                    if (f.exists()) moveToQuarantine(f, "damaged-${v.sha256}")
                    store.setState(v.assetId, v.version, DownloadState.BROKEN, v.attempts, "checksum failed", v.verifiedAt)
                    store.event(now(), "broken", v.key, "checksum failed"); broken++
                }
                else -> broken++
            }
        }
        Check(checked, ok, broken, repaired, mismatched)
    }

    /** The verified file of a READY version, or null. Works without any network. */
    suspend fun openReady(assetId: String, version: Int): File? {
        val v = store.get(assetId, version) ?: return null
        if (v.state != DownloadState.READY) return null
        val f = blobFile(v.sha256)
        // Closeout: a file whose header does not match the row's declared type/size is never handed out.
        return f.takeIf { it.isFile && it.length() == v.bytes && fileMetaProblem(it, v) == null }
    }

    suspend fun rows(): List<AssetVersion> = store.all()
    /** One row, or null (P4-13a: the queue checks its delivered pictures are still attached). */
    suspend fun row(assetId: String, version: Int): AssetVersion? = store.get(assetId, version)

    /** P5-PICa closeout F02: the row is READY with [sha] AND its file here reads back whole with exactly those bytes, now. */
    suspend fun fileVerified(assetId: String, version: Int, sha: String): Boolean = locked {
        val v = store.get(assetId, version)
        if (v == null || v.state != DownloadState.READY || v.sha256 != sha) return@locked false
        val f = blobFile(sha)
        f.isFile && f.length() == v.bytes && sha256(f) == sha
    }

    /** Free bytes on the library's disk, and the reserve that always stays free (D152). */
    fun freeSpace(): Long = freeBytes()
    fun reserveBytes(): Long = reserve()

    // ------------------------------------------------------------------ P4-12a (D153): backups and exact restore

    /** What a backup records: every row as a [PictureEntry] (READY = its bytes must come along; anything else = pending). */
    suspend fun manifest(): List<PictureEntry> = PictureManifest.of(store.all())

    /**
     * Exact restore, step "write the picture rows": every row and owner becomes exactly [entries]. Only call this inside
     * [paused] (a restore holds it), after [bytesProblem] said every needed file is here. Files are never touched:
     * pictures the restored save doesn't have keep their files (listed as unreferenced).
     */
    suspend fun replaceForRestore(entries: List<PictureEntry>) = locked {
        val t = now()
        store.replaceAllForRestore(entries.map { it.toAsset(t) })
        store.event(t, "restore", "*", "${entries.size} pictures, ${entries.count { it.needsBytes }} with files")
    }

    /** Null when every file [entries] needs is here with the right length, SHA-256, type and pixel size; else the first problem. */
    suspend fun bytesProblem(entries: List<PictureEntry>): String? = locked {
        for ((sha, e) in PictureManifest.neededFiles(entries)) {
            val f = blobFile(sha)
            if (!f.isFile) return@locked "a picture file is missing (${e.key})"
            if (f.length() != e.bytes || sha256(f) != sha) return@locked "a picture file is damaged (${e.key})"
            fileMetaProblem(f, e.toAsset(0))?.let { return@locked "a picture file doesn't match its description (${e.key}: $it)" }
        }
        null
    }

    /**
     * Closeout F04: a picture whose file IS on this phone with the right bytes, but whose entry declares another type or
     * pixel size: the restore must refuse before anything changes (the readback would only catch it after the save was
     * written). Every BYTES entry is checked, not one per file. Null when there is none.
     */
    suspend fun descriptionProblem(entries: List<PictureEntry>): String? = locked {
        for (e in entries.filter { it.needsBytes }) {
            val f = blobFile(e.sha256)
            val v = e.toAsset(0)
            if (!bytesGood(f, v)) continue
            fileMetaProblem(f, v)?.let { return@locked "a picture (${e.key}) doesn't match its description ($it)" }
        }
        null
    }

    /** The files [entries] need that this phone doesn't have yet, checked (sha256 -> entry). */
    suspend fun missingFiles(entries: List<PictureEntry>): Map<String, PictureEntry> = locked {
        PictureManifest.neededFiles(entries).filterValues { e -> !bytesGood(blobFile(e.sha256), e.toAsset(0)) }
    }

    sealed interface Adopted {
        data object Here : Adopted
        data class Added(val bytes: Long) : Adopted
        data class Refused(val why: String) : Adopted
    }

    /**
     * Brings one picture file into the store from a backup copy (a restore's first step, before anything in the save
     * changes): staged, length/SHA-256/type/pixel size checked, fsynced, atomically renamed into `blobs/`. Wrong bytes are
     * set aside in quarantine. Harmless if the restore then stops: the file is content-addressed and simply unreferenced.
     */
    suspend fun adopt(e: PictureEntry, open: () -> InputStream): Adopted = locked { adoptBody(e, open) }

    /**
     * P5-PICa closeout F04: [adopt] only while no restore ran since [g0] and [stillOurs] holds (checked under the library
     * lock, in the same step that writes the file); otherwise [Adopted.Refused] with [STALE] and nothing is written.
     */
    suspend fun adoptIf(e: PictureEntry, g0: Long, stillOurs: () -> Boolean, open: () -> InputStream): Adopted = locked {
        if (generation() != g0 || !stillOurs()) Adopted.Refused(STALE) else adoptBody(e, open)
    }

    private suspend fun adoptBody(e: PictureEntry, open: () -> InputStream): Adopted {
        dirs()
        val v = e.toAsset(0)
        val blob = blobFile(e.sha256)
        if (bytesGood(blob, v)) return if (fileMetaProblem(blob, v) == null) Adopted.Here else Adopted.Refused("doesn't match its description")
        if (!LibraryRules.roomFor(freeBytes(), e.bytes, reserve())) return Adopted.Refused("not enough free space")
        val part = File(staging, "${e.sha256}-${now()}-${seq.incrementAndGet()}.part")
        val got = try {
            open().use { writeStaged(it, part, e.bytes) }
        } catch (x: TooLong) {
            moveToQuarantine(part, "restore-rejected-${e.sha256}"); return Adopted.Refused("longer than declared")
        } catch (x: IOException) {
            deleteStaging(part)
            return Adopted.Refused(if (isNoSpace(x)) "not enough free space" else "couldn't be read")
        }
        val problem = when {
            got.count != e.bytes -> "cut off"
            got.sha != e.sha256 -> "damaged"
            else -> headerProblem(got.head, v)
        }
        if (problem != null) { moveToQuarantine(part, "restore-rejected-${e.sha256}"); return Adopted.Refused(problem) }
        if (blob.exists()) moveToQuarantine(blob, "damaged-${e.sha256}")
        Files.move(part.toPath(), blob.toPath(), StandardCopyOption.ATOMIC_MOVE)
        syncDir(blobs)
        store.event(now(), "restore-file", e.key, e.sha256)
        return Adopted.Added(e.bytes)
    }

    /** Closeout F05 (A-L3): like every other change, waits while the library is paused (a restore). */
    suspend fun reveal(assetId: String, version: Int) = locked { store.setRevealed(assetId, version, true) }

    data class Stats(
        val rows: Int, val byState: Map<DownloadState, Int>, val blobCount: Int, val blobBytes: Long, val free: Long, val reserve: Long,
        /** Review L4: bytes set aside (never attached, kept until an owner decision under G08). */
        val quarantineCount: Int = 0, val quarantineBytes: Long = 0,
    )

    suspend fun stats(): Stats {
        val rows = store.all()
        val files = blobs.listFiles()?.filter { it.isFile } ?: emptyList()
        val q = quarantine.listFiles()?.filter { it.isFile } ?: emptyList()
        return Stats(rows.size, rows.groupingBy { it.state }.eachCount(), files.size, files.sumOf { it.length() }, freeBytes(), reserve(),
            q.size, q.sumOf { it.length() })
    }

    /** Blobs no row points to: listed only. Cleanup is an owner decision (G08), never automatic. */
    suspend fun unreferencedBlobs(): List<String> {
        val used = store.all().map { it.sha256 }.toSet()
        return blobs.listFiles()?.map { it.name }?.filter { it !in used }?.sorted() ?: emptyList()
    }

    private class Staged(val count: Long, val sha: String, val head: ByteArray)
    private class TooLong : IOException("longer than declared")

    private fun writeStaged(input: InputStream, part: File, declared: Long): Staged {
        val md = MessageDigest.getInstance("SHA-256")
        val head = java.io.ByteArrayOutputStream()
        var count = 0L
        openOut(part).use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                count += n
                // Never write past what the manifest declared (+1 so "too long" is noticed): bounded disk use.
                if (count > declared) throw TooLong()
                md.update(buf, 0, n)
                if (head.size() < HEAD) head.write(buf, 0, minOf(n, HEAD - head.size()))
                out.write(buf, 0, n)
            }
            out.flush()
            (out as? FileOutputStream)?.fd?.sync()
        }
        return Staged(count, md.digest().hex(), head.toByteArray())
    }

    /** Review L2: every quarantined file gets its own name; an existing one is never replaced. */
    private fun moveToQuarantine(f: File, name: String) {
        quarantine.mkdirs()
        var target: File
        do { target = File(quarantine, "$name-${now()}-${seq.incrementAndGet()}") } while (target.exists())
        Files.move(f.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        syncDir(quarantine)
    }

    /** Best effort: makes a rename in [dir] durable (not every platform lets a directory be opened). */
    private fun syncDir(dir: File) {
        runCatching { java.nio.channels.FileChannel.open(dir.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) } }
    }

    /** The ONLY delete in the library: unfinished staging files. Anything outside `staging/` is refused. */
    private fun deleteStaging(f: File): Boolean {
        if (f.parentFile?.canonicalFile != staging.canonicalFile) return false
        return f.delete()
    }

    private fun isNoSpace(e: IOException): Boolean {
        val m = (e.message ?: "") + " " + (e.cause?.message ?: "")
        return m.contains("ENOSPC") || m.contains("No space left", ignoreCase = true)
    }

    private val seq = java.util.concurrent.atomic.AtomicLong(0)

    companion object {
        /** P5-PICa closeout: [adoptIf]'s answer when a restore (or a save change) came in between. */
        const val STALE = "a restore ran meanwhile"
        /** Adopt refusals that say nothing about the copy itself (try again later); every other refusal = a bad copy. */
        val TEMPORARY_REFUSALS = setOf("not enough free space", "couldn't be read", STALE)

        private const val HEAD = 64 * 1024
        fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
        fun sha256(b: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(f).use { s ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            return md.digest().hex()
        }
    }
}

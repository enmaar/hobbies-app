package com.hobbies.tracker.rpg

import android.content.Context
import android.graphics.BitmapFactory
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.backup.Backups
import com.hobbies.tracker.backup.RestoreGuard
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * P5-14b (D475): card packs on the phone. One [CardPackStore] under `files/card-packs/`; every change (install, update,
 * remove, drop switch) runs alone, never during a restore, inside the save gate (so a backup never sees half of it), after
 * a checked "Before an import" safety copy of the whole save. No network is used anywhere here (G20: no remote download).
 */
object CardPackFiles {
    private val lock = Mutex()
    @Volatile private var store: CardPackStore? = null

    /** Hobbies Test only: called at each install step (crash checks); ignored in the real app. */
    @Volatile var testCheckpoint: ((String) -> Unit)? = null

    fun root(c: Context) = File(c.applicationContext.filesDir, "card-packs")

    fun store(c: Context): CardPackStore = store ?: synchronized(this) {
        store ?: CardPackStore(
            root = root(c),
            library = { Libraries.get(c.applicationContext) },
            decodes = ::decodes,
            checkpoint = { step -> if (BuildConfig.IS_TEST) testCheckpoint?.invoke(step) },
            // Review B-F1: the catalog follows the registry at its commit, before anything else runs.
            published = { r -> publish(c.applicationContext, r) },
        ).also { store = it }
    }

    /** A picture's checked library file by its SHA-256 (no database needed), or null when it isn't on this phone. */
    private fun fileOf(c: Context, sha: String): String? =
        if (!Regex("^[0-9a-f]{64}$").matches(sha)) null else File(File(Libraries.root(c), "blobs"), sha).takeIf { it.isFile }?.path

    /**
     * Start-up, before the first reward round (so every pull sees the pool of its moment): an install that stopped is
     * cleared (its staging copy and journal; the registry is either the old or the new one) and the catalog is filled.
     * A phone that never had a pack has no folder and gets none.
     */
    fun loadOnStart(c: Context) {
        if (!root(c).exists()) { PackCatalog.clear(); return }
        runCatching { kotlinx.coroutines.runBlocking(Dispatchers.IO) { store(c).recover() } }.onFailure { CrashLog.error(c, "card packs recover", Quiet(it)) }
        reload(c)
    }

    /**
     * Review B-F3: crash logs may go online with the phone status, and a JSON error quotes the file (pack titles and
     * names). Only the kind of error is kept.
     */
    private class Quiet(e: Throwable) : Exception(e::class.java.simpleName)

    private fun publish(c: Context, r: CardPacks.Registry) {
        PackCatalog.problem = null
        PackCatalog.load(r) { sha -> fileOf(c, sha) }
    }

    /** Fills the catalog from the registry file. A damaged file shows a problem and installs nothing meanwhile. */
    fun reload(c: Context) {
        val r = runCatching { store(c).read() }
        r.onSuccess { publish(c, it) }
            .onFailure { CrashLog.error(c, "card packs read", Quiet(it)); PackCatalog.clear(); PackCatalog.problem = "The card packs list on this phone can't be read." }
    }

    /** Copies, checks and previews a picked file. Throws [CardPacks.Refused] with the reason to show. */
    suspend fun stage(c: Context, open: () -> InputStream): CardPackStore.Staged = withContext(Dispatchers.IO) {
        PackCatalog.problem?.let { throw CardPacks.Refused(it) }
        lock.withLock {
            try { store(c).stage(open) }
            catch (e: CardPacks.Refused) { throw e }
            catch (e: OutOfMemoryError) { throw CardPacks.Refused("This card pack is too large for this phone.") }
            catch (e: Exception) { CrashLog.error(c, "card pack read", Quiet(e)); throw CardPacks.Refused("This card pack couldn't be read.") }
        }
    }

    fun discard(c: Context, s: CardPackStore.Staged) = store(c).discard(s)

    /** Installs the previewed pack. Null = done; otherwise the reason (nothing changed). */
    suspend fun install(c: Context, s: CardPackStore.Staged, drops: Boolean): String? = change(c, "install") { store(c).install(s, drops) }

    suspend fun remove(c: Context, ns: String): String? = change(c, "remove") { store(c).remove(ns) }

    suspend fun setDrops(c: Context, ns: String, on: Boolean): String? = change(c, "drops") { store(c).setDrops(ns, on) }

    private suspend fun change(c: Context, what: String, block: suspend () -> CardPacks.Registry): String? = withContext(Dispatchers.IO) {
        PackCatalog.problem?.let { return@withContext it }
        if (RestoreGuard.active) return@withContext "A restore is running. Try again in a moment."
        Backups.saveGate.locked {
            lock.withLock {
                if (RestoreGuard.active) return@withLock "A restore is running. Try again in a moment."
                // The whole save, checked, before anything about packs changes (kept as "Before an import").
                try { Backups.safetyCopy(c, "import") } catch (e: Exception) {
                    CrashLog.error(c, "card pack safety copy", Quiet(e))
                    return@withLock "Couldn't make a safety copy first, so nothing was changed."
                }
                try {
                    block()
                    null
                } catch (e: CardPacks.Refused) {
                    e.message ?: "That can't be done right now."
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CrashLog.error(c, "card pack $what", Quiet(e))
                    "That can't be done right now. Nothing changed."
                } finally {
                    reload(c)
                }
            }
        }
    }

    /** Exact restore (inside the restore's own gate and the library's pause): the registry, then the catalog. */
    fun replaceForRestore(c: Context, r: CardPacks.Registry) {
        store(c).replaceForRestore(r)
        reload(c)
    }

    /** For a backup: the registry (none on a phone without packs, and no folder is created). */
    fun readForBackup(c: Context): CardPacks.Registry = if (!root(c).exists()) CardPacks.Registry() else
        // Review B-N1: a damaged file's error quotes it (pack titles); callers log and show only this fixed text.
        try { store(c).readForBackup() } catch (e: Exception) { throw IllegalStateException("The card packs list on this phone can't be read.") }

    /** The phone's real decode: size first, then the whole picture at a quarter size (every byte is read). */
    private fun decodes(b: ByteArray): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth !in CardPacks.MIN_SIDE..CardPacks.MAX_SIDE || o.outHeight !in CardPacks.MIN_SIDE..CardPacks.MAX_SIDE) return false
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return false
        return try { bmp.width > 0 && bmp.height > 0 } finally { bmp.recycle() }
    }
}

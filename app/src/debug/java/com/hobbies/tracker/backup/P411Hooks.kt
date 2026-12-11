package com.hobbies.tracker.backup

import android.content.Context
import android.graphics.BitmapFactory
import com.hobbies.tracker.appScope
import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Fetched
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.Registered
import com.hobbies.tracker.ui.screens.PicturesLab
import com.hobbies.tracker.ui.screens.PicturesLabState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * P4-11 picture library (D152), Hobbies Test only. KEY=value lines. Commands, comma-separated, run in order:
 *   register        : registers the 36 lab manifest entries (no download).
 *   import          : PicturesLab.import (register + download all owned, not ready).
 *   drain           : downloads everything owned and not ready; prints LAST=<result of the last attempt>.
 *   fetch:<assetId> : one download of version 1; prints FETCH=<result>, REASON.
 *   fault:<corrupt|cut|stale|slow|none> : the NEXT open of a "lab:" picture flips a byte / stops halfway with an error /
 *                     starts a restore generation mid-read / writes half then waits 120 s (the smoke kills the app).
 *   die:<assetId>   : starts a download with fault "slow" in the background, returns once its staging file exists.
 *   free:<bytes|off>: pretend the disk has this many free bytes ("off" = the real value).
 *   dup             : registers lab.p4-11.dup (same bytes as cheap-id-card, its own owner) and downloads it.
 *   dupbad          : registers lab.p4-11.dupbad (same bytes as cheap-id-card, but a wrong declared width) and
 *                     downloads it: must turn FAILED (metadata mismatch) and leave the shared file alone (closeout fix 1).
 *   damage:<assetId>: changes one byte inside that version's file (the test, not the library) to prove the check.
 *   verify          : full checksum of every READY/BROKEN file.
 *   open_all        : decodes every READY picture from the library (no network needed).
 *   get             : counts (always printed last).
 */
object P411Hooks {
    @Volatile private var fault = "none"

    private fun install(c: Context) {
        val app = c.applicationContext
        Libraries.sources["lab"] = { _, _ ->
            AssetSource { ref ->
                val name = ref.removePrefix("lab:")
                require(name.matches(Regex("^[a-z0-9-]+\\.webp$")))
                val raw = app.assets.open("lab/p4-10/$name")
                val f = fault; fault = "none"
                when (f) {
                    "corrupt" -> object : FilterInputStream(raw) {
                        var pos = 0L
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            val n = super.read(b, off, len)
                            if (n > 0 && pos <= 2000 && pos + n > 2000) b[off + (2000 - pos).toInt()] = (b[off + (2000 - pos).toInt()] + 1).toByte()
                            if (n > 0) pos += n
                            return n
                        }
                    }
                    "cut" -> object : FilterInputStream(raw) {
                        var pos = 0
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            if (pos > 20_000) throw IOException("connection reset (test)")
                            val n = super.read(b, off, minOf(len, 8192)); if (n > 0) pos += n; return n
                        }
                    }
                    "stale" -> { RestoreGuard.active = true; RestoreGuard.active = false; raw }
                    "slow" -> object : FilterInputStream(raw) {
                        var pos = 0
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            if (pos > 20_000) Thread.sleep(120_000)
                            val n = super.read(b, off, minOf(len, 8192)); if (n > 0) pos += n; return n
                        }
                    }
                    else -> raw
                } as InputStream
            }
        }
    }

    private fun name(r: Fetched) = r.javaClass.simpleName.uppercase()
    private fun reason(r: Fetched) = when (r) { is Fetched.Failed -> r.reason; is Fetched.Stale -> r.reason; else -> "none" }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        install(c)
        val lib = Libraries.get(c)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "register" -> {
                    val r = PicturesLab.manifest(c).map { lib.register(it) }
                    line("REGISTERED_NEW", r.count { it is Registered.New }); line("REGISTERED_SAME", r.count { it is Registered.Same })
                    line("REGISTER_PROBLEMS", r.count { it is Registered.Invalid || it is Registered.Conflict })
                }
                cmd == "import" -> {
                    val r = PicturesLab.import(c)
                    install(c)
                    line("IMPORT_READY", r.ready); line("IMPORT_WAITING", r.waiting); line("IMPORT_FAILED", r.failed); line("IMPORT_PROBLEMS", r.problems)
                }
                cmd == "drain" -> {
                    val r = lib.drain()
                    line("DRAIN_READY", r.count { it is Fetched.Ready }); line("LAST", r.lastOrNull()?.let(::name) ?: "NONE")
                }
                cmd.startsWith("fetch:") -> {
                    val r = lib.fetch(cmd.removePrefix("fetch:"), 1)
                    line("FETCH", name(r)); line("REASON", reason(r))
                }
                cmd.startsWith("fault:") -> fault = cmd.removePrefix("fault:")
                cmd.startsWith("die:") -> {
                    fault = "slow"
                    val id = cmd.removePrefix("die:")
                    c.appScope.launch(Dispatchers.IO) { runCatching { lib.fetch(id, 1) } }
                    var seen = false
                    for (i in 0 until 50) { if ((lib.staging.listFiles()?.size ?: 0) > 0) { seen = true; break }; delay(100) }
                    line("DIE_STAGING_SEEN", seen)
                    line("DIE_STATE", lib.rows().firstOrNull { it.assetId == id }?.state)
                }
                cmd.startsWith("free:") -> Libraries.testFreeBytes = cmd.removePrefix("free:").let { if (it == "off") null else it.toLong() }
                cmd == "dup" -> {
                    val base = PicturesLab.manifest(c).first { it.assetId == "lab.p4-10.cheap-id-card" }
                    val r = lib.register(base.copy(assetId = "lab.p4-11.dup", kind = "duplicate test", refs = setOf("test:p4-11-dup")))
                    line("DUP_REGISTER", r.javaClass.simpleName)
                    val f = lib.fetch("lab.p4-11.dup", 1)
                    line("DUP_FETCH", name(f)); line("DUP_DEDUP", (f as? Fetched.Ready)?.deduplicated)
                }
                cmd == "dupbad" -> {
                    val base = PicturesLab.manifest(c).first { it.assetId == "lab.p4-10.cheap-id-card" }
                    val r = lib.register(base.copy(assetId = "lab.p4-11.dupbad", kind = "mismatch test", width = base.width + 1, refs = setOf("test:p4-11-dupbad")))
                    line("DUPBAD_REGISTER", r.javaClass.simpleName)
                    val f = lib.fetch("lab.p4-11.dupbad", 1)
                    line("DUPBAD_FETCH", name(f)); line("DUPBAD_STATE", lib.rows().first { it.assetId == "lab.p4-11.dupbad" }.state)
                }
                cmd.startsWith("damage:") -> {
                    val v = lib.rows().first { it.assetId == cmd.removePrefix("damage:") }
                    val file = lib.blobFile(v.sha256)
                    RandomAccessFile(file, "rw").use { raf -> raf.seek(3000); val b = raf.read(); raf.seek(3000); raf.write((b + 1) and 0xff) }
                    line("DAMAGED", v.assetId)
                }
                cmd == "verify" -> {
                    val r = lib.verifyAll()
                    line("VERIFY_CHECKED", r.checked); line("VERIFY_OK", r.ok); line("VERIFY_BROKEN", r.broken); line("VERIFY_REPAIRED", r.repaired); line("VERIFY_MISMATCHED", r.mismatched)
                }
                cmd == "open_all" -> {
                    var ok = 0; var bad = 0
                    lib.rows().filter { it.state == DownloadState.READY }.forEach { v ->
                        val f = lib.openReady(v.assetId, v.version)
                        val b = f?.let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 2 }) }
                        if (b != null) { ok++; b.recycle() } else bad++
                    }
                    line("OPENED", ok); line("OPEN_FAILED", bad)
                }
            }
        }
        val rows = lib.rows()
        val st = lib.stats()
        line("ROWS", rows.size)
        DownloadState.entries.forEach { s -> line(s.name, rows.count { it.state == s }) }
        line("BLOBS", st.blobCount)
        line("BLOB_BYTES", st.blobBytes)
        line("STAGING", lib.staging.listFiles()?.size ?: 0)
        line("QUARANTINE", lib.quarantine.listFiles()?.size ?: 0)
        line("UNREFERENCED", lib.unreferencedBlobs().size)
        line("REFS_MISSING", rows.count { it.refs.isEmpty() })
        line("PROVENANCE", rows.count { it.provider != null && it.model != null && it.jobRef != null && it.promptVersion != null })
        line("ID_CARD", rows.firstOrNull { it.assetId == "lab.p4-10.cheap-id-card" }?.let { "${it.state}/${it.attempts}/${it.lastError ?: "none"}" } ?: "none")
        line("PAGE_SHOWN", PicturesLabState.shown)
        line("THUMBS", PicturesLabState.thumbsShown)
        line("LIBRARY_DB", c.getDatabasePath("library.db").exists())
        line("FREE_OVERRIDE", Libraries.testFreeBytes ?: "off")
    }
}

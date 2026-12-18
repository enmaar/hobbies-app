package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.PictureLibrary
import com.hobbies.tracker.pictures.PictureManifest
import com.hobbies.tracker.ui.screens.PicturesLab
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A folder on the phone that behaves like the backup folder (Hobbies Test device checks only): the same [DocStore]
 * contract as a Google Drive folder through Android's picker, so the real [FolderBackup] and [PictureCopies] code runs.
 */
class FileDocStore(val dir: File) : DocStore {
    init { dir.mkdirs() }
    private fun f(id: String): File { require(id.matches(Regex("^[A-Za-z0-9._ ()-]{1,200}$"))); return File(dir, id) }
    override fun list() = dir.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.map { DocStore.Doc(it.name, it.name, it.length()) }
    override fun create(name: String): DocStore.Doc { val file = f(name); require(file.createNewFile()) { "exists" }; return DocStore.Doc(name, name) }
    override fun write(id: String, bytes: ByteArray) = f(id).writeBytes(bytes)
    override fun read(id: String) = f(id).readText()
    override fun delete(id: String) { f(id).delete() }
    override fun readBytes(id: String, limit: Long): ByteArray {
        val file = f(id)
        if (file.length() > limit) throw java.io.IOException("a picture copy is bigger than it should be")
        return file.readBytes()
    }
    override fun subfolder(name: String, create: Boolean): DocStore? {
        val d = File(dir, name)
        if (!d.isDirectory && !create) return null
        return FileDocStore(d)
    }
}

/**
 * P4-12a pictures in backups and exact restore (D153), Hobbies Test only. KEY=value lines. Commands, comma-separated:
 *   import            : the 36 lab pictures into the library (P4-11 path), all READY.
 *   folder_backup     : a backup with pictures into the stand-in folder `files/test-backup-folder` (real FolderBackup code).
 *   newphone          : "a new phone": the library's files are moved aside (files/library-aside-<time>, never deleted)
 *                       and its rows emptied; the save stays (a restore replaces it).
 *   restore_folder    : restores the newest backup file in the stand-in folder, its pictures from that folder.
 *   restore_old13     : restores a format-13 copy of the newest backup (no pictures section): pictures must stay as they are.
 *   fault:<missing|damage|cut|none> : on the id card's copy in the stand-in folder: removed / one byte changed / cut in
 *                       half / put back as it was (the original is kept aside by the test until then).
 *   heal              : removes stand-in copies whose bytes are wrong (the test, not the app), so the next backup writes them again.
 *   free:<bytes|off>  : pretend free space (as P4-11).
 *   crash_at:<step>   : the next restore kills the app at that step (pictures-prepared, journal-written, stores-written, committed).
 *   compare           : every READY picture's file against its row (length + SHA-256), and the manifest against the newest backup.
 *   get               : counts (always printed last).
 */
object P412Hooks {
    private const val ID = "lab.p4-10.cheap-id-card"
    private fun folder(c: Context) = FileDocStore(File(c.filesDir, "test-backup-folder"))
    private fun pics(c: Context) = File(folder(c).dir, PictureCopies.TEST_FOLDER)

    private fun newestBackup(c: Context): File? =
        folder(c).dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }.maxByOrNull { it.name }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        Backups.testFolder = folder(app)
        val lib = Libraries.get(app)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "import" -> { val r = PicturesLab.import(app); line("IMPORT_READY", r.ready); line("IMPORT_PROBLEMS", r.problems) }
                cmd == "folder_backup" -> {
                    val r = runCatching { Backups.writeToFolderForTest(app, folder(app)) }
                    line("FOLDER_BACKUP", r.fold({ "ok" }, { "failed: " + Backups.friendly(it) }))
                }
                cmd == "newphone" -> {
                    lib.paused {
                        val aside = File(app.filesDir, "library-aside-${System.currentTimeMillis()}").apply { mkdirs() }
                        // The whole library folder moves aside (verification N1): a new phone has no files/library at all.
                        if (lib.root.exists()) Files.move(lib.root.toPath(), File(aside, "library").toPath(), StandardCopyOption.ATOMIC_MOVE)
                        lib.replaceForRestore(emptyList())
                    }
                    line("NEWPHONE", "ok")
                    line("LIBRARY_DIR", if (lib.root.exists()) "yes" else "no")
                }
                cmd == "restore_folder" || cmd == "restore_old13" -> {
                    val f = newestBackup(app)
                    if (f == null) { line("RESTORE", "no backup"); continue }
                    var text = f.readText()
                    if (cmd == "restore_old13") {
                        // The same save as a format-13 file: no pictures section, version 13, sealed again (D437: and
                        // nothing a format-13 file can't hold, e.g. a card book left by an earlier section).
                        text = BackupFormat.encode(OldFileFixture.asFormat(BackupFormat.decode(text), 13))
                    }
                    when (val i = BackupCheck.inspect(text, true)) {
                        is Inspection.Problem -> line("RESTORE", "Rejected: " + i.reason)
                        is Inspection.Ok -> {
                            line("PREVIEW_PICTURES", i.preview.pictures); line("PREVIEW_FILES", i.preview.pictureFiles)
                            val r = Backups.restore(app, i.data)
                            line("RESTORE", r.javaClass.simpleName)
                            line("RESTORE_WHY", when (r) { is RestoreResult.NotStarted -> r.why; is RestoreResult.RolledBack -> r.why; is RestoreResult.NeedsRecovery -> r.why; else -> "none" })
                            line("MANIFEST_IS_FILE", BackupFormat.libraryOf(i.data)?.let { PictureManifest.fingerprint(it) == PictureManifest.fingerprint(lib.manifest()) } ?: "old")
                            val s = AndroidSaveStores(app)
                            line("SAVE_IS_FILE", BackupFormat.fingerprint(s.readItems(), s.readLogs(), null, null) ==
                                BackupFormat.fingerprint(i.data.items, i.data.logs, null, null))
                        }
                    }
                }
                cmd.startsWith("fault:") -> {
                    // The id card's copy, found through the newest backup's own manifest (works on "a new phone" too).
                    val nb = newestBackup(app)?.let { BackupCheck.inspect(it.readText(), true) as? Inspection.Ok }
                    val sha = nb?.let { BackupFormat.libraryOf(it.data) }?.firstOrNull { it.assetId == ID }?.sha256
                    if (sha == null) { line("FAULT", "no backup with the id card"); continue }
                    val copy = File(pics(app), sha)
                    val orig = File(app.filesDir, "test-fault-original")
                    if (!orig.exists() && copy.exists()) copy.copyTo(orig)
                    when (cmd.removePrefix("fault:")) {
                        "missing" -> copy.delete()
                        "damage" -> RandomAccessFile(copy, "rw").use { raf -> raf.seek(3000); val b = raf.read(); raf.seek(3000); raf.write((b + 1) and 0xff) }
                        "cut" -> RandomAccessFile(copy, "rw").use { raf -> raf.setLength(raf.length() / 2) }
                        "none" -> if (orig.exists()) { orig.copyTo(copy, overwrite = true); orig.delete() }
                    }
                    line("FAULT", cmd.removePrefix("fault:"))
                }
                cmd == "heal" -> {
                    var removed = 0
                    pics(app).listFiles().orEmpty().forEach { f ->
                        val sha = PictureCopies.shaOf(f.name) ?: return@forEach
                        if (PictureLibrary.sha256(f) != sha) { f.delete(); removed++ }
                    }
                    line("HEALED", removed)
                }
                cmd.startsWith("free:") -> Libraries.testFreeBytes = cmd.removePrefix("free:").let { if (it == "off") null else it.toLong() }
                cmd.startsWith("crash_at:") -> {
                    val at = cmd.removePrefix("crash_at:")
                    Backups.testCheckpoint = { step -> if (step == at) { Backups.testCheckpoint = null; Runtime.getRuntime().halt(9) } }
                    line("CRASH_AT", at)
                }
                cmd == "save_is_backup" -> {
                    // DEFERRED closeout B-5 (P4-17a): the phone's titles and history are exactly the newest folder backup's
                    // (the one the restore used), not only "different from the phone's old save".
                    val nb = newestBackup(app)?.let { BackupCheck.inspect(it.readText(), true) as? Inspection.Ok }
                    val s = AndroidSaveStores(app)
                    line("SAVE_IS_BACKUP", nb != null && BackupFormat.fingerprint(s.readItems(), s.readLogs(), null, null) ==
                        BackupFormat.fingerprint(nb.data.items, nb.data.logs, null, null))
                }
                cmd == "compare" -> {
                    var ok = 0; var bad = 0
                    lib.rows().filter { it.state == DownloadState.READY }.forEach { v ->
                        val f = lib.blobFile(v.sha256)
                        if (f.isFile && f.length() == v.bytes && PictureLibrary.sha256(f) == v.sha256) ok++ else bad++
                    }
                    line("COMPARE_OK", ok); line("COMPARE_BAD", bad)
                    val nb = newestBackup(app)?.let { BackupCheck.inspect(it.readText(), true) as? Inspection.Ok }
                    line("MANIFEST_MATCHES_BACKUP", nb?.let { BackupFormat.libraryOf(it.data)?.let { m -> PictureManifest.fingerprint(m) == PictureManifest.fingerprint(lib.manifest()) } })
                }
            }
        }
        val rows = lib.rows()
        line("ROWS", rows.size)
        line("READY", rows.count { it.state == DownloadState.READY })
        line("QUEUED", rows.count { it.state == DownloadState.QUEUED })
        line("BLOBS", lib.blobs.listFiles()?.count { it.isFile } ?: 0)
        line("FOLDER_JSON", folder(app).dir.listFiles()?.count { it.name.endsWith(".json") } ?: 0)
        line("FOLDER_PICTURES", pics(app).listFiles()?.count { PictureCopies.shaOf(it.name) != null } ?: 0)
        line("STAGING", lib.staging.listFiles()?.size ?: 0)
        line("RESTORE_PENDING", Backups.engine(app).restoreInProgress())
        line("GUARD", RestoreGuard.active)
        line("FINGERPRINT", TestHooks.fingerprintNow(app))
        line("PARTS", TestHooks.partsNow(app)) // D437: diagnostics only (which part of the save differs)
        line("MANIFEST", PictureManifest.fingerprint(lib.manifest()).take(16))
        line("FREE_OVERRIDE", Libraries.testFreeBytes ?: "off")
    }
}

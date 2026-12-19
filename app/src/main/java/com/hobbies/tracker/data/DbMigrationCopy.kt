package com.hobbies.tracker.data

import java.io.File
import java.io.RandomAccessFile

/**
 * P7-08 (D720, the standing rule "a backup before every migration"): before Room upgrades `hobbies.db` to a new version,
 * a raw copy of its files (the database and its write-ahead log) is kept in the app's no-backup folder, once per target
 * version. Pure java.io, run before the database is opened, so nothing is writing the files while they are copied.
 *
 * The version is read from the SQLite header (`user_version`, bytes 60–63). The copy is written to a temp folder and renamed
 * into place only when complete; an existing copy is never replaced. A failure is reported to [onError] and the app goes
 * on: the migration itself only adds empty columns (every title, log and id stays as it is), and refusing to open the
 * save would be worse than a missing extra copy. The exact Hobbies backups (daily and safety copies) stay as they are.
 */
object DbMigrationCopy {
    const val DIR = "pre-migration"

    /** The `user_version` in the header of the SQLite file [db], or null when it can't be read (no file, not SQLite). */
    fun version(db: File): Int? = runCatching {
        if (!db.isFile || db.length() < 100) return null
        RandomAccessFile(db, "r").use { f ->
            val head = ByteArray(16).also { f.readFully(it) }
            if (String(head, 0, 15, Charsets.US_ASCII) != "SQLite format 3") return null
            f.seek(60)
            f.readInt()
        }
    }.getOrNull()

    /** The folder the copy for [target] is kept in. */
    fun copyDir(root: File, target: Int) = File(root, "to-v$target")

    /**
     * Copies [db] (and its `-wal`, `-shm` and `-journal` files when present) into [root]/to-v[target] when its version is
     * below [target]. Returns true when a copy exists afterwards (made now or before), false when none was needed or it failed.
     */
    fun beforeOpen(db: File, root: File, target: Int, onError: (Throwable) -> Unit = {}): Boolean {
        val v = version(db) ?: return false
        if (v <= 0 || v >= target) return false
        val dest = copyDir(root, target)
        if (dest.isDirectory && File(dest, db.name).isFile) return true
        val tmp = File(root, "to-v$target.part")
        return runCatching {
            tmp.deleteRecursively()
            check(tmp.mkdirs()) { "no folder" }
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                val src = File(db.path + suffix)
                if (src.isFile) src.copyTo(File(tmp, src.name), overwrite = true)
            }
            check(File(tmp, db.name).length() == db.length()) { "incomplete copy" }
            dest.deleteRecursively()
            check(tmp.renameTo(dest)) { "rename failed" }
            true
        }.getOrElse { e -> tmp.deleteRecursively(); onError(e); false }
    }
}

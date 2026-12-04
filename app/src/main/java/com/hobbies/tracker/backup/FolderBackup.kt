package com.hobbies.tracker.backup

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A folder the owner picked (for example in Google Drive), seen as a list of documents.
 * On the phone this is Android's document picker (SAF); in tests it is a fake that can fail on purpose.
 * Many providers (Drive among them) can't rename a file safely, so nothing here ever renames or overwrites:
 * a backup is always a new document.
 */
interface DocStore {
    data class Doc(val id: String, val name: String)
    fun list(): List<Doc>
    /** Creates a new, empty document and returns its id. */
    fun create(name: String): Doc
    fun write(id: String, bytes: ByteArray)
    fun read(id: String): String
    fun delete(id: String)
}

/** Writing a backup into a picked folder, and keeping the newest few (pure, unit tested). */
object FolderBackup {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")

    /** "<prefix>-2026-11-30-143005-a1b2.json": seconds plus a random tag, so two backups never share a name. */
    fun newName(prefix: String, now: Long, zone: ZoneId, random: () -> Int, taken: Set<String>): String {
        repeat(20) {
            val tag = "%04x".format(random() and 0xffff)
            val n = "$prefix-" + stamp.withZone(zone).format(Instant.ofEpochMilli(now)) + "-$tag.json"
            if (n !in taken) return n
        }
        error("Couldn't find a free file name in the backup folder")
    }

    /**
     * Writes [text] as a new document, reads it back and checks it. Only then are older backups of this app removed,
     * and only those whose own contents say they are ours (a Hobbies backup with this app's label).
     * A failure removes the half-written new document and leaves every older file as it was.
     */
    fun write(
        store: DocStore, text: String, prefix: String, isTestApp: Boolean, keep: Int,
        now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
        random: () -> Int = { kotlin.random.Random.nextInt() },
    ): String {
        val before = store.list()
        val doc = store.create(newName(prefix, now, zone, random, before.map { it.name }.toSet()))
        try {
            store.write(doc.id, text.toByteArray(Charsets.UTF_8))
            val back = store.read(doc.id)
            if (back != text || BackupCheck.inspect(back, isTestApp) !is Inspection.Ok) error("The new backup in the folder didn't pass its check")
        } catch (e: Exception) {
            runCatching { store.delete(doc.id) }
            throw e
        }
        prune(store, doc.id, prefix, isTestApp, keep)
        return doc.name
    }

    /**
     * Removes our oldest backups beyond [keep] (the new one included). Only files whose own contents prove they are
     * checked backups of this same app count and can be removed; damaged, unlabelled, other-app or unrelated files
     * are never counted and never removed. Problems here never undo the new backup.
     */
    fun prune(store: DocStore, newId: String, prefix: String, isTestApp: Boolean, keep: Int) {
        val candidates = runCatching { store.list() }.getOrDefault(emptyList())
            .filter { it.id != newId && FolderNames.isOurs(it.name, prefix) }
            .sortedByDescending { it.name }
        val checked = candidates.filter { d ->
            runCatching { store.read(d.id) }.getOrNull()?.let { FolderNames.safeToDelete(it, isTestApp) } == true
        }
        checked.drop((keep - 1).coerceAtLeast(0)).forEach { d -> runCatching { store.delete(d.id) } }
    }
}

/** Saving to a file the owner picked by hand ("Save a copy to a file…"). */
object PickedFile {
    /** A picked file that already has something in it is never truncated: it may be a real backup. */
    fun problemWith(existing: String?): String? =
        if (existing.isNullOrEmpty()) null
        else "That file already has something in it, so Hobbies won't write over it. Choose a new file name instead."
}

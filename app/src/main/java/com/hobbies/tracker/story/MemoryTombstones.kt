package com.hobbies.tracker.story

import android.content.Context
import java.io.File

/**
 * P6-04a save part (D247, D403): this phone's list of deleted memories (ids and event refs only, never a text), kept
 * outside story.db in app-private no-backup storage (`noBackupFilesDir`: left out of Android's own backup and device
 * transfer, and never in the Hobbies backup), because a restore replaces story.db whole. After every restore the restore
 * engine deletes the listed memories again ([Memories.applyTombstones]). On a new phone the list is empty.
 *
 * Written before the delete reaches story.db (a crash in between leaves an extra tombstone for a memory the owner asked to
 * delete, never a deleted memory without one). The file is replaced whole through [com.hobbies.tracker.backup.LocalFiles.writeAtomic] (durable temporary file,
 * read back, rename or atomic replace; never a delete first) under one lock.
 */
internal object MemoryTombstones {
    private const val NAME = "memory-tombstones.txt"
    /**
     * Far above any real use (two lines per forgotten memory). ChatGPT F06: a full list is never trimmed (an old line
     * dropped would let a restore bring that memory back): the next forget is refused instead.
     */
    internal const val MAX_LINES = 100_000
    private val lock = Any()

    private fun file(c: Context) = File(c.applicationContext.noBackupFilesDir, NAME)

    fun read(c: Context): Set<String> = synchronized(lock) { read(file(c)) }

    fun add(c: Context, ids: Set<String>) = synchronized(lock) { add(file(c), ids) }

    /** Pure file parts (unit-tested without Android). */
    fun read(f: File): Set<String> = if (!f.exists()) emptySet() else f.readLines(Charsets.UTF_8).filter { ok(it) }.toSet()

    fun add(f: File, ids: Set<String>) {
        val have = read(f)
        val new = ids.filter { ok(it) && it !in have }
        if (new.isEmpty()) return
        if (have.size + new.size > MAX_LINES) throw StoryError("tombstones:full")
        val all = have.toList() + new
        f.parentFile?.mkdirs()
        // The shared durable write (flushed to the disk, read back, renamed or atomically replaced): never deletes the old
        // list first, so a failed write leaves the earlier tombstones exactly as they were.
        try { com.hobbies.tracker.backup.LocalFiles.writeAtomic(f, all.joinToString("\n", postfix = "\n")) }
        catch (e: Exception) { throw StoryError("tombstones:io") }
    }

    /**
     * An id (`mem_…`) or an event tombstone (`ref:<character>:<ref>`) whose ref passes the same canonical rule as story.db
     * ([StoryRules.memoryRefOk]); read exactly as written (ChatGPT F04: never trimmed or otherwise normalised).
     */
    private fun ok(s: String): Boolean {
        if (StoryRules.isMinted(s, StoryRules.MEM)) return true
        if (!s.startsWith("ref:")) return false
        val rest = s.removePrefix("ref:")
        val character = rest.substringBefore(':', "")
        return character in StoryRules.MEM_CHARACTERS && StoryRules.memoryRefOk(rest.substringAfter(':'))
    }
}

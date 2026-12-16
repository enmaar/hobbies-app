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
 * delete, never a deleted memory without one). The file is replaced whole (temporary file + rename) under one lock.
 */
internal object MemoryTombstones {
    private const val NAME = "memory-tombstones.txt"
    /** Far above any real use; a longer list keeps its newest lines. */
    private const val MAX_LINES = 50_000
    private val lock = Any()

    private fun file(c: Context) = File(c.applicationContext.noBackupFilesDir, NAME)

    fun read(c: Context): Set<String> = synchronized(lock) { read(file(c)) }

    fun add(c: Context, ids: Set<String>) = synchronized(lock) { add(file(c), ids) }

    /** Pure file parts (unit-tested without Android). */
    fun read(f: File): Set<String> = if (!f.exists()) emptySet() else f.readLines(Charsets.UTF_8).map { it.trim() }.filter { ok(it) }.toSet()

    fun add(f: File, ids: Set<String>) {
        val have = read(f)
        val new = ids.filter { ok(it) && it !in have }
        if (new.isEmpty()) return
        val all = (have.toList() + new).takeLast(MAX_LINES)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "$NAME.tmp")
        tmp.writeText(all.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw StoryError("tombstones:io") }
    }

    /** An id (`mem_…`) or an event tombstone (`ref:<character>:<ref>`); one line, bounded. */
    private fun ok(s: String) = s.isNotBlank() && s.length <= StoryRules.MAX_MEMORY_REF + 32 && '\n' !in s &&
        (StoryRules.isMinted(s, StoryRules.MEM) || s.startsWith("ref:"))
}

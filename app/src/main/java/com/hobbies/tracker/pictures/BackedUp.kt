package com.hobbies.tracker.pictures

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * P5-PICa (D303): the pictures (by SHA-256) that have a checked copy in the backup folder, recorded after a folder
 * backup that used them succeeded (its copies passed the publication check). Local only, never in a backup: on a new
 * phone it starts empty and fills again with the next backup. Only used to decide when a server copy may go.
 */
class BackedUp(private val file: File) {
    private val shas: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply {
        if (file.isFile) runCatching { file.readLines() }.getOrDefault(emptyList()).filter { LibraryRules.validSha(it) }.forEach { add(it) }
    }

    fun has(sha: String) = sha in shas
    val size: Int get() = shas.size

    @Synchronized fun addAll(more: Collection<String>) {
        val fresh = more.filter { LibraryRules.validSha(it) && it !in shas }
        if (fresh.isEmpty()) return
        file.parentFile?.mkdirs()
        file.appendText(fresh.joinToString("") { it + "\n" })
        shas += fresh
    }
}

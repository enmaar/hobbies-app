package com.hobbies.tracker.rpg

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * D385 (P5-05a ChatGPT F05): the wardrobe look keys this phone ever used, per hero id, kept OUTSIDE the game save (like
 * the identity anchor): never online, never in a backup, never rewound by a restore. A restore of a save from before the
 * key (or of another phone's save) therefore still finds the looks and jobs made with an earlier key, and a hero without
 * a key in its save gets the key it had before, so nothing is asked (or paid) again under a new name.
 *
 * Written ahead of the save: a key is in this file before any save names it ([Wardrobe.withKey] only after [remember]).
 */
object WardrobeKeys {
    const val FORMAT = 1
    @Serializable
    data class KeysFile(val format: Int = FORMAT, val heroes: Map<String, List<String>> = emptyMap())

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val LOCK = Any()
    /** Unit tests / Hobbies Test: the next [remember] fails as a full disk would. */
    @Volatile var failNextForTest = false

    fun file(dir: File) = File(dir, "wardrobe-keys.json")

    private fun parse(f: File): KeysFile? = runCatching { json.decodeFromString(KeysFile.serializer(), f.readText()) }.getOrNull()?.takeIf { it.format == FORMAT }

    /** The file, or an empty one when it is missing or unreadable (an unreadable file is set aside by the next [remember], never overwritten blind). */
    fun read(dir: File): KeysFile = synchronized(LOCK) { file(dir).takeIf { it.isFile }?.let { parse(it) } ?: KeysFile() }

    /** The keys kept for hero [hid], the one a save named most recently last (only well-formed ones). */
    fun keys(dir: File, hid: String): List<String> = read(dir).heroes[hid].orEmpty().filter { Wardrobe.KEY.matches(it) }

    /**
     * The key a hero without one in its save should get: the one a save of this hero named most recently on this phone
     * (review r1: not the oldest, so a save restored from before the key gets the key its newest looks and jobs used), or null.
     */
    fun latest(dir: File, hid: String): String? = keys(dir, hid).lastOrNull()

    /**
     * Adds [key] to hero [hid]'s keys, or moves it to the end when a save names it again (atomic, synced, read back).
     * Throws [IOException] when it can't be kept.
     */
    fun remember(dir: File, hid: String, key: String) = synchronized(LOCK) {
        require(Wardrobe.KEY.matches(key) && hid.isNotBlank()) { "bad wardrobe key" }
        val f = file(dir)
        if (f.isFile && parse(f) == null && !f.renameTo(File(dir, "wardrobe-keys.unreadable-${System.currentTimeMillis()}.json")))
            throw IOException("The wardrobe key file couldn't be set aside.")
        val cur = read(dir)
        val list = cur.heroes[hid].orEmpty()
        if (list.lastOrNull() == key) return@synchronized
        if (failNextForTest) { failNextForTest = false; throw IOException("Hobbies Test fault: the key file couldn't be written.") }
        val next = cur.copy(heroes = cur.heroes + (hid to (list - key + key)))
        dir.mkdirs()
        val part = File(dir, "wardrobe-keys.json.part")
        FileOutputStream(part).use { it.write(json.encodeToString(KeysFile.serializer(), next).toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (!part.renameTo(file(dir))) { part.delete(); throw IOException("The wardrobe key couldn't be kept.") }
        if (keys(dir, hid).lastOrNull() != key) throw IOException("The wardrobe key didn't read back.")
    }
}

package com.hobbies.tracker.privatebox

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Base64

/**
 * P4-12b (D159): the box keys on this phone (`noBackupFilesDir/private/key.json`). Each entry holds one box key K, only
 * ever wrapped:
 * - [Entry.local]: K wrapped by this phone's non-exportable Android Keystore key ([KeyWrapper]); useless on another phone.
 * - [Entry.wrapR]: K wrapped by the recovery key (from the owner's code), copied into every container of this key, and
 *   [Entry.wrapRSha], the SHA-256 of that wrap as it was verified with the typed code. Every container write compares it,
 *   so a damaged wrap is noticed at once, not when the phone is lost.
 * Entries are only ever added (setup, rotation, a restore onto a new phone) and removed when no kept copy needs them; which
 * key is current lives in the box database (it changes in the same transaction as a restore).
 * P4-17c (D168): [Entry.keyGen] is the key's generation (0 = unknown). Fixed once learnt: only a 0 is ever filled in.
 */
@Serializable
data class KeyFile(val entries: List<Entry> = emptyList()) {
    @Serializable
    data class Entry(val boxId: String, val keyId: String, val local: String, val wrapR: String, val wrapRSha: String, val createdAt: Long,
                     val keyGen: Long = 0)

    fun entry(keyId: String) = entries.firstOrNull { it.keyId == keyId }
}

/** The phone's Keystore key (or a fake in unit tests). [wrap]/[unwrap] use [aad] as additional data. */
interface KeyWrapper {
    fun wrap(k: ByteArray, aad: ByteArray): ByteArray
    /** null when this phone's key can't open it (another phone, a lost Keystore key, damage). */
    fun unwrap(wrapped: ByteArray, aad: ByteArray): ByteArray?
    /** Hobbies Test only ("Simulate a new phone"): forgets this phone's Keystore key. */
    fun forget() {}
}

class KeyStoreFile(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun read(): KeyFile = if (!file.exists()) KeyFile()
        else json.decodeFromString(KeyFile.serializer(), file.readText())

    /** Written to a temporary file, synced, read back and only then moved over the old one. */
    fun write(k: KeyFile) {
        val text = json.encodeToString(KeyFile.serializer(), k)
        BoxFiles.writeAtomic(file, text.toByteArray())
        if (read() != k) error("BOX-E10")
    }

    fun add(e: KeyFile.Entry) {
        val cur = read()
        if (cur.entry(e.keyId) != null) return
        write(cur.copy(entries = cur.entries + e))
    }

    /** Replaces one entry's phone wrap (after the recovery code proved the key); nothing else changes. */
    fun replaceLocal(keyId: String, local: String) {
        val cur = read()
        if (cur.entry(keyId) == null) error("BOX-E10")
        write(cur.copy(entries = cur.entries.map { if (it.keyId == keyId) it.copy(local = local) else it }))
    }

    /** P4-17c: fills in a key's generation when it is still unknown (0); a known generation never changes. */
    fun learnGen(keyId: String, keyGen: Long) {
        if (keyGen <= 0) return
        val cur = read()
        val e = cur.entry(keyId) ?: return
        if (e.keyGen != 0L) return
        write(cur.copy(entries = cur.entries.map { if (it.keyId == keyId) it.copy(keyGen = keyGen) else it }))
    }

    fun remove(keyIds: Set<String>) {
        if (keyIds.isEmpty()) return
        val cur = read()
        write(cur.copy(entries = cur.entries.filter { it.keyId !in keyIds }))
    }
}

object B64 {
    fun e(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    fun d(s: String): ByteArray = Base64.getDecoder().decode(s)
}

/** Durable small-file writes for the box (temporary file, fsync, rename). */
object BoxFiles {
    /**
     * Moves the finished temporary file over the target in one atomic step (the target is either the old or the new file,
     * never missing). Unit tests inject a failure here.
     */
    @Volatile internal var mover: (File, File) -> Boolean = { from, to ->
        java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING); true
    }

    fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".tmp")
        try {
            java.io.FileOutputStream(tmp).use { it.write(bytes); it.flush(); it.fd.sync() }
            if (!tmp.readBytes().contentEquals(bytes)) error("BOX-E11")
        } catch (e: Exception) { tmp.delete(); throw e }
        // Closeout F01: the old target is never deleted first; if the move fails, the last good file stays as it was.
        val moved = try { mover(tmp, target) } catch (e: Exception) { false }
        if (!moved) { tmp.delete(); error("BOX-E11") }
    }
}

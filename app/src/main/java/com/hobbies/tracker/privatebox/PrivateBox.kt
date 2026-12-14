package com.hobbies.tracker.privatebox

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.backup.DocStore
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * P4-12b (D159): the app's one private box. Dormant until switched on: a phone without a box (the real app today) never
 * creates its folder, database or key, and every call here is a cheap "not on".
 *
 * Everything private lives in `noBackupFilesDir/private/` (Android never backs up or transfers that folder). This object
 * is the box's boundary: every call is caught here and turned into a [BoxResult] with a fixed code; only the code (never
 * a message, value or stack trace) is written, to `private/errors.txt`, which stays on the phone.
 */
object PrivateBox {
    @Volatile private var engine: BoxEngine? = null
    @Volatile private var db: BoxDatabase? = null

    /** Hobbies Test only: pretend the disk has this many free bytes. Ignored in the real app. */
    @Volatile var testFreeBytes: Long? = null
    /** Hobbies Test only: called at each step of a box restore or copy (crash checks). Ignored in the real app. */
    @Volatile var testCheckpoint: ((String) -> Unit)? = null

    fun dir(c: Context) = File(c.applicationContext.noBackupFilesDir, "private")
    private val isTest get() = BuildConfig.IS_TEST
    private val env get() = if (isTest) "test" else "production"

    /** Cheap: on only when the key file and the database exist (nothing is opened or created). */
    fun isOn(c: Context): Boolean = File(dir(c), "key.json").exists() && File(dir(c), BoxDatabase.NAME).exists()

    /** The settings page shows the box only in Hobbies Test, or once a private feature switched it on. */
    fun visible(c: Context): Boolean = isTest || isOn(c)

    fun engine(c: Context): BoxEngine = engine ?: synchronized(this) {
        engine ?: run {
            val app = c.applicationContext
            val d = dir(app).apply { mkdirs() }
            val database = BoxDatabase.build(app, d).also { db = it }
            BoxEngine(RoomBoxRows(database.dao()), d, KeystoreWrapper(if (isTest) "hobbies.test.box.v1" else "hobbies.box.v1"), env,
                freeBytes = { (if (isTest) testFreeBytes else null) ?: d.usableSpace },
                checkpoint = { step -> if (isTest) testCheckpoint?.invoke(step) }).also { engine = it }
        }
    }

    /** Runs [block] at the boundary: any exception becomes a fixed code, written only to the box's own error file. */
    suspend fun <T> guarded(c: Context, fallback: T, block: suspend () -> T): T = try { block() } catch (e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        note(c, codeOf(e)); fallback
    }

    private fun codeOf(e: Throwable): String = e.message?.takeIf { Regex("^BOX-E\\d\\d$").matches(it) } ?: "BOX-E99"

    /** Appends a fixed code and the time (never anything else) to the box's own error file (newest 50 kept). */
    fun note(c: Context, code: String) = runCatching {
        val f = File(dir(c).apply { mkdirs() }, "errors.txt")
        val lines = (if (f.exists()) f.readLines() else emptyList()) + "${System.currentTimeMillis()} $code"
        f.writeText(lines.takeLast(50).joinToString("\n") + "\n")
    }

    // ------------------------------------------------------------------ used by the backup code

    /** Every backup run, before the game snapshot: the encrypted copies. Never throws; never fails the backup. */
    suspend fun writeCopies(c: Context, folder: DocStore?): BoxResult? =
        if (!isOn(c)) null else guarded(c, BoxResult.fail("BOX-E99")) { engine(c).writeCopies(folder, isTest) }

    /** The pointer a game backup made now carries (`extras.privateBox`), or null. */
    suspend fun pointer(c: Context): BoxPointer? = if (!isOn(c)) null else guarded(c, null) { engine(c).pointerForSnapshot() }

    /** After a backup: old copies nobody needs (see [BoxEngine.prune]). Never throws. */
    suspend fun prune(c: Context, folder: DocStore?, localNames: Set<String>, externalRoots: Set<String>?) {
        if (isOn(c)) guarded(c, Unit) { engine(c).prune(folder, localNames, isTest, externalRoots) }
    }

    /** On start, before anything uses the box: settles an interrupted box restore. */
    suspend fun recoverOnStart(c: Context): BoxResult? =
        if (!File(dir(c), "restore.intent").exists() && !File(dir(c), "rotation.intent").exists()) null else guarded(c, BoxResult.fail("BOX-E40")) {
            // P4-15 (P4-12b closeout): the result is kept as the box's notice, so the real app shows it (a paused box shows
            // its BOX-E40 line from the status on its own).
            engine(c).recoverOnStart().also { r -> if (r != null && r.ok) engine(c).setNotice(r.message, onlyIfEmpty = true) }
        }

    // ------------------------------------------------------------------ restore

    /** Finds and opens the copy [pointer] names. [code] only when this phone doesn't have its key. */
    suspend fun prepare(c: Context, pointer: BoxPointer, folder: DocStore?, code: String?): BoxEngine.Prep =
        guarded(c, BoxEngine.Prep.Failed(BoxResult.fail("BOX-E99"))) {
            val bytes = engine(c).find(pointer, folder, isTest) ?: return@guarded BoxEngine.Prep.Failed(BoxResult.fail("BOX-E41"))
            engine(c).prepare(bytes, code)
        }

    /** "Restore private box": the newest copy that opens, from what [pointers] name, the phone's copies and the folder. */
    suspend fun prepareBest(c: Context, pointers: List<BoxPointer>, folder: DocStore?, code: String?, allowOlderKey: Boolean = false,
                            expectedBox: String? = null): BoxEngine.Prep =
        guarded(c, BoxEngine.Prep.Failed(BoxResult.fail("BOX-E99"))) {
            val e = engine(c)
            e.prepareBest(e.candidates(pointers, folder, isTest), code,
                (listOfNotNull(expectedBox) + pointers.sortedByDescending { it.run }.map { it.boxId }).distinct(), allowOlderKey, expectedBox)
        }

    /**
     * Before a NEW box is made: does an earlier box exist somewhere (a backup on this phone points to one, or the backup
     * folder has a copy)? Then the owner is asked to restore it first. Reads files only; creates nothing.
     */
    fun hasEarlierCopy(c: Context, localPointers: List<BoxPointer>, folder: DocStore?): Boolean {
        if (localPointers.isNotEmpty()) return true
        if (File(dir(c), "copies").listFiles().orEmpty().any { it.name.endsWith(BoxContainer.EXT) }) return true
        if (folder == null) return false
        // Fails closed: a folder that can't be read counts as "may have one" (the owner can still start a new box).
        val sub = try { folder.subfolder(BoxEngine.folderName(isTest), create = false) } catch (e: Exception) { return true } ?: return false
        return runCatching { sub.list() }.getOrElse { return true }.any { it.name.endsWith(BoxContainer.EXT) }
    }

    suspend fun commit(c: Context, p: BoxEngine.Prepared): BoxResult = guarded(c, BoxResult.fail("BOX-E99")) { engine(c).commit(p) }

    /** Hobbies Test only ("Simulate a new phone"): the box folder is moved aside and this phone's Keystore key forgotten. */
    fun simulateNewPhone(c: Context): Boolean {
        if (!isTest) return false
        synchronized(this) {
            db?.close(); db = null; engine = null
            val d = dir(c)
            if (d.exists() && !d.renameTo(File(c.applicationContext.noBackupFilesDir, "private-moved-${System.currentTimeMillis()}"))) return false
            runCatching { KeystoreWrapper("hobbies.test.box.v1").forget() }
        }
        return true
    }
}

/** The phone's Android Keystore key that wraps the box keys: AES-256-GCM, never leaves the phone, no unlock prompt. */
class KeystoreWrapper(private val alias: String) : KeyWrapper {
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (store().getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        if (!create) return null
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }

    override fun wrap(k: ByteArray, aad: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(create = true))
        c.updateAAD(aad)
        val ct = c.doFinal(k)
        return c.iv + ct
    }

    override fun unwrap(wrapped: ByteArray, aad: ByteArray): ByteArray? {
        val key = key(create = false) ?: return null
        if (wrapped.size < 12 + 16) return null
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, wrapped, 0, 12))
            c.updateAAD(aad)
            c.doFinal(wrapped, 12, wrapped.size - 12)
        }.getOrNull()
    }

    override fun forget() { runCatching { store().deleteEntry(alias) } }
}

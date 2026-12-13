package com.hobbies.tracker.privatebox

import com.hobbies.tracker.backup.DocStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/** The box's rows and settings (Room on the phone, a fake in unit tests). */
interface BoxRows {
    suspend fun content(): BoxContent
    suspend fun meta(): Map<String, String>
    suspend fun setMeta(values: Map<String, String>)
    suspend fun putRecord(r: PrivateRecord)
    /** false when a claim with this event id already exists (it is never replaced). */
    suspend fun addClaim(c: PrivateClaim): Boolean
    /** One transaction: records, claims and settings become exactly [content] and [meta]. */
    suspend fun replaceAll(content: BoxContent, meta: Map<String, String>)
}

/** What the game backup carries about the box (`extras.privateBox`): which container, nothing about its contents. */
@Serializable
data class BoxPointer(val boxId: String, val keyId: String, val run: Long, val sha256: String) {
    val name get() = BoxContainer.name(boxId, run)
}

/** A result with a fixed code (the only thing that may reach a log) and plain words for the screen. */
data class BoxResult(val ok: Boolean, val code: String, val message: String) {
    companion object {
        fun ok(message: String) = BoxResult(true, "OK", message)
        fun fail(code: String) = BoxResult(false, code, BoxMessages.text(code))
    }
}

object BoxMessages {
    fun text(code: String): String = when (code) {
        "BOX-OFF" -> "The private box isn't switched on."
        "BOX-ON" -> "The private box is already switched on."
        "BOX-E01" -> "The groups you typed don't match the code. Nothing was saved; try again."
        "BOX-E10", "BOX-E11" -> "A file of the private box couldn't be saved. Nothing was changed."
        "BOX-E20" -> "This phone can't open its private box key any more. Type your recovery code in \"Check my code\" to open it again."
        "BOX-E21" -> "The recovery part of the private box key looks damaged. Make a new recovery code."
        "BOX-E22" -> "The private box copy on this phone didn't pass its check."
        "BOX-E23" -> "The private box copy in your backup folder didn't pass its check."
        "BOX-E24" -> "Hobbies couldn't make the private box folder inside your backup folder."
        "BOX-E30" -> "That file isn't a readable private box copy (damaged or cut off). Nothing was changed."
        "BOX-E31" -> "That private box copy was made by a newer version of Hobbies. Update the app first. Nothing was changed."
        "BOX-E32" -> "That private box copy belongs to the other app (Hobbies and Hobbies Test never share one). Nothing was changed."
        "BOX-E33" -> "That copy belongs to a different private box than the one on this phone. Nothing was changed."
        "BOX-E34" -> "This phone doesn't have the key for that copy. Type your recovery code."
        "BOX-E35" -> "That code has a typing mistake (the last group doesn't match). Check it and try again."
        "BOX-E36" -> "This code doesn't open this box. Nothing was changed."
        "BOX-E37" -> "That private box copy is damaged. Nothing was changed."
        "BOX-E38" -> "There isn't enough free space to restore the private box. Nothing was changed."
        "BOX-E39" -> "The restored private box didn't match its copy, so the box was put back as it was."
        "BOX-E40" -> "An interrupted private box restore couldn't be checked yet. It is checked again next time."
        "BOX-E41" -> "No private box copy was found."
        "BOX-E42" -> "A private box copy already exists. Restore it with your recovery code first, or choose \"Start a new box anyway\"."
        else -> "Something went wrong with the private box. Nothing was changed."
    }
}

/**
 * P4-12b (D159): the private box's logic, over [BoxRows], a key file, this phone's [KeyWrapper] and a folder of files
 * (all under `noBackupFilesDir/private/` on the phone; fakes and a temporary folder in unit tests). One box lock
 * ([lock]) serialises every box change; callers take it after `backupLock` and the save gate (the same order everywhere).
 */
class BoxEngine(
    private val rows: BoxRows,
    private val root: File,
    private val wrapper: KeyWrapper,
    /** "production" or "test": a copy is never opened by the other app. */
    private val env: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val freeBytes: () -> Long = { root.usableSpace },
    /** Unit tests and Hobbies Test hooks: called at each step so a crash can be simulated there. */
    private val checkpoint: (String) -> Unit = {},
) {
    val lock = Mutex()
    val keys = KeyStoreFile(File(root, "key.json"))
    val copiesDir get() = File(root, "copies")
    val safetyDir get() = File(root, "safety")
    val intentFile get() = File(root, "restore.intent")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val names = ListSerializer(String.serializer())
    private val registrySer = MapSerializer(String.serializer(), String.serializer())

    companion object {
        const val BOX_ID = "boxId"; const val KEY_ID = "keyId"; const val RUN = "run"; const val POINTER = "pointer"
        const val LOG = "pointerLog"; const val REGISTRY = "registry"; const val COPY_ERROR = "copyError"
        const val LOG_KEEP = 40
        const val PHONE_COPIES_KEEP = 3
        const val SAFETY_KEEP = 3
        fun folderName(isTestApp: Boolean) = if (isTestApp) "hobbies-TEST-private" else "hobbies-private"
        fun localAad(boxId: String, keyId: String) = "HBOX-L|$boxId|$keyId".toByteArray()
    }

    // ------------------------------------------------------------------ state

    data class Status(val on: Boolean, val boxId: String?, val keyId: String?, val records: Int, val claims: Int,
                      val run: Long, val keyReadable: Boolean, val oldKeys: Int, val copyError: String?, val pointer: BoxPointer?)

    suspend fun status(): Status = lock.withLock {
        val m = rows.meta()
        val c = rows.content()
        val on = isOn(m)
        Status(on, m[BOX_ID], m[KEY_ID], c.records.count { !it.deleted }, c.claims.size, m[RUN]?.toLongOrNull() ?: 0,
            on && currentK(m) != null, keys.read().entries.count { it.keyId != m[KEY_ID] }, m[COPY_ERROR]?.takeIf { it.isNotBlank() }, pointerOf(m))
    }

    /** SHA-256 of the box's records and claims (tests and the Hobbies Test hooks compare it). */
    suspend fun contentHash(): String = lock.withLock { BoxContents.hash(rows.content()) }

    private fun isOn(m: Map<String, String>) = m[BOX_ID] != null && m[KEY_ID] != null && keys.read().entry(m[KEY_ID]!!) != null
    private fun pointerOf(m: Map<String, String>) = m[POINTER]?.let { runCatching { json.decodeFromString(BoxPointer.serializer(), it) }.getOrNull() }
    private fun logOf(m: Map<String, String>) = m[LOG]?.let { runCatching { json.decodeFromString(names, it) }.getOrNull() }.orEmpty()
    private fun registryOf(m: Map<String, String>) = m[REGISTRY]?.let { runCatching { json.decodeFromString(registrySer, it) }.getOrNull() }.orEmpty()

    private fun keyOf(e: KeyFile.Entry): ByteArray? =
        runCatching { wrapper.unwrap(B64.d(e.local), localAad(e.boxId, e.keyId)) }.getOrNull()?.takeIf { it.size == BoxCrypto.KEY_BYTES }

    private fun currentK(m: Map<String, String>): ByteArray? = m[KEY_ID]?.let { keys.read().entry(it) }?.let(::keyOf)

    // ------------------------------------------------------------------ setup and rotation

    /** A new key and code, not saved yet: the owner sees [groups] once and types two of them back ([finishSetup]). */
    class NewKey internal constructor(val boxId: String, val keyId: String, internal val k: ByteArray, internal val secret: ByteArray, internal val wrapR: ByteArray) {
        val groups: List<String> get() = RecoveryCode.groups(secret)
        val formatted: String get() = RecoveryCode.format(secret)
    }

    private fun newKey(boxId: String): NewKey {
        val keyId = BoxCrypto.newId(16)
        val k = BoxCrypto.random(BoxCrypto.KEY_BYTES)
        val secret = RecoveryCode.newSecret()
        return NewKey(boxId, keyId, k, secret, BoxContainer.wrapForRecovery(k, RecoveryCode.recoveryKey(secret, boxId), boxId, keyId, env))
    }

    fun beginSetup(): NewKey = newKey(BoxCrypto.newId(16))

    /** The groups the owner typed back must match (positions 0-based); then the wrap is opened with the code itself. */
    private fun confirms(n: NewKey, typed: Map<Int, String>): Boolean {
        if (typed.isEmpty()) return false
        val g = n.groups
        if (typed.any { (i, s) -> i !in g.indices || g[i] != s.trim().uppercase() }) return false
        val r = RecoveryCode.recoveryKey(n.secret, n.boxId)
        return BoxCrypto.open(r, BoxContainer.wrapAad(n.boxId, n.keyId, env), n.wrapR)?.contentEquals(n.k) == true
    }

    private fun entryFor(n: NewKey) = KeyFile.Entry(n.boxId, n.keyId, B64.e(wrapper.wrap(n.k, localAad(n.boxId, n.keyId))),
        B64.e(n.wrapR), BoxCrypto.sha256Hex(n.wrapR), clock())

    /**
     * [earlierCopy]: a backup on this phone or the backup folder already has a private box copy. Then a new box is only made
     * when the owner chose "Start a new box anyway" ([startNewAnyway]); the normal way is to restore the earlier box first.
     */
    suspend fun finishSetup(n: NewKey, typed: Map<Int, String>, earlierCopy: Boolean = false, startNewAnyway: Boolean = false): BoxResult = lock.withLock {
        val m = rows.meta()
        if (isOn(m)) return BoxResult.fail("BOX-ON")
        if (earlierCopy && !startNewAnyway) return BoxResult.fail("BOX-E42")
        if (!confirms(n, typed)) return BoxResult.fail("BOX-E01")
        keys.add(entryFor(n))
        rows.setMeta(mapOf(BOX_ID to n.boxId, KEY_ID to n.keyId, RUN to (m[RUN] ?: "0")))
        BoxResult.ok("The private box is on.")
    }

    fun beginRotation(boxId: String): NewKey = newKey(boxId)

    /**
     * "Make a new recovery code": a NEW key and code. The new key is added first; a container of the box under it is written
     * (phone, and the folder when one is given), read back and opened with the typed code; only then does it become the
     * current key. The old key stays on the phone while kept copies need it ([prune]); safety copies are re-encrypted.
     */
    suspend fun finishRotation(n: NewKey, typed: Map<Int, String>, folder: DocStore?, isTestApp: Boolean): BoxResult = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return BoxResult.fail("BOX-OFF")
        if (m[BOX_ID] != n.boxId || !confirms(n, typed)) return BoxResult.fail("BOX-E01")
        val oldK = currentK(m) ?: return BoxResult.fail("BOX-E20")
        keys.add(entryFor(n))
        checkpoint("rotate-key-added")
        val written = writeOne(m, n.keyId, n.k, n.wrapR, folder, isTestApp, requireFolder = true)
        if (!written.ok) return written.result
        // The new copy must open with the code the owner just saw (not only with the phone's key).
        val back = BoxContainer.read(written.bytes!!) as? BoxContainer.Read.Ok
        if (back == null || BoxContainer.keyFromCode(back.parts, n.secret)?.contentEquals(n.k) != true) return BoxResult.fail("BOX-E22")
        reencryptSafety(oldK, n)
        rows.setMeta(mapOf(KEY_ID to n.keyId) + written.meta)
        BoxResult.ok("New recovery code saved. Older private box copies still need your old code until they are cleaned up.")
    }

    /** "Check my code": opens the current key's recovery wrap with the typed code. */
    suspend fun checkCode(typed: String): BoxResult = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return BoxResult.fail("BOX-OFF")
        val secret = (RecoveryCode.parse(typed) as? RecoveryCode.Parsed.Ok)?.secret ?: return BoxResult.fail("BOX-E35")
        val e = keys.read().entry(m[KEY_ID]!!)!!
        val wrapR = B64.d(e.wrapR)
        val k = BoxCrypto.open(RecoveryCode.recoveryKey(secret, e.boxId), BoxContainer.wrapAad(e.boxId, e.keyId, env), wrapR)
            ?.takeIf { it.size == BoxCrypto.KEY_BYTES } ?: return BoxResult.fail("BOX-E36")
        if (keyOf(e) != null) return BoxResult.ok("Yes, this code opens your private box.")
        // This phone lost its own key (Keystore reset) but the box is still here: the code just proved the key, so it is
        // wrapped again with this phone's key. Records stay exactly as they are; copies and rotation work again.
        if (BoxCrypto.sha256Hex(wrapR) != e.wrapRSha) return BoxResult.fail("BOX-E21")
        rewrapLocal(e, k)
        BoxResult.ok("Yes, this code opens your private box. This phone's key was renewed, so private box copies work again.")
    }

    /** Replaces [e]'s phone wrap with a new one of [k] (the recovery part stays as it is) and checks it opens again. */
    private fun rewrapLocal(e: KeyFile.Entry, k: ByteArray) {
        keys.replaceLocal(e.keyId, B64.e(wrapper.wrap(k, localAad(e.boxId, e.keyId))))
        if (keys.read().entry(e.keyId)?.let(::keyOf)?.contentEquals(k) != true) error("BOX-E10")
    }

    // ------------------------------------------------------------------ records (P4-15 and the test page)

    suspend fun putRecord(r: PrivateRecord): BoxResult = lock.withLock {
        if (!isOn(rows.meta())) return BoxResult.fail("BOX-OFF")
        require(BoxContents.ID.matches(r.id))
        rows.putRecord(r); BoxResult.ok("saved")
    }

    suspend fun addClaim(c: PrivateClaim): Boolean = lock.withLock { isOn(rows.meta()) && rows.addClaim(c) }

    // ------------------------------------------------------------------ copies (every backup run)

    private class Written(val ok: Boolean, val result: BoxResult, val bytes: ByteArray? = null, val meta: Map<String, String> = emptyMap())

    /**
     * One container under [keyId]: the run counter goes up first (it counts backup runs, not changes), then the phone copy
     * is written, synced, read back and opened; then the folder copy (a new document, read back by its id, compared byte for
     * byte). Returns the meta to set (registry, pointer) without setting it.
     */
    private suspend fun writeOne(m: Map<String, String>, keyId: String, k: ByteArray, wrapR: ByteArray, folder: DocStore?, isTestApp: Boolean, requireFolder: Boolean): Written {
        val boxId = m[BOX_ID]!!
        // Names never repeat: after a restore of an older copy (or on a new phone) the run moves past every copy of this
        // box already on the phone or in the folder, so pruning (by name) and finding (by name) never mix two files up.
        val sub = folder?.let { f -> runCatching { f.subfolder(folderName(isTestApp), create = true) }.getOrNull() }
        val taken = copiesDir.listFiles().orEmpty().map { it.name }.toSet() +
            (sub?.let { runCatching { it.list() }.getOrNull() }.orEmpty().map { it.name })
        val highest = taken.mapNotNull { BoxContainer.parseName(it.removeSuffix(".tmp")) }.filter { it.first == boxId.take(8) }.maxOfOrNull { it.second } ?: 0
        val run = maxOf(m[RUN]?.toLongOrNull() ?: 0, highest) + 1
        rows.setMeta(mapOf(RUN to run.toString()))
        val content = rows.content()
        val bytes = BoxContainer.build(content, k, wrapR, env, boxId, keyId, run)
        val name = BoxContainer.name(boxId, run)
        val expected = BoxContents.hash(content)
        fun opens(b: ByteArray) = (BoxContainer.read(b) as? BoxContainer.Read.Ok)?.let { BoxContainer.content(it.parts, k) }?.let { BoxContents.hash(it) == expected } == true
        val phone = File(copiesDir, name)
        try {
            BoxFiles.writeAtomic(phone, bytes)
            if (!opens(phone.readBytes())) { phone.delete(); return Written(false, BoxResult.fail("BOX-E22")) }
        } catch (e: Exception) { phone.delete(); return Written(false, BoxResult.fail("BOX-E22")) }
        checkpoint("copy-phone")
        val registry = registryOf(m) + (name to keyId)
        val pointer = BoxPointer(boxId, keyId, run, BoxCrypto.sha256Hex(bytes))
        var folderProblem: String? = null
        if (folder != null) {
            if (sub == null) folderProblem = "BOX-E24"
            else {
                var docId: String? = null
                try {
                    val doc = sub.create(name); docId = doc.id
                    sub.write(doc.id, bytes)
                    val back = sub.readBytes(doc.id, BoxContainer.MAX_BYTES)
                    if (!back.contentEquals(bytes) || !opens(back)) folderProblem = "BOX-E23"
                } catch (e: Exception) { folderProblem = "BOX-E23" }
                if (folderProblem != null) docId?.let { id -> runCatching { sub.delete(id) } }
            }
            checkpoint("copy-folder")
        }
        val meta = mapOf(REGISTRY to json.encodeToString(registrySer, registry), COPY_ERROR to (folderProblem ?: ""))
        if (folderProblem != null) {
            rows.setMeta(meta)
            return Written(!requireFolder, BoxResult.fail(folderProblem), bytes, meta)
        }
        return Written(true, BoxResult.ok("copied"), bytes, meta + (POINTER to json.encodeToString(BoxPointer.serializer(), pointer)))
    }

    /**
     * Every backup run (P4-12b): an encrypted copy of the box on the phone and in the backup folder. The pointer the next
     * game backup carries moves to the new copy only when every place it went to checked out; otherwise the previous verified
     * pointer stays (or none) and [Status.copyError] says what failed. Never fails the game backup.
     */
    suspend fun writeCopies(folder: DocStore?, isTestApp: Boolean): BoxResult = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return BoxResult.fail("BOX-OFF")
        val e = keys.read().entry(m[KEY_ID]!!)!!
        val k = keyOf(e) ?: return failCopy("BOX-E20")
        val wrapR = B64.d(e.wrapR)
        if (BoxCrypto.sha256Hex(wrapR) != e.wrapRSha) return failCopy("BOX-E21")
        val w = writeOne(m, e.keyId, k, wrapR, folder, isTestApp, requireFolder = false)
        if (w.result.ok) rows.setMeta(w.meta)
        else if (w.bytes == null) rows.setMeta(mapOf(COPY_ERROR to w.result.code))
        w.result
    }

    private suspend fun failCopy(code: String): BoxResult { rows.setMeta(mapOf(COPY_ERROR to code)); return BoxResult.fail(code) }

    /**
     * The pointer a game backup being made now carries (null: no box, or no verified copy yet). Each call is recorded, so
     * pruning keeps every container a recent backup (daily, folder, manual, safety copy) may point to.
     */
    suspend fun pointerForSnapshot(): BoxPointer? = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return null
        val p = pointerOf(m) ?: return null
        // Distinct names, newest last: many snapshots of the same copy (safety copies, sync) never push older copies out.
        val log = (logOf(m).filter { it != p.name } + p.name).takeLast(LOG_KEEP)
        rows.setMeta(mapOf(LOG to json.encodeToString(names, log)))
        p
    }

    /**
     * Removes copies nobody needs any more. Kept: every container a recorded pointer names (the last [LOG_KEEP] backups),
     * every one a backup kept on this phone names ([localNames]), the current pointer, the newest under the current key, and the
     * newest [PHONE_COPIES_KEEP] on the phone. Folder copies only when the folder's listing is complete, and only files this
     * box registered (another box's or an unknown key's files are never touched). Old keys go when no kept copy needs them.
     */
    suspend fun prune(folder: DocStore?, localNames: Set<String>, isTestApp: Boolean, externalRoots: Set<String>? = emptySet()) = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return
        val registry = registryOf(m).toMutableMap()
        // The newest copy under the CURRENT key always stays. Older keys' copies stay only while a kept backup names them
        // (otherwise an old key could never go, and a leaked old code would keep opening something).
        val newestCurrent = registry.entries.filter { it.value == m[KEY_ID] }.maxByOrNull { BoxContainer.parseName(it.key)?.second ?: -1 }?.key
        val keep = logOf(m).toSet() + localNames + listOfNotNull(pointerOf(m)?.name, newestCurrent)
        val phone = copiesDir.listFiles().orEmpty().filter { BoxContainer.parseName(it.name) != null }
            .sortedByDescending { BoxContainer.parseName(it.name)!!.second }
        val phoneKeep = phone.take(PHONE_COPIES_KEEP).map { it.name }.toSet()
        phone.filter { it.name in registry && it.name !in keep && it.name !in phoneKeep }.forEach { it.delete() }
        var folderSettled = folder == null
        if (folder != null) runCatching {
            val sub = folder.subfolder(folderName(isTestApp), create = false)
            if (sub == null) folderSettled = true
            else {
                val docs = sub.listComplete()
                if (docs != null) {
                    docs.filter { it.name in registry && it.name !in keep }.forEach { d -> runCatching { sub.delete(d.id) } }
                    folderSettled = true
                }
            }
        }
        if (folderSettled) {
            val onPhone = copiesDir.listFiles().orEmpty().map { it.name }.toSet()
            registry.keys.filter { it !in keep && it !in onPhone }.toList().forEach { registry.remove(it) }
        }
        rows.setMeta(mapOf(REGISTRY to json.encodeToString(registrySer, registry)))
        val needed = registry.values.toSet() + safetyKeyIds() + setOfNotNull(m[KEY_ID])
        keys.remove(keys.read().entries.map { it.keyId }.filter { it !in needed }.toSet())
    }

    // ------------------------------------------------------------------ safety copies

    private fun safetyKeyIds(): Set<String> = safetyDir.listFiles().orEmpty().mapNotNull {
        (BoxContainer.read(it.readBytes()) as? BoxContainer.Read.Ok)?.parts?.header?.keyId
    }.toSet()

    private suspend fun writeSafety(m: Map<String, String>, content: BoxContent, k: ByteArray, e: KeyFile.Entry) {
        val bytes = BoxContainer.build(content, k, B64.d(e.wrapR), env, e.boxId, e.keyId, m[RUN]?.toLongOrNull() ?: 0)
        val f = File(safetyDir, "safety-${clock()}${BoxContainer.EXT}")
        BoxFiles.writeAtomic(f, bytes)
        val back = (BoxContainer.read(f.readBytes()) as? BoxContainer.Read.Ok)?.let { BoxContainer.content(it.parts, k) }
        if (back == null || BoxContents.hash(back) != BoxContents.hash(content)) { f.delete(); error("BOX-E22") }
        safetyDir.listFiles().orEmpty().sortedByDescending { it.name }.drop(SAFETY_KEEP).forEach { it.delete() }
    }

    private fun reencryptSafety(oldK: ByteArray, n: NewKey) {
        safetyDir.listFiles().orEmpty().forEach { f ->
            runCatching {
                val p = (BoxContainer.read(f.readBytes()) as BoxContainer.Read.Ok).parts
                val k = keys.read().entry(p.header.keyId)?.let(::keyOf) ?: oldK
                val c = BoxContainer.content(p, k) ?: return@runCatching
                BoxFiles.writeAtomic(f, BoxContainer.build(c, n.k, n.wrapR, env, n.boxId, n.keyId, p.header.run))
            }
        }
    }

    /** The newest safety copy's content (for tests and the owner's "put back" path). */
    fun newestSafety(): BoxContent? = safetyDir.listFiles().orEmpty().maxByOrNull { it.name }?.let { f ->
        val p = (BoxContainer.read(f.readBytes()) as? BoxContainer.Read.Ok)?.parts ?: return null
        keys.read().entry(p.header.keyId)?.let(::keyOf)?.let { BoxContainer.content(p, it) }
    }

    /**
     * "Empty the private box": an encrypted safety copy first, then no records. Claims stay (a reward that was paid is never
     * paid again, rule 5), and so do the keys.
     */
    suspend fun empty(): BoxResult = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return BoxResult.fail("BOX-OFF")
        val e = keys.read().entry(m[KEY_ID]!!)!!
        val k = keyOf(e) ?: return BoxResult.fail("BOX-E20")
        runCatching { writeSafety(m, rows.content(), k, e) }.getOrElse { return BoxResult.fail("BOX-E10") }
        rows.replaceAll(BoxContent(claims = rows.content().claims), m)
        BoxResult.ok("The private box is empty. A safety copy of what was in it is kept on this phone.")
    }

    // ------------------------------------------------------------------ restore

    /** A container that was opened and checked, ready to be committed. Nothing on the phone has changed yet. */
    class Prepared internal constructor(val header: BoxContainer.Header, internal val parts: BoxContainer.Parts,
                                        internal val k: ByteArray, val content: BoxContent, val bytes: Int) {
        /** [prepareBest] skipped a copy made by a newer app version (the result says so). */
        var skippedNewer = false
    }

    sealed interface Prep {
        data class Ready(val prepared: Prepared) : Prep
        data class Failed(val result: BoxResult) : Prep
    }

    /**
     * Opens and checks a container ([typedCode] only when this phone doesn't have its key). Wrong environment, another box,
     * damaged or newer files and wrong codes are refused here, before anything changes.
     */
    suspend fun prepare(bytes: ByteArray, typedCode: String?): Prep = lock.withLock {
        fun fail(code: String) = Prep.Failed(BoxResult.fail(code))
        val parts = when (val r = BoxContainer.read(bytes)) {
            is BoxContainer.Read.Ok -> r.parts
            is BoxContainer.Read.Newer -> return fail("BOX-E31")
            is BoxContainer.Read.Damaged -> return fail("BOX-E30")
        }
        val h = parts.header
        if (h.env != env) return fail("BOX-E32")
        val m = rows.meta()
        if (isOn(m) && m[BOX_ID] != h.boxId) return fail("BOX-E33")
        val k = keys.read().entry(h.keyId)?.let(::keyOf) ?: run {
            if (typedCode == null) return fail("BOX-E34")
            val secret = (RecoveryCode.parse(typedCode) as? RecoveryCode.Parsed.Ok)?.secret ?: return fail("BOX-E35")
            BoxContainer.keyFromCode(parts, secret) ?: return fail("BOX-E36")
        }
        val content = BoxContainer.content(parts, k) ?: return fail("BOX-E37")
        if (BoxContents.problem(content) != null) return fail("BOX-E37")
        Prep.Ready(Prepared(h, parts, k, content, bytes.size))
    }

    @Serializable
    data class Intent(val expected: String, val keyId: String, val at: Long)

    /**
     * Commits a prepared restore: free space checked, an encrypted safety copy of the current box, the intent marker
     * (synced), the container's key added (only ever added), then ONE transaction that makes the records exactly the copy's
     * and the claims the union of both; then the result is checked against the expected hash and the marker removed.
     * The current key stays the phone's own when it has one (a restore never undoes a rotation); a new phone takes the copy's.
     */
    suspend fun commit(p: Prepared): BoxResult = lock.withLock {
        if (freeBytes() < p.bytes.toLong() * 4 + 1024 * 1024) return BoxResult.fail("BOX-E38")
        val m = rows.meta()
        val on = isOn(m)
        if (on && m[BOX_ID] != p.header.boxId) return BoxResult.fail("BOX-E33")
        val current = rows.content()
        val target = BoxContents.restored(current, p.content)
        val expected = BoxContents.hash(target)
        // The copy's key as this phone holds it: null = not here yet; a dead phone wrap (Keystore reset) is renewed below,
        // because opening the copy with the code just proved that key.
        val known = keys.read().entry(p.header.keyId)
        val renew = known != null && keyOf(known) == null
        // A renewed key must be the very key this phone recorded (same recovery part), checked before anything is written.
        if (renew && BoxCrypto.sha256Hex(p.parts.wrapR) != known!!.wrapRSha) return BoxResult.fail("BOX-E21")
        if (on) {
            val e = keys.read().entry(m[KEY_ID]!!)!!
            val k = keyOf(e) ?: p.k.takeIf { e.keyId == p.header.keyId }
            if (k == null) { if (current.records.isNotEmpty() || current.claims.isNotEmpty()) return BoxResult.fail("BOX-E20") }
            else runCatching { writeSafety(m, current, k, e) }.getOrElse { return BoxResult.fail("BOX-E10") }
        }
        checkpoint("restore-safety")
        BoxFiles.writeAtomic(intentFile, json.encodeToString(Intent.serializer(), Intent(expected, p.header.keyId, clock())).toByteArray())
        checkpoint("restore-intent")
        if (known == null) keys.add(KeyFile.Entry(p.header.boxId, p.header.keyId,
            B64.e(wrapper.wrap(p.k, localAad(p.header.boxId, p.header.keyId))), B64.e(p.parts.wrapR), BoxCrypto.sha256Hex(p.parts.wrapR), clock()))
        else if (renew) rewrapLocal(known, p.k)
        checkpoint("restore-keys")
        val name = BoxContainer.name(p.header.boxId, p.header.run)
        val newMeta = buildMap {
            put(BOX_ID, p.header.boxId)
            put(KEY_ID, if (on) m[KEY_ID]!! else p.header.keyId)
            put(RUN, maxOf(m[RUN]?.toLongOrNull() ?: 0, p.header.run).toString())
            put(REGISTRY, json.encodeToString(registrySer, registryOf(m) + (name to p.header.keyId)))
            if (!on) put(POINTER, json.encodeToString(BoxPointer.serializer(),
                BoxPointer(p.header.boxId, p.header.keyId, p.header.run, BoxCrypto.sha256Hex(p.parts.prefix + p.parts.sealed))))
        }
        rows.replaceAll(target, m + newMeta)
        checkpoint("restore-committed")
        if (BoxContents.hash(rows.content()) != expected) {
            rows.replaceAll(current, m)
            intentFile.delete()
            return BoxResult.fail("BOX-E39")
        }
        intentFile.delete()
        BoxResult.ok("Private box restored ✓ ${p.content.records.count { !it.deleted }} records from backup run ${p.header.run}, checked against the copy." +
            if (p.skippedNewer) " A newer copy made by a newer version of Hobbies was skipped: update the app to restore that one." else "")
    }

    /**
     * On start, before anything opens the box for use: an interrupted restore is settled. The one transaction either
     * happened (the box matches the expected hash: finished) or didn't (the box is exactly as before: nothing to undo).
     */
    suspend fun recoverOnStart(): BoxResult? = lock.withLock {
        if (!intentFile.exists()) return null
        val intent = runCatching { json.decodeFromString(Intent.serializer(), intentFile.readText()) }.getOrNull()
        val hash = runCatching { BoxContents.hash(rows.content()) }.getOrElse { return BoxResult.fail("BOX-E40") }
        intentFile.delete()
        if (intent != null && hash == intent.expected) BoxResult.ok("An interrupted private box restore was finished and checked.")
        else BoxResult.ok("An interrupted private box restore didn't happen; the box is as it was before.")
    }

    // ------------------------------------------------------------------ finding copies

    /** The bytes of the container [pointer] names, from the phone's copies or the folder, checked by SHA-256. */
    fun find(pointer: BoxPointer, folder: DocStore?, isTestApp: Boolean): ByteArray? {
        File(copiesDir, pointer.name).takeIf { it.isFile }?.readBytes()?.takeIf { BoxCrypto.sha256Hex(it) == pointer.sha256 }?.let { return it }
        val sub = runCatching { folder?.subfolder(folderName(isTestApp), create = false) }.getOrNull() ?: return null
        val docs = runCatching { sub.list() }.getOrDefault(emptyList()).filter { it.name == pointer.name || it.name.startsWith(pointer.name.removeSuffix(BoxContainer.EXT)) }
        for (d in docs) {
            val b = runCatching { sub.readBytes(d.id, BoxContainer.MAX_BYTES) }.getOrNull() ?: continue
            if (BoxCrypto.sha256Hex(b) == pointer.sha256) return b
        }
        return null
    }

    /** A file that could be restored: the run its name (or the pointer that named it) gives, and its bytes. */
    class Candidate(val run: Long, val bytes: ByteArray)

    /**
     * Every container that could be restored, each file once: the ones [pointers] name (the game backups kept on this phone),
     * the phone's copies and every copy in the folder. A damaged file still counts here; [prepareBest] skips it.
     */
    fun candidates(pointers: List<BoxPointer>, folder: DocStore?, isTestApp: Boolean): List<Candidate> {
        val found = mutableListOf<Candidate>()
        pointers.distinct().forEach { p -> find(p, folder, isTestApp)?.let { found += Candidate(p.run, it) } }
        copiesDir.listFiles().orEmpty().forEach { f -> BoxContainer.parseName(f.name)?.let { n -> runCatching { found += Candidate(n.second, f.readBytes()) } } }
        val sub = runCatching { folder?.subfolder(folderName(isTestApp), create = false) }.getOrNull()
        if (sub != null) runCatching { sub.list() }.getOrDefault(emptyList()).forEach { d ->
            val n = BoxContainer.parseName(d.name) ?: return@forEach
            runCatching { sub.readBytes(d.id, BoxContainer.MAX_BYTES) }.getOrNull()?.let { found += Candidate(n.second, it) }
        }
        // The same bytes under two names count once per run, so a renamed duplicate can't hide the correctly named file.
        return found.sortedByDescending { it.run }.distinctBy { it.run to BoxCrypto.sha256Hex(it.bytes) }
    }

    /**
     * "Restore private box". Copies are grouped by the box their label names: this phone's own box first, then the boxes
     * the local game backups point to ([preferBoxes], newest first), then the others by their newest run. Inside a box the
     * newest copy is tried first (by the run in its label; a file whose name says another run is skipped, so a renamed old
     * copy never wins); damaged and other-app copies are skipped. A missing or wrong code moves on to the next box (another
     * box's copies never block this one) but never to an older copy of the same box; a typing mistake stops at once.
     * A copy made by a newer app version is skipped, and the result says so.
     */
    suspend fun prepareBest(candidates: List<Candidate>, typedCode: String?, preferBoxes: List<String> = emptyList()): Prep {
        fun fail(code: String) = Prep.Failed(BoxResult.fail(code))
        val own = rows.meta()[BOX_ID]
        var newer = false
        var damage: Prep.Failed? = null
        var codeFail: Prep.Failed? = null
        val readable = mutableListOf<Pair<BoxContainer.Header, ByteArray>>()
        for (c in candidates) when (val r = BoxContainer.read(c.bytes)) {
            is BoxContainer.Read.Ok -> if (r.parts.header.run == c.run) readable += r.parts.header to c.bytes else damage = damage ?: fail("BOX-E30")
            is BoxContainer.Read.Newer -> newer = true
            is BoxContainer.Read.Damaged -> damage = damage ?: fail("BOX-E30")
        }
        val byBox = readable.groupBy { it.first.boxId }
        val order = byBox.keys.sortedWith(compareBy<String>({ it != own }, { preferBoxes.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } },
            { -byBox.getValue(it).maxOf { h -> h.first.run } }))
        for (box in order) {
            for ((_, b) in byBox.getValue(box).sortedByDescending { it.first.run }) {
                when (val r = prepare(b, typedCode)) {
                    is Prep.Ready -> { r.prepared.skippedNewer = newer; return r }
                    is Prep.Failed -> when (r.result.code) {
                        "BOX-E35" -> return r
                        "BOX-E34", "BOX-E36" -> { codeFail = codeFail ?: r; break }
                        else -> damage = damage ?: r
                    }
                }
            }
        }
        return codeFail ?: (if (newer) fail("BOX-E31") else null) ?: damage ?: fail("BOX-E41")
    }
}

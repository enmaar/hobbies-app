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
    /**
     * P4-15: one transaction that puts [records] (replacing by id) and adds [claims] (an existing event id is never
     * replaced). Both happen or neither does.
     */
    suspend fun apply(records: List<PrivateRecord>, claims: List<PrivateClaim>)
}

/** P4-15: what one private change writes (records replace by id; claims are only ever added). */
data class BoxChange(val records: List<PrivateRecord> = emptyList(), val claims: List<PrivateClaim> = emptyList()) {
    val isEmpty get() = records.isEmpty() && claims.isEmpty()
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
        "BOX-E30" -> "That private box copy can't be read: it is damaged, cut off or doesn't match its file name. If you have had more than one private box, it may also belong to another box. Nothing was changed."
        "BOX-E31" -> "The private box copy that would fit was made by a newer version of Hobbies. Update the app first, then try again. Nothing was changed."
        "BOX-E32" -> "That private box copy belongs to the other app (Hobbies and Hobbies Test never share one). Nothing was changed."
        "BOX-E33" -> "That copy belongs to a different private box than the one on this phone (an older box, or one made on another phone). Nothing was changed."
        "BOX-E34" -> "This phone doesn't have the key for that copy. Type your recovery code."
        "BOX-E35" -> "That code has a typing mistake (the last group doesn't match). Check it and try again."
        "BOX-E36" -> "This code doesn't open this box. Nothing was changed."
        "BOX-E37" -> "That private box copy is damaged. Nothing was changed."
        "BOX-E38" -> "There isn't enough free space to restore the private box. Nothing was changed."
        "BOX-E39" -> "The restored private box didn't match its copy, so the box was put back as it was."
        "BOX-E40" -> "An interrupted private box restore couldn't be checked. Private box changes are paused; restore the private box again (a safety copy is kept)."
        "BOX-E41" -> "No private box copy was found."
        "BOX-E44" -> "The newest private box copy needs a different recovery code. Your code only opens an older copy. Nothing was changed."
        "BOX-E43" -> "That private record isn't valid. Nothing was saved."
        "BOX-E45" -> "The private box is full. Nothing was saved. Delete old private data first."
        "BOX-E46" -> "The private box was just restored or emptied, so that tap wasn't saved. Look again and tap once more."
        "BOX-E47" -> "Your code opens a different private box than the one your newest backups point to. Nothing was changed. Choose \"Restore the older copy\" only if that other box is the one you want."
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
    /**
     * P4-17c (D168): key ages on. false only in unit tests, to behave exactly like a build before P4-17c (no key age written,
     * learnt or used), so every earlier test keeps an "old copies (age 0)" version.
     */
    private val keyAges: Boolean = true,
) {
    val lock = Mutex()
    val keys = KeyStoreFile(File(root, "key.json"))
    val copiesDir get() = File(root, "copies")
    val safetyDir get() = File(root, "safety")
    val intentFile get() = File(root, "restore.intent")
    val rotationFile get() = File(root, "rotation.intent")

    /** Closeout F04: an interrupted restore that start-up couldn't settle pauses every private write until a restore. */
    private fun blocked() = intentFile.exists()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val names = ListSerializer(String.serializer())
    private val registrySer = MapSerializer(String.serializer(), String.serializer())

    companion object {
        /**
         * ChatGPT P4-SAFE F03: the box the newest game backup points to, by the backups' own creation times (runs of
         * different boxes are never compared). [backups] = (createdAt, pointer or null) of every readable, checked backup.
         * Null when no backup carries a pointer, or the newest ones point to different boxes.
         */
        fun newestBox(backups: List<Pair<Long, BoxPointer?>>): String? {
            val withPointer = backups.filter { it.second != null }
            val top = withPointer.maxOfOrNull { it.first } ?: return null
            return withPointer.filter { it.first == top }.map { it.second!!.boxId }.distinct().singleOrNull()
        }
        const val BOX_ID = "boxId"; const val KEY_ID = "keyId"; const val RUN = "run"; const val POINTER = "pointer"
        const val LOG = "pointerLog"; const val REGISTRY = "registry"; const val COPY_ERROR = "copyError"
        /** "1" once a copy went to a backup folder: from then on a missing folder never counts as "nothing left there". */
        const val FOLDER_USED = "folderUsed"
        /** A plain notice for the owner from start-up recovery (shown on the private box page). */
        const val NOTICE = "notice"
        /** P4-15: goes up with every restore commit and every "empty": a change decided before one of those is refused. */
        const val GEN = "gen"
        /** P4-15 closeout F03: the key of a newer copy the owner skipped with "Restore the older copy" (empty: none). */
        const val PENDING_KEY = "pendingKey"
        /** Closeout F03 (verification N1/N2): keys this phone used as its current key and then left (comma-separated). */
        const val RETIRED_KEYS = "retiredKeys"
        /**
         * P4-17c (D168): the highest key generation this phone has seen for its box (from its own setup and rotations, also
         * rolled-back ones, and from the label of every copy a restore opens: ChatGPT closeout F01). Never goes down, so one phone never hands out the
         * same generation twice. Not the unrelated [GEN] counter.
         */
        const val MAX_KEY_GEN = "maxKeyGenSeen"
        /** P4-17c: key ages above this are ignored (a real box makes a handful of codes in its life). */
        const val MAX_SANE_KEY_GEN = 1L shl 31
        const val LOG_KEEP = 40
        const val PHONE_COPIES_KEEP = 3
        const val SAFETY_KEEP = 3
        fun folderName(isTestApp: Boolean) = if (isTestApp) "hobbies-TEST-private" else "hobbies-private"
        fun localAad(boxId: String, keyId: String) = "HBOX-L|$boxId|$keyId".toByteArray()
    }

    // ------------------------------------------------------------------ state

    data class Status(val on: Boolean, val boxId: String?, val keyId: String?, val records: Int, val claims: Int,
                      val run: Long, val keyReadable: Boolean, val oldKeys: Int, val copyError: String?, val pointer: BoxPointer?,
                      val blocked: Boolean = false, val notice: String? = null,
                      /** P4-17c: the current key's generation (0 = unknown) and the highest generation seen. */
                      val keyGen: Long = 0, val maxKeyGen: Long = 0)

    suspend fun status(): Status = lock.withLock {
        val m = rows.meta()
        val c = rows.content()
        val on = isOn(m)
        Status(on, m[BOX_ID], m[KEY_ID], c.records.count { !it.deleted }, c.claims.size, m[RUN]?.toLongOrNull() ?: 0,
            on && currentK(m) != null, keys.read().entries.count { it.keyId != m[KEY_ID] }, m[COPY_ERROR]?.takeIf { it.isNotBlank() }, pointerOf(m), blocked(),
            m[NOTICE]?.takeIf { it.isNotBlank() }, m[KEY_ID]?.let { keys.read().entry(it) }?.keyGen ?: 0, maxGenOf(m))
    }

    /** SHA-256 of the box's records and claims (tests and the Hobbies Test hooks compare it). */
    suspend fun contentHash(): String = lock.withLock { BoxContents.hash(rows.content()) }

    private fun isOn(m: Map<String, String>) = m[BOX_ID] != null && m[KEY_ID] != null && keys.read().entry(m[KEY_ID]!!) != null
    private fun pointerOf(m: Map<String, String>) = m[POINTER]?.let { runCatching { json.decodeFromString(BoxPointer.serializer(), it) }.getOrNull() }
    private fun logOf(m: Map<String, String>) = m[LOG]?.let { runCatching { json.decodeFromString(names, it) }.getOrNull() }.orEmpty()
    private fun registryOf(m: Map<String, String>) = m[REGISTRY]?.let { runCatching { json.decodeFromString(registrySer, it) }.getOrNull() }.orEmpty()

    private fun keyOf(e: KeyFile.Entry): ByteArray? =
        runCatching { wrapper.unwrap(B64.d(e.local), localAad(e.boxId, e.keyId)) }.getOrNull()?.takeIf { it.size == BoxCrypto.KEY_BYTES }

    // ------------------------------------------------------------------ key ages (P4-17c, D168)

    /**
     * A generation as this build uses it: 0 (unknown) when key ages are off or the value is outside 1..[MAX_SANE_KEY_GEN].
     * Copy labels are read before anything is decrypted, so a planted file could carry any number; such an age is ignored
     * (the copy itself still restores), and the counter can never overflow or go down (review A F1).
     */
    private fun ageOf(g: Long) = if (keyAges && g in 1..MAX_SANE_KEY_GEN) g else 0L
    private fun maxGenOf(m: Map<String, String>) = ageOf(m[MAX_KEY_GEN]?.toLongOrNull() ?: 0L)

    /**
     * The generation a new recovery code gets: one more than anything this phone has seen (verified) or handed out for its box.
     * ChatGPT closeout F01: once the ages are used up the new code gets NO age (0, the earlier rules), never a repeated one.
     */
    private fun nextKeyGen(m: Map<String, String>): Long {
        if (!keyAges) return 0L
        val top = maxOf(maxGenOf(m), keys.read().entries.filter { it.boxId == m[BOX_ID] }.maxOfOrNull { ageOf(it.keyGen) } ?: 0L)
        return if (top >= MAX_SANE_KEY_GEN) 0L else top + 1
    }

    private fun currentK(m: Map<String, String>): ByteArray? = m[KEY_ID]?.let { keys.read().entry(it) }?.let(::keyOf)

    // ------------------------------------------------------------------ setup and rotation

    /** A new key and code, not saved yet: the owner sees [groups] once and types two of them back ([finishSetup]). */
    class NewKey internal constructor(val boxId: String, val keyId: String, internal val k: ByteArray, internal val secret: ByteArray, internal val wrapR: ByteArray) {
        /** P4-17c: the generation it gets when it is saved (set by [finishSetup] / [finishRotation]). */
        var keyGen: Long = 0; internal set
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
        // Closeout F05: at least two of the eight code groups (the check group never counts).
        if (typed.size < 2 || typed.keys.any { it !in 0 until 8 }) return false
        val g = n.groups
        if (typed.any { (i, s) -> i !in g.indices || g[i] != s.trim().uppercase() }) return false
        val r = RecoveryCode.recoveryKey(n.secret, n.boxId)
        return BoxCrypto.open(r, BoxContainer.wrapAad(n.boxId, n.keyId, env), n.wrapR)?.contentEquals(n.k) == true
    }

    private fun entryFor(n: NewKey) = KeyFile.Entry(n.boxId, n.keyId, B64.e(wrapper.wrap(n.k, localAad(n.boxId, n.keyId))),
        B64.e(n.wrapR), BoxCrypto.sha256Hex(n.wrapR), clock(), n.keyGen)

    /**
     * [earlierCopy]: a backup on this phone or the backup folder already has a private box copy. Then a new box is only made
     * when the owner chose "Start a new box anyway" ([startNewAnyway]); the normal way is to restore the earlier box first.
     */
    suspend fun finishSetup(n: NewKey, typed: Map<Int, String>, earlierCopy: Boolean = false, startNewAnyway: Boolean = false): BoxResult = lock.withLock {
        val m = rows.meta()
        if (isOn(m)) return BoxResult.fail("BOX-ON")
        if (earlierCopy && !startNewAnyway) return BoxResult.fail("BOX-E42")
        if (!confirms(n, typed)) return BoxResult.fail("BOX-E01")
        // P4-17c: a new box starts at generation 1 (key ages are per box).
        n.keyGen = if (keyAges) 1L else 0L
        keys.add(entryFor(n))
        rows.setMeta(mapOf(BOX_ID to n.boxId, KEY_ID to n.keyId, RUN to (m[RUN] ?: "0"), PENDING_KEY to "") +
            (if (keyAges) mapOf(MAX_KEY_GEN to "1") else emptyMap()))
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
        if (blocked()) return BoxResult.fail("BOX-E40")
        val oldK = currentK(m) ?: return BoxResult.fail("BOX-E20")
        // P4-17c: the new code's generation is handed out (and remembered) before anything else, so a rotation that is later
        // rolled back still used it up and the next one never repeats it.
        n.keyGen = nextKeyGen(m)
        if (keyAges) rows.setMeta(mapOf(MAX_KEY_GEN to maxOf(maxGenOf(m), n.keyGen).toString()))
        // Closeout F03: the rotation is committed only when the new key becomes current. Until then a marker says which key
        // is new; an interrupted rotation is rolled back at start-up (the old code stays the one that opens the box).
        BoxFiles.writeAtomic(rotationFile, json.encodeToString(Rotation.serializer(), Rotation(n.keyId, m[KEY_ID]!!, clock())).toByteArray())
        keys.add(entryFor(n))
        checkpoint("rotate-key-added")
        val written = writeOne(m, n.keyId, n.k, n.wrapR, folder, isTestApp, requireFolder = true, keyGen = n.keyGen)
        if (!written.ok) { rollbackRotation(n.keyId); return written.result }
        // The new copy must open with the code the owner just saw (not only with the phone's key).
        val back = BoxContainer.read(written.bytes!!) as? BoxContainer.Read.Ok
        if (back == null || BoxContainer.keyFromCode(back.parts, n.secret)?.contentEquals(n.k) != true) { rollbackRotation(n.keyId); return BoxResult.fail("BOX-E22") }
        checkpoint("rotate-copy-written")
        rows.setMeta(mapOf(KEY_ID to n.keyId, NOTICE to "", PENDING_KEY to "", RETIRED_KEYS to (retiredOf(m) + m[KEY_ID]!!).joinToString(",")) + written.meta)
        checkpoint("rotate-activated")
        reencryptSafety(oldK, n.k, n.wrapR, n.boxId, n.keyId, n.keyGen)
        rotationFile.delete()
        BoxResult.ok("New recovery code saved. Older private box copies still need your old code until they are cleaned up.")
    }

    @Serializable
    data class Rotation(val newKeyId: String, val oldKeyId: String, val at: Long)

    /**
     * An unfinished rotation goes back: the new key's phone copies and key entry go; the old key stays. The names of those
     * copies stay registered, so the next pruning also removes the folder copy the rotation may have written (it is in no
     * kept backup's root, because the new key never became current).
     */
    private suspend fun rollbackRotation(newKeyId: String) {
        val made = copiesDir.listFiles().orEmpty().filter { f ->
            (runCatching { BoxContainer.read(f.readBytes()) }.getOrNull() as? BoxContainer.Read.Ok)?.parts?.header?.keyId == newKeyId
        }
        val registry = registryOf(rows.meta()) + made.associate { it.name to newKeyId }
        rows.setMeta(mapOf(REGISTRY to json.encodeToString(registrySer, registry)))
        made.forEach { it.delete() }
        keys.remove(setOf(newKeyId))
        rotationFile.delete()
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
        if (blocked()) return BoxResult.fail("BOX-E40")
        if (BoxContents.recordProblem(r) != null) return BoxResult.fail("BOX-E43")
        if (tooBig(rows.content(), BoxChange(listOf(r)))) return BoxResult.fail("BOX-E45")
        rows.putRecord(r); BoxResult.ok("saved")
    }

    /** P4-15 (activation precondition 5): the box's total size after [ch] would pass [BoxContents.MAX_TOTAL]. */
    private fun tooBig(c: BoxContent, ch: BoxChange): Boolean {
        val ids = ch.records.map { it.id }.toSet()
        val have = c.claims.map { it.eventId }.toSet()
        val after = BoxContent(c.records.filter { it.id !in ids } + ch.records, c.claims + ch.claims.filter { it.eventId !in have })
        return BoxContents.encode(after).size > BoxContents.MAX_TOTAL
    }

    /** P4-15: what the habit screens read: the box's records and claims and its generation ([GEN]). */
    data class Snapshot(val content: BoxContent, val gen: Long)

    /** P4-15: the box as it is now, or null when it is off. */
    suspend fun read(): Snapshot? = lock.withLock {
        val m = rows.meta()
        if (isOn(m)) Snapshot(rows.content(), genOf(m)) else null
    }

    private fun genOf(m: Map<String, String>) = m[GEN]?.toLongOrNull() ?: 0L
    private fun retiredOf(m: Map<String, String>): Set<String> = m[RETIRED_KEYS].orEmpty().split(',').filter { it.isNotBlank() }.toSet()
    private fun nextGen(m: Map<String, String>) = GEN to (genOf(m) + 1).toString()

    /**
     * P4-15: one private change decided and written under the box lock. [decide] sees the box exactly as it is and returns
     * what to write, or null for "nothing to do". [expectGen]: the generation the screen read ([read]); null = don't check.
     * Every record and claim is checked first (BOX-E43), the total size too (BOX-E45); then ONE transaction writes them.
     */
    suspend fun change(expectGen: Long?, claimOk: (String) -> Boolean = { true }, decide: (BoxContent) -> BoxChange?): BoxResult =
        changeLocked(expectGen, false, claimOk, decide)

    /**
     * P4-15 closeout F02: like [change], but an encrypted safety copy of the box exactly as [decide] sees it is written first
     * and the generation moves on, all under ONE hold of the lock (used by "Delete prayer data"): nothing can land between
     * the copy and the change, and actions decided before it are refused afterwards (BOX-E46).
     */
    suspend fun changeWithSafetyCopy(expectGen: Long?, claimOk: (String) -> Boolean = { true }, decide: (BoxContent) -> BoxChange?): BoxResult =
        changeLocked(expectGen, true, claimOk, decide)

    /**
     * [claimOk] (P4 safety closeout, ChatGPT F06): the caller's id grammar, checked at write time for every new claim; a
     * claim it refuses fails the whole change with BOX-E43 and nothing is written (the box itself knows no habit grammar).
     */
    private suspend fun changeLocked(expectGen: Long?, safety: Boolean, claimOk: (String) -> Boolean, decide: (BoxContent) -> BoxChange?): BoxResult = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return BoxResult.fail("BOX-OFF")
        if (blocked()) return BoxResult.fail("BOX-E40")
        // A tap that started before a restore or an "empty" committed is dropped (like P4-14b's MarkGuard).
        if (expectGen != null && expectGen != genOf(m)) return BoxResult.fail("BOX-E46")
        val current = rows.content()
        val ch = decide(current) ?: return BoxResult.ok("nothing to change")
        if (ch.isEmpty) return BoxResult.ok("nothing to change")
        if (ch.records.any { BoxContents.recordProblem(it) != null } || ch.claims.any { BoxContents.claimProblem(it) != null || !claimOk(it.eventId) }) return BoxResult.fail("BOX-E43")
        if (ch.records.map { it.id }.toSet().size != ch.records.size || ch.claims.map { it.eventId }.toSet().size != ch.claims.size) return BoxResult.fail("BOX-E43")
        if (tooBig(current, ch)) return BoxResult.fail("BOX-E45")
        if (safety) {
            val e = keys.read().entry(m[KEY_ID]!!)!!
            val k = keyOf(e) ?: return BoxResult.fail("BOX-E20")
            runCatching { writeSafety(m, current, k, e) }.getOrElse { return BoxResult.fail("BOX-E10") }
        }
        runCatching { rows.apply(ch.records, ch.claims) }.getOrElse { return BoxResult.fail("BOX-E10") }
        if (safety) rows.setMeta(mapOf(nextGen(m)))
        BoxResult.ok("saved")
    }

    suspend fun addClaim(c: PrivateClaim): Boolean = lock.withLock {
        isOn(rows.meta()) && !blocked() && BoxContents.claimProblem(c) == null &&
            !tooBig(rows.content(), BoxChange(claims = listOf(c))) && rows.addClaim(c)
    }

    // ------------------------------------------------------------------ copies (every backup run)

    private class Written(val ok: Boolean, val result: BoxResult, val bytes: ByteArray? = null, val meta: Map<String, String> = emptyMap())

    /**
     * One container under [keyId]: the run counter goes up first (it counts backup runs, not changes), then the phone copy
     * is written, synced, read back and opened; then the folder copy (a new document, read back by its id, compared byte for
     * byte). Returns the meta to set (registry, pointer) without setting it.
     */
    private suspend fun writeOne(m: Map<String, String>, keyId: String, k: ByteArray, wrapR: ByteArray, folder: DocStore?, isTestApp: Boolean, requireFolder: Boolean, keyGen: Long): Written {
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
        val bytes = BoxContainer.build(content, k, wrapR, env, boxId, keyId, run, ageOf(keyGen))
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
        return Written(true, BoxResult.ok("copied"), bytes, meta + (POINTER to json.encodeToString(BoxPointer.serializer(), pointer)) +
            (if (folder != null) mapOf(FOLDER_USED to "1") else emptyMap()))
    }

    /**
     * Every backup run (P4-12b): an encrypted copy of the box on the phone and in the backup folder. The pointer the next
     * game backup carries moves to the new copy only when every place it went to checked out; otherwise the previous verified
     * pointer stays (or none) and [Status.copyError] says what failed. Never fails the game backup.
     */
    suspend fun writeCopies(folder: DocStore?, isTestApp: Boolean): BoxResult = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return BoxResult.fail("BOX-OFF")
        if (blocked()) return failCopy("BOX-E40")
        val e = keys.read().entry(m[KEY_ID]!!)!!
        val k = keyOf(e) ?: return failCopy("BOX-E20")
        val wrapR = B64.d(e.wrapR)
        if (BoxCrypto.sha256Hex(wrapR) != e.wrapRSha) return failCopy("BOX-E21")
        val w = writeOne(m, e.keyId, k, wrapR, folder, isTestApp, requireFolder = false, keyGen = e.keyGen)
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
     * Removes copies nobody needs any more. Kept: every container a recorded pointer names (the last [LOG_KEEP] distinct
     * ones), every one a game backup kept on this phone ([localNames]) or in the backup folder ([externalRoots]) names, the
     * current pointer, the newest under the current key, and the newest [PHONE_COPIES_KEEP] on the phone. When the folder's
     * game backups couldn't all be read ([externalRoots] null), nothing is removed (closeout F02). Folder copies only when
     * the folder's listing is complete, and only files this box registered. A registry entry (and so its key) goes only
     * when its file is gone from the phone and is known to be gone from the folder: a failed or uncertain delete keeps it.
     */
    suspend fun prune(folder: DocStore?, localNames: Set<String>, isTestApp: Boolean, externalRoots: Set<String>? = emptySet()) = lock.withLock {
        val m = rows.meta()
        if (!isOn(m) || blocked() || externalRoots == null) return
        val registry = registryOf(m).toMutableMap()
        // The newest copy under the CURRENT key always stays. Older keys' copies stay only while a kept backup names them
        // (otherwise an old key could never go, and a leaked old code would keep opening something).
        val newestCurrent = registry.entries.filter { it.value == m[KEY_ID] }.maxByOrNull { BoxContainer.parseName(it.key)?.second ?: -1 }?.key
        val keep = logOf(m).toSet() + localNames + externalRoots + listOfNotNull(pointerOf(m)?.name, newestCurrent)
        val phone = copiesDir.listFiles().orEmpty().filter { BoxContainer.parseName(it.name) != null }
            .sortedByDescending { BoxContainer.parseName(it.name)!!.second }
        val phoneKeep = phone.take(PHONE_COPIES_KEEP).map { it.name }.toSet()
        phone.filter { it.name in registry && it.name !in keep && it.name !in phoneKeep }.forEach { it.delete() }
        // Names known to be absent from the folder (null: the folder's state isn't known, so nothing is assumed gone).
        // No folder and none ever used: nothing can be there. A missing subfolder counts only when the folder's own listing
        // is complete (a listing still loading can hide it).
        var goneFromFolder: (String) -> Boolean = if (folder == null && m[FOLDER_USED] != "1") { _ -> true } else { _ -> false }
        if (folder != null) runCatching {
            val sub = folder.subfolder(folderName(isTestApp), create = false)
            if (sub == null) { if (folder.listComplete() != null) goneFromFolder = { true } }
            else {
                val docs = sub.listComplete()
                if (docs != null) {
                    val stillThere = docs.filter { it.name in registry }.filter { d ->
                        d.name in keep || runCatching { sub.delete(d.id) }.isFailure
                    }.map { it.name }.toSet()
                    goneFromFolder = { it !in stillThere }
                }
            }
        }
        val onPhone = copiesDir.listFiles().orEmpty().map { it.name }.toSet()
        registry.keys.filter { it !in keep && it !in onPhone && goneFromFolder(it) }.toList().forEach { registry.remove(it) }
        rows.setMeta(mapOf(REGISTRY to json.encodeToString(registrySer, registry)))
        val needed = registry.values.toSet() + safetyKeyIds() + setOfNotNull(m[KEY_ID])
        keys.remove(keys.read().entries.map { it.keyId }.filter { it !in needed }.toSet())
    }

    // ------------------------------------------------------------------ safety copies

    private fun safetyKeyIds(): Set<String> = safetyDir.listFiles().orEmpty().mapNotNull {
        (BoxContainer.read(it.readBytes()) as? BoxContainer.Read.Ok)?.parts?.header?.keyId
    }.toSet()

    private suspend fun writeSafety(m: Map<String, String>, content: BoxContent, k: ByteArray, e: KeyFile.Entry) {
        val bytes = BoxContainer.build(content, k, B64.d(e.wrapR), env, e.boxId, e.keyId, m[RUN]?.toLongOrNull() ?: 0, ageOf(e.keyGen))
        val f = File(safetyDir, "safety-${clock()}${BoxContainer.EXT}")
        BoxFiles.writeAtomic(f, bytes)
        val back = (BoxContainer.read(f.readBytes()) as? BoxContainer.Read.Ok)?.let { BoxContainer.content(it.parts, k) }
        if (back == null || BoxContents.hash(back) != BoxContents.hash(content)) { f.delete(); error("BOX-E22") }
        safetyDir.listFiles().orEmpty().sortedByDescending { it.name }.drop(SAFETY_KEEP).forEach { it.delete() }
    }

    private fun reencryptSafety(oldK: ByteArray?, newK: ByteArray, wrapR: ByteArray, boxId: String, keyId: String, keyGen: Long) {
        safetyDir.listFiles().orEmpty().forEach { f ->
            runCatching {
                val p = (BoxContainer.read(f.readBytes()) as BoxContainer.Read.Ok).parts
                if (p.header.keyId == keyId) return@runCatching
                val k = keys.read().entry(p.header.keyId)?.let(::keyOf) ?: oldK ?: return@runCatching
                val c = BoxContainer.content(p, k) ?: return@runCatching
                BoxFiles.writeAtomic(f, BoxContainer.build(c, newK, wrapR, env, boxId, keyId, p.header.run, ageOf(keyGen)))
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
    /**
     * P4-15 (P4-12b closeout): a plain notice for the owner (start-up recovery results, a rolled-back new code), shown in
     * the real app's private box card until the owner dismisses it ([text] = null). [onlyIfEmpty]: keep an existing one.
     */
    suspend fun setNotice(text: String?, onlyIfEmpty: Boolean = false) = lock.withLock {
        val m = rows.meta()
        if (onlyIfEmpty && !m[NOTICE].isNullOrBlank()) return@withLock
        if (m.isNotEmpty()) rows.setMeta(mapOf(NOTICE to (text ?: "")))
    }

    /** P4-15: an encrypted safety copy of the box as it is now (before "Delete prayer data" and similar). */
    suspend fun safetyCopy(): BoxResult = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return BoxResult.fail("BOX-OFF")
        if (blocked()) return BoxResult.fail("BOX-E40")
        val e = keys.read().entry(m[KEY_ID]!!)!!
        val k = keyOf(e) ?: return BoxResult.fail("BOX-E20")
        runCatching { writeSafety(m, rows.content(), k, e) }.getOrElse { return BoxResult.fail("BOX-E10") }
        BoxResult.ok("safety copy kept")
    }

    suspend fun empty(): BoxResult = lock.withLock {
        val m = rows.meta()
        if (!isOn(m)) return BoxResult.fail("BOX-OFF")
        if (blocked()) return BoxResult.fail("BOX-E40")
        val e = keys.read().entry(m[KEY_ID]!!)!!
        val k = keyOf(e) ?: return BoxResult.fail("BOX-E20")
        runCatching { writeSafety(m, rows.content(), k, e) }.getOrElse { return BoxResult.fail("BOX-E10") }
        rows.replaceAll(BoxContent(claims = rows.content().claims), m + nextGen(m))
        BoxResult.ok("The private box is empty. A safety copy of what was in it is kept on this phone.")
    }

    // ------------------------------------------------------------------ restore

    /** A container that was opened and checked, ready to be committed. Nothing on the phone has changed yet. */
    class Prepared internal constructor(val header: BoxContainer.Header, internal val parts: BoxContainer.Parts,
                                        internal val k: ByteArray, val content: BoxContent, val bytes: Int) {
        /** [prepareBest] skipped a copy made by a newer app version (the result says so). */
        var skippedNewer = false
        /** [prepareBest] restored an older copy because the newest one (this run) needs another recovery code. */
        var newerNeedsOtherCode: Long? = null
        /** The key of that newer copy (closeout F03: remembered as the pending key). */
        var newerKeyId: String? = null
        /** Closeout F03: the pending key, opened with the typed code from a copy under it, to make current at commit. */
        internal var adopt: Adopt? = null
        /** The earliest backup run seen for each key of this box (a key's first copy comes after every copy of the keys before it). */
        internal var keyFirstRun: Map<String, Long> = emptyMap()
        /** P4-17c: the generation each key of this box carries in its copies' headers (only keys with one). */
        internal var keyGens: Map<String, Long> = emptyMap()
    }

    internal class Adopt(val boxId: String, val keyId: String, val k: ByteArray, val wrapR: ByteArray, val keyGen: Long = 0)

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
    data class Intent(val expected: String, val keyId: String, val at: Long, val before: String = "")

    /**
     * Commits a prepared restore: free space checked, an encrypted safety copy of the current box, the intent marker
     * (synced), the container's key added (only ever added), then ONE transaction that makes the records exactly the copy's
     * and the claims the union of both; then the result is checked against the expected hash and the marker removed.
     * The current key stays the phone's own when it has one (a restore never undoes a rotation); a new phone takes the copy's,
     * and so does a phone restoring a newer copy under a key it only got later (P4-15, see `switchKey`).
     */
    suspend fun commit(p: Prepared): BoxResult = lock.withLock {
        if (freeBytes() < p.bytes.toLong() * 4 + 1024 * 1024) return BoxResult.fail("BOX-E38")
        val m = rows.meta()
        val on = isOn(m)
        if (on && m[BOX_ID] != p.header.boxId) return BoxResult.fail("BOX-E33")
        val current = rows.content()
        val target = BoxContents.restored(current, p.content)
        // Closeout F04: the result (the copy's records + the union of claims) must stay within the total limit, like every
        // write; otherwise nothing changes (claims are never dropped to make room).
        if (BoxContents.encode(target).size > BoxContents.MAX_TOTAL) return BoxResult(false, "BOX-E45",
            "This copy together with the rewards already on this phone is too big for the private box. Nothing was changed.")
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
        BoxFiles.writeAtomic(intentFile, json.encodeToString(Intent.serializer(), Intent(expected, p.header.keyId, clock(), BoxContents.hash(current))).toByteArray())
        checkpoint("restore-intent")
        // P4-17c (D168): key ages. The copy's key keeps the generation this phone already learnt for it (fixed once learnt);
        // otherwise the header's. A header that disagrees with a learnt generation never moves the key (the data still restores).
        val hdrGen = ageOf(p.header.keyGen)
        val knownGen = ageOf(known?.keyGen ?: 0)
        val copyGen = if (knownGen > 0) knownGen else hdrGen
        val genConflict = knownGen > 0 && hdrGen > 0 && knownGen != hdrGen
        if (known == null) keys.add(KeyFile.Entry(p.header.boxId, p.header.keyId,
            B64.e(wrapper.wrap(p.k, localAad(p.header.boxId, p.header.keyId))), B64.e(p.parts.wrapR), BoxCrypto.sha256Hex(p.parts.wrapR), clock(), hdrGen))
        else if (renew) rewrapLocal(known, p.k)
        if (known != null && knownGen == 0L && hdrGen > 0) keys.learnGen(p.header.keyId, hdrGen)
        // ChatGPT closeout F02: the current key's age is read only AFTER the verified copy above taught it (the copy may be
        // under the current key), so switching and adopting both compare against the authenticated age.
        val curGen = if (on) ageOf(keys.read().entry(m[KEY_ID]!!)?.keyGen ?: 0) else 0L
        val retired = if (on) retiredOf(m) else emptySet()
        val pending = m[PENDING_KEY]?.takeIf { it.isNotBlank() && on && it !in retired }
        // P4-17c: the same age rules as for switching: a learnt age is fixed (a disagreeing label never adopts), and with both
        // ages known the pending key is adopted only when it is the newer code. An unknown age keeps the earlier rule.
        val adoptKnown = p.adopt?.let { a -> ageOf(keys.read().entry(a.keyId)?.keyGen ?: 0) } ?: 0L
        val adoptHdr = ageOf(p.adopt?.keyGen ?: 0)
        val adoptGen = if (adoptKnown > 0) adoptKnown else adoptHdr
        val adoptConflict = adoptKnown > 0 && adoptHdr > 0 && adoptKnown != adoptHdr
        val adopt = p.adopt?.takeIf { it.keyId == pending && it.boxId == p.header.boxId && it.keyId != p.header.keyId && !rotationFile.exists() &&
            !adoptConflict && (curGen == 0L || adoptGen == 0L || adoptGen > curGen) }
        if (adopt != null && keys.read().entry(adopt.keyId) == null) keys.add(KeyFile.Entry(adopt.boxId, adopt.keyId,
            B64.e(wrapper.wrap(adopt.k, localAad(adopt.boxId, adopt.keyId))), B64.e(adopt.wrapR), BoxCrypto.sha256Hex(adopt.wrapR), clock(), adoptGen))
        else if (adopt != null && adoptGen > 0) keys.learnGen(adopt.keyId, adoptGen)
        checkpoint("restore-keys")
        val name = BoxContainer.name(p.header.boxId, p.header.run)
        // P4-15 activation precondition (P4-12b closeout verifier A L4): the phone's current key stays its own, EXCEPT when
        // the copy is newer than anything this phone made (its run is higher) under a key this phone got later than its
        // current one (or only now). Then the copy's key becomes current, so restoring an older copy with an old code and
        // later the newest copy with the new code leaves the NEW code in use. A rotation made on this phone is never undone
        // (its key is newer than any older key), and nothing changes while a rotation is still being settled.
        // P4-17c (D168): when the ages of both codes are known, the age alone decides: the copy's code becomes the one in use
        // only when it is NEWER (a higher generation); older or equal never replaces it, whatever the backup runs say. When
        // either age is unknown (copies and keys from before P4-17c), the rules below apply exactly as before.
        val aged = curGen > 0 && copyGen > 0
        val switchKey = on && p.header.keyId != m[KEY_ID] && p.header.keyId !in retired && !rotationFile.exists() && !genConflict && (
            if (aged) copyGen > curGen else ((p.header.run > (m[RUN]?.toLongOrNull() ?: 0) &&
                (known == null || known.createdAt > (keys.read().entry(m[KEY_ID]!!)?.createdAt ?: Long.MAX_VALUE))) ||
            // (No "first copy" check here: after normal pruning it can't tell an old code from a new one and broke the L4
            // path (final verification A S1). Known limit, owner 2026-12-13 (DEFERRED "P4-15a closeout"): a phone on the new
            // code that is given the OLD code while another phone keeps backing up under it can take the old code back. Fixed
            // for codes with a known age by P4-17c (the age rule above); this rule is only used when an age is unknown.)
            // Closeout F03: key authority doesn't depend on backup runs. The key of the newer copy the owner skipped with
            // "Restore the older copy" (recorded only when that key's first copy came after the restored key's first copy)
            // becomes current as soon as the owner proves it (restoring a copy under it, or typing its code with a restore:
            // [Prepared.adopt]), whatever backups ran since. A key this phone already left (rotated away from, or replaced) never
            // comes back (verification N1/N2).
            p.header.keyId == pending))
        val newKey = adopt?.keyId ?: if (on && !switchKey) m[KEY_ID]!! else p.header.keyId
        val newKeyGen = ageOf(keys.read().entry(newKey)?.keyGen ?: 0)
        val newerKey = p.newerKeyId?.takeIf { k -> k != newKey && k !in retired &&
            ageOf(p.keyGens[k] ?: 0).let { g -> if (g > 0 && newKeyGen > 0) g > newKeyGen else
                (p.keyFirstRun[k] ?: 0) > (p.keyFirstRun[newKey] ?: Long.MAX_VALUE) } }
        val newPending = when {
            newKey == pending -> ""
            p.newerNeedsOtherCode != null && newerKey != null -> newerKey
            else -> pending ?: ""
        }
        val newRetired = if (on && newKey != m[KEY_ID]) retired + m[KEY_ID]!! else retired
        val newMeta = buildMap {
            put(BOX_ID, p.header.boxId)
            put(KEY_ID, newKey)
            put(PENDING_KEY, newPending)
            put(RETIRED_KEYS, newRetired.joinToString(","))
            put(RUN, maxOf(m[RUN]?.toLongOrNull() ?: 0, p.header.run).toString())
            put(REGISTRY, json.encodeToString(registrySer, registryOf(m) + (name to p.header.keyId)))
            nextGen(m).let { put(it.first, it.second) }
            // Only verified ages raise the counter: the restored copy's own label and the adopted copy's (both opened).
            if (keyAges) put(MAX_KEY_GEN, listOf(if (m[BOX_ID] == p.header.boxId) maxGenOf(m) else 0L, hdrGen,
                if (adopt != null) adoptHdr else 0L).max().toString())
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
            (if (adopt != null) " The recovery code you typed is now the one in use." else "") +
            // P4-17c: a lagging phone is told plainly when another phone's newer code replaced the one it used.
            (if (on && adopt == null && aged && newKey == p.header.keyId && newKey != m[KEY_ID]) " Another phone made a newer recovery " +
                "code; that code is now the one in use. The code this phone used before no longer opens new copies." else "") +
            // P4-16 (DEFERRED "P4-15a closeout" S11, owner card): say so when the copy's code was NOT made the one in use.
            (if (on && adopt == null && p.header.keyId != newKey) " This phone keeps using its current recovery code. If you made a " +
                "new code on another phone, tap \"Make a new recovery code\" here so every copy opens with one code." else "") +
            (if (p.skippedNewer) " A newer copy made by a newer version of Hobbies was skipped: update the app to restore that one." else "") +
            (p.newerNeedsOtherCode?.let { " A newer copy (backup run $it) needs a different recovery code." } ?: ""))
    }

    /**
     * On start, before anything uses the box. (1) An interrupted rotation: finished when the new key had become current
     * (safety copies re-encrypted), otherwise rolled back (closeout F03). (2) An interrupted restore: the one transaction
     * either happened (the box matches the target hash) or didn't (it matches the hash from before); when neither can be
     * shown, or the marker can't be read, the marker and the safety copy stay and private writes are paused (BOX-E40) until
     * a restore (closeout F04).
     */
    suspend fun recoverOnStart(): BoxResult? = lock.withLock {
        var result: BoxResult? = null
        if (rotationFile.exists()) {
            val r = runCatching { json.decodeFromString(Rotation.serializer(), rotationFile.readText()) }.getOrNull()
            val m = rows.meta()
            if (r != null && m[KEY_ID] == r.newKeyId) {
                val ne = keys.read().entry(r.newKeyId)
                val nk = ne?.let(::keyOf)
                if (ne != null && nk != null) reencryptSafety(keys.read().entry(r.oldKeyId)?.let(::keyOf), nk, B64.d(ne.wrapR), ne.boxId, ne.keyId, ne.keyGen)
                rotationFile.delete()
                result = BoxResult.ok("An interrupted new recovery code was finished: the new code is the one to keep.")
            } else if (r != null) {
                rollbackRotation(r.newKeyId)
                result = BoxResult.ok("An interrupted new recovery code was not saved: your previous code still opens the private box.")
                rows.setMeta(mapOf(NOTICE to "A new recovery code was interrupted and NOT saved. Keep using your previous code (or make a new one again)."))
            } else rotationFile.delete() // unreadable: the current key in the box's settings decides; an extra key goes at pruning
        }
        if (!intentFile.exists()) return result
        val intent = runCatching { json.decodeFromString(Intent.serializer(), intentFile.readText()) }.getOrNull()
        val hash = runCatching { BoxContents.hash(rows.content()) }.getOrElse { return BoxResult.fail("BOX-E40") }
        if (intent != null && hash == intent.expected) { intentFile.delete(); return BoxResult.ok("An interrupted private box restore was finished and checked.") }
        if (intent != null && intent.before.isNotEmpty() && hash == intent.before) { intentFile.delete(); return BoxResult.ok("An interrupted private box restore didn't happen; the box is as it was before.") }
        BoxResult.fail("BOX-E40")
    }

    // ------------------------------------------------------------------ finding copies

    /** The bytes of the container [pointer] names, from the phone's copies or the folder, checked by SHA-256. */
    fun find(pointer: BoxPointer, folder: DocStore?, isTestApp: Boolean): ByteArray? {
        File(copiesDir, pointer.name).takeIf { it.isFile && it.length() <= BoxContainer.MAX_BYTES }?.readBytes()?.takeIf { BoxCrypto.sha256Hex(it) == pointer.sha256 }?.let { return it }
        val sub = runCatching { folder?.subfolder(folderName(isTestApp), create = false) }.getOrNull() ?: return null
        val docs = runCatching { sub.list() }.getOrDefault(emptyList()).filter { it.name == pointer.name || it.name.startsWith(pointer.name.removeSuffix(BoxContainer.EXT)) }
        for (d in docs) {
            val b = runCatching { sub.readBytes(d.id, BoxContainer.MAX_BYTES) }.getOrNull() ?: continue
            if (BoxCrypto.sha256Hex(b) == pointer.sha256) return b
        }
        return null
    }

    /**
     * A file that could be restored: the run its name (or the pointer that named it) gives, and how to read its bytes.
     * P4-15 activation precondition (P4-12b closeout F05): candidates hold no bytes; [prepareBest] reads them ONE at a
     * time (each at most [BoxContainer.MAX_BYTES]), so a large or hostile folder can't fill the memory.
     */
    class Candidate(val run: Long, private val loader: () -> ByteArray?) {
        constructor(run: Long, bytes: ByteArray) : this(run, { bytes })
        fun load(): ByteArray? = runCatching { loader() }.getOrNull()?.takeIf { it.size <= BoxContainer.MAX_BYTES }
    }

    /**
     * Every container that could be restored: the ones [pointers] name (the game backups kept on this phone), the phone's
     * copies and every copy in the folder. Only names are listed here; nothing is read yet. A damaged file still counts
     * here; [prepareBest] skips it, and counts the same bytes under two names once.
     */
    fun candidates(pointers: List<BoxPointer>, folder: DocStore?, isTestApp: Boolean): List<Candidate> {
        val found = mutableListOf<Candidate>()
        pointers.distinct().forEach { p -> found += Candidate(p.run) { find(p, folder, isTestApp) } }
        copiesDir.listFiles().orEmpty().forEach { f ->
            BoxContainer.parseName(f.name)?.let { n -> found += Candidate(n.second) { f.takeIf { it.length() <= BoxContainer.MAX_BYTES }?.readBytes() } }
        }
        val sub = runCatching { folder?.subfolder(folderName(isTestApp), create = false) }.getOrNull()
        if (sub != null) runCatching { sub.list() }.getOrDefault(emptyList()).forEach { d ->
            val n = BoxContainer.parseName(d.name) ?: return@forEach
            found += Candidate(n.second) { sub.readBytes(d.id, BoxContainer.MAX_BYTES) }
        }
        return found.sortedByDescending { it.run }
    }

    /**
     * Closeout F03: when this phone has a pending key (a newer copy was skipped with "Restore the older copy") and the owner
     * typed a code, the newest copy under that key is opened with the code (one file, size-limited, re-read check); its key
     * is then made current at commit. Null when there is nothing to adopt or the code doesn't open it.
     */
    private suspend fun adoptPending(seen: List<Triple<BoxContainer.Header, String, Candidate>>, chosenKey: String, typedCode: String?,
                                     firstRun: Map<String, Long>): Adopt? {
        val m = rows.meta()
        val pending = m[PENDING_KEY]?.takeIf { it.isNotBlank() && it !in retiredOf(m) } ?: return null
        if (typedCode == null || pending == chosenKey) return null
        // The pending key was checked as newer when it was recorded (its first copy after the restored key's first copy);
        // not checked again here, because pruning can remove the old key's first copy later (final verification A R1).
        val secret = (RecoveryCode.parse(typedCode) as? RecoveryCode.Parsed.Ok)?.secret ?: return null
        val s = seen.filter { it.first.keyId == pending }.maxByOrNull { it.first.run } ?: return null
        val b = s.third.load()?.takeIf { BoxCrypto.sha256Hex(it) == s.second } ?: return null
        val parts = (BoxContainer.read(b) as? BoxContainer.Read.Ok)?.parts ?: return null
        if (parts.header.env != env) return null
        val k = BoxContainer.keyFromCode(parts, secret) ?: return null
        if (BoxContainer.content(parts, k) == null) return null
        return Adopt(parts.header.boxId, parts.header.keyId, k, parts.wrapR, parts.header.keyGen)
    }

    /**
     * "Restore private box". Copies are grouped by the box their label names: this phone's own box first, then the boxes
     * the local game backups point to ([preferBoxes], newest first), then the others by their newest run. Inside a box the
     * newest copy is tried first (by the run in its label; a file whose name says another run is skipped, so a renamed old
     * copy never wins); damaged and other-app copies are skipped. A missing or wrong code moves on to the next box (another
     * box's copies never block this one); a typing mistake stops at once. Inside a box, when the newest copy needs another
     * key, the newest copy the code DOES open is only used when the owner chose that ([allowOlderKey], "Restore the older
     * copy"); otherwise the answer is BOX-E44 with both runs named and nothing changes (closeout F03 + its review: an old
     * code, or a rotation that never finished, never restores older data without the owner saying so).
     * A copy made by a newer app version is skipped, and the result says so. P4 safety closeout (B L2): a box other than this
     * phone's own and other than [expectedBox] (the one the newest game backup points to) is only restored when the owner chose that too
     * ([allowOlderKey]); otherwise BOX-E47 and nothing changes.
     */
    suspend fun prepareBest(candidates: List<Candidate>, typedCode: String?, preferBoxes: List<String> = emptyList(), allowOlderKey: Boolean = false,
                            expectedBox: String? = null): Prep {
        fun fail(code: String) = Prep.Failed(BoxResult.fail(code))
        val own = rows.meta()[BOX_ID]
        var newer = false
        var damage: Prep.Failed? = null
        var codeFail: Prep.Failed? = null
        // First pass, one file at a time: only the header, the file's hash and how to read it again are kept.
        class Seen(val header: BoxContainer.Header, val sha: String, val c: Candidate)
        val readable = mutableListOf<Seen>()
        val seenFiles = HashSet<Pair<Long, String>>()
        for (c in candidates) {
            val bytes = c.load() ?: continue // not there any more, unreadable or over the size limit: skipped as before
            val sha = BoxCrypto.sha256Hex(bytes)
            // The same bytes under two names count once per run, so a renamed duplicate can't hide the correctly named file.
            if (!seenFiles.add(c.run to sha)) continue
            when (val r = BoxContainer.read(bytes)) {
                is BoxContainer.Read.Ok -> if (r.parts.header.run == c.run) readable += Seen(r.parts.header, sha, c) else damage = damage ?: fail("BOX-E30")
                is BoxContainer.Read.Newer -> newer = true
                is BoxContainer.Read.Damaged -> damage = damage ?: fail("BOX-E30")
            }
        }
        val byBox = readable.groupBy { it.header.boxId }
        // ChatGPT closeout F01: labels read here are NOT verified yet (nothing decrypted), so they never raise the counter;
        // only the ages of copies a restore actually opens do (in [commit]).
        val order = byBox.keys.sortedWith(compareBy<String>({ it != own }, { preferBoxes.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } },
            { -byBox.getValue(it).maxOf { h -> h.header.run } }))
        for (box in order) {
            // Closeout F03: when the newest copy needs another key (a newer code, or a rotation that never finished), the
            // newest copy under a DIFFERENT key may open; the result then says a newer copy needs a newer code. Copies under
            // a key that already failed are never tried again.
            val failedKeys = mutableSetOf<String>()
            var newerRun: Long? = null
            var newerKeyId: String? = null
            for (seen in byBox.getValue(box).sortedByDescending { it.header.run }) {
                val h = seen.header
                if (h.keyId in failedKeys) continue
                // Read again (one file in memory at a time); a file that changed since the first pass counts as damaged.
                val b = seen.c.load()?.takeIf { BoxCrypto.sha256Hex(it) == seen.sha }
                if (b == null) { damage = damage ?: fail("BOX-E30"); continue }
                when (val r = prepare(b, typedCode)) {
                    is Prep.Ready -> {
                        if (newerRun != null && !allowOlderKey) return Prep.Failed(BoxResult(false, "BOX-E44",
                            "The newest private box copy (backup run $newerRun) needs a different recovery code. Your code opens an older copy " +
                                "(backup run ${h.run}). Nothing was changed. Choose \"Restore the older copy\" only if you no longer have the newer code."))
                        // P4 safety closeout (DEFERRED "P4-12b final check" B L2): the code opens another box than the one the
                        // newest game backups point to (not this phone's own box): nothing changes unless the owner chose it.
                        // ChatGPT P4-SAFE F03: the expected box is the one the NEWEST game backup (by its own time) points to
                        // ([newestBox]), never a run comparison across boxes; unknown = no warning.
                        if (!allowOlderKey && expectedBox != null && box != own && box != expectedBox) return fail("BOX-E47")
                        r.prepared.skippedNewer = newer; r.prepared.newerNeedsOtherCode = newerRun; r.prepared.newerKeyId = newerKeyId
                        val firstRun = byBox.getValue(box).groupBy { it.header.keyId }.mapValues { (_, l) -> l.minOf { it.header.run } }
                        r.prepared.keyFirstRun = firstRun
                        r.prepared.keyGens = byBox.getValue(box).filter { ageOf(it.header.keyGen) > 0 }.groupBy { it.header.keyId }
                            .mapValues { (_, l) -> l.maxOf { it.header.keyGen } }
                        r.prepared.adopt = adoptPending(byBox.getValue(box).map { Triple(it.header, it.sha, it.c) }, r.prepared.header.keyId, typedCode, firstRun)
                        return r
                    }
                    is Prep.Failed -> when (r.result.code) {
                        "BOX-E35" -> return r
                        "BOX-E34", "BOX-E36" -> { codeFail = codeFail ?: r; failedKeys += h.keyId; if (newerRun == null) { newerRun = h.run; newerKeyId = h.keyId } }
                        else -> damage = damage ?: r
                    }
                }
            }
        }
        // P4 safety closeout (B N2): a wrong code wins over a newer-format copy, but the answer then says both.
        codeFail?.let { f -> if (newer) return Prep.Failed(f.result.copy(message = f.result.message +
            " Some copies were made by a newer version of Hobbies: update the app first if your code should open one of them.")) }
        return codeFail ?: (if (newer) fail("BOX-E31") else null) ?: damage ?: fail("BOX-E41")
    }
}

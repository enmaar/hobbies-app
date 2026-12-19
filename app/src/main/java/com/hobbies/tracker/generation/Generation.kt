package com.hobbies.tracker.generation

import android.content.Context
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P4-13a (D154): the app's one generation queue. Hobbies Test only in this batch: it runs against the free in-app
 * [MockGenGateway]; the real app has no queue yet (P4-13b adds the AI Workshop screen; the always-on gateway connection
 * is decided later with its own owner card). So the real app never plans, asks or pays for anything here.
 */
object Generation {
    @Volatile private var queue: GenQueue? = null
    @Volatile private var mockGateway: MockGenGateway? = null

    val enabled: Boolean get() = BuildConfig.IS_TEST

    /** The save history of the hero on this phone, or null before a hero exists. */
    fun history(c: Context): String? {
        val s = c.applicationContext.rpgStore.state.value
        return if (s.startedAt > 0) GenKeys.historyId(s.startedAt, s.seed) else null
    }

    fun mock(c: Context): MockGenGateway? { get(c); return mockGateway }

    /**
     * P5-PICa (D301): the real app's picture gateway address. EMPTY = switched off: the real app keeps buying nothing
     * until the operational start (C06); P5-PICb sets it with the deploy card. Hobbies Test never uses it.
     */
    const val REAL_GATEWAY_URL = ""

    /** The in-app route for the real app, or null while it is switched off (always null in Hobbies Test). */
    fun realGateway(c: Context, keyOf: (String) -> String?): HttpGenGateway? {
        if (BuildConfig.IS_TEST || REAL_GATEWAY_URL.isEmpty()) return null
        val auth = com.hobbies.tracker.cloud.CloudAuth(c.applicationContext)
        return HttpGenGateway(REAL_GATEWAY_URL, token = { auth.token() }, signer = AndroidInstallKey(), keyOf = keyOf)
    }

    @Volatile private var backed: com.hobbies.tracker.pictures.BackedUp? = null

    /** P5-PICa (D303): the pictures with a checked copy in the backup folder (local only). */
    fun backedUp(c: Context): com.hobbies.tracker.pictures.BackedUp = backed ?: synchronized(this) {
        backed ?: com.hobbies.tracker.pictures.BackedUp(File(c.applicationContext.filesDir, "gen-backed-up.txt")).also { backed = it }
    }

    /** P5-PICa: the backup folder's picture copies (null when no folder is chosen or it has none); first = false when the
     *  folder could not be read now (review B-2: then nothing is declared lost). */
    suspend fun pictureCopies(c: Context): Pair<Boolean, com.hobbies.tracker.backup.DocStore?> = runCatching {
        val folder = com.hobbies.tracker.backup.Backups.chosenFolder(c) ?: return@runCatching true to null
        val sub = folder.subfolder(com.hobbies.tracker.backup.PictureCopies.folderName(BuildConfig.IS_TEST), create = false)
        // Round 2 B-N1: no pictures subfolder in a listing that may be incomplete = "can't read now", not "no copy".
        if (sub == null) (folder.listComplete() != null) to null else true to sub
    }.getOrElse { false to null }

    fun get(c: Context): GenQueue? {
        if (!enabled) return null
        return queue ?: synchronized(this) {
            queue ?: run {
                val app = c.applicationContext
                val gw = MockGenGateway(FilePersist(File(app.filesDir, "gen-mock")), app.packageName).also { mockGateway = it }
                // The library downloads a delivered picture through its own checked path from this source.
                Libraries.sources["gen"] = { _, _ -> AssetSource { ref -> gw.open(ref.removePrefix("gen:")) } }
                val lib = Libraries.get(app)
                val db = Libraries.database(app)
                GenQueue(RoomJobStore(db), gw, lib, app.packageName, history = { history(app) },
                    backedUp = { backedUp(app).has(it) }, acks = AckStore.FileBacked(File(app.filesDir, "gen-acks.txt")),
                    repair = { a, v, ours -> pictureCopies(app).let { (ok, copies) -> if (!ok) null else com.hobbies.tracker.backup.PictureRepair.one(lib, a, v, copies, ours) } },
                    backupCopy = { sha, n -> pictureCopies(app).let { (ok, copies) -> ok && com.hobbies.tracker.backup.PictureRepair.copyOk(copies, sha, n) } }).also { queue = it }
            }
        }
    }

    @Volatile private var textQueue: TextQueue? = null

    /**
     * C3b-5: a text queue can exist: Hobbies Test (free mock) or the real app once its gateway address is set at go-live.
     * Callers still need their own switch (media cards: `MediaCards.approved`, D634/D654).
     */
    val textOn: Boolean get() = enabled || REAL_GATEWAY_URL.isNotEmpty()

    /**
     * P5-PICb2 (D665, D667): the queue for paid TEXT results (AI card lists). Hobbies Test runs it against the free in-app
     * [MockGenGateway] (routes `mock-cardlist`, `mock-cardcheck`). C3b-5 (D681): the real app runs it against its
     * [HttpGenGateway] once [REAL_GATEWAY_URL] is set at go-live (empty today, so still null: it never asks or pays). A text
     * arrives inside the gateway's answer and is never downloaded by id, so the gateway's picture lookup ([textKeyOf])
     * knows no text. Its file lives in `noBackupFilesDir`: in no backup and no save file.
     */
    fun text(c: Context): TextQueue? {
        if (!textOn) return null
        return textQueue ?: synchronized(this) {
            textQueue ?: run {
                val app = c.applicationContext
                val gw: GenGateway = if (enabled) { get(app); mockGateway ?: return null } else realGateway(app, ::textKeyOf) ?: return null
                val lib = Libraries.get(app)
                TextQueue(TextStore.FileBacked(File(app.noBackupFilesDir, "gen-text.json")), gw, app.packageName,
                    history = { history(app) }, generation = { lib.generationNow() }).also { textQueue = it }
            }
        }
    }

    /** C3b-5: the text queue's gateway never opens a delivered object by its hash (texts come in the answer): no key. */
    internal fun textKeyOf(@Suppress("UNUSED_PARAMETER") sha256: String): String? = null

    /** Hobbies Test hooks only: the queue object is dropped (as after a restart), with [file] its cache file too (a new phone). */
    internal fun forgetTextForTest(c: Context, file: Boolean) = synchronized(this) {
        if (!enabled) return@synchronized
        textQueue = null
        if (file) File(c.applicationContext.noBackupFilesDir, "gen-text.json").delete()
    }

    /** The mock gateway's state and picture bytes on disk (Hobbies Test only; never in a backup). */
    private class FilePersist(private val dir: File) : MockGenGateway.Persist {
        private val state = File(dir, "state.json")
        override fun load(): String? = if (state.isFile) state.readText() else null
        override fun save(text: String) {
            dir.mkdirs()
            val tmp = File(dir, "state.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(state)) { state.delete(); tmp.renameTo(state) }
        }
        override fun putBytes(sha: String, b: ByteArray) { require(GenRules.SHA.matches(sha)); dir.mkdirs(); File(dir, "$sha.png").writeBytes(b) }
        override fun bytes(sha: String): ByteArray? = if (GenRules.SHA.matches(sha)) File(dir, "$sha.png").takeIf { it.isFile }?.readBytes() else null
        override fun deleteBytes(sha: String) { if (GenRules.SHA.matches(sha)) File(dir, "$sha.png").delete() }
    }
}

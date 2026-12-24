package com.hobbies.tracker.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.cloud
import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.widget.WidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** While true: no rewards, no cloud sync, no background backups or linked-app syncs (B02b). */
object RestoreGuard {
    /**
     * For the screen: a blocking "Restoring…" overlay only while a restore or recovery is actually running.
     * (If recovery fails, [active] stays on to protect the save, but the app stays usable and shows the problem.)
     */
    val running = kotlinx.coroutines.flow.MutableStateFlow(false)
    val flow: kotlinx.coroutines.flow.StateFlow<Boolean> get() = running
    /** P4-05 closeout (review B-F1): the guard turns on before the generation goes up (see [com.hobbies.tracker.data.RestoreEpoch]). */
    val epoch = com.hobbies.tracker.data.RestoreEpoch()
    var active: Boolean
        get() = epoch.active
        set(v) { epoch.active = v }
    /** Goes up every time a restore starts, so work that began before it can tell its data is stale. */
    val generation: Long get() = epoch.generation
}

/**
 * The phone's real stores behind [SaveStores]. [folder] (P4-12a): the backup folder whose picture copies a restore may
 * use (by default the chosen backup folder; Hobbies Test hooks may pass a test folder).
 */
class AndroidSaveStores(private val c: Context, private val folder: suspend () -> DocStore? = { Backups.chosenFolder(c) }) : SaveStores {
    override suspend fun readItems() = c.repo.allItemsOnce()
    override suspend fun readLogs() = c.repo.allLogsOnce()
    override suspend fun replaceItemsAndLogs(items: List<com.hobbies.tracker.data.Item>, logs: List<com.hobbies.tracker.data.LogEntry>) = c.repo.replaceAll(items, logs)
    override suspend fun readSettings() = PortableSettings.from(c.repo.prefs.get())
    override suspend fun writeSettings(s: PortableSettings) { c.repo.prefs.applyPortable(s) }
    override suspend fun readHero(): RpgState = c.rpgStore.state.value
    override suspend fun writeHero(s: RpgState) = c.rpgStore.replaceExact(s)
    override suspend fun writeHero(s: RpgState, imported: Boolean) = c.rpgStore.replaceExact(s, imported = imported)
    override suspend fun clearRestoreMark() = c.rpgStore.clearRestoreMark()
    override suspend fun raiseIdFloors(items: Long, logs: Long) {
        if (items > 0) c.repo.raisePhoneFloor("items", items)
        if (logs > 0) c.repo.raisePhoneFloor("logs", logs)
    }
    override suspend fun readDayRuleAt() = c.repo.prefs.get().dayRuleAt
    override suspend fun writeDayRuleAt(at: Long) { c.repo.prefs.setDayRuleAt(at) }
    override suspend fun readUi(): String? = c.repo.prefs.uiText()
    override suspend fun writeUi(text: String) { c.repo.prefs.setUi(com.hobbies.tracker.data.UiPrefs.decode(text)) }
    override suspend fun readOps() = c.repo.allOpsOnce()
    override suspend fun addOps(ops: List<com.hobbies.tracker.data.OpRecord>) = c.repo.addOps(ops)
    override suspend fun readOutbox() = c.repo.outboxOnce()
    override suspend fun putBackOutbox(entries: List<com.hobbies.tracker.data.OutboxEntry>) = c.repo.putBackOutbox(entries)

    // P4-12a (D153): the picture library. A phone that never had a picture keeps having no library files at all.
    private val lib get() = com.hobbies.tracker.pictures.Libraries.get(c)
    private val hasLib get() = com.hobbies.tracker.pictures.Libraries.exists(c)

    override suspend fun readLibrary() = if (hasLib) lib.manifest() else emptyList()

    override suspend fun replaceLibrary(entries: List<com.hobbies.tracker.pictures.PictureEntry>) {
        if (entries.isEmpty() && !hasLib) return
        lib.replaceForRestore(entries)
    }

    override suspend fun pictureFilesProblem(entries: List<com.hobbies.tracker.pictures.PictureEntry>): String? =
        if (com.hobbies.tracker.pictures.PictureManifest.neededFiles(entries).isEmpty()) null else lib.bytesProblem(entries)

    override suspend fun preparePictures(entries: List<com.hobbies.tracker.pictures.PictureEntry>): String? =
        if (com.hobbies.tracker.pictures.PictureManifest.neededFiles(entries).isEmpty()) null
        else PictureRestore.prepare(lib, entries, folder, BuildConfig.IS_TEST)

    // Closeout F01: a backup only calls a picture ready after its file passed the full check (a phone without a library: nothing to do).
    override suspend fun checkPictureFiles() { if (hasLib) lib.verifyAll() }

    // P4-12b (D159): the private box pointer (a phone without a box: none, nothing is opened).
    override suspend fun readPrivatePointer() = com.hobbies.tracker.privatebox.PrivateBox.pointer(c)

    // P5-01 (D170): the story canon (a phone that never switched the story on has no story.db, and gets none).
    override suspend fun readStory() = com.hobbies.tracker.story.Story.readForBackup(c)
    override suspend fun replaceStory(s: com.hobbies.tracker.story.StoryState) = com.hobbies.tracker.story.Story.replaceForRestore(c, s)
    override fun memoryTombstones() = com.hobbies.tracker.story.Story.memoryTombstones(c)

    // P5-14b (D475): the card pack registry (a phone that never had a pack has no folder, and gets none).
    override suspend fun readPacks() = com.hobbies.tracker.rpg.CardPackFiles.readForBackup(c)
    override suspend fun replacePacks(r: com.hobbies.tracker.rpg.CardPacks.Registry) = com.hobbies.tracker.rpg.CardPackFiles.replaceForRestore(c, r)
}

/** One backup you can go back to, kept on the phone. */
data class RecoveryPoint(val file: File, val kind: Kind, val at: Long, val preview: BackupPreview?, val problem: String?) {
    enum class Kind(val label: String) { DAILY("Daily backup"), BEFORE_RESTORE("Before a restore"), BEFORE_SIGNIN("Before signing in"), BEFORE_IMPORT("Before an import"), BEFORE_RECOVER("Before using the online profile"), BEFORE_CHANGE("Before an update or a big change") }

    companion object {
        /**
         * Which copies Backup history offers, by file name. D967 (owner 2026-12-24): every automatic safety copy
         * ("before-<tag>-…", e.g. before an update's rollout or a history import) is listed too, not only the five
         * named kinds; they are full backups written and checked like the others ([Backups.safetyCopy]).
         */
        fun kindOf(name: String): Kind? = when {
            !name.endsWith(".json") -> null
            name.startsWith("hobbies-") -> Kind.DAILY
            name.startsWith("before-restore-") -> Kind.BEFORE_RESTORE
            name.startsWith("before-signin-") -> Kind.BEFORE_SIGNIN
            name.startsWith("before-import-") -> Kind.BEFORE_IMPORT
            name.startsWith("before-recover-") -> Kind.BEFORE_RECOVER // D45: unsent changes live here
            name.startsWith("before-") -> Kind.BEFORE_CHANGE
            else -> null
        }
    }
}

/**
 * B02b: making, checking, keeping and restoring backups.
 * - On the phone: one checked copy per day in files/backups (also covered by Android's own backup in the real app),
 *   7 kept; safety copies before restores and sign-ins, 3 of each kept.
 * - In a picked folder (e.g. Google Drive): a new dated file each time, read back and checked, older ones
 *   (only our own dated files) removed afterwards. A file is never overwritten in place.
 */
object Backups {
    const val KEEP_FOLDER = 7
    private val isTest get() = BuildConfig.IS_TEST

    /** File names: the real app and Hobbies Test never share a name, so neither can replace the other's files. */
    val prefix: String get() = if (isTest) "hobbies-TEST-backup" else "hobbies-backup"

    fun dir(c: Context) = File(c.filesDir, "backups").apply { mkdirs() }

    /** Hobbies Test only (P4-12a crash checks): called at each restore step; ignored in the real app. */
    @Volatile var testCheckpoint: ((String) -> Unit)? = null
    /** Hobbies Test only (P4-12a): a stand-in backup folder for the device checks; ignored in the real app. */
    @Volatile var testFolder: DocStore? = null

    fun engine(c: Context) = RestoreEngine(AndroidSaveStores(c), dir(c), isTest, BuildConfig.VERSION_NAME, { c.rpgStore.normalize(it) },
        checkpoint = { step -> if (isTest) testCheckpoint?.invoke(step) }, gate = saveGate)

    /**
     * Closeout F02: restores, recoveries and every backup's snapshot meet here (see [SaveGate]). P4 safety closeout (DEFERRED
     * "closeout B-7"): every write of the online-profile sync ([com.hobbies.tracker.cloud.AndroidLocalSave.exclusive],
     * the whole-profile replace and recovery included) runs inside it too, so a backup never catches a half-replaced save.
     */
    internal val saveGate = SaveGate()

    /** The restore preview's line about the backup's pictures (see [PictureRestore.availability]); null when it needs none. */
    suspend fun pictureAvailability(c: Context, data: BackupData): String? = withContext(Dispatchers.IO) {
        runCatching {
            val entries = BackupFormat.libraryOf(data).orEmpty()
            if (com.hobbies.tracker.pictures.PictureManifest.neededFiles(entries).isEmpty()) null
            else PictureRestore.availability(com.hobbies.tracker.pictures.Libraries.get(c), entries, { chosenFolder(c) }, isTest)
        }.getOrElse { "couldn't be checked yet; they are checked again before anything changes" }
    }

    /** The backup folder the owner chose (or, in Hobbies Test, the hooks' stand-in), or null. */
    suspend fun chosenFolder(c: Context): DocStore? {
        if (isTest) testFolder?.let { return it }
        val uri = c.repo.prefs.get().backupFolderUri ?: return null
        return SafFolder(c, Uri.parse(uri))
    }

    /**
     * P4-12a (A-L3, D153): runs a restore (or its start-up recovery) with the picture library paused: a running download
     * finishes or is set aside first, and none starts until the restore has committed or been put back.
     */
    suspend fun <T> withPicturesPaused(c: Context, needed: Boolean, block: suspend () -> T): T =
        if (needed || com.hobbies.tracker.pictures.Libraries.exists(c)) com.hobbies.tracker.pictures.Libraries.get(c).paused { block() } else block()

    /** P4-12a: what a picture backup in the folder needs (null when there is nothing to do with pictures). */
    private fun picturePlan(c: Context, data: BackupData): PictureCopies.Plan? {
        val entries = runCatching { BackupFormat.libraryOf(data) }.getOrNull().orEmpty()
        if (entries.isEmpty() && !com.hobbies.tracker.pictures.Libraries.exists(c)) return null
        val lib = com.hobbies.tracker.pictures.Libraries.get(c)
        fun good(sha: String) = runCatching {
            val f = lib.blobFile(sha); f.isFile && com.hobbies.tracker.pictures.PictureLibrary.sha256(f) == sha
        }.getOrDefault(false)
        return PictureCopies.Plan(
            needed = com.hobbies.tracker.pictures.PictureManifest.neededFiles(entries),
            localFile = { sha -> lib.blobFile(sha).takeIf { it.isFile }?.inputStream() },
            localNeeded = localNeeded(c),
            localOk = ::good,
        )
    }

    /** Every picture file a backup kept on this phone needs; null when one of them can't be read (then nothing is pruned). */
    private fun localNeeded(c: Context): Set<String>? {
        val out = HashSet<String>()
        // Closeout F03: a failed listing or a picture list that can't be read means "uncertain": nothing is pruned.
        val files = dir(c).listFiles() ?: return null
        for (f in files.filter { it.name.endsWith(".json") && (it.name.startsWith("hobbies-") || it.name.startsWith("before-")) }) {
            val text = runCatching { readLimited(f.inputStream()) }.getOrNull() ?: return null
            val ok = BackupCheck.inspect(text, isTest) as? Inspection.Ok ?: return null
            val lib = try { BackupFormat.libraryOf(ok.data) } catch (e: Exception) { return null } ?: continue
            out += com.hobbies.tracker.pictures.PictureManifest.neededFiles(lib).keys
        }
        return out
    }

    suspend fun build(c: Context): BackupData = engine(c).snapshot()

    fun datedName(now: Long = System.currentTimeMillis()): String =
        "$prefix-" + DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(now)) + ".json"

    // ------------------------------------------------------------------ making backups

    /** "Create backup now" and the daily job: a checked copy on the phone, plus one in the folder if one is chosen. */
    suspend fun backupNow(c: Context): Result<Unit> = withContext(Dispatchers.IO) { backupLock.withLock { backupNowLocked(c) } }

    /**
     * P4-12a review round 1 (A-F4 / B-M2): one backup at a time (the daily job and the button), so one backup's picture
     * clean-up can never remove a copy another backup has just made sure of but not yet written its file for.
     */
    private val backupLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun backupNowLocked(c: Context): Result<Unit> {
        val prefs = c.repo.prefs
        // P4-12b (D159): the private box's encrypted copies first (phone, then folder), so the pointer this backup carries
        // names a copy that was read back and checked. A failed box copy never fails the game backup (its own amber line).
        val boxFolder = if (com.hobbies.tracker.privatebox.PrivateBox.isOn(c)) runCatching { chosenFolder(c) }.getOrNull() else null
        com.hobbies.tracker.privatebox.PrivateBox.writeCopies(c, boxFolder)
        val r = backupGameLocked(c)
        // Only with a box: an app without one never decodes its backups for this.
        // Closeout F02: the copies the folder's own game backups point to are roots too (null: not all readable = prune nothing).
        if (com.hobbies.tracker.privatebox.PrivateBox.isOn(c)) {
            val skipped = maintainBox(r, localBoxNames(dir(c).listFiles()),
                folderRoots = { if (boxFolder == null) emptySet() else BoxRoots.inFolder(boxFolder) },
                prune = { local, roots -> com.hobbies.tracker.privatebox.PrivateBox.prune(c, boxFolder, local, roots) })
            if (skipped == BoxUpkeep.FAILED) com.hobbies.tracker.system.CrashLog.error(c, "private box prune", IllegalStateException("prune failed"))
        }
        return r
    }

    enum class BoxUpkeep { PRUNED, SKIPPED_BACKUP_FAILED, SKIPPED_UNCERTAIN, FAILED }

    /**
     * D380 closeout F02/F03: the private box clean-up after a game backup. It is optional upkeep: it never changes the
     * backup's [result] (the caller returns that as it is) and never throws. Nothing is pruned when the backup failed, or
     * when the box copies the phone's own backups need ([local]) or the folder's ([folderRoots]) can't all be read.
     */
    internal suspend fun maintainBox(
        result: Result<Unit>, local: Set<String>?, folderRoots: () -> Set<String>?,
        prune: suspend (Set<String>, Set<String>) -> Unit,
    ): BoxUpkeep {
        if (result.isFailure) return BoxUpkeep.SKIPPED_BACKUP_FAILED
        if (local == null) return BoxUpkeep.SKIPPED_UNCERTAIN
        val roots = runCatching { folderRoots() }.getOrNull() ?: return BoxUpkeep.SKIPPED_UNCERTAIN
        return try { prune(local, roots); BoxUpkeep.PRUNED } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { BoxUpkeep.FAILED }
    }

    /**
     * P4-12b: the box copies the backups kept on this phone point to (they must stay); null when the listing failed or one
     * of our backups (or its box pointer) can't be read (D380): then nothing is pruned.
     */
    internal fun localBoxNames(files: Array<File>?): Set<String>? {
        files ?: return null
        val out = HashSet<String>()
        for (f in files.filter { it.name.endsWith(".json") && (it.name.startsWith("hobbies-") || it.name.startsWith("before-")) }) {
            val data = runCatching { BackupFormat.decode(readLimited(f.inputStream())) }.getOrNull() ?: return null
            // A damaged pointer (privateBoxOf answers null for it) is "uncertain" too, not "points to no copy".
            if (data.extras[BackupFormat.EXTRA_PRIVATE_BOX] != null && BackupFormat.privateBoxOf(data) == null) return null
            BackupFormat.privateBoxOf(data)?.let { out += it.name }
        }
        return out
    }

    private suspend fun backupGameLocked(c: Context): Result<Unit> {
        val prefs = c.repo.prefs
        return runGameBackup(object : GameBackupIo {
            override suspend fun snapshot() = build(c)
            override fun writeLocal(text: String) { writeDailyLocal(c, text) }
            override suspend fun folder() = prefs.get().backupFolderUri
            override fun writeFolder(folder: String, text: String, data: BackupData) { writeToFolder(c, Uri.parse(folder), text, data) }
            override suspend fun backupError(why: String) { prefs.setBackupError(why) }
            override suspend fun backedUp(at: Long) { prefs.setLastBackup(at) }
            override suspend fun folderError(why: String) { prefs.setFolderError(why) }
            override suspend fun folderBackedUp(at: Long) { prefs.setLastFolderBackup(at) }
        })
    }

    /** D380 closeout F03: what one game backup reads and writes, so its failure rules are unit tested. */
    internal interface GameBackupIo {
        suspend fun snapshot(): BackupData
        fun writeLocal(text: String)
        suspend fun folder(): String?
        fun writeFolder(folder: String, text: String, data: BackupData)
        suspend fun backupError(why: String)
        suspend fun backedUp(at: Long)
        suspend fun folderError(why: String)
        suspend fun folderBackedUp(at: Long)
    }

    /**
     * One game backup. Bug Check dry run (D380): a snapshot that can't be made (the save kept changing, a picture or
     * database read failed) is a failed backup like any other: recorded (through [friendly], redacted) and returned, never
     * thrown into the button or the daily job; nothing is written, so the backups already kept stay as they are.
     * Cancellation is passed on, not recorded.
     */
    internal suspend fun runGameBackup(io: GameBackupIo, now: () -> Long = System::currentTimeMillis): Result<Unit> {
        val data = try { io.snapshot() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            io.backupError("The backup on this phone failed: ${friendly(e)}")
            return Result.failure(e)
        }
        val text = BackupFormat.encode(data)
        val local = runCatching { io.writeLocal(text) }
        if (local.isFailure) {
            io.backupError("The backup on this phone failed: ${friendly(local.exceptionOrNull())}")
            return Result.failure(local.exceptionOrNull()!!)
        }
        val folder = io.folder()
        if (folder != null) {
            // The copy on the phone worked, so it counts even if the folder fails; the folder problem is shown apart.
            io.backedUp(now())
            val r = runCatching { io.writeFolder(folder, text, data) }
            if (r.isFailure) {
                io.folderError("The copy in your backup folder failed: ${friendly(r.exceptionOrNull())}")
                return Result.failure(r.exceptionOrNull()!!)
            }
            io.folderBackedUp(now())
            return Result.success(Unit)
        }
        io.backedUp(now())
        return Result.success(Unit)
    }

    /** Today's checked copy on the phone. Old copies are only removed after the new one passed its check. */
    private fun writeDailyLocal(c: Context, text: String) {
        val f = File(dir(c), "hobbies-${LocalDate.now()}.json")
        LocalFiles.writeVerified(f, text, isTest)
        pruneLocal(c, keep = f)
    }

    /** A safety copy of everything on the phone, before something replaces or merges data. */
    suspend fun safetyCopy(c: Context, tag: String) = withContext(Dispatchers.IO) {
        val f = File(dir(c), "before-$tag-${System.currentTimeMillis()}.json")
        LocalFiles.writeVerified(f, BackupFormat.encode(build(c)), isTest)
        pruneLocal(c, keep = f)
        f.name
    }

    /**
     * B04b: a recovery copy made by the cloud sync (the online profile before it was replaced, or your unsent changes to
     * a title deleted elsewhere). Written and read back; kept in the same folder as the safety copies (newest 20 kept).
     */
    suspend fun recoveryCopy(c: Context, name: String, text: String): String = withContext(Dispatchers.IO) {
        val safe = name.filter { it.isLetterOrDigit() || it in "-_." }.take(120)
        val f = File(dir(c), "recovery-$safe")
        // Not a backup (a copy of online rows or of unsent changes): sealed with a checksum (closeout §7), written safely,
        // then read back and opened; a copy that doesn't open intact counts as not made.
        LocalFiles.writeAtomic(f, RecoveryCopy.seal(name, text, System.currentTimeMillis()))
        val back = RecoveryCopy.open(f.readText())
        if (back !is RecoveryCopy.Opened.Ok || back.data != text) { f.delete(); error("The recovery copy didn't pass its check") }
        dir(c).listFiles()?.filter { it.name.startsWith("recovery-") }?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.delete() }
        f.name
    }

    private fun pruneLocal(c: Context, keep: File) {
        // The safety copy that unfinished restore notes point to is never removed.
        val guarded = engine(c).protectedCopy()
        // ChatGPT re-check C02: nor the one an unfinished cloud recovery keeps (until it is adopted).
        val recovering = com.hobbies.tracker.cloud.SyncEngine.recoveringIn(File(c.filesDir, "cloud_sync_state.json"))
        com.hobbies.tracker.system.Backup.pruneOld(dir(c).listFiles()?.toList().orEmpty())
            .filter { it != keep && it.name != guarded && it.name != recovering }.forEach { it.delete() }
    }

    /** Saves to a file the user just picked (Save a copy…). It is read back and checked. */
    suspend fun writeToPickedFile(c: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val text = BackupFormat.encode(build(c))
        // Never truncate a file that already has something in it (it could be a real backup).
        val existing = runCatching { c.contentResolver.openInputStream(uri)?.let { readLimited(it) } }.getOrNull()
        PickedFile.problemWith(existing)?.let { error(it) }
        c.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: error("Couldn't open that file")
        val back = readLimited(c.contentResolver.openInputStream(uri) ?: error("Couldn't read the file back"))
        if (BackupCheck.inspect(back, isTest) !is Inspection.Ok) error("The saved file didn't pass its check")
        c.repo.prefs.setLastBackup(System.currentTimeMillis())
    }

    /** A new dated file in the folder, read back and checked; then older backups of ours are removed (see [FolderBackup]). */
    private fun writeToFolder(c: Context, tree: Uri, text: String, data: BackupData) {
        FolderBackup.write(SafFolder(c, tree), text, prefix, isTest, KEEP_FOLDER, pictures = picturePlan(c, data),
            onPicturesSafe = { com.hobbies.tracker.generation.Generation.backedUp(c).addAll(it) })
    }

    /** Hobbies Test only (P4-12a device checks): the same folder backup, into [folder]. */
    internal suspend fun writeToFolderForTest(c: Context, folder: DocStore): String = withContext(Dispatchers.IO) { backupLock.withLock {
        // P4-12b: the private box's copies go into the same stand-in folder first (as in a real backup run).
        com.hobbies.tracker.privatebox.PrivateBox.writeCopies(c, folder)
        val data = build(c)
        FolderBackup.write(folder, BackupFormat.encode(data), prefix, isTest, KEEP_FOLDER, pictures = picturePlan(c, data),
            onPicturesSafe = { com.hobbies.tracker.generation.Generation.backedUp(c).addAll(it) })
    } }

    /** A picked folder through Android's document picker ([dirId]: a subfolder inside it, P4-12a pictures). */
    private class SafFolder(private val c: Context, private val tree: Uri, dirId: String? = null) : DocStore {
        private val cr get() = c.contentResolver
        private val dir = dirId ?: DocumentsContract.getTreeDocumentId(tree)
        private fun uri(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        /** Each child with its MIME type (folders are MIME_TYPE_DIR). */
        /** Closeout F03: set when the provider's last listing said it may be incomplete (still loading, or an error). */
        private var partial = false
        private fun children(): List<Pair<DocStore.Doc, String?>> {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir)
            val out = mutableListOf<Pair<DocStore.Doc, String?>>()
            val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_MIME_TYPE)
            cr.query(children, cols, null, null, null)?.use { cur ->
                val x = cur.extras
                partial = x != null && (x.getBoolean(DocumentsContract.EXTRA_LOADING, false) || x.getString(DocumentsContract.EXTRA_ERROR) != null)
                while (cur.moveToNext()) {
                    val size = if (cur.isNull(2)) -1L else cur.getLong(2)
                    out += DocStore.Doc(cur.getString(0), cur.getString(1) ?: "", size) to cur.getString(3)
                }
            } ?: error("Couldn't open the backup folder")
            return out
        }
        override fun list(): List<DocStore.Doc> = children().filter { it.second != DocumentsContract.Document.MIME_TYPE_DIR }.map { it.first }
        override fun listComplete(): List<DocStore.Doc>? = runCatching { list() }.getOrNull()?.takeIf { !partial }
        override fun create(name: String): DocStore.Doc {
            val parent = uri(dir)
            // P4-12a: picture copies are plain bytes; backups stay JSON. P4-12b: private box copies (.hbox) are plain bytes too
            // (a JSON type could make a provider add ".json" to the name).
            val mime = if (PictureCopies.shaOf(name) != null || name.endsWith(com.hobbies.tracker.privatebox.BoxContainer.EXT)) "application/octet-stream" else "application/json"
            val doc = DocumentsContract.createDocument(cr, parent, mime, name) ?: error("Couldn't create a file in the backup folder")
            return DocStore.Doc(DocumentsContract.getDocumentId(doc), name)
        }
        override fun subfolder(name: String, create: Boolean): DocStore? {
            children().firstOrNull { it.second == DocumentsContract.Document.MIME_TYPE_DIR && it.first.name == name }?.let { return SafFolder(c, tree, it.first.id) }
            if (!create) return null
            val doc = DocumentsContract.createDocument(cr, uri(dir), DocumentsContract.Document.MIME_TYPE_DIR, name)
                ?: error("Couldn't make the pictures folder in the backup folder")
            return SafFolder(c, tree, DocumentsContract.getDocumentId(doc))
        }
        override fun readBytes(id: String, limit: Long): ByteArray = (cr.openInputStream(uri(id)) ?: throw java.io.IOException("Couldn't read a picture copy")).use { s ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                total += n
                if (total > limit) throw java.io.IOException("a picture copy is bigger than it should be")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        override fun write(id: String, bytes: ByteArray) {
            cr.openOutputStream(uri(id), "wt")?.use { it.write(bytes); it.flush() } ?: error("Couldn't write to the backup folder")
        }
        override fun read(id: String): String = readLimited(cr.openInputStream(uri(id)) ?: error("Couldn't read the backup back"))
        override fun delete(id: String) { DocumentsContract.deleteDocument(cr, uri(id)) }
    }

    /** The old single backup file (build 86 and earlier): only ever deleted when the owner asks, never automatically. */
    suspend fun deleteOldFile(c: Context): Result<Unit> = withContext(Dispatchers.IO) {
        val old = c.repo.prefs.get().backupUri ?: return@withContext Result.success(Unit)
        runCatching {
            val uri = Uri.parse(old)
            if (!DocumentsContract.deleteDocument(c.contentResolver, uri)) error("The storage app didn't allow it")
            runCatching { c.contentResolver.releasePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            c.repo.prefs.setBackupUri(null)
            Unit
        }
    }

    // ------------------------------------------------------------------ reading and checking

    fun readLimited(input: InputStream): String = input.use { s ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = s.read(buf)
            if (n < 0) break
            total += n
            if (total > BackupFormat.MAX_BYTES) error("This file is too big to be a Hobbies backup")
            out.write(buf, 0, n)
        }
        out.toString(Charsets.UTF_8.name())
    }

    suspend fun inspectUri(c: Context, uri: Uri): Inspection = withContext(Dispatchers.IO) {
        val text = try { readLimited(c.contentResolver.openInputStream(uri) ?: error("Couldn't open the file")) }
        catch (e: Exception) { return@withContext Inspection.Problem(friendly(e)) }
        BackupCheck.inspect(text, isTest)
    }

    suspend fun inspectFile(f: File): Inspection = withContext(Dispatchers.IO) {
        val text = try { readLimited(f.inputStream()) } catch (e: Exception) { return@withContext Inspection.Problem(friendly(e)) }
        BackupCheck.inspect(text, isTest)
    }

    /** Copies on the phone you can go back to, newest first. */
    suspend fun recoveryPoints(c: Context): List<RecoveryPoint> = withContext(Dispatchers.IO) {
        dir(c).listFiles().orEmpty().filter { it.name.endsWith(".json") }.mapNotNull { f ->
            val kind = RecoveryPoint.kindOf(f.name) ?: return@mapNotNull null
            when (val i = inspectFile(f)) {
                is Inspection.Ok -> RecoveryPoint(f, kind, i.preview.createdAt ?: f.lastModified(), i.preview, null)
                is Inspection.Problem -> RecoveryPoint(f, kind, f.lastModified(), null, i.reason)
            }
        }.sortedByDescending { it.at }
    }

    // ------------------------------------------------------------------ restoring

    /** A message about a restore that the next screen should show (e.g. after recovering on start). */
    val notice = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun showNotice(r: RestoreResult?) { notice.value = r?.let { describe(it) } }

    /** Plain words for a restore result. */
    fun describe(r: RestoreResult): String = when (r) {
        is RestoreResult.Restored -> "Restored ✓ Everything was checked and matches the backup. Your save from just before is kept under Backup history."
        is RestoreResult.RolledBack -> "The restore didn't finish (${r.why}), so Hobbies put everything back exactly as it was. Nothing was lost."
        is RestoreResult.NotStarted -> "Nothing was changed. ${r.why}"
        is RestoreResult.NeedsRecovery -> "The restore and the way back both ran into a problem (${r.why}). Hobbies will try again the next time it opens. Please don't delete the app's data."
    }

    /**
     * Restores a checked backup exactly. Rewards, cloud sync, background backups and +1s wait meanwhile.
     * Afterwards syncing with the online profile waits until you choose (see [CloudSync]).
     */
    /**
     * [beforeRelease] (P4-02, D98): Hobbies Test hooks only; the real app never passes it. It runs after a checked,
     * committed restore while the restore guard still holds (syncs drained, edits paused, no hero changes), so a test
     * can read the exact restored save before the screen may tidy it. See [RestoreEngine.restore].
     */
    suspend fun restore(c: Context, data: BackupData, beforeRelease: (suspend () -> Unit)? = null): RestoreResult = withContext(Dispatchers.IO) {
        val prefs = c.repo.prefs
        val heldBefore = prefs.get().cloudHoldSince
        // 1. The online-profile hold is saved first, so even if the app is killed halfway, no sync can run on a
        //    half-restored save, now or after a restart.
        if (heldBefore <= 0) prefs.setCloudHold(System.currentTimeMillis())
        RestoreGuard.active = true
        RestoreGuard.running.value = true
        val r = try {
            // 2. Syncs that are already running finish first (they hold these locks); new ones see the guard and stop.
            //    +1s from widgets and notifications wait too. Then the restore itself.
            c.cloud.drained {
                com.hobbies.tracker.sync.Sync.drained {
                    // Library edits that had already started (finish, reorder, covers…) finish first; new ones wait out.
                    if (!c.repo.awaitEditsDone()) RestoreResult.NotStarted("Hobbies was still saving a change. Try again in a moment.")
                    else c.repo.withProgressPaused {
                        // P4-12a (A-L3): the picture library is paused for the whole restore.
                        val needed = runCatching { BackupFormat.libraryOf(data) }.getOrNull()?.isNotEmpty() == true
                        // Closeout F02: the save gate before the library pause, the same order a backup takes them in.
                        saveGate.locked { withPicturesPaused(c, needed) { engine(c).restore(data, beforeRelease) } }
                    }
                }
            }
        } finally {
            // If even the way back failed, everything stays paused until it is recovered.
            RestoreGuard.active = engine(c).restoreInProgress()
            RestoreGuard.running.value = false
        }
        // Nothing changed (not started, or put back exactly): the hold goes back to what it was.
        if ((r is RestoreResult.NotStarted || r is RestoreResult.RolledBack) && heldBefore <= 0) prefs.setCloudHold(0)
        // P4-05 (D123): release memory (phone-only, not in backups) follows the restored titles: memory under a title
        // number that now holds another save's title is dropped. Never fails the restore.
        if (r is RestoreResult.Restored) reconcileReleases(c)
        WidgetUpdater.update(c)
        r
    }

    /** On app start: finishes an interrupted restore by putting the safety copy back. */
    suspend fun recoverOnStart(c: Context): RestoreResult? = withContext(Dispatchers.IO) {
        val e = engine(c)
        if (!e.restoreInProgress()) return@withContext null
        RestoreGuard.active = true
        if (c.repo.prefs.get().cloudHoldSince <= 0) c.repo.prefs.setCloudHold(System.currentTimeMillis())
        RestoreGuard.running.value = true
        val r = try {
            c.cloud.drained {
                com.hobbies.tracker.sync.Sync.drained {
                    c.repo.awaitEditsDone(30_000) // at start there are hardly any; recovery goes ahead regardless
                    c.repo.withProgressPaused { saveGate.locked { withPicturesPaused(c, needed = false) { e.recoverIfNeeded() } } }
                }
            }
        } finally { RestoreGuard.active = e.restoreInProgress(); RestoreGuard.running.value = false }
        // Reviews A-F3 / B-F3: only on a save that is whole again (never while recovery is still needed).
        if (!RestoreGuard.active) reconcileReleases(c)
        WidgetUpdater.update(c)
        r
    }

    /** P4-05 (D123): see [com.hobbies.tracker.data.Releases.reconcile]. Best effort: a failure only means a later check does it. */
    private suspend fun reconcileReleases(c: Context) {
        // Closeout (correction 1): tied to the restore generation, so a later restore overtaking it changes nothing.
        runCatching { com.hobbies.tracker.system.ReleaseAlerts.reconcile(c) }
    }

    /** Plain words for what went wrong. */
    fun friendly(e: Throwable?): String {
        val m = e?.message.orEmpty()
        return when {
            e is SecurityException -> "Hobbies no longer has permission to use that place. Choose it again."
            m.contains("ENOSPC", true) || m.contains("No space", true) -> "There isn't enough free space."
            e is java.io.FileNotFoundException -> "The file or folder can't be found any more."
            // P7-09 PRIV-3: a raw error can quote a web address or a key; this text is saved and shown.
            m.isNotBlank() -> com.hobbies.tracker.system.Redact.text(m)
            else -> "Something went wrong."
        }
    }
}

/** Names and contents of our files in a backup folder (pure, unit tested). */
object FolderNames {
    /** Only our own dated files ("<prefix>-2026-11-30-143005-a1b2.json", older "-1430" or none, maybe with " (1)"). */
    fun isOurs(name: String, prefix: String): Boolean =
        Regex("^" + Regex.escape(prefix) + "-\\d{4}-\\d{2}-\\d{2}(-\\d{4}(\\d{2})?)?(-[0-9a-f]{4})?( \\(\\d+\\))?\\.json$").matches(name)

    /** The names to remove so that [keep] of ours remain (the newest by name). */
    fun toPrune(ours: List<String>, keep: Int): List<String> = ours.sortedDescending().drop(keep.coerceAtLeast(0))

    /**
     * A file is only ever removed when its own contents say it is a sealed backup made by this same app (real or test).
     * The name alone is never enough: a renamed real backup, a damaged file or anything else stays.
     */
    fun safeToDelete(text: String, isTestApp: Boolean): Boolean {
        val i = BackupCheck.inspect(text, isTestApp) as? Inspection.Ok ?: return false
        return i.data.version >= 3 && i.data.environment == BackupFormat.environment(isTestApp)
    }
}

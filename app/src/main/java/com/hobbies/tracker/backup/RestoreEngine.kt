package com.hobbies.tracker.backup

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The places a save lives. On the phone these are three separate stores that can't share one
 * transaction: Room (items + history, one transaction), DataStore (settings) and rpg_state.json (hero).
 */
interface SaveStores {
    suspend fun readItems(): List<Item>
    suspend fun readLogs(): List<LogEntry>
    /** Items and logs together, in one transaction. */
    suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>)
    suspend fun readSettings(): PortableSettings
    /** Sets exactly these values (fields that are null are left as they are). */
    suspend fun writeSettings(s: PortableSettings)
    suspend fun readHero(): RpgState
    /** Replaces the hero exactly (no merging of claimed rewards). */
    suspend fun writeHero(s: RpgState)
    /**
     * P4-07 closeout (finding 6): [imported] is true only when [s] came from the backup being restored. The phone's own
     * hero written back (a hero-less backup, a rollback, a recovery) is not imported: it gets no D142 restore mark.
     */
    suspend fun writeHero(s: RpgState, imported: Boolean) = writeHero(s)
    /** P4-07 closeout: a rolled-back restore put the phone's own hero back, so no restore mark (D142) stays for it. */
    suspend fun clearRestoreMark() {}
    /**
     * P4 safety closeout (ChatGPT P4-SAFE F01): raise the phone's number floors past the title/session numbers in the
     * restored hero's claimed reward ids. Runs BEFORE the restore is marked finished; a failure rolls the restore back.
     */
    /** Phase 6 audit F02: raise the phone's title and session number floors to at least [items] / [logs] (only ever raised). */
    suspend fun raiseIdFloors(items: Long, logs: Long) {}
    /** B04a: the one-day-rule switch-over moment of a save without a hero (`Settings.dayRuleAt`, 0 = not set). */
    suspend fun readDayRuleAt(): Long = 0L
    suspend fun writeDayRuleAt(at: Long) {}
    /** B12: the appearance preferences as their fixed JSON text (null = this store has none, e.g. in older tests). */
    suspend fun readUi(): String? = null
    suspend fun writeUi(text: String) {}
    /** B04b: the phone's operation records (so a restored save still recognises operations it already applied). */
    suspend fun readOps(): List<com.hobbies.tracker.data.OpRecord> = emptyList()
    /** B04b: adds operation records (never removes any: forgetting one could let an operation apply twice). */
    suspend fun addOps(ops: List<com.hobbies.tracker.data.OpRecord>) {}
    /**
     * B04b closeout: the operations waiting to be sent to the online profile (device-only, never in a backup). A restore
     * replaces them with nothing (they belong to the save that is left), but a restore that is undone puts them back.
     */
    suspend fun readOutbox(): List<com.hobbies.tracker.data.OutboxEntry> = emptyList()
    suspend fun putBackOutbox(entries: List<com.hobbies.tracker.data.OutboxEntry>) {}
    /** P4-12a (D153): the picture library's manifest (empty when this phone has no pictures). */
    suspend fun readLibrary(): List<com.hobbies.tracker.pictures.PictureEntry> = emptyList()
    /** P4-12a: replaces every picture row with [entries] (one transaction; picture files are never touched). */
    suspend fun replaceLibrary(entries: List<com.hobbies.tracker.pictures.PictureEntry>) {}
    /**
     * P4-12a: makes sure every file [entries] needs is on this phone, checked, copying missing ones from the backup
     * folder's picture copies, BEFORE anything in the save changes. Returns why that isn't possible (missing, damaged,
     * cut-off file, no space, no folder), or null when every needed file is here.
     */
    suspend fun preparePictures(entries: List<com.hobbies.tracker.pictures.PictureEntry>): String? = null
    /** P4-12a: null when every file [entries] needs is here and checked (length, SHA-256, type, size); else the problem. */
    suspend fun pictureFilesProblem(entries: List<com.hobbies.tracker.pictures.PictureEntry>): String? = null
    /**
     * Closeout F01: before a backup (never the restore's own safety copy) every ready picture's file is checked in full;
     * a damaged or mismatching file stops counting as ready (the library's own check: set aside, BROKEN / FAILED, owners
     * kept), so no backup ever says it carries bytes that aren't there.
     */
    suspend fun checkPictureFiles() {}
    /**
     * P4-12b (D159): the private box pointer this snapshot carries (null: no box, or no verified copy yet). Read once per
     * snapshot; the box records each one, so its pruning keeps the copies kept backups point to.
     */
    suspend fun readPrivatePointer(): com.hobbies.tracker.privatebox.BoxPointer? = null
    /** P5-01 (D170): the story canon (empty when the story was never switched on). */
    suspend fun readStory(): com.hobbies.tracker.story.StoryState = com.hobbies.tracker.story.StoryState()
    /** P5-01: replaces the story canon exactly (one story.db transaction). */
    suspend fun replaceStory(s: com.hobbies.tracker.story.StoryState) {}
    /** P6-04a (D247/D403): this phone's deleted-memory tombstones (kept outside the save); empty on a new phone. */
    fun memoryTombstones(): Set<String> = emptySet()
    /** P5-14b (D475): the card pack registry (empty when this phone never had a pack). */
    suspend fun readPacks(): com.hobbies.tracker.rpg.CardPacks.Registry = com.hobbies.tracker.rpg.CardPacks.Registry()
    /** P5-14b: replaces the card pack registry exactly (one atomic file write) and refreshes the catalog. */
    suspend fun replacePacks(r: com.hobbies.tracker.rpg.CardPacks.Registry) {}
}

/**
 * Closeout F02: one save, one writer at a time between restores and backups. A restore or a start-up recovery holds it for
 * its whole run; every backup (daily, button, folder, "Save a copy…", safety copies of other features) takes its snapshot
 * inside it, so a backup can never catch a half-restored save. Reentrant within one coroutine (a restore's own safety
 * copy, a hook reading the save inside a restore), so it never waits on itself. Order: taken after the cloud/sync/edit
 * holds and before the picture library's pause, the same order for restores and backups.
 */
class SaveGate {
    private val m = kotlinx.coroutines.sync.Mutex()
    private class Held(val gate: SaveGate) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
        companion object Key : kotlin.coroutines.CoroutineContext.Key<Held>
    }
    suspend fun <T> locked(block: suspend () -> T): T =
        if (kotlin.coroutines.coroutineContext[Held]?.gate === this) block()
        else m.withLock { kotlinx.coroutines.withContext(Held(this)) { block() } }
}

sealed interface RestoreResult {
    /** Done and checked: what's on the phone now matches the backup exactly. */
    data class Restored(val safetyCopy: String) : RestoreResult
    /** Something failed; the phone was put back exactly as it was before. */
    data class RolledBack(val why: String, val safetyCopy: String) : RestoreResult
    /** Nothing was changed (e.g. the safety copy couldn't be made). */
    data class NotStarted(val why: String) : RestoreResult
    /** Putting things back failed too; it is retried the next time the app starts. */
    data class NeedsRecovery(val why: String) : RestoreResult
}

/**
 * Exact restore with a way back. Steps:
 * 0. (P4-12a, D153) Every picture file the backup needs is made available on the phone and checked, copied in from the
 *    backup folder if needed. Files are content-addressed and never deleted, so this changes nothing in the save; any
 *    problem stops the restore here. The caller holds the picture library paused for the whole restore (A-L3).
 * 1. A full safety copy of the phone's current save is written and read back to check it.
 * 2. A small journal file says "a restore is running, the way back is <safety copy>".
 * 3. Items + history (one Room transaction), then settings, then the hero, then the picture rows (one library.db
 *    transaction) are replaced.
 * 4. The result is read back and its fingerprint must equal the backup's; the picture rows must equal its picture
 *    manifest and every needed picture file is checked again (length, SHA-256, type, pixel size).
 * 5. The journal is removed.
 * If step 3 or 4 fails, the safety copy is put back the same way. If the app is closed in the middle,
 * [recoverIfNeeded] finds the journal on the next start and puts the safety copy back.
 *
 * Older backups: v1 has no hero and v1/v2 have no settings. For those, the current hero and/or
 * settings stay as they are (the preview says so).
 */
class RestoreEngine(
    private val stores: SaveStores,
    private val dir: File,
    private val isTestApp: Boolean,
    private val appVersion: String,
    /** The same clean-up the app applies when it loads a hero (renamed/removed stickers). */
    private val normalizeHero: (RpgState) -> RpgState = { it },
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Tests only: called at each step ("journal-written", "committed") so a kill can be simulated there. */
    private val checkpoint: (String) -> Unit = {},
    /** Closeout F02: shared by every engine of one app (see [SaveGate]). */
    private val gate: SaveGate = SaveGate(),
) {
    /**
     * The restore notes. [committed] is set only after the restored save was read back and matched the backup,
     * so a restore that was killed right after that point is finished on the next start, not undone.
     */
    @Serializable
    data class Journal(
        val safetyCopy: String, val startedAt: Long, val committed: Boolean = false,
        /**
         * B04b closeout: the changes that were waiting to be sent when the restore started. Device-only (the journal is
         * never exported); put back with the safety copy if the restore is undone, so none of them is lost.
         */
        val outbox: List<com.hobbies.tracker.data.OutboxEntry> = emptyList(),
    )

    private val journalJson = Json { ignoreUnknownKeys = true }
    private val journal get() = File(dir, JOURNAL)

    fun restoreInProgress(): Boolean = journal.exists()

    /** The safety copy the restore notes point to: it must never be pruned while they exist. */
    fun protectedCopy(): String? = if (!journal.exists()) null
        else runCatching { journalJson.decodeFromString(Journal.serializer(), journal.readText()).safetyCopy }.getOrNull()

    private class Reading(
        val items: List<Item>, val logs: List<LogEntry>, val hero: RpgState, val settings: PortableSettings, val dayRuleAt: Long, val ui: String?,
        val library: List<com.hobbies.tracker.pictures.PictureEntry>,
        val story: com.hobbies.tracker.story.StoryState,
        val packs: com.hobbies.tracker.rpg.CardPacks.Registry,
    ) {
        val fp by lazy {
            BackupFormat.fingerprint(items, logs, hero, settings) + ":" + dayRuleAt + ":" + ui + ":" +
                com.hobbies.tracker.pictures.PictureManifest.fingerprint(library) + ":" + com.hobbies.tracker.story.StoryBackup.fingerprint(story) + ":" +
                com.hobbies.tracker.rpg.CardPacks.fingerprint(packs)
        }
    }

    private suspend fun readAll() = Reading(stores.readItems(), stores.readLogs(), stores.readHero(), stores.readSettings(), stores.readDayRuleAt(),
        stores.readUi(), stores.readLibrary(), stores.readStory(), stores.readPacks())

    /**
     * Builds a sealed v3 backup of what's on the phone now. The three stores can't be read in one transaction, so
     * everything is read twice: only when both readings are identical is the save known to be one consistent moment
     * (nothing changed while it was being read). Otherwise it waits briefly and tries again.
     */
    /**
     * A backup of the whole save (closeout F01/F02): taken inside the save gate, so never during a restore or recovery,
     * after every ready picture's file was checked.
     */
    suspend fun snapshot(): BackupData = gate.locked {
        stores.checkPictureFiles()
        snapshotNow()
    }

    /** The restore's own safety copy: inside the restore, as the save is (no picture check, never depends on files). */
    private suspend fun snapshotNow(): BackupData {
        repeat(SNAPSHOT_TRIES) { attempt ->
            val a = readAll()
            val b = readAll()
            if (a.fp == b.fp) return BackupFormat.make(b.items, b.logs, b.hero, b.settings, isTestApp, appVersion, clock(),
                BackupFormat.dayRuleExtras(b.dayRuleAt) + BackupFormat.opsExtras(stores.readOps()) + BackupFormat.uiExtras(b.ui) +
                    BackupFormat.libraryExtras(b.library) + BackupFormat.privateBoxExtras(stores.readPrivatePointer()) +
                    BackupFormat.storyExtras(b.story) + BackupFormat.packsExtras(b.packs))
            if (attempt < SNAPSHOT_TRIES - 1) kotlinx.coroutines.delay(150L * (attempt + 1))
        }
        throw IllegalStateException("Your save kept changing while the backup was being made. Try again in a moment.")
    }

    /**
     * [afterCommit] (P4-02, D98; Hobbies Test hooks only, the real app never passes it): runs once after a restore that
     * was checked and committed, before this call returns, so still inside the caller's restore guard. Tests read the
     * exact committed save there, before anything else (the screen's clean-up of not-yet-shown moments) may touch it.
     * It can't change the outcome: a failure in it is ignored.
     */
    suspend fun restore(data: BackupData, afterCommit: (suspend () -> Unit)? = null): RestoreResult = gate.locked { restoreNow(data, afterCommit) }

    private suspend fun restoreNow(data: BackupData, afterCommit: (suspend () -> Unit)?): RestoreResult {
        dir.mkdirs()
        if (journal.exists()) return RestoreResult.NotStarted("An earlier restore still needs to be finished. Restart the app first.")
        // 0. P4-12a (D153): every picture file the backup needs must be on this phone, checked, before anything changes.
        //    Missing files are copied in from the backup folder's picture copies; any problem stops here, nothing changed.
        val pictures = try { BackupFormat.libraryOf(data) } catch (e: Exception) {
            return RestoreResult.NotStarted("The pictures list in this backup is damaged, so nothing was changed.")
        }
        try { BackupFormat.storyOf(data) } catch (e: Exception) {
            return RestoreResult.NotStarted("The story in this backup is damaged, so nothing was changed.")
        }
        val packsIn = try { BackupFormat.packsOf(data) } catch (e: Exception) {
            return RestoreResult.NotStarted("The card packs in this backup are damaged, so nothing was changed.")
        }
        // ChatGPT F06: the packs and their pictures must agree (checked for every caller, before anything is written).
        BackupFormat.packPicturesProblem(packsIn, pictures)?.let {
            return RestoreResult.NotStarted("The card packs in this backup don't match its pictures, so nothing was changed.")
        }
        // D380 closeout F04: also here, before anything is written (the screens check first; this holds for every caller).
        BackupCheck.settingsProblem(data)?.let { return RestoreResult.NotStarted("$it Nothing was changed.") }
        if (pictures != null) {
            val problem = try { stores.preparePictures(pictures) } catch (e: Exception) { e.message ?: "error" }
            if (problem != null) return RestoreResult.NotStarted("Its pictures aren't all available, so nothing was changed: $problem")
            checkpoint("pictures-prepared")
        }
        // 1. Safety copy, checked.
        val safetyName = "before-restore-${clock()}.json"
        val safety = try {
            val snap = snapshotNow()
            LocalFiles.writeVerified(File(dir, safetyName), BackupFormat.encode(snap), isTestApp)
            snap
        } catch (e: Exception) {
            return RestoreResult.NotStarted("Couldn't make a safety copy first, so nothing was changed (${e.message ?: "error"}).")
        }
        // 2. Journal (with the changes still waiting to be sent: the way back includes them).
        val started = clock()
        val pending = try { stores.readOutbox() } catch (e: Exception) {
            return RestoreResult.NotStarted("Couldn't prepare the restore, so nothing was changed (${e.message ?: "error"}).")
        }
        try {
            LocalFiles.writeAtomic(journal, journalJson.encodeToString(Journal.serializer(), Journal(safetyName, started, outbox = pending)))
        } catch (e: Exception) {
            return RestoreResult.NotStarted("Couldn't prepare the restore, so nothing was changed (${e.message ?: "error"}).")
        }
        checkpoint("journal-written")
        // 3 + 4. Apply and check, then mark it finished before the notes are removed.
        return try {
            applyExactly(data, safety)
            // ChatGPT P4-SAFE F01: the floors first (durable, only ever raised), so a kill after the commit point can never
            // leave the restored hero without them; a failure here rolls the whole restore back.
            // Phase 6 audit F02: every title/session number the restored hero and story still name (claimed or not), so a
            // new title can never take the number of a deleted one that kept media cards, a list, a companion or an arc.
            val (itemFloor, logFloor) = com.hobbies.tracker.rpg.HeroIdRefs.floors(stores.readHero(), stores.readStory())
            stores.raiseIdFloors(itemFloor, logFloor)
            checkpoint("floors-raised")
            LocalFiles.writeAtomic(journal, journalJson.encodeToString(Journal.serializer(), Journal(safetyName, started, committed = true)))
            checkpoint("committed")
            journal.delete()
            if (afterCommit != null) runCatching { afterCommit() }
            RestoreResult.Restored(safetyName)
        } catch (e: Exception) {
            try {
                applyExactly(safety, safety)
                stores.clearRestoreMark()
                stores.putBackOutbox(pending)
                checkpoint("rolled-back")
                journal.delete()
                RestoreResult.RolledBack(e.message ?: "error", safetyName)
            } catch (e2: Exception) {
                RestoreResult.NeedsRecovery("${e.message ?: "error"}; putting it back failed too: ${e2.message ?: "error"}")
            }
        }
    }

    /** After an interrupted restore: puts the safety copy back. Returns null when there was nothing to do. */
    suspend fun recoverIfNeeded(): RestoreResult? = gate.locked { recoverNow() }

    private suspend fun recoverNow(): RestoreResult? {
        if (!journal.exists()) return null
        val j = runCatching { journalJson.decodeFromString(Journal.serializer(), journal.readText()) }.getOrNull()
            ?: return RestoreResult.NeedsRecovery("The restore notes are unreadable.")
        // The restore had already been checked and finished; only removing the notes was left.
        if (j.committed) {
            journal.delete()
            return RestoreResult.Restored(j.safetyCopy)
        }
        val text = runCatching { File(dir, j.safetyCopy).readText() }.getOrNull()
            ?: return RestoreResult.NeedsRecovery("The safety copy ${j.safetyCopy} is missing.")
        val ok = BackupCheck.inspect(text, isTestApp) as? Inspection.Ok
            ?: return RestoreResult.NeedsRecovery("The safety copy ${j.safetyCopy} is damaged.")
        return try {
            applyExactly(ok.data, ok.data)
            // P4-07 round 2 (D-F3): the phone's own save is back, so no restore mark (D142) stays for it.
            stores.clearRestoreMark()
            stores.putBackOutbox(j.outbox)
            journal.delete()
            RestoreResult.RolledBack("The app was closed during a restore", j.safetyCopy)
        } catch (e: Exception) {
            RestoreResult.NeedsRecovery(e.message ?: "error")
        }
    }

    /**
     * Writes [data] into the stores and checks the result. [fallback] supplies the hero and settings
     * when [data] (an older backup) has none.
     */
    private suspend fun applyExactly(data: BackupData, fallback: BackupData) {
        val hero = (data.rpg ?: fallback.rpg)?.let { normalizeHero(BackupFormat.decodeHero(it)) }
        // Settings a backup doesn't mention keep their current value.
        val settings = (data.settings ?: fallback.settings)?.over(stores.readSettings())
        // B04a: the switch-over moment of a hero-less save travels in `extras` (older backups: the current one stays).
        val dayRuleAt = BackupFormat.dayRuleAtOf(data) ?: BackupFormat.dayRuleAtOf(fallback)
        // B12: the look travels in `extras.ui` too (older backups: the current look stays).
        val ui = BackupFormat.uiOf(data) ?: BackupFormat.uiOf(fallback)
        stores.replaceItemsAndLogs(data.items, data.logs)
        BackupFormat.opsOf(data)?.let { stores.addOps(it) }
        if (settings != null) stores.writeSettings(settings)
        // P4-07 closeout (finding 6): only a hero that the backup really carries is imported (a rollback or a recovery
        // passes the phone's own save as both, and a hero-less backup keeps the phone's hero).
        if (hero != null) stores.writeHero(hero, imported = data !== fallback && data.rpg != null)
        if (dayRuleAt != null) stores.writeDayRuleAt(dayRuleAt)
        if (ui != null) stores.writeUi(ui)
        // P4-12a (D153): the picture rows. A backup from before format 14 says nothing about pictures: the phone's stay
        // exactly as they are (not even rewritten). A rollback or recovery passes the safety copy (format 14), so the
        // phone's own picture rows always come back with it.
        val packs = BackupFormat.packsOf(data)
        // P5-14b review A-F1: a backup from before format 26 says nothing about card packs, so the phone keeps its packs;
        // their picture rows (refs only `cpk:`) stay with them, or a later backup would carry the packs without their art.
        val library = BackupFormat.libraryOf(data)?.let { l ->
            if (packs != null) l else {
                val have = l.map { it.assetId to it.version }.toSet()
                l + stores.readLibrary().filter { e -> e.refs.isNotEmpty() && e.refs.all { it.startsWith("cpk:") } && (e.assetId to e.version) !in have }
            }
        }
        if (library != null) stores.replaceLibrary(library)
        // P5-01 (D170): the story canon, exactly. A backup from before format 16 holds no story: the story goes back to
        // empty, keeping only the moment it was switched on, so owed chapters are rebuilt from the restored hero's
        // triggers after it (Story.reconcile, after the restore). A rollback or recovery passes the safety copy (format 16).
        // P6-01a turn 2 (D448): the engine's scene clock is kept the same way (it is a switch-on moment, like storyFrom).
        // P6-04a (D247/D403): memories this phone deleted are deleted again (ids and event refs from the device list kept
        // outside the save); everything else is the backup's canon exactly. A pre-format-28 story holds no memories.
        val story = com.hobbies.tracker.story.Memories.applyTombstones(
            BackupFormat.storyOf(data) ?: stores.readStory().let { com.hobbies.tracker.story.StoryState(storyFrom = it.storyFrom, scenesFrom = it.scenesFrom) },
            stores.memoryTombstones(),
        )
        stores.replaceStory(story)
        // P5-14b (D475): the card packs, exactly. A backup from before format 26 says nothing about packs: the phone's stay
        // as they are (not even rewritten). A rollback or recovery passes the safety copy (format 26), so the phone's own
        // packs always come back with it.
        if (packs != null) stores.replacePacks(packs)
        checkpoint("stores-written")
        val expected = BackupFormat.fingerprint(data.items, data.logs, hero, settings)
        val actual = BackupFormat.fingerprint(stores.readItems(), stores.readLogs(), stores.readHero(), stores.readSettings())
        if (expected != actual) throw IllegalStateException("The restored save didn't match the backup when checked.")
        if (dayRuleAt != null && stores.readDayRuleAt() != dayRuleAt) throw IllegalStateException("The restored save didn't match the backup when checked.")
        if (ui != null && stores.readUi() != ui) throw IllegalStateException("The restored save didn't match the backup when checked.")
        // P6-04a (ChatGPT F01): the tombstone list only grows; the store applied the newest one in its own lock, so the
        // check uses the list as it is now (a forget finished during this restore is kept, never undone).
        if (com.hobbies.tracker.story.StoryBackup.fingerprint(stores.readStory()) !=
            com.hobbies.tracker.story.StoryBackup.fingerprint(com.hobbies.tracker.story.Memories.applyTombstones(story, stores.memoryTombstones())))
            throw IllegalStateException("The restored story didn't match the backup when checked.")
        if (packs != null && com.hobbies.tracker.rpg.CardPacks.fingerprint(stores.readPacks()) != com.hobbies.tracker.rpg.CardPacks.fingerprint(packs))
            throw IllegalStateException("The restored card packs didn't match the backup when checked.")
        if (library != null) {
            if (com.hobbies.tracker.pictures.PictureManifest.fingerprint(stores.readLibrary()) != com.hobbies.tracker.pictures.PictureManifest.fingerprint(library))
                throw IllegalStateException("The restored pictures didn't match the backup when checked.")
            // The files are checked only for a real restore (they were prepared and checked in step 0). The way back (a
            // rollback or a recovery passes the phone's own safety copy as both) puts the rows back exactly and never
            // depends on files: restores never change or remove a picture file, so the files are as they were before, and
            // a file that was already damaged then is found by the library's own check (BROKEN, P4-11), not here
            // (review round 1, A-F1 / B-H1: otherwise one bad file could keep the app in "needs recovery" for good).
            if (data !== fallback)
                stores.pictureFilesProblem(library)?.let { throw IllegalStateException("The restored pictures didn't pass their check: $it") }
        }
    }

    companion object {
        const val JOURNAL = "restore-journal.json"
        const val SNAPSHOT_TRIES = 5
    }
}

/**
 * Writing files in the app's own folder safely: temp file, flushed to the disk, read back, checked, then renamed.
 * [open] is only replaced in tests, to simulate a full disk or a revoked permission.
 */
object LocalFiles {
    @Volatile var open: (File) -> java.io.OutputStream = { java.io.FileOutputStream(it) }
    /** D380 closeout F01: the plain rename and the atomic replace, only swapped in tests (forced failures). */
    @Volatile internal var rename: (File, File) -> Boolean = { from, to -> from.renameTo(to) }
    /** java.nio.file needs API 26 = this app's minSdk. ATOMIC_MOVE: the target is either the old or the new file. */
    @Volatile internal var atomicMove: (File, File) -> Unit = { from, to ->
        java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    private fun writeDurably(f: File, text: String) {
        open(f).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            (out as? java.io.FileOutputStream)?.fd?.sync()
        }
    }

    private fun replace(tmp: File, target: File) {
        if (!rename(tmp, target)) {
            // D380: never delete the target first (a crash in between would leave no file); one atomic replace instead.
            // If that fails too, the old target stays exactly as it was and the checked temp file stays.
            try { atomicMove(tmp, target) } catch (e: Exception) { throw IllegalStateException("Couldn't save ${target.name}.", e) }
        }
    }

    fun writeAtomic(target: File, text: String) {
        val tmp = File(target.path + ".tmp")
        try {
            writeDurably(tmp, text)
            if (tmp.readText() != text) throw IllegalStateException("The file didn't save correctly.")
        } catch (e: Exception) { tmp.delete(); throw e }
        replace(tmp, target)
    }

    /** Like [writeAtomic], and the file must also pass every backup check before it counts. */
    fun writeVerified(target: File, text: String, isTestApp: Boolean) {
        val tmp = File(target.path + ".tmp")
        try {
            writeDurably(tmp, text)
            if (BackupCheck.inspect(tmp.readText(), isTestApp) !is Inspection.Ok) throw IllegalStateException("The new backup didn't pass its check.")
        } catch (e: Exception) { tmp.delete(); throw e }
        replace(tmp, target)
    }
}

package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.BoxPointer
import com.hobbies.tracker.privatebox.BoxResult
import com.hobbies.tracker.privatebox.PrivateBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * P4-12b (D159): the two explicit recoveries. A game restore never touches the private box unless the owner also chose
 * "Restore game and private box"; a private box restore never touches the game save, the hero or the finance journal.
 */
object BoxRestore {
    /** What the restore preview says about a backup's box part, and whether the combined choice is offered. */
    data class Offer(val line: String, val canCombine: Boolean, val pointer: BoxPointer?)

    fun offer(c: Context, data: BackupData): Offer? {
        val p = BackupFormat.privateBoxOf(data) ?: return null
        if (!PrivateBox.visible(c)) return null
        // A real-app backup restored into Hobbies Test: its box copy belongs to the real app and is never opened here.
        if (BuildConfig.IS_TEST && data.environment == BackupFormat.ENV_PRODUCTION)
            return Offer("This backup also has a private box copy from the real app. Only the game is restored here.", false, null)
        return Offer("This backup also has a private box copy. By default only the game is restored and the private box on this phone stays exactly as it is.", true, p)
    }

    /**
     * Combined restore, step 1, BEFORE the game restore commits: find, open (with [code] if this phone doesn't have the key)
     * and check the box copy. A failure here means nothing is restored at all.
     */
    suspend fun prepare(c: Context, pointer: BoxPointer, code: String?): BoxEngine.Prep = withContext(Dispatchers.IO) {
        PrivateBox.prepare(c, pointer, runCatching { Backups.chosenFolder(c) }.getOrNull(), code?.takeIf { it.isNotBlank() })
    }

    suspend fun commit(c: Context, p: BoxEngine.Prepared): BoxResult = withContext(Dispatchers.IO) { PrivateBox.commit(c, p) }

    /** Every box pointer the game backups kept on this phone carry (their order doesn't matter: the run decides). */
    fun localPointers(c: Context): List<BoxPointer> = Backups.dir(c).listFiles().orEmpty()
        .filter { it.name.endsWith(".json") && (it.name.startsWith("hobbies-") || it.name.startsWith("before-")) }
        .mapNotNull { f: File -> runCatching { BackupFormat.privateBoxOf(BackupFormat.decode(Backups.readLimited(f.inputStream()))) }.getOrNull() }
        .distinct()

    /**
     * ChatGPT P4-SAFE F03: the box the newest checked game backup on this phone points to (by the backups' own creation
     * times), or null. Only this box may be restored without the BOX-E47 "another box" choice.
     */
    fun newestBackupBox(c: Context): String? = BoxEngine.newestBox(Backups.dir(c).listFiles().orEmpty()
        .filter { it.name.endsWith(".json") && (it.name.startsWith("hobbies-") || it.name.startsWith("before-")) }
        .mapNotNull { f: File ->
            runCatching {
                val ok = BackupCheck.inspect(Backups.readLimited(f.inputStream()), BuildConfig.IS_TEST) as? Inspection.Ok ?: return@runCatching null
                ok.data.createdAt to BackupFormat.privateBoxOf(ok.data)
            }.getOrNull()
        })

    /** Before "Switch on": an earlier box exists (a local backup points to one, or the folder has a copy). */
    suspend fun hasEarlierCopy(c: Context): Boolean = withContext(Dispatchers.IO) {
        PrivateBox.hasEarlierCopy(c, localPointers(c), runCatching { Backups.chosenFolder(c) }.getOrNull())
    }

    /**
     * "Restore private box" on its own: the newest copy (by backup run) that opens, among the ones the local backups point to,
     * the phone's copies and the backup folder (a new phone); damaged copies are skipped. Opened with this phone's key or
     * [code], then committed. The result names the run it came from.
     */
    suspend fun restoreLatest(c: Context, code: String?, allowOlderKey: Boolean = false): BoxResult = withContext(Dispatchers.IO) {
        val folder = runCatching { Backups.chosenFolder(c) }.getOrNull()
        val prep = PrivateBox.prepareBest(c, localPointers(c), folder, code?.takeIf { it.isNotBlank() }, allowOlderKey, newestBackupBox(c))
        when (prep) {
            is BoxEngine.Prep.Failed -> prep.result
            is BoxEngine.Prep.Ready -> PrivateBox.commit(c, prep.prepared)
        }
    }
}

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

    /** The pointer of the newest backup kept on this phone that has one, or null. */
    fun newestLocalPointer(c: Context): BoxPointer? = Backups.dir(c).listFiles().orEmpty()
        .filter { it.name.endsWith(".json") && (it.name.startsWith("hobbies-") || it.name.startsWith("before-")) }
        .sortedByDescending { it.lastModified() }
        .firstNotNullOfOrNull { f: File -> runCatching { BackupFormat.privateBoxOf(BackupFormat.decode(Backups.readLimited(f.inputStream()))) }.getOrNull() }

    /**
     * "Restore private box" on its own: the copy the newest local backup points to (else the newest copy in the backup
     * folder: a new phone), opened with this phone's key or [code], then committed.
     */
    suspend fun restoreLatest(c: Context, code: String?): BoxResult = withContext(Dispatchers.IO) {
        val folder = runCatching { Backups.chosenFolder(c) }.getOrNull()
        val typed = code?.takeIf { it.isNotBlank() }
        val prep = newestLocalPointer(c)?.let { PrivateBox.prepare(c, it, folder, typed) }
            ?.takeUnless { it is BoxEngine.Prep.Failed && it.result.code == "BOX-E41" }
            ?: PrivateBox.prepareNewest(c, folder, typed)
        when (prep) {
            is BoxEngine.Prep.Failed -> prep.result
            is BoxEngine.Prep.Ready -> PrivateBox.commit(c, prep.prepared)
        }
    }
}

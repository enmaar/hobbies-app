package com.hobbies.tracker.pictures

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import com.hobbies.tracker.generation.GenJobDao
import com.hobbies.tracker.generation.GenJobRow
import com.hobbies.tracker.generation.LIBRARY_MIGRATION_1_2

/**
 * P4-11 (D152): the picture library's own database `library.db` (schema v1, v2 since P4-13a; exported in `app/schemas/`). It is separate
 * from `hobbies.db` (which stays at version 7), not in the Hobbies backup (P4-12 adds that) and left out of Android's
 * own backup. Rows are permanent: the only DELETE in [LibraryDao] is [LibraryDao.replaceAllForRestore], the one
 * transaction of an exact restore (P4-12a, D153), which replaces every row with the backup's while the library is paused
 * (the replaced rows stay in the restore's safety copy; no picture file is ever deleted).
 */
@Entity(tableName = "asset_versions", primaryKeys = ["assetId", "version"], indices = [Index("sha256"), Index("state")])
data class AssetVersionRow(
    val assetId: String,
    val version: Int,
    val kind: String,
    val sha256: String,
    val bytes: Long,
    val mime: String,
    val width: Int,
    val height: Int,
    val source: String,
    val provider: String?,
    val model: String?,
    val promptVersion: Int?,
    val jobRef: String?,
    val createdAt: Long,
    val spoiler: String?,
    val revealed: Boolean,
    val canonical: Boolean,
    val state: String,
    val attempts: Int,
    val lastError: String?,
    val verifiedAt: Long?,
)

/** Who owns a version (entitlement / ledger entry IDs). One row per owner; never merged by dedup. */
@Entity(tableName = "asset_refs", primaryKeys = ["assetId", "version", "ref"])
data class AssetRefRow(val assetId: String, val version: Int, val ref: String)

/** What happened (register, ready, failed, stale, broken…): the library's own audit trail. */
@Entity(tableName = "library_events")
data class LibraryEventRow(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val at: Long,
    val kind: String,
    val assetKey: String,
    val detail: String,
)

@Dao
abstract class LibraryDao {
    @Query("SELECT * FROM asset_versions WHERE assetId = :id AND version = :version") abstract suspend fun row(id: String, version: Int): AssetVersionRow?
    @Query("SELECT * FROM asset_versions ORDER BY createdAt, assetId, version") abstract suspend fun rows(): List<AssetVersionRow>
    @Query("SELECT ref FROM asset_refs WHERE assetId = :id AND version = :version ORDER BY ref") abstract suspend fun refs(id: String, version: Int): List<String>
    @Query("SELECT * FROM asset_refs") abstract suspend fun allRefs(): List<AssetRefRow>
    @Insert(onConflict = OnConflictStrategy.ABORT) abstract suspend fun insertRow(r: AssetVersionRow)
    @Insert(onConflict = OnConflictStrategy.IGNORE) abstract suspend fun insertRefs(r: List<AssetRefRow>): List<Long>
    @Query("UPDATE asset_versions SET state = :state, attempts = :attempts, lastError = :err, verifiedAt = :verifiedAt WHERE assetId = :id AND version = :version")
    abstract suspend fun setState(id: String, version: Int, state: String, attempts: Int, err: String?, verifiedAt: Long?)
    @Query("UPDATE asset_versions SET revealed = :revealed WHERE assetId = :id AND version = :version")
    abstract suspend fun setRevealed(id: String, version: Int, revealed: Boolean)
    @Insert abstract suspend fun event(e: LibraryEventRow)
    @Query("SELECT * FROM library_events ORDER BY seq DESC LIMIT :n") abstract suspend fun events(n: Int): List<LibraryEventRow>

    @Query("DELETE FROM asset_refs") abstract suspend fun clearRefsForRestore()
    @Query("DELETE FROM asset_versions") abstract suspend fun clearRowsForRestore()

    /** P4-12a (D153): an exact restore's picture rows, all or nothing. Called only by [RoomLibraryStore.replaceAllForRestore]. */
    @Transaction
    open suspend fun replaceAllForRestore(rows: List<AssetVersionRow>, refs: List<AssetRefRow>) {
        clearRefsForRestore(); clearRowsForRestore()
        rows.forEach { insertRow(it) }
        insertRefs(refs)
    }

    @Query("DELETE FROM asset_refs WHERE assetId = :id AND version = :version") abstract suspend fun deleteRefsOf(id: String, version: Int)
    @Query("DELETE FROM asset_versions WHERE assetId = :id AND version = :version") abstract suspend fun deleteRowOf(id: String, version: Int)

    /**
     * P5-14b ChatGPT F08: takes away one row that an unfinished card pack install added, only while it is still exactly that
     * row (same picture, owned by that one card and nothing else). Called only by [RoomLibraryStore.removeUncommitted].
     */
    @Transaction
    open suspend fun removeIfOnly(id: String, version: Int, sha256: String, ref: String): Boolean {
        val r = row(id, version) ?: return false
        if (r.sha256 != sha256 || refs(id, version) != listOf(ref)) return false
        deleteRefsOf(id, version); deleteRowOf(id, version)
        return true
    }

    @Transaction
    open suspend fun insertWithRefs(r: AssetVersionRow, refs: List<AssetRefRow>) { insertRow(r); insertRefs(refs) }
}

/**
 * Schema v2 (P4-13a, D154): adds the generation queue's table `gen_jobs` ([com.hobbies.tracker.generation.GenJobRow])
 * by [com.hobbies.tracker.generation.LIBRARY_MIGRATION_1_2]; the picture tables are untouched. No destructive fallback:
 * a database that can't be migrated stops the library instead of being emptied.
 */
@Database(entities = [AssetVersionRow::class, AssetRefRow::class, LibraryEventRow::class, GenJobRow::class], version = 2, exportSchema = true)
abstract class LibraryDatabase : RoomDatabase() {
    abstract fun dao(): LibraryDao
    abstract fun genJobs(): GenJobDao

    companion object {
        const val NAME = "library.db"
        fun build(c: Context): LibraryDatabase =
            Room.databaseBuilder(c, LibraryDatabase::class.java, NAME).addMigrations(LIBRARY_MIGRATION_1_2).build()
    }
}

/**
 * P4-11 review B-F7 (P4-12a): a state written by a newer build reads as QUEUED (owned, will be checked and downloaded
 * again) instead of throwing.
 */
internal fun stateOf(s: String): DownloadState = DownloadState.entries.firstOrNull { it.name == s } ?: DownloadState.QUEUED

/** [LibraryStore] on the Room database. */
class RoomLibraryStore(private val dao: LibraryDao) : LibraryStore {
    private suspend fun AssetVersionRow.toAsset() = AssetVersion(
        assetId, version, kind, sha256, bytes, mime, width, height, source, provider, model, promptVersion, jobRef, createdAt,
        spoiler, revealed, canonical, stateOf(state), attempts, lastError, verifiedAt, dao.refs(assetId, version).toSet(),
    )

    override suspend fun get(assetId: String, version: Int) = dao.row(assetId, version)?.toAsset()
    override suspend fun all(): List<AssetVersion> {
        val refs = dao.allRefs().groupBy({ it.assetId to it.version }, { it.ref })
        return dao.rows().map { r ->
            AssetVersion(r.assetId, r.version, r.kind, r.sha256, r.bytes, r.mime, r.width, r.height, r.source, r.provider, r.model,
                r.promptVersion, r.jobRef, r.createdAt, r.spoiler, r.revealed, r.canonical, stateOf(r.state), r.attempts,
                r.lastError, r.verifiedAt, refs[r.assetId to r.version].orEmpty().toSet())
        }
    }
    private fun rowOf(v: AssetVersion) = AssetVersionRow(v.assetId, v.version, v.kind, v.sha256, v.bytes, v.mime, v.width, v.height,
        v.source, v.provider, v.model, v.promptVersion, v.jobRef, v.createdAt, v.spoiler, v.revealed, v.canonical, v.state.name, v.attempts,
        v.lastError, v.verifiedAt)

    override suspend fun insert(v: AssetVersion) = dao.insertWithRefs(rowOf(v), v.refs.map { AssetRefRow(v.assetId, v.version, it) })

    override suspend fun removeUncommitted(assetId: String, version: Int, sha256: String, ref: String) =
        dao.removeIfOnly(assetId, version, sha256, ref)
    override suspend fun replaceAllForRestore(rows: List<AssetVersion>) =
        dao.replaceAllForRestore(rows.map { rowOf(it) }, rows.flatMap { v -> v.refs.map { AssetRefRow(v.assetId, v.version, it) } })
    override suspend fun addRefs(assetId: String, version: Int, refs: Set<String>) =
        dao.insertRefs(refs.map { AssetRefRow(assetId, version, it) }).count { it != -1L }
    override suspend fun setState(assetId: String, version: Int, state: DownloadState, attempts: Int, lastError: String?, verifiedAt: Long?) =
        dao.setState(assetId, version, state.name, attempts, lastError, verifiedAt)
    override suspend fun setRevealed(assetId: String, version: Int, revealed: Boolean) = dao.setRevealed(assetId, version, revealed)
    override suspend fun event(at: Long, kind: String, key: String, detail: String) = dao.event(LibraryEventRow(at = at, kind = kind, assetKey = key, detail = detail))
}

package com.hobbies.tracker.generation

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.withTransaction
import com.hobbies.tracker.pictures.LibraryDao
import com.hobbies.tracker.pictures.LibraryDatabase
import com.hobbies.tracker.pictures.LibraryEventRow

/** One line of the queue's audit trail (kept in the library's `library_events`, kind `gen-…`). */
data class GenEvent(val at: Long, val kind: String, val key: String, val detail: String)

/**
 * P4-13a (D154): where the queue keeps its jobs. Rows are never deleted (a finished job stays as its own record). A job
 * change and its event row are written in ONE transaction (both or neither).
 */
interface JobStore {
    suspend fun all(): List<GenJob>
    suspend fun get(jobId: String): GenJob?
    suspend fun byRequest(requestKey: String): GenJob?
    /** False when a job for the same request (same request key) is already there: planning is idempotent. */
    suspend fun insert(j: GenJob, event: GenEvent): Boolean
    suspend fun update(j: GenJob, event: GenEvent?)
    /** An event that changes no job (a refused request, a refused answer). */
    suspend fun event(e: GenEvent)
}

/**
 * The queue's table in the picture library's database `library.db` (schema v2, [LIBRARY_MIGRATION_1_2]). Not in the
 * Hobbies backup (D154: a restore of ANOTHER save makes its jobs stale; a restore of the same save keeps them, and the
 * queue stores their pictures again if the restore removed the rows; the journal, not the phone, keeps what was spent). Every column
 * is a plain value the queue wrote itself; no secret, no prompt text.
 */
@Entity(tableName = "gen_jobs", indices = [Index(value = ["requestKey"], unique = true), Index("state")])
data class GenJobRow(
    @PrimaryKey val jobId: String,
    val requestKey: String,
    val category: String,
    val targetAsset: String,
    val targetVersion: Int,
    val entitlementRef: String,
    val history: String,
    val identityVersion: Int,
    val canonVersion: Int,
    val profile: String,
    val ordinal: Int,
    val privacy: String,
    val route: String,
    val priority: Int,
    val attempt: Int,
    val state: String,
    val createdAt: Long,
    val updatedAt: Long,
    val answer: String?,
    val reason: String?,
    val intent: String?,
    val charged: Boolean,
    val assetSha: String?,
    val assetBytes: Long?,
    val assetMime: String?,
    val assetWidth: Int?,
    val assetHeight: Int?,
    val assetSource: String?,
    val assetProvider: String?,
    val assetModel: String?,
    val assetPromptVersion: Int?,
    val receiptSeq: Long?,
    val receiptSpent: Long?,
    val storedVersion: Int?,
)

@Dao
interface GenJobDao {
    @Query("SELECT * FROM gen_jobs ORDER BY createdAt, jobId") suspend fun all(): List<GenJobRow>
    @Query("SELECT * FROM gen_jobs WHERE jobId = :id") suspend fun get(id: String): GenJobRow?
    @Query("SELECT * FROM gen_jobs WHERE requestKey = :k") suspend fun byRequest(k: String): GenJobRow?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(r: GenJobRow): Long
    @Update suspend fun update(r: GenJobRow)
}

/** library.db v1 -> v2: adds the queue's table only. Every picture row, owner and event stays exactly as it was. */
val LIBRARY_MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `gen_jobs` (`jobId` TEXT NOT NULL, `requestKey` TEXT NOT NULL, `category` TEXT NOT NULL, " +
                "`targetAsset` TEXT NOT NULL, `targetVersion` INTEGER NOT NULL, `entitlementRef` TEXT NOT NULL, `history` TEXT NOT NULL, " +
                "`identityVersion` INTEGER NOT NULL, `canonVersion` INTEGER NOT NULL, `profile` TEXT NOT NULL, `ordinal` INTEGER NOT NULL, " +
                "`privacy` TEXT NOT NULL, `route` TEXT NOT NULL, `priority` INTEGER NOT NULL, `attempt` INTEGER NOT NULL, `state` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `answer` TEXT, `reason` TEXT, `intent` TEXT, `charged` INTEGER NOT NULL, " +
                "`assetSha` TEXT, `assetBytes` INTEGER, `assetMime` TEXT, `assetWidth` INTEGER, `assetHeight` INTEGER, `assetSource` TEXT, " +
                "`assetProvider` TEXT, `assetModel` TEXT, `assetPromptVersion` INTEGER, `receiptSeq` INTEGER, `receiptSpent` INTEGER, " +
                "`storedVersion` INTEGER, PRIMARY KEY(`jobId`))"
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_gen_jobs_requestKey` ON `gen_jobs` (`requestKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_gen_jobs_state` ON `gen_jobs` (`state`)")
    }
}

internal fun GenJob.toRow() = GenJobRow(
    jobId, requestKey, category, targetAsset, targetVersion, entitlementRef, history, identityVersion, canonVersion, profile, ordinal,
    privacy.name, route, priority, attempt, state.name, createdAt, updatedAt, answer, reason, intent, charged,
    asset?.sha256, asset?.bytes, asset?.mime, asset?.width, asset?.height, asset?.source, asset?.provider, asset?.model, asset?.promptVersion,
    receipt?.journalSeq, receipt?.spentCents, storedVersion,
)

internal fun GenJobRow.toJob() = GenJob(
    jobId, category, targetAsset, targetVersion, entitlementRef, history, identityVersion, canonVersion, profile, ordinal,
    // A privacy value a newer build wrote reads as PRIVATE (never sent) rather than ORDINARY.
    GenPrivacy.entries.firstOrNull { it.name == privacy } ?: GenPrivacy.PRIVATE,
    route, priority, attempt, GenState.of(state), createdAt, updatedAt, answer, reason, intent, charged,
    if (assetSha != null && assetBytes != null && assetMime != null && assetWidth != null && assetHeight != null && assetSource != null)
        GenAsset(assetSha, assetBytes, assetMime, assetWidth, assetHeight, assetSource, assetProvider, assetModel, assetPromptVersion) else null,
    if (receiptSeq != null && receiptSpent != null) GenReceipt(receiptSeq, receiptSpent) else null,
    storedVersion,
)

/** [JobStore] on Room; events go to the library's own audit trail (kind `gen-…`), in the same transaction. */
class RoomJobStore(private val db: LibraryDatabase) : JobStore {
    private val dao = db.genJobs()
    private val lib: LibraryDao = db.dao()
    private fun row(e: GenEvent) = LibraryEventRow(at = e.at, kind = e.kind, assetKey = e.key, detail = e.detail)
    override suspend fun all() = dao.all().map { it.toJob() }
    override suspend fun get(jobId: String) = dao.get(jobId)?.toJob()
    override suspend fun byRequest(requestKey: String) = dao.byRequest(requestKey)?.toJob()
    override suspend fun insert(j: GenJob, event: GenEvent): Boolean = db.withTransaction {
        (dao.insert(j.toRow()) != -1L).also { if (it) lib.event(row(event)) }
    }
    override suspend fun update(j: GenJob, event: GenEvent?) = db.withTransaction {
        dao.update(j.toRow()); if (event != null) lib.event(row(event))
    }
    override suspend fun event(e: GenEvent) = lib.event(row(e))
}

/** The same contract in memory (unit tests). */
class MemoryJobStore : JobStore {
    val rows = linkedMapOf<String, GenJob>()
    val events = mutableListOf<Triple<String, String, String>>()
    override suspend fun all() = rows.values.sortedWith(compareBy({ it.createdAt }, { it.jobId }))
    override suspend fun get(jobId: String) = rows[jobId]
    override suspend fun byRequest(requestKey: String) = rows.values.firstOrNull { it.requestKey == requestKey }
    override suspend fun insert(j: GenJob, event: GenEvent): Boolean {
        if (rows.containsKey(j.jobId) || byRequest(j.requestKey) != null) return false
        rows[j.jobId] = j; event(event); return true
    }
    override suspend fun update(j: GenJob, event: GenEvent?) { require(rows.containsKey(j.jobId)); rows[j.jobId] = j; event?.let { event(it) } }
    override suspend fun event(e: GenEvent) { events += Triple(e.kind, e.key, e.detail) }
}

/**
 * P5-PICa (D303): the logical keys whose server copy this phone confirmed (acked). Local only, never in a backup: on a
 * new phone the set is empty and an ack is simply sent again (harmless: the gateway answers the same).
 */
interface AckStore {
    fun has(key: String): Boolean
    fun add(key: String)

    class Memory : AckStore {
        private val keys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        override fun has(key: String) = key in keys
        override fun add(key: String) { keys += key }
    }

    /** One key per line in [file], appended (a lost line only means one more harmless ack). */
    class FileBacked(private val file: java.io.File) : AckStore {
        private val keys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply {
            if (file.isFile) runCatching { file.readLines() }.getOrDefault(emptyList()).filter { it.startsWith("gen:") }.forEach { add(it) }
        }
        override fun has(key: String) = key in keys
        @Synchronized override fun add(key: String) {
            require(key.startsWith("gen:") && '\n' !in key)
            if (keys.add(key)) { file.parentFile?.mkdirs(); file.appendText(key + "\n") }
        }
    }
}

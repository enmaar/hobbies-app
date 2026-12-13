package com.hobbies.tracker.privatebox

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import java.io.File

/**
 * P4-12b (D159): the private box's own database `box.db` (schema v1, exported in `app/schemas/`). It lives under
 * `noBackupFilesDir/private/` (opened by absolute path), never in `databases/`, so Android's own backup and device
 * transfer never see it. Separate from `hobbies.db` and `library.db`; nothing else in the app opens it.
 */
@Entity(tableName = "private_record")
data class RecordRow(@PrimaryKey val id: String, val kind: String, val createdAt: Long, val updatedAt: Long, val deleted: Boolean, val body: String)

@Entity(tableName = "private_claim")
data class ClaimRow(@PrimaryKey val eventId: String, val at: Long, val amount: Long, val note: String)

@Entity(tableName = "box_meta")
data class MetaRow(@PrimaryKey val k: String, val v: String)

@Dao
interface BoxDao {
    @Query("SELECT * FROM private_record ORDER BY id") suspend fun records(): List<RecordRow>
    @Query("SELECT * FROM private_claim ORDER BY eventId") suspend fun claims(): List<ClaimRow>
    @Query("SELECT * FROM box_meta") suspend fun meta(): List<MetaRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putRecord(r: RecordRow)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addClaim(c: ClaimRow): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putMeta(rows: List<MetaRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putRecords(rows: List<RecordRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putClaims(rows: List<ClaimRow>)
    @Query("DELETE FROM private_record") suspend fun clearRecords()
    @Query("DELETE FROM private_claim") suspend fun clearClaims()
    @Query("DELETE FROM box_meta") suspend fun clearMeta()

    /** P4-15: one transaction; claims keep IGNORE (a paid event id is never replaced). */
    @Transaction
    suspend fun apply(records: List<RecordRow>, claims: List<ClaimRow>) {
        putRecords(records); claims.forEach { addClaim(it) }
    }

    /** One transaction: the records, claims and settings become exactly [records], [claims] and [meta]. */
    @Transaction
    suspend fun replaceAll(records: List<RecordRow>, claims: List<ClaimRow>, meta: List<MetaRow>) {
        clearRecords(); clearClaims(); clearMeta()
        putRecords(records); putClaims(claims); putMeta(meta)
    }
}

@Database(entities = [RecordRow::class, ClaimRow::class, MetaRow::class], version = 1, exportSchema = true)
abstract class BoxDatabase : RoomDatabase() {
    abstract fun dao(): BoxDao

    companion object {
        const val NAME = "box.db"
        /** Always under [dir] (the box folder in `noBackupFilesDir`); no destructive fallback. */
        fun build(c: Context, dir: File): BoxDatabase =
            Room.databaseBuilder(c.applicationContext, BoxDatabase::class.java, File(dir, NAME).absolutePath).build()
    }
}

/** [BoxRows] on the Room database. */
class RoomBoxRows(private val dao: BoxDao) : BoxRows {
    override suspend fun content() = BoxContent(
        dao.records().map { PrivateRecord(it.id, it.kind, it.createdAt, it.updatedAt, it.deleted, it.body) },
        dao.claims().map { PrivateClaim(it.eventId, it.at, it.amount, it.note) },
    )
    override suspend fun meta(): Map<String, String> = dao.meta().associate { it.k to it.v }
    override suspend fun setMeta(values: Map<String, String>) = dao.putMeta(values.map { MetaRow(it.key, it.value) })
    override suspend fun putRecord(r: PrivateRecord) = dao.putRecord(RecordRow(r.id, r.kind, r.createdAt, r.updatedAt, r.deleted, r.body))
    override suspend fun addClaim(c: PrivateClaim): Boolean = dao.addClaim(ClaimRow(c.eventId, c.at, c.amount, c.note)) != -1L
    override suspend fun apply(records: List<PrivateRecord>, claims: List<PrivateClaim>) = dao.apply(
        records.map { RecordRow(it.id, it.kind, it.createdAt, it.updatedAt, it.deleted, it.body) },
        claims.map { ClaimRow(it.eventId, it.at, it.amount, it.note) },
    )
    override suspend fun replaceAll(content: BoxContent, meta: Map<String, String>) = dao.replaceAll(
        content.records.map { RecordRow(it.id, it.kind, it.createdAt, it.updatedAt, it.deleted, it.body) },
        content.claims.map { ClaimRow(it.eventId, it.at, it.amount, it.note) },
        meta.map { MetaRow(it.key, it.value) },
    )
}

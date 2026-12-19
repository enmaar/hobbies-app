package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.MediaCard
import com.hobbies.tracker.rpg.MediaCards
import com.hobbies.tracker.rpgStore

/**
 * Phase 6 audit F02 (Hobbies Test only): the audit's device case. The newest (highest-numbered) made-up title gets a media
 * card list and earns cards, then is deleted (its media records stay in the hero). A backup of that save is restored on a
 * phone without number floors (like a fresh install, offline), then a NEW title is added: it must get a number above the
 * deleted one and inherit no list, card or entitlement. The original save is restored at the end (floors stay raised).
 *   test_p6f02 run  ->  F02_OLD_RULE_MISSES, F02_EARNED, F02_OLD_RULE_REUSES, F02_FLOORS_CLEARED, F02_RESTORE, F02_FLOOR_SET, F02_NEW_ABOVE, F02_NO_INHERIT, F02_BACK
 */
object P6F02Hooks {
    private fun dbOf(app: Context): com.hobbies.tracker.data.AppDatabase =
        com.hobbies.tracker.data.Repository::class.java.getDeclaredField("db").apply { isAccessible = true }.get(app.repo) as com.hobbies.tracker.data.AppDatabase

    private fun floor(app: Context, table: String): Long? = dbOf(app).openHelper.writableDatabase
        .query("SELECT seq FROM sqlite_sequence WHERE name = ?", arrayOf<Any>(com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + table))
        .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    private fun list(): List<MediaCard> = MediaCards.STEPS.flatMapIndexed { si, step ->
        (0 until 5).map { k -> MediaCard(si * 5 + k + 1, "F02 card ${si * 5 + k + 1}", if (step == 100 && k == 4) "DEITY" else listOf("COMMON", "RARE", "VERY_RARE", "EPIC", "VERY_RARE")[k], step, MediaCards.EARNED) }
    }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.trim() != "run") { line("P6F02", "unknown step"); return }
        val app = c.applicationContext
        val repo = app.repo
        val store = app.rpgStore
        val original = Backups.build(app)
        // A deleted title that kept media records: list, earned cards (claimed), entitlements.
        val x = repo.add("F02 deleted title", MediaType.MANGA, Moment.QUICK, someday = true)
        val now = System.currentTimeMillis()
        repo.save(repo.get(x)!!.copy(totalChapters = 100, chapter = 5, status = Status.ACTIVE, startedAt = now, lastActivityAt = now))
        store.updateForTest { st -> MediaCards.install(st, x, list(), now) ?: st }
        store.process()
        val earned = store.state.value.cards.media.ents.values.count { it.item == x || it.ev == x }
        line("F02_EARNED", store.state.value.cards.media.sets.containsKey(x) && earned > 0)
        repo.delete(x)
        // The audit's case: the title kept media records but no claim the old rule reads. At 5 % it earned its starting
        // media cards (step 0) but no boss drop yet (a drop or kill claim would already have lifted the old floor; claims
        // can't be taken off, Ledger.guard keeps them), so the check fails without the fix.
        line("F02_X_CLAIMS", store.state.value.claimed.filter { com.hobbies.tracker.data.Ids.claimedFloors(setOf(it)).first >= x }.take(5))
        line("F02_OLD_RULE_MISSES", com.hobbies.tracker.data.Ids.claimedFloors(store.state.value.claimed).first < x)
        val withRecords = Backups.build(app)
        // Fresh phone: no number floors and no title-table counter (a fresh install has neither, so before F02 the next
        // title took the deleted title's number: the highest one left in the restored table + 1).
        fun freshPhone() = dbOf(app).openHelper.writableDatabase.execSQL("DELETE FROM sqlite_sequence WHERE name IN (?, ?, ?)",
            arrayOf<Any>(com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + "items", com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + "logs", "items"))
        // A fresh install has no saved sync state either (it would name every number this phone used before, deleted ones
        // too): it is moved aside for the fresh-phone part and put back before the original save returns.
        val syncFile = java.io.File(app.filesDir, "cloud_sync_state.json")
        val hidden = listOf(syncFile, java.io.File(syncFile.path + ".tmp")).filter { it.exists() }
            .map { f -> f to java.io.File(f.path + ".f02") }.onEach { (f, h) -> h.delete(); check(f.renameTo(h)) }
        try {
        // Failing-first on the device: the same restore with the floors the rule before F02 raised (claimed ids only,
        // exactly what AndroidSaveStores.raiseIdFloors did) hands the deleted title's number to the next new title.
        freshPhone()
        Backups.restore(app, withRecords)
        freshPhone()
        val (oldItems, oldLogs) = com.hobbies.tracker.data.Ids.claimedFloors(store.state.value.claimed)
        if (oldItems > 0) repo.raisePhoneFloor("items", oldItems)
        if (oldLogs > 0) repo.raisePhoneFloor("logs", oldLogs)
        line("F02_OLD_SETUP", "x=$x old=$oldItems hidden=${hidden.size} seen=${com.hobbies.tracker.cloud.SyncEngine.seenFloorsIn(syncFile)}")
        val z = repo.add("F02 old rule title", MediaType.MANGA, Moment.QUICK, someday = true)
        line("F02_OLD_Z", z)
        // At or below the deleted title: a number given out before (here, after earlier sections deleted titles, the old
        // rule may even reach back below x; on a phone whose last title was x it is x itself).
        line("F02_OLD_RULE_REUSES", z <= x)
        repo.delete(z)
        freshPhone()
        line("F02_FLOORS_CLEARED", floor(app, "items") == null)
        line("F02_RESTORE", Backups.restore(app, withRecords).javaClass.simpleName)
        line("F02_FLOOR_SET", (floor(app, "items") ?: -1L) >= x)
        val y = repo.add("F02 new title", MediaType.MANGA, Moment.QUICK, someday = true)
        line("F02_NEW_ABOVE", y > x)
        val m = store.state.value.cards.media
        line("F02_NO_INHERIT", y !in m.sets && m.ents.values.none { it.item == y || it.ev == y } && y !in m.base && y !in m.reached)
        repo.delete(y)
        } finally {
            hidden.forEach { (f, h) -> f.delete(); h.renameTo(f) }
        }
        line("F02_BACK", Backups.restore(app, original).javaClass.simpleName)
    }
}

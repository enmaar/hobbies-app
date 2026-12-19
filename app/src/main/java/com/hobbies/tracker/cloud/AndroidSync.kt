package com.hobbies.tracker.cloud

import android.content.Context
import androidx.room.withTransaction
import com.hobbies.tracker.data.AppDatabase
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.OutboxEntry
import com.hobbies.tracker.data.Repository
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.sync.Http
import com.hobbies.tracker.widget.WidgetUpdater
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.net.URLEncoder

/** The phone's save for the sync engine: Room, the settings, the hero file. */
class AndroidLocalSave(
    private val context: Context,
    private val db: AppDatabase,
    private val repo: Repository,
    private val rpg: () -> RpgStore,
    private val statusJson: suspend () -> JsonElement?,
) : LocalSave {

    /**
     * Lock order: (cloud sync lock, held by the caller) → library edits paused → progress lock → the save gate → one Room
     * transaction. P4 safety closeout (DEFERRED "closeout B-7"): the save gate is the one every backup's snapshot and every
     * restore takes (after the progress lock, as a restore does), so a backup waits until a sync write, the whole-profile
     * replace included (titles, sessions, hero file and settings), has finished.
     */
    override suspend fun <T> exclusive(block: suspend () -> T): T =
        repo.edits.pause { repo.withProgressPaused { com.hobbies.tracker.backup.Backups.saveGate.locked { db.withTransaction { block() } } } }

    override suspend fun items(): List<Item> = db.items().allOnce()
    override suspend fun logs(): List<LogEntry> = db.logs().allOnce()
    override suspend fun item(id: Long): Item? = db.items().get(id)
    override suspend fun putItem(i: Item) = db.items().upsert(i)
    override suspend fun deleteItem(id: Long) {
        db.logs().deleteForItem(id)
        db.ops().clearOutboxFor(id)
        db.items().get(id)?.let { db.items().delete(it) }
    }
    override suspend fun log(id: Long): LogEntry? = db.logs().get(id)
    override suspend fun putLog(l: LogEntry) {
        // Operation ids are unique here; a log from elsewhere that reuses one keeps its contents without it.
        runCatching { db.logs().upsert(l) }.onFailure { if (l.opId != null) db.logs().upsert(l.copy(opId = null)) else throw it }
    }
    override suspend fun deleteLog(id: Long) = db.logs().deleteById(id)
    override suspend fun outbox(): List<OutboxEntry> = db.ops().outbox()
    override suspend fun outboxDone(seq: Long) = db.ops().done(seq)

    override suspend fun prefs(): JsonObject = prefsJson(repo.prefs.get())
    override suspend fun applyPrefs(o: JsonObject, complete: Boolean) = applyPrefs(context, repo, o, complete)

    override fun heroHasClass(): Boolean = rpg().state.value.cls != null
    override suspend fun heroCloud(): JsonElement? = runCatching { rpg().cloudJson() }
        .onFailure { com.hobbies.tracker.system.CrashLog.error(context, "hero sync", it) }.getOrNull()
    override fun heroFingerprint(): Int = rpg().fingerprintSource().hashCode()
    override suspend fun heroCloudExact(): Pair<JsonElement, Int>? = runCatching { rpg().cloudExact() }
        .onFailure { com.hobbies.tracker.system.CrashLog.error(context, "hero sync", it) }.getOrNull()
    // P7-06 C1 (plan §3.3): today's change key and the one-read hero + today content. Hobbies Test has no online profile,
    // so this runs in the real app only (and in the Hobbies Test hook, which builds the rows without a network).
    override suspend fun heroTodayKey(now: Long): String? = runCatching {
        val zone = java.time.ZoneId.systemDefault()
        val p = repo.prefs.get()
        val day = rpg().gameDayOf(now, zone) ?: return@runCatching null
        val replays = db.ops().replayOps().sorted()
        listOf("freeze=${p.streakFreeze}", "pause=${com.hobbies.tracker.data.PauseDays.format(com.hobbies.tracker.data.PauseDays.of(p))}",
            "rule=${p.dayRuleAt}", "off=${p.ui.offMoments.map { it.name }.sorted()}", "pin=${p.reward.pinned.orEmpty()}",
            "unlocked=${p.unlocked.sorted()}", "replays=$replays", "zone=${zone.id}", "day=$day").joinToString("\n")
    }.onFailure { com.hobbies.tracker.system.CrashLog.error(context, "hero today key", it) }.getOrNull()
    override suspend fun heroCloudToday(now: Long): Triple<JsonElement, Int, JsonObject?>? = runCatching { rpg().cloudToday(now, java.time.ZoneId.systemDefault()) }
        .onFailure { com.hobbies.tracker.system.CrashLog.error(context, "hero sync", it) }.getOrNull()
    override fun heroReadable(e: JsonElement): Boolean = rpg().canRead(e)
    override suspend fun replaceHero(e: JsonElement): Boolean = rpg().replaceFromCloud(e)
    override fun setHeroReadOnly(readOnly: Boolean) = rpg().setReadOnly(readOnly)

    override suspend fun replaceAll(items: List<Item>, logs: List<LogEntry>) = repo.replaceAll(items, logs)
    override suspend fun reserveIds(above: Long) {
        val next = SyncEngine.idBlock(above)
        val w = db.openHelper.writableDatabase
        for (t in listOf("items", "logs")) {
            // AUTOINCREMENT tables: the next id is one above the stored sequence (never lowered).
            w.execSQL("UPDATE sqlite_sequence SET seq = MAX(seq, ?) WHERE name = ?", arrayOf<Any>(next - 1, t))
            w.execSQL("INSERT INTO sqlite_sequence(name, seq) SELECT ?, ? WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = ?)", arrayOf<Any>(t, next - 1, t))
            // P4-06: and the phone's own number floor, which new titles and sessions are numbered from (set up first if
            // missing, never lowered).
            repo.raisePhoneFloor(t, next - 1)
        }
    }
    // P4-06 closeout: through the repository, which sets the floor up properly first when this phone has none yet.
    override suspend fun raisePhoneFloor(items: Long, logs: Long) {
        repo.raisePhoneFloor("items", items)
        repo.raisePhoneFloor("logs", logs)
    }
    override suspend fun status(): JsonElement? = runCatching { statusJson() }.getOrNull()

    override suspend fun changedFromRemote() {
        WidgetUpdater.update(context)
        runCatching { repo.checkAchievements() }
        runCatching { rpg().process() }
    }

    override suspend fun keepCopy(name: String, text: String): String = com.hobbies.tracker.backup.Backups.recoveryCopy(context, name, text)
    override suspend fun safetyBackup(label: String): String = com.hobbies.tracker.backup.Backups.safetyCopy(context, label)

    companion object {
        /** The settings that make sense on every device. Keys and phone-only things stay here. */
        fun prefsJson(s: Settings): JsonObject = buildJsonObject {
            put("dailyGoal", s.dailyGoal)
            put("bedtimeEnabled", s.bedtimeEnabled)
            put("bedtimeHour", s.bedtimeHour)
            put("bedtimeMinute", s.bedtimeMinute)
            put("bedtimeEpisodes", s.bedtimeEpisodes)
            put("streakFreeze", s.streakFreeze)
            put("windDown", s.windDown)
            put("windDownDnd", s.windDownDnd)
            put("autoOpenListen", s.autoOpenListen)
            put("driveEndPrompt", s.driveEndPrompt)
            put("listenPackage", s.listenPackage)
            put("mihonPackage", s.mihonPackage)
            put("anilistUser", s.anilistUser)
            put("steamId", s.steamId)
            put("listenSync", s.listenSync)
            put("shortsBlock", s.shortsBlock)
            // B12: the look (density, text size, covers, motion, holo, accent, start tab), defaults left out.
            // B12/B13 closeout: one top-level field per look / Home choice, so they merge one by one.
            com.hobbies.tracker.data.UiPrefs.toSyncFields(s.ui).forEach { (k, v) -> put(k, v) }
        }

        suspend fun applyPrefs(context: Context, repo: Repository, o: JsonObject, complete: Boolean = false) {
            val p = repo.prefs
            val cur = p.get()
            fun b(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull
            fun i(k: String) = (o[k] as? JsonPrimitive)?.intOrNull
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
            i("dailyGoal")?.let { if (it != cur.dailyGoal) p.setGoal(it) }
            val bedOn = b("bedtimeEnabled") ?: cur.bedtimeEnabled
            val bedH = i("bedtimeHour") ?: cur.bedtimeHour
            val bedM = i("bedtimeMinute") ?: cur.bedtimeMinute
            if (bedOn != cur.bedtimeEnabled || bedH != cur.bedtimeHour || bedM != cur.bedtimeMinute) {
                p.setBedtime(bedOn, bedH.coerceIn(0, 23), bedM.coerceIn(0, 59))
                runCatching { com.hobbies.tracker.system.Bedtime.schedule(context) }
            }
            i("bedtimeEpisodes")?.let { if (it != cur.bedtimeEpisodes) p.setBedtimeEpisodes(it) }
            b("streakFreeze")?.let { if (it != cur.streakFreeze) p.setStreakFreeze(it) }
            b("windDown")?.let { if (it != cur.windDown) p.setWindDown(it) }
            b("windDownDnd")?.let { if (it != cur.windDownDnd) p.setWindDownDnd(it) }
            b("autoOpenListen")?.let { if (it != cur.autoOpenListen) p.setAutoOpen(it) }
            b("driveEndPrompt")?.let { if (it != cur.driveEndPrompt) p.setDriveEnd(it) }
            val listen = s("listenPackage") ?: cur.listenPackage
            val mihon = s("mihonPackage") ?: cur.mihonPackage
            if (listen != cur.listenPackage || mihon != cur.mihonPackage) p.setPackages(listen, mihon)
            s("anilistUser")?.let { if (it != cur.anilistUser) p.setAnilistUser(it) }
            s("steamId")?.let { if (it != cur.steamId) p.setSteamId(it) }
            b("listenSync")?.let { if (it != cur.listenSync) p.setListenSync(it) }
            b("shortsBlock")?.let { if (it != cur.shortsBlock) p.setShortsBlock(it) }
            // B12: an online profile from before B12 has no "ui": the phone's look stays.
            com.hobbies.tracker.data.UiPrefs.fromSyncFields(o, cur.ui, complete).let { if (it != cur.ui.normalized()) p.setUi(it) }
        }
    }
}

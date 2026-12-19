package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.OutboxEntry
import com.hobbies.tracker.data.ProgressOps
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * B04b: a phone's save in memory, for the sync tests: titles, sessions, operations and the outbox in a
 * [FakeProgressStore] (real transaction rollback), progress through the real [ProgressOps], settings and a hero as JSON.
 * "Restarting the app" = a new [ProgressOps] and a new [SyncEngine] on the same save and state.
 */
class MemLocalSave(val store: FakeProgressStore = FakeProgressStore(), var clock: () -> Long = { 1_800_000_000_000L }) : LocalSave {
    private var n = 0
    var ops = newOps()
    fun newOps() = ProgressOps(store, { "op-${++n}-${System.nanoTime()}" }) { clock() }
    /** Like closing and opening the app: everything in memory (double-tap guard, locks) is gone; the save stays. */
    fun restart() { ops = newOps() }

    var prefsObj: JsonObject = buildJsonObject { put("dailyGoal", 2); put("bedtimeHour", 22) }
    /** B12/B13 closeout: the look and Home choices, sent and applied with the real app code (UiPrefs sync fields). */
    var ui: com.hobbies.tracker.data.UiPrefs = com.hobbies.tracker.data.UiPrefs()
    var hero: JsonObject? = null
    var heroRO = false
    val copies = LinkedHashMap<String, String>()
    val safety = mutableListOf<String>()
    var remoteChanges = 0
    var reservedAbove = -1L

    /** ChatGPT P4-SAFE F02: how deep inside [exclusive] the save is now, and hero replacements made outside it (must stay 0). */
    private var depth = 0
    var heroOutsideExclusive = 0
    var heroReplaces = 0
    override suspend fun <T> exclusive(block: suspend () -> T): T = store.transaction { depth++; try { block() } finally { depth-- } }
    override suspend fun items(): List<Item> = store.items.values.toList()
    override suspend fun logs(): List<LogEntry> = store.logs.values.toList()
    override suspend fun item(id: Long): Item? = store.items[id]
    override suspend fun putItem(i: Item) { store.items[i.id] = i }
    override suspend fun deleteItem(id: Long) {
        store.items.remove(id); store.logs.values.removeAll { it.itemId == id }; store.outbox.removeAll { it.itemId == id }
    }
    override suspend fun log(id: Long): LogEntry? = store.logs[id]
    override suspend fun putLog(l: LogEntry) { store.logs[l.id] = l }
    override suspend fun deleteLog(id: Long) { store.logs.remove(id) }
    override suspend fun outbox(): List<OutboxEntry> = store.outbox.toList()
    override suspend fun outboxDone(seq: Long) { store.outbox.removeAll { it.seq == seq } }
    override suspend fun prefs(): JsonObject = JsonObject(prefsObj + com.hobbies.tracker.data.UiPrefs.toSyncFields(ui))
    /** P7-04c ChatGPT re-check C01: the settings are written (outside the save's transaction, like DataStore), then it fails. */
    var applyPrefsFailsAfterWrite = false
    override suspend fun applyPrefs(o: JsonObject, complete: Boolean) {
        prefsObj = JsonObject(prefsObj + o.filterKeys { it in prefsObj.keys || it == "dailyGoal" })
        ui = com.hobbies.tracker.data.UiPrefs.fromSyncFields(o, ui, complete)
        if (applyPrefsFailsAfterWrite) error("settings write failed half-way")
    }
    override fun heroHasClass(): Boolean = hero?.get("heroClass")?.jsonPrimitive?.contentOrNull?.isNotBlank() == true
    /** P4-14b re-review: runs once when the hero is next read for sending (a change landing exactly then). */
    var onHeroCloud: (() -> Unit)? = null
    /** P7-04c closeout F05: the hero can't be read for sending (null), like a broken read of the phone's hero. */
    var heroCloudNull = false
    override suspend fun heroCloud(): JsonElement? {
        onHeroCloud?.let { onHeroCloud = null; it() }
        if (heroCloudNull) return null
        return hero?.let { JsonObject(it + ("summary" to summaryOf(it)) + fmt) }
    }
    override fun heroFingerprint(): Int = hero.toString().hashCode()
    override suspend fun heroCloudExact(): Pair<JsonElement, Int>? {
        onHeroCloud?.let { onHeroCloud = null; it() }
        val h = hero ?: return null
        return JsonObject(h + ("summary" to summaryOf(h)) + fmt) to h.toString().hashCode()
    }
    /** As the phone's `RpgStore.cloudJson`: the hero it sends always carries this app's format (P6-09: format 2). */
    private val fmt get() = com.hobbies.tracker.rpg.HeroSections.FORMAT_KEY to kotlinx.serialization.json.JsonPrimitive(com.hobbies.tracker.rpg.HeroSections.HERO_FORMAT)
    /** A summary shaped like the phone's (P7-04a closeout: the view needs its required keys); level 3 as before. */
    private fun summaryOf(h: JsonObject) = buildJsonObject {
        put("class", "Monk"); put("level", 3); put("xp", 120)
        put("gold", (h["gold"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0)
    }
    override fun heroReadable(e: JsonElement): Boolean = e is JsonObject
    /** P4-07 final verification 2: the phone's hero can't be replaced (its reward records copy fails, as in HeroBook). */
    var heroReplaceFails = false
    override suspend fun replaceHero(e: JsonElement): Boolean { heroReplaces++; if (depth == 0) heroOutsideExclusive++; if (heroReplaceFails) return false; hero = JsonObject((e as JsonObject) - "summary" - com.hobbies.tracker.rpg.HeroSections.FORMAT_KEY); return true }
    override fun setHeroReadOnly(readOnly: Boolean) { heroRO = readOnly }
    override suspend fun reserveIds(above: Long) { reservedAbove = above; store.reserve(SyncEngine.idBlock(above)) }
    /** Titles are made with explicit ids in these tests; sessions are numbered by [store] (see FakeProgressStore). */
    override suspend fun raisePhoneFloor(items: Long, logs: Long) { if (logs > 0) store.reserve(logs + 1) }
    override suspend fun replaceAll(items: List<Item>, logs: List<LogEntry>) {
        store.items.clear(); store.logs.clear(); store.outbox.clear()
        items.forEach { store.items[it.id] = it }; logs.forEach { store.logs[it.id] = it }
    }
    override suspend fun status(): JsonElement? = buildJsonObject { put("appVersion", "test") }
    override suspend fun changedFromRemote() { remoteChanges++ }
    /** P7-04c closeout F05: a recovery copy that can't be written (as Backups.recoveryCopy failing its read-back). */
    var keepCopyFails = false
    override suspend fun keepCopy(name: String, text: String): String { if (keepCopyFails) error("The recovery copy didn't pass its check"); copies[name] = text; return name }
    override suspend fun safetyBackup(label: String): String { safety += label; return "before-$label" }

    /**
     * P7-06 C1: today's row, off unless [today] is set. [today] gives the content `{day, sec}` for a `now` (null: rewards
     * still to pay); [todayExtra] stands for the local settings in the change key. [todayBuilds] counts content builds.
     */
    var today: ((Long) -> JsonObject?)? = null
    var todayExtra = "settings-1"
    var todayBuilds = 0
    /** ChatGPT closeout F02-R: the real wiring instead (key text + RpgStore.todayBuild), as AndroidLocalSave does it. */
    var realKey: (suspend (Long) -> String?)? = null
    var realBuild: (suspend (Long) -> TodayBuild?)? = null
    override suspend fun heroTodayKey(now: Long): String? = realKey?.invoke(now)
        ?: if (today == null) null else "$todayExtra|${java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneOffset.UTC).toLocalDate()}"
    /** ChatGPT closeout F02: runs at the start of each content build (after the change key was read), to change inputs. */
    var onTodayBuild: (() -> Unit)? = null
    override suspend fun heroCloudToday(now: Long): TodayBuild? {
        realBuild?.let { todayBuilds++; return it(now) }
        val f = today ?: return null
        onTodayBuild?.invoke()
        val (h, fp) = heroCloudExact() ?: return null
        todayBuilds++
        // The inputs exactly as this build uses them (like RpgStore.cloudToday's own snapshot).
        return TodayBuild(h, fp, f(now), items(), logs(), heroTodayKey(now))
    }

    /** A gain/progress hero, its 64-bit seed above 2^53 (must come back digit for digit). */
    fun makeHero(gold: Int = 100) {
        hero = CloudRows.json.parseToJsonElement("""{"heroClass":"MONK","name":"Hero","seed":9007199254740993,"gold":$gold,"claimed":["kill:1","chest:7"],"stable":{"zones":[{"from":0,"zone":"Europe/Brussels"}]}}""") as JsonObject
    }
    fun heroSeed(): String? = (hero?.get("seed") as? JsonPrimitive)?.content
}

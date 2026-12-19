package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.OutboxEntry
import com.hobbies.tracker.rpg.HeroSections
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** A row of the online profile. */
/**
 * P7-09 part 2 (DEFERRED P7-04c-1): the per-row answers of a write, read as strictly as pulled rows. Every row must carry
 * its kind, id and status as text. A row that exists online (its `data` is an object, or the write applied it) must also
 * carry a whole-number change number (0 or more) and its deleted flag; a row that doesn't exist online answers neither
 * (null), and then reads as change number 0, not deleted. Anything else refuses the whole answer ([ServerError]): the
 * phone records nothing of it (the server may already have applied the write), and the change stays in the outbox, whose
 * operation id (a `duplicate` answer, then a fresh read) or base change number (a conflict, then a fresh read) makes the
 * next try safe. Chunks of the same push that were recorded before stay recorded; the next pull settles the rest.
 */
internal fun writeResults(res: JsonObject): List<RemoteRow> {
    val bad = badAnswer()
    // ChatGPT closeout F01: a successful answer (applied, partial) always carries its rows; others may have none.
    val settles = (res["status"] as? JsonPrimitive)?.contentOrNull in SETTLING
    val list = res["results"] ?: (res["result"] as? JsonObject)?.get("results") ?: if (settles) throw bad else return emptyList()
    if (list is JsonNull) { if (settles) throw bad else return emptyList() }
    val arr = list as? JsonArray ?: throw bad
    return arr.map { e ->
        val o = e as? JsonObject ?: throw bad
        fun text(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw bad
        val kind = text("kind"); val id = text("id"); val status = text("status")
        val data = o["data"] ?: JsonNull
        val revEl = o["rev"]; val delEl = o["deleted"]
        val exists = data is JsonObject || status == "applied" || status == "demoted" || (revEl != null && revEl !is JsonNull)
        val rev: Long; val deleted: Boolean
        if (exists) {
            rev = (revEl as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 } ?: throw bad
            deleted = (delEl as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: throw bad
        } else {
            if (data !is JsonNull || (delEl != null && delEl !is JsonNull)) throw bad
            rev = 0; deleted = false
        }
        RemoteRow(kind, id, data, deleted, rev, status)
    }
}

private fun badAnswer() = ServerError("The online profile sent a write answer that can't be read.")

/** Write answers whose rows are settled (recorded) on this phone. */
private val SETTLING = setOf("applied", "partial")

/** Row answers a non-atomic ("partial") call may give a write it was sent. */
private val ROW_ANSWERS = setOf("applied", "not_applied", "invalid", "conflict", "aside", "deleted", "not_writer")

/**
 * ChatGPT closeout F01 (P7-09h): before anything of a successful answer ([status] applied or partial) is recorded or an
 * outbox entry acknowledged, its rows must answer exactly the [writes] that were sent: one row per write, with the same
 * kind and id; under "applied" each one applied, with usable data (an object, or deleted for a delete); under "partial"
 * each one a known row answer. The only rows allowed beyond those are titles the server moved back to Up next
 * ("demoted", readable). Anything else refuses the whole answer ([ServerError]) before any local change, so the change
 * stays in the outbox and is sent again safely. Other answers (duplicate, conflict, epoch …) settle nothing and are not
 * checked here.
 */
internal fun checkWriteAnswer(writes: List<JsonObject>, status: String?, rows: List<RemoteRow>) {
    if (status !in SETTLING) return
    fun s(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val sent = writes.associateBy { "${s(it, "kind")}:${s(it, "id")}" }
    val (extra, answers) = rows.partition { it.updatedBy == "demoted" }
    if (extra.any { it.kind != "item" || it.deleted || it.data !is JsonObject }) throw badAnswer()
    if (answers.size != sent.size || answers.map { it.key }.toSet() != sent.keys) throw badAnswer()
    for (r in answers) {
        if (status == "applied" && r.updatedBy != "applied") throw badAnswer()
        if (r.updatedBy !in ROW_ANSWERS) throw badAnswer()
        if (r.updatedBy == "applied") {
            val delete = s(sent.getValue(r.key), "mode") == "delete"
            if (if (delete) !r.deleted else (r.deleted || r.data !is JsonObject)) throw badAnswer()
        }
    }
}

data class RemoteRow(val kind: String, val id: String, val data: JsonElement, val deleted: Boolean, val rev: Long, val updatedBy: String?) {
    val key get() = "$kind:$id"
}

/**
 * P7-06 C1: one read for today's row ([LocalSave.heroCloudToday]): the hero row and its fingerprint, today's content (null:
 * not now), and the exact inputs the content was built from (ChatGPT closeout F02): the title and session rows of its
 * snapshot and the local key text ([HeroToday.keyText]) of the settings it used. The change key is confirmed only when
 * these give the same key as the one read before the build.
 */
class TodayBuild(val hero: JsonElement, val fp: Int, val content: JsonObject?,
    val items: List<com.hobbies.tracker.data.Item>, val logs: List<com.hobbies.tracker.data.LogEntry>, val keyText: String?)

/** No connection (or the server couldn't be reached): changes stay on this phone and are sent later. */
class OfflineError(message: String) : Exception(message)
/** The sign-in has expired or was refused: changes stay on this phone until you sign in again. */
class AuthError(message: String) : Exception(message)
/** The server answered with an error. */
open class ServerError(message: String) : Exception(message)
/**
 * P7-04c (D745): the online profile has no database function of this name and these arguments yet (PostgREST answers
 * 404). Only the bound writer claim falls back on it (to the B04b claim, until the P7-04b server rules are live).
 */
class MissingFunction(message: String) : ServerError(message)

/**
 * P7-04c (D745, P7-04a-6 / DEFERRED "P7-04b review r1 (B F4)"): what a recovery saw before it claims the writer role.
 * The server (P7-04b D603) claims only while the live hero row still has [heroRev] (0 = no live hero row), the save
 * history is still [epoch], and no online hero is newer than [heroFormat]; else `changed` or `newer`.
 */
data class HeroClaim(val heroRev: Long, val epoch: String?, val heroFormat: Int)

/** The online profile, through the hobbies_* database functions (see supabase/migrations/20261201120000_b04b_reliable_sync.sql). */
interface Remote {
    suspend fun head(): JsonObject
    /** Rows with a change number above [since], in order, at most [limit]. */
    suspend fun pull(since: Long, limit: Int): List<RemoteRow>
    suspend fun get(kind: String, id: String): RemoteRow?
    /** [heroGen]: for a hero write, the ownership generation this phone holds (the server refuses it after a transfer). */
    suspend fun write(writes: JsonArray, atomic: Boolean, opId: String?, opHash: String?, epoch: String?, device: String, heroGen: Int? = null): JsonObject
    /** [bound] (P7-04c): the bound claim; null = the B04b claim. Throws [MissingFunction] when the server lacks it. */
    suspend fun claimHero(device: String, expectedGen: Int, bound: HeroClaim? = null): JsonObject
    suspend fun stage(restoreId: String, rows: JsonArray): JsonObject
    suspend fun commit(restoreId: String, expectedRev: Long, expectedCount: Int, newEpoch: String, device: String): JsonObject
}

/** This phone's save, as the sync engine sees it. On the phone: [AndroidLocalSave]; in tests: an in-memory save. */
interface LocalSave {
    /** Runs [block] while no progress operation can run, as one database transaction (no network inside). */
    suspend fun <T> exclusive(block: suspend () -> T): T
    suspend fun items(): List<Item>
    suspend fun logs(): List<LogEntry>
    suspend fun item(id: Long): Item?
    suspend fun putItem(i: Item)
    /** Deletes the title, its logs and its waiting operations. */
    suspend fun deleteItem(id: Long)
    suspend fun log(id: Long): LogEntry?
    suspend fun putLog(l: LogEntry)
    suspend fun deleteLog(id: Long)
    suspend fun outbox(): List<OutboxEntry>
    suspend fun outboxDone(seq: Long)
    suspend fun prefs(): JsonObject
    /** [complete]: [o] is the whole online settings row replacing this phone's (closeout F03), not a partial update. */
    suspend fun applyPrefs(o: JsonObject, complete: Boolean = false)
    /** Whether the hero exists (has a class). */
    fun heroHasClass(): Boolean
    /** The hero as it goes online (with its summary), or null if it can't be made now. */
    suspend fun heroCloud(): JsonElement?
    fun heroFingerprint(): Int
    /**
     * P4-14b re-review F03-R: the hero as it goes online together with the fingerprint of exactly that hero (one read).
     * The default takes the fingerprint first, so a change between the two reads is sent again later, never lost.
     */
    suspend fun heroCloudExact(): Pair<JsonElement, Int>? { val fp = heroFingerprint(); return heroCloud()?.let { it to fp } }
    /**
     * P7-06 C1 (plan §3.3, D606): what today's row depends on besides the titles and sessions the sync loads: every setting
     * the snapshot reads (streak freeze, break days, day-rule stamp, switched-off moments, replay records, the pinned
     * pick, unlocked perks), the zone, the game day of [now] and the hero's fingerprint, as one text. Null: this phone
     * writes no today row (the default).
     */
    suspend fun heroTodayKey(now: Long): String? = null
    /**
     * P7-06 C1: the hero row, its fingerprint and today's content ([HeroToday.content]) from ONE hero state and ONE history
     * snapshot read together (no reward round between them). A null content = not now (rewards still to pay). Null = no
     * today support (the sync then uses [heroCloudExact]).
     */
    suspend fun heroCloudToday(now: Long): TodayBuild? = null
    /** Whether an online hero can be read by this app version. */
    fun heroReadable(e: JsonElement): Boolean
    /** Replaces the hero exactly with an online one (never merged). */
    suspend fun replaceHero(e: JsonElement): Boolean
    /** True while another device is the hero's writer: rewards and the shop wait, the hero is shown as it is online. */
    fun setHeroReadOnly(readOnly: Boolean)
    /**
     * New titles and sessions made here get ids from the next block of a billion above [above] (after recovering on a
     * new phone, so the two phones rarely pick the same new number (two phones both active can still meet; D44 then pauses for your choice)).
     */
    suspend fun reserveIds(above: Long)
    /**
     * P4-06 round 2: new phone numbers will be above [n] (a phone-band number seen online, a tombstone included), so a
     * number another history or this phone already used online is never given out again. Never lowers anything.
     */
    suspend fun raisePhoneFloor(items: Long, logs: Long)
    /** Replaces titles and logs exactly (also clears the outbox). */
    suspend fun replaceAll(items: List<Item>, logs: List<LogEntry>)
    suspend fun status(): JsonElement?
    /** Called after changes from online were saved (widgets, achievements, rewards). */
    suspend fun changedFromRemote()
    /** Writes a recovery copy (read back and checked). Returns its name. */
    suspend fun keepCopy(name: String, text: String): String
    /** A checked local backup of the whole save before it is replaced. Returns its name; throws if it can't be made. */
    suspend fun safetyBackup(label: String): String
}

/** What this phone remembers about the online profile (cloud_sync_state.json; device-specific, never in backups). */
@Serializable
data class SyncState(
    val userId: String = "",
    /** Before B04b: a time cursor (no longer used). */
    val cursor: String = "",
    /** Fingerprints of what was last sent or received, per row ("log:12", "prefs:main", "rpg:hero"). */
    val hashes: Map<String, Int> = emptyMap(),
    /** 2 = the B04b protocol (change numbers). */
    val version: Int = 0,
    /** Every change up to this change number has been received and saved here. */
    val rev: Long = 0,
    /** Change number of each row as last seen online. */
    val revs: Map<String, Long> = emptyMap(),
    /** Each title (and the settings) as last seen online (JSON), the base for merging edits. */
    val bases: Map<String, String> = emptyMap(),
    /** The online profile's save history this phone belongs to. */
    val epoch: String? = null,
    /** Set when syncing must wait for your choice: "recovery" (empty phone), "reconcile" (two different saves), "epoch" (the profile was replaced elsewhere). */
    val needs: String? = null,
    /** Rows that couldn't be read; fetched again on every sync until they can. */
    val unreadable: List<String> = emptyList(),
    val lastGood: Long = 0,
    /** Another device is the hero's writer. */
    val heroElsewhere: Boolean = false,
    /** Closeout §6: the hero ownership generation this phone holds as the writer (null: not the writer, or not known yet). */
    val heroGen: Int? = null,
    /**
     * P7-04a (D531): the online hero was written by a newer app (its `heroFormat` is above this app's, or malformed). While
     * set, this phone never replaces its hero with it, never claims the writer role and never uploads a hero or view
     * (titles, sessions and settings keep syncing). Cleared only when this app reads the online hero again and its format
     * passes (an app update that knows the format, or the online hero went back to a known format).
     */
    val heroNewer: Boolean = false,
    /**
     * P7-04a ChatGPT closeout F02: the online hero's format was looked at by this app version at least once. False for a
     * sync state from before P7-04a (whose cursor may already be past a newer hero): the next sync reads the hero row
     * once more before anything is sent.
     */
    val heroChecked: Boolean = false,
    /** Short notes about conflicts that were settled (shown once in Settings). */
    val notes: List<String> = emptyList(),
    /** A replacement of the online profile that was sent but not yet confirmed here: [restoreId] to [newEpoch]. */
    val pendingReplace: PendingReplace? = null,
    /**
     * Sessions kept on this phone only: their number was already used online by a session that was deleted (e.g. after
     * a backup from before them was restored on a fresh install). Their progress was sent; the session itself can't be.
     */
    val localOnly: List<String> = emptyList(),
    /**
     * P7-04c (D746, DEFERRED P4-06 review round 1): rows the server answered `invalid` (P7-04b D601: a number or field it
     * can never take), with the fingerprint of exactly what was refused. That same write is not sent again (it was resent
     * on every sync before); once the row changes here it is tried once more, and an accepted write clears it. Review fix
     * (A1/B F1): cleared whenever this phone takes over a whole profile ([adopt]); a title write as the current pick is
     * never remembered (that refusal can depend on the other writes of the same call). Values: SHA-256 of mode + data.
     */
    val refused: Map<String, String> = emptyMap(),
    /**
     * P7-04c ChatGPT closeout F02: a recovery ("Use my online profile on this phone") started changing this phone's save
     * and hasn't been adopted yet: the name of the safety copy made before its first change. Saved before that change,
     * kept through failures and restarts (syncing waits with needs = "recovery"), cleared only by [adopt]. A retry makes
     * no new safety copy (this phone's save is then a half-finished recovery; the copy from before is the one that counts).
     */
    val recovering: String? = null,
    /** P7-04c ChatGPT closeout F03: taking the readable-again online hero failed and was said once (until a take works). */
    val heroTakeFailed: Boolean = false,
    /**
     * P7-06 C1 (plan §3.3): today's row as last confirmed online: [todayFp] = fingerprint of exactly what was sent (content
     * with the hero fingerprint, generation and save history, never a rev), [todayKey] = the change key it was built for
     * (equal key = nothing is computed). [todayRefused]: `<fingerprint>|<hero rev it named, or "hero">` of a today row the
     * server refused; that exact write is not sent again (it would be refused again), but the same content naming another
     * online hero rev is (a refusal of a race between reading the rev and writing). All three are cleared when this phone takes over a whole profile ([adopt]).
     */
    val todayFp: String? = null,
    val todayKey: String? = null,
    val todayRefused: String? = null,
) {
    /** [rows]: the save as it was uploaded (JSON list), [outboxSeq]: operations up to here are part of it. */
    /** [heroFp] (P4-14b re-review F03-R): the fingerprint of exactly the staged hero; null (older pending state) = not known. */
    @Serializable data class PendingReplace(val restoreId: String, val newEpoch: String, val expectedRev: Long, val count: Int, val rows: String = "[]", val outboxSeq: Long = 0, val heroFp: Int? = null)
}

/** Where [SyncState] is kept. */
interface StateStore {
    fun load(): SyncState
    fun save(s: SyncState)
}

/** What a preview before a replacement or recovery shows. */
data class Preview(
    val localTitles: Int, val localLogs: Int, val localHero: String?,
    val onlineTitles: Int, val onlineLogs: Int, val onlineHero: String?,
    val onlineRev: Long, val heroGen: Int, val heroWriter: String?, val epoch: String?,
)

sealed interface Outcome {
    data object Done : Outcome
    data class Needs(val what: String) : Outcome
    data class Failed(val why: String, val offline: Boolean = false, val auth: Boolean = false) : Outcome
}

/**
 * B04b: the sync engine. One call of [sync] = (first contact) → hero writer → outbox operations → edits → incoming
 * changes. Pure Kotlin: the phone wires it to Room, DataStore, the hero file and HTTP ([CloudSync]); the tests wire it to
 * an in-memory save and the real database functions.
 *
 * Guarantees (each is tested, see app/src/test/.../cloud):
 * - Nothing is lost offline: progress operations wait in the outbox (written with the change itself) and edits are
 *   found by comparing with the last online version. Only a confirmed answer removes an operation; a failed upload
 *   leaves everything to be sent again with the same operation id.
 * - Incoming changes are read by change number, page by page; the cursor moves only after a page was saved here.
 *   A row that can't be read is counted and fetched again, never skipped.
 * - Deleted rows stay deleted (tombstones); this phone never brings them back by reconnecting.
 * - The hero is written only by its writer device and is always replaced whole, never merged.
 * - When the phone and the online profile are two different saves (a restore, an empty new phone, a replacement made
 *   elsewhere), nothing is merged or overwritten until you choose ([preview], [replaceOnline], [recoverOnline]).
 */
class SyncEngine(
    private val remote: Remote,
    private val local: LocalSave,
    private val store: StateStore,
    private val device: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
    /** Rows per page when reading changes (smaller in tests, to test paging). */
    private val page: Int = PAGE,
) {
    var state: SyncState = store.load()
        private set

    private fun save(s: SyncState) { state = s; store.save(s) }

    /** P7-04a: the profile's hero ownership generation as the last head said (the view carries it). */
    private var headGen: Int = 0

    /**
     * D44 (revised, owner-approved): a change that can't be applied whole (its session number is taken online by a
     * different or deleted session, or it belongs to a replaced save history) is never sent in part, never brings a
     * deleted session back and is never dropped. Everything stays on this phone exactly as it is (title, progress,
     * session and the waiting operation, so reward ids stay the same) and syncing waits for your choice: "Replace my
     * online profile with this phone" keeps them; "Use my online profile" keeps them in the backup made first (D45).
     */
    private fun pause(note: String): Outcome {
        save(state.copy(needs = "reconcile", notes = (state.notes + note).takeLast(10)))
        return Outcome.Needs("reconcile")
    }

    private fun parse(s: String?): JsonObject? = s?.let { runCatching { CloudRows.json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
    private fun str(o: JsonObject?, k: String) = o?.get(k)?.let { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull }
    /** P4-06 round 2: new phone numbers go above every phone-band title/session number this phone has seen online. */
    private suspend fun raiseFloors() {
        val keys = state.revs.keys + state.hashes.keys + state.bases.keys + state.unreadable
        local.raisePhoneFloor(Ids.maxPhoneKey(keys, "item"), Ids.maxPhoneKey(keys, "log"))
    }

    /** P4-06 (D129): why this app may not sync with the profile whose head is [head] (it needs a newer version), or null. */
    private fun wireRefusal(head: JsonObject): String? =
        if (Ids.wireMin(head["wireMin"]) > Ids.WIRE) "Your online profile needs a newer version of the app. Update the app to keep syncing; nothing was sent or changed." else null

    private fun lng(o: JsonObject?, k: String) = o?.get(k)?.let { if (it is JsonNull) null else it.jsonPrimitive.longOrNull }

    // ------------------------------------------------------------------ the sync

    suspend fun sync(userId: String, sendStatus: Boolean = false): Outcome = try {
        syncOrThrow(userId, sendStatus)
    } catch (e: OfflineError) {
        Outcome.Failed(e.message ?: "offline", offline = true)
    } catch (e: AuthError) {
        Outcome.Failed(e.message ?: "sign in again", auth = true)
    } catch (e: Exception) {
        Outcome.Failed(e.message ?: e.toString())
    }

    private suspend fun syncOrThrow(userId: String, sendStatus: Boolean): Outcome {
        val head = remote.head()
        // P4-06 (D129): a profile that needs a newer contract version is still read (rows this version can't read are set
        // aside as always), but nothing is sent: no operation, edit, hero or status, and no first upload.
        val wireBlock = wireRefusal(head)
        val sameUser = state.userId == userId
        if (!sameUser) save(SyncState(userId = userId))
        state.pendingReplace?.let { return Outcome.Needs("replace") }
        if (state.needs != null) return Outcome.Needs(state.needs!!)

        if (state.version < 2) {
            if (wireBlock != null && !(sameUser && state.hashes.isNotEmpty())) return Outcome.Failed(wireBlock)
            firstContact(head, upgrade = sameUser && state.hashes.isNotEmpty())?.let { return it }
        }
        if (str(head, "epoch") != state.epoch) {
            save(state.copy(needs = "epoch"))
            return Outcome.Needs("epoch")
        }
        val writer = str(head, "heroWriter")
        val elsewhere = writer != null && writer != device
        headGen = lng(head, "heroGen")?.toInt() ?: 0
        val gen = if (writer == device) headGen else null
        if (elsewhere && !state.heroElsewhere) heroLost() // its ownership moved away since the last sync
        if (elsewhere != state.heroElsewhere || gen != state.heroGen) save(state.copy(heroElsewhere = elsewhere, heroGen = gen))
        local.setHeroReadOnly(elsewhere || state.heroNewer)

        raiseFloors()
        pull()
        // Every phone-band number seen online (also deleted ones and other phones') is below the next new one.
        raiseFloors()
        state.needs?.let { return Outcome.Needs(it) }
        // ChatGPT closeout F02: the first sync of this app version looks at the online hero's format once, whatever the
        // cursor says, before anything is sent.
        if (!state.heroChecked) {
            val h = remote.get("rpg", "hero")
            if (h != null && !h.deleted && HeroSections.newerThanMe(h.data)) markHeroNewer()
            save(state.copy(heroChecked = true))
        }
        wireBlock?.let { return Outcome.Failed(it) }
        pushOutbox()?.let { return it }
        pushEdits(sendStatus)?.let { return it }
        if (local.outbox().isEmpty()) save(state.copy(lastGood = clock()))
        return Outcome.Done
    }

    /**
     * The first sync with this profile on this phone (or the first after updating to B04b).
     * - Upgrade of a phone that already synced: everything is read once by change number; rows equal to the phone's are
     *   just remembered, rows the phone didn't change since its last sync are taken from online, the phone's own changes
     *   are sent with the next steps.
     * - Empty online profile: this phone's save becomes the profile.
     * - Populated profile and an empty phone (no history, no hero): waits for "Recover my online profile" (never wipes it).
     * - Populated profile and a phone with its own history: waits for your choice (never merged by itself).
     */
    private suspend fun firstContact(head: JsonObject, upgrade: Boolean): Outcome? {
        val onlineTitles = lng(head, "items") ?: 0
        val onlineHero = head["hero"]?.takeIf { it !is JsonNull }
        if (upgrade) {
            save(state.copy(version = 2, rev = 0, epoch = str(head, "epoch")))
            pull(adoptOnly = true)
            return null
        }
        if (onlineTitles == 0L && onlineHero == null) {
            save(state.copy(version = 2, rev = 0, epoch = str(head, "epoch"), hashes = emptyMap()))
            return null
        }
        val fresh = local.logs().isEmpty() && !local.heroHasClass()
        val needs = if (fresh) "recovery" else "reconcile"
        save(state.copy(needs = needs, epoch = str(head, "epoch")))
        return Outcome.Needs(needs)
    }

    // ------------------------------------------------------------------ incoming changes

    /** Reads every change above the cursor, page by page; each page is saved here before the cursor moves. */
    private suspend fun pull(adoptOnly: Boolean = false) {
        // Rows that couldn't be read last time are fetched again first.
        if (state.unreadable.isNotEmpty()) {
            // Round 2: titles first; before the sessions, the set-aside list holds only the titles still set aside, so a
            // session is taken (or sent) as soon as its title reads again.
            val keys = state.unreadable.sortedBy { if (it.startsWith("log:")) 1 else 0 }
            val still = mutableListOf<String>()
            for ((n, key) in keys.withIndex()) {
                if (key.startsWith("log:") && (n == 0 || !keys[n - 1].startsWith("log:"))) save(state.copy(unreadable = still + keys.drop(n)))
                val (kind, id) = key.split(':', limit = 2)
                val r = remote.get(kind, id)
                val bad = when {
                    r != null -> applyPage(listOf(r), adoptOnly, recount = false) ?: return
                    // A session made here and never sent, kept back while its title was set aside: free again once the
                    // title reads (or is gone here).
                    kind == "log" -> if (Ids.number(id)?.let { local.log(it) }?.let { "item:${it.itemId}" in still } == true) listOf(key) else emptyList()
                    // P7-04c (D748, P7-04a-9): a hero row that is gone completely (not even marked deleted) has nothing left
                    // to read again. The key leaves the list; a newer-hero block ([SyncState.heroNewer]) stays as it is.
                    kind == "rpg" -> emptyList()
                    else -> listOf(key)
                }
                if (bad.isNotEmpty()) still += key
            }
            save(state.copy(unreadable = withSessions(still)))
        }
        while (true) {
            val rows = remote.pull(state.rev, page)
            if (rows.isEmpty()) break
            // Review fix (A3/B F3): the pull asks only for rows above the cursor; an answer with an older row is from a
            // broken server and is refused whole (nothing applied, cursor unchanged), like a malformed one (D747).
            if (rows.any { it.rev <= state.rev }) throw ServerError("The online profile sent rows that can't be read.")
            // A page that can't be applied whole (D44) is not applied at all, and the cursor stays before it.
            val bad = applyPage(rows, adoptOnly, recount = true) ?: return
            // P7-04c (D747): the cursor never moves back (an answer whose rows are all older can't undo progress).
            save(state.copy(rev = maxOf(state.rev, rows.maxOf { it.rev }), unreadable = withSessions(state.unreadable + bad)))
            if (rows.size < page) break
        }
    }

    /**
     * Saves one page of online rows here (one transaction). Returns the keys of rows that couldn't be read, or null when
     * the page holds a title or session whose number this phone already uses for a different, never-sent one (D44):
     * then nothing of the page is applied and syncing waits for your choice.
     */
    private suspend fun applyPage(rows: List<RemoteRow>, adoptOnly: Boolean, recount: Boolean): List<String>? {
        val bad = mutableListOf<String>()
        var changed = false
        val heroRows = mutableListOf<RemoteRow>()
        var s = state
        var newer = s.heroNewer
        var takeFailed = s.heroTakeFailed
        val revs = s.revs.toMutableMap(); val bases = s.bases.toMutableMap(); val hashes = s.hashes.toMutableMap()
        val notes = s.notes.toMutableList()
        var collision: String? = null
        local.exclusive {
            if (!adoptOnly) collision = collisionIn(rows, s)
            if (collision != null) return@exclusive
            val pending = local.outbox().map { it.itemId }.toSet()
            // P4-06 closeout: the titles of a page first, then its sessions (a title edited after its +1 comes later in
            // the page than the session; the session must find it here).
            for (r in rows.sortedBy { if (it.kind == "log") 1 else 0 }) {
                val key = r.key
                when (r.kind) {
                    "item" -> {
                        // P4-06 (D126): only a safe plain number whose own `id` agrees is a title here; anything else is set aside.
                        val id = CloudRows.rowNumber(r.kind, r.id, r.data, r.deleted) ?: run { bad += key; null } ?: continue
                        val cur = local.item(id)
                        if (r.deleted) {
                            if (cur != null) {
                                // D455 review B F1: a base stored with `"id": null` (a web edit) is this title read by its key, not a change.
                                val base = parse(bases[key])?.let { b -> if (b["id"] is JsonNull) JsonObject(b + ("id" to JsonPrimitive(id))) else b }
                                if (base != null && !CloudRows.same(CloudRows.item(cur), base)) {
                                    local.keepCopy("deleted-elsewhere-$id-${clock()}.json", CloudRows.item(cur).toString())
                                    notes += "“${cur.title}” was deleted on another device. Your unsent changes to it were kept in a recovery copy."
                                }
                                local.deleteItem(id); changed = true
                            }
                            revs[key] = r.rev; bases.remove(key)
                            continue
                        }
                        val online = r.data as? JsonObject
                        val decoded = online?.let { CloudRows.itemOf(it, id) }
                        if (online == null || decoded == null) { bad += key; continue }
                        val base = parse(bases[key])
                        // This exact version was already known here and the title is gone here: it was deleted on this
                        // phone and the deletion is about to be sent. Never put it back (closeout §5).
                        if (cur == null && s.revs[key] == r.rev) continue
                        // ChatGPT F02: an imported title never loses its marker to a row written without it (Imports.keepMarker).
                        val next = com.hobbies.tracker.importx.Imports.keepMarker(cur, when {
                            cur == null -> decoded
                            adoptOnly && s.hashes[key] != null && s.hashes[key] != CloudRows.fingerprint(oldItemJson(cur)) -> cur // changed here since the last sync: sent next
                            adoptOnly -> decoded
                            else -> CloudRows.itemOf(CloudRows.rebase(CloudRows.item(cur), base, online, keepProgress = id in pending || base == null), id) ?: decoded
                        })
                        if (next != cur) { local.putItem(next); changed = true }
                        revs[key] = r.rev; bases[key] = online.toString()
                    }
                    "log" -> {
                        val id = CloudRows.rowNumber(r.kind, r.id, r.data, r.deleted) ?: run { bad += key; null } ?: continue
                        if (r.deleted) {
                            if (local.log(id) != null) {
                                // Known online before: deleted elsewhere. Never seen online: a different session that happens to
                                // have the number of a deleted one; it stays here untouched, and sending it pauses syncing (D44).
                                if (hashes[key] != null && key !in s.localOnly) { local.deleteLog(id); changed = true }
                            }
                            revs[key] = r.rev; hashes.remove(key)
                            continue
                        }
                        val log = CloudRows.logOf(r.data, id)
                        if (log == null) { bad += key; continue }
                        val cur = local.log(id)
                        // Same for a session: e.g. Undo right after the +1 was synced brings its own row back in this pull;
                        // the session stays removed here and the Undo is sent (found by the D44 pause, closeout §5).
                        if (cur == null && s.revs[key] == r.rev) continue
                        // P4-06 closeout (correction 3): a valid session whose title isn't here (set aside, or not readable
                        // yet) is set aside too: not taken, not remembered as sent, so it is never deleted online from here.
                        // It is read again on every sync and taken as soon as its title is here.
                        if (local.item(log.itemId) == null) { bad += key; continue }
                        // Round 2 (review A F1): so is a session whose title is set aside (known here or not).
                        if ("item:${log.itemId}" in s.unreadable || "item:${log.itemId}" in bad) { bad += key; continue }
                        if (cur != log) { local.putLog(log); changed = true }
                        revs[key] = r.rev; hashes[key] = CloudRows.fingerprint(CloudRows.log(log))
                    }
                    "prefs" -> {
                        val online = r.data as? JsonObject ?: run { bad += key; null } ?: continue
                        if (r.id == "main" && !r.deleted) {
                            val mine = local.prefs()
                            val base = parse(bases[key])
                            val next = if (adoptOnly && s.hashes[key] != null && s.hashes[key] != CloudRows.fingerprint(mine)) mine
                                else CloudRows.rebase(mine, base, online)
                            if (next != mine) { local.applyPrefs(next); changed = true }
                            bases[key] = online.toString(); hashes[key] = CloudRows.fingerprint(local.prefs())
                        }
                        revs[key] = r.rev
                    }
                    "rpg" -> { heroRows += r; revs[key] = r.rev }
                    else -> revs[key] = r.rev
                }
            }
            // The hero: replaced whole when another device is its writer, otherwise only noted. ChatGPT P4-SAFE F02: in the
            // same exclusive hold (and so the same save gate) as the page's titles and sessions, so a backup never sees the
            // page applied without its hero.
            for (r in heroRows.filter { it.id == "hero" && !it.deleted }) {
                // P7-04a (D531): a hero from a newer app (or a malformed format) is never taken over: set aside (read again on
                // every sync) and remembered, so nothing here replaces, claims or uploads over it.
                if (HeroSections.newerThanMe(r.data)) {
                    bad += r.key
                    if (!newer) notes += NEWER_NOTE
                    newer = true
                    continue
                }
                val wasNewer = newer
                newer = false
                if (wasNewer && !state.heroElsewhere) {
                    // Internal re-check (closeout M2): the hero this phone was blocked on (a newer app's, or the old writer's
                    // sent during a handover) is readable now: it is newer than this phone's copy, so it is taken, never
                    // overwritten by the copy held back while it was blocked.
                    // Review fix (A2): hero changes made here while blocked (never sent) are kept in a recovery copy first.
                    // ChatGPT closeout F05: the copy is made and checked BEFORE the take, or there is no take (fail closed:
                    // the hero can't be read for the copy, or the copy can't be written). Named by the SHA-256 of exactly
                    // what it keeps (one copy per held-back hero, also when the take keeps failing).
                    val unsent = local.heroHasClass() && s.hashes["rpg:hero"] != local.heroFingerprint()
                    val kept = !unsent || runCatching {
                        val text = (local.heroCloud() ?: error("unreadable")).toString()
                        local.keepCopy("hero-not-sent-${sha256(text)}.json", text)
                    }.isSuccess
                    if (unsent && kept && HELD_BACK_COPY !in notes) notes += HELD_BACK_COPY
                    if (kept && local.replaceHero(r.data)) {
                        hashes["rpg:hero"] = local.heroFingerprint(); changed = true; takeFailed = false
                        notes += "Your hero online can be read by this version now and was brought to this phone."
                    } else {
                        // re-review NEW-1: a failed take keeps the block (fail closed), never lets the held-back copy be sent over it.
                        // P7-04c (D748, P7-04a-8): and says so once (closeout F03: once until a take works, across restarts).
                        bad += r.key; newer = true
                        if (!takeFailed) { notes += TAKE_FAILED; takeFailed = true }
                    }
                } else if (state.heroElsewhere) {
                    // ChatGPT closeout F03: shown here only (another phone writes it). A failed take of a hero this phone was
                    // blocked on keeps the block, the set-aside key and the read-only state, and says so once, as above.
                    if (local.replaceHero(r.data)) { hashes["rpg:hero"] = local.heroFingerprint(); changed = true; takeFailed = false } else {
                        bad += r.key
                        if (wasNewer) { newer = true; if (!takeFailed) { notes += TAKE_FAILED; takeFailed = true } }
                    }
                } else if (local.heroHasClass() && r.updatedBy != "phone" && r.rev != s.revs[r.key]) {
                    notes += "A hero change from ${r.updatedBy ?: "elsewhere"} was ignored: this phone keeps your hero."
                }
            }
        }
        collision?.let { pause(it); return null }
        // ChatGPT closeout F01 (P7-06 C1): a today row online at a rev this phone never confirmed (its own write whose answer
        // was lost, or any other write) makes the confirmed today content and key unreliable: forget them, so the next
        // push builds the row again and sends it if it differs from what this phone last confirmed.
        val todayMoved = heroRows.any { it.id == HeroToday.ID && it.rev != s.revs[TODAY_KEY] }
        save(state.copy(revs = revs, bases = bases, hashes = hashes, notes = notes.takeLast(10), localOnly = s.localOnly, heroNewer = newer, heroTakeFailed = takeFailed,
            todayFp = if (todayMoved) null else state.todayFp, todayKey = if (todayMoved) null else state.todayKey))
        if (newer != s.heroNewer) local.setHeroReadOnly(state.heroElsewhere || newer)
        if (changed) local.changedFromRemote()
        return bad
    }

    /** D44: an online title or session that has the number of a different one made here and never sent. */
    private suspend fun collisionIn(rows: List<RemoteRow>, s: SyncState): String? {
        for (r in rows) {
            val id = CloudRows.rowNumber(r.kind, r.id, r.data, r.deleted) ?: run {
                // Round 3: a set-aside row on the number of a title or session made here and never sent: another history
                // used that number. Never taken, never overwritten; syncing waits (D44) instead of stalling silently.
                // Extra check (C3 F1, E4): a key this phone already knows online (fingerprint, base or change number; e.g. its
                // own title after updating from before B04b) is its own, never a collision. Being set aside here is not
                // knowing it (a session made here on a set-aside title is set aside too).
                val n = Ids.number(r.id)
                val known = s.bases[r.key] != null || s.revs[r.key] != null || s.hashes[r.key] != null
                if (n != null && !r.deleted && !known) when (r.kind) {
                    "item" -> local.item(n)?.let { cur ->
                        return "“${cur.title}” on this phone has the same number as a title from another device that can't be read as itself. Nothing was overwritten; syncing waits for your choice." }
                    "log" -> if (local.log(n) != null)
                        return "A session on this phone has the same number as a session from another device that can't be read as itself. Nothing was overwritten; syncing waits for your choice."
                }
                null
            } ?: continue
            if (r.deleted) {
                // P4-06 closeout (correction 2): an online deletion this phone never knew, on the number of a title made
                // here and never sent: a different title (another history) used that number. Never deleted here (D44).
                if (r.kind == "item") {
                    val cur = local.item(id) ?: continue
                    if (s.bases[r.key] == null && s.revs[r.key] == null)
                        return "“${cur.title}” on this phone has the same number as a title deleted on another device. Nothing was deleted or overwritten; syncing waits for your choice."
                }
                continue
            }
            when (r.kind) {
                "item" -> {
                    val cur = local.item(id) ?: continue
                    val online = r.data as? JsonObject ?: continue
                    if (s.bases[r.key] == null && s.revs[r.key] == null && !CloudRows.same(CloudRows.item(cur), online))
                        return "“${cur.title}” on this phone has the same number as a different title from another device. Nothing was overwritten; syncing waits for your choice."
                }
                "log" -> {
                    val cur = local.log(id) ?: continue
                    val theirs = CloudRows.logOf(r.data, id) ?: continue
                    if (s.hashes[r.key] == null && !CloudRows.same(CloudRows.log(cur), CloudRows.log(theirs)))
                        return "A session on this phone has the same number as a different session from another device. Nothing was overwritten; syncing waits for your choice."
                }
            }
        }
        return null
    }

    /** Before B04b titles were fingerprinted without the extra column. */
    private fun oldItemJson(i: Item): JsonElement = CloudRows.item(i)

    // ------------------------------------------------------------------ outgoing operations (the outbox)

    private suspend fun pushOutbox(): Outcome? {
        val entries = local.outbox()
        if (entries.isEmpty()) return null
        val byItem = LinkedHashMap<Long, MutableList<OutboxEntry>>()
        entries.forEach { byItem.getOrPut(it.itemId) { mutableListOf() } += it }
        titles@ for ((itemId, list) in byItem) {
            val key = "item:$itemId"
            // P4-06 closeout (correction 3): the title is set aside online (it can't be read as this title now): its
            // operations wait here untouched; nothing is sent onto that row.
            if (key in state.unreadable) continue
            val baseJson = parse(state.bases[key])
            var rev = state.revs[key]
            if (baseJson == null || rev == null) {
                // Never online yet: the title and its logs go up as they are with the edits (nothing to merge with).
                local.exclusive { list.forEach { local.outboxDone(it.seq) } }
                continue
            }
            var online: Item = CloudRows.itemOf(baseJson, itemId) ?: continue
            var onlineJson: JsonObject = baseJson
            for (e in list) {
                var tries = 0
                // B17 closeout F01: the online rows of other titles this operation read or changed (its promotion), newer
                // than the last pull; and titles found deleted online meanwhile.
                val fresh = HashMap<Long, Pair<JsonObject, Long>>()
                val gone = HashSet<Long>()
                val finishParam = if (e.kind == "FINISH") OpReplay.param(e) else null
                while (true) {
                    if (++tries > 6) throw ServerError("Too many changes to the same title at once; trying again later.")
                    // P4-03 closeout F06: a finish queued while a moment was on is sent without its promotion once that
                    // moment is switched off. Final F06-R: the switch is read for EACH attempt, inside local.exclusive (the
                    // lock the switch is written under), right before planning. A toggle that lands after this read, while
                    // the request is on its way (no network inside the lock), is settled when the answer is saved: see
                    // [settlePromotion], which runs under that same lock and archives any pick of a moment that is off.
                    val offNow = if (finishParam?.promote == true) local.exclusive { switchedOff() } else emptySet()
                    val plan = if (finishParam?.promote == true && online.moment !in offNow) OpReplay.planFinish(e, online, onlineMoment(online.moment, fresh, gone, itemId)) else OpReplay.plan(e, online)
                    when (val p = plan) {
                        is OpReplay.Plan.Drop -> {
                            // B17 closeout F01: the operation's own session is already online (it was applied, its answer
                            // got lost, and the pull brought it back): it is done, and its session is never removed.
                            val already = p.removeLocalLog != null && state.hashes["log:${p.removeLocalLog}"] != null
                            local.exclusive {
                                if (!already) p.removeLocalLog?.let { local.deleteLog(it) }
                                p.restoreLog?.let { l -> if (local.item(l.itemId) != null) local.putLog(l) }
                                // A finish that isn't sent (already finished online): the pick here follows the online one.
                                if (finishParam != null) settlePromotion(finishParam.promoted,
                                    onlineMoment(online.moment, fresh, gone, itemId).firstOrNull { it.status == com.hobbies.tracker.data.Status.ACTIVE }?.id, fresh)
                                local.outboxDone(e.seq)
                            }
                            break
                        }
                        is OpReplay.Plan.Send -> {
                            // F01: the promotion goes in the same atomic request (compare-and-set on the promoted title too).
                            val promo = p.promoted?.let { n -> onlineRow(n.id, fresh)?.let { (js, r) -> Triple(n, js, r) } }
                            val writes = buildJsonArray {
                                add(buildJsonObject { put("kind", "item"); put("id", itemId.toString()); put("mode", "replace"); put("base_rev", rev); put("data", withExtraOf(CloudRows.item(p.after), onlineJson)) })
                                promo?.let { (n, js, r) -> add(buildJsonObject { put("kind", "item"); put("id", n.id.toString()); put("mode", "replace"); put("base_rev", r); put("data", withExtraOf(CloudRows.item(n), js)) }) }
                                p.log?.let { l -> add(buildJsonObject { put("kind", "log"); put("id", l.id.toString()); put("mode", "create"); put("data", CloudRows.log(l)) }) }
                                p.deleteLogId?.let { add(buildJsonObject { put("kind", "log"); put("id", it.toString()); put("mode", "delete") }) }
                            }
                            val res = remote.write(writes, true, e.opId, e.hash, state.epoch, device)
                            // ChatGPT closeout F01: an answer that doesn't answer every write is refused before anything is recorded.
                            if (str(res, "status") in SETTLING) checkWriteAnswer(writes.map { it.jsonObject }, str(res, "status"), results(res))
                            when (str(res, "status")) {
                                "applied" -> {
                                    val rows = results(res)
                                    rows.firstOrNull { it.kind == "item" && it.id == itemId.toString() }?.let { onlineJson = it.data as JsonObject; online = CloudRows.itemOf(it.data, itemId) ?: online; rev = it.rev }
                                    val revs = state.revs.toMutableMap(); val hashes = state.hashes.toMutableMap()
                                    rows.filter { it.kind == "log" }.forEach { revs[it.key] = it.rev; if (it.deleted) hashes.remove(it.key) else Ids.number(it.id)?.let { n -> CloudRows.logHash(it.data, n) }?.let { h -> hashes[it.key] = h } }
                                    revs[key] = rev!!
                                    // F01: the promoted title (and any pick the server moved back to Up next) as they are online now.
                                    val others = rows.filter { it.kind == "item" && it.id != itemId.toString() && it.data is JsonObject && Ids.number(it.id) != null }
                                    others.forEach { revs[it.key] = it.rev; fresh[Ids.number(it.id)!!] = (it.data as JsonObject) to it.rev }
                                    save(state.copy(revs = revs, hashes = hashes, bases = state.bases + (key to onlineJson.toString()) + others.associate { it.key to it.data.toString() }))
                                    local.exclusive {
                                        p.log?.let { l -> val mine = local.log(l.id); if (mine != null && mine != l) local.putLog(l) }
                                        if (finishParam != null) settlePromotion(finishParam.promoted, p.promoted?.id, fresh)
                                        local.outboxDone(e.seq)
                                    }
                                    break
                                }
                                "duplicate" -> {
                                    // Applied before (the answer got lost): read the title as it is now.
                                    val now = remote.get("item", itemId.toString())
                                    if (now != null && !now.deleted) { onlineJson = now.data as JsonObject; online = CloudRows.itemOf(now.data, itemId) ?: online; rev = now.rev }
                                    // F01: and the titles its promotion may have changed, so they are not sent again as edits.
                                    val touched = setOfNotNull(finishParam?.promoted, p.promoted?.id).mapNotNull { id -> remote.get("item", id.toString())?.takeIf { !it.deleted && it.data is JsonObject && Ids.number(it.id) != null } }
                                    touched.forEach { fresh[Ids.number(it.id)!!] = (it.data as JsonObject) to it.rev }
                                    save(state.copy(revs = state.revs + (key to rev!!) + touched.associate { it.key to it.rev }, bases = state.bases + (key to onlineJson.toString()) + touched.associate { it.key to it.data.toString() }))
                                    local.exclusive {
                                        if (finishParam != null) settlePromotion(finishParam.promoted, touched.firstOrNull { (it.data as JsonObject)["status"]?.jsonPrimitive?.contentOrNull == "ACTIVE" }?.id?.let { Ids.number(it) }, fresh)
                                        local.outboxDone(e.seq)
                                    }
                                    break
                                }
                                "conflict" -> {
                                    // F01: another title of this request (the promoted one) changed online: read it again and plan again.
                                    results(res).filter { it.kind == "item" && it.id != itemId.toString() && it.data is JsonObject && !it.deleted && Ids.number(it.id) != null }
                                        .forEach { fresh[Ids.number(it.id)!!] = (it.data as JsonObject) to it.rev }
                                    val mine = results(res).firstOrNull { it.kind == "item" && it.id == itemId.toString() }
                                    if (mine == null || mine.deleted || mine.data !is JsonObject) {
                                        val logConflict = results(res).firstOrNull { it.kind == "log" && it.data is JsonObject }
                                        if (logConflict != null) {
                                            // D44: the session's number is taken online by a different session. Nothing was
                                            // applied (one transaction); the change waits here whole until you choose.
                                            local.changedFromRemote()
                                            return pause("A +1 on this phone has a session number that another device already used. Nothing was sent or lost; syncing waits for your choice.")
                                        }
                                        throw ServerError("The online profile refused a change (conflict).")
                                    }
                                    // Round 2 (review B F3): the title became set aside online since it was read: its
                                    // operations wait here untouched (nothing is planned onto that row).
                                    if (CloudRows.rowNumber(mine.kind, mine.id, mine.data, false) == null) { setAside(listOf(key)); continue@titles }
                                    onlineJson = mine.data; online = CloudRows.itemOf(mine.data, itemId) ?: online; rev = mine.rev
                                }
                                "aside" -> {
                                    // Round 2/3: the server refused a row of it because that row is set aside online;
                                    // nothing was applied. Which row decides (round 3: never the readable title instead).
                                    val refused = results(res).filter { it.updatedBy == "aside" }
                                    // The title itself: its operations wait here untouched.
                                    if (refused.any { it.kind == "item" && it.id == itemId.toString() }) { setAside(listOf(key)); continue@titles }
                                    // Only the title to promote: the finish goes without it (planned again, like a deleted one).
                                    if (refused.isNotEmpty() && refused.all { it.kind == "item" }) {
                                        refused.forEach { r -> Ids.number(r.id)?.let { gone += it } }
                                        setAside(refused.map { it.key }); continue
                                    }
                                    // A session of this change: syncing waits for your choice (D44), nothing lost.
                                    local.changedFromRemote()
                                    return pause("A change on this phone meets an online session that can't be read as itself. Nothing was sent or lost; syncing waits for your choice.")
                                }
                                "deleted" -> {
                                    val rs = results(res)
                                    val itemGone = rs.any { it.kind == "item" && it.id == itemId.toString() && it.updatedBy == "deleted" }
                                    // F01: only the title to promote was deleted online: the finish goes without it (planned again).
                                    val promoGone = rs.filter { it.kind == "item" && it.id != itemId.toString() && it.updatedBy == "deleted" }
                                    if (!itemGone && promoGone.isNotEmpty()) { promoGone.forEach { r -> Ids.number(r.id)?.let { gone += it } }; continue }
                                    val logKey = p.log?.let { "log:${it.id}" }
                                    if (!itemGone && logKey != null && state.hashes[logKey] == null) {
                                        // D44: the session's number belongs to a session deleted online. Its progress is never
                                        // sent without it, and the deleted session is never brought back by itself.
                                        local.changedFromRemote()
                                        return pause("A +1 on this phone has the number of a session that was deleted online. Nothing was sent or lost; syncing waits for your choice.")
                                    }
                                    local.exclusive { local.outboxDone(e.seq) }
                                    break
                                }
                                "epoch" -> { save(state.copy(needs = "epoch")); return Outcome.Needs("epoch") }
                                "stale" -> {
                                    // Closeout §4: this operation id was used in a save history that was replaced, and its
                                    // effect isn't in the profile now. It is not acknowledged; it waits here until you choose.
                                    local.changedFromRemote()
                                    return pause("A change on this phone belongs to an online profile that was replaced. Nothing was sent or lost; syncing waits for your choice.")
                                }
                                "mismatch", "invalid" -> {
                                    local.exclusive { local.outboxDone(e.seq) }
                                    save(state.copy(notes = (state.notes + "A change couldn't be sent (${str(res, "status")}) and was kept on this phone only.").takeLast(10)))
                                    break
                                }
                                else -> throw ServerError(str(res, "message") ?: "The online profile refused a change.")
                            }
                        }
                    }
                }
            }
            // Every operation of this title is confirmed: its progress now comes from online; other unsent edits stay.
            local.exclusive {
                if (local.outbox().none { it.itemId == itemId }) {
                    val cur = local.item(itemId)
                    if (cur != null) {
                        val next = CloudRows.itemOf(CloudRows.rebase(CloudRows.item(cur), baseJson, onlineJson, keepProgress = false), itemId)
                            ?.let { com.hobbies.tracker.importx.Imports.keepMarker(cur, it) } // ChatGPT F02
                        if (next != null && next != cur) local.putItem(next)
                    }
                }
            }
        }
        local.changedFromRemote()
        return null
    }

    /** F01: a title as last read from the online profile ([fresh] first, then the last pull), with its change number. */
    private fun onlineRow(id: Long, fresh: Map<Long, Pair<JsonObject, Long>>): Pair<JsonObject, Long>? =
        fresh[id] ?: run { val k = "item:$id"; val js = parse(state.bases[k]); val r = state.revs[k]; if (js != null && r != null && k !in state.unreadable) js to r else null }

    /** F01: the online titles of [moment] (to plan a promotion on), without titles deleted online. */
    private fun onlineMoment(moment: com.hobbies.tracker.data.Moment, fresh: Map<Long, Pair<JsonObject, Long>>, gone: Set<Long>, finishing: Long): List<Item> {
        val ids = state.bases.keys.filter { it.startsWith("item:") }.mapNotNull { Ids.number(it.removePrefix("item:")) }.toSet() + fresh.keys
        // Round 3: a title set aside online is never planned on (its last known version may be out of date).
        return ids.filter { it != finishing && it !in gone && "item:$it" !in state.unreadable }.mapNotNull { id -> onlineRow(id, fresh)?.let { CloudRows.itemOf(it.first, id) } }.filter { it.moment == moment }
    }

    /**
     * F01: after the finish is online, this phone's pick follows what the online profile decided: the title promoted here
     * ([localPick]) goes back to the online state if online chose differently (a queue changed on the web meanwhile), and
     * the title promoted online ([onlinePick]) becomes the pick here. Only the status, queue place and start time move,
     * and only if this phone hasn't changed them since. Runs inside [LocalSave.exclusive].
     */
    private suspend fun settlePromotion(localPick: Long?, onlinePick: Long?, fresh: Map<Long, Pair<JsonObject, Long>>) {
        // Final closeout C01: online promoted the same title as this phone, so there is nothing to follow. Whatever this
        // phone did with it since (put it on hold, finished it, ...) is newer and goes online with the next edits.
        if (localPick != onlinePick) for (id in setOfNotNull(localPick, onlinePick)) {
            val cur = local.item(id) ?: continue
            // Extra check (C3 F2): a title set aside online follows its last version read here (never planned on, but this
            // phone's own promotion of it is undone, so there is one pick).
            val o = (onlineRow(id, fresh)?.first ?: parse(state.bases["item:$id"]))?.let { CloudRows.itemOf(it, id) } ?: continue
            val mayFollow = if (id == localPick && id != onlinePick) cur.status == com.hobbies.tracker.data.Status.ACTIVE else cur.status == com.hobbies.tracker.data.Status.UP_NEXT || id == localPick
            if (mayFollow && (cur.status != o.status || cur.queueOrder != o.queueOrder || cur.startedAt != o.startedAt))
                local.putItem(cur.copy(status = o.status, queueOrder = o.queueOrder, startedAt = o.startedAt))
        }
        // P4-03 final F06-R (switch wins): called under local.exclusive, the lock the moment switch is written under, so
        // the switch read here is current. If a moment was switched off while the request was on its way, whatever pick
        // online made (or this phone followed) is archived here at once, as the switch itself would, and the next
        // outgoing edits (pushEdits, same sync) take that archive online.
        val off = switchedOff()
        if (off.isNotEmpty()) com.hobbies.tracker.data.MomentSwitch.reconcile(local.items(), off).filter { it.moment in off }.forEach { local.putItem(it) }
    }

    /** P4-03: the switchable moments that are off in this phone's settings. Missing field = off (D100); unreadable = all off. */
    private suspend fun switchedOff(): Set<com.hobbies.tracker.data.Moment> = runCatching { local.prefs() }.getOrNull()?.let { p ->
        com.hobbies.tracker.data.MomentSwitch.SWITCHABLE.filter { m -> (p[com.hobbies.tracker.data.UiPrefs.MOMENT_ON_PREFIX + m.name] as? JsonPrimitive)?.booleanOrNull != true }.toSet()
    } ?: com.hobbies.tracker.data.MomentSwitch.SWITCHABLE

    /** Fields the online row has but this write doesn't (e.g. added by a newer web version) are kept. */
    private fun withExtraOf(data: JsonObject, online: JsonObject): JsonObject = JsonObject(online + data)

    private fun results(res: JsonObject): List<RemoteRow> = writeResults(res)

    // ------------------------------------------------------------------ outgoing edits

    private suspend fun pushEdits(sendStatus: Boolean): Outcome? {
        val writes = mutableListOf<JsonObject>()
        val pendingItems = local.outbox().map { it.itemId }.toSet()
        val items = local.items()
        val present = HashSet<String>()
        // P4-06 closeout (correction 3): rows set aside online are never written, edited or deleted from here.
        var aside = state.unreadable.toSet()
        for (i in items) {
            val key = "item:${i.id}"; present += key
            if (key in aside) continue
            val mine = CloudRows.item(i)
            val base = parse(state.bases[key])
            if (base == null && state.revs[key] != null) continue // deleted online meanwhile; the next pull settles it
            // A title that was never online is created: if another device already used its id, nothing is overwritten.
            if (base == null) { writes += write("item", i.id.toString(), "create", mine, null); continue }
            val diff = CloudRows.changed(mine, base, skipProgress = i.id in pendingItems)
            if (diff.isNotEmpty()) writes += write("item", i.id.toString(), "merge", JsonObject(base + diff), base)
        }
        // Titles deleted here.
        state.revs.keys.filter { it.startsWith("item:") && it !in present && state.bases.containsKey(it) && it !in aside }.forEach { key ->
            writes += buildJsonObject { put("kind", "item"); put("id", key.removePrefix("item:")); put("mode", "delete") }
        }
        // Settings: the fields that differ from the online version last seen are sent (field by field).
        val prefs = local.prefs()
        val prefsBase = parse(state.bases["prefs:main"])
        if (prefsBase == null) {
            if (state.hashes["prefs:main"] != CloudRows.fingerprint(prefs)) writes += write("prefs", "main", "merge", prefs, null)
        } else {
            val diff = CloudRows.changed(prefs, prefsBase, skipProgress = false)
            if (diff.isNotEmpty()) writes += write("prefs", "main", "merge", JsonObject(prefsBase + diff), prefsBase)
        }
        // P4-14b closeout F03 (+ re-review F03-R): the hero is read once with its own fingerprint, and only that fingerprint
        // is recorded when the server confirms: a change made after the read (a mark during the upload) still differs, stays
        // waiting and is sent by the next sync. P7-04a (D533): the display row is built from that same read.
        val heroPush = heroPushNow(items)
        if (sendStatus) local.status()?.let { writes += write("status", "phone", "put", it as? JsonObject ?: JsonObject(emptyMap()), null) }

        send(writes, setOf("item", "prefs", "status"))?.let { return it }
        aside = state.unreadable.toSet() // titles the answer just set aside (round 2), with their sessions
        // Sessions go after their titles, and only for titles that are online now: a session is never sent while its
        // title's number could still turn out to belong to a different title online (closeout §5, references stay right).
        val logWrites = mutableListOf<JsonObject>()
        val itemIds = local.items().map { it.id }.toSet()
        val logsHere = HashSet<String>()
        for (l in local.logs()) {
            val key = "log:${l.id}"; logsHere += key
            if (l.itemId !in itemIds || key in state.localOnly || state.bases["item:${l.itemId}"] == null || key in aside || "item:${l.itemId}" in aside) continue
            val data = CloudRows.log(l)
            if (state.hashes[key] != CloudRows.fingerprint(data)) logWrites += write("log", l.id.toString(), "create", data, null)
        }
        val heldBack = mutableListOf<String>()
        for (key in state.hashes.keys.filter { it.startsWith("log:") && it !in logsHere && it !in aside }) {
            // Round 2 (review A F1): a session removed here whose title is set aside online now (it was removed before the
            // title was set aside, so this phone can't know its title any more): the online row says; never deleted then.
            if (aside.any { it.startsWith("item:") }) {
                val online = remote.get("log", key.removePrefix("log:"))
                val parent = online?.takeIf { !it.deleted }?.let { CloudRows.logOf(it.data, Ids.number(it.id) ?: -1)?.itemId }
                if (online != null && !online.deleted && (parent == null || "item:$parent" in aside ||
                        CloudRows.rowNumber(online.kind, online.id, online.data, false) == null)) { heldBack += key; continue }
            }
            logWrites += buildJsonObject { put("kind", "log"); put("id", key.removePrefix("log:")); put("mode", "delete") }
        }
        if (heldBack.isNotEmpty()) setAside(heldBack)
        send(logWrites, setOf("log"))?.let { return it }
        heroPush?.let { pushHero(it) }
        return null
    }

    /**
     * P7-04a (design §4.3, D533): what goes to the hero rows now. The hero (when it changed) and its display row go in one
     * atomic call, hero first (so the view's `rev` is higher). When only the view is out of date (a new ownership
     * generation after the first write or "Replace my online profile", a new save history, a new view version), the view
     * alone is sent, but only while the online hero is exactly this phone's current one (its last acknowledged
     * fingerprint). Nothing while another device writes the hero or the online hero is from a newer app (D531).
     *
     * P7-06 C1 (plan §3.3, D606): today's row `rpg/hero_today` goes in the same call, after the view: always with a hero
     * write (an older today row would describe an older hero), and alone (naming the hero row's rev, like a view alone)
     * when its content changed while the online hero is this phone's confirmed one. Its change key ([todayKey]) is checked
     * first: equal key = nothing is read or computed. No content (the reward round still has something to pay) = no
     * today row this sync, and the key is not recorded, so the next sync looks again. A refused today row never holds the
     * hero or the view back and is not resent until its content or the hero changes.
     */
    private suspend fun heroPushNow(items: List<com.hobbies.tracker.data.Item>? = null): HeroPush? {
        if (state.heroElsewhere || state.heroNewer || "rpg:hero" in state.unreadable || !local.heroHasClass()) return null
        val gen = state.heroGen ?: headGen
        val cur = local.heroFingerprint()
        val now = clock()
        val key = todayKey(cur, gen, now, items)
        val heroOk = state.hashes["rpg:hero"] == cur
        val viewOk = state.hashes[VIEW_KEY] == viewFp(cur, gen, state.epoch)
        if (heroOk && viewOk && (key == null || key == state.todayKey)) return null
        val exact = if (key != null) local.heroCloudToday(now) else null
        val (h, fp) = exact?.let { it.hero to it.fp } ?: local.heroCloudExact() ?: return null
        val hero = h as? JsonObject ?: return null
        // ChatGPT closeout F04: a display row that isn't valid JSON for the server (a non-finite number) or that this app's
        // own strict reader would refuse or partly hide is never sent; the hero still is.
        val content = exact?.content?.takeIf { HeroToday.sendable(HeroToday.wrap(it, gen, state.epoch, null)) }
        val tFp = content?.let { todayFp(it, fp, gen, state.epoch) }
        // ChatGPT closeout F02: the key is confirmed only when the inputs the content was really built from give the same
        // key as the one read before (a change between the two reads, even one undone since, leaves no key: built again).
        val builtKey = exact?.keyText?.let { keyOf(fp, gen, exact.items, exact.logs, it) }
        val sureKey = key?.takeIf { it == builtKey }
        val acked = state.hashes["rpg:hero"] == fp
        // ChatGPT closeout F03: a view that is still too big after its trim, or not sendable, is left out (the hero goes).
        fun viewOf(row: JsonObject, rev: Long?) = HeroView.build(row, gen, state.epoch, heroRev = rev).takeIf { HeroView.sendable(it) }
        if (!acked) return HeroPush(hero, viewOf(hero, null), fp, viewFp(fp, gen, state.epoch), gen,
            today = content?.let { HeroToday.wrap(it, gen, state.epoch, null) }, todayFp = tFp, todayKey = sureKey)
        val viewNeeded = state.hashes[VIEW_KEY] != viewFp(fp, gen, state.epoch)
        // Nothing to send: the content online is this one; the key is remembered so the next sync with nothing changed
        // computes nothing. No content = rewards still to pay: looked at again next time.
        fun quiet(): HeroPush? { if (sureKey != null && tFp != null && sureKey != state.todayKey) save(state.copy(todayKey = sureKey)); return null }
        if (!viewNeeded && (tFp == null || tFp == state.todayFp)) return quiet()
        // A today row refused in this exact form (this content naming the hero rev this phone knows): not sent again.
        if (!viewNeeded && state.todayRefused == "$tFp|${state.revs["rpg:hero"]}") return quiet()
        // ChatGPT closeout F03: a view alone is built from the hero row exactly as it is online (read now, never from data
        // recomputed here) and names that row's rev; if the online hero is not the one this phone last confirmed, no view.
        // P7-06 C1: the same check for a today row sent alone (it names that rev too).
        val online = remote.get("rpg", "hero") ?: return null
        if (online.deleted || online.rev != state.revs["rpg:hero"]) return null
        val data = online.data as? JsonObject ?: return null
        if (HeroSections.newerThanMe(data)) { markHeroNewer(); return null }
        val todayNeeded = tFp != null && tFp != state.todayFp && "$tFp|${online.rev}" != state.todayRefused
        val view = if (viewNeeded) viewOf(data, online.rev) else null
        if (view == null && !todayNeeded) return quiet()
        return HeroPush(null, view, fp, viewFp(fp, gen, state.epoch), gen,
            today = if (todayNeeded) HeroToday.wrap(content!!, gen, state.epoch, online.rev) else null, todayFp = tFp, todayKey = sureKey)
    }

    /**
     * The hero row (null: only display rows are sent), the view (null: not sent), today's row (null: not sent), and the
     * fingerprints recorded once the server confirms.
     */
    private class HeroPush(val hero: JsonObject?, val view: JsonObject?, val heroFp: Int, val viewFp: Int, val gen: Int,
        val today: JsonObject? = null, val todayFp: String? = null, val todayKey: String? = null) {
        fun without(viewToo: Boolean, todayToo: Boolean) = HeroPush(hero, if (viewToo) null else view, heroFp, viewFp, gen,
            if (todayToo) null else today, todayFp, todayKey)
    }

    /** P7-04a: the view's own fingerprint includes the hero it shows, the ownership generation and the save history. */
    private fun viewFp(heroFp: Int, gen: Int, epoch: String?) = "$heroFp|$gen|${epoch.orEmpty()}|${HeroView.V}|${HeroViewSections.VERSIONS}".hashCode()

    /** P7-06 C1: today's row fingerprint: its content, the hero it goes with, the generation and the save history. */
    private fun todayFp(content: JsonObject, heroFp: Int, gen: Int, epoch: String?) =
        HeroToday.sha256("${HeroToday.fingerprint(content)}|$heroFp|$gen|${epoch.orEmpty()}|${HeroToday.V}|${HeroToday.VERSIONS}")

    /**
     * P7-06 C1 (plan §3.3 "Cheap when nothing changed"): today's change key: a content hash of the title and session rows
     * this sync already loads (an edit, a delete or a pulled row changes it; a plain count would not), the local inputs
     * ([LocalSave.heroTodayKey]), the hero's fingerprint, the generation and the save history. Null: no today row here.
     */
    private suspend fun todayKey(heroFp: Int, gen: Int, now: Long, items: List<com.hobbies.tracker.data.Item>?): String? {
        val extra = local.heroTodayKey(now) ?: return null
        return keyOf(heroFp, gen, items ?: local.items(), local.logs(), extra)
    }

    /** The change key of these rows and settings (shared by the cheap check and the build's own inputs, F02). */
    private fun keyOf(heroFp: Int, gen: Int, items: List<com.hobbies.tracker.data.Item>, logs: List<com.hobbies.tracker.data.LogEntry>, extra: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        fun add(t: String) { md.update(t.toByteArray(Charsets.UTF_8)); md.update(0) }
        items.sortedBy { it.id }.forEach { add(it.toString()) }
        logs.sortedBy { it.id }.forEach { add(it.toString()) }
        add(extra); add("$heroFp|$gen|${state.epoch.orEmpty()}|${HeroToday.V}|${HeroView.V}")
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun send(all: List<JsonObject>, kinds: Set<String>): Outcome? {
        // ChatGPT closeout F04: a refusal of a row of these kinds with nothing to send now (it is back to the online version)
        // is obsolete: forgotten, so a later edit to the same content is tried again.
        val wanted = all.map { keyOf(it) }.toSet()
        state.refused.filterKeys { k -> k.substringBefore(':') !in kinds || k in wanted }.let { if (it != state.refused) save(state.copy(refused = it)) }
        // P7-04c (D746): a write the server refused as `invalid` is not sent again unchanged.
        val writes = all.filter { w -> state.refused[keyOf(w)]?.let { it != refusedFp(w) } ?: true }
        for (chunk in writes.chunked(200)) {
            val res = remote.write(JsonArray(chunk), false, null, null, state.epoch, device)
            when (str(res, "status")) {
                "applied", "partial" -> {
                    val rows = results(res)
                    checkWriteAnswer(chunk, str(res, "status"), rows) // ChatGPT closeout F01
                    settle(rows)
                    val sent = chunk.associateBy { keyOf(it) }
                    val refused = state.refused.toMutableMap()
                    var fresh = false
                    for (r in rows) when (r.updatedBy) {
                        "invalid" -> sent[r.key]?.takeIf { !callDependent(it) }?.let { if (refused.put(r.key, refusedFp(it)) == null) fresh = true }
                        "applied", "demoted" -> refused.remove(r.key)
                    }
                    if (refused != state.refused) save(state.copy(refused = refused))
                    if (fresh) note(ROW_REFUSED)
                    state.needs?.let { return Outcome.Needs(it) }
                }
                "epoch" -> { save(state.copy(needs = "epoch")); return Outcome.Needs("epoch") }
                else -> throw ServerError(str(res, "message") ?: "The online profile refused the changes (${str(res, "status")}).")
            }
        }
        return null
    }

    private fun keyOf(w: JsonObject) = "${str(w, "kind")}:${str(w, "id")}"

    /**
     * P7-04c (D746): what exactly a refused write sent, as SHA-256 (review fix: no 32-bit clash). ChatGPT closeout F04: with
     * its merge base and the row's change number as last seen online, so a refusal never outlives the online row it met.
     */
    private fun refusedFp(w: JsonObject): String =
        sha256("${str(w, "mode")}|${w["data"] ?: JsonNull}|${w["base"] ?: JsonNull}|${state.revs[keyOf(w)] ?: -1}")

    private fun sha256(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** Review fix (A1/B F1): "two current picks for one moment in one call" depends on the call, not on the row. */
    private fun callDependent(w: JsonObject) = str(w, "kind") == "item" && (w["data"] as? JsonObject)?.let { str(it, "status") } == "ACTIVE"

    /**
     * Closeout §6: this phone learned that another device is the hero's writer now. From here it only shows the hero
     * (no rewards, shop or gear: [LocalSave.setHeroReadOnly]). Hero changes made here that never reached the online
     * profile are kept in a recovery copy, and the online hero (the one that counts) is shown.
     */
    private suspend fun heroLost() {
        local.setHeroReadOnly(true)
        val unsent = local.heroHasClass() && state.hashes["rpg:hero"] != local.heroFingerprint()
        val notes = state.notes.toMutableList()
        if (unsent) local.heroCloud()?.let {
            local.keepCopy("hero-not-sent-${clock()}.json", it.toString())
            notes += "Your hero moved to another phone before this phone's latest hero changes were sent. They were kept in a recovery copy (Backup history)."
        } else notes += "Your hero now lives on another phone; this phone shows it but doesn't change it."
        val online = remote.get("rpg", "hero")
        val hashes = state.hashes.toMutableMap(); val revs = state.revs.toMutableMap()
        // P7-04a (D531): a hero from a newer app is never taken over (set aside, remembered; read again on every sync).
        val newer = online != null && !online.deleted && HeroSections.newerThanMe(online.data)
        if (newer) { if (!state.heroNewer) notes += NEWER_NOTE }
        // ChatGPT P4-SAFE F02: the hero is replaced under the same exclusive hold (save gate) as every other sync write.
        else if (online != null && !online.deleted && local.exclusive { local.replaceHero(online.data) }) {
            hashes["rpg:hero"] = local.heroFingerprint(); revs["rpg:hero"] = online.rev
            local.changedFromRemote()
        }
        save(state.copy(heroElsewhere = true, heroGen = null, hashes = hashes, revs = revs, notes = notes.takeLast(10),
            heroNewer = if (online != null && !online.deleted) newer else state.heroNewer,
            unreadable = if (newer) withSessions(state.unreadable + "rpg:hero") else state.unreadable))
    }

    private fun rpgWrite(id: String, data: JsonObject, base: JsonElement) = buildJsonObject {
        put("kind", "rpg"); put("id", id); put("mode", "replace"); put("base_rev", base); put("data", data)
    }

    private fun baseOf(key: String): JsonElement = state.revs[key]?.let { JsonPrimitive(it) } ?: JsonNull

    /**
     * Sends [p] (P7-04a, D533). [bases]: `base_rev` per row key after a conflict (every row read again and patched); a
     * lost answer after an applied write therefore converges on the next try. A refused view never holds the hero back:
     * the hero is sent again alone (the hero is what counts) and a note is kept. P7-06 C1: the same for today's row (no
     * note: it only hides today's numbers on the web until the next write); a refused today row is remembered by its
     * fingerprint and the hero rev it named ([SyncState.todayRefused]) and not sent again in that exact form.
     */
    private suspend fun pushHero(p: HeroPush, attempt: Int = 0, bases: Map<String, JsonElement> = emptyMap(), viewRefused: Boolean = false) {
        val heroBase = bases["rpg:hero"] ?: baseOf("rpg:hero")
        val viewBase = bases[VIEW_KEY] ?: baseOf(VIEW_KEY)
        val todayBase = bases[TODAY_KEY] ?: baseOf(TODAY_KEY)
        val writes = listOfNotNull(p.hero?.let { rpgWrite("hero", it, heroBase) }, p.view?.let { rpgWrite(HeroView.ID, it, viewBase) },
            p.today?.let { rpgWrite(HeroToday.ID, it, todayBase) })
        if (writes.isEmpty()) return
        val res = remote.write(JsonArray(writes), true, null, null, state.epoch, device, heroGen = state.heroGen)
        val rows = results(res)
        checkWriteAnswer(writes, str(res, "status"), rows) // ChatGPT closeout F01
        when (str(res, "status")) {
            "applied" -> {
                var revs = state.revs; var hashes = state.hashes
                rows.firstOrNull { it.id == "hero" }?.let { revs = revs + ("rpg:hero" to it.rev); hashes = hashes + ("rpg:hero" to p.heroFp) }
                rows.firstOrNull { it.id == HeroView.ID }?.let { revs = revs + (VIEW_KEY to it.rev); hashes = hashes + (VIEW_KEY to p.viewFp) }
                val todayRow = rows.firstOrNull { it.id == HeroToday.ID }
                todayRow?.let { revs = revs + (TODAY_KEY to it.rev) }
                // The first hero write claims the writer role and raises the generation in the same call: this phone now
                // holds it, and the view (made with the old number) is refreshed once right away (else on the next sync).
                val gen = lng(res, "heroGen")?.toInt()
                val mine = if (gen != null && (state.heroGen == null || state.heroGen != gen)) gen else state.heroGen
                save(state.copy(revs = revs, hashes = hashes, heroGen = mine,
                    // Review B-F2: a hero written without today's row (rewards still to pay) leaves the row online
                    // for an older hero: forget what was confirmed, so the next sync builds and sends it again.
                    todayFp = if (todayRow != null) p.todayFp else if (p.hero != null) null else state.todayFp,
                    todayKey = if (todayRow != null) p.todayKey else if (p.hero != null) null else state.todayKey,
                    todayRefused = if (todayRow != null) null else state.todayRefused))
                // F07: the note that the view was refused (and the hero sent) only once the server confirmed the hero.
                if (viewRefused) note(VIEW_REFUSED)
                if (gen != null) headGen = gen
                if (attempt < 2 && (p.view != null || p.today != null) && gen != null && gen != p.gen) heroPushNow()?.let { if (it.hero == null) pushHero(it, attempt + 1) }
            }
            "not_writer" -> heroLost()
            "conflict" -> {
                // Only this phone may write the hero (the server checks), so a newer row is its own earlier write whose
                // answer got lost, or one from before there was a writer: every row is read again (the answer carries
                // its current rev) and every base patched before the retry.
                // ChatGPT closeout F02: a hero row from a newer app in the answer is never written over (no retry).
                val onlineHero = rows.firstOrNull { it.id == "hero" }
                if (onlineHero != null && onlineHero.data !is JsonNull && HeroSections.newerThanMe(onlineHero.data)) { markHeroNewer(); return }
                // F07: an exhausted retry is reported, never silent (the hero stays waiting and is sent by the next sync).
                if (attempt >= 2) throw ServerError("The hero changed online while it was being sent. It stays on this phone and is sent again by the next sync.")
                pushHero(p, attempt + 1, rows.associate { r -> r.key to (if (r.data is JsonNull) JsonNull else JsonPrimitive(r.rev)) }, viewRefused)
            }
            "invalid", "deleted", "aside" -> {
                // Review round 1 (A MAJOR-2 / B minor 4): a display row the server refuses in any way (invalid, or a
                // deleted or set-aside row) never holds the hero back: the rest is sent without it (P7-06 C1: also today's).
                val refused = setOf("invalid", "deleted", "aside")
                val heroRow = rows.firstOrNull { it.id == "hero" }
                val viewRow = rows.firstOrNull { it.id == HeroView.ID }
                val todayRow = rows.firstOrNull { it.id == HeroToday.ID }
                val status = str(res, "status")
                // P7-04c (D746, DEFERRED "P7-04b review r1 (B)"): the server refuses a hero that is older than (or can't be
                // compared with) the online one (P7-04b D602). The refused answer carries the online hero: when it is from
                // a newer app (or malformed), this phone is blocked like on a pull (never resent every sync).
                if (p.hero != null && heroRow?.updatedBy == "invalid" && heroRow.data !is JsonNull && !heroRow.deleted &&
                    HeroSections.newerThanMe(heroRow.data)) { markHeroNewer(); return }
                val viewOut = p.view != null && viewRow?.updatedBy in refused
                val todayOut = p.today != null && todayRow?.updatedBy in refused
                if (todayOut) save(state.copy(todayRefused = "${p.todayFp}|${(p.today?.get("heroRev") as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: "hero"}"))
                val rest = p.without(viewToo = viewOut, todayToo = todayOut)
                val heroOut = p.hero != null && heroRow?.updatedBy in refused
                if ((viewOut || todayOut) && !heroOut && (rest.hero != null || rest.view != null || rest.today != null)) {
                    pushHero(rest, attempt, bases, viewRefused = viewRefused || viewOut)
                } else if (viewOut && p.hero == null) note(VIEW_REFUSED)
                else if (todayOut && p.hero == null && !viewOut) Unit
                else if (status == "invalid") note(if (p.hero == null) VIEW_REFUSED else "The hero couldn't be sent (refused).")
                else if (p.hero == null) note(VIEW_REFUSED)
                else throw ServerError(str(res, "message") ?: "The hero couldn't be sent.")
            }
            else -> throw ServerError(str(res, "message") ?: "The hero couldn't be sent.")
        }
    }

    /**
     * P7-04a (D531, ChatGPT closeout F02): the online hero comes from a newer app. Remembered at once (survives restarts),
     * the hero key is read again on every sync, and this phone's hero becomes read-only.
     */
    private suspend fun markHeroNewer() {
        if (!state.heroNewer) note(NEWER_NOTE)
        save(state.copy(heroNewer = true, heroChecked = true, unreadable = withSessions(state.unreadable + "rpg:hero")))
        local.setHeroReadOnly(true)
    }

    /** A note for Settings, not repeated when it is already the latest one. */
    private fun note(text: String) { if (state.notes.lastOrNull() != text) save(state.copy(notes = (state.notes + text).takeLast(10))) }

    private fun write(kind: String, id: String, mode: String, data: JsonObject, base: JsonObject?) = buildJsonObject {
        put("kind", kind); put("id", id); put("mode", mode); put("data", data)
        if (mode == "merge") put("base", base ?: JsonNull)
    }

    /** Records what the online profile now has for each written row, and takes it over here where it differs. */
    private suspend fun settle(rows: List<RemoteRow>) {
        val revs = state.revs.toMutableMap(); val bases = state.bases.toMutableMap(); val hashes = state.hashes.toMutableMap()
        val localOnly = state.localOnly.toMutableList()
        val notes = state.notes.toMutableList()
        var changed = false
        var collision: String? = null
        val aside = state.unreadable.toMutableList()
        val known = state // before this answer: was the row known online?
        local.exclusive {
            val pending = local.outbox().map { it.itemId }.toSet()
            for (r in rows) {
                val key = r.key
                // P4-06 (D126): a title or session row in another spelling (an old one the server answered with) is left
                // aside here, never read as another number (and never stops the sync).
                if ((r.kind == "item" || r.kind == "log") && Ids.number(r.id) == null) continue
                // Closeout (correction 3): a row the server answered with that can't be read as this title or session
                // (its own id field or title number) is set aside: nothing here takes it over or remembers it as sent.
                if ((r.kind == "item" || r.kind == "log") && (r.updatedBy == "applied" || r.updatedBy == "demoted") &&
                    CloudRows.rowNumber(r.kind, r.id, r.data, r.deleted) == null) { aside += key; continue }
                when (r.updatedBy) { // here: the per-row status
                    // Round 2: the server refused a write onto a set-aside row (or a session of a set-aside title).
                    "aside" -> { if (r.kind == "item" || r.kind == "log") aside += key }
                    "applied", "demoted" -> {
                        revs[key] = r.rev
                        when (r.kind) {
                            "item" -> if (r.deleted) bases.remove(key) else {
                                val id = Ids.number(r.id)!!; val online = r.data as JsonObject
                                val cur = local.item(id)
                                val oldBase = parse(bases[key])
                                bases[key] = online.toString()
                                if (cur != null) {
                                    val next = CloudRows.itemOf(CloudRows.rebase(CloudRows.item(cur), if (r.updatedBy == "demoted") oldBase else CloudRows.item(cur), online, keepProgress = id in pending), id)
                                        ?.let { com.hobbies.tracker.importx.Imports.keepMarker(cur, it) } // ChatGPT F02
                                    if (next != null && next != cur) { local.putItem(next); changed = true }
                                }
                            }
                            "log" -> if (r.deleted) hashes.remove(key) else CloudRows.logHash(r.data, Ids.number(r.id)!!)?.let { hashes[key] = it }
                            "prefs" -> { bases[key] = r.data.toString(); hashes[key] = CloudRows.fingerprint(local.prefs())
                                val mine = local.prefs(); val next = JsonObject(mine + (r.data as JsonObject))
                                if (next != mine) { local.applyPrefs(next); hashes[key] = CloudRows.fingerprint(local.prefs()); changed = true } }
                            "status" -> Unit
                        }
                    }
                    "deleted" -> when (r.kind) {
                        "item" -> {
                            val id = Ids.number(r.id)!!
                            // Closeout (correction 2): a title made here and never sent met a deletion this phone never
                            // knew (another history used the number): it is kept as it is and syncing waits (D44).
                            if (known.bases[key] == null && known.revs[key] == null && local.item(id) != null) {
                                collision = collision ?: "“${local.item(id)!!.title}” on this phone has the same number as a title deleted on another device. Nothing was deleted or overwritten; syncing waits for your choice."
                                continue
                            }
                            local.item(id)?.let { cur ->
                                local.keepCopy("deleted-elsewhere-$id-${clock()}.json", CloudRows.item(cur).toString())
                                notes += "“${cur.title}” was deleted on another device; your changes to it were kept in a recovery copy."
                                local.deleteItem(id); changed = true
                            }
                            revs[key] = r.rev; bases.remove(key)
                        }
                        "log" -> {
                            if (hashes[key] != null) local.log(Ids.number(r.id)!!)?.let { local.deleteLog(it.id); changed = true }
                            else if (key !in localOnly) collision = collision ?: "A session on this phone has the number of a session that was deleted online. It wasn't sent or lost; syncing waits for your choice."
                            hashes.remove(key)
                        }
                    }
                    "conflict" -> if (r.kind == "log" && r.data is JsonObject && !r.deleted && hashes[key] != null) {
                        // A session this phone sent before was changed here and online at once: the online one is taken and
                        // this phone's version is kept in a recovery copy.
                        val id = Ids.number(r.id)!!
                        local.log(id)?.let { mine -> local.keepCopy("same-id-session-$id-${clock()}.json", CloudRows.log(mine).toString()) }
                        notes += "A session was changed here and elsewhere at once. Yours was kept in a recovery copy (Backup history)."
                        CloudRows.logOf(r.data, id)?.let { l -> if (local.item(l.itemId) != null) local.putLog(l) else local.deleteLog(id); changed = true }
                        revs[key] = r.rev; CloudRows.logHash(r.data, id)?.let { hashes[key] = it }
                    } else if (r.data is JsonObject && !r.deleted && (r.kind == "log" || r.kind == "item")) {
                        // D44: a different title or session already has this number online (another device). Neither is
                        // overwritten: this phone keeps its own (and its sessions keep pointing at it) and syncing waits.
                        collision = collision ?: if (r.kind == "item") "“${local.item(Ids.number(r.id)!!)?.title ?: "A title"}” on this phone has the same number as a different title from another device. Nothing was overwritten; syncing waits for your choice."
                            else "A session on this phone has the same number as a different session from another device. Nothing was overwritten; syncing waits for your choice."
                    }
                    else -> Unit
                }
            }
        }
        save(state.copy(revs = revs, bases = bases, hashes = hashes, notes = notes.takeLast(10), localOnly = localOnly.distinct(), unreadable = withSessions(aside)))
        if (changed) local.changedFromRemote()
        collision?.let { pause(it) }
    }

    // ------------------------------------------------------------------ your choice: preview, replace, recover

    suspend fun preview(heroSummary: (JsonElement?) -> String?): Preview {
        val head = remote.head()
        return Preview(
            localTitles = local.items().size, localLogs = local.logs().size, localHero = if (local.heroHasClass()) heroSummary(local.heroCloud()) else null,
            onlineTitles = (lng(head, "items") ?: 0).toInt(), onlineLogs = (lng(head, "logs") ?: 0).toInt(), onlineHero = heroSummary(head["hero"]?.takeIf { it !is JsonNull }),
            onlineRev = lng(head, "rev") ?: 0, heroGen = (lng(head, "heroGen") ?: 0).toInt(), heroWriter = str(head, "heroWriter"), epoch = str(head, "epoch"),
        )
    }

    /** Every live row of the online profile (by change number, so nothing is missed). */
    private suspend fun readAll(): List<RemoteRow> {
        val out = LinkedHashMap<String, RemoteRow>()
        var since = 0L
        while (true) {
            val rows = remote.pull(since, page)
            // Review fix (A3): an older row, or a full page that doesn't move forward, is refused (never an endless loop).
            if (rows.any { it.rev <= since }) throw ServerError("The online profile sent rows that can't be read.")
            rows.forEach { out[it.key] = it }
            if (rows.size < page) break
            since = rows.maxOf { it.rev }
        }
        return out.values.toList()
    }

    sealed interface Choice {
        data class Done(val message: String) : Choice
        data class Changed(val message: String) : Choice
        data class Failed(val message: String) : Choice
    }

    /**
     * "Replace the online profile with this phone's save" (after a restore, or a phone with its own save):
     * 1. a recovery copy of the online profile is saved on this phone (and the server keeps its own archive);
     * 2. the phone's whole save (titles, logs, settings, hero) is uploaded in parts (nothing online changes yet);
     * 3. one atomic commit replaces the profile, only if it is still exactly the one in [p] (the preview);
     * 4. the online profile is read back and compared with this phone; only then is syncing resumed.
     * If anything fails or the app is closed, nothing is half-done: trying again continues safely ([SyncState.pendingReplace]).
     */
    suspend fun replaceOnline(userId: String, p: Preview): Choice {
        try {
            wireRefusal(remote.head())?.let { return Choice.Failed(it) } // P4-06 (D129): a newer online wire stops every write
            if (state.userId != userId) save(SyncState(userId = userId))
            // P7-04a (D531): the online hero is from a newer app: this app never writes over it.
            if (state.heroNewer) return Choice.Failed(NEWER_REFUSED)
            var pr = state.pendingReplace
            if (pr == null) {
                val before = readAll()
                // Review round 1 (B minor 3): also when this phone has not seen it yet (first contact, another profile).
                if (before.any { it.kind == "rpg" && it.id == "hero" && !it.deleted && HeroSections.newerThanMe(it.data) }) return Choice.Failed(NEWER_REFUSED)
                // Closeout §7: the copy is exactly the profile in the preview. A change after the preview would make it a
                // different profile (and the commit below would refuse anyway): nothing is replaced, preview again.
                if ((before.maxOfOrNull { it.rev } ?: 0) > p.onlineRev) return Choice.Changed("The online profile changed after the preview. Nothing was replaced. Look at the new preview and confirm again.")
                // Round 2 (reviews A F2 / B F1): the save would overwrite a row set aside online (a title or session that
                // can't be read as itself, or a session of such a title): nothing is replaced (D44). The server checks too.
                val asideOnline = asideForServer(before)
                val mine = local.exclusive { local.items().map { "item:${it.id}" } + local.logs().map { "log:${it.id}" } }
                if (mine.any { it in asideOnline }) return Choice.Failed(ASIDE_CLASH)
                local.keepCopy("online-profile-before-replace-${clock()}.json", JsonArray(before.map { buildJsonObject { put("kind", it.kind); put("id", it.id); put("deleted", it.deleted); put("data", it.data) } }).toString())
                // The save as it is at this moment (no progress can happen while it is read). Operations made up to now are
                // part of it; later ones are sent normally after the replacement.
                val (staging, seq) = local.exclusive {
                    // New titles and sessions from now on get numbers above every one ever used online (deleted ones too).
                    // P4-06 (D126): only when a whole block is left below the web band; otherwise nothing is replaced.
                    val above = maxOf(maxId(before), local.items().map { it.id }.filter { it < WEB_IDS }.maxOrNull() ?: 0, local.logs().map { it.id }.filter { it < WEB_IDS }.maxOrNull() ?: 0)
                    if (Ids.phoneBlock(above) == null) return@exclusive null to 0L
                    local.reserveIds(above)
                    localRows() to (local.outbox().maxOfOrNull { it.seq } ?: 0L)
                }
                if (staging == null) return Choice.Failed(NUMBERS_USED_UP)
                val (rows, heroFp) = staging
                pr = SyncState.PendingReplace(newId(), newId(), p.onlineRev, rows.size, JsonArray(rows).toString(), seq, heroFp)
                save(state.copy(pendingReplace = pr))
            }
            val staged = (CloudRows.json.parseToJsonElement(pr.rows) as JsonArray).map { it as JsonObject }
            suspend fun upload() = staged.chunked(300).forEach { chunk ->
                val r = remote.stage(pr.restoreId, JsonArray(chunk))
                if (str(r, "status") != "staged") throw ServerError("Uploading the save failed (${str(r, "status")}).")
            }
            var res = remote.commit(pr.restoreId, pr.expectedRev, pr.count, pr.newEpoch, device)
            if (str(res, "status") == "incomplete") {
                // Not (all) uploaded yet: upload (safe to repeat), then commit.
                upload()
                res = remote.commit(pr.restoreId, pr.expectedRev, pr.count, pr.newEpoch, device)
            }
            when (str(res, "status")) {
                "replaced", "duplicate" -> Unit
                "changed" -> { save(state.copy(pendingReplace = null)); return Choice.Changed("The online profile changed after the preview. Nothing was replaced. Look at the new preview and confirm again.") }
                "incomplete" -> return Choice.Failed("The upload didn't arrive completely. Nothing was replaced. Try again.")
                "aside" -> { save(state.copy(pendingReplace = null)); return Choice.Failed(ASIDE_CLASH) }
                "invalid" -> {
                    // P7-04c (D746, DEFERRED "P7-04b review r1 (A F6)"): a definite refusal (P7-04b D602: the save's hero is
                    // older than the online one; or a row it may not restore). Nothing was replaced, so the pending
                    // replacement ends here (it was retried on every sync before). A newer online hero blocks this phone.
                    save(state.copy(pendingReplace = null))
                    val h = remote.get("rpg", "hero")
                    if (h != null && !h.deleted && HeroSections.newerThanMe(h.data)) { markHeroNewer(); return Choice.Failed(NEWER_REFUSED) }
                    return Choice.Failed(str(res, "message") ?: "The online profile wasn't replaced (refused). Nothing was changed.")
                }
                else -> return Choice.Failed(str(res, "message") ?: "The online profile wasn't replaced (${str(res, "status")}).")
            }
            // Read back and check before syncing resumes.
            val all = readAll()
            val online = all.filter { !it.deleted }
            val problem = compareRows(online, staged)
            if (problem != null) {
                // B19 final closeout: keep both versions of the differing rows on this phone (a recovery copy, never
                // sent anywhere), so the difference can be examined; the check itself is unchanged.
                runCatching { local.keepCopy("replace-check-${clock()}.json", mismatchCopy(online, staged).toString()) }
                save(state.copy(pendingReplace = null, needs = "reconcile"))
                return Choice.Failed("The online profile was replaced, but checking it found a difference ($problem). Syncing stays paused.")
            }
            local.exclusive { local.outbox().filter { it.seq <= pr.outboxSeq }.forEach { local.outboxDone(it.seq) } }
            // P4-14b re-review F03-R: the hero counts as sent only as it was staged; a change made since stays waiting.
            adopt(online, all.maxOfOrNull { it.rev } ?: 0, pr.newEpoch, heroElsewhere = false, heroFp = pr.heroFp)
            return Choice.Done("Your online profile now matches this phone. A copy of the old online profile is kept on this phone and online.")
        } catch (e: OfflineError) {
            return Choice.Failed("No connection. Nothing was replaced yet; try again when you're online.")
        } catch (e: Exception) {
            return Choice.Failed(e.message ?: "Something went wrong. Try again.")
        }
    }

    /**
     * Null when the online rows are exactly the uploaded ones (titles, sessions, settings, hero). P4-06 closeout: rows set
     * aside online ([asideIn]) are not part of any save and the server leaves them as they are; they are not compared.
     */
    private fun compareRows(online: List<RemoteRow>, staged: List<JsonObject>): String? {
        val want = staged.associate { "${str(it, "kind")}:${str(it, "id")}" to (it["data"] ?: JsonNull) }
        val aside = asideIn(online)
        val have = online.filter { it.key !in aside && (it.kind == "item" || it.kind == "log" || it.key in want) }.associate { it.key to it.data }
        val missing = want.keys - have.keys
        if (missing.isNotEmpty()) return "${missing.size} missing online, e.g. ${missing.first()}"
        val extra = have.keys - want.keys
        if (extra.isNotEmpty()) return "${extra.size} more online, e.g. ${extra.first()}"
        // B19 final closeout: the key and the fields that differ (names only), e.g. "rpg:hero: gold, claimed (3 vs 4 entries)".
        want.forEach { (k, v) -> val o = have[k] ?: JsonNull; if (!CloudRows.same(v, o)) return "$k: " + CloudRows.diffPaths(v, o).joinToString(", ") }
        return null
    }

    /** The rows that differ after a replacement: what was sent and what came back ({key, sent, online}). */
    private fun mismatchCopy(online: List<RemoteRow>, staged: List<JsonObject>): JsonArray {
        val have = online.associate { it.key to it.data }
        return JsonArray(staged.mapNotNull { r ->
            val k = "${str(r, "kind")}:${str(r, "id")}"
            val v = r["data"] ?: JsonNull
            val o = have[k] ?: JsonNull
            if (CloudRows.same(v, o)) null else buildJsonObject { put("key", k); put("sent", v); put("online", o) }
        })
    }

    /**
     * "Use my online profile on this phone" (an empty new phone, after a restore, or after the profile was replaced
     * elsewhere): a checked local backup first, then the whole online save (titles, logs, settings, hero) replaces this
     * phone's, read back and compared, and this phone becomes the hero's writer (the old phone then only shows the hero).
     */
    suspend fun recoverOnline(userId: String, p: Preview): Choice {
        var started = false // ChatGPT closeout F02: this phone's save may have been changed by this recovery
        try {
            wireRefusal(remote.head())?.let { return Choice.Failed(it) } // P4-06 (D129): read with this version's rules only
            if (state.userId != userId) save(SyncState(userId = userId))
            val all = readAll()
            val live = all.filter { !it.deleted }
            // P4-06 (D126, review round 1): a title or session row without a safe plain number of its own (an old alias
            // like "07", a number JavaScript can't hold, an `id` field naming another number) is SET ASIDE: left online
            // untouched, never read as another title, remembered as unreadable like in a normal sync. A row with a safe
            // number whose contents can't be read still stops the recovery (nothing changed).
            // D455 (F06): a session that names no title is set aside too (the web shows it under "a deleted title"), never
            // a reason to refuse the whole recovery.
            val aside = live.filter { (it.kind == "item" || it.kind == "log") && (CloudRows.rowNumber(it.kind, it.id, it.data, false) == null || CloudRows.sessionWithoutTitle(it.kind, it.data)) }.map { it.key }.toSet()
            val online = live.filter { it.key !in aside }
            val items = online.filter { it.kind == "item" }.map { r -> CloudRows.itemOf(r.data, Ids.number(r.id)!!) ?: return Choice.Failed("A title online can't be read (${r.id}). Nothing was changed.") }
            val logs = online.filter { it.kind == "log" }.map { r -> CloudRows.logOf(r.data, Ids.number(r.id)!!) ?: return Choice.Failed("A session online can't be read (${r.id}). Nothing was changed.") }
                .filter { l -> items.any { it.id == l.itemId } }
            // P7-08 review N3: an imported title here whose online row lost its import mark would come back as ordinary
            // history and pay. A normal sync first puts the mark back online (Imports.keepMarker), so nothing changes now.
            val unmarked = items.associateBy { it.id }.let { byId -> local.items().count { l -> com.hobbies.tracker.importx.Imports.isImported(l) && byId[l.id]?.let { !com.hobbies.tracker.importx.Imports.isImported(it) } == true } }
            if (unmarked > 0) return Choice.Failed("$unmarked imported title(s) lost their import mark online. Sync first (or choose “Replace my online profile with this phone”), then try again. Nothing was changed.")
            val prefs = online.firstOrNull { it.kind == "prefs" && it.id == "main" }?.data as? JsonObject
            val hero = online.firstOrNull { it.kind == "rpg" && it.id == "hero" }?.data
            // P7-04a (D531): a hero from a newer app (or a malformed format) is not taken: titles, sessions and settings are
            // recovered, the hero step of the check is skipped, this phone claims nothing and keeps its own hero (unsent).
            val gated = hero != null && HeroSections.newerThanMe(hero)
            if (hero != null && !gated && !local.heroReadable(hero)) return Choice.Failed("The hero online can't be read. Nothing was changed.")
            // An empty online profile never empties this phone (choose "Replace my online profile" instead).
            if (items.isEmpty() && logs.isEmpty() && hero == null) return Choice.Failed("Your online profile is empty, so there is nothing to bring to this phone. Nothing was changed.")
            // D43 + P4-06 (D126): new numbers on this phone continue in a block above every phone number online. If no
            // whole block is left below the web band, nothing is changed (the phone must never number into it).
            val above = maxOf(maxId(all), items.maxOfOrNull { it.id }?.takeIf { it < WEB_IDS } ?: 0)
            if (Ids.phoneBlock(above) == null) return Choice.Failed(NUMBERS_USED_UP)
            // ChatGPT closeout F02: the barrier is saved BEFORE the first change to this phone's save and stays (through
            // failures, a lost answer and restarts: syncing waits for a recovery) until [adopt]. A retry keeps the safety
            // copy from before the first try (this phone's save is a half-finished recovery then) and makes no new one.
            val before = state
            val copy = state.recovering ?: local.safetyBackup("recover")
            save(state.copy(needs = "recovery", recovering = copy))
            started = true
            // Replaced and checked in one go: no +1 or edit can slip in between.
            // P4-07 final verification 2: if the hero can't be replaced (its full reward records copy failed, or the save
            // failed), the titles and sessions just replaced are rolled back (the transaction fails), the settings are not
            // touched, this phone claims nothing and adopts nothing, and the same recovery can simply be tried again. (A
            // hero whose online fields equal this one's would otherwise pass the check below without being replaced.)
            var prefsTouched = false // ChatGPT re-check C01: settings live outside the save's transaction
            val problem = try { local.exclusive {
                local.replaceAll(items, logs)
                if (hero != null && !gated && !local.replaceHero(hero)) throw HeroNotReplaced()
                // Closeout F03: the whole profile replaces this phone's save: a settings row from before P4-03 (or none)
                // means Kobo off, as on the web and in Claude.
                prefsTouched = true
                local.applyPrefs(prefs ?: JsonObject(emptyMap()), complete = true)
                compare(online, skipHero = gated)
            } } catch (e: HeroNotReplaced) {
                // Rolled back whole: this phone's save is as before this try, so the barrier of this try is lifted again.
                if (before.recovering == null) save(state.copy(needs = before.needs, recovering = null))
                return Choice.Failed(HERO_NOT_REPLACED)
            }
            catch (e: Exception) {
                // Internal review B-F2: anything failing after the hero was swapped (settings, the check) leaves titles
                // rolled back but the online hero in place: syncing pauses for a recovery, the backup from before is kept.
                // Closeout check N2: without a hero swap, and before any settings were written (ChatGPT re-check C01: the
                // settings are not rolled back with the save's transaction), everything was rolled back: a first try's
                // barrier is lifted again (as for HeroNotReplaced) and the message says nothing was changed.
                if ((hero == null || gated) && !prefsTouched && before.recovering == null) { save(state.copy(needs = before.needs, recovering = null)); started = false }
                throw e
            }
            problem?.let {
                save(state.copy(needs = "recovery"))
                return Choice.Failed("Checking the recovered save found a difference ($it). Syncing stays paused; your backup from just before is kept.")
            }
            // New titles and sessions made on this phone get numbers far from the ones other devices use.
            local.reserveIds(above)
            var elsewhere = gated
            var newerAfter = false
            var adopted = live
            if (hero != null && !gated && p.heroWriter != device) {
                // P7-04c (D745, P7-04a-6 phone half): the claim is bound to the hero row exactly as it was read and taken
                // above, to the preview's save history and to this app's hero format (P7-04b D603). The server claims only
                // if none of them moved; otherwise it answers `changed` (or `newer`) and nobody's hero is overwritten.
                var inspected = online.firstOrNull { it.kind == "rpg" && it.id == "hero" }?.rev ?: 0L
                var attempts = 0
                while (true) {
                    val c = claim(p.heroGen, HeroClaim(inspected, p.epoch, HeroSections.HERO_FORMAT))
                    val status = str(c, "status")
                    if (status == "newer") { elsewhere = true; newerAfter = true; break }
                    // `changed` with the same writer generation and save history: only the hero row moved (the old writer sent
                    // a newer hero after the read above). That hero is read and taken, then the claim is bound to it again.
                    val onlyHeroMoved = status == "changed" && lng(c, "heroGen")?.toInt() == p.heroGen &&
                        (c["epoch"]?.let { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull }) == p.epoch &&
                        lng(c, "heroRev") != inspected
                    if (onlyHeroMoved && attempts < 2) {
                        attempts++
                        val now = remote.get("rpg", "hero")
                        // ChatGPT closeout F01: read AFTER the hero row, the head proves that row still belongs to the preview's
                        // save history and writer generation (a replaced profile never gets its old history back). Otherwise
                        // nothing is taken: this phone keeps the hero of the history it recovered, claims nothing more, and the
                        // next sync finds the new history (needs "epoch").
                        if (!sameHistory(p, gen = p.heroGen, writer = null)) { elsewhere = true; break }
                        if (now == null || now.deleted) { elsewhere = true; break }
                        if (HeroSections.newerThanMe(now.data)) { elsewhere = true; newerAfter = true; break }
                        if (!local.heroReadable(now.data) || !local.exclusive { local.replaceHero(now.data) }) {
                            save(state.copy(needs = "recovery"))
                            return Choice.Failed(RECOVERY_UNFINISHED)
                        }
                        adopted = adopted.map { if (it.key == now.key) now else it }
                        inspected = now.rev
                        continue
                    }
                    elsewhere = status != "claimed"
                    break
                }
                // ChatGPT closeout F01 (kept as a second line of defence, and the only one against a server without the
                // bound claim): once the claim holds nobody else can write the hero, so it is read once more: a newer one
                // replaces the one just taken, a newer-format one is never taken.
                val after = if (!elsewhere) remote.get("rpg", "hero") else null
                // ChatGPT closeout F01: and, read after it, the head shows the same save history with this phone as the
                // writer; otherwise the re-read hero may be another history's and is never taken.
                if (!elsewhere && !sameHistory(p, gen = null, writer = device)) elsewhere = true
                else if (after != null && !after.deleted && after.rev != inspected) {
                    if (HeroSections.newerThanMe(after.data)) newerAfter = true
                    else if (!local.heroReadable(after.data) || !local.exclusive { local.replaceHero(after.data) }) {
                        save(state.copy(needs = "recovery"))
                        return Choice.Failed(RECOVERY_UNFINISHED)
                    }
                    adopted = adopted.map { if (it.key == after.key) after else it }
                }
            }
            // Closeout (correction 3): adopt() sets aside the same rows again, plus valid sessions whose title is set aside.
            // P4-14b re-review F03-R: the recovered hero is not taken as this phone's sent hero: a change made during the
            // recovery stays waiting, and the next sync sends the hero once (unchanged content is a harmless rewrite).
            // Internal re-check (closeout B1): the cursor stays at the last change of the full read; the old writer's other
            // rows sent during the race (sessions before its hero) come with the next pull. Only the hero's rev is the newer one.
            val asideAll = adopt(adopted, all.maxOfOrNull { it.rev } ?: 0, p.epoch, heroElsewhere = elsewhere, heroFp = null, newerHero = gated || newerAfter)
            local.setHeroReadOnly(elsewhere || newerAfter)
            local.changedFromRemote()
            val asideNote = if (asideAll == 0) "" else " $asideAll old online row(s) with an unusual number (or a session without a title) were left online untouched and not brought over."
            if (gated || newerAfter) return Choice.Done("Your titles, sessions and settings are on this phone now. $NEWER_NOTE" + asideNote)
            return Choice.Done((if (elsewhere) "Your online profile is on this phone now. The hero is kept by another phone." else "Your online profile is on this phone now, hero included.") + asideNote)
        } catch (e: OfflineError) {
            return Choice.Failed(if (started) RECOVERY_UNFINISHED_OFFLINE else "No connection. Nothing was changed; try again when you're online.")
        } catch (e: Exception) {
            return Choice.Failed(if (started) RECOVERY_UNFINISHED else e.message ?: "Something went wrong. Try again.")
        }
    }

    /** ChatGPT closeout F01: the online profile still has the preview's save history (and the writer generation / writer). */
    private suspend fun sameHistory(p: Preview, gen: Int?, writer: String?): Boolean {
        val head = remote.head()
        if (str(head, "epoch") != p.epoch) return false
        if (gen != null && (lng(head, "heroGen")?.toInt() ?: 0) != gen) return false
        if (writer != null && str(head, "heroWriter") != writer) return false
        return true
    }

    /**
     * P7-04c (D745): the bound writer claim; a server without it (the P7-04b rules not live yet: PostgREST 404) gets the
     * B04b claim, as before this batch (the read-again after the claim still guards that case).
     */
    private suspend fun claim(expectedGen: Int, bound: HeroClaim): JsonObject =
        try { remote.claimHero(device, expectedGen, bound) } catch (e: MissingFunction) { remote.claimHero(device, expectedGen) }

    /** The highest phone-style id (the web version and Claude use time-based ids from 10^14 up, which never meet these). */
    private fun maxId(rows: List<RemoteRow>): Long =
        rows.filter { it.kind == "item" || it.kind == "log" }.mapNotNull { Ids.number(it.id) }.filter { it < WEB_IDS }.maxOrNull() ?: 0

    /** The phone's save as online rows, and the fingerprint of exactly the hero row in it (null: no hero row). */
    private suspend fun localRows(): Pair<List<JsonObject>, Int?> {
        val out = mutableListOf<JsonObject>()
        var heroFp: Int? = null
        local.items().forEach { out += row("item", it.id.toString(), CloudRows.item(it)) }
        val ids = local.items().map { it.id }.toSet()
        local.logs().filter { it.itemId in ids }.forEach { out += row("log", it.id.toString(), CloudRows.log(it)) }
        out += row("prefs", "main", local.prefs())
        if (local.heroHasClass()) local.heroCloudExact()?.let { (h, fp) -> out += row("rpg", "hero", h as JsonObject); heroFp = fp }
        return out to heroFp
    }

    private fun row(kind: String, id: String, data: JsonObject) = buildJsonObject { put("kind", kind); put("id", id); put("data", data) }

    /** Null when the online rows and this phone's save are the same (titles, logs, settings that sync, hero). */
    private suspend fun compare(online: List<RemoteRow>, skipHero: Boolean = false): String? {
        val items = local.items().associateBy { it.id }
        val onlineItems = online.filter { it.kind == "item" }
        if (onlineItems.size != items.size) return "titles: ${onlineItems.size} online, ${items.size} here"
        for (r in onlineItems) {
            val mine = items[Ids.number(r.id)] ?: return "title ${r.id}"
            val theirs = CloudRows.itemOf(r.data, mine.id) ?: return "title ${r.id}"
            if (!CloudRows.same(CloudRows.item(theirs), CloudRows.item(mine))) return "title ${r.id}"
        }
        val logs = local.logs().filter { it.itemId in items.keys }.associateBy { it.id }
        val onlineLogs = online.filter { it.kind == "log" && (it.data as? JsonObject)?.get("itemId")?.jsonPrimitive?.longOrNull in items.keys }
        if (onlineLogs.size != logs.size) return "sessions: ${onlineLogs.size} online, ${logs.size} here"
        for (r in onlineLogs) {
            val mine = logs[Ids.number(r.id)] ?: return "session ${r.id}"
            val theirs = CloudRows.logOf(r.data, mine.id) ?: return "session ${r.id}"
            if (!CloudRows.same(CloudRows.log(theirs), CloudRows.log(mine))) return "session ${r.id}"
        }
        if (skipHero) return null
        val heroRow = online.firstOrNull { it.kind == "rpg" && it.id == "hero" }
        if (local.heroHasClass() && heroRow == null) return "the hero is missing online"
        if (heroRow != null) {
            val mine = local.heroCloud() as? JsonObject
            val theirs = heroRow.data as? JsonObject ?: JsonObject(emptyMap())
            // P7-04a (design §4.2, N3, D531): the format is checked on its own (the hero written here is this app's format;
            // the online one was taken through the contract, so it may not be newer), then the rest without it and the summary.
            val f = HeroSections.formatOf(theirs)
            if (mine == null || HeroSections.formatOf(mine) != HeroSections.HERO_FORMAT || f == null || f > HeroSections.HERO_FORMAT) return "the hero's format"
            if (!CloudRows.same(JsonObject(mine - "summary" - HeroSections.FORMAT_KEY), JsonObject(theirs - "summary" - HeroSections.FORMAT_KEY))) return "the hero"
        }
        return null
    }

    /**
     * After a replacement or recovery: everything online is known here, nothing is waiting, syncing can resume.
     * P4-06 closeout (correction 3): rows set aside online ([asideIn]) are not taken as known: they are remembered as
     * unreadable (read again on every sync, never written, edited or deleted from here). Returns how many.
     */
    private suspend fun adopt(online: List<RemoteRow>, rev: Long, epoch: String?, heroElsewhere: Boolean, heroFp: Int?, newerHero: Boolean = false): Int {
        val revs = HashMap<String, Long>(); val bases = HashMap<String, String>(); val hashes = HashMap<String, Int>()
        val aside = asideIn(online)
        online.filter { it.key !in aside }.forEach { r ->
            revs[r.key] = r.rev
            when (r.kind) {
                "item" -> bases[r.key] = r.data.toString()
                "log" -> Ids.number(r.id)?.let { CloudRows.logHash(r.data, it) }?.let { hashes[r.key] = it }
                "prefs" -> { bases[r.key] = r.data.toString(); hashes[r.key] = CloudRows.fingerprint(local.prefs()) }
                // P4-14b re-review F03-R: null = send the hero again. P7-04a: fingerprints per row id; the display row gets
                // none here, so it is refreshed (new history, new generation) by the next sync.
                "rpg" -> if (r.id == "hero") heroFp?.let { hashes[r.key] = it }
            }
        }
        // The cursor is the last change actually read, so a change made meanwhile is still received by the next sync.
        save(state.copy(version = 2, rev = rev, revs = revs, bases = bases, hashes = hashes,
            epoch = epoch, needs = null, pendingReplace = null, unreadable = (aside + if (newerHero) setOf("rpg:hero") else emptySet()).sorted(),
            heroElsewhere = heroElsewhere, heroNewer = newerHero, heroChecked = true, lastGood = clock(), refused = emptyMap(),
            recovering = null, heroTakeFailed = false, todayFp = null, todayKey = null, todayRefused = null))
        return aside.size
    }

    /**
     * Round 3 (review B2 F4): the server's own rule for a save (hobbies_restore_commit 'aside'): a live title or session
     * not readable as itself, and a session of such a title. A valid session whose title is gone online (an orphan) is not
     * set aside here: the save may bring its title back.
     */
    private fun asideForServer(rows: List<RemoteRow>): Set<String> {
        val live = rows.filter { !it.deleted && (it.kind == "item" || it.kind == "log") }
        val bad = live.filter { CloudRows.rowNumber(it.kind, it.id, it.data, false) == null }.map { it.key }.toMutableSet()
        live.filter { it.kind == "log" && it.key !in bad }.forEach { r ->
            val t = (r.data as? JsonObject)?.get("itemId")?.let { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }
            if (t != null && "item:$t" in bad) bad += r.key
        }
        return bad
    }

    private suspend fun setAside(keys: Collection<String>) = save(state.copy(unreadable = withSessions(state.unreadable + keys)))

    /**
     * Round 2 (review A F1): [keys] plus the sessions on this phone of every set-aside title among them, so they are never
     * sent, edited or deleted online from here while their title is set aside (they are read again on every sync).
     */
    private suspend fun withSessions(keys: Collection<String>): List<String> {
        val titles = keys.filter { it.startsWith("item:") }.mapNotNull { Ids.number(it.removePrefix("item:")) }.toSet()
        if (titles.isEmpty()) return keys.distinct()
        return (keys + local.logs().filter { it.itemId in titles }.map { "log:${it.id}" }).distinct()
    }

    /**
     * P4-06 closeout (correction 3): the keys of the live title and session rows among [rows] that are SET ASIDE: a row
     * that can't be read as a title or session of its own ([CloudRows.rowNumber]), and a valid session whose title is not
     * a readable title among [rows]. The server's hobbies_row_ok draws the same line for the first kind.
     */
    private fun asideIn(rows: List<RemoteRow>): Set<String> {
        val live = rows.filter { !it.deleted && (it.kind == "item" || it.kind == "log") }
        val bad = live.filter { CloudRows.rowNumber(it.kind, it.id, it.data, false) == null }.map { it.key }.toMutableSet()
        val titles = live.filter { it.kind == "item" && it.key !in bad }.mapNotNull { Ids.number(it.id) }.toSet()
        live.filter { it.kind == "log" && it.key !in bad }.forEach { r ->
            val t = Ids.number(r.id)?.let { CloudRows.logOf(r.data, it) }?.itemId
            if (t == null || t !in titles) bad += r.key
        }
        return bad
    }

    /** "Keep using this phone's save without the online profile": nothing is sent or received until you choose again. */
    fun forget() { save(SyncState()) }

    fun clearNotes() { save(state.copy(notes = emptyList())) }

    companion object {
        const val PAGE = 500
        const val ID_BLOCK = Ids.PHONE_BLOCK
        const val WEB_IDS = Ids.PHONE_END
        /** The first id of the next block above [above] (D43). Callers check [Ids.phoneBlock] first (P4-06: never into the web band). */
        fun idBlock(above: Long): Long = Ids.phoneBlock(above) ?: error("no phone number block left below the web band")
        /**
         * P4-06 closeout (correction 2): from the saved sync state's text (cloud_sync_state.json), the highest phone-band
         * title and session numbers it knows online (deleted ones included). (0, 0) when there is none; null when the file is there but can't be read.
         * Read by the phone before its first new number (Repository), so no number known online is given out again.
         */
        /**
         * Round 3 (review A2 F4): [seenFloors] of the state file as saved by FileStateStore: its temporary file when the
         * main one is missing (a save cut short between its two renames); null when a file is there but can't be read.
         */
        /**
         * ChatGPT re-check C02: the safety copy an unfinished recovery keeps ([SyncState.recovering]) in the saved sync
         * state (or its temporary file), so pruning old safety copies never removes it. Null when none or unreadable.
         */
        fun recoveringIn(file: java.io.File): String? {
            val use = if (file.exists()) file else java.io.File(file.path + ".tmp").takeIf { it.exists() } ?: return null
            val text = runCatching { use.readText() }.getOrNull() ?: return null
            return runCatching { CloudRows.json.decodeFromString(SyncState.serializer(), text).recovering }.getOrNull()
        }

        fun seenFloorsIn(file: java.io.File): Pair<Long, Long>? {
            val use = if (file.exists()) file else java.io.File(file.path + ".tmp").takeIf { it.exists() } ?: return 0L to 0L
            val text = runCatching { use.readText() }.getOrNull() ?: return null
            return seenFloors(text)
        }

        fun seenFloors(stateText: String?): Pair<Long, Long>? {
            if (stateText == null) return 0L to 0L
            // Round 2 (review A F4): a state file that exists but can't be read is unknown (null), not "nothing known".
            val st = runCatching { CloudRows.json.decodeFromString(SyncState.serializer(), stateText) }.getOrNull() ?: return null
            val keys = st.revs.keys + st.hashes.keys + st.bases.keys + st.unreadable
            return Ids.maxPhoneKey(keys, "item") to Ids.maxPhoneKey(keys, "log")
        }
        const val ASIDE_CLASH = "This phone's save has the number of an online title or session that can't be read as itself (left untouched online). Nothing was replaced; your save and the online profile are as they were. Please tell the developer (P4-06 set aside)."
        /** P7-04a: the display row's key in [SyncState] (revs and hashes are kept per row, never one value for every `rpg` key). */
        const val VIEW_KEY = "rpg:hero_view"
        /** P7-06 C1: today's display row. */
        const val TODAY_KEY = "rpg:hero_today"
        /** P7-04c review fix (A2). */
        const val HELD_BACK_COPY = "Hero changes made on this phone while it waited for an update were kept in a recovery copy (Backup history)."
        /** P7-04c (D748, P7-04a-8). */
        const val TAKE_FAILED = "Your hero online can be read by this version now, but bringing it to this phone failed. This phone keeps waiting and tries again on the next sync; nothing was sent over it."
        /** P7-04c (D746). */
        const val ROW_REFUSED = "A change couldn't be sent (the online profile can't take it) and stays on this phone only. It is tried again once you change it here."
        const val NEWER_REFUSED = "Your hero online was saved by a newer version of Hobbies. Update Hobbies first; nothing was replaced."
        const val VIEW_REFUSED = "The hero's display row for the web and Claude couldn't be sent (refused); the hero itself was sent."
        /** P7-04a (D531): shown while the online hero comes from a newer app. */
        const val NEWER_NOTE = "Your hero online was saved by a newer version of Hobbies. Update Hobbies to take over this hero; until then this phone shows its own hero and doesn't send it (titles, sessions and settings keep syncing)."
        const val RECOVERY_UNFINISHED_OFFLINE = "No connection. Your online profile was already brought to this phone, but the recovery didn't finish. Syncing stays paused: choose “Use my online profile” again when you're online. Your backup from before is kept."
        const val RECOVERY_UNFINISHED = "The recovery didn't finish. Your online profile was already brought to this phone; syncing stays paused: choose “Use my online profile” again. Your backup from before is kept."
        const val HERO_NOT_REPLACED = "This phone's hero couldn't be swapped for the online one (its reward records couldn't be kept safely first). Nothing was changed; try again."
        const val NUMBERS_USED_UP = "This phone can't take new title numbers that stay apart from the web version's any more. Nothing was changed; your save is safe. Please tell the developer (P4-06 number band)."
    }
}

/** P4-07 final verification 2: the online hero couldn't replace this phone's; the recovery changes nothing. */
private class HeroNotReplaced : Exception("hero not replaced")

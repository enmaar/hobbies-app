package com.hobbies.tracker.cloud

import androidx.room.withTransaction

import android.content.Context
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.InvalidationTracker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Achievements
import com.hobbies.tracker.data.AppDatabase
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Repository
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.sync.Http
import com.hobbies.tracker.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** B04b: what Settings › Online profile shows. */
enum class SyncStatus { OFF, UP_TO_DATE, OFFLINE, SYNCING, PENDING, FAILED, RECOVERY, PAUSED_RESTORE }

data class CloudState(
    val syncing: Boolean = false,
    /** Last sync that sent and received everything (not reset by later failures). */
    val lastSync: Long = 0,
    /** The latest problem, if the latest sync didn't finish (cleared by the next good one). */
    val error: String? = null,
    val live: Boolean = false,
    val status: SyncStatus = SyncStatus.OFF,
    /** Progress operations saved here and not yet confirmed online. */
    val pending: Int = 0,
    /** Online rows this phone can't read yet (fetched again on every sync). */
    val unreadable: Int = 0,
    /** "recovery", "reconcile", "epoch" or "replace": syncing waits for your choice. */
    val needs: String? = null,
    val heroElsewhere: Boolean = false,
    val notes: List<String> = emptyList(),
)

/**
 * Two-way sync between this phone and the online profile (B04b: see [SyncEngine] for the rules).
 *
 * Every item, log entry, the settings and the hero are rows of the `records` table, each with a change number. This
 * class wires the engine to the phone: when to sync (changes here, live messages, every 15 minutes, retries after
 * failures), the status shown in Settings, the pause after a restore, and your choices when the phone and the online
 * profile are two different saves.
 */
class CloudSync(
    private val context: Context,
    private val db: AppDatabase,
    private val repo: Repository,
    private val scope: CoroutineScope,
) {
    val auth = CloudAuth(context)

    private val _state = MutableStateFlow(CloudState())
    val state: StateFlow<CloudState> = _state

    private val lock = Mutex()
    private val stateFile = File(context.filesDir, "cloud_sync_state.json")
    /** Rows are marked as written by the phone (the web version and Claude use their own names). */
    private val device = "phone"
    private val rpg get() = (context.applicationContext as com.hobbies.tracker.HobbiesApp).rpg

    /**
     * This installation's id as the hero's writer. In the no-backup folder: a restored or copied save on another phone
     * never claims to be this phone.
     */
    val deviceId: String by lazy {
        val f = File(context.noBackupFilesDir, "cloud_device_id")
        runCatching { f.readText().trim() }.getOrNull()?.takeIf { it.length >= 8 } ?: ("phone-" + java.util.UUID.randomUUID()).also { runCatching { f.writeText(it) } }
    }

    /** Hobbies Test only: the isolated test server of the emulator check ([TestCloud]); always null in the real app. */
    private val testServer: TestCloud.Server? by lazy { TestCloud.read(context) }
    /** True while Hobbies Test syncs with its isolated test server (the Online profile screen says so). */
    val isTestServer: Boolean get() = testServer != null
    private val enabled: Boolean get() = CloudConfig.isSetUp || testServer != null

    /** The signed-in user, or null. With the test server: its one made-up user. */
    private suspend fun user(): String? = testServer?.userId ?: auth.get().takeIf { it.signedIn }?.userId

    private val local by lazy { AndroidLocalSave(context, db, repo, { rpg }, { statusJson() }) }
    private val engine by lazy {
        val remote = testServer?.let { t -> HttpRemote(t.url, "hobbies-test", { t.token }) }
            ?: HttpRemote(CloudConfig.url, CloudConfig.key, { auth.token() })
        SyncEngine(remote, local, FileStateStore(stateFile), deviceId)
    }

    private fun prefsJson(s: Settings): JsonElement = AndroidLocalSave.prefsJson(s)

    /** What the phone reports so Claude and the web version can see how things are set up here. */
    private suspend fun statusJson(): JsonElement {
        val s = repo.prefs.get()
        val sec = repo.prefs.secrets.get()
        val snap = repo.snapshotNow()
        return buildJsonObject {
            put("appVersion", BuildConfig.VERSION_NAME)
            com.hobbies.tracker.system.CrashLog.lastCrash(context)?.let { put("lastCrash", it) }
            com.hobbies.tracker.system.CrashLog.lastError(context)?.let { put("lastError", it) }
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("timeZone", java.util.TimeZone.getDefault().id)
            putJsonObject("streak") {
                put("current", snap.currentStreak)
                put("best", snap.bestStreak)
                put("freezeUsedThisWeek", snap.freezeUsedThisWeek)
            }
            putJsonObject("links") {
                put("steamKeySet", sec.steamKey.isNotBlank())
                put("steamId", s.steamId)
                put("playstationConnected", sec.psnRefresh.isNotBlank())
                if (sec.psnRefreshExp > 0) put("playstationSignInEnds", java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(sec.psnRefreshExp)))
                put("traktConnected", sec.traktAccess.isNotBlank() || (sec.traktUser.isNotBlank() && sec.traktClientId.isNotBlank()))
                put("anilistUser", s.anilistUser)
                put("listenFollow", s.listenSync)
                put("listenNotificationAccess", runCatching { com.hobbies.tracker.sync.ListenSyncService.isEnabled(context) }.getOrDefault(false))
            }
            // P7-09 PRIV-3: safe lines only (also hidden at the read boundary, Prefs; P7-09c F03).
            put("lastLinkSync", StatusParts.lastLinkSync(s.syncInfo))
            // B05a: only whether a car is set, not its Bluetooth name (data minimization; nothing reads the name).
            put("carBluetooth", if (s.carBtAddress != null || s.carBtName != null) "set" else "not set")
            put("dailyBackupFile", s.backupUri != null)
            putJsonObject("scrollCatcher") {
                put("apps", s.scrollApps.size)
                put("caught", s.caught)
                put("choseHobby", s.choseHobby)
                put("shortsBlock", s.shortsBlock)
                put("shortsAndRedditBlocks", s.blockCount)
            }
            putJsonArray("achievements") {
                Achievements.all.filter { it.id in s.unlocked }.forEach { add(kotlinx.serialization.json.JsonPrimitive("${it.emoji} ${it.title}")) }
            }
            putJsonArray("recentMilestones") {
                s.milestones.sortedByDescending { it.substringBefore('|').toLongOrNull() ?: 0L }.take(10).forEach {
                    add(kotlinx.serialization.json.JsonPrimitive(it.substringAfter('|').replace('|', ' ')))
                }
            }
        }
    }

    /** Hobbies Test only (B05a emulator check): the exact status the phone would send online. */
    suspend fun statusTextForTest(): String = if (BuildConfig.IS_TEST) statusJson().toString() else ""

    /**
     * Hobbies Test only (P4 safety closeout, private-data non-interference): everything the online-profile sync reads from
     * this phone to send (titles and sessions as online rows, the shared settings, the online hero form, the waiting
     * operations), from the same
     * [LocalSave] the sync engine uses. The status is checked separately ([statusTextForTest]).
     */
    suspend fun outgoingForTest(): String = if (!BuildConfig.IS_TEST) "" else buildString {
        local.items().sortedBy { it.id }.forEach { append(CloudRows.item(it)).append('\n') }
        local.logs().sortedBy { it.id }.forEach { append(CloudRows.log(it)).append('\n') }
        append(local.prefs()).append('\n')
        append(local.heroCloud()).append('\n')
        // The operations waiting to be sent (each +1 and edit goes out from here).
        local.outbox().sortedBy { it.seq }.forEach { append(it).append('\n') }
    }

    // ------------------------------------------------------------------ the sync itself

    @Volatile private var failures = 0

    private suspend fun publish(syncing: Boolean, error: String? = _state.value.error, offline: Boolean = false) {
        val st = engine.state
        val held = repo.prefs.get().cloudHoldSince > 0
        val pending = runCatching { db.ops().outboxCountOnce() }.getOrDefault(0)
        val status = when {
            !enabled || user() == null -> SyncStatus.OFF
            held -> SyncStatus.PAUSED_RESTORE
            st.needs != null || st.pendingReplace != null -> SyncStatus.RECOVERY
            syncing -> SyncStatus.SYNCING
            offline -> SyncStatus.OFFLINE
            error != null -> SyncStatus.FAILED
            pending > 0 -> SyncStatus.PENDING
            else -> SyncStatus.UP_TO_DATE
        }
        _state.value = _state.value.copy(
            syncing = syncing, lastSync = st.lastGood, error = error, status = status, pending = pending,
            unreadable = st.unreadable.size, needs = st.pendingReplace?.let { "replace" } ?: st.needs,
            heroElsewhere = st.heroElsewhere, notes = st.notes,
        )
    }

    /** Progress operations saved here and not yet confirmed online. */
    suspend fun pendingNow(): Int = runCatching { db.ops().outboxCountOnce() }.getOrDefault(0)

    /** Sends local changes and fetches remote ones. Safe to call often. True when everything is in sync. */
    suspend fun syncNow(sendStatus: Boolean = false): Boolean {
        if (!enabled) return false
        // B02b: never while a backup is being restored. B04b: after a restore only once you choose (see [replaceOnline]).
        if (com.hobbies.tracker.backup.RestoreGuard.active) return false
        val userId = user()
        if (userId == null) { publish(false, null); return false }
        repo.setOutbox(true)
        if (repo.prefs.get().cloudHoldSince > 0) { publish(false, null); return false }
        return lock.withLock {
            if (com.hobbies.tracker.backup.RestoreGuard.active) return@withLock false
            publish(true)
            when (val o = engine.sync(userId, sendStatus)) {
                Outcome.Done -> { failures = 0; publish(false, null); true }
                is Outcome.Needs -> { publish(false, null); false }
                is Outcome.Failed -> {
                    failures++
                    if (o.auth) runCatching { com.hobbies.tracker.system.CrashLog.error(context, "cloud sync (sign-in)", Exception(o.why)) }
                    publish(false, if (o.offline) "Offline — your changes are saved on this phone" else o.why, offline = o.offline)
                    scheduleRetry()
                    false
                }
            }
        }
    }

    /** After a failure: try again later, waiting longer each time (30 s … 30 min). */
    private fun scheduleRetry() {
        val wait = (30_000L shl (failures - 1).coerceIn(0, 6)).coerceAtMost(30 * 60_000L)
        requestSync(wait)
    }

    // ------------------------------------------------------------------ your choice (B04b)

    /** What the online profile and this phone hold, for the confirmation screen. */
    suspend fun preview(): Preview? = runCatching {
        lock.withLock { engine.preview { h -> heroLine(h) } }
    }.getOrNull()

    private fun heroLine(h: JsonElement?): String? {
        val o = h as? JsonObject ?: return null
        val cls = o["heroClass"]?.let { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull } ?: return null
        val sum = o["summary"] as? JsonObject
        val lvl = sum?.get("level")?.jsonPrimitive?.intOrNull
        val gold = (sum?.get("gold") ?: o["gold"])?.jsonPrimitive?.intOrNull
        return listOfNotNull(cls.lowercase().replaceFirstChar { it.uppercase() }, lvl?.let { "level $it" }, gold?.let { "$it gold" }).joinToString(" · ")
    }

    /** "Replace my online profile with this phone's save". The online profile before it is kept (here and online). */
    suspend fun replaceOnline(p: Preview): SyncEngine.Choice {
        val userId = user() ?: return SyncEngine.Choice.Failed("Sign in first.")
        val r = lock.withLock { engine.replaceOnline(userId, p) }
        if (r is SyncEngine.Choice.Done) repo.prefs.setCloudHold(0)
        publish(false, null)
        if (r is SyncEngine.Choice.Done) requestSync(500, sendStatus = true)
        return r
    }

    /** "Use my online profile on this phone". This phone's save is backed up first. */
    suspend fun recoverOnline(p: Preview): SyncEngine.Choice {
        val userId = user() ?: return SyncEngine.Choice.Failed("Sign in first.")
        val r = lock.withLock { engine.recoverOnline(userId, p) }
        if (r is SyncEngine.Choice.Done) repo.prefs.setCloudHold(0)
        publish(false, null)
        if (r is SyncEngine.Choice.Done) requestSync(500, sendStatus = true)
        return r
    }

    fun clearNotes() { scope.launch { lock.withLock { engine.clearNotes() }; publish(false) } }

    /**
     * B02b: runs [block] once no sync is running, and keeps new ones out meanwhile (they also stop on [RestoreGuard]).
     * After a restore the phone is held (`cloudHoldSince`) until you choose to replace the online profile or use it.
     */
    suspend fun <T> drained(block: suspend () -> T): T = lock.withLock { block() }

    // ------------------------------------------------------------------ triggers

    private var pending: Job? = null

    /** Many changes in a row become one sync. */
    fun requestSync(delayMs: Long = 1500, sendStatus: Boolean = false) {
        if (!CloudConfig.isSetUp) return // (the test server only syncs when the emulator check asks: see [start])
        if (com.hobbies.tracker.backup.RestoreGuard.active) return
        pending?.cancel()
        pending = scope.launch {
            delay(delayMs)
            syncNow(sendStatus)
        }
    }

    fun start() {
        if (testServer != null) {
            // Hobbies Test with the isolated test server: no automatic syncing, no live channel, no background work;
            // the emulator check calls [syncNow] itself, so every step is predictable.
            rpg.setReadOnly(engine.state.heroElsewhere || engine.state.heroNewer)
            scope.launch { runCatching { publish(false, null) } }
            return
        }
        if (!CloudConfig.isSetUp) return
        // B04b: the hero stays read-only after a restart while another device is its writer.
        rpg.setReadOnly(engine.state.heroElsewhere || engine.state.heroNewer)
        // P4-06 closeout: the phone's number floors start from the saved sync state inside the first new number itself
        // (Repository), so nothing has to run first at start-up.
        scope.launch { runCatching { publish(false, null) } }
        // Local database changes.
        db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(arrayOf("items", "logs")) {
            override fun onInvalidated(tables: Set<String>) { if (!lock.isLocked) requestSync() }
        })
        // Settings changes.
        scope.launch {
            repo.prefs.flow.map { prefsJson(it).toString() }.distinctUntilChanged().drop(1).collect { requestSync() }
        }
        // Hero changes (gold, stickers, home, perks, …). P7-09 PERF-4a: the whole hero is encoded to compare it only once
        // a burst of changes has settled (1 s), not on every single change; [requestSync] waits longer than that anyway.
        scope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            // Review A1/B L1: the starting fingerprint is taken at once, so a change within the first second still counts.
            val first = rpg.fingerprintSource()
            rpg.state.debounce(1_000).map { rpg.fingerprintSource(it) }.onStart { emit(first) }.distinctUntilChanged().drop(1).collect { requestSync() }
        }
        // Signing in or out.
        scope.launch {
            auth.flow.map { it.userId }.distinctUntilChanged().collect { user ->
                if (user.isNotBlank()) {
                    repo.setOutbox(true)
                    syncNow(sendStatus = true)
                    if (foreground) live.connect()
                } else {
                    // Signed out: what is known about the profile stays (signing in again continues where it was;
                    // another account starts fresh and asks before anything is merged).
                    live.disconnect()
                    _state.value = CloudState()
                }
            }
        }
        // Live updates while the app is open.
        scope.launch(Dispatchers.Main) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    foreground = true
                    requestSync(200, sendStatus = true)
                    live.connect()
                }
                override fun onStop(owner: LifecycleOwner) {
                    foreground = false
                    requestSync(0)
                    live.disconnect()
                }
            })
        }
        CloudWorker.ensureScheduled(context)
    }

    @Volatile private var foreground = false

    // ------------------------------------------------------------------ live updates (Supabase Realtime)

    private val live = Live()

    private inner class Live {
        private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
        private var socket: WebSocket? = null
        private var beat: Job? = null
        private val ref = java.util.concurrent.atomic.AtomicInteger(0)
        private var sentToken = ""
        private var wanted = false
        /** P7-09 BAT-8, ChatGPT closeout F03/F04: failed tries, membership and the catch-up sync ([LiveBackoff]). */
        private val backoff = LiveBackoff()
        /** One waiting retry at a time (a connect while one waits doesn't start a second loop). */
        private val retryWaiting = java.util.concurrent.atomic.AtomicBoolean(false)

        /** P7-09 BAT-8: 5 s, 10 s, 20 s … up to 5 minutes between tries (offline with the app open no longer connects and syncs every 5 s). */
        private fun retryLater() {
            if (!wanted || !retryWaiting.compareAndSet(false, true)) return
            scope.launch {
                try { delay(backoff.failed()) } finally { retryWaiting.set(false) }
                if (wanted) connect()
            }
        }

        fun connect() {
            wanted = true
            if (socket != null) return
            scope.launch {
                val session = auth.get()
                if (!session.signedIn || !CloudConfig.isSetUp) return@launch
                // Review A3: no token right now (offline, a 408/429 refresh): try again later, with the same backoff.
                val token = runCatching { auth.token() }.getOrNull() ?: run { retryLater(); return@launch }
                val wsUrl = CloudConfig.url.replaceFirst("https://", "wss://") +
                    "/realtime/v1/websocket?apikey=" + URLEncoder.encode(CloudConfig.key, "UTF-8") + "&vsn=1.0.0"
                synchronized(this@Live) {
                    if (socket != null || !wanted) return@launch
                    socket = client.newWebSocket(Request.Builder().url(wsUrl).build(), Listener(token, session.userId))
                }
            }
        }

        fun disconnect() {
            wanted = false
            backoff.reset()
            beat?.cancel(); beat = null
            synchronized(this) { socket?.close(1000, null); socket = null }
            _state.value = _state.value.copy(live = false)
        }

        /** Sends one message; returns its ref (the join's reply carries it). */
        private fun send(ws: WebSocket, topic: String, event: String, payload: JsonObject): String {
            val r = ref.incrementAndGet().toString() // closeout verification: one ref per message, also across threads
            ws.send(buildJsonObject {
                put("topic", topic); put("event", event); put("payload", payload)
                put("ref", r); put("join_ref", "1")
            }.toString())
            return r
        }

        private inner class Listener(private val token: String, private val userId: String) : WebSocketListener() {
            private val topic = "realtime:hobbies-$userId"
            /** ChatGPT closeout F03/F04: the ref of this socket's join; only its reply counts as joined or refused. */
            @Volatile private var joinRef = ""

            /** True while [webSocket] is the live one (a stale socket's callbacks change nothing). */
            private fun current(webSocket: WebSocket) = synchronized(this@Live) { socket === webSocket }

            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!current(webSocket)) return
                sentToken = token
                backoff.opened()
                joinRef = send(webSocket, topic, "phx_join", buildJsonObject {
                    putJsonObject("config") {
                        putJsonObject("broadcast") { put("self", false) }
                        putJsonObject("presence") { put("key", "") }
                        putJsonArray("postgres_changes") {
                            add(buildJsonObject {
                                put("event", "*"); put("schema", "public"); put("table", "records")
                                put("filter", "user_id=eq.$userId")
                            })
                        }
                    }
                    put("access_token", token)
                })
                beat?.cancel()
                beat = scope.launch {
                    while (true) {
                        delay(25_000)
                        // P7-09 BAT-8 (ChatGPT closeout F04): the backoff starts over only after 25 s of confirmed channel
                        // membership, so a channel that joins and then fails again keeps backing off.
                        backoff.beat(System.currentTimeMillis())
                        send(webSocket, "phoenix", "heartbeat", JsonObject(emptyMap()))
                        // Keep the live channel's sign-in fresh.
                        val fresh = runCatching { auth.token() }.getOrNull()
                        if (fresh != null && fresh != sentToken) {
                            sentToken = fresh
                            send(webSocket, topic, "access_token", buildJsonObject { put("access_token", fresh) })
                        }
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!current(webSocket)) return // ChatGPT closeout F04: stale socket
                val o = runCatching { Http.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                val ours = o["topic"]?.jsonPrimitive?.contentOrNull == topic
                when (o["event"]?.jsonPrimitive?.contentOrNull) {
                    "phx_reply" -> {
                        val ok = o["payload"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull == "ok"
                        if (ours && o["ref"]?.jsonPrimitive?.contentOrNull == joinRef) {
                            if (ok) {
                                _state.value = _state.value.copy(live = true)
                                // P7-09 BAT-8: back after a dropped connection: exactly one sync catches up what was missed
                                // meanwhile (before, every failed reconnect forced a sync, which also cancelled its backoff).
                                if (backoff.joined(System.currentTimeMillis())) requestSync(0)
                            } else fail(webSocket) // ChatGPT closeout F03: a refused join is retried, never left half-open
                        }
                    }
                    "postgres_changes" -> {
                        val rec = runCatching { o["payload"]!!.jsonObject["data"]!!.jsonObject["record"]!!.jsonObject }.getOrNull()
                        val by = rec?.get("updated_by")?.jsonPrimitive?.contentOrNull
                        if (by != device) requestSync(300)
                    }
                    // ChatGPT closeout F03: the channel closed or failed (a phx_error carries no status).
                    "phx_error", "phx_close" -> if (ours) fail(webSocket)
                    "system" -> {
                        val status = o["payload"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull
                        if (status == "error") fail(webSocket)
                    }
                }
            }

            /** The channel failed while the socket is still open: the guarded retry, then the socket is closed (its close finds nothing to do). */
            private fun fail(webSocket: WebSocket) {
                retry(webSocket)
                runCatching { webSocket.close(1000, null) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = retry(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = retry(webSocket)

            private fun retry(webSocket: WebSocket) {
                // Review B M1: only for the current socket. A stale one (closed after an error, or after a newer socket
                // started) never cancels the new heartbeat or counts a second try.
                synchronized(this@Live) { if (socket !== webSocket) return; socket = null }
                beat?.cancel()
                _state.value = _state.value.copy(live = false)
                retryLater()
            }
        }
    }
}

/**
 * P7-09 BAT-8, ChatGPT closeout F03/F04 (pure, unit tested): the live channel's tries. [failed] gives the wait before the
 * next try (5 s doubling, at most 5 minutes); [joined] is true exactly once per socket that joins after a failure (one
 * catch-up sync); the tries start over only after 25 s of confirmed membership ([beat]) or a [reset].
 */
internal class LiveBackoff {
    var attempts = 0
        private set
    private var joinedAt: Long? = null

    @Synchronized fun opened() { joinedAt = null }
    @Synchronized fun joined(now: Long): Boolean {
        if (joinedAt != null) return false
        joinedAt = now
        return attempts > 0
    }
    @Synchronized fun beat(now: Long) { joinedAt?.let { if (now - it >= MEMBER_MS) attempts = 0 } }
    @Synchronized fun failed(): Long { joinedAt = null; return liveRetryMs(attempts++) }
    @Synchronized fun reset() { attempts = 0; joinedAt = null }

    companion object { const val MEMBER_MS = 25_000L }
}

/** P7-09 BAT-8: wait before live reconnect try number [attempt] (0-based): 5 s doubling, at most 5 minutes. */
internal fun liveRetryMs(attempt: Int): Long = minOf(5_000L shl attempt.coerceIn(0, 6), 300_000L)

/**
 * Every 30 minutes in the background (P7-09 BAT-7, was 15), so widgets show changes made on the web or by Claude; not
 * while the battery is low. A change on this phone still syncs at once while the app runs.
 */
class CloudWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as com.hobbies.tracker.HobbiesApp
        runCatching { app.cloud.syncNow(sendStatus = true) }
        return Result.success()
    }

    companion object {
        const val PERIOD_MIN = 30L

        fun ensureScheduled(c: Context) {
            val req = PeriodicWorkRequestBuilder<CloudWorker>(PERIOD_MIN, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .build()
            // UPDATE (not KEEP): an install that already has the 15-minute job gets the new period and constraint; the
            // job keeps its id and is not run again at once.
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("cloud-sync", ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}

/** P7-09c F05: pure pieces of the phone status, so their serialization is tested directly. */
internal object StatusParts {
    fun lastLinkSync(m: Map<String, String>): kotlinx.serialization.json.JsonObject =
        buildJsonObject { com.hobbies.tracker.system.Redact.lines(m).forEach { (k, v) -> put(k, v) } }
}

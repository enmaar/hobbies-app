package com.hobbies.tracker.system

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.ReleaseAnswer
import com.hobbies.tracker.data.ReleaseChecker
import com.hobbies.tracker.data.ReleaseFile
import com.hobbies.tracker.data.ReleaseStoreCore
import com.hobbies.tracker.data.ReleaseLink
import com.hobbies.tracker.data.Releases
import com.hobbies.tracker.data.TitleWatch
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.HttpFetch
import com.hobbies.tracker.net.ReleaseResult
import com.hobbies.tracker.net.ReleaseSources
import com.hobbies.tracker.repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * B25 (D90): the release-alert state, files/releases.json, written atomically. Phone-only, like the pop-up history (D78)
 * and the weekly goal (D83): never in Hobbies backups (they read the database, prefs and hero), never synced, and not
 * listed in Android's own backup rules. Losing it only means the switches go back to their defaults and the next check
 * is a silent baseline again.
 */
object ReleaseStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    @Volatile private var inst: ReleaseStoreCore? = null
    const val FILE = "releases.json"

    private fun file(c: Context) = File(c.applicationContext.filesDir, FILE)

    /** P4-05: a B25 file (version 1) or a version 2 file is brought up to date in memory; saved as the current version with the next change. */
    private fun load(c: Context): ReleaseFile =
        Releases.migrate(runCatching { json.decodeFromString(ReleaseFile.serializer(), file(c).readText()) }.getOrDefault(ReleaseFile(version = Releases.FILE_VERSION)))

    /** P4-05 closeout: the store itself (one lock for writes, serialized first read; data/ReleaseCore.kt). */
    internal fun core(c: Context): ReleaseStoreCore = inst ?: synchronized(this) {
        inst ?: run {
            val app = c.applicationContext
            ReleaseStoreCore({ load(app) }, { n -> ScrollCatches.persist(file(app), json.encodeToString(ReleaseFile.serializer(), n)) }, ReleaseAlerts::epoch).also { inst = it }
        }
    }

    fun state(c: Context): StateFlow<ReleaseFile?> = core(c).state()

    suspend fun get(c: Context): ReleaseFile = withContext(Dispatchers.IO) { core(c).get() }

    suspend fun update(c: Context, f: (ReleaseFile) -> ReleaseFile): ReleaseFile = withContext(Dispatchers.IO) { core(c).update(null, f) }

    /**
     * B25 closeout F01: one atomic step that also says whether it was saved. [f] returns the new state and a result;
     * the result comes back only when the new state is on disk (null when nothing changed or the write failed).
     */
    suspend fun <T : Any> claim(c: Context, f: (ReleaseFile) -> Pair<ReleaseFile, T?>): T? = withContext(Dispatchers.IO) { core(c).claim(null, f) }

    /** P4-05 (D120): turning it back on clears the old queue and rebaselines every title. */
    suspend fun setEnabled(c: Context, on: Boolean) { update(c) { Releases.setEnabled(it, on) }; ReleaseAlerts.reschedule(c) }

    suspend fun setDigestTime(c: Context, hour: Int, minute: Int) {
        update(c) { it.copy(digestHour = Releases.clampHour(hour), digestMinute = minute.coerceIn(0, 59)) }
        ReleaseAlerts.reschedule(c)
    }

    /*
     * Closeout round 2 (correction 1): every title action goes through ReleaseChecker.act: it takes effect only if no
     * restore started since you acted and the library still holds that same title ([i] as the screen showed it).
     * False when it was refused (nothing changed).
     */

    /** P4-05 (D120): turning one title back on clears its queue and rebaselines it. */
    suspend fun setFollow(c: Context, i: Item, on: Boolean): Boolean = ReleaseAlerts.act(c, i) { f, t -> Releases.setFollow(f, t, on) }

    suspend fun snooze(c: Context, i: Item, now: Long = System.currentTimeMillis()): Boolean = ReleaseAlerts.act(c, i) { f, t -> Releases.snooze(f, t, now + Releases.SNOOZE_MS) }

    suspend fun unsnooze(c: Context, i: Item): Boolean = ReleaseAlerts.act(c, i) { f, t -> Releases.snooze(f, t, 0) }

    /** You picked a match: a new baseline (the same entry again keeps its memory). */
    suspend fun link(c: Context, i: Item, link: ReleaseLink): Boolean = ReleaseAlerts.act(c, i) { f, t -> Releases.pick(f, t, link) }

    /** You removed the link (also the automatic one). */
    suspend fun unlink(c: Context, i: Item): Boolean = ReleaseAlerts.act(c, i) { f, t -> Releases.unpick(f, t) }
}

/**
 * B25 (D87, D89): checks followed titles and posts the one daily digest. A check never changes a title (D88): it only
 * updates releases.json. Nothing is posted in quiet hours or while driving; problems stay in the app.
 */
object ReleaseAlerts {
    private val running = Mutex()
    /** B25 closeout F01: one digest decision at a time (the alarm, a run and Check now can meet). */
    private val posting = Mutex()
    const val ACTION_DIGEST = "com.hobbies.tracker.RELEASE_DIGEST"

    data class RunResult(val checked: Int, val failed: Int, val queued: Int, val posted: Int)

    /**
     * Checks up to [Releases.MAX_PER_RUN] followed titles (longest-unchecked first), queues new releases and posts the
     * digest when it is due. [force]: also when New releases is off (never used for posting: the digest needs it on).
     */
    suspend fun run(c: Context, net: Fetch = HttpFetch, now: () -> Long = System::currentTimeMillis, pause: Long = 700, force: Boolean = false, digest: Boolean = true): RunResult = running.withLock {
        withContext(Dispatchers.IO) {
            val keys = c.repo.lengthKeys()
            val sources = ReleaseSources(net, now, { ZoneId.systemDefault() })
            // P4-05 closeout (correction 1): data/ReleaseCore.kt does the work, every change tied to one restore generation.
            val r = checker(c) { _, link -> answer(sources.check(link, keys)) }.check(now, pause, force)
            val posted = if (digest) postIfDue(c, now()) else 0
            RunResult(r.checked, r.failed, r.queued, posted)
        }
    }

    /** The first check right after you picked a link (the title page): only the baseline, never a notification. */
    suspend fun checkOne(c: Context, i: Item, net: Fetch = HttpFetch): Boolean = withContext(Dispatchers.IO) {
        val keys = c.repo.lengthKeys()
        val link = Releases.linkFor(i, ReleaseStore.get(c).watch(i), keys.rawg.isNotBlank()) ?: return@withContext false
        val sources = ReleaseSources(net)
        checker(c) { _, l -> answer(sources.check(l, keys)) }.checkOne(i, link, System::currentTimeMillis)
    }

    /**
     * P4-05 (D123) / closeout corrections 1 and 5: release memory follows the library (another save's titles dropped,
     * titles that stopped being followed rebaseline). At start, after a restore or recovery, and on every library change.
     */
    suspend fun reconcile(c: Context): Boolean = withContext(Dispatchers.IO) { checker(c, noAsk).reconcile() }

    /** Closeout round 2 (correction 1): a title action, tied to the restore generation of the moment you acted. */
    internal suspend fun act(c: Context, i: Item, f: (ReleaseFile, Item) -> ReleaseFile): Boolean {
        val since = epoch() ?: return false
        return withContext(Dispatchers.IO) { checker(c, noAsk).act(i, since, f) }
    }

    /** Closeout round 2 (correction 1): the digest notification's Snooze, only for the title it was posted for. */
    suspend fun snoozeFromNotification(c: Context, id: Long, key: String?, now: Long = System.currentTimeMillis()): Boolean =
        withContext(Dispatchers.IO) { checker(c, noAsk).snoozeFromNotification(id, key, now + Releases.SNOOZE_MS) }

    /** Closeout round 2 (correction 3): before a title is written to the library (data/ItemWrites.kt). */
    suspend fun titleWrite(c: Context, old: Item?, new: Item) = withContext(Dispatchers.IO) { checker(c, noAsk).titleWrite(old, new) }

    /**
     * P4-05 closeout (correction 1): the restore generation, read so that a restore starting during the read is
     * noticed (the guard turns on before the generation goes up; data/RestoreEpoch.kt); null while a restore or a needed recovery runs.
     */
    fun epoch(): Long? = com.hobbies.tracker.backup.RestoreGuard.epoch.current()

    private fun answer(r: ReleaseResult): ReleaseAnswer = when (r) {
        is ReleaseResult.Ok -> ReleaseAnswer.Ok(r.info)
        is ReleaseResult.Failed -> ReleaseAnswer.Failed(r.problem)
    }

    private val noAsk: suspend (Item, ReleaseLink) -> ReleaseAnswer = { _, _ -> ReleaseAnswer.Failed(com.hobbies.tracker.data.ReleaseProblem.ERROR) }

    private fun checker(c: Context, ask: suspend (Item, ReleaseLink) -> ReleaseAnswer) = ReleaseChecker(
        store = ReleaseStore.core(c),
        epoch = ReleaseAlerts::epoch,
        items = { c.repo.allItemsOnce() },
        hasRawg = { c.repo.lengthKeys().rawg.isNotBlank() },
        ask = ask,
        zone = { ZoneId.systemDefault() },
    )

    /**
     * Posts the digest when due (D87). The ids are remembered BEFORE the notification is shown, so a crash in between
     * can only lose one digest, never show the same release twice.
     */
    suspend fun postIfDue(c: Context, now: Long = System.currentTimeMillis()): Int = posting.withLock {
        // Review round 2 (N1) / closeout correction 1: never during a restore or a recovery that is still needed, and
        // nothing (clean-up, claim, driving retry) measured against a title list that a restore replaced meanwhile.
        val s = c.repo.prefs.get()
        val zone = ZoneId.systemDefault()
        val quiet = QuietHours.isQuiet(java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalTime())
        val driving = com.hobbies.tracker.ui.fx.Motion.driving(s, now)
        // F01: the plan is made from the saved state and claimed (ids remembered, day marked) in the same locked step;
        // the notification is shown only when that claim is safely on disk.
        when (val d = checker(c, noAsk).digest(now, quiet, driving)) {
            is ReleaseChecker.Digest.Post -> { Notifier.releaseDigest(c, d.plan, d.items.associateBy { it.id }); d.plan.lines.size }
            // Held back only because you were driving: tried again in half an hour (F04: saved, so the next daily alarm
            // can't overwrite it).
            is ReleaseChecker.Digest.Retry -> { scheduleAt(c, d.at); 0 }
            ReleaseChecker.Digest.None -> 0
        }
    }

    /** The 12-hour check and the digest alarm (not in Hobbies Test, which has no background reminders). */
    suspend fun reschedule(c: Context) {
        if (BuildConfig.IS_TEST) return
        val f = ReleaseStore.get(c)
        val wm = WorkManager.getInstance(c)
        val am = c.getSystemService(AlarmManager::class.java)
        if (!f.enabled) {
            wm.cancelUniqueWork(WORK)
            am.cancel(alarm(c))
            return
        }
        val req = PeriodicWorkRequestBuilder<ReleaseWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        val next = Releases.nextDigestAt(f, LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        scheduleAt(c, Releases.alarmAt(f, next, System.currentTimeMillis()))
    }

    private const val WORK = "release-check"

    private fun alarm(c: Context) = PendingIntent.getBroadcast(c, 5400, Intent(c, MidnightReceiver::class.java).setAction(ACTION_DIGEST), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun scheduleAt(c: Context, at: Long) {
        if (BuildConfig.IS_TEST) return
        // A 15-minute window needs no exact-alarm permission and is battery friendly (like the Sunday recap).
        c.getSystemService(AlarmManager::class.java).setWindow(AlarmManager.RTC_WAKEUP, at, 15 * 60_000L, alarm(c))
    }

    /** The digest alarm: a fresh check when the last one is older than 2 hours, then the digest, then the next alarm. */
    suspend fun fire(c: Context) {
        val f = ReleaseStore.get(c)
        if (f.enabled) {
            if (System.currentTimeMillis() - f.lastRunAt > 2 * 3600_000L) runCatching { run(c) } else postIfDue(c)
        }
        reschedule(c)
    }

    /** The title page's link: the one you picked, else the automatic one. */
    suspend fun linkOf(c: Context, i: Item, w: TitleWatch): ReleaseLink? = Releases.linkFor(i, w, c.repo.lengthKeys().rawg.isNotBlank())

    fun today(): LocalDate = LocalDate.now()
}

class ReleaseWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { ReleaseAlerts.run(applicationContext) }
        return Result.success()
    }
}

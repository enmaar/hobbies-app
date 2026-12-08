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
import com.hobbies.tracker.data.ReleaseFile
import com.hobbies.tracker.data.ReleaseLink
import com.hobbies.tracker.data.Releases
import com.hobbies.tracker.data.TitleWatch
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.HttpFetch
import com.hobbies.tracker.net.ReleaseResult
import com.hobbies.tracker.net.ReleaseSources
import com.hobbies.tracker.repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val lock = Mutex()
    private val _state = MutableStateFlow<ReleaseFile?>(null)
    const val FILE = "releases.json"

    private fun file(c: Context) = File(c.applicationContext.filesDir, FILE)

    /** P4-05: a B25 file (version 1) is brought up to date in memory; it is saved as version 2 with the next change. */
    private fun load(c: Context): ReleaseFile =
        Releases.migrate(runCatching { json.decodeFromString(ReleaseFile.serializer(), file(c).readText()) }.getOrDefault(ReleaseFile(version = Releases.FILE_VERSION)))

    fun state(c: Context): StateFlow<ReleaseFile?> {
        if (_state.value == null) _state.value = load(c)
        return _state
    }

    suspend fun get(c: Context): ReleaseFile = lock.withLock { _state.value ?: load(c).also { _state.value = it } }

    suspend fun update(c: Context, f: (ReleaseFile) -> ReleaseFile): ReleaseFile = withContext(Dispatchers.IO) {
        lock.withLock {
            val cur = _state.value ?: load(c)
            val n = f(cur)
            if (n != cur && ScrollCatches.persist(file(c), json.encodeToString(ReleaseFile.serializer(), n))) { _state.value = n; n } else cur
        }
    }

    /**
     * B25 closeout F01: one atomic step that also says whether it was saved. [f] returns the new state and a result;
     * the result comes back only when the new state is on disk (null when nothing changed or the write failed).
     */
    suspend fun <T : Any> claim(c: Context, f: (ReleaseFile) -> Pair<ReleaseFile, T?>): T? = withContext(Dispatchers.IO) {
        lock.withLock {
            val cur = _state.value ?: load(c)
            val (n, r) = f(cur)
            if (r == null || n == cur) return@withLock null
            if (ScrollCatches.persist(file(c), json.encodeToString(ReleaseFile.serializer(), n))) { _state.value = n; r } else null
        }
    }

    suspend fun watch(c: Context, id: Long, f: (TitleWatch) -> TitleWatch) = update(c) { it.withWatch(id, f(it.watch(id))) }

    /** P4-05 (D120): turning it back on clears the old queue and rebaselines every title. */
    suspend fun setEnabled(c: Context, on: Boolean) { update(c) { Releases.setEnabled(it, on) }; ReleaseAlerts.reschedule(c) }

    suspend fun setDigestTime(c: Context, hour: Int, minute: Int) {
        update(c) { it.copy(digestHour = Releases.clampHour(hour), digestMinute = minute.coerceIn(0, 59)) }
        ReleaseAlerts.reschedule(c)
    }

    /** P4-05 (D120): turning one title back on clears its queue and rebaselines it. */
    suspend fun setFollow(c: Context, i: Item, on: Boolean) = update(c) { Releases.setFollow(it, i, on) }

    /** P4-05 (D123): after a restore (or at start): memory that belongs to another save's title is dropped. */
    suspend fun reconcile(c: Context, items: List<Item>) = update(c) { Releases.reconcile(it, items) }

    suspend fun snooze(c: Context, i: Item, now: Long = System.currentTimeMillis()) = update(c) { it.withWatch(i, it.watch(i).copy(snoozeUntil = now + Releases.SNOOZE_MS, gen = maxOf(it.watch(i).gen, it.watch(i.id).gen))) }

    suspend fun unsnooze(c: Context, i: Item) = update(c) { it.withWatch(i, it.watch(i).copy(snoozeUntil = 0, gen = maxOf(it.watch(i).gen, it.watch(i.id).gen))) }

    /** You picked a match: a new baseline (nothing already out is announced). */
    suspend fun link(c: Context, i: Item, link: ReleaseLink) = update(c) { f ->
        val o = f.watch(i)
        val g = f.watch(i.id).gen + 1
        Releases.relinked(f, i.id, TitleWatch(link = link, follow = o.follow, snoozeUntil = o.snoozeUntil, gen = maxOf(g, o.gen + 1), key = Releases.fingerprint(i)))
    }

    /** You removed the link (also the automatic one). */
    suspend fun unlink(c: Context, i: Item) = update(c) { f ->
        val o = f.watch(i)
        val g = f.watch(i.id).gen + 1
        Releases.relinked(f, i.id, TitleWatch(follow = o.follow, snoozeUntil = o.snoozeUntil, unlinked = true, gen = maxOf(g, o.gen + 1), key = Releases.fingerprint(i)))
    }

    /**
     * B25 closeout F02: stores a provider answer only if the title still has the link (and link generation) it was
     * asked with. Used by the background run and by the first check right after linking.
     */
    suspend fun applyAnswer(c: Context, item: Item, gen: Long, link: ReleaseLink, hasRawg: Boolean, f: (ReleaseFile, TitleWatch) -> ReleaseFile): Boolean {
        var applied = false
        update(c) { file ->
            val cur = file.watch(item.id)
            if (!Releases.stillCurrent(item, cur, gen, link, hasRawg)) file else { applied = true; f(file, file.watch(item)) }
        }
        return applied
    }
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
            val repo = c.repo
            val file0 = ReleaseStore.get(c)
            if (!file0.enabled && !force) return@withContext RunResult(0, 0, 0, 0)
            if (com.hobbies.tracker.backup.RestoreGuard.active) return@withContext RunResult(0, 0, 0, 0)
            val items = repo.allItemsOnce()
            // P4-05 (D123): memory of another save's titles never meets this save's titles.
            ReleaseStore.reconcile(c, items)
            val keys = repo.lengthKeys()
            val zone = ZoneId.systemDefault()
            val sources = ReleaseSources(net, now, { zone })
            val list = Releases.toCheck(if (force) file0.copy(enabled = true) else file0, items)
            var failed = 0; var queued = 0
            list.forEachIndexed { n, item ->
                if (n > 0 && pause > 0) delay(pause)
                val w = ReleaseStore.get(c).watch(item)
                val hasRawg = keys.rawg.isNotBlank()
                val link = Releases.linkFor(item, w, hasRawg)
                if (link == null) return@forEachIndexed
                when (val r = sources.check(link, keys)) {
                    is ReleaseResult.Ok -> {
                        val t = now()
                        // F02: dropped when the title was linked / unlinked while the answer was on its way.
                        ReleaseStore.applyAnswer(c, item, w.gen, link, hasRawg) { f, cur ->
                            val (nw, ev) = Releases.evaluate(item, cur, r.info, link, t, zone)
                            val before = f.pending.size
                            val g = Releases.enqueue(f.withWatch(item, nw), ev)
                            queued += g.pending.size - before
                            g
                        }
                    }
                    is ReleaseResult.Failed -> {
                        failed++
                        val t = now()
                        ReleaseStore.applyAnswer(c, item, w.gen, link, hasRawg) { f, cur ->
                            f.withWatch(item, cur.copy(link = cur.link ?: link.takeIf { l -> !l.auto }, triedAt = t, problem = r.problem.name))
                        }
                    }
                }
            }
            // Review A-F4: the titles are read again (a restore may have finished meanwhile); never during a restore.
            if (!com.hobbies.tracker.backup.RestoreGuard.active) {
                val gen = com.hobbies.tracker.backup.RestoreGuard.generation
                val fresh = repo.allItemsOnce()
                ReleaseStore.update(c) { if (restoredSince(gen)) it else Releases.prune(it, fresh).copy(lastRunAt = now()) }
            }
            val posted = if (digest) postIfDue(c, now()) else 0
            RunResult(list.size, failed, queued, posted)
        }
    }

    /**
     * Posts the digest when due (D87). The ids are remembered BEFORE the notification is shown, so a crash in between
     * can only lose one digest, never show the same release twice.
     */
    suspend fun postIfDue(c: Context, now: Long = System.currentTimeMillis()): Int = posting.withLock {
        // Review round 2 (N1): never during a restore or a recovery that is still needed, and nothing measured against a
        // title list that a restore replaced meanwhile.
        if (com.hobbies.tracker.backup.RestoreGuard.active) return@withLock 0
        val restoreGen = com.hobbies.tracker.backup.RestoreGuard.generation
        val repo = c.repo
        val s = repo.prefs.get()
        val zone = ZoneId.systemDefault()
        val quiet = QuietHours.isQuiet(java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalTime())
        val driving = com.hobbies.tracker.ui.fx.Motion.driving(s, now)
        val items = repo.allItemsOnce()
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        // F01: the plan is made from the saved state and claimed (ids remembered, day marked) in the same locked step;
        // the notification is shown only when that claim is safely on disk.
        // P4-05 (D119): first, releases you have already watched or read leave the queue for good.
        // Review A-F1: and memory of another save's titles leaves first (the alarm can post without a run).
        ReleaseStore.update(c) { if (restoredSince(restoreGen)) it else Releases.dropConsumed(Releases.reconcile(it, items), items) }
        val plan = ReleaseStore.claim(c) { f ->
            val p = if (restoredSince(restoreGen)) null else Releases.digest(f, items, now, zone, quiet, driving)
            if (p == null) f to null else Releases.afterDigest(f, p, today) to p
        }
        if (plan == null) {
            // Held back only because you were driving: try again in half an hour (still before quiet hours). F04: the
            // retry is saved, so the next daily alarm can't overwrite it.
            val f = ReleaseStore.get(c)
            if (driving && f.enabled && f.pending.isNotEmpty() && f.lastDigestDay != today.toString()) {
                val at = now + 30 * 60_000L
                ReleaseStore.update(c) { it.copy(retryAt = at) }
                scheduleAt(c, at)
            }
            return@withLock 0
        }
        Notifier.releaseDigest(c, plan, items.associateBy { it.id })
        plan.lines.size
    }

    /** Review round 2 (N1): a restore started (or is still running) since [gen] was read: the title list is out of date. */
    private fun restoredSince(gen: Long) =
        com.hobbies.tracker.backup.RestoreGuard.active || com.hobbies.tracker.backup.RestoreGuard.generation != gen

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

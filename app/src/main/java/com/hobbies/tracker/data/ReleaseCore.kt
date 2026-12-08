package com.hobbies.tracker.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/** A provider answer in data terms (net/ReleaseSources.kt maps its result to this). */
sealed class ReleaseAnswer {
    data class Ok(val info: ReleaseInfo) : ReleaseAnswer()
    data class Failed(val problem: ReleaseProblem) : ReleaseAnswer()
}

/**
 * The release store without Android (P4-05 closeout): one lock for every write, [load] and [persist] for the file.
 * The app's ReleaseStore wraps one of these around files/releases.json; tests use memory.
 *
 * Correction 6: the first time the file is read (a screen opening it, or the first write) is published under one
 * monitor ([pub]) together with every later publication, so a slow first read can never publish an older file over a
 * claim or write that finished meanwhile (that would bring released ids back and let the next write undo the claim).
 * Correction 1: [update] and [claim] can be tied to a restore generation ([at]): they then change nothing once a
 * restore has started since (checked under the lock, at the moment the change would take effect).
 */
class ReleaseStoreCore(private val load: () -> ReleaseFile, private val persist: (ReleaseFile) -> Boolean, private val epoch: () -> Long?) {
    private val lock = Mutex()
    private val pub = Any()
    private val _state = MutableStateFlow<ReleaseFile?>(null)

    /** The file as it is now (read once from disk, then kept), published under [pub]. */
    private fun current(): ReleaseFile = synchronized(pub) { _state.value ?: load().also { _state.value = it } }

    private fun publish(f: ReleaseFile) = synchronized(pub) { _state.value = f }

    fun state(): StateFlow<ReleaseFile?> { current(); return _state }

    suspend fun get(): ReleaseFile = lock.withLock { current() }

    /** False when [at] is given and a restore has started since it was read (or one is running now). */
    private fun valid(at: Long?) = at == null || epoch() == at

    suspend fun update(at: Long? = null, f: (ReleaseFile) -> ReleaseFile): ReleaseFile = lock.withLock {
        val cur = current()
        if (!valid(at)) return@withLock cur
        val n = f(cur)
        if (n != cur && persist(n)) { publish(n); n } else cur
    }

    suspend fun <T : Any> claim(at: Long? = null, f: (ReleaseFile) -> Pair<ReleaseFile, T?>): T? = lock.withLock {
        val cur = current()
        if (!valid(at)) return@withLock null
        val (n, r) = f(cur)
        if (r == null || n == cur) return@withLock null
        if (persist(n)) { publish(n); r } else null
    }
}

/**
 * The release checks and the digest decision without Android (P4-05 closeout). [items] reads the library, [ask] asks a
 * provider (the network wait), [epoch] is the restore generation (null while a restore or a needed recovery runs).
 *
 * Correction 1: every piece of work reads the restore generation before it reads the library, and every change it
 * makes (reconciling titles, storing an answer, the digest's clean-up and claim, the driving retry) is tied to that
 * generation: once a restore has started, the change is dropped, so a check that read save A can never touch save B's
 * release memory. Network waits happen outside the store lock and outside any restore coordination. Titles are chosen
 * from the reconciled state, and an answer is stored only for the title as the library has it at that moment.
 */
class ReleaseChecker(
    private val store: ReleaseStoreCore,
    private val epoch: () -> Long?,
    private val items: suspend () -> List<Item>,
    private val hasRawg: suspend () -> Boolean,
    private val ask: suspend (Item, ReleaseLink) -> ReleaseAnswer,
    private val zone: () -> ZoneId,
) {
    data class Checked(val checked: Int, val failed: Int, val queued: Int)

    sealed class Digest {
        data class Post(val plan: DigestPlan, val items: List<Item>) : Digest()
        data class Retry(val at: Long) : Digest()
        object None : Digest()
    }

    /**
     * D123 / correction 5: release memory follows the library: memory of another save's titles is dropped, titles that
     * stopped being followed rebaseline. At start, after a restore or recovery, and whenever the library changes.
     * False when a restore overtook it (then nothing was changed).
     */
    suspend fun reconcile(): Boolean {
        val gen = epoch() ?: return false
        val list = items()
        var done = false
        store.update(gen) { done = true; Releases.markAway(Releases.reconcile(it, list), list) }
        return done
    }

    suspend fun check(now: () -> Long, pause: Long = 0, force: Boolean = false): Checked {
        val gen = epoch() ?: return Checked(0, 0, 0)
        val list = items()
        var file: ReleaseFile? = null
        store.update(gen) { Releases.markAway(Releases.reconcile(it, list), list).also { r -> file = r } }
        val f0 = file ?: return Checked(0, 0, 0)
        if (!f0.enabled && !force) return Checked(0, 0, 0)
        val rawg = hasRawg()
        val todo = Releases.toCheck(if (force) f0.copy(enabled = true) else f0, list)
        // Round 2 (correction 3): an answer asked for before New releases went off → on is dropped, also for a title
        // that had no memory yet (its first-ever request).
        val on0 = f0.onGen
        var failed = 0; var queued = 0; var asked = 0
        for ((n, item) in todo.withIndex()) {
            if (n > 0 && pause > 0) delay(pause)
            if (epoch() != gen) break
            val w = store.get().watch(item)
            val link = Releases.linkFor(item, w, rawg) ?: continue
            asked++
            val a = ask(item, link)
            if (a is ReleaseAnswer.Failed) failed++
            queued += maxOf(0, apply(gen, item, w.gen, on0, link, rawg, a, now(), force))
        }
        // Review A-F4: the titles are read again (edits may have happened meanwhile), all tied to the same generation.
        if (epoch() == gen) {
            val fresh = items()
            store.update(gen) { Releases.prune(it, fresh).copy(lastRunAt = now()) }
        }
        return Checked(todo.size, failed, queued)
    }

    /** The first check right after you picked a link (the title page). False when the answer was dropped. */
    suspend fun checkOne(item: Item, link: ReleaseLink, now: () -> Long): Boolean {
        val gen = epoch() ?: return false
        val f0 = store.get()
        val w = f0.watch(item)
        val rawg = hasRawg()
        val a = ask(item, link)
        // A check you asked for: also while New releases is off (turning it on rebaselines anyway), never for a title
        // that is switched off or not on its list.
        return apply(gen, item, w.gen, f0.onGen, link, rawg, a, now(), force = true) >= 0
    }

    /**
     * Closeout round 2 (correction 1): a title action you made (snooze, end snooze, switch, link, unlink) for
     * [intended], the title as the screen showed it. It changes the release memory only if, at the moment it takes
     * effect, no restore has started since [since] (the generation when you acted) and the library still holds that
     * same title under its number ([Releases.sameTitle]). An action made for save A's title can never land on save B's
     * title that reuses the number, however long it was held up. False when it was refused.
     */
    suspend fun act(intended: Item, since: Long?, f: (ReleaseFile, Item) -> ReleaseFile): Boolean {
        val gen = epoch() ?: return false
        if (since != null && since != gen) return false
        val cur = items().firstOrNull { Releases.sameTitle(it, intended) } ?: return false
        var done = false
        store.update(gen) { file ->
            // Round-2 review (L1): checked again at commit, without the library: memory under this number stamped for
            // another title (a library replaced without a restore, not reconciled yet) is never overwritten.
            val k = file.titles[cur.id.toString()]?.key
            if (k != null && !Releases.keyMatches(k, cur)) file else { done = true; f(file, cur) }
        }
        return done
    }

    /**
     * Closeout round 2 (correction 1): the digest notification's "Snooze 7 days". The notification carries the title's
     * number and its fingerprint ([key]); a notification of another title under that number (a different save was
     * restored since), or one from before this version without a fingerprint, changes nothing.
     */
    suspend fun snoozeFromNotification(id: Long, key: String?, until: Long): Boolean {
        if (key == null) return false
        val gen = epoch() ?: return false
        val i = items().firstOrNull { it.id == id && Releases.keyMatches(key, it) } ?: return false
        return act(i, gen) { f, t -> Releases.snooze(f, t, until) }
    }

    /**
     * Closeout round 2 (correction 3): runs before a title is written to the library (every update, also from sync).
     * A title that stops being followed (it leaves its list) is marked away at once ([Releases.leave]), before the row
     * changes, so leaving and coming back faster than the library observer can see still rebaselines it, and an answer
     * on its way is dropped. Skipped during a restore (the reconcile after it decides).
     */
    suspend fun titleWrite(old: Item?, new: Item) {
        if (old == null || !Releases.sameTitle(old, new)) return
        if (!Releases.eligible(old) || Releases.eligible(new)) return
        val gen = epoch() ?: return
        store.update(gen) { Releases.leave(it, new) }
    }

    /**
     * Stores one answer if it still applies: no restore since [gen], the title's link generation unchanged ([wGen]),
     * New releases not switched off and on since ([on0]), and the same title (read again now, round 2) still
     * followed. Returns how many releases it queued (-1: dropped).
     */
    private suspend fun apply(gen: Long, asked: Item, wGen: Long, on0: Long, link: ReleaseLink, rawg: Boolean, a: ReleaseAnswer, t: Long, force: Boolean): Int {
        if (epoch() != gen) return -1
        val item = items().firstOrNull { Releases.sameTitle(it, asked) } ?: return -1
        var queued = -1
        store.update(gen) { f ->
            if (f.onGen != on0 || !Releases.applies(f, item, wGen, link, rawg, force)) f else {
                val cur = f.watch(item)
                when (a) {
                    is ReleaseAnswer.Ok -> {
                        val (nw, ev) = Releases.evaluate(item, cur, a.info, link, t, zone())
                        val g = Releases.enqueue(f.withWatch(item, nw), ev)
                        queued = g.pending.count { p -> f.pending.none { it.id == p.id } }
                        g
                    }
                    is ReleaseAnswer.Failed -> { queued = 0; f.withWatch(item, cur.copy(link = cur.link ?: link.takeIf { l -> !l.auto }, triedAt = t, problem = a.problem.name)) }
                }
            }
        }
        return queued
    }

    /**
     * The digest decision (D87, D119): consumed releases leave the queue, then the plan is claimed (ids remembered, day
     * marked) in one locked step; the caller shows the notification only after that. Held back only because you were
     * driving: a retry in half an hour, saved (B25 closeout F04). All tied to one restore generation.
     */
    suspend fun digest(now: Long, quiet: Boolean, driving: Boolean): Digest {
        val gen = epoch() ?: return Digest.None
        val list = items()
        val z = zone()
        val today = java.time.Instant.ofEpochMilli(now).atZone(z).toLocalDate()
        store.update(gen) { Releases.dropConsumed(Releases.markAway(Releases.reconcile(it, list), list), list) }
        val plan = store.claim(gen) { f ->
            val p = Releases.digest(f, list, now, z, quiet, driving)
            if (p == null) f to null else Releases.afterDigest(f, p, today) to p
        }
        if (plan != null) return Digest.Post(plan, list)
        if (!driving) return Digest.None
        val at = now + 30 * 60_000L
        val retry = store.claim(gen) { f ->
            if (f.enabled && f.pending.isNotEmpty() && f.lastDigestDay != today.toString()) f.copy(retryAt = at) to at else f to null
        }
        return if (retry != null) Digest.Retry(retry) else Digest.None
    }
}

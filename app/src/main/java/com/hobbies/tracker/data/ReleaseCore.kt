package com.hobbies.tracker.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId

/** A provider answer in data terms (net/ReleaseSources.kt maps its result to this). */
sealed class ReleaseAnswer {
    data class Ok(val info: ReleaseInfo) : ReleaseAnswer()
    data class Failed(val problem: ReleaseProblem) : ReleaseAnswer()
}

/**
 * The release store without Android (P4-05 closeout): one lock for every write, [load] and [persist] for the file.
 * The app's ReleaseStore wraps one of these around files/releases.json; tests use memory.
 */
class ReleaseStoreCore(private val load: () -> ReleaseFile, private val persist: (ReleaseFile) -> Boolean) {
    private val lock = Mutex()
    private val _state = MutableStateFlow<ReleaseFile?>(null)

    fun state(): StateFlow<ReleaseFile?> {
        if (_state.value == null) _state.value = load()
        return _state
    }

    suspend fun get(): ReleaseFile = lock.withLock { _state.value ?: load().also { _state.value = it } }

    suspend fun update(f: (ReleaseFile) -> ReleaseFile): ReleaseFile = lock.withLock {
        val cur = _state.value ?: load()
        val n = f(cur)
        if (n != cur && persist(n)) { _state.value = n; n } else cur
    }

    suspend fun <T : Any> claim(f: (ReleaseFile) -> Pair<ReleaseFile, T?>): T? = lock.withLock {
        val cur = _state.value ?: load()
        val (n, r) = f(cur)
        if (r == null || n == cur) return@withLock null
        if (persist(n)) { _state.value = n; r } else null
    }
}

/**
 * The release checks and the digest decision without Android (P4-05 closeout). [items] reads the library, [ask] asks a
 * provider (the network wait), [epoch] is the restore generation (null while a restore or a needed recovery runs).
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

    suspend fun reconcile(): Boolean {
        if (epoch() == null) return false
        val list = items()
        store.update { Releases.reconcile(it, list) }
        return true
    }

    suspend fun check(now: () -> Long, pause: Long = 0, force: Boolean = false): Checked {
        val file0 = store.get()
        if (!file0.enabled && !force) return Checked(0, 0, 0)
        if (epoch() == null) return Checked(0, 0, 0)
        val list = items()
        store.update { Releases.reconcile(it, list) }
        val rawg = hasRawg()
        val todo = Releases.toCheck(if (force) file0.copy(enabled = true) else file0, list)
        var failed = 0; var queued = 0
        todo.forEachIndexed { n, item ->
            if (n > 0 && pause > 0) delay(pause)
            val w = store.get().watch(item)
            val link = Releases.linkFor(item, w, rawg) ?: return@forEachIndexed
            val a = ask(item, link)
            if (a is ReleaseAnswer.Failed) failed++
            queued += apply(item, w.gen, link, rawg, a, now(), force)
        }
        val gen = epoch()
        if (gen != null) {
            val fresh = items()
            store.update { if (epoch() != gen) it else Releases.prune(it, fresh).copy(lastRunAt = now()) }
        }
        return Checked(todo.size, failed, queued)
    }

    suspend fun checkOne(item: Item, link: ReleaseLink, now: () -> Long): Boolean {
        val w = store.get().watch(item)
        val rawg = hasRawg()
        val a = ask(item, link)
        return apply(item, w.gen, link, rawg, a, now(), false) >= 0
    }

    /** Stores one answer if it still applies; returns how many releases it queued (-1: dropped). */
    private suspend fun apply(item: Item, gen: Long, link: ReleaseLink, rawg: Boolean, a: ReleaseAnswer, t: Long, force: Boolean): Int {
        var queued = -1
        store.update { f ->
            if (!Releases.stillCurrent(item, f.watch(item.id), gen, link, rawg)) f else {
                val cur = f.watch(item)
                when (a) {
                    is ReleaseAnswer.Ok -> {
                        val (nw, ev) = Releases.evaluate(item, cur, a.info, link, t, zone())
                        val g = Releases.enqueue(f.withWatch(item, nw), ev)
                        queued = g.pending.size - f.pending.size
                        g
                    }
                    is ReleaseAnswer.Failed -> { queued = 0; f.withWatch(item, cur.copy(link = cur.link ?: link.takeIf { l -> !l.auto }, triedAt = t, problem = a.problem.name)) }
                }
            }
        }
        return queued
    }

    suspend fun digest(now: Long, quiet: Boolean, driving: Boolean): Digest {
        val gen = epoch() ?: return Digest.None
        val list = items()
        val z = zone()
        val today = java.time.Instant.ofEpochMilli(now).atZone(z).toLocalDate()
        store.update { if (epoch() != gen) it else Releases.dropConsumed(Releases.reconcile(it, list), list) }
        val plan = store.claim { f ->
            val p = if (epoch() != gen) null else Releases.digest(f, list, now, z, quiet, driving)
            if (p == null) f to null else Releases.afterDigest(f, p, today) to p
        }
        if (plan != null) return Digest.Post(plan, list)
        val f = store.get()
        if (driving && f.enabled && f.pending.isNotEmpty() && f.lastDigestDay != today.toString()) {
            val at = now + 30 * 60_000L
            store.update { it.copy(retryAt = at) }
            return Digest.Retry(at)
        }
        return Digest.None
    }

    @Suppress("unused") private fun day(d: LocalDate) = d.toString()
}

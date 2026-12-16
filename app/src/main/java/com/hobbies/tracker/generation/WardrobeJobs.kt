package com.hobbies.tracker.generation

import kotlinx.coroutines.sync.withLock
import android.content.Context
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.LookPicture
import com.hobbies.tracker.rpg.PrivateLooks
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog

/**
 * P5-05a (design §3.3, §3.5): the wardrobe's evolution jobs. One job per trigger forever: the request's target and
 * entitlement hold the hero id, the identity version and an opaque trigger token (`evo.<hid>.v<v>.t<16 hex>` /
 * `evo:<hid>:v<v>:t<16 hex>`, ordinal 1, [Wardrobe.jobTrigger]), so a retry, restore, reinstall or second pass finds the
 * same job and never asks (or pays) twice; a look a restore took out of the save is re-attached from its READY job with
 * the same id (C05 recovery). Review r1: every look's token has the same shape, so a job never shows its milestone kind.
 *
 * C06: Hobbies Test only in this batch (free mock gateway, [Generation.enabled]); the paid route, its envelope (D204) and
 * the owner's taste approval are P5-05b. Fitness looks (I02) are kept only in the private box; their job's trigger is an
 * opaque token, so no stage, week or date is readable in a job, the picture library, a backup or online (D202).
 */
object WardrobeJobs {
    /** P5-05a: the free mock route (P5-05b brings the owner-approved paid route). */
    const val ROUTE = IdentityJobs.MOCK_ROUTE

    /** [token] = the opaque job trigger ([Wardrobe.jobTrigger]), never a readable milestone. */
    fun request(hid: String, ver: IdentityVersion, token: String, route: String = ROUTE) = GenRequest(
        IdentityJobs.CATEGORY, Wardrobe.target(hid, ver.v, token), Wardrobe.entitlement(hid, ver.v, token),
        identityVersion = ver.v, canonVersion = ver.spec.canon, route = route, ordinal = 1,
    )

    /** The READY job of [target] in this save history, or null. */
    fun ready(jobs: List<GenJob>, target: String, history: String?): GenJob? =
        jobs.firstOrNull { it.state == GenState.READY && it.history == history && it.targetAsset == target && it.asset != null }

    // ------------------------------------------------------------------ the pump (Hobbies Test only)

    /** Hobbies Test only: the next pump stops after planning (before anything is attached). */
    @Volatile var stopAfterPlanForTest = false

    /**
     * ChatGPT F02 (pure): every look of version [ver] this hero already has a READY picture for in this save history but
     * the save lost (a restore of an older save, an older online copy), attached again with its own id and peak, also when
     * the current baseline is later. Never a new request; never a change to a look the save still has.
     */
    fun recover(st: RpgState, ver: IdentityVersion, jobs: List<GenJob>, history: String?, sheetSha: String, now: Long, kept: List<String> = emptyList()): RpgState {
        if (!Wardrobe.active(st) || history == null) return st
        val hid = st.identity.id
        // D385: a job may have been made with any key this hero ever had (its own, one kept outside the save, the legacy
        // one); the look comes back with the id that same key gives, so a pinned look stays pinned.
        val keys = Wardrobe.keys(st, kept)
        return Wardrobe.ALL_TRIGGERS.filter { t -> st.wardrobe.looks.none { it.identityV == ver.v && it.trigger == t } }.foldIndexed(st) { i, acc, t ->
            val (key, j) = keys.firstNotNullOfOrNull { k -> ready(jobs, Wardrobe.target(hid, ver.v, Wardrobe.jobTrigger(k, hid, ver.v, t)), history)?.let { k to it } } ?: return@foldIndexed acc
            Wardrobe.attach(acc, ver.v, t, now + i, sheetSha, { Wardrobe.lookId(key, hid, ver.v, t) }, j.targetAsset, j.storedVersion ?: j.targetVersion, j.asset!!.sha256, j.jobId, recovered = true)
        }
    }

    /**
     * D385 (ChatGPT F05): makes sure the hero has its random look key before any look or job is made. The key is kept
     * outside the save first ([WardrobeKeys], write-ahead), then named in the save; a hero whose save lost its key (a restore
     * of an older save) gets the one this phone kept for it. Returns the key, or null when it can't be kept (nothing made).
     */
    suspend fun ensureKey(c: Context, token: com.hobbies.tracker.rpg.MarkGuard.Token?): String? = keyLock.withLock { ensureKeyLocked(c, token) }

    /** Review r1: one key mint at a time (the Hero page's pump and the paid picture pass both start on opening it). */
    private val keyLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun ensureKeyLocked(c: Context, token: com.hobbies.tracker.rpg.MarkGuard.Token?): String? {
        val store = c.applicationContext.rpgStore
        val dir = c.applicationContext.filesDir
        val st = store.state.value
        if (!Wardrobe.active(st) || st.identity.id.isBlank()) return null
        val hid = st.identity.id
        val key = st.wardrobe.key.takeIf { Wardrobe.KEY.matches(it) } ?: com.hobbies.tracker.rpg.WardrobeKeys.latest(dir, hid) ?: Wardrobe.newKey()
        runCatching { com.hobbies.tracker.rpg.WardrobeKeys.remember(dir, hid, key) }.onFailure { CrashLog.error(c, "wardrobe key", it); return null }
        if (st.wardrobe.key != key) store.changeWardrobe(token) { s -> if (s.identity.id == hid) Wardrobe.withKey(s, key) else null }
        return store.state.value.wardrobe.key.takeIf { Wardrobe.KEY.matches(it) && store.state.value.identity.id == hid }
            ?.also { if (it != key) runCatching { com.hobbies.tracker.rpg.WardrobeKeys.remember(dir, hid, it) } }
    }

    /**
     * Plans the due looks of the shown hero version, runs the queue (the mock answers at once) and attaches every READY
     * picture. Safe to repeat: the same trigger is the same job; a look is never added twice or replaced.
     * Returns the looks of that version that are READY afterwards (hero file and box).
     */
    suspend fun pump(c: Context, priv: PrivateLooks? = null): Int = pumpLock.withLock { pumpLocked(c, priv) }

    /**
     * ChatGPT closeout: one pass at a time (the Hero page and a background caller may start one together), so two passes
     * never plan the same trigger under different keys.
     */
    private val pumpLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun pumpLocked(c: Context, priv: PrivateLooks?): Int {
        if (!Generation.enabled) return 0
        val q = Generation.get(c) ?: return 0
        val store = c.applicationContext.rpgStore
        val token = store.identityToken()
        val st0 = store.state.value
        if (!Wardrobe.active(st0)) return 0
        val ver = Identity.shown(st0.identity) ?: return 0
        val hid = st0.identity.id
        val sheetSha = Identity.picture(ver, "scene")?.sha256 ?: ""
        store.changeWardrobe(token) { Wardrobe.noteVersion(it, ver.v) }
        // ChatGPT F02: first bring back READY looks the save lost (nothing is asked for them).
        val h0 = Generation.history(c)
        val jobs0 = runCatching { q.jobs() }.getOrDefault(emptyList())
        val kept = com.hobbies.tracker.rpg.WardrobeKeys.keys(c.applicationContext.filesDir, hid)
        store.changeWardrobe(token) { recover(it, ver, jobs0, h0, sheetSha, System.currentTimeMillis(), kept) }
        // D385: nothing new is planned without the hero's own random key (kept outside the save first).
        val ensured = ensureKey(c, token) ?: return 0
        val st = store.state.value
        // ChatGPT closeout: the save must name that same key now (a reset or restore in between: the next pass plans), so a
        // new look is never planned under the legacy key or another one.
        if (st.wardrobe.key != ensured || st.identity.id != hid) return 0
        val kept1 = com.hobbies.tracker.rpg.WardrobeKeys.keys(c.applicationContext.filesDir, hid)
        // ChatGPT F02: a trigger whose picture came from a paid pack is the pack's (never a mock job beside it), and a
        // trigger whose existing look was made with a key this phone no longer has is left alone (fail closed).
        val imported = PaidImport.importedTriggers(c.applicationContext.filesDir, hid, ver.v)
        val keyOf = Wardrobe.triggers(st.wardrobe, ver.v)
            .filter { t -> t !in imported && st.wardrobe.looks.none { it.identityV == ver.v && it.trigger == t && it.state == Wardrobe.READY } }
            .mapNotNull { t -> Wardrobe.keyFor(st, ver.v, t, kept1)?.let { t to it } ?: run { CrashLog.error(c, "wardrobe key", IllegalStateException("a look's key is missing; left alone")); null } }
            .toMap()
        val due = keyOf.keys.toList()
        due.forEach { t -> val key = keyOf.getValue(t); runCatching { q.plan(request(hid, ver, Wardrobe.jobTrigger(key, hid, ver.v, t))) }.onFailure { CrashLog.error(c, "wardrobe plan", it) } }
        // D202: the private looks are planned by their opaque triggers only (written and kept in the box by [priv]).
        val fit = priv?.let { p -> runCatching { p.plan(st, ver, hid) }.onFailure { CrashLog.error(c, "wardrobe private", it) }.getOrDefault(emptyList()) }.orEmpty()
        fit.forEach { t -> runCatching { q.plan(request(hid, ver, t)) }.onFailure { CrashLog.error(c, "wardrobe plan", it) } }
        if (stopAfterPlanForTest) { stopAfterPlanForTest = false; return -1 }
        repeat(3) { runCatching { q.runOnce() }.onFailure { CrashLog.error(c, "wardrobe queue", it) } }
        val jobs = q.jobs()
        val h = Generation.history(c)
        val now = System.currentTimeMillis()
        // Review r1: looks of one pass get increasing times in trigger order (base, weapon, armour), so "follow my power"
        // shows the last milestone, never an arbitrary one of equal time.
        store.changeWardrobe(token) { s ->
            due.foldIndexed(s) { i, acc, t ->
                val key = keyOf.getValue(t)
                if (Wardrobe.keyFor(acc, ver.v, t, kept1) != key) return@foldIndexed acc
                val j = ready(jobs, Wardrobe.target(hid, ver.v, Wardrobe.jobTrigger(key, hid, ver.v, t)), h)
                Wardrobe.attach(acc, ver.v, t, now + i, sheetSha, { Wardrobe.lookId(key, hid, ver.v, t) }, j?.targetAsset, j?.storedVersion ?: j?.targetVersion ?: 0, j?.asset?.sha256, j?.jobId)
            }
        }
        if (priv != null && fit.isNotEmpty()) {
            val pics = fit.mapNotNull { t -> ready(jobs, Wardrobe.target(hid, ver.v, t), h)?.let { j -> t to LookPicture(j.targetAsset, j.storedVersion ?: j.targetVersion, j.asset!!.sha256) } }.toMap()
            runCatching { priv.attach(ver, hid, pics) }.onFailure { CrashLog.error(c, "wardrobe private", it) }
        }
        val after = store.state.value.wardrobe.looks.count { it.identityV == ver.v && it.state == Wardrobe.READY }
        return after + (priv?.let { p -> runCatching { p.readyCount(hid, ver.v) }.getOrDefault(0) } ?: 0)
    }
}

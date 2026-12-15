package com.hobbies.tracker.generation

import android.content.Context
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.fitness.FitnessIds
import com.hobbies.tracker.habit.HabitIds
import com.hobbies.tracker.habit.HabitView
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.privatebox.BoxChange
import com.hobbies.tracker.privatebox.PrivateBox
import com.hobbies.tracker.privatebox.PrivateRecord
import com.hobbies.tracker.rpg.FitnessLook
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog
import kotlinx.serialization.json.Json

/**
 * P5-05a (design §3.3, §3.5): the wardrobe's evolution jobs. One job per trigger forever: the request's target and
 * entitlement hold the hero id, the identity version and the trigger (`evo.<hid>.v<v>.<trigger>` /
 * `evo:<hid>:v<v>:<trigger>`, ordinal 1), so a retry, restore, reinstall or second pass finds the same job and never asks
 * (or pays) twice; a look a restore took out of the save is re-attached from its READY job (C05 recovery).
 *
 * C06: Hobbies Test only in this batch (free mock gateway, [Generation.enabled]); the paid route, its envelope (D204) and
 * the owner's taste approval are P5-05b. Fitness looks (I02) are kept only in the private box; their job's trigger is an
 * opaque token, so no stage, week or date is readable in a job, the picture library, a backup or online (D202).
 */
object WardrobeJobs {
    /** P5-05a: the free mock route (P5-05b brings the owner-approved paid route). */
    const val ROUTE = IdentityJobs.MOCK_ROUTE
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    fun request(hid: String, ver: IdentityVersion, trigger: String, route: String = ROUTE) = GenRequest(
        IdentityJobs.CATEGORY, Wardrobe.target(hid, ver.v, trigger), Wardrobe.entitlement(hid, ver.v, trigger),
        identityVersion = ver.v, canonVersion = ver.spec.canon, route = route, ordinal = 1,
    )

    /** The READY job of [target] in this save history, or null. */
    fun ready(jobs: List<GenJob>, target: String, history: String?): GenJob? =
        jobs.firstOrNull { it.state == GenState.READY && it.history == history && it.targetAsset == target && it.asset != null }

    // ------------------------------------------------------------------ fitness looks in the private box (pure)

    fun fitnessLooks(v: HabitView): List<FitnessLook> = v.extra.filter { it.kind == FitnessLook.KIND && !it.deleted }
        .mapNotNull { r -> runCatching { json.decodeFromString(FitnessLook.serializer(), r.body) }.getOrNull()?.takeIf { it.valid() } }

    private fun FitnessLook.valid() = Wardrobe.ID.matches(wlk) && FitnessLook.TOKEN.matches(token) && v >= 1 && stage in 1..5

    /** The READY fitness looks' ids (what may be worn by its opaque id). */
    fun privateIds(v: HabitView): Set<String> = fitnessLooks(v).filter { it.state == Wardrobe.READY }.map { it.wlk }.toSet()

    /**
     * The strength stages that get a look for version [ver]: claimed AFTER the wardrobe started and after the version was
     * approved (a stage already claimed then only sets the baseline build, no retro look; design §3.5, AC 8a).
     */
    fun stagesDue(v: HabitView, st: RpgState, ver: IdentityVersion): List<Int> {
        if (!Wardrobe.active(st)) return emptyList()
        val from = maxOf(st.wardrobe.from, ver.approvedAt)
        val have = fitnessLooks(v).filter { it.v == ver.v }.map { it.stage }.toSet()
        return (1..5).filter { n -> v.claims[FitnessIds.muscle(n)]?.let { it.at >= from } == true && n !in have }
    }

    fun record(look: FitnessLook, now: Long, createdAt: Long = now) = PrivateRecord(
        HabitIds.recordId(FitnessLook.key(look.v, look.stage)), FitnessLook.KIND, createdAt, now, false, json.encodeToString(FitnessLook.serializer(), look),
    )

    private fun token(): String = Ids.minted("wlk").removePrefix("wlk_").take(16)

    // ------------------------------------------------------------------ the pump (Hobbies Test only)

    /** Hobbies Test only: the next pump stops after planning (before anything is attached). */
    @Volatile var stopAfterPlanForTest = false

    /**
     * Plans the due looks of the shown hero version, runs the queue (the mock answers at once) and attaches every READY
     * picture. Safe to repeat: the same trigger is the same job; a look is never added twice or replaced.
     * Returns the looks of that version that are READY afterwards (hero file and box).
     */
    suspend fun pump(c: Context): Int {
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
        val st = store.state.value
        val due = Wardrobe.triggers(st.wardrobe, ver.v).filter { t -> st.wardrobe.looks.none { it.identityV == ver.v && it.trigger == t && it.state == Wardrobe.READY } }
        due.forEach { t -> runCatching { q.plan(request(hid, ver, t)) }.onFailure { CrashLog.error(c, "wardrobe plan", it) } }
        val fit = runCatching { fitnessPlan(c, st, ver, hid, q) }.onFailure { CrashLog.error(c, "wardrobe fitness", it) }.getOrDefault(false)
        if (stopAfterPlanForTest) { stopAfterPlanForTest = false; return -1 }
        repeat(3) { runCatching { q.runOnce() }.onFailure { CrashLog.error(c, "wardrobe queue", it) } }
        val jobs = q.jobs()
        val h = Generation.history(c)
        val now = System.currentTimeMillis()
        store.changeWardrobe(token) { s ->
            due.fold(s) { acc, t ->
                val j = ready(jobs, Wardrobe.target(hid, ver.v, t), h)
                Wardrobe.attach(acc, ver.v, t, now, sheetSha, { Ids.minted("wlk") }, j?.targetAsset, j?.storedVersion ?: j?.targetVersion ?: 0, j?.asset?.sha256, j?.jobId)
            }
        }
        if (fit) runCatching { fitnessAttach(c, ver, hid, jobs, h) }.onFailure { CrashLog.error(c, "wardrobe fitness", it) }
        val after = store.state.value.wardrobe.looks.count { it.identityV == ver.v && it.state == Wardrobe.READY }
        return after + fitnessLooks(Habits.view.value).count { it.v == ver.v && it.state == Wardrobe.READY }
    }

    /** Writes the box records of newly due strength looks (one per version and stage) and plans their jobs. */
    private suspend fun fitnessPlan(c: Context, st: RpgState, ver: IdentityVersion, hid: String, q: GenQueue): Boolean {
        if (!PrivateBox.isOn(c)) return false
        Habits.refresh(c)
        val view = Habits.view.value
        val now = System.currentTimeMillis()
        val fresh = stagesDue(view, st, ver).map { n -> FitnessLook(Ids.minted("wlk"), ver.v, n, token(), now) }
        if (fresh.isNotEmpty()) {
            PrivateBox.engine(c).change(null, HabitIds::isValid) { content ->
                val have = content.records.map { it.id }.toSet()
                val recs = fresh.map { record(it, now) }.filter { it.id !in have }
                if (recs.isEmpty()) null else BoxChange(recs)
            }
            Habits.refresh(c)
        }
        val open = fitnessLooks(Habits.view.value).filter { it.v == ver.v && it.state == Wardrobe.PENDING }
        open.forEach { l -> runCatching { q.plan(request(hid, ver, "f${l.token}")) } }
        return fitnessLooks(Habits.view.value).any { it.v == ver.v }
    }

    private suspend fun fitnessAttach(c: Context, ver: IdentityVersion, hid: String, jobs: List<GenJob>, h: String?) {
        val now = System.currentTimeMillis()
        val done = fitnessLooks(Habits.view.value).filter { it.v == ver.v && it.state == Wardrobe.PENDING }.mapNotNull { l ->
            ready(jobs, Wardrobe.target(hid, ver.v, "f${l.token}"), h)?.let { j -> l.copy(asset = j.targetAsset, version = j.storedVersion ?: j.targetVersion, sha256 = j.asset!!.sha256, state = Wardrobe.READY) }
        }
        if (done.isEmpty()) return
        PrivateBox.engine(c).change(null, HabitIds::isValid) { content ->
            val recs = done.mapNotNull { l ->
                val id = HabitIds.recordId(FitnessLook.key(l.v, l.stage))
                val old = content.records.firstOrNull { it.id == id && !it.deleted } ?: return@mapNotNull null
                val cur = runCatching { json.decodeFromString(FitnessLook.serializer(), old.body) }.getOrNull() ?: return@mapNotNull null
                if (cur.state == Wardrobe.READY || cur.wlk != l.wlk) null else record(l, now, old.createdAt)
            }
            if (recs.isEmpty()) null else BoxChange(recs)
        }
        Habits.refresh(c)
    }
}

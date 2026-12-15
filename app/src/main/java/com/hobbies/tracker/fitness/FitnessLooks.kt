package com.hobbies.tracker.fitness

import android.content.Context
import com.hobbies.tracker.habit.HabitIds
import com.hobbies.tracker.habit.HabitView
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.privatebox.BoxChange
import com.hobbies.tracker.privatebox.PrivateBox
import com.hobbies.tracker.privatebox.PrivateRecord
import com.hobbies.tracker.rpg.FitnessLook
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.LookPicture
import com.hobbies.tracker.rpg.PrivateLooks
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Wardrobe
import kotlinx.serialization.json.Json

/**
 * P5-05a (design §3.5, D202): the strength-stage looks, kept ONLY in the private box (record kind [FitnessLook.KIND], one
 * per identity version and stage, plus the box's own secret [KEY_KIND]). Like the rest of the fitness package (D161/D162
 * boundary) this file uses no generation, sync or logging: the generation code sees it only through [PrivateLooks], and
 * only as opaque job triggers `t<16 hex>` (made with the box secret, so the hero file can't recompute them).
 */
object FitnessLooks {
    const val KEY_KIND = "habit.fitkey"
    val KEY_ID: String get() = HabitIds.recordId("fitlook:key")
    private val KEY = Regex("^\\{\"k\":\"([0-9a-f]{64})\"\\}$")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private fun keyOf(body: String): String? = KEY.matchEntire(body)?.groupValues?.get(1)
    fun keyBody(key: String) = "{\"k\":\"$key\"}"
    fun boxKey(v: HabitView): String? = v.extra.firstOrNull { it.kind == KEY_KIND && it.id == KEY_ID && !it.deleted }?.let { keyOf(it.body) }

    /** A strength look's id, job token and record: all from the box key, so the same stage is always the same look and job. */
    fun look(key: String, hid: String, ver: Int, stage: Int, now: Long): FitnessLook {
        val t = FitnessLook.key(hid, ver, stage)
        return FitnessLook(Wardrobe.lookId(key, hid, ver, t), hid, ver, stage, Wardrobe.jobTrigger(key, hid, ver, t).drop(1), now)
    }

    /** This hero's strength looks ([hid]; null = every hero's, for the box's own bookkeeping only). */
    fun list(v: HabitView, hid: String?): List<FitnessLook> = all(v).filter { hid == null || it.hid == hid }

    private fun all(v: HabitView): List<FitnessLook> = v.extra.filter { it.kind == FitnessLook.KIND && !it.deleted }
        .mapNotNull { r -> runCatching { json.decodeFromString(FitnessLook.serializer(), r.body) }.getOrNull()?.takeIf { it.valid() } }

    private fun FitnessLook.valid() = Wardrobe.ID.matches(wlk) && hid.isNotEmpty() && FitnessLook.TOKEN.matches(token) && v >= 1 && stage in 1..5

    /** What the Hero page shows: only while the fitness habit is on (like its XP, D161); the records are kept when off. */
    fun shown(v: HabitView, hid: String): List<FitnessLook> = if (FitnessView.settings(v).on) list(v, hid) else emptyList()

    /** The READY fitness looks' ids (what may be worn by its opaque id). */
    fun privateIds(v: HabitView, hid: String): Set<String> = list(v, hid).filter { it.state == Wardrobe.READY }.map { it.wlk }.toSet()

    /**
     * The strength stages that get a look for version [ver]: claimed AFTER the wardrobe started and after the version was
     * approved (a stage already claimed then only sets the baseline build, no retro look; design §3.5, AC 8a).
     */
    fun stagesDue(v: HabitView, st: RpgState, ver: IdentityVersion): List<Int> {
        if (!Wardrobe.active(st)) return emptyList()
        val from = maxOf(st.wardrobe.from, ver.approvedAt)
        val have = list(v, st.identity.id).filter { it.v == ver.v }.map { it.stage }.toSet()
        return (1..5).filter { n -> v.claims[FitnessIds.muscle(n)]?.let { it.at >= from } == true && n !in have }
    }

    fun record(look: FitnessLook, now: Long, createdAt: Long = now) = PrivateRecord(
        HabitIds.recordId(FitnessLook.key(look.hid, look.v, look.stage)), FitnessLook.KIND, createdAt, now, false, json.encodeToString(FitnessLook.serializer(), look),
    )

    private fun newKey(): String = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** The bridge the wardrobe pump uses (errors are thrown to the caller, which logs them outside the private packages). */
    fun bridge(c: Context): PrivateLooks = object : PrivateLooks {
        override suspend fun plan(st: RpgState, ver: IdentityVersion, hid: String): List<String> {
            if (!PrivateBox.isOn(c)) return emptyList()
            Habits.refresh(c)
            val view = Habits.view.value
            // Only while the fitness habit is on: off = nothing new is asked (the kept looks wait).
            if (!FitnessView.settings(view).on) return emptyList()
            val now = System.currentTimeMillis()
            val due = stagesDue(view, st, ver)
            if (due.isNotEmpty()) {
                val made = newKey()
                PrivateBox.engine(c).change(null, HabitIds::isValid) { content ->
                    val live = content.records.filter { !it.deleted }
                    val oldKey = live.firstOrNull { it.id == KEY_ID && it.kind == KEY_KIND }?.let { keyOf(it.body) }
                    val key = oldKey ?: made
                    val have = live.map { it.id }.toSet()
                    val recs = due.map { record(look(key, hid, ver.v, it, now), now) }.filter { it.id !in have } +
                        listOfNotNull(if (oldKey == null) PrivateRecord(KEY_ID, KEY_KIND, now, now, false, keyBody(key)) else null)
                    if (recs.isEmpty()) null else BoxChange(recs)
                }
                Habits.refresh(c)
            }
            return list(Habits.view.value, hid).filter { it.v == ver.v && it.state == Wardrobe.PENDING }.map { "t${it.token}" }
        }

        override suspend fun attach(ver: IdentityVersion, hid: String, ready: Map<String, LookPicture>) {
            if (ready.isEmpty() || !PrivateBox.isOn(c)) return
            val now = System.currentTimeMillis()
            PrivateBox.engine(c).change(null, HabitIds::isValid) { content ->
                val recs = content.records.filter { it.kind == FitnessLook.KIND && !it.deleted }.mapNotNull { old ->
                    val cur = runCatching { json.decodeFromString(FitnessLook.serializer(), old.body) }.getOrNull() ?: return@mapNotNull null
                    val p = ready["t${cur.token}"]
                    if (cur.hid != hid || cur.v != ver.v || cur.state == Wardrobe.READY || p == null) null
                    else record(cur.copy(asset = p.asset, version = p.version, sha256 = p.sha256, state = Wardrobe.READY), now, old.createdAt)
                }
                if (recs.isEmpty()) null else BoxChange(recs)
            }
            Habits.refresh(c)
        }

        override fun readyCount(hid: String, v: Int): Int = list(Habits.view.value, hid).count { it.v == v && it.state == Wardrobe.READY }
    }
}

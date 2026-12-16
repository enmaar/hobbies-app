package com.hobbies.tracker.story

import android.content.Context
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/**
 * P6-01a, save-free part: the story engine ([StoryEngine]) on this phone's REAL hero and library, in memory only, behind
 * a switch that is off by default and can only be switched on in Hobbies Test. It never writes story.db, the hero, a
 * backup, the online row or the job queue, sends nothing and spends nothing (the mock writer is local, €0). A restart
 * forgets everything (the switch too). The save-chain turn of P6-01a replaces the in-memory canon with story.db writes
 * (after the D241 format bump), keeping this exact pass.
 *
 * - Base canon: a copy of this phone's story (if it has one), or an empty story started in memory at switch-on time.
 * - `scenesFrom` (D243): the switch-on time, so only big achievements from then on earn a scene; nothing for old history.
 * - [scenes]: the big-achievement scenes each pass unlocked (the P6-03 celebration reveal can collect it in Hobbies Test).
 */
object StoryShadow {
    /** The proof switch can only exist in Hobbies Test (the real app never runs the engine before the save-chain turn). */
    val allowed: Boolean get() = BuildConfig.IS_TEST

    /** A big-achievement scene the engine unlocked: what a reveal shows. Text is local; nothing here leaves the phone. */
    data class ShadowScene(
        val entId: String, val kind: String, val key: String, val templateKey: String, val text: String, val at: Long,
        /** Picture/panel asset ids (empty until P6-02 art exists). */
        val panels: List<String> = emptyList(),
        /** A plain, spoiler-safe description of the scene's picture (the template's panel line, filled in). */
        val alt: String = "",
    )

    data class Report(
        val on: Boolean = false,
        val passes: Int = 0,
        val titles: Int = 0,
        val planned: Int = 0,
        val prepared: Int = 0,
        val read: Int = 0,
        val owed: Int = 0,
        val stored: Int = 0,
        val refused: Int = 0,
        val scenes: Int = 0,
        val events: Int = 0,
        /** What the last pass alone planned and stored (a second pass over the same inputs: 0 and 0). */
        val lastPlanned: Int = 0,
        val lastStored: Int = 0,
        val valid: String = "ok",
        val error: String? = null,
    )

    private val lock = Mutex()
    @Volatile private var state = StoryState()
    @Volatile private var desk = StoryDesk.Desk()
    @Volatile private var scenesFrom = 0L
    private val _status = MutableStateFlow(Report())
    val status: StateFlow<Report> = _status.asStateFlow()
    private val _scenes = MutableStateFlow<List<ShadowScene>>(emptyList())
    /** Every scene unlocked since switch-on, oldest first. */
    val scenes: StateFlow<List<ShadowScene>> = _scenes.asStateFlow()

    val on: Boolean get() = _status.value.on

    /** The spoiler wall's view of the in-memory canon (the only way a screen reads it). */
    fun view(): StoryView = StoryRules.view(state)

    /**
     * A fingerprint of this phone's story.db (0 = none), for the device check that the shadow never writes it. A number
     * only: no story text leaves the story package (spoiler wall, `scripts/check-story-wall.sh`).
     */
    suspend fun storyDbFingerprint(c: Context): Int = if (!Story.exists(c)) 0 else runCatching { Story.readForBackup(c).hashCode() }.getOrDefault(-1)

    /** What the wall hides (locked fact names and texts), for the device check's leak test only. */
    internal fun hiddenTexts(): List<String> = DraftCheck.lockedPhrases(state)

    /**
     * Switch on (Hobbies Test only). [scenesFromOverride] lets a test hook count achievements from an earlier time (the
     * device check can't wait days for a streak); the real switch-on time otherwise.
     */
    suspend fun switchOn(c: Context, now: Long = System.currentTimeMillis(), scenesFromOverride: Long? = null): Boolean = lock.withLock {
        if (!allowed) return@withLock false
        val base = runCatching { Story.readForBackup(c) }.getOrNull() ?: StoryState()
        state = if (base.active) base else StoryRules.activate(base, scenesFromOverride?.coerceAtMost(now) ?: now)
        desk = StoryDesk.Desk()
        scenesFrom = scenesFromOverride ?: now
        _scenes.value = emptyList()
        _status.value = Report(on = true)
        true
    }

    suspend fun switchOff() = lock.withLock {
        state = StoryState(); desk = StoryDesk.Desk(); scenesFrom = 0L
        _scenes.value = emptyList(); _status.value = Report()
    }

    /**
     * One engine pass over the real hero and library. Never during a restore. Errors become a fixed code in [status]
     * (a decoder or database message could quote story text).
     */
    suspend fun run(c: Context, now: Long = System.currentTimeMillis()): Report = lock.withLock {
        val cur = _status.value
        if (!cur.on || !allowed) return@withLock cur
        if (com.hobbies.tracker.backup.RestoreGuard.active) return@withLock cur
        val next = try {
            val hero = c.rpgStore.state.value
            val snap = c.repo.snapshotNow()
            val items = snap.items
            val firstLog = HashMap<java.time.LocalDate, Long>()
            for (l in snap.logs) { val d = snap.gameDayOf(l.at); val old = firstLog[d]; if (old == null || l.at < old) firstLog[d] = l.at }
            val zone = ZoneId.systemDefault()
            val streak = SceneEvents.StreakDays(snap.activeDays, snap.pauseDays, snap.savedDays, snap.freeze,
                snap.gameDayOf(now), firstLog, dayStart = { d -> d.atTime(4, 0).atZone(zone).toInstant().toEpochMilli() })
            val events = SceneEvents.of(hero, streak)
            val seen = items.mapNotNull { i -> StoryRules.position(i)?.let { Frontier(i.id, hero.stable.runs[i.id.toString()]?.run ?: 1, it) } }
            val arcTitles = state.arcs.mapNotNull { it.itemId }.toSet()
            val titles = StoryEngine.titlesToPlan(items.filter { it.status == Status.ACTIVE }.map { it.id }, arcTitles, MAX_TITLES)
            val names = items.associate { it.id to it.title }
            val inp = StoryEngine.Inputs(
                triggers = StoryRules.triggers(hero), events = events, scenesFrom = scenesFrom, seen = seen, titles = titles,
                hero = hero.name.ifBlank { "the hero" },
                companion = hero.stable.companions.values.maxByOrNull { it.born }?.name?.ifBlank { null } ?: "the companion",
                companionOf = { id -> hero.stable.companions[id.toString()]?.name?.ifBlank { null } },
                titleName = { id -> names[id].orEmpty() }, now = now,
            )
            val p = StoryEngine.pass(state, desk, inp, StoryEngine.MockStoryWriter) { kind -> Ids.minted(kind) }
            state = p.state; desk = p.desk
            val fresh = p.scenes().mapNotNull { (u, n) ->
                val e = state.ent(u.ent) ?: return@mapNotNull null
                val key = e.id.removePrefix("${StoryRules.ENT}:")
                val tpl = SceneEvents.template(e.trigger, key)
                ShadowScene(e.id, e.trigger, key, tpl, n.text, u.at, n.assets, SceneTexts.alt(tpl, inp.hero, SceneEvents.itemOf(key)?.let(inp.companionOf) ?: inp.companion))
            }
            if (fresh.isNotEmpty()) _scenes.value = _scenes.value + fresh
            summary(cur, p, titles.size, events.size)
        } catch (e: StoryError) { cur.copy(error = e.code) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { cur.copy(error = "io") }
        _status.value = next
        next
    }

    /** Titles planned ahead per pass, at most (a big library plans its first ones; the rest follows as they start). */
    const val MAX_TITLES = 6

    private fun summary(cur: Report, p: StoryEngine.Pass, titles: Int, events: Int): Report {
        val s = p.state
        val v = StoryRules.view(s)
        return cur.copy(
            passes = cur.passes + 1, titles = titles,
            planned = s.nodes.count { it.state == StoryRules.PLANNED },
            prepared = s.nodes.count { it.state == StoryRules.PREPARED },
            read = s.nodes.count { StoryRules.unlocked(it) }, owed = v.owed,
            stored = cur.stored + p.stored, refused = cur.refused + p.refused,
            scenes = v.nodes.count { it.kind == "SCENE" }, events = events, lastPlanned = p.planned, lastStored = p.stored,
            valid = StoryRules.problem(s) ?: "ok", error = null,
        )
    }
}

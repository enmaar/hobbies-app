package com.hobbies.tracker.story

import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import java.time.ZoneId

/**
 * P6-01a: what one engine pass reads from the phone (the real hero, the library and the streak days), gathered before
 * the story lock is taken, then turned into [StoryEngine.Inputs] for a canon. Used by the in-memory shadow
 * ([StoryShadow]) and by the stored engine ([Story.reconcile], D447), so both run the exact same pass.
 */
internal class StoryInputs private constructor(
    private val hero: RpgState,
    private val items: List<Item>,
    private val events: List<SceneTriggers.Event>,
    private val now: Long,
    /** D1050: each title's sessions (time and kind only), for the story pages along the way. */
    private val logs: Map<Long, List<StoryPages.Log>> = emptyMap(),
) {
    /** The inputs for [s] (its arcs decide which finished titles stay planned). [scenesFrom] = the D243 clock to use. */
    fun of(s: StoryState, scenesFrom: Long): StoryEngine.Inputs {
        val seen = items.mapNotNull { i -> StoryRules.position(i)?.let { Frontier(i.id, hero.stable.runs[i.id.toString()]?.run ?: 1, it) } }
        val arcTitles = s.arcs.mapNotNull { it.itemId }.toSet()
        val arcItem = s.arcs.associate { it.id to it.itemId }
        val owed = s.ents.filter { it.state == StoryRules.OWED || it.state == StoryRules.BOUND }.mapNotNull { arcItem[it.arc] }.toSet()
        val titles = StoryEngine.titlesToPlan(items.filter { it.status == Status.ACTIVE }.map { it.id }, arcTitles, StoryShadow.MAX_TITLES, owed)
        val names = items.associate { it.id to it.title }
        // D1050: pages along the way, from the story's own stored frontier (s) to the position logged now.
        // A page is dated at a session, and the story never grants anything before its own start (storyFrom): count pages
        // from the later of the two clocks (found by the PAGES device check: a scene clock set to "all" counted old sessions,
        // so the opening page was dated before the story began and silently skipped).
        val pageFrom = if (scenesFrom > 0) maxOf(scenesFrom, s.storyFrom) else 0L
        val pages = items.flatMap { i ->
            val tr = hero.stable.runs[i.id.toString()]
            val run = tr?.run ?: 1
            val imported = com.hobbies.tracker.importx.Imports.isImported(i)
            // A marker that can't be read counts as imported now (nothing of that run pays, D720).
            val importedAt = if (!imported) null else com.hobbies.tracker.importx.Imports.baseOf(i)?.t ?: Long.MAX_VALUE
            val paged = s.ents.any { it.trigger == StoryPages.KIND && it.id.startsWith("${StoryRules.ENT}:${StoryPages.KIND}:${i.id}:$run:s") }
            StoryPages.triggers(i, run, tr?.runStart ?: 0, logs[i.id].orEmpty(), s.frontier(i.id, run), StoryRules.position(i), pageFrom, now,
                importedAt = importedAt, sessionPaged = paged)
        }
        val byId = items.associateBy { it.id }
        return StoryEngine.Inputs(
            triggers = StoryRules.triggers(hero) + pages, events = events, scenesFrom = scenesFrom, seen = seen, titles = titles,
            // ChatGPT F02: a title that is gone (deleted, or dormant again) still gets nodes for the pages it earned (0 more).
            pages = titles.associateWith { id -> byId[id]?.let { StoryPages.pageCount(it) } ?: 0 },
            hero = heroName(),
            companion = hero.stable.companions.values.maxByOrNull { it.born }?.name?.ifBlank { null } ?: "the companion",
            companionOf = { id -> hero.stable.companions[id.toString()]?.name?.ifBlank { null } },
            titleName = { id -> names[id].orEmpty() }, now = now,
        )
    }

    fun heroName(): String = hero.name.ifBlank { "the hero" }

    companion object {
        suspend fun gather(c: Context, now: Long): StoryInputs {
            val hero = c.rpgStore.state.value
            val snap = c.repo.snapshotNow()
            val firstLog = HashMap<java.time.LocalDate, Long>()
            for (l in snap.logs) { val d = snap.gameDayOf(l.at); val old = firstLog[d]; if (old == null || l.at < old) firstLog[d] = l.at }
            val zone = ZoneId.systemDefault()
            val streak = SceneEvents.StreakDays(snap.activeDays, snap.pauseDays, snap.savedDays, snap.freeze,
                snap.gameDayOf(now), firstLog, dayStart = { d -> d.atTime(4, 0).atZone(zone).toInstant().toEpochMilli() })
            // P7-08 (D720): dormant imported history moves no story frontier and plans no title.
            val items = com.hobbies.tracker.importx.Imports.awake(snap.items, snap.logs)
            val awake = items.map { it.id }.toSet()
            val pageLogs = snap.logs.filter { it.itemId in awake }.groupBy({ it.itemId }, { StoryPages.Log(it.at, it.kind) })
            return StoryInputs(hero, items, SceneEvents.of(hero, streak), now, pageLogs)
        }
    }
}

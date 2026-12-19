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
) {
    /** The inputs for [s] (its arcs decide which finished titles stay planned). [scenesFrom] = the D243 clock to use. */
    fun of(s: StoryState, scenesFrom: Long): StoryEngine.Inputs {
        val seen = items.mapNotNull { i -> StoryRules.position(i)?.let { Frontier(i.id, hero.stable.runs[i.id.toString()]?.run ?: 1, it) } }
        val arcTitles = s.arcs.mapNotNull { it.itemId }.toSet()
        val titles = StoryEngine.titlesToPlan(items.filter { it.status == Status.ACTIVE }.map { it.id }, arcTitles, StoryShadow.MAX_TITLES)
        val names = items.associate { it.id to it.title }
        return StoryEngine.Inputs(
            triggers = StoryRules.triggers(hero), events = events, scenesFrom = scenesFrom, seen = seen, titles = titles,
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
            return StoryInputs(hero, com.hobbies.tracker.importx.Imports.awake(snap.items, snap.logs), SceneEvents.of(hero, streak), now)
        }
    }
}

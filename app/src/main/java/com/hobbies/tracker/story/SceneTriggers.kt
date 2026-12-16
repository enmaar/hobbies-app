package com.hobbies.tracker.story

import java.time.LocalDate

/**
 * P6-01 proof (P6-01p, D173/D243): which big achievements earn a short scene, as story [Trigger]s for
 * [StoryRules.reconcile]. Pure, over plain inputs (the real build reads them from the hero). Only level-ups, silver and
 * gold streak tiers, raid clears and companion evolutions; never a fitness, prayer or other private habit milestone
 * (D174 wins over D173's gym example: there is no input for one). Nothing before [scenesFrom] counts (old history gets
 * no scenes, B40-T01). The trigger id is stable, so the same event always owes the same one scene; an event that is
 * taken back (Undo) comes back as not live, so an unread scene is withdrawn.
 */
object SceneTriggers {
    /** One of the hero's recorded big events. [key] = its stable id (`level:<N>`, `raid:<monday>`, an evolution id). */
    data class Event(val kind: String, val key: String, val at: Long)

    const val LEVEL = "level"; const val RAID = "raid"; const val EVOLVE = "evolve"; const val STREAK = "streak"
    /** Tiers that earn a scene (bronze is too common to earn one). */
    val SCENE_TIERS = listOf(com.hobbies.tracker.rpg.DayWins.Tier.SILVER, com.hobbies.tracker.rpg.DayWins.Tier.GOLD)

    /**
     * Streak tier events from the game days that counted, with the time each day counted. One event per tier per streak,
     * keyed by the streak's first game day: `streak:<tier>:<first day>`; a streak that is broken and rebuilt earns again.
     */
    fun streakEvents(days: Map<LocalDate, Long>): List<Event> {
        val out = mutableListOf<Event>()
        var start: LocalDate? = null; var prev: LocalDate? = null; var len = 0
        for ((d, at) in days.toSortedMap()) {
            if (prev == null || d != prev.plusDays(1)) { start = d; len = 0 }
            len++; prev = d
            SCENE_TIERS.firstOrNull { it.days == len }?.let { out += Event(STREAK, "$STREAK:${it.name.lowercase()}:$start", at) }
        }
        return out
    }

    /**
     * The scene triggers now: [events] that exist (live), plus [seenBefore] ids that no longer exist (taken back: not
     * live). Each scene goes to the main arc as class `scene`.
     */
    fun triggers(events: List<Event>, scenesFrom: Long, seenBefore: Set<String> = emptySet()): List<Trigger> {
        if (scenesFrom <= 0) return emptyList()
        val live = events.filter { it.at >= scenesFrom && it.kind in setOf(LEVEL, RAID, EVOLVE, STREAK) && it.key.startsWith(it.kind + ":") }
            .distinctBy { it.key }
        // An event whose key can't spell a D128 id is dropped (never a second spelling of one event).
        val out = live.mapNotNull { e -> Trigger(e.kind, e.key.removePrefix(e.kind + ":").split(':'), StoryRules.MAIN, StoryRules.SCENE, e.at, true)
            .takeIf { t -> runCatching { t.entId }.isSuccess } }
        // P6-01a review (A F1): "gone" = no such event at all. An event that still exists but now carries an earlier time
        // (a ledger fold gives time 0) is not taken back: its entitlement is left as it is.
        val gone = seenBefore - events.map { it.key }.toSet()
        return (out + gone.mapNotNull { k ->
            val kind = k.substringBefore(':')
            if (kind !in setOf(LEVEL, RAID, EVOLVE, STREAK)) null else Trigger(kind, k.removePrefix("$kind:").split(':'), StoryRules.MAIN, StoryRules.SCENE, scenesFrom, false)
                .takeIf { t -> runCatching { t.entId }.isSuccess }
        }).sortedWith(compareBy({ it.at }, { it.entId }))
    }
}

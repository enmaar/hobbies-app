package com.hobbies.tracker.story

import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.RpgState
import java.time.LocalDate
import java.time.temporal.IsoFields

/**
 * P6-01a (D173/D243): the real big-achievement events of this hero, as [SceneTriggers.Event]s. Pure; reads only what
 * the hero already recorded (claimed reward ids, the audit ledger's times, companion forms) and the game days the
 * streak counts. Never a fitness, prayer or other private habit input (D174): this function has none.
 *
 * - Level-up: claim `level:<N>` (N ≥ 2), its time from the ledger entry that paid it. Live while the claim stands.
 * - Raid clear: claim `raid:<monday>`, its time from the ledger. Live while the claim stands.
 * - Companion evolution: every non-baseline form a companion reached (`evolve:<item>:<form>`, form ≥ 1). A form once
 *   reached stays (P5-08a), so it is always live.
 * - Streak tier: silver (7) and gold (30) days in a row, once per tier per streak, keyed by the streak's first game day
 *   (`streak:<tier>:<first day>`). Counted like the app's streak ([com.hobbies.tracker.data.Snapshot.bestStreak]):
 *   a logged day counts, a break day neither counts nor breaks, a day a freeze saved counts, one missed day a week can be
 *   frozen. An Undo that takes the 7th day away makes the event disappear, so an unread scene is withdrawn.
 *
 * A reward whose ledger time is unknown (folded or older than the ledger) gets time 0, so it is before any `scenesFrom`
 * and earns nothing (old history only becomes the prologue, B40-T01).
 */
object SceneEvents {
    /** The streak inputs (the same sets the Stats screen counts with). [firstLogAt] = the first log's time on a game day. */
    data class StreakDays(
        val active: Set<LocalDate>,
        val pause: Set<LocalDate> = emptySet(),
        val saved: Set<LocalDate> = emptySet(),
        val freeze: Boolean = true,
        val today: LocalDate,
        val firstLogAt: Map<LocalDate, Long> = emptyMap(),
        /** Start of a game day as epoch millis (for a tier reached on a day without a log: a frozen or saved day). */
        val dayStart: (LocalDate) -> Long,
    )

    fun of(hero: RpgState, streak: StreakDays?): List<SceneTriggers.Event> {
        val times = HashMap<String, Long>()
        for (e in hero.ledger.entries) if (e.link == null && (e.ref.startsWith("level:") || e.ref.startsWith("raid:"))) times.putIfAbsent(e.ref, e.at)
        val out = mutableListOf<SceneTriggers.Event>()
        for (id in hero.claimed) {
            when {
                id.startsWith("level:") -> id.removePrefix("level:").toIntOrNull()?.takeIf { it >= 2 && id == "level:$it" }
                    ?.let { out += SceneTriggers.Event(SceneTriggers.LEVEL, id, times[id] ?: 0L) }
                id.startsWith("raid:") -> runCatching { LocalDate.parse(id.removePrefix("raid:")) }.getOrNull()
                    ?.takeIf { id == "raid:$it" }?.let { out += SceneTriggers.Event(SceneTriggers.RAID, id, times[id] ?: 0L) }
            }
        }
        for ((key, c) in hero.stable.companions) {
            val item = key.toLongOrNull()?.takeIf { it > 0 && it == c.item } ?: continue
            for (e in c.evos) if (!e.base && e.form in 1 until Companions.FORMS)
                out += SceneTriggers.Event(SceneTriggers.EVOLVE, "${SceneTriggers.EVOLVE}:$item:${e.form}", e.at)
        }
        if (streak != null) out += streakEvents(streak)
        return out.distinctBy { it.key }.sortedWith(compareBy({ it.at }, { it.key }))
    }

    /**
     * The scene template of a real event. A real companion's forms count 0..[Companions.FORMS]-1 (the proof's keys
     * counted 2..4), so: the final form gets the final scene, the one before it the storm, the first the night change
     * (each form more epic, D314). Everything else: [SceneTexts.pick].
     */
    fun template(kind: String, key: String): String {
        if (kind != SceneTriggers.EVOLVE) return SceneTexts.pick(kind, key)
        val form = key.substringAfterLast(':').toIntOrNull() ?: 1
        return when {
            form >= Companions.FORMS - 1 -> "scene.evolve.final"
            form == Companions.FORMS - 2 -> "scene.evolve.3"
            else -> "scene.evolve.2"
        }
    }

    /** The title item of an evolution key (`evolve:<item>:<form>`), or null. */
    fun itemOf(key: String): Long? = key.split(':').takeIf { it.size == 3 && it[0] == SceneTriggers.EVOLVE }?.get(1)?.toLongOrNull()

    /** Silver/gold streak events, walking every game day from the first logged one to today (as `bestStreak` does). */
    fun streakEvents(s: StreakDays): List<SceneTriggers.Event> {
        val first = s.active.minOrNull() ?: return emptyList()
        val out = mutableListOf<SceneTriggers.Event>()
        var run = 0; var start: LocalDate? = null
        val used = mutableSetOf<Int>()
        var d = first
        fun week(x: LocalDate) = x.get(IsoFields.WEEK_BASED_YEAR) * 100 + x.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        val logged = s.active.sorted()
        // A tier reached on a day without a log (frozen or saved) is known once the next day is logged (review L2):
        // the first log of that day, or the day's own start if nothing came after it yet.
        fun confirmedAt(day: LocalDate): Long = s.firstLogAt[day]
            ?: logged.firstOrNull { it.isAfter(day) }?.let { s.firstLogAt[it] ?: s.dayStart(it) } ?: s.dayStart(day)
        fun count(day: LocalDate) {
            if (run == 0) start = day
            run++
            SceneTriggers.SCENE_TIERS.firstOrNull { it.days == run }?.let {
                out += SceneTriggers.Event(SceneTriggers.STREAK, "${SceneTriggers.STREAK}:${it.name.lowercase()}:$start", confirmedAt(day))
            }
        }
        while (!d.isAfter(s.today)) {
            when {
                d in s.active -> count(d)
                d in s.pause -> {}
                d in s.saved -> count(d)
                s.freeze && run > 0 && d.plusDays(1) in s.active && week(d) !in used -> { used += week(d); count(d) }
                else -> { run = 0; start = null; used.clear() }
            }
            d = d.plusDays(1)
        }
        return out
    }
}

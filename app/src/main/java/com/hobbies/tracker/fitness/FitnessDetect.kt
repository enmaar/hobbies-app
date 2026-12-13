package com.hobbies.tracker.fitness

import com.hobbies.tracker.privatebox.BoxResult
import java.time.LocalDate

/**
 * P4-16 (D162 §3.2 V6): one automatic-detection event and the detection cleanup, without Android, so the order of
 * "read the box, wait for a location reading, write" is unit-tested. [FitnessApp] only adds the system alerts and alarms.
 */
object FitnessDetect {
    /** What the caller does with the stay alarm of the spot after the event. */
    sealed class Alarm {
        data class Set(val at: Long) : Alarm()
        object Cancel : Alarm()
    }

    data class Outcome(val code: String, val alarm: Alarm? = null, val removeAlert: Boolean = false)

    /**
     * One event ([kind] = enter | exit | alarm) for [spotId]. [autoOk] says whether automatic detection is allowed with
     * these settings at this moment; [read] takes one fresh reading for the spot (null = no fix).
     */
    suspend fun event(store: FitnessStore, spotId: String, kind: String, now: () -> Long, today: () -> LocalDate, zone: String,
                      autoOk: (FitnessSettings, Long) -> Boolean, read: suspend (Spot) -> Presence.Reading?): Outcome {
        val v = store.fresh(today()) ?: return Outcome("error")
        val s = v.settings
        if (!autoOk(s, now())) return Outcome("inactive", Alarm.Cancel, removeAlert = true)
        val spot = s.spots.firstOrNull { it.id == spotId } ?: run {
            store.presence(spotId, null, today())
            return Outcome("nospot", Alarm.Cancel, removeAlert = true)
        }
        val old = v.presence[spotId]
        val next = when (kind) {
            "enter" -> Presence.onEnter(old, spotId, now(), zone)
            "exit" -> Presence.onExit(old, now(), read(spot))
            else -> Presence.onAlarm(old, now(), read(spot))
        }
        return when (next) {
            is Presence.Next.Count -> {
                val p = old!!
                val r = store.visit(next.day, "auto", p.zone, p.enteredAt + Presence.STAY_MS, maxOf(next.day, today()), null, reconcileToday = today())
                store.presence(spotId, null, today())
                Outcome("count:${r.code}", Alarm.Cancel)
            }
            is Presence.Next.Wait -> { store.presence(spotId, next.body, today()); Outcome("wait", Alarm.Set(next.at)) }
            Presence.Next.Close -> { store.presence(spotId, null, today()); Outcome("close", Alarm.Cancel) }
            Presence.Next.Ignore -> Outcome("ignore")
        }
    }

    /**
     * Detection cleanup decided on [seen] (the box as the caller read it): every open stay record is closed and, with
     * [wipe], automatic detection is switched off and the gym spots are removed. Returns the spot ids whose alerts and
     * alarms the caller removes (empty = nothing was cleaned).
     */
    suspend fun cleanup(store: FitnessStore, seen: FitnessView, wipe: Boolean, today: LocalDate): Pair<BoxResult, List<String>> {
        val ids = (seen.settings.spots.map { it.id } + seen.presence.keys).distinct()
        seen.presence.keys.forEach { store.presence(it, null, today) }
        val r = if (wipe) store.editSettings(null, today) { x -> x.copy(auto = false, testUntil = null, spots = emptyList()) }
            else BoxResult.ok("closed")
        return r to ids
    }
}

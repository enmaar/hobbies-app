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
            if (v.presence[spotId] != null) store.detect(spotId, v, Presence.Next.Close, { true }, today(), today(), requireSpot = false)
            return Outcome("nospot", Alarm.Cancel, removeAlert = true)
        }
        val old = v.presence[spotId]
        // The reading is taken here, with no box lock held; the write below checks the box is still as read (closeout F01).
        // P7-09 BAT-1/BAT-2: read the location only when the decision depends on it (never for a pass-by or a stale stay).
        val reading = if (Presence.needsReading(kind, old, now())) read(spot) else null
        val next = when (kind) {
            "enter" -> Presence.onEnter(old, spotId, now(), zone)
            "exit" -> Presence.onExit(old, now(), reading)
            else -> Presence.onAlarm(old, now(), reading)
        }
        if (next == Presence.Next.Ignore) return Outcome("ignore")
        val day = (next as? Presence.Next.Count)?.day
        val r = store.detect(spotId, v, next, { autoOk(it, now()) }, visitToday = day?.let { maxOf(it, today()) } ?: today(), today = today())
        if (!r.ok) {
            // Something newer decided (restore, switch, removed spot, newer stay): it handles its own alarms and alerts.
            if (r.code == FitnessStore.STALE || r.code == "BOX-E46" || r.code == "BOX-OFF") return Outcome("stale")
            // The write failed: the stay is kept (nothing used up) and checked again soon (closeout F03), more and more
            // slowly and not forever (P7-09 BAT-1): after a day the alarm stops; the next re-arm tries once more.
            val at = Presence.retryAt(old?.enteredAt ?: now(), now()) ?: return Outcome("retry-stopped:${r.code}", Alarm.Cancel)
            return Outcome("retry:${r.code}", Alarm.Set(at))
        }
        return when (next) {
            is Presence.Next.Count -> Outcome("count:${r.code}", Alarm.Cancel)
            is Presence.Next.Wait -> Outcome("wait", Alarm.Set(next.at))
            else -> Outcome("close", Alarm.Cancel)
        }
    }

    /**
     * Detection cleanup decided on [seen] (the box as the caller read it): every open stay record is closed and, with
     * [wipe], automatic detection is switched off and the gym spots are removed. Returns the spot ids whose alerts and
     * alarms the caller removes (empty = nothing was cleaned).
     */
    suspend fun cleanup(store: FitnessStore, seen: FitnessView, wipe: Boolean, today: LocalDate): Pair<BoxResult, List<String>> {
        val r = store.endDetection(seen, wipe, today)
        // Only a cleanup that holds on the box as it is now removes alerts (closeout F02: never those of a restored box).
        return r to (if (r.ok) (seen.settings.spots.map { it.id } + seen.presence.keys).distinct() else emptyList())
    }
}

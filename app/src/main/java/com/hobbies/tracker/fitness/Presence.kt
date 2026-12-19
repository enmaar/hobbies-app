package com.hobbies.tracker.fitness

import com.hobbies.tracker.data.DayRules
import java.time.LocalDate
import java.time.ZoneId

/**
 * P4-16 (D162 §3.2 V6): automatic stay detection as pure rules (no Android), so every edge is unit-tested. Android's
 * proximity events and alarms only WAKE this up; a visit is counted only after a FRESH location reading confirms the phone
 * is still inside the circle at least [STAY_MS] after it entered. A late, missing or duplicated event therefore never
 * counts a pass-by.
 */
object Presence {
    const val RADIUS_M = 120f
    /** Owner choice (numbers card): 30 minutes. */
    const val STAY_MS = 30 * 60_000L
    const val RETRY_MS = 10 * 60_000L
    const val JITTER_MS = 5 * 60_000L
    const val EXPIRY_MS = 4 * 60 * 60_000L
    /** P7-09 BAT-1: a write that keeps failing is retried more and more slowly, at most this far apart ... */
    const val RETRY_MAX_MS = 2 * 60 * 60_000L
    /** ... and given up this long after the stay began (the stay record stays; the next re-arm closes it, no reading). */
    const val RETRY_GIVE_UP_MS = 24 * 60 * 60_000L
    /** One-tap check (V2): a reading counts within this distance and accuracy. */
    const val CHECK_RADIUS_M = 150.0
    const val CHECK_ACCURACY_M = 100f
    /** A reading used for "Save this spot" must be at least this precise. */
    const val SAVE_ACCURACY_M = 30f

    /** One location reading, already reduced to what the rules need (the position itself never leaves memory). */
    data class Reading(val inside: Boolean, val accuracyOk: Boolean, val mock: Boolean) {
        val confirmsInside get() = inside && accuracyOk && !mock
        /** Clearly outside: an accurate, real reading outside the circle. */
        val confirmsOutside get() = !inside && accuracyOk && !mock
    }

    sealed class Next {
        /** Count the visit of game day [day], then close the stay record. */
        data class Count(val day: LocalDate) : Next()
        /** Keep the stay record (with [body]) and wake again at [at]. */
        data class Wait(val body: PresenceBody, val at: Long) : Next()
        /** Close the stay record without a visit. */
        object Close : Next()
        /** Nothing to change. */
        object Ignore : Next()
    }

    /** The game day a stay counts for: the day of the moment it reached [STAY_MS]. */
    fun dayOf(p: PresenceBody): LocalDate =
        DayRules.gameDay(p.enteredAt + STAY_MS, DayRules.zoneOf(p.zone, ZoneId.systemDefault()))

    /** Android says the phone ENTERED [spot]'s circle at [now]. */
    fun onEnter(old: PresenceBody?, spot: String, now: Long, zone: String): Next {
        if (old != null && now - old.enteredAt < EXPIRY_MS) {
            // Back within the jitter time after a pending exit: the stay goes on (entered-at kept). Otherwise a duplicate.
            return if (old.pendingExit != null && now - old.pendingExit <= JITTER_MS) Next.Wait(old.copy(pendingExit = null), old.enteredAt + STAY_MS)
                else if (old.pendingExit != null) Next.Wait(PresenceBody(spot, now, zone), now + STAY_MS)
                else Next.Ignore
        }
        return Next.Wait(PresenceBody(spot, now, zone), now + STAY_MS)
    }

    /** Android says the phone LEFT the circle; [r] is the fresh reading taken for it (null = no fix). */
    fun onExit(old: PresenceBody?, now: Long, r: Reading?): Next {
        old ?: return Next.Ignore
        if (r?.confirmsInside == true) return Next.Ignore // jitter: still inside
        return Next.Wait(old.copy(pendingExit = old.pendingExit ?: now), now + JITTER_MS)
    }

    /** The alarm for [old] rang at [now]; [r] is the fresh reading (null = no fix). */
    fun onAlarm(old: PresenceBody?, now: Long, r: Reading?): Next {
        old ?: return Next.Ignore
        if (now - old.enteredAt > EXPIRY_MS) return Next.Close
        // Closeout F04: after the exit grace the stay can't be shown to be continuous: inside again = a NEW stay from now.
        if (old.pendingExit != null && now - old.pendingExit >= JITTER_MS)
            return if (r?.confirmsInside == true) Next.Wait(PresenceBody(old.spot, now, old.zone), now + STAY_MS) else Next.Close
        if (r == null || (!r.confirmsInside && !r.confirmsOutside)) return Next.Wait(old, minOf(now + inconclusiveWait(old.enteredAt, now), old.enteredAt + EXPIRY_MS))
        if (r.confirmsOutside) return Next.Close
        // A confirmed reading inside: counts once the stay reached its time (measured to THIS reading, never to a callback).
        return if (now >= old.enteredAt + STAY_MS) Next.Count(dayOf(old)) else Next.Wait(old.copy(pendingExit = null), old.enteredAt + STAY_MS)
    }

    /**
     * P7-09 BAT-1 (DEFERRED "Closeout B L1"): when to try again after a failed write for a stay that began at [enteredAt],
     * or null to stop. Every 10 minutes while the stay can still count; after that the wait grows with the time already
     * spent (about doubling each try, at most [RETRY_MAX_MS]); after [RETRY_GIVE_UP_MS] no alarm at all. Decided from
     * [enteredAt] alone, so no counter is stored (no save-format change).
     */
    fun retryAt(enteredAt: Long, now: Long): Long? {
        val age = now - enteredAt
        if (age >= RETRY_GIVE_UP_MS) return null
        val wait = if (age <= EXPIRY_MS) RETRY_MS else (age - EXPIRY_MS).coerceIn(RETRY_MS, RETRY_MAX_MS)
        return now + wait
    }

    /**
     * P7-09 BAT-3: the wait after a reading that couldn't decide (no fix, or not accurate enough: often indoors). Every
     * 10 minutes during the first hour after the stay reached its time (the visit counts on the day it began anyway), then
     * every 30 minutes until the stay expires: at most about 12 readings instead of 24 for one long inconclusive stay.
     */
    fun inconclusiveWait(enteredAt: Long, now: Long): Long =
        if (now - enteredAt <= STAY_MS + 60 * 60_000L) RETRY_MS else 3 * RETRY_MS

    /**
     * P7-09 BAT-3: the providers tried, in order. In the background (automatic detection) the GPS is left out when the
     * fused provider is there (fused uses the GPS itself when it needs to); without fused, everything as before.
     */
    fun providersFor(enabled: List<String>, background: Boolean): List<String> =
        if (background && "fused" in enabled) enabled.filter { it != "gps" } else enabled

    /**
     * P7-09 BAT-1/BAT-2: does the decision for this event need a location reading at all? No for an exit or alarm without
     * an open stay (driving past a spot) and for an alarm on a stay past [EXPIRY_MS] (it closes whatever the reading says).
     */
    fun needsReading(kind: String, old: PresenceBody?, now: Long): Boolean = when (kind) {
        "enter" -> false
        else -> old != null && (kind == "exit" || now - old.enteredAt <= EXPIRY_MS)
    }

    /** Metres between two points (haversine; good to well under a metre at these distances). */
    fun distance(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2).let { it * it } + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** The one-tap check (V2): checked when real, accurate enough and close enough to ANY saved spot. */
    fun checks(spots: List<Spot>, lat: Double, lng: Double, accuracy: Float, mock: Boolean): Boolean =
        !mock && accuracy <= CHECK_ACCURACY_M && spots.any { distance(it.lat, it.lng, lat, lng) <= CHECK_RADIUS_M }

    /** An automatic-detection reading for [spot] (inside its circle). */
    fun reading(spot: Spot, lat: Double, lng: Double, accuracy: Float, mock: Boolean): Reading =
        Reading(distance(spot.lat, spot.lng, lat, lng) <= RADIUS_M, accuracy <= CHECK_ACCURACY_M, mock)
}

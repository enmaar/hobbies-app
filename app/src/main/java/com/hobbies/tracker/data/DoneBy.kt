package com.hobbies.tracker.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * D972 (owner pick 9, 2026-12-24): "Done by 22:54" instead of making you work out "24 min" yourself. The clock time the
 * next episode of a show ends if you start it now, so you see at a glance whether it still fits before sleep. Only for
 * anime and series with a next episode: your episode length, else the looked-up one, else the type's usual length. Display only, nothing is saved.
 */
object DoneBy {
    private val HM = DateTimeFormatter.ofPattern("HH:mm")

    /** Minutes of the next step, or null when this title has no episode to start. */
    fun minutes(i: Item): Int? {
        if (i.type != MediaType.ANIME && i.type != MediaType.SERIES) return null
        if (i.status != Status.ACTIVE) return null
        if (ProgressView.of(i).next == null) return null
        return (Durations.episodeMinutes(i) ?: i.type.defaultMinutes).takeIf { it in 1..600 }
    }

    /** "22:54": when the next episode ends if it starts at [now]. */
    fun clock(i: Item, now: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
        val m = minutes(i) ?: return null
        return HM.format(Instant.ofEpochMilli(now + m * 60_000L).atZone(zone))
    }

    /** "Done by 22:54", or null. */
    fun line(i: Item, now: Long, zone: ZoneId = ZoneId.systemDefault()): String? = clock(i, now, zone)?.let { "Done by $it" }
}

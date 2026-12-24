package com.hobbies.tracker.data

import android.content.Context
import kotlin.math.roundToInt

/**
 * Fresh-eyes idea 5 (D984-D987): the forgotten timer. Builds on D966 (a timer over 6 hours is asked about before saving).
 * - After 3 hours (from the start, or from the last "Still playing" tap) the timer note quietly turns into
 *   "Still playing?" (no sound, no buzz).
 * - When a timer stops more than 4 hours after the start / the last "Still playing" tap (the quiet note went unanswered
 *   for an hour), it is asked about first, like D966: save the measured time, save "about X" (the time you were last known
 *   to be playing, or your usual session for this title), type the real time, or stop without saving.
 * The "Still playing" taps are phone-only (SharedPreferences "timer_nudge", keyed by the timer's start), never in a
 * backup, sync or the save format; what is finally saved is one normal timer session, as before.
 */
object TimerNudge {
    const val AFTER_MINUTES = 3 * 60
    /** D985: Stop asks once the quiet note went unanswered for an hour (a normal long session isn't questioned). */
    const val ASK_AT_STOP_MINUTES = 4 * 60
    private const val MIN = 60_000L

    /** The last moment the owner was known to be busy: the start, or the newest "Still playing" tap of this timer. */
    fun lastSure(start: Long, sureAt: Long?): Long = maxOf(start, sureAt ?: start)

    /** When the quiet "Still playing?" note is due. */
    fun dueAt(start: Long, sureAt: Long?): Long = lastSure(start, sureAt) + AFTER_MINUTES * MIN

    /** D985: stopping now needs the question (more than 4 hours since the last sign of play). D966's 6 hours still applies. */
    fun askAtStop(start: Long, sureAt: Long?, now: Long): Boolean = now - lastSure(start, sureAt) > ASK_AT_STOP_MINUTES * MIN

    /**
     * D986: the "about X" offer, in minutes, or null when it wouldn't be shorter than the measured time. With a "Still
     * playing" tap: up to that tap. Without: the title's usual session (median of its newest 10 timer sessions that last
     * 10 min to 6 h), else its kind's usual length (games 2 h). Rounded to 5 minutes (10 above an hour); offered only when
     * at least 10 minutes shorter than the measured time.
     */
    fun about(start: Long, sureAt: Long?, measured: Int, recent: List<Int>, type: MediaType): Int? {
        val raw = if (sureAt != null && sureAt > start) ((sureAt - start) / MIN).toInt()
        else recent.filter { it in 10..TimerLength.ASK_ABOVE_MINUTES }.takeLast(10).sorted().let { s ->
            if (s.isEmpty()) usual(type) else s[s.size / 2]
        }
        val step = if (raw >= 60) 10 else 5
        val r = ((raw / step.toDouble()).roundToInt() * step).coerceAtLeast(step)
        return r.takeIf { it <= measured - 10 && it <= ProgressRules.MAX_REPORTED_MINUTES }
    }

    fun usual(type: MediaType): Int = if (type == MediaType.GAME) 120 else type.defaultMinutes * 2

    /** The quiet note's verb: "Still playing" fits a game only. */
    fun verb(type: MediaType): String = when (type) {
        MediaType.GAME -> "playing"
        MediaType.AUDIOBOOK -> "listening to"
        MediaType.ANIME, MediaType.SERIES -> "watching"
        MediaType.MANGA, MediaType.EBOOK -> "reading"
    }

    // ---- phone-only memory: the "Still playing" tap of the running timer -------------------------------------------

    private const val FILE = "timer_nudge"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The newest "Still playing" tap of the timer that started at [start], or null. */
    fun sureAt(c: Context, start: Long): Long? = prefs(c).takeIf { it.getLong("start", -1) == start }?.getLong("sure", -1)?.takeIf { it > 0 }

    fun markSure(c: Context, start: Long, at: Long) { prefs(c).edit().putLong("start", start).putLong("sure", at).apply() }

    fun forget(c: Context) { prefs(c).edit().clear().apply() }
}

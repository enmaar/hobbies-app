package com.hobbies.tracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/**
 * B04a: the one progression contract (see `master-kit/reports/B04a.md` §3). Pure: no saving, no clock, no Android.
 *
 * The phone runs these rules inside one Room transaction ([ProgressOps]); the web version (`web/progress.js`) and the
 * Claude connector (`supabase/functions/hobbies-mcp/progress.ts`) implement the same rules and are checked against the
 * same shared cases (`test-fixtures/b04a/progression-rules.json`, CI step `scripts/progression-check.mjs`).
 *
 * Units and minutes:
 * - Chapters (audiobook, manga), episodes (anime, series) and e-book percent are whole numbers; game hours may be
 *   fractional.
 * - A +1 log records the progress that really happened (`units`) and an ESTIMATED time (`minutes`): 30 per audiobook
 *   chapter, 6 per manga chapter, 4 per e-book percent (20 per +5%), 60 per game hour, the episode length (or 24/45)
 *   per episode. Kind `PLUS`.
 * - A timer log records MEASURED time (kind `TIMER`); a linked app records REPORTED progress and time (kind `SYNC`).
 *   The log kind is how measured, reported and estimated minutes are told apart (no new column).
 */
object ProgressRules {
    /** Above this a single step is treated as a typo, not a reading session (protects against 1e9 chapters). */
    const val MAX_STEP = 10_000.0
    /** A reported session longer than a day is refused (Claude's `minutes`). */
    const val MAX_REPORTED_MINUTES = 24 * 60

    enum class Reason {
        /** Not a positive, finite, sensible amount. */
        INVALID,
        /** The title has no further progress of this kind (an e-book at 100%). Nothing is logged. */
        AT_END,
        /** The title (or the log to undo) doesn't exist. */
        NOT_FOUND,
        /** Finish on a title that is already finished: nothing changes, nothing is logged, no title is promoted. */
        ALREADY_FINISHED,
        /** The title changed since this operation was prepared; applying it would overwrite the newer change. */
        STALE,
        /** The same operation was already applied (double tap, retried request, repeated sync). */
        DUPLICATE,
        /** B18 closeout F04: a normal +1 on a Someday or Abandoned title (set aside on purpose). Nothing is logged. */
        SET_ASIDE,
        /** Undo data from an older app version (no "after" state): refused rather than guessed. */
        NOTHING_TO_UNDO,
        /** B04b: this operation id was already used for a DIFFERENT request; refused, never taken as done. */
        OP_MISMATCH,
    }

    sealed interface Plan {
        /** Write [after] (and [log], if any) together. */
        data class Apply(val before: Item, val after: Item, val log: LogEntry?) : Plan {
            val reachedEnd: Boolean get() = Progress.atEnd(after)
        }
        data class Refuse(val reason: Reason) : Plan
    }

    /** The usual +1 step: 5% for e-books, one unit for everything else. */
    fun defaultStep(type: MediaType): Double = if (type == MediaType.EBOOK) 5.0 else 1.0

    /** Estimated minutes for one unit of progress (Android's rule since the first version; web and Claude now match). */
    fun minutesPerUnit(i: Item): Int = when (i.type) {
        MediaType.SERIES, MediaType.ANIME -> i.episodeMinutes ?: i.type.defaultMinutes
        MediaType.EBOOK -> i.type.defaultMinutes / 5 // 4 minutes per percent: +5% = 20 minutes
        else -> i.type.defaultMinutes
    }

    private fun valid(x: Double) = x.isFinite() && x > 0.0 && x <= MAX_STEP

    /**
     * +1 / "+ how much?" / Claude's log_progress. [amount] is in the title's own unit (null = the usual step).
     * Whole-unit types use the whole part of the amount (at least 1). E-books stop at 100%: the log records only the
     * percent really added (98% + 5 → 2 units, 8 minutes); at 100% nothing is logged ([Reason.AT_END]).
     * [reportedMinutes] (Claude only) replaces the estimate when the user says how long it took.
     */
    fun plus(i: Item, amount: Double?, now: Long, reportedMinutes: Double? = null): Plan {
        val step = amount ?: defaultStep(i.type)
        if (!valid(step)) return Plan.Refuse(Reason.INVALID)
        if (reportedMinutes != null && !(reportedMinutes.isFinite() && reportedMinutes >= 1 && reportedMinutes <= MAX_REPORTED_MINUTES)) return Plan.Refuse(Reason.INVALID)
        val whole = step.toInt().coerceAtLeast(1)
        val moved = stepForward(i, step)
        val units: Double = when (i.type) {
            MediaType.GAME -> step
            MediaType.EBOOK -> (moved.percent - i.percent).coerceAtLeast(0).toDouble()
            else -> whole.toDouble()
        }
        if (units <= 0.0) return Plan.Refuse(Reason.AT_END)
        val minutes = reportedMinutes?.toInt() ?: (minutesPerUnit(i) * units).toInt().coerceAtLeast(1)
        val after = moved.copy(lastActivityAt = now, startedAt = i.startedAt ?: now)
        return Plan.Apply(i, after, LogEntry(itemId = i.id, moment = i.moment, type = i.type, at = now, minutes = minutes, units = units, kind = KIND_PLUS))
    }

    /**
     * A finished session timer (phone only). [minutes] is measured; one log at the END time, never split across
     * midnight or 04:00 (B03b). Games: the hours are added. Audiobooks and e-books: the time left goes down (if known).
     * Manga and episodes: time only (units 0).
     */
    fun timer(i: Item, minutes: Int, now: Long): Plan {
        // D966 (owner 2026-12-24): one session is at most 24 h, like a reported session (a forgotten timer is asked about).
        if (minutes <= 0 || minutes > MAX_REPORTED_MINUTES) return Plan.Refuse(Reason.INVALID)
        val hours = minutes / 60.0
        val moved = when (i.type) {
            MediaType.GAME -> i.copy(hoursPlayed = i.hoursPlayed + hours)
            MediaType.AUDIOBOOK, MediaType.EBOOK -> i.copy(minutesLeft = i.minutesLeft?.let { (it - minutes).coerceAtLeast(0) })
            else -> i
        }
        val units = if (i.type == MediaType.GAME) hours else 0.0
        val after = moved.copy(lastActivityAt = now, startedAt = i.startedAt ?: now)
        return Plan.Apply(i, after, LogEntry(itemId = i.id, moment = i.moment, type = i.type, at = now, minutes = minutes, units = units, kind = KIND_TIMER))
    }

    /**
     * Progress reported by a linked app. [old] is the title as the sync read it, [new] what the linked app says, [cur]
     * the title as it is now. Only the fields the sync changes are written, onto the CURRENT title (a title, cover or
     * note edited meanwhile stays). If any of those fields changed in the meantime (a +1, Undo or another sync), the
     * report is stale and nothing is written ([Reason.STALE]); the next sync reads again. The same report twice is
     * therefore applied once. Time and units are as the linked app reported them (units never below 0).
     */
    fun sync(old: Item, new: Item, cur: Item, minutes: Int, units: Double, now: Long): Plan {
        if (!units.isFinite() || units < 0 || minutes < 0) return Plan.Refuse(Reason.INVALID)
        val merged = threeWay(base = old, target = new, cur = cur) ?: return Plan.Refuse(Reason.STALE)
        val progressed = units > 0
        val after = merged.copy(
            lastActivityAt = if (progressed) now else merged.lastActivityAt,
            startedAt = merged.startedAt ?: if (progressed) now else null,
        )
        val log = if (units > 0 || minutes > 0) LogEntry(itemId = cur.id, moment = cur.moment, type = cur.type, at = now, minutes = minutes, units = units, kind = KIND_SYNC) else null
        if (log == null && after == cur) return Plan.Refuse(Reason.DUPLICATE)
        return Plan.Apply(cur, after, log)
    }

    /**
     * Marking a title finished. A FINISH log (0 minutes, 0 units) at [now]; games are set to at least 100%; rating and
     * note are kept (asked for afterwards). Finishing twice does nothing the second time. Finishing never starts or
     * opens anything; which title comes next is [nextAfterFinish].
     */
    fun finish(i: Item, now: Long): Plan {
        if (i.status == Status.FINISHED) return Plan.Refuse(Reason.ALREADY_FINISHED)
        val after = i.copy(status = Status.FINISHED, finishedAt = now, percent = if (i.type == MediaType.GAME) maxOf(i.percent, 100) else i.percent)
        return Plan.Apply(i, after, LogEntry(itemId = i.id, moment = i.moment, type = i.type, at = now, minutes = 0, units = 0.0, kind = KIND_FINISH))
    }

    /**
     * The title that follows a finished one: the first of that moment's Up next queue, only when the finished title was
     * the current pick and the moment has no other current pick (so a moment never gets two). Returns it already made
     * the current pick when [promote] is true, as a suggestion (unchanged) otherwise, or null.
     * Web, Claude and (B17, [PHONE_PROMOTES]) the phone promote, except for the Bedtime moment (no next show is started
     * at bedtime; it waits first in Up next until the recap the next day). Promoting never opens or plays anything.
     */
    fun nextAfterFinish(before: Item, all: List<Item>, promote: Boolean, now: Long): Item? {
        if (before.status != Status.ACTIVE) return null
        if (all.any { it.moment == before.moment && it.status == Status.ACTIVE && it.id != before.id }) return null
        val next = all.filter { it.moment == before.moment && it.status == Status.UP_NEXT && it.id != before.id }
            .sortedWith(compareBy<Item> { it.queueOrder }.thenBy { it.addedAt }).firstOrNull() ?: return null
        return if (promote) next.copy(status = Status.ACTIVE, startedAt = next.startedAt ?: now) else next
    }

    /**
     * B17 (closeout F02): the deferred Bedtime promotion, when the next-day recap is closed: the first Up next title of
     * [moment] becomes the current pick, only if the moment has no current pick (so doing it twice, e.g. after a crash
     * between the promotion and the recap's acknowledgement, changes nothing). Never starts anything.
     */
    fun promoteAfterRecap(all: List<Item>, moment: Moment, now: Long): Item? {
        val mine = all.filter { it.moment == moment }
        if (mine.any { it.status == Status.ACTIVE }) return null
        val n = mine.filter { it.status == Status.UP_NEXT }.sortedWith(compareBy<Item> { it.queueOrder }.thenBy { it.addedAt }).firstOrNull() ?: return null
        return n.copy(status = Status.ACTIVE, startedAt = n.startedAt ?: now)
    }

    /** Whether the web and Claude start the next title when one is finished (see [nextAfterFinish]). */
    fun promotesOnFinish(moment: Moment): Boolean = moment != Moment.BEDTIME

    /**
     * B17 (D60, approved by the owner 2026-12-02; revises D34): whether the phone also makes the next title the current pick on
     * finish. True = the same rule as the web and Claude ([promotesOnFinish]); false = the phone only suggests (D34 as of B04a).
     */
    const val PHONE_PROMOTES = true

    fun phonePromotesOnFinish(moment: Moment): Boolean = PHONE_PROMOTES && promotesOnFinish(moment)

    /**
     * Undo of the last +1: puts back the fields that +1 changed, only if they still hold the values that +1 wrote
     * ([after]), and the title's status and moment are still the same; otherwise (another +1, a sync, finishing it,
     * moving it) it is [Reason.STALE]. Unrelated fields changed meanwhile (a cover, a note) stay.
     * The log must still exist.
     */
    fun undo(cur: Item?, data: UndoData, logExists: Boolean): Plan {
        if (cur == null) return Plan.Refuse(Reason.NOT_FOUND)
        if (!logExists) return Plan.Refuse(Reason.NOTHING_TO_UNDO)
        val after = data.after ?: return Plan.Refuse(Reason.NOTHING_TO_UNDO)
        // A newer title change (finished, put on hold, made the pick, moved to another moment) also wins.
        if (cur.status != after.status || cur.moment != after.moment) return Plan.Refuse(Reason.STALE)
        val back = threeWay(base = after, target = data.before, cur = cur) ?: return Plan.Refuse(Reason.STALE)
        return Plan.Apply(cur, back, null)
    }

    /** The daily goal: how many DIFFERENT moments have a log (any kind) on the current game day. */
    fun momentsToday(logs: List<LogEntry>, isToday: (Long) -> Boolean): Int = logs.filter { isToday(it.at) }.map { it.moment }.toSet().size

    private val json = Json { encodeDefaults = true; explicitNulls = true }

    /**
     * Fields that differ between [base] and [target] are set on [cur], but only if [cur] still has [base]'s value for
     * each of them. Null when one of them changed meanwhile.
     */
    fun threeWay(base: Item, target: Item, cur: Item): Item? {
        if (base.id != cur.id || target.id != cur.id) return null
        val b = json.encodeToJsonElement(Item.serializer(), base).jsonObject
        val t = json.encodeToJsonElement(Item.serializer(), target).jsonObject
        val c = json.encodeToJsonElement(Item.serializer(), cur).jsonObject
        val changed = t.keys.filter { t[it] != b[it] }
        if (changed.any { c[it] != b[it] }) return null
        val out: JsonObject = buildJsonObject { c.forEach { (k, v) -> put(k, if (k in changed) t.getValue(k) else v) } }
        return json.decodeFromJsonElement(Item.serializer(), out)
    }

    const val KIND_PLUS = "PLUS"
    const val KIND_TIMER = "TIMER"
    const val KIND_SYNC = "SYNC"
    const val KIND_FINISH = "FINISH"
}

/**
 * The last +1, for Undo. [after] (B04a) is the title as that +1 left it: Undo only puts fields back that still hold
 * these values. Undo notes from before B04a have no [after] and are refused (they expire after 5 minutes anyway).
 */
@kotlinx.serialization.Serializable
data class UndoData(val before: Item, val logId: Long, val after: Item? = null)

/** Taps on the same +1 closer together than this count as one tap. */
const val DOUBLE_TAP_MS = 600L

internal fun isDoubleTap(previous: Long?, now: Long): Boolean = previous != null && now - previous in 0 until DOUBLE_TAP_MS

/** The usual +1 step: 5% for e-books, one unit for everything else. */
internal fun defaultStep(type: MediaType): Double = ProgressRules.defaultStep(type)

/** Moves an item forward by [step] in its own unit (chapters, %, hours, episodes). Pure: no saving. */
internal fun stepForward(i: Item, step: Double): Item {
    val whole = step.toInt().coerceAtLeast(1)
    return when (i.type) {
        MediaType.AUDIOBOOK, MediaType.MANGA -> i.copy(chapter = i.chapter + whole)
        MediaType.EBOOK -> {
            val p = (i.percent + whole).coerceAtMost(100)
            i.copy(percent = p, minutesLeft = i.totalMinutes?.let { (it * (100 - p) / 100.0).toInt() } ?: i.minutesLeft)
        }
        MediaType.GAME -> i.copy(hoursPlayed = i.hoursPlayed + step)
        MediaType.ANIME, MediaType.SERIES -> {
            var cur = i
            repeat(whole) {
                val inSeason = cur.episodesThisSeason
                val moreSeasons = cur.season < cur.seasonCounts.size
                cur = if (inSeason != null && cur.episode >= inSeason && moreSeasons) cur.copy(season = cur.season + 1, episode = 1)
                else cur.copy(episode = cur.episode + 1)
            }
            cur
        }
    }
}

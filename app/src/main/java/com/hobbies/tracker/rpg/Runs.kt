package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Status
import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlin.math.max

/**
 * B21 (D67): one finished run of a title, kept for good (history, B38's Trophy Room). Written once by the phone when it
 * first sees the completion (finished here, on the web, in Claude, or found in an older save); only the rating, note
 * and quote of the run that is still the latest may change, until a replay closes it ([final]).
 *
 * [id] = `<itemId>:<finishedAt>`, the same key the Boss defeated recaps use. [withdrawn]: the finish was taken back by a
 * correction ("Not finished yet", "Put back in the queue", Undo); the record is kept but not shown.
 */
@Serializable
data class CompletionRecord(
    val id: String,
    val itemId: Long,
    val run: Int,
    val title: String,
    val type: MediaType,
    val moment: Moment,
    val startedAt: Long? = null,
    val finishedAt: Long,
    /** How far it was at the end, in words ("Chapter 120", "S5 · E8", "42 h · 100%"). */
    val progress: String = "",
    /** Minutes logged during this run. */
    val minutes: Int = 0,
    val rating: Int? = null,
    val note: String? = null,
    val quote: String? = null,
    /** The boss reward ids this run earned (loot drops and the kill), as claimed. */
    val rewards: List<String> = emptyList(),
    val withdrawn: Boolean = false,
    /** Closed by a replay: nothing in this record changes any more. */
    val final: Boolean = false,
    val recordedAt: Long = 0,
    /** Made by the one-time B21 migration from a title that was already finished. */
    val migrated: Boolean = false,
)

/**
 * B21 (D67/D68): a replay that was asked for but whose title reset is not confirmed yet (the hero is saved first, then
 * the title; the next reward round commits it once the title is no longer that finished run, or drops it).
 */
@Serializable
data class PendingReplay(
    val opId: String,
    val at: Long,
    val fromFinishedAt: Long,
    val frozenAdd: Double = 0.0,
    val startHours: Double = 0.0,
    val syncGate: Double? = null,
    /** Closeout F02: the run's goal in [goalUnit], fixed when the replay was asked for (see [Runs.goalOf]). */
    val goal: Double = 0.0,
    val goalUnit: String = "",
    /** Final closeout C03: the furthest progress any run of this title reached so far, in [goalUnit] (see [Runs.goalOf]). */
    val best: Double = 0.0,
)

/**
 * B21: the runs of one title. [run] is the current run (1 = the first time through). [runStart] = when it began (0 for
 * run 1). [frozenMin]: progress minutes of earlier runs that no log covers (from before the app), kept so XP never drops
 * when progress goes back to the start. [startHours]: a game's playtime when the run began (playtime keeps counting up).
 * [syncGate]: after a replay, linked-app reports at or above this progress are the old run's (stale) and are ignored
 * until the app reports less (it was reset for the new run).
 */
@Serializable
data class TitleRuns(
    val run: Int = 1,
    val runStart: Long = 0,
    val frozenMin: Double = 0.0,
    val startHours: Double = 0.0,
    val syncGate: Double? = null,
    /** Every replay operation that opened a run of this title (closeout F01: kept for good, never trimmed). */
    val replayOps: List<String> = emptyList(),
    val pending: PendingReplay? = null,
    val records: List<CompletionRecord> = emptyList(),
    /**
     * Closeout F02: what one full run is, fixed when this run began, in [goalUnit] ("ch" chapters, "ep" episodes, "pct"
     * percent, "min" listening minutes, "h" hours played). Replay loot and the kill compare the progress LOGGED in this
     * run with it, so a new length, a new chapter or episode count, or a typed correction never unlocks anything.
     */
    val goal: Double = 0.0,
    val goalUnit: String = "",
    /**
     * Final closeout C03: the furthest progress any run of this title reached, in [goalUnit]. A later, shorter run (a
     * replay finished early) never lowers it, so it never lowers the goal of the run after it.
     */
    val best: Double = 0.0,
) {
    /** The completion shown as the latest one (not withdrawn), or null. */
    val latest: CompletionRecord? get() = records.lastOrNull { !it.withdrawn }
}

/** Pure rules for runs, replays and completion records (unit-tested). The phone saves the result in the hero. */
object Runs {
    /** A pending replay whose title was never reset (the save stopped in between) is dropped after this. */
    const val PENDING_MS = 2 * 60_000L
    /** D68: a replay's kill pays only when progress logged in that run covers at least this share of the title. */
    const val KILL_SHARE = 0.9
    /** The marker of a replay in the phone's operation records (written in the same transaction as the title reset). */
    const val REPLAY_HASH = "REPLAY"
    /**
     * Final closeout C03 (D72, approved by the owner): a game's goal is at least this share
     * of its known length (a look-up or your own), so a game marked finished after an hour doesn't make the next replay's
     * kill nearly free, while a player faster than the estimate still reaches it.
     */
    const val GAME_LENGTH_SHARE = 0.5

    fun key(itemId: Long, run: Int): String = if (run <= 1) itemId.toString() else "$itemId:r$run"
    fun recordId(itemId: Long, finishedAt: Long) = "$itemId:$finishedAt"
    fun dropId(itemId: Long, run: Int, n: Int) = if (run <= 1) "drop:$itemId:$n" else "drop:$itemId:r$run:$n"
    /** P5-06a: a segment 2+ drop is `drop:<item>[:r<k>]:s<ord>:<n>`; segment 1 keeps the ids above (nothing re-keyed). */
    fun dropId(itemId: Long, run: Int, n: Int, seg: Int): String =
        if (seg <= 1) dropId(itemId, run, n) else (if (run <= 1) "drop:$itemId:s$seg:$n" else "drop:$itemId:r$run:s$seg:$n")
    fun killId(itemId: Long, run: Int) = if (run <= 1) "kill:$itemId" else "kill:$itemId:r$run"

    /** Whether a claimed reward id belongs to run [run] of [itemId]. */
    fun ofRun(id: String, itemId: Long, run: Int): Boolean =
        if (run <= 1) id == "kill:$itemId" || (id.startsWith("drop:$itemId:") && !id.startsWith("drop:$itemId:r"))
        else id == "kill:$itemId:r$run" || id.startsWith("drop:$itemId:r$run:")

    fun runOf(runs: Map<String, TitleRuns>, itemId: Long): Int = runs[itemId.toString()]?.run ?: 1

    /** The title as the current run's boss sees it: a game's playtime counts from the run's start. */
    fun view(i: Item, tr: TitleRuns?): Item =
        if (tr != null && tr.run > 1 && i.type == MediaType.GAME) i.copy(hoursPlayed = max(0.0, i.hoursPlayed - tr.startHours)) else i

    fun progressLogs(logs: List<LogEntry>, itemId: Long, from: Long): List<LogEntry> =
        logs.filter { it.itemId == itemId && it.at >= from && it.kind != ProgressRules.KIND_FINISH }

    fun runMinutes(logs: List<LogEntry>, itemId: Long, tr: TitleRuns?): Double =
        progressLogs(logs, itemId, tr?.takeIf { it.run > 1 }?.runStart ?: Long.MIN_VALUE).sumOf { it.minutes }.toDouble()

    /** Final closeout C03: a run's goal in [unit], and the furthest progress reached so far (kept for the next replay). */
    data class Goal(val goal: Double, val unit: String, val best: Double)

    /** The unit a title's replay logs are compared in (closeout F02). */
    fun goalUnit(i: Item): String = when (i.type) {
        MediaType.MANGA -> "ch"
        MediaType.ANIME, MediaType.SERIES -> "ep"
        MediaType.EBOOK -> "pct"
        MediaType.AUDIOBOOK -> if ((i.totalMinutes ?: 0) > 0) "min" else "ch"
        MediaType.GAME -> "h"
    }

    /** How far the finished title [i] got in this run, in [unit]. */
    fun reachedIn(i: Item, tr: TitleRuns?, unit: String): Double = when (unit) {
        "ch" -> i.chapter.toDouble()
        "ep" -> unitsDone(i)
        "pct" -> i.percent.toDouble()
        "min" -> ((i.totalMinutes ?: 0) - (i.minutesLeft ?: 0)).toDouble()
        else -> i.hoursPlayed - (tr?.takeIf { it.run > 1 }?.startHours ?: 0.0)
    }.coerceAtLeast(0.0)

    /**
     * Final closeout C03: what is KNOWN about the whole title, in [unit]: your own total and the look-up's chapter /
     * episode counts (B20), 100 %, the audiobook's length; a game's known length (look-up or your own) counts for
     * [GAME_LENGTH_SHARE]. Guesses (the default boss sizes) never count.
     */
    fun knownSize(i: Item, unit: String): Double = when (unit) {
        "ch" -> max(i.totalChapters ?: 0, if (i.type == MediaType.MANGA) i.length?.chapters ?: 0 else 0).toDouble()
        "ep" -> max(i.seasonCounts.filter { it > 0 }.sum(), i.length?.episodes?.filter { it > 0 }?.sum() ?: 0).toDouble()
        "pct" -> 100.0
        "min" -> (i.totalMinutes ?: 0).toDouble()
        else -> (i.length?.takeIf { it.isSet }?.minutes ?: 0) / 60.0 * GAME_LENGTH_SHARE
    }

    /**
     * Closeout F02 / final closeout C03: the goal of the next run of the finished title [i] (its runs [tr]), in the unit
     * its logs record, fixed when the replay is asked for: the larger of what is known about the whole title
     * ([knownSize]) and the furthest progress ANY run reached ([TitleRuns.best], with this run). So a known look-up
     * total counts, and a run finished early (a manga marked finished at chapter 3, a game after an hour, a short
     * replay) never lowers the goal of later runs. A later correction of a length changes nothing in a goal already fixed.
     */
    fun goalOf(i: Item, tr: TitleRuns?): Goal {
        val unit = goalUnit(i)
        val best = max(reachedIn(i, tr, unit), if (tr != null && tr.goalUnit == unit) tr.best else 0.0)
        return Goal(max(knownSize(i, unit), best).coerceAtLeast(1.0), unit, best)
    }

    /**
     * Closeout F02: progress a log RECORDS in [unit] (the progress contract of [com.hobbies.tracker.data.ProgressRules]):
     * +1 and linked-app reports record units (chapters, episodes, percent, hours); a game timer records hours; an
     * audiobook's listening time counts down its minutes. Manga, episode and e-book timers are time only (0). Finishing
     * records nothing, and a typed correction makes no log at all.
     */
    fun recorded(l: LogEntry, unit: String): Double = when {
        l.kind == ProgressRules.KIND_FINISH -> 0.0
        unit == "min" -> l.minutes.toDouble()
        unit == "h" -> if (l.kind == ProgressRules.KIND_TIMER) l.minutes / 60.0 else l.units
        l.kind == ProgressRules.KIND_TIMER -> 0.0
        else -> l.units
    }.coerceAtLeast(0.0)

    /** Closeout F02: progress logged in the current run, in its goal unit. */
    fun loggedInRun(logs: List<LogEntry>, itemId: Long, tr: TitleRuns): Double =
        progressLogs(logs, itemId, tr.runStart).sumOf { recorded(it, tr.goalUnit) }

    /** P4-07 (D143): the most player speed counted for an audiobook replay. */
    const val SPEED_CAP = 2.0

    /**
     * P4-07 (D143, DEF-26): the progress of replay run [tr] of [i] in its goal unit. As [loggedInRun], except for an
     * audiobook measured in minutes whose run began at or after [speedFrom] (rule 5: from the update on): there the book
     * position moved in this run counts, but only up to [SPEED_CAP] times the real listening minutes logged in the run,
     * and never less than those minutes. So listening at 1.25–2× (and correcting the position) reaches the kill, while
     * typing "listened to the end" can't.
     */
    fun runProgress(logs: List<LogEntry>, i: Item, tr: TitleRuns, speedFrom: Long): Double {
        val logged = loggedInRun(logs, i.id, tr)
        if (tr.goalUnit != "min" || i.type != MediaType.AUDIOBOOK || speedFrom <= 0L || tr.runStart < speedFrom) return logged
        // P4-07 closeout: only a known position counts (a length without a position says nothing about this run).
        if (i.minutesLeft == null || (i.totalMinutes ?: 0) <= 0) return logged
        val position = reachedIn(i, tr, "min")
        return max(logged, minOf(position, SPEED_CAP * logged))
    }

    /**
     * Progress in the title's own unit, for the sync gate: chapters, minutes listened (audiobooks with time left),
     * percent (e-books, games with a %), episodes watched in all.
     */
    fun unitsDone(i: Item): Double = when (i.type) {
        MediaType.AUDIOBOOK -> if (i.minutesLeft != null && (i.totalMinutes ?: 0) > 0) (i.totalMinutes!! - i.minutesLeft).toDouble() else i.chapter.toDouble()
        MediaType.MANGA -> i.chapter.toDouble()
        MediaType.EBOOK, MediaType.GAME -> i.percent.toDouble()
        MediaType.ANIME, MediaType.SERIES -> (i.seasonCounts.take((i.season - 1).coerceAtLeast(0)).sum() + i.episode).toDouble()
    }

    fun progressText(i: Item): String = when (i.type) {
        MediaType.AUDIOBOOK -> listOfNotNull("Chapter ${i.chapter}".takeIf { i.chapter > 0 }, i.minutesLeft?.let { if (it == 0) "listened to the end" else null }).joinToString(" · ")
        MediaType.MANGA -> "Chapter ${i.chapter}"
        MediaType.EBOOK -> "${i.percent}%"
        MediaType.GAME -> listOfNotNull(Progress.hours(i.hoursPlayed).takeIf { i.hoursPlayed > 0 }, "${i.percent}%".takeIf { i.percent > 0 }).joinToString(" · ")
        MediaType.ANIME, MediaType.SERIES -> "S${i.season} · E${i.episode}"
    }

    private fun record(i: Item, run: Int, minutes: Double, now: Long, migrated: Boolean) = CompletionRecord(
        id = recordId(i.id, i.finishedAt!!), itemId = i.id, run = run, title = i.title, type = i.type, moment = i.moment,
        startedAt = i.startedAt, finishedAt = i.finishedAt, progress = progressText(i), minutes = minutes.toInt(),
        rating = i.rating, note = i.note, quote = i.quoteText, recordedAt = now, migrated = migrated,
    )

    /**
     * Brings the runs up to date with the library. Idempotent (same input, same output) and never touches the records
     * of a closed run.
     * - First time ([StableRewards.runsFrom] 0): every title finished now gets its run-1 record (migrated).
     * - Closeout F01: a pending replay is committed only with durable evidence that ITS title reset was saved: the
     *   phone's operation record of that replay ([replays], written in the same transaction as the reset), or the title
     *   carrying that replay's start time (the same transaction, also after a recovery from the online profile). Any
     *   other change (a correction, a reopen, a delete) never commits it; it is dropped after [PENDING_MS].
     * - A finish not recorded yet gets its record (run = the current run), wherever it was made.
     * - The latest record of the current run follows the title's rating, note and quote, and is withdrawn while the title
     *   is not finished at that time any more (a correction); it comes back if the same finish returns (a restore).
     * - Titles that are gone keep their runs (D69: history survives a delete).
     */
    fun reconcile(sr: StableRewards, items: List<Item>, logs: List<LogEntry>, now: Long, replays: Set<String> = emptySet()): StableRewards {
        var runs = sr.runs
        var from = sr.runsFrom
        if (from == 0L) {
            from = now
            val m = runs.toMutableMap()
            items.filter { it.status == Status.FINISHED && it.finishedAt != null }.forEach { i ->
                val k = i.id.toString()
                val tr = m[k] ?: TitleRuns()
                if (tr.records.none { it.id == recordId(i.id, i.finishedAt!!) })
                    m[k] = tr.copy(records = tr.records + record(i, tr.run, runMinutes(logs, i.id, tr), now, migrated = true))
            }
            runs = m
        }
        val out = runs.toMutableMap()
        for (i in items) {
            val k = i.id.toString()
            var tr = out[k] ?: TitleRuns()
            val before = tr
            val finished = i.status == Status.FINISHED && i.finishedAt != null
            tr.pending?.let { p ->
                // Final closeout C01: never while the title still IS the finished run (a snapshot read across the reset).
                val stillThatRun = finished && i.finishedAt == p.fromFinishedAt
                val saved = !stillThatRun && (p.opId in replays || i.startedAt == p.at)
                if (saved) tr = commit(tr, p)
                else if (now - p.at > PENDING_MS) tr = tr.copy(pending = null)
            }
            // F02: a run from a test build before the closeout has no goal yet: it is fixed once, from the title now.
            if (tr.run > 1 && tr.goal <= 0.0) goalOf(i, null).let { g -> tr = tr.copy(goal = g.goal, goalUnit = g.unit, best = g.best) }
            if (finished && tr.records.none { it.id == recordId(i.id, i.finishedAt!!) })
                tr = tr.copy(records = tr.records + record(i, tr.run, runMinutes(logs, i.id, tr), now, migrated = false))
            tr = tr.copy(records = tr.records.map { r ->
                if (r.final || r.run != tr.run) r
                else {
                    val here = finished && i.finishedAt == r.finishedAt
                    if (here) r.copy(withdrawn = false, rating = i.rating, note = i.note, quote = i.quoteText) else r.copy(withdrawn = true)
                }
            })
            if (tr != before) out[k] = tr
        }
        // F01: a deleted title's pending replay: committed only if its reset was saved, else dropped after PENDING_MS.
        val present = items.map { it.id.toString() }.toSet()
        for ((k, tr) in out.toList()) {
            val p = tr.pending ?: continue
            if (k in present) continue
            if (p.opId in replays) out[k] = commit(tr, p) else if (now - p.at > PENDING_MS) out[k] = tr.copy(pending = null)
        }
        val next = sr.copy(runs = out, runsFrom = from)
        return if (next == sr) sr else next
    }

    private fun commit(tr: TitleRuns, p: PendingReplay): TitleRuns = tr.copy(
        run = tr.run + 1, runStart = p.at, frozenMin = tr.frozenMin + p.frozenAdd, startHours = p.startHours,
        syncGate = p.syncGate, pending = null, replayOps = tr.replayOps + p.opId, goal = p.goal, goalUnit = p.goalUnit, best = p.best,
        records = tr.records.map { if (it.run == tr.run) it.copy(final = true) else it },
    )

    /**
     * Every reward round (closeout F03: also one that pays nothing): the latest shown record of each run lists the boss
     * rewards that run earned (reward ids are per run, so this is exact). A closed run's record that missed its list (a
     * migration or a replay before any reward round) gets it once; a list already written in a closed run never changes.
     */
    fun noteRewards(sr: StableRewards, claimed: Set<String>): StableRewards {
        if (sr.runs.isEmpty()) return sr
        val out = sr.runs.mapValues { (k, tr) ->
            val id = k.toLongOrNull() ?: return@mapValues tr
            val target = tr.records.groupBy { it.run }.mapValues { (_, rs) -> rs.lastOrNull { !it.withdrawn }?.id }
            tr.copy(records = tr.records.map { r ->
                if (r.withdrawn || target[r.run] != r.id) return@map r
                val ids = claimed.filter { ofRun(it, id, r.run) }.sorted()
                if (ids.isEmpty() || r.rewards == ids || (r.final && r.rewards.isNotEmpty())) r else r.copy(rewards = ids)
            })
        }
        return if (out == sr.runs) sr else sr.copy(runs = out)
    }

    /** NO_HERO (closeout F03): without a hero there is nowhere to keep the history, so the title is not reset. */
    /** P4-03 (D102): MOMENT_OFF = the title's moment is switched off (Kobo), so it can't become the current pick. */
    enum class Refusal { NOT_FINISHED, BUSY, TODAY, DONE, NO_HERO, MOMENT_OFF }

    /**
     * Closeout F03: a replay needs a hero that keeps the history: without a hero class the title is never reset (its
     * finish would be lost: NO_HERO); a hero not migrated yet (before its first reward round) is asked again (BUSY).
     */
    fun notReady(st: RpgState): Refusal? = when {
        st.cls == null -> Refusal.NO_HERO
        st.stable.version < Stable.VERSION -> Refusal.BUSY
        else -> null
    }

    sealed interface Open {
        data class Ok(val runs: TitleRuns) : Open
        data class No(val why: Refusal) : Open
    }

    /**
     * D67/D68: asks for run n+1 of the finished title [i]. [logs] = this title's logs. [dayOf] = the game day of a moment.
     * Refused when the title is not finished, a replay is already pending, this operation already opened a run ([DONE],
     * a double tap or retry), or the current run began today (at most one new run per title per day).
     */
    fun open(tr0: TitleRuns?, i: Item, logs: List<LogEntry>, opId: String, now: Long, dayOf: (Long) -> LocalDate): Open {
        val tr = tr0 ?: TitleRuns()
        if (opId in tr.replayOps || tr.pending?.opId == opId) return Open.No(Refusal.DONE)
        if (tr.pending != null) return Open.No(Refusal.BUSY)
        if (i.status != Status.FINISHED || i.finishedAt == null) return Open.No(Refusal.NOT_FINISHED)
        if (tr.run > 1 && dayOf(tr.runStart) == dayOf(now)) return Open.No(Refusal.TODAY)
        // XP: the run's progress that no log covers stays credited (games keep their playtime, so nothing to freeze).
        val frozenAdd = if (i.type == MediaType.GAME) 0.0 else Rpg.legacyMinutes(i, runMinutes(logs, i.id, tr))
        // Games keep counting playtime (no reset), so their reports are never stale; others wait for the app's reset.
        val gate = if (i.linkSource != null && i.type != MediaType.GAME) unitsDone(i).takeIf { it > 0 } else null
        val g = goalOf(i, tr)
        val p = PendingReplay(opId, now, i.finishedAt, frozenAdd, if (i.type == MediaType.GAME) i.hoursPlayed else 0.0, gate, g.goal, g.unit, g.best)
        // The finished run's record gets the rating, note and quote as they are now (they leave the title with the reset).
        val rid = recordId(i.id, i.finishedAt)
        val records = if (tr.records.any { it.id == rid }) tr.records.map { if (it.id == rid && !it.final) it.copy(withdrawn = false, rating = i.rating, note = i.note, quote = i.quoteText) else it }
            else tr.records + record(i, tr.run, runMinutes(logs, i.id, tr), now, migrated = false)
        return Open.Ok(tr.copy(pending = p, records = records))
    }

    /**
     * The title at the start of a new run: progress back to the start (a game keeps its playtime, only its % goes back),
     * current pick, not finished, its rating/note/quote moved into the closed run's record. Ids and history stay.
     */
    fun reset(i: Item, now: Long): Item = i.copy(
        status = Status.ACTIVE, shelf = if (i.shelf != null) "" else null, finishedAt = null, startedAt = now,
        chapter = 0, minutesLeft = if (i.type == MediaType.AUDIOBOOK && (i.totalMinutes ?: 0) > 0) i.totalMinutes else if (i.type == MediaType.EBOOK) i.totalMinutes else null,
        percent = 0, season = 1, episode = 0,
        rating = null, note = null, quote = if (i.quote != null) "" else null,
    )

    /**
     * D67: a linked-app report for a title whose new run began: the report [reported] (the title as the app reports it)
     * is stale while it is at or above the gate. Returns (accept, new gate): a report below the gate means the app was
     * reset for the new run. Closeout F05: the gate is NOT opened here; [opened] opens it only after that report was
     * really saved, and only for the same run and gate.
     */
    fun gate(tr: TitleRuns?, reported: Item): Pair<Boolean, Double?> {
        if (holdsSync(tr)) return false to tr?.pending?.syncGate
        val g = tr?.syncGate ?: return true to null
        return if (unitsDone(reported) >= g) false to g else true to null
    }

    /**
     * Final closeout C01: while a replay is pending (between the title reset and the reward round that commits the new
     * run, also after a restart that interrupted it), the title's linked-app reports wait: the old run's gate no longer
     * applies and the new run's isn't in force yet, so a stale report can't move, log or finish the new run. The next
     * sync reads again (reports are absolute progress, nothing is lost); a pending replay ends within [PENDING_MS].
     */
    fun holdsSync(tr: TitleRuns?): Boolean = tr?.pending != null

    /**
     * Closeout F05: a lower report for run [run] behind gate [gate] was saved: the gate opens. A gate of another run (a
     * newer replay meanwhile) or another value stays as it is, so an old or overlapping report can't open it.
     */
    fun opened(tr: TitleRuns, run: Int, gate: Double): TitleRuns =
        if (tr.run == run && tr.syncGate == gate) tr.copy(syncGate = null) else tr

    /** Closeout F01: a replay whose title reset failed or was refused is forgotten at once (only that request). */
    fun cancel(tr: TitleRuns, opId: String): TitleRuns = if (tr.pending?.opId == opId) tr.copy(pending = null) else tr

    /** All completion records, newest first, without withdrawn ones (history screens). */
    fun history(sr: StableRewards): List<CompletionRecord> =
        sr.runs.values.flatMap { it.records }.filter { !it.withdrawn }.sortedByDescending { it.finishedAt }
}

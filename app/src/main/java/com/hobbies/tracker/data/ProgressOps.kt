package com.hobbies.tracker.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The database the progress operations write to. On the phone: Room ([Repository]); in tests: a fake. */
interface ProgressStore {
    /** Runs [block] as one transaction: if it throws, nothing it wrote stays. */
    suspend fun <T> transaction(block: suspend () -> T): T
    suspend fun item(id: Long): Item?
    suspend fun update(item: Item)
    suspend fun insertLog(log: LogEntry): Long
    suspend fun logExists(id: Long): Boolean
    suspend fun deleteLog(id: Long)
    /** B04b: the log itself (for Undo, which the online profile has to repeat). */
    suspend fun log(id: Long): LogEntry?
    /** B04b: an operation applied earlier on this phone (kept across restarts), or null. */
    suspend fun findOp(opId: String): OpRecord?
    suspend fun saveOp(r: OpRecord)
    /** B04b: adds to the outbox when this phone syncs with an online profile (otherwise nothing). */
    suspend fun enqueue(e: OutboxEntry)
    /** B04b: removes a +1 that is still waiting in the outbox (Undo before it was sent). True if one was removed. */
    suspend fun cancelQueuedPlus(logId: Long): Boolean
    /** B17: the current pick and the Up next queue of [moment] (to promote the next title in the finish transaction). */
    suspend fun pickAndQueue(moment: Moment): List<Item>
}

/**
 * B04a closeout: a note kept outside the database (the running session timer, the last +1 for Undo), in the phone's
 * settings. It is read first and cleared only after the database change it stands for is saved (or is known to be
 * saved already), so a failed or interrupted save keeps it and the action can simply be tried again.
 */
interface PendingNote<T : Any> {
    suspend fun peek(): T?
    /** Clears the note only if it is still [expected] (a newer note written meanwhile stays). */
    suspend fun clearIf(expected: T)
}

/** The running session timer: which title, and when it started (also its operation id). */
data class TimerNote(val itemId: Long, val start: Long)

/** The last +1, for Undo: [data] (null if unreadable), when it was made, and the stored text (to clear exactly this one). */
data class UndoNote(val data: UndoData?, val at: Long, val raw: String)

/**
 * B04b: what the online profile needs to apply an outbox operation again on ITS version of the title (cloud/OpReplay.kt).
 * PLUS: [amount] (null = the usual step). TIMER: [minutes]. SYNC: [old], [new], [minutes], [units].
 * FINISH (B17 closeout F01): [promote] = the moment promotes on finish (D60), [promoted] = the title this phone made the
 * current pick in the same transaction. Online, the promotion is planned again on the online titles and sent in the SAME
 * atomic request as the finish (cloud/SyncEngine.kt). Older FINISH entries (both null) send the finish alone, as before.
 * UNDO: [undo] and the removed [log]. SET (a correction typed in): [set], whose progress fields are set as they are.
 */
@Serializable
data class OpParam(
    val amount: Double? = null,
    val minutes: Int? = null,
    val units: Double? = null,
    val old: Item? = null,
    val new: Item? = null,
    val undo: UndoData? = null,
    val log: LogEntry? = null,
    val set: Item? = null,
    val promote: Boolean? = null,
    val promoted: Long? = null,
)

/**
 * B04a: every change to a title's progress (+1, timer, linked-app sync, finish, undo) goes through here.
 * - One at a time ([lock], also held by a restore via [Repository.withProgressPaused] and by incoming cloud changes).
 * - The title and its log are written in ONE transaction: a failure leaves neither.
 * - Each change is planned by [ProgressRules] on the title as it is inside the transaction (never on an older copy).
 * - Duplicates: a second +1 on the same title within [DOUBLE_TAP_MS] is a double tap.
 *
 * B04b: every operation has an id. It is written in the SAME transaction as the change: on the log (`opId`, unique), in
 * the operation records ([OpRecord], kept for the life of the save) and in the outbox (until the online profile confirms).
 * So an operation id arriving again (a notification button delivered twice, Stop tapped again after the app was killed
 * between saving and clearing the timer, a retried request) is applied once, also after a restart; the same id with a
 * different request is refused ([ProgressRules.Reason.OP_MISMATCH]).
 *
 * Lock order (no deadlock): cloud sync lock → the library edit gate ([com.hobbies.tracker.backup.EditGate], counted,
 * never waits) → [lock] → Room transaction. No network request is made while [lock] is held. Rewards, widgets and
 * settings are updated after the lock is released, with one exception: a favourite, look or Cozy mark (P4-14b,
 * [com.hobbies.tracker.rpg.MarkFlow]) runs its reward round inside [lock] (order: this lock → hero file, as a restore).
 */
class ProgressOps(
    private val store: ProgressStore,
    private val newId: () -> String = { java.util.UUID.randomUUID().toString() },
    // Last, so tests can pass the clock as a trailing lambda: ProgressOps(store) { now }.
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    val lock = Mutex()
    private val lastPlusAt = HashMap<Long, Long>()
    private val json = Json { encodeDefaults = true; explicitNulls = false; ignoreUnknownKeys = true }

    sealed interface Result {
        /** [next] (B17, finish only): the title that became the moment's new current pick in the same transaction. */
        data class Done(val before: Item, val after: Item, val logId: Long?, val reachedEnd: Boolean, val next: Item? = null) : Result
        data class Refused(val reason: ProgressRules.Reason, val current: Item?) : Result
    }

    /** A fixed spelling of a request: an operation id may only ever stand for this. */
    private fun hashOf(kind: String, itemId: Long, vararg parts: Any?) = (listOf(kind, itemId) + parts.toList()).joinToString("|")

    private suspend fun seenBefore(opId: String, hash: String): Result.Refused? {
        val r = store.findOp(opId) ?: return null
        return Result.Refused(if (r.hash == hash) ProgressRules.Reason.DUPLICATE else ProgressRules.Reason.OP_MISMATCH, store.item(r.itemId))
    }

    /** Writes a planned change with its log, its operation record and its outbox entry: all in the caller's transaction. */
    private suspend fun write(plan: ProgressRules.Plan.Apply, opId: String, hash: String, kind: String, param: OpParam, now: Long): Result.Done {
        if (plan.after != plan.before) store.update(plan.after)
        val logId = plan.log?.let { store.insertLog(it.copy(opId = opId)) }
        store.saveOp(OpRecord(opId, hash, plan.before.id, logId, now))
        store.enqueue(OutboxEntry(opId = opId, hash = hash, kind = kind, itemId = plan.before.id, logId = logId, param = json.encodeToString(OpParam.serializer(), param), at = now))
        return Result.Done(plan.before, plan.after, logId, plan.reachedEnd)
    }

    /** Runs [block] under the progress lock, in one transaction. */
    suspend fun <T> exclusive(block: suspend () -> T): T = lock.withLock { store.transaction { block() } }

    private suspend fun run(id: Long, opId: String?, kind: String, hash: String, param: OpParam, plan: (Item, Long) -> ProgressRules.Plan): Result = lock.withLock {
        val now = clock()
        val op = opId ?: "phone:${kind.lowercase()}:${newId()}"
        store.transaction {
            seenBefore(op, hash)?.let { return@transaction it }
            val cur = store.item(id) ?: return@transaction Result.Refused(ProgressRules.Reason.NOT_FOUND, null)
            when (val p = plan(cur, now)) {
                is ProgressRules.Plan.Apply -> write(p, op, hash, kind, param, now)
                is ProgressRules.Plan.Refuse -> Result.Refused(p.reason, cur)
            }
        }
    }

    /** +1 (amount null) or a chosen amount. Two +1 taps on the same title within [DOUBLE_TAP_MS] count once. */
    suspend fun plus(id: Long, amount: Double?, opId: String? = null, at: Long? = null): Result = lock.withLock {
        // [at]: when the tap happened (the caller reads it before waiting for this lock); else now.
        val now = at ?: clock()
        if (amount == null && isDoubleTap(lastPlusAt[id], now)) return@withLock Result.Refused(ProgressRules.Reason.DUPLICATE, store.item(id))
        val op = opId ?: "phone:plus:${newId()}"
        val hash = hashOf("PLUS", id, amount)
        val r = store.transaction {
            seenBefore(op, hash)?.let { return@transaction it }
            val cur = store.item(id) ?: return@transaction Result.Refused(ProgressRules.Reason.NOT_FOUND, null)
            // B18 closeout F04: every phone +1 (app, widget, notification, tile) comes through here; a title that was set
            // aside (Someday, Abandoned) is refused, read inside the lock so a +1 racing a move can't slip through.
            if (cur.setAside) return@transaction Result.Refused(ProgressRules.Reason.SET_ASIDE, cur)
            when (val p = ProgressRules.plus(cur, amount, now)) {
                is ProgressRules.Plan.Apply -> write(p, op, hash, "PLUS", OpParam(amount = amount), now)
                is ProgressRules.Plan.Refuse -> Result.Refused(p.reason, cur)
            }
        }
        if (r is Result.Done && amount == null) lastPlusAt[id] = now
        r
    }

    /** A measured session. The minutes are not part of the request's spelling: a retried Stop measures a little more. */
    suspend fun timer(id: Long, minutes: Int, opId: String? = null): Result =
        run(id, opId, "TIMER", hashOf("TIMER", id), OpParam(minutes = minutes)) { cur, now -> ProgressRules.timer(cur, minutes, now) }

    suspend fun sync(old: Item, new: Item, minutes: Int, units: Double): Result =
        run(old.id, null, "SYNC", hashOf("SYNC", old.id, minutes, units), OpParam(old = old, new = new, minutes = minutes, units = units)) { cur, now -> ProgressRules.sync(old, new, cur, minutes, units, now) }

    /**
     * B17: the one completion transaction (manual finish, "looks finished" after a +1 or a linked-app sync, every screen).
     * The title becomes FINISHED with a FINISH log at [at] (the moment it was really finished; never later than now), and,
     * when [promote] says so for its moment, the first Up next title becomes the new current pick ([ProgressRules.nextAfterFinish]):
     * all in ONE transaction, so a crash leaves either everything or nothing. Nothing is started or opened.
     * Finishing an already finished title does nothing (no log, no promotion, so no second reward or celebration).
     * P4-03 final F06-R: [promote] runs inside the lock and the transaction, so a setting it reads (the moment switch, which
     * is only written under this same lock) can't change between that decision and the write.
     */
    suspend fun finish(id: Long, at: Long? = null, promote: suspend (Moment) -> Boolean = { false }): Result = lock.withLock {
        val clockNow = clock()
        val now = at?.coerceAtMost(clockNow) ?: clockNow
        val op = "phone:finish:${newId()}"
        val hash = hashOf("FINISH", id)
        store.transaction {
            seenBefore(op, hash)?.let { return@transaction it }
            val cur = store.item(id) ?: return@transaction Result.Refused(ProgressRules.Reason.NOT_FOUND, null)
            when (val p = ProgressRules.finish(cur, now)) {
                is ProgressRules.Plan.Refuse -> Result.Refused(p.reason, cur)
                is ProgressRules.Plan.Apply -> {
                    val promotes = promote(cur.moment)
                    val next = if (promotes) ProgressRules.nextAfterFinish(cur, store.pickAndQueue(cur.moment), true, now) else null
                    // The outbox keeps the real finish time (the online profile gets exactly the same finishedAt) and the
                    // promotion, so both go online as ONE request (F01).
                    val done = write(p, op, hash, "FINISH", OpParam(promote = promotes.takeIf { it }, promoted = next?.id), now)
                    if (next != null) store.update(next)
                    done.copy(next = next)
                }
            }
        }
    }

    /**
     * B04b: a correction typed in (the title's edit screen). The title is saved as given; if its progress fields changed,
     * that goes to the online profile as a SET operation (applied there as given, in the order it arrives).
     */
    suspend fun set(item: Item): Boolean = lock.withLock {
        val now = clock()
        store.transaction {
            val cur = store.item(item.id) ?: return@transaction false
            if (cur == item) return@transaction true
            store.update(item)
            if (ProgressFields.of(cur) != ProgressFields.of(item)) {
                val op = "phone:set:${newId()}"
                val hash = hashOf("SET", item.id, ProgressFields.of(item).toString())
                store.saveOp(OpRecord(op, hash, item.id, null, now))
                store.enqueue(OutboxEntry(opId = op, hash = hash, kind = "SET", itemId = item.id, logId = null, param = json.encodeToString(OpParam.serializer(), OpParam(set = item)), at = now))
            }
            true
        }
    }

    /**
     * B21 (D67): the title reset for a replay (run n+1), in one locked transaction: only while it is still the finished
     * run the replay was asked for ([fromFinishedAt]); the old current pick goes to the front of Up next (as Start now);
     * the progress reset is sent to the online profile like any correction (SET). Returns the reset title, or null.
     */
    suspend fun replay(id: Long, fromFinishedAt: Long, opId: String, reset: (Item) -> Item): Item? = lock.withLock {
        val now = clock()
        store.transaction {
            // B21 closeout F01: the same replay operation is applied once, for the life of the save.
            if (store.findOp(opId) != null) return@transaction null
            val cur = store.item(id) ?: return@transaction null
            if (cur.status != Status.FINISHED || cur.finishedAt != fromFinishedAt) return@transaction null
            val after = reset(cur)
            // F01: the durable evidence that THIS replay's reset was saved (same transaction): the hero commits the new
            // run only when it sees this record (or the title carrying the replay's start time).
            store.saveOp(OpRecord(opId, com.hobbies.tracker.rpg.Runs.REPLAY_HASH, id, null, now))
            val picks = store.pickAndQueue(cur.moment)
            val front = (picks.filter { it.status == Status.UP_NEXT }.minOfOrNull { it.queueOrder } ?: 0) - 1
            picks.filter { it.status == Status.ACTIVE && it.id != id }.forEach { store.update(it.copy(status = Status.UP_NEXT, queueOrder = front)) }
            store.update(after)
            if (ProgressFields.of(cur) != ProgressFields.of(after)) {
                val op = "phone:set:${newId()}"
                val hash = hashOf("SET", id, ProgressFields.of(after).toString())
                store.saveOp(OpRecord(op, hash, id, null, now))
                store.enqueue(OutboxEntry(opId = op, hash = hash, kind = "SET", itemId = id, logId = null, param = json.encodeToString(OpParam.serializer(), OpParam(set = after)), at = now))
            }
            after
        }
    }

    /**
     * Stops the session timer: one TIMER log with the measured minutes. The note is cleared once the session is saved,
     * or is known to be saved already (same operation id, B04b: remembered across restarts) or can never be saved (title
     * deleted). If the save fails or is interrupted, the note stays and Stop can be tapped again: a real session is never lost.
     */
    suspend fun stopTimer(note: PendingNote<TimerNote>, minutesOf: (TimerNote) -> Int): Result? {
        val n = note.peek() ?: return null
        val r = timer(n.itemId, minutesOf(n), timerOpId(n))
        // D966 review: an invalid length is refused WITHOUT clearing the note, so the session can still be checked and saved.
        if (r is Result.Refused && r.reason == ProgressRules.Reason.INVALID) return r
        note.clearIf(n)
        return r
    }

    /**
     * Undo from the stored note. The note is cleared once Undo is done or can never be done (too old, unreadable,
     * already undone, a newer change won); a failed or interrupted save keeps it, so a still-valid Undo isn't thrown away.
     * Two Undo taps undo once: the second finds the log gone.
     */
    suspend fun undoFromNote(note: PendingNote<UndoNote>, maxAgeMs: Long): Result? {
        val n = note.peek() ?: return null
        val data = n.data
        if (data == null || clock() - n.at > maxAgeMs) { note.clearIf(n); return null }
        val r = undo(data)
        note.clearIf(n)
        return r
    }

    /**
     * Undo of a +1 ([UndoData]): the title's +1 fields and its log are put back together, or nothing happens.
     * B04b: if that +1 is still waiting in the outbox it is simply taken out (the online profile never sees it);
     * otherwise an UNDO operation goes out, which the online profile applies by the same rule.
     */
    suspend fun undo(data: UndoData): Result = lock.withLock {
        val now = clock()
        store.transaction {
            val cur = store.item(data.before.id)
            when (val p = ProgressRules.undo(cur, data, store.logExists(data.logId))) {
                is ProgressRules.Plan.Apply -> {
                    val log = store.log(data.logId)
                    if (p.after != p.before) store.update(p.after)
                    store.deleteLog(data.logId)
                    if (!store.cancelQueuedPlus(data.logId)) {
                        val op = "phone:undo:${newId()}"
                        val hash = hashOf("UNDO", data.before.id, data.logId)
                        store.saveOp(OpRecord(op, hash, data.before.id, data.logId, now))
                        store.enqueue(OutboxEntry(opId = op, hash = hash, kind = "UNDO", itemId = data.before.id, logId = data.logId, param = json.encodeToString(OpParam.serializer(), OpParam(undo = data, log = log)), at = now))
                    }
                    // A +1 right after Undo is a new, intended tap, not the second half of a double tap.
                    lastPlusAt.remove(data.before.id)
                    Result.Done(p.before, p.after, null, false)
                }
                is ProgressRules.Plan.Refuse -> Result.Refused(p.reason, cur)
            }
        }
    }

    companion object {
        /** The timer's operation id: the same session always has the same id, before and after a restart. */
        fun timerOpId(n: TimerNote) = "timer:${n.itemId}:${n.start}"
    }
}

/** B04b: the fields that only progress operations change (a +1, timer, sync, correction). Everything else is a plain edit. */
data class ProgressFields(
    val chapter: Int, val minutesLeft: Int?, val hoursPlayed: Double, val percent: Int,
    val season: Int, val episode: Int, val lastActivityAt: Long?, val achievementPct: Int?,
) {
    fun applyTo(i: Item) = i.copy(chapter = chapter, minutesLeft = minutesLeft, hoursPlayed = hoursPlayed, percent = percent,
        season = season, episode = episode, lastActivityAt = lastActivityAt, achievementPct = achievementPct)

    companion object {
        val NAMES = setOf("chapter", "minutesLeft", "hoursPlayed", "percent", "season", "episode", "lastActivityAt", "achievementPct")
        fun of(i: Item) = ProgressFields(i.chapter, i.minutesLeft, i.hoursPlayed, i.percent, i.season, i.episode, i.lastActivityAt, i.achievementPct)
    }
}

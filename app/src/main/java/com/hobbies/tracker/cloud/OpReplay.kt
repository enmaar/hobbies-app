package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.OpParam
import com.hobbies.tracker.data.OutboxEntry
import com.hobbies.tracker.data.ProgressFields
import com.hobbies.tracker.data.ProgressRules
import kotlinx.serialization.json.Json

/**
 * B04b: an outbox operation planned again on the ONLINE version of its title, with the same B04a rules
 * ([ProgressRules]) that made it on the phone. Pure. Conflict policy (see master-kit/reports/B04b.md §5):
 * - +1, timer: applied on top of whatever the title has online, so two real +1s from two places both count.
 * - linked-app report (SYNC): applied only if the fields it changes still hold the values it read; otherwise dropped
 *   (the next linked-app sync reads again). Its log goes with it.
 * - finish: once; finishing what is already finished online is dropped (no second FINISH log). B17 closeout F01: with
 *   the promotion (D60) planned on the ONLINE titles of that moment ([planFinish]) and sent in the same atomic request.
 * - Undo: puts back the +1's fields only if they still hold what that +1 wrote (a newer change wins); the log is
 *   removed online too. If Undo can't apply, it is dropped and the log stays (as on the phone, B04a).
 * - SET (a correction typed in): the progress fields are set as given, on top of the online title. The latest
 *   correction to reach the online profile wins; increments made elsewhere before it are overwritten by it.
 * Logs keep their original time ([OutboxEntry.at]), so their day and game day never move.
 */
object OpReplay {
    sealed interface Plan {
        /** Write [after] (compare-and-set) and [log] (new) or delete [deleteLogId], as one operation. */
        data class Send(val after: Item, val log: LogEntry?, val deleteLogId: Long?, val promoted: Item? = null) : Plan
        /** Nothing to send. The phone takes the online title; [removeLocalLog] goes, [restoreLog] comes back. */
        data class Drop(val reason: String, val removeLocalLog: Long?, val restoreLog: LogEntry?) : Plan
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun param(e: OutboxEntry): OpParam = runCatching { json.decodeFromString(OpParam.serializer(), e.param) }.getOrDefault(OpParam())

    /**
     * B17 closeout F01: a FINISH with its promotion, planned on the online version of the title and of its moment's
     * titles ([moment], as last read from the online profile). The next title is chosen again by the same rule
     * ([ProgressRules.nextAfterFinish]): only if the finished title is still the moment's current pick online, the moment
     * has no other current pick, and the first Up next title online is the one to promote. So a queue changed on the web
     * meanwhile is respected, and a moment never gets two current picks. Nothing is ever started.
     */
    fun planFinish(e: OutboxEntry, online: Item, moment: List<Item>): Plan {
        val base = plan(e, online)
        val p = param(e)
        if (base !is Plan.Send || p.promote != true) return base
        val next = ProgressRules.nextAfterFinish(online, moment.filter { it.id != online.id } + online, true, e.at)
        return base.copy(promoted = next)
    }

    fun plan(e: OutboxEntry, online: Item): Plan {
        val p = param(e)
        val at = e.at
        fun send(r: ProgressRules.Plan, refusedLog: Long? = e.logId): Plan = when (r) {
            is ProgressRules.Plan.Apply -> Plan.Send(r.after, r.log?.copy(id = e.logId ?: 0, opId = e.opId, at = at), null)
            is ProgressRules.Plan.Refuse -> Plan.Drop(r.reason.name, refusedLog, null)
        }
        return when (e.kind) {
            "PLUS" -> send(ProgressRules.plus(online, p.amount, at))
            "TIMER" -> send(ProgressRules.timer(online, p.minutes ?: 0, at))
            "SYNC" -> {
                val old = p.old; val new = p.new
                if (old == null || new == null) Plan.Drop("UNREADABLE", e.logId, null)
                else send(ProgressRules.sync(old.copy(id = online.id), new.copy(id = online.id), online, p.minutes ?: 0, p.units ?: 0.0, at))
            }
            "FINISH" -> send(ProgressRules.finish(online, at))
            "UNDO" -> {
                val u = p.undo
                if (u == null) Plan.Drop("UNREADABLE", null, p.log)
                else when (val r = ProgressRules.undo(online, u, true)) {
                    is ProgressRules.Plan.Apply -> Plan.Send(r.after, null, e.logId)
                    is ProgressRules.Plan.Refuse -> Plan.Drop(r.reason.name, null, p.log)
                }
            }
            "SET" -> {
                val s = p.set
                if (s == null) Plan.Drop("UNREADABLE", null, null) else Plan.Send(ProgressFields.of(s).applyTo(online), null, null)
            }
            else -> Plan.Drop("UNKNOWN", null, null)
        }
    }
}

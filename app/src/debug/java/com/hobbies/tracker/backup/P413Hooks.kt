package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.generation.GenPrivacy
import com.hobbies.tracker.generation.GenQueue
import com.hobbies.tracker.generation.GenRequest
import com.hobbies.tracker.generation.GenState
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.MockPng
import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.PictureLibrary
import com.hobbies.tracker.ui.screens.GenQueueLab
import java.io.ByteArrayInputStream
import java.security.MessageDigest

/**
 * P4-13a generation queue (D154), Hobbies Test only, on the FREE in-app mock gateway. KEY=value lines. Commands,
 * comma-separated, run in order:
 *   plan              : plans the three sample jobs (companion, boss, hero; asked in that order).
 *   plan_private      : asks for a PRIVATE picture: must be refused, nothing written.
 *   plan:<cat>:<n>    : plans one extra job for category <cat> (hero|boss|companion) on target lab.p4-13.<cat>-<n>.
 *   run               : one queue pass.
 *   script:<step>     : the mock's NEXT send does <step> (ok, bad_output, charged_failure, free_refusal, timeout, corrupt_bytes).
 *   down:<provider> / up:<provider> : a mock provider is (not) reachable (mock-provider, mock-provider-b).
 *   offline:on|off    : the whole gateway is unreachable (the request may or may not have arrived).
 *   ceiling:<cents>   : the mock month's cap.
 *   cancel:<target> / requeue:<target> / settle_held:<target> : on the newest job for that library target.
 *   conflict:<target> : puts OTHER bytes at <target> version 1 in the library first (A-L6: the job must use version 2).
 *   get               : counts (always printed last).
 */
object P413Hooks {
    private suspend fun newest(q: GenQueue, target: String) = q.jobs().filter { it.targetAsset == target }.maxByOrNull { it.ordinal * 10 + it.attempt }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val q = Generation.get(app) ?: run { line("GEN", "disabled"); return }
        val mock = Generation.mock(app)!!
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "plan" -> {
                    val r = GenQueueLab.samples().map { q.plan(it) }
                    line("PLAN_ADDED", r.count { it is GenQueue.Planned.Added }); line("PLAN_EXISTING", r.count { it is GenQueue.Planned.Existing })
                    line("PLAN_REFUSED", r.count { it is GenQueue.Planned.Refused })
                }
                cmd == "plan_private" -> {
                    val n0 = q.jobs().size
                    val r = q.plan(GenRequest("hero", "lab.p4-13.private", "ent_lab:p4-13:private", privacy = GenPrivacy.PRIVATE, route = "mock-hero"))
                    line("PRIVATE", if (r is GenQueue.Planned.Refused) "REFUSED" else "PLANNED"); line("PRIVATE_WRITTEN", q.jobs().size - n0)
                }
                cmd.startsWith("plan:") -> {
                    val (_, cat, n) = cmd.split(':')
                    val r = q.plan(GenRequest(cat, "lab.p4-13.$cat-$n", "ent_lab:p4-13:$cat-$n", route = "mock-$cat"))
                    line("PLAN_ONE", r.javaClass.simpleName.uppercase())
                }
                cmd == "run" -> {
                    val r = q.runOnce()
                    line("RUN_ASKED", r.asked); line("RUN_READY", r.ready); line("RUN_DEFERRED", r.deferred); line("RUN_OFFLINE", r.offline)
                    line("RUN_UNCERTAIN", r.uncertain); line("RUN_RETRY", r.retry); line("RUN_FAILED", r.failed); line("RUN_UNREACHABLE", r.unreachable)
                    line("RUN_REATTACHED", r.reattached)
                }
                cmd.startsWith("script:") -> mock.script(cmd.removePrefix("script:"))
                cmd.startsWith("down:") -> mock.setDown(cmd.removePrefix("down:"), true)
                cmd.startsWith("up:") -> mock.setDown(cmd.removePrefix("up:"), false)
                cmd.startsWith("offline:") -> mock.setUnreachable(cmd.removePrefix("offline:") == "on")
                cmd.startsWith("ceiling:") -> mock.setCeiling(cmd.removePrefix("ceiling:").toLong())
                cmd.startsWith("cancel:") -> {
                    val j = newest(q, cmd.removePrefix("cancel:"))
                    val r = j?.let { q.cancel(it.jobId) }
                    line("CANCEL", when (r) { is GenQueue.CancelResult.Done -> if (r.sent) "CANCELLED_SENT" else "CANCELLED_NOTHING_SENT"; is GenQueue.CancelResult.Refused -> "REFUSED"; null -> "NONE" })
                }
                cmd.startsWith("requeue:") -> {
                    val j = newest(q, cmd.removePrefix("requeue:"))
                    val r = j?.let { q.requeue(it.jobId) }
                    line("REQUEUE", (r as? GenQueue.Planned.Added)?.job?.ordinal ?: r?.javaClass?.simpleName?.uppercase() ?: "NONE")
                }
                cmd.startsWith("settle_held:") -> line("SETTLED_HELD", newest(q, cmd.removePrefix("settle_held:"))?.let { mock.settleHeld(it.logicalKey) } ?: false)
                cmd.startsWith("conflict:") -> {
                    val target = cmd.removePrefix("conflict:")
                    val png = MockPng.of("other bytes for $target")
                    val sha = MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    Libraries.sources["testx"] = { _, _ -> AssetSource { ByteArrayInputStream(png) } }
                    val lib = Libraries.get(app)
                    lib.register(AssetVersion(target, 1, "lab", sha, png.size.toLong(), "image/png", 64, 64, "testx:$sha", createdAt = System.currentTimeMillis(), refs = setOf("ent_lab:p4-13:someone-else")))
                    line("CONFLICT_FETCH", lib.fetch(target, 1).javaClass.simpleName.uppercase())
                    val r = q.plan(GenRequest("hero", target, "ent_lab:p4-13:$target", route = "mock-hero"))
                    line("CONFLICT_PLAN", r.javaClass.simpleName.uppercase())
                }
                cmd == "get" -> Unit
                else -> line("UNKNOWN_COMMAND", cmd)
            }
        }
        // ---- counts ----
        val jobs = q.jobs()
        line("JOBS", jobs.size)
        for (s in listOf(GenState.PLANNED, GenState.DISPATCHED, GenState.READY, GenState.STORED, GenState.DEFERRED_BUDGET, GenState.OFFLINE_WAIT,
            GenState.NEEDS_REVIEW, GenState.RETRYABLE_FAILURE, GenState.PERMANENT_FAILURE, GenState.CANCELLED_UNRELEASED, GenState.STALE_DEPENDENCY)) {
            line("STATE_" + s.name, jobs.count { it.state == s })
        }
        val st = mock.state
        line("SENDS", st.sends); line("COMMITTED", st.committed); line("CEILING", st.ceilingCents)
        // The order the mock booked its tries in (the queue's priority order shows here), by category.
        line("SEND_ORDER", st.records.entries.sortedBy { it.value.seq }.joinToString(">") { it.key.split(':')[1] })
        val lib = Libraries.get(app)
        val rows = lib.rows()
        val gen = rows.filter { it.source.startsWith("gen:") }
        line("LIB_ROWS", rows.size); line("LIB_GEN", gen.size); line("LIB_GEN_READY", gen.count { it.state == DownloadState.READY })
        line("LIB_GEN_FILES_OK", gen.count { v -> v.state == DownloadState.READY && lib.blobFile(v.sha256).let { f -> f.isFile && PictureLibrary.sha256(f) == v.sha256 } })
        line("LIB_GEN_OWNED", gen.count { v -> jobs.any { it.jobId in v.refs && it.entitlementRef in v.refs } })
        line("LIB_DB_VERSION", Libraries.database(app).openHelper.readableDatabase.version)
        line("READY_TARGETS", jobs.filter { it.state == GenState.READY }.joinToString("|") { "${it.targetAsset}@${it.storedVersion}" })
        line("HISTORY_SET", Generation.history(app) != null)
    }
}

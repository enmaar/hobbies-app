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
 *   cost:<target>     : the mock journal's exact booking of each try of the newest job for <target>:
 *                       COST_T1 / COST_T2 = spent cents/held cents/outcome (external review F08).
 *   libfp             : fingerprints of the picture library (every row's metadata, SHA-256 and state, every owner ref):
 *                       of the copy the smoke test took of the OLDER build's library.db (files/p413-libv1/) and of the
 *                       live database after the update (external review F08: the v1 -> v2 migration moved nothing).
 *   first:<target> / normal:<target> : P4-13b (D160) the owner's "Do this first" / "Back to normal order" on the newest
 *                       job for that target: PRIORITY=DONE|REFUSED|NONE, PRIORITY_KEYS_SAME=true|false (job id + keys unchanged).
 *   workshop          : P4-13b the AI Workshop page as data: WS_SUMMARY, WS_LINES (label/status/first, fixed texts only, in
 *                       page order), WS_OTHER_SAVE and WS_LEAK (true if any text holds a target, entitlement, job ID or key);
 *                       WS_PAGE_SHOWN / WS_PAGE_LINES: the real page was composed and how many job lines it listed.
 *   pic:backup        : P5-PICa a folder backup into the test folder (its picture copies are then "backed up"): PIC_BACKUP=ok|failed.
 *   pic:raise:<cents> : P5-PICa (D306) the owner's raise tap for this month: PIC_RAISE=RAISED|REFUSED:<why>.
 *   pic:raise_old:<cents> : the same tap shown for LAST month: must be refused.
 *   pic:budget        : PIC_MONTH, PIC_NOTICE8, PIC_ASK_RAISE, PIC_OFFERS (the Workshop's view of the month).
 *   get               : counts (always printed last; P5-PICa adds BACKED_UP, MOCK_ACKED, SERVER_COPIES, RUN_ACKED on run).
 */
object P413Hooks {
    private const val VERSIONS_Q = "SELECT assetId, version, kind, sha256, bytes, mime, width, height, source, provider, model, promptVersion, " +
        "jobRef, createdAt, spoiler, revealed, canonical, state, attempts, lastError, verifiedAt FROM asset_versions ORDER BY assetId, version"
    private const val REFS_Q = "SELECT assetId, version, ref FROM asset_refs ORDER BY assetId, version, ref"

    private fun lines(cur: android.database.Cursor): List<String> = cur.use { c ->
        buildList { while (c.moveToNext()) add((0 until c.columnCount).joinToString("\u001f") { i -> if (c.isNull(i)) "\u0000" else c.getString(i) }) }
    }

    private fun fingerprint(versions: List<String>, refs: List<String>): String =
        MessageDigest.getInstance("SHA-256").digest((versions + "--refs--" + refs).joinToString("\n").toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** P5-15 (D437): this hook's own lab targets (lab.p4-13.*, plus the P4-13b / P5-PIC lab targets). */
    private fun lab(target: String) = target.startsWith("lab.")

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
                    line("RUN_REATTACHED", r.reattached); line("RUN_ACKED", r.acked)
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
                cmd.startsWith("cost:") -> {
                    val target = cmd.removePrefix("cost:")
                    for (t in 1..2) {
                        val r = mock.state.records.entries.filter { it.key.split(':')[2] == target && it.key.contains(":t$t#") }.maxByOrNull { it.value.seq }?.value
                        line("COST_T$t", r?.let { "${it.spentCents}/${it.heldCents}/${it.outcome}" } ?: "none")
                    }
                }
                cmd == "libfp" -> {
                    val old = java.io.File(app.filesDir, "p413-libv1/library.db")
                    if (old.isFile) {
                        val db = android.database.sqlite.SQLiteDatabase.openDatabase(old.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
                        try {
                            val v = lines(db.rawQuery(VERSIONS_Q, null)); val r = lines(db.rawQuery(REFS_Q, null))
                            line("LIB_FP_BEFORE", fingerprint(v, r)); line("LIB_FP_BEFORE_ROWS", v.size); line("LIB_FP_BEFORE_REFS", r.size)
                        } finally { db.close() }
                    } else line("LIB_FP_BEFORE", "none")
                    val live = Libraries.database(app).openHelper.readableDatabase
                    val v = lines(live.query(VERSIONS_Q)); val r = lines(live.query(REFS_Q))
                    line("LIB_FP_NOW", fingerprint(v, r)); line("LIB_FP_NOW_ROWS", v.size); line("LIB_FP_NOW_REFS", r.size)
                }
                cmd.startsWith("first:") || cmd.startsWith("normal:") -> {
                    val j = newest(q, cmd.substringAfter(':'))
                    val r = j?.let { q.setOwnerFirst(it.jobId, cmd.startsWith("first:")) }
                    line("PRIORITY", when (r) { is GenQueue.PriorityResult.Done -> "DONE"; is GenQueue.PriorityResult.Refused -> "REFUSED"; null -> "NONE" })
                    val after = j?.let { q.jobs().firstOrNull { x -> x.jobId == it.jobId } }
                    line("PRIORITY_KEYS_SAME", after != null && after.logicalKey == j.logicalKey && after.requestKey == j.requestKey)
                }
                cmd == "workshop" -> {
                    val jobs = q.jobs()
                    val v = com.hobbies.tracker.generation.Workshop.view(jobs, Generation.history(app))
                    line("WS_SUMMARY", v.summary)
                    line("WS_LINES", v.lines.joinToString("|") { "${it.label}/${it.status}/${if (it.ownerFirst) "first" else "-"}" })
                    line("WS_OTHER_SAVE", v.otherSave)
                    val secrets = jobs.flatMap { listOf(it.targetAsset, it.entitlementRef, it.jobId, it.logicalKey, it.requestKey) }
                    val texts = v.lines.flatMap { listOf(it.label, it.status, it.spoken) } + v.summary
                    line("WS_LEAK", texts.any { t -> secrets.any { s -> t.contains(s) } })
                    line("WS_PAGE_SHOWN", com.hobbies.tracker.ui.screens.WorkshopState.shown)
                    line("WS_PAGE_LINES", com.hobbies.tracker.ui.screens.WorkshopState.linesDrawn)
                }
                cmd == "pic:backup" -> {
                    val folder = FileDocStore(java.io.File(app.filesDir, "test-backup-folder"))
                    Backups.testFolder = folder
                    line("PIC_BACKUP", runCatching { Backups.writeToFolderForTest(app, folder) }.fold({ "ok" }, { "failed: " + Backups.friendly(it) }))
                }
                cmd.startsWith("pic:raise:") || cmd.startsWith("pic:raise_old:") -> {
                    val cents = cmd.substringAfterLast(':').toLong()
                    val month = if (cmd.startsWith("pic:raise_old:")) java.time.YearMonth.parse(mock.month()).minusMonths(1).toString() else mock.month()
                    line("PIC_RAISE", when (val r = q.raise(cents, month)) { is com.hobbies.tracker.generation.GenRaise.Raised -> "RAISED"; is com.hobbies.tracker.generation.GenRaise.Refused -> "REFUSED:" + r.why })
                }
                cmd == "pic:budget" -> {
                    val b = q.budget()
                    line("PIC_MONTH_OK", b?.month == mock.month()); line("PIC_NOTICE8", b?.notice8)
                    line("PIC_ASK_RAISE", b != null && com.hobbies.tracker.generation.Workshop.askRaise(b, com.hobbies.tracker.generation.Workshop.view(q.jobs(), Generation.history(app))))
                    line("PIC_OFFERS", b?.offers?.joinToString("|"))
                }
                cmd == "get" -> Unit
                else -> line("UNKNOWN_COMMAND", cmd)
            }
        }
        // ---- counts ----
        // P5-15 (D437): only this hook's own lab jobs and pictures (targets `lab.…`) are counted, so jobs other sections
        // left in the same full-run shard (hero creator, wardrobe looks: `hero.…`, `evo.…`) can't shift the numbers.
        // SENDS / COMMITTED / CEILING stay the mock month's totals (sections compare them against their own start).
        val all = q.jobs()
        val jobs = all.filter { lab(it.targetAsset) }
        line("JOBS", jobs.size); line("OTHER_JOBS", all.size - jobs.size)
        // P5-15 low: other sections' jobs the queue would still send on a run (the section asserts none after its own runs,
        // so none can be sent in the middle of its checks and shift SENDS). A budget-deferred job only waits for an owner
        // envelope (nothing is sent while it lacks one), so it doesn't count; the states are printed for a failure.
        val otherWaiting = all.filter { !lab(it.targetAsset) && it.state.askable && it.state != GenState.DEFERRED_BUDGET }
        line("OTHER_WAITING", otherWaiting.size); line("OTHER_WAITING_STATES", otherWaiting.joinToString("|") { it.state.name })
        for (s in listOf(GenState.PLANNED, GenState.DISPATCHED, GenState.READY, GenState.STORED, GenState.DEFERRED_BUDGET, GenState.OFFLINE_WAIT,
            GenState.NEEDS_REVIEW, GenState.RETRYABLE_FAILURE, GenState.PERMANENT_FAILURE, GenState.CANCELLED_UNRELEASED, GenState.STALE_DEPENDENCY)) {
            line("STATE_" + s.name, jobs.count { it.state == s })
        }
        val st = mock.state
        line("SENDS", st.sends); line("COMMITTED", mock.committedNow()); line("CEILING", mock.ceilingNow())
        // The order the mock booked its tries in (the queue's priority order shows here), by category.
        line("SEND_ORDER", st.records.entries.filter { lab(it.key.split(':')[2]) }.sortedBy { it.value.seq }.joinToString(">") { it.key.split(':')[1] })
        val lib = Libraries.get(app)
        val rows = lib.rows()
        val gen = rows.filter { it.source.startsWith("gen:") && lab(it.assetId) }
        line("LIB_ROWS", rows.size); line("LIB_GEN", gen.size); line("LIB_GEN_READY", gen.count { it.state == DownloadState.READY })
        line("LIB_GEN_FILES_OK", gen.count { v -> v.state == DownloadState.READY && lib.blobFile(v.sha256).let { f -> f.isFile && PictureLibrary.sha256(f) == v.sha256 } })
        line("LIB_GEN_OWNED", gen.count { v -> jobs.any { it.jobId in v.refs && it.entitlementRef in v.refs } })
        line("LIB_DB_VERSION", Libraries.database(app).openHelper.readableDatabase.version)
        line("READY_TARGETS", jobs.filter { it.state == GenState.READY }.joinToString("|") { "${it.targetAsset}@${it.storedVersion}" })
        line("HISTORY_SET", Generation.history(app) != null)
        line("BACKED_UP", Generation.backedUp(app).size); line("MOCK_ACKED", st.acked.size); line("SERVER_COPIES", mock.serverCopies())
    }
}

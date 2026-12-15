package com.hobbies.tracker.generation

import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Fetched
import com.hobbies.tracker.pictures.PictureLibrary
import com.hobbies.tracker.pictures.Registered
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * P4-13a (D154): the phone's generation queue. It keeps the jobs (in `library.db`), asks the gateway about them in
 * priority order and puts every delivered picture into the permanent picture library (P4-11), where it is downloaded and
 * checked like any other picture.
 *
 * Its promises:
 *  - Planning is idempotent: the same request (same target, entitlement, save history, versions, profile, ordinal) is
 *    one job, however often it is asked for. A PRIVATE request never becomes a job (G09).
 *  - Record before send: a job is written as DISPATCHED before the gateway is asked, so after a crash the same try is
 *    asked again. Asking never sends twice (the journal keeps one intent per logical key).
 *  - Order (D154 (c)): hero, boss victories, companion evolutions, the rest; oldest first. A job that does not fit the
 *    budget waits (DEFERRED_BUDGET); nothing is dropped.
 *  - At most two paid tries per job (D154 (d)); then only the owner's re-queue (the next ordinal) asks again.
 *  - A delivered picture whose target version already holds other bytes is stored as the next version, with its owners
 *    (P4-11 A-L6: a conflict never leaves an entitlement without its picture). Bytes already accepted are never replaced.
 *  - A job of another save history (after a restore of another save) is never sent: STALE_DEPENDENCY. Planning it again
 *    in its own history revives it (same key: the journal answers what it already has). With no hero (no history at
 *    all) nothing changes and nothing is asked.
 *  - A delivered picture stays attached (review B-F1): an exact restore of the same save replaces the library's rows, so
 *    every run first checks each stored or ready job's row (same bytes, owned by its entitlement) and stores it again from
 *    the job's own record when it is gone. Nothing is sent or paid for that.
 *  - A delivered picture whose bytes the library finally refuses (FAILED) counts as a failed try (review B-F2): the
 *    second try, or the owner's re-queue, instead of waiting forever.
 *  - External review F04: a pass works for ONE save: the restore generation and the save history it started with. A
 *    picture is registered only if, under the library lock and in the same step, neither has changed; otherwise it is
 *    kept aside on its job (its charge too) and stored on a later pass of its own save, never in another save's library.
 *  - External review F05: a ready job's picture must be READY in the library and owned by its entitlement and its job;
 *    a restored row that is pending or lost an owner is repaired from the job's record (nothing sent). A version search
 *    that meets many other pictures remembers where it stopped, so it always reaches a free version.
 *  - External review F06: at most [GenWire.MAX_JOBS] jobs go in one batch; more go in further batches of the same pass,
 *    highest priority first, each written as DISPATCHED before it is sent.
 */
class GenQueue(
    private val store: JobStore,
    private val gateway: GenGateway,
    private val library: PictureLibrary,
    private val app: String,
    /** The current save's history ([GenKeys.historyId]), or null before a hero exists. */
    private val history: () -> String?,
    private val now: () -> Long = System::currentTimeMillis,
    private val newJobId: () -> String = GenRules::newJobId,
    /** P5-PICa (D303): this picture (sha256) has a checked copy in the backup folder (a backup that used it succeeded). */
    private val backedUp: (String) -> Boolean = { false },
    /** P5-PICa: the logical keys whose server copy this phone already confirmed (local only, never in a backup). */
    private val acks: AckStore = AckStore.Memory(),
    /**
     * P5-PICa (§2.9, closes P4-12a A-N3 for generated pictures): puts a picture's bytes back from the backup folder's
     * copies (checked like a restore) when its server copy is gone. True when the library now has them.
     */
    /** P5-PICa: put a gone picture back from the backup folder: true = repaired, false = no good copy there, null = the folder
     *  could not be read now (try again on a later pass; never "lost" because of a passing folder problem). */
    private val repair: suspend (assetId: String, version: Int, stillOurs: () -> Boolean) -> Boolean? = { _, _, _ -> false },
    /** Closeout F02: the backup folder holds a whole, exact copy of this picture right now (read back and hashed). */
    private val backupCopy: suspend (sha256: String, bytes: Long) -> Boolean = { _, _ -> false },
) {
    private val lock = Mutex()
    /** The save this pass works for: the restore generation and the history it started with (F04). */
    private var passGen: Long = 0
    private var passHistory: String = ""

    sealed interface Planned {
        data class Added(val job: GenJob) : Planned
        data class Existing(val job: GenJob) : Planned
        data class Refused(val reason: String) : Planned
    }

    data class Run(
        val asked: Int = 0, val ready: Int = 0, val stored: Int = 0, val deferred: Int = 0, val offline: Int = 0,
        val uncertain: Int = 0, val retry: Int = 0, val failed: Int = 0, val cancelled: Int = 0, val stale: Int = 0,
        val unreachable: Boolean = false, val rejected: String? = null, val reattached: Int = 0, val acked: Int = 0,
    )

    suspend fun jobs(): List<GenJob> = store.all()

    /** P5-PICa: the month's read-out from the gateway's last answer (null until it answered once). */
    fun budget(): GenBudget? = gateway.budget()

    /** Review B-3: asks the gateway again (the page opening); the last read-out when it can't be reached. */
    suspend fun refreshBudget(): GenBudget? = try { gateway.refreshBudget() } catch (e: Exception) {
        // Round 2 B-N3: any failure (also a key-store error) keeps the last read-out; the page never crashes on it.
        // Closeout F06: but never a read-out of ANOTHER month (December's numbers on 1 January): then nothing is shown.
        if (e is kotlinx.coroutines.CancellationException) throw e
        gateway.budget()?.takeIf { it.month == brusselsMonth(now()) }
    }

    private fun brusselsMonth(at: Long): String =
        java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.of("Europe/Brussels")).let { "%04d-%02d".format(it.year, it.monthValue) }

    /** P5-PICa (D306): the owner's tap on "Allow up to EUR N" for [month] (the month the question was shown for). */
    suspend fun raise(newTotalCents: Long, month: String): GenRaise =
        try { gateway.raise(newTotalCents, month, now()) } catch (e: IOException) { GenRaise.Refused("the art service can't be reached; try again later", null) }

    suspend fun plan(r: GenRequest): Planned = lock.withLock {
        GenRules.problem(r)?.let { why ->
            store.event(GenEvent(now(), "gen-refused", "request", why))
            return Planned.Refused(why)
        }
        val h = history() ?: return Planned.Refused("no save history yet (create the hero first)")
        val t = now()
        val j = GenJob(newJobId(), r.category, r.targetAsset, r.targetVersion, r.entitlementRef, h, r.identityVersion, r.canonVersion,
            r.profile, r.ordinal, r.privacy, r.route, r.priority ?: GenRules.priorityOf(r.category), 1, GenState.PLANNED, t, t)
        store.byRequest(j.requestKey)?.let { old ->
            if (old.state == GenState.STALE_DEPENDENCY) {
                val back = old.copy(state = GenState.PLANNED, reason = "planned again in its own save history", updatedAt = t)
                store.update(back, GenEvent(t, "gen-revive", old.jobId, "planned again in its own save history"))
                return Planned.Existing(back)
            }
            return Planned.Existing(old)
        }
        if (!store.insert(j, GenEvent(t, "gen-plan", j.jobId, "${j.category} t1 #${j.ordinal}"))) {
            return Planned.Existing(store.byRequest(j.requestKey) ?: return Planned.Refused("could not be written"))
        }
        Planned.Added(j)
    }

    /** One pass: stale check, finish delivered pictures, then ask the gateway about every askable job. Safe to repeat. */
    suspend fun runOnce(): Run = lock.withLock {
        repairTried.clear()
        var run = Run()
        // A restore is running: nothing now (the next pass works for whichever save it leaves). F04: the generation is read
        // BEFORE the history, so a restore that finishes in between shows as a changed generation at registration.
        val g0 = library.generationNow() ?: return run
        // No hero yet (or a restored save without one): there is no save history to work for. Nothing changes (review
        // B-F3: a missing history never makes jobs stale) and nothing is asked.
        val h = history() ?: return run
        passGen = g0; passHistory = h
        // 1. Another save history: never sent, and never stored into this save's library. Planning it again in its own
        //    history revives it; the journal then answers what it already has (nothing is paid twice).
        for (j in store.all().filter { !it.state.final && it.history != h }) {
            save(j.copy(state = GenState.STALE_DEPENDENCY, reason = "planned for another save history"), "gen-stale")
            run = run.copy(stale = run.stale + 1)
        }
        // 2. Review B-F1 / external review F05: a stored or ready picture of this history whose library row is gone (an
        //    exact restore replaced the rows), holds other bytes, lost an owner, or (for a READY job) is not READY there, is
        //    stored again from the job's own record: the same bytes re-register (owners added) and download again.
        for (j in store.all().filter { (it.state == GenState.READY || it.state == GenState.STORED) && it.history == h && it.asset != null }) {
            val v = j.storedVersion?.let { library.row(j.targetAsset, it) }
            if (v != null && v.sha256 == j.asset!!.sha256 && j.entitlementRef in v.refs && j.jobId in v.refs &&
                (j.state == GenState.STORED || v.state == DownloadState.READY)) continue
            val back = save(j.copy(state = GenState.VALIDATED, reason = "its picture was not in the library (restore); stored again"), "gen-reattach")
            run = tally(run.copy(reattached = run.reattached + 1), finish(back))
        }
        // 3. Pictures already delivered: check, store and download (also after a crash in the middle).
        for (j in store.all().filter { it.state in DELIVERED_STEPS }) run = tally(run, finish(j))
        // 3b. P5-PICa (D303): a picture that is READY here AND has a checked copy in the backup folder is confirmed to the
        //     gateway, which then deletes its server copy. Only after both; asking again is harmless.
        for (j in store.all().filter { it.state == GenState.READY && it.history == h && it.asset?.source?.startsWith("gen:") == true && !acks.has(it.logicalKey) }) {
            val a = j.asset!!
            if (!backedUp(a.sha256)) continue
            // Closeout F02: an old mark and a READY row are not proof. Right before the (destructive) ack, the phone's own
            // file must read back with exactly these bytes AND the backup folder must hold an exact copy now.
            val ver = j.storedVersion ?: continue
            if (!library.fileVerified(j.targetAsset, ver, a.sha256)) continue
            if (!stillOurs()) break
            if (!backupCopy(a.sha256, a.bytes)) continue
            val ok = try { gateway.ack(j.logicalKey, a.sha256) } catch (e: IOException) { break }
            if (ok) { acks.add(j.logicalKey); store.event(GenEvent(now(), "gen-acked", j.jobId, "server copy may go")); run = run.copy(acked = run.acked + 1) }
        }
        // 4. Ask about the rest, in priority order, in batches of at most GenWire.MAX_JOBS (F06): each batch is written
        //    as DISPATCHED just before it goes out, so after a crash exactly the jobs that may have been sent are asked again.
        val due = store.all().filter { it.state.askable && it.history == h && it.privacy == GenPrivacy.ORDINARY }.sortedWith(GenRules.ORDER)
        for (part in due.chunked(GenWire.MAX_JOBS)) {
            // A restore started since this pass began: the rest waits for the next pass (it works for the right save).
            if (!stillOurs()) break
            val sent = part.map { save(it.copy(state = GenState.DISPATCHED, reason = null), "gen-dispatch") }
            val text = try {
                gateway.ask(GenWire.jobBatch(app, h, sent))
            } catch (e: IOException) {
                // Unknown whether the gateway got it: the jobs stay DISPATCHED and are asked again (never sent twice).
                for (j in sent) save(j.copy(reason = "gateway unreachable; will ask again"), null)
                return run.copy(unreachable = true)
            }
            val results = when (val p = GenWire.parseResults(text, sent.associate { it.jobId to it.logicalKey })) {
                is GenWire.Parsed.Ok -> p.value
                is GenWire.Parsed.Rejected -> {
                    store.event(GenEvent(now(), "gen-bad-answer", "*", GenRules.safeText(p.reason) ?: ""))
                    for (j in sent) save(j.copy(reason = GenRules.safeText("the gateway's answer was refused: " + p.reason)), null)
                    return run.copy(rejected = p.reason)
                }
            }
            val byId = sent.associateBy { it.jobId }
            run = run.copy(asked = run.asked + sent.size)
            for (r in results) run = tally(run, apply(byId.getValue(r.jobId), r))
        }
        run
    }

    /** True while the save this pass started for is still the current save (no restore since, same history). */
    private fun stillOurs(): Boolean = library.generationNow() == passGen && history() == passHistory

    private fun tally(r: Run, s: GenState): Run = when (s) {
        GenState.READY -> r.copy(ready = r.ready + 1)
        GenState.STORED -> r.copy(stored = r.stored + 1)
        GenState.DEFERRED_BUDGET -> r.copy(deferred = r.deferred + 1)
        GenState.OFFLINE_WAIT -> r.copy(offline = r.offline + 1)
        GenState.NEEDS_REVIEW -> r.copy(uncertain = r.uncertain + 1)
        GenState.RETRYABLE_FAILURE -> r.copy(retry = r.retry + 1)
        GenState.PERMANENT_FAILURE -> r.copy(failed = r.failed + 1)
        GenState.CANCELLED_UNRELEASED -> r.copy(cancelled = r.cancelled + 1)
        else -> r
    }

    private suspend fun save(j: GenJob, event: String?): GenJob {
        val u = j.copy(updatedAt = now(), reason = GenRules.safeText(j.reason))
        store.update(u, event?.let { GenEvent(u.updatedAt, it, u.jobId, "${u.state} t${u.attempt}${u.reason?.let { r -> ": $r" } ?: ""}".take(200)) })
        return u
    }

    private suspend fun apply(j0: GenJob, r: GenResult): GenState {
        val j = j0.copy(answer = r.answer.name, reason = r.reason, intent = r.intent ?: j0.intent, charged = j0.charged || r.charged)
        return when (r.answer) {
            GenAnswer.DELIVERED -> finish(save(j.copy(state = GenState.RESULT_RECEIVED, asset = r.asset, receipt = r.receipt), "gen-delivered"))
            GenAnswer.DEFERRED -> save(j.copy(state = GenState.DEFERRED_BUDGET), "gen-deferred").state
            GenAnswer.OFFLINE -> save(j.copy(state = GenState.OFFLINE_WAIT), "gen-offline").state
            GenAnswer.UNCERTAIN -> save(j.copy(state = GenState.NEEDS_REVIEW), "gen-uncertain").state
            GenAnswer.REFUSED -> save(j.copy(state = GenState.PERMANENT_FAILURE), "gen-refused").state
            GenAnswer.CANCELLED -> save(j.copy(state = GenState.CANCELLED_UNRELEASED), "gen-cancelled").state
            GenAnswer.FAILED_OUTPUT -> failedTry(j, r.reason ?: "the try failed")
        }
    }

    /** A failed paid try: the second try gets its own key; after two, only the owner's re-queue. */
    private suspend fun failedTry(j: GenJob, why: String): GenState =
        if (j.attempt < GenRules.MAX_ATTEMPTS) save(j.copy(state = GenState.RETRYABLE_FAILURE, attempt = j.attempt + 1, reason = why,
            asset = null, receipt = null), "gen-retry").state
        else save(j.copy(state = GenState.PERMANENT_FAILURE, reason = "$why (two tries used; only the owner re-queues)"), "gen-failed").state

    /** RESULT_RECEIVED -> VALIDATED -> STORED -> READY, as far as it goes now. */
    private suspend fun finish(j0: GenJob, again: Boolean = false): GenState {
        var j = j0
        if (j.state == GenState.RESULT_RECEIVED) {
            val a = j.asset ?: return failedTry(j, "delivered without a picture")
            GenWire.assetProblem(a)?.let { return failedTry(j, "the delivered picture was refused: $it") }
            j = save(j.copy(state = GenState.VALIDATED), "gen-validated")
        }
        if (j.state == GenState.VALIDATED) {
            val a = j.asset!!
            var version = j.storedVersion ?: j.targetVersion
            var stored = false
            // A-L6: the target version already holds other bytes -> the next free version, with its owners.
            for (n in 0 until MAX_VERSION_STEPS) {
                val v = AssetVersion(
                    assetId = j.targetAsset, version = version, kind = j.category, sha256 = a.sha256, bytes = a.bytes, mime = a.mime,
                    width = a.width, height = a.height, source = a.source, provider = a.provider, model = a.model,
                    promptVersion = a.promptVersion, jobRef = j.intent ?: j.jobId, createdAt = now(), refs = setOf(j.entitlementRef, j.jobId),
                )
                // F04: registered only for the save this pass works for (checked with the registration, under the lock).
                when (val reg = library.registerIf(v, passGen) { history() == passHistory && j.history == passHistory }) {
                    null -> return save(j.copy(storedVersion = version, reason = "a restore ran meanwhile; its picture is kept for its own save"),
                        "gen-quarantine").state
                    is Registered.New, is Registered.Same -> { stored = true; break }
                    is Registered.Conflict -> { store.event(GenEvent(now(), "gen-version-bump", j.jobId, "version $version holds other bytes")); version++ }
                    is Registered.Invalid -> return save(j.copy(state = GenState.PERMANENT_FAILURE, reason = "the library refused the picture: ${reg.reason}"), "gen-failed").state
                }
            }
            // F05: the search continues where it stopped on the next pass (never back at the start), so it reaches a free
            // version however many other pictures it meets. Accepted bytes are never replaced.
            if (!stored) return save(j.copy(storedVersion = version, reason = "still looking for a free library version"), null).state
            j = save(j.copy(state = GenState.STORED, storedVersion = version), "gen-stored")
        }
        if (j.state == GenState.STORED) {
            // B-3: downloaded (and marked READY) only for the save this pass works for; a restore since then waits.
            val f = library.fetchIf(j.targetAsset, j.storedVersion!!, passGen) { history() == passHistory && j.history == passHistory }
                ?: return save(j.copy(reason = "a restore ran meanwhile; downloaded later for its own save"), null).state
            return when (f) {
                is Fetched.Ready, is Fetched.AlreadyReady -> save(j.copy(state = GenState.READY, reason = null), "gen-ready").state
                // Review B-F2: the library gave up on these bytes (wrong bytes every time, or not the declared picture):
                // that is a failed try, not a wait.
                is Fetched.Failed -> when {
                    f.v.state == DownloadState.FAILED -> failedTry(j, "the delivered picture's bytes were damaged")
                    // P5-PICa (§2.9): the server copy is gone. Missing bytes NEVER start a paid try: the picture comes back from
                    // the backup folder's copy, or the job tells the owner it is lost (only their "Try again" buys it again).
                    f.reason.contains(GoneException.GONE) -> lostOrRepaired(j)
                    else -> save(j.copy(reason = "download: ${f.reason}"), null).state
                }
                // Its row vanished (a restore ran in between): store it again once from the job's record (B-F1).
                is Fetched.Unknown -> if (again) save(j.copy(reason = "download later: its picture row is gone"), null).state
                    else finish(save(j.copy(state = GenState.VALIDATED, reason = "its picture was not in the library (restore); stored again"), "gen-reattach"), again = true)
                is Fetched.WaitingSpace -> save(j.copy(reason = "waiting for free space"), null).state
                else -> save(j.copy(reason = "download later: ${f.javaClass.simpleName}"), null).state
            }
        }
        return j.state
    }

    /** Jobs whose repair was already tried in this pass (review B-5: the reattach path must not skip it, nor loop). */
    private val repairTried = HashSet<String>()

    private suspend fun lostOrRepaired(j: GenJob): GenState {
        if (repairTried.add(j.jobId)) {
            when (repair(j.targetAsset, j.storedVersion!!) { history() == passHistory && j.history == passHistory }) {
                true -> {
                    store.event(GenEvent(now(), "gen-repaired", j.jobId, "picture put back from the backup folder"))
                    return finish(j, again = true)
                }
                // Review B-2: the folder can't be read right now: the job waits (STORED) and the next pass tries again.
                null -> { repairTried.remove(j.jobId); return save(j.copy(reason = "waiting for the backup folder to put the picture back"), null).state }
                false -> Unit
            }
        }
        return save(j.copy(state = GenState.PERMANENT_FAILURE, reason = LOST), "gen-lost").state
    }

    sealed interface CancelResult {
        data class Done(val job: GenJob, val sent: Boolean) : CancelResult
        data class Refused(val reason: String) : CancelResult
    }

    /** Cancels a job that has not delivered its picture. A booked or held try stays in the journal (never assumed free). */
    suspend fun cancel(jobId: String): CancelResult = lock.withLock {
        val j = store.get(jobId) ?: return CancelResult.Refused("unknown job")
        if (j.state.final || j.state in DELIVERED_STEPS) return CancelResult.Refused("this job is ${j.state}; it can't be cancelled")
        val outcome = if (j.state == GenState.PLANNED && j.intent == null) Cancelled.NOTHING_SENT else try {
            gateway.cancel(j.logicalKey)
        } catch (e: IOException) { return CancelResult.Refused("the gateway is unreachable; try again later") }
        if (outcome == Cancelled.ALREADY_DELIVERED) return CancelResult.Refused("its picture was already delivered; it is kept")
        val sent = outcome == Cancelled.CANCELLED
        // Review B-F7: a job on its second try already paid for its first; say so instead of "nothing was sent".
        val why = when {
            sent -> "cancelled; what was booked stays in the journal"
            j.attempt > 1 || j.charged -> "cancelled; the earlier try stays in the journal"
            else -> "cancelled; nothing was sent"
        }
        CancelResult.Done(save(j.copy(state = GenState.CANCELLED_UNRELEASED, reason = why), "gen-cancel"), sent || j.charged)
    }

    /**
     * The owner's re-queue of a failed or cancelled job: a NEW job with the next ordinal (its own keys, its own tries).
     * Only for the current save history.
     */
    suspend fun requeue(jobId: String): Planned {
        val j = store.get(jobId) ?: return Planned.Refused("unknown job")
        if (j.state != GenState.PERMANENT_FAILURE && j.state != GenState.CANCELLED_UNRELEASED) return Planned.Refused("only a failed or cancelled job is re-queued")
        if (j.history != history()) return Planned.Refused("this job belongs to another save history")
        // D160: the owner's "Do this first" mark goes with the re-queue.
        return plan(GenRequest(j.category, j.targetAsset, j.entitlementRef, j.identityVersion, j.canonVersion, j.profile, j.privacy, j.route,
            j.targetVersion, j.ordinal + 1, priority = j.priority.takeIf { it == GenRules.OWNER_FIRST }))
    }

    sealed interface PriorityResult {
        data class Done(val job: GenJob) : PriorityResult
        data class Refused(val reason: String) : PriorityResult
    }

    /**
     * P4-13b (D160): the owner's "Do this first" (on) or "Back to normal order" (off) for a job still on its way. Under the
     * queue's lock and on a fresh read, so a pass running at the same time never writes an older copy over it. Changes
     * only the priority: same job, same keys, nothing sent, no money intent.
     */
    suspend fun setOwnerFirst(jobId: String, on: Boolean): PriorityResult = lock.withLock {
        val j = store.get(jobId) ?: return PriorityResult.Refused("unknown job")
        if (j.state.final || j.state in DELIVERED_STEPS) return PriorityResult.Refused("this picture is no longer waiting")
        if (j.history != history()) return PriorityResult.Refused("this job belongs to another save")
        val p = if (on) GenRules.OWNER_FIRST else GenRules.priorityOf(j.category)
        if (j.priority == p) return PriorityResult.Done(j)
        val u = j.copy(priority = p, updatedAt = now())
        store.update(u, GenEvent(u.updatedAt, "gen-priority", u.jobId, if (on) "owner first" else "normal order"))
        PriorityResult.Done(u)
    }

    companion object {
        val DELIVERED_STEPS = setOf(GenState.RESULT_RECEIVED, GenState.VALIDATED, GenState.STORED)
        const val MAX_VERSION_STEPS = 50
        /** P5-PICa: the reason of a picture whose server copy is gone and that no backup copy could bring back. */
        const val LOST = "lost: no server copy and no backup copy left; only the owner's Try again buys it again"
    }
}

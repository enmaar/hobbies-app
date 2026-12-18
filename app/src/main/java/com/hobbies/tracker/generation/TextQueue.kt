package com.hobbies.tracker.generation

import com.hobbies.tracker.backup.LocalFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.io.IOException

/** The states of a text job on the phone (the money truth is the journal's; this is only the phone's own view). */
enum class TextState {
    /** Written, not yet asked (also a READY job the consumer asked to have delivered again). */
    PLANNED,
    /** Recorded BEFORE the gateway is asked: after a crash the same try is asked again, never sent twice. */
    DISPATCHED,
    /** The text arrived and passed its checks; it stays in the queue's file until the consumer's sink says "saved". */
    RECEIVED,
    /** The consumer saved the text. Final (the text itself is no longer kept here). */
    READY,
    /** No budget, no approved route or the gateway is busy: waits, never dropped. */
    DEFERRED,
    /** The provider is unreachable: waits, nothing was sent. */
    OFFLINE_WAIT,
    /** The journal holds an uncertain try, or the answer could not be read. Asked again later; never re-sent. */
    NEEDS_REVIEW,
    /** A try failed (billed or a free refusal); the next ask uses the second try's own key. */
    RETRY,
    /** Two tries failed, the gateway refused for good, or the server copy is gone. Only [TextQueue.requeue] asks again. Final. */
    FAILED,
    /** Cancelled. Anything already sent stays in the journal. Final. */
    CANCELLED,
    /** Planned for another save history: never sent. Planning it again in its own history revives it. Final for the run. */
    STALE;

    val final: Boolean get() = this in FINAL
    val askable: Boolean get() = this in ASKABLE

    companion object {
        val FINAL = setOf(READY, FAILED, CANCELLED, STALE)
        val ASKABLE = setOf(PLANNED, DISPATCHED, DEFERRED, OFFLINE_WAIT, NEEDS_REVIEW, RETRY)
    }
}

/** A request to plan one text (design §7). [entitlementRef] is an opaque id, never a title: the journal stores it. */
data class TextRequest(
    val kind: String, val entitlementRef: String, val fields: Map<String, String>, val route: String,
    val ordinal: Int = 1, val privacy: GenPrivacy = GenPrivacy.ORDINARY,
) {
    /** D668: never the field values (a title) in a log line or an error text. */
    override fun toString() = "TextRequest($kind, $entitlementRef, #$ordinal)"
}

@Serializable
data class TextJob(
    val jobId: String, val kind: String, val fields: Map<String, String>, val entitlementRef: String, val history: String,
    val route: String, val ordinal: Int = 1,
    /** The paid try, 1 or 2. */
    val attempt: Int = 1,
    /** Closeout F05: an unknown state (a newer build's) is no longer coerced: that entry is left out on its own. */
    val state: TextState = TextState.NEEDS_REVIEW,
    val createdAt: Long = 0, val updatedAt: Long = 0,
    val profile: String = "std", val identityVersion: Int = 1, val canonVersion: Int = 1,
    /** States, ids and the gateway's short reason only: never a brief value (D668). */
    val reason: String? = null,
    val intent: String? = null, val charged: Boolean = false,
    val sha256: String? = null, val bytes: Long = 0,
    /** The delivered text, only while RECEIVED (dropped once the consumer saved it). */
    val body: String? = null,
    val spentCents: Long = 0,
    /** Not asked before this time (the wait after a free refusal, D666). */
    val notBefore: Long = 0,
    /** True once this job was written as DISPATCHED at least once (a cancel then asks the gateway). */
    val sent: Boolean = false,
    /**
     * The brief's target ([TextWire.target]) as it was when the job was planned. Review B-F6: an entry whose fields no
     * longer hash to it (a changed file) is left out, so a changed file can never ask a different paid question.
     */
    val target: String = "",
    /** Answers for this job that could not be read (damaged on the way); after [TextQueue.MAX_BAD_ANSWERS] it ends. */
    val badAnswers: Int = 0,
    /**
     * Closeout F05: a checksum over the job's whole spending identity and state ([TextQueue.sealOf]), written by the queue
     * on every change. An entry whose seal does not match (a damaged or edited file, also a valid-looking one) is left out:
     * it can never start a send.
     */
    val seal: String = "",
) {
    /** D668: never the fields (a title) or the text itself in a log line or an error text. */
    override fun toString() = "TextJob($jobId, $kind, $state, t$attempt #$ordinal)"
    val brief: TextBrief get() = TextBrief(kind, fields)
    /** The money job of this text job: its category is the brief's kind and its target IS the brief (D662). */
    fun money(): GenJob = GenJob(jobId, kind, TextWire.target(brief), 1, entitlementRef, history, identityVersion, canonVersion, profile,
        ordinal, GenPrivacy.ORDINARY, route, GenRules.priorityOf(kind), attempt, GenState.PLANNED, createdAt, updatedAt)
    val logicalKey: String get() = money().logicalKey
}

/** Where the queue keeps its jobs. A cache: the journal is the truth, so a lost or damaged file costs nothing (D665). */
interface TextStore {
    fun load(): List<TextJob>
    fun save(jobs: List<TextJob>)

    class Memory : TextStore {
        var jobs: List<TextJob> = emptyList()
        /** Tests: the next [save] calls throw (a full disk). */
        var failSaves = 0
        override fun load() = jobs
        override fun save(jobs: List<TextJob>) { if (failSaves > 0) { failSaves--; throw IOException("no space (test)") }; this.jobs = jobs }
    }

    /**
     * One JSON file, written with the shared atomic write. The app keeps it in `noBackupFilesDir`: in no backup, no
     * cloud transfer and no save file (no save-format change). A file that can't be read is moved aside and the queue
     * starts empty: the consumer plans its requests again, gets the same keys and the journal answers what it has.
     */
    class FileBacked(private val file: File) : TextStore {
        @Serializable private data class Doc(val v: Int = 1, val jobs: List<JsonElement> = emptyList())

        override fun load(): List<TextJob> {
            if (!file.isFile) return emptyList()
            val doc = runCatching { json.decodeFromString(Doc.serializer(), file.readText()) }.getOrNull()
            if (doc == null || doc.v != 1) {
                val aside = File(file.path + ".damaged")
                aside.delete()
                if (!file.renameTo(aside)) file.delete()
                return emptyList()
            }
            // Closeout F05: entry by entry, never coerced. An entry with an unknown state, a wrong type or a missing seal is
            // left out on its own (the queue then also checks its seal); the others still load.
            return doc.jobs.mapNotNull { e -> runCatching { json.decodeFromJsonElement(TextJob.serializer(), e) }.getOrNull() }
        }

        override fun save(jobs: List<TextJob>) {
            file.parentFile?.mkdirs()
            LocalFiles.writeAtomic(file, json.encodeToString(Doc.serializer(), Doc(1, jobs.map { json.encodeToJsonElement(TextJob.serializer(), it) })))
        }

        private companion object { val json = Json { ignoreUnknownKeys = true; encodeDefaults = true } }
    }
}

/** The consumer's "save this text". It runs under the queue's lock: it must not call the queue. */
fun interface TextSink {
    /**
     * Saves [body] for [job] and answers true once it is durably saved (idempotent per request: it may be offered the
     * same text again after a crash). [stillOurs] is false once a restore or another save replaced the save this pass
     * works for: then nothing may be saved and the answer is false.
     */
    suspend fun save(job: TextJob, body: String, stillOurs: () -> Boolean): Boolean
}

/**
 * P5-PICb2 (D663, D665, D666; design master-kit/reports/P5-PICb2_design.md §6-§7): the phone's queue for paid TEXT
 * results (an AI-drafted card list, its second check). Its own small queue beside [GenQueue]: nothing here is in the
 * picture library, a Room table, the save file or a backup.
 *
 * The money rules are the journal's; the phone only asks, and asking is always safe: one logical key per paid try
 * (the brief is part of the key, [TextWire.target]), one intent per key in the journal. So a crash, a lost file, a
 * restore or a second phone asks the same key again and gets what is already known; nothing is sent or paid twice.
 * - Record before send: a job is written as DISPATCHED before the request leaves; if that write fails nothing is sent.
 * - One text job per request (the gateway starts at most one new paid text per request).
 * - At most two tries per request ([GenRules.MAX_ATTEMPTS]); a new ordinal only through [requeue] (an owner tap).
 * - After a free refusal the second try waits [WAIT_AFTER_FREE_REFUSAL_MS] and the pass sends nothing new.
 * - A delivered text is offered to the consumer's [TextSink] until it says "saved"; only then READY.
 * - Text is never acked: the server copy stays its 30 days, so [redeliver] is free while it lasts.
 *
 * Reads ([jobs], [job], [latest]) never wait for a pass. [plan], [cancel], [requeue] and [redeliver] wait for a running
 * pass to end (a pass can take as long as the gateway's answer). The [TextSink] runs inside the pass: it must not call
 * the queue's changing methods (it would wait for itself).
 */
class TextQueue(
    private val store: TextStore,
    private val gateway: GenGateway,
    private val app: String,
    private val history: () -> String?,
    /** The save's restore generation (null while a restore runs): a pass works for one save only. */
    private val generation: () -> Long? = { 0L },
    private val now: () -> Long = System::currentTimeMillis,
    private val newJobId: () -> String = GenRules::newJobId,
) {
    private val lock = Mutex()
    @Volatile private var cache: List<TextJob>? = null

    private class StoreFailed : Exception()

    sealed interface Planned {
        data class Added(val job: TextJob) : Planned
        data class Existing(val job: TextJob) : Planned
        data class Refused(val reason: String) : Planned
    }

    sealed interface CancelResult {
        data class Done(val job: TextJob, val sent: Boolean) : CancelResult
        data class Refused(val reason: String) : CancelResult
    }

    data class Run(
        val asked: Int = 0, val ready: Int = 0, val waiting: Int = 0, val deferred: Int = 0, val offline: Int = 0,
        val uncertain: Int = 0, val retry: Int = 0, val failed: Int = 0, val cancelled: Int = 0, val stale: Int = 0,
        val unreachable: Boolean = false, val rejected: String? = null,
        /** P6-01b F04 (D700): due jobs the consumer's dispatch check held back right before they could leave (sent nothing). */
        val held: Int = 0,
    )

    /**
     * Closeout F05/F06: only entries that pass [valid] (seal included), with their fields frozen; a job id or a request
     * (kind, entitlement, history, ordinal) that appears twice is left out entirely (the journal still answers the key).
     */
    private fun all(): List<TextJob> = cache ?: store.load().map { it.copy(fields = frozen(it.fields)) }.filter { valid(it) }.let { list ->
        val ids = list.groupingBy { it.jobId }.eachCount()
        val reqs = list.groupingBy { listOf(it.kind, it.entitlementRef, it.history, it.ordinal.toString()) }.eachCount()
        list.filter { ids.getValue(it.jobId) == 1 && reqs.getValue(listOf(it.kind, it.entitlementRef, it.history, it.ordinal.toString())) == 1 }
    }.also { cache = it }

    /** Writes the whole list; a failed write forgets the in-memory copy so memory never runs ahead of the file. */
    private fun write(jobs: List<TextJob>) {
        try { store.save(jobs); cache = jobs } catch (e: Exception) { cache = null; throw StoreFailed() }
    }

    private fun put(j: TextJob): TextJob {
        val u = sealed(j.copy(updatedAt = now(), reason = GenRules.safeText(j.reason)))
        val cur = all()
        write(if (cur.any { it.jobId == u.jobId }) cur.map { if (it.jobId == u.jobId) u else it } else cur + u)
        return u
    }

    /**
     * Reads never wait for a running pass (review B-F3: a pass holds the lock while the gateway answers): they return
     * the last written list. Only the very first read loads the file, under the lock.
     */
    private suspend fun snapshot(): List<TextJob> = cache ?: lock.withLock { all() }

    suspend fun jobs(): List<TextJob> = snapshot()
    suspend fun job(jobId: String): TextJob? = snapshot().firstOrNull { it.jobId == jobId }

    /** The newest request (highest ordinal) of [kind] for [entitlementRef] in the current save history, or null. */
    suspend fun latest(kind: String, entitlementRef: String): TextJob? {
        val h = history() ?: return null
        return snapshot().filter { it.kind == kind && it.entitlementRef == entitlementRef && it.history == h }.maxByOrNull { it.ordinal }
    }

    /**
     * Plans a text. Idempotent: the same request answers the job that exists. A request (kind, entitlement) that exists
     * with ANOTHER brief is refused: the consumer freezes its brief, so one entitlement can never buy two questions.
     */
    suspend fun plan(r: TextRequest, expectHistory: String? = null): Planned = lock.withLock { planLocked(r, expectHistory) }

    /** Media cards C3a (D659): with [expectHistory], refused unless that save history is the loaded one (checked under the lock). */
    private fun planLocked(r0: TextRequest, expectHistory: String? = null): Planned {
        // Closeout F06: the caller's map is copied and frozen FIRST; only the frozen copy is checked and kept.
        val r = r0.copy(fields = frozen(r0.fields))
        problem(r)?.let { return Planned.Refused(it) }
        val h = history() ?: return Planned.Refused("no save history yet (create the hero first)")
        if (expectHistory != null && expectHistory != h) return Planned.Refused("another save history is loaded")
        try {
            val mine = all().filter { it.kind == r.kind && it.entitlementRef == r.entitlementRef && it.history == h }
            if (mine.any { it.fields != r.fields }) return Planned.Refused("this request already exists with another brief")
            mine.firstOrNull { it.ordinal == r.ordinal }?.let { old ->
                if (old.route != r.route) return Planned.Refused("this request already exists on another route")
                // A job of this save that went STALE while another save was loaded comes back; a text it still holds is offered again.
                return Planned.Existing(if (old.state != TextState.STALE) old else put(old.copy(
                    state = if (old.body != null) TextState.RECEIVED else TextState.PLANNED, reason = "planned again in its own save history")))
            }
            // D666 (review B-F5): a new ordinal is a new purchase. It exists only after the one before it ended without
            // its text (failed or cancelled): [requeue] is the door, and a consumer can't skip ahead through plan.
            if (r.ordinal > 1 && mine.none { it.ordinal == r.ordinal - 1 && (it.state == TextState.FAILED || it.state == TextState.CANCELLED) }) {
                return Planned.Refused("a new ordinal only after the one before it failed or was cancelled")
            }
            if (all().size >= MAX_JOBS) {
                // Finished jobs make room, the ones that carry nothing first. A trimmed READY job no longer freezes its
                // entitlement's brief here (the consumer holds its text by then; known limit, DEFERRED "P5-PICb2").
                val order = listOf(TextState.CANCELLED, TextState.STALE, TextState.FAILED, TextState.READY)
                val drop = all().filter { it.state.final && it.body == null }.sortedWith(compareBy({ order.indexOf(it.state) }, { it.updatedAt }))
                    .take(all().size - MAX_JOBS + 1).map { it.jobId }.toSet()
                if (drop.isEmpty()) return Planned.Refused("too many texts are waiting")
                write(all().filter { it.jobId !in drop })
            }
            val t = now()
            val brief = TextBrief(r.kind, r.fields)
            return Planned.Added(put(TextJob(newJobId(), r.kind, r.fields, r.entitlementRef, h, r.route, r.ordinal, 1, TextState.PLANNED, t, t, target = TextWire.target(brief))))
        } catch (e: StoreFailed) { return Planned.Refused("could not be written") }
    }

    /**
     * One pass: stale check, offer every received text to [sink], then ask the gateway about every due job, one job a
     * request. Safe to repeat and safe to kill anywhere. [only] (media cards C2, ChatGPT F02) limits what this pass
     * offers and sends to the caller's own eligible jobs; other jobs wait untouched (the stale check still covers all).
     */
    /**
     * [dispatch] (P6-01b F04, D700): the consumer's own re-check of a job right before it can be sent (after the pass's
     * filter, inside this pass's lock, before the DISPATCHED record). False (or an error) holds the job back unchanged: it
     * sends nothing and waits for a later pass. A consumer that changes what is eligible (a story choice) does it inside
     * [exclusive], so between this check and the send nothing it decides can change.
     */
    suspend fun runOnce(sink: TextSink, only: (TextJob) -> Boolean = UNGATED, dispatch: suspend (TextJob) -> Boolean = { true }): Run = lock.withLock {
        var run = Run()
        val g0 = generation() ?: return run
        val h = history() ?: return run
        val ours = { generation() == g0 && history() == h }
        try {
            for (j in all().filter { !it.state.final && it.history != h }) {
                // A text already in hand is kept (review B-F10): it is offered again when its own save is back.
                put(j.copy(state = TextState.STALE, reason = "planned for another save history"))
                run = run.copy(stale = run.stale + 1)
            }
            // Texts already delivered (also after a crash between receiving and saving): offered again.
            for (j in all().filter { it.state == TextState.RECEIVED && it.history == h && only(it) }) run = tally(run, offer(j, sink, ours))
            // Review B-F4: a clock that was set back never ends a wait early; the wait is at most its own length from now.
            val t0 = now()
            for (j in all().filter { it.state.askable && it.history == h && it.notBefore > t0 + WAIT_AFTER_FREE_REFUSAL_MS }) {
                write(all().map { if (it.jobId == j.jobId) sealed(it.copy(notBefore = t0 + WAIT_AFTER_FREE_REFUSAL_MS)) else it })
            }
            val due = all().filter { it.state.askable && it.history == h && it.notBefore <= t0 && only(it) }.sortedWith(compareBy({ it.createdAt }, { it.jobId }))
            for (j0 in due) {
                if (!ours()) break
                // F04 (D700): a consumer waiting for [exclusive] (an owner's choice) goes first: nothing more leaves in this pass.
                if (waiting.get() > 0) break
                // Closeout F05/F06: the record is checked again right before it can spend (seal, target, frozen fields).
                if (!valid(j0)) {
                    put(j0.copy(state = TextState.FAILED, reason = "its record was damaged; nothing was sent"))
                    run = run.copy(failed = run.failed + 1)
                    continue
                }
                // F04 (D700): the consumer's last word, under this lock, right before the record that lets it leave.
                val go = try { dispatch(j0) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                if (!go) { run = run.copy(held = run.held + 1); continue }
                // Record before send: if this write fails, nothing leaves the phone.
                val j = put(j0.copy(state = TextState.DISPATCHED, reason = null, sent = true))
                val text = try {
                    gateway.ask(TextWire.jobBatch(app, h, listOf(TextWire.Job(j.money(), j.brief))))
                } catch (e: RefusedBatchException) {
                    // Review B-F1: the gateway read this request and refused it as malformed (nothing was booked). The job
                    // ends here instead of being asked forever in front of every other job; the pass goes on.
                    put(j.copy(state = TextState.FAILED, reason = "the gateway refused this request"))
                    run = run.copy(asked = run.asked + 1, failed = run.failed + 1)
                    continue
                } catch (e: IOException) {
                    // Unknown whether the gateway got it: the job stays DISPATCHED and is asked again (never sent twice).
                    put(j.copy(reason = "gateway unreachable; will ask again"))
                    return run.copy(unreachable = true)
                }
                val result = when (val p = TextWire.parseResults(text, mapOf(j.jobId to j.logicalKey))) {
                    is GenWire.Parsed.Ok -> p.value.singleOrNull()
                    is GenWire.Parsed.Rejected -> {
                        // An answer that fails its checks (a damaged text too) is never a reason for a new paid try: the
                        // same key is asked again later and the journal answers what it has.
                        run = tally(run.copy(asked = run.asked + 1, rejected = GenRules.safeText(p.reason)), unread(j, "the gateway's answer was refused: " + p.reason))
                        continue
                    }
                }
                run = run.copy(asked = run.asked + 1)
                if (result == null) {
                    run = tally(run.copy(rejected = "no answer for the job"), unread(j, "the gateway did not answer this job"))
                    continue
                }
                val after = apply(j, result)
                run = tally(run, if (after.state == TextState.RECEIVED) offer(after, sink, ours) else after.state)
                // A free refusal is often the whole account's (a rate limit, a key problem): nothing new in this pass.
                if (result.base.answer == GenAnswer.FAILED_OUTPUT && !result.base.charged) break
            }
        } catch (e: StoreFailed) {
            return run.copy(rejected = "the text queue could not be saved")
        }
        run
    }

    /**
     * An answer that could not be read is asked again on later passes (free: the journal answers what it has). After
     * [MAX_BAD_ANSWERS] the job ends (review B-F1): the queue never starts a paid try for it; only the owner's
     * [requeue] asks again.
     */
    private fun unread(j: TextJob, why: String): TextState {
        val n = j.badAnswers + 1
        return if (n >= MAX_BAD_ANSWERS) put(j.copy(state = TextState.FAILED, badAnswers = n, reason = "its answer could not be read $n times; only the owner asks again")).state
        else put(j.copy(state = TextState.NEEDS_REVIEW, badAnswers = n, reason = why)).state
    }

    private fun tally(r: Run, s: TextState): Run = when (s) {
        TextState.READY -> r.copy(ready = r.ready + 1)
        TextState.RECEIVED -> r.copy(waiting = r.waiting + 1)
        TextState.DEFERRED -> r.copy(deferred = r.deferred + 1)
        TextState.OFFLINE_WAIT -> r.copy(offline = r.offline + 1)
        TextState.NEEDS_REVIEW -> r.copy(uncertain = r.uncertain + 1)
        TextState.RETRY -> r.copy(retry = r.retry + 1)
        TextState.FAILED -> r.copy(failed = r.failed + 1)
        TextState.CANCELLED -> r.copy(cancelled = r.cancelled + 1)
        else -> r
    }

    private fun apply(j0: TextJob, r: TextWire.Result): TextJob {
        val b = r.base
        val j = j0.copy(reason = b.reason, intent = b.intent ?: j0.intent, charged = j0.charged || b.charged)
        return when (b.answer) {
            GenAnswer.DELIVERED -> {
                // The parser already recomputed the text's size and checksum from the body itself.
                val t = r.text ?: return put(j.copy(state = TextState.NEEDS_REVIEW, reason = "a picture was delivered for a text job"))
                put(j.copy(state = TextState.RECEIVED, sha256 = t.sha256, bytes = t.bytes, body = t.body, spentCents = b.receipt?.spentCents ?: 0, reason = null))
            }
            GenAnswer.DEFERRED -> put(j.copy(state = TextState.DEFERRED))
            GenAnswer.OFFLINE -> put(j.copy(state = TextState.OFFLINE_WAIT))
            GenAnswer.UNCERTAIN -> put(j.copy(state = TextState.NEEDS_REVIEW))
            GenAnswer.REFUSED -> put(j.copy(state = TextState.FAILED))
            GenAnswer.CANCELLED -> put(j.copy(state = TextState.CANCELLED))
            GenAnswer.FAILED_OUTPUT ->
                // Review B-F2: a job whose text was already delivered once never moves to a paid try by itself.
                if (j0.sha256 != null) put(j.copy(state = TextState.FAILED, reason = (b.reason ?: "the try failed") + " (its text was delivered before; only the owner asks again)"))
                else if (j.attempt < GenRules.MAX_ATTEMPTS) put(j.copy(state = TextState.RETRY, attempt = j.attempt + 1,
                    reason = b.reason ?: "the try failed", notBefore = if (b.charged) 0 else now() + WAIT_AFTER_FREE_REFUSAL_MS))
                else put(j.copy(state = TextState.FAILED, reason = (b.reason ?: "the try failed") + " (two tries used; only the owner asks again)"))
        }
    }

    /** RECEIVED -> READY once the consumer saved the text; otherwise it stays RECEIVED and is offered on the next pass. */
    private suspend fun offer(j: TextJob, sink: TextSink, ours: () -> Boolean): TextState {
        val body = j.body ?: return put(j.copy(state = TextState.NEEDS_REVIEW, reason = "its text was not kept; asked again")).state
        // Review B-F6: the kept text is checked again against its own size and checksum before it is handed over.
        val kept = body.toByteArray(Charsets.UTF_8)
        if (kept.size.toLong() != j.bytes || HttpGenGateway.sha256Hex(kept) != j.sha256) {
            return put(j.copy(state = TextState.NEEDS_REVIEW, body = null, reason = "its kept text was damaged; asked again")).state
        }
        if (!ours()) return j.state
        val saved = try { sink.save(j, body) { ours() && j.history == history() } } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
        // Review B-F7: a restore that landed while the consumer saved means the save it wrote to is gone: offered again.
        return if (saved && ours()) put(j.copy(state = TextState.READY, body = null, reason = null, badAnswers = 0)).state
        else put(j.copy(reason = "not saved yet; offered again")).state
    }

    /** Cancels a job whose text has not arrived. A booked or held try stays in the journal (never assumed free). */
    suspend fun cancel(jobId: String): CancelResult = lock.withLock { cancelLocked(jobId) }

    /** Consumers waiting for [exclusive]: a running pass sends nothing more once one waits (F04). */
    private val waiting = java.util.concurrent.atomic.AtomicInteger(0)

    /** What a consumer may do inside [exclusive]: read the jobs and cancel (the queue's lock is already held). */
    inner class Exclusive internal constructor() {
        fun jobs(): List<TextJob> = all()
        suspend fun cancel(jobId: String): CancelResult = cancelLocked(jobId)
    }

    /**
     * P6-01b F04 (D700): runs [block] while no pass runs. A pass that is running when this is called sends nothing more
     * (it stops before its next job) and the block runs as soon as that pass ends; a later pass's [runOnce] dispatch check
     * then sees whatever the block decided. The block must not call this queue's other locked methods (use [Exclusive]).
     */
    suspend fun <T> exclusive(block: suspend Exclusive.() -> T): T {
        waiting.incrementAndGet()
        var counted = true
        try {
            return lock.withLock {
                waiting.decrementAndGet(); counted = false
                Exclusive().block()
            }
        } finally {
            if (counted) waiting.decrementAndGet()   // the wait itself was cancelled
        }
    }

    private suspend fun cancelLocked(jobId: String): CancelResult {
        val j = all().firstOrNull { it.jobId == jobId } ?: return CancelResult.Refused("unknown job")
        if (j.state.final || j.state == TextState.RECEIVED) return CancelResult.Refused("this job is ${j.state}; it can't be cancelled")
        // Closeout F07: like requeue/redeliver, only a job of the save that is loaded now, and never while a restore runs.
        val g0 = generation() ?: return CancelResult.Refused("a restore is running; try again after it")
        val h = history()
        if (h == null || j.history != h) return CancelResult.Refused("this job belongs to another save history")
        val outcome = if (!j.sent) Cancelled.NOTHING_SENT else try { gateway.cancel(j.logicalKey) } catch (e: IOException) {
            return CancelResult.Refused("the gateway is unreachable; try again later")
        }
        // A restore or another save landed while the gateway answered: nothing is written for a save that is gone. The
        // journal already has the cancel; the job's own save reads it on its next pass (the same key answers CANCELLED).
        if (generation() != g0 || history() != h) return CancelResult.Refused("the save changed while cancelling; its next pass reads the journal's answer")
        if (outcome == Cancelled.ALREADY_DELIVERED) return CancelResult.Refused("its text was already delivered; it is kept")
        val sent = outcome == Cancelled.CANCELLED
        val why = when {
            sent -> "cancelled; what was booked stays in the journal"
            j.attempt > 1 || j.charged -> "cancelled; the earlier try stays in the journal"
            else -> "cancelled; nothing was sent"
        }
        return try { CancelResult.Done(put(j.copy(state = TextState.CANCELLED, reason = why, body = null)), sent || j.charged) }
        catch (e: StoreFailed) { CancelResult.Refused("could not be written") }
    }

    /**
     * The owner's "ask again" for a failed or cancelled job: a NEW job with the next ordinal (its own keys, its own two
     * tries, its own money). The consumer wires this to an owner tap only (D666): nothing calls it automatically.
     */
    suspend fun requeue(jobId: String, consumerRefused: Boolean = false): Planned = lock.withLock {
        val j = all().firstOrNull { it.jobId == jobId } ?: return Planned.Refused("unknown job")
        // Media cards C3a (D659): a delivered text the consumer could not use (READY, its answer refused) may also be
        // asked again, on the owner's tap only; it is closed as FAILED first, so the next ordinal follows the usual rule.
        val readyRefused = consumerRefused && j.state == TextState.READY
        if (j.state != TextState.FAILED && j.state != TextState.CANCELLED && !readyRefused) return Planned.Refused("only a failed or cancelled job is asked again")
        if (j.history != history()) return Planned.Refused("this job belongs to another save history")
        // Two writes: if planning is then refused (a full queue, a write), the job stays FAILED and the next tap asks again.
        if (readyRefused) try { put(j.copy(state = TextState.FAILED, reason = "its text could not be used; the owner asked again")) } catch (e: StoreFailed) { return Planned.Refused("could not be written") }
        planLocked(TextRequest(j.kind, j.entitlementRef, j.fields, j.route, j.ordinal + 1))
    }

    /**
     * The consumer lost a text it had saved (an older backup was restored): the same job, the same key, asked again.
     * Free while the server copy lasts (30 days); after that the answer is a final "the server copy is gone".
     */
    suspend fun redeliver(jobId: String): Planned = lock.withLock {
        val j = all().firstOrNull { it.jobId == jobId } ?: return Planned.Refused("unknown job")
        if (j.state != TextState.READY) return Planned.Refused("only a delivered text is asked again")
        if (j.history != history()) return Planned.Refused("this job belongs to another save history")
        try { Planned.Existing(put(j.copy(state = TextState.PLANNED, reason = "asked again for its text", notBefore = 0))) }
        catch (e: StoreFailed) { Planned.Refused("could not be written") }
    }

    companion object {
        /** D666: the second try after a FREE refusal waits this long (a refusal that costs nothing is usually not the job's). */
        const val WAIT_AFTER_FREE_REFUSAL_MS = 6 * 60 * 60_000L
        const val MAX_JOBS = 400
        const val MAX_BAD_ANSWERS = 3
        /** D668 / design check L1: an opaque id (a short prefix and a hash), never a readable title. */
        val ENTITLEMENT = TextWire.ENTITLEMENT

        /** Why a request can't be planned, or null. A PRIVATE request never becomes a job (G09). */
        /**
         * P6-01b review A-1 (D696): kinds whose consumer must say exactly which jobs may be sent (a story job only with
         * its desk ticket open, its try counted first). A run without its own filter never offers or sends them.
         */
        val GATED_KINDS = setOf("story")
        val UNGATED: (TextJob) -> Boolean = { it.kind !in GATED_KINDS }

        fun problem(r: TextRequest): String? = when {
            r.privacy != GenPrivacy.ORDINARY -> "a private request never leaves the phone"
            !ENTITLEMENT.matches(r.entitlementRef) -> "bad entitlement"
            !GenRules.ROUTE.matches(r.route) -> "bad route"
            r.ordinal !in 1..999_999 -> "bad ordinal"
            else -> TextBrief(r.kind, r.fields).let { TextWire.briefProblem(it) ?: TextWire.recipeProblem(it) }
        }

        /** A frozen copy of a fields map (closeout F06): nobody else holds the inner map, and nobody can change it. */
        internal fun frozen(m: Map<String, String>): Map<String, String> = java.util.Collections.unmodifiableMap(LinkedHashMap(m))

        /**
         * Closeout F05: the seal of a job: sha256 over every field that decides what is asked, under which money key and
         * in which state (the brief by its hash; the body is covered by its own sha256 and size). Not a secret: it finds a
         * damaged or edited entry, also one that still looks valid, so it can never start a send.
         */
        internal fun sealOf(j: TextJob): String = GenKeys.sha256Hex(listOf("hobbies-text-job:v1", j.jobId, j.kind, TextWire.briefHash(j.brief),
            j.entitlementRef, j.history, j.route, j.ordinal, j.attempt, j.state.name, j.createdAt, j.profile, j.identityVersion, j.canonVersion,
            j.intent ?: "-", j.charged, j.sha256 ?: "-", j.bytes, j.spentCents, j.notBefore, j.sent, j.target, j.badAnswers, j.body != null)
            .joinToString("\n"))
        internal fun sealed(j: TextJob): TextJob = j.copy(seal = sealOf(j))

        /**
         * A job read from the file is used only when it could have been planned here and every field is as the queue
         * wrote it (closeout F05: the seal, plus states that fit together); a damaged entry is left out.
         */
        internal fun valid(j: TextJob): Boolean =
            GenRules.JOB_ID.matches(j.jobId) && GenRules.HISTORY.matches(j.history) && j.attempt in 1..GenRules.MAX_ATTEMPTS &&
                j.profile == "std" && j.identityVersion == 1 && j.canonVersion == 1 &&
                problem(TextRequest(j.kind, j.entitlementRef, j.fields, j.route, j.ordinal)) == null &&
                j.target == TextWire.target(j.brief) && j.badAnswers >= 0 && j.bytes >= 0 && j.spentCents >= 0 &&
                (j.sha256 == null || GenRules.SHA.matches(j.sha256)) &&
                (j.state != TextState.RECEIVED || (j.body != null && j.sha256 != null)) &&
                (j.state != TextState.READY || j.sha256 != null) &&
                (j.body == null || j.state == TextState.RECEIVED || j.state == TextState.STALE) &&
                (j.state != TextState.DISPATCHED || j.sent) &&
                j.seal == sealOf(j)
    }
}

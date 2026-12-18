package com.hobbies.tracker.story

import com.hobbies.tracker.generation.TextBrief
import com.hobbies.tracker.generation.TextJob
import com.hobbies.tracker.generation.TextQueue
import com.hobbies.tracker.generation.TextRequest
import com.hobbies.tracker.generation.TextState
import com.hobbies.tracker.generation.TextWire
import java.util.Locale

/**
 * P6-01b (D695-D699; design `master-kit/reports/P6-01_P6-04_design.md` §3.1, safety D595-D598, wire `P5-PICb2_design.md`):
 * the story writer behind the paid text wire (wire v2, recipe `story`). Shipped switched off: the real app has no text
 * queue ([com.hobbies.tracker.generation.Generation.text] is null) and [PAID_APPROVED] is false; Hobbies Test runs it on
 * the free mock route only when a device check switches it on.
 *
 * D598 (MANDATORY binding, D695): one planned node = one stable request whose WHOLE stem comes from the node alone:
 * kind/category `story`, entitlement `story:<the node id's 32 hex>`, the brief ([brief]) built only from the node and
 * the first visible version of each fact it cites (fact versions are append-only, so it never changes once it exists),
 * ordinal 1 and never a re-queue, profile and versions fixed by the queue. The brief IS the wire target (D662), so the
 * whole logical key is a function of the node: on any phone, after clear data or a restore, the same node asks the
 * same key and the money journal's one record per key bounds paid tries to two per node.
 *
 * D696 (the queued writer, D597): the queue job exists BEFORE a desk ticket is opened for it ([prepare] runs before the
 * story pass, [Queued.canAsk] opens a ticket only for a job the queue has), a job is sent only while its node has an
 * OPEN ticket ([sendable]: D596's try is recorded before the send), [Queued.inFlight] answers from the queue, and a
 * delivered job is never cancelled: a text lost to a restore is read again from the queue by its job ([prepare]'s
 * redeliver, free), never bought again.
 */
object PaidStoryWriter {
    const val KIND = "story"
    /** The free route Hobbies Test uses (finance/routes.json `mock-story`). */
    const val MOCK_ROUTE = "mock-story"
    /** The real app's switch: off. A paid story route needs the D248 pilot, its price card and its own switch-on card. */
    const val PAID_APPROVED = false
    /** Hobbies Test device checks only (hook `test_p601b`): the queued mock writer instead of the in-pass mock. */
    @Volatile internal var onForTest = false
    /** Whether a story pass uses the queued writer: Hobbies Test with the device-check switch only (the real app: never). */
    val on: Boolean get() = com.hobbies.tracker.BuildConfig.IS_TEST && onForTest

    private val HEX32 = Regex("^[0-9a-f]{32}$")
    const val MAX_FACTS = 6

    /** The opaque entitlement of a node (D598): `story:` + the node id's random hex. Never a title or a text. */
    fun entitlement(nodeId: String): String? =
        if (StoryRules.isMinted(nodeId, StoryRules.NODE)) "story:" + nodeId.substringAfter('_') else null

    /** The node an entitlement names, or null. */
    fun nodeOf(ent: String): String? {
        val hex = ent.removePrefix("story:").takeIf { ent.startsWith("story:") && HEX32.matches(it) } ?: return null
        return "${StoryRules.NODE}_$hex"
    }

    /** One line, no control characters (the wire refuses them): runs of whitespace or controls become one space. */
    private fun oneLine(t: String) = t.map { if (it < ' ' || it in '\u007f'..'\u009f' || it == '\ufeff' || it.isWhitespace() ||
        Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }.joinToString("").replace(Regex(" +"), " ").trim(' ')

    /**
     * D695: the brief of [nodeId], or null when the node can't be written by the paid writer (not a planned beat, a cited
     * fact with no visible version yet, too many facts). Built ONLY from the node (arc kind, position, form, its media
     * reach) and, per fact it cites, the fact's id, kind and FIRST non-draft version (D246: visible canon; no title name,
     * no hero or companion name, no personality text, no private record). Deterministic: the same node gives the same
     * brief on any phone, before and after any restore.
     */
    fun brief(s: StoryState, nodeId: String): TextBrief? {
        val n = s.node(nodeId) ?: return null
        if (n.state != StoryRules.PLANNED || n.kind == "SCENE" || n.facts.size > MAX_FACTS) return null
        val fields = linkedMapOf(
            "arc" to if (n.arc == StoryRules.MAIN) "main" else "side",
            "beat" to n.position.toString(),
            "form" to if (n.kind == "PANELS") "panels" else "chapter",
            "reach" to (n.media?.pos?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "none"),
        )
        n.facts.forEachIndexed { i, id ->
            val f = s.facts.firstOrNull { it.id == id } ?: return null
            val v = f.versions.firstOrNull { it.vis != StoryRules.DRAFT } ?: return null
            val text = oneLine(v.text).take(DraftCheck.MAX_FACT).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }.trim(' ')
            if (text.isEmpty()) return null
            fields["f${i + 1}"] = "${f.id} ${f.kind} $text"
        }
        val b = TextBrief(KIND, fields)
        return b.takeIf { TextWire.briefProblem(it) == null && TextWire.recipeProblem(it) == null }
    }

    /** D598: the node's one request (ordinal 1 always; story nodes are never re-queued). */
    fun request(s: StoryState, nodeId: String, route: String): TextRequest? {
        val ent = entitlement(nodeId) ?: return null
        val b = brief(s, nodeId) ?: return null
        return TextRequest(KIND, ent, b.fields, route, ordinal = 1)
    }

    /** The story jobs of a queue snapshot by node (ordinal 1 only: nothing else is ever planned for a node). */
    fun byNode(jobs: List<TextJob>, history: String?): Map<String, TextJob> =
        jobs.filter { it.kind == KIND && it.ordinal == 1 && it.history == history }.mapNotNull { j -> nodeOf(j.entitlementRef)?.let { it to j } }.toMap()

    /** A job that may still bring a text: asked or waiting, or delivered and not yet saved. */
    /**
     * Closeout F01/F02 (D696): a beat whose delivered draft the validator refused is finished for the paid route, in every
     * step that reads the story (planning, a new ticket, a send, a delivery), whatever the queue holds: a lost, trimmed or
     * STALE queue entry can't reopen it, and a refused answer offered again (a crash before the queue noted it) is a no-op.
     */
    fun refused(s: StoryState, nodeId: String): Boolean = s.tickets.any { it.node == nodeId && it.state == StoryRules.TICKET_REFUSED }

    fun live(j: TextJob?): Boolean = j != null && (j.state.askable || j.state == TextState.RECEIVED)

    /** The planned beats the writer would ask for, in the engine's own order. */
    private fun beats(s: StoryState) = s.nodes.filter { it.state == StoryRules.PLANNED && it.kind != "SCENE" }
        .sortedWith(compareBy({ it.arc }, { it.position }, { it.id }))

    /**
     * What a queue run may ask: a node with an OPEN desk ticket (D596: its try is recorded before the send), or a job that
     * was delivered before (a free re-read of a paid-for answer: the queue never turns it into a new paid try).
     */
    fun sendable(s: StoryState): (TextJob) -> Boolean {
        val open = s.tickets.filter { it.state == StoryRules.TICKET_OPEN }.map { it.node }.toSet()
        // F02: never a new (paid) send for a refused beat; an answer already delivered may be read again for free (it lands
        // as a no-op, so the queue can note it and drop the text).
        val done = s.tickets.filter { it.state == StoryRules.TICKET_REFUSED }.map { it.node }.toSet()
        return { j -> j.kind == KIND && j.ordinal == 1 && (j.sha256 != null || nodeOf(j.entitlementRef).let { n -> n in open && n !in done }) }
    }

    data class Prepared(val planned: Int, val redelivered: Int, val refused: Int)

    /**
     * Step 1 of a pass, BEFORE the story pass (D696: enqueue before the ticket): plans the queue request of every planned
     * beat that may still ask (tries left: its refused/cancelled tickets plus this phone's try list, D596) and has no
     * request yet; and asks the queue to read again a text it delivered that the story lost (an older story.db restored:
     * the node is planned again, nothing of it was refused). Planning sends nothing; the send waits for an open ticket.
     */
    suspend fun prepare(q: TextQueue, s: StoryState, tries: StoryEngine.Tries, route: String, history: String?, max: Int = StoryEngine.MAX_REQUESTS): Prepared {
        if (!s.active || s.scenesFrom <= 0 || history == null) return Prepared(0, 0, 0)
        val have = byNode(q.jobs(), history)
        var planned = 0; var redelivered = 0; var notPlanned = 0
        for (n in beats(s)) {
            if (planned + redelivered >= max) break
            if (refused(s, n.id)) continue
            val j = have[n.id]
            if (j == null || j.state == TextState.STALE) {
                // Review B-F5: a job left STALE while another save was loaded is planned again in its own save (same key).
                // A new request only within the node's tries (D596: its tickets plus this phone's list).
                val outside = try { tries.jobs(n.id) } catch (e: StoryError) { continue }
                if (StoryDesk.triesUsed(StoryDesk.Desk(s.tickets), n.id, outside) >= StoryDesk.MAX_TRIES) continue
                val r = request(s, n.id, route) ?: continue
                when (q.plan(r, expectHistory = history)) {
                    is TextQueue.Planned.Added -> planned++
                    is TextQueue.Planned.Existing -> {}
                    is TextQueue.Planned.Refused -> notPlanned++
                }
            } else if (j.state == TextState.READY && n.src == null) {
                // Delivered and saved once, then lost by a restore: the same job, the same key, free from the server copy
                // (no new paid try, so no try is counted for it; [receive] lands it even when no ticket is open).
                if (q.redeliver(j.jobId) !is TextQueue.Planned.Refused) redelivered++
            }
        }
        return Prepared(planned, redelivered, notPlanned)
    }

    /**
     * The queued writer for one story pass (D696), built from a queue snapshot taken AFTER [prepare]. It opens a desk
     * ticket only for a node whose request the queue holds and can still deliver ([canAsk]); its [write] answers null
     * (the text comes later through [receive]); [inFlight] answers from the queue for each ticket's node.
     */
    class Queued(private val jobs: Map<String, TextJob>, tickets: List<DeskTicket>, private val recorded: (node: String) -> Set<String> = { emptySet() }) : StoryEngine.Writer {
        private val nodeOfTicket = tickets.associate { it.job to it.node }
        private val refusedNodes = tickets.filter { it.state == StoryRules.TICKET_REFUSED }.map { it.node }.toSet()
        /**
         * Review B-F3: a job that already delivered its text needs no ticket (its re-read is free and lands through
         * [receive]); a ticket would only use up a D596 try.
         */
        override fun canAsk(s: StoryState, nodeId: String): Boolean = !refused(s, nodeId) && jobs[nodeId].let { live(it) && it!!.sha256 == null }
        override fun write(s: StoryState, nodeId: String): String? = null
        /**
         * On its way = the ticket's try was recorded on THIS phone (D596) and its node's queue job can still deliver.
         * Review B-F1: an OPEN ticket this phone never recorded (another phone's backup, an older build) is closed as D597
         * says, never adopted for a send; the node then asks again on a ticket of its own, counted first.
         */
        override fun inFlight(job: String): Boolean {
            val node = nodeOfTicket[job]?.takeIf { it !in refusedNodes } ?: return false // F02: a refused beat waits for nothing
            val recordedHere = try { job in recorded(node) } catch (e: StoryError) { false }
            return recordedHere && live(jobs[node])
        }
    }

    /** What the story does with a delivered text. [handled] true = the queue may drop it (stored, refused or no longer wanted). */
    data class Received(val state: StoryState, val handled: Boolean, val outcome: StoryDesk.Outcome?)

    /**
     * Step 3: a delivered text for [job]'s node, applied through the desk and the validator ([StoryDesk.receive]) on its
     * OPEN ticket. A text that arrives with no open ticket (one delivered again after a restore rewound the story, or a
     * new phone's queue reading an answered key) was paid for once already and costs nothing now: it gets a ticket of its
     * own named by the queue job (minted `job_`, so a second delivery of it is a duplicate) and goes through the same
     * validator. Dropped (handled, nothing stored) when the node no longer waits or already used its refusals.
     * [outside] is kept for the caller's report; landing a delivered text never counts a new try.
     */
    @Suppress("UNUSED_PARAMETER")
    fun receive(s: StoryState, job: TextJob, body: String, outside: Set<String>, mint: (String) -> String): Received {
        val nodeId = nodeOf(job.entitlementRef) ?: return Received(s, true, null)
        val n = s.node(nodeId) ?: return Received(s, true, null)
        if (n.state != StoryRules.PLANNED || n.src != null || refused(s, nodeId)) return Received(s, true, StoryDesk.Outcome.DUPLICATE)
        var base = s
        val t = s.tickets.firstOrNull { it.node == nodeId && it.state == StoryRules.TICKET_OPEN } ?: run {
            // (A refused beat returned above: the paid route ends at its first refusal, D696.)
            if (s.tickets.any { it.job == job.jobId } || !StoryRules.isMinted(job.jobId, StoryRules.JOB)) {
                return Received(s, true, null)
            }
            DeskTicket(job.jobId, mint(StoryRules.ASSET), nodeId, StoryRules.TICKET_OPEN).also { base = StoryDesk.Desk(s.tickets).with(it).into(s).sorted() }
        }
        val r = StoryDesk.receive(base, StoryDesk.Desk(base.tickets), t.job, body, emptyList(), mint)
        return Received(r.state, true, r.outcome)
    }

    /**
     * After an owner choice ([StoryEngine.chooseStored]): the queue requests of the cancelled nodes. A request not yet
     * delivered is cancelled (what was booked stays in the journal, C02); a delivered one is kept (the queue refuses it).
     */
    suspend fun cancelNodes(q: TextQueue, nodes: List<String>, history: String?): List<String> {
        val have = byNode(q.jobs(), history)
        return nodes.mapNotNull { have[it] }.filter { j ->
            try { q.cancel(j.jobId) is TextQueue.CancelResult.Done } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
        }.map { it.jobId }
    }
}

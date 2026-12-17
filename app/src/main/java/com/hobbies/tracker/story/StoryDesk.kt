package com.hobbies.tracker.story

/**
 * P6-01 proof (P6-01p, design §3.1 "Writer", "Text result durability", "Choices"): the writing desk between the
 * planner and a writer. Pure. P6-01a turn 2 (D447): the desk's tickets live in story.db ([StoryState.tickets]) and a
 * stored text carries its job id in the node's D241 `src`.
 *
 * - A request is a [Ticket]: a job id and an opaque text-asset id. No node id, fact or title is on the ticket (the job
 *   wire, journal and `library_events` never learn what the text is about); the mapping lives only in the desk.
 * - A result is stored once per job id: a duplicate delivery is a no-op, an unknown job is refused, a refused draft
 *   leaves the node PLANNED and counts a try; after [MAX_TRIES] (D154) the node waits for a new plan (no blind resend).
 * - After an owner choice the cancelled nodes' open tickets are returned for cancellation through the queue (the
 *   money already spent stays spent: C02).
 */
object StoryDesk {
    const val MAX_TRIES = 2

    /** What leaves the phone with a request: two opaque ids and a category. */
    data class Ticket(val job: String, val target: String, val category: String = "story")

    /**
     * P6-01a turn 2 (D447): the desk is its tickets, the same list story.db keeps in [StoryState.tickets] (so a restart keeps
     * the tries, the stored job ids and the open requests a branch change must cancel). The maps are read-only views.
     */
    data class Desk(val tickets: List<DeskTicket> = emptyList()) {
        /** job id → node id (open requests). */
        val open: Map<String, String> get() = tickets.filter { it.state == StoryRules.TICKET_OPEN }.associate { it.job to it.node }
        /** job id → opaque target (what the ticket carried). */
        val targets: Map<String, String> get() = tickets.associate { it.job to it.target }
        /** Job ids whose result is stored (the node's D241 `src`). */
        val stored: Set<String> get() = tickets.filter { it.state == StoryRules.TICKET_STORED }.map { it.job }.toSet()
        /** Job ids that ended without a stored result (refused, cancelled, given up). */
        val closed: Set<String> get() = tickets.filter { it.state == StoryRules.TICKET_REFUSED || it.state == StoryRules.TICKET_CANCELLED }.map { it.job }.toSet()
        /** node id → refused drafts (labels an answer REFUSED or GAVE_UP; the request limit is [triesUsed], D596). */
        val tries: Map<String, Int> get() = tickets.filter { it.state == StoryRules.TICKET_REFUSED }.groupingBy { it.node }.eachCount()

        /** [s] with this desk's tickets (D447: the canon keeps its desk; an entry here replaces the canon's of the same job). */
        fun into(s: StoryState): StoryState = s.copy(tickets = (s.tickets.filter { it.job !in targets.keys } + tickets).sortedBy { it.job })

        fun with(t: DeskTicket) = Desk((tickets.filter { it.job != t.job } + t).sortedBy { it.job })
        fun settle(job: String, state: String) = Desk(tickets.map { if (it.job == job && it.state == StoryRules.TICKET_OPEN) it.copy(state = state) else it })
    }

    enum class Outcome { STORED, DUPLICATE, REFUSED, UNKNOWN_JOB, GAVE_UP }

    data class Received(val state: StoryState, val desk: Desk, val outcome: Outcome, val codes: List<String> = emptyList())

    /**
     * A request for a planned node, or null when it already has an open one or used its tries. D596: [outsideJobs] = the
     * jobs this phone ever asked for the node ([StoryEngine.Tries], kept outside every backup). The tries used are the
     * distinct jobs of the node's refused and cancelled tickets together with [outsideJobs] (a union, review fix: a restored
     * ticket from another phone and this phone's own list add up), so a restore that rewinds the tickets never gives a node
     * new tries. A cancelled request counts: it may have been sent.
     */
    fun request(s: StoryState, desk: Desk, nodeId: String, mint: (String) -> String, outsideJobs: Set<String> = emptySet()): Pair<Desk, Ticket>? {
        val n = s.node(nodeId) ?: return null
        if (n.state != StoryRules.PLANNED || nodeId in desk.open.values || triesUsed(desk, nodeId, outsideJobs) >= MAX_TRIES) return null
        val t = Ticket(mint(StoryRules.JOB), mint(StoryRules.ASSET))
        return desk.with(DeskTicket(t.job, t.target, nodeId, StoryRules.TICKET_OPEN)) to t
    }

    /**
     * Stores the writer's answer for [job]. The node text, its proposed facts and the job id are applied together (one
     * transaction in the real build) or not at all; [mint] gives new fact ids.
     */
    fun receive(s: StoryState, desk: Desk, job: String, raw: String, extraLocked: List<String>, mint: (String) -> String): Received {
        if (job in desk.stored || s.nodes.any { it.src?.job == job }) return Received(s, desk, Outcome.DUPLICATE)
        val nodeId = desk.open[job] ?: return Received(s, desk, Outcome.UNKNOWN_JOB)
        val (d, err) = DraftCheck.decode(raw)
        val codes = if (d == null) listOf(err ?: "malformed") else DraftCheck.problems(s, nodeId, d, DraftCheck.lockedPhrases(s, extraLocked))
        if (codes.isNotEmpty()) {
            val used = (desk.tries[nodeId] ?: 0) + 1
            val next = desk.settle(job, StoryRules.TICKET_REFUSED)
            return Received(next.into(s), next, if (used >= MAX_TRIES) Outcome.GAVE_UP else Outcome.REFUSED, codes)
        }
        var out = StoryRules.prepare(s, nodeId, d!!.text, emptyList())
        // D241: the text's provenance (job id + validator version), set in the same change as the text (one transaction).
        out = out.copy(nodes = out.nodes.map { if (it.id == nodeId) it.copy(src = Src(job, DraftCheck.VERSION)) else it })
        for (f in d.facts) out = StoryRules.addFact(out, mint(StoryRules.FACT), f.kind, f.text, nodeId, StoryRules.CANON)
        val d1 = desk.settle(job, StoryRules.TICKET_STORED)
        return Received(d1.into(out).sorted(), d1, Outcome.STORED)
    }

    /** D596: distinct jobs asked for [nodeId]: its refused and cancelled tickets plus this phone's outside list. */
    fun triesUsed(desk: Desk, nodeId: String, outsideJobs: Set<String>): Int =
        (desk.tickets.filter { it.node == nodeId && (it.state == StoryRules.TICKET_REFUSED || it.state == StoryRules.TICKET_CANCELLED) }.map { it.job } + outsideJobs).toSet().size

    /**
     * D597 (P6-01b safety prerequisite 2): an OPEN request whose job is not on its way ([inFlight] false: no queued job
     * has that id, e.g. a ticket brought back by a restore of an older backup, or one left by an older build) is closed
     * as CANCELLED, never sent again blindly; the node stays PLANNED and asks again only within its tries (D596). The
     * free mock writer answers inside the pass that asks, so between passes no story job is ever on its way. A
     * cancelled ticket is kept (D447: never removed) and counts as a used try ([triesUsed]). [inFlight] comes from the
     * writer ([StoryEngine.Writer.inFlight]), so a queued writer can never have its live jobs closed by a stub.
     */
    fun closeOrphans(s: StoryState, inFlight: (job: String) -> Boolean): StoryState {
        val orphans = s.tickets.filter { it.state == StoryRules.TICKET_OPEN && !inFlight(it.job) }.map { it.job }.toSet()
        if (orphans.isEmpty()) return s
        return s.copy(tickets = s.tickets.map { if (it.job in orphans) it.copy(state = StoryRules.TICKET_CANCELLED) else it })
    }

    /** After [StoryRules.choose]: the open tickets of the cancelled nodes, closed here, for the queue to cancel. */
    fun cancel(desk: Desk, cancelledNodes: List<String>): Pair<Desk, List<String>> {
        val jobs = desk.open.filterValues { it in cancelledNodes }.keys.sorted()
        return jobs.fold(desk) { d, j -> d.settle(j, StoryRules.TICKET_CANCELLED) } to jobs
    }

    /**
     * The local scene writer (D173, free, offline): writes each owed scene's own SCENE node on the main arc from
     * [SceneTexts] and binds it to that entitlement at once, so a scene's text always belongs to its own event. A written
     * scene whose event was taken back (Undo, unread) is cancelled, never handed to another event; if the event returns,
     * the same template is written again. Generic text only: no facts, so it can't spoil anything. Run between two
     * [StoryRules.reconcile] calls (the second one unlocks).
     */
    fun writeScenes(
        s0: StoryState, hero: String, companion: String, mint: (String) -> String,
        /** P6-01a: the template for an event (the real hero's companion forms count from 0, see [SceneEvents.template]). */
        pick: (kind: String, key: String) -> String = SceneTexts::pick,
        /** P6-01a: the title name a final evolution scene names (local text only; never leaves the phone). */
        title: (key: String) -> String = { "" },
        /** P6-01a: the companion an event is about (an evolution names its own companion). */
        companionOf: (key: String) -> String = { companion },
    ): StoryState {
        var s = StoryRules.ensureArc(s0, StoryRules.MAIN)
        val bound = s.ents.filter { it.state == StoryRules.BOUND }.mapNotNull { it.node }.toSet()
        s = s.copy(nodes = s.nodes.map { if (it.cls == StoryRules.SCENE && it.arc == StoryRules.MAIN && it.state == StoryRules.PREPARED && it.id !in bound) it.copy(state = StoryRules.CANCELLED) else it })
        // P6-01a: only the main arc's big-achievement scenes (D243); a title arc's companion fall/revival scene (P5-09) waits
        // for its own writer (P6-02 art), never these templates.
        for (e in s.ents.filter { it.cls == StoryRules.SCENE && it.arc == StoryRules.MAIN && it.state == StoryRules.OWED }.sortedWith(compareBy({ it.at }, { it.id }))) {
            val key = e.id.removePrefix("${StoryRules.ENT}:")
            val text = SceneTexts.render(pick(e.trigger, key), hero, companionOf(key), title(key))
            val id = mint(StoryRules.NODE)
            val pos = (s.nodes.filter { it.arc == StoryRules.MAIN }.maxOfOrNull { it.position } ?: 0) + 1
            s = StoryRules.plan(s, Node(id, StoryRules.MAIN, pos, "SCENE", StoryRules.SCENE, StoryRules.PLANNED, 1))
            s = StoryRules.prepare(s, id, text, emptyList())
            s = s.copy(ents = s.ents.map { if (it.id == e.id) it.copy(state = StoryRules.BOUND, node = id) else it })
        }
        return s.sorted()
    }
}

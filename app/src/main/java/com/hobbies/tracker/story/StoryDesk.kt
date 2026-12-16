package com.hobbies.tracker.story

/**
 * P6-01 proof (P6-01p, design §3.1 "Writer", "Text result durability", "Choices"): the writing desk between the
 * planner and a writer. Pure and in memory (the real build keeps the desk inside story.db with the D241 `src` field;
 * this proof changes no save format).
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

    data class Desk(
        /** job id → node id (open requests). */
        val open: Map<String, String> = emptyMap(),
        /** job id → opaque target (what the ticket carried). */
        val targets: Map<String, String> = emptyMap(),
        /** Job ids whose result is stored (the D241 `src` in the real build). */
        val stored: Set<String> = emptySet(),
        /** Job ids that ended without a stored result (refused, cancelled, given up). */
        val closed: Set<String> = emptySet(),
        /** node id → tries used. */
        val tries: Map<String, Int> = emptyMap(),
    )

    enum class Outcome { STORED, DUPLICATE, REFUSED, UNKNOWN_JOB, GAVE_UP }

    data class Received(val state: StoryState, val desk: Desk, val outcome: Outcome, val codes: List<String> = emptyList())

    /** A request for a planned node, or null when it already has an open one or used its tries. */
    fun request(s: StoryState, desk: Desk, nodeId: String, mint: (String) -> String): Pair<Desk, Ticket>? {
        val n = s.node(nodeId) ?: return null
        if (n.state != StoryRules.PLANNED || nodeId in desk.open.values || (desk.tries[nodeId] ?: 0) >= MAX_TRIES) return null
        val t = Ticket(mint("job"), mint("ast"))
        return desk.copy(open = desk.open + (t.job to nodeId), targets = desk.targets + (t.job to t.target)) to t
    }

    /**
     * Stores the writer's answer for [job]. The node text, its proposed facts and the job id are applied together (one
     * transaction in the real build) or not at all; [mint] gives new fact ids.
     */
    fun receive(s: StoryState, desk: Desk, job: String, raw: String, extraLocked: List<String>, mint: (String) -> String): Received {
        if (job in desk.stored) return Received(s, desk, Outcome.DUPLICATE)
        val nodeId = desk.open[job] ?: return Received(s, desk, Outcome.UNKNOWN_JOB)
        val (d, err) = DraftCheck.decode(raw)
        val codes = if (d == null) listOf(err ?: "malformed") else DraftCheck.problems(s, nodeId, d, DraftCheck.lockedPhrases(s, extraLocked))
        if (codes.isNotEmpty()) {
            val used = (desk.tries[nodeId] ?: 0) + 1
            val next = desk.copy(open = desk.open - job, closed = desk.closed + job, tries = desk.tries + (nodeId to used))
            return Received(s, next, if (used >= MAX_TRIES) Outcome.GAVE_UP else Outcome.REFUSED, codes)
        }
        var out = StoryRules.prepare(s, nodeId, d!!.text, emptyList())
        for (f in d.facts) out = StoryRules.addFact(out, mint(StoryRules.FACT), f.kind, f.text, nodeId, StoryRules.CANON)
        return Received(out.sorted(), desk.copy(open = desk.open - job, stored = desk.stored + job), Outcome.STORED)
    }

    /** After [StoryRules.choose]: the open tickets of the cancelled nodes, closed here, for the queue to cancel. */
    fun cancel(desk: Desk, cancelledNodes: List<String>): Pair<Desk, List<String>> {
        val jobs = desk.open.filterValues { it in cancelledNodes }.keys.sorted()
        return desk.copy(open = desk.open - jobs.toSet(), closed = desk.closed + jobs) to jobs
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

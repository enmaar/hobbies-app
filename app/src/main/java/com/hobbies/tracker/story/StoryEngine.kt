package com.hobbies.tracker.story

import com.hobbies.tracker.generation.GenQueue

/**
 * P6-01a (design `master-kit/reports/P6-01_P6-04_design.md` §3.1, D240/D243): the story engine core. Pure: one [pass]
 * runs the whole loop on a canon it is handed and returns the new canon; it never reads or writes story.db, the hero,
 * a backup or the network. [StoryShadow] keeps a result in memory only; turn 2 (D447) stores it: [passStored] runs on
 * story.db's canon (its tickets and `scenesFrom`) and [Story.reconcile] writes the result in one transaction.
 *
 * One pass, in the C03 order (a claim exists → entitlement → unlock, never the other way):
 * 1. Reconcile the recorded triggers: true finishes, encounter wins, companion falls/revivals ([StoryRules.triggers])
 *    plus the D243 big-achievement scenes ([SceneTriggers.triggers] over [SceneEvents]) from `scenesFrom` on.
 * 2. Write each owed scene from the local templates and bind it to its own event ([StoryDesk.writeScenes]).
 * 3. Plan ahead: every title arc and the main arc topped up to [StoryPlanner.HORIZON] open beats.
 * 4. Write planned beats through the desk: an opaque ticket per request, the [Writer]'s answer through the validator
 *    ([DraftCheck], version [DraftCheck.VERSION]); a refused draft leaves the beat PLANNED (2 tries, D154).
 * 5. Reconcile again: what is owed and now prepared unlocks.
 * Settles: the next pass only re-plans the beats that reading used up (the horizon counts unread beats), and a pass
 * over a settled canon with the same inputs changes nothing. Nothing unlocks twice (one unlock record per entitlement).
 */
object StoryEngine {
    /** At most this many writer requests per pass (a pass is bounded; the rest waits for the next one). */
    const val MAX_REQUESTS = 8

    /** Who writes a planned beat: the free mock now ([MockStoryWriter]); a model behind the gateway in P6-01b (D248). */
    fun interface Writer {
        /**
         * The writer's answer for [nodeId], or null when the request went to a queue and the text comes later (P6-01b
         * [PaidStoryWriter.Queued], D696: the ticket stays OPEN and the text arrives through [PaidStoryWriter.receive]).
         */
        fun write(s: StoryState, nodeId: String): String?
        /**
         * P6-01b (D696): whether a ticket may be opened for [nodeId] now. The in-pass mock always may; the queued writer
         * only for a node whose queue request already exists and can still deliver (enqueue before the ticket).
         */
        fun canAsk(s: StoryState, nodeId: String): Boolean = true
        /**
         * D597 (review fix): whether [job] is still on its way with this writer. A writer that answers inside the pass that
         * asks (the mock) has nothing on its way between passes. P6-01b's queued writer MUST answer from the P4-13 queue
         * (the job exists and is not cancelled or failed for good; a delivered job is received, never cancelled): open
         * requests it doesn't know are closed by [StoryDesk.closeOrphans].
         */
        fun inFlight(job: String): Boolean = false
    }

    /**
     * D596: the writer's try count kept outside story.db and every backup ([StoryTries] on the phone), so a restore that
     * rewinds the desk tickets can never hand a node new tries. [record] runs BEFORE the writer is asked; when it throws,
     * nothing is asked and the pass fails (nothing written).
     */
    interface Tries {
        /** The job ids of every request ever made for [node] on this phone (each counts, whatever its answer). */
        fun jobs(node: String): Set<String>
        fun record(node: String, job: String)

        companion object {
            /** No outside count (the in-memory shadow and pure tests): the desk's own tickets are the only limit. */
            val NONE = object : Tries { override fun jobs(node: String) = emptySet<String>(); override fun record(node: String, job: String) {} }
        }
    }

    /** The free mock writer (no AI, no network, €0): the synthetic G14 sample's openings ([MockWriter]). */
    val MockStoryWriter = Writer { s, id -> MockWriter.write(s, id) }

    data class Inputs(
        /** [StoryRules.triggers] of the hero (finishes, encounter wins, companion falls and revivals). */
        val triggers: List<Trigger>,
        /** [SceneEvents.of] of the hero (level-ups, raid clears, evolutions, streak tiers). */
        val events: List<SceneTriggers.Event>,
        /** D243: only big achievements at or after this time earn a scene (0 = scenes off). */
        val scenesFrom: Long,
        /** Logged positions now (frontiers only rise). */
        val seen: List<Frontier>,
        /** Titles whose adventures are planned ahead (ids only; the plan never holds a title text). */
        val titles: List<Long>,
        val hero: String,
        val companion: String,
        /** The companion of a title (an evolution scene names its own); null = [companion]. */
        val companionOf: (Long) -> String? = { null },
        /** A title's name for the final evolution scene (local text only). */
        val titleName: (Long) -> String = { "" },
        val now: Long,
        /** D1050: how many pages along the way each planned title gets (opening page included); none = no pages planned. */
        val pages: Map<Long, Int> = emptyMap(),
    )

    data class Pass(
        val state: StoryState,
        val desk: StoryDesk.Desk,
        /** Every unlock of this pass (chapters, panels and scenes), oldest first. */
        val unlocks: List<UnlockRecord>,
        val planned: Int,
        val stored: Int,
        val refused: Int,
        /** Fixed refusal codes of this pass (never story text). */
        val codes: List<String>,
        /** P6-01b: requests handed to the queue in this pass (their texts arrive later). */
        val queued: Int = 0,
    ) {
        /** The unlocks of this pass that are big-achievement scenes (what a reveal shows, P6-03). */
        fun scenes(): List<Pair<UnlockRecord, Node>> = unlocks.mapNotNull { u -> state.node(u.node)?.takeIf { it.kind == "SCENE" && it.arc == StoryRules.MAIN }?.let { u to it } }
    }

    private val SCENE_KINDS = setOf(SceneTriggers.LEVEL, SceneTriggers.RAID, SceneTriggers.EVOLVE, SceneTriggers.STREAK)

    /** The scene triggers now: live events plus the scene entitlements already in the canon whose event is gone (Undo). */
    fun sceneTriggers(s: StoryState, events: List<SceneTriggers.Event>, scenesFrom: Long): List<Trigger> {
        val seenBefore = s.ents.filter { it.cls == StoryRules.SCENE && it.trigger in SCENE_KINDS }.map { it.id.removePrefix("${StoryRules.ENT}:") }.toSet()
        // A taken-back event is dated at its entitlement's own time (review B L2), so reconcile never skips the withdrawal
        // as "before the story" when scenesFrom is earlier than storyFrom.
        return SceneTriggers.triggers(events, scenesFrom, seenBefore).map { t -> if (t.live) t else t.copy(at = s.ent(t.entId)?.at ?: t.at) }
            .sortedWith(compareBy({ it.at }, { it.entId }))
    }

    /**
     * The titles planned ahead (review B M3): started titles first (they are being read), then titles that already have an
     * arc (finished ones), at most [max]. Ids only. D1054: titles with earned pages or chapters still waiting for their
     * text ([owed]) come before the other titles with arcs and are always planned, beyond [max] if the active titles fill
     * it (ChatGPT F02; bounded: only what they earned is planned), so nothing earned is left without a planning slot.
     */
    fun titlesToPlan(active: List<Long>, withArcs: Set<Long>, max: Int, owed: Set<Long> = emptySet()): List<Long> {
        val a = active.filter { it > 0 }.distinct().sorted()
        val o = owed.filter { it > 0 && it !in a && it in withArcs }.sorted()
        val base = (a + o + withArcs.filter { it > 0 && it !in a && it !in o }.sorted()).take(max)
        return base + o.filter { it !in base }
    }

    fun pass(s0: StoryState, desk0: StoryDesk.Desk, inp: Inputs, writer: Writer, mint: (String) -> String): Pass =
        pass(s0, desk0, inp, writer, Tries.NONE, mint)

    fun pass(s0: StoryState, desk0: StoryDesk.Desk, inp: Inputs, writer: Writer, tries: Tries, mint: (String) -> String): Pass {
        if (!s0.active) return Pass(s0, desk0, emptyList(), 0, 0, 0, emptyList())
        val triggers = (inp.triggers + sceneTriggers(s0, inp.events, inp.scenesFrom)).sortedWith(compareBy({ it.at }, { it.entId }))
        val (s1, u1) = StoryRules.reconcile(s0, triggers, inp.seen, inp.now)
        val s2 = StoryDesk.writeScenes(s1, inp.hero, inp.companion, mint, SceneEvents::template,
            title = { key -> SceneEvents.itemOf(key)?.let(inp.titleName) ?: "" },
            companionOf = { key -> SceneEvents.itemOf(key)?.let(inp.companionOf) ?: inp.companion })
        val plan = StoryPlanner.plan(s2, inp.titles, mint, pages = inp.pages)
        var s = plan.state; var desk = desk0
        var stored = 0; var refused = 0; val codes = mutableListOf<String>()
        val todo = s.nodes.filter { it.state == StoryRules.PLANNED && it.kind != "SCENE" }.sortedWith(compareBy({ it.arc }, { it.position }, { it.id }))
        var asked = 0; var queued = 0
        for (n in todo) {
            if (asked >= MAX_REQUESTS) break
            // P6-01b (D696): a queued writer opens a ticket only for a request the queue already holds.
            if (n.id in desk.open.values || !writer.canAsk(s, n.id)) continue
            // D596: the outside count. A list that can't be read or written stops only the writer requests (fail closed for
            // money: no request goes out); the rest of the pass (unlocks, scenes, plans) still runs and is stored (review fix).
            val outside = try { tries.jobs(n.id) } catch (e: StoryError) { codes += e.code; continue }
            val (d1, t) = StoryDesk.request(s, desk, n.id, mint, outside) ?: continue
            // Counted outside every backup BEFORE the writer is asked; not counted = not asked.
            try { tries.record(n.id, t.job) } catch (e: StoryError) { codes += e.code; continue }
            asked++
            val raw = try { writer.write(s, n.id) } catch (e: Exception) { "" }
            // Queued (P6-01b): the ticket stays OPEN in this pass's desk; the text comes through the queue later.
            if (raw == null) { desk = d1; queued++; continue }
            val r = StoryDesk.receive(s, d1, t.job, raw, emptyList(), mint)
            s = r.state; desk = r.desk
            when (r.outcome) { StoryDesk.Outcome.STORED -> stored++; StoryDesk.Outcome.REFUSED, StoryDesk.Outcome.GAVE_UP -> { refused++; codes += r.codes } ; else -> {} }
        }
        val (s3r, u2) = StoryRules.reconcile(s, triggers, emptyList(), inp.now)
        // D447: the canon carries its desk (text, `src` and tickets change together).
        val s3 = desk.into(s3r).sorted()
        StoryRules.problem(s3)?.let { throw StoryError("engine:$it") }
        StoryRules.transitionProblem(s0, s3)?.let { throw StoryError("engine:$it") }
        return Pass(s3, desk, (u1 + u2).sortedWith(compareBy({ it.at }, { it.id })), plan.added.size, stored, refused, codes.distinct().sorted(), queued)
    }

    /**
     * P6-01a turn 2 (D447): the same [pass] on a stored canon: the desk is the canon's own tickets, the scene clock is its
     * own `scenesFrom`, and the result carries the tickets back, so the caller stores text, tickets and unlocks in one
     * write. A canon whose engine is off (`scenesFrom` 0) is returned unchanged.
     */
    /** A pass on a stored canon with this phone's outside try count (D596; the app passes [StoryTries], never [Tries.NONE]). */
    fun passStored(s0: StoryState, inp: Inputs, writer: Writer, tries: Tries, mint: (String) -> String): Pass {
        if (!s0.active || s0.scenesFrom <= 0) return Pass(s0, StoryDesk.Desk(s0.tickets), emptyList(), 0, 0, 0, emptyList())
        return pass(s0, StoryDesk.Desk(s0.tickets), inp.copy(scenesFrom = s0.scenesFrom), writer, tries, mint)
    }

    /** Switches the engine on for a stored canon (D243 `scenesFrom`, set once; the story is switched on too if it wasn't). */
    fun switchOn(s: StoryState, scenesFrom: Long): StoryState {
        val a = StoryRules.activate(s, scenesFrom)
        return if (a.scenesFrom > 0) a else a.copy(scenesFrom = scenesFrom.coerceAtLeast(1))
    }

    // ------------------------------------------------------------------------------- choices and branch cancel (FQ09)

    data class Chosen(val state: StoryState, val desk: StoryDesk.Desk, val cancelledNodes: List<String>, val cancelJobs: List<String>)

    /**
     * The owner's confirmed pick: [StoryRules.choose] cancels only unreleased nodes of the other options (unlocked
     * chapters are untouched), then the desk returns the open requests of those nodes for the queue to cancel
     * ([cancelQueued]). Money already spent stays spent (C02): nothing here touches the journal.
     */
    fun choose(s: StoryState, desk: StoryDesk.Desk, choiceId: String, option: String, now: Long): Chosen {
        val (s1, cancelled) = StoryRules.choose(s, choiceId, option, now)
        val (d1, jobs) = StoryDesk.cancel(desk, cancelled)
        return Chosen(s1, d1, cancelled, jobs)
    }

    /** [choose] on a stored canon (D447): its own tickets are the desk, and the closed tickets go back into the canon. */
    fun chooseStored(s: StoryState, choiceId: String, option: String, now: Long): Chosen {
        val c = choose(s, StoryDesk.Desk(s.tickets), choiceId, option, now)
        return c.copy(state = c.desk.into(c.state).sorted())
    }

    /** Where queued story jobs are cancelled. In memory now; the P4-13 queue once story jobs exist there (P6-01b). */
    fun interface Jobs { suspend fun cancel(jobId: String): Boolean }

    /** The P4-13 queue as [Jobs]: a planned or sent job is cancelled; a delivered or finished one stays (kept as it is). */
    class QueueJobs(private val q: GenQueue) : Jobs {
        override suspend fun cancel(jobId: String): Boolean = q.cancel(jobId) is GenQueue.CancelResult.Done
    }

    /** Cancels [jobs] one by one; returns the ids actually cancelled (an unknown or delivered job is skipped, never retried). */
    suspend fun cancelQueued(jobs: List<String>, q: Jobs): List<String> = jobs.filter {
        try { q.cancel(it) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
    }
}

package com.hobbies.tracker.story

/**
 * P6-01 proof (P6-01p, design `master-kit/reports/P6-01_P6-04_design.md` §3.1): the deterministic story planner. Pure
 * Kotlin over the P5-01 records; it never writes text, never grants and never changes the save format (it only uses
 * [StoryRules.plan], [StoryRules.addFact] and [StoryRules.ensureArc], whose records already exist). Not wired into the
 * real app: the Hobbies Test proof page and unit tests call it on an in-memory canon.
 *
 * Plan = the next [HORIZON] open beats (PLANNED or PREPARED, not yet read) per title arc, and main-arc beats that each
 * cite a side-story fact (the main story is shaped by the side stories). Every title's first beat introduces one fact
 * the main arc can cite later; a mystery is first a `draft` fact (never visible) that a later main beat reveals as canon.
 * Ids come from [mint] (minted `snd_` / `fact_` ids in the app, fixed ids in tests), so a plan is replayable.
 */
object StoryPlanner {
    const val HORIZON = 3

    /** The beats of a side adventure, in order (the template key is never shown; the writer turns it into text). */
    val TITLE_BEATS = listOf("arrival", "trial", "turn", "price", "return")
    /** The main arc's beats: each one is a step of the one big story that side facts feed into. */
    val MAIN_BEATS = listOf("omen", "gathering", "crossing", "reckoning", "dawn")

    data class Plan(val state: StoryState, val added: List<String>, val facts: List<String>)

    /** Open beats of [arc]: planned or written but not read yet (cancelled and read ones don't count). */
    fun open(s: StoryState, arc: String) = s.nodes.count { it.arc == arc && beat(it) && (it.state == StoryRules.PLANNED || it.state == StoryRules.PREPARED) }

    /** Open beats of [arc] of entitlement class [cls] only (a title's chapters and its pages are planned apart, D1050). */
    fun open(s: StoryState, arc: String, cls: String) = s.nodes.count { it.arc == arc && it.cls == cls && beat(it) && (it.state == StoryRules.PLANNED || it.state == StoryRules.PREPARED) }

    /** D1054: page nodes a title arc may hold: every page earned on it, plus what its newest earning run can still earn. */
    internal fun pageCap(s: StoryState, arc: String, perRun: Int): Int {
        val earned = s.ents.filter { it.arc == arc && it.trigger == StoryPages.KIND && it.state != StoryRules.WITHDRAWN }
        if (earned.isEmpty()) return perRun
        val run = earned.mapNotNull { it.id.split(':').getOrNull(3)?.toIntOrNull() }.maxOrNull() ?: 1
        val inRun = earned.count { it.id.split(':').getOrNull(3)?.toIntOrNull() == run }
        return earned.size + maxOf(0, perRun - inRun)
    }

    /** A planned story beat (scenes for big achievements share the main arc but are not beats: review B1). */
    private fun beat(n: Node) = n.arc != StoryRules.MAIN || n.cls == StoryRules.PANELS

    /**
     * Tops up every arc in [titles] (and the main arc) to [horizon] open beats. Facts: the first beat of each title
     * introduces "the side fact" of that title (kind character: someone met there), and the main arc's next beat cites the newest side fact that
     * no main beat cites yet (when there is none, the main beat waits: nothing is planned that would cite nothing).
     * Idempotent at the horizon: calling it twice adds nothing the second time.
     */
    fun plan(s0: StoryState, titles: List<Long>, mint: (String) -> String, horizon: Int = HORIZON, pages: Map<Long, Int> = emptyMap()): Plan {
        if (!s0.active) return Plan(s0, emptyList(), emptyList())
        var s = s0
        val added = mutableListOf<String>(); val facts = mutableListOf<String>()
        for (itemId in titles.filter { it > 0 }.distinct().sorted()) {
            val arc = StoryRules.titleArc(itemId)
            s = StoryRules.ensureArc(s, arc)
            while (open(s, arc, StoryRules.CHAPTER) < horizon) {
                val done = s.nodes.filter { it.arc == arc && it.cls == StoryRules.CHAPTER && it.state != StoryRules.CANCELLED }
                val pos = (s.nodes.filter { it.arc == arc }.maxOfOrNull { it.position } ?: 0) + 1
                if (done.size >= TITLE_BEATS.size) break  // the adventure's outline is complete
                val prev = done.maxWithOrNull(compareBy({ it.position }, { it.id }))
                val id = mint(StoryRules.NODE)
                s = StoryRules.plan(s, Node(id, arc, pos, "CHAPTER", StoryRules.CHAPTER, StoryRules.PLANNED, 1, deps = listOfNotNull(prev?.id)))
                added += id
                if (done.isEmpty()) {
                    val f = mint(StoryRules.FACT)
                    s = StoryRules.addFact(s, f, "character", sideFact(itemId), id, StoryRules.CANON)
                    facts += f
                }
            }
            // D1050: the title's pages along the way (opening page + its grid), planned [horizon] ahead in their own line;
            // each page follows the previous one. D1054: the cap follows what was earned, so a replay, a length that became
            // known later or a grid change never leaves an earned page without a node: every page earned so far (all runs)
            // plus what the newest run can still earn ([pages] = the title's pages per run). No pages entry = none planned.
            val cap = pages[itemId]?.let { perRun -> pageCap(s, arc, perRun) } ?: 0
            while (open(s, arc, StoryRules.PANELS) < horizon) {
                val made = s.nodes.filter { it.arc == arc && it.cls == StoryRules.PANELS && it.state != StoryRules.CANCELLED }
                if (made.size >= cap) break
                val prev = made.maxWithOrNull(compareBy({ it.position }, { it.id }))
                val pos = (s.nodes.filter { it.arc == arc }.maxOfOrNull { it.position } ?: 0) + 1
                val id = mint(StoryRules.NODE)
                s = StoryRules.plan(s, Node(id, arc, pos, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, deps = listOfNotNull(prev?.id)))
                added += id
            }
        }
        s = StoryRules.ensureArc(s, StoryRules.MAIN)
        while (open(s, StoryRules.MAIN) < horizon) {
            val main = s.nodes.filter { it.arc == StoryRules.MAIN && it.cls == StoryRules.PANELS && it.state != StoryRules.CANCELLED }
            if (main.size >= MAIN_BEATS.size) break
            val cited = main.flatMap { it.facts }.toSet()
            // The next side fact nobody in the main arc cites yet (stable order: title, introducing node position, id).
            val side = s.facts.filter { f -> f.id !in cited && f.kind == "character" && f.versions.first().vis == StoryRules.CANON &&
                s.node(f.versions.first().by)?.let { it.arc != StoryRules.MAIN && it.state != StoryRules.CANCELLED } == true }
                .minWithOrNull(compareBy({ f -> s.arcs.firstOrNull { a -> a.id == s.node(f.versions.first().by)!!.arc }?.itemId ?: Long.MAX_VALUE },
                    { f -> s.node(f.versions.first().by)!!.position }, { it.id })) ?: break
            val prev = main.filter { it.route == null }.maxWithOrNull(compareBy({ it.position }, { it.id }))
            val pos = (s.nodes.filter { it.arc == StoryRules.MAIN }.maxOfOrNull { it.position } ?: 0) + 1
            val id = mint(StoryRules.NODE)
            s = StoryRules.plan(s, Node(id, StoryRules.MAIN, pos, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1,
                deps = listOfNotNull(prev?.id), facts = listOf(side.id)))
            added += id
        }
        return Plan(s.sorted(), added, facts)
    }

    /**
     * Foreshadowing: a mystery seeded as a `draft` fact by [seedNode] (never visible, not even after [seedNode] is read)
     * and revealed as canon by [revealNode]. Both nodes must not be read yet (the canon never changes behind the reader).
     */
    fun foreshadow(s: StoryState, factId: String, hint: String, truth: String, seedNode: String, revealNode: String): StoryState {
        val a = StoryRules.addFact(s, factId, "mystery", hint, seedNode, StoryRules.DRAFT)
        return StoryRules.addFact(a, factId, "mystery", truth, revealNode, StoryRules.CANON)
    }

    /** The planner's fixed side-character sentence for a title (P6-01b F05: sent only as [PaidStoryWriter.PLANNER_WORDING]). */
    fun sideFact(itemId: Long) = "${sideName(itemId)}: someone the hero meets there"

    /** A neutral working name for a title's side adventure (never the title text: the plan holds ids only). */
    fun sideName(itemId: Long) = "Side tale $itemId"
}

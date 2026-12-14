package com.hobbies.tracker.story

/**
 * P5-01 (D170 §3.8), Hobbies Test and unit tests only: a hand-written synthetic world that proves the rails. A made-up
 * realm, three made-up titles (ids passed in), a main arc with one choice. No real title, no owner data, no AI, €0.
 * Fixed minted ids so every run is the same. [LOCKED_MARK] sits only in content that must stay locked until the very end
 * (a future fact version and an unreleased branch): it must never appear past the spoiler wall.
 */
object SyntheticWorld {
    const val LOCKED_MARK = "SYNTH-LOCKED-FUTURE"
    private fun id(kind: String, n: Int) = kind + "_" + "5e" + "0".repeat(28) + "%02x".format(n)
    val M1 = id("snd", 1); val M2 = id("snd", 2); val M3A = id("snd", 3); val M3B = id("snd", 4); val M4A = id("snd", 5)
    val T1 = id("snd", 11); val T2 = id("snd", 12); val T3 = id("snd", 13)
    val F_ROAD = id("fact", 1); val F_HERMIT = id("fact", 2)
    val CHOICE get() = com.hobbies.tracker.data.Ids.derived(StoryRules.CHOICE, M1.removePrefix("snd_"))

    /** Builds the world on [s] (switched on at [now] if it was off). [titles] = three title ids; [mediaPos] = what T1 relies on. */
    fun build(s0: StoryState, now: Long, titles: List<Long>, mediaPos: Double = 10.0): StoryState {
        require(titles.size == 3)
        val (a, b, c) = titles.map { StoryRules.titleArc(it) }
        var s = StoryRules.activate(s0, now)
        for (arc in listOf(StoryRules.MAIN, a, b, c)) s = StoryRules.ensureArc(s, arc)
        fun n(id: String, arc: String, pos: Int, kind: String, cls: String, deps: List<String> = emptyList(), facts: List<String> = emptyList(),
              route: Route? = null, media: MediaNeed? = null) = Node(id, arc, pos, kind, cls, StoryRules.PLANNED, 1, deps, facts, route, media)
        s = StoryRules.plan(s, n(M1, StoryRules.MAIN, 1, "PANELS", StoryRules.PANELS))
        s = StoryRules.plan(s, n(T1, a, 1, "CHAPTER", StoryRules.CHAPTER, media = MediaNeed(titles[0], 1, mediaPos)))
        s = StoryRules.addFact(s, F_ROAD, "place", "Synthetic: the Lantern Road crosses the realm.", M1, StoryRules.CANON)
        s = StoryRules.addFact(s, F_HERMIT, "character", "Synthetic: a hermit keeps the river ford.", T1, StoryRules.CANON)
        // Main needs a side fact, side needs a main fact: the stories inform each other without copying text.
        s = StoryRules.plan(s, n(M2, StoryRules.MAIN, 2, "PANELS", StoryRules.PANELS, deps = listOf(M1), facts = listOf(F_HERMIT)))
        s = StoryRules.plan(s, n(T2, b, 1, "CHAPTER", StoryRules.CHAPTER, facts = listOf(F_ROAD)))
        s = StoryRules.plan(s, n(T3, c, 1, "CHAPTER", StoryRules.CHAPTER))
        s = StoryRules.addChoice(s, M1, listOf("bridge", "ford"))
        s = StoryRules.plan(s, n(M3A, StoryRules.MAIN, 3, "PANELS", StoryRules.PANELS, deps = listOf(M2), route = Route(CHOICE, "bridge")))
        s = StoryRules.plan(s, n(M3B, StoryRules.MAIN, 3, "PANELS", StoryRules.PANELS, deps = listOf(M2), route = Route(CHOICE, "ford")))
        s = StoryRules.plan(s, n(M4A, StoryRules.MAIN, 4, "PANELS", StoryRules.PANELS, deps = listOf(M3A)))
        // The road's future: a second version introduced only by the bridge branch.
        s = StoryRules.addFact(s, F_ROAD, "place", "Synthetic: $LOCKED_MARK the road ends at a sealed gate.", M3A, StoryRules.CANON)
        for (id in listOf(M1, T1, M2, T2, T3, M3B)) s = StoryRules.prepare(s, id, "Synthetic chapter ${id.takeLast(2)}.", listOf("ast_" + "5e" + "0".repeat(28) + id.takeLast(2)))
        for (id in listOf(M3A, M4A)) s = StoryRules.prepare(s, id, "Synthetic $LOCKED_MARK branch ${id.takeLast(2)}.", emptyList())
        return s.sorted()
    }
}

package com.hobbies.tracker.story

import com.hobbies.tracker.data.Ids

/**
 * P6-02b, Hobbies Test and unit tests only: a small made-up story for the readers, built through the real rules
 * (plan, prepare, unlock) and read back only through [StoryRules.view] (the spoiler wall). In memory: it never touches
 * the phone's story.db. No real title, no owner data, no AI, €0.
 *
 * Main story: chapter 1 (three pictures: two from the P4-10 lab, the third never registered = "picture on its way"),
 * chapter 2 (text only), and a prepared, locked chapter that carries [LOCKED_MARK]. One side story ([titleArc] of a
 * title id). Two more chapters are owed (earned, not written yet).
 */
object ReaderWorld {
    const val LOCKED_MARK = SyntheticWorld.LOCKED_MARK
    private fun id(kind: String, n: Int) = kind + "_" + "5e" + "0".repeat(27) + "b%02x".format(n)
    val M1 = id("snd", 1); val M2 = id("snd", 2); val M3 = id("snd", 3); val S1 = id("snd", 4)
    /** The pictures of chapter 1, in panel order. [ART_LATE] is never in the library unless a test hook brings it. */
    val ART_1 = id("ast", 1); val ART_2 = id("ast", 2); val ART_LATE = id("ast", 3)
    /** The lab pictures the hook stores under those ids (P4-10 lab, Hobbies Test assets). */
    val LAB = mapOf(ART_1 to "lab.p4-10.rich-boss-1-pristine", ART_2 to "lab.p4-10.rich-boss-4-defeated", ART_LATE to "lab.p4-10.rich-manga-panel")

    val M1_TEXT = """
        The lantern road ran north out of the valley, and the hero walked it alone in the last light.

        At the old milestone a shape waited in the dust: a guardian of stone, cracked and patient, older than the road.

        They did not speak. The hero set down the lantern, and the guardian bowed its great head, and let them pass.
    """.trimIndent()
    val M2_TEXT = """
        Morning came grey and soft. The valley behind was only mist now.

        "Every road remembers who walked it," the hero said to no one, and smiled, and went on.
    """.trimIndent()
    val S1_TEXT = "Between two chapters of a long book, the hero rested by a river and counted the stars twice."

    fun build(now: Long, sideTitle: Long): StoryState {
        val side = StoryRules.titleArc(sideTitle)
        var s = StoryRules.activate(StoryState(), now - 10_000)
        for (arc in listOf(StoryRules.MAIN, side)) s = StoryRules.ensureArc(s, arc)
        fun n(id: String, arc: String, pos: Int, kind: String, cls: String, deps: List<String> = emptyList()) =
            Node(id, arc, pos, kind, cls, StoryRules.PLANNED, 1, deps)
        s = StoryRules.plan(s, n(M1, StoryRules.MAIN, 1, "PANELS", StoryRules.PANELS))
        s = StoryRules.plan(s, n(M2, StoryRules.MAIN, 2, "CHAPTER", StoryRules.CHAPTER, deps = listOf(M1)))
        s = StoryRules.plan(s, n(M3, StoryRules.MAIN, 5, "CHAPTER", StoryRules.CHAPTER, deps = listOf(M2)))
        s = StoryRules.plan(s, n(S1, side, 1, "CHAPTER", StoryRules.CHAPTER))
        s = StoryRules.prepare(s, M1, M1_TEXT, listOf(ART_1, ART_2, ART_LATE))
        s = StoryRules.prepare(s, M2, M2_TEXT, emptyList())
        s = StoryRules.prepare(s, M3, "The gate opened. $LOCKED_MARK a name no one should read yet.", listOf(id("ast", 9)))
        s = StoryRules.prepare(s, S1, S1_TEXT, emptyList())
        // Earned entitlements (as the reconcile records them), then the real unlock rule for three of them.
        val ents = (1..5).map { k ->
            val (arc, cls) = when (k) { 1 -> StoryRules.MAIN to StoryRules.PANELS; 4 -> side to StoryRules.CHAPTER; else -> StoryRules.MAIN to StoryRules.CHAPTER }
            Entitlement(Ids.derived(StoryRules.ENT, "readertest", k), "readertest", arc, cls, now - 5_000 + k, StoryRules.OWED)
        }
        s = s.copy(ents = s.ents + ents).sorted()
        s = StoryRules.unlock(s, ents[0].id, M1, now - 4_000)
        s = StoryRules.unlock(s, ents[1].id, M2, now - 3_000)
        s = StoryRules.unlock(s, ents[3].id, S1, now - 2_000)
        return s
    }
}

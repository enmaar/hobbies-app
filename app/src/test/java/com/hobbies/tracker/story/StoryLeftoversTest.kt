package com.hobbies.tracker.story

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leftovers pass 5 (D615): DraftCheck's locked-phrase match (P5-15 low) and the one-sentence quiet lines (P6-04a B-N2). */
class StoryLeftoversTest {
    @Test fun `a locked number does not run on into a longer number`() {
        assertFalse(DraftCheck.mentions("They reached Side tale 12 at dusk.", "Side tale 1"))
        assertFalse(DraftCheck.mentions("Gate 21 stood open.", "1"))
        assertTrue(DraftCheck.mentions("They reached Side tale 1 at dusk.", "Side tale 1"))
        assertTrue(DraftCheck.mentions("Side tale 1, then Side tale 12.", "Side tale 1"))
        assertTrue(DraftCheck.mentions("side TALE 1.", "Side tale 1"))
        assertTrue(DraftCheck.mentions("Side tale 1", "Side tale 1"))
        assertFalse(DraftCheck.mentions("anything", ""))
    }

    @Test fun `letters still match inside longer words (too strict, never a leak)`() {
        assertTrue(DraftCheck.mentions("The Sealed Gates loomed.", "The Sealed Gate"))
        assertTrue(DraftCheck.mentions("Kaels everywhere", "Kael"))
        assertTrue(DraftCheck.mentions("Far ahead waited The Sealed Gate.", "the sealed gate"))
    }

    @Test fun `a draft naming a later side tale is not refused for an earlier locked one`() {
        val s0 = StoryRules.activate(StoryState(), 1_800_000_000_000L)
        var n = 0
        val s = StoryPlanner.plan(s0, listOf(9001L), { k -> k + "_" + "6e" + "%030x".format(++n) }).state
        val node = s.nodes.first { it.state == StoryRules.PLANNED }.id
        val good = DraftCheck.decode(MockWriter.write(s, node)).first!!
        val named = good.copy(text = good.text + "\n\nSomeone spoke of Side tale 12.")
        assertFalse("locked" in DraftCheck.problems(s, node, named, listOf("Side tale 1")))
        val leak = good.copy(text = good.text + "\n\nSomeone spoke of Side tale 1.")
        assertTrue("locked" in DraftCheck.problems(s, node, leak, listOf("Side tale 1")))
    }

    @Test fun `quiet lines are one short sentence without exclamation marks (STYLE_GUIDE 6)`() {
        val quiet = TalkBank.LINES.filterKeys { it.endsWith(".quiet.1") || ".quiet." in it }
        assertTrue(quiet.size >= 8)
        for ((k, line) in quiet) {
            val spoken = line.replace(Regex("\\*[^*]*\\*"), "").replace("\"", "").trim()
            assertFalse("$k: $line", '!' in spoken)
            val ends = Regex("[.?](\\s|$)").findAll(spoken).count()
            assertEquals("$k has one sentence: $line", 1, ends)
        }
    }
}

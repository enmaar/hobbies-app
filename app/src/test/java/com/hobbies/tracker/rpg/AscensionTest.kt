package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P6-11b (D269 A, D685–D687; backup format 32): the opt-in ascension marks. */
class AscensionTest {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L

    private fun hero(peak: Int, gold: Int = 700) = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 86_400_000L, seed = 7L, gold = gold,
        claimed = setOf("lvl:2"), lastLevel = peak, stable = StableRewards(version = Stable.VERSION, peakLevel = peak))

    /** Everything but the marks (must never change through an ascension write). */
    private fun other(st: RpgState) = st.copy(stable = st.stable.copy(ascend = emptyList()))

    @Test fun belowTheFirstRank_nothingCanBeTaken() {
        val st = hero(29)
        assertNull(Ascension.available(st))
        assertNull(Ascension.ascend(st, 1, t0))
    }

    @Test fun ranksAreTakenInOrder_onlyWhenReached_andChangeOnlyTheMarks() {
        var st = hero(52)
        assertEquals(1, Ascension.available(st))
        assertNull("not the next rank", Ascension.ascend(st, 2, t0))
        st = Ascension.ascend(st, 1, t0)!!
        assertEquals(1, Ascension.held(st.stable))
        assertEquals(2, Ascension.available(st))
        st = Ascension.ascend(st, 2, t0 + min)!!
        st = Ascension.ascend(st, 3, t0 + 2 * min)!!
        assertNull("rank 4 starts at level 65", Ascension.available(st))
        assertNull(Ascension.ascend(st, 4, t0 + 3 * min))
        assertEquals(3, Ascension.held(st.stable))
        assertEquals(other(hero(52)), other(st))
        assertEquals(listOf("asc:1", "asc:2", "asc:3"), Ascension.titles(st).map { it.id })
        assertNull(Ascension.problem(st))
    }

    @Test fun undoOnlyTheTopRank_onlyInsideTheWindow_appendOnly() {
        var st = Ascension.ascend(hero(45), 1, t0)!!
        st = Ascension.ascend(st, 2, t0 + min)!!
        assertNull("not the top rank", Ascension.cancel(st, 1, t0 + 2 * min))
        assertEquals(2, Ascension.undoable(st, t0 + 2 * min))
        val undone = Ascension.cancel(st, 2, t0 + 2 * min)!!
        assertEquals(1, Ascension.held(undone.stable))
        assertEquals(3, undone.stable.ascend.size)
        assertTrue(undone.stable.ascend.last().cancel)
        assertEquals(st.stable.ascend, undone.stable.ascend.dropLast(1))
        assertEquals(listOf("asc:1"), Ascension.titles(undone).map { it.id })
        // Rank 1's opt-in is no longer the newest mark: it stays for good.
        assertNull(Ascension.undoable(undone, t0 + 3 * min))
        // Taking rank 2 again is fine (looks only, nothing re-pays).
        val again = Ascension.ascend(undone, 2, t0 + 4 * min)!!
        assertEquals(2, Ascension.held(again.stable))
        assertEquals(other(st), other(again))
        assertNull(Ascension.problem(again))
    }

    @Test fun afterTheWindow_theRankStays_alsoWhenTheClockGoesBack() {
        val st = Ascension.ascend(hero(31), 1, t0)!!
        assertEquals(1, Ascension.undoable(st, t0 + 9 * min))
        assertNull(Ascension.undoable(st, t0 + 10 * min))
        assertNull(Ascension.cancel(st, 1, t0 + 11 * min))
        // A clock moved back never reopens (or allows) the Undo.
        assertNull(Ascension.undoable(st, t0 - min))
        assertNull(Ascension.cancel(st, 1, t0 - 60 * min))
        // A cancel mark is never earlier than the marks before it (the mark clock only moves forward).
        val ok = Ascension.cancel(st, 1, t0 + min)!!
        assertTrue(ok.stable.ascend.last().at >= st.stable.ascend.first().at)
        assertNull(Ascension.problem(ok))
    }

    @Test fun highLevelFixtures_level50_100_200_allFiveRanks_thenNothingMore() {
        for (lvl in listOf(50, 100, 200)) {
            var st = hero(lvl)
            var t = t0
            while (true) { val n = Ascension.available(st) ?: break; st = Ascension.ascend(st, n, t)!!; t += min }
            val want = AscensionRanks.rankOf(lvl)
            assertEquals("level $lvl", want, Ascension.held(st.stable))
            assertNull(Ascension.ascend(st, want + 1, t))
            assertNull(Ascension.problem(st))
            assertEquals(other(hero(lvl)), other(st))
        }
        assertEquals(5, AscensionRanks.rankOf(200))
    }

    @Test fun noMarksWithoutASetUpHero_andTheListIsBounded() {
        val plain = hero(52).copy(stable = StableRewards(peakLevel = 52))
        assertNull(Ascension.available(plain))
        var st = hero(31)
        var t = t0
        while (st.stable.ascend.size < Ascension.MAX_MARKS) {
            st = Ascension.ascend(st, 1, t)!!; t += min
            if (st.stable.ascend.size < Ascension.MAX_MARKS) { st = Ascension.cancel(st, 1, t)!!; t += min }
        }
        assertNull(Ascension.available(st))
        assertNull(Ascension.undoable(st, t))
        assertNull(Ascension.problem(st))
        assertNotNull(Ascension.problem(st.copy(stable = st.stable.copy(ascend = st.stable.ascend + AscMark(t, 1, cancel = true)))))
    }

    @Test fun problemRefusesHandMadeMarks() {
        val ok = Ascension.ascend(hero(52), 1, t0)!!
        fun with(vararg m: AscMark) = ok.copy(stable = ok.stable.copy(ascend = m.toList()))
        assertNotNull("skips rank 1", Ascension.problem(with(AscMark(t0, 2))))
        assertNotNull("rank 6", Ascension.problem(with(AscMark(t0, 1), AscMark(t0, 2), AscMark(t0, 3), AscMark(t0, 4), AscMark(t0, 5), AscMark(t0, 6))))
        assertNotNull("time goes back", Ascension.problem(with(AscMark(t0, 1), AscMark(t0 - 1, 2))))
        assertNotNull("no time", Ascension.problem(with(AscMark(0, 1))))
        assertNotNull("cancel of a rank not held", Ascension.problem(with(AscMark(t0, 1, cancel = true))))
        assertNotNull("above the level", Ascension.problem(with(AscMark(t0, 1), AscMark(t0, 2), AscMark(t0, 3), AscMark(t0, 4))))
        assertNotNull("bad rules version", Ascension.problem(with(AscMark(t0, 1, def = 0))))
        assertNull(Ascension.problem(with(AscMark(t0, 1), AscMark(t0, 2), AscMark(t0, 3))))
    }

    @Test fun onlineReplacement_takesValidMarks_dropsDamagedOnes() {
        val online = Ascension.ascend(hero(52), 1, t0)!!
        val cur = hero(52)
        assertEquals(online.stable.ascend, HeroSections.compose(cur, online, online.identity).stable.ascend)
        val damaged = online.copy(stable = online.stable.copy(ascend = listOf(AscMark(t0, 3))))
        assertTrue(HeroSections.compose(cur, damaged, damaged.identity).stable.ascend.isEmpty())
        // Sent online with the hero (the web only reads it, rule 6).
        assertEquals(online.stable.ascend, HeroSections.forCloud(online).stable.ascend)
    }

    @Test fun format32_holdsTheMarks_format31AppRefuses_olderFileWithMarksRefused_emptyNotWritten() {
        var st = Ascension.ascend(hero(45), 1, t0)!!
        st = Ascension.ascend(st, 2, t0 + min)!!
        st = Ascension.cancel(st, 2, t0 + 2 * min)!!
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(32, ok.data.version)
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse("a format-31 app refuses the file", BackupCheck.inspect(text, true, current = 31) is Inspection.Ok)
        val relabelled = BackupFormat.encode(BackupFormat.seal(ok.data.copy(version = 31, checksum = null)))
        assertTrue(BackupCheck.inspect(relabelled, true) is Inspection.Problem)
        val bad = st.copy(stable = st.stable.copy(ascend = listOf(AscMark(t0, 2))))
        assertTrue(BackupCheck.inspect(BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), bad, PortableSettings(), true, "test", t0)), true) is Inspection.Problem)
        val plain = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), hero(45), PortableSettings(), true, "test", t0))
        val stable = ((BackupCheck.inspect(plain, true) as Inspection.Ok).data.rpg as JsonObject)["stable"] as JsonObject
        assertFalse(stable.containsKey(Ascension.FIELD))
    }

    @Test fun heroTitlesIncludeHeldRanks_andAnUnknownWornTitleShowsNothing() {
        val st = Ascension.ascend(hero(31), 1, t0)!!.copy(title = "asc:1")
        assertEquals(listOf("asc:1"), Ascension.titles(st).map { it.id })
        val undone = Ascension.cancel(st, 1, t0 + min)!!
        assertTrue(Ascension.titles(undone).isEmpty())
    }
}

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

    @Test fun highLevelFixtures_level50_100_200_everyReachedRank_thenNothingMore() {
        for ((lvl, want) in listOf(50 to 3, 100 to 5, 200 to 5)) {
            var st = hero(lvl)
            var t = t0
            while (true) { val n = Ascension.available(st) ?: break; st = Ascension.ascend(st, n, t)!!; t += min }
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
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks)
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

    // ------------------------------------------------------------------ ChatGPT closeout (F01-F03)

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun backupOk(st: RpgState) = BackupCheck.inspect(BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0)), true) is Inspection.Ok

    @Test fun f01_unknownRulesVersion_detachedCancel_expiredCancel_areRefused_inBackupAndOnline() {
        val ok = Ascension.ascend(hero(52), 1, t0)!!
        fun with(vararg m: AscMark) = ok.copy(stable = ok.stable.copy(ascend = m.toList()))
        val future = with(AscMark(t0, 1, def = 999))
        val detached = with(AscMark(t0, 1), AscMark(t0 + 1, 2), AscMark(t0 + 2, 2, cancel = true), AscMark(t0 + 3, 1, cancel = true))
        val expired = with(AscMark(t0, 1), AscMark(t0 + 11 * min, 1, cancel = true))
        val good = with(AscMark(t0, 1), AscMark(t0 + 9 * min, 1, cancel = true), AscMark(t0 + 20 * min, 1))
        for (bad in listOf(future, detached, expired)) {
            assertNotNull(Ascension.problem(bad))
            assertFalse("backup refused", backupOk(bad))
            assertTrue("online marks dropped", HeroSections.compose(hero(52), bad, bad.identity).stable.ascend.isEmpty())
        }
        assertNull(Ascension.problem(good))
        assertTrue(backupOk(good))
        assertEquals(good.stable.ascend, HeroSections.compose(hero(52), good, good.identity).stable.ascend)
    }

    @Test fun f01_theWriterNeverStampsACancelPastTheWindow_evenWhenTheMarkClockIsAhead() {
        val st = Ascension.ascend(hero(31), 1, t0)!!
        // Another mark clock source moved 15 minutes ahead of the real clock: Undo is refused, never written expired.
        val ahead = st.copy(stable = st.stable.copy(from = t0 + 15 * min))
        assertEquals(1, Ascension.undoable(ahead, t0 + min))
        assertNull(Ascension.cancel(ahead, 1, t0 + min))
        val c = Ascension.cancel(st, 1, t0 + 9 * min)!!
        assertNull(Ascension.problem(c))
    }

    @Test fun f02_malformedOnlineMarks_heroReadWithoutThem_otherDamageRefused_backupStaysStrict() {
        val st = Ascension.ascend(hero(52), 1, t0)!!
        val o = json.encodeToJsonElement(RpgState.serializer(), st) as JsonObject
        fun withStable(k: String, v: kotlinx.serialization.json.JsonElement): JsonObject {
            val stable = o.getValue("stable") as JsonObject
            return JsonObject(o + ("stable" to JsonObject(stable + (k to v))))
        }
        assertEquals(st.stable.ascend, HeroSections.decodeOnline(json, o)!!.stable.ascend)
        val wrongType = withStable("ascend", kotlinx.serialization.json.JsonPrimitive("x"))
        val missingField = withStable("ascend", kotlinx.serialization.json.JsonArray(listOf(JsonObject(mapOf("at" to kotlinx.serialization.json.JsonPrimitive(t0))))))
        for (bad in listOf(wrongType, missingField)) {
            val d = HeroSections.decodeOnline(json, bad)
            assertNotNull(d)
            assertTrue(d!!.stable.ascend.isEmpty())
            assertEquals(st.gold, d.gold)
            // A backup holding the same hero is refused whole (strict).
            val file = BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0)
            val sealed = BackupFormat.seal(file.copy(rpg = bad, checksum = null))
            assertFalse(BackupCheck.inspect(BackupFormat.encode(sealed), true) is Inspection.Ok)
        }
        // Unrelated damage (gold not a number) is still refused, with or without marks.
        val goldBad = JsonObject(wrongType + ("gold" to kotlinx.serialization.json.JsonPrimitive("lots")))
        assertNull(HeroSections.decodeOnline(json, goldBad))
        assertNull(HeroSections.decodeOnline(json, JsonObject(o + ("gold" to kotlinx.serialization.json.JsonPrimitive("lots")))))
    }

    @Test fun f03_aDelayedUndoNeverCancelsARankTakenAgain() {
        val st = Ascension.ascend(hero(31), 1, t0)!!
        val shown = Ascension.seen(st)            // the card offered "Undo" here
        val undone = Ascension.cancel(st, 1, t0 + min)!!   // Undo tapped (another tap or screen)
        val again = Ascension.ascend(undone, 1, t0 + 2 * min)!!  // taken again
        assertEquals(1, Ascension.undoable(again, t0 + 3 * min))
        // The old card's delayed Undo arrives: the saved marks are not what it showed, so the store refuses it.
        assertFalse(Ascension.stillSeen(again, shown))
        assertTrue(Ascension.stillSeen(again, Ascension.seen(again)))
        assertEquals(1, Ascension.held(again.stable))
    }
}

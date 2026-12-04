package com.hobbies.tracker.quickadd

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LookupState
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.QuickAddRules
import com.hobbies.tracker.data.QuickDest
import com.hobbies.tracker.data.QuickSaveGate
import com.hobbies.tracker.data.SavePhase
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.net.LinkInfo
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.ShareLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B19 closeout: F01 draft info, F02 duplicate confirmation, F04 save lifecycle. Synthetic titles only. */
class QuickAddCloseoutTest {
    private val elden = MetaResult("ELDEN RING", "steam", "1245620", coverUrl = "https://x/c.jpg", description = "Old info")
    private val witcher = MetaResult("The Witcher 3: Wild Hunt", "steam", "292030", coverUrl = "https://x/w.jpg")
    private fun steamDraft() = QuickAddRules.drafts(ShareLinks.parse("https://store.steampowered.com/app/1245620/ELDEN_RING/").entries).single()
    private fun found(): com.hobbies.tracker.data.QuickDraft {
        val (d, id) = QuickAddRules.startLookup(steamDraft())
        return QuickAddRules.applyLookup(d, id, LinkInfo(meta = elden, title = "ELDEN RING", choices = listOf(elden)))
    }
    private fun item(id: Long, title: String, status: Status = Status.UP_NEXT, source: String? = null, ext: String? = null) =
        Item(id, title, MediaType.GAME, Moment.DECK, status, source = source, externalId = ext)

    // ---------- F01 ----------

    @Test fun editingAfterInfoArrivedDropsInfoThatNoLongerMatches() {
        val d = found()
        assertEquals(elden, d.meta); assertEquals(LookupState.FOUND, d.lookup)
        // Another title: cover, ids and description are no longer used; the old match stays offered, and a new search can start.
        val e = QuickAddRules.editTitle(d, "Hollow Knight")
        assertNull(e.meta); assertEquals(LookupState.CHOOSE, e.lookup); assertTrue(elden in e.choices)
        assertTrue(e.note!!.contains("ELDEN RING")); assertEquals("Hollow Knight", e.title)
        val save = QuickAddRules.saveOf(e, emptyList(), emptySet())
        assertNull("no old external id or cover is saved", save.meta)
        // A small edit of the same title (case, punctuation) keeps the info.
        assertEquals(elden, QuickAddRules.editTitle(d, "Elden Ring").meta)
        // Keeping the info with a custom title only by an explicit tap on it.
        val kept = QuickAddRules.pick(e, elden)
        assertEquals("Hollow Knight", kept.title); assertEquals(elden, kept.meta); assertEquals(LookupState.FOUND, kept.lookup)
    }

    @Test fun editingDuringALookupNeverStaysLoading() {
        val (d, id) = QuickAddRules.startLookup(steamDraft())
        val typed = QuickAddRules.editTitle(d, "My name")
        assertEquals(LookupState.NONE, typed.lookup) // the look-up is stopped, not left spinning
        // Its late answer changes nothing.
        assertEquals(typed, QuickAddRules.applyLookup(typed, id, LinkInfo(meta = elden, title = "ELDEN RING")))
        // A new search for the typed title can start and lands.
        val (again, id2) = QuickAddRules.startLookup(typed)
        val res = QuickAddRules.applyLookup(again, id2, LinkInfo(meta = MetaResult("My Name", "steam", "7")))
        assertEquals(LookupState.FOUND, res.lookup); assertEquals("My name", res.title); assertEquals("7", res.meta?.externalId)
    }

    @Test fun repeatedSearchesOnlyTheLatestLands() {
        val typed = QuickAddRules.editTitle(steamDraft(), "Witcher 3")
        val (s1, id1) = QuickAddRules.startLookup(typed)
        val (s2, id2) = QuickAddRules.startLookup(s1)
        val newer = QuickAddRules.applyLookup(s2, id2, LinkInfo(meta = MetaResult("Witcher 3", "steam", "2")))
        assertEquals("2", newer.meta?.externalId)
        // The older search answers last: dropped.
        assertEquals(newer, QuickAddRules.applyLookup(newer, id1, LinkInfo(meta = MetaResult("Witcher 3", "steam", "1"))))
        // A match under another name for a typed title is offered, not used, until tapped.
        val (s3, id3) = QuickAddRules.startLookup(QuickAddRules.editTitle(newer, "witcher"))
        val offered = QuickAddRules.applyLookup(s3, id3, LinkInfo(meta = witcher, choices = listOf(witcher)))
        assertNull(offered.meta); assertEquals(LookupState.CHOOSE, offered.lookup); assertEquals("witcher", offered.title); assertTrue(witcher in offered.choices)
    }

    @Test fun noInfoClearsTheInfoAndStopsALookup() {
        val none = QuickAddRules.pick(found(), null)
        assertNull(none.meta); assertEquals("ELDEN RING", none.title); assertEquals(LookupState.CHOOSE, none.lookup)
        assertNull(QuickAddRules.saveOf(none, emptyList(), emptySet()).meta)
        val (loading, id) = QuickAddRules.startLookup(steamDraft())
        val stopped = QuickAddRules.pick(loading, null)
        assertFalse(stopped.lookup == LookupState.LOADING)
        assertEquals(stopped, QuickAddRules.applyLookup(stopped, id, LinkInfo(meta = elden)))
    }

    // ---------- F02 ----------

    @Test fun addAnywayHoldsExactlyTheMatchesItWasGivenFor() {
        val lib = listOf(item(1, "Hollow Knight", Status.FINISHED))
        val d = QuickAddRules.editTitle(QuickAddRules.drafts(emptyList()).single(), "Hollow Knight")
        val dups = QuickAddRules.duplicates(lib, d.title, null)
        val ok = d.copy(dupAck = QuickAddRules.ackFor(d, dups, emptySet()))
        assertTrue(QuickAddRules.acked(ok, dups, emptySet()))
        // A newly synced duplicate: the confirmation no longer counts.
        val more = QuickAddRules.duplicates(lib + item(2, "Hollow Knight"), d.title, null)
        assertFalse(QuickAddRules.acked(ok, more, emptySet())); assertTrue(QuickAddRules.blocked(ok, more, emptySet()))
        // Another draft can't borrow it.
        assertFalse(QuickAddRules.acked(ok.copy(key = 9), dups, emptySet()))
        // Late info that makes it a duplicate of another title (same Steam page): asked again.
        val (look, id) = QuickAddRules.startLookup(ok)
        val withInfo = QuickAddRules.applyLookup(look, id, LinkInfo(meta = MetaResult("Hollow Knight", "steam", "367520")))
        val lib2 = lib + item(3, "HK (Steam copy)", source = "steam", ext = "367520")
        val dups2 = QuickAddRules.duplicates(lib2, withInfo.title, withInfo.meta)
        assertEquals(setOf(1L, 3L), dups2.map { it.id }.toSet())
        assertTrue(QuickAddRules.blocked(withInfo, dups2, emptySet()))
    }

    @Test fun theSaveIsCheckedAgainstTheLibraryAndTheOtherTitles() {
        val lib = listOf(item(1, "Hollow Knight", Status.FINISHED))
        fun s(t: String, ids: Set<Long> = emptySet(), rep: Boolean = false) = QuickAddRules.Save(t, MediaType.GAME, Moment.DECK, QuickDest.UP_NEXT, null, ids, rep)
        assertNull(QuickAddRules.saveProblem(lib, listOf(s("Celeste"), s("Hollow Knight", setOf(1L)))))
        // Not confirmed, or confirmed for other matches (a duplicate synced in after the tick): the whole save stops.
        assertEquals("Hollow Knight", QuickAddRules.saveProblem(lib, listOf(s("Celeste"), s("Hollow Knight"))))
        assertEquals("Hollow Knight", QuickAddRules.saveProblem(lib + item(2, "Hollow Knight"), listOf(s("Celeste"), s("Hollow Knight", setOf(1L)))))
        // A confirmed duplicate that disappeared meanwhile: asked again too (the matches changed).
        assertEquals("Hollow Knight", QuickAddRules.saveProblem(emptyList(), listOf(s("Hollow Knight", setOf(1L)))))
        // Repeats inside one save: the second one needs its own confirmation.
        assertEquals("celeste!", QuickAddRules.saveProblem(lib, listOf(s("Celeste"), s("celeste!"))))
        assertNull(QuickAddRules.saveProblem(lib, listOf(s("Celeste"), s("celeste!", rep = true))))
    }

    @Test fun severalSelectedDraftsCarryTheirOwnConfirmation() {
        val lib = listOf(item(1, "Same Show", Status.FINISHED))
        val two = QuickAddRules.drafts(ShareLinks.parse("https://anilist.co/anime/1 https://anilist.co/anime/2").entries)
            .map { QuickAddRules.applyLookup(it, 0, LinkInfo(meta = MetaResult("Same Show", "anilist", "x"), title = "Same Show")) }
        val partners = QuickAddRules.repeatPartners(two)
        val dups = two.associate { it.key to QuickAddRules.duplicates(lib, it.title, it.meta) }
        val acked = two.map { it.copy(dupAck = QuickAddRules.ackFor(it, dups[it.key]!!, partners[it.key].orEmpty())) }
        val saves = acked.map { QuickAddRules.saveOf(it, dups[it.key]!!, partners[it.key].orEmpty()) }
        assertEquals(listOf(false, true), saves.map { it.ackRepeat })
        assertTrue(saves.all { it.ackIds == setOf(1L) })
        assertNull(QuickAddRules.saveProblem(lib, saves))
        // Unticking the first: the second is no longer a repeat, so its old repeat confirmation doesn't count.
        val one = listOf(acked[0].copy(selected = false), acked[1])
        val p1 = QuickAddRules.repeatPartners(one)
        assertFalse(QuickAddRules.acked(acked[1], dups[acked[1].key]!!, p1[acked[1].key].orEmpty()))
    }

    // ---------- F04 ----------

    @Test fun oneSaveAtATimeAndNoCancelWhileSaving() {
        val g = QuickSaveGate()
        assertTrue(g.editable)
        assertTrue(g.begin()); assertEquals(SavePhase.SAVING, g.phase)
        assertFalse("a second tap is refused", g.begin())
        assertFalse("Cancel / back during the save is refused", g.cancel())
        assertFalse(g.editable)
        // Failure: back to editing with the drafts kept, and Add can be tried again.
        g.notSaved(); assertEquals(SavePhase.EDITING, g.phase); assertTrue(g.begin())
        g.saved(); assertEquals(SavePhase.DONE, g.phase)
        assertFalse("nothing after a finished save", g.begin()); assertFalse(g.cancel())
        // Cancel before confirming: final, nothing can be saved after it.
        val c = QuickSaveGate()
        assertTrue(c.cancel()); assertFalse(c.begin()); assertEquals(SavePhase.CANCELLED, c.phase)
        assertNotNull(c.phase)
    }
}

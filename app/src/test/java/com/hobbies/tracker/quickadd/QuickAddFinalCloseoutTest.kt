package com.hobbies.tracker.quickadd

import com.hobbies.tracker.data.LookupState
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.QuickAddRules
import com.hobbies.tracker.data.SaveOutcome
import com.hobbies.tracker.data.SavePhase
import com.hobbies.tracker.net.LinkInfo
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.ShareLinks
import com.hobbies.tracker.ui.screens.QuickAddSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B19 final closeout: C01 (look-up ids when a link is replaced) and C02 (a failed save leaves usable drafts and its
 * outcome reaches the screen showing the session, also after the screen was recreated). Tested through the session
 * the screen uses (the same calls as the screen makes), not only through the rules.
 */
class QuickAddFinalCloseoutTest {
    private val steamMeta = MetaResult("ELDEN RING", "steam", "1245620")
    private val aniMeta = MetaResult("ONE PIECE", "anilist", "21")
    private fun entry(url: String) = ShareLinks.parse(url).entries.single()
    private fun session(url: String) = QuickAddSession.get(QuickAddSession.start(ShareLinks.parse(url), Moment.QUICK))!!

    // ---------- C01 ----------

    @Test fun replacingTheLinkNeverReusesALookupId() {
        val s = session("https://store.steampowered.com/app/1245620/ELDEN_RING/")
        val (_, idOld) = s.beginLookup(0)!!
        // A different link is pasted while the first look-up runs; the new one starts.
        assertTrue(s.replaceLink(0, entry("https://anilist.co/anime/21")))
        val afterPaste = s.drafts.single()
        assertTrue("ids only go up", afterPaste.lookId >= idOld)
        assertFalse(afterPaste.lookup == LookupState.LOADING)
        val (_, idNew) = s.beginLookup(0)!!
        assertTrue(idNew > idOld)
        // Order 1: the old link answers first (dropped), then the new one (lands).
        s.lookupDone(0, idOld, LinkInfo(meta = steamMeta, title = "ELDEN RING"), byName = false)
        assertEquals(LookupState.LOADING, s.drafts.single().lookup); assertNull(s.drafts.single().meta)
        s.lookupDone(0, idNew, LinkInfo(meta = aniMeta, title = "ONE PIECE", type = MediaType.ANIME), byName = false)
        assertEquals(aniMeta, s.drafts.single().meta); assertEquals("ONE PIECE", s.drafts.single().title)
        QuickAddSession.close(s.token)
    }

    @Test fun replacingTheLinkOtherOrder() {
        val s = session("https://store.steampowered.com/app/1245620/ELDEN_RING/")
        val (_, idOld) = s.beginLookup(0)!!
        assertTrue(s.replaceLink(0, entry("https://anilist.co/anime/21")))
        val (_, idNew) = s.beginLookup(0)!!
        // Order 2: the new link answers first (lands), then the old one (dropped, nothing overwritten).
        s.lookupDone(0, idNew, LinkInfo(meta = aniMeta, title = "ONE PIECE"), byName = false)
        val landed = s.drafts.single()
        s.lookupDone(0, idOld, LinkInfo(meta = steamMeta, title = "ELDEN RING"), byName = false)
        assertEquals(landed, s.drafts.single()); assertEquals(aniMeta, s.drafts.single().meta)
        // Twice in a row, back to the first link: still only the newest look-up counts.
        assertTrue(s.replaceLink(0, entry("https://store.steampowered.com/app/1245620/ELDEN_RING/")))
        val (_, id3) = s.beginLookup(0)!!
        assertTrue(id3 > idNew)
        s.lookupDone(0, idNew, LinkInfo(meta = aniMeta), byName = false)
        assertEquals(LookupState.LOADING, s.drafts.single().lookup)
        // A pure rule check: the replaced draft keeps the old draft's id, never 0.
        val cur = QuickAddRules.startLookup(QuickAddRules.startLookup(QuickAddRules.drafts(listOf(entry("https://s.team/a/1"))).single()).first).first
        assertEquals(cur.lookId, QuickAddRules.replaceLink(cur, entry("https://anilist.co/anime/2")).lookId)
        QuickAddSession.close(s.token)
    }

    // ---------- C02 ----------

    @Test fun anAnswerDroppedWhileSavingNeverLeavesTheDraftLoading() {
        val s = session("https://store.steampowered.com/app/1245620/ELDEN_RING/")
        val (_, id) = s.beginLookup(0)!!
        assertTrue(s.gate.begin()); s.phase = SavePhase.SAVING
        // The answer arrives during the save: refused (nothing changes while saving).
        s.lookupDone(0, id, LinkInfo(meta = steamMeta, title = "ELDEN RING"), byName = false)
        assertEquals(LookupState.LOADING, s.drafts.single().lookup)
        // The save fails: the draft is usable again, with a note, and can be searched and saved again.
        s.finishSave(SaveOutcome.Error)
        val d = s.drafts.single()
        assertEquals(SavePhase.EDITING, s.phase); assertTrue(s.gate.editable)
        assertEquals(LookupState.NONE, d.lookup); assertNotNull(d.note); assertTrue(d.title.isNotBlank())
        assertNotNull(s.notice)
        // A late answer of the dropped look-up still changes nothing; a new search works.
        s.lookupDone(0, id, LinkInfo(meta = steamMeta), byName = false)
        assertNull(s.drafts.single().meta)
        val (_, id2) = s.beginLookup(0)!!
        s.lookupDone(0, id2, LinkInfo(meta = steamMeta, title = "ELDEN RING"), byName = true)
        assertEquals(steamMeta, s.drafts.single().meta)
        assertTrue("Add can be tried again", s.gate.begin())
        QuickAddSession.close(s.token)
    }

    @Test fun outcomesReachTheScreenAfterItWasRecreated() {
        val token = QuickAddSession.start(ShareLinks.parse("https://anilist.co/anime/21"), Moment.QUICK)
        val s = QuickAddSession.get(token)!!
        assertTrue(s.gate.begin()); s.phase = SavePhase.SAVING
        // The phone turns while saving: the new screen finds the same session (with its drafts and save state).
        val recreated = QuickAddSession.find(token)
        assertSame(s, recreated)
        val rev0 = s.libraryRev
        // The duplicates changed: the new screen gets the message and reads the library again.
        s.finishSave(SaveOutcome.DuplicatesChanged("ONE PIECE"))
        assertTrue(recreated!!.notice!!.contains("ONE PIECE")); assertEquals(rev0 + 1, recreated.libraryRev)
        assertEquals(SavePhase.EDITING, recreated.phase)
        // Restore running: message, no reload. Error: message.
        recreated.notice = null; assertTrue(recreated.gate.begin()); recreated.phase = SavePhase.SAVING
        recreated.finishSave(SaveOutcome.Busy)
        assertTrue(recreated.notice!!.contains("restored")); assertEquals(rev0 + 1, recreated.libraryRev)
        // A finished save: found once more after a recreation, with its message, then closed.
        assertTrue(recreated.gate.begin()); recreated.phase = SavePhase.SAVING
        recreated.finishSave(SaveOutcome.Added("Added ONE PIECE"))
        val again = QuickAddSession.find(token)!!
        assertEquals(SavePhase.DONE, again.phase); assertEquals("Added ONE PIECE", again.doneMessage)
        assertFalse("no Cancel after the save", again.gate.cancel())
        QuickAddSession.close(token)
        assertNull(QuickAddSession.find(token))
    }

    @Test fun noEditsOrLookupsWhileSaving() {
        val s = session("https://anilist.co/anime/21")
        assertTrue(s.gate.begin()); s.phase = SavePhase.SAVING
        assertFalse(s.edit(0) { QuickAddRules.editTitle(it, "Changed") })
        assertNull(s.beginLookup(0))
        assertFalse(s.replaceLink(0, entry("https://s.team/a/5")))
        assertEquals("https://anilist.co/anime/21".let { ShareLinks.classify(it)!!.id }, s.drafts.single().link?.id)
        s.finishSave(SaveOutcome.Error)
        assertTrue(s.edit(0) { QuickAddRules.editTitle(it, "Changed") })
        QuickAddSession.close(s.token)
    }
}

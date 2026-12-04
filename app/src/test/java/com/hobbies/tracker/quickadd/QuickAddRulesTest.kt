package com.hobbies.tracker.quickadd

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LookupState
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.QuickAddRules
import com.hobbies.tracker.data.QuickDest
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.net.LinkInfo
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.ShareLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B19: Quick add drafts, late look-ups, duplicates and where a saved title goes. Synthetic titles only. */
class QuickAddRulesTest {
    private val t0 = 1_800_000_000_000L
    private fun item(id: Long, title: String, moment: Moment, status: Status, shelf: String? = null, order: Int = 0, source: String? = null, ext: String? = null) =
        Item(id, title, moment.defaultType, moment, status, queueOrder = order, shelf = shelf, source = source, externalId = ext, hoursPlayed = 2.0, percent = 10, startedAt = t0)

    private val steam = MetaResult("ELDEN RING", "steam", "1245620", coverUrl = "https://x/c.jpg")

    // ---------- Drafts ----------

    @Test fun draftsFromAShare() {
        val d = QuickAddRules.drafts(ShareLinks.parse("https://store.steampowered.com/app/1245620/ELDEN_RING/ https://anilist.co/manga/30013 https://example.com/x https://exa").entries)
        assertEquals(listOf(Moment.DECK, Moment.QUICK, Moment.QUICK, Moment.QUICK), d.map { it.moment })
        assertEquals(listOf(LookupState.LOADING, LookupState.LOADING, LookupState.NONE, LookupState.NONE), d.map { it.lookup })
        assertEquals("ELDEN RING", d[0].title) // the name from the address, before any look-up
        assertTrue(d[2].note!!.contains("example.com")); assertTrue(d[3].malformed)
        assertTrue(d.all { it.dest == QuickDest.UP_NEXT && it.selected && it.rev == 0 })
        // The "+" shortcut: one empty draft.
        val plus = QuickAddRules.drafts(emptyList())
        assertEquals(1, plus.size); assertEquals("", plus[0].title); assertFalse(plus[0].ready)
        // Moments per kind of title.
        assertEquals(Moment.BEDTIME, QuickAddRules.drafts(ShareLinks.parse("https://www.imdb.com/title/tt0944947/").entries).single().let { QuickAddRules.applyLookup(it, 0, LinkInfo(type = MediaType.SERIES)).moment })
        assertEquals(Moment.KOBO, QuickAddRules.drafts(ShareLinks.parse("https://www.goodreads.com/book/show/1-x").entries).single().moment)
        assertEquals(Moment.CAR, QuickAddRules.drafts(ShareLinks.parse("https://www.audible.com/pd/X-Audiobook/B08G9PRS1K").entries).single().moment)
    }

    @Test fun lookupFillsAnUntouchedDraft() {
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://s.team/a/1245620").entries).single()
        val (d1, rev) = QuickAddRules.startLookup(d0)
        val d2 = QuickAddRules.applyLookup(d1, rev, LinkInfo(meta = steam, title = "ELDEN RING", type = MediaType.GAME, choices = listOf(steam)))
        assertEquals("ELDEN RING", d2.title); assertEquals(steam, d2.meta); assertEquals(LookupState.FOUND, d2.lookup)
    }

    @Test fun aLateLookupNeverOverwritesNewerTyping() {
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://s.team/a/1245620").entries).single()
        val (d1, rev) = QuickAddRules.startLookup(d0)
        // The person types while the look-up is still running...
        val typed = QuickAddRules.editTitle(d1, "My own name")
        // ...then the slow answer arrives: dropped completely (no title, no cover, no type change).
        val late = QuickAddRules.applyLookup(typed, rev, LinkInfo(meta = steam, title = "ELDEN RING", type = MediaType.ANIME))
        assertEquals(typed, late)
        // Same for a type change made meanwhile (the match would be for the old type).
        val other = QuickAddRules.changeMoment(d1, Moment.BEDTIME)
        assertEquals(other, QuickAddRules.applyLookup(other, rev, LinkInfo(meta = steam)))
        // A moment change that keeps the type does not drop the answer, and never moves the draft back.
        val kept = QuickAddRules.changeMoment(d1, Moment.BIG_SCREEN)
        val applied = QuickAddRules.applyLookup(kept, rev, LinkInfo(meta = steam, type = MediaType.GAME))
        assertEquals(Moment.BIG_SCREEN, applied.moment); assertEquals(steam, applied.meta)
        // A title typed BEFORE the look-up started is never replaced either (info is still added).
        val typedFirst = QuickAddRules.editTitle(d0, "Elden Ring (my copy)")
        val (s, r2) = QuickAddRules.startLookup(typedFirst)
        val filled = QuickAddRules.applyLookup(s, r2, LinkInfo(meta = steam, title = "ELDEN RING"))
        assertEquals("Elden Ring (my copy)", filled.title); assertEquals(steam, filled.meta)
    }

    @Test fun offlineAndNotFound() {
        val d = QuickAddRules.drafts(ShareLinks.parse("https://s.team/a/5").entries).single()
        assertEquals(LookupState.OFFLINE, QuickAddRules.applyLookup(d, 0, LinkInfo(title = "Hint", offline = true, note = "n")).lookup)
        val nf = QuickAddRules.applyLookup(d, 0, LinkInfo(title = "Hint"))
        assertEquals(LookupState.NOT_FOUND, nf.lookup); assertEquals("Hint", nf.title); assertTrue(nf.ready)
    }

    @Test fun pickAnotherMatchOrNone() {
        val d = QuickAddRules.applyLookup(QuickAddRules.drafts(ShareLinks.parse("https://youtu.be/dQw4w9WgXcQ").entries).single(), 0,
            LinkInfo(meta = steam, title = "ELDEN RING", choices = listOf(steam, MetaResult("Elden Ring Nightreign", "steam", "2622380"))))
        val other = QuickAddRules.pick(d, d.choices[1])
        assertEquals("Elden Ring Nightreign", other.title); assertEquals("2622380", other.meta?.externalId)
        val none = QuickAddRules.pick(other, null)
        assertNull(none.meta); assertEquals("Elden Ring Nightreign", none.title)
    }

    // ---------- Duplicates ----------

    @Test fun duplicatesAcrossTheWholeLibrary() {
        val lib = listOf(
            item(1, "The Witcher 3: Wild Hunt", Moment.BIG_SCREEN, Status.ACTIVE),
            item(2, "Frieren", Moment.BEDTIME, Status.UP_NEXT),
            item(3, "Dungeon Crawler Carl", Moment.CAR, Status.ON_HOLD, Shelf.SOMEDAY),
            item(4, "Pokémon Legends", Moment.DECK, Status.ON_HOLD),
            item(5, "Berserk", Moment.QUICK, Status.ON_HOLD, Shelf.ABANDONED),
            item(6, "ELDEN RING", Moment.DECK, Status.FINISHED, source = "steam", ext = "1245620"),
            item(7, "It", Moment.KOBO, Status.UP_NEXT),
        )
        fun hit(t: String, m: MetaResult? = null) = QuickAddRules.duplicates(lib, t, m).map { it.id to it.place }
        assertEquals(listOf(1L to Place.NOW), hit("witcher 3 wild hunt"))
        assertEquals(listOf(2L to Place.UP_NEXT), hit("FRIEREN"))
        assertEquals(listOf(3L to Place.SOMEDAY), hit("Dungeon Crawler Carl: A LitRPG Adventure")) // subtitle
        assertEquals(listOf(4L to Place.PAUSED), hit("Pokemon Legends")) // accents
        assertEquals(listOf(5L to Place.ABANDONED), hit("Berserk"))
        assertEquals(listOf(6L to Place.FINISHED), hit("Elden Ring"))
        // Same Steam page under another name: still found, and marked as the same source.
        val bySource = QuickAddRules.duplicates(lib, "Some other name", steam)
        assertEquals(6L, bySource.single().id); assertTrue(bySource.single().sameSource)
        // Not duplicates: a different subtitle, a short title inside a longer one, a sequel.
        assertTrue(hit("It Ends with Us").isEmpty())
        assertTrue(hit("Berserk of Gluttony").isEmpty())
        assertTrue(hit("The Witcher 2").isEmpty())
        assertTrue(QuickAddRules.duplicates(listOf(item(8, "Persona 5: Royal", Moment.DECK, Status.UP_NEXT)), "Persona 5: Tactica", null).isEmpty())
    }

    @Test fun duplicateBlocksUntilConfirmedAndBatchRepeats() {
        val lib = listOf(item(1, "Frieren", Moment.BEDTIME, Status.FINISHED))
        val d = QuickAddRules.editTitle(QuickAddRules.drafts(emptyList()).single(), "Frieren")
        val dups = QuickAddRules.duplicates(lib, d.title, null)
        assertTrue(QuickAddRules.blocked(d, dups, emptySet()))
        val ok = d.copy(dupAck = QuickAddRules.ackFor(d, dups, emptySet()))
        assertFalse(QuickAddRules.blocked(ok, dups, emptySet()))
        // Unticked (multi-share): it doesn't block the others.
        assertFalse(QuickAddRules.blocked(d.copy(selected = false), dups, emptySet()))
        // Changing the title asks again.
        assertNull(QuickAddRules.editTitle(ok, "Frieren 2").dupAck)
        // The same title twice in one share: the second one must be confirmed.
        val two = QuickAddRules.drafts(ShareLinks.parse("https://anilist.co/anime/1 https://anilist.co/anime/2").entries)
            .map { QuickAddRules.applyLookup(it, 0, LinkInfo(meta = MetaResult("Same Show", "anilist", "x"), title = "Same Show")) }
        assertEquals(setOf(two[1].key), QuickAddRules.repeatsInBatch(two))
        assertEquals(mapOf(two[1].key to setOf(two[0].key)), QuickAddRules.repeatPartners(two))
        assertTrue(QuickAddRules.repeatsInBatch(listOf(two[0], two[1].copy(selected = false))).isEmpty())
        // No title: blocked.
        assertTrue(QuickAddRules.blocked(QuickAddRules.drafts(emptyList()).single(), emptyList(), emptySet()))
    }

    // ---------- Where it goes ----------

    private val deck = listOf(
        item(10, "Current", Moment.DECK, Status.ACTIVE),
        item(11, "Next 1", Moment.DECK, Status.UP_NEXT, order = 3),
        item(12, "Next 2", Moment.DECK, Status.UP_NEXT, order = 7),
        item(13, "Wish", Moment.DECK, Status.ON_HOLD, Shelf.SOMEDAY, order = 9),
    )
    private val new = Item(0, "New", MediaType.GAME, Moment.DECK)

    @Test fun upNextJoinsTheEnd() {
        val (n, changed) = QuickAddRules.place(deck, new, QuickDest.UP_NEXT, t0)
        assertEquals(Status.UP_NEXT, n.status); assertEquals(8, n.queueOrder); assertNull(n.startedAt); assertTrue(changed.isEmpty())
    }

    @Test fun nowMakesItThePickAndMovesTheOldPickToTheFront() {
        val (n, changed) = QuickAddRules.place(deck, new, QuickDest.NOW, t0)
        assertEquals(Status.ACTIVE, n.status); assertEquals(t0, n.startedAt)
        val old = changed.single()
        assertEquals(10L, old.id); assertEquals(Status.UP_NEXT, old.status); assertEquals(2, old.queueOrder)
        // Only the status and queue place changed: progress, dates and info are kept.
        assertEquals(deck[0].copy(status = Status.UP_NEXT, queueOrder = 2), old)
    }

    @Test fun somedayNeverBecomesThePick() {
        val (n, changed) = QuickAddRules.place(emptyList(), new, QuickDest.SOMEDAY, t0)
        assertEquals(Status.ON_HOLD, n.status); assertEquals(Shelf.SOMEDAY, n.shelf); assertEquals(Place.SOMEDAY, n.place); assertNull(n.startedAt)
        assertTrue(changed.isEmpty())
        // Up next on a moment with no pick: becomes the pick, as every add does (and the note says so).
        val (first, _) = QuickAddRules.place(listOf(deck[3]), new, QuickDest.UP_NEXT, t0)
        assertEquals(Status.ACTIVE, first.status)
        assertTrue(QuickAddRules.placeNote(QuickDest.UP_NEXT, null, Moment.DECK).contains("becomes the current pick"))
        assertTrue(QuickAddRules.placeNote(QuickDest.NOW, "Current", Moment.DECK).contains("\"Current\" moves to the top"))
        assertTrue(QuickAddRules.placeNote(QuickDest.SOMEDAY, "Current", Moment.DECK).contains("won't become a pick"))
    }

    @Test fun norm() {
        assertEquals("witcher3wildhunt", QuickAddRules.norm("The Witcher 3: Wild Hunt"))
        assertEquals("pokemon", QuickAddRules.norm("Pokémon"))
        assertFalse(QuickAddRules.sameTitle("", ""))
        assertFalse(QuickAddRules.sameTitle("!!!", "???"))
    }
}

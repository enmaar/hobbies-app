package com.hobbies.tracker.rpg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P5-12 + P5-13 (D343): the card book's view, history, odds and the display-only writes ([CardShelf]). */
class P512Test {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private val a = Stickers.all[0]
    private val b = Stickers.all[1]
    private val c = Stickers.all[2]
    private val crd = "crd_" + "a".repeat(32)
    private val crd2 = "crd_" + "b".repeat(32)

    private fun state(): RpgState {
        val book = CardBook(
            version = Cards.VERSION, from = now - 30 * day,
            legacy = mapOf(a.id to 1),
            acq = listOf(
                CardAcq("quest:1", b.id, now - 2 * day, "daily", pull = "daily", luck = 0),
                CardAcq("quest:2", b.id, now - 20 * day, "daily", pull = "daily", luck = 2, dup = true),
                CardAcq("ms:1", crd, now - day, "milestone"),
                CardAcq("ms:2", crd2, now - day, "milestone"),
            ),
            cat = mapOf(crd to CardCat("finish", "EPIC", 7, "Some Title", spoiler = true), crd2 to CardCat("q25", "COMMON", 7, "Some Title")),
        )
        return RpgState(heroClass = "MONK", name = "T", startedAt = now - 40 * day, seed = 1, stickers = mapOf(a.id to 1, b.id to 2, crd to 1, crd2 to 1), cards = book)
    }

    @Test fun entries_coverEveryStickerAndCatalogCard_spoilerLockedByDefault() {
        val e = CardShelf.entries(state())
        assertEquals(Stickers.all.size + 2, e.size)
        val locked = e.first { it.id == crd }
        assertTrue("story-linked milestones hide unrevealed spoilers (D234)", locked.locked)
        assertFalse(e.first { it.id == crd2 }.locked)
        assertEquals(CardShelf.HIDE, CardShelf.spoilMode(state().cards, CardShelf.MS))
        assertEquals(CardShelf.SHOW, CardShelf.spoilMode(state().cards, StickerSet.FF9.name))
        assertEquals(2, e.first { it.id == b.id }.count)
    }

    @Test fun filters_searchAndCollections() {
        val e = CardShelf.entries(state())
        fun ids(f: CardShelf.Filter, coll: String? = null, q: String = "") = CardShelf.view(e, f, coll, null, q, now).map { it.id }.toSet()
        assertEquals(setOf(a.id, b.id, crd, crd2), ids(CardShelf.Filter.OWNED))
        assertEquals(setOf(b.id), ids(CardShelf.Filter.DUPLICATES))
        assertEquals("recent = gained in the last 7 days", setOf(b.id, crd, crd2), ids(CardShelf.Filter.RECENT))
        assertFalse(ids(CardShelf.Filter.MISSING).contains(a.id))
        assertEquals(Stickers.all.size - 2, ids(CardShelf.Filter.MISSING).size)
        assertEquals(setOf(crd, crd2), ids(CardShelf.Filter.ALL, CardShelf.MS))
        assertTrue("search never finds a locked spoiler card", ids(CardShelf.Filter.ALL, q = "some title") == setOf(crd2))
        assertTrue(ids(CardShelf.Filter.ALL, q = b.name.take(4)).contains(b.id))
        val rare = CardShelf.view(e, CardShelf.Filter.ALL, null, Rarity.EPIC, "", now)
        assertTrue(rare.all { it.rarity == Rarity.EPIC })
        // Rarest first.
        val all = CardShelf.view(e, CardShelf.Filter.ALL, null, null, "", now)
        assertEquals(all.sortedByDescending { it.rarity.ordinal }.map { it.rarity }, all.map { it.rarity })
        val prog = CardShelf.progress(e)
        assertEquals(CardShelf.MS, prog.last().first)
        assertEquals(Stickers.all.size + 2, prog.sumOf { it.third })
    }

    @Test fun history_isHonest_newestFirst_legacyUnknown() {
        val st = state()
        val h = CardShelf.history(st.cards, b.id)
        assertEquals(listOf(now - 2 * day, now - 20 * day), h.map { it.at })
        assertTrue(h[1].dup)
        val l = CardShelf.history(st.cards, a.id)
        assertEquals(1, l.size); assertNull("legacy copies have no date", l[0].at); assertEquals("legacy", l[0].src)
        val folded = st.cards.copy(folded = listOf(CardFold(a.id, "raid", 3, now - 9 * day, now - 5 * day), CardFold(a.id, "-undo", 1, now - 4 * day, now - 4 * day)))
        val hf = CardShelf.history(folded, a.id)
        assertEquals(3, hf.first { it.src == "raid" }.n)
        assertEquals(1, CardShelf.usedCount(folded, a.id))
    }

    @Test fun odds_areNormalised_withLuckyStar() {
        val (r, one) = CardShelf.odds("daily", 0, Rarity.COMMON, 25)!!
        assertEquals(0.70, r, 1e-9)
        assertEquals(0.70 / 25, one, 1e-9)
        val (lucky, _) = CardShelf.odds("daily", 2, Rarity.COMMON, 25)!!
        assertTrue("Lucky Star lowers the common share", lucky < r)
        val sum = Rarity.entries.sumOf { CardShelf.odds("raid", 1, it, 10)?.first ?: 0.0 }
        assertEquals(1.0, sum, 1e-9)
        assertNull(CardShelf.odds(null, 0, Rarity.RARE))
        assertNull("a rarity the pull can't give", CardShelf.odds("daily", 0, Rarity.DEITY))
    }

    @Test fun cabinet_ownedOnly_nineMax_reorder_displayOnly() {
        var st = state()
        assertNull("missing card refused", CardShelf.toggleFav(st, c.id))
        assertNull("locked spoiler refused", CardShelf.toggleFav(st, crd))
        val owned = Stickers.all.take(12).map { it.id }
        st = st.copy(stickers = st.stickers + owned.associateWith { 1 })
        for (id in owned) CardShelf.toggleFav(st, id)?.let { st = st.copy(cards = it) }
        assertEquals(Cards.FAV_MAX, st.cards.fav.size)
        assertNull("the tenth is refused", CardShelf.toggleFav(st, owned[10]))
        val before = st.cards
        val moved = CardShelf.moveFav(before, before.fav.last(), -99)!!
        assertEquals(listOf(before.fav.last()) + before.fav.dropLast(1), moved.fav)
        assertTrue(CardShelf.onlyDisplay(before, moved))
        assertNull(Cards.problem(moved.copy(cat = emptyMap(), acq = emptyList())))
        val out = CardShelf.toggleFav(st, owned[0])!!
        assertFalse(owned[0] in out.fav)
        // A card that left the book stays saved but isn't drawn.
        val gone = st.copy(stickers = st.stickers - owned[1])
        assertFalse(owned[1] in CardShelf.cabinet(gone))
        // Anything but the display fields is refused.
        assertFalse(CardShelf.onlyDisplay(before, before.copy(legacy = mapOf(a.id to 2))))
        assertFalse(CardShelf.onlyDisplay(before, before.copy(msFrom = 5)))
    }

    @Test fun spoilers_revealOnlySetsSeen_stickersHaveNone() {
        val st = state()
        assertNull("a sticker card has no spoiler to reveal", CardShelf.reveal(st.cards, a.id))
        val r = CardShelf.reveal(st.cards, crd)!!
        assertEquals(listOf(crd), r.seen)
        assertTrue(CardShelf.onlyDisplay(st.cards, r))
        assertFalse(CardShelf.locked(r, crd))
        assertTrue(CardShelf.locked(CardShelf.hide(r, crd), crd))
        val shown = CardShelf.setMode(st.cards, CardShelf.MS, CardShelf.SHOW)!!
        assertFalse(CardShelf.locked(shown, crd))
        assertNull(CardShelf.setMode(st.cards, CardShelf.MS, "bogus"))
        // Display fields travel in the online copy (P5-11 forCloud), so P5-12/13 change no format.
        val cloud = Cards.forCloud(r.copy(fav = listOf(a.id), spoil = mapOf(CardShelf.MS to CardShelf.SHOW)))
        assertEquals(listOf(a.id), cloud.fav); assertEquals(listOf(crd), cloud.seen); assertEquals(CardShelf.SHOW, cloud.spoil[CardShelf.MS])
    }
}

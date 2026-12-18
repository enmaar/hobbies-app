package com.hobbies.tracker.rpg

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Media cards B (D570–D574): made-up titles and cards only (never real media, design §3). */
class MediaShelfTest {
    private fun card(i: Int, step: Int, r: Rarity = Rarity.COMMON, route: MediaShelf.Route = MediaShelf.Route.EARNED, spoiler: Boolean = false) =
        MediaShelf.Card("media.test:c$i", "Hero $i", r, step, route, spoiler)

    private fun title(progress: Int, cards: List<MediaShelf.Card>) = MediaShelf.Title("test", "Made-up Saga", progress, cards)

    @After fun reset() { MediaShelf.sets = emptyList() }

    @Test fun d570IsTheTierFrame() = assertEquals(MediaShelf.Look.FRAME, MediaShelf.LOCKED_LOOK)

    @Test fun switchedOffUntilASourceExists() {
        assertFalse(MediaShelf.on)
        assertTrue(MediaShelf.shopPacks(owned = emptyMap()).isEmpty())
        MediaShelf.sets = listOf(title(0, listOf(card(1, 0))))
        assertTrue(MediaShelf.on)
    }

    @Test fun progressReachesStepsOfTwenty() {
        assertEquals(0, MediaShelf.reached(0)); assertEquals(0, MediaShelf.reached(19)); assertEquals(20, MediaShelf.reached(20))
        assertEquals(80, MediaShelf.reached(99)); assertEquals(100, MediaShelf.reached(100))
        assertEquals(0, MediaShelf.reached(-5)); assertEquals(100, MediaShelf.reached(250))
    }

    @Test fun storyOrderThenListOrder() {
        val t = title(100, listOf(card(1, 40), card(2, 0), card(3, 40), card(4, 20)))
        assertEquals(listOf("media.test:c2", "media.test:c4", "media.test:c1", "media.test:c3"), MediaShelf.slots(t, emptyMap()).map { it.card.id })
    }

    @Test fun ownedReadyAndLocked() {
        val t = title(45, listOf(card(1, 0), card(2, 20, route = MediaShelf.Route.SHOP), card(3, 40, route = MediaShelf.Route.RANDOM), card(4, 60, Rarity.LEGENDARY)))
        val s = MediaShelf.slots(t, mapOf("media.test:c1" to 2)).associateBy { it.card.id }
        assertEquals(MediaShelf.State.OWNED, s.getValue("media.test:c1").state); assertEquals("Owned", s.getValue("media.test:c1").caption); assertEquals(2, s.getValue("media.test:c1").count)
        assertEquals(MediaShelf.State.READY, s.getValue("media.test:c2").state); assertEquals("In this title's shop pack", s.getValue("media.test:c2").caption)
        assertTrue(s.getValue("media.test:c2").showName)
        assertEquals("Can drop from any pack", s.getValue("media.test:c3").caption)
        val locked = s.getValue("media.test:c4")
        assertEquals(MediaShelf.State.LOCKED, locked.state); assertEquals("Unlocks at 60 %", locked.caption)
    }

    @Test fun lockedLookFollowsD570AndSpoilersAlwaysShowTheBack() {
        val t = title(0, listOf(card(1, 60, Rarity.DEITY), card(2, 80, Rarity.EPIC, spoiler = true)))
        fun at(look: MediaShelf.Look) = MediaShelf.slots(t, emptyMap(), look).associateBy { it.card.id }
        at(MediaShelf.Look.FRAME).let { m ->
            val a = m.getValue("media.test:c1"); assertTrue(a.showTier); assertFalse(a.showName); assertFalse(a.back)
            val b = m.getValue("media.test:c2"); assertTrue(b.back); assertFalse(b.showTier); assertFalse(b.showName)
        }
        at(MediaShelf.Look.BACK).getValue("media.test:c1").let { assertTrue(it.back); assertFalse(it.showTier); assertFalse(it.showName) }
        at(MediaShelf.Look.NAME).getValue("media.test:c1").let { assertTrue(it.showName); assertTrue(it.showTier) }
        assertTrue(at(MediaShelf.Look.NAME).getValue("media.test:c2").back)
    }

    @Test fun theSpoilerSwitchHidesReadyAndOwnedSpoilersToo() {
        val t = title(100, listOf(card(1, 0, Rarity.EPIC, spoiler = true), card(2, 20, Rarity.EPIC, spoiler = true)))
        val hide = MediaShelf.slots(t, mapOf("media.test:c2" to 1), hidden = { it.spoiler })
        assertTrue(hide.all { it.back && !it.showName && !it.showTier })
        assertEquals(listOf(MediaShelf.State.READY, MediaShelf.State.OWNED), hide.map { it.state })
        hide.forEach { assertFalse(MediaShelf.spoken(it).contains("Hero")) }
        val shown = MediaShelf.slots(t, mapOf("media.test:c2" to 1), hidden = { false })
        assertTrue(shown.none { it.back }); assertTrue(shown.all { it.showName })
    }

    @Test fun aHiddenNameIsNeverSpoken() {
        val t = title(0, listOf(card(1, 60, Rarity.DEITY), card(2, 80, spoiler = true)))
        MediaShelf.slots(t, emptyMap(), MediaShelf.Look.FRAME).forEach { assertFalse(MediaShelf.spoken(it).contains("Hero")) }
        assertTrue(MediaShelf.spoken(MediaShelf.slots(t, emptyMap(), MediaShelf.Look.FRAME)[0]).contains("Deity"))
        assertFalse(MediaShelf.spoken(MediaShelf.slots(t, emptyMap(), MediaShelf.Look.FRAME)[1]).contains("Common"))
    }

    @Test fun anOwnedCardStaysOwnedWhateverTheProgress() {
        // An Undo that takes a step back (media cards A) never hides a card you own.
        val t = title(0, listOf(card(1, 80, Rarity.EPIC)))
        assertEquals(MediaShelf.State.OWNED, MediaShelf.slots(t, mapOf("media.test:c1" to 1)).single().state)
        assertEquals(MediaShelf.State.LOCKED, MediaShelf.slots(t, mapOf("media.test:c1" to 0)).single().state)
        assertEquals(MediaShelf.State.LOCKED, MediaShelf.slots(t, mapOf("media.test:c1" to -1)).single().state)
    }

    @Test fun summaryNamesTheNextBatch() {
        val t = title(30, listOf(card(1, 0), card(2, 20), card(3, 40), card(4, 40), card(5, 60)))
        assertEquals(MediaShelf.Summary(1, 5, 40, 2), MediaShelf.summary(t, mapOf("media.test:c2" to 1)))
        assertNull(MediaShelf.summary(title(100, t.cards), emptyMap()).nextAt)
    }

    @Test fun shopPacksListOnlyUnlockedUnownedShopCards() {
        val a = MediaShelf.Title("b", "Beta Tale", 40, listOf(
            card(1, 0, route = MediaShelf.Route.SHOP), card(2, 20, route = MediaShelf.Route.SHOP), card(3, 60, route = MediaShelf.Route.SHOP),
            card(4, 0, route = MediaShelf.Route.RANDOM)))
        val b = MediaShelf.Title("a", "alpha Quest", 0, listOf(card(5, 20, route = MediaShelf.Route.SHOP)))
        val packs = MediaShelf.shopPacks(listOf(a, b), mapOf("media.test:c1" to 1))
        assertEquals(listOf(MediaShelf.ShopPack("b", "Beta Tale", 1)), packs)
    }
}

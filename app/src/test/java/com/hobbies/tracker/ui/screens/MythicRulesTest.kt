package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.rpg.CardShelf
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.Rarity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/** D850: the pure rules behind the Mythic screens (motion timing, routes, fans, sprites, roaming). */
class MythicRulesTest {
    @Test fun hpEntryCountsUpAndNeverPassesTheRealValue() {
        assertEquals(0, HpEntryRules.shown(120, 0f))
        assertEquals(60, HpEntryRules.shown(120, 0.5f))
        assertEquals(120, HpEntryRules.shown(120, 1f))
        assertEquals(120, HpEntryRules.shown(120, 7f))
        assertEquals(0, HpEntryRules.shown(0, 0.5f))
        assertEquals(170, HpEntryRules.DELAY_MS)
        assertEquals(1460, HpEntryRules.FILL_MS)
    }

    @Test fun smoothstepIsTheApprovedCurve() {
        assertEquals(0f, MythicMotion.smooth(0f), 0f)
        assertEquals(0.5f, MythicMotion.smooth(0.5f), 1e-6f)
        assertEquals(1f, MythicMotion.smooth(1f), 0f)
        assertEquals(0.104f, MythicMotion.smooth(0.2f), 1e-3f) // u²(3−2u)
        assertEquals(1f, MythicMotion.smooth(3f), 0f)
    }

    @Test fun routesKeepTheirTabLit() {
        assertEquals("hero", MythicRoutes.tabOf(MythicRoutes.COMPANIONS))
        assertEquals("hero", MythicRoutes.tabOf(MythicRoutes.SANCTUARY))
        assertEquals("hero", MythicRoutes.tabOf("world"))
        assertEquals("library", MythicRoutes.tabOf(MythicRoutes.LIBRARY_ALL)) // review D850: the full list keeps Library lit
        assertEquals(null, MythicRoutes.forWorld("hero:bosses")) // bosses open the tools page at that part (MythicHeroScreen)
        assertEquals("stats", MythicRoutes.tabOf(MythicRoutes.STATS_ALL))
        assertEquals("settings", MythicRoutes.tabOf(MythicRoutes.SETTINGS_ALL))
        assertEquals("library", MythicRoutes.tabOf("library"))
        assertEquals(MythicRoutes.WARDROBE, MythicRoutes.forWorld("hero:wardrobe"))
        assertEquals(MythicRoutes.CARDS, MythicRoutes.forWorld("hero:stickers"))
        assertNull(MythicRoutes.forWorld("library"))
    }

    @Test fun statsBarsAreTheFourLargestKindsWithTime() {
        val bars = MythicStatsRules.bars(mapOf("Audiobooks" to 60, "Reading" to 210, "Games" to 150, "Series" to 90, "Anime" to 10))
        assertEquals(listOf("Reading", "Games", "Series", "Audiobooks"), bars.map { it.first })
        assertTrue(MythicStatsRules.bars(mapOf("Games" to 0)).isEmpty())
        assertEquals("Reading", MythicStatsRules.kind(com.hobbies.tracker.data.MediaType.EBOOK))
        assertEquals("Reading", MythicStatsRules.kind(com.hobbies.tracker.data.MediaType.MANGA))
        val week = MythicStatsRules.week(LocalDate.of(2026, 12, 23))
        assertEquals(7, week.size)
        assertEquals(DayOfWeek.MONDAY, week.first().dayOfWeek)
        assertEquals("45m", MythicStatsRules.short(45))
        assertEquals("2 h 20", MythicStatsRules.short(140))
        assertEquals("3 h", MythicStatsRules.short(180))
        assertEquals("", MythicStatsRules.short(0))
    }

    private fun card(id: String, count: Int = 1, gain: Long? = null) = CardShelf.Entry(id, id, Rarity.COMMON, "S", count, null, null, false, gain)

    @Test fun cardFanNeverRepeatsACardAndShowsOnlyWhatExists() {
        assertTrue(MythicCardRules.fan(0, 0).isEmpty())
        assertEquals(listOf(0 to 0), MythicCardRules.fan(1, 0))
        assertEquals(setOf(0, 1), MythicCardRules.fan(2, 0).map { it.second }.toSet())
        assertTrue(MythicCardRules.shift(2, 1) - MythicCardRules.shift(2, 0) >= 0.3f) // two cards never hide each other
        assertEquals(0.30f, MythicCardRules.shift(9, 1), 1e-6f)
        val f = MythicCardRules.fan(9, 0)
        assertEquals(3, f.map { it.second }.toSet().size)
        assertEquals(0 to 0, f.last()) // the centre card is drawn last (on top)
        assertEquals(8, f.first { it.first == -1 }.second)
        assertEquals("2 of 9", MythicCardRules.position(1, 9))
    }

    @Test fun pocketsFollowTheCabinetTheRecentGainsAndOwnership() {
        val all = listOf(card("a", gain = 3), card("b", gain = 9), card("c", count = 0), card("d", gain = null))
        assertEquals(listOf("b", "a"), MythicCardRules.cards(all, listOf("b", "a", "b"), MythicCardRules.Pocket.FAVOURITES).map { it.id })
        assertEquals(listOf("b", "a"), MythicCardRules.cards(all, emptyList(), MythicCardRules.Pocket.RECENT).map { it.id })
        assertEquals(listOf("a", "b", "d"), MythicCardRules.cards(all, emptyList(), MythicCardRules.Pocket.ALL).map { it.id })
        assertEquals(0f, MythicCardRules.deal(0f, 0), 0f)
        assertEquals(1f, MythicCardRules.deal(740f + 65f * 2, 2), 0f)
        assertTrue(MythicCardRules.deal(400f, 1) < MythicCardRules.deal(400f, 0))
    }

    @Test fun wardrobeRowShowsThreeAroundTheChoice() {
        assertEquals(listOf(0, 1, 2), MythicWardrobeRules.window(0, 10))
        assertEquals(listOf(1, 2, 3), MythicWardrobeRules.window(2, 10))
        assertEquals(listOf(7, 8, 9), MythicWardrobeRules.window(9, 10))
        assertEquals(listOf(0, 1), MythicWardrobeRules.window(1, 2))
        val names = (0..9).map { "A$it" }
        assertEquals("A3 unlocks at level 10 (you are level 8).", MythicWardrobeRules.nextLine(MythicWardrobeRules.Tab.ARMOUR, names, 2, 8, 0, 0))
        assertEquals("Every armour is yours.", MythicWardrobeRules.nextLine(MythicWardrobeRules.Tab.ARMOUR, names, 9, 40, 0, 0))
    }

    @Test fun spriteFramesFollowTheSheets() {
        assertEquals(0, MythicActors.walkFrame(0f))
        assertEquals(11, MythicActors.walkFrame(11.5f / 12f))
        assertEquals(0, MythicActors.walkFrame(1f)) // 12 fps loop over 0–11
        assertEquals(23, MythicActors.idleFrame(23.5f / 12f))
        assertEquals(12, MythicActors.affectionFrame(0f))
        assertEquals(16, MythicActors.affectionFrame(0.45f))
        assertEquals(12, MythicActors.affectionFrame(0.95f))
        assertNull(MythicActors.affectionFrame(1.05f))
        val p0 = MythicActors.portraitPose(0f); val p1 = MythicActors.portraitPose(3f); val p2 = MythicActors.portraitPose(5f)
        assertTrue(p0.walking && p0.facing == 1)
        assertFalse(p1.walking)
        assertTrue(p2.walking && p2.facing == -1)
        assertEquals(MythicActors.portraitPose(1f), MythicActors.portraitPose(9.4f)) // 8.4 s loop
    }

    @Test fun onlyAMatchingCompanionGetsASampleActor() {
        fun c(name: String) = CompanionRec(id = "cmp:1", item = 1, born = 0, plan = "QUAD", seed = 1, name = name, type = "MANGA")
        assertEquals("fox", MythicActors.actorFor(c("Ember"))?.id)
        assertEquals("rabbit", MythicActors.actorFor(c(" pip "))?.id)
        assertNull(MythicActors.actorFor(c("Fighting Dog")))
        assertEquals("Start", formLabel(0, 4)); assertEquals("66%", formLabel(2, 4)); assertEquals("Finish", formLabel(4, 5))
    }

    @Test fun sanctuaryCallPetPauseBehaveLikeTheApprovedStudy() {
        val w = SanctuaryWorld(3, calm = false)
        w.select(1)
        assertEquals("Listening", w.status)
        w.call()
        assertEquals("On the way", w.status)
        repeat(50) { w.step(0.05f) { 0.1f } } // 2.5 s: there, and staying (5 s) before roaming on
        val a = w.animals[1]
        assertEquals(0.5f, a.x, 0.03f)
        assertTrue(a.y <= SanctuaryWorld.MAX_Y + 1e-4f)
        assertEquals("Here with you", w.status)
        w.pet()
        assertEquals("Loves that!", w.status)
        assertFalse(w.frame(1).walking)
        assertTrue(w.frame(1).index in 12..16)
        // Paused: nothing moves, a tap is simply there.
        w.paused = true
        val before = w.animals.map { it.x }
        repeat(20) { w.step(0.05f) { 0.1f } }
        assertEquals(before[0], w.animals[0].x, 0f)
        w.move(0.3f, 0.9f)
        assertEquals(0.3f, w.animals[1].x, 1e-6f)
        assertEquals(SanctuaryWorld.MAX_Y, w.animals[1].y, 1e-6f)
        assertEquals("Here with you", w.status)
        // Roaming stays inside the field.
        w.paused = false
        repeat(2000) { w.step(0.05f) { 0.12f } }
        w.animals.forEach { assertTrue(it.x in -0.05f..1.05f); assertTrue(it.y in 0.39f..SanctuaryWorld.MAX_Y + 1e-4f) }
    }

    @Test fun villageLightAndPins() {
        assertEquals(0f, MythicVillageRules.light(0f), 1e-6f)
        assertEquals(1f, MythicVillageRules.light(1.95f), 1e-4f)
        assertEquals(4, MythicVillageRules.PINS.size)
        assertTrue(MythicVillageRules.PINS.all { it.fx in 0f..1f && it.fy in 0f..1f })
        assertEquals("YOUR HOME", MythicVillageRules.eyebrow("bld:home"))
    }

    @Test fun sanctuarySpacingKeepsBoundsAndNoNaN() {
        val w = SanctuaryWorld(6, calm = false)
        repeat(600) { w.step(1f / 60f) { 0.12f } }
        assertTrue(w.animals.all { !it.x.isNaN() && !it.y.isNaN() && it.x in 0.06f..0.94f && it.y in 0.40f..SanctuaryWorld.MAX_Y })
        // A called animal that arrived is not pushed off its spot while it stays.
        val c = SanctuaryWorld(2, calm = false)
        c.call(); repeat(30) { c.step(1f / 60f) { 0.12f } }
        val x = c.animals[0].x; c.animals[1].x = x; c.animals[1].y = c.animals[0].y
        repeat(30) { c.step(1f / 60f) { 0.12f } }
        assertEquals(x, c.animals[0].x, 1e-4f)
    }

    @Test fun libraryMomentArtUsesTheSkinsOwnPicture() {
        val ap = MythicLibraryRules.momentArt(com.hobbies.tracker.data.Moment.CAR, 1).split('|')
        assertEquals("my_car", ap[0]); assertEquals("island_car", ap[1])
        val ar = MythicLibraryRules.momentArt(com.hobbies.tracker.data.Moment.KOBO, 0).split('|')
        assertFalse(ar.any { it.startsWith("my_") }); assertEquals("moment_kobo", ar.last())
    }

    @Test fun twoCardsLeanTheWayTheySit() {
        for (pos in listOf(-1, 1)) assertTrue(MythicCardRules.shift(2, pos) > 0f)
        assertTrue(MythicCardRules.shift(3, -1) < 0f && MythicCardRules.shift(3, 1) > 0f)
    }

    // Owner bug 2026-12-23: switching titles kept the first title's media card and boss figure.
    @Test fun switchingTitlesNeverShowsTheOldTitlesPicture() {
        val cache = mapOf("media_a" to "A", "bossfig_a" to "Ogre")
        var held: Pair<String, String?> = "media_a" to "A"
        assertEquals("A", SkinArtRules.shown(held, "media_a") { cache[it] })
        // Switch to a title with its own (not yet loaded) picture: nothing until it loads, never "A".
        assertEquals(null, SkinArtRules.shown(held, "media_b") { cache[it] })
        held = "media_b" to "B"
        assertEquals("B", SkinArtRules.shown(held, "media_b") { cache[it] })
        // Switch back: the cached picture of that title at once.
        assertEquals("A", SkinArtRules.shown(held, "media_a") { cache[it] })
        // A title without its own boss figure never shows another title's figure (the fallback art shows instead).
        assertEquals(null, SkinArtRules.shown("bossfig_a" to "Ogre", "bossfig_c") { cache[it] })
    }

    // Owner 2026-12-23: Orbit's glints jumped from point to point; they now glide (no jump bigger than one small step).
    @Test fun orbitGlintsGlideBetweenPoints() {
        val o = SkinPlusRules.C_ORBITS.first()
        val pts = SkinPlusRules.orbitPoints(o, true)
        assertEquals(pts.first(), SkinPlusRules.along(pts, 0f))
        assertEquals(pts.last(), SkinPlusRules.along(pts, 1f))
        val seg = pts.zipWithNext { a, b -> kotlin.math.hypot(b.first - a.first, b.second - a.second) }.max()
        var prev = SkinPlusRules.along(pts, 0f)
        for (n in 1..600) {
            val p = SkinPlusRules.along(pts, n / 600f)
            assertTrue(kotlin.math.hypot(p.first - prev.first, p.second - prev.second) <= seg / 5f)
            prev = p
        }
    }

    // Owner 2026-12-23: Hobbies Test shows about a third of every rarity as owned, display only.
    @Test fun testPreviewShowsAThirdOfEachRarityAndKeepsOwnedOnes() {
        val st = com.hobbies.tracker.rpg.RpgState()
        val all = CardShelf.entries(st)
        val shown = CardShelf.preview(all)
        assertEquals(all.map { it.id }, shown.map { it.id })
        for ((r, g) in shown.filter { it.sticker != null }.groupBy { it.rarity }) {
            val n = g.count { it.preview }
            val want = (g.size + 2) / 3
            assertEquals("rarity $r", want, n)
        }
        assertTrue(shown.filter { it.preview }.all { it.count == 1 && !it.locked })
        assertTrue(Rarity.values().count { r -> shown.any { it.preview && it.rarity == r } } >= 3)
        // The real state is untouched (the preview is a copy).
        assertTrue(st.stickers.isEmpty())
    }

    // D861 character cards: text right of the hero (left ~38 %), lighter fade so the scene stays visible.
    @Test fun characterCardsKeepTheFaceAndTheScene() {
        assertTrue(SkinPlusRules.textStart(true) >= 0.39f && SkinPlusRules.textStart(false) == 0.35f)
        assertTrue(SkinPlusRules.FADE_PANO.last().second < SkinPlusRules.FADE.last().second)
        assertTrue(SkinPlusRules.FADE_PANO.filter { it.first <= 0.30f }.all { it.second == 0f })
    }
}

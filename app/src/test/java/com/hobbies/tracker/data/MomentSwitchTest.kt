package com.hobbies.tracker.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * P4-03 (D100–D103): the Kobo switch (off by default), archive / re-enable that keeps every record, the one eligibility
 * rule and the DEF-27 / DEF-29 fixes. Pure rules on deterministic fixtures (fixed clock, UTC).
 */
class MomentSwitchTest {
    private val zone = ZoneOffset.UTC
    private val wed19 = LocalDateTime.of(2026, 12, 2, 19, 0)
    private val wed23 = LocalDateTime.of(2026, 12, 2, 23, 0)
    private fun ms(t: LocalDateTime) = t.toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun book(id: Long, status: Status, q: Int = 0, shelf: String? = null, pct: Int = 40) =
        Item(id, "Book $id", MediaType.EBOOK, Moment.KOBO, status, queueOrder = q, shelf = shelf, percent = pct, note = "n$id", tags = "cozy", rating = null, addedAt = 1000L + id, startedAt = if (status == Status.ACTIVE) 5000L else null)
    private fun manga(id: Long = 1) = Item(id, "Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 10, addedAt = 0)
    private fun deck(id: Long = 2) = Item(id, "RPG", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = 3.0, addedAt = 0)
    private fun show(id: Long = 4) = Item(id, "Show", MediaType.ANIME, Moment.BEDTIME, Status.ACTIVE, episode = 2, seasonEpisodes = "10", addedAt = 0)
    private fun car(id: Long = 6) = Item(id, "Audiobook", MediaType.AUDIOBOOK, Moment.CAR, Status.ACTIVE, chapter = 3, addedAt = 0)

    private val koboLib = listOf(
        book(10, Status.ACTIVE), book(11, Status.UP_NEXT, q = 2), book(12, Status.UP_NEXT, q = 1),
        book(13, Status.ON_HOLD, shelf = Shelf.SOMEDAY), book(14, Status.ON_HOLD, shelf = Shelf.ABANDONED),
        book(15, Status.ON_HOLD, shelf = ""), book(16, Status.FINISHED), book(17, Status.ON_HOLD, shelf = Shelf.CAUGHT_UP),
    )
    private val off = setOf(Moment.KOBO)

    private fun apply(items: List<Item>, changes: List<Item>): List<Item> {
        val byId = changes.associateBy { it.id }
        return items.map { byId[it.id] ?: it }
    }

    // ------------------------------------------------------------------ the switch (D100)

    @Test fun koboIsOffByDefault_andFiveMomentsAreOn() {
        val ui = UiPrefs()
        assertEquals(setOf(Moment.KOBO), ui.offMoments)
        assertFalse(MomentSwitch.isOn(Moment.KOBO, ui))
        assertEquals(5, Moment.entries.count { MomentSwitch.isOn(it, ui) })
        assertTrue(UiPrefs(kobo = true).offMoments.isEmpty())
        // An older save or backup (no field) reads as "off"; the default is never written, so older seals stay equal.
        assertFalse(UiPrefs.decode("{}").kobo)
        assertEquals("{}", UiPrefs.encode(UiPrefs()))
        assertTrue(UiPrefs.decode(UiPrefs.encode(UiPrefs(kobo = true))).kobo)
    }

    @Test fun theSwitchSyncsAsItsOwnField_andAProfileWithoutItLeavesThePhoneAlone() {
        val row = JsonObject(UiPrefs.toSyncFields(UiPrefs(kobo = true)))
        assertEquals(JsonPrimitive(true), row["ui.momentOn.KOBO"])
        assertTrue(UiPrefs.fromSyncFields(row, UiPrefs()).kobo)
        assertEquals(JsonPrimitive(false), JsonObject(UiPrefs.toSyncFields(UiPrefs()))["ui.momentOn.KOBO"])
        // A row from an older phone or the web (other ui fields, no momentOn) never flips the switch.
        val older = JsonObject(UiPrefs.toSyncFields(UiPrefs(accent = "ROSE")) - "ui.momentOn.KOBO")
        assertTrue(UiPrefs.fromSyncFields(older, UiPrefs(kobo = true)).kobo)
        assertFalse(UiPrefs.fromSyncFields(older, UiPrefs(kobo = false)).kobo)
    }

    /**
     * P4-03 final F03-R: a legacy PARTIAL update that carries only the nested "ui" object (test builds 146-152, no "ui."
     * fields, never a Kobo field) can't reset an established choice, either way; its other choices still apply as before.
     * Only a COMPLETE legacy profile means Kobo off (D100, closeout F03).
     */
    @Test fun f03r_aLegacyNestedUiUpdateWithoutTheKoboFieldNeverResetsTheChoice() {
        val nested = JsonObject(mapOf("ui" to UiPrefs.toJson(UiPrefs(accent = "ROSE", density = "LARGE")), "dailyGoal" to JsonPrimitive(2)))
        assertFalse("the legacy nested object has no Kobo field", (nested["ui"] as JsonObject).containsKey("kobo"))
        val keptOn = UiPrefs.fromSyncFields(nested, UiPrefs(kobo = true))
        assertTrue("established ON stays", keptOn.kobo)
        assertEquals("ROSE", keptOn.accent); assertEquals("LARGE", keptOn.density)
        assertFalse("established OFF stays", UiPrefs.fromSyncFields(nested, UiPrefs(kobo = false)).kobo)
        // Applied twice (a retry) or after other partial updates: still the phone's choice.
        assertTrue(UiPrefs.fromSyncFields(nested, UiPrefs.fromSyncFields(nested, UiPrefs(kobo = true))).kobo)
        // A row with neither "ui." fields nor a nested object leaves everything alone.
        assertTrue(UiPrefs.fromSyncFields(JsonObject(mapOf("dailyGoal" to JsonPrimitive(3))), UiPrefs(kobo = true)).kobo)
        // A COMPLETE legacy profile (the whole save replaced) is still Kobo off, nested object or not.
        assertFalse(UiPrefs.fromSyncFields(nested, UiPrefs(kobo = true), complete = true).kobo)
    }

    @Test fun homeShowsFiveMoments_andTheLastOnMomentCanNotBeHidden() {
        val ui = UiPrefs()
        assertEquals(listOf(Moment.CAR, Moment.QUICK, Moment.DECK, Moment.BIG_SCREEN, Moment.BEDTIME), HomeOrder.visible(ui, null))
        var u = ui
        for (m in listOf(Moment.CAR, Moment.QUICK, Moment.DECK, Moment.BIG_SCREEN)) { assertTrue(HomeOrder.canHide(u, m)); u = HomeOrder.setHidden(u, m, true) }
        assertFalse(HomeOrder.canHide(u, Moment.BEDTIME))
        assertEquals(u, HomeOrder.setHidden(u, Moment.BEDTIME, true))
        assertEquals(listOf(Moment.BEDTIME), HomeOrder.visible(u, null))
        // Kobo on again: it is a sixth card, back in its place.
        assertEquals(Moment.entries.toList(), HomeOrder.visible(UiPrefs(kobo = true), null))
    }

    // ------------------------------------------------------------------ archive and re-enable (D101)

    @Test fun switchingOffArchivesOnlyThePickAndUpNext_keepingEverythingElse() {
        val ch = MomentSwitch.reconcile(koboLib, off)
        assertEquals(setOf(10L, 11L, 12L), ch.map { it.id }.toSet())
        val after = apply(koboLib, ch)
        assertEquals(Shelf.ARCHIVED_PICK, after.first { it.id == 10L }.shelf)
        assertEquals(listOf(Shelf.ARCHIVED, Shelf.ARCHIVED), after.filter { it.id in setOf(11L, 12L) }.map { it.shelf })
        assertTrue(after.filter { it.id in 10L..12L }.all { it.status == Status.ON_HOLD && it.place == Place.ARCHIVED && it.setAside })
        // Only status and shelf change: progress, order, notes, tags, dates and ids stay byte for byte.
        for (c in ch) {
            val before = koboLib.first { it.id == c.id }
            assertEquals(before.copy(status = c.status, shelf = c.shelf), c)
        }
        assertEquals(koboLib.filter { it.id !in 10L..12L }, after.filter { it.id !in 10L..12L })
        assertTrue(MomentSwitch.settled(after, off))
        assertTrue(MomentSwitch.reconcile(after, off).isEmpty()) // idempotent: twice = once
    }

    @Test fun switchingOnPutsEverythingBackExactly() {
        val archived = apply(koboLib, MomentSwitch.reconcile(koboLib, off))
        val back = apply(archived, MomentSwitch.reconcile(archived, emptySet()))
        // Same statuses, same queue order, same everything; a cleared shelf is stored as "" so the change syncs.
        assertEquals(koboLib.map { it.copy(shelf = if (it.id in 10L..12L) "" else it.shelf) }, back)
        assertEquals(listOf(12L, 11L), back.filter { it.status == Status.UP_NEXT }.sortedBy { it.queueOrder }.map { it.id })
        assertTrue(MomentSwitch.reconcile(back, emptySet()).isEmpty())
        // Off, on, off, on: always the same two states.
        val again = apply(back, MomentSwitch.reconcile(back, off))
        assertEquals(archived.map { it.status to it.shelf }, again.map { it.status to it.shelf })
    }

    @Test fun theSwitchWins_aPickMadeWhileOffIsArchivedAgain_andAPickMadeMeanwhileIsKept() {
        val archived = apply(koboLib, MomentSwitch.reconcile(koboLib, off))
        // An older web page or a restored old backup makes a Kobo book current while Kobo is off.
        val sneaky = archived.map { if (it.id == 15L) it.copy(status = Status.ACTIVE, shelf = "") else it }
        val fixed = apply(sneaky, MomentSwitch.reconcile(sneaky, off))
        // Closeout F02: the original former pick (10) keeps ARCHIVED_PICK; the newcomer waits at the front of Up next.
        assertEquals(Shelf.ARCHIVED, fixed.first { it.id == 15L }.shelf)
        assertEquals(Shelf.ARCHIVED_PICK, fixed.first { it.id == 10L }.shelf)
        assertTrue(fixed.none { it.moment == Moment.KOBO && (it.status == Status.ACTIVE || it.status == Status.UP_NEXT) })
        // Switching on: the original pick is the pick again, the newcomer is at the front of Up next.
        val on = apply(fixed, MomentSwitch.reconcile(fixed, emptySet()))
        assertEquals(listOf(10L), on.filter { it.status == Status.ACTIVE }.map { it.id })
        assertEquals(15L, on.filter { it.status == Status.UP_NEXT }.minByOrNull { it.queueOrder }!!.id)
        // A Kobo pick that exists meanwhile (Kobo was switched on elsewhere, then a book was picked) stays the pick.
        val withPick = archived + book(20, Status.ACTIVE)
        val on2 = apply(withPick, MomentSwitch.reconcile(withPick, emptySet()))
        assertEquals(listOf(20L), on2.filter { it.status == Status.ACTIVE }.map { it.id })
        assertEquals(10L, on2.filter { it.status == Status.UP_NEXT }.minByOrNull { it.queueOrder }!!.id)
    }

    // ------------------------------------------------------------------ closeout F02 (failing first on 1e809ea)

    @Test fun f02_anOlderClientsLowerIdPickNeverReplacesTheOriginalFormerPick() {
        val archived = apply(koboLib, MomentSwitch.reconcile(koboLib, off))
        // An older client (sees Kobo titles as Paused) makes book 5 the pick; 5 is a LOWER id than the original pick 10.
        val sneaky = archived + book(5, Status.ACTIVE, q = 9).copy(startedAt = 9000L)
        val fixed = apply(sneaky, MomentSwitch.reconcile(sneaky, off))
        assertEquals(listOf(10L), fixed.filter { it.shelf == Shelf.ARCHIVED_PICK }.map { it.id })
        val on = apply(fixed, MomentSwitch.reconcile(fixed, emptySet()))
        assertEquals("the original pick comes back", listOf(10L), on.filter { it.status == Status.ACTIVE }.map { it.id })
        assertEquals("the newcomer first, then the old Up next in its order", listOf(5L, 12L, 11L),
            on.filter { it.status == Status.UP_NEXT }.sortedBy { it.queueOrder }.map { it.id })
        // Deterministic: the same answer whatever order the titles come in.
        assertEquals(on.sortedBy { it.id }, apply(fixed.reversed(), MomentSwitch.reconcile(fixed.reversed(), emptySet())).sortedBy { it.id })
    }

    @Test fun f02_theExistingActivePickExceptionStays() {
        val archived = apply(koboLib, MomentSwitch.reconcile(koboLib, off))
        // Switched on elsewhere and a book picked there before this phone settles: that pick stays, 10 goes first in Up next.
        val withPick = archived + book(5, Status.ACTIVE)
        val on = apply(withPick, MomentSwitch.reconcile(withPick, emptySet()))
        assertEquals(listOf(5L), on.filter { it.status == Status.ACTIVE }.map { it.id })
        assertEquals(listOf(10L, 12L, 11L), on.filter { it.status == Status.UP_NEXT }.sortedBy { it.queueOrder }.map { it.id })
    }

    @Test fun f02_legacySavesWithTwoArchivedPicks_pickTheOnePickedFirst() {
        // Hobbies Test 234-237 could store two ARCHIVED_PICK titles; the one started first is the original.
        val legacy = listOf(book(10, Status.ON_HOLD, shelf = Shelf.ARCHIVED_PICK).copy(startedAt = 1000L),
            book(5, Status.ON_HOLD, shelf = Shelf.ARCHIVED_PICK).copy(startedAt = 9000L), book(11, Status.ON_HOLD, q = 2, shelf = Shelf.ARCHIVED))
        val on = apply(legacy, MomentSwitch.reconcile(legacy, emptySet()))
        assertEquals(listOf(10L), on.filter { it.status == Status.ACTIVE }.map { it.id })
        assertEquals(listOf(5L, 11L), on.filter { it.status == Status.UP_NEXT }.sortedBy { it.queueOrder }.map { it.id })
    }

    @Test fun otherMomentsAreNeverTouched() {
        val lib = listOf(manga(), deck(), show(), car()) + koboLib
        val ch = MomentSwitch.reconcile(lib, off)
        assertTrue(ch.all { it.moment == Moment.KOBO })
        assertTrue(MomentSwitch.reconcile(listOf(manga(), deck(), show(), car()), off).isEmpty())
    }

    @Test fun aLegacySixMomentSaveSettlesWithoutAnyLog() {
        // A save from before P4-03 (Kobo pick + queue, no switch field): the default "off" archives them; reconcile never
        // returns a log, so no XP, quest, loot or surprise can be paid (rewards come only from logs, rule 5).
        val legacy = listOf(manga(), deck(), show(), car(), book(10, Status.ACTIVE), book(11, Status.UP_NEXT, q = 1))
        val ui = UiPrefs.decode("{\"density\":\"LARGE\"}")
        val ch = MomentSwitch.reconcile(legacy, ui.offMoments)
        assertEquals(2, ch.size)
        val settled = apply(legacy, ch)
        // What the quests and the golden day look at (moments with a current pick) no longer holds Kobo.
        assertEquals(setOf(Moment.QUICK, Moment.DECK, Moment.BEDTIME, Moment.CAR), settled.filter { it.status == Status.ACTIVE }.map { it.moment }.toSet())
        // Re-enable: the same book is the pick again, still 40 %.
        val back = apply(settled, MomentSwitch.reconcile(settled, emptySet()))
        assertEquals(40, back.first { it.status == Status.ACTIVE && it.moment == Moment.KOBO }.percent)
    }

    @Test fun addsAndMovesRespectTheSwitch() {
        val ui = UiPrefs()
        assertEquals(Place.SOMEDAY, MomentSwitch.addPlace(Moment.KOBO, ui, Place.NOW))
        assertEquals(Place.SOMEDAY, MomentSwitch.addPlace(Moment.KOBO, ui, Place.UP_NEXT))
        assertEquals(Place.PAUSED, MomentSwitch.addPlace(Moment.KOBO, ui, Place.PAUSED))
        assertEquals(Place.NOW, MomentSwitch.addPlace(Moment.KOBO, UiPrefs(kobo = true), Place.NOW))
        assertEquals(Place.NOW, MomentSwitch.addPlace(Moment.QUICK, ui, Place.NOW))
        assertTrue(MomentSwitch.refuses(Moment.KOBO, ui, Place.NOW))
        assertTrue(MomentSwitch.refuses(Moment.KOBO, ui, Place.UP_NEXT))
        assertFalse(MomentSwitch.refuses(Moment.KOBO, ui, Place.SOMEDAY))
        assertFalse(MomentSwitch.refuses(Moment.KOBO, UiPrefs(kobo = true), Place.NOW))
        // Nobody archives by hand, on or off.
        assertTrue(MomentSwitch.refuses(Moment.QUICK, ui, Place.ARCHIVED))
        assertTrue(PlaceRules.move(listOf(manga()), 1, Place.ARCHIVED, 0).isEmpty())
        // An archived book may still go to Someday, Paused or Abandoned by hand (it leaves the Archived shelf).
        val a = book(30, Status.ON_HOLD, shelf = Shelf.ARCHIVED)
        assertEquals(Shelf.SOMEDAY, PlaceRules.move(listOf(a), 30, Place.SOMEDAY, 0).single().shelf)
    }

    // ------------------------------------------------------------------ one eligibility rule (D102) and DEF-27/29 (D103)

    private val everyday = listOf(manga(), deck(), show(), car(), book(10, Status.ACTIVE))

    @Test fun theEligibleSetLeavesOutCarHiddenSwitchedOffAndSetAside() {
        assertEquals(setOf(Moment.QUICK, Moment.DECK, Moment.BEDTIME), WhatNow.suggestable(everyday, UiPrefs().outMoments))
        assertEquals(setOf(Moment.QUICK, Moment.DECK, Moment.BEDTIME, Moment.KOBO), WhatNow.suggestable(everyday, UiPrefs(kobo = true).outMoments))
        assertEquals(setOf(Moment.DECK, Moment.BEDTIME), WhatNow.suggestable(everyday, UiPrefs(hidden = listOf("QUICK")).outMoments))
        val archived = everyday.map { if (it.moment == Moment.KOBO) it.copy(status = Status.ON_HOLD, shelf = Shelf.ARCHIVED_PICK) else it }
        assertEquals(setOf(Moment.QUICK, Moment.DECK, Moment.BEDTIME), WhatNow.suggestable(archived, emptySet()))
    }

    @Test fun neverSuggestsKoboWhenOff_byDayAtNightSmartOrNot() {
        val out = UiPrefs().outMoments
        for (now in listOf(wed19, wed23)) for (smart in listOf(true, false)) {
            val p = WhatNow.quickPick(everyday, emptyList(), smart, out, 22 * 60 + 30, now, ms(now), zone)
            assertTrue("$now smart=$smart", p != null && p.moment != Moment.KOBO && p.moment != Moment.CAR)
        }
        // At night with Kobo off only Bedtime is calm (D76 night rule kept).
        assertEquals(listOf(Moment.BEDTIME), WhatNow.rank(everyday, emptyList(), WhatNow.Ask(), wed23, ms(wed23), zone, out, 22 * 60 + 30).map { it.moment })
    }

    @Test fun def27_nothingEligibleMeansNothing_neverACarHiddenOrSwitchedOffGuess() {
        // Only the car, a hidden moment and a switched-off moment have picks.
        val items = listOf(car(), deck(), book(10, Status.ACTIVE))
        val out = UiPrefs(hidden = listOf("DECK")).outMoments
        for (smart in listOf(true, false)) for (now in listOf(wed19, wed23)) {
            assertNull("smart=$smart $now", WhatNow.quickPick(items, emptyList(), smart, out, 22 * 60 + 30, now, ms(now), zone))
        }
        assertNull(Suggest.pickOrNull(setOf(Moment.CAR), emptyList(), wed19, ms(wed19)))
        assertNull(Suggest.pickOrNull(emptySet(), emptyList(), wed19, ms(wed19)))
        // No picks at all: nothing (the old clock rule named Bedtime here).
        assertNull(WhatNow.quickPick(emptyList(), emptyList(), false, emptySet(), null, wed23, ms(wed23), zone))
    }

    @Test fun def29_smartOffUsesTheSameEligibleSetAsTheContinueBar() {
        // A hidden moment with a strong habit: before, the sheet (all active moments) could pick it while the bar did not.
        val ui = UiPrefs(hidden = listOf("DECK"), smartWhatNow = false)
        val logs = (1..10).map { LogEntry(0, 2, Moment.DECK, MediaType.GAME, ms(wed19.minusDays(7L * it)), 60, 1.0, "PLUS") }
        val bar = WhatNow.quickPick(everyday, logs, ui.smartWhatNow, ui.outMoments, null, wed19, ms(wed19), zone)!!
        assertTrue(bar.moment != Moment.DECK && bar.moment in WhatNow.suggestable(everyday, ui.outMoments))
        assertEquals(HomeOrder.continueCandidates(ui, everyday.map { it.moment }.toSet()) - Moment.CAR, WhatNow.suggestable(everyday, ui.outMoments))
    }
}

package com.hobbies.tracker.world

import com.hobbies.tracker.data.Moment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P6-06p: the world map is a pure function of saved facts; locked places leak nothing; visiting never pays. */
class RegionsTest {
    private val allButKobo = Moment.entries.toSet() - Moment.KOBO
    private fun open(f: Regions.Facts) = Regions.views(f).filter { it.open }.map { it.id }

    @Test fun startsWithTheVillageOnly() {
        val v = Regions.views(Regions.Facts(allButKobo))
        assertEquals(7, v.size) // 8 places, Kobo switched off
        assertEquals(listOf(Regions.VILLAGE), open(Regions.Facts(allButKobo)))
    }

    @Test fun lockedPlacesShowNoNameBlurbOrNpc() {
        Regions.views(Regions.Facts(allButKobo)).filter { !it.open }.forEach {
            assertNull(it.name); assertNull(it.blurb); assertTrue(it.npcs.isEmpty()); assertEquals(Regions.LOCKED_LABEL, it.label)
        }
    }

    @Test fun aFinishedTitleOpensItsFamilyRegion() {
        val f = Regions.Facts(allButKobo, mapOf(Moment.CAR to 1, Moment.DECK to 0))
        assertEquals(listOf(Regions.VILLAGE, "rgn:road"), open(f))
    }

    @Test fun switchingAMomentOffHidesItsRegionAndOnBringsItBackOpen() {
        val finished = mapOf(Moment.KOBO to 2)
        assertFalse(Regions.views(Regions.Facts(allButKobo, finished)).any { it.id == "rgn:stacks" })
        assertTrue("rgn:stacks" in open(Regions.Facts(Moment.entries.toSet(), finished)))
    }

    @Test fun onlyTheExactValidatedStoryUnlockOpensTheFord() {
        assertFalse("rgn:ford" in open(Regions.Facts(allButKobo, unlocks = setOf("unlock:proof.ford.x", "proof.ford", "gold:ford"))))
        assertTrue("rgn:ford" in open(Regions.Facts(allButKobo, unlocks = setOf("unlock:proof.ford"))))
    }

    @Test fun sameFactsRebuildTheSameWorld() {
        val f = Regions.Facts(allButKobo, mapOf(Moment.CAR to 3, Moment.BEDTIME to 1), setOf("unlock:proof.ford"))
        assertEquals(Regions.views(f), Regions.views(f.copy(finished = LinkedHashMap(f.finished).toMap(), unlocks = f.unlocks.toSet())))
    }

    @Test fun placeIdsAreDerivedUniqueAndPermanent() {
        val ids = Regions.CATALOG.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
        assertTrue(ids.all { Regex("rgn:[a-z]+").matches(it) })
        // Slugs are permanent (a renamed place keeps its slug): changing this list needs a catalog version note.
        assertEquals(listOf("rgn:village", "rgn:road", "rgn:ink", "rgn:stacks", "rgn:keep", "rgn:arcade", "rgn:dusk", "rgn:ford"), ids)
        assertEquals(1, Regions.VERSION)
    }

    @Test fun walkingArrivesExactlyAndOnlyToOpenPlaces() {
        var pos = Pair(0.5f, 0.5f)
        val to = Pair(0.18f, 0.28f)
        repeat(100) { pos = Regions.walk(pos, to, 0.02f) }
        assertEquals(to, pos)
        val step = Regions.walk(Pair(0f, 0f), Pair(1f, 0f), 0.1f)
        assertEquals(0.1f, step.first, 1e-6f)
        val v = Regions.views(Regions.Facts(allButKobo))
        assertNull(Regions.target(v, "rgn:road"))
        assertEquals(Regions.VILLAGE, Regions.target(v, Regions.VILLAGE)?.id)
    }

    @Test fun cardsOnlyForOpenPlacesAndTheirOwnNpcs() {
        val v = Regions.views(Regions.Facts(allButKobo, mapOf(Moment.CAR to 1)))
        assertTrue(Regions.card(v, "rgn:road", "npc.road.carter")!!.isNotBlank())
        assertNull(Regions.card(v, "rgn:ink", "npc.ink.printer")) // locked
        assertNull(Regions.card(v, "rgn:road", "npc.ink.printer")) // not its NPC
        assertNull(Regions.card(v, "rgn:ford", "npc.ford.hermit")) // locked story place
    }

    @Test fun cardTextsAreShortCalmAndRewardFree() {
        val banned = Regex("\\b(xp|gold|coins?|loot|reward|bonus|prize|earn|streak|missed|lazy|should|must|hurry|episode)\\b", RegexOption.IGNORE_CASE)
        Regions.ALL_CARDS.forEach {
            assertTrue(it, it.length <= 140); assertFalse(it, it.contains('\n')); assertFalse(it, banned.containsMatchIn(it))
        }
    }

    @Test fun everyMomentHasExactlyOneRegion() {
        Moment.entries.forEach { m -> assertEquals(m.name, 1, Regions.CATALOG.count { it.family == m }) }
    }

    @Test fun placeNamesAndBlurbsAreCalmAndRewardFree() {
        val banned = Regex("\\b(xp|gold|coins?|loot|reward|bonus|prize|earn|streak|missed|lazy|should|must|hurry)\\b", RegexOption.IGNORE_CASE)
        Regions.CATALOG.flatMap { listOf(it.name, it.blurb) }.forEach { assertFalse(it, banned.containsMatchIn(it)) }
    }

    @Test fun theProofRouteIsHobbiesTestOnly() {
        assertEquals("regions", com.hobbies.tracker.ui.screens.SettingsRoutes.pageKey("regions", isTest = true, workshopOn = false))
        assertNull(com.hobbies.tracker.ui.screens.SettingsRoutes.pageKey("regions", isTest = false, workshopOn = true))
    }

    @Test fun everyDestinationIsAlsoARow() {
        val v = Regions.views(Regions.Facts(Moment.entries.toSet()))
        val rows = Regions.rows(v)
        assertEquals(v.size + 5, rows.size)
        assertTrue(rows.containsAll(listOf("Log", "Timer", "Library", "Hero", "Stats")))
    }

    /** AC7: no reward, money or save code can take a world event: none of it references the world package. */
    @Test fun noRewardOrSavePathReferencesTheWorld() {
        val root = listOf(File("src/main/java/com/hobbies/tracker"), File("app/src/main/java/com/hobbies/tracker")).first { it.isDirectory }
        val guarded = listOf("rpg", "generation", "data", "backup", "sync", "story", "habit", "prayer", "fitness", "cloud", "net", "widget", "pictures", "privatebox")
        guarded.forEach { assertTrue("missing package $it", File(root, it).isDirectory) }
        val hits = guarded.flatMap { d -> File(root, d).walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains("com.hobbies.tracker.world") || it.readText().contains("Regions.") }.map { it.path }.toList() }
        assertEquals(emptyList<String>(), hits)
        // and the world package itself imports nothing from those packages except the Moment enum (P6-05: World.kt
        // imports no app code at all; the rule stays "nothing but Moment", never fewer checks)
        File(root, "world").walkTopDown().filter { it.isFile }.forEach { f ->
            val imports = f.readLines().filter { it.startsWith("import com.hobbies.tracker.") }
            assertTrue(f.path + " " + imports, imports.all { it == "import com.hobbies.tracker.data.Moment" })
            // no fully qualified app references either (only the package line and the Moment import may name the app)
            assertTrue(f.path, f.readLines().filter { !it.startsWith("package ") && !it.startsWith("import ") }.none { "com.hobbies.tracker." in it && "com.hobbies.tracker.data.Moment" !in it })
        }
        // The proof page and its hook (the code that drives taps, walks and cards) reach no reward, money or save code.
        val drivers = listOf(File(root, "ui/screens/RegionsProof.kt"), File(root.path.replace("main", "debug"), "backup/P606pHooks.kt"))
        val forbidden = Regex("com\\.hobbies\\.tracker\\.(rpg|generation|backup\\.(?!P606p)|sync|cloud|pictures|privatebox|data\\.(?!Moment\\b))|\\brepo\\b|rpgStore|Ledger|claim")
        drivers.forEach { f -> assertTrue("missing ${f.path}", f.isFile); assertFalse(f.path, forbidden.containsMatchIn(f.readText())) }
    }

    // ---- P6-06 live (D411) -------------------------------------------------------------------------------------

    @Test fun liveCatalogKeepsEverySlugAndOpensTheFordWithTwoChapters() {
        assertEquals(Regions.CATALOG.map { it.id }, Regions.LIVE.map { it.id })
        val all = Moment.entries.toSet()
        fun ford(ch: Int) = "rgn:ford" in Regions.views(Regions.Facts(all, chapters = ch), Regions.LIVE).filter { it.open }.map { it.id }
        assertFalse(ford(0)); assertFalse(ford(1)); assertTrue(ford(2)); assertTrue(ford(5))
        // a made-up unlock id never opens the live ford
        assertFalse("rgn:ford" in Regions.views(Regions.Facts(all, unlocks = setOf("unlock:proof.ford")), Regions.LIVE).filter { it.open }.map { it.id })
    }

    @Test fun liveFactsComeFromTheSave() {
        fun it(id: Long, m: Moment, s: com.hobbies.tracker.data.Status) =
            com.hobbies.tracker.data.Item(id, "Made-up $id", com.hobbies.tracker.data.MediaType.MANGA, m, s)
        val items = listOf(it(1, Moment.CAR, com.hobbies.tracker.data.Status.FINISHED), it(2, Moment.CAR, com.hobbies.tracker.data.Status.FINISHED),
            it(3, Moment.DECK, com.hobbies.tracker.data.Status.ACTIVE), it(4, Moment.KOBO, com.hobbies.tracker.data.Status.FINISHED))
        val f = com.hobbies.tracker.ui.screens.WorldFacts.regions(items, setOf(Moment.KOBO), -3)
        assertEquals(Moment.entries.toSet() - Moment.KOBO, f.on)
        assertEquals(mapOf(Moment.CAR to 2, Moment.KOBO to 1), f.finished)
        assertEquals(0, f.chapters)
        val open = Regions.views(f, Regions.LIVE).filter { it.open }.map { it.id }
        assertEquals(listOf(Regions.VILLAGE, "rgn:road"), open)
        // Kobo switched off: its region is hidden; switched on again it is open (derived, never stored)
        assertTrue("rgn:stacks" in Regions.views(f.copy(on = Moment.entries.toSet()), Regions.LIVE).filter { it.open }.map { it.id })
    }

    /** D670: a title finished before keeps its region open after a re-read or a delete; an Undo (withdrawn record) does not count. */
    @Test fun liveFactsRememberEarlierFinishes() {
        fun it(id: Long, m: Moment, s: com.hobbies.tracker.data.Status) =
            com.hobbies.tracker.data.Item(id, "Made-up $id", com.hobbies.tracker.data.MediaType.MANGA, m, s)
        fun rec(id: Long, m: Moment, withdrawn: Boolean = false, final: Boolean = false, at: Long = 1_000L * id) = com.hobbies.tracker.rpg.CompletionRecord(
            "r$id-$withdrawn-$at", id, 1, "Made-up $id", com.hobbies.tracker.data.MediaType.MANGA, m, finishedAt = at, withdrawn = withdrawn, final = final)
        val items = listOf(it(1, Moment.CAR, com.hobbies.tracker.data.Status.ACTIVE), // replayed: active again, old run's record final
            it(2, Moment.CAR, com.hobbies.tracker.data.Status.FINISHED),             // finished now and in the history: once
            it(5, Moment.DECK, com.hobbies.tracker.data.Status.ACTIVE))              // finish undone
        val records = listOf(rec(1, Moment.CAR, final = true), rec(2, Moment.CAR), rec(3, Moment.QUICK) /* title deleted */, rec(5, Moment.DECK, withdrawn = true))
        val f = com.hobbies.tracker.ui.screens.WorldFacts.regions(items, emptySet(), 0, records)
        assertEquals(mapOf(Moment.CAR to 2, Moment.QUICK to 1), f.finished)
        // without the history only the title finished now counts (the old P6-06 rule)
        assertEquals(mapOf(Moment.CAR to 1), com.hobbies.tracker.ui.screens.WorldFacts.regions(items, emptySet(), 0).finished)
        // a title moved to another moment counts under its current moment
        val moved = com.hobbies.tracker.ui.screens.WorldFacts.regions(listOf(it(1, Moment.BEDTIME, com.hobbies.tracker.data.Status.ACTIVE)), emptySet(), 0, listOf(rec(1, Moment.CAR)))
        assertEquals(mapOf(Moment.BEDTIME to 1), moved.finished)
        // a deleted title finished under two moments counts once, under its newest record's moment (history is newest first)
        val gone = com.hobbies.tracker.ui.screens.WorldFacts.regions(emptyList(), emptySet(), 0, listOf(rec(7, Moment.DECK, final = true, at = 9_000), rec(7, Moment.CAR, final = true, at = 1_000)))
        assertEquals(mapOf(Moment.DECK to 1), gone.finished)
    }

    /** The live view's driver (the regions half of the village screen and its hook) reaches no reward, money or save write. */
    @Test fun liveRegionsDriverWritesNothing() {
        val root = listOf(File("src/main/java/com/hobbies/tracker"), File("app/src/main/java/com/hobbies/tracker")).first { it.isDirectory }
        val hook = File(root.path.replace("main", "debug"), "backup/P606Hooks.kt").readText()
        listOf("persist(", "write(", "Ledger.", ".pay(", "claim(", "setMode(").forEach { assertFalse(it, it in hook) }
        // the shared walker and the live facts (RegionsProof.kt) reach no reward, money or save code
        val walker = File(root, "ui/screens/RegionsProof.kt").readText()
        assertFalse(Regex("com\\.hobbies\\.tracker\\.(rpg|generation|backup|sync|cloud|pictures|privatebox)|\\brepo\\b|rpgStore|Ledger|claim").containsMatchIn(walker))
    }
}

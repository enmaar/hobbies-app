package com.hobbies.tracker.world

import com.hobbies.tracker.data.Achievements
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.ui.screens.WorldFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P6-05 living world: the catalog, the derived world, the spoiler wall, rows, the widget manifest and the no-reward rule. */
class WorldTest {
    private val base = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val catalog: World.Catalog by lazy { World.parse(File(base, "assets/" + World.CATALOG_ASSET).readText()) }
    private fun facts(tier: Int = 0, ach: Set<String> = emptySet(), kills: Int = 0, story: Int = 0, crew: List<World.Crew> = emptyList()) =
        World.Facts(tier, ach, kills, story, crew)

    // ---- Catalog -----------------------------------------------------------------------------------------------------

    @Test fun theShippedCatalogReadsWithoutProblems() {
        assertEquals(World.VERSION, catalog.version)
        assertEquals(emptyList<String>(), World.problems(catalog))
        assertEquals(1, catalog.places.count { it.look == "home" })
    }

    /** Slugs are permanent: a later catalog may add places but never drops or re-keys one of these (D128, design §3.2). */
    @Test fun placeIdsArePermanent() {
        val pinned = listOf("bld:home", "bld:library", "bld:observatory", "bld:vault", "bld:gallery", "bld:shelves", "rgn:shrine-path",
            "dec:garden", "dec:lantern-1", "dec:lantern-2", "dec:lantern-3", "dec:lantern-4")
        val ids = catalog.places.map { it.id }
        pinned.forEach { assertTrue("$it was removed or renamed", it in ids) }
        assertTrue(ids.all { it.substringBefore(':') in World.KINDS })
    }

    /** The world kinds are not record ids and must never collide with a D128 record kind. */
    @Test fun worldKindsNeverCollideWithRecordKinds() {
        World.KINDS.forEach { assertFalse(it, it in com.hobbies.tracker.data.Ids.KINDS) }
    }

    @Test fun everyAchievementARuleNamesExists() {
        val known = Achievements.all.map { it.id }.toSet()
        catalog.places.mapNotNull { it.rule.ach }.forEach { assertTrue("unknown achievement $it", it in known) }
    }

    @Test fun badCatalogsAreRefused() {
        fun place(id: String, look: String, rule: World.Rule = World.Rule(always = true), opens: String = "home") =
            World.Place(id, "Name", look, rule, opens, strip = World.StripSpot(100f))
        val home = place("bld:home", "home")
        fun bad(vararg p: World.Place) = World.problems(World.Catalog(1, p.toList()))
        assertTrue(bad(home).isEmpty())
        assertTrue(bad().isNotEmpty()) // no home
        assertTrue(bad(home, place("bld:Home2", "house:1")).isNotEmpty()) // not a slug
        assertTrue(bad(home, place("shop:x", "house:1")).isNotEmpty()) // unknown kind
        assertTrue(bad(home, place("bld:x", "gate")).isNotEmpty()) // a gate must be a region
        assertTrue(bad(home, place("rgn:x", "house:1")).isNotEmpty()) // a region must be a gate
        assertTrue(bad(home, place("bld:x", "lantern")).isNotEmpty()) // decorations are dec:
        assertTrue(bad(home, place("bld:x", "house:1", World.Rule(ach = "first", kills = 1))).isNotEmpty()) // two rules
        assertTrue(bad(home, place("bld:x", "house:1", World.Rule())).isNotEmpty()) // no rule
        assertTrue(bad(home, place("bld:x", "house:1", opens = "shop")).isNotEmpty()) // unknown destination
        assertTrue(bad(home, place("bld:home", "house:1")).isNotEmpty()) // duplicate id
        assertTrue(bad(place("bld:home", "home", World.Rule(ach = "first"))).isNotEmpty()) // the home is always there
        assertTrue(runCatching { World.parse("{not json") }.exceptionOrNull() is World.CatalogError)
    }

    @Test fun aNewerCatalogWithExtraFieldsStillReads() {
        val c = World.parse("""{"version":2,"new":1,"places":[{"id":"bld:home","name":"Home","look":"home","rule":{"always":true,"future":3},"opens":"hero","strip":{"x":1080},"extra":"x"}]}""")
        assertEquals(1, c.places.size)
    }

    // ---- Unlock rules (D260 A) and the spoiler wall ----------------------------------------------------------------

    @Test fun aNewHeroHasOnlyTheHomeOpen() {
        val v = World.derive(catalog, facts())
        assertEquals(listOf("bld:home"), v.places.filter { it.open }.map { it.id })
        // locked buildings and the region are silhouettes; locked decorations are not there yet
        assertEquals(6, v.shown.count { !it.open })
        assertTrue(v.shown.none { it.kind == "dec" })
    }

    @Test fun lockedPlacesShowNoNameNoBlurbAndNoEntry() {
        val v = World.derive(catalog, facts())
        v.places.filter { !it.open }.forEach {
            assertNull(it.name); assertNull(it.blurb); assertNull(it.opens)
            assertEquals(World.LOCKED, it.label)
        }
        World.rows(v).filter { it.kind == "Locked" }.forEach { assertEquals(World.LOCKED, it.label); assertNull(it.opens) }
        // no locked place's real name appears anywhere in the rows
        val lockedNames = catalog.places.filter { p -> v.places.any { it.id == p.id && !it.open } }.map { it.name }.toSet() - "Your home"
        World.rows(v).forEach { r -> assertFalse(r.label, r.label in lockedNames) }
    }

    @Test fun placesOpenOnlyFromRealAchievementsBossesAndStory() {
        assertTrue(World.derive(catalog, facts(ach = setOf("finish1"))).places.first { it.id == "bld:library" }.open)
        assertTrue(World.derive(catalog, facts(kills = 1)).places.first { it.id == "bld:vault" }.open)
        assertTrue(World.derive(catalog, facts(story = 1)).places.first { it.id == "rgn:shrine-path" }.open)
        val lanterns = World.derive(catalog, facts(ach = setOf("first"))).shown.filter { it.id.startsWith("dec:lantern") }
        assertEquals(setOf("dec:lantern-1", "dec:lantern-2"), lanterns.map { it.id }.toSet())
        // D260 A: the facts have no gold, visit or walk input at all, so nothing else can open a place
        val inputs = World.Facts::class.java.declaredFields.map { it.name }.filter { !it.startsWith("$") }.toSet()
        assertEquals(setOf("homeTier", "achievements", "kills", "storyUnlocks", "crew"), inputs)
    }

    @Test fun everythingOpenWithEveryFact() {
        val all = Achievements.all.map { it.id }.toSet()
        val v = World.derive(catalog, facts(ach = all, kills = 3, story = 2))
        assertTrue(v.places.all { it.open })
        assertEquals(catalog.places.size, v.shown.size)
    }

    // ---- Derived, so restore / reinstall / offline rebuild the same world (AC3, AC4) ---------------------------------

    @Test fun sameFactsRebuildTheSameWorld() {
        val f = facts(tier = 4, ach = setOf("finish1", "streak3"), kills = 2, story = 1)
        assertEquals(World.derive(catalog, f), World.derive(World.parse(File(base, "assets/" + World.CATALOG_ASSET).readText()), f))
    }

    /** B27-T04: an old save's home tier is the village home after a restore (nothing about it is stored in the world). */
    @Test fun anOldHomeTierIsTheVillageHome() {
        for (tier in 0..9) {
            val v = World.derive(catalog, facts(tier = tier))
            assertEquals(tier, v.homeTier)
            assertTrue("hero/house/house_$tier.webp" in World.manifest(v, "day", still = false).assets)
        }
        assertEquals(9, World.derive(catalog, facts(tier = 42)).homeTier)
    }

    @Test fun worldFactsReadTheSaveOnly() {
        val st = RpgState(home = 6, claimed = setOf("kill:12", "kill:12:r2", "quest:20261201:read", "drop:12:3"))
        assertEquals(2, WorldFacts.kills(st))
        assertEquals(6, WorldFacts.homeTier(st)) // no wardrobe yet: the owned tier
        assertEquals(emptyList<World.Crew>(), WorldFacts.crew(st, emptyList())) // companions not started
        val f = WorldFacts.of(st, emptyList(), setOf("first"), storyChapters = -3)
        assertEquals(0, f.storyUnlocks)
        assertEquals(setOf("first"), f.achievements)
    }

    // ---- Who is here (C06, B40-T03) ---------------------------------------------------------------------------------

    @Test fun everyEntityIsARowAndSearchFindsIt() {
        val crew = (1..120).map { World.Crew("cmp:$it", "Pal $it", "QUAD", 1, 4, it.toLong()) }
        val v = World.derive(catalog, facts(ach = setOf("first", "finish1"), crew = crew + crew.first()))
        val rows = World.rows(v)
        assertEquals(1 + 120 + v.shown.size, rows.size) // a duplicate companion record is listed once
        assertEquals(rows.size, rows.map { it.id }.toSet().size)
        assertEquals(listOf("Pal 117"), World.search(rows, "pal 117").map { it.label })
        assertEquals(rows, World.search(rows, "  "))
        assertTrue(rows.filter { it.kind != "Locked" && it.id != "hero" }.all { it.opens != null && it.opens in World.ROUTES })
    }

    // ---- Widget manifest (I12) --------------------------------------------------------------------------------------

    @Test fun theManifestNamesShippedPicturesOnly() {
        val v = World.derive(catalog, facts(tier = 3, ach = setOf("finish1", "hours10"), crew = listOf(World.Crew("cmp:1", "A", "BIRD", 0, 4, 1L))))
        val m = World.manifest(v, "dusk", still = true)
        assertEquals("dusk", m.sky)
        assertEquals(listOf("cmp:1"), m.crew)
        m.assets.forEach { assertTrue("$it does not ship with the app", File(base, "assets/$it").isFile) }
        assertEquals("night", World.manifest(v, "storm", still = true).sky)
    }

    // ---- AC7: the world never pays, saves or generates ---------------------------------------------------------------

    @Test fun theVillageScreenReadsTheSaveAndWritesNothing() {
        val root = File(base, "java/com/hobbies/tracker")
        val files = listOf(File(root, "ui/screens/WorldScreen.kt"), File(root, "ui/screens/WorldFacts.kt"))
        // read only: the hero state flow, the snapshot, the prefs flow, the visible story; no store writes, rewards,
        // ledger, money, generation, backup or sync code
        val forbidden = Regex("rpgStore\\.(?!state\\b)|\\brepo\\.(?!snapshot\\b|prefs\\.flow\\b)|Ledger|generation\\.|GenGateway|backup\\.|sync\\.|cloud\\.|\\.claim\\(|Story\\.(?!visibleStory\\b)|buyHome|process\\(")
        files.forEach { f -> assertTrue(f.path, f.isFile); val hit = forbidden.find(f.readText()); assertNull("${f.name}: ${hit?.value}", hit) }
        // the hook (debug) changes only the screen's in-memory state and this phone's two cosmetic choices
        val hook = File(root.path.replace("main", "debug"), "backup/P605Hooks.kt")
        val hookForbidden = Regex("rpgStore\\.(?!state\\b)|\\brepo\\.(?!allItemsOnce\\b|prefs\\.get\\b)|Ledger|generation\\.|\\.claim\\(")
        assertNull(hookForbidden.find(hook.readText())?.value)
    }
}

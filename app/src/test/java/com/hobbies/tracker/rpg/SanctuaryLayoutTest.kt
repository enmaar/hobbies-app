package com.hobbies.tracker.rpg

import com.hobbies.tracker.rpg.SanctuaryLayout.Family
import com.hobbies.tracker.rpg.SanctuaryLayout.State
import com.hobbies.tracker.rpg.SanctuaryLayout.Where
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P6-07p: the sanctuary, memorial and expedition-grounds numbers (pure; the drawing is checked on the emulator). */
class SanctuaryLayoutTest {
    private val today = 20_800L

    @Test fun demoIsDeterministicAndHasEveryStateAndFamily() {
        val a = SanctuaryLayout.demo(600, today)
        assertEquals(a, SanctuaryLayout.demo(600, today))
        assertEquals(600, a.size)
        assertEquals(600, a.map { it.id }.toSet().size)
        assertEquals(State.entries.toSet(), a.map { it.state }.toSet())
        assertEquals(Family.entries.toSet(), a.map { it.family }.toSet())
        assertEquals(BodyPlan.entries.toSet(), a.map { it.plan }.toSet())
        assertTrue(a.all { it.id.startsWith("cmp:demo") })
        assertTrue(SanctuaryLayout.demo(0, today).isEmpty())
    }

    @Test fun lifecyclePlacementFollowsP509() {
        for (d in SanctuaryLayout.demo(600, today)) {
            when (d.state) {
                State.FINISHED -> { assertEquals(Where.SANCTUARY, d.where); assertEquals(3, d.form); assertEquals(d.remembered, d.cameBack) }
                State.FALLEN -> { assertEquals(Where.MEMORIAL, d.where); assertTrue(d.remembered); assertEquals(null, d.backAt) }
                State.REVIVED -> {
                    // Came back: with the hero again, and its stone stays (D218: the memorial is permanent).
                    assertEquals(Where.HERO, d.where); assertTrue(d.remembered)
                    assertTrue(d.backAt!! > d.fellAt!!); assertTrue(d.backAt!! <= today)
                }
                else -> { assertEquals(Where.HERO, d.where); assertEquals(d.remembered, d.cameBack); assertTrue(d.form < 3) }
            }
            // The final form only at a true finish (D222).
            assertTrue(d.state == State.FINISHED || d.form < 3)
            assertTrue(d.form in 0..3)
            d.fellAt?.let { assertTrue(it < today) }
        }
    }

    @Test fun searchAndFilters() {
        val all = SanctuaryLayout.demo(300, today)
        assertEquals(all, SanctuaryLayout.filter(all, "  ", null, null))
        val manga = SanctuaryLayout.filter(all, "", Family.MANGA, null)
        assertTrue(manga.isNotEmpty() && manga.all { it.family == Family.MANGA })
        val fallenManga = SanctuaryLayout.filter(all, "", Family.MANGA, State.FALLEN)
        assertTrue(fallenManga.all { it.family == Family.MANGA && it.state == State.FALLEN })
        val one = all[17]
        assertEquals(listOf(one), SanctuaryLayout.filter(all, one.name.uppercase(), null, null))
        assertEquals(all.count { it.state == State.CAUGHT_UP }, SanctuaryLayout.filter(all, "caught up", null, null).count { it.state == State.CAUGHT_UP })
        assertTrue(SanctuaryLayout.filter(all, "no such companion", null, null).isEmpty())
    }

    @Test fun areasFillTheStripInOrder() {
        var last = 0f
        for (f in Family.entries) {
            val x = SanctuaryLayout.areaX(f)
            assertTrue(x > last); last = x
            assertEquals(f, SanctuaryLayout.areaAt(x))
        }
        assertTrue(last < VillageMotion.STRIP_W)
        assertEquals(Family.entries.first(), SanctuaryLayout.areaAt(-50f))
        assertEquals(Family.entries.last(), SanctuaryLayout.areaAt(VillageMotion.STRIP_W + 50f))
        // Slots stay inside the area and in the lanes.
        for (i in 0 until SanctuaryLayout.ON_SCREEN) {
            val (dx, lane) = SanctuaryLayout.slot(i)
            assertTrue(kotlin.math.abs(dx) < SanctuaryLayout.AREA_W / 2 - 40f)
            assertTrue(lane in 0f..1f)
        }
    }

    @Test fun rotationShowsEveryResidentInTurn() {
        assertEquals(0 until 3, SanctuaryLayout.rotation(3, 100f))
        val seen = HashSet<Int>()
        var t = 0f
        while (t < 200f) { SanctuaryLayout.rotation(23, t).forEach { seen.add(it) }; t += SanctuaryLayout.ROTATE_S }
        assertEquals((0 until 23).toSet(), seen)
        assertTrue(SanctuaryLayout.rotation(23, 3f).count() <= SanctuaryLayout.ON_SCREEN)
        assertEquals(0 until SanctuaryLayout.ON_SCREEN, SanctuaryLayout.rotation(23, Float.NaN))
        assertTrue(SanctuaryLayout.rotation(0, 5f).isEmpty())
    }

    @Test fun memorialKeepsEveryFallNewestFirst() {
        val all = SanctuaryLayout.demo(600, today)
        val m = SanctuaryLayout.memorial(all)
        assertEquals(all.count { it.fellAt != null }, m.size)
        // Falls stay after the companion came back, whatever its state now (D218: permanent).
        assertTrue(m.any { it.cameBack && it.state == State.FINISHED })
        assertTrue(m.any { it.cameBack && it.state != State.FINISHED && it.state != State.REVIVED })
        val snap = SanctuaryLayout.Snapshot(all, emptyList())
        assertEquals(m, snap.memorial)
        assertEquals(m.take(SanctuaryLayout.STONES), snap.stones)
        assertEquals(m.indices.toList(), m.map { snap.memorialIndex.getValue(it.id) })
        assertEquals(all.count { it.where == Where.SANCTUARY }, snap.residents.values.sumOf { it.size })
        assertTrue(m.zipWithNext().all { (a, b) -> a.fellAt!! >= b.fellAt!! })
        assertTrue(m.all { it.remembered })
        // The stones in the picture are within the strip; older ones stay in the list.
        assertTrue(SanctuaryLayout.stoneX(SanctuaryLayout.STONES - 1) < VillageMotion.STRIP_W - VillageMotion.EDGE)
        assertTrue(m.size > SanctuaryLayout.STONES)
    }

    @Test fun stoneAtFindsTheNearestStoneOnly() {
        assertEquals(0, SanctuaryLayout.stoneAt(SanctuaryLayout.stoneX(0), 5))
        assertEquals(3, SanctuaryLayout.stoneAt(SanctuaryLayout.stoneX(3) + 20f, 5))
        assertEquals(-1, SanctuaryLayout.stoneAt(SanctuaryLayout.stoneX(4) + SanctuaryLayout.STONE_GAP, 5))
        assertEquals(-1, SanctuaryLayout.stoneAt(100f, 0))
    }

    @Test fun panelTextForFallenAndRevived() {
        val all = SanctuaryLayout.demo(600, today)
        val fallen = all.first { it.state == State.FALLEN }
        val p = SanctuaryLayout.panel(fallen)
        assertEquals(3, p.size)
        assertTrue(p[0].contains(fallen.name) && p[0].contains(fallen.title))
        assertTrue(p[2].startsWith("Resume"))
        val back = all.first { it.state == State.REVIVED }
        assertTrue(SanctuaryLayout.panel(back)[2].contains("came back"))
        assertTrue(SanctuaryLayout.panel(all.first { it.state == State.FINISHED && !it.remembered }).isEmpty())
        assertTrue(SanctuaryLayout.panel(all.first { it.state == State.FINISHED && it.cameBack })[2].contains("came back"))
    }

    @Test fun tripsAreHistoryOfCompanionsWithTheHero() {
        val all = SanctuaryLayout.demo(120, today)
        val trips = SanctuaryLayout.trips(all, 40, today)
        assertEquals(trips, SanctuaryLayout.trips(all, 40, today))
        assertEquals(40, trips.size)
        assertEquals(40, trips.map { it.id }.toSet().size)
        assertTrue(trips.all { it.id.startsWith("exp:demo") && it.companion.where == Where.HERO && it.day <= today })
        assertTrue(trips.zipWithNext().all { (a, b) -> a.day >= b.day })
        assertTrue(SanctuaryLayout.trips(all.filter { it.where != Where.HERO }, 10, today).isEmpty())
    }

    @Test fun walkersGoOutAwayAndBack() {
        var out = false; var away = false; var home = false; var rest = false
        var t = 0f
        while (t < SanctuaryLayout.TRIP_S) {
            val l = SanctuaryLayout.leg(0, t)
            assertTrue(l.x in 0f..VillageMotion.STRIP_W)
            if (l.walking && l.facing > 0) out = true
            if (!l.shown) away = true
            if (l.walking && l.homeward) { home = true; assertTrue(l.facing < 0) }
            if (!l.walking && l.shown) rest = true
            t += 0.25f
        }
        assertTrue(out && away && home && rest)
        // Walkers start at different points of the loop.
        assertTrue((0 until SanctuaryLayout.WALKING).map { SanctuaryLayout.leg(it, 5f).x }.toSet().size > 3)
    }
}

package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class SurprisesTest {
    private val seed = 424242L
    private val start = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val dayOf: (Long) -> LocalDate = { Instant.ofEpochMilli(it - 4 * hour).atZone(ZoneOffset.UTC).toLocalDate() }
    private val all = Moment.entries.toSet()

    /** [n] manga +1 logs, [perDay] per game day. */
    private fun logs(n: Int, perDay: Int = 1, kind: String = "PLUS") = (1..n).map { i ->
        LogEntry(id = i.toLong(), itemId = 7, moment = Moment.QUICK, type = MediaType.MANGA, at = start + ((i - 1) / perDay) * 24 * hour + ((i - 1) % perDay) * 60_000L, minutes = 6, units = 1.0, kind = kind)
    }

    private fun run(l: List<LogEntry>, from: Long = start) =
        Surprises.events(l, from, seed, all, dayOf, tierOf = { 2 }, titleOf = { "Hajime no Ippo" })

    @Test fun sameLogsGiveTheSameSurprises() {
        assertEquals(run(logs(200)), run(logs(200)))
    }

    @Test fun differentHeroesGetDifferentLuck() {
        val other = Surprises.events(logs(200), start, seed + 1, all, dayOf, { 2 }, { "x" }).map { it.id }
        assertNotEquals(run(logs(200)).map { it.id }, other)
    }

    @Test fun nothingBeforeTheFeatureStarted() {
        assertTrue(run(logs(100), from = 0).isEmpty())
        assertTrue(run(logs(100), from = start + 1000L * 24 * hour).isEmpty())
    }

    @Test fun syncsAndFinishesDontCount() {
        assertTrue(run(logs(100, kind = "SYNC")).isEmpty())
        assertTrue(run(logs(100, kind = "FINISH")).isEmpty())
    }

    @Test fun aChestComesAtLeastEveryTwelveLogs() {
        val chests = run(logs(300)).filter { it.kind == "chest" }.map { it.id.substringAfter(':').toLong() }
        var last = 0L
        for (c in chests) { assertTrue("gap ${c - last}", c - last <= Surprises.PITY); last = c }
        assertTrue(300 - last < Surprises.PITY)
    }

    @Test fun atMostThreeSurprisesADayEvenWithThePityChest() {
        // B03a (decision D05): the cap of 3 holds for everything; a guarantee that comes due on a full day waits.
        val ev = run(logs(400, perDay = 40))
        val byDay = ev.groupBy { e -> dayOf(start + ((Surprises.logIdOf(e.id)!! - 1) / 40) * 24 * hour) }
        byDay.values.forEach { day -> assertTrue("${day.map { it.id }}", day.size <= Surprises.DAILY_CAP) }
        // No guarantee is lost: with 40 logs a day there is a chest every day.
        assertTrue(byDay.values.all { day -> day.any { it.kind == "chest" } })
    }

    @Test fun aDeferredGuaranteeIsPaidOnTheNextLogWithRoom() {
        val l = logs(1).single()
        val r = Surprises.Roll(seed, l, null, 2, "x", "d")
        // Full day and due: kept, not paid.
        val full = Surprises.rollOne(r, count = 3, sinceChest = Surprises.PITY - 1, pityOwed = 0)
        assertTrue(full.events.isEmpty()); assertEquals(1, full.pityOwed); assertEquals(0, full.sinceChest)
        // Next day: the first log pays it, marked as a guarantee.
        val next = Surprises.rollOne(r, count = 0, sinceChest = 0, pityOwed = 1)
        val chest = next.events.first()
        assertEquals("chest:${l.id}", chest.id); assertTrue(chest.pity); assertEquals(0, next.pityOwed)
    }

    @Test fun oddsLookRoughlyRight() {
        val ev = run(logs(5000))
        val crits = ev.count { it.kind == "crit" } / 5000.0
        val chests = ev.count { it.kind == "chest" } / 5000.0
        assertTrue("crit $crits", crits in 0.08..0.16)
        assertTrue("chest $chests", chests in 0.08..0.18) // 8% plus the pity chests
    }

    @Test fun goldenDayIsNeverCarOrBedtimeAndStaysPut() {
        repeat(60) { w ->
            val day = LocalDate.of(2026, 1, 5).plusWeeks(w.toLong())
            val g = Surprises.golden(seed, day, all)!!
            assertTrue(g.second in Surprises.goldenMoments)
            assertFalse(g.second == Moment.CAR || g.second == Moment.BEDTIME)
            assertEquals(g, Surprises.golden(seed, day.plusDays(3), all)) // same week, same answer
        }
        assertEquals(null, Surprises.golden(seed, LocalDate.of(2026, 1, 5), setOf(Moment.CAR, Moment.BEDTIME)))
    }

    @Test fun dropSizesAreMostlyNormal() {
        val sizes = (1..2000).map { Surprises.dropMultiplier(seed, "drop:1:$it") }
        assertTrue(sizes.all { it in setOf(1, 2, 5) })
        assertTrue(sizes.count { it == 1 } > 1200)
        assertTrue(sizes.count { it == 5 } in 40..180)
    }

    @Test fun undoTakesTheSurpriseBack() {
        val st = RpgState(
            gold = 500, goldEarned = 900, shards = 4, freezesBought = 1, stickers = mapOf("a" to 1, "b" to 2),
            claimed = setOf("chest:5", "crit:6", "drop:1:1"),
            recentSurprises = mapOf(
                "chest:5" to SurpriseGift(at = start, freezes = 1, sticker = "a"),
                "crit:6" to SurpriseGift(at = start, gold = 30),
            ),
        )
        // Log 5 was undone, log 6 is still there.
        val after = Surprises.revokeUndone(st, setOf(6L), start + 60_000)
        assertEquals(0, after.freezesBought)
        assertFalse("a" in after.stickers)
        assertEquals(500, after.gold)
        assertFalse("chest:5" in after.claimed)
        assertTrue("crit:6" in after.claimed)
        assertTrue("crit:6" in after.recentSurprises)
        // Ten minutes later the surprise is yours to keep and is no longer tracked.
        val later = Surprises.revokeUndone(after, emptySet(), start + Surprises.UNDO_WINDOW_MS + 1)
        assertEquals(500, later.gold)
        assertTrue(later.recentSurprises.isEmpty())
    }
}

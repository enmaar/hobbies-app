package com.hobbies.tracker.museum

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Bal
import com.hobbies.tracker.rpg.CompletionRecord
import com.hobbies.tracker.rpg.Encounter
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.LedgerEntry
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RewardLedger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StableRewards
import com.hobbies.tracker.rpg.TitleRuns
import com.hobbies.tracker.ui.screens.MuseumProof
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** P6-08p: the read-only history index, the derived collections and the proof's gates. */
class MuseumProofTest {
    private val day = 86_400_000L
    private val now = 1_765_800_000_000L

    private fun item(id: Long, status: Status = Status.FINISHED, finishedAt: Long? = now - id * day, rating: Int? = null, type: MediaType = MediaType.MANGA, moment: Moment = Moment.QUICK) =
        Item(id = id, title = "T$id", type = type, moment = moment, status = status, finishedAt = finishedAt, rating = rating)

    @Test fun finishedTitleWithoutTimeIsNotRecordedAndSortsLast() {
        val rows = HistoryIndex.build(listOf(item(1), item(2, finishedAt = null)), emptyList(), null)
        assertEquals(listOf("item:1", "item:2"), rows.map { it.sourceId })
        assertNull(rows.last().at)
        assertTrue(rows.last().detail.contains(HistoryIndex.NOT_RECORDED))
        assertNull(HistoryIndex.dayOf(rows.last(), ZoneId.of("Europe/Brussels")))
    }

    @Test fun unfinishedTitlesAreNoTrophies() {
        val rows = HistoryIndex.build(listOf(item(1, status = Status.UP_NEXT), item(2, status = Status.ACTIVE)), emptyList(), null)
        assertTrue(rows.isEmpty())
    }

    @Test fun realAndRpgRowsStayApartAndCorrectionsLinkTheOriginal() {
        val hero = RpgState(
            heroClass = "MONK",
            stable = StableRewards(
                encounters = mapOf("1" to listOf(
                    Encounter("e1", 1, state = Encounters.WON, wonAt = now - day, cause = Encounters.FINISH),
                    Encounter("e2", 1, state = Encounters.WON, wonAt = now - 2 * day, cause = Encounters.CATCH_UP),
                    Encounter("e3", 1, state = Encounters.ACTIVE),
                )),
                runs = mapOf("1" to TitleRuns(run = 2, records = listOf(
                    CompletionRecord("r1", 1, 1, "T1", MediaType.MANGA, Moment.QUICK, finishedAt = now - 3 * day),
                    CompletionRecord("r2", 1, 2, "T1", MediaType.MANGA, Moment.QUICK, finishedAt = now - day / 2),
                    CompletionRecord("r3", 1, 3, "T1", MediaType.MANGA, Moment.QUICK, finishedAt = now, withdrawn = true),
                ))),
            ),
            ledger = RewardLedger(entries = listOf(
                LedgerEntry(1, "drop:1:s1:1", Ledger.LOOT, now - 5 * day, Bal(gold = 10, earned = 10)),
                LedgerEntry(2, "fix:drop:1:s1:1", Ledger.CORRECTION, now - 4 * day, Bal(gold = -10, earned = -10), link = "drop:1:s1:1"),
            )),
        )
        val log = LogEntry(id = 7, itemId = 1, moment = Moment.QUICK, type = MediaType.MANGA, at = now - 6 * day, minutes = 0, units = 1.0, kind = "PLUS")
        val rows = HistoryIndex.build(listOf(item(1)), listOf(log), hero)
        val kinds = rows.associate { it.sourceId to it.kind }
        assertEquals(HistoryIndex.Kind.BOSS_WIN, kinds["enc:e1"])
        assertEquals(HistoryIndex.Kind.CATCH_UP, kinds["enc:e2"])
        assertFalse("an open fight is no history row", "enc:e3" in kinds)
        assertEquals(HistoryIndex.Kind.REPLAY, kinds["run:r2"])
        assertFalse("run 1 is the item's own finish row", "run:r1" in kinds)
        assertFalse("a withdrawn replay is not shown", "run:r3" in kinds)
        assertEquals(HistoryIndex.Kind.CORRECTION, kinds["ledger:fix:drop:1:s1:1"])
        assertEquals("ledger:drop:1:s1:1", rows.first { it.sourceId == "ledger:fix:drop:1:s1:1" }.link)
        assertTrue(rows.first { it.sourceId == "log:7" }.detail.contains("time ${HistoryIndex.NOT_RECORDED}"))
        assertEquals(setOf("item:1", "run:r2", "log:7"), HistoryIndex.filter(rows, real = true).map { it.sourceId }.toSet())
        assertTrue(HistoryIndex.filter(rows, real = false).none { it.real })
    }

    @Test fun orderDoesNotDependOnInputOrder() {
        val items = (1L..30L).map { item(it, finishedAt = if (it % 4 == 0L) null else now - (it % 5) * day) }
        assertEquals(HistoryIndex.build(items, emptyList(), null), HistoryIndex.build(items.shuffled(java.util.Random(3)), emptyList(), null))
    }

    @Test fun keysetPagesOver5000RowsMissNothingAndRepeatNothing() {
        val w = MuseumDemo.world(rows = 5000, now = now)
        val all = HistoryIndex.build(w.items, w.logs, w.hero)
        assertTrue(all.size > 5000)
        val seen = ArrayList<String>()
        var page = HistoryIndex.page(all, null, 100)
        while (page.isNotEmpty()) {
            seen += page.map { it.sourceId }
            page = HistoryIndex.page(all, HistoryIndex.keyOf(all.first { it.sourceId == seen.last() }), 100)
        }
        assertEquals(all.map { it.sourceId }, seen)
        assertEquals(seen.size, seen.toSet().size)
    }

    @Test fun buildingAndReadingNeverChangesTheHero() {
        val w = MuseumDemo.world(rows = 50, now = now)
        val before = w.hero.copy()
        HistoryIndex.build(w.items, w.logs, w.hero)
        CollectionsPreview.progress(w.items, w.hero)
        assertEquals(before, w.hero)
    }

    @Test fun collectionsAreDerivedWithoutDeadline() {
        val items = (1L..5L).map { item(it, rating = 5) } + item(6, type = MediaType.AUDIOBOOK, moment = Moment.CAR)
        val p = CollectionsPreview.progress(items, null).associateBy { it.set.slug }
        assertEquals(5, p.getValue("manga-shelf").have)
        assertEquals(listOf(1, 3, 5), p.getValue("manga-shelf").crossed)
        assertEquals(10, p.getValue("manga-shelf").next)
        assertFalse(p.getValue("manga-shelf").complete)
        assertEquals(2, p.getValue("every-corner").have)
        assertEquals(5, p.getValue("five-stars").have)
        assertEquals(0, p.getValue("boss-hunter").have)
        // A finish dated long ago counts the same as today's (no season, no cutoff).
        val old = CollectionsPreview.progress(listOf(item(1, finishedAt = 1_000L)), null).first { it.set.slug == "manga-shelf" }
        assertEquals(1, old.have)
    }

    @Test fun everyCornerCompletesWithoutKobo() {
        val items = listOf(Moment.CAR, Moment.QUICK, Moment.DECK, Moment.BIG_SCREEN, Moment.BEDTIME).mapIndexed { i, m -> item(i + 1L, moment = m) }
        assertTrue(CollectionsPreview.progress(items, null).first { it.set.slug == "every-corner" }.complete)
    }

    @Test fun trophyTierIsAProofMappingOfStarsOnly() {
        assertEquals(Rarity.COMMON, MuseumProof.trophyTier(null, false))
        assertEquals(Rarity.LEGENDARY, MuseumProof.trophyTier(5, false))
        assertEquals(Rarity.DEITY, MuseumProof.trophyTier(5, true))
        assertEquals(Rarity.EPIC, MuseumProof.trophyTier(4, true))
    }

    @Test fun routeOnlyInHobbiesTest() {
        assertTrue(MuseumProof.allowedRoute("museum", isTest = true))
        assertFalse(MuseumProof.allowedRoute("museum", isTest = false))
        assertFalse(MuseumProof.allowedRoute("museum/x", isTest = true))
    }
}

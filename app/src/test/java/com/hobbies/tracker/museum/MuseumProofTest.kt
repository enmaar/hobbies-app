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
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.screens.MuseumProof
import com.hobbies.tracker.ui.screens.museumMoves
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
                    Encounter("e4", 1, state = Encounters.WON, wonAt = now, cause = Encounters.CATCH_UP, legacy = true),
                )),
            ),
            ledger = RewardLedger(entries = listOf(
                LedgerEntry(1, "drop:1:s1:1", Ledger.LOOT, now - 5 * day, Bal(gold = 10, earned = 10)),
                LedgerEntry(2, "fix:drop:1:s1:1", Ledger.CORRECTION, now - 4 * day, Bal(gold = -10, earned = -10), link = "drop:1:s1:1"),
                LedgerEntry(3, "shop:home:1", Ledger.SPEND, now - 3 * day, Bal(gold = -50, home = 1)),
            )),
        )
        val log = LogEntry(id = 7, itemId = 1, moment = Moment.QUICK, type = MediaType.MANGA, at = now - 6 * day, minutes = 0, units = 1.0, kind = "PLUS")
        val rows = HistoryIndex.build(listOf(item(1)), listOf(log), hero)
        val kinds = rows.associate { it.sourceId to it.kind }
        assertEquals(HistoryIndex.Kind.BOSS_WIN, kinds["enc:e1"])
        assertEquals(HistoryIndex.Kind.CATCH_UP, kinds["enc:e2"])
        assertFalse("an open fight is no history row", "enc:e3" in kinds)
        assertFalse("a rollout-made fight has no real date and is not shown", "enc:e4" in kinds)
        assertEquals(HistoryIndex.Kind.REWARD, kinds["ledger:1"])
        assertEquals(HistoryIndex.Kind.CORRECTION, kinds["ledger:2"])
        assertEquals(HistoryIndex.Kind.SPEND, kinds["ledger:3"])
        assertEquals("ledger:1", rows.first { it.sourceId == "ledger:2" }.link)
        assertTrue(rows.first { it.sourceId == "log:7" }.detail.contains("time ${HistoryIndex.NOT_RECORDED}"))
        assertEquals(setOf("item:1", "log:7"), HistoryIndex.filter(rows, real = true).map { it.sourceId }.toSet())
        assertTrue(HistoryIndex.filter(rows, real = false).none { it.real })
    }

    /** Review B-F1: the real save states of a replay (Runs.reset and Runs' run-2 record), one row per finish. */
    @Test fun replaysGiveOneRowPerFinishAlsoWhileReplaying() {
        val first = now - 40 * day
        // A title being replayed: Runs.reset made it ACTIVE without a finish time; its run-1 record stays.
        val replaying = item(1, status = Status.ACTIVE, finishedAt = null)
        val runsReplaying = TitleRuns(run = 2, records = listOf(
            CompletionRecord(com.hobbies.tracker.rpg.Runs.recordId(1, first), 1, 1, "T1", MediaType.MANGA, Moment.QUICK, finishedAt = first, rating = 4)))
        val r1 = HistoryIndex.build(listOf(replaying), emptyList(), RpgState(heroClass = "MONK", stable = StableRewards(runs = mapOf("1" to runsReplaying))))
        assertEquals(listOf("run:1:$first" to HistoryIndex.Kind.FINISH), r1.map { it.sourceId to it.kind })
        // Run 2 finished: the item is FINISHED again and its finish has the run-2 record (same id as Runs makes it).
        val second = now - day
        val finishedAgain = item(1, finishedAt = second)
        val runsDone = runsReplaying.copy(records = runsReplaying.records +
            CompletionRecord(com.hobbies.tracker.rpg.Runs.recordId(1, second), 1, 2, "T1", MediaType.MANGA, Moment.QUICK, finishedAt = second, rating = 5))
        val heroDone = RpgState(heroClass = "MONK", stable = StableRewards(runs = mapOf("1" to runsDone)))
        val r2 = HistoryIndex.build(listOf(finishedAgain), emptyList(), heroDone)
        assertEquals(listOf("run:1:$second" to HistoryIndex.Kind.REPLAY, "run:1:$first" to HistoryIndex.Kind.FINISH), r2.map { it.sourceId to it.kind })
        // The title counts once in the trophy room and the collections, also while it is being replayed.
        assertEquals(1, HistoryIndex.finishedTitles(listOf(replaying), RpgState(heroClass = "MONK", stable = StableRewards(runs = mapOf("1" to runsReplaying)))).size)
        val p = CollectionsPreview.progress(listOf(finishedAgain), heroDone).associateBy { it.set.slug }
        assertEquals(1, p.getValue("manga-shelf").have)
        assertEquals(1, p.getValue("second-run").have)
        assertEquals(1, p.getValue("five-stars").have)
        val pr = CollectionsPreview.progress(listOf(replaying), RpgState(heroClass = "MONK", stable = StableRewards(runs = mapOf("1" to runsReplaying)))).associateBy { it.set.slug }
        assertEquals(1, pr.getValue("manga-shelf").have)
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

    @Test fun bossHunterCountsRealWinsAndCardSetsCountOwnedCards() {
        val wins = listOf(
            Encounter("a", 1, state = Encounters.WON, wonAt = now, cause = Encounters.FINISH),
            Encounter("b", 2, state = Encounters.WON, wonAt = now, cause = Encounters.CATCH_UP),
            Encounter("c", 3, state = Encounters.WON, wonAt = now, cause = Encounters.FINISH, legacy = true),
            Encounter("d", 4, state = Encounters.ACTIVE),
        )
        val set = com.hobbies.tracker.rpg.StickerSet.FF9
        val members = com.hobbies.tracker.rpg.Stickers.inSet(set)
        assertTrue(members.size >= 2)
        val hero = RpgState(heroClass = "MONK", stable = StableRewards(encounters = mapOf("x" to wins)),
            stickers = mapOf(members[0].id to 2, members[1].id to 0, "OTHER:thing" to 1))
        val p = CollectionsPreview.progress(emptyList(), hero).associateBy { it.set.slug }
        assertEquals(1, p.getValue("boss-hunter").have)
        assertEquals(1, p.getValue("cards-ff9").have)
        assertEquals(members.size, p.getValue("cards-ff9").need)
        val full = CollectionsPreview.progress(emptyList(), hero.copy(stickers = members.associate { it.id to 1 })).first { it.set.slug == "cards-ff9" }
        assertTrue(full.complete)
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

    /** The motion rule the device check can no longer run for long (software GPU): FULL moves, Motion Off always wins. */
    @Test fun hallMovesOnlyAtFullOrForcedAndNeverAtMotionOff() {
        assertTrue(museumMoves(MotionLevel.FULL, force = false, still = false))
        assertFalse(museumMoves(MotionLevel.CALM, force = false, still = false))
        assertFalse(museumMoves(MotionLevel.OFF, force = false, still = false))
        assertTrue(museumMoves(MotionLevel.CALM, force = true, still = false))
        assertFalse(museumMoves(MotionLevel.OFF, force = true, still = false))
        for (l in MotionLevel.values()) for (f in listOf(true, false)) assertFalse(museumMoves(l, f, still = true))
    }
}

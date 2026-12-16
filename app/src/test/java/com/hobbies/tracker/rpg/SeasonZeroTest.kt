package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.WhatNow
import com.hobbies.tracker.ui.screens.withEpisodesThisSeason
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * D520: a series with season 0 or less (the web edit box and the Claude connector could store one) used to make
 * `take(season - 1)` throw, which stopped every reward round and the hero for ALL titles. It now counts as season 1
 * everywhere (engine, next reward, progress, What now, the Detail editor), and the reward round keeps paying.
 */
class SeasonZeroTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC

    private fun series(season: Int, id: Long = 2, episode: Int = 3, counts: String? = "12,12") =
        Item(id, "Test Series $id", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = season, episode = episode,
            seasonEpisodes = counts, addedAt = t0 - 30 * day)
    private fun manga(id: Long = 1) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 5000, addedAt = t0 - 30 * day)

    @Test fun seasonZeroOrLessCountsAsSeasonOne() {
        for (s in listOf(0, -1, -7, Int.MIN_VALUE)) {
            val bad = series(s); val one = series(1)
            assertEquals(0, bad.seasonsBefore)
            assertEquals("engine parts, season $s", Rpg.parts(one), Rpg.parts(bad))
            val kind = Rpg.parts(one).kind
            assertEquals("progressIn, season $s", Rpg.progressIn(one, kind), Rpg.progressIn(bad, kind))
            assertEquals(Rpg.fraction(one), Rpg.fraction(bad))
            assertEquals(Progress.fraction(one), Progress.fraction(bad))
            assertEquals(WhatNow.almostDone(one.copy(episode = 11, seasonEpisodes = "12"), t0), WhatNow.almostDone(bad.copy(episode = 11, seasonEpisodes = "12"), t0))
            assertEquals(Runs.unitsDone(one), Runs.unitsDone(bad), 0.0)
            assertEquals(Rpg.legacyMinutes(one, 0.0), Rpg.legacyMinutes(bad, 0.0), 0.0)
            // Moving on from a bad season lands on a real one.
            assertEquals(NextReward.advance(one, kind, 10), NextReward.advance(bad, kind, 10))
            assertEquals(2, NextReward.advance(bad, kind, 10).season)
        }
        // Normal seasons are unchanged.
        assertEquals(1, series(2).seasonsBefore)
        assertEquals((12 + 3).toDouble(), Rpg.parts(series(2)).p, 0.0)
        assertEquals(null, Rpg.progressIn(series(5), "ep:12,12"))
    }

    @Test fun detailEditorWritesSeasonOne() {
        val e = withEpisodesThisSeason(series(0, counts = null), 10)
        assertEquals(1, e.season); assertEquals("10", e.seasonEpisodes)
        val e2 = withEpisodesThisSeason(series(-3, counts = "8,9"), 12)
        assertEquals(1, e2.season); assertEquals("12,9", e2.seasonEpisodes)
        val e3 = withEpisodesThisSeason(series(3, counts = "8"), 6)
        assertEquals(3, e3.season); assertEquals("8,0,6", e3.seasonEpisodes)
        // Review L3: a huge season (web/Claude) is left as it is, never a list of a billion zeros.
        val big = series(2_000_000_000, counts = "8")
        assertEquals(big, withEpisodesThisSeason(big, 6))
    }

    /** One active season-0 title no longer stops the reward round: another title's +1 still pays XP. */
    @Test fun rewardRoundKeepsPayingWithASeasonZeroTitle() = runBlocking {
        for (s in listOf(1, 0, -2)) {
            var now = t0
            val db = FakeProgressStore(listOf(manga(), series(s)), emptyList<LogEntry>())
            val ops = ProgressOps(db) { now }
            var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 2000)
            fun date(): LocalDate = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            fun snap() = Snapshot(db.items.values.toList(), db.logs.values.toList(), true, 0, emptySet(), asOf = date()).let { it.copy(savedDays = Rpg.savedDays(it, st, true, now)) }
            fun process(first: Boolean = false): List<RpgEvent> {
                val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
                var x = h.state
                if (ev.isNotEmpty() || h.level != x.lastLevel) x = RewardRound.pay(x, ev, now, first) { _, _ -> null }.state.copy(lastLevel = h.level)
                st = x
                return ev
            }
            process(first = true)
            val before = Rpg.hero(snap(), st, emptySet(), true, now).xp
            now += hour
            assertTrue(ops.plus(1, 300.0) is ProgressOps.Result.Done)
            assertTrue(ops.plus(2, 2.0) is ProgressOps.Result.Done)
            now += hour
            process()
            val h = Rpg.hero(snap(), st, emptySet(), true, now)
            assertTrue("XP grows with a season-$s title active: $before -> ${h.xp}", h.xp > before)
            assertNotNull(NextReward.candidates(h))
        }
    }
}

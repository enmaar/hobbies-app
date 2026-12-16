package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.RewardBarPrefs
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.NextReward.Confidence
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

/**
 * P5-02a (D177, D178): the next reward bar. Synthetic data, fixed clock (UTC). Covers the design's acceptance line 1 and
 * B28-T01/T03: every candidate has a unit, an amount and a confidence; unknown lengths show no number; thresholds are
 * exact (the boss answer is the inverse of the real damage rule, checked against [Rpg.boss] itself); the pin wins; the
 * wording is calm; and the bar grants nothing.
 */
class NextRewardTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC

    private fun hero(items: List<Item>, st: RpgState = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 5 * day, seed = 7L)): Hero {
        val date = Instant.ofEpochMilli(t0).atZone(ZoneId.systemDefault()).toLocalDate()
        val snap = Snapshot(items, emptyList(), true, 0, emptySet(), asOf = date)
        return Rpg.hero(snap, st, emptySet(), true, t0)
    }

    private fun item(id: Long, type: MediaType, moment: Moment, f: (Item) -> Item = { it }) =
        f(Item(id, "Title $id", type, moment, Status.ACTIVE, addedAt = t0 - 10 * day, startedAt = t0 - 10 * day))

    private fun boss(h: Hero, id: Long) = h.candidatesOf("boss:$id")
    private fun Hero.candidatesOf(key: String) = NextReward.candidates(this).firstOrNull { it.key == key }

    /** The boss answer must agree with the real rule: k units give one more drop, k - 1 units don't. */
    private fun assertExactInverse(h: Hero, id: Long) {
        val b = h.bosses.first { it.item.id == id }
        val c = boss(h, id)!!
        val k = c.left!!.toInt()
        val run = h.state.stable.bosses[Runs.key(id, b.run)]
        val kind = Rpg.parts(b.item).kind
        assertTrue("k=$k gives a drop", Rpg.boss(NextReward.advance(b.item, kind, k), null, run).drops > b.drops)
        assertEquals("k-1 gives none", b.drops, Rpg.boss(NextReward.advance(b.item, kind, k - 1), null, run).drops)
    }

    @Test fun mangaWithKnownChaptersIsExactAndMatchesTheRule() {
        val h = hero(listOf(item(1, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 13, totalChapters = 100) }))
        val c = boss(h, 1)!!
        assertEquals(Confidence.EXACT, c.confidence)
        assertEquals(7.0, c.left!!, 0.0) // 13 -> 20 of 100 chapters is the 20 % drop
        assertEquals(NextReward.UNIT_CH, c.unit)
        assertEquals("7 chapters to 20 % loot from Title 1", c.line)
        assertExactInverse(h, 1)
    }

    @Test fun anchoredRunUsesTheRunsOwnDamageRuleNotTheRawFraction() {
        // A run anchored after a length change: at 40 chapters the damage was 0.5, the rest is spread over 40 more.
        val run = BossRun(maxHp = 1000, kind = "ch", den = 120.0, p = 40.0, anchored = true, p0 = 40.0, d0 = 0.5, rest = 40.0)
        val st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 5 * day, seed = 7L)
        val h0 = hero(listOf(item(2, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 40, totalChapters = 100) }), st)
        val h = h0.copy(state = h0.state.copy(stable = h0.state.stable.copy(bosses = mapOf("2" to run))),
            bosses = h0.bosses.map { Rpg.boss(it.item, null, run) })
        val c = boss(h, 2)!!
        assertEquals(Confidence.EXACT, c.confidence)
        // 0.5 -> 0.6 needs 0.1 of the remaining 0.5 over 40 chapters = 8 chapters. The raw fraction (40 of 100 = 40 %)
        // would say 20 chapters to the 60 % mark: the bar must follow the run's anchors, not the title's raw fraction.
        assertExactInverse(h, 2)
        assertEquals(8.0, c.left!!, 0.0)
        assertEquals("60 % loot from Title 2", c.reward)
    }

    @Test fun seriesAcrossSeasonsIsExact() {
        val h = hero(listOf(item(3, MediaType.SERIES, Moment.BEDTIME) { it.copy(season = 1, episode = 9, seasonEpisodes = "10,10") }))
        val c = boss(h, 3)!!
        assertEquals(Confidence.EXACT, c.confidence)
        assertEquals(NextReward.UNIT_EP, c.unit)
        assertEquals(1.0, c.left!!, 0.0) // 9 -> 10 of 20 episodes = 50 %
        assertExactInverse(h, 3)
    }

    @Test fun unknownLengthShowsNoNumber() {
        val h = hero(listOf(item(4, MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 3.0) }))
        val c = boss(h, 4)!!
        assertEquals(Confidence.UNKNOWN, c.confidence)
        assertNull(c.left)
        assertNull(c.shareLeft)
        assertTrue(c.line.endsWith("length not known, so no number"))
        assertFalse(c.line.startsWith("About"))
    }

    @Test fun lookedUpGameLengthIsAboutWithItsSource() {
        val igdb = LengthEstimate(600, 500, 700, "igdb", "HIGH", t0)
        val h = hero(listOf(item(5, MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 1.5, length = igdb) }))
        val c = boss(h, 5)!!
        assertEquals(Confidence.ABOUT, c.confidence)
        assertNull("not used for the default line", c.shareLeft)
        assertTrue(c.line, c.line.startsWith("About ") && c.line.contains("IGDB"))
        assertExactInverse(h, 5)
    }

    @Test fun ownLengthIsExact() {
        val mine = LengthEstimate(600, null, null, LengthEstimate.MANUAL, "", t0)
        val h = hero(listOf(item(6, MediaType.GAME, Moment.BIG_SCREEN) { it.copy(hoursPlayed = 1.0, length = mine) }))
        val c = boss(h, 6)!!
        assertEquals(Confidence.EXACT, c.confidence)
        assertEquals(NextReward.UNIT_MIN, c.unit)
        assertEquals(60.0, c.left!!, 0.0) // 60 of 600 min is 10 %; 120 is the 20 % drop
        assertExactInverse(h, 6)
    }

    @Test fun replaysShowNoNumberAndTheLastDropEndsTheList() {
        val h = hero(listOf(item(7, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 95, totalChapters = 100) }))
        assertNull("after the 90 % drop only the kill is left", boss(h, 7))
        val h2 = hero(listOf(item(8, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 5, totalChapters = 100) }))
        val replay = h2.copy(bosses = h2.bosses.map { it.copy(run = 2) })
        val c = boss(replay, 8)!!
        assertEquals(Confidence.UNKNOWN, c.confidence)
        assertNull(c.left)
        assertTrue(c.line, c.line.endsWith("no reliable number right now"))
    }

    @Test fun aReplayOfATitleWithAnUnknownLengthSaysLengthNotKnown() {
        val h = hero(listOf(item(9, MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 3.0) }))
        val replay = h.copy(bosses = h.bosses.map { it.copy(run = 2) })
        val c = boss(replay, 9)!!
        assertEquals(Confidence.UNKNOWN, c.confidence)
        assertNull(c.left)
        assertFalse(c.unsure)
        assertTrue(c.line, c.line.endsWith("length not known, so no number"))
    }

    @Test fun anAlreadyPaidDropIsNeverTheTarget() {
        // 30/100 was logged (drop 3 paid), then undone to 29: the 30 % drop can't pay again, so the bar aims at 40 %.
        val st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 5 * day, seed = 7L, claimed = setOf("drop:1:1", "drop:1:2", "drop:1:3"))
        val h = hero(listOf(item(1, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 29, totalChapters = 100) }), st)
        val c = boss(h, 1)!!
        assertEquals("40 % loot from Title 1", c.reward)
        assertEquals(11.0, c.left!!, 0.0)
        val b = h.bosses.first { it.item.id == 1L }
        val kind = Rpg.parts(b.item).kind
        assertTrue(Rpg.boss(NextReward.advance(b.item, kind, 11), null, null).drops >= 4)
        assertTrue(Rpg.boss(NextReward.advance(b.item, kind, 10), null, null).drops < 4)
        val all = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 5 * day, seed = 7L, claimed = (1..9).map { "drop:1:$it" }.toSet())
        assertNull("every drop paid: no boss line", boss(hero(listOf(item(1, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 29, totalChapters = 100) }), all), 1))
    }

    @Test fun readOnlyHeroNeverPromisesAPaymentOrTheShopHere() {
        val h0 = hero(emptyList())
        val h = h0.copy(state = h0.state.copy(gold = 500), quests = listOf(Quest("quest:2026-11-30:manga", "Read 3", "📖", 3.0, 3.0)))
        val all = NextReward.candidates(h, readOnly = true)
        assertEquals("Quest: Read 3: reached, paid on the phone that keeps your hero", all.first { it.key == "quest:manga" }.line)
        assertFalse(all.first { it.key == "home" }.line.contains("Shop"))
    }

    @Test fun calmLookIsMutedAndNothingEverMoves() {
        assertEquals(NextReward.Look(muted = true, bold = false, animated = false), NextReward.look(calm = true))
        assertEquals(NextReward.Look(muted = false, bold = true, animated = false), NextReward.look(calm = false))
        assertEquals("1 hobby", NextReward.fmt(1.0, NextReward.UNIT_HOBBIES))
        assertEquals("2 hobbies", NextReward.fmt(2.0, NextReward.UNIT_HOBBIES))
    }

    @Test fun levelIncludesTheCorrectionGapAndArmorStep() {
        val h = hero(emptyList())
        val c = h.candidatesOf("level")!!
        assertEquals((h.xpForNext - h.xpThisLevel).toDouble(), c.left!!, 0.0)
        val gap = h.copy(level = 3, xpThisLevel = 10, xpForNext = 300, xpGap = 120, armorTier = 0)
        val g = gap.candidatesOf("level")!!
        assertEquals(410.0, g.left!!, 0.0)
        assertEquals("410 XP to Level 4 · new armor", g.line)
    }

    @Test fun questDoneButUnpaidIsReachedAndPaidOneIsGone() {
        val h0 = hero(emptyList())
        val q = Quest("quest:2026-11-30:manga", "Read 3 manga chapters", "📖", 3.0, 3.0)
        val open = Quest("quest:2026-11-30:listen", "Listen to 30 minutes", "🎧", 12.0, 30.0)
        val h = h0.copy(quests = listOf(q, open))
        val c = h.candidatesOf("quest:manga")!!
        assertEquals(Confidence.REACHED, c.confidence)
        assertEquals("Quest: Read 3 manga chapters: reached, paid on the next reward round", c.line)
        assertEquals("18 min to Quest: Listen to 30 minutes", h.candidatesOf("quest:listen")!!.line)
        val paid = h.copy(state = h.state.copy(claimed = h.state.claimed + q.id))
        assertNull(paid.candidatesOf("quest:manga"))
        assertEquals(1.0, h.candidatesOf("questall")!!.left!!, 0.0)
    }

    @Test fun raidShowsTimeAndHobbiesLeft() {
        val h0 = hero(emptyList())
        val h = h0.copy(raid = h0.raid.copy(minutes = 300, moments = 2))
        assertEquals("1 h to the weekly raid and 1 more hobby", h.candidatesOf("raid")!!.line)
        val t = h0.copy(raid = h0.raid.copy(minutes = 400, moments = 1))
        assertEquals("2 more hobbies to the weekly raid", t.candidatesOf("raid")!!.line)
        val done = h0.copy(raid = h0.raid.copy(minutes = 400, moments = 3))
        assertEquals(Confidence.REACHED, done.candidatesOf("raid")!!.confidence)
    }

    @Test fun affordableHomeIsAPurchaseNeverTheDefault() {
        val h0 = hero(emptyList())
        val h = h0.copy(state = h0.state.copy(gold = 500))
        val c = h.candidatesOf("home")!!
        assertEquals(Confidence.AFFORD, c.confidence)
        assertTrue(c.line.contains("buy it in the Shop"))
        assertTrue(NextReward.pick(NextReward.candidates(h), null)!!.key != "home")
    }

    @Test fun pinWinsAndAMissingPinFallsBackToTheSmallestExactShare() {
        val h = hero(listOf(item(1, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 19, totalChapters = 100) }))
        val all = NextReward.candidates(h)
        val auto = NextReward.pick(all, null)!!
        assertEquals("1 chapter left to the 20 % drop is the smallest share", "boss:1", auto.key)
        assertEquals("weapon", NextReward.pick(all, "weapon")!!.key)
        assertEquals(auto.key, NextReward.pick(all, "boss:999")!!.key)
        assertNull(NextReward.pick(emptyList(), "level"))
    }

    @Test fun wordingIsCalmAndNumbersAreNeverRoundedCloser() {
        val h0 = hero(listOf(
            item(1, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 19, totalChapters = 100) },
            item(4, MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 3.0) },
        ))
        val h = h0.copy(quests = listOf(Quest("quest:2026-11-30:manga5", "Read 5", "🥊", 4.2, 5.0)))
        val lines = NextReward.candidates(h).map { it.line.lowercase() }
        listOf("almost", "so close", "one more", "!", "hurry", "only").forEach { w -> assertTrue("'$w' in $lines", lines.none { it.contains(w) }) }
        assertEquals("1 chapter", NextReward.fmt(0.8, NextReward.UNIT_CH))
        assertEquals("3 chapters", NextReward.fmt(2.1, NextReward.UNIT_CH))
        assertEquals("2 chapters", NextReward.fmt(2.0000000001, NextReward.UNIT_CH))
        assertEquals("1 h", NextReward.fmt(59.5, NextReward.UNIT_MIN))
        assertEquals("1 h 30 min", NextReward.fmt(90.0, NextReward.UNIT_MIN))
    }

    @Test fun everyCandidateHasAUnitAndAConfidence() {
        val h = hero(listOf(
            item(1, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 3, totalChapters = 50) },
            item(2, MediaType.AUDIOBOOK, Moment.CAR) { it.copy(totalMinutes = 600, minutesLeft = 500) },
            item(3, MediaType.ANIME, Moment.BEDTIME) { it.copy(episode = 2) },
            item(4, MediaType.EBOOK, Moment.KOBO) { it.copy(percent = 7) },
        ))
        val all = NextReward.candidates(h)
        assertTrue(all.size >= 6)
        all.forEach { c ->
            assertNotNull(c.confidence)
            if (c.confidence == Confidence.UNKNOWN) assertNull(c.left) else { assertNotNull(c.left); assertTrue(c.key, c.unit.isNotBlank()) }
        }
        assertEquals(Confidence.EXACT, boss(h, 2)!!.confidence)
        assertEquals(NextReward.UNIT_MIN, boss(h, 2)!!.unit)
        assertExactInverse(h, 2)
        assertEquals(Confidence.UNKNOWN, boss(h, 3)!!.confidence)
        assertEquals(Confidence.EXACT, boss(h, 4)!!.confidence)
        assertEquals(3.0, boss(h, 4)!!.left!!, 0.0) // 7 % -> 10 %
    }

    @Test fun theBarGrantsNothing() {
        val h = hero(listOf(item(1, MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 19, totalChapters = 100) }))
        val before = h.state
        val events = Rpg.events(h, Snapshot(emptyList(), emptyList(), true, 0, emptySet()))
        repeat(3) { NextReward.candidates(h); NextReward.pick(NextReward.candidates(h), "level") }
        assertEquals(before, h.state)
        assertEquals(events, Rpg.events(h, Snapshot(emptyList(), emptyList(), true, 0, emptySet())))
    }

    @Test fun displayChoicesDefaultOffAndStayOnThisPhone() {
        val d = RewardBarPrefs()
        assertFalse("Home switch off by default (D178)", d.onHome)
        assertNull(d.pinned)
        assertEquals("{}", RewardBarPrefs.encode(d))
        assertEquals(d, RewardBarPrefs.decode("not json"))
        assertEquals(d, RewardBarPrefs.decode(null))
        val p = RewardBarPrefs(onHome = true, pin = "raid")
        assertEquals(p, RewardBarPrefs.decode(RewardBarPrefs.encode(p)))
        assertEquals(p, RewardBarPrefs.decode("""{"onHome":true,"pin":"raid","later":1}"""))
    }
}

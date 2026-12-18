package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/**
 * B03b: one day rule across the hero, streak, freezes, quests, surprises, pity, weeks, time zones, clock changes, late
 * logs and undo/redo. Every test runs the same pure code the phone runs (Rpg.hero, RewardRound, Stable, Snapshot) at
 * fixed, injected moments and zones: no test needs the device clock or waiting until 04:00.
 * Numbers in the test names follow the B03b prompt, section 14.
 */
class DayRuleTest {
    private val bxl = ZoneId.of("Europe/Brussels")
    private var oldZone: TimeZone? = null
    // Calendar statistics (Snapshot.dayOf) use the phone's zone: Brussels, like the owner's phone.
    @Before fun zone() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val min = 60_000L
    private val hour = 60 * min
    private fun at(local: String, zone: ZoneId = bxl) = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
    private fun d(s: String) = LocalDate.parse(s)

    /** A phone in memory, with its own clock and time zone. */
    inner class Phone(items: List<Item>, var st: RpgState, var now: Long, var zone: ZoneId = bxl, var freezeOn: Boolean = false) {
        val items = items.toMutableList()
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L
        val paid = mutableListOf<RpgEvent>()

        /** What Repository.snapshot gives the screens: the hero's clock and saved days, "today" as the hero's game day. */
        fun snap(): Snapshot {
            val base = Snapshot(items.toList(), logs.toList(), freezeOn, 0, emptySet())
            val (clock, saved) = Rpg.streakInputs(base, st, freezeOn, now, zone)
            return base.copy(dayClock = clock, savedDays = saved, asOf = clock.gameDay(now))
        }
        fun hero() = Rpg.hero(snap(), st, emptySet(), freezeOn, now, zone)
        fun process(firstTime: Boolean = false): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), freezeOn, now, zone)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            st = s; paid += ev
            return ev
        }
        fun item(id: Long) = items.first { it.id == id }
        fun set(i: Item) { items.replaceAll { if (it.id == i.id) i else it } }
        fun plus(id: Long, kind: String = "PLUS", minutes: Int? = null, logAt: Long = now, process: Boolean = true): Long {
            val i = item(id)
            set(when (i.type) { MediaType.GAME -> i.copy(hoursPlayed = i.hoursPlayed + 1); else -> i.copy(chapter = i.chapter + 1, episode = i.episode + 1) })
            val lid = nextLog++
            logs += LogEntry(lid, id, i.moment, i.type, logAt, minutes ?: (if (i.type == MediaType.GAME) 60 else 6), 1.0, kind)
            if (process) process()
            return lid
        }
        fun undo(before: Item, logId: Long) { set(before); logs.removeAll { it.id == logId }; process() }
        fun buyFreeze() { process(); st = RewardRound.buyFreeze(st, now)!! }
        fun reload() { st = Json { ignoreUnknownKeys = true; encodeDefaults = true }.let { j -> j.decodeFromString(RpgState.serializer(), j.encodeToString(RpgState.serializer(), st)) } }
        fun at(local: String) { now = this@DayRuleTest.at(local, zone) }
        fun count(day: String) = st.stable.surpriseDays[day]?.count ?: 0
    }

    private fun manga(id: Long = 1, moment: Moment = Moment.QUICK) = Item(id, "Test Manga $id", MediaType.MANGA, moment, Status.ACTIVE, totalChapters = 900, addedAt = at("2026-11-01T12:00"))
    private fun game(id: Long = 2) = Item(id, "Test Game $id", MediaType.GAME, Moment.DECK, Status.ACTIVE, addedAt = at("2026-11-01T12:00"))

    /** A hero made (and so migrated and switched to the day rule) at [start]. */
    private fun phone(start: String = "2026-11-20T12:00", items: List<Item> = listOf(manga(), game()), freezeOn: Boolean = false): Phone {
        val t = at(start)
        return Phone(items, RpgState(heroClass = "MONK", name = "Test", startedAt = t, seed = 4242L, gold = 3000), t, freezeOn = freezeOn).also { it.process(firstTime = true) }
    }

    /** The hero exactly as the B03a build left it: migrated (stable v1), without the B03b fields. */
    private fun asB03a(st: RpgState) = st.copy(stable = st.stable.copy(dayRule = 0, dayRuleAt = 0, zones = emptyList(),
        surpriseDays = st.stable.surpriseDays.mapValues { it.value.copy(times = emptyMap()) }))

    // ------------------------------------------------------------------ 1-5 boundaries

    @Test fun n01_n04_aLogAt2359_0000_0359_0400() {
        val p = phone()
        p.at("2026-12-01T23:59"); p.plus(1)
        assertTrue("23:59 saves the 1st", p.hero().dayDone)
        p.at("2026-12-02T00:00"); val h0 = p.hero()
        assertTrue("00:00 is still the 1st: still saved", h0.dayDone)
        p.plus(1)
        p.at("2026-12-02T03:59"); p.plus(1)
        assertEquals(3, p.snap().today.size)
        assertEquals("all three count for the game day of the 1st", setOf(d("2026-12-01")), p.logs.map { p.hero().clock.gameDay(it.at) }.toSet())
        p.at("2026-12-02T04:00")
        val h4 = p.hero()
        assertFalse("04:00: a new game day, not saved yet", h4.dayDone)
        assertTrue(p.snap().today.isEmpty())
        assertEquals("the streak waits for today (until 04:00 tomorrow)", p.snap().currentStreak, h4.streak)
        p.plus(1)
        assertTrue(p.hero().dayDone)
        assertTrue(p.hero().quests.all { it.id.startsWith("quest:2026-12-02:") })
    }

    @Test fun n05_calendarHistoryAndGameDaysStayDistinct() {
        val p = phone()
        p.at("2026-12-02T00:30"); p.plus(1)
        val s = p.snap()
        assertEquals("calendar: the 2nd (heatmap, recap)", 6, s.minutesOn(d("2026-12-02")))
        assertEquals(0, s.minutesOn(d("2026-12-01")))
        assertTrue("game: the 1st (streak, goal)", d("2026-12-01") in s.activeDays)
        assertFalse(d("2026-12-02") in s.activeDays)
        assertEquals(at("2026-12-02T00:30"), p.logs.single().at)
    }

    // ------------------------------------------------------------------ 6, 7, 28, 30 migration and progression

    @Test fun n06_n30_aHeroFromTheB03aBuildKeepsEverythingAndIsPaidNothingNew() {
        val p = phone("2026-11-10T12:00", freezeOn = true)
        // Ten days of play, some of it after midnight, a bought freeze, a missed day.
        for (day in 11..29) {
            if (day == 22) continue
            p.at("2026-11-${day}T20:00"); p.plus(1); p.plus(2)
            p.at("2026-11-${day + 1}T01:30".replace("-11-30T", "-11-30T")); p.plus(1)
            if (day == 15) p.buyFreeze()
        }
        p.at("2026-11-30T10:00"); p.process()
        // This is what the B03a build (Hobbies Test 110) would have on disk.
        val b03a = asB03a(p.st)
        val before = p.hero().copy()
        val q = Phone(p.items, b03a, p.now, freezeOn = p.freezeOn)
        q.logs += p.logs; q.nextLog = p.nextLog
        val ev = q.process()
        assertTrue("switching to the day rule pays nothing: $ev", ev.isEmpty())
        val h = q.hero()
        assertEquals(before.xp, h.xp); assertEquals(before.level, h.level); assertEquals(before.hp, h.hp)
        assertEquals(before.missedDays, h.missedDays); assertEquals(before.freezesLeft, h.freezesLeft)
        assertEquals(before.weaponTier, h.weaponTier); assertEquals(before.armorTier, h.armorTier)
        val a = p.st; val b = q.st
        assertEquals(a.gold, b.gold); assertEquals(a.shards, b.shards); assertEquals(a.home, b.home); assertEquals(a.stickers, b.stickers)
        assertEquals(a.claimed, b.claimed); assertEquals(a.stable.tokens, b.stable.tokens); assertEquals(a.stable.xp, b.stable.xp)
        assertEquals(a.stable.quests, b.stable.quests); assertEquals(a.stable.tiers, b.stable.tiers); assertEquals(a.stable.golden, b.stable.golden)
        assertEquals(a.stable.migration, b.stable.migration); assertEquals(a.stable.pityOwed, b.stable.pityOwed); assertEquals(a.stable.sinceChest, b.stable.sinceChest)
        assertEquals(Stable.DAY_RULE, b.stable.dayRule); assertEquals(q.now, b.stable.dayRuleAt)
        assertEquals(listOf(com.hobbies.tracker.data.ZoneMark(0, "Europe/Brussels")), b.stable.zones)
        // n28: restarting and processing again, before and after 04:00, never pays an old reward again.
        repeat(3) { q.reload(); q.process() }
        q.at("2026-12-01T03:59"); q.process(); q.at("2026-12-01T04:00"); q.process()
        val ids = q.paid.map { it.id }
        assertEquals("no reward paid twice: $ids", ids.size, ids.toSet().size)
        assertTrue(ids.none { it in a.claimed })
    }

    @Test fun n07_theVisibleStreakEarnedBeforeTheUpdateNeverShrinksButStillEnds() {
        // Made by the B03a build: the 3rd was only "active" through a 01:30 episode (calendar day 3, game day 2).
        val p = phone("2026-11-01T12:00")
        for (day in 1..5) {
            if (day == 3) { p.at("2026-11-03T01:30"); p.plus(1, process = false) } else { p.at("2026-11-0${day}T20:00"); p.plus(1, process = false) }
        }
        p.at("2026-11-05T22:00")
        val b03a = asB03a(p.st)
        // The old (calendar) streak was 5. Pure game days alone would say 2 (the 3rd has no game-day activity).
        val plain = Snapshot(p.items, p.logs, false, 0, emptySet(), asOf = d("2026-11-05"))
        assertEquals(5, plain.legacyCalendarStreak)
        assertEquals(2, plain.currentStreak)
        // Switch-over now: the earned 5 stays, on every surface.
        val q = Phone(p.items, b03a, p.now); q.logs += p.logs; q.nextLog = p.nextLog; q.process()
        assertEquals(5, q.snap().currentStreak)
        assertEquals(5, q.hero().streak)
        assertTrue(q.snap().bestStreak >= 5)
        // It is a real streak, not a frozen number: a missed game day after the switch-over ends it.
        q.at("2026-11-06T20:00"); q.plus(1)
        assertEquals(6, q.snap().currentStreak)
        q.at("2026-11-08T12:00")
        assertEquals("the 7th was missed", 0, q.snap().currentStreak)
        assertTrue("the best streak stays", q.snap().bestStreak >= 6)
        // From the switch-over on, only game days count: a 01:30 log on the 9th is the 8th's.
        q.at("2026-11-09T01:30"); q.plus(1)
        q.at("2026-11-09T12:00")
        assertTrue(d("2026-11-08") in q.snap().activeDays); assertFalse(d("2026-11-09") in q.snap().activeDays)
    }

    // ------------------------------------------------------------------ 8-10 freezes and streaks

    @Test fun n08_aFreezeBoughtJustBeforeOrJustAfter0400() {
        // Before: bought at 03:59, the current game day (the 2nd) is still open, so the freeze can protect it.
        val a = phone()
        a.at("2026-12-01T20:00"); a.plus(1)
        a.at("2026-12-03T03:59"); a.buyFreeze()
        a.at("2026-12-03T12:00"); a.plus(1)
        val ha = a.hero()
        assertTrue("the 2nd is protected", ha.missedDays.none { it == d("2026-12-02") })
        assertEquals(0, ha.freezesLeft)
        assertEquals("the streak runs through the 2nd", 3, a.snap().currentStreak)
        // After: bought at 04:00 the 2nd had already ended unprotected: the freeze waits for a later day.
        val b = phone()
        b.at("2026-12-01T20:00"); b.plus(1)
        b.at("2026-12-03T04:00"); b.buyFreeze()
        b.at("2026-12-03T12:00"); b.plus(1)
        val hb = b.hero()
        assertTrue(d("2026-12-02") in hb.missedDays)
        assertEquals(1, hb.freezesLeft)
        assertEquals(1, b.snap().currentStreak)
        // The wording says exactly this.
        assertTrue(Stable.FREEZE_READY.contains("from today on") && Stable.FREEZE_READY.contains("04:00"))
    }

    @Test fun n09_n10_everySurfaceCountsTheSameStreakAndAFreezeIsSpentOnce() {
        val p = phone(freezeOn = true)
        for (day in listOf(1, 2, 3)) { p.at("2026-12-0${day}T23:30"); p.plus(1) }
        p.at("2026-12-04T10:00"); p.buyFreeze(); p.buyFreeze()
        // The 4th: only a 02:00 log on the 5th, which is the 4th's game day. The 5th and 6th: nothing. The 7th: back.
        p.at("2026-12-05T02:00"); p.plus(1)
        p.at("2026-12-07T21:00"); p.plus(1)
        val rounds = listOf("2026-12-07T21:05", "2026-12-08T03:59", "2026-12-08T04:00", "2026-12-08T00:00")
        var used: Set<String>? = null
        for (r in rounds) {
            p.at(r); p.process(); p.reload(); p.process()
            val h = p.hero(); val s = p.snap()
            assertEquals("Hero and Home/Stats/widgets/online snapshot agree at $r", s.currentStreak, h.streak)
            assertTrue(s.bestStreak >= s.currentStreak)
            val walk = Stable.walk(h.clock.gameDay(p.st.startedAt), h.clock.gameDay(p.now), p.logs.map { h.clock.gameDay(it.at) }.toSet(),
                emptySet(), true, p.st.stable.tokens, 1.0, h.clock::gameDay, h.clock::weekId)
            val u = walk.usedTokens.values.toSet()
            if (used == null) used = u else assertEquals("the same freeze, never a second one ($r)", used, u)
            assertEquals("the saved days on screen are the hero's ($r)", walk.covered, s.savedDays)
        }
        assertEquals("one freeze for the 6th (the 5th took the free weekly one)", 1, used!!.size)
        assertEquals(1, p.hero().freezesLeft)
        assertEquals(7, p.snap().currentStreak)
    }

    // ------------------------------------------------------------------ 11-14 quests, cap, pity

    @Test fun n11_dailyQuestsChangeExactlyOnceAt0400() {
        val p = phone()
        p.at("2026-12-01T20:00"); p.process()
        val keysBefore = p.st.stable.quests.keys.toSet()
        p.at("2026-12-02T00:00"); p.process(); p.at("2026-12-02T03:59"); p.process()
        assertEquals("midnight opens no new quest day", keysBefore, p.st.stable.quests.keys.toSet())
        assertTrue(p.hero().quests.all { it.id.startsWith("quest:2026-12-01:") })
        p.at("2026-12-02T04:00"); p.process()
        val added = p.st.stable.quests.keys - keysBefore
        assertEquals(setOf("2026-12-02"), added)
        val set2 = p.st.stable.quests["2026-12-02"]
        for (t in listOf("2026-12-02T04:30", "2026-12-02T23:59", "2026-12-03T03:59")) { p.at(t); p.process(); p.reload() }
        assertEquals("fixed once, the same all game day", set2, p.st.stable.quests["2026-12-02"])
        assertTrue(p.hero().quests.all { it.id.startsWith("quest:2026-12-02:") })
        // A log at 02:00 works on the 2nd's quests, not the 3rd's.
        p.at("2026-12-03T02:00"); p.plus(1)
        assertNotNull(set2)
        val c = p.hero().clock
        val night = listOf(p.logs.last())
        val keys = listOf("manga", "hour")
        assertTrue("the 2nd's quests move", Rpg.questsFor(d("2026-12-02"), night, keys, dayOf = c::gameDay).all { it.progress > 0 })
        assertTrue("the 3rd's quests don't", Rpg.questsFor(d("2026-12-03"), night, keys, dayOf = c::gameDay).all { it.progress == 0.0 })
    }

    /** Logs +1s of [id] one minute apart until [day] has given [target] surprises (or [max] tries). */
    private fun fillDay(p: Phone, id: Long, day: String, target: Int = Surprises.DAILY_CAP, max: Int = 300) {
        var n = 0
        while (p.count(day) < target && n++ < max) { p.now += min; p.plus(id) }
        assertEquals("filled $day", target, p.count(day))
    }

    @Test fun n12_n13_theSurpriseCapDoesNotResetAtMidnightAndResetsOnceAt0400() {
        val p = phone()
        p.at("2026-12-01T19:00")
        fillDay(p, 1, "2026-12-01")
        // After midnight: still the 1st's game day, the cap holds.
        p.at("2026-12-02T00:05")
        val from = p.paid.size
        repeat(60) { p.now += min; p.plus(1) }
        assertTrue("no surprise between 00:00 and 04:00 on a full day", p.paid.drop(from).none { Surprises.isSurprise(it.id) && it.pity.not() })
        assertEquals(Surprises.DAILY_CAP, p.count("2026-12-01"))
        assertEquals(0, p.count("2026-12-02"))
        // 04:00: a fresh game day with room again, once.
        p.at("2026-12-02T04:00")
        fillDay(p, 1, "2026-12-02", target = 1)
        assertEquals(Surprises.DAILY_CAP, p.count("2026-12-01"))
        assertTrue(p.count("2026-12-02") in 1..Surprises.DAILY_CAP)
        // Many rounds later the same day: never above the cap.
        repeat(80) { p.now += min; p.plus(2) }
        assertTrue(p.count("2026-12-02") <= Surprises.DAILY_CAP)
    }

    @Test fun n14_anOwedGuaranteeWaitsForTheResetAndIsPaidOnce() {
        val p = phone()
        p.at("2026-12-01T19:00")
        fillDay(p, 1, "2026-12-01")
        p.at("2026-12-02T03:30")
        p.st = p.st.copy(stable = p.st.stable.copy(pityOwed = 1))
        val from = p.paid.size
        p.plus(1)
        assertTrue("no room before 04:00", p.paid.drop(from).none { it.kind == "chest" })
        assertEquals(1, p.st.stable.pityOwed)
        p.at("2026-12-02T04:05")
        val from2 = p.paid.size
        val lid = p.plus(1)
        val chest = p.paid.drop(from2).single { it.kind == "chest" }
        assertTrue(chest.pity); assertEquals("chest:$lid", chest.id); assertEquals("2026-12-02", chest.day)
        assertEquals(0, p.st.stable.pityOwed)
        repeat(3) { p.reload(); p.process() }
        assertEquals(1, p.paid.count { it.id == chest.id })
    }

    // ------------------------------------------------------------------ 15-16 undo/redo across 04:00

    @Test fun n15_undoBefore0400AndRedoAfterItReusesTheFirstRoll() {
        val p = phone()
        var withSurprise = 0
        for (k in 1..40) {
            val day = d("2026-11-21").plusDays(k.toLong())
            p.now = at("${day}T03:56")
            val before = p.item(1)
            val from = p.paid.size
            val lid = p.plus(1)
            val first = p.paid.drop(from).filter { Surprises.isSurprise(it.id) }.associate { it.id to it.gold }
            if (first.isNotEmpty()) withSurprise++
            val goldAfterFirst = p.st.gold
            val prevKey = Stable.dayKey(day.minusDays(1))
            val prevCount = p.count(prevKey)
            p.now = at("${day}T03:58"); p.undo(before, lid)
            p.now = at("${day}T04:02")
            val from2 = p.paid.size
            val again = p.plus(1)
            val redo = p.paid.drop(from2).filter { Surprises.isSurprise(it.id) }
            assertTrue("no fresh roll after 04:00: $redo", redo.none { it.id.endsWith(":$again") })
            redo.forEach { e -> val g = first[e.id]; assertTrue("${e.id} comes from the first roll (or an owed guarantee)", g != null || (e.kind == "chest" && e.pity)); if (g != null) assertTrue(e.gold <= g) }
            assertEquals("gold back where the first +1 left it", goldAfterFirst, p.st.gold + 0)
            val rec = p.st.stable.surpriseDays[prevKey]!!
            assertEquals("the redo is booked on the first log's game day", lid, rec.replays[again])
            assertEquals(prevCount, p.count(prevKey))
            assertTrue(p.st.stable.surpriseDays[Stable.dayKey(day)]?.seen.orEmpty().none { it == again })
            assertTrue(p.count(prevKey) <= Surprises.DAILY_CAP)
            // Genuine new activity later the same morning gets its own roll.
            p.now = at("${day}T09:00")
            val fresh = p.plus(1)
            assertTrue(p.st.stable.surpriseDays[Stable.dayKey(day)]!!.let { fresh in it.seen && fresh !in it.replays.keys })
        }
        assertTrue("the scenario included surprises ($withSurprise)", withSurprise > 0)
    }

    @Test fun n15_aStaleUndoDoesNotTakeTheRollOfLaterActivity() {
        val p = phone()
        p.at("2026-12-01T03:40")
        val before = p.item(1)
        val lid = p.plus(1)
        p.at("2026-12-01T03:42"); p.undo(before, lid)
        // More than an hour later: this is new activity, with its own roll.
        p.at("2026-12-01T05:00")
        val again = p.plus(1)
        val rec = p.st.stable.surpriseDays["2026-12-01"]!!
        assertTrue(again in rec.seen); assertFalse(again in rec.replays.keys)
        assertTrue(p.st.stable.surpriseDays["2026-11-30"]!!.replays.isEmpty())
        // A clock that went backwards can't make a redo match either.
        p.at("2026-12-01T03:41")
        val back = p.plus(2)
        assertTrue(p.st.stable.surpriseDays.values.none { back in it.replays.keys })
    }

    @Test fun n16_changedGoldenDayOrBossInputsBetweenUndoAndRedoAcross0400AreNeverBetter() {
        val p = phone()
        repeat(40) { k ->
            val day = d("2026-11-21").plusDays(k.toLong())
            p.set(p.item(1).copy(moment = Moment.QUICK, totalChapters = 900))
            p.now = at("${day}T03:55")
            val before = p.item(1)
            val from = p.paid.size
            val lid = p.plus(1)
            val first = p.paid.drop(from).filter { Surprises.isSurprise(it.id) }.associate { it.id to it.gold }
            p.now = at("${day}T03:57"); p.undo(before, lid)
            // After the reset the title is on the new day's golden moment, its boss is much tougher and a gold perk is learned.
            p.now = at("${day}T04:01")
            p.st = p.st.copy(perks = p.st.perks + ("TREASURE" to 3),
                stable = p.st.stable.copy(golden = p.st.stable.golden + (Stable.weekKey(day) to "${Stable.dayKey(day)}|DECK")))
            p.set(p.item(1).copy(moment = Moment.DECK, totalChapters = 9000))
            val from2 = p.paid.size
            p.plus(1)
            val redo = p.paid.drop(from2).filter { Surprises.isSurprise(it.id) }
            for (e in redo) {
                val g = first[e.id]
                assertTrue("${e.id}: only the first roll's surprises (or an owed guarantee): $redo vs $first", g != null || (e.kind == "chest" && e.pity))
                if (g != null) assertTrue("${e.id} never pays more (${e.gold} > $g)", e.gold <= g)
            }
            assertTrue(redo.size <= first.size + 1)
            p.st = p.st.copy(perks = p.st.perks - "TREASURE")
        }
    }

    // ------------------------------------------------------------------ 17 weeks

    @Test fun n17_theRaidAndTheFreeWeeklyFreezeUseRpgWeeks() {
        val p = phone("2026-11-20T12:00", freezeOn = true)
        // Sunday 6 Dec 23:00 and Monday 7 Dec 02:00 both belong to the week of 30 Nov; Monday 04:30 starts a new week.
        p.at("2026-12-06T23:00"); p.plus(2)
        p.at("2026-12-07T02:00"); p.plus(2)
        p.at("2026-12-07T04:30"); p.plus(2)
        val c = p.hero().clock
        assertEquals(120, Rpg.raid(d("2026-12-06"), p.logs, c::gameDay).minutes)
        assertEquals(60, Rpg.raid(d("2026-12-07"), p.logs, c::gameDay).minutes)
        assertEquals("raid:2026-12-07", Rpg.raid(d("2026-12-07"), p.logs, c::gameDay).id)
        // New Year week (ISO 2026-W53, 28 Dec to 3 Jan): one free weekly freeze for the whole week after B03b.
        val days = (0..6L).map { d("2026-12-28").plusDays(it) }.filter { it != d("2026-12-29") && it != d("2027-01-02") }.toSet() + d("2026-12-27")
        val now = d("2027-01-04")
        val newRule = Stable.walk(d("2026-12-27"), now, days, emptySet(), true, emptyList(), 1.0, c::gameDay, c::weekId)
        assertEquals("one of the two missed days is free, the other is missed", 1, newRule.missed.size)
        val oldRule = Stable.walk(d("2026-12-27"), now, days, emptySet(), true, emptyList(), 1.0, c::gameDay)
        assertEquals("the old numbering split the week and gave two", 0, oldRule.missed.size)
    }

    // ------------------------------------------------------------------ 18-22 DST, travel, clock changes

    @Test fun n18_n19_daylightSavingDaysCountTheRightGameDay() {
        val p = phone("2026-03-20T12:00", items = listOf(manga()))
        p.at("2026-03-28T20:00"); p.plus(1)
        // Spring: 04:30 on the 29th is the 29th (the old rule said the 28th).
        p.at("2026-03-29T04:30"); p.plus(1)
        assertTrue(p.hero().dayDone)
        assertTrue(p.hero().quests.all { it.id.startsWith("quest:2026-03-29:") })
        assertEquals(2, p.snap().currentStreak)
        // Autumn: 03:30 on 25 Oct (after the clocks go back) is still the 24th; 04:00 starts the 25th.
        val q = phone("2026-10-20T12:00", items = listOf(manga()))
        q.at("2026-10-24T20:00"); q.plus(1)
        q.now = at("2026-10-25T02:30") + hour; q.plus(1) // the second 02:30
        q.at("2026-10-25T03:30"); q.plus(1)
        assertEquals(setOf(d("2026-10-24")), q.logs.map { q.hero().clock.gameDay(it.at) }.toSet())
        q.at("2026-10-25T03:59"); assertTrue(q.hero().dayDone)
        q.at("2026-10-25T04:00"); assertFalse(q.hero().dayDone)
    }

    @Test fun n20_travellingNeverMovesASettledDay() {
        val p = phone("2026-11-25T12:00")
        p.at("2026-11-30T20:00"); p.plus(1)
        p.at("2026-12-01T23:30"); p.plus(1) // Brussels: the 1st; in Tokyo this moment is 07:30 on the 2nd
        p.at("2026-12-02T09:00"); p.process()
        val before = p.hero()
        val questsBefore = p.st.stable.quests; val seenBefore = p.st.stable.surpriseDays
        val sinceBefore = p.st.stable.sinceChest
        // Fly to Tokyo: the phone's zone changes.
        p.zone = ZoneId.of("Asia/Tokyo")
        val ev = p.process()
        assertTrue("travelling pays nothing: $ev", ev.isEmpty())
        val marks = p.st.stable.zones
        assertEquals("Asia/Tokyo", marks.last().zone); assertEquals(p.now, marks.last().from)
        val h = p.hero()
        assertEquals(d("2026-12-01"), h.clock.gameDay(at("2026-12-01T23:30")))
        assertEquals(before.missedDays, h.missedDays); assertEquals(before.hp, h.hp); assertEquals(before.streak, h.streak)
        assertEquals(questsBefore.filterKeys { it <= "2026-12-01" }, p.st.stable.quests.filterKeys { it <= "2026-12-01" })
        assertEquals("no log rolled twice", seenBefore.values.flatMap { it.seen }.toSet(), p.st.stable.surpriseDays.values.flatMap { it.seen }.toSet())
        assertEquals(sinceBefore, p.st.stable.sinceChest)
        // Activity in Tokyo uses Tokyo days: 01:00 there belongs to the day before (Tokyo time).
        p.now = at("2026-12-04T01:00", ZoneId.of("Asia/Tokyo")); p.plus(1)
        assertEquals(d("2026-12-03"), p.hero().clock.gameDay(p.now))
        // Home again: earlier days stay where they were.
        p.zone = bxl; p.now = at("2026-12-06T12:00"); p.process()
        assertEquals(3, p.st.stable.zones.size)
        assertEquals(d("2026-12-03"), p.hero().clock.gameDay(at("2026-12-04T01:00", ZoneId.of("Asia/Tokyo"))))
        assertEquals(d("2026-12-01"), p.hero().clock.gameDay(at("2026-12-01T23:30")))
        val ids = p.paid.map { it.id }; assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun n21_aClockMovingBackwardsAcrossTheResetChangesNothingSettled() {
        val p = phone()
        p.at("2026-12-02T19:00"); fillDay(p, 1, "2026-12-02")
        p.at("2026-12-03T05:00"); p.plus(2)
        val quests = p.st.stable.quests
        // The clock is set back to 23:00 the evening before (a manual change).
        p.at("2026-12-02T23:00")
        val ev = p.process()
        assertTrue(ev.isEmpty())
        assertEquals("the day's cap is remembered", Surprises.DAILY_CAP, p.count("2026-12-02"))
        assertEquals(quests, p.st.stable.quests)
        val from = p.paid.size
        p.plus(1) // made while the clock is behind: it belongs to the 2nd, whose cap is full
        assertTrue(p.paid.drop(from).none { Surprises.isSurprise(it.id) && !it.pity })
        // Back to the right time: nothing is paid twice, nothing reopens.
        p.at("2026-12-03T05:10"); p.process()
        val ids = p.paid.map { it.id }; assertEquals(ids.size, ids.toSet().size)
        assertEquals(Surprises.DAILY_CAP, p.count("2026-12-02"))
    }

    @Test fun n22_aClockMovingForwardSeveralDaysAndBackCostsNothingForGood() {
        val p = phone("2026-12-01T12:00")
        p.at("2026-12-01T20:00"); p.plus(1); p.buyFreeze()
        val tokens = p.st.stable.tokens
        val gold = p.st.gold
        // Clock set 5 days ahead: the days in between look missed (a freeze covers one), nothing is paid twice.
        p.at("2026-12-06T20:00"); p.process()
        val ahead = p.hero()
        assertEquals("the 2nd to the 5th: missed or covered by the freeze", 4, ahead.missedDays.size + (1 - ahead.freezesLeft))
        // Back to the real time: the "missed" days and the used freeze are gone again (the day walk is worked out, never stored).
        p.at("2026-12-02T10:00"); p.process()
        val h = p.hero()
        assertTrue(h.missedDays.isEmpty())
        assertEquals(1, h.freezesLeft)
        assertEquals(tokens, p.st.stable.tokens)
        assertTrue("no penalty in gold", p.st.gold >= gold)
        val ids = p.paid.map { it.id }; assertEquals(ids.size, ids.toSet().size)
    }

    // ------------------------------------------------------------------ 23-25 sessions, late logs, returning

    @Test fun n23_aSessionAcross0400CountsOnceByItsEndTime() {
        val p = phone()
        p.at("2026-12-02T04:20")
        // A 60-minute timer started at 03:20 is one log at its end (Repository.logTime): the 2nd, never split.
        val lid = p.plus(2, kind = "TIMER", minutes = 60)
        val c = p.hero().clock
        assertEquals(d("2026-12-02"), c.gameDay(p.logs.single().at))
        assertTrue(p.hero().dayDone)
        assertTrue(p.st.stable.surpriseDays.values.count { lid in it.seen } == 1)
        assertEquals(60, Rpg.raid(d("2026-12-02"), p.logs, c::gameDay).minutes)
        // One across midnight (ended 00:30) belongs to the evening's game day.
        p.at("2026-12-03T00:30"); p.plus(2, kind = "TIMER", minutes = 90)
        assertEquals(d("2026-12-02"), c.gameDay(p.logs.last().at))
        assertEquals(1, p.snap().today.map { c.gameDay(it.at) }.toSet().size)
    }

    @Test fun n24_lateAndOfflineLogsCountForTheirOwnDayNotToday() {
        val p = phone()
        p.at("2026-12-01T19:00"); fillDay(p, 1, "2026-12-01")
        // The next day a web/Claude/offline log of 22:00 yesterday arrives.
        p.at("2026-12-02T10:00")
        val from = p.paid.size
        p.plus(2, logAt = at("2026-12-01T22:00"))
        assertTrue("yesterday's cap applies to it", p.paid.drop(from).none { Surprises.isSurprise(it.id) && !it.pity })
        assertFalse("it doesn't save today", p.hero().dayDone)
        assertEquals(Surprises.DAILY_CAP, p.count("2026-12-01"))
        // A late log of a day with room is rolled once, on its own day; reprocessing never rolls it again.
        p.at("2026-12-03T10:00")
        val late = p.plus(2, logAt = at("2026-12-02T23:30"))
        assertTrue(late in p.st.stable.surpriseDays["2026-12-02"]!!.seen)
        repeat(3) { p.process(); p.reload() }
        val ids = p.paid.map { it.id }; assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun n25_returningAfterSeveralDaysCountsEachMissedDayOnce() {
        val p = phone("2026-12-01T12:00")
        p.at("2026-12-01T20:00"); p.plus(1)
        p.at("2026-12-06T10:00")
        p.process(); p.process(); p.reload(); p.process()
        val h = p.hero()
        assertEquals((2..5).map { d("2026-12-0$it") }, h.missedDays)
        assertEquals(0, p.snap().currentStreak)
        p.plus(1)
        assertEquals(1, p.snap().currentStreak); assertEquals(1, p.hero().streak)
        assertTrue(p.hero().dayDone)
    }

    // ------------------------------------------------------------------ 27 restore across the reset

    @Test fun n27_aBackupAt0359RestoredAfter0400KeepsTheDayAssignmentsAndPaysNothingTwice() {
        val p = phone()
        p.at("2026-12-01T23:00"); p.plus(1); p.plus(2)
        p.at("2026-12-02T03:59"); p.plus(1)
        p.zone = ZoneId.of("Europe/London"); p.process(); p.zone = bxl; p.process()
        val saved = p.st
        val data = com.hobbies.tracker.backup.BackupFormat.make(p.items, p.logs, saved, com.hobbies.tracker.backup.PortableSettings(), true, "test", p.now)
        assertEquals("B04b raised the format to 6 (operations), the B17 closeout to 7 (F06), B18 to 8 (shelf, favourite), B20 to 9 (length), B21 to 10 (runs), B22 to 11 (tags), P4-03 to 12 (kobo), P4-07 to 13 (ledger), P4-12a to 14 (pictures), P4-14b to 15 (marks), P5-01 to 16 (story), P5-02b to 17 (saved quests, goals), P5-03a to 18 (first wins, combos), P5-03b to 19 (reward vault), P5-04a to 20 (hero identity), P5-05a to 21 (wardrobe), P5-06a to 22 (encounters), P5-08a to 23 (companions), P5-11 to 24 (cards), P5-14b to 26 (card packs; 25 = paid picture import), P6-01a turn 2 to 27 (story version 2), P6-04a to 28 (story version 3, memories), P6-09 to 29 (collections), media cards A to 30 (cards.media), media cards C2 to 31 (card backs), P6-11b to 32 (ascension marks), P7-08 to 33 (import marks); the day-rule fields are unchanged", 33, data.version)
        val text = com.hobbies.tracker.backup.BackupFormat.encode(data)
        val back = com.hobbies.tracker.backup.BackupFormat.decodeHero(com.hobbies.tracker.backup.BackupFormat.decode(text).rpg!!)
        assertEquals("exact: switch-over, zones, roll times", saved, back)
        assertEquals(3, back.stable.zones.size)
        assertTrue(back.stable.surpriseDays.values.any { it.times.isNotEmpty() })
        // Restored at 04:05: the night's logs stay on the 1st, nothing is paid again, the 2nd opens once.
        val q = Phone(p.items, back, at("2026-12-02T04:05")); q.logs += p.logs; q.nextLog = p.nextLog
        val ev = q.process()
        assertTrue("only new-day items may appear, never old ones: $ev", ev.none { it.id in saved.claimed })
        assertEquals(setOf(d("2026-12-01")), q.logs.map { q.hero().clock.gameDay(it.at) }.toSet())
        assertFalse(q.hero().dayDone)
        // Restoring an older (v4, B03a) file: the hero switches to the day rule once, from the restore on.
        val q4 = Phone(p.items, asB03a(saved), at("2026-12-02T04:05")); q4.logs += p.logs; q4.nextLog = p.nextLog
        val ev4 = q4.process()
        assertTrue(ev4.none { it.id in saved.claimed })
        assertEquals(q4.now, q4.st.stable.dayRuleAt)
        q4.process(); assertEquals(q4.now, q4.st.stable.dayRuleAt)
    }

    @Test fun n28_aHeroWithoutClassOrNotMigratedYetUsesThePlainRule() {
        val st = RpgState()
        val (clock, saved) = Rpg.streakInputs(Snapshot(emptyList(), emptyList()), st, true, at("2026-12-02T03:00"), bxl)
        assertEquals(0L, clock.since); assertTrue(saved.isEmpty())
        assertEquals(d("2026-12-01"), clock.gameDay(at("2026-12-02T03:00")))
        assertNotNull(Stable.clockOf(st, bxl))
        assertEquals(st, Stable.adoptDayRules(st, 1L, bxl))
    }

    // ------------------------------------------------------------------ closeout checks (ChatGPT review of B03b)

    @Test fun x01_theSwitchToRpgWeeksGivesNoExtraFreeFreezeInTheNewYearWeek() {
        // ISO week 2026-W53 runs Mon 28 Dec 2026 to Sun 3 Jan 2027. The old numbering split it: 202653 (Dec) and 202753 (Jan).
        val p = phone("2026-12-20T12:00", freezeOn = true)
        for (day in 20..31) { p.at("2026-12-${day}T20:00"); p.plus(1) }
        // 1 Jan missed: the free weekly freeze covers it (old numbering, week 202753), before the switch-over.
        p.at("2027-01-02T12:00"); p.process()
        val q = Phone(p.items, asB03a(p.st), p.now, freezeOn = true); q.logs += p.logs; q.nextLog = p.nextLog
        q.process() // the switch-over happens now, in the middle of that week
        assertEquals(d("2027-01-02"), q.hero().clock.ruleDay)
        q.at("2027-01-02T20:00"); q.plus(1)
        // 3 Jan missed, after the switch-over, same RPG week: no second free freeze.
        q.at("2027-01-04T12:00"); q.process()
        val h = q.hero()
        assertFalse("1 Jan keeps its settled freeze", d("2027-01-01") in h.missedDays)
        assertTrue("3 Jan: the week's free freeze is already used", d("2027-01-03") in h.missedDays)
        // Without the guard the mixed numbering would have given a second one (shows the check is real).
        val c = h.clock
        val unguarded = Stable.walk(c.gameDay(q.st.startedAt), c.gameDay(q.now), q.logs.map { c.gameDay(it.at) }.toSet(), emptySet(), true,
            q.st.stable.tokens, 1.0, c::gameDay, c::weekId)
        assertTrue(d("2027-01-03") in unguarded.covered)
        // Pre-switch days are exactly what the B03a build had settled.
        val legacy = Stable.walk(c.gameDay(q.st.startedAt), d("2027-01-02"), q.logs.map { c.gameDay(it.at) }.toSet(), emptySet(), true,
            q.st.stable.tokens, 1.0, c::gameDay)
        assertEquals(legacy.covered, h.clock.let { _ -> q.snap().savedDays.filter { it.isBefore(d("2027-01-02")) }.toSet() })
        // The next RPG week (from Mon 4 Jan 04:00) has its own free freeze again.
        q.at("2027-01-04T20:00"); q.plus(1)
        q.at("2027-01-06T20:00"); q.plus(1)
        q.at("2027-01-07T12:00")
        assertFalse("5 Jan, new week: covered", d("2027-01-05") in q.hero().missedDays)
    }

    @Test fun x02_repeatedZoneChangesAndClockJumpsNeverReopenSettledDays() {
        val p = phone("2026-12-01T12:00", freezeOn = true)
        p.at("2026-12-01T20:00"); p.plus(1); p.buyFreeze()
        p.at("2026-12-02T23:30"); p.plus(1); p.plus(2)
        p.at("2026-12-04T21:00"); p.plus(1) // the 3rd missed: free freeze
        p.at("2026-12-06T21:00"); p.plus(1) // the 5th missed: the bought freeze
        p.at("2026-12-07T10:00"); p.process()
        val settledTo = d("2026-12-06")
        fun settled() = p.hero().let { h ->
            listOf(p.logs.associate { it.id to h.clock.gameDay(it.at) }, h.missedDays.filter { it.isBefore(settledTo) }, h.freezesLeft,
                p.st.stable.quests.filterKeys { it < "2026-12-07" }, p.st.stable.surpriseDays.filterKeys { it < "2026-12-07" }.mapValues { it.value.count to it.value.seen })
        }
        val before = settled(); val tokens = p.st.stable.tokens; val claimed = p.st.claimed
        val steps = listOf("Asia/Tokyo" to "2026-12-07T11:00", "America/New_York" to "2026-12-07T12:00", "Europe/Brussels" to "2026-12-05T09:00",
            "Asia/Tokyo" to "2026-12-03T22:00", "Europe/Brussels" to "2026-12-07T13:00", "America/New_York" to "2026-12-02T01:00", "Europe/Brussels" to "2026-12-07T14:00")
        for ((z, t) in steps) {
            p.zone = ZoneId.of(z); p.now = at(t); p.process(); p.reload(); p.process()
            if (p.now >= at("2026-12-07T10:00")) assertEquals("nothing settled moves ($z, $t)", before, settled())
            assertEquals(tokens, p.st.stable.tokens)
            val ids = p.paid.map { it.id }; assertEquals("nothing paid twice ($z, $t)", ids.size, ids.toSet().size)
            assertTrue(p.st.claimed.containsAll(claimed))
        }
        // Zone marks only grow, in time order, never before the first switch-over moment.
        val marks = p.st.stable.zones
        assertEquals(marks.sortedBy { it.from }, marks)
        assertEquals(before, settled())
        assertEquals(0, p.hero().freezesLeft)
    }

    @Test fun x03_theSwitchOverAtMidnight0359Or0400KeepsAnAfterMidnightStreak() {
        for (switchAt in listOf("2026-11-06T00:30", "2026-11-06T03:59", "2026-11-06T04:00", "2026-11-06T04:30")) {
            val p = phone("2026-11-01T12:00")
            for (day in 1..5) {
                if (day == 3) { p.at("2026-11-03T01:30"); p.plus(1, process = false) } else { p.at("2026-11-0${day}T20:00"); p.plus(1, process = false) }
            }
            // An episode after midnight, just before the update arrives: calendar day 6, game day 5.
            p.at("2026-11-06T00:10"); p.plus(1, process = false)
            p.at(switchAt)
            val old = Snapshot(p.items, p.logs, false, 0, emptySet(), asOf = DayRules.calendarDay(p.now, bxl)).legacyCalendarStreak
            assertEquals(6, old)
            val q = Phone(p.items, asB03a(p.st), p.now); q.logs += p.logs; q.nextLog = p.nextLog; q.process()
            // Before 04:00 it is still game day 5, so the 6th is not shown yet (5); from 04:00 the 6th counts without new
            // activity (6), exactly as the old app counted the episode. Nothing is lost, only shown once the day starts.
            val beforeReset = q.hero().clock.gameDay(q.now) == d("2026-11-05")
            assertEquals("at $switchAt", if (beforeReset) 5 else old, q.snap().currentStreak)
            assertEquals(q.snap().currentStreak, q.hero().streak)
            q.at("2026-11-06T04:00"); assertEquals("from 04:00 ($switchAt)", old, q.snap().currentStreak)
            // The night's episode keeps the 6th alive, as the old app counted it; nothing on the 6th or 7th ends it.
            q.at("2026-11-07T12:00"); assertEquals("$switchAt", 6, q.snap().currentStreak)
            q.at("2026-11-08T12:00"); assertEquals("$switchAt", 0, q.snap().currentStreak)
            // Nothing was paid by the switch-over.
            val ids = q.paid.map { it.id }; assertTrue(ids.none { it in p.st.claimed })
        }
    }

    @Test fun x04_aSaveWithoutAHeroKeepsItsStreakAtTheSwitchOver() {
        val logs = mutableListOf<LogEntry>()
        val items = listOf(manga())
        var id = 1L
        for (day in 1..5) {
            val t = if (day == 3) at("2026-11-03T01:30") else at("2026-11-0${day}T20:00")
            logs += LogEntry(id++, 1, Moment.QUICK, MediaType.MANGA, t, 6, 1.0, "PLUS")
        }
        val since = at("2026-11-05T22:00")
        val plain = Snapshot(items, logs, false, 0, emptySet(), asOf = d("2026-11-05"))
        assertEquals("game days alone would shrink it", 2, plain.currentStreak)
        val kept = plain.copy(dayClock = Snapshot.herolessClock(since, bxl))
        assertEquals("the switch-over keeps the old 5", 5, kept.currentStreak)
        // After the switch-over only game days count: a 01:30 log on the 7th belongs to the 6th.
        val later = logs + LogEntry(id++, 1, Moment.QUICK, MediaType.MANGA, at("2026-11-07T01:30"), 6, 1.0, "PLUS")
        val s2 = Snapshot(items, later, false, 0, emptySet(), asOf = d("2026-11-07"), dayClock = Snapshot.herolessClock(since, bxl))
        assertTrue(d("2026-11-06") in s2.activeDays); assertFalse(d("2026-11-07") in s2.activeDays)
        assertEquals(6, s2.currentStreak)
        // Not set yet (0): the plain game-day rule, as before.
        assertEquals(2, plain.copy(dayClock = Snapshot.herolessClock(0, bxl)).currentStreak)
    }
}

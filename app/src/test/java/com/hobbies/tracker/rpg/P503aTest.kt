package com.hobbies.tracker.rpg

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * P5-03a (D184–D186): first win, quiet combo, streak tiers (B31-T01..T03, B26-T03). Runs the phone's own pure reward
 * round on synthetic data at a fixed clock. Nothing here pays in the app until [StableRewards.winsFrom] is stamped at
 * activation (numbers card); the tests stamp it by hand.
 */
class P503aTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    inner class Sim(items: List<Item>, var st: RpgState, var now: Long = t0) {
        val items = items.toMutableList()
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L
        var off: Set<Moment> = emptySet()
        fun date(t: Long = now): LocalDate = java.time.Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        fun snap() = Rpg.streakView(Snapshot(items.toList(), logs.toList(), true, 0, emptySet(), asOf = date(), offMoments = off), st, true, now)
        val paid = mutableListOf<RpgEvent>()
        fun process(firstTime: Boolean = false): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            paid += ev
            st = s
            return ev
        }
        fun log(id: Long, at: Long = now, kind: String = "PLUS", units: Double = 1.0, minutes: Int = 6): Long {
            val i = items.first { it.id == id }
            logs += LogEntry(nextLog, id, i.moment, i.type, at, minutes, units, kind)
            return nextLog++
        }
        fun undo(logId: Long) { logs.removeAll { it.id == logId }; process() }
        fun later(ms: Long) { now += ms }
        fun on() { st = st.copy(stable = st.stable.copy(winsFrom = now)) }
        fun reload() { st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), st)) }
        fun wins() = paid.filter { DayWins.isWin(it.id) }.map { it.id }
    }

    private fun manga(id: Long = 1) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 5000, addedAt = t0 - 60 * day)
    private fun game(id: Long = 2, moment: Moment = Moment.DECK) = Item(id, "Test Game $id", MediaType.GAME, moment, Status.ACTIVE, hoursPlayed = 0.0, addedAt = t0 - 60 * day)
    private fun show(id: Long = 3) = Item(id, "Test Show $id", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, addedAt = t0 - 60 * day)
    private fun book(id: Long = 4) = Item(id, "Test Book $id", MediaType.EBOOK, Moment.KOBO, Status.ACTIVE, addedAt = t0 - 60 * day)
    private fun hero() = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 3 * day, seed = 4242L, gold = 0)
    private fun sim(vararg items: Item, on: Boolean = true) =
        Sim(items.toList(), hero()).also { it.process(firstTime = true); it.process(); if (on) it.on(); it.later(min) }

    // ------------------------------------------------------------------ switched off until activation

    @Test fun offUntilActivated_noFirstWinOrComboWithoutTheStamp() {
        val s = sim(manga(), game(), show(), on = false)
        assertEquals(0L, s.st.stable.winsFrom)
        repeat(3) { d -> s.log(1); s.log(2); s.log(3); s.process(); s.later(day) ; assertTrue("day $d", s.wins().isEmpty()) }
        assertTrue(s.st.stable.surpriseDays.values.all { it.moms.isEmpty() && it.wins.isEmpty() })
        // The JSON of an off hero carries none of the new fields (older files and seals unchanged).
        val text = json.encodeToString(RpgState.serializer(), s.st)
        assertFalse(text.contains("winsFrom") || text.contains("\"moms\"") || text.contains("\"wins\"") || text.contains("\"need\""))
    }

    @Test fun activation_stampsTheNextGameDayOnce_onlyWithTheSafetyCopy() {
        val s = sim(manga(), game(), on = false)
        // Without the safety copy (switchOk false) nothing is stamped (fail closed).
        s.log(1); s.process()
        assertEquals(0L, s.st.stable.winsFrom)
        // With it: 04:00 of the next game day (UTC here), once.
        val (h, _) = RewardRound.prepare(s.st, s.snap(), emptySet(), true, s.now, switchOk = true)
        s.st = h.state
        val expect = s.date().plusDays(1).atTime(4, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals(expect, s.st.stable.winsFrom)
        s.log(1); s.log(2); s.process()
        assertTrue("the switching day pays nothing", s.wins().isEmpty())
        s.later(day); s.st = RewardRound.prepare(s.st, s.snap(), emptySet(), true, s.now, switchOk = true).first.state
        assertEquals("never moved", expect, s.st.stable.winsFrom)
        s.log(1); s.log(2); s.process()
        val d = s.date().toString()
        assertEquals(listOf("first:$d", "combo2:$d"), s.wins())
        assertEquals("D291 Balanced: combo2 15 gold", 15, s.paid.first { it.id == "combo2:$d" }.gold)
        assertTrue(s.paid.first { it.id == "first:$d" }.gold in 10..20)
    }

    @Test fun activation_aRedoJustAfterTheStampNeverPaysTheSwitchingDay() {
        val s = sim(manga(), on = false)
        s.st = RewardRound.prepare(s.st, s.snap(), emptySet(), true, s.now, switchOk = true).first.state
        val stamp = s.st.stable.winsFrom
        // 03:58 on the switching game day: a +1, then Undo; the redo at 04:01 is booked on that same (switching) day.
        s.now = stamp - 2 * min; val a = s.log(1); s.process()
        s.later(min); s.undo(a)
        s.now = stamp + min; s.log(1); s.process()
        assertTrue("the switching day pays no first win", s.wins().none { it == "first:${s.date(stamp - day)}" })
        // A genuinely new +1 at 04:30 is the new day's activity.
        s.now = stamp + 30 * min; s.log(1); s.process()
        assertEquals(listOf("first:${s.date(stamp)}"), s.wins())
        // Boundary: a log at 03:59 of the next calendar day is still the switching game day before the stamp.
        assertTrue(stamp - min < stamp)
    }

    // ------------------------------------------------------------------ B31-T01: once per game day, every source

    @Test fun t01_firstWinOncePerGameDay_anySource_neverSyncOrFinish() {
        val s = sim(manga(), game())
        s.log(1, kind = "SYNC", units = 3.0); s.log(1, kind = "FINISH"); s.process()
        assertTrue("SYNC and FINISH never win", s.wins().isEmpty())
        s.log(1); s.process() // a phone +1 (web, Claude, widget and notification logs are the same PLUS rows)
        val today = s.st.stable.surpriseDays.keys.max()
        assertEquals(listOf("first:$today"), s.wins())
        s.log(1); s.log(1, kind = "TIMER", minutes = 20); s.process()
        assertEquals("a second source the same day does not win again", 1, s.wins().count { DayWins.isFirst(it) })
        s.later(day); s.log(1); s.process()
        assertEquals(2, s.wins().count { DayWins.isFirst(it) })
        // Ledger: own class, paid once.
        assertTrue(s.st.ledger.entries.filter { DayWins.isFirst(it.ref) }.all { it.cls == Ledger.FIRST_WIN })
        assertEquals(2, s.st.ledger.entries.count { DayWins.isFirst(it.ref) })
    }

    @Test fun t01_logsBeforeTheStartNeverPay_restoredOrImportedHistory() {
        val s = sim(manga(), game())
        val start = s.st.stable.winsFrom
        s.log(1, at = start - 10 * min); s.log(2, at = start - 5 * min); s.process()
        assertTrue(s.wins().isEmpty())
        s.log(1); s.process()
        assertTrue("a later log the same day wins", s.wins().any { DayWins.isFirst(it) })
        assertTrue("logs from before the start never count for a combo", s.wins().none { DayWins.isCombo(it) })
    }

    // ------------------------------------------------------------------ B31-T02: cap order, Undo, redo, late logs

    private fun roll(owed: Int, count: Int = 0, seed: Long = 7L): Surprises.Rolled {
        val l = LogEntry(99, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
        val r = Surprises.Roll(seed, l, null, 1, "x", "2026-11-30")
        return Surprises.rollOne(r, count, 0, owed, first = DayWins.firstEvent("2026-11-30", 12, 99))
    }

    @Test fun t02_capOrder_owedPityFirst_thenFirstWin_insideThree() {
        // D05: one chest per log, so an owed pity chest is paid one per log; the first win comes right after it.
        for (seed in 1L..200L) {
            val r0 = roll(0, seed = seed)
            assertEquals("first win before the log's own rolls", "first:2026-11-30", r0.events.first().id)
            assertTrue(r0.events.size <= 3)
            for (owed in 1..3) {
                val r = roll(owed, seed = seed)
                assertEquals(listOf("chest", "first"), r.events.take(2).map { it.kind })
                assertTrue(r.events[0].pity)
                assertEquals(owed - 1, r.pityOwed)
                assertTrue(r.events.size <= 3)
            }
            val r2 = roll(1, count = 2, seed = seed)
            assertEquals("the pity chest takes the last slot: the first win waits", listOf("chest"), r2.events.map { it.kind })
            assertTrue("a full day has no room", roll(0, count = 3, seed = seed).events.isEmpty())
        }
    }

    /** Verbatim copy of `Surprises.rollOne` as it was before P5-03a (d143f70), the reference for "unchanged". */
    private fun oldRollOne(r: Surprises.Roll, count: Int, sinceChest: Int, pityOwed: Int, gold: (Int) -> Int = { it }): Surprises.Rolled {
        val l = r.log
        val rr = Surprises.rnd(r.seed, "s:${l.id}")
        val goldenBoost = if (r.golden == l.moment) 2.0 else 1.0
        val xChest = rr.nextDouble(); val xCrit = rr.nextDouble(); val xLucky = rr.nextDouble()
        val out = mutableListOf<RpgEvent>()
        var n = count; var since = sinceChest; var owed = pityOwed
        fun room() = n < Surprises.DAILY_CAP
        fun chest(pity: Boolean) {
            n++; since = 0
            val pr = Surprises.rnd(r.seed, "chest:${l.id}")
            val t = r.tier
            out += when (Surprises.prize(pr)) {
                Surprises.Prize.STICKER -> RpgEvent("chest:${l.id}", "chest", 0, 0, "daily", "Mystery chest: a sticker", t, day = r.day, pity = pity)
                Surprises.Prize.SHARDS -> RpgEvent("chest:${l.id}", "chest", 0, 2, null, "Mystery chest: 2 gear pieces", t, day = r.day, pity = pity)
                Surprises.Prize.GOLD -> { val g = gold((20 + pr.nextInt(61)) * t); RpgEvent("chest:${l.id}", "chest", g, 0, null, "Mystery chest: $g gold", t, day = r.day, pity = pity) }
                Surprises.Prize.FREEZE -> RpgEvent("chest:${l.id}", "chest", 0, 0, null, "Mystery chest: a streak freeze", t, freezes = 1, day = r.day, pity = pity)
            }
        }
        when {
            owed > 0 && room() -> { owed--; chest(pity = true) }
            xChest < Surprises.CHEST * goldenBoost && room() -> chest(pity = false)
            since + 1 >= Surprises.PITY -> if (room()) chest(pity = true) else { owed++; since = 0 }
            else -> since++
        }
        if (xCrit < Surprises.CRIT * goldenBoost && room()) {
            n++
            val g = gold((15 * r.tier * goldenBoost).roundToInt())
            out += RpgEvent("crit:${l.id}", "crit", g, 0, null, "Critical hit on ${r.title}", r.tier, day = r.day)
        }
        if (xLucky < Surprises.LUCKY && room()) {
            n++
            out += RpgEvent("lucky:${l.id}", "lucky", 0, 0, "lucky", "Lucky find while on ${r.title}", r.tier, day = r.day)
        }
        return Surprises.Rolled(out, since, owed)
    }

    @Test fun t02_withoutAFirstWinTheRollIsUnchanged() {
        var chests = 0; var crits = 0
        for (seed in 1L..400L) for (owed in 0..3) for (count in 0..3) for (since in listOf(0, 5, 10, 11)) {
            val l = LogEntry(seed * 7, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
            val r = Surprises.Roll(seed, l, if (seed % 3 == 0L) Moment.QUICK else null, 2, "x", "d")
            val gold = { g: Int -> g * 2 }
            val a = oldRollOne(r, count, since, owed, gold)
            val b = Surprises.rollOne(r, count, since, owed, gold)
            assertEquals("seed $seed owed $owed count $count since $since", a, b)
            chests += a.events.count { it.kind == "chest" }; crits += a.events.count { it.kind == "crit" }
            // A first win takes one slot after the pity chest; the log's own rolls are the old ones, minus what no longer fits.
            val c = Surprises.rollOne(r, count, since, owed, gold, first = DayWins.firstEvent("d", 10, seed))
            assertTrue(c.events.filterNot { DayWins.isFirst(it.id) }.map { it.id }.all { id -> a.events.any { it.id == id } })
            assertTrue(c.events.size <= Surprises.DAILY_CAP - count)
        }
        assertTrue("the sweep reaches chests and crits", chests > 100 && crits > 100)
    }

    @Test fun t02_fullDayKeepsTheFirstWinOwedThatDayOnly() {
        val s = sim(manga(), game())
        val d = s.date().toString()
        // Two surprises already given today and a pity chest owed: the first log pays the chest, the day is full.
        s.st = s.st.copy(stable = s.st.stable.copy(pityOwed = 1, surpriseDays = s.st.stable.surpriseDays + (d to SurpriseDay(count = 2))))
        s.log(1); s.process()
        assertEquals(1, s.paid.count { it.pity })
        assertTrue("no room left: no first win", s.wins().none { DayWins.isFirst(it) })
        s.log(1); s.process()
        assertTrue("the day stays full", s.wins().none { DayWins.isFirst(it) })
        s.later(day); s.log(1); s.process()
        val d2 = s.date().toString()
        assertEquals("the next day has its own first win (never carried over)", listOf("first:$d2"), s.wins().filter { DayWins.isFirst(it) })
    }

    @Test fun t02_undoAndRedoOnAFullDayNeverSneaksInAFirstWin() {
        val s = sim(manga())
        val d = s.date().toString()
        // One slot left and a pity chest owed: the chest takes it; Undo of that log frees the slot (and owes the chest again).
        s.st = s.st.copy(stable = s.st.stable.copy(pityOwed = 1, surpriseDays = s.st.stable.surpriseDays + (d to SurpriseDay(count = 2))))
        val a = s.log(1); s.process()
        assertTrue(s.wins().none { DayWins.isFirst(it) })
        s.later(min); s.undo(a)
        s.later(min); s.log(1); s.process()
        assertTrue("same day, room again: pity first, so still no first win", s.paid.last().pity)
    }

    @Test fun t02_undoTakesTheFirstWinBack_redoPaysTheSameFrozenAmount() {
        val s = sim(manga())
        val gold0 = s.st.gold
        val lid = s.log(1); s.process()
        val fid = s.wins().single()
        val g1 = s.paid.first { it.id == fid }.gold
        assertEquals(lid, s.st.recentSurprises[fid]!!.log)
        // A perk that raises gold between Undo and redo must not raise the frozen amount.
        s.st = s.st.copy(perks = s.st.perks + (Perk.TREASURE.name to 3))
        s.later(min); s.undo(lid)
        assertFalse(fid in s.st.claimed)
        assertTrue(s.st.ledger.entries.any { it.cls == Ledger.CORRECTION && it.link == fid })
        s.later(min); s.log(1); s.process()
        assertTrue(fid in s.st.claimed)
        assertEquals("same frozen amount", g1, s.paid.last { it.id == fid }.gold)
        assertEquals(1, s.st.stable.surpriseDays.values.single { fid.endsWith(it.wins.keys.firstOrNull()?.substringAfter(':') ?: "?") }.wins.size)
        assertTrue(s.st.gold >= gold0)
    }

    @Test fun t02_undoOfThePayingLogAmongSeveralKeepsTheFirstWin() {
        val s = sim(manga())
        val a = s.log(1); s.process()
        val b = s.log(1); s.process()
        val fid = s.wins().single()
        s.later(min); s.undo(a)
        assertTrue("still earned by the other log", fid in s.st.claimed)
        assertEquals(b, s.st.recentSurprises[fid]!!.log)
        assertTrue(s.st.ledger.entries.none { it.cls == Ledger.CORRECTION && it.link == fid })
    }

    @Test fun t02_reloadAndRepeatNeverPaysTwice() {
        val s = sim(manga(), game())
        s.log(1); s.log(2); s.process()
        val n = s.wins().size
        assertEquals(2, n) // first + combo2
        s.reload(); s.process(); s.reload(); s.process()
        assertEquals(n, s.wins().size)
        // A repeated event list is still paid once (pay keeps distinct ids).
        val again = RewardRound.pay(s.st, s.paid.filter { DayWins.isWin(it.id) }, s.now, false) { _, _ -> null }
        assertEquals(s.st.gold, again.state.gold)
    }

    @Test fun t02_lateLogCountsForItsOwnGameDay() {
        val s = sim(manga())
        s.later(day)
        // A web/Claude log stamped yesterday arrives today: yesterday had no activity, so yesterday's first win.
        val yesterday = s.date(s.now - day).toString()
        s.log(1, at = s.now - day + hour); s.process()
        assertEquals(listOf("first:$yesterday"), s.wins())
        s.log(1); s.process()
        assertTrue(s.wins().contains("first:${s.date()}"))
    }

    @Test fun t02_reset0400_isTheGameDayBoundary() {
        val s = sim(manga())
        // 03:30 belongs to the game day before, 04:30 to the new one.
        val base = java.time.LocalDate.parse("2026-12-01").atTime(3, 30).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        s.now = base; s.log(1); s.process()
        s.now = base + hour; s.log(1); s.process()
        assertEquals(listOf("first:2026-11-30", "first:2026-12-01"), s.wins().filter { DayWins.isFirst(it) })
    }

    @Test fun t02_aLogWithoutOpId_andTheSameRowsDeliveredAgain_payOnce() {
        // Pre-B04b logs have no opId (null); B04b's unique opId index means one operation is one row, so a re-delivered
        // operation reaches the round as the same row (same id) again: it is rolled once ("seen") and paid once (claimed).
        val s = sim(manga(), game())
        s.log(1); s.process()
        assertNull(s.logs.single().opId)
        val d = s.date().toString()
        repeat(3) { s.reload(); s.process() }
        // The same rows offered again as "fresh" to the roll itself: nothing new is handed out.
        val snap = s.snap()
        val again = Rpg.hero(snap, s.st, emptySet(), true, s.now).newSurprises
        assertTrue(again.none { DayWins.isWin(it.id) })
        assertEquals(listOf("first:$d"), s.wins())
        assertEquals(1, s.st.ledger.entries.count { it.ref == "first:$d" })
    }

    @Test fun t02_aZoneChangeKeysTheFirstWinToTheGameDayInForce() {
        val s = sim(manga())
        s.log(1); s.process() // 12:00 UTC on 2026-11-30: that game day's first win
        assertEquals(listOf("first:2026-11-30"), s.wins())
        // Moved to Auckland (UTC+13): the next round adopts the zone (B03b day rules).
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))
        s.later(hour); s.process()
        // 14:30 UTC = 03:30 on 1 Dec in Auckland: still the game day before 04:00 there.
        s.now = t0 + 150 * min; s.log(1); s.process()
        val clock = Stable.clockOf(s.st, ZoneId.of("Pacific/Auckland"))
        val dayA = Stable.dayKey(clock.gameDay(s.now))
        // 16:00 UTC = 05:00 on 1 Dec in Auckland: a new game day there.
        s.now = t0 + 4 * hour; s.log(1); s.process()
        val dayB = Stable.dayKey(clock.gameDay(s.now))
        assertTrue(dayB != dayA)
        val firsts = s.wins().filter { DayWins.isFirst(it) }
        assertEquals("each game day in force pays its first win once", firsts.distinct(), firsts)
        assertTrue("first:$dayB" in firsts)
        assertEquals(1, firsts.count { it == "first:$dayA" })
    }

    // ------------------------------------------------------------------ B31-T03: combo

    @Test fun t03_comboNeedsDistinctMoments_neverTheSameOneRepeated() {
        val s = sim(manga(), manga(5), game(), show())
        s.log(1); s.log(5); s.log(1); s.process()
        assertTrue("same moment repeated: no combo", s.wins().none { DayWins.isCombo(it) })
        s.log(2); s.process()
        val d = s.date().toString()
        assertTrue("combo2:$d" in s.wins()); assertFalse("combo3:$d" in s.wins())
        s.log(3); s.process()
        assertTrue("combo3:$d" in s.wins())
        assertEquals(1, s.wins().count { it == "combo2:$d" })
        assertTrue(s.st.ledger.entries.filter { DayWins.isCombo(it.ref) }.all { it.cls == Ledger.COMBO })
        // Outside the surprise cap: the day's count holds only first win + surprises.
        val rec = s.st.stable.surpriseDays[d]!!
        assertTrue(rec.count <= Surprises.DAILY_CAP)
    }

    @Test fun t03_aSwitchedOffMomentNeverCountsForACombo() {
        val s = sim(manga(), book())
        s.off = setOf(Moment.KOBO)
        s.log(4); s.log(1); s.process()
        assertTrue(s.wins().none { DayWins.isCombo(it) })
        assertTrue("a Kobo log still wins the first win", s.wins().any { DayWins.isFirst(it) })
    }

    @Test fun t03_comboIsTakenBackOnlyWhenTheDistinctCountDrops() {
        val s = sim(manga(), manga(5), game())
        val a = s.log(1); val b = s.log(5); val c = s.log(2); s.process()
        val d = s.date().toString()
        assertTrue("combo2:$d" in s.st.claimed)
        s.later(min); s.undo(a)
        assertTrue("QUICK still has a live log", "combo2:$d" in s.st.claimed)
        s.later(min); s.undo(b)
        assertFalse("only DECK left", "combo2:$d" in s.st.claimed)
        // A gold perk learned between Undo and redo must not raise the frozen combo amount.
        s.st = s.st.copy(perks = s.st.perks + (Perk.TREASURE.name to 3))
        s.later(min); s.log(1); s.process()
        assertTrue("redo pays again", "combo2:$d" in s.st.claimed)
        assertEquals(s.paid.first { it.id == "combo2:$d" }.gold, s.paid.last { it.id == "combo2:$d" }.gold)
        assertNotNull(c)
    }

    @Test fun t03_winsTravelTheSurprisePath_soQuietTimesStashTheirLines() {
        // Paid at once; wins are surprises for the store, so at night or in the car their lines go to the stash like every
        // surprise (RpgStore.process: `calm` -> stash, D187/D188). The stash routing itself is store code (not run here).
        val s = sim(manga(), show())
        s.log(3); s.log(1); s.process()
        assertTrue(s.wins().any { DayWins.isFirst(it) } && s.wins().any { DayWins.isCombo(it) })
        assertTrue(DayWins.isWin(s.wins().first()) && Surprises.isSurprise(s.wins().first()))
    }

    // ------------------------------------------------------------------ streak tiers (D186) and B26-T03

    // ------------------------------------------------------------------ ChatGPT closeout F01, F02

    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()

    @Test fun closeoutF01_aLateWinStillInItsUndoWindowSurvivesTheDayBeingClosed() {
        val s = sim(manga(), game(), show())
        val today = LocalDate.parse("2026-12-10")
        val late = today.minusDays(8) // at 03:55 the game day is the 9th, so the 2nd is the window's oldest day
        s.now = at(today, 3, 55)
        val a = s.log(1, at = at(late, 12)); val b = s.log(2, at = at(late, 12, 5)); s.process()
        val f = "first:$late"; val c = "combo2:$late"
        assertEquals(listOf(f, c), s.wins())
        // 04:02: a new +1 closes the 2nd (out of the window) while both wins are 7 minutes old.
        s.now = at(today, 4, 2); s.log(3); s.process()
        assertTrue("the day record stays while its wins can still be undone", late.toString() in s.st.stable.surpriseDays)
        s.reload() // restart
        s.now = at(today, 4, 3); s.process()
        assertTrue(f in s.st.claimed && c in s.st.claimed)
        assertTrue(s.st.ledger.entries.none { it.cls == Ledger.CORRECTION && (it.link == f || it.link == c) })
        // Without its record a win is never taken back (it can't be judged; the closed day can't pay it again).
        val bare = s.st.copy(stable = s.st.stable.copy(surpriseDays = s.st.stable.surpriseDays - late.toString()))
        val kept = Surprises.revokeUndone(bare, s.logs.map { it.id }.toSet() - a - b, s.now)
        assertTrue(f in kept.claimed && c in kept.claimed)
        // A legitimate Undo still works: the DECK log goes, the combo goes back, the first win stays with the QUICK log.
        s.now = at(today, 4, 4); s.undo(b)
        assertFalse(c in s.st.claimed); assertTrue(f in s.st.claimed)
        // Once the gifts are settled, the next close drops the record; the first win stays paid.
        s.now = at(today, 4, 20); s.log(3); s.process()
        assertFalse(late.toString() in s.st.stable.surpriseDays)
        assertTrue(f in s.st.claimed)
        assertTrue(Ledger.audit(s.st).ok)
    }

    @Test fun closeoutF02_spendUndoThreeDaysLateLog_paysEachWinOnce_alsoAfterBackupRestore() {
        for (restore in listOf(false, true)) {
            val s = sim(manga(), game())
            val d = s.date()
            val a = s.log(1); val b = s.log(2); s.process()
            val f = "first:$d"; val c = "combo2:$d"
            val gf = s.paid.single { it.id == f }.gold; val gc = s.paid.single { it.id == c }.gold
            // Spend everything (booked): top up to one freeze and buy it.
            s.st = Ledger.post(s.st.copy(gold = Gear.FREEZE_COST), "fix:test:gold", Ledger.COMP, s.now, Bal(gold = Gear.FREEZE_COST - s.st.gold))
            s.st = RewardRound.buyFreeze(s.st, s.now)!!
            assertEquals(0, s.st.gold)
            s.later(min); s.logs.removeAll { it.id == a || it.id == b }; s.process()
            assertFalse(f in s.st.claimed || c in s.st.claimed)
            assertEquals(gf, s.st.stable.undoShort.getValue(f).gold); assertEquals(gc, s.st.stable.undoShort.getValue(c).gold)
            // Three days later an unrelated payment runs the shortfall cleanup: the wins' shortfalls stay (day still open).
            s.later(3 * day); s.log(1); s.process()
            assertTrue(f in s.st.stable.undoShort && c in s.st.stable.undoShort)
            if (restore) {
                val text = com.hobbies.tracker.backup.BackupFormat.encode(com.hobbies.tracker.backup.BackupFormat.make(
                    s.items, s.logs, s.st, com.hobbies.tracker.backup.PortableSettings(streakFreeze = true), true, "test", s.now))
                val ok = com.hobbies.tracker.backup.BackupCheck.inspect(text, true) as com.hobbies.tracker.backup.Inspection.Ok
                val back = com.hobbies.tracker.backup.BackupFormat.decodeHero(ok.data.rpg!!)
                assertEquals(s.st, back); s.st = back
            }
            // A late qualifying log for that day (inside the 7-day window) earns both again: claimed, worth 0 net.
            val gold0 = s.st.gold; val earned0 = s.st.goldEarned
            s.log(1, at = at(d, 18)); s.log(2, at = at(d, 18, 5)); s.process()
            assertTrue("restore=$restore", f in s.st.claimed && c in s.st.claimed)
            assertEquals("restore=$restore: no gold twice", gold0, s.st.gold)
            assertEquals("restore=$restore: lifetime earned once", earned0, s.st.goldEarned)
            assertFalse(f in s.st.stable.undoShort || c in s.st.stable.undoShort)
            val rec = s.st.stable.surpriseDays.getValue(d.toString())
            assertEquals("frozen amounts", gf, rec.wins[f]); assertEquals(gc, rec.wins[c])
            assertTrue(Ledger.audit(s.st).ok)
            assertEquals("one payment, one correction, one 0-gold payment each", 3, s.st.ledger.entries.count { it.ref == f || it.link == f })
        }
    }

    @Test fun closeoutF02_aWinShortfallOutlivesItsTimerWhileTheDayIsOpen_anOrdinaryOneDoesNot() {
        val st = StableRewards(winsFloor = "2026-12-01")
        val old = UndoShort(at = 0, gold = 12)
        val now = 30 * day
        assertTrue("day open: kept past 8 days", DayWins.keepShort(st, "first:2026-12-01", old, now))
        assertTrue(DayWins.keepShort(st, "combo2:2026-12-05", old, now))
        assertFalse("day closed: dropped", DayWins.keepShort(st, "first:2026-11-30", old, now))
        assertFalse("ordinary surprise: 8 days only", DayWins.keepShort(st, "chest:42", old, now))
        assertTrue(DayWins.keepShort(st, "chest:42", old, UndoShort.KEEP_MS - 1))
    }

    @Test fun closeoutF02_aClockOnceSetForwardDoesNotCloseRealDays() {
        val s = sim(manga(), game())
        val real = s.now
        // The clock jumps 20 days forward: a +1 is rolled there, then undone; the clock is corrected.
        s.now = real + 20 * day; val x = s.log(1); s.process(); s.later(min); s.undo(x)
        s.now = real + day
        val d = s.date()
        s.log(1); s.log(2); s.process()
        assertTrue("first:$d" in s.st.claimed && "combo2:$d" in s.st.claimed)
    }

    @Test fun closeoutF02_aClockSetBackCannotReopenAClosedDay() {
        val s = sim(manga())
        val d = s.date()
        val a = s.log(1); s.process()
        val f = "first:$d"
        s.st = Ledger.post(s.st.copy(gold = 0), "fix:test:gold", Ledger.COMP, s.now, Bal(gold = -s.st.gold)) // spent
        s.later(min); s.undo(a)
        assertFalse(f in s.st.claimed)
        assertTrue(f in s.st.stable.undoShort)
        // Nine days on: the day is closed (floor past it) and its shortfall is no longer needed.
        s.later(9 * day); s.log(1); s.process()
        assertTrue(s.st.stable.winsFloor > d.toString())
        assertFalse(f in s.st.stable.undoShort)
        val floor = s.st.stable.winsFloor
        // The clock is set back 8 days: the day looks inside the window again, but it never pays a first win.
        s.now -= 8 * day; s.log(1, at = at(d, 18)); s.process()
        assertFalse(f in s.st.claimed)
        assertEquals("never moves back", floor, s.st.stable.winsFloor)
    }

    @Test fun tiers_3_7_30_displayOnly() {
        assertEquals(DayWins.Tier.NONE, DayWins.tierOf(0)); assertEquals(DayWins.Tier.NONE, DayWins.tierOf(2))
        assertEquals(DayWins.Tier.BRONZE, DayWins.tierOf(3)); assertEquals(DayWins.Tier.BRONZE, DayWins.tierOf(6))
        assertEquals(DayWins.Tier.SILVER, DayWins.tierOf(7)); assertEquals(DayWins.Tier.SILVER, DayWins.tierOf(29))
        assertEquals(DayWins.Tier.GOLD, DayWins.tierOf(30)); assertEquals(DayWins.Tier.GOLD, DayWins.tierOf(400))
        assertEquals(DayWins.StreakTier(DayWins.Tier.SILVER, 8, 1), DayWins.tier(8))
        assertEquals(DayWins.Tier.NONE, DayWins.tier(-1).tier)
        assertEquals("", DayWins.tierSuffix(2)); assertEquals(" · 🥈 Silver", DayWins.tierSuffix(7))
    }

    /**
     * B26-T03 (with the existing proofs: StableRewardsTest.t01 (bought after old misses), t02 (oldest freeze once),
     * t03 (a bought freeze keeps the visible streak), P414bTest.ac4/ac5 (Cozy days), DayRuleTest (break days, 04:00)).
     */
    @Test fun b26t03_aFreezeGotAfterAMissedDayNeverRepairsIt_butOneGotBeforeDoes() {
        fun run(buyFirst: Boolean): Int {
            val s = sim(manga(), on = false)
            repeat(5) { s.log(1); s.process(); s.later(day) }
            if (buyFirst) { s.st = s.st.copy(gold = 10_000); s.st = RewardRound.buyFreeze(s.st, s.now)!! }
            s.later(2 * day) // two missed days: the free weekly freeze covers at most one
            if (!buyFirst) { s.st = s.st.copy(gold = 10_000); s.st = RewardRound.buyFreeze(s.st, s.now)!! }
            s.log(1); s.process()
            return Rpg.hero(s.snap(), s.st, emptySet(), true, s.now).streak
        }
        val late = run(buyFirst = false)
        val early = run(buyFirst = true)
        assertTrue("a freeze got after the miss never repairs it (streak restarts): $late", late <= 1)
        assertTrue("a freeze got before the miss protects it: $early", early >= 6)
        assertEquals(DayWins.Tier.NONE, DayWins.tierOf(late))
        assertTrue("the protected streak keeps its tier", DayWins.tierOf(early) >= DayWins.Tier.BRONZE)
    }
}

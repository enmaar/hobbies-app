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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * B03a: stable RPG rewards. Every test runs the same pure code the phone runs (Rpg.hero, Rpg.events,
 * RewardRound, Stable) on synthetic data, at a fixed clock. Test numbers (t01..t22) follow the B03a prompt, section 11.
 */
class StableRewardsTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L

    /** A phone in memory: titles, history, hero, and the reward round the app runs after every change. */
    inner class Sim(
        items: List<Item>, logs: List<LogEntry> = emptyList(), var st: RpgState, var now: Long = t0,
        var freezeOn: Boolean = true, var pause: Set<LocalDate> = emptySet(),
    ) {
        val items = items.toMutableList()
        val logs = logs.toMutableList()
        var nextLog = (logs.maxOfOrNull { it.id } ?: 0) + 1
        val paid = mutableListOf<RpgEvent>()

        fun date(t: Long = now): LocalDate = java.time.Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        fun base() = Snapshot(items.toList(), logs.toList(), freezeOn, 0, pause, asOf = date())
        fun snap() = base().let { it.copy(savedDays = Rpg.savedDays(it, st, freezeOn, now)) }
        fun hero() = Rpg.hero(snap(), st, emptySet(), freezeOn, now)

        /** RpgStore.process without Android: prepare, pay, remember the level. */
        fun process(firstTime: Boolean = false): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), freezeOn, now)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            st = s
            paid += ev
            return ev
        }

        fun item(id: Long) = items.first { it.id == id }
        fun set(i: Item) { items.replaceAll { if (it.id == i.id) i else it } }

        /** A +1 (or timer) like Repository.addProgress: item and log change together, then the reward round. */
        fun plus(id: Long, kind: String = "PLUS", process: Boolean = true): Long {
            val i = item(id)
            val (next, minutes, units) = when (i.type) {
                MediaType.MANGA -> Triple(i.copy(chapter = i.chapter + 1), 6, 1.0)
                MediaType.GAME -> Triple(i.copy(hoursPlayed = i.hoursPlayed + 1), 60, 1.0)
                MediaType.AUDIOBOOK -> Triple(i.copy(chapter = i.chapter + 1), 30, 1.0)
                MediaType.EBOOK -> Triple(i.copy(percent = (i.percent + 5).coerceAtMost(100)), 20, 5.0)
                else -> Triple(i.copy(episode = i.episode + 1), i.episodeMinutes ?: 24, 1.0)
            }
            set(next)
            val lid = nextLog++
            logs += LogEntry(lid, id, i.moment, i.type, now, minutes, units, kind)
            if (process) process()
            return lid
        }

        /** Undo of the last +1 (Repository.undoLast): the title goes back, the log goes. */
        fun undo(before: Item, logId: Long) { set(before); logs.removeAll { it.id == logId }; process() }

        fun deleteTitle(id: Long) { items.removeAll { it.id == id }; logs.removeAll { it.itemId == id }; process() }

        fun days(n: Long) { now += n * day }
        fun hours(n: Long) { now += n * hour }

        fun buyFreeze() { process(); st = RewardRound.buyFreeze(st, now)!! }

        fun saveAndReload() { st = Json { ignoreUnknownKeys = true; encodeDefaults = true }.let { j -> j.decodeFromString(RpgState.serializer(), j.encodeToString(RpgState.serializer(), st)) } }
    }

    private fun manga(id: Long = 1, ch: Int = 0, status: Status = Status.ACTIVE, total: Int? = null) =
        Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, status, chapter = ch, totalChapters = total, addedAt = t0 - 30 * day)
    private fun game(id: Long = 2, moment: Moment = Moment.DECK, hours: Double = 0.0) =
        Item(id, "Test Game $id", MediaType.GAME, moment, Status.ACTIVE, hoursPlayed = hours, addedAt = t0 - 30 * day)

    private fun hero(cls: String = "MONK", startedBack: Long = 20, gold: Int = 2000) =
        RpgState(heroClass = cls, name = "Test", startedAt = t0 - startedBack * day, seed = 4242L, gold = gold)

    /** A sim whose hero was made [startedBack] days ago and has been processed (migrated) today. */
    private fun fresh(items: List<Item>, cls: String = "MONK", startedBack: Long = 0, gold: Int = 2000, freezeOn: Boolean = true): Sim =
        Sim(items, st = hero(cls, startedBack, gold), freezeOn = freezeOn).also { it.process(firstTime = true) }

    // ------------------------------------------------------------------ freezes (t01-t04)

    @Test fun t01_freezeBoughtAfterOldMissedDaysIsNotSpentOnThem() {
        // Active 20..11 days ago, nothing 10..1 days ago (missed), weekly freeze off.
        val s = Sim(listOf(manga()), st = hero(), freezeOn = false)
        for (back in 20L downTo 11L) { s.now = t0 - back * day; s.plus(1, process = false) }
        s.now = t0; s.process()
        val missedBefore = s.hero().missedDays
        assertEquals(10, missedBefore.size)
        s.buyFreeze()
        val h = s.hero()
        assertEquals("the freeze waits for a future missed day", 1, h.freezesLeft)
        assertEquals("old missed days stay missed (no silent use)", missedBefore, h.missedDays)
        // Restart and processing again do not spend it either.
        s.saveAndReload(); s.process(); s.process()
        assertEquals(1, s.hero().freezesLeft)
    }

    @Test fun t02_aFutureMissedDayUsesTheOldestFreezeOnce() {
        val s = fresh(listOf(manga()), freezeOn = false)
        s.plus(1)
        s.buyFreeze(); s.hours(1); s.buyFreeze()
        assertEquals(2, s.hero().freezesLeft)
        val firstId = s.st.stable.tokens.filter { it.id.startsWith("buy:") }.minBy { it.at }.id
        // Tomorrow nothing, the day after: active again.
        s.days(2); s.plus(1)
        val h = s.hero()
        assertEquals(1, h.freezesLeft)
        assertTrue(h.missedDays.isEmpty())
        val walk = Stable.walk(Rpg.gameDay(s.st.startedAt), Rpg.gameDay(s.now), s.logs.map { Rpg.gameDay(it.at) }.toSet(), emptySet(), false, s.st.stable.tokens, 1.0, Rpg::gameDay)
        assertEquals("the oldest freeze is the one used", firstId, walk.usedTokens.values.single())
        // Same answer after many rounds and a reload: it is never spent twice.
        repeat(3) { s.process() }; s.saveAndReload()
        assertEquals(1, s.hero().freezesLeft)
    }

    @Test fun t03_aBoughtFreezeKeepsTheVisibleStreak() {
        val s = fresh(listOf(manga()), freezeOn = false)
        for (i in 0 until 5) { s.plus(1); s.days(1) }
        // Day 5: nothing. Day 6 (now): not yet.
        s.now -= day; s.buyFreeze(); s.now += day
        s.days(1)
        val snap = s.snap()
        assertEquals("5 active days + the saved day", 6, snap.currentStreak)
        assertEquals("Hero shows the same number", snap.currentStreak, s.hero().streak)
        assertTrue(snap.freezeUsedThisWeek || snap.frozenDays.isNotEmpty())
        // Without the freeze the streak would have broken.
        assertEquals(0, s.base().currentStreak)
        // Logging today continues it.
        s.plus(1)
        assertEquals(7, s.snap().currentStreak)
        assertTrue(s.snap().bestStreak >= 7)
    }

    @Test fun t04_freezeMigrationTwiceGivesNoExtraFreezes() {
        // Old hero: 2 bought freezes, 3 old unprotected missed days -> the old rule spent both on the oldest two.
        val s = Sim(listOf(manga()), st = hero(cls = "KNIGHT", startedBack = 12).copy(freezesBought = 2), freezeOn = false)
        for (back in 12L downTo 0L) if (back !in setOf(10L, 8L, 6L)) { s.now = t0 - back * day; s.plus(1, process = false) }
        s.now = t0
        val once = Stable.migrate(s.st, s.base(), false, t0)
        val twice = Stable.migrate(once, s.base(), false, t0 + hour)
        assertEquals(once, twice)
        val note = once.stable.migration!!
        assertEquals(2, note.freezesOwned); assertEquals(2, note.freezesSpentOnPastDays); assertEquals(0, note.freezesLeft)
        s.process(); val a = s.st
        s.process(); s.saveAndReload(); s.process()
        assertEquals(a.stable.tokens, s.st.stable.tokens)
        assertEquals("the same days stay saved", 1, s.hero().missedDays.size)
        // D29: the 2 freezes the old rule spent on old days are given back once, as new freezes from now on, for no gold.
        assertEquals(2, s.hero().freezesLeft)
        assertEquals(2, s.st.stable.tokens.count { it.id.startsWith(Stable.COMP_FREEZE_ID) && it.at == t0 })
        assertTrue(Stable.COMP_FREEZE_ID in s.st.claimed)
        assertEquals(a.gold, s.st.gold)
    }

    @Test fun frostWardGivesItsFreezeFromTheMomentItIsLearned() {
        val s = Sim(listOf(manga()), st = hero(startedBack = 12).copy(lastLevel = 5), freezeOn = false)
        for (back in 12L downTo 0L) if (back != 6L) { s.now = t0 - back * day; s.plus(1, process = false) }
        s.now = t0; s.process()
        assertEquals(1, s.hero().missedDays.size)
        s.st = s.st.copy(perks = mapOf("FROST" to 1)); s.process()
        assertEquals("the new rank's freeze doesn't go to the old day", 1, s.hero().freezesLeft)
        assertEquals(1, s.hero().missedDays.size)
        s.process(); assertEquals(1, s.st.stable.tokens.count { it.id.startsWith("frost:") })
    }

    @Test fun aChestFreezeTakenBackByUndoLeavesNoFreeze() {
        val s = fresh(listOf(manga()))
        s.st = s.st.copy(stable = s.st.stable.copy(tokens = s.st.stable.tokens + FreezeToken("chest:99", s.now)),
            recentSurprises = mapOf("chest:99" to SurpriseGift(s.now, freezes = 1, day = Stable.dayKey(Rpg.gameDay(s.now)), pity = true)),
            claimed = s.st.claimed + "chest:99", freezesBought = 1)
        s.process()
        assertTrue(s.st.stable.tokens.none { it.id == "chest:99" })
        assertEquals("a guaranteed chest taken back by Undo is owed again", 1, s.st.stable.pityOwed)
    }

    // ------------------------------------------------------------------ XP (t06-t08)

    @Test fun t06_classChangeDoesNotChangePastXp() {
        val s = fresh(listOf(manga(), game()), cls = "MONK")
        repeat(10) { s.plus(1); s.plus(2); s.hours(1) }
        val before = s.hero().xp
        s.st = s.st.copy(heroClass = "KNIGHT")
        assertEquals(before, s.hero().xp)
        s.process(); s.saveAndReload()
        assertEquals(before, s.hero().xp)
        // New Deck time now gets the Knight bonus; new manga no longer gets the Monk bonus.
        s.plus(2)
        assertEquals(before + 72, s.hero().xp) // 60 min x 1.2
        val x = s.hero().xp; s.plus(1)
        assertEquals(x + 6, s.hero().xp)
    }

    @Test fun t07_perkChangesAffectFutureActivityOnly() {
        val s = fresh(listOf(game(moment = Moment.BIG_SCREEN)), cls = "MONK")
        repeat(5) { s.plus(2) }
        val before = s.hero().xp
        assertEquals(300, before)
        s.st = s.st.copy(perks = mapOf("SCHOLAR" to 2)); s.process()
        assertEquals("history keeps its rate", before, s.hero().xp)
        s.plus(2)
        assertEquals(before + 66, s.hero().xp) // 60 min x 1.10
    }

    @Test fun t08_correctionsUndoAndDeletion() {
        val s = fresh(listOf(manga(ch = 0), game()), cls = "MONK")
        // Up to just over the level 2 threshold (100 XP): 14 chapters x 6 min x 1.2 = 100.8.
        repeat(13) { s.plus(1) }
        assertEquals(1, s.hero().level)
        val before = s.item(1)
        val lid = s.plus(1)
        assertEquals(2, s.hero().level)
        assertTrue("level 2 gold paid", "level:2" in s.st.claimed)
        // Undo: the log goes, XP goes back, the level stays (it was reached).
        s.undo(before, lid)
        assertEquals(2, s.hero().level)
        assertEquals(Rpg.xpFor(2), s.hero().xp)
        // Redo: no second level-up reward.
        s.plus(1)
        assertEquals(1, s.paid.count { it.id == "level:2" })
        // A correction downwards (chapter 14 -> 5 typed by hand, no log): XP down, level kept.
        val xpBefore = s.hero().xp
        val ch = s.item(1).chapter
        assertEquals(14, ch)
        s.set(s.item(1).copy(chapter = 5)); s.process()
        assertTrue(s.hero().xp <= xpBefore)
        assertEquals(2, s.hero().level)
        // Typing it back gives the same XP as before, not more (the rate is the one it was earned at).
        s.set(s.item(1).copy(chapter = ch)); s.process()
        assertEquals(xpBefore, s.hero().xp)
        // Edit loop up and down: never more XP, never a second reward.
        val claimed = s.st.claimed
        repeat(10) { s.set(s.item(1).copy(chapter = 0)); s.process(); s.set(s.item(1).copy(chapter = ch)); s.process() }
        assertEquals(xpBefore, s.hero().xp)
        assertEquals(claimed, s.st.claimed)
        // Deleting a title takes its XP but not the level.
        repeat(30) { s.plus(2) } // 30 hours on the Deck: well into level 6+
        val lvl = s.hero().level
        s.deleteTitle(2)
        assertEquals(lvl, s.hero().level)
        assertEquals(Rpg.xpFor(lvl), s.hero().xp)
        // New activity climbs from the start of that level.
        s.plus(1)
        assertEquals(lvl, s.hero().level)
        assertTrue(s.hero().xp >= Rpg.xpFor(lvl))
    }

    @Test fun replayingATitleEarnsThroughNewLogs() {
        val s = fresh(listOf(Item(5, "Test Rewatch", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, episode = 0, seasonEpisodes = "3", episodeMinutes = 30, addedAt = t0)), cls = "KNIGHT")
        repeat(3) { s.plus(5) }
        val x = s.hero().xp
        assertEquals(90, x)
        // Rewatch from the start: progress set back, three new episode logs.
        s.set(s.item(5).copy(episode = 0)); s.process()
        repeat(3) { s.plus(5) }
        assertEquals(180, s.hero().xp)
    }

    @Test fun levelThresholdsAndLongTermProgression() {
        val s = fresh(listOf(manga(ch = 0), game(), game(3, Moment.BIG_SCREEN)), cls = "PALADIN")
        var lastLevel = 1
        val rnd = java.util.Random(7)
        repeat(200) { d ->
            repeat(1 + rnd.nextInt(4)) {
                val id = listOf(1L, 2L, 3L)[rnd.nextInt(3)]
                val before = s.item(id)
                val lid = s.plus(id)
                if (rnd.nextInt(10) == 0) s.undo(before, lid)
                if (rnd.nextInt(25) == 0) { s.set(s.item(id).let { it.copy(chapter = it.chapter / 2, hoursPlayed = it.hoursPlayed / 2) }); s.process() }
            }
            val h = s.hero()
            assertTrue("level never drops (day $d)", h.level >= lastLevel)
            assertTrue(h.xp >= Rpg.xpFor(h.level) && h.xp < Rpg.xpFor(h.level + 1))
            lastLevel = h.level
            s.days(1)
        }
        // Every reward id was paid once. Only a surprise can show up twice: Undo took it back, and adding the +1 again
        // reused the same roll (B03a corrections), so the same surprise came back instead of a new roll.
        val ids = s.paid.map { it.id }
        assertTrue(ids.groupBy { it }.filterValues { it.size > 1 }.keys.all { Surprises.isSurprise(it) })
        assertEquals(s.st.claimed.size, s.st.claimed.toSet().size)
        assertTrue(lastLevel >= 10)
    }

    // ------------------------------------------------------------------ quests and golden days (t09, t10, t13)

    @Test fun t09_t10_pastQuestsStayWhenActiveHobbiesChange() {
        val all = Moment.entries.map { m ->
            val t = m.defaultType
            Item(10L + m.ordinal, "Test ${m.name}", t, m, Status.ACTIVE, addedAt = t0, episodeMinutes = 30)
        }
        val s = fresh(all)
        // A few days of play, quests claimed as they are done.
        repeat(4) { repeat(6) { k -> s.plus(10L + k) }; s.days(1) }
        val keysBefore = s.st.stable.quests
        val claimed = s.st.claimed
        // Now only manga stays active; the others finish or go back to the queue.
        all.drop(1).forEach { s.set(s.item(it.id).copy(status = if (it.id % 2 == 0L) Status.FINISHED else Status.UP_NEXT)) }
        val ev = s.process()
        assertEquals("past days keep their quests", keysBefore.filterKeys { it < Stable.dayKey(Rpg.gameDay(s.now)) }, s.st.stable.quests.filterKeys { it < Stable.dayKey(Rpg.gameDay(s.now)) })
        assertTrue("no quest of an old day pays again: $ev", ev.none { it.kind == "quest" || it.kind == "questall" })
        assertTrue(claimed.all { it in s.st.claimed })
        // Deleting a title doesn't either.
        s.deleteTitle(11)
        assertTrue(s.paid.takeLast(5).none { it.id.startsWith("quest:") && !it.id.contains(Rpg.gameDay(s.now).toString()) })
    }

    @Test fun migrationClosesOldQuestDays() {
        // Old engine: past quests are rebuilt with today's hobbies. After migration, an old day with a quest that
        // would only now look "done" pays nothing.
        val s = Sim(listOf(manga(), game()), st = hero())
        for (back in 10L downTo 1L) { s.now = t0 - back * day; s.plus(2, process = false) } // only Deck play
        s.now = t0
        s.st = s.st.copy(claimed = setOf("level:2"))
        val ev = s.process()
        // Today and yesterday stay open (rewards that may still be owed, B03a corrections); older days are closed.
        val open = setOf(Rpg.gameDay(t0), Rpg.gameDay(t0).minusDays(1)).map { it.toString() }
        assertTrue(ev.none { (it.kind == "quest" || it.kind == "questall") && open.none { d -> it.id.contains(d) } })
        assertEquals(open.toSet(), s.st.stable.quests.keys)
    }

    @Test fun t13_goldenDayIsFixedForItsWeek() {
        val items = Moment.entries.map { m -> Item(10L + m.ordinal, "Test ${m.name}", m.defaultType, m, Status.ACTIVE, addedAt = t0, episodeMinutes = 30) }
        val s = fresh(items)
        val gDate = Surprises.goldenDate(s.st.seed, Rpg.gameDay(s.now))
        s.now = gDate.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        s.process()
        val g = s.hero().golden
        val stored = s.st.stable.golden.toMap()
        // Golden-eligible hobbies change: the fixed golden day stays.
        items.forEach { if (it.moment != Moment.CAR) s.set(s.item(it.id).copy(status = Status.UP_NEXT)) }
        s.process()
        assertEquals(g, s.hero().golden)
        assertEquals(stored, s.st.stable.golden)
    }

    // ------------------------------------------------------------------ surprises (t11, t12, t14, t15)

    private fun busySim(cls: String = "MONK"): Sim = fresh(listOf(manga(ch = 0, total = 5000), game()), cls = cls)

    @Test fun t11_surprisesAreStableAcrossRestarts() {
        val s = busySim()
        repeat(60) { s.plus(1); s.hours(2) }
        val got = s.paid.filter { Surprises.isSurprise(it.id) }.map { it.id }
        assertTrue(got.isNotEmpty())
        val st = s.st
        s.saveAndReload()
        assertEquals(st, s.st)
        assertTrue(s.process().isEmpty())
        assertEquals(got, s.paid.filter { Surprises.isSurprise(it.id) }.map { it.id })
    }

    @Test fun t12_surprisesStayAfterDeletingATitleOrChangingEstimates() {
        val s = busySim()
        repeat(40) { s.plus(1); s.plus(2); s.hours(3) }
        val st = s.st
        val count = s.paid.size
        // Deleting the game (and its logs) and changing the manga's estimate: no new surprise, nothing re-rolled.
        s.deleteTitle(2)
        s.set(s.item(1).copy(totalChapters = 50)); s.process()
        assertTrue(s.paid.drop(count).none { Surprises.isSurprise(it.id) })
        assertEquals(st.stable.sinceChest, s.st.stable.sinceChest)
        assertEquals(st.stable.surpriseDays.mapValues { it.value.count }, s.st.stable.surpriseDays.mapValues { it.value.count })
        // The active hobbies change too: still nothing.
        s.set(s.item(1).copy(status = Status.UP_NEXT)); assertTrue(s.process().none { Surprises.isSurprise(it.id) })
    }

    @Test fun t14_neverMoreThanThreeSurprisesADay() {
        val s = busySim()
        repeat(15) { repeat(40) { s.plus(1); s.now += 60_000 }; s.days(1) }
        val byDay = s.paid.filter { Surprises.isSurprise(it.id) }.groupBy { it.day }
        assertTrue(byDay.isNotEmpty())
        byDay.forEach { (d, l) -> assertTrue("$d: ${l.map { it.id }}", l.size <= Surprises.DAILY_CAP) }
        // The pure helper follows the same rule.
        val logs = (1..400).map { LogEntry(it.toLong(), 7, Moment.QUICK, MediaType.MANGA, t0 + (it / 40) * day + (it % 40) * 60_000L, 6, 1.0, "PLUS") }
        Surprises.events(logs, t0, 99, emptySet(), Rpg::gameDay, { 1 }, { "x" }).groupBy { it.day }.values.forEach { assertTrue(it.size <= 3) }
    }

    @Test fun t15_aGuaranteeOnAFullDayIsPaidOnceOnTheNextDay() {
        val s = busySim()
        val today = Stable.dayKey(Rpg.gameDay(s.now))
        // Today is full (3 surprises) and the next log brings the guarantee due.
        s.st = s.st.copy(stable = s.st.stable.copy(surpriseDays = mapOf(today to SurpriseDay(count = 3)), sinceChest = Surprises.PITY - 1))
        val ev = s.process().let { s.plus(1); s.paid.takeLast(3) }
        assertTrue(ev.none { Surprises.isSurprise(it.id) && it.day == today })
        assertEquals("the guarantee is kept, not dropped", 1, s.st.stable.pityOwed)
        // Restarts and repeated rounds on the same day: still owed once, nothing paid.
        s.saveAndReload(); s.process(); s.plus(1)
        assertEquals(1, s.st.stable.pityOwed)
        // Next day: the first log pays it, once.
        s.days(1)
        val backup = s.st
        val lid = s.plus(1)
        assertEquals(0, s.st.stable.pityOwed)
        val chest = s.paid.single { it.id == "chest:$lid" }
        assertTrue(chest.pity)
        s.process(); s.saveAndReload(); s.process()
        assertEquals(1, s.paid.count { it.id == "chest:$lid" })
        // A backup taken before that log was rolled, restored: the chest is paid once there too.
        val other = Sim(s.items, s.logs, st = backup, now = s.now)
        other.process(); other.process()
        assertEquals(1, other.paid.count { it.id == "chest:$lid" })
        assertEquals(0, other.st.stable.pityOwed)
    }

    @Test fun surpriseOddsAreUnchanged() {
        val logs = (1..6000).map { LogEntry(it.toLong(), 7, Moment.QUICK, MediaType.MANGA, t0 + it * day, 6, 1.0, "PLUS") }
        val ev = Surprises.events(logs, t0, 4242, emptySet(), Rpg::gameDay, { 2 }, { "x" })
        val crits = ev.count { it.kind == "crit" } / 6000.0
        val chests = ev.count { it.kind == "chest" } / 6000.0
        assertTrue("crit $crits", crits in 0.10..0.14)
        assertTrue("chest $chests", chests in 0.10..0.16) // 8% + pity, one log a day so the cap never binds
    }

    // ------------------------------------------------------------------ bosses (t16, t17)

    @Test fun t16_bossMilestonesAndKillArePaidOnce() {
        val s = fresh(listOf(manga(ch = 0, total = 20)))
        repeat(20) { s.plus(1) }
        s.set(s.item(1).copy(status = Status.FINISHED)); s.process()
        repeat(3) {
            s.set(s.item(1).copy(status = Status.ACTIVE, chapter = 3)); s.process()
            s.set(s.item(1).copy(status = Status.FINISHED, chapter = 20)); s.process()
        }
        val ids = s.paid.map { it.id }.filter { it.startsWith("drop:1:") || it.startsWith("kill:1") }
        assertEquals((1..9).map { "drop:1:$it" } + "kill:1", ids.sorted().let { l -> l.filter { it.startsWith("drop") }.sortedBy { it.substringAfterLast(':').toInt() } + l.filter { it.startsWith("kill") } })
    }

    @Test fun t17_estimateEditsDontRaiseTheTierOrDuplicateLoot() {
        // A long game, Deck: tier 4 (50 h guess). First drop at 10%.
        val s = fresh(listOf(game(hours = 0.0)), cls = "KNIGHT")
        repeat(5) { s.plus(2) }
        val tier = s.hero().bosses.single().tier
        assertTrue("drop:2:1" in s.st.claimed)
        assertEquals(tier.toString(), s.st.stable.tiers["2"]?.toString())
        // Raise the estimate (say 40% done after 5 h -> 12.5 h total -> tier 2... then 1% -> 500 h -> tier 5).
        s.set(s.item(2).copy(percent = 1)); s.process()
        assertEquals("a bigger estimate doesn't raise the tier", tier, s.hero().bosses.single().tier)
        // Finish: the kill pays at the fixed tier.
        s.set(s.item(2).copy(status = Status.FINISHED)); s.process()
        val kill = s.paid.single { it.id == "kill:2" }
        assertEquals(tier, kill.tier)
        // Back and forth with estimates: no new drop or kill ids.
        val n = s.paid.size
        repeat(5) { k -> s.set(s.item(2).copy(percent = 10 + k * 10, status = Status.ACTIVE)); s.process(); s.set(s.item(2).copy(status = Status.FINISHED)); s.process() }
        assertTrue(s.paid.drop(n).none { it.id.startsWith("drop:") || it.id.startsWith("kill:") })
    }

    @Test fun realProgressCanStillRaiseAGuessedTier() {
        // Manga without a known length: its length is a guess that grows with the chapters read.
        val s = fresh(listOf(manga(ch = 300)))
        s.process()
        val t1 = s.hero().bosses.single().tier
        s.set(s.item(1).copy(chapter = 1200)); s.process()
        assertTrue(s.hero().bosses.single().tier > t1)
    }

    // ------------------------------------------------------------------ restore and repeat (t19, t20)

    @Test fun t19_t20_backupBetweenLogAndRewardPaysOnceAndNeverTwice() {
        val s = busySim()
        repeat(20) { s.plus(1); s.hours(1) }
        // A +1 is saved, and a backup is taken before its reward round.
        s.plus(1, process = false)
        val backupItems = s.items.toList(); val backupLogs = s.logs.toList(); val backupHero = s.st
        s.process()
        val afterOriginal = s.st
        // Restore that backup elsewhere: the reward round pays exactly what the original phone paid for it.
        val r = Sim(backupItems, backupLogs, st = backupHero, now = s.now)
        r.process()
        assertEquals(afterOriginal.claimed, r.st.claimed)
        assertEquals(afterOriginal.gold, r.st.gold)
        assertEquals(afterOriginal.stable, r.st.stable)
        // Repeating the round, restarting or restoring the same backup again pays nothing more.
        r.process(); r.saveAndReload(); assertTrue(r.process().isEmpty())
        val r2 = Sim(backupItems, backupLogs, st = backupHero, now = s.now); r2.process()
        assertEquals(afterOriginal.claimed, r2.st.claimed)
        // An older backup keeps its own reward history: more play on the original phone doesn't leak into it.
        repeat(20) { s.plus(1); s.hours(1) }
        val old = Sim(backupItems, backupLogs, st = backupHero, now = s.now)
        old.process()
        val oldLogIds = backupLogs.map { it.id }.toSet()
        assertTrue(old.st.claimed.filter { Surprises.isSurprise(it) }.all { Surprises.logIdOf(it) in oldLogIds })
        assertTrue((s.st.claimed - old.st.claimed).isNotEmpty())
        assertEquals(afterOriginal.claimed.filter { Surprises.isSurprise(it) }.toSet(), old.st.claimed.filter { Surprises.isSurprise(it) }.toSet())
    }

    // ------------------------------------------------------------------ migration of older heroes (t05, t21, t22)

    @Test fun t05_t21_representativeOlderHeroesKeepEverything() {
        val file = Json { ignoreUnknownKeys = true }.decodeFromString(LegacyFile.serializer(), fixture("b03a/legacy-heroes.json"))
        TimeZone.setDefault(TimeZone.getTimeZone(file.zone))
        assertEquals(4, file.heroes.size)
        for (h in file.heroes) {
            assertEquals("${h.name} is a pre-B03a hero", 0, h.hero.stable.version)
            val pause = com.hobbies.tracker.data.PauseDays.parse(h.pauseDays)
            val s = Sim(h.items, h.logs, st = h.hero, now = h.now, freezeOn = h.freezeOn, pause = pause)
            val ev = s.process()
            val x = h.expected
            val hero = s.hero()
            val name = h.name
            // Nothing old pays again. The only new payout is the D29 compensation: the freezes the old rule spent on past
            // days, given back once as new freezes (no gold).
            val spent = s.st.stable.migration!!.freezesSpentOnPastDays
            assertEquals("$name: nothing old pays again: ${ev.map { it.id }}", if (spent > 0) listOf(Stable.COMP_FREEZE_ID) else emptyList(), ev.map { it.id })
            if (spent > 0) assertEquals(spent, ev.single().freezes)
            assertEquals("$name xp", x.xp, hero.xp)
            assertEquals("$name level", x.level, hero.level)
            assertEquals("$name gold", x.gold, s.st.gold)
            assertEquals("$name shards", x.shards, s.st.shards)
            assertEquals("$name home", x.home, s.st.home)
            assertEquals("$name stickers", x.stickers, s.st.stickers)
            assertEquals("$name weapon", x.weaponTier, hero.weaponTier)
            assertEquals("$name armor", x.armorTier, hero.armorTier)
            assertEquals("$name skill points", x.skillPoints, hero.skillPoints)
            assertEquals("$name freezes left (+ $spent given back)", x.freezesLeft + spent, hero.freezesLeft)
            assertEquals("$name missed days", x.missedDays, hero.missedDays.map { it.toString() })
            assertEquals("$name hp", x.hp, hero.hp)
            assertEquals("$name claimed", x.claimedCount + (if (spent > 0) 1 else 0), s.st.claimed.size)
            assertEquals("$name boss tiers", x.bossTiers, hero.bosses.associate { it.item.id.toString() to it.tier })
            assertEquals("$name today's quests", x.todayQuestIds, hero.quests.map { it.id })
            assertTrue("$name streak never shorter", hero.streak >= x.streak)
            assertTrue(h.hero.claimed.all { it in s.st.claimed })
            assertEquals(Stable.VERSION, s.st.stable.version)
            // Idempotent: again, after a reload, and one hour later.
            val st = s.st
            s.process(); s.saveAndReload(); s.process()
            assertEquals(st, s.st)
            s.hours(1); assertTrue(s.process().none { !it.id.startsWith("quest") && !Surprises.isSurprise(it.id) && !it.id.startsWith("questall") })
            assertEquals(x.level, s.hero().level)
        }
    }

    @Test fun t22_heroFromTheBuild101TestSaveMigrates() {
        // synthetic-save-v3.json is what Hobbies Test build 101 wrote: its hero has no "stable" field.
        val d = com.hobbies.tracker.backup.BackupFormat.decode(fixture("synthetic-save-v3.json"))
        val raw = Json.parseToJsonElement(d.rpg.toString()).let { it as kotlinx.serialization.json.JsonObject }
        assertFalse("stable" in raw)
        val hero = com.hobbies.tracker.backup.BackupFormat.decodeHero(d.rpg!!)
        assertEquals(0, hero.stable.version)
        val s = Sim(d.items, d.logs, st = hero, now = d.logs.maxOf { it.at } + hour)
        val before = s.hero()
        s.process()
        val after = s.hero()
        assertEquals(before.xp, after.xp); assertEquals(before.level, after.level)
        assertEquals(hero.gold + s.paid.sumOf { it.gold }, s.st.gold)
        assertTrue(hero.claimed.all { it in s.st.claimed })
        assertEquals(hero.stickers.keys, s.st.stickers.keys)
        assertEquals(Stable.VERSION, s.st.stable.version)
    }

    // ------------------------------------------------------------------ B03a corrections (independent review round)

    /** The surprises a log gave, as id -> gold/shards/freezes (what can be compared between a roll and its replay). */
    private fun surprisesOf(ev: List<RpgEvent>) = ev.filter { Surprises.isSurprise(it.id) }.map { "${it.id}|${it.gold}|${it.shards}|${it.freezes}|${it.pull}|${it.pity}" }

    @Test fun c02_undoAndAddAgainNeverRollsAgain() {
        val s = fresh(listOf(manga(), game()))
        var withSurprise = 0
        repeat(40) { n ->
            val id = if (n % 2 == 0) 1L else 2L
            val before = s.item(id)
            val sinceBefore = s.st.stable.sinceChest
            val lid = s.plus(id)
            val first = surprisesOf(s.paid.takeLast(10).filter { it.id.endsWith(":$lid") })
            val stateAfterFirst = s.st
            if (first.isNotEmpty()) withSurprise++
            // Undo and add again, five times: the same surprises come back each time (same ids, same amounts), never new ones.
            repeat(5) {
                s.undo(before, s.logs.last().id)
                val again = s.plus(id)
                val ev = s.paid.takeLast(10).filter { Surprises.isSurprise(it.id) && (it.id.endsWith(":$lid") || it.id.endsWith(":$again")) }
                assertTrue("a replay never gets a new roll id: $ev", ev.none { it.id.endsWith(":$again") })
            }
            val after = surprisesOf(s.paid.filter { Surprises.isSurprise(it.id) && it.id.endsWith(":$lid") }).toSet()
            assertEquals("same surprises as the first roll", first.toSet(), after.ifEmpty { emptySet() })
            assertEquals("gold as after the first +1", stateAfterFirst.gold, s.st.gold)
            assertEquals("stickers as after the first +1", stateAfterFirst.stickers, s.st.stickers)
            assertEquals("gear pieces as after the first +1", stateAfterFirst.shards, s.st.shards)
            assertEquals("freezes as after the first +1", stateAfterFirst.stable.tokens.size, s.st.stable.tokens.size)
            assertEquals("the pity counter doesn't move with undo/redo", stateAfterFirst.stable.sinceChest, s.st.stable.sinceChest)
            assertEquals(stateAfterFirst.stable.pityOwed, s.st.stable.pityOwed)
            val today = Stable.dayKey(Rpg.gameDay(s.now))
            assertEquals("the day's count matches what was really given", stateAfterFirst.stable.surpriseDays[today]?.count, s.st.stable.surpriseDays[today]?.count)
            assertTrue(sinceBefore >= 0)
            s.hours(5)
        }
        assertTrue("the scenario included real surprises ($withSurprise)", withSurprise > 0)
        // A genuinely new +1 (no undo) still gets its own roll.
        val lid = s.plus(1)
        assertTrue(s.st.stable.surpriseDays.values.any { lid in it.seen && lid !in it.replays.keys })
    }

    @Test fun c02_undoAndAddAgainKeepsAGuaranteedChestExactlyOnce() {
        val s = fresh(listOf(manga(), game()))
        // Make the next log's chest a guaranteed one: the counter is one short of the guarantee.
        var lid = -1L; var before = s.item(1)
        for (attempt in 0 until 30) {
            s.st = s.st.copy(stable = s.st.stable.copy(sinceChest = Surprises.PITY - 1))
            before = s.item(1)
            lid = s.plus(1)
            if (s.paid.last { it.id.endsWith(":$lid") || true }.let { s.paid.any { e -> e.id == "chest:$lid" && e.pity } }) break
            s.hours(9)
        }
        assertTrue("found a guaranteed chest", s.paid.any { it.id == "chest:$lid" && it.pity })
        val chest = s.paid.last { it.id == "chest:$lid" }
        val gold = s.st.gold
        repeat(4) {
            s.undo(before, s.logs.last().id)
            assertEquals("the guarantee is owed again, once", 1, s.st.stable.pityOwed)
            assertFalse("chest:$lid" in s.st.claimed)
            s.plus(1)
            assertEquals("paid again from the same roll", 0, s.st.stable.pityOwed)
            assertTrue("chest:$lid" in s.st.claimed)
            assertEquals(chest.gold, s.paid.last { it.id == "chest:$lid" }.gold)
            assertEquals(gold, s.st.gold)
        }
        // Undo without adding it again: the guarantee is kept for the next log (another title), not lost.
        s.undo(before, s.logs.last().id)
        assertEquals(1, s.st.stable.pityOwed)
        val other = s.plus(2)
        assertTrue(s.paid.any { it.id == "chest:$other" && it.pity })
        assertEquals(0, s.st.stable.pityOwed)
    }

    /** Surprises a log gave (its own roll or the roll it replays), with their gold. */
    private fun rollGold(s: Sim, from: Int, ids: Set<Long>) = s.paid.drop(from)
        .filter { Surprises.isSurprise(it.id) && Surprises.logIdOf(it.id) in ids }.associate { it.id to it.gold }

    private fun todayCount(s: Sim) = s.st.stable.surpriseDays[Stable.dayKey(Rpg.gameDay(s.now))]?.count ?: 0

    @Test fun c10_undoThenChangedInputsThenRedoIsNeverBetter() {
        // Between the undo and the redo: the title moves to today's golden moment, a gold perk is bought, and other
        // activity happens. The redo must never pay a new surprise, more gold, a second guarantee or beyond the cap.
        val s = fresh(listOf(manga(), game()))
        var checked = 0; var withGold = 0
        repeat(40) { n ->
            val today = Rpg.gameDay(s.now)
            // Today's golden moment is the game's (Steam Deck); the manga starts outside it.
            s.st = s.st.copy(stable = s.st.stable.copy(golden = s.st.stable.golden + (Stable.weekKey(today) to "${Stable.dayKey(today)}|DECK")))
            s.set(s.item(1).copy(moment = Moment.QUICK))
            val before = s.item(1)
            val from = s.paid.size
            val lid = s.plus(1)
            val first = rollGold(s, from, setOf(lid))
            if (first.values.any { it > 0 }) withGold++
            val owedAfterFirst = s.st.stable.pityOwed
            s.undo(before, lid)
            // Changed inputs: golden moment, a gold perk, and an intervening log of another title.
            s.set(s.item(1).copy(moment = Moment.DECK))
            if (n % 2 == 0) s.st = s.st.copy(perks = s.st.perks + ("TREASURE" to 3))
            val mid = s.paid.size
            val other = s.plus(2)
            val otherGot = rollGold(s, mid, setOf(other))
            val from2 = s.paid.size
            val again = s.plus(1)
            val redo = rollGold(s, from2, setOf(lid, again))
            assertTrue("the redo never rolls a new id: $redo", redo.keys.none { it.endsWith(":$again") })
            for ((id, g) in redo) {
                val firstGold = first[id]
                if (firstGold != null) assertTrue("$id pays no more than the first roll ($g > $firstGold)", g <= firstGold)
                else assertTrue("$id is new to this log: only an owed guarantee may be paid ($redo, first $first)", id.startsWith("chest:") && s.paid.last { it.id == id }.pity)
            }
            assertTrue("the redo gives no more surprises than the first roll had (+ at most one owed guarantee)", redo.size <= first.size + 1)
            assertTrue("the day never goes over the cap", todayCount(s) <= Surprises.DAILY_CAP)
            assertTrue("a guarantee is never owed twice", s.st.stable.pityOwed <= maxOf(owedAfterFirst, 1))
            assertTrue("the other title's log isn't affected by the replay", otherGot.keys.all { it.endsWith(":$other") })
            s.st = s.st.copy(perks = s.st.perks - "TREASURE")
            s.set(s.item(1).copy(moment = Moment.QUICK))
            checked++
            s.hours(5)
        }
        assertEquals(40, checked)
        assertTrue("the scenario included surprises with gold ($withGold)", withGold > 0)
    }

    @Test fun c10_aGuaranteeUsedByAnotherLogInBetweenIsNotPaidAgainOnRedo() {
        val s = fresh(listOf(manga(), game()))
        var lid = -1L; var before = s.item(1)
        for (attempt in 0 until 30) {
            s.st = s.st.copy(stable = s.st.stable.copy(sinceChest = Surprises.PITY - 1))
            before = s.item(1)
            lid = s.plus(1)
            if (s.paid.any { it.id == "chest:$lid" && it.pity }) break
            s.hours(9)
        }
        assertTrue("found a guaranteed chest", s.paid.any { it.id == "chest:$lid" && it.pity })
        s.undo(before, lid)
        assertEquals(1, s.st.stable.pityOwed)
        // Another title's log comes in between and takes the owed guarantee.
        val other = s.plus(2)
        assertTrue(s.paid.any { it.id == "chest:$other" && it.pity })
        assertEquals(0, s.st.stable.pityOwed)
        val pityBefore = s.st.claimed.count { it.startsWith("chest:") }
        val from = s.paid.size
        s.plus(1)
        val redo = s.paid.drop(from).filter { Surprises.isSurprise(it.id) }
        assertTrue("no second guarantee on the redo: $redo", redo.none { it.kind == "chest" })
        assertEquals(pityBefore, s.st.claimed.count { it.startsWith("chest:") })
        assertEquals(0, s.st.stable.pityOwed)
        assertTrue("the redo can only pay the first roll's own crit/lucky: $redo", redo.all { it.id == "crit:$lid" || it.id == "lucky:$lid" })
        assertTrue(todayCount(s) <= Surprises.DAILY_CAP)
    }

    @Test fun c10_aFullDayInBetweenKeepsTheCapOnRedo() {
        val s = fresh(listOf(manga(), game()))
        // Find a +1 with a surprise, undo it, then fill the day with other activity before adding it again.
        var lid = -1L; var before = s.item(1)
        for (attempt in 0 until 60) {
            before = s.item(1); val from = s.paid.size
            lid = s.plus(1)
            if (rollGold(s, from, setOf(lid)).isNotEmpty() && todayCount(s) < Surprises.DAILY_CAP) break
            s.hours(9)
        }
        assertTrue(s.paid.any { Surprises.isSurprise(it.id) && it.id.endsWith(":$lid") })
        s.undo(before, lid)
        var guard = 0
        while (todayCount(s) < Surprises.DAILY_CAP && guard++ < 200) s.plus(2)
        assertEquals(Surprises.DAILY_CAP, todayCount(s))
        val from = s.paid.size
        s.plus(1)
        val redo = s.paid.drop(from).filter { Surprises.isSurprise(it.id) }
        assertTrue("a full day pays nothing more on the redo: $redo", redo.isEmpty())
        assertEquals(Surprises.DAILY_CAP, todayCount(s))
    }

    @Test fun c05_aLegacySaveTakenBeforeItsRewardRoundGetsWhatIsOwedAndNothingMore() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val items = listOf(manga(total = 40), game())
        val legacy = hero(startedBack = 6).copy(surprisesFrom = t0 - 6 * day)
        // Five days of play that were processed by the old app (its claims), then yesterday and today, not processed yet.
        val s = Sim(items, st = legacy)
        for (back in 6L downTo 2L) { s.now = t0 - back * day; s.plus(1, process = false); s.plus(2, process = false) }
        val active = items.map { it.moment }.toSet()
        val oldQuests = (6L downTo 2L).flatMap { b -> Rpg.quests(Rpg.gameDay(t0 - b * day), s.logs, active).filter { it.done }.map { it.id } }
        val oldDrops = (1..Rpg.boss(s.item(1), null).drops).map { "drop:1:$it" }
        // One old quest was never paid (the old app would only pay it with today's hobbies); it stays closed.
        val skipped = oldQuests.first()
        s.st = s.st.copy(claimed = (oldQuests - skipped + oldDrops + "level:2").toSet())
        s.now = t0 - day + hour; repeat(6) { s.plus(1, process = false) }; repeat(2) { s.plus(2, process = false) }
        s.now = t0 + hour; s.plus(1, process = false)
        s.now = t0 + 2 * hour
        val ev = s.process().map { it.id }
        val yesterday = Rpg.gameDay(t0 - day).toString(); val today = Rpg.gameDay(t0).toString()
        assertTrue("owed boss loot is paid: $ev", ev.any { it.startsWith("drop:1:") })
        val owedYesterday = Rpg.questsFor(Rpg.gameDay(t0 - day), s.logs, s.st.stable.quests[yesterday]!!).filter { it.done }.map { it.id }
        assertTrue(owedYesterday.isNotEmpty())
        assertTrue("yesterday's done quests are paid: $ev", owedYesterday.all { it in ev })
        assertFalse("an older unpaid quest stays closed", skipped in ev)
        assertTrue("no old day reopens", ev.none { (it.startsWith("quest:") || it.startsWith("questall:")) && !it.contains(yesterday) && !it.contains(today) })
        assertTrue("surprises only for logs of yesterday and today", ev.filter { Surprises.isSurprise(it) }.all { id ->
            val l = s.logs.first { it.id == Surprises.logIdOf(id) }; Rpg.gameDay(l.at) >= Rpg.gameDay(t0 - day) })
        assertTrue("nothing claimed is paid again", ev.none { it in legacy.claimed })
        // The same legacy save, migrated again (e.g. restored twice), gives the same result.
        // (A legacy save has no reward ledger: P4-07 final verification 3 claims ids the ledger shows as paid before paying,
        // so keeping the first round's ledger here would rightly pay nothing.)
        val s2 = Sim(s.items.toList(), s.logs.toList(), st = s.st.copy(stable = StableRewards(), claimed = (oldQuests - skipped + oldDrops + "level:2").toSet(), gold = legacy.gold, ledger = RewardLedger()), now = t0 + 2 * hour)
        assertEquals(ev, s2.process().map { it.id })
    }

    @Test fun c06_comingBackAfterDaysAwayPaysNoOldQuestsAndClosedDaysStayClosed() {
        val all = Moment.entries.map { m -> Item(10L + m.ordinal, "Test ${m.name}", m.defaultType, m, Status.ACTIVE, addedAt = t0, episodeMinutes = 30) }
        val s = fresh(all)
        repeat(6) { k -> s.plus(10L + k) }
        s.days(6)
        val ev = s.process()
        assertTrue("days away pay nothing: $ev", ev.none { it.kind == "quest" || it.kind == "questall" })
        val keys = s.st.stable.quests
        assertTrue("the days away got their quests fixed", (1..5).all { Stable.dayKey(Rpg.gameDay(s.now).minusDays(it.toLong())) in keys })
        // A late synced log for a day away (still in the window) can complete that day's fixed quests, as before.
        // A late log for a closed day (before the migration) pays nothing, also after a restart.
        val closed = Rpg.gameDay(t0).minusDays(3)
        s.logs += LogEntry(9_000, 10, Moment.CAR, all[0].type, Rpg.dayStart(closed) + hour, 30, 1.0, "TIMER")
        assertTrue(s.process().none { it.id.contains(closed.toString()) })
        s.saveAndReload(); assertTrue(s.process().none { it.id.contains(closed.toString()) })
        // 40 days later: days outside the 35-day window are dropped and never reopen.
        s.days(40); s.plus(10)
        val q = s.st.stable.quests.keys.map { LocalDate.parse(it) }
        assertTrue(q.all { !it.isBefore(Rpg.gameDay(s.now).minusDays(Stable.QUEST_WINDOW_DAYS)) })
        s.logs += LogEntry(9_001, 10, Moment.CAR, all[0].type, s.now - 38 * day, 30, 1.0, "TIMER")
        assertTrue(s.process().none { it.kind == "quest" && it.id.contains(Rpg.gameDay(s.now - 38 * day).toString()) })
    }

    @Test fun c06_expiredGoldenDaysCantChangeRolledSurprises() {
        val s = fresh(listOf(manga()))
        repeat(20) { s.plus(1); s.hours(7) }
        val claimed = s.st.claimed.filter { Surprises.isSurprise(it) }.toSet()
        val gold = s.st.gold
        // Ten weeks later the old golden days are pruned (8 weeks kept); nothing already rolled changes or pays again.
        s.days(70); val ev = s.process()
        assertTrue(s.st.stable.golden.values.all { !LocalDate.parse(it.substringBefore('|')).isBefore(Rpg.gameDay(s.now).minusWeeks(Stable.GOLDEN_KEEP_WEEKS)) })
        assertTrue(claimed.all { it in s.st.claimed })
        assertTrue(ev.none { it.id in claimed })
        assertTrue(s.st.gold >= gold)
        // A log older than the 7-day window (a very late import) earns XP but is never rolled.
        val lid = 9_100L
        s.logs += LogEntry(lid, 1, Moment.QUICK, MediaType.MANGA, s.now - 8 * day, 6, 1.0, "TIMER")
        s.process()
        assertTrue(s.st.stable.surpriseDays.values.none { lid in it.seen })
    }

    @Test fun c07_correctionThenNewActivityAndAClassChangeInBetween() {
        val s = fresh(listOf(manga(ch = 0)), cls = "KNIGHT")
        repeat(10) { s.plus(1) }
        val x10 = s.st.stable.xp["1"]!!.hiXp
        assertEquals(60.0, x10, 1e-6) // 10 chapters x 6 min, no bonus for a Knight on manga
        // Correction: back to chapter 5 (the logs stay, so the title's own progress is lower than its logs: XP stays).
        s.set(s.item(1).copy(chapter = 5)); s.process()
        // Class change between the correction and new activity: old minutes keep their rate.
        s.st = s.st.copy(heroClass = "MONK"); s.process()
        assertEquals(x10, s.st.stable.xp["1"]!!.hiXp, 1e-6)
        repeat(2) { s.plus(1) }
        assertEquals("new minutes at the Monk rate (x1.2)", x10 + 12 * 1.2, s.st.stable.xp["1"]!!.hiXp, 1e-6)
    }

    @Test fun c07_movingATitleOrEditingEstimatesDoesntRewriteXp() {
        val s = fresh(listOf(game(2, Moment.BIG_SCREEN)), cls = "KNIGHT")
        repeat(2) { s.plus(2) }
        val before = s.hero().xp
        assertEquals(120, before)
        // Moved to the Steam Deck (a Knight's bonus moment): the 2 hours played keep their rate, only new play gets the bonus.
        s.set(s.item(2).copy(moment = Moment.DECK)); s.process()
        assertEquals(before, s.hero().xp)
        s.plus(2)
        assertEquals(before + 72, s.hero().xp)
        // Estimate edits on a manga with logs: XP stays.
        val m = fresh(listOf(manga(ch = 0, total = 100)))
        repeat(5) { m.plus(1) }
        val xp = m.hero().xp
        m.set(m.item(1).copy(totalChapters = 20)); m.process()
        assertEquals(xp, m.hero().xp)
    }

    @Test fun c07_levelFloorWithMissedDaysAndRecovery() {
        val s = fresh(listOf(game()), freezeOn = false)
        repeat(6) { s.plus(2) } // 360 XP -> level 3
        val level = s.hero().level
        assertEquals(3, level)
        // A big correction: the title is deleted (its XP goes) - the level stays, and the gap is shown.
        s.deleteTitle(2)
        val h = s.hero()
        assertEquals(level, h.level)
        assertEquals(Rpg.xpFor(level), h.xp)
        assertTrue("the gap new activity makes up first", h.xpGap > 0)
        // Missed days on top: still the same level, HP drops, nothing breaks.
        s.items += game(3); s.days(3)
        val h2 = s.hero()
        assertEquals(level, h2.level); assertTrue(h2.hp < 100)
        // Coming back: activity first closes the gap, then the bar moves again; the comeback restores HP over days.
        var xp = h2.xp
        var moved = false
        repeat(6) { s.plus(3); val now = s.hero(); assertTrue(now.level >= level); if (now.xp > xp) moved = true; xp = now.xp; s.days(1) }
        assertTrue(moved)
        assertEquals(0, s.hero().xpGap)
    }

    @Test fun c07_lateAndBackdatedLogsEarnAtTheRateWhenTheyArriveAndDeletionThenReplay() {
        val s = fresh(listOf(manga(ch = 0)), cls = "MONK")
        s.plus(1)
        val x = s.st.stable.xp["1"]!!.hiXp
        // A timer log that arrives late (synced from the web 3 days after it happened) earns at today's rate: the rates
        // of 3 days ago were never recorded, so they are not guessed.
        s.st = s.st.copy(perks = mapOf("SCHOLAR" to 2)); s.process()
        s.logs += LogEntry(9_200, 1, Moment.QUICK, MediaType.MANGA, s.now - 3 * day, 10, 0.0, "TIMER")
        s.process()
        assertEquals(x + 10 * 1.2 * 1.10, s.st.stable.xp["1"]!!.hiXp, 1e-6)
        // Deleting the title removes its XP (a correction); playing a new copy of it earns through new logs only.
        val level = s.hero().level
        s.deleteTitle(1)
        assertEquals(level, s.hero().level)
        s.items += manga(5, ch = 0)
        repeat(3) { s.plus(5) }
        assertTrue(s.st.stable.xp["5"]!!.hiXp > 0)
    }

    @Test fun c08_aRemoteHeroCantReplaceOrDropTheStableRecords() {
        val s = fresh(listOf(manga()))
        repeat(5) { s.plus(1) }; s.buyFreeze()
        val local = s.st
        // P7-04a (D532): the merge path is retired (on the writer phone an online row is only noted). Taken over through the
        // contract, the stable records, claims and gold come from ONE source (never a mix that could pay twice), and the
        // phone's whole hero is in the checked kept copy first (nothing dropped).
        val remote = local.copy(stable = StableRewards(), claimed = setOf("level:2"), gold = 10)
        val d = TestReplace.book(local, remote)
        assertTrue(d.ok)
        assertEquals(TestReplace.online(remote).stable, d.state.stable)
        assertEquals(remote.claimed, d.state.claimed); assertEquals(remote.gold, d.state.gold)
        assertEquals(local, d.kept)
        val other = remote.copy(stable = local.stable.copy(tokens = emptyList(), pityOwed = 5))
        assertEquals(TestReplace.online(other).stable, TestReplace.pure(local, other).stable)
        // A phone that wasn't migrated yet takes the remote records (it has none of its own).
        assertEquals(local.stable, TestReplace.pure(local.copy(stable = StableRewards()), local).stable)
    }

    // ------------------------------------------------------------------ B20 (D64): stable boss HP per run

    private fun len(hours: Int, source: String = "igdb") = com.hobbies.tracker.data.LengthEstimate(hours * 60, null, null, source, "HIGH", t0)
    private fun boss(s: Sim, id: Long) = s.hero().bosses.single { it.item.id == id }
    private fun drops(s: Sim, id: Long) = s.paid.map { it.id }.filter { it.startsWith("drop:$id:") }

    @Test fun b20_aNewRunChangesNothingAtTheSwitchOver() {
        // The bosses look exactly as the old formula said, for every kind of title, and nothing is paid.
        val items = listOf(manga(ch = 37, total = 100), game(hours = 7.0), game(id = 3, moment = Moment.BIG_SCREEN, hours = 2.0).copy(percent = 30),
            Item(4, "Show", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = 2, episode = 3, seasonEpisodes = "8,8,8", addedAt = t0 - 30 * day))
        val s = fresh(items)
        for (i in items) {
            val old = Rpg.boss(i)
            val now = boss(s, i.id)
            assertEquals("${i.title} max HP", old.maxHp, now.maxHp)
            assertEquals("${i.title} HP", old.hp, now.hp)
            assertEquals("${i.title} loot steps", old.drops, now.drops)
            assertTrue(s.st.stable.bosses[i.id.toString()]!!.pristine)
        }
        val st = s.st; s.process(); s.saveAndReload(); s.process()
        assertEquals("idempotent across restarts", st.stable.bosses, s.st.stable.bosses)
    }

    @Test fun b20_aLongerEstimateNeverGivesHpBack() {
        val s = fresh(listOf(game(hours = 0.0).copy(length = len(30))), cls = "KNIGHT")
        repeat(7) { s.plus(2) } // 7 of 30 h: 23 %, loot 1 and 2 paid
        val before = boss(s, 2)
        assertEquals(2, before.drops)
        val paid = s.paid.size
        // A better estimate: 60 h. The HP stays (no regain), the max HP stays, the loot steps stay, nothing is paid or taken.
        s.set(s.item(2).copy(length = len(60))); s.process()
        val after = boss(s, 2)
        assertEquals(before.maxHp, after.maxHp)
        assertTrue("HP ${before.hp} -> ${after.hp}", kotlin.math.abs(before.hp - after.hp) <= 1)
        assertEquals(before.drops, after.drops)
        assertEquals(paid, s.paid.size)
        assertTrue(listOf("drop:2:1", "drop:2:2").all { it in s.st.claimed })
        // Further play keeps hitting it, a bit less per hour now (the rest is spread over 53 h instead of 23 h).
        s.plus(2)
        assertTrue(boss(s, 2).hp < after.hp)
        // Finishing pays the kill and the remaining loot once, never a drop twice.
        s.set(s.item(2).copy(status = Status.FINISHED)); s.process()
        assertEquals((1..9).map { "drop:2:$it" }, drops(s, 2).sortedBy { it.substringAfterLast(':').toInt() })
        assertEquals(1, s.paid.count { it.id == "kill:2" })
    }

    @Test fun b20_aShorterEstimateDoesNotJumpTheBossForward() {
        val s = fresh(listOf(game(hours = 0.0).copy(length = len(60))), cls = "KNIGHT")
        repeat(7) { s.plus(2) } // 7 of 60 h: loot 1 only
        val before = boss(s, 2); val paid = s.paid.size
        s.set(s.item(2).copy(length = len(10))); s.process()
        val after = boss(s, 2)
        assertTrue("HP ${before.hp} -> ${after.hp}", kotlin.math.abs(before.hp - after.hp) <= 1)
        assertEquals(before.drops, after.drops)
        assertEquals("no burst of loot from a correction", paid, s.paid.size)
        // The remaining 3 h now carry the remaining HP: each hour pays the next steps once.
        s.plus(2)
        assertTrue(boss(s, 2).drops > before.drops)
        assertEquals(drops(s, 2).toSet().size, drops(s, 2).size)
    }

    @Test fun b20_undoRedoAndProgressCorrectionsAreDeterministic() {
        val s = fresh(listOf(game(hours = 0.0).copy(length = len(20))), cls = "KNIGHT")
        repeat(5) { s.plus(2) }
        s.set(s.item(2).copy(length = len(40))); s.process()
        val anchored = boss(s, 2)
        val before = s.item(2)
        val lid = s.plus(2)
        val hit = boss(s, 2)
        assertTrue(hit.hp < anchored.hp)
        s.undo(before, lid)
        assertEquals("undo puts the HP back exactly", anchored.hp, boss(s, 2).hp)
        s.plus(2)
        assertEquals("redo lands on the same HP", hit.hp, boss(s, 2).hp)
        // A correction below the anchor: HP rises back towards full, never above it.
        s.set(s.item(2).copy(hoursPlayed = 1.0)); s.process()
        val low = boss(s, 2)
        assertTrue(low.hp > anchored.hp && low.hp <= low.maxHp)
        s.set(s.item(2).copy(hoursPlayed = 0.0)); s.process()
        assertEquals(boss(s, 2).maxHp, boss(s, 2).hp)
        // Earned loot is never taken back by any of this.
        assertTrue("drop:2:1" in s.st.claimed && "drop:2:2" in s.st.claimed)
        assertEquals(drops(s, 2).toSet().size, drops(s, 2).size)
    }

    @Test fun b20_runsSurviveBackupRestoreAndSync() {
        val s = fresh(listOf(game(hours = 0.0).copy(length = len(30))), cls = "KNIGHT")
        repeat(6) { s.plus(2) }
        s.set(s.item(2).copy(length = len(50))); s.process()
        val shown = boss(s, 2)
        // A backup restored elsewhere: the same run, the same HP, nothing paid again.
        val r = Sim(s.items.toList(), s.logs.toList(), st = s.st, now = s.now)
        assertTrue(r.process().none { it.id.startsWith("drop:") || it.id.startsWith("kill:") })
        assertEquals(shown.hp, r.hero().bosses.single().hp)
        assertEquals(s.st.stable.bosses, r.st.stable.bosses)
        // The online hero row (P7-04a, D532: replace only): taken over, runs and claims come from one source; the phone's own
        // runs are in the checked kept copy first.
        val d = TestReplace.book(s.st, s.st.copy(stable = s.st.stable.copy(bosses = emptyMap())))
        assertTrue(d.ok && d.state.stable.bosses.isEmpty() && d.state.claimed == s.st.claimed)
        assertEquals(s.st.stable.bosses, d.kept!!.stable.bosses)
        // Reload from JSON: identical.
        s.saveAndReload(); assertEquals(shown.hp, boss(s, 2).hp)
    }

    @Test fun b20_unknownLengthGamesKeepTheOldGuess() {
        // No estimate: the boss is sized as before (50 h on the Deck), so nothing changes for titles without a length.
        val g = game(hours = 5.0)
        assertEquals(Rpg.totalMinutes(g), Rpg.bossMinutes(g), 0.0)
        // XP never uses the estimate (B03a): legacy minutes are the same with and without a length.
        assertEquals(Rpg.legacyMinutes(g, 0.0), Rpg.legacyMinutes(g.copy(length = len(200)), 0.0), 0.0)
        // A typed length also sizes other kinds of bosses; a looked-up page count does not change a book boss.
        val book = Item(9, "Book", MediaType.EBOOK, Moment.KOBO, Status.ACTIVE, percent = 10, addedAt = t0)
        assertEquals(1200.0, Rpg.bossMinutes(book.copy(length = com.hobbies.tracker.data.LengthEstimate.manual(1200, t0))), 0.0)
        assertEquals(Rpg.totalMinutes(book), Rpg.bossMinutes(book.copy(length = com.hobbies.tracker.data.LengthEstimate(900, 600, 1200, "pages", "LOW", t0))), 0.0)
    }

    // ------------------------------------------------------------------ B20 closeout F01 / F02

    private fun xp(s: Sim) = Stable.rawXp(s.st.stable)

    @Test fun f01_aLookUpNeverMovesEarnedXpTiersOrLoot() {
        // Titles with history from before the app (no logs): a show at S2E3, a manga at chapter 80, a game at 7 h.
        val show = Item(5, "Show", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = 2, episode = 3, addedAt = t0 - 30 * day)
        val s = fresh(listOf(show, manga(ch = 80), game(hours = 7.0)), cls = "KNIGHT")
        s.plus(1); s.plus(2) // and some new progress, so loot and claims exist
        val xp0 = xp(s); val claimed0 = s.st.claimed; val tiers0 = s.hero().bosses.associate { it.item.id to it.tier }
        val hp0 = s.hero().bosses.associate { it.item.id to it.hp }
        val paid0 = s.paid.size
        // Confirm a look-up on each (episodes and minutes, chapters, an IGDB time to beat much shorter than the guess).
        val tv = com.hobbies.tracker.net.LengthFound("Show", null, com.hobbies.tracker.data.LengthEstimate(1600, source = "tvmaze", confidence = "HIGH", at = t0, episodes = listOf(8, 8, 8), episodeMinutes = 60, ongoing = true), "d")
        val al = com.hobbies.tracker.net.LengthFound("M", null, com.hobbies.tracker.data.LengthEstimate(0, source = "anilist", confidence = "LOW", at = t0, chapters = 400), "d")
        val ig = com.hobbies.tracker.net.LengthFound("G", null, len(3), "d")
        s.set(tv.applyTo(s.item(5))); s.set(al.applyTo(s.item(1))); s.set(ig.applyTo(s.item(2))); s.process()
        assertEquals("your own fields untouched", show.copy(length = tv.estimate), s.item(5))
        assertEquals("XP is exactly the same", xp0, xp(s), 1e-9)
        assertEquals("tiers stay (B03a)", tiers0, s.hero().bosses.associate { it.item.id to it.tier })
        assertEquals("no claim added or removed", claimed0, s.st.claimed)
        assertEquals("nothing paid", paid0, s.paid.size)
        for ((id, hp) in hp0) assertTrue("boss $id HP ${hp} -> ${s.hero().bosses.single { it.item.id == id }.hp}", kotlin.math.abs(hp - s.hero().bosses.single { it.item.id == id }.hp) <= 1)
        // Later progress earns exactly the XP it earns without the look-up (the look-up's 60 min/episode is not used).
        val control = fresh(listOf(show, manga(ch = 80), game(hours = 7.0)), cls = "KNIGHT")
        control.plus(1); control.plus(2)
        s.plus(5); control.plus(5)
        assertEquals(xp(control), xp(s), 1e-9)
    }

    @Test fun f02_progressAndANewLengthArrivingTogetherBothCount() {
        // One update (a sync, or a +1 and an edit landing together): 6 -> 8 h AND 30 -> 60 h.
        val together = fresh(listOf(game(hours = 6.0).copy(length = len(30))), cls = "KNIGHT")
        together.set(together.item(2).copy(hoursPlayed = 8.0, length = len(60))); together.process()
        // The same two changes one after the other.
        val apart = fresh(listOf(game(hours = 6.0).copy(length = len(30))), cls = "KNIGHT")
        apart.set(apart.item(2).copy(hoursPlayed = 8.0)); apart.process()
        apart.set(apart.item(2).copy(length = len(60))); apart.process()
        val a = boss(together, 2); val b = boss(apart, 2)
        assertEquals("the progress is not swallowed by the length change", b.hp, a.hp)
        assertEquals(boss(fresh(listOf(game(hours = 8.0).copy(length = len(30))), cls = "KNIGHT"), 2).hp, a.hp)
        assertEquals(b.maxHp, a.maxHp)
        assertEquals(together.st.claimed, apart.st.claimed)
    }

    @Test fun f02_aNewDenominatorWithTheSameTotalIsNotProgress() {
        // 20 episodes either way, but the seasons are corrected from 10+10 to 12+8 while at S2E1: no episode was watched.
        val show = Item(5, "Show", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = 2, episode = 1, seasonEpisodes = "10,10", episodeMinutes = 30, addedAt = t0 - 30 * day)
        val s = fresh(listOf(show), cls = "KNIGHT")
        val before = boss(s, 5); val paid = s.paid.size
        s.set(s.item(5).copy(seasonEpisodes = "12,8")); s.process()
        val after = boss(s, 5)
        assertEquals(Rpg.totalMinutes(show), Rpg.totalMinutes(s.item(5)), 0.0)
        assertTrue("HP ${before.hp} -> ${after.hp}", kotlin.math.abs(before.hp - after.hp) <= 1)
        assertEquals(before.drops, after.drops)
        assertEquals(paid, s.paid.size)
        // The next real episode hits.
        s.plus(5); assertTrue(boss(s, 5).hp < after.hp)
    }

    @Test fun f02_anEstimateBelowThePlaytimeStillLetsProgressHit() {
        // The emulator scenario: 3 h played on the Big screen (sized by the 35 h guess), then your own length of 2 h.
        val s = fresh(listOf(game(moment = Moment.BIG_SCREEN, hours = 3.0)), cls = "KNIGHT")
        val start = boss(s, 2); val paid = s.paid.size
        s.set(s.item(2).copy(length = com.hobbies.tracker.data.LengthEstimate.manual(120, t0))); s.process()
        val short = boss(s, 2)
        assertTrue(kotlin.math.abs(start.hp - short.hp) <= 1)
        assertEquals(start.maxHp, short.maxHp)
        assertEquals("no burst of loot", paid, s.paid.size)
        // Each further hour still hits, at the pace the boss had (the estimate can't be right).
        val b0 = s.item(2); val lid = s.plus(2); val hit = boss(s, 2)
        assertTrue("${short.hp} -> ${hit.hp}", hit.hp < short.hp)
        assertTrue("no burst: one hour is not most of the boss", hit.hp > short.hp / 2)
        // Undo and redo land exactly where they were; a correction below the anchor heals only down to the progress.
        s.undo(b0, lid); assertEquals(short.hp, boss(s, 2).hp)
        s.plus(2); assertEquals(hit.hp, boss(s, 2).hp)
        // Finishing pays the kill and the rest of the loot once.
        s.set(s.item(2).copy(status = Status.FINISHED)); s.process()
        assertEquals((1..9).map { "drop:2:$it" }.toSet(), drops(s, 2).toSet())
        assertEquals(drops(s, 2).toSet().size, drops(s, 2).size)
        assertEquals(1, s.paid.count { it.id == "kill:2" })
    }

    @Test fun f02_runsFromTheFirstB20TestBuildStartAgainSafely() {
        // A run saved by build 192 (old fields only) decodes, starts again from how the boss is now, keeps its max HP.
        val j = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val old = j.decodeFromString(BossRun.serializer(), """{"maxHp":3000,"f0":0.2,"d0":0.1,"total":1800.0,"f":0.2}""")
        val g = game(hours = 6.0).copy(length = len(30))
        val r = Rpg.advanceRuns(mapOf("2" to old), listOf(g))["2"]!!
        assertEquals(3000, r.maxHp); assertTrue(r.pristine); assertEquals("min:60.0", r.kind)
    }

    // ------------------------------------------------------------------ B20 final closeout C02

    private fun mine(h: Int) = com.hobbies.tracker.data.LengthEstimate.manual(h * 60, t0)

    @Test fun c02_repeatedEstimatesBelowThePlaytimeKeepTheWorkTheBossReallyHad() {
        // 3 h played; your length 35 h, then 2 h, then 1 h (both below what was played).
        val s = fresh(listOf(game(moment = Moment.BIG_SCREEN, hours = 3.0)), cls = "KNIGHT")
        s.set(s.item(2).copy(length = mine(35))); s.process()
        val start = boss(s, 2); val paid = s.paid.size; val claimed = s.st.claimed
        s.set(s.item(2).copy(length = mine(2))); s.process()
        val two = boss(s, 2)
        s.set(s.item(2).copy(length = mine(1))); s.process()
        val one = boss(s, 2)
        for (b in listOf(two, one)) { assertTrue("${start.hp} -> ${b.hp}", kotlin.math.abs(start.hp - b.hp) <= 1); assertEquals(start.maxHp, b.maxHp) }
        assertEquals("no loot from corrections", paid, s.paid.size); assertEquals(claimed, s.st.claimed)
        // The boss still had ~32 h of work (35 h - 3 h), not the 2 h estimate's 27 minutes: the next hour is a small hit.
        val run = s.st.stable.bosses["2"]!!
        assertEquals(32 * 60.0, run.rest, 1.0)
        val dropsBefore = drops(s, 2).size
        val b0 = s.item(2); val lid = s.plus(2); val hit = boss(s, 2)
        assertTrue("${one.hp} -> ${hit.hp}", hit.hp < one.hp)
        assertTrue("no artificial burst: ${one.hp} -> ${hit.hp}", hit.hp > one.hp * 0.9)
        assertTrue("at most the one drop an ordinary hour can reach: ${drops(s, 2)}", drops(s, 2).size - dropsBefore <= 1)
        // Undo and redo are exact; another correction after real progress keeps what was left after it.
        s.undo(b0, lid); assertEquals(one.hp, boss(s, 2).hp)
        s.plus(2); assertEquals(hit.hp, boss(s, 2).hp)
        s.set(s.item(2).copy(length = mine(2))); s.process()
        assertTrue(kotlin.math.abs(hit.hp - boss(s, 2).hp) <= 1)
        assertEquals(31 * 60.0, s.st.stable.bosses["2"]!!.rest, 1.0)
        // Rates, tiers and max HP: untouched (tier from your own fields only, B03a).
        assertEquals(start.tier, boss(s, 2).tier); assertEquals(start.maxHp, boss(s, 2).maxHp)
        // Finishing pays the rest of the loot and the kill exactly once.
        s.set(s.item(2).copy(status = Status.FINISHED)); s.process()
        assertEquals((1..9).map { "drop:2:$it" }.toSet(), drops(s, 2).toSet())
        assertEquals(drops(s, 2).toSet().size, drops(s, 2).size)
        assertEquals(1, s.paid.count { it.id == "kill:2" })
    }

    @Test fun c02_progressAndACorrectionTogetherEqualOneAfterTheOther() {
        // 3 h played, length 35 h -> 2 h; then one more hour AND a 1 h correction arrive in one update (a sync).
        fun start() = fresh(listOf(game(moment = Moment.BIG_SCREEN, hours = 3.0)), cls = "KNIGHT").also {
            it.set(it.item(2).copy(length = mine(35))); it.process(); it.set(it.item(2).copy(length = mine(2))); it.process()
        }
        val together = start(); together.set(together.item(2).copy(hoursPlayed = 4.0, length = mine(1))); together.process()
        val apart = start(); apart.set(apart.item(2).copy(hoursPlayed = 4.0)); apart.process(); apart.set(apart.item(2).copy(length = mine(1))); apart.process()
        assertEquals(boss(apart, 2).hp, boss(together, 2).hp)
        assertEquals(apart.st.claimed, together.st.claimed)
        assertEquals(apart.st.stable.bosses["2"]!!.rest, together.st.stable.bosses["2"]!!.rest, 1e-6)
    }

    @Test fun c02_anAudiobookLengthCorrectionIsNotListening() {
        // 600 min book, 400 left (200 listened). Listen (or you) corrects the total to 700 with the same 400 left.
        val book = Item(4, "Test Book", MediaType.AUDIOBOOK, Moment.CAR, Status.ACTIVE, totalMinutes = 600, minutesLeft = 400, addedAt = t0 - 30 * day)
        val s = fresh(listOf(book), cls = "KNIGHT")
        val before = boss(s, 4); val paid = s.paid.size
        s.set(s.item(4).copy(totalMinutes = 700)); s.process()
        val after = boss(s, 4)
        assertTrue("${before.hp} -> ${after.hp}", kotlin.math.abs(before.hp - after.hp) <= 1)
        assertEquals(before.maxHp, after.maxHp); assertEquals(paid, s.paid.size)
        // Real listening still hits: 50 minutes.
        s.set(s.item(4).copy(minutesLeft = 350)); s.process()
        assertTrue(boss(s, 4).hp < after.hp)
        // Listening and a correction in one update = one after the other.
        fun b() = fresh(listOf(book), cls = "KNIGHT")
        val together = b(); together.set(together.item(4).copy(totalMinutes = 700, minutesLeft = 350)); together.process()
        val apart = b(); apart.set(apart.item(4).copy(minutesLeft = 350)); apart.process(); apart.set(apart.item(4).copy(totalMinutes = 700)); apart.process()
        assertEquals(boss(apart, 4).hp, boss(together, 4).hp)
        assertEquals(apart.st.claimed, together.st.claimed)
        // A shorter correction (700 -> 500) after that: no burst either, and finishing pays once.
        together.set(together.item(4).copy(totalMinutes = 500)); together.process()
        assertTrue(kotlin.math.abs(boss(apart, 4).hp - boss(together, 4).hp) <= 1)
        together.set(together.item(4).copy(status = Status.FINISHED)); together.process()
        assertEquals(1, together.paid.count { it.id == "kill:4" })
        assertEquals(drops(together, 4).toSet().size, drops(together, 4).size)
    }

    @Test fun d338_aShorterLengthGrantsNoMilestoneCard_realChaptersStillDo() {
        // DEFERRED P5-11 prerequisite (design §3.3/AC3): a metadata change moves no milestone. The boss run anchors the
        // damage when the denominator changes (B20), and milestone cards judge that damage.
        val s = fresh(listOf(manga(ch = 0, total = 100)))
        repeat(20) { s.plus(1) }
        val cards = Cards.activateMilestones(Cards.activate(s.st, s.now), s.hero().bosses, s.items, s.now, from = s.now)
        val before = boss(s, 1)
        // The total is corrected from 100 to 40 chapters: 20/40 would read 50 %, but no chapter was read.
        s.set(s.item(1).copy(totalChapters = 40)); s.process()
        val after = boss(s, 1)
        assertTrue("${before.fraction} -> ${after.fraction}", kotlin.math.abs(before.fraction - after.fraction) < 0.02f)
        val none = Cards.milestones(cards, s.hero().bosses, s.items, s.now + 1, approved = true)
        assertTrue(none.cards.ents.isEmpty())
        // Real chapters after that still cross 25 % (one card, not the 50 % the new total alone would suggest).
        repeat(2) { s.plus(1) }
        val one = Cards.milestones(none, s.hero().bosses, s.items, s.now + 2, approved = true)
        assertEquals(listOf("q25"), one.cards.ents.values.map { it.kind })
    }

    @Test fun d338_closeout_metadataCorrection_productionActivationContract_endsInAValidBackup() {
        // ChatGPT D338 closeout: the same metadata check, run the way the app runs it: times after the owner's start
        // (MS_FROM), the book rolled out and started by Cards.round with this save's safety copy (startOk) and the default
        // start, every write through the ledger guard and Cards.note, and the final hero checked as a backup.
        val s = Sim(listOf(manga(ch = 0, total = 100)), st = hero(), now = Cards.MS_FROM + day).also { it.process(firstTime = true) }
        fun write(f: (RpgState) -> RpgState) { val b = s.st; s.st = Cards.note(Ledger.guard(b, f(b), s.now), s.now) }
        fun round() = write { Cards.round(it, s.hero().bosses, s.items, s.now, null, calm = false, startOk = true) }
        write { Cards.activate(it, s.now) }
        repeat(20) { s.plus(1) }
        round()
        assertEquals(Cards.MS_FROM, s.st.cards.msFrom)
        assertTrue(s.st.cards.ents.isEmpty())
        // The total is corrected from 100 to 40 chapters: 20/40 would read 50 %, but no chapter was read.
        s.hours(1); s.set(s.item(1).copy(totalChapters = 40)); s.process(); round()
        assertTrue(s.st.cards.ents.isEmpty())
        // Real chapters after that cross 25 % once (not 50 %), with one vault line.
        s.hours(1); repeat(2) { s.plus(1) }; round()
        assertEquals(listOf("q25"), s.st.cards.ents.values.map { it.kind })
        val e = s.st.cards.ents.values.single()
        assertTrue(e.at >= Cards.MS_FROM && e.id in s.st.claimed && s.st.stickers[e.card] == 1)
        assertEquals(1, s.st.vault.entries.count { it.reward == e.id })
        // A second round changes nothing (no second grant, no second line).
        s.hours(1); round()
        assertEquals(1, s.st.stickers[e.card]); assertEquals(1, s.st.vault.entries.count { it.reward == e.id })
        assertTrue(Cards.invariant(s.st))
        assertEquals(null, Cards.problem(s.st))
        val a = Ledger.audit(s.st)
        assertTrue("${a.diff} ${a.overPaid} ${a.unclaimed}", a.ok && a.overPaid.isEmpty() && a.unclaimed.isEmpty())
        val text = com.hobbies.tracker.backup.BackupFormat.encode(com.hobbies.tracker.backup.BackupFormat.make(emptyList(), emptyList(), s.st,
            com.hobbies.tracker.backup.PortableSettings(), true, "test", s.now))
        assertTrue(com.hobbies.tracker.backup.BackupCheck.inspect(text, true) is com.hobbies.tracker.backup.Inspection.Ok)
    }

    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
}

package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * P4-14b (D157, D158): favourite hobby +20 % and the Cozy switch. Runs the phone's own pure code (Rpg.hero, RewardRound,
 * Stable) on synthetic data at a fixed clock; [Sim.mark] does what RpgStore.mark does (one reward round, then the mark in
 * the same save).
 */
class P414bTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    inner class Sim(items: List<Item>, var st: RpgState, var now: Long = t0, var freezeOn: Boolean = true, var pause: Set<LocalDate> = emptySet()) {
        val items = items.toMutableList()
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L

        fun date(t: Long = now): LocalDate = java.time.Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        fun base() = Snapshot(items.toList(), logs.toList(), freezeOn, 0, pause, asOf = date())
        /** What Repository.snapshotNow gives the app: the hero's clock, saved days and Cozy days. */
        fun snap() = Rpg.streakView(base(), st, freezeOn, now)
        fun hero() = Rpg.hero(snap(), st, emptySet(), freezeOn, now)

        /** RpgStore.process without Android; [then] is added at the end of the same save (RpgStore.mark). */
        fun process(firstTime: Boolean = false, then: ((RpgState) -> RpgState)? = null) {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), freezeOn, now)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            st = then?.invoke(s) ?: s
        }

        fun mark(f: (RpgState, Long) -> RpgState) = process(then = { f(it, now) })
        fun favourite(m: Moment) = mark { s, t -> Stable.withFavourite(s, m, t) }
        fun cozy(on: Boolean) = mark { s, t -> Stable.withCozy(s, on, t) }

        fun plus(id: Long, process: Boolean = true) {
            val i = items.first { it.id == id }
            val (next, minutes) = when (i.type) {
                MediaType.MANGA -> i.copy(chapter = i.chapter + 1) to 6
                MediaType.GAME -> i.copy(hoursPlayed = i.hoursPlayed + 1) to 60
                MediaType.AUDIOBOOK -> i.copy(chapter = i.chapter + 1) to 30
                else -> i.copy(episode = i.episode + 1) to (i.episodeMinutes ?: 24)
            }
            items.replaceAll { if (it.id == id) next else it }
            logs += LogEntry(nextLog++, id, i.moment, i.type, now, minutes, 1.0, "PLUS")
            if (process) process()
        }

        fun days(n: Long) { now += n * day }
        fun reload() { st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), st)) }
        fun xpOf(id: Long) = st.stable.xp[id.toString()]?.xp ?: 0.0
    }

    private fun manga(id: Long = 1) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 5000, addedAt = t0 - 60 * day)
    private fun game(id: Long = 2, moment: Moment = Moment.DECK) = Item(id, "Test Game $id", MediaType.GAME, moment, Status.ACTIVE, hoursPlayed = 0.0, addedAt = t0 - 60 * day)
    private fun hero(cls: String = "MONK", back: Long = 0) = RpgState(heroClass = cls, name = "Test", startedAt = t0 - back * day, seed = 4242L, gold = 2000)

    private fun fresh(cls: String = "MONK", back: Long = 0, freezeOn: Boolean = true) =
        Sim(listOf(manga(), game()), hero(cls, back), freezeOn = freezeOn).also { it.process(firstTime = true) }

    // ------------------------------------------------------------------ AC 1: the update changes nothing

    @Test fun ac1_withoutMarks_everyClassKeepsItsExactOldRate_andTheFileHasNoNewKeys() {
        for (c in HeroClass.entries) {
            val s = fresh(c.name)
            for (m in Moment.entries) for (streak in listOf(0, 5)) {
                val st = s.st.copy(perks = mapOf(Perk.SCHOLAR.name to 2, Perk.FLAME.name to 1))
                val old = (if (m in c.bonusMoments) 1.2 else 1.0) * (1 + 0.05 * 2 + (if (streak >= 3) 0.05 else 0.0))
                assertEquals("${c.name} $m", old, Stable.rate(m, st, streak), 1e-12)
            }
            val text = json.encodeToString(RpgState.serializer(), s.st)
            listOf("\"favs\"", "\"looks\"", "\"modes\"").forEach { assertFalse("$it not written for ${c.name}", it in text) }
            assertFalse(Stable.cozyNow(s.st)); assertNull(Stable.favourite(s.st))
        }
    }

    @Test fun ac1_withoutMarks_theDayWalkAndStreakAreTheOldOnes() {
        val s = Sim(listOf(manga()), hero(back = 20), freezeOn = false)
        for (b in 20L downTo 11L) { s.now = t0 - b * day; s.plus(1, process = false) }
        s.now = t0; s.process()
        val h = s.hero()
        assertEquals(10, h.missedDays.size)
        assertEquals(s.base().pauseDays, s.snap().pauseDays) // no Cozy days added
    }

    // ------------------------------------------------------------------ AC 2/3: favourite hobby

    @Test fun ac2_pickKeepsBookedXp_andOnlyLaterMinutesOfTheFavouriteGetTheBonus() {
        val s = fresh("MONK") // Monk: +20 % on manga (QUICK)
        repeat(5) { s.plus(1) }; repeat(2) { s.plus(2) }
        val manga0 = s.xpOf(1); val game0 = s.xpOf(2)
        assertEquals(30 * 1.2, manga0, 1e-9); assertEquals(120.0, game0, 1e-9)
        val level0 = s.hero().level
        s.favourite(Moment.DECK)
        assertEquals("booked XP stays", manga0, s.xpOf(1), 1e-9); assertEquals(game0, s.xpOf(2), 1e-9)
        assertEquals(Moment.DECK, Stable.favourite(s.st))
        assertEquals("MONK", s.st.stable.favs.single().cls) // the class -> favourite mapping record
        s.plus(2); s.plus(1)
        assertEquals("deck minute now x1.2", game0 + 60 * 1.2, s.xpOf(2), 1e-9)
        assertEquals("manga minute now x1.0 (class bonus gone)", manga0 + 6.0, s.xpOf(1), 1e-9)
        assertTrue(s.hero().level >= level0)
        // A restart keeps it.
        s.reload(); s.process(); assertEquals(Moment.DECK, Stable.favourite(s.st))
    }

    @Test fun ac3_minutesLoggedBeforeThePick_areBookedAtTheOldRate() {
        val s = fresh("MONK")
        s.plus(1, process = false); s.plus(1, process = false) // 12 manga minutes not booked yet
        s.favourite(Moment.DECK)
        assertEquals("booked at the Monk rate before the mark", 12 * 1.2, s.xpOf(1), 1e-9)
    }

    @Test fun ac3_changingTheFavouriteAgain_andAnUnknownName() {
        val s = fresh("MAGE")
        s.favourite(Moment.BEDTIME); s.days(1); s.favourite(Moment.QUICK)
        assertEquals(Moment.QUICK, Stable.favourite(s.st)); assertEquals(2, s.st.stable.favs.size)
        val before = s.xpOf(1); s.plus(1); assertEquals(before + 6 * 1.2, s.xpOf(1), 1e-9)
        // Picking the same one again writes nothing.
        s.favourite(Moment.QUICK); assertEquals(2, s.st.stable.favs.size)
        // A name a later version wrote: the hero still reads, no favourite bonus, no class bonus either.
        val text = json.encodeToString(RpgState.serializer(), s.st).replace("\"moment\":\"QUICK\"", "\"moment\":\"GARDEN\"")
        val st = json.decodeFromString(RpgState.serializer(), text)
        assertNull(Stable.favourite(st))
        Moment.entries.forEach { assertEquals(1.0, Stable.rate(it, st, 0), 1e-12) }
    }

    @Test fun ac3_marksNeedASetUpHero_andTheSetUpKeepsThem() {
        val raw = hero()
        assertFalse(Stable.canMark(raw))
        assertEquals(raw, Stable.withFavourite(raw, Moment.DECK, t0))
        assertEquals(raw, Stable.withCozy(raw, true, t0))
        assertEquals(RpgState(), Stable.withFavourite(RpgState(), Moment.DECK, t0))
        // create -> first round -> favourite in the same save: the mark is there after the set-up and later rounds.
        val s = Sim(listOf(manga(), game()), hero())
        s.process(firstTime = true, then = { Stable.withFavourite(it, Moment.DECK, s.now) })
        assertEquals(Moment.DECK, Stable.favourite(s.st))
        s.process(); s.reload(); s.process()
        assertEquals(Moment.DECK, Stable.favourite(s.st))
        // A hero that somehow carries marks before its set-up keeps them through the migration.
        val pre = hero().copy(stable = StableRewards(favs = listOf(FavMark(t0, "DECK")), modes = listOf(ModeMark(t0, true)), looks = listOf(LookMark(t0, "MAGE"))))
        val mig = Stable.migrate(pre, Snapshot(emptyList(), emptyList()), true, t0 + hour)
        assertEquals(pre.stable.favs, mig.stable.favs); assertEquals(pre.stable.modes, mig.stable.modes); assertEquals(pre.stable.looks, mig.stable.looks)
    }

    @Test fun ac3_lookChangeIsRecorded_andChangesTheXpOnlyWhileNoFavourite() {
        val s = fresh("MONK")
        s.mark { st, t -> Stable.withLook(st, HeroClass.KNIGHT, t) }
        assertEquals("KNIGHT", s.st.heroClass); assertEquals("KNIGHT", s.st.stable.looks.single().cls)
        s.plus(2); assertEquals(60 * 1.2, s.xpOf(2), 1e-9) // Knight: Deck bonus (no favourite yet)
        s.favourite(Moment.QUICK)
        s.mark { st, t -> Stable.withLook(st, HeroClass.THIEF, t) }
        s.plus(2); assertEquals(60 * 1.2 + 60.0, s.xpOf(2), 1e-9) // favourite decides now
    }

    // ------------------------------------------------------------------ AC 4/5: Cozy

    /** Active every day for [active] days up to [quietFrom] days ago, then nothing. */
    private fun quietSim(freezeOn: Boolean): Sim {
        val s = Sim(listOf(manga()), hero(back = 12), freezeOn = freezeOn)
        for (b in 12L downTo 6L) { s.now = t0 - b * day; s.plus(1, process = b == 12L) }
        return s
    }

    @Test fun ac4_cozyQuietDaysCostNothing_useNoFreeze_andKeepTheStreak_fromTheSwitchOnDay() {
        // Adventure on the same history: 5 quiet days (5..1 days ago) are missed or frozen.
        val adv = quietSim(freezeOn = true).also { it.now = t0; it.process() }
        val advHero = adv.hero()
        assertEquals("the free weekly freeze saves one, the rest are missed", 4, advHero.missedDays.size)

        // Cozy switched on in the evening of the first quiet day (5 days ago, 20:00).
        val s = quietSim(freezeOn = true)
        s.now = t0 - 5 * day + 8 * hour; s.cozy(true)
        s.now = t0; s.process()
        val h = s.hero()
        assertTrue("no missed day from the switch-on day", h.missedDays.isEmpty())
        assertEquals(100, h.hp)
        assertTrue("XP: nothing owed", h.xp >= advHero.xp)
        assertTrue("no freeze used (no saved days)", s.snap().savedDays.isEmpty())
        assertFalse("Adventure did use the free freeze", adv.snap().savedDays.isEmpty())
        assertEquals("the streak keeps going (7 active days)", 7, s.snap().currentStreak)
        assertFalse(h.homeDamaged)
    }

    @Test fun ac4_daysBeforeTheSwitchOnKeepTheirPenalty() {
        val s = quietSim(freezeOn = false)
        s.now = t0 - 2 * day + hour; s.process() // quiet days 5, 4, 3 ago are settled as missed
        val missedBefore = s.hero().missedDays
        assertEquals(3, missedBefore.size)
        s.cozy(true) // 2 days ago
        s.now = t0; s.process()
        assertEquals("earlier misses stay exactly", missedBefore, s.hero().missedDays)
    }

    @Test fun ac5_cozyOffCountsFromTheNextDay_andManyTogglesAreOne() {
        val s = quietSim(freezeOn = false)
        s.now = t0 - 5 * day + hour; s.cozy(true)
        // Off on the day 3 ago (that day is still cozy), many toggles that day.
        s.now = t0 - 3 * day + hour
        repeat(7) { s.cozy(false); s.cozy(true) }; s.cozy(false)
        s.now = t0; s.process()
        assertEquals(listOf(s.date(t0 - 2 * day), s.date(t0 - day)), s.hero().missedDays)
        assertFalse(Stable.cozyNow(s.st))
    }

    @Test fun ac5_hundredsOfTogglesNeverReviveOldPenalties_andStampsNeverGoBack() {
        val s = quietSim(freezeOn = false)
        s.now = t0 - 5 * day + hour; s.cozy(true)
        s.now = t0 - 5 * day + 2 * hour
        repeat(150) { s.cozy(false); s.cozy(true) }
        assertEquals(301, s.st.stable.modes.size) // never trimmed
        s.now = t0; s.process()
        assertTrue(s.hero().missedDays.isEmpty())
        // The phone clock set back 10 days: the new mark is stamped at the latest earlier mark, never before it.
        val last = s.st.stable.modes.last().at
        s.now = t0 - 10 * day; s.cozy(false)
        assertTrue("never before the last mark (here: today's settled round)", s.st.stable.modes.last().at >= last && s.st.stable.modes.last().at >= s.date(t0).atTime(4, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli())
        s.now = t0; s.process()
        assertTrue("the settled cozy days stay forgiven", s.hero().missedDays.none { it.isBefore(s.date(last)) })
    }

    @Test fun cozyDays_followTheHerosGameDay_0400Rule() {
        // Switched on at 02:00: that moment still belongs to the game day before (04:00 rule).
        val s = quietSim(freezeOn = false)
        val twoAm = java.time.LocalDate.ofEpochDay(s.date(t0 - 4 * day).toEpochDay()).atTime(2, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        s.now = twoAm; s.cozy(true)
        s.now = t0; s.process()
        // Game day of 02:00 is the day before: 5 days ago is cozy too.
        assertTrue(s.hero().missedDays.isEmpty())
    }

    @Test fun ac5_clockSetBack_beforeAnyMark_cantForgiveSettledDays() {
        // Review round 1 (A-F3 / B-B4): no marks yet, quiet days 5..1 ago settled as missed by today's round.
        val s = quietSim(freezeOn = false)
        s.now = t0; s.process()
        val missed = s.hero().missedDays
        assertEquals(5, missed.size)
        // The phone clock set back 5 days, then Cozy switched on for the first time.
        s.now = t0 - 5 * day; s.cozy(true)
        assertTrue("stamped no earlier than today's settled round", s.st.stable.modes.single().at >= s.date(t0).atTime(4, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli())
        s.now = t0 + hour; s.process()
        assertEquals("the settled misses stay", missed, s.hero().missedDays)
        // Off, clock back, on again: still nothing earlier is forgiven.
        s.cozy(false); s.now = t0 - 3 * day; s.cozy(true); s.now = t0 + 2 * hour; s.process()
        assertEquals(missed, s.hero().missedDays)
    }

    @Test fun ac5_cozyDayFollowsAZoneChange() {
        // Moved to Auckland (UTC+13) on day D at 12:00 UTC; Cozy on at 20:00 UTC = 09:00 next day in Auckland.
        val st = fresh("MONK").st
        val d = t0 - 3 * day
        val clock = com.hobbies.tracker.data.DayClock(listOf(com.hobbies.tracker.data.ZoneMark(0, "UTC"), com.hobbies.tracker.data.ZoneMark(d, "Pacific/Auckland")), 0, ZoneId.of("UTC"))
        val on = st.copy(stable = st.stable.copy(modes = listOf(ModeMark(d + 8 * hour, true))))
        val days = Stable.cozyDays(on, clock.gameDay(t0 - 10 * day), clock.gameDay(t0), clock::gameDay)
        val dayD = java.time.Instant.ofEpochMilli(d).atZone(ZoneId.of("UTC")).toLocalDate()
        assertFalse("day D (UTC) is not cozy", dayD in days)
        assertTrue("the Auckland day of the switch is cozy", dayD.plusDays(1) in days)
    }

    /**
     * ChatGPT closeout F02: the phone clock set back, then a new time zone adopted by the real reward round
     * (RewardRound.prepare -> Stable.upToDate -> adoptDayRules). The zone mark must not land before the Cozy marks: their
     * game days, and so every settled day's HP, XP and freeze use, stay exactly as they were.
     */
    private fun rollbackThenZone(markAt: Long, cozyOn: Boolean, newZone: String) {
        val s = quietSim(freezeOn = true) // quiet days 5..1 ago (UTC)
        s.now = markAt; s.cozy(cozyOn)
        s.now = t0; s.process()
        val before = s.hero()
        val beforeDays = Stable.cozyDays(s.st, s.date(t0 - 12 * day), s.date(t0), Stable.clockOf(s.st, ZoneId.of("UTC"))::gameDay)
        // Clock set back 6 days while in the new zone: the next reward round adopts the zone.
        TimeZone.setDefault(TimeZone.getTimeZone(newZone))
        s.now = t0 - 6 * day; s.process()
        val zoneMark = s.st.stable.zones.last()
        assertEquals(newZone, zoneMark.zone)
        assertTrue("the zone mark comes after the last Cozy mark", zoneMark.from > s.st.stable.modes.last().at)
        // Back to the right time, still in the new zone.
        s.now = t0; s.process()
        val after = s.hero()
        val clock = Stable.clockOf(s.st, ZoneId.of(newZone))
        val utcDay = { t: Long -> java.time.Instant.ofEpochMilli(t).atZone(ZoneId.of("UTC")).toLocalDate() }
        val afterDays = Stable.cozyDays(s.st, utcDay(t0 - 12 * day), clock.gameDay(t0), clock::gameDay)
        assertEquals("the same cozy days", beforeDays, afterDays.filter { !it.isAfter(utcDay(t0)) }.toSet())
        assertEquals("the same missed days", before.missedDays, after.missedDays)
        assertEquals("the same HP", before.hp, after.hp)
        assertEquals("the same XP", before.xp, after.xp)
        assertEquals("the same freezes", before.freezesLeft, after.freezesLeft)
        assertEquals("the same streak", before.streak, after.streak)
    }

    @Test fun closeoutF02_rollbackThenZoneEast_cantReviveAForgivenDay() =
        // Cozy on at 23:00 UTC five days ago (game day -5); in Auckland that moment is the next day.
        rollbackThenZone(t0 - 5 * day + 11 * hour, true, "Pacific/Auckland")

    @Test fun closeoutF02_rollbackThenZoneWest_cantForgiveASettledDay() =
        // Cozy on at 05:00 UTC two days ago (game day -2); in Los Angeles that moment is the day before (day -3, settled).
        rollbackThenZone(t0 - 2 * day - 7 * hour, true, "America/Los_Angeles")

    @Test fun ac3_koboFavourite_onlyKoboGetsTheBonus() {
        val s = fresh("MONK")
        s.favourite(Moment.KOBO)
        Moment.entries.forEach { m -> assertEquals("$m", if (m == Moment.KOBO) 1.2 else 1.0, Stable.rate(m, s.st, 0), 1e-12) }
        val before = s.xpOf(1); s.plus(1); assertEquals("manga at x1.0", before + 6.0, s.xpOf(1), 1e-9)
    }

    @Test fun ac8_sync_theHeroRowCarriesTheMarks_andAReplaceKeepsTheLocalOnesInTheKeptCopy() {
        val s = fresh("MONK")
        s.favourite(Moment.DECK); s.cozy(true)
        // The online hero row is the hero JSON without the ledger (RpgStore.cloudJson -> Ledger.forCloud).
        val row = json.encodeToString(RpgState.serializer(), Ledger.forCloud(s.st))
        val back = json.decodeFromString(RpgState.serializer(), row)
        assertEquals(s.st.stable.favs, back.stable.favs); assertEquals(s.st.stable.modes, back.stable.modes)
        // P7-04a (D532): an older own upload arriving later is only noted on the writer phone (SyncEngine); the merge path is
        // retired. Taken over through the contract (handover), the online marks come as one set with the claims, and the
        // phone's marks are in the checked kept copy first (never lost).
        val older = s.st.copy(stable = s.st.stable.copy(favs = emptyList(), modes = emptyList()))
        val d = TestReplace.book(s.st, older)
        assertTrue(d.ok)
        assertEquals(older.stable.favs, d.state.stable.favs); assertEquals(older.stable.modes, d.state.stable.modes)
        assertEquals(s.st.stable.favs, d.kept!!.stable.favs); assertEquals(s.st.stable.modes, d.kept!!.stable.modes)
        // Recovering an older online hero (no marks) on a phone: Adventure and the class rule, as before.
        val rec = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), older))
        assertFalse(Stable.cozyNow(rec)); assertNull(Stable.favourite(rec))
    }

    // ------------------------------------------------------------------ AC 6: backups

    @Test fun ac6_backupFormat15RoundTripsTheMarks_andAnOlderReaderRefuses() {
        val s = fresh("MONK")
        s.favourite(Moment.DECK); s.cozy(true); s.mark { st, t -> Stable.withLook(st, HeroClass.MAGE, t) }
        val d = BackupFormat.make(s.items, s.logs, s.st, PortableSettings(), true, "p414b", t0)
        assertEquals(33, d.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17
        val text = BackupFormat.encode(d)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        val back = BackupFormat.decodeHero(ok.data.rpg!!)
        assertEquals(s.st.stable.favs, back.stable.favs); assertEquals(s.st.stable.modes, back.stable.modes); assertEquals(s.st.stable.looks, back.stable.looks)
        assertEquals(json.encodeToString(RpgState.serializer(), s.st), json.encodeToString(RpgState.serializer(), back))
        val old = BackupCheck.inspect(text, true, current = 14)
        assertTrue(old is Inspection.Problem && old.reason.contains("newer version"))
    }

    @Test fun ac7_ledgerStaysBalanced_afterPicksAndSwitches() {
        val s = fresh("MONK")
        repeat(3) { s.plus(1) }
        s.favourite(Moment.DECK); s.cozy(true); s.plus(2); s.cozy(false); s.favourite(Moment.QUICK); s.plus(1)
        val a = Ledger.audit(s.st)
        assertTrue("ledger audit: $a", a.ok)
    }
}

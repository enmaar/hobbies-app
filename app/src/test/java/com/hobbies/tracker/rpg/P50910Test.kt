package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.story.StoryRules
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.ZoneId
import java.util.TimeZone

/**
 * P5-09 (lifecycle, memorial, sanctuary; D218) + P5-10 (expeditions, relationships; D219, owner card D224 A) on synthetic
 * data through the real reward round (RewardRound.prepare / pay, then [Companions.round] as the store runs it). Made-up
 * titles only.
 */
class P50910Test {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun manga(id: Long, moment: Moment = Moment.QUICK, type: MediaType = MediaType.MANGA) =
        Item(id, "Made-up Title $id", type, moment, Status.ACTIVE, chapter = 10, totalChapters = 5000, addedAt = t0 - 60 * day, startedAt = t0 - 30 * day)

    inner class Sim(vararg start: Item) {
        var now = t0
        val items = start.toMutableList()
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 3 * day, seed = 4242L, gold = 0)
        var copyOk = true
        val paid = mutableListOf<RpgEvent>()
        fun snap() = Rpg.streakView(Snapshot(items.toList(), logs.toList(), true, 0, emptySet(),
            asOf = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()), st, true, now)
        fun process(firstTime: Boolean = false): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            paid += ev
            st = Companions.round(s, items.toList(), now, copyOk)
            return ev
        }
        fun log(id: Long, at: Long = now, kind: String = "PLUS", units: Double = 1.0, minutes: Int = 6): Long {
            val i = items.first { it.id == id }
            logs += LogEntry(nextLog, id, i.moment, i.type, at, minutes, units, kind)
            return nextLog++
        }
        fun undo(logId: Long) { logs.removeAll { it.id == logId }; process() }
        fun later(ms: Long) { now += ms }
        fun set(i: Item) { items.replaceAll { if (it.id == i.id) i else it } }
        fun item(id: Long) = items.first { it.id == id }
        fun c(id: Long) = st.stable.companions[id.toString()]!!
        fun exps() = paid.filter { Expeditions.isExp(it.id) }
        fun reload() { st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), st)) }
        /** Migrated, companions rolled out, gifts stamped (next game day), and moved past that stamp. */
        fun ready(): Sim { process(firstTime = true); process(); process(); now = st.stable.giftsFrom + min; process(); return this }
    }

    private fun abandon(s: Sim, id: Long) = s.set(s.item(id).copy(status = Status.ON_HOLD, shelf = Shelf.ABANDONED))
    private fun resume(s: Sim, id: Long) = s.set(s.item(id).copy(status = Status.ACTIVE, shelf = null))

    // ------------------------------------------------------------------ P5-09 lifecycle

    @Test fun fall_onlyByConfirm_once_sameIdsAndNoNumberChanges() {
        val s = Sim(manga(1)).ready()
        val gold = s.st.gold; val claims = s.st.claimed
        abandon(s, 1); s.process()
        // Abandoned without a confirm (sync, web, or the phone before the dialog): the companion waits, never dies.
        assertFalse(Companions.fallen(s.c(1)))
        assertEquals(Companions.Where.WAITING, Companions.where(s.c(1), s.item(1)))
        assertEquals(1, Companions.waiting(s.st.stable, s.items).size)
        val f = Companions.fall(s.st.stable, 1, s.now)!!
        s.st = s.st.copy(stable = f)
        assertEquals(listOf("cml:1:1"), s.c(1).life.map { it.id })
        assertTrue(Ids.isNewKindId("cml:1:1"))
        assertNull("a second confirm makes no second fall", Companions.fall(s.st.stable, 1, s.now + min))
        assertNull(Companions.problem(s.st.stable))
        repeat(3) { s.later(day); s.process() }
        assertEquals("days passing while abandoned change nothing", 1, s.c(1).life.size)
        assertEquals(Companions.Where.MEMORIAL, Companions.where(s.c(1), s.item(1)))
        assertEquals(1, Companions.memorial(s.st.stable, s.items).size)
        assertEquals(gold, s.st.gold); assertEquals(claims, s.st.claimed)
        assertEquals("cmp:1", s.c(1).id)
    }

    @Test fun resume_revivesSameCompanion_memorialStays_secondCycleNoDuplicate() {
        val s = Sim(manga(1)).ready()
        val id0 = s.c(1).id; val seed0 = s.c(1).seed
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        s.later(hour); resume(s, 1); s.process()
        assertEquals(listOf(Companions.FELL, Companions.REVIVED), s.c(1).life.map { it.kind })
        assertEquals("cml:1:2", s.c(1).life[1].id)
        assertFalse(Companions.fallen(s.c(1)))
        assertEquals(id0, s.c(1).id); assertEquals(seed0, s.c(1).seed)
        assertEquals(Companions.Where.HERO, Companions.where(s.c(1), s.item(1)))
        assertEquals("the memorial entry stays after the revival", 1, Companions.memorial(s.st.stable, s.items).size)
        s.process(); s.process()
        assertEquals("rounds after the revival change nothing", 2, s.c(1).life.size)
        // A second abandon/resume adds events 3 and 4: still one companion, one memorial row.
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        s.later(hour); resume(s, 1); s.process()
        assertEquals(listOf("cml:1:1", "cml:1:2", "cml:1:3", "cml:1:4"), s.c(1).life.map { it.id })
        assertEquals(1, s.st.stable.companions.size)
        assertEquals(1, Companions.memorial(s.st.stable, s.items).size)
        assertNull(Companions.problem(s.st.stable))
    }

    @Test fun resumeInsideUndoWindow_isTheUndo_noMemorial() {
        val s = Sim(manga(1)).ready()
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        s.later(2 * min); resume(s, 1); s.process()
        assertEquals(1, s.c(1).life.size)
        assertTrue(s.c(1).life[0].undone)
        assertFalse(Companions.fallen(s.c(1)))
        assertTrue(Companions.memorial(s.st.stable, s.items).isEmpty())
        assertNull(Companions.problem(s.st.stable))
        // A later real fall gets the next ordinal.
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        assertEquals("cml:1:2", s.c(1).life.last().id)
        assertNull(Companions.problem(s.st.stable))
    }

    @Test fun somedayOrPausedNeverChangesACompanion() {
        val s = Sim(manga(1)).ready()
        val before = s.c(1)
        s.set(s.item(1).copy(status = Status.ON_HOLD, shelf = null)) // paused
        repeat(5) { s.later(day); s.process() }
        s.set(s.item(1).copy(status = Status.ON_HOLD, shelf = Shelf.SOMEDAY))
        repeat(5) { s.later(day); s.process() }
        assertEquals(before, s.c(1))
    }

    @Test fun finishAfterFall_revivesIntoSanctuary() {
        val s = Sim(manga(1)).ready()
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        s.later(hour); s.set(s.item(1).copy(status = Status.FINISHED, shelf = null, finishedAt = s.now)); s.process()
        assertFalse(Companions.fallen(s.c(1)))
        assertEquals(Companions.Where.SANCTUARY, Companions.where(s.c(1), s.item(1)))
    }

    @Test fun storyScenes_firstFallAndFirstRevival_undoneFallWithdrawn() {
        val s = Sim(manga(1)).ready()
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        var t = StoryRules.triggers(s.st).filter { it.kind.startsWith("c") }
        assertEquals(listOf("sent:cfell:1"), t.map { it.entId })
        assertTrue(t.all { it.live && it.cls == StoryRules.SCENE })
        s.later(min); resume(s, 1); s.process()
        t = StoryRules.triggers(s.st).filter { it.kind.startsWith("c") }
        assertEquals("an undone fall's scene is withdrawn", listOf(false), t.map { it.live })
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        s.later(hour); resume(s, 1); s.process()
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        s.later(hour); resume(s, 1); s.process()
        t = StoryRules.triggers(s.st).filter { it.kind.startsWith("c") }
        assertEquals("repeats reuse the same two scene ids", setOf("sent:cfell:1", "sent:crise:1"), t.map { it.entId }.toSet())
        assertEquals(2, t.size)
        assertTrue(t.all { it.live })
    }

    @Test fun problem_refusesBrokenLifeAndGifts() {
        val s = Sim(manga(1)).ready()
        val sr = s.st.stable
        val c = s.c(1)
        fun with(life: List<CompanionLife>) = sr.copy(companions = sr.companions + ("1" to c.copy(life = life)))
        assertNotNull(Companions.problem(with(listOf(CompanionLife("cml:1:2", Companions.FELL, 1)))))
        assertNotNull(Companions.problem(with(listOf(CompanionLife("cml:1:1", "eaten", 1)))))
        assertNotNull(Companions.problem(with(listOf(CompanionLife("cml:1:1", Companions.REVIVED, 1)))))
        assertNotNull(Companions.problem(with(listOf(CompanionLife("cml:1:1", Companions.FELL, 1), CompanionLife("cml:1:2", Companions.FELL, 2)))))
        assertNotNull(Companions.problem(with(listOf(CompanionLife("cml:1:1", Companions.FELL, 1), CompanionLife("cml:1:2", Companions.REVIVED, 2, undone = true)))))
        assertNotNull(Companions.problem(with(listOf(CompanionLife("cml:2:1", Companions.FELL, 1)))))
        assertNull(Companions.problem(with(listOf(CompanionLife("cml:1:1", Companions.FELL, 1, undone = true), CompanionLife("cml:1:2", Companions.FELL, 2)))))
        assertNotNull(Companions.problem(sr.copy(giftsFrom = -1)))
        assertNotNull(Companions.problem(sr.copy(companions = emptyMap(), companionsFrom = 0, giftsFrom = 5)))
    }

    @Test fun backupRoundTrip_keepsLifeAndGiftsExactly() {
        val s = Sim(manga(1)).ready()
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        val back = BackupFormat.decodeHero(json.encodeToJsonElement(RpgState.serializer(), s.st))
        assertEquals(s.st.stable.companions, back.stable.companions)
        assertEquals(s.st.stable.giftsFrom, back.stable.giftsFrom)
        assertNull(Companions.problem(back.stable))
    }

    // ------------------------------------------------------------------ P5-10 expeditions

    @Test fun giftsStamp_nextGameDayOnce_onlyWithCopy_neverMoved() {
        val s = Sim(manga(1))
        s.copyOk = false
        s.process(firstTime = true); s.process()
        assertEquals(0L, s.st.stable.giftsFrom)
        s.copyOk = true
        s.process() // rollout
        assertEquals("not in the rollout round itself", 0L, s.st.stable.giftsFrom)
        s.process()
        val expect = java.time.LocalDate.of(2026, 12, 1).atTime(4, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals(expect, s.st.stable.giftsFrom)
        s.later(3 * day); s.process()
        assertEquals(expect, s.st.stable.giftsFrom)
    }

    @Test fun onlyGenuineLogs_beforeStampNothing_capTwoADay_noNewCurrency() {
        val s = Sim(manga(1))
        s.process(firstTime = true); s.process(); s.process()
        // Logs before the stamp never pay (rule 5).
        repeat(10) { s.log(1); s.later(min) }
        s.process()
        assertTrue(s.exps().isEmpty())
        s.now = s.st.stable.giftsFrom + min; s.process()
        // FINISH / SYNC logs, app opens (rounds) and time passing start nothing.
        s.log(1, kind = "FINISH"); s.log(1, kind = "SYNC"); repeat(5) { s.process(); s.later(hour) }
        assertTrue(s.exps().isEmpty())
        // 30 genuine logs over one game day: at most 2 gifts.
        s.now = s.st.stable.giftsFrom + day + min
        repeat(30) { s.log(1); s.later(min); s.process() }
        val today = s.exps()
        assertTrue("some expeditions happen", today.isNotEmpty())
        assertTrue("cap 2", today.size <= Expeditions.DAILY_CAP)
        assertTrue(today.all { it.kind == Expeditions.KIND && it.freezes == 0 && it.pull == null && it.gold in 0..60 && it.shards in 0..2 })
        assertTrue(Ledger.audit(s.st).let { it.ok && it.overPaid.isEmpty() })
        assertTrue(s.st.ledger.entries.filter { Expeditions.isExp(it.ref) }.all { it.cls == Ledger.COMPANION })
    }

    @Test fun deterministic_andUndoRedoSameOutcome() {
        // Find a log id that rolls a gold gift, so the frozen-gold path is exercised.
        val s = Sim(manga(1)).ready()
        var lid = -1L
        for (k in 0 until 40) {
            val id = s.log(1); s.later(min); s.process()
            if (s.exps().any { it.id == "exp:$id" && it.gold > 0 }) { lid = id; break }
            s.later(day)
        }
        assertTrue(lid > 0)
        val first = s.exps().first { it.id == "exp:$lid" }
        val gold0 = s.st.gold
        s.later(min); s.undo(lid)
        // Undo takes back every surprise of that log (its crit / chest too), the expedition gift included.
        val ofLog = s.paid.filter { it.id.substringAfter(':') == lid.toString() }.distinctBy { it.id }.sumOf { it.gold }
        assertTrue(first.gold > 0)
        assertEquals("Undo takes the gift back", gold0 - ofLog, s.st.gold)
        assertFalse("exp:$lid" in s.st.claimed)
        s.later(min); s.log(1); s.later(min); s.process()
        assertEquals("redo: the same gift again (same id, same gold)", gold0, s.st.gold)
        assertTrue("exp:$lid" in s.st.claimed)
        assertEquals(2, s.exps().count { it.id == "exp:$lid" })
        assertTrue(Ledger.audit(s.st).let { it.ok && it.overPaid.isEmpty() })
        // The roll depends on (hero seed, log id) only: another hero seed rolls differently somewhere in 50 logs.
        assertTrue((1L..50L).any { Expeditions.roll(4242L, it) != Expeditions.roll(4243L, it) })
    }

    @Test fun fallenCompanionGoesNowhere_otherTitlesStillDo() {
        val s = Sim(manga(1), manga(2, Moment.DECK, MediaType.GAME)).ready()
        abandon(s, 1); s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        repeat(20) { s.log(1); s.later(min); s.process() }
        assertTrue(s.exps().isEmpty())
    }

    @Test fun keepsakesDerivedFromClaims_relationshipsCosmetic() {
        val s = Sim(manga(1), manga(2), manga(3, Moment.DECK, MediaType.GAME)).ready()
        repeat(12) { repeat(6) { s.log(1); s.later(min); s.process() }; s.later(day) }
        val keeps = Expeditions.keepsakes(s.st)
        assertTrue("keepsakes (zero-value gifts) are really paid", keeps.isNotEmpty())
        assertEquals(s.exps().count { it.gold == 0 && it.shards == 0 }, keeps.size)
        assertEquals(s.st.claimed.count { Expeditions.isExp(it) }, Expeditions.trips(s.st))
        val with = Companions.withHero(s.st.stable, s.items)
        val f1 = Expeditions.friends(s.c(1), with).map { it.item }
        assertEquals(listOf(2L), f1)
        assertTrue(Expeditions.friends(s.c(3), with).isEmpty())
        // Reading friends and keepsakes changes nothing.
        val before = s.st
        Expeditions.friends(s.c(2), with); Expeditions.keepsakes(s.st)
        assertEquals(before, s.st)
    }

    @Test fun saveReloadNeverPaysTwice() {
        val s = Sim(manga(1)).ready()
        repeat(10) { s.log(1); s.later(min); s.process() }
        val n = s.exps().size
        val gold = s.st.gold
        s.reload(); repeat(3) { s.process() }
        assertEquals(n, s.exps().size)
        assertEquals(gold, s.st.gold)
    }

    @Test fun staleRoundNeverJudgesAFallWrittenAfterItsRead_tickOrderNotClock() {
        // ChatGPT F03: the order comes from the hero book's counter (no wall clock, no five-minute guess).
        val book = HeroBook(kotlin.io.path.createTempDirectory("p50910tick").toFile())
        val s = Sim(manga(1)).ready()
        val roundRead = book.readTick()              // a round starts reading the titles
        val stale = s.items.toList()                 // still Now: read before the owner's confirm
        abandon(s, 1)
        s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!); book.noteLife()   // confirm, same millisecond
        val settle = book.lifeReadAfter(roundRead)
        assertFalse("a round that read before the fall never judges it", settle)
        // Even with identical timestamps and even a day later on the clock, that delayed round leaves the fall alone.
        for (at in listOf(s.now, s.now + day)) {
            val after = Companions.round(s.st, stale, at, true, settle = settle)
            assertEquals(listOf(Companions.FELL), after.stable.companions["1"]!!.life.map { it.kind })
            assertFalse(after.stable.companions["1"]!!.life[0].undone)
        }
        // The next round reads after the fall: it judges it (still abandoned: nothing changes).
        val next = book.readTick()
        assertTrue(book.lifeReadAfter(next))
        assertEquals(s.st.stable.companions, Companions.round(s.st, s.items.toList(), s.now, true, settle = true).stable.companions)
        // A clock set back a day after the fall, then a resume: a revival stamped no earlier than the fall (never an Undo,
        // never stuck), and the save still passes its own check.
        val resumed = s.items.map { if (it.id == 1L) it.copy(status = Status.ACTIVE, shelf = null) else it }
        val back = Companions.round(s.st, resumed, s.now - day, true, settle = true)
        val life = back.stable.companions["1"]!!.life
        assertEquals(listOf(Companions.FELL, Companions.REVIVED), life.map { it.kind })
        assertFalse(life[0].undone)
        assertTrue(life[1].at >= life[0].at)
        assertNull(Companions.problem(back.stable))
    }

    @Test fun lifeChanged_marksOnlyLifeWrites() {
        // The store orders a write against the rounds' reads exactly when this is true (RpgStore.changeCompanions).
        val s = Sim(manga(1)).ready()
        val a = s.st.stable
        assertFalse(Companions.lifeChanged(a, a))
        assertFalse(Companions.lifeChanged(a, a.copy(companions = a.companions + ("1" to s.c(1).copy(name = "Pip")))))
        assertTrue(Companions.lifeChanged(a, Companions.fall(a, 1, s.now)!!))
    }

    @Test fun concurrentResume_beforeTheNextRound_isTheUndo_identicalTimestamp() {
        // ChatGPT F03: the confirm wrote the fall, the owner resumed at once (same millisecond); the next round reads after
        // both and undoes the fall (no memorial), exactly once.
        val s = Sim(manga(1)).ready()
        abandon(s, 1)
        s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, s.now)!!)
        resume(s, 1)
        val a = Companions.round(s.st, s.items.toList(), s.now, true, settle = true)
        assertEquals(listOf(true), a.stable.companions["1"]!!.life.map { it.undone })
        assertEquals(a, Companions.round(a, s.items.toList(), s.now, true, settle = true))
        assertTrue(Companions.memorial(a.stable, s.items).isEmpty())
    }

    @Test fun giftsStampNeverBeforeTheRollout_clockSetBack_backupStillPasses() {
        val s = Sim(manga(1))
        s.process(firstTime = true)
        while (s.st.stable.companionsFrom == 0L) s.process() // rollout at t0 (12:00)
        val from = s.st.stable.companionsFrom
        assertTrue(from > 0 && s.st.stable.giftsFrom == 0L)
        s.now = t0 - 10 * hour // clock set back to 02:00 the same day
        s.process()
        assertTrue(s.st.stable.giftsFrom >= from)
        assertNull(Companions.problem(s.st.stable))
    }

    @Test fun capResetsNextGameDay_andFrozenGoldIgnoresALaterPerk() {
        val s = Sim(manga(1)).ready()
        repeat(15) { s.log(1); s.later(min); s.process() }
        val day1 = s.exps().size
        assertTrue(day1 in 1..Expeditions.DAILY_CAP)
        s.later(day); repeat(15) { s.log(1); s.later(min); s.process() }
        assertTrue("the next game day has its own cap", s.exps().size > day1)
        // A gold gift, then Undo, a Treasure perk, redo: the redo pays the frozen amount, never more.
        var lid = -1L
        for (k in 0 until 60) {
            s.later(day)
            val id = s.log(1); s.later(min); s.process()
            if (s.exps().any { it.id == "exp:$id" && it.gold > 0 }) { lid = id; break }
        }
        assertTrue(lid > 0)
        val first = s.exps().last { it.id == "exp:$lid" }.gold
        s.later(min); s.undo(lid)
        s.st = s.st.copy(perks = mapOf(Perk.TREASURE.name to 3))
        s.later(min); s.log(1); s.later(min); s.process()
        assertEquals(first, s.exps().last { it.id == "exp:$lid" }.gold)
    }

    @Test fun redoAcross0400_reusesTheSameExpedition() {
        val s = Sim(manga(1)).ready()
        // Find a log just before 04:00 that rolls a gift, on some day.
        var lid = -1L
        var d = 1L
        while (lid < 0 && d < 80) {
            s.now = java.time.LocalDate.of(2026, 12, 1).plusDays(d).atTime(3, 58).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
            val id = s.log(1); s.process()
            if (s.exps().any { it.id == "exp:$id" }) lid = id
            d++
        }
        assertTrue(lid > 0)
        val n = s.exps().size
        s.later(min); s.undo(lid)
        assertFalse("exp:$lid" in s.st.claimed)
        s.later(2 * min); s.log(1); s.process() // 04:01: a redo across the reset
        assertTrue("exp:$lid" in s.st.claimed)
        assertEquals(n + 1, s.exps().size)
        assertTrue(Ledger.audit(s.st).let { it.ok && it.overPaid.isEmpty() })
    }

    /** The node-free simulation for the report (D224 numbers): average gift value per game day at 1..8 genuine logs. */
    @Test fun simulation_printsDailyGiftNumbers() {
        val seeds = 200
        val out = StringBuilder("P5-10 simulation (rule ${Expeditions.RULE}, chance ${Expeditions.CHANCE}, cap ${Expeditions.DAILY_CAP}):\n")
        for (logs in listOf(1, 2, 3, 5, 8)) {
            var gold = 0L; var shards = 0L; var keeps = 0L; var gifts = 0L
            for (seed in 1..seeds) for (d in 0 until 30) {
                var n = 0
                for (k in 0 until logs) {
                    if (n >= Expeditions.DAILY_CAP) break
                    val g = Expeditions.roll(seed.toLong(), (d * 100 + k + 1).toLong()) ?: continue
                    n++; gifts++; gold += g.gold; shards += g.shards; if (g.kind == Expeditions.GiftKind.KEEPSAKE) keeps++
                }
            }
            val days = seeds * 30.0
            out.append("  $logs logs/day: ${"%.2f".format(gifts / days)} gifts, ${"%.1f".format(gold / days)} gold, ${"%.2f".format(shards / days)} gear pieces, ${"%.2f".format(keeps / days)} keepsakes a day\n")
            assertTrue(gifts / days <= Expeditions.DAILY_CAP)
            assertTrue("gold stays small: under 40 a day", gold / days < 40)
        }
        println(out)
    }

    // ------------------------------------------------------------------ ChatGPT closeout (F01, F02, F04, F07)

    private fun stamped(): Sim = Sim(manga(1), manga(2, Moment.CAR, MediaType.AUDIOBOOK)).ready()

    @Test fun f01_onlineReplace_neverLowersOrResetsTheStamp() {
        val s = stamped()
        val mine = s.st.stable
        assertTrue(mine.giftsFrom > 0)
        // An older online copy of the same hero (from before the stamp): the phone's stamp stays.
        val older = mine.copy(giftsFrom = 0L)
        assertEquals(mine.giftsFrom, Companions.forReplace(mine, older).giftsFrom)
        // An online copy with another (later) stamp on the same rollout: the phone's stays (never moved).
        assertEquals(mine.giftsFrom, Companions.forReplace(mine, mine.copy(giftsFrom = mine.giftsFrom + day)).giftsFrom)
        // A damaged online copy (fails the check): the phone's own record, stamp included; never a mix.
        val bad = mine.copy(giftsFrom = -5)
        val kept = Companions.forReplace(mine, bad)
        assertEquals(mine.companions, kept.companions); assertEquals(mine.companionsFrom, kept.companionsFrom); assertEquals(mine.giftsFrom, kept.giftsFrom)
        assertNull(Companions.problem(kept))
        // A different hero (deliberate other save): never the phone's stamp next to its claims; its own when valid, else none.
        val other = mine.copy(giftsFrom = mine.giftsFrom + 3 * day)
        assertEquals(other.giftsFrom, Companions.forReplace(mine, other, sameHero = false).giftsFrom)
        assertEquals(0L, Companions.forReplace(mine, older, sameHero = false).giftsFrom)
        assertEquals(0L, Companions.forReplace(mine, bad, sameHero = false).giftsFrom)
        assertNull(Companions.problem(Companions.forReplace(mine, bad, sameHero = false)))
        // P7-04a (D532): the merge path is retired; the contract's replace (the only way an online hero arrives) keeps it too.
        assertEquals(mine.giftsFrom, TestReplace.pure(s.st, s.st.copy(stable = older)).stable.giftsFrom)
        assertEquals(mine.giftsFrom, TestReplace.book(s.st, s.st.copy(stable = older)).state.stable.giftsFrom)
    }

    @Test fun f01_freshPhoneRecovery_takesTheOnlineRolloutAndStamp_orNothing() {
        val s = stamped()
        val online = s.st.stable
        val fresh = StableRewards(version = online.version)
        val got = Companions.forReplace(fresh, online)
        assertEquals(online.companions, got.companions); assertEquals(online.companionsFrom, got.companionsFrom); assertEquals(online.giftsFrom, got.giftsFrom)
        // Damaged online data on a fresh phone: nothing of it (the next round rolls out again and stamps again).
        val none = Companions.forReplace(fresh, online.copy(giftsFrom = -1))
        assertTrue(none.companions.isEmpty()); assertEquals(0L, none.companionsFrom); assertEquals(0L, none.giftsFrom)
        // A phone rolled out but not stamped yet takes the online stamp only when it was made on the same rollout.
        val unstamped = online.copy(giftsFrom = 0L)
        assertEquals(online.giftsFrom, Companions.forReplace(unstamped, online).giftsFrom)
        assertEquals(0L, Companions.forReplace(unstamped, online.copy(companionsFrom = online.companionsFrom - day)).giftsFrom)
    }

    /** A fake of the app's ports: a title list, the hero's stable record and a save generation. */
    private inner class Ports(val s: Sim) : LifeConfirm.Ports {
        var gen = 0L
        var beforeGate: () -> Unit = {}
        var beforeFall: () -> Unit = {}
        var beforeCheck: () -> Unit = {}
        fun token() = MarkGuard.Token(0, gen)
        override fun still(token: MarkGuard.Token) = token.hero == gen
        override suspend fun <T> gate(skip: T, block: suspend () -> T): T { beforeGate(); return block() }
        override suspend fun abandon(itemId: Long) = this@P50910Test.abandon(s, itemId)
        override suspend fun <T> whileAbandoned(itemId: Long, block: suspend () -> T): T? {
            beforeCheck()
            return if (s.item(itemId).shelf == Shelf.ABANDONED) block() else null
        }
        override suspend fun fall(itemId: Long, token: MarkGuard.Token): RpgStore.IdentityResult {
            beforeFall()
            if (!still(token)) return RpgStore.IdentityResult.BLOCKED
            val n = Companions.fall(s.st.stable, itemId, s.now) ?: return RpgStore.IdentityResult.REFUSED
            s.st = s.st.copy(stable = n); return RpgStore.IdentityResult.SAVED
        }
    }

    @Test fun f02_confirmPath_boundToTheDialogsSave() = kotlinx.coroutines.runBlocking {
        // Happy path: the title moves, one fall; a second confirm makes none.
        run {
            val s = stamped(); val p = Ports(s)
            assertEquals(LifeConfirm.Outcome.FELL, LifeConfirm.abandon(p, 1, p.token()))
            assertEquals(Shelf.ABANDONED, s.item(1).shelf); assertTrue(Companions.fallen(s.c(1)))
            assertEquals(LifeConfirm.Outcome.REFUSED, LifeConfirm.letGo(p, 1, p.token()))
            assertEquals(1, s.c(1).life.size)
        }
        // A restore / online replacement after the dialog opened: nothing at all changes (title and companion).
        run {
            val s = stamped(); val p = Ports(s); val t = p.token(); p.gen++
            assertEquals(LifeConfirm.Outcome.STALE, LifeConfirm.abandon(p, 1, t))
            assertEquals(null, s.item(1).shelf); assertTrue(s.c(1).life.isEmpty())
            assertEquals(LifeConfirm.Outcome.STALE, LifeConfirm.abandon(p, 1, null))
        }
        // One landing while the confirm waits for the edit gate: still nothing moves.
        run {
            val s = stamped(); val p = Ports(s); val t = p.token(); p.beforeGate = { p.gen++ }
            assertEquals(LifeConfirm.Outcome.STALE, LifeConfirm.abandon(p, 1, t))
            assertEquals(null, s.item(1).shelf); assertTrue(s.c(1).life.isEmpty())
        }
        // One landing between the title write and the fall: no fall; the companion just waits (can be let go later).
        run {
            val s = stamped(); val p = Ports(s); val t = p.token(); p.beforeFall = { p.gen++ }
            assertEquals(LifeConfirm.Outcome.MOVED_WAITING, LifeConfirm.abandon(p, 1, t))
            assertEquals(Shelf.ABANDONED, s.item(1).shelf)
            assertTrue(s.c(1).life.isEmpty())
            assertEquals(Companions.Where.WAITING, Companions.where(s.c(1), s.item(1)))
            p.beforeFall = {}
            assertEquals(LifeConfirm.Outcome.FELL, LifeConfirm.letGo(p, 1, p.token()))
        }
        // The title resumed (sync or another tap) before the Abandoned check: no fall.
        run {
            val s = stamped(); val p = Ports(s); p.beforeCheck = { resume(s, 1) }
            assertEquals(LifeConfirm.Outcome.NOT_ABANDONED, LifeConfirm.abandon(p, 1, p.token()))
            assertTrue(s.c(1).life.isEmpty())
        }
    }

    @Test fun f04_lifeStory_stateMachine_refusesImpossible_keepsClockBack() {
        fun e(n: Int, k: String, at: Long, u: Boolean = false) = CompanionLife("cml:1:$n", k, at, undone = u)
        val F = Companions.FELL; val R = Companions.REVIVED
        assertTrue(Companions.lifeStoryOk(emptyList()))
        assertTrue(Companions.lifeStoryOk(listOf(e(1, F, 5, true), e(2, F, 6), e(3, R, 7), e(4, F, 8, true), e(5, F, 9))))
        assertTrue("clock set back: times out of order stay valid", Companions.lifeStoryOk(listOf(e(1, F, 9), e(2, R, 1))))
        assertFalse("an undone fall while fallen", Companions.lifeStoryOk(listOf(e(1, F, 1), e(2, F, 2, true))))
        assertFalse("a revival after only an undone fall", Companions.lifeStoryOk(listOf(e(1, F, 1, true), e(2, R, 2))))
        assertFalse("a revival first", Companions.lifeStoryOk(listOf(e(1, R, 1))))
        assertFalse("two standing falls", Companions.lifeStoryOk(listOf(e(1, F, 1), e(2, F, 2))))
        assertFalse("an undone revival", Companions.lifeStoryOk(listOf(e(1, F, 1), e(2, R, 2, true))))
        // problem() refuses such a save as a whole and changes nothing.
        val s = stamped()
        val bad = s.st.stable.copy(companions = s.st.stable.companions + ("1" to s.c(1).copy(life = listOf(e(1, F, 1), e(2, F, 2, true)))))
        val copy = bad.copy()
        assertNotNull(Companions.problem(bad))
        assertEquals(copy, bad)
        val r = runCatching { BackupFormat.decodeHero(json.encodeToJsonElement(RpgState.serializer(), s.st.copy(stable = bad))) }
        assertTrue("a backup with it is refused", r.isFailure || Companions.problem(r.getOrThrow().stable) != null)
    }

    @Test fun f07_expeditionBackupRestore_noDuplicatePayout() {
        val s = stamped()
        fun logUntilGift(max: Int): Int { val n0 = s.exps().size; var n = 0; while (s.exps().size == n0 && n < max) { s.log(1); s.later(min); s.process(); n++ }; return s.exps().size - n0 }
        assertTrue("an expedition gift before the backup", logUntilGift(60) > 0)
        // The backup point: the hero as a backup file holds it, and the history then.
        val saved = json.encodeToJsonElement(RpgState.serializer(), s.st)
        val savedLogs = s.logs.toList()
        val gold = s.st.gold; val claims = s.st.claimed; val ledger = s.st.ledger; val days = s.st.stable.surpriseDays
        // Later play pays more gifts…
        s.later(day); assertTrue("a gift after the backup", logUntilGift(60) > 0)
        // …then the restore: hero and history back exactly to the backup point.
        s.st = BackupFormat.decodeHero(saved)
        s.logs.clear(); s.logs.addAll(savedLogs)
        assertEquals(claims, s.st.claimed); assertEquals(gold, s.st.gold); assertEquals(ledger, s.st.ledger); assertEquals(days, s.st.stable.surpriseDays)
        val n0 = s.paid.size
        repeat(3) { s.process() }
        assertTrue("rounds over the restored history pay nothing again", s.paid.drop(n0).none { Expeditions.isExp(it.id) })
        assertEquals(gold, s.st.gold)
        // New play after the restore (new log ids, as the restore raises the id floors) pays only new gifts, still ≤ 2 a day.
        val m0 = s.paid.size
        repeat(30) { s.log(1); s.later(min); s.process() }
        val again = s.paid.drop(m0).filter { Expeditions.isExp(it.id) }.map { it.id }
        assertTrue("no expedition id paid twice", again.none { it in claims } && again.size == again.toSet().size)
        assertTrue(s.st.stable.surpriseDays.values.all { d -> d.seen.toSet().count { Expeditions.id(it) in s.st.claimed } <= 2 })
        assertTrue(Ledger.audit(s.st).let { it.ok && it.overPaid.isEmpty() })
    }
}

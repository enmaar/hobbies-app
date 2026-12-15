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

    @Test fun reloadAndRestoreNeverPayTwice() {
        val s = Sim(manga(1)).ready()
        repeat(10) { s.log(1); s.later(min); s.process() }
        val n = s.exps().size
        val gold = s.st.gold
        s.reload(); repeat(3) { s.process() }
        assertEquals(n, s.exps().size)
        assertEquals(gold, s.st.gold)
    }

    @Test fun staleRoundNeverRevivesOrUndoesAFallWrittenAfterItsRead() {
        val s = Sim(manga(1)).ready()
        val readAt = s.now
        val stale = s.items.toList() // still Now: read before the owner's confirm
        abandon(s, 1)
        s.st = s.st.copy(stable = Companions.fall(s.st.stable, 1, readAt + 1000)!!)
        val after = Companions.round(s.st, stale, readAt + 2000, true, readAt = readAt)
        assertEquals(listOf(Companions.FELL), after.stable.companions["1"]!!.life.map { it.kind })
        assertFalse(after.stable.companions["1"]!!.life[0].undone)
        // A clock set back a day after the fall, then a resume: a revival stamped no earlier than the fall (never an Undo,
        // never stuck), and the save still passes its own check.
        val resumed = s.items.map { if (it.id == 1L) it.copy(status = Status.ACTIVE, shelf = null) else it }
        val back = Companions.round(s.st, resumed, readAt - day, true, readAt = readAt - day - min)
        val life = back.stable.companions["1"]!!.life
        assertEquals(listOf(Companions.FELL, Companions.REVIVED), life.map { it.kind })
        assertFalse(life[0].undone)
        assertTrue(life[1].at >= life[0].at)
        assertNull(Companions.problem(back.stable))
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
}

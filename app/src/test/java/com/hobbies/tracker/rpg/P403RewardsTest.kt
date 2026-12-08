package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.MomentSwitch
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UndoData
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.temporal.TemporalAdjusters
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * P4-03 closeout F05: the Kobo switch against the REAL reward round ([RewardRound.prepare] + [RewardRound.pay], as
 * RpgStore.process runs it, on the settled view [MomentSwitch.settledView]). Switching never pays and never takes away:
 * XP, gold, shards, stickers, loot stash, claimed ids, boss tiers and runs, fixed quests and golden days, and every log stay
 * exactly as they were. A day's quests, once fixed, stay; a new day's quests and golden day only use moments that are on;
 * a current pick an older client writes while Kobo is off never counts. Undo/redo and a restore (switch on again with the
 * same history) pay nothing twice. Synthetic data, fixed clock (UTC).
 */
class P403RewardsTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC

    private inner class Phone(items: List<Item>) {
        var now = t0
        val db = FakeProgressStore(items)
        val ops = ProgressOps(db) { now }
        var off: Set<Moment> = emptySet()
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 2000)
        val paid = mutableListOf<RpgEvent>()

        fun date(): LocalDate = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        /** What RpgStore.process reads: the history on the settled view of the switch. */
        fun snap(raw: Boolean = false): Snapshot {
            val items = db.items.values.toList().let { if (raw) it else MomentSwitch.settledView(it, off) }
            return Snapshot(items, db.logs.values.toList(), true, 0, emptySet(), asOf = date()).let { it.copy(savedDays = Rpg.savedDays(it, st, true, now)) }
        }
        fun process(firstTime: Boolean = false, with: Snapshot = snap()): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, with, emptySet(), true, now)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            st = s; paid += ev
            return ev
        }
        fun xp() = Rpg.hero(snap(), st, emptySet(), true, now).xp
        /** The switch as the phone flips it (MomentSwitchCoordinator: prefs + reconcile in one step). */
        fun kobo(on: Boolean) {
            off = if (on) emptySet() else setOf(Moment.KOBO)
            MomentSwitch.reconcile(db.items.values.toList(), off).forEach { db.items[it.id] = it }
        }
        suspend fun plus(id: Long) = (ops.plus(id, if (db.items[id]!!.type == MediaType.EBOOK) 5.0 else 1.0) as ProgressOps.Result.Done).also { process() }
    }

    private fun library() = listOf(
        Item(1, "Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, totalChapters = 5000, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day),
        Item(2, "RPG", MediaType.GAME, Moment.DECK, Status.ACTIVE, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day),
        Item(3, "Kobo book", MediaType.EBOOK, Moment.KOBO, Status.ACTIVE, percent = 20, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day),
        Item(4, "Next book", MediaType.EBOOK, Moment.KOBO, Status.UP_NEXT, queueOrder = 1, addedAt = t0 - 30 * day),
        Item(5, "Shelf game", MediaType.GAME, Moment.BIG_SCREEN, Status.ACTIVE, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day),
    )

    /** Everything a reward could change (the hero) plus the history it is derived from. */
    private data class Earned(val xp: Int, val gold: Int, val goldEarned: Int, val shards: Int, val stickers: Map<String, Int>, val stash: List<String>,
        val claimed: Set<String>, val tiers: Map<String, Int>, val bosses: Map<String, BossRun>, val quests: Map<String, List<String>>, val golden: Map<String, String>,
        val log: List<String>, val logs: List<Any>, val lastLevel: Int)
    private fun Phone.earned() = Earned(xp(), st.gold, st.goldEarned, st.shards, st.stickers, st.stash, st.claimed, st.stable.tiers, st.stable.bosses,
        st.stable.quests, st.stable.golden, st.log, db.logs.values.toList(), st.lastLevel)

    /** A day on/after [from] whose quests (with every moment going) include the Kobo quest, and the next day's do too. */
    private fun koboQuestDays(from: LocalDate): LocalDate {
        val all = setOf(Moment.QUICK, Moment.DECK, Moment.KOBO, Moment.BIG_SCREEN)
        return generateSequence(from) { it.plusDays(1) }.take(400).first { "kobo" in Rpg.questKeys(it, all) && "kobo" in Rpg.questKeys(it.plusDays(1), all) }
    }

    @Test fun f05_switchingOffAndOnPaysNothingAndTakesNothing_manyTimes_sameDay() = runBlocking {
        val p = Phone(library())
        p.process(firstTime = true)
        repeat(3) { d -> listOf(1L, 3L, 2L, 5L).forEach { p.plus(it) }; p.now += day + d * hour }
        p.process()
        val before = p.earned()
        assertTrue("there is something to keep", before.claimed.isNotEmpty() && before.xp > 0 && before.logs.size == 12)
        repeat(6) {
            p.kobo(false)
            assertEquals("switching off pays nothing", emptyList<RpgEvent>(), p.process())
            assertEquals(Shelf.ARCHIVED_PICK, p.db.items[3]!!.shelf)
            assertEquals(before.copy(xp = before.xp), p.earned().copy(xp = p.earned().xp))
            p.kobo(true)
            assertEquals("switching on pays nothing", emptyList<RpgEvent>(), p.process())
            assertEquals(Status.ACTIVE, p.db.items[3]!!.status)
        }
        assertEquals("nothing earned changed, not even a log", before, p.earned())
    }

    @Test fun f05_aDaysFixedQuestsStay_aNewDaysQuestsLeaveTheOffMomentOut() = runBlocking {
        val p = Phone(library())
        val d = koboQuestDays(p.date().plusDays(1))
        p.now = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 12 * hour
        p.process(firstTime = true)
        val today = Stable.dayKey(d)
        val fixed = p.st.stable.quests[today]!!
        assertTrue("today's quests include the Kobo quest: $fixed", "kobo" in fixed)
        // A Kobo session counts for today's Kobo quest (paid once).
        p.plus(3)
        p.kobo(false)
        p.process()
        assertEquals("the same day keeps its fixed quests", fixed, p.st.stable.quests[today])
        val claimedToday = p.st.claimed.filter { it.startsWith("quest:$d") }.toSet()
        // Other quests of today still work and pay once.
        repeat(5) { p.plus(1) }
        p.process()
        assertTrue(p.st.claimed.containsAll(claimedToday))
        // The next game day: its quests (and any golden day fixed from now on) only use moments that are on.
        p.now += day
        p.process()
        val next = p.st.stable.quests[Stable.dayKey(d.plusDays(1))]!!
        assertFalse("no Kobo quest on a new day while Kobo is off: $next", "kobo" in next)
        assertEquals(Rpg.questKeys(d.plusDays(1), setOf(Moment.QUICK, Moment.DECK, Moment.BIG_SCREEN)), next)
        p.st.stable.golden.values.filter { it.substringBefore('|') > Stable.dayKey(d) }.forEach { assertFalse(it, it.endsWith("|KOBO")) }
    }

    @Test fun f05_aPickAnOlderClientWritesWhileKoboIsOff_neverFixesAKoboQuest_orGoldenDay() = runBlocking {
        val p = Phone(library())
        p.process(firstTime = true)
        p.kobo(false)
        p.process()
        val d = koboQuestDays(p.date().plusDays(1))
        // An older web page or Claude makes the archived book the current pick again (a transient, invalid record).
        p.db.items[3] = p.db.items[3]!!.copy(status = Status.ACTIVE, shelf = "")
        p.now = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 12 * hour
        // Without the settled view this day would get the Kobo quest (the failure F05 guards against)...
        val rawActive = p.snap(raw = true).items.filter { it.status == Status.ACTIVE }.map { it.moment }.toSet()
        assertTrue("kobo" in Rpg.questKeys(d, rawActive))
        // ...the reward round reads the settled view: no Kobo quest, no Kobo golden day.
        p.process()
        assertFalse("kobo" in p.st.stable.quests[Stable.dayKey(d)]!!)
        for (w in 0..8) {
            p.now += day
            p.process()
        }
        p.st.stable.golden.values.filter { it.substringBefore('|') >= Stable.dayKey(d) }.forEach { assertFalse(it, it.endsWith("|KOBO")) }
        assertTrue("its own record is not touched by the reward round", p.db.items[3]!!.status == Status.ACTIVE)
    }

    @Test fun f05_undoRedoAndARestoreAcrossTheSwitch_payNothingTwice_loseNothing() = runBlocking {
        val p = Phone(library())
        p.process(firstTime = true)
        val r = p.plus(3) // a Kobo session, then Kobo goes off with it in the history
        val earned = p.earned()
        p.kobo(false); p.process()
        assertEquals(earned, p.earned())
        // An undo from before the switch no longer matches the (archived) title: refused, nothing paid or taken back.
        val undoOff = p.ops.undo(UndoData(r.before, r.logId!!, r.after))
        assertFalse(undoOff is ProgressOps.Result.Done)
        assertEquals(emptyList<RpgEvent>(), p.process())
        assertEquals(earned, p.earned())
        p.kobo(true)
        assertEquals(emptyList<RpgEvent>(), p.process())
        assertEquals(earned, p.earned())
        // Undo/redo after switching back on: the redo reuses the first roll (B03a), the hero ends where the session left it.
        val r2 = p.plus(3)
        val e2 = p.earned()
        assertTrue(p.ops.undo(UndoData(r2.before, r2.logId!!, r2.after)) is ProgressOps.Result.Done)
        p.process()
        val again = p.plus(3)
        assertEquals(e2.xp, p.xp()); assertEquals(e2.gold, p.st.gold); assertEquals(e2.goldEarned, p.st.goldEarned)
        assertEquals(e2.claimed.size, p.st.claimed.size)
        // A restore: the same save comes back (Kobo on), rewards are worked out again from the same history: nothing new.
        val snapshot = p.earned()
        val heroCopy = p.st
        val itemsCopy = p.db.items.values.toList(); val logsCopy = p.db.logs.values.toList()
        p.kobo(false); p.process()
        p.db.items.clear(); itemsCopy.forEach { p.db.items[it.id] = it }
        p.db.logs.clear(); logsCopy.forEach { p.db.logs[it.id] = it }
        p.st = heroCopy; p.off = emptySet()
        assertEquals("after the restore nothing is owed again", emptyList<RpgEvent>(), p.process())
        assertEquals(snapshot, p.earned())
        assertTrue(again.logId != null)
    }

    private val allGolden = setOf(Moment.QUICK, Moment.DECK, Moment.KOBO, Moment.BIG_SCREEN)

    /** A week (from [from]) whose golden day, with every moment going, would be a KOBO golden day for [seed]; its golden date. */
    private fun koboGoldenDate(seed: Long, from: LocalDate): LocalDate {
        val monday = from.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
        val week = generateSequence(monday) { it.plusWeeks(1) }.take(200).first { Surprises.golden(seed, it, allGolden)?.second == Moment.KOBO }
        return Surprises.goldenDate(seed, week)
    }
    private fun noon(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 12 * hour

    /**
     * P4-03 final F05-R (golden days, non-vacuous): a week whose golden day WOULD be Kobo's. With Kobo on, the fixed golden
     * day is Kobo's (control: the check can fail). With Kobo off, the same week's golden day IS fixed (an entry exists) and
     * is never Kobo's, also when an older client wrote a Kobo current pick meanwhile.
     */
    @Test fun f05r_aWeekWhoseGoldenDayWouldBeKobos_isNeverKobosWhileOff_nonVacuous() = runBlocking {
        val probe = Phone(library())
        val date = koboGoldenDate(probe.st.seed, probe.date())
        val week = Stable.weekKey(date)
        // Control: Kobo on, that week's golden day is fixed as Kobo's.
        val on = Phone(library()); on.process(firstTime = true)
        on.now = noon(date); on.process()
        assertEquals("$date|KOBO", on.st.stable.golden[week])
        // Kobo off (switched off before that week): the golden day is fixed, for another moment.
        val off = Phone(library()); off.process(firstTime = true)
        off.kobo(false); off.process()
        off.db.items[3] = off.db.items[3]!!.copy(status = Status.ACTIVE, shelf = "") // an older client's Kobo pick
        off.now = noon(date); off.process()
        val fixed = off.st.stable.golden[week]
        assertNotNull("the golden day of that week was fixed", fixed)
        assertTrue("fixed on the same date: $fixed", fixed!!.startsWith("$date|"))
        assertFalse("never Kobo's while off: $fixed", fixed.endsWith("|KOBO"))
        assertNull(Stable.goldenOn(off.st.stable, date)?.takeIf { it == Moment.KOBO })
    }

    /**
     * P4-03 final F05-R (concurrent toggle): Kobo goes off AFTER the round read the switch and BEFORE it read the history.
     * The old order (switch once, then history) would show the archived book as a current pick again (settled to "on") and
     * fix a Kobo golden day while Kobo is off. [MomentSwitch.readSettled] sees the switch change and reads again: the round
     * uses the switch that was in force for the whole read. A switch that keeps flipping skips the round (nothing is paid).
     */
    @Test fun f05r_aToggleBetweenTheSwitchReadAndTheHistoryRead_isReadAgain_neverAStaleView() = runBlocking {
        val probe = Phone(library())
        val date = koboGoldenDate(probe.st.seed, probe.date())
        val week = Stable.weekKey(date)
        val p = Phone(library()); p.process(firstTime = true)
        p.now = noon(date)
        // What the old order would have read: switch "on", then the history after the toggle archived the book.
        val staleOff = p.off
        p.kobo(false)
        val stale = MomentSwitch.settledView(p.db.items.values.toList(), staleOff)
        assertEquals("the stale view brings the archived book back as a pick", Status.ACTIVE, stale.first { it.id == 3L }.status)
        p.kobo(true) // undo the probe toggle; now the real interleaving:
        var reads = 0
        val got = MomentSwitch.readSettled({ p.off }, {
            if (reads++ == 0) p.kobo(false) // the toggle lands between the first switch read and the history read
            p.db.items.values.toList()
        })
        assertNotNull(got)
        assertEquals("read again after the toggle", 2, reads)
        assertEquals(setOf(Moment.KOBO), got!!.first)
        val view = MomentSwitch.settledView(got.second, got.first)
        assertEquals(0, view.count { it.moment == Moment.KOBO && it.status == Status.ACTIVE })
        val base = p.snap()
        p.process(with = base.copy(items = view))
        val fixed = p.st.stable.golden[week]
        assertNotNull(fixed)
        assertFalse("no Kobo golden day from a stale view: $fixed", fixed!!.endsWith("|KOBO"))
        // A switch that flips on every read: no answer, the caller skips the round.
        var flips = 0
        assertNull(MomentSwitch.readSettled({ if (flips++ % 2 == 0) emptySet() else setOf(Moment.KOBO) }, { 0 }))
    }
}

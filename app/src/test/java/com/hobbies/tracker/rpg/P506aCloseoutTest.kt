package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

/** P5-06a ChatGPT closeout F01–F05 (failing first): made-up titles only, through the real reward round. */
class P506aCloseoutTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L

    private fun running(eps: List<Int>, ongoing: Boolean = true) = LengthEstimate(minutes = eps.sum() * 24, source = "tvmaze", confidence = "HIGH", at = t0, ongoing = ongoing, episodes = eps)
    private fun series(id: Long, ep: Int, eps: List<Int>, status: Status = Status.ACTIVE, shelf: String? = null) =
        Item(id = id, title = "Made-up Show $id", type = MediaType.SERIES, moment = Moment.BEDTIME, status = status, season = 1, episode = ep, length = running(eps), shelf = shelf, addedAt = t0 - 30 * day)

    inner class Phone(vararg start: Item) {
        var now = t0
        val items = start.associateBy { it.id }.toMutableMap()
        val logs = mutableListOf<LogEntry>()
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 500)
        fun snap() = Snapshot(items.values.toList(), logs.toList(), true, 0, emptySet(), asOf = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())
        fun round() {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            val base = h.state
            if (ev.isEmpty() && h.level == base.lastLevel) { st = base; return }
            st = RewardRound.pay(base, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
        }
        fun hero() = Rpg.hero(snap(), st, emptySet(), true, now)
        fun on() { if (st.stable.version == 0) round(); st = st.copy(stable = st.stable.copy(encountersFrom = now)) }
        fun fights(id: Long) = st.stable.encounters[id.toString()].orEmpty().sortedWith(compareBy({ it.run }, { it.ord }))
        /** As the app: a change made now is the title's latest activity (P5-06b closeout F02). */
        fun set(i: Item) { items[i.id] = i.copy(lastActivityAt = now) }
        fun later(h: Long = hour) { now += h }
        fun log(id: Long, eps: Double) { logs += LogEntry(id = logs.size + 1L, itemId = id, moment = Moment.BEDTIME, type = MediaType.SERIES, at = now, minutes = 24, units = eps, kind = "PLUS") }
        fun seg1Claims(id: Long) = st.claimed.filter { it.startsWith("drop:$id:") && !it.startsWith("drop:$id:s") && !it.startsWith("drop:$id:r") }
    }

    /** A series whose season 2 opened fight 2 (fight 1 frozen at 2 drops). */
    private fun twoFights(): Phone {
        val s = series(1, 2, listOf(3))
        val p = Phone(s); p.on(); p.round()
        p.set(s.copy(episode = 3, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        p.set(p.items[1]!!.copy(length = running(listOf(4, 4)), status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        assertEquals(2, p.fights(1).size)
        return p
    }

    // ------------------------------------------------------------------ F01 clock rollback

    @Test fun f01_clockSetBackAfterFight2Opened_keepsTheFrozenCapAndTheFights() {
        val p = twoFights()
        val cap = p.fights(1).first().frozenDrops
        val fights = p.fights(1)
        p.now = p.st.stable.encountersFrom - 3 * day
        assertTrue(Encounters.on(p.st.stable, p.now))
        p.set(p.items[1]!!.copy(episode = 8)); p.round()
        assertEquals(fights.map { it.id }, p.fights(1).map { it.id })
        assertTrue("segment 1 never pays past its cap", p.seg1Claims(1).all { it.substringAfterLast(':').toInt() <= cap })
        assertEquals(2, p.hero().bosses.single { it.item.id == 1L }.seg)
        // Before any fight exists, a future stamp still waits.
        assertTrue(!Encounters.on(StableRewards(encountersFrom = p.now + day), p.now))
    }

    // ------------------------------------------------------------------ F02 online copies (P7-04a: replace only, D532)

    @Test fun f02_replaceTakesFightsStampBossRunsAndClaimsAsOneSet_inBothDirections_andKeepsThePhonesCopy() {
        val p = twoFights()
        val full = p.st
        val bare = full.copy(stable = full.stable.copy(encounters = emptyMap(), encountersFrom = 0, bosses = full.stable.bosses - "1:s2"))
        // Local migrated hero without fights, online copy with them: fights, stamp and boss runs come over together.
        val m1 = TestReplace.pure(bare, full).stable
        assertEquals(full.stable.encounters, m1.encounters)
        assertEquals(full.stable.encountersFrom, m1.encountersFrom)
        assertNotNull(m1.bosses["1:s2"])
        // The other way round: the online writer's copy (no fights) is taken as one set with its claims; the phone's fights
        // are in the checked kept copy first (never lost), and nothing of the two is mixed.
        val d = TestReplace.book(full, bare.copy(claimed = full.claimed - full.claimed.filter { it.startsWith("enc:") }.toSet()))
        assertTrue(d.ok)
        assertEquals(bare.stable.encounters, d.state.stable.encounters)
        assertNull(d.state.stable.bosses["1:s2"])
        assertTrue(d.state.claimed.none { it.startsWith("enc:") })
        assertEquals(full.stable.encounters, d.kept!!.stable.encounters)
        // Both have fight 1; only the online copy has the freeze and fight 2: the online one is taken whole.
        val older = full.copy(stable = full.stable.copy(encounters = mapOf("1" to listOf(full.stable.encounters["1"]!!.first().copy(frozenDrops = -1))), bosses = full.stable.bosses - "1:s2"))
        val m3 = TestReplace.pure(older, full).stable
        assertEquals(full.stable.encounters, m3.encounters)
        // A damaged online copy is never mixed with the phone's fights (one source; the writer phone never writes one).
        val bad = full.copy(stable = full.stable.copy(encounters = mapOf("1" to full.stable.encounters["1"]!!.map { it.copy(id = "enc:9:s1") })))
        assertEquals(bad.stable.encounters, TestReplace.pure(bare, bad).stable.encounters)
        // The phone that took the online hero goes on without paying anything twice.
        p.st = TestReplace.pure(bare.copy(claimed = full.claimed), full)
        val before = p.st.claimed
        p.later(); p.round()
        assertTrue(p.seg1Claims(1).size <= p.fights(1).first().frozenDrops)
        assertTrue(before.all { it in p.st.claimed })
    }

    // ------------------------------------------------------------------ F03 strict checks before restore

    @Test fun f03_aDamagedFightListRefusesTheWholeBackup() {
        val p = twoFights()
        val good = p.st
        fun inspect(st: RpgState) = BackupCheck.inspect(BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0)), true)
        assertTrue(inspect(good) is Inspection.Ok)
        val list = good.stable.encounters["1"]!!
        fun with(l: List<Encounter>, key: String = "1", from: Long = good.stable.encountersFrom) = good.copy(stable = good.stable.copy(encounters = mapOf(key to l), encountersFrom = from))
        val bad = listOf(
            "duplicate" to with(list + list.last()),
            "id/item" to with(list.map { if (it.ord == 2) it.copy(item = 2) else it }),
            "id/ord" to with(list.map { if (it.ord == 2) it.copy(ord = 3) else it }),
            "id/run" to with(list.map { if (it.ord == 2) it.copy(run = 2) else it }),
            "wrong key" to with(list, key = "2"),
            "state" to with(list.map { if (it.ord == 2) it.copy(state = "DEAD") else it }),
            "cause" to with(list.map { if (it.ord == 1) it.copy(cause = "MAGIC") else it }),
            "newer rule" to with(list.map { it.copy(rule = Encounters.RULE + 1) }),
            "cap > 9" to with(list.map { if (it.ord == 1) it.copy(frozenDrops = 12) else it }),
            "cap < -1" to with(list.map { if (it.ord == 1) it.copy(frozenDrops = -5) else it }),
            "cap on open fight" to with(list.map { if (it.ord == 2) it.copy(frozenDrops = 3) else it }),
            "stage plan" to with(list.map { it.copy(stagePct = 7) }),
            "size" to with(list.map { if (it.ord == 2) it.copy(size = -1.0) else it }),
            "gap" to with(list.filter { it.ord == 2 }),
            "open earlier" to with(list.map { if (it.ord == 1) it.copy(state = Encounters.ACTIVE, cause = "", frozenDrops = -1) else it }),
            "no stamp" to with(list, from = 0),
        )
        for ((why, st) in bad) assertTrue(why, inspect(st) is Inspection.Problem)
        // The phone's own save is never touched by a refused inspection (inspect is pure): the good one still restores.
        assertNull(Encounters.problem(good.stable))
    }

    // ------------------------------------------------------------------ F04 replays of a seasonal title

    private fun replayAtFight2(): Phone {
        val s = series(1, 3, listOf(3), status = Status.FINISHED).copy(finishedAt = t0 - 10 * day, length = running(listOf(3), ongoing = false))
        val p = Phone(s); p.round(); p.later(); p.on(); p.round()
        // A replay: run 2 counts the episodes logged since it began.
        p.st = p.st.copy(stable = p.st.stable.copy(runs = p.st.stable.runs + ("1" to (p.st.stable.runs["1"] ?: TitleRuns()).copy(run = 2, runStart = p.now, goal = 3.0, goalUnit = "ep"))))
        p.set(s.copy(status = Status.ACTIVE, episode = 0, finishedAt = null, length = running(listOf(3)))); p.later(); p.round()
        p.log(1, 3.0); p.set(p.items[1]!!.copy(episode = 3, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        p.set(p.items[1]!!.copy(length = running(listOf(3, 4)), status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        assertEquals(listOf("enc:1:s1", "enc:1:r2:s1", "enc:1:r2:s2"), p.fights(1).map { it.id })
        return p
    }

    private fun Phone.s2Drops() = st.claimed.count { it.startsWith("drop:1:r2:s2:") }

    @Test fun f04_replayNewSeason_zeroLoggedProgress_paysNothing() {
        val p = replayAtFight2()
        p.set(p.items[1]!!.copy(season = 2, episode = 4)); p.later(); p.round()
        assertEquals(0, p.s2Drops())
        p.set(p.items[1]!!.copy(status = Status.FINISHED, finishedAt = p.now)); p.later(); p.round()
        assertEquals("a finish without logged episodes is no kill of the new season", 0, p.s2Drops())
    }

    @Test fun f04_replayNewSeason_partialLoggedProgress_paysOnlyWhatWasLogged() {
        val p = replayAtFight2()
        p.log(1, 2.0); p.set(p.items[1]!!.copy(season = 2, episode = 4)); p.later(); p.round()
        // 2 of 4 episodes logged = 50 %: 5 drops, never the 9 the typed episode count would give.
        assertEquals(5, p.s2Drops())
    }

    @Test fun f04_replayNewSeason_sufficientLoggedProgress_paysTheFight() {
        val p = replayAtFight2()
        p.log(1, 4.0); p.set(p.items[1]!!.copy(season = 2, episode = 4, status = Status.FINISHED, finishedAt = p.now)); p.later(); p.round()
        assertEquals(9, p.s2Drops())
    }

    // ------------------------------------------------------------------ F05 three seasons

    @Test fun f05_threeSeasons_catchUpCorrectionFreezeResume_reachedLootStaysOwed() {
        val p = twoFights()
        // Season 2 (4 aired, sized 4): watched to the end and caught up in one edit (no round in between, e.g. from the web).
        p.set(p.items[1]!!.copy(season = 2, episode = 4, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        val f2 = p.fights(1)[1]
        assertEquals("WON", f2.state)
        val paidAtWin = p.st.claimed.count { it.startsWith("drop:1:s2:") }
        // A correction on the shelf (one episode un-watched), then season 3 airs: fight 2 freezes at what it had reached.
        p.set(p.items[1]!!.copy(episode = 3)); p.later(); p.round()
        p.set(p.items[1]!!.copy(length = running(listOf(4, 4, 5)))); p.later(); p.round()
        val frozen = p.fights(1)[1].frozenDrops
        assertEquals(3, p.fights(1).size)
        assertEquals("reached at the catch-up win (4 of 4)", 9, frozen)
        assertTrue(frozen >= paidAtWin)
        // Resumed: fight 2's reached drops are paid once (owed, though its live progress is lower now), never more.
        p.set(p.items[1]!!.copy(status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        assertEquals((1..frozen).map { "drop:1:s2:$it" }.toSet(), p.st.claimed.filter { it.startsWith("drop:1:s2:") }.toSet())
        p.set(p.items[1]!!.copy(season = 3, episode = 2)); p.later(); p.round()
        assertTrue(p.st.claimed.any { it.startsWith("drop:1:s3:") })
        assertEquals(frozen, p.st.claimed.count { it.startsWith("drop:1:s2:") })
        // A paid drop is a floor too: a fight never freezes below what it already paid.
        val hidden = p.hero().hiddenBosses.single { it.seg == 2 }
        assertEquals(frozen, hidden.dropCap); assertEquals(frozen, hidden.drops)
    }
}

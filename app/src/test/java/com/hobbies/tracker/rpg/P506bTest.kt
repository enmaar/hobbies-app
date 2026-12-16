package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Ids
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

/**
 * P5-06b (D209 "Same as a boss kill"): boss fights switched on. The activation stamps `encountersFrom` once (only on a hero
 * on the reward rules); a catch-up win pays like a boss kill of its size (100 gold × tier, 3 shards, a kill chest), once per
 * `enc:…:win`, through the real reward round; legacy fights, finishes and anything before the stamp pay nothing.
 * Made-up titles only.
 */
class P506bTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC

    private fun running(eps: List<Int>) = LengthEstimate(minutes = eps.sum() * 24, source = "tvmaze", confidence = "HIGH", at = t0, ongoing = true, episodes = eps)
    private fun series(id: Long, ep: Int, eps: List<Int>, status: Status = Status.ACTIVE, shelf: String? = null) =
        Item(id = id, title = "Made-up Show $id", type = MediaType.SERIES, moment = Moment.BEDTIME, status = status, season = 1, episode = ep, length = running(eps), shelf = shelf, addedAt = t0 - 30 * day)
    private fun manga(id: Long, ch: Int, out: Int, status: Status = Status.ACTIVE, shelf: String? = null) =
        Item(id = id, title = "Made-up Manga $id", type = MediaType.MANGA, moment = Moment.QUICK, status = status, chapter = ch,
            length = LengthEstimate(minutes = out * 6, source = "anilist", confidence = "HIGH", at = t0, ongoing = true, chapters = out), shelf = shelf, addedAt = t0 - 30 * day)

    inner class Phone(vararg start: Item) {
        var now = t0
        val items = start.associateBy { it.id }.toMutableMap()
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 500)
        val paid = mutableListOf<RpgEvent>()
        val logs = mutableListOf<LogEntry>()
        fun snap() = Snapshot(items.values.toList(), logs.toList(), true, 0, emptySet(), asOf = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())
        fun round(): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            val base = h.state
            if (ev.isEmpty() && h.level == base.lastLevel) { st = base; return ev }
            st = RewardRound.pay(base, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
            paid += ev
            return ev
        }
        /** As the store: a first round migrates the hero, then the activation stamps (its safety copy is the store's job). */
        fun on() { if (st.stable.version == 0) round(); st = Encounters.activate(st, now) }
        fun fights(id: Long) = st.stable.encounters[id.toString()].orEmpty().sortedWith(compareBy({ it.run }, { it.ord }))
        /** As the app: a change made now is the title's latest activity (P5-06b closeout F02). */
        fun set(i: Item) { items[i.id] = i.copy(lastActivityAt = now) }
        fun later(h: Long = hour) { now += h }
        fun wins() = paid.filter { it.kind == Encounters.WIN_KIND }
    }

    @Test fun activate_onlyOnTheRewardRules_stampedOnce_neverMoved() {
        val fresh = RpgState(heroClass = "MONK", name = "Test")
        assertSame("a hero still on stable version 0 is migrated first", fresh, Encounters.activate(fresh, t0))
        val p = Phone(series(1, 2, listOf(3)))
        p.on()
        assertEquals(t0, p.st.stable.encountersFrom)
        assertSame("never moved", p.st, Encounters.activate(p.st, t0 + day))
        val noHero = p.st.copy(heroClass = null, stable = p.st.stable.copy(encountersFrom = 0))
        assertSame("no hero, no switch", noHero, Encounters.activate(noHero, t0))
    }

    @Test fun catchUpWin_paysLikeABossKill_once_withVictoryLine() {
        val m = manga(1, 45, 50).copy(totalChapters = 50)
        val p = Phone(m); p.on(); p.round()
        p.set(m.copy(chapter = 50, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        val w = p.wins().single()
        val tier = p.fights(1).single().tier
        assertEquals("enc:1:s1:win", w.id)
        assertEquals(100 * tier, w.gold)
        assertEquals(3, w.shards)
        assertEquals("kill$tier", w.pull)
        assertTrue(p.st.ledger.entries.any { it.ref == "enc:1:s1:win" && it.cls == Ledger.VICTORY })
        assertTrue("no kill for a catch-up", p.paid.none { it.kind == "kill" })
        // More rounds, another catch-up later, an older copy of the fights restored: never paid twice.
        p.later(); p.round()
        p.set(p.items[1]!!.copy(totalChapters = 60, length = m.length!!.copy(chapters = 60), status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        p.set(p.items[1]!!.copy(chapter = 60, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        p.st = p.st.copy(stable = p.st.stable.copy(encounters = emptyMap())); p.later(); p.round()
        assertEquals(1, p.wins().size)
        assertEquals(1, p.st.claimed.count { it.startsWith("enc:") })
        assertTrue(Ledger.audit(p.st).let { it.ok && it.overPaid.isEmpty() })
    }

    @Test fun legacyCaughtUp_andFinish_payNoWin() {
        val p = Phone(series(1, 3, listOf(3), Status.ON_HOLD, Shelf.CAUGHT_UP), manga(2, 10, 10, Status.FINISHED).copy(finishedAt = t0 - day))
        p.on(); p.round(); p.later(); p.round()
        assertTrue("already caught up at activation = a past fight", p.fights(1).single().legacy)
        assertTrue(p.wins().isEmpty())
        // A finite work finished after the activation pays today's kill, no win.
        val g = Item(id = 3, title = "Made-up Game 3", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, percent = 50, addedAt = t0 - 30 * day)
        p.set(g); p.later(); p.round()
        p.set(g.copy(percent = 100, status = Status.FINISHED, finishedAt = p.now)); p.later(); p.round()
        assertTrue(p.wins().isEmpty())
        assertEquals(1, p.paid.count { it.id == "kill:3" })
    }

    @Test fun clockSetBack_progressDatedBeforeTheSwitchOn_waitsForNewProgress_thenPaysOnce() {
        val m = manga(1, 45, 50).copy(totalChapters = 50)
        val p = Phone(m); p.on(); p.round()
        val from = p.st.stable.encountersFrom
        p.now = from - 2 * day // the phone's clock goes back after the fight exists
        p.set(m.copy(chapter = 50, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.round()
        assertTrue("progress dated before the switch-on wins nothing", p.wins().isEmpty())
        assertEquals("ACTIVE", p.fights(1).single().state)
        // The clock is right again and a new chapter is read: the fight is won once, dated at or after the switch-on.
        p.now = from + day
        p.set(p.items[1]!!.copy(chapter = 51, totalChapters = 51, length = m.length!!.copy(chapters = 51))); p.round()
        assertEquals(listOf("enc:1:s1:win"), p.wins().map { it.id })
        assertTrue(p.fights(1).single().wonAt >= from)
    }

    // ------------------------------------------------------------------ ChatGPT closeout F01–F03: older data and other phones

    @Test fun f02_titlesOnlyRestoreOfAnOlderCaughtUpState_paysNoWin() {
        // An older backup without a hero: the title was caught up long ago (before the switch-on); the hero is kept.
        val m = manga(1, 50, 50).copy(totalChapters = 50, lastActivityAt = t0 - 10 * day)
        val p = Phone(m.copy(chapter = 40, status = Status.ACTIVE, shelf = null, lastActivityAt = t0 - 9 * day))
        p.on(); p.round()
        assertEquals("ACTIVE", p.fights(1).single().state)
        p.items[1] = m.copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP) // the restored title, its own old dates
        p.later(); p.round(); p.later(); p.round()
        assertTrue("historical progress wins nothing", p.wins().isEmpty())
        assertEquals("ACTIVE", p.fights(1).single().state)
        // New progress after the restore catches it up for real: one win.
        p.set(p.items[1]!!.copy(chapter = 52, totalChapters = 52, length = m.length!!.copy(chapters = 52))); p.later(); p.round()
        assertEquals(listOf("enc:1:s1:win"), p.wins().map { it.id })
    }

    @Test fun f03_exactRestore_preActivationBackup_and_prePaymentBackup_neverPayTwice() {
        val m = manga(1, 45, 50).copy(totalChapters = 50)
        val p = Phone(m)
        p.round()
        val preActivation = p.st; val itemsPre = p.items.toMap()
        p.on(); p.round()
        val prePayment = p.st; val itemsPrePay = p.items.toMap()
        p.set(m.copy(chapter = 50, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        val goldAfterWin = p.st.gold
        assertEquals(1, p.wins().size)
        // Exact restore of the pre-payment backup: hero (claims, gold, stamp) and titles go back together. Rounds after it
        // pay nothing until the title is caught up again for real; then the win pays once more against the restored gold,
        // never on top of the gold it already gave (that gold went back with the restore).
        p.st = prePayment; p.items.clear(); p.items.putAll(itemsPrePay); p.later(); p.round(); p.later(); p.round()
        assertTrue(p.st.claimed.none { it.startsWith("enc:") })
        assertEquals(prePayment.stable.encountersFrom, p.st.stable.encountersFrom)
        p.set(p.items[1]!!.copy(chapter = 50, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals(1, p.st.claimed.count { it.startsWith("enc:") })
        assertEquals(goldAfterWin, p.st.gold)
        // Exact restore of the pre-activation backup: no stamp in it, so the switch-on runs again with a new, later stamp;
        // the title (not caught up in that backup) gets an open fight; nothing is paid for the past.
        p.st = preActivation; p.items.clear(); p.items.putAll(itemsPre); p.later(); p.round()
        val again = Encounters.activate(p.st, p.now)
        assertTrue(again.stable.encountersFrom > prePayment.stable.encountersFrom)
        p.st = again; p.later(); p.round()
        assertEquals("ACTIVE", p.fights(1).single().state)
        assertTrue(p.st.claimed.none { it.startsWith("enc:") })
        assertTrue(Ledger.audit(p.st).let { it.ok && it.overPaid.isEmpty() })
    }

    @Test fun f01_twoPhoneHandover_takesStampFightsAndClaimsAsOneSet_andPaysEachWinOnce() {
        val m = manga(1, 45, 50).copy(totalChapters = 50)
        val a = Phone(m); a.on(); a.round()
        val b = Phone(m); b.now = a.now - 3 * day; b.on(); b.round()
        b.set(m.copy(chapter = 50, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); b.later(); b.round()
        assertEquals(1, b.wins().size)
        // P7-04a (D532): the merge path is retired. Phone A takes B's hero through the contract (writer handover): B's stamp,
        // B's fights and B's claims come over as ONE set (one-source rule), A's own hero is in the checked kept copy.
        val d = TestReplace.book(a.st, b.st, a.now)
        assertTrue(d.ok)
        assertEquals(b.st.stable.encountersFrom, d.state.stable.encountersFrom)
        assertEquals(b.st.stable.encounters, d.state.stable.encounters)
        assertEquals(b.st.claimed, d.state.claimed)
        assertEquals(a.st, d.kept)
        a.st = TestReplace.pure(a.st, b.st)
        a.set(m.copy(chapter = 50, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); a.later(); a.round(); a.later(); a.round()
        assertTrue("the win B already paid is never paid again on A", a.wins().isEmpty())
        assertTrue(Ledger.audit(a.st).let { it.ok && it.overPaid.isEmpty() })
        // A phone without a stamp takes the other copy's.
        assertEquals(b.st.stable.encountersFrom, TestReplace.pure(a.st.copy(stable = a.st.stable.copy(encountersFrom = 0, encounters = emptyMap())), b.st).stable.encountersFrom)
    }

    @Test fun f03_replacementBetweenCopyAndSwitchOn_switchesNothingOn() = kotlinx.coroutines.runBlocking {
        val guard = MarkGuard(com.hobbies.tracker.data.RestoreEpoch())
        val p = Phone(series(1, 2, listOf(3))); p.round()
        val copiedFor = guard.current()!!
        assertTrue("no copy, no switch-on", Encounters.switchOn(p.st, p.now, null, guard).stable.encountersFrom == 0L)
        guard.replacing { } // the hero replaced from the online profile after the copy was made
        assertEquals(0L, Encounters.switchOn(p.st, p.now, copiedFor, guard).stable.encountersFrom)
        val fresh = guard.current()!!
        assertEquals(p.now, Encounters.switchOn(p.st, p.now, fresh, guard).stable.encountersFrom)
        // A restore started since the copy: nothing either.
        val epoch = com.hobbies.tracker.data.RestoreEpoch(); val g2 = MarkGuard(epoch); val t = g2.current()!!
        epoch.active = true; epoch.active = false
        assertEquals(0L, Encounters.switchOn(p.st, p.now, t, g2).stable.encountersFrom)
    }

    @Test fun f04_importRefusesAPayableWinWithoutItsSizeOrRange() {
        val good = Encounter(id = Encounters.id(5, 1, 1), item = 5, scope = Encounters.SEGMENT, state = Encounters.WON, cause = Encounters.CATCH_UP,
            wonAt = t0, to = 10.0, tier = 3, family = "MANGA:3")
        fun sr(e: Encounter) = StableRewards(encountersFrom = t0, encounters = mapOf("5" to listOf(e)))
        assertEquals(null, Encounters.problem(sr(good)))
        assertTrue(Encounters.problem(sr(good.copy(tier = 0))) != null)
        assertTrue(Encounters.problem(sr(good.copy(family = "MANGA:4"))) != null)
        assertTrue(Encounters.problem(sr(good.copy(family = "NOPE:3"))) != null)
        assertTrue(Encounters.problem(sr(good.copy(to = null))) != null)
        assertTrue(Encounters.problem(sr(good.copy(to = -1.0 + 0.5, from = 5.0))) != null)
        assertTrue(Encounters.problem(sr(good.copy(wonAt = 0))) != null)
        assertTrue(Encounters.problem(sr(good.copy(scope = Encounters.WHOLE))) != null)
        assertEquals("a legacy catch-up may have no range", null, Encounters.problem(sr(good.copy(legacy = true, to = null, wonAt = 0))))
    }

    // ------------------------------------------------------------------ closeout verification (A-1, A-2, B-1)

    @Test fun a1_titlesOnlyRestoreOfABackupMadeAfterTheSwitchOn_neverWinsALaterFight() {
        val s = series(1, 2, listOf(3))
        val p = Phone(s); p.on(); p.round()
        p.later(); p.set(s.copy(episode = 3)); p.later(); p.set(p.items[1]!!.copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals(listOf("enc:1:s1:win"), p.wins().map { it.id })
        val backupTitle = p.items[1]!! // a titles-only backup made now: caught up, its last activity after the switch-on
        // Season 2 opens fight 2 (the title still waits on the shelf).
        p.later(); p.items[1] = p.items[1]!!.copy(length = running(listOf(3, 4))); p.round()
        assertEquals(2, p.fights(1).size)
        // The older titles-only backup comes back (hero kept): season 1 only, caught up, old dates.
        p.later(); p.items[1] = backupTitle; p.round(); p.later(); p.round()
        assertEquals("fight 2 is not won by the restored old progress", listOf("enc:1:s1:win"), p.wins().map { it.id })
        assertEquals("ACTIVE", p.fights(1)[1].state)
        assertEquals(null, Encounters.problem(p.st.stable))
    }

    @Test fun a2_loweredCountBelowAFightsStart_winsNothing_andTheSaveStaysValid() {
        val s = series(1, 2, listOf(3))
        val p = Phone(s); p.on(); p.round()
        p.set(s.copy(episode = 3, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        p.set(p.items[1]!!.copy(length = running(listOf(3, 4)), status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        assertEquals(3.0, p.fights(1)[1].from, 0.0)
        // The owner corrects the show down to 2 episodes and moves it to Caught up.
        p.set(p.items[1]!!.copy(episode = 2, length = running(listOf(2)), status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals("ACTIVE", p.fights(1)[1].state)
        assertTrue(p.wins().none { it.id == "enc:1:s2:win" })
        assertEquals("every save the app writes passes its own restore check", null, Encounters.problem(p.st.stable))
    }

    @Test fun b1_readToTheEndBeforeTheSwitchOn_shelfMoveAfter_waitsForNewProgress() {
        val m = manga(1, 50, 50).copy(totalChapters = 50, lastActivityAt = t0 - day)
        val p = Phone(m); p.on(); p.round()
        // A shelf-only move (as Repository.moveTo: no new activity) after the switch-on.
        p.items[1] = p.items[1]!!.copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP); p.later(); p.round()
        assertTrue(p.wins().isEmpty())
        // The next chapter read (+1 stamps the activity): one win.
        p.later(); p.set(p.items[1]!!.copy(chapter = 51, totalChapters = 51, length = m.length!!.copy(chapters = 51))); p.later(); p.round()
        assertEquals(listOf("enc:1:s1:win"), p.wins().map { it.id })
    }

    @Test fun newSeasonFight_hasItsOwnWin() {
        val s = series(1, 2, listOf(3))
        val p = Phone(s); p.on(); p.round()
        p.set(s.copy(episode = 3, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        p.set(p.items[1]!!.copy(length = running(listOf(3, 4)), status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        p.set(p.items[1]!!.copy(episode = 7)); p.later(); p.round()
        p.set(p.items[1]!!.copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals(listOf("enc:1:s1:win", "enc:1:s2:win"), p.wins().map { it.id })
        p.later(); p.round()
        assertEquals(2, p.wins().size)
    }

    @Test fun claimedFloors_countPaidWins() {
        assertEquals(41L, Ids.claimedFloors(listOf("enc:41:s2:win", "kill:7")).first)
    }

    @Test fun capUsedUpDay_winStillFull_andPerksApply() {
        val m = manga(1, 30, 50).copy(totalChapters = 50)
        val p = Phone(m); p.on(); p.round()
        p.st = p.st.copy(perks = mapOf(Perk.TREASURE.name to 2, Perk.LOOT.name to 1))
        // Twenty +1 logs on the same game day: the day's surprise cap (P5-03) is used up before the catch-up.
        for (k in 1..20) { p.logs += LogEntry(100L + k, 1, Moment.QUICK, MediaType.MANGA, p.now + k * 60_000L, 6, 1.0, "PLUS"); p.set(p.items[1]!!.copy(chapter = 30 + k)) }
        p.later(); p.round()
        assertTrue("the cap is used up", p.paid.count { Surprises.isSurprise(it.id) } >= Surprises.DAILY_CAP)
        p.set(p.items[1]!!.copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        val w = p.wins().single()
        val tier = p.fights(1).single().tier
        assertEquals(Math.round(100 * tier * 1.3).toInt(), w.gold)
        assertEquals(4, w.shards)
        assertEquals(1, p.st.ledger.entries.count { it.ref == w.id && it.cls == Ledger.VICTORY })
    }

    @Test fun replayRun_hasItsOwnWinId() {
        val e = Encounter(id = Encounters.id(5, 2, 1), item = 5, run = 2, ord = 1, scope = Encounters.SEGMENT, state = Encounters.WON,
            cause = Encounters.CATCH_UP, wonAt = t0 + day, tier = 3, family = "MANGA:3")
        val sr = StableRewards(encountersFrom = t0, encounters = mapOf("5" to listOf(e)))
        assertEquals(listOf("enc:5:r2:s1:win"), Encounters.paidWins(sr).map { Encounters.winId(it) })
        assertTrue("a legacy or earlier win pays nothing", Encounters.paidWins(sr.copy(encounters = mapOf("5" to listOf(e.copy(wonAt = t0 - 1))))).isEmpty())
    }
}

package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.story.StoryRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

/**
 * P5-06a (D205–D208, D321): encounters on synthetic data through the real reward round (RewardRound.prepare / pay), at a
 * fixed clock. Encounters ship switched off; these tests stamp `encountersFrom` themselves (as the P5-06b activation will).
 * Made-up titles only.
 */
class P506aTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC
    private val json = Json { ignoreUnknownKeys = true }

    private fun running(eps: List<Int>) = LengthEstimate(minutes = eps.sum() * 24, source = "tvmaze", confidence = "HIGH", at = t0, ongoing = true, episodes = eps)
    private fun series(id: Long, ep: Int, eps: List<Int>, status: Status = Status.ACTIVE, shelf: String? = null) =
        Item(id = id, title = "Made-up Show $id", type = MediaType.SERIES, moment = Moment.BEDTIME, status = status, season = 1, episode = ep, length = running(eps), shelf = shelf, addedAt = t0 - 30 * day)
    private fun manga(id: Long, ch: Int, out: Int, status: Status = Status.ACTIVE, shelf: String? = null, ongoing: Boolean? = true) =
        Item(id = id, title = "Made-up Manga $id", type = MediaType.MANGA, moment = Moment.QUICK, status = status, chapter = ch,
            length = LengthEstimate(minutes = out * 6, source = "anilist", confidence = "HIGH", at = t0, ongoing = ongoing, chapters = out), shelf = shelf, addedAt = t0 - 30 * day)

    inner class Phone(vararg start: Item) {
        var now = t0
        val items = start.associateBy { it.id }.toMutableMap()
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 500)
        val paid = mutableListOf<RpgEvent>()
        fun snap() = Snapshot(items.values.toList(), emptyList(), true, 0, emptySet(), asOf = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())
        fun round(): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            val base = h.state
            if (ev.isEmpty() && h.level == base.lastLevel) { st = base; return ev }
            st = RewardRound.pay(base, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
            paid += ev
            return ev
        }
        fun hero() = Rpg.hero(snap(), st, emptySet(), true, now)
        /** As the activation: on a hero already on the reward rules (a first round migrates it first). */
        fun on() { if (st.stable.version == 0) round(); st = st.copy(stable = st.stable.copy(encountersFrom = now)) }
        fun fights(id: Long) = st.stable.encounters[id.toString()].orEmpty().sortedWith(compareBy({ it.run }, { it.ord }))
        /** As the app: a change made now is the title's latest activity (P5-06b closeout F02). */
        fun set(i: Item) { items[i.id] = i.copy(lastActivityAt = now) }
        fun later(h: Long = hour) { now += h }
    }

    // ------------------------------------------------------------------ switched off; ids

    @Test fun shipsSwitchedOff_noFightsNoFields() {
        val p = Phone(series(1, 2, listOf(3)))
        p.round(); p.later(); p.round()
        assertTrue(p.st.stable.encounters.isEmpty())
        assertEquals(0L, p.st.stable.encountersFrom)
        val text = json.encodeToString(RpgState.serializer(), p.st)
        assertFalse(text.contains("encounters") || text.contains("encountersFrom"))
    }

    @Test fun ids_areDerived_andEveryDropReaderSeesSegmentDrops() {
        assertEquals("enc:7:s1", Encounters.id(7, 1, 1))
        assertEquals("enc:7:r2:s3", Encounters.id(7, 2, 3))
        assertTrue(Ids.isNewKindId(Encounters.id(7, 2, 3)))
        assertTrue("stage" in Ids.KINDS)
        val e = Encounter(id = Encounters.id(7, 2, 3), item = 7, run = 2, ord = 3)
        assertEquals("stage:7:r2:s3:4", Encounters.stageId(e, 4))
        assertEquals("enc:7:r2:s3:win", Encounters.winId(e))
        assertEquals("7", Encounters.runKey(7, 1, 1)); assertEquals("7:s2", Encounters.runKey(7, 1, 2)); assertEquals("7:r2:s2", Encounters.runKey(7, 2, 2))
        assertEquals("drop:7:3", Runs.dropId(7, 1, 3, 1))
        assertEquals("drop:7:s2:3", Runs.dropId(7, 1, 3, 2))
        assertEquals("drop:7:r2:s2:3", Runs.dropId(7, 2, 3, 2))
        // Runs.ofRun (completion records), the recap and the ledger class read both forms.
        assertTrue(Runs.ofRun("drop:7:s2:3", 7, 1)); assertFalse(Runs.ofRun("drop:7:s2:3", 7, 2))
        assertTrue(Runs.ofRun("drop:7:r2:s2:3", 7, 2)); assertFalse(Runs.ofRun("drop:7:r2:s2:3", 7, 1))
    }

    // ------------------------------------------------------------------ rollout (FQ04, AC 4)

    @Test fun rollout_fromSavedRecordsOnly_idempotent_andAfterAnOlderRestoreTheSame() {
        val done = manga(1, 120, 120, status = Status.FINISHED, ongoing = false).copy(finishedAt = t0 - 5 * day, totalChapters = 120)
        val reading = manga(2, 30, 200, ongoing = false).copy(totalChapters = 200)
        val caught = series(3, 3, listOf(3), status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)
        val someday = manga(4, 0, 50, status = Status.ON_HOLD, shelf = Shelf.SOMEDAY)
        val p = Phone(done, reading, caught, someday)
        p.round()
        val claimsBefore = p.st.claimed
        p.later(); p.on(); p.round()
        assertEquals(listOf("ARCHIVED:FINISH:true"), p.fights(1).map { "${it.state}:${it.cause}:${it.legacy}" })
        assertEquals("enc:1:s1", p.fights(1).single().id)
        assertEquals("ACTIVE", p.fights(2).single().state)
        assertEquals("a title already caught up is a past fight, no win", listOf("WON:CATCH_UP:true"), p.fights(3).map { "${it.state}:${it.cause}:${it.legacy}" })
        assertTrue("Someday titles get theirs when resumed", p.fights(4).isEmpty())
        assertEquals("nothing paid for the past", claimsBefore.filterNot { it.startsWith("level:") }.toSet(), p.st.claimed.filterNot { it.startsWith("level:") }.toSet())
        assertTrue(Encounters.storyWins(p.st.stable).isEmpty())
        // Run twice = same.
        val once = p.st.stable.encounters
        p.later(); p.round(); p.round()
        assertEquals(once.mapValues { (_, l) -> l.map { it.copy(at = 0) } }, p.st.stable.encounters.mapValues { (_, l) -> l.map { it.copy(at = 0) } })
        // An older backup (no encounters) restored, then the activation stamps again: the same ids, nothing paid.
        p.st = p.st.copy(stable = p.st.stable.copy(encounters = emptyMap(), encountersFrom = 0))
        p.later(); p.round()
        assertTrue(p.st.stable.encounters.isEmpty())
        p.on(); p.round()
        assertEquals(once.mapValues { (_, l) -> l.map { it.id } }, p.st.stable.encounters.mapValues { (_, l) -> l.map { it.id } })
        // Resumed: the Someday title gets its fight now.
        p.set(someday.copy(status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        assertEquals("ACTIVE", p.fights(4).single().state)
        assertEquals(p.st.stable.encountersFrom, p.st.stable.encountersFrom.also { p.later(); p.round() })
    }

    // ------------------------------------------------------------------ B30-T01: seasonless, seasonal, unknown

    @Test fun seasonlessManga_oneCatchUpWin_thenDropsAsToday_noSecondWin_countsDownChangeNothing() {
        val m = manga(1, 45, 50).copy(totalChapters = 50)
        val p = Phone(m); p.on(); p.round()
        p.set(m.copy(chapter = 50, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        val win = p.fights(1).single()
        assertEquals("WON:CATCH_UP:SEGMENT", "${win.state}:${win.cause}:${win.scope}")
        assertFalse(win.legacy)
        assertEquals(50.0, win.to)
        assertTrue("no FINISH and no kill", p.paid.none { it.kind == "kill" })
        // P5-06b (D209): the win now pays once, like a boss kill of its size.
        assertEquals(listOf("enc:1:s1:win"), p.st.claimed.filter { it.startsWith("enc:") })
        // More chapters, resumed: segment 1 keeps growing and paying its plain drop ids (no freeze for seasonless titles).
        p.set(m.copy(chapter = 50, totalChapters = 80, length = m.length!!.copy(chapters = 80))); p.later(); p.round()
        p.set(p.items[1]!!.copy(chapter = 80)); p.later(); p.round()
        assertEquals(1, p.fights(1).size)
        assertEquals(-1, p.fights(1).single().frozenDrops)
        assertTrue(p.st.claimed.any { it.startsWith("drop:1:") && !it.startsWith("drop:1:s") })
        // A second catch-up: no new win.
        p.set(p.items[1]!!.copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals(listOf(win.copy(at = 0)), p.fights(1).map { it.copy(at = 0) })
        // The provider count goes down: nothing opens, revives or pays.
        val claims = p.st.claimed
        p.set(p.items[1]!!.copy(totalChapters = 60, length = m.length.copy(chapters = 60))); p.later(); p.round()
        assertEquals(1, p.fights(1).size); assertEquals(claims, p.st.claimed)
    }

    @Test fun seasonalSeries_newSeasonOpensFight2_fight1Frozen_finishPaysEachDropOnce() {
        val s = series(1, 2, listOf(3))
        val p = Phone(s); p.on(); p.round()
        p.set(s.copy(episode = 3, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals("WON", p.fights(1).single().state)
        // Same season, a new episode out while caught up: no new fight (only new seasons, D208).
        p.set(p.items[1]!!.copy(length = running(listOf(4)))); p.later(); p.round()
        assertEquals(1, p.fights(1).size)
        // Season 2 airs: fight 2 opens from where you are; fight 1 freezes at the drops it had reached.
        p.set(p.items[1]!!.copy(length = running(listOf(4, 4)), status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        val (f1, f2) = p.fights(1)
        assertEquals("s1 frozen, s2 open", "WON/ACTIVE", "${f1.state}/${f2.state}")
        assertEquals("episode 3 of an estimated 12 = 25 %", 2, f1.frozenDrops)
        assertEquals("enc:1:s2", f2.id); assertEquals(3.0, f2.from, 0.0)
        assertNotNull(p.st.stable.bosses["1:s2"])
        // The shown boss is fight 2; fight 1 is hidden, capped.
        val h = p.hero()
        assertEquals(2, h.bosses.single().seg)
        assertEquals(1, h.hiddenBosses.single().seg); assertEquals(f1.frozenDrops, h.hiddenBosses.single().dropCap)
        // Watching on pays fight 2's own drops.
        p.set(p.items[1]!!.copy(episode = 5)); p.later(); p.round()
        assertTrue(p.st.claimed.any { it.startsWith("drop:1:s2:") })
        // A new denominator (season 2 grows) never brings HP back (anchoring).
        val hpBefore = p.hero().bosses.single().hp
        p.set(p.items[1]!!.copy(length = running(listOf(4, 6)))); p.later(); p.round()
        assertTrue(p.hero().bosses.single().hp <= hpBefore)
        // The true finish: kill once, fight 2 won by FINISH, fight 1 never past its cap, nothing twice.
        p.set(p.items[1]!!.copy(episode = 10, status = Status.FINISHED, finishedAt = p.now, length = running(listOf(4, 6)).copy(ongoing = false))); p.later(); p.round()
        assertEquals("FINISH", p.fights(1)[1].cause)
        assertEquals(1, p.paid.count { it.id == "kill:1" })
        assertEquals(9, p.st.claimed.count { it.startsWith("drop:1:s2:") })
        assertEquals(0, p.st.claimed.count { it.startsWith("drop:1:") && !it.startsWith("drop:1:s") && it.substringAfterLast(':').toInt() > f1.frozenDrops })
        assertEquals(p.paid.size, p.paid.map { it.id }.toSet().size)
        p.later(); val again = p.round()
        assertTrue(again.none { it.id.startsWith("drop:1") || it.id.startsWith("kill:1") })
    }

    @Test fun reviewF1_newSeasonSeenOnTheCaughtUpShelf_freezesAtTheReachedDrops_whichThenPayOnce() {
        // Own season counts (3, 12 eps) size segment 1: episode 1 = 8 %, episode 6 = 50 %.
        val s = series(1, 1, listOf(3)).copy(seasonEpisodes = "3,9")
        val p = Phone(s); p.on(); p.round()
        val paidBefore = p.st.claimed.count { it.startsWith("drop:1:") }
        // Watched to the newest episode and caught up in one edit (no round in between, e.g. from the web).
        p.set(s.copy(season = 2, episode = 3, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP, length = running(listOf(3, 3)))); p.later(); p.round()
        assertEquals(paidBefore, p.st.claimed.count { it.startsWith("drop:1:") })
        // Season 3 airs while it waits on the shelf.
        p.set(p.items[1]!!.copy(length = running(listOf(3, 3, 2)))); p.later(); p.round()
        val f1 = p.fights(1).first()
        assertEquals(5, f1.frozenDrops) // 6 of 12 episodes reached = 50 % = 5 drops
        // Resumed: exactly the reached drops pay, once; never one past the cap, also not after more episodes.
        p.set(p.items[1]!!.copy(status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        assertEquals((1..5).map { "drop:1:$it" }.toSet(), p.st.claimed.filter { it.startsWith("drop:1:") && !it.startsWith("drop:1:s") }.toSet())
        p.set(p.items[1]!!.copy(season = 3, episode = 2, seasonEpisodes = "3,9,2")); p.later(); p.round()
        assertEquals(5, p.st.claimed.count { it.startsWith("drop:1:") && !it.startsWith("drop:1:s") })
    }

    @Test fun reviewF2_aNewSeasonIsSizedFromEarlierSeasons_oneAiredEpisodeNeverPaysAllDrops() {
        val s = series(1, 10, listOf(10)).copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)
        val p = Phone(series(1, 9, listOf(10))); p.on(); p.round()
        p.set(s); p.later(); p.round()
        p.set(s.copy(length = running(listOf(10, 1)), status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        val f2 = p.fights(1)[1]
        assertEquals(10.0, f2.size, 0.0)
        p.set(p.items[1]!!.copy(episode = 11)); p.later(); p.round()
        assertEquals(1, p.st.claimed.count { it.startsWith("drop:1:s2:") })
        // The rest of the season airs: the run keeps its size, so each later episode still pays its step.
        p.set(p.items[1]!!.copy(length = running(listOf(10, 10)), episode = 15)); p.later(); p.round()
        assertEquals(5, p.st.claimed.count { it.startsWith("drop:1:s2:") })
    }

    @Test fun reviewF3F4_missingSegmentRunKeepsTheCap_finishWithoutRecordUsesItsOwnDate() {
        val s = series(1, 2, listOf(3))
        val p = Phone(s); p.on(); p.round()
        p.set(s.copy(episode = 3, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        p.set(p.items[1]!!.copy(length = running(listOf(3, 4)), status = Status.ACTIVE, shelf = null)); p.later(); p.round()
        val cap = p.fights(1).first().frozenDrops
        p.st = p.st.copy(stable = p.st.stable.copy(bosses = p.st.stable.bosses - "1:s2"))
        val h = p.hero()
        assertTrue(h.bosses.all { it.dropCap == cap })
        // F4: a finished title first seen after activation with no live record and an old finish date is legacy.
        val old = Item(id = 9, title = "Made-up Game", type = MediaType.GAME, moment = Moment.DECK, status = Status.FINISHED, percent = 100, finishedAt = t0 - 9 * day, addedAt = t0 - 30 * day)
        val e = Encounters.advance(p.st.stable.copy(runs = p.st.stable.runs - "9"), listOf(old), p.now, { 0 }, { 1 }).encounters["9"]!!.single()
        assertTrue(e.legacy); assertEquals(t0 - 9 * day, e.wonAt)
    }

    @Test fun ac2_aLengthChangeNeverMovesALockedPlanOrAWonResult() {
        val g = Item(id = 1, title = "Made-up Game", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, percent = 20, addedAt = t0)
        val p = Phone(g); p.on(); p.round()
        val plan = p.fights(1).single().stagePct
        val hp = p.st.stable.bosses["1"]!!.maxHp
        p.set(g.copy(percent = 30, length = LengthEstimate(minutes = 200 * 60, source = "manual", confidence = "HIGH", at = t0))); p.later(); p.round()
        assertEquals(plan, p.fights(1).single().stagePct)
        assertEquals(hp, p.st.stable.bosses["1"]!!.maxHp)
    }

    @Test fun ac7_theCatchUpEntitlementIsMadeOnce_staysOwed_andSurvivesARestore() {
        val r = manga(2, 10, 30)
        val p = Phone(r); p.on(); p.round()
        p.set(r.copy(chapter = 30, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        val story0 = com.hobbies.tracker.story.StoryState(storyFrom = t0 - day)
        val (s1, ev1) = StoryRules.reconcile(story0, StoryRules.triggers(p.st), emptyList(), p.now)
        val ent = s1.ents.single { it.trigger == "enc" }
        assertEquals(StoryRules.OWED, ent.state); assertTrue(ev1.isEmpty())
        val (s2, _) = StoryRules.reconcile(s1, StoryRules.triggers(p.st), emptyList(), p.now + hour)
        assertEquals(s1.ents, s2.ents)
        // The hero restored from its own format-22 backup gives the same trigger and entitlement.
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), p.st, PortableSettings(), true, "test", t0))
        val back = BackupFormat.decodeHero((BackupCheck.inspect(text, true) as Inspection.Ok).data.rpg!!)
        assertEquals(s1.ents, StoryRules.reconcile(story0, StoryRules.triggers(back), emptyList(), p.now).first.ents)
        assertEquals(null, StoryRules.problem(s1))
    }

    @Test fun unknownGame_noStages_wonOnlyOnFinish_byTheKill() {
        val g = Item(id = 1, title = "Made-up Game", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, hoursPlayed = 3.0, addedAt = t0 - 30 * day)
        val p = Phone(g); p.on(); p.round()
        val f = p.fights(1).single()
        assertEquals("WHOLE/0", "${f.scope}/${f.stagePct}")
        assertEquals(0 to 0, Encounters.stage(f, 0.5f))
        p.set(g.copy(status = Status.FINISHED, finishedAt = p.now, hoursPlayed = 20.0)); p.later(); p.round()
        assertEquals("WON/FINISH", p.fights(1).single().let { "${it.state}/${it.cause}" })
        assertEquals(1, p.paid.count { it.id == "kill:1" })
        // Once a length is known a plan is set (and then locked; a won fight keeps it).
        val known = Item(id = 2, title = "Made-up Game 2", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, percent = 40, addedAt = t0)
        p.set(known); p.later(); p.round()
        assertEquals(15, p.fights(2).single().stagePct)
        assertEquals(6 to 7, Encounters.stage(p.fights(2).single(), 0.95f))
    }

    @Test fun d66Exact_unknownLookUp_noWin_handEditedCatchUpPaysOnce_undoKeepsIt() {
        // An ongoing title with no look-up: on the Caught up shelf by hand, but nothing wins.
        val m = manga(1, 20, 20, ongoing = null)
        val p = Phone(m); p.on(); p.round()
        p.set(m.copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals("ACTIVE", p.fights(1).single().state)
        // With the look-up saying it is running, a hand-edited catch-up wins once; "not caught up after all" keeps the win.
        val r = manga(2, 10, 30)
        p.set(r); p.later(); p.round()
        p.set(r.copy(chapter = 30, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        val win = p.fights(2).single()
        assertEquals("WON", win.state)
        p.set(r.copy(chapter = 25, status = Status.ACTIVE)); p.later(); p.round()
        p.set(r.copy(chapter = 30, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals(listOf(win.copy(at = 0)), p.fights(2).map { it.copy(at = 0) })
        assertEquals(1, Encounters.storyWins(p.st.stable).size)
    }

    // ------------------------------------------------------------------ replay, families, story

    @Test fun replay_getsItsOwnRunFights_andFamiliesCountLegacyButPayNothing() {
        val m = manga(1, 10, 10, ongoing = false).copy(totalChapters = 10)
        val p = Phone(m); p.on(); p.round()
        p.set(m.copy(status = Status.FINISHED, finishedAt = p.now)); p.later(); p.round()
        assertEquals("WON", p.fights(1).single().state)
        // A replay: run 2 has its own fight id.
        p.st = p.st.copy(stable = p.st.stable.copy(runs = p.st.stable.runs + ("1" to p.st.stable.runs["1"]!!.copy(run = 2, runStart = p.now))))
        p.set(m.copy(status = Status.ACTIVE, chapter = 0, finishedAt = null)); p.later(); p.round()
        assertEquals(listOf("enc:1:s1", "enc:1:r2:s1"), p.fights(1).map { it.id })
        val fam = Encounters.families(p.st.stable).single()
        assertEquals(1, fam.wins)
        assertEquals("Hunter of Manga · Minion", fam.title)
        assertEquals(Stat.WIS, fam.stat)
        assertEquals(5, fam.next)
        assertTrue(p.hero().titles.any { it.id == "fam:MANGA-1:1" })
    }

    @Test fun story_catchUpWinIsAnEntitlementTrigger_finishWinIsNot() {
        val r = manga(2, 10, 30)
        val p = Phone(r); p.on(); p.round()
        p.set(r.copy(chapter = 30, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)); p.later(); p.round()
        val t = StoryRules.triggers(p.st).filter { it.kind == "enc" }
        assertEquals(1, t.size)
        assertEquals("sent:enc:2:1:1", t.single().entId)
        assertTrue(t.single().live)
        assertEquals(StoryRules.titleArc(2), t.single().arc)
        val g = Item(id = 3, title = "Made-up Game", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, percent = 50, addedAt = t0)
        p.set(g); p.later(); p.round()
        p.set(g.copy(status = Status.FINISHED, finishedAt = p.now, percent = 100)); p.later(); p.round()
        assertEquals("a finish is the finish trigger, never an encounter trigger too", 1, StoryRules.triggers(p.st).count { it.kind == "enc" })
    }

    // ------------------------------------------------------------------ C08: format 22, older apps, merge

    @Test fun format22HoldsTheFightsExactly_format21AppRefuses_emptyNotWritten_mergeKeepsLocal() {
        val s = series(1, 3, listOf(3), status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP)
        val p = Phone(series(1, 2, listOf(3))); p.on(); p.round()
        p.set(s); p.later(); p.round()
        val st = p.st
        assertTrue(st.stable.encounters.isNotEmpty())
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse(BackupCheck.inspect(text, true, current = 21) is Inspection.Ok)
        val plain = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(heroClass = "MONK"), PortableSettings(), true, "test", t0))
        val stable = ((BackupCheck.inspect(plain, true) as Inspection.Ok).data.rpg as JsonObject)["stable"] as JsonObject
        assertFalse(stable.containsKey("encounters") || stable.containsKey("encountersFrom"))
        // P7-04a (D532): an online copy without the fights is only noted on the writer phone (the merge path is retired);
        // taken over through the contract, fights, stamp, gold and claims come as one set and the phone's fights are in
        // the checked kept copy first.
        val remote = st.copy(stable = st.stable.copy(encounters = emptyMap(), encountersFrom = 0), gold = st.gold + 1)
        val d = TestReplace.book(st, remote)
        assertTrue(d.ok)
        assertEquals(remote.stable.encounters, d.state.stable.encounters); assertEquals(remote.gold, d.state.gold); assertEquals(remote.claimed, d.state.claimed)
        assertEquals(st.stable.encounters, d.kept!!.stable.encounters)
    }

    @Test fun anOlderFormatBackup_restoresWithEncountersOff() {
        val f = listOf(File("../test-fixtures/p5-05a/v20-before-wardrobe.json"), File("test-fixtures/p5-05a/v20-before-wardrobe.json")).first { it.exists() }
        val ok = BackupCheck.inspect(f.readText(), true) as Inspection.Ok
        assertEquals(20, ok.data.version)
        val hero = BackupFormat.decodeHero(ok.data.rpg!!)
        assertTrue(hero.stable.encounters.isEmpty())
        assertEquals(0L, hero.stable.encountersFrom)
        assertNull(Encounters.latest(hero.stable, 1, 1))
    }
}

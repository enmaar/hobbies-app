package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
 * P5-08a (D215–D217, D222, D322): real companions on synthetic data through the real reward round (RewardRound.prepare /
 * pay, then [Companions.round] as the store runs it), at a fixed clock. Made-up titles only.
 */
class P508aTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC

    /** A made-up manga of 100 chapters at chapter [ch] (progress = ch %). */
    private fun manga(id: Long, ch: Int, status: Status = Status.ACTIVE, shelf: String? = null, started: Boolean = true) =
        Item(id = id, title = "Made-up Manga $id", type = MediaType.MANGA, moment = Moment.QUICK, status = status, chapter = ch, totalChapters = 100,
            shelf = shelf, addedAt = t0 - 30 * day, startedAt = if (started) t0 - 20 * day else null, finishedAt = if (status == Status.FINISHED) t0 - 2 * day else null)

    inner class Phone(vararg start: Item) {
        var now = t0
        val items = start.associateBy { it.id }.toMutableMap()
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 500)
        var copyOk = true
        fun snap() = Snapshot(items.values.toList(), emptyList(), true, 0, emptySet(), asOf = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())
        fun round() {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            val base = h.state
            val paid = if (ev.isEmpty() && h.level == base.lastLevel) base else RewardRound.pay(base, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
            st = Companions.round(paid, items.values.toList(), now, copyOk)
        }
        fun c(id: Long) = st.stable.companions[id.toString()]
        fun set(i: Item) { items[i.id] = i }
        fun later(h: Long = hour) { now += h }
    }

    // ------------------------------------------------------------------ ids, rollout, baseline

    @Test fun idsAreDerivedAndRegistered_evoIsNotTheWardrobePrefix() {
        assertTrue(listOf("cmp", "cfm", "cml", "exp").all { it in Ids.KINDS })
        assertEquals("cmp:7", Companions.id(7))
        assertEquals("cfm:7:2", Companions.evoId(7, 2))
        assertTrue(Ids.isNewKindId("cmp:7") && Ids.isNewKindId("cfm:7:2"))
        assertFalse("never the wardrobe's entitlement prefix", Companions.evoId(7, 2).startsWith("evo:"))
    }

    @Test fun withoutTheSafetyCopy_noRolloutAndNothingWritten() {
        val p = Phone(manga(1, 50))
        p.copyOk = false
        p.round(); p.later(); p.round()
        assertEquals(0L, p.st.stable.companionsFrom)
        assertTrue(p.st.stable.companions.isEmpty())
    }

    @Test fun rollout_startedTitlesGetTheirFormAsBaseline_finishedGetFinalLegacy_unstartedNone_noReward() {
        val p = Phone(
            manga(1, 50), // form 1 (33 %)
            manga(2, 70), // form 2 (66 %)
            manga(3, 100, Status.FINISHED), // final, legacy (D221 A)
            manga(4, 10, Status.ON_HOLD, Shelf.SOMEDAY), // none
            manga(5, 0, Status.UP_NEXT, started = false), // none
            manga(6, 30, Status.ON_HOLD, Shelf.ABANDONED), // none (P5-09 decides)
            manga(7, 40, Status.ON_HOLD, Shelf.CAUGHT_UP), // caught up: 40 % = form 1
        )
        p.copyOk = false; p.round() // the hero on the reward rules first (like a phone that had them)
        val before = p.st
        p.copyOk = true; p.later(); p.round()
        val sr = p.st.stable
        assertEquals(p.now, sr.companionsFrom)
        assertEquals(setOf("1", "2", "3", "7"), sr.companions.keys)
        assertEquals(1, p.c(1)!!.form); assertEquals(2, p.c(2)!!.form); assertEquals(3, p.c(3)!!.form); assertEquals(1, p.c(7)!!.form)
        assertTrue(p.c(3)!!.legacy); assertFalse(p.c(1)!!.legacy)
        assertTrue("every rollout form is baseline: no clip", sr.companions.values.all { c -> c.evos.all { it.base } && Companions.pendingClips(c).isEmpty() })
        assertEquals(listOf(0, 1, 2), p.c(2)!!.evos.map { it.form })
        // Display only: nothing paid, claimed or booked because of companions.
        assertEquals(before.gold, p.st.gold)
        assertEquals(before.claimed, p.st.claimed)
        assertEquals(before.ledger, p.st.ledger)
        assertNull(Companions.problem(sr))
    }

    @Test fun rolloutAgain_changesNothing_andRoundsAreIdempotent() {
        val p = Phone(manga(1, 50))
        p.round()
        val once = p.st.stable.companions
        p.later(); p.round(); p.later(); p.round()
        assertEquals(once, p.st.stable.companions)
        assertEquals(p.st.stable, Companions.activate(p.st.stable, p.items.values.toList(), p.st.seed, p.now + day) { 1f })
    }

    // ------------------------------------------------------------------ forms

    @Test fun formsRiseOnceWithAClip_neverGoBack_finalOnlyAtFinish_caughtUpStopsAt66() {
        val p = Phone(manga(1, 10))
        p.round()
        assertEquals(0, p.c(1)!!.form)
        p.set(manga(1, 40)); p.later(); p.round()
        assertEquals(1, p.c(1)!!.form)
        assertEquals(listOf("cfm:1:1"), Companions.pendingClips(p.c(1)!!).map { it.id })
        p.later(); p.round()
        assertEquals("a second round adds nothing", 2, p.c(1)!!.evos.size)
        // An Undo back to 10 % never takes the form back.
        p.set(manga(1, 10)); p.later(); p.round()
        assertEquals(1, p.c(1)!!.form)
        // 99 % caught up: still the 66 % form, never the final one (G16: caught up is not a finish).
        p.set(manga(1, 99, Status.ON_HOLD, Shelf.CAUGHT_UP)); p.later(); p.round()
        assertEquals(2, p.c(1)!!.form)
        p.set(manga(1, 100, Status.FINISHED)); p.later(); p.round()
        assertEquals(3, p.c(1)!!.form)
        assertEquals(listOf(0, 1, 2, 3), p.c(1)!!.evos.map { it.form })
        assertEquals(listOf("cfm:1:1", "cfm:1:2", "cfm:1:3"), Companions.pendingClips(p.c(1)!!).map { it.id })
        // An undone finish (back to reading) keeps the final form; the companion is back with the hero.
        p.set(manga(1, 90)); p.later(); p.round()
        assertEquals(3, p.c(1)!!.form)
        assertEquals(Companions.Where.HERO, Companions.where(p.c(1)!!, p.items[1]))
        assertNull(Companions.problem(p.st.stable))
    }

    @Test fun aJumpPastTwoThresholds_givesBothForms_oneClipCoversThem() {
        val p = Phone(manga(1, 5))
        p.round()
        p.set(manga(1, 80)); p.later(); p.round()
        val c = p.c(1)!!
        assertEquals(2, c.form)
        assertEquals(listOf("cfm:1:1", "cfm:1:2"), Companions.pendingClips(c).map { it.id })
        val shown = Companions.markShown(p.st.stable, Companions.pendingClips(c).map { it.id }.toSet())
        assertTrue(Companions.pendingClips(shown.companions.getValue("1")).isEmpty())
        assertEquals(shown, Companions.markShown(shown, setOf("cfm:1:1", "cfm:9:9")))
    }

    @Test fun replayKeepsOneCompanion_andNeverReachesAFormTwice() {
        val p = Phone(manga(1, 100, Status.FINISHED))
        p.round()
        val first = p.c(1)!!
        // A replay: the title is read again from the start (status back to reading, progress 0).
        p.set(manga(1, 0)); p.later(); p.round()
        p.set(manga(1, 50)); p.later(); p.round()
        assertEquals(1, p.st.stable.companions.size)
        assertEquals(first.id, p.c(1)!!.id)
        assertEquals(3, p.c(1)!!.form)
        assertEquals(first.evos, p.c(1)!!.evos)
    }

    @Test fun aTitleStartedAfterTheRollout_joinsWithItsFormAsBaseline() {
        val p = Phone(manga(1, 10))
        p.round()
        p.set(manga(2, 0, Status.UP_NEXT, started = false)); p.later(); p.round()
        assertNull(p.c(2))
        p.set(manga(2, 45)); p.later(); p.round()
        assertEquals(1, p.c(2)!!.form)
        assertTrue(p.c(2)!!.evos.all { it.base })
        assertEquals(p.now, p.c(2)!!.born)
    }

    @Test fun theSameHeroSeedGivesTheSameCreature_otherTitlesDiffer() {
        val a = Companions.born(manga(1, 0), 4242L, 0, t0)
        val b = Companions.born(manga(1, 0), 4242L, 2, t0 + day)
        val other = Companions.born(manga(2, 0), 4242L, 0, t0)
        assertEquals(a.seed, b.seed); assertEquals(a.plan, b.plan); assertEquals(a.name, b.name)
        assertNotEquals(a.seed, other.seed)
        // Same markings and palette in every form (identity); only the shape grows (D314 checked on the rig).
        assertEquals(CompanionRig.look(a.seed), CompanionRig.look(b.seed))
    }

    // ------------------------------------------------------------------ names

    @Test fun rename_cleansAndRefuses() {
        val p = Phone(manga(1, 10))
        p.round()
        assertEquals("Biscuit the Brave", Companions.rename(p.st.stable, 1, "  Biscuit   the Brave ")!!.companions.getValue("1").name)
        assertNull(Companions.rename(p.st.stable, 1, "   "))
        assertNull(Companions.rename(p.st.stable, 1, "x".repeat(Companions.NAME_MAX + 1)))
        assertNull(Companions.rename(p.st.stable, 1, "a\u0007b"))
        assertNull("no such companion", Companions.rename(p.st.stable, 9, "Biscuit"))
    }

    // ------------------------------------------------------------------ many titles, rotation, night

    @Test fun twelveActiveTitles_allReachable_threeOnScreenRotating() {
        val p = Phone(*(1L..12L).map { manga(it, (it * 7).toInt()) }.toTypedArray())
        p.round()
        val with = Companions.withHero(p.st.stable, p.items.values.toList())
        assertEquals(12, with.size)
        val seen = HashSet<Int>()
        var t = 0f
        while (t < Companions.ROTATE_S * 4) { val r = Companions.rotation(12, t); assertTrue(r.count() <= Companions.ON_SCREEN); seen += r; t += 1f }
        assertEquals((0 until 12).toSet(), seen)
        assertEquals(0 until 2, Companions.rotation(2, 999f))
        assertEquals(0 until 3, Companions.rotation(5, Float.NaN))
    }

    @Test fun nightSleeps_clipsWaitInTheCarAtNightAndWithMotionOff() {
        assertEquals(CompanionAction.SLEEP, Companions.action(night = true, base = CompanionAction.WALK))
        assertEquals(CompanionAction.WALK, Companions.action(night = false, base = CompanionAction.WALK))
        assertTrue(Companions.clipMayPlay(driving = false, night = false, still = false))
        assertFalse(Companions.clipMayPlay(driving = true, night = false, still = false))
        assertFalse(Companions.clipMayPlay(driving = false, night = true, still = false))
        assertFalse(Companions.clipMayPlay(driving = false, night = false, still = true))
    }

    @Test fun everyActionReallyMovesPieces_andEachFormIsGrander() {
        for (plan in BodyPlan.entries) for (a in CompanionAction.entries) {
            val poses = (0 until 12).map { CompanionRig.pose(plan, a, it * 0.37f) }.toSet()
            assertTrue("$plan $a moves", poses.size > 1)
        }
        val forms = (0 until Companions.FORMS).map { CompanionRig.form(it, Companions.FORMS) }
        forms.zipWithNext().forEach { (x, y) -> assertTrue(y.scale > x.scale && y.tail > x.tail && y.span > x.span && y.horns >= x.horns) }
        assertTrue(forms.last().aura > 0f && forms.dropLast(1).all { it.aura == 0f })
        // D314 (review r1 B-F2): every form adds a new feature, never only size.
        val feats = forms.map { CompanionRig.features(it) }
        feats.zipWithNext().forEach { (x, y) -> assertTrue("$y adds to $x", y.containsAll(x) && y.size > x.size) }
        assertEquals(setOf("horns", "mane", "spines", "crown", "tailglow", "aura"), feats.last())
    }

    @Test fun reviewR1_lonePiecesOfAnEmojiAndPicturesAreRefused_badOnlineRecordsAreNotDrawn() {
        assertNull("a split emoji", Companions.cleanName("Ab\uD83D"))
        assertNull(Companions.cleanName("\uDE00x"))
        assertEquals("A\uD83D\uDE00", Companions.cleanName("A\uD83D\uDE00"))
        val p = Phone(manga(1, 50), manga(2, 10))
        p.round()
        val c = p.c(1)!!
        assertNotNull(Companions.problem(p.st.stable.copy(companions = mapOf("1" to c.copy(evos = c.evos.map { it.copy(asset = "pic.x") })))))
        val bad = p.st.stable.copy(companions = p.st.stable.companions + ("2" to p.c(2)!!.copy(forms = 1)))
        assertEquals(listOf(1L), Companions.withHero(bad, p.items.values.toList()).map { it.first.item })
    }

    // ------------------------------------------------------------------ save format 23

    @Test fun format23HoldsTheCompanionsExactly_format22AppRefuses_emptyNotWritten() {
        val p = Phone(manga(1, 10), manga(2, 100, Status.FINISHED))
        p.round(); p.set(manga(1, 50)); p.later(); p.round()
        val st = p.st.copy(stable = Companions.rename(p.st.stable, 1, "Biscuit")!!)
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse(BackupCheck.inspect(text, true, current = 22) is Inspection.Ok)
        val plain = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(heroClass = "MONK"), PortableSettings(), true, "test", t0))
        val stable = ((BackupCheck.inspect(plain, true) as Inspection.Ok).data.rpg as JsonObject)["stable"] as JsonObject
        assertFalse(stable.containsKey("companions") || stable.containsKey("companionsFrom") || stable.containsKey("giftsFrom"))
    }

    @Test fun damagedCompanions_refuseTheWholeBackup() {
        val p = Phone(manga(1, 50))
        p.round()
        val c = p.c(1)!!
        fun refused(sr: StableRewards): Boolean {
            val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), p.st.copy(stable = sr), PortableSettings(), true, "test", t0))
            return BackupCheck.inspect(text, true) is Inspection.Problem
        }
        val sr = p.st.stable
        assertFalse(refused(sr))
        assertTrue(refused(sr.copy(companionsFrom = 0)))
        assertTrue(refused(sr.copy(companions = mapOf("1" to c.copy(id = "cmp:2")))))
        assertTrue(refused(sr.copy(companions = mapOf("2" to c))))
        assertTrue(refused(sr.copy(companions = mapOf("1" to c.copy(form = 3)))))
        assertTrue(refused(sr.copy(companions = mapOf("1" to c.copy(evos = c.evos.drop(1))))))
        assertTrue(refused(sr.copy(companions = mapOf("1" to c.copy(name = "")))))
        assertTrue(refused(sr.copy(companions = mapOf("1" to c.copy(forms = 5)))))
        assertTrue(refused(sr.copy(companions = mapOf("1" to c.copy(evos = c.evos.map { it.copy(id = "evo:1:${it.form}") })))))
        // P5-09 lifted the "no life events yet" rule (D218): a fall is valid now; an unknown kind or a broken order is not.
        assertFalse(refused(sr.copy(companions = mapOf("1" to c.copy(life = listOf(CompanionLife("cml:1:1", "fell", t0)))))))
        assertTrue(refused(sr.copy(companions = mapOf("1" to c.copy(life = listOf(CompanionLife("cml:1:1", "vanished", t0)))))))
        assertTrue(refused(sr.copy(companions = mapOf("1" to c.copy(life = listOf(CompanionLife("cml:1:1", "revived", t0)))))))
        assertTrue(refused(sr.copy(giftsFrom = -1)))
    }

    @Test fun anOlderFormatBackup_restoresWithoutCompanions_andTheNextRoundRollsOutAgainAsBaseline() {
        val f = listOf(File("../test-fixtures/p5-05a/v20-before-wardrobe.json"), File("test-fixtures/p5-05a/v20-before-wardrobe.json")).first { it.exists() }
        val ok = BackupCheck.inspect(f.readText(), true) as Inspection.Ok
        val hero = BackupFormat.decodeHero(ok.data.rpg!!)
        assertTrue(hero.stable.companions.isEmpty())
        assertEquals(0L, hero.stable.companionsFrom)
        // A restored pre-rollout save on a phone with titles in progress: the rollout again, baseline only.
        val p = Phone(manga(1, 80))
        p.st = p.st.copy(stable = p.st.stable.copy(companions = emptyMap(), companionsFrom = 0))
        p.round()
        assertTrue(p.c(1)!!.evos.all { it.base })
    }

    @Test fun replaceKeepsThePhonesCompanions_andAddsOnlyTheOnlineCopysOwn() {
        val p = Phone(manga(1, 50), manga(2, 10))
        p.round()
        val st = p.st.copy(stable = Companions.rename(p.st.stable, 1, "Biscuit")!!)
        // P7-04a (D532): through the contract's replace (Companions.forReplace), the only way an online hero arrives.
        // An online copy written back by an older app (no companions) never wipes them.
        val bare = st.copy(stable = st.stable.copy(companions = emptyMap(), companionsFrom = 0), gold = st.gold + 1)
        assertEquals(st.stable.companions, TestReplace.pure(st, bare).stable.companions)
        // The phone's own record wins over an online one; a companion only online is kept.
        val other = Companions.born(manga(3, 0), st.seed, 0, t0)
        val remote = st.copy(stable = st.stable.copy(companions = st.stable.companions + ("1" to st.stable.companions.getValue("1").copy(name = "Online")) + ("3" to other)))
        val merged = TestReplace.pure(st, remote).stable
        assertEquals("Biscuit", merged.companions.getValue("1").name)
        assertNotNull(merged.companions["3"])
        // A damaged online copy is ignored.
        val bad = st.copy(stable = st.stable.copy(companions = mapOf("4" to other)))
        assertEquals(st.stable.companions, TestReplace.pure(st, bad).stable.companions)
    }
}

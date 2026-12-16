package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

/**
 * P5-08a ChatGPT closeout (F01–F05): failing-first tests on synthetic data, made-up titles only. F06/F07 (clip visibility,
 * rename dialog) are UI and proven by the targeted emulator run (smoke section P5-08a).
 */
class P508aCloseoutTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L

    private fun manga(id: Long, ch: Int, status: Status = Status.ACTIVE) =
        Item(id = id, title = "Made-up Manga $id", type = MediaType.MANGA, moment = Moment.QUICK, status = status, chapter = ch, totalChapters = 100,
            addedAt = t0 - 30 * day, startedAt = t0 - 20 * day, finishedAt = if (status == Status.FINISHED) t0 - 2 * day else null)

    /** The phone after its rollout (checked copy) and one more round at [now]. */
    private fun rolled(vararg items: Item, now: Long = t0): RpgState {
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 500)
        val snap = Snapshot(items.toList(), emptyList(), true, 0, emptySet(), asOf = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())
        val (h, ev) = RewardRound.prepare(st, snap, emptySet(), true, now)
        st = if (ev.isEmpty() && h.level == h.state.lastLevel) h.state else RewardRound.pay(h.state, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
        return Companions.round(st, items.toList(), now, true)
    }

    private fun refused(st: RpgState): Boolean {
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        return BackupCheck.inspect(text, true) is Inspection.Problem
    }

    @Test fun f01_onlyCanonicalKeys_aliasesRefused_andAnAliasedOnlineCopyIsIgnored() {
        val st = rolled(manga(1, 50))
        val c = st.stable.companions.getValue("1")
        assertFalse(refused(st))
        for (alias in listOf("01", "+1", "1 ", "001")) assertTrue(alias, refused(st.copy(stable = st.stable.copy(companions = mapOf(alias to c)))))
        // "01" and "1" together can't make one title's companion twice (P7-04a: the contract's replace ignores such a copy).
        val remote = st.copy(stable = st.stable.copy(companions = mapOf("01" to c.copy(name = "Alias"), "1" to c)))
        val merged = TestReplace.pure(st, remote).stable
        assertEquals(setOf("1"), merged.companions.keys)
        assertEquals(c.name, merged.companions.getValue("1").name)
        assertNull(Companions.problem(merged))
    }

    @Test fun f02_aPhoneNotMigratedYet_takesOnlyCheckedOnlineCompanions_alsoInTheRecoveryReplace() {
        val good = rolled(manga(1, 50))
        val bare = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L) // stable version 0
        assertEquals(0, bare.stable.version)
        // A damaged online copy: none of its companions arrive (the next round rolls out again, baseline).
        val c = good.stable.companions.getValue("1")
        val bad = good.copy(stable = good.stable.copy(companions = mapOf("01" to c)))
        val m = TestReplace.pure(bare, bad).stable
        assertTrue(m.companions.isEmpty())
        assertEquals(0L, m.companionsFrom)
        assertNull(Companions.problem(m))
        // A good online copy is taken as it is.
        assertEquals(good.stable, TestReplace.pure(bare, good).stable)
        // The recovery replace uses the same check; the phone's own companions are kept over the online ones.
        val r = Companions.forReplace(good.stable, bad.stable)
        assertEquals(good.stable.companions, r.companions)
        assertEquals(good.stable.companionsFrom, r.companionsFrom)
        assertNull(Companions.problem(r))
        assertTrue(Companions.forReplace(bare.stable, bad.stable).companions.isEmpty())
    }

    @Test fun f03_strictFormat23_giftsIdentityVersionAndHistory() {
        val st = rolled(manga(1, 10))
        val later = Companions.advance(st.stable, listOf(manga(1, 80)), st.seed, t0 + day) { 0.8f }
        val c = later.companions.getValue("1")
        assertTrue(c.evos.size == 3 && c.evos[0].base && !c.evos[1].base)
        fun bad(x: CompanionRec) = refused(st.copy(stable = later.copy(companions = mapOf("1" to x))))
        assertFalse(bad(c))
        // P5-10 lifted "gifts stay 0" (D219/D224): a stamp after the rollout is valid now; without companions it is refused.
        assertFalse("P5-10: gifts may be on", refused(st.copy(stable = later.copy(giftsFrom = t0))))
        assertTrue("gifts without companions", refused(st.copy(stable = later.copy(companions = emptyMap(), companionsFrom = 0, giftsFrom = t0))))
        assertTrue("identity version 2 is a newer app's", bad(c.copy(idv = 2)))
        assertTrue("a baseline form after a reached one", bad(c.copy(evos = c.evos.mapIndexed { i, e -> if (i == 2) e.copy(base = true) else e })))
        // Verification r1 H1: times are not ordered by the check (a clock set back must not block backups).
        assertFalse("a form stamped before the birth", bad(c.copy(evos = c.evos.mapIndexed { i, e -> if (i == 1) e.copy(at = c.born - 1) else e })))
        assertTrue("a baseline form not from the birth", bad(c.copy(evos = c.evos.mapIndexed { i, e -> if (i == 0) e.copy(at = c.born + 1) else e })))
        assertTrue("a legacy companion not in its final form", bad(c.copy(legacy = true)))
        // The one intended forward fallback stays: an unknown rig template (a newer app's) restores and draws four-legged.
        assertFalse(bad(c.copy(plan = "SERPENT")))
        assertEquals(BodyPlan.QUAD, Companions.plan(c.copy(plan = "SERPENT")))
    }

    @Test fun f04_aClipMarksOnlyTheFormsItShowed_forTheSameCompanionOnly() {
        val st = rolled(manga(1, 10))
        val a = Companions.advance(st.stable, listOf(manga(1, 40)), st.seed, t0 + day) { 0.4f }
        val atStart = Companions.pendingClips(a.companions.getValue("1")).map { it.id }.toSet()
        assertEquals(setOf("cfm:1:1"), atStart)
        // A further form arrives while the clip plays: the old clip doesn't mark it.
        val b = Companions.advance(a, listOf(manga(1, 70)), st.seed, t0 + 2 * day) { 0.7f }
        val c = b.companions.getValue("1")
        val done = Companions.markShownFor(b, c.id, c.seed, atStart)!!
        assertEquals(listOf("cfm:1:2"), Companions.pendingClips(done.companions.getValue("1")).map { it.id })
        // Another companion under that id now (a restore or replacement): refused.
        assertNull(Companions.markShownFor(b, c.id, c.seed + 1, atStart))
        assertNull(Companions.markShownFor(b.copy(companions = emptyMap()), c.id, c.seed, atStart))
        // Ids that aren't waiting any more change nothing.
        assertEquals(done, Companions.markShownFor(done, c.id, c.seed, atStart))
    }

    @Test fun f05_thePhonesRolloutTimeStays_andANotRolledOutPhoneTakesNoOnlineCompanions() {
        val st = rolled(manga(1, 50), now = t0 + day)
        val earlier = st.copy(stable = st.stable.copy(companionsFrom = t0 - day,
            companions = st.stable.companions + ("3" to Companions.born(manga(3, 0), st.seed, 0, t0 - day))))
        // P7-04a (D532): through the contract's replace (Companions.forReplace), the only way an online hero arrives.
        val m = TestReplace.pure(st, earlier).stable
        assertEquals(st.stable.companionsFrom, m.companionsFrom)
        assertNotNull(m.companions["3"])
        // After a restore of a pre-rollout save: nothing comes back from the online copy before this phone's own rollout.
        val restored = st.copy(stable = st.stable.copy(companions = emptyMap(), companionsFrom = 0))
        // (P7-04a: the retired merge took none here; the replace takes the CHECKED online rollout whole, its own stamp with
        // it, never mixed with the phone's: Companions.forReplace on a phone that hasn't rolled out.)
        val n = TestReplace.pure(restored, earlier).stable
        assertEquals(earlier.stable.companionsFrom, n.companionsFrom)
        assertEquals(earlier.stable.companions, n.companions)
        assertNull(Companions.problem(n))
    }

    @Test fun verifyH1_aClockSetBack_neverStampsAFormBeforeTheBirth_andBackupsStillPass() {
        val st = rolled(manga(1, 10))
        val born = st.stable.companions.getValue("1").born
        val back = Companions.advance(st.stable, listOf(manga(1, 80)), st.seed, born - 3 * day) { 0.8f }
        val c = back.companions.getValue("1")
        assertEquals(2, c.form)
        assertTrue(c.evos.all { it.at >= born })
        assertFalse(refused(st.copy(stable = back)))
    }
}

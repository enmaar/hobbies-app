package com.hobbies.tracker.fitness

import com.hobbies.tracker.habit.HabitView
import com.hobbies.tracker.privatebox.PrivateClaim
import com.hobbies.tracker.privatebox.PrivateRecord
import com.hobbies.tracker.rpg.FitnessLook
import com.hobbies.tracker.rpg.HeroIdentity
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityPicture
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Wardrobe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5-05a AC 8 (I02, D202): strength-stage looks live only in the private box. One look per version and stage, only for a
 * stage claimed after the wardrobe started (no retro look), the bonus or a missed week never makes or removes one, and
 * every id and job trigger comes from the box's own secret (stable, opaque, not computable from the hero file).
 */
class P505aFitnessTest {
    private val t0 = 1_796_040_000_000L
    private val hid = "hid_" + "b".repeat(32)
    private val box = "c".repeat(64)

    private fun hero(): RpgState {
        val sheet = Identity.SHEET.mapIndexed { i, s -> IdentityPicture(s, 1, "hero.$hid.v1.$s.r1", 1, "%064x".format(i + 1)) }
        val v = IdentityVersion(1, t0 - 10_000, Identity.APPROVED, "A synthetic traveller.", round = 1, sheetRound = 1, sheet = sheet, approvedAt = t0 - 5_000)
        val st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 86_400_000L, seed = 4242L, identity = HeroIdentity(hid, listOf(v), shown = 1, usedV = 1))
        return Wardrobe.activate(st, 7, t0)
    }

    private fun view(claims: Map<Int, Long>, looks: List<FitnessLook> = emptyList(), bonus: Boolean = true, key: String? = null): HabitView {
        val c = claims.map { (n, at) -> PrivateClaim(FitnessIds.muscle(n), at, 0) } + (if (bonus) listOf(PrivateClaim("habit:fitness:2026-12-14:bonus3", t0 + 10, 5)) else emptyList())
        val recs = looks.map { FitnessLooks.record(it, t0) } + listOfNotNull(key?.let { PrivateRecord(FitnessLooks.KEY_ID, FitnessLooks.KEY_KIND, t0, t0, false, FitnessLooks.keyBody(it)) })
        return HabitView(emptyMap(), emptyMap(), c.associateBy { it.eventId }, 1, recs)
    }

    @Test fun ac8_strengthStage_afterActivation_oneLookOnce_noRetro_bonusMakesNone() {
        val st = hero()
        val ver = Identity.shown(st.identity)!!
        assertEquals("stage 1 before activation: baseline only; stage 2 after: one look; the bonus never", listOf(2), FitnessLooks.stagesDue(view(mapOf(1 to t0 - 1, 2 to t0 + 5)), st, ver))
        val look = FitnessLooks.look(box, hid, 1, 2, t0 + 6)
        assertTrue("recorded once: due no more", FitnessLooks.stagesDue(view(mapOf(1 to t0 - 1, 2 to t0 + 5), listOf(look)), st, ver).isEmpty())
        assertEquals(listOf(look), FitnessLooks.list(view(emptyMap(), listOf(look)), hid))
        assertEquals("one record per version and stage", FitnessLooks.record(look, t0).id, FitnessLooks.record(look.copy(token = "fedcba9876543210"), t0 + 1).id)
        assertTrue("not started: nothing", FitnessLooks.stagesDue(view(mapOf(2 to t0 + 5)), st.copy(wardrobe = com.hobbies.tracker.rpg.WardrobeState()), ver).isEmpty())
        // A missed week removes nothing: the look record stays whatever the claims say.
        assertEquals(1, FitnessLooks.list(view(emptyMap(), listOf(look), bonus = false), hid).size)
        assertTrue("PENDING looks are not wearable", FitnessLooks.privateIds(view(emptyMap(), listOf(look)), hid).isEmpty())
        assertEquals(setOf(look.wlk), FitnessLooks.privateIds(view(emptyMap(), listOf(look.copy(state = Wardrobe.READY))), hid))
    }

    @Test fun ac8_idsAndTriggers_fromTheBoxSecret_stableOpaque() {
        val f = FitnessLooks.look(box, hid, 1, 3, t0)
        assertEquals("same box, version, stage: the same look (a lost save re-finds it)", f, FitnessLooks.look(box, hid, 1, 3, t0))
        assertTrue(FitnessLook.TOKEN.matches(f.token) && Wardrobe.ID.matches(f.wlk))
        assertTrue("another box key: other id and token", FitnessLooks.look("d".repeat(64), hid, 1, 3, t0).let { it.wlk != f.wlk && it.token != f.token })
        val heroKey = Wardrobe.heroKey(hero())
        assertTrue("the hero file's key can't make the fitness trigger", Wardrobe.jobTrigger(heroKey, hid, 1, FitnessLook.key(hid, 1, 3)) != "t${f.token}")
        assertTrue("the same shape as every gear look's trigger", Regex("^t[0-9a-f]{16}$").matches("t${f.token}") && Regex("^t[0-9a-f]{16}$").matches(Wardrobe.jobTrigger(heroKey, hid, 1, "w2")))
        assertEquals(box, FitnessLooks.boxKey(view(emptyMap(), key = box)))
        assertNull(FitnessLooks.boxKey(view(emptyMap())))
        assertNull("a damaged key record is not a key", FitnessLooks.boxKey(HabitView(emptyMap(), emptyMap(), emptyMap(), 1, listOf(PrivateRecord(FitnessLooks.KEY_ID, FitnessLooks.KEY_KIND, t0, t0, false, "{}")))))
    }

    @Test fun ac8_hiddenWhileTheFitnessHabitIsOff_recordsKept() {
        val look = FitnessLooks.look(box, hid, 1, 2, t0).copy(state = Wardrobe.READY)
        val v = view(emptyMap(), listOf(look))
        assertTrue("fitness off (no settings): nothing shown", FitnessLooks.shown(v, hid).isEmpty())
        assertEquals("but kept", 1, FitnessLooks.list(v, hid).size)
    }

    @Test fun f04_anotherHerosStrengthLooks_neverFound_ownRecordPerHero() {
        val st = hero()
        val ver = Identity.shown(st.identity)!!
        val other = "hid_" + "e".repeat(32)
        val theirs = FitnessLooks.look(box, other, 1, 2, t0 + 6)
        val v = view(mapOf(2 to t0 + 5), listOf(theirs))
        assertTrue("not this hero's", FitnessLooks.list(v, hid).isEmpty())
        assertEquals("this hero's stage 2 is still due (its own look)", listOf(2), FitnessLooks.stagesDue(v, st, ver))
        val mine = FitnessLooks.look(box, hid, 1, 2, t0 + 7)
        assertTrue("one record per hero, version and stage", FitnessLooks.record(mine, t0).id != FitnessLooks.record(theirs, t0).id)
        assertTrue(mine.wlk != theirs.wlk && mine.token != theirs.token)
        assertTrue(FitnessLooks.privateIds(view(emptyMap(), listOf(theirs.copy(state = Wardrobe.READY))), hid).isEmpty())
    }
}

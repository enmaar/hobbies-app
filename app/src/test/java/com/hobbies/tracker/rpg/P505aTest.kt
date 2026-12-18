package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.generation.GenAsset
import com.hobbies.tracker.generation.GenJob
import com.hobbies.tracker.generation.GenKeys
import com.hobbies.tracker.generation.GenPrivacy
import com.hobbies.tracker.generation.GenRules
import com.hobbies.tracker.generation.GenState
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.generation.WardrobeJobs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P5-05a (D200–D203): the wardrobe record. Covers the design's acceptance criteria that are pure rules: AC 1 (B27-T02, wear
 * changes nothing earned; locked can't be worn), AC 2 (purchase, Undo, re-buy ref), AC 3 (fallback chain), AC 4 (one job per
 * trigger, re-attach after restore, a surprise Undo never raises a tier), AC 5 (identity version + sheet SHA on every look),
 * AC 6 (pin stays), AC 7 (baseline, no back-fill), AC 8b (fitness looks: never in the hero file,
 * opaque online; AC 8 itself is in fitness/P505aFitnessTest), AC 10 (format 21, format-20 app refuses, golden v20 file, merge/replace keep looks), AC 10b (I07 worn house).
 */
class P505aTest {
    private val t0 = 1_796_040_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun wlk() = Ids.minted("wlk")
    private val hid = "hid_" + "b".repeat(32)

    private fun base(cls: String? = "MONK") = Ledger.ensure(RpgState(heroClass = cls, name = "Test", startedAt = t0 - 86_400_000L, seed = 4242L, gold = 2_000, goldEarned = 3_000,
        shards = 9, home = 2, perks = mapOf("SCHOLAR" to 1), claimed = setOf("drop:1:10", "kill:1"), lastLevel = 7), t0 - 1, "update")

    /** An approved identity version 1 (pure data, as P5-04 leaves it). */
    private fun withHero(st: RpgState): RpgState {
        val sheet = Identity.SHEET.mapIndexed { i, s -> IdentityPicture(s, 1, "hero.$hid.v1.$s.r1", 1, "%064x".format(i + 1)) }
        val v = IdentityVersion(1, t0 - 10_000, Identity.APPROVED, "A synthetic traveller.", round = 1, sheetRound = 1, sheet = sheet, approvedAt = t0 - 5_000)
        return st.copy(identity = HeroIdentity(hid, listOf(v), shown = 1, usedV = 1))
    }

    private fun on(st: RpgState = base(), level: Int = 7, now: Long = t0) = Wardrobe.activate(st, level, now)
    private fun cur(st: RpgState, level: Int = 7) = Wardrobe.tiers(st, level)

    private fun job(target: String, ent: String, state: GenState = GenState.READY, history: String = "h1", n: Int = 1) = GenJob(
        "job_" + "%032x".format(n), "hero", target, 1, ent, history, 1, 0, "std", 1, GenPrivacy.ORDINARY, "mock-hero", 0, 1, state, t0, t0,
        asset = if (state == GenState.READY) GenAsset("%064x".format(100 + n), 10, "image/png", 64, 64, "gen:x", null, null, null) else null, storedVersion = 1)

    // ------------------------------------------------------------------ AC 1 (B27-T02)

    @Test fun ac1_wearingAnyOwnedTier_changesNothingButTheWardrobe_lockedRefused() {
        val heroes = HeroClass.entries.map { base(it.name) } + base(null) + withHero(base())
        for (h0 in heroes) {
            val h = on(h0)
            val c = cur(h)
            for (slot in listOf(Wardrobe.WEAPON, Wardrobe.ARMOR, Wardrobe.HOME)) {
                for (t in 0..Wardrobe.ownedMax(h.wardrobe, slot, c)) {
                    val w = Wardrobe.wear(h, slot, t.toString(), c)!!
                    assertEquals("${h.heroClass} $slot $t: only the wardrobe changed", h, w.copy(wardrobe = h.wardrobe))
                    assertEquals(Ledger.balances(h), Ledger.balances(w))
                    assertEquals(h.ledger, w.ledger)
                }
                assertNull("$slot: a tier beyond the owned one can't be worn", Wardrobe.wear(h, slot, (Wardrobe.ownedMax(h.wardrobe, slot, c) + 1).toString(), c))
            }
            assertNull("bad spelling refused", Wardrobe.wear(h, Wardrobe.WEAPON, "01", c))
            assertNull("an unearned aura can't be worn", Wardrobe.wear(h, Wardrobe.AURA, Wardrobe.AURA_GLOW, c))
            assertNull("an unknown look can't be worn", Wardrobe.wear(h, Wardrobe.LOOK, wlk(), c))
            assertNull("not started: nothing", Wardrobe.wear(h0, Wardrobe.WEAPON, "0", c))
        }
    }

    @Test fun ac1_dressedDrawsTheWornTiers_numbersKeepThePower_invalidPointerFallsBack() {
        val h = on(base().copy(shards = 40)) // weapon tier 5
        val c = cur(h)
        assertEquals(5, c.weapon)
        val w = Wardrobe.wear(h, Wardrobe.WEAPON, "2", c)!!
        assertEquals(2, Wardrobe.worn(w, c).weapon)
        // A restore of an older save (owned only up to 1) ignores the pointer.
        val older = w.copy(shards = 3, wardrobe = w.wardrobe.copy(peak = WardrobePeak(1, 0, 0)))
        assertEquals(1, Wardrobe.worn(older, cur(older)).weapon)
        assertEquals("pointer to tier 2 is not owned there: follows power", Wardrobe.weaponTier(3), Wardrobe.worn(older.copy(wardrobe = older.wardrobe.copy(shown = mapOf("weapon" to "9"))), cur(older)).weapon)
    }

    // ------------------------------------------------------------------ owned = highest ever, never down (§3.1, AC 4)

    @Test fun peak_neverDrops_andASurpriseInsideItsUndoWindow_raisesNothing() {
        var st = on(base())
        assertEquals(Wardrobe.weaponTier(9), st.wardrobe.peak.weapon)
        // A surprise just paid 7 gear pieces (9 -> 16 = tier 3); while it can be undone the peak stays.
        val gift = SurpriseGift(at = t0, shards = 7)
        st = st.copy(shards = 16, recentSurprises = mapOf("chest:9" to gift))
        assertEquals(2, Wardrobe.advance(st, 7, 0, t0 + 60_000).wardrobe.peak.weapon)
        // Undone: back to 9 pieces; no weapon trigger ever started.
        val undone = Wardrobe.advance(st.copy(shards = 9, recentSurprises = emptyMap()), 7, 0, t0 + 120_000)
        assertEquals(2, undone.wardrobe.peak.weapon)
        // Kept past the window: now owned, and it stays after the pieces go down again.
        val kept = Wardrobe.advance(st, 7, 0, t0 + Surprises.UNDO_WINDOW_MS + 1)
        assertEquals(3, kept.wardrobe.peak.weapon)
        val lower = Wardrobe.advance(kept.copy(shards = 0), 1, 0, t0 + Surprises.UNDO_WINDOW_MS + 2)
        assertEquals(WardrobePeak(3, Wardrobe.armorTier(7), 2), lower.wardrobe.peak)
        assertEquals("owned stays wearable", 3, Wardrobe.ownedMax(lower.wardrobe, Wardrobe.WEAPON, cur(lower, 1)))
        assertEquals("unchanged = same object", lower, Wardrobe.advance(lower, 1, 0, t0 + Surprises.UNDO_WINDOW_MS + 3))
        assertEquals("not started: nothing", base(), Wardrobe.advance(base(), 30, 40, t0))
    }

    @Test fun auras_earnedOnlyByMilestones_neverTakenAway() {
        var st = on(base())
        st = Wardrobe.advance(st, 28, 29, t0) // armour tier 9 at level 28
        assertEquals(listOf(Wardrobe.AURA_GLOW), st.wardrobe.earned)
        st = Wardrobe.advance(st, 28, 30, t0)
        assertEquals(listOf(Wardrobe.AURA_GLOW, Wardrobe.AURA_EMBER), st.wardrobe.earned)
        st = Wardrobe.advance(st, 28, 0, t0)
        assertEquals(2, st.wardrobe.earned.size)
        val worn = Wardrobe.wear(st, Wardrobe.AURA, Wardrobe.AURA_EMBER, cur(st, 28))!!
        assertEquals(st, worn.copy(wardrobe = st.wardrobe))
        assertEquals(Wardrobe.AURA_EMBER, Wardrobe.worn(worn, cur(worn, 28)).aura)
    }

    // ------------------------------------------------------------------ AC 2: purchase, Undo, re-buy

    @Test fun ac2_buyOnce_notEnoughGoldNothing_undoInTwoMinutes_exactGoldBack_linkedCorrection() {
        val st = on(base()).let { it.copy(vault = Vault.put(it.vault, VaultEntry("vault:other", null, "home", t0, Vault.READY, Vault.PREVIEW, "x", "y"))) }
        val cost = Gear.homeCost[2]
        val bought = Shop.home(st, t0)!!
        assertEquals(3, bought.home); assertEquals(st.gold - cost, bought.gold); assertEquals(st.goldEarned, bought.goldEarned)
        assertEquals("shop:home:3", bought.ledger.entries.last().ref)
        assertEquals(HomeBuy(3, "shop:home:3", t0, cost, bought.ledger.seq), bought.wardrobe.buy)
        // A double tap: the second purchase sees the new home and its own price (one purchase each, never the same one twice).
        assertNull("not enough gold: nothing", Shop.home(st.copy(gold = cost - 1), t0))
        val withMoment = bought.copy(vault = Vault.put(bought.vault, VaultEntry("vault:shop:home:3:$t0", null, "home", t0, Vault.READY, Vault.PREVIEW, "New home!", "z", big = true)))
        val u = Wardrobe.undoHome(withMoment, t0 + 60_000) as Wardrobe.Undo.Ok
        assertEquals(2, u.st.home); assertEquals(st.gold, u.st.gold); assertEquals("a refund is not income", st.goldEarned, u.st.goldEarned)
        val e = u.st.ledger.entries.last()
        assertEquals("shop:home:3:undo", e.ref); assertEquals(Ledger.CORRECTION, e.cls); assertEquals("shop:home:3", e.link); assertEquals(cost, e.d.gold)
        assertTrue(Ledger.audit(u.st).ok); assertTrue(Ledger.audit(u.st).overPaid.isEmpty())
        assertTrue("the unseen New home! line is gone", u.st.vault.entries.none { it.id.startsWith("vault:shop:home:3:") })
        assertTrue("other lines stay", u.st.vault.entries.any { it.id == "vault:other" })
        assertEquals(u.st.claimed, st.claimed)
        assertTrue("undo twice: refused", Wardrobe.undoHome(u.st, t0 + 61_000) is Wardrobe.Undo.No)
        // Buy again: the next ordinal ref.
        val again = Shop.home(u.st, t0 + 70_000)!!
        assertEquals("shop:home:3:b2", again.ledger.entries.last().ref)
        val u2 = Wardrobe.undoHome(again, t0 + 80_000) as Wardrobe.Undo.Ok
        assertEquals("shop:home:3:b2:undo", u2.st.ledger.entries.last().ref)
        assertEquals("shop:home:3:b3", Shop.home(u2.st, t0 + 90_000)!!.ledger.entries.last().ref)
        assertTrue(Ledger.audit(u2.st).ok)
    }

    @Test fun ac2_undoRefusedAfterTwoMinutes_afterAPackOrFreeze_orWhenNotStarted() {
        val st = on(base())
        val bought = Shop.home(st, t0)!!
        assertTrue(Wardrobe.undoHome(bought, t0 + Wardrobe.UNDO_MS) is Wardrobe.Undo.No)
        val pack = Shop.pack(bought, t0 + 1_000) { null }!!.first
        assertTrue("gold spent since: refused", Wardrobe.undoHome(pack, t0 + 2_000) is Wardrobe.Undo.No)
        val freeze = RewardRound.buyFreeze(bought.copy(stable = bought.stable.copy(version = Stable.VERSION)), t0 + 1_000)!!
        assertTrue(Wardrobe.undoHome(freeze, t0 + 2_000) is Wardrobe.Undo.No)
        val oldHero = Shop.home(base(), t0)!!
        assertNull("not started: no Undo record", oldHero.wardrobe.buy)
        assertTrue(Wardrobe.undoHome(oldHero, t0 + 1) is Wardrobe.Undo.No)
        // Home peak: the bought home is owned only after its Undo window.
        assertEquals(2, Wardrobe.advance(bought, 7, 0, t0 + 1).wardrobe.peak.home)
        assertEquals(3, Wardrobe.advance(bought, 7, 0, t0 + Wardrobe.UNDO_MS).wardrobe.peak.home)
    }

    // ------------------------------------------------------------------ AC 4–7: evolution looks

    @Test fun ac7_baselineOnly_atActivation_laterTriggersOneEach_noBackfill() {
        var st = on(withHero(base().copy(shards = 60))) // weapon tier 6 already
        st = Wardrobe.noteVersion(st, 1)
        assertEquals(listOf(Wardrobe.BASE), Wardrobe.triggers(st.wardrobe, 1))
        assertEquals("noted once", st, Wardrobe.noteVersion(st, 1))
        st = Wardrobe.advance(st.copy(shards = 85), 10, 0, t0 + 1) // weapon 7, armour 3 (band 1)
        assertEquals(listOf(Wardrobe.BASE, "w7", "a1"), Wardrobe.triggers(st.wardrobe, 1))
        assertTrue("before its baseline a version has no triggers", Wardrobe.triggers(st.wardrobe, 2).isEmpty())
    }

    @Test fun ac4_ac5_ac6_oneLookPerTrigger_identityRecorded_pinStays_reattachAfterRestore() {
        var st = Wardrobe.noteVersion(on(withHero(base())), 1)
        st = Wardrobe.advance(st.copy(shards = 15), 7, 0, t0 + 1) // weapon tier 3
        val sheetSha = Identity.picture(Identity.shown(st.identity)!!, "scene")!!.sha256
        val ver = Identity.shown(st.identity)!!
        // Same trigger = same request key forever (restore, reinstall, retry, second pass).
        val r1 = WardrobeJobs.request(hid, ver, "w3"); val r2 = WardrobeJobs.request(hid, ver, "w3")
        assertEquals(r1, r2)
        assertNull(GenRules.problem(r1))
        assertEquals("evo:$hid:v1:w3", r1.entitlementRef)
        assertEquals(1, r1.ordinal)
        // Pending, then READY: one look, completed in place.
        st = Wardrobe.attach(st, 1, Wardrobe.BASE, t0 + 2, sheetSha, ::wlk, "evo.$hid.v1.base", 1, "%064x".format(7), "job_x")
        st = Wardrobe.attach(st, 1, "w3", t0 + 3, sheetSha, ::wlk)
        val pendingId = st.wardrobe.looks.last().id
        assertEquals(Wardrobe.PENDING, st.wardrobe.looks.last().state)
        st = Wardrobe.attach(st, 1, "w3", t0 + 4, sheetSha, ::wlk, "evo.$hid.v1.w3", 1, "%064x".format(8), "job_y")
        assertEquals(2, st.wardrobe.looks.size)
        assertEquals(pendingId, st.wardrobe.looks.last().id)
        assertEquals(Wardrobe.READY, st.wardrobe.looks.last().state)
        assertTrue(st.wardrobe.looks.all { it.identityV == 1 && it.sheetSha == sheetSha })
        assertEquals("a READY look is never replaced", st, Wardrobe.attach(st, 1, "w3", t0 + 5, sheetSha, ::wlk, "evo.other", 2, "%064x".format(9)))
        assertEquals("a trigger not reached gets nothing", st, Wardrobe.attach(st, 1, "w9", t0 + 5, sheetSha, ::wlk))
        // Pin the starting look; a newer look arrives: the pin stays (AC 6); follow shows the newest.
        val baseId = st.wardrobe.looks.first().id
        val pinned = Wardrobe.wear(st, Wardrobe.LOOK, baseId, cur(st))!!
        val more = Wardrobe.attach(Wardrobe.advance(pinned.copy(shards = 25), 7, 0, t0 + 6), 1, "w4", t0 + 7, sheetSha, ::wlk, "evo.$hid.v1.w4", 1, "%064x".format(10))
        assertEquals(baseId, Wardrobe.worn(more, cur(more)).look)
        assertEquals("evo.$hid.v1.base" to 1, HeroCreator.lookChain(more, 1, emptyList()).first())
        val follow = Wardrobe.wear(more, Wardrobe.LOOK, null, cur(more))!!
        assertEquals("evo.$hid.v1.w4" to 1, HeroCreator.lookChain(follow, 1, emptyList()).first())
        // Restore of an older save without these looks: the READY job is found by its key and re-attached, no new job.
        val restored = st.copy(wardrobe = st.wardrobe.copy(looks = emptyList()))
        assertEquals(listOf(Wardrobe.BASE, "w3"), Wardrobe.due(restored.wardrobe, 1))
        val jobs = listOf(job("evo.$hid.v1.w3", "evo:$hid:v1:w3", n = 3), job("evo.$hid.v1.w3", "evo:$hid:v1:w3", history = "other", n = 4))
        val j = WardrobeJobs.ready(jobs, Wardrobe.target(hid, 1, "w3"), "h1")!!
        assertEquals("job_" + "%032x".format(3), j.jobId)
        val back = Wardrobe.attach(restored, 1, "w3", t0 + 9, sheetSha, ::wlk, j.targetAsset, 1, j.asset!!.sha256, j.jobId)
        assertEquals(Wardrobe.READY, back.wardrobe.looks.single().state)
        assertNull("another save history's job never counts", WardrobeJobs.ready(jobs.filter { it.history == "other" }, Wardrobe.target(hid, 1, "w3"), "h1"))
    }

    @Test fun ac3_fallbackChain_neverEmpty_noPictureDeleted() {
        var st = Wardrobe.noteVersion(on(withHero(base())), 1)
        assertTrue("no look: the chain is empty, so the P5-04 scene figure is used", HeroCreator.lookChain(st, 1, emptyList()).isEmpty())
        st = Wardrobe.attach(st, 1, Wardrobe.BASE, t0, "", ::wlk) // pending only
        assertTrue("a pending look is never drawn", HeroCreator.lookChain(st, 1, emptyList()).isEmpty())
        assertTrue("another version's looks are not this version's", HeroCreator.lookChain(st, 2, emptyList()).isEmpty())
        assertTrue(HeroCreator.lookChain(base(), 1, emptyList()).isEmpty())
    }

    // ------------------------------------------------------------------ AC 8 / 8b: fitness looks (I02, D202)

    @Test fun ac8b_fitnessNeverInTheHeroFile_jobKeyOpaque_onlineOnlyTheWornId() {
        var st = on(withHero(base()))
        val look = FitnessLook(wlk(), hid, 1, 3, "0123456789abcdef", t0 + 6, "evo.$hid.v1.t0123456789abcdef", 1, "%064x".format(5), Wardrobe.READY)
        st = Wardrobe.wear(st, Wardrobe.LOOK, look.wlk, cur(st), setOf(look.wlk))!!
        val heroJson = json.encodeToString(RpgState.serializer(), st)
        assertFalse(heroJson.contains("fitlook")); assertFalse(heroJson.contains("muscle")); assertFalse(heroJson.contains("0123456789abcdef"))
        assertTrue(heroJson.contains(look.wlk))
        val req = WardrobeJobs.request(hid, Identity.shown(st.identity)!!, "t${look.token}")
        assertFalse("the job carries no stage", req.targetAsset.contains("s3") || req.entitlementRef.contains("muscle"))
        val sum = Wardrobe.summary(st, cur(st))!!
        assertEquals(look.wlk, sum["wornLook"])
        assertFalse(sum.values.any { it.contains("fit") || it.contains("muscle") })
        // On a phone without that box record the pointer is simply not worn (falls back).
        assertNull(Wardrobe.worn(st, cur(st)).look)
        assertEquals(look.wlk, Wardrobe.worn(st, cur(st), setOf(look.wlk)).look)
        assertEquals("evo.$hid.v1.t0123456789abcdef" to 1, HeroCreator.lookChain(st, 1, listOf(look)).first())
    }

    // ------------------------------------------------------------------ AC 10 / 10b: format, sync, house

    @Test fun ac10_format21HoldsTheWardrobeExactly_format20AppRefuses_emptyNotWritten() {
        var st = Wardrobe.noteVersion(on(withHero(base())), 1)
        st = Wardrobe.attach(st, 1, Wardrobe.BASE, t0, "x", ::wlk, "evo.$hid.v1.base", 1, "%064x".format(3))
        st = Shop.home(st, t0)!!
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse(BackupCheck.inspect(text, true, current = 20) is Inspection.Ok)
        val plain = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), base(), PortableSettings(), true, "test", t0))
        assertFalse("an empty wardrobe is not written", ((BackupCheck.inspect(plain, true) as Inspection.Ok).data.rpg as JsonObject).containsKey("wardrobe"))
        assertFalse("integers only", Regex("\"[a-zA-Z]+\":-?[0-9]+\\.[0-9]").containsMatchIn(json.encodeToString(WardrobeState.serializer(), st.wardrobe)))
    }

    @Test fun c08_aRealFormat20Backup_restoresExactly_withoutAWardrobe() = runBlocking {
        val f = listOf(File("../test-fixtures/p5-05a/v20-before-wardrobe.json"), File("test-fixtures/p5-05a/v20-before-wardrobe.json")).first { it.exists() }
        assertEquals("14ff986d030a875dccd765cbe03e9a22bec018810021b4fe1d35ad8406a36f78",
            java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) })
        val ok = BackupCheck.inspect(f.readText(), true) as Inspection.Ok
        assertEquals(20, ok.data.version)
        assertTrue("a format-20 app reads it too", BackupCheck.inspect(f.readText(), true, current = 20) is Inspection.Ok)
        val hero = BackupFormat.decodeHero(ok.data.rpg!!)
        assertTrue(hero.wardrobe.empty)
        assertEquals(1, hero.identity.shown)
        assertEquals(3, hero.home)
        // Re-encoded by this app: the hero is unchanged (nothing invented for the wardrobe).
        assertEquals(hero, BackupFormat.decodeHero(json.parseToJsonElement(json.encodeToString(RpgState.serializer(), hero))))
        // The wardrobe can then start: owned = today's tiers, baseline for the shown version.
        val started = Wardrobe.noteVersion(Wardrobe.activate(hero, 7, t0), 1)
        assertEquals(listOf(Wardrobe.BASE), Wardrobe.triggers(started.wardrobe, 1))
        assertEquals(hero, started.copy(wardrobe = WardrobeState()))
    }

    @Test fun ac10_mergeKeepsThePhonesWardrobe_replaceKeepsEveryLocalLook() {
        var local = Wardrobe.noteVersion(on(withHero(base())), 1)
        local = Wardrobe.attach(local, 1, Wardrobe.BASE, t0, "x", ::wlk, "evo.$hid.v1.base", 1, "%064x".format(3))
        val remote = local.copy(wardrobe = WardrobeState(), gold = 5)
        // P7-04a (D532): the contract's replace keeps the phone's whole wardrobe when the online one is empty.
        assertEquals(local.wardrobe.copy(buy = null), TestReplace.pure(local, remote).wardrobe)
        assertEquals(local.wardrobe.copy(buy = null), TestReplace.book(local, remote).state.wardrobe)
        val other = WardrobeState(v = 1, from = t0, peak = WardrobePeak(4, 1, 2), shown = mapOf("weapon" to "4"))
        val r = Wardrobe.forReplace(local.wardrobe, other)
        assertEquals(local.wardrobe.looks, r.looks)
        assertEquals(mapOf("weapon" to "4"), r.shown)
        assertEquals(4, r.peak.weapon)
        assertEquals(local.wardrobe, Wardrobe.forReplace(local.wardrobe, WardrobeState()))
        assertEquals(other, Wardrobe.forReplace(WardrobeState(), other))
    }

    @Test fun ac10b_wornOlderHouse_isWhatTheSceneDraws_ownershipUnchanged() {
        val st = on(base().copy(home = 5))
        val w = Wardrobe.wear(st, Wardrobe.HOME, "1", cur(st))!!
        assertEquals(5, w.home)
        assertEquals(1, Wardrobe.worn(w, cur(w)).home)
        assertEquals("Wooden Cabin", Wardrobe.summary(w, cur(w))!!["wornHome"])
        assertEquals("5", Wardrobe.summary(w, cur(w))!!["houseTier"])
    }

    @Test fun ids_wlkIsARegisteredMintedKind() {
        assertTrue("wlk" in Ids.KINDS)
        assertTrue(Wardrobe.ID.matches(Ids.minted("wlk")))
        assertNotNull(GenKeys.historyId(1, 2))
    }

    // ------------------------------------------------------------------ review round 1

    @Test fun r1_undoRefusedAfterAnyLaterGoldLoss_surpriseTakeBackOrCorrection_noFarming() {
        val bought = Shop.home(on(base()), t0)!!
        // A later line that lowers gold (a surprise take-back, a correction): the refund would give back used gold.
        val taken = Ledger.record(bought, bought.copy(gold = bought.gold - 50), "surprise:x:undo", Ledger.CORRECTION, t0 + 1_000)
        assertTrue(Wardrobe.undoHome(taken, t0 + 2_000) is Wardrobe.Undo.No)
        val comp = Ledger.record(bought, bought.copy(gold = bought.gold - 1), "fix:x", Ledger.COMP, t0 + 1_000)
        assertTrue(Wardrobe.undoHome(comp, t0 + 2_000) is Wardrobe.Undo.No)
        // A later line that only adds gold (a reward) keeps the Undo (the refund is exactly the price).
        val paid = Ledger.record(bought, bought.copy(gold = bought.gold + 40, goldEarned = bought.goldEarned + 40), "kill:9", Ledger.LOOT, t0 + 1_000)
        val u = Wardrobe.undoHome(paid, t0 + 2_000) as Wardrobe.Undo.Ok
        assertEquals(bought.gold + 40 + Gear.homeCost[2], u.st.gold)
        assertTrue(Ledger.audit(u.st).ok)
    }

    @Test fun r1_aPurchaseDatedAhead_isNotOwnedYet_andAWrongShownHomeBuysNothing() {
        val bought = Shop.home(on(base()), t0 + 10 * 60_000)!! // the clock moved back after buying
        assertTrue(Wardrobe.canUndoHome(bought, t0))
        assertEquals(2, Wardrobe.advance(bought, 7, 0, t0).wardrobe.peak.home)
    }

    @Test fun r1_lookIdsAndJobTriggers_stableAndOpaque_fitnessKeyedByTheBox() {
        val k = Wardrobe.heroKey(base())
        val a = Wardrobe.lookId(k, hid, 1, "w3")
        assertEquals("same hero, version, trigger: same id (a re-attached look keeps its pin)", a, Wardrobe.lookId(k, hid, 1, "w3"))
        assertTrue(Wardrobe.ID.matches(a))
        assertTrue(a != Wardrobe.lookId(k, hid, 1, "w4") && a != Wardrobe.lookId(k, hid, 2, "w3") && a != Wardrobe.lookId("wardrobe:1", hid, 1, "w3"))
        val shape = Regex("^t[0-9a-f]{16}$")
        listOf(Wardrobe.BASE, "w1", "a2").forEach { assertTrue(shape.matches(Wardrobe.jobTrigger(k, hid, 1, it))) }
        assertTrue(GenRules.TARGET.matches(Wardrobe.target(hid, 1, Wardrobe.jobTrigger(k, hid, 1, "a3"))))
    }

    @Test fun r1_replaceWithAnotherHero_keepsThisPhonesWardrobe_sameHeroKeepsLocalLooksFirst() {
        var local = Wardrobe.noteVersion(on(withHero(base())), 1)
        local = Wardrobe.attach(local, 1, Wardrobe.BASE, t0, "x", ::wlk, "evo.$hid.v1.base", 1, "%064x".format(3))
        val remoteLook = WardrobeLook(wlk(), Wardrobe.BASE, t0 + 5, 1, "y", "evo.other.v1.base", 1, "%064x".format(4), null, Wardrobe.READY)
        val extra = WardrobeLook(wlk(), "w5", t0 + 6, 1, "y", null)
        val remote = WardrobeState(v = 1, from = t0, peak = WardrobePeak(5, 1, 2), shown = mapOf("look" to remoteLook.id), looks = listOf(remoteLook, extra))
        assertEquals("another hero online: nothing of its wardrobe comes here", local.wardrobe, Wardrobe.forReplace(local.wardrobe, remote, sameHero = false))
        assertEquals(WardrobeState(), Wardrobe.forReplace(WardrobeState(), remote, sameHero = false))
        val r = Wardrobe.forReplace(local.wardrobe, remote, sameHero = true)
        assertEquals("the local look of the same trigger wins; the other online look is added after it", local.wardrobe.looks + extra, r.looks)
    }

    @Test fun r1_theBaselineIsNotedBeforeThePeakMoves_noTriggerLost() {
        var st = on(withHero(base().copy(shards = 9)))
        // The Hero page was never opened: the next round notes the baseline first, then raises the peak.
        st = st.copy(shards = 60)
        st = Wardrobe.advance(st, 7, 0, t0 + Surprises.UNDO_WINDOW_MS + 1, shownV = 1)
        assertEquals(listOf(Wardrobe.BASE) + ((Wardrobe.weaponTier(9) + 1)..Wardrobe.weaponTier(60)).map { "w$it" }, Wardrobe.triggers(st.wardrobe, 1))
    }

    @Test fun r1_aDamagedPeakNeverOffersATierThatDoesNotExist() {
        val st = on(base()).let { it.copy(wardrobe = it.wardrobe.copy(peak = WardrobePeak(40, 12, 99))) }
        assertEquals(9, Wardrobe.ownedMax(st.wardrobe, Wardrobe.WEAPON, cur(st)))
        assertEquals(Gear.homes.lastIndex, Wardrobe.ownedMax(st.wardrobe, Wardrobe.HOME, cur(st)))
        assertNull(Wardrobe.wear(st, Wardrobe.ARMOR, "12", cur(st)))
        assertEquals(9, Wardrobe.peakNow(st, 7, t0).weapon)
        val noted = Wardrobe.noteVersion(st, 1).wardrobe
        assertEquals("triggers never past the last tier", listOf(Wardrobe.BASE), Wardrobe.triggers(noted, 1))
        assertEquals(listOf(Wardrobe.BASE) + (1..9).map { "w$it" } + (1..3).map { "a$it" }, Wardrobe.triggers(noted.copy(bases = mapOf("1" to WardrobePeak())), 1))
    }

    // ------------------------------------------------------------------ ChatGPT closeout (7.5, F01–F04)

    @Test fun f01_replaceNeverRewinds_pinsBaselinesStay_readyNeverBackToPending() {
        var local = Wardrobe.noteVersion(on(withHero(base())), 1)
        local = Wardrobe.attach(local, 1, Wardrobe.BASE, t0, "x", ::wlk) // still PENDING here
        local = Wardrobe.wear(local, Wardrobe.WEAPON, "0", cur(local))!!
        local = Shop.home(local, t0)!!
        val baseId = local.wardrobe.looks.single().id
        val remoteReady = WardrobeLook(baseId, Wardrobe.BASE, t0, 1, "x", "evo.$hid.v1.t0", 1, "%064x".format(7), "job_1", Wardrobe.READY)
        val remote = WardrobeState(v = 1, from = t0 - 50, peak = WardrobePeak(1, 0, 1), shown = mapOf("weapon" to "1", "armor" to "0"),
            looks = listOf(remoteReady), bases = mapOf("1" to WardrobePeak(5, 5, 5), "2" to WardrobePeak(1, 1, 1)))
        val r = Wardrobe.forReplace(local.wardrobe, remote)
        assertEquals("this phone's pin wins; the online copy only fills an empty slot", mapOf("weapon" to "0", "armor" to "0"), r.shown)
        assertEquals("the established baseline stays", local.wardrobe.bases["1"], r.bases["1"])
        assertEquals(WardrobePeak(1, 1, 1), r.bases["2"])
        assertEquals("a READY look never goes back to PENDING", listOf(remoteReady), r.looks)
        assertNull("the Undo record never survives a replaced ledger", r.buy)
        assertEquals(t0 - 50, r.from)
        // The other way round: a local READY look is never replaced by an online PENDING one.
        val localReady = local.wardrobe.copy(looks = listOf(remoteReady))
        assertEquals(listOf(remoteReady), Wardrobe.forReplace(localReady, remote.copy(looks = listOf(remoteReady.copy(state = Wardrobe.PENDING, asset = null, sha256 = null)))).looks)
    }

    @Test fun f02_aRealFormat20Restore_afterEarningLooks_bringsThemBackWithoutAsking() {
        val f = listOf(File("../test-fixtures/p5-05a/v20-before-wardrobe.json"), File("test-fixtures/p5-05a/v20-before-wardrobe.json")).first { it.exists() }
        val old = BackupFormat.decodeHero((BackupCheck.inspect(f.readText(), true) as Inspection.Ok).data.rpg!!)
        val ver = Identity.shown(old.identity)!!
        val h = GenKeys.historyId(old.startedAt, old.seed)
        val key = Wardrobe.heroKey(old)
        val oid = old.identity.id
        // Earn: started at weapon 0, then weapon 3 and armour band 1, every look READY (one job each).
        var st = Wardrobe.noteVersion(Wardrobe.activate(old.copy(shards = 0), 1, t0), ver.v)
        st = st.copy(shards = Gear.shardSteps[3], wardrobe = st.wardrobe.copy(peak = WardrobePeak(3, 3, st.home)))
        val trig = Wardrobe.triggers(st.wardrobe, ver.v)
        assertEquals(listOf(Wardrobe.BASE, "w1", "w2", "w3", "a1"), trig)
        val jobs = trig.mapIndexed { i, t -> val tg = Wardrobe.target(oid, ver.v, Wardrobe.jobTrigger(key, oid, ver.v, t)); job(tg, "e$i", history = h, n = i + 1) }
        trig.forEachIndexed { i, t -> st = Wardrobe.attach(st, ver.v, t, t0 + i, "", { Wardrobe.lookId(key, oid, ver.v, t) }, jobs[i].targetAsset, 1, jobs[i].asset!!.sha256, jobs[i].jobId) }
        st = Wardrobe.wear(st, Wardrobe.LOOK, st.wardrobe.looks[2].id, cur(st, 1))!!
        // Restore the real format-20 backup: no wardrobe; it starts again at today's (lower) numbers.
        var back = Wardrobe.activate(old.copy(shards = 0), 1, t0 + 100)
        back = Wardrobe.advance(back, 1, 0, t0 + 100, shownV = ver.v)
        assertEquals(listOf(Wardrobe.BASE), Wardrobe.due(back.wardrobe, ver.v))
        val rec = WardrobeJobs.recover(back, ver, jobs, h, "", t0 + 200)
        assertEquals("every earned look is back, with the same ids (a pin re-made by the owner finds it)", st.wardrobe.looks.map { it.id }.toSet(), rec.wardrobe.looks.map { it.id }.toSet())
        assertTrue(rec.wardrobe.looks.all { it.state == Wardrobe.READY })
        assertEquals("the peaks they prove come back", 3, rec.wardrobe.peak.weapon)
        assertEquals(3, rec.wardrobe.peak.armor)
        assertTrue("nothing new is asked", Wardrobe.due(rec.wardrobe, ver.v).isEmpty())
        assertEquals("a second pass changes nothing", rec, WardrobeJobs.recover(rec, ver, jobs, h, "", t0 + 300))
        assertEquals("another save history's jobs never count", back, WardrobeJobs.recover(back, ver, jobs, GenKeys.historyId(1, 2), "", t0 + 200))
        assertEquals("nothing else in the hero changed", back.copy(wardrobe = WardrobeState()), rec.copy(wardrobe = WardrobeState()))
    }

    @Test fun f03_undoNeedsTheWholePurchase_timeAndPrice() {
        val bought = Shop.home(on(base()), t0)!!
        val b = bought.wardrobe.buy!!
        assertTrue(Wardrobe.undoHome(bought.copy(wardrobe = bought.wardrobe.copy(buy = b.copy(at = t0 + 1))), t0 + 2) is Wardrobe.Undo.No)
        assertTrue(Wardrobe.undoHome(bought.copy(wardrobe = bought.wardrobe.copy(buy = b.copy(cost = b.cost + 500))), t0 + 2) is Wardrobe.Undo.No)
        assertTrue(Wardrobe.undoHome(bought, t0 + 2) is Wardrobe.Undo.Ok)
        // A replaced hero (online) never keeps an Undo record that points into a ledger it no longer has.
        assertNull(Wardrobe.forReplace(bought.wardrobe, bought.wardrobe.copy(buy = null)).buy)
        assertNull(Wardrobe.forReplace(bought.wardrobe, WardrobeState(v = 1), sameHero = false).buy)
    }

    @Test fun f04_idsBoundToTheImmutableHeroId_notTheSeed() {
        val a = withHero(base())
        assertEquals("a new seed (replaced hero) keeps every id and job", Wardrobe.heroKey(a), Wardrobe.heroKey(a.copy(seed = 99)))
        val other = a.copy(identity = a.identity.copy(id = "hid_" + "c".repeat(32)))
        assertTrue(Wardrobe.heroKey(a) != Wardrobe.heroKey(other))
        val look = FitnessLook(wlk(), "hid_" + "c".repeat(32), 1, 2, "0123456789abcdef", t0, "evo.x.v1.t0123456789abcdef", 1, "%064x".format(5), Wardrobe.READY)
        assertTrue("another hero's strength look is never drawn here", HeroCreator.lookChain(Wardrobe.wear(on(a), Wardrobe.LOOK, look.wlk, cur(a), setOf(look.wlk))!!, 1, listOf(look)).isEmpty())
    }

    @Test fun f02b_recoveryRaisesOnlyItsOwnSlotsBaseline_anEarnedArmourLookStaysDue() {
        var st = Wardrobe.noteVersion(on(withHero(base().copy(shards = 0)), level = 1), 1)
        assertEquals(WardrobePeak(0, 0, 2), st.wardrobe.bases["1"])
        st = st.copy(wardrobe = st.wardrobe.copy(peak = st.wardrobe.peak.copy(armor = 3))) // armour band 1 reached, not made yet
        val key = Wardrobe.heroKey(st)
        val j = job(Wardrobe.target(hid, 1, Wardrobe.jobTrigger(key, hid, 1, "w3")), "e", history = "h1", n = 3)
        val rec = WardrobeJobs.recover(st, Identity.shown(st.identity)!!, listOf(j), "h1", "", t0)
        assertEquals(3, rec.wardrobe.peak.weapon)
        assertEquals("only the weapon baseline rises", WardrobePeak(3, 0, 2), rec.wardrobe.bases["1"])
        assertEquals("the earned armour look is still due; weapon 1–2 are not asked", listOf(Wardrobe.BASE, "a1"), Wardrobe.due(rec.wardrobe, 1))
    }
}

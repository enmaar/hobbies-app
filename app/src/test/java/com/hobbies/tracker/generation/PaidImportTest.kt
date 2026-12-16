package com.hobbies.tracker.generation

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.rpg.BodyPlan
import com.hobbies.tracker.rpg.CompanionArt
import com.hobbies.tracker.rpg.HeroIdentity
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityPicture
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.Part
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.rpg.WardrobeKeys
import com.hobbies.tracker.rpg.WardrobeState
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Paid picture import (D382–D384): the pinned approved set and the pack bindings ([PaidPack.problem]), the outside-save
 * picture list ([PaidImport.merged]), the screen rules (boss picture per stage, painted form per companion form, the
 * hero binding), the companion rig fit ([CompanionArt.fit]), the P5-05a F05 look key ([Wardrobe], [WardrobeKeys],
 * [WardrobeJobs.recover]) and format 25. The device part (library rows, attach, pieces drawn) is the smoke section P5-PAIDIMP.
 */
class PaidImportTest {
    private val t0 = 1_796_100_000_000L
    private val hid = "hid_" + "c".repeat(32)
    private val hex = { n: Int -> "%064x".format(n) }
    private val tmp = File(System.getProperty("java.io.tmpdir"), "paidimport-${System.nanoTime()}").apply { mkdirs() }

    // ------------------------------------------------------------------ the approved set (D382)

    private fun pic(slot: String, src: String = PaidPack.APPROVED[slot] ?: hex(9), pieces: List<List<Int>> = if (slot.contains("-form")) List(5) { listOf(it * 10, 0, 8, 8) } else emptyList()) =
        PaidPack.Picture(slot, "$slot.png", PaidPack.APPROVED_PICTURES[slot] ?: hex(slot.hashCode() and 0xffff), 100, 64, 64, "image/png", PaidPack.Source("v", "1", "k", "", src, "grey"), pieces)

    private fun real(set: String, edit: (List<PaidPack.Picture>) -> List<PaidPack.Picture> = { it }, hero: String = if (set == "wardrobe") hex(77) else "",
                     companions: Map<String, PaidPack.PackCompanion>? = null): PaidPack.Manifest {
        val pics = PaidPack.APPROVED.keys.filter { PaidPack.setOf(it) == set }.map { pic(it) }
        val comps = companions ?: if (set == "companion") (1..6).associate { "c$it" to PaidPack.PackCompanion(it + 10L, if (it == 3 || it == 6) "BIRD" else "QUAD") } else emptyMap()
        return PaidPack.Manifest(PaidPack.FORMAT, PaidPack.KIND, PaidPack.ROUTE, set, 1, edit(pics), hero, comps)
    }

    @Test fun theApprovedSetIsPinned_45Pictures() {
        assertEquals(45, PaidPack.APPROVED.size)
        assertEquals(mapOf("wardrobe" to 3, "boss" to 12, "companion" to 30), PaidPack.APPROVED.keys.groupingBy { PaidPack.setOf(it)!! }.eachCount())
        assertTrue(PaidPack.APPROVED.values.all { Regex("^[0-9a-f]{64}$").matches(it) })
        assertEquals("every paid file is different", 45, PaidPack.APPROVED.values.toSet().size)
        assertEquals("the cut-outs are pinned for the same slots", PaidPack.APPROVED.keys, PaidPack.APPROVED_PICTURES.keys)
        assertEquals(45, PaidPack.APPROVED_PICTURES.values.filter { Regex("^[0-9a-f]{64}$").matches(it) }.toSet().size)
        for (s in PaidPack.SETS) assertNull(s, PaidPack.problem(real(s)))
    }

    @Test fun aRealPackOutsideTheApprovedSetIsRefused() {
        assertEquals("This picture pack doesn't hold the approved pictures.", PaidPack.problem(real("wardrobe", { it.dropLast(1) })))
        assertEquals("A picture in this pack isn't one of the approved paid pictures.", PaidPack.problem(real("boss", { l -> l.map { if (it.slot == "boss-season-basilisk-2") pic(it.slot, src = hex(5)) else it } })))
        // Review r1: the right paid file named, but another cut-out inside: refused too.
        assertEquals("A picture in this pack isn't one of the approved paid pictures.", PaidPack.problem(real("boss", { l -> l.map { if (it.slot == "boss-season-basilisk-2") it.copy(sha256 = hex(6)) else it } })))
        // The first (unused) stage-2 basilisk would have another paid hash: refused like any other picture.
        assertNotNull(PaidPack.problem(real("boss", { l -> l.map { if (it.slot.endsWith("-2")) pic(it.slot, src = hex(it.slot.length)) else it } })))
        assertEquals("This picture pack doesn't say which hero it was painted for.", PaidPack.problem(real("wardrobe", hero = "")))
        assertEquals("This picture pack is damaged (a hero for the wrong set).", PaidPack.problem(real("boss", hero = hex(1))))
        assertEquals("This picture pack doesn't say which title each companion is for.", PaidPack.problem(real("companion", companions = emptyMap())))
        assertEquals("This picture pack doesn't say which title each companion is for.",
            PaidPack.problem(real("companion", companions = (1..5).associate { "c$it" to PaidPack.PackCompanion(it.toLong(), "QUAD") })))
        val dup = (1..6).associate { "c$it" to PaidPack.PackCompanion(1L, "QUAD") }
        assertEquals("This picture pack is damaged (a companion's title is wrong).", PaidPack.problem(real("companion", companions = dup)))
        val badPlan = (1..6).associate { "c$it" to PaidPack.PackCompanion(it.toLong(), "SNAKE") }
        assertEquals("This picture pack is damaged (a companion's title is wrong).", PaidPack.problem(real("companion", companions = badPlan)))
    }

    /** The owner's real packs (private, never in the repository): run with PAID_PACKS_DIR set; skipped otherwise. */
    @Test fun theOwnersRealPacksAreAccepted() {
        val dir = System.getenv("PAID_PACKS_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        for (s in PaidPack.SETS) {
            val p = PaidPack.read(File(dir, "paid-$s.zip"))
            assertEquals(s, p.manifest.set)
            assertEquals(PaidPack.APPROVED.keys.filter { PaidPack.setOf(it) == s }.toSet(), p.manifest.pictures.map { it.slot }.toSet())
            p.manifest.pictures.filter { it.pieces.isNotEmpty() }.forEach { sh ->
                val plan = BodyPlan.valueOf(p.manifest.companions.getValue(PaidPack.companion(sh.slot)!!.first).plan)
                assertNotNull("${sh.slot} fits the rig", CompanionArt.fit(plan, sh.pieces))
            }
        }
    }

    // ------------------------------------------------------------------ the picture list and the screen rules

    @Test fun theListMergesBySlot_andKeepsBindings() {
        val wardrobe = real("wardrobe")
        val a = PaidImport.merged(PaidImport.Stash(), wardrobe)
        assertEquals(3, a.pictures.size); assertEquals(hex(77), a.hero)
        val b = PaidImport.merged(a, real("companion"))
        assertEquals(33, b.pictures.size); assertEquals(hex(77), b.hero); assertEquals(6, b.companions.size)
        // The same pack again: nothing new; a rebuilt pack replaces its own slots only.
        assertEquals(b, PaidImport.merged(b, real("companion")))
        val again = PaidImport.merged(b, real("wardrobe", { l -> l.map { it.copy(sha256 = hex(4242)) } }))
        assertEquals(33, again.pictures.size)
        assertTrue(again.pictures.filter { PaidPack.setOf(it.slot) == "wardrobe" }.all { it.sha256 == hex(4242) })
        assertEquals(b.pictures.filter { PaidPack.setOf(it.slot) == "companion" }, again.pictures.filter { PaidPack.setOf(it.slot) == "companion" })
    }

    @Test fun screenRules() {
        assertEquals("save-point-warden", PaidImport.slug("Save-Point Warden"))
        assertEquals("boss-rush-minotaur", PaidImport.slug("Boss-Rush Minotaur"))
        // Two pictures: the first half of the stages (and stage 0) shows picture 1, the rest and a dead boss picture 2.
        assertEquals(listOf(1, 1, 1, 1, 2, 2, 2, 2), (0..7).map { PaidImport.bossStage(it, 7, false) })
        assertEquals(2, PaidImport.bossStage(0, 0, true))
        assertEquals(1, PaidImport.bossStage(0, 0, false))
        assertEquals(listOf(1, 2, 3, 4), (0..3).map { CompanionArt.painted(it, 4) })
        assertEquals(listOf(1, 3, 4), (0..2).map { CompanionArt.painted(it, 3) })
        assertEquals("w4", PaidImport.trigger("wardrobe-w4")); assertNull(PaidImport.trigger("boss-x-1"))
    }

    private fun packVersion(description: String, route: String = Identity.PACK_ROUTE) =
        IdentityVersion(1, t0, Identity.APPROVED, description, route = route)

    @Test fun wardrobeLooksOnlyForTheHeroTheyWerePaintedFor() {
        val words = "An adult man, a monk."
        val stash = PaidImport.Stash(hero = HeroPack.sha256(words.toByteArray()))
        assertTrue(PaidImport.forHero(stash, packVersion(" $words "), synthetic = false))
        assertFalse("another hero", PaidImport.forHero(stash, packVersion("An adult woman."), synthetic = false))
        assertFalse("a hero not made from a pack", PaidImport.forHero(stash, packVersion(words, route = "mock-hero"), synthetic = false))
        assertFalse("no hero named", PaidImport.forHero(PaidImport.Stash(), packVersion(words), synthetic = false))
        assertTrue("the made-up pack (Hobbies Test only)", PaidImport.forHero(PaidImport.Stash(), packVersion("x", route = "mock-hero"), synthetic = true))
    }

    // ------------------------------------------------------------------ the companion rig fit (D383)

    @Test fun fit_readsTheSheetLayout_feetOnTheGround() {
        // The c1-form3 layout as the builder wrote it (boxes in x order, not row order).
        val boxes = listOf(listOf(60, 80, 592, 412), listOf(376, 532, 248, 432), listOf(696, 76, 292, 412), listOf(776, 520, 236, 444), listOf(1080, 48, 392, 488))
        val q = CompanionArt.fit(BodyPlan.QUAD, boxes)!!
        assertEquals(listOf(Part.TAIL, Part.LEG_BACK_FAR, Part.LEG_FRONT_FAR, Part.LEG_BACK_NEAR, Part.LEG_FRONT_NEAR, Part.BODY, Part.HEAD), q.map { it.part })
        assertEquals("0", q.first { it.part == Part.BODY }.file)
        assertEquals("2", q.first { it.part == Part.HEAD }.file)
        assertEquals("4", q.first { it.part == Part.TAIL }.file)
        assertEquals("front leg = bottom left", "1", q.first { it.part == Part.LEG_FRONT_NEAR }.file)
        assertEquals("3", q.first { it.part == Part.LEG_BACK_NEAR }.file)
        assertEquals(0.6755f, q.first { it.part == Part.BODY }.w, 1e-4f)
        // The longer leg's foot reaches the ground (y = 0), never below it.
        val far = q.filter { it.part == Part.LEG_BACK_FAR || it.part == Part.LEG_FRONT_FAR }
        assertEquals(0f, far.maxOf { it.y + (1 - it.ay) * it.h }, 1e-4f)
        val b = CompanionArt.fit(BodyPlan.BIRD, boxes)!!
        assertEquals(listOf(Part.WING_FAR, Part.TAIL, Part.LEG_BACK_FAR, Part.LEG_BACK_NEAR, Part.BODY, Part.HEAD, Part.WING_NEAR), b.map { it.part })
        assertEquals(0f, b.filter { it.part == Part.LEG_BACK_FAR }.maxOf { it.y + (1 - it.ay) * it.h }, 1e-4f)
        // Not exactly five pieces in two rows: no fit (the free creature stays).
        assertNull(CompanionArt.fit(BodyPlan.QUAD, boxes.take(4)))
        assertNull(CompanionArt.fit(BodyPlan.QUAD, boxes.map { listOf(it[0], 100, it[2], 100) }))
        assertNull(CompanionArt.fit(BodyPlan.QUAD, boxes.map { it.take(3) }))
    }

    // ------------------------------------------------------------------ the look key (P5-05a ChatGPT F05, D382)

    private fun hero(key: String = ""): RpgState {
        val sheet = Identity.SHEET.mapIndexed { i, s -> IdentityPicture(s, 1, "hero.$hid.v1.$s.r1", 1, hex(i + 1)) }
        val v = IdentityVersion(1, t0 - 10_000, Identity.APPROVED, "A synthetic traveller.", round = 1, sheetRound = 1, sheet = sheet, approvedAt = t0 - 5_000)
        val st = Ledger.ensure(RpgState(heroClass = "MONK", name = "T", startedAt = t0 - 86_400_000L, seed = 4242L, shards = 9), t0 - 1, "update")
            .copy(identity = HeroIdentity(hid, listOf(v), shown = 1, usedV = 1))
        val on = Wardrobe.noteVersion(Wardrobe.activate(st, 7, t0), 1)
        return if (key.isEmpty()) on else Wardrobe.withKey(on, key)
    }

    @Test fun lookKey_mintedOnce_neverOnline_namesCantBeWorkedOutFromTheHeroId() {
        val k1 = Wardrobe.newKey(); val k2 = Wardrobe.newKey()
        assertTrue(Wardrobe.KEY.matches(k1)); assertNotEquals(k1, k2)
        val st = hero(k1)
        assertEquals(k1, st.wardrobe.key)
        assertEquals("an existing key is never replaced", st, Wardrobe.withKey(st, k2))
        assertEquals("only a started wardrobe gets one", WardrobeState(), Wardrobe.withKey(st.copy(wardrobe = WardrobeState()), k1).wardrobe)
        assertEquals(hero(), Wardrobe.withKey(hero(), "not-a-key"))
        // New names come from the random key; the old readable ones from the hero id alone differ.
        val legacy = Wardrobe.legacyKey(st)
        assertEquals("wardrobe:$hid", legacy)
        assertNotEquals(Wardrobe.jobTrigger(legacy, hid, 1, "w4"), Wardrobe.jobTrigger(Wardrobe.heroKey(st), hid, 1, "w4"))
        assertNotEquals(Wardrobe.lookId(legacy, hid, 1, "w4"), Wardrobe.lookId(Wardrobe.heroKey(st), hid, 1, "w4"))
        assertEquals(legacy, Wardrobe.heroKey(hero()))
        assertEquals(listOf("wardrobe-k:$k1", "wardrobe-k:$k2", legacy), Wardrobe.keys(st, listOf(k1, k2, "junk")))
        // Never online: the cloud copy (and the sync fingerprint) carries no key; everything else of the wardrobe stays.
        val cloud = Ledger.forCloud(st)
        assertEquals("", cloud.wardrobe.key)
        assertEquals(st.wardrobe.copy(key = ""), cloud.wardrobe)
        assertFalse(Json.encodeToString(RpgState.serializer(), cloud).contains(k1))
        // A hero replaced by the online copy keeps this phone's key, also when the phone had no wardrobe yet.
        assertEquals(k1, Wardrobe.forReplace(st.wardrobe, cloud.wardrobe).key)
        assertEquals(k1, Wardrobe.forReplace(WardrobeState(key = k1), cloud.wardrobe).key)
        assertEquals(k1, Wardrobe.forReplace(st.wardrobe, cloud.wardrobe, sameHero = false).key)
        assertEquals(k1, Wardrobe.forMerge(st.wardrobe, cloud.wardrobe).key)
    }

    @Test fun lookKey_recoveryFindsLooksMadeWithAnyEarlierKey_withTheirOwnIds() {
        val k1 = Wardrobe.newKey()
        // A legacy look's job (made before D382) and a look made with k1 — the save lost both (an older restore).
        val st = hero(k1)
        val ver = Identity.shown(st.identity)!!
        fun job(key: String, t: String, n: Int): GenJob {
            val tok = Wardrobe.jobTrigger(key, hid, 1, t)
            return GenJob("job_" + "%032x".format(n), "hero", Wardrobe.target(hid, 1, tok), 1, Wardrobe.entitlement(hid, 1, tok), "h1", 1, 0, "std", 1,
                GenPrivacy.ORDINARY, "mock-hero", 0, 1, GenState.READY, t0, t0, asset = GenAsset(hex(200 + n), 10, "image/png", 64, 64, "gen:x", null, null, null), storedVersion = 1)
        }
        val jobs = listOf(job(Wardrobe.legacyKey(st), Wardrobe.BASE, 1))
        val back = WardrobeJobs.recover(st, ver, jobs, "h1", "x", t0)
        val look = back.wardrobe.looks.single()
        assertEquals("the legacy look keeps its legacy id (rule 4)", Wardrobe.lookId(Wardrobe.legacyKey(st), hid, 1, Wardrobe.BASE), look.id)
        // A save that lost its key (format-24 restore) still finds a k1 job through the key kept outside the save.
        val noKey = hero()
        val jobs2 = listOf(job("wardrobe-k:$k1", Wardrobe.BASE, 2))
        assertTrue("without the kept key nothing is found", WardrobeJobs.recover(noKey, ver, jobs2, "h1", "x", t0).wardrobe.looks.isEmpty())
        val found = WardrobeJobs.recover(noKey, ver, jobs2, "h1", "x", t0, kept = listOf(k1)).wardrobe.looks.single()
        assertEquals(Wardrobe.lookId("wardrobe-k:$k1", hid, 1, Wardrobe.BASE), found.id)
        assertTrue(Wardrobe.ID.matches(found.id))
    }

    @Test fun keysFile_keepsEveryKeyPerHero_writeAheadFailsClosed() {
        val dir = File(tmp, "keys").apply { mkdirs() }
        val k1 = Wardrobe.newKey(); val k2 = Wardrobe.newKey()
        assertNull(WardrobeKeys.latest(dir, hid))
        WardrobeKeys.remember(dir, hid, k1)
        WardrobeKeys.remember(dir, hid, k1)
        WardrobeKeys.remember(dir, hid, k2)
        WardrobeKeys.remember(dir, "hid_" + "d".repeat(32), k2)
        assertEquals(listOf(k1, k2), WardrobeKeys.keys(dir, hid))
        assertEquals(k2, WardrobeKeys.latest(dir, hid))
        // Review r1: a key a save names again becomes the latest (a later older-save restore gets that one back).
        WardrobeKeys.remember(dir, hid, k1)
        assertEquals(listOf(k2, k1), WardrobeKeys.keys(dir, hid))
        assertEquals(k1, WardrobeKeys.latest(dir, hid))
        WardrobeKeys.remember(dir, hid, k2)
        // A failed write changes nothing (the caller then makes no look).
        WardrobeKeys.failNextForTest = true
        assertTrue(runCatching { WardrobeKeys.remember(dir, hid, Wardrobe.newKey()) }.isFailure)
        assertEquals(listOf(k1, k2), WardrobeKeys.keys(dir, hid))
        assertTrue(runCatching { WardrobeKeys.remember(dir, hid, "short") }.isFailure)
        // An unreadable file is read as empty and set aside (never overwritten blind) before the next write.
        WardrobeKeys.file(dir).writeText("{broken")
        assertTrue(WardrobeKeys.keys(dir, hid).isEmpty())
        WardrobeKeys.remember(dir, hid, k1)
        assertEquals(listOf(k1), WardrobeKeys.keys(dir, hid))
        assertEquals(1, dir.listFiles()!!.count { it.name.startsWith("wardrobe-keys.unreadable-") })
    }

    @Test fun format25_holdsTheKey_olderFormatsRefuseIt_badKeyRefused() {
        val st = hero(Wardrobe.newKey())
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(25, ok.data.version)
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse("a format-24 app refuses it", BackupCheck.inspect(text, true, current = 24) is Inspection.Ok)
        // A key inside a file that says format 24, or a malformed key: refused, never repaired. Review r1: each file is
        // sealed again after the change, so the seal passes and the D382 rule itself is what refuses it.
        val d = BackupFormat.decode(text)
        fun sealed(x: com.hobbies.tracker.data.BackupData) = BackupFormat.encode(BackupFormat.seal(x))
        assertTrue("an untouched resealed file is fine", BackupCheck.inspect(sealed(d), true) is Inspection.Ok)
        val why = "The hero looks in this backup are damaged: a wrong look key."
        assertEquals(Inspection.Problem(why), BackupCheck.inspect(sealed(d.copy(version = 24)), true))
        for (bad in listOf("abc", st.wardrobe.key.dropLast(1), st.wardrobe.key.uppercase(), " " + st.wardrobe.key))
            assertEquals(bad, Inspection.Problem(why), BackupCheck.inspect(sealed(d.copy(rpg = Json.parseToJsonElement(d.rpg!!.toString().replace(st.wardrobe.key, bad)))), true))
        // A format-24 file without a key restores as before.
        val plain24 = BackupFormat.decode(BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), hero(), PortableSettings(), true, "test", t0)))
        assertTrue(BackupCheck.inspect(sealed(plain24.copy(version = 24)), true) is Inspection.Ok)
        // A hero without a key writes none (older saves restore exactly).
        val plain = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), hero(), PortableSettings(), true, "test", t0))
        assertFalse(plain.contains("\"key\""))
        assertTrue(Ids.minted("wlk").startsWith("wlk_"))
    }

    @Test fun keyFor_aPendingLookFromBeforeKeepsItsKey() {
        val k1 = Wardrobe.newKey()
        val legacyHero = hero()
        val legacy = Wardrobe.legacyKey(legacyHero)
        // A pending base look made before D382 (legacy key), then the hero gets its random key.
        val pending = Wardrobe.attach(legacyHero, 1, Wardrobe.BASE, t0, "x", { Wardrobe.lookId(legacy, hid, 1, Wardrobe.BASE) }, null, 0, null, null)
        val st = Wardrobe.withKey(pending, k1)
        assertEquals(Wardrobe.PENDING, st.wardrobe.looks.single().state)
        assertEquals("the pending look's job keeps its legacy name", legacy, Wardrobe.keyFor(st, 1, Wardrobe.BASE))
        assertEquals("a trigger without a look uses the hero key", "wardrobe-k:$k1", Wardrobe.keyFor(st, 1, "w4"))
        // A look made with a key kept outside the save is found through that key.
        val k0 = Wardrobe.newKey()
        val older = Wardrobe.attach(hero(), 1, Wardrobe.BASE, t0, "x", { Wardrobe.lookId("wardrobe-k:$k0", hid, 1, Wardrobe.BASE) }, null, 0, null, null)
        val now = Wardrobe.withKey(older, k1)
        assertEquals("wardrobe-k:$k0", Wardrobe.keyFor(now, 1, Wardrobe.BASE, listOf(k0)))
        assertEquals("unknown key: the hero key (never a crash)", "wardrobe-k:$k1", Wardrobe.keyFor(now, 1, Wardrobe.BASE))
    }
}

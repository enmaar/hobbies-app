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
 * Paid picture import (D385–D387): the pinned approved set and the pack bindings ([PaidPack.problem]), the outside-save
 * picture list ([PaidImport.merged]), the screen rules (boss picture per stage, painted form per companion form, the
 * hero binding), the companion rig fit ([CompanionArt.fit]), the P5-05a F05 look key ([Wardrobe], [WardrobeKeys],
 * [WardrobeJobs.recover]) and format 25. The device part (library rows, attach, pieces drawn) is the smoke section P5-PAIDIMP.
 */
class PaidImportTest {
    private val t0 = 1_796_100_000_000L
    private val hid = "hid_" + "c".repeat(32)
    private val hex = { n: Int -> "%064x".format(n) }
    private val tmp = File(System.getProperty("java.io.tmpdir"), "paidimport-${System.nanoTime()}").apply { mkdirs() }

    // ------------------------------------------------------------------ the approved set (D385)

    private fun pic(slot: String, src: String = PaidPack.APPROVED[slot] ?: hex(9), pieces: List<List<Int>> = if (slot.contains("-form")) List(5) { listOf(it * 10, 0, 8, 8) } else emptyList()) =
        PaidPack.Picture(slot, "$slot.png", PaidPack.APPROVED_PICTURES[slot] ?: hex(slot.hashCode() and 0xffff), 100, 64, 64, "image/png", PaidPack.Source("v", "1", "k", "", src, if (slot.startsWith("title")) "grey-v2" else "grey"), pieces)

    private fun real(set: String, edit: (List<PaidPack.Picture>) -> List<PaidPack.Picture> = { it }, hero: String = if (set == "wardrobe") PaidPack.APPROVED_HERO else "",
                     companions: Map<String, PaidPack.PackCompanion>? = null, titleBosses: Map<String, PaidPack.PackTitleBoss>? = null): PaidPack.Manifest {
        val pics = PaidPack.APPROVED.keys.filter { PaidPack.setOf(it) == set }.map { pic(it) }
        val comps = companions ?: when (set) {
            "companion" -> (1..6).associate { "c$it" to PaidPack.PackCompanion(it + 10L, if (it == 3 || it == 6) "BIRD" else "QUAD") }
            "titlepet" -> (1..6).associate { "p$it" to PaidPack.PackCompanion(it + 20L, if (it == 3 || it == 6) "BIRD" else "QUAD") }
            else -> emptyMap()
        }
        val tbs = titleBosses ?: if (set == "titleboss") (1..6).associate { "t$it" to PaidPack.PackTitleBoss(it + 20L, "Made-up Boss $it") } else emptyMap()
        return PaidPack.Manifest(PaidPack.FORMAT, PaidPack.KIND, PaidPack.ROUTE, set, 1, edit(pics), hero, comps, nonce = hex(31337), titleBosses = tbs)
    }

    /** D801: the sets whose approved pictures are pinned so far (the title pets join once their last pictures are painted). */
    private val pinnedSets = PaidPack.SETS.filter { it in PaidPack.APPROVED_PACKS }

    /** ChatGPT F01: the made-up packs above sealed as if approved (the real seal is checked with the owner's packs below). */
    private val sealed = PaidPack.SETS.associateWith { PaidPack.approvedDigest(real(it)) }
    private fun problem(m: PaidPack.Manifest) = PaidPack.problem(m, approvedPacks = sealed)

    @Test fun theApprovedSetIsPinned() {
        val n = PaidPack.APPROVED.size
        assertEquals(mapOf("wardrobe" to 3, "boss" to 12, "companion" to 30, "titleboss" to 24), PaidPack.APPROVED.keys.groupingBy { PaidPack.setOf(it)!! }.eachCount().filterKeys { it != "titlepet" })
        assertTrue("D801 title pets: none or all 30", PaidPack.APPROVED.keys.count { PaidPack.setOf(it) == "titlepet" } in setOf(0, 30))
        assertTrue(PaidPack.APPROVED.values.all { Regex("^[0-9a-f]{64}$").matches(it) })
        assertEquals("every paid file is different", n, PaidPack.APPROVED.values.toSet().size)
        assertEquals("the cut-outs are pinned for the same slots", PaidPack.APPROVED.keys, PaidPack.APPROVED_PICTURES.keys)
        assertEquals(n, PaidPack.APPROVED_PICTURES.values.filter { Regex("^[0-9a-f]{64}$").matches(it) }.toSet().size)
        assertEquals("a seal per pinned set", PaidPack.APPROVED.keys.map { PaidPack.setOf(it) }.toSet(), PaidPack.APPROVED_PACKS.keys)
        for (s in pinnedSets) assertNull(s, problem(real(s)))
    }

    /** D801: a title boss pack names each boss's title once, with a plain name, and all four stages. */
    @Test fun titleBossPacks_needTheirTitles() {
        assertEquals("This picture pack doesn't say which title each boss is for.", problem(real("titleboss", titleBosses = emptyMap())))
        assertEquals("This picture pack doesn't say which title each boss is for.",
            problem(real("titleboss", titleBosses = (1..5).associate { "t$it" to PaidPack.PackTitleBoss(it.toLong(), "Boss $it") })))
        assertEquals("This picture pack is damaged (a boss's title is wrong).",
            problem(real("titleboss", titleBosses = (1..6).associate { "t$it" to PaidPack.PackTitleBoss(1L, "Boss $it") })))
        assertEquals("This picture pack is damaged (a boss's title is wrong).",
            problem(real("titleboss", titleBosses = (1..6).associate { "t$it" to PaidPack.PackTitleBoss(it.toLong(), "<b>Boss</b>") })))
        assertEquals("This picture pack is missing a boss stage.", problem(real("titleboss", { l -> l.filterNot { it.slot == "titleboss-t2-3" } })))
        // The title and name are inside the seal; another pack set may not carry title bosses.
        val t = real("titleboss")
        assertEquals("This picture pack isn't the approved one (its details were changed).",
            problem(t.copy(titleBosses = t.titleBosses + ("t1" to PaidPack.PackTitleBoss(999, "Made-up Boss 1")))))
        assertEquals("This picture pack isn't the approved one (its details were changed).",
            problem(t.copy(titleBosses = t.titleBosses + ("t1" to PaidPack.PackTitleBoss(21, "Other Name")))))
        assertNotNull(problem(real("boss").copy(titleBosses = mapOf("t1" to PaidPack.PackTitleBoss(1, "Stray Boss")))))
        // Slots: a title boss is its own set; a title pet reads as a companion (look + piece sheets).
        assertEquals("t3" to 4, PaidPack.titleBoss("titleboss-t3-4"))
        assertNull(PaidPack.titleBoss("titleboss-t3-5")); assertNull(PaidPack.boss("titleboss-t3-1"))
        assertEquals("p2" to "form3", PaidPack.companion("titlepet-p2-form3"))
        assertEquals(listOf("titleboss-t1-1", "titleboss-t1-2", "titleboss-t1-3", "titleboss-t1-4"), PaidPack.titleBosses(t).getValue("t1"))
        // Review: the v2 cut-out belongs to the title sets only (and only it).
        assertNotNull(problem(real("titleboss", { l -> l.map { it.copy(source = it.source.copy(profile = "grey")) } })))
        assertNotNull(problem(real("boss", { l -> l.map { it.copy(source = it.source.copy(profile = "grey-v2")) } })))
        // D801: the title pets aren't pinned yet, so a real title pet pack is refused (fail closed) until they are.
        if ("titlepet" !in PaidPack.APPROVED_PACKS) {
            val pets = (1..6).flatMap { i -> listOf("look", "form1", "form2", "form3", "form4").map { pic("titlepet-p$i-$it", src = hex(i * 10 + it.length)) } }
            assertNotNull(PaidPack.problem(real("titlepet", { pets })))
        }
        // Earlier packs keep their exact seal text: no tbs line without title bosses.
        assertFalse(PaidPack.canonical(real("boss")).contains("tbs="))
        assertTrue(PaidPack.canonical(t).contains("tbs=t1|21|Made-up Boss 1\n"))
    }

    @Test fun aRealPackOutsideTheApprovedSetIsRefused() {
        assertEquals("This picture pack doesn't hold the approved pictures.", problem(real("wardrobe", { it.dropLast(1) })))
        assertEquals("A picture in this pack isn't one of the approved paid pictures.", problem(real("boss", { l -> l.map { if (it.slot == "boss-season-basilisk-2") pic(it.slot, src = hex(5)) else it } })))
        // Review r1: the right paid file named, but another cut-out inside: refused too.
        assertEquals("A picture in this pack isn't one of the approved paid pictures.", problem(real("boss", { l -> l.map { if (it.slot == "boss-season-basilisk-2") it.copy(sha256 = hex(6)) else it } })))
        // The first (unused) stage-2 basilisk would have another paid hash: refused like any other picture.
        assertNotNull(problem(real("boss", { l -> l.map { if (it.slot.endsWith("-2")) pic(it.slot, src = hex(it.slot.length)) else it } })))
        assertEquals("This picture pack doesn't say which hero it was painted for.", problem(real("wardrobe", hero = "")))
        assertEquals("This picture pack is damaged (a hero for the wrong set).", problem(real("boss", hero = hex(1))))
        assertEquals("This picture pack doesn't say which title each companion is for.", problem(real("companion", companions = emptyMap())))
        assertEquals("This picture pack doesn't say which title each companion is for.",
            problem(real("companion", companions = (1..5).associate { "c$it" to PaidPack.PackCompanion(it.toLong(), "QUAD") })))
        val dup = (1..6).associate { "c$it" to PaidPack.PackCompanion(1L, "QUAD") }
        assertEquals("This picture pack is damaged (a companion's title is wrong).", problem(real("companion", companions = dup)))
        val badPlan = (1..6).associate { "c$it" to PaidPack.PackCompanion(it.toLong(), "SNAKE") }
        assertEquals("This picture pack is damaged (a companion's title is wrong).", problem(real("companion", companions = badPlan)))
    }

    /** The owner's real packs (private, never in the repository): run with PAID_PACKS_DIR set; skipped otherwise. */
    @Test fun theApprovedSealCoversEveryBindingFact_metadataTamperingRefused() {
        // ChatGPT F01: genuine pictures (the pinned hashes) with any binding fact changed: refused as not the approved pack.
        val why = "This picture pack isn't the approved one (its details were changed)."
        for (s in pinnedSets) assertNull(problem(real(s)))
        val c = real("companion")
        assertEquals(why, problem(c.copy(companions = c.companions + ("c2" to PaidPack.PackCompanion(999, "QUAD")))))
        assertEquals(why, problem(c.copy(companions = c.companions + ("c1" to PaidPack.PackCompanion(11, "BIRD")))))
        assertEquals(why, problem(c.copy(companions = c.companions.mapValues { (k, v) -> if (k == "c1") v.copy(item = 12) else if (k == "c2") v.copy(item = 11) else v })))
        assertEquals(why, problem(real("companion", { l -> l.map { if (it.slot == "companion-c1-form1") it.copy(pieces = it.pieces.map { b -> listOf(b[0] + 1, b[1], b[2], b[3]) }) else it } })))
        assertEquals(why, problem(c.copy(nonce = hex(1))))
        assertEquals(why, problem(real("boss", { l -> l.map { if (it.slot == "boss-pixel-behemoth-1") it.copy(width = it.width + 1) else it } })))
        assertEquals("This picture pack is damaged (no approval seal).", problem(c.copy(nonce = "")))
        // The wardrobe pack must name the approved hero look.
        assertEquals("These hero looks weren't painted for the approved hero.", problem(real("wardrobe", hero = hex(77))))
        // The seal is the same text in the builder and the app (cross-language check on the made-up fixture).
        val fx = PaidPack.read(File(fixtures(), "synthetic-pack.zip"), allowSynthetic = true).manifest
        assertEquals(File(fixtures(), "synthetic-pack.digest").readText().trim(), PaidPack.approvedDigest(fx))
    }

    private fun fixtures(): File = listOf(File("test-fixtures/p5-paid"), File("../test-fixtures/p5-paid")).first { it.isDirectory }

    @Test fun theOwnersRealPacksAreAccepted() {
        val dir = System.getenv("PAID_PACKS_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        for (s in pinnedSets) {
            val f = File(dir, "paid-$s.zip")
            if (s.startsWith("title") && !f.isFile) continue  // D801 packs: checked when present
            val p = PaidPack.read(f)
            assertEquals(s, p.manifest.set)
            assertEquals("the real pack carries the pinned seal", PaidPack.APPROVED_PACKS[s], PaidPack.approvedDigest(p.manifest))
            // ChatGPT F01: the genuine pictures with only a binding fact changed are refused.
            val m = p.manifest
            val tampered = when (s) {
                "wardrobe" -> m.copy(hero = hex(5))
                "boss" -> m.copy(nonce = hex(6))
                "titleboss" -> m.copy(titleBosses = m.titleBosses.mapValues { (k, v) -> if (k == "t1") v.copy(item = v.item + 1000) else v })
                "titlepet" -> m.copy(companions = m.companions.mapValues { (k, v) -> if (k == "p1") v.copy(item = v.item + 1000) else v })
                else -> m.copy(companions = m.companions.mapValues { (k, v) -> if (k == "c1") v.copy(item = v.item + 1000) else v })
            }
            assertNotNull("$s: tampered binding", PaidPack.problem(tampered))
            if (s == "companion" || s == "titlepet") assertNotNull(PaidPack.problem(m.copy(pictures = m.pictures.map { if (it.pieces.isNotEmpty()) it.copy(pieces = it.pieces.reversed()) else it })))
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
        assertEquals(3, a.pictures.size); assertEquals(PaidPack.APPROVED_HERO, a.hero)
        val b = PaidImport.merged(a, real("companion"))
        assertEquals(33, b.pictures.size); assertEquals(PaidPack.APPROVED_HERO, b.hero); assertEquals(6, b.companions.size)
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

    private fun packVersion(look: String, route: String = Identity.PACK_ROUTE): IdentityVersion {
        val c1 = IdentityPicture("c1", 1, "hero.x.v1.c1.r1", 1, look)
        return IdentityVersion(1, t0, Identity.APPROVED, "words", route = route, candidates = listOf(c1), chosen = c1.assetId)
    }

    @Test fun wardrobeLooksOnlyForTheApprovedHeroLook() {
        // ChatGPT F01: bound to the actual approved reference identity (the hero version's chosen look picture).
        val stash = PaidImport.Stash(hero = PaidPack.APPROVED_HERO)
        assertTrue(PaidImport.forHero(stash, packVersion(PaidPack.APPROVED_HERO), synthetic = false))
        assertFalse("another hero look", PaidImport.forHero(stash, packVersion(hex(8)), synthetic = false))
        assertFalse("a hero not made from a pack", PaidImport.forHero(stash, packVersion(PaidPack.APPROVED_HERO, route = "mock-hero"), synthetic = false))
        assertFalse("a list naming another hero", PaidImport.forHero(PaidImport.Stash(hero = hex(8)), packVersion(hex(8)), synthetic = false))
        assertFalse("no hero named", PaidImport.forHero(PaidImport.Stash(), packVersion(PaidPack.APPROVED_HERO), synthetic = false))
        assertFalse("no chosen look", PaidImport.forHero(stash, IdentityVersion(1, t0, Identity.APPROVED, "w", route = Identity.PACK_ROUTE), synthetic = false))
        assertTrue("the made-up pack (Hobbies Test only)", PaidImport.forHero(PaidImport.Stash(), packVersion("x", route = "mock-hero"), synthetic = true))
    }

    // ------------------------------------------------------------------ the companion rig fit (D386)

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

    // ------------------------------------------------------------------ the look key (P5-05a ChatGPT F05, D385)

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
        // P7-04a (D532): through the whole contract too (the merge path is retired).
        assertEquals(k1, com.hobbies.tracker.rpg.TestReplace.pure(st, cloud).wardrobe.key)
    }

    @Test fun lookKey_recoveryFindsLooksMadeWithAnyEarlierKey_withTheirOwnIds() {
        val k1 = Wardrobe.newKey()
        // A legacy look's job (made before D385) and a look made with k1 — the save lost both (an older restore).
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
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs); D385 brought the key in at 25
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse("a format-24 app refuses it", BackupCheck.inspect(text, true, current = 24) is Inspection.Ok)
        // A key inside a file that says format 24, or a malformed key: refused, never repaired. Review r1: each file is
        // sealed again after the change, so the seal passes and the D385 rule itself is what refuses it.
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

    @Test fun keyFor_failsClosed_legacyPendingReadyMultipleAndMissingKeys() {
        val k0 = Wardrobe.newKey(); val k1 = Wardrobe.newKey()
        val legacyHero = hero()
        val legacy = Wardrobe.legacyKey(legacyHero)
        fun look(st: RpgState, key: String, t: String, ready: Boolean) = Wardrobe.attach(st, 1, t, t0, "x", { Wardrobe.lookId(key, hid, 1, t) },
            if (ready) "a" else null, if (ready) 1 else 0, if (ready) hex(3) else null, null)
        // Legacy, pending: keeps the legacy key (its job and picture keep their names).
        val legacyPending = Wardrobe.withKey(look(legacyHero, legacy, Wardrobe.BASE, false), k1)
        assertEquals(Wardrobe.PENDING, legacyPending.wardrobe.looks.single().state)
        assertEquals(legacy, Wardrobe.keyFor(legacyPending, 1, Wardrobe.BASE))
        // READY made with the save's key.
        val ready = look(hero(k1), "wardrobe-k:$k1", Wardrobe.BASE, true)
        assertEquals("wardrobe-k:$k1", Wardrobe.keyFor(ready, 1, Wardrobe.BASE))
        // Multiple keys: made with k0 (kept outside the save), the save now has k1.
        val multi = Wardrobe.withKey(look(hero(), "wardrobe-k:$k0", Wardrobe.BASE, false), k1)
        assertEquals("wardrobe-k:$k0", Wardrobe.keyFor(multi, 1, Wardrobe.BASE, listOf(k1, k0)))
        // Missing key: the look's key isn't on this phone: null (nothing planned or attached under another name).
        assertNull(Wardrobe.keyFor(multi, 1, Wardrobe.BASE))
        assertNull(Wardrobe.keyFor(look(hero(k1), "wardrobe-k:$k0", Wardrobe.BASE, true), 1, Wardrobe.BASE, listOf(k1)))
        // No look, a picture given before (its job trigger kept outside the save): that key, or null.
        val tok0 = Wardrobe.jobTrigger("wardrobe-k:$k0", hid, 1, Wardrobe.BASE)
        assertEquals("wardrobe-k:$k0", Wardrobe.keyFor(hero(k1), 1, Wardrobe.BASE, listOf(k0), tok0))
        assertNull("the key behind the kept name is gone", Wardrobe.keyFor(hero(k1), 1, Wardrobe.BASE, emptyList(), tok0))
        val tokLegacy = Wardrobe.jobTrigger(legacy, hid, 1, Wardrobe.BASE)
        assertEquals(legacy, Wardrobe.keyFor(hero(k1), 1, Wardrobe.BASE, emptyList(), tokLegacy))
        // Neither: a new look gets the hero's key.
        assertEquals("wardrobe-k:$k1", Wardrobe.keyFor(hero(k1), 1, "w4"))
    }

    // ------------------------------------------------------------------ import commit / rollback (ChatGPT F03)

    private fun pngBytes(n: Int) = ByteArray(64 + n) { (it * 7 + n).toByte() }

    private fun packOf(n: Int, set: String = "boss"): Pair<PaidPack.Manifest, Map<String, ByteArray>> {
        val slots = PaidPack.APPROVED.keys.filter { PaidPack.setOf(it) == set }.take(n)
        val bytes = slots.mapIndexed { i, sl -> sl to pngBytes(i) }.toMap()
        val pics = slots.map { sl -> pic(sl).copy(sha256 = HeroPack.sha256(bytes.getValue(sl)), bytes = bytes.getValue(sl).size.toLong()) }
        return PaidPack.Manifest(PaidPack.FORMAT, PaidPack.KIND, PaidPack.ROUTE, set, 1, pics, nonce = hex(1)) to bytes
    }

    private fun files(dir: File) = HeroPack.dir(dir).listFiles()?.map { it.name }?.sorted().orEmpty()

    @Test fun commit_isAllOrNothing_atEveryStep() {
        val (m, bytes) = packOf(4)
        val shared = File(tmp, "shared").apply { mkdirs() }
        // A picture that was already on the phone (e.g. the hero pack's) is never removed by a rollback.
        HeroPack.keep(shared, bytes.getValue(m.pictures[1].slot))
        val before = files(shared)
        for (point in listOf("keep:0", "keep:1", "keep:3", "stash")) {
            PaidImport.failAtForTest = point
            assertTrue(point, runCatching { PaidImport.commit(shared, m) { bytes.getValue(it) } }.isFailure)
            assertEquals("$point: the phone is as it was", before, files(shared))
            assertFalse(point, PaidImport.journalFile(shared).exists())
            assertEquals(point, PaidImport.Stash(), PaidImport.readStash(shared))
        }
        PaidImport.failAtForTest = null
        val st = PaidImport.commit(shared, m) { bytes.getValue(it) }
        assertEquals(4, st.pictures.size)
        assertEquals(st, PaidImport.readStash(shared))
        assertFalse(PaidImport.journalFile(shared).exists())
        // The same pack again: the same list and files.
        val files1 = files(shared)
        assertEquals(st, PaidImport.commit(shared, m) { bytes.getValue(it) })
        assertEquals(files1, files(shared))
    }

    @Test fun anImportKilledBeforeItsCommit_isUndoneAtTheNextStart_aCommittedOneIsKept() {
        val (m, bytes) = packOf(3)
        val d = File(tmp, "killed").apply { mkdirs() }
        // Killed after two pictures were kept (the journal names all three new ones).
        val added = m.pictures.map { it.sha256 }
        File(d, "paid-import.pending.json").writeText("""{"format":1,"added":${added.joinToString(",", "[", "]") { "\"$it\"" }}}""")
        m.pictures.take(2).forEach { HeroPack.keep(d, bytes.getValue(it.slot)) }
        assertEquals(2, files(d).size)
        PaidImport.rollback(d)
        assertEquals(emptyList<String>(), files(d))
        assertFalse(PaidImport.journalFile(d).exists())
        // Killed after the commit but before the journal went: nothing is removed.
        val st = PaidImport.commit(d, m) { bytes.getValue(it) }
        File(d, "paid-import.pending.json").writeText("""{"format":1,"added":${added.joinToString(",", "[", "]") { "\"$it\"" }}}""")
        PaidImport.rollback(d)
        assertEquals(3, files(d).size)
        assertEquals(st, PaidImport.readStash(d))
        // A damaged journal names nothing: nothing removed, the journal goes.
        PaidImport.journalFile(d).writeText("{broken")
        PaidImport.rollback(d)
        assertEquals(3, files(d).size); assertFalse(PaidImport.journalFile(d).exists())
    }

    @Test fun lookNamesAreKeptOutsideTheSave_andSurviveAMerge() {
        val st = PaidImport.Stash(looks = mapOf(PaidImport.lookRef(hid, 1, "base") to "t" + "a".repeat(16)))
        val d = File(tmp, "names").apply { mkdirs() }
        val merged = PaidImport.merged(st, real("boss"))
        assertEquals(st.looks, merged.looks)
        // Written and read back like the rest of the list.
        val (m, bytes) = packOf(1)
        PaidImport.commit(d, m) { bytes.getValue(it) }
        assertEquals(emptySet<String>(), PaidImport.importedTriggers(d, hid, 1))
    }

    // ------------------------------------------------------------------ the companion pieces cache (ChatGPT F04)

    @Test fun piecesCache_validOnlyForItsPictureRigAndGeneration() {
        CompanionArt.clearPaid()
        val key = CompanionArt.paidKey(5, 1)
        val g = CompanionArt.paidGen
        assertTrue(CompanionArt.putPaid(key, CompanionArt.PaidEntry(hex(1), BodyPlan.QUAD, g, emptyList())))
        assertNotNull(CompanionArt.paidFor(5, 0, 4, BodyPlan.QUAD))
        assertNull("another rig", CompanionArt.paidFor(5, 0, 4, BodyPlan.BIRD))
        assertTrue(CompanionArt.hasPaid(key, hex(1), BodyPlan.QUAD))
        assertFalse("another picture (re-import): loaded again", CompanionArt.hasPaid(key, hex(2), BodyPlan.QUAD))
        // A restore or a new import starts a new generation: old pieces are not shown, a load still running is dropped.
        CompanionArt.clearPaid()
        assertNull(CompanionArt.paidFor(5, 0, 4, BodyPlan.QUAD))
        assertFalse("a load begun before the clear", CompanionArt.putPaid(key, CompanionArt.PaidEntry(hex(1), BodyPlan.QUAD, g, emptyList())))
        assertNull(CompanionArt.paidFor(5, 0, 4, BodyPlan.QUAD))
        CompanionArt.clearPaid()
    }
}

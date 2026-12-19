package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.generation.GenAsset
import com.hobbies.tracker.generation.GenJob
import com.hobbies.tracker.generation.GenKeys
import com.hobbies.tracker.generation.GenPrivacy
import com.hobbies.tracker.generation.GenRules
import com.hobbies.tracker.generation.GenState
import com.hobbies.tracker.generation.IdentityJobs
import com.hobbies.tracker.generation.HeroPack
import kotlinx.coroutines.runBlocking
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

/**
 * P5-04a (D191–D195): the universal hero's identity. Synthetic, made-up heroes only (rule 16). Covers AC 1 (B27-T01: every
 * legacy class, no class, favourite/looks/Cozy, high level: nothing but the identity changes), AC 2 (one id, same key =
 * same job), AC 2b (anchor + bring back, same id), AC 2c (switching shows only), AC 3 (versions kept), AC 4 (format 20,
 * format 19 refused, old files without identity), AC 5/5b (online text, merge/replace never wipe it).
 */
class P504aTest {
    private val t0 = 1_796_040_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var n = 0
    private fun mint() = Ids.minted("hid")
    private lateinit var dir: File
    @Before fun setUp() { dir = kotlin.io.path.createTempDirectory("p504a").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    private val words = "A tall traveller with a green cloak, short dark hair and a calm smile."

    private fun base(cls: String? = "MONK") = RpgState(heroClass = cls, name = "Test", startedAt = t0 - 86_400_000L, seed = 4242L, gold = 321, goldEarned = 900,
        shards = 7, home = 3, perks = mapOf("SCHOLAR" to 2), claimed = setOf("drop:1:10", "kill:1"), lastLevel = 14)

    private fun entry(st: RpgState, pics: List<AnchorPicture> = emptyList(), at: Long = t0) = IdentityAnchor.entry(st.identity, pics, at)!!
    private fun apic(id: String, n: Int) = AnchorPicture(id, 1, "hero", "%064x".format(n), 10, "image/png", 64, 64, "gen:x", listOf("e"))

    private fun pic(hid: String, v: Int, slot: String, round: Int) =
        IdentityPicture(slot, round, IdentityJobs.target(hid, v, slot, round), 1, "%064x".format(++n), "job_" + "%032x".format(n))

    /** Draft → words → candidates → choose → sheet → approve, as the creator does it (pure). */
    private fun approved(st0: RpgState, now: Long = t0): RpgState {
        var st = Identity.startDraft(st0, now, ::mint)
        val v = Identity.open(st.identity)!!.v
        st = Identity.edit(st, v, words, "calm", "mentor")!!
        st = Identity.nextRound(st, v, IdentityJobs.MOCK_ROUTE)!!
        val hid = st.identity.id
        st = Identity.attach(st, v, (1..4).map { pic(hid, v, "c$it", 1) }, sheet = false)
        st = Identity.choose(st, v, IdentityJobs.target(hid, v, "c2", 1))!!
        st = Identity.attach(st, v, Identity.SHEET.map { pic(hid, v, it, 1) }, sheet = true)
        return Identity.approve(st, v, now)!!
    }

    // ------------------------------------------------------------------ AC 1 (B27-T01) and AC 2c

    @Test fun ac1_everyLegacyClassNoClassMarksAndHighLevel_onlyTheIdentityChanges() {
        val heroes = HeroClass.entries.map { base(it.name) } + base(null) +
            base().copy(stable = StableRewards(version = Stable.VERSION)).let { s -> Stable.withCozy(Stable.withLook(Stable.withFavourite(s, Moment.QUICK, t0), HeroClass.MAGE, t0 + 1), true, t0 + 2) } +
            base().copy(lastLevel = 80, gold = 99_999, goldEarned = 500_000)
        assertTrue("the marks fixture really has marks", heroes[6].stable.looks.isNotEmpty() && heroes[6].stable.favs.isNotEmpty())
        for (h in heroes) {
            var st = approved(h)
            st = Identity.show(st, null)!!
            st = Identity.show(st, 1)!!
            assertEquals("${h.heroClass}: nothing but the identity changed", h, st.copy(identity = HeroIdentity()))
            assertEquals(1, st.identity.shown)
            // Switching back to the class look is display only (no same-class no-op trap, AC 2c).
            assertEquals(h, Identity.show(st, null)!!.copy(identity = HeroIdentity()))
        }
    }

    @Test fun ac2c_showOnlyAcceptsAnApprovedVersion_andNeverMarksALook() {
        val st = Identity.startDraft(base(), t0, ::mint)
        assertNull("a draft can't be shown", Identity.show(st, 1))
        val a = approved(base())
        assertNull(Identity.show(a, 9))
        assertEquals(a.stable, Identity.show(a, null)!!.stable)
        assertEquals(a.heroClass, Identity.show(a, null)!!.heroClass)
    }

    // ------------------------------------------------------------------ AC 2: one id, no double draft, same key = same job

    @Test fun ac2_oneIdPerSave_doubleTapCancelAndStartAgainKeepTheId() {
        var st = Identity.startDraft(base(), t0, ::mint)
        val hid = st.identity.id
        assertTrue(Identity.ID.matches(hid))
        assertTrue(Ids.isNewKindId(hid))
        assertEquals("a double tap reuses the open draft", st, Identity.startDraft(st, t0 + 1, ::mint))
        st = Identity.cancel(st, 1)!!
        st = Identity.startDraft(st, t0 + 2, { error("never minted twice") })
        assertEquals(hid, st.identity.id)
        assertEquals(listOf(Identity.CANCELLED, Identity.DRAFT), st.identity.versions.map { it.state })
        assertEquals(listOf(1, 2), st.identity.versions.map { it.v })
    }

    @Test fun ac2_requestsAreStable_roundsAreBounded_andPersonalityNeverInARequest() {
        var st = Identity.startDraft(base(), t0, ::mint)
        assertNull("no pictures before words", Identity.nextRound(st, 1, IdentityJobs.MOCK_ROUTE))
        st = Identity.edit(st, 1, words, "stern", "friendly rival")!!
        st = Identity.nextRound(st, 1, IdentityJobs.MOCK_ROUTE)!!
        val ver = Identity.version(st.identity, 1)!!
        val a = IdentityJobs.candidates(st.identity.id, ver)
        assertEquals("the same version asks the same requests again (same keys = same jobs)", a, IdentityJobs.candidates(st.identity.id, ver))
        assertEquals(4, a.map { it.targetAsset }.toSet().size)
        a.forEach { r -> assertNull(GenRules.problem(r)); assertEquals(1, r.identityVersion); assertEquals(1, r.ordinal) }
        assertFalse("personality / relationship never go into a request", a.toString().contains("stern") || a.toString().contains("rival"))
        assertFalse(a.toString().contains("cloak"))
        st = Identity.nextRound(st, 1, IdentityJobs.MOCK_ROUTE)!!
        val b = IdentityJobs.candidates(st.identity.id, Identity.version(st.identity, 1)!!)
        assertTrue("try again = new requests", a.map { it.targetAsset }.intersect(b.map { it.targetAsset }.toSet()).isEmpty())
        st = Identity.nextRound(st, 1, IdentityJobs.MOCK_ROUTE)!!
        assertNull("at most ${Identity.MAX_ROUNDS} rounds", Identity.nextRound(st, 1, IdentityJobs.MOCK_ROUTE))
    }

    @Test fun ac2_collectReadsOnlyThisHeroesReadyPictures_andAttachIsIdempotent() {
        var st = Identity.startDraft(base(), t0, ::mint)
        st = Identity.nextRound(Identity.edit(st, 1, words, "", "")!!, 1, IdentityJobs.MOCK_ROUTE)!!
        val hid = st.identity.id
        val h = GenKeys.historyId(st.startedAt, st.seed)
        fun job(target: String, state: GenState, hist: String = h, v: Int = 1) = GenJob("job_" + "%032x".format(++n), "hero", target, 1, "e", hist, v, 0, "std", 1,
            GenPrivacy.ORDINARY, "mock-hero", 0, 1, state, t0, t0, asset = GenAsset("%064x".format(n), 10, "image/png", 64, 64, "gen:x", null, null, null), storedVersion = 2)
        val jobs = listOf(
            job(IdentityJobs.target(hid, 1, "c1", 1), GenState.READY), job(IdentityJobs.target(hid, 1, "c2", 1), GenState.DISPATCHED),
            job(IdentityJobs.target(hid, 1, "c3", 1), GenState.READY, hist = "h" + "0".repeat(24)),
            job(IdentityJobs.target(mint(), 1, "c4", 1), GenState.READY), job(IdentityJobs.target(hid, 1, "front", 1), GenState.READY),
        )
        val (c, s) = IdentityJobs.collect(jobs, hid, 1, h)
        assertEquals(listOf("c1"), c.map { it.slot })
        assertEquals(2, c.single().version)
        assertEquals(listOf("front"), s.map { it.slot })
        val once = Identity.attach(st, 1, c, sheet = false)
        assertEquals(once, Identity.attach(once, 1, c, sheet = false))
    }

    // ------------------------------------------------------------------ approve, cancel, versions (AC 3)

    @Test fun approveNeedsTheWholeSheet_andCancelKeepsPicturesButNeverShows() {
        var st = Identity.startDraft(base(), t0, ::mint)
        st = Identity.nextRound(Identity.edit(st, 1, words, "", "")!!, 1, IdentityJobs.MOCK_ROUTE)!!
        val hid = st.identity.id
        st = Identity.attach(st, 1, listOf(pic(hid, 1, "c1", 1)), sheet = false)
        st = Identity.choose(st, 1, IdentityJobs.target(hid, 1, "c1", 1))!!
        st = Identity.attach(st, 1, Identity.SHEET.take(5).map { pic(hid, 1, it, 1) }, sheet = true)
        assertNull("five of six pictures can't be approved", Identity.approve(st, 1, t0))
        assertNull("words are fixed once a picture is chosen", Identity.edit(st, 1, "Something else entirely.", "", ""))
        val c = Identity.cancel(st, 1)!!
        assertEquals(Identity.CANCELLED, c.identity.versions.single().state)
        assertEquals(st.identity.versions.single().sheet, c.identity.versions.single().sheet)
        assertNull(Identity.shown(c.identity))
        assertTrue("a cancelled draft is never anchored as a hero to show", entry(c).identity.versions.isEmpty())
    }

    @Test fun ac3_v1StaysInTheGalleryAfterV2() {
        var st = approved(base())
        st = Identity.startDraft(st, t0 + 10, ::mint)
        assertEquals("a new version starts from the approved words", words, Identity.open(st.identity)!!.description)
        st = Identity.edit(st, 2, "An older traveller with a grey cloak and a short beard.", "calm", "mentor")!!
        st = Identity.nextRound(st, 2, IdentityJobs.MOCK_ROUTE)!!
        val hid = st.identity.id
        st = Identity.attach(st, 2, listOf(pic(hid, 2, "c1", 1)), sheet = false)
        st = Identity.choose(st, 2, IdentityJobs.target(hid, 2, "c1", 1))!!
        st = Identity.approve(Identity.attach(st, 2, Identity.SHEET.map { pic(hid, 2, it, 1) }, sheet = true), 2, t0 + 20)!!
        assertEquals(2, st.identity.shown)
        assertEquals(listOf(Identity.APPROVED, Identity.APPROVED), st.identity.versions.map { it.state })
        assertEquals(1, Identity.show(st, 1)!!.identity.shown)
        assertEquals(2, Identity.active(st.identity)!!.v)
    }

    @Test fun theLocalCheckRefusesEmptyLongRealNamesAndSexualWording() {
        assertNotNull(Identity.problem(""))
        assertNotNull(Identity.problem("x".repeat(601)))
        assertNotNull(Identity.problem("Looks exactly like Batman in a cape"))
        assertNotNull(Identity.problem("A sexy warrior"))
        assertNotNull(Identity.problem(words, relationship = "x".repeat(121)))
        assertNull(Identity.problem(words, "calm", "mentor"))
        assertNull("a word that only contains a blocked one is fine", Identity.problem("A smart traveller from Mariopolis"))
    }

    // ------------------------------------------------------------------ AC 5 / 5b: online row, merge, replace

    @Test fun ac5_onlineRowCarriesTheIdentityText_ac5b_mergeKeepsTheLocalIdentity() {
        val st = approved(base())
        val cloud = json.encodeToString(RpgState.serializer(), Ledger.forCloud(st))
        assertTrue(cloud.contains("\"identity\"") && cloud.contains(words))
        val remoteWithout = st.copy(identity = HeroIdentity(), gold = st.gold)
        // P7-04a (D532): through the contract's replace (Identity.forReplace), the only way an online hero arrives.
        assertEquals(st.identity, TestReplace.pure(st, remoteWithout).identity)
        assertEquals(st.identity, TestReplace.book(st, remoteWithout).state.identity)
        val other = st.copy(identity = HeroIdentity(mint()))
        assertEquals("the phone is the only writer", st.identity.copy(otherOnline = null), TestReplace.pure(st, other).identity.copy(otherOnline = null))
        assertEquals("another hero online is only noted", other.identity.id, TestReplace.pure(st, other).identity.otherOnline)
    }

    @Test fun ac5b_forReplace_emptyTakesOnline_sameIdKeepsLocal_otherIdIsKeptAside() {
        val local = approved(base()).identity
        assertEquals(local, Identity.forReplace(local, HeroIdentity()))
        assertEquals(local, Identity.forReplace(HeroIdentity(), local))
        val older = local.copy(versions = emptyList())
        assertEquals(local, Identity.forReplace(local, older))
        val newer = local.copy(versions = local.versions + local.versions.last().copy(v = 2, state = Identity.DRAFT))
        assertEquals("another phone wrote newer versions of the same hero", newer, Identity.forReplace(local, newer))
        val other = HeroIdentity(mint())
        val r = Identity.forReplace(local, other)
        assertEquals(local, r.copy(otherOnline = null))
        assertEquals(other.id, r.otherOnline)
    }

    @Test fun ac5b_heroBookReplaceFromCloud_keepsTheLocalIdentity_withACheckedCopyFirst() = runBlocking {
        val b = HeroBook(dir, clock = { t0 })
        val st = approved(base())
        b.replaceExact(st, "restore", imported = false)
        assertTrue(b.replaceFromCloud(st.copy(identity = HeroIdentity())))
        assertEquals(st.identity, b.state.value.identity)
        assertTrue("the hero with its identity was kept in a checked copy", b.keptLedgers().any { b.decode(it.readText()).identity == st.identity })
        val other = mint()
        assertTrue(b.replaceFromCloud(st.copy(identity = HeroIdentity(other))))
        assertEquals(st.identity.versions, b.state.value.identity.versions)
        assertEquals(other, b.state.value.identity.otherOnline)
    }

    // ------------------------------------------------------------------ AC 4: backup format 20

    @Test fun ac4_format20HoldsTheIdentityExactly_format19AppRefuses_emptyIdentityNotWritten() {
        val st = approved(base())
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse(BackupCheck.inspect(text, true, current = 19) is Inspection.Ok)
        val plain = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), base(), PortableSettings(), true, "test", t0))
        val p = BackupCheck.inspect(plain, true) as Inspection.Ok
        assertFalse("an empty identity is not written", (p.data.rpg as JsonObject).containsKey("identity"))
        assertTrue(BackupFormat.decodeHero(p.data.rpg!!).identity.empty)
        assertFalse("no fractional numbers in the identity", Regex("\"[a-zA-Z]+\":-?[0-9]+\\.[0-9]").containsMatchIn(json.encodeToString(HeroIdentity.serializer(), st.identity)))
    }

    // ------------------------------------------------------------------ AC 2b: the anchor and "Bring back your hero"

    @Test fun ac2b_anchorBringsBackTheSameIdAfterAnOlderSave_andNeverOverAnotherHero() {
        val st = approved(base())
        val e = entry(st, listOf(apic("hero.x", 1)))
        IdentityAnchor.keep(dir, e)
        val back = IdentityAnchor.read(dir)!!
        assertEquals(IdentityAnchor.merge(null, e), back)
        val older = base() // a save from before the hero
        val brought = Identity.bringBack(older, back.lastApproved()!!.identity)!!
        assertEquals(st.identity.id, brought.identity.id)
        assertEquals(st.identity.versions, brought.identity.versions)
        assertEquals(older, brought.copy(identity = HeroIdentity()))
        assertNull("never over a save that has its own identity", Identity.bringBack(Identity.startDraft(older, t0, ::mint), back.lastApproved()!!.identity))
        IdentityAnchor.file(dir).writeText("{ not json")
        assertNull("a damaged anchor is ignored", IdentityAnchor.read(dir))
        IdentityAnchor.keep(dir, e, now = t0 + 5)
        assertTrue("a damaged anchor is set aside, never overwritten", File(dir, "hero-identity-anchor.unreadable-${t0 + 5}.json").readText() == "{ not json")
        assertEquals(IdentityAnchor.merge(null, e), IdentityAnchor.read(dir))
    }

    @Test fun anchorKeepsOnlyApprovedVersions() {
        var st = approved(base())
        st = Identity.startDraft(st, t0 + 1, ::mint)
        val a = entry(st)
        assertEquals(listOf(1), a.identity.versions.map { it.v })
        assertEquals("the open draft's number is reserved", 2, a.identity.usedV)
        val d = entry(Identity.nextRound(Identity.edit(Identity.startDraft(base(), t0, ::mint), 1, words, "", "")!!, 1, IdentityJobs.MOCK_ROUTE)!!)
        assertTrue(d.identity.versions.isEmpty())
        assertEquals("a draft-only hero is kept with its reservations", mapOf(1 to 1), d.rounds)
    }

    // ------------------------------------------------------------------ C08 golden (P5-03b DEFERRED: before the next bump)

    @Test fun c08_aRealFormat19Backup_restoresExactly_withoutAnIdentity_andCanThenMakeOne() = runBlocking {
        val f = listOf(File("../test-fixtures/p5-04a/v19-before-identity.json"), File("test-fixtures/p5-04a/v19-before-identity.json")).first { it.exists() }
        // Pinned: the committed file (written by the format-19 code, generator kept beside it) is never resealed or rewritten.
        assertEquals("b14bc23c9c18599b28311c1ae2b6bb0c0c7e02384bab2541ef294136c7f5b9a0",
            java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) })
        val ok = BackupCheck.inspect(f.readText(), true) as Inspection.Ok
        assertEquals(19, ok.data.version)
        assertTrue("a format-19 app reads it too", BackupCheck.inspect(f.readText(), true, current = 19) is Inspection.Ok)
        val fileHero = BackupFormat.decodeHero(ok.data.rpg!!)
        assertTrue(fileHero.identity.empty)
        assertEquals(1, fileHero.vault.entries.size)
        val target = com.hobbies.tracker.backup.BackupRestoreTest.FakeStores(hero = base())
        val r = com.hobbies.tracker.backup.RestoreEngine(target, dir, true, "test", clock = { t0 }).restore(ok.data)
        assertTrue("$r", r is com.hobbies.tracker.backup.RestoreResult.Restored)
        assertEquals(fileHero, target.hero)
        // The restored older hero can get an identity; nothing else of it changes.
        val made = approved(target.hero)
        assertEquals(fileHero, made.copy(identity = HeroIdentity()))
    }

    // ------------------------------------------------------------------ review round 1 fixes

    @Test fun bF1_aRestoreNeverRewindsTheAnchor_sameHeroIsUnited_otherHeroReplaces() {
        var st = approved(base())
        val a1 = entry(st, listOf(apic("hero.a", 1)))
        st = Identity.startDraft(st, t0 + 1, ::mint)
        st = Identity.edit(st, 2, words, "", "")!!
        st = Identity.nextRound(st, 2, IdentityJobs.MOCK_ROUTE)!!
        val hid = st.identity.id
        st = Identity.attach(st, 2, listOf(pic(hid, 2, "c1", 1)), sheet = false)
        st = Identity.choose(st, 2, IdentityJobs.target(hid, 2, "c1", 1))!!
        st = Identity.approve(Identity.attach(st, 2, Identity.SHEET.map { pic(hid, 2, it, 1) }, sheet = true), 2, t0 + 2)!!
        val a12 = entry(st, a1.pictures + apic("hero.b", 2))
        // A restore back to the v1-only save: the anchor keeps v2 and its pictures.
        val m = IdentityAnchor.merge(IdentityAnchor.merge(null, a12), a1)
        val h = m.hero(st.identity.id)!!
        assertEquals(listOf(1, 2), h.identity.versions.map { it.v })
        assertEquals(2, h.pictures.size)
        assertEquals(1, h.identity.shown)
        IdentityAnchor.write(dir, m)
        assertEquals(m, IdentityAnchor.read(dir))
        val other = entry(approved(base()))
        val both = IdentityAnchor.merge(m, other)
        assertEquals("closeout F03: another hero is added, never replaces", listOf(h, other), both.heroes)
    }

    @Test fun bF2_afterBringBackAVersionNumberIsNeverUsedTwice() {
        var st = approved(base())
        st = Identity.cancel(Identity.startDraft(st, t0 + 1, ::mint), 2)!!
        val anchor = entry(st).identity
        assertEquals(listOf(1), anchor.versions.map { it.v })
        assertEquals(2, anchor.usedV)
        val back = Identity.bringBack(base(), anchor)!!
        val next = Identity.startDraft(back, t0 + 3, { error("never minted") })
        assertEquals("v2 was used by the cancelled draft", 3, Identity.open(next.identity)!!.v)
        val ver = Identity.nextRound(Identity.edit(next, 3, words, "", "")!!, 3, IdentityJobs.MOCK_ROUTE)!!.identity
        assertTrue(IdentityJobs.candidates(ver.id, Identity.version(ver, 3)!!).all { it.targetAsset.contains(".v3.") })
    }

    @Test fun bF3_summaryFieldsForWebAndClaude() {
        val st = approved(base())
        assertEquals(mapOf("heroDescription" to words, "heroPersonality" to "calm", "heroRelationship" to "mentor"), Identity.summary(st.identity))
        assertNull(Identity.summary(Identity.startDraft(base(), t0, ::mint).identity))
    }

    @Test fun bF4_bF8_sameIdWithMovedStatesIsTaken_andTheOtherHeroNoteClears() {
        val draft = Identity.startDraft(base(), t0, ::mint).identity
        val moved = draft.copy(versions = draft.versions.map { it.copy(state = Identity.APPROVED) })
        assertEquals(moved, Identity.forReplace(draft, moved))
        assertEquals("an approved version never goes back to a draft", moved, Identity.forReplace(moved, draft))
        val noted = moved.copy(otherOnline = mint())
        assertNull(Identity.forReplace(noted, moved).otherOnline)
    }

    @Test fun r2N1_restoringAnOlderSaveOfTheSameHeroNeverReusesAVersion() {
        val v1 = approved(base())
        var st = Identity.startDraft(v1, t0 + 1, ::mint)
        st = Identity.cancel(st, 2)!!
        val anchor = entry(st)
        assertEquals(2, anchor.identity.usedV)
        // The older save (only v1) comes back: without the anchor it would pick v2 again.
        assertEquals(2, Identity.open(Identity.startDraft(v1, t0 + 2, ::mint).identity)!!.v)
        assertEquals("the anchor of the same hero lifts the number", 3, Identity.open(Identity.startDraft(v1, t0 + 2, ::mint, anchor).identity)!!.v)
        val otherAnchor = anchor.copy(identity = anchor.identity.copy(id = mint(), usedV = 9))
        assertEquals("another hero's anchor is ignored", 2, Identity.open(Identity.startDraft(v1, t0 + 2, ::mint, otherAnchor).identity)!!.v)
    }

    @Test fun r2N2_aLaggingOnlineCopyNeverWinsOrGoesBack() {
        var st = Identity.startDraft(base(), t0, ::mint)
        val early = st.identity
        st = Identity.edit(st, 1, words, "calm", "mentor")!!
        val later = st.identity
        assertEquals("equal state, older words: local stays", later, Identity.forReplace(later, early))
        st = Identity.nextRound(st, 1, IdentityJobs.MOCK_ROUTE)!!
        val v = Identity.version(st.identity, 1)!!
        val chosen = st.identity.copy(versions = listOf(v.copy(state = Identity.CHOSEN)))
        assertEquals("chosen never goes back to draft", chosen, Identity.forReplace(chosen, st.identity))
        assertEquals("draft moves on to chosen", chosen, Identity.forReplace(st.identity, chosen))
        val bumped = chosen.copy(usedV = 5)
        assertEquals("usedV keeps the higher side", 5, Identity.forReplace(bumped, chosen).usedV)
        assertEquals("usedV keeps the higher side", 5, Identity.forReplace(chosen, bumped).usedV)
    }

    // ------------------------------------------------------------------ external review closeout (ChatGPT 7.2)

    /** v1 approved, then a v2 draft with words and four round-1 candidates (the state an older backup may hold). */
    private fun v2Round1(): RpgState {
        var st = Identity.startDraft(approved(base()), t0 + 1, ::mint)
        st = Identity.nextRound(Identity.edit(st, 2, "An older traveller with a grey cloak.", "calm", "mentor")!!, 2, IdentityJobs.MOCK_ROUTE)!!
        val hid = st.identity.id
        return Identity.attach(st, 2, (1..4).map { pic(hid, 2, "c$it", 1) }, sheet = false)
    }

    @Test fun cF01_restoringAnAlreadyUsedDraftNeverReusesARoundOrSheetKey() {
        val older = v2Round1()
        val hid = older.identity.id
        // After that backup: "Try again" (round 2), then a choice (sheet round 1). The anchor reserved both.
        var later = Identity.nextRound(older, 2, IdentityJobs.MOCK_ROUTE)!!
        later = Identity.attach(later, 2, (1..4).map { pic(hid, 2, "c$it", 2) }, sheet = false)
        later = Identity.choose(later, 2, IdentityJobs.target(hid, 2, "c1", 2))!!
        val a = entry(later)
        assertEquals(2, a.rounds[2]); assertEquals(1, a.sheetRounds[2])
        // The older save comes back with the open v2 draft at round 1.
        assertEquals("without the anchor round 2 would be asked again", 2, Identity.version(Identity.nextRound(older, 2, IdentityJobs.MOCK_ROUTE)!!.identity, 2)!!.round)
        val again = Identity.nextRound(older, 2, IdentityJobs.MOCK_ROUTE, a)!!
        assertEquals("the next round skips the reserved one", 3, Identity.version(again.identity, 2)!!.round)
        assertTrue(IdentityJobs.candidates(hid, Identity.version(again.identity, 2)!!).none { it.targetAsset.endsWith(".r2") || it.targetAsset.endsWith(".r1") })
        assertNull("past the last round: refused, never a reused key", Identity.nextRound(again, 2, IdentityJobs.MOCK_ROUTE, a.copy(rounds = mapOf(2 to 3))))
        val chose = Identity.choose(older, 2, IdentityJobs.target(hid, 2, "c3", 1), a)!!
        assertEquals("the sheet round reserved since is skipped", 2, Identity.version(chose.identity, 2)!!.sheetRound)
        assertEquals("without the anchor sheet round 1 would be asked again", 1, Identity.version(Identity.choose(older, 2, IdentityJobs.target(hid, 2, "c3", 1))!!.identity, 2)!!.sheetRound)
        assertNull(Identity.nextSheetRound(chose, 2, a.copy(sheetRounds = mapOf(2 to 2))))
        assertEquals("another hero's reservations don't apply", 2, Identity.version(Identity.nextRound(older, 2, IdentityJobs.MOCK_ROUTE, a.copy(identity = a.identity.copy(id = mint())))!!.identity, 2)!!.round)
    }

    @Test fun cF02_anAnchorWriteThatFailsLeavesTheOldAnchor() {
        val e1 = entry(approved(base()))
        IdentityAnchor.keep(dir, e1)
        val before = IdentityAnchor.file(dir).readText()
        IdentityAnchor.failNextKeepForTest = true
        val e2 = entry(approved(base()))
        assertTrue(runCatching { IdentityAnchor.keep(dir, e2) }.isFailure)
        assertEquals("an interrupted write changes nothing", before, IdentityAnchor.file(dir).readText())
        IdentityAnchor.keep(dir, e2)
        assertEquals(2, IdentityAnchor.read(dir)!!.heroes.size)
    }

    @Test fun cF03_restoringHeroAAfterApprovingHeroB_keepsBoth_andNewerVersionsComeBack() {
        val a = approved(base())
        val b = approved(base(), t0 + 50)
        IdentityAnchor.keep(dir, entry(a, at = t0))
        IdentityAnchor.keep(dir, entry(b, at = t0 + 50))
        // The save with hero A is restored and touched again: B stays kept.
        IdentityAnchor.keep(dir, entry(a, at = t0 + 60))
        val f = IdentityAnchor.read(dir)!!
        assertEquals(setOf(a.identity.id, b.identity.id), f.heroes.map { it.identity.id }.toSet())
        assertEquals(a.identity.id, f.lastApproved()!!.identity.id)
        assertEquals(b.identity.versions, f.hero(b.identity.id)!!.identity.versions)
        // Newer approved versions of the same hero after an older save of it: v2 missing, then v2 still an open draft.
        var two = v2Round1()
        val hid = two.identity.id
        two = Identity.choose(two, 2, IdentityJobs.target(hid, 2, "c1", 1))!!
        two = Identity.approve(Identity.attach(two, 2, Identity.SHEET.map { pic(hid, 2, it, 1) }, sheet = true), 2, t0 + 9)!!
        val anchor = entry(two)
        val onlyV1 = two.copy(identity = two.identity.copy(versions = two.identity.versions.take(1), shown = 1, usedV = 1))
        assertEquals(listOf(2), Identity.recoverable(onlyV1, anchor).map { it.v })
        val back = Identity.recover(onlyV1, anchor)!!
        assertEquals(two.identity.versions, back.identity.versions)
        assertEquals("the shown pointer stays", 1, back.identity.shown)
        assertEquals(onlyV1.copy(identity = HeroIdentity()), back.copy(identity = HeroIdentity()))
        val openV2 = v2Round1().let { it.copy(identity = it.identity.copy(id = hid)) }
        assertEquals("an open draft that was approved since comes back approved", Identity.APPROVED, Identity.version(Identity.recover(openV2, anchor)!!.identity, 2)!!.state)
        assertNull("nothing missing: nothing to do", Identity.recover(two, anchor))
        assertTrue("another hero's anchor brings nothing", Identity.recoverable(onlyV1, entry(b)).isEmpty())
    }

    @Test fun cF04_aConflictingHigherStateOnlineCopyIsNeverTaken() {
        val local = v2Round1()
        val hid = local.identity.id
        val l2 = Identity.version(local.identity, 2)!!
        fun with(v: IdentityVersion) = local.identity.copy(versions = local.identity.versions.map { if (it.v == 2) v else it })
        val honest = Identity.choose(local, 2, IdentityJobs.target(hid, 2, "c1", 1))!!.identity
        assertEquals("a real continuation is taken", honest, Identity.forReplace(local.identity, honest))
        val otherWords = with(Identity.version(honest, 2)!!.copy(description = "Someone else entirely."))
        assertEquals(local.identity, Identity.forReplace(local.identity, otherWords))
        val otherPics = with(Identity.version(honest, 2)!!.copy(candidates = l2.candidates.drop(1)))
        assertEquals(local.identity, Identity.forReplace(local.identity, otherPics))
        val approvedElse = with(l2.copy(state = Identity.APPROVED, spec = l2.spec.copy(hair = "red")))
        assertEquals(local.identity, Identity.forReplace(local.identity, approvedElse))
        val chosenAgain = Identity.choose(local, 2, IdentityJobs.target(hid, 2, "c1", 1))!!
        val switched = with(Identity.version(chosenAgain.identity, 2)!!.copy(chosen = IdentityJobs.target(hid, 2, "c2", 1)))
        assertEquals("another choice at the same sheet round is not a continuation", chosenAgain.identity, Identity.forReplace(chosenAgain.identity, switched))
    }

    @Test fun cF05_theShownPointerFollowsTheSave_alsoBackToTheClassLook() {
        val st = approved(base())
        val m = IdentityAnchor.merge(IdentityAnchor.merge(null, entry(st)), entry(Identity.show(st, null)!!))
        assertNull(m.hero(st.identity.id)!!.identity.shown)
    }

    @Test fun rN1_aRestoredDraftThatWasApprovedSinceIsOnlyBroughtBack() {
        var two = v2Round1()
        val hid = two.identity.id
        val openV2 = two
        two = Identity.choose(two, 2, IdentityJobs.target(hid, 2, "c1", 1))!!
        two = Identity.approve(Identity.attach(two, 2, Identity.SHEET.map { pic(hid, 2, it, 1) }, sheet = true), 2, t0 + 9)!!
        val anchor = entry(two)
        assertTrue(Identity.stale(openV2, 2, anchor))
        assertFalse("another hero's anchor doesn't lock it", Identity.stale(openV2, 2, anchor.copy(identity = anchor.identity.copy(id = mint()))))
        assertFalse("an approved version is not a stale draft", Identity.stale(two, 2, anchor))
        assertFalse("v1 is not locked", Identity.stale(openV2, 1, anchor))
        val back = Identity.recover(openV2, anchor)!!
        assertFalse(Identity.stale(back, 2, anchor))
        assertEquals(Identity.version(two.identity, 2), Identity.version(back.identity, 2))
    }

    // ------------------------------------------------------------------ P5-04b entry conditions (DEFERRED "P5-04a")

    @Test fun p504bA_anOnlineReplaceReservesTheOnlineCopysHigherRounds() = runBlocking {
        val older = v2Round1()
        val hid = older.identity.id
        var later = Identity.nextRound(older, 2, IdentityJobs.MOCK_ROUTE)!!
        later = Identity.attach(later, 2, (1..4).map { pic(hid, 2, "c$it", 2) }, sheet = false)
        later = Identity.choose(later, 2, IdentityJobs.target(hid, 2, "c1", 2))!!
        val r = IdentityAnchor.reservedFrom(older.identity, later.identity, t0)!!
        assertEquals(2, r.rounds[2]); assertEquals(1, r.sheetRounds[2])
        assertNull("another hero's numbers are never taken", IdentityAnchor.reservedFrom(older.identity, later.identity.copy(id = mint()), t0))
        // The phone keeps its own copy (other words: not a continuation), but the online rounds are reserved ahead.
        val b = HeroBook(dir, clock = { t0 })
        b.replaceExact(older, "restore", imported = false)
        val remote = later.identity.copy(versions = later.identity.versions.map { if (it.v == 2) it.copy(description = "Other words on the writer phone.") else it })
        assertTrue(b.replaceFromCloud(older.copy(identity = remote)))
        assertEquals(older.identity.versions, b.state.value.identity.versions)
        val a = IdentityAnchor.read(dir)!!.hero(hid)!!
        assertEquals(2, a.rounds[2]); assertEquals(1, a.sheetRounds[2])
        assertEquals("the next round skips the online one", 3, Identity.version(Identity.nextRound(b.state.value, 2, IdentityJobs.MOCK_ROUTE, a)!!.identity, 2)!!.round)
    }

    @Test fun p504bD_anUnreadableAnchorIsSetAside_itsNumbersCarriedOver_andLogged() {
        val good = entry(approved(base()))
        val bad = """{"identity":{"id":"${mint()}","versions":[{"v":3,"createdAt":1,"state":"draft"}],"usedV":3},"rounds":{"3":2},"sheetRounds":{"2":1},"touchedAt":7}"""
        val text = IdentityAnchor.encode(IdentityAnchorFile(heroes = listOf(good), latest = good.identity.id)).replace("]," + "\"latest\"", ",$bad],\"latest\"")
        IdentityAnchor.file(dir).writeText(text)
        assertNull("a hero that isn't well formed makes the whole file unreadable", IdentityAnchor.read(dir))
        val notes = mutableListOf<String>()
        val third = entry(approved(base()))
        IdentityAnchor.keep(dir, third, now = t0 + 9) { notes += it }
        assertEquals(1, IdentityAnchor.setAside(dir).size)
        assertTrue(notes.single().contains("2 hero(es) carried over"))
        val back = IdentityAnchor.read(dir)!!
        assertEquals("the readable hero is kept whole", good, back.hero(good.identity.id))
        val kept = back.heroes.single { it.identity.id != good.identity.id && it.identity.id != third.identity.id }
        assertEquals(3, kept.identity.usedV); assertEquals(2, kept.rounds[3]); assertEquals(1, kept.sheetRounds[2])
        assertTrue("only numbers, never a draft", kept.identity.versions.isEmpty())
        assertNotNull(back.hero(third.identity.id))
        assertNull("not JSON: nothing to carry", IdentityAnchor.salvage("{ not json"))
        // Review B-L4: the same hero twice (one reason a file can't be read): both copies' numbers are kept.
        val twice = IdentityAnchor.encode(IdentityAnchorFile(heroes = listOf(good, good.copy(rounds = mapOf(1 to 3), sheetRounds = mapOf(1 to 2)))))
        assertNull(IdentityAnchor.decode(twice))
        val united = IdentityAnchor.salvage(twice)!!.heroes.single()
        assertEquals(3, united.rounds[1]); assertEquals(2, united.sheetRounds[1])
    }

    // ------------------------------------------------------------------ P5-04b: hero pack (route A)

    /** A PNG signature + IHDR of 64 x 96 (what [HeroPack.read] checks against the manifest), then filler. */
    private fun chunk(type: String, data: ByteArray): ByteArray {
        val t = type.toByteArray(Charsets.US_ASCII)
        val crc = java.util.zip.CRC32().apply { update(t); update(data) }.value
        return java.nio.ByteBuffer.allocate(12 + data.size).putInt(data.size).put(t).put(data).putInt(crc.toInt()).array()
    }
    private val pngSig = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
    /**
     * A real, whole PNG (RGBA 8-bit, a see-through border = a D318 cut-out; [alpha] false: opaque RGB); [filter] is every
     * row's filter byte, [cut] bytes are cut off the zlib data.
     */
    private fun realPng(w: Int = 64, h: Int = 96, seed: Int = 1, filter: Int = 0, cut: Int = 0, tail: ByteArray = ByteArray(0), alpha: Boolean = true): ByteArray {
        val raw = java.io.ByteArrayOutputStream()
        repeat(h) { y -> raw.write(filter); repeat(w) { x ->
            repeat(3) { c -> raw.write((x * seed + y + c) and 0xff) }
            if (alpha) raw.write(if (x < 4 || y < 4 || x >= w - 4 || y >= h - 4) 0 else 255)
        } }
        val z = java.io.ByteArrayOutputStream(); java.util.zip.DeflaterOutputStream(z).use { it.write(raw.toByteArray()) }
        val idat = z.toByteArray().let { it.copyOf(it.size - cut) }
        val ihdr = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(if (alpha) 6 else 2).put(0).put(0).put(0).array()
        return pngSig + chunk("IHDR", ihdr) + chunk("IDAT", idat) + chunk("IEND", ByteArray(0)) + tail
    }
    private fun pngBytes(seed: Int): ByteArray = realPng(seed = seed)

    private fun packZip(route: String = HeroPack.ROUTE, slots: List<String> = listOf("c1") + Identity.SHEET + "pieces",
        tamper: String? = null, extra: Pair<String, ByteArray>? = null, desc: String = words, w: Int = 64,
        swap: Pair<String, ByteArray>? = null): ByteArray {
        // [swap]: that slot gets these bytes, with a manifest whose length and SHA-256 MATCH them (closeout F04).
        val pics = slots.mapIndexed { i, s -> val b = if (swap?.first == s) swap.second else pngBytes(i + 3); HeroPack.Picture(s, "$s.png", HeroPack.sha256(b), b.size.toLong(), w, 96, "image/png") to b }
        val m = HeroPack.Manifest(HeroPack.FORMAT, HeroPack.KIND, route, desc, pics.map { it.first })
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("manifest.json")); z.write(Json.encodeToString(HeroPack.Manifest.serializer(), m).toByteArray())
            for ((p, b) in pics) { z.putNextEntry(java.util.zip.ZipEntry(p.file)); val w: ByteArray = if (p.slot == tamper) b.copyOf().also { c: ByteArray -> c[20] = 9.toByte() } else b; z.write(w) }
            extra?.let { (n, b) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b) }
        }
        return out.toByteArray()
    }

    @Test fun p504b_heroPackIsCheckedBeforeAnythingIsKept() {
        val p = HeroPack.read(packZip().inputStream())
        assertEquals(8, p.bytes.size)
        assertEquals(words, p.description)
        for ((why, zip) in listOf(
            "changed picture" to packZip(tamper = "front"),
            "other route" to packZip(route = "openai-direct"),
            "missing sheet slot" to packZip(slots = listOf("c1") + Identity.SHEET.drop(1)),
            "two looks" to packZip(slots = listOf("c1", "c2") + Identity.SHEET),
            "unknown slot" to packZip(slots = listOf("c1") + Identity.SHEET + "x"),
            "extra file" to packZip(extra = "notes.json" to "{}".toByteArray()),
            "path in a name" to packZip(extra = "../evil.png" to pngBytes(1)),
            "a real person's name" to packZip(desc = "A hero who looks like Elon Musk."),
            "not a zip" to "hello".toByteArray(),
            "size that isn't the picture's" to packZip(w = 65),
        )) assertTrue("accepted $why", runCatching { HeroPack.read(zip.inputStream()) }.isFailure)
        // Review A-F3/B-M4: a pack made by scripts/hero-pack.py (synthetic pictures, made-up words) is read by the app.
        val fx = listOf(File("../test-fixtures/p5-04b/synthetic-pack.zip"), File("test-fixtures/p5-04b/synthetic-pack.zip")).first { it.exists() }
        val built = HeroPack.read(fx.inputStream())
        assertEquals((listOf("c1", "pieces") + Identity.SHEET).sorted(), built.manifest.pictures.map { it.slot }.sorted())
        assertEquals(48 to 64, built.picture("card").let { it.width to it.height })
        // keep(): content-addressed, idempotent, read back.
        val b = pngBytes(5)
        val f = HeroPack.keep(dir, b)
        assertEquals(HeroPack.sha256(b), f.name)
        assertEquals(f, HeroPack.keep(dir, b))
        assertTrue(runCatching { HeroPack.file(dir, "../x") }.isFailure)
    }

    private fun packPic(hid: String, v: Int, slot: String, round: Int) = IdentityPicture(slot, round, IdentityJobs.target(hid, v, slot, round), 1, "%064x".format(slot.hashCode().toLong() and 0xffffff))

    @Test fun p504b_aPackMakesAChosenVersionThatStillNeedsTheOwnersYes_andIsNeverPlannedOrRedone() {
        val st0 = approved(base())
        val st = Identity.fromPack(st0, t0 + 5, ::mint, null, words, ::packPic)!!
        assertEquals("only the identity changes", st0.copy(identity = st.identity), st)
        val ver = Identity.open(st.identity)!!
        assertEquals(2, ver.v); assertEquals(Identity.CHOSEN, ver.state); assertEquals(Identity.PACK_ROUTE, ver.route)
        assertEquals(ver.candidates.single().assetId, ver.chosen)
        assertTrue(Identity.sheetComplete(ver))
        assertTrue("nothing is planned on the phone's queue", IdentityJobs.candidates(st.identity.id, ver).isEmpty() && IdentityJobs.sheet(st.identity.id, ver).isEmpty())
        assertNull("its sheet is never re-asked", Identity.nextSheetRound(st, ver.v))
        assertNull("one draft at a time", Identity.fromPack(st, t0 + 6, ::mint, null, words, ::packPic))
        val ok = Identity.approve(st, ver.v, t0 + 7)!!
        assertEquals(ver.v, ok.identity.shown)
        // A restore lost it: the same pack again skips every reserved number (never a reused key), and pays nothing.
        val a = entry(st)
        val again = Identity.open(Identity.fromPack(st0, t0 + 8, ::mint, a, words, ::packPic)!!.identity)!!
        assertEquals("version 2 was used before the restore: the next one is 3", 3, again.v)
        assertTrue(again.candidates.single().assetId != ver.candidates.single().assetId)
        // A brand-new save gets its id now, like the first draft.
        val fresh = Identity.fromPack(base(), t0, ::mint, null, words, ::packPic)!!
        assertTrue(Identity.ID.matches(fresh.identity.id))
        assertNull("words that fail the local check", Identity.fromPack(base(), t0, ::mint, null, "", ::packPic))
    }

    // ------------------------------------------------------------------ P5-04b external review closeout (F01, F02, F04)

    /** A hero with v1 approved, v2 reserved (rounds 2, sheet round 1) in an anchor that can't be read whole. */
    private fun damagedAnchor(): Pair<RpgState, String> {
        val st = approved(base())
        val h = entry(st).let { it.copy(identity = it.identity.copy(usedV = 2), rounds = it.rounds + (2 to 2), sheetRounds = mapOf(2 to 1)) }
        val bad = """{"identity":{"id":"${mint()}","versions":[{"v":3,"createdAt":1,"state":"draft"}],"usedV":3},"touchedAt":7}"""
        val text = IdentityAnchor.encode(IdentityAnchorFile(heroes = listOf(h), latest = h.identity.id)).replace("]," + "\"latest\"", ",$bad],\"latest\"")
        IdentityAnchor.file(dir).writeText(text)
        assertNull(IdentityAnchor.read(dir))
        return st to text
    }

    @Test fun p504bF01_aDamagedAnchorIsSalvagedBeforeAnyNumberIsHandedOut() {
        val (st, _) = damagedAnchor()
        val a = IdentityAnchor.current(dir)!!.hero(st.identity.id)!!
        assertEquals("the reservation is read from the damaged file", 2, a.identity.usedV)
        assertEquals(2, a.rounds[2])
        val next = Identity.open(Identity.startDraft(st, t0 + 1, ::mint, a).identity)!!
        assertEquals("version 2 was reserved: never handed out again", 3, next.v)
        val pack = Identity.open(Identity.fromPack(st, t0 + 1, ::mint, a, words, ::packPic)!!.identity)!!
        assertEquals(3, pack.v)
        assertNotNull("Bring back still finds the approved hero", IdentityAnchor.current(dir)!!.lastApproved())
    }

    @Test fun p504bF01_settingADamagedAnchorAsideIsCrashSafe() {
        val (st, text) = damagedAnchor()
        val hid = st.identity.id
        // A crash right after the copy: the damaged file is still there, its copy too; nothing reserved is lost.
        IdentityAnchor.failAfterAsideForTest = true
        try { IdentityAnchor.keep(dir, entry(approved(base())), now = t0 + 2); error("should stop") } catch (e: java.io.IOException) { }
        assertEquals(text, IdentityAnchor.file(dir).readText())
        assertEquals(text, IdentityAnchor.setAside(dir).single().readText())
        assertEquals(2, IdentityAnchor.current(dir)!!.hero(hid)!!.identity.usedV)
        // The next write finishes it: the same copy is not made twice, the rebuilt anchor carries the numbers.
        val other = entry(approved(base()))
        IdentityAnchor.keep(dir, other, now = t0 + 3)
        assertEquals(1, IdentityAnchor.setAside(dir).size)
        val back = IdentityAnchor.read(dir)!!
        assertEquals(2, back.hero(hid)!!.identity.usedV); assertEquals(2, back.hero(hid)!!.rounds[2]); assertEquals(1, back.hero(hid)!!.sheetRounds[2])
        assertNotNull(back.hero(other.identity.id))
        // Only the set-aside copy left (an older build moved the file away and stopped): still read before any number.
        IdentityAnchor.file(dir).delete()
        assertEquals(2, IdentityAnchor.current(dir)!!.hero(hid)!!.identity.usedV)
        IdentityAnchor.keep(dir, entry(st), now = t0 + 4)
        assertEquals("rebuilt from the copy", 2, IdentityAnchor.read(dir)!!.hero(hid)!!.identity.usedV)
        assertEquals("the save's shown pointer wins over a salvaged copy's", st.identity.shown, IdentityAnchor.read(dir)!!.hero(hid)!!.identity.shown)
    }

    @Test fun p504bF02_anImportReservesItsNumbersFirst_soAStoppedImportNeverBlocksTheNextOne() {
        // An existing hero: the probe's numbers are reserved before any picture is registered.
        val st0 = approved(base())
        val probe = Identity.fromPack(st0, t0 + 5, ::mint, null, words, ::packPic)!!
        IdentityAnchor.keep(dir, IdentityAnchor.entry(probe.identity, emptyList(), t0 + 5)!!, t0 + 5)
        // The import stopped there (app killed, restore, full disk). The save never changed; the next import:
        val a = IdentityAnchor.current(dir)!!.hero(st0.identity.id)
        val next = Identity.open(Identity.fromPack(st0, t0 + 6, ::mint, a, words, ::packPic)!!.identity)!!
        val first = Identity.open(probe.identity)!!
        assertEquals(first.v + 1, next.v)
        val ids = { v: IdentityVersion -> (v.candidates + v.sheet).map { it.assetId }.toSet() }
        assertTrue("fresh picture ids: never the stopped import's rows (no conflict)", ids(first).intersect(ids(next)).isEmpty())
        // A new hero: the reserved id never makes "Bring back your hero first" block the next import.
        val fresh = Identity.fromPack(base(), t0 + 7, ::mint, null, words, ::packPic)!!
        IdentityAnchor.keep(dir, IdentityAnchor.entry(fresh.identity, emptyList(), t0 + 7)!!, t0 + 7)
        assertTrue(IdentityAnchor.current(dir)!!.hero(fresh.identity.id)!!.identity.versions.isEmpty())
        assertEquals("only an approved hero is offered back", st0.identity.id, IdentityAnchor.current(dir)!!.lastApproved()?.identity?.id)
    }

    @Test fun p504bF04_aPictureMustDecodeWhole_evenWhenItsChecksumMatches() {
        assertNull(HeroPack.decodeProblem(realPng(), "image/png"))
        // A real encoder's PNGs pass too (the pack builder's fixture, made with PIL).
        java.util.zip.ZipFile(File("../test-fixtures/p5-04b/synthetic-pack.zip").takeIf { it.isFile } ?: File("test-fixtures/p5-04b/synthetic-pack.zip")).use { z ->
            for (e in z.entries().toList().filter { it.name.endsWith(".png") }) assertNull(e.name, HeroPack.decodeProblem(z.getInputStream(e).readBytes(), "image/png"))
        }
        val brokenCrc = realPng().also { it[60] = (it[60] + 1).toByte() }
        val cases = listOf(
            "IDAT byte changed (CRC wrong)" to brokenCrc,
            "zlib data cut off (CRC right)" to realPng(cut = 40),
            "unknown row filter" to realPng(filter = 7),
            "data after IEND" to realPng(tail = byteArrayOf(1, 2, 3)),
            "cut in the middle" to realPng().let { it.copyOf(it.size - 20) },
            "more rows than the header" to realPng(h = 96).let { p -> val q = realPng(h = 97); p.copyOfRange(0, 33) + q.copyOfRange(33, q.size) },
        )
        for ((why, b) in cases) {
            assertNotNull(why, HeroPack.decodeProblem(b, "image/png"))
            try { HeroPack.read(packZip(swap = "front" to b).inputStream()); error("accepted: $why") }
            catch (e: java.io.IOException) { assertTrue(why + ": " + e.message, e.message!!.contains("front")) }
        }
        // The phone's real decode refuses too (the hook answers false): nothing is kept.
        try { HeroPack.read(packZip().inputStream()) { _, p -> p.slot != "side" }; error("accepted an undecodable side") }
        catch (e: java.io.IOException) { assertTrue(e.message!!.contains("side")) }
        // D318: a character picture without transparency (a box) is refused; the portrait may stay opaque.
        assertNull(HeroPack.decodeProblem(realPng(alpha = false), "image/png"))
        try { HeroPack.read(packZip(swap = "scene" to realPng(alpha = false)).inputStream()); error("accepted a boxed scene figure") }
        catch (e: java.io.IOException) { assertTrue(e.message!!, e.message!!.contains("isn't cut out") && e.message!!.contains("scene")) }
        assertEquals(8, HeroPack.read(packZip(swap = "portrait" to realPng(alpha = false)).inputStream()).bytes.size)
        assertTrue(HeroPack.hasAlpha(realPng())); assertFalse(HeroPack.hasAlpha(realPng(alpha = false)))
        // WebP: the container must be whole.
        fun webp(chunkLen: Int, body: Int): ByteArray {
            val inner = "WEBP".toByteArray() + "VP8L".toByteArray() + java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(chunkLen).array() + ByteArray(body)
            return "RIFF".toByteArray() + java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(inner.size).array() + inner
        }
        assertNull(HeroPack.decodeProblem(webp(10, 10), "image/webp"))
        assertNotNull(HeroPack.decodeProblem(webp(30, 10), "image/webp"))
        assertNotNull(HeroPack.decodeProblem(webp(10, 10).let { it.copyOf(it.size - 2) }, "image/webp"))
        // Review N2/N5: a pack holds PNG pictures only (a WebP's image data can't be checked whole here).
        val m = HeroPack.Manifest(HeroPack.FORMAT, HeroPack.KIND, HeroPack.ROUTE, words,
            (listOf("c1") + Identity.SHEET).map { HeroPack.Picture(it, "$it.webp", "0".repeat(64), 10, 64, 96, "image/webp") })
        assertNotNull(HeroPack.problem(m))
    }
}

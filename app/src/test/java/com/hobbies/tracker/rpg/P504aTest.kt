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
        assertNull(Identity.anchored(c.identity))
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
        assertEquals(st.identity, RewardRound.mergeRemote(st, remoteWithout).identity)
        val other = st.copy(identity = HeroIdentity(mint()))
        assertEquals("the phone is the only writer", st.identity, RewardRound.mergeRemote(st, other).identity)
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
        assertEquals(20, ok.data.version)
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
        val a = IdentityAnchorFile(identity = Identity.anchored(st.identity)!!, pictures = listOf(AnchorPicture("hero.x", 1, "hero", "%064x".format(1), 10, "image/png", 64, 64, "gen:x", listOf("e"))))
        IdentityAnchor.write(dir, a)
        val back = IdentityAnchor.read(dir)!!
        assertEquals(a, back)
        val older = base() // a save from before the hero
        val brought = Identity.bringBack(older, back.identity)!!
        assertEquals(st.identity.id, brought.identity.id)
        assertEquals(st.identity.versions, brought.identity.versions)
        assertEquals(older, brought.copy(identity = HeroIdentity()))
        assertNull("never over a save that has its own identity", Identity.bringBack(Identity.startDraft(older, t0, ::mint), back.identity))
        IdentityAnchor.file(dir).writeText("{ not json")
        assertNull("a damaged anchor is ignored", IdentityAnchor.read(dir))
    }

    @Test fun anchorKeepsOnlyApprovedVersions() {
        var st = approved(base())
        st = Identity.startDraft(st, t0 + 1, ::mint)
        val a = Identity.anchored(st.identity)!!
        assertEquals(listOf(1), a.versions.map { it.v })
        assertNull(Identity.anchored(Identity.startDraft(base(), t0, ::mint).identity))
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
        val a1 = IdentityAnchorFile(identity = Identity.anchored(st.identity)!!, pictures = listOf(AnchorPicture("hero.a", 1, "hero", "%064x".format(1), 10, "image/png", 64, 64, "gen:a", listOf("e"))))
        st = Identity.startDraft(st, t0 + 1, ::mint)
        st = Identity.edit(st, 2, words, "", "")!!
        st = Identity.nextRound(st, 2, IdentityJobs.MOCK_ROUTE)!!
        val hid = st.identity.id
        st = Identity.attach(st, 2, listOf(pic(hid, 2, "c1", 1)), sheet = false)
        st = Identity.choose(st, 2, IdentityJobs.target(hid, 2, "c1", 1))!!
        st = Identity.approve(Identity.attach(st, 2, Identity.SHEET.map { pic(hid, 2, it, 1) }, sheet = true), 2, t0 + 2)!!
        val a12 = IdentityAnchorFile(identity = Identity.anchored(st.identity)!!, pictures = a1.pictures + AnchorPicture("hero.b", 1, "hero", "%064x".format(2), 10, "image/png", 64, 64, "gen:b", listOf("e")))
        // A restore back to the v1-only save: the anchor keeps v2 and its pictures.
        val m = IdentityAnchor.merge(a12, a1)
        assertEquals(listOf(1, 2), m.identity.versions.map { it.v })
        assertEquals(2, m.pictures.size)
        assertEquals(1, m.identity.shown)
        IdentityAnchor.write(dir, m)
        assertEquals(m, IdentityAnchor.read(dir))
        val other = IdentityAnchorFile(identity = Identity.anchored(approved(base()).identity)!!)
        assertEquals("a new hero (owner's Make a new hero) replaces", other, IdentityAnchor.merge(m, other))
    }

    @Test fun bF2_afterBringBackAVersionNumberIsNeverUsedTwice() {
        var st = approved(base())
        st = Identity.cancel(Identity.startDraft(st, t0 + 1, ::mint), 2)!!
        val anchor = Identity.anchored(st.identity)!!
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
        val anchor = Identity.anchored(st.identity)!!
        assertEquals(2, anchor.usedV)
        // The older save (only v1) comes back: without the anchor it would pick v2 again.
        assertEquals(2, Identity.open(Identity.startDraft(v1, t0 + 2, ::mint).identity)!!.v)
        assertEquals("the anchor of the same hero lifts the number", 3, Identity.open(Identity.startDraft(v1, t0 + 2, ::mint, anchor).identity)!!.v)
        val otherAnchor = anchor.copy(id = mint(), usedV = 9)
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
}

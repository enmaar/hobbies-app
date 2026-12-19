package com.hobbies.tracker.generation

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.MediaCard
import com.hobbies.tracker.rpg.MediaCards
import com.hobbies.tracker.rpg.MediaLists
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.RpgStore.IdentityResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files as NioFiles

/**
 * Media cards C2 (design §8.5, D657): the list pass's pure parts and its sink against the real text queue and the in-app
 * mock gateway. Made-up titles only. The pass ([MediaListJobs.run]) runs against fake app ports (state, titles, restore,
 * the guarded install); the device run is the MEDIA-C smoke section.
 */
class MediaListJobsTest {
    private val gw = MockGenGateway(MockGenGateway.Persist.Memory())
    private var n = 0
    private var clock = 1_000L
    private val histA = GenKeys.historyId(1_700_000_000_000L, -42L)
    private val histB = GenKeys.historyId(1_700_000_500_000L, -43L)
    private var hist: String? = histA
    private var q = TextQueue(TextStore.Memory(), gw, "com.hobbies.tracker.test", { hist }, { 0L }, { clock }, { "job_" + "%032x".format(++n) })
    private val dir: File = NioFiles.createTempDirectory("media-lists").toFile()
    private val files = MediaListJobs.Files(dir)
    private val sink = MediaListJobs.sink(files)

    @Test fun entitlementsAreOpaqueStableAndBound() {
        val a = MediaListJobs.listEnt(7L, 1L)
        assertEquals(a, MediaListJobs.listEnt(7L, 1L))
        assertNotEquals(a, MediaListJobs.listEnt(8L, 1L))   // another hero
        assertNotEquals(a, MediaListJobs.listEnt(7L, 2L))   // another title
        assertTrue(TextWire.ENTITLEMENT.matches(a)); assertTrue(a.startsWith("ml:"))
        val c = MediaListJobs.checkEnt(a, "0".repeat(64))
        assertTrue(TextWire.ENTITLEMENT.matches(c)); assertTrue(c.startsWith("mc:"))
        assertNotEquals(c, MediaListJobs.checkEnt(a, "1".repeat(64)))   // a new draft is a new check
        assertFalse(MediaListJobs.fileKey(a).contains(':'))
        assertTrue(MediaListJobs.markerName(a).endsWith(".refused"))
        assertFalse(MediaListJobs.dead(null))
    }

    @Test fun aListAndItsCheckAreKeptThenSettleIntoCards() = runBlocking {
        val ent = MediaListJobs.listEnt(7L, 1L)
        val fields = MediaLists.briefFields("MCC Lantern Road", MediaType.GAME)!!
        val l = (q.plan(TextRequest(MediaListJobs.LIST, ent, fields, MediaListJobs.LIST_ROUTE)) as TextQueue.Planned.Added).job
        assertEquals(1, q.runOnce(sink).ready)
        val list = q.job(l.jobId)!!
        assertEquals(TextState.READY, list.state)
        val draftText = files.read(files.kept(ent, TextWire.target(list.brief)), list.sha256)
        assertNotNull("the draft is kept, checked by its checksum", draftText)
        val draft = (MediaLists.parseList(draftText!!) as MediaLists.Parsed.Ok).value
        // The check names the list's canonical try-1 key and checksum (PR 226 closeout).
        val cf = MediaListJobs.checkFields(list)!!
        assertEquals(TextWire.draftRef(list.logicalKey), cf["draftKey"]); assertEquals(list.sha256, cf["draftSha"])
        assertEquals(fields["title"], cf["title"]); assertEquals(fields["media"], cf["media"])
        val cEnt = MediaListJobs.checkEnt(ent, list.sha256!!)
        val c = (q.plan(TextRequest(MediaListJobs.CHECK, cEnt, cf, MediaListJobs.CHECK_ROUTE)) as TextQueue.Planned.Added).job
        assertEquals(1, q.runOnce(sink).ready)
        val check = q.job(c.jobId)!!
        val checkText = files.read(files.kept(cEnt, TextWire.target(check.brief)), check.sha256)!!
        val verdicts = (MediaLists.parseCheck(checkText, draft) as MediaLists.Parsed.Ok).value
        val cards = MediaLists.cards(MediaLists.settle(draft, verdicts))
        assertEquals(draft.size, cards.size)
        assertTrue(cards.all { it.why.isNotEmpty() })
        // Paid twice: two sends for two questions, nothing more on later passes.
        q.runOnce(sink); q.runOnce(sink)
        assertEquals(2, gw.state.sends)
        // M4: a lost draft comes back free, the same text.
        files.forget(listOf(ent))
        assertNull(files.read(files.kept(ent, TextWire.target(list.brief)), list.sha256))
        assertTrue(q.redeliver(l.jobId) is TextQueue.Planned.Existing)
        q.runOnce(sink)
        assertEquals(draftText, files.read(files.kept(ent, TextWire.target(list.brief)), list.sha256))
        assertEquals(2, gw.state.sends)
    }

    @Test fun aBadListEndsWithARefusalMarker_andNothingIsWrittenOnceTheSaveChanged() = runBlocking {
        val ent = MediaListJobs.listEnt(7L, 3L)
        val j = (q.plan(TextRequest(MediaListJobs.LIST, ent, MediaLists.briefFields("MCC Bad Answer", MediaType.MANGA)!!, MediaListJobs.LIST_ROUTE)) as TextQueue.Planned.Added).job
        // M2: a malformed list is "saved" as a refusal (the job ends), never offered forever.
        assertTrue(sink.save(j, "{\"v\":1,\"entries\":[]}", { true }))
        assertTrue(files.refused(ent))
        assertFalse(files.kept(ent, TextWire.target(j.brief)).exists())
        // A restore landed: nothing is written.
        val other = MediaListJobs.listEnt(7L, 4L)
        val j2 = (q.plan(TextRequest(MediaListJobs.LIST, other, MediaLists.briefFields("MCC Other", MediaType.ANIME)!!, MediaListJobs.LIST_ROUTE)) as TextQueue.Planned.Added).job
        assertFalse(sink.save(j2, gw.mockCardList(j2.brief), { false }))
        assertFalse(files.refused(other)); assertEquals(1, dir.listFiles()!!.size)
    }

    @Test fun filesAreCheckedByChecksum_andCleanedUpByEntitlement() {
        val a = MediaListJobs.listEnt(1L, 1L); val b = MediaListJobs.listEnt(1L, 2L)
        val fa = files.kept(a, "b.x"); val fb = files.kept(b, "b.y")
        assertTrue(files.write(fa, "alpha")); assertTrue(files.write(fb, "beta"))
        assertEquals("alpha", files.read(fa, HttpGenGateway.sha256Hex("alpha".toByteArray())))
        // A damaged (or wrong) file is deleted, never used.
        assertNull(files.read(fa, HttpGenGateway.sha256Hex("other".toByteArray())))
        assertFalse(fa.exists())
        files.refuse(a, "list refused")
        assertTrue(files.refused(a))
        files.cleanUp(setOf(b))
        assertFalse(files.refused(a)); assertTrue(fb.exists())
        files.forget(listOf(b))
        assertFalse(fb.exists())
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    // ------------------------------------------------------------------ the pass (review C2: executed evidence)

    private val t0 = System.currentTimeMillis() - 3_600_000L

    private inner class App(var st: RpgState, var items: List<Item>) : MediaListJobs.Ports {
        var restored = false
        var installs = 0
        override fun state() = st
        override suspend fun items() = items
        override fun still() = !restored
        override fun history() = hist
        override suspend fun install(item: Long, cards: List<MediaCard>, ours: (RpgState) -> Boolean): IdentityResult {
            if (restored) return IdentityResult.BLOCKED
            if (!ours(st)) return IdentityResult.REFUSED
            installs++
            st = MediaCards.installNew(st, item, cards, System.currentTimeMillis()) ?: return IdentityResult.REFUSED
            return IdentityResult.SAVED
        }
    }

    private fun hero(seed: Long = 4242L): RpgState {
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000_000, seed = seed, gold = 100)
        st = Ledger.ensure(st, t0 - 6_000_000, "update")
        return Cards.activate(st, t0 - 3_000_000)
    }

    private fun manga(id: Long, title: String = "MCC Tale $id", type: MediaType = MediaType.MANGA) =
        Item(id = id, title = title, type = type, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 1, totalChapters = 100, startedAt = t0)

    private fun pass(a: App, runs: Int = 3) = runBlocking { MediaListJobs.run(q, files, a, runs) }
    /** The queue file is lost or trimmed (a cache): a new queue over an empty store, same mock gateway and journal. */
    private fun loseQueue() { q = TextQueue(TextStore.Memory(), gw, "com.hobbies.tracker.test", { hist }, { 0L }, { clock }, { "job_" + "%032x".format(++n) }) }

    @Test fun thePassAsksOneNewListAtATime_freezesIt_andNeverAsksAgain() {
        val a = App(hero(), listOf(manga(1), manga(2)))
        val p1 = pass(a)
        assertEquals(1, p1.asked); assertEquals(1, p1.checks); assertEquals(1, p1.installed)
        assertEquals(setOf(1L), a.st.cards.media.sets.keys)
        assertTrue(a.st.cards.media.sets.getValue(1).cards.all { it.why.isNotEmpty() })
        assertNull(MediaCards.problem(a.st))
        assertEquals(2, gw.state.sends)
        assertTrue("files deleted after the save", dir.listFiles().orEmpty().isEmpty())
        val p2 = pass(a)
        assertEquals(1, p2.asked); assertEquals(1, p2.installed); assertEquals(setOf(1L, 2L), a.st.cards.media.sets.keys)
        val p3 = pass(a)
        assertEquals(MediaListJobs.Pass(), p3)
        assertEquals(4, gw.state.sends)
    }

    @Test fun aCancelledListIsNeverAskedAgainByItself() = runBlocking {
        val a = App(hero(), listOf(manga(1)))
        val ent = MediaListJobs.listEnt(4242L, 1L)
        val j = (q.plan(TextRequest(MediaListJobs.LIST, ent, MediaLists.briefFields("MCC Tale 1", MediaType.MANGA)!!, MediaListJobs.LIST_ROUTE)) as TextQueue.Planned.Added).job
        q.cancel(j.jobId)
        assertTrue(MediaListJobs.dead(q.job(j.jobId)))
        val p = pass(a); pass(a)
        assertEquals(0, p.asked); assertEquals(0, gw.state.sends); assertTrue(a.st.cards.media.sets.isEmpty())
        assertEquals(1, q.jobs().size)
    }

    @Test fun aRestoreStopsThePass_andABlockedInstallKeepsTheFilesForTheNextPass() {
        val a = App(hero(), listOf(manga(1)))
        a.restored = true
        assertEquals(MediaListJobs.Pass(), pass(a))
        assertEquals(0, gw.state.sends); assertTrue(runBlocking { q.jobs() }.isEmpty())
        // The restore lands between the answers and the freeze: nothing is saved, nothing is lost or bought again.
        a.restored = false
        val blocking = object : MediaListJobs.Ports by a {
            override suspend fun install(item: Long, cards: List<MediaCard>, ours: (RpgState) -> Boolean) = IdentityResult.BLOCKED
        }
        val p = runBlocking { MediaListJobs.run(q, files, blocking) }
        assertEquals(0, p.installed); assertEquals(2, gw.state.sends)
        assertEquals(2, dir.listFiles()!!.count { it.name.endsWith(".json") })
        val p2 = pass(a)
        assertEquals(0, p2.asked); assertEquals(1, p2.installed); assertEquals(2, gw.state.sends)
    }

    @Test fun afterAnOlderRestoreTheSameListComesBackFree() {
        val a = App(hero(), listOf(manga(1)))
        pass(a)
        val before = a.st.cards.media.sets.getValue(1).cards
        a.st = MediaCards.wipe(a.st, System.currentTimeMillis(), setOf(1L))   // as an older restore without the list
        assertTrue(a.st.cards.media.sets.isEmpty())
        val p = pass(a)
        assertEquals(0, p.asked); assertEquals(0, p.checks); assertTrue(p.redelivered >= 2); assertEquals(1, p.installed)
        assertEquals(before, a.st.cards.media.sets.getValue(1).cards)
        assertEquals(2, gw.state.sends)
    }

    @Test fun anotherHero_aChangedTitle_anInactiveBook_andAnUnaskableTitleEndCleanly() {
        // Not active: nothing is asked.
        val idle = App(RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000_000, seed = 1L), listOf(manga(1)))
        assertEquals(MediaListJobs.Pass(), pass(idle)); assertEquals(0, gw.state.sends)
        // A title whose name has nothing left to send is marked once, never asked.
        val blank = App(hero(), listOf(manga(5, title = "\u200B\u0007")))
        assertEquals(1, pass(blank).refused); assertTrue(files.refused(MediaListJobs.listEnt(4242L, 5L)))
        assertEquals(0, pass(blank).refused); assertEquals(0, gw.state.sends)
        // The title became another media type before the freeze: it ends (marker), nothing is installed.
        val a = App(hero(), listOf(manga(1)))
        val switching = object : MediaListJobs.Ports by a {
            var n = 0
            override suspend fun items() = if (++n == 1) a.items else listOf(manga(1, type = MediaType.ANIME))
        }
        val p = runBlocking { MediaListJobs.run(q, files, switching) }
        assertEquals(0, p.installed); assertEquals(1, p.refused); assertTrue(a.st.cards.media.sets.isEmpty())
        // Another hero (another seed) is refused under the store's lock: its own list is asked for its own entitlement.
        val other = App(hero(seed = 99L), listOf(manga(1)))
        val wrong = object : MediaListJobs.Ports by other {
            override suspend fun install(item: Long, cards: List<MediaCard>, ours: (RpgState) -> Boolean) =
                if (ours(hero(seed = 4242L))) IdentityResult.SAVED else IdentityResult.REFUSED
        }
        assertEquals(1, runBlocking { MediaListJobs.run(q, files, wrong) }.refused)
        assertTrue(files.refused(MediaListJobs.listEnt(99L, 1L)))
    }

    @Test fun aPaidAnswerWithStrayFormatCharactersIsTidied_notThrownAway() {
        val ok = """{"v":1,"entries":[{"name":"Mcc A\u200D","role":" a role ","scene":"a\u2028scene","tier":"RARE","at":40.0,"why":"a reason\u00A0","sources":[]}]}"""
        val e = (MediaLists.parseList(ok) as MediaLists.Parsed.Ok).value.single()
        assertEquals("Mcc A", e.name); assertEquals("a role", e.role); assertEquals("a scene", e.scene); assertEquals(40, e.at); assertEquals("a reason", e.why)
        assertTrue(MediaLists.parseList(ok.replace("40.0", "40.5")) is MediaLists.Parsed.Bad)
        assertTrue(MediaLists.parseList(ok.replace("a reason", "a\u0007reason")) is MediaLists.Parsed.Bad)   // control characters: refused, as the recipe
    }

    // ------------------------------------------------------------------ ChatGPT closeout F01–F06

    private fun listReq(ent: String, title: String = "MCC Tale 1") = TextRequest(MediaListJobs.LIST, ent, MediaLists.briefFields(title, MediaType.MANGA)!!, MediaListJobs.LIST_ROUTE)
    private fun others(sink: TextSink = TextSink { _, _, _ -> true }) = runBlocking { q.runOnce(sink) }   // a pass of another consumer / save

    @Test fun f01_aPendingListComesBackAfterAtoBtoA_sameJobSameKey_noNewPurchase() = runBlocking {
        val a = App(hero(), listOf(manga(1)))
        val j = (q.plan(listReq(MediaListJobs.listEnt(4242L, 1L))) as TextQueue.Planned.Added).job
        hist = histB; others()
        assertEquals(TextState.STALE, q.job(j.jobId)!!.state)
        hist = histA
        val p = pass(a)
        assertEquals(0, p.asked); assertEquals(1, p.installed)
        val back = q.jobs().filter { it.kind == MediaListJobs.LIST }
        assertEquals(listOf(j.jobId), back.map { it.jobId }); assertEquals(j.logicalKey, back.single().logicalKey); assertEquals(1, back.single().ordinal)
        assertEquals(2, gw.state.sends)
    }

    @Test fun f01_aReceivedListAndAPendingCheckComeBackAfterAtoBtoA_withoutBeingBoughtAgain() = runBlocking {
        val a = App(hero(), listOf(manga(1)))
        val ent = MediaListJobs.listEnt(4242L, 1L)
        val j = (q.plan(listReq(ent)) as TextQueue.Planned.Added).job
        others(TextSink { _, _, _ -> false })   // delivered, not saved: RECEIVED with its text
        assertEquals(TextState.RECEIVED, q.job(j.jobId)!!.state)
        hist = histB; others(); hist = histA
        assertEquals(TextState.STALE, q.job(j.jobId)!!.state)
        assertEquals(1, pass(a).installed)
        assertEquals(2, gw.state.sends)   // the list once, its check once
        // A pending check survives A→B→A too.
        val b = App(hero(), listOf(manga(2)))
        val ent2 = MediaListJobs.listEnt(4242L, 2L)
        val l2 = (q.plan(listReq(ent2, "MCC Tale 2")) as TextQueue.Planned.Added).job
        q.runOnce(MediaListJobs.sink(files)) { it.jobId == l2.jobId }
        val done = q.job(l2.jobId)!!
        val c2 = (q.plan(TextRequest(MediaListJobs.CHECK, MediaListJobs.checkEnt(ent2, done.sha256!!), MediaListJobs.checkFields(done)!!, MediaListJobs.CHECK_ROUTE)) as TextQueue.Planned.Added).job
        hist = histB; others(); hist = histA
        assertEquals(TextState.STALE, q.job(c2.jobId)!!.state)
        val p = pass(b)
        assertEquals(0, p.asked); assertEquals(0, p.checks); assertEquals(1, p.installed)
        assertEquals(c2.logicalKey, q.job(c2.jobId)!!.logicalKey)
        assertEquals(4, gw.state.sends)
    }

    @Test fun f02_thePassSendsOnlyItsOwnJobs_notAFinishedTitleOrAnotherHooks() = runBlocking {
        val hook = (q.plan(listReq("ml:" + "b".repeat(32), "MCC Hook")) as TextQueue.Planned.Added).job
        val gone = (q.plan(listReq(MediaListJobs.listEnt(4242L, 9L), "MCC Gone")) as TextQueue.Planned.Added).job   // title 9 finished/deleted
        val a = App(hero(), listOf(manga(1)))
        assertEquals(1, pass(a).installed)
        assertEquals(TextState.PLANNED, q.job(hook.jobId)!!.state); assertEquals(TextState.PLANNED, q.job(gone.jobId)!!.state)
        assertEquals(2, gw.state.sends)
    }

    @Test fun f03_oneStrictSourceRule_forReadingSavingAndShowing() {
        val ok = "https://wiki.example.org/mcc/page?x=1"
        assertTrue(MediaCards.sourceOk(ok)); assertEquals("wiki.example.org", MediaCards.sourceHost(ok))
        for (bad in listOf("https://", "https:///x", "https://.org/x", "https://user@example.org/x", "https://u:p@example.org", "https://example.org:8080/x",
                "http://example.org", "https://exa mple.org", "https://-x.org", "https://example.org/" + "a".repeat(190), "https://example.org/\u00e9"))
            assertFalse(bad, MediaCards.sourceOk(bad))
        // An invalid AI link is dropped and can't justify a one-tier change.
        val list = (MediaLists.parseList("""{"v":1,"entries":[{"name":"Mcc A","role":"r","scene":"s","tier":"RARE","at":10,"why":"w","sources":[]}]}""") as MediaLists.Parsed.Ok).value
        val check = (MediaLists.parseCheck("""{"v":1,"verdicts":[{"name":"Mcc A","tier":"EPIC","agree":false,"why":"w","sources":["https://user@evil.example/x"]}]}""", list) as MediaLists.Parsed.Ok).value
        assertTrue(check.single().src.isEmpty())
        assertEquals(com.hobbies.tracker.rpg.Rarity.RARE, MediaLists.settle(list, check).single().tier)
        // A saved (backup) card with an invalid link is refused.
        val cards = MediaLists.cards(MediaLists.settle(list, check)).map { it.copy(src = listOf("https://user@evil.example/x")) }
        assertNull(MediaCards.install(hero(), 1, cards, System.currentTimeMillis()))
    }

    @Test fun f04_rawControlCharactersRefuseBeforeTidying() {
        for (esc in listOf("\\n", "\\r", "\\t", "\\u0007")) {
            val text = """{"v":1,"entries":[{"name":"Mcc${esc}A","role":"r","scene":"s","tier":"RARE","at":10,"why":"w","sources":[]}]}"""
            assertTrue(esc, MediaLists.parseList(text) is MediaLists.Parsed.Bad)
        }
        val tidy = """{"v":1,"entries":[{"name":" Mcc\u200DA ","role":"r","scene":"a\u2028b","tier":"RARE","at":10,"why":"w\u00A0","sources":[]}]}"""
        val e = (MediaLists.parseList(tidy) as MediaLists.Parsed.Ok).value.single()
        assertEquals("MccA", e.name); assertEquals("a b", e.scene); assertEquals("w", e.why)
    }

    @Test fun f05_aSavedRefusalDeletesTheTitlesAnswers_aFailedOneKeepsThem() {
        val ent = MediaListJobs.listEnt(1L, 1L); val cEnt = MediaListJobs.checkEnt(ent, "0".repeat(64))
        val other = MediaListJobs.listEnt(1L, 2L)
        files.write(files.kept(ent, "b.x"), "draft"); files.write(files.kept(cEnt, "b.y"), "check"); files.write(files.kept(other, "b.z"), "keep")
        assertTrue(files.refuse(ent, "check refused", cEnt))
        assertTrue(files.refused(ent)); assertFalse(files.kept(ent, "b.x").exists()); assertFalse(files.kept(cEnt, "b.y").exists())
        assertTrue(files.kept(other, "b.z").exists())
        // The marker can't be written (its name is taken by a folder): nothing is deleted.
        files.write(files.kept(other, "b.w"), "draft2")
        files.marker(other).mkdirs(); java.io.File(files.marker(other), "x").writeText("x")   // a non-empty folder: rename and delete both fail
        assertFalse(files.refuse(other, "check refused"))
        assertTrue(files.kept(other, "b.w").exists()); assertTrue(files.kept(other, "b.z").exists())
    }

    @Test fun f06_aFrozenListIsNeverReplaced_evenUnearned() {
        val list = (1..5).map { MediaCard(it, "Mcc card $it", "COMMON", 0, "EARNED", why = "w") }
        val st = MediaCards.installNew(hero(), 1, list, System.currentTimeMillis())!!
        assertTrue(st.cards.media.ents.isEmpty())   // nothing earned yet
        assertNull(MediaCards.installNew(st, 1, list.map { it.copy(name = it.name + "x") }, System.currentTimeMillis()))
        assertEquals(list.map { it.name }, st.cards.media.sets.getValue(1).cards.map { it.name })
        // The general install keeps its own rule (an unearned list may still be replaced there).
        assertNotNull(MediaCards.install(st, 1, list.map { it.copy(name = it.name + "x") }, System.currentTimeMillis()))
    }

    // ------------------------------------------------------------------ C3a (D659): pre-paid-switch safeguards, mock-only

    @Test fun c3a_theBriefIsFrozenInItsOwnFile_aLostQueueNeverMakesASecondQuestion() = runBlocking {
        val a = App(hero(), listOf(manga(1, title = "MCC First Name")))
        assertEquals(1, pass(a, runs = 0).asked)
        val first = q.jobs().single()
        loseQueue()
        a.items = listOf(manga(1, title = "MCC Renamed"))
        assertEquals(1, pass(a, runs = 0).asked)
        val again = q.jobs().single()
        assertEquals(first.fields, again.fields); assertEquals(first.logicalKey, again.logicalKey)
    }

    @Test fun c3a_anEndedRequestStaysEnded_evenWhenTheQueueIsLost() = runBlocking {
        val a = App(hero(), listOf(manga(1)))
        pass(a, runs = 0)
        q.cancel(q.jobs().single().jobId)
        assertEquals(0, pass(a).asked)
        assertTrue(files.ended(MediaListJobs.listEnt(4242L, 1L)))
        loseQueue()
        assertEquals(MediaListJobs.Pass(), pass(a))
        assertEquals(0, gw.state.sends)
    }

    @Test fun c3a_paidRoutesWaitForTheOwnersCards_andPlansAreBoundToTheExpectedHistory() = runBlocking {
        assertTrue(MediaListJobs.mayAsk(MediaListJobs.LIST_ROUTE)); assertFalse(MediaListJobs.mayAsk("openai-cardlist"))
        // C3b-5 (D681): only the two owner-approved app routes; any other paid route still never asks.
        assertTrue(MediaListJobs.PAID_APPROVED)
        assertFalse(MediaListJobs.mayAsk("openai-lab-text-cardlist")); assertFalse(MediaListJobs.mayAsk("openai-app-text-story"))
        val r = listReq(MediaListJobs.listEnt(4242L, 1L))
        assertTrue(q.plan(r, expectHistory = histB) is TextQueue.Planned.Refused)
        assertTrue(q.jobs().isEmpty())
        assertTrue(q.plan(r, expectHistory = histA) is TextQueue.Planned.Added)
    }

    @Test fun c3a_tryAgain_asksACancelledListOnceMore_onlyOnTheTap() = runBlocking {
        val a = App(hero(), listOf(manga(1)))
        pass(a, runs = 0)
        q.cancel(q.jobs().single().jobId)
        pass(a); pass(a)
        assertEquals(listOf(1L), MediaListJobs.retryable(q, files, a.st, a.items, histA).map { it.id })
        assertEquals(0, gw.state.sends)
        assertEquals(1, MediaListJobs.retry(q, files, a.st, a.items, histA))
        assertFalse(files.ended(MediaListJobs.listEnt(4242L, 1L)))
        assertEquals(1, pass(a).installed)
        assertEquals(2, q.jobs().single { it.kind == MediaListJobs.LIST && it.state == TextState.READY }.ordinal)
        assertEquals(2, gw.state.sends)
        assertTrue(MediaListJobs.retryable(q, files, a.st, a.items, histA).isEmpty())
    }

    @Test fun c3a_tryAgain_asksARefusedListAsTheNextOrdinal_theOldOneIsClosed() = runBlocking {
        val a = App(hero(), listOf(manga(1)))
        val ent = MediaListJobs.listEnt(4242L, 1L)
        pass(a, runs = 0)
        q.runOnce(TextSink { _, _, _ -> files.refuse(ent, "list refused") })   // the app could not use the delivered list
        val old = q.jobs().single()
        assertEquals(TextState.READY, old.state)
        assertTrue(q.requeue(old.jobId) is TextQueue.Planned.Refused)   // never without the owner's tap
        assertEquals(0, pass(a).asked)
        assertEquals(1, MediaListJobs.retry(q, files, a.st, a.items, histA))
        assertEquals(TextState.FAILED, q.job(old.jobId)!!.state)
        assertEquals(1, pass(a).installed)
        assertEquals(3, gw.state.sends)   // list 1 (refused), list 2, its check
    }

    @Test fun c3b1_tryAgain_afterALostQueue_plansTheFrozenBriefAgain_withoutBuyingTwice() = runBlocking {
        val a = App(hero(), listOf(manga(1, title = "MCC Kept Name")))
        val ent = MediaListJobs.listEnt(4242L, 1L)
        pass(a, runs = 0)
        val first = q.jobs().single()
        q.cancel(first.jobId)
        assertEquals(0, pass(a).asked)
        assertTrue(files.ended(ent))
        loseQueue()
        a.items = listOf(manga(1, title = "MCC Renamed Since"))
        assertEquals(listOf(1L), MediaListJobs.retryable(q, files, a.st, a.items, histA).map { it.id })
        assertEquals(0, gw.state.sends)
        // The tap plans the frozen brief again (same fields, same key: the journal answers what it has), nothing is sent yet.
        assertEquals(1, MediaListJobs.retry(q, files, a.st, a.items, histA))
        val again = q.jobs().single()
        assertEquals(first.fields, again.fields); assertEquals(first.logicalKey, again.logicalKey)
        assertFalse(files.ended(ent))
        assertEquals(0, gw.state.sends)
        // It was cancelled before it was sent, so this is its first and only ask (list + check), as ordinal 1.
        assertEquals(1, pass(a).installed)
        assertEquals(2, gw.state.sends)
        assertEquals(1, q.jobs().single { it.kind == MediaListJobs.LIST }.ordinal)
        assertTrue(MediaListJobs.retryable(q, files, a.st, a.items, histA).isEmpty())
    }

    @Test fun c3b1_tryAgain_afterALostQueue_aDeliveredListComesBackFree_neverBoughtTwice() = runBlocking {
        val a = App(hero(), listOf(manga(1)))
        val ent = MediaListJobs.listEnt(4242L, 1L)
        pass(a, runs = 0)
        q.runOnce(TextSink { _, _, _ -> files.refuse(ent, "list refused") })   // delivered, but the app refused it
        assertEquals(1, gw.state.sends)
        loseQueue()
        assertEquals(listOf(1L), MediaListJobs.retryable(q, files, a.st, a.items, histA).map { it.id })
        assertEquals(1, MediaListJobs.retry(q, files, a.st, a.items, histA))
        // The same key: the journal hands back the list it already sold (free); only its check is a new ask.
        assertEquals(1, pass(a).installed)
        assertEquals(2, gw.state.sends)
    }

    @Test fun c3b1_tryAgain_afterALostQueue_withoutABriefFile_asksNothing() = runBlocking {
        val a = App(hero(), listOf(manga(1)))
        val ent = MediaListJobs.listEnt(4242L, 1L)
        pass(a, runs = 0)
        q.cancel(q.jobs().single().jobId)
        pass(a)
        loseQueue()
        files.briefFile(ent).delete()
        assertEquals(0, MediaListJobs.retry(q, files, a.st, a.items, histA))
        assertTrue(q.jobs().isEmpty())
        assertEquals(0, gw.state.sends)
    }

    @Test fun c3b5_hobbiesTestAsksTheMock_theRealAppTheApprovedRoutes_andStaysOffUntilTheSwitchOn() {
        assertEquals("mock-cardlist", MediaListJobs.listRoute(test = true)); assertEquals("mock-cardcheck", MediaListJobs.checkRoute(test = true))
        assertEquals("openai-app-text-cardlist", MediaListJobs.listRoute(test = false)); assertEquals("openai-app-text-cardcheck", MediaListJobs.checkRoute(test = false))
        assertTrue(MediaListJobs.mayAsk(MediaListJobs.listRoute(false)) && MediaListJobs.mayAsk(MediaListJobs.checkRoute(false)))
        // This unit-test build is Hobbies Test: the mock routes are used here.
        assertEquals(MediaListJobs.MOCK_LIST_ROUTE, MediaListJobs.LIST_ROUTE); assertEquals(MediaListJobs.MOCK_CHECK_ROUTE, MediaListJobs.CHECK_ROUTE)
        // The real app runs nothing until the D654 switch-on and has no gateway address (no text queue) until go-live.
        assertFalse(com.hobbies.tracker.rpg.MediaCards.APPROVED)
        assertEquals("", Generation.REAL_GATEWAY_URL)
        assertNull(Generation.textKeyOf("0".repeat(64)))
    }
}

package com.hobbies.tracker.generation

import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.rpg.MediaLists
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
 * mock gateway. Made-up titles only. The pass itself (Context, the store guard) is covered by the MEDIA-C smoke section.
 */
class MediaListJobsTest {
    private val gw = MockGenGateway(MockGenGateway.Persist.Memory())
    private var n = 0
    private var clock = 1_000L
    private val q = TextQueue(TextStore.Memory(), gw, "com.hobbies.tracker.test", { GenKeys.historyId(1_700_000_000_000L, -42L) }, { 0L }, { clock }, { "job_" + "%032x".format(++n) })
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
}

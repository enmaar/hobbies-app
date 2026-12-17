package com.hobbies.tracker.generation

import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.MemoryLibraryStore
import com.hobbies.tracker.pictures.PictureLibrary
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Media cards C1 (D655) through the real queue, mock gateway and picture library: a painted card ends READY in the
 * library; a refused card gets exactly one gentle round, then keeps its frame; nothing is asked (or paid) twice.
 */
class MediaJobsQueueTest {
    private lateinit var dir: File
    private lateinit var gw: MockGenGateway
    private lateinit var lib: PictureLibrary
    private lateinit var q: GenQueue
    private lateinit var jobsStore: MemoryJobStore
    private val history = GenKeys.historyId(1_700_000_000_000L, -7L)
    private var clock = 1_000L
    private var n = 0

    @Before fun setUp() {
        dir = Files.createTempDirectory("mediaq").toFile()
        gw = MockGenGateway(MockGenGateway.Persist.Memory())
        lib = PictureLibrary(dir, MemoryLibraryStore(), source = { ref -> if (ref.startsWith("gen:")) AssetSource { gw.open(it.removePrefix("gen:")) } else null },
            freeBytes = { 10L shl 30 }, generation = { 0L }, now = { clock })
        jobsStore = MemoryJobStore()
        q = GenQueue(jobsStore, gw, lib, "com.hobbies.tracker.test", { history }, now = { ++clock }, newJobId = { "job_" + "%032x".format(++n) })
    }
    @After fun tearDown() { dir.deleteRecursively() }

    /** What [MediaJobs.pump] does for one card, without Android: plan what is due, run the queue, twice at most. */
    private suspend fun pass(item: Long, ord: Int) {
        repeat(MediaJobs.MAX_ROUNDS) {
            val r = MediaJobs.due(q.jobs(), item, ord, history) ?: return
            q.plan(MediaJobs.request(item, ord, r)!!)
            repeat(3) { q.runOnce() }
        }
    }

    @Test fun painted_endsReadyInTheLibrary_once() = runBlocking {
        pass(5, 1)
        val j = MediaJobs.picture(q.jobs(), 5, 1, history)
        assertNotNull(j)
        assertNotNull(lib.openReady(j!!.targetAsset, j.storedVersion ?: j.targetVersion))
        val sends = gw.state.sends
        pass(5, 1); pass(5, 1)
        assertEquals("nothing asked again", sends, gw.state.sends)
        assertEquals(1, q.jobs().count { it.category == MediaJobs.CATEGORY })
    }

    @Test fun refused_getsOneGentleRound() = runBlocking {
        gw.script("free_refusal", "free_refusal")
        pass(5, 2)
        val js = q.jobs().filter { MediaJobs.parse(it.targetAsset)?.second == 2 }
        assertTrue("round 1 ended refused", js.any { MediaJobs.parse(it.targetAsset)?.third == 1 && it.state == GenState.PERMANENT_FAILURE })
        val p = MediaJobs.picture(q.jobs(), 5, 2, history)
        assertEquals("the gentle round painted it", 2, p?.let { MediaJobs.parse(it.targetAsset)?.third })
    }

    @Test fun aStaleJob_isRevivedInItsOwnHistory_notPaidAgain() = runBlocking {
        q.plan(MediaJobs.request(5, 4, 1)!!)
        val other = GenQueue(jobsStore, gw, lib, "com.hobbies.tracker.test", { "h-other" }, now = { ++clock }, newJobId = { "job_" + "%032x".format(++n) })
        other.runOnce() // another save history is live: this one's waiting job goes stale
        assertEquals(GenState.STALE_DEPENDENCY, q.jobs().single().state)
        val sends = gw.state.sends
        pass(5, 4) // back in its own history: the same job is planned again and painted
        assertEquals(1, q.jobs().size)
        assertNotNull(MediaJobs.picture(q.jobs(), 5, 4, history))
        assertTrue(gw.state.sends <= sends + 1)
    }

    @Test fun refusedTwice_keepsTheFrame_neverAThirdRound() = runBlocking {
        gw.script("free_refusal", "free_refusal", "free_refusal", "free_refusal")
        pass(5, 3)
        assertNull(MediaJobs.picture(q.jobs(), 5, 3, history))
        assertNull(MediaJobs.due(q.jobs(), 5, 3, history))
        val sends = gw.state.sends
        pass(5, 3)
        assertEquals(sends, gw.state.sends)
        assertTrue(q.jobs().all { (MediaJobs.parse(it.targetAsset)?.third ?: 0) <= 2 })
    }
}

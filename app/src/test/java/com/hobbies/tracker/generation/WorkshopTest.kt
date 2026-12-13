package com.hobbies.tracker.generation

import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.MemoryLibraryStore
import com.hobbies.tracker.pictures.PictureLibrary
import com.hobbies.tracker.ui.screens.SettingsRoutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** P4-13b (D160): the AI Workshop's data (spoiler-safe texts, sections) and the owner's "Do this first". */
class WorkshopTest {
    private lateinit var dir: File
    private lateinit var lib: PictureLibrary
    private lateinit var jobs: MemoryJobStore
    private lateinit var gw: MockGenGateway
    private lateinit var q: GenQueue
    private var history: String? = GenKeys.historyId(1_700_000_000_000L, -42L)
    private var clock = 1_000L
    private var n = 0

    @Before fun setUp() {
        dir = Files.createTempDirectory("ws").toFile()
        gw = MockGenGateway(MockGenGateway.Persist.Memory())
        lib = PictureLibrary(dir, MemoryLibraryStore(), source = { ref -> if (ref.startsWith("gen:")) AssetSource { gw.open(it.removePrefix("gen:")) } else null },
            freeBytes = { 10L shl 30 }, generation = { 0L }, now = { clock })
        jobs = MemoryJobStore()
        q = queue(gw)
    }
    @After fun tearDown() { dir.deleteRecursively() }

    private fun queue(g: GenGateway) = GenQueue(jobs, g, lib, "com.hobbies.tracker.test", { history }, now = { ++clock },
        newJobId = { "job_" + "%032x".format(++n) })

    private fun req(cat: String, target: String = "lab.$cat") = GenRequest(cat, target, "ent_test:$target", route = "mock-$cat")
    private fun job(target: String) = runBlocking { jobs.all().filter { it.targetAsset == target }.maxBy { it.ordinal * 10 + it.attempt } }
    private fun order() = gw.state.records.entries.sortedBy { it.value.seq }.map { it.key.split(':')[1] }

    @Test fun `do this first - a companion goes ahead of hero and boss, through the queue and the mock, keys unchanged`() = runBlocking {
        gw.setCeiling(110)   // room for two mock pictures
        q.plan(req("companion")); q.plan(req("boss")); q.plan(req("hero"))
        val before = job("lab.companion")
        val r = q.setOwnerFirst(before.jobId, true)
        assertTrue(r is GenQueue.PriorityResult.Done)
        val after = job("lab.companion")
        assertEquals(GenRules.OWNER_FIRST, after.priority)
        assertEquals(before.jobId, after.jobId); assertEquals(before.logicalKey, after.logicalKey); assertEquals(before.requestKey, after.requestKey)
        assertEquals(GenState.PLANNED, after.state)
        assertEquals(listOf("gen-priority", after.jobId, "owner first"), jobs.events.last().toList())
        q.runOnce()
        assertEquals(listOf("companion", "hero"), order())
        assertEquals(GenState.READY, job("lab.companion").state)
        assertEquals(GenState.DEFERRED_BUDGET, job("lab.boss").state)
    }

    @Test fun `back to normal order restores the class, and the D154 order is unchanged without a mark`() = runBlocking {
        gw.setCeiling(110)
        q.plan(req("companion")); q.plan(req("boss")); q.plan(req("hero"))
        val c = job("lab.companion")
        q.setOwnerFirst(c.jobId, true)
        assertTrue(q.setOwnerFirst(c.jobId, false) is GenQueue.PriorityResult.Done)
        assertEquals(GenRules.priorityOf("companion"), job("lab.companion").priority)
        assertEquals(listOf("gen-priority", c.jobId, "normal order"), jobs.events.last().toList())
        q.runOnce()
        assertEquals(listOf("hero", "boss"), order())
    }

    @Test fun `refused for a finished job and for another save, and nothing is written`() = runBlocking {
        q.plan(req("hero")); q.runOnce()
        val ready = job("lab.hero")
        assertEquals(GenState.READY, ready.state)
        val events = jobs.events.size
        assertTrue(q.setOwnerFirst(ready.jobId, true) is GenQueue.PriorityResult.Refused)
        q.plan(req("boss"))
        val boss = job("lab.boss")
        history = GenKeys.historyId(1L, 2L)
        assertTrue(q.setOwnerFirst(boss.jobId, true) is GenQueue.PriorityResult.Refused)
        assertTrue(q.setOwnerFirst("job_" + "f".repeat(32), true) is GenQueue.PriorityResult.Refused)
        assertEquals(events + 1, jobs.events.size)   // only the boss's plan event
        assertEquals(GenRules.priorityOf("boss"), job("lab.boss").priority)
    }

    @Test fun `a delivered step (checking or storing) can't be re-prioritized`() = runBlocking {
        q.plan(req("hero"))
        val j = job("lab.hero")
        jobs.update(j.copy(state = GenState.STORED), null)
        assertTrue(q.setOwnerFirst(j.jobId, true) is GenQueue.PriorityResult.Refused)
    }

    @Test fun `the owner's re-queue keeps the mark, an unmarked re-queue keeps its class`() = runBlocking {
        q.plan(req("companion")); q.plan(req("boss"))
        val c = job("lab.companion"); val b = job("lab.boss")
        q.setOwnerFirst(c.jobId, true)
        q.cancel(c.jobId); q.cancel(b.jobId)
        val rc = q.requeue(c.jobId) as GenQueue.Planned.Added
        val rb = q.requeue(b.jobId) as GenQueue.Planned.Added
        assertEquals(2, rc.job.ordinal); assertEquals(GenRules.OWNER_FIRST, rc.job.priority)
        assertEquals(GenRules.priorityOf("boss"), rb.job.priority)
    }

    @Test fun `a planner request can't invent a priority other than the class or owner first`() {
        assertEquals("bad priority", GenRules.problem(req("hero").copy(priority = 3)))
        assertNull(GenRules.problem(req("hero").copy(priority = GenRules.OWNER_FIRST)))
        assertNull(GenRules.problem(req("boss").copy(priority = 1)))
    }

    @Test fun `owner first goes on the wire as 0 and the batch passes the strict check`() = runBlocking {
        q.plan(req("companion"))
        val c = job("lab.companion")
        q.setOwnerFirst(c.jobId, true)
        val text = GenWire.jobBatch("com.hobbies.tracker.test", history!!, listOf(job("lab.companion")))
        assertTrue(text.contains("\"priority\":0"))
        val parsed = GenWire.parseJobBatch(text)
        assertTrue(parsed is GenWire.Parsed.Ok)
        assertEquals(c.logicalKey, (parsed as GenWire.Parsed.Ok).value.jobs.single().logicalKey)
    }

    @Test fun `the mark survives a queue pass running at the same time (both under the queue lock)`() = runBlocking {
        q.plan(req("companion"))
        val c = job("lab.companion")
        val inAsk = CompletableDeferred<Unit>(); val go = CompletableDeferred<Unit>()
        val slow = object : GenGateway by gw {
            override suspend fun ask(jobBatch: String): String { inAsk.complete(Unit); go.await(); return gw.ask(jobBatch) }
        }
        val q2 = queue(slow)
        val pass = async { q2.runOnce() }
        inAsk.await()
        val mark = async { q2.setOwnerFirst(c.jobId, true) }
        yield()
        go.complete(Unit)
        pass.await(); val r = mark.await()
        // The pass finished (READY) before the mark was looked at: a finished job is refused, never half-written.
        assertTrue(r is GenQueue.PriorityResult.Refused)
        assertEquals(GenState.READY, job("lab.companion").state)
        // Same race on a job that the pass only defers: the mark is written after the pass and stays.
        gw.setCeiling(100)
        q.plan(req("boss"))
        val b = job("lab.boss")
        val inAsk2 = CompletableDeferred<Unit>(); val go2 = CompletableDeferred<Unit>()
        val slow2 = object : GenGateway by gw {
            override suspend fun ask(jobBatch: String): String { inAsk2.complete(Unit); go2.await(); return gw.ask(jobBatch) }
        }
        val q3 = queue(slow2)
        val pass2 = async { q3.runOnce() }
        inAsk2.await()
        val mark2 = async { q3.setOwnerFirst(b.jobId, true) }
        yield()
        go2.complete(Unit)
        pass2.await(); assertTrue(mark2.await() is GenQueue.PriorityResult.Done)
        val after = job("lab.boss")
        assertEquals(GenState.DEFERRED_BUDGET, after.state)
        assertEquals(GenRules.OWNER_FIRST, after.priority)
    }

    // ---- the page's data ----

    private fun j(cat: String, state: GenState, target: String = "secret.title-$cat", h: String = history!!, ordinal: Int = 1, prio: Int = GenRules.priorityOf(cat)) = GenJob(
        "job_" + "%032x".format(++n), cat, target, 1, "ent_secret:Name-Of-$cat", h, 1, 1, "std", ordinal, GenPrivacy.ORDINARY, "mock-$cat",
        prio, 1, state, n.toLong(), n.toLong(), reason = "raw reason mentions $target and Hidden Boss Name",
    )

    @Test fun `every text is from the fixed tables - no target, entitlement, id, key or reason in any state`() {
        val all = GenState.entries.mapIndexed { i, s -> j(listOf("hero", "boss", "companion", "weird")[i % 4], s, target = "secret.target-$i") }
        val v = Workshop.view(all, history)
        val texts = v.lines.flatMap { listOf(it.label, it.status, it.spoken) } + v.summary
        val secrets = all.flatMap { listOf(it.targetAsset, it.entitlementRef, it.jobId, it.logicalKey, it.requestKey, it.reason!!, "Hidden", "secret", "Name-Of") }
        for (t in texts) for (s in secrets) assertFalse("'$t' contains '$s'", t.contains(s))
        val labels = setOf("Hero picture", "Boss victory picture", "Companion evolution", "New picture")
        assertTrue(v.lines.all { it.label in labels })
        assertEquals("New picture", Workshop.label("weird"))
        for (s in GenState.entries) assertTrue(Workshop.status(s).isNotBlank())
    }

    @Test fun `sections, counts, queue order, other saves only counted, one line per picture after a re-queue`() {
        val other = GenKeys.historyId(5L, 6L)
        val list = listOf(
            j("boss", GenState.PLANNED), j("hero", GenState.READY), j("companion", GenState.PERMANENT_FAILURE, target = "c1"),
            j("card", GenState.DEFERRED_BUDGET, prio = GenRules.OWNER_FIRST), j("hero", GenState.PLANNED, h = other),
            j("boss", GenState.STALE_DEPENDENCY, target = "b-stale"),
            j("companion", GenState.CANCELLED_UNRELEASED, target = "c2"), j("companion", GenState.PLANNED, target = "c2", ordinal = 2),
        )
        val v = Workshop.view(list, history)
        assertEquals(2, v.otherSave)
        assertEquals(listOf("New picture", "Boss victory picture", "Companion evolution"), v.section(Workshop.Section.ON_ITS_WAY).map { it.label })
        assertTrue(v.section(Workshop.Section.ON_ITS_WAY).first().ownerFirst)
        assertEquals(listOf("Companion evolution"), v.section(Workshop.Section.NEEDS_YOU).map { it.label })
        assertTrue(v.section(Workshop.Section.NEEDS_YOU).single().canTryAgain)
        assertEquals(1, v.section(Workshop.Section.READY).size)
        assertFalse(v.section(Workshop.Section.READY).single().canPrioritize)
        assertEquals("1 ready · 3 on their way · 1 needs you", v.summary)
        assertEquals("No pictures in the queue.", Workshop.view(emptyList(), history).summary)
        assertEquals(0, Workshop.view(list, null).lines.size)
        assertEquals(list.size, Workshop.view(list, null).otherSave)
    }

    @Test fun `round 1 B-1 - a job refused on its first answer reads Couldn't be made, never two tries`() = runBlocking {
        val refusing = object : GenGateway by gw {
            override suspend fun ask(jobBatch: String): String {
                val b = (GenWire.parseJobBatch(jobBatch) as GenWire.Parsed.Ok).value
                return GenWire.resultBatch(b.jobs.map { GenResult(it.jobId, it.logicalKey, GenAnswer.REFUSED, "refused", false, null, null, null) })
            }
        }
        val q2 = queue(refusing)
        q2.plan(GenRequest("hero", "lab.unapproved", "ent_test:x", route = "mock-hero"))
        q2.runOnce()
        val j = job("lab.unapproved")
        assertEquals(GenState.PERMANENT_FAILURE, j.state); assertEquals(1, j.attempt)
        val line = Workshop.view(jobs.all(), history).lines.single()
        assertEquals("Couldn't be made", line.status); assertEquals(Workshop.Section.NEEDS_YOU, line.section)
        assertFalse(line.status.contains("two"))
    }

    @Test fun `round 1 B-2 and B-6 - requests that differ only in identity version each get a line, cancelled is quiet`() {
        val a = j("hero", GenState.READY, target = "same")
        val b = j("hero", GenState.PLANNED, target = "same").copy(identityVersion = 2)   // the target version is not part of the request (D154)
        val c = j("boss", GenState.CANCELLED_UNRELEASED, target = "gone")
        val v = Workshop.view(listOf(a, b, c), history)
        assertEquals(3, v.lines.size)
        assertEquals(1, v.section(Workshop.Section.ON_ITS_WAY).size); assertEquals(1, v.section(Workshop.Section.READY).size)
        assertTrue(v.section(Workshop.Section.CANCELLED).single().canTryAgain)
        assertEquals("1 ready · 1 on its way", v.summary)
    }

    @Test fun `round 1 A-4 - the STALE revive keeps the owner's mark`() = runBlocking {
        val h0 = history
        q.plan(req("companion"))
        val c = job("lab.companion")
        q.setOwnerFirst(c.jobId, true)
        history = GenKeys.historyId(9L, 9L); q.runOnce()
        assertEquals(GenState.STALE_DEPENDENCY, job("lab.companion").state)
        history = h0
        assertTrue(q.plan(req("companion")) is GenQueue.Planned.Existing)
        val back = job("lab.companion")
        assertEquals(GenState.PLANNED, back.state); assertEquals(c.jobId, back.jobId); assertEquals(GenRules.OWNER_FIRST, back.priority)
    }

    @Test fun `round 1 A-5 and A-6 - Check now without a queue does nothing, the wire only translates the owner's mark`() {
        assertEquals("Not available here.", Workshop.checkMessage(null))
        assertEquals("Checked.", Workshop.checkMessage(GenQueue.Run()))
        assertTrue(Workshop.checkMessage(GenQueue.Run(unreachable = true)).contains("Nothing is lost"))
        assertEquals(0, GenRules.wirePriority(GenRules.OWNER_FIRST))
        assertEquals(2, GenRules.wirePriority(2)); assertEquals(12, GenRules.wirePriority(12))
    }

    @Test fun `the Workshop page exists only where the queue does`() {
        assertEquals("workshop", SettingsRoutes.pageKey("workshop", isTest = true, workshopOn = true))
        assertNull(SettingsRoutes.pageKey("workshop", isTest = true, workshopOn = false))
        assertNull(SettingsRoutes.pageKey("workshop", isTest = false, workshopOn = false))
        assertEquals("workshop", SettingsRoutes.pageKey("workshop", isTest = false, workshopOn = true))
        assertTrue(SettingsRoutes.allowedRoute("settings/workshop", isTest = true, workshopOn = true))
        assertFalse(SettingsRoutes.allowedRoute("settings/workshop", isTest = false, workshopOn = false))
        assertFalse(SettingsRoutes.allowedRoute("settings/workshop", isTest = true, workshopOn = false))
    }
}

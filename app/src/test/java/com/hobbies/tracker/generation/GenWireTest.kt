package com.hobbies.tracker.generation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P4-13a: the wire format against the golden fixtures the gateway's own tests read (finance/fixtures/p4-13/). */
class GenWireTest {
    private fun fixture(name: String) = listOf(File("../finance/fixtures/p4-13/$name"), File("finance/fixtures/p4-13/$name")).first { it.exists() }.readText()

    @Test fun `golden job batch - every logical key the gateway wrote is the key the phone computes`() {
        val b = with(GenWire) { GenWire.parseJobBatch(fixture("job-batch.v1.json")).okOrNull()!! }
        assertEquals(3, b.jobs.size)
        assertEquals("a4d2fd6d535fcf8c", GenKeys.entitlementHash("ent_hero:level-5"))
        assertEquals("gen:hero:ast_hero.portrait:a4d2fd6d535fcf8c:h0123456789abcdef01234567:1:1:std:t1#1", b.jobs[0].logicalKey)
        assertEquals("gen:companion:ast_pet.ember-stage-2:826fea252e1c70f9:h0123456789abcdef01234567:1:1:std:t2#1", b.jobs[2].logicalKey)
        // What the phone writes reads back the same (and the gateway's strict reader accepts the same shape).
        val again = with(GenWire) { GenWire.parseJobBatch(GenWire.jobBatch(b.app, b.history, b.jobs)).okOrNull()!! }
        assertEquals(b.jobs.map { it.logicalKey }, again.jobs.map { it.logicalKey })
    }

    @Test fun `golden result batch - parsed strictly, only for the jobs that were asked`() {
        val b = with(GenWire) { GenWire.parseJobBatch(fixture("job-batch.v1.json")).okOrNull()!! }
        val asked = b.jobs.associate { it.jobId to it.logicalKey }
        val r = with(GenWire) { GenWire.parseResults(fixture("result-batch.v1.json"), asked).okOrNull()!! }
        assertEquals(GenAnswer.DELIVERED, r[0].answer)
        assertEquals(5L, r[0].receipt!!.spentCents)
        assertEquals(GenAnswer.DEFERRED, r[1].answer)
        // A result for a job that wasn't asked, or with another key, refuses the whole batch.
        assertTrue(GenWire.parseResults(fixture("result-batch.v1.json"), asked - b.jobs[0].jobId) is GenWire.Parsed.Rejected)
        assertTrue(GenWire.parseResults(fixture("result-batch.v1.json"), asked + (b.jobs[0].jobId to "gen:other")) is GenWire.Parsed.Rejected)
    }

    @Test fun `a repeated result for one job (a duplicate callback) refuses the whole answer`() {
        // Review B-F4: the same job answered twice in one batch is never applied twice.
        val b = with(GenWire) { GenWire.parseJobBatch(fixture("job-batch.v1.json")).okOrNull()!! }
        val asked = b.jobs.associate { it.jobId to it.logicalKey }
        val r = with(GenWire) { GenWire.parseResults(fixture("result-batch.v1.json"), asked).okOrNull()!! }
        val twice = GenWire.resultBatch(listOf(r[0], r[0]))
        assertTrue(GenWire.parseResults(twice, asked) is GenWire.Parsed.Rejected)
        assertTrue(GenWire.parseResults(GenWire.resultBatch(listOf(r[0])), asked) is GenWire.Parsed.Ok)
    }

    @Test fun `strict - wrong types, extra fields, unknown answers and a third try are refused`() {
        val good = fixture("job-batch.v1.json")
        assertTrue(GenWire.parseJobBatch(good.replaceFirst("\"targetVersion\": 1", "\"targetVersion\": \"1\"")) is GenWire.Parsed.Rejected)
        assertTrue(GenWire.parseJobBatch(good.replaceFirst("\"attempt\": 1", "\"attempt\": 3")) is GenWire.Parsed.Rejected)
        assertTrue(GenWire.parseJobBatch(good.replaceFirst("\"formatVersion\": 1", "\"formatVersion\": 2")) is GenWire.Parsed.Rejected)
        assertTrue(GenWire.parseJobBatch(good.replaceFirst("\"privacy\": \"ORDINARY\"", "\"privacy\": \"ORDINARY\", \"x\": 1")) is GenWire.Parsed.Rejected)
        val b = with(GenWire) { GenWire.parseJobBatch(good).okOrNull()!! }
        val asked = b.jobs.associate { it.jobId to it.logicalKey }
        val res = fixture("result-batch.v1.json")
        assertTrue(GenWire.parseResults(res.replaceFirst("\"DELIVERED\"", "\"MAYBE\""), asked) is GenWire.Parsed.Rejected)
        assertTrue(GenWire.parseResults(res.replaceFirst("\"charged\": true", "\"charged\": \"yes\""), asked) is GenWire.Parsed.Rejected)
        assertTrue(GenWire.parseResults(res.replaceFirst("\"spentCents\": 5", "\"spentCents\": 5.5"), asked) is GenWire.Parsed.Rejected)
    }

    @Test fun `a delivered picture's description is checked - its source must be its own content address`() {
        val sha = "b".repeat(64)
        val ok = GenAsset(sha, 100, "image/png", 64, 64, "gen:$sha", "mock-provider", "mock-image-1", 1)
        assertEquals(null, GenWire.assetProblem(ok))
        assertTrue(GenWire.assetProblem(ok.copy(source = "https://example.com/x.png")) != null)
        assertTrue(GenWire.assetProblem(ok.copy(mime = "image/svg+xml")) != null)
        assertTrue(GenWire.assetProblem(ok.copy(width = 5000)) != null)
        assertTrue(GenWire.assetProblem(ok.copy(sha256 = "B".repeat(64), source = "gen:" + "B".repeat(64))) != null)
    }

    @Test fun `priority classes and states`() {
        assertEquals(listOf(0, 1, 2, 3), listOf("hero", "boss", "companion", "card").map(GenRules::priorityOf))
        assertEquals(GenState.NEEDS_REVIEW, GenState.of("SOMETHING_NEWER"))
        assertTrue(GenState.READY.final && !GenState.READY.askable)
        assertTrue(GenState.DISPATCHED.askable)
    }
}

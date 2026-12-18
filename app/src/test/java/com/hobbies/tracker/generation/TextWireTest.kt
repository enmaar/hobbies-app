package com.hobbies.tracker.generation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P5-PICb2 (D661, D662): wire format 2 against the golden fixtures the gateway's own tests read (finance/fixtures/p5-picb2/). */
class TextWireTest {
    private fun fixture(name: String) = listOf(File("../finance/fixtures/p5-picb2/$name"), File("finance/fixtures/p5-picb2/$name")).first { it.exists() }.readText()
    private fun jobs() = with(GenWire) { TextWire.parseJobBatch(fixture("job-batch.v2.json")).okOrNull()!! }
    private fun rejected(p: GenWire.Parsed<*>) = p is GenWire.Parsed.Rejected

    @Test fun `golden briefs - the phone computes the gateway's brief hash and target`() {
        val all = Json.parseToJsonElement(fixture("briefs.json")).jsonArray
        assertEquals(4, all.size)
        for (e in all) {
            val o = e.jsonObject; val b = o.getValue("brief").jsonObject
            val brief = TextBrief(b.getValue("kind").jsonPrimitive.content, b.getValue("fields").jsonObject.mapValues { it.value.jsonPrimitive.content })
            assertNull(TextWire.briefProblem(brief))
            assertEquals(o.getValue("hash").jsonPrimitive.content, TextWire.briefHash(brief))
            assertEquals(o.getValue("target").jsonPrimitive.content, TextWire.target(brief))
        }
    }

    @Test fun `golden job batch - parsed strictly and written back the same`() {
        val b = jobs()
        assertEquals(3, b.jobs.size)
        assertEquals("gen:cardlist:b.4bfe275481c2f14f562c8a41923ff89845b43248:9e61c82cd4fe1cdc:h0123456789abcdef01234567:1:1:std:t1#1", b.jobs[0].job.logicalKey)
        assertEquals(2, b.jobs[1].job.attempt)
        assertEquals(Json.parseToJsonElement(fixture("job-batch.v2.json")), Json.parseToJsonElement(TextWire.jobBatch(b.app, b.history, b.jobs)))
        // Version 1 is untouched: the v1 reader refuses a v2 batch and the v2 reader refuses a v1 batch.
        assertTrue(rejected(GenWire.parseJobBatch(fixture("job-batch.v2.json"))))
        val v1 = listOf(File("../finance/fixtures/p4-13/job-batch.v1.json"), File("finance/fixtures/p4-13/job-batch.v1.json")).first { it.exists() }.readText()
        assertTrue(rejected(TextWire.parseJobBatch(v1)))
        assertTrue(rejected(TextWire.parseJobBatch(v1.replaceFirst("\"formatVersion\": 1", "\"formatVersion\": 2"))))
    }

    @Test fun `golden result batch - a delivered text, a free failure and a deferred job`() {
        val b = jobs()
        val asked = b.jobs.associate { it.job.jobId to it.job.logicalKey }
        val text = fixture("result-batch.v2.json")
        val r = with(GenWire) { TextWire.parseResults(text, asked).okOrNull()!! }
        assertEquals(listOf(GenAnswer.DELIVERED, GenAnswer.FAILED_OUTPUT, GenAnswer.DEFERRED), r.map { it.base.answer })
        val t = r[0].text!!
        assertEquals("7634a63ab7a573b3d41310e6a78fe4071908caff851da6ebb03c57fdaecaf856", t.sha256)
        assertEquals(3L, r[0].base.receipt!!.spentCents)
        assertNull(r[1].text); assertTrue(!r[1].base.charged)
        assertEquals(Json.parseToJsonElement(text), Json.parseToJsonElement(TextWire.resultBatch(r)))
        // The in-app mock writes byte for byte the list the gateway's free mock writes.
        assertEquals(t.body, MockGenGateway().mockCardList(b.jobs[0].brief))
        // Only for the jobs that were asked, with their own keys; the v1 reader refuses it.
        assertTrue(rejected(TextWire.parseResults(text, asked - b.jobs[0].job.jobId)))
        assertTrue(rejected(TextWire.parseResults(text, asked + (b.jobs[0].job.jobId to "gen:other"))))
        assertTrue(rejected(GenWire.parseResults(text, asked)))
    }

    @Test fun `a text that does not match its size or checksum refuses the whole answer`() {
        val b = jobs(); val asked = b.jobs.associate { it.job.jobId to it.job.logicalKey }
        val text = fixture("result-batch.v2.json")
        assertTrue(rejected(TextWire.parseResults(text.replaceFirst("Mock figure 1", "Mock figure X"), asked)))
        assertTrue(rejected(TextWire.parseResults(text.replaceFirst("\"bytes\": 1880", "\"bytes\": 1881"), asked)))
        assertTrue(rejected(TextWire.parseResults(text.replaceFirst("\"application/json\"", "\"text/html\""), asked)))
        assertTrue(rejected(TextWire.parseResults(text.replaceFirst("\"model\": ", "\"extra\": 1, \"model\": "), asked)))
        // A delivered result with neither a text nor a picture, a text on a failure, and two results for one job.
        val r = with(GenWire) { TextWire.parseResults(text, asked).okOrNull()!! }
        assertTrue(rejected(TextWire.parseResults(TextWire.resultBatch(listOf(r[0].copy(text = null))), asked)))
        assertTrue(rejected(TextWire.parseResults(TextWire.resultBatch(listOf(r[1].copy(text = r[0].text))), asked)))
        assertTrue(rejected(TextWire.parseResults(TextWire.resultBatch(listOf(r[0], r[0])), asked)))
        // Too long: one byte over the limit.
        val big = "\"" + "a".repeat(TextWire.MAX_TEXT - 1) + "\""
        val over = GenText(HttpGenGateway.sha256Hex(big.toByteArray()), big.length.toLong(), TextWire.MIME, big, null, null, 1)
        assertNotNull(TextWire.textProblem(over))
        assertNull(TextWire.textProblem(over.copy(body = big.drop(1), bytes = big.length - 1L, sha256 = HttpGenGateway.sha256Hex(big.drop(1).toByteArray()))))
    }

    @Test fun `binding - a changed brief, a wrong target or a foreign category refuses the whole batch`() {
        val good = fixture("job-batch.v2.json")
        assertTrue(rejected(TextWire.parseJobBatch(good.replaceFirst("The Lantern Road", "The Lantern Roads"))))
        assertTrue(rejected(TextWire.parseJobBatch(good.replaceFirst("\"media\": \"game\"", "\"media\": \"game\", \"extra\": \"x\""))))
        assertTrue(rejected(TextWire.parseJobBatch(good.replaceFirst("\"kind\": \"cardlist\"", "\"kind\": \"cardcheck\""))))
        assertTrue(rejected(TextWire.parseJobBatch(good.replaceFirst("\"v\": 1", "\"v\": 2"))))
        assertTrue(rejected(TextWire.parseJobBatch(good.replaceFirst("\"v\": 1", "\"v\": \"1\""))))
        assertTrue(rejected(TextWire.parseJobBatch(good.replaceFirst("\"attempt\": 1", "\"attempt\": 3"))))
        assertTrue(rejected(TextWire.parseJobBatch(good.replaceFirst("\"brief\":", "\"note\":"))))
        // The writer refuses the same things before anything leaves the phone.
        val b = jobs()
        val moved = b.jobs[0].copy(brief = TextBrief("cardlist", mapOf("title" to "Another", "media" to "game")))
        assertTrue(runCatching { TextWire.jobBatch(b.app, b.history, listOf(moved)) }.isFailure)
        assertTrue(runCatching { TextWire.jobBatch(b.app, b.history, List(5) { b.jobs[0] }) }.isFailure)
    }

    @Test fun `brief grammar - names, sizes, control characters and broken surrogates`() {
        fun p(fields: Map<String, String>, kind: String = "cardlist") = TextWire.briefProblem(TextBrief(kind, fields))
        assertNull(p(mapOf("title" to "x", "media" to "game")))
        assertNotNull(p(emptyMap()))
        assertNotNull(p(mapOf("Title" to "x")))
        assertNotNull(p(mapOf("title" to "")))
        assertNotNull(p(mapOf("title" to "a\nb")))
        assertNotNull(p(mapOf("title" to "a\u007fb")))
        assertNotNull(p(mapOf("title" to "a\uD83Db")))
        assertNotNull(p(mapOf("title" to "\uDE00")))
        assertNull(p(mapOf("title" to "a\uD83D\uDE00b")))
        assertNotNull(p(mapOf("title" to "x".repeat(2001))))
        assertNull(p(mapOf("title" to "x".repeat(2000))))
        assertNotNull(p(mapOf("a" to "x".repeat(2000), "b" to "x".repeat(2000), "c" to "x".repeat(2000), "d" to "x")))
        assertNotNull(p((1..13).associate { "f$it" to "x" }))
        assertNotNull(p(mapOf("title" to "x"), kind = "Card"))
        assertNotNull(TextWire.briefProblem(TextBrief("cardlist", mapOf("title" to "x"), v = 2)))
        // The hash is of the fields in name order: the order they were given in never matters.
        assertEquals(TextWire.briefHash(TextBrief("cardlist", linkedMapOf("title" to "x", "media" to "game"))),
            TextWire.briefHash(TextBrief("cardlist", linkedMapOf("media" to "game", "title" to "x"))))
    }

    // ------------------------------------------------------------------------------------- ChatGPT closeout (8.3)

    @Test fun `closeout F08 - the shared negative briefs are refused here exactly as by the gateway, the good ones pass`() {
        val bad = Json.parseToJsonElement(fixture("bad-briefs.json")).jsonArray
        assertTrue(bad.size >= 8)
        for (c in bad) {
            val b = c.jsonObject.getValue("brief").jsonObject
            val brief = TextBrief(b.getValue("kind").jsonPrimitive.content, b.getValue("fields").jsonObject.mapValues { it.value.jsonPrimitive.content },
                b.getValue("v").jsonPrimitive.content.toInt())
            val why = c.jsonObject.getValue("why").jsonPrimitive.content
            assertNotNull(why, TextWire.briefProblem(brief) ?: TextWire.recipeProblem(brief))
            // The queue always writes version 1: every other bad brief can't even be planned.
            if (brief.v == 1) assertNotNull(why, TextQueue.problem(TextRequest(brief.kind, "ml:" + "a".repeat(32), brief.fields, "mock-cardlist")))
        }
        for (c in Json.parseToJsonElement(fixture("briefs.json")).jsonArray) {
            val b = c.jsonObject.getValue("brief").jsonObject
            val brief = TextBrief(b.getValue("kind").jsonPrimitive.content, b.getValue("fields").jsonObject.mapValues { it.value.jsonPrimitive.content })
            assertNull(TextWire.briefProblem(brief) ?: TextWire.recipeProblem(brief))
        }
    }

    @Test fun `closeout F02 - a draft is named by its canonical try-1 key, whichever try delivered it`() {
        val t1 = "gen:cardlist:b.4bfe275481c2f14f562c8a41923ff89845b43248:9e61c82cd4fe1cdc:h0123456789abcdef01234567:1:1:std:t1#1"
        val t2 = t1.replace(":t1#", ":t2#")
        assertEquals(t1, TextWire.draftRef(t1)); assertEquals(t1, TextWire.draftRef(t2))
        assertTrue(TextWire.DRAFT_KEY.matches(t1)); assertFalse(TextWire.DRAFT_KEY.matches(t2))
        assertNull(TextWire.draftRef(t1.replace("gen:cardlist:", "gen:hero:"))); assertNull(TextWire.draftRef("$t1 "))
        val f = mapOf("title" to "Title", "media" to "game", "draftSha" to "0".repeat(64))
        assertNull(TextWire.recipeProblem(TextBrief("cardcheck", f + ("draftKey" to t1))))
        assertNotNull(TextWire.recipeProblem(TextBrief("cardcheck", f + ("draftKey" to t2))))
    }

    @Test fun `closeout F09 - the mock check's agreement always matches its tier, a COMMON entry that disagrees names RARE`() {
        val gw = MockGenGateway(MockGenGateway.Persist.Memory())
        val tiers = listOf("COMMON", "RARE", "VERY_RARE", "EPIC", "LEGENDARY", "DEITY")
        var disagreed = 0
        for (n in 0 until 200) {
            val entries = (0 until 6).map { i -> """{"name":"N$i","tier":"${if (i == 0) tiers[n % 6] else tiers[(n + i) % 4]}"}""" }
            val draft = """{"v":1,"entries":[${entries.joinToString(",")}]}"""
            val b = TextBrief("cardcheck", mapOf("title" to "Mock title $n", "media" to "game", "draftKey" to "x", "draftSha" to "0".repeat(64)))
            val d = Json.parseToJsonElement(draft).jsonObject.getValue("entries").jsonArray
            Json.parseToJsonElement(gw.mockCardCheck(b, draft)).jsonObject.getValue("verdicts").jsonArray.forEachIndexed { i, v ->
                val agree = v.jsonObject.getValue("agree").jsonPrimitive.content.toBoolean()
                assertEquals(agree, v.jsonObject.getValue("tier").jsonPrimitive.content == d[i].jsonObject.getValue("tier").jsonPrimitive.content)
                assertEquals(d[i].jsonObject.getValue("name"), v.jsonObject.getValue("name"))
                if (!agree) disagreed++
            }
        }
        assertTrue(disagreed > 0)
        val common = """{"v":1,"entries":[${(0 until 30).joinToString(",") { """{"name":"C$it","tier":"COMMON"}""" }}]}"""
        val b = TextBrief("cardcheck", mapOf("title" to "Mock title 0", "media" to "game", "draftKey" to "x", "draftSha" to "0".repeat(64)))
        val v = Json.parseToJsonElement(gw.mockCardCheck(b, common)).jsonObject.getValue("verdicts").jsonArray.map { it.jsonObject }
        assertTrue(v.any { it.getValue("agree").jsonPrimitive.content == "false" })
        assertTrue(v.filter { it.getValue("agree").jsonPrimitive.content == "false" }.all { it.getValue("tier").jsonPrimitive.content == "RARE" })
    }

    // ------------------------------------------------------------------ P6-01b (D695, D697): the story recipe, shared fixture

    @Test fun `story fixtures - hashes, targets, the exact mock answer and the refused briefs agree with the gateway`() {
        val f = Json.parseToJsonElement(listOf(File("../finance/fixtures/p6-01b/story.json"), File("finance/fixtures/p6-01b/story.json")).first { it.exists() }.readText()).jsonObject
        val gw = MockGenGateway(MockGenGateway.Persist.Memory())
        for (g in f.getValue("good").jsonArray) {
            val o = g.jsonObject
            val b = o.getValue("brief").jsonObject
            val brief = TextBrief(b.getValue("kind").jsonPrimitive.content, b.getValue("fields").jsonObject.mapValues { it.value.jsonPrimitive.content })
            assertNull(TextWire.briefProblem(brief)); assertNull(TextWire.recipeProblem(brief))
            assertEquals(o.getValue("hash").jsonPrimitive.content, TextWire.briefHash(brief))
            assertEquals(o.getValue("target").jsonPrimitive.content, TextWire.target(brief))
            assertEquals(o.getValue("mock").jsonPrimitive.content, gw.mockStory(brief))
        }
        for (b in f.getValue("bad").jsonArray) {
            val brief = TextBrief("story", b.jsonObject.mapValues { it.value.jsonPrimitive.content })
            assertTrue(b.toString(), TextWire.briefProblem(brief) != null || TextWire.recipeProblem(brief) != null)
        }
    }
}

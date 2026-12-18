package com.hobbies.tracker.story

import com.hobbies.tracker.generation.GenKeys
import com.hobbies.tracker.generation.MockGenGateway
import com.hobbies.tracker.generation.TextBrief
import com.hobbies.tracker.generation.TextQueue
import com.hobbies.tracker.generation.TextSink
import com.hobbies.tracker.generation.TextStore
import com.hobbies.tracker.generation.TextWire
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * P6-01b pilot (D699, D702): the D248 story pilot's 15 briefs are the briefs the PHONE builds ([PaidStoryWriter.brief])
 * on a synthetic story: the planner started from nothing on five invented titles, the free mock writer bringing invented
 * facts with its drafts (so later beats cite writer facts, F05), all through the real queued writer. The lab runner
 * (`finance/lab-p6-01b.mjs`, lab branch) sends exactly `finance/fixtures/p6-01b/pilot.json`; this test pins that file to
 * the phone's code. No real title, no owner data. To write the file again after a brief change:
 * `HOBBIES_WRITE_PILOT=1 ./gradlew testDebugUnitTest --tests '*PilotBriefsTest*'` (then the lab copy is refreshed too).
 */
class PilotBriefsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val t0 = 1_800_000_000_000L
    private var n = 0
    private fun mint(kind: String) = kind + "_" + "71" + "%030x".format(++n)
    private val titles = (1L..5L).map { 7100L + it }
    private val history = GenKeys.historyId(t0, 71L)
    private val gw = MockGenGateway(MockGenGateway.Persist.Memory())
    private var jobN = 0

    /** Invented canon a writer draft could bring (the G14 synthetic sample's style; no real title, no names of the owner's). */
    private val invented = listOf(
        "character" to "Morrow Vane: a ferryman who answers every question with another",
        "place" to "The Sunken Ford: a crossing whose stones sink a little with every step",
        "character" to "The toll-woman: keeps the crossroads fire and counts the dead lanterns",
        "object" to "The orchard key: a brass key as long as an arm that winds the clockwork trees",
        "place" to "The ninth bell: the smallest and oldest bell in the hill chapel",
        "character" to "The harbour master: a broad woman whose brother's coat came back with the tide",
        "event" to "The dimming: each winter more lanterns on the road go dark",
        "character" to "The orchard boy: winds the oldest tree so that his mother keeps breathing",
    )

    private fun build(): List<Pair<String, TextBrief>> {
        val q = TextQueue(TextStore.Memory(), gw, "com.hobbies.tracker.test", { history }, { 0L }, { t0 }, { "job_71" + "%030x".format(++jobN) })
        val t = StoryTries.OnFile(tmp.newFile().also { it.delete() })
        val inputs = StoryEngine.Inputs(emptyList(), emptyList(), 0, titles.map { Frontier(it, 1, 1000.0) }, titles, "Hero", "Companion", now = t0)
        var k = 0
        // Each delivered draft brings one invented fact (kind and text from [invented], in turn).
        fun withFact(body: String): String {
            val o = Json.parseToJsonElement(body).jsonObject
            val (kind, text) = invented[k++ % invented.size]
            return JsonObject(o + ("facts" to buildJsonArray { add(buildJsonObject { put("kind", kind); put("text", text) }) })).toString()
        }
        var s = StoryEngine.switchOn(StoryState(), t0)
        repeat(4) {
            runBlocking {
                PaidStoryWriter.prepare(q, s, t, PaidStoryWriter.MOCK_ROUTE, history)
                val jobs = PaidStoryWriter.byNode(q.jobs(), history)
                val base = StoryDesk.closeOrphans(s, PaidStoryWriter.Queued(jobs, s.tickets, t::jobs)::inFlight)
                s = StoryEngine.passStored(base, inputs, PaidStoryWriter.Queued(jobs, base.tickets, t::jobs), t, ::mint).state
                q.runOnce(TextSink { job, text, ours ->
                    if (!ours()) return@TextSink false
                    val r = PaidStoryWriter.receive(s, job, withFact(text), t.jobs(PaidStoryWriter.nodeOf(job.entitlementRef)!!), ::mint)
                    if (r.state != s) { assertNull(StoryRules.problem(r.state)); s = r.state }
                    r.handled
                }, only = PaidStoryWriter.sendable(s), dispatch = { j -> PaidStoryWriter.dispatchable(s, j, t::jobs, PaidStoryWriter.MOCK_ROUTE) })
            }
        }
        // Later beats as the planner adds them once reading moves on (StoryRules.plan, the planner's own record): main panels
        // citing the writer's facts, and side chapters that rely on a media position (their `reach`).
        val writerFacts = s.facts.filter { PaidStoryWriter.factSource(s, it) == PaidStoryWriter.FactSource.WRITER }.map { it.id }
        assertTrue("the writer's drafts brought facts in", writerFacts.size >= 4)
        val lastMain = s.nodes.filter { it.arc == StoryRules.MAIN }.maxBy { it.position }
        var pos = lastMain.position
        for (cite in listOf(writerFacts.take(1), writerFacts.drop(1).take(2), writerFacts.drop(3).take(3), writerFacts.takeLast(1))) {
            s = StoryRules.plan(s, Node(mint(StoryRules.NODE), StoryRules.MAIN, ++pos, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, facts = cite))
        }
        for ((i, reach) in listOf(12.5, 48.0, 230.25).withIndex()) {
            val item = titles[i]; val arc = StoryRules.titleArc(item)
            val p = s.nodes.filter { it.arc == arc }.maxOf { it.position } + 1
            s = StoryRules.plan(s, Node(mint(StoryRules.NODE), arc, p, "CHAPTER", StoryRules.CHAPTER, StoryRules.PLANNED, 1, media = MediaNeed(item, 1, reach)))
        }
        runBlocking { PaidStoryWriter.prepare(q, s, t, PaidStoryWriter.MOCK_ROUTE, history) }
        // Every request the queued writer planned (one per beat, each the exact brief of its beat): the distinct questions
        // first (fact-citing panels, then chapters), then beats whose bare brief repeats another's (same prompt, own key:
        // the pilot also sees how much one question varies).
        val jobs = runBlocking { q.jobs() }.filter { it.kind == PaidStoryWriter.KIND }
            .sortedWith(compareBy({ -it.brief.fields.keys.count { f -> Regex("f[0-9]").matches(f) } }, { it.brief.fields["form"] != "panels" },
                { it.brief.fields["arc"] }, { it.brief.fields.getValue("beat").toInt() }, { it.entitlementRef }))
        val seen = mutableSetOf<TextBrief>()
        val (first, again) = jobs.partition { seen.add(it.brief) }
        return (first + again).take(PILOT).map { it.entitlementRef to it.brief }
    }

    private fun json(bs: List<Pair<String, TextBrief>>) = buildJsonObject {
        put("note", "P6-01b pilot (D699 EUR 2 / 15 beats, D702): the 15 briefs the phone's PaidStoryWriter.brief builds on a synthetic story " +
            "(invented titles and facts, no owner data). Pinned by app PilotBriefsTest; sent by the lab runner finance/lab-p6-01b.mjs.")
        put("briefs", buildJsonArray {
            for ((ent, b) in bs) add(buildJsonObject {
                put("entitlement", ent)
                put("brief", buildJsonObject { put("kind", b.kind); put("v", b.v); put("fields", JsonObject(b.fields.mapValues { JsonPrimitive(it.value) })) })
                put("hash", TextWire.briefHash(b)); put("target", TextWire.target(b))
            })
        })
    }

    private fun file() = listOf(File("../finance/fixtures/p6-01b/pilot.json"), File("finance/fixtures/p6-01b/pilot.json")).firstOrNull { it.parentFile.isDirectory }!!

    @Test fun `pilot - the 15 lab briefs are exactly what the phone builds, valid, varied, and carry no name, title or id number`() {
        val pairs = build()
        val bs = pairs.map { it.second }
        assertEquals("one beat, one key", PILOT, pairs.map { it.first }.toSet().size)
        assertEquals(PILOT, bs.size)
        val pretty = Json { prettyPrint = true; prettyPrintIndent = " " }
        val text = pretty.encodeToString(JsonObject.serializer(), json(pairs)) + "\n"
        if (System.getenv("HOBBIES_WRITE_PILOT") == "1") file().writeText(text)
        assertEquals("pilot.json is the phone's briefs (write it again: see the class comment)", text, file().readText())
        for (b in bs) {
            assertNull(TextWire.briefProblem(b)); assertNull(TextWire.recipeProblem(b))
            for (v in b.fields.values) for (x in listOf("Hero", "Companion") + titles.map { it.toString() }) assertFalse("$x in a brief", v.contains(x))
        }
        // Varied: panels and chapters, main and side, beats citing the planner's sentence and writer facts.
        assertTrue(bs.any { it.fields["form"] == "panels" } && bs.any { it.fields["form"] == "chapter" })
        assertTrue(bs.any { it.fields["arc"] == "main" } && bs.any { it.fields["arc"] == "side" })
        val facts = bs.flatMap { b -> b.fields.filterKeys { Regex("f[0-9]").matches(it) }.values }
        assertTrue(facts.any { it.endsWith(PaidStoryWriter.PLANNER_WORDING) })
        assertTrue(facts.any { f -> invented.any { f.endsWith(it.second) } })
        assertTrue("mostly distinct questions", bs.toSet().size >= 10)
        // The fixture agrees with itself (hash and target), as the gateway reads it.
        val f = Json.parseToJsonElement(file().readText()).jsonObject.getValue("briefs").jsonArray
        for (e in f) {
            val o = e.jsonObject; val b = o.getValue("brief").jsonObject
            assertTrue(PaidStoryWriter.nodeOf(o.getValue("entitlement").jsonPrimitive.content) != null)
            val brief = TextBrief(b.getValue("kind").jsonPrimitive.content, b.getValue("fields").jsonObject.mapValues { it.value.jsonPrimitive.content })
            assertEquals(o.getValue("hash").jsonPrimitive.content, TextWire.briefHash(brief))
            assertEquals(o.getValue("target").jsonPrimitive.content, TextWire.target(brief))
        }
        assertTrue(f is JsonArray)
    }

    companion object { const val PILOT = 15 }
}

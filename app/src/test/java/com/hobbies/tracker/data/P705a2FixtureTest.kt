package com.hobbies.tracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/**
 * P7-05a2 (T6 show, T8, T9, T16 hobby time, T2 length filter): the shared web cases (test-fixtures/p7-05a/web-cases-2.json)
 * against the phone's real rules: [Durations] (whole, left, episodes, fmt, text), [Progress.fraction],
 * [WhatNow.almostDone], [WhatNow.rank], [WhatNow.quickPick], [Suggest.story], [WhatNow.stepNeed], [LibraryQuery] length
 * filter and sort, and [Wellbeing.summary] / bestMoment / highlights. The web runs the same file in scripts/web-parity-check.mjs.
 */
class P705a2FixtureTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val root = Json.parseToJsonElement(fixture("p7-05a/web-cases-2.json")).jsonObject
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
    private val zone = ZoneId.of(root["tz"]!!.jsonPrimitive.content)

    /** One world: titles, sessions, its "now" and its cases. The top level is the main world; `worlds` holds the boundary worlds. */
    private inner class World(val o: JsonObject, val name: String, val now: Long) {
        val items = o["items"]!!.jsonArray.map { json.decodeFromJsonElement(Item.serializer(), it) }
        val logs = o["logs"]!!.jsonArray.map { json.decodeFromJsonElement(LogEntry.serializer(), it) }
        val byId = items.associateBy { it.id }
        fun cases(key: String) = o[key]?.jsonArray ?: JsonArray(emptyList())
    }
    private val worlds = listOf(World(root, "main", root["whatnow"]!!.jsonArray.first().jsonObject["now"]!!.jsonPrimitive.long)) +
        root["worlds"]!!.jsonArray.map { it.jsonObject.let { w -> World(w, w["name"]!!.jsonPrimitive.content, w["now"]!!.jsonPrimitive.long) } }
    private var saved: TimeZone? = null

    // Suggest.pick reads the system zone: the fixture's zone during these tests.
    @Before fun zoneOn() { saved = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone(zone)) }
    @After fun zoneOff() { saved?.let { TimeZone.setDefault(it) } }

    private fun JsonElement?.isNull() = this == null || this is JsonNull
    private fun span(e: JsonElement?): Span? = if (e.isNull()) null else e!!.jsonObject.let { Span(it["minutes"]!!.jsonPrimitive.int, it["low"]!!.jsonPrimitive.int, it["high"]!!.jsonPrimitive.int) }
    private fun intOrNull(e: JsonElement?): Int? = if (e.isNull()) null else e!!.jsonPrimitive.int
    private fun strings(e: JsonElement?) = e?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()

    @Test fun lengthsAgree() {
        var n = 0
        for (wd in worlds) {
        val now = wd.now; val items = wd.items; val byId = wd.byId
        for (c in wd.cases("lengths")) {
            val o = c.jsonObject
            val i = byId[o["id"]!!.jsonPrimitive.long]!!
            val w = Durations.whole(i, now)
            val ew = o["whole"]
            if (ew.isNull()) assertEquals("whole ${i.title}", null, w)
            else {
                val e = ew!!.jsonObject
                assertEquals("whole span ${i.title}", span(e["whole"]), w!!.whole)
                assertEquals("source ${i.title}", e["source"]!!.jsonPrimitive.content, w.source)
                assertEquals("confidence ${i.title}", e["confidence"]!!.jsonPrimitive.content, w.confidence.name)
                assertEquals("flags ${i.title}", listOf("manual", "stale", "ongoing", "soFar").map { e[it]!!.jsonPrimitive.boolean }, listOf(w.manual, w.stale, w.ongoing, w.soFar))
            }
            val l = Durations.left(i, now)
            val el = o["left"]!!.jsonObject
            assertEquals("left ${i.title}", listOf("left", "season", "series", "catchUp").map { span(el[it]) }, listOf(l.left, l.season, l.series, l.catchUp))
            assertEquals("past ${i.title}", el["pastEstimate"]!!.jsonPrimitive.boolean, l.pastEstimate)
            assertEquals("left text ${i.title}", el["text"]?.takeIf { !it.isNull() }?.jsonPrimitive?.content, l.left?.let { Durations.text(it) })
            o["episodes"]?.takeIf { !it.isNull() }?.jsonObject?.let { e ->
                val ep = Durations.episodes(i, w)
                assertEquals("episodes ${i.title}", listOf(intOrNull(e["season"]), intOrNull(e["series"]), intOrNull(e["catchUp"])), listOf(ep.season, ep.series, ep.catchUp))
            }
            assertEquals("group ${i.title}", o["group"]!!.jsonPrimitive.content, LibraryQuery.length(i).name)
            assertEquals("fraction ${i.title}", o["fraction"]?.takeIf { !it.isNull() }?.jsonPrimitive?.double, Progress.fraction(i)?.toDouble())
            assertEquals("almost ${i.title}", o["almostDone"]?.takeIf { !it.isNull() }?.jsonPrimitive?.content, WhatNow.almostDone(i, now))
            val lines = LengthText.of(i, wd.logs, now, zone)
            val el2 = o["lines"]!!.jsonObject
            assertEquals("lines ${i.title}", listOf(el2["length"]!!.jsonPrimitive.content, el2["source"]?.takeIf { !it.isNull() }?.jsonPrimitive?.content), listOf(lines.length, lines.source))
            assertEquals("left lines ${i.title}", strings(el2["left"]), lines.left)
            n++
        }
        for (c in wd.cases("library")) {
            val f = c.jsonObject["filter"]!!.jsonObject
            val filter = LibraryQuery.Filter(lengths = strings(f["lengths"]).map { LibraryQuery.Length.valueOf(it) }.toSet(),
                sort = f["sort"]?.jsonPrimitive?.content?.let { LibraryQuery.Sort.valueOf(it) } ?: LibraryQuery.Sort.SMART)
            assertEquals("library ${wd.name} $f", c.jsonObject["ids"]!!.jsonArray.map { it.jsonPrimitive.long }, LibraryQuery.apply(items, filter).map { it.id })
        }
        for (c in wd.cases("steps")) {
            val i = byId[c.jsonObject["id"]!!.jsonPrimitive.long]!!
            assertEquals("story ${i.title}", c.jsonObject["story"]!!.jsonPrimitive.content, Suggest.story(i))
            assertEquals("step ${i.title}", c.jsonObject["stepNeed"]!!.jsonPrimitive.int, WhatNow.stepNeed(i))
        }
        }
        assertTrue(n >= 60)
        for (c in root["fmt"]!!.jsonArray) assertEquals(c.jsonObject["fmt"]!!.jsonPrimitive.content, Durations.fmt(c.jsonObject["m"]!!.jsonPrimitive.int))
    }

    private fun ask(o: JsonObject) = WhatNow.Ask(
        time = o["time"]?.jsonPrimitive?.content?.let { WhatNow.Time.valueOf(it) },
        mood = o["mood"]?.jsonPrimitive?.content?.let { WhatNow.Mood.valueOf(it) },
    )
    private fun moments(e: JsonElement?) = strings(e).map { Moment.valueOf(it) }.toSet()

    @Test fun whatNowAgrees() {
        var n = 0
        for (wd in worlds) {
        val items = wd.items; val logs = wd.logs
        for (c in wd.cases("whatnow")) {
            val o = c.jsonObject
            val now = o["now"]!!.jsonPrimitive.long
            val r = WhatNow.rank(items, logs, ask(o["ask"]!!.jsonObject), LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone), now, zone,
                moments(o["hidden"]), intOrNull(o["bedtime"]))
            val want = o["ranked"]!!.jsonArray.map { it.jsonObject }
            assertEquals("ids $o", want.map { it["id"]!!.jsonPrimitive.long }, r.map { it.item.id })
            want.zip(r).forEach { (e, g) ->
                assertEquals("score $o", e["score"]!!.jsonPrimitive.double, g.score, 1e-9)
                assertEquals("reasons $o", strings(e["reasons"]), g.reasons)
            }
            n++
        }
        for (c in wd.cases("quick")) {
            val o = c.jsonObject
            val now = o["now"]!!.jsonPrimitive.long
            val p = WhatNow.quickPick(items, logs, o["smart"]!!.jsonPrimitive.boolean, moments(o["out"]), intOrNull(o["bedtime"]),
                LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone), now, zone)
            val e = o["pick"]?.takeIf { !it.isNull() }?.jsonObject
            assertEquals("pick $o", e?.get("moment")?.jsonPrimitive?.content, p?.moment?.name)
            assertEquals("reason $o", e?.get("reason")?.jsonPrimitive?.content, p?.reason)
            assertEquals("learned $o", e?.get("learned")?.jsonPrimitive?.boolean, p?.learned)
        }
        }
        assertTrue(n >= 600)
    }

    @Test fun statsAgree() {
        var n = 0
        for (wd in worlds) {
        val now = wd.now; val items = wd.items; val logs = wd.logs
        for (c in wd.cases("stats")) {
            val o = c.jsonObject
            val p = Wellbeing.Period.valueOf(o["period"]!!.jsonPrimitive.content)
            val today = LocalDate.parse(o["today"]!!.jsonPrimitive.content)
            val s = Wellbeing.summary(p, items, logs, today, zone, now)
            val e = o["summary"]!!.jsonObject
            assertEquals("range $p $today", strings(e["range"]), listOf(s.range.start.toString(), s.range.endInclusive.toString()))
            val t = e["time"]!!.jsonObject
            assertEquals("time $p $today", listOf(t["timed"]!!.jsonPrimitive.int, t["estimated"]!!.jsonPrimitive.int), listOf(s.time.timed, s.time.estimated))
            assertEquals("days $p $today", listOf(e["activeDays"]!!.jsonPrimitive.int, e["daysSoFar"]!!.jsonPrimitive.int, e["finished"]!!.jsonPrimitive.int), listOf(s.activeDays, s.daysSoFar, s.finished))
            assertEquals("per moment $p $today", e["perMoment"]!!.jsonObject.mapValues { it.value.jsonPrimitive.int }, s.perMoment.mapKeys { it.key.name })
            assertEquals("top $p $today", e["topTitles"]!!.jsonArray.map { it.jsonObject.let { x -> "${x["itemId"]!!.jsonPrimitive.content}:${x["title"]!!.jsonPrimitive.content}:${x["moment"]!!.jsonPrimitive.content}:${x["minutes"]!!.jsonPrimitive.int}" } },
                s.topTitles.map { "${it.itemId}:${it.title}:${it.moment.name}:${it.minutes}" })
            val inRange = logs.filter { it.at <= now && Wellbeing.dayOf(it.at, zone) in s.range }
            assertEquals("best $p $today", e["bestMoment"]?.takeIf { !it.isNull() }?.jsonPrimitive?.content, Wellbeing.bestMoment(inRange, zone)?.name)
            assertEquals("highlights $p $today", strings(e["highlights"]), Wellbeing.highlights(items, inRange, s.range, zone, now = now))
            assertEquals("line ${wd.name} $p $today", o["line"]!!.jsonPrimitive.content, Wellbeing.timeLine(s.time))
            n++
        }
        }
        assertTrue(n >= 60)
    }
}

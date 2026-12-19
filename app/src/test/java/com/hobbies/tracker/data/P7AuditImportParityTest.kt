package com.hobbies.tracker.data

import com.hobbies.tracker.ui.screens.hallOfFame
import com.hobbies.tracker.ui.screens.hallOfFameAverage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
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
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * Phase 7 audit F02 (D782): imported history (P7-08, D720) counts the same on the phone, the web and Claude. The shared
 * cases (test-fixtures/p7-audit/import-parity.json: dormant, woken, imported-finished, rated and damaged-marker titles)
 * hold the phone's answers: achievement values and unlocks ([Snapshot], [Achievements]), the Hall of fame (every finished
 * title, imported ones too) and the Stats finishes and highlights per period ([Wellbeing.summary], [Wellbeing.highlights]).
 * The web and the connector run the same file in scripts/web-parity-check.mjs.
 */
class P7AuditImportParityTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val root = Json.parseToJsonElement(fixture("p7-audit/import-parity.json")).jsonObject
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
    private val zone = ZoneId.of(root["tz"]!!.jsonPrimitive.content)
    private val now = root["now"]!!.jsonPrimitive.long
    private var saved: TimeZone? = null

    @Before fun zoneOn() { saved = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone(zone)) }
    @After fun zoneOff() { saved?.let { TimeZone.setDefault(it) } }

    private val worlds get() = root["worlds"]!!.jsonArray.map { it.jsonObject }
    private fun items(w: JsonObject) = w["items"]!!.jsonArray.map { json.decodeFromJsonElement(Item.serializer(), it) }
    private fun logs(w: JsonObject) = w["logs"]!!.jsonArray.map { json.decodeFromJsonElement(LogEntry.serializer(), it) }

    @Test fun markersAreReadAsIntended() {
        val all = items(worlds.first()).associateBy { it.id }
        // The made-up markers are whole and valid, except title 5's (damaged on purpose).
        for (id in listOf(1L, 2, 3, 4, 7, 8, 9)) assertTrue("marker $id", com.hobbies.tracker.importx.Imports.baseOf(all[id]!!) != null)
        assertTrue("damaged marker", com.hobbies.tracker.importx.Imports.isImported(all[5]!!) && com.hobbies.tracker.importx.Imports.baseOf(all[5]!!) == null)
    }

    @Test fun achievementsAgree() {
        val from = Achievements.all.associate { it.id to it }
        for (w in worlds) {
            val name = w["name"]!!.jsonPrimitive.content
            val s = Snapshot(items(w), logs(w))
            val v = w["values"]!!.jsonObject
            assertEquals("$name finished", v["finished"]!!.jsonPrimitive.int, s.finished())
            assertEquals("$name finished audiobooks", v["finishedAudiobook"]!!.jsonPrimitive.int, s.finished(MediaType.AUDIOBOOK))
            assertEquals("$name finished ebooks", v["finishedEbook"]!!.jsonPrimitive.int, s.finished(MediaType.EBOOK))
            assertEquals("$name rated", v["rated"]!!.jsonPrimitive.int, s.rated())
            for ((id, e) in w["unlocked"]!!.jsonObject) {
                val a = from[id]!!
                assertEquals("$name $id", e.jsonPrimitive.boolean, a.value(s) >= a.target)
            }
        }
    }

    @Test fun hallOfFameKeepsImportedFinishes() {
        for (w in worlds) {
            val name = w["name"]!!.jsonPrimitive.content
            val done = hallOfFame(items(w), null)
            val f = w["fame"]!!.jsonObject
            assertEquals("$name ids", f["ids"]!!.jsonArray.map { it.jsonPrimitive.long }, done.map { it.id })
            assertEquals("$name line", f["line"]!!.jsonPrimitive.content, "${done.size} finished" + (hallOfFameAverage(done)?.let { " · average ${"%.1f".format(it)}★" } ?: ""))
        }
    }

    @Test fun statsAgree() {
        var n = 0
        for (w in worlds) {
            val name = w["name"]!!.jsonPrimitive.content
            val items = items(w); val logs = logs(w)
            for (c in w["stats"]!!.jsonArray.map { it.jsonObject }) {
                val p = Wellbeing.Period.valueOf(c["period"]!!.jsonPrimitive.content)
                val s = Wellbeing.summary(p, items, logs, LocalDate.parse(c["today"]!!.jsonPrimitive.content), zone, now)
                assertEquals("$name $p finished", c["finished"]!!.jsonPrimitive.int, s.finished)
                val inRange = logs.filter { it.at <= now && Wellbeing.dayOf(it.at, zone) in s.range }
                assertEquals("$name $p highlights", c["highlights"]!!.jsonArray.map { it.jsonPrimitive.content }, Wellbeing.highlights(items, inRange, s.range, zone, now = now))
                n++
            }
        }
        assertEquals(8, n)
    }
}

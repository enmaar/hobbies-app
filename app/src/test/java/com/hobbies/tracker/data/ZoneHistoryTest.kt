package com.hobbies.tracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/**
 * B04b #24: the phone answers the shared zone-history cases (test-fixtures/b04b/zone-history.json, computed
 * independently in Python) exactly as the web and Claude do (scripts/day-rules-check.mjs): which zone a moment belongs
 * to after travelling, its game day, and the daily goal over logs from the phone, the web and Claude.
 */
class ZoneHistoryTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val fx = Json.parseToJsonElement(fixture("b04b/zone-history.json")).jsonObject

    private fun marks(e: kotlinx.serialization.json.JsonElement) = e.jsonArray.map { ZoneMark(it.jsonObject["from"]!!.jsonPrimitive.long, it.jsonObject["zone"]!!.jsonPrimitive.content) }

    @Test fun b04b_24_zoneHistoryCasesAgreeWithTheWebAndClaude() {
        val cases = fx["cases"]!!.jsonArray
        for (c in cases.map { it.jsonObject }) {
            val clock = DayClock(marks(c["zones"]!!), 0L, ZoneId.of(c["fallback"]!!.jsonPrimitive.content))
            val at = c["at"]!!.jsonPrimitive.long
            val name = c["name"]!!.jsonPrimitive.content
            assertEquals(name, c["zone"]!!.jsonPrimitive.content, clock.zoneAt(at).id)
            assertEquals(name, c["gameDay"]!!.jsonPrimitive.content, clock.gameDay(at).toString())
        }
        assertEquals(10, cases.size)
    }

    @Test fun b04b_24_dailyGoalOverLogsFromEveryClientUsesTheZoneOfEachMoment() {
        val g = fx["goal"]!!.jsonObject
        val clock = DayClock(marks(g["zones"]!!), 0L, ZoneId.of(g["fallback"]!!.jsonPrimitive.content))
        val now = g["now"]!!.jsonPrimitive.long
        val logs = g["logs"]!!.jsonArray.mapIndexed { i, e ->
            val o = e.jsonObject
            LogEntry(i + 1L, 1, Moment.valueOf(o["moment"]!!.jsonPrimitive.content), MediaType.MANGA, o["at"]!!.jsonPrimitive.long, 6, 1.0, "PLUS")
        }
        val today = clock.gameDay(now)
        assertEquals(g["momentsToday"]!!.jsonPrimitive.content.toInt(), ProgressRules.momentsToday(logs) { clock.gameDay(it) == today })
    }
}

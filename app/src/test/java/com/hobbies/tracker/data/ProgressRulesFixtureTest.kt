package com.hobbies.tracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * B04a #29: the shared progression cases (test-fixtures/b04a/progression-rules.json) run against the phone's real rules
 * ([ProgressRules], used by [ProgressOps] and so by every +1, timer, sync, finish and Undo). The web version and the Claude
 * connector run the same file in scripts/progression-check.mjs (CI step "Progression rules ...").
 */
class ProgressRulesFixtureTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val json = Json { ignoreUnknownKeys = true }
    private fun item(e: JsonElement) = json.decodeFromJsonElement(Item.serializer(), e)
    private fun log(e: JsonObject) = LogEntry(
        itemId = e["itemId"]!!.jsonPrimitive.long, moment = Moment.valueOf(e["moment"]!!.jsonPrimitive.content),
        type = MediaType.valueOf(e["type"]!!.jsonPrimitive.content), at = e["at"]!!.jsonPrimitive.long,
        minutes = e["minutes"]!!.jsonPrimitive.int, units = e["units"]!!.jsonPrimitive.double, kind = e["kind"]!!.jsonPrimitive.content,
    )
    private fun dbl(e: JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.double

    @Test fun b04a_29_sharedCasesOnThePhone() {
        val root = json.parseToJsonElement(fixture("b04a/progression-rules.json")).jsonObject
        val cases = root["cases"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 50)
        var ran = 0
        for (c in cases) {
            val name = c["name"]!!.jsonPrimitive.content
            if (c["clients"]!!.jsonArray.none { it.jsonPrimitive.content == "android" }) continue
            ran++
            val now = c["now"]!!.jsonPrimitive.long
            val p = c["params"]!!.jsonObject
            val e = c["expect"]!!.jsonObject
            val action = c["action"]!!.jsonPrimitive.content
            when (action) {
                "nextAfterFinish" -> {
                    val got = ProgressRules.nextAfterFinish(item(c["item"]!!), p["items"]!!.jsonArray.map { item(it) }, p["promote"]!!.jsonPrimitive.boolean, now)
                    val want = e["next"]!!.let { if (it is JsonNull) null else item(it) }
                    assertEquals(name, want, got)
                    continue
                }
                "promotesOnFinish" -> {
                    e["promotes"]!!.jsonObject.forEach { (m, v) -> assertEquals("$name $m", v.jsonPrimitive.boolean, ProgressRules.promotesOnFinish(Moment.valueOf(m))) }
                    continue
                }
                "momentsToday" -> {
                    val z = ZoneId.of(p["zone"]!!.jsonPrimitive.content)
                    val logs = p["logs"]!!.jsonArray.map { log(it.jsonObject) }
                    val today = DayRules.gameDay(now, z)
                    assertEquals(name, e["moments"]!!.jsonPrimitive.int, ProgressRules.momentsToday(logs) { DayRules.gameDay(it, z) == today })
                    continue
                }
            }
            val cur = item(c["item"]!!)
            val plan = when (action) {
                "plus" -> ProgressRules.plus(cur, dbl(p["amount"]), now, dbl(p["reportedMinutes"]))
                "finish" -> ProgressRules.finish(cur, now)
                "timer" -> ProgressRules.timer(cur, p["minutes"]!!.jsonPrimitive.int, now)
                "sync" -> ProgressRules.sync(item(p["old"]!!), item(p["new"]!!), cur, p["minutes"]!!.jsonPrimitive.int, p["units"]!!.jsonPrimitive.double, now)
                "undo" -> {
                    val after = p["after"]!!.let { if (it is JsonNull) null else item(it) }
                    ProgressRules.undo(cur, UndoData(item(p["before"]!!), 1, after), logExists = true)
                }
                else -> error("unknown action $action in $name")
            }
            val refused = e["refused"]?.jsonPrimitive?.contentOrNull
            if (refused != null) {
                assertTrue("$name: expected $refused, got $plan", plan is ProgressRules.Plan.Refuse && plan.reason.name == refused)
                continue
            }
            assertTrue("$name: expected a change, got $plan", plan is ProgressRules.Plan.Apply)
            plan as ProgressRules.Plan.Apply
            assertEquals(name, item(e["item"]!!), plan.after)
            val wantLog = e["log"]!!.let { if (it is JsonNull) null else log(it.jsonObject) }
            assertEquals(name, wantLog, plan.log)
            assertEquals(name, e["reachedEnd"]!!.jsonPrimitive.boolean, plan.reachedEnd)
        }
        assertEquals("every case marked android ran", cases.count { c -> c["clients"]!!.jsonArray.any { it.jsonPrimitive.content == "android" } }, ran)
    }
}

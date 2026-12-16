package com.hobbies.tracker.data

import com.hobbies.tracker.cloud.CloudRows
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7-05b (Wave B, D465-D468): the shared cases (test-fixtures/p7-05b/cases.json, written from web/opsb.js) against the
 * phone's REAL rules: [ProgressRules.undo] (Undo of a +1), the outbox SET replay ([ProgressFields.applyTo], as
 * cloud/OpReplay.kt), [LengthEstimate.manual] / [LengthEstimate.clearManual], and [CloudRows.itemOf] for the length shape
 * check (every length the web accepts is read by the phone as the same value). The web runs the same file in
 * scripts/web-parity-check.mjs.
 */
class P705bFixtureTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val root = Json.parseToJsonElement(fixture("p7-05b/cases.json")).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonElement?.isNull() = this == null || this is JsonNull
    private fun item(e: JsonElement?): Item? = if (e.isNull()) null else json.decodeFromJsonElement(Item.serializer(), e!!)
    private fun length(e: JsonElement?): LengthEstimate? = if (e.isNull()) null else json.decodeFromJsonElement(LengthEstimate.serializer(), e!!)
    private fun cases(key: String) = root[key]!!.jsonArray.map { it.jsonObject }

    @Test fun undoAgrees() {
        val list = cases("undo"); assertTrue(list.size >= 8)
        for (c in list) {
            val name = c["name"]!!.jsonPrimitive.content
            val p = ProgressRules.undo(item(c["cur"]), UndoData(item(c["before"])!!, 1, item(c["after"])), c["logLive"]!!.jsonPrimitive.boolean)
            val want = c["expect"]!!.jsonObject
            if (want.containsKey("refused")) assertEquals(name, ProgressRules.Plan.Refuse(ProgressRules.Reason.valueOf(want["refused"]!!.jsonPrimitive.content)), p)
            else assertEquals(name, item(want["after"]), (p as ProgressRules.Plan.Apply).after)
        }
    }

    @Test fun correctionAgrees() {
        for (c in cases("set")) assertEquals(c["name"]!!.jsonPrimitive.content, item(c["expect"]), ProgressFields.of(item(c["set"])!!).applyTo(item(c["cur"])!!))
    }

    @Test fun ownLengthAgrees() {
        for (c in cases("lengths")) {
            val got = LengthEstimate.manual(c["minutes"]!!.jsonPrimitive.int, c["now"]!!.jsonPrimitive.long, length(c["prev"]))
            assertEquals(c["name"]!!.jsonPrimitive.content, length(c["expect"]), got)
        }
        for (c in cases("clears")) assertEquals(c["name"]!!.jsonPrimitive.content, length(c["expect"]), LengthEstimate.clearManual(length(c["cur"])))
    }

    /** Every length the web would write is read by the phone, as exactly that value; a length the phone can't read is refused by the web. */
    @Test fun lengthShapeIsSafe() {
        val base = cases("undo").first()["before"]!!.jsonObject
        var accepted = 0
        var refusedUnreadable = 0
        for (c in cases("shapes")) {
            val name = c["name"]!!.jsonPrimitive.content
            val row = JsonObject(base + ("length" to c["value"]!!))
            val read = CloudRows.itemOf(row, 7001)
            if (c["ok"]!!.jsonPrimitive.boolean) {
                accepted++
                assertNotNull(name, read)
                assertEquals(name, length(c["value"]), read!!.length)
            } else if (read == null) refusedUnreadable++
        }
        // Both directions are exercised: shapes the phone reads are accepted, and shapes it can't read are refused.
        assertTrue(accepted >= 3)
        assertTrue(refusedUnreadable >= 3)
    }

    /**
     * ChatGPT closeout F05: correction numbers at the edges. Every correction the web accepts is read by the phone as exactly
     * that title; every one the phone can't read is refused by the web (the web may refuse a little more, never less).
     */
    @Test fun progressShapeIsSafe() {
        var accepted = 0
        var refusedUnreadable = 0
        for (c in cases("progress")) {
            val name = c["name"]!!.jsonPrimitive.content
            val read = CloudRows.itemOf(c["row"]!!, 7001)
            if (c["ok"]!!.jsonPrimitive.boolean) {
                accepted++
                assertNotNull(name, read)
                assertEquals(name, item(c["row"]), read)
            } else if (read == null) refusedUnreadable++
        }
        assertTrue(accepted >= 5)
        assertTrue(refusedUnreadable >= 5)
    }
}

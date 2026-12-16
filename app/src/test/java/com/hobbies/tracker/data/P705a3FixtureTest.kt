package com.hobbies.tracker.data

import com.hobbies.tracker.cloud.CloudRows
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7-05a3 (T7 write, T23): the shared web cases (test-fixtures/p7-05a/web-cases-3.json) against the phone's real rules:
 * [Tags.encode], [Tags.withTags], [Tags.toggle], and the number and `id` a title or session row is read with
 * ([CloudRows.rowNumber], then [CloudRows.itemOf] / [CloudRows.logOf], which take the id from the row key). The web runs
 * the same file in scripts/web-parity-check.mjs.
 */
class P705a3FixtureTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val root = Json.parseToJsonElement(fixture("p7-05a/web-cases-3.json")).jsonObject
    private fun strs(e: kotlinx.serialization.json.JsonElement?) = e!!.jsonArray.map { it.jsonPrimitive.content }
    private fun textOrNull(e: kotlinx.serialization.json.JsonElement?) = if (e == null || e is JsonNull) null else e.jsonPrimitive.content
    private fun item(stored: String?) = Item(title = "Made-up title", type = MediaType.GAME, moment = Moment.DECK, tags = stored)

    @Test fun tagsAgree() {
        var n = 0
        for (c in root["encode"]!!.jsonArray) { val o = c.jsonObject; assertEquals("encode $o", o["encoded"]!!.jsonPrimitive.content, Tags.encode(strs(o["tags"]))); n++ }
        for (c in root["withTags"]!!.jsonArray) {
            val o = c.jsonObject
            assertEquals("withTags $o", textOrNull(o["result"]), Tags.withTags(item(textOrNull(o["stored"])), strs(o["tags"])).tags); n++
        }
        for (c in root["toggle"]!!.jsonArray) {
            val o = c.jsonObject
            assertEquals("toggle $o", textOrNull(o["result"]), Tags.toggle(item(textOrNull(o["stored"])), o["tag"]!!.jsonPrimitive.content).tags); n++
        }
        assertTrue(n >= 40)
    }

    @Test fun rowIdsAgree() {
        var n = 0
        for (c in root["rows"]!!.jsonArray) {
            val o = c.jsonObject
            val kind = o["kind"]!!.jsonPrimitive.content; val key = o["key"]!!.jsonPrimitive.content; val data = o["data"]!!
            val number = CloudRows.rowNumber(kind, key, data, false)
            assertEquals("number $o", o["number"]!!.jsonPrimitive.longOrNull, number)
            val id = number?.let { if (kind == "item") CloudRows.itemOf(data, it)?.id else CloudRows.logOf(data, it)?.id }
            // The web shows and changes a readable row by its number; the phone reads the same number from the key, also
            // for a row stored with `"id": null` (ChatGPT closeout F06, D455). The one difference left: a session that names
            // no title (`itemId` missing or null) is listed by the web under "a deleted title", while this phone can't keep
            // a session without a title and sets it aside (CloudRows.sessionWithoutTitle; never decoded with a made-up title).
            if (number != null && CloudRows.sessionWithoutTitle(kind, data)) {
                assertEquals("phone sets it aside $o", null, id)
                assertEquals("web id $o", number, o["id"]!!.jsonPrimitive.longOrNull)
            } else assertEquals("id $o", o["id"]!!.jsonPrimitive.longOrNull, id)
            n++
        }
        assertTrue(n >= 12)
    }
}

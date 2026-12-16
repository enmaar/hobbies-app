package com.hobbies.tracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7-05a (T1-T4, T7 read, T13): the shared web cases (test-fixtures/p7-05a/web-cases.json) against the phone's real rules:
 * the look and Home order ([UiPrefs.fromSyncFields] of a complete settings row, [HomeOrder.visible]), the Library
 * ([LibraryQuery.apply]), the duplicate check ([QuickAddRules.sameTitle], [QuickAddRules.norm]), tags ([Tags.parse]) and
 * moving a set-aside title back ([PlaceRules.move]). The web runs the same file in scripts/web-parity-check.mjs.
 */
class P705aFixtureTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val root = Json.parseToJsonElement(fixture("p7-05a/web-cases.json")).jsonObject
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    /** The fixture uses the web names; the phone calls the current pick NOW. */
    private fun place(name: String): Place = if (name == "ACTIVE") Place.NOW else Place.valueOf(name)
    private fun strings(e: kotlinx.serialization.json.JsonElement?) = e?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
    private fun item(o: JsonObject): Item = json.decodeFromJsonElement(Item.serializer(), o)

    @Test fun lookAndHomeOrderAgree() {
        var n = 0
        for (c in root["look"]!!.jsonArray) {
            val o = c.jsonObject
            val ui = UiPrefs.fromSyncFields(o["prefs"]!!.jsonObject, UiPrefs(), complete = true)
            val e = o["ui"]!!.jsonObject
            val got = mapOf(
                "density" to ui.density, "textSize" to ui.textSize, "covers" to ui.covers.toString(), "motion" to ui.motion,
                "holo" to ui.holo, "accent" to ui.accent, "startTab" to ui.startTab, "homeOrder" to ui.homeOrder,
                "momentOrder" to ui.momentOrder.joinToString(","), "hidden" to ui.hidden.joinToString(","),
                "smartWhatNow" to ui.smartWhatNow.toString(), "kobo" to ui.kobo.toString(),
            )
            val want = got.keys.associateWith { k -> e[k]!!.let { v -> if (k == "momentOrder" || k == "hidden") strings(v).joinToString(",") else v.jsonPrimitive.content } }
            assertEquals("look of ${o["prefs"]}", want, got)
            val rec = o["recommended"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content?.let { Moment.valueOf(it) }
            assertEquals("visible of ${o["prefs"]}", strings(o["visible"]), HomeOrder.visible(ui, rec).map { it.name })
            n++
        }
        assertTrue(n >= 10)
    }

    @Test fun libraryAgrees() {
        val lib = root["library"]!!.jsonObject
        val items = lib["items"]!!.jsonArray.map { item(it.jsonObject) }
        var n = 0
        for (c in lib["cases"]!!.jsonArray) {
            val f = c.jsonObject["filter"]!!.jsonObject
            val filter = LibraryQuery.Filter(
                text = f["text"]?.jsonPrimitive?.content ?: "",
                moment = f["moment"]?.jsonPrimitive?.content?.let { Moment.valueOf(it) },
                places = strings(f["places"]).map { place(it) }.toSet(),
                types = strings(f["types"]).map { MediaType.valueOf(it) }.toSet(),
                platforms = strings(f["platforms"]).toSet(),
                favoritesOnly = f["favoritesOnly"]?.jsonPrimitive?.booleanOrNull ?: false,
                sort = f["sort"]?.jsonPrimitive?.content?.let { LibraryQuery.Sort.valueOf(it) } ?: LibraryQuery.Sort.SMART,
                tags = strings(f["tags"]).toSet(),
            )
            val want = c.jsonObject["ids"]!!.jsonArray.map { it.jsonPrimitive.long }
            assertEquals("library $f", want, LibraryQuery.apply(items, filter).map { it.id })
            n++
        }
        assertTrue(n >= 20)
        assertEquals("platforms", strings(lib["platforms"]), LibraryQuery.platforms(items))
    }

    @Test fun duplicatesAndTagsAgree() {
        for (c in root["sameTitle"]!!.jsonArray) {
            val o = c.jsonObject
            assertEquals("same $o", o["same"]!!.jsonPrimitive.boolean, QuickAddRules.sameTitle(o["a"]!!.jsonPrimitive.content, o["b"]!!.jsonPrimitive.content))
        }
        for (c in root["norm"]!!.jsonArray) {
            val o = c.jsonObject
            assertEquals("norm $o", o["norm"]!!.jsonPrimitive.content, QuickAddRules.norm(o["s"]!!.jsonPrimitive.content))
        }
        for (c in root["tags"]!!.jsonArray) {
            val o = c.jsonObject
            val stored = o["stored"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull
            assertEquals("tags $o", strings(o["parsed"]), Tags.parse(stored))
        }
    }

    @Test fun backToUpNextAgrees() {
        val items = root["library"]!!.jsonObject["items"]!!.jsonArray.map { item(it.jsonObject) }
        var n = 0
        for (c in root["backToUpNext"]!!.jsonArray) {
            val o = c.jsonObject
            val id = o["id"]!!.jsonPrimitive.long
            val i = items.first { it.id == id }
            val moved = PlaceRules.move(items.filter { it.moment == i.moment }, id, Place.UP_NEXT, 0L, o["top"]!!.jsonPrimitive.boolean).single()
            val e = o["expect"]!!.jsonObject
            assertEquals(Status.valueOf(e["status"]!!.jsonPrimitive.content), moved.status)
            assertEquals(e["shelf"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content, moved.shelf)
            assertEquals(e["queueOrder"]!!.jsonPrimitive.int, moved.queueOrder)
            assertEquals(null, moved.finishedAt)
            n++
        }
        assertTrue(n >= 4)
    }
}

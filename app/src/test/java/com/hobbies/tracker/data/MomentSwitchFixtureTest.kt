package com.hobbies.tracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4-03 (D102/D104): the shared eligibility cases (test-fixtures/p4-03/eligibility-cases.json) against the phone's real
 * rules ([Item.place], [Item.setAside], [MomentSwitch.refuses]). The web (web/places.js) and the Claude connector
 * (eligibility.ts) run the same file in scripts/eligibility-check.mjs, so all three agree.
 */
class MomentSwitchFixtureTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val root = Json.parseToJsonElement(fixture("p4-03/eligibility-cases.json")).jsonObject

    /** The fixture uses the web / connector names; the phone calls the current pick NOW. */
    private fun phonePlace(name: String): Place = if (name == "ACTIVE") Place.NOW else Place.valueOf(name)

    @Test fun placesAgree() {
        var n = 0
        for (c in root["place"]!!.jsonArray) {
            val o = c.jsonObject
            val shelf = o["shelf"].let { if (it == null || it is JsonNull) null else it.jsonPrimitive.contentOrNull }
            val i = Item(1, "T", MediaType.EBOOK, Moment.KOBO, Status.valueOf(o["status"]!!.jsonPrimitive.content), shelf = shelf, addedAt = 0)
            assertEquals("place of $o", phonePlace(o["place"]!!.jsonPrimitive.content), i.place)
            assertEquals("set aside $o", o["setAside"]!!.jsonPrimitive.boolean, i.setAside)
            n++
        }
        assertTrue(n >= 10)
    }

    @Test fun refusalsAgree() {
        var n = 0
        for (c in root["refuses"]!!.jsonArray) {
            val o = c.jsonObject
            // A missing settings field is the default (off), the same as kobo = false here.
            val kobo = o["kobo"].let { if (it == null || it is JsonNull) null else it.jsonPrimitive.booleanOrNull }
            val ui = if (kobo == null) UiPrefs() else UiPrefs(kobo = kobo)
            val m = Moment.valueOf(o["moment"]!!.jsonPrimitive.content)
            val to = phonePlace(o["to"]!!.jsonPrimitive.content)
            assertEquals("refuses $o", o["refused"]!!.jsonPrimitive.boolean, MomentSwitch.refuses(m, ui, to))
            n++
        }
        assertTrue(n >= 60)
    }
}

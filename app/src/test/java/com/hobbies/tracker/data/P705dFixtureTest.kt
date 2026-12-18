package com.hobbies.tracker.data

import com.hobbies.tracker.ui.screens.hallOfFame
import com.hobbies.tracker.ui.screens.hallOfFameAverage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

/**
 * P7-05d (T27 achievements, F14 Hall of fame; D730): the shared web cases (test-fixtures/p7-05d/web-cases-4.json)
 * against the phone's real rules: the [Achievements] list (ids, emoji, titles, descriptions, targets), each
 * achievement's value from titles and sessions ([Snapshot]), and the Hall of fame list and average ([hallOfFame],
 * [hallOfFameAverage]). The streak achievements are left out here on purpose: the web takes the best streak from the
 * phone's own status row (it counts the hero's streak freezes, which are not online); the phone sends `snap.bestStreak`.
 * The web runs the same file in scripts/web-parity-check.mjs.
 */
class P705dFixtureTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val root = Json.parseToJsonElement(fixture("p7-05d/web-cases-4.json")).jsonObject
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
    private var saved: TimeZone? = null

    // Snapshot.dayOf reads the system zone (the phone's zone): the fixture's zone during these tests.
    @Before fun zoneOn() { saved = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone(root["tz"]!!.jsonPrimitive.content)) }
    @After fun zoneOff() { saved?.let { TimeZone.setDefault(it) } }

    private fun JsonElement?.isNull() = this == null || this is JsonNull
    private val worlds: List<JsonObject> get() = listOf(root) + root["worlds"]!!.jsonArray.map { it.jsonObject }
    private fun items(w: JsonObject) = w["items"]!!.jsonArray.map { json.decodeFromJsonElement(Item.serializer(), it) }
    private fun logs(w: JsonObject) = w["logs"]!!.jsonArray.map { json.decodeFromJsonElement(LogEntry.serializer(), it) }

    @Test fun listAgrees() {
        val list = root["list"]!!.jsonArray.map { it.jsonObject }
        assertEquals("count", Achievements.all.size, list.size)
        Achievements.all.zip(list).forEach { (a, e) ->
            assertEquals("id", a.id, e["id"]!!.jsonPrimitive.content)
            assertEquals("emoji ${a.id}", a.emoji, e["emoji"]!!.jsonPrimitive.content)
            assertEquals("title ${a.id}", a.title, e["title"]!!.jsonPrimitive.content)
            assertEquals("description ${a.id}", a.description, e["description"]!!.jsonPrimitive.content)
            assertEquals("target ${a.id}", a.target, e["target"]!!.jsonPrimitive.double, 0.0)
        }
        // Only these come from the phone's status row on the web (review B1): every other one must be computed there.
        fun ids(src: String) = list.filter { it["from"]!!.jsonPrimitive.content == src }.map { it["id"]!!.jsonPrimitive.content }.toSet()
        assertEquals("from the phone's best streak", setOf("streak3", "streak7", "streak30", "streak100"), ids("streak"))
        assertEquals("from the phone's scroll count", setOf("scroll10"), ids("scroll"))
    }

    @Test fun valuesAgree() {
        val from = root["list"]!!.jsonArray.associate { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject["from"]!!.jsonPrimitive.content }
        var n = 0
        for (w in worlds) {
            val name = w["name"]!!.jsonPrimitive.content
            // The scroll count is the phone's own number (status `scrollCatcher.choseHobby`), fed in here as such: this only
            // proves scroll10 reads it, not how it is counted (that stays on the phone).
            val chose = w["values"]!!.jsonObject["scroll"]?.jsonPrimitive?.doubleOrNull
            val s = Snapshot(items(w), logs(w), choseHobby = chose?.toInt() ?: 0)
            val values = w["values"]!!.jsonObject
            for (a in Achievements.all) {
                val src = from[a.id]!!
                if (src == "streak") continue // reported by the phone itself (status `streak.best` = snap.bestStreak)
                val e = values[src]
                if (e.isNull()) { assertEquals("$name ${a.id}: unknown only for the phone-reported scroll count", "scroll", src); continue }
                assertEquals("$name ${a.id}", a.value(s), e!!.jsonPrimitive.double, 1e-9)
                n++
            }
        }
        assertTrue("checked $n values", n > 60)
    }

    @Test fun hallOfFameAgrees() {
        var n = 0
        for (w in worlds) {
            val name = w["name"]!!.jsonPrimitive.content
            // In the phone's database order (Db.kt ItemDao.all: ORDER BY moment, status, queueOrder, addedAt), not the file's.
            val items = items(w).sortedWith(compareBy<Item>({ it.moment.name }, { it.status.name }, { it.queueOrder }, { it.addedAt }))
            for (c in w["fame"]!!.jsonArray.map { it.jsonObject }) {
                val m = c["moment"].let { if (it.isNull()) null else Moment.valueOf(it!!.jsonPrimitive.content) }
                val done = hallOfFame(items, m)
                assertEquals("$name fame $m", c["ids"]!!.jsonArray.map { it.jsonPrimitive.long }, done.map { it.id })
                val avg = c["average"]
                if (avg.isNull()) assertEquals("$name average $m", null, hallOfFameAverage(done))
                else assertEquals("$name average $m", avg!!.jsonPrimitive.double, hallOfFameAverage(done)!!, 1e-9)
                n++
            }
        }
        assertTrue("checked $n lists", n >= 35)
    }
}

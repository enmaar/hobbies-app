package com.hobbies.tracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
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
 * P4-03 closeout F08: the moment switch against INDEPENDENT golden answers (test-fixtures/p4-03/reconcile-golden.json),
 * written by hand from the approved rules, including the conflict cases (older-client picks and Up next while off, a pick
 * made meanwhile, legacy double archived picks). Reconciling the result again changes nothing (idempotent).
 */
class MomentSwitchGoldenTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()

    private fun str(o: JsonObject, k: String) = o[k].let { if (it == null || it is JsonNull) null else it.jsonPrimitive.contentOrNull }
    private fun item(o: JsonObject): Item {
        val m = str(o, "moment")?.let { Moment.valueOf(it) } ?: Moment.KOBO
        return Item(o["id"]!!.jsonPrimitive.long, "T", m.types.first(), m, Status.valueOf(o["status"]!!.jsonPrimitive.content),
            queueOrder = o["order"]!!.jsonPrimitive.int, shelf = str(o, "shelf"), startedAt = o["started"]?.jsonPrimitive?.long, addedAt = 0)
    }

    @Test fun everyGoldenCaseMatches_andIsIdempotent() {
        val cases = Json.parseToJsonElement(fixture("p4-03/reconcile-golden.json")).jsonObject["cases"]!!.jsonArray
        for (c in cases) {
            val o = c.jsonObject
            val name = o["name"]!!.jsonPrimitive.content
            val off = if (o["off"]!!.jsonPrimitive.boolean) setOf(Moment.KOBO) else emptySet()
            val before = o["items"]!!.jsonArray.map { item(it.jsonObject) }
            val changed = MomentSwitch.reconcile(before, off).associateBy { it.id }
            val after = before.map { changed[it.id] ?: it }
            val want = o["expect"]!!.jsonArray.map { it.jsonObject }.associate { e -> e["id"]!!.jsonPrimitive.long to Triple(Status.valueOf(e["status"]!!.jsonPrimitive.content), str(e, "shelf"), e["order"]!!.jsonPrimitive.int) }
            assertEquals(name, want, after.associate { it.id to Triple(it.status, it.shelf, it.queueOrder) })
            // Nothing but status, shelf and (going back) queue order ever changes.
            after.forEach { a -> val b = before.first { it.id == a.id }; assertEquals(name, b.copy(status = a.status, shelf = a.shelf, queueOrder = a.queueOrder), a) }
            assertTrue("$name: idempotent", MomentSwitch.reconcile(after, off).isEmpty())
            assertEquals(name, 1 >= after.count { it.moment == Moment.KOBO && it.status == Status.ACTIVE }, true)
        }
        assertEquals(10, cases.size)
    }
}

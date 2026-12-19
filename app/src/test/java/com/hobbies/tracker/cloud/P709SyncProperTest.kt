package com.hobbies.tracker.cloud

import com.hobbies.tracker.sync.Http
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** P7-09 part 2 (D773): token refresh answers, live reconnect waits, strict write answers (P7-04c-1). */
class P709SyncProperTest {
    private fun obj(s: String): JsonObject = Http.json.parseToJsonElement(s).jsonObject

    @Test fun onlyARealRefusalSignsOut() {
        for (c in listOf(400, 401, 403, 404, 422)) assertTrue("$c", refreshGone(c))
        for (c in listOf(408, 429, 500, 502, 503, 200, 302)) assertFalse("$c", refreshGone(c))
    }

    @Test fun liveRetryBacksOffToFiveMinutes() {
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 80_000L, 160_000L, 300_000L, 300_000L),
            (0..7).map { liveRetryMs(it) })
        assertEquals(300_000L, liveRetryMs(1_000))
        assertEquals(5_000L, liveRetryMs(-3))
    }

    @Test fun writeAnswersReadAsBefore() {
        val rows = writeResults(obj("""{"status":"applied","results":[
            {"kind":"item","id":"7","status":"applied","rev":12,"deleted":false,"data":{"title":"A"}},
            {"kind":"log","id":"9","status":"applied","rev":13,"deleted":true,"data":null},
            {"kind":"item","id":"8","status":"demoted","rev":14,"deleted":false,"data":{"status":"UP_NEXT"}}]}"""))
        assertEquals(listOf(12L, 13L, 14L), rows.map { it.rev })
        assertEquals(listOf(false, true, false), rows.map { it.deleted })
        assertEquals(listOf("applied", "applied", "demoted"), rows.map { it.updatedBy })
        // A row that doesn't exist online (not applied, refused): no number, no flag, no data.
        val gone = writeResults(obj("""{"status":"conflict","results":[{"kind":"log","id":"4","status":"conflict","rev":null,"deleted":null,"data":null}]}"""))
        assertEquals(0L, gone.single().rev); assertFalse(gone.single().deleted); assertEquals(JsonNull, gone.single().data)
        // Review B L4: a refused row that exists online (with its tombstone), and a deleted row whose data is null.
        val existing = writeResults(obj("""{"status":"conflict","results":[
            {"kind":"item","id":"5","status":"not_applied","rev":20,"deleted":false,"data":{"t":1}},
            {"kind":"log","id":"6","status":"conflict","rev":21,"deleted":true,"data":{"n":2}},
            {"kind":"log","id":"7","status":"aside","rev":22,"deleted":true,"data":null}]}"""))
        assertEquals(listOf(20L, 21L, 22L), existing.map { it.rev }); assertEquals(listOf(false, true, true), existing.map { it.deleted })
        assertTrue(writeResults(obj("""{"status":"duplicate","result":null}""")).isEmpty())
        // The answer of a repeated operation, and answers without rows.
        assertEquals(1, writeResults(obj("""{"status":"duplicate","result":{"results":[{"kind":"item","id":"1","status":"applied","rev":3,"deleted":false,"data":{}}]}}""")).size)
        assertTrue(writeResults(obj("""{"status":"epoch","head":4}""")).isEmpty())
        assertTrue(writeResults(obj("""{"status":"applied","results":null}""")).isEmpty())
    }

    @Test fun looseWriteAnswersAreRefusedWhole() {
        val bad = listOf(
            """{"results":[{"id":"7","status":"applied","rev":1,"deleted":false,"data":{}}]}""",          // no kind
            """{"results":[{"kind":"item","id":7,"status":"applied","rev":1,"deleted":false,"data":{}}]}""", // id not text
            """{"results":[{"kind":"item","id":"7","rev":1,"deleted":false,"data":{}}]}""",               // no status
            """{"results":[{"kind":"item","id":"7","status":"applied","deleted":false,"data":{}}]}""",    // applied, no rev
            """{"results":[{"kind":"item","id":"7","status":"applied","rev":"1","deleted":false,"data":{}}]}""", // rev as text
            """{"results":[{"kind":"item","id":"7","status":"applied","rev":-1,"deleted":false,"data":{}}]}""",  // negative
            """{"results":[{"kind":"item","id":"7","status":"applied","rev":1.5,"deleted":false,"data":{}}]}""", // not whole
            """{"results":[{"kind":"item","id":"7","status":"applied","rev":1,"data":{}}]}""",            // no deleted flag
            """{"results":[{"kind":"item","id":"7","status":"conflict","rev":null,"deleted":null,"data":{"a":1}}]}""", // data, no rev
            """{"results":[{"kind":"item","id":"7","status":"conflict","rev":null,"deleted":true,"data":null}]}""", // flag without row
            """{"results":[{"kind":"item","id":"1","status":"applied","rev":1,"deleted":false,"data":{}},"x"]}""",  // one bad of two
            """{"results":{"kind":"item"}}""",                                                               // not a list
        )
        for (b in bad) try { writeResults(obj(b)); fail(b) } catch (e: ServerError) { assertTrue(e.message!!.contains("can't be read")) }
    }
}

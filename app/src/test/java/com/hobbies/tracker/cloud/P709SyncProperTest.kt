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
        // ChatGPT F01: a successful answer always carries its rows (an "applied" with no results is refused, below).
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
            """{"status":"applied","results":null}""",                                                       // ChatGPT F01
            """{"status":"applied"}""",
            """{"status":"partial","results":"x"}""",
        )
        for (b in bad) try { writeResults(obj(b)); fail(b) } catch (e: ServerError) { assertTrue(e.message!!.contains("can't be read")) }
    }

    // ---------- ChatGPT closeout F01: a successful answer must answer every write it was sent ----------

    private fun w(kind: String, id: String, mode: String = "replace") = obj("""{"kind":"$kind","id":"$id","mode":"$mode","data":{}}""")
    private fun refused(block: () -> Unit) = try { block(); fail("not refused") } catch (e: ServerError) { assertTrue(e.message!!.contains("can't be read")) }

    @Test fun appliedAnswerMustCoverEveryWrite() {
        val writes = listOf(w("item", "7"), w("log", "9", "create"))
        val ok = writeResults(obj("""{"status":"applied","results":[
            {"kind":"item","id":"7","status":"applied","rev":1,"deleted":false,"data":{}},
            {"kind":"log","id":"9","status":"applied","rev":2,"deleted":false,"data":{}},
            {"kind":"item","id":"3","status":"demoted","rev":3,"deleted":false,"data":{}}]}"""))
        checkWriteAnswer(writes, "applied", ok) // an extra demoted pick is legitimate
        // A missing row, an empty list, a row for something not sent, a wrong status, unusable data: refused.
        refused { checkWriteAnswer(writes, "applied", ok.filter { it.id != "9" }) }
        refused { checkWriteAnswer(writes, "applied", emptyList()) }
        refused { checkWriteAnswer(writes, "applied", ok + RemoteRow("log", "99", obj("{}"), false, 4, "applied")) }
        refused { checkWriteAnswer(writes, "applied", ok.map { if (it.id == "9") it.copy(updatedBy = "conflict") else it }) }
        refused { checkWriteAnswer(writes, "applied", ok.map { if (it.id == "7") it.copy(data = JsonNull) else it }) }
        refused { checkWriteAnswer(writes, "applied", ok.map { if (it.id == "3") it.copy(kind = "log") else it }) }
        // A delete answers its row as deleted.
        checkWriteAnswer(listOf(w("log", "9", "delete")), "applied", listOf(RemoteRow("log", "9", JsonNull, true, 5, "applied")))
        refused { checkWriteAnswer(listOf(w("log", "9", "delete")), "applied", listOf(RemoteRow("log", "9", obj("{}"), false, 5, "applied"))) }
    }

    @Test fun partialAnswerMustCoverEveryWrite() {
        val writes = listOf(w("item", "7"), w("item", "8"))
        val rows = listOf(RemoteRow("item", "7", obj("{}"), false, 1, "applied"), RemoteRow("item", "8", JsonNull, false, 0, "invalid"))
        checkWriteAnswer(writes, "partial", rows)
        refused { checkWriteAnswer(writes, "partial", rows.take(1)) }
        refused { checkWriteAnswer(writes, "partial", rows.map { if (it.id == "8") it.copy(updatedBy = "weird") else it }) }
        // Answers that settle nothing are not checked here (duplicate, conflict, epoch …).
        checkWriteAnswer(writes, "conflict", emptyList())
    }

    // ---------- ChatGPT closeout F03/F04: the live channel's backoff ----------

    @Test fun backoffStartsOverOnlyAfter25sOfMembership() {
        val b = LiveBackoff()
        assertEquals(5_000L, b.failed()); assertEquals(10_000L, b.failed())
        b.opened()
        assertTrue(b.joined(1_000))           // first join after a drop: one catch-up sync
        assertFalse(b.joined(2_000))          // a second ok reply on the same socket: no second catch-up
        b.beat(20_000); assertEquals(20_000L, b.failed()) // dropped after 19 s of membership: keeps backing off
        b.opened(); assertTrue(b.joined(30_000))
        b.beat(54_999); assertTrue(b.attempts > 0)
        b.beat(55_000); assertEquals(0, b.attempts) // 25 s a member: starts over
        assertFalse(b.joined(56_000))
        b.opened(); assertFalse(b.joined(60_000)) // a join with no drop before it: nothing to catch up
        b.beat(70_000); b.opened() // never joined on this socket: a beat changes nothing
        b.failed(); b.opened(); b.beat(200_000); assertEquals(10_000L, b.failed())
        b.reset(); assertEquals(5_000L, b.failed())
    }
}

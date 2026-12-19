package com.hobbies.tracker.cloud

import com.hobbies.tracker.sync.Http
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** P7-04c (D745, D747): the HTTP side of the bound claim and the strict row reading (no network: a fake transport). */
class P704cHttpRemoteTest {
    private fun remote(answer: (url: String, body: String?) -> Http.Response) =
        HttpRemote("https://x.test", "key", { "t" }, { u, _, _, b -> answer(u, b) })

    private fun ok(body: String) = Http.Response(200, body, emptyMap())

    private fun pullFails(body: String) = runBlocking {
        try { remote { _, _ -> ok(body) }.pull(0, 10); fail("accepted: $body") } catch (e: ServerError) {
            assertTrue(e.message, e.message!!.contains("can't be read"))
        }
    }

    @Test fun d747_aWellFormedRowIsRead() = runBlocking {
        val rows = remote { _, _ -> ok("""[{"kind":"item","id":"2","data":{"title":"A"},"deleted":false,"rev":7,"updated_by":null}]""") }.pull(0, 10)
        assertEquals(1, rows.size)
        assertEquals(7L, rows[0].rev); assertFalse(rows[0].deleted); assertEquals("item:2", rows[0].key)
    }

    @Test fun d747_aRowWithoutItsKindIdRevOrDeletedFlag_refusesTheWholeAnswer() {
        val good = """{"kind":"item","id":"2","data":{},"deleted":false,"rev":7}"""
        pullFails("""[$good,{"id":"3","data":{},"deleted":false,"rev":8}]""")              // no kind
        pullFails("""[$good,{"kind":"item","data":{},"deleted":false,"rev":8}]""")         // no id
        pullFails("""[$good,{"kind":"item","id":3,"data":{},"deleted":false,"rev":8}]""")  // id not text
        pullFails("""[$good,{"kind":"item","id":"3","data":{},"deleted":false}]""")        // no rev
        pullFails("""[$good,{"kind":"item","id":"3","data":{},"deleted":false,"rev":"8"}]""") // rev as text
        pullFails("""[$good,{"kind":"item","id":"3","data":{},"deleted":false,"rev":8.5}]""") // rev not whole
        pullFails("""[$good,{"kind":"item","id":"3","data":{},"deleted":false,"rev":-1}]""")  // rev below 0
        pullFails("""[$good,{"kind":"item","id":"3","data":{},"rev":8}]""")                // no deleted flag
        pullFails("""[$good,{"kind":"item","id":"3","data":{},"deleted":"no","rev":8}]""") // deleted not a boolean
        pullFails("""[$good,7]""")                                                         // not an object
        pullFails("""{"kind":"item"}""")                                                   // not a list
    }

    @Test fun d745_theBoundClaimSendsItsArguments_aMissingFunctionIsReportedAsSuch() = runBlocking {
        var sent: JsonObject? = null
        val r = remote { _, b -> sent = Http.json.parseToJsonElement(b!!).jsonObject; ok("""{"status":"claimed","heroGen":3}""") }
        r.claimHero("phoneB", 2, HeroClaim(41, "e1", 5))
        assertEquals("41", sent!!["p_hero_rev"]!!.jsonPrimitive.content)
        assertEquals("e1", sent!!["p_epoch"]!!.jsonPrimitive.content)
        assertEquals("5", sent!!["p_hero_format"]!!.jsonPrimitive.content)
        r.claimHero("phoneB", 2, HeroClaim(0, null, 5))
        assertTrue("an unknown history is sent as null", sent!!.containsKey("p_epoch") && sent!!["p_epoch"].toString() == "null")
        r.claimHero("phoneB", 2)
        assertEquals(setOf("p_device", "p_expected_gen"), sent!!.keys)
        val old = remote { _, _ -> Http.Response(404, """{"code":"PGRST202"}""", emptyMap()) }
        try { old.claimHero("phoneB", 2, HeroClaim(1, "e", 5)); fail() } catch (e: MissingFunction) { assertTrue(e is ServerError) }
    }

    /** ChatGPT re-check C02: the safety copy kept by an unfinished recovery is found in the saved sync state (never pruned). */
    @Test fun c02_recoveringCopyIsReadFromTheSavedState_soPruningKeepsIt() {
        val dir = kotlin.io.path.createTempDirectory("p704c").toFile()
        val f = java.io.File(dir, "cloud_sync_state.json")
        org.junit.Assert.assertNull(SyncEngine.recoveringIn(f))
        val text = CloudRows.json.encodeToString(SyncState.serializer(), SyncState(userId = "u", needs = "recovery", recovering = "before-recover-1.json"))
        java.io.File(f.path + ".tmp").writeText(text)
        assertEquals("a save cut short between its renames", "before-recover-1.json", SyncEngine.recoveringIn(f))
        f.writeText(text)
        assertEquals("before-recover-1.json", SyncEngine.recoveringIn(f))
        f.writeText("{broken")
        org.junit.Assert.assertNull(SyncEngine.recoveringIn(f))
        // Even the newest 3 of the group would otherwise drop it: four newer copies, the oldest is the barrier's.
        val files = (1..5).map { java.io.File(dir, "before-recover-$it.json").apply { writeText("x") } }
        val dropped = com.hobbies.tracker.system.Backup.pruneOld(files).map { it.name }
        assertTrue(dropped.toString(), "before-recover-1.json" in dropped) // so Backups.pruneLocal must (and does) exclude it
        dir.deleteRecursively()
    }
}

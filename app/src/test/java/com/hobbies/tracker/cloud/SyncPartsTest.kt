package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.OpParam
import com.hobbies.tracker.data.OutboxEntry
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UndoData
import com.hobbies.tracker.sync.Http
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** B04b: the pieces of the sync engine that need no database: rows, replaying operations, HTTP errors, the state file. */
class SyncPartsTest {
    private val t0 = 1_800_000_000_000L
    private fun manga(id: Long = 1, ch: Int = 10, status: Status = Status.ACTIVE) = Item(id, "Manga $id", MediaType.MANGA, Moment.QUICK, status, chapter = ch, totalChapters = 100, addedAt = t0)
    private val json = Json { encodeDefaults = true }
    private fun entry(kind: String, p: OpParam, logId: Long? = 7) = OutboxEntry(1, "op-1", "h", kind, 1, logId, json.encodeToString(OpParam.serializer(), p), t0 + 1000)

    // ---------------------------------------------------------------- rows

    @Test fun b04b_7_unknownFieldsAndClaudesOperationIdSurviveARoundTrip() {
        val online = CloudRows.json.parseToJsonElement(CloudRows.item(manga()).toString().dropLast(1) + ""","mood":"cozy","tags":["a"]}""")
        val i = CloudRows.itemOf(online, 1)!!
        assertTrue(i.extra!!.contains("mood"))
        val back = CloudRows.item(i)
        assertEquals("cozy", back["mood"]!!.jsonPrimitive.content)
        assertFalse(back.containsKey("extra"))
        assertTrue(CloudRows.same(online, back))
        val log = LogEntry(5, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS", opId = "claude:x")
        val l2 = CloudRows.logOf(CloudRows.log(log), 5)!!
        assertEquals("claude:x", l2.opId)
        assertFalse(CloudRows.log(log.copy(opId = null)).containsKey("opId")) // old logs look exactly as before B04b
    }

    @Test fun b04b_numbersAreComparedByValueNotSpelling() {
        val a = CloudRows.json.parseToJsonElement("""{"h":5.0,"x":1.0E-5,"n":3}""")
        val b = CloudRows.json.parseToJsonElement("""{"n":3,"x":0.00001,"h":5}""")
        assertTrue(CloudRows.same(a, b))
        assertFalse(CloudRows.same(a, CloudRows.json.parseToJsonElement("""{"h":5.1,"x":0.00001,"n":3}""")))
        assertFalse(CloudRows.same(JsonPrimitive("5"), JsonPrimitive(5)))
    }

    @Test fun b04b_11_rebaseKeepsOnlyTheFieldsThisPhoneChanged() {
        val base = CloudRows.item(manga())
        val local = CloudRows.item(manga().copy(note = "phone", chapter = 11))
        val remote = CloudRows.item(manga().copy(title = "Web", chapter = 10, rating = 4))
        val r = CloudRows.itemOf(CloudRows.rebase(local, base, remote), 1)!!
        assertEquals("Web", r.title); assertEquals(4, r.rating); assertEquals("phone", r.note); assertEquals(11, r.chapter)
        val r2 = CloudRows.itemOf(CloudRows.rebase(local, base, remote, keepProgress = false), 1)!!
        assertEquals(10, r2.chapter); assertEquals("phone", r2.note)
        assertEquals(setOf("note", "chapter"), CloudRows.changed(local, base, skipProgress = false).keys)
        assertEquals(setOf("note"), CloudRows.changed(local, base, skipProgress = true).keys)
    }

    // ---------------------------------------------------------------- replaying operations on the online title

    @Test fun b04b_8_aPlusIsAppliedOnTopOfTheOnlineTitle() {
        val p = OpReplay.plan(entry("PLUS", OpParam()), manga(ch = 20)) as OpReplay.Plan.Send
        assertEquals(21, p.after.chapter)
        assertEquals(7L, p.log!!.id); assertEquals("op-1", p.log!!.opId); assertEquals(t0 + 1000, p.log!!.at)
    }

    @Test fun b04b_finishingWhatIsAlreadyFinishedOnlineIsDropped() {
        val p = OpReplay.plan(entry("FINISH", OpParam()), manga(status = Status.FINISHED).copy(finishedAt = t0))
        assertTrue(p is OpReplay.Plan.Drop)
    }

    @Test fun b04b_23_undoWhenANewerChangeWonIsDroppedAndTheLogComesBack() {
        val before = manga(ch = 10); val after = manga(ch = 11)
        val log = LogEntry(7, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
        val stale = OpReplay.plan(entry("UNDO", OpParam(undo = UndoData(before, 7, after), log = log)), manga(ch = 15)) as OpReplay.Plan.Drop
        assertEquals(log, stale.restoreLog)
        val ok = OpReplay.plan(entry("UNDO", OpParam(undo = UndoData(before, 7, after), log = log)), manga(ch = 11)) as OpReplay.Plan.Send
        assertEquals(10, ok.after.chapter); assertEquals(7L, ok.deleteLogId)
    }

    @Test fun b04b_aCorrectionSetsTheProgressFieldsOnly() {
        val p = OpReplay.plan(entry("SET", OpParam(set = manga(ch = 40).copy(title = "ignored")), null), manga(ch = 12).copy(title = "Online")) as OpReplay.Plan.Send
        assertEquals(40, p.after.chapter); assertEquals("Online", p.after.title); assertNull(p.log)
    }

    @Test fun b04b_unreadableOrUnknownOperationsAreDroppedNotCrashed() {
        assertTrue(OpReplay.plan(entry("SYNC", OpParam()), manga()) is OpReplay.Plan.Drop)
        assertTrue(OpReplay.plan(entry("TELEPORT", OpParam()), manga()) is OpReplay.Plan.Drop)
        assertTrue(OpReplay.plan(OutboxEntry(1, "x", "h", "PLUS", 1, null, "{not json", t0), manga()) is OpReplay.Plan.Send)
    }

    // ---------------------------------------------------------------- HTTP

    private fun remote(code: Int = 200, body: String = "{}", throwIo: Boolean = false, token: suspend () -> String? = { "t" }): Pair<HttpRemote, MutableList<String>> {
        val urls = mutableListOf<String>()
        return HttpRemote("https://x.test", "key", token, { u, _, h, _ ->
            urls += u
            assertEquals("Bearer t", h["Authorization"])
            if (throwIo) throw IOException("down")
            Http.Response(code, body, emptyMap())
        }) to urls
    }

    @Test fun b04b_16_networkAndSignInFailuresAreReportedAsSuch() = runBlocking {
        suspend fun fails(r: HttpRemote): Exception = try { r.head(); throw AssertionError("no failure") } catch (e: Exception) { e }
        assertTrue(fails(remote(throwIo = true).first) is OfflineError)
        assertTrue(fails(remote(503).first) is OfflineError)
        assertTrue(fails(remote(401).first) is AuthError)
        assertTrue(fails(remote(403).first) is AuthError)
        assertTrue(fails(remote(404).first).message!!.contains("B04b update"))
        assertTrue(fails(remote(400).first) is ServerError)
        assertTrue(fails(remote(200, "<html>").first) is ServerError)
        assertTrue(fails(remote(token = { null }).first) is AuthError)
        assertTrue(fails(remote(token = { throw IOException("dns") }).first) is OfflineError)
        assertTrue(fails(remote(token = { throw IllegalStateException("You were signed out") }).first) is AuthError)
    }

    @Test fun b04b_18_readsAreByChangeNumberInOrder() = runBlocking {
        val (r, urls) = remote(body = """[{"kind":"item","id":"1","data":{"a":1},"deleted":false,"rev":41,"updated_by":"web"},{"kind":"log","id":"2","data":{},"deleted":true,"rev":42,"updated_by":null}]""")
        val rows = r.pull(40, 500)
        assertEquals(listOf(41L, 42L), rows.map { it.rev })
        assertEquals("web", rows[0].updatedBy); assertTrue(rows[1].deleted)
        assertTrue(urls.single().contains("rev=gt.40&order=rev.asc&limit=500"))
    }

    @Test fun b04b_theStateFileSurvivesARestartAndOldFilesStillRead() {
        val f = File.createTempFile("sync", ".json"); f.deleteOnExit()
        f.writeText("""{"userId":"u","cursor":"2026-11-30T10:00:00Z","hashes":{"item:1":5}}""") // written by the app before B04b
        val s = FileStateStore(f).load()
        assertEquals("u", s.userId); assertEquals(0, s.version); assertEquals(5, s.hashes["item:1"])
        FileStateStore(f).save(s.copy(version = 2, rev = 99, localOnly = listOf("log:3")))
        val again = FileStateStore(f).load()
        assertEquals(99L, again.rev); assertEquals(listOf("log:3"), again.localOnly)
    }

    @Test fun p704a_crashBetweenDeleteAndRename_theNewStateIsReadFromTheTemporaryFile() {
        val dir = kotlin.io.path.createTempDirectory("sync").toFile(); dir.deleteOnExit()
        val f = File(dir, "cloud_sync_state.json")
        FileStateStore(f).save(SyncState(userId = "u", version = 2, rev = 5))
        // The fallback deleted the old file, then the app died before the temporary file was renamed.
        File(f.path + ".tmp").writeText(CloudRows.json.encodeToString(SyncState.serializer(), SyncState(userId = "u", version = 2, rev = 7, heroNewer = true, heroChecked = true)))
        f.delete()
        val s = FileStateStore(f).load()
        assertEquals(7L, s.rev); assertTrue(s.heroNewer); assertTrue(s.heroChecked)
        // A damaged main file with a good temporary one: the temporary one; neither: a fresh state (as before).
        f.writeText("{broken"); assertEquals(7L, FileStateStore(f).load().rev)
        File(f.path + ".tmp").delete(); assertEquals(SyncState(), FileStateStore(f).load())
    }
}

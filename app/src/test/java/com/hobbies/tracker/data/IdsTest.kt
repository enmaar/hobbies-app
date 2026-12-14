package com.hobbies.tracker.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P4-06 (D125–D128): the ID registry against the shared cases the web version, Claude and the server also run. */
class IdsTest {
    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()
    private val fx: JsonObject by lazy { Json.parseToJsonElement(fixture("p4-06/ids-golden.json")).jsonObject }
    private fun str(o: JsonObject, k: String): String? = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    @Test fun p406_numberSpellingMatchesTheSharedCases() {
        val cases = fx["number"]!!.jsonArray
        assertTrue(cases.size >= 20)
        for (c in cases.map { it.jsonObject }) assertEquals("number(${str(c, "s")})", str(c, "n")?.toLong(), Ids.number(str(c, "s")))
    }

    @Test fun p406_bandsMatchTheSharedCases() {
        for (c in fx["band"]!!.jsonArray.map { it.jsonObject }) assertEquals(str(c, "n"), str(c, "band"), Ids.band(str(c, "n")!!.toLong())?.name)
        assertEquals(null, Ids.band(0)); assertEquals(null, Ids.band(Ids.MAX_SAFE + 1)); assertEquals(null, Ids.band(-5))
    }

    @Test fun p406_phoneNumbersFollowTheSharedCases() {
        // Review round 1: new phone numbers never follow a web number pulled into the table.
        fun l(c: JsonObject, k: String) = str(c, k)?.toLong()
        val cases = fx["phoneNext"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 6)
        for (c in cases) assertEquals(c.toString(), l(c, "next"), Ids.phoneNext(l(c, "floor"), l(c, "tableSeq"), l(c, "maxPhone")))
    }

    /** P4-06 closeout (correction 2): the floor a phone without one starts from (a cold start right after the update). */
    @Test fun p406_aPhoneWithoutAFloorStartsAboveEverythingItKnowsOnline() {
        // Sequence still in the phone band: above the table, the sequence and every number the sync state knows online.
        assertEquals(500L, Ids.phoneFloorStart(tableSeq = 20, maxPhone = 10, seenOnline = 500))
        assertEquals(20L, Ids.phoneFloorStart(tableSeq = 20, maxPhone = 10, seenOnline = 3))
        assertEquals(0L, Ids.phoneFloorStart(tableSeq = null, maxPhone = null, seenOnline = 0))
        // Sequence already past the band (a web row was pulled): a fresh D43 block above all of them, never a reused number.
        assertEquals(1_000_000_000L - 1, Ids.phoneFloorStart(tableSeq = Ids.PHONE_END + 5, maxPhone = 10, seenOnline = 500))
        assertEquals(3_000_000_000L - 1, Ids.phoneFloorStart(tableSeq = Ids.PHONE_END + 5, maxPhone = 10, seenOnline = 2_000_000_001))
        // No block left below the web band: no number (the phone stops instead of numbering into it).
        assertEquals(null, Ids.phoneFloorStart(tableSeq = Ids.PHONE_END + 5, maxPhone = Ids.PHONE_END - 5, seenOnline = 0))
        assertEquals(null, Ids.phoneFloorStart(tableSeq = Ids.PHONE_END - 1, maxPhone = 1, seenOnline = 0))
        // A web-band number in the state never counts as a phone number.
        assertEquals(20L, Ids.phoneFloorStart(tableSeq = 20, maxPhone = 10, seenOnline = Ids.WEB_NEW_START + 1))
        // Round 2: unknown (unreadable sync state): a fresh D43 block above everything here, never just the table.
        assertEquals(1_000_000_000L - 1, Ids.phoneFloorStart(tableSeq = 20, maxPhone = 10, seenOnline = null))
        assertEquals(2_000_000_000L - 1, Ids.phoneFloorStart(tableSeq = 1_000_000_005, maxPhone = 10, seenOnline = null))
        // Next number after starting = floor + 1.
        assertEquals(501L, Ids.phoneNext(500, 20, 10))
    }

    /** P4-06 closeout (correction 2): the phone numbers the saved sync state knows online, read from its file text. */
    @Test fun p406_theSavedSyncStateGivesTheNumbersKnownOnline() {
        val st = com.hobbies.tracker.cloud.SyncState(
            revs = mapOf("item:40" to 1L, "log:900" to 2L, "item:${Ids.WEB_NEW_START + 3}" to 3L, "rpg:hero" to 4L),
            hashes = mapOf("log:950" to 1), bases = mapOf("item:41" to "{}"), unreadable = listOf("item:7000", "item:007", "log:abc"))
        val text = com.hobbies.tracker.cloud.CloudRows.json.encodeToString(com.hobbies.tracker.cloud.SyncState.serializer(), st)
        assertEquals(7000L to 950L, com.hobbies.tracker.cloud.SyncEngine.seenFloors(text))
        assertEquals(0L to 0L, com.hobbies.tracker.cloud.SyncEngine.seenFloors(null))
        // Round 2 (review A F4): a state file that exists but can't be read is not "nothing known online".
        assertNull(com.hobbies.tracker.cloud.SyncEngine.seenFloors("not json"))
    }

    /** Round 3 (review A2 F4): the state file as the phone reads it before its first new number. */
    @Test fun p406_theStateFileIsReadFailClosed() {
        val dir = java.nio.file.Files.createTempDirectory("p406floor").toFile()
        val f = java.io.File(dir, "cloud_sync_state.json")
        val st = com.hobbies.tracker.cloud.SyncState(revs = mapOf("item:7000" to 1L, "log:950" to 2L))
        val text = com.hobbies.tracker.cloud.CloudRows.json.encodeToString(com.hobbies.tracker.cloud.SyncState.serializer(), st)
        assertEquals("no file at all: nothing known", 0L to 0L, com.hobbies.tracker.cloud.SyncEngine.seenFloorsIn(f))
        java.io.File(f.path + ".tmp").writeText(text)
        assertEquals("only the temporary file (a save cut short): it is read", 7000L to 950L, com.hobbies.tracker.cloud.SyncEngine.seenFloorsIn(f))
        f.mkdir() // there but can't be read as a file
        assertNull("there but unreadable: unknown", com.hobbies.tracker.cloud.SyncEngine.seenFloorsIn(f))
        f.delete(); f.writeText(text)
        assertEquals(7000L to 950L, com.hobbies.tracker.cloud.SyncEngine.seenFloorsIn(f))
        dir.deleteRecursively()
    }

    /** P4-06 closeout (correction 4): rows exactly as the server prints them; the phone reads the raw text. */
    @Test fun p406_rawRowsFollowTheSharedCases() {
        val cases = fx["rawRow"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 20)
        for (c in cases) {
            val data = Json.parseToJsonElement(str(c, "raw")!!)
            val want = str(c, "n")?.toLong()
            assertEquals(c.toString(), want,
                com.hobbies.tracker.cloud.CloudRows.rowNumber(str(c, "kind")!!, str(c, "id")!!, data, c["deleted"]!!.jsonPrimitive.booleanOrNull!!))
        }
    }

    @Test fun p406_rowNumbersFollowTheSharedCases() {
        val cases = fx["rowNumber"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 10)
        for (c in cases) assertEquals(c.toString(), str(c, "n")?.toLong(),
            com.hobbies.tracker.cloud.CloudRows.rowNumber(str(c, "kind")!!, str(c, "id")!!, c["data"]!!, c["deleted"]!!.jsonPrimitive.booleanOrNull!!))
    }

    @Test fun p406_wireMinFollowsTheSharedCases() {
        for (c in fx["wireMin"]!!.jsonArray.map { it.jsonObject }) {
            val blocked = Ids.wireMin(c["head"]!!.jsonObject["wireMin"]) > Ids.WIRE
            assertEquals(c.toString(), c["blocked"]!!.jsonPrimitive.booleanOrNull, blocked)
        }
    }

    @Test fun p406_phoneBlocksStayBelowTheWebBand() {
        for (c in fx["phoneBlock"]!!.jsonArray.map { it.jsonObject }) assertEquals("above ${str(c, "above")}", str(c, "next")?.toLong(), Ids.phoneBlock(str(c, "above")!!.toLong()))
        // Every block that is handed out fits whole below the web band.
        var above = 0L
        while (true) { val n = Ids.phoneBlock(above) ?: break; assertTrue(n + Ids.PHONE_BLOCK <= Ids.PHONE_END); above = n + Ids.PHONE_BLOCK - 1 }
    }

    @Test fun p406_derivedIdsMatchTheSharedCases() {
        for (c in fx["derived"]!!.jsonArray.map { it.jsonObject }) {
            val parts = c["parts"]!!.jsonArray.map { p -> val q = p.jsonPrimitive; if (q.isString) q.content else q.longOrNull!! }.toTypedArray()
            val got = runCatching { Ids.derived(str(c, "kind")!!, *parts) }.getOrNull()
            assertEquals(c.toString(), str(c, "id"), got)
            if (got != null) assertTrue(Ids.isNewKindId(got))
        }
    }

    @Test fun p406_newKindIdsAreRecognisedAndNeverMeetLegacyRewardIds() {
        for (c in fx["newKind"]!!.jsonArray.map { it.jsonObject }) assertEquals(str(c, "id"), c["ok"]!!.jsonPrimitive.booleanOrNull, Ids.isNewKindId(str(c, "id")!!))
        // D125: the reward, claim and run ids the app has always made are not new-kind ids (two namespaces never overlap).
        for (legacy in fx["legacyKept"]!!.jsonArray.map { it.jsonPrimitive.content }) assertFalse(legacy, Ids.isNewKindId(legacy))
        // ...and the app still spells them exactly as before (the spelling functions are unchanged).
        assertEquals("drop:12:0", com.hobbies.tracker.rpg.Runs.dropId(12, 1, 0))
        assertEquals("drop:12:r2:1", com.hobbies.tracker.rpg.Runs.dropId(12, 2, 1))
        assertEquals("kill:12", com.hobbies.tracker.rpg.Runs.killId(12, 1))
        assertEquals("kill:12:r2", com.hobbies.tracker.rpg.Runs.killId(12, 2))
        assertEquals("12:1764500000000", com.hobbies.tracker.rpg.Runs.recordId(12, 1_764_500_000_000L))
    }

    @Test fun p406_mintedIdsAreWellFormedAndDistinct() {
        val seen = HashSet<String>()
        repeat(20_000) { val id = Ids.minted("ast"); assertTrue(id, Ids.isNewKindId(id)); assertTrue(seen.add(id)) }
        assertTrue(runCatching { Ids.minted("nope") }.isFailure)
    }

    @Test fun p406_webNumbersAreSafeDistinctAndInTheNewBand() {
        val seen = HashSet<Long>()
        repeat(100_000) { val n = Ids.webNumber(); assertEquals(Ids.Band.WEB, Ids.band(n)); assertTrue(seen.add(n)) }
        // The extremes of the generator stay in the band.
        assertEquals(Ids.WEB_NEW_START, Ids.webNumber(object : java.util.Random() { override fun nextLong() = 0L }))
        assertEquals(Ids.MAX_SAFE, Ids.webNumber(object : java.util.Random() { override fun nextLong() = -1L }))
    }

    /** P4 safety closeout (DEFERRED "P4-06 extra check"): the floors a restore raises from the hero's claimed reward ids. */
    @Test fun claimedFloorsReadOnlyTitleAndSessionNumbers() {
        val claimed = setOf("kill:7", "drop:12:1", "drop:31:r2:4", "boss:9", "s:40", "chest:55", "crit:3", "lucky:41",
            "level:900", "quest:2027-01-04:pages", "ach:999", "size:77", "undo:88:1", "drop:0123:1", "kill:${Ids.PHONE_END + 5}",
            "habit:prayer:2027-01-04:fajr", "chest:", "s")
        assertEquals(31L to 55L, Ids.claimedFloors(claimed))
        // ChatGPT P4-SAFE F04: every spelling on its own (the real producers: Runs.killId/dropId, Surprises chest/crit/lucky).
        mapOf("kill:7" to (7L to 0L), "kill:8:r2" to (8L to 0L), "drop:9:3" to (9L to 0L), "drop:10:r3:2" to (10L to 0L),
            "boss:11" to (11L to 0L), "chest:12" to (0L to 12L), "crit:13" to (0L to 13L), "lucky:14" to (0L to 14L), "s:15" to (0L to 15L),
        ).forEach { (id, want) -> assertEquals(id, want, Ids.claimedFloors(setOf(id))) }
        assertEquals(com.hobbies.tracker.rpg.Runs.killId(21, 1), "kill:21")
        assertEquals(21L to 0L, Ids.claimedFloors(setOf(com.hobbies.tracker.rpg.Runs.killId(21, 1))))
        assertEquals(22L to 0L, Ids.claimedFloors(setOf(com.hobbies.tracker.rpg.Runs.killId(22, 3))))
        assertEquals(23L to 0L, Ids.claimedFloors(setOf(com.hobbies.tracker.rpg.Runs.dropId(23, 1, 4))))
        assertEquals(24L to 0L, Ids.claimedFloors(setOf(com.hobbies.tracker.rpg.Runs.dropId(24, 2, 1))))
        assertEquals(0L to 0L, Ids.claimedFloors(emptySet()))
        assertEquals(0L to 0L, Ids.claimedFloors(setOf("kill:${Ids.PHONE_END}", "s:abc", "level:5")))
    }
}

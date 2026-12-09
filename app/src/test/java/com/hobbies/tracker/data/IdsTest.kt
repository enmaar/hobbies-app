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
}

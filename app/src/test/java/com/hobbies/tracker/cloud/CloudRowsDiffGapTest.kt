package com.hobbies.tracker.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test-gap pass (2026-12-16): the read-back comparison used to decide whether an online row matches the phone
 * ([CloudRows.same], [CloudRows.canon]) and its diagnostics ([CloudRows.diffPaths]: names and sizes only, never values
 * outside test builds). Tests only.
 */
class CloudRowsDiffGapTest {
    private fun j(s: String) = Json.parseToJsonElement(s)

    @Test fun `same value however the database spells numbers and orders keys`() {
        assertTrue(CloudRows.same(j("""{"a":5,"b":{"x":1.0E-5,"y":[1,2.50]}}"""), j("""{"b":{"y":[1.0,2.5],"x":0.00001},"a":5.0}""")))
        assertTrue(CloudRows.same(j("10"), j("1E+1")))
        // Text, yes/no and null are never treated as numbers.
        assertFalse(CloudRows.same(j("\"5\""), j("5")))
        assertFalse(CloudRows.same(j("true"), j("\"true\"")))
        assertFalse(CloudRows.same(j("null"), j("0")))
        // Order inside a list matters (sessions, claimed ids).
        assertFalse(CloudRows.same(j("[1,2]"), j("[2,1]")))
    }

    @Test fun `big ids keep every digit (a 64-bit seed must not be rounded)`() {
        assertFalse(CloudRows.same(j("9007199254740993"), j("9007199254740992")))
        assertTrue(CloudRows.same(j("9007199254740993"), j("9007199254740993.0")))
        assertEquals("9007199254740993", CloudRows.canon(j("9007199254740993.00")).toString())
    }

    @Test fun `diff paths name fields and sizes, sorted, never the values`() {
        val a = j("""{"gold":10,"summary":{"hp":5,"name":"secret-a"},"claimed":[1,2,3],"tags":["x"]}""")
        val b = j("""{"gold":11,"summary":{"hp":5,"name":"secret-b"},"claimed":[1,2,3,4],"tags":["y"],"extra":true}""")
        val d = CloudRows.diffPaths(a, b)
        assertEquals(listOf("claimed (3 vs 4 entries)", "extra (missing vs yes/no)", "gold (number vs number)", "summary.name (text vs text)", "tags[0] (text vs text)"), d)
        assertTrue(d.none { it.contains("secret") || it.contains("10") || it.contains("11") })
    }

    @Test fun `diff paths show values only when asked (test builds) and stop at the limit`() {
        val d = CloudRows.diffPaths(j("""{"a":"one","n":10}"""), j("""{"a":"two","n":1E+1}"""), values = true)
        assertEquals(listOf("a: \"one\" vs \"two\""), d)
        val many = j((0 until 30).joinToString(",", "{", "}") { "\"k$it\":$it" })
        val none = j("{}")
        assertEquals(12, CloudRows.diffPaths(many, none).size)
        assertEquals(3, CloudRows.diffPaths(many, none, max = 3).size)
        assertTrue(CloudRows.diffPaths(many, many).isEmpty())
        assertEquals(listOf("(whole value) (list vs object)"), CloudRows.diffPaths(j("[]"), j("{}")))
        assertEquals(listOf("(whole value) (null vs number)"), CloudRows.diffPaths(JsonNull, JsonPrimitive(1)))
    }

    @Test fun `list differences with values list what is only on one side`() {
        val d = CloudRows.diffPaths(j("""{"claimed":["a","b"]}"""), j("""{"claimed":["b","c","d"]}"""), values = true)
        assertEquals(listOf("claimed (2 vs 3 entries): only in one: [\"a\",\"c\",\"d\"]"), d)
    }

    @Test fun `prim turns plain values into JSON`() {
        assertEquals(JsonNull, CloudRows.prim(null))
        assertEquals("3", CloudRows.prim(3L).toString())
        assertEquals("true", CloudRows.prim(true).toString())
        assertEquals("\"NOW\"", CloudRows.prim(com.hobbies.tracker.data.Place.NOW).toString())
        assertNotEquals(CloudRows.fingerprint(j("""{"a":1}""")), CloudRows.fingerprint(j("""{"a":2}""")))
    }
}

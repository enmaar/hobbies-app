package com.hobbies.tracker.pictures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ChatGPT review (P4-11 closeout, fix 2): the real manifest reader takes IDs, owner refs and every declared string
 * field only as JSON strings, numbers only as JSON integers (never coerced), and only `formatVersion` 1 as a number.
 */
class LibraryManifestTest {
    private val sha = "a".repeat(64)
    private fun entry(vararg over: Pair<String, String>): String {
        val f = linkedMapOf(
            "assetId" to "\"lab.x\"", "version" to "1", "kind" to "\"lab\"", "sha256" to "\"$sha\"", "bytes" to "100",
            "mime" to "\"image/webp\"", "width" to "64", "height" to "48", "source" to "\"lab:x.webp\"",
            "provider" to "\"openai\"", "model" to "\"m\"", "promptVersion" to "1", "jobRef" to "\"lab-run:1:x\"",
            "refs" to "[\"lab:p4-10\"]",
        )
        over.forEach { (k, v) -> if (v == "<drop>") f.remove(k) else f[k] = v }
        return f.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }
    }
    private fun doc(version: String = "1", vararg over: Pair<String, String>) = "{\"formatVersion\":$version,\"assets\":[${entry(*over)}]}"
    private fun rejected(text: String) = LibraryManifest.parse(text, 5L) is LibraryManifest.Parsed.Rejected

    @Test fun valid_entry_is_read() {
        val r = LibraryManifest.parse(doc(), 5L)
        assertTrue("$r", r is LibraryManifest.Parsed.Ok)
        val v = (r as LibraryManifest.Parsed.Ok).assets.single()
        assertEquals("lab.x", v.assetId); assertEquals(1, v.version); assertEquals(100L, v.bytes)
        assertEquals(setOf("lab:p4-10"), v.refs); assertEquals(5L, v.createdAt)
    }

    @Test fun the_bundled_lab_manifest_is_read_whole() {
        val text = File("src/debug/assets/lab/p4-10/library-manifest.json").readText()
        val r = LibraryManifest.parse(text, 5L)
        assertTrue("$r", r is LibraryManifest.Parsed.Ok)
        val assets = (r as LibraryManifest.Parsed.Ok).assets
        assertEquals(36, assets.size)
        assets.forEach { assertEquals(it.key, null, LibraryRules.problem(it)) }
    }

    @Test fun identities_must_be_json_strings() {
        for (bad in listOf("123", "1.5", "true", "false", "null", "[\"lab.x\"]", "{}")) {
            assertTrue("assetId $bad", rejected(doc("1", "assetId" to bad)))
            assertTrue("ref $bad", rejected(doc("1", "refs" to "[$bad]")))
        }
        assertTrue(rejected(doc("1", "refs" to "\"lab:p4-10\""))) // refs must be an array
        assertTrue(rejected(doc("1", "refs" to "null")))
    }

    @Test fun every_declared_string_field_is_a_string() {
        for (k in listOf("kind", "sha256", "mime", "source", "provider", "model", "jobRef")) {
            for (bad in listOf("7", "true", "null", "[]")) assertTrue("$k $bad", rejected(doc("1", k to bad)))
        }
    }

    @Test fun numbers_are_json_integers_never_coerced() {
        for (k in listOf("version", "bytes", "width", "height", "promptVersion")) {
            for (bad in listOf("\"1\"", "1.0", "1e2", "true", "null", "[1]")) assertTrue("$k $bad", rejected(doc("1", k to bad)))
        }
    }

    @Test fun missing_or_unknown_fields_are_refused() {
        assertTrue(rejected(doc("1", "assetId" to "<drop>")))
        assertTrue(rejected(doc("1", "extra" to "\"x\"")))
    }

    @Test fun format_version_must_be_the_number_1() {
        for (bad in listOf("\"1\"", "1.0", "01", "+1", "1e0", "2", "0", "-1", "true", "null", "[1]", "{}", "9999999999999")) {
            assertTrue("formatVersion $bad", rejected(doc(bad)))
        }
        assertTrue(rejected("{\"assets\":[${entry()}]}"))
        assertTrue(rejected("{\"formatVersion\":1}"))
        assertTrue(rejected("{\"formatVersion\":1,\"assets\":{}}"))
        assertTrue(rejected("[]")); assertTrue(rejected("not json"))
    }
}

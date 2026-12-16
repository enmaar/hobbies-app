package com.hobbies.tracker.generation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * D375: the paid picture pack reader (read and check only; nothing stored). The fixture is made by
 * `scripts/paid-pack.py --fixture` with the same cut-out code as the real packs (synthetic pictures, no lab picture).
 */
class PaidPackTest {
    private val fixture = listOf(File("../test-fixtures/p5-paid/synthetic-pack.zip"), File("test-fixtures/p5-paid/synthetic-pack.zip")).first { it.exists() }
    private val tmp = File(System.getProperty("java.io.tmpdir"), "paidpack-${System.nanoTime()}").apply { mkdirs() }

    private fun entries(f: File = fixture): LinkedHashMap<String, ByteArray> = ZipFile(f).use { z ->
        LinkedHashMap<String, ByteArray>().also { m -> z.entries().toList().forEach { e -> m[e.name] = z.getInputStream(e).readBytes() } }
    }

    private fun zip(files: Map<String, ByteArray>, name: String = "p${System.nanoTime()}.zip"): File {
        val f = File(tmp, name)
        ZipOutputStream(f.outputStream()).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return f
    }

    private fun manifest(files: Map<String, ByteArray>) = Json.parseToJsonElement(String(files.getValue("manifest.json"))).jsonObject

    /** The fixture with its manifest changed by [edit] (pictures as a mutable list of objects). */
    private fun withManifest(edit: (MutableMap<String, JsonElement>, MutableList<JsonObject>) -> Unit, files: LinkedHashMap<String, ByteArray> = entries()): File {
        val m = manifest(files).toMutableMap()
        val pics = m.getValue("pictures").jsonArray.map { it.jsonObject }.toMutableList()
        edit(m, pics)
        m["pictures"] = JsonArray(pics)
        files["manifest.json"] = JsonObject(m).toString().toByteArray()
        return zip(files)
    }

    private fun JsonObject.with(k: String, v: JsonElement) = JsonObject(toMutableMap().apply { put(k, v) })

    private fun refused(why: String, f: File, allowSynthetic: Boolean = true) {
        val r = runCatching { PaidPack.read(f, allowSynthetic) }
        assertTrue("accepted: $why", r.isFailure)
        assertTrue("$why: ${r.exceptionOrNull()}", r.exceptionOrNull() is java.io.IOException)
    }

    @Test fun readsTheBuildersPack() {
        val p = PaidPack.read(fixture, allowSynthetic = true)
        val m = p.manifest
        assertEquals(PaidPack.SYNTHETIC, m.route)
        assertEquals(mapOf("pixel-behemoth" to listOf("boss-pixel-behemoth-1", "boss-pixel-behemoth-2"),
            "save-point-warden" to listOf("boss-save-point-warden-1", "boss-save-point-warden-2")), PaidPack.bosses(m))
        assertEquals(mapOf("c1" to listOf("companion-c1-look") + (1..4).map { "companion-c1-form$it" }), PaidPack.companions(m))
        // Every picture is a cut-out with its source's profile; every piece sheet has its five pieces inside the picture.
        assertTrue(m.pictures.all { HeroPack.hasAlpha(p.bytes(it.slot)) })
        assertEquals(setOf("grey", "green"), m.pictures.map { it.source.profile }.toSet())
        m.pictures.filter { it.slot.contains("-form") }.forEach { assertEquals(it.slot, 5, it.pieces.size) }
        assertTrue(m.pictures.filter { !it.slot.contains("-form") }.all { it.pieces.isEmpty() })
        // A made-up pack is only for the Hobbies Test preview and tests: the real reader refuses it.
        refused("a synthetic pack where a real one is expected", fixture, allowSynthetic = false)
    }

    @Test fun slotsAndOrder() {
        assertEquals("save-point-warden" to 2, PaidPack.boss("boss-save-point-warden-2"))
        assertEquals("c3" to "form4", PaidPack.companion("companion-c3-form4"))
        assertEquals("wardrobe", PaidPack.setOf("wardrobe-a2"))
        for (bad in listOf("boss-x-3", "boss--1", "companion-c0-look", "companion-c1-form5", "wardrobe-a4", "hero-c1", "boss-a-b-c-d-e-f-1")) assertNull(bad, PaidPack.setOf(bad))
    }

    @Test fun refusesDamagedOrChangedPictures() {
        val files = entries()
        val name = files.keys.first { it.endsWith(".png") }
        // One byte changed: the hash check refuses it.
        refused("a changed byte", zip(LinkedHashMap(files).apply { put(name, getValue(name).copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }) }))
        refused("a cut-off picture", zip(LinkedHashMap(files).apply { put(name, getValue(name).copyOf(getValue(name).size - 20) ) }))
        refused("a missing picture", zip(LinkedHashMap(files).apply { remove(name) }))
        refused("an extra file", zip(LinkedHashMap(files).apply { put("notes.png", getValue(name)) }))
        refused("a path in a name", zip(LinkedHashMap(files).apply { put("../evil.png", getValue(name)) }))
        refused("no manifest", zip(LinkedHashMap(files).apply { remove("manifest.json") }))
        refused("not a zip", File(tmp, "x.zip").apply { writeText("hello") })
        // An opaque picture (no transparency), with a correct hash in the manifest: still refused (D318, never a box).
        val ob = File(fixture.parentFile, "opaque-8x8.png").readBytes()
        refused("an opaque picture", withManifest({ _, pics ->
            val i = pics.indexOfFirst { it["file"]!!.jsonPrimitive.content == name }
            pics[i] = pics[i].with("sha256", JsonPrimitive(HeroPack.sha256(ob))).with("bytes", JsonPrimitive(ob.size)).with("width", JsonPrimitive(8)).with("height", JsonPrimitive(8))
        }, LinkedHashMap(files).apply { put(name, ob) }))
        // The phone's own decode says no (e.g. corners not see-through): refused.
        assertTrue(runCatching { PaidPack.read(fixture, true) { _, _ -> false } }.isFailure)
    }

    @Test fun refusesBadManifests() {
        fun firstBoss(pics: List<JsonObject>) = pics.indexOfFirst { it["slot"]!!.jsonPrimitive.content.startsWith("boss-") }
        fun sheet(pics: List<JsonObject>) = pics.indexOfFirst { it["slot"]!!.jsonPrimitive.content.contains("-form") }
        refused("a newer format", withManifest({ m, _ -> m["format"] = JsonPrimitive(2) }))
        refused("an unknown route", withManifest({ m, _ -> m["route"] = JsonPrimitive("somewhere") }))
        refused("a boss stage missing", withManifest({ _, pics -> pics.removeAt(firstBoss(pics)) }))
        refused("a picture twice", withManifest({ _, pics -> pics.add(pics[0]) }))
        refused("a file name that isn't the slot's", withManifest({ _, pics -> pics[0] = pics[0].with("file", JsonPrimitive("other.png")) }))
        refused("an unknown slot", withManifest({ _, pics -> pics[0] = pics[0].with("slot", JsonPrimitive("hero-c1")) }))
        refused("an unknown key profile", withManifest({ _, pics -> pics[0] = pics[0].with("source", JsonObject(pics[0]["source"]!!.jsonObject.toMutableMap().apply { put("profile", JsonPrimitive("blue")) })) }))
        refused("a bad source hash", withManifest({ _, pics -> pics[0] = pics[0].with("source", JsonObject(pics[0]["source"]!!.jsonObject.toMutableMap().apply { put("sha256", JsonPrimitive("x")) })) }))
        refused("a piece outside the picture", withManifest({ _, pics -> val i = sheet(pics); pics[i] = pics[i].with("pieces", Json.parseToJsonElement("[[0,0,9999,10]]")) }))
        refused("a piece sheet without pieces", withManifest({ _, pics -> val i = sheet(pics); pics[i] = pics[i].with("pieces", JsonArray(emptyList())) }))
        refused("pieces on a boss", withManifest({ _, pics -> val i = firstBoss(pics); pics[i] = pics[i].with("pieces", Json.parseToJsonElement("[[0,0,4,4]]")) }))
        refused("a webp claimed", withManifest({ _, pics -> pics[0] = pics[0].with("mime", JsonPrimitive("image/webp")) }))
    }

    @Test fun realPacksHoldOneWholeSet() {
        fun real(set: String, edit: (MutableList<JsonObject>) -> Unit = {}) = withManifest({ m, pics -> m["route"] = JsonPrimitive(PaidPack.ROUTE); m["set"] = JsonPrimitive(set); edit(pics) })
        // The fixture mixes bosses and a companion: as a real pack that is refused (one set per pack).
        refused("two sets in one real pack", real("boss"), allowSynthetic = false)
        // Only the bosses, whole and well formed, but not the owner-approved set (D385 pins the exact slots and paid files).
        val bosses = real("boss") { pics -> pics.removeAll { !it["slot"]!!.jsonPrimitive.content.startsWith("boss-") } }
        val files = entries(bosses).filterKeys { it == "manifest.json" || it.startsWith("boss-") }
        assertEquals("This picture pack doesn't hold the approved pictures.", runCatching { PaidPack.read(zip(files), allowSynthetic = false) }.exceptionOrNull()?.message)
        refused("an unknown set", real("pets") { pics -> pics.removeAll { it["slot"]!!.jsonPrimitive.content.startsWith("companion-") } }.let { zip(entries(it).filterKeys { k -> k == "manifest.json" || k.startsWith("boss-") }) }, allowSynthetic = false)
        // A real companion pack needs the look and all four piece sheets of each companion.
        val comp = real("companion") { pics -> pics.removeAll { !it["slot"]!!.jsonPrimitive.content.startsWith("companion-") }; pics.removeAll { it["slot"]!!.jsonPrimitive.content == "companion-c1-form4" } }
        refused("a companion piece sheet missing", zip(entries(comp).filterKeys { it == "manifest.json" || it.startsWith("companion-") && it != "companion-c1-form4.png" }), allowSynthetic = false)
    }

    @Test fun bytesAreCheckedAgainWhenRead() {
        val copy = File(tmp, "copy.zip").apply { writeBytes(fixture.readBytes()) }
        val p = PaidPack.read(copy, allowSynthetic = true)
        val slot = p.manifest.pictures[0].slot
        assertEquals(p.manifest.pictures[0].sha256, HeroPack.sha256(p.bytes(slot)))
        // The file is swapped after the check: reading a picture again refuses the changed bytes.
        val files = entries(copy)
        val name = p.manifest.pictures[0].file
        val other = p.manifest.pictures[1].file
        files[name] = files.getValue(other)
        zip(files, "swapped.zip").copyTo(copy, overwrite = true)
        assertTrue(runCatching { p.bytes(slot) }.isFailure)
    }
}

class PaidPreviewRouteTest {
    /** D375: the preview page exists only in Hobbies Test; the real app refuses the route (menu, deep link, back stack). */
    @Test fun previewRouteIsTestOnly() {
        val r = com.hobbies.tracker.ui.screens.SettingsRoutes
        assertEquals("paidpreview", r.pageKey("paidpreview", isTest = true, workshopOn = false))
        assertNull(r.pageKey("paidpreview", isTest = false, workshopOn = true))
        assertTrue(!r.allowedRoute("settings/paidpreview", isTest = false, workshopOn = true))
    }
}

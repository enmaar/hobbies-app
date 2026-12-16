package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.generation.PaidPack
import com.hobbies.tracker.ui.screens.PaidPreview

/**
 * D375 paid picture preview (Hobbies Test only, read only). KEY=value lines.
 *   test_p5paid sample    : shows the built-in made-up sample pack through the app's own check (as the page's button).
 *   test_p5paid tampered  : the same sample with one picture byte changed: must be refused, nothing shown.
 *   test_p5paid boxed     : the sample with one picture swapped for an opaque one (hash fixed in the manifest): refused (D318).
 *   test_p5paid clear     : forgets the shown pack and deletes the cached copy.
 *   test_p5paid get       : PICTURES, BOSSES, BOSS_STAGES (bosses with both stages), COMPANIONS, PIECE_SHEETS, PIECES,
 *                           CUTOUT (every shown picture's corners see-through), DRAWN (pictures drawn on screen), ERROR,
 *                           CACHED (the cached copy exists), LOADS, KEPT_FILES (files in the picture library and hero
 *                           packs) and PAID_FILES (files named "paid" in the app's files folder): the preview keeps nothing.
 */
object P5PaidHooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        when (arg) {
            "sample" -> PaidPreview.showSample(c)
            "tampered", "boxed" -> PaidPreview.show(c, "a damaged sample", synthetic = true) {
                java.io.ByteArrayInputStream(changed(c.assets.open(PaidPreview.SAMPLE_ASSET).use { it.readBytes() }, arg == "boxed"))
            }
            "clear" -> PaidPreview.clear(c)
        }
        val p = PaidPreview.pack
        val m = p?.manifest
        line("PICTURES", m?.pictures?.size ?: 0)
        line("BOSSES", m?.let { PaidPack.bosses(it).size } ?: 0)
        line("BOSS_STAGES", m?.let { PaidPack.bosses(it).values.count { s -> s.size == 2 } } ?: 0)
        line("COMPANIONS", m?.let { PaidPack.companions(it).size } ?: 0)
        line("PIECE_SHEETS", m?.pictures?.count { it.pieces.isNotEmpty() } ?: 0)
        line("PIECES", m?.pictures?.sumOf { it.pieces.size } ?: 0)
        line("CUTOUT", p != null && m!!.pictures.all { pic -> PaidPreview.decodes(p.bytes(pic.slot), pic) })
        line("DRAWN", PaidPreview.drawn.size)
        line("ERROR", PaidPreview.error ?: "none")
        line("CACHED", java.io.File(c.cacheDir, "paid-preview/pack.zip").isFile)
        line("LOADS", PaidPreview.loads)
        // Where an import would keep pictures (the picture library, hero packs) and anything named "paid": untouched.
        line("KEPT_FILES", listOf("library", "hero-packs").sumOf { d -> java.io.File(c.filesDir, d).walkTopDown().count { it.isFile } })
        line("PAID_FILES", c.filesDir.walkTopDown().count { it.isFile && it.path.contains("paid") })
    }

    /** The sample with one picture's byte changed ([boxed] = false), or with one picture swapped for an opaque PNG and
     *  the manifest's hash, length and size fixed to match it ([boxed] = true). */
    private fun changed(zip: ByteArray, boxed: Boolean): ByteArray {
        val files = LinkedHashMap<String, ByteArray>()
        java.util.zip.ZipInputStream(zip.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; files[e.name] = z.readBytes() } }
        val name = files.keys.first { it.endsWith(".png") }
        if (!boxed) {
            files[name] = files.getValue(name).copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        } else {
            val bmp = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.RGB_565).apply { eraseColor(android.graphics.Color.RED) }
            val png = java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            files[name] = png
            val json = kotlinx.serialization.json.Json.parseToJsonElement(String(files.getValue("manifest.json"))) as kotlinx.serialization.json.JsonObject
            val pics = (json["pictures"] as kotlinx.serialization.json.JsonArray).map { el ->
                val o = el as kotlinx.serialization.json.JsonObject
                if ((o["file"] as kotlinx.serialization.json.JsonPrimitive).content != name) o else kotlinx.serialization.json.JsonObject(o.toMutableMap().apply {
                    put("sha256", kotlinx.serialization.json.JsonPrimitive(com.hobbies.tracker.generation.HeroPack.sha256(png)))
                    put("bytes", kotlinx.serialization.json.JsonPrimitive(png.size)); put("width", kotlinx.serialization.json.JsonPrimitive(8)); put("height", kotlinx.serialization.json.JsonPrimitive(8))
                })
            }
            files["manifest.json"] = kotlinx.serialization.json.JsonObject(json.toMutableMap().apply { put("pictures", kotlinx.serialization.json.JsonArray(pics)) }).toString().toByteArray()
        }
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z -> files.forEach { (n, b) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }
}

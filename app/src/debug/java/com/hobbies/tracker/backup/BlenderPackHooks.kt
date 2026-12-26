package com.hobbies.tracker.backup

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.hobbies.tracker.ui.blender.BlenderPack
import com.hobbies.tracker.ui.blender.BlenderPackFiles
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Hobbies Test only (D938): a tiny made-up two-part Blender pack through the real import. `part1`, `part2`, `bad` (a
 * damaged part 1 of a newer set), `get`, `remove`.
 */
object BlenderPackHooks {
    private const val SET = "00000000000000aa"

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        val app = c.applicationContext
        val pic = java.io.ByteArrayOutputStream().also { o ->
            @Suppress("DEPRECATION")
            Bitmap.createBitmap(90, 182, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff335588.toInt()) }.compress(Bitmap.CompressFormat.WEBP, 80, o)
        }.toByteArray()
        when (arg) {
            "part1" -> load(app, SET, 1, mapOf("app/homes.json" to "{}".toByteArray()))
            "part2" -> load(app, SET, 2, mapOf("app/world/arena-paint.webp" to pic, "app/world/orbit-paint.webp" to pic))
            "bad" -> load(app, "00000000000000bb", 1, mapOf("app/world/arena-paint.webp" to "no picture".toByteArray()))
            "remove" -> BlenderPack.remove(app)
            else -> BlenderPack.refresh(app)
        }
        val i = BlenderPack.index
        out.append("BLENDER_SET=").append(i?.set ?: "none").append('\n')
        out.append("BLENDER_FILES=").append(i?.files?.size ?: 0).append('\n')
        out.append("BLENDER_PLACES=").append(i?.let { BlenderPack.places(it).size } ?: 0).append('\n')
        out.append("BLENDER_WAITING=").append(BlenderPack.waiting?.let { (h, n) -> h.joinToString("+") + "/" + n } ?: "none").append('\n')
        out.append("BLENDER_MESSAGE=").append(BlenderPack.message ?: "none").append('\n')
    }

    private suspend fun load(c: Context, set: String, part: Int, files: Map<String, ByteArray>) {
        val f = File(c.cacheDir, "blender-hook.zip")
        val list = files.entries.joinToString(",") { (p, b) -> """{"p":"$p","b":${b.size},"s":"${BlenderPackFiles.sha(b)}"}""" }
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("manifest.json"))
            z.write("""{"kind":"hobbies-blender-pack","format":1,"set":"$set","name":"Made-up","part":$part,"parts":2,"files":[$list]}""".toByteArray())
            z.closeEntry()
            files.forEach { (p, b) -> z.putNextEntry(ZipEntry(p)); z.write(b); z.closeEntry() }
        }
        try { BlenderPack.load(c, listOf(Uri.fromFile(f))) } finally { f.delete() }
    }
}

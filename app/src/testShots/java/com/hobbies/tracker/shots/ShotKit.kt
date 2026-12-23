package com.hobbies.tracker.shots

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File

/** Local-only screen captures (hobbies.shots=true): draws the window into a PNG under -Dshots.out. Never run in CI. */
object ShotKit {
    val out: File get() = File(System.getProperty("shots.out") ?: "/tmp/shots").also { it.mkdirs() }
    fun save(activity: Activity, name: String) {
        val v = activity.window.decorView
        val bmp = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

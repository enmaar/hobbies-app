package com.hobbies.tracker.backup

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.hobbies.tracker.ui.screens.ArtLab
import com.hobbies.tracker.ui.screens.ArtLabState

/**
 * P4-10 Art lab (D148-D151), Hobbies Test only. KEY=value lines.
 *   test_artlab get            : ALLOWED, SHOWN, LOADED/FAILED pictures on the page, SPRITE_FRAMES drawn so far.
 *   test_artlab decode         : decodes all 36 bundled pictures once: COUNT, OK, SLOWEST_MS, BIGGEST (WxH), HEAP_MB.
 *   test_artlab set:set=1,hp=20 : the same in-memory choices the page's controls make (nothing saved).
 */
object P410Hooks {
    fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "set" -> ArtLabState.set = v.toInt().coerceIn(0, ArtLab.SETS.size - 1)
                    "hp" -> ArtLabState.hp = v.toFloat().coerceIn(0f, 100f)
                }
            }
        }
        if (arg == "decode") {
            var ok = 0; var slowest = 0L; var biggest = 0; var size = "none"
            val paths = ArtLab.SETS.flatMap { s -> ArtLab.KEYS.map { ArtLab.path(s, it) } }
            paths.forEach { p ->
                val t0 = SystemClock.elapsedRealtime()
                val b = runCatching { c.assets.open(p).use { BitmapFactory.decodeStream(it) } }.getOrNull()
                val ms = SystemClock.elapsedRealtime() - t0
                if (b != null) {
                    ok++; if (ms > slowest) slowest = ms
                    if (b.width * b.height > biggest) { biggest = b.width * b.height; size = "${b.width}x${b.height}" }
                    b.recycle()
                }
            }
            val rt = Runtime.getRuntime()
            line("COUNT", paths.size); line("OK", ok); line("SLOWEST_MS", slowest); line("BIGGEST", size)
            line("HEAP_MB", (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024))
        }
        line("ALLOWED", ArtLabState.allowed)
        line("SHOWN", ArtLabState.shown)
        line("SET", ArtLab.SETS[ArtLabState.set])
        line("HP", ArtLabState.hp.toInt())
        line("BOSS_STAGE", ArtLab.bossStage(ArtLabState.hp.toInt()))
        line("LOADED", ArtLabState.loaded)
        line("FAILED", ArtLabState.failed)
        line("SLOWEST_PAGE_MS", ArtLabState.slowestDecodeMs)
        line("SPRITE_FRAMES", ArtLabState.spriteFrames)
        line("FRAME_GAP_MAX_MS", ArtLabState.maxFrameGapMs)
        line("FRAME_GAP_AVG_MS", if (ArtLabState.spriteFrames > 1) ArtLabState.frameGapSumMs / (ArtLabState.spriteFrames - 1) else 0)
        line("ERROR", ArtLabState.lastError ?: "none")
    }
}

package com.hobbies.tracker.backup

import com.hobbies.tracker.rpg.SceneStyle
import com.hobbies.tracker.ui.screens.HeroSceneChoice

/**
 * D146 free motion test (P4-10m), Hobbies Test only: what the Hero screen's living scene is doing. KEY=value lines.
 *   test_scene get                     : STYLE, SKY, SHOWN (layer size or none), FRAMES drawn so far.
 *   test_scene set:style=LIVELY,sky=dusk : the same in-memory choice the test chips make (nothing saved); sky=now follows the clock.
 */
object P410mHooks {
    fun step(arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "style" -> HeroSceneChoice.style = SceneStyle.valueOf(v)
                    "sky" -> HeroSceneChoice.sky = v.takeIf { it in setOf("dawn", "day", "dusk", "night") }
                }
            }
        }
        val shown = HeroSceneChoice.shown
        line("ALLOWED", HeroSceneChoice.allowed)
        line("STYLE", HeroSceneChoice.effective())
        line("SKY", HeroSceneChoice.sky ?: "now")
        line("SHOWN", shown?.let { "${it.w}x${it.h}:${it.style}:${it.sky}" } ?: "none")
        line("BUILD", shown?.id ?: 0)
        line("FRAMES", shown?.frames ?: 0)
        line("COMPOSED", HeroSceneChoice.composed)
        line("ERROR", HeroSceneChoice.lastError ?: "none")
    }
}

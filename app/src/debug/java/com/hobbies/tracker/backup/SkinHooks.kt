package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.Skins
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Phase 8 F1 (D812, D816), Hobbies Test only: the skin switch and its safety check. KEY=value lines.
 *   set:<SKIN>  switches the skin (as Settings › Appearance › Skin does): SKIN
 *   snap        what the switch must never change: SKIN, TIMER (item, start), LOGS, OPS, CLAIMED (the hero's paid
 *               reward ids), SKIN_FILE (the skin's own phone-only file exists)
 *   timer       starts a session timer on the Quick pick (the made-up manga of test_p8home): TIMER
 *   untimer     stops it without saving anything (Timer.cancel): TIMER
 *   cycle       Arena, Archipelago, Orbit, back to the first skin, ~0.4 s each (the app on screen redraws each time), then:
 *               the same snapshot lines plus WRITES (files under the app's data folder written meanwhile, other than
 *               the skin's own file and this hook's answer: "none" is the pass) and FX (celebration banners asked for
 *               meanwhile: 0 is the pass)
 */
object SkinHooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        when {
            arg.startsWith("set:") -> {
                val s = Skin.entries.firstOrNull { it.name == arg.removePrefix("set:") }
                if (s == null) { line("SKIN", "unknown"); return }
                withContext(Dispatchers.Main) { Skins.set(app, s) }
                line("SKIN", Skins.current.name)
            }
            arg == "snap" -> snap(app, ::line)
            arg == "timer" -> {
                val pick = app.repo.allItemsOnce().firstOrNull { it.moment == com.hobbies.tracker.data.Moment.QUICK && it.status == com.hobbies.tracker.data.Status.ACTIVE }
                if (pick != null) com.hobbies.tracker.system.Timer.start(app, pick.id)
                snap(app, ::line)
            }
            arg == "untimer" -> { com.hobbies.tracker.system.Timer.cancel(app); snap(app, ::line) }
            arg == "cycle" -> {
                val first = Skins.current
                val before = files(app)
                var fx = 0
                val watch = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    // Review B F4: subscribed before the first switch (the flow keeps no replay).
                    com.hobbies.tracker.ui.fx.FxBus.events.collect { fx++ }
                }
                for (s in Skin.NEW + first) {
                    withContext(Dispatchers.Main) { Skins.set(app, s) }
                    delay(400)
                }
                delay(300)
                watch.cancel()
                val after = files(app)
                val changed = (before.keys + after.keys).filter { before[it] != after[it] }.sorted()
                snap(app, ::line)
                line("WRITES", changed.joinToString(",").ifEmpty { "none" })
                line("FX", fx)
            }
            else -> line("UNKNOWN", arg)
        }
    }

    private suspend fun snap(app: Context, line: (String, Any?) -> Unit) {
        val p = app.repo.prefs.get()
        line("SKIN", Skins.current.name)
        line("TIMER", if (p.timerItemId > 0) "${p.timerItemId}@${p.timerStart}" else "none")
        val logs = app.repo.allLogsOnce()
        line("LOGS", logs.size)
        // Big test part 1: which title the newest log is on (a Home +1 must land on the focus title, by id).
        line("LAST_LOG_TITLE", logs.maxByOrNull { it.id }?.let { l -> app.repo.allItemsOnce().firstOrNull { it.id == l.itemId }?.title } ?: "none")
        line("OPS", app.repo.allOpsOnce().size)
        line("CLAIMED", app.rpgStore.state.value.claimed.size)
        line("SKIN_FILE", if (File(app.dataDir, "shared_prefs/${Skins.FILE}.xml").exists()) "yes" else "no")
    }

    /** Size and time of every file in the app's data folder, except the skin's own file, this hook's answer and caches. */
    private fun files(app: Context): Map<String, String> {
        val root = app.dataDir
        val skip = setOf("shared_prefs/${Skins.FILE}.xml", "files/test_hook_result.txt")
        return root.walkTopDown().filter { it.isFile }.mapNotNull { f ->
            val rel = f.relativeTo(root).path
            if (rel in skip || rel.startsWith("cache/") || rel.startsWith("code_cache/") || rel.startsWith("app_")) null
            else rel to "${f.length()}:${f.lastModified()}"
        }.toMap()
    }
}

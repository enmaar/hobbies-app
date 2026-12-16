package com.hobbies.tracker.backup

import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.ui.screens.RegionsProof
import com.hobbies.tracker.world.Regions

/**
 * P6-06 proof, Hobbies Test only: the Regions proof page (Settings › About). KEY=value lines.
 *   test_p606p reset | finish:<MOMENT> | kobo:on|off | story:on|off | tap:<place id> (walks there at once) | get
 *   Out: ALLOWED, VISIBLE, OPEN (ids), LOCKED (count), LOCKED_NAMED (locked places showing a name/blurb/NPC: must be 0),
 *        ROWS, SHORTCUTS, AT (place the hero stands on, or none), CARD
 * Made-up facts in memory; nothing is saved, synced, paid or rewarded.
 */
object P606pHooks {
    suspend fun step(arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val p = RegionsProof
        when {
            arg == "reset" -> p.reset()
            arg.startsWith("finish:") -> runCatching { Moment.valueOf(arg.removePrefix("finish:")) }.getOrNull()?.let { p.finish(it) }
            arg == "kobo:on" -> p.on = p.on + Moment.KOBO
            arg == "kobo:off" -> p.on = p.on - Moment.KOBO
            arg == "story:on" -> p.storyRead = true
            arg == "story:off" -> p.storyRead = false
            arg.startsWith("tap:") -> { p.card = null; p.tap(arg.removePrefix("tap:")); p.arrive() }
            arg == "get" -> Unit
            else -> line("ERR", "unknown command $arg")
        }
        if (arg.startsWith("finish:") && runCatching { Moment.valueOf(arg.removePrefix("finish:")) }.isFailure) line("ERR", "unknown moment")
        val v = p.views()
        line("ALLOWED", p.allowed)
        line("VISIBLE", v.size)
        line("OPEN", v.filter { it.open }.joinToString("|") { it.id })
        line("LOCKED", v.count { !it.open })
        line("LOCKED_NAMED", v.count { !it.open && (it.name != null || it.blurb != null || it.npcs.isNotEmpty() || it.label != Regions.LOCKED_LABEL) })
        line("ROWS", Regions.rows(v).size)
        line("SHORTCUTS", Regions.SHORTCUTS.size)
        line("AT", v.firstOrNull { Pair(it.x, it.y) == p.hero }?.id ?: "none")
        line("CARD", p.card ?: "")
    }
}

package com.hobbies.tracker.backup

import android.content.Context
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.DayWins
import com.hobbies.tracker.ui.screens.WidgetLabHost
import com.hobbies.tracker.widget.CycleStyleAction
import com.hobbies.tracker.widget.WidgetLab
import com.hobbies.tracker.widget.WidgetPayload
import com.hobbies.tracker.widget.WidgetWording

/**
 * P7-07 proof (D282/D283), Hobbies Test only: the lab widgets hosted on Settings › Widgets › Widget lab. KEY=value lines.
 *   test_p707 get           : ALLOWED, SHOWN, READY, CONSENT, BOUND, SETUPS, GROUP, STYLES (slot:look|sky, read back from each
 *                             widget's own Glance state), RENDERS and PAYLOAD per look, CAP, FALLBACKS, HERO_SKIES, HERO_PAYLOAD,
 *                             PLUS_SHOWN, PLUS_HIDDEN, ERROR, HOST_ERROR.
 *   test_p707 setup         : binds (or reuses) the twelve previews and gives each its look / time of day (SETUP=true|false).
 *   test_p707 group:0|1|2   : which previews the page shows (wide, small, hero scene), like the chips.
 *   test_p707 cycle:<slot>  : the look chip's own action ([CycleStyleAction]) on one preview, e.g. cycle:wide-cozy.
 *   test_p707 reset         : clears the in-memory counters.
 *   test_p707 cap:<bytes>|cap:off : a lower picture cap for the lab widgets (proves the flat fallback), or the normal one.
 *   test_p707 wording       : the shared wording table on fixed sample titles (no real data).
 */
object P707Hooks {
    suspend fun step(app: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        when {
            arg == "setup" -> line("SETUP", WidgetLabHost.setUp(app))
            arg.startsWith("group:") -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                WidgetLabHost.group = arg.removePrefix("group:").toInt().coerceIn(0, WidgetLabHost.GROUPS.size - 1)
            }
            arg.startsWith("cycle:") -> {
                val id = WidgetLabHost.ids[arg.removePrefix("cycle:")]
                if (id == null) line("CYCLE", "no such slot")
                else { CycleStyleAction().onAction(app, GlanceAppWidgetManager(app).getGlanceIdBy(id), actionParametersOf()); line("CYCLE", "ok") }
            }
            arg == "reset" -> WidgetLab.reset()
            arg == "cap:off" -> WidgetLab.capOverride = null
            arg.startsWith("cap:") -> WidgetLab.capOverride = arg.removePrefix("cap:").toInt()
            arg == "wording" -> wording(::line)
        }
        line("ALLOWED", WidgetLab.allowed)
        line("SHOWN", WidgetLabHost.shown)
        line("READY", WidgetLabHost.ready)
        line("CONSENT", WidgetLabHost.needsConsent)
        line("BOUND", WidgetLabHost.ids.size)
        line("SETUPS", WidgetLabHost.setUps)
        line("GROUP", WidgetLabHost.group)
        line("STYLES", WidgetLabHost.states(app).entries.joinToString(",") { "${it.key}:${it.value}" })
        line("RENDERS", WidgetLab.renders.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" })
        line("RENDER_TOTAL", WidgetLab.renders.values.sum())
        line("PAYLOAD", WidgetLab.payload.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" })
        line("PAYLOAD_MAX", WidgetLab.payload.values.maxOrNull() ?: 0)
        line("CAP", WidgetPayload.CAP_BYTES)
        line("FALLBACKS", WidgetLab.fallbacks)
        line("HERO_SKIES", WidgetLab.heroSkies.keys.sorted().joinToString(","))
        line("HERO_PAYLOAD", WidgetLab.heroPayload)
        line("PLUS_SHOWN", WidgetLab.plusShown)
        line("PLUS_HIDDEN", WidgetLab.plusHidden)
        line("SAMPLE_COVER", WidgetLab.sampleUsed)
        line("CAP_OVERRIDE", WidgetLab.capOverride ?: "none")
        line("HOST_UPDATES", WidgetLabHost.ids.entries.joinToString(",") { "${it.key}:${WidgetLabHost.hostUpdates[it.value] ?: 0}" })
        line("ERROR", WidgetLab.lastError)
        line("HOST_ERROR", WidgetLabHost.lastError)
    }

    private fun wording(line: (String, Any?) -> Unit) {
        val manga = Item(title = "Sample manga", type = MediaType.MANGA, moment = Moment.QUICK, chapter = 12, totalChapters = 40)
        val book = Item(title = "Sample audiobook", type = MediaType.AUDIOBOOK, moment = Moment.CAR, chapter = 4, totalChapters = 10)
        val game = Item(title = "Sample game", type = MediaType.GAME, moment = Moment.DECK, hoursPlayed = 12.0, linkSource = "steam")
        line("WORD_MANGA", WidgetWording.progress(manga))
        line("WORD_ESTIMATE", WidgetWording.left(book))
        line("WORD_GAME", WidgetWording.progress(game) + " · " + WidgetWording.source(game))
        line("WORD_STREAK", WidgetWording.streak(DayWins.tier(9)))
        line("WORD_STREAK_NEWER", WidgetWording.streak(DayWins.StreakTier(DayWins.Tier.GOLD, 40, version = DayWins.RULE_VERSION + 1)))
    }
}

package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.DayWins
import com.hobbies.tracker.ui.screens.WidgetLabHost
import com.hobbies.tracker.widget.HeroSceneEvidence
import com.hobbies.tracker.widget.WidgetLooks
import com.hobbies.tracker.widget.WidgetPayload
import com.hobbies.tracker.widget.WidgetStyle
import com.hobbies.tracker.widget.WidgetWording

/**
 * P7-07 (D282/D283/D461-D464), Hobbies Test only: the REAL widgets hosted on Settings › Widgets › Widget lab. KEY=value lines.
 *   test_p707 get              : ALLOWED, SHOWN, READY, CONSENT, BOUND, SETUPS, GROUP, STYLES (slot:look|sky, read back from each
 *                                widget's own Glance state), RENDERS and PAYLOAD per kind:look, CAP, FALLBACKS, HERO_SKIES,
 *                                HERO_PAYLOAD, PLUS_SHOWN, PLUS_HIDDEN, PLACED (home-screen widgets with looks, lab left out), ...
 *   test_p707 setup            : binds (or reuses) the seventeen previews and gives each its look / time of day (SETUP=true|false).
 *   test_p707 group:0..4       : which previews the page shows, like the chips (4 = the compact widgets, D955).
 *   test_p707 cycle:<slot>     : the next look that widget offers, through [WidgetLooks.set] (the pickers' own path).
 *   test_p707 set:<slot>:<look>: one look through [WidgetLooks.set]; SET=false when that widget doesn't offer it.
 *   test_p707 reset            : clears the in-memory counters.
 *   test_p707 cap:<bytes>|cap:off : a lower picture cap (proves the flat fallback), or the normal one.
 *   test_p707 wording          : the shared wording table on fixed sample titles (no real data).
 *   test_p707 drive:on|off     : car driving on (drive start = now) / back to the value before (D461 check); HAS_CAR says
 *                                whether there is a car pick at all.
 */
object P707Hooks {
    @Volatile private var savedDrive: Long? = null

    suspend fun step(app: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        when {
            arg == "setup" -> line("SETUP", WidgetLabHost.setUp(app))
            arg.startsWith("group:") -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                WidgetLabHost.group = arg.removePrefix("group:").toInt().coerceIn(0, WidgetLabHost.GROUPS.size - 1)
            }
            arg.startsWith("cycle:") -> {
                val key = arg.removePrefix("cycle:")
                val id = WidgetLabHost.ids[key]
                val kind = WidgetLabHost.slots.firstOrNull { it.key == key }?.kind
                if (id == null || kind == null) line("CYCLE", "no such slot")
                else {
                    val now = WidgetLooks.get(app, id)
                    val next = kind.looks[(kind.looks.indexOf(now) + 1) % kind.looks.size]
                    line("CYCLE", if (WidgetLooks.set(app, id, next)) next.key else "refused")
                }
            }
            arg.startsWith("set:") -> {
                val (key, look) = arg.removePrefix("set:").split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                val id = WidgetLabHost.ids[key]
                val style = WidgetStyle.entries.firstOrNull { it.key == look }
                line("SET", if (id == null || style == null) "bad" else WidgetLooks.set(app, id, style))
            }
            arg == "reset" -> WidgetLooks.reset()
            arg == "cap:off" -> WidgetLooks.capOverride = null
            arg.startsWith("cap:") -> WidgetLooks.capOverride = arg.removePrefix("cap:").toIntOrNull()
            arg == "wording" -> wording(::line)
            // D461 runtime check: pretend the car is driving (car Bluetooth just now), then put the old value back.
            arg == "drive:on" -> { if (savedDrive == null) savedDrive = app.repo.prefs.get().driveStart; app.repo.prefs.setDriveStart(System.currentTimeMillis()) }
            arg == "drive:off" -> { savedDrive?.let { app.repo.prefs.setDriveStart(it) }; savedDrive = null }
        }
        line("HAS_CAR", app.repo.snapshotNow().items.any { it.status == com.hobbies.tracker.data.Status.ACTIVE && it.moment == Moment.CAR && !it.setAside })
        line("ALLOWED", com.hobbies.tracker.BuildConfig.IS_TEST)
        line("SHOWN", WidgetLabHost.shown)
        line("READY", WidgetLabHost.ready)
        line("CONSENT", WidgetLabHost.needsConsent)
        line("BOUND", WidgetLabHost.ids.size)
        line("SETUPS", WidgetLabHost.setUps)
        line("GROUP", WidgetLabHost.group)
        line("STYLES", WidgetLabHost.states(app).entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" })
        line("RENDERS", WidgetLooks.renders.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" })
        line("RENDER_TOTAL", WidgetLooks.renders.values.sum())
        line("PAYLOAD", WidgetLooks.payload.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" })
        line("PAYLOAD_MAX", WidgetLooks.payload.values.maxOrNull() ?: 0)
        line("CAP", WidgetPayload.CAP_BYTES)
        line("FALLBACKS", WidgetLooks.fallbacks)
        line("HERO_SKIES", HeroSceneEvidence.skies.keys.sorted().joinToString(","))
        line("HERO_PAYLOAD", HeroSceneEvidence.payload)
        line("HERO_ERROR", HeroSceneEvidence.lastError)
        line("PLUS_SHOWN", WidgetLooks.plusShown)
        line("PLUS_HIDDEN", WidgetLooks.plusHidden)
        line("SAMPLE_COVER", WidgetLooks.sampleUsed)
        line("CAP_OVERRIDE", WidgetLooks.capOverride ?: "none")
        line("PLACED", WidgetLooks.placed(app).size)
        line("LAB_IDS", WidgetLooks.labIds(app).size)
        line("HOST_UPDATES", WidgetLabHost.ids.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${WidgetLabHost.hostUpdates[it.value] ?: 0}" })
        line("HOST_ERROR", WidgetLabHost.lastError)
    }

    private fun wording(line: (String, Any?) -> Unit) {
        val manga = Item(title = "Sample manga", type = MediaType.MANGA, moment = Moment.QUICK, chapter = 12, totalChapters = 40)
        val book = Item(title = "Sample audiobook", type = MediaType.AUDIOBOOK, moment = Moment.CAR, chapter = 4, totalChapters = 10)
        val game = Item(title = "Sample game", type = MediaType.GAME, moment = Moment.DECK, hoursPlayed = 12.0, linkSource = "steam")
        line("WORD_MANGA", WidgetWording.progress(manga))
        line("WORD_ESTIMATE", WidgetWording.left(book))
        line("WORD_GAME", WidgetWording.progress(game) + " · " + WidgetWording.source(game))
        line("WORD_GAME_PCT", WidgetWording.progress(game.copy(percent = 40)))
        line("WORD_TIER_BADGE", WidgetWording.tierBadge(DayWins.tier(9)))
        line("WORD_LINE", WidgetWording.line(book.copy(minutesLeft = 125)))
        line("WORD_STREAK", WidgetWording.streak(DayWins.tier(9)))
        line("WORD_STREAK_NEWER", WidgetWording.streak(DayWins.StreakTier(DayWins.Tier.GOLD, 40, version = DayWins.RULE_VERSION + 1)))
    }
}

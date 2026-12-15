package com.hobbies.tracker.backup

import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.story.ReaderList
import com.hobbies.tracker.ui.screens.CinematicProof

/**
 * P6-02/P6-03 proof, Hobbies Test only: the Cinematic proof page (Settings › About). KEY=value lines.
 *   test_p602p get                                        : ALLOWED, OPEN, SHOW, SITUATION, STILL_CHOSEN, SHOTS, TOTAL_MS, SHOT, FRAMES, PLAYS, ENDS, SKIPS,
 *                                                           LAST_STILL, WAITS, STATE, LEVEL, LEVEL_SHOWN, FULL_SHOWN, REVEAL_OPENS, LATERS, MANGA_PANELS,
 *                                                           MISSING_SHOWN, NOVEL_SHOWN, PICTURES, PICTURES_MISSING, LIST, LEAK, ALT
 *   test_p602p set:situation=AUTO|DAY|CAR|BEDTIME,still=1|0,start=1|2|3 : the page's in-memory choices (start also resets the vault line).
 *   test_p602p play:scene|reveal|manga|novel              : the page's buttons (the situation decides: a waiting one opens nothing).
 *   test_p602p tap:next|skip|again|all|later              : a button of the open view (next shot or level, Skip, Watch again, Reveal all, Later).
 *   test_p602p close | reset | revoke                     : close the view; a fresh ready vault line; take the line back.
 * The scene/reveal views themselves are driven with taps (adb input) or the views' own buttons; nothing here is saved.
 */
object P602pHooks {
    suspend fun step(app: android.content.Context, arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val settings = app.repo.prefs.get()
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "situation" -> CinematicProof.situation = CinematicProof.Situation.valueOf(v)
                    "still" -> CinematicProof.stillChosen = v == "1"
                    "start" -> { CinematicProof.startLevel = v.toInt().coerceIn(Vault.SECRET, Vault.PREVIEW); CinematicProof.resetVault() }
                }
            }
        }
        if (arg.startsWith("play:")) line("PLAYED", CinematicProof.request(arg.removePrefix("play:"), CinematicProof.showNow(app, settings)))
        // Review F4: a press with no view open is dropped, so it can never fire in the next view.
        if (arg.startsWith("tap:")) line("TAPPED", if (CinematicProof.open != null) { CinematicProof.command = arg.removePrefix("tap:"); true } else false)
        if (arg == "close") CinematicProof.open = null
        if (arg == "reset") CinematicProof.resetVault()
        if (arg == "revoke") CinematicProof.revoke()
        val rows = ReaderList.rows(CinematicProof.chapters)
        line("ALLOWED", CinematicProof.allowed)
        line("OPEN", CinematicProof.open ?: "none")
        line("SHOW", CinematicProof.showNow(app, settings))
        line("SITUATION", CinematicProof.situation)
        line("STILL_CHOSEN", CinematicProof.stillChosen)
        line("SHOTS", CinematicProof.scene.shots.size)
        line("TOTAL_MS", CinematicProof.scene.totalMs)
        line("SHOT", CinematicProof.shot)
        line("FRAMES", CinematicProof.frames)
        line("PLAYS", CinematicProof.plays)
        line("ENDS", CinematicProof.ends)
        line("SKIPS", CinematicProof.skips)
        line("LAST_STILL", CinematicProof.lastStill)
        line("WAITS", CinematicProof.waits)
        line("STATE", CinematicProof.entry.state)
        line("LEVEL", CinematicProof.entry.level)
        line("LEVEL_SHOWN", CinematicProof.levelShown)
        line("FULL_SHOWN", CinematicProof.fullShown)
        line("REVEAL_OPENS", CinematicProof.revealOpens)
        line("LATERS", CinematicProof.laters)
        line("MANGA_PANELS", CinematicProof.mangaPanels)
        line("MISSING_SHOWN", CinematicProof.missingShown)
        line("NOVEL_SHOWN", CinematicProof.novelShown)
        line("PICTURES", com.hobbies.tracker.ui.screens.CinemaArt.loaded)
        line("PICTURES_MISSING", com.hobbies.tracker.ui.screens.CinemaArt.missing)
        line("LIST", rows.joinToString("|") { it.label })
        line("LEAK", rows.any { CinematicProof.LOCKED_MARK in it.label } || CinematicProof.LOCKED_MARK in CinematicProof.lastAlt)
        line("ALT", CinematicProof.lastAlt)
    }
}

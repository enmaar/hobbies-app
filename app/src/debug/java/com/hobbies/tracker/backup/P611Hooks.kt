package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.appScope
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.AscensionRanks
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.RanksPreview
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * P6-11 (D269 A, save-free part), Hobbies Test only: the endgame ranks on the real hero and settings. KEY=value lines;
 * never prints titles or the hero's name. Commands, comma-separated, in order:
 *   on | off           the Settings switch (this phone only)
 *   preview:<level>    show the ranks on Hero as if the hero were that level (memory only, never saved); preview: clears
 *   calc:<level>/<peak> RANK_CALC = the rank for that level and highest level (pure rules, nothing read or saved)
 *   get (always printed last): RANKS_ON, PREVIEW, LEVEL, PEAK, RANK, NEXT_LEVEL, BADGE_SHOWN (what the badge would show
 *   now: none or the rank number), HERO_HASH_BEFORE / HERO_HASH (the saved hero before the commands and after
 *   working the ranks out 3 times: must be equal), CLAIMS_BEFORE / CLAIMS, GOLD_BEFORE / GOLD.
 */
object P611Hooks {
    private val json = Json { encodeDefaults = true }
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    /** The hook's own entry (before the shared list): after the app's start-up work, like every other hook. */
    fun run(c: Context, arg: String) {
        val app = c.applicationContext
        app.appScope.launch {
            val out = StringBuilder()
            kotlinx.coroutines.withTimeoutOrNull(45_000) { (app as com.hobbies.tracker.HobbiesApp).startupDone.await() }
                ?: out.append("STARTUP=still running\n")
            runCatching { step(app, arg, out) }
                .onFailure { out.append("ERROR=").append(it.javaClass.simpleName).append(' ').append(it.message).append('\n') }
            java.io.File(app.filesDir, "test_hook_result.txt").writeText(out.toString())
        }
    }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        fun heroHash() = sha(json.encodeToString(RpgState.serializer(), app.rpgStore.state.value.copy(pending = emptyList())))
        line("HERO_HASH_BEFORE", heroHash())
        line("CLAIMS_BEFORE", app.rpgStore.state.value.claimed.size)
        line("GOLD_BEFORE", app.rpgStore.state.value.gold)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val p = cmd.split(':', limit = 2)
            when (p[0]) {
                "on" -> app.repo.prefs.setRanks(true)
                "off" -> app.repo.prefs.setRanks(false)
                "preview" -> RanksPreview.level = p.getOrNull(1)?.toIntOrNull()
                "calc" -> {
                    val n = p.getOrNull(1).orEmpty().split('/').map { it.toIntOrNull() ?: 0 }
                    line("RANK_CALC", AscensionRanks.view(n.getOrElse(0) { 0 }, n.getOrElse(1) { 0 }).reached)
                }
                "get" -> Unit
                else -> line("UNKNOWN", cmd)
            }
        }
        val prefs = app.repo.prefs.get()
        line("RANKS_ON", prefs.ranks)
        line("PREVIEW", RanksPreview.level ?: "none")
        val st = app.rpgStore.state.value
        if (st.cls == null) { line("RANK", "nohero"); return }
        val snap = app.repo.snapshot.first()
        var v = AscensionRanks.view(1, 0)
        repeat(3) { v = AscensionRanks.view(Rpg.hero(snap, st, prefs.unlocked, prefs.streakFreeze)) }
        line("LEVEL", v.level)
        line("PEAK", st.stable.peakLevel)
        line("RANK", v.reached)
        line("NEXT_LEVEL", v.next?.level ?: "none")
        val shownView = RanksPreview.level?.let { AscensionRanks.view(it, 0) } ?: v
        line("BADGE_SHOWN", if (prefs.ranks && shownView.current != null) shownView.reached else "none")
        line("HERO_HASH", heroHash())
        line("CLAIMS", app.rpgStore.state.value.claimed.size)
        line("GOLD", app.rpgStore.state.value.gold)
    }
}

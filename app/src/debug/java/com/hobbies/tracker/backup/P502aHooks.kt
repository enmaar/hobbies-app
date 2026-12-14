package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.NextReward
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * P5-02a (D178), Hobbies Test only: the next reward bar on the real hero, history and settings. KEY=value lines; never
 * prints titles. Commands, comma-separated, in order:
 *   home:on | home:off : the Settings switch (this phone only).
 *   pin:<key> | pin:   : pin a candidate / clear the pin.
 *   get (always printed last): HOME_ON, PIN, COUNT, SHOWN (the key the bar shows), KINDS (keys without ids), UNITS_OK
 *   (every candidate with a number has a unit), UNKNOWN_NUMBERS (unknown candidates that show a number: must be 0),
 *   CALM_WORDS (lines with "almost", "so close", "one more" or "!": must be 0), HERO_HASH_BEFORE / HERO_HASH (the saved
 *   hero before and after computing the bar 3 times), CLAIMS_BEFORE / CLAIMS.
 */
object P502aHooks {
    private val json = Json { encodeDefaults = true }
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        fun heroHash() = sha(json.encodeToString(RpgState.serializer(), app.rpgStore.state.value.copy(pending = emptyList())))
        line("HERO_HASH_BEFORE", heroHash())
        line("CLAIMS_BEFORE", app.rpgStore.state.value.claimed.size)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val p = cmd.split(':', limit = 2)
            when (p[0]) {
                "home" -> app.repo.prefs.updateReward { it.copy(onHome = p.getOrNull(1) == "on") }
                "pin" -> app.repo.prefs.updateReward { it.copy(pin = p.getOrNull(1).orEmpty()) }
            }
        }
        val prefs = app.repo.prefs.get()
        line("HOME_ON", prefs.reward.onHome)
        line("PIN", prefs.reward.pinned ?: "none")
        val st = app.rpgStore.state.value
        if (st.cls == null) { line("SHOWN", "nohero"); return }
        val snap = app.repo.snapshot.first()
        var all = emptyList<NextReward.Candidate>()
        repeat(3) { all = NextReward.candidates(Rpg.hero(snap, st, prefs.unlocked, prefs.streakFreeze)) }
        val shown = NextReward.pick(all, prefs.reward.pinned)
        line("COUNT", all.size)
        line("SHOWN", shown?.key?.substringBefore(':') ?: "none")
        line("KINDS", all.map { it.key.substringBefore(':') }.distinct().joinToString("|"))
        line("UNITS_OK", all.filter { it.left != null }.all { it.unit.isNotBlank() })
        line("UNKNOWN_NUMBERS", all.count { it.confidence == NextReward.Confidence.UNKNOWN && (it.left != null || !it.line.endsWith("no number")) })
        line("CALM_WORDS", all.count { l -> listOf("almost", "so close", "one more", "!").any { l.line.lowercase().contains(it) } })
        line("HERO_HASH", heroHash())
        line("CLAIMS", app.rpgStore.state.value.claimed.size)
    }
}

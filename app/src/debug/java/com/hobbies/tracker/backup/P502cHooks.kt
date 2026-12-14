package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.GameMaster
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.story.Story
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * P5-02c (D181), Hobbies Test only: the local game master on the real hero, quests and visible story. KEY=value lines;
 * never prints titles, quest texts or story text. Commands, comma-separated, in order:
 *   gm:on | gm:off : the Settings switch (this phone only).
 *   get (always printed last): GM_ON, CALM_NOW (night, quiet hours or driving right now), SHOWN (yes/no, not calm), CALM_SILENT (calm input shows nothing), FOCUS_OK (the
 *   focus is one of today's open quests, or none), REWARD_WORDS (must be 0), BAD_KEY / BAD_FACT / BAD_CHOICE /
 *   BAD_WORDS (tampered proposals: each must be "rejected"), HERO_HASH_BEFORE / HERO_HASH, CLAIMS_BEFORE / CLAIMS
 *   (the game master computed 3 times must change neither).
 */
object P502cHooks {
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
            if (p[0] == "gm") app.repo.prefs.setGameMaster(p.getOrNull(1) == "on")
        }
        val prefs = app.repo.prefs.get()
        line("GM_ON", prefs.gameMaster)
        line("CALM_NOW", com.hobbies.tracker.ui.fx.Motion.nightOrDriving(prefs))
        val st = app.rpgStore.state.value
        if (st.cls == null) { line("SHOWN", "nohero"); return }
        val snap = app.repo.snapshot.first()
        val story = Story.visibleStory(app)
        var input = GameMaster.input(Rpg.hero(snap, st, prefs.unlocked, prefs.streakFreeze), story, calm = false)
        var shown: GameMaster.Shown? = null
        repeat(3) { input = GameMaster.input(Rpg.hero(snap, st, prefs.unlocked, prefs.streakFreeze), story, calm = false); shown = GameMaster.shown(input) }
        line("SHOWN", if (shown != null) "yes" else "no")
        line("CALM_SILENT", GameMaster.shown(input.copy(calm = true)) == null)
        line("FOCUS_OK", shown?.focusId?.let { id -> input.quests.any { it.id == id && !it.done } } ?: true)
        line("REWARD_WORDS", listOfNotNull(shown?.line).count { Regex("(?i)\\b(xp|gold|loot|sticker|reward)\\b").containsMatchIn(it) })
        val base = GameMaster.propose(input) ?: GameMaster.Proposal("A calm day.")
        fun rej(p: GameMaster.Proposal) = if (GameMaster.validate(p, input) == null) "rejected" else "accepted"
        line("BAD_KEY", rej(base.copy(focus = "not_a_quest")))
        line("BAD_FACT", rej(base.copy(factRef = "fact_locked")))
        line("BAD_CHOICE", rej(base.copy(choiceRef = "choice:locked")))
        line("BAD_WORDS", rej(base.copy(line = "Earn 50 gold today")))
        line("HERO_HASH", heroHash())
        line("CLAIMS", app.rpgStore.state.value.claimed.size)
    }
}

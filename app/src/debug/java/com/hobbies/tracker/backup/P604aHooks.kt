package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.Talk
import com.hobbies.tracker.story.TalkLive
import com.hobbies.tracker.ui.screens.TalkSwitch
import java.time.LocalDate
import java.time.ZoneId

/**
 * P6-04a (save-free part), Hobbies Test only: the characters' talk on the real Hero screen, worked out from this phone's
 * real hero, titles, logs and visible story with the same pure functions the screen uses. KEY=value lines.
 *   test_p604a on | off      : the Settings switch
 *   test_p604a get           : what the Hero screen shows right now
 *   test_p604a get:awake     : the same, as if not driving and outside quiet hours (stable smoke checks at any hour)
 *   test_p604a get:silent    : the same, as if driving or in quiet hours now
 *   test_p604a get:normal    : get:awake in a normal moment (not after a car/bedtime event): the bubbles
 * Output: OFFERED, ON, SCENE (context:moment), LINES, KEYS, FIRST, QUIET (every line a quiet one), BUBBLES, ANSWER (the hero's answer to "What happens
 * next?"), CHECKED (every line passes Talk.check again), LEAK (a locked phrase in any line). Reads only; writes nothing
 * but the switch.
 */
object P604aHooks {
    suspend fun step(app: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        when (arg) { "on" -> app.repo.prefs.setCharacterTalk(true); "off" -> app.repo.prefs.setCharacterTalk(false) }
        val prefs = app.repo.prefs.get()
        val st = app.rpgStore.state.value
        val view = Story.visibleStory(app)
        val locked = Story.lockedPhrases(app)
        val silent = when (arg) { "get:awake", "get:normal" -> false; "get:silent" -> true; else -> com.hobbies.tracker.ui.fx.Motion.nightOrDriving(prefs) }
        val now = System.currentTimeMillis()
        val real = TalkLive.scene(app.repo.allLogsOnce(), now, silent, ZoneId.systemDefault()) { TalkLive.wonAt(st, it) }
        // get:normal: the same scene in a normal moment (the smoke save's +1 lands on a car title, which is calm).
        val scene = if (arg == "get:normal") real.copy(moment = Talk.Moment.NORMAL) else real
        val victories = TalkLive.victories(st)
        val c = TalkLive.context(view, st, app.repo.allItemsOnce(), scene.item, Story.prologue(app), victories)
        val lines = TalkLive.lines(c, scene, LocalDate.now(), locked)
        val all = lines + listOfNotNull(TalkLive.answer(c, scene, "ask.next", locked))
        line("OFFERED", TalkSwitch.offered)
        line("ON", prefs.characterTalk)
        line("SCENE", "${scene.context}:${scene.moment}")
        line("LINES", lines.size)
        line("KEYS", lines.joinToString("|") { it.key })
        line("FIRST", lines.firstOrNull()?.text ?: "")
        line("QUIET", lines.isNotEmpty() && lines.all { ".quiet." in it.key })
        line("BUBBLES", TalkLive.bubbles(c, scene).joinToString("|"))
        line("ANSWER", TalkLive.answer(c, scene, "ask.next", locked)?.key ?: "")
        line("CHECKED", all.all { Talk.check(it, view, locked) != null })
        line("LEAK", all.any { s -> locked.any { it.isNotBlank() && s.text.contains(it, ignoreCase = true) } })
    }
}

package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.StoryView
import com.hobbies.tracker.story.Talk
import com.hobbies.tracker.story.TalkLive
import com.hobbies.tracker.system.CrashLog
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** P6-04a: offered in Hobbies Test only until G21 (sample dialogue) is approved and the memory part of P6-04a is built. */
object TalkSwitch { val offered: Boolean get() = BuildConfig.IS_TEST }

/** One shown line with who says it (a line that starts with "*...*" is an action, shown in italics without a name). */
internal fun talkText(s: Talk.Said, c: Talk.Context): Pair<String, Boolean> {
    val action = s.text.startsWith("*")
    val who = when (s.speaker.kind) { "hero" -> c.hero; "companion" -> c.companion; "boss" -> c.boss ?: "The boss"; else -> "" }
    return if (action) s.text.replace("*", "") to true else (if (who.isBlank()) s.text else "$who: ${s.text}") to false
}

/**
 * P6-04a (design §3.2): the characters' local lines on the Hero screen, below the next reward bar. Display only: it saves,
 * pays, syncs and sends nothing, and keeps no transcript. Silent while driving, at bedtime and in quiet hours; after a car
 * or bedtime event only a quiet line. Question bubbles (mode 2) are answered from the visible story only.
 */
@Composable
fun TalkLine(hero: Hero, items: List<Item>, logs: List<LogEntry>, prefs: Settings) {
    if (!TalkSwitch.offered || !prefs.characterTalk) return
    val ctx = LocalContext.current
    // The visible story and the locked phrases (for the check only); a failed read keeps nothing (never a crash).
    val story by produceState<Triple<StoryView, List<String>, List<com.hobbies.tracker.story.Legend>>?>(null, hero.asOf) {
        try { value = Triple(Story.visibleStory(ctx), Story.lockedPhrases(ctx), Story.prologue(ctx)) } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "talk story", e) }
    }
    val (view, locked, legends) = story ?: return
    // Review A-L2: a minute tick, so a reaction ends after its minute and quiet hours starting on an open screen silence it.
    val minute by produceState(System.currentTimeMillis() / 60_000L) { while (true) { kotlinx.coroutines.delay(60_000L); value = System.currentTimeMillis() / 60_000L } }
    val silent = remember(minute, prefs) { com.hobbies.tracker.ui.fx.Motion.nightOrDriving(prefs) }
    val shown = remember(hero.asOf, view, locked, legends, silent, logs.size, items, minute) {
        runCatching {
            val now = System.currentTimeMillis()
            val st = hero.state
            val scene = TalkLive.scene(logs, now, silent, ZoneId.systemDefault()) { TalkLive.wonAt(st, it) }
            val c = TalkLive.context(view, st, items, scene.item, legends, TalkLive.victories(st))
            Triple(c, scene, TalkLive.lines(c, scene, LocalDate.now(), locked))
        }.onFailure { CrashLog.error(ctx, "talk", it) }.getOrNull()
    } ?: return
    val (c, scene, lines) = shown
    if (lines.isEmpty()) return
    var answer by remember(hero.asOf) { mutableStateOf<Talk.Said?>(null) }
    val bubbles = TalkLive.bubbles(c, scene).take(3)
    Column(Modifier.padding(top = 8.dp)) {
        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = lines.joinToString(". ") { talkText(it, c).first } }) {
            lines.forEach { s ->
                val (t, action) = talkText(s, c)
                Text(if (action) t else "💬 $t", color = if (action) C.Faint else C.Muted, fontSize = 13.sp, fontStyle = if (action) FontStyle.Italic else FontStyle.Normal)
            }
        }
        answer?.let { a -> Text("💬 " + talkText(a, c).first, color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
        bubbles.forEach { b ->
            val q = Talk.question(c, b)
            TextAction(q, { answer = TalkLive.answer(c, scene, b, locked) }, description = "Ask: $q")
        }
    }
}

/** P6-04a: the Settings switch (this phone only; Hobbies Test only for now). */
@Composable
fun CharacterTalkCard() {
    if (!TalkSwitch.offered) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    HCard {
        com.hobbies.tracker.ui.components.CardTitle("Characters talk", "Your hero, companion and bosses say a short line on the Hero screen, and answer a few questions from your story.")
        com.hobbies.tracker.ui.components.SwitchRow("Let characters talk", "Silent while driving, at bedtime and in quiet hours.", settings.characterTalk) { on -> scope.launch { ctx.repo.prefs.setCharacterTalk(on) } }
        Note("Kept on this phone. Written lines only: no internet, nothing paid, nothing remembered yet, and it never changes a reward or your save.")
    }
}

package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.GameMaster
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.StoryView
import com.hobbies.tracker.system.CrashLog
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * P5-02c (D181): one calm line above the daily quests, from the local game master. Display only: it pays, claims and saves
 * nothing, and the quests below stay exactly the game's. Silent at night, in quiet hours and while driving, and when
 * switched off in Settings. Any proposal that fails [GameMaster.validate] shows nothing (the plain quest list).
 */
@Composable
fun GameMasterLine(hero: Hero) {
    val ctx = LocalContext.current
    // Nothing until the real settings are read (no flash while switched off or driving).
    val prefs by ctx.repo.prefs.flow.collectAsState(initial = null)
    val p = prefs ?: return
    if (!p.gameMaster) return
    // The visible story only (P5-01 wall); re-read when the hero changes. A failed read keeps the last view (never a crash).
    val story by produceState<StoryView?>(null, hero.asOf) {
        try { value = Story.visibleStory(ctx) } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "game master story", e) }
    }
    val calm = Motion.nightOrDriving(p)
    val shown = remember(hero, story, calm) {
        runCatching { GameMaster.shown(GameMaster.input(hero, story, calm)) }.onFailure { CrashLog.error(ctx, "game master", it) }.getOrNull()
    } ?: return
    val focus = shown.focusId?.let { id -> hero.quests.firstOrNull { it.id == id } }
    val lines = listOfNotNull(
        focus?.let { "Maybe today: " + it.text },
        shown.fact?.let { "From your story: $it" },
        shown.choice?.let { "A story choice is waiting: " + it.options.joinToString(" or ") },
    )
    Column(Modifier.padding(bottom = 8.dp).semantics(mergeDescendants = true) { contentDescription = (listOf("Game master: " + shown.line) + lines).joinToString(". ") }) {
        Text("🧙 " + shown.line, color = C.Muted, fontSize = 13.sp, fontStyle = FontStyle.Italic)
        lines.forEach { Text(it, color = C.Faint, fontSize = 12.sp) }
    }
}

/** P5-02c: the Settings switch (this phone only). */
@Composable
fun GameMasterCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    HCard {
        com.hobbies.tracker.ui.components.CardTitle("Game master", "A calm line above your daily quests: a title to try, and a line from your story when the story is on.")
        com.hobbies.tracker.ui.components.SwitchRow("Show the game master", "Quiet at night, in quiet hours and while driving.", settings.gameMaster) { on -> scope.launch { ctx.repo.prefs.setGameMaster(on) } }
        Note("Kept on this phone. Words only: it never changes a quest, a reward or your save, and it uses no internet.")
    }
}

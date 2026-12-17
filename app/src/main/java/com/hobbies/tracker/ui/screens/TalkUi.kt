package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.hobbies.tracker.story.StoryMemory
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

/** P6-04a: offered in Hobbies Test only until G21 closes for its memory half (D401; the memory part is built, D403). */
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
    // ChatGPT F02: the restore generation is taken before the story is read; a memory kept from this conversation after a
    // restore belongs to the save before it and is dropped.
    var gen by remember { mutableStateOf(Story.generation()) }
    // Read again when a restore ends, so the conversation (and its generation) belongs to the restored save.
    val restoring by com.hobbies.tracker.backup.RestoreGuard.flow.collectAsState()
    val story by produceState<Triple<StoryView, List<String>, List<com.hobbies.tracker.story.Legend>>?>(null, hero.asOf, restoring) {
        try { val g = Story.generation(); value = Triple(Story.visibleStory(ctx), Story.lockedPhrases(ctx), Story.prologue(ctx)); gen = g } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "talk story", e) }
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
    // ChatGPT F03: when these lines were put on screen: one stable occurrence per shown line for bookmarks.
    val shownAt = remember(lines) { System.currentTimeMillis() }
    // P6-04a save part (D247, D403): the significant events since the memory clock are remembered (local, story.db only).
    var memTick by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(hero.asOf, logs.size) {
        try { if (Story.rememberEvents(ctx)) memTick++ } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "talk memories", e) }
    }
    // One recall line at a plain greeting in a normal moment, checked like every other line.
    val recall by produceState<String?>(null, memTick, scene.context, scene.moment) {
        value = if (scene.moment != Talk.Moment.NORMAL || !scene.context.startsWith("open.")) null else try {
            Story.recall(ctx, "hero", LocalDate.now().toString())
                ?.takeIf { Talk.check(Talk.Said(Talk.Speaker.HERO, "recall", it), view, locked) != null }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "talk recall", e); null }
    }
    if (lines.isEmpty()) return
    val scope = rememberCoroutineScope()
    var answer by remember(hero.asOf) { mutableStateOf<Talk.Said?>(null) }
    var kept by remember(hero.asOf) { mutableStateOf(false) }
    val bubbles = TalkLive.bubbles(c, scene).take(3)
    /** Bookmarks one shown line word for word (the only way a line is kept; D247). */
    fun keep(s: Talk.Said) {
        val name = talkText(s, c).first.substringBefore(": ", "").ifBlank { c.hero }
        val who = if (s.speaker.kind == "companion") "companion" else "hero"
        scope.launch {
            try { if (Story.bookmark(ctx, gen, who, name, s, shownAt)) { kept = true; memTick++ } } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "talk bookmark", e) }
        }
    }
    Column(Modifier.padding(top = 8.dp)) {
        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = lines.joinToString(". ") { talkText(it, c).first } }) {
            lines.forEach { s ->
                val (t, action) = talkText(s, c)
                Text(if (action) t else "💬 $t", color = if (action) C.Faint else C.Muted, fontSize = 13.sp, fontStyle = if (action) FontStyle.Italic else FontStyle.Normal,
                    modifier = if (action || s.speaker.kind == "boss") Modifier else Modifier.clickable(onClickLabel = "Keep this line in memories") { keep(s) })
            }
            recall?.let { Text("💬 ${c.hero}: $it", color = C.Muted, fontSize = 13.sp) }
        }
        if (kept) Text("Kept in memories.", color = C.Faint, fontSize = 12.sp)
        answer?.let { a -> Text("💬 " + talkText(a, c).first, color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
        bubbles.forEach { b ->
            val q = Talk.question(c, b)
            TextAction(q, {
                answer = TalkLive.answer(c, scene, b, locked)
                // D247 C: a short automatic summary of the conversation topic (never the lines), once per topic per day.
                if (answer != null) scope.launch {
                    try { if (Story.rememberTalk(ctx, gen, "hero", b, TalkLive.summaryValues(c))) memTick++ } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "talk summary", e) }
                }
            }, description = "Ask: $q")
        }
    }
}

/**
 * P6-04a save part (D247, D403): what the characters remember, on this phone only (Hobbies Test only for now, D401):
 * read, edit, forget (removed at once) and share as text. Nothing is sent by the app.
 */
@Composable
fun MemoriesCard() {
    if (!TalkSwitch.offered) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    // ChatGPT F02: edit and forget carry the restore generation the list was read in (a stale list changes nothing).
    var gen by remember { mutableStateOf(Story.generation()) }
    val restoring by com.hobbies.tracker.backup.RestoreGuard.flow.collectAsState()
    val list by produceState<List<StoryMemory>?>(null, tick, restoring) {
        value = try { val g = Story.generation(); Story.memories(ctx).also { gen = g } } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "memories", e); emptyList() }
    }
    var editing by remember { mutableStateOf<StoryMemory?>(null) }
    var forgetting by remember { mutableStateOf<StoryMemory?>(null) }
    // P6-04a review F6: a forget refused during (or right after) a restore changed nothing; say so instead of staying silent.
    var refused by remember { mutableStateOf(false) }
    // Review fix: the note belongs to the last forget; a restore that starts or ends hides it again.
    LaunchedEffect(restoring) { refused = false }
    fun run(block: suspend () -> Unit) = scope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "memories", e) }
        tick++
    }
    HCard {
        com.hobbies.tracker.ui.components.CardTitle("What they remember", "Big moments on the road, a short note of what you talked about, and lines you kept.")
        val shown = list.orEmpty()
        if (refused) Note("That memory couldn't be forgotten just now. Try again in a moment.")
        if (list != null && shown.isEmpty()) Note("Nothing yet. Talk on the Hero screen, or tap a line there to keep it.")
        shown.take(MAX_SHOWN).forEach { m ->
            Text(m.summary, color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            androidx.compose.foundation.layout.Row {
                TextAction("Edit", { editing = m }, description = "Edit this memory")
                TextAction("Forget", { forgetting = m }, danger = true, description = "Forget this memory")
            }
        }
        if (shown.size > MAX_SHOWN) Note("And ${shown.size - MAX_SHOWN} older ones (in the shared text).")
        if (shown.isNotEmpty()) TextAction("Share as text", { run { shareMemories(ctx) } }, description = "Share all memories as text")
        Note("Kept on this phone and in your Hobbies backups. Never synced or sent. Forget removes it at once, also when an older backup is restored here.")
    }
    editing?.let { m ->
        var text by remember(m.id) { mutableStateOf(m.summary) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit memory") },
            text = { androidx.compose.material3.OutlinedTextField(text, { text = it.take(com.hobbies.tracker.story.Memories.MAX_SUMMARY) }, singleLine = true) },
            confirmButton = { TextAction("Save", { editing = null; run { Story.editMemory(ctx, gen, m.id, text) } }, enabled = text.isNotBlank()) },
            dismissButton = { TextAction("Cancel", { editing = null }) },
        )
    }
    forgetting?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("Forget this memory?") },
            text = { Text("It is removed at once and doesn't come back, also when an older backup is restored on this phone.") },
            confirmButton = { TextAction("Forget", { forgetting = null; refused = false; run {
                // Only when it is still there: a memory a restore already removed needs no second try.
                // Review fix: a forget that fails with an error (e.g. a full tombstone list) is refused too, not silent.
                val ok = try { Story.deleteMemory(ctx, gen, m.id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    CrashLog.error(ctx, "memories", e); false
                }
                if (!ok) refused = Story.memories(ctx).any { it.id == m.id }
            } }, danger = true) },
            dismissButton = { TextAction("Keep", { forgetting = null }) },
        )
    }
}

private const val MAX_SHOWN = 30

/** The plain-text export, as a file through Android's share sheet (cache only, overwritten next time; like the story export). */
private suspend fun shareMemories(c: android.content.Context) {
    // ChatGPT F05: written by the story code, never after a forget that happened while it was being made (then null).
    val f = Story.exportMemoriesFile(c) ?: return
    val uri = androidx.core.content.FileProvider.getUriForFile(c, "${c.packageName}.files", f)
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_STREAM, uri)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    c.startActivity(android.content.Intent.createChooser(send, "Share memories").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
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
        Note("Kept on this phone. Written lines only: no internet and nothing paid. They remember big moments and what you talked about (see below), and they never change a reward.")
    }
}

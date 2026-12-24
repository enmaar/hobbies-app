package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.appScope
import com.hobbies.tracker.completions
import com.hobbies.tracker.data.CompletionRules
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.NOTE_MAX
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.QUOTE_MAX
import com.hobbies.tracker.data.Recap
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.BigMoment
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.RecapFlow
import com.hobbies.tracker.ui.components.Confetti
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.fx.CelebrationStyle
import com.hobbies.tracker.ui.fx.Feedback
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** B17: true while a Boss defeated recap is on screen (other big moments wait, so two never overlap). */
object RecapGate {
    var showing by mutableStateOf(false)
}

/** What a recap shows about the moment's next title, read when it opens. */
private data class NextInfo(val current: Item?, val queued: Item?)

/**
 * B17: the one celebration of a completion, whichever way it was finished (this phone, the web, Claude, a linked app).
 * Shows the title, when it was finished, what it really earned (paid before this shows; never paid twice), the new
 * boss of that moment or a one-tap Add when the queue is empty, and an optional rating, note and favourite quote.
 *
 * Closeout F02/F03: the steps are in [RecapFlow] (no timeout; night/driving checked again right before it shows; marked
 * opened before it shows; acknowledged only after its rating, Bedtime promotion and rewards are saved, so a stop at any
 * point shows it again, quietly, and never loses the Bedtime promotion). Saving runs on the app's own scope, so closing
 * the screen or the app at that moment can't cancel it halfway.
 */
@Composable
fun CompletionRecaps(state: AppState, onAdd: (Moment) -> Unit, onChoose: (Moment) -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.appScope
    val inbox by ctx.completions.state.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = System.currentTimeMillis() } }
    val zone = remember { ZoneId.systemDefault() }
    val head = CompletionRules.next(inbox, now, zone)
    val flow = remember { RecapFlow(AndroidRecapPorts(ctx)) }
    var showing by remember { mutableStateOf<RecapFlow.Prepared?>(null) }
    var closing by remember { mutableStateOf(false) }
    var next by remember { mutableStateOf(NextInfo(null, null)) }

    LaunchedEffect(head?.key, showing == null, closing, now / 60_000) {
        if (head == null || showing != null || closing) return@LaunchedEffect
        val p = flow.prepare(head) ?: return@LaunchedEffect // not now: tried again next minute or on the next change
        val pick = ctx.repo.activeNow().firstOrNull { it.moment == head.moment && it.id != head.itemId }
        next = NextInfo(pick, ctx.repo.suggestNext(head.moment))
        showing = p
    }
    val isShowing = showing != null
    SideEffect { RecapGate.showing = isShowing }

    showing?.let { p ->
        BossDefeatedDialog(p.recap, p.item, p.reward, next, p.style, onClose = { rating, note, quote, then ->
            showing = null; closing = true
            val memories = if (rating == null && note == null && quote == null) null else RecapFlow.Memories(rating, note, quote)
            app.launch {
                try {
                    val promoted = flow.close(p, memories)
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        when (then) {
                            RecapAction.ADD -> onAdd(p.recap.moment)
                            RecapAction.CHOOSE -> onChoose(p.recap.moment)
                            RecapAction.START -> next.queued?.let { ctx.repo.makeActive(it.id); state.toast("${it.moment.emoji} ${it.title} is your current pick") }
                            RecapAction.NONE -> promoted?.let { state.toast("${it.moment.emoji} ${it.title} is ready for tonight") }
                        }
                    }
                } finally { closing = false }
            }
        })
    }

    // A linked app reached the end of a title: ask once (never at night or while driving, never over a recap).
    val ask = inbox.asks.firstOrNull()
    var askItem by remember { mutableStateOf<Item?>(null) }
    var dismissed by remember { mutableStateOf<com.hobbies.tracker.data.FinishAsk?>(null) }
    // Final closeout C04: the title is watched, so a question recorded before its linked-app report was saved shows up
    // as soon as that report lands (it is only a trigger: the title is read fresh below).
    val askedTitle by remember(ask?.itemId) { ask?.let { ctx.repo.item(it.itemId) } ?: kotlinx.coroutines.flow.flowOf(null) }.collectAsState(null)
    LaunchedEffect(ask, askedTitle, showing == null) {
        askItem = null
        if (ask == null || showing != null || ask == dismissed) return@LaunchedEffect
        while (Motion.celebrationNow(ctx) == CelebrationStyle.WAIT) delay(60_000)
        val i = ctx.repo.get(ask.itemId)
        when (com.hobbies.tracker.data.CompletionRules.askNow(ask, i)) {
            com.hobbies.tracker.data.CompletionRules.AskNow.DROP -> ctx.completions.answered(ask.itemId)
            // Its report may not be saved yet (F05: the question is recorded first): asked once the title is at its end.
            com.hobbies.tracker.data.CompletionRules.AskNow.WAIT -> Unit
            com.hobbies.tracker.data.CompletionRules.AskNow.ASK -> askItem = i
        }
    }
    val ai = askItem
    if (ai != null && ask != null && !ask.caughtUp && showing == null && head == null) AlertDialog(
        // Dismissing without an answer keeps the question for later (it isn't a "Not yet").
        onDismissRequest = { askItem = null; dismissed = ask },
        title = { Text("🎉 Did you finish ${ai.title}?") },
        text = { Text("Your linked app says you reached the end. Mark it finished?") },
        confirmButton = { TextButton(onClick = {
            askItem = null
            // F05: the question is forgotten only once the finish is saved; an interrupted finish asks again.
            app.launch {
                val cur = ctx.repo.get(ai.id)
                if (cur != null && cur.status != Status.FINISHED) state.finishNow(cur, cur.lastActivityAt ?: ask.at)
                if (ctx.repo.get(ai.id).let { it == null || it.status == Status.FINISHED }) ctx.completions.answered(ai.id)
            }
        }) { Text("Yes, finished!") } },
        dismissButton = { TextButton(onClick = { askItem = null; app.launch { ctx.completions.declined(ai.id) } }) { Text("Not yet") } },
        containerColor = C.Surface2,
    ) else if (ai != null && ask != null && ask.caughtUp && showing == null && head == null) {
        // B21 closeout F04: a linked app reached what is out of a title still running: "Caught up?", never a finish question.
        val unit = if (ai.type == com.hobbies.tracker.data.MediaType.MANGA) "chapter" else "episode"
        AlertDialog(
            // Dismissing without an answer keeps the question for later.
            onDismissRequest = { askItem = null; dismissed = ask },
            title = { Text("📚 Caught up with ${ai.title}?") },
            text = {
                Column {
                    Text("Your linked app says you reached the newest $unit that is out. It's still running, so this isn't the end.", color = C.Muted)
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = {
                        askItem = null
                        app.launch {
                            val cur = ctx.repo.get(ai.id)
                            if (cur != null && cur.status != Status.FINISHED) ctx.repo.moveTo(ai.id, com.hobbies.tracker.data.Place.CAUGHT_UP)
                            ctx.completions.answered(ai.id)
                        }
                    }) { Text("Wait for more (Caught up)", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
                    TextButton(onClick = { askItem = null; app.launch { ctx.completions.answered(ai.id) } }) { Text("Keep it as my pick") }
                    TextButton(onClick = {
                        askItem = null
                        app.launch {
                            val cur = ctx.repo.get(ai.id)
                            if (cur != null && cur.status != Status.FINISHED) state.finishNow(cur, cur.lastActivityAt ?: ask.at)
                            if (ctx.repo.get(ai.id).let { it == null || it.status == Status.FINISHED }) ctx.completions.answered(ai.id)
                        }
                    }) { Text("It's really finished", color = C.Muted) }
                }
            },
            confirmButton = {},
            containerColor = C.Surface2,
        )
    }
}

/** The phone's real pieces behind [RecapFlow]. */
internal class AndroidRecapPorts(private val ctx: android.content.Context) : RecapFlow.Ports {
    override suspend fun style() = Motion.celebrationNow(ctx)
    override suspend fun item(id: Long) = ctx.repo.get(id)
    override suspend fun reconcile() = ctx.completions.reconcile(ctx.repo.allNow())
    override fun canEarn() = ctx.rpgStore.canEarn()
    override suspend fun rewardRound() = runCatching { ctx.rpgStore.process() }
        .onFailure { com.hobbies.tracker.system.CrashLog.error(ctx, "recap reward round", it) }.getOrDefault(false)
    override fun reward(itemId: Long) = ctx.rpgStore.recapReward(itemId)
    override fun restoreGen() = com.hobbies.tracker.backup.RestoreGuard.generation
    override suspend fun opened(r: Recap) = ctx.completions.opened(r)
    override suspend fun rate(id: Long, rating: Int?, note: String?, quote: String?, finishedAt: Long, restoreGen: Long) =
        ctx.repo.rate(id, rating, note, quote, finishedAt, restoreGen)
    override suspend fun promoteNext(moment: Moment, restoreGen: Long) = ctx.repo.promoteNext(moment, restoreGen)
    override suspend fun takeReward(itemId: Long, restoreGen: Long) = ctx.rpgStore.takeRecapReward(itemId, restoreGen)
    override suspend fun acknowledge(r: Recap) = ctx.completions.shown(r)
}

enum class RecapAction { NONE, ADD, CHOOSE, START }

@Composable
private fun BossDefeatedDialog(
    r: Recap, item: Item, reward: BigMoment?, next: NextInfo, style: CelebrationStyle,
    onClose: (rating: Int?, note: String?, quote: String?, then: RecapAction) -> Unit,
) {
    val ctx = LocalContext.current
    val accent = item.moment.accent
    val full = style == CelebrationStyle.FULL && !r.again
    var stars by remember(r.key) { mutableIntStateOf(item.rating ?: 0) }
    var note by remember(r.key) { mutableStateOf(item.note.orEmpty()) }
    var quote by remember(r.key) { mutableStateOf(item.quoteText.orEmpty()) }
    var showQuote by remember(r.key) { mutableStateOf(item.quoteText != null) }
    fun close(then: RecapAction, keep: Boolean = true) =
        if (keep) onClose(stars.takeIf { it > 0 }, note, quote, then) else onClose(null, null, null, then)
    LaunchedEffect(r.key) {
        // B16 rules: sound and buzz only for a full celebration, by day, not driving, switch on, phone not silent.
        val nowStyle = Motion.celebrationNow(ctx)
        if (full && Feedback.allowSound(Feedback.soundOn(ctx), nowStyle == CelebrationStyle.WAIT, Feedback.ringerNormal(ctx), nowStyle)) launch { com.hobbies.tracker.rpg.Fanfare.play("kill") }
        if (full && Feedback.allowVibration(Feedback.vibrateOn(ctx), nowStyle == CelebrationStyle.WAIT, nowStyle)) Feedback.buzz(ctx)
    }
    // Restyle (D906): in a new skin, one proud full screen with the same answers (rating, note, quote, next step).
    if (com.hobbies.tracker.ui.screens.Mythic.on) {
        MythicFinishDialog(r, item, reward, next.current, next.queued, full, stars, { stars = it }, note, { note = it }, quote, { quote = it },
            showQuote, { showQuote = true }, close = { close(it) })
        return
    }
    Dialog(onDismissRequest = { close(RecapAction.NONE) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.padding(horizontal = 20.dp)) {
            Column(
                Modifier.clip(RoundedCornerShape(28.dp)).background(C.Surface2).heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState()).padding(22.dp).semantics { contentDescription = "Boss defeated recap" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Cover(item, Modifier.width(112.dp).height(160.dp).glow(accent, 22.dp, if (full) 0.6f else 0.3f).clip(RoundedCornerShape(18.dp)), emojiSize = 40)
                Spacer(Modifier.height(12.dp))
                Text(if (r.again) "🏁 Finished again" else "💀 Boss defeated!", color = accent, fontWeight = FontWeight.Black, fontSize = 22.sp)
                Text(item.title, style = MaterialTheme.typography.titleLarge, color = C.Text, textAlign = TextAlign.Center)
                Text("${item.moment.emoji} Finished ${finishedText(r.finishedAt)}", color = C.Faint, fontSize = 12.sp)

                // What this completion really earned (saved before this showed).
                val lines = reward?.lines.orEmpty()
                if (reward != null) {
                    Spacer(Modifier.height(12.dp))
                    Text("LOOT · ${reward.text.substringBefore(" ·")}", style = MaterialTheme.typography.labelSmall, color = C.Faint)
                    lines.forEach { Text(it, color = C.Amber, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
                } else if (r.again) {
                    Spacer(Modifier.height(8.dp))
                    Text("Its loot was earned the first time.", color = C.Muted, fontSize = 13.sp)
                }

                // What's next for this moment.
                Spacer(Modifier.height(14.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Surface).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        next.current != null && r.moment != Moment.BEDTIME -> {
                            Text("New boss for ${r.moment.label.lowercase()}", color = C.Muted, fontSize = 12.sp)
                            Text(next.current.title, color = C.Text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            Text("Ready when you are. Nothing starts by itself.", color = C.Faint, fontSize = 11.sp)
                            TextButton(onClick = { close(RecapAction.CHOOSE) }) { Text("Choose another", color = C.Muted) }
                        }
                        next.current != null -> {
                            Text("Current ${r.moment.label.lowercase()} pick", color = C.Muted, fontSize = 12.sp)
                            Text(next.current.title, color = C.Text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        }
                        next.queued != null && r.moment == Moment.BEDTIME && ProgressRules.PHONE_PROMOTES -> {
                            Text("Ready for tonight", color = C.Muted, fontSize = 12.sp)
                            Text(next.queued.title, color = C.Text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            TextButton(onClick = { close(RecapAction.CHOOSE) }) { Text("Choose another", color = C.Muted) }
                        }
                        next.queued != null -> {
                            Text("Up next for ${r.moment.label.lowercase()}", color = C.Muted, fontSize = 12.sp)
                            Text(next.queued.title, color = C.Text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            TextButton(onClick = { close(RecapAction.START) }) { Text("Make it the current pick", color = accent, fontWeight = FontWeight.Bold) }
                        }
                        else -> {
                            Text("Nothing queued for ${r.moment.label.lowercase()} yet.", color = C.Muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                            Button(onClick = { close(RecapAction.ADD) }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg)) { Text("＋ Add something", fontWeight = FontWeight.Bold) }
                        }
                    }
                }

                // Optional memories: rating, note, favourite quote. Skipping never changes the completion or its rewards.
                Spacer(Modifier.height(14.dp))
                MemoriesFields(stars, { stars = it }, note, { note = it }, quote, { quote = it }, showQuote, { showQuote = true })
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { close(RecapAction.NONE, keep = false) }) { Text("Skip", color = C.Muted) }
                    Button(onClick = { close(RecapAction.NONE) }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg)) { Text("Save to Hall of fame", fontWeight = FontWeight.Bold) }
                }
            }
            if (full) Confetti(Modifier.matchParentSize())
        }
    }
}

/** Stars, a short note and (optional) a favourite quote. Used by the recap and by "Edit" on a finished title's page. */
@Composable
fun MemoriesFields(
    stars: Int, onStars: (Int) -> Unit, note: String, onNote: (String) -> Unit,
    quote: String, onQuote: (String) -> Unit, showQuote: Boolean, onShowQuote: () -> Unit, withStars: Boolean = true,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        if (withStars) Text("How was it? (optional)", color = C.Muted, fontSize = 13.sp)
        // P7-09e (A11Y-5): the stars are one group of radio buttons; each says what a tap does and the current rating.
        if (withStars) Row(Modifier.selectableGroup()) {
            (1..5).forEach { n ->
                Text(
                    if (n <= stars) "★" else "☆",
                    color = if (n <= stars) C.Amber else C.Faint, fontSize = 34.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .semantics { contentDescription = "$n star${if (n == 1) "" else "s"}"; starState(n, stars)?.let { stateDescription = it } }
                        .selectable(selected = stars == n, role = Role.RadioButton) { onStars(if (stars == n) 0 else n) }.padding(4.dp),
                )
            }
        }
        OutlinedTextField(note, { onNote(it.take(NOTE_MAX)) }, label = { Text("One line to remember it by") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (showQuote) {
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(quote, { onQuote(it.take(QUOTE_MAX)) }, label = { Text("Favourite quote") }, maxLines = 4, modifier = Modifier.fillMaxWidth())
        } else TextButton(onClick = onShowQuote) { Text("＋ Add a favourite quote", color = C.Muted) }
    }
}

/** B17: change the rating, note and quote of a finished title later (its page). Never changes the completion or rewards. */
@Composable
fun MemoriesDialog(item: Item, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    // Closeout F05: saved on the app's own scope, so closing this dialog (or leaving the page) can't cancel the save.
    val scope = ctx.appScope
    var stars by remember(item.id) { mutableIntStateOf(item.rating ?: 0) }
    var note by remember(item.id) { mutableStateOf(item.note.orEmpty()) }
    var quote by remember(item.id) { mutableStateOf(item.quoteText.orEmpty()) }
    var showQuote by remember(item.id) { mutableStateOf(item.quoteText != null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your memories of ${item.title}") },
        text = { MemoriesFields(stars, { stars = it }, note, { note = it }, quote, { quote = it }, showQuote, { showQuote = true }) },
        confirmButton = { TextButton(onClick = { scope.launch { ctx.repo.rate(item.id, stars.takeIf { it > 0 }, note, quote) }; onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = C.Muted) } },
        containerColor = C.Surface2,
    )
}

private fun finishedText(t: Long): String =
    DateTimeFormatter.ofPattern("EEE d MMM, HH:mm").format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))

/**
 * P7-09e (A11Y-5): the extra state TalkBack says for star [n] when the rating is [stars] (0 = not rated): only the chosen
 * star names the rating; the others keep the plain "not selected" (or "Not rated" while nothing is chosen).
 */
internal fun starState(n: Int, stars: Int): String? = when {
    stars == 0 -> "Not rated"
    stars == n -> "Rated $stars of 5, tap again to clear"
    else -> null
}

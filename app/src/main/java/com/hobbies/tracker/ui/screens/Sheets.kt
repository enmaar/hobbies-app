package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.data.WhatNow
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.Prompt
import com.hobbies.tracker.ui.components.Confetti
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.GlowBar
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.externalAppName
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WhatNowSheet(state: AppState, onOpenItem: (Long) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()
    val all = snap?.items ?: emptyList()
    // P4-03 closeout F04: never a current pick of a switched-off moment, even for a moment while the switch settles.
    val active = com.hobbies.tracker.data.MomentSwitch.eligibleActive(all, settings.ui.offMoments)
    val smart = settings.ui.smartWhatNow
    // B22 (D75): optional questions. Never saved: they only re-rank while the sheet is open.
    var ask by remember { mutableStateOf(WhatNow.Ask()) }
    var reroll by remember(ask) { mutableIntStateOf(0) }
    // The six moment chips below are the manual override; null = follow the suggestion.
    var manual by remember { mutableStateOf<Moment?>(null) }
    // P4-03 (D102/D103): hidden AND switched-off moments are left out (Kobo by default).
    val out = settings.ui.outMoments
    val ranked = remember(snap, ask, smart, out, settings.bedtimeEnabled, settings.bedtimeHour, settings.bedtimeMinute) {
        if (!smart || snap == null) emptyList()
        else WhatNow.rank(all, snap!!.logs, ask, java.time.LocalDateTime.now(), System.currentTimeMillis(), java.time.ZoneId.systemDefault(), out, WhatNow.bedtimeOf(settings))
    }
    // DEF-29: with Smart off this is exactly the Continue bar's pick; DEF-27: nothing eligible = null, never a guess.
    val basic = remember(snap, smart, out, settings.bedtimeEnabled, settings.bedtimeHour, settings.bedtimeMinute) {
        snap?.let { WhatNow.quickPick(all, it.logs, false, out, WhatNow.bedtimeOf(settings)) }
    }
    val top = ranked.takeIf { it.isNotEmpty() }?.let { it[reroll % it.size] }
    // P4-03 closeout F04: a chip chosen before its moment was switched off no longer counts (falls back to the suggestion).
    val picked: Moment? = com.hobbies.tracker.data.MomentSwitch.manualOrNull(manual, settings.ui.offMoments) ?: top?.moment ?: basic?.moment
    // Only for colours when there is nothing to suggest (the empty state below never shows a moment's title).
    val chosen = picked ?: Moment.QUICK
    var surprise by remember(chosen) { mutableStateOf<Item?>(null) }
    val item = if (picked == null) null else active.firstOrNull { it.moment == chosen }
    val accent = chosen.accent
    val reason = when {
        com.hobbies.tracker.data.MomentSwitch.manualOrNull(manual, settings.ui.offMoments) != null -> Suggest.reason(chosen)
        top != null -> top.reason.trimEnd('.') + "."
        basic != null -> basic.reason
        else -> "Nothing to suggest right now."
    }

    // Screen fix 4 (D894): in a new skin the answer comes first (same picks, same actions; see MythicWhatNowSheet).
    if (Mythic.on) {
        val shown = surprise ?: item
        val canAnother = smart && manual == null && surprise == null && reroll < ranked.size - 1 // after one full round: a surprise from the queue
        MythicWhatNowSheet(
            shown = shown, surprised = surprise != null, picked = picked, chosen = chosen,
            manual = com.hobbies.tracker.data.MomentSwitch.manualOrNull(manual, settings.ui.offMoments), reason = reason,
            ask = ask, askable = smart && picked != null && chosen != Moment.CAR, offMoments = settings.ui.offMoments,
            appName = chosen.externalAppName(),
            onAsk = { manual = null; ask = it }, onMoment = { manual = it },
            onStart = { shown?.let { s -> if (chosen.externalAppName() != null) state.openExternal(chosen, settings) else state.start(s) }; onDismiss() },
            onAnother = when {
                canAnother -> ({ reroll++ })
                picked != null -> ({
                    scope.launch {
                        val r = WhatNow.surprisePool(ctx.repo.queued(chosen), if (smart) ask.mood else null).randomOrNull()
                        if (r == null) state.toast("Your ${chosen.label.lowercase()} queue is empty") else surprise = r
                    }
                    Unit
                })
                else -> null
            },
            onSwap = { surprise?.let { state.startNext(it) }; onDismiss() }, onKeep = { surprise = null },
            onDetails = { shown?.let { s -> onDismiss(); onOpenItem(s.id) } }, onDismiss = onDismiss,
        )
        return
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = C.Surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✨ What now?", style = MaterialTheme.typography.titleLarge, color = C.Text)
            Spacer(Modifier.height(4.dp))
            Text(reason, color = C.Muted, textAlign = TextAlign.Center)
            item?.let { Text(Suggest.story(it), color = accent, textAlign = TextAlign.Center) }
            // B22 (D75): "How much time?" and "What's your mood?" (optional, one tap; tap again to clear). Not for the car.
            if (smart && picked != null && chosen != Moment.CAR) {
                Spacer(Modifier.height(10.dp))
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WhatNow.Time.entries.forEach { t ->
                        AskChip("⏱ ${t.label}", ask.time == t, accent) { manual = null; ask = ask.copy(time = if (ask.time == t) null else t) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WhatNow.Mood.entries.forEach { m ->
                        AskChip("${m.emoji} ${m.label}", ask.mood == m, accent) { manual = null; ask = ask.copy(mood = if (ask.mood == m) null else m) }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            val shown = surprise ?: item
            if (shown != null) {
                Cover(shown, Modifier.width(150.dp).height(214.dp).glow(accent, 24.dp, 0.55f).clip(RoundedCornerShape(20.dp)), emojiSize = 48)
                Spacer(Modifier.height(16.dp))
                Text(
                    if (surprise != null) "🎲 FROM YOUR QUEUE" else "${chosen.emoji} ${chosen.label.uppercase()}",
                    style = MaterialTheme.typography.labelSmall, color = accent,
                )
                Text(shown.title, style = MaterialTheme.typography.headlineSmall, color = C.Text, textAlign = TextAlign.Center)
                if (surprise == null) {
                    Text(Progress.main(shown), color = C.Muted)
                    Spacer(Modifier.height(10.dp))
                    GlowBar(Progress.fraction(shown), accent, Modifier.padding(horizontal = 40.dp))
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (surprise != null) {
                        Button(onClick = { state.startNext(surprise!!); onDismiss() }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg)) {
                            Text("Swap it in", fontWeight = FontWeight.Bold)
                        }
                        Button(onClick = { surprise = null }, colors = ButtonDefaults.buttonColors(containerColor = C.Surface2, contentColor = C.Text)) { Text("Keep current") }
                    } else {
                        chosen.externalAppName()?.let { app ->
                            Button(onClick = { state.openExternal(chosen, settings); onDismiss() }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg)) {
                                Text("Open $app", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (chosen.externalAppName() == null) {
                            // No app to open (games, Kobo): "Let's go" starts the session right away.
                            Button(
                                onClick = { state.start(shown); onDismiss() },
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg),
                            ) { Text("▶ Start session", fontWeight = FontWeight.Bold) }
                        }
                        Button(
                            onClick = { onDismiss(); onOpenItem(shown.id) },
                            colors = ButtonDefaults.buttonColors(containerColor = C.Surface2, contentColor = C.Text),
                        ) { Text("Details") }
                    }
                }
            } else if (picked == null) {
                // P4-03 (D103): the honest empty state (no current pick that may be suggested now).
                Text("Pick something in Library, or choose a moment below.", color = C.Muted, textAlign = TextAlign.Center)
            } else {
                Text("Nothing picked for ${chosen.label} yet.", color = C.Muted)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // B22 (D75): the next best pick (cycles through your picks; the manual chips below always win).
                if (smart && manual == null && surprise == null && ranked.size > 1) {
                    TextButton(onClick = { reroll++ }) { Text("↻ Another idea", color = accent) }
                }
                if (picked != null) TextButton(onClick = {
                    scope.launch {
                        // B22: with a mood chosen, queued titles whose tags fit come first (all of them when none fit).
                        val r = WhatNow.surprisePool(ctx.repo.queued(chosen), if (smart) ask.mood else null).randomOrNull()
                        if (r == null) state.toast("Your ${chosen.label.lowercase()} queue is empty") else surprise = r
                    }
                }) { Text("🎲 Surprise me", color = accent) }
            }
            Spacer(Modifier.height(6.dp))
            Text("Something else?", color = C.Faint, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Moment.CAR to "Driving",
                    Moment.QUICK to "Just a few minutes",
                    Moment.KOBO to "Reading time",
                    Moment.DECK to "Deck time",
                    Moment.BIG_SCREEN to "TV is free",
                    Moment.BEDTIME to "In bed",
                ).filter { (m, _) -> m !in settings.ui.offMoments }.forEach { (m, label) ->
                    Box(
                        // P7-09e: 48 dp touch area around the unchanged chip.
                        Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(50)).background(if (m == picked) m.accent.copy(alpha = 0.25f) else C.Surface2)
                            // P7-09e (A11Y-5): one of a set (radio button) that says which moment is chosen.
                            .selectable(selected = m == picked, role = Role.RadioButton) { manual = m }.padding(horizontal = 14.dp, vertical = 8.dp)
                    ) { Text("${m.emoji} $label", color = if (m == picked) m.accent else C.Muted, fontSize = 13.sp) }
                }
            }
        }
    }
}

/** B22: one optional What now? question chip (time or mood). */
@Composable
private fun AskChip(label: String, selected: Boolean, accent: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Box(
        Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(50)).background(if (selected) accent.copy(alpha = 0.25f) else C.Surface2)
            // P7-09e (A11Y-5): TalkBack hears the role and whether it is chosen (tapping a chosen one clears it).
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClickLabel = if (selected) "Clear" else "Choose") { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) { Text(label, color = if (selected) accent else C.Muted, fontSize = 12.sp) }
}

/** Long-press on +1: choose how much to add, or set the exact number. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AmountSheet(state: AppState) {
    val item = state.amountFor ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = com.hobbies.tracker.ui.theme.skinTint(item.moment.accent)
    val options: List<Pair<String, Double>> = when (item.type) {
        MediaType.MANGA, MediaType.AUDIOBOOK -> listOf("+1 chapter" to 1.0, "+2" to 2.0, "+3" to 3.0, "+5" to 5.0, "+10" to 10.0)
        MediaType.EBOOK -> listOf("+1%" to 1.0, "+2%" to 2.0, "+5%" to 5.0, "+10%" to 10.0)
        MediaType.GAME -> listOf("+15 min" to 0.25, "+30 min" to 0.5, "+1 hour" to 1.0, "+2 hours" to 2.0, "+3 hours" to 3.0)
        MediaType.ANIME, MediaType.SERIES -> listOf("+1 episode" to 1.0, "+2" to 2.0, "+3" to 3.0)
    }
    var exact by remember(item.id) { mutableStateOf("") }
    val exactLabel = when (item.type) {
        MediaType.MANGA, MediaType.AUDIOBOOK -> "I'm on chapter…"
        MediaType.EBOOK -> "I'm at …%"
        MediaType.GAME -> "Total hours played"
        MediaType.ANIME, MediaType.SERIES -> "I've watched episode…"
    }
    ModalBottomSheet(onDismissRequest = { state.amountFor = null; state.amountAsked = null }, containerColor = C.Surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 20.dp)) {
            Text("${item.moment.emoji} ${item.title}", style = MaterialTheme.typography.titleMedium, color = C.Text)
            Text("Now: ${Progress.main(item)}", color = C.Muted, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                options.forEach { (label, amount) ->
                    Box(
                        Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.18f))
                            // P7-09e (A11Y-5): a button that names the title it adds to.
                            .clickable(role = Role.Button, onClickLabel = "Add to ${item.title}") {
                                if (state.amountFor == null) return@clickable // a second quick tap while the sheet closes adds nothing
                                state.amountFor = null
                                // D970: opened from "How far?": added only if no linked app moved the title meanwhile.
                                val asked = state.amountAsked?.takeIf { it.item.id == item.id }
                                if (asked != null) state.answerHowFar(asked, amount) else state.addAmount(item, amount)
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) { Text(label, color = accent, fontWeight = FontWeight.Bold) }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    exact, { exact = it.filter { c -> c.isDigit() || c == '.' }.take(6) },
                    label = { Text(exactLabel) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                Button(
                    enabled = exact.toDoubleOrNull() != null,
                    onClick = {
                        val v = exact.toDoubleOrNull() ?: return@Button
                        state.amountFor = null; state.amountAsked = null
                        scope.launch {
                            val i = ctx.repo.get(item.id) ?: return@launch
                            val diff = when (i.type) {
                                MediaType.MANGA, MediaType.AUDIOBOOK -> v - i.chapter
                                MediaType.EBOOK -> v.coerceAtMost(100.0) - i.percent
                                MediaType.GAME -> v - i.hoursPlayed
                                MediaType.ANIME, MediaType.SERIES -> v - i.episode
                            }
                            if (diff > 0) state.addAmount(i, diff)
                            else {
                                ctx.repo.save(
                                    when (i.type) {
                                        MediaType.MANGA, MediaType.AUDIOBOOK -> i.copy(chapter = v.toInt())
                                        MediaType.EBOOK -> i.copy(percent = v.toInt().coerceIn(0, 100))
                                        MediaType.GAME -> i.copy(hoursPlayed = v)
                                        MediaType.ANIME, MediaType.SERIES -> i.copy(episode = v.toInt())
                                    }
                                )
                                state.toast("Set to ${v.toInt()}")
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg),
                ) { Text("Set") }
            }
        }
    }
}

@Composable
fun PromptDialog(state: AppState, onChooseOther: (Moment) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    when (val p = state.prompt) {
        null -> {}
        is Prompt.LooksDone -> AlertDialog(
            onDismissRequest = { state.prompt = null },
            title = { Text("🎉 Did you finish ${p.item.title}?") },
            text = { Text("That looks like the end. Mark it finished and pick what's next?") },
            confirmButton = { TextButton(onClick = { state.prompt = null; state.finish(p.item, p.at) }) { Text("Yes, finished!") } },
            dismissButton = { TextButton(onClick = { state.prompt = null }) { Text("Not yet") } },
            containerColor = C.Surface2,
        )
        is Prompt.CaughtUp -> {
            val unit = if (p.item.type == com.hobbies.tracker.data.MediaType.MANGA) "chapter" else "episode"
            AlertDialog(
                onDismissRequest = { state.prompt = null },
                title = { Text("📚 Caught up with ${p.item.title}?") },
                text = {
                    Column {
                        Text("That's the newest $unit that is out. It's still running, so this isn't the end.", color = C.Muted)
                        Spacer(Modifier.height(10.dp))
                        TextButton(onClick = { state.prompt = null; state.moveTo(p.item, com.hobbies.tracker.data.Place.CAUGHT_UP) }) { Text("Wait for more (Caught up)", fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { state.prompt = null }) { Text("Keep it as my pick") }
                        TextButton(onClick = { state.prompt = null; state.finish(p.item, p.at) }) { Text("It's really finished", color = C.Muted) }
                    }
                },
                confirmButton = {},
                containerColor = C.Surface2,
            )
        }
        // Fresh-eyes idea 8 (D980): "Still into it?" One calm question; every answer keeps the progress.
        is Prompt.StillInto -> {
            // Review B3: the buttons answer only after a short moment, so a tap meant for Home (it opens ~1.5 s after
            // Home) can't move a title by accident.
            var ready by remember(p) { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(p) { kotlinx.coroutines.delay(700); ready = true }
            AlertDialog(
            onDismissRequest = { if (ready) state.prompt = null }, // a stray tap outside in the first moment never loses it
            title = { Text("💭 Still into ${p.item.title}?") },
            text = {
                Column {
                    Text("No progress for ${p.days} days. That's fine. Your progress stays saved, whatever you pick.", color = C.Muted)
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = { if (ready) { state.prompt = null; state.keepQuiet(p.item) } }) { Text("Keep it", fontWeight = FontWeight.Bold) }
                    p.next?.let { n -> TextButton(onClick = { if (ready) { state.prompt = null; state.swapQuiet(p.item, n) } }) { Text("Swap for ${n.title}") } }
                    TextButton(onClick = { if (ready) { state.prompt = null; state.moveTo(p.item, com.hobbies.tracker.data.Place.SOMEDAY) } }) { Text("Rest it in Someday", color = C.Muted) }
                }
            },
            confirmButton = {},
            containerColor = C.Surface2,
        )
        }
        is Prompt.Next -> {
            val next: Item? = p.next
            // At night the next show is set up for tomorrow, never started now.
            val night = remember(p) { com.hobbies.tracker.system.QuietHours.isQuiet() }
            AlertDialog(
                onDismissRequest = { state.prompt = null },
                title = {
                    Text(
                        when {
                            p.abandoned -> "${p.finished.title} is set aside for good"
                            p.caughtUp -> "📚 Caught up with ${p.finished.title}"
                            p.paused -> "⏸️ ${p.finished.title} is on hold"
                            night -> "🌙 Saved. Goodnight"
                            else -> "🏁 ${p.finished.title} finished!"
                        }
                    )
                },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        if (next != null) {
                            Text(if (night) "Ready for tomorrow:" else "Up next for ${p.finished.moment.label.lowercase()}:", color = C.Muted)
                            Spacer(Modifier.height(12.dp))
                            Cover(next, Modifier.width(110.dp).height(158.dp).glow(next.moment.accent, 16.dp, 0.5f).clip(RoundedCornerShape(16.dp)))
                            Spacer(Modifier.height(10.dp))
                            Text(next.title, fontWeight = FontWeight.Bold, color = C.Text, textAlign = TextAlign.Center)
                        } else {
                            Text("Nothing queued for ${p.finished.moment.label.lowercase()} yet. Add one when you feel like it.", color = C.Muted)
                        }
                    }
                },
                confirmButton = {
                    if (next != null && night) TextButton(onClick = { state.prompt = null; state.startNext(next, quiet = true) }) { Text("Tomorrow", color = next.moment.accent, fontWeight = FontWeight.Bold) }
                    else if (next != null) TextButton(onClick = { state.prompt = null; state.startNext(next) }) { Text("Start it", color = next.moment.accent, fontWeight = FontWeight.Bold) }
                    else if (night) TextButton(onClick = { state.prompt = null }) { Text("Goodnight") }
                    else TextButton(onClick = { state.prompt = null; onChooseOther(p.finished.moment) }) { Text("Add something") }
                },
                dismissButton = {
                    if (next != null) TextButton(onClick = { state.prompt = null; onChooseOther(p.finished.moment) }) { Text("Choose another", color = C.Muted) }
                    else if (!night) TextButton(onClick = { state.prompt = null }) { Text("Later", color = C.Muted) }
                },
                containerColor = C.Surface2,
            )
        }
    }
}

/**
 * D970 (owner pick 1): back from Mihon or Nuvio after Home's big button: "How far did you get?" +1, +2, Other amount
 * (the usual sheet) or Not yet. Each answer is the same +1 as anywhere else (one save, one Undo in the lane), and only
 * when the title hasn't moved since we asked (Trakt from the TV may land meanwhile).
 */
@Composable
fun HowFarDialog(state: AppState) {
    val h = state.howFar ?: return
    val item = h.item
    val accent = com.hobbies.tracker.ui.theme.skinTint(item.moment.accent)
    AlertDialog(
        onDismissRequest = { state.howFar = null },
        title = { Text("How far did you get?") },
        text = {
            Column {
                Text(item.title, color = C.Text, fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text(com.hobbies.tracker.data.ProgressView.of(item).main, color = C.Muted)
                Spacer(Modifier.height(10.dp))
                com.hobbies.tracker.data.StartFirst.choices(item.type).forEach { (label, amount) ->
                    TextButton(onClick = { state.answerHowFar(h, amount) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(label, color = accent, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = { state.answerHowFar(h, null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Other amount", color = C.Text) }
            }
        },
        confirmButton = { TextButton(onClick = { state.howFar = null }) { Text("Not yet", color = C.Muted) } },
        containerColor = C.Surface2,
    )
}

/**
 * D974: the big button for a manga while the scroll catcher is off. Without it Mihon can only search all sources (its
 * "pinned" page); with it, Hobbies opens your own copy in Mihon's library and taps Resume. Android greys the switch
 * out for apps installed from a file, so the steps start at App info.
 */
@Composable
fun MihonHelpDialog(state: AppState) {
    val item = state.mihonHelp ?: return
    val ctx = state.context
    val helper = ctx.getString(com.hobbies.tracker.R.string.scroll_catcher_name)
    AlertDialog(
        onDismissRequest = { state.mihonHelp = null },
        title = { Text("Open your exact manga?") },
        text = {
            Column {
                Text("Hobbies can open your own copy of ${item.title} in Mihon's library and tap Resume for you. It needs \"$helper\" switched on.", color = C.Text)
                Spacer(Modifier.height(10.dp))
                // Android only offers "Allow restricted settings" after a first try at the switch, so that try is step 1.
                Text("1. Accessibility › Installed apps › $helper: tap it once (Android says it's restricted).", color = C.Muted)
                Text("2. App info › the ⋮ menu (top right) › Allow restricted settings.", color = C.Muted)
                Text("3. Accessibility again › $helper › On. Then come back here.", color = C.Muted)
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = {
                    ctx.startActivity(com.hobbies.tracker.system.ScrollCatcherService.settingsIntent())
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Accessibility", color = C.Text) }
                TextButton(onClick = {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("App info", color = C.Text) }
            }
        },
        confirmButton = {
            TextButton(onClick = { state.mihonHelp = null; state.startFirst(item, skipHelp = true) }) {
                Text("Open Mihon", color = com.hobbies.tracker.ui.theme.skinTint(item.moment.accent), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = {
                state.mihonHelp = null
                com.hobbies.tracker.data.StartFirstStore.setHelpDone(ctx)
                state.startFirst(item, skipHelp = true)
            }) { Text("Don't ask again", color = C.Muted) }
        },
        containerColor = C.Surface2,
    )
}

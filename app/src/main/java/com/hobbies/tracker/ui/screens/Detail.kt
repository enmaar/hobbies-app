package com.hobbies.tracker.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.stateDescription
import com.hobbies.tracker.data.Place
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Replay
import com.hobbies.tracker.rpgStore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.Timer
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.GlowBar
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.externalAppName
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(itemId: Long, state: AppState, onBack: () -> Unit, onFindInfo: (Long) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val item by repo.item(itemId).collectAsState(initial = null)
    val settings by repo.prefs.flow.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    var momentMenu by remember { mutableStateOf(false) }
    var memories by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var linkDialog by remember { mutableStateOf(false) }
    var confirmReplay by remember { mutableStateOf(false) }
    var eraseHistory by remember { mutableStateOf(false) }
    // P5-09 (D218): the Abandon confirmation names the title's companion (Cancel changes nothing).
    var confirmAbandon by remember { mutableStateOf<Pair<com.hobbies.tracker.rpg.CompanionRec, com.hobbies.tracker.rpg.MarkGuard.Token?>?>(null) }
    var mihonSheet by remember { mutableStateOf(false) } // P7-03
    val heroState by ctx.rpgStore.state.collectAsState()
    val i = item ?: run {
        Box(Modifier.fillMaxSize().background(C.Bg))
        return
    }
    val accent = i.moment.accent
    // P5-09: abandoning a title whose companion is alive asks first; without one it moves as before.
    fun abandon() {
        val c = heroState.stable.companions[i.id.toString()]
        // Verification r1: a hero that can't change now (read-only, restore) gets the plain move; the companion waits.
        if (ctx.rpgStore.canChangeIdentity() && com.hobbies.tracker.rpg.Companions.active(heroState.stable) && c != null && com.hobbies.tracker.rpg.Companions.drawable(c) && !com.hobbies.tracker.rpg.Companions.fallen(c))
            confirmAbandon = c to ctx.rpgStore.identityToken()
        else state.moveTo(i, Place.ABANDONED)
    }

    // P4-03 (D102): a switched-off moment (Kobo) gets no current pick or Up next: those actions wait until it is on.
    val canPick = i.moment !in settings.ui.offMoments
    val statusActs = detailStatusActs(i, canPick, state, repo, scope, abandon = { abandon() }, replay = { confirmReplay = true })

    // Screen fix 2 (D892): in a new skin the title page is one screen (picture, progress, boss, Details), with +1, timer
    // and the app in a fixed bottom bar and the rare actions behind the three dots. Same actions, same dialogs.
    if (Mythic.on) MythicDetailBody(
        i, settings, state, statusActs, canPick, onBack, onFindInfo,
        onMoveMoment = { m -> scope.launch { repo.changeMoment(i.id, m) } },
        onSwapType = { other -> scope.launch { repo.save(i.copy(type = other)) } },
        onLink = { linkDialog = true }, onDelete = { confirmDelete = true }, onMemories = { memories = true },
        onMihon = { mihonSheet = true }, onSave = { scope.launch { repo.save(it) } },
        onFavorite = { scope.launch { repo.toggleFavorite(i.id) } },
        records = heroState.stable.runs[i.id.toString()].let { r -> r?.records.orEmpty().filter { !it.withdrawn } to (r?.run ?: 1) },
    ) else
    Box(Modifier.fillMaxSize().background(C.Bg)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            // Hero
            Box(Modifier.fillMaxWidth().height(340.dp)) {
                Cover(i, Modifier.fillMaxSize(), fallbackUrl = i.bannerUrl, emojiSize = 64)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(C.Bg.copy(alpha = 0.55f), C.Bg.copy(alpha = 0.75f), C.Bg))))
                Row(Modifier.align(Alignment.BottomStart).padding(16.dp), verticalAlignment = Alignment.Bottom) {
                    Cover(i, Modifier.width(120.dp).height(172.dp).glow(accent, 18.dp, 0.5f).clip(RoundedCornerShape(18.dp)), emojiSize = 40, shared = true)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${i.moment.emoji}  ${i.moment.label.uppercase()}", style = MaterialTheme.typography.labelSmall, color = accent)
                        Spacer(Modifier.height(4.dp))
                        Text(i.title, style = MaterialTheme.typography.headlineSmall, color = C.Text)
                        Text(listOfNotNull(i.type.label, i.creator, i.year).joinToString(" · "), color = C.Muted, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(i)
                            Spacer(Modifier.width(8.dp))
                            // B18: favourite on or off (filter "★ Favourites" in the Library).
                            Text(
                                if (i.isFavorite) "★ Favourite" else "☆ Favourite",
                                color = if (i.isFavorite) C.Amber else C.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                // P7-09d (A11Y-5): a real on/off toggle (Compose widens its touch area to 48 dp; the chip keeps its look and size).
                                modifier = Modifier.clip(RoundedCornerShape(50))
                                    .toggleable(value = i.isFavorite, role = Role.Switch) { scope.launch { repo.toggleFavorite(i.id) } }
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                    .semantics { stateDescription = if (i.isFavorite) "Favourite" else "Not a favourite" },
                            )
                        }
                        // B21 (D66): more is out of a caught-up title.
                        com.hobbies.tracker.data.CaughtUp.newOutText(i)?.let { Text("✨ ${it.replaceFirstChar { c -> c.uppercase() }}", color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp)) }
                    }
                }
            }

            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // Progress
                Surface(shape = RoundedCornerShape(22.dp), color = C.Surface) {
                    Column(Modifier.padding(16.dp)) {
                        Text("PROGRESS", style = MaterialTheme.typography.labelSmall, color = C.Faint)
                        Spacer(Modifier.height(6.dp))
                        // B13: the same words as Home: season vs series, current vs next, unknown vs not started.
                        val v = com.hobbies.tracker.data.ProgressView.of(i)
                        Text(v.main, color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        v.current?.let { Text(it, color = C.Muted) }
                        v.next?.let { Text(it, color = C.Text.copy(alpha = 0.85f)) }
                        v.extra?.let { Text(it, color = C.Muted) }
                        i.achievementPct?.let { Text("🏆 $it% of trophies / achievements", color = C.Muted) }
                        Spacer(Modifier.height(10.dp))
                        ProgressBarLine(v, accent, 8.dp, caption = false)
                        Text(v.barLabel, color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        Spacer(Modifier.height(14.dp))
                        ProgressEditor(i) { scope.launch { repo.save(it) } }
                    }
                }

                // B20: length, time left and expected finish (with "Find length" and your own length).
                LengthCard(i, state)

                // B25 (D87–D89): release alerts (status, per-title switch, snooze, link). Nothing here changes the title.
                ReleaseCard(i, state)

                // B22 (D74): mood / tags.
                TagsCard(i, accent)

                // Main actions
                // B18 closeout F04: a Someday or Abandoned title has no +1, no new timer and no "Open in" until it is moved
                // back on purpose (its own actions below). A timer that was already running for it can still be stopped.
                val running = settings.timerItemId == i.id
                if (i.status != Status.FINISHED && (!i.setAside || running)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!i.setAside) PlusButton(i.type.plusLabel, accent, onLongClick = { state.amountFor = i }, title = i.title) { state.plusOne(i) }
                        OutlinedButton(onClick = {
                            scope.launch {
                                if (running) { val m = Timer.stop(ctx); state.toast(if (m == null) com.hobbies.tracker.ui.NOT_SAVED else "Saved ${Progress.duration(m)}") } else Timer.start(ctx, i.id)
                            }
                        }, border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))) {
                            Icon(if (running) Icons.Filled.Stop else Icons.Filled.Timer, null, tint = accent)
                            Spacer(Modifier.width(6.dp))
                            Text(if (running) "Stop timer" else "Start timer", color = accent)
                        }
                    }
                }
                if (!i.setAside) i.moment.externalAppName()?.let { name ->
                    ActionRow(Icons.AutoMirrored.Filled.OpenInNew, "Open in $name", accent) {
                        if (i.moment == Moment.QUICK) mihonSheet = true else state.openExternal(i.moment, settings, i)
                    }
                }

                // P4-03 (D102): a switched-off moment (Kobo) gets no current pick or Up next: those actions wait until it is on.
                if (!canPick) Text(com.hobbies.tracker.data.MomentSwitch.offText(i.moment), color = C.Faint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp))
                Surface(shape = RoundedCornerShape(22.dp), color = C.Surface) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        // Screen fix 2 (D892): the same actions as a list, shared with the new skins' three-dots menu.
                        statusActs.forEach { ActionRow(it.icon, it.label, it.tint, it.onClick) }
                        Box {
                            ActionRow(Icons.Filled.SwapHoriz, "Move to another moment", C.Text) { momentMenu = true }
                            DropdownMenu(expanded = momentMenu, onDismissRequest = { momentMenu = false }) {
                                Moment.entries.filter { it != i.moment && it !in settings.ui.offMoments }.forEach { m ->
                                    DropdownMenuItem(text = { Text("${m.emoji} ${m.label}") }, onClick = {
                                        momentMenu = false; scope.launch { repo.changeMoment(i.id, m) }
                                    })
                                }
                            }
                        }
                        if (i.moment == Moment.BEDTIME) {
                            val other = if (i.type == MediaType.ANIME) MediaType.SERIES else MediaType.ANIME
                            ActionRow(Icons.Filled.SwapHoriz, "It's actually ${if (other == MediaType.ANIME) "an anime" else "a series"}", C.Text) { scope.launch { repo.save(i.copy(type = other)) } }
                        }
                        ActionRow(Icons.Filled.ImageSearch, "Find cover & info", C.Text) { onFindInfo(i.id) }
                        if (com.hobbies.tracker.sync.SyncLinks.sourcesFor(i).isNotEmpty())
                            ActionRow(Icons.Filled.Link, linkLabel(i), C.Text) { linkDialog = true }
                        ActionRow(Icons.Filled.Delete, "Delete", C.Error) { confirmDelete = true }
                    }
                }

                // B17: rating, note and favourite quote (also for B38's Trophy room); editable any time, never touches rewards.
                if (i.status == Status.FINISHED || i.rating != null || i.note != null || i.quoteText != null) {
                    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface, modifier = Modifier.clickable(onClickLabel = "Edit your verdict", role = Role.Button) { memories = true }) {
                        Column(Modifier.padding(16.dp).fillMaxWidth()) {
                            Text("YOUR VERDICT · EDIT", style = MaterialTheme.typography.labelSmall, color = C.Faint)
                            Spacer(Modifier.height(6.dp))
                            i.rating?.let { r -> Text("★".repeat(r) + "☆".repeat(5 - r), color = C.Amber, fontSize = 24.sp, modifier = Modifier.semantics { contentDescription = "Rated $r of 5" }) }
                            i.note?.let { n -> Text("“$n”", color = C.Text) }
                            i.quoteText?.let { q -> Text("❝ $q ❞", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
                            if (i.rating == null && i.note == null && i.quoteText == null) Text("Add a rating, a note or a favourite quote", color = C.Muted, fontSize = 14.sp)
                        }
                    }
                }
                // B21 (D67): every finished run of this title, kept for good (B38's Trophy Room builds on it).
                val runs = heroState.stable.runs[i.id.toString()]
                val records = runs?.records.orEmpty().filter { !it.withdrawn }
                if (records.isNotEmpty() || (runs?.run ?: 1) > 1) HistoryCard(records, runs?.run ?: 1, i)
                i.description?.let { d ->
                    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface, modifier = Modifier.animateContentSize()
                        .clickable(onClickLabel = if (expanded) "Show less" else "Show more", role = Role.Button) { expanded = !expanded }
                        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }) {
                        Column(Modifier.padding(16.dp)) {
                            Text("ABOUT", style = MaterialTheme.typography.labelSmall, color = C.Faint)
                            Spacer(Modifier.height(6.dp))
                            Text(d, color = C.Muted, maxLines = if (expanded) Int.MAX_VALUE else 5, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
        IconButton(onClick = onBack, modifier = Modifier.statusBarsPadding().padding(8.dp).clip(CircleShape).background(C.Bg.copy(alpha = 0.5f))) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text)
        }
    }

    if (memories) MemoriesDialog(i) { memories = false }
    if (linkDialog) com.hobbies.tracker.sync.LinkDialog(i, onDismiss = { linkDialog = false })
    if (mihonSheet) MihonSheet(i, settings, state, onDismiss = { mihonSheet = false })

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete ${i.title}?") },
        text = {
            Column {
                Text("Its progress will be removed. Rewards you earned stay.")
                // B21 (D69): finished runs stay in your history unless you choose otherwise.
                // P7-09d (A11Y-6): the row is the one checkbox (read once, with its role); the box itself only shows the state.
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 48.dp).toggleable(value = eraseHistory, role = Role.Checkbox) { eraseHistory = it }, verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = eraseHistory, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                    Text("Also erase its finished history", color = C.Text)
                }
            }
        },
        confirmButton = { TextButton(onClick = { confirmDelete = false; val erase = eraseHistory; scope.launch { repo.delete(i.id, erase); onBack() } }) { Text("Delete", color = C.Error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false; eraseHistory = false }) { Text("Keep") } },
        containerColor = C.Surface2,
    )

    confirmAbandon?.let { (c, token) ->
        AlertDialog(
            onDismissRequest = { confirmAbandon = null },
            title = { Text("Abandon ${i.title}?") },
            text = { Text("${c.name} will fall and rest in the memorial for good. If you ever pick ${i.title} up again, ${c.name} comes back. Your progress, history and rewards stay.") },
            confirmButton = { TextButton(onClick = { confirmAbandon = null; state.abandonWithFall(i, token) }) { Text("Abandon", color = C.Error) } },
            dismissButton = { TextButton(onClick = { confirmAbandon = null }) { Text("Cancel") } },
            containerColor = C.Surface2,
        )
    }

    if (confirmReplay) {
        val word = com.hobbies.tracker.ui.replayWord(i)
        AlertDialog(
            onDismissRequest = { confirmReplay = false },
            title = { Text("Start a $word of ${i.title}?") },
            text = { Text("Progress goes back to the start and it becomes your current ${i.moment.label.lowercase()} pick. Your earlier finish, its date, stars, notes and loot stay in its history. A fresh boss waits; its loot comes from what you log this time.") },
            confirmButton = { TextButton(onClick = { confirmReplay = false; state.replay(i) }) { Text("Start ${word}", fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { confirmReplay = false }) { Text("Not now") } },
            containerColor = C.Surface2,
        )
    }
}

/** One title-page action (a row in the current look, a menu entry in the new skins). */
internal class DetailAct(val icon: ImageVector, val label: String, val tint: Color, val onClick: () -> Unit)

/** Screen fix 2 (D892): "Stop playing", "Stop reading", "Stop listening" or "Stop watching", by kind of title. */
internal fun stopWord(t: MediaType): String = when (t) {
    MediaType.GAME -> "Stop playing"
    MediaType.MANGA, MediaType.EBOOK -> "Stop reading"
    MediaType.AUDIOBOOK -> "Stop listening"
    MediaType.ANIME, MediaType.SERIES -> "Stop watching"
}

/** Screen fix 2 (D892): the link row names only the apps this kind of title can link to ("Link to AniList (Mihon)"). */
internal fun linkLabel(i: Item): String = i.linkSource?.let { "Linked to ${com.hobbies.tracker.sync.SyncLinks.label(it)} · change" }
    ?: "Link to " + com.hobbies.tracker.sync.SyncLinks.sourcesFor(i).joinToString(" or ") { com.hobbies.tracker.sync.SyncLinks.label(it) }

/** The status actions of a title (what the current look lists first), in the same order as before. */
private fun detailStatusActs(i: Item, canPick: Boolean, state: AppState, repo: com.hobbies.tracker.data.Repository, scope: kotlinx.coroutines.CoroutineScope, abandon: () -> Unit, replay: () -> Unit): List<DetailAct> {
    val out = mutableListOf<DetailAct>()
    fun add(icon: ImageVector, label: String, onClick: () -> Unit) { out += DetailAct(icon, label, C.Text, onClick) }
    when (i.status) {
        Status.ACTIVE -> {
            add(Icons.Filled.Check, "Mark as finished") { state.finish(i) }
            add(Icons.Filled.Pause, "Pause (put on hold, keep your place)") { state.hold(i) }
            // B18: stopping on purpose is not the same as pausing; progress and history stay.
            add(Icons.Filled.Block, "${stopWord(i.type)} (abandon)") { abandon() }
            // B21 (D66): a manga or show that is still running: wait for more instead of finishing.
            if (com.hobbies.tracker.data.CaughtUp.applies(i)) add(Icons.Filled.HourglassEmpty, "I'm caught up (wait for more)") { state.moveTo(i, Place.CAUGHT_UP) }
        }
        Status.ON_HOLD -> when (i.place) {
            Place.SOMEDAY -> {
                if (canPick) add(Icons.AutoMirrored.Filled.PlaylistAdd, "Move to Up next") { state.moveTo(i, Place.UP_NEXT) }
                if (canPick) add(Icons.Filled.PlayArrow, "Start now (make it the current pick)") { state.moveTo(i, Place.NOW) }
                add(Icons.Filled.Check, "Mark as finished") { state.finish(i) }
            }
            Place.CAUGHT_UP -> {
                if (canPick) add(Icons.Filled.PlayArrow, "Resume (top of Up next)") { state.resume(i) }
                if (canPick) add(Icons.Filled.PlayArrow, "Start now (make it the current pick)") { state.moveTo(i, Place.NOW) }
                add(Icons.Filled.Pause, "Pause instead") { state.moveTo(i, Place.PAUSED) }
                add(Icons.Filled.Check, "It's really finished") { state.finish(i) }
            }
            Place.ABANDONED -> {
                if (canPick) add(Icons.Filled.PlayArrow, "Give it another go (make it the current pick)") { state.moveTo(i, Place.NOW) }
                if (canPick) add(Icons.AutoMirrored.Filled.PlaylistAdd, "Put back in Up next") { state.moveTo(i, Place.UP_NEXT) }
                add(Icons.Filled.AutoAwesome, "Move to Someday") { state.moveTo(i, Place.SOMEDAY) }
                add(Icons.Filled.Check, "Mark as finished") { state.finish(i) }
            }
            // P4-03 (D101): archived while Kobo is off. It comes back by itself when Kobo is switched on.
            Place.ARCHIVED -> {
                add(Icons.Filled.AutoAwesome, "Move to Someday") { state.moveTo(i, Place.SOMEDAY) }
                add(Icons.Filled.Check, "Mark as finished") { state.finish(i) }
            }
            else -> {
                if (canPick) add(Icons.Filled.PlayArrow, "Pick it back up (make it the current pick)") { scope.launch { repo.makeActive(i.id); state.toast("Welcome back to ${i.title}") } }
                if (canPick) add(Icons.AutoMirrored.Filled.Undo, "Put back in the queue") { scope.launch { repo.backToQueue(i.id) } }
                add(Icons.Filled.Block, "Stop for good (abandon)") { abandon() }
                if (com.hobbies.tracker.data.CaughtUp.applies(i)) add(Icons.Filled.HourglassEmpty, "I'm caught up (wait for more)") { state.moveTo(i, Place.CAUGHT_UP) }
                add(Icons.Filled.Check, "Mark as finished") { state.finish(i) }
            }
        }
        Status.UP_NEXT -> {
            add(Icons.Filled.PlayArrow, "Start now (make it the current pick)") { scope.launch { repo.makeActive(i.id); state.toast("Now the current ${i.moment.label.lowercase()} pick") } }
            add(Icons.Filled.VerticalAlignTop, "Move to top of queue") { scope.launch { repo.moveToTop(i.id) } }
            add(Icons.Filled.AutoAwesome, "Move to Someday (not now)") { state.moveTo(i, Place.SOMEDAY) }
            if (com.hobbies.tracker.data.CaughtUp.applies(i)) add(Icons.Filled.HourglassEmpty, "I'm caught up (wait for more)") { state.moveTo(i, Place.CAUGHT_UP) }
            add(Icons.Filled.Check, "Mark as finished") { state.finish(i) }
        }
        Status.FINISHED -> {
            // B21 (D67): a new run is its own explicit action; reopening (a correction) keeps the same run.
            if (canPick) add(Icons.Filled.Replay, "${com.hobbies.tracker.ui.replayWord(i).replaceFirstChar { it.uppercase() }} from the start") { replay() }
            if (canPick) add(Icons.Filled.PlayArrow, "Not finished yet (reopen)") { scope.launch { repo.makeActive(i.id) } }
            if (canPick) add(Icons.AutoMirrored.Filled.Undo, "Put back in the queue") { scope.launch { repo.backToQueue(i.id) } }
        }
    }
    return out
}

/** B21 (D67): the finished runs of one title, newest first. */
@Composable
internal fun HistoryCard(records: List<com.hobbies.tracker.rpg.CompletionRecord>, currentRun: Int, i: Item) {
    val fmt = remember { java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy") }
    fun day(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(fmt)
    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("HISTORY", style = MaterialTheme.typography.labelSmall, color = C.Faint)
            if (i.status != Status.FINISHED && currentRun > 1) Text("Now on ${com.hobbies.tracker.ui.replayWord(i)} #$currentRun", color = i.moment.accent, fontSize = 14.sp)
            records.sortedByDescending { it.finishedAt }.forEach { r ->
                Column {
                    Text((if (r.run > 1) "${com.hobbies.tracker.ui.replayWord(i).replaceFirstChar { it.uppercase() }} #${r.run}" else "First time") + " · finished ${day(r.finishedAt)}", color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    val line = listOfNotNull(r.startedAt?.let { "started ${day(it)}" }, r.progress.takeIf { it.isNotBlank() }, r.rating?.let { "★".repeat(it) }).joinToString(" · ")
                    if (line.isNotBlank()) Text(line, color = C.Muted, fontSize = 13.sp)
                    r.note?.let { Text("“$it”", color = C.Muted, fontSize = 13.sp) }
                    r.quote?.let { Text("❝ $it ❞", color = C.Faint, fontSize = 13.sp) }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(i: Item) {
    val (label, color) = when (i.status) {
        Status.ACTIVE -> "Current pick" to i.moment.accent
        Status.UP_NEXT -> "Up next" to C.Muted
        Status.ON_HOLD -> when (i.place) {
            Place.SOMEDAY -> "Someday" to C.Muted
            Place.ABANDONED -> "Abandoned" to C.Faint
            Place.CAUGHT_UP -> "Caught up" to i.moment.accent
            Place.ARCHIVED -> "Archived (${i.moment.label} off)" to C.Faint
            else -> "Paused" to C.Amber
        }
        Status.FINISHED -> "Finished" to C.Done
    }
    Box(Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint)
    }
}

/** Steppers and fields tailored to each type of hobby. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProgressEditor(i: Item, onChange: (Item) -> Unit) {
    val accent = i.moment.accent
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (i.type) {
            MediaType.AUDIOBOOK -> {
                Stepper("Chapter", i.chapter, accent) { onChange(i.copy(chapter = it)) }
                NumberField("Chapters total", i.totalChapters) { onChange(i.copy(totalChapters = it)) }
                NumberField("Time left (min)", i.minutesLeft) { onChange(i.copy(minutesLeft = it, totalMinutes = i.totalMinutes ?: it)) }
                NumberField("Total length (min)", i.totalMinutes) { onChange(i.copy(totalMinutes = it)) }
            }
            MediaType.EBOOK -> {
                Stepper("% read", i.percent, accent, step = 1, max = 100) { p ->
                    onChange(i.copy(percent = p, minutesLeft = i.totalMinutes?.let { (it * (100 - p) / 100.0).toInt() } ?: i.minutesLeft))
                }
                NumberField("Time left (min)", i.minutesLeft) { m ->
                    val total = if (m != null && i.percent in 0..99) (m / (1 - i.percent / 100.0)).toInt() else i.totalMinutes
                    onChange(i.copy(minutesLeft = m, totalMinutes = total))
                }
            }
            MediaType.MANGA -> {
                Stepper("Chapter", i.chapter, accent) { onChange(i.copy(chapter = it)) }
                NumberField("Chapters total", i.totalChapters) { onChange(i.copy(totalChapters = it)) }
            }
            MediaType.GAME -> {
                Stepper("Hours", i.hoursPlayed.toInt(), accent) { onChange(i.copy(hoursPlayed = it + (i.hoursPlayed - i.hoursPlayed.toInt()))) }
                Stepper("Complete %", i.percent, accent, step = 5, max = 100) { onChange(i.copy(percent = it)) }
            }
            MediaType.ANIME, MediaType.SERIES -> {
                Stepper("Season", i.season, accent, min = 1) { onChange(i.copy(season = it)) }
                Stepper("Episode", i.episode, accent) { onChange(i.copy(episode = it)) }
                NumberField("Episodes this season", i.episodesThisSeason) { n -> onChange(withEpisodesThisSeason(i, n)) }
            }
        }
    }
}

/**
 * [i] with [n] episodes in its current season (null = unknown, 0). D520: a season of 0 or less (web/Claude rows) is
 * written as season 1, never a crash; a season above [MAX_EDIT_SEASON] is left as it is (no list of a billion zeros).
 */
internal const val MAX_EDIT_SEASON = 1000

internal fun withEpisodesThisSeason(i: Item, n: Int?): Item {
    if (i.season > MAX_EDIT_SEASON) return i
    val s = i.season.coerceAtLeast(1)
    val counts = i.seasonCounts.toMutableList()
    while (counts.size < s) counts.add(0)
    counts[s - 1] = n ?: 0
    return i.copy(season = s, seasonEpisodes = counts.joinToString(","))
}

@Composable
private fun Stepper(label: String, value: Int, accent: Color, step: Int = 1, min: Int = 0, max: Int = 100000, onChange: (Int) -> Unit) {
    Column {
        Text(label, color = C.Faint, fontSize = 12.sp)
        // P7-09d (A11Y-7): the buttons name the field ("Less Chapter") and the row says its value ("Chapter 12").
        // Each button carries the value as its state, and the value is a polite live region, so a tap is followed by "Chapter 13".
        val state = Modifier.semantics { stateDescription = "$label $value" }
        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(C.Surface2), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onChange((value - step).coerceIn(min, max)) }, modifier = state) { Icon(Icons.Filled.Remove, stepperLabel("Less", label), tint = C.Muted) }
            Text("$value", color = C.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1,
                modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = "$label $value"; liveRegion = LiveRegionMode.Polite })
            IconButton(onClick = { onChange((value + step).coerceIn(min, max)) }, modifier = state) { Icon(Icons.Filled.Add, stepperLabel("More", label), tint = accent) }
        }
    }
}

/** P7-09d (A11Y-7): the spoken name of a Detail stepper button, e.g. "More Chapter", "Less % read". */
internal fun stepperLabel(dir: String, label: String): String = "$dir $label"

@Composable
private fun NumberField(label: String, value: Int?, onChange: (Int?) -> Unit) {
    var text by remember(value) { mutableStateOf(value?.toString() ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { t -> text = t.filter { it.isDigit() }.take(6); onChange(text.toIntOrNull()) },
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(150.dp),
    )
}

/**
 * P7-03 (D275 A, design §3): "Open in Mihon". An optional source link (never pre-filled from the clipboard, never stored:
 * it lives only while this dialog is open) or the exact title. Mihon can't be asked to add or download, so the hint
 * tells the owner what to tap there. The QUICK pick, its Up next and on-hold titles with an empty link keep today's library opener.
 */
@Composable
private fun MihonSheet(i: Item, settings: Settings, state: AppState, onDismiss: () -> Unit) {
    val pkg = settings.mihonPackage
    val ctx = LocalContext.current
    var link by remember { mutableStateOf("") }
    var missing by remember { mutableStateOf(false) }
    if (missing) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Mihon isn't installed") },
            text = { Text("Install Mihon, then try again. If you use a Mihon fork, put its package name in Settings › Apps.") },
            confirmButton = { TextButton(onClick = {
                onDismiss()
                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(com.hobbies.tracker.system.AppLinks.MIHON_SITE)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }) { Text("Mihon site") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
            containerColor = C.Surface2,
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open ${i.title} in Mihon") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                com.hobbies.tracker.ui.components.Field(link, { link = it }, "Source link (optional)", suggestions = false)
                Text("In Mihon, tap Add to library, then Download. No result? Open again with the link empty for a title search.", color = C.Muted, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = {
            val target = com.hobbies.tracker.system.MihonTarget.of(link, i.title)
            val owned = i.status == Status.ACTIVE || i.status == Status.UP_NEXT || i.status == Status.ON_HOLD
            val route = com.hobbies.tracker.system.MihonTarget.route(link, owned, com.hobbies.tracker.system.Launcher.isInstalled(ctx, pkg))
            link = ""
            com.hobbies.tracker.system.MihonOpener.cancel()
            if (route == com.hobbies.tracker.system.MihonTarget.Route.MISSING) { missing = true; return@TextButton }
            if (route == com.hobbies.tracker.system.MihonTarget.Route.HELPER) { onDismiss(); state.openExternal(i.moment, settings, i); return@TextButton }
            val r = com.hobbies.tracker.system.AppLinks.openInMihon(ctx, pkg, target, i.title)
            if (r.result == com.hobbies.tracker.system.AppLinks.MihonResult.MISSING) missing = true else onDismiss()
        }) { Text("Open", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = C.Surface2,
    )
}

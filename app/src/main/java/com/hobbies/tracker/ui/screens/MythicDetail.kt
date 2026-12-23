package com.hobbies.tracker.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.ui.theme.accent
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.Timer
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.externalAppName
import com.hobbies.tracker.ui.fx.FloatingPlus
import com.hobbies.tracker.ui.fx.pop
import com.hobbies.tracker.ui.fx.rememberPop
import kotlinx.coroutines.launch

/** Screen fix 2 (D892): the title page's pure rules (unit-tested). */
internal object MythicDetailRules {
    /** "Manga · Quick moments · current pick": the kind of title, its moment and where it stands. */
    fun subtitle(i: Item): String = listOf(i.type.label, i.moment.label, statusWords(i)).joinToString(" · ")

    fun statusWords(i: Item): String = when (i.status) {
        Status.ACTIVE -> "current pick"
        Status.UP_NEXT -> "up next"
        Status.FINISHED -> "finished"
        Status.ON_HOLD -> when (i.place) {
            Place.SOMEDAY -> "someday"
            Place.ABANDONED -> "abandoned"
            Place.CAUGHT_UP -> "caught up"
            Place.ARCHIVED -> "archived (${i.moment.label} off)"
            else -> "paused"
        }
    }

    /** The big bottom button: +1 while the title is being followed, else the first status action (Start now, Replay …). */
    fun plusShown(i: Item): Boolean = i.status != Status.FINISHED && !i.setAside

    /** The timer button: for a title you can log, or to stop a timer that already runs for it. */
    fun timerShown(i: Item, running: Boolean): Boolean = running || plusShown(i)

    /** What the Details row lists. */
    const val DETAILS_HINT = "length, tags, release alerts"
}

/**
 * Screen fix 2 (D892): the title page in a new skin. Its picture on top (the title's own skin panorama, banner, the
 * moment's painting or the cover), then progress, the title's boss, and one Details row (length, tags, release alerts)
 * and one About and history row that open in place. +1 (long press: another amount), the timer and the title's app sit
 * in a fixed bar at the bottom; Finished, Pause, Stop, Caught up, Move, Find cover, Link and Delete sit behind the three
 * dots. Every action and dialog is the current look's own (no function lost, nothing saved differently).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MythicDetailBody(
    i: Item, settings: Settings, state: AppState, statusActs: List<DetailAct>, canPick: Boolean,
    onBack: () -> Unit, onFindInfo: (Long) -> Unit,
    onMoveMoment: (Moment) -> Unit, onSwapType: (MediaType) -> Unit,
    onLink: () -> Unit, onDelete: () -> Unit, onMemories: () -> Unit, onMihon: () -> Unit,
    onSave: (Item) -> Unit, onFavorite: () -> Unit,
    records: Pair<List<com.hobbies.tracker.rpg.CompletionRecord>, Int>,
) {
    val ctx = LocalContext.current
    val t = Mythic.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var momentMenu by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    var about by rememberSaveable { mutableStateOf(false) }
    val running = settings.timerItemId == i.id
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val rpg by ctx.rpgStore.state.collectAsState()
    val hb = rememberHomeBoss(snap, rpg, settings, prefer = i.id)?.takeIf { it.boss.item.id == i.id } // never another title's boss
    var bossOpen by remember { mutableStateOf<HomeBoss?>(null) }

    CompositionLocalProvider(LocalMythic provides t) {
        Box(Modifier.fillMaxSize().background(t.canvas)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 104.dp)) {
                DetailPicture(i, t)
                Column(Modifier.padding(horizontal = Mythic.SIDE.dp), verticalArrangement = Arrangement.spacedBy(Mythic.GAP.dp)) {
                    // Progress (with the steppers one tap away: "correct it").
                    MythicPanel(Modifier.fillMaxWidth().animateContentSize()) {
                        Column {
                            val v = remember(i) { ProgressView.of(i) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(v.main, color = t.text, style = Mythic.h3, modifier = Modifier.weight(1f))
                                Text(if (editing) "Done" else "✎ correct it", color = t.accent, style = Mythic.label,
                                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).heightIn(min = 48.dp)
                                        .clickable(role = Role.Button, onClickLabel = if (editing) "Close the progress editor" else "Correct the progress") { editing = !editing }
                                        .padding(horizontal = 10.dp, vertical = 15.dp))
                            }
                            Spacer(Modifier.height(6.dp))
                            ProgressBarLine(v, t.accent, 7.dp, caption = false)
                            Spacer(Modifier.height(6.dp))
                            listOfNotNull(v.current, v.next, v.extra, v.barLabel).filter { it.isNotBlank() }.distinct().forEach { Text(it, color = t.muted, style = Mythic.small) }
                            i.achievementPct?.let { Text("🏆 $it% of trophies / achievements", color = t.muted, style = Mythic.small) }
                            if (editing) { Spacer(Modifier.height(12.dp)); ProgressEditor(i, onSave) }
                        }
                    }
                    // The title's boss (only while it fights for this title): the same strip as Home, tap = the boss view.
                    hb?.let { b -> HomeBossStrip(b, inPanel = false, onOpen = { bossOpen = b }) }
                    if (!canPick) Text(com.hobbies.tracker.data.MomentSwitch.offText(i.moment), color = t.muted, style = Mythic.small, modifier = Modifier.padding(horizontal = 4.dp))
                    // Details and About: the rest of the old page, one tap each, opened in place.
                    MythicPanel(Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(vertical = 2.dp)) {
                        Column {
                            FoldRow("Details", MythicDetailRules.DETAILS_HINT, details) { details = !details }
                            HorizontalDivider(Modifier.padding(horizontal = 15.dp), color = t.line)
                            FoldRow("About and history", null, about) { about = !about }
                        }
                    }
                    if (details) {
                        LengthCard(i, state)
                        ReleaseCard(i, state)
                        TagsCard(i, i.moment.accent)
                    }
                    if (about) AboutAndHistory(i, records, onMemories)
                }
            }

            // The top buttons over the picture: back, favourite, the three dots.
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Round { MythicIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack) }
                Spacer(Modifier.weight(1f))
                Round(Modifier.semantics { stateDescription = if (i.isFavorite) "Favourite" else "Not a favourite" }) {
                    MythicIconButton(if (i.isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder, if (i.isFavorite) "Remove from favourites" else "Add to favourites", onFavorite,
                        tint = if (i.isFavorite) com.hobbies.tracker.ui.theme.C.Amber else t.text)
                }
                Spacer(Modifier.width(8.dp))
                Box {
                    Round { MythicIconButton(Icons.Filled.MoreVert, "More actions", { menu = true }) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = t.surface) {
                        statusActs.forEach { a -> MenuRow(a.icon, a.label, t.text) { menu = false; a.onClick() } }
                        if (statusActs.isNotEmpty()) HorizontalDivider(color = t.line)
                        MenuRow(Icons.Filled.SwapHoriz, "Move to another moment", t.text) { menu = false; momentMenu = true }
                        if (i.moment == Moment.BEDTIME) {
                            val other = if (i.type == MediaType.ANIME) MediaType.SERIES else MediaType.ANIME
                            MenuRow(Icons.Filled.SwapHoriz, "It's actually ${if (other == MediaType.ANIME) "an anime" else "a series"}", t.text) { menu = false; onSwapType(other) }
                        }
                        MenuRow(Icons.Filled.ImageSearch, "Find cover & info", t.text) { menu = false; onFindInfo(i.id) }
                        if (com.hobbies.tracker.sync.SyncLinks.sourcesFor(i).isNotEmpty()) MenuRow(Icons.Filled.Link, linkLabel(i), t.text) { menu = false; onLink() }
                        HorizontalDivider(color = t.line)
                        MenuRow(Icons.Filled.Delete, "Delete", com.hobbies.tracker.ui.theme.C.Error) { menu = false; onDelete() }
                    }
                    DropdownMenu(expanded = momentMenu, onDismissRequest = { momentMenu = false }, containerColor = t.surface) {
                        Moment.entries.filter { it != i.moment && it !in settings.ui.offMoments }.forEach { m ->
                            DropdownMenuItem(text = { Text("${m.emoji} ${m.label}", color = t.text) }, onClick = { momentMenu = false; onMoveMoment(m) })
                        }
                    }
                }
            }

            // The fixed bottom bar: timer, the big +1 (or the title's next step), the title's app.
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to t.canvas.copy(alpha = 0.92f), 1f to t.canvas))
                    .navigationBarsPadding().padding(start = Mythic.SIDE.dp, end = Mythic.SIDE.dp, top = 18.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (MythicDetailRules.timerShown(i, running)) SquareButton(if (running) Icons.Filled.Stop else Icons.Filled.Timer, if (running) "Stop timer" else "Start timer", running) {
                    scope.launch {
                        if (running) { val m = Timer.stop(ctx); state.toast(if (m == null) com.hobbies.tracker.ui.NOT_SAVED else "Saved ${Progress.duration(m)}") } else Timer.start(ctx, i.id)
                    }
                }
                Box(Modifier.weight(1f)) {
                    when {
                        MythicDetailRules.plusShown(i) -> BigPlus(i, state)
                        else -> statusActs.firstOrNull { it.icon != Icons.Filled.Check }?.let { a -> MythicPrimary(a.label.substringBefore(" ("), a.onClick, Modifier.fillMaxWidth(), minHeight = 56.dp) }
                    }
                }
                if (!i.setAside) i.moment.externalAppName()?.let { name ->
                    SquareButton(Icons.Outlined.NorthEast, "Open in $name", false) {
                        if (i.moment == Moment.QUICK) onMihon() else state.openExternal(i.moment, settings, i)
                    }
                }
            }
        }
    }
    bossOpen?.let { b -> BossOverview(b.boss, b.fight, rpg, snap?.logs.orEmpty()) { bossOpen = null } }
}

/** The picture on top: 380 dp, faded into the canvas, with the title and its line at the bottom. */
@Composable
private fun DetailPicture(i: Item, t: Mythic.Tokens) {
    val pano = SkinArt.remember("media_" + SkinPlusRules.key(i.title) + "_" + SkinPlusRules.word(t.skin))
    val momentArt = if (pano == null && i.bannerUrl.isNullOrEmpty() && i.coverUrl.isNullOrEmpty()) SkinArt.remember(MythicLibraryRules.momentArt(i.moment, t.index)) else null
    Box(Modifier.fillMaxWidth().height(380.dp)) {
        Box(Modifier.matchParentSize().clearAndSetSemantics { }) {
            when {
                // The character cards keep the face in the upper part: crop mostly from the bottom.
                pano != null -> Image(pano, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -0.6f))
                !i.bannerUrl.isNullOrEmpty() -> coil.compose.AsyncImage(i.bannerUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                momentArt != null -> Image(momentArt, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Cover(i, Modifier.fillMaxSize(), emojiSize = 64, alignment = Alignment.TopCenter, shared = true)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.22f to Color.Transparent, 0.62f to Color.Transparent, 1f to t.canvas)))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = Mythic.SIDE.dp, end = Mythic.SIDE.dp, bottom = 12.dp)) {
            Text(i.title, color = Color.White, style = Mythic.h2.copy(shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.75f), androidx.compose.ui.geometry.Offset(0f, 2f), 8f)),
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            Text(MythicDetailRules.subtitle(i), color = Color.White.copy(alpha = 0.86f), style = Mythic.small)
            i.creator?.takeIf { it.isNotBlank() }?.let { c -> Text(listOfNotNull(c, i.year).joinToString(" · "), color = Color.White.copy(alpha = 0.7f), style = Mythic.small) }
            // B21 (D66): more is out of a caught-up title.
            com.hobbies.tracker.data.CaughtUp.newOutText(i)?.let { Text("✨ ${it.replaceFirstChar { c -> c.uppercase() }}", color = t.accent, style = Mythic.bodyBold, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

@Composable
private fun Round(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Box(modifier.clip(CircleShape).background(Color(0x99060B14))) { content() }

@Composable
private fun MenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) =
    DropdownMenuItem(text = { Text(label, color = tint, style = Mythic.body) }, onClick = onClick,
        leadingIcon = { Icon(icon, null, tint = tint.copy(alpha = 0.85f), modifier = Modifier.size(20.dp)) })

@Composable
private fun FoldRow(title: String, hint: String?, open: Boolean, onClick: () -> Unit) {
    val t = LocalMythic.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open", onClick = onClick)
            .semantics { stateDescription = if (open) "Open" else "Closed" }.padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = t.text, style = Mythic.bodyBold, modifier = Modifier.weight(1f))
        hint?.let { Text(it, color = t.muted, style = Mythic.small, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false)) }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = t.muted, modifier = Modifier.padding(start = 4.dp).size(20.dp).graphicsLayer { rotationZ = if (open) 90f else 0f })
    }
}

@Composable
private fun AboutAndHistory(i: Item, records: Pair<List<com.hobbies.tracker.rpg.CompletionRecord>, Int>, onMemories: () -> Unit) {
    val t = LocalMythic.current
    // B17: rating, note and favourite quote, editable any time.
    MythicPanel(Modifier.fillMaxWidth().clickable(onClickLabel = "Edit your verdict", role = Role.Button, onClick = onMemories)) {
        Column {
            Text("Your verdict · edit", color = t.muted, style = Mythic.label)
            Spacer(Modifier.height(4.dp))
            i.rating?.let { r -> Text("★".repeat(r) + "☆".repeat(5 - r), color = com.hobbies.tracker.ui.theme.C.Amber, fontSize = 22.sp, modifier = Modifier.semantics { contentDescription = "Rated $r of 5" }) }
            i.note?.let { n -> Text("“$n”", color = t.text, style = Mythic.body) }
            i.quoteText?.let { q -> Text("❝ $q ❞", color = t.muted, style = Mythic.small) }
            if (i.rating == null && i.note == null && i.quoteText == null) Text("Add a rating, a note or a favourite quote", color = t.muted, style = Mythic.small)
        }
    }
    val (recs, run) = records
    if (recs.isNotEmpty() || run > 1) HistoryCard(recs, run, i)
    i.description?.let { d ->
        MythicPanel(Modifier.fillMaxWidth()) {
            Column {
                Text("About", color = t.muted, style = Mythic.label)
                Spacer(Modifier.height(4.dp))
                Text(d, color = t.text.copy(alpha = 0.86f), style = Mythic.small.copy(fontSize = 14.sp, lineHeight = 20.sp))
            }
        }
    }
}

@Composable
private fun SquareButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Box(
        Modifier.size(56.dp).clip(shape).background(t.surface.copy(alpha = 0.95f)).border(1.dp, if (on) t.accent else t.line, shape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (on) t.accent else t.text, modifier = Modifier.size(22.dp)) }
}

/** The big +1: the same tap and long press as Home's (+1, or "add a different amount"), with its pop and floating "+1". */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BigPlus(i: Item, state: AppState) {
    val t = LocalMythic.current
    val haptics = LocalHapticFeedback.current
    val popper = rememberPop()
    var taps by remember { mutableIntStateOf(0) }
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).pop(popper).clip(shape)
                .background(Brush.verticalGradient(listOf(t.accent, lerpColor(t.accent, Color.Black, 0.14f))))
                .semantics { contentDescription = plusSpoken(i.type.plusLabel, i.title) }
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = "add a different amount",
                    onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); popper.pop(); taps++; state.plusOne(i) },
                    onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); state.amountFor = i },
                ),
            contentAlignment = Alignment.Center,
        ) { Text(i.type.plusLabel, color = t.onAccent, style = Mythic.bodyBold.copy(fontSize = 17.sp), modifier = Modifier.clearAndSetSemantics { }) }
        FloatingPlus(i.type.plusLabel, t.accent, taps, Modifier.matchParentSize())
    }
}

package com.hobbies.tracker.ui.screens

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.hobbies.tracker.ui.theme.W1
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.ui.fx.pop
import com.hobbies.tracker.data.BarMode
import com.hobbies.tracker.data.BarScreen
import com.hobbies.tracker.data.ContinueBar
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.WindDown
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.externalAppName
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.LocalUi
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * B14: the Continue bar, just above the tabs on Home and Hero.
 * - It has its own solid space (the screen's content ends above it), so it never covers a card, Hero stats or the tabs.
 * - Normal: about 64dp with cover, title, the next step and +1. One line: 48dp. Very large text or landscape: one line.
 * - ⋮ menu: one line / normal, Hide for today, Continue bar settings. Settings › Home & moments: per screen on/off.
 * - On Home it steps aside while the top card already is the same moment (it would only repeat it).
 * - A running session timer always shows here, so Stop and save is one tap away.
 * - It steps aside for the keyboard.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NowBar(state: AppState, screen: BarScreen, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val items = snap?.items.orEmpty()
    val timed = items.firstOrNull { settings.timerItemId > 0 && it.id == settings.timerItemId }
    val pick = nowPick(snap, settings.ui, com.hobbies.tracker.data.WhatNow.bedtimeOf(settings))
    val item = pick?.let { p -> items.firstOrNull { it.moment == p.moment && it.status == Status.ACTIVE } }
    val today = LocalDate.now().toString()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val keyboard = WindowInsets.isImeVisible
    val cramped = ContinueBar.cramped(LocalDensity.current.fontScale, landscape)
    // B1b: on Home the resting dock carries the focus title's timer and +1 (bound by id, never the suggestion).
    val focus = if (screen == BarScreen.HOME) items.firstOrNull { it.id == state.homeFocusItemId && it.status == Status.ACTIVE } else null
    // Review A1: after tonight's episodes the Bedtime pick keeps the calm moon bar (never a big +1 at bedtime).
    val bedtimeDone = focus?.moment == Moment.BEDTIME && WindDown.isNight() && (snap?.bedtimeEpisodesTonight ?: 0) >= settings.bedtimeEpisodes
    // D971 (owner, 2026-12-24): a game's session runs on the big button itself, so the resting dock stays while it runs.
    val gameRun = focus != null && timed != null && timed.id == focus.id && com.hobbies.tracker.data.StartFirst.timesOnButton(focus.moment)
    val rest = focus != null && ContinueBar.restDock(screen, settings.bar, today, timed != null && !gameRun, hasFocus = true, keyboardOpen = keyboard, cramped = cramped, bedtimeDone = bedtimeDone)
    val mode = if (rest) BarMode.FULL else ContinueBar.mode(
        screen = screen, prefs = settings.bar, today = today,
        timerRunning = timed != null, hasPick = item != null,
        redundant = item != null && state.homeTopMoment == item.moment,
        keyboardOpen = keyboard,
        cramped = cramped,
    )
    // Wave 1 (D786): tell Home which running session the dock shows, so its card doesn't repeat Stop and +1.
    val dockTimer = if (mode != BarMode.HIDDEN && timed != null) timed.id else -1L
    val dockPlusShown = dockTimer >= 0 && mode == BarMode.FULL
    // Two docks can be on screen for a moment (the village's and the tab bar's during a screen change): each one owns
    // what it wrote, and a dock that leaves clears the values only if it was the last to write them.
    val me = remember { Any() }
    val restId = if (rest) focus!!.id else -1L
    LaunchedEffect(dockTimer, dockPlusShown, restId) { state.dockOwner = me; state.dockTimerId = dockTimer; state.dockTimerPlus = dockPlusShown; state.dockRestId = restId }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (state.dockOwner === me) { state.dockOwner = null; state.dockTimerId = -1L; state.dockTimerPlus = false; state.dockRestId = -1L } } }
    val still = LocalMotion.current == MotionLevel.OFF
    // Keep the last thing shown while the bar slides away, so it doesn't go blank mid-animation.
    val last = remember { arrayOf(mode) }
    if (mode != BarMode.HIDDEN) last[0] = mode
    AnimatedVisibility(
        visible = mode != BarMode.HIDDEN,
        enter = if (still) EnterTransition.None else expandVertically() + fadeIn(),
        exit = if (still) ExitTransition.None else shrinkVertically() + fadeOut(),
    ) {
        val small = last[0] == BarMode.SMALL
        val scope = rememberCoroutineScope()
        val menu = BarMenu(
            small = small,
            canHide = timed == null,
            onSize = { scope.launch { ctx.repo.prefs.updateBar { it.copy(small = !small) } } },
            onHide = {
                scope.launch { ctx.repo.prefs.updateBar { it.copy(hiddenOn = today) } }
                state.toast("Continue bar hidden for today. Settings › Home & moments brings it back.")
            },
            onSettings = onSettings,
        )
        Box(modifier) {
            when {
                // B1b round 2 (F01): named as soon as the focus title can't be fully read (shade, list edge, scrolled away).
                // D971: only a game's own running session keeps the resting dock (rest is false for any other timer).
                rest -> RestDock(state, focus!!, settings, menu, named = state.homeTopMoment != focus.moment || !state.focusTitleReadable)
                timed != null -> TimerBar(state, timed, settings, small, menu)
                item != null -> PickBar(state, item, settings, small, menu, snap?.bedtimeEpisodesTonight ?: 0)
            }
        }
    }
}

/** The ⋮ menu's choices. */
private class BarMenu(val small: Boolean, val canHide: Boolean, val onSize: () -> Unit, val onHide: () -> Unit, val onSettings: () -> Unit)

private val Shape = RoundedCornerShape(20.dp)

/** B1b round 2 (F04): the resting dock's matching Timer and More boxes. */
private val DockBox = RoundedCornerShape(18.dp)

/**
 * One solid surface for every state of the bar: no see-through gradient and no glow. Wave 1 (D786): the raised
 * Warm Midnight plane with a quiet divider edge; the moment's color is only the small dot by the title.
 */
@Composable
private fun BarSurface(accent: Color, small: Boolean, clickLabel: String?, onClick: (() -> Unit)?, menu: BarMenu, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (small) 48.dp else 64.dp)
            .clip(Shape).background(C.Surface2).border(1.dp, C.Line, Shape)
            .let { m -> if (onClick != null) m.clickable(onClickLabel = clickLabel, onClick = onClick) else m }
            .padding(start = if (small) 12.dp else 8.dp, end = 0.dp, top = if (small) 2.dp else 6.dp, bottom = if (small) 2.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        // B1a: an 8 dp gap, so Save / +1 and ⋮ never share a touch edge.
        Spacer(Modifier.width(8.dp))
        MoreButton(menu)
    }
}

@Composable
private fun MoreButton(menu: BarMenu, boxed: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (boxed) {
            // B1b round 2 (F04): the resting dock's More matches the Timer box (56 dp, same outline and outlined icon).
            Box(
                Modifier.size(56.dp).clip(DockBox).background(boxFill()).border(1.dp, C.Outline, DockBox)
                    .clickable(onClickLabel = "Continue bar options", role = androidx.compose.ui.semantics.Role.Button) { open = true }
                    .semantics { contentDescription = "Continue bar options" },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.MoreVert, null, tint = C.Text, modifier = Modifier.size(24.dp)) }
        } else IconButton(onClick = { open = true }, modifier = Modifier.size(width = 40.dp, height = 48.dp)) {
            Icon(Icons.Filled.MoreVert, "Continue bar options", tint = C.Muted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = C.Sheet) {
            // B1b round 2 (F06): on the resting Home dock, one line hands +1 and the timer back to the top card; say so.
            val one = if (boxed) "Make it one line (+1 goes back to the card)" else "Make it one line"
            DropdownMenuItem(text = { Text(if (menu.small) "Make it bigger" else one) }, onClick = { open = false; menu.onSize() })
            if (menu.canHide) DropdownMenuItem(text = { Text("Hide for today") }, onClick = { open = false; menu.onHide() })
            DropdownMenuItem(text = { Text("Continue bar settings") }, onClick = { open = false; menu.onSettings() })
        }
    }
}

@Composable
private fun PickBar(state: AppState, item: Item, settings: Settings, small: Boolean, menu: BarMenu, tonight: Int) {
    val accent = item.moment.accent
    // Bedtime is the one place the app helps you stop: after tonight's episodes there's nothing to start.
    if (item.moment == Moment.BEDTIME && WindDown.isNight() && tonight >= settings.bedtimeEpisodes) {
        BarSurface(accent, small, null, null, menu) {
            Text("🌙", fontSize = 20.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("That's your $tonight tonight", color = C.Text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!small) Text("Phone down, lights off. Sleep well.", color = C.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        return
    }
    val app = item.moment.externalAppName()
    val pv = ProgressView.of(item)
    val step = pv.next ?: pv.short
    BarSurface(accent, small, if (app != null) "Continue in $app" else "Start a session", { state.start(item) }, menu) {
        if (small) {
            Text(item.moment.emoji, fontSize = 18.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(pv.short, color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            BarArt(item)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(accent))
                    Spacer(Modifier.width(6.dp))
                    Text("Continue · ${item.moment.label}", style = W1.meta.copy(fontWeight = FontWeight.SemiBold), color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(item.title, color = C.Text, style = W1.action, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(step, color = C.Muted, style = W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        // B1a: the unit-aware short label and the quiet style (the leading filled +1 is on Home's focus card).
        PlusButton(dockPlus(item.type.plusLabel), C.Violet, onLongClick = { state.amountFor = item }, title = item.title, step = item.type.plusLabel, quiet = true) { state.plusOne(item) }
    }
}

@Composable
private fun TimerBar(state: AppState, timed: Item, settings: Settings, small: Boolean, menu: BarMenu) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(settings.timerStart) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val time = com.hobbies.tracker.data.StartFirst.elapsed(now - settings.timerStart)
    val accent = timed.moment.accent
    // Wave 1 (D786, owner card 1): the title, a big steady time and ONE Save in your accent (the same handler as
    // before: [AppState.stopTimer] = Timer.stop, the very call the card's Stop made). +1 stays one quiet tap here.
    // The surface itself no longer saves on a tap (a miss next to +1 must not end the session); Save is its own button.
    BarSurface(accent, small, null, null, menu) {
        Column(Modifier.weight(1f).padding(start = 4.dp).semantics(mergeDescendants = true) { contentDescription = "Session running: ${timed.title}, $time" }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(accent))
                Spacer(Modifier.width(6.dp))
                // B1a round 2 (F09): the running title gets two lines, so a timer on another title than the top pick is
                // recognisable by its real name (never shortened by us); compact docks keep one line.
                Text(timed.title, color = C.Text, style = W1.secondary, maxLines = if (small) 1 else 2, overflow = TextOverflow.Ellipsis)
            }
            // D825 (skins only; the current look is unchanged): the running time never clips ("0:00:"): the big timer type only where it fits.
            val roomy = !skinOn() || (LocalConfiguration.current.screenWidthDp >= 400 && LocalDensity.current.fontScale <= 1.15f)
            Text(time, color = C.Text, style = if (small || !roomy) W1.action.copy(fontFeatureSettings = "tnum", fontSize = 20.sp) else W1.timer, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(4.dp))
        if (!small) {
            val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
            val label = dockPlus(timed.type.plusLabel)
            // B1a: a clearly tappable quiet pill (never a Save lookalike), 8 dp apart from Save.
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(quietFill(C.Violet))
                    .let { m -> m.semantics { contentDescription = plusSpoken(timed.type.plusLabel, timed.title) } }
                    .combinedClickableCompat(onLongLabel = "add a different amount", onLong = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); state.amountFor = timed }) {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove); state.plusOne(timed)
                    }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = C.Violet, style = W1.action, modifier = Modifier.clearAndSetSemanticsCompat()) }
            Spacer(Modifier.width(8.dp))
        }
        Box(
            Modifier.heightIn(min = if (small) 48.dp else 56.dp).clip(RoundedCornerShape(16.dp)).background(skinFill())
                .clickable(onClickLabel = "Stop and save the session") { state.stopTimer(timed.title) }
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Save", color = if (skinOn()) C.OnPrimary else C.Bg, style = W1.dock) }
    }
}

/**
 * B1b (Sanctuary Home, owner card 2026-12-21 "Approve B1b look"): the resting dock right above the tabs, the
 * reference's [Timer] [+1 chapter] [More]. Bound to Home's focus title by id (never a guess): the timer starts a session
 * for it, the big +1 adds one step (hold for an amount, the same sheet as the card), More is the Continue bar menu.
 * While Home's panel for that title is scrolled away, the +1 also names the title ("+1 ch · Title"), so its target is
 * never ambiguous. The panel leaves out its own +1 and timer meanwhile (one of each on screen).
 * B2a's confirm/Undo lane will sit just above this row (not built here).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RestDock(state: AppState, item: Item, settings: Settings, menu: BarMenu, named: Boolean) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val popper = com.hobbies.tracker.ui.fx.rememberPop()
    var taps by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val step = item.type.plusLabel
    // Phase 8 P1 (D820): a skin's dock says the real next step ("Log chapter 710", the mockups' words) when it is a plain
    // chapter or episode; the action is the same +1 (TalkBack keeps "Add 1 chapter to <title>").
    val skinned = com.hobbies.tracker.ui.theme.Skins.current != com.hobbies.tracker.ui.theme.Skin.CLASSIC
    val label = if (named) dockPlus(step) + " · " + item.title else if (skinned && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 360) SkinHomeRules.logWords(com.hobbies.tracker.data.ProgressView.of(item)) ?: step else step
    // Review B2 (Hobbies Test only): the label is hidden from accessibility (no repeated TalkBack), so the capture script
    // reads which one shows from this log line instead of guessing from the picture.
    androidx.compose.runtime.LaunchedEffect(named, item.id) { if (com.hobbies.tracker.BuildConfig.IS_TEST) android.util.Log.i("P8Dock", "named=$named item=${item.id}") }
    // B1b round 2 (Art Director B1b-F04): one very soft shared plane behind the three controls, drawn into the dock's
    // existing 6 dp margin (no extra height); Timer and More get the same rounded box, outline and outlined icon, so the
    // lavender +1 stays the one strong shape.
    val plane = C.Surface.copy(alpha = 0.92f)
    val planeEdge = C.Line.copy(alpha = 0.55f)
    // Phase 8 P1 (D825): in a skin the dock is the mockups' raised metal plate (lit top, darker foot).
    val planeTop = if (skinned) C.Surface2 else plane
    // D970/D971 (owner picks 1 and 9, 2026-12-24): start first, log after. Mihon and Nuvio: the big button opens the app
    // and "How far?" follows when you're back. Games: the big button starts the session timer and the time runs on it
    // (tap again = Save). Everything else keeps the big +1.
    val kind = when {
        com.hobbies.tracker.data.StartFirst.opensApp(item.moment) -> DockKind.OPEN
        com.hobbies.tracker.data.StartFirst.timesOnButton(item.moment) -> DockKind.GAME
        else -> DockKind.PLUS
    }
    val running = kind == DockKind.GAME && settings.timerItemId == item.id
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (running) LaunchedEffect(settings.timerStart) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val time = com.hobbies.tracker.data.StartFirst.elapsed(now - settings.timerStart)
    val bigLabel = when {
        kind == DockKind.OPEN -> com.hobbies.tracker.data.StartFirst.openWords(item.moment, item.title, named)
        running -> if (named) "■ $time · Save · ${item.title}" else "■ $time · Save"
        kind == DockKind.GAME -> if (named) "▶ Play · ${item.title}" else "▶ Start playing"
        else -> label
    }
    val spoken = when {
        kind == DockKind.OPEN -> "Open ${item.moment.externalAppName()} for ${item.title}. You'll be asked how far you got when you come back"
        // Review F2: the same spoken names as the timer elsewhere ("Start a session timer for …", "Session running: …").
        running -> "Session running: ${item.title}, $time. Stop and save"
        kind == DockKind.GAME -> "Start a session timer for ${item.title}"
        else -> plusSpoken(step, item.title)
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).drawBehind {
            val m = 6.dp.toPx()
            val r = androidx.compose.ui.geometry.CornerRadius(24.dp.toPx())
            val tl = androidx.compose.ui.geometry.Offset(-m, -m)
            val sz = androidx.compose.ui.geometry.Size(size.width + 2 * m, size.height + 2 * m)
            if (skinned) drawRoundRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(planeTop, plane), startY = tl.y, endY = tl.y + sz.height), tl, sz, r)
            else drawRoundRect(plane, tl, sz, r)
            drawRoundRect(planeEdge, tl, sz, r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (kind == DockKind.PLUS) Box(
            Modifier.size(56.dp).clip(DockBox).background(boxFill()).border(1.dp, C.Outline, DockBox)
                .semantics { contentDescription = "Start a session timer for ${item.title}" }
                .clickable(onClickLabel = "Start a session timer for ${item.title}", role = androidx.compose.ui.semantics.Role.Button) {
                    homeActions(state, settings).toggleTimer(item, false)
                },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Timer, null, tint = C.Text, modifier = Modifier.size(26.dp)) }
        // D970/D971: when the big button opens the app or runs the game's timer, +1 moves into this box (one quiet tap,
        // hold for an amount), so logging stays one tap away.
        else Box(
            Modifier.heightIn(min = 56.dp).widthIn(min = 56.dp).pop(popper).clip(DockBox).background(boxFill()).border(1.dp, C.Outline, DockBox)
                .semantics { contentDescription = plusSpoken(step, item.title) }
                .combinedClickable(
                    role = androidx.compose.ui.semantics.Role.Button,
                    onLongClickLabel = "add a different amount",
                    onClick = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove); popper.pop(); taps++; state.plusOne(item) },
                    onLongClick = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); state.amountFor = item },
                )
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(dockPlus(step), color = C.Text, style = W1.action, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
            com.hobbies.tracker.ui.fx.FloatingPlus(dockPlus(step), C.Violet, taps, Modifier.matchParentSize())
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).let { if (kind == DockKind.PLUS) it.pop(popper) else it }.clip(RoundedCornerShape(18.dp)).background(skinFill())
                    .semantics { contentDescription = spoken }
                    .combinedClickable(
                        role = androidx.compose.ui.semantics.Role.Button,
                        // Review F8: only the +1 button holds for an amount (the box beside Open/Play has it).
                        onLongClickLabel = if (kind == DockKind.PLUS) "add a different amount" else null,
                        onClick = {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            when {
                                kind == DockKind.OPEN -> state.startFirst(item)
                                kind == DockKind.GAME && running -> state.stopTimer(item.title)
                                kind == DockKind.GAME -> homeActions(state, settings).toggleTimer(item, false)
                                else -> { popper.pop(); taps++; state.plusOne(item) }
                            }
                        },
                        onLongClick = if (kind == DockKind.PLUS) ({ haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); state.amountFor = item }) else null,
                    )
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Review B4: once the title is named, a smaller two-line label so similar titles stay distinguishable.
                val bigStyle = if (named) W1.action.copy(fontWeight = FontWeight.Bold) else if (skinned) (com.hobbies.tracker.ui.theme.SkinType.current?.button ?: W1.dock) else W1.dock
                // Review F11: steady digits, so the running time never jitters or re-wraps each second.
                Text(bigLabel, color = if (skinned) C.OnPrimary else C.Bg, style = if (running) bigStyle.copy(fontFeatureSettings = "tnum") else bigStyle, maxLines = if (named) 2 else 1,
                    overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.clearAndSetSemantics { })
            }
            if (kind == DockKind.PLUS) com.hobbies.tracker.ui.fx.FloatingPlus(dockPlus(step), C.Violet, taps, Modifier.matchParentSize())
        }
        Spacer(Modifier.width(10.dp))
        MoreButton(menu, boxed = true)
    }
}

/** D970/D971: what the resting dock's big button does. */
private enum class DockKind { PLUS, OPEN, GAME }

/** The dock's short +1 label: "+1 ch", "+1 ep", "+1 h", "+5%". */
internal fun dockPlus(plusLabel: String): String {
    val unit = plusLabel.substringAfter(' ', "")
    val short = when (unit) { "chapter" -> "ch"; "episode" -> "ep"; "hour" -> "h"; else -> unit }
    return (plusLabel.substringBefore(' ') + " " + short).trim()
}

/** A clickable with a long-press (the dock's quiet +1). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onLongLabel: String, onLong: () -> Unit, onClick: () -> Unit) =
    this.combinedClickable(role = androidx.compose.ui.semantics.Role.Button, onLongClickLabel = onLongLabel, onLongClick = onLong, onClick = onClick)

private fun Modifier.clearAndSetSemanticsCompat() = this.clearAndSetSemantics { }

/** The bar's picture: the cover, or (Cover artwork off in Appearance) the moment's emoji on its color. */
@Composable
private fun BarArt(item: Item) {
    if (LocalUi.current.covers) {
        Cover(item, Modifier.width(36.dp).height(50.dp).clip(RoundedCornerShape(8.dp)), emojiSize = 16)
    } else {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(item.moment.accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Text(item.moment.emoji, fontSize = 18.sp)
        }
    }
}

/** Phase 8 P1 (D825): whether a skin is on (the real app is always CLASSIC). */
private fun skinOn(): Boolean = com.hobbies.tracker.ui.theme.Skins.current != com.hobbies.tracker.ui.theme.Skin.CLASSIC

/** The primary action's fill: flat in the current look; in a skin a lit, dimensional button (light top, deeper foot). */
private fun skinFill(): androidx.compose.ui.graphics.Brush {
    val c = C.Violet
    if (!skinOn()) return androidx.compose.ui.graphics.SolidColor(c)
    return androidx.compose.ui.graphics.Brush.verticalGradient(
        0f to androidx.compose.ui.graphics.lerp(c, Color.White, 0.28f), 0.45f to c, 1f to androidx.compose.ui.graphics.lerp(c, Color.Black, 0.22f),
    )
}

/** The dock's Timer and More boxes: flat in the current look; brushed metal in a skin. */
private fun boxFill(): androidx.compose.ui.graphics.Brush {
    if (!skinOn()) return androidx.compose.ui.graphics.SolidColor(C.Surface2)
    return androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(C.Surface2, Color.White, 0.08f), C.Surface2, androidx.compose.ui.graphics.lerp(C.Surface2, Color.Black, 0.25f)))
}

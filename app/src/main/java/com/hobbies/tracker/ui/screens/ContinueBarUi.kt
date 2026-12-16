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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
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
    val mode = ContinueBar.mode(
        screen = screen, prefs = settings.bar, today = today,
        timerRunning = timed != null, hasPick = item != null,
        redundant = item != null && state.homeTopMoment == item.moment,
        keyboardOpen = WindowInsets.isImeVisible,
        cramped = ContinueBar.cramped(LocalDensity.current.fontScale, landscape),
    )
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
                timed != null -> TimerBar(state, timed, settings, small, menu)
                item != null -> PickBar(state, item, settings, small, menu, snap?.bedtimeEpisodesTonight ?: 0)
            }
        }
    }
}

/** The ⋮ menu's choices. */
private class BarMenu(val small: Boolean, val canHide: Boolean, val onSize: () -> Unit, val onHide: () -> Unit, val onSettings: () -> Unit)

private val Shape = RoundedCornerShape(18.dp)

/** One solid surface for every state of the bar: no see-through gradient and no glow, a thin accent edge. */
@Composable
private fun BarSurface(accent: Color, small: Boolean, clickLabel: String?, onClick: (() -> Unit)?, menu: BarMenu, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (small) 48.dp else 64.dp)
            .clip(Shape).background(C.Surface2).border(1.dp, accent.copy(alpha = 0.45f), Shape)
            .let { m -> if (onClick != null) m.clickable(onClickLabel = clickLabel, onClick = onClick) else m }
            .padding(start = if (small) 12.dp else 8.dp, end = 0.dp, top = if (small) 2.dp else 6.dp, bottom = if (small) 2.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        MoreButton(menu)
    }
}

@Composable
private fun MoreButton(menu: BarMenu) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(width = 40.dp, height = 48.dp)) {
            Icon(Icons.Filled.MoreVert, "Continue bar options", tint = C.Muted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = C.Surface2) {
            DropdownMenuItem(text = { Text(if (menu.small) "Make it bigger" else "Make it one line") }, onClick = { open = false; menu.onSize() })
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
                Text("▶ CONTINUE · ${item.moment.label.uppercase()}", style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.title, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(step, color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        PlusButton(item.type.plusLabel.substringBefore(' '), accent, onLongClick = { state.amountFor = item }, title = item.title, step = item.type.plusLabel) { state.plusOne(item) }
    }
}

@Composable
private fun TimerBar(state: AppState, timed: Item, settings: Settings, small: Boolean, menu: BarMenu) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(settings.timerStart) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val secs = ((now - settings.timerStart) / 1000).coerceAtLeast(0)
    val time = "%d:%02d:%02d".format(secs / 3600, (secs % 3600) / 60, secs % 60)
    val accent = timed.moment.accent
    BarSurface(accent, small, "Stop and save the session", { state.stopTimer(timed.title) }, menu) {
        if (!small) {
            BarArt(timed)
            Spacer(Modifier.width(10.dp))
        } else {
            Text("⏱", fontSize = 18.sp)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f).semantics { contentDescription = "Session running: ${timed.title}, $time" }) {
            if (!small) Text("${timed.moment.emoji} SESSION RUNNING", style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1)
            Text(timed.title, color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(time, color = accent, fontWeight = FontWeight.Bold, fontSize = if (small) 12.sp else 14.sp)
        }
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(accent).clickable(onClickLabel = "Stop and save the session") { state.stopTimer(timed.title) }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Stop, null, tint = C.Bg)
            Spacer(Modifier.width(4.dp))
            Text("Save", color = C.Bg, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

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

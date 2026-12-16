package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hobbies.tracker.data.BarPrefs
import com.hobbies.tracker.data.HomeOrder
import com.hobbies.tracker.data.HomeOrderMode
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UiPrefs
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.CardDivider
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.LocalUi
import com.hobbies.tracker.ui.theme.Space
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.launch

/** The overview summary of Settings › Home & moments. */
fun homeSummary(u: UiPrefs): String {
    // P4-03: switched-off moments (Kobo by default) are neither shown nor counted as hidden.
    val shown = HomeOrder.visible(u, null).size
    val hidden = (u.hiddenMoments - u.offMoments).size
    return "${u.order.label} order · $shown moments shown" + (if (hidden > 0) ", $hidden hidden" else "") + if (u.offMoments.isNotEmpty()) " · Kobo off" else ""
}

/**
 * B13: Settings › Home & moments: Smart or your own order, drag to reorder (or Move up/down from the handle's menu and
 * TalkBack actions), and show or hide each moment. Nothing here changes a title, its progress or its Up next queue.
 */
fun LazyListScope.homeItems() {
    item { OrderCard() }
    item { MomentsCard() }
    item { KoboSwitchCard() }
    item { BarCard() }
    item { RewardBarCard() }
    item { GameMasterCard() }
    item { RanksSettingsCard() }
    if (TalkSwitch.offered) item { CharacterTalkCard() }
    if (TalkSwitch.offered) item { MemoriesCard() }
}

/** B14: the Continue bar: where it shows and how big. These choices stay on this phone (not in backups or sync). */
@Composable
private fun BarCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by ctx.repo.prefs.flow.collectAsState(initial = com.hobbies.tracker.data.Settings())
    val bar = settings.bar
    val today = java.time.LocalDate.now().toString()
    fun change(f: (BarPrefs) -> BarPrefs) { scope.launch { ctx.repo.prefs.updateBar(f) } }
    HCard {
        CardTitle("Continue bar", "The bar above the tabs with what to continue now. It has its own space, so it never covers a card.")
        Note("Now: " + com.hobbies.tracker.data.ContinueBar.summary(bar, today))
        SwitchRow("On Home", "It steps aside while the top card on Home is the same moment.", bar.onHome) { on -> change { it.copy(onHome = on) } }
        CardDivider()
        SwitchRow("On Hero", "Below your hero, above the tabs.", bar.onHero) { on -> change { it.copy(onHero = on) } }
        CardDivider()
        SwitchRow("One line", "A smaller bar: title, progress and +1. Very large text and landscape always use it.", bar.small) { on -> change { it.copy(small = on) } }
        if (bar.hiddenToday(today)) {
            CardDivider()
            Note("Hidden for today from the bar's ⋮ menu.")
            SecondaryButton("Show it again today", { change { it.copy(hiddenOn = "") } }, Modifier.fillMaxWidth())
        }
        Note("A running session timer always shows in the bar, so Stop and save stays one tap away. These choices stay on this phone.")
    }
}

@Composable
private fun rememberUiChange(): ((UiPrefs) -> UiPrefs) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    return { change -> scope.launch { ctx.repo.prefs.updateUi(change) } }
}

@Composable
private fun OrderCard() {
    val ui = LocalUi.current
    val change = rememberUiChange()
    HCard {
        CardTitle("Order on Home")
        ChoiceRow("Order", ui.order.hint, HomeOrderMode.entries.map { it.label }, ui.order.ordinal) { i ->
            change { it.copy(homeOrder = HomeOrderMode.entries[i].name) }
        }
        Note("The Continue bar always suggests what fits right now, whatever the order.")
        // B22 (D76): opt out of the adaptive What now?.
        com.hobbies.tracker.ui.components.SwitchRow(
            "Smart What now?",
            "Mood and time chips, plus a short reason for each pick. Off: the simple time-of-day suggestion.",
            checked = ui.smartWhatNow,
        ) { on -> change { it.copy(smartWhatNow = on) } }
    }
}

@Composable
private fun MomentsCard() {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val change = rememberUiChange()
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    // While dragging, the list lives here; it is saved when the finger lifts.
    val saved = ui.moments
    var list by remember(saved) { mutableStateOf(saved) }
    var dragging by remember { mutableStateOf<Moment?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Moment, Int>() }

    fun commit() { val l = list; change { HomeOrder.reorder(it, l) } }

    HCard {
        CardTitle("Moments", "Drag ≡ to change the order, or tap it for Move up and Move down. The switch shows or hides a moment on Home.")
        list.forEachIndexed { index, m -> androidx.compose.runtime.key(m) {
            if (index > 0) CardDivider()
            val active = snap?.items?.firstOrNull { it.moment == m && it.status == Status.ACTIVE }
            val queued = snap?.items?.count { it.moment == m && it.status == Status.UP_NEXT } ?: 0
            // P4-03 (D100): a switched-off moment (Kobo) is never on Home; its switch is in the Kobo reading card below.
            val switchedOff = m in ui.offMoments
            val shown = m !in ui.hiddenMoments && !switchedOff
            val canToggle = HomeOrder.canHide(ui, m) && !switchedOff
            var menu by remember { mutableStateOf(false) }
            val isDragged = dragging == m
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .onSizeChanged { heights[m] = it.height }
                    .zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragged) offset else 0f; shadowElevation = if (isDragged) 12f else 0f }
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isDragged) C.Surface2 else androidx.compose.ui.graphics.Color.Transparent)
                    .semantics {
                        stateDescription = "Place ${index + 1} of ${list.size}, " + if (shown) "shown on Home" else "hidden from Home"
                        customActions = listOfNotNull(
                            if (index > 0) CustomAccessibilityAction("Move up") { change { HomeOrder.move(it, m, -1) }; true } else null,
                            if (index < list.lastIndex) CustomAccessibilityAction("Move down") { change { HomeOrder.move(it, m, 1) }; true } else null,
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    IconButton(
                        onClick = { menu = true },
                        modifier = Modifier.pointerInput(m) {
                            detectDragGestures(
                                onDragStart = { dragging = m; offset = 0f },
                                onDragEnd = { dragging = null; offset = 0f; commit() },
                                onDragCancel = { dragging = null; offset = 0f; list = saved },
                                onDrag = { pointer, amount ->
                                    pointer.consume()
                                    offset += amount.y
                                    val i = list.indexOf(m)
                                    val down = list.getOrNull(i + 1)
                                    val up = list.getOrNull(i - 1)
                                    if (down != null && offset > (heights[down] ?: 160) / 2f) {
                                        list = list.toMutableList().apply { add(i + 1, removeAt(i)) }
                                        offset -= (heights[down] ?: 160).toFloat()
                                    } else if (up != null && offset < -(heights[up] ?: 160) / 2f) {
                                        list = list.toMutableList().apply { add(i - 1, removeAt(i)) }
                                        offset += (heights[up] ?: 160).toFloat()
                                    }
                                },
                            )
                        },
                    ) { Icon(Icons.Filled.DragHandle, "Move ${m.label}", tint = C.Muted) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = C.Surface2) {
                        DropdownMenuItem(text = { Text("Move up") }, enabled = index > 0, onClick = { menu = false; change { HomeOrder.move(it, m, -1) } })
                        DropdownMenuItem(text = { Text("Move down") }, enabled = index < list.lastIndex, onClick = { menu = false; change { HomeOrder.move(it, m, 1) } })
                        DropdownMenuItem(text = { Text("Move to the top") }, enabled = index > 0, onClick = { menu = false; change { HomeOrder.move(it, m, -6) } })
                        DropdownMenuItem(text = { Text("Move to the bottom") }, enabled = index < list.lastIndex, onClick = { menu = false; change { HomeOrder.move(it, m, 6) } })
                    }
                }
                Column(Modifier.weight(1f).padding(vertical = Space.xs)) {
                    Text("${m.emoji}  ${m.label}", style = MaterialTheme.typography.bodyLarge, color = if (shown) C.Text else C.Faint)
                    Text(
                        if (switchedOff) "Switched off · its books are archived" else (active?.title ?: "Nothing picked yet") + if (queued > 0) " · $queued up next" else "",
                        style = MaterialTheme.typography.bodySmall, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(Space.xs))
                Box(
                    Modifier.size(width = 64.dp, height = 48.dp)
                        .toggleable(value = shown, enabled = canToggle, role = Role.Switch) { on -> change { HomeOrder.setHidden(it, m, hide = !on) } }
                        .semantics { stateDescription = if (shown) "Shown on Home" else "Hidden from Home" },
                    contentAlignment = Alignment.Center,
                ) {
                    Switch(
                        checked = shown, onCheckedChange = null, enabled = canToggle,
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = m.accent, checkedThumbColor = C.Bg, checkedBorderColor = m.accent,
                            uncheckedTrackColor = C.Surface2, uncheckedThumbColor = C.Muted, uncheckedBorderColor = C.Faint,
                        ),
                    )
                }
            }
        } }
        Spacer(Modifier.padding(top = Space.xs))
        Note("Hidden moments keep their current title, progress and Up next queue. You still find them in Library and search, and the Continue bar leaves them out.")
        Spacer(Modifier.padding(top = Space.xs))
        val isDefault = ui.order == HomeOrderMode.SMART && ui.moments.map { it.name } == UiPrefs.DEFAULT_ORDER && ui.hiddenMoments.isEmpty()
        SecondaryButton("Back to the classic order", { change { HomeOrder.reset(it) } }, Modifier.fillMaxWidth(), enabled = !isDefault)
    }
}

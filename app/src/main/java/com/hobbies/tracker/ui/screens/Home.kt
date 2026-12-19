package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.ui.fx.motionItem
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.hobbies.tracker.system.ScrollTime
import com.hobbies.tracker.system.resetTime
import com.hobbies.tracker.system.WindDown
import com.hobbies.tracker.ui.components.RollingText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.Timer
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.GlowBar
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.fx.pop
import com.hobbies.tracker.ui.externalAppName
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime

@Composable
fun HomeScreen(
    state: AppState,
    padding: PaddingValues,
    onOpenItem: (Long) -> Unit,
    onAdd: (Moment) -> Unit,
    onHomeSettings: () -> Unit = {},
    onHabits: () -> Unit = {},
    onWorld: () -> Unit = {},
    onWorldOpen: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val snap by repo.snapshot.collectAsState(initial = null)
    val settings by repo.prefs.flow.collectAsState(initial = Settings())
    val items = snap?.items ?: emptyList()
    val rpg by ctx.rpgStore.state.collectAsState()
    val showHabits = habitsOnHome()
    val welcome = rememberWelcome(snap, rpg, settings)
    // P5-07a: the Home boss, worked out off the main thread (kept from the last visit, so Home doesn't jump on return).
    val homeBoss = rememberHomeBoss(snap, rpg, settings)
    var bossOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<HomeBoss?>(null) }
    // Review A8: the open overview keeps its boss even if the Home pick changes meanwhile.
    bossOpen?.let { hb -> BossOverview(hb.boss, hb.fight, rpg, snap?.logs.orEmpty()) { bossOpen = null } }

    // B14: tell the Continue bar which moment card is at the top of Home, so it can step aside instead of repeating it.
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(list) {
        androidx.compose.runtime.snapshotFlow {
            val info = list.layoutInfo
            val cards = info.visibleItemsInfo.mapNotNull { v ->
                (v.key as? String)?.let { k -> Moment.entries.firstOrNull { it.name == k } }?.let { Triple(it, v.offset, v.size) }
            }
            com.hobbies.tracker.data.ContinueBar.topCard(cards, info.viewportStartOffset, info.viewportEndOffset)
        }.collect { state.homeTopMoment = it }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { state.homeTopMoment = null } }
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Header(snap, settings) }
        item { WhatNowButton { state.showWhatNow = true } }
        // P7-02 (AC8): a ritual's in-app card, only when notifications are off and a ritual you made is due now.
        item(key = "ritual") { RitualHomeCard(onOpenItem) }
        // P6-10 (design §3): the optional Welcome back card (off by default; never at night or in the car).
        welcome?.let { (w, close) -> item(key = "welcome") { WelcomeBackCard(w, close) } }
        // P5-02a (D178): the next reward bar, only when switched on in Settings (off by default).
        if (settings.reward.onHome) item(key = "next-reward") { NextRewardHome(settings) }
        // P4-15: the optional private Habits card (off by default; the choice is kept in the private box). Draws nothing when off.
        if (showHabits) item(key = "habits") { HabitsHomeCard(onHabits) }
        // P6-05 (D257, I12): the optional small village (off by default; Hobbies Test only while G06/G22 are open).
        if (WorldLive.live) item(key = "world-preview") { WorldPreviewCard(onWorld, onWorldOpen) }
        // B13: the order of Settings › Home & moments. Smart: the moment that fits right now first, then your order;
        // Your order: exactly as set. Hidden moments are left out here (their titles stay in Library and search).
        // (A running timer shows in the Continue bar at the bottom.)
        val ui = settings.ui
        val now = nowPick(snap, ui, com.hobbies.tracker.data.WhatNow.bedtimeOf(settings))?.moment
        // This week's golden day: one hobby has double the surprise chance today.
        // B03a: once fixed for the week, the saved golden day is shown (the same one the surprises use).
        val golden = if (rpg.cls == null) null else com.hobbies.tracker.rpg.Rpg.today().let { today ->
            if (rpg.stable.golden[com.hobbies.tracker.rpg.Stable.weekKey(today)] != null) com.hobbies.tracker.rpg.Stable.goldenOn(rpg.stable, today)
            else com.hobbies.tracker.rpg.Surprises.goldenToday(rpg.seed, today, items.filter { it.status == Status.ACTIVE }.map { it.moment }.toSet())
        }
        val order = com.hobbies.tracker.data.HomeOrder.visible(ui, now)
        // P5-07a (D214 = A): the active boss, face and shoulders (only when there is one: no empty gap, no late jump).
        homeBoss?.let { hb -> item(key = "home-boss") { HomeBossCard(hb, settings) { bossOpen = hb } } }
        val actions = homeActions(state, settings)
        items(order, key = { it.name }) { m ->
            // B16: when the order changes (pinned order, a moment hidden) the cards slide softly to their place.
            androidx.compose.foundation.layout.Box(motionItem()) {
            val active = items.firstOrNull { it.moment == m && it.status == Status.ACTIVE }
            val next = items.filter { it.moment == m && it.status == Status.UP_NEXT }.minByOrNull { it.queueOrder }
            MomentCard(
                moment = m, item = active,
                info = CardInfo(
                    next = next,
                    tonight = if (m == Moment.BEDTIME && WindDown.isNight()) snap?.bedtimeEpisodesTonight else null,
                    episodesGoal = settings.bedtimeEpisodes,
                    golden = m == golden && active != null,
                    timerRunning = active != null && settings.timerItemId == active.id,
                    finish = active?.let { a -> snap?.logs?.let { l -> com.hobbies.tracker.data.LengthText.home(a, l, System.currentTimeMillis()) } },
                ),
                actions = actions,
                onOpen = { active?.let { onOpenItem(it.id) } ?: onAdd(m) },
                onAdd = { onAdd(m) },
            )
            }
        }
        // B13: hidden moments are one tap away, never lost.
        val hidden = ui.hiddenMoments - ui.offMoments // P4-03: a switched-off moment is not "hidden" (its switch is in Settings)
        if (hidden.isNotEmpty()) item(key = "hidden") {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = "Show or hide moments", onClick = onHomeSettings)
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${hidden.size} hidden: " + ui.moments.filter { it in hidden }.joinToString(" ") { it.emoji } + ". Their titles stay in Library.",
                    color = C.Faint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                )
                Text("Change", color = C.Violet, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** B12: the real card actions on Home (+1, amount, the moment's app, the session timer). */
fun homeActions(state: AppState, settings: Settings) = CardActions(
    plus = { state.plusOne(it) },
    amount = { state.amountFor = it },
    openApp = { state.openExternal(it.moment, settings, it) },
    toggleTimer = { item, running ->
        state.scope.launch {
            if (running) { val m = Timer.stop(state.context); state.toast(if (m == null) com.hobbies.tracker.ui.NOT_SAVED else "Saved ${Progress.duration(m)}") }
            else { Timer.start(state.context, item.id); state.toast("Timer started. It keeps running in your notifications.") }
        }
    },
)

@Composable
private fun Header(snap: Snapshot?, s: Settings) {
    val ctx = LocalContext.current
    val hour = LocalTime.now().hour
    val greeting = when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        in 18..22 -> "Good evening"
        else -> "Cozy night"
    }
    val scrollMin = remember(snap?.calendarToday?.size, s.scrollApps) { ScrollTime.todayMinutes(ctx, s.scrollApps) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(greeting, style = MaterialTheme.typography.headlineMedium, color = C.Text)
                val streak = snap?.currentStreak ?: 0
                val saved = snap?.today?.isNotEmpty() == true
                val freeze = if (snap?.freezeUsedThisWeek == true) " · ❄️ freeze used" else ""
                Text(
                    when {
                        streak > 0 && saved -> "🔥 $streak day streak${com.hobbies.tracker.rpg.DayWins.tierSuffix(streak)} · safe until ${resetTime(ctx)} ✓$freeze"
                        streak > 0 -> "🔥 $streak day streak${com.hobbies.tracker.rpg.DayWins.tierSuffix(streak)} · one small step keeps it going$freeze"
                        saved -> "✓ Today is saved. Nice."
                        else -> "Swap a scroll for a story today."
                    },
                    color = C.Muted, style = MaterialTheme.typography.bodyMedium,
                )
            }
            GoalRing(done = snap?.momentsToday ?: 0, goal = s.dailyGoal)
        }
        val total = snap?.totalMinutes ?: 0
        // Scrolling time counts from midnight, so hobby time is compared over the same calendar day (B03b).
        val todayHobby = snap?.calendarToday?.sumOf { it.minutes } ?: 0
        if (total > 0 || scrollMin != null) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (total > 0) Chip("💜 ${Progress.duration(total)} of hobbies", C.Violet)
                if (scrollMin != null) Chip(
                    "Today: ${Progress.duration(todayHobby)} hobbies · ${Progress.duration(scrollMin)} scrolling",
                    if (todayHobby >= scrollMin) Color(0xFF7BE495) else C.Rose,
                )
            }
        }
    }
}

@Composable
private fun Chip(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp)) {
        Text(text, color = color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GoalRing(done: Int, goal: Int, size: Int = 58) {
    val f = (done.toFloat() / goal).coerceIn(0f, 1f)
    val reached = done >= goal
    Box(Modifier.size(size.dp).glow(C.Amber, 10.dp, if (reached) 0.5f else 0.18f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 6.dp.toPx()
            drawArc(Color(0x22FFFFFF), 0f, 360f, false, style = Stroke(w), topLeft = Offset(w / 2, w / 2), size = this.size.copy(this.size.width - w, this.size.height - w))
            drawArc(
                Brush.sweepGradient(listOf(C.Rose, C.Amber, C.Rose)), -90f, 360f * f, false,
                style = Stroke(w, cap = StrokeCap.Round), topLeft = Offset(w / 2, w / 2), size = this.size.copy(this.size.width - w, this.size.height - w),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (reached) "✓" else "$done/$goal", fontWeight = FontWeight.Bold, color = C.Text, fontSize = 15.sp)
            Text("today", color = C.Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun WhatNowButton(onClick: () -> Unit) {
    // B12: the soft pulse only with Full motion; otherwise a still, quieter glow.
    val moving = com.hobbies.tracker.ui.fx.LocalMotion.current == com.hobbies.tracker.ui.fx.MotionLevel.FULL
    // P7-09 PERF-10: the pulse is read while drawing (no recomposition of the button on every frame).
    val pulse: androidx.compose.runtime.State<Float>? = if (moving) {
        val t = rememberInfiniteTransition(label = "wn")
        t.animateFloat(0.25f, 0.5f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "p")
    } else null
    Box(
        Modifier.fillMaxWidth().glow(C.Violet, 14.dp) { pulse?.value ?: 0.25f }.clip(RoundedCornerShape(22.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFF6D4AFF), Color(0xFFB65CFF), Color(0xFFFF7AB6))))
            .clickable(onClick = onClick).padding(vertical = 16.dp, horizontal = 20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AutoAwesome, null, tint = Color.White)
            Spacer(Modifier.width(12.dp))
            Column {
                // P7-09 A11Y-3: full white with a soft dark shadow, so both lines stay readable over the pink end.
                val shade = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color(0xB3000000), blurRadius = 8f))
                Text("What now?", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, style = shade)
                Text("Not feeling it? Pick another hobby for now", color = Color.White, fontSize = 13.sp, style = shade)
            }
        }
    }
}

/**
 * The big +1 button. Tap adds one step; long-press asks how much.
 * P7-09 A11Y-1: at least 48 dp to touch (the pill itself keeps its look; the extra space around it also hits), a button
 * role, and TalkBack hears what it does and for which title ("Add 1 chapter to <title>"; hold: "add a different amount").
 * [step] is the full step ("+1 chapter") when [label] is shortened; [title] is the title it adds to.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlusButton(label: String, accent: Color, onLongClick: (() -> Unit)? = null, title: String? = null, step: String = label, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val popper = com.hobbies.tracker.ui.fx.rememberPop()
    var taps by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val spoken = plusSpoken(step, title)
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier.minimumInteractiveComponentSize().pop(popper).glow(accent, 8.dp, 0.35f).clip(CircleShape).background(accent)
                .semantics { contentDescription = spoken }
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = if (onLongClick != null) "add a different amount" else null,
                    onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); popper.pop(); taps++; onClick() },
                    onLongClick = onLongClick?.let { l -> { haptics.performHapticFeedback(HapticFeedbackType.LongPress); l() } },
                )
                .padding(horizontal = 16.dp, vertical = 9.dp)
        ) { Text(label, color = C.Bg, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.clearAndSetSemantics { }) }
        // "+1 ch" floats up from the button (not at night or in the car).
        com.hobbies.tracker.ui.fx.FloatingPlus(label, accent, taps, Modifier.matchParentSize())
    }
}

/**
 * The pick the Continue bar offers right now. B22 (D76): the adaptive ranker with no questions asked (habit, momentum,
 * almost done), or the pre-B22 suggestion when "Smart What now?" is off. P4-03 (D102/D103): both over exactly the
 * eligible moments ([com.hobbies.tracker.data.WhatNow.suggestable]: never the car, a hidden or a switched-off moment);
 * nothing eligible = null (the bar shows its empty state), never a guess.
 */
fun nowPick(snap: Snapshot?, ui: com.hobbies.tracker.data.UiPrefs = com.hobbies.tracker.data.UiPrefs(), bedtimeMinutes: Int? = null): Suggest.Pick? {
    if (snap == null) return null
    return com.hobbies.tracker.data.WhatNow.quickPick(snap.items, snap.logs, ui.smartWhatNow, ui.outMoments, bedtimeMinutes)
}

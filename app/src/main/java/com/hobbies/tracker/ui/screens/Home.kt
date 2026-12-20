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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.semantics.stateDescription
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
    /** B1a: a moment's queue (Library on that moment, "Now & up next"); Back returns here. */
    onQueue: (Moment) -> Unit = {},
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
    // Wave 1 (D786): 20 dp side margins at 411 dp, 16 dp on narrow phones.
    val side = com.hobbies.tracker.ui.theme.W1.margin(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp)
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = side, end = side, top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header(snap, settings) }
        // B13: the order of Settings › Home & moments. Smart: the moment that fits right now first, then your order;
        // Your order: exactly as set. Hidden moments are left out here (their titles stay in Library and search).
        val ui = settings.ui
        val now = nowPick(snap, ui, com.hobbies.tracker.data.WhatNow.bedtimeOf(settings))?.moment
        // This week's golden day: one hobby has double the surprise chance today.
        // B03a: once fixed for the week, the saved golden day is shown (the same one the surprises use).
        val golden = if (rpg.cls == null) null else com.hobbies.tracker.rpg.Rpg.today().let { today ->
            if (rpg.stable.golden[com.hobbies.tracker.rpg.Stable.weekKey(today)] != null) com.hobbies.tracker.rpg.Stable.goldenOn(rpg.stable, today)
            else com.hobbies.tracker.rpg.Surprises.goldenToday(rpg.seed, today, items.filter { it.status == Status.ACTIVE }.map { it.moment }.toSet())
        }
        val order = com.hobbies.tracker.data.HomeOrder.visible(ui, now)
        val actions = homeActions(state, settings)
        // Wave 1: first use (no current title anywhere yet) gets one plain line; no flag is saved.
        if (snap != null && items.none { it.status == Status.ACTIVE }) item(key = "starter") {
            Text("Each moment has a pick and a queue.", color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.secondary)
        }
        @Composable
        fun androidx.compose.foundation.lazy.LazyItemScope.moment(m: Moment, focus: Boolean) {
            // B16: when the order changes (pinned order, a moment hidden) the cards slide softly to their place.
            androidx.compose.foundation.layout.Box(motionItem()) {
                val active = items.firstOrNull { it.moment == m && it.status == Status.ACTIVE }
                val next = items.filter { it.moment == m && it.status == Status.UP_NEXT }.minByOrNull { it.queueOrder }
                val running = active != null && settings.timerItemId == active.id
                MomentCard(
                    moment = m, item = active,
                    info = CardInfo(
                        next = next,
                        tonight = if (m == Moment.BEDTIME && WindDown.isNight()) snap?.bedtimeEpisodesTonight else null,
                        episodesGoal = settings.bedtimeEpisodes,
                        golden = m == golden && active != null,
                        timerRunning = running,
                        finish = active?.let { a -> snap?.logs?.let { l -> com.hobbies.tracker.data.LengthText.home(a, l, System.currentTimeMillis()) } },
                        dockSession = running && state.dockTimerId == active?.id,
                        dockPlus = running && state.dockTimerId == active?.id && state.dockTimerPlus,
                    ),
                    actions = actions,
                    onOpen = { active?.let { onOpenItem(it.id) } ?: onAdd(m) },
                    onAdd = { onAdd(m) },
                    onQueue = { onQueue(m) },
                    focus = focus,
                    topPick = focus && settings.timerItemId > 0 && !running,
                )
            }
        }
        // Wave 1 (D786): the first moment of your order (the top pick) is the focus panel. The order is never changed
        // for a running timer: if it runs for another title, the panel says "top pick", the dock names the running
        // title and its row says "Session running".
        order.firstOrNull()?.let { first -> item(key = first.name) { moment(first, focus = true) } }
        // One quiet What now? row (same sheet as before). P7-02 (AC8): a ritual's in-app card sits under it, only when
        // notifications are off and a ritual you made is due now (B1a: in the same item, so no empty gap when there's none).
        item(key = "what-now") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WhatNowRow { state.showWhatNow = true }
                RitualHomeCard(onOpenItem)
            }
        }
        // P6-10 (design §3): the optional Welcome back card (off by default; never at night or in the car).
        welcome?.let { (w, close) -> item(key = "welcome") { WelcomeBackCard(w, close) } }
        // P5-02a (D178): the next reward bar, only when switched on in Settings (off by default).
        if (settings.reward.onHome) item(key = "next-reward") { NextRewardHome(settings) }
        // P4-15: the optional private Habits card (off by default; the choice is kept in the private box). Draws nothing when off.
        if (showHabits) item(key = "habits") { HabitsHomeCard(onHabits) }
        // P6-05 (D257, I12): the optional small village (off by default; Hobbies Test only while G06/G22 are open).
        if (WorldLive.live) item(key = "world-preview") { WorldPreviewCard(onWorld, onWorldOpen) }
        val rest = order.drop(1)
        if (rest.isNotEmpty()) item(key = "other-moments") {
            Text("Other moments", color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.section, modifier = Modifier.padding(top = 4.dp))
        }
        items(rest, key = { it.name }) { m -> moment(m, focus = false) }
        // P5-07a (D214), Wave 1, B1a: the active boss as one slim row after your moments ("Boss · <title>  Stage 4 of 7 ›",
        // only when there is one); every boss detail stays one tap away in the boss view.
        homeBoss?.let { hb -> item(key = "home-boss") { HomeBossRow(hb, settings) { bossOpen = hb } } }
        // B13: hidden moments are one tap away, never lost.
        val hidden = ui.hiddenMoments - ui.offMoments // P4-03: a switched-off moment is not "hidden" (its switch is in Settings)
        if (hidden.isNotEmpty()) item(key = "hidden") {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Show or hide moments", onClick = onHomeSettings)
                    .heightIn(min = 48.dp).padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${hidden.size} hidden: " + ui.moments.filter { it in hidden }.joinToString(", ") { it.label } + ". Their titles stay in Library.",
                    color = C.Faint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                )
                Text("Change", color = C.Violet, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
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

/**
 * Wave 1 (D786): "Today", your real goal fraction in one line, then hobby time and streak as quieter text. The
 * safe-until detail opens on a tap (nothing is saved); the scrolling comparison stays visible when it is measured.
 */
@Composable
private fun Header(snap: Snapshot?, s: Settings) {
    val ctx = LocalContext.current
    val scrollMin = remember(snap?.calendarToday?.size, s.scrollApps) { ScrollTime.todayMinutes(ctx, s.scrollApps) }
    var detail by remember { androidx.compose.runtime.mutableStateOf(false) }
    val done = snap?.momentsToday ?: 0
    val streak = snap?.currentStreak ?: 0
    val saved = snap?.today?.isNotEmpty() == true
    val total = snap?.totalMinutes ?: 0
    Column {
        // B1a: today's fraction is said once: in the ring ("0/2 moments"), read once by TalkBack. Under "Today" one quiet
        // line (hobby time, streak, freeze) that opens the small details (nothing is saved); also at zero streak.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Today", style = com.hobbies.tracker.ui.theme.W1.page, color = C.Text)
                val parts = buildList {
                    if (total > 0) add("${Progress.duration(total)} of hobbies in total")
                    if (streak > 0) add("$streak-day streak${com.hobbies.tracker.rpg.DayWins.tierSuffix(streak)}")
                    if (snap?.freezeUsedThisWeek == true) add("freeze used")
                }
                val line = parts.joinToString(" · ").ifEmpty { if (saved) "Today is saved. Nice." else "Swap a scroll for a story today." }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .semantics { stateDescription = if (detail) "details shown" else "details hidden" }
                        .clickable(onClickLabel = if (detail) "Hide today's details" else "Show today's details") { detail = !detail },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(line, color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.secondary, modifier = Modifier.weight(1f, fill = false))
                    Icon(
                        if (detail) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null,
                        tint = C.Faint, modifier = Modifier.padding(start = 2.dp).size(18.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            GoalRing(done = done, goal = s.dailyGoal, size = 64, quiet = true)
        }
        if (detail) Text(
            when {
                streak > 0 && saved -> "Streak safe until ${resetTime(ctx)}."
                streak > 0 -> "One small step today keeps it going (the day resets at ${resetTime(ctx)})."
                else -> "One small step today starts a streak (the day resets at ${resetTime(ctx)})."
            },
            color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.meta,
        )
        // Scrolling time counts from midnight, so hobby time is compared over the same calendar day (B03b).
        if (scrollMin != null) {
            val todayHobby = snap?.calendarToday?.sumOf { it.minutes } ?: 0
            Text(
                "Today: ${Progress.duration(todayHobby)} hobbies · ${Progress.duration(scrollMin)} scrolling",
                color = if (todayHobby >= scrollMin) Color(0xFF85DEB5) else C.Rose, style = com.hobbies.tracker.ui.theme.W1.meta,
            )
        }
    }
}

@Composable
fun GoalRing(done: Int, goal: Int, size: Int = 58, quiet: Boolean = false) {
    val f = (done.toFloat() / goal).coerceIn(0f, 1f)
    val reached = done >= goal
    // Wave 1 (D786): [quiet] (Home) = no glow, a plain track and your accent. B1a: on Home the ring is the one place
    // that says today's fraction ("0/2 moments"), and TalkBack reads it once here.
    Box(
        Modifier.size(size.dp).let { if (quiet) it else it.glow(C.Amber, 10.dp, if (reached) 0.5f else 0.18f) }
            .semantics(mergeDescendants = true) { contentDescription = "$done of $goal moments done today" + if (reached) ", goal reached" else "" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = (if (quiet) 4 else 6).dp.toPx()
            drawArc(if (quiet) C.Line else Color(0x22FFFFFF), 0f, 360f, false, style = Stroke(w), topLeft = Offset(w / 2, w / 2), size = this.size.copy(this.size.width - w, this.size.height - w))
            drawArc(
                if (quiet) androidx.compose.ui.graphics.SolidColor(C.Violet) else Brush.sweepGradient(listOf(C.Rose, C.Amber, C.Rose)), -90f, 360f * f, false,
                style = Stroke(w, cap = StrokeCap.Round), topLeft = Offset(w / 2, w / 2), size = this.size.copy(this.size.width - w, this.size.height - w),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clearAndSetSemantics { }) {
            Text(if (reached && !quiet) "✓" else "$done/$goal", fontWeight = FontWeight.Bold, color = C.Text, fontSize = 15.sp)
            if (!quiet) Text("today", color = C.Muted, fontSize = 12.sp)
            // The small word only while it fits the ring (big system text keeps just the fraction; TalkBack says it all).
            else if (androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.3f) Text(if (reached) "done" else "moments", color = C.Muted, fontSize = 11.sp, lineHeight = 12.sp)
        }
    }
}

/** Wave 1 (D786): What now? as one quiet row (the same sheet opens; no pulse, no gradient). */
@Composable
private fun WhatNowRow(onClick: () -> Unit) {
    Column {
        androidx.compose.material3.HorizontalDivider(color = C.Line)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = "Pick something for now", onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.AutoAwesome, null, tint = C.Violet, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(16.dp))
            Text("What now?", color = C.Text, style = com.hobbies.tracker.ui.theme.W1.section, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = C.Faint)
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
fun PlusButton(label: String, accent: Color, onLongClick: (() -> Unit)? = null, title: String? = null, step: String = label, quiet: Boolean = false, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val popper = com.hobbies.tracker.ui.fx.rememberPop()
    var taps by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val spoken = plusSpoken(step, title)
    Box(contentAlignment = Alignment.Center) {
        Box(
            // B1a: [quiet] = a solid tinted surface, no glow (secondary rows, the idle bar, a top pick while another title's
            // session runs); only the leading +1 is filled with your accent.
            Modifier.minimumInteractiveComponentSize().pop(popper).let { if (quiet) it else it.glow(accent, 8.dp, 0.35f) }
                .clip(CircleShape).background(if (quiet) quietFill(accent) else accent)
                .semantics { contentDescription = spoken }
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = if (onLongClick != null) "add a different amount" else null,
                    onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); popper.pop(); taps++; onClick() },
                    onLongClick = onLongClick?.let { l -> { haptics.performHapticFeedback(HapticFeedbackType.LongPress); l() } },
                )
                .padding(horizontal = 16.dp, vertical = 9.dp)
        ) { Text(label, color = if (quiet) accent else C.Bg, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.clearAndSetSemantics { }) }
        // "+1 ch" floats up from the button (not at night or in the car).
        com.hobbies.tracker.ui.fx.FloatingPlus(label, accent, taps, Modifier.matchParentSize())
    }
}

/** B1a: the quiet +1 surface: your accent lightly mixed into the raised plane (solid, readable in all five accents). */
fun quietFill(accent: Color): Color = androidx.compose.ui.graphics.lerp(C.Surface2, accent, 0.14f)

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

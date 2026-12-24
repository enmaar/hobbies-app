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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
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
import androidx.compose.ui.semantics.heading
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
    // Phase 8 B2a (AD closeout item 3): Home starts from the settings it last showed (memory only) and draws no moment
    // until the real ones are read, so the cards are never laid out in the default order first and then slid across the
    // focus panel (seen returning from Library).
    val loaded by repo.prefs.flow.collectAsState(initial = HomeSettingsCache.last)
    val settings = loaded ?: Settings()
    LaunchedEffect(loaded) { loaded?.let { HomeSettingsCache.last = it } }
    val items = snap?.items ?: emptyList()
    val rpg by ctx.rpgStore.state.collectAsState()
    val showHabits = habitsOnHome()
    val welcome = rememberWelcome(snap, rpg, settings)
    // Phase 8 P1 (D820): a new skin draws its own Home composition (Hobbies Test only until the owner's P1 gate). Same
    // data, same actions, same dock; only the arrangement and the art differ. The current look continues below unchanged.
    val skin = com.hobbies.tracker.ui.theme.Skins.current
    if (skin != com.hobbies.tracker.ui.theme.Skin.CLASSIC) {
        SkinHome(
            skin, state, padding, snap, settings, loaded != null, rpg, onOpenItem, onAdd, onHomeSettings, onQueue,
            optional = {
                item(key = "ritual") { RitualHomeCard(onOpenItem) }
                welcome?.let { (w, close) -> item(key = "welcome") { WelcomeBackCard(w, close) } }
                if (settings.reward.onHome) item(key = "next-reward") { NextRewardHome(settings) }
                if (showHabits) item(key = "habits") { HabitsHomeCard(onHabits) }
                if (WorldLive.live) item(key = "world-preview") { WorldPreviewCard(onWorld, onWorldOpen) }
            },
        )
        return
    }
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
    val conf = androidx.compose.ui.platform.LocalConfiguration.current
    val side = com.hobbies.tracker.ui.theme.W1.margin(conf.screenWidthDp)
    // Phase 8 B1a Sanctuary (D788): the window to your world on top (portrait only; it shrinks for big text and narrow
    // phones and is the first thing to go). It runs behind the status bar (D57), so the list starts at the very top then.
    val viewH = HomeWindow.viewHeightDp(conf.screenWidthDp, conf.screenHeightDp, androidx.compose.ui.platform.LocalDensity.current.fontScale, settings.ui.cardDensity)
    val topPad = padding.calculateTopPadding()
    // Round 2 (F08): today's details (opened from the fraction) fold the window away while they show; nothing is saved.
    var todayOpen by remember { androidx.compose.runtime.mutableStateOf(false) }
    // B1b: tell the dock which title the focus panel shows (the top moment's current title), so its resting
    // [Timer] [+1] [More] act on exactly that title. Nothing is saved.
    val focusId = run {
        val f = com.hobbies.tracker.data.HomeOrder.visible(settings.ui, nowPick(snap, settings.ui, com.hobbies.tracker.data.WhatNow.bedtimeOf(settings))?.moment).firstOrNull()
        if (loaded == null) -1L else f?.let { m -> items.firstOrNull { it.moment == m && it.status == Status.ACTIVE }?.id } ?: -1L
    }
    LaunchedEffect(focusId) { state.homeFocusItemId = focusId }
    // Review A4: readable again on entry and on exit (the title's own dispose may run after Home's).
    androidx.compose.runtime.DisposableEffect(Unit) { state.focusTitleReadable = true; BossHit.homeShownAt = System.currentTimeMillis(); onDispose { state.homeFocusItemId = -1L; state.focusTitleReadable = true } }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = side, end = side, top = if (viewH > 0) 0.dp else topPad + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "today") {
            // Round 3 (Art Director F01/F08): on narrow phones (<= 360 dp) a running timer folds the window too, so the dock
            // and the boss strip both fit; it comes back when the timer is saved. Nothing is saved by this.
            val timerFold = settings.timerItemId > 0 && HomeWindow.foldForTimer(conf.screenWidthDp)
            if (viewH > 0) SanctuaryWindow(viewH.dp, topPad, side, folded = todayOpen || timerFold) { Header(snap, settings, todayOpen) { todayOpen = !todayOpen } }
            else Header(snap, settings, todayOpen) { todayOpen = !todayOpen }
        }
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
        val order = if (loaded == null) emptyList() else com.hobbies.tracker.data.HomeOrder.visible(ui, now)
        val actions = homeActions(state, settings)
        // Wave 1: first use (no current title anywhere yet) gets one plain line; no flag is saved.
        if (snap != null && items.none { it.status == Status.ACTIVE }) item(key = "starter") {
            Text("Each moment has a pick and a queue.", color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.secondary)
        }
        @Composable
        fun androidx.compose.foundation.lazy.LazyItemScope.moment(m: Moment, focus: Boolean, divider: Boolean = false) {
            val clock = rememberMinuteClock()
            // B16: when the order changes (pinned order, a moment hidden) the cards slide softly to their place.
            androidx.compose.foundation.layout.Column(motionItem()) {
                if (divider) androidx.compose.material3.HorizontalDivider(color = C.Line.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 10.dp))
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
                        // D972: "Done by 22:54" for the next episode comes first; the measured finish otherwise.
                        doneBy = active?.let { com.hobbies.tracker.data.DoneBy.clock(it, clock) },
                        finish = active?.let { a -> com.hobbies.tracker.data.DoneBy.line(a, clock) ?: snap?.logs?.let { l -> com.hobbies.tracker.data.LengthText.home(a, l, System.currentTimeMillis()) } },
                        dockSession = running && state.dockTimerId == active?.id,
                        dockPlus = running && state.dockTimerId == active?.id && state.dockTimerPlus,
                        dockRest = focus && active != null && state.dockRestId == active.id,
                        // B1b round 2 (F01): the focus title reports whether it can be read; the dock names it when not.
                        onTitleSeen = if (focus) { r -> if (state.focusTitleReadable != r) state.focusTitleReadable = r } else null,
                    ),
                    actions = actions,
                    onOpen = { active?.let { onOpenItem(it.id) } ?: onAdd(m) },
                    onAdd = { onAdd(m) },
                    onQueue = { onQueue(m) },
                    focus = focus,
                    topPick = focus && settings.timerItemId > 0 && !running,
                    // B1a Sanctuary (D788): the boss sits inside the top pick's panel only when it is that very title's boss.
                    boss = homeBoss?.takeIf { focus && active != null && it.boss.item.id == active.id }
                        ?.let { hb -> { HomeBossStrip(hb, inPanel = true, onOpen = { bossOpen = hb }) } },
                )
            }
        }
        // Wave 1 (D786): the first moment of your order (the top pick) is the focus panel. The order is never changed
        // for a running timer: if it runs for another title, the panel says "top pick", the dock names the running
        // title and its row says "Session running".
        val first = order.firstOrNull()
        first?.let { f -> item(key = f.name) { moment(f, focus = true) } }
        // B1a Sanctuary (D788): the Home boss stays on the first view. When it belongs to another title than the top pick
        // (ids compared), it gets its own strip right under the panel that names its real title and moment; no boss = no slot.
        val topId = first?.let { f -> items.firstOrNull { it.moment == f && it.status == Status.ACTIVE }?.id }
        homeBoss?.takeIf { loaded != null && it.boss.item.id != topId }?.let { hb ->
            item(key = "home-boss") { HomeBossStrip(hb, inPanel = false, onOpen = { bossOpen = hb }) }
        }
        val rest = order.drop(1)
        // B1a Sanctuary (D788): "Other moments" with a quiet What now? beside it (the same sheet). With only one moment on
        // Home, What now? stands alone. P7-02 (AC8): a ritual's in-app card sits just above, only when notifications are
        // off and a ritual you made is due now (in the same item, so no empty gap when there's none).
        item(key = "what-now") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RitualHomeCard(onOpenItem)
                OtherMomentsHeader(showLabel = rest.isNotEmpty()) { state.showWhatNow = true }
            }
        }
        // B1b: a restrained hairline between the compact rows (not above the first).
        itemsIndexed(rest, key = { _, m -> m.name }) { i, m ->
            moment(m, focus = false, divider = i > 0)
        }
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
        // B1a round 2 (F10): optional cards come after every moment, so the moments and their Up next stay on the first view.
        // P6-10 (design §3): the optional Welcome back card (off by default; never at night or in the car).
        welcome?.let { (w, close) -> item(key = "welcome") { WelcomeBackCard(w, close) } }
        // P5-02a (D178): the next reward bar, only when switched on in Settings (off by default).
        if (settings.reward.onHome) item(key = "next-reward") { NextRewardHome(settings) }
        // P4-15: the optional private Habits card (off by default; the choice is kept in the private box). Draws nothing when off.
        if (showHabits) item(key = "habits") { HabitsHomeCard(onHabits) }
        // P6-05 (D257, I12): the optional small village (off by default; Hobbies Test only while G06/G22 are open).
        if (WorldLive.live) item(key = "world-preview") { WorldPreviewCard(onWorld, onWorldOpen) }
    }
    // B1b: once the list scrolls, a soft see-through shade under the status bar keeps the clock readable over the cards.
    // Never an opaque bar (D57: Home still scrolls edge to edge behind it); none at the very top over the window.
    val scrolled by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 24 } }
    val statusH = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    if (scrolled && statusH > 0.dp) Box(
        Modifier.fillMaxWidth().height(statusH + 12.dp)
            .background(Brush.verticalGradient(0f to C.Bg.copy(alpha = 0.88f), 0.7f to C.Bg.copy(alpha = 0.6f), 1f to Color.Transparent)),
    )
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
            else state.toast(if (Timer.start(state.context, item.id)) "Timer started. It keeps running in your notifications." else com.hobbies.tracker.ui.NOT_SAVED) // D924
        }
    },
)

/**
 * Phase 8 B1a Sanctuary (D788): "Today" and one fraction ("1/2 moments ›"). The fraction counts different moments in
 * the game day (the same number as before) and is the one tap target for the details: hobby time (all time, said so),
 * streak and tier, freeze, and when the day resets (nothing is saved). The scrolling comparison stays visible when measured.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Header(snap: Snapshot?, s: Settings, detail: Boolean, onToggle: () -> Unit) {
    val scrollMin = rememberScrollMinutes(snap, s)
    val done = snap?.momentsToday ?: 0
    Column {
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Today", style = com.hobbies.tracker.ui.theme.W1.page, color = C.Text, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 12.dp))
            TodayFraction(done, s.dailyGoal, detail, Modifier.align(Alignment.CenterVertically), onToggle)
        }
        if (detail) TodayDetails(snap)
        ScrollLine(snap, scrollMin)
    }
}

/** Scrolling time counts from midnight, so hobby time is compared over the same calendar day (B03b). Shown when measured. */
@Composable
internal fun ScrollLine(snap: Snapshot?, scrollMin: Int?) {
    if (scrollMin == null) return
    val todayHobby = snap?.calendarToday?.sumOf { it.minutes } ?: 0
    Text(
        "Today: ${Progress.duration(todayHobby)} hobbies · ${Progress.duration(scrollMin)} scrolling",
        color = if (todayHobby >= scrollMin) C.Reached else C.Rose, style = com.hobbies.tracker.ui.theme.W1.meta,
    )
}

/** The scrolling minutes today for the chosen apps (null when not measured), as the Home header reads them. */
@Composable
internal fun rememberScrollMinutes(snap: Snapshot?, s: Settings): Int? {
    val ctx = LocalContext.current
    return remember(snap?.calendarToday?.size, s.scrollApps) { ScrollTime.todayMinutes(ctx, s.scrollApps) }
}

/** Today's details (streak, tier, freeze, reset time, total hobby time), opened from the fraction. Nothing is saved. */
@Composable
internal fun TodayDetails(snap: Snapshot?) {
    val ctx = LocalContext.current
    val streak = snap?.currentStreak ?: 0
    val saved = snap?.today?.isNotEmpty() == true
    val total = snap?.totalMinutes ?: 0
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(C.Surface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (streak > 0) Text("$streak-day streak${com.hobbies.tracker.rpg.DayWins.tierSuffix(streak)}", color = C.Text, style = com.hobbies.tracker.ui.theme.W1.secondary)
        Text(
            when {
                streak > 0 && saved -> "Streak safe until ${resetTime(ctx)}."
                streak > 0 -> "One small step today keeps it going (the day resets at ${resetTime(ctx)})."
                else -> "One small step today starts a streak (the day resets at ${resetTime(ctx)})."
            },
            color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.secondary,
        )
        if (snap?.freezeUsedThisWeek == true) Text("Streak freeze used this week", color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.secondary)
        if (total > 0) Text("${Progress.duration(total)} of hobbies in total (all time)", color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.meta)
    }
}

/**
 * "1/2 moments ›": the one place Home says today's fraction (TalkBack reads it once, "1 of 2 moments done today"), on a
 * quiet raised chip so it reads on the window's sill too; a 48 dp tap target that shows or hides today's details.
 */
@Composable
internal fun TodayFraction(done: Int, goal: Int, open: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val reached = done >= goal
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
            .semantics(mergeDescendants = true) {
                contentDescription = "$done of $goal moments done today" + if (reached) ", goal reached" else ""
                stateDescription = if (open) "details shown" else "details hidden"
            }
            .clickable(onClickLabel = if (open) "Hide today's details" else "Show today's details", role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(16.dp)).background(C.Surface.copy(alpha = 0.92f)).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                .clearAndSetSemantics { },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (reached) Text("✓ ", color = C.Reached, style = com.hobbies.tracker.ui.theme.W1.secondary.copy(fontWeight = FontWeight.SemiBold))
            Text("$done/$goal", color = C.Text, style = com.hobbies.tracker.ui.theme.W1.secondary.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"))
            Text(" moments", color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.secondary)
            Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = C.Muted, modifier = Modifier.padding(start = 2.dp).size(18.dp))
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

/**
 * B1a Sanctuary (D788): the "Other moments" heading with a quiet "What now?" beside it (the same sheet as before; a
 * 48 dp text button, no pulse). With big text it wraps under the heading instead of squeezing it.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OtherMomentsHeader(showLabel: Boolean, onWhatNow: () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
    ) {
        if (showLabel) Text(
            "Other moments", color = C.Text, style = com.hobbies.tracker.ui.theme.W1.heading,
            modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp).semantics { heading() },
        ) else Spacer(Modifier.width(0.dp))
        Row(
            Modifier.align(Alignment.CenterVertically).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = "Pick something for now", role = Role.Button, onClick = onWhatNow)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.AutoAwesome, null, tint = C.Violet, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("What now?", color = C.Violet, style = com.hobbies.tracker.ui.theme.W1.action)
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

/** B2a: the settings Home last showed, in memory only (never saved): its first frame after a return uses them. */
internal object HomeSettingsCache { @Volatile var last: Settings? = null }

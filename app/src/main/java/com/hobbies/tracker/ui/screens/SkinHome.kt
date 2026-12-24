package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.HomeOrder
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UiPrefs
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.system.WindDown
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.externalAppName
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.SkinType
import com.hobbies.tracker.ui.theme.accent
import com.hobbies.tracker.ui.screens.SkinScenes.island
import com.hobbies.tracker.ui.screens.SkinScenes.ring
import com.hobbies.tracker.ui.screens.SkinScenes.route

/**
 * Phase 8 P1 (D820): the pure rules of the skins' Home (unit-tested). The moments keep FIXED places in your order
 * (owner 2026-12-21 23:17 UTC): selecting one only moves the highlight and the focus below; nothing is swapped, enlarged,
 * rotated or saved, and no log is written. Hidden and switched-off moments are absent (Settings › Home & moments brings
 * them back).
 */
object SkinHomeRules {
    /** The moments in their fixed places: your order, hidden and switched-off ones left out. */
    fun places(ui: UiPrefs): List<Moment> = HomeOrder.visible(ui, null)

    /**
     * The focus: the moment you picked while it is still shown; otherwise Home's usual top pick (Smart: the moment
     * that fits now); otherwise the first place. Null only with no moment at all.
     */
    fun focus(places: List<Moment>, picked: String?, topPick: Moment?): Moment? =
        places.firstOrNull { it.name == picked } ?: topPick?.takeIf { it in places } ?: places.firstOrNull()

    /** The short visible name (S0-A Revision 1 item 03); TalkBack hears the full moment name. */
    fun short(m: Moment): String = when (m) {
        Moment.CAR -> "Car"
        Moment.QUICK -> "Manga"
        Moment.KOBO -> "Kobo"
        Moment.DECK -> "Deck"
        Moment.BIG_SCREEN -> "TV"
        Moment.BEDTIME -> "Bedtime"
    }

    /** The file-name part of a moment's skin pictures (assets/skins/moment_<x>, island_<x>). */
    fun asset(m: Moment): String = when (m) {
        Moment.CAR -> "car"; Moment.QUICK -> "quick"; Moment.KOBO -> "kobo"; Moment.DECK -> "deck"; Moment.BIG_SCREEN -> "tv"; Moment.BEDTIME -> "bedtime"
    }

    /** What TalkBack hears for a moment place: "Quick moments, Title" or "Quick moments, nothing picked yet". */
    fun spoken(m: Moment, title: String?): String = "${m.label}, " + (title ?: "nothing picked yet")

    /**
     * A stage's height in dp: [share] of the whole screen (the mockup's proportion), but never so tall that the lower
     * block ([lower] dp: Today, title, Up next) and the dock + tabs ([bottom] dp) leave the first view; 300 dp at least.
     * Big text (over 1.3x) gives the stage less (the lower block grows).
     */
    fun stageHeight(fullH: Float, bottom: Float, lower: Float, share: Float, big: Boolean): Float {
        val want = fullH * (if (big) share * 0.72f else share)
        val room = fullH - bottom - (if (big) lower * 1.4f else lower)
        return want.coerceAtMost(room).coerceAtLeast(300f)
    }

    /**
     * D825/D826: the stage's height in dp when the lower block ([lower] dp) must end above the dock inside a [view] dp tall
     * first view: the rest of the view, at most [maxH] (the mockup's share of the screen), at least [minH] (then the lower
     * block scrolls a little).
     */
    fun fitStage(view: Float, lower: Float, minH: Float, maxH: Float): Float =
        (view - lower).coerceAtMost(maxH).coerceAtLeast(minH)

    /** The dock's words in a skin: "Log chapter 710" when the next step is a plain chapter or episode, else null (keep "+1 ch"). */
    fun logWords(v: ProgressView): String? {
        val n = v.next ?: return null
        Regex("^Next chapter: (\\d+)$").find(n)?.let { return "Log chapter ${it.groupValues[1]}" }
        Regex("^Next episode: (.+)$").find(n)?.let { m -> m.groupValues[1].takeIf { it.length <= 12 }?.let { return "Log episode $it" } }
        return null
    }
}

/**
 * Phase 8 P1 (D820): Home in the Arena, Archipelago and Orbit skins (Tier 1, own composition each, D811), after the
 * three original mockups (mandatory benchmarks: composition, proportions, art scale). Same data and actions as the
 * current look: the moments, the focus title and its progress, Up next, Today and its details, What now?, the moment's
 * app, the Home boss (real name and HP; tap = the boss view), the optional cards and the hidden-moments line. The +1,
 * timer, More, the feedback lane with Undo and a running timer's Save stay in the shared dock above the tabs, bound by id
 * to the focus title (never retargeted while a timer or Undo is pending: those keep their own title).
 *
 * Stand-in art (code-drawn scenes, title covers as moment pictures) shows until the art pilot's plates arrive; reviews
 * never call it benchmark level.
 */
@Composable
internal fun SkinHome(
    skin: Skin,
    state: AppState,
    padding: PaddingValues,
    snap: Snapshot?,
    settings: Settings,
    loaded: Boolean,
    rpg: RpgState,
    onOpenItem: (Long) -> Unit,
    onAdd: (Moment) -> Unit,
    onHomeSettings: () -> Unit,
    onQueue: (Moment) -> Unit,
    optional: LazyListScope.() -> Unit,
) {
    // Motion VI.2: the overlay sheets are held only while this Home is on screen.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Vi2Sheets.release() } }
    val items = snap?.items.orEmpty()
    val ui = settings.ui
    val places = if (loaded) SkinHomeRules.places(ui) else emptyList()
    val top = nowPick(snap, ui, com.hobbies.tracker.data.WhatNow.bedtimeOf(settings))?.moment?.let { HomeOrder.visible(ui, it).firstOrNull() }
    // The focus survives leaving the tab and coming back (memory only, never saved).
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = SkinHomeRules.focus(places, picked, top)
    val active = { m: Moment -> items.firstOrNull { it.moment == m && it.status == Status.ACTIVE } }
    val focusItem = focus?.let(active)
    val focusId = if (!loaded) -1L else focusItem?.id ?: -1L
    // The dock acts on exactly the focus title (by id), like the current look's top pick.
    LaunchedEffect(focusId) { state.homeFocusItemId = focusId }
    LaunchedEffect(focus) { state.homeTopMoment = focus }
    DisposableEffect(Unit) {
        state.focusTitleReadable = true; BossHit.homeShownAt = System.currentTimeMillis()
        onDispose { state.homeFocusItemId = -1L; state.homeTopMoment = null; state.focusTitleReadable = true }
    }
    val hb = rememberHomeBoss(snap, rpg, settings, prefer = focusId).takeIf { loaded }
    // D850 (Mythic): one HP fill from zero on each Home entry; real values at once on a change (stale fill cancelled).
    val hpEntry = rememberHpEntry(hb?.let { Triple(it.boss.item.id, it.boss.run, it.boss.hp) })
    var bossOpen by remember { mutableStateOf<HomeBoss?>(null) }
    bossOpen?.let { b -> BossOverview(b.boss, b.fight, rpg, snap?.logs.orEmpty()) { bossOpen = null } }
    // The week's golden day, as the current look shows it (double surprise chance for one hobby today).
    val golden = if (rpg.cls == null) null else com.hobbies.tracker.rpg.Rpg.today().let { today ->
        if (rpg.stable.golden[com.hobbies.tracker.rpg.Stable.weekKey(today)] != null) com.hobbies.tracker.rpg.Stable.goldenOn(rpg.stable, today)
        else com.hobbies.tracker.rpg.Surprises.goldenToday(rpg.seed, today, items.filter { it.status == Status.ACTIVE }.map { it.moment }.toSet())
    }
    var todayOpen by remember { mutableStateOf(false) }
    var listOpen by remember { mutableStateOf(false) }
    val select = { m: Moment -> picked = m.name }
    if (listOpen) MomentListSheet(places, focus, active, onPick = { select(it); listOpen = false }) { listOpen = false }

    val conf = LocalConfiguration.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val big = LocalDensity.current.fontScale > 1.3f
    val side = com.hobbies.tracker.ui.theme.W1.margin(conf.screenWidthDp)
    val stage = StageArgs(places, focus, active, select, hb, focusId, statusTop, big) { bossOpen = it }
    // Plus (D828): one shared quiet row (Today | Up next | What now?) right above the dock, and one shared media card.
    val upNext = focus?.let { f -> items.filter { it.moment == f && it.status == Status.UP_NEXT }.minByOrNull { it.queueOrder } }
    val row: @Composable () -> Unit = {
        Column {
            SkinQuickRow(
                snap?.momentsToday ?: 0, settings.dailyGoal, todayOpen, { todayOpen = !todayOpen },
                focus, upNext, { focus?.let(onQueue) }, { focus?.let(onAdd) }, { state.showWhatNow = true },
            )
            if (todayOpen) TodayDetails(snap)
            ScrollLine(snap, rememberScrollMinutes(snap, settings))
        }
    }
    // 1354 polish (D841): Archipelago's card is shorter (it still grows for a two-line title) so the map gets ~49 %.
    val cardH = if (skin == Skin.ARCHIPELAGO) 95.dp else 115.dp
    val focusBlock: @Composable () -> Unit = {
        // First use (no current title anywhere yet) gets the current look's one plain line; no flag is saved.
        if (snap != null && items.none { it.status == Status.ACTIVE }) Text("Each moment has a pick and a queue.", color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.secondary)
        if (focus != null) SkinFocus(
            skin, focus, focusItem, settings, state, onOpenItem, onAdd, cardH,
            tonight = if (focus == Moment.BEDTIME && WindDown.isNight()) snap?.bedtimeEpisodesTonight else null,
            golden = focus == golden && focusItem != null,
            finish = focusItem?.let { a -> snap?.logs?.let { l -> com.hobbies.tracker.data.LengthText.home(a, l, System.currentTimeMillis()) } },
        )
    }
    // D825: the first view always ends with the media card and the quiet row fully above the dock: the lower block is
    // measured and the stage takes the rest of the screen (within the skin's share), on every phone and text size.
    var lowerPx by remember(skin) { mutableStateOf(0) }
    val dens = LocalDensity.current
    val measured = Modifier.onSizeChanged { if (it.height != lowerPx) lowerPx = it.height }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val view = maxHeight - padding.calculateBottomPadding() - 4.dp
    val lowerEst = when (skin) { Skin.ARCHIPELAGO -> 310.dp; else -> 200.dp }
    val lower = if (lowerPx > 0) with(dens) { lowerPx.toDp() } else lowerEst
    // The approved Plus targets' shares of the whole screen: Arena stage through the HP ~61 %, Archipelago map ~49 %,
    // Orbit through the HP ~61 %; less only when the lower block needs it (big text).
    val share = when (skin) { Skin.ARENA -> 0.61f; Skin.ARCHIPELAGO -> 0.49f; else -> 0.61f }
    val stageH = SkinHomeRules.fitStage(view.value, lower.value, minH = if (skin == Skin.ORBIT) 330f else 280f, maxH = maxHeight.value * share).dp
    val inset = conf.screenWidthDp.dp * 0.035f
    androidx.compose.runtime.CompositionLocalProvider(LocalHpEntry provides hpEntry) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        when (skin) {
            Skin.ARENA -> item(key = "stage") { ArenaStage(stage, stageH) }
            Skin.ARCHIPELAGO -> item(key = "stage") { ArchipelagoStage(stage, stageH) }
            else -> item(key = "stage") { OrbitStage(stage, conf.screenWidthDp.dp, stageH) { listOpen = true } }
        }
        item(key = "focus") {
            Column(measured.padding(horizontal = inset).padding(top = if (skin == Skin.ARCHIPELAGO) 0.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                focusBlock()
                if (skin == Skin.ARCHIPELAGO) {
                    if (hb != null) ArchipelagoBossCard(hb, focusId) { bossOpen = it }
                    // No boss card left to play a completion in: an ending never waits for a later boss (D883).
                    else LaunchedEffect(Unit) { if (com.hobbies.tracker.ui.bossmotion.BossMotion.final != null) com.hobbies.tracker.ui.bossmotion.BossMotion.cancelAll() }
                }
                row()
            }
        }
        item(key = "gap") { Spacer(Modifier.height(12.dp)) }
        val wrap: LazyListScope = this
        optional(wrap)
        val hidden = ui.hiddenMoments - ui.offMoments
        if (hidden.isNotEmpty()) item(key = "hidden") {
            Row(
                Modifier.padding(horizontal = side).fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Show or hide moments", onClick = onHomeSettings)
                    .heightIn(min = 48.dp).padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${hidden.size} hidden: " + ui.moments.filter { it in hidden }.joinToString(", ") { it.label } + ". Their titles stay in Library.",
                    color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.meta, modifier = Modifier.weight(1f),
                )
                Text("Change", color = C.Violet, style = com.hobbies.tracker.ui.theme.W1.action, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    }
    }
}

/** D850: the Home HP entry's progress (1 = real values), provided by [SkinHome]. */
internal val LocalHpEntry = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<Float>> { androidx.compose.runtime.mutableStateOf(1f) }

private object NoBoss

/**
 * D850: every real Home entry with a boss runs one fill and count from zero to the current HP (max unchanged): 170 ms
 * delay, 1460 ms smoothstep. Never again on an ordinary recomposition (remembered for this entry); a change of boss or
 * HP while it runs (or later) shows the real values at once. Motion Off: real values at once.
 */
@Composable
internal fun rememberHpEntry(key: Any?): androidx.compose.runtime.State<Float> {
    val off = com.hobbies.tracker.ui.fx.LocalMotion.current == com.hobbies.tracker.ui.fx.MotionLevel.OFF
    val a = remember { androidx.compose.animation.core.Animatable(if (off) 1f else 0f) }
    val first = remember { arrayOf<Any?>(NoBoss) }
    LaunchedEffect(key) {
        if (key == null) return@LaunchedEffect
        if (first[0] === NoBoss && !off) {
            first[0] = key
            kotlinx.coroutines.delay(HpEntryRules.DELAY_MS.toLong())
            a.animateTo(1f, androidx.compose.animation.core.tween(HpEntryRules.FILL_MS, easing = { MythicMotion.smooth(it) }))
        } else { first[0] = key; a.snapTo(1f) }
    }
    return a.asState()
}

object HpEntryRules {
    const val DELAY_MS = 170
    const val FILL_MS = 1460
    /** The HP shown at entry progress [t] (whole HP, never above the real value). */
    fun shown(hp: Int, t: Float): Int = if (t >= 1f) hp else (hp * t.coerceIn(0f, 1f)).toInt().coerceIn(0, hp.coerceAtLeast(0))
}

/** The boss HP numbers, counting with the entry fill; TalkBack always hears the real values. */
@Composable
private fun HpCount(hb: HomeBoss, color: Color, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val t by LocalHpEntry.current
    val real = homeBossHp(hb.boss)
    val f = java.text.NumberFormat.getIntegerInstance()
    Text(
        if (t >= 1f) real else "${f.format(HpEntryRules.shown(hb.boss.hp, t))} / ${f.format(hb.boss.maxHp)} HP", color = color, style = style.capScale(), maxLines = 1,
        modifier = modifier.clearAndSetSemantics { contentDescription = real },
    )
}

/** What every stage needs: the fixed moment places, the focus, the Home boss and where the status bar ends. */
private class StageArgs(
    val places: List<Moment>,
    val focus: Moment?,
    val active: (Moment) -> Item?,
    val select: (Moment) -> Unit,
    val boss: HomeBoss?,
    val focusId: Long,
    val statusTop: Dp,
    val big: Boolean,
    val openBoss: (HomeBoss) -> Unit,
)

/** A moment place's picture (stand-in): the current title's cover, else the moment's sign. Decorative. */
@Composable
private fun MomentPicture(m: Moment, item: Item?, modifier: Modifier) {
    // The generic moment picture of the skins (D830 pilot) when there is one; otherwise the current title's cover.
    SkinArt.remember(plusMoment(m))?.let { img ->
        androidx.compose.foundation.Image(img, null, modifier.clearAndSetSemantics { }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        return
    }
    Cover(item, modifier, emojiSize = 26, fallback = {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(C.Surface2, C.Bg))), contentAlignment = Alignment.Center) {
            Text(m.emoji, fontSize = 24.sp)
        }
    })
}

/**
 * Motion VI.2 (D873): the supplied moment picture drawn whole into its placement box (FillBounds: no crop, fit or
 * trim) with its own lights on top (reference moment()). False when VI.2 is off or has no picture for [m] (Kobo):
 * the caller then draws the current picture.
 */
@Composable
private fun Vi2Tile(m: Moment, skin: Skin, sec: androidx.compose.runtime.State<Float>, modifier: Modifier): Boolean {
    if (!Vi2.on) return false
    val i = Vi2Fx.index(m)
    if (i < 0) return false
    val img = SkinArt.remember(Vi2.art(skin, m)) ?: return false
    val moving = vi2Moving()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val k = if (skin == Skin.ORBIT) 2 else 0
    val pen = remember { Vi2Fx.Pen() }
    Box(modifier.clearAndSetSemantics { }) {
        androidx.compose.foundation.Image(img, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
        if (moving) Canvas(Modifier.fillMaxSize()) {
            val atlas = if (i == 1) Vi2Sheets.get(ctx, if (k == 2) "vi2fx_orbit_atlas" else "vi2fx_arena_atlas") else null
            Vi2Sheets.arrived.intValue
            with(Vi2Fx) { moment(pen, k, i, loop(sec.value), atlas) }
        }
    }
    return true
}

/** The 48 dp+ tap target of one moment place: a tab, its selected state spoken, nothing saved on tap. */
private fun Modifier.momentTab(m: Moment, item: Item?, selected: Boolean, onPick: (Moment) -> Unit): Modifier =
    // One accessibility node per place: its spoken name, the tab role, selected and the tap action (the semantics set
    // here replace the inner ones, so TalkBack and the layout dump see exactly this node).
    this.clearAndSetSemantics {
        contentDescription = SkinHomeRules.spoken(m, item?.title)
        role = Role.Tab
        this.selected = selected
        onClick(label = "Show ${m.label}") { onPick(m); true }
    }.selectable(selected = selected, role = Role.Tab) { onPick(m) }

// ------------------------------------------------------------------------------------------------------------ Arena

/**
 * M (Arena): the full-height figure on the hall floor, the moments as an image rail down the RIGHT edge (owner
 * 2026-12-22: under the right thumb; fixed places, the picked one framed in a strong red rim with its halo), the boss
 * standing left of the rail and its name and HP line on the dark floor. The hall picture itself is never mirrored.
 */
@Composable
private fun ArenaStage(a: StageArgs, height: Dp) {
    val ramp = SkinType.current
    val sec = rememberMythicSeconds() // D850 Mythic: rain, breathing roof light, floor reflections, light on the figure
    Box(Modifier.fillMaxWidth().height(height).clipToBounds()) {
        SkinScenes.ArenaHall()
        // Boss Motion 03 (D883): during a hit the hall shakes with the boss inside this clipped stage; the still hall
        // stays underneath, so no edge opens. The rail, name, HP and controls never move.
        if (com.hobbies.tracker.ui.bossmotion.BossMotion.kickPx != Offset.Zero) SkinScenes.ArenaHall(Modifier.bossShake())
        val hb = a.boss
        val rail = 104.dp
        val fin = com.hobbies.tracker.ui.bossmotion.BossMotion.final
        if (hb == null && fin != null) BossFinal(fin, FigureCrop.FULL, Modifier.padding(end = rail * 0.75f, top = a.statusTop + 4.dp, bottom = 86.dp).fillMaxSize())
        // The figure: feet on the floor line, standing left of the rail (full-body cut-out, never a box; placed by its
        // painted bounds, D825), clear of the status bar and the name block.
        val feet = 86.dp
        if (hb != null) {
            // Plus: a soft contact shadow on the wet floor under the figure's feet (it stands, it doesn't float).
            Canvas(Modifier.fillMaxSize().bossShake().clearAndSetSemantics { }) {
                val cx = (size.width - (rail * 0.75f).toPx()) / 2
                val cy = size.height - feet.toPx()
                val w = size.width * 0.36f
                drawOval(
                    // Boss Motion 03: the contact shadow belongs to the actor; it fades while an ending takes it away.
                    Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.62f * com.hobbies.tracker.ui.bossmotion.BossMotion.shadow), Color.Transparent), center = Offset(cx, cy), radius = w / 2),
                    topLeft = Offset(cx - w / 2, cy - w * 0.09f), size = androidx.compose.ui.geometry.Size(w, w * 0.18f),
                )
            }
            SkinBossFigure(
                hb,
                // The figure may stand partly behind the rail (as in the mockup); it is centred left of the rail's middle.
                Modifier.padding(start = 0.dp, end = rail * 0.75f, top = a.statusTop + 4.dp, bottom = feet).fillMaxSize()
                    .silhouetteLight(sec, Color(0xFFCFE8FF), 7.8f)
                    // A painted figure is silent (the name below speaks); the honest stand-in says "No boss picture yet".
                    .clickable(onClickLabel = "Open the boss", role = Role.Button) { a.openBoss(hb) },
                FigureCrop.FULL,
            ) { CoverStandIn(hb, Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp).fillMaxWidth(0.5f)) }
            val hall = if (vi2Moving()) SkinArt.remember("arena_colosseum|arena_stage") else null
            if (hall != null) {
                // VI.2 (D873, supersedes the Mythic weather while it runs): roof light, the painted torches, wet-floor
                // reflections and ripples, rain; drawn in the reference stage's units (709 × 930 over the same hall
                // picture, cropped from the bottom like the hall itself) so every light sits on its painted source.
                val pen = remember { Vi2Fx.Pen() }
                Canvas(Modifier.fillMaxSize().bossShake().clearAndSetSemantics { }) {
                    val iw = hall.width.toFloat(); val ih = hall.height.toFloat()
                    val sRef = maxOf(709f / iw, 930f / ih); val oxR = (709f - iw * sRef) / 2; val oyR = 930f - ih * sRef
                    val sD = maxOf(size.width / iw, size.height / ih); val oxD = (size.width - iw * sD) / 2; val oyD = size.height - ih * sD
                    val k = sD / sRef
                    translate(oxD - k * oxR, oyD - k * oyR) { scale(k, k, Offset.Zero) { with(Vi2Fx) { arenaStage(pen, loop(sec.value)) } } }
                }
            } else Canvas(Modifier.fillMaxSize().bossShake().clearAndSetSemantics { }) { arenaWeather(sec.value) }
            // Name and HP on the floor (live text; the floor is shaded for AA).
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = rail + 8.dp, bottom = 12.dp)
                    .clickable(onClickLabel = "Open the boss", role = Role.Button) { a.openBoss(hb) }
                    .then(ownBossName(hb.boss).let { own -> Modifier.semantics(mergeDescendants = true) { contentDescription = homeBossSpoken(hb, hb.boss.item.id == a.focusId, own) } }),
            ) {
                fightFor(hb, a.focusId)?.let { Text(it, color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Text(homeBossName(hb, ownBossName(hb.boss)), color = C.Text, style = (ramp?.section ?: com.hobbies.tracker.ui.theme.W1.heading).copy(fontSize = 24.sp, lineHeight = 29.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HpBar(hb, Modifier.weight(1f).height(12.dp), outlined = true)
                    Spacer(Modifier.width(10.dp))
                    HpCount(hb, color = C.Text, style = (ramp?.hp ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontFeatureSettings = "tnum"))
                }
            }
        }
        // The rail: fixed places in your order. Each place is its picture plus its name (taller at big text); the gaps
        // shrink first, then the pictures (never below 30 dp; picture + name stay a 48 dp+ target). If six places
        // still don't fit (small screens, 2x text) the rail scrolls, so every place stays visible and tappable.
        val n = a.places.size.coerceAtLeast(1)
        val labelH = with(LocalDensity.current) { (ramp?.label?.lineHeight ?: com.hobbies.tracker.ui.theme.W1.meta.lineHeight).toDp() }
        val avail = height - a.statusTop - 12.dp
        val slot = avail / n
        val tile = (slot - labelH - 6.dp).coerceIn(30.dp, 80.dp)
        val railScroll = rememberScrollState()
        Column(
            Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = a.statusTop + 6.dp, bottom = 6.dp).width(rail - 8.dp)
                .let { if ((tile + labelH + 2.dp) * n > avail) it.verticalScroll(railScroll) else it },
            verticalArrangement = Arrangement.spacedBy((slot - tile - labelH).coerceIn(2.dp, 16.dp)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            a.places.forEach { m ->
                val it = a.active(m)
                val sel = m == a.focus
                Column(Modifier.momentTab(m, it, sel, a.select).widthIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    // VI.2 (D873): the supplied picture's own box (supplied placements, plate px x the reference scale, never
                    // larger than the rail's slot allows) with the 13-unit corner radius; the frame and halo stay live.
                    val vi = if (Vi2.on && Vi2.pack) Vi2Fx.index(m) else -1
                    val vk = minOf(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp / 709f, tile.value / 125f)
                    val shape = if (vi >= 0) RoundedCornerShape((13f * vk).dp) else RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.inner)
                    Box(
                        (if (vi >= 0) Modifier.size(width = (Vi2Place.arena(vi)[2] * vk).dp, height = (Vi2Place.arena(vi)[3] * vk).dp) else Modifier.size(width = tile * 1.1f, height = tile))
                            .drawBehind {
                                if (sel) for ((grow, al) in listOf(18f to 0.16f, 10f to 0.28f)) drawRoundRect(
                                    C.Selection.copy(alpha = al), topLeft = Offset(-grow, -grow),
                                    size = androidx.compose.ui.geometry.Size(size.width + grow * 2, size.height + grow * 2),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(30f + grow),
                                )
                            }
                            .clip(shape).border(if (sel) 4.dp else 1.dp, if (sel) C.Selection else C.Outline.copy(alpha = 0.6f), shape),
                    ) { if (!Vi2Tile(m, Skin.ARENA, sec, Modifier.fillMaxSize())) MomentPicture(m, it, Modifier.fillMaxSize()) }
                    // Plus: the name on a dark backing, readable over any picture.
                    Text(
                        SkinHomeRules.short(m), color = C.Text, style = (ramp?.label ?: com.hobbies.tracker.ui.theme.W1.meta).capScale(), maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xD9060B14)).padding(horizontal = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * The honest stand-in when a boss has no picture at all (A6). Restyle (D910, the audit's "never an empty boss card"):
 * the title's own hero picture in this skin (its media panorama) when there is one, else its cover, filling the frame;
 * a small label still says that the boss has no picture yet.
 */
@Composable
private fun CoverStandIn(hb: HomeBoss, modifier: Modifier) {
    val shape = RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.card)
    val pano = SkinArt.remember("media_" + SkinPlusRules.key(hb.boss.item.title) + "_" + SkinPlusRules.word(com.hobbies.tracker.ui.theme.Skins.current))
    Box(modifier.aspectRatio(0.7f).clip(shape).border(2.dp, C.Outline, shape).background(C.Surface2)) {
        if (pano != null) androidx.compose.foundation.Image(pano, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = androidx.compose.ui.BiasAlignment(0f, -0.6f))
        else Cover(hb.boss.item, Modifier.fillMaxSize(), emojiSize = 40)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.62f to Color.Transparent, 1f to C.Bg.copy(alpha = 0.7f))))
        Text("No boss picture yet", color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp)
            .clip(RoundedCornerShape(8.dp)).background(Color(0xB3060B14)).padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

/** The boss's HP bar in the skin's HP colour on its track: exactly the HP numbers shown beside it, never a % of the title. */
@Composable
private fun HpBar(hb: HomeBoss, modifier: Modifier, outlined: Boolean) {
    val entry = LocalHpEntry.current
    val real = (hb.boss.hp / hb.boss.maxHp.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val hp = C.Hp; val track = C.Track; val edge = C.Outline
    Canvas(modifier.clearAndSetSemantics { }) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        val f = real * entry.value // D850: the entry fill (read while drawing: no recomposition per frame)
        if (f > 0f) drawRoundRect(hp, size = size.copy(width = (size.width * f).coerceAtLeast(size.height)), cornerRadius = r)
        if (outlined) drawRoundRect(edge.copy(alpha = 0.8f), cornerRadius = r, style = Stroke(1.5.dp.toPx()))
    }
}

// ------------------------------------------------------------------------------------------------------ Archipelago

/**
 * Where each fixed place sits on the map: (x, waterline y) as fractions of the map, and the island's width as a fraction
 * of the map's width (place 0 = the near harbour; farther = higher and smaller). D825: spaced so no two islands or labels
 * overlap from 320 dp to the S26 Ultra's 411 dp; selection never moves or resizes a place.
 */
private val ISLES = listOf(
    Triple(0.50f, 0.82f, 0.44f), Triple(0.22f, 0.30f, 0.27f), Triple(0.78f, 0.27f, 0.27f),
    Triple(0.16f, 0.59f, 0.28f), Triple(0.84f, 0.58f, 0.28f), Triple(0.50f, 0.43f, 0.22f),
)

/**
 * Plus (D828, B3+): the approved anchors of the supplied islands: (x centre, base y = where the island's picture ends,
 * as fractions of the map) and the island's width as a fraction of the map's width. Place 0 = the near harbour (lower
 * centre), 1 upper left, 2 upper right, 3 mid left, 4 mid right; a sixth place sits in the middle.
 */
private val PLUS_ISLES = listOf(
    Triple(0.50f, 0.83f, 0.52f), Triple(0.23f, 0.32f, 0.30f), Triple(0.79f, 0.32f, 0.34f),
    Triple(0.15f, 0.59f, 0.33f), Triple(0.84f, 0.59f, 0.33f), Triple(0.50f, 0.50f, 0.22f),
)

/** Where a painted island meets the water, as a fraction of its picture's height (the art's cliffs go below). */
private const val WATERLINE = 0.74f

/**
 * O (Archipelago): the whole landscape is the selector. Each moment is an island in a fixed place of your order, sitting
 * IN the water (D825: the cliff foot fades into the sea, a foam line and a soft shadow mark the shore; far islands are
 * smaller and hazier), joined to the harbour by golden routes; the picked one gets a warm harbour light, the bright route
 * and the gold label. Labels lie on the water below their island, above every island (no island ever covers a label).
 */
@Composable
private fun ArchipelagoStage(a: StageArgs, height: Dp) {
    val gold = C.Selection
    val sec = rememberMythicSeconds()
    Box(Modifier.fillMaxWidth().height(height).clipToBounds()) {
        SkinScenes.Sea()
        // D850 Mythic: water shimmer (small glints drifting on the sea, behind the islands).
        // (VI.2 replaces it with its own sun glitter and swell highlights.)
        if (!vi2Moving()) Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) { seaShimmer(sec.value) }
        val places = a.places.take(ISLES.size)
        // Plus (D828): the supplied transparent islands at the approved anchors; the pilot's islands otherwise.
        val plusArt = places.associateWith { SkinArt.remember("isle_" + SkinHomeRules.asset(it)) }
        val pilotArt = places.associateWith { SkinArt.remember("island_" + SkinHomeRules.asset(it)) }
        val plus = plusArt.values.any { it != null }
        val geo = if (plus) PLUS_ISLES else ISLES
        val boat = if (plus) SkinArt.remember("archipelago_sailboat") else null
        // B3+: the sea melts into the panel below (no straight edge).
        // 1356 polish: a short fade only, so the recovered height shows sea, not a dark strip.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.07f).background(Brush.verticalGradient(listOf(Color.Transparent, C.Bg))).clearAndSetSemantics { })
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val mapW = maxWidth; val mapH = maxHeight
            if (Vi2.on && Vi2.pack) { Vi2ArchipelagoMap(a, places, sec, mapW, mapH, places.associateWith { plusArt[it] ?: pilotArt[it] }); return@BoxWithConstraints }
            val boxOf = { i: Int -> if (plus) mapW * geo[i].third else (mapW * geo[i].third).coerceAtMost(mapH * geo[i].third * 1.0f).coerceAtLeast(56.dp) }
            boat?.let {
                // Owner 2026-12-23 (1366: the boats never moved): the two supplied boats sail slowly to and fro across the
                // open water, bobbing and rocking on the swell (translation only, never a zoom).
                listOf(Triple(0.40f, 0.19f, 0.055f), Triple(0.66f, 0.46f, 0.045f)).forEachIndexed { k, (bx, by, bw) -> androidx.compose.foundation.Image(
                    it, null,
                    Modifier.offset(x = mapW * bx, y = mapH * by).width(mapW * bw).clearAndSetSemantics { }.graphicsLayer {
                        val t = sec.value
                        val two = 2f * Math.PI.toFloat()
                        val sail = kotlin.math.sin(t * two / (24f + 5f * k) + k * 2.1f)
                        translationX = sail * mapW.toPx() * (if (k == 0) 0.07f else 0.05f)
                        translationY = kotlin.math.sin(t * two / 3.4f + k) * 1.6.dp.toPx()
                        rotationZ = kotlin.math.sin(t * two / 4.1f + k * 1.3f) * 3f
                    },
                    contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
                ) }
            }
            // The water layer: routes, shadows and the picked island's harbour light and gold shoreline (decorative).
            Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
                val pts = places.indices.map { i -> Offset(size.width * geo[i].first, size.height * geo[i].second) }
                places.indices.drop(1).forEach { i -> route(pts[0], pts[i], gold, bright = places[i] == a.focus || places[0] == a.focus, t = sec.value) }
                places.forEachIndexed { i, m ->
                    val bw = boxOf(i).toPx()
                    val c = if (plus) Offset(pts[i].x, pts[i].y - bw * 0.12f) else pts[i]
                    if (m == a.focus) {
                        val breath = if (sec.value == 0f) 1f else 0.78f + 0.22f * kotlin.math.sin(sec.value * 2f * Math.PI.toFloat() / 3.4f)
                        drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = 0.42f * breath), Color.Transparent), center = c, radius = bw * 0.75f), bw * 0.75f, c)
                        val ring = androidx.compose.ui.geometry.Size(bw * 1.04f, bw * (if (plus) 0.22f else 0.34f))
                        val tl = Offset(c.x - ring.width / 2, c.y - ring.height * (if (plus) 0.5f else 0.45f))
                        drawOval(gold.copy(alpha = 0.30f), tl, ring, style = Stroke(9.dp.toPx()))
                        drawOval(gold, tl, ring, style = Stroke(2.5.dp.toPx()))
                    }
                    // A subtle shadow on the water under the island (no grey outline).
                    drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.32f), Color.Transparent), center = c, radius = bw * 0.46f),
                        Offset(c.x - bw * 0.46f, c.y - bw * 0.07f), androidx.compose.ui.geometry.Size(bw * 0.92f, bw * 0.24f))
                    if (!plus) drawOval(Color.White.copy(alpha = 0.16f), Offset(c.x - bw * 0.34f, c.y - bw * 0.05f), androidx.compose.ui.geometry.Size(bw * 0.68f, bw * 0.13f), style = Stroke(3.dp.toPx()))
                    if (plusArt[m] == null && pilotArt[m] == null) island(c, size.width * geo[i].third * 0.45f, i + 3)
                }
            }
            for (labels in listOf(false, true)) places.forEachIndexed { i, m ->
                val (fx, fy, _) = geo[i]
                val it = a.active(m)
                val sel = m == a.focus
                val bw = boxOf(i)
                val own = plusArt[m]
                val painted = own ?: pilotArt[m]
                if (!labels) {
                    // The island: the moment's tap target (its whole picture, 56 dp+), one tab node with its selected state.
                    val bh = if (own != null) bw * (own.height.toFloat() / own.width) else bw
                    val top = mapH * fy - (if (own != null) bh else if (painted != null) bw * WATERLINE else bw * 0.6f)
                    Box(
                        Modifier.offset(x = mapW * fx - bw / 2, y = top).size(width = bw, height = bh).zIndex(if (sel) 1f else 0f).momentTab(m, it, sel, a.select),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (own != null) androidx.compose.foundation.Image(own, null, Modifier.fillMaxSize().clearAndSetSemantics { })
                        else if (painted != null) PilotIsland(painted, fy)
                        else {
                            // The landmark standing on the island: the title's cover (stand-in for the painted island scene).
                            val cardW = bw * 0.42f
                            MomentPicture(m, it, Modifier.size(width = cardW, height = cardW * 1.3f).clip(RoundedCornerShape(6.dp)).border(1.dp, Color(0x66FFF3D0), RoundedCornerShape(6.dp)))
                        }
                    }
                } else {
                    // The label on the water at its island's foot, above all islands; same size picked or not (only gold + glow).
                    val pill = RoundedCornerShape(50)
                    Box(
                        Modifier.offset(x = mapW * fx - bw / 2, y = mapH * fy + (if (plus) (-12).dp else bw * 0.06f)).width(bw).zIndex(if (sel) 3f else 2f).clearAndSetSemantics { },
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        IsleLabel(m, sel, gold)
                    }
                }
            }
        }
    }
}

/** An island's name on the water: same size picked or not (only gold + glow); above every island. */
@Composable
private fun IsleLabel(m: Moment, sel: Boolean, gold: Color) {
    val pill = RoundedCornerShape(50)
    Text(
        SkinHomeRules.short(m), color = if (sel) Color(0xFFFFF3D0) else C.Text,
        style = (SkinType.current?.label ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontSize = capSp(15.sp), fontWeight = if (sel) FontWeight.Bold else FontWeight.SemiBold),
        maxLines = 1, softWrap = false,
        modifier = Modifier.wrapContentWidth(unbounded = true)
            .drawBehind { if (sel) drawRoundRect(gold.copy(alpha = 0.35f), topLeft = Offset(-6f, -6f), size = androidx.compose.ui.geometry.Size(size.width + 12f, size.height + 12f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height)) }
            .clip(pill).background(if (sel) Color(0xF2123A2E) else Color(0xE6061A1B))
            .border(if (sel) 2.dp else 1.dp, if (sel) gold else gold.copy(alpha = 0.30f), pill)
            .padding(horizontal = 12.dp, vertical = 3.dp),
    )
}

/**
 * Motion VI.2 (D873): the reference Archipelago map. The five supplied islands at their placement rectangles (plate units of the
 * reference's 709 × 660 map, through the stage's own width and height fractions; each picture keeps its proportions
 * and stands on its place's base line), place i taking the i-th reference place (your order decides
 * which moment stands where, exactly like the Plus anchors), each island's own life inside its box (page turn and pink
 * petals on Manga, snow and screen light on Deck, warm TV light and its falls, moving drapes, falls, amber windows and
 * purple leaves at Bedtime, the Car's lit waterfall), two boats crossing with wakes behind the islands, the sun's
 * glitter and the picked island's halo sweep. Labels, routes, selection and taps stay live and separate.
 */
@Composable
private fun Vi2ArchipelagoMap(a: StageArgs, places: List<Moment>, sec: androidx.compose.runtime.State<Float>, mapW: Dp, mapH: Dp, fallback: Map<Moment, androidx.compose.ui.graphics.ImageBitmap?>) {
    val gold = C.Selection
    // The current stage transform (fractions of the map, like the Plus anchors): x by the width, y by the height; each
    // picture keeps its own proportions (sized by the width), standing on its place's base line, never stretched.
    val sx = mapW.value / Vi2Place.MAP_W.toFloat(); val sy = mapH.value / Vi2Place.MAP_H.toFloat() // dp per map unit
    val art = places.associateWith { SkinArt.remember(Vi2.art(Skin.ARCHIPELAGO, it)) }
    val boat = SkinArt.remember("archipelago_sailboat")
    val moving = vi2Moving()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // The sixth place (Kobo, when on) keeps the middle of the map, between the routes.
    fun slot(i: Int): DoubleArray = if (i < 5) Vi2Place.ISLES[i] else doubleArrayOf(286.0, 250.0, 137.0, 100.0)
    // Place i's picture box in dp: left, top, width, height.
    val boxes = remember(places, sx, sy) { places.mapIndexed { i, m -> Vi2Place.fit(slot(i), Vi2Fx.index(m), sx, sy) } }
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        scale(sx * density, sy * density, Offset.Zero) {
            if (moving) with(Vi2Isles) { water(Vi2Fx.loop(sec.value)) }
            if (boat != null) with(Vi2Isles) { boats(Vi2Fx.loop(sec.value)) { x, y, roll ->
                translate(x, y) { rotate(roll * 3f, Offset.Zero) { scale(18f / boat.width, 18f / boat.width * sx / sy, Offset.Zero) {
                    drawImage(boat, Offset(-boat.width / 2f, -boat.height * 0.88f))
                } } }
            } }
        }
    }
    // Routes, the island shadows and the picked island's harbour light, halo and its travelling light.
    // D940: the island shadows and the picked island's glow never change while the map stands, so their gradients
    // and strokes are made once per size; only the routes' travelling lights and the halo sweep follow the clock.
    androidx.compose.foundation.layout.Spacer(Modifier.fillMaxSize().clearAndSetSemantics { }.drawWithCache {
        fun base(i: Int, f: Float) = boxes[i].let { b -> Offset((b[0] + b[2] / 2) * density, (b[1] + b[3] * f) * density) }
        val pts = places.indices.map { base(it, 0.86f) }
        val shade = places.indices.map { i -> val w = boxes[i][2] * density; Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.32f), Color.Transparent), center = base(i, 0.90f), radius = w * 0.46f) }
        val fi = places.indexOf(a.focus)
        val glow = if (fi >= 0) boxes[fi][2] * density * 0.6f else 0f
        val glowBrush = if (fi >= 0) Brush.radialGradient(listOf(gold.copy(alpha = 0.42f), Color.Transparent), center = base(fi, 0.90f), radius = glow) else null
        val wide = Stroke(9.dp.toPx()); val thin = Stroke(2.5.dp.toPx())
        onDrawBehind {
            places.indices.drop(1).forEach { i -> with(SkinScenes) { route(pts[0], pts[i], gold, bright = places[i] == a.focus || places[0] == a.focus, t = sec.value) } }
            places.forEachIndexed { i, m ->
                val w = boxes[i][2] * density; val h = boxes[i][3] * density
                val c = base(i, 0.90f)
                drawOval(shade[i], Offset(c.x - w * 0.46f, c.y - h * 0.06f), androidx.compose.ui.geometry.Size(w * 0.92f, h * 0.2f))
                if (m == a.focus) {
                    val ring = androidx.compose.ui.geometry.Size(w * 1.03f, h * 0.27f)
                    val tl = Offset(c.x - ring.width / 2, c.y - ring.height / 2)
                    drawCircle(glowBrush!!, glow, c)
                    drawOval(gold.copy(alpha = 0.30f), tl, ring, style = wide)
                    drawOval(gold, tl, ring, style = thin)
                    if (moving) with(Vi2Isles) { haloSweep(c, ring, Vi2Fx.loop(sec.value), gold) }
                }
            }
        }
    })
    for (labels in listOf(false, true)) places.forEachIndexed { i, m ->
        val b = boxes[i]
        val sel = m == a.focus
        val cx = b[0] + b[2] / 2; val bottom = b[1] + b[3]
        if (!labels) {
            val vi = Vi2Fx.index(m)
            val own = art[m]
            // The tap target: the whole picture, at least 48 dp each way (centred on it, on its base line).
            val tw = maxOf(b[2], 48f); val th = maxOf(b[3], 48f)
            Box(Modifier.offset(x = (cx - tw / 2).dp, y = (bottom - th).dp).size(width = tw.dp, height = th.dp).zIndex(if (sel) 1f else 0f).momentTab(m, a.active(m), sel, a.select)) {
                Box(Modifier.align(Alignment.BottomCenter).size(width = b[2].dp, height = b[3].dp)) {
                    if (own != null) {
                        androidx.compose.foundation.Image(own, null, Modifier.fillMaxSize().clearAndSetSemantics { }, contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
                        if (moving && vi >= 0) Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) { Vi2Sheets.arrived.intValue; with(Vi2Isles) { life(ctx, vi, Vi2Fx.loop(sec.value)) } }
                    } else fallback[m]?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize().clearAndSetSemantics { }, contentScale = androidx.compose.ui.layout.ContentScale.Fit) }
                        ?: MomentPicture(m, a.active(m), Modifier.align(Alignment.Center).fillMaxSize(0.45f).clip(RoundedCornerShape(6.dp)))
                }
            }
        } else {
            val dy = if (i < 5) Vi2Place.LABEL_DY[i] else 6.0
            Box(Modifier.offset(x = b[0].dp, y = (bottom + (dy * sy).toFloat()).dp - 13.dp).width(b[2].dp).zIndex(if (sel) 3f else 2f).clearAndSetSemantics { }, contentAlignment = Alignment.TopCenter) {
                IsleLabel(m, sel, gold)
            }
        }
    }
}

/** A pilot island picture (before the Plus islands): far ones hazier, the cliff foot dissolving into the sea below it. */
@Composable
private fun PilotIsland(painted: androidx.compose.ui.graphics.ImageBitmap, fy: Float) {
    val haze = Color(0xFF9FC9C4).copy(alpha = ((0.62f - fy).coerceAtLeast(0f) * 0.55f))
    val sea = Color(0xFF0E4F55)
    androidx.compose.foundation.Image(
        painted, null,
        Modifier.fillMaxSize().clearAndSetSemantics { }
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (haze.alpha > 0f) drawRect(haze, blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop)
                val wl = size.height * WATERLINE
                drawRect(sea.copy(alpha = 0.35f), topLeft = Offset(0f, wl), blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop)
                drawRect(
                    Brush.radialGradient(0f to Color.Black, 0.55f to Color.Black, 1f to Color.Transparent, center = Offset(size.width / 2, wl - size.height * 0.30f), radius = size.height * 0.52f),
                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                )
            },
    )
}

/**
 * B3+ (D828): the boss as its own panoramic card under the media card: the boss's own panorama when there is one, else
 * the coast with the boss's head and shoulders large on the left half, feathered into it (no hard seam); name, live HP
 * and the proportional gold bar on the dark right. Tap = the boss view.
 */
@Composable
private fun ArchipelagoBossCard(hb: HomeBoss, focusId: Long, onOpen: (HomeBoss) -> Unit) {
    val shape = RoundedCornerShape(17.dp)
    val ramp = SkinType.current
    val name = homeBossName(hb, ownBossName(hb.boss))
    // 1356 polish: the clean supplied figure wins over a panorama painted with the older figure (it looked rough).
    val clean = SkinArt.remember("bossfig_" + SkinPlusRules.key(name))
    val pano = if (clean == null) SkinArt.remember("bossmedia_" + SkinPlusRules.key(name) + "_archipelago") else null
    val coast = if (pano == null) SkinArt.remember("archipelago_sea|archipelago_map") else null
    Box(
        Modifier.fillMaxWidth().heightIn(min = 129.dp).clip(shape).background(C.Surface).border(1.dp, C.Selection.copy(alpha = 0.55f), shape)
            .travelBorder(rememberMythicSeconds(), Color(0xFFFF616C), 6.42f, 17.dp) // D850: the red light round the boss card
            .clickable(onClickLabel = "Open the boss", role = Role.Button) { onOpen(hb) }
            .then(ownBossName(hb.boss).let { own -> Modifier.semantics(mergeDescendants = true) { contentDescription = homeBossSpoken(hb, hb.boss.item.id == focusId, own) } }),
    ) {
        Box(Modifier.matchParentSize().clearAndSetSemantics { }) {
            if (pano != null) androidx.compose.foundation.Image(pano, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.CenterStart)
            else {
                coast?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.Center) }
                // Boss Motion 03: the coast shakes with the boss inside the card (the still coast underneath; text stays).
                if (coast != null && com.hobbies.tracker.ui.bossmotion.BossMotion.kickPx != Offset.Zero) androidx.compose.foundation.Image(coast, null, Modifier.fillMaxSize().bossShake(), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.Center)
                SkinBossFigure(
                    hb,
                    Modifier.fillMaxHeight().fillMaxWidth(0.52f)
                        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val f = 20.dp.toPx()
                            drawRect(Brush.horizontalGradient(0f to Color.Black, 1f to Color.Transparent, startX = size.width - f, endX = size.width), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                        },
                    FigureCrop.BUST,
                ) { Cover(hb.boss.item, Modifier.fillMaxSize(), emojiSize = 32) }
            }
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to Color.Transparent, 0.40f to Color.Transparent, 0.58f to C.Bg.copy(alpha = 0.70f), 1f to C.Bg.copy(alpha = 0.85f))))
        }
        Row(Modifier.matchParentSize(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.fillMaxWidth(0.50f))
            Column(Modifier.weight(1f).padding(end = 14.dp, top = 8.dp, bottom = 8.dp)) {
                fightFor(hb, focusId)?.let { Text(it, color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Text(name, color = Color.White, style = (ramp?.section ?: com.hobbies.tracker.ui.theme.W1.heading).copy(fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                HpCount(hb, color = C.Text, style = (ramp?.hp ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontFeatureSettings = "tnum"))
                Spacer(Modifier.height(8.dp))
                HpBar(hb, Modifier.fillMaxWidth().height(12.dp), outlined = true)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------ Orbit

/**
 * Orbit Constellation (D840, owner 2026-12-22, replaces the C3+ astrolabe): no dial, no circular mask, no heavy frames. The
 * stage is open night sky edge to edge (stars, a soft sapphire haze, a few fine constellations, near-black at the status
 * bar and the bottom) with the boss large and waist-up in the middle. Two or three thin icy orbital paths run behind it
 * and one sweeps across its waist in front (never over the face). The moments are five round nodes in fixed places
 * (from the top, clockwise, your order) with thin icy rims; only the picked one gets the amber rim and glow. The list of
 * moments stays one accessibility action away. The boss's name and its numeric HP below are unchanged.
 */
@Composable
private fun OrbitStage(a: StageArgs, width: Dp, height: Dp, onList: () -> Unit) {
    val ramp = SkinType.current
    val orange = C.Selection
    val nameBlock = if (a.big) 120.dp else 80.dp
    val ringArea = (height - nameBlock).coerceAtLeast(220.dp)
    val sx = width / SkinPlusRules.C_W
    val sy = ringArea / SkinPlusRules.C_H
    val s = if (sx < sy) sx else sy
    Column(Modifier.fillMaxWidth().background(C.Bg)) {
        Box(
            Modifier.fillMaxWidth().height(ringArea).clipToBounds().semantics {
                customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction("Show the moments as a list") { onList(); true })
            },
        ) {
            val sec = rememberMythicSeconds()
            // D850 Mythic: the nebula translates slowly (13.1 s, never a zoom); an overscan keeps its edges off screen.
            Box(Modifier.matchParentSize().clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
                SkinScenes.Smoke(Modifier.fillMaxHeight().requiredWidth(width + 40.dp).graphicsLayer {
                    translationX = kotlin.math.sin(sec.value * 2f * Math.PI.toFloat() / 13.1f) * 18.dp.toPx()
                    translationY = kotlin.math.cos(sec.value * 2f * Math.PI.toFloat() / 13.1f) * 4.dp.toPx()
                })
            }
            Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) { constellationSky(a.statusTop.toPx(), sec.value) }
            val vi2Back = vi2Moving()
            Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) { orbits(front = false, t = sec.value, glints = !vi2Back) }
            val hb = a.boss
            val fin = com.hobbies.tracker.ui.bossmotion.BossMotion.final
            if (hb == null && fin != null) BossFinal(fin, FigureCrop.WAIST, Modifier.matchParentSize().clipToBounds())
            if (hb != null) {
                // The boss, waist-up and large, placed by its painted bounds (any shape of creature); it fades into the sky.
                SkinBossFigure(hb, Modifier.matchParentSize().clipToBounds().clearAndSetSemantics { }, FigureCrop.WAIST) {
                    Cover(hb.boss.item, Modifier.align(Alignment.Center).size(s * 300f).clip(CircleShape), emojiSize = 48)
                }
            }
            val vi2 = vi2Moving()
            Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) { orbits(front = true, t = sec.value, glints = !vi2) }
            // VI.2 (D873): stars with short trails travelling the constellation arcs and the drifting nebula light (they
            // replace the older glints riding the paths); the circling node glints are drawn above the nodes below.
            val vpen = remember { Vi2Fx.Pen() }
            if (vi2) Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) {
                scale(size.width / SkinPlusRules.C_W, size.height / SkinPlusRules.C_H, Offset.Zero) { with(Vi2Fx) { orbitArcs(vpen, loop(sec.value)) } }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.16f).background(Brush.verticalGradient(listOf(Color.Transparent, C.Bg))).clearAndSetSemantics { })
            // Tapping the boss (the middle of the stage, under the nodes) opens it.
            if (hb != null) Box(
                Modifier.offset(x = sx * 180f, y = sy * 200f).size(sx * 350f, sy * 520f)
                    .clickable(onClickLabel = "Open the boss", role = Role.Button) { a.openBoss(hb) }.clearAndSetSemantics { },
            )
            val n = a.places.size.coerceAtLeast(1)
            a.places.forEachIndexed { i, m ->
                val (rx, ry) = SkinPlusRules.constellationNode(i, n)
                val it = a.active(m)
                val sel = m == a.focus
                val d = s * (if (sel) SkinPlusRules.C_NODE_SEL else SkinPlusRules.C_NODE)
                val labelAbove = ry < 500f
                Box(Modifier.offset(x = sx * rx - d / 2, y = sy * ry - d / 2).size(d).zIndex(if (sel) 2f else 1f).momentTab(m, it, sel, a.select)) {
                    Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) {
                        val r = size.minDimension / 2
                        // The picked node's soft amber halo, reaching ~7 dp past its rim.
                        if (sel) { val h = r + 7.dp.toPx(); drawCircle(Brush.radialGradient(0f to orange.copy(alpha = 0.55f), (r / h) to orange.copy(alpha = 0.45f), 1f to Color.Transparent, center = center, radius = h), h) }
                        drawCircle(Color(0xFF070B14), r)
                    }
                    val vi = if (Vi2.on && Vi2.pack) Vi2Fx.index(m) else -1
                    val artD = if (vi >= 0) s * Vi2Place.orbitD(vi).toFloat() else d * 0.90f
                    if (!Vi2Tile(m, Skin.ORBIT, sec, Modifier.align(Alignment.Center).size(artD).clip(CircleShape))) MomentPicture(m, it, Modifier.align(Alignment.Center).size(d * 0.90f).clip(CircleShape))
                    Canvas(Modifier.matchParentSize().clearAndSetSemantics { }) {
                        val r = size.minDimension / 2
                        if (sel) {
                            drawCircle(orange, r - 2.2.dp.toPx(), style = Stroke(3.dp.toPx()))
                            drawCircle(Color(0xFFFFC97A), r - 4.dp.toPx(), style = Stroke(1.4.dp.toPx())) // bright amber inner edge
                        } else {
                            drawCircle(ICE.copy(alpha = 0.30f), r - 1.dp.toPx(), style = Stroke(3.dp.toPx()))
                            drawCircle(ICE, r - 1.5.dp.toPx(), style = Stroke(1.4.dp.toPx()))
                            drawCircle(Color(0x8CBFE6FF), r - 4.dp.toPx(), style = Stroke(0.8.dp.toPx()))
                        }
                    }
                    // The label: above the top and side nodes, below the lower ones; dark and readable, amber when picked.
                    // Big test part 2 (D864): the label may be wider than its node (a small phone cut "Car" to "Ca").
                    Row(
                        Modifier.align(if (labelAbove) Alignment.TopCenter else Alignment.BottomCenter).offset(y = if (labelAbove) -(s * 26f) else s * 26f)
                            .wrapContentWidth(unbounded = true)
                            .clip(RoundedCornerShape(50)).background(if (sel) Color(0xF0703A10) else Color(0xEB070B14))
                            .border(if (sel) 1.5.dp else 1.dp, if (sel) orange else ICE.copy(alpha = 0.75f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(SkinHomeRules.short(m), color = if (sel) Color(0xFFFFE2B8) else Color.White, style = (ramp?.tab ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontSize = capSp(15.sp), fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false)
                    }
                }
            }
            if (vi2) Canvas(Modifier.matchParentSize().zIndex(2.5f).clearAndSetSemantics { }) {
                // VI.2: a glint circling each stationary node, amber on the picked one (node centres as laid out above;
                // drawn above the node discs, which sit on zIndex 1 and 2).
                val n = a.places.size.coerceAtLeast(1)
                val ux = size.width / SkinPlusRules.C_W; val uy = size.height / SkinPlusRules.C_H; val u = minOf(ux, uy)
                a.places.forEachIndexed { i, m ->
                    val (rx, ry) = SkinPlusRules.constellationNode(i, n)
                    val vi = Vi2Fx.index(m)
                    val r = if (vi >= 0) Vi2Place.orbitD(vi) / 2 else 65.0
                    translate(ux * rx, uy * ry) { scale(u, u, Offset.Zero) { with(Vi2Fx) { orbitRing(vpen, loop(sec.value), rx.toDouble(), ry.toDouble(), r, m == a.focus) } } }
                }
            }
        }
        val hb = a.boss
        if (hb != null) Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).clickable(onClickLabel = "Open the boss", role = Role.Button) { a.openBoss(hb) }
                .then(ownBossName(hb.boss).let { own -> Modifier.semantics(mergeDescendants = true) { contentDescription = homeBossSpoken(hb, hb.boss.item.id == a.focusId, own) } }),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            fightFor(hb, a.focusId)?.let { Text(it, color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(homeBossName(hb, ownBossName(hb.boss)), color = C.Text, style = (ramp?.screen ?: com.hobbies.tracker.ui.theme.W1.page), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            // The wide recessed bar with the numbers on an opaque plate in its middle (AA over any fill).
            Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
                HpBar(hb, Modifier.fillMaxSize(), outlined = true)
                HpCount(
                    hb, color = C.Text, style = (ramp?.hp ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(C.Bg.copy(alpha = 0.82f)).padding(horizontal = 10.dp, vertical = 0.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** Orbit Constellation's icy line colour and its sapphire bloom. */
private val ICE = Color(0xFFA9DDF5)
private val BLOOM = Color(0xFF4F8DFF)

/** The sky over the star plate: soft sapphire haze, a few fine constellations, near-black under the status bar. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.constellationSky(statusTop: Float, t: Float = 0f) {
    val sx = size.width / SkinPlusRules.C_W; val sy = size.height / SkinPlusRules.C_H
    // Sapphire haze, brightest behind the shoulders (1354 polish: ~20 % brighter).
    drawRect(Brush.radialGradient(listOf(Color(0x4D2C64D8), Color.Transparent), center = androidx.compose.ui.geometry.Offset(sx * 210f, sy * 330f), radius = size.width * 0.62f))
    drawRect(Brush.radialGradient(listOf(Color(0x5C3A78F0), Color(0x1F2A5CD0), Color.Transparent), center = androidx.compose.ui.geometry.Offset(sx * 360f, sy * 390f), radius = size.width * 0.58f))
    drawRect(Brush.radialGradient(listOf(Color(0x3D2050C0), Color.Transparent), center = androidx.compose.ui.geometry.Offset(sx * 540f, sy * 560f), radius = size.width * 0.55f))
    CONSTELLATIONS.forEachIndexed { li, line ->
        // D850 Mythic: three constellation groups drift on their own loops (7.8 / 8.52 / 9.24 s); stars twinkle.
        val period = CONSTELLATION_PERIODS[CONSTELLATION_GROUP[li]]
        val ph = t * 2f * Math.PI.toFloat() / period
        val d = androidx.compose.ui.geometry.Offset(kotlin.math.sin(ph) * 7.dp.toPx(), kotlin.math.cos(ph) * 4.dp.toPx())
        val pts = line.map { (x, y) -> androidx.compose.ui.geometry.Offset(sx * x, sy * y) + d }
        pts.zipWithNext().forEach { (p, q) -> drawLine(Color(0x66BFDDFF), p, q, strokeWidth = 0.8.dp.toPx()) }
        pts.forEachIndexed { k, p ->
            val tw = if (t == 0f) 1f else 0.55f + 0.45f * (0.5f + 0.5f * kotlin.math.sin(t * 2.3f + k * 1.7f + li))
            // Varied brightness: every third star is a small four-point glint.
            if (k % 3 == 1) glint(p, 6.dp.toPx(), 0.85f * tw)
            else {
                drawCircle(Brush.radialGradient(listOf(Color(0x80DDEEFF), Color.Transparent), center = p, radius = 4.dp.toPx()), 4.dp.toPx(), p, alpha = tw)
                drawCircle(Color.White.copy(alpha = (if (k % 2 == 0) 0.95f else 0.65f) * tw), 1.1.dp.toPx(), p)
            }
        }
    }
    drawRect(Brush.verticalGradient(0f to Color(0xF2040710), 1f to Color.Transparent, startY = 0f, endY = statusTop + 36.dp.toPx()))
}

/** D850: which drift loop each constellation line follows (lines 0 and 1 are one figure), and the loops in seconds. */
private val CONSTELLATION_GROUP = intArrayOf(0, 0, 1, 2)
private val CONSTELLATION_PERIODS = floatArrayOf(7.8f, 8.52f, 9.24f)

/** Fixed constellation figures (reference units), kept to the sky's edges where the boss and nodes are not. */
private val CONSTELLATIONS = listOf(
    listOf(44f to 188f, 74f to 157f, 98f to 161f, 128f to 145f, 162f to 134f, 205f to 150f),
    listOf(98f to 161f, 106f to 242f),
    listOf(612f to 128f, 650f to 152f, 676f to 132f),
    listOf(560f to 742f, 596f to 708f, 634f to 716f, 668f to 690f, 694f to 724f),
)

/** The orbital paths, cached per size: the far halves behind the boss, the near half of the first in front of it. */
/** Seconds a glint takes to ride once along an Orbit path. */
internal const val GLINT_LAP_S = 16f

private val ORBIT_PTS = SkinPlusRules.C_ORBITS.associateWith { o -> listOf(SkinPlusRules.orbitPoints(o, false), SkinPlusRules.orbitPoints(o, true)) }

/** A four-point star glint: two thin tapered rays and a soft core. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.glint(c: androidx.compose.ui.geometry.Offset, arm: Float, alpha: Float) {
    val w = Color.White.copy(alpha = alpha)
    drawLine(Brush.horizontalGradient(listOf(Color.Transparent, w, Color.Transparent), startX = c.x - arm, endX = c.x + arm), androidx.compose.ui.geometry.Offset(c.x - arm, c.y), androidx.compose.ui.geometry.Offset(c.x + arm, c.y), strokeWidth = 1.dp.toPx())
    drawLine(Brush.verticalGradient(listOf(Color.Transparent, w, Color.Transparent), startY = c.y - arm, endY = c.y + arm), androidx.compose.ui.geometry.Offset(c.x, c.y - arm), androidx.compose.ui.geometry.Offset(c.x, c.y + arm), strokeWidth = 1.dp.toPx())
    drawCircle(Brush.radialGradient(listOf(Color(0xB3CFE6FF), Color.Transparent), center = c, radius = arm * 0.6f), arm * 0.6f, c)
    drawCircle(Color.White.copy(alpha = alpha), 1.2.dp.toPx(), c)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.orbits(front: Boolean, t: Float = 0f, glints: Boolean = true) {
    val sx = size.width / SkinPlusRules.C_W; val sy = size.height / SkinPlusRules.C_H
    SkinPlusRules.C_ORBITS.forEach { o ->
        val halves = if (front) listOf(true).filter { o.front } else listOfNotNull(false, if (o.front) null else true)
        halves.forEach { near ->
            val pts = ORBIT_PTS.getValue(o)[if (near) 1 else 0]
            val path = androidx.compose.ui.graphics.Path().apply {
                pts.forEachIndexed { k, (x, y) -> if (k == 0) moveTo(sx * x, sy * y) else lineTo(sx * x, sy * y) }
            }
            // Soft sapphire bloom (~4 dp) round an icy white core (~1 dp); the far paths are fainter than the sweep in front.
            // D850 Mythic: a continuous soft glow breathing along the paths.
            val k = (if (near && o.front) 1f else 0.6f) * (if (t == 0f) 1f else 0.86f + 0.14f * kotlin.math.sin(t * 2f * Math.PI.toFloat() / 4.6f))
            val round = androidx.compose.ui.graphics.StrokeCap.Round
            drawPath(path, BLOOM.copy(alpha = 0.16f * k), style = Stroke(10.dp.toPx(), cap = round))
            drawPath(path, BLOOM.copy(alpha = 0.34f * k), style = Stroke(5.dp.toPx(), cap = round))
            drawPath(path, ICE.copy(alpha = 0.55f * k), style = Stroke(2.2.dp.toPx(), cap = round))
            drawPath(path, Color(0xFFF2F9FF).copy(alpha = 0.95f * k), style = Stroke(1.dp.toPx(), cap = round))
            // A few glints riding the path, of varied size.
            if (glints) listOf(0.22f to 7f, 0.58f to 10f, 0.84f to 6f).forEach { (f0, arm) ->
                // The glints ride along the path (the nodes and touch places never move). Owner 2026-12-23 (1366): they
                // jumped from point to point and crawled (40 s a lap); now they glide between the points, 16 s a lap.
                val (x, y) = SkinPlusRules.along(pts, (f0 + t / GLINT_LAP_S) % 1f)
                glint(androidx.compose.ui.geometry.Offset(sx * x, sy * y), arm.dp.toPx(), 0.9f * k)
            }
        }
    }
}

/** Orbit's list switch (and the list alternative in every skin): the moments in your order, one tap each. */
@Composable
private fun MomentListSheet(places: List<Moment>, focus: Moment?, active: (Moment) -> Item?, onPick: (Moment) -> Unit, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Column(Modifier.clip(RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.dialog)).background(C.Sheet).padding(vertical = 12.dp)) {
            Text("Choose a moment", color = C.Text, style = com.hobbies.tracker.ui.theme.W1.heading, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() })
            places.forEach { m ->
                val it = active(m)
                val sel = m == focus
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).momentTab(m, it, sel, onPick).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MomentPicture(m, it, Modifier.size(40.dp).clip(CircleShape).border(if (sel) 3.dp else 1.dp, if (sel) C.Selection else C.Line, CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.label, color = C.Text, style = com.hobbies.tracker.ui.theme.W1.rowTitle)
                        Text(it?.title ?: "Nothing picked yet", color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (sel) Text("Shown", color = C.Selection, style = com.hobbies.tracker.ui.theme.W1.meta)
                }
            }
        }
    }
}

// ----------------------------------------------------------------------------------------------------------- shared

/**
 * Plus (D828): the focus title as the shared panoramic media card (title, live progress and one more line: tonight,
 * golden day, a running session, the finish estimate or the next step), the moment's app as the card's icon. With no
 * current title the card says so with Add. +1 and the timer show under it only while the dock doesn't carry them.
 */
@Composable
private fun SkinFocus(
    skin: Skin, m: Moment, item: Item?, settings: Settings, state: AppState,
    onOpenItem: (Long) -> Unit, onAdd: (Moment) -> Unit, cardH: Dp,
    tonight: Int?, golden: Boolean, finish: String?,
) {
    val ramp = SkinType.current
    if (item == null) {
        SkinMediaCard(skin, m, null, cardH, null, null, null, null, null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.label, color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta)
                    Text("Nothing picked yet", color = Color.White, style = (ramp?.section ?: com.hobbies.tracker.ui.theme.W1.heading))
                }
                SkinButton("Add", Icons.Filled.Add, "Add a title to ${m.label}") { onAdd(m) }
            }
        }
        return
    }
    val v = ProgressView.of(item)
    val running = settings.timerItemId == item.id
    // D972: "Done by 22:54" for the next episode (moves on with the clock).
    val clock = rememberMinuteClock()
    val info = CardInfo(
        doneBy = com.hobbies.tracker.data.DoneBy.clock(item, clock),
        tonight = tonight,
        episodesGoal = settings.bedtimeEpisodes,
        timerRunning = running,
        dockSession = running && state.dockTimerId == item.id,
        dockPlus = running && state.dockTimerId == item.id && state.dockTimerPlus,
        dockRest = state.dockRestId == item.id,
        onTitleSeen = { r -> if (state.focusTitleReadable != r) state.focusTitleReadable = r },
    )
    val extra = tonightText(info)?.let(::homeTonight)
        ?: (if (state.homeFocusItemId == item.id && settings.timerItemId == item.id) "Session running · Save is in the bar below" else null)
        ?: (if (golden) "✨ Golden day: double surprises" else null)
        ?: (if (tonight == null) (com.hobbies.tracker.data.DoneBy.line(item, clock) ?: finish) else null)
        ?: v.next?.takeIf { focusLine(v) == null }?.let(::homeNext)
    val app = m.externalAppName()
    Box(Modifier.titleWatch(info)) {
        SkinMediaCard(
            skin, m, item, cardH, homeMain(v.main), extra,
            onOpen = app?.let { { state.openExternal(m, settings, item) } }, openSpoken = app?.let { "Open in $it" },
            onOpenItem = { onOpenItem(item.id) },
        )
    }
    // +1 and the timer, only while the dock doesn't carry them (cramped or small bar, bar off or hidden, keyboard open,
    // another title's session): the current look's rule, so the focus title never loses its actions.
    val showPlus = !info.dockPlus && !info.dockRest
    val showTimer = !(info.timerRunning && info.dockSession) && !(info.dockRest && com.hobbies.tracker.data.StartFirst.dockHasTimer(item.moment))
    if (showPlus || showTimer) {
        val actions = homeActions(state, settings)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (showPlus) Plus(item, actions, short = false)
            Spacer(Modifier.weight(1f))
            if (showTimer) TimerButton(item, info, actions)
        }
    }
}

/** A small outlined skin button (Open, Add): 48 dp target, its spoken name says exactly what it does. */
@Composable
private fun SkinButton(label: String?, icon: androidx.compose.ui.graphics.vector.ImageVector, spoken: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.button)
    Row(
        Modifier.padding(start = 8.dp).heightIn(min = 48.dp).widthIn(min = 48.dp).clip(shape).border(1.5.dp, C.Outline, shape)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .clickable(onClickLabel = spoken, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = C.Text, modifier = Modifier.size(18.dp))
        if (label != null) {
            Spacer(Modifier.width(6.dp))
            Text(label, color = C.Text, style = com.hobbies.tracker.ui.theme.W1.action)
        }
    }
}


/** D850 (Archipelago): light glinting on the water, drifting slowly; small soft sparks, never a sweep over the islands. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.seaShimmer(t: Float) {
    if (t == 0f) return
    val w = size.width; val h = size.height
    for (i in 0 until 46) {
        val bx = ((i * 0.6180339f) % 1f) * w
        val by = (((i * 0.381966f) % 1f) * 0.85f + 0.12f) * h
        val ph = t * (0.8f + (i % 5) * 0.17f) + i
        val a = (kotlin.math.sin(ph) * 0.5f + 0.5f).let { it * it }
        val x = bx + kotlin.math.sin(t * 0.25f + i) * 6.dp.toPx()
        drawLine(Color(0xFFFFF2C8).copy(alpha = 0.35f * a), androidx.compose.ui.geometry.Offset(x - 4.dp.toPx(), by), androidx.compose.ui.geometry.Offset(x + 4.dp.toPx(), by), strokeWidth = 1.2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

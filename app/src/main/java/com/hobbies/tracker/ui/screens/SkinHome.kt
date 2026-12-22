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
import androidx.compose.material.icons.filled.GridView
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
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
    val today: @Composable () -> Unit = { SkinToday(snap, settings, todayOpen, { todayOpen = !todayOpen }) { state.showWhatNow = true } }
    val focusBlock: @Composable () -> Unit = {
        // First use (no current title anywhere yet) gets the current look's one plain line; no flag is saved.
        if (snap != null && items.none { it.status == Status.ACTIVE }) Text("Each moment has a pick and a queue.", color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.secondary)
        if (focus != null) SkinFocus(
            skin, focus, focusItem, items, settings, state, onOpenItem, onAdd, onQueue,
            tonight = if (focus == Moment.BEDTIME && WindDown.isNight()) snap?.bedtimeEpisodesTonight else null,
            golden = focus == golden && focusItem != null,
            finish = focusItem?.let { a -> snap?.logs?.let { l -> com.hobbies.tracker.data.LengthText.home(a, l, System.currentTimeMillis()) } },
        )
    }

    // D825: the first view always ends with the focus title, its progress and Up next fully above the dock: the lower block
    // is measured and the stage takes the rest of the screen (within the skin's share), on every phone and text size.
    var lowerPx by remember(skin) { mutableStateOf(0) }
    val dens = LocalDensity.current
    val measured = Modifier.onSizeChanged { if (it.height != lowerPx) lowerPx = it.height }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val view = maxHeight - padding.calculateBottomPadding() - 10.dp
    val lowerEst = when (skin) { Skin.ARENA -> 190.dp; Skin.ARCHIPELAGO -> 300.dp; else -> 160.dp }
    val lower = if (lowerPx > 0) with(dens) { lowerPx.toDp() } else lowerEst
    // The original mockups' shares of the whole screen (owner 2026-12-22: art first): Arena stage ~61 %, Archipelago map
    // ~49 %, Orbit ring + name + HP ~63 %; less only when the lower block needs it (long titles, big text).
    val share = when (skin) { Skin.ARENA -> 0.61f; Skin.ARCHIPELAGO -> 0.49f; else -> 0.64f }
    val stageH = SkinHomeRules.fitStage(view.value, lower.value, minH = if (skin == Skin.ORBIT) 330f else 280f, maxH = maxHeight.value * share).dp
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        when (skin) {
            Skin.ARENA -> {
                // M: the stage takes what the lower block (Today, title, Up next) leaves above the dock (about 58 %).
                item(key = "stage") { ArenaStage(stage, stageH) }
                item(key = "focus") {
                    Column(measured.padding(horizontal = side).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { today(); focusBlock() }
                }
            }
            Skin.ARCHIPELAGO -> {
                // O: the map takes what the panel's first part (title, Up next, the boss portrait with name and HP) leaves;
                // the emerald panel overlaps its foot; Today and What now follow under the boss.
                item(key = "stage") { ArchipelagoStage(stage, stageH + 18.dp) }
                item(key = "focus") {
                    val panel = RoundedCornerShape(28.dp)
                    Column(
                        Modifier.offset(y = (-18).dp).padding(horizontal = 6.dp)
                            .drawBehind { drawRoundRect(Color.Black.copy(alpha = 0.35f), topLeft = Offset(0f, -6f), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(28.dp.toPx())) }
                            .clip(panel)
                            .background(Brush.verticalGradient(listOf(C.Surface2, C.Surface, C.Bg)))
                            .border(1.dp, Brush.verticalGradient(listOf(C.Selection.copy(alpha = 0.75f), C.Selection.copy(alpha = 0.18f))), panel)
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(measured.padding(bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            focusBlock()
                            hb?.let { ArchipelagoBossCard(it, focusId) { bossOpen = it } }
                        }
                        today()
                    }
                }
            }
            else -> {
                item(key = "stage") { OrbitStage(stage, conf.screenWidthDp.dp, stageH) { listOpen = true } }
                item(key = "focus") {
                    // L: the title, its progress and Up next right under the boss's HP (visible before logging); Today below.
                    Column(Modifier.padding(horizontal = side).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Column(measured, verticalArrangement = Arrangement.spacedBy(4.dp)) { focusBlock() }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, C.Selection.copy(alpha = 0.7f), Color.Transparent))))
                        today()
                    }
                }
            }
        }
        // The optional cards keep their order and conditions (ritual, welcome back, next reward, habits, village).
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
    SkinArt.remember("moment_" + SkinHomeRules.asset(m))?.let { img ->
        androidx.compose.foundation.Image(img, null, modifier.clearAndSetSemantics { }, contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        return
    }
    Cover(item, modifier, emojiSize = 26, fallback = {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(C.Surface2, C.Bg))), contentAlignment = Alignment.Center) {
            Text(m.emoji, fontSize = 24.sp)
        }
    })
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
    Box(Modifier.fillMaxWidth().height(height).clipToBounds()) {
        SkinScenes.ArenaHall()
        val hb = a.boss
        val rail = 104.dp
        // The figure: feet on the floor line, standing left of the rail (full-body cut-out, never a box; placed by its
        // painted bounds, D825), clear of the status bar and the name block.
        if (hb != null) {
            SkinBossFigure(
                hb,
                // The figure may stand partly behind the rail (as in the mockup); it is centred left of the rail's middle.
                Modifier.padding(start = 0.dp, end = rail * 0.45f, top = a.statusTop + 4.dp, bottom = 66.dp).fillMaxSize()
                    // A painted figure is silent (the name below speaks); the honest stand-in says "No boss picture yet".
                    .clickable(onClickLabel = "Open the boss", role = Role.Button) { a.openBoss(hb) },
                FigureCrop.FULL,
            ) { CoverStandIn(hb, Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp).fillMaxWidth(0.5f)) }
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
                    Text(homeBossHp(hb.boss), color = C.Text, style = (ramp?.hp ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontFeatureSettings = "tnum"), maxLines = 1)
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
                    val shape = RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.inner)
                    Box(
                        Modifier.size(width = tile * 1.1f, height = tile)
                            .drawBehind {
                                if (sel) for ((grow, al) in listOf(18f to 0.16f, 10f to 0.28f)) drawRoundRect(
                                    C.Selection.copy(alpha = al), topLeft = Offset(-grow, -grow),
                                    size = androidx.compose.ui.geometry.Size(size.width + grow * 2, size.height + grow * 2),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(30f + grow),
                                )
                            }
                            .clip(shape).border(if (sel) 4.dp else 1.dp, if (sel) C.Selection else C.Outline.copy(alpha = 0.6f), shape),
                    ) { MomentPicture(m, it, Modifier.fillMaxSize()) }
                    Text(SkinHomeRules.short(m), color = C.Text, style = (ramp?.label ?: com.hobbies.tracker.ui.theme.W1.meta), maxLines = 1)
                }
            }
        }
    }
}

/** The honest stand-in when a boss has no picture at all (A6): the title's cover in the skin's frame. */
@Composable
private fun CoverStandIn(hb: HomeBoss, modifier: Modifier) {
    val shape = RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.card)
    Box(modifier.aspectRatio(0.7f).clip(shape).border(2.dp, C.Outline, shape).background(C.Surface2)) {
        Cover(hb.boss.item, Modifier.fillMaxSize(), emojiSize = 40)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to C.Bg.copy(alpha = 0.85f))))
        Text("No boss picture yet", color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp))
    }
}

/** The boss's HP bar in the skin's HP colour on its track: exactly the HP numbers shown beside it, never a % of the title. */
@Composable
private fun HpBar(hb: HomeBoss, modifier: Modifier, outlined: Boolean) {
    val f = (hb.boss.hp / hb.boss.maxHp.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val hp = C.Hp; val track = C.Track; val edge = C.Outline
    Canvas(modifier.clearAndSetSemantics { }) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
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
    Box(Modifier.fillMaxWidth().height(height).clipToBounds()) {
        SkinScenes.Sea()
        val places = a.places.take(ISLES.size)
        // Painted island cut-outs (D830 pilot) where they exist; the code-drawn island and the title's cover otherwise.
        val isles = places.associateWith { SkinArt.remember("island_" + SkinHomeRules.asset(it)) }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val mapW = maxWidth; val mapH = maxHeight
            val boxOf = { i: Int -> (mapW * ISLES[i].third).coerceAtMost(mapH * ISLES[i].third * 1.0f).coerceAtLeast(56.dp) }
            // The water layer: routes, shadows, foam and the picked island's harbour light (all decorative).
            Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
                val pts = places.indices.map { i -> Offset(size.width * ISLES[i].first, size.height * ISLES[i].second) }
                places.indices.drop(1).forEach { i -> route(pts[0], pts[i], gold, bright = places[i] == a.focus || places[0] == a.focus) }
                places.forEachIndexed { i, m ->
                    val bw = boxOf(i).toPx()
                    val c = pts[i]
                    if (m == a.focus) {
                        // The picked harbour: warm light on the water and the mockup's golden outline around the island.
                        drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = 0.45f), Color.Transparent), center = c, radius = bw * 0.8f), bw * 0.8f, c)
                        val ring = androidx.compose.ui.geometry.Size(bw * 1.04f, bw * 0.34f)
                        val tl = Offset(c.x - ring.width / 2, c.y - ring.height * 0.45f)
                        drawOval(gold.copy(alpha = 0.30f), tl, ring, style = Stroke(9.dp.toPx()))
                        drawOval(gold, tl, ring, style = Stroke(2.5.dp.toPx()))
                    }
                    // Contact shadow on the water and the foam line where the cliffs meet the sea.
                    drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.40f), Color.Transparent), center = c, radius = bw * 0.46f),
                        Offset(c.x - bw * 0.46f, c.y - bw * 0.07f), androidx.compose.ui.geometry.Size(bw * 0.92f, bw * 0.24f))
                    // Soft foam where the cliffs meet the water.
                    drawOval(Color.White.copy(alpha = 0.16f), Offset(c.x - bw * 0.34f, c.y - bw * 0.05f), androidx.compose.ui.geometry.Size(bw * 0.68f, bw * 0.13f), style = Stroke(3.dp.toPx()))
                    if (isles[m] == null) island(c, size.width * ISLES[i].third * 0.45f, i + 3)
                }
            }
            for (labels in listOf(false, true)) places.forEachIndexed { i, m ->
                val (fx, fy, _) = ISLES[i]
                val it = a.active(m)
                val sel = m == a.focus
                val bw = boxOf(i)
                val painted = isles[m]
                val top = mapH * fy - (if (painted != null) bw * WATERLINE else bw * 0.6f)
                if (!labels) Box(
                    // The island: the moment's tap target (its whole picture, 56 dp+), one tab node with its selected state.
                    Modifier.offset(x = mapW * fx - bw / 2, y = top).size(bw).zIndex(if (sel) 1f else 0f).momentTab(m, it, sel, a.select),
                    contentAlignment = Alignment.Center,
                ) {
                    if (painted != null) {
                        val haze = Color(0xFF9FC9C4).copy(alpha = ((0.62f - fy).coerceAtLeast(0f) * 0.55f))
                        val sea = Color(0xFF0E4F55)
                        androidx.compose.foundation.Image(
                            painted, null,
                            Modifier.fillMaxSize().clearAndSetSemantics { }
                                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                                .drawWithContent {
                                    drawContent()
                                    // Far islands take the air's colour; every island's cliff foot dissolves into the real sea
                                    // below it (a soft curved fade, deeper at the centre: no straight cut, no sticker edge).
                                    if (haze.alpha > 0f) drawRect(haze, blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop)
                                    val wl = size.height * WATERLINE
                                    drawRect(sea.copy(alpha = 0.35f), topLeft = Offset(0f, wl), blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop)
                                    drawRect(
                                        Brush.radialGradient(
                                            0f to Color.Black, 0.55f to Color.Black, 1f to Color.Transparent,
                                            center = Offset(size.width / 2, wl - size.height * 0.30f), radius = size.height * 0.52f,
                                        ),
                                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                                    )
                                },
                        )
                    } else {
                        // The landmark standing on the island: the title's cover (stand-in for the painted island scene).
                        val cardW = bw * 0.42f
                        MomentPicture(m, it, Modifier.size(width = cardW, height = cardW * 1.3f).clip(RoundedCornerShape(6.dp)).border(1.dp, Color(0x66FFF3D0), RoundedCornerShape(6.dp)))
                    }
                } else {
                    // The label on the water below its island, above all islands; same size picked or not (only gold + glow).
                    val pill = RoundedCornerShape(50)
                    Box(
                        Modifier.offset(x = mapW * fx - bw / 2, y = mapH * fy + bw * 0.06f).width(bw).zIndex(if (sel) 3f else 2f).clearAndSetSemantics { },
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Text(
                            SkinHomeRules.short(m), color = if (sel) Color(0xFFFFF3D0) else C.Text,
                            style = (SkinType.current?.label ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontSize = 15.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.SemiBold),
                            maxLines = 1, softWrap = false,
                            modifier = Modifier.wrapContentWidth(unbounded = true)
                                .drawBehind { if (sel) drawRoundRect(gold.copy(alpha = 0.35f), topLeft = Offset(-6f, -6f), size = androidx.compose.ui.geometry.Size(size.width + 12f, size.height + 12f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height)) }
                                .clip(pill).background(if (sel) Color(0xF2123A2E) else Color(0xE6061A1B))
                                .border(2.dp, if (sel) gold else gold.copy(alpha = 0.45f), pill)
                                .padding(horizontal = 12.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

/** O: the boss in the emerald panel: portrait (head and shoulders) left, name, real HP and the gold bar right. */
@Composable
private fun ArchipelagoBossCard(hb: HomeBoss, focusId: Long, onOpen: (HomeBoss) -> Unit) {
    val shape = RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.card)
    val ramp = SkinType.current
    Row(
        Modifier.fillMaxWidth().height(132.dp).clip(shape).background(Brush.verticalGradient(listOf(C.Bg.copy(alpha = 0.25f), C.Bg.copy(alpha = 0.55f)))).border(1.dp, C.Selection.copy(alpha = 0.45f), shape)
            .clickable(onClickLabel = "Open the boss", role = Role.Button) { onOpen(hb) }
            .then(ownBossName(hb.boss).let { own -> Modifier.semantics(mergeDescendants = true) { contentDescription = homeBossSpoken(hb, hb.boss.item.id == focusId, own) } }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkinBossFigure(hb, Modifier.weight(0.46f).fillMaxHeight(), FigureCrop.BUST) {
            Cover(hb.boss.item, Modifier.fillMaxSize(), emojiSize = 32)
        }
        Column(Modifier.weight(0.54f).padding(horizontal = 12.dp), horizontalAlignment = Alignment.End) {
            fightFor(hb, focusId)?.let { Text(it, color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(homeBossName(hb, ownBossName(hb.boss)), color = C.Text, style = (ramp?.section ?: com.hobbies.tracker.ui.theme.W1.heading), textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(homeBossHp(hb.boss), color = C.Text, style = (ramp?.hp ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontFeatureSettings = "tnum"), maxLines = 1)
            Spacer(Modifier.height(8.dp))
            HpBar(hb, Modifier.fillMaxWidth().height(12.dp), outlined = true)
        }
    }
}

// ------------------------------------------------------------------------------------------------------------ Orbit

/**
 * L (Orbit): "Choose a moment" with the one-tap list switch (grid icon), the ring with the boss's head and shoulders in
 * its centre, the moments as medallions around it in fixed places (start at the top, clockwise, your order) with short
 * nameplates on a dark backing; the picked one gets the orange outline and a marker. The boss's name and its numeric HP
 * inside the wide recessed bar below.
 */
@Composable
private fun OrbitStage(a: StageArgs, width: Dp, height: Dp, onList: () -> Unit) {
    val ramp = SkinType.current
    val orange = C.Selection
    Column(Modifier.fillMaxWidth().background(C.Bg)) {
        Box(Modifier.fillMaxWidth()) {
            SkinScenes.Smoke(Modifier.matchParentSize())
            Column {
                Row(
                    Modifier.padding(start = 12.dp, top = a.statusTop, end = 16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                            .clickable(onClickLabel = "Show the moments as a list", role = Role.Button, onClick = onList),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.GridView, "Moments as a list", tint = C.Text, modifier = Modifier.size(28.dp)) }
                    Spacer(Modifier.width(8.dp))
                    Text("Choose a moment", color = C.Text, style = (ramp?.section ?: com.hobbies.tracker.ui.theme.W1.heading).copy(fontSize = 24.sp), modifier = Modifier.semantics { heading() })
                }
                // D825: the ring takes the height the stage leaves after the header and the name + HP block (never wider than
                // the screen, never under 230 dp), so the title and Up next stay in the first view; it scales, never squashes.
                val nameBlock = if (a.big) 140.dp else 92.dp
                val box = (height - a.statusTop - 56.dp - nameBlock).coerceIn(230.dp, (width * 0.92f).coerceAtMost(460.dp))
                Box(Modifier.align(Alignment.CenterHorizontally).size(box)) {
                    val hb = a.boss
                    // The boss inside the dial: head and shoulders, face centred, clear space above the headband.
                    val ringArt = SkinArt.remember("orbit_ring")
                    // The painted ring (D830 pilot): its band sits at ~0.30-0.385 of the box, so the boss and medallions follow it.
                    val orbitR = if (ringArt != null) 0.345f else 0.385f
                    Box(Modifier.align(Alignment.Center).size(box * (if (ringArt != null) 0.60f else 0.70f)).clip(CircleShape)
                        .let { m -> if (hb != null) m.clickable(onClickLabel = "Open the boss", role = Role.Button) { a.openBoss(hb) }.clearAndSetSemantics { } else m.clearAndSetSemantics { } }) {
                        if (hb != null) SkinBossFigure(hb, Modifier.fillMaxSize(), FigureCrop.BUST) { Cover(hb.boss.item, Modifier.fillMaxSize(), emojiSize = 40) }
                    }
                    if (ringArt != null) androidx.compose.foundation.Image(ringArt, null, Modifier.fillMaxSize().clearAndSetSemantics { })
                    else Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) { ring(size.minDimension * 0.385f, orange, size.minDimension * 0.045f) }
                    val n = a.places.size.coerceAtLeast(1)
                    val med = box * 0.235f
                    a.places.forEachIndexed { i, m ->
                        val ang = Math.toRadians(-90.0 + i * 360.0 / n)
                        val cx = box / 2 + box * orbitR * kotlin.math.cos(ang).toFloat()
                        val cy = box / 2 + box * orbitR * kotlin.math.sin(ang).toFloat()
                        val it = a.active(m)
                        val sel = m == a.focus
                        // The nameplate sits on the ring's outer side (above the upper medallions, below the lower ones), so it
                        // never lies on the boss's face inside the ring.
                        val upper = kotlin.math.sin(ang) < -0.3
                        val plateH = 22.dp
                        Column(
                            Modifier.offset(x = cx - med / 2 - 6.dp, y = cy - med / 2 - (if (upper) plateH - 10.dp else 0.dp)).width(med + 12.dp).momentTab(m, it, sel, a.select),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val plate: @Composable (Modifier) -> Unit = { mod ->
                                Row(
                                    mod.clip(RoundedCornerShape(50)).background(Color(0xF00B0D10))
                                        .border(if (sel) 1.5.dp else 1.dp, if (sel) orange else Color(0xFF3A414B), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 1.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (sel) Box(Modifier.size(6.dp).clip(CircleShape).background(orange))
                                    if (sel) Spacer(Modifier.width(4.dp))
                                    Text(SkinHomeRules.short(m), color = C.Text, style = (ramp?.tab ?: com.hobbies.tracker.ui.theme.W1.meta), maxLines = 1)
                                }
                            }
                            if (upper) plate(Modifier.offset(y = 10.dp).zIndex(1f))
                            Box(
                                Modifier.size(med)
                                    .drawBehind { if (sel) drawCircle(orange.copy(alpha = 0.30f), size.minDimension / 2 + 10f) }
                                    .clip(CircleShape).border(if (sel) 4.dp else 3.dp, if (sel) orange else Color(0xFF3A414B), CircleShape),
                            ) { MomentPicture(m, it, Modifier.fillMaxSize()) }
                            if (!upper) plate(Modifier.offset(y = (-10).dp))
                        }
                    }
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
            Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
                HpBar(hb, Modifier.fillMaxSize(), outlined = true)
                Text(
                    homeBossHp(hb.boss), color = C.Text, style = (ramp?.hp ?: com.hobbies.tracker.ui.theme.W1.meta).copy(fontFeatureSettings = "tnum"), maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(C.Bg.copy(alpha = 0.82f)).padding(horizontal = 10.dp, vertical = 0.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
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

/** "Today  0/2 moments" (tap: today's details) with "What now?" beside it, in every skin. */
@Composable
private fun SkinToday(snap: Snapshot?, s: Settings, open: Boolean, onToggle: () -> Unit, onWhatNow: () -> Unit) {
    val ramp = SkinType.current
    // D825: one compact row everywhere: narrow screens or big text show "What now?" as its sparkle icon (48 dp, same
    // spoken name and action), so Today never takes a second line.
    val narrow = LocalConfiguration.current.screenWidthDp < 380 || LocalDensity.current.fontScale > 1.3f
    val whatNow: @Composable () -> Unit = {
        Row(
            Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .semantics(mergeDescendants = true) { contentDescription = "What now?" }
                .clickable(onClickLabel = "Pick something for now", role = Role.Button, onClick = onWhatNow).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Filled.AutoAwesome, null, tint = C.Violet, modifier = Modifier.size(if (narrow) 22.dp else 18.dp))
            if (!narrow) {
                Spacer(Modifier.width(4.dp))
                Text("What now?", color = C.Violet, style = com.hobbies.tracker.ui.theme.W1.action, maxLines = 1, softWrap = false)
            }
        }
    }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Today", color = C.Text, style = (ramp?.section ?: com.hobbies.tracker.ui.theme.W1.heading), maxLines = 1, modifier = Modifier.padding(end = 8.dp).semantics { heading() })
            TodayFraction(snap?.momentsToday ?: 0, s.dailyGoal, open, onClick = onToggle)
            Spacer(Modifier.weight(1f)); whatNow()
        }
        if (open) TodayDetails(snap)
        ScrollLine(snap, rememberScrollMinutes(snap, s))
    }
}

/**
 * The focus title: an accent bar (Arena red, Orbit orange; Archipelago none), the title (up to two lines, wraps at big
 * text), its position in the skin's large type, the next step and tonight's/golden/finish lines, the moment's app, and
 * the Up next pill (one tap to the queue; "Add next" when empty). Tap the title = its page.
 */
@Composable
private fun SkinFocus(
    skin: Skin, m: Moment, item: Item?, items: List<Item>, settings: Settings, state: AppState,
    onOpenItem: (Long) -> Unit, onAdd: (Moment) -> Unit, onQueue: (Moment) -> Unit,
    tonight: Int?, golden: Boolean, finish: String?,
) {
    val ramp = SkinType.current
    val next = items.filter { it.moment == m && it.status == Status.UP_NEXT }.minByOrNull { it.queueOrder }
    if (item == null) {
        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.label, color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta)
                Text("Nothing picked yet", color = C.Text, style = (ramp?.section ?: com.hobbies.tracker.ui.theme.W1.heading))
            }
            SkinButton("Add", Icons.Filled.Add, "Add a title to ${m.label}") { onAdd(m) }
        }
        return
    }
    val v = ProgressView.of(item)
    val bar = when (skin) { Skin.ARENA -> C.Hp; Skin.ORBIT -> C.Selection; else -> null }
    val running = settings.timerItemId == item.id
    val info = CardInfo(
        tonight = tonight,
        episodesGoal = settings.bedtimeEpisodes,
        timerRunning = running,
        dockSession = running && state.dockTimerId == item.id,
        dockPlus = running && state.dockTimerId == item.id && state.dockTimerPlus,
        dockRest = state.dockRestId == item.id,
        onTitleSeen = { r -> if (state.focusTitleReadable != r) state.focusTitleReadable = r },
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        if (bar != null) Box(Modifier.padding(top = 6.dp, end = 12.dp).width(5.dp).height(52.dp).clip(RoundedCornerShape(3.dp)).background(bar))
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Open ${item.title}") { onOpenItem(item.id) },
        ) {
            Text(item.title, color = C.Text, style = (ramp?.focus ?: com.hobbies.tracker.ui.theme.W1.focusTitle), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.titleWatch(info))
            Text(homeMain(v.main), color = if (skin == Skin.ORBIT) C.Muted else C.Text, style = (ramp?.button ?: com.hobbies.tracker.ui.theme.W1.progress), maxLines = 2, overflow = TextOverflow.Ellipsis)
            v.next?.takeIf { focusLine(v) == null }?.let { Text(homeNext(it), color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            homeExtra(v)?.let { Text(it, color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            item.achievementPct?.let { Text("🏆 $it% trophies", color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.meta) }
            tonightText(info)?.let { Text(homeTonight(it), color = m.accent, style = com.hobbies.tracker.ui.theme.W1.meta, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { contentDescription = it }) }
            if (tonight == null) finish?.let { Text(it, color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (golden) Text("✨ Golden day: double surprises", color = C.Amber, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1)
            if (state.homeFocusItemId == item.id && settings.timerItemId == item.id) Text("Session running · Save is in the bar below", color = m.accent, style = com.hobbies.tracker.ui.theme.W1.meta)
        }
        // Narrow screens keep the title readable: the app button shows only its icon (same spoken name and target).
        val narrow = LocalConfiguration.current.screenWidthDp < 380
        m.externalAppName()?.let { app -> SkinButton(if (narrow) null else "Open", Icons.AutoMirrored.Filled.OpenInNew, "Open in $app") { state.openExternal(m, settings, item) } }
    }
    // +1 and the timer, only while the dock doesn't carry them (cramped or small bar, bar off or hidden, keyboard open,
    // another title's session): the current look's rule, so the focus title never loses its actions.
    val showPlus = !info.dockPlus && !info.dockRest
    val showTimer = !(info.timerRunning && info.dockSession) && !info.dockRest
    if (showPlus || showTimer) {
        val actions = homeActions(state, settings)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (showPlus) Plus(item, actions, short = false)
            Spacer(Modifier.weight(1f))
            if (showTimer) TimerButton(item, info, actions)
        }
    }
    UpNextPill(skin, m, next, { onQueue(m) }) { onAdd(m) }
}

/** The Up next line as the mockups' outlined pill (Archipelago: gold, wraps its content; Arena/Orbit: full width). */
@Composable
private fun UpNextPill(skin: Skin, m: Moment, next: Item?, onQueue: () -> Unit, onAdd: () -> Unit) {
    val ramp = SkinType.current
    val shape: Shape = if (skin == Skin.ARCHIPELAGO) RoundedCornerShape(50) else RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.button)
    val edge = when (skin) { Skin.ARCHIPELAGO -> C.Selection; Skin.ORBIT -> C.Line; else -> C.Outline }
    val words = when (skin) { Skin.ORBIT -> C.Violet; else -> C.Text }
    Row(
        Modifier.let { if (skin == Skin.ARCHIPELAGO) it else it.fillMaxWidth() }.heightIn(min = 48.dp).clip(shape).border(BorderStroke(1.5.dp, edge), shape)
            .clickable(onClickLabel = if (next != null) "Open the ${m.label} queue" else "Add a title to Up next", role = Role.Button, onClick = if (next != null) onQueue else onAdd)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (next != null) {
            Text("Up next", color = words, style = (ramp?.label ?: com.hobbies.tracker.ui.theme.W1.action).copy(fontSize = 18.sp))
            Spacer(Modifier.width(14.dp))
            Text(next.title, color = words, style = (ramp?.label ?: com.hobbies.tracker.ui.theme.W1.action).copy(fontSize = 18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = skin != Skin.ARCHIPELAGO))
        } else Text("Add next", color = C.Violet, style = (ramp?.label ?: com.hobbies.tracker.ui.theme.W1.action).copy(fontSize = 18.sp))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = words, modifier = Modifier.size(24.dp))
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

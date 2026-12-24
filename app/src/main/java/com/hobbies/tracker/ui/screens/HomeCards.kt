package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.CardDensity
import com.hobbies.tracker.data.Completion
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.GlowBar
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.externalAppName
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.LocalUi
import com.hobbies.tracker.ui.theme.W1
import com.hobbies.tracker.ui.theme.accent

/**
 * B12: what a moment card can do. Home passes the real actions; the live preview in Settings › Appearance passes
 * none (so its buttons look the same but do nothing).
 */
class CardActions(
    val plus: (Item) -> Unit = {},
    val amount: (Item) -> Unit = {},
    /** Opens the moment's own app (Listen, Mihon, Nuvio); only shown when the moment has one. */
    val openApp: (Item) -> Unit = {},
    /** Starts or stops the session timer of this title. */
    val toggleTimer: (Item, Boolean) -> Unit = { _, _ -> },
)

/** What a card shows besides the title: tonight's episodes, golden day, whether the timer runs for this title. */
class CardInfo(
    val next: Item? = null,
    val tonight: Int? = null,
    val episodesGoal: Int = 2,
    val golden: Boolean = false,
    val timerRunning: Boolean = false,
    /** B20: "Done in 3–5 weeks" when your measured pace allows it (Normal and Large cards only; never at night). */
    val finish: String? = null,
    /** D972: "22:54", when the next episode would end if started now (shows only; null for other kinds). */
    val doneBy: String? = null,
    /**
     * Wave 1 (D786): the bottom dock shows this very session right now (same title, its Save and +1). The card then
     * hides its own Stop and +1 so the same action is never on screen twice; the dock carries them (one tap each).
     */
    val dockSession: Boolean = false,
    /** ...and the dock shows its +1 too (the one-line dock has Save only, so the card keeps its +1 then). */
    val dockPlus: Boolean = false,
    /**
     * B1b: the resting dock carries this very title's +1 and timer right now ([com.hobbies.tracker.ui.AppState.dockRestId]),
     * so the panel leaves its own out. False whenever the dock is off, hidden, one line, cramped or under the keyboard.
     */
    val dockRest: Boolean = false,
    /**
     * B1b round 2 (F01): Home's focus title reports here whether it is fully readable on screen (true) or under the
     * status-bar shade, cut by the list edge or gone (false). Null = not the focus title (nothing reported).
     */
    val onTitleSeen: ((Boolean) -> Unit)? = null,
)

/**
 * B1b round 2 (F01): watches where the focus title really is. Readable = laid out, its top below the status bar and its
 * 12 dp shade (D57 scrim), and not cut by the list's edge (bounds in the window are clipped by the list). Reports only
 * changes; leaving the screen (scrolled out of the list) reports "not readable".
 */
@Composable
internal fun Modifier.titleWatch(info: CardInfo): Modifier {
    val report = info.onTitleSeen ?: return this
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shade = androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density) + with(density) { 12.dp.toPx() }
    val latest = androidx.compose.runtime.rememberUpdatedState(report)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { latest.value(false) } }
    return this.then(Modifier.onGloballyPositioned { c ->
        val b = c.boundsInWindow()
        latest.value(c.isAttached && b.height >= c.size.height - 1f && b.top >= shade - 1f)
    })
}

/**
 * One moment on Home (Phase 8 Wave 1, D786; owner card 1 "Home with a running timer").
 * - [focus] (the first moment on Home): one calm raised panel: cover, full title, one progress line and a thin track,
 *   +1, the moment's app, the timer and Up next / Add next.
 * - Not [focus]: a flat row: small cover, moment, title, short progress, +1 and a ⋮ menu (app, timer, details).
 * Density (B12) still applies: Compact = every moment a flat row (the first one raised); Normal = focus panel + rows;
 * Large = the big artwork card for every moment. Every density keeps one-tap +1 (hold for an amount) and reaches the
 * app and the timer. +1 and Save use your chosen accent; a moment's own color is only its small mark, label and bar.
 */
@Composable
fun MomentCard(
    moment: Moment,
    item: Item?,
    info: CardInfo,
    actions: CardActions,
    onOpen: () -> Unit,
    onAdd: () -> Unit,
    density: CardDensity = LocalUi.current.cardDensity,
    covers: Boolean = LocalUi.current.covers,
    focus: Boolean = true,
    /** Say "top pick" on the mark (a session runs for another title, so both are named explicitly). */
    topPick: Boolean = false,
    /** B1a: opens this moment's Up next queue (the "Up next · <title> ›" line). */
    onQueue: () -> Unit = onOpen,
    /**
     * Phase 8 B1a Sanctuary (D788): this title's own boss, drawn at the bottom of the top pick's panel (any density).
     * Only passed when the Home boss is the boss of this very title (same item id); otherwise Home gives it its own strip.
     */
    boss: (@Composable () -> Unit)? = null,
) {
    when {
        density == CardDensity.LARGE -> LargeCard(moment, item, info, actions, onOpen, onAdd, onQueue, covers, topPick, boss)
        density == CardDensity.NORMAL && focus -> FocusPanel(moment, item, info, actions, onOpen, onAdd, onQueue, covers, topPick, boss)
        else -> FlatRow(moment, item, info, actions, onOpen, onAdd, onQueue, covers, raised = focus, topPick = topPick, boss = boss)
    }
}

/** B1a Sanctuary: the boss below a hairline at the panel's foot (its own tap target, apart from the title's). */
@Composable
private fun PanelBoss(boss: (@Composable () -> Unit)?) {
    if (boss == null) return
    androidx.compose.material3.HorizontalDivider(color = C.Line)
    boss()
}

private val PanelShape = RoundedCornerShape(20.dp)
private val RowShape = RoundedCornerShape(12.dp)
private val CoverShape = RoundedCornerShape(8.dp)

/**
 * Wave 1: a cover without artwork: the title's initials on the raised plane with the small apricot bookmark (the one
 * warm detail; the same split-arch shape returns on Hero later). Decorative: TalkBack reads the title elsewhere.
 */
@Composable
fun BookmarkFallback(item: Item?, initialsSize: Int = 26) {
    val initials = item?.title.orEmpty().split(' ', ':', '-').filter { it.isNotBlank() && it.first().isLetterOrDigit() }
        .take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "·" }
    // B1a: a lighter plane, a hairline edge and a darker spine, so the book stands out on the raised panel too.
    Box(Modifier.fillMaxSize().background(C.Sheet).border(1.dp, C.Line, CoverShape).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(4.dp).background(C.Line))
        Text(initials, color = C.Muted, style = W1.page.copy(fontSize = initialsSize.sp, lineHeight = (initialsSize + 4).sp))
        androidx.compose.foundation.Canvas(Modifier.align(Alignment.TopEnd).padding(end = 10.dp).width(14.dp).height(24.dp)) {
            val w = size.width; val h = size.height
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, 0f); lineTo(w, 0f); lineTo(w, h); lineTo(w / 2, h * 0.74f); lineTo(0f, h); close()
            }
            drawPath(path, C.Apricot)
        }
    }
}

/** The cover on Home: real artwork when there is some, otherwise [BookmarkFallback]. */
@Composable
private fun HomeCover(item: Item, modifier: Modifier, initialsSize: Int, shared: Boolean = false) {
    Cover(item, modifier.clip(CoverShape), shared = shared, fallback = { BookmarkFallback(item, initialsSize) })
}

/** The small square of the moment's color and its name ("■ Quick moments"), plus the running / golden note. */
@Composable
private fun MomentMark(moment: Moment, info: CardInfo, topPick: Boolean = false) {
    val accent = moment.accent
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (info.timerRunning) Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
        else Box(Modifier.size(8.dp).background(accent))
        Spacer(Modifier.width(8.dp))
        val label = buildString {
            if (info.timerRunning) append("Session running · ")
            append(moment.label)
            if (topPick && !info.timerRunning) append(" · top pick")
        }
        Text(label, color = accent, style = W1.meta.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (info.golden) Text("  ✨ Golden day: double surprises", color = C.Amber, style = W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    }
}

/** A moment without a current title: say so and offer Add. */
@Composable
private fun EmptyMoment(moment: Moment, onOpen: () -> Unit, onAdd: () -> Unit, panel: Boolean) {
    Row(
        Modifier.fillMaxWidth().clip(if (panel) PanelShape else RowShape).background(if (panel) C.Surface2 else Color.Transparent)
            .clickable(onClickLabel = "Add a title to ${moment.label}", onClick = onOpen)
            .heightIn(min = 72.dp).padding(horizontal = if (panel) 16.dp else 0.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(48.dp).height(68.dp).clip(CoverShape).background(C.Surface2).border(1.dp, C.Line, CoverShape))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            MomentMark(moment, CardInfo())
            Text("Nothing picked yet", color = C.Muted, style = W1.secondary)
        }
        androidx.compose.material3.TextButton(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Filled.Add, null, tint = C.Violet); Spacer(Modifier.width(4.dp)); Text("Add", color = C.Violet, style = W1.action)
        }
    }
}

/** The line about tonight's episodes on the Bedtime card at night. */
internal fun tonightText(info: CardInfo): String? = info.tonight?.let { t ->
    if (t >= info.episodesGoal) "✓ $t of ${info.episodesGoal} tonight. Sleep well 🌙"
    else "Episode ${t + 1} of ${info.episodesGoal} tonight" + (info.doneBy?.let { " · done by $it" } ?: "")
}

/** D972: the clock, moved on every minute (and at once when the screen comes back), for "Done by 22:54". */
@Composable
internal fun rememberMinuteClock(): Long {
    var now by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    // Review F4: a delay doesn't run in deep sleep, so the clock also moves on as soon as the screen is back.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        now = System.currentTimeMillis()
        onPauseOrDispose { }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) { kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L); now = System.currentTimeMillis() }
    }
    return now
}

@Composable
internal fun TimerButton(item: Item, info: CardInfo, actions: CardActions) {
    IconButton(onClick = { actions.toggleTimer(item, info.timerRunning) }) {
        Icon(if (info.timerRunning) Icons.Filled.Stop else Icons.Filled.Timer, if (info.timerRunning) "Stop the session timer" else "Start a session timer", tint = if (info.timerRunning) C.Violet else C.Muted)
    }
}

@Composable
private fun AppButton(item: Item, actions: CardActions) {
    item.moment.externalAppName()?.let { app ->
        IconButton(onClick = { actions.openApp(item) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Open $app", tint = C.Muted) }
    }
}

/**
 * B1a: the one-tap queue line. "Up next · <title> ›" opens this moment's queue (Library, "Now & up next"; Back returns to
 * Home); with an empty queue "Add next ›" opens the usual add screen for this moment (nothing is saved by the tap). Its
 * own 48 dp target, apart from the title's tap. With big text the title may wrap to a second line.
 */
@Composable
private fun UpNextLink(moment: Moment, next: Item?, onQueue: () -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier, start: Boolean = false) {
    val big = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    // B1b: [start] = under the title, left-aligned with it (the reference); the 48 dp target stays.
    Row(modifier.fillMaxWidth(), horizontalArrangement = if (start) Arrangement.Start else Arrangement.End) {
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = if (next != null) "Open the ${moment.label} queue" else "Add a title to Up next", role = androidx.compose.ui.semantics.Role.Button, onClick = if (next != null) onQueue else onAdd)
                .padding(start = if (start) 0.dp else 8.dp, end = if (start) 8.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (next != null) Text(
                "Up next · ${next.title}", color = C.Muted, style = W1.secondary, maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            ) else Text("Add next", color = C.Violet, style = W1.action)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = if (next != null) C.Muted else C.Violet, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * B13: the progress lines: the main line (season and episode, chapter, % or playtime), the next episode or chapter,
 * and one more fact (the whole series, time left, playtime), all worded the same everywhere.
 */
@Composable
private fun ProgressText(v: ProgressView, item: Item, info: CardInfo, accent: Color, style: androidx.compose.ui.text.TextStyle) {
    // B1a round 3 (F13): the confirmed value at once. A rolling number showed the old chapter next to the new
    // "next chapter" for a moment after +1 ("33 · next 35"); the current and next position now change together.
    // F15: the focus card says the position, the next step and tonight once; the whole series stays on the title page.
    // TalkBack keeps the full words ("Season 2 · Episode 3 of 8", "Episode 1 of 2 tonight"); only the eye gets the short form.
    Text(homeMain(v.main), color = C.Muted, style = style, modifier = Modifier.semantics { contentDescription = v.main })
    v.next?.let { Text(homeNext(it), color = C.Faint, style = W1.meta, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { contentDescription = it }) }
    homeExtra(v)?.let { Text(it, color = C.Faint, style = W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    item.achievementPct?.let { Text("🏆 $it% trophies", color = C.Faint, style = W1.meta) }
    tonightText(info)?.let { Text(homeTonight(it), color = accent, style = W1.meta, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { contentDescription = it }) }
    if (info.tonight == null) info.finish?.let { Text(it, color = C.Faint, style = W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/**
 * B13: the progress bar. Known: filled. Zero: empty with "Not started · 0%". Unknown: a dotted track with no fill and
 * the words "… unknown", never a fake amount. TalkBack reads what the bar means ("This season (S2): 3 of 8 episodes · 38%").
 */
@Composable
fun ProgressBarLine(v: ProgressView, accent: Color, height: androidx.compose.ui.unit.Dp, caption: Boolean, home: Boolean = false) {
    if (home) { HomeBar(v, accent, height, caption); return }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = v.barLabel }) {
        if (v.fraction == null) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(height)) {
                val r = size.height / 2
                drawRoundRect(Color(0x14FFFFFF), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
                var x = r
                while (x < size.width - r) {
                    drawCircle(accent.copy(alpha = 0.45f), radius = r * 0.55f, center = Offset(x, r))
                    x += r * 4
                }
            }
        } else GlowBar(v.fraction, accent, height = height, announce = false) // P7-09d: the merged line already says the %
        // The words only where the bar alone could mislead: unknown, not started, or (B13 closeout) a show with a
        // separate whole-series line, where the bar says "This season (S2): …" so the two figures can't be mixed up.
        if (caption && (v.completion != Completion.KNOWN || v.extra?.startsWith("Whole series") == true)) Text(
            v.barLabel, color = C.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/**
 * B1a: Home's bar. A track only when the real total is known (filled, or empty when not started); an unknown length
 * draws no track and says so once. The caption only adds what the progress line above doesn't already say (no
 * "3h played" twice, no "Not started" twice); TalkBack reads the full bar label once.
 */
@Composable
private fun HomeBar(v: ProgressView, accent: Color, height: androidx.compose.ui.unit.Dp, caption: Boolean) {
    // A not-started game ("0h played") or a length marked unknown has no real total, so no track either.
    val track = v.fraction != null && !(v.completion == Completion.ZERO && (v.barLabel.contains("unknown") || v.barLabel.contains("played")))
    val extra = homeCaption(v)
    if (!track && (!caption || extra == null)) return
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = v.barLabel }) {
        if (track) GlowBar(v.fraction!!, accent, height = height, announce = false)
        if (caption && extra != null) Text(
            extra, color = C.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = if (track) 4.dp else 0.dp),
        )
    }
}

/** B1a: the parts of the bar label the main line doesn't already say ("Completion unknown"), or null. */
internal fun homeCaption(v: ProgressView): String? {
    // Round 3 (F15): a known season bar needs no caption on Home any more (the line above says "S2 · Episode 3 of 8";
    // the whole series line moved to the title page), so the bar can't be mistaken for the whole series.
    if (v.completion == Completion.KNOWN) return null
    return v.barLabel.split(" · ").filterNot { seg -> seg == "0%" || v.main.contains(seg, ignoreCase = true) }
        .joinToString(" · ").ifBlank { null }
}

/**
 * The +1 pill in your accent. [short] = the unit-aware short label ("+1 ch", "+1 ep", "+1 h", "+5%"); TalkBack always
 * hears the full step and title. [quiet] = the tinted secondary style (only the leading +1 on Home is filled).
 */
@Composable
internal fun Plus(item: Item, actions: CardActions, short: Boolean, quiet: Boolean = short) {
    PlusButton(
        if (short) dockPlus(item.type.plusLabel) else item.type.plusLabel, C.Violet,
        onLongClick = { actions.amount(item) }, title = item.title, step = item.type.plusLabel, quiet = quiet,
    ) { actions.plus(item) }
}

// ------------------------------------------------------------------------------------------ Flat row

@Composable
private fun FlatRow(moment: Moment, item: Item?, info: CardInfo, actions: CardActions, onOpen: () -> Unit, onAdd: () -> Unit, onQueue: () -> Unit, covers: Boolean, raised: Boolean, topPick: Boolean, boss: (@Composable () -> Unit)? = null) {
    if (item == null) { EmptyMoment(moment, onOpen, onAdd, panel = raised); return }
    val accent = moment.accent
    var menu by remember { mutableStateOf(false) }
    // B1b (owner card 2026-12-21; round 2 F02): a compact row: [cover] the moment, the title and one position line with
    // +1 and ⋮ at their right, then "Up next · <title> ›" (its own 48 dp target) at full width under them. Tap the row =
    // the title's page. No progress track here (the position line says it; the focus panel keeps its track).
    Column(Modifier.fillMaxWidth().clip(if (raised) PanelShape else RowShape).background(if (raised) C.Surface2 else Color.Transparent)) {
    Row(
        Modifier.fillMaxWidth().clip(if (raised) PanelShape else RowShape)
            .clickable(onClickLabel = "Open ${item.title}", onClick = onOpen)
            .padding(start = if (raised) 12.dp else 0.dp, top = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (covers) {
            HomeCover(item, Modifier.padding(top = 2.dp).width(52.dp).height(72.dp), initialsSize = 16)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            // B1b round 2 (Art Director B1b-F02): +1 and ⋮ sit beside the CURRENT title (moment, title, progress), so they
            // never look like they act on the queued title; Up next / Add next runs underneath at full width (also below
            // the buttons). Long titles wrap (2 lines) and big text grows the row; nothing shrinks or hides.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 4.dp)) {
                    MomentMark(moment, info, topPick)
                    Text(item.title, style = W1.rowTitle, color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = if (raised) Modifier.titleWatch(info) else Modifier)
                    val v = ProgressView.of(item)
                    Text(
                        tonightText(info)?.let { homeTonight(it) } ?: homeShort(v), style = W1.secondary, color = if (info.tonight != null) accent else C.Muted,
                        // Review B1: the buttons take width beside it, so big text may wrap to a second line (never cut).
                        maxLines = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) 2 else 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { contentDescription = tonightText(info) ?: (listOfNotNull(v.main, v.next) + listOfNotNull("length unknown".takeIf { homeShort(v) != v.short })).joinToString(". ") },
                    )
                }
                // The raised first row in Compact is the leading action (filled) unless another title's session runs or
                // the dock carries it (B1b).
                if (!info.dockPlus && !info.dockRest) Plus(item, actions, short = true, quiet = !raised || topPick)
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More for ${item.title}", tint = C.Muted) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = C.Sheet) {
                        item.moment.externalAppName()?.let { app ->
                            DropdownMenuItem(text = { Text("Open $app") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) }, onClick = { menu = false; actions.openApp(item) })
                        }
                        DropdownMenuItem(
                            text = { Text(if (info.timerRunning) "Stop the session timer" else "Start a session timer") },
                            leadingIcon = { Icon(if (info.timerRunning) Icons.Filled.Stop else Icons.Filled.Timer, null) },
                            onClick = { menu = false; actions.toggleTimer(item, info.timerRunning) },
                        )
                        DropdownMenuItem(text = { Text("Details and Up next") }, onClick = { menu = false; onOpen() })
                    }
                }
            }
            UpNextLink(moment, info.next, onQueue, onAdd, Modifier.fillMaxWidth(), start = true)
        }
    }
    if (boss != null) Column(Modifier.padding(horizontal = if (raised) 12.dp else 0.dp)) { PanelBoss(boss) }
    }
}

// ------------------------------------------------------------------------------------------ Focus panel

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FocusPanel(moment: Moment, item: Item?, info: CardInfo, actions: CardActions, onOpen: () -> Unit, onAdd: () -> Unit, onQueue: () -> Unit, covers: Boolean, topPick: Boolean, boss: (@Composable () -> Unit)? = null) {
    if (item == null) { EmptyMoment(moment, onOpen, onAdd, panel = true); return }
    val accent = moment.accent
    val v = ProgressView.of(item)
    // B1b (owner card 2026-12-21): one raised panel, about a quarter shorter: cover left; the moment, the bold title, one
    // progress line, a thin track and Up next under it, aligned with the title; the moment's app at the top right. The
    // +1 and the timer live in the dock right above the tabs while it carries this title ([CardInfo.dockRest]); in every
    // other case (dock off, hidden, one line, big text, landscape, keyboard) they stay here, one tap each.
    Column(
        Modifier.fillMaxWidth().clip(PanelShape).background(C.Surface2)
            .clickable(onClickLabel = "Open ${item.title}", onClick = onOpen)
            .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 2.dp),
    ) {
        Row {
            if (covers) {
                HomeCover(item, Modifier.padding(top = 2.dp).width(64.dp).height(88.dp), initialsSize = 22, shared = true)
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f).padding(top = 2.dp)) {
                        MomentMark(moment, info, topPick)
                        Spacer(Modifier.height(2.dp))
                        Text(item.title, style = W1.focusTitle, color = C.Text, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.titleWatch(info))
                    }
                    AppButton(item, actions)
                }
                Spacer(Modifier.height(2.dp))
                Column(Modifier.padding(end = 10.dp)) {
                    FocusProgress(v, item, info, accent)
                    Spacer(Modifier.height(6.dp))
                    ProgressBarLine(v, accent, 4.dp, caption = false, home = true)
                }
                UpNextLink(moment, info.next, onQueue, onAdd, start = true)
            }
        }
        // +1 and the timer, only while the dock doesn't carry them. While the dock shows this same session, its Save and
        // +1 are the ones on screen; while another title's session runs, the dock's Save is the one filled button.
        val showPlus = !info.dockPlus && !info.dockRest
        val showTimer = !(info.timerRunning && info.dockSession) && !(info.dockRest && com.hobbies.tracker.data.StartFirst.dockHasTimer(item.moment))
        if (showPlus || showTimer) Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showPlus) Plus(item, actions, short = false, quiet = topPick)
            Spacer(Modifier.weight(1f))
            if (showTimer) TimerButton(item, info, actions)
        }
        if (boss != null) Column(Modifier.padding(end = 10.dp)) { PanelBoss(boss) }
    }
}

/**
 * B1b: the focus panel's progress: one concise line where it reads as one ("Chapter 709 · Next 710"), the usual short
 * lines otherwise (shows keep "S2 · Episode 3 of 8" and "Next · S2 E4"). An unknown length is said in TalkBack's words
 * and on the title page, not as a permanent line here. Tonight's episodes and the measured finish stay.
 */
@Composable
private fun FocusProgress(v: ProgressView, item: Item, info: CardInfo, accent: Color) {
    val one = focusLine(v)
    val spoken = listOfNotNull(v.main, v.next, v.barLabel.takeIf { v.completion == Completion.UNKNOWN }).joinToString(". ")
    if (one != null) Text(one, color = C.Muted, style = W1.progress, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { contentDescription = spoken })
    else {
        Text(homeMain(v.main), color = C.Muted, style = W1.progress, modifier = Modifier.semantics { contentDescription = spoken })
        v.next?.let { Text(homeNext(it), color = C.Faint, style = W1.meta, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics { }) }
    }
    homeExtra(v)?.let { Text(it, color = C.Faint, style = W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    item.achievementPct?.let { Text("🏆 $it% trophies", color = C.Faint, style = W1.meta) }
    tonightText(info)?.let { Text(homeTonight(it), color = accent, style = W1.meta, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { contentDescription = it }) }
    if (info.tonight == null) info.finish?.let { Text(it, color = C.Faint, style = W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** B1b: "Chapter 709 · Next 710" when the next step is a plain chapter number, else null (two short lines). */
internal fun focusLine(v: ProgressView): String? {
    val n = v.next ?: return null
    if (!n.startsWith("Next chapter: ")) return null
    return homeMain(v.main) + " · Next " + n.removePrefix("Next chapter: ")
}

// ------------------------------------------------------------------------------------------ Large

@Composable
private fun LargeCard(moment: Moment, item: Item?, info: CardInfo, actions: CardActions, onOpen: () -> Unit, onAdd: () -> Unit, onQueue: () -> Unit, covers: Boolean, topPick: Boolean, boss: (@Composable () -> Unit)? = null) {
    if (item == null) { EmptyMoment(moment, onOpen, onAdd, panel = true); return }
    val accent = moment.accent
    Column(Modifier.fillMaxWidth().clip(PanelShape).background(C.Surface2).clickable(onClickLabel = "Open ${item.title}", onClick = onOpen)) {
        // The artwork: a wide banner when there is one, otherwise the cover (cropped from the top, where titles and
        // faces usually are). B12 closeout: the tall banner only for real artwork; none (or covers off) = slim header.
        val hasArt = covers && (item.coverUrl != null || item.bannerUrl != null)
        Box(Modifier.fillMaxWidth().height(if (hasArt) 200.dp else 72.dp)) {
            if (hasArt) {
                val art = item.copy(coverUrl = item.bannerUrl ?: item.coverUrl, bannerUrl = item.coverUrl)
                Cover(art, Modifier.matchParentSize(), emojiSize = 56, alignment = Alignment.TopCenter)
                // A solid fade at the bottom, so the title is always readable on any picture.
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.5f to C.Surface2.copy(alpha = 0.55f), 1f to C.Surface2)))
            }
            Text(
                item.title, style = W1.title, color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 8.dp).titleWatch(info),
            )
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp, top = 4.dp)) {
            MomentMark(moment, info, topPick)
            Spacer(Modifier.height(6.dp))
            ProgressText(v = ProgressView.of(item), item = item, info = info, accent = accent, style = W1.body)
            Spacer(Modifier.height(10.dp))
            ProgressBarLine(ProgressView.of(item), accent, 6.dp, caption = true, home = true)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!info.dockPlus && !info.dockRest) Plus(item, actions, short = false, quiet = topPick)
                Spacer(Modifier.weight(1f))
                AppButton(item, actions)
                if (!(info.timerRunning && info.dockSession) && !(info.dockRest && com.hobbies.tracker.data.StartFirst.dockHasTimer(item.moment))) TimerButton(item, info, actions)
            }
            androidx.compose.material3.HorizontalDivider(color = C.Line)
            UpNextLink(moment, info.next, onQueue, onAdd)
            PanelBoss(boss)
        }
    }
}

/** A made-up title per moment for the live preview (no network picture, so the preview never waits). */
fun previewItem(m: Moment): Item = when (m) {
    Moment.BEDTIME -> Item(id = -1, title = "A cozy series with a rather long title", type = com.hobbies.tracker.data.MediaType.SERIES, moment = m,
        status = com.hobbies.tracker.data.Status.ACTIVE, season = 2, episode = 3, seasonEpisodes = "8,8,8")
    Moment.QUICK -> Item(id = -2, title = "Your manga", type = com.hobbies.tracker.data.MediaType.MANGA, moment = m, status = com.hobbies.tracker.data.Status.ACTIVE, chapter = 42)
    else -> Item(id = -3, title = "Your current title", type = m.defaultType, moment = m, status = com.hobbies.tracker.data.Status.ACTIVE, chapter = 4, totalChapters = 30)
}

/** B1a round 3 (F15), Home only: "Season 2 · Episode 3 of 8" reads "S2 · Episode 3 of 8"; other lines unchanged. */
internal fun homeMain(main: String): String = Regex("^Season (\\d+) · ").replace(main) { "S${it.groupValues[1]} · " }

/** Home only: "Next episode: S2 E4" reads "Next · S2 E4" (same facts, incl. "(new season)"); other units unchanged. */
internal fun homeNext(next: String): String = if (next.startsWith("Next episode: ")) "Next · " + next.removePrefix("Next episode: ") else next

/**
 * B1b round 2 (F05): a Home row's short position line without the redundant "· % unknown" when real played time is
 * there ("13h 30m played"). The title page and TalkBack keep the full words.
 */
internal fun homeShort(v: ProgressView): String = v.short.removeSuffix(" · % unknown")

/** Home only: the whole-series line lives on the title page; every other extra fact (time left, playtime) stays. */
internal fun homeExtra(v: ProgressView): String? = v.extra?.takeUnless { it.startsWith("Whole series") }

/** Home only: "Episode 1 of 2 tonight" reads "1 of 2 tonight"; the "done for tonight" line is unchanged. */
internal fun homeTonight(line: String): String = Regex("^Episode (\\d+) of (\\d+) tonight(?= · done by |$)").replace(line) { "${it.groupValues[1]} of ${it.groupValues[2]} tonight" }

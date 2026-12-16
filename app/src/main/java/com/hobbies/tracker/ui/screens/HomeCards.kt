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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.hobbies.tracker.ui.components.RollingText
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.externalAppName
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.LocalUi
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
)

/**
 * One moment on Home in the chosen card density (B12):
 * - Compact: one row: small cover, moment, title, progress, +1 and a menu for the app and the timer.
 * - Normal: the classic card (cover, progress, +1, app, timer, up next). The default.
 * - Large: big artwork first; progress and the same buttons below it.
 * Every density keeps one-tap +1 (long-press for an amount) and reaches the app and the timer.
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
) {
    when (density) {
        CardDensity.COMPACT -> CompactCard(moment, item, info, actions, onOpen, onAdd, covers)
        CardDensity.NORMAL -> NormalCard(moment, item, info, actions, onOpen, onAdd, covers)
        CardDensity.LARGE -> LargeCard(moment, item, info, actions, onOpen, onAdd, covers)
    }
}

private val CardShape = RoundedCornerShape(24.dp)

private fun Modifier.cardSurface(accent: Color, onOpen: () -> Unit, label: String) = this
    .fillMaxWidth()
    .clip(CardShape)
    .background(C.Surface)
    .border(1.dp, Brush.verticalGradient(listOf(accent.copy(alpha = 0.35f), Color.Transparent)), CardShape)
    .clickable(onClickLabel = label, onClick = onOpen)

/** "🌙  BEDTIME" (or the golden-day note) above a title. */
@Composable
private fun Overline(moment: Moment, golden: Boolean, showTagline: Boolean, modifier: Modifier = Modifier) {
    val accent = moment.accent
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${moment.emoji}  ${moment.label.uppercase()}", style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f))
        if (golden) Text("✨ Golden day: double surprises", color = C.Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
        else if (showTagline) Text(moment.tagline, color = C.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
    }
}

/** A moment without a current title: say so and offer Add (same in every density). */
@Composable
private fun EmptyMoment(moment: Moment, onOpen: () -> Unit, onAdd: () -> Unit, compact: Boolean) {
    val accent = moment.accent
    Column(Modifier.cardSurface(accent, onOpen, "Add a title to ${moment.label}").padding(horizontal = 16.dp, vertical = if (compact) 10.dp else 16.dp)) {
        if (!compact) { Overline(moment, golden = false, showTagline = true); Spacer(Modifier.height(12.dp)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (compact) Text("${moment.emoji}  ${moment.label.uppercase()}", style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1)
                Text("Nothing picked yet", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedButton(onClick = onAdd, border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))) {
                Icon(Icons.Filled.Add, null, tint = accent); Spacer(Modifier.width(4.dp)); Text("Add", color = accent)
            }
        }
    }
}

/** The line about tonight's episodes on the Bedtime card at night. */
private fun tonightText(info: CardInfo): String? = info.tonight?.let { t ->
    if (t >= info.episodesGoal) "✓ $t of ${info.episodesGoal} tonight. Sleep well 🌙" else "Episode ${t + 1} of ${info.episodesGoal} tonight"
}

@Composable
private fun TimerButton(item: Item, info: CardInfo, actions: CardActions) {
    val accent = item.moment.accent
    IconButton(onClick = { actions.toggleTimer(item, info.timerRunning) }) {
        Icon(if (info.timerRunning) Icons.Filled.Stop else Icons.Filled.Timer, if (info.timerRunning) "Stop the session timer" else "Start a session timer", tint = if (info.timerRunning) accent else C.Muted)
    }
}

@Composable
private fun AppButton(item: Item, actions: CardActions) {
    item.moment.externalAppName()?.let { app ->
        IconButton(onClick = { actions.openApp(item) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Open $app", tint = C.Muted) }
    }
}

/** The small "Up next" line under a card, or the nudge to add one. */
@Composable
private fun UpNextLine(moment: Moment, next: Item?, onAdd: () -> Unit) {
    if (next != null) Text("Up next: ${next.title}", color = C.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    else Text(
        "Up next: nothing yet. Tap to add one so you're not stuck when this ends.", color = moment.accent.copy(alpha = 0.85f), fontSize = 12.sp,
        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable(onClickLabel = "Add a title to Up next", onClick = onAdd),
    )
}

/**
 * B13: the progress lines of a card: the main line (season and episode, chapter, % or playtime), the next episode or
 * chapter, and one more fact (the whole series, time left, playtime), all worded the same everywhere.
 */
@Composable
private fun ProgressText(v: ProgressView, item: Item, info: CardInfo, accent: Color, style: androidx.compose.ui.text.TextStyle) {
    RollingText(v.main, C.Muted, style)
    v.next?.let { Text(it, color = C.Text.copy(alpha = 0.82f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    v.extra?.let { Text(it, color = C.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    item.achievementPct?.let { Text("🏆 $it% trophies", color = C.Faint, fontSize = 12.sp) }
    tonightText(info)?.let { Text(it, color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
    if (info.tonight == null) info.finish?.let { Text(it, color = C.Faint, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/**
 * B13: the progress bar. Known: filled. Zero: empty with "Not started · 0%". Unknown: a dotted track with no fill and
 * the words "… unknown", never a fake amount. TalkBack reads what the bar means ("This season (S2): 3 of 8 episodes · 38%").
 */
@Composable
fun ProgressBarLine(v: ProgressView, accent: Color, height: androidx.compose.ui.unit.Dp, caption: Boolean) {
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

// ------------------------------------------------------------------------------------------ Compact

@Composable
private fun CompactCard(moment: Moment, item: Item?, info: CardInfo, actions: CardActions, onOpen: () -> Unit, onAdd: () -> Unit, covers: Boolean) {
    if (item == null) { EmptyMoment(moment, onOpen, onAdd, compact = true); return }
    val accent = moment.accent
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.cardSurface(accent, onOpen, "Open ${item.title}").heightIn(min = 72.dp).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (covers) {
            Cover(item, Modifier.width(44.dp).height(62.dp).clip(RoundedCornerShape(10.dp)), emojiSize = 20)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                (if (info.golden) "✨ " else "") + "${moment.emoji}  ${moment.label.uppercase()}" + if (info.timerRunning) "  · ⏱ RUNNING" else "",
                style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(item.title, style = MaterialTheme.typography.titleSmall, color = C.Text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val v = ProgressView.of(item)
            Text(tonightText(info) ?: v.short, style = MaterialTheme.typography.bodySmall, color = if (info.tonight != null) accent else C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            ProgressBarLine(v, accent, 4.dp, caption = false)
        }
        Spacer(Modifier.width(10.dp))
        PlusButton(item.type.plusLabel.substringBefore(' '), accent, onLongClick = { actions.amount(item) }, title = item.title, step = item.type.plusLabel) { actions.plus(item) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More for ${item.title}", tint = C.Muted) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = C.Surface2) {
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
}

// ------------------------------------------------------------------------------------------ Normal

@Composable
private fun NormalCard(moment: Moment, item: Item?, info: CardInfo, actions: CardActions, onOpen: () -> Unit, onAdd: () -> Unit, covers: Boolean) {
    if (item == null) { EmptyMoment(moment, onOpen, onAdd, compact = false); return }
    val accent = moment.accent
    Box(Modifier.cardSurface(accent, onOpen, "Open ${item.title}")) {
        // Backdrop: the cover art, darkened, with a soft glow of the moment's color (as before B12).
        if (covers && (item.coverUrl != null || item.bannerUrl != null)) {
            Cover(item, Modifier.matchParentSize().background(C.Surface), fallbackUrl = item.bannerUrl)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(C.Surface.copy(alpha = 0.97f), C.Surface.copy(alpha = 0.88f), C.Surface.copy(alpha = 0.72f)))))
        }
        Box(Modifier.matchParentSize().background(Brush.radialGradient(listOf(accent.copy(alpha = 0.18f), Color.Transparent), center = Offset(80f, 600f), radius = 700f)))

        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.padding(16.dp)) {
            // B12 closeout: next to the cover the buttons get the text column's width only. On a narrow phone or with
            // large text that is not enough for +1, Open app and the timer, so they move under the cover row, across
            // the whole card, and wrap onto a second line if they still don't fit. Every action stays reachable.
            val textColumn = maxWidth - (if (covers) 106.dp else 0.dp)
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            // What the button row needs: the +1 pill grows with the text size (about 8.2 dp a letter at 14 sp, plus
            // its padding); each icon button stays 48 dp.
            val icons = if (item.moment.externalAppName() != null) 2 else 1
            val needed = (item.type.plusLabel.length * 8.2f + 32f).dp * scale + 48.dp * icons + 8.dp
            val stacked = textColumn < needed
            Column {
                Overline(moment, info.golden, showTagline = true)
                Spacer(Modifier.height(12.dp))
                val v = ProgressView.of(item)
                Row {
                    if (covers) {
                        Cover(item, Modifier.width(92.dp).height(132.dp).glow(accent, 10.dp, 0.3f).clip(RoundedCornerShape(16.dp)), emojiSize = 32, shared = true)
                        Spacer(Modifier.width(14.dp))
                    }
                    // With a cover the text column is at least as tall as the cover; the bar and buttons sit at its bottom.
                    Column(
                        Modifier.weight(1f).then(if (covers && !stacked) Modifier.heightIn(min = 132.dp) else Modifier),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(item.title, style = MaterialTheme.typography.titleLarge, color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(2.dp))
                            ProgressText(v, item, info, accent, MaterialTheme.typography.bodyMedium)
                        }
                        if (!stacked) Column(Modifier.padding(top = 8.dp)) {
                            ProgressBarLine(v, accent, 6.dp, caption = true)
                            Spacer(Modifier.height(10.dp))
                            CardButtons(item, info, actions, accent, wrap = false)
                        }
                    }
                }
                if (stacked) {
                    Spacer(Modifier.height(10.dp))
                    ProgressBarLine(v, accent, 6.dp, caption = true)
                    Spacer(Modifier.height(10.dp))
                    CardButtons(item, info, actions, accent, wrap = true)
                }
                Spacer(Modifier.height(10.dp))
                UpNextLine(moment, info.next, onAdd)
            }
        }
    }
}

/** +1 on the left, the moment's app and the session timer on the right; [wrap] lets them flow onto a second line. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CardButtons(item: Item, info: CardInfo, actions: CardActions, accent: Color, wrap: Boolean) {
    if (!wrap) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlusButton(item.type.plusLabel, accent, onLongClick = { actions.amount(item) }, title = item.title) { actions.plus(item) }
            Spacer(Modifier.weight(1f))
            AppButton(item, actions)
            TimerButton(item, info, actions)
        }
    } else {
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.align(Alignment.CenterVertically)) {
                PlusButton(item.type.plusLabel, accent, onLongClick = { actions.amount(item) }, title = item.title) { actions.plus(item) }
            }
            Row(Modifier.align(Alignment.CenterVertically)) {
                AppButton(item, actions)
                TimerButton(item, info, actions)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Large

@Composable
private fun LargeCard(moment: Moment, item: Item?, info: CardInfo, actions: CardActions, onOpen: () -> Unit, onAdd: () -> Unit, covers: Boolean) {
    if (item == null) { EmptyMoment(moment, onOpen, onAdd, compact = false); return }
    val accent = moment.accent
    Column(Modifier.cardSurface(accent, onOpen, "Open ${item.title}")) {
        // The artwork: a wide banner when there is one, otherwise the cover (cropped from the top, where titles and
        // faces usually are). Without artwork, or with covers turned off: the moment's color and emoji.
        // B12 closeout: the tall banner only for real artwork; no artwork (or covers off) gets the slim header.
        val hasArt = covers && (item.coverUrl != null || item.bannerUrl != null)
        Box(Modifier.fillMaxWidth().height(if (hasArt) 200.dp else 96.dp)) {
            if (hasArt) {
                val art = item.copy(coverUrl = item.bannerUrl ?: item.coverUrl, bannerUrl = item.coverUrl)
                Cover(art, Modifier.matchParentSize(), emojiSize = 56, alignment = Alignment.TopCenter)
            } else {
                Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(accent.copy(alpha = 0.40f), C.Surface2))), contentAlignment = Alignment.CenterEnd) {
                    Text(moment.emoji, fontSize = 44.sp, modifier = Modifier.padding(end = 20.dp).semantics { contentDescription = "" })
                }
            }
            // A dark fade at the bottom, so the title is always readable on any picture.
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to C.Surface.copy(alpha = 0.35f), 1f to C.Surface)))
            Box(
                Modifier.padding(12.dp).clip(RoundedCornerShape(50)).background(C.Bg.copy(alpha = 0.72f)).padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text((if (info.golden) "✨ " else "") + "${moment.emoji}  ${moment.label.uppercase()}", style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1)
            }
            Text(
                item.title, style = MaterialTheme.typography.headlineSmall, color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            )
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 4.dp)) {
            val v = ProgressView.of(item)
            ProgressText(v, item, info, accent, MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(10.dp))
            ProgressBarLine(v, accent, 8.dp, caption = true)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlusButton(item.type.plusLabel, accent, onLongClick = { actions.amount(item) }, title = item.title) { actions.plus(item) }
                Spacer(Modifier.weight(1f))
                AppButton(item, actions)
                TimerButton(item, info, actions)
            }
            Spacer(Modifier.height(8.dp))
            UpNextLine(moment, info.next, onAdd)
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

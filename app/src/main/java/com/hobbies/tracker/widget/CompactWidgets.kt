package com.hobbies.tracker.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.Text
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOn

// ---------------------------------------------------------------------------------------------
// D955 (owner 2026-12-24: "compacter versions of these, so i can choose which widget i want"): five small widgets
// next to the existing ones, each with its own entry in the launcher's widget list. They show the same data with the
// same taps (+1, Undo, open) as their bigger versions, follow the phone's skin (D945) and have no look picker. Small
// pictures only (one cover, or none): far under the payload cap.
// ---------------------------------------------------------------------------------------------

/** The same pick as the "Now" widget and the Continue bar: the car title while driving, else What now's quick pick. */
internal fun nowPick(st: WidgetState): Pair<Suggest.Pick?, Boolean> {
    val driving = WidgetLooks.driving(st)
    val pick = if (driving) Suggest.Pick(Moment.CAR, Suggest.reason(Moment.CAR), false)
    else com.hobbies.tracker.data.WhatNow.quickPick(st.snap.items, st.snap.logs, st.settings, st.now)
    return pick to driving
}

/** The +1 (or this title's Undo) at the end of a compact row; nothing while the car pick is shown during a drive. */
@Composable
private fun PlusOrUndo(st: WidgetState, item: Item, accent: Color, pal: WPal, driving: Boolean, size: androidx.compose.ui.unit.Dp) {
    if (st.undoVisibleFor(item.id)) UndoMini(accent)
    else {
        val plus = WidgetLooks.showPlus(item.moment, driving)
        WidgetLooks.countPlus(plus)
        if (plus) PlusCircle(item, accent, size, ink = pal.onAccent)
    }
}

/** A short Undo for narrow widgets (the 48 dp touch box stays, P7-09a). */
@Composable
private fun UndoMini(accent: Color) {
    Box(modifier = GlanceModifier.height(WidgetTouch).clickable(androidx.glance.appwidget.action.actionRunCallback<UndoAction>()), contentAlignment = Alignment.Center) {
        Box(modifier = GlanceModifier.cornerRadius(14.dp).background(accent.copy(alpha = 0.22f)).padding(horizontal = 9.dp, vertical = 5.dp)) {
            Text("Undo", style = style(accent, 12, true), maxLines = 1)
        }
    }
}

/** The skin's scene (or the old glow) behind a compact widget, darkened so the text stays readable. */
@Composable
private fun CompactBackdrop(c: Context, pal: WPal, part: DayPart) {
    Image(ImageProvider(WidgetSkin.backdrop(c, pal, part, 240, 60)), contentDescription = null, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
    Box(modifier = GlanceModifier.fillMaxSize().background(if (pal.isClassic) Color(0x66130F1A) else pal.bg.copy(alpha = 0.45f))) {}
}

// ---- Now, compact: one slim strip (4×1) ----

class NowStripWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(180.dp, 57.dp), DpSize(250.dp, 57.dp), DpSize(250.dp, 80.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetData.load(context)
        provideContent {
            val st by remember { WidgetData.flow(context, initial) }.collectAsState(initial)
            val lab = WidgetLooks.isLab(currentState<Preferences>())
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, lab, WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, lab: Boolean, pal: WPal) {
        val c = LocalContext.current
        val size = LocalSize.current
        val (pick, driving) = nowPick(st)
        val item = pick?.let { st.item(it.moment) }
        val accent = pal.accent(Color(pick?.moment?.color ?: 0xFFA78BFA))
        val stand = if (item != null && st.covers[item.id] == null) WidgetLooks.sampleCover(c, lab) else null
        val cover = item?.let { st.covers[it.id] } ?: stand?.first
        Framed(pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(if (item != null) openItemIntent(c, item.id) else whatNowIntent(c))), pal.outer - 6.dp, pal.bg) {
            CompactBackdrop(c, pal, DayPart.of(st.now))
            Row(modifier = GlanceModifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item == null) {
                    Text("✨ What now?", style = style(pal.text, 15, true), maxLines = 1)
                    return@Row
                }
                val coverH = (size.height - 12.dp).coerceIn(30.dp, 70.dp)
                Box(
                    modifier = GlanceModifier.size(coverH * 0.7f, coverH).cornerRadius(pal.cover).background(accent.copy(alpha = 0.3f)).clickable(coverAction(c, item, st.settings)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) Image(ImageProvider(cover), contentDescription = item.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize().cornerRadius(pal.cover))
                    else Text(item.moment.emoji, style = style(pal.text, 18))
                }
                Spacer(GlanceModifier.width(8.dp))
                Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.moment.emoji + " " + item.title + (if (stand != null) " · sample art" else ""), style = style(pal.text, 14, true), maxLines = 1)
                    Text(WidgetWording.line(item), style = style(pal.muted, 11), maxLines = 1)
                    Progress.fraction(item)?.let { f ->
                        Spacer(GlanceModifier.height(3.dp))
                        LinearProgressIndicator(progress = f, modifier = GlanceModifier.fillMaxWidth().height(3.dp), color = cp(accent), backgroundColor = cp(pal.track))
                    }
                }
                Spacer(GlanceModifier.width(4.dp))
                PlusOrUndo(st, item, accent, pal, driving, 32.dp)
            }
        }
    }
}

class NowStripWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowStripWidget()
}

// ---- Quick +1: one tile (1×1) with the Now pick's cover and a +1 ----

class QuickPlusWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetData.load(context)
        provideContent {
            val st by remember { WidgetData.flow(context, initial) }.collectAsState(initial)
            val lab = WidgetLooks.isLab(currentState<Preferences>())
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, lab, WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, lab: Boolean, pal: WPal) {
        val c = LocalContext.current
        val (pick, driving) = nowPick(st)
        val item = pick?.let { st.item(it.moment) }
        val accent = pal.accent(Color(pick?.moment?.color ?: 0xFFA78BFA))
        val cover = item?.let { st.covers[it.id] ?: WidgetLooks.sampleCover(c, lab)?.first }
        Framed(pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(if (item != null) openItemIntent(c, item.id) else whatNowIntent(c))), pal.outer - 6.dp, pal.card) {
            if (cover != null) {
                Image(ImageProvider(cover), contentDescription = item.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
                Image(ImageProvider(WidgetLooks.scrim()), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
            }
            // Review A F2 / B F2: one cell (57 dp, Android's 1×1) holds only the 48 dp +1 box; the emoji joins from ~76 dp.
            Column(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                if (item == null) { Text("✨", style = style(pal.text, 22)); return@Column }
                PlusOrUndo(st, item, accent, pal, driving, 32.dp)
                if (LocalSize.current.height >= 76.dp) Text(item.moment.emoji + (if (lab && st.covers[item.id] == null) " sample" else ""), style = style(pal.text, 11), maxLines = 1)
            }
        }
    }
}

class QuickPlusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickPlusWidget()
}

// ---- All moments, compact: one small row per moment (4×2), no covers ----

class MomentsListWidget : GlanceAppWidget() {
    // Exact (review fix): the lines must be counted on the widget's real size; a Responsive bucket can be ~25 dp smaller.
    // Cheap: no covers, one backdrop at the old size.
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetData.load(context)
        provideContent {
            val st by remember { WidgetData.flow(context, initial) }.collectAsState(initial)
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, pal: WPal) {
        val c = LocalContext.current
        val size = LocalSize.current
        val part = DayPart.of(st.now)
        val rowH = WidgetTouch // the +1's 48 dp touch box is the row
        // Review A F1: a real 4×2 is only ~110-130 dp tall, so there the header goes and the moments sit in two columns
        // (from 250 dp wide): four moments at the smallest size, six from ~180 dp.
        val header = size.height >= 150.dp
        val cols = if (size.width >= 250.dp) 2 else 1
        val lines = ((size.height - (if (header) 24.dp else 0.dp) - 8.dp) / rowH).toInt().coerceIn(1, 6)
        val on = Moment.entries.filter { it !in st.settings.ui.offMoments }
        // Review A F3: the big widget's shared Undo, when the title that got the +1 has no row here.
        val undoItem = st.active.firstOrNull { st.undoVisibleFor(it.id) }
        // Like "All moments": switched-off moments have no row, filled moments first when there isn't room for all.
        val fit = lines * cols
        val rows = on.sortedBy { if (st.item(it) == null) 1 else 0 }.take(fit).sortedBy { it.ordinal }
        val sharedUndo = st.undoVisible && (undoItem == null || rows.none { st.item(it)?.id == undoItem.id })
        val shown = if (sharedUndo) rows.take((fit - 1).coerceAtLeast(0)) else rows
        val driving = WidgetLooks.driving(st)
        val goal = st.settings.dailyGoal
        val today = st.snap.momentsToday
        Framed(pal, GlanceModifier.fillMaxSize(), pal.outer - 4.dp, pal.bg) {
            Image(ImageProvider(WidgetSkin.backdrop(c, pal, part)), contentDescription = null, contentScale = if (pal.isClassic) ContentScale.FillBounds else ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
            Box(modifier = GlanceModifier.fillMaxSize().background(if (pal.isClassic) Color(0x59130F1A) else pal.bg.copy(alpha = 0.35f))) {}
            Column(modifier = GlanceModifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp)) {
                if (header) Row(modifier = GlanceModifier.fillMaxWidth().height(24.dp).padding(horizontal = 2.dp).clickable(actionStartActivity(whatNowIntent(c))), verticalAlignment = Alignment.CenterVertically) {
                    Text(part.greeting, style = style(pal.text, 13, true), maxLines = 1)
                    Spacer(GlanceModifier.defaultWeight())
                    Text("🔥 ${st.snap.currentStreak}", style = style(pal.gold, 12, true))
                    Spacer(GlanceModifier.width(8.dp))
                    Text((if (today >= goal) "✓ " else "") + "$today/$goal", style = style(if (today >= goal) (if (pal.isClassic) Color(0xFF7BE495) else pal.good) else pal.muted, 12, true))
                }
                val cells: List<Moment?> = shown + (if (sharedUndo) listOf(null) else emptyList())
                if (cells.isEmpty()) Text("All moments are off", style = style(pal.muted, 12), maxLines = 1)
                cells.chunked(cols).forEach { line ->
                    Row(modifier = GlanceModifier.fillMaxWidth().height(rowH), verticalAlignment = Alignment.CenterVertically) {
                        line.forEachIndexed { i, m ->
                            if (i > 0) Spacer(GlanceModifier.width(8.dp))
                            Box(modifier = GlanceModifier.defaultWeight().fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                                if (m == null) { if (cols == 1) UndoPill(st.settings.undoLabel, pal.primary ?: part.accent) else UndoMini(pal.primary ?: part.accent) } else Cell(st, m, pal, driving, cols == 1)
                            }
                        }
                        if (line.size < cols) { Spacer(GlanceModifier.width(8.dp)); Box(modifier = GlanceModifier.defaultWeight()) {} }
                    }
                }
            }
        }
    }

    /** One moment: its emoji, title and a thin bar, and the +1 (or this title's Undo). */
    @Composable
    private fun Cell(st: WidgetState, m: Moment, pal: WPal, driving: Boolean, wide: Boolean) {
        val c = LocalContext.current
        val item = st.item(m)
        val accent = pal.accent(Color(m.color))
        Row(modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(openItemIntent(c, item?.id))), verticalAlignment = Alignment.CenterVertically) {
            Text(m.emoji, style = style(pal.text, 13))
            Spacer(GlanceModifier.width(if (wide) 8.dp else 4.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(item?.title ?: "Nothing picked", style = style(if (item != null) pal.text else pal.faint, if (wide) 13 else 12, item != null), maxLines = 1)
                if (item != null) Progress.fraction(item)?.let { f ->
                    Spacer(GlanceModifier.height(3.dp))
                    LinearProgressIndicator(progress = f, modifier = GlanceModifier.fillMaxWidth().height(3.dp), color = cp(accent), backgroundColor = cp(pal.track))
                }
            }
            if (item != null) PlusOrUndo(st, item, accent, pal, driving, 26.dp)
        }
    }
}

class MomentsListWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MomentsListWidget()
}

// ---- Streak, compact: the goal ring and the flame (2×1) ----

class StreakMiniWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Single

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetData.load(context)
        provideContent {
            val st by remember { WidgetData.flow(context, initial) }.collectAsState(initial)
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, pal: WPal) {
        val c = LocalContext.current
        val goal = st.settings.dailyGoal
        val today = st.snap.momentsToday
        Framed(pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(whatNowIntent(c))), pal.outer - 6.dp, pal.bg) {
            CompactBackdrop(c, pal, DayPart.of(st.now))
            Row(modifier = GlanceModifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.size(38.dp)) {
                    Image(ImageProvider(Art.ring(c, today, goal, 38, pal)), contentDescription = "Daily goal", modifier = GlanceModifier.fillMaxSize())
                    Text(if (today >= goal) "✓" else "$today/$goal", style = style(pal.text, 10, true))
                }
                Spacer(GlanceModifier.width(8.dp))
                Column {
                    Text("🔥 ${st.snap.currentStreak}" + (if (st.snap.freezeUsedThisWeek) " ❄️" else ""), style = style(pal.gold, 16, true), maxLines = 1)
                    Text("day streak", style = style(pal.muted, 10), maxLines = 1)
                }
            }
        }
    }
}

class StreakMiniWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StreakMiniWidget()
}

// ---- Hero, compact: level, gold and the HP / XP bars, no picture (2×1) ----

class HeroMiniWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Single

    private fun flow(c: Context): Flow<Hero?> =
        combine(c.rpgStore.state, c.repo.snapshot, c.repo.prefs.flow) { st, snap, p -> if (st.cls == null) null else Rpg.hero(snap, st, p.unlocked, p.streakFreeze) }
            .distinctUntilChangedBy { h -> h?.let { listOf(it.level, it.xpThisLevel, it.hp, it.state.gold, it.homeDamaged, it.dayDone, it.state.name, it.cls) } }
            .catch { e -> CrashLog.error(c, "hero mini widget", e); emit(null) }
            .flowOn(Dispatchers.Default)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = runCatching { if (context.rpgStore.state.value.cls == null) null else context.rpgStore.hero() }.onFailure { CrashLog.error(context, "hero mini widget", it) }.getOrNull()
        provideContent {
            val h by remember { flow(context) }.collectAsState(initial)
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(h, WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(h: Hero?, pal: WPal) {
        val c = LocalContext.current
        val open = Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "hero")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).setData(android.net.Uri.parse("hobbies://hero"))
        Framed(pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(open)), pal.outer - 6.dp, pal.bg) {
            CompactBackdrop(c, pal, DayPart.of(java.time.LocalDateTime.now()))
            if (h == null) {
                Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("⚔️ Create your hero", style = style(pal.text, 13, true), maxLines = 1) }
                return@Framed
            }
            val accent = pal.accent(Color(h.cls?.color ?: 0xFFA78BFA))
            Column(modifier = GlanceModifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Lv ${h.level}", style = style(pal.text, 13, true), maxLines = 1)
                    Spacer(GlanceModifier.defaultWeight())
                    Text(if (h.homeDamaged) "🛠️" else if (h.dayDone) "✓" else "", style = style(pal.good, 11, true))
                    Spacer(GlanceModifier.width(6.dp))
                    Text("🪙 ${h.state.gold}", style = style(pal.gold, 11, true), maxLines = 1)
                }
                Spacer(GlanceModifier.height(4.dp))
                LinearProgressIndicator(progress = h.hp / h.maxHp.toFloat(), modifier = GlanceModifier.fillMaxWidth().height(4.dp), color = cp(if (h.hp < 40) pal.hpLow else pal.good), backgroundColor = cp(pal.track))
                Spacer(GlanceModifier.height(3.dp))
                LinearProgressIndicator(progress = h.xpThisLevel / h.xpForNext.toFloat(), modifier = GlanceModifier.fillMaxWidth().height(4.dp), color = cp(accent), backgroundColor = cp(pal.track))
            }
        }
    }
}

class HeroMiniWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HeroMiniWidget()
}

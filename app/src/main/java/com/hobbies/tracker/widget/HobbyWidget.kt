package com.hobbies.tracker.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.Text
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.system.WindDown

/** The big widget: every moment with its cover, progress and a +1 button. */
class HobbyWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(
        setOf(DpSize(180.dp, 110.dp), DpSize(250.dp, 200.dp), DpSize(250.dp, 320.dp), DpSize(320.dp, 420.dp), DpSize(320.dp, 520.dp))
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetData.load(context)
        provideContent {
            val flow = remember { WidgetData.flow(context, initial) }
            val st by flow.collectAsState(initial)
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, WidgetStyle.of(currentState<Preferences>()[WidgetLooks.KEY]), WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, wanted: WidgetStyle, pal: WPal) {
        val c = LocalContext.current
        val size = LocalSize.current
        val part = DayPart.of(st.now)
        val rowH = if (size.height < 380.dp) 60.dp else 70.dp // P7-09a: room for the 48 dp +1 box
        val headerH = 30.dp
        val room = ((size.height - headerH - 24.dp - (if (st.undoVisible) WidgetTouch else 0.dp)) / (rowH + 6.dp)).toInt().coerceIn(1, 6)
        val goal = st.settings.dailyGoal
        val today = st.snap.momentsToday
        // When there isn't room for all six, show the filled moments first.
        // P4-03 (D102): a switched-off moment (Kobo by default) has no row.
        val rows = Moment.entries.filter { it !in st.settings.ui.offMoments }.sortedBy { if (st.item(it) == null) 1 else 0 }.take(room).sortedBy { it.ordinal }
        // P7-07: the pictures this look sends (the shared gradient, and each shown row's cover and blur). Glass sends the
        // same pictures as Cozy, so it never falls back where Cozy draws (review F1/F2).
        val lab = WidgetLooks.isLab(currentState<Preferences>())
        val backdrop = WidgetSkin.backdrop(c, pal, part)
        val pics = listOf(backdrop) + rows.mapNotNull { st.item(it) }.flatMap { listOf(coverOf(c, st, it, lab), blurOf(c, st, it, lab)) }
        val look = WidgetLooks.draw(WidgetKind.ALL, wanted, if (wanted == WidgetStyle.MINIMAL) emptyList() else pics, pics)
        val driving = WidgetLooks.driving(st)
        Framed(pal, GlanceModifier.fillMaxSize(), pal.outer, look.bgOf(pal)) {
            if (look != WidgetStyle.MINIMAL) Image(ImageProvider(backdrop), contentDescription = null, contentScale = if (pal.isClassic) ContentScale.FillBounds else ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
            Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth().height(headerH).clickable(actionStartActivity(whatNowIntent(c))),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(part.greeting, style = style(pal.text, 15, true), maxLines = 1)
                    Spacer(GlanceModifier.defaultWeight())
                    Text("🔥 ${st.snap.currentStreak}" + (if (st.snap.freezeUsedThisWeek) "❄️" else "") + (WidgetWording.tierBadge(st.streakTier)?.let { " " + it.substringBefore(' ') } ?: ""), style = style(pal.gold, 13, true))
                    Spacer(GlanceModifier.width(10.dp))
                    Text((if (today >= goal) "✓ " else "") + "$today/$goal", style = style(if (today >= goal) (if (pal.isClassic) Color(0xFF7BE495) else pal.good) else pal.muted, 13, true))
                }
                if (st.undoVisible) {
                    Row(modifier = GlanceModifier.fillMaxWidth().height(WidgetTouch), verticalAlignment = Alignment.CenterVertically) {
                        UndoPill(st.settings.undoLabel, pal.primary ?: part.accent)
                    }
                }
                Spacer(GlanceModifier.height(4.dp))
                rows.forEachIndexed { n, m ->
                    MomentRow(st, m, rowH, look, driving, lab, pal)
                    if (n < rows.size - 1) Spacer(GlanceModifier.height(6.dp))
                }
            }
        }
    }

    /** A row's cover; on the Hobbies Test Widget lab's previews only, a stand-in for a title without one. */
    private fun coverOf(c: Context, st: WidgetState, it: com.hobbies.tracker.data.Item, lab: Boolean) = st.covers[it.id] ?: WidgetLooks.sampleCover(c, lab)?.first
    private fun blurOf(c: Context, st: WidgetState, it: com.hobbies.tracker.data.Item, lab: Boolean) = st.blurred[it.id] ?: WidgetLooks.sampleCover(c, lab)?.second

    @Composable
    private fun MomentRow(st: WidgetState, m: Moment, rowH: androidx.compose.ui.unit.Dp, look: WidgetStyle, driving: Boolean, lab: Boolean, pal: WPal) {
        val c = LocalContext.current
        val item = st.item(m)
        val accent = pal.accent(Color(m.color))
        val compact = rowH < 64.dp
        val minimal = look == WidgetStyle.MINIMAL
        Framed(
            pal, GlanceModifier.fillMaxWidth().height(rowH).clickable(actionStartActivity(openItemIntent(c, item?.id))), pal.inner,
            when (look) { WidgetStyle.GLASS -> look.panelOf(pal); WidgetStyle.MINIMAL -> if (pal.isClassic) Color(0xFF17121F) else pal.card; else -> pal.card },
        ) {
            val blur = item?.let { blurOf(c, st, it, lab) }
            if (blur != null && !minimal) {
                Image(ImageProvider(blur), contentDescription = null, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
                // Glass: a lighter veil, so the cover's colour shows through the frosted row.
                Box(modifier = GlanceModifier.fillMaxSize().background(if (pal.isClassic) Color(if (look == WidgetStyle.GLASS) 0x80140F1C else 0xC8140F1C) else if (look == WidgetStyle.GLASS) pal.veil.copy(alpha = 0.5f) else pal.veil)) {}
            }
            Row(modifier = GlanceModifier.fillMaxSize().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val coverH = rowH - 12.dp
                val cover = if (minimal) null else item?.let { coverOf(c, st, it, lab) }
                Box(
                    modifier = GlanceModifier.size(coverH * 0.7f, coverH).cornerRadius(pal.cover).background(accent.copy(alpha = 0.25f))
                        .let { if (item != null) it.clickable(coverAction(c, item, st.settings)) else it },
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) Image(ImageProvider(cover), contentDescription = item?.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize().cornerRadius(pal.cover))
                    else Text(m.emoji, style = style(pal.text, 16))
                }
                Spacer(GlanceModifier.width(10.dp))
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text("${m.emoji} ${m.label}".uppercase(), style = style(accent, 11, true), maxLines = 1)
                    Text(item?.title ?: "Nothing picked yet", style = style(if (item != null) pal.text else pal.muted, 14, true), maxLines = 1)
                    if (item != null) {
                        val night = m == Moment.BEDTIME && WindDown.isNight(st.now)
                        val sub = if (night) {
                            val t = st.snap.bedtimeEpisodesTonight
                            val goalEps = st.settings.bedtimeEpisodes
                            if (t >= goalEps) "✓ $t of $goalEps tonight · sleep well" else "Episode ${t + 1} of $goalEps tonight · ${WidgetWording.progress(item)}"
                        } else WidgetWording.line(item) + (item.achievementPct?.let { " · 🏆 $it%" } ?: "")
                        Text(sub, style = style(if (night) accent else pal.muted, 11), maxLines = 1)
                        val f = Progress.fraction(item)
                        if (f != null && !compact) {
                            Spacer(GlanceModifier.height(4.dp))
                            LinearProgressIndicator(progress = f, modifier = GlanceModifier.fillMaxWidth().height(4.dp), color = cp(accent), backgroundColor = cp(pal.track))
                        }
                    }
                }
                // D461: no +1 on the car row while driving.
                if (item != null && WidgetLooks.showPlus(m, driving)) {
                    WidgetLooks.countPlus(true)
                    Spacer(GlanceModifier.width(8.dp))
                    PlusCircle(item, accent, if (compact) 36.dp else 42.dp, ink = pal.onAccent)
                } else if (item != null) WidgetLooks.countPlus(false)
            }
        }
    }
}

class HobbyWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HobbyWidget()
}

object WidgetUpdater {
    suspend fun update(c: Context) {
        val m = GlanceAppWidgetManager(c)
        suspend fun <T : GlanceAppWidget> run(cls: Class<T>, w: () -> GlanceAppWidget) {
            runCatching { if (m.getGlanceIds(cls).isNotEmpty()) w().updateAll(c) }
        }
        run(HobbyWidget::class.java) { HobbyWidget() }
        run(NowWidget::class.java) { NowWidget() }
        run(MomentWidget::class.java) { MomentWidget() }
        run(StreakWidget::class.java) { StreakWidget() }
        run(HeroWidget::class.java) { HeroWidget() }
        run(BlockerWidget::class.java) { BlockerWidget() }
        run(HeroSceneWidget::class.java) { HeroSceneWidget() }
        // D955: the compact widgets.
        run(NowStripWidget::class.java) { NowStripWidget() }
        run(QuickPlusWidget::class.java) { QuickPlusWidget() }
        run(MomentsListWidget::class.java) { MomentsListWidget() }
        run(StreakMiniWidget::class.java) { StreakMiniWidget() }
        run(HeroMiniWidget::class.java) { HeroMiniWidget() }
    }
}

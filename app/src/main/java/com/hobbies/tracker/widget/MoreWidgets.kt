package com.hobbies.tracker.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import androidx.glance.background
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
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.Text
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.HobbiesTheme
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------------------------
// "Now": one big glowing cover that follows your day.
// ---------------------------------------------------------------------------------------------

class NowWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(180.dp, 110.dp), DpSize(250.dp, 110.dp), DpSize(250.dp, 180.dp), DpSize(320.dp, 220.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetData.load(context)
        provideContent {
            val flow = remember { WidgetData.flow(context) }
            val st by flow.collectAsState(initial)
            GlanceTheme { Content(st) }
        }
    }

    @Composable
    private fun Content(st: WidgetState) {
        val c = LocalContext.current
        val size = LocalSize.current
        // Driving (car Bluetooth connected in the last 4 hours): the audiobook comes first.
        val driving = st.settings.driveStart > 0 && System.currentTimeMillis() - st.settings.driveStart < 4 * 3600_000L && st.item(Moment.CAR) != null
        val pick: Suggest.Pick? = if (driving) Suggest.Pick(Moment.CAR, Suggest.reason(Moment.CAR), false)
            // B22 (D76): the same pick as the Continue bar (smart, no questions; or the old one when switched off).
            // P4-03 (D103, DEF-27): no fallback outside the eligible moments; nothing eligible = the empty state below.
            else com.hobbies.tracker.data.WhatNow.quickPick(st.snap.items, st.snap.logs, st.settings, st.now)
        val item = pick?.let { st.item(it.moment) }
        val accent = Color(pick?.moment?.color ?: 0xFFA78BFA)
        val part = DayPart.of(st.now)
        val small = size.height < 150.dp
        Box(
            modifier = GlanceModifier.fillMaxSize().cornerRadius(26.dp).background(WBg)
                .clickable(actionStartActivity(if (item != null) openItemIntent(c, item.id) else whatNowIntent(c))),
        ) {
            val blur = item?.let { st.blurred[it.id] }
            if (blur != null) Image(ImageProvider(blur), contentDescription = null, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
            else Image(ImageProvider(Art.background(part)), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
            Box(modifier = GlanceModifier.fillMaxSize().background(Color(0xB0120E18))) {}
            if (item == null) {
                Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("✨ What now?", style = style(WText, 18, true))
                    Text(pick?.let { "Pick something for ${it.moment.label.lowercase()}" } ?: "Nothing to suggest right now", style = style(WMuted, 12))
                }
                return@Box
            }
            Row(modifier = GlanceModifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val cover = st.covers[item.id]
                val coverH = size.height - 24.dp
                Box(
                    modifier = GlanceModifier.size(coverH * 0.68f, coverH).cornerRadius(16.dp).background(accent.copy(alpha = 0.3f)).clickable(coverAction(c, item, st.settings)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) Image(ImageProvider(cover), contentDescription = item.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize().cornerRadius(16.dp))
                    else Text(item.moment.emoji, style = style(WText, 28))
                }
                Spacer(GlanceModifier.width(14.dp))
                Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${item.moment.emoji} NOW · ${item.moment.label.uppercase()}", style = style(accent, 11, true), maxLines = 1)
                    Text(item.title, style = style(WText, if (small) 15 else 19, true), maxLines = if (small) 1 else 2)
                    Text(Progress.main(item), style = style(WMuted, 12), maxLines = 1)
                    if (!small) {
                        Spacer(GlanceModifier.height(4.dp))
                        Text(pick?.reason ?: "", style = style(WFaint, 11), maxLines = 2)
                    }
                    Progress.fraction(item)?.let { f ->
                        Spacer(GlanceModifier.height(6.dp))
                        LinearProgressIndicator(progress = f, modifier = GlanceModifier.fillMaxWidth().height(5.dp), color = cp(accent), backgroundColor = cp(Color(0x33FFFFFF)))
                    }
                    Spacer(GlanceModifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (st.undoVisible) UndoPill(st.settings.undoLabel, accent)
                        else {
                            PlusCircle(item, accent, if (small) 34.dp else 42.dp)
                            val ext = externalIntent(c, item.moment, st.settings, item.id)
                            if (ext != null) {
                                Spacer(GlanceModifier.width(8.dp))
                                Box(
                                    modifier = GlanceModifier.cornerRadius(20.dp).background(Color(0x33FFFFFF)).clickable(actionStartActivity(ext)).padding(horizontal = 12.dp, vertical = 8.dp),
                                ) { Text(when (item.moment) { Moment.CAR -> "Open Listen"; Moment.BEDTIME -> "Open Nuvio"; else -> "Open Mihon" }, style = style(WText, 12, true)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

class NowWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowWidget()
}

// ---------------------------------------------------------------------------------------------
// One moment, as a small cover tile (e.g. manga next to the Mihon icon).
// ---------------------------------------------------------------------------------------------

class MomentWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(-1)
        val moment = context.repo.prefs.widgetMoment(appWidgetId) ?: Moment.QUICK
        val initial = WidgetData.load(context)
        provideContent {
            val flow = remember { WidgetData.flow(context) }
            val st by flow.collectAsState(initial)
            GlanceTheme { Content(st, moment) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, m: Moment) {
        val c = LocalContext.current
        val item = st.item(m)
        val accent = Color(m.color)
        val size = LocalSize.current
        Box(
            modifier = GlanceModifier.fillMaxSize().cornerRadius(24.dp).background(WCard)
                .clickable(actionStartActivity(item?.let { externalIntent(c, m, st.settings, it.id) } ?: openItemIntent(c, item?.id))),
        ) {
            val cover = item?.let { st.covers[it.id] }
            if (cover != null) Image(ImageProvider(cover), contentDescription = item.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
            else Box(modifier = GlanceModifier.fillMaxSize().background(accent.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) { Text(m.emoji, style = style(WText, 32)) }
            Image(ImageProvider(Art.scrim()), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
            Column(modifier = GlanceModifier.fillMaxSize().padding(10.dp)) {
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = GlanceModifier.cornerRadius(10.dp).background(Color(0x99130F1A)).padding(horizontal = 7.dp, vertical = 3.dp)) {
                        Text(m.emoji, style = style(WText, 12))
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    if (item != null) {
                        // P7-09a: the row keeps its small look; the 48 dp touch box is laid over the corner below.
                        if (st.undoVisible) Box(
                            modifier = GlanceModifier.cornerRadius(14.dp).background(Color(0xCC130F1A)).padding(horizontal = 8.dp, vertical = 5.dp),
                        ) { Text("Undo", style = style(accent, 11, true)) }
                        else PlusCircle(item, accent, 34.dp, clickable = false)
                    }
                }
                Spacer(GlanceModifier.defaultWeight())
                // P4-03 (D102): a tile of a switched-off moment says so (its books are archived, not gone).
                val off = m in st.settings.ui.offMoments
                Text(item?.title ?: if (off) "${m.label} is off" else "Nothing picked", style = style(WText, if (size.width < 140.dp) 12 else 14, true), maxLines = 2)
                if (item != null) {
                    Text(Progress.short(item), style = style(accent, 11, true), maxLines = 1)
                    Progress.fraction(item)?.let { f ->
                        Spacer(GlanceModifier.height(4.dp))
                        LinearProgressIndicator(progress = f, modifier = GlanceModifier.fillMaxWidth().height(3.dp), color = cp(accent), backgroundColor = cp(Color(0x33FFFFFF)))
                    }
                }
            }
            // P7-09a A11Y-2: a 48 dp touch box over the small +1 / Undo in the corner (the tile's top row keeps its size).
            if (item != null) Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
                val spoken = if (st.undoVisible) "Undo the last +1" else com.hobbies.tracker.ui.screens.plusSpoken(item.type.plusLabel, item.title)
                Box(
                    modifier = GlanceModifier.width(if (st.undoVisible) 64.dp else WidgetTouch).height(WidgetTouch)
                        .semantics { contentDescription = spoken }
                        .clickable(if (st.undoVisible) androidx.glance.appwidget.action.actionRunCallback<UndoAction>() else plusAction(item)),
                ) {}
            }
        }
    }
}

class MomentWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MomentWidget()
}

/** Asks which moment a small tile should show. */
class MomentWidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        setContent {
            HobbiesTheme {
                val scope = rememberCoroutineScope()
                val settings by repo.prefs.flow.collectAsState(initial = null)
                val off = settings?.ui?.offMoments ?: emptySet()
                LazyColumn(Modifier.fillMaxSize().background(C.Bg)) {
                    item {
                        androidx.compose.material3.Text("Which moment should this tile show?", color = C.Text, fontSize = 20.sp, modifier = Modifier.fillMaxWidth().padding(20.dp))
                    }
                    // P4-03 (D102): a switched-off moment can't be chosen for a tile (its existing tiles say it is off).
                    items(Moment.entries.toList().filter { it !in off }) { m ->
                        androidx.compose.material3.Text(
                            "${m.emoji}  ${m.label}",
                            color = m.accent, fontSize = 18.sp,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(C.Surface)
                                .clickable {
                                    scope.launch {
                                        repo.prefs.setWidgetMoment(appWidgetId, m)
                                        runCatching {
                                            val gid = GlanceAppWidgetManager(this@MomentWidgetConfigActivity).getGlanceIdBy(appWidgetId)
                                            MomentWidget().update(this@MomentWidgetConfigActivity, gid)
                                        }
                                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                                        finish()
                                    }
                                }.padding(18.dp),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Slim streak bar: goal ring, flame and the week as glowing dots.
// ---------------------------------------------------------------------------------------------

class StreakWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 50.dp), DpSize(250.dp, 50.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetData.load(context)
        provideContent {
            val flow = remember { WidgetData.flow(context) }
            val st by flow.collectAsState(initial)
            GlanceTheme { Content(st) }
        }
    }

    @Composable
    private fun Content(st: WidgetState) {
        val c = LocalContext.current
        val size = LocalSize.current
        val goal = st.settings.dailyGoal
        val today = st.snap.momentsToday
        val part = DayPart.of(st.now)
        Box(modifier = GlanceModifier.fillMaxSize().cornerRadius(24.dp).background(WBg).clickable(actionStartActivity(whatNowIntent(c)))) {
            Image(ImageProvider(Art.background(part, 240, 60)), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
            Row(modifier = GlanceModifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.size(44.dp)) {
                    Image(ImageProvider(Art.ring(c, today, goal)), contentDescription = "Daily goal", modifier = GlanceModifier.fillMaxSize())
                    Text(if (today >= goal) "✓" else "$today/$goal", style = style(WText, 11, true))
                }
                Spacer(GlanceModifier.width(10.dp))
                Column {
                    Text("🔥 ${st.snap.currentStreak}", style = style(WAmber, 17, true))
                    Text(if (st.snap.freezeUsedThisWeek) "❄️ freeze used" else "day streak", style = style(WMuted, 11))
                }
                if (size.width >= 240.dp) {
                    Spacer(GlanceModifier.width(12.dp))
                    Image(ImageProvider(Art.week(c, st.snap)), contentDescription = "This week", contentScale = ContentScale.Fit, modifier = GlanceModifier.defaultWeight().height(34.dp))
                }
            }
        }
    }
}

class StreakWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StreakWidget()
}

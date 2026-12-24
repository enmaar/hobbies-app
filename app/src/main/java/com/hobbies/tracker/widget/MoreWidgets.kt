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
import androidx.compose.runtime.setValue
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
import androidx.glance.currentState
import androidx.datastore.preferences.core.Preferences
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
            val flow = remember { WidgetData.flow(context, initial) }
            val st by flow.collectAsState(initial)
            // P7-07 (D282/D283): this widget's own look; Cozy dark when it has none.
            val p = currentState<Preferences>()
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, WidgetStyle.of(p[WidgetLooks.KEY]), WidgetLooks.isLab(p), WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, wanted: WidgetStyle, lab: Boolean, pal: WPal) {
        val c = LocalContext.current
        val size = LocalSize.current
        // Driving (car Bluetooth connected in the last 4 hours): the audiobook comes first.
        val driving = WidgetLooks.driving(st)
        val pick: Suggest.Pick? = if (driving) Suggest.Pick(Moment.CAR, Suggest.reason(Moment.CAR), false)
            // B22 (D76): the same pick as the Continue bar (smart, no questions; or the old one when switched off).
            // P4-03 (D103, DEF-27): no fallback outside the eligible moments; nothing eligible = the empty state below.
            else com.hobbies.tracker.data.WhatNow.quickPick(st.snap.items, st.snap.logs, st.settings, st.now)
        val item = pick?.let { st.item(it.moment) }
        val accent = pal.accent(Color(pick?.moment?.color ?: 0xFFA78BFA))
        val part = DayPart.of(st.now)
        val small = size.height < 150.dp
        // Hobbies Test lab previews only: a stand-in painting for a title without a cover (labelled "sample art").
        val stand = if (item != null && st.covers[item.id] == null) WidgetLooks.sampleCover(c, lab) else null
        val coverPic = item?.let { st.covers[it.id] } ?: stand?.first
        val blurPic = item?.let { st.blurred[it.id] } ?: stand?.second
        // The pictures the wanted look sends; over the cap an opt-in look draws the flat card (design §3).
        val backdrop = WidgetSkin.backdrop(c, pal, part)
        val cozyPics = listOf(blurPic ?: backdrop, coverPic)
        val look = WidgetLooks.draw(WidgetKind.NOW, wanted, when (wanted) {
            WidgetStyle.COZY, WidgetStyle.GLASS -> cozyPics
            WidgetStyle.COVER -> listOf(coverPic, WidgetLooks.scrim())
            WidgetStyle.MINIMAL -> emptyList()
        }, cozyPics)
        val text = look.textOf(pal); val muted = look.mutedOf(pal)
        Framed(
            pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(if (item != null) openItemIntent(c, item.id) else whatNowIntent(c))),
            if (look == WidgetStyle.MINIMAL) pal.outer - 6.dp else pal.outer, look.bgOf(pal),
        ) {
            when (look) {
                WidgetStyle.COZY -> {
                    Image(ImageProvider(blurPic ?: backdrop), contentDescription = null, contentScale = if (blurPic != null || !pal.isClassic) ContentScale.Crop else ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
                    Box(modifier = GlanceModifier.fillMaxSize().background(look.panelOf(pal))) {}
                }
                WidgetStyle.GLASS -> {
                    Image(ImageProvider(blurPic ?: backdrop), contentDescription = null, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
                    Box(modifier = GlanceModifier.fillMaxSize().background(if (pal.isClassic) Color(0x40120E18) else pal.bg.copy(alpha = 0.25f))) {}
                }
                WidgetStyle.COVER -> {
                    if (coverPic != null) Image(ImageProvider(coverPic), contentDescription = item?.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
                    else Box(modifier = GlanceModifier.fillMaxSize().background(accent.copy(alpha = 0.35f))) {}
                    Image(ImageProvider(WidgetLooks.scrim()), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
                }
                WidgetStyle.MINIMAL -> {}
            }
            if (item == null) {
                Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("✨ What now?", style = style(text, 18, true))
                    Text(pick?.let { "Pick something for ${it.moment.label.lowercase()}" } ?: "Nothing to suggest right now", style = style(muted, 12))
                }
                return@Framed
            }
            val plus = WidgetLooks.showPlus(item.moment, driving)
            WidgetLooks.countPlus(plus)
            val sample = stand != null && look != WidgetStyle.MINIMAL
            if (look == WidgetStyle.COVER) {
                Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.Bottom) {
                    Text("${item.moment.emoji} NOW · ${item.moment.label.uppercase()}" + (if (sample) " · sample art" else ""), style = style(accent, 11, true), maxLines = 1)
                    Text(item.title, style = style(text, if (small) 15 else 18, true), maxLines = 1)
                    Text(WidgetWording.line(item), style = style(muted, 12), maxLines = 1)
                    Spacer(GlanceModifier.height(4.dp))
                    NowActions(st, item, accent, plus, small, text, pal)
                }
                return@Framed
            }
            Row(modifier = GlanceModifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (look != WidgetStyle.MINIMAL) {
                    val coverH = size.height - 24.dp
                    Box(
                        modifier = GlanceModifier.size(coverH * 0.68f, coverH).cornerRadius(if (pal.isClassic) 16.dp else pal.inner).background(accent.copy(alpha = 0.3f)).clickable(coverAction(c, item, st.settings)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (coverPic != null) Image(ImageProvider(coverPic), contentDescription = item.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize().cornerRadius(if (pal.isClassic) 16.dp else pal.inner))
                        else Text(item.moment.emoji, style = style(pal.text, 28))
                    }
                    Spacer(GlanceModifier.width(14.dp))
                }
                val panel = if (look == WidgetStyle.GLASS) GlanceModifier.cornerRadius(pal.inner).background(look.panelOf(pal)).padding(horizontal = 10.dp, vertical = 6.dp) else GlanceModifier
                Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight().then(panel), verticalAlignment = Alignment.CenterVertically) {
                    Text("${item.moment.emoji} NOW · ${item.moment.label.uppercase()}" + (if (sample) " · sample art" else ""), style = style(if (look == WidgetStyle.MINIMAL) muted else accent, 11, true), maxLines = 1)
                    Text(item.title, style = style(text, if (small) 15 else 19, true), maxLines = if (small) 1 else 2)
                    Text(WidgetWording.line(item), style = style(muted, 12), maxLines = 1)
                    if (!small) {
                        Spacer(GlanceModifier.height(4.dp))
                        // D560 (P7-07 review low): where the number comes from ("measured by Steam"), when an app measured it.
                        Text(listOfNotNull(WidgetWording.source(item), pick?.reason?.takeIf { it.isNotBlank() }).joinToString(" · "),
                            style = style(if (look == WidgetStyle.COZY) pal.faint else muted, 11), maxLines = 2)
                    }
                    Progress.fraction(item)?.let { f ->
                        Spacer(GlanceModifier.height(6.dp))
                        LinearProgressIndicator(progress = f, modifier = GlanceModifier.fillMaxWidth().height(if (look == WidgetStyle.MINIMAL) 3.dp else 5.dp), color = cp(accent), backgroundColor = cp(pal.track))
                    }
                    Spacer(GlanceModifier.height(8.dp))
                    NowActions(st, item, accent, plus, small, text, pal)
                }
            }
        }
    }

    /** +1 (not for the car pick while driving, D461) or Undo, and the Open Listen / Mihon / Nuvio button. */
    @Composable
    private fun NowActions(st: WidgetState, item: com.hobbies.tracker.data.Item, accent: Color, plus: Boolean, small: Boolean, text: Color, pal: WPal) {
        val c = LocalContext.current
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (st.undoVisibleFor(item.id)) UndoPill(st.settings.undoLabel, accent)
            else {
                if (plus) PlusCircle(item, accent, if (small) 34.dp else 42.dp, ink = pal.onAccent)
                val ext = externalIntent(c, item.moment, st.settings, item.id)
                if (ext != null) {
                    if (plus) Spacer(GlanceModifier.width(8.dp))
                    Box(
                        modifier = GlanceModifier.cornerRadius(20.dp).background(if (pal.isClassic) Color(0x33FFFFFF) else pal.text.copy(alpha = 0.14f)).clickable(actionStartActivity(ext)).padding(horizontal = 12.dp, vertical = 8.dp),
                    ) { Text(when (item.moment) { Moment.CAR -> "Open Listen"; Moment.BEDTIME -> "Open Nuvio"; else -> "Open Mihon" }, style = style(text, 12, true)) }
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
        val chosen = context.repo.prefs.widgetMoment(appWidgetId)
        val initial = WidgetData.load(context)
        provideContent {
            val flow = remember { WidgetData.flow(context, initial) }
            val st by flow.collectAsState(initial)
            val p = currentState<Preferences>()
            val lab = WidgetLooks.isLab(p)
            // Hobbies Test Widget lab previews have no chosen moment: they show the first moment with a pick.
            val moment = chosen ?: (if (lab) Moment.entries.firstOrNull { st.item(it) != null } else null) ?: Moment.QUICK
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, moment, WidgetStyle.of(p[WidgetLooks.KEY]), lab, WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, m: Moment, wanted: WidgetStyle, lab: Boolean, pal: WPal) {
        val c = LocalContext.current
        val item = st.item(m)
        val accent = pal.accent(Color(m.color))
        val size = LocalSize.current
        val stand = if (item != null && st.covers[item.id] == null) WidgetLooks.sampleCover(c, lab) else null
        val cover = item?.let { st.covers[it.id] } ?: stand?.first
        val blur = item?.let { st.blurred[it.id] } ?: stand?.second
        val cozyPics = listOf(cover, WidgetLooks.scrim())
        val look = WidgetLooks.draw(WidgetKind.MOMENT, wanted, when (wanted) {
            WidgetStyle.GLASS -> listOf(blur)
            WidgetStyle.MINIMAL -> emptyList()
            else -> cozyPics
        }, cozyPics)
        val text = look.textOf(pal)
        // D461: no +1 on the car tile while driving (Undo still shows after a +1).
        val plus = item != null && WidgetLooks.showPlus(m, WidgetLooks.driving(st))
        if (item != null) WidgetLooks.countPlus(plus)
        Framed(
            pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(item?.let { externalIntent(c, m, st.settings, it.id) } ?: openItemIntent(c, item?.id))),
            if (look == WidgetStyle.MINIMAL) pal.outer - 6.dp else pal.outer - 2.dp, if (look == WidgetStyle.MINIMAL) look.bgOf(pal) else pal.card,
        ) {
            when (look) {
                WidgetStyle.GLASS -> {
                    if (blur != null) Image(ImageProvider(blur), contentDescription = null, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
                    else Box(modifier = GlanceModifier.fillMaxSize().background(accent.copy(alpha = 0.25f))) {}
                    Box(modifier = GlanceModifier.fillMaxSize().background(if (pal.isClassic) Color(0x40120E18) else pal.bg.copy(alpha = 0.25f))) {}
                }
                WidgetStyle.MINIMAL -> {}
                else -> {
                    if (cover != null) Image(ImageProvider(cover), contentDescription = item?.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
                    else Box(modifier = GlanceModifier.fillMaxSize().background(accent.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) { Text(m.emoji, style = style(pal.text, 32)) }
                    Image(ImageProvider(WidgetLooks.scrim()), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
                }
            }
            Column(modifier = GlanceModifier.fillMaxSize().padding(10.dp)) {
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = GlanceModifier.cornerRadius(10.dp).background(pal.chip).padding(horizontal = 7.dp, vertical = 3.dp)) {
                        Text(m.emoji + (if (stand != null && look != WidgetStyle.MINIMAL) " sample art" else ""), style = style(pal.text, 12))
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    if (item != null) {
                        // P7-09a: the row keeps its small look; the 48 dp touch box is laid over the corner below.
                        if (st.undoVisibleFor(item.id)) Box(
                            modifier = GlanceModifier.cornerRadius(14.dp).background(if (pal.isClassic) Color(0xCC130F1A) else pal.bg.copy(alpha = 0.8f)).padding(horizontal = 8.dp, vertical = 5.dp),
                        ) { Text("Undo", style = style(accent, 11, true)) }
                        else if (plus) PlusCircle(item, accent, 34.dp, clickable = false, ink = pal.onAccent)
                    }
                }
                Spacer(GlanceModifier.defaultWeight())
                // P4-03 (D102): a tile of a switched-off moment says so (its books are archived, not gone).
                val off = m in st.settings.ui.offMoments
                val panel = if (look == WidgetStyle.GLASS) GlanceModifier.fillMaxWidth().cornerRadius(14.dp).background(look.panelOf(pal)).padding(horizontal = 8.dp, vertical = 5.dp) else GlanceModifier.fillMaxWidth()
                Column(modifier = panel) {
                    Text(item?.title ?: if (off) "${m.label} is off" else "Nothing picked", style = style(text, if (size.width < 140.dp) 12 else 14, true), maxLines = 2)
                    if (item != null) {
                        // How far along and the time left, on up to two lines (a tile is narrow).
                        Text(WidgetWording.line(item), style = style(if (look == WidgetStyle.MINIMAL) look.mutedOf(pal) else accent, 11, true), maxLines = 2)
                        Progress.fraction(item)?.let { f ->
                            Spacer(GlanceModifier.height(4.dp))
                            LinearProgressIndicator(progress = f, modifier = GlanceModifier.fillMaxWidth().height(3.dp), color = cp(accent), backgroundColor = cp(pal.track))
                        }
                    }
                }
            }
            // P7-09a A11Y-2: a 48 dp touch box over the small +1 / Undo in the corner (the tile's top row keeps its size).
            val undoHere = item != null && st.undoVisibleFor(item.id)
            if (item != null && (plus || undoHere)) Box(modifier = GlanceModifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
                val spoken = if (undoHere) "Undo the last +1" else com.hobbies.tracker.ui.screens.plusSpoken(item.type.plusLabel, item.title)
                Box(
                    modifier = GlanceModifier.width(if (undoHere) 64.dp else WidgetTouch).height(WidgetTouch)
                        .semantics { contentDescription = spoken }
                        .clickable(if (undoHere) androidx.glance.appwidget.action.actionRunCallback<UndoAction>() else plusAction(item)),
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
    private fun isOwnMomentWidget(id: Int): Boolean = runCatching {
        AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider == android.content.ComponentName(this, MomentWidgetReceiver::class.java)
    }.getOrDefault(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        // P7-09f (D718): this screen is open to the launcher, so other apps can start it too: only a "One moment" widget
        // of this app is set up here; any other or made-up widget number closes it at once with nothing saved.
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID || !isOwnMomentWidget(appWidgetId)) { finish(); return }
        setContent {
            HobbiesTheme {
                val scope = rememberCoroutineScope()
                val settings by repo.prefs.flow.collectAsState(initial = null)
                val off = settings?.ui?.offMoments ?: emptySet()
                // P7-07 (D462): this tile's look, saved together with the moment (Cozy dark unless changed).
                // Null until the tile's current look is read: a quick tap then keeps it (review nit), never resets it to Cozy.
                var look by remember { mutableStateOf<WidgetStyle?>(null) }
                androidx.compose.runtime.LaunchedEffect(appWidgetId) { look = look ?: WidgetLooks.get(this@MomentWidgetConfigActivity, appWidgetId) }
                LazyColumn(Modifier.fillMaxSize().background(C.Bg)) {
                    item {
                        androidx.compose.material3.Text("Which moment should this tile show?", color = C.Text, fontSize = 20.sp, modifier = Modifier.fillMaxWidth().padding(20.dp))
                    }
                    item {
                        androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = 16.dp)) {
                            LookChoices("Look", WidgetKind.MOMENT, look ?: WidgetStyle.DEFAULT) { look = it }
                        }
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
                                        look?.let { WidgetLooks.set(this@MomentWidgetConfigActivity, appWidgetId, it) }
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
        val goal = st.settings.dailyGoal
        val today = st.snap.momentsToday
        val part = DayPart.of(st.now)
        val bg = if (wanted == WidgetStyle.MINIMAL) null else WidgetSkin.backdrop(c, pal, part, 240, 60)
        val look = WidgetLooks.draw(WidgetKind.STREAK, wanted, listOf(bg), listOf(bg))
        Framed(pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(whatNowIntent(c))), pal.outer - 2.dp, look.bgOf(pal)) {
            if (bg != null && look != WidgetStyle.MINIMAL) Image(ImageProvider(bg), contentDescription = null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
            if (look == WidgetStyle.GLASS) Box(modifier = GlanceModifier.fillMaxSize().background(look.panelOf(pal))) {}
            Row(modifier = GlanceModifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.Center, modifier = GlanceModifier.size(44.dp)) {
                    Image(ImageProvider(Art.ring(c, today, goal, pal = pal)), contentDescription = "Daily goal", modifier = GlanceModifier.fillMaxSize())
                    Text(if (today >= goal) "✓" else "$today/$goal", style = style(pal.text, 11, true))
                }
                Spacer(GlanceModifier.width(10.dp))
                Column {
                    Text("🔥 ${st.snap.currentStreak}", style = style(pal.gold, 17, true))
                    // P7-07 (I12): the streak tier from the snapshot; a newer rule version shows only "day streak".
                    Text(if (st.snap.freezeUsedThisWeek) "❄️ freeze used" else WidgetWording.tierBadge(st.streakTier) ?: "day streak", style = style(look.mutedOf(pal), 11))
                }
                if (size.width >= 240.dp) {
                    Spacer(GlanceModifier.width(12.dp))
                    Image(ImageProvider(Art.week(c, st.snap, pal = pal)), contentDescription = "This week", contentScale = ContentScale.Fit, modifier = GlanceModifier.defaultWeight().height(34.dp))
                }
            }
        }
    }
}

class StreakWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StreakWidget()
}

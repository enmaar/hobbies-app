package com.hobbies.tracker.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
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
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.DayWins
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.HeroArt
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * P7-07 proof (design `reports/P7-07-08_design.md` §3, D282/D283): two lab widgets that show the four looks and the
 * hero-only scene with day and night. **Hobbies Test only**: their receivers are declared only in the debug manifest
 * (`app/src/debug/AndroidManifest.xml`), so the real app can neither add nor show them, and both draw nothing but a note
 * when [allowed] is false. The live widgets are unchanged.
 *
 * Reader only: no save, sync, ID, reward or backup change; no network, no picture generation (AM-02). The look lives in
 * Glance's own per-widget state (device-local, D282), never in the backup. +1 and Undo reuse the live widgets' actions
 * ([PlusOneAction], [UndoAction]), so a widget +1 is exactly an in-app +1.
 */
object WidgetLab {
    val allowed: Boolean get() = BuildConfig.IS_TEST

    /** Per widget instance (Glance state, D282). */
    val STYLE = stringPreferencesKey("p707_style")
    /** Hero scene lab only: "dawn" | "day" | "dusk" | "night", or empty = follow the clock. */
    val SKY = stringPreferencesKey("p707_sky")

    /** Two sizes, like a 2×2 and a 4×2 launcher cell (B46-T01). */
    val SMALL = DpSize(140.dp, 140.dp)
    val WIDE = DpSize(280.dp, 140.dp)
    val SKIES = listOf("dawn", "day", "dusk", "night")

    // In-memory evidence for the Hobbies Test hook (P707Hooks); nothing here is saved.
    val renders = ConcurrentHashMap<String, Int>()
    val payload = ConcurrentHashMap<String, Long>()
    val heroSkies = ConcurrentHashMap<String, Int>()
    @Volatile var heroPayload = 0L
    @Volatile var fallbacks = 0
    @Volatile var plusShown = 0
    @Volatile var plusHidden = 0
    @Volatile var lastError = "none"

    /** Hobbies Test hook only (`test_p707 cap:<bytes>`): a lower cap, to prove the flat fallback really runs (review F2). */
    @Volatile var capOverride: Int? = null
    fun fits(bytes: Long): Boolean = capOverride?.let { bytes in 0..it.toLong() } ?: WidgetPayload.fits(bytes)

    /** Design §3: no +1 on the car pick while driving (the phone is in the car); everything else keeps it. */
    fun showPlus(moment: Moment, driving: Boolean): Boolean = !(moment == Moment.CAR && driving)

    /** Bytes of the distinct pictures in one update (RemoteViews sends one copy of a picture used in several sizes). */
    fun distinctBytes(pics: List<Bitmap?>): Long {
        val seen = Collections.newSetFromMap(IdentityHashMap<Bitmap, Boolean>())
        return pics.filterNotNull().filter { seen.add(it) }.sumOf { it.allocationByteCount.toLong() }
    }

    /** One gradient per time of day, shared by every lab widget (the same picture is sent once). */
    private val gradients = ConcurrentHashMap<DayPart, Bitmap>()
    fun gradient(part: DayPart): Bitmap = gradients.getOrPut(part) { Art.background(part) }
    private var scrimPic: Bitmap? = null
    fun scrim(): Bitmap = scrimPic ?: Art.scrim().also { scrimPic = it }

    /**
     * Hobbies Test only: a stand-in cover (a P4-10 lab painting from the debug assets, 150×225 like a cached cover) for a
     * title without one, so Glass and Cover can be judged on the emulator. Real covers always win; the real app has no
     * such asset and never calls this ([allowed] is false there).
     */
    private const val SAMPLE = "lab/p4-10/rich-boss-1-pristine.webp"
    @Volatile private var sample: Pair<Bitmap, Bitmap>? = null
    @Volatile var sampleUsed = false
    fun sampleCover(c: Context): Pair<Bitmap, Bitmap>? {
        if (!allowed) return null
        sample?.let { return it }
        return runCatching {
            val src = c.assets.open(SAMPLE).use { android.graphics.BitmapFactory.decodeStream(it) } ?: return null
            val cover = Bitmap.createScaledBitmap(src, 150, 225, true)
            (cover to CoverCache.blur(cover)).also { sample = it }
        }.getOrNull()
    }

    fun reset() {
        sampleUsed = false
        renders.clear(); payload.clear(); heroSkies.clear(); heroPayload = 0; fallbacks = 0; plusShown = 0; plusHidden = 0; lastError = "none"
    }
}

/** The style chip's tap: this widget's next look (only this instance changes, D282). */
class CycleStyleAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (!WidgetLab.allowed) return
        updateAppWidgetState(context, glanceId) { it[WidgetLab.STYLE] = WidgetStyle.next(WidgetStyle.of(it[WidgetLab.STYLE])).key }
        StyleLabWidget().update(context, glanceId)
    }
}

@Composable
private fun NotAvailable() {
    Box(modifier = GlanceModifier.fillMaxSize().cornerRadius(24.dp).background(WBg), contentAlignment = Alignment.Center) {
        Text("Hobbies Test only", style = style(WMuted, 12))
    }
}

// ---------------------------------------------------------------------------------------------
// Style lab: the "Now" card in one of the four looks.
// ---------------------------------------------------------------------------------------------

class StyleLabWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(WidgetLab.SMALL, WidgetLab.WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (!WidgetLab.allowed) { provideContent { NotAvailable() }; return }
        val initial = WidgetData.load(context)
        provideContent {
            val flow = remember { WidgetData.flow(context) }
            val st by flow.collectAsState(initial)
            val look = WidgetStyle.of(currentState<Preferences>()[WidgetLab.STYLE])
            GlanceTheme { Content(st, look) }
        }
    }

    @Composable
    private fun Content(st: WidgetState, look: WidgetStyle) {
        val c = LocalContext.current
        val small = LocalSize.current.width < 200.dp
        val driving = st.settings.driveStart > 0 && System.currentTimeMillis() - st.settings.driveStart < 4 * 3600_000L && st.item(Moment.CAR) != null
        val pick = if (driving) Moment.CAR
            else com.hobbies.tracker.data.WhatNow.quickPick(st.snap.items, st.snap.logs, st.settings, st.now)?.moment
        val item: Item? = pick?.let { st.item(it) }
        val accent = Color(pick?.color ?: 0xFFA78BFA)
        val part = DayPart.of(st.now)
        val own = item?.let { st.covers[it.id] }
        val stand = if (item != null && own == null) WidgetLab.sampleCover(c) else null
        if (stand != null) WidgetLab.sampleUsed = true
        val coverAny = own ?: stand?.first
        val blurredAny = item?.let { st.blurred[it.id] } ?: stand?.second

        // The pictures this look wants; over the payload cap it falls back to the flat card (design §3).
        val wanted = buildList {
            if (WidgetStyle.Pic.GRADIENT in look.bitmaps) add(WidgetLab.gradient(part))
            if (WidgetStyle.Pic.BLUR in look.bitmaps) add(blurredAny ?: WidgetLab.gradient(part))
            if (WidgetStyle.Pic.COVER in look.bitmaps) add(coverAny)
            if (WidgetStyle.Pic.SCRIM in look.bitmaps) add(WidgetLab.scrim())
        }
        val bytes = WidgetLab.distinctBytes(wanted)
        val flat = !WidgetLab.fits(bytes)
        WidgetLab.renders.merge(look.key, 1, Int::plus)
        WidgetLab.payload.merge(look.key, if (flat) 0L else bytes, ::maxOf)
        if (flat) WidgetLab.fallbacks++
        // Over the cap: no picture at all is sent (flat card; review F2).
        val cover = if (flat) null else coverAny
        val blurred = if (flat) null else blurredAny
        val sample = stand != null && !flat

        val text = Color(look.text); val muted = Color(look.muted)
        val open = actionStartActivity(if (item != null) openItemIntent(c, item.id) else whatNowIntent(c))
        Box(modifier = GlanceModifier.fillMaxSize().cornerRadius(if (look == WidgetStyle.MINIMAL) 20.dp else 26.dp).background(Color(look.bg)).clickable(open)) {
            if (!flat) when (look) {
                WidgetStyle.COZY -> {
                    Image(ImageProvider(WidgetLab.gradient(part)), null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
                    Box(modifier = GlanceModifier.fillMaxSize().background(Color(look.panel))) {}
                }
                WidgetStyle.GLASS -> {
                    Image(ImageProvider(blurred ?: WidgetLab.gradient(part)), null, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
                    Box(modifier = GlanceModifier.fillMaxSize().background(Color(0x40120E18))) {}
                }
                WidgetStyle.COVER -> {
                    if (cover != null) Image(ImageProvider(cover), item?.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
                    else Box(modifier = GlanceModifier.fillMaxSize().background(accent.copy(alpha = 0.35f))) {}
                    Image(ImageProvider(WidgetLab.scrim()), null, contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize())
                }
                WidgetStyle.MINIMAL -> {}
            }
            if (item == null) {
                Column(modifier = GlanceModifier.fillMaxSize().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("✨ What now?", style = style(text, 16, true))
                    Text("Nothing to suggest right now", style = style(muted, 11), maxLines = 2)
                    Spacer(GlanceModifier.height(6.dp))
                    StyleChip(look, muted)
                }
                return@Box
            }
            val plus = WidgetLab.showPlus(item.moment, driving)
            if (plus) WidgetLab.plusShown++ else WidgetLab.plusHidden++
            when {
                look == WidgetStyle.COVER || small -> CompactBody(st, item, look, accent, text, muted, plus, small, sample)
                else -> WideBody(st, item, look, accent, text, muted, plus, cover, sample)
            }
        }
    }

    @Composable
    /** [sample]: the picture is the Hobbies Test stand-in, not the title's cover; the chip says so (review F3). */
    private fun StyleChip(look: WidgetStyle, muted: Color, sample: Boolean = false) {
        Box(modifier = GlanceModifier.cornerRadius(10.dp).background(Color(0x33FFFFFF)).clickable(actionRunCallback<CycleStyleAction>()).padding(horizontal = 8.dp, vertical = 3.dp)) {
            Text(look.label + (if (sample) " · sample art" else "") + " ⟳", style = style(muted, 10, true), maxLines = 1)
        }
    }

    @Composable
    private fun Actions(st: WidgetState, item: Item, accent: Color, plus: Boolean, small: Boolean) {
        if (st.undoVisible) UndoPill(st.settings.undoLabel, accent)
        else if (plus) PlusCircle(item, accent, if (small) 30.dp else 32.dp)
    }

    @Composable
    private fun WideBody(st: WidgetState, item: Item, look: WidgetStyle, accent: Color, text: Color, muted: Color, plus: Boolean, cover: Bitmap?, sample: Boolean) {
        val c = LocalContext.current
        Row(modifier = GlanceModifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (look != WidgetStyle.MINIMAL) {
                Box(
                    modifier = GlanceModifier.size(78.dp, 116.dp).cornerRadius(14.dp).background(accent.copy(alpha = 0.3f)).clickable(coverAction(c, item, st.settings)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) Image(ImageProvider(cover), item.title, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize().cornerRadius(14.dp))
                    else Text(item.moment.emoji, style = style(WText, 26))
                }
                Spacer(GlanceModifier.width(12.dp))
            }
            val panel = if (look == WidgetStyle.GLASS) GlanceModifier.cornerRadius(18.dp).background(Color(look.panel)).padding(horizontal = 10.dp, vertical = 6.dp) else GlanceModifier
            Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight().then(panel), verticalAlignment = Alignment.CenterVertically) {
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${item.moment.emoji} ${item.moment.label.uppercase()}", style = style(if (look == WidgetStyle.MINIMAL) muted else accent, 10, true), maxLines = 1, modifier = GlanceModifier.defaultWeight())
                    StyleChip(look, muted, sample)
                }
                Text(item.title, style = style(text, 16, true), maxLines = 1)
                Text(WidgetWording.progress(item), style = style(muted, 12), maxLines = 1)
                val sub = listOfNotNull(WidgetWording.left(item), WidgetWording.source(item)).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = style(muted, 10), maxLines = 1)
                com.hobbies.tracker.data.Progress.fraction(item)?.let { f ->
                    Spacer(GlanceModifier.height(5.dp))
                    LinearProgressIndicator(progress = f, modifier = GlanceModifier.fillMaxWidth().height(if (look == WidgetStyle.MINIMAL) 3.dp else 5.dp), color = cp(accent), backgroundColor = cp(Color(0x33FFFFFF)))
                }
                Spacer(GlanceModifier.height(4.dp))
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(WidgetWording.streak(st.streakTier), style = style(muted, 10, true), maxLines = 1, modifier = GlanceModifier.defaultWeight())
                    Actions(st, item, accent, plus, small = false)
                }
            }
        }
    }

    @Composable
    private fun CompactBody(st: WidgetState, item: Item, look: WidgetStyle, accent: Color, text: Color, muted: Color, plus: Boolean, small: Boolean, sample: Boolean) {
        Column(modifier = GlanceModifier.fillMaxSize().padding(11.dp)) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(item.moment.emoji, style = style(text, 12), modifier = GlanceModifier.defaultWeight())
                StyleChip(look, muted, sample)
            }
            Spacer(GlanceModifier.defaultWeight())
            Text(item.title, style = style(text, if (small) 13 else 16, true), maxLines = if (small) 2 else 1)
            Text(WidgetWording.progress(item), style = style(muted, 11), maxLines = 1)
            if (!small) WidgetWording.left(item)?.let { Text(it, style = style(muted, 10), maxLines = 1) }
            Spacer(GlanceModifier.height(5.dp))
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(WidgetWording.streak(st.streakTier), style = style(muted, 10, true), maxLines = 1, modifier = GlanceModifier.defaultWeight())
                Actions(st, item, accent, plus, small)
            }
        }
    }
}

class StyleLabWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StyleLabWidget()
}

// ---------------------------------------------------------------------------------------------
// Hero scene lab: only the painted hero scene, by time of day, with the streak; tap opens Hero.
// ---------------------------------------------------------------------------------------------

data class HeroLabState(val hero: Hero?, val art: Bitmap?, val sky: String, val streak: DayWins.StreakTier)

class HeroSceneLabWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Single

    private fun build(c: Context, hero: Hero?, sky: String, streak: DayWins.StreakTier): HeroLabState {
        if (hero?.cls == null) return HeroLabState(null, null, sky, streak)
        return runCatching { HeroLabState(hero, HeroArt.render(c, com.hobbies.tracker.rpg.Wardrobe.dressed(hero), 432, 240, null, sky = sky), sky, streak) }
            .getOrElse { WidgetLab.lastError = it.javaClass.simpleName; CrashLog.error(c, "hero scene lab", it); HeroLabState(hero, null, sky, streak) }
    }

    private fun skyOf(fixed: String): String = fixed.takeIf { it in WidgetLab.SKIES } ?: HeroArt.currentSky()

    /** Redraws on a hero or streak change and when the time of day changes (checked every 5 min; same rule as the Hero widget). */
    private fun flow(c: Context, fixed: String): Flow<HeroLabState> {
        val ticker = kotlinx.coroutines.flow.flow { while (true) { emit(skyOf(fixed)); kotlinx.coroutines.delay(5 * 60_000L) } }
        return combine(c.rpgStore.state, c.repo.snapshot, c.repo.prefs.flow, ticker) { st, snap, p, sky ->
            Triple(if (st.cls == null) null else Rpg.hero(snap, st, p.unlocked, p.streakFreeze), sky, DayWins.tier(snap.currentStreak))
        }
            .distinctUntilChangedBy { (h, sky, t) -> Triple(sky, t, h?.let { listOf(it.level, it.state.home, it.state.wardrobe.shown, it.weaponTier, it.armorTier, it.homeDamaged, it.state.name, it.cls) }) }
            .map { (h, sky, t) -> build(c, h, sky, t) }
            .catch { e -> WidgetLab.lastError = e.javaClass.simpleName; CrashLog.error(c, "hero scene lab", e); emit(HeroLabState(null, null, skyOf(fixed), DayWins.tier(0))) }
            .flowOn(Dispatchers.Default)
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (!WidgetLab.allowed) { provideContent { NotAvailable() }; return }
        provideContent {
            val fixed = currentState<Preferences>()[WidgetLab.SKY].orEmpty()
            val f = remember(fixed) { flow(context, fixed) }
            val st by f.collectAsState(HeroLabState(null, null, skyOf(fixed), DayWins.tier(0)))
            GlanceTheme { Content(st) }
        }
    }

    @Composable
    private fun Content(st: HeroLabState) {
        val c = LocalContext.current
        val open = Intent(c, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, "hero")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setData(android.net.Uri.parse("hobbies://hero"))
        st.art?.let {
            WidgetLab.heroSkies.merge(st.sky, 1, Int::plus)
            WidgetLab.heroPayload = maxOf(WidgetLab.heroPayload, it.allocationByteCount.toLong())
        }
        Box(modifier = GlanceModifier.fillMaxSize().cornerRadius(26.dp).background(WBg).clickable(actionStartActivity(open))) {
            val h = st.hero
            if (h == null || st.art == null) {
                Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (h == null) "⚔️ Create your hero" else "Your hero", style = style(WText, 16, true))
                    Text("Tap to open the Hero", style = style(WMuted, 12))
                }
                return@Box
            }
            Image(ImageProvider(st.art), "Your hero at ${st.sky}", contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
            Column(modifier = GlanceModifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.Bottom) {
                Box(modifier = GlanceModifier.cornerRadius(12.dp).background(Color(0x99130F1A)).padding(horizontal = 9.dp, vertical = 4.dp)) {
                    Text("${h.state.name} · ${WidgetWording.streak(st.streak)}", style = style(WText, 11, true), maxLines = 1)
                }
            }
        }
    }
}

class HeroSceneLabWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HeroSceneLabWidget()
}

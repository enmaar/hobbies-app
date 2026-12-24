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
import androidx.glance.layout.width
import androidx.glance.text.Text
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.HeroArt
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** What the hero widget shows: the hero, and the picture of them and their home. */
data class HeroWidgetState(val hero: Hero?, val art: Bitmap?)

/**
 * Your hero and their home on the home screen. Gear gets cooler and the home bigger as you level up;
 * a missed day shows on the home until you're active again. Tap to open the character screen.
 */
class HeroWidget : GlanceAppWidget() {
    // One layout and a small picture: a widget update must stay well under Android's 1 MB limit,
    // and three big pictures (one per size) went over it ("Can't show content").
    override val sizeMode = SizeMode.Single

    private fun build(c: Context, hero: Hero?): HeroWidgetState {
        if (hero?.cls == null) return HeroWidgetState(null, null)
        val frame = hero.completedSets.lastOrNull()?.frame?.toInt()
        return runCatching { HeroWidgetState(hero, HeroArt.render(c, com.hobbies.tracker.rpg.Wardrobe.dressed(hero), 432, 240, frame)) }
            .getOrElse { CrashLog.error(c, "hero widget picture", it); HeroWidgetState(hero, null) }
    }

    private fun flow(c: Context): Flow<HeroWidgetState> =
        // P7-09 PERF-5: the hero is worked out only when the hero, history or settings change, not again on every sky tick.
        combine(combine(c.rpgStore.state, c.repo.snapshot, c.repo.prefs.flow) { st, snap, p -> if (st.cls == null) null else Rpg.hero(snap, st, p.unlocked, p.streakFreeze) }, skyTicker()) { h, sky -> h to sky }
            .distinctUntilChangedBy { (h, sky) -> sky to h?.let { listOf(it.level, it.xpThisLevel, it.hp, it.state.gold, it.state.home, it.state.wardrobe.shown, it.state.wardrobe.peak, it.weaponTier, it.armorTier, it.homeDamaged, it.dayDone, it.titleText, it.state.name, it.cls, it.completedSets.size) } }
            .map { (h, _) -> build(c, h) }
            .catch { e -> CrashLog.error(c, "hero widget", e); emit(HeroWidgetState(null, null)) }
            .flowOn(Dispatchers.Default)

    /** The background follows the time of day (dawn, day, dusk, night). */
    private fun skyTicker(): Flow<String> = kotlinx.coroutines.flow.flow {
        while (true) { emit(HeroArt.currentSky()); kotlinx.coroutines.delay(5 * 60_000L) }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = build(context, runCatching { if (context.rpgStore.state.value.cls == null) null else context.rpgStore.hero() }.onFailure { CrashLog.error(context, "hero widget", it) }.getOrNull())
        provideContent {
            val f = remember { flow(context) }
            val st by f.collectAsState(initial)
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: HeroWidgetState, pal: WPal) {
        val c = LocalContext.current
        val open = Intent(c, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, "hero")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setData(android.net.Uri.parse("hobbies://hero"))
        Framed(pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(open)), pal.outer, pal.bg) {
            val h = st.hero
            if (h == null) {
                Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("⚔️ Create your hero", style = style(pal.text, 17, true))
                    Text("Tap to pick a class", style = style(pal.muted, 12))
                }
                return@Framed
            }
            st.art?.let { Image(ImageProvider(it), contentDescription = "Your hero", contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize()) }
            val accent = pal.accent(Color(h.cls?.color ?: 0xFFA78BFA))
            val tag = if (pal.isClassic) Color(0xB3130F1A) else pal.bg.copy(alpha = 0.74f)
            Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = GlanceModifier.cornerRadius(12.dp).background(tag).padding(horizontal = 9.dp, vertical = 4.dp)) {
                        Column {
                            Text("${h.state.name} · Lv ${h.level}", style = style(pal.text, 13, true), maxLines = 1)
                            h.titleText?.let { Text(it, style = style(accent, 11), maxLines = 1) }
                        }
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Box(modifier = GlanceModifier.cornerRadius(12.dp).background(tag).padding(horizontal = 9.dp, vertical = 4.dp)) {
                        Text("🪙 ${h.state.gold}", style = style(pal.gold, 12, true))
                    }
                }
                Spacer(GlanceModifier.defaultWeight())
                run {
                    Box(modifier = GlanceModifier.fillMaxWidth().cornerRadius(12.dp).background(tag).padding(horizontal = 9.dp, vertical = 6.dp)) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("HP", style = style(pal.muted, 11, true))
                                Spacer(GlanceModifier.width(6.dp))
                                LinearProgressIndicator(progress = h.hp / h.maxHp.toFloat(), modifier = GlanceModifier.defaultWeight().height(5.dp), color = cp(if (h.hp < 40) pal.hpLow else pal.good), backgroundColor = cp(pal.track))
                            }
                            Spacer(GlanceModifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("XP", style = style(pal.muted, 11, true))
                                Spacer(GlanceModifier.width(6.dp))
                                LinearProgressIndicator(progress = h.xpThisLevel / h.xpForNext.toFloat(), modifier = GlanceModifier.defaultWeight().height(5.dp), color = cp(accent), backgroundColor = cp(pal.track))
                            }
                            if (h.homeDamaged) Text("🛠️ One hobby today fixes your home", style = style(Color(0xFFFF8A9A), 11), maxLines = 1)
                            else if (h.dayDone) Text("✓ Today is saved", style = style(pal.good, 11), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

class HeroWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HeroWidget()
}

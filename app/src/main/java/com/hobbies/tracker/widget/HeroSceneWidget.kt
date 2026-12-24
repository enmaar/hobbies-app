package com.hobbies.tracker.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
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
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.Text
import com.hobbies.tracker.MainActivity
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

data class HeroSceneState(val hero: Hero?, val art: Bitmap?, val sky: String, val streak: DayWins.StreakTier)

/**
 * P7-07 (D283, D464): the hero-only scene widget. Only the painted hero scene for the time of day (dawn, day, dusk,
 * night), with the hero's name and streak tier; a tap opens the Hero. One picture (432×240, about 415 KB, under the
 * payload cap), one size, like the Hero widget. If drawing ever fails it keeps the last good picture (in memory), else
 * it shows text. Reader only: no save, no network, no generation (AM-02).
 */
class HeroSceneWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Single

    companion object {
        val SKIES = listOf("dawn", "day", "dusk", "night")
        /** The last picture drawn without an error, per time of day (in memory only). */
        private val lastGood = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
    }

    private fun build(c: Context, hero: Hero?, sky: String, streak: DayWins.StreakTier): HeroSceneState {
        if (hero?.cls == null) return HeroSceneState(null, null, sky, streak)
        return runCatching { HeroArt.render(c, com.hobbies.tracker.rpg.Wardrobe.dressed(hero), 432, 240, null, sky = sky).also { lastGood[sky] = it } }
            .map { HeroSceneState(hero, it, sky, streak) }
            .getOrElse {
                HeroSceneEvidence.lastError = it.javaClass.simpleName
                CrashLog.error(c, "hero scene widget", it)
                val safe = lastGood[sky]
                if (safe != null) HeroSceneEvidence.lastSafeUsed++
                HeroSceneState(hero, safe, sky, streak)
            }
    }

    private fun skyOf(fixed: String): String = fixed.takeIf { it in SKIES } ?: HeroArt.currentSky()

    /** Redraws on a hero or streak change and when the time of day changes (checked every 5 min, like the Hero widget). */
    private fun flow(c: Context, fixed: String): Flow<HeroSceneState> {
        val ticker = kotlinx.coroutines.flow.flow { while (true) { emit(skyOf(fixed)); kotlinx.coroutines.delay(5 * 60_000L) } }
        return combine(c.rpgStore.state, c.repo.snapshot, c.repo.prefs.flow, ticker) { st, snap, p, sky ->
            Triple(if (st.cls == null) null else Rpg.hero(snap, st, p.unlocked, p.streakFreeze), sky, DayWins.tier(snap.currentStreak))
        }
            .distinctUntilChangedBy { (h, sky, t) -> Triple(sky, t, h?.let { listOf(it.level, it.state.home, it.state.wardrobe.shown, it.weaponTier, it.armorTier, it.homeDamaged, it.state.name, it.cls) }) }
            // build() catches its own drawing errors (last good picture), so one bad draw never ends the session.
            .map { (h, sky, t) -> build(c, h, sky, t) }
            // Review F3: an error upstream keeps the last good picture (no hero data then: the plain name tag is left out).
            .catch { e ->
                HeroSceneEvidence.lastError = e.javaClass.simpleName; CrashLog.error(c, "hero scene widget", e)
                val sky = skyOf(fixed)
                emit(HeroSceneState(null, lastGood[sky]?.also { HeroSceneEvidence.lastSafeUsed++ }, sky, DayWins.tier(0)))
            }
            .flowOn(Dispatchers.Default)
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Review F3: the first frame is already the hero's picture (like the Hero widget), never a "Create your hero" flash.
        val fixed0 = runCatching {
            val p = androidx.glance.appwidget.state.getAppWidgetState(context, androidx.glance.state.PreferencesGlanceStateDefinition, id)
            if (WidgetLooks.isLab(p)) p[WidgetLooks.SKY].orEmpty() else ""
        }.getOrDefault("")
        val initial = runCatching {
            val st = context.rpgStore.state.value
            val hero = if (st.cls == null) null else context.rpgStore.hero()
            build(context, hero, skyOf(fixed0), DayWins.tier(context.repo.snapshotNow().currentStreak))
        }.getOrElse { CrashLog.error(context, "hero scene widget", it); HeroSceneState(null, null, skyOf(fixed0), DayWins.tier(0)) }
        provideContent {
            // Hobbies Test Widget lab previews only: a fixed time of day, so all four can be seen side by side.
            val p = currentState<Preferences>()
            val fixed = if (WidgetLooks.isLab(p)) p[WidgetLooks.SKY].orEmpty() else ""
            val f = remember(fixed) { flow(context, fixed) }
            val st by f.collectAsState(if (fixed == fixed0) initial else HeroSceneState(initial.hero, null, skyOf(fixed), initial.streak))
            val skin by remember { WidgetSkin.flow(context) }.collectAsState()
            GlanceTheme { Content(st, WidgetSkin.of(skin)) }
        }
    }

    @Composable
    private fun Content(st: HeroSceneState, pal: WPal) {
        val c = LocalContext.current
        val open = Intent(c, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, "hero")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setData(android.net.Uri.parse("hobbies://hero"))
        st.art?.let {
            HeroSceneEvidence.skies.merge(st.sky, 1, Int::plus)
            HeroSceneEvidence.payload = maxOf(HeroSceneEvidence.payload, it.allocationByteCount.toLong())
        }
        Framed(pal, GlanceModifier.fillMaxSize().clickable(actionStartActivity(open)), pal.outer, pal.bg) {
            val h = st.hero
            if (st.art == null) {
                Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (h == null) "⚔️ Create your hero" else "Your hero", style = style(pal.text, 16, true))
                    Text("Tap to open the Hero", style = style(pal.muted, 12))
                }
                return@Framed
            }
            Image(ImageProvider(st.art), "Your hero at ${st.sky}", contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
            if (h != null) Column(modifier = GlanceModifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.Bottom) {
                Box(modifier = GlanceModifier.cornerRadius(12.dp).background(pal.chip).padding(horizontal = 9.dp, vertical = 4.dp)) {
                    Text("${h.state.name} · ${WidgetWording.streak(st.streak)}", style = style(pal.text, 11, true), maxLines = 1)
                }
            }
        }
    }
}

class HeroSceneWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HeroSceneWidget()
}

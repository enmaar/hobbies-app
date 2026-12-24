package com.hobbies.tracker.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import com.hobbies.tracker.data.MediaType as T
import com.hobbies.tracker.data.Moment as M
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.Skins
import com.hobbies.tracker.widget.HeroMiniWidget
import com.hobbies.tracker.widget.MomentsListWidget
import com.hobbies.tracker.widget.NowStripWidget
import com.hobbies.tracker.widget.QuickPlusWidget
import com.hobbies.tracker.widget.StreakMiniWidget
import com.hobbies.tracker.widget.HeroSceneWidget
import com.hobbies.tracker.widget.HeroWidget
import com.hobbies.tracker.widget.HobbyWidget
import com.hobbies.tracker.widget.MomentWidget
import com.hobbies.tracker.widget.NowWidget
import com.hobbies.tracker.widget.StreakWidget
import com.hobbies.tracker.widget.WidgetLooks
import com.hobbies.tracker.widget.WidgetSkin
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * D945: local-only captures of the home-screen widgets in the current look (before) and the three skins (after), drawn
 * by Glance itself (GlanceAppWidget.compose -> RemoteViews.apply), with generic sample titles and the Widget lab's
 * stand-in cover. hobbies.shots=true only; never in CI. Output: -Dshots.out/widgets/<skin>_<widget>_<look>.png
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WidgetShots {
    private val out: File get() = File(ShotKit.out, "widgets").also { it.mkdirs() }

    private suspend fun seed(app: android.app.Application) {
        val repo = app.repo
        if (repo.allItemsOnce().isNotEmpty()) return
        val rows = listOf(
            Triple("Iron Fist Saga", T.MANGA, M.QUICK), Triple("Northern Roads", T.AUDIOBOOK, M.CAR), Triple("Crystal Frontier", T.GAME, M.DECK),
            Triple("The Night Shift", T.SERIES, M.BEDTIME), Triple("Neon City Nights", T.GAME, M.BIG_SCREEN),
        )
        rows.forEachIndexed { i, (title, type, m) ->
            val id = repo.add(title, type, m)
            repo.get(id)?.let { repo.save(it.copy(chapter = 40 + i * 37, totalChapters = 120 + i * 90, episode = 3 + i, seasonEpisodes = "12", minutesLeft = if (type == T.AUDIOBOOK) 340 else null, totalMinutes = if (type == T.AUDIOBOOK) 720 else null, percent = 35 + i * 9, hoursPlayed = 12.5 + i, lastActivityAt = System.currentTimeMillis() - i * 3_600_000L)) }
            repo.moveTo(id, com.hobbies.tracker.data.Place.NOW)
            repo.logTime(id, 20 + i * 25)
        }
    }

    private suspend fun shot(w: GlanceAppWidget, name: String, dp: DpSize, look: String?) {
        val app = RuntimeEnvironment.getApplication()
        val state = mutablePreferencesOf(WidgetLooks.LAB to true).also { p -> if (look != null) p[WidgetLooks.KEY] = look }
        val rv = w.compose(app, size = dp, state = state)
        val d = app.resources.displayMetrics.density
        val wpx = (dp.width.value * d).toInt(); val hpx = (dp.height.value * d).toInt()
        val host = FrameLayout(app)
        val v: View = rv.apply(app, host)
        host.addView(v, FrameLayout.LayoutParams(wpx, hpx))
        host.measure(View.MeasureSpec.makeMeasureSpec(wpx, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(hpx, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, wpx, hpx)
        val bmp = Bitmap.createBitmap(wpx, hpx, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun widgets() {
        val app = RuntimeEnvironment.getApplication()
        kotlinx.coroutines.runBlocking {
            seed(app)
            val store = app.rpgStore
            if (store.state.value.cls == null) store.create(com.hobbies.tracker.rpg.HeroClass.MONK, "Hero")
            store.process(firstTime = true)
            val skins = (System.getProperty("shots.skins") ?: "CLASSIC,ARENA,ARCHIPELAGO,ORBIT").split(',').map { Skin.valueOf(it) }
            for (s in skins) {
                Skins.set(app, s)
                WidgetSkin.watch(app)
                val k = s.name.lowercase()
                fun safe(n: String, f: suspend () -> Unit) = runCatching { kotlinx.coroutines.runBlocking { f() } }.onFailure { System.err.println("WIDGET SHOT FAILED $n: $it"); it.printStackTrace() }
                for (look in listOf("cozy", "glass", "minimal", "cover")) {
                    safe("now $look") { shot(NowWidget(), "${k}_now_$look", DpSize(320.dp, 180.dp), look) }
                    if (look != "cover") {
                        safe("all $look") { shot(HobbyWidget(), "${k}_all_$look", DpSize(320.dp, 420.dp), look) }
                        safe("tile $look") { shot(MomentWidget(), "${k}_tile_$look", DpSize(150.dp, 150.dp), look) }
                        safe("streak $look") { shot(StreakWidget(), "${k}_streak_$look", DpSize(320.dp, 64.dp), look) }
                    }
                }
                safe("hero") { shot(HeroWidget(), "${k}_hero", DpSize(320.dp, 180.dp), null) }
                safe("scene") { shot(HeroSceneWidget(), "${k}_scene", DpSize(320.dp, 180.dp), null) }
                // D955: the compact widgets (no looks).
                safe("c-now") { shot(NowStripWidget(), "${k}_c_now", DpSize(320.dp, 57.dp), null) }
                safe("c-all") { shot(MomentsListWidget(), "${k}_c_all", DpSize(320.dp, 120.dp), null) }
                safe("c-all-tall") { shot(MomentsListWidget(), "${k}_c_alltall", DpSize(320.dp, 200.dp), null) }
                safe("c-plus") { shot(QuickPlusWidget(), "${k}_c_plus", DpSize(57.dp, 57.dp), null) }
                safe("c-streak") { shot(StreakMiniWidget(), "${k}_c_streak", DpSize(150.dp, 57.dp), null) }
                safe("c-hero") { shot(HeroMiniWidget(), "${k}_c_hero", DpSize(150.dp, 57.dp), null) }
            }
        }
    }
}

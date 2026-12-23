package com.hobbies.tracker.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.Skins
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File

/**
 * D850: local-only motion recordings (hobbies.shots=true; never in CI). The app's own clock is stepped 40 ms at a time
 * and every step is drawn to a JPEG (25 fps clips, put together with ffmpeg outside the test).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MythicRec {
    @get:Rule(order = 0) val perms = org.junit.rules.TestRule { base, _ -> object : org.junit.runners.model.Statement() {
        override fun evaluate() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            app.getSharedPreferences(Skins.FILE, 0).edit().putString("skin", "ARENA").commit()
            base.evaluate()
        } } }
    @get:Rule(order = 1) val rule = androidx.compose.ui.test.junit4.createEmptyComposeRule()
    private lateinit var activity: MainActivity
    private val root = File(System.getProperty("shots.out") ?: "/tmp/rec")

    private fun step(ms: Int) { shadowOf(android.os.Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(ms.toLong()); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun settle(ms: Int) { repeat(ms / 100) { Thread.sleep(30); step(100) } }
    private fun frame(dir: File, n: Int) {
        val v = activity.window.decorView
        val full = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(full))
        val half = Bitmap.createScaledBitmap(full, v.width / 2 / 2 * 2, v.height / 2 / 2 * 2, true)
        File(dir, "f%04d.jpg".format(n)).outputStream().use { half.compress(Bitmap.CompressFormat.JPEG, 86, it) }
    }
    private var n = 0
    private lateinit var dir: File
    private fun clip(name: String) { dir = File(root, name).also { it.mkdirs() }; n = 0 }
    private fun rec(ms: Int) { repeat(ms / 40) { step(40); frame(dir, n++) } }
    private fun tap(text: String, desc: Boolean = false) {
        (if (desc) rule.onAllNodesWithContentDescription(text) else rule.onAllNodesWithText(text))[0].performClick()
    }

    @Test fun clips() {
        rule.mainClock.autoAdvance = false
        val ctl = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        ctl.windowFocusChanged(true)
        activity = ctl.get()
        com.hobbies.tracker.system.QuietHours.clockForTest = java.time.LocalTime.of(10, 24)
        settle(3000)
        val app = RuntimeEnvironment.getApplication()
        kotlinx.coroutines.runBlocking {
            val store = app.rpgStore
            if (store.state.value.cls == null) store.create(com.hobbies.tracker.rpg.HeroClass.MONK, "Hero")
            store.process(firstTime = true); store.process()
            if (store.state.value.stickers.isEmpty()) store.updateForTest { st -> st.copy(stickers = com.hobbies.tracker.rpg.Stickers.all.take(9).associate { it.id to 1 }) }
            for (id in store.state.value.stickers.keys.sorted().take(5)) store.changeCards(store.identityToken()) { com.hobbies.tracker.rpg.CardShelf.toggleFav(it, id) }
        }
        com.hobbies.tracker.ui.screens.MythicSanctuaryState.samples = true
        settle(2000)
        val only = (System.getenv("REC_CLIPS") ?: "home,cards,sanctuary,companions,village").split(',').toSet()
        for (s in listOf(Skin.ARENA, Skin.ARCHIPELAGO, Skin.ORBIT)) {
            Skins.set(app, s)
            settle(1200)
            val k = s.name.lowercase()
            // Home entry: HP from zero, the skin's own motion (constellation drift, borders, rain).
            if ("home" in only) { tap("Library"); settle(800); tap("Home"); clip("home_$k"); rec(3200) }
            tap("Hero"); settle(1500)
            if ("cards" in only) { tap("Card book"); clip("cardbook_$k"); rec(3000); activity.onBackPressedDispatcher.onBackPressed(); settle(800) }
            if ("village" in only && s == Skin.ARENA) { tap("Village"); clip("village_$k"); rec(2400); activity.onBackPressedDispatcher.onBackPressed(); settle(800) }
            if ("companions" in only || "sanctuary" in only) {
                tap("Companions"); clip("companions_$k"); rec(if ("companions" in only) 3000 else 400)
                if ("sanctuary" in only && s != Skin.ORBIT) {
                    tap("Visit Sanctuary"); clip("sanctuary_$k")
                    rec(2400)                       // roaming and resting
                    tap("Luna", desc = true); rec(1200)   // choose Luna
                    tap("Call"); rec(3200)          // she comes close
                    tap("Pet"); rec(2200)           // affection frames
                    tap("Pause motion", desc = true); rec(1200)   // everything stops
                    tap("Resume motion", desc = true); rec(1600)  // and goes on
                    activity.onBackPressedDispatcher.onBackPressed(); settle(600)
                }
                activity.onBackPressedDispatcher.onBackPressed(); settle(800)
            }
        }
    }

    /**
     * Motion VI.2 (D873): every one of the 30 views for one full 8 s loop plus the seam (8.4 s, 12.5 fps), named
     * <nn>_<view>_<skin>. The app's own clock is stepped, so a loop is exactly the app's loop. REC_VI2=1 to run.
     */
    @Test fun vi2() {
        if (System.getenv("REC_VI2") != "1") return
        rule.mainClock.autoAdvance = false
        val ctl = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        ctl.windowFocusChanged(true)
        activity = ctl.get()
        com.hobbies.tracker.system.QuietHours.clockForTest = java.time.LocalTime.of(10, 24)
        settle(3000)
        val app = RuntimeEnvironment.getApplication()
        kotlinx.coroutines.runBlocking {
            val store = app.rpgStore
            if (store.state.value.cls == null) store.create(com.hobbies.tracker.rpg.HeroClass.MONK, "Hero")
            store.process(firstTime = true); store.process()
            if (store.state.value.stickers.isEmpty()) store.updateForTest { st -> st.copy(stickers = com.hobbies.tracker.rpg.Stickers.all.take(9).associate { it.id to 1 }) }
        }
        com.hobbies.tracker.ui.screens.MythicSanctuaryState.samples = true
        settle(2000)
        val ms = (System.getenv("REC_MS") ?: "8400").toInt()
        fun loop(name: String) { clip(name); repeat(ms / 80) { step(80); frame(dir, n++) } }
        fun back() { activity.onBackPressedDispatcher.onBackPressed(); settle(900) }
        val skins = (System.getenv("REC_SKINS") ?: "ARENA,ARCHIPELAGO,ORBIT").split(',').map { Skin.valueOf(it) }
        for (s in skins) {
            Skins.set(app, s); settle(1200)
            val k = s.name.lowercase()
            fun safe(v: String, f: () -> Unit) = runCatching(f).onFailure { System.err.println("REC FAILED $v $k: $it") }
            safe("home") { tap("Library"); settle(800); tap("Home"); settle(2500); loop("01_home_$k") }
            safe("hero") { tap("Hero"); settle(2500); loop("02_hero_$k") }
            safe("companions") { tap("Companions"); settle(2000); loop("03_companions_$k")
                tap("Visit Sanctuary"); settle(2500); loop("10_sanctuary_$k"); back(); back() }
            safe("village") { tap("Village"); settle(2500); loop("04_village_$k"); back() }
            safe("wardrobe") { tap("Wardrobe"); settle(2500); loop("05_wardrobe_$k"); back() }
            safe("cards") { tap("Card book"); settle(2500); loop("07_cardbook_$k"); back() }
            safe("library") { tap("Library"); settle(2500); loop("06_library_$k") }
            safe("stats") { tap("Stats"); settle(2500); loop("08_stats_$k") }
            safe("settings") { tap("Settings"); settle(2500); loop("09_settings_$k") }
            tap("Hero"); settle(800)
        }
    }
}

package com.hobbies.tracker.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.bossmotion.BossMotion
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
 * Boss Motion 03 (D883): local-only captures of the real Home rendering (hobbies.shots=true with the private pack;
 * never in CI). The Test-only fixture picks the boss style, pose and ending and the Test-only trigger starts light,
 * heavy and final hits, so all six styles and all four endings can be filmed on each skin. Simulated events: the real
 * event routing is covered by unit tests and the phone. 25 fps (40 ms steps of the app's own clock).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class BossMotionRec {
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
    private fun settle(ms: Int) { repeat(ms / 100) { Thread.sleep(40); step(100) } }
    private var n = 0
    private lateinit var dir: File
    private var part = 0.62f
    private fun clip(name: String) { dir = File(root, name).also { it.mkdirs() }; n = 0 }
    private fun frame() {
        val v = activity.window.decorView
        val full = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(full))
        // The boss stage at half size: Home's top (Arena, Orbit); Archipelago's boss card sits lower, so the whole screen.
        val top = Bitmap.createBitmap(full, 0, 0, v.width, (v.height * part).toInt())
        val half = Bitmap.createScaledBitmap(top, top.width / 2 / 2 * 2, top.height / 2 / 2 * 2, true)
        File(dir, "f%04d.jpg".format(n++)).outputStream().use { half.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }
    private fun rec(ms: Int) { repeat(ms / 40) { step(40); frame() } }
    // The private pack's own painting on each style's template (no boss names in this public file).
    private fun keyFor(style: Int): String = kotlinx.coroutines.runBlocking { BossMotion.registry(activity) }!!
        .bindings.values.first { it.template == style && it.poses.values.all { p -> p.status == "registered" } }.artKey
    private fun boss(style: Int, pose: Int, ending: Int? = null) {
        // Robolectric keeps bitmap pixels outside the Java heap: collect between bosses so the recording fits in memory.
        System.gc(); System.runFinalization()
        BossMotion.fixtureKey = keyFor(style); BossMotion.fixturePose = pose; BossMotion.fixtureEnding = ending
        settle(1500); repeat(20) { Thread.sleep(100); step(40) }
    }
    private fun fire(kind: Int) { BossMotion.trigger.value = kind to System.nanoTime() }

    @Test fun boss() {
        if (System.getenv("REC_BOSS") != "1") return
        org.robolectric.shadows.ShadowLog.stream = System.out
        rule.mainClock.autoAdvance = false
        BossMotion.inline = true
        val ctl = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        ctl.windowFocusChanged(true)
        activity = ctl.get()
        com.hobbies.tracker.system.QuietHours.clockForTest = java.time.LocalTime.of(10, 24)
        settle(3000)
        val app = RuntimeEnvironment.getApplication()
        kotlinx.coroutines.runBlocking {
            val repo = app.repo
            if (repo.allItemsOnce().isEmpty()) {
                // Generic sample titles (no private data): a fight needs a title in progress.
                for ((i, t) in listOf("Iron Fist Saga" to com.hobbies.tracker.data.MediaType.MANGA, "Northern Roads" to com.hobbies.tracker.data.MediaType.AUDIOBOOK).withIndex()) {
                    val id = repo.add(t.first, t.second, if (i == 0) com.hobbies.tracker.data.Moment.QUICK else com.hobbies.tracker.data.Moment.CAR)
                    repo.get(id)?.let { repo.save(it.copy(chapter = 40, totalChapters = 120)) }
                    repo.moveTo(id, com.hobbies.tracker.data.Place.NOW); repo.logTime(id, 30)
                }
            }
            val store = app.rpgStore
            if (store.state.value.cls == null) store.create(com.hobbies.tracker.rpg.HeroClass.MONK, "Hero")
            store.process(firstTime = true); store.process()
        }
        settle(2000)
        val skins = (System.getenv("REC_SKINS") ?: "ARENA,ARCHIPELAGO,ORBIT").split(',').map { Skin.valueOf(it) }
        val parts = (System.getenv("REC_PARTS") ?: "styles,impacts,endings").split(',').toSet()
        for (s in skins) {
            Skins.set(app, s); settle(1200)
            part = if (s == Skin.ARCHIPELAGO) 1f else 0.62f
            val k = s.name.lowercase()
            rule.onAllNodesWithText("Library")[0].performClick(); settle(600); rule.onAllNodesWithText("Home")[0].performClick(); settle(2500)
            if ("styles" in parts) {
                // All six styles, each in one of its four poses (every pose appears across the three skins).
                clip("styles_$k")
                for (st in 1..6) { boss(st, (st + skins.indexOf(s)) % 4 + 1); rec(1600) }
            }
            if ("impacts" in parts) {
                // The kit's impact film: idle, light, light, heavy, heavy (style 2, pose 1).
                boss(2, 1); clip("impacts_$k")
                rec(1000); fire(1); rec(1700); fire(1); rec(1900); fire(2); rec(1900); fire(2); rec(2300)
            }
            if ("endings" in parts) {
                // The four endings, each on a different style (signature ending unless the fixture overrides it).
                for ((st, end) in listOf(2 to 0, 3 to 1, 4 to 2, 6 to 3)) {
                    boss(st, 3, end); clip("ending${end}_${k}_style$st")
                    rec(750); fire(3); rec(6000)
                    BossMotion.cancelAll(); settle(400)
                }
            }
        }
        BossMotion.fixtureKey = null; BossMotion.fixturePose = null; BossMotion.fixtureEnding = null
    }
}

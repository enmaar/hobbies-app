package com.hobbies.tracker.shots

import android.graphics.Bitmap
import android.graphics.Canvas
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
 * D940: local-only cost meter of the animated looks (hobbies.shots=true, MOTION_COST=1; never in CI). Every view of
 * the three skins runs its own motion with the app's clock stepped one 120 Hz frame (8 ms) at a time, and per frame we
 * measure on this host: the main-thread time of the frame (state, composition, layout; the boss frame renders inline),
 * the software draw of the whole window (a stand-in for the phone's GPU work: what changes is drawn again) and the bytes
 * allocated on the main thread. Desktop numbers, for before/after comparison only (not phone numbers).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MotionCost {
    @get:Rule(order = 0) val perms = org.junit.rules.TestRule { base, _ -> object : org.junit.runners.model.Statement() {
        override fun evaluate() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            app.getSharedPreferences(Skins.FILE, 0).edit().putString("skin", "ARENA").commit()
            base.evaluate()
        } } }
    @get:Rule(order = 1) val rule = androidx.compose.ui.test.junit4.createEmptyComposeRule()
    private lateinit var activity: MainActivity

    private fun step(ms: Int) { shadowOf(android.os.Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(ms.toLong()); shadowOf(android.os.Looper.getMainLooper()).idle() }
    private fun settle(ms: Int) { repeat(ms / 100) { Thread.sleep(20); step(100) } }
    private fun tap(text: String) { rule.onAllNodesWithText(text)[0].performClick() }

    // The host JVM's thread allocation counter (not in the Android API the tests compile against: by reflection).
    private val mx: Any = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)!!
    private val allocM = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
    private fun allocated(id: Long) = allocM.invoke(mx, id) as Long
    private lateinit var bmp: Bitmap

    private fun measure(name: String, out: StringBuilder) {
        val v = activity.window.decorView
        if (!::bmp.isInitialized || bmp.width != v.width || bmp.height != v.height) bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val warm = (System.getenv("COST_WARM") ?: "90").toInt(); val n = (System.getenv("COST_FRAMES") ?: "240").toInt()
        repeat(warm) { step(8); v.draw(c) }
        // COST_SHOTS=<dir>: the frame at this exact clock time as a PNG (before/after pixel comparison of a change).
        System.getenv("COST_SHOTS")?.let { d -> File(d).mkdirs(); File(d, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        System.gc()
        var stepNs = 0L; var drawNs = 0L
        val id = Thread.currentThread().id
        val a0 = allocated(id)
        val samples = LongArray(n)
        repeat(n) { i ->
            val t0 = System.nanoTime(); step(8); val t1 = System.nanoTime(); v.draw(c); val t2 = System.nanoTime()
            stepNs += t1 - t0; drawNs += t2 - t1; samples[i] = t2 - t0
        }
        val alloc = (allocated(id) - a0) / n
        // Which composables ran again during the measured frames (a light look should redraw, not recompose).
        val rec = HashMap<String, Int>(); tracing = rec
        repeat(60) { step(8); v.draw(c) }
        tracing = null
        val top = rec.entries.filter { it.key.contains("hobbies") }.sortedByDescending { it.value }.take(8)
        for ((k, cnt) in top) println("MOTIONREC $name ${"%.1f".format(cnt / 60.0)}/frame $k")
        samples.sort()
        val line = "%-24s step %6.2f ms  draw %6.2f ms  p95 %6.2f ms  alloc %7d B/frame".format(name, stepNs / n / 1e6, drawNs / n / 1e6, samples[(n * 95) / 100] / 1e6, alloc)
        println("MOTIONCOST $line"); out.appendLine(line)
    }

    @Volatile private var tracing: HashMap<String, Int>? = null

    @OptIn(androidx.compose.runtime.InternalComposeTracingApi::class)
    @Test fun cost() {
        if (System.getenv("MOTION_COST") != "1") return
        androidx.compose.runtime.Composer.setTracer(object : androidx.compose.runtime.CompositionTracer {
            override fun isTraceInProgress() = tracing != null
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { tracing?.merge(info, 1, Int::plus) }
            override fun traceEventEnd() {}
        })
        rule.mainClock.autoAdvance = false
        val ctl = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        ctl.windowFocusChanged(true)
        activity = ctl.get()
        com.hobbies.tracker.system.QuietHours.clockForTest = java.time.LocalTime.of(10, 24)
        com.hobbies.tracker.ui.bossmotion.BossMotion.inline = true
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
        val out = StringBuilder()
        fun back() { activity.onBackPressedDispatcher.onBackPressed(); settle(900) }
        val skins = (System.getenv("REC_SKINS") ?: "ARENA,ARCHIPELAGO,ORBIT").split(',').map { Skin.valueOf(it) }
        val only = System.getenv("COST_VIEWS")?.split(',')?.toSet()
        for (s in skins) {
            Skins.set(app, s); settle(1200)
            val k = s.name.lowercase()
            fun safe(v: String, f: () -> Unit) { if (only == null || v in only) runCatching(f).onFailure { System.err.println("COST FAILED $v $k: $it") } }
            safe("home") { tap("Library"); settle(800); tap("Home"); settle(2500); measure("home_$k", out) }
            safe("hero") { tap("Hero"); settle(2500); measure("hero_$k", out) }
            safe("companions") { tap("Hero"); settle(800); tap("Companions"); settle(2000); measure("companions_$k", out)
                tap("Visit Sanctuary"); settle(2500); measure("sanctuary_$k", out); back(); back() }
            safe("village") { tap("Hero"); settle(800); tap("Village"); settle(2500); measure("village_$k", out); back() }
            safe("cards") { tap("Hero"); settle(800); tap("Card book"); settle(2500); measure("cardbook_$k", out); back() }
            safe("library") { tap("Library"); settle(2500); measure("library_$k", out) }
            tap("Hero"); settle(800)
        }
        val f = File(System.getProperty("shots.out") ?: "/tmp/shots").also { it.mkdirs() }
        File(f, "motion-cost-${System.getenv("COST_LABEL") ?: "run"}.txt").writeText(out.toString())
    }
}

package com.hobbies.tracker.ui.fx

import android.content.Context
import android.provider.Settings as AndroidSettings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.QuietHours
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * How lively the app may be right now.
 * FULL: everything. CALM (night 21:00-04:00, or driving): only small in-place changes, no bursts or pop-ups.
 * OFF: Android's "Remove animations" is on, so nothing moves.
 */
enum class MotionLevel { FULL, CALM, OFF }

/** B12 closeout: see [Motion.celebration]. */
enum class CelebrationStyle { WAIT, QUIET, FULL }

/** P7-09 A11Y-8: see [Motion.banner]. */
enum class BannerStyle { MOVING, STILL, DROP }

object Motion {
    /** Android's "Remove animations" (or animator scale 0 in developer options). */
    fun systemOff(c: Context): Boolean = runCatching {
        AndroidSettings.Global.getFloat(c.contentResolver, AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    /** Car Bluetooth connected in the last 4 hours (same rule as the Now widget). */
    fun driving(s: Settings, now: Long = System.currentTimeMillis()): Boolean = s.driveStart > 0 && now - s.driveStart < 4 * 3600_000L

    fun level(c: Context, s: Settings): MotionLevel = when {
        systemOff(c) -> MotionLevel.OFF
        nightOrDriving(s) -> MotionLevel.CALM
        else -> MotionLevel.FULL
    }

    /** D884: what moving scenes and effects follow (LocalMotion): Android's "Remove animations" only, never night or driving. */
    fun sceneLevel(c: Context): MotionLevel = if (systemOff(c)) MotionLevel.OFF else MotionLevel.FULL

    /** B12-C01: night (quiet hours) or driving, whatever Android's animation setting says. */
    fun nightOrDriving(s: Settings): Boolean = QuietHours.isQuiet() || driving(s)

    /** B12-C01: how a big moment is shown right now; night and driving win over "Remove animations". */
    suspend fun celebrationNow(c: Context): CelebrationStyle {
        val s = c.repo.prefs.get()
        return celebration(level(c, s), s.ui.motionPref, nightOrDriving(s))
    }

    /** The situation only (Android setting, night, driving): what the celebration queue waits for. */
    suspend fun levelNow(c: Context): MotionLevel = level(c, c.repo.prefs.get())

    /**
     * B12: the motion choice in Settings › Appearance can only make things calmer, never livelier than the situation:
     * Full keeps the situation's level, Reduced turns Full into Calm, Off stops everything.
     */
    /**
     * B12 closeout: how a level-up, boss kill or rare sticker is shown. The reward itself is already saved before
     * this is asked (the celebration only shows it, once), so waiting or showing it quietly never changes a payment.
     * - WAIT: night or driving: nothing pops up; it shows the next time the app is lively. Night and driving always
     *   win (B12-C01): with Android's "Remove animations" on as well, [situation] is OFF, so [nightOrDriving] is passed
     *   separately and decides first.
     * - QUIET: Android's "Remove animations", Motion Reduced or Off: a small still card at the top, no full-screen
     *   overlay, no confetti, rays or animation, and no fanfare.
     * - FULL: the full-screen moment with its fanfare.
     */
    fun celebration(
        situation: MotionLevel,
        pref: com.hobbies.tracker.data.MotionPref,
        nightOrDriving: Boolean = situation == MotionLevel.CALM,
    ): CelebrationStyle = when {
        nightOrDriving || situation == MotionLevel.CALM -> CelebrationStyle.WAIT
        situation == MotionLevel.OFF || pref != com.hobbies.tracker.data.MotionPref.FULL -> CelebrationStyle.QUIET
        else -> CelebrationStyle.FULL
    }

    /**
     * P7-09 A11Y-8 (D771): how a small banner is shown. FULL: the moving banner, as before. Night or driving: dropped, as
     * before (calm car and bedtime). Otherwise (Motion Reduced or Off, or Android's "Remove animations"): loot and streak
     * news as a still banner, read out by TalkBack; a surprise is still dropped there, so it keeps waiting in the reward
     * vault exactly as before (its [FxEvent.Surprise.onShown] bookkeeping never changes here).
     */
    fun banner(level: MotionLevel, nightOrDriving: Boolean, e: FxEvent): BannerStyle = when {
        level == MotionLevel.FULL -> BannerStyle.MOVING
        nightOrDriving -> BannerStyle.DROP
        e is FxEvent.Surprise -> BannerStyle.DROP
        else -> BannerStyle.STILL
    }

    /** P7-09 A11Y-8: how long a banner stays: longer when the phone asks for it (TalkBack, "Time to take action"). */
    fun bannerMs(recommended: Int?, still: Boolean): Long {
        val base = if (still) 4_000 else 1_700
        return maxOf(base, recommended ?: 0).toLong()
    }

    fun withPref(situation: MotionLevel, pref: com.hobbies.tracker.data.MotionPref): MotionLevel = when (pref) {
        com.hobbies.tracker.data.MotionPref.FULL -> situation
        com.hobbies.tracker.data.MotionPref.REDUCED -> if (situation == MotionLevel.FULL) MotionLevel.CALM else situation
        com.hobbies.tracker.data.MotionPref.OFF -> MotionLevel.OFF
    }
}

val LocalMotion = compositionLocalOf { MotionLevel.FULL }

/** Works out the motion level once a minute (and when the car connects) and hands it to every screen. */
@Composable
fun ProvideMotion(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); tick++ } }
    // P7-09 A11Y-12: Android's "Remove animations" is read again as soon as the app comes back to the front (it is
    // usually changed in the phone's settings), not only at the next minute.
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, ev -> if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val pref = settings.ui.motionPref
    // P6-03 review: the Hobbies Test clock (null in use) is a key too, so a test clock change is seen at once.
    val testClock by QuietHours.clockForTestFlow.collectAsState()
    // D884 (owner 2026-12-23 21:34 Brussels, "always move, even when driving"): scenes, page effects and the boss keep
    // moving at night and while driving; only Android's "Remove animations" and the app's own Motion setting calm them.
    // Celebrations, reward banners and talk still wait at night and in the car (they read Motion.level / nightOrDriving).
    val level = remember(settings.driveStart, tick, pref, testClock) { Motion.withPref(Motion.sceneLevel(ctx), pref) }
    PowerSave.Observe() // P6-12 (D711): battery saver -> calmer living scenes
    CompositionLocalProvider(LocalMotion provides level, content = content)
}

// ------------------------------------------------------------------------------------------ events

/** Small moments that pop up as a banner at the top. They never block a tap and go away by themselves. */
sealed interface FxEvent {
    data class Loot(val title: String, val percent: Int, val gold: Int, val count: Int) : FxEvent
    data class StreakKept(val days: Int) : FxEvent
    /** A surprise reward: critical hit, mystery chest, lucky find or the night stash. [accent] is an ARGB colour. */
    /** [onShown] (ChatGPT F02, P5-03b): called once when the banner is actually on screen (never for a dropped one). */
    data class Surprise(val asset: String, val accent: Long, val title: String, val sub: String, val onShown: (() -> Unit)? = null) : FxEvent
}

object FxBus {
    val events = MutableSharedFlow<FxEvent>(extraBufferCapacity = 16)
    fun emit(e: FxEvent) { events.tryEmit(e) }
}

/** Shows [FxEvent]s one after another as a short banner; how (moving, still or not at all) is [Motion.banner]. */
@Composable
fun BoxScope.FxHost() {
    val motion = LocalMotion.current
    val ctx = LocalContext.current
    val queue = remember { mutableStateListOf<FxEvent>() }
    LaunchedEffect(Unit) { FxBus.events.collect { if (queue.size < 4) queue += it } }
    val current = queue.firstOrNull()
    var visible by remember { mutableStateOf(false) }
    var still by remember { mutableStateOf(false) }
    // D992: while a session is being saved into the done card, or the card is open, the card itself shows the gold and the
    // streak: those banners are dropped. A surprise banner waits (it marks its vault lines only once really on screen).
    val doneHeld by com.hobbies.tracker.ui.screens.DoneCard.held.collectAsState()
    LaunchedEffect(current, motion, doneHeld) {
        if (current == null) return@LaunchedEffect
        if (doneHeld) { visible = false; queue.removeAll { it !is FxEvent.Surprise }; return@LaunchedEffect } // the card shows them; a surprise waits
        // P7-09 A11Y-8: Reduced/Off motion now gets a still banner (loot, streak) instead of nothing; see Motion.banner.
        val calm = runCatching { Motion.nightOrDriving(ctx.repo.prefs.get()) }.getOrDefault(true)
        val style = Motion.banner(motion, calm, current)
        if (style == BannerStyle.DROP) {
            // Night or driving: everything waiting is dropped, as before. A surprise outside those: only it is dropped
            // (it waits in the reward vault), the loot and streak news behind it still show.
            if (calm) queue.clear() else queue.remove(current)
            return@LaunchedEffect
        }
        still = style == BannerStyle.STILL
        visible = true
        (current as? FxEvent.Surprise)?.onShown?.invoke()
        val a11y = ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        val rec = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29 && a11y?.isEnabled == true)
                a11y.getRecommendedTimeoutMillis(if (still) 4_000 else 1_700, android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or android.view.accessibility.AccessibilityManager.FLAG_CONTENT_ICONS)
            else null
        }.getOrNull()
        delay(Motion.bannerMs(rec, still))
        visible = false
        delay(250)
        queue.remove(current)
    }
    AnimatedVisibility(
        visible = visible && current != null,
        enter = if (still) fadeIn(androidx.compose.animation.core.snap()) else slideInVertically { -it } + fadeIn(),
        exit = if (still) fadeOut(androidx.compose.animation.core.snap()) else slideOutVertically { -it } + fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp, start = 16.dp, end = 16.dp),
    ) {
        val e = current ?: return@AnimatedVisibility
        val (asset, accent, title, sub) = when (e) {
            is FxEvent.Loot -> Banner("chest", C.Amber, if (e.count > 1) "${e.count} loot drops!" else "${e.percent}% loot!", "${e.title} · +${e.gold} gold")
            is FxEvent.StreakKept -> Banner("flame", Color(0xFFFF8A4D), "${e.days} day streak!", "Kept glowing. See you tomorrow.")
            is FxEvent.Surprise -> Banner(e.asset, Color(e.accent), e.title, e.sub)
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.Surface2)
                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                // P7-09 A11Y-8/A11Y-12: read out politely when it appears; the tap that closes it has a spoken name.
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                .clickable(onClickLabel = "Close") { visible = false }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (still) FxStill(asset, Modifier.size(52.dp)) else FxLottie(asset, Modifier.size(52.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = accent, fontWeight = FontWeight.Black, fontSize = 16.sp)
                Text(sub, color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private data class Banner(val asset: String, val accent: Color, val title: String, val sub: String)

// ------------------------------------------------------------------------------------------ building blocks

/** Plays one of the app's own Lottie files (assets/fx/<name>.json) once, or on a loop. */
@Composable
fun FxLottie(name: String, modifier: Modifier = Modifier, loop: Boolean = false, speed: Float = 1f) {
    val composition by rememberLottieComposition(LottieCompositionSpec.Asset("fx/$name.json"))
    val progress by animateLottieCompositionAsState(composition, iterations = if (loop) LottieConstants.IterateForever else 1, speed = speed)
    LottieAnimation(composition, { progress }, modifier)
}

/** P7-09 A11Y-8: the last frame of one of the app's Lottie files, not moving (still banners). */
@Composable
fun FxStill(name: String, modifier: Modifier = Modifier) {
    val composition by rememberLottieComposition(LottieCompositionSpec.Asset("fx/$name.json"))
    LottieAnimation(composition, { 1f }, modifier)
}

/** Shakes sideways for a moment each time [trigger] goes up. */
fun Modifier.shake(trigger: Int, strength: Dp = 6.dp): Modifier = composed {
    val t = remember { Animatable(1f) }
    LaunchedEffect(trigger) { if (trigger > 0) { t.snapTo(0f); t.animateTo(1f, tween(420, easing = LinearEasing)) } }
    val px = with(LocalDensity.current) { strength.toPx() }
    offset { IntOffset((sin(t.value * 6 * Math.PI) * px * (1 - t.value)).roundToInt(), 0) }
}

/** Last numbers shown on screen, so a bar can animate from what you saw before to what it is now. */
object Seen {
    private val values = mutableMapOf<String, Int>()
    fun get(key: String): Int? = synchronized(values) { values[key] }
    fun put(key: String, v: Int) = synchronized(values) { values[key] = v }
}

/**
 * A health bar that takes hits like in a fighting game: when [hp] dropped since you last saw it,
 * the bar shakes, the lost part flashes white and drains away, and the damage floats up.
 */
@Composable
fun HitBar(key: String, hp: Int, maxHp: Int, color: Color, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val motion = LocalMotion.current
    val before = remember(key) { Seen.get(key) }
    LaunchedEffect(key, hp) { Seen.put(key, hp) }
    val max = maxHp.coerceAtLeast(1)
    val hit = before != null && before > hp && motion != MotionLevel.OFF
    val front = remember(key) { Animatable(((if (hit) before!! else hp).toFloat() / max).coerceIn(0f, 1f)) }
    val ghost = remember(key) { Animatable(front.value) }
    val float = remember(key) { Animatable(if (hit && motion == MotionLevel.FULL) 0f else 1f) }
    var shakes by remember(key) { mutableIntStateOf(0) }
    val target = (hp.toFloat() / max).coerceIn(0f, 1f)
    LaunchedEffect(key, hp) {
        if (front.value == target && ghost.value == target) return@LaunchedEffect
        val bigHit = ghost.value > target && motion == MotionLevel.FULL
        delay(if (bigHit) 250 else 0)
        if (bigHit) shakes++
        launch { front.animateTo(target, tween(if (bigHit) 180 else 500)) }
        delay(if (bigHit) 450 else 0)
        ghost.animateTo(target, tween(if (bigHit) 650 else 500, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(key, hp) { if (float.value < 1f) { delay(250); float.animateTo(1f, tween(900)) } }
    Box(modifier.fillMaxWidth().shake(shakes)) {
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(C.Track)) {
            // D826: 0 HP shows an empty bar (no sliver): a part is drawn only while it has some HP.
            if (ghost.value > 0f) Box(Modifier.fillMaxWidth(ghost.value.coerceAtLeast(0.001f)).fillMaxSize().clip(RoundedCornerShape(50)).background(Color(0xCCFFFFFF)))
            if (front.value > 0f) Box(
                Modifier.fillMaxWidth(front.value.coerceAtLeast(0.02f)).fillMaxSize().clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.6f), color)))
            )
        }
        if (hit && before != null && float.value < 1f) {
            Text(
                "-${before - hp}", color = color, fontWeight = FontWeight.Black, fontSize = 15.sp,
                modifier = Modifier.align(Alignment.CenterEnd).graphicsLayer {
                    translationY = -28.dp.toPx() * float.value - 6.dp.toPx()
                    alpha = (1f - float.value).coerceIn(0f, 1f)
                },
            )
        }
    }
}

/** A bar that fills up from what you saw last time (XP after a session, for example). */
@Composable
fun FillBar(key: String, value: Int, max: Int, color: Color, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val motion = LocalMotion.current
    val target = (value.toFloat() / max.coerceAtLeast(1)).coerceIn(0f, 1f)
    val before = remember(key) { Seen.get(key) }
    LaunchedEffect(key, value) { Seen.put(key, value) }
    // A level-up resets the bar: then it fills from empty.
    val start = if (before == null || motion == MotionLevel.OFF) target else (before.toFloat() / max.coerceAtLeast(1)).coerceIn(0f, 1f).let { if (it > target) 0f else it }
    val anim = remember(key) { Animatable(start) }
    LaunchedEffect(key, target) { if (anim.value != target) { delay(200); anim.animateTo(target, tween(900, easing = FastOutSlowInEasing)) } }
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(C.Track)) {
        Box(
            Modifier.fillMaxWidth(anim.value.coerceAtLeast(0.02f)).fillMaxSize().clip(RoundedCornerShape(50))
                .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.6f), color)))
        )
    }
}

/** A quick squash-and-bounce for a pressed button. Call [PopState.pop] on tap. */
class PopState { internal val scale = Animatable(1f) ; internal var pops by mutableIntStateOf(0) ; fun pop() { pops++ } }

@Composable
fun rememberPop(): PopState {
    val p = remember { PopState() }
    val motion = LocalMotion.current
    LaunchedEffect(p.pops) {
        if (p.pops == 0 || motion == MotionLevel.OFF) return@LaunchedEffect
        p.scale.snapTo(0.86f)
        p.scale.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = 600f))
    }
    return p
}

fun Modifier.pop(p: PopState): Modifier = graphicsLayer { scaleX = p.scale.value; scaleY = p.scale.value }

/** "+1 ch" that floats up from a button and fades, plus a little ring. One per tap; FULL motion only. */
@Composable
fun FloatingPlus(label: String, color: Color, taps: Int, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val live = remember { mutableStateListOf<Int>() }
    LaunchedEffect(taps) { if (taps > 0 && motion == MotionLevel.FULL) { live += taps; if (live.size > 3) live.removeAt(0) } }
    Box(modifier, contentAlignment = Alignment.Center) {
        live.forEach { id ->
            androidx.compose.runtime.key(id) {
                val t = remember { Animatable(0f) }
                LaunchedEffect(Unit) { t.animateTo(1f, tween(750, easing = FastOutSlowInEasing)); live.remove(id) }
                Box(
                    Modifier.size(46.dp).graphicsLayer {
                        scaleX = 0.6f + t.value * 1.2f; scaleY = scaleX; alpha = (1f - t.value) * 0.8f
                    }.border(2.dp, color, RoundedCornerShape(50))
                )
                Text(
                    label, color = color, fontWeight = FontWeight.Black, fontSize = 15.sp, maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        translationY = -12.dp.toPx() - 34.dp.toPx() * t.value
                        alpha = if (t.value < 0.6f) 1f else (1f - t.value) / 0.4f
                        scaleX = 0.8f + 0.25f * kotlin.math.min(1f, t.value * 4); scaleY = scaleX
                    },
                )
            }
        }
    }
}

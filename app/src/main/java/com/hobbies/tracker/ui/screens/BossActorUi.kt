package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.IntSize
import com.hobbies.tracker.rpg.BossStages
import com.hobbies.tracker.ui.bossmotion.BossMotion
import com.hobbies.tracker.ui.bossmotion.MotionRules
import com.hobbies.tracker.ui.bossmotion.Player
import com.hobbies.tracker.ui.bossmotion.Resolved
import com.hobbies.tracker.ui.bossmotion.Spec
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Boss Motion 03 (D880-D883): the living boss inside the existing boss slot of the three skin Homes. Same slot, same
 * crop rule (FULL feet on the floor line, BUST head and shoulders, WAIST waist-up fade) and the same name, HP, taps and
 * TalkBack around it; only the picture moves. Off, Android's "Remove animations", a boss without a validated binding
 * or any loading failure = the existing still figure ([SkinBossFigure] draws it as before). Display only.
 */
private val releaseScope = CoroutineScope(SupervisorJob() + BossMotion.worker)

/** Frees a player's bitmaps on the render thread (never while it is drawing a frame). */
private fun releaseLater(p: Player, ms: Long = 0) {
    releaseScope.launch {
        if (ms > 0) delay(ms)
        if (BossMotion.recent?.first === p) BossMotion.recent = null
        if (BossMotion.final !== p) p.release()
    }
}

/** The verified pose for this Home boss, or null (still art). Held with its own key, so another boss never shows. */
@Composable
internal fun rememberBossActor(hb: HomeBoss): BossMotion.Assets? {
    val motion = LocalMotion.current
    if (!BossMotion.on || motion == MotionLevel.OFF) return null
    val ctx = LocalContext.current
    val own = ownBossName(hb.boss)
    val key = BossMotion.fixtureKey ?: SkinPlusRules.key(homeBossName(hb, own))
    // The existing four-painting selector (the same one the still own-boss pictures use): 1 = fresh ... 4 = defeated.
    val pose = BossMotion.fixturePose ?: BossStages.mockPicture(hb.view.stage, hb.view.stages, hb.boss.dead && hb.view.stage >= hb.view.stages)
    // Held per boss: when this boss's painting changes (a stage step), its current pose keeps moving until the next
    // one is ready, so a heavy hit never pops to the still picture first. Another boss never shows this one's pose.
    val held = remember(key) { mutableStateOf<BossMotion.Assets?>(null) }
    LaunchedEffect(key, pose) {
        val reg = BossMotion.registry(ctx)
        val r = reg?.resolve(key, pose) as? Resolved.Actor
        held.value = if (r == null) null else BossMotion.assets(ctx, r)
    }
    return held.value
}

/** Where the 768 x 960 reference frame goes in a slot: the rest silhouette placed exactly like the still figure. */
private class Place(val k: Float, val ox: Float, val oy: Float)

private fun place(a: BossMotion.Assets, s: IntSize, crop: FigureCrop): Place {
    val r = a.rest
    val fb = FigureBounds.B(r[0], r[1], r[2], r[3], a.headX, Spec.REF_W, Spec.REF_H)
    val (src, dst) = FigureBounds.place(fb, s.width.toFloat(), s.height.toFloat(), crop)
    val k = dst[2].toFloat() / src[2].coerceAtLeast(1)
    return Place(k, dst[0] - src[0] * k, dst[1] - src[1] * k)
}

/** The visible scale, in steps, so a slot that grows a little keeps its player. */
private fun resFor(k: Float): Float = (kotlin.math.ceil(k.coerceIn(0.25f, 1f) * 8f) / 8f)

/**
 * The live actor in a slot. [hb] = the boss it stands for (null for the outgoing actor of an ending). Plays the
 * confirmed hits of this very fight once, and a confirmed completion of this title as one heavy hit and its ending.
 */
@Composable
internal fun BossActor(a: BossMotion.Assets, hb: HomeBoss, crop: FigureCrop, modifier: Modifier) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.onSizeChanged { size = it }) {
        if (size == IntSize.Zero) return@Box
        val pl = remember(a, size, crop) { place(a, size, crop) }
        val res = resFor(pl.k)
        val bedtime = false // D884 (owner): the Bedtime boss moves, is hit and falls like every other boss
        val prev = remember { arrayOfNulls<Player>(1) }
        val player = remember(a, res) {
            Player(a, res, BossMotion.fixtureEnding?.takeIf { it in 0..3 } ?: a.actor.ending).also {
                it.itemId = hb.boss.item.id; it.fightKey = BossHit.key(hb.boss); it.bedtime = bedtime
                prev[0]?.let { p -> it.adopt(p) } // a running hit continues on the next painting / slot size
                prev[0] = it
            }
        }
        DisposableEffect(player) {
            onDispose {
                if (BossMotion.final !== player) {
                    // Kept a moment, so a completion that lands just after the Home swapped bosses still finds its actor.
                    BossMotion.recent = player to System.currentTimeMillis()
                    releaseLater(player, 2_000)
                }
            }
        }
        val motion = LocalMotion.current
        val hit by BossHit.hits.collectAsState()
        LaunchedEffect(player, hit, hb.boss.hp) {
            val h = hit ?: return@LaunchedEffect
            val now = System.currentTimeMillis()
            if (MotionRules.hitPlays(h.key, h.from, h.to, h.at, BossHit.key(hb.boss), hb.boss.hp, BossHit.homeShownAt, now, bedtime, motion == MotionLevel.OFF) &&
                BossMotion.once.take("hit:${h.key}:${h.at}")
            ) player.hit(MotionRules.heavy(h.from, h.to, hb.boss.maxHp, hb.view.plan, hb.view.stages), calm = motion == MotionLevel.CALM)
            else if (player.age >= 0 && player.mode < 0 && h.key == BossHit.key(hb.boss) && hb.boss.hp != h.to) player.cancel() // Undo during the impact
        }
        val fin by BossMotion.finishes.collectAsState()
        LaunchedEffect(player, fin) {
            val f = fin ?: return@LaunchedEffect
            val now = System.currentTimeMillis()
            if (MotionRules.finishPlays(f.itemId, f.at, hb.boss.item.id, BossHit.homeShownAt, now, motion == MotionLevel.FULL, bedtime) &&
                BossMotion.once.take("fin:${f.itemId}:${f.at}")
            ) BossMotion.startFinal(player)
        }
        if (com.hobbies.tracker.BuildConfig.IS_TEST) {
            val trig by BossMotion.trigger.collectAsState()
            LaunchedEffect(player, trig) {
                val (kind, _) = trig ?: return@LaunchedEffect
                when (kind) {
                    1, 2 -> player.hit(kind == 2, calm = motion == MotionLevel.CALM)
                    3 -> if (motion == MotionLevel.FULL) BossMotion.startFinal(player)
                }
            }
        }
        ActorFrames(player, pl, crop, size, Modifier.fillMaxSize())
    }
}

/** The outgoing actor's final hit and ending, in the slot where it stood (no new boss is drawn there meanwhile). */
@Composable
internal fun BossFinal(player: Player, crop: FigureCrop, modifier: Modifier) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.onSizeChanged { size = it }) {
        if (size == IntSize.Zero) return@Box
        val pl = remember(player, size, crop) { place(player.assets, size, crop) }
        ActorFrames(player, pl, crop, size, Modifier.fillMaxSize())
    }
}

/** The clock, the render requests and the two layers (actor, effects) of one player. */
@Composable
private fun ActorFrames(player: Player, pl: Place, crop: FigureCrop, slot: IntSize, modifier: Modifier) {
    val motion = LocalMotion.current
    // D940: the waist slot (Orbit) already clips the figure at its edges, so only the rows it can show are drawn
    // (the Canvas below clips at the same bounds). The bust card (Archipelago) lets the figure reach past its
    // panel and a full figure may reach past its slot during a hit: both are always drawn whole.
    val view = remember(player, pl, slot, crop) { if (crop == FigureCrop.WAIST) visibleRows(player, pl, slot) else null }
    androidx.compose.runtime.SideEffect { player.view = view }
    var frame by remember(player) { mutableStateOf<Player.Frame?>(null) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycle, player) {
        // Hidden or in the background: every running effect stops; on return only the idle loop resumes.
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) { player.cancel(); if (BossMotion.final === player) BossMotion.final = null; BossMotion.kickPx = Offset.Zero; BossMotion.shadow = 1f }
        }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs); BossMotion.kickPx = Offset.Zero; BossMotion.shadow = 1f }
    }
    LaunchedEffect(player, motion, pl) {
        val busy = java.util.concurrent.atomic.AtomicBoolean(false)
        var dirty = true
        var last = 0L
        fun request() {
            if (!busy.compareAndSet(false, true)) { dirty = true; return }
            dirty = false
            val q = player.req()
            if (BossMotion.inline) { player.render(q)?.let { frame = it }; busy.set(false); return }
            launch(BossMotion.worker) {
                val f = runCatching { player.render(q) }.onFailure { android.util.Log.w("BossMotion", "frame: ${it.message}") }.getOrNull()
                launch(kotlinx.coroutines.Dispatchers.Main) { if (f != null) frame = f; busy.set(false) }
            }
        }
        // An ending only plays with Full motion: switching to Calm or Off mid-way ends it at once.
        if (motion != MotionLevel.FULL && BossMotion.final === player) { BossMotion.cancelAll(); return@LaunchedEffect }
        while (isActive) {
            // Calm keeps the existing still clock: the idle pose stands; only a confirmed hit plays (restrained).
            if (motion != MotionLevel.FULL && player.age < 0 && player.mode < 0 && !dirty) {
                last = 0L
                val seen = player.wake.value
                player.wake.first { it != seen }
            }
            var dt = 0.0
            androidx.compose.runtime.withFrameNanos { now -> dt = if (last == 0L) 0.0 else (now - last) * Spec.FPS / 1e9; last = now }
            player.full = motion == MotionLevel.FULL
            val changed = player.tick(dt, idle = motion == MotionLevel.FULL)
            val kk = player.kick()
            BossMotion.kickPx = Offset((kk[0] * pl.k).toFloat(), (kk[1] * pl.k).toFloat())
            BossMotion.shadow = player.shadow().toFloat()
            if (changed || dirty) request()
            if (player.done) {
                BossMotion.kickPx = Offset.Zero; BossMotion.shadow = 1f
                if (BossMotion.final === player) { BossMotion.final = null; releaseLater(player) }
                break
            }
        }
    }
    val waist = crop == FigureCrop.WAIST
    Canvas(modifier.let { if (view != null) it.clipToBounds() else it }.let { if (waist) it.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen } else it }) {
        val f = frame ?: return@Canvas
        if (player.released) return@Canvas
        val kick = BossMotion.kickPx
        val ox = pl.ox + kick.x; val oy = pl.oy + kick.y
        val r = android.graphics.RectF(ox, oy, ox + Spec.REF_W * pl.k, oy + Spec.REF_H * pl.k)
        drawIntoCanvas { c ->
            val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            if (f.actor && !f.actorBmp.isRecycled) c.nativeCanvas.drawBitmap(f.actorBmp, null, r, p)
            if (f.fxOn && !f.fxBmp.isRecycled) c.nativeCanvas.drawBitmap(f.fxBmp, null, r, p)
        }
        // D840: the waist-up figure dissolves into the sky at the frame's bottom, exactly as the still one.
        if (waist) drawRect(
            Brush.verticalGradient(0f to Color.Black, 0.55f to Color.Black.copy(alpha = 0.55f), 1f to Color.Transparent, startY = size.height * 0.80f, endY = size.height),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }
}

/**
 * D940: the part of [p]'s frame (raster px, left/top/right/bottom inclusive) that a slot of [s] clipping to its bounds
 * can show, with room for the largest stage kick (14 × 8 reference px) and the bitmap filter's neighbours; null when
 * that is the whole frame.
 */
private fun visibleRows(p: Player, pl: Place, s: IntSize): IntArray? {
    val sx = Spec.REF_W * pl.k / p.rw; val sy = Spec.REF_H * pl.k / p.rh
    val m = 16f * pl.k
    val l = kotlin.math.floor((-pl.ox - m) / sx).toInt() - 3; val r = kotlin.math.ceil((s.width - pl.ox + m) / sx).toInt() + 3
    val t = kotlin.math.floor((-pl.oy - m) / sy).toInt() - 3; val b = kotlin.math.ceil((s.height - pl.oy + m) / sy).toInt() + 3
    if (l <= 0 && t <= 0 && r >= p.rw - 1 && b >= p.rh - 1) return null
    return intArrayOf(l.coerceAtLeast(0), t.coerceAtLeast(0), r.coerceAtMost(p.rw - 1), b.coerceAtMost(p.rh - 1))
}

/** The stage shake for the boss stage's own scenery (actor and local scenery move together; text and controls stay). */
internal fun Modifier.bossShake(): Modifier = graphicsLayer { translationX = BossMotion.kickPx.x; translationY = BossMotion.kickPx.y }

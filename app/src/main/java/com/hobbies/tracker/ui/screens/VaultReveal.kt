package com.hobbies.tracker.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.rpg.Celebration
import com.hobbies.tracker.rpg.Fanfare
import com.hobbies.tracker.rpg.MarkGuard
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RevealSteps
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpg.VaultEntry
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.story.Cinematic
import com.hobbies.tracker.ui.components.Confetti
import com.hobbies.tracker.ui.components.HoloSticker
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.fx.CelebrationStyle
import com.hobbies.tracker.ui.fx.Feedback
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * P6-03 (D252, D254; design `master-kit/reports/P6-02_P6-03_design.md` §3.3): the step-up reveal of one vault line,
 * opened by tapping it on Hero › Overview › Reward vault. It starts at the line's own level (Secret, Hint or Preview),
 * builds up (D252 "full"), and each "Reveal" shows one level more; "Later" and "Reveal" are equal buttons and
 * "Reveal all" goes straight to Full. The line is marked revealed the moment Full is first on screen (D254, skip
 * included), through the store's token-bound reveal ([com.hobbies.tracker.rpg.RpgStore.revealVault]): a reveal from
 * before a restore or an online replacement changes nothing. Leaving before Full keeps it ready. Viewing never pays.
 *
 * In the car and in quiet hours nothing opens (D187/D188/D252: it waits; the list and "Reveal all" stay usable); with
 * "Remove animations" or Motion Reduced/Off the reveal is still (no build-up, burst, sound or buzz). If a drive starts or
 * quiet hours begin while it is open, it closes (a line not yet at Full stays ready). Hosted once at the top of the app
 * (never inside a scrolling list).
 */
object VaultReveal {
    /** The open line's id, or null. */
    var openId by mutableStateOf<String?>(null)
    var openShow by mutableStateOf(Celebration.Show.FULL)
    internal var openStart by mutableIntStateOf(Vault.PREVIEW)
    internal var openToken: MarkGuard.Token? = null
    /** A button press sent by the Hobbies Test hooks ("next", "all", "later", "done"); the view takes it and clears it. */
    var command by mutableStateOf<String?>(null)

    // What happened (Hobbies Test checks only; never saved).
    @Volatile var opens: Int = 0
    @Volatile var waits: Int = 0
    @Volatile var levelShown: Int = 0
    @Volatile var fullShown: Int = 0
    @Volatile var saved: Int = 0
    @Volatile var laters: Int = 0
    @Volatile var closedByWait: Int = 0
    @Volatile var builds: Int = 0
    @Volatile var sounds: Int = 0
    @Volatile var lastStill: Boolean = false
    @Volatile var lastAlt: String = ""

    /**
     * Opens line [id] if it may open now; otherwise returns the reason to show (the reward is already yours either way).
     * The situation is read now (Motion.celebrationNow: quiet hours and driving first).
     */
    suspend fun request(ctx: android.content.Context, id: String): String? {
        val store = ctx.rpgStore
        val e = store.state.value.vault.entries.firstOrNull { it.id == id } ?: return "That reward is no longer in the vault list. Nothing is lost."
        val show = Celebration.show(Motion.celebrationNow(ctx))
        if (!Celebration.opens(e, show)) {
            waits++
            return Celebration.notNow(e, Motion.driving(ctx.repo.prefs.get()))
        }
        val token = store.vaultToken() ?: return "Couldn't open the vault right now. Nothing is lost."
        openToken = token
        openStart = RevealSteps.start(e) ?: Vault.FULL
        openShow = show
        command = null
        opens++
        openId = id
        return null
    }

    fun close() { openId = null; openToken = null; command = null }
}

/** P6-03: the one host of [VaultReveal] (placed at the top of the app, next to the big moments). */
@Composable
fun VaultRevealHost() {
    val id = VaultReveal.openId ?: return
    val ctx = LocalContext.current
    val st by ctx.rpgStore.state.collectAsState()
    val live = st.vault.entries.firstOrNull { it.id == id }
    // A restore, a replacement or an Undo while it is open: a line that is gone or taken back closes the view.
    if (live == null || live.state == Vault.REVOKED) { LaunchedEffect(id) { VaultReveal.close() }; return }
    val density = LocalDensity.current
    Dialog(
        onDismissRequest = { VaultReveal.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        // The reveal decides FULL or STILL itself; inside, the app's own effects (confetti) follow that choice.
        val level = if (VaultReveal.openShow == Celebration.Show.FULL) MotionLevel.FULL else MotionLevel.OFF
        // Review lesson (P6-02p): a Dialog gets its own LocalDensity, which would drop the app's text size.
        CompositionLocalProvider(LocalMotion provides level, LocalDensity provides density) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                RevealView(live, VaultReveal.openStart, VaultReveal.openShow != Celebration.Show.FULL, VaultReveal.openToken)
            }
        }
    }
}

@Composable
private fun RevealView(e: VaultEntry, start: Int, still: Boolean, token: MarkGuard.Token?) {
    val ctx = LocalContext.current
    val id = e.id
    // Review: kept across a screen rotation (the Activity is recreated; the open line itself is held by VaultReveal).
    var level by androidx.compose.runtime.saveable.rememberSaveable(id) { mutableIntStateOf(start) }
    val buildMs = remember(id) { Celebration.revealBuildMs(start, if (still) Celebration.Show.STILL else Celebration.Show.FULL) }
    var anticipating by androidx.compose.runtime.saveable.rememberSaveable(id) { mutableStateOf(buildMs > 0) }
    val build = remember(id) { Animatable(0f) }
    val flip = remember(id) { Animatable(0f) }
    val burst = remember(id) { Animatable(1f) }
    val shine = remember(id) { Animatable(-1.5f) }
    val clock = remember(id) { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    val rarity = e.rarity?.let { r -> Rarity.entries.firstOrNull { it.name == r } }
    // Review: at Secret nothing about the reward shows, its colour included (one neutral gold until it steps up).
    val color = if (level <= Vault.SECRET) SEALED
        else Color(rarity?.color ?: when (e.cls) { "level" -> 0xFFFFD27A; "kill" -> 0xFFFF5A7A; "home" -> 0xFF9BE38B; else -> 0xFFFFC850 })
    // Clock and build-up are read only in the draw and layer phases (no recomposition per frame).
    LaunchedEffect(still) { if (!still) { val t0 = withFrameMillis { it }; while (true) { clock.longValue = withFrameMillis { it } - t0 } } }
    LaunchedEffect(id) {
        VaultReveal.lastStill = still
        if (anticipating) { VaultReveal.builds++; build.animateTo(1f, tween(buildMs, easing = LinearEasing)); anticipating = false }
    }
    // D252: a drive starting or quiet hours beginning while it is open closes it (nothing presents then).
    LaunchedEffect(id) {
        while (true) {
            delay(5_000)
            if (Motion.celebrationNow(ctx) == CelebrationStyle.WAIT) { VaultReveal.closedByWait++; VaultReveal.close(); break }
        }
    }
    // D254: revealed the moment Full is on screen (also after "Reveal all"); bound to the save it was opened from.
    LaunchedEffect(level) {
        VaultReveal.levelShown = level
        VaultReveal.lastAlt = Vault.shown(e.copy(level = level, state = if (level >= Vault.FULL) Vault.REVEALED else Vault.READY)).let { "${it.first}. ${it.second}" }
        if (level < Vault.FULL) return@LaunchedEffect
        VaultReveal.fullShown++
        val first = Vault.unseen(e)
        // Review: the save is not cancelled when the view closes right after Full (Done, Back, a restore).
        if (first && kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { ctx.rpgStore.revealVault(setOf(id), token) }) VaultReveal.saved++
        if (still || !first) return@LaunchedEffect
        // Sound and buzz only where the app's rules allow them, checked again right now (night and driving win).
        val now = Motion.celebrationNow(ctx)
        val quiet = now == CelebrationStyle.WAIT
        if (Feedback.allowSound(Feedback.soundOn(ctx), quiet, Feedback.ringerNormal(ctx), now)) { VaultReveal.sounds++; launch { Fanfare.play(if (e.big) e.cls else "loot", rarity) } }
        if (Feedback.allowVibration(Feedback.vibrateOn(ctx), quiet, now)) Feedback.buzz(ctx)
        burst.snapTo(0f)
        launch { burst.animateTo(1f, tween(1400, easing = FastOutSlowInEasing)) }
        delay(250); shine.snapTo(-1.5f); shine.animateTo(1.5f, tween(1300, easing = FastOutSlowInEasing))
    }
    fun step(to: Int) {
        if (anticipating) { anticipating = false; scope.launch { build.snapTo(1f) }; if (to <= level) return }
        if (still) { level = to; return }
        scope.launch { flip.animateTo(90f, tween(170)); level = to; flip.snapTo(-90f); flip.animateTo(0f, tween(220, easing = FastOutSlowInEasing)) }
    }
    fun later() { if (level < Vault.FULL) VaultReveal.laters++; VaultReveal.close() }
    LaunchedEffect(VaultReveal.command) {
        when (VaultReveal.command) {
            "next" -> if (anticipating) step(level) else if (level < Vault.FULL) step(RevealSteps.next(level))
            "all" -> step(Vault.FULL)
            "later" -> later()
            "done" -> VaultReveal.close()
        }
        VaultReveal.command = null
    }
    androidx.activity.compose.BackHandler { later() }
    fun k() = if (anticipating) build.value else 1f
    fun sec() = clock.longValue / 1000f
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { if (anticipating) step(level) }) {
        // The cached brushes follow the colour (neutral at Secret, the reward's own from Hint on).
        androidx.compose.runtime.key(color) {
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val bg = Brush.verticalGradient(listOf(Color(0xFF120B1C), Color(0xFF07050B)))
            val c = Offset(size.width / 2, size.height * 0.42f)
            val r = size.maxDimension * 0.75f
            val rays = Path().apply {
                for (i in 0 until 14) {
                    val a = i * 2 * PI / 14
                    moveTo(c.x, c.y)
                    lineTo(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat())
                    lineTo(c.x + (r * cos(a + 0.12)).toFloat(), c.y + (r * sin(a + 0.12)).toFloat())
                    close()
                }
            }
            val rayBrush = Brush.radialGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent), c, r)
            val glow = Brush.radialGradient(listOf(color.copy(alpha = 0.45f), Color.Transparent), c, size.minDimension * 0.6f)
            onDrawBehind {
                drawRect(bg)
                if (still) return@onDrawBehind
                val k = k(); val sec = sec()
                val lit = if (anticipating) k else (0.45f + 0.15f * (level - Vault.SECRET))
                rotate(sec * 12f, c) { drawPath(rays, rayBrush, alpha = lit.coerceIn(0f, 1f), blendMode = BlendMode.Plus) }
                val n = if (anticipating) 60 else 24
                for (i in 0 until n) {
                    val r1 = Cinematic.hash(11, i, 1); val r2 = Cinematic.hash(11, i, 2)
                    val life = ((sec * (0.35f + 0.5f * k) + r1) % 1f)
                    val rad = size.minDimension * (0.75f - 0.6f * life)
                    val ang = r2 * 6.28f + life * (3f + 4f * k)
                    val pos = Offset(c.x + cos(ang) * rad, c.y + sin(ang) * rad * 1.2f)
                    val s = size.minDimension * 0.012f
                    drawCircle(MOTE, s * 2, pos, alpha = 0.2f * life, blendMode = BlendMode.Plus)
                    drawCircle(MOTE, s * 0.8f, pos, alpha = 0.8f * life, blendMode = BlendMode.Plus)
                }
                if (burst.value < 1f) for (i in 0 until 70) {
                    val a = Cinematic.hash(29, i, 1) * 6.28f
                    val d = burst.value * size.minDimension * (0.35f + 0.5f * Cinematic.hash(29, i, 2))
                    val pos = Offset(c.x + cos(a) * d, c.y + sin(a) * d + burst.value * burst.value * size.height * 0.08f)
                    drawCircle(color.copy(alpha = (1f - burst.value)), size.minDimension * 0.008f, pos)
                }
                drawCircle(glow, size.minDimension * 0.6f, c, alpha = lit.coerceIn(0f, 1f))
            }
        })
        }
        if (burst.value < 1f && !still) Confetti(Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.Center).padding(bottom = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            RevealCard(e, level, color, { shine.value }, Modifier.graphicsLayer {
                val k = k(); val sec = sec()
                val pulse = if (anticipating) 1f + (0.02f + 0.05f * k) * sin(sec * (5f + 22f * k)) else 1f
                val shake = if (anticipating && k > 0.6f) (k - 0.6f) * 18f * sin(sec * 60f) else 0f
                rotationY = flip.value; scaleX = pulse; scaleY = pulse; translationX = shake
                cameraDistance = 12f * density
            })
            Spacer(Modifier.height(18.dp))
            val full = level >= Vault.FULL
            val (title, text) = if (anticipating) "Something stirs…" to "Tap to open"
            else Vault.shown(e.copy(level = level, state = if (full) Vault.REVEALED else Vault.READY))
            // TalkBack reads one line per level (title and text), never more than the level shows (spoiler rails, D170).
            Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, color = if (full && !anticipating) color else Color(0xFFFFF4E4), fontSize = 24.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                if (text.isNotEmpty()) Text(text, color = C.Muted, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp))
                if (full && !anticipating) Text("Already yours since you earned it.", color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (anticipating) {
                // D252: Skip is always there; it goes to the line's own level (never past it: one level per Reveal).
                SecondaryButton("Skip", { step(level) }, Modifier.align(Alignment.CenterHorizontally))
            } else if (level < Vault.FULL) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Design §3.3: "Reveal" and "Later" are equal buttons; the vault never forces a look.
                    SecondaryButton("Reveal", { step(RevealSteps.next(level)) }, Modifier.weight(1f))
                    SecondaryButton("Later", { later() }, Modifier.weight(1f))
                }
                TextButton(onClick = { step(Vault.FULL) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Reveal all", color = C.Muted) }
            } else PrimaryButton("Done", { VaultReveal.close() }, Modifier.fillMaxWidth())
        }
    }
}

/** The kind of reward as a picture when there is no sticker art (no spoiler: the kind is what Hint already shows). */
internal fun revealGlyph(cls: String): String = when (cls) {
    "level" -> "⬆️"
    "kill" -> "⚔️"
    "sticker" -> "🌟"
    "home" -> "🏰"
    "freeze" -> "❄️"
    "first-win" -> "🥇"
    "combo" -> "🔥"
    com.hobbies.tracker.rpg.Cards.CARD_MOMENT -> "🃏"
    Vault.LEGACY -> "📜"
    else -> if (cls.startsWith("story")) "📖" else "🎁"
}

@Composable
private fun RevealCard(e: VaultEntry, level: Int, color: Color, shine: () -> Float, modifier: Modifier) {
    val sticker = e.sticker?.let { Stickers.byId[it] }
    Box(
        modifier.size(220.dp, 320.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF1A1224))
            .border(4.dp, GOLD_FRAME, RoundedCornerShape(18.dp)).padding(10.dp).clip(RoundedCornerShape(10.dp))
            .semantics { contentDescription = if (level <= Vault.SECRET) "A sealed reward card" else "Reward card" },
        contentAlignment = Alignment.Center,
    ) {
        when {
            // Secret: a sealed sigil, nothing about the reward.
            level <= Vault.SECRET -> Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF2B1B45), Color(0xFF140C22))))
                val c = center; val r = size.minDimension * 0.34f
                for (i in 0 until 3) drawCircle(Color(0xFFFFD98A).copy(alpha = 0.55f - i * 0.12f), r * (1f - i * 0.22f), c, style = Stroke(2.5f))
                for (i in 0 until 8) {
                    val a = i * PI / 4
                    drawLine(Color(0xFFFFD98A).copy(alpha = 0.6f), c, Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat()), strokeWidth = 2f)
                }
                drawCircle(Brush.radialGradient(listOf(Color(0x88FFD98A), Color.Transparent), c, r * 0.6f), r * 0.6f, c)
            }
            else -> {
                Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(color.copy(alpha = if (level == Vault.HINT) 0.45f else 0.3f), Color(0xFF140C22)))))
                val a = when (level) { Vault.HINT -> 0.0f; Vault.PREVIEW -> 0.55f; else -> 1f }
                if (level == Vault.HINT) Text("?", color = color, fontSize = 96.sp, fontWeight = FontWeight.Black)
                else if (sticker != null) HoloSticker(sticker, true, Modifier.size(170.dp).alpha(a))
                else Text(revealGlyph(e.cls), fontSize = 96.sp, modifier = Modifier.alpha(a))
                if (level >= Vault.FULL) Canvas(Modifier.fillMaxSize()) {
                    val sh = shine()
                    if (sh <= -1.4f || sh >= 1.4f) return@Canvas
                    val x = size.width * (0.5f + sh * 0.6f)
                    drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent),
                        Offset(x - size.width * 0.25f, 0f), Offset(x + size.width * 0.25f, size.height * 0.3f)), blendMode = BlendMode.Plus)
                }
            }
        }
        // Corner gems in the reward's colour (D232 card look: gold frame, gems).
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension * 0.035f
            for (p in listOf(Offset(r * 1.6f, r * 1.6f), Offset(size.width - r * 1.6f, r * 1.6f), Offset(r * 1.6f, size.height - r * 1.6f), Offset(size.width - r * 1.6f, size.height - r * 1.6f))) {
                drawCircle(Brush.radialGradient(listOf(Color.White, color, color.copy(alpha = 0.4f)), p, r), r, p)
            }
        }
    }
}

private val GOLD_FRAME = Brush.linearGradient(listOf(Color(0xFFFFE7A3), Color(0xFFB8862F), Color(0xFFFFF1C4), Color(0xFF9C6B1F)))
private val MOTE = Color(0xFFFFE3A0)
private val SEALED = Color(0xFFFFD98A)

package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.SkinFontFiles
import com.hobbies.tracker.ui.theme.Skins

/**
 * Phase 8 Mythic (D850): the shared kit of the nine Motion V screens (Hero C, Companions E, Village A, Wardrobe A,
 * Library E, Card book K, Stats C, Settings L, Sanctuary A), one layout each across Arena, Archipelago and Orbit. The skin
 * only brings its colours, light, weather and art ([Mythic.tokens]). Sizes follow the approved V geometry (390 × 844
 * reference units = dp): status 32, header 54, side 16, gap 9, panel radius 15–16; headings 23, sections 19, body 15,
 * secondary 13.
 *
 * Motion (Mythic): existing elements only. Light that moves, sweeps, translation, tilt and frame animation; never an
 * automatic zoom in or out. Every loop stops with Motion Off (which follows Android's "remove animations") and while the
 * screen is not drawn (Compose stops frame callbacks off screen and in the background).
 */
object Mythic {
    /** True in the three new skins (the real app stays on the current look until the owner's gate, D812). */
    val on: Boolean get() = !legacyForShots && Skins.current in Skin.NEW

    /** Local screen captures only (the "before" pictures): draw the skins with the 1357 layouts. Never set by the app. */
    @androidx.annotation.VisibleForTesting internal var legacyForShots = false

    @androidx.compose.runtime.Immutable
    data class Tokens(
        val skin: Skin,
        val canvas: Color,
        val surface: Color,
        val accent: Color,
        val onAccent: Color,
        /** The second, cooler detail (Arena coral selection, Archipelago sea light, Orbit ice-blue rims). */
        val detail: Color,
        val text: Color,
        val muted: Color,
        val line: Color,
        val hp: Color,
        /** 0 Arena, 1 Archipelago, 2 Orbit: the suffix of the supplied study art. */
        val index: Int,
    )

    fun tokens(skin: Skin): Tokens = when (skin) {
        Skin.ARCHIPELAGO -> Tokens(skin, Color(0xFF032327), Color(0xFF0A3739), Color(0xFFFFDA78), Color(0xFF231A06), Color(0xFF6FE3D0),
            Color(0xFFFFFFF4), Color(0xFFC9E4DC), Color(0xFF2C5C5C), Color(0xFFFF7A7E), 1)
        Skin.ORBIT -> Tokens(skin, Color(0xFF080E1A), Color(0xFF111E33), Color(0xFFFFA855), Color(0xFF1C0F04), Color(0xFFA9D8FF),
            Color(0xFFF8F9FB), Color(0xFFCAD2DE), Color(0xFF2A3956), Color(0xFFFF7A7E), 2)
        else -> Tokens(Skin.ARENA, Color(0xFF061529), Color(0xFF0F2540), Color(0xFFA5DCFF), Color(0xFF061323), Color(0xFFFF7B83),
            Color(0xFFF7FBFF), Color(0xFFC3D5E8), Color(0xFF29405F), Color(0xFFFF7A7E), 0)
    }

    val current: Tokens get() = tokens(Skins.current)

    /**
     * A picture's asset name: the supplied study art first (Hobbies Test only, from the private local folder; never in
     * this public repository), then the public fallback. [SkinArt.remember] takes the first that exists.
     */
    fun art(study: String, vararg fallback: String): String = (listOf("my_$study") + fallback).joinToString("|")

    /** The skin's sky band behind every header (Arena colosseum, Archipelago sea, Orbit deep space). */
    fun sky(t: Tokens): String = when (t.index) {
        1 -> art("sky1", "archipelago_sea", "archipelago_hero")
        2 -> art("sky2", "orbit_stars", "orbit_hero")
        else -> art("sky0", "arena_colosseum", "arena_hero")
    }

    /** Heading/body family: the V screens use one clean grotesque in all skins (Inter, bundled, SIL OFL). */
    val font: FontFamily get() = SkinFontFiles.inter

    val h1: TextStyle get() = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 28.sp)
    val h2: TextStyle get() = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 27.sp, lineHeight = 31.sp)
    val h3: TextStyle get() = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 24.sp)
    val body: TextStyle get() = TextStyle(fontFamily = font, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp)
    val bodyBold: TextStyle get() = body.copy(fontWeight = FontWeight.Bold)
    val small: TextStyle get() = TextStyle(fontFamily = font, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 17.sp)
    val label: TextStyle get() = TextStyle(fontFamily = font, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 15.sp)
    val eyebrow: TextStyle get() = TextStyle(fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, lineHeight = 14.sp, letterSpacing = 1.2.sp)

    const val SIDE = 16
    const val GAP = 9
    const val RADIUS = 15
    const val PIC_RADIUS = 16
}

/** The current screen's tokens (provided by [MythicPage]). */
val LocalMythic = staticCompositionLocalOf { Mythic.tokens(Skin.ARENA) }

/** Motion helpers: pure timing rules (unit-tested) and the composables that run them. */
object MythicMotion {
    /** Smoothstep u²(3−2u), the HP fill and the bar fills. */
    fun smooth(u: Float): Float { val x = u.coerceIn(0f, 1f); return x * x * (3f - 2f * x) }

    /** Entry stagger: element [i] starts [STAGGER_MS] after the one before. */
    const val STAGGER_MS = 65
    const val ENTER_MS = 520

    /** Progress 0..1 of element [i] at [ms] after entry. */
    fun enter(i: Int, ms: Long): Float = smooth(((ms - i * STAGGER_MS) / ENTER_MS.toFloat()).coerceIn(0f, 1f))

    /** A 0..1 loop clock that runs while motion is on (one still frame at [rest] when off). */
    @Composable
    fun loop(periodMs: Int, rest: Float = 0f): State<Float> {
        val m = LocalMotion.current
        if (m == MotionLevel.OFF) return remember(rest) { mutableStateOf(rest) }
        val tr = rememberInfiniteTransition(label = "mythic")
        val p = if (m == MotionLevel.CALM) periodMs * 3 / 2 else periodMs
        return tr.animateFloat(0f, 1f, infiniteRepeatable(tween(p, easing = LinearEasing), RepeatMode.Restart), label = "loop")
    }

    /** A 0..1 entry clock that runs once per screen entry (1 at once with motion off). */
    @Composable
    fun entry(totalMs: Int = 1400): State<Float> {
        val m = LocalMotion.current
        val a = remember { Animatable(if (m == MotionLevel.OFF) 1f else 0f) }
        LaunchedEffect(Unit) { if (m != MotionLevel.OFF) a.animateTo(1f, tween(totalMs, easing = LinearEasing)) }
        return a.asState()
    }
}

/** Staggered arrival of element [index]: fades in and rises 14 dp, no scaling. [clock] = [MythicMotion.entry] (0..1 of 1.4 s). */
fun Modifier.mythicEnter(clock: State<Float>, index: Int): Modifier = graphicsLayer {
    val p = MythicMotion.enter(index, (clock.value * 1400).toLong())
    alpha = p
    translationY = (1f - p) * 14.dp.toPx()
}

/** A slow diagonal light sweep over a picture (Mythic "changing light"). [phase] 0..1. */
fun Modifier.lightSweep(phase: State<Float>, color: Color = Color.White, strength: Float = 0.16f): Modifier = drawWithContent {
    drawContent()
    val p = phase.value
    // The band crosses during the first 45 % of the loop, then rests (a sweep, not a constant shimmer).
    val k = (p / 0.45f)
    if (k in 0f..1f) {
        val w = size.width
        val x = -w * 0.6f + k * w * 2.2f
        drawRect(
            Brush.linearGradient(
                0f to Color.Transparent, 0.45f to color.copy(alpha = strength), 0.55f to color.copy(alpha = strength), 1f to Color.Transparent,
                start = Offset(x, 0f), end = Offset(x + w * 0.5f, size.height),
            ),
            blendMode = BlendMode.Screen,
        )
    }
}

/**
 * One Mythic page: the skin's sky band with its living light behind the header, the header (back, title, actions) and
 * the content. Edge to edge (D57): the sky runs behind the status bar.
 */
@Composable
fun MythicPage(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    titleEnd: (@Composable () -> Unit)? = null,
    content: @Composable (top: Dp) -> Unit,
) {
    val t = Mythic.current
    // Motion VI.2 (D873): one shared clock for every VI.2 light on this page (none when VI.2 is off).
    val vi2 = if (Vi2.on) rememberMythicSeconds() else null
    CompositionLocalProvider(LocalMythic provides t, LocalVi2Clock provides vi2) {
        Box(Modifier.fillMaxSize().background(t.canvas)) {
            MythicSky(t)
            val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            // The content starts under the header as measured (it grows past 54 dp with large text).
            var header by remember { mutableStateOf(54.dp) }
            val density = androidx.compose.ui.platform.LocalDensity.current
            content(status + header)
            MythicHeader(title, onBack, status, actions, titleEnd) { px -> with(density) { px.toDp() }.let { if (it != header) header = it } }
        }
    }
}

/**
 * The sky band: the skin's theme art faded into the canvas. Motion animates only the art itself (never added shapes):
 * Arena and Archipelago breathe slowly in light, Orbit's nebula drifts sideways (never a zoom).
 */
@Composable
fun MythicSky(t: Mythic.Tokens = LocalMythic.current, height: Dp = 300.dp) {
    val art = SkinArt.remember(Mythic.sky(t))
    val light = MythicMotion.loop(if (t.index == 2) 13100 else 7800)
    Box(Modifier.fillMaxWidth().height(height).clearAndSetSemantics { }) {
        if (art != null) Image(
            art, null, Modifier.fillMaxSize().graphicsLayer {
                val wave = kotlin.math.sin(light.value * 2 * Math.PI).toFloat()
                if (t.index == 2) translationX = wave * 10.dp.toPx()
                alpha = if (t.index == 2) 0.92f else 0.84f + 0.06f * wave
            },
            contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
        )
        // Fade the band into the canvas.
        Canvas(Modifier.fillMaxSize()) { drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.35f to t.canvas.copy(alpha = 0.25f), 1f to t.canvas)) }
        // VI.2: the header's own light (roof rays and lanterns, sunset glitter, or the night band and stars).
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.55f).vi2Panel(Vi2Fx.Panel.SKY, skinIndex = t.index))
    }
}

@Composable
private fun MythicHeader(title: String, onBack: (() -> Unit)?, status: Dp, actions: @Composable RowScope.() -> Unit, titleEnd: (@Composable () -> Unit)?, onHeight: (Int) -> Unit) {
    val t = LocalMythic.current
    Row(
        Modifier.fillMaxWidth().padding(top = status).heightIn(min = 54.dp).onSizeChanged { onHeight(it.height) }.padding(start = if (onBack != null) 6.dp else Mythic.SIDE.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) MythicIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
        Text(title, color = t.text, style = Mythic.h1, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() })
        titleEnd?.invoke()
        actions()
    }
}

/** A 48 dp icon button (TalkBack reads [label]). */
@Composable
fun MythicIconButton(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = LocalMythic.current.text, size: Dp = 22.dp) {
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = tint, modifier = Modifier.size(size)) }
}

/** The segmented tabs (Map | Walk | Regions | Sanctuary …): 42 high, radius 13, the active one filled with the accent. */
@Composable
fun MythicTabs(labels: List<String>, selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = LocalMythic.current
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp)).background(t.surface.copy(alpha = 0.78f))
            .border(1.dp, t.line, RoundedCornerShape(13.dp)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            Box(
                // The whole 48 dp height is the touch target; the lit segment is drawn 4 dp inside it.
                Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Tab, onClickLabel = l) { onPick(i) }.semantics { this.selected = on }
                    .padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (on) Brush.verticalGradient(listOf(t.accent, t.accent.copy(alpha = 0.86f))) else Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))),
                contentAlignment = Alignment.Center,
            ) {
                Text(l, color = if (on) t.onAccent else t.text.copy(alpha = 0.86f), style = Mythic.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
            }
        }
    }
}

/** A panel: the skin's surface, a hairline rim, radius 15. */
@Composable
fun MythicPanel(modifier: Modifier = Modifier, glow: Boolean = false, padding: PaddingValues = PaddingValues(15.dp), content: @Composable () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Box(
        modifier.clip(shape).background(Brush.verticalGradient(listOf(t.surface.copy(alpha = 0.92f), t.surface.copy(alpha = 0.80f))))
            .border(1.dp, if (glow) t.accent.copy(alpha = 0.55f) else t.line.copy(alpha = 0.9f), shape).padding(padding),
    ) { content() }
}

/** The primary button (47 high, radius 15, the accent's soft gradient and glow). */
@Composable
fun MythicPrimary(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, minHeight: Dp = 47.dp) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Row(
        modifier.heightIn(min = minHeight).clip(shape)
            .background(Brush.verticalGradient(listOf(t.accent.copy(alpha = if (enabled) 1f else 0.4f), lerpColor(t.accent, Color.Black, 0.14f).copy(alpha = if (enabled) 1f else 0.4f))))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = t.onAccent, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(9.dp)) }
        Text(label, color = t.onAccent, style = Mythic.bodyBold.copy(fontSize = 16.sp), textAlign = TextAlign.Center)
    }
}

/** The secondary button (surface, rim). */
@Composable
fun MythicSecondary(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, minHeight: Dp = 47.dp) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Row(
        modifier.heightIn(min = minHeight).clip(shape).background(t.surface.copy(alpha = 0.9f)).border(1.dp, t.line, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = t.text, modifier = Modifier.size(19.dp)); Spacer(Modifier.width(9.dp)) }
        Text(label, color = t.text.copy(alpha = if (enabled) 1f else 0.5f), style = Mythic.bodyBold, textAlign = TextAlign.Center)
    }
}

/** A small dark pill (label on art, "Wearing", "Open landscape"). */
@Composable
fun MythicPill(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, on: Boolean = false) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier.clip(shape).background(Color(0xE0060B14)).border(1.dp, if (on) t.accent else t.text.copy(alpha = 0.28f), shape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = t.text, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, color = if (on) t.accent else t.text, style = Mythic.label, maxLines = 1)
    }
}

/** A rounded picture (cropped, never zoomed by motion), with an optional dark scrim at the bottom for a label. */
@Composable
fun MythicPicture(img: ImageBitmap?, modifier: Modifier, radius: Dp = Mythic.PIC_RADIUS.dp, scrim: Boolean = false, alignment: Alignment = Alignment.Center, content: @Composable BoxScope.() -> Unit = {}) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(radius)
    Box(modifier.clip(shape).background(t.surface)) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = alignment)
        if (scrim) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f))))
        content()
    }
}

/** A thin track with a fill (XP, HP, hobby bars), 7 high, radius 9. [fill] 0..1 (already animated by the caller). */
@Composable
fun MythicBar(fill: Float, color: Brush, modifier: Modifier = Modifier, track: Color = Color(0x33FFFFFF)) =
    MythicBar({ fill }, color, modifier, track)

/**
 * The same bar with its fill read while drawing (big test part 1): an entry animation then redraws only the bar, not the
 * whole screen around it, on every frame.
 */
@Composable
fun MythicBar(fill: () -> Float, color: Brush, modifier: Modifier = Modifier, track: Color = Color(0x33FFFFFF), vi2Id: Int? = null) {
    // VI.2 (D873): the meter's light runs only inside the filled part (an empty bar stays empty).
    val sec = if (vi2Id != null && vi2Lights()) LocalVi2Clock.current else null
    val unit = vi2Unit()
    val k = LocalMythic.current.index
    val pen = remember { Vi2Fx.Pen() }
    val clip = remember { androidx.compose.ui.graphics.Path() }
    Canvas(modifier.height(7.dp).clearAndSetSemantics { }) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        val w = size.width * fill().coerceIn(0f, 1f)
        if (w > 0f) {
            val fw = w.coerceAtLeast(size.height)
            drawRoundRect(color, size = size.copy(width = fw), cornerRadius = r)
            if (sec != null && vi2Id != null) {
                clip.reset(); clip.addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, fw, size.height, r))
                clipPath(clip) {
                    scale(unit, unit, Offset.Zero) { with(Vi2Fx) { panel(pen, k, Vi2Fx.Panel.METER, vi2Id, loop(sec.value), (fw / unit).toDouble(), (size.height / unit).toDouble()) } }
                }
            }
        }
    }
}

fun lerpColor(a: Color, b: Color, f: Float): Color = androidx.compose.ui.graphics.lerp(a, b, f)

/** A section row: a 19 sp heading and an optional trailing link ("All tools ›"). */
@Composable
fun MythicSection(title: String, link: String? = null, onLink: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val t = LocalMythic.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = t.text, style = Mythic.h3, modifier = Modifier.weight(1f).semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (link != null && onLink != null) Text(link, color = t.accent, style = Mythic.small.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onLink).heightIn(min = 48.dp).widthIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 14.dp))
    }
}

/**
 * Big test part 2 (D864): words in a fixed-size frame (a place label, a card name, boss HP numbers) grow with the
 * phone's text size only up to [max] times, like the tab labels (B11), so they are never cut off; at normal text size
 * (and up to [max]) nothing changes.
 */
@Composable
fun capSp(size: androidx.compose.ui.unit.TextUnit, max: Float = 1.3f): androidx.compose.ui.unit.TextUnit {
    val s = LocalDensity.current.fontScale
    return if (s <= max || !size.isSp) size else size * (max / s)
}

/** The same cap for a whole text style (its size and line height). */
@Composable
fun androidx.compose.ui.text.TextStyle.capScale(max: Float = 1.3f): androidx.compose.ui.text.TextStyle {
    val s = LocalDensity.current.fontScale
    if (s <= max) return this
    val k = max / s
    return copy(fontSize = if (fontSize.isSp) fontSize * k else fontSize, lineHeight = if (lineHeight.isSp) lineHeight * k else lineHeight)
}

/** Density-independent px helper for draw code. */
@Composable
fun dpPx(v: Dp): Float = with(LocalDensity.current) { v.toPx() }

/**
 * A running clock in seconds for Mythic loops: advances on frames while motion is on, pauses off screen and in the
 * background (no frames are delivered then); stays at 0 with Motion Off. Read it only while drawing.
 */
@Composable
fun rememberMythicSeconds(): State<Float> {
    val m = LocalMotion.current
    val s = remember { mutableStateOf(0f) }
    val saver = com.hobbies.tracker.ui.fx.PowerSave.on
    LaunchedEffect(m, saver) {
        // Big test part 1 (rule 10): in the car and at bedtime (CALM) the ambient scenes stand still where they are, like
        // the current look's boss and Sanctuary; no frames are asked for. Battery saver: half the frames (PowerSave).
        if (m != MotionLevel.FULL) { if (m == MotionLevel.OFF) s.value = 0f; return@LaunchedEffect }
        val gapMs = if (saver) 1000L / com.hobbies.tracker.rpg.SceneMotion.SAVER_FPS else 0L
        var last = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { now ->
                if (last != 0L) s.value += ((now - last).coerceAtMost(100_000_000L)) / 1e9f
                last = now
            }
            if (gapMs > 0) kotlinx.coroutines.delay(gapMs)
        }
    }
    return s
}

/**
 * Archipelago (D850): a fine light travelling around a card's real rounded edge (green media, red boss), one lap per
 * [periodS] seconds over a faint rim. Drawn on top; never changes the card's size.
 */
fun Modifier.travelBorder(sec: State<Float>, color: Color, periodS: Float, radius: Dp): Modifier = drawWithCache {
    // Big test part 2 (D864): the edge, its measure and the trail piece are made once per size, not every frame.
    val r = radius.toPx()
    val inset = 1.dp.toPx()
    val path = androidx.compose.ui.graphics.Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(inset, inset, size.width - inset, size.height - inset, androidx.compose.ui.geometry.CornerRadius(r)))
    }
    val pm = androidx.compose.ui.graphics.PathMeasure().apply { setPath(path, false) }
    val len = pm.length
    val seg = androidx.compose.ui.graphics.Path()
    val rim = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx())
    val wide = androidx.compose.ui.graphics.drawscope.Stroke(6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    val thin = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    onDrawWithContent {
        drawContent()
        drawPath(path, color.copy(alpha = 0.30f), style = rim)
        if (len <= 0f) return@onDrawWithContent
        val head = ((sec.value / periodS) % 1f) * len
        val tail = len * 0.22f
        // The trail fades out behind the head in steps (cheap; no shader per frame).
        val steps = 10
        for (k in 0 until steps) {
            val a = head - tail * (k + 1) / steps
            val b = head - tail * k / steps
            seg.rewind()
            fun piece(from: Float, to: Float) { pm.getSegment(from, to, seg, true) }
            if (a < 0f) { piece(len + a, len); piece(0f, b.coerceAtLeast(0f)) } else piece(a, b)
            val f = 1f - k / steps.toFloat()
            drawPath(seg, color.copy(alpha = 0.22f * f), style = wide)
            drawPath(seg, color.copy(alpha = 0.95f * f), style = thin)
        }
    }
}

/**
 * A moving light across a cut-out figure, masked to its silhouette (soft falloff, never a rectangle): the figure is
 * drawn into its own layer and the light only lands where the figure is.
 */
fun Modifier.silhouetteLight(sec: State<Float>, color: Color, periodS: Float, strength: Float = 0.22f): Modifier =
    graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val p = (sec.value / periodS) % 1f
        val w = size.width
        val x = -w * 0.5f + p * w * 2f
        drawRect(
            Brush.linearGradient(
                0f to Color.Transparent, 0.42f to color.copy(alpha = strength * 0.4f), 0.5f to color.copy(alpha = strength), 0.58f to color.copy(alpha = strength * 0.4f), 1f to Color.Transparent,
                start = Offset(x - w * 0.35f, 0f), end = Offset(x + w * 0.35f, size.height * 0.6f),
            ),
            blendMode = BlendMode.SrcAtop,
        )
    }

/** Arena weather over a whole stage: falling rain, the roof light breathing and reflections on the wet floor. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.arenaWeather(t: Float, floor: Float = 0.78f, rain: Boolean = true, light: Boolean = true) {
    val w = size.width; val h = size.height
    if (light) arenaLight(t, floor)
    if (rain) arenaRain(t)
}

/** The roof light and floor reflections of [arenaWeather]. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.arenaLight(t: Float, floor: Float) {
    val w = size.width; val h = size.height
    // Roof light: soft beams from the top centre, breathing (screen blend, faded at every edge).
    val breath = 0.5f + 0.5f * kotlin.math.sin(t * 2 * Math.PI.toFloat() / 6.2f)
    for (k in -2..2) {
        val cx = w * (0.46f + k * 0.075f) + kotlin.math.sin(t * 0.7f + k) * 4.dp.toPx()
        val top = 0f
        drawPath(androidx.compose.ui.graphics.Path().apply {
            moveTo(cx - 5.dp.toPx(), top); lineTo(cx + 5.dp.toPx(), top)
            lineTo(cx + w * 0.11f, h * floor); lineTo(cx - w * 0.11f, h * floor); close()
        }, Brush.verticalGradient(listOf(Color(0xFFCDE9FF).copy(alpha = 0.06f + 0.06f * breath), Color.Transparent), startY = top, endY = h * floor), blendMode = BlendMode.Screen)
    }
    // Floor reflections: a few soft highlights sliding slowly on the wet floor.
    for (k in 0 until 4) {
        val fx = ((t / (9f + k * 1.7f) + k * 0.27f) % 1f) * w * 1.3f - w * 0.15f
        val fy = h * (floor + 0.05f + k * 0.04f)
        drawOval(Brush.radialGradient(listOf(Color(0xFFBFE2FF).copy(alpha = 0.16f), Color.Transparent), center = Offset(fx, fy), radius = w * 0.18f),
            topLeft = Offset(fx - w * 0.18f, fy - 6.dp.toPx()), size = androidx.compose.ui.geometry.Size(w * 0.36f, 12.dp.toPx()), blendMode = BlendMode.Screen)
    }
}

/** The rain of [arenaWeather]. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.arenaRain(t: Float) {
    val w = size.width; val h = size.height
    // Rain: thin slanted streaks, a fixed set of drops falling at their own speeds (no allocation per frame beyond lines).
    val drops = 70
    for (i in 0 until drops) {
        val seed = (i * 7919) % 1000 / 1000f
        val speed = 0.9f + seed * 0.8f
        val x0 = ((i * 0.6180339f) % 1f) * w
        val y = (((t * speed * 0.9f) + seed) % 1f) * (h + 40.dp.toPx()) - 20.dp.toPx()
        val len = (10 + seed * 12).dp.toPx()
        val x = x0 + (y / h) * 18.dp.toPx()
        drawLine(Color(0xFFD7ECFF).copy(alpha = 0.10f + seed * 0.16f), Offset(x, y), Offset(x + 2.5.dp.toPx(), y + len), strokeWidth = 1.dp.toPx())
    }
}

package com.hobbies.tracker.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent

/** A soft colored halo behind a component. */
fun Modifier.glow(color: Color, radius: Dp = 24.dp, alpha: Float = 0.35f): Modifier = glow(color, radius) { alpha }

/** P7-09 PERF-10: like [glow], with the strength read while drawing (a pulsing glow redraws without recomposing). */
fun Modifier.glow(color: Color, radius: Dp, alpha: () -> Float): Modifier = drawBehind {
    val r = radius.toPx()
    drawRoundRect(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = alpha()), Color.Transparent),
            center = center,
            radius = maxOf(size.width, size.height) / 2 + r,
        ),
        topLeft = Offset(-r, -r),
        size = Size(size.width + 2 * r, size.height + 2 * r),
        cornerRadius = CornerRadius(r * 2),
    )
}

/** Progress bar with a glowing fill. Null means unknown total: shows a gentle shimmer stub. */
@Composable
fun GlowBar(fraction: Float?, color: Color, modifier: Modifier = Modifier, height: Dp = 6.dp, announce: Boolean = true, track: Color = C.Track) {
    // B16: the bar fills smoothly; shorter when calm, instant with Motion Off (in-app or Android's Remove animations).
    val ms = com.hobbies.tracker.ui.fx.HeroMotion.barFillMs(com.hobbies.tracker.ui.fx.LocalMotion.current)
    val anim = animateFloatAsState(fraction ?: 0f, if (ms == 0) snap() else tween(ms), label = "bar")
    // P7-09d (A11Y-10): TalkBack hears how far along the bar is (or "in progress" when the total is unknown). [announce] =
    // false where a merged parent already says the percentage, so it isn't read twice.
    val range = glowBarRange(fraction)
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(track)
            .then(if (announce) Modifier.semantics { progressBarRangeInfo = range } else Modifier)
    ) {
        if (fraction != null) {
            // P7-09d (PERF-10): the moving fill is read while drawing, so the fill animation redraws without recomposing.
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val f = anim.value
                    if (f.isNaN() || f <= 0f) return@drawBehind // D826: zero shows an empty bar
                    val w = size.width * f.coerceIn(0.02f, 1f)
                    // Fills from the start side, like the old fillMaxWidth child (mirrored in right-to-left languages).
                    val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                    val x0 = if (rtl) size.width - w else 0f
                    drawRoundRect(
                        brush = Brush.horizontalGradient(listOf(color.copy(alpha = 0.6f), color), startX = if (rtl) size.width else 0f, endX = if (rtl) x0 else w),
                        topLeft = Offset(x0, 0f),
                        size = Size(w, size.height),
                        cornerRadius = CornerRadius(size.height / 2),
                    )
                }
            )
        } else if (com.hobbies.tracker.ui.fx.LocalMotion.current != com.hobbies.tracker.ui.fx.MotionLevel.FULL) {
            // B12: Reduced or Off motion: a still, faint stub instead of the moving shimmer.
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.25f), Color.Transparent))))
        } else {
            val t = rememberInfiniteTransition(label = "s")
            val x = t.animateFloat(0f, 1f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "x")
            // P7-09d (PERF-10): the shimmer position is read in the draw phase only (no recomposition every frame).
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val p = x.value.coerceIn(0f, 1f)
                    drawRect(Brush.horizontalGradient(0f to Color.Transparent, p to color.copy(alpha = 0.45f), 1f to Color.Transparent))
                }
            )
        }
    }
}

/** P7-09d (A11Y-10): what a [GlowBar] tells TalkBack; null (unknown total) is an indeterminate bar. */
internal fun glowBarRange(fraction: Float?): ProgressBarRangeInfo =
    if (fraction == null || fraction.isNaN()) ProgressBarRangeInfo.Indeterminate
    else ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)

/**
 * P5-12 (B33-T04, rest of O05/DEF-17): the title card -> detail route. The NavHost sits in a shared-transition layout;
 * covers marked [shared] on Home, Library and the detail page grow into each other (key `cover-<id>`), only at the FULL
 * motion level (Reduced/Off, night and driving keep the plain change). Separate from the collectible card book.
 */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
val LocalSharedCovers = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.animation.SharedTransitionScope?> { null }
val LocalCoverAnim = androidx.compose.runtime.compositionLocalOf<androidx.compose.animation.AnimatedVisibilityScope?> { null }

@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
private fun sharedCover(item: Item?, on: Boolean): Modifier {
    val sts = LocalSharedCovers.current
    val anim = LocalCoverAnim.current
    if (!on || item == null || sts == null || anim == null || com.hobbies.tracker.ui.fx.LocalMotion.current != com.hobbies.tracker.ui.fx.MotionLevel.FULL) return Modifier
    return with(sts) { Modifier.sharedElement(rememberSharedContentState("cover-${item.id}"), anim) }
}

/** Cover art with a tasteful fallback (moment emoji on a tinted gradient). */
@Composable
fun Cover(
    item: Item?, modifier: Modifier = Modifier, emojiSize: Int = 28, fallbackUrl: String? = null, alignment: Alignment = Alignment.Center, shared: Boolean = false,
    /** Wave 1 (D786): what to draw without artwork (Home's bookmark fallback); null = the moment's emoji as before. */
    fallback: (@Composable BoxScope.() -> Unit)? = null,
) {
    val accent = item?.moment?.accent ?: C.Violet
    val placeholder: @Composable BoxScope.() -> Unit = fallback ?: {
        Box(
            Modifier.fillMaxSize().background(Brush.linearGradient(listOf(accent.copy(alpha = 0.45f), C.Surface2))),
            contentAlignment = Alignment.Center,
        ) { Text(item?.moment?.emoji ?: "✨", fontSize = emojiSize.sp) }
    }
    Box(sharedCover(item, shared).then(modifier).background(C.Surface2)) {
        val url = item?.coverUrl ?: fallbackUrl
        if (url == null) placeholder()
        else SubcomposeAsyncImage(
            model = url,
            contentDescription = item?.title,
            contentScale = ContentScale.Crop,
            alignment = alignment,
            modifier = Modifier.fillMaxSize(),
            loading = { placeholder() },
            error = {
                val alt = item?.bannerUrl
                if (alt != null && alt != url) SubcomposeAsyncImage(model = alt, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), error = { placeholder() })
                else placeholder()
            },
        )
    }
}

/** A burst of falling confetti, played once. */
@Composable
fun Confetti(modifier: Modifier = Modifier) {
    // B12 closeout: confetti only at the FULL motion level (not with Motion Reduced/Off, Android's "Remove
    // animations", at night or while driving), wherever it is used.
    if (com.hobbies.tracker.ui.fx.LocalMotion.current != com.hobbies.tracker.ui.fx.MotionLevel.FULL) return
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(2600, easing = LinearEasing)) }
    val pieces = remember {
        val rnd = kotlin.random.Random(7)
        val colors = listOf(C.Amber, C.Rose, C.Violet, Color(0xFF5EEAD4), C.Success, Color(0xFF8EA2FF))
        List(70) {
            floatArrayOf(rnd.nextFloat(), rnd.nextFloat() * 0.5f, 0.6f + rnd.nextFloat() * 0.9f, rnd.nextFloat() * 360f, (rnd.nextFloat() - 0.5f) * 0.4f, colors.indices.random(rnd).toFloat())
        }.map { it to colors[it[5].toInt()] }
    }
    val t = progress.value
    if (t >= 1f) return
    Canvas(modifier) {
        pieces.forEach { (p, color) ->
            val x = (p[0] + p[4] * t) * size.width
            val y = (-0.1f - p[1] + t * p[2] * 1.6f) * size.height
            if (y < -20f || y > size.height + 20f) return@forEach
            rotate(p[3] + t * 720f * p[2], Offset(x, y)) {
                drawRect(color.copy(alpha = (1f - t).coerceIn(0f, 1f) * 0.95f + 0.05f), topLeft = Offset(x - 5f, y - 9f), size = Size(10f, 18f))
            }
        }
    }
}

/** Text that rolls up when it changes, like a counter ticking over. */
@Composable
fun RollingText(text: String, color: Color, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = 1) {
    AnimatedContent(
        targetState = text,
        transitionSpec = { (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut()) },
        label = "roll",
        modifier = modifier,
    ) { t -> Text(t, color = color, style = style, maxLines = maxLines) }
}

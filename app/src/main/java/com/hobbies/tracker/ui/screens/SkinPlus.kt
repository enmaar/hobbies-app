package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.SkinType

/**
 * Phase 8 P1 Plus (D828): the pure rules of the Plus Homes (unit-tested). A title's (or boss's) own panoramic card
 * picture is found by a short hash of its normalised name, so no title or creature name is written in the code.
 */
object SkinPlusRules {
    /** The key of a name: the first 16 hex of SHA-256 of the lower-cased name with single spaces. */
    fun key(name: String): String {
        val norm = name.trim().lowercase().split(Regex("\\s+")).joinToString(" ")
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(norm.toByteArray())
        return d.joinToString("") { "%02x".format(it) }.take(16)
    }

    /** The skin's file-name word (assets/skins/media_<key>_<word>). */
    fun word(skin: Skin): String = when (skin) { Skin.ARCHIPELAGO -> "archipelago"; Skin.ORBIT -> "orbit"; else -> "arena" }

    /**
     * The card's skin fade from left to right (x, opacity of the skin's background), after the approved Plus cards: the
     * picture stays sharp in the left third and the text side darkens for contrast.
     */
    val FADE = listOf(0f to 0f, 0.23f to 0.05f, 0.36f to 0.48f, 0.54f to 0.63f, 0.79f to 0.67f, 1f to 0.77f)
    /** D861 character cards: a lighter fade, so the title's scene stays recognisable behind the text (owner 2026-12-23). */
    val FADE_PANO = listOf(0f to 0f, 0.30f to 0f, 0.42f to 0.30f, 0.60f to 0.42f, 1f to 0.55f)
    /** Where the text starts: right of the hero (who fills the left ~38 % of a character card). */
    fun textStart(pano: Boolean) = if (pano) 0.40f else 0.35f

    /** Where the Orbit nodes sit: centre distance and node size as fractions of the astrolabe picture's width. */
    const val ORBIT_NODE_R = 0.404f
    const val ORBIT_NODE = 0.30f
    /** The whole Orbit assembly (astrolabe plus the nodes reaching past it) as a multiple of the astrolabe's width. */
    const val ORBIT_SPAN = 2 * (ORBIT_NODE_R + ORBIT_NODE / 2)

    /**
     * Orbit Constellation (D840): the stage in reference units (709 x 799, the approved picture's stage from the top of
     * the screen to the boss's name). Five places sit at the approved spots (from the top, clockwise, your order); any
     * other count goes round an ellipse through the same area. Node outer diameters: idle 144, picked 156.
     */
    const val C_W = 709f
    const val C_H = 799f
    const val C_NODE = 144f
    const val C_NODE_SEL = 156f
    private val C_FIVE = listOf(354f to 171f, 593f to 377f, 502f to 651f, 207f to 651f, 116f to 377f)
    fun constellationNode(i: Int, n: Int): Pair<Float, Float> {
        if (n == 5) return C_FIVE[i]
        val a = Math.toRadians(-90.0 + i * 360.0 / n.coerceAtLeast(1))
        return (354.5f + 245f * kotlin.math.cos(a).toFloat()) to (420f + 250f * kotlin.math.sin(a).toFloat())
    }

    /** The orbital paths (centre x, centre y, radius x, radius y, tilt in degrees, drawn in front of the boss) in reference units. */
    data class Orbit(val cx: Float, val cy: Float, val rx: Float, val ry: Float, val tilt: Float, val front: Boolean)
    val C_ORBITS = listOf(
        Orbit(365f, 560f, 345f, 45f, -18f, front = true),
        Orbit(370f, 300f, 330f, 150f, -20f, front = false),
        Orbit(360f, 520f, 362f, 118f, -14f, front = false),
    )

    /** The point at fraction [f] (0..1) of a polyline, smoothly between its points (Orbit's gliding glints). Pure. */
    fun along(pts: List<Pair<Float, Float>>, f: Float): Pair<Float, Float> {
        if (pts.size < 2) return pts.firstOrNull() ?: (0f to 0f)
        val p = f.coerceIn(0f, 1f) * (pts.size - 1)
        val k = p.toInt().coerceAtMost(pts.size - 2)
        val u = p - k
        val (x0, y0) = pts[k]; val (x1, y1) = pts[k + 1]
        return (x0 + (x1 - x0) * u) to (y0 + (y1 - y0) * u)
    }

    /**
     * Points of an orbit in reference units, in drawing order; [front] = the near half (its lower side, which passes in
     * front of the boss), else the far half (behind). Pure, for tests and the cached paths.
     */
    fun orbitPoints(o: Orbit, front: Boolean, steps: Int = 72): List<Pair<Float, Float>> {
        val c = kotlin.math.cos(Math.toRadians(o.tilt.toDouble())).toFloat()
        val sn = kotlin.math.sin(Math.toRadians(o.tilt.toDouble())).toFloat()
        val from = if (front) 0.0 else Math.PI
        return (0..steps).map { k ->
            val t = from + Math.PI * k / steps
            val ex = o.rx * kotlin.math.cos(t).toFloat(); val ey = o.ry * kotlin.math.sin(t).toFloat()
            (o.cx + ex * c - ey * sn) to (o.cy + ex * sn + ey * c)
        }
    }
}

/** The card's soft skin fade over its picture (live text sits on the darker right). */
private fun fadeBrush(bg: Color, pano: Boolean = false) = Brush.horizontalGradient(*(if (pano) SkinPlusRules.FADE_PANO else SkinPlusRules.FADE).map { (x, a) -> x to bg.copy(alpha = a) }.toTypedArray())

/**
 * Plus (D828): the shared panoramic media card of every medium. The title's own panorama for this skin when there is one;
 * else its cover, sharp in the left third over a soft full-width copy; else the moment's themed picture. Bold white title
 * from ~35 % of the width with the live progress under it, the moment's app as one icon in the upper right (48 dp, spoken
 * "Open in <app>"). Tap = the title's page. The footprint is stable per skin ([height] at normal text; taller text grows it).
 */
@Composable
internal fun SkinMediaCard(
    skin: Skin, m: Moment, item: Item?, height: Dp, progress: String?, extra: String?,
    onOpen: (() -> Unit)?, openSpoken: String?, onOpenItem: (() -> Unit)?, empty: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(17.dp)
    val ramp = SkinType.current
    val pano = item?.let { SkinArt.remember("media_" + SkinPlusRules.key(it.title) + "_" + SkinPlusRules.word(skin)) }
    Box(
        Modifier.fillMaxWidth().heightIn(min = height).clip(shape).background(C.Surface)
            .border(1.dp, C.Violet.copy(alpha = 0.55f), shape)
            // D850 Mythic: Archipelago's fine green light travelling round the media card.
            .let { if (skin == Skin.ARCHIPELAGO) it.travelBorder(rememberMythicSeconds(), Color(0xFF53FFAD), 6f, 17.dp) else it }
            .let { mod -> if (onOpenItem != null && item != null) mod.clickable(onClickLabel = "Open ${item.title}", onClick = onOpenItem) else mod },
    ) {
        // The picture layer (decorative).
        Box(Modifier.matchParentSize().clearAndSetSemantics { }) {
            when {
                // Owner 2026-12-23: the title character cards put the face in the upper part; crop mostly from the bottom so heads stay.
                pano != null -> Image(pano, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = androidx.compose.ui.BiasAlignment(-1f, -0.6f))
                item?.bannerUrl?.isNotEmpty() == true -> coil.compose.AsyncImage(
                    item.bannerUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.CenterStart,
                )
                item?.coverUrl?.isNotEmpty() == true -> {
                    // The soft full-width copy: the cover enlarged and dimmed (no blur effect: cheap on every GPU).
                    Cover(item, Modifier.fillMaxSize().graphicsLayer { alpha = 0.45f; scaleX = 1.15f; scaleY = 1.15f })
                    Cover(
                        item,
                        Modifier.fillMaxHeight().fillMaxWidth(0.42f)
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                drawRect(Brush.horizontalGradient(0.62f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                            },
                        alignment = Alignment.TopCenter,
                    )
                }
                else -> ThemedFallback(m)
            }
            Box(Modifier.matchParentSize().background(fadeBrush(C.Bg, pano != null)))
        }
        Row(Modifier.matchParentSize(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.fillMaxWidth(SkinPlusRules.textStart(pano != null)))
            Column(Modifier.weight(1f).padding(end = 52.dp, top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.Center) {
                if (item == null) { empty?.invoke(); return@Column }
                Text(item.title, color = Color.White, style = (ramp?.section ?: com.hobbies.tracker.ui.theme.W1.heading).copy(fontWeight = FontWeight.Bold, fontSize = capSp(26.sp), lineHeight = capSp(30.sp), shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.75f), androidx.compose.ui.geometry.Offset(0f, 2f), 8f)), maxLines = 2, overflow = TextOverflow.Ellipsis)
                progress?.let { Text(it, color = C.Violet, style = com.hobbies.tracker.ui.theme.W1.secondary.copy(fontSize = capSp(17.sp)), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                extra?.let { Text(it, color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta.capScale(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (onOpen != null && openSpoken != null) Box(
            Modifier.align(Alignment.TopEnd).size(48.dp)
                .semantics(mergeDescendants = true) { contentDescription = openSpoken }
                .clickable(onClickLabel = openSpoken, role = Role.Button, onClick = onOpen),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(Color.Black.copy(alpha = 0.45f)).border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** A card with no picture at all: the skin's own moment picture, never another title's art. */
@Composable
private fun BoxScope.ThemedFallback(m: Moment) {
    val art = SkinArt.remember("pmoment_" + SkinHomeRules.asset(m) + "|moment_" + SkinHomeRules.asset(m))
    if (art != null) Image(art, null, Modifier.fillMaxHeight().fillMaxWidth(0.5f).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent { drawContent(); drawRect(Brush.horizontalGradient(0.55f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) },
        contentScale = ContentScale.Crop)
    else Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(C.Surface2, C.Bg))), contentAlignment = Alignment.CenterStart) {
        Text(m.emoji, fontSize = 40.sp, modifier = Modifier.padding(start = 24.dp))
    }
}

/**
 * Plus (D828): the one quiet row above the dock in every skin: Today (live count; tap = today's details) | Up next (the
 * queued title; one tap to the queue, "Add next" when empty) | What now?. Three equal 48 dp+ targets, fine dividers.
 */
@Composable
internal fun SkinQuickRow(
    done: Int, goal: Int, todayOpen: Boolean, onToday: () -> Unit,
    m: Moment?, next: Item?, onQueue: () -> Unit, onAddNext: () -> Unit, onWhatNow: () -> Unit,
) {
    val accent = C.Violet
    val small = com.hobbies.tracker.ui.theme.W1.meta.copy(fontSize = 16.sp)
    val big = LocalDensity.current.fontScale > 1.3f
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        val cell = @Composable { label: String, spoken: String, onClick: () -> Unit, top: @Composable () -> Unit, bottom: String? ->
            Column(
                Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp))
                    .semantics(mergeDescendants = true) { contentDescription = spoken }
                    .clickable(onClickLabel = label, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                top()
                bottom?.let { Text(it, color = C.Text.copy(alpha = 0.88f), style = small, maxLines = if (big) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
            }
        }
        val divider = @Composable { Box(Modifier.width(1.dp).height(34.dp).background(C.Line.copy(alpha = 0.7f))) }
        cell("Show today's details", "Today, $done of $goal moments", onToday, {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Today", color = accent, style = small)
                Icon(if (todayOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = accent, modifier = Modifier.size(18.dp))
            }
        }, "$done/$goal moments")
        divider()
        val label = if (next != null) "Open the ${m?.label ?: ""} queue".replace("  ", " ") else "Add a title to Up next"
        cell(label, if (next != null) "Up next, ${next.title}" else "Up next, add a title", if (next != null) onQueue else onAddNext, {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Up next", color = accent, style = small)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = accent, modifier = Modifier.size(18.dp))
            }
        }, next?.title ?: "Add next")
        divider()
        cell("Pick something for now", "What now?", onWhatNow, {
            Icon(Icons.Filled.AutoAwesome, null, tint = accent, modifier = Modifier.size(22.dp))
        }, "What now?")
    }
}

/** A widthless helper so the stage code can ask for a Plus picture by moment (pmoment, else the pilot's moment art). */
internal fun plusMoment(m: Moment) = "pmoment_" + SkinHomeRules.asset(m) + "|moment_" + SkinHomeRules.asset(m)


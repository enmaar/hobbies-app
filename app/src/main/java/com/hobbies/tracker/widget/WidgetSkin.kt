package com.hobbies.tracker.widget

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Box
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import com.hobbies.tracker.appScope
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.Skins
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Phase 8 widgets restyle (D945-D947): the home-screen widgets wear the phone's skin (Arena, Archipelago, Orbit), the
 * same colours, frames and corners as the app's Mythic screens. Look only: the same widgets, data, taps, +1, Undo and
 * looks (Cozy dark, Glass, Minimal, Cover) as before.
 *
 *  - The skin is the one the app shows ([Skins], kept on this phone only in [Skins.FILE], D812). Widgets only READ it:
 *    nothing new is saved, synced or backed up.
 *  - [Skin.CLASSIC] (the real app until D895) draws exactly what the widgets drew before: every value of [CLASSIC] is
 *    the old constant (a unit test checks), so the real app's widgets don't change.
 *  - A skin switch redraws every placed widget ([watch], registered once at app start).
 */
data class WPal(
    val skin: Skin,
    val bg: Color,
    /** A row or tile plane (the old WCard). */
    val card: Color,
    val text: Color,
    val muted: Color,
    val faint: Color,
    /** Streak flame and gold numbers (the old WAmber). */
    val gold: Color,
    /** The skin's filled-control colour (+1, progress, labels); null = the moment's own colour (the current look). */
    val primary: Color?,
    /** Icon and text on [primary]. */
    val onPrimary: Color,
    /** A thin frame around rows and tiles; null = no frame (the current look). */
    val frame: Color?,
    /** Progress bar track. */
    val track: Color,
    /** The small dark tag behind text on a picture (name tags, emoji chips). */
    val chip: Color,
    /** The dark veil laid over a cover backdrop (rows of the big widget, Cozy "Now"). */
    val veil: Color,
    /** Corners: the whole widget, a row/tile, a cover. */
    val outer: Dp,
    val inner: Dp,
    val cover: Dp,
    /** HP fill when low / healthy; the "saved" green. */
    val hpLow: Color,
    val good: Color,
) {
    val isClassic: Boolean get() = skin == Skin.CLASSIC

    /** The control colour for a moment: the skin's primary, or (current look) the moment's own colour. */
    fun accent(momentColor: Color): Color = primary ?: momentColor

    /** Text/icon colour on [accent] (the current look keeps its dark ink on every moment colour). */
    val onAccent: Color get() = if (primary == null) WBg else onPrimary
}

object WidgetSkin {
    /** Today's widget colours, exactly (the values in WidgetUi.kt, HobbyWidget and the hero widgets before D945). */
    val CLASSIC = WPal(
        skin = Skin.CLASSIC, bg = WBg, card = WCard, text = WText, muted = WMuted, faint = WFaint, gold = WAmber,
        primary = null, onPrimary = WBg, frame = null, track = Color(0x33FFFFFF), chip = Color(0x99130F1A),
        veil = Color(0xC8140F1C), outer = 26.dp, inner = 18.dp, cover = 10.dp,
        hpLow = Color(0xFFFF5A7A), good = Color(0xFF9BE38B),
    )

    /** The widget colours of one skin, from the skin's own palette and corners (ui/theme/Skins.kt, read only). */
    fun of(skin: Skin): WPal {
        if (skin == Skin.CLASSIC) return CLASSIC
        val p = skin.palette
        val primary = p.primary ?: WAmber
        return WPal(
            skin = skin, bg = p.bg, card = p.surface, text = p.text, muted = p.muted, faint = p.faint, gold = p.amber,
            primary = primary, onPrimary = p.onPrimary,
            // The Mythic screens' thin glowing edge: the primary, softly (rows, tiles and the whole widget).
            frame = primary.copy(alpha = 0.42f),
            track = p.track.copy(alpha = 0.9f).compositeOver(p.line),
            chip = p.bg.copy(alpha = 0.72f), veil = p.surface.copy(alpha = 0.80f),
            outer = skin.shape.panel.dp + 4.dp, inner = skin.shape.row.dp + 3.dp, cover = (skin.shape.row.dp - 1.dp).coerceAtLeast(6.dp),
            hpLow = p.hp, good = p.success,
        )
    }

    private val state = MutableStateFlow(Skin.CLASSIC)
    @Volatile private var watching: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** The skin the widgets draw now; collect it in a widget's composition so a switch redraws it. */
    fun flow(c: Context): StateFlow<Skin> { watch(c); return state }

    /** The skin on this phone (the real app: always the current look, like [Skins.load]). Never throws. */
    fun read(c: Context): Skin = Skins.resolve(
        if (!Skins.canSwitch) null else runCatching { c.applicationContext.getSharedPreferences(Skins.FILE, Context.MODE_PRIVATE).getString(KEY, null) }.getOrNull(),
        Skins.canSwitch,
    )

    /** The key Skins.kt writes in [Skins.FILE] (a unit test checks the two agree). */
    internal const val KEY = "skin"

    /**
     * Starts following the phone's skin once (app start, and lazily from [flow]): a switch in Settings › Appearance (or the
     * test hook) redraws every placed widget. The listener is held here (SharedPreferences keeps it only weakly).
     */
    fun watch(c: Context) {
        if (watching != null) return
        synchronized(this) {
            if (watching != null) return
            val app = c.applicationContext
            state.value = read(app)
            if (!Skins.canSwitch) { watching = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> }; return }
            val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key != null && key != KEY) return@OnSharedPreferenceChangeListener
                val now = read(app)
                if (now != state.value) {
                    state.value = now
                    app.appScope.launch { runCatching { WidgetUpdater.update(app) } }
                }
            }
            // Review 2 L4: only a listener that really registered counts, so a failed try is retried on the next call.
            runCatching { app.getSharedPreferences(Skins.FILE, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(l) }
                .onSuccess { watching = l }
        }
    }

    /** Unit tests: forget the listener and go back to the current look. */
    internal fun resetForTest() { watching = null; state.value = Skin.CLASSIC; backdrops.clear() }

    // ---- the skin's backdrop picture ----

    /** The skin's scene, from the app's own public skin art (assets/skins), never a private picture. */
    internal fun sceneAsset(skin: Skin): String? = when (skin) {
        Skin.ARENA -> "skins/arena_stage.webp"
        Skin.ARCHIPELAGO -> "skins/archipelago_map.webp"
        Skin.ORBIT -> "skins/orbit_smoke.webp"
        Skin.CLASSIC -> null
    }

    private val backdrops = ConcurrentHashMap<String, Bitmap>()

    /**
     * The widget background for [part]: the current look keeps its time-of-day gradient ([WidgetLooks.gradient], the
     * same picture, sent once); a skin draws its scene under a veil of its own colours with a soft primary glow. It is
     * never bigger than the old gradient ([w] × [h] the same size), so no widget sends more than before (payload cap).
     */
    fun backdrop(c: Context, pal: WPal, part: DayPart, w: Int = 120, h: Int = 240): Bitmap {
        if (pal.isClassic) return if (w == 120 && h == 240) WidgetLooks.gradient(part) else Art.background(part, w, h)
        val key = "${pal.skin}:${part}:${w}x$h"
        backdrops[key]?.let { return it }
        // Same pixel count as the old gradient, as square as the widget shapes allow (Crop fills tall and wide widgets).
        val b = runCatching { scene(c, pal, part, w, h) }.getOrNull() ?: plain(pal, part, w, h)
        return b.also { backdrops[key] = it }
    }

    private fun scene(c: Context, pal: WPal, part: DayPart, w: Int, h: Int): Bitmap? {
        val asset = sceneAsset(pal.skin) ?: return null
        val src = c.assets.open(asset).use { BitmapFactory.decodeStream(it) } ?: return null
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        // Centre crop of the scene to this shape.
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (w / scale).toInt().coerceAtMost(src.width); val sh = (h / scale).toInt().coerceAtMost(src.height)
        val sx = (src.width - sw) / 2; val sy = ((src.height - sh) * 0.35f).toInt()
        cv.drawBitmap(src, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        veil(cv, pal, part, w, h)
        return b
    }

    private fun plain(pal: WPal, part: DayPart, w: Int, h: Int): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawColor(pal.bg.toArgb())
        veil(cv, pal, part, w, h)
        return b
    }

    /** The skin's veil (its own bg, lighter at the top) and a soft glow of its primary; night a little darker. */
    private fun veil(cv: Canvas, pal: WPal, part: DayPart, w: Int, h: Int) {
        val night = part == DayPart.NIGHT
        val top = pal.bg.copy(alpha = if (night) 0.62f else 0.50f).toArgb()
        val bottom = pal.bg.copy(alpha = 0.90f).toArgb()
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, Shader.TileMode.CLAMP) })
        val glow = (pal.primary ?: pal.gold).copy(alpha = if (night) 0.18f else 0.26f).toArgb()
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = RadialGradient(w * 0.85f, h * 0.04f, maxOf(w, h) * 0.75f, glow, 0x00000000, Shader.TileMode.CLAMP)
        })
    }
}

private fun Color.compositeOver(under: Color): Color {
    val a = alpha + under.alpha * (1 - alpha)
    if (a == 0f) return Color.Transparent
    fun ch(x: Float, y: Float) = (x * alpha + y * under.alpha * (1 - alpha)) / a
    return Color(ch(red, under.red), ch(green, under.green), ch(blue, under.blue), a)
}

/**
 * A plane with the skin's thin frame (Glance has no borders: a frame-coloured box with the plane 1 dp inside). The
 * current look has no frame and draws exactly the plain plane it drew before.
 */
@Composable
internal fun Framed(pal: WPal, modifier: GlanceModifier, corner: Dp, plane: Color, content: @Composable () -> Unit) {
    val frame = pal.frame
    if (frame == null) {
        Box(modifier = modifier.cornerRadius(corner).background(plane)) { content() }
        return
    }
    Box(modifier = modifier.cornerRadius(corner).background(frame).padding(1.dp)) {
        Box(modifier = GlanceModifier.fillMaxSize().cornerRadius(corner - 1.dp).background(plane)) { content() }
    }
}

// ---- the four looks in a skin (the current look keeps each look's own values exactly) ----

internal fun WidgetStyle.bgOf(p: WPal): Color = if (p.isClassic) Color(bg) else p.bg
internal fun WidgetStyle.panelOf(p: WPal): Color = if (p.isClassic) Color(panel) else when (this) {
    WidgetStyle.COZY -> p.bg.copy(alpha = 0.66f)
    WidgetStyle.GLASS -> p.text.copy(alpha = 0.14f)
    else -> Color(panel)
}
internal fun WidgetStyle.textOf(p: WPal): Color = if (p.isClassic) Color(text) else p.text
internal fun WidgetStyle.mutedOf(p: WPal): Color = if (p.isClassic) Color(muted) else p.muted

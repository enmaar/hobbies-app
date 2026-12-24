package com.hobbies.tracker.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.appScope
import com.hobbies.tracker.repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime

/** Everything a widget needs to draw itself. */
data class WidgetState(
    val active: List<Item>,
    val snap: Snapshot,
    val settings: Settings,
    val covers: Map<Long, Bitmap?>,
    val blurred: Map<Long, Bitmap?>,
    val now: LocalDateTime,
    /** P7-09e: when this state's data was read (monotonic, so a clock or time-zone change can't reorder it). */
    val builtAt: Long = System.nanoTime(),
) {
    /** P4-03 closeout F04: never a pick of a switched-off moment, also while the switch settles (no +1 on it). */
    fun item(m: Moment) = if (m in settings.ui.offMoments) null else active.firstOrNull { it.moment == m && !it.setAside }
    /** Show the widget Undo button for 12 seconds after a +1. */
    val undoVisible: Boolean get() = settings.undoJson != null && System.currentTimeMillis() - settings.undoAt < 12_000
    /** Bug hunt D923: a per-title widget (Now, Moment tile) offers Undo only for ITS title's +1; the last +1 of another
     *  title (made in the app, a notification or the tile) keeps this title's +1 button instead of an Undo that would
     *  take back the other title's progress. */
    fun undoVisibleFor(itemId: Long): Boolean = undoVisible && undoItemId(settings.undoJson) == itemId
    /** P5-03a (I12 producer, D186): the streak tier {tier, days, version 1}; widgets show it from P7-07 on. */
    val streakTier: com.hobbies.tracker.rpg.DayWins.StreakTier get() = com.hobbies.tracker.rpg.DayWins.tier(snap.currentStreak)
}

private val undoNoteJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

/** The title of the pending Undo note (the +1 it would take back), or null when there is none or it can't be read. */
internal fun undoItemId(json: String?): Long? = json?.let {
    runCatching { undoNoteJson.decodeFromString(com.hobbies.tracker.data.UndoData.serializer(), it).before.id }.getOrNull()
}

/** The widget's mood changes with the time of day. */
enum class DayPart(val top: Int, val bottom: Int, val glow: Int, val greeting: String) {
    MORNING(0xFF2A1830.toInt(), 0xFF120E19.toInt(), 0x55FF9EC7, "Good morning"),
    AFTERNOON(0xFF1C1630.toInt(), 0xFF110E19.toInt(), 0x44A78BFA, "Good afternoon"),
    EVENING(0xFF33201A.toInt(), 0xFF140F16.toInt(), 0x66FFB454, "Good evening"),
    NIGHT(0xFF161C40.toInt(), 0xFF0A0A17.toInt(), 0x558EA2FF, "Cozy night");

    val accent: Color get() = Color(glow.toLong() or 0xFF000000L)

    companion object {
        fun of(t: LocalDateTime) = when (t.hour) {
            in 5..11 -> MORNING
            in 12..17 -> AFTERNOON
            in 18..21 -> EVENING
            else -> NIGHT
        }
    }
}

object WidgetData {
    /**
     * P7-09e (PERF-7): one shared copy for every moment widget (big, Now, Moment, Streak), so a change builds the widget
     * state (covers, blurred backdrops) once, not once per widget. It runs while a widget collects it and stops 5 s after
     * the last one, like the app's snapshot. A failing build is logged and started again (a little later each time),
     * so one bad build never ends the shared copy or reaches the app's scope.
     */
    fun flow(c: Context): Flow<WidgetState> = shared ?: synchronized(this) {
        shared ?: sharedFlow(c.applicationContext, c.applicationContext.appScope).also { shared = it }
    }

    @Volatile private var shared: Flow<WidgetState>? = null

    /**
     * The shared copy for a widget that starts with [initial]: a replayed state whose data was read before [initial]'s is skipped, so a
     * newly started widget never steps back to older data (P7-09e review).
     */
    fun flow(c: Context, initial: WidgetState): Flow<WidgetState> = flow(c).filter { newerOrSame(it, initial) }

    internal fun newerOrSame(s: WidgetState, initial: WidgetState): Boolean = s.builtAt - initial.builtAt >= 0

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun sharedFlow(c: Context, scope: CoroutineScope): Flow<WidgetState> =
        combine(c.repo.snapshot, c.repo.prefs.flow) { s, p -> Triple(s, p, System.nanoTime()) }.mapLatest { (s, p, readAt) -> build(c, s, p, readAt) }
            .retryWhen { e, n ->
                if (e is kotlinx.coroutines.CancellationException) return@retryWhen false
                runCatching { com.hobbies.tracker.system.CrashLog.error(c, "widget state", e) }
                kotlinx.coroutines.delay(minOf(1_000L shl n.toInt().coerceAtMost(6), 60_000L)); true
            }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)

    suspend fun load(c: Context): WidgetState {
        val readAt = System.nanoTime() // stamped before the read, so a newer shared state is never mistaken for an older one
        return build(c, c.repo.snapshotNow(), c.repo.prefs.get(), readAt)
    }

    private suspend fun build(c: Context, snap: Snapshot, settings: Settings, readAt: Long): WidgetState {
        val active = snap.items.filter { it.status == Status.ACTIVE }
        val urls = active.associate { it.id to (it.coverUrl ?: it.bannerUrl) }
        val covers = urls.mapValues { (_, u) -> u?.let { CoverCache.get(c, it) } }
        // P7-09d (PERF-7): the soft backdrop is made once per cover, not again on every widget build.
        val blurred = urls.mapValues { (id, u) -> u?.let { url -> covers[id]?.let { b -> CoverCache.blurFor(url, b) } } }
        return WidgetState(active, snap, settings, covers, blurred, LocalDateTime.now(), readAt)
    }
}

/** Covers are kept on the phone, so the widget still looks good without internet. */
object CoverCache {
    /** P7-09d (PERF-7): covers kept in memory, bounded by size (a cover is ~135 KB, so about 60 fit), not an endless map. */
    internal const val MEM_BYTES = 8 * 1024 * 1024
    private val mem = object : android.util.LruCache<String, Bitmap>(MEM_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** P7-09d (PERF-7): blurred backdrops by cover address, also bounded (each is tiny). */
    private val blurs = android.util.LruCache<String, Pair<Int, Bitmap>>(64)
    private var loader: ImageLoader? = null

    private fun key(url: String): String = MessageDigest.getInstance("MD5").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    suspend fun get(c: Context, url: String): Bitmap? = withContext(Dispatchers.IO) {
        mem.get(url)?.let { return@withContext it }
        val dir = File(c.filesDir, "covers").apply { mkdirs() }
        val file = File(dir, key(url) + ".png")
        if (file.exists()) {
            BitmapFactory.decodeFile(file.path)?.let { b -> mem.put(url, b); return@withContext b }
        }
        val l = loader ?: ImageLoader(c.applicationContext).also { loader = it }
        val bmp = runCatching {
            val req = ImageRequest.Builder(c).data(url).size(150, 225).scale(Scale.FILL).allowHardware(false).build()
            ((l.execute(req) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        }.getOrNull()?.let { centerCrop(it, 150, 225) } ?: return@withContext null
        runCatching { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        mem.put(url, bmp)
        bmp
    }

    private fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        val scale = maxOf(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (w / scale).toInt().coerceAtMost(src.width)
        val sh = (h / scale).toInt().coerceAtMost(src.height)
        val x = (src.width - sw) / 2
        val y = (src.height - sh) / 2
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(src, x, y, sw, sh), w, h, true)
    }

    /** [blur] of [src], remembered for [url] while it is the same cover picture (a new download makes a new one). */
    fun blurFor(url: String, src: Bitmap): Bitmap {
        // Keyed by the cover's identity, not the cover itself, so this cache never keeps an evicted cover alive.
        val id = System.identityHashCode(src)
        blurs.get(url)?.let { (from, b) -> if (from == id) return b }
        return blur(src).also { blurs.put(url, id to it) }
    }

    /** A tiny version that the launcher stretches into a soft, blurry backdrop. */
    fun blur(src: Bitmap): Bitmap {
        val tiny = Bitmap.createScaledBitmap(src, 8, 12, true)
        return Bitmap.createScaledBitmap(tiny, 48, 72, true)
    }
}

/** Little images drawn in code, since widgets can't draw gradients or rings themselves. */
object Art {
    fun background(part: DayPart, w: Int = 120, h: Int = 240): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), part.top, part.bottom, Shader.TileMode.CLAMP) })
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = RadialGradient(w * 0.85f, h * 0.05f, w * 0.9f, part.glow, 0x00000000, Shader.TileMode.CLAMP) })
        return b
    }

    /** Dark fade from the bottom, laid over a cover so text on it stays readable. */
    fun scrim(w: Int = 20, h: Int = 120, from: Int = 0x00000000, to: Int = 0xF0100C16.toInt()): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, h * 0.25f, 0f, h.toFloat(), from, to, Shader.TileMode.CLAMP) })
        return b
    }

    /** Daily goal ring. */
    fun ring(c: Context, done: Int, goal: Int, sizeDp: Int = 44, pal: WPal = WidgetSkin.CLASSIC): Bitmap {
        val d = c.resources.displayMetrics.density
        val px = (sizeDp * d).toInt()
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val stroke = 5 * d
        val r = RectF(stroke, stroke, px - stroke, px - stroke)
        cv.drawArc(r, 0f, 360f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; color = if (pal.isClassic) 0x26FFFFFF else pal.track.toArgb() })
        val f = (done.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f)
        if (f > 0f) cv.drawArc(r, -90f, 360f * f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
            // D945: a skin's ring runs from its primary to its gold (the current look: rose to amber, as before).
            shader = LinearGradient(0f, 0f, px.toFloat(), px.toFloat(), pal.primary?.toArgb() ?: 0xFFFF7AB6.toInt(), if (pal.isClassic) 0xFFFFB454.toInt() else pal.gold.toArgb(), Shader.TileMode.CLAMP)
        })
        return b
    }

    /** The last 7 days as glowing dots: brighter when more moments were enjoyed. */
    fun week(c: Context, snap: Snapshot, widthDp: Int = 196, heightDp: Int = 34, pal: WPal = WidgetSkin.CLASSIC): Bitmap {
        val d = c.resources.displayMetrics.density
        val w = (widthDp * d).toInt(); val h = (heightDp * d).toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val days = (6 downTo 0).map { LocalDate.now().minusDays(it.toLong()) }
        val cell = w / 7f
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.muted.toArgb(); textSize = 10 * d; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        days.forEachIndexed { n, day ->
            val cx = cell * n + cell / 2
            val cy = h * 0.36f
            val moments = snap.momentsOn(day)
            val frozen = day in snap.frozenDays
            val rad = 7.5f * d
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            when {
                moments.isNotEmpty() -> {
                    val top = moments.maxByOrNull { it.value }!!.key
                    // D945: in a skin every played day glows in the skin's primary (no moment colours mixed in, D820).
                    val col = pal.primary?.toArgb() ?: top.color.toInt()
                    p.shader = RadialGradient(cx, cy, rad * 1.9f, col, col and 0x00FFFFFF, Shader.TileMode.CLAMP)
                    cv.drawCircle(cx, cy, rad * 1.9f, p)
                    p.shader = null; p.color = col
                    cv.drawCircle(cx, cy, rad * (0.7f + 0.1f * moments.size.coerceAtMost(3)), p)
                }
                frozen -> { p.color = 0xFF8ECFFF.toInt(); p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; cv.drawCircle(cx, cy, rad * 0.8f, p) }
                else -> { p.color = if (pal.isClassic) 0x22FFFFFF else pal.text.copy(alpha = 0.13f).toArgb(); cv.drawCircle(cx, cy, rad * 0.8f, p) }
            }
            val label = day.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, java.util.Locale.getDefault())
            text.color = if (day == LocalDate.now()) pal.text.toArgb() else pal.faint.toArgb()
            cv.drawText(label, cx, h - 2 * d, text)
        }
        return b
    }
}

package com.hobbies.tracker.ui.bossmotion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.hobbies.tracker.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Boss Motion 03 (D880): the Hobbies Test switch, the private template pack, the confirmed events and the one shared
 * actor engine used by the three skin Homes. Off (or a build without the private pack, i.e. every public build) = the
 * Motion VI.2 look exactly. Kept on this phone only (shared_prefs/bossmotion_local.xml), never synced or backed up.
 */
object BossMotion {
    private const val FILE = "bossmotion_local"
    const val DIR = "bossmotion"

    var pack by mutableStateOf(false)
        private set
    var on by mutableStateOf(false)
        private set

    fun load(ctx: Context) {
        pack = BuildConfig.IS_TEST && runCatching { ctx.assets.open("$DIR/templates.json").close(); true }.getOrDefault(false)
        on = pack && ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("on", true)
    }

    fun set(ctx: Context, v: Boolean) {
        if (!pack) return
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("on", v).commit()
        on = v
        if (!v) { final = null; kickPx = Offset.Zero; shadow = 1f }
    }

    // ---------------------------------------------------------------- events (memory only, never saved)
    /** A confirmed completion of a title (from the one completion transaction), played once by the Home actor showing it. */
    data class Finish(val itemId: Long, val at: Long)
    val finishes = MutableStateFlow<Finish?>(null)
    /** Called after the finish is saved (AppState.finishNow); display only. */
    fun finished(itemId: Long) {
        if (!pack || !on) return
        val f = Finish(itemId, System.currentTimeMillis())
        // The Home may already have swapped to the next boss: the actor shown a moment ago is captured instead.
        recent?.let { (p, at) ->
            if (p.itemId == itemId && f.at - at < 1_500 && !p.released && p.full && !p.bedtime && final == null && once.take("fin:${f.itemId}:${f.at}")) startFinal(p)
        }
        finishes.value = f
    }
    val once = MotionRules.Once()

    /** The outgoing actor playing its final hit and ending; while set, the slot shows it instead of any new boss. */
    var final by mutableStateOf<Player?>(null)

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /**
     * Starts [p]'s final hit and makes it own the slot. The ending clears itself when it is done; a hard time limit
     * (final hit + ending + a margin) also clears it when no slot is showing it (for example a Home whose card left),
     * so an old ending never plays later in another boss's slot.
     */
    fun startFinal(p: Player) {
        p.finalHit(); final = p
        val ms = ((Spec.CAPTURE_AGE / Spec.FPS.toDouble() + Spec.ENDING_SECONDS[p.ending.coerceIn(0, 3)]) * 1000).toLong() + 1_500
        main.postDelayed({ if (final === p) cancelAll() }, ms)
    }
    /** The stage shake (screen px) for the scenery of the boss stage; zero at rest. */
    var kickPx by mutableStateOf(Offset.Zero)
    /** The contact shadow's share (1 = as drawn; fades during an ending). */
    var shadow by mutableStateOf(1f)

    /** The live actor and the time it was last shown: a completion that lands just after the swap still finds it. */
    @Volatile internal var recent: Pair<Player, Long>? = null

    // ---------------------------------------------------------------- Test-only fixture (captures; never in the real app)
    /** Forces the art key / pose / ending of the Home actor (Hobbies Test captures of all styles and endings). */
    var fixtureKey by mutableStateOf<String?>(null)
    var fixturePose by mutableStateOf<Int?>(null)
    var fixtureEnding by mutableStateOf<Int?>(null)
    /** Test-only visual trigger for captures: 1 = light, 2 = heavy, 3 = final hit + ending. */
    val trigger = MutableStateFlow<Pair<Int, Long>?>(null)
    /** Captures only: render each frame on the caller's thread, so a stepped clock records every frame. */
    @Volatile var inline = false

    // ---------------------------------------------------------------- pack loading (off the main thread)
    @Volatile private var registry: Registry? = null
    private val regLock = Mutex()
    val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "boss-motion").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 } }.asCoroutineDispatcher()
    val failures = java.util.Collections.synchronizedMap(LinkedHashMap<String, String>())

    suspend fun registry(ctx: Context): Registry? = registry ?: regLock.withLock {
        registry ?: withContext(Dispatchers.IO) {
            runCatching {
                val t = ctx.assets.open("$DIR/templates.json").use { it.readBytes().decodeToString() }
                val b = runCatching { ctx.assets.open("$DIR/bind.json").use { it.readBytes().decodeToString() } }.getOrNull()
                Registry.parse(t, b)
            }.onFailure { failures["registry"] = it.message ?: "?" }.getOrNull()
        }?.also { registry = it }
    }

    /** A loaded, verified pose: its rig, its painting and its rest silhouette in reference px. */
    class Assets(val actor: Resolved.Actor, val rig: Rig, val tex: IntArray, val rest: IntArray, val headX: Int)

    private val cache = object : android.util.LruCache<String, Assets>(2) {}
    private val preflight = java.util.concurrent.ConcurrentHashMap<String, String>() // key -> "" ok / reason

    private fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun decode(ctx: Context, file: String, sha: String): IntArray? {
        val bytes = ctx.assets.open("$DIR/art/$file").use { it.readBytes() }
        if (sha(bytes) != sha) throw RigError("art digest")
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inPremultiplied = false; inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: throw RigError("art decode")
        try {
            if (bmp.width != Spec.SRC || bmp.height != Spec.SRC) throw RigError("art size")
            return IntArray(Spec.SRC * Spec.SRC).also { bmp.getPixels(it, 0, Spec.SRC, 0, 0, Spec.SRC, Spec.SRC) }
        } finally { bmp.recycle() }
    }

    /** Loads and verifies one pose (rig digest + structure, art digest + size, compatibility of replacement art). Null = still. */
    suspend fun assets(ctx: Context, a: Resolved.Actor): Assets? {
        val key = a.cacheKey(registry?.revision ?: "", 0f)
        cache.get(key)?.let { return it }
        if (failures.containsKey(key)) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val rb = ctx.assets.open("$DIR/rig/${a.pose.rig}").use { it.readBytes() }
                if (sha(rb) != a.pose.rigSha) throw RigError("rig digest")
                val rig = Rig.parse(rb)
                val tex = decode(ctx, a.art, a.artSha) ?: throw RigError("art")
                if (!a.registered) {
                    val p = preflight.getOrPut(key) { Fit.preflight(tex, Spec.SRC, Spec.SRC, decode(ctx, a.pose.art, a.pose.artSha)!!) ?: "" }
                    if (p.isNotEmpty()) throw RigError(p)
                }
                // The rest silhouette (idle frame 0) at half size: where the figure stands, for placing it like the still art.
                val m = Timeline.solve(rig.anim, Timeline.Ev(0, Spec.REACTION, 0.0), FloatArray(Spec.MAT))
                val half = BossRaster(rig, tex, a.pose.scale.toFloat(), Spec.REF_W / 2, Spec.REF_H / 2).render(m)
                val b = BossRaster.bounds(half, Spec.REF_W / 2, Spec.REF_H / 2) ?: throw RigError("empty pose")
                val headEnd = b[1] + ((b[3] - b[1]) / 5).coerceAtLeast(1)
                var hl = Int.MAX_VALUE; var hr = -1
                for (y in b[1] until headEnd) for (x in b[0] until b[2]) if ((half[y * (Spec.REF_W / 2) + x] ushr 24) > 24) { hl = minOf(hl, x); hr = maxOf(hr, x) }
                Assets(a, rig, tex, IntArray(4) { b[it] * 2 }, if (hr >= 0) (hl + hr) else (b[0] + b[2]))
            }.onFailure { failures[key] = it.message ?: it.javaClass.simpleName; android.util.Log.w("BossMotion", "still for ${a.pose.rig}: ${it.message}") }
                .getOrNull()?.also { cache.put(key, it) }
        }
    }

    /** Drops every running effect (Undo of a finish, background, switch off). Idle resumes; nothing is pending afterwards. */
    fun cancelAll() { final?.cancel(); final = null; kickPx = Offset.Zero; shadow = 1f }
}

/**
 * One visible actor: the 24 fps clock (elapsed time, sampled on whole frames), the event state, and its frames.
 * Ticks happen on the main thread; frames are rendered on [BossMotion.worker] into a small ring of bitmaps.
 */
class Player(val assets: BossMotion.Assets, val res: Float, val ending: Int) {
    val rw = (Spec.REF_W * res).toInt().coerceAtLeast(16)
    val rh = (Spec.REF_H * res).toInt().coerceAtLeast(16)
    /** Pixel effects are bounded at 3/4 of the frame even on very large screens. */
    val fxRes = minOf(res, 0.75f)
    val fw = (Spec.REF_W * fxRes).toInt().coerceAtLeast(16)
    val fh = (Spec.REF_H * fxRes).toInt().coerceAtLeast(16)

    // --- clock state (main thread) ---
    var t = 0.0; private set
    var age = -1.0; private set
    var heavy = false; private set
    var calm = false; private set
    /** -1 = no ending; 0-3 = the final hit is playing and this ending follows. */
    var mode = -1; private set
    var done = false; private set
    private var captureT = 0.0
    var itemId = 0L
    /** The Home has shown another boss (or none) since the ending began. */
    @Volatile var swapped = false
    var fightKey = ""

    /** Bumped by every event, so a still (Calm) clock wakes up for it. */
    val wake = MutableStateFlow(0)
    /** Whether the last tick ran with Full motion (a completion found after the swap only plays then). */
    @Volatile var full = false

    /** A Bedtime title: hits and the ending stay off (calm behaviour at bedtime, rule 10). */
    var bedtime = false
    /** Bumped by every event, so a frame rendered for an older event state is dropped (worker/main race). */
    @Volatile private var gen = 0

    fun hit(isHeavy: Boolean, calm: Boolean) { if (mode >= 0 || done) return; heavy = isHeavy; this.calm = calm; age = 0.0; aim = null; gen++; wake.value++ }
    fun finalHit() { if (done) return; heavy = true; calm = false; mode = ending; age = 0.0; aim = null; dissolve = null; captured = false; gen++; wake.value++ }
    fun cancel() { age = -1.0; mode = -1; aim = null; dissolve = null; captured = false; done = false; gen++ }

    /**
     * Takes over a running hit of the same boss when the slot gets a new player (the next painting after a stage step,
     * or a new slot size), so the impact continues instead of popping to the still or being lost.
     */
    fun adopt(prev: Player) {
        if (prev === this || prev.itemId != itemId || prev.mode >= 0 || prev.done) return
        t = prev.t
        if (prev.age >= 0) { heavy = prev.heavy; calm = prev.calm; age = prev.age; gen++; wake.value++ }
    }

    /** Advances by [dt] frames (24 fps, at most 3 per call). True when a whole frame changed (a new picture is due). */
    fun tick(dt0: Double, idle: Boolean): Boolean {
        if (done) return false
        val dt = dt0.coerceIn(0.0, 3.0)
        val prior = kotlin.math.floor(t); val old = kotlin.math.floor(age)
        val hold = Timeline.hold(heavy, calm).toDouble()
        if (age >= 0) {
            t = ((t + dt - minOf(dt, maxOf(0.0, hold - age))) % Spec.LOOP).let { if (it < 0) it + Spec.LOOP else it }
            age += dt
            if (mode >= 0 && old < Spec.CAPTURE_AGE && age > Spec.CAPTURE_AGE) { t = ((t - (age - Spec.CAPTURE_AGE)) % Spec.LOOP + Spec.LOOP) % Spec.LOOP; age = Spec.CAPTURE_AGE.toDouble() }
            if (mode >= 0 && age >= Spec.CAPTURE_AGE && !captured) captureT = t
            if (mode < 0 && age > Spec.REACTION) age = -1.0
        } else if (idle) t = (t + dt) % Spec.LOOP
        if (mode >= 0 && sec() >= Spec.ENDING_SECONDS[mode]) done = true
        return prior != kotlin.math.floor(t) || old != kotlin.math.floor(age)
    }

    fun sec(): Double = (kotlin.math.floor(age) - Spec.CAPTURE_AGE) / Spec.FPS
    /** The stage kick in reference px; none in Calm. */
    fun kick(): DoubleArray = if (calm || age < 0) doubleArrayOf(0.0, 0.0) else Timeline.kick(kotlin.math.floor(age), heavy)
    fun shadow(): Double = if (mode >= 0) dissolveShadow else 1.0

    // --- frames (worker thread) ---
    private val raster = BossRaster(assets.rig, assets.tex, assets.actor.pose.scale.toFloat(), rw, rh)
    private val m = FloatArray(Spec.MAT)
    private val m0 = FloatArray(Spec.MAT)
    @Volatile private var aim: DoubleArray? = null
    @Volatile private var dissolve: Dissolve? = null
    @Volatile private var captured = false
    @Volatile private var dissolveShadow = 1.0
    private val ring = Array(3) { Frame(Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888), Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)) }
    private var slot = 0
    private val gridSnapshot = IntArray(fw * fh)
    private val fx = AndroidFx()

    /** One published frame: the actor (null once the ending has taken it over) and the effects layer. */
    class Frame(val actorBmp: Bitmap, val fxBmp: Bitmap) {
        var actor = true; var fxOn = false; var n = 0L
        /** D940: the box of [actorBmp] that may hold painted pixels (left, top, right, bottom inclusive; empty = clear). */
        val box = intArrayOf(Int.MAX_VALUE, Int.MAX_VALUE, -1, -1)
    }

    data class Req(val t: Double, val age: Int, val heavy: Boolean, val calm: Boolean, val mode: Int, val captureT: Double, val gen: Int = 0)
    fun req() = Req(t, kotlin.math.floor(age).toInt(), heavy, calm, mode, captureT, gen)

    /**
     * D940: the part of the frame (raster px, left/top/right/bottom inclusive) its slot can show, or null for the whole
     * frame. Set by a slot that clips to its own bounds; the frame is then drawn only there (the final hit's capture
     * for an ending is always drawn whole, as its pieces fly).
     */
    @Volatile var view: IntArray? = null

    @Volatile var released = false
    private var serial = 0L

    /** Renders [q] into the next bitmap of the ring and returns it (call on [BossMotion.worker] only). */
    fun render(q: Req): Frame? {
        if (released || q.gen != gen) return null
        val f = ring[slot]; slot = (slot + 1) % ring.size
        f.n = ++serial
        val a = q.age
        var showActor = true
        if (q.mode >= 0 && a >= Spec.CAPTURE_AGE && dissolve == null) {
            // The final hit's exact heavy pose at age 9 (even when a display frame was skipped) is captured once,
            // transparent: no background, shadow, sparks or text. The live duplicate is removed from then on.
            val ev = Timeline.event(q.captureT, Spec.CAPTURE_AGE, true)
            val px = if (fxRes == res) raster.render(Timeline.solve(assets.rig.anim, ev, m)) else
                BossRaster(assets.rig, assets.tex, assets.actor.pose.scale.toFloat(), fw, fh).render(Timeline.solve(assets.rig.anim, ev, m))
            System.arraycopy(px, 0, gridSnapshot, 0, gridSnapshot.size)
            if (q.gen != gen) return null // cancelled meanwhile: never revive the ending
            dissolve = Dissolve(gridSnapshot, fw, fh, q.mode, 7)
            captured = true
        }
        val d = dissolve?.takeIf { q.mode >= 0 }
        if (d != null) showActor = false
        else {
            val ev = Timeline.event(q.t, a, q.heavy, q.calm)
            // The contact point is frozen at age 0 (taken from the age-0 pose even when that display frame was skipped).
            if (aim == null && a >= 0) aim = Timeline.point(assets.rig, contact(), assets.actor.pose.scale, Timeline.solve(assets.rig.anim, Timeline.event(q.t, 0, q.heavy, q.calm), m0))
            val px = raster.render(Timeline.solve(assets.rig.anim, ev, m), view)
            copy(px, f)
        }
        f.actor = showActor
        // Effects: the ending (if any), then the contact burst on top; none in Calm.
        val burst = !q.calm && q.age >= 0 && aim != null && a < 16
        f.fxOn = d != null || burst
        if (f.fxOn) {
            f.fxBmp.eraseColor(0)
            fx.begin(f.fxBmp, fxRes)
            if (d != null) { val s = (a - Spec.CAPTURE_AGE) / Spec.FPS.toDouble(); d.frame(fx, s); dissolveShadow = d.shadow(s) }
            if (burst) aim?.let { Fx.hit(fx, it[0], it[1], a, q.heavy) }
            fx.end()
        }
        return f
    }

    /**
     * D940: copies the new frame into [f]'s bitmap. Only the box the new frame may paint, joined with the box that bitmap
     * still holds from its last frame, is copied: outside it both are already clear, so the bitmap ends up exactly the
     * same as after a full copy (less memory work and no premultiplying of empty rows).
     */
    private fun copy(px: IntArray, f: Frame) {
        val b = f.box
        val l = minOf(b[0], raster.dl); val t = minOf(b[1], raster.dt)
        val r = maxOf(b[2], raster.dr); val btm = maxOf(b[3], raster.db)
        if (l <= r && t <= btm) f.actorBmp.setPixels(px, t * rw + l, rw, l, t, r - l + 1, btm - t + 1)
        b[0] = raster.dl; b[1] = raster.dt; b[2] = raster.dr; b[3] = raster.db
    }

    private fun contact(): DoubleArray {
        val c = assets.actor.pose.contact
        return doubleArrayOf(c[0], c[1])
    }

    /** Stops rendering (hidden actor); the bitmaps go with the player (never recycled while a frame may still draw them). */
    fun release() { released = true; dissolve = null }
}

/** [FxCanvas] on an android.graphics.Canvas in reference units ("lighter" = additive, one sprite bitmap per colour). */
class AndroidFx : FxCanvas {
    private var c: Canvas? = null
    private val add = ArrayList<Boolean>()
    private var additive = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val sprites = HashMap<Int, Bitmap>()
    private var grid: Bitmap? = null
    private val path = Path()
    private val rect = RectF()
    private val mx = Matrix()
    private val addMode = PorterDuffXfermode(PorterDuff.Mode.ADD)

    fun begin(bmp: Bitmap, scale: Float) { c = Canvas(bmp).apply { scale(scale, scale) }; additive = false; add.clear() }
    fun end() { c = null }
    fun free() { sprites.values.forEach { it.recycle() }; sprites.clear(); grid?.recycle(); grid = null }

    private fun p(col: Int, a: Double, stroke: Boolean = false, w: Double = 1.0): Paint {
        paint.reset(); paint.isAntiAlias = true; paint.isFilterBitmap = true
        paint.color = col; paint.alpha = (Fx.sat(a) * 255 + .5).toInt()
        paint.xfermode = if (additive) addMode else null
        if (stroke) { paint.style = Paint.Style.STROKE; paint.strokeWidth = w.toFloat() } else paint.style = Paint.Style.FILL
        return paint
    }

    override fun save() { c?.save(); add += additive }
    override fun restore() { c?.restore(); if (add.isNotEmpty()) additive = add.removeAt(add.size - 1) }
    override fun additive(on: Boolean) { additive = on }

    override fun sprite(col: Int, x: Double, y: Double, w: Double, h: Double, a: Double) {
        val bmp = sprites.getOrPut(col) {
            Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).also { b ->
                val rgb = col and 0xffffff
                val stops = intArrayOf(0xff, 0xce, 0x7c, 0x27, 0x05, 0x00).map { (it shl 24) or rgb }.toIntArray()
                Canvas(b).drawRect(0f, 0f, 144f, 144f, Paint().apply { shader = RadialGradient(72f, 72f, 72f, stops, floatArrayOf(0f, .12f, .28f, .56f, .86f, 1f), Shader.TileMode.CLAMP) })
            }
        }
        rect.set(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
        c?.drawBitmap(bmp, null, rect, p(0xffffffff.toInt(), a))
    }

    override fun polygon(xs: DoubleArray, ys: DoubleArray, col: Int, a: Double) {
        path.reset(); path.moveTo(xs[0].toFloat(), ys[0].toFloat())
        for (i in 1 until xs.size) path.lineTo(xs[i].toFloat(), ys[i].toFloat())
        path.close(); c?.drawPath(path, p(col, a))
    }

    override fun stroke(xs: DoubleArray, ys: DoubleArray, col: Int, width: Double, a: Double) {
        path.reset(); path.moveTo(xs[0].toFloat(), ys[0].toFloat())
        for (i in 1 until xs.size) path.lineTo(xs[i].toFloat(), ys[i].toFloat())
        c?.drawPath(path, p(col, a, true, width))
    }

    override fun rect(x: Double, y: Double, w: Double, h: Double, col: Int, a: Double) {
        c?.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), p(col, a))
    }

    override fun disc(x: Double, y: Double, r: Double, col: Int, a: Double) { c?.drawCircle(x.toFloat(), y.toFloat(), r.toFloat(), p(col, a)) }

    override fun image(px: IntArray, gw: Int, gh: Int, a: Double) {
        val g = grid?.takeIf { it.width == gw && it.height == gh } ?: Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888).also { grid?.recycle(); grid = it }
        g.setPixels(px, 0, gw, 0, 0, gw, gh)
        rect.set(0f, 0f, Fx.W.toFloat(), Fx.H.toFloat())
        c?.drawBitmap(g, null, rect, p(0xffffffff.toInt(), a))
    }

    override fun shard(s: Shard, tx: Double, ty: Double, a: Double, b: Double, c2: Double, d: Double, ox: Double, oy: Double, alpha: Double) {
        val bmp = (s.handle as? Bitmap) ?: Bitmap.createBitmap(s.px, s.w, s.h, Bitmap.Config.ARGB_8888).also { s.handle = it }
        mx.setValues(floatArrayOf(a.toFloat(), c2.toFloat(), tx.toFloat(), b.toFloat(), d.toFloat(), ty.toFloat(), 0f, 0f, 1f))
        mx.preTranslate(ox.toFloat(), oy.toFloat())
        c?.drawBitmap(bmp, mx, p(0xffffffff.toInt(), alpha))
    }
}

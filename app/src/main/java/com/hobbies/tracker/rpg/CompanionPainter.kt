package com.hobbies.tracker.rpg

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * P5-08p rig proof (D217): paints a companion from code-drawn pieces on its rig ([CompanionRig]), in the scene's light
 * (soft ground shadow cast away from the light, shading from the light's side, glow for the final form and the evolution clip).
 * Free local art only: later batches swap these shapes for painted piece pictures on the same joints.
 * Called on the main thread from the living Hero scene; it keeps its own paints and shader cache.
 */
object CompanionPainter {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f, intArrayOf(Color.argb(255, 10, 6, 20), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
    }
    private val path = Path()
    private val oval = RectF()
    /** Painted pieces (D313): smooth scaling; far pieces (the other side of the body) darker and a little cooler. */
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val farPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(0.58f, 0f, 0f, 0f, 0f, 0f, 0.6f, 0f, 0f, 0f, 0f, 0f, 0.68f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    }
    private val dst = RectF()
    /** Shading gradients per creature, form and light side; a handful at most in the proof. */
    private val shaders = HashMap<String, Shader>()

    /** Pieces drawn so far (the Hobbies Test hook reads it). */
    @Volatile var piecesDrawn: Long = 0; private set
    /** Hobbies Test (smoke P5-PAIDIMP): pieces drawn from the owner's painted pictures only. */
    @Volatile var paidPiecesDrawn: Long = 0; private set

    /**
     * Paints one companion with its feet at ([x], [groundY]) in canvas pixels; [unit] = pixels per rig unit (the
     * creature's base height). [lightLeft] = the scene's light comes from the left (shading, rim side and shadow direction). [clip] = an evolution clip in
     * progress from [fromForm] to [form] (null = none).
     */
    fun draw(
        c: Canvas, look: CompanionLook, plan: BodyPlan, form: FormShape, pose: RigPose,
        x: Float, groundY: Float, unit: Float, lightLeft: Boolean,
        clip: CompanionRig.Clip? = null, fromForm: FormShape? = null,
        painted: List<CompanionArt.Piece>? = null, fromPainted: List<CompanionArt.Piece>? = null,
    ) {
        val u = unit * form.scale
        val gx = x + pose.dx * unit
        // Ground shadow: stays on the ground, smaller and fainter while the creature is in the air.
        val lift = (-pose.dy).coerceAtLeast(0f)
        val sa = (0.5f * (1f - lift.coerceAtMost(1f) * 0.6f))
        shadow.alpha = (255 * sa).roundToInt().coerceIn(0, 255)
        c.save(); c.translate(gx + (if (lightLeft) 1f else -1f) * 0.08f * u, groundY)
        c.scale(u * 0.55f * (1f - 0.25f * lift), u * 0.09f * (1f - 0.25f * lift)); c.drawCircle(0f, 0f, 1f, shadow); c.restore()

        // Light from the creature's own point of view (it may face away from the light).
        val lightSide = (if (lightLeft) -1f else 1f) * pose.facing
        val auraGlow = (0.32f * form.aura + 0.5f * pose.glow + (clip?.glow ?: 0f) * 0.9f).coerceIn(0f, 1.2f)

        c.save()
        c.translate(gx, groundY + pose.dy * unit)
        c.scale(pose.facing * u * pose.sx, u * pose.sy)
        c.rotate(pose.tilt, 0f, -0.45f)
        if (auraGlow > 0f) glow(c, look.accent, auraGlow, 0f, -0.55f, 1.05f)
        if (clip != null && fromForm != null && clip.mix < 1f) {
            // Evolution clip: the old form fades into the new one (same look), wrapped in light and a swirl of sparks.
            val relative = fromForm.scale / form.scale
            c.saveLayerAlpha(-2f, -2.5f, 2f, 0.5f, (255 * (1f - clip.mix)).roundToInt())
            c.save(); c.scale(relative, relative); body(c, look, plan, fromForm, pose, lightSide, fromPainted ?: painted); c.restore()
            c.restore()
            if (clip.mix > 0f) { c.saveLayerAlpha(-2f, -2.5f, 2f, 0.5f, (255 * clip.mix).roundToInt()); body(c, look, plan, form, pose, lightSide, painted); c.restore() }
        } else body(c, look, plan, form, pose, lightSide, painted)
        if (clip != null) {
            glow(c, Color.rgb(255, 244, 214), clip.glow, 0f, -0.55f, 0.8f)
            for (i in 0 until 10) {
                val a = Math.toRadians((clip.swirl + i * 36f).toDouble())
                val rr = 0.55f + 0.12f * sin(i * 1.7f)
                glow(c, look.accent, clip.glow, (cos(a) * rr).toFloat(), -0.55f + (sin(a) * rr * 0.6f).toFloat(), 0.07f)
            }
        }
        if (pose.zzz) zzz(c, look)
        c.restore()
        piecesDrawn += painted?.size ?: CompanionRig.parts(plan).size
        paidPiecesDrawn += painted?.size ?: 0
    }

    private fun body(c: Canvas, look: CompanionLook, plan: BodyPlan, form: FormShape, pose: RigPose, lightSide: Float, painted: List<CompanionArt.Piece>? = null) {
        if (painted != null) { paintedBody(c, painted, pose); return }
        for (part in CompanionRig.parts(plan)) {
            val (jx, jy) = joint(plan, part)
            c.save()
            c.rotate(pose.turn[part] ?: 0f, jx, jy)
            when (plan) {
                BodyPlan.QUAD -> quad(c, look, form, part, pose, lightSide)
                BodyPlan.BIRD -> bird(c, look, form, part, pose, lightSide)
            }
            c.restore()
        }
    }

    /**
     * Painted pieces (D313) on the same rig: each picture is placed with its joint on the table's point and turned there
     * by the pose's angle for its part, in the table's draw order (legs behind the body, so their cut ends stay hidden).
     */
    private fun paintedBody(c: Canvas, pieces: List<CompanionArt.Piece>, pose: RigPose) {
        for (p in pieces) {
            val s = p.spec
            c.save()
            c.rotate(pose.turn[s.part] ?: 0f, s.x, s.y)
            dst.set(s.x - s.ax * s.w, s.y - s.ay * s.h, s.x + (1f - s.ax) * s.w, s.y + (1f - s.ay) * s.h)
            c.drawBitmap(p.bitmap, null, dst, if (s.far) farPaint else bmpPaint)
            c.restore()
        }
    }

    /** Where each piece turns, in rig units (a piece's joint). */
    fun joint(plan: BodyPlan, part: Part): Pair<Float, Float> = when (plan) {
        BodyPlan.QUAD -> when (part) {
            Part.HEAD -> 0.36f to -0.62f
            Part.EAR -> 0.48f to -0.9f
            Part.TAIL -> -0.42f to -0.56f
            Part.LEG_FRONT_NEAR -> 0.27f to -0.42f
            Part.LEG_FRONT_FAR -> 0.2f to -0.44f
            Part.LEG_BACK_NEAR -> -0.27f to -0.42f
            Part.LEG_BACK_FAR -> -0.34f to -0.44f
            else -> 0f to -0.5f
        }
        BodyPlan.BIRD -> when (part) {
            Part.HEAD -> 0.16f to -0.7f
            Part.TAIL -> -0.24f to -0.46f
            Part.WING_NEAR -> -0.02f to -0.62f
            Part.WING_FAR -> 0.02f to -0.66f
            Part.LEG_BACK_NEAR -> 0.04f to -0.27f
            Part.LEG_BACK_FAR -> -0.05f to -0.27f
            else -> 0f to -0.5f
        }
    }

    private fun shade(key: String, cx: Float, cy: Float, r: Float, light: Int, mid: Int, dark: Int, lightSide: Float): Shader =
        shaders.getOrPut("$key|$lightSide|$light|$cx|$cy|$r") {
            RadialGradient(cx + 0.35f * r * lightSide, cy - 0.45f * r, r * 1.6f, intArrayOf(light, mid, dark), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }.also { if (shaders.size > 200) shaders.clear() }

    private fun outline(c: Canvas, look: CompanionLook) {
        line.color = look.dark; line.alpha = 170; line.strokeWidth = 0.018f
        c.drawPath(path, line)
    }

    private fun ovalPath(cx: Float, cy: Float, rx: Float, ry: Float) { path.reset(); oval.set(cx - rx, cy - ry, cx + rx, cy + ry); path.addOval(oval, Path.Direction.CW) }

    private fun paintShape(c: Canvas, look: CompanionLook, key: String, cx: Float, cy: Float, r: Float, lightSide: Float, far: Boolean = false) {
        val lightC = if (far) look.base else look.belly
        val midC = if (far) look.dark else look.base
        fill.shader = shade(key + far, cx, cy, r, lightC, midC, look.dark, lightSide)
        c.drawPath(path, fill)
        fill.shader = null
        outline(c, look)
    }

    private fun eye(c: Canvas, look: CompanionLook, x: Float, y: Float, r: Float, closed: Float) {
        if (closed > 0.6f) {
            line.color = look.dark; line.alpha = 255; line.strokeWidth = 0.02f
            c.drawLine(x - r, y, x + r, y + r * 0.2f, line); return
        }
        fill.color = look.dark; c.drawOval(x - r, y - r * (1f - closed), x + r, y + r * (1f - closed), fill)
        fill.color = look.eye; c.drawOval(x - r * 0.7f, y - r * 0.7f * (1f - closed), x + r * 0.7f, y + r * 0.7f * (1f - closed), fill)
        fill.color = Color.WHITE; c.drawCircle(x + r * 0.3f, y - r * 0.35f, r * 0.3f, fill)
    }

    private fun quad(c: Canvas, look: CompanionLook, form: FormShape, part: Part, pose: RigPose, ls: Float) {
        when (part) {
            Part.BODY -> {
                ovalPath(0f, -0.5f, 0.46f, 0.21f); paintShape(c, look, "qb${form.index}", 0f, -0.5f, 0.46f, ls)
                // Markings (the creature's identity: same in every form).
                fill.color = look.accent; fill.alpha = 200
                for ((sx, sy, r) in look.spots) c.drawCircle(sx * 0.42f, -0.5f + sy * 0.2f, r * 0.22f, fill)
                fill.alpha = 255
                fill.color = look.belly; fill.alpha = 150; c.drawOval(-0.25f, -0.42f, 0.3f, -0.31f, fill); fill.alpha = 255
                if (form.spines > 0f) { // D314: spines along the back (66 % form on)
                    fill.color = look.accent
                    for (i in 0 until 4) {
                        val x = -0.3f + i * 0.15f; val h = 0.12f * form.spines * (1f - i * 0.12f)
                        path.reset(); path.moveTo(x - 0.06f, -0.68f); path.lineTo(x - 0.02f, -0.7f - h); path.lineTo(x + 0.05f, -0.69f); path.close()
                        c.drawPath(path, fill); outline(c, look)
                    }
                }
                if (form.span > 1.05f) { // mane
                    path.reset(); val m = (form.span - 1f) * 0.5f
                    path.moveTo(0.18f, -0.72f); path.quadTo(0.36f, -0.95f - m, 0.5f, -0.7f); path.quadTo(0.42f, -0.45f, 0.24f, -0.38f); path.close()
                    fill.color = look.accent; fill.alpha = 210; c.drawPath(path, fill); fill.alpha = 255; outline(c, look)
                }
            }
            Part.HEAD -> {
                ovalPath(0.53f, -0.76f, 0.17f, 0.16f); paintShape(c, look, "qh${form.index}", 0.53f, -0.76f, 0.17f, ls)
                ovalPath(0.69f, -0.7f, 0.1f, 0.065f); paintShape(c, look, "qs", 0.69f, -0.7f, 0.1f, ls)
                fill.color = look.dark; c.drawCircle(0.78f, -0.72f, 0.025f, fill)
                eye(c, look, 0.59f, -0.8f, 0.038f, pose.eyesClosed)
                if (form.horns > 0f) {
                    val h = form.horns
                    path.reset(); path.moveTo(0.45f, -0.88f); path.quadTo(0.38f, -0.9f - h * 0.6f, 0.3f - h * 0.3f, -0.92f - h * 0.7f)
                    path.quadTo(0.44f, -0.92f - h * 0.3f, 0.52f, -0.9f); path.close()
                    fill.color = look.accent; c.drawPath(path, fill); outline(c, look)
                }
                if (form.crown > 0f) { // D314: a branching crown of antlers in the final form
                    line.color = look.belly; line.alpha = 255; line.strokeWidth = 0.035f
                    for (k in 0 until 3) {
                        val bx = 0.42f + k * 0.07f; val top = -1.12f - k * 0.05f
                        c.drawLine(bx, -0.9f, bx - 0.04f, top, line)
                        c.drawLine(bx - 0.03f, top + 0.08f, bx - 0.1f, top + 0.02f, line)
                    }
                }
            }
            Part.EAR -> {
                path.reset(); path.moveTo(0.44f, -0.86f); path.lineTo(0.47f, -1.04f); path.lineTo(0.56f, -0.88f); path.close()
                paintShape(c, look, "qe", 0.5f, -0.93f, 0.1f, ls)
            }
            Part.TAIL -> {
                val l = 0.45f * form.tail
                path.reset(); path.moveTo(-0.4f, -0.6f)
                path.cubicTo(-0.4f - l * 0.6f, -0.6f - l * 0.2f, -0.42f - l * 0.9f, -0.6f - l * 0.9f, -0.42f - l * 0.5f, -0.62f - l * 1.05f)
                path.cubicTo(-0.4f - l * 0.4f, -0.62f - l * 0.6f, -0.4f - l * 0.2f, -0.52f, -0.38f, -0.5f); path.close()
                paintShape(c, look, "qt${form.index}", -0.42f - l * 0.4f, -0.6f - l * 0.4f, l * 0.6f, ls)
                fill.color = look.accent; c.drawCircle(-0.42f - l * 0.5f, -0.62f - l * 0.98f, 0.045f + 0.02f * form.tail, fill)
                if (form.crown > 0f) glow(c, look.accent, 0.9f, -0.42f - l * 0.5f, -0.62f - l * 0.98f, 0.16f) // D314: glowing tail tip
            }
            Part.LEG_FRONT_NEAR, Part.LEG_FRONT_FAR, Part.LEG_BACK_NEAR, Part.LEG_BACK_FAR -> {
                val (jx, jy) = joint(BodyPlan.QUAD, part)
                val far = part == Part.LEG_FRONT_FAR || part == Part.LEG_BACK_FAR
                path.reset(); oval.set(jx - 0.05f, jy - 0.05f, jx + 0.05f, -0.02f); path.addRoundRect(oval, 0.05f, 0.05f, Path.Direction.CW)
                paintShape(c, look, "ql$far", jx, jy * 0.5f, 0.2f, ls, far)
                fill.color = if (far) look.dark else look.belly; c.drawOval(jx - 0.06f, -0.05f, jx + 0.08f, 0.005f, fill)
            }
            else -> Unit
        }
    }

    private fun bird(c: Canvas, look: CompanionLook, form: FormShape, part: Part, pose: RigPose, ls: Float) {
        when (part) {
            Part.BODY -> {
                ovalPath(0f, -0.5f, 0.29f, 0.25f); paintShape(c, look, "bb${form.index}", 0f, -0.5f, 0.29f, ls)
                fill.color = look.belly; fill.alpha = 190; c.drawOval(-0.02f, -0.55f, 0.24f, -0.3f, fill); fill.alpha = 255
                fill.color = look.accent; fill.alpha = 190
                for ((sx, sy, r) in look.spots.take(3)) c.drawCircle(-0.1f + sx * 0.12f, -0.6f + sy * 0.15f, r * 0.12f, fill)
                fill.alpha = 255
                if (form.spines > 0f) { // D314: back plumes (66 % form on)
                    fill.color = look.accent
                    for (i in 0 until 3) {
                        val x = -0.2f + i * 0.1f; val h = 0.14f * form.spines
                        path.reset(); path.moveTo(x - 0.05f, -0.7f); path.quadTo(x - 0.1f, -0.76f - h, x - 0.12f, -0.8f - h); path.quadTo(x, -0.78f - h * 0.4f, x + 0.04f, -0.71f); path.close()
                        c.drawPath(path, fill); outline(c, look)
                    }
                }
            }
            Part.HEAD -> {
                ovalPath(0.24f, -0.82f, 0.15f, 0.145f); paintShape(c, look, "bh${form.index}", 0.24f, -0.82f, 0.15f, ls)
                path.reset(); path.moveTo(0.37f, -0.85f); path.lineTo(0.5f, -0.8f); path.lineTo(0.37f, -0.77f); path.close()
                fill.color = look.accent; c.drawPath(path, fill); outline(c, look)
                eye(c, look, 0.29f, -0.85f, 0.034f, pose.eyesClosed)
                if (form.horns > 0f) for (i in 0 until 3) { // crest
                    val h = form.horns * (0.9f - i * 0.2f)
                    path.reset(); path.moveTo(0.2f - i * 0.05f, -0.94f + i * 0.01f)
                    path.quadTo(0.12f - i * 0.08f, -0.98f - h, 0.04f - i * 0.1f, -1.0f - h * 0.9f)
                    path.quadTo(0.16f - i * 0.06f, -0.98f - h * 0.4f, 0.26f - i * 0.05f, -0.94f); path.close()
                    fill.color = look.accent; c.drawPath(path, fill); outline(c, look)
                }
                if (form.crown > 0f) { // D314: a tall crown plume in the final form
                    fill.color = look.belly
                    for (i in 0 until 3) {
                        path.reset(); path.moveTo(0.22f + i * 0.04f, -0.95f); path.quadTo(0.2f + i * 0.06f, -1.12f - i * 0.04f, 0.27f + i * 0.07f, -1.2f - i * 0.05f)
                        path.quadTo(0.3f + i * 0.05f, -1.08f, 0.28f + i * 0.04f, -0.95f); path.close()
                        c.drawPath(path, fill); outline(c, look)
                    }
                }
            }
            Part.WING_NEAR, Part.WING_FAR -> {
                val far = part == Part.WING_FAR
                val s = 0.42f * form.span * (if (far) 0.9f else 1f)
                val (jx, jy) = joint(BodyPlan.BIRD, part)
                path.reset(); path.moveTo(jx + 0.08f, jy)
                path.cubicTo(jx - s * 0.3f, jy - s * 0.25f, jx - s * 1.0f, jy + s * 0.1f, jx - s * 1.05f, jy + s * 0.45f)
                path.cubicTo(jx - s * 0.6f, jy + s * 0.35f, jx - s * 0.2f, jy + s * 0.4f, jx + 0.08f, jy + 0.12f); path.close()
                paintShape(c, look, "bw$far${form.index}", jx - s * 0.4f, jy + s * 0.1f, s * 0.6f, ls, far)
                fill.color = look.accent; fill.alpha = if (far) 120 else 220
                c.drawOval(jx - s * 1.08f, jy + s * 0.3f, jx - s * 0.8f, jy + s * 0.5f, fill); fill.alpha = 255
            }
            Part.TAIL -> {
                val l = 0.3f * form.tail
                for (i in -1..1) {
                    c.save(); c.rotate(i * 16f, -0.24f, -0.46f)
                    path.reset(); path.moveTo(-0.2f, -0.48f); path.quadTo(-0.3f - l * 0.6f, -0.5f, -0.26f - l, -0.42f + l * 0.25f)
                    path.quadTo(-0.26f - l * 0.4f, -0.38f, -0.2f, -0.42f); path.close()
                    paintShape(c, look, "bt${form.index}", -0.3f, -0.45f, l, ls, i == 0)
                    c.restore()
                }
                if (form.crown > 0f) glow(c, look.accent, 0.9f, -0.26f - l, -0.42f + l * 0.25f, 0.14f) // D314: glowing tail
            }
            Part.LEG_BACK_NEAR, Part.LEG_BACK_FAR -> {
                val (jx, jy) = joint(BodyPlan.BIRD, part)
                line.color = look.accent; line.alpha = 255; line.strokeWidth = 0.035f
                c.drawLine(jx, jy, jx + 0.01f, -0.02f, line)
                c.drawLine(jx + 0.01f, -0.02f, jx + 0.08f, 0f, line); c.drawLine(jx + 0.01f, -0.02f, jx - 0.05f, 0f, line)
            }
            else -> Unit
        }
    }

    private fun glow(c: Canvas, color: Int, strength: Float, cx: Float, cy: Float, r: Float) {
        if (strength <= 0f) return
        val a = (200 * strength.coerceAtMost(1f)).roundToInt()
        glowPaint.shader = RadialGradient(cx, cy, r, intArrayOf(Color.argb(a, Color.red(color), Color.green(color), Color.blue(color)), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, glowPaint)
        glowPaint.shader = null
    }

    private fun zzz(c: Canvas, look: CompanionLook) {
        line.color = Color.WHITE; line.alpha = 200; line.strokeWidth = 0.022f
        for ((i, s) in listOf(0.07f, 0.1f, 0.13f).withIndex()) {
            val x = 0.6f + i * 0.13f; val y = -1.0f - i * 0.17f
            path.reset(); path.moveTo(x, y); path.lineTo(x + s, y); path.lineTo(x, y + s); path.lineTo(x + s, y + s)
            c.drawPath(path, line)
        }
    }

}

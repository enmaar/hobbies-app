package com.hobbies.tracker.rpg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * P5-08p lab part (D313): the painted puppet pieces from the lab run, for the Hobbies Test companion proof only.
 * The pictures and their rig table live in the Hobbies Test's own assets (`lab/p5-08p/`); the real app has no such
 * files, so [load] finds nothing there and the proof keeps its code-drawn pieces. Nothing is saved, paid or sent.
 */
object CompanionArt {
    const val DIR = "lab/p5-08p"
    /** Painted forms per creature (D222: 4 forms). */
    const val FORMS = 4

    /** One row of `rig.tsv`: where a piece's joint sits in rig units (ground y = 0, up is negative) and its size. */
    data class Spec(
        val form: String, val part: Part, val file: String,
        val x: Float, val y: Float, val w: Float, val h: Float, val ax: Float, val ay: Float, val far: Boolean,
    )

    class Piece(val spec: Spec, val bitmap: Bitmap)

    /** Pieces per form key (`quad1`..`quad4`, `bird1`..`bird4`) in draw order; empty until [load] succeeds. */
    @Volatile var forms: Map<String, List<Piece>> = emptyMap(); private set
    val ready: Boolean get() = forms.size == 2 * FORMS

    /** Parses the rig table (tab separated, `#` lines are comments); throws on a malformed row. */
    fun parse(text: String): List<Spec> = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
        val f = line.split('\t')
        require(f.size == 10) { "rig row needs 10 fields: $line" }
        fun n(i: Int) = f[i].toFloat().also { require(it.isFinite()) { "bad number in $line" } }
        Spec(f[0], Part.valueOf(f[1]), f[2], n(3), n(4), n(5), n(6), n(7), n(8), f[9] == "1")
    }.toList()

    /** Key of the painted form shown for proof form [index] of [count] (3 and 5 forms reuse the 4 paintings, spread evenly). */
    fun key(plan: BodyPlan, index: Int, count: Int): String {
        val i = if (count <= 1) 0 else Math.round(index.coerceIn(0, count - 1) * (FORMS - 1f) / (count - 1f))
        return (if (plan == BodyPlan.QUAD) "quad" else "bird") + (i + 1)
    }

    fun piecesFor(plan: BodyPlan, index: Int, count: Int): List<Piece>? = forms[key(plan, index, count)]

    /** Loads the table and pictures once (call off the main thread). Returns whether the painted pieces are available. */
    @Synchronized fun load(ctx: Context): Boolean {
        if (ready) return true
        val text = runCatching { ctx.assets.open("$DIR/rig.tsv").bufferedReader().use { it.readText() } }.getOrNull() ?: return false
        val specs = runCatching { parse(text) }.getOrNull() ?: return false
        val bitmaps = HashMap<String, Bitmap>()
        val out = LinkedHashMap<String, MutableList<Piece>>()
        for (s in specs) {
            val b = bitmaps.getOrPut(s.file) {
                runCatching { ctx.assets.open("$DIR/${s.file}").use { BitmapFactory.decodeStream(it) } }.getOrNull() ?: return false
            }
            out.getOrPut(s.form) { mutableListOf() }.add(Piece(s, b))
        }
        forms = out
        return ready
    }
}

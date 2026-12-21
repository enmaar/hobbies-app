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

    // ------------------------------------------------------------------ P5-08b (D386): paid piece sheets of real companions

    /** The painted form (1..[FORMS]) a companion's form index shows; 3 or 5 forms reuse the 4 paintings, spread evenly. */
    fun painted(form: Int, forms: Int): Int = if (forms <= 1) 1 else 1 + Math.round(form.coerceIn(0, forms - 1) * (FORMS - 1f) / (forms - 1f))

    /**
     * Paid pieces per `<item>:<painted form>`, loaded off the main thread by the Hero screen; none = the free creature.
     * ChatGPT F04: an entry is valid only for the exact picture it was cut from ([PaidEntry.sha256]), the rig it was fitted
     * to and the cache generation it was loaded in; [clearPaid] (a new import, a restore) starts a new generation, so a
     * load that was still running then is never shown.
     */
    class PaidEntry(val sha256: String, val plan: BodyPlan, val gen: Long, val pieces: List<Piece>)
    @Volatile var paid: Map<String, PaidEntry> = emptyMap(); private set
    @Volatile var paidGen: Long = 0; private set
    fun paidKey(item: Long, f: Int) = "$item:$f"

    /**
     * D801: the rig a title's own imported pet was painted for (an owl is a bird whatever the companion's seed said), by
     * title id. Filled off the main thread by the Hero page's picture pass; display only (the saved companion is unchanged).
     */
    @Volatile var ownPlans: Map<Long, BodyPlan> = emptyMap()
    /** The rig a companion is drawn with: its title's own pet's rig when one is imported, else its own. */
    fun drawPlan(c: com.hobbies.tracker.rpg.CompanionRec): BodyPlan = ownPlans[c.item] ?: com.hobbies.tracker.rpg.Companions.plan(c)
    fun paidFor(item: Long, form: Int, forms: Int, plan: BodyPlan): List<Piece>? =
        paid[paidKey(item, painted(form, forms))]?.takeIf { it.plan == plan && it.gen == paidGen }?.pieces
    /** Whether [key] holds exactly picture [sha] for [plan] in this generation (nothing to load). */
    fun hasPaid(key: String, sha: String, plan: BodyPlan): Boolean = paid[key]?.let { it.sha256 == sha && it.plan == plan && it.gen == paidGen } == true
    /** Stores pieces loaded in generation [gen]; dropped when the generation moved on meanwhile. */
    @Synchronized fun putPaid(key: String, e: PaidEntry): Boolean { if (e.gen != paidGen) return false; paid = paid + (key to e); return true }
    /** Forgets the loaded paid pieces (a new import, a restore, Hobbies Test reset); they load again. */
    @Synchronized fun clearPaid() { paid = emptyMap(); paidGen++; cleared.value = cleared.value + 1 }
    /** Bumped by [clearPaid]: the Hero page's picture pass keys on it, so dropped pieces load again at once. */
    val cleared = kotlinx.coroutines.flow.MutableStateFlow(0)

    /**
     * Fits a paid piece sheet onto the rig (pure, unit-tested). The lab laid the five pieces out as asked (top row: body,
     * head, tail; bottom row: front leg + back leg, or for a bird wing + leg). Rows are told apart by height, pieces in a
     * row by x. The whole sheet is scaled so the body has the proof's width; joints sit where the P5-08p proof put them,
     * relative to the body, and the feet stand on the ground. Null when the sheet doesn't hold exactly those five pieces.
     * Each spec's [Spec.file] is the index of its box in [boxes] (`[x, y, w, h]` in sheet pixels).
     */
    fun fit(plan: BodyPlan, boxes: List<List<Int>>): List<Spec>? {
        if (boxes.size != 5 || boxes.any { it.size != 4 || it[2] <= 0 || it[3] <= 0 }) return null
        val byY = boxes.indices.sortedBy { boxes[it][1] + boxes[it][3] / 2f }
        val top = byY.take(3).sortedBy { boxes[it][0] }
        val bottom = byY.drop(3).sortedBy { boxes[it][0] }
        // The two rows must really be rows: every top piece's middle above every bottom piece's middle.
        fun mid(i: Int) = boxes[i][1] + boxes[i][3] / 2f
        if (top.maxOf(::mid) >= bottom.minOf(::mid)) return null
        val (bodyI, headI, tailI) = top
        val body = boxes[bodyI]
        val quad = plan != BodyPlan.BIRD
        val bw = if (quad) 0.6755f else 0.4613f
        val k = bw / body[2]
        fun w(i: Int) = boxes[i][2] * k
        fun h(i: Int) = boxes[i][3] * k
        val bh = h(bodyI)
        val out = ArrayList<Spec>()
        fun add(part: Part, i: Int, x: Float, y: Float, ax: Float, ay: Float, far: Boolean = false) =
            out.add(Spec("paid", part, i.toString(), x, y, w(i), h(i), ax, ay, far))
        if (quad) {
            val (frontI, backI) = bottom
            val legAy = 0.1f
            val legY = -(1f - legAy) * maxOf(h(frontI), h(backI))
            val by = legY
            add(Part.TAIL, tailI, -0.40f * bw, by - 0.20f * bh, 0.8955f, 0.5f)
            add(Part.LEG_BACK_FAR, backI, -0.35f * bw, legY, 0.5f, legAy, far = true)
            add(Part.LEG_FRONT_FAR, frontI, 0.14f * bw, legY, 0.4f, legAy, far = true)
            add(Part.LEG_BACK_NEAR, backI, -0.26f * bw, legY + 0.05f * bh, 0.5f, legAy)
            add(Part.LEG_FRONT_NEAR, frontI, 0.24f * bw, legY + 0.05f * bh, 0.4f, legAy)
            add(Part.BODY, bodyI, 0f, by, 0.5f, 0.5f)
            add(Part.HEAD, headI, 0.36f * bw, by - 0.20f * bh, 0.24f, 0.69f)
        } else {
            val (wingI, legI) = bottom
            val legAy = 0.1f
            val legY = -(1f - legAy) * h(legI)
            val by = legY - 0.36f * bh
            add(Part.WING_FAR, wingI, 0.16f * bw, by - 0.20f * bh, 0.8956f, 0.4041f, far = true)
            add(Part.TAIL, tailI, -0.34f * bw, by + 0.16f * bh, 0.8971f, 0.536f)
            add(Part.LEG_BACK_FAR, legI, -0.06f * bw, legY, 0.2216f, legAy, far = true)
            add(Part.LEG_BACK_NEAR, legI, 0.06f * bw, legY, 0.2216f, legAy)
            add(Part.BODY, bodyI, 0f, by, 0.5f, 0.5f)
            add(Part.HEAD, headI, 0.30f * bw, by - 0.28f * bh, 0.292f, 0.6679f)
            add(Part.WING_NEAR, wingI, 0.12f * bw, by - 0.14f * bh, 0.8956f, 0.4041f)
        }
        return out
    }

    /**
     * Cuts the fitted pieces out of a paid sheet [file] (off the main thread) and keeps them under [key]. The sheet is
     * decoded at half size at most (a 1536 px sheet stays well under 4 MB), each piece copied out once.
     */
    fun loadPaid(key: String, plan: BodyPlan, file: java.io.File, boxes: List<List<Int>>, sha256: String): Boolean {
        val gen = paidGen
        if (hasPaid(key, sha256, plan)) return true
        val specs = fit(plan, boxes) ?: return false
        val o = BitmapFactory.Options().apply { inSampleSize = 2 }
        val sheet = runCatching { BitmapFactory.decodeFile(file.path, o) }.getOrNull() ?: return false
        run {
            val scale = 1f / o.inSampleSize
            val cut = HashMap<String, Bitmap>()
            val pieces = specs.map { sp ->
                val b = boxes[sp.file.toInt()]
                val bmp = cut.getOrPut(sp.file) {
                    val x = (b[0] * scale).toInt().coerceIn(0, sheet.width - 1)
                    val y = (b[1] * scale).toInt().coerceIn(0, sheet.height - 1)
                    val w = (b[2] * scale).toInt().coerceIn(1, sheet.width - x)
                    val h = (b[3] * scale).toInt().coerceIn(1, sheet.height - y)
                    Bitmap.createBitmap(sheet, x, y, w, h)
                }
                Piece(sp, bmp)
            }
            return putPaid(key, PaidEntry(sha256, plan, gen, pieces))
        }
    }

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

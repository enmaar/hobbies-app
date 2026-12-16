package com.hobbies.tracker.rpg

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * P6-07p sanctuary proof (design `reports/P6-05-07_design.md` §3.5, P5-09+10 rules D218/D219/D224): the numbers behind
 * the three companion places drawn on the P6-05p village renderer: the **sanctuary** (an area per media family where
 * finished companions stand), the **memorial** (a stone per fall that stands, permanent; a revived companion keeps its
 * stone) and the **expedition grounds** (read-only history of expeditions, companions walking out and back).
 *
 * Pure maths on synthetic, in-memory demo companions only (Hobbies Test): nothing is saved, synced, paid or sent, and no
 * reward code reads it, so viewing can never grant or regrant anything (I06). The product build (P6-06+07) reads the
 * real records instead (`Companions.where/sanctuary/memorial`, the `exp:` ledger entries); the states here mirror those.
 */
object SanctuaryLayout {
    /** Media families (moment families only, never habit data: design §3.9). One sanctuary area each, west to east. */
    enum class Family(val label: String, val hue: Float) {
        GAMES("Games", 205f), AUDIOBOOKS("Audiobooks", 32f), MANGA("Manga", 350f),
        ANIME("Anime", 280f), SERIES("Series", 160f), BOOKS("Books", 50f),
    }

    /** Where a companion's story stands (the P5-09 lifecycle, as the filters name it). */
    enum class State(val label: String) {
        ACTIVE("Active"), PAUSED("Paused"), CAUGHT_UP("Caught up"), FINISHED("Finished"), FALLEN("Fallen"), REVIVED("Revived"),
    }

    /** Where it is shown: with the hero (title in play), standing in its sanctuary area (finished), or in the memorial (fell). */
    enum class Where { HERO, SANCTUARY, MEMORIAL }

    /**
     * One synthetic companion. [id] has the real derived-id shape (`cmp:` + item) but a demo item range, never saved.
     * [form] 0..3 (D222: 4 forms; finished = final form). [fellAt]/[backAt] = epoch days of the fall and the return.
     */
    data class Demo(
        val id: String, val name: String, val title: String, val family: Family, val plan: BodyPlan, val seed: Long,
        val form: Int, val state: State, val fellAt: Long?, val backAt: Long?,
    ) {
        val where: Where get() = when (state) {
            State.FINISHED -> Where.SANCTUARY
            State.FALLEN -> Where.MEMORIAL
            else -> Where.HERO
        }
        /** In the memorial: every fall that stands, also after a revival (D218: permanent, never removed). */
        val remembered: Boolean get() = fellAt != null
        /** It fell and came back (now revived, or later finished, paused, ...): the stone stays, with a flower. */
        val cameBack: Boolean get() = fellAt != null && backAt != null
    }

    private val NAMES = listOf(
        "Ember", "Moss", "Rune", "Kestrel", "Juniper", "Soot", "Pip", "Vesper", "Bramble", "Cinder", "Wren", "Sable", "Lumen",
        "Thistle", "Ash", "Fern", "Onyx", "Quill", "Rook", "Sorrel", "Tansy", "Umber", "Wisp", "Yarrow", "Zephyr", "Briar",
    )

    /** Demo sizes the proof can switch between (design AC 8: "hundreds of synthetic companions"). */
    val SIZES = listOf(24, 120, 300, 600)

    /**
     * [n] synthetic companions, fully determined by ([n], [seed]): about 55 % finished, 15 % active, 8 % paused, 8 %
     * caught up, 8 % fallen and 6 % revived, spread over the six families and both body plans. [today] = epoch day.
     */
    fun demo(n: Int, today: Long, seed: Long = 607L): List<Demo> = List(n.coerceAtLeast(0)) { i ->
        val r = java.util.Random(seed * 1_000_003L + i * 7_919L)
        val roll = r.nextInt(100)
        val state = when {
            roll < 55 -> State.FINISHED
            roll < 70 -> State.ACTIVE
            roll < 78 -> State.PAUSED
            roll < 86 -> State.CAUGHT_UP
            roll < 94 -> State.FALLEN
            else -> State.REVIVED
        }
        val family = Family.entries[r.nextInt(Family.entries.size)]
        val plan = if (r.nextBoolean()) BodyPlan.QUAD else BodyPlan.BIRD
        val cseed = r.nextLong()
        // The final form only at a true finish (D222); caught up stays one form short.
        val form = when (state) { State.FINISHED -> 3; State.CAUGHT_UP -> 2; else -> r.nextInt(3) }
        // About one in ten companions that are alive now fell once earlier and came back (D218: its stone stays forever).
        val earlier = state != State.FALLEN && state != State.REVIVED && r.nextInt(10) == 0
        val fell = if (state == State.FALLEN || state == State.REVIVED || earlier) today - 2 - r.nextInt(400) else null
        val back = if (state != State.FALLEN && fell != null) fell + 1 + r.nextInt((today - fell).toInt().coerceAtLeast(1)) else null
        Demo("cmp:demo${i + 1}", NAMES[Math.floorMod(cseed, NAMES.size.toLong()).toInt()] + " ${i + 1}", "${family.label} title ${i + 1}",
            family, plan, cseed, form, state, fell, back?.coerceAtMost(today))
    }

    /** Search and filters (design §3.5: family, status), by name, title, family or state words; case ignored. */
    fun filter(all: List<Demo>, query: String, family: Family?, state: State?): List<Demo> {
        val q = query.trim().lowercase()
        return all.filter { d ->
            (family == null || d.family == family) && (state == null || d.state == state) &&
                (q.isEmpty() || q in d.name.lowercase() || q in d.title.lowercase() || q in d.family.label.lowercase() || q in d.state.label.lowercase())
        }
    }

    // ---- Sanctuary areas -----------------------------------------------------------------------------------------

    /** Width of one family's area: the six areas fill the three-screen strip. */
    const val AREA_W = VillageMotion.STRIP_W / 6f
    /** Companions standing in an area's picture at one time; more rotate through (all are in the list, C06). */
    const val ON_SCREEN = 5
    /** Seconds before an area's picture shows its next group. */
    const val ROTATE_S = 9f

    fun areaX(f: Family): Float = AREA_W * (f.ordinal + 0.5f)

    /** The area at world x (nearest centre). */
    fun areaAt(x: Float): Family = Family.entries[(x / AREA_W).toInt().coerceIn(0, Family.entries.size - 1)]

    /** The companions standing in [f]'s area (finished), in a stable order (the list order). */
    fun residents(all: List<Demo>, f: Family): List<Demo> = all.filter { it.family == f && it.where == Where.SANCTUARY }

    /** Which of [n] residents are in the picture at time [t]: groups of [ON_SCREEN] in turn (still = always the first). */
    fun rotation(n: Int, t: Float): IntRange {
        if (n <= ON_SCREEN) return 0 until n
        val groups = (n + ON_SCREEN - 1) / ON_SCREEN
        val g = Math.floorMod((if (t.isFinite()) t / ROTATE_S else 0f).toInt(), groups)
        val start = g * ON_SCREEN
        return start until minOf(n, start + ON_SCREEN)
    }

    /** Slot [i] of an area: x offset from the area centre and lane (0 back .. 1 front). Back slots on the dais, two in front. */
    fun slot(i: Int): Pair<Float, Float> = when (i % ON_SCREEN) {
        0 -> 0f to 0.05f
        1 -> -78f to 0.2f
        2 -> 78f to 0.2f
        3 -> -42f to 0.85f
        else -> 46f to 0.95f
    }

    // ---- Memorial ------------------------------------------------------------------------------------------------

    /** Stones in the memorial picture (newest falls); every other fall is a row in the list (C06). */
    const val STONES = 18
    /** Spacing of the stones along the strip, west to east. */
    const val STONE_GAP = 112f
    const val STONE_X0 = 150f

    /** The memorial: every companion with a fall that stands, newest fall first (ties by id, stable). */
    fun memorial(all: List<Demo>): List<Demo> = all.filter { it.remembered }.sortedWith(compareByDescending<Demo> { it.fellAt }.thenBy { it.id })

    fun stoneX(i: Int): Float = STONE_X0 + i * STONE_GAP

    /** The stone nearest world x among [n] stones in the picture, or -1 when none is within reach. */
    fun stoneAt(x: Float, n: Int): Int {
        if (n <= 0) return -1
        val i = Math.round((x - STONE_X0) / STONE_GAP).coerceIn(0, n - 1)
        return if (abs(stoneX(i) - x) <= STONE_GAP / 2) i else -1
    }

    /**
     * The local memorial panel text (P5-09 fallback: still pose, dimmed, short template text). Dates are epoch days.
     * A revived companion keeps the panel and gets one more line; nothing is ever removed.
     */
    fun panel(d: Demo): List<String> = buildList {
        val fell = d.fellAt ?: return@buildList
        add("${d.name} fell when ${d.title} was set aside (${date(fell)}).")
        add("Its form and its story stay here. Nothing it earned is taken.")
        val back = d.backAt
        if (back != null) add("It came back with you when ${d.title} resumed (${date(back)}).")
        else add("Resume ${d.title} to bring the same companion back.")
    }

    fun date(epochDay: Long): String = java.time.LocalDate.ofEpochDay(epochDay).toString()

    // ---- Expedition grounds --------------------------------------------------------------------------------------

    /**
     * One expedition from history (I06): started by a genuine log (`exp:<log id>`), its outcome frozen when it was
     * rolled. Read only here: the gift line is text; no part of this proof can pay it again.
     */
    data class Trip(val id: String, val companion: Demo, val region: Family, val gift: String, val day: Long, val undone: Boolean)

    private val GIFTS = listOf("12 gold", "8 gold", "1 shard", "a keepsake feather", "a keepsake stone", "15 gold", "2 shards")

    /** [n] synthetic expeditions by the companions with the hero, newest first; about one in twelve was undone (its gift reversed). */
    fun trips(all: List<Demo>, n: Int, today: Long, seed: Long = 610L): List<Trip> {
        val walkers = all.filter { it.where == Where.HERO }
        if (walkers.isEmpty()) return emptyList()
        return List(n.coerceAtLeast(0)) { i ->
            val r = java.util.Random(seed * 31L + i * 104_729L)
            Trip("exp:demo${i + 1}", walkers[r.nextInt(walkers.size)], Family.entries[r.nextInt(Family.entries.size)],
                GIFTS[r.nextInt(GIFTS.size)], today - i / 2, undone = r.nextInt(12) == 0)
        }
    }

    /**
     * The derived lists the picture and the list read every frame, worked out once per demo size (not per frame):
     * the residents of each area and the memorial order with each entry's position.
     */
    class Snapshot(val all: List<Demo>, val trips: List<Trip>) {
        val residents: Map<Family, List<Demo>> = Family.entries.associateWith { residents(all, it) }
        val memorial: List<Demo> = memorial(all)
        val memorialIndex: Map<String, Int> = memorial.withIndex().associate { (i, d) -> d.id to i }
        val stones: List<Demo> = memorial.take(STONES)
    }

    /** Where the camp is (west) and where the region gate stands (east), in world units. */
    const val CAMP_X = 330f
    const val GATE_X = VillageMotion.STRIP_W - 260f
    /** Seconds for one round trip in the picture (out, away beyond the gate, back). */
    const val TRIP_S = 34f
    /** Trips walking in the picture at one time (the newest ones). */
    const val WALKING = 6

    /** One walker's place at time [t]: x, facing, whether it is in view (false = away beyond the gate) and whether it carries its gift home. */
    data class Leg(val x: Float, val facing: Float, val shown: Boolean, val homeward: Boolean, val walking: Boolean)

    private const val TAU = (2.0 * PI).toFloat()

    /**
     * Walker [i] at time [t]: rests at the camp, walks out to the gate, is away a while, walks back carrying its gift.
     * Each walker starts at its own point of the loop so they never move as one. Fully determined by ([i], [t]).
     */
    fun leg(i: Int, t: Float): Leg {
        val ph = ((t / TRIP_S + i * 0.173f) % 1f + 1f) % 1f
        val rest = CAMP_X - 60f + (i % 3) * 55f
        val span = GATE_X - rest
        return when {
            ph < 0.18f -> Leg(rest + 6f * sin(TAU * ph * 3f), 1f, shown = true, homeward = false, walking = false)
            ph < 0.48f -> Leg(rest + span * ((ph - 0.18f) / 0.30f), 1f, shown = true, homeward = false, walking = true)
            ph < 0.62f -> Leg(GATE_X, 1f, shown = false, homeward = false, walking = false)
            ph < 0.92f -> Leg(GATE_X - span * ((ph - 0.62f) / 0.30f), -1f, shown = true, homeward = true, walking = true)
            else -> Leg(rest, 1f, shown = true, homeward = true, walking = false)
        }
    }
}

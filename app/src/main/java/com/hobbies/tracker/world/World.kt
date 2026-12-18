package com.hobbies.tracker.world

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * P6-05 living world (design `master-kit/reports/P6-05-07_design.md` §3.2, §3.3, §3.7, §3.8; D257, D259 A, D260 A).
 *
 * The village is a PURE function of a static, versioned catalog (`assets/world/catalog.json`) and facts the app already
 * saves and restores elsewhere: the worn home tier, unlocked achievements, beaten bosses, validated story chapters and
 * the companions with the hero. Nothing here is stored, synced, backed up or paid, so restore, reinstall and offline
 * always rebuild the same world, and a render bug can never lose anything.
 *
 * - **Unlocks (D260 A):** a place opens only from real achievements, beaten bosses or validated story chapters; never
 *   from gold, visits or walking. No reward code reads this package (unit test), so the world never pays.
 * - **Spoiler wall:** a locked building or region shows no name, blurb or entry (a "Locked place" silhouette); a locked
 *   decoration is simply not there yet.
 * - **Ids:** `bld:` / `dec:` / `rgn:` + a permanent slug (D128 shape, derived, static, never saved). A renamed place
 *   keeps its slug; a new catalog version only adds places (pinned by a test).
 * - **Free art first (D259 A):** every look is an existing painted picture or code-drawn; paid world art needs its own
 *   G07 card later.
 * - **Widgets (I12):** [manifest] is the scene a widget may draw; it names assets only and never asks for a picture.
 */
object World {
    const val CATALOG_ASSET = "world/catalog.json"
    /** Catalog versions this app reads (a newer catalog adds places only, so its known fields still read). */
    const val VERSION = 1
    const val LOCKED = "Locked place"
    /** The derived id kinds the world uses (static place ids, never record ids). */
    val KINDS = setOf("rgn", "bld", "dec")
    private val ID = Regex("^(rgn|bld|dec):[a-z0-9-]{1,64}$")
    private val LOOK = Regex("^(home|house:[0-9]|gate|lantern|garden)$")
    /** Where a place may lead (each is one tap from the tracker: a tab or a Hero part). */
    val ROUTES = setOf("home", "hero", "library", "stats", "hero:overview", "hero:bosses", "hero:quests", "hero:stickers",
        "hero:skills", "hero:wardrobe", "hero:companions")
    /** World units (the same as the renderer's): the strip is three 720-unit screens; the map is one 720 x 440 view. */
    const val STRIP_W = 2160f
    const val MAP_W = 720f
    const val MAP_H = 440f
    const val MAP_HORIZON = 150f

    @Serializable data class Rule(val always: Boolean = false, val ach: String? = null, val kills: Int? = null, val story: Int? = null)
    @Serializable data class StripSpot(val x: Float, val scale: Float = 1f, val back: Boolean = false)
    @Serializable data class MapSpot(val x: Float, val y: Float)
    @Serializable data class Place(
        val id: String, val name: String, val look: String, val rule: Rule, val opens: String,
        val blurb: String = "", val strip: StripSpot? = null, val map: MapSpot? = null,
    )
    @Serializable data class Catalog(val version: Int, val places: List<Place>)

    class CatalogError(msg: String) : IllegalStateException(msg)

    // A newer catalog may add fields: ignored here, so its places still read (they only ever add, never re-key).
    private val json = Json { ignoreUnknownKeys = true }

    /** Reads and checks a catalog; any problem throws [CatalogError] (the screen then shows the home alone, never a crash). */
    fun parse(text: String): Catalog {
        val c = runCatching { json.decodeFromString(Catalog.serializer(), text) }
            .getOrElse { throw CatalogError("catalog unreadable: ${it.message?.take(120)}") }
        problems(c).firstOrNull()?.let { throw CatalogError(it) }
        return c
    }

    /** Every reason a catalog is not usable (empty = fine). */
    fun problems(c: Catalog): List<String> = buildList {
        if (c.version < 1) add("catalog version ${c.version}")
        if (c.places.map { it.id }.toSet().size != c.places.size) add("duplicate place id")
        if (c.places.count { it.look == "home" } != 1) add("the catalog needs exactly one home")
        for (p in c.places) {
            if (!ID.matches(p.id)) add("${p.id}: not a bld:/dec:/rgn: slug")
            if (p.name.isBlank() || p.name.length > 40) add("${p.id}: name")
            if (p.blurb.length > 120) add("${p.id}: blurb too long")
            if (!LOOK.matches(p.look)) add("${p.id}: look ${p.look}")
            if (p.opens !in ROUTES) add("${p.id}: opens ${p.opens}")
            val r = p.rule
            if (listOf(r.always, r.ach != null, r.kills != null, r.story != null).count { it } != 1) add("${p.id}: exactly one unlock rule")
            if ((r.kills ?: 1) < 1 || (r.story ?: 1) < 1 || r.ach?.isBlank() == true) add("${p.id}: rule value")
            if (p.look == "home" && (!r.always || !p.id.startsWith("bld:"))) add("${p.id}: the home is a building that is always there")
            if (p.look in setOf("lantern", "garden") != p.id.startsWith("dec:")) add("${p.id}: decorations are dec: and only dec: are decorations")
            if (p.look == "gate" != p.id.startsWith("rgn:")) add("${p.id}: regions are gates and only gates are regions")
            if (p.strip == null && p.map == null) add("${p.id}: neither on the strip nor on the map")
            p.strip?.let { s -> if (s.x !in 0f..STRIP_W || s.scale !in 0.3f..1.2f) add("${p.id}: strip spot") }
            p.map?.let { m -> if (m.x !in 0f..MAP_W || m.y !in MAP_HORIZON..MAP_H) add("${p.id}: map spot") }
            if (p.id.startsWith("dec:") && p.map != null) add("${p.id}: decorations stand in the village only")
        }
    }

    /** A companion with the hero, as the world draws it (its record's identity; display only). */
    data class Crew(val id: String, val name: String, val plan: String, val form: Int, val forms: Int, val seed: Long)

    /**
     * What the world is derived from, all already saved and restored elsewhere: [homeTier] = the worn home (0..9),
     * [achievements] = unlocked achievement ids, [kills] = bosses beaten, [storyUnlocks] = validated story chapters
     * read past the spoiler wall, [crew] = the companions with the hero (newest activity first).
     */
    data class Facts(val homeTier: Int, val achievements: Set<String>, val kills: Int, val storyUnlocks: Int, val crew: List<Crew> = emptyList())

    fun isOpen(p: Place, f: Facts): Boolean {
        val r = p.rule
        return when {
            r.always -> true
            r.ach != null -> r.ach in f.achievements
            r.kills != null -> f.kills >= r.kills
            r.story != null -> f.storyUnlocks >= r.story
            else -> false
        }
    }

    /**
     * One place as the world shows it. A locked place has NO [name], [blurb] or [opens] (spoiler wall, no entry); its
     * [look] keeps only the shape (a house, the home or a gate silhouette).
     */
    data class PlaceView(
        val id: String, val open: Boolean, val name: String?, val blurb: String?, val look: String, val opens: String?,
        val strip: StripSpot?, val map: MapSpot?,
    ) {
        val kind: String get() = id.substringBefore(':')
        /** The text equivalent (list rows, TalkBack). */
        val label: String get() = if (open) name ?: LOCKED else LOCKED
        /** A locked decoration is not there yet (nothing drawn, no row); locked buildings and regions are silhouettes. */
        val present: Boolean get() = open || kind != "dec"
    }

    data class View(val version: Int, val homeTier: Int, val places: List<PlaceView>, val crew: List<Crew>) {
        val shown: List<PlaceView> get() = places.filter { it.present }
    }

    /** The world for these facts. The same catalog and facts always give the same world (restore, reinstall, offline). */
    fun derive(c: Catalog, f: Facts): View = View(
        c.version, f.homeTier.coerceIn(0, 9),
        c.places.map { p ->
            if (isOpen(p, f)) PlaceView(p.id, true, p.name, p.blurb.ifBlank { null }, p.look, p.opens, p.strip, p.map)
            else PlaceView(p.id, false, null, null, p.look, null, p.strip, p.map)
        },
        f.crew.distinctBy { it.id },
    )

    // ---- "Who is here": every entity is also a row (C06, B40-T03) ------------------------------------------------

    data class Row(val id: String, val label: String, val kind: String, val opens: String?)

    fun kindLabel(p: PlaceView): String = when {
        !p.open -> "Locked"
        p.kind == "rgn" -> "Region"
        p.kind == "dec" -> "Decoration"
        p.look == "home" -> "Your home"
        else -> "Building"
    }

    fun rows(v: View): List<Row> = buildList {
        add(Row("hero", "Your hero", "Hero", "hero"))
        v.crew.forEach { add(Row(it.id, it.name, "Companion", "hero:companions")) }
        v.shown.forEach { add(Row(it.id, it.label, kindLabel(it), it.opens)) }
    }

    /** Rows whose name or kind contains [query] (any case); an empty query gives every row. */
    fun search(rows: List<Row>, query: String): List<Row> {
        val q = query.trim().lowercase()
        return if (q.isEmpty()) rows else rows.filter { q in it.label.lowercase() || q in it.kind.lowercase() }
    }

    // ---- Widgets and the Home preview (I12) ------------------------------------------------------------------------

    /**
     * The scene a widget or the Home preview may draw: sky phase, worn home, the companions in front and the open
     * places, plus the asset paths that make it. Pure data: it names pictures that ship with the app and never asks
     * for a new one (widgets never trigger generation).
     */
    data class Manifest(val version: Int, val sky: String, val homeTier: Int, val crew: List<String>, val open: List<String>, val assets: List<String>, val still: Boolean)

    val SKIES = setOf("dawn", "day", "dusk", "night")

    fun manifest(v: View, sky: String, still: Boolean, maxCrew: Int = 3): Manifest {
        val s = if (sky in SKIES) sky else "night"
        val houses = (listOf(v.homeTier) + v.shown.filter { it.open && it.look.startsWith("house:") }.map { it.look.removePrefix("house:").toInt() })
            .distinct().sorted().map { "hero/house/house_$it.webp" }
        return Manifest(v.version, s, v.homeTier, v.crew.take(maxCrew).map { it.id }, v.places.filter { it.open }.map { it.id },
            listOf("hero/background/bg_$s.webp") + houses, still)
    }
}

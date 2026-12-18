package com.hobbies.tracker.world

import com.hobbies.tracker.data.Moment

/**
 * P6-06 proof (P6-06p, design `master-kit/reports/P6-05-07_design.md` §3.2-3.4, D257 derived world, D260 option A shown):
 * which places of the world map are open, as a PURE function of facts the app already saves (switched-on moments,
 * finished titles per moment family, validated story unlock ids). Nothing here is stored, synced or paid; a visit,
 * walk or card never reaches a reward path (no rpg/generation code imports this package; unit test).
 *
 * Place ids are D128-style derived ids (`rgn:` + a permanent slug). They are static and never saved, so the proof does
 * not register the kind yet; the P6-06 build registers `rgn:` in the D128 registry (DEFERRED "P6-06p").
 */
object Regions {
    /** Catalog version: a renamed place keeps its slug; a new version only adds places. */
    const val VERSION = 1
    const val VILLAGE = "rgn:village"

    sealed class Rule {
        /** Always open (the village in the middle). */
        object Always : Rule()
        /** Open after [count] finished titles in this moment family (real activity). */
        data class Finished(val moment: Moment, val count: Int) : Rule()
        /** Open after this exact validated story unlock id (I09); never from gold (D260 A). */
        data class Story(val unlockId: String) : Rule()
        /** P6-06 (D411): open after [count] validated story chapters past the spoiler wall (the village's own rule). */
        data class Chapters(val count: Int) : Rule()
    }

    /**
     * One place. [family] = the moment the place belongs to (shown only while that moment is switched on; its unlock
     * history is never lost because it is derived). [x]/[y] = position on the map, 0..1. Names are made-up proof text.
     */
    data class Place(val id: String, val family: Moment?, val rule: Rule, val name: String, val blurb: String, val x: Float, val y: Float, val npcs: List<String>)

    val CATALOG: List<Place> = listOf(
        Place(VILLAGE, null, Rule.Always, "The village", "Home, the well and the lantern square.", 0.5f, 0.5f, listOf("npc.village.keeper")),
        Place("rgn:road", Moment.CAR, Rule.Finished(Moment.CAR, 1), "The Long Road", "Milestones that hum old stories.", 0.18f, 0.28f, listOf("npc.road.carter")),
        Place("rgn:ink", Moment.QUICK, Rule.Finished(Moment.QUICK, 1), "Ink Alley", "Paper lanterns and quick sketches.", 0.82f, 0.28f, listOf("npc.ink.printer")),
        Place("rgn:stacks", Moment.KOBO, Rule.Finished(Moment.KOBO, 1), "The Quiet Stacks", "Shelves that whisper when you pass.", 0.12f, 0.62f, listOf("npc.stacks.archivist")),
        Place("rgn:keep", Moment.DECK, Rule.Finished(Moment.DECK, 1), "Questing Keep", "Banners of finished adventures.", 0.88f, 0.62f, listOf("npc.keep.herald")),
        Place("rgn:arcade", Moment.BIG_SCREEN, Rule.Finished(Moment.BIG_SCREEN, 1), "The Lantern Arcade", "Screens glowing like hearths.", 0.32f, 0.86f, listOf("npc.arcade.tinker")),
        Place("rgn:dusk", Moment.BEDTIME, Rule.Finished(Moment.BEDTIME, 1), "Duskwater", "A calm harbour for the evening.", 0.68f, 0.86f, listOf("npc.dusk.ferrier")),
        Place("rgn:ford", null, Rule.Story("unlock:proof.ford"), "The Wide Ford", "Where the side tale crossed the river.", 0.5f, 0.12f, listOf("npc.ford.hermit")),
    )

    /**
     * P6-06 live catalog (D411): the proof's places and slugs, with the ford opened by two validated story chapters (the
     * app has no per-chapter unlock ids yet; the village uses the same chapter count). Slugs are permanent.
     */
    val LIVE: List<Place> = CATALOG.map { if (it.id == "rgn:ford") it.copy(rule = Rule.Chapters(2), blurb = "Where your story crossed the river.") else it }

    /** The facts the world is derived from (all already saved elsewhere; the proof fills them in memory). */
    data class Facts(val on: Set<Moment>, val finished: Map<Moment, Int> = emptyMap(), val unlocks: Set<String> = emptySet(), val chapters: Int = 0)

    /** What the map shows. A locked place has NO name, blurb or NPC (spoiler wall): only a neutral silhouette label. */
    data class View(val id: String, val open: Boolean, val name: String?, val blurb: String?, val x: Float, val y: Float, val npcs: List<String>) {
        /** The text equivalent for TalkBack and the list (B40-T03). */
        val label: String get() = if (open) name ?: LOCKED_LABEL else LOCKED_LABEL
    }

    const val LOCKED_LABEL = "Locked place"

    fun isOpen(p: Place, f: Facts): Boolean = when (val r = p.rule) {
        Rule.Always -> true
        is Rule.Finished -> (f.finished[r.moment] ?: 0) >= r.count
        is Rule.Story -> r.unlockId in f.unlocks
        is Rule.Chapters -> f.chapters >= r.count
    }

    /** The map: places of switched-on families (and family-free places), in catalog order. */
    fun views(f: Facts, catalog: List<Place> = CATALOG): List<View> = catalog
        .filter { it.family == null || it.family in f.on }
        .map { p -> if (isOpen(p, f)) View(p.id, true, p.name, p.blurb, p.x, p.y, p.npcs) else View(p.id, false, null, null, p.x, p.y, emptyList()) }

    /** The shortcut bar, always visible on the map (core tracker actions never need walking). */
    val SHORTCUTS = listOf("Log", "Timer", "Library", "Hero", "Stats")

    /** Every destination is also a list row: the open places plus the shortcuts (locked places are rows too, unnamed). */
    fun rows(views: List<View>): List<String> = views.map { it.label } + SHORTCUTS

    // ---- light walking: the hero walks along a straight path towards a tapped open place.

    /** One walking step of at most [step] (map units) from [from] towards [to]; arrives exactly. */
    fun walk(from: Pair<Float, Float>, to: Pair<Float, Float>, step: Float): Pair<Float, Float> {
        val dx = to.first - from.first; val dy = to.second - from.second
        val d = kotlin.math.sqrt(dx * dx + dy * dy)
        if (d <= step || d == 0f) return to
        return Pair(from.first + dx / d * step, from.second + dy / d * step)
    }

    /** A walk target: only an open place; a locked place can't be entered. */
    fun target(views: List<View>, id: String): View? = views.firstOrNull { it.id == id && it.open }

    // ---- NPC text cards (local text; P6-04 dialogue replaces it when present).

    private val CARDS = mapOf(
        "npc.village.keeper" to "The lantern keeper nods. \"The square is yours. Rest a while before the next road.\"",
        "npc.road.carter" to "A carter taps a milestone. \"Every mile you listened to is written here.\"",
        "npc.ink.printer" to "The printer wipes her hands. \"Short pages, quick hearts. Come back any time.\"",
        "npc.stacks.archivist" to "The archivist whispers. \"Quiet now. The books are listening too.\"",
        "npc.keep.herald" to "The herald lifts a banner. \"Your finished quests fly above these walls.\"",
        "npc.arcade.tinker" to "A tinker grins. \"These screens glow for the games you chose to finish.\"",
        "npc.dusk.ferrier" to "The ferrier unties the boat. \"Evening waters are calm. Rest well.\"",
        "npc.ford.hermit" to "The hermit points at the water. \"You crossed here once. The river remembers.\"",
    )

    /** The card for an NPC in an OPEN place; null for a locked place or an unknown NPC (never a leak). */
    fun card(views: List<View>, placeId: String, npc: String): String? {
        val v = views.firstOrNull { it.id == placeId && it.open } ?: return null
        if (npc !in v.npcs) return null
        return CARDS[npc]
    }

    /** All card texts (for the output check in tests: short, one line, no reward or guilt words). */
    val ALL_CARDS: Collection<String> get() = CARDS.values
}

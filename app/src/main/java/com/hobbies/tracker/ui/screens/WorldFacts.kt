package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Tiers
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.world.World

/**
 * P6-05: the world's facts read from what the app already saves (design §3.2, I07/I09). Pure and read-only: it takes
 * the hero file, the titles, the unlocked achievements and the count of story chapters past the spoiler wall, and
 * never writes anything. Kept apart from the Compose screen so it is unit-tested.
 */
object WorldFacts {
    /**
     * Boss kills recorded once per title and run (`kill:<item>[:r<run>]`, the same ids the rewards use). P7-08: the kill of
     * an imported finish is claimed without pay (never a kill in this app), so it doesn't count ([items] = the library);
     * ChatGPT F05: nor once its title is deleted (the round marked it `unpaid:` when it claimed it).
     */
    fun kills(st: RpgState, items: List<Item> = emptyList()): Int {
        val frozen = com.hobbies.tracker.importx.Imports.frozenIds(items)
        return st.claimed.count { it.startsWith("kill:") && it !in frozen && (com.hobbies.tracker.importx.Imports.UNPAID + it) !in st.claimed }
    }

    /**
     * The home the scene shows: the worn home (P5-05 wardrobe pointer, checked against what is owned) or, before the
     * wardrobe started, the owned tier. An older save without a wardrobe keeps its home (B27-T04).
     */
    fun homeTier(st: RpgState): Int =
        (if (Wardrobe.active(st)) Wardrobe.worn(st, Tiers(0, 0, st.home)).home else st.home).coerceIn(0, 9)

    fun crew(st: RpgState, items: List<Item>): List<World.Crew> =
        if (!Companions.active(st.stable)) emptyList()
        else Companions.withHero(st.stable, items).map { (c, _) -> World.Crew(c.id, c.name, c.plan, c.form, c.forms, c.seed) }

    /** [all] = every title (dormant ones too), so a woken-then-dormant imported finish's frozen kill never counts. */
    fun of(st: RpgState, items: List<Item>, achievements: Set<String>, storyChapters: Int, all: List<Item> = items): World.Facts =
        World.Facts(homeTier(st), achievements, kills(st, all), storyChapters.coerceAtLeast(0), crew(st, items))

    /**
     * P6-06 (D411; D670): the regions' facts read from the save (pure, read only): switched-on moments (all but [off]),
     * the titles finished per moment family and the validated story chapters past the spoiler wall (the same count
     * the village uses). A title counts once (by id) if it is Finished now OR has a kept completion record that was not
     * taken back ([records], B21 history): a replay (its old run's record is final) or a deleted title never locks its region again,
     * while an Undo or a status correction away from Finished (the record is withdrawn at the next reward round) does.
     */
    fun regions(items: List<Item>, off: Set<com.hobbies.tracker.data.Moment>, chapters: Int,
                records: List<com.hobbies.tracker.rpg.CompletionRecord> = emptyList()): com.hobbies.tracker.world.Regions.Facts {
        val now = items.filter { it.status == com.hobbies.tracker.data.Status.FINISHED }.map { it.id to it.moment }
        val kept = records.filter { !it.withdrawn }.map { it.itemId to it.moment }
        // One moment per title: the title's current moment if it still exists, else its newest record's
        // (history is newest first, so the first entry per id wins).
        val byItem = LinkedHashMap<Long, com.hobbies.tracker.data.Moment>()
        val current = items.associate { it.id to it.moment }
        (now + kept).forEach { (id, m) -> byItem.putIfAbsent(id, current[id] ?: m) }
        return com.hobbies.tracker.world.Regions.Facts(
            com.hobbies.tracker.data.Moment.entries.toSet() - off,
            byItem.values.groupingBy { it }.eachCount(),
            emptySet(), chapters.coerceAtLeast(0),
        )
    }
}

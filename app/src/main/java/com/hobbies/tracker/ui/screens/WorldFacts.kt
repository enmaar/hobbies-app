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
    /** Boss kills recorded once per title and run (`kill:<item>[:r<run>]`, the same ids the rewards use). */
    fun kills(st: RpgState): Int = st.claimed.count { it.startsWith("kill:") }

    /**
     * The home the scene shows: the worn home (P5-05 wardrobe pointer, checked against what is owned) or, before the
     * wardrobe started, the owned tier. An older save without a wardrobe keeps its home (B27-T04).
     */
    fun homeTier(st: RpgState): Int =
        (if (Wardrobe.active(st)) Wardrobe.worn(st, Tiers(0, 0, st.home)).home else st.home).coerceIn(0, 9)

    fun crew(st: RpgState, items: List<Item>): List<World.Crew> =
        if (!Companions.active(st.stable)) emptyList()
        else Companions.withHero(st.stable, items).map { (c, _) -> World.Crew(c.id, c.name, c.plan, c.form, c.forms, c.seed) }

    fun of(st: RpgState, items: List<Item>, achievements: Set<String>, storyChapters: Int): World.Facts =
        World.Facts(homeTier(st), achievements, kills(st), storyChapters.coerceAtLeast(0), crew(st, items))

    /**
     * P6-06 (D411): the regions' facts read from the save (pure, read only): switched-on moments (all but [off]),
     * finished titles per moment family (status Finished; an Undo of the finish is already in the title's status) and
     * the validated story chapters past the spoiler wall (the same count the village uses).
     */
    fun regions(items: List<Item>, off: Set<com.hobbies.tracker.data.Moment>, chapters: Int): com.hobbies.tracker.world.Regions.Facts =
        com.hobbies.tracker.world.Regions.Facts(
            com.hobbies.tracker.data.Moment.entries.toSet() - off,
            items.filter { it.status == com.hobbies.tracker.data.Status.FINISHED }.groupingBy { it.moment }.eachCount(),
            emptySet(), chapters.coerceAtLeast(0),
        )
}

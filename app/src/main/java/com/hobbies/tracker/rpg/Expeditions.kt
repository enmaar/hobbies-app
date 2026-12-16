package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Place

/**
 * P5-10 (D219, owner gate card D224): small automatic companion expeditions and derived relationships. Pure (no Android).
 *
 * - Only a genuine log starts one: exactly [Surprises.eligible] (your own +1 / timer with progress), made on or after
 *   [StableRewards.giftsFrom] (rule 5: stamped once, at 04:00 of the next game day after a checked safety copy). App open,
 *   sync, provider counts, time passing, downtime and viewing the sanctuary never grant anything.
 * - The companion that goes is the logged title's own companion (alive, drawable). The outcome is a deterministic roll
 *   seeded by the hero seed, the rule version and the roll's root log id (`exp:<log id>`): the same log always gives the
 *   same result, and a redo after Undo reuses the undone log's id (the surprise `replays` map), so +1 / Undo / +1 never
 *   rolls again. The gift's gold is frozen with the first roll ([FrozenRoll.gold]); a redo never pays more.
 * - At most [DAILY_CAP] gifts a game day, counted from the claimed `exp:` ids of that day's rolled logs, apart from the
 *   surprise cap (C05). Gifts are existing gold or gear pieces, or a cosmetic keepsake (no new currency, B41-T02).
 * - Undo of the log inside the surprise Undo window takes the gift back through the normal linked correction entry.
 * - Relationships are derived (titles sharing a moment or a media type), cosmetic only: no stats, no storage.
 */
object Expeditions {
    const val KIND = "exp"
    /** The roll rules in force (part of the seed key, so a later rule change can never re-roll an old log). */
    const val RULE = 1
    /** Chance that a genuine log sends its companion out. */
    const val CHANCE = 0.40
    /** D224 A: at most 2 gifts a game day. */
    const val DAILY_CAP = 2
    const val GOLD_MIN = 10
    const val GOLD_SPREAD = 21 // 10..30
    const val SHARDS_MIN = 1
    const val SHARDS_SPREAD = 2 // 1..2

    enum class GiftKind { GOLD, SHARDS, KEEPSAKE }

    /** What a companion is good at: flavour from its media type and body plan (shown, never changes a number). */
    enum class Specialty(val label: String, val line: String) {
        SCOUT("Scout", "roams far and finds things first"),
        TINKER("Tinkerer", "brings back useful bits of gear"),
        SEEKER("Seeker", "loves small, shiny keepsakes"),
        GUARD("Guardian", "keeps watch over the camp"),
    }

    val KEEPSAKES = listOf(
        "a smooth river stone", "a silver feather", "a tiny brass key", "a pressed blue flower", "a glowing seed",
        "an old map scrap", "a shell that hums", "a polished acorn", "a star-shaped pebble", "a twist of red ribbon",
        "a cracked compass", "a little carved bird",
    )

    data class Gift(val kind: GiftKind, val gold: Int, val shards: Int, val keepsake: String?)

    fun id(root: Long): String = Ids.derived(KIND, root)
    fun isExp(id: String) = id.startsWith("$KIND:")

    /** True when gifts are switched on and [at] is on or after the stamp. */
    fun on(s: StableRewards, at: Long) = s.giftsFrom > 0 && at >= s.giftsFrom && Companions.active(s)

    fun specialty(c: CompanionRec): Specialty {
        val base = when (c.type) { "GAME" -> 0; "MANGA", "EBOOK" -> 2; "AUDIOBOOK" -> 3; else -> 1 }
        val nudge = Math.floorMod(c.seed ushr 21, 2L).toInt()
        return Specialty.entries[(base + nudge + (if (c.plan == "BIRD") 1 else 0)) % Specialty.entries.size]
    }

    /**
     * The roll of the log [root] (null = the companion stayed home). Depends on the hero seed and the log id only, so it is
     * the same on every round, after a restore, and for a redo that stands in for an undone log.
     */
    fun roll(heroSeed: Long, root: Long): Gift? {
        val r = Surprises.rnd(heroSeed, "exp:$RULE:$root")
        if (r.nextDouble() >= CHANCE) return null
        val x = r.nextDouble()
        return when {
            x < 0.45 -> Gift(GiftKind.GOLD, GOLD_MIN + r.nextInt(GOLD_SPREAD), 0, null)
            x < 0.75 -> Gift(GiftKind.SHARDS, 0, SHARDS_MIN + r.nextInt(SHARDS_SPREAD), null)
            else -> Gift(GiftKind.KEEPSAKE, 0, 0, KEEPSAKES[r.nextInt(KEEPSAKES.size)])
        }
    }

    /** The gift as a reward event (`exp:<root>`, paid once through `claimed`); [gold] applies gold perks (frozen by the caller). */
    fun event(c: CompanionRec, g: Gift, root: Long, day: String, gold: Int): RpgEvent {
        val what = when (g.kind) {
            GiftKind.GOLD -> "$gold gold"
            GiftKind.SHARDS -> "${g.shards} gear piece${if (g.shards == 1) "" else "s"}"
            GiftKind.KEEPSAKE -> g.keepsake ?: "a keepsake"
        }
        return RpgEvent(id(root), KIND, if (g.kind == GiftKind.GOLD) gold else 0, g.shards, null, "${c.name} came back with $what", day = day)
    }

    /** How many gifts the day record [rec] already paid (claimed `exp:` ids of its rolled logs, plus [given] this call). */
    fun paidOn(rec: SurpriseDay, claimed: Set<String>, given: Set<String>): Int =
        rec.seen.toSet().count { id(it) in claimed || id(it) in given }

    /** Every keepsake the hero owns: derived from the claimed `exp:` ids (nothing stored; a taken-back gift is gone). */
    fun keepsakes(st: RpgState): List<String> = st.claimed.asSequence().filter { isExp(it) }
        .mapNotNull { it.substringAfter(':').toLongOrNull() }.sorted()
        .mapNotNull { roll(st.seed, it)?.takeIf { g -> g.kind == GiftKind.KEEPSAKE }?.keepsake }.toList()

    /** How many expedition gifts were paid in all (claimed `exp:` ids). */
    fun trips(st: RpgState): Int = st.claimed.count { isExp(it) }

    /**
     * Derived friendships among the companions with the hero: two titles in the same moment, or of the same media type.
     * Cosmetic only (a line in the list); nothing is stored and no number reads it.
     */
    fun friends(c: CompanionRec, with: List<Pair<CompanionRec, Item>>): List<CompanionRec> {
        val mine = with.firstOrNull { it.first.id == c.id }?.second ?: return emptyList()
        return with.filter { (o, i) -> o.id != c.id && (i.moment == mine.moment || i.type == mine.type) && i.place != Place.ABANDONED }
            .map { it.first }.take(3)
    }
}

package com.hobbies.tracker.rpg

/**
 * P6-11 (D269 option A, save-free part): the endgame ranks, looks only. A rank is reached when the saved hero's level
 * (hobby XP only, so phone, online copy and web agree; never the private habit bar of D161) reaches 30, 40, 50, 65 or
 * 80. The thresholds sit on level starts and follow the highest level reached ([StableRewards.peakLevel]), so a rank
 * never flickers or disappears after a missed day (P6-11s report §5).
 *
 * Pure rules: nothing here pays, claims, saves or syncs anything, and no rank changes level, XP, gold, gear, cards or
 * home. The opt-in tap, its Undo, the monument and the saved ascension marks are the later save-chain part of P6-11.
 */
object AscensionRanks {
    /** D269 set R: the level each rank starts at (★1 … ★5). Later ranks may be added above, never between. */
    val LEVELS = listOf(30, 40, 50, 65, 80)

    /** The rank names (small pick, can be changed before the opt-in build: words only, nothing stored). */
    val NAMES = listOf("Awakened", "Tempered", "Ascendant", "Exalted", "Eternal")

    data class Rank(val n: Int, val level: Int, val name: String) {
        /** Lifetime XP at which this rank starts (the start of its level). */
        val xp: Int get() = Rpg.xpFor(level)
        val stars: String get() = "★".repeat(n)
    }

    val ALL: List<Rank> = LEVELS.mapIndexed { i, l -> Rank(i + 1, l, NAMES[i]) }

    /** What the Hero screen shows: the rank reached (null below level 30) and the next one (null after ★5). */
    data class View(val level: Int, val current: Rank?, val next: Rank?) {
        val reached: Int get() = current?.n ?: 0
    }

    /** The rank number (0 to 5) for a level. */
    fun rankOf(level: Int): Int = LEVELS.count { level >= it }

    /** [level] is the hero's hobby level, [peakLevel] the highest level the saved hero has reached. */
    fun view(level: Int, peakLevel: Int): View {
        val l = maxOf(level, peakLevel, 1)
        val n = rankOf(l)
        return View(l, ALL.getOrNull(n - 1), ALL.getOrNull(n))
    }

    fun view(h: Hero): View = view(h.level, h.state.stable.peakLevel)

    /** The short badge text, or null below the first rank. */
    fun badge(v: View): String? = v.current?.let { "${it.stars} ${it.name} · rank ${it.n} of ${ALL.size}" }

    /** A calm line about the next rank (a fact, never "almost" or a countdown), or null after the last. */
    fun nextLine(v: View): String? = v.next?.let { "Next rank, ${it.name}, starts at hobby level ${it.level}." }

    /** What TalkBack reads for the badge. */
    fun spoken(v: View): String =
        (v.current?.let { "Ascension rank ${it.n} of ${ALL.size}, ${it.name}" } ?: "No ascension rank yet") +
            (v.next?.let { ". Next rank at hobby level ${it.level}" } ?: ". Highest rank reached")
}

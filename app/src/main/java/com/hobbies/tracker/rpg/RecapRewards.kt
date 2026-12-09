package com.hobbies.tracker.rpg

/**
 * B17: which rewards of one reward round belong to a Boss defeated recap. Pure (unit-tested).
 *
 * A boss kill whose title has a recap waiting ([held]) is not celebrated on its own: its gold, gear and stickers (the kill
 * and the last loot drops of that title paid in the same round) become one [BigMoment] tagged with the title's id, which
 * the recap shows and then removes. A level-up in the same round is added to the last of those recaps instead of getting
 * its own full-screen moment. Nothing here pays anything: the round has already paid every event exactly once.
 */
object RecapRewards {
    class Settled(val show: List<BigMoment>, val keep: List<BigMoment>)

    /**
     * Closeout F03: the waiting big moments split for playing. Untagged ones are played; a tagged recap reward stays while
     * its recap waits ([held]) and is otherwise dropped quietly (its rewards are already in the hero): so a recap that
     * disappears never leaves a stranded reward, and a boss is never celebrated twice.
     */
    fun settle(pending: List<BigMoment>, held: Set<Long>): Settled {
        val (tagged, plain) = pending.partition { it.item != null }
        // A level-up folded into a dropped recap still gets its own small moment (the skill point is real).
        val levels = tagged.filter { it.item !in held }.flatMap { m -> m.lines.filter { it.startsWith("Level ") } }
            .map { BigMoment("level", it.substringBefore("!") + "!", "You reached ${it.substringBefore("!").lowercase()}. +1 skill point.") }
        return Settled(show = plain + levels, keep = tagged.filter { it.item in held })
    }

    /** Final closeout C03: whether [settle] would change anything (something to play, or a tagged reward whose recap is gone). */
    fun needsSettle(pending: List<BigMoment>, held: Set<Long>): Boolean = pending.any { it.item == null || it.item !in held }

    class Split(
        /** One tagged moment per recapped boss. */
        val tagged: List<BigMoment>,
        /** The event ids shown in a recap (no separate moment, banner or notification for them). */
        val recapped: Set<String>,
        /** True when the level-up went into a recap. */
        val levelFolded: Boolean,
    )

    fun itemOfKill(e: RpgEvent): Long? = if (e.kind == "kill") e.id.removePrefix("kill:").substringBefore(':').toLongOrNull() else null

    fun split(got: List<Pair<RpgEvent, Sticker?>>, kills: List<RpgEvent>, held: Set<Long>, levelUpTo: Int?, now: Long = System.currentTimeMillis(), refunds: Map<String, Int> = emptyMap()): Split {
        val recapped = mutableSetOf<String>()
        val tagged = mutableListOf<BigMoment>()
        for (k in kills) {
            val itemId = itemOfKill(k) ?: continue
            if (itemId !in held) continue
            val mine = got.filter { (e, _) -> e.id == k.id || e.id.startsWith("drop:$itemId:") }
            // P4-07 (D142, DEF-18): the gold given back for duplicate stickers among these rewards is part of what was earned.
            val gold = mine.sumOf { it.first.gold + (refunds[it.first.id] ?: 0) }
            val shards = mine.sumOf { it.first.shards }
            val lines = mutableListOf("+$gold gold")
            if (shards > 0) lines += "+$shards gear pieces"
            mine.mapNotNull { it.second }.forEach { lines += "${it.rarity.label} sticker: ${it.name}" }
            val tier = Rpg.tierNames.getOrElse(k.tier - 1) { Rpg.tierNames.first() }
            tagged += BigMoment("kill", "Boss defeated!", "$tier · +$gold gold", at = now, item = itemId, lines = lines)
            mine.forEach { recapped += it.first.id }
        }
        var folded = false
        if (tagged.isNotEmpty() && levelUpTo != null) {
            val last = tagged.removeAt(tagged.lastIndex)
            tagged += last.copy(lines = last.lines + "Level $levelUpTo! +1 skill point")
            folded = true
        }
        return Split(tagged, recapped, folded)
    }
}

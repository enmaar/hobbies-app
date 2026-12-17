package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.rpg.MediaShelf
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpgStore

/**
 * Media cards B (D570–D574), Hobbies Test only. KEY=value lines; made-up titles and cards only (never real media).
 * The app's own source stays empty (switched off, D571); these commands fill and clear it so the screens can be checked.
 * Commands, comma-separated, in order:
 *   fill   two made-up titles (40 % and 0 %, 15 and 5 cards; one spoiler ahead): TITLES, CARDS
 *   view   the shelves with the real hero's cards (none of these are owned): OWNED, READY, LOCKED, BACK, HIDDEN_NAMES (leaks)
 *   owned  the same with two made-up copies owned: OWNED, COPIES
 *   shop   the shop packs with something waiting: PACKS, WAITING
 *   clear  empties the source again: ON
 */
object MediaCardsHooks {
    private fun titles(): List<MediaShelf.Title> {
        val routes = listOf(MediaShelf.Route.EARNED, MediaShelf.Route.EARNED, MediaShelf.Route.SHOP, MediaShelf.Route.SHOP, MediaShelf.Route.RANDOM)
        val tiers = listOf(Rarity.COMMON, Rarity.RARE, Rarity.VERY_RARE, Rarity.EPIC, Rarity.LEGENDARY, Rarity.DEITY)
        val a = (0 until 15).map { i ->
            MediaShelf.Card("media.mcb-a:c$i", "Mcb Hero $i", tiers[(i / 3).coerceAtMost(5)], (i / 5) * 20 + if (i >= 10) 20 else 0, routes[i % 5], spoiler = i == 14)
        }
        val b = (0 until 5).map { i -> MediaShelf.Card("media.mcb-b:c$i", "Mcb Friend $i", Rarity.COMMON, 0, routes[i % 5]) }
        return listOf(MediaShelf.Title("mcb-a", "Mcb Saga", 40, a), MediaShelf.Title("mcb-b", "Mcb Tale", 0, b))
    }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "fill" -> { MediaShelf.sets = titles(); line("TITLES", MediaShelf.sets.size); line("CARDS", MediaShelf.sets.sumOf { it.cards.size }) }
            "view", "owned" -> {
                val real = app.rpgStore.state.value.stickers
                val owned = if (cmd == "owned") real + mapOf("media.mcb-a:c0" to 2, "media.mcb-b:c1" to 1) else real
                val slots = MediaShelf.sets.flatMap { MediaShelf.slots(it, owned) }
                if (cmd == "owned") { line("OWNED", slots.count { it.state == MediaShelf.State.OWNED }); line("COPIES", slots.sumOf { it.count }) }
                else {
                    line("OWNED", slots.count { it.state == MediaShelf.State.OWNED })
                    line("READY", slots.count { it.state == MediaShelf.State.READY })
                    line("LOCKED", slots.count { it.state == MediaShelf.State.LOCKED })
                    line("BACK", slots.count { it.back })
                    line("HIDDEN_NAMES", slots.count { !it.showName && MediaShelf.spoken(it).contains(it.card.name) })
                }
            }
            "shop" -> { val p = MediaShelf.shopPacks(owned = app.rpgStore.state.value.stickers); line("PACKS", p.size); line("WAITING", p.sumOf { it.waiting }) }
            "clear" -> { MediaShelf.sets = emptyList(); line("ON", MediaShelf.on) }
            else -> line("UNKNOWN", cmd)
        }
    }
}

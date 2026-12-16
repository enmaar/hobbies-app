package com.hobbies.tracker.museum

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.rpg.CardShelf
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Sticker
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.Wardrobe

/**
 * P6-08 (design §3.1 "Galleries", I07, AC 5): the museum's galleries as a pure read model: boss wins (true finish and
 * catch-up kept apart, I04), the hero's looks (transformations, I07), companions with their forms and the memorial, and
 * the owned cards. A picture is named by its library asset (READY pictures work offline); a missing one is reported as
 * "art pending" so the screen draws a placeholder, never an empty or broken tile. Nothing here writes.
 */
object Galleries {
    data class BossWin(val id: String, val item: Long, val title: String, val at: Long?, val catchUp: Boolean, val run: Int, val tier: Int)

    data class Look(val id: String, val name: String, val at: Long, val asset: String?, val version: Int, val ready: Boolean)

    data class Pet(val id: String, val item: Long, val name: String, val title: String, val form: Int, val forms: Int, val born: Long, val legacy: Boolean, val fallen: Boolean, val fellAt: Long?)

    /** [locked]: a spoiler card the Card Book hides (D234): no name, picture or alt text here either. */
    data class Card(val id: String, val name: String, val rarity: Rarity, val copies: Int, val asset: String?, val setLabel: String, val locked: Boolean = false)

    /** A home tier the hero owns; [at] = when it was bought (from the reward ledger), null = before records. */
    data class Home(val tier: Int, val at: Long?)

    data class All(val bosses: List<BossWin>, val looks: List<Look>, val pets: List<Pet>, val memorial: List<Pet>, val cards: List<Card>, val homes: List<Home> = emptyList()) {
        val pending: Int get() = looks.count { !it.ready }
    }

    fun build(items: List<Item>, hero: RpgState?): All {
        if (hero == null) return All(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        val byId = items.associateBy { it.id }
        // Rollout-made (legacy) fights have no real date: left out, like the journal (review B-F2 of P6-08p).
        val bosses = hero.stable.encounters.values.flatten().filter { it.state == Encounters.WON && !it.legacy }.map { e ->
            BossWin(e.id, e.item, byId[e.item]?.title ?: "A removed title", e.wonAt.takeIf { it > 0 }, e.cause == Encounters.CATCH_UP, e.run, e.tier)
        }.sortedWith(compareBy<BossWin> { if (it.at == null) 1 else 0 }.thenByDescending { it.at ?: 0L }.thenBy { it.id })
        val looks = hero.wardrobe.looks.map { l ->
            Look(l.id, lookName(l.trigger), l.at, l.asset, l.version, l.state == Wardrobe.READY && l.asset != null)
        }.sortedWith(compareBy<Look> { it.at }.thenBy { it.id })
        val pets = hero.stable.companions.values.filter { Companions.drawable(it) }.map { pet(it, byId[it.item]) }
            .sortedWith(compareByDescending<Pet> { it.form }.thenBy { it.name.lowercase() }.thenBy { it.id })
        val memorial = Companions.memorial(hero.stable, items).map { (c, i) -> pet(c, i) }
        val cards = hero.stickers.filterValues { it > 0 }.mapNotNull { (id, n) ->
            Stickers.byId[id]?.let { s -> card(s, n) } ?: hero.cards.cat[id]?.let { c ->
                val rarity = runCatching { Rarity.valueOf(c.rarity) }.getOrDefault(Rarity.COMMON)
                // The Card Book's spoiler wall (D234): a locked spoiler card shows only that a card is there.
                if (CardShelf.locked(hero.cards, id)) Card(id, HIDDEN, rarity, n, null, "Milestone", locked = true)
                else Card(id, c.name, rarity, n, null, "Milestone")
            }
        }.sortedWith(compareByDescending<Card> { it.rarity.ordinal }.thenBy { it.setLabel }.thenBy { it.name.lowercase() })
        return All(bosses, looks, pets, memorial, cards, homes(hero))
    }

    const val HIDDEN = "Hidden card"

    /**
     * The home upgrades the hero owns (tiers 1..[RpgState.home]). Dates come from the ledger's home purchases that still
     * stand (a purchase and its Undo net out); the newest standing purchases belong to the highest tiers, and tiers with
     * no standing purchase in the ledger (bought before it started, or folded away) say "before records", never a guess.
     */
    fun homes(hero: RpgState): List<Home> {
        val n = hero.home.coerceAtLeast(0)
        if (n == 0) return emptyList()
        val buys = ArrayList<Long>()
        hero.ledger.entries.sortedBy { it.seq }.forEach { e ->
            when {
                e.d.home > 0 -> repeat(e.d.home) { buys += e.at }
                e.d.home < 0 -> repeat(-e.d.home) { if (buys.isNotEmpty()) buys.removeAt(buys.size - 1) }
            }
        }
        val dated = buys.takeLast(n)
        val firstDated = n - dated.size + 1
        return (1..n).map { t -> Home(t, if (t >= firstDated) dated[t - firstDated] else null) }
    }

    private fun pet(c: CompanionRec, i: Item?): Pet {
        val falls = Companions.falls(c)
        return Pet(c.id, c.item, c.name, i?.title ?: "A removed title", c.form, c.forms, c.born, c.legacy, falls.isNotEmpty(), falls.lastOrNull()?.at)
    }

    private fun card(s: Sticker, n: Int) = Card(s.id, s.name, s.rarity, n, s.asset, s.set.short)

    /** A look's readable name from its trigger (`base`, `w<tier>` weapon, `a<band>` armour). */
    fun lookName(trigger: String): String = when {
        trigger == Wardrobe.BASE -> "Starting look"
        trigger.startsWith("w") -> "Weapon upgrade ${trigger.drop(1)}"
        trigger.startsWith("a") -> "Armour upgrade ${trigger.drop(1)}"
        else -> "Look"
    }
}

package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Moment
import kotlinx.serialization.Serializable

/** The five hero stats. Each hobby trains one of them. */
enum class Stat(val label: String, val short: String, val emoji: String) {
    STR("Strength", "STR", "💪"),
    DEX("Dexterity", "DEX", "🏹"),
    INT("Intelligence", "INT", "🧠"),
    WIS("Wisdom", "WIS", "🦉"),
    LUK("Luck", "LUK", "🍀");

    companion object {
        /** Manga → Wisdom, Steam Deck → Strength, audiobooks (and Kobo books) → Intelligence, episodes → Luck, big screen → Dexterity. */
        fun of(m: Moment): Stat = when (m) {
            Moment.QUICK -> WIS
            Moment.DECK -> STR
            Moment.CAR, Moment.KOBO -> INT
            Moment.BEDTIME -> LUK
            Moment.BIG_SCREEN -> DEX
        }
    }
}

/** Hero classes. Each gets +20% XP from one kind of hobby. */
enum class HeroClass(
    val label: String,
    val emoji: String,
    val bonusMoments: Set<Moment>,
    val bonusText: String,
    val color: Long,
    val weapons: List<String>,
) {
    KNIGHT("Knight", "🛡️", setOf(Moment.DECK), "+20% XP from Steam Deck games", 0xFFE5B94E,
        listOf("Wooden Sword", "Iron Sword", "Steel Longsword", "Knight's Blade", "Runed Broadsword", "Mythril Saber", "Dragonbone Sword", "Sunforged Greatsword", "Starsteel Claymore", "Blade of Dawn")),
    MAGE("Mage", "🔮", setOf(Moment.CAR, Moment.KOBO), "+20% XP from audiobooks and books", 0xFF8EA2FF,
        listOf("Twig Wand", "Oak Staff", "Crystal Rod", "Rune Staff", "Moonstone Scepter", "Arcane Staff", "Stormcaller", "Phoenix Rod", "Staff of Stars", "Cosmic Scepter")),
    THIEF("Thief", "🗡️", setOf(Moment.BIG_SCREEN), "+20% XP from big-screen games", 0xFF5EEAD4,
        listOf("Rusty Knife", "Iron Dagger", "Twin Daggers", "Shadow Kris", "Venom Fang", "Mythril Dirks", "Nightblade", "Phantom Edge", "Void Daggers", "Fang of Midnight")),
    PALADIN("Paladin", "⚜️", setOf(Moment.BEDTIME), "+20% XP from bedtime episodes", 0xFFFFE08A,
        listOf("Wooden Mace", "Iron Mace", "Blessed Hammer", "Silver Warhammer", "Holy Flail", "Mythril Maul", "Radiant Hammer", "Seraph Mace", "Hammer of Light", "Divine Judgment")),
    MONK("Monk", "🥋", setOf(Moment.QUICK), "+20% XP from manga", 0xFFFF7AB6,
        listOf("Cloth Wraps", "Leather Gloves", "Iron Knuckles", "Tiger Claws", "Jade Fists", "Mythril Gauntlets", "Dragon Fists", "Thunder Knuckles", "Godhand Wraps", "Fists of Heaven")),
}

object Gear {
    val armor = listOf("Peasant Rags", "Leather Vest", "Studded Leather", "Chainmail", "Iron Plate", "Steel Plate", "Knight's Plate", "Mythril Mail", "Dragonscale Armor", "Celestial Armor")
    val homes = listOf("Straw Hut", "Wooden Cabin", "Cozy Cottage", "Stone House", "Manor", "Fortified Keep", "Wizard Tower", "Grand Fort", "Castle", "Sky Castle")
    /** Gold to move up to the next home (index = the home you have now). */
    val homeCost = listOf(150, 300, 550, 900, 1400, 2100, 3000, 4200, 6000)
    /** Gear pieces (from loot drops) needed for each weapon tier. */
    val shardSteps = listOf(0, 3, 8, 15, 25, 40, 60, 85, 115, 150)
    const val PACK_COST = 120
    const val FREEZE_COST = 250
}

enum class Rarity(val label: String, val color: Long, val refund: Int) {
    COMMON("Common", 0xFFB8B3C6, 5),
    RARE("Rare", 0xFF6EE178, 15),
    VERY_RARE("Very rare", 0xFF50A0FF, 40),
    EPIC("Epic", 0xFFB57BFF, 100),
    /** Legendary is a rainbow; this magenta is used where one colour is needed. */
    LEGENDARY("Legendary", 0xFFFF5AA0, 250),
    DEITY("Deity", 0xFFFFC850, 500),
}

/** Skill tree perks. Each has up to [max] ranks; one skill point per rank. */
enum class Perk(val label: String, val emoji: String, val max: Int, val text: String) {
    SCHOLAR("Scholar", "📜", 3, "+5% XP from everything per rank"),
    FLAME("Flame Keeper", "🔥", 3, "+5% XP per rank while your streak is 3+ days"),
    TREASURE("Treasure Hunter", "💰", 3, "+15% gold per rank"),
    LUCKY("Lucky Star", "⭐", 3, "Better sticker odds per rank"),
    LOOT("Keen Eye", "🎯", 3, "+1 gear piece from every boss kill per rank"),
    IRON("Iron Will", "🛡️", 2, "Missed days hurt 30% less per rank"),
    FROST("Frost Ward", "❄️", 2, "+1 streak freeze per rank"),
}

/** A big moment to celebrate with an animation and a sound. */
@Serializable
data class BigMoment(
    val kind: String, val title: String, val text: String, val rarity: String? = null, val at: Long = System.currentTimeMillis(), val sticker: String? = null,
    /** B17: the finished title whose Boss defeated recap shows this boss reward (instead of a separate full-screen moment). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val item: Long? = null,
    /** B17: what that completion really earned, one line each ("+300 gold", "Rare sticker: …", "Level 12"). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val lines: List<String> = emptyList(),
)

/** What one surprise gave, kept for a few minutes so Undo can take it back. */
@Serializable
data class SurpriseGift(
    val at: Long, val gold: Int = 0, val shards: Int = 0, val freezes: Int = 0, val sticker: String? = null,
    /** B03a: the game day it counted for, and whether it was a guaranteed (pity) chest, so Undo can give both back. */
    val day: String? = null, val pity: Boolean = false,
    /**
     * P4-07 closeout (finding 1): gold and gear held back from this payment because an earlier Undo of the same surprise
     * fell short. An Undo of this payment owes them again (they stay off the next redo).
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val held: Int = 0,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val heldShards: Int = 0,
    /** P5-03a (C05): a first win's or combo's paying log, so Undo finds it without parsing the day-keyed id. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val log: Long? = null,
    /** P5-03a: the distinct moments a combo needs to stay earned (2 or 3; 0 = not a combo). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val need: Int = 0,
)

/** Everything about the hero that is chosen or earned once (the rest is worked out from your hobby history). */
@Serializable
data class RpgState(
    val heroClass: String? = null,
    val name: String = "Hero",
    val startedAt: Long = 0,
    val seed: Long = 0,
    val gold: Int = 0,
    val goldEarned: Int = 0,
    val shards: Int = 0,
    val home: Int = 0,
    val freezesBought: Int = 0,
    val packsOpened: Int = 0,
    val perks: Map<String, Int> = emptyMap(),
    val stickers: Map<String, Int> = emptyMap(),
    val claimed: Set<String> = emptySet(),
    val title: String? = null,
    val lastLevel: Int = 0,
    val pending: List<BigMoment> = emptyList(),
    val log: List<String> = emptyList(),
    /** Surprises (crits, chests, lucky finds) only count logs from this moment on. 0 = not started yet. */
    val surprisesFrom: Long = 0,
    /** Surprises given recently, so Undo can take them back: id -> what was given. */
    val recentSurprises: Map<String, SurpriseGift> = emptyMap(),
    /** Surprises found at night or while driving, shown together the next time the app is lively. */
    val stash: List<String> = emptyList(),
    /** B03a: reward inputs that must not change after the fact (freezes, XP per title, quests, tiers, surprises). */
    val stable: StableRewards = StableRewards(),
    /** P4-07 (D139, D141): the audit ledger (phone only; left out of the online hero row). Empty in every older file. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val ledger: RewardLedger = RewardLedger(),
    /** P5-03b (D184, D187–D189): the reward vault (how earned rewards are shown; phone only, left out of the online row). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val vault: RewardVault = RewardVault(),
    /**
     * P5-04a (D191–D195): the universal hero's identity (id, versions, shown pointer). Display only: pays and changes
     * nothing. Its text is online read-only (D194); picture bytes never are. Empty (not written) in every older hero.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val identity: HeroIdentity = HeroIdentity(),
    /**
     * P5-05a (D200–D203): the wardrobe (owned peaks, worn pointers, append-only evolution looks, the last home purchase for
     * Undo). Display only: the effective stats never read it. Online read-only (rule 6). Empty (not written) in every older hero.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val wardrobe: WardrobeState = WardrobeState(),
    /**
     * P5-11 (D225–D228, D330): the card book (rollout time, per-copy provenance, milestone entitlements, catalog of `crd_`
     * cards, favourites / revealed / spoiler fields for P5-12/13). Counts stay in [stickers]. Provenance and entitlements
     * are phone only; the shown parts are online read-only (rule 6). Empty (not written) in every older hero.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val cards: CardBook = CardBook(),
) {
    val cls: HeroClass? get() = heroClass?.let { runCatching { HeroClass.valueOf(it) }.getOrNull() }
    fun perk(p: Perk): Int = perks[p.name] ?: 0
}

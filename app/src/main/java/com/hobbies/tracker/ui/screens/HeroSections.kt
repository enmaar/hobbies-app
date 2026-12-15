package com.hobbies.tracker.ui.screens

/**
 * B15: the parts of the Hero screen. Before B15 they were a sideways-scrolling row of chips that was cut off at the
 * screen edge (and hid the sticker book off screen). Now they are tiles that wrap onto as many rows as needed, each
 * with its own count, so every part is visible at once at any width and text size.
 *
 * Pure rules only (no Compose), so they are unit tested (HeroSectionsTest).
 */
enum class HeroSection(val key: String, val label: String, val emoji: String) {
    OVERVIEW("overview", "Overview", "🧘"),
    BOSSES("bosses", "Bosses", "⚔️"),
    QUESTS("quests", "Quests", "📜"),
    STICKERS("stickers", "Sticker book", "🎴"),
    SKILLS("skills", "Skills", "🌳"),
    SHOP("shop", "Shop", "🛒"),
    /** P5-05a: owned / worn / next gear and home, the looks gallery and earned auras. */
    WARDROBE("wardrobe", "Wardrobe", "👘"),
    /** P5-08a: every companion (the full "+N" list), its form, history, name and signature move. */
    COMPANIONS("companions", "Companions", "🐾");

    companion object {
        fun of(key: String?): HeroSection? = entries.firstOrNull { it.key == key }
    }
}

/** The numbers shown on the tiles. */
data class HeroCounts(
    val bossesAlive: Int,
    val questsDone: Int,
    val questsTotal: Int,
    val stickersOwned: Int,
    val stickersTotal: Int,
    val skillPoints: Int,
    val gold: Int,
    /** P5-08a: companions with the hero (their titles in play). */
    val companions: Int = 0,
)

object HeroSections {
    /** Deep links: "hero" and "hero/<section>" (for example "hero/stickers"). */
    fun allowedRoute(route: String): Boolean =
        route == "hero" || (route.startsWith("hero/") && HeroSection.of(route.removePrefix("hero/")) != null)

    fun sectionOfRoute(route: String): HeroSection? = if (route.startsWith("hero/")) HeroSection.of(route.removePrefix("hero/")) else null

    /** The small line under a tile's name. Null when there is nothing to count. */
    fun badge(s: HeroSection, c: HeroCounts): String? = when (s) {
        HeroSection.OVERVIEW -> "Stats & titles"
        HeroSection.BOSSES -> if (c.bossesAlive == 0) "None right now" else "${c.bossesAlive} to fight"
        HeroSection.QUESTS -> "${c.questsDone}/${c.questsTotal} today"
        HeroSection.STICKERS -> "${c.stickersOwned} of ${c.stickersTotal}"
        HeroSection.SKILLS -> when (c.skillPoints) { 0 -> "No points yet"; 1 -> "1 point to spend"; else -> "${c.skillPoints} points to spend" }
        HeroSection.SHOP -> "🪙 ${c.gold}"
        HeroSection.WARDROBE -> "Looks & gear"
        HeroSection.COMPANIONS -> when (c.companions) { 0 -> "None yet"; 1 -> "1 with you"; else -> "${c.companions} with you" }
    }

    /** True when a tile wants attention (unspent skill points). Shown with a dot and in words, never by colour only. */
    fun highlight(s: HeroSection, c: HeroCounts): Boolean = s == HeroSection.SKILLS && c.skillPoints > 0

    /** What TalkBack reads for a tile. */
    fun spoken(s: HeroSection, c: HeroCounts, selected: Boolean): String =
        listOfNotNull(s.label, badge(s, c), if (selected) "showing" else null).joinToString(", ")

    /**
     * How many tiles per row. The width is the space for the tiles in dp; with bigger system text a tile needs more
     * room, so the width is divided by the text scale first. Never more than 3, never fewer than 1.
     */
    fun columns(widthDp: Float, fontScale: Float): Int {
        val room = widthDp / fontScale.coerceAtLeast(1f)
        return when {
            room >= 300f -> 3
            room >= 200f -> 2
            else -> 1
        }
    }
}

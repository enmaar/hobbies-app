package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.MotionPref
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpg.VaultEntry

/**
 * Fresh-eyes idea 7 (D990-D993, owner 2026-12-24 "Yes, build it"): the "done" card that ends a timed session. One card
 * with what you did, what it earned and your next step, in place of the "Saved 45 min" toast.
 *
 * Pure and unit-tested. Presentation only: every reward was paid when the session was saved (C05, rule 5). The card
 * reads the hero before and after that save and the vault lines made by it; it writes nothing, marks nothing shown,
 * and closing it (or never seeing it) changes no reward. Big moments (a level-up, a rare sticker) still play from the
 * vault after the card closes, exactly as before (D254); they only wait while the card is on screen (D992).
 */
object DoneCardRules {
    /**
     * D991: how the card shows.
     *  - [FULL]: the whole show (opener, hero moment, burst, the found card flying into its row, counting XP).
     *  - [CALM]: night (quiet hours 21:00-04:00, or a Bedtime title): slower, a lantern glow, no burst or flying card.
     *    The night wording and the single "Good night" button follow the night itself ([DoneSession.night]), also when
     *    the card is [STILL].
     *  - [STILL]: Motion Reduced/Off or Android's "Remove animations": the finished card at once, nothing moves.
     *  - [NONE]: while driving nothing pops up; the old short toast is shown (the card never appears in the car).
     */
    enum class Mode { FULL, CALM, STILL, NONE }

    fun mode(driving: Boolean, night: Boolean, systemOff: Boolean, pref: MotionPref): Mode = when {
        driving -> Mode.NONE
        systemOff || pref != MotionPref.FULL -> Mode.STILL
        night -> Mode.CALM
        else -> Mode.FULL
    }

    /** The hero's numbers before or after the save (public XP only; private habits stay on their own pages). */
    data class Nums(val level: Int, val xp: Int, val xpThisLevel: Int, val xpForNext: Int, val gold: Int, val streak: Int)

    /** One line of the card: [kind] = xp | level | gold | found | streak | more. */
    data class Line(val kind: String, val title: String, val sub: String, val rare: Boolean = false)

    /**
     * D990: the hero moment the card plays. Today the code draws it on the hero's still picture (burst, glow, lantern);
     * the Blender build later plays the hero's own matching action by the same name (hero0/hero1 `chest`, `victory`,
     * `prize`, `lantern`), with no change to these rules.
     */
    enum class Action { CHEST, VICTORY, PRIZE, LANTERN }

    /** The vault classes that are a find worth naming on the card (a level-up has its own line; a freeze is a fix notice). */
    private val FINDS = setOf("surprise", "sticker", "first-win", "combo", "kill", "home")

    /** The vault lines this save made: earned at or after [since], not taken back by Undo, finds only. */
    fun finds(entries: List<VaultEntry>, since: Long): List<VaultEntry> =
        entries.filter { it.at >= since && it.state != Vault.REVOKED && it.cls in FINDS }.sortedBy { it.at }

    /** At most this many find lines; the rest fold into one "+ N more" line. */
    const val MAX_FINDS = 2

    fun isRare(e: VaultEntry): Boolean = e.rarity == Rarity.LEGENDARY.name || e.rarity == Rarity.DEITY.name ||
        e.rarity == Rarity.EPIC.name || e.cls == "kill"

    /**
     * The card's reward lines, in a fixed order: XP (with the level), gold, the finds, the streak. A line appears only for
     * something real: no XP line without XP, no gold line for 0 or for gold spent meanwhile. No hero (never made) = no lines.
     */
    fun lines(before: Nums?, after: Nums?, finds0: List<VaultEntry>, night: Boolean = false): List<Line> {
        if (after == null) return emptyList()
        val out = mutableListOf<Line>()
        val xp = (after.xp - (before?.xp ?: after.xp)).coerceAtLeast(0)
        val up = before != null && after.level > before.level
        if (up) out += Line("level", "Level ${after.level}!", "+$xp XP · ${after.xpThisLevel} / ${after.xpForNext} to the next", rare = true)
        else if (xp > 0) out += Line("xp", "+$xp XP", "Level ${after.level} · ${after.xpThisLevel} / ${after.xpForNext}")
        // A surprise kept for the morning (D187/D188) is never named, whatever the clock says now (the vault decided at
        // the save): one line says it waits. [night] only changes the wording elsewhere.
        val waiting = finds0.count { it.state == Vault.WAITING }
        val finds = finds0.filter { it.state != Vault.WAITING }
        val gold = after.gold - (before?.gold ?: after.gold)
        if (gold > 0) out += Line("gold", "+$gold gold", "${after.gold} in your purse")
        finds.take(MAX_FINDS).forEach { out += Line("found", it.title.ifBlank { "A surprise" }, it.text.ifBlank { findWord(it.cls) }, rare = isRare(it)) }
        if (finds.size > MAX_FINDS) out += Line("more", "+ ${finds.size - MAX_FINDS} more", "In your vault on the Hero tab")
        if (waiting > 0) out += Line("waiting", if (waiting == 1) "1 surprise waits" else "$waiting surprises wait", "Opens tomorrow morning")
        if (after.streak > 0) out += Line("streak", if (after.streak == 1) "Day 1 of a new streak" else "Day ${after.streak} kept", "Come back tomorrow to keep it")
        return out
    }

    private fun findWord(cls: String): String = when (cls) {
        "sticker" -> "A new card"
        "kill" -> "Boss defeated"
        "home" -> "A new home"
        "first-win" -> "First win of the day"
        "combo" -> "Combo"
        else -> "A surprise"
    }

    /** Which hero moment fits: a lantern at night, a victory for a level or a boss, a chest for a find, else a prize. */
    fun action(night: Boolean, lines: List<Line>): Action = when {
        night -> Action.LANTERN
        lines.any { it.kind == "level" } || lines.any { it.kind == "found" && it.rare } -> Action.VICTORY
        lines.any { it.kind == "found" } -> Action.CHEST
        else -> Action.PRIZE
    }

    /** How long the show lasts before the card rests (ms); STILL starts at rest. Skip/tap always jumps to rest. */
    fun showMs(mode: Mode): Int = when (mode) { Mode.FULL -> 3_400; Mode.CALM -> 2_600; else -> 0 }

    /** Short session length: "45 min", "1 h 05". */
    fun minutes(m: Int): String = if (m < 60) "$m min" else "${m / 60} h %02d".format(m % 60)

    /** D991: the big header per skin and mode (S0-A voice: Arena a round, Archipelago a voyage, Orbit an orbit). */
    fun header(skinIndex: Int, night: Boolean): Pair<String, String> = if (night) when (skinIndex) {
        1 -> "Lanterns lit" to "SAVED · SLEEP WELL"
        2 -> "Orbit at rest" to "SAVED · SLEEP WELL"
        else -> "Good night" to "SAVED · SLEEP WELL"
    } else when (skinIndex) {
        1 -> "Logbook sealed" to "A GOOD VOYAGE"
        2 -> "Orbit complete" to "SESSION LOGGED"
        else -> "Round clear" to "SESSION COMPLETE"
    }

    /** Eased progress of one beat that runs from [start] for [len] (both in 0..1 of the show). */
    fun beat(p: Float, start: Float, len: Float): Float {
        val x = ((p - start) / len).coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x) * (1f - x)
    }
}

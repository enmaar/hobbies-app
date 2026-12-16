package com.hobbies.tracker.rpg

import com.hobbies.tracker.ui.fx.CelebrationStyle

/**
 * P6-03 (D252 "full, waits outside quiet hours"; D254 show once; design `master-kit/reports/P6-02_P6-03_design.md` §3.3),
 * pure and unit-tested: how a reward is presented. Presentation only: the reward was paid when it was earned (C05), so
 * nothing here pays, re-rolls or takes anything, and viewing (or skipping, or never viewing) never changes a reward.
 *
 *  - **Full feel (D252 B):** a big moment first builds up (anticipation: light gathering, the card stirring), then
 *    reveals; Skip is always on screen and goes straight to the reveal. A boss or encounter win builds up as a short
 *    local win scene (embers and a strike) and the story chapter, once P6-02b exists, is offered there.
 *  - **Waits (D187/D188 + D252):** in the car and in quiet hours (21:00–04:00, which covers bedtime) nothing presents:
 *    big moments and step-up reveals wait in the vault and show the next lively time. The vault list itself can be
 *    read and "Reveal all" used any time (D187).
 *  - **Calm (B12):** Android's "Remove animations" or Motion Reduced/Off: no build-up, no burst, no sound or buzz; a
 *    still card and a still step-up reveal.
 */
object Celebration {
    /** What a presentation does right now. */
    enum class Show { FULL, STILL, WAIT }

    /** The app's celebration rule ([com.hobbies.tracker.ui.fx.Motion.celebration]) as a presentation. */
    fun show(style: CelebrationStyle): Show = when (style) {
        CelebrationStyle.WAIT -> Show.WAIT
        CelebrationStyle.QUIET -> Show.STILL
        CelebrationStyle.FULL -> Show.FULL
    }

    /** Build-up lengths (ms): a short one for an ordinary big moment, longer for a win scene and the rarest finds. */
    const val BUILD_MS = 1_400
    const val BUILD_WIN_MS = 2_000
    const val BUILD_RARE_MS = 2_400

    /** How the build-up looks: gathering light, or a short local win scene (embers, a strike). */
    enum class Build { NONE, GATHER, WIN }

    /** The build-up of a big moment [m] when it plays in full; NONE for a fix notice (a returned freeze) or a still show. */
    fun build(m: BigMoment, show: Show): Build = when {
        show != Show.FULL -> Build.NONE
        m.kind == "freeze" -> Build.NONE
        m.kind == "kill" -> Build.WIN
        else -> Build.GATHER
    }

    /** How long the build-up of [m] lasts (0 = none). */
    fun buildMs(m: BigMoment, show: Show): Int = when (build(m, show)) {
        Build.NONE -> 0
        Build.WIN -> BUILD_WIN_MS
        Build.GATHER -> if (m.rarity == Rarity.LEGENDARY.name || m.rarity == Rarity.DEITY.name) BUILD_RARE_MS else BUILD_MS
    }

    /** The build-up before a step-up reveal of a vault line (only when it opens below Full and plays in full). */
    fun revealBuildMs(startLevel: Int, show: Show): Int = if (show == Show.FULL && startLevel < Vault.FULL) BUILD_MS else 0

    /**
     * Whether the step-up reveal of [e] may open now: never while waiting (car, quiet hours) and never for a waiting or
     * revoked line ([RevealSteps.start]). A revealed line opens again at Full (replay); that changes nothing.
     */
    fun opens(e: VaultEntry, show: Show): Boolean = show != Show.WAIT && RevealSteps.start(e) != null

    /** Why a reveal did not open, for the toast (the reward is already yours either way). */
    fun notNow(e: VaultEntry, driving: Boolean): String = when {
        e.state == Vault.REVOKED -> "Undo took this reward back."
        e.state == Vault.WAITING || driving -> if (driving) "It opens when you're not driving. It's already yours." else "It opens the next lively time. It's already yours."
        else -> "It opens in the morning (quiet hours). It's already yours."
    }

    /**
     * A big moment taken from the queue still plays only while its vault line is unseen: one already revealed from the
     * vault card (or by another path) is not played twice. Moments without a line (the old pending list) always play.
     */
    fun stillToPlay(lineId: String?, v: RewardVault): Boolean =
        lineId == null || v.entries.firstOrNull { it.id == lineId }?.let { Vault.unseen(it) } == true
}

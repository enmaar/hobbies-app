package com.hobbies.tracker.ui.fx

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry

/**
 * B16: how screens change. Every routine change is short (at most 300 ms) and never holds up what you tapped: the
 * new screen works at once, the fade is only on top.
 * - FULL: a title opens from its card (a quick fade + slight grow, 280 ms); tabs cross-fade (200 ms).
 * - CALM (night, driving, Motion Reduced): a plain 150 ms fade, nothing grows or slides.
 * - OFF (Motion Off or Android's "Remove animations"): no animation at all.
 * Pure rules are in [NavMotion] (unit tested in MotionTest).
 */
object NavMotion {
    /** The five tab screens; every other screen (a title, Add, a Settings page, Hall of fame, …) is a detail screen. */
    val tabRoutes = setOf("home", "hero", "library", "stats", "settings")

    fun isDetail(route: String?): Boolean = route != null && route.substringBefore("?") !in tabRoutes

    /** Milliseconds for a screen change. Never above [MAX_MS]. */
    fun durationMs(level: MotionLevel, detail: Boolean): Int = when (level) {
        MotionLevel.FULL -> if (detail) 280 else 200
        MotionLevel.CALM -> 150
        MotionLevel.OFF -> 0
    }

    /** True when the change may grow/shrink (only FULL, and only for detail screens). */
    fun grows(level: MotionLevel, detail: Boolean): Boolean = level == MotionLevel.FULL && detail

    const val MAX_MS = 300
    const val GROW_FROM = 0.94f

    /**
     * Phase 8 B2a (AD closeout item 3): a "fade through", never a cross-fade. The old screen is gone within the first
     * [outMs] and the new one fades in after it, so two screens' rows never show on top of each other (seen returning
     * from Library to Home). Same total time as before.
     */
    fun outMs(ms: Int): Int = ms * 2 / 5
    fun inDelayMs(ms: Int): Int = outMs(ms)

    fun enter(level: MotionLevel, s: AnimatedContentTransitionScope<NavBackStackEntry>): EnterTransition {
        val detail = isDetail(s.targetState.destination.route)
        val ms = durationMs(level, detail)
        if (ms == 0) return EnterTransition.None
        val fade = fadeIn(tween(ms - inDelayMs(ms), delayMillis = inDelayMs(ms), easing = FastOutSlowInEasing))
        // D850: no automatic zoom anywhere in the Mythic skins (a fade only).
        return if (grows(level, detail) && !com.hobbies.tracker.ui.screens.Mythic.on) fade + scaleIn(tween(ms, easing = FastOutSlowInEasing), initialScale = GROW_FROM) else fade
    }

    fun exit(level: MotionLevel, s: AnimatedContentTransitionScope<NavBackStackEntry>): ExitTransition {
        val ms = durationMs(level, isDetail(s.targetState.destination.route))
        return if (ms == 0) ExitTransition.None else fadeOut(tween(outMs(ms)))
    }

    fun popEnter(level: MotionLevel, s: AnimatedContentTransitionScope<NavBackStackEntry>): EnterTransition {
        val ms = durationMs(level, isDetail(s.initialState.destination.route))
        return if (ms == 0) EnterTransition.None else fadeIn(tween(ms - inDelayMs(ms), delayMillis = inDelayMs(ms)))
    }

    /** Going back from a title: it shrinks a little back towards the list (also follows Android's predictive back swipe). */
    fun popExit(level: MotionLevel, s: AnimatedContentTransitionScope<NavBackStackEntry>): ExitTransition {
        val detail = isDetail(s.initialState.destination.route)
        val ms = durationMs(level, detail)
        if (ms == 0) return ExitTransition.None
        val fade = fadeOut(tween(outMs(ms), easing = FastOutSlowInEasing))
        // D850: no automatic zoom anywhere in the Mythic skins (a fade only).
        return if (grows(level, detail) && !com.hobbies.tracker.ui.screens.Mythic.on) fade + scaleOut(tween(ms, easing = FastOutSlowInEasing), targetScale = GROW_FROM) else fade
    }
}

/**
 * B16: a guard against a double tap opening the same title twice (two copies of its page on top of each other).
 * Opening a different title, or the same one later, works as always.
 */
object NavGuard {
    fun shouldOpenItem(currentRoute: String?, currentItemId: Long?, id: Long): Boolean =
        !(currentRoute?.substringBefore("?") == "item/{id}" && currentItemId == id)
}

/**
 * B16: list rows slide softly to their new place and fade in or out when the list changes (a title moved up, a moment
 * hidden). FULL only; CALM and OFF change in place.
 */
@Composable
fun LazyItemScope.motionItem(): Modifier =
    if (LocalMotion.current == MotionLevel.FULL) Modifier.animateItem(
        fadeInSpec = tween(220),
        placementSpec = spring<IntOffset>(stiffness = 600f, dampingRatio = 0.9f),
        fadeOutSpec = tween(180),
    ) else Modifier

/**
 * B16: the Hero card's own moments. Only with FULL motion (never at night, in the car, with Motion Reduced/Off or
 * Android's "Remove animations"), and only for a change seen while the app runs: the first look after opening the
 * app shows the hero as it is, so nothing replays after a restart.
 */
object HeroMotion {
    /** A new, better weapon: it flies into the raised fist. */
    fun weaponFlies(before: Int?, now: Int, level: MotionLevel): Boolean = level == MotionLevel.FULL && before != null && now > before

    /** A level-up: a soft golden glow over the picture. */
    fun levelGlow(before: Int?, now: Int, level: MotionLevel): Boolean = level == MotionLevel.FULL && before != null && now > before

    /** The hero picture's crossfade when gear or home changes: 700 ms (FULL), 300 ms (CALM), instant (OFF). */
    fun artFadeMs(level: MotionLevel): Int = when (level) { MotionLevel.FULL -> 700; MotionLevel.CALM -> 300; MotionLevel.OFF -> 0 }

    /** Progress bars filling up: 700 ms (FULL), 300 ms (CALM), instant (OFF). */
    fun barFillMs(level: MotionLevel): Int = when (level) { MotionLevel.FULL -> 700; MotionLevel.CALM -> 300; MotionLevel.OFF -> 0 }

    const val WEAPON_FLY_MS = 750
    const val LEVEL_GLOW_MS = 1400
}

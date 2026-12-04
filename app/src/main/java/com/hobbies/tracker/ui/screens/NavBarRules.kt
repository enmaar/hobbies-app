package com.hobbies.tracker.ui.screens

/**
 * B15: the bottom tab bar with big system text (pure rules, unit tested in HeroSectionsTest).
 * Labels stay on one line: they grow with the text size up to 1.3x and then stop (B11), so "Settings" never breaks
 * or gets cut off. To keep the bar easy to read with very big text, the icons grow instead, from 24 dp up to 28 dp.
 */
object NavBarRules {
    const val LABEL_SP = 12f
    const val LABEL_MAX_SCALE = 1.3f

    /** The sp value to give the label so that, after Android's own text scaling, it is at most 1.3x the normal size. */
    fun labelSp(fontScale: Float): Float {
        val f = fontScale.coerceAtLeast(0.5f)
        return LABEL_SP * minOf(f, LABEL_MAX_SCALE) / f
    }

    /** What the label really measures on screen, in sp at scale 1 (for tests and the report). */
    fun shownLabelSp(fontScale: Float): Float = labelSp(fontScale) * fontScale.coerceAtLeast(0.5f)

    fun iconDp(fontScale: Float): Int = when {
        fontScale >= 1.6f -> 28
        fontScale >= 1.3f -> 26
        else -> 24
    }
}

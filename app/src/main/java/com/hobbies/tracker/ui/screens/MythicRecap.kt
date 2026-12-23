package com.hobbies.tracker.ui.screens

import androidx.compose.runtime.Composable

/**
 * Restyle (D908): in a new skin the weekly, monthly and yearly recaps are one Recap page with a Week | Month | Year
 * switch. Each part keeps its own route ("week", "recap", "year"), so links, shortcuts and test hooks stay the same; the
 * switch replaces the part on the screen (Back leaves the Recap page at once).
 */
object RecapTabs {
    const val WEEK = 0
    const val MONTH = 1
    const val YEAR = 2
    val LABELS = listOf("Week", "Month", "Year")
    val ROUTES = listOf("week", "recap", "year")

    /** The route of part [i] (unknown parts: the week). */
    fun route(i: Int): String = ROUTES.getOrElse(i) { ROUTES[WEEK] }
}

/** The Week | Month | Year switch at the top of the Recap page (inside a [MythicPage]). */
@Composable
fun RecapTabs(selected: Int, onSwitch: (String) -> Unit) =
    MythicTabs(RecapTabs.LABELS, selected, { if (it != selected) onSwitch(RecapTabs.route(it)) })

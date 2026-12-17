package com.hobbies.tracker.ui.screens

/**
 * B11: which Settings page routes ("settings/<key>") exist. Plain Kotlin, so unit tests can check it.
 * "design" (the Design system page, D52) is a Hobbies Test-only review tool: in the real app the route is refused,
 * whether it comes from the menu, a deep link (open_route) or the back stack.
 */
object SettingsRoutes {
    // One entry per line, so parallel batches that each add a page don't collide on one long line.
    val keys = listOf(
        "profile",
        "appearance",
        "home",
        "goals",
        "car",
        "bedtime",
        "scroll",
        "notifications",
        "apps",
        "widgets",
        "backup",
        "about",
        "design",
        "artlab",
        "pictures",
        "genqueue",
        "workshop",
        "privatebox",
        "habits",
        "cinema",
        "storyengine",
        "characters",
        "paidpreview",
        "rituals",
        "village",
        "regions",
        "sanctuary",
        "story",
        "cardpacks",
        "importproof",
    )
    private val testOnly = setOf(
        "design",
        "artlab",
        "pictures",
        "genqueue",
        "privatebox",
        "cinema",
        "storyengine",
        "characters",
        "paidpreview",
        "village",
        "regions",
        "sanctuary",
        "importproof",
    )

    /**
     * The top-level open_route targets (shortcuts, notifications, test scripts). P7-01 review F1: a new top-level screen
     * must be listed here, or a deep link to it is silently ignored.
     */
    fun topRouteAllowed(route: String, isTest: Boolean): Boolean =
        route in setOf("week", "library", "releases", "habits", "year", "discover", "stats") // P7-09e: Stats (a tab) for the large-text device check

    /**
     * P4-13b (D160): the AI Workshop exists only where the generation queue does ([workshopOn] =
     * `Generation.enabled`, Hobbies Test today); the gateway card switches it on for the real app, never a side effect.
     */
    fun pageKey(key: String?, isTest: Boolean, workshopOn: Boolean): String? =
        key?.takeIf { (it in keys || it in labOnly) && (isTest || (it !in testOnly && it !in labOnly)) && (workshopOn || it != "workshop") }

    /** P7-07 proof: the widget lab, Hobbies Test only (kept apart from the long lists above, which every proof extends). */
    private val labOnly = setOf("widgetlab")

    /** True for "settings" and every allowed "settings/<key>" route; used for open_route deep links. */
    fun allowedRoute(route: String, isTest: Boolean, workshopOn: Boolean): Boolean =
        route == "settings" || (route.startsWith("settings/") && pageKey(route.removePrefix("settings/"), isTest, workshopOn) != null)
}

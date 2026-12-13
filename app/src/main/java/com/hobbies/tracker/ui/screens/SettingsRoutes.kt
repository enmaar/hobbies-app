package com.hobbies.tracker.ui.screens

/**
 * B11: which Settings page routes ("settings/<key>") exist. Plain Kotlin, so unit tests can check it.
 * "design" (the Design system page, D52) is a Hobbies Test-only review tool: in the real app the route is refused,
 * whether it comes from the menu, a deep link (open_route) or the back stack.
 */
object SettingsRoutes {
    val keys = listOf("profile", "appearance", "home", "goals", "car", "bedtime", "scroll", "notifications", "apps", "widgets", "backup", "about", "design", "artlab", "pictures", "genqueue", "privatebox")
    private val testOnly = setOf("design", "artlab", "pictures", "genqueue", "privatebox")

    fun pageKey(key: String?, isTest: Boolean): String? =
        key?.takeIf { it in keys && (isTest || it !in testOnly) }

    /** True for "settings" and every allowed "settings/<key>" route; used for open_route deep links. */
    fun allowedRoute(route: String, isTest: Boolean): Boolean =
        route == "settings" || (route.startsWith("settings/") && pageKey(route.removePrefix("settings/"), isTest) != null)
}

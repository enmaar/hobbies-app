package com.hobbies.tracker.system

import android.content.Intent

/**
 * P7-03 (D275 = A, design `master-kit/reports/P7-03_design.md` §3): what "Open in Mihon" sends. Mihon has no supported
 * way for another app to add a manga or start a download (research `reports/P7-03_research.md`), so Hobbies only opens
 * the exact title, or a pasted source page link, and the owner taps Add / Download in Mihon. Pure: no network, nothing
 * stored, nothing logged (a link is never kept after the sheet closes).
 */
object MihonTarget {
    const val MAX_LINK = 2048
    /** Mihon's own action: a global search for the text; it never resolves links. */
    const val MIHON_SEARCH = "eu.kanade.tachiyomi.SEARCH"

    sealed class Target {
        /** A source page link, sent as Android's ACTION_SEARCH so an installed extension can resolve it. */
        data class Link(val url: String) : Target()
        /** The exact title, as Mihon's global search. */
        data class Title(val title: String) : Target()
    }

    /**
     * A pasted link is used only if it is one http(s) URL, one line, at most [MAX_LINK] characters, without user info;
     * its fragment is dropped. Anything else (empty, other schemes such as `javascript:` or `intent:`, several lines,
     * spaces) falls back to the title.
     */
    fun of(paste: String?, title: String): Target {
        val p = paste?.trim().orEmpty()
        // Printable ASCII only (review B): no spaces, line breaks, zero-width or bidi characters.
        if (p.isEmpty() || p.length > MAX_LINK || !p.all { it.code in 0x21..0x7E }) return Target.Title(title)
        val uri = runCatching { java.net.URI(p) }.getOrNull() ?: return Target.Title(title)
        val scheme = uri.scheme?.lowercase()
        if ((scheme != "http" && scheme != "https") || uri.rawAuthority.isNullOrBlank() || uri.rawUserInfo != null || uri.host.isNullOrBlank()) return Target.Title(title)
        val noFragment = p.substringBefore('#')
        return Target.Link(noFragment)
    }

    /** What the Detail dialog does when Open is tapped. */
    enum class Route { MISSING, HELPER, OPEN }

    /**
     * Mihon missing → the install card. An empty link field on a title you already read in Mihon (current pick, Up next
     * or on hold) → today's library helper (`AppLinks.openMihon`); everything else → [AppLinks.openInMihon].
     */
    fun route(paste: String?, owned: Boolean, installed: Boolean): Route = when {
        !installed -> Route.MISSING
        paste.isNullOrBlank() && owned -> Route.HELPER
        else -> Route.OPEN
    }

    /** The Intent for [t] aimed at Mihon (or a fork with the same filters) in [pkg]. */
    fun intent(t: Target, pkg: String): Intent = when (t) {
        is Target.Link -> Intent(Intent.ACTION_SEARCH).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("query", t.url)
        is Target.Title -> Intent(MIHON_SEARCH).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("query", t.title)
    }
}

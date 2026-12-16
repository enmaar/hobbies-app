package com.hobbies.tracker.backup

import android.content.Intent
import com.hobbies.tracker.system.AppLinks
import com.hobbies.tracker.system.MihonOpener
import com.hobbies.tracker.system.MihonTarget

/**
 * P7-03 "Open in Mihon", Hobbies Test only. KEY=value lines. Mihon isn't on the emulator, so the hook aims the real
 * intents at this app's own package and swaps in a recording starter (nothing is actually started, stored or sent).
 *   test_p703 target:<paste>                         : KIND (LINK|TITLE), QUERY
 *   test_p703 open:ok|failfirst|failall|missing[:<paste>] : RESULT, TRIED (actions), QUERY (first), PKG (first), NEWTASK, PENDING
 *   test_p703 pendopen:<mode>[:<paste>]               : the same, after a helper request in the same step (PENDING_BEFORE)
 *   test_p703 pending                                 : a fake library-helper request (to prove open cancels it)
 */
object P703Hooks {
    private const val TITLE = "Test manga title"

    suspend fun step(app: android.content.Context, arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        when {
            arg.startsWith("target:") -> {
                val t = MihonTarget.of(arg.removePrefix("target:"), TITLE)
                line("KIND", if (t is MihonTarget.Target.Link) "LINK" else "TITLE")
                line("QUERY", if (t is MihonTarget.Target.Link) t.url else (t as MihonTarget.Target.Title).title)
            }
            arg == "pending" -> { MihonOpener.request(app.packageName, TITLE); line("PENDING", MihonOpener.isPending()) }
            arg.startsWith("open:") || arg.startsWith("pendopen:") -> {
                // pendopen: a library-helper request is made in the same step, so PENDING=false proves the cancel (review A/B).
                if (arg.startsWith("pendopen:")) { MihonOpener.request(app.packageName, TITLE); line("PENDING_BEFORE", MihonOpener.isPending()) }
                val parts = arg.substringAfter(':').split(':', limit = 2)
                val mode = parts[0]
                val target = MihonTarget.of(parts.getOrNull(1), TITLE)
                var n = 0
                val r = AppLinks.openInMihon(app, app.packageName, target, TITLE, installed = mode != "missing") { _ ->
                    n++
                    when (mode) { "ok" -> true; "failfirst" -> n > 1; else -> false }
                }
                val first: Intent? = r.tried.firstOrNull()
                line("RESULT", r.result)
                line("TRIED", r.tried.joinToString("|") { it.action ?: "none" })
                line("QUERY", first?.getStringExtra("query") ?: "")
                line("PKG", if (first == null) "" else if (first.`package` == app.packageName || first.component?.packageName == app.packageName) "target" else "other")
                line("NEWTASK", r.tried.all { it.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0 })
                line("PENDING", MihonOpener.isPending())
            }
        }
    }
}

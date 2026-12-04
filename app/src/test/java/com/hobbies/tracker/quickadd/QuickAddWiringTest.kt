package com.hobbies.tracker.quickadd

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** B19: how Quick add is wired into the app (share, the "+" shortcut, safety of the look-ups). Reads the source. */
class QuickAddWiringTest {
    private fun src(path: String): String =
        listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }.readText()

    @Test fun shareAndShortcutOpenQuickAdd() {
        val manifest = src("AndroidManifest.xml")
        assertTrue(manifest.contains("android.intent.action.SEND\"") && manifest.contains("android.intent.action.SEND_MULTIPLE"))
        val main = src("java/com/hobbies/tracker/MainActivity.kt")
        assertTrue(main.contains("ACTION_QUICK_ADD") && main.contains("composable(\"quick?t={t}\""))
        // A shared list of plain lines (no links) keeps the old "Paste a list" screen.
        assertTrue(main.contains("if (!hasLink && lines > 1) pendingShare = text"))
        val shortcuts = src("java/com/hobbies/tracker/system/QuickActions.kt")
        assertTrue("Quick add is the first launcher shortcut", shortcuts.contains("val list = listOf(\n            quickAdd(c),"))
        assertTrue("never more shortcuts than the launcher allows", shortcuts.contains("list.take(max)"))
    }

    @Test fun lookupsNeverOpenTheSharedLinkOrLog() {
        val lookup = src("java/com/hobbies/tracker/net/LinkLookup.kt")
        assertTrue(lookup.contains("instanceFollowRedirects = false"))
        assertTrue(lookup.contains("redirectTarget(uri, c.getHeaderField(\"Location\"), hops)"))
        assertTrue(lookup.contains("next.host.lowercase() != from.host.lowercase()") && lookup.contains("u.rawUserInfo == null"))
        assertTrue(lookup.contains("require(u.protocol == \"https\")"))
        listOf("net/LinkLookup.kt", "net/ShareLinks.kt", "data/QuickAdd.kt", "ui/screens/QuickAddScreen.kt").forEach { f ->
            val s = src("java/com/hobbies/tracker/$f")
            assertFalse("$f writes no logs", Regex("""\bLog\.[dviwe]\(|println\(|printStackTrace\(""").containsMatchIn(s))
            // Nothing in Quick add opens a web address (no browser, no intent from a shared link).
            assertFalse("$f opens nothing", s.contains("ACTION_VIEW") || s.contains("openUri") || s.contains("startActivity("))
        }
    }

    @Test fun lookupResultsNeverWriteTheLibrary() {
        // Only the Add button saves (one transaction); a look-up only changes the draft on screen, while it is open.
        val screen = src("java/com/hobbies/tracker/ui/screens/QuickAddScreen.kt")
        assertTrue(screen.contains("if (!session.open) return@launch"))
        assertTrue(Regex("""repo\.(add|quickAdd|attachMeta|enrich|save)\(""").findAll(screen).map { it.value }.toList() == listOf("repo.quickAdd("))
        val repo = src("java/com/hobbies/tracker/data/Repository.kt")
        assertTrue(repo.contains("suspend fun quickAdd(") && repo.contains("QuickAddRules.saveProblem(all, saves)?.let { return@exclusive QuickResult.NewDuplicate(it) }"))
    }
}

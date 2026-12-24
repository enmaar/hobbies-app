package com.hobbies.tracker.system

import android.content.Intent
import com.hobbies.tracker.LaunchReplay
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.PlusAsk
import com.hobbies.tracker.data.UndoData
import com.hobbies.tracker.widget.undoItemId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalTime

/** Bug hunt of 23/24 December 2026 (D920-D929): one check per fix. */
class BugHuntNightTest {

    private fun src(path: String): String =
        listOf(File("src/main/java/com/hobbies/tracker/$path"), File("app/src/main/java/com/hobbies/tracker/$path")).first { it.exists() }.readText()

    // D920: milestones and achievements stay silent while driving, as at night.
    @Test fun rewardNotesNeverBuzzAtNightOrInTheCar() {
        assertTrue(Notifier.buzzAllowed(quiet = false, driving = false))
        assertFalse(Notifier.buzzAllowed(quiet = true, driving = false))
        assertFalse(Notifier.buzzAllowed(quiet = false, driving = true))
        assertFalse(Notifier.buzzAllowed(quiet = true, driving = true))
        val repo = src("data/Repository.kt")
        assertTrue(repo.contains("Notifier.milestone(context, emoji, text, new.moment, driving = com.hobbies.tracker.ui.fx.Motion.driving(prefs.get()))"))
        assertTrue(repo.contains("newly.forEach { Notifier.achievement(context, it, driving) }"))
    }

    // D921: after a restart, a DND we switched on ends in the morning (now, or at 07:00 when it is still night).
    @Test fun dndAfterARestartEndsInTheMorning() {
        assertFalse(WindDown.endDndNowAfterBoot(LocalTime.of(23, 0)))
        assertFalse(WindDown.endDndNowAfterBoot(LocalTime.of(3, 0)))
        assertFalse(WindDown.endDndNowAfterBoot(LocalTime.of(6, 59)))
        assertTrue(WindDown.endDndNowAfterBoot(LocalTime.of(7, 0)))
        assertTrue(WindDown.endDndNowAfterBoot(LocalTime.of(12, 30)))
        assertTrue(WindDown.endDndNowAfterBoot(LocalTime.of(18, 59)))
        assertFalse(WindDown.endDndNowAfterBoot(LocalTime.of(19, 0)))
        assertTrue(src("system/Receivers.kt").contains("if (intent.action == Intent.ACTION_BOOT_COMPLETED) runCatching { WindDown.afterBoot(context) }"))
    }

    // D922: the drive ends on disconnect before (and whatever) the car pick lookup finds.
    @Test fun disconnectAlwaysEndsTheDrive() {
        val r = src("system/Receivers.kt")
        val disconnect = r.indexOf("if (intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED) {")
        val clear = r.indexOf("context.repo.prefs.setDriveStart(0)")
        val lookup = r.indexOf("val item = context.repo.activeNow().firstOrNull { it.moment == Moment.CAR } ?: return@work")
        assertTrue(disconnect in 0 until clear)
        assertTrue(clear < lookup)
        assertEquals(1, Regex("""setDriveStart\(0\)""").findAll(r).count())
    }

    // D923: a per-title widget shows Undo only for its own title's +1; every +1 path hides the pill again.
    @Test fun widgetUndoBelongsToItsOwnTitle() {
        val json = Json { encodeDefaults = true }
        val before = Item(id = 7, title = "Ippo", type = MediaType.MANGA, moment = Moment.QUICK, chapter = 41)
        val note = json.encodeToString(UndoData.serializer(), UndoData(before, 99, before.copy(chapter = 42)))
        assertEquals(7L, undoItemId(note))
        assertNull(undoItemId(null))
        assertNull(undoItemId("not json"))
        val w = src("widget/MoreWidgets.kt")
        assertFalse(Regex("""if \(st\.undoVisible\)""").containsMatchIn(w))
        assertEquals(3, Regex("""undoVisibleFor\(item\.id\)""").findAll(w).count())
        assertTrue(src("data/Repository.kt").contains("scope.launch { kotlinx.coroutines.delay(12_500); runCatching { prefs.touchWidget() } }"))
    }

    // D924: a new timer never overwrites one that couldn't be saved yet.
    @Test fun newTimerWaitsWhenTheRunningOneCantBeSaved() = runBlocking {
        var stops = 0
        assertTrue(Timer.mayReplace(false) { stops++; null })
        assertEquals(0, stops) // nothing running: nothing stopped
        assertTrue(Timer.mayReplace(true) { stops++; 25 })
        assertTrue(Timer.mayReplace(true) { stops++; 0 })
        assertFalse(Timer.mayReplace(true) { stops++; null })
        assertEquals(3, stops)
        // Review: the Home card's timer button only says "Timer started" when it did.
        assertTrue(src("ui/screens/Home.kt").contains("else state.startTimer(item.id)"))
        assertTrue(src("ui/AppState.kt").contains("com.hobbies.tracker.system.Timer.Start.REFUSED -> toast(NOT_SAVED)"))
    }

    // D925: "Did you finish it?" once, when a +1 reaches the end; not again at each +1 past a too-short listed length.
    @Test fun finishQuestionIsAskedOnceWhenTheEndIsReached() {
        val at99 = Item(id = 1, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, chapter = 99, totalChapters = 100)
        val at100 = at99.copy(chapter = 100)
        val at101 = at99.copy(chapter = 101)
        assertTrue(PlusAsk.finish(at99, at100, reachedEnd = true))
        assertFalse(PlusAsk.finish(at100, at101, reachedEnd = true))
        assertFalse(PlusAsk.finish(at99, at100, reachedEnd = false))
        // Review: the double-tap answer never asks again.
        assertTrue(src("data/Repository.kt").contains("ProgressRules.Reason.DUPLICATE -> r.current?.let { PlusResult(it, false, CaughtUp.atLatest(it)) }"))
    }

    // D926: title edits read and write inside the progress lock, so a +1 at the same moment is never overwritten.
    @Test fun titleEditsReadAndWriteInsideTheLock() {
        val repo = src("data/Repository.kt")
        for (fn in listOf("link(id: Long", "putOnHold(id: Long)", "rate(id: Long", "move(id: Long, up: Boolean)", "moveToTop(id: Long)", "backToQueue(id: Long)")) {
            val start = repo.indexOf("suspend fun $fn")
            assertTrue(fn, start >= 0)
            val body = repo.substring(start, repo.indexOf("} }", start))
            val lock = body.indexOf("ops.exclusive")
            assertTrue("$fn takes the lock", lock >= 0)
            val read = body.indexOf("items.get(id)")
            assertTrue("$fn reads inside the lock", read > lock)
        }
    }

    // D927: the shade, the keyboard and our own pop-ups don't count as leaving the scroll app.
    @Test fun onlyARealOpenOfTheAppShowsTheCard() {
        val own = "com.hobbies.tracker"
        val ig = "com.instagram.android"
        assertTrue(ScrollOpens.step(ig, "x.MainActivity", "com.launcher", own).opened)
        assertFalse(ScrollOpens.step(ig, "x.MainActivity", ig, own).opened)
        // Shade / keyboard over Instagram: last app stays Instagram, so the next screen inside it is no new open.
        val shade = ScrollOpens.step("com.android.systemui", null, ig, own)
        assertEquals(ig, shade.lastPkg); assertFalse(shade.opened)
        val kb = ScrollOpens.step("com.google.android.inputmethod.latin", null, ig, own)
        assertEquals(ig, kb.lastPkg); assertFalse(kb.opened)
        assertFalse(ScrollOpens.step(ig, "x.Post", kb.lastPkg, own).opened)
        // Our own card over Instagram, then Back: no second card.
        val card = ScrollOpens.step(own, "com.hobbies.tracker.ui.InterceptActivity", ig, own)
        assertEquals(ig, card.lastPkg); assertFalse(card.opened)
        assertFalse(ScrollOpens.step(ig, "x.Feed", card.lastPkg, own).opened)
        val shorts = ScrollOpens.step(own, "com.hobbies.tracker.ui.BlockActivity", ig, own)
        assertEquals(ig, shorts.lastPkg)
        // The Hobbies app itself is a real place: opening Instagram from it is an open.
        val app = ScrollOpens.step(own, "com.hobbies.tracker.MainActivity", ig, own)
        assertEquals(own, app.lastPkg); assertFalse(app.opened)
        assertTrue(ScrollOpens.step(ig, "x.Feed", app.lastPkg, own).opened)
        // Review: unlocking back into Instagram counts as opening it; a tile action used inside it doesn't.
        val lock = ScrollOpens.step("com.android.systemui", "x.Keyguard", ig, own, locked = true)
        assertNull(lock.lastPkg); assertFalse(lock.opened)
        assertTrue(ScrollOpens.step(ig, "x.Feed", lock.lastPkg, own).opened)
        val tile = ScrollOpens.step(own, "com.hobbies.tracker.system.QuickActionActivity", ig, own)
        assertEquals(ig, tile.lastPkg)
    }

    // D928: the open-app card scrolls (big text), and "Something else" / "Find something better" open the normal app task.
    @Test fun scrollCardScrollsAndOpensTheRealApp() {
        val card = src("ui/InterceptActivity.kt")
        // D1002: the classic card moved into ClassicCard (it also takes a sideways swipe); it still scrolls.
        assertTrue(card.contains("Column(swipeMod.verticalScroll(rememberScrollState())"))
        val launch = "MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW)"
        assertEquals(2, Regex(Regex.escape("$launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)")).findAll(card).count())
        assertEquals(2, Regex(Regex.escape(launch)).findAll(card).count())
        val block = src("ui/BlockActivity.kt")
        assertEquals(1, Regex(Regex.escape("$launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)")).findAll(block).count())
        assertEquals(1, Regex(Regex.escape(launch)).findAll(block).count())
    }

    // D929: a launch intent handed in again (re-created screen, Recents) runs none of its one-time actions.
    @Test fun replayedLaunchIntentDoesNothing() {
        assertFalse(LaunchReplay.skip(false, 0))
        assertFalse(LaunchReplay.skip(false, Intent.FLAG_ACTIVITY_NEW_TASK))
        assertTrue(LaunchReplay.skip(true, 0))
        assertTrue(LaunchReplay.skip(false, Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY or Intent.FLAG_ACTIVITY_NEW_TASK))
        val main = src("MainActivity.kt")
        val skip = main.indexOf("if (LaunchReplay.skip(restored, intent.flags))")
        assertTrue(skip > 0)
        assertTrue(skip < main.indexOf("val id = intent.getLongExtra(EXTRA_ITEM, -1)"))
    }
}

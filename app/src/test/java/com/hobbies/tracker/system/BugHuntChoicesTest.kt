package com.hobbies.tracker.system

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.MomentSwitch
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.TimerLength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Two of the bug-hunt choices the owner approved on 2026-12-24 (D965, D966; D967 is its own PR). */
class BugHuntChoicesTest {

    private fun src(path: String): String =
        listOf(File("src/main/java/com/hobbies/tracker/$path"), File("app/src/main/java/com/hobbies/tracker/$path")).first { it.exists() }.readText()

    private fun kobo(id: Long, status: Status, order: Int, shelf: String? = null, added: Long = 0) =
        Item(id, "T$id", MediaType.EBOOK, Moment.KOBO, status, queueOrder = order, shelf = shelf, addedAt = added)

    // D965: Kobo switched back on after its archived pick was finished: the front of Up next becomes the pick.
    @Test fun koboOnWithoutItsOldPickPromotesTheFrontOfUpNext() {
        val before = listOf(kobo(1, Status.FINISHED, 0), kobo(2, Status.ON_HOLD, 5, Shelf.ARCHIVED), kobo(3, Status.ON_HOLD, 4, Shelf.ARCHIVED, added = 9), kobo(4, Status.ON_HOLD, 4, Shelf.ARCHIVED, added = 1))
        val changed = MomentSwitch.reconcile(before, emptySet()).associateBy { it.id }
        assertEquals(Status.ACTIVE, changed[4]!!.status) // same order: the older one
        assertEquals(Status.UP_NEXT, changed[3]!!.status)
        assertEquals(Status.UP_NEXT, changed[2]!!.status)
        val after = before.map { changed[it.id] ?: it }
        assertEquals(1, after.count { it.status == Status.ACTIVE })
        assertTrue(MomentSwitch.reconcile(after, emptySet()).isEmpty())
        // The old pick still wins when it is there.
        val withPick = listOf(kobo(1, Status.ON_HOLD, 0, Shelf.ARCHIVED_PICK), kobo(2, Status.ON_HOLD, -1, Shelf.ARCHIVED))
        val c2 = MomentSwitch.reconcile(withPick, emptySet()).associateBy { it.id }
        assertEquals(Status.ACTIVE, c2[1]!!.status); assertEquals(Status.UP_NEXT, c2[2]!!.status)
        // An Up next left over from an older phone counts too.
        val leftover = listOf(kobo(1, Status.UP_NEXT, -3), kobo(2, Status.ON_HOLD, 0, Shelf.ARCHIVED))
        val c3 = MomentSwitch.reconcile(leftover, emptySet()).associateBy { it.id }
        assertEquals(Status.ACTIVE, c3[1]!!.status); assertEquals(Status.UP_NEXT, c3[2]!!.status)
    }

    // D966: forgotten timers: up to 6 h saved, above 6 h asked, above 24 h never saved as measured.
    @Test fun forgottenTimerIsAskedAboutAndNeverSavedOverADay() {
        assertEquals(TimerLength.Kind.NORMAL, TimerLength.of(360))
        assertEquals(TimerLength.Kind.ASK, TimerLength.of(361))
        assertEquals(TimerLength.Kind.ASK, TimerLength.of(1440))
        assertEquals(TimerLength.Kind.TOO_LONG, TimerLength.of(1441))
        assertEquals(1, TimerLength.elapsed(0, 10_000))
        assertEquals(90, TimerLength.elapsed(0, 90 * 60_000L))
        assertEquals(125, TimerLength.typedMinutes("2", "5"))
        assertEquals(45, TimerLength.typedMinutes("", "45"))
        assertNull(TimerLength.typedMinutes("", ""))
        assertNull(TimerLength.typedMinutes("1", "60"))
        assertNull(TimerLength.typedMinutes("25", "0"))
        assertEquals(1440, TimerLength.typedMinutes("24", "0"))
        val game = Item(1, "G", MediaType.GAME, Moment.DECK, Status.ACTIVE)
        // Review F1: the shared rule (also used to replay queued sessions from older builds) keeps any length, so an
        // older queued 25 h session still syncs; the 24 h limit lives only on the phone's own Stop path.
        assertTrue(ProgressRules.timer(game, 1500, 0) is ProgressRules.Plan.Apply)
        val repo = src("data/Repository.kt")
        assertTrue(repo.contains("if (TimerLength.of(minutes) == TimerLength.Kind.TOO_LONG) return null"))
        assertTrue(repo.contains("if (expected != null && peek != expected) return null"))
        // D985 moved the notification Stop's check into Timer.needsCheck (the 6 h rule plus the 3 quiet hours).
        assertTrue(src("system/Receivers.kt").contains("if (Timer.needsCheck(context)) Timer.askInNotification(context)"))
        assertTrue(src("system/Services.kt").contains("com.hobbies.tracker.data.TimerLength.of(minutes) != com.hobbies.tracker.data.TimerLength.Kind.NORMAL ||"))
        // Every Stop and Start in the app goes through the check; starting never saves a forgotten timer.
        for (p in listOf("ui/screens/Home.kt", "ui/screens/Detail.kt", "ui/screens/MythicDetail.kt", "ui/screens/ContinueBarUi.kt"))
            assertTrue(p, Regex("""state\.stopTimer\(""").containsMatchIn(src(p)) && !src(p).contains("Timer.stop(") && !src(p).contains("Timer.start("))
        val services = src("system/Services.kt")
        assertTrue(services.indexOf("return Start.CHECK_FIRST") in 0 until services.indexOf("if (!mayReplace(running != null) { stop(c) })"))
        assertTrue(src("system/QuickActions.kt").contains("Timer.Start.CHECK_FIRST -> { Timer.askInNotification(ctx)"))
        assertTrue(src("MainActivity.kt").contains("com.hobbies.tracker.ui.TimerCheckDialog(state)"))
    }

    // Review F3/F4: a refused (invalid) length never clears the timer note, so the session can still be saved.
    @Test fun refusedTimerLengthKeepsTheRunningTimer() = kotlinx.coroutines.runBlocking {
        val store = com.hobbies.tracker.data.FakeProgressStore(listOf(Item(1, "G", MediaType.GAME, Moment.DECK, Status.ACTIVE)))
        val ops = com.hobbies.tracker.data.ProgressOps(store) { 5_000_000L }
        var held: com.hobbies.tracker.data.TimerNote? = com.hobbies.tracker.data.TimerNote(1, 1_000L)
        val note = object : com.hobbies.tracker.data.PendingNote<com.hobbies.tracker.data.TimerNote> {
            override suspend fun peek() = held
            override suspend fun clearIf(expected: com.hobbies.tracker.data.TimerNote) { if (held == expected) held = null }
        }
        assertTrue(ops.stopTimer(note) { 0 } is com.hobbies.tracker.data.ProgressOps.Result.Refused)
        assertEquals(com.hobbies.tracker.data.TimerNote(1, 1_000L), held)
        assertTrue(store.logs.isEmpty())
        assertTrue(ops.stopTimer(note) { 90 } is com.hobbies.tracker.data.ProgressOps.Result.Done)
        assertNull(held)
        assertEquals(90, store.logs.values.single().minutes)
    }
}

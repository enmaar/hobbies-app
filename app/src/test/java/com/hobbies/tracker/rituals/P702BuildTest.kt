package com.hobbies.tracker.rituals

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/** P7-02 build: storage (D271), the final-review lows of P7-02p, the in-app card and the alarm plan. Synthetic data. */
class P702BuildTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone: ZoneId = ZoneId.of("Europe/Brussels")
    private val monday: LocalDate = LocalDate.of(2027, 1, 4)
    private val manga = Item(id = 1, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 10)
    private val all = DayOfWeek.entries.toSet()
    private val rit = Rituals.Ritual(Rituals.keyFor("b"), Moment.QUICK, all, 19 * 60, 20 * 60 + 30, "after dinner", createdDay = monday)

    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun world(t: Long, logs: List<LogEntry> = emptyList(), canNotify: Boolean = true) =
        Rituals.World(t, zone, listOf(manga), logs, false, true, 22 * 60 + 30, emptySet(), canNotify)
    private fun log(t: Long) = LogEntry(id = t, itemId = 1, moment = Moment.QUICK, type = MediaType.MANGA, at = t, minutes = 6, units = 1.0, kind = "PLUS")

    // ---------- storage ----------

    @Test fun storeRoundTripsEveryField() {
        val f = File(tmp.root, RitualStore.FILE)
        val s = Rituals.State(
            listOf(rit.copy(ignores = 2, paused = false, on = true), Rituals.Ritual(Rituals.newKey(), Moment.DECK, setOf(DayOfWeek.SATURDAY), 14 * 60, 17 * 60, "weekend", on = false, createdDay = null)),
            listOf(Rituals.Nudged(monday, rit.key, 5, Rituals.Outcome.IGNORED), Rituals.Nudged(monday.plusDays(1), rit.key, 6, Rituals.Outcome.SHOWN, inApp = true)),
        )
        RitualStore(f).write(s)
        assertEquals(s, RitualStore(f).read())
        assertFalse(File(tmp.root, RitualStore.FILE + ".tmp").exists())
    }

    @Test fun missingFileMeansNoRituals() = assertEquals(Rituals.State(), RitualStore(File(tmp.root, "none.json")).read())

    @Test fun brokenFileIsSetAsideAndNothingNudges() {
        val f = File(tmp.root, RitualStore.FILE).apply { writeText("{not json") }
        assertEquals(Rituals.State(), RitualStore(f).read())
        assertTrue(File(tmp.root, RitualStore.FILE + ".bad").exists())
        assertEquals("{not json", f.readText())  // never overwritten blind
    }

    @Test fun newerFileVersionIsRefusedWhole() {
        val f = File(tmp.root, RitualStore.FILE).apply { writeText("""{"v":2,"rituals":[],"nudges":[]}""") }
        assertEquals(Rituals.State(), RitualStore(f).read())
    }

    @Test fun strictReadDropsBadRowsNeverGuesses() {
        val good = RitualRow(rit.key, "QUICK", listOf("MONDAY"), 1140, 1230, "ok")
        val file = RitualFile(1, listOf(
            good,
            good.copy(key = "rit_bad"),
            good.copy(key = Rituals.keyFor("car"), moment = "CAR"),
            good.copy(key = Rituals.keyFor("x"), moment = "SPACESHIP"),
            good.copy(key = Rituals.keyFor("d"), days = listOf("FUNDAY")),
            good.copy(key = Rituals.keyFor("w"), startMin = 1230, endMin = 1140),
            good.copy(key = Rituals.keyFor("c"), createdDay = "yesterday"),
            good,  // duplicate key
        ), listOf(NudgeRow("2027-01-04", rit.key, 1, "SHOWN"), NudgeRow("bad", rit.key, 1, "SHOWN"), NudgeRow("2027-01-04", rit.key, 1, "WHATEVER")))
        val s = RitualCodec.fromFile(file)
        assertEquals(listOf(rit.key), s.rituals.map { it.key })
        assertEquals(1, s.nudges.size)
    }

    @Test fun newKeysAreFreshRitKeys() {
        val a = Rituals.newKey(); val b = Rituals.newKey()
        assertTrue(Rituals.KEY.matches(a) && Rituals.KEY.matches(b))
        assertNotEquals(a, b)
    }

    // ---------- P7-02p final-review lows ----------

    @Test fun noWelcomeBackOnARitualMadeToday() {
        val lastLog = log(at(monday.minusDays(30), 12))
        val today = rit.copy(createdDay = monday)
        val d = Rituals.decide(Rituals.State(listOf(today)), world(at(monday, 19, 5), listOf(lastLog))) as Rituals.Decision.Nudge
        assertFalse(d.welcomeBack)
        // Two of its own days missed since it was made: welcome back.
        val later = Rituals.decide(Rituals.State(listOf(today)), world(at(monday.plusDays(2), 19, 5), listOf(lastLog))) as Rituals.Decision.Nudge
        assertTrue(later.welcomeBack)
    }

    @Test fun notTodayDaysAreNotMissedDays() {
        val lastLog = log(at(monday.minusDays(1), 12))
        val skipped = setOf(monday, monday.plusDays(1))
        assertEquals(0, Rituals.missedDays(rit.copy(createdDay = null), listOf(lastLog), monday.plusDays(2), zone, skipped))
        assertEquals(2, Rituals.missedDays(rit.copy(createdDay = null), listOf(lastLog), monday.plusDays(2), zone))
    }

    @Test fun inAppNudgeIsRecordedOnlyWhenDrawn() {
        val s = Rituals.State(listOf(rit))
        val w = world(at(monday, 19, 5), canNotify = false)
        val (d, s1) = Rituals.decideAndMark(s, w)
        assertTrue((d as Rituals.Decision.Nudge).inAppOnly)
        assertEquals(s, s1)  // the alarm with the app closed records nothing
        // Three days with the app never opened: never counted as ignored, never paused.
        var st = s
        for (n in 0L..3L) st = Rituals.decideAndMark(Rituals.settle(st, world(at(monday.plusDays(n), 5), canNotify = false)), world(at(monday.plusDays(n), 19, 5), canNotify = false)).second
        assertTrue(st.rituals.single().active)
        assertEquals(0, st.rituals.single().ignores)
        // Drawn: recorded once, then today's one nudge is used.
        val drawn = Rituals.markInApp(s, d, w)
        assertEquals(Rituals.Outcome.SHOWN, drawn.nudges.single().outcome)
        assertTrue(drawn.nudges.single().inApp)
        assertEquals(drawn, Rituals.markInApp(drawn, d, w))
        assertEquals(Rituals.Hold.ALREADY_NUDGED, (Rituals.decide(drawn, world(at(monday, 19, 30))) as Rituals.Decision.Quiet).hold)
        assertEquals(rit.key, Rituals.openInApp(drawn, monday)?.key)
        assertNull(Rituals.openInApp(Rituals.notToday(drawn, rit.key, w), monday))
    }

    @Test fun settleBeforeAnsweringKeepsTheRowCount() {
        // Two shown nudges left unanswered with the app closed, then a tap on day 3: settle first counts both ignores,
        // then the tap resets to 0 (the engine always settles before acting).
        var s = Rituals.State(listOf(rit))
        s = Rituals.decideAndMark(s, world(at(monday, 19, 5))).second
        s = Rituals.decideAndMark(Rituals.settle(s, world(at(monday.plusDays(1), 5))), world(at(monday.plusDays(1), 19, 5))).second
        val w3 = world(at(monday.plusDays(2), 19, 5))
        val settled = Rituals.settle(s, w3)
        assertEquals(2, settled.rituals.single().ignores)
        val (d, marked) = Rituals.decideAndMark(settled, w3)
        assertTrue(d is Rituals.Decision.Nudge)
        assertEquals(0, Rituals.answered(marked, rit.key, monday.plusDays(2), Rituals.Outcome.OPENED).rituals.single().ignores)
    }

    // ---------- the alarm plan ----------

    @Test fun nextAlarmIsTheNextWindowStartOrADriveRetry() {
        val s = Rituals.State(listOf(rit))
        val now = at(monday, 18, 30)
        assertEquals(at(monday, 19, 0), RitualEngine.nextAlarm(s, now, zone = zone))
        assertEquals(at(monday.plusDays(1), 19, 0), RitualEngine.nextAlarm(s, at(monday, 19, 5), zone = zone))
        val retry = at(monday, 19, 35)
        assertEquals(retry, RitualEngine.nextAlarm(s, at(monday, 19, 5), retry, zone = zone))
        assertNull(RitualEngine.nextAlarm(Rituals.State(), now, zone = zone))
        assertNull(RitualEngine.nextAlarm(Rituals.State(listOf(rit.copy(paused = true))), now, zone = zone))
        assertNull(RitualEngine.nextAlarm(Rituals.State(listOf(rit.copy(on = false))), now, zone = zone))
    }

    // ---------- fix round (reviews C / D) ----------

    @Test fun aHeldDriveRetryStaysArmedWhenSomethingElseReArmsTheAlarm() {
        val s = Rituals.State(listOf(rit))
        val now = at(monday, 19, 5)
        // Window open, nothing nudged: every re-arm except the alarm's own keeps one more try 30 minutes later.
        assertEquals(at(monday, 19, 30), RitualEngine.nextAlarm(s, now, zone = zone, keepRetry = true))
        // Re-armed again a bit later (another app start): the same slot, never pushed back.
        assertEquals(at(monday, 19, 30), RitualEngine.nextAlarm(s, at(monday, 19, 20), zone = zone, keepRetry = true))
        // The last slot inside the window (20:00 of 19:00-20:30), then nothing spare.
        assertEquals(at(monday, 20, 0), RitualEngine.nextAlarm(s, at(monday, 19, 45), zone = zone, keepRetry = true))
        assertEquals(at(monday.plusDays(1), 19, 0), RitualEngine.nextAlarm(s, at(monday, 20, 10), zone = zone, keepRetry = true))
        assertEquals(at(monday.plusDays(1), 19, 0), RitualEngine.nextAlarm(s, now, zone = zone, keepRetry = false))
        // Nudged today, skipped today, or outside the window: no spare try.
        val nudged = s.copy(nudges = listOf(Rituals.Nudged(monday, rit.key, now, Rituals.Outcome.SHOWN)))
        assertEquals(at(monday.plusDays(1), 19, 0), RitualEngine.nextAlarm(nudged, now, zone = zone, keepRetry = true))
        val skipped = s.copy(nudges = listOf(Rituals.Nudged(monday, rit.key, now, Rituals.Outcome.NOT_TODAY, shown = false)))
        assertFalse(Rituals.windowOpen(skipped, now, zone))
        assertFalse(Rituals.windowOpen(s, at(monday, 18, 59), zone))
        assertFalse(Rituals.windowOpen(s, at(monday, 20, 30), zone))
        assertFalse(Rituals.windowOpen(Rituals.State(listOf(rit.copy(paused = true))), now, zone))
        assertTrue(Rituals.windowOpen(s, at(monday, 20, 29), zone))
    }

    @Test fun aRefusedPostTakesBackOnlyItsOwnMark() {
        val now = at(monday, 19, 5)
        val (d, marked) = Rituals.decideAndMark(Rituals.State(listOf(rit)), world(now))
        assertTrue(d is Rituals.Decision.Nudge)
        assertTrue(marked.nudgedOn(monday))
        val back = Rituals.unmark(marked, rit.key, monday, now)
        assertFalse(back.nudgedOn(monday))
        // An in-app card that was drawn, or another time's mark, stays.
        val inApp = Rituals.State(listOf(rit), listOf(Rituals.Nudged(monday, rit.key, now, Rituals.Outcome.SHOWN, inApp = true)))
        assertEquals(inApp, Rituals.unmark(inApp, rit.key, monday, now))
        assertEquals(marked, Rituals.unmark(marked, rit.key, monday, now + 1))
    }

    @Test fun droppedRowsAreKeptAsideBeforeTheNextWrite() {
        val f = File(tmp.root, RitualStore.FILE)
        val good = RitualRow(rit.key, "QUICK", listOf("MONDAY"), 1140, 1230, "ok")
        val text = kotlinx.serialization.json.Json.encodeToString(RitualFile.serializer(), RitualFile(1, listOf(good, good.copy(key = Rituals.keyFor("x"), moment = "SPACESHIP"))))
        f.writeText(text)
        assertEquals(1, RitualStore(f).read().rituals.size)
        assertEquals(text, File(tmp.root, RitualStore.FILE + ".bad").readText())
        // A clean file makes no copy.
        File(tmp.root, RitualStore.FILE + ".bad").delete()
        RitualStore(f).write(Rituals.State(listOf(rit)))
        RitualStore(f).read()
        assertFalse(File(tmp.root, RitualStore.FILE + ".bad").exists())
    }

    @Test fun theInAppCardKeepsItsWordsAfterARestart() {
        // A "welcome back" card (two missed ritual days) must read the same when rebuilt from the saved mark.
        val old = rit.copy(createdDay = monday.minusDays(10))
        val now = at(monday, 19, 5)
        val w = world(now, logs = listOf(log(at(monday.minusDays(5), 19, 30))), canNotify = false)
        val first = Rituals.decide(Rituals.State(listOf(old)), w) as Rituals.Decision.Nudge
        assertTrue(first.welcomeBack)
        val again = Rituals.nudge(old, w, Rituals.markInApp(Rituals.State(listOf(old)), first, w)).copy(inAppOnly = true)
        assertEquals(first.title to first.text, again.title to again.text)
        assertEquals(first.why, again.why)
    }

    @Test fun oldNudgesAreTrimmed() {
        val s = Rituals.State(listOf(rit), listOf(Rituals.Nudged(monday.minusDays(90), rit.key, 1, Rituals.Outcome.IGNORED), Rituals.Nudged(monday, rit.key, 2, Rituals.Outcome.SHOWN)))
        assertEquals(listOf(monday), Rituals.trimmed(s, monday).nudges.map { it.day })
    }

    @Test fun ritualsNeverWriteOrReward() {
        // Static check (AC9): the rules and the engine never call a write path, the hero or rewards.
        val dir = File("src/main/java/com/hobbies/tracker/rituals")
        listOf("Rituals.kt", "RitualEngine.kt", "RitualStore.kt").forEach { n ->
            val t = File(dir, n).readText()
            listOf("addProgress", "quickAdd", "rpgStore", "RpgState", "claimed", "Ledger", ".update(", "upsert", "insertItem", "Sync.", "CloudSync").forEach { assertFalse("$n mentions $it", it in t) }
        }
    }
}

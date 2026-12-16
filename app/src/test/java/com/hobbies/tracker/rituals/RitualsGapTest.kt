package com.hobbies.tracker.rituals

import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Test-gap pass 2 (tests only): the rituals file's strict per-row read (R4: a bad row is dropped, never guessed, and the
 * file is kept aside first), the alarm-time rule in odd cases, and the plain texts every reason and day set shows.
 */
class RitualsGapTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key1 = "rit_" + "1".repeat(32)
    private val key2 = "rit_" + "2".repeat(32)
    private fun row(key: String = key1, moment: String = "QUICK", days: List<String> = listOf("MONDAY"), start: Int = 600, end: Int = 660,
                    created: String? = null, ignores: Int = 0, label: String = "after dinner") =
        RitualRow(key, moment, days, start, end, label, ignores = ignores, createdDay = created)
    private fun nudge(day: String = "2026-12-01", key: String = key1, outcome: String = "SHOWN") = NudgeRow(day, key, 1L, outcome)

    // ---------------------------------------------------------------- the strict codec

    @Test fun aGoodRowRoundTrips() {
        val s = RitualCodec.fromFile(RitualFile(rituals = listOf(row(created = "2026-12-01")), nudges = listOf(nudge())))
        assertEquals(1, s.rituals.size)
        assertEquals(LocalDate.of(2026, 12, 1), s.rituals[0].createdDay)
        assertEquals(s, RitualCodec.fromFile(RitualCodec.toFile(s)))
    }

    @Test fun everyKindOfBadRitualRowIsDropped() {
        val bad = listOf(
            row(key = "rit_short"), row(key = "RIT_" + "1".repeat(32)),
            row(moment = "NOPE"), row(moment = "CAR"), row(moment = "BEDTIME"),
            row(days = listOf("FUNDAY")), row(days = emptyList()), row(days = listOf("MONDAY", "FUNDAY")),
            row(start = -1), row(start = 660, end = 660), row(start = 700, end = 600), row(end = 24 * 60 + 1), row(start = 1440, end = 1441),
            row(created = "yesterday"),
        )
        for (r in bad) assertTrue("should drop $r", RitualCodec.fromFile(RitualFile(rituals = listOf(r))).rituals.isEmpty())
    }

    @Test fun aWindowEndingAtMidnightIsKept() =
        assertEquals(1, RitualCodec.fromFile(RitualFile(rituals = listOf(row(start = 1200, end = 24 * 60)))).rituals.size)

    @Test fun repeatedKeysKeepTheFirstAndLongLabelsAndIgnoresAreClamped() {
        val s = RitualCodec.fromFile(RitualFile(rituals = listOf(row(label = "x".repeat(200), ignores = 99), row(moment = "DECK"), row(key = key2, ignores = -5))))
        assertEquals(listOf(key1, key2), s.rituals.map { it.key })
        assertEquals(Moment.QUICK, s.rituals[0].moment)
        assertEquals(80, s.rituals[0].label.length)
        assertEquals(Rituals.MAX_IGNORES, s.rituals[0].ignores)
        assertEquals(0, s.rituals[1].ignores)
    }

    @Test fun everyKindOfBadNudgeRowIsDropped() {
        val bad = listOf(nudge(day = "2026-13-01"), nudge(outcome = "MAYBE"), nudge(key = "rit_x"))
        for (n in bad) assertTrue("should drop $n", RitualCodec.fromFile(RitualFile(nudges = listOf(n))).nudges.isEmpty())
        assertEquals(1, RitualCodec.fromFile(RitualFile(nudges = listOf(nudge(outcome = "IGNORED")))).nudges.size)
    }

    @Test fun aFileWithDroppedRowsIsKeptAsideBeforeTheNextWrite() {
        val f = File(tmp.root, RitualStore.FILE)
        f.writeText("""{"v":1,"rituals":[{"key":"$key1","moment":"QUICK","days":["MONDAY"],"startMin":600,"endMin":660,"label":"a"},
            {"key":"bad","moment":"QUICK","days":["MONDAY"],"startMin":600,"endMin":660,"label":"b"}],"nudges":[]}""")
        val s = RitualStore(f).read()
        assertEquals(1, s.rituals.size)
        val bad = File(tmp.root, RitualStore.FILE + ".bad")
        assertTrue(bad.exists())
        assertTrue(bad.readText().contains("\"bad\""))
    }

    @Test fun aCleanFileIsNotCopiedAside() {
        val f = File(tmp.root, RitualStore.FILE)
        RitualStore(f).write(RitualCodec.fromFile(RitualFile(rituals = listOf(row()))))
        assertEquals(1, RitualStore(f).read().rituals.size)
        assertFalse(File(tmp.root, RitualStore.FILE + ".bad").exists())
    }

    @Test fun unknownFieldsFromANewerBuildAreIgnoredNotFatal() {
        val f = File(tmp.root, RitualStore.FILE)
        f.writeText("""{"v":1,"future":true,"rituals":[{"key":"$key1","moment":"KOBO","days":["SUNDAY"],"startMin":600,"endMin":660,"label":"a","extra":1}],"nudges":[]}""")
        assertEquals(Moment.KOBO, RitualStore(f).read().rituals.single().moment)
    }

    @Test fun versionZeroIsRefusedAndKeptAside() {
        val f = File(tmp.root, RitualStore.FILE).apply { writeText("""{"v":0,"rituals":[],"nudges":[]}""") }
        assertEquals(Rituals.State(), RitualStore(f).read())
        assertTrue(File(tmp.root, RitualStore.FILE + ".bad").exists())
    }

    // ---------------------------------------------------------------- the alarm time

    private val utc: ZoneId = ZoneOffset.UTC

    @Test fun noRitualsMeansNoAlarmAndAPausedOneArmsNothing() {
        assertNull(RitualEngine.nextAlarm(Rituals.State(), 0L, zone = utc))
        val r = Rituals.Ritual(key1, Moment.QUICK, DayOfWeek.entries.toSet(), 600, 660, "x", paused = true)
        assertNull(RitualEngine.nextAlarm(Rituals.State(listOf(r)), 0L, zone = utc))
    }

    @Test fun aDriveRetryEarlierThanTheNextWindowWins() {
        val r = Rituals.Ritual(key1, Moment.QUICK, DayOfWeek.entries.toSet(), 600, 660, "x")
        val now = LocalDate.of(2026, 12, 7).atTime(5, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val window = RitualEngine.nextAlarm(Rituals.State(listOf(r)), now, zone = utc)!!
        assertEquals(LocalDate.of(2026, 12, 7).atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), window)
        assertEquals(now + 1000, RitualEngine.nextAlarm(Rituals.State(listOf(r)), now, retry = now + 1000, zone = utc))
    }

    // ---------------------------------------------------------------- plain texts

    @Test fun everyHoldHasItsOwnPlainLineWithAndWithoutARitual() {
        val r = Rituals.Ritual(key1, Moment.DECK, setOf(DayOfWeek.MONDAY), 615, 690, "x")
        val withR = Rituals.Hold.entries.map { Rituals.holdText(it, r) }
        assertEquals(withR.size, withR.toSet().size)
        assertTrue(Rituals.holdText(Rituals.Hold.BEFORE_WINDOW, r).contains("10:15"))
        assertTrue(Rituals.holdText(Rituals.Hold.AFTER_WINDOW, r).contains("11:30"))
        assertTrue(Rituals.holdText(Rituals.Hold.NOT_TODAY, r).contains("Steam Deck"))
        assertTrue(Rituals.holdText(Rituals.Hold.ALREADY_DONE, r).startsWith("Steam Deck"))
        // Without a ritual (decide() only does this for the global holds) the generic word is used. BEFORE_WINDOW and
        // AFTER_WINDOW always come with their ritual (Rituals.decide); their null text is a DEFERRED row, not pinned here.
        val global = listOf(Rituals.Hold.NONE_MADE, Rituals.Hold.ALL_PAUSED, Rituals.Hold.QUIET_HOURS, Rituals.Hold.AFTER_BEDTIME, Rituals.Hold.ALREADY_NUDGED)
        for (h in global + Rituals.Hold.NOT_TODAY + Rituals.Hold.ALREADY_DONE) {
            val t = Rituals.holdText(h, null)
            assertTrue(h.name, t.isNotBlank() && !t.contains("null"))
        }
        assertTrue(Rituals.holdText(Rituals.Hold.NOT_TODAY, null).contains("ritual"))
        assertTrue(Rituals.holdText(Rituals.Hold.ALREADY_DONE, null).startsWith("It"))
    }

    @Test fun partOfDayCoversEveryHour() {
        val seen = (0..23).associateWith { Rituals.partOfDay(it) }
        assertEquals("in the early morning", seen[4]); assertEquals("in the early morning", seen[8])
        assertEquals("in the morning", seen[9]); assertEquals("in the morning", seen[11])
        assertEquals("at lunch", seen[12]); assertEquals("at lunch", seen[13])
        assertEquals("in the afternoon", seen[14]); assertEquals("in the afternoon", seen[16])
        assertEquals("after work", seen[17]); assertEquals("after work", seen[18])
        assertEquals("in the evening", seen[19]); assertEquals("in the evening", seen[22])
        assertEquals("in the evening", seen[0]); assertEquals("in the evening", seen[3])
    }

    @Test fun everyMomentHasAWord() {
        val words = Moment.entries.map { Rituals.what(it) }
        assertEquals(words.size, words.toSet().size)
        assertTrue(words.all { it.isNotBlank() })
    }

    @Test fun clockAndDayTexts() {
        assertEquals("00:00", Rituals.hhmm(0)); assertEquals("09:05", Rituals.hhmm(545)); assertEquals("23:59", Rituals.hhmm(1439))
        assertEquals("Every day", Rituals.dayLetters(DayOfWeek.entries.toSet()))
        assertEquals("Weekdays", Rituals.dayLetters(DayOfWeek.entries.take(5).toSet()))
        assertEquals("Weekends", Rituals.dayLetters(setOf(DayOfWeek.SUNDAY, DayOfWeek.SATURDAY)))
        // Other sets: Monday-first order whatever the set's order.
        assertEquals("Mo We Su", Rituals.dayLetters(linkedSetOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)))
    }

    // ---------------------------------------------------------------- real steps and gaps

    private fun log(at: Long, kind: String = "PLUS", units: Double = 1.0, minutes: Int = 0, moment: Moment = Moment.QUICK) =
        LogEntry(itemId = 1, moment = moment, type = MediaType.MANGA, at = at, minutes = minutes, units = units, kind = kind)
    private fun noon(d: LocalDate) = d.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test fun onlyRealStepsCount() {
        assertTrue(Rituals.real(log(0)))
        assertTrue(Rituals.real(log(0, kind = "TIMER", units = 0.0, minutes = 5)))
        assertFalse(Rituals.real(log(0, kind = "FINISH")))
        assertFalse(Rituals.real(log(0, units = 0.0, minutes = 0)))
    }

    @Test fun gapDaysUsesTheLastRealLogOfThatMomentOnly() {
        val today = LocalDate.of(2026, 12, 10)
        val logs = listOf(log(noon(today.minusDays(4))), log(noon(today.minusDays(1)), kind = "FINISH"), log(noon(today), moment = Moment.DECK))
        assertEquals(4L, Rituals.gapDays(Moment.QUICK, logs, today, utc))
        assertNull(Rituals.gapDays(Moment.KOBO, logs, today, utc))
        assertTrue(Rituals.doneToday(Moment.DECK, logs, today, utc))
        assertFalse(Rituals.doneToday(Moment.QUICK, logs, today, utc))
    }
}

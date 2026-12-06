package com.hobbies.tracker.data

import com.hobbies.tracker.data.ScrollLearning.Answer
import com.hobbies.tracker.data.ScrollLearning.Outcome
import com.hobbies.tracker.data.ScrollLearning.Part
import com.hobbies.tracker.data.ScrollLearning.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * B23 (D78–D80): catch history, outcome attribution, stats and learning, on fixed UTC fixtures. Covers multiple catches,
 * no activity, overlapping windows, timer sessions, late-arriving (synced) logs, waiting windows, night catches, opt-out,
 * deletion, retention, the denominator and insufficient-data state, and the style choice.
 */
class ScrollLearningTest {
    private val min = 60_000L
    private val t0 = LocalDateTime.of(2026, 12, 2, 14, 0).toInstant(ZoneOffset.UTC).toEpochMilli() // Wed 14:00 UTC (afternoon)
    private val manga = 7L
    private val deck = 9L

    private fun catch(id: String, at: Long, style: Style = Style.MANGA, item: Long? = manga, moment: String? = "QUICK", night: Boolean = false) =
        Catch(id, at, "UTC", "com.instagram.android", ScrollLearning.CARD_OPEN, style.name, item, moment, night)

    private fun log(item: Long, at: Long, kind: String = "PLUS", minutes: Int = 6, moment: Moment = Moment.QUICK) =
        LogEntry(itemId = item, moment = moment, type = MediaType.MANGA, at = at, minutes = minutes, units = 1.0, kind = kind)

    private val late = t0 + 24 * 60 * min

    @Test fun noActivity_isNone_andWaitingUntilWindowEnds() {
        val c = catch("a", t0)
        assertEquals(Outcome.WAITING, ScrollLearning.outcomes(listOf(c), emptyList(), t0 + 5 * min)["a"])
        assertEquals(Outcome.NONE, ScrollLearning.outcomes(listOf(c), emptyList(), t0 + 15 * min)["a"])
    }

    @Test fun suggestedTitle_vs_anotherHobby_vs_outsideWindow() {
        val cs = listOf(catch("a", t0), catch("b", t0 + 60 * min), catch("c", t0 + 120 * min))
        val logs = listOf(
            log(manga, t0 + 4 * min),
            log(deck, t0 + 70 * min, moment = Moment.DECK),
            log(manga, t0 + 120 * min + 16 * min), // 16 minutes later: too late
        )
        val out = ScrollLearning.outcomes(cs, logs, late)
        assertEquals(Outcome.SUGGESTED, out["a"])
        assertEquals(Outcome.OTHER_HOBBY, out["b"])
        assertEquals(Outcome.NONE, out["c"])
    }

    @Test fun windowEdges_exactly15MinutesCounts_beforeThePopupDoesNot() {
        val c = catch("a", t0)
        assertEquals(Outcome.SUGGESTED, ScrollLearning.outcomes(listOf(c), listOf(log(manga, t0 + 15 * min)), late)["a"])
        assertEquals(Outcome.NONE, ScrollLearning.outcomes(listOf(c), listOf(log(manga, t0 - 1)), late)["a"])
    }

    @Test fun overlappingWindows_oneLogCountsForTheLatestCatchOnly() {
        val cs = listOf(catch("a", t0), catch("b", t0 + 5 * min))
        val out = ScrollLearning.outcomes(cs, listOf(log(manga, t0 + 8 * min)), late)
        assertEquals(Outcome.NONE, out["a"])
        assertEquals(Outcome.SUGGESTED, out["b"])
        // A log before the second catch still belongs to the first.
        val out2 = ScrollLearning.outcomes(cs, listOf(log(manga, t0 + 3 * min)), late)
        assertEquals(Outcome.SUGGESTED, out2["a"])
        assertEquals(Outcome.NONE, out2["b"])
    }

    @Test fun timerSession_countsWhenItsMinutesOverlapTheWindow() {
        val c = catch("a", t0)
        // Started 5 minutes after the pop-up, saved 40 minutes later (outside the window): still counts.
        val timer = log(manga, t0 + 45 * min, kind = "TIMER", minutes = 40)
        assertEquals(Outcome.SUGGESTED, ScrollLearning.outcomes(listOf(c), listOf(timer), late)["a"])
        // Ended before the pop-up: doesn't.
        val before = log(manga, t0 - min, kind = "TIMER", minutes = 30)
        assertEquals(Outcome.NONE, ScrollLearning.outcomes(listOf(c), listOf(before), late)["a"])
    }

    @Test fun finishCounts_unknownKindsDont() {
        val c = catch("a", t0)
        assertEquals(Outcome.SUGGESTED, ScrollLearning.outcomes(listOf(c), listOf(log(manga, t0 + min, kind = "FINISH")), late)["a"])
        // SYNC progress counts since review fix F01 (see f01_…); a kind the app doesn't know never counts.
        assertEquals(Outcome.NONE, ScrollLearning.outcomes(listOf(c), listOf(log(manga, t0 + min, kind = "NOTE")), late)["a"])
    }

    @Test fun lateArrivingSyncedLog_countsByItsOwnTime_andAnUndoneLogDisappears() {
        val c = catch("a", t0)
        // First seen without the log (integration delay), then the synced log arrives with its own time.
        assertEquals(Outcome.NONE, ScrollLearning.outcomes(listOf(c), emptyList(), t0 + 30 * min)["a"])
        assertEquals(Outcome.SUGGESTED, ScrollLearning.outcomes(listOf(c), listOf(log(manga, t0 + 10 * min)), t0 + 60 * min)["a"])
        // An undo removes the log: worked out again, the catch goes back to "none".
        assertEquals(Outcome.NONE, ScrollLearning.outcomes(listOf(c), emptyList(), t0 + 90 * min)["a"])
    }

    @Test fun momentMatch_whenNoTitleWasSuggested() {
        val c = catch("a", t0, style = Style.PHONE_DOWN, item = null, moment = "BEDTIME", night = true)
        val l = log(3L, t0 + 2 * min, moment = Moment.BEDTIME)
        assertEquals(Outcome.SUGGESTED, ScrollLearning.outcomes(listOf(c), listOf(l), late)["a"])
    }

    @Test fun record_dedupesById_andDoesNothingWhenLearningIsOff() {
        var f = CatchFile()
        f = ScrollLearning.record(f, catch("a", t0), t0)
        f = ScrollLearning.record(f, catch("a", t0), t0)
        assertEquals(1, f.records.size)
        val off = ScrollLearning.setLearn(f, false)
        assertEquals(1, ScrollLearning.record(off, catch("b", t0 + min), t0).records.size)
    }

    @Test fun answer_firstOneWins_unknownIdIgnored() {
        var f = ScrollLearning.record(CatchFile(), catch("a", t0), t0)
        f = ScrollLearning.answer(f, "a", Answer.HOBBY, t0 + 1000)
        f = ScrollLearning.answer(f, "a", Answer.SNOOZE, t0 + 2000)
        assertEquals("HOBBY", f.records[0].answer)
        assertEquals(t0 + 1000, f.records[0].answerAt)
        assertEquals(f, ScrollLearning.answer(f, "zzz", Answer.BACK, t0))
    }

    @Test fun retention_180DaysAndMaxRecords() {
        val day = 24 * 60 * min
        val old = catch("old", t0 - 181 * day)
        val keep = catch("keep", t0 - 179 * day)
        assertEquals(listOf("keep"), ScrollLearning.prune(listOf(old, keep), t0).map { it.id })
        val many = (0 until 2_050).map { catch("m$it", t0 - it * min) }
        val pruned = ScrollLearning.prune(many, t0)
        assertEquals(ScrollLearning.MAX_RECORDS, pruned.size)
        assertTrue(pruned.any { it.id == "m0" })
        assertFalse(pruned.any { it.id == "m2049" })
    }

    @Test fun deletion_clearsRecords_keepsTheSwitch() {
        val f = ScrollLearning.setLearn(ScrollLearning.record(CatchFile(), catch("a", t0), t0), false)
        val d = ScrollLearning.deleted(f)
        assertTrue(d.records.isEmpty())
        assertFalse(d.learn)
    }

    @Test fun summary_denominatorExcludesWaitingAndNight_insufficientBelowTen() {
        val cs = (0 until 6).map { catch("d$it", t0 + it * 30 * min) } +
            catch("w", late - 5 * min) +
            catch("n", t0 + 600 * min, style = Style.PHONE_DOWN, item = null, moment = "BEDTIME", night = true).copy(answer = "PHONE_DOWN")
        val logs = listOf(log(manga, t0 + min), log(manga, t0 + 30 * min + min), log(deck, t0 + 60 * min + 2 * min, moment = Moment.DECK))
        val s = ScrollLearning.summary(cs, logs, late, weekStart = t0 - 1)
        assertEquals(ScrollLearning.Rate(3, 6), s.all)
        assertEquals(2, s.suggestionFollowed)
        assertEquals(1, s.waiting)
        assertEquals(1, s.nightCatches)
        assertEquals(1, s.nightPhoneDown)
        assertFalse(s.enough)
        assertNull(s.bestPart)
        assertTrue(ScrollLearning.lines(s).first().startsWith("Not enough pop-ups yet (6 of 10)"))
    }

    @Test fun summary_withEnoughData_showsRateWithDenominatorAndBestPart() {
        val morning = LocalDateTime.of(2026, 12, 1, 9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val evening = LocalDateTime.of(2026, 12, 1, 19, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val cs = (0 until 6).map { catch("m$it", morning + it * 20 * min) } + (0 until 6).map { catch("e$it", evening + it * 20 * min) }
        val logs = (0 until 5).map { log(manga, evening + it * 20 * min + min) } + log(manga, morning + min)
        val s = ScrollLearning.summary(cs, logs, late, weekStart = 0)
        assertTrue(s.enough)
        assertEquals(ScrollLearning.Rate(6, 12), s.all)
        assertEquals(Part.EVENING, s.bestPart)
        val lines = ScrollLearning.lines(s)
        assertEquals("6 of 12 pop-ups were followed by a hobby within 15 minutes · 50 %", lines[0])
        assertTrue(lines.contains("Pop-ups work best in the evening."))
        assertTrue(lines.any { it.startsWith("Your manga: 6 of 12") })
    }

    @Test fun lines_emptyHistory() {
        val s = ScrollLearning.summary(emptyList(), emptyList(), t0, 0)
        assertTrue(ScrollLearning.lines(s).single().startsWith("No pop-ups remembered yet"))
    }

    @Test fun parts_ofDay() {
        assertEquals(Part.MORNING, Part.of(4))
        assertEquals(Part.MORNING, Part.of(11))
        assertEquals(Part.AFTERNOON, Part.of(12))
        assertEquals(Part.EVENING, Part.of(17))
        assertEquals(Part.EVENING, Part.of(2))
    }

    private fun choose(records: List<Catch>, logs: List<LogEntry>, roll: Double, hasManga: Boolean = true, bestDiffers: Boolean = true, learn: Boolean = true) =
        ScrollLearning.chooseStyle(records, logs, Part.AFTERNOON, hasManga, bestDiffers, learn, late, roll)

    @Test fun choose_defaults_offAndNoBest_andNoManga() {
        assertEquals(Style.MANGA, choose(emptyList(), emptyList(), 0.0, learn = false))
        assertEquals(Style.MANGA, choose(emptyList(), emptyList(), 0.0, bestDiffers = false))
        assertEquals(Style.BEST, choose(emptyList(), emptyList(), 0.9, hasManga = false))
        assertEquals(Style.NONE, choose(emptyList(), emptyList(), 0.9, hasManga = false, bestDiffers = false))
    }

    @Test fun choose_beforeEnoughData_mangaWithBestOneInFive() {
        assertEquals(Style.BEST, choose(emptyList(), emptyList(), 0.1))
        assertEquals(Style.MANGA, choose(emptyList(), emptyList(), 0.5))
    }

    /** n afternoon catches of [style], the first [worked] followed by the suggestion. */
    private fun history(style: Style, n: Int, worked: Int, start: Long): Pair<List<Catch>, List<LogEntry>> {
        val item = if (style == Style.BEST) deck else manga
        val cs = (0 until n).map { catch("${style.name}$it", start + it * 20 * min, style = style, item = item, moment = if (style == Style.BEST) "DECK" else "QUICK") }
        val logs = (0 until worked).map { log(item, start + it * 20 * min + min) }
        return cs to logs
    }

    @Test fun choose_prefersTheBetterStyle_andKeepsTryingTheOther() {
        val day = LocalDateTime.of(2026, 12, 1, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val (mc, ml) = history(Style.MANGA, 6, 1, day)
        val (bc, bl) = history(Style.BEST, 6, 4, day + 2 * 60 * min)
        val rec = mc + bc
        val logs = ml + bl
        assertEquals(Style.BEST, choose(rec, logs, 0.5))
        assertEquals(Style.BEST, choose(rec, logs, 0.79))
        assertEquals(Style.MANGA, choose(rec, logs, 0.85)) // not clearly better yet (fewer than 10 each): 1 in 5
    }

    @Test fun choose_clearlyBetter_nineInTen_tieKeepsManga() {
        val day = LocalDateTime.of(2026, 11, 30, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val (mc, ml) = history(Style.MANGA, 10, 7, day)
        val (bc, bl) = history(Style.BEST, 10, 2, day + 24 * 60 * min)
        assertEquals(Style.MANGA, choose(mc + bc, ml + bl, 0.85))
        assertEquals(Style.BEST, choose(mc + bc, ml + bl, 0.95))
        val (tc, tl) = history(Style.BEST, 10, 7, day + 24 * 60 * min)
        assertEquals(Style.MANGA, choose(mc + tc, ml + tl, 0.5))
    }

    @Test fun choose_onlyLearnsFromTheSamePartOfDay_andIgnoresNight() {
        val morning = LocalDateTime.of(2026, 12, 1, 8, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val (mc, ml) = history(Style.MANGA, 6, 0, morning)
        val (bc, bl) = history(Style.BEST, 6, 6, morning + 2 * 60 * min)
        // Morning data says nothing about the afternoon: still the default (manga, best 1 in 5).
        assertEquals(Style.MANGA, choose(mc + bc, ml + bl, 0.5))
        val nights = bc.map { it.copy(night = true) }
        assertEquals(Style.MANGA, ScrollLearning.chooseStyle(mc + nights, ml + bl, Part.MORNING, true, true, true, late, 0.5))
    }

    // ---- review fixes (B23-F01..F04) -------------------------------------------------------------------------

    @Test fun f01_genuineSyncLog_fromALinkedApp_counts() {
        val c = catch("a", t0)
        // A real linked-app report, made the way ProgressRules.sync makes it (kind SYNC, units moved forward).
        val sync = log(manga, t0 + 6 * min, kind = ProgressRules.KIND_SYNC, minutes = 0).copy(units = 2.0)
        assertEquals(Outcome.SUGGESTED, ScrollLearning.outcomes(listOf(c), listOf(sync), late)["a"])
        // A SYNC log for another title: another hobby.
        val other = log(deck, t0 + 6 * min, kind = ProgressRules.KIND_SYNC, minutes = 30, moment = Moment.DECK).copy(units = 0.0)
        assertEquals(Outcome.OTHER_HOBBY, ScrollLearning.outcomes(listOf(c), listOf(other), late)["a"])
        // A SYNC entry that moved nothing never counts.
        val empty = log(manga, t0 + 6 * min, kind = ProgressRules.KIND_SYNC, minutes = 0).copy(units = 0.0)
        assertEquals(Outcome.NONE, ScrollLearning.outcomes(listOf(c), listOf(empty), late)["a"])
        assertTrue(ScrollLearning.counts(sync))
        assertFalse(ScrollLearning.counts(empty))
    }

    @Test fun f02_retentionAppliesOnAccess_evenWithLearningOff() {
        val day = 24 * 60 * min
        val f = CatchFile(learn = false, records = listOf(catch("old", t0 - 200 * day), catch("new", t0 - day)))
        val fresh = ScrollLearning.fresh(f, t0)
        assertEquals(listOf("new"), fresh.records.map { it.id })
        assertFalse(fresh.learn)
        // Nothing to drop: the very same object (no needless write).
        assertTrue(ScrollLearning.fresh(fresh, t0) === fresh)
        // The summary of the fresh file never counts the expired one.
        assertEquals(1, ScrollLearning.summary(fresh.records, emptyList(), t0, 0).totalRecorded)
    }

    @Test fun f03_learningOff_winsEvenWithoutManga() {
        assertEquals(Style.NONE, choose(emptyList(), emptyList(), 0.0, hasManga = false, bestDiffers = true, learn = false))
        assertEquals(Style.NONE, choose(emptyList(), emptyList(), 0.99, hasManga = false, bestDiffers = true, learn = false))
        assertEquals(Style.MANGA, choose(emptyList(), emptyList(), 0.0, hasManga = true, bestDiffers = true, learn = false))
    }

    @Test fun f04_failedWrite_keepsThePreviousFile() {
        val dir = java.nio.file.Files.createTempDirectory("b23").toFile()
        val target = java.io.File(dir, "scroll_catches.json")
        assertTrue(com.hobbies.tracker.system.ScrollCatches.persist(target, "{\"v\":1}"))
        assertEquals("{\"v\":1}", target.readText())
        // Make the temporary file impossible to write (a folder in its place): the old file must stay as it was.
        java.io.File(target.path + ".tmp").mkdirs()
        assertFalse(com.hobbies.tracker.system.ScrollCatches.persist(target, "{\"v\":2}"))
        assertEquals("{\"v\":1}", target.readText())
        dir.deleteRecursively()
    }
}

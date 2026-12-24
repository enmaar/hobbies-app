package com.hobbies.tracker.data

import com.hobbies.tracker.data.ScrollDeal.Verdict
import com.hobbies.tracker.ui.ScrollCardLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Pop-up deal (D1000/D1001), swipe (D1002) and "done by" (D1003): the pure rules. */
class PopupDealTest {
    private val min = 60_000L
    private val t0 = LocalDateTime.of(2026, 12, 24, 14, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val manga = Item(id = 7, title = "Test Manga", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 731)
    private val game = Item(id = 8, title = "Test Game", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE)
    private val show = Item(id = 9, title = "Test Show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 2, episode = 3, episodeMinutes = 24)
    private val book = Item(id = 10, title = "Test Book", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.ACTIVE)
    private val ebook = Item(id = 11, title = "Test Ebook", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.ACTIVE)
    private val deal = ScrollDeal.Deal(manga.id, t0)

    private fun log(item: Long, at: Long, kind: String = "PLUS") =
        LogEntry(itemId = item, moment = Moment.QUICK, type = MediaType.MANGA, at = at, minutes = 6, units = 1.0, kind = kind)

    @Test fun noDeal_isNone() = assertEquals(Verdict.NONE, ScrollDeal.verdict(null, emptyList(), t0, false))

    @Test fun stepDone_grants_notDone_asks() {
        assertEquals(Verdict.ASK, ScrollDeal.verdict(deal, emptyList(), t0 + 10 * min, false))
        assertEquals(Verdict.GRANT, ScrollDeal.verdict(deal, listOf(log(manga.id, t0 + 8 * min)), t0 + 10 * min, false))
        // A timer session and a linked-app report count too; a log on another title or from before the deal doesn't.
        assertEquals(Verdict.GRANT, ScrollDeal.verdict(deal, listOf(log(manga.id, t0 + 8 * min, "TIMER")), t0 + 10 * min, false))
        assertEquals(Verdict.ASK, ScrollDeal.verdict(deal, listOf(log(game.id, t0 + 8 * min)), t0 + 10 * min, false))
        assertEquals(Verdict.ASK, ScrollDeal.verdict(deal, listOf(log(manga.id, t0 - min)), t0 + 10 * min, false))
        // A log dated in the future (clock moved) is not the step.
        assertEquals(Verdict.ASK, ScrollDeal.verdict(deal, listOf(log(manga.id, t0 + 30 * min)), t0 + 10 * min, false))
    }

    @Test fun neverAtNight_andExpires() {
        val done = listOf(log(manga.id, t0 + 8 * min))
        assertEquals(Verdict.DROP, ScrollDeal.verdict(deal, done, t0 + 10 * min, night = true))
        assertEquals(Verdict.DROP, ScrollDeal.verdict(deal, done, t0 + ScrollDeal.KEEP_MS + 1, false))
        assertEquals(Verdict.DROP, ScrollDeal.verdict(deal, done, t0 - min, false))
    }

    @Test fun freeTimeIsFiveMinutes() = assertEquals(5 * min, ScrollDeal.FREE_MS)

    @Test fun offeredForSmallSteps_neverAGame() {
        assertTrue(ScrollDeal.offered(manga)); assertTrue(ScrollDeal.offered(show)); assertTrue(ScrollDeal.offered(ebook))
        assertFalse(ScrollDeal.offered(game)); assertFalse(ScrollDeal.offered(null))
        assertEquals("1 chapter, then 5 min free", ScrollDeal.label(manga))
        assertEquals("1 episode, then 5 min free", ScrollDeal.label(show))
    }

    @Test fun dealAnswer_countsAsChoosingAHobby() {
        val c = Catch("a", t0 - min, "UTC", "app", ScrollLearning.CARD_OPEN, "MANGA", answer = ScrollLearning.Answer.DEAL.name)
        assertEquals("This week you chose a hobby 1 of 1 time", ScrollCardLook.weekLine(listOf(c), t0, null))
    }

    @Test fun swipeTitles_suggestionFirst_neverCarHiddenOffOrSetAside() {
        // A set-aside title is never ACTIVE (it sits ON_HOLD on a shelf), so eligibleActive leaves it out.
        val aside = game.copy(id = 12, moment = Moment.BIG_SCREEN, status = Status.ON_HOLD, shelf = Shelf.SOMEDAY)
        val all = listOf(book, show, game, manga, ebook, aside)
        val t = ScrollCardLook.swipeTitles(show, all, off = setOf(Moment.KOBO), hidden = emptySet())
        assertEquals(listOf(show.id, manga.id, game.id), t.map { it.id })
        assertEquals(listOf(manga.id, show.id), ScrollCardLook.swipeTitles(manga, all, setOf(Moment.KOBO), setOf(Moment.DECK)).map { it.id })
        assertEquals(listOf(manga.id), ScrollCardLook.swipeTitles(manga, listOf(manga), emptySet(), emptySet()).map { it.id })
        assertNull(ScrollCardLook.swipeHint(0, 1))
        assertEquals("Swipe for another · 2 of 3", ScrollCardLook.swipeHint(1, 3))
    }

    @Test fun doneBy_clockTime() {
        val z = ZoneOffset.UTC
        val at = LocalDateTime.of(2026, 12, 24, 22, 30).toInstant(z).toEpochMilli()
        assertEquals("Done by 22:54", ScrollCardLook.doneBy(show, at, z, true))
        assertEquals("Done by 22:36", ScrollCardLook.doneBy(manga, at, z, true))
        assertEquals("Done by 10:54 PM", ScrollCardLook.doneBy(show, at, z, false))
        assertNull(ScrollCardLook.doneBy(game, at, z, true))
    }
}

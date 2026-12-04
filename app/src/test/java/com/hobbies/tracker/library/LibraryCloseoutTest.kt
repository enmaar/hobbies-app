package com.hobbies.tracker.library

import com.hobbies.tracker.completion.FakeProgressStoreProxy
import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.PlaceRules
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B18 closeout (review 8.8/10): F01 moment changes keep shelves, F02 atomic favourites, F04 Someday/Abandoned not actionable. */
class LibraryCloseoutTest {
    private val t0 = 1_800_000_000_000L
    private fun item(id: Long, moment: Moment, status: Status, shelf: String? = null, order: Int = 0, type: MediaType = moment.defaultType) =
        Item(id, "Title $id", type, moment, status, queueOrder = order, addedAt = t0 + id, shelf = shelf)

    // ------------------------------------------------------------------ F01

    private val withPick = listOf(item(20, Moment.DECK, Status.ACTIVE), item(21, Moment.DECK, Status.UP_NEXT, order = 4))
    private val noPick = listOf(item(22, Moment.DECK, Status.UP_NEXT, order = 2))

    @Test fun f01SetAsideAndPausedTitlesKeepTheirPlaceInTheNewMoment() {
        val progress = item(1, Moment.CAR, Status.ON_HOLD).copy(hoursPlayed = 3.0, chapter = 7, rating = 4, favorite = true, startedAt = t0, lastActivityAt = t0 + 5)
        for ((shelf, place) in listOf(Shelf.SOMEDAY to Place.SOMEDAY, Shelf.ABANDONED to Place.ABANDONED, "" to Place.PAUSED, null to Place.PAUSED)) {
            val i = progress.copy(shelf = shelf)
            for (target in listOf(withPick, noPick)) {
                val moved = PlaceRules.changeMoment(i, Moment.DECK, target)
                assertEquals("$shelf into ${target.size}", place, moved.place)
                assertEquals(Status.ON_HOLD, moved.status)
                assertEquals(shelf, moved.shelf)
                assertEquals(Moment.DECK, moved.moment)
                assertEquals("type becomes one the moment allows", MediaType.GAME, moved.type)
                // Progress, history and personal fields untouched.
                assertEquals(i.copy(moment = moved.moment, type = moved.type, queueOrder = moved.queueOrder), moved)
            }
        }
    }

    @Test fun f01ActionableTitlesStillJoinTheNewMomentAsBefore() {
        val up = item(2, Moment.CAR, Status.UP_NEXT)
        assertEquals("no pick there: it becomes the pick", Status.ACTIVE, PlaceRules.changeMoment(up, Moment.DECK, noPick).status)
        val joined = PlaceRules.changeMoment(up, Moment.DECK, withPick)
        assertEquals(Status.UP_NEXT, joined.status); assertEquals("end of Up next", 5, joined.queueOrder)
        val active = item(3, Moment.CAR, Status.ACTIVE)
        assertEquals(Status.UP_NEXT, PlaceRules.changeMoment(active, Moment.DECK, withPick).status)
        val after = withPick.map { it } + PlaceRules.changeMoment(active, Moment.DECK, withPick)
        assertEquals("never two current picks", 1, after.count { it.status == Status.ACTIVE })
        val done = item(4, Moment.CAR, Status.FINISHED).copy(finishedAt = t0)
        assertEquals(Status.FINISHED, PlaceRules.changeMoment(done, Moment.DECK, noPick).status)
        assertEquals("same moment: unchanged", up, PlaceRules.changeMoment(up, Moment.CAR, withPick))
    }

    // ------------------------------------------------------------------ F02

    /** The Repository.toggleFavorite path: read and write inside ProgressOps.exclusive. */
    private suspend fun toggle(ops: ProgressOps, s: FakeProgressStoreProxy, id: Long) =
        ops.exclusive { s.item(id)?.let { s.update(PlaceRules.toggleFavorite(it)) } }

    @Test fun f02FavouriteTogglesNeverOverwriteProgressStatusOrHistory() = runBlocking {
        // A store that pauses inside every read, so unlocked read-then-write would interleave with the other writes.
        val s = object : FakeProgressStoreProxy(listOf(
            item(1, Moment.DECK, Status.ACTIVE),
            item(2, Moment.DECK, Status.UP_NEXT, order = 1),
            item(3, Moment.CAR, Status.ACTIVE),
        )) { override suspend fun item(id: Long): Item? { yield(); return super.item(id) } }
        val ops = ProgressOps(s) { t0 + 10_000_000 }
        val jobs = (0 until 40).flatMap { k ->
            listOf(
                launch { ops.plus(1, null, at = t0 + k * 10_000L) },
                launch { toggle(ops, s, 1) },
                launch { toggle(ops, s, 2) },
                launch { ops.exclusive { s.item(2)?.let { cur -> PlaceRules.move(listOf(cur), 2, if (cur.place == Place.SOMEDAY) Place.UP_NEXT else Place.SOMEDAY, t0).forEach { s.update(it) } } } },
                launch { toggle(ops, s, 3) },
            ) + if (k == 20) listOf(launch { ops.finish(3, t0) }) else emptyList()
        }
        jobs.joinAll()
        val one = s.items.getValue(1)
        assertEquals("all 40 +1s kept", 40.0, one.hoursPlayed, 0.0)
        assertEquals(40, s.logs.values.count { it.itemId == 1L })
        assertEquals("40 toggles: back to off (stored false)", false, one.favorite)
        assertEquals(Status.ACTIVE, one.status)
        val two = s.items.getValue(2)
        assertEquals("40 moves: back where it started", Place.UP_NEXT, two.place); assertEquals(false, two.favorite)
        val three = s.items.getValue(3)
        assertEquals("the finish survived every toggle", Status.FINISHED, three.status); assertEquals(false, three.favorite)
        assertEquals(1, s.logs.values.count { it.itemId == 3L && it.kind == "FINISH" })
    }

    // ------------------------------------------------------------------ F04

    @Test fun f04NoPlusOnSomedayOrAbandonedButPausedStillCounts() = runBlocking {
        val s = FakeProgressStore(listOf(
            item(1, Moment.QUICK, Status.ON_HOLD, Shelf.SOMEDAY),
            item(2, Moment.QUICK, Status.ON_HOLD, Shelf.ABANDONED),
            item(3, Moment.QUICK, Status.ON_HOLD, ""),
            item(4, Moment.QUICK, Status.ACTIVE, Shelf.SOMEDAY), // a stale shelf on a current pick doesn't count
        ))
        val ops = ProgressOps(s) { t0 }
        for (id in listOf(1L, 2L)) {
            assertTrue(s.items.getValue(id).setAside)
            val r = ops.plus(id, null) as ProgressOps.Result.Refused
            assertEquals(ProgressRules.Reason.SET_ASIDE, r.reason)
            assertEquals("+N refused too", ProgressRules.Reason.SET_ASIDE, (ops.plus(id, 3.0) as ProgressOps.Result.Refused).reason)
        }
        assertTrue("nothing logged", s.logs.isEmpty())
        assertEquals(0, s.items.getValue(1).chapter)
        assertTrue(ops.plus(3, null) is ProgressOps.Result.Done)
        assertTrue(ops.plus(4, null) is ProgressOps.Result.Done)
        assertFalse(s.items.getValue(4).setAside)
    }

    @Test fun f04CorrectionsRunningTimersAndADeliberateFinishStillWork() = runBlocking {
        val s = FakeProgressStore(listOf(item(1, Moment.DECK, Status.ON_HOLD, Shelf.ABANDONED), item(2, Moment.DECK, Status.UP_NEXT)))
        val ops = ProgressOps(s) { t0 }
        assertTrue("progress correction", ops.set(s.items.getValue(1).copy(hoursPlayed = 7.5)))
        assertEquals(7.5, s.items.getValue(1).hoursPlayed, 0.0)
        assertTrue("a timer that was already running saves its time", ops.timer(1, 30) is ProgressOps.Result.Done)
        assertEquals(30, s.logs.values.single().minutes)
        val r = ops.finish(1, t0) { ProgressRules.phonePromotesOnFinish(it) } as ProgressOps.Result.Done
        assertEquals(Status.FINISHED, s.items.getValue(1).status)
        assertNull("finishing a set-aside title promotes nothing (it was not the current pick)", r.next)
        assertEquals(Status.UP_NEXT, s.items.getValue(2).status)
    }

    @Test fun f04SomedayAndAbandonedStayOutOfSuggestionsAndPromotion() {
        val all = listOf(
            item(1, Moment.BEDTIME, Status.ACTIVE, type = MediaType.SERIES),
            item(2, Moment.BEDTIME, Status.ON_HOLD, Shelf.SOMEDAY, order = -5, type = MediaType.SERIES),
            item(3, Moment.BEDTIME, Status.ON_HOLD, Shelf.ABANDONED, order = -9, type = MediaType.SERIES),
        )
        assertNull(ProgressRules.nextAfterFinish(all[0], all, true, t0))
        assertNull(ProgressRules.nextAfterFinish(all[0], all, false, t0))
        assertNull(ProgressRules.promoteAfterRecap(all.drop(1), Moment.BEDTIME, t0))
        val withQueue = all + item(4, Moment.BEDTIME, Status.UP_NEXT, order = 3, type = MediaType.SERIES)
        assertEquals(4L, ProgressRules.nextAfterFinish(withQueue[0], withQueue, true, t0)?.id)
        assertEquals(4L, ProgressRules.promoteAfterRecap(withQueue.drop(1), Moment.BEDTIME, t0)?.id)
    }
}

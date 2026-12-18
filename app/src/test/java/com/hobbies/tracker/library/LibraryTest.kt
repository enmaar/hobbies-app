package com.hobbies.tracker.library

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.BackupRestoreTest
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.backup.RestoreEngine
import com.hobbies.tracker.backup.RestoreResult
import com.hobbies.tracker.cloud.CloudRows
import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LibraryQuery
import com.hobbies.tracker.data.LibraryQuery.Filter
import com.hobbies.tracker.data.LibraryQuery.Length
import com.hobbies.tracker.data.LibraryQuery.Sort
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.PlaceRules
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** B18: Library search, filters, sort, Someday / Paused / Abandoned, favourites, reorder, backup and sync of the new fields. Synthetic titles only. */
class LibraryTest {
    private val t0 = 1_800_000_000_000L
    private fun item(id: Long, title: String, moment: Moment, status: Status, type: MediaType = moment.defaultType, order: Int = 0, shelf: String? = null) =
        Item(id, title, type, moment, status, queueOrder = order, addedAt = t0 + id * 1000, shelf = shelf)

    /** One title per moment and place, across all six moments. */
    private fun library(): List<Item> = listOf(
        item(1, "Dungeon Book", Moment.CAR, Status.ACTIVE).copy(totalMinutes = 600, creator = "Test Author"),
        item(2, "Road Story", Moment.CAR, Status.UP_NEXT, order = 2).copy(totalChapters = 4),
        item(3, "Long Road", Moment.CAR, Status.UP_NEXT, order = 1).copy(totalMinutes = 3000),
        item(4, "Someday Saga", Moment.CAR, Status.ON_HOLD, shelf = Shelf.SOMEDAY),
        item(5, "Ippo Test", Moment.QUICK, Status.ACTIVE).copy(totalChapters = 1400, favorite = true),
        item(6, "Paused Manga", Moment.QUICK, Status.ON_HOLD),
        item(7, "Kobo Novel", Moment.KOBO, Status.FINISHED).copy(rating = 4, finishedAt = t0 + 50_000, totalMinutes = 420),
        item(8, "Pokémon Quest", Moment.DECK, Status.ACTIVE).copy(linkSource = "steam", favorite = true),
        item(9, "Dropped RPG", Moment.DECK, Status.ON_HOLD, shelf = Shelf.ABANDONED).copy(linkSource = "psn"),
        item(10, "Shelf Game", Moment.BIG_SCREEN, Status.UP_NEXT).copy(linkSource = "psn"),
        item(11, "Night Anime", Moment.BEDTIME, Status.ACTIVE, MediaType.ANIME).copy(seasonEpisodes = "12,12", episodeMinutes = 24, linkSource = "anilist"),
        item(12, "Finished Show", Moment.BEDTIME, Status.FINISHED, MediaType.SERIES).copy(rating = 5, finishedAt = t0 + 60_000, seasonEpisodes = "8", note = "Wonderful ending"),
    )
    private fun ids(l: List<Item>) = l.map { it.id }

    // ------------------------------------------------------------------ old statuses

    @Test fun oldStatusesMapWithoutAnyMigrationOfTheData() {
        assertEquals(Place.NOW, item(1, "a", Moment.CAR, Status.ACTIVE).place)
        assertEquals(Place.UP_NEXT, item(1, "a", Moment.CAR, Status.UP_NEXT).place)
        assertEquals(Place.FINISHED, item(1, "a", Moment.CAR, Status.FINISHED).place)
        assertEquals("an ON_HOLD title from before B18 (no shelf) is Paused", Place.PAUSED, item(1, "a", Moment.CAR, Status.ON_HOLD).place)
        assertEquals("a cleared shelf is Paused", Place.PAUSED, item(1, "a", Moment.CAR, Status.ON_HOLD, shelf = "").place)
        assertEquals(Place.SOMEDAY, item(1, "a", Moment.CAR, Status.ON_HOLD, shelf = Shelf.SOMEDAY).place)
        assertEquals(Place.ABANDONED, item(1, "a", Moment.CAR, Status.ON_HOLD, shelf = Shelf.ABANDONED).place)
        assertEquals("a shelf left over on a non-ON_HOLD title is ignored (web/Claude only know statuses)", Place.UP_NEXT, item(1, "a", Moment.CAR, Status.UP_NEXT, shelf = Shelf.SOMEDAY).place)
        assertEquals("an unknown shelf value from a newer client reads as Paused", Place.PAUSED, item(1, "a", Moment.CAR, Status.ON_HOLD, shelf = "LATER").place)
        assertFalse(item(1, "a", Moment.CAR, Status.ACTIVE).isFavorite)
    }

    @Test fun anOldTitleJsonReadsAndAnUntouchedTitleWritesExactlyAsBefore() {
        val old = """{"id":3,"title":"Old","type":"GAME","moment":"DECK","status":"ON_HOLD","queueOrder":0,"addedAt":1}"""
        val i = BackupFormat.json.decodeFromString(Item.serializer(), old)
        assertEquals(Place.PAUSED, i.place); assertNull(i.shelf); assertNull(i.favorite)
        val text = BackupFormat.json.encodeToString(Item.serializer(), i)
        assertFalse("no shelf key while never set (older seals unchanged)", text.contains("\"shelf\""))
        assertFalse(text.contains("\"favorite\""))
    }

    // ------------------------------------------------------------------ search

    @Test fun searchLooksThroughAllSixMomentsIgnoringCaseAndAccents() {
        val all = library()
        // Global: the selected moment is ignored while searching.
        assertEquals(listOf(8L), ids(LibraryQuery.apply(all, Filter(text = "pokemon", moment = Moment.CAR))))
        assertEquals(setOf(2L, 3L), ids(LibraryQuery.apply(all, Filter(text = "ROAD"))).toSet())
        assertEquals("creator", listOf(1L), ids(LibraryQuery.apply(all, Filter(text = "test author"))))
        assertEquals("note", listOf(12L), ids(LibraryQuery.apply(all, Filter(text = "wonderful"))))
        assertEquals("every word must match", listOf(3L), ids(LibraryQuery.apply(all, Filter(text = "long road"))))
        val hits = Moment.entries.map { m -> LibraryQuery.apply(all, Filter(text = all.first { it.moment == m }.title)).any { it.moment == m } }
        assertTrue("a title of every moment can be found", hits.all { it })
    }

    @Test fun emptyResultsSayWhy() {
        val all = library()
        val f = Filter(text = "zzz-nothing")
        assertTrue(LibraryQuery.apply(all, f).isEmpty())
        assertTrue(LibraryQuery.emptyText(f, false).contains("zzz-nothing"))
        assertTrue(LibraryQuery.emptyText(Filter(places = setOf(Place.SOMEDAY)), false).contains("Someday"))
        assertTrue(LibraryQuery.emptyText(Filter(), true).contains("Add a title"))
        assertTrue(LibraryQuery.apply(emptyList(), Filter(text = "x", types = setOf(MediaType.GAME))).isEmpty())
    }

    // ------------------------------------------------------------------ filters

    @Test fun placeFiltersKeepSomedayApartFromTheActionableQueue() {
        val all = library()
        val actionable = LibraryQuery.apply(all, Filter(moment = Moment.CAR, places = setOf(Place.NOW, Place.UP_NEXT)))
        assertEquals("now first, then Up next in queue order; no Someday", listOf(1L, 3L, 2L), ids(actionable))
        assertEquals(listOf(4L), ids(LibraryQuery.apply(all, Filter(places = setOf(Place.SOMEDAY)))))
        assertEquals(listOf(6L), ids(LibraryQuery.apply(all, Filter(places = setOf(Place.PAUSED)))))
        assertEquals(listOf(9L), ids(LibraryQuery.apply(all, Filter(places = setOf(Place.ABANDONED)))))
        assertEquals("Everything", all.size, LibraryQuery.apply(all, Filter()).size)
    }

    @Test fun filterCombinationsAreAndBetweenGroupsAndOrInside() {
        val all = library()
        assertEquals(setOf(8L, 9L, 10L), ids(LibraryQuery.apply(all, Filter(types = setOf(MediaType.GAME)))).toSet())
        assertEquals(setOf(9L, 10L), ids(LibraryQuery.apply(all, Filter(types = setOf(MediaType.GAME), platforms = setOf("PlayStation")))).toSet())
        assertEquals(listOf(10L), ids(LibraryQuery.apply(all, Filter(types = setOf(MediaType.GAME), platforms = setOf("PlayStation"), places = setOf(Place.UP_NEXT)))))
        assertEquals(setOf(5L, 8L), ids(LibraryQuery.apply(all, Filter(favoritesOnly = true))).toSet())
        assertEquals(listOf(8L), ids(LibraryQuery.apply(all, Filter(favoritesOnly = true, types = setOf(MediaType.GAME, MediaType.ANIME)))))
        assertEquals("OR inside a group", setOf(8L, 9L, 10L, 11L), ids(LibraryQuery.apply(all, Filter(types = setOf(MediaType.GAME, MediaType.ANIME)))).toSet())
        assertTrue(LibraryQuery.apply(all, Filter(types = setOf(MediaType.EBOOK), places = setOf(Place.NOW))).isEmpty())
        assertEquals(5, Filter(places = setOf(Place.NOW), types = setOf(MediaType.GAME), lengths = setOf(Length.LONG), platforms = setOf("Steam"), favoritesOnly = true).count)
    }

    @Test fun lengthAndPlatformComeFromExistingData() {
        val all = library().associateBy { it.id }
        assertEquals("audiobook 600 min", Length.MEDIUM, LibraryQuery.length(all.getValue(1)))
        assertEquals("4 chapters × 30 min", Length.SHORT, LibraryQuery.length(all.getValue(2)))
        assertEquals("3000 min", Length.LONG, LibraryQuery.length(all.getValue(3)))
        assertEquals("1400 manga chapters × 6 min", Length.LONG, LibraryQuery.length(all.getValue(5)))
        assertEquals("24 episodes × 24 min", Length.MEDIUM, LibraryQuery.length(all.getValue(11)))
        assertEquals("games have no length yet (B20)", Length.UNKNOWN, LibraryQuery.length(all.getValue(8)))
        assertEquals(setOf(3L, 5L), ids(LibraryQuery.apply(library(), Filter(lengths = setOf(Length.LONG)))).toSet())
        assertEquals("Steam", LibraryQuery.platform(all.getValue(8)))
        assertEquals(LibraryQuery.NOT_LINKED, LibraryQuery.platform(all.getValue(1)))
        assertEquals("Not linked is listed last", LibraryQuery.NOT_LINKED, LibraryQuery.platforms(library()).last())
    }

    // ------------------------------------------------------------------ sort

    @Test fun everySortIsStableAndComplete() {
        val all = library()
        for (s in Sort.entries) {
            val out = LibraryQuery.apply(all, Filter(sort = s))
            assertEquals("$s keeps every title once", all.map { it.id }.sorted(), out.map { it.id }.sorted())
            assertEquals("$s is deterministic", ids(out), ids(LibraryQuery.apply(all.reversed(), Filter(sort = s))))
        }
        assertEquals("Dropped RPG", LibraryQuery.apply(all, Filter(sort = Sort.TITLE)).first().title)
        assertEquals(listOf(12L, 7L), ids(LibraryQuery.apply(all, Filter(sort = Sort.RATING))).take(2))
        assertEquals("shortest first, unknown last", 2L, LibraryQuery.apply(all, Filter(sort = Sort.LENGTH)).first().id)
        assertEquals(Length.UNKNOWN, LibraryQuery.length(LibraryQuery.apply(all, Filter(sort = Sort.LENGTH)).last()))
        assertEquals("newest added first", 12L, LibraryQuery.apply(all, Filter(sort = Sort.ADDED)).first().id)
        val smart = LibraryQuery.apply(all, Filter(sort = Sort.SMART)).map { it.place }
        assertEquals("smart: places in order", smart.sortedBy { it.ordinal }, smart)
    }

    @Test fun aLargeLibraryIsFilteredQuickly() {
        val big = (1L..6000L).map { n ->
            val m = Moment.entries[(n % 6).toInt()]
            val st = Status.entries[(n % 4).toInt()]
            item(n, "Title $n ${if (n % 97 == 0L) "Needle" else ""}", m, st, order = n.toInt(), shelf = if (st == Status.ON_HOLD && n % 3 == 0L) Shelf.SOMEDAY else null)
                .copy(favorite = if (n % 10 == 0L) true else null, totalChapters = (n % 50).toInt())
        }
        val start = System.nanoTime()
        repeat(20) {
            LibraryQuery.apply(big, Filter(text = "needle"))
            LibraryQuery.apply(big, Filter(places = setOf(Place.SOMEDAY), sort = Sort.TITLE))
            LibraryQuery.apply(big, Filter(favoritesOnly = true, lengths = setOf(Length.SHORT), sort = Sort.LENGTH))
        }
        val ms = (System.nanoTime() - start) / 1_000_000 / 20
        assertTrue("one round of three queries over 6000 titles took $ms ms", ms < 1500)
        assertEquals(6000 / 97, LibraryQuery.apply(big, Filter(text = "needle")).size)
    }

    // ------------------------------------------------------------------ moves, one current pick, queue

    @Test fun somedayMovesToTheEndOfUpNextInOneTapAndClearsItsShelf() {
        val car = library().filter { it.moment == Moment.CAR }
        val ch = PlaceRules.move(car, 4, Place.UP_NEXT, t0)
        assertEquals(1, ch.size)
        assertEquals(Status.UP_NEXT, ch[0].status)
        assertEquals("cleared, not null, so it syncs", "", ch[0].shelf)
        assertEquals("end of the queue", 3, ch[0].queueOrder)
        assertEquals("front with top", 0, PlaceRules.move(car, 4, Place.UP_NEXT, t0, top = true)[0].queueOrder)
        assertTrue("moving to the same place changes nothing", PlaceRules.move(car, 4, Place.SOMEDAY, t0).isEmpty())
        assertTrue("finishing has its own path", PlaceRules.move(car, 4, Place.FINISHED, t0).isEmpty())
    }

    @Test fun startingFromSomedayKeepsOneCurrentPickPerMoment() {
        val car = library().filter { it.moment == Moment.CAR }
        val ch = PlaceRules.move(car, 4, Place.NOW, t0).associateBy { it.id }
        val after = car.map { ch[it.id] ?: it }
        assertEquals(listOf(4L), after.filter { it.status == Status.ACTIVE }.map { it.id })
        assertEquals("old pick goes to the front of Up next", Status.UP_NEXT, after.first { it.id == 1L }.status)
        assertTrue(after.first { it.id == 1L }.queueOrder < after.filter { it.status == Status.UP_NEXT && it.id != 1L }.minOf { it.queueOrder })
        assertEquals(t0, after.first { it.id == 4L }.startedAt)
    }

    @Test fun pausedAndAbandonedAreDistinctAndKeepProgress() {
        val deck = listOf(item(1, "Boss", Moment.DECK, Status.ACTIVE).copy(hoursPlayed = 12.5, percent = 40, rating = 3))
        val abandoned = PlaceRules.move(deck, 1, Place.ABANDONED, t0).single()
        assertEquals(Place.ABANDONED, abandoned.place)
        assertEquals(12.5, abandoned.hoursPlayed, 0.0); assertEquals(40, abandoned.percent); assertEquals(3, abandoned.rating)
        val paused = PlaceRules.move(listOf(abandoned), 1, Place.PAUSED, t0).single()
        assertEquals(Place.PAUSED, paused.place); assertEquals("", paused.shelf)
        val untouched = item(2, "x", Moment.DECK, Status.ACTIVE)
        assertNull("pausing a title that never had a shelf keeps it unset", PlaceRules.move(listOf(untouched), 2, Place.PAUSED, t0).single().shelf)
    }

    @Test fun reorderGivesTheQueueTheDraggedOrderAndIgnoresStrangers() {
        val queue = listOf(item(1, "a", Moment.CAR, Status.UP_NEXT, order = 0), item(2, "b", Moment.CAR, Status.UP_NEXT, order = 1), item(3, "c", Moment.CAR, Status.UP_NEXT, order = 2))
        val ch = PlaceRules.reorder(queue, listOf(3, 1, 2, 99))
        val after = queue.map { q -> ch.firstOrNull { it.id == q.id } ?: q }.sortedBy { it.queueOrder }
        assertEquals(listOf(3L, 1L, 2L), after.map { it.id })
        assertTrue("nothing changes for the same order", PlaceRules.reorder(queue, listOf(1, 2, 3)).isEmpty())
        val partial = PlaceRules.reorder(queue, listOf(2))
        val after2 = queue.map { q -> partial.firstOrNull { it.id == q.id } ?: q }.sortedBy { it.queueOrder }
        assertEquals("titles missing from the drag keep their order after it", listOf(2L, 1L, 3L), after2.map { it.id })
    }

    @Test fun theQueueCanBeReorderedOnlyWhenShownAloneInQueueOrder() {
        assertTrue(Filter(moment = Moment.CAR, places = setOf(Place.NOW, Place.UP_NEXT)).canReorder)
        assertFalse("all moments", Filter(places = setOf(Place.UP_NEXT)).canReorder)
        assertFalse("search", Filter(text = "a", moment = Moment.CAR, places = setOf(Place.UP_NEXT)).canReorder)
        assertFalse("sorted", Filter(moment = Moment.CAR, places = setOf(Place.UP_NEXT), sort = Sort.TITLE).canReorder)
        assertFalse("filtered", Filter(moment = Moment.CAR, places = setOf(Place.UP_NEXT), favoritesOnly = true).canReorder)
        assertFalse("someday", Filter(moment = Moment.CAR, places = setOf(Place.SOMEDAY)).canReorder)
    }

    @Test fun finishingNeverPromotesASomedayOrAbandonedTitle() = runBlocking {
        val s = FakeProgressStore(listOf(
            item(1, "Current", Moment.DECK, Status.ACTIVE),
            item(2, "Someday", Moment.DECK, Status.ON_HOLD, shelf = Shelf.SOMEDAY),
            item(3, "Dropped", Moment.DECK, Status.ON_HOLD, shelf = Shelf.ABANDONED),
        ))
        val r = ProgressOps(s) { t0 }.finish(1, t0) { ProgressRules.phonePromotesOnFinish(it) } as ProgressOps.Result.Done
        assertNull(r.next)
        assertEquals(Place.SOMEDAY, s.items.getValue(2).place)
        assertEquals(Place.ABANDONED, s.items.getValue(3).place)
        assertTrue(s.items.values.none { it.status == Status.ACTIVE })
    }

    @Test fun favouriteToggleStoresFalseOnTheWayBack() {
        val i = item(1, "a", Moment.CAR, Status.UP_NEXT)
        val on = PlaceRules.toggleFavorite(i); assertEquals(true, on.favorite)
        val off = PlaceRules.toggleFavorite(on); assertEquals(false, off.favorite); assertFalse(off.isFavorite)
    }

    // ------------------------------------------------------------------ sync and backup of the new fields

    @Test fun shelfAndFavouriteTravelAsKnownFieldsOnline() {
        val i = item(4, "Someday Saga", Moment.CAR, Status.ON_HOLD, shelf = Shelf.SOMEDAY).copy(favorite = true)
        val row = CloudRows.item(i)
        assertEquals(JsonPrimitive("SOMEDAY"), row["shelf"]); assertEquals(JsonPrimitive(true), row["favorite"])
        val back = CloudRows.itemOf(row, 4)!!
        assertEquals(i, back); assertNull("never in extra", back.extra)
        val plain = CloudRows.item(item(5, "Plain", Moment.CAR, Status.ON_HOLD))
        assertFalse("not written while never set", "shelf" in plain || "favorite" in plain)
        // Leaving Someday (shelf "") and un-favouriting (false) are real changes that a merge write sends.
        val left = CloudRows.item(i.copy(status = Status.UP_NEXT, shelf = "", favorite = false))
        val changed = CloudRows.changed(left, row, skipProgress = true)
        assertEquals(JsonPrimitive(""), changed["shelf"]); assertEquals(JsonPrimitive(false), changed["favorite"])
        // A newer online row with these fields, rebased on a phone edit, keeps them.
        val rebased = CloudRows.rebase(CloudRows.item(i.copy(title = "Renamed")), row, row)
        assertEquals("Renamed", rebased.jsonObject["title"]!!.let { (it as JsonPrimitive).content })
        assertEquals(JsonPrimitive("SOMEDAY"), rebased["shelf"])
    }

    private val dir = Files.createTempDirectory("b18").toFile()
    private var tick = 0L
    private fun engine(s: BackupRestoreTest.FakeStores) = RestoreEngine(s, dir, true, "test", clock = { t0 + tick++ })

    @Test fun backupsAreFormat8AndRestoreShelvesAndFavouritesExactly() = runBlocking {
        val lib = library()
        val text = BackupFormat.encode(engine(BackupRestoreTest.FakeStores(lib, emptyList(), PortableSettings(), RpgState())).snapshot())
        assertEquals(33, BackupFormat.decode(text).version) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17; P5-01: 16; P4-14b: 15; B22: format 11 (tags); P4-03: 12; P4-07: 13; P4-12a: 14
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        val target = BackupRestoreTest.FakeStores()
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertEquals(lib.map { it.id to it.place }, target.items.sortedBy { it.id }.map { it.id to it.place })
        assertEquals(lib.map { it.id to it.isFavorite }, target.items.sortedBy { it.id }.map { it.id to it.isFavorite })
        assertTrue("an app from before B18 refuses the file before changing anything", BackupCheck.inspect(text, true, current = 7) is Inspection.Problem)
    }

    @Test fun olderBackupsStillRestoreAndTheirOnHoldTitlesArePaused() = runBlocking {
        val old = listOf(item(1, "Held", Moment.DECK, Status.ON_HOLD), item(2, "Now", Moment.DECK, Status.ACTIVE))
        val v8 = engine(BackupRestoreTest.FakeStores(old, emptyList(), PortableSettings(), RpgState())).snapshot()
        for (v in listOf(7, 6, 5)) {
            val file = BackupFormat.encode(BackupFormat.seal(v8.copy(version = v, checksum = null)))
            assertFalse(file.contains("\"shelf\""))
            val ok = BackupCheck.inspect(file, true) as Inspection.Ok
            val target = BackupRestoreTest.FakeStores()
            assertTrue("v$v", engine(target).restore(ok.data) is RestoreResult.Restored)
            assertEquals("v$v", Place.PAUSED, target.items.first { it.id == 1L }.place)
        }
    }
}

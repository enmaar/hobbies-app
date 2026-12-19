package com.hobbies.tracker.backup

import com.hobbies.tracker.cloud.CloudRows
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LibraryQuery
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.Tags
import com.hobbies.tracker.data.UiPrefs
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** B22 (D74/D77): tags on titles — spelling, Library filter, backup format 11, online rows, and the opt-out setting. */
class TagsTest {
    private fun manga(id: Long, tags: String? = null, status: Status = Status.ACTIVE) =
        Item(id, "Manga $id", MediaType.MANGA, Moment.QUICK, status, chapter = 3, tags = tags, addedAt = 1_700_000_000_000L + id)

    // ------------------------------------------------------------------ spelling

    @Test fun tagsAreTrimmedLowercasedDedupedAndLimited() {
        assertEquals(listOf("cozy", "comfort rewatch"), Tags.parse(" Cozy ,comfort   Rewatch,cozy,, "))
        assertEquals("cozy,intense", Tags.encode(listOf("Cozy", "INTENSE", "cozy", " ")))
        assertEquals("a b", Tags.normalize("a,b"))
        assertEquals(Tags.MAX_LEN, Tags.normalize("x".repeat(40)).length)
        assertEquals(Tags.MAX, Tags.parse((1..20).joinToString(",") { "t$it" }).size)
        assertTrue(Tags.parse(null).isEmpty()); assertTrue(Tags.parse("").isEmpty())
        assertEquals("Comfort rewatch", Tags.label("comfort rewatch"))
    }

    @Test fun toggleAddsAndRemoves_andClearingStoresEmptyTextOnlyWhenTagsWereSet() {
        val plain = manga(1)
        assertEquals(plain, Tags.withTags(plain, emptyList())) // never set, nothing written
        val tagged = Tags.toggle(plain, "Cozy")
        assertEquals("cozy", tagged.tags)
        assertEquals("cozy,funny", Tags.toggle(tagged, "funny").tags)
        val cleared = Tags.toggle(tagged, "cozy")
        assertEquals("", cleared.tags) // the removal travels
        assertEquals(plain, Tags.toggle(plain, "  "))
        // A full title takes no ninth tag.
        val full = Tags.withTags(plain, (1..8).map { "t$it" })
        assertEquals(8, Tags.parse(Tags.toggle(full, "ninth").tags).size)
    }

    @Test fun tagsInUseAreMostUsedFirst() {
        val all = listOf(manga(1, "cozy,intense"), manga(2, "cozy"), manga(3, "funny"), manga(4, ""))
        assertEquals(listOf("cozy", "funny", "intense"), Tags.inUse(all))
    }

    // ------------------------------------------------------------------ Library filter and search

    @Test fun libraryFiltersByAnyChosenTag_andSearchFindsTags() {
        val all = listOf(manga(1, "cozy"), manga(2, "intense"), manga(3, null), manga(4, "cozy,funny"))
        assertEquals(setOf(1L, 4L), LibraryQuery.apply(all, LibraryQuery.Filter(tags = setOf("cozy"))).map { it.id }.toSet())
        assertEquals(setOf(1L, 2L, 4L), LibraryQuery.apply(all, LibraryQuery.Filter(tags = setOf("cozy", "intense"))).map { it.id }.toSet())
        assertEquals(setOf(4L), LibraryQuery.apply(all, LibraryQuery.Filter(text = "funny")).map { it.id }.toSet())
        assertEquals(1, LibraryQuery.Filter(tags = setOf("cozy")).count)
        assertFalse(LibraryQuery.Filter(moment = Moment.QUICK, places = setOf(com.hobbies.tracker.data.Place.UP_NEXT), tags = setOf("cozy")).canReorder)
    }

    // ------------------------------------------------------------------ saved data

    @Test fun aTitleWithoutTagsIsWrittenExactlyAsBefore() {
        val j = BackupFormat.json
        val plain = manga(1)
        assertFalse(j.encodeToString(Item.serializer(), plain).contains("\"tags\""))
        val tagged = plain.copy(tags = "cozy,comfort rewatch")
        assertEquals(tagged, j.decodeFromString(Item.serializer(), j.encodeToString(Item.serializer(), tagged)))
        val cleared = plain.copy(tags = "")
        assertTrue(j.encodeToString(Item.serializer(), cleared).contains("\"tags\""))
    }

    @Test fun theOnlineRowKeepsTagsAsAKnownField_andAClearedValueTravels() {
        val i = manga(1, "cozy")
        val back = CloudRows.itemOf(CloudRows.item(i), 1)!!
        assertEquals("cozy", back.tags)
        assertNull("a known field, never kept as unknown extra", back.extra)
        assertEquals("", CloudRows.itemOf(CloudRows.item(i.copy(tags = "")), 1)!!.tags)
        // A row from the web or Claude without the field leaves tags unknown (null).
        assertNull(CloudRows.itemOf(CloudRows.item(manga(2)), 2)!!.tags)
    }

    @Test fun aRowWhoseTagsAreNotTextStaysReadable_andKeepsThemUnchanged() {
        // Found by the existing B04b round-trip test: another client could write "tags" as a list. The title must still
        // be read (never skipped), its tags stay unknown here, and the list goes back online exactly as it came.
        val online = CloudRows.json.parseToJsonElement(CloudRows.item(manga(1)).toString().dropLast(1) + ""","tags":["a","b"]}""")
        val i = CloudRows.itemOf(online, 1)!!
        assertNull(i.tags)
        assertTrue(i.extra!!.contains("tags"))
        assertTrue(CloudRows.same(online, CloudRows.item(i)))
    }

    private val dir = Files.createTempDirectory("b22").toFile()
    private var tick = 0L
    private fun engine(s: BackupRestoreTest.FakeStores) = RestoreEngine(s, dir, true, "test", clock = { 1_800_000_000_000L + tick++ })

    @Test fun backupFormat11RoundTripKeepsTags_andAnOlderAppRefusesIt() = runBlocking {
        val items = listOf(manga(1, "cozy,funny"), manga(2), manga(3, ""))
        val logs = listOf(LogEntry(1, 1, Moment.QUICK, MediaType.MANGA, 1_700_000_000_000L, 6, 1.0, "PLUS"))
        val phone = BackupRestoreTest.FakeStores(items, logs, PortableSettings(dailyGoal = 2), RpgState())
        val text = BackupFormat.encode(engine(phone).snapshot())
        assertEquals(33, BackupFormat.decode(text).version) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17; P5-01: 16; P4-14b: 15; P4-03: format 12; P4-07: 13; P4-12a: 14
        val asB21App = BackupCheck.inspect(text, true, current = 10)
        assertTrue(asB21App is Inspection.Problem)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        val target = BackupRestoreTest.FakeStores()
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertEquals(items.map { it.id to it.tags }, target.items.sortedBy { it.id }.map { it.id to it.tags })
    }

    @Test fun olderFormatsStillRestore_andTheirSealsAreUnchangedWithoutTags() = runBlocking {
        val phone = BackupRestoreTest.FakeStores(listOf(manga(1), manga(2, status = Status.UP_NEXT)), emptyList(), PortableSettings(dailyGoal = 2), RpgState())
        val v11 = engine(phone).snapshot()
        assertFalse(BackupFormat.encode(v11).contains("\"tags\""))
        for (old in listOf(10, 9, 8)) {
            val file = BackupFormat.encode(BackupFormat.seal(v11.copy(version = old, checksum = null)))
            val ok = BackupCheck.inspect(file, true, current = old) as Inspection.Ok
            val target = BackupRestoreTest.FakeStores()
            assertTrue("v$old", engine(target).restore(ok.data) is RestoreResult.Restored)
            assertTrue("v$old", target.items.all { it.tags == null })
        }
    }

    // ------------------------------------------------------------------ opt-out setting (D76)

    @Test fun smartWhatNowIsOnByDefault_leftOutOfTheBackupWhileOn_andSyncsAsItsOwnField() {
        assertTrue(UiPrefs().smartWhatNow)
        assertEquals("{}", UiPrefs.encode(UiPrefs()))
        val off = UiPrefs(smartWhatNow = false)
        assertFalse(UiPrefs.decode(UiPrefs.encode(off)).smartWhatNow)
        val row = kotlinx.serialization.json.JsonObject(UiPrefs.toSyncFields(off))
        assertEquals(JsonPrimitive(false), row["ui.smartWhatNow"])
        assertFalse(UiPrefs.fromSyncFields(row, UiPrefs()).smartWhatNow)
        // A row from before B22 (no such field) leaves the phone's choice alone.
        val older = kotlinx.serialization.json.JsonObject(UiPrefs.toSyncFields(UiPrefs()) - "ui.smartWhatNow")
        assertFalse(UiPrefs.fromSyncFields(older, off).smartWhatNow)
    }
}

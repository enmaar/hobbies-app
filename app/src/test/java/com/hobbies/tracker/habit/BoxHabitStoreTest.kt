package com.hobbies.tracker.habit

import com.hobbies.tracker.privatebox.BoxContents
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.FakeWrapper
import com.hobbies.tracker.privatebox.MemRows
import com.hobbies.tracker.privatebox.PrivateClaim
import com.hobbies.tracker.privatebox.PrivateRecord
import com.hobbies.tracker.prayer.PrayerHabit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** P4-15 (D161): habit marks and private rewards in the P4-12b box: paid once, undo, restore-safe, all-or-nothing. */
class BoxHabitStoreTest {
    private lateinit var tmp: File
    private var now = 1_000_000L
    private val d = LocalDate.of(2026, 3, 10)

    @Before fun setUp() { tmp = Files.createTempDirectory("p415").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    inner class Phone(name: String) {
        val rows = MemRows()
        val root = File(tmp, name).apply { mkdirs() }
        val engine = BoxEngine(rows, root, FakeWrapper(), "test", clock = { now }, freeBytes = { 10L shl 30 })
        val store = BoxHabitStore(engine) { now }
        fun on(): BoxEngine.NewKey = runBlocking {
            val n = engine.beginSetup()
            assertTrue(engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
            n
        }
        fun view() = runBlocking { store.view()!! }
    }

    @Test fun nothingIsWrittenWhileTheBoxIsOff() = runBlocking {
        val p = Phone("a")
        assertNull(p.store.view())
        assertEquals("BOX-OFF", p.store.mark("prayer", d, "asr", "UTC", 8, null).code)
        assertTrue(p.rows.records.isEmpty() && p.rows.claims.isEmpty())
    }

    @Test fun aMarkPaysOnceAndUndoStopsCounting() = runBlocking {
        val p = Phone("a"); p.on()
        assertTrue(p.store.mark("prayer", d, "asr", "UTC", 8, p.view().gen).ok)
        // Two quick taps and a parallel tap: still one record, one claim.
        listOf(async { p.store.mark("prayer", d, "asr", "UTC", 8, null) }, async { p.store.mark("prayer", d, "asr", "UTC", 8, null) }).awaitAll()
        assertEquals(1, p.rows.records.size); assertEquals(1, p.rows.claims.size)
        assertEquals(8L, p.view().privateXp)
        now += 1000
        assertTrue(p.store.unmark("prayer", d, "asr", null).ok)
        assertEquals(0L, p.view().privateXp)
        assertFalse(p.view().marks.values.single().live)
        assertEquals(1, p.rows.claims.size) // the claim stays
        // Marking again revives the same record and counts the same claim again; a new rate never touches it.
        now += 1000
        assertTrue(p.store.mark("prayer", d, "asr", "UTC", 5, null).ok)
        assertEquals(8L, p.view().privateXp)
        assertEquals(1, p.rows.records.size); assertEquals(1, p.rows.claims.size)
        assertEquals(1_000_000L, p.rows.records.values.single().createdAt)
        // A second slot pays at its own (new) rate.
        assertTrue(p.store.mark("prayer", d, "isha", "UTC", 5, null).ok)
        assertEquals(13L, p.view().privateXp)
    }

    @Test fun recordAndClaimAreOneTransaction() = runBlocking {
        val p = Phone("a"); p.on()
        p.rows.failNextApply = true
        assertEquals("BOX-E10", p.store.mark("prayer", d, "asr", "UTC", 8, null).code)
        assertTrue(p.rows.records.isEmpty()); assertTrue(p.rows.claims.isEmpty())
        assertTrue(p.store.mark("prayer", d, "asr", "UTC", 8, null).ok)
        assertEquals(1, p.rows.claims.size)
    }

    @Test fun aTapStartedBeforeARestoreIsDropped() = runBlocking {
        val a = Phone("a"); a.on()
        a.store.mark("prayer", d, "dhuhr", "UTC", 8, null)
        assertTrue(a.engine.writeCopies(null, true).ok)
        val bytes = File(a.engine.copiesDir, a.engine.pointerForSnapshot()!!.name).readBytes()
        val seen = a.view().gen
        a.store.mark("prayer", d, "asr", "UTC", 8, seen)
        val ready = a.engine.prepare(bytes, null) as BoxEngine.Prep.Ready
        assertTrue(a.engine.commit(ready.prepared).ok)
        // The screen still holds the old generation: refused, nothing written.
        assertEquals("BOX-E46", a.store.mark("prayer", d, "maghrib", "UTC", 8, seen).code)
        assertEquals(setOf("dhuhr"), a.view().marks.values.filter { it.live }.map { it.slot }.toSet())
        // Restore = the copy's records exactly, claims UNION: the asr claim stays and can never pay again.
        assertEquals(2, a.rows.claims.size)
        assertEquals(8L, a.view().privateXp)
        assertTrue(a.store.mark("prayer", d, "asr", "UTC", 8, a.view().gen).ok)
        assertEquals(2, a.rows.claims.size)
        assertEquals(16L, a.view().privateXp)
    }

    @Test fun milestonesAndLevelCardsAreRecordedOnce() = runBlocking {
        val p = Phone("a"); p.on()
        assertTrue(p.store.record("prayer", listOf("slots-10", "slots-10"), listOf(6, 7)).ok)
        assertTrue(p.store.record("prayer", listOf("slots-10", "days-7"), listOf(7)).ok)
        val v = p.view()
        assertEquals(setOf("slots-10", "days-7"), v.unlocked("prayer"))
        assertEquals(listOf(6, 7), v.levelCards(PrayerHabit.ID))
        assertTrue(p.rows.claims.keys.containsAll(listOf("habit:prayer:level:6", "habit:prayer:level:7")))
        assertEquals(0L, v.privateXp)
        assertTrue(p.rows.claims.values.all { it.amount == 0L })
    }

    @Test fun repairPaysALiveMarkWithoutAClaimOnce() = runBlocking {
        val p = Phone("a"); p.on()
        val id = HabitIds.eventId("prayer", d, "asr")
        val body = Json.encodeToString(MarkBody.serializer(), MarkBody("prayer", d.toString(), "asr", now, "UTC"))
        assertTrue(p.engine.putRecord(PrivateRecord(HabitIds.recordId(id), HabitIds.KIND_MARK, now, now, false, body)).ok)
        assertEquals(0L, p.view().privateXp)
        p.store.repair { if (it == PrayerHabit.ID) PrayerHabit.XP else null }
        p.store.repair { if (it == PrayerHabit.ID) PrayerHabit.XP else null }
        assertEquals(1, p.rows.claims.size)
        assertEquals(8L, p.view().privateXp)
    }

    @Test fun strayRecordsDoNotCount() = runBlocking {
        val p = Phone("a"); p.on()
        // A mark body under a record id that isn't derived from its event: ignored.
        val body = Json.encodeToString(MarkBody.serializer(), MarkBody("prayer", d.toString(), "asr", now, "UTC"))
        p.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), HabitIds.KIND_MARK, now, now, false, body))
        p.engine.addClaim(PrivateClaim(HabitIds.eventId("prayer", d, "asr"), now, 8))
        assertTrue(p.view().marks.isEmpty())
        assertEquals(0L, p.view().privateXp)
    }

    @Test fun settingsAreSavedAndChecked() = runBlocking {
        val p = Phone("a"); p.on()
        val s = PrayerHabit.Settings(on = true).withSetup(PrayerHabit.Setup(lat = 51.5, lng = -0.1), d)
        val body = Json { encodeDefaults = true }.encodeToString(PrayerHabit.Settings.serializer(), s)
        assertTrue(p.store.saveSettings("prayer", body, null).ok)
        assertEquals(body, p.view().settings["prayer"])
        assertEquals("BOX-E43", p.store.saveSettings("fitness", body, null).code)
        assertEquals(1, p.rows.records.size)
    }

    @Test fun deleteTombstonesEverythingButKeepsClaims() = runBlocking {
        val p = Phone("a"); p.on()
        p.store.mark("prayer", d, "asr", "UTC", 8, null)
        p.store.mark("other", d, "gym", "UTC", 3, null)
        p.store.saveSettings("prayer", """{"habit":"prayer","on":true}""", null)
        p.store.record("prayer", listOf("slots-10"), emptyList())
        assertTrue(p.store.deleteHabit("prayer", p.view().gen).ok)
        val v = p.view()
        assertTrue(v.live("prayer").isEmpty()); assertNull(v.settings["prayer"])
        assertEquals(1, v.live("other").size)
        assertEquals(3L, v.privateXp)
        assertEquals(3, p.rows.claims.size)
        // Nothing about the deleted marks or settings is left in their records.
        val dead = p.rows.records.values.filter { it.deleted }
        assertEquals(2, dead.size); assertTrue(dead.all { it.body == "{}" })
        assertEquals(1, p.engine.safetyDir.listFiles()!!.size)
        // Marking the same event again never pays a second time.
        p.store.mark("prayer", d, "asr", "UTC", 8, null)
        assertEquals(3, p.rows.claims.size); assertEquals(11L, p.view().privateXp)
    }

    @Test fun theBoxHasATotalSizeLimit() = runBlocking {
        val p = Phone("a"); p.on()
        val big = "x".repeat(60 * 1024)
        var last = "OK"
        repeat(200) { i ->
            if (last == "OK") last = p.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.big", 1, 1, false, "{\"b\":\"$i$big\"}")).code
        }
        assertEquals("BOX-E45", last)
        assertTrue(BoxContents.encode(p.rows.content()).size <= BoxContents.MAX_TOTAL)
    }
}

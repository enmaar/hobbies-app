package com.hobbies.tracker.habit

import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.prayer.PrayerHabit
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.FakeWrapper
import com.hobbies.tracker.privatebox.MemRows
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * P4-15 (D161 option R, design §3.7, the C04 adversary test on the JVM): one scripted hobby history runs three times:
 * (1) prayer off (no box at all), (2) prayer on with no marks, (3) prayer on with many marks, unmarks, milestones and
 * private level cards at varied times. Everything the hero pipeline produces that can leave the phone or be seen by
 * an observer (reward rounds and their events = notifications/recaps, the hero row and its summary sent online, the hero
 * screen's saved values, the game backup's hero part, crash text) must be IDENTICAL in all three runs. Only the Hero
 * SCREEN's display bar and the box itself may differ. The box pointer in a game backup is normalised: it is the P4-12b
 * pointer (random container hash, padded size), present whenever the box is on, and never goes online.
 */
class P415NonInterferenceTest {
    private lateinit var tmp: File
    private lateinit var oldZone: TimeZone
    private val t0 = 1_767_225_600_000L // 2026-01-01 00:00 UTC
    private val hour = 3_600_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Before fun setUp() { tmp = Files.createTempDirectory("p415-ni").toFile(); oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun tearDown() { tmp.deleteRecursively(); TimeZone.setDefault(oldZone) }

    private enum class Mode { OFF, ON_EMPTY, ON_MANY }

    private class Run(val outputs: List<String>, val privateXp: Long, val shownLevels: List<Int>)

    private fun run(mode: Mode): Run = runBlocking {
        var now = t0
        // The box has its own clock: private taps happen at other moments than hobby steps (never moving the hobby clock).
        var pnow = t0
        val engine = BoxEngine(MemRows(), File(tmp, mode.name).apply { mkdirs() }, FakeWrapper(), "test", clock = { pnow }, freeBytes = { 10L shl 30 })
        val store = BoxHabitStore(engine) { pnow }
        if (mode != Mode.OFF) {
            val n = engine.beginSetup()
            assertTrue(engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
            val s = PrayerHabit.Settings(on = true).withSetup(PrayerHabit.Setup(lat = 51.5, lng = -0.1), LocalDate.of(2026, 1, 1))
            assertTrue(store.saveSettings(PrayerHabit.ID, Json { encodeDefaults = true }.encodeToString(PrayerHabit.Settings.serializer(), s), null).ok)
        }
        var items = listOf(
            Item(1, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, totalChapters = 500, addedAt = t0),
            Item(2, "Test Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, addedAt = t0),
        )
        var logs = emptyList<LogEntry>()
        var hero = RpgState(heroClass = "MONK", startedAt = t0, seed = 9_007_199_254_740_993L, gold = 900)
        val out = mutableListOf<String>()
        val shown = mutableListOf<Int>()
        var privateXp = 0L
        fun cloud(h: RpgState): String {
            val base = json.encodeToJsonElement(RpgState.serializer(), h.copy(pending = emptyList())) as JsonObject
            return JsonObject(base + ("summary" to buildJsonObject { put("gold", h.gold); put("level", Rpg.levelFor(0)) })).toString()
        }
        for (k in 1..120) {
            val id = if (k % 3 == 0) 2L else 1L
            items = items.map { if (it.id == id) it.copy(chapter = it.chapter + (if (id == 1L) 1 else 0), hoursPlayed = it.hoursPlayed + (if (id == 2L) 1.0 else 0.0)) else it }
            logs = logs + LogEntry(k.toLong(), id, if (id == 1L) Moment.QUICK else Moment.DECK, if (id == 1L) MediaType.MANGA else MediaType.GAME, now, if (id == 1L) 6 else 60, 1.0, "PLUS")
            // Private activity between hobby steps, at varied times (only in run 3).
            if (mode == Mode.ON_MANY) {
                pnow = now + (k % 13) * 60_000L
                val date = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
                for (slot in PrayerHabit.PRAYERS.take(1 + k % 5)) assertTrue(store.mark(PrayerHabit.ID, date, slot, "UTC", PrayerHabit.XP, null).ok)
                if (k % 7 == 0) store.unmark(PrayerHabit.ID, date, PrayerHabit.PRAYERS[0], null)
                if (k % 11 == 0) store.mark(PrayerHabit.ID, date, PrayerHabit.PRAYERS[0], "UTC", PrayerHabit.XP, null)
                val v = store.view()!!
                val st = HabitStats.of(v.live(PrayerHabit.ID), { PrayerHabit.PRAYERS.toSet() }, date)
                store.record(PrayerHabit.ID, HabitStats.reached(st).map { it.id }, emptyList())
            }
            val (h, ev) = RewardRound.prepare(hero, Snapshot(items, logs), emptySet(), true, now)
            val paid = RewardRound.pay(h.state, ev, now, false) { _, _ -> null }
            hero = paid.state.copy(lastLevel = h.level)
            out += "events:" + ev.map { it.id }.sorted().joinToString(",")
            out += "cloud:" + cloud(hero)
            val screen = Rpg.hero(Snapshot(items, logs), hero, emptySet(), true, now, ZoneId.of("UTC"))
            out += "hero:${screen.level}:${screen.xp}:${screen.state.gold}:${screen.skillPoints}:${screen.armor}:${screen.titleText}:" +
                "${screen.streak}:${screen.hp}:${screen.homeDamaged}:${screen.dayDone}:${screen.freezesLeft}:${screen.xpGap}"
            // The game backup's hero part. (Its `extras.privateBox` pointer is the P4-12b one: it exists whenever the box is
            // on, says nothing about the contents, and is checked to hold only {boxId, keyId, run, sha256}.)
            out += "backup:" + json.encodeToString(RpgState.serializer(), hero)
            if (mode != Mode.OFF && k % 20 == 0) {
                assertTrue(engine.writeCopies(null, true).ok) // a backup run
                assertEquals(setOf("boxId", "keyId", "run", "sha256"),
                    (BackupFormat.privateBoxExtras(engine.pointerForSnapshot()).getValue(BackupFormat.EXTRA_PRIVATE_BOX) as JsonObject).keys)
            }
            out += "crash:" + CrashLog.entryText("2026 · v1", "hero screen", "java.lang.IllegalStateException: x\n\tat com.hobbies.tracker.rpg.Rpg.hero(RpgEngine.kt:1)")
            // What the Hero SCREEN shows (allowed to differ): the combined bar.
            privateXp = store.view()?.privateXp ?: 0L
            val bar = HeroDisplay.combined(screen.xp, privateXp.toInt(), Rpg::xpFor)
            shown += bar.level
            if (mode == Mode.ON_MANY && bar.level > screen.level) store.record(PrayerHabit.ID, emptyList(), HeroDisplay.privateLevels(screen.level, bar.level).toList())
            now += 5 * hour
        }
        Run(out, privateXp, shown)
    }

    @Test fun theHeroAndEverythingThatLeavesThePhoneIsTheSameInAllThreeRuns() {
        val off = run(Mode.OFF)
        val empty = run(Mode.ON_EMPTY)
        val many = run(Mode.ON_MANY)
        assertEquals(off.outputs.size, many.outputs.size)
        off.outputs.indices.forEach { i ->
            assertEquals("step $i (prayer on, no marks)", off.outputs[i], empty.outputs[i])
            assertEquals("step $i (prayer on, many marks)", off.outputs[i], many.outputs[i])
        }
        // The private part really was there and really showed on the Hero screen only.
        assertTrue(many.privateXp > 0)
        assertEquals(0L, empty.privateXp)
        assertEquals(off.shownLevels, empty.shownLevels)
        assertTrue(many.shownLevels.zip(off.shownLevels).any { (a, b) -> a > b })
    }
}

package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.GameMaster
import com.hobbies.tracker.rpg.NextReward
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * P7-06 C1 (plan §3.3, AC 3, 6, 9): the today row is built from one hero, one snapshot, one `now` and one zone with the
 * phone's own functions; it is never ahead of the rewards and the same inputs give the same row. Synthetic data only.
 */
class P706TodayTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L
    private val zone: ZoneId = ZoneId.of("UTC")

    inner class Sim(items: List<Item>, var st: RpgState, var now: Long = t0) {
        val items = items.toMutableList()
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L
        fun date(t: Long = now): LocalDate = java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        fun raw() = Snapshot(items.toList(), logs.toList(), true, 0, emptySet(), asOf = date())
        /** What the phone's screens compute (Repository.snapshotNow + Rpg.hero). */
        fun screens() = Rpg.hero(Rpg.streakView(raw(), st, true, now, zone).let { it.copy(asOf = it.dayClock.gameDay(now)) }, st, emptySet(), true, now, zone)
        fun process(firstTime: Boolean = false) {
            val (h, ev) = RewardRound.prepare(st, Rpg.streakView(raw(), st, true, now, zone), emptySet(), true, now, zone)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            st = s
        }
        fun log(id: Long, minutes: Int = 30, at: Long = now) {
            val i = items.first { it.id == id }
            logs += LogEntry(nextLog++, id, i.moment, i.type, at, minutes, 1.0, "PLUS")
        }
        fun today(pinned: String? = null, at: Long = now) = HeroToday.content(st, raw(), HeroToday.Inputs(emptySet(), true, pinned, emptySet(), at, zone))
    }

    private fun manga(id: Long = 1) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 5000, addedAt = t0 - 60 * day)
    private fun game(id: Long = 2) = Item(id, "Test Game $id", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = 0.0, addedAt = t0 - 60 * day)
    private fun sim() = Sim(listOf(manga(), game()), RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 3 * day, seed = 4242L, gold = 0))
        .also { it.process(firstTime = true); it.process() }

    private fun sec(c: JsonObject, name: String) = c["sec"]!!.jsonObject[name]!!.jsonObject

    @Test fun ac3_rowReadsBackStrict_andEqualsTheScreensModels() {
        val s = sim()
        s.log(1); s.log(2, minutes = 45); s.process()
        val c = s.today()
        assertNotNull(c)
        val w = HeroToday.wrap(c!!, 3, "ep", null)
        val r = HeroToday.read(w)
        assertNotNull(r)
        assertEquals(HeroToday.VERSIONS.keys - setOf(HeroToday.NEXT, HeroToday.GM), r!!.sections.keys - setOf(HeroToday.NEXT, HeroToday.GM))
        assertTrue(r.hidden.isEmpty())
        val h = s.screens()
        val n = sec(c, HeroToday.NUMBERS)
        assertEquals(h.level, n["level"]!!.jsonPrimitive.int)
        assertEquals(h.xp, n["xp"]!!.jsonPrimitive.int)
        assertEquals(h.hp, n["hp"]!!.jsonPrimitive.int)
        assertEquals(h.maxHp, n["maxHp"]!!.jsonPrimitive.int)
        assertEquals(h.xpForNext - h.xpThisLevel, n["xpToNextLevel"]!!.jsonPrimitive.int)
        assertEquals(h.clock.gameDay(s.now).toString(), c["day"]!!.jsonPrimitive.content)
        // The bar and the game master line are the screens' own picks (GM with calm off, no story).
        val bar = NextReward.pick(NextReward.candidates(h), null)
        assertEquals(bar?.key, c["sec"]!!.jsonObject[HeroToday.NEXT]?.jsonObject?.get("key")?.jsonPrimitive?.content)
        val gm = GameMaster.shown(GameMaster.input(h, story = null, calm = false))
        assertEquals(gm?.line, c["sec"]!!.jsonObject[HeroToday.GM]?.jsonObject?.get("line")?.jsonPrimitive?.content)
        // Quest progress matches the screens' quests (non-skipped ones).
        val qs = sec(c, HeroToday.PROGRESS)["quests"] as JsonArray
        assertEquals(h.quests.filter { !it.skipped }.map { it.id }, qs.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test fun ac1_sameInputs_sameRow_andALaterClockTheSameDayChangesNothing() {
        val s = sim()
        s.log(1); s.process()
        val a = s.today()!!
        assertEquals(a, s.today())
        assertEquals(a, s.today(at = s.now + 3 * hour))
        assertEquals(HeroToday.fingerprint(a), HeroToday.fingerprint(s.today(at = s.now + 5 * hour)!!))
    }

    @Test fun ac1_aNewGameDay_changesTheDay() {
        val s = sim()
        s.log(1); s.process()
        val a = s.today()!!
        s.now += day; s.process()
        val b = s.today()!!
        assertNotEquals(a["day"], b["day"])
    }

    @Test fun ac3_unpaid_noRow_untilTheRoundPaid() {
        val s = sim()
        s.log(1); s.log(2)
        assertNull("a session the round hasn't paid yet: no today row", s.today())
        s.process()
        assertNotNull(s.today())
    }

    @Test fun noClass_noRow() {
        val s = sim()
        s.st = s.st.copy(heroClass = null)
        assertNull(s.today())
    }

    @Test fun ac6_neverListedKeys_absent() {
        val s = sim()
        s.log(1); s.process()
        val w = HeroToday.wrap(s.today()!!, 1, null, null)
        val keys = mutableSetOf<String>()
        fun walk(e: JsonElement) { when (e) { is JsonObject -> e.forEach { (k, v) -> keys += k; walk(v) }; is JsonArray -> e.forEach { walk(it) }; else -> {} } }
        walk(w)
        assertTrue((keys intersect HeroViewSections.NEVER_KEYS).toString(), (keys intersect HeroViewSections.NEVER_KEYS).isEmpty())
        assertFalse(w.toString().contains("4242"))
    }

    @Test fun reader_refusesTopLevelChanges_hidesBadSections() {
        val s = sim()
        s.log(1); s.process()
        val w = HeroToday.wrap(s.today()!!, 1, "e", 5)
        assertNotNull(HeroToday.read(w))
        assertNull(HeroToday.read(JsonObject(w + ("extra" to JsonPrimitive(1)))))
        assertNull(HeroToday.read(JsonObject(w + ("v" to JsonPrimitive(2)))))
        assertNull(HeroToday.read(JsonObject(w + ("day" to JsonPrimitive("2026-13-40")))))
        assertNull(HeroToday.read(JsonObject(w + ("heroGen" to JsonPrimitive(-1)))))
        val sec = w["sec"]!!.jsonObject
        val badNumbers = JsonObject(sec + (HeroToday.NUMBERS to JsonObject(sec[HeroToday.NUMBERS]!!.jsonObject + ("level" to JsonPrimitive("x")))))
        val r = HeroToday.read(JsonObject(w + ("sec" to badNumbers)))!!
        assertTrue(HeroToday.NUMBERS in r.hidden)
        assertFalse(HeroToday.NUMBERS in r.sections)
        val unknown = HeroToday.read(JsonObject(w + ("sec" to JsonObject(sec + ("later" to JsonObject(mapOf("v" to JsonPrimitive(1))))))))!!
        assertFalse("later" in unknown.sections)
        assertFalse("later" in unknown.hidden)
    }

    @Test fun freshness_isTheViewsRule_plusTheDay() {
        val s = sim()
        s.log(1); s.process()
        val c = s.today()!!
        val d = c["day"]!!.jsonPrimitive.content
        // Sent with the hero (heroRev null): fresh when written after the hero row.
        assertTrue(HeroToday.shown(10, 11, HeroToday.wrap(c, 2, "e", null), 2, "e", d) is HeroToday.Shown.Fresh)
        assertTrue(HeroToday.shown(10, 9, HeroToday.wrap(c, 2, "e", null), 2, "e", d) is HeroToday.Shown.No)
        // Sent alone: names the hero row's rev.
        assertTrue(HeroToday.shown(10, 30, HeroToday.wrap(c, 2, "e", 10), 2, "e", d) is HeroToday.Shown.Fresh)
        assertTrue(HeroToday.shown(12, 30, HeroToday.wrap(c, 2, "e", 10), 2, "e", d) is HeroToday.Shown.No)
        // Another generation or history: not shown.
        assertTrue(HeroToday.shown(10, 11, HeroToday.wrap(c, 1, "e", null), 2, "e", d) is HeroToday.Shown.No)
        assertTrue(HeroToday.shown(10, 11, HeroToday.wrap(c, 2, "x", null), 2, "e", d) is HeroToday.Shown.No)
        // Another day: greyed.
        assertTrue(HeroToday.shown(10, 11, HeroToday.wrap(c, 2, "e", null), 2, "e", "2099-01-01") is HeroToday.Shown.OtherDay)
        assertTrue(HeroToday.shown(null, 11, HeroToday.wrap(c, 2, "e", null), 2, "e", d) is HeroToday.Shown.No)
    }

    @Test fun ac6_pureSources_noClockNoZoneDefaultNoCalmNoPrivateTypes() {
        val dir = listOf(File("src/main/java/com/hobbies/tracker/cloud"), File("app/src/main/java/com/hobbies/tracker/cloud")).first { it.exists() }
        listOf("HeroToday.kt", "HeroViewSections.kt", "RowSpec.kt", "HeroView.kt").forEach { f ->
            val src = File(dir, f).readText()
            // The private package names are put together here so this test file itself names none (boundary script).
            val pkgs = listOf("prayer", "fitness", "privatebox", "habit", "story").map { "com.hobbies.tracker" + "." + it }
            (listOf("currentTimeMillis", "systemDefault", "QuietHours", "Motion", "Bedtime") + pkgs).forEach {
                assertFalse("$f mentions $it", src.contains(it))
            }
        }
    }
}

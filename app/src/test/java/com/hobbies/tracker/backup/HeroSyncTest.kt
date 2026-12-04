package com.hobbies.tracker.backup

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Surprises
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

/**
 * B04b #21–#23: the hero travels through the online profile as ONE object (RpgStore.cloudJson → the `rpg/hero` row →
 * RpgStore.replaceFromCloud), exactly like a backup: claimed reward ids, gold, stickers, freezes, stable XP/quest/pity/
 * Undo records and zone history always come from the same moment, never merged field by field. Encoded and decoded
 * here with the same JSON settings as RpgStore (which needs a phone), on a synthetic hero that has played for a while.
 */
class HeroSyncTest {
    private var oldZone: TimeZone? = null
    @Before fun setUp() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun tearDown() { oldZone?.let { TimeZone.setDefault(it) } }

    private val t0 = 1_796_040_000_000L
    private val hour = 3_600_000L
    /** RpgStore's JSON settings. */
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private class Save(var items: List<Item>, var logs: List<LogEntry>, var hero: RpgState)

    private fun played(n: Int): Save {
        val items = listOf(
            Item(1, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, totalChapters = 500, addedAt = t0),
            Item(2, "Test Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, addedAt = t0),
        )
        val s = Save(items, emptyList(), RpgState(heroClass = "MONK", startedAt = t0, seed = 9_007_199_254_740_993L, gold = 900))
        var now = t0
        fun round() {
            val (h, ev) = RewardRound.prepare(s.hero, Snapshot(s.items, s.logs), emptySet(), true, now)
            s.hero = RewardRound.pay(h.state, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
        }
        round()
        s.hero = RewardRound.buyFreeze(s.hero, now)!!
        for (k in 1..n) {
            val id = if (k % 3 == 0) 2L else 1L
            s.items = s.items.map { if (it.id == id) it.copy(chapter = it.chapter + (if (id == 1L) 1 else 0), hoursPlayed = it.hoursPlayed + (if (id == 2L) 1.0 else 0.0)) else it }
            s.logs = s.logs + LogEntry(k.toLong(), id, if (id == 1L) Moment.QUICK else Moment.DECK, if (id == 1L) MediaType.MANGA else MediaType.GAME, now, if (id == 1L) 6 else 60, 1.0, "PLUS")
            round()
            now += 5 * hour
        }
        return s
    }

    /** What the phone sends (cloudJson: the state without its display queue, plus a summary for the web and Claude). */
    private fun cloud(h: RpgState): JsonObject {
        val base = json.encodeToJsonElement(RpgState.serializer(), h.copy(pending = emptyList())) as JsonObject
        return JsonObject(base + ("summary" to buildJsonObject { put("gold", h.gold); put("level", 99) }))
    }
    /** What a recovering phone keeps (replaceFromCloud: the summary is ignored, the rest replaces the hero exactly). */
    private fun fromCloud(o: JsonObject): RpgState = json.decodeFromJsonElement(RpgState.serializer(), JsonObject(o - "summary"))

    private fun unpaid(s: Save, now: Long) = RewardRound.prepare(s.hero, Snapshot(s.items, s.logs), emptySet(), true, now).second.map { it.id }

    @Test fun b04b_21_23_theHeroTravelsWholeAndExact() {
        val phone = played(40)
        val text = cloud(phone.hero).toString()
        assertTrue("64-bit seed digit for digit", text.contains("\"seed\":9007199254740993"))
        val back = fromCloud(Json.parseToJsonElement(text) as JsonObject)
        assertEquals("claims, gold, stickers, freezes, stable records, zones: all exact", phone.hero.copy(pending = emptyList()), back)
        assertTrue(phone.hero.claimed.isNotEmpty())
    }

    @Test fun b04b_22_aRecoveredPhonePaysNothingTwice() {
        val online = played(40)
        // A new phone recovers the online profile: its titles, sessions and hero.
        val recovered = Save(online.items, online.logs, fromCloud(cloud(online.hero)))
        val later = online.logs.maxOf { it.at } + hour
        val owed = unpaid(recovered, later)
        assertTrue("nothing paid again after recovery: $owed", owed.none { Surprises.isSurprise(it) || it.startsWith("drop:") || it.startsWith("level:") || it.startsWith("comp:") })
        assertEquals(online.hero.gold, recovered.hero.gold)
        assertEquals(online.hero.claimed, recovered.hero.claimed)
    }

    @Test fun b04b_21_claimsAndBalancesAreNeverMixedFromTwoMoments() {
        // This phone is further along than the online hero (more claims, more gold). Recovering the online profile
        // takes the online hero as a whole: its claims WITH its gold and stickers, never this phone's claims with the
        // online gold (that would hide rewards) nor the online claims with this phone's gold (that would pay twice).
        val online = played(20)
        val here = played(40)
        assertNotEquals(online.hero.claimed, here.hero.claimed)
        val taken = fromCloud(cloud(online.hero))
        assertEquals(online.hero.claimed, taken.claimed)
        assertEquals(online.hero.gold, taken.gold)
        assertEquals(online.hero.stickers, taken.stickers)
        assertEquals(online.hero.stable, taken.stable)
        // And the sessions that came with it: everything the online history earned is already claimed, so the next
        // reward round only pays what really happens next (no gap, no double pay).
        val owed = unpaid(Save(online.items, online.logs, taken), online.logs.maxOf { it.at } + hour)
        assertTrue("$owed", owed.none { Surprises.isSurprise(it) || it.startsWith("drop:") || it.startsWith("level:") })
    }
}

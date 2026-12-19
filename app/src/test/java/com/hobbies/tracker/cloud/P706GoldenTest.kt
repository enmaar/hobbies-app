package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * P7-06 C1 (plan §4 C1, AC 4, 9, 11): golden display rows in `test-fixtures/p7-06/` for the web and Claude reader ports
 * (C2, C4): the rich invented hero row with its exact view, a today row worked out by the phone's own functions, and
 * reader cases with the phone's verdict. Synthetic data only. Regenerate with `P706_REGEN=1` (then review the diff).
 */
class P706GoldenTest {
    private val pretty = Json { prettyPrint = true }
    private val dir = listOf(File("../test-fixtures/p7-06"), File("test-fixtures/p7-06")).first { it.parentFile.isDirectory }

    private fun check(name: String, e: JsonElement) {
        val text = pretty.encodeToString(JsonElement.serializer(), e) + "\n"
        val f = File(dir, name)
        if (System.getenv("P706_REGEN") == "1") { dir.mkdirs(); f.writeText(text) }
        assertTrue("$f missing: run with P706_REGEN=1", f.exists())
        assertEquals("$name differs from the golden file (P706_REGEN=1 to rewrite, then review)", f.readText(), text)
    }

    private fun todayContent(): JsonObject {
        val zone = ZoneId.of("UTC")
        val t0 = 1_796_040_000_000L
        val day = 86_400_000L
        var items = listOf(
            Item(1, "Golden Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 500, addedAt = t0 - 60 * day),
            Item(2, "Golden Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = 0.0, addedAt = t0 - 60 * day))
        val logs = mutableListOf<LogEntry>()
        var st = RpgState(heroClass = "MONK", name = "Golden", startedAt = t0 - 60_000, seed = 4242L, gold = 0)
        fun raw() = Snapshot(items, logs.toList(), true, 0, emptySet(), asOf = LocalDate.of(2026, 11, 30))
        fun round(now: Long, first: Boolean) {
            val (h, ev) = RewardRound.prepare(st, Rpg.streakView(raw(), st, true, now, zone), emptySet(), true, now, zone)
            st = RewardRound.pay(h.state, ev, now, first) { _, _ -> null }.state.copy(lastLevel = h.level)
        }
        round(t0, true); round(t0, false)
        logs += LogEntry(1, 1, Moment.QUICK, MediaType.MANGA, t0 + 600_000, 30, 3.0, "PLUS")
        logs += LogEntry(2, 2, Moment.DECK, MediaType.GAME, t0 + 1_200_000, 45, 0.75, "PLUS")
        // The titles' progress moves with the sessions (XP comes from progress, like on the phone).
        items = listOf(items[0].copy(chapter = 3), items[1].copy(hoursPlayed = 0.75))
        val now = t0 + 3_600_000
        round(now, false)
        return HeroToday.content(st, raw(), HeroToday.Inputs(emptySet(), true, null, emptySet(), now, zone))!!
    }

    @Test fun goldenRows() {
        val row = P706ViewTest.row(P706ViewTest.richState())
        val view = HeroView.build(row, 3, "golden-epoch", heroRev = 41)
        check("view-rich.json", buildJsonObject { put("heroRow", row); put("heroGen", 3); put("epoch", "golden-epoch"); put("heroRev", 41); put("view", view) })
        check("today.json", HeroToday.wrap(todayContent(), 3, "golden-epoch", 41))
    }

    /** Reader cases: a row and what the phone's strict reader makes of it (refused whole / shown / hidden sections). */
    @Test fun goldenReaderCases() {
        val view = HeroView.build(P706ViewTest.row(P706ViewTest.richState()), 3, "golden-epoch", heroRev = 41)
        val today = HeroToday.wrap(todayContent(), 3, "golden-epoch", 41)
        fun with(o: JsonObject, k: String, v: JsonElement) = JsonObject(o + (k to v))
        fun secWith(o: JsonObject, name: String, v: JsonElement) = with(o, "sec", JsonObject(o["sec"]!!.jsonObject + (name to v)))
        fun listEntry(o: JsonObject, name: String, k: String, v: JsonElement): JsonObject {
            val body = o["sec"]!!.jsonObject[name]!!.jsonObject
            val list = body["list"]!!.jsonArray
            return secWith(o, name, JsonObject(body + ("list" to JsonArray(listOf(JsonObject(list[0].jsonObject + (k to v))) + list.drop(1)))))
        }
        fun questSlot(o: JsonObject, k: String, v: JsonElement): JsonObject {
            val body = o["sec"]!!.jsonObject[HeroViewSections.QUESTS]!!.jsonObject
            val days = body["days"]!!.jsonArray
            val d0 = days[0].jsonObject; val slots = d0["slots"]!!.jsonArray
            val d = JsonObject(d0 + ("slots" to JsonArray(listOf(JsonObject(slots[0].jsonObject + (k to v))) + slots.drop(1))))
            return secWith(o, HeroViewSections.QUESTS, JsonObject(body + ("days" to JsonArray(listOf(d) + days.drop(1)))))
        }
        fun bad(o: JsonObject, name: String) = secWith(o, name, JsonObject(o["sec"]!!.jsonObject[name]!!.jsonObject + ("v" to JsonPrimitive(99))))
        val viewCases = linkedMapOf(
            "as built" to view,
            "older v1" to with(view, "v", JsonPrimitive(1)),
            "unknown v3" to with(view, "v", JsonPrimitive(3)),
            "extra top-level key" to with(view, "extra", JsonPrimitive(1)),
            "unknown section" to secWith(view, "later", buildJsonObject { put("v", 1) }),
            "known section, other version" to bad(view, HeroViewSections.GOALS),
            "known section, failed check" to secWith(view, HeroViewSections.PERKS, buildJsonObject { put("v", 1); put("perks", "x") }),
            "sec not an object" to with(view, "sec", JsonArray(emptyList())),
            "unknown section without v" to secWith(view, "later", buildJsonObject { put("x", 1) }),
            "known section, v as text" to secWith(view, HeroViewSections.PERKS, JsonObject(view["sec"]!!.jsonObject[HeroViewSections.PERKS]!!.jsonObject + ("v" to JsonPrimitive("1")))),
            // ChatGPT closeout F05: fixed values, real dates and number ranges: only the section with the bad value is hidden.
            "goal of an unknown kind" to listEntry(view, HeroViewSections.GOALS, "kind", JsonPrimitive("BOGUS")),
            "goal due not a date" to listEntry(view, HeroViewSections.GOALS, "due", JsonPrimitive("2026-02-30")),
            "goal amount below zero" to listEntry(view, HeroViewSections.GOALS, "amount", JsonPrimitive(-1)),
            "quest slot of an unknown tier" to questSlot(view, "tier", JsonPrimitive("LEGENDARY")),
            "quest slot of an unknown moment" to questSlot(view, "moment", JsonPrimitive("SOMEWHERE")),
        )
        val todayCases = linkedMapOf(
            "as built" to today,
            "unknown v2" to with(today, "v", JsonPrimitive(2)),
            "missing day" to JsonObject(today - "day"),
            "not a day" to with(today, "day", JsonPrimitive("2026-02-30")),
            "unknown section" to secWith(today, "later", buildJsonObject { put("v", 1) }),
            "known section, other version" to bad(today, HeroToday.NUMBERS),
            "combo 5" to secWith(today, HeroToday.STREAK, JsonObject(today["sec"]!!.jsonObject[HeroToday.STREAK]!!.jsonObject + ("combo" to JsonPrimitive(5)))),
            "streak tier unknown" to secWith(today, HeroToday.STREAK, JsonObject(today["sec"]!!.jsonObject[HeroToday.STREAK]!!.jsonObject + ("tier" to JsonPrimitive("MEGA")))),
            "next of an unknown confidence" to secWith(today, HeroToday.NEXT, JsonObject(today["sec"]!!.jsonObject[HeroToday.NEXT]!!.jsonObject + ("confidence" to JsonPrimitive("SURE")))),
        )
        fun verdict(shown: Set<String>?, hidden: Set<String>?) = buildJsonObject {
            put("refused", shown == null)
            if (shown != null) { put("shown", buildJsonArray { shown.sorted().forEach { add(JsonPrimitive(it)) } }); put("hidden", buildJsonArray { hidden!!.sorted().forEach { add(JsonPrimitive(it)) } }) }
        }
        check("reader-cases.json", buildJsonObject {
            put("view", buildJsonArray { viewCases.forEach { (name, r) -> val x = HeroView.read(r); add(buildJsonObject { put("name", name); put("row", r); put("expect", verdict(x?.sections?.keys, x?.hidden)) }) } })
            put("today", buildJsonArray { todayCases.forEach { (name, r) -> val x = HeroToday.read(r); add(buildJsonObject { put("name", name); put("row", r); put("expect", verdict(x?.sections?.keys, x?.hidden)) }) } })
        })
    }

    /**
     * P7-06 C2 (plan §5 AC 11): the freshness verdicts the web port must give, with the phone's own [HeroView.shown] /
     * [HeroToday.shown]: fresh, older than the hero, sent alone for the right or an older hero row, another generation or
     * history, from an older app, no hero, another game day, and a whole number beyond 2^53 (refused whole).
     */
    @Test fun goldenShownCases() {
        val hero = P706ViewTest.row(P706ViewTest.richState())
        val withHero = HeroView.build(hero, 3, "golden-epoch")
        val alone12 = HeroView.build(hero, 3, "golden-epoch", heroRev = 12)
        val today = HeroToday.wrap(todayContent(), 3, "golden-epoch", null)
        val todayAlone12 = HeroToday.wrap(todayContent(), 3, "golden-epoch", 12)
        val day = HeroToday.dayOf(today)!!
        fun with(o: JsonObject, k: String, v: JsonElement) = JsonObject(o + (k to v))
        val big = with(withHero, "bosses", JsonPrimitive(9_007_199_254_740_993L))
        val bigToday = with(today, "heroGen", JsonPrimitive(9_007_199_254_740_992L))
        data class V(val name: String, val heroRev: Long?, val hero: JsonElement?, val viewRev: Long?, val view: JsonElement?, val gen: Long, val epoch: String?)
        val views = listOf(
            V("sent with its hero, newer rev", 10, hero, 11, withHero, 3, "golden-epoch"),
            V("sent with its hero, hero written again later", 12, hero, 11, withHero, 3, "golden-epoch"),
            V("same rev never counts", 11, hero, 11, withHero, 3, "golden-epoch"),
            V("sent alone for this hero row", 12, hero, 13, alone12, 3, "golden-epoch"),
            V("sent alone, reader holds an older hero row", 10, hero, 13, alone12, 3, "golden-epoch"),
            V("sent alone, hero written again after it", 14, hero, 13, alone12, 3, "golden-epoch"),
            V("another hero generation", 10, hero, 11, withHero, 4, "golden-epoch"),
            V("another save history", 10, hero, 11, withHero, 3, "other-epoch"),
            V("older app (view v1)", 10, hero, 11, with(withHero, "v", JsonPrimitive(1)), 3, "golden-epoch"),
            V("no view row", 10, hero, null, null, 3, "golden-epoch"),
            V("whole number beyond 2^53", 10, hero, 11, big, 3, "golden-epoch"),
            V("no hero online", null, null, 11, withHero, 3, "golden-epoch"),
        )
        fun viewVerdict(s: HeroView.Shown) = when (s) {
            is HeroView.Shown.Fresh -> buildJsonObject { put("kind", "fresh"); put("shown", buildJsonArray { s.sections.keys.sorted().forEach { add(JsonPrimitive(it)) } }) }
            is HeroView.Shown.Updating -> buildJsonObject { put("kind", "updating"); put("fallback", s.summary) }
            is HeroView.Shown.OlderApp -> buildJsonObject { put("kind", "older"); put("fallback", s.summary) }
            HeroView.Shown.None -> buildJsonObject { put("kind", "none") }
        }
        data class T(val name: String, val heroRev: Long?, val todayRev: Long?, val today: JsonElement?, val gen: Long, val epoch: String?, val gameDay: String)
        val todays = listOf(
            T("sent with its hero, today's game day", 10, 11, today, 3, "golden-epoch", day),
            T("sent with its hero, another game day", 10, 11, today, 3, "golden-epoch", "2099-01-01"),
            T("older than the hero", 10, 9, today, 3, "golden-epoch", day),
            T("sent alone for this hero row", 12, 30, todayAlone12, 3, "golden-epoch", day),
            T("sent alone for an older hero row", 14, 30, todayAlone12, 3, "golden-epoch", day),
            T("another hero generation", 10, 11, today, 4, "golden-epoch", day),
            T("another save history", 10, 11, today, 3, "other-epoch", day),
            T("whole number beyond 2^53", 10, 11, bigToday, 3, "golden-epoch", day),
            T("no today row", 10, null, null, 3, "golden-epoch", day),
            T("no hero online", null, 11, today, 3, "golden-epoch", day),
        )
        fun todayVerdict(s: HeroToday.Shown) = when (s) {
            is HeroToday.Shown.Fresh -> buildJsonObject { put("kind", "fresh"); put("day", s.row.day) }
            is HeroToday.Shown.OtherDay -> buildJsonObject { put("kind", "otherDay"); put("day", s.row.day) }
            HeroToday.Shown.No -> buildJsonObject { put("kind", "no") }
        }
        check("shown-cases.json", buildJsonObject {
            put("hero", hero)
            put("view", buildJsonArray { views.forEach { c -> add(buildJsonObject {
                put("name", c.name); put("heroRev", c.heroRev); put("hasHero", c.hero != null); put("viewRev", c.viewRev); put("row", c.view ?: kotlinx.serialization.json.JsonNull)
                put("headGen", c.gen); put("headEpoch", c.epoch)
                put("expect", viewVerdict(HeroView.shown(c.heroRev, c.hero, c.viewRev, c.view, c.gen, c.epoch)))
            }) } })
            put("today", buildJsonArray { todays.forEach { c -> add(buildJsonObject {
                put("name", c.name); put("heroRev", c.heroRev); put("todayRev", c.todayRev); put("row", c.today ?: kotlinx.serialization.json.JsonNull)
                put("headGen", c.gen); put("headEpoch", c.epoch); put("gameDay", c.gameDay)
                put("expect", todayVerdict(HeroToday.shown(c.heroRev, c.todayRev, c.today, c.gen, c.epoch, c.gameDay)))
            }) } })
        })
    }
}

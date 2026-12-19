package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.CardBook
import com.hobbies.tracker.rpg.CollDone
import com.hobbies.tracker.rpg.CompanionLife
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.CompletionRecord
import com.hobbies.tracker.rpg.DayAssign
import com.hobbies.tracker.rpg.Encounter
import com.hobbies.tracker.rpg.EncounterBoss
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.FreezeToken
import com.hobbies.tracker.rpg.GoalBook
import com.hobbies.tracker.rpg.HeroSections
import com.hobbies.tracker.rpg.PersonalGoal
import com.hobbies.tracker.rpg.QuestSlot
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StableRewards
import com.hobbies.tracker.rpg.TitleRuns
import com.hobbies.tracker.rpg.WeekAssign
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P7-06 C1 (plan §3.2, §5 AC 4, 6, 7; D606): `rpg/hero_view` version 2, its sections and their strict readers, on an
 * invented hero (rule 16: no real data). The view stays a pure function of the hero row.
 */
class P706ViewTest {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        const val SECRET_GOAL = "Custom goal words 7f3a"
        const val COMPANION_SEED = 7_340_000_000_123L

        /** A rich invented hero with every section switched on. */
        fun richState(): RpgState {
            val t = 1_796_040_000_000L
            val enc = listOf(
                Encounter("enc:1:1:1", 1, 1, 1, state = Encounters.ACTIVE, boss = EncounterBoss(name = "Unseen Wyrm")),
                Encounter("enc:2:1:1", 2, 1, 1, state = "WON", wonAt = t - 5_000, cause = "FINISH", family = "MANGA:3", tier = 3, boss = EncounterBoss(name = "Moss Golem")),
                Encounter("enc:3:1:1", 3, 1, 1, state = "WON", wonAt = t - 9_000, cause = "CATCH_UP", family = "SERIES:2", tier = 2, boss = EncounterBoss(name = "Spoiler Lich", spoilerSafe = false)),
            )
            val goals = listOf(
                PersonalGoal("goal_" + "a".repeat(32), GoalBook.CUSTOM, name = SECRET_GOAL, created = t - 3),
                PersonalGoal("goal_" + "b".repeat(32), GoalBook.FINISH, name = "never sent for a finish goal", item = 2, created = t - 2, due = "2026-12-31"),
                PersonalGoal("goal_" + "c".repeat(32), GoalBook.TIME, moment = "QUICK", amount = 120.0, period = GoalBook.WEEK, created = t - 1),
                PersonalGoal("goal_" + "d".repeat(32), GoalBook.TIME, moment = "CAR", amount = 60.0, created = t, state = GoalBook.SKIPPED),
            )
            val runs = mapOf("2" to TitleRuns(records = listOf(CompletionRecord("run:2:1", 2, 1, "Invented Title", MediaType.MANGA, Moment.QUICK,
                startedAt = t - 90_000, finishedAt = t - 5_000, progress = "Chapter 120", minutes = 600, rating = 4, note = "my private note", quote = "a private quote"))))
            val comp = mapOf("2" to CompanionRec("cmp:2", 2, t - 80_000, "QUAD", COMPANION_SEED, "Fïnn", "MANGA", form = 2,
                life = listOf(CompanionLife("cml:2:1", "fell", t - 7_000), CompanionLife("cml:2:2", "revived", t - 6_000))))
            val stable = StableRewards(
                tokens = listOf(FreezeToken("tok1", t - 1), FreezeToken("tok2", t)),
                zones = listOf(com.hobbies.tracker.data.ZoneMark(0, "Europe/Brussels")),
                runs = runs, questsFrom = "2026-11-01", raidsFrom = "2026-11-02",
                assign = mapOf(
                    "2026-12-17" to DayAssign(slots = listOf(QuestSlot("manga", target = 2.0, moment = "QUICK"))),
                    "2026-12-18" to DayAssign(slots = listOf(QuestSlot("listen", target = 30.0, moment = "CAR"), QuestSlot("manga", target = 3.0, moment = "QUICK", state = "replaced", swap = true))),
                    "2026-12-19" to DayAssign(slots = listOf(QuestSlot("manga", target = 1.0, moment = "QUICK", since = 123))),
                ),
                raids = mapOf("2026-12-07" to WeekAssign(), "2026-12-14" to WeekAssign(minutes = 300, moments = 2)),
                goals = goals, encounters = enc.groupBy { it.item.toString() }, encountersFrom = t - 100_000,
                companions = comp, companionsFrom = t - 100_000, collectionsFrom = t - 100_000,
                colDone = listOf(CollDone("invented-set", t - 2_000, true)),
            )
            return RpgState(heroClass = "MONK", name = "Invented Hero", startedAt = t - 200_000, seed = 9_007_199_254_740_993L, gold = 420,
                perks = mapOf("IRON" to 2, "FROST" to 1), stickers = mapOf("st_a" to 2, "st_b" to 1, "st_c" to 0, "crd_hidden01" to 1, "crd_shown01" to 1),
                claimed = setOf("kill:1", "goal:secretclaim"), log = List(60) { "Event line $it · +${it} gold · Mönk 🐉" },
                stable = stable, cards = CardBook(fav = listOf("st_b", "st_zzz", "crd_hidden01"), seen = listOf("crd_shown01"),
                    cat = mapOf("crd_hidden01" to com.hobbies.tracker.rpg.CardCat("MS", "EPIC", 2, "Hidden Spoiler Card", spoiler = true),
                        "crd_shown01" to com.hobbies.tracker.rpg.CardCat("MS", "RARE", 2, "Revealed Card", spoiler = true))))
        }

        /** The hero row as the phone sends it (forCloud + format + a summary shaped like RpgStore.cloudJson's). */
        fun row(st: RpgState, summary: Map<String, Any> = defaultSummary()): JsonObject {
            val base = json.encodeToJsonElement(RpgState.serializer(), HeroSections.forCloud(st)) as JsonObject
            return JsonObject(base + (HeroSections.FORMAT_KEY to JsonPrimitive(HeroSections.HERO_FORMAT)) + ("summary" to buildJsonObject {
                summary.forEach { (k, v) -> when (v) { is Number -> put(k, v); else -> put(k, v.toString()) } }
            }))
        }

        fun defaultSummary(): Map<String, Any> = linkedMapOf("class" to "Monk", "level" to 12, "xp" to 4518, "gold" to 420, "stickersOwned" to 2,
            "stickersTotal" to 30, "heroDescription" to "A calm wanderer", "heroPersonality" to "Patient", "heroRelationship" to "Old friend")

        /** Every key anywhere inside [e] (objects, arrays). */
        fun keys(e: JsonElement): Set<String> = when (e) {
            is JsonObject -> e.keys + e.values.flatMap { keys(it) }
            is JsonArray -> e.flatMap { keys(it) }.toSet()
            else -> emptySet()
        }
    }

    private val st = richState()
    private val view = HeroView.build(row(st), 3, "e1")
    private val sec = view["sec"]!!.jsonObject

    @Test fun ac4_v2_everySectionBuiltAndReadBack_strictReaderAcceptsIt() {
        assertEquals(2, view["v"]!!.jsonPrimitive.content.toInt())
        assertEquals(HeroView.KEYS, view.keys)
        assertEquals(HeroViewSections.VERSIONS.keys, sec.keys)
        val r = HeroView.read(view)
        assertNotNull(r)
        assertEquals(HeroViewSections.VERSIONS.keys, r!!.sections.keys)
        assertTrue(r.hidden.isEmpty())
        // Pure: the same row gives the same view.
        assertEquals(view, HeroView.build(row(st), 3, "e1"))
    }

    @Test fun ac6_sections_holdOnlyAllowListedValues_lockedAsCounts_unrevealedBossNeverNamed() {
        // Quests: newest two days, newest two weeks; a slot's `since` stays on the phone.
        val days = sec["quests"]!!.jsonObject["days"]!!.jsonArray.map { it.jsonObject["day"]!!.jsonPrimitive.content }
        assertEquals(listOf("2026-12-19", "2026-12-18"), days)
        assertFalse("since" in keys(sec["quests"]!!))
        assertEquals(listOf("2026-12-14", "2026-12-07"), sec["quests"]!!.jsonObject["weeks"]!!.jsonArray.map { it.jsonObject["week"]!!.jsonPrimitive.content })
        // Goals: skipped left out; only a custom goal carries a name.
        val goals = sec["goals"]!!.jsonObject["list"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, goals.size)
        assertEquals(SECRET_GOAL, goals.single { it["kind"]!!.jsonPrimitive.content == GoalBook.CUSTOM }["name"]!!.jsonPrimitive.content)
        assertFalse(view.toString().contains("never sent for a finish goal"))
        // Fights: the open fight names no boss; a won fight names its boss unless it is not spoiler-safe.
        val fights = sec["fights"]!!.jsonObject
        assertFalse(view.toString().contains("Unseen Wyrm"))
        assertFalse(view.toString().contains("Spoiler Lich"))
        assertTrue(view.toString().contains("Moss Golem"))
        assertEquals(1, fights["open"]!!.jsonArray.size)
        assertEquals(listOf(2L, 3L), fights["won"]!!.jsonArray.map { it.jsonObject["item"]!!.jsonPrimitive.content.toLong() })
        // Runs: never the owner's notes or quotes.
        assertFalse(view.toString().contains("private note")); assertFalse(view.toString().contains("private quote"))
        // Companions: the name and life events, never the trait seed.
        assertTrue(view.toString().contains("Fïnn"))
        assertFalse(view.toString().contains(COMPANION_SEED.toString()))
        // Cards: owned with copies (a zero count is not owned), favourites only of owned cards, locked as a count.
        val cards = sec["cards"]!!.jsonObject
        assertEquals(setOf("st_a", "st_b", "crd_shown01"), cards["owned"]!!.jsonObject.keys)
        assertEquals(listOf("st_b"), cards["fav"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(26, cards["locked"]!!.jsonPrimitive.content.toInt())
        assertFalse("a locked card id never appears", view.toString().contains("st_zzz"))
        // Events: the newest 50 lines exactly, with the rest counted.
        val ev = sec["events"]!!.jsonObject
        assertEquals(st.log.take(50), ev["lines"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(10, ev["more"]!!.jsonPrimitive.content.toInt())
        // Perks: levels and the number of freeze tokens (their ids stay on the phone).
        assertEquals(2, sec["perks"]!!.jsonObject["tokens"]!!.jsonPrimitive.content.toInt())
        assertFalse(view.toString().contains("tok1"))
        // Words from the summary.
        assertEquals("Patient", sec["words"]!!.jsonObject["personality"]!!.jsonPrimitive.content)
    }

    @Test fun ac6_hiddenSpoilerCard_onlyAsACount_revealedOneShown() {
        val c = sec["cards"]!!.jsonObject
        assertFalse(view.toString().contains("crd_hidden01"))
        assertTrue("crd_shown01" in c["owned"]!!.jsonObject)
        assertEquals(1, c["hidden"]!!.jsonPrimitive.content.toInt())
        assertEquals(listOf("st_b"), c["fav"]!!.jsonArray.map { it.jsonPrimitive.content })
        // Revealing it (seen) shows it.
        val seen = HeroView.build(row(st.copy(cards = st.cards.copy(seen = st.cards.seen + "crd_hidden01"))), 3, "e1")["sec"]!!.jsonObject["cards"]!!.jsonObject
        assertTrue("crd_hidden01" in seen["owned"]!!.jsonObject)
        assertEquals(0, seen["hidden"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun ac6_neverList_holdsOnTheRichHero_noClaimNoSeedNoLookId() {
        val all = keys(sec)
        assertTrue("never-list keys inside sections: ${all intersect HeroViewSections.NEVER_KEYS}", (all intersect HeroViewSections.NEVER_KEYS).isEmpty())
        val text = view.toString()
        assertFalse(text.contains("9007199254740993")); assertFalse(text.contains("goal:secretclaim")); assertFalse(text.contains("kill:1"))
    }

    @Test fun ac6_privacyPairs_lookOwnershipAndPhoneOnlyParts_giveByteIdenticalViews() {
        // A worn look of any kind (a private strength-stage look vs. a gear look) is "own look"; the look id never shows.
        val a = HeroView.build(row(st, defaultSummary() + ("wornLook" to "lk_" + "1".repeat(32))), 3, "e1")
        val b = HeroView.build(row(st, defaultSummary() + ("wornLook" to "lk_" + "2".repeat(32))), 3, "e1")
        assertEquals(a, b); assertEquals(HeroView.OWN_LOOK, a["look"]!!.jsonPrimitive.content)
        // Phone-only parts (seed, claims, ledger, vault, pending, wardrobe, card provenance) change nothing in the view.
        val other = st.copy(seed = 1, claimed = setOf("x"), pending = emptyList(), wardrobe = st.wardrobe.copy(v = 1, from = 99),
            stable = st.stable.copy(companions = st.stable.companions.mapValues { it.value.copy(seed = 3) }, xp = emptyMap(), surpriseFloor = 77),
            cards = st.cards.copy(seen = st.cards.seen + "st_a", spoil = mapOf("x" to "on")))
        assertEquals(view, HeroView.build(row(other), 3, "e1"))
    }

    @Test fun ac6_privacyPair_realWardrobeSummary_strengthLookVsGearLook_identicalView() {
        // Review A-F2: the worn look as the phone's own Wardrobe.summary writes it (a private strength-stage look id vs.
        // another look id): the same view bytes.
        fun summaryWith(id: String): Map<String, Any> {
            val w = st.copy(wardrobe = st.wardrobe.copy(v = 1, shown = mapOf(com.hobbies.tracker.rpg.Wardrobe.LOOK to id)))
            return defaultSummary() + com.hobbies.tracker.rpg.Wardrobe.summary(w, com.hobbies.tracker.rpg.Tiers(1, 1, 0))!!
        }
        val a = summaryWith("wlk_" + "a".repeat(32)); val b = summaryWith("wlk_" + "b".repeat(32))
        assertTrue("wornLook" in a)
        assertEquals(HeroView.build(row(st, a), 3, "e1").toString(), HeroView.build(row(st, b), 3, "e1").toString())
        assertFalse(HeroView.build(row(st, a), 3, "e1").toString().contains("wlk_"))
    }

    @Test fun ac6_switchedOffFeatures_haveNoSection() {
        val off = st.copy(stable = st.stable.copy(encountersFrom = 0, companionsFrom = 0, collectionsOff = true, questsFrom = ""))
        val s = HeroView.build(row(off), 3, "e1")["sec"]!!.jsonObject
        assertFalse("fights" in s); assertFalse("companions" in s); assertFalse("sets" in s); assertFalse("quests" in s)
        assertTrue("goals" in s)
        // A row this app can't read (damaged): the core still shows, no sections.
        val bad = JsonObject(row(st) + ("stable" to JsonPrimitive("damaged")))
        assertEquals(JsonObject(emptyMap()), HeroView.build(bad, 3, "e1")["sec"])
    }

    @Test fun ac4_readerRules_unknownSectionNotShown_otherVersionOrBadShapeHidden_othersShown_badEnvelopeRefused() {
        fun with(s: JsonObject) = JsonObject(view + ("sec" to s))
        // Unknown section: not shown, nothing hidden, the rest shows.
        val unknown = HeroView.read(with(JsonObject(sec + ("world" to buildJsonObject { put("v", 1); put("map", "x") }))))!!
        assertFalse("world" in unknown.sections); assertTrue(unknown.hidden.isEmpty()); assertEquals(sec.keys, unknown.sections.keys)
        // A known section of another version: hidden ("newer on your phone"), the others shown.
        val newer = HeroView.read(with(JsonObject(sec + ("perks" to JsonObject(sec["perks"]!!.jsonObject + ("v" to JsonPrimitive(2)))))))!!
        assertEquals(setOf("perks"), newer.hidden); assertFalse("perks" in newer.sections); assertTrue("events" in newer.sections)
        // A known section failing its own shape (extra key, wrong type): hidden.
        val extra = HeroView.read(with(JsonObject(sec + ("perks" to JsonObject(sec["perks"]!!.jsonObject + ("seed" to JsonPrimitive(1)))))))!!
        assertEquals(setOf("perks"), extra.hidden)
        val wrongType = HeroView.read(with(JsonObject(sec + ("events" to JsonObject(sec["events"]!!.jsonObject + ("lines" to JsonPrimitive("x")))))))!!
        assertEquals(setOf("events"), wrongType.hidden)
        val overCap = HeroView.read(with(JsonObject(sec + ("events" to JsonObject(sec["events"]!!.jsonObject + ("lines" to JsonArray(List(51) { JsonPrimitive("x") })))))))!!
        assertEquals(setOf("events"), overCap.hidden)
        // The envelope stays strict: `sec` not an object, a section without a version, a missing `sec`: refused whole.
        assertNull(HeroView.read(with(JsonObject(emptyMap())).let { JsonObject(it + ("sec" to JsonPrimitive("x"))) }))
        assertNull(HeroView.read(with(JsonObject(sec + ("perks" to buildJsonObject { put("perks", 1) })))))
        assertNull(HeroView.read(JsonObject(view - "sec")))
        // A big number written as a number inside a section: refused whole (2^53 rule).
        assertNull(HeroView.read(with(JsonObject(sec + ("perks" to JsonObject(sec["perks"]!!.jsonObject + ("tokens" to JsonPrimitive(9_007_199_254_740_993L))))))))
        // A v1 view (an app between P7-04a and C1): from an older app.
        val v1 = JsonObject(view - "sec" + ("v" to JsonPrimitive(1)))
        assertTrue(HeroView.shown(5, row(st), 6, v1, 3, "e1") is HeroView.Shown.OlderApp)
        val fresh = HeroView.shown(5, row(st), 6, view, 3, "e1")
        assertTrue(fresh is HeroView.Shown.Fresh && fresh.sections.keys == sec.keys)
    }

    @Test fun closeoutF03_tooBigWithoutTrimmableLists_wholeSectionsLeftOut_deterministic_underTheCap() {
        // A very long description (words: a section that is never trimmed) and every trimmable list already short.
        val huge = "Ü🐉".repeat(60_000)
        val r = row(st, defaultSummary() + ("heroDescription" to huge))
        val v = HeroView.build(r, 3, "e1")
        assertTrue(v.toString().toByteArray(Charsets.UTF_8).size <= HeroViewSections.MAX_BYTES)
        assertEquals("deterministic", v, HeroView.build(r, 3, "e1"))
        val s = v["sec"]!!.jsonObject
        assertFalse("the oversized section is left out", HeroViewSections.WORDS in s)
        assertTrue("the rest is kept", s.keys.containsAll(listOf(HeroViewSections.PERKS, HeroViewSections.QUESTS, HeroViewSections.GOALS)))
        assertTrue(HeroView.sendable(v))
    }

    @Test fun closeoutF03_aCoreTooBigEvenWithoutSections_isNotSendable() {
        val v = HeroView.build(row(st.copy(name = "N".repeat(HeroViewSections.MAX_BYTES + 10))), 3, "e1")
        assertFalse(HeroView.sendable(v))
        assertTrue(HeroView.sendable(view))
    }

    @Test fun closeoutF04_nonFiniteOrRefusedPayloads_areNotSendable() {
        fun secWith(name: String, k: String, x: JsonElement) = JsonObject(view + ("sec" to JsonObject(sec + (name to JsonObject(sec[name]!!.jsonObject + (k to x))))))
        assertFalse("NaN", HeroView.sendable(secWith(HeroViewSections.PERKS, "tokens", JsonPrimitive(Double.NaN))))
        assertFalse("Infinity", HeroView.sendable(secWith(HeroViewSections.PERKS, "tokens", JsonPrimitive(Double.POSITIVE_INFINITY))))
        assertFalse("a section the reader would hide", HeroView.sendable(secWith(HeroViewSections.PERKS, "v", JsonPrimitive(9))))
        assertFalse("an unknown section", HeroView.sendable(JsonObject(view + ("sec" to JsonObject(sec + ("later" to buildJsonObject { put("v", 1) }))))))
        assertFalse(HeroView.sendable(null))
        val today = HeroToday.wrap(buildJsonObject { put("day", "2026-12-19"); put("sec", buildJsonObject {
            put(HeroToday.STREAK, buildJsonObject { put("v", 1); put("days", 2); put("tier", "NONE"); put("freezesLeft", 0); put("firstWin", kotlinx.serialization.json.JsonNull); put("combo", kotlinx.serialization.json.JsonNull) })
        }) }, 3, "e1", null)
        assertTrue(HeroToday.sendable(today))
        fun streak(k: String, x: JsonElement) = JsonObject(today + ("sec" to buildJsonObject { put(HeroToday.STREAK, JsonObject(today["sec"]!!.jsonObject[HeroToday.STREAK]!!.jsonObject + (k to x))) }))
        assertFalse("NaN", HeroToday.sendable(streak("days", JsonPrimitive(Double.NaN))))
        assertFalse("-Infinity", HeroToday.sendable(streak("days", JsonPrimitive(Double.NEGATIVE_INFINITY))))
        assertFalse("combo 5 (F05)", HeroToday.sendable(streak("combo", JsonPrimitive(5))))
        assertFalse("unknown tier (F05)", HeroToday.sendable(streak("tier", JsonPrimitive("MEGA"))))
    }

    @Test fun ac7_size_anOversizedHeroIsTrimmedOldestFirst_underTheCap_moreCounted() {
        val long = "Ü🐉".repeat(3_000)
        val big = st.copy(log = List(60) { "$it $long" }, stable = st.stable.copy(runs = mapOf("2" to TitleRuns(records = List(60) { i ->
            CompletionRecord("run:2:$i", 2, i + 1, "T", MediaType.MANGA, Moment.QUICK, finishedAt = 1_000L + i, progress = long) }))))
        val v = HeroView.build(row(big), 3, "e1")
        assertTrue(v.toString().toByteArray(Charsets.UTF_8).size <= HeroViewSections.MAX_BYTES)
        val s = v["sec"]!!.jsonObject
        val ev = s["events"]!!.jsonObject
        assertTrue(ev["lines"]!!.jsonArray.size < 50)
        assertEquals(60 - ev["lines"]!!.jsonArray.size, ev["more"]!!.jsonPrimitive.content.toInt())
        // Newest first: what is kept is the newest.
        assertEquals(big.log.first(), ev["lines"]!!.jsonArray.first().jsonPrimitive.content)
        assertNotNull("the trimmed view still reads", HeroView.read(v))
    }

    @Test fun ac6_eventLines_neverCarryACustomGoalName() {
        // Goal rewards are written to the hero's log with fixed labels only (GoalBook.events): a static check of the source.
        val src = File(listOf("src/main/java/com/hobbies/tracker/rpg/GoalBook.kt", "app/src/main/java/com/hobbies/tracker/rpg/GoalBook.kt").first { File(it).exists() }).readText()
        val labels = src.lines().filter { it.contains("C(\"goal:") }
        assertTrue(labels.isNotEmpty())
        assertTrue(labels.toString(), labels.all { it.contains("\"Personal goal reached\"") || it.contains("\"Weekly goal reached\"") })
        assertFalse(src.contains("RpgEvent(it.id, \"goal\", g(GOLD), SHARDS, null, x.name"))
    }
}

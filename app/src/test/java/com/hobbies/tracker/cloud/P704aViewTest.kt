package com.hobbies.tracker.cloud

import com.hobbies.tracker.rpg.HeroSections
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P7-04a `rpg/hero_view` (design §4.3, D278, D279 = A, D533): AC7 strict readers, AC9 privacy (an allow-list with no
 * private input), AC4 the freshness rule as a pure function, AC10 static checks (no merge path in the app, no web or
 * connector write to rpg rows).
 */
class P704aViewTest {
    private val json = CloudRows.json

    /** A hero row as the phone sends it (RpgStore.cloudJson shape), full of things that must never reach the view. */
    private fun heroRow(gold: Long = 321, look: Boolean = true) = json.parseToJsonElement("""
        {"heroClass":"MONK","name":"Mönk 🧘","startedAt":1,"seed":9007199254740993,"gold":$gold,"goldEarned":900,
         "perks":{"LUCKY":2},"claimed":["kill:1","fit:secret"],"log":["Defeated · +5 gold"],"title":"t1",
         "stable":{"zones":[{"from":0,"zone":"Europe/Brussels"},{"from":"bad","zone":"x"}],"bosses":{"1:s1":{"maxHp":10}},"xp":{"1":{}}},
         "identity":{"id":"hid_${"0".repeat(32)}","versions":[{"v":1,"description":"secret words"}]},
         "wardrobe":{"shown":{"look":"wlk_${"a".repeat(32)}"},"looks":[{"job":"job_${"b".repeat(32)}"}]},
         "cards":{"fav":["FF9:alpha"]},"heroFormat":1,
         "summary":{"class":"Monk","level":14,"xp":1234,"xpToNextLevel":66,"hp":90,"gold":$gold,"home":"Hut","weapon":"Staff",
           "armor":"Robe","title":"Title","stickersOwned":3,"stickersTotal":164,"missedDays":2,"strength":4,
           "heroDescription":"secret words","heroPersonality":"calm","houseTier":"2","wornWeapon":"1","wornArmor":"1","wornHome":"Hut",
           ${if (look) "\"wornLook\":\"wlk_${"a".repeat(32)}\"," else ""}"wardrobeV":"1"}}
    """.trimIndent()).jsonObject

    @Test fun ac9_theViewIsAnAllowList_noPrivateInput_lookIsOwnLook_bigNumbersAreText() {
        val v = HeroView.build(heroRow(), 3, "e1")
        assertEquals(HeroView.KEYS, v.keys)
        val text = v.toString()
        for (secret in listOf("9007199254740993", "kill:1", "fit:secret", "secret words", "calm", "wlk_", "job_", "LUCKY", "Defeated", "hid_", "FF9:alpha", "missedDays", "strength", "hp\""))
            assertFalse("never in the view: $secret", text.contains(secret))
        assertEquals(HeroView.OWN_LOOK, v["look"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, HeroView.build(heroRow(look = false), 3, "e1")["look"])
        assertEquals(listOf("class", "level", "xp", "xpToNextLevel", "gold", "home", "weapon", "armor", "title", "stickersOwned", "stickersTotal", "houseTier", "wornWeapon", "wornArmor", "wornHome"),
            v["summary"]!!.jsonObject.keys.toList())
        assertEquals(1, (v["zones"] as JsonArray).size) // the malformed zone mark is left out
        assertEquals(1, v["bosses"]!!.jsonPrimitive.content.toInt())
        // A number beyond 2^53 is written as text.
        val big = HeroView.build(heroRow(gold = 9_007_199_254_740_993L), 3, "e1")
        assertTrue(big["summary"]!!.jsonObject["gold"]!!.jsonPrimitive.isString)
        assertNotNull(HeroView.read(big))
        // Recomputation with no private input: the same view from a row with every private part removed.
        val bare = JsonObject(heroRow().filterKeys { it in setOf("heroClass", "name", "stable", "summary", "heroFormat") }.mapValues { (k, e) ->
            when (k) { "stable" -> JsonObject(e.jsonObject.filterKeys { it in setOf("zones", "bosses") }); "summary" -> JsonObject(e.jsonObject.filterKeys { it in HeroView.SUMMARY_KEYS || it == "wornLook" }); else -> e }
        })
        assertEquals(v, HeroView.build(bare, 3, "e1"))
        assertEquals("the view carries the row's own format (this fixture: 1)", 1, v["heroFormat"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun ac7_strictReader_refusesOtherVersions_missingOrExtraKeys_wrongTypes_andBigNumbersAsNumbers() {
        val v = HeroView.build(heroRow(), 3, "e1")
        assertNotNull(HeroView.read(v))
        // P7-06 C1: the view is version 2 now; a v1 view (older app) and an unknown newer one are both refused.
        assertNull("older v1", HeroView.read(JsonObject(v + ("v" to JsonPrimitive(1)))))
        assertNull("unknown v", HeroView.read(JsonObject(v + ("v" to JsonPrimitive(3)))))
        assertNull("v as text", HeroView.read(JsonObject(v + ("v" to JsonPrimitive("2")))))
        assertNull("missing key", HeroView.read(JsonObject(v - "zones")))
        assertNull("extra key", HeroView.read(JsonObject(v + ("seed" to JsonPrimitive(1)))))
        assertNull("heroGen as text", HeroView.read(JsonObject(v + ("heroGen" to JsonPrimitive("3")))))
        assertNull("negative heroGen", HeroView.read(JsonObject(v + ("heroGen" to JsonPrimitive(-1)))))
        assertNull("epoch not text", HeroView.read(JsonObject(v + ("epoch" to JsonPrimitive(5)))))
        assertNull("summary not an object", HeroView.read(JsonObject(v + ("summary" to JsonPrimitive("x")))))
        val bigNumber = JsonObject(v + ("summary" to JsonObject(v["summary"]!!.jsonObject + ("gold" to JsonPrimitive(9_007_199_254_740_993L)))))
        assertNull("a number beyond 2^53 as a number", HeroView.read(bigNumber))
        assertNull("a huge float", HeroView.read(JsonObject(v + ("summary" to JsonObject(v["summary"]!!.jsonObject + ("xp" to JsonPrimitive(1e300)))))))
        assertNull(HeroView.read(JsonPrimitive("x"))); assertNull(HeroView.read(null))
        // Review round 1: every field's type, and the web's bound (2^53 itself is beyond Number.MAX_SAFE_INTEGER).
        assertNull("bosses not a count", HeroView.read(JsonObject(v + ("bosses" to JsonObject(emptyMap())))))
        assertNull("heroFormat as text", HeroView.read(JsonObject(v + ("heroFormat" to JsonPrimitive("x")))))
        assertNull("name not text", HeroView.read(JsonObject(v + ("name" to JsonPrimitive(5)))))
        assertNull("look not text", HeroView.read(JsonObject(v + ("look" to JsonArray(emptyList())))))
        assertNull("a nested summary value", HeroView.read(JsonObject(v + ("summary" to JsonObject(v["summary"]!!.jsonObject + ("gold" to JsonObject(emptyMap())))))))
        // ChatGPT closeout F04: every nested value's meaning.
        fun withSummary(extra: Map<String, kotlinx.serialization.json.JsonElement>) = JsonObject(v + ("summary" to JsonObject(v["summary"]!!.jsonObject + extra)))
        assertNull("extra summary key", HeroView.read(withSummary(mapOf("seed" to JsonPrimitive(1)))))
        assertNull("gold true", HeroView.read(withSummary(mapOf("gold" to JsonPrimitive(true)))))
        assertNull("level as text", HeroView.read(withSummary(mapOf("level" to JsonPrimitive("14")))))
        assertNull("home as a number", HeroView.read(withSummary(mapOf("home" to JsonPrimitive(3)))))
        assertNull("empty summary with a class", HeroView.read(JsonObject(v + ("summary" to JsonObject(emptyMap())))))
        assertNull("summary without the required gold", HeroView.read(JsonObject(v + ("summary" to JsonObject(v["summary"]!!.jsonObject - "gold")))))
        assertNull("a summary without a class", HeroView.read(JsonObject(v + ("heroClass" to JsonNull))))
        assertNull("zones of the wrong shape", HeroView.read(JsonObject(v + ("zones" to json.parseToJsonElement("[false, 42]")))))
        assertNull("zone with an extra key", HeroView.read(JsonObject(v + ("zones" to json.parseToJsonElement("""[{"from":0,"zone":"UTC","x":1}]""")))))
        assertNull("zone with text from", HeroView.read(JsonObject(v + ("zones" to json.parseToJsonElement("""[{"from":"0","zone":"UTC"}]""")))))
        assertNull("something in story", HeroView.read(JsonObject(v + ("story" to json.parseToJsonElement("""[{"a":1}]""")))))
        assertNull("something in assets", HeroView.read(JsonObject(v + ("assets" to json.parseToJsonElement("""["x"]""")))))
        assertNull("a look id", HeroView.read(JsonObject(v + ("look" to JsonPrimitive("private-look-id")))))
        assertNull("heroFormat 0", HeroView.read(JsonObject(v + ("heroFormat" to JsonPrimitive(0)))))
        assertNull("heroRev as text", HeroView.read(JsonObject(v + ("heroRev" to JsonPrimitive("3")))))
        assertNotNull("heroRev a number", HeroView.read(JsonObject(v + ("heroRev" to JsonPrimitive(3)))))
        assertNotNull("a hero without a class: empty summary", HeroView.read(JsonObject(v + ("heroClass" to JsonNull) + ("summary" to JsonObject(emptyMap())))))
        assertNull("2^53 as a number", HeroView.read(JsonObject(v + ("summary" to JsonObject(v["summary"]!!.jsonObject + ("gold" to JsonPrimitive(9_007_199_254_740_992L)))))))
        assertNotNull("2^53 - 1 is fine", HeroView.read(JsonObject(v + ("summary" to JsonObject(v["summary"]!!.jsonObject + ("gold" to JsonPrimitive(9_007_199_254_740_991L)))))))
        val edge = HeroView.build(heroRow(gold = 9_007_199_254_740_992L), 3, "e1")
        assertEquals("the writer sends 2^53 as text", JsonPrimitive("9007199254740992"), edge["summary"]!!.jsonObject["gold"])
        assertNotNull(HeroView.read(edge))
    }

    @Test fun ac4_freshnessRule_viewOlder_otherGeneration_otherHistory_noView_neverStaleNumbersOrNothing() {
        val hero = heroRow()
        val v = HeroView.build(hero, 3, "e1")
        // Sent in one call with its hero: the view's rev is above the hero's.
        assertTrue(HeroView.shown(10, hero, 11, v, 3, "e1") is HeroView.Shown.Fresh)
        assertTrue("view older than hero", HeroView.shown(12, hero, 11, v, 3, "e1") is HeroView.Shown.Updating)
        assertTrue("same rev never counts", HeroView.shown(11, hero, 11, v, 3, "e1") is HeroView.Shown.Updating)
        // ChatGPT closeout F03: a view is fresh only for exactly the hero row it describes.
        // A view sent with its hero has a rev above it with nothing between (one transaction, head row lock): a view of rev
        // 15 read with hero 10 describes hero 10 or a later one, never an earlier one.
        assertTrue(HeroView.shown(10, hero, 15, v, 3, "e1") is HeroView.Shown.Fresh)
        val alone = HeroView.build(hero, 3, "e1", heroRev = 12)
        assertTrue("view sent alone, for hero rev 12", HeroView.shown(12, hero, 13, alone, 3, "e1") is HeroView.Shown.Fresh)
        assertTrue("reader holds hero 10 (read before), view describes 12", HeroView.shown(10, hero, 13, alone, 3, "e1") is HeroView.Shown.Updating)
        assertTrue("hero written again (14) after the view of 12", HeroView.shown(14, hero, 13, alone, 3, "e1") is HeroView.Shown.Updating)
        // Interleaved reads (hero 10 read, then a hero-alone write 12, then view 11 read): view 11 describes exactly hero
        // 10, the row this reader holds, so its numbers are that row's (never older); with hero 12 read it is "updating".
        assertTrue(HeroView.shown(10, hero, 11, v, 3, "e1") is HeroView.Shown.Fresh)
        assertTrue(HeroView.shown(12, hero, 11, v, 3, "e1") is HeroView.Shown.Updating)
        assertTrue("other generation (first write / replace)", HeroView.shown(10, hero, 11, v, 4, "e1") is HeroView.Shown.Updating)
        assertTrue("other history", HeroView.shown(10, hero, 11, v, 3, "e2") is HeroView.Shown.Updating)
        assertTrue("no view", HeroView.shown(10, hero, null, null, 3, "e1") is HeroView.Shown.OlderApp)
        assertTrue("unreadable view", HeroView.shown(10, hero, 11, JsonObject(v + ("v" to JsonPrimitive(9))), 3, "e1") is HeroView.Shown.OlderApp)
        assertTrue("no hero", HeroView.shown(null, null, 11, v, 3, "e1") is HeroView.Shown.None)
        // The fallback: the summary without the look pointer, the name and the zones; nothing else.
        val f = (HeroView.shown(12, hero, 11, v, 3, "e1") as HeroView.Shown.Updating).summary
        assertEquals(setOf("summary", "name", "zones"), f.keys)
        // Closeout F04: the fallback has the view's allow-list (no character words, hp, stats or look ids).
        assertEquals(HeroView.build(hero, 3, "e1")["summary"], f["summary"])
        for (secret in listOf("secret words", "calm", "missedDays", "strength", "hp\"", "wardrobeV")) assertFalse(secret, f.toString().contains(secret))
        assertEquals(1, (f["zones"] as JsonArray).size)
        assertFalse(f.toString().contains("wlk_")); assertFalse(f.toString().contains("9007199254740993")); assertFalse(f.toString().contains("LUCKY"))
    }

    @Test fun ac3_formatOf_missingIsOne_wholeNumbersAndDigits_anythingElseIsNewer() {
        fun f(v: String?) = HeroSections.formatOf(if (v == null) JsonObject(emptyMap()) else json.parseToJsonElement("""{"heroFormat":$v}"""))
        assertEquals(1, f(null)); assertNull("explicit null is malformed (closeout F07)", f("null")); assertEquals(1, f("1")); assertEquals(1, f("\"1\"")); assertEquals(2, f("2"))
        for (bad in listOf("0", "-1", "1.5", "\"1.0\"", "\"two\"", "true", "{}", "[]", "1e3", "\"\"", "9999999")) assertNull(bad, f(bad))
        assertFalse(HeroSections.newerThanMe(JsonObject(emptyMap())))
        assertTrue(HeroSections.newerThanMe(json.parseToJsonElement("""{"heroFormat":${HeroSections.HERO_FORMAT + 1}}""")))
        // P6-09: a format-1 online hero (before collections) is older, never newer: this phone may take it over.
        assertFalse(HeroSections.newerThanMe(json.parseToJsonElement("""{"heroFormat":1}""")))
        assertTrue(HeroSections.newerThanMe(json.parseToJsonElement("""{"heroFormat":"x"}""")))
        assertTrue(HeroSections.newerThanMe(JsonPrimitive(1)))
    }

    private fun root(): File { var d = File("").absoluteFile; while (!File(d, "app/src/main").isDirectory) d = d.parentFile; return d }

    @Test fun ac10_staticChecks_noMergePathInTheApp_noWebOrConnectorWriteToRpg() {
        val r = root()
        val app = File(r, "app/src/main").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(app.size > 100)
        for (f in app) {
            val t = f.readText()
            for (bad in listOf("mergeRemote", "applyRemote", "forMerge(", "keepPhoneMilestones")) assertFalse("${f.name} brings back $bad", t.contains(bad))
        }
        val js = (File(r, "web").walkTopDown().filter { it.isFile && it.extension in setOf("js", "mjs") && "node_modules" !in it.path } +
            File(r, "supabase/functions/hobbies-mcp").walkTopDown().filter { it.isFile && it.extension == "ts" }).toList()
        assertTrue(js.size > 5)
        val writeRpg = Regex("""kind\s*:\s*["']rpg["']""")
        for (f in js) assertFalse("${f.name} writes an rpg row", writeRpg.containsMatchIn(f.readText()))
        // Exactly one writer of the hero in the app: the sync engine's hero push (no second writer of rpg rows).
        val writers = app.filter { Regex("""put\("kind", "rpg"\)""").containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(listOf("SyncEngine.kt"), writers)
    }
}

package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Media cards C1 (D650–D652): the list request, the strict answer check, the D547 settle step and the frozen list, on a
 * made-up title ("Mcc Saga") and made-up cards ("Mcc card n") only. No real title or character is used.
 */
class MediaListsTest {
    private val t0 = 1_797_480_000_000L
    private val min = 60_000L

    private fun e(n: Int, tier: Rarity, pos: Int = n * 3, spoiler: Boolean = false, src: List<String> = listOf("https://example.org/w/$n")) =
        MediaLists.Entry("Mcc card $n", tier, pos, spoiler, "reason $n", src)

    private fun json(es: List<MediaLists.Entry>) = """{"cards":[${es.joinToString(",") { it.json().toString() }}]}"""

    private fun draft(n: Int = 10) = (1..n).map { e(it, Rarity.entries[(it - 1) % 4]) }

    // ------------------------------------------------------------------ request (D651 rule 2)

    @Test fun brief_carriesOnlyTitleTypeAndGuide() {
        val b = MediaLists.draftBrief("Mcc \"Saga\"\n2", MediaType.MANGA)
        assertTrue(b.contains("manga"))
        assertTrue("quotes and line breaks of the title are neutralised", b.contains("\"Mcc  Saga  2\""))
        assertTrue(b.contains(MediaLists.GUIDE))
        assertTrue(b.contains("at most 3"))
        val c = MediaLists.checkBrief("Mcc Saga", MediaType.ANIME, draft(5))
        assertTrue(c.contains("Mcc card 5") && c.contains(MediaLists.GUIDE))
        assertEquals("media-list.7.r1", MediaLists.listKey(7, 1))
    }

    // ------------------------------------------------------------------ strict answers (D651 rule 3)

    @Test fun parse_acceptsAWellFormedAnswer() {
        val p = MediaLists.parse(json(draft()))
        assertTrue(p is MediaLists.Parsed.Ok)
        assertEquals(draft(), (p as MediaLists.Parsed.Ok).entries)
    }

    @Test fun parse_refusesEveryMalformedAnswer() {
        val ok = draft().first().json().toString()
        fun one(field: String, value: String) = json(draft().drop(1)).replaceFirst("{\"cards\":[", "{\"cards\":[" + ok.replace(Regex("\"$field\":(\\[[^\\]]*\\]|\"[^\"]*\"|[^,}\\]]+)"), "\"$field\":$value") + ",")
        val bad = mapOf(
            "not json" to "cards: none",
            "an array" to "[]",
            "no cards" to "{\"list\":[]}",
            "too few" to json(draft(4)),
            "too many" to json((1..31).map { e(it, Rarity.COMMON, pos = 1) }),
            "tier unknown" to one("tier", "\"MYTHIC\""),
            "tier lowercase" to one("tier", "\"common\""),
            "pos as text" to one("pos", "\"40\""),
            "pos out of range" to one("pos", "101"),
            "pos negative" to one("pos", "-1"),
            "pos fraction" to one("pos", "40.5"),
            "spoiler as text" to one("spoiler", "\"yes\""),
            "name empty" to one("name", "\"  \""),
            "name too long" to one("name", "\"${"x".repeat(61)}\""),
            "name control" to json(draft().mapIndexed { i, x -> if (i == 0) x.copy(name = "a\u0007b") else x }),
            "why control" to json(draft().mapIndexed { i, x -> if (i == 0) x.copy(why = "a\nb") else x }),
            "why missing text" to one("why", "\"\""),
            "why too long" to one("why", "\"${"y".repeat(161)}\""),
            "src not https" to one("src", "[\"http://example.org/a\"]"),
            "src three" to one("src", "[\"https://a.org/1\",\"https://a.org/2\",\"https://a.org/3\"]"),
            "src too long" to one("src", "[\"https://a.org/${"z".repeat(300)}\"]"),
            "src not text" to one("src", "[5]"),
            "src missing" to json(draft()).replaceFirst(Regex(",\"src\":\\[[^\\]]*\\]"), ""),
            "repeated name" to json(draft(6).mapIndexed { i, x -> if (i == 5) x.copy(name = "MCC CARD 1") else x }),
            "huge" to json(draft()) + " ".repeat(MediaLists.MAX_ANSWER),
        )
        // The helper itself makes valid answers: only the changed field refuses them.
        for ((f, v) in listOf("tier" to "\"RARE\"", "pos" to "100", "spoiler" to "true", "name" to "\"Mcc other\"", "src" to "[]"))
            assertTrue("control $f", MediaLists.parse(one(f, v)) is MediaLists.Parsed.Ok)
        for ((why, text) in bad) assertTrue("must refuse: $why", MediaLists.parse(text) is MediaLists.Parsed.Bad)
        assertTrue("a re-ask may name a single card", MediaLists.parse(json(draft(1)), min = 1) is MediaLists.Parsed.Ok)
        assertTrue("no sources is allowed (the settle step weighs it)", MediaLists.parse(json(draft().map { it.copy(src = emptyList()) })) is MediaLists.Parsed.Ok)
    }

    // ------------------------------------------------------------------ settle (D547 step 3, D652)

    @Test fun settle_sameStands_oneApartNeedsASource_twoApartAskedOnce() {
        val d = draft(6)
        val c = d.mapIndexed { i, x ->
            when (i) {
                1 -> x.copy(tier = Rarity.VERY_RARE, why = "check 1")                         // RARE -> VERY_RARE, cited
                2 -> x.copy(tier = Rarity.EPIC, src = emptyList(), why = "check 2")           // VERY_RARE -> EPIC, no source
                3 -> x.copy(tier = Rarity.COMMON, why = "check 3")                            // EPIC -> COMMON: three apart
                else -> x
            }
        }
        val ask = MediaLists.settle(d, c)
        assertTrue(ask is MediaLists.Settled.Ask)
        assertEquals(listOf("Mcc card 4"), (ask as MediaLists.Settled.Ask).gaps.map { it.first.name })
        assertTrue(MediaLists.reaskBrief("Mcc Saga", MediaType.GAME, ask.gaps).contains("EPIC (reason 4) vs COMMON (check 3)"))

        val done = MediaLists.settle(d, c, listOf(e(4, Rarity.RARE).copy(why = "re-asked"))) as MediaLists.Settled.Done
        assertEquals(listOf(Rarity.COMMON, Rarity.VERY_RARE, Rarity.VERY_RARE, Rarity.RARE, Rarity.COMMON, Rarity.RARE), done.entries.map { it.tier })
        assertEquals("check 1", done.entries[1].why)
        assertEquals("re-asked", done.entries[3].why)
        assertEquals("position and spoiler stay the draft's", d.map { it.pos to it.spoiler }, done.entries.map { it.pos to it.spoiler })

        val lower = MediaLists.settle(d, c, emptyList()) as MediaLists.Settled.Done
        assertEquals("no usable re-ask: the lower tier stands", Rarity.COMMON, lower.entries[3].tier)
        val wrong = MediaLists.settle(d, c, listOf(e(9, Rarity.RARE))) as MediaLists.Settled.Done
        assertEquals("a re-ask naming another card is not used", Rarity.COMMON, wrong.entries[3].tier)
        val upward = MediaLists.settle(listOf(e(1, Rarity.COMMON)), listOf(e(1, Rarity.EPIC)), emptyList()) as MediaLists.Settled.Done
        assertEquals("the lower one also when the check is higher", Rarity.COMMON, upward.entries[0].tier)
    }

    @Test fun settle_refusesACheckOfOtherCards() {
        val d = draft(5)
        assertTrue(MediaLists.settle(d, d.drop(1)) is MediaLists.Settled.Bad)
        assertTrue(MediaLists.settle(d, d.reversed()) is MediaLists.Settled.Bad)
        assertTrue(MediaLists.settle(d, d.map { it.copy(name = it.name.uppercase()) }) is MediaLists.Settled.Done)
    }

    // ------------------------------------------------------------------ frozen list (D652 caps, steps)

    @Test fun cards_storyOrder_steps_andCaps() {
        val es = listOf(
            e(1, Rarity.DEITY, pos = 90), e(2, Rarity.DEITY, pos = 95), e(3, Rarity.DEITY, pos = 99), e(4, Rarity.DEITY, pos = 100),
            e(5, Rarity.LEGENDARY, pos = 10), e(6, Rarity.LEGENDARY, pos = 30), e(7, Rarity.LEGENDARY, pos = 50), e(8, Rarity.LEGENDARY, pos = 70),
            e(9, Rarity.COMMON, pos = 0), e(10, Rarity.COMMON, pos = 19, spoiler = true), e(11, Rarity.COMMON, pos = 20), e(12, Rarity.RARE, pos = 0),
        )
        val cs = MediaLists.cards(es)
        assertEquals((1..12).toList(), cs.map { it.ord })
        assertEquals(listOf("Mcc card 9", "Mcc card 12", "Mcc card 5", "Mcc card 10", "Mcc card 11"), cs.take(5).map { it.name })
        assertEquals(listOf(0, 0, 0, 0, 20), cs.take(5).map { it.step })
        assertEquals(100, cs.last().step)
        assertTrue(cs.first { it.name == "Mcc card 10" }.spoiler)
        assertEquals(3, cs.count { it.rarity == "DEITY" })
        assertEquals(4, cs.count { it.rarity == "LEGENDARY" })
        // The earliest extra Deity stepped down to Legendary, which pushed the earliest Legendary down to Epic.
        assertEquals("LEGENDARY", cs.first { it.name == "Mcc card 1" }.rarity)
        assertEquals("EPIC", cs.first { it.name == "Mcc card 5" }.rarity)
        val st = Cards.activate(Ledger.ensure(RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 1L), t0 - 100 * min, "update"), t0 - 50 * min)
        val a = MediaCards.install(st, 3, cs, t0)
        assertNotNull("part A accepts a settled list as it is", a)
        assertEquals(null, MediaCards.problem(a!!))
    }

    @Test fun cards_aCapStepsEachCardDownOneTierOnly() {
        // Review C1: the earliest card is an extra Deity; the Legendary cap then steps a real Legendary, never that Deity again.
        val es = listOf(e(1, Rarity.DEITY, pos = 5), e(2, Rarity.DEITY, pos = 80), e(3, Rarity.DEITY, pos = 90), e(4, Rarity.DEITY, pos = 95),
            e(5, Rarity.LEGENDARY, pos = 10), e(6, Rarity.LEGENDARY, pos = 30), e(7, Rarity.LEGENDARY, pos = 50), e(8, Rarity.LEGENDARY, pos = 70))
        val cs = MediaLists.cards(es).associateBy { it.name }
        assertEquals("LEGENDARY", cs.getValue("Mcc card 1").rarity)
        assertEquals("EPIC", cs.getValue("Mcc card 5").rarity)
        assertEquals(3, cs.values.count { it.rarity == "DEITY" }); assertEquals(4, cs.values.count { it.rarity == "LEGENDARY" })
        // Many extra Deity: the caps still hold (stepped-down Deity are used only when no real Legendary is left).
        val many = MediaLists.cards((1..9).map { e(it, Rarity.DEITY, pos = it) })
        assertEquals(listOf(3, 4, 2), listOf("DEITY", "LEGENDARY", "EPIC").map { r -> many.count { it.rarity == r } })
    }

    @Test fun settle_reaskIsClampedBetweenTheTwoVerdicts() {
        val d = listOf(e(1, Rarity.COMMON)) + draft(5).drop(1)
        val c = listOf(e(1, Rarity.EPIC)) + draft(5).drop(1)
        val high = MediaLists.settle(d, c, listOf(e(1, Rarity.DEITY))) as MediaLists.Settled.Done
        assertEquals(Rarity.EPIC, high.entries[0].tier)
        val mid = MediaLists.settle(d, c, listOf(e(1, Rarity.VERY_RARE))) as MediaLists.Settled.Done
        assertEquals(Rarity.VERY_RARE, mid.entries[0].tier)
    }

    @Test fun parse_refusesInvisibleUnicodeInNamesReasonsAndLinks() {
        for (bad in listOf("a\u202Eb", "a\u200Bb", "a\u2028b")) {
            val t = json(draft()).replaceFirst("Mcc card 1", "Mcc $bad")
            assertTrue(bad, MediaLists.parse(t) is MediaLists.Parsed.Bad)
            assertTrue("why $bad", MediaLists.parse(json(draft()).replaceFirst("reason 1", "r $bad")) is MediaLists.Parsed.Bad)
            assertTrue("src $bad", MediaLists.parse(json(draft()).replaceFirst("example.org/w/1", "example.org/$bad")) is MediaLists.Parsed.Bad)
        }
    }

    @Test fun pipeline_madeUpAnswers_endInAFrozenList() {
        val d = (MediaLists.parse(json(draft(30).mapIndexed { i, x -> x.copy(pos = i * 100 / 29) })) as MediaLists.Parsed.Ok).entries
        val c = (MediaLists.parse(json(d)) as MediaLists.Parsed.Ok).entries
        val done = MediaLists.settle(d, c) as MediaLists.Settled.Done
        val cs = MediaLists.cards(done.entries)
        assertEquals(30, cs.size)
        assertEquals(MediaCards.STEPS.toSet(), cs.map { it.step }.toSet())
        assertFalse(cs.any { it.name.isBlank() })
    }

    // ------------------------------------------------------------------ which titles want a list (D651 rule 1)

    @Test fun wanted_startedTitlesWithoutAList_onceADay() {
        fun item(id: Long, ch: Int) = Item(id = id, title = "Mcc $id", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE,
            chapter = ch, totalChapters = 100, startedAt = if (ch > 0) t0 else null)
        val st0 = Cards.activate(Ledger.ensure(RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 1L), t0 - 100 * min, "update"), t0 - 50 * min)
        val st = MediaCards.install(st0, 3, MediaLists.cards(draft(5)), t0)!!
        val done = item(5, 100).copy(status = Status.FINISHED, finishedAt = t0)
        val items = listOf(item(4, 2), item(1, 0), item(3, 5), item(2, 1), done)
        assertEquals("a finished title never asks (review C1)", listOf(2L, 4L), MediaLists.wanted(st, items, "d1").map { it.id })
        assertEquals(listOf(4L), MediaLists.wanted(st, items, "d1", mapOf(2L to "d1")).map { it.id })
        assertEquals(listOf(2L, 4L), MediaLists.wanted(st, items, "d2", mapOf(2L to "d1")).map { it.id })
    }
}

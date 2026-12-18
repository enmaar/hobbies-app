package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Media cards C1/C2 (D650–D657): the brief, the strict reading of the recipe answers (P5-PICb2 §4), settle, caps,
 * spoilers and the frozen list with its backs, on a made-up title ("Mcc Saga") and made-up cards only.
 */
class MediaListsTest {
    private val t0 = 1_797_480_000_000L
    private val min = 60_000L

    private fun e(n: Int, tier: Rarity, at: Int = n * 3, src: List<String> = listOf("https://example.org/w/$n")) =
        MediaLists.Entry("Mcc card $n", tier, at, "reason $n", src, "a made-up role $n", "a made-up scene $n")

    private fun list(es: List<MediaLists.Entry>) = """{"v":1,"entries":[${es.joinToString(",") { it.json().toString() }}]}"""
    private fun check(vs: List<MediaLists.Verdict>) = """{"v":1,"verdicts":[${vs.joinToString(",") {
        """{"name":${kotlinx.serialization.json.JsonPrimitive(it.name)},"tier":"${it.tier.name}","agree":${it.agree},"why":${kotlinx.serialization.json.JsonPrimitive(it.why)},"sources":[${it.src.joinToString(",") { s -> "\"$s\"" }}]}"""
    }}]}"""

    private fun draft(n: Int = 10) = (1..n).map { e(it, Rarity.entries[(it - 1) % 4]) }
    private fun agreeing(d: List<MediaLists.Entry>) = d.map { MediaLists.Verdict(it.name, it.tier, true, "agreed", emptyList()) }

    private fun hero() = Cards.activate(Ledger.ensure(RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 1L), t0 - 100 * min, "update"), t0 - 50 * min)

    // ------------------------------------------------------------------ the request (D651, m2)

    @Test fun brief_onlyTitleAndMedia_cleanAndClipped() {
        assertEquals(mapOf("title" to "Mcc Saga 2", "media" to "manga"), MediaLists.briefFields(" Mcc\u202E Saga\n 2 ", MediaType.MANGA))
        assertEquals("book", MediaLists.briefFields("Mcc", MediaType.EBOOK)!!["media"])
        assertEquals(setOf("audiobook", "manga", "book", "game", "anime", "series"), MediaType.entries.map { MediaLists.mediaOf(it) }.toSet())
        assertNull(MediaLists.briefFields(" \u0007 ", MediaType.GAME))
        val long = "a".repeat(199) + "\uD83D\uDE00" + "b"
        assertEquals("never a cut surrogate pair", 199, MediaLists.cleanTitle(long)!!.length)
        assertEquals(200, MediaLists.cleanTitle("x".repeat(250))!!.length)
    }

    // ------------------------------------------------------------------ strict answers (m1)

    @Test fun parseList_acceptsTheRecipeFormat() {
        val p = MediaLists.parseList(list(draft()))
        assertEquals(draft(), (p as MediaLists.Parsed.Ok).value)
        assertTrue("one card is a list", MediaLists.parseList(list(draft(1))) is MediaLists.Parsed.Ok)
        assertTrue("role and scene may be empty", MediaLists.parseList(list(draft().map { it.copy(role = "", scene = "") })) is MediaLists.Parsed.Ok)
    }

    @Test fun parseList_dropsABadLinkOnly() {
        val p = MediaLists.parseList(list(listOf(e(1, Rarity.RARE, src = listOf("http://example.org/a", "https://example.org/b")))))
        assertEquals(listOf("https://example.org/b"), (p as MediaLists.Parsed.Ok).value[0].src)
        val dup = MediaLists.parseList(list(listOf(e(1, Rarity.RARE, src = listOf("https://example.org/b", "https://example.org/b")))))
        assertEquals(listOf("https://example.org/b"), (dup as MediaLists.Parsed.Ok).value[0].src)
    }

    @Test fun parseList_refusesEveryMalformedAnswer() {
        val good = list(draft())
        val bad = mapOf(
            "not json" to "cards: none",
            "an array" to "[]",
            "old C1 format" to """{"cards":[]}""",
            "no version" to good.replace("\"v\":1,", ""),
            "version 2" to good.replace("\"v\":1,", "\"v\":2,"),
            "version as text" to good.replace("\"v\":1,", "\"v\":\"1\","),
            "extra top field" to good.replace("\"v\":1,", "\"v\":1,\"x\":1,"),
            "empty" to list(emptyList()),
            "too many" to list((1..31).map { e(it, Rarity.COMMON, at = 1) }),
            "tier unknown" to good.replaceFirst("\"COMMON\"", "\"MYTHIC\""),
            "at as text" to good.replaceFirst("\"at\":3", "\"at\":\"3\""),
            "at fraction" to good.replaceFirst("\"at\":3", "\"at\":3.5"),
            "at out of range" to good.replaceFirst("\"at\":3", "\"at\":101"),
            "extra card field" to good.replaceFirst("\"at\":3", "\"at\":3,\"spoiler\":true"),
            "missing role" to good.replaceFirst("\"role\":\"a made-up role 1\",", ""),
            "name too long" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(name = "x".repeat(61)) else x }),
            "name control" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(name = "a\u0007b") else x }),
            "name control" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(name = "a\u0007b") else x }),
            "name only spaces" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(name = " \u200B ") else x }),
            "why empty" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(why = "") else x }),
            "why too long" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(why = "y".repeat(201)) else x }),
            "role too long" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(role = "y".repeat(121)) else x }),
            "scene too long" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(scene = "y".repeat(201)) else x }),
            "three sources" to list(draft().mapIndexed { i, x -> if (i == 0) x.copy(src = listOf("https://a.org/1", "https://a.org/2", "https://a.org/3")) else x }),
            "repeated name" to list(draft(6).mapIndexed { i, x -> if (i == 5) x.copy(name = "MCC CARD 1") else x }),
            "four Deity" to list((1..4).map { e(it, Rarity.DEITY) }),
            "five Legendary" to list((1..5).map { e(it, Rarity.LEGENDARY) }),
            "huge" to good + " ".repeat(MediaLists.MAX_ANSWER),
        )
        for ((why, text) in bad) assertTrue("must refuse: $why", MediaLists.parseList(text) is MediaLists.Parsed.Bad)
    }

    @Test fun parseCheck_mustMatchItsDraftExactly() {
        val d = draft(5)
        assertTrue(MediaLists.parseCheck(check(agreeing(d)), d) is MediaLists.Parsed.Ok)
        val off = agreeing(d).mapIndexed { i, v -> if (i == 1) v.copy(tier = Rarity.EPIC, agree = false) else v }
        assertTrue(MediaLists.parseCheck(check(off), d) is MediaLists.Parsed.Ok)
        val bad = mapOf(
            "one missing" to check(agreeing(d).drop(1)),
            "other order" to check(agreeing(d).reversed()),
            "other name" to check(agreeing(d).mapIndexed { i, v -> if (i == 0) v.copy(name = "MCC CARD 1") else v }),
            "agree but other tier" to check(agreeing(d).mapIndexed { i, v -> if (i == 0) v.copy(tier = Rarity.DEITY) else v }),
            "disagree but same tier" to check(agreeing(d).mapIndexed { i, v -> if (i == 0) v.copy(agree = false) else v }),
            "list format" to list(d),
        )
        for ((why, text) in bad) assertTrue("must refuse: $why", MediaLists.parseCheck(text, d) is MediaLists.Parsed.Bad)
    }

    // ------------------------------------------------------------------ settle (D652, D657)

    @Test fun settle_sameStands_oneApartNeedsASource_twoApartLowerStands() {
        val d = draft(6)
        val c = agreeing(d).mapIndexed { i, v ->
            when (i) {
                1 -> v.copy(tier = Rarity.VERY_RARE, agree = false, why = "check 1", src = listOf("https://example.org/c1")) // RARE -> VERY_RARE, cited
                2 -> v.copy(tier = Rarity.EPIC, agree = false, why = "check 2")                                           // VERY_RARE -> EPIC, no source
                3 -> v.copy(tier = Rarity.COMMON, agree = false, why = "check 3")                                         // EPIC -> COMMON
                4 -> v.copy(tier = Rarity.VERY_RARE, agree = false, why = "check 4")                                      // COMMON -> VERY_RARE
                else -> v
            }
        }
        val s = MediaLists.settle(d, c)
        assertEquals(listOf(Rarity.COMMON, Rarity.VERY_RARE, Rarity.VERY_RARE, Rarity.COMMON, Rarity.COMMON, Rarity.RARE), s.map { it.tier })
        assertEquals("check 1", s[1].why); assertEquals(listOf("https://example.org/c1"), s[1].src)
        assertEquals("check 3", s[3].why)
        assertEquals("the lower draft stands with its own reason", "reason 5", s[4].why)
        assertEquals("position, role, scene stay the draft's", d.map { Triple(it.at, it.role, it.scene) }, s.map { Triple(it.at, it.role, it.scene) })
    }

    // ------------------------------------------------------------------ frozen list (caps, steps, D656, backs)

    @Test fun cards_storyOrder_steps_capsOneTier_spoilers_andBacks() {
        val es = listOf(e(1, Rarity.DEITY, at = 5), e(2, Rarity.DEITY, at = 80), e(3, Rarity.DEITY, at = 90), e(4, Rarity.DEITY, at = 95),
            e(5, Rarity.LEGENDARY, at = 10), e(6, Rarity.LEGENDARY, at = 30), e(7, Rarity.LEGENDARY, at = 50), e(8, Rarity.LEGENDARY, at = 70),
            e(9, Rarity.EPIC, at = 60), e(10, Rarity.COMMON, at = 0))
        val cs = MediaLists.cards(es)
        val by = cs.associateBy { it.name }
        assertEquals((1..10).toList(), cs.map { it.ord })
        assertEquals("Mcc card 10", cs[0].name)
        assertEquals("one step down only", "LEGENDARY", by.getValue("Mcc card 1").rarity)
        assertEquals("EPIC", by.getValue("Mcc card 5").rarity)
        assertEquals(3, cs.count { it.rarity == "DEITY" }); assertEquals(4, cs.count { it.rarity == "LEGENDARY" })
        assertEquals(listOf(0, 0, 0, 20, 40), cs.take(5).map { it.step })
        assertEquals("D656 by the capped tier", setOf("Mcc card 7", "Mcc card 8", "Mcc card 2", "Mcc card 3", "Mcc card 4"), cs.filter { it.spoiler }.map { it.name }.toSet())
        assertEquals("reason 6", by.getValue("Mcc card 6").why)
        assertEquals(listOf("https://example.org/w/6"), by.getValue("Mcc card 6").src)
        assertEquals("a made-up scene 6", by.getValue("Mcc card 6").scene)
        val many = MediaLists.cards((1..9).map { e(it, Rarity.DEITY, at = it) })
        assertEquals(listOf(3, 4, 2), listOf("DEITY", "LEGENDARY", "EPIC").map { r -> many.count { it.rarity == r } })
        val a = MediaCards.install(hero(), 3, cs, t0)
        assertNotNull("part A accepts the settled list with its backs", a)
        assertNull(MediaCards.problem(a!!))
        assertEquals("reason 6", a.cards.media.sets[3]!!.cards.first { it.name == "Mcc card 6" }.why)
    }

    @Test fun backs_areCheckedWhenSaved() {
        val ok = MediaLists.cards(draft(5))
        for ((why, bad) in mapOf(
            "why too long" to ok.map { it.copy(why = "w".repeat(201)) },
            "why control" to ok.map { it.copy(why = "a\nb") },
            "why blank" to ok.map { it.copy(why = "  ") },
            "three links" to ok.map { it.copy(src = listOf("https://a.org/1", "https://a.org/2", "https://a.org/3")) },
            "http link" to ok.map { it.copy(src = listOf("http://a.org/1")) },
            "repeated link" to ok.map { it.copy(src = listOf("https://a.org/1", "https://a.org/1")) },
            "role too long" to ok.map { it.copy(role = "r".repeat(121)) },
        )) assertNull("must refuse: $why", MediaCards.install(hero(), 3, bad, t0))
        assertNotNull(MediaCards.install(hero(), 3, ok, t0))
        assertNotNull("a list without backs (v30) still installs", MediaCards.install(hero(), 3, ok.map { it.copy(why = "", src = emptyList(), role = "", scene = "") }, t0))
    }

    // ------------------------------------------------------------------ which titles may get a new list (D657)

    @Test fun wanted_startedUnfinishedWithoutAList_notBlocked() {
        fun item(id: Long, ch: Int) = Item(id = id, title = "Mcc $id", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE,
            chapter = ch, totalChapters = 100, startedAt = if (ch > 0) t0 else null)
        val st = MediaCards.install(hero(), 3, MediaLists.cards(draft(5)), t0)!!
        val done = item(5, 100).copy(status = Status.FINISHED, finishedAt = t0)
        val items = listOf(item(4, 2), item(1, 0), item(3, 5), item(2, 1), done)
        assertEquals(listOf(2L, 4L), MediaLists.wanted(st, items).map { it.id })
        assertEquals("a refused or failed title is never asked again by itself", listOf(4L), MediaLists.wanted(st, items, setOf(2L)).map { it.id })
    }
}

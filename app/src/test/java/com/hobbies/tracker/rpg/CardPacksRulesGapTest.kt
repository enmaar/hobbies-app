package com.hobbies.tracker.rpg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Locale

/**
 * Test-gap pass 2 (tests only): the pure card-pack rules that P514bTest reaches only through whole ZIP installs.
 * Every refusal branch of the manifest check, the registry check (a damaged or hostile backup section), the update rules
 * (D477), the drop switch steps (D238) and the drop pool by moment. No production code changes.
 */
class CardPacksRulesGapTest {
    private val sha1 = "a".repeat(64)
    private val sha2 = "b".repeat(64)

    private fun set(id: String = "s1", title: String = "Set one", completion: String? = null) = CardPacks.SetDef(id, title, completion)
    private fun def(id: String = "c1", name: String = "Card one", set: String = "s1", rarity: String = "COMMON", kind: String = "CHARACTER",
                    image: String = "cards/$id.png", spoiler: Boolean = false, mythic: Boolean = false) =
        CardPacks.CardDef(id, name, set, rarity, kind, image, spoiler, mythic)
    private fun manifest(ns: String = "my-pack", version: Int = 1, title: String = "My pack", rights: String? = null,
                         sets: List<CardPacks.SetDef> = listOf(set()), cards: List<CardPacks.CardDef> = listOf(def())) =
        CardPacks.Manifest(CardPacks.FORMAT, ns, version, title, rights, sets, cards)

    private fun checked(m: CardPacks.Manifest, msha: String = sha1, pic: (CardPacks.CardDef) -> String = { sha1 }) =
        CardPacks.Checked(m, msha, m.cards.associate { it.image to CardPacks.Image(it.image, pic(it), 1000, "image/png", 512, 512) })

    private fun refusedBy(block: () -> Unit): String = try { block(); fail("expected a refusal"); "" } catch (e: CardPacks.Refused) { e.message ?: "" }

    // ---------------------------------------------------------------- names and plain text

    @Test fun reservedNamesCoverBuiltInSetsIdKindsAndHobbiesPrefixAnyCase() {
        val all = listOf("ff9", "ffx", "so3", "crd", "ent", "craft", "run", "enc", "rwd", "ast", "job", "imp", "pack", "cpk", "set", "undo", "fix", "drop", "kill", "chest", "level", "shop")
        for (n in all + all.map { it.uppercase() } + listOf("hobbies", "hobbies-extra", "HOBBIESx")) assertTrue(n, CardPacks.reserved(n))
        for (n in listOf("my-pack", "ff10", "crafty", "packs", "hobby")) assertFalse(n, CardPacks.reserved(n))
    }

    @Test fun textOkRefusesEmptyTooLongPaddedAndControlCharacters() {
        assertTrue(CardPacks.textOk("Fine", 10))
        assertTrue(CardPacks.textOk("x".repeat(10), 10))
        assertFalse(CardPacks.textOk(null, 10))
        assertFalse(CardPacks.textOk("", 10))
        assertFalse(CardPacks.textOk("x".repeat(11), 10))
        assertFalse(CardPacks.textOk(" padded", 10))
        assertFalse(CardPacks.textOk("tab\there", 20))
        assertFalse(CardPacks.textOk("bell\u0007", 20))
    }

    @Test fun idsAreNamespacedTheSameWayEverywhere() {
        assertEquals("my-pack:c1", CardPacks.fullId("my-pack", "c1"))
        assertEquals("pack.my-pack.c1", CardPacks.assetId("my-pack", "c1"))
        assertEquals("cpk:my-pack:c1", CardPacks.ref("my-pack", "c1"))
    }

    @Test fun zipEntryNamesOnlyManifestCardsFolderAndPictures() {
        assertNull(CardPacks.nameProblem("pack.json"))
        assertNull(CardPacks.nameProblem("cards/"))
        assertNull(CardPacks.nameProblem("cards/a_b-1.png"))
        assertNull(CardPacks.nameProblem("cards/x.webp"))
        val bad = listOf("", "x".repeat(201), "/etc/passwd", "cards\\a.png", "c:a.png", "cards/a\u0000.png", "cards/../a.png", "./pack.json",
            "cards//a.png", "cards/a.jpg", "cards/A.png", "cards/sub/a.png", "readme.txt", "cards/-a.png")
        for (n in bad) assertNotNull("should refuse '$n'", CardPacks.nameProblem(n))
    }

    // ---------------------------------------------------------------- the manifest check (every refusal)

    @Test fun aValidManifestPasses() = assertNull(CardPacks.manifestProblem(manifest(rights = "Made by me", sets = listOf(set(completion = "Done!")))))

    @Test fun everyManifestRefusalHasItsOwnPlainLine() {
        val cases = listOf(
            manifest().copy(format = 2) to "newer",
            manifest(ns = "ab") to "namespace",
            manifest(ns = "Bad_NS") to "namespace",
            manifest(ns = "craft") to "reserved",
            manifest(version = 0) to "version",
            manifest(version = 1_000_001) to "version",
            manifest(title = "") to "title",
            manifest(rights = " x") to "rights",
            manifest(sets = emptyList()) to "must have 1-50 sets",
            manifest(sets = (1..51).map { set("s$it") }, cards = (1..51).map { def("c$it", set = "s$it") }) to "must have 1-50 sets",
            manifest(cards = emptyList()) to "must have 1-500 cards",
            manifest(cards = (1..501).map { def("c$it") }) to "must have 1-500 cards",
            manifest(sets = listOf(set("s1"), set("s1"))) to "set in this card pack has a bad or repeated id",
            manifest(sets = listOf(set("S1"))) to "bad or repeated id",
            manifest(sets = listOf(set(title = "x".repeat(61)))) to "set title",
            manifest(sets = listOf(set(completion = "\n"))) to "completion title",
            manifest(cards = listOf(def("c1"), def("c1"))) to "card in this card pack has a bad or repeated id",
            manifest(cards = listOf(def(name = "x".repeat(61)))) to "card name",
            manifest(cards = listOf(def(set = "nope"))) to "names a set",
            manifest(cards = listOf(def(rarity = "LEGENDARYX"))) to "unknown rarity",
            manifest(cards = listOf(def(kind = "DRAGONX"))) to "unknown kind",
            manifest(cards = listOf(def(image = "../c1.png"))) to "outside its cards folder",
            manifest(sets = listOf(set("s1"), set("s2"))) to "has no cards",
        )
        for ((m, word) in cases) {
            val p = CardPacks.manifestProblem(m)
            assertNotNull("expected a refusal containing '$word'", p)
            assertTrue("'$p' should mention '$word'", p!!.contains(word))
        }
    }

    // ---------------------------------------------------------------- install, update, remove, drops

    private fun installed(m: CardPacks.Manifest = manifest(), drops: Boolean = false, now: Long = 100) =
        CardPacks.install(CardPacks.Registry(), checked(m), drops, now)

    @Test fun freshInstallIsOneGenerationWithNoDropsUntilSwitchedOn() {
        val r = installed()
        assertEquals(1L, r.gen)
        val p = r.pack("my-pack")!!
        assertTrue(p.installed)
        assertTrue(p.steps.isEmpty())
        assertTrue(CardPacks.poolAt(r, Long.MAX_VALUE).isEmpty())
        assertNull(CardPacks.problem(r))
        // The preview of a new pack shows drops off first (D238 opt-in).
        assertFalse(CardPacks.plan(CardPacks.Registry(), checked(manifest())).dropsDefault)
    }

    @Test fun dropSwitchAppendsStepsAndTheOldMomentKeepsItsOwnPool() {
        val m = manifest(cards = listOf(def("c1"), def("c2", mythic = true), def("c3", rarity = "RARE")))
        var r = installed(m)
        r = CardPacks.setDrops(r, "my-pack", true, 200)
        // Mythic cards never drop (one of a kind).
        assertEquals(listOf("my-pack:c1", "my-pack:c3"), CardPacks.poolAt(r, 200))
        assertTrue(CardPacks.poolAt(r, 199).isEmpty())
        // Same value again: nothing changes, no new generation.
        assertEquals(r, CardPacks.setDrops(r, "my-pack", true, 250))
        r = CardPacks.setDrops(r, "my-pack", false, 300)
        assertTrue(CardPacks.poolAt(r, 300).isEmpty())
        assertEquals(2, CardPacks.poolAt(r, 299).size)
        assertNull(CardPacks.problem(r))
    }

    @Test fun aClockSetBackNeverWritesAStepBeforeTheLastOne() {
        var r = CardPacks.setDrops(installed(), "my-pack", true, 500)
        r = CardPacks.setDrops(r, "my-pack", false, 10)
        val steps = r.pack("my-pack")!!.steps
        assertEquals(listOf(500L, 500L), steps.map { it.at })
        assertNull(CardPacks.problem(r))
    }

    @Test fun removeKeepsTheCardsButStopsDropsAndCannotRemoveTwice() {
        var r = CardPacks.setDrops(installed(), "my-pack", true, 200)
        r = CardPacks.remove(r, "my-pack", 300)
        val p = r.pack("my-pack")!!
        assertFalse(p.installed)
        assertFalse(p.drops)
        assertEquals(1, p.cards.size)
        assertTrue(CardPacks.poolAt(r, 300).isEmpty())
        assertTrue(refusedBy { CardPacks.remove(r, "my-pack", 400) }.contains("isn't installed"))
        assertTrue(refusedBy { CardPacks.setDrops(r, "my-pack", true, 400) }.contains("isn't installed"))
        assertTrue(refusedBy { CardPacks.remove(CardPacks.Registry(), "other", 1) }.contains("isn't installed"))
    }

    @Test fun removeWithAClockSetBackNeverGoesBeforeTheLastChange() {
        val r = CardPacks.remove(CardPacks.setDrops(installed(), "my-pack", true, 500), "my-pack", 10)
        val p = r.pack("my-pack")!!
        assertEquals(500L, p.removedAt)
        assertEquals(500L, p.updatedAt)
        assertNull(CardPacks.problem(r))
    }

    @Test fun theDropSwitchCannotChangeMoreThanMaxStepsTimes() {
        var r = installed()
        var t = 1000L
        // Each on or off appends one step; the 1001st change is refused.
        repeat(CardPacks.MAX_STEPS) { i -> r = CardPacks.setDrops(r, "my-pack", i % 2 == 0, t++) }
        assertEquals(CardPacks.MAX_STEPS, r.pack("my-pack")!!.steps.size)
        assertTrue(refusedBy { CardPacks.setDrops(r, "my-pack", CardPacks.MAX_STEPS % 2 == 0, t) }.contains("too often"))
    }

    @Test fun poolAtListsPacksInNameOrder() {
        var r = CardPacks.setDrops(installed(manifest(ns = "zeta-pack")), "zeta-pack", true, 200)
        r = CardPacks.setDrops(CardPacks.install(r, checked(manifest(ns = "alpha-pack")), false, 300), "alpha-pack", true, 400)
        assertEquals(listOf("alpha-pack:c1", "zeta-pack:c1"), CardPacks.poolAt(r, 400))
        assertEquals(listOf("zeta-pack:c1"), CardPacks.poolAt(r, 399))
    }

    @Test fun sameOrLowerVersionIsRefusedWhileInstalled() {
        val r = installed()
        assertTrue(refusedBy { CardPacks.plan(r, checked(manifest())) }.contains("already installed"))
    }

    @Test fun updateCarriesDropsRetiresMissingCardsAndKeepsTheirSet() {
        val v1 = manifest(sets = listOf(set("s1"), set("s2", "Old set")), cards = listOf(def("c1"), def("c2", set = "s2", name = "Gone")))
        var r = CardPacks.setDrops(installed(v1), "my-pack", true, 150)
        val v2 = manifest(version = 2, cards = listOf(def("c1", name = "Renamed"), def("c3", name = "New")))
        val plan = CardPacks.plan(r, checked(v2, sha2))
        assertEquals(CardPacks.How.UPDATE, plan.how)
        assertEquals(1, plan.from)
        assertTrue(plan.dropsDefault)
        assertEquals(listOf("New"), plan.added)
        assertEquals(listOf("Renamed"), plan.renamed)
        assertEquals(listOf("Gone"), plan.retired)
        r = CardPacks.install(r, checked(v2, sha2), true, 300)
        val p = r.pack("my-pack")!!
        assertTrue(p.card("c2")!!.retired)
        // The retired card's set stays so its owned copies still have a home.
        assertTrue(p.sets.any { it.id == "s2" })
        // Unchanged picture bytes keep the library version they came with.
        assertEquals(1, p.card("c1")!!.av)
        assertEquals(2, p.card("c3")!!.av)
        assertEquals(listOf("my-pack:c1", "my-pack:c3"), CardPacks.poolAt(r, 300))
        assertEquals(listOf("my-pack:c1", "my-pack:c2"), CardPacks.poolAt(r, 299))
        assertNull(CardPacks.problem(r))
    }

    @Test fun aRetiredCardComingBackIsListedAsBack() {
        var r = installed(manifest(cards = listOf(def("c1"), def("c2", name = "Returns"))))
        r = CardPacks.install(r, checked(manifest(version = 2, cards = listOf(def("c1")))), false, 200)
        val plan = CardPacks.plan(r, checked(manifest(version = 3, cards = listOf(def("c1"), def("c2", name = "Returns")))))
        assertEquals(listOf("Returns"), plan.back)
        assertTrue(plan.added.isEmpty())
    }

    @Test fun spoilerNamesAreNeverListedInThePreview() {
        val r = installed(manifest(cards = listOf(def("c1"), def("c2", spoiler = true, name = "Secret old"))))
        val v2 = manifest(version = 2, cards = listOf(def("c1"), def("c9", spoiler = true, name = "Secret new")))
        val plan = CardPacks.plan(r, checked(v2))
        assertEquals(1, plan.spoilers)
        val shown = plan.added + plan.renamed + plan.retired + plan.back
        assertFalse(shown.any { it.startsWith("Secret") })
    }

    @Test fun rarityAndOneOfAKindNeverChangeInAnUpdate() {
        val r = installed()
        assertTrue(refusedBy { CardPacks.plan(r, checked(manifest(version = 2, cards = listOf(def(rarity = "RARE"))))) }.contains("rarity"))
        assertTrue(refusedBy { CardPacks.plan(r, checked(manifest(version = 2, cards = listOf(def(mythic = true))))) }.contains("one-of-a-kind"))
    }

    @Test fun reinstallRulesAfterRemoval() {
        val r = CardPacks.remove(installed(), "my-pack", 200)
        // The very same file comes back.
        assertEquals(CardPacks.How.REINSTALL, CardPacks.plan(r, checked(manifest())).how)
        // Same version with another manifest: refused.
        assertTrue(refusedBy { CardPacks.plan(r, checked(manifest(title = "Changed"), sha2)) }.contains("same file or a higher version"))
        // Same version, same manifest, other picture bytes: refused (would collide with kept pictures).
        assertTrue(refusedBy { CardPacks.plan(r, checked(manifest(), sha1) { sha2 }) }.contains("other pictures"))
        // Higher version: fine, and comes back with drops off unless chosen.
        val plan = CardPacks.plan(r, checked(manifest(version = 2), sha2))
        assertEquals(CardPacks.How.REINSTALL, plan.how)
        assertFalse(plan.dropsDefault)
        val back = CardPacks.install(r, checked(manifest(version = 2), sha2), false, 300)
        assertTrue(back.pack("my-pack")!!.installed)
        assertEquals(100L, back.pack("my-pack")!!.installedAt)
    }

    @Test fun anUpdateMayBringNewPictureBytesUnderItsNewVersion() {
        // c1 was kept as library version 1; version 2 with other bytes stores them as version 2 (no collision).
        val r = installed()
        assertEquals(CardPacks.How.UPDATE, CardPacks.plan(r, checked(manifest(version = 2), sha2) { sha2 }).how)
        assertEquals(2, CardPacks.install(r, checked(manifest(version = 2), sha2) { sha2 }, false, 200).pack("my-pack")!!.card("c1")!!.av)
    }

    @Test fun theFiftyFirstPackIsRefused() {
        var r = CardPacks.Registry()
        for (i in 1..CardPacks.MAX_PACKS) r = CardPacks.install(r, checked(manifest(ns = String.format(Locale.ROOT, "pack-%03d", i))), false, 100L + i)
        assertTrue(refusedBy { CardPacks.plan(r, checked(manifest(ns = "pack-999"))) }.contains("most card packs"))
        // An update of one already there is still fine.
        assertEquals(CardPacks.How.UPDATE, CardPacks.plan(r, checked(manifest(ns = "pack-001", version = 2))).how)
    }

    // ---------------------------------------------------------------- the registry check (backup / phone file)

    private fun okPack() = installed().pack("my-pack")!!
    private fun reg(vararg p: CardPacks.Pack) = CardPacks.Registry(gen = 1, packs = p.toList())

    @Test fun everyRegistryRefusal() {
        val p = okPack()
        val c = p.cards.first()
        val cases = listOf(
            CardPacks.Registry(format = 2) to "newer",
            CardPacks.Registry(gen = -1) to "count",
            CardPacks.Registry(packs = (1..51).map { p.copy(ns = String.format(Locale.ROOT, "pack-%03d", it)) }) to "too many",
            reg(p, p) to "twice",
            reg(p.copy(ns = "craft")) to "invalid name",
            reg(p.copy(ns = "x")) to "invalid name",
            reg(p.copy(version = 0)) to "invalid details",
            reg(p.copy(title = "")) to "invalid details",
            reg(p.copy(rights = "\u0001")) to "invalid details",
            reg(p.copy(sha256 = "zz")) to "invalid details",
            reg(p.copy(installedAt = 0)) to "invalid details",
            reg(p.copy(updatedAt = p.installedAt - 1)) to "invalid details",
            reg(p.copy(removedAt = -1)) to "invalid details",
            reg(p.copy(removedAt = p.installedAt - 1)) to "invalid details",
            reg(p.copy(sets = emptyList())) to "invalid sets",
            reg(p.copy(sets = p.sets + p.sets)) to "invalid sets",
            reg(p.copy(sets = listOf(set("BAD")))) to "invalid sets",
            reg(p.copy(cards = emptyList())) to "invalid cards",
            reg(p.copy(cards = p.cards + p.cards)) to "invalid cards",
            reg(p.copy(cards = listOf(c.copy(set = "nope")))) to "invalid cards",
            reg(p.copy(cards = listOf(c.copy(rarity = "X")))) to "invalid cards",
            reg(p.copy(cards = listOf(c.copy(kind = "X")))) to "invalid cards",
            reg(p.copy(cards = listOf(c.copy(sha256 = "x")))) to "invalid pictures",
            reg(p.copy(cards = listOf(c.copy(bytes = 0)))) to "invalid pictures",
            reg(p.copy(cards = listOf(c.copy(bytes = CardPacks.MAX_IMAGE + 1)))) to "invalid pictures",
            reg(p.copy(cards = listOf(c.copy(mime = "image/gif")))) to "invalid pictures",
            reg(p.copy(cards = listOf(c.copy(width = 100)))) to "invalid pictures",
            reg(p.copy(cards = listOf(c.copy(height = 4096)))) to "invalid pictures",
            reg(p.copy(cards = listOf(c.copy(av = 2)))) to "invalid pictures",
            reg(p.copy(cards = listOf(c.copy(retired = true)))) to "without current cards",
            reg(p.copy(steps = List(CardPacks.MAX_STEPS + 1) { CardPacks.Step(1L + it, emptyList()) })) to "too many drop changes",
            reg(p.copy(steps = listOf(CardPacks.Step(5, emptyList()), CardPacks.Step(4, emptyList())))) to "out of order",
            reg(p.copy(steps = listOf(CardPacks.Step(0, emptyList())))) to "out of order",
            reg(p.copy(drops = true, steps = listOf(CardPacks.Step(5, listOf("c1", "c1"))))) to "invalid drop changes",
            reg(p.copy(drops = true, steps = listOf(CardPacks.Step(5, listOf("zz"))))) to "invalid drop changes",
            reg(p.copy(steps = listOf(CardPacks.Step(5, listOf("c1"))))) to "drops while it is off",
            reg(p.copy(drops = true)) to "don't match",
            reg(p.copy(removedAt = p.installedAt, drops = true)) to "drops while it is off",
        )
        for ((r, word) in cases) {
            val why = CardPacks.problem(r)
            assertNotNull("expected '$word'", why)
            assertTrue("'$why' should mention '$word'", why!!.contains(word))
        }
    }

    @Test fun mythicCardsInADropStepAreRefused() {
        val r = installed(manifest(cards = listOf(def("c1"), def("c2", mythic = true))))
        val p = r.pack("my-pack")!!
        assertEquals("a card pack with invalid drop changes", CardPacks.problem(reg(p.copy(drops = true, steps = listOf(CardPacks.Step(5, listOf("c1", "c2")))))))
    }

    @Test fun encodeIsStableAndDecodeIsStrict() {
        val r = CardPacks.setDrops(installed(), "my-pack", true, 200)
        val text = CardPacks.encode(r)
        assertEquals(r, CardPacks.decode(text))
        assertEquals(CardPacks.fingerprint(r), CardPacks.fingerprint(CardPacks.decode(text)))
        // A field this app doesn't know refuses the file.
        try { CardPacks.decode(text.replaceFirst("{", "{\"extra\":1,")); fail("unknown field accepted") } catch (_: Exception) {}
        // A damaged but well-formed registry refuses too.
        try { CardPacks.decode(text.replace("\"gen\":2", "\"gen\":-3")); fail("bad gen accepted") } catch (_: IllegalArgumentException) {}
    }

    @Test fun encodeSortsPacksSoTheFingerprintIgnoresOrder() {
        var r = installed(manifest(ns = "zeta-pack"))
        r = CardPacks.install(r, checked(manifest(ns = "alpha-pack")), false, 200)
        val shuffled = r.copy(packs = r.packs.reversed())
        assertEquals(CardPacks.fingerprint(r), CardPacks.fingerprint(shuffled))
    }
}

package com.hobbies.tracker.museum

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Bal
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.CompletionRecord
import com.hobbies.tracker.rpg.Encounter
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.LedgerCheckpoint
import com.hobbies.tracker.rpg.LedgerEntry
import com.hobbies.tracker.rpg.RewardLedger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StableRewards
import com.hobbies.tracker.rpg.StickerSet
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.TitleRuns
import com.hobbies.tracker.rpg.WardrobeLook
import com.hobbies.tracker.rpg.WardrobeState
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.story.StoryView
import com.hobbies.tracker.story.VisibleFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.hobbies.tracker.data.DayClock
import com.hobbies.tracker.rpg.CardBook
import com.hobbies.tracker.rpg.CardCat
import com.hobbies.tracker.rpg.CardShelf
import org.junit.Test
import java.io.File
import java.time.ZoneId

/** P6-08 (save-free part of P6-08+09): museum read model, collections, export, codex and the switch. */
class MuseumTest {
    private val day = 86_400_000L
    private val now = 1_765_800_000_000L
    private val zone = ZoneId.of("Europe/Brussels")
    private val clock = DayClock(fallback = zone)

    private fun item(id: Long, status: Status = Status.FINISHED, finishedAt: Long? = now - id * day, rating: Int? = null,
                     type: MediaType = MediaType.MANGA, moment: Moment = Moment.QUICK, favorite: Boolean? = null, note: String? = null) =
        Item(id = id, title = "T$id", type = type, moment = moment, status = status, finishedAt = finishedAt, rating = rating, favorite = favorite, note = note)

    private fun catalogText(): String = listOf(File("src/main/assets/${Collections.ASSET}"), File("app/src/main/assets/${Collections.ASSET}")).first { it.exists() }.readText()
    private fun shipped() = Collections.sets(Collections.parse(catalogText()))
    private fun progressOf(slug: String, items: List<Item>, hero: RpgState?) = Collections.progress(shipped(), items, hero).first { it.set.def.slug == slug }

    // ------------------------------------------------------------------ switch

    @Test fun museumIsOnInBothAppsAfterTheSwitchOn() {
        assertTrue(Museum.enabledFor(isTest = true))
        assertTrue(Museum.enabledFor(isTest = false)) // P6-09 switch-on: the real app too
    }

    // ------------------------------------------------------------------ catalog

    @Test fun shippedCatalogHasNoProblemsAndEverySetIsShown() {
        val c = Collections.parse(catalogText())
        assertEquals(emptyList<String>(), Collections.problems(c))
        assertEquals(c.sets.size, Collections.sets(c).size)
        c.sets.forEach { assertTrue(it.id.startsWith("col:")) }
    }

    @Test fun brokenSetsAreReportedAndLeftOutNotHalfShown() {
        val c = Collections.Catalog(1, listOf(
            Collections.Def("good", 1, "Good", "", Collections.Rule("finish"), listOf(1, 2)),
            Collections.Def("Bad Slug", 1, "x", "", Collections.Rule("finish"), listOf(1)),
            Collections.Def("falling", 1, "x", "", Collections.Rule("finish"), listOf(3, 2)),
            Collections.Def("both", 1, "x", "", Collections.Rule("moments"), listOf(1), all = true),
            Collections.Def("nokind", 1, "x", "", Collections.Rule("teleport"), listOf(1)),
            Collections.Def("good", 2, "Dup", "", Collections.Rule("finish"), listOf(1)),
            Collections.Def("cards-x", 1, "x", "", Collections.Rule("cards", set = "NOPE"), all = true),
        ))
        val p = Collections.problems(c)
        assertTrue(p.any { it.startsWith("duplicate good") })
        assertTrue(p.any { it.startsWith("Bad Slug") })
        assertTrue(p.any { it.startsWith("falling") })
        assertTrue(p.any { it.startsWith("both") })
        assertTrue(p.any { it.startsWith("nokind") })
        assertTrue(p.any { it.startsWith("cards-x") })
        // Fail closed: every set of a duplicated slug is left out (which one is meant can't be known).
        assertEquals(emptyList<String>(), Collections.sets(c).map { it.def.slug })
    }

    @Test fun unknownFieldsInANewerCatalogAreIgnored() {
        val c = Collections.parse("""{"version":2,"future":1,"sets":[{"slug":"a","v":3,"name":"A","blurb":"","rule":{"kind":"finish","x":1},"milestones":[1],"glow":"y"}]}""")
        assertEquals(1, Collections.sets(c).size)
    }

    // ------------------------------------------------------------------ collections progress (B43-T01, derived)

    @Test fun collectionsAreDerivedAndNeverNeedADeadline() {
        val items = listOf(item(1), item(2), item(3, status = Status.ACTIVE))
        val p = progressOf("manga-shelf", items, null)
        assertEquals(2, p.have)
        assertEquals(listOf(1), p.crossed)
        assertEquals(3, p.next)
        // The same history gives the same numbers whatever the clock says: there is no time input at all.
        assertEquals(p, progressOf("manga-shelf", items, null))
    }

    @Test fun everyCornerIgnoresKoboSoTheSwitchNeverBlocksIt() {
        val items = Collections.CORE_MOMENTS.mapIndexed { k, m -> item(10L + k, moment = m) }
        val p = progressOf("every-corner", items, null)
        assertTrue(p.complete)
        assertEquals(Collections.CORE_MOMENTS.size, p.need)
        assertFalse(Moment.KOBO in Collections.CORE_MOMENTS)
    }

    @Test fun replayingTitleKeepsCountingAndReplaysCountOnce() {
        val i = item(5, status = Status.ACTIVE, finishedAt = null)
        val hero = RpgState(heroClass = "MONK", stable = StableRewards(runs = mapOf("5" to TitleRuns(run = 3, records = listOf(
            CompletionRecord("5:1", 5, 1, "T5", MediaType.MANGA, Moment.QUICK, finishedAt = now - 9 * day),
            CompletionRecord("5:2", 5, 2, "T5", MediaType.MANGA, Moment.QUICK, finishedAt = now - 4 * day),
            CompletionRecord("5:3", 5, 3, "T5", MediaType.MANGA, Moment.QUICK, finishedAt = now - 2 * day, withdrawn = true),
        )))))
        assertEquals(1, progressOf("manga-shelf", listOf(i), hero).have)
        assertEquals(1, progressOf("second-run", listOf(i), hero).have)
    }

    @Test fun bossHunterCountsOnlyRealWins() {
        val hero = RpgState(heroClass = "MONK", stable = StableRewards(encounters = mapOf("1" to listOf(
            Encounter("a", 1, state = Encounters.WON, wonAt = now, cause = Encounters.FINISH),
            Encounter("b", 1, state = Encounters.WON, wonAt = now, cause = Encounters.CATCH_UP),
            Encounter("c", 1, state = Encounters.WON, wonAt = now, cause = Encounters.FINISH, legacy = true),
            Encounter("d", 1, state = Encounters.ACTIVE),
        ))))
        assertEquals(1, progressOf("boss-hunter", emptyList(), hero).have)
    }

    @Test fun cardSetCompletesWithEveryCardOfItsSet() {
        val set = StickerSet.FF9
        val all = Stickers.inSet(set).associate { it.id to 1 }
        val p = progressOf("cards-ff9", emptyList(), RpgState(heroClass = "MONK", stickers = all))
        assertTrue(p.complete)
        assertEquals(Stickers.inSet(set).size, p.need)
        val missingOne = all - all.keys.first()
        assertFalse(progressOf("cards-ff9", emptyList(), RpgState(heroClass = "MONK", stickers = missingOne)).complete)
    }

    @Test fun grownCompanionsCountOnlyTheFinalForm() {
        fun c(item: Long, form: Int) = CompanionRec(Companions.id(item), item, now, "QUAD", item, "Pip$item", "MANGA", form = form)
        val hero = RpgState(heroClass = "MONK", stable = StableRewards(companions = mapOf("1" to c(1, Companions.FORMS - 1), "2" to c(2, 1))))
        assertEquals(1, progressOf("grown-up", emptyList(), hero).have)
    }

    @Test fun ratingNotesAndFavouritesNeverChangeAnyCollection() {
        // B38-T01 + D441: the P6-09 claims reuse this progress, so an editable field must never move it.
        val w = MuseumDemo.world(300, now)
        val edited = w.items.map { it.copy(rating = 5, note = "edited", quote = "q", favorite = true) }
        assertEquals(Collections.progress(shipped(), w.items, w.hero).map { it.have }, Collections.progress(shipped(), edited, w.hero).map { it.have })
        assertFalse(Collections.parse(catalogText()).sets.any { it.rule.kind !in Collections.KINDS })
    }

    @Test fun everyMemberSetKeepsOneMilestoneKeyWhateverItsSize() {
        val d = Collections.Def("cards-ff9", 1, "x", "", Collections.Rule("cards", set = "FF9"), all = true)
        val s = Collections.sets(Collections.Catalog(1, listOf(d))).single()
        assertEquals(listOf(Collections.ALL), s.keys)
        // A later app version with more card pictures changes the size, not the key (the claim id never moves).
        assertEquals(s.keys, s.copy(milestones = listOf(s.need() + 7)).keys)
        val counted = Collections.sets(Collections.Catalog(1, listOf(Collections.Def("a", 1, "A", "", Collections.Rule("finish"), listOf(1, 5))))).single()
        assertEquals(listOf("1", "5"), counted.keys)
    }

    private fun Collections.Set.need() = milestones.last()

    // ------------------------------------------------------------------ totals (B39-T02)

    @Test fun totalsEqualTheLedgerAndSayWhenTheBooksDontBalance() {
        val cp = LedgerCheckpoint(at = now - 50 * day, why = "update", bal = Bal(gold = 100, earned = 100))
        val entries = listOf(
            LedgerEntry(1, "level:2", Ledger.LEVEL, now - 3 * day, Bal(gold = 20, earned = 20)),
            LedgerEntry(2, "shop:home:1", Ledger.SPEND, now - 2 * day, Bal(gold = -50, home = 1)),
            LedgerEntry(3, "fix:level:2", Ledger.CORRECTION, now - day, Bal(gold = -20, earned = -20), link = "level:2"),
        )
        val ok = RpgState(heroClass = "MONK", gold = 50, goldEarned = 100, home = 1, claimed = emptySet(),
            ledger = RewardLedger(version = Ledger.VERSION, seq = 3, cp = cp, entries = entries))
        val t = Museum.totals(emptyList(), ok)
        assertTrue(t.started)
        assertEquals(100, t.goldEarned)
        assertEquals(Ledger.expected(ok.ledger).earned, t.goldEarned)
        assertEquals(100, t.beforeRecords)
        assertEquals(1, t.corrections)
        assertEquals(1, t.rewards)
        assertTrue(t.balanced)
        val off = ok.copy(goldEarned = 130)
        assertFalse(Museum.totals(emptyList(), off).balanced)
        // The museum shows the ledger's own number, never a "fixed" one.
        assertEquals(100, Museum.totals(emptyList(), off).goldEarned)
    }

    @Test fun headerBossWinsCountTrueFinishesAndFoldedRecordsAreSaidSo() {
        val hero = RpgState(heroClass = "MONK", stable = StableRewards(encounters = mapOf("1" to listOf(
            Encounter("a", 1, state = Encounters.WON, wonAt = now, cause = Encounters.FINISH),
            Encounter("b", 1, state = Encounters.WON, wonAt = now, cause = Encounters.CATCH_UP),
        ))), ledger = RewardLedger(version = Ledger.VERSION, cp = LedgerCheckpoint(bal = Bal(earned = 5), folded = 3)), goldEarned = 5)
        val t = Museum.totals(emptyList(), hero)
        assertEquals(1, t.bossWins)
        assertEquals(1, t.catchUps)
        assertTrue(t.folded)
        assertFalse(Museum.totals(emptyList(), hero.copy(ledger = hero.ledger.copy(cp = hero.ledger.cp!!.copy(folded = 0)))).folded)
    }

    @Test fun heroWithoutLedgerShowsAllGoldAsBeforeRecords() {
        val t = Museum.totals(emptyList(), RpgState(heroClass = "MONK", goldEarned = 70))
        assertFalse(t.started)
        assertEquals(70, t.beforeRecords)
    }

    // ------------------------------------------------------------------ favourites and trophies (B38-T01/T02)

    @Test fun favouritesAreTheItemFlagBestRatedFirstThenNewest() {
        val items = listOf(item(1, rating = 4, favorite = true), item(2, rating = 5, favorite = true), item(3, rating = 5, favorite = true),
            item(4, rating = 5), item(5, status = Status.ACTIVE, favorite = true))
        // 2 and 3 both 5★: the newer finish (smaller id = newer here) first.
        assertEquals(listOf(2L, 3L, 1L), Museum.favourites(items, null).map { it.item.id })
    }

    @Test fun trophySortsKeepUnknownFinishLastAndFilter() {
        val items = listOf(item(1, rating = 3), item(2, finishedAt = null, rating = 5), item(3, rating = 5, type = MediaType.GAME))
        assertEquals(listOf(1L, 3L, 2L), Museum.trophies(items, null, Museum.Sort.NEWEST).map { it.item.id })
        assertEquals(listOf(3L, 1L, 2L), Museum.trophies(items, null, Museum.Sort.OLDEST).map { it.item.id })
        assertEquals(listOf(3L, 2L, 1L), Museum.trophies(items, null, Museum.Sort.RATING).map { it.item.id })
        assertEquals(listOf(3L), Museum.trophies(items, null, Museum.Sort.NEWEST, family = MediaType.GAME).map { it.item.id })
        assertEquals(listOf(3L, 2L), Museum.trophies(items, null, Museum.Sort.RATING, minRating = 5).map { it.item.id })
    }

    @Test fun editingARatingChangesNoRewardInput() {
        val hero = MuseumDemo.world(50, now).hero
        val a = item(1, rating = 2); val b = a.copy(rating = 5, note = "changed")
        assertEquals(Museum.totals(listOf(a), hero), Museum.totals(listOf(b), hero))
        assertEquals(HistoryIndex.build(listOf(a), emptyList(), hero).filter { !it.real }, HistoryIndex.build(listOf(b), emptyList(), hero).filter { !it.real })
    }

    // ------------------------------------------------------------------ export (privacy, D268 A)

    @Test fun exportHasNoIdsAndNotesAreOffByDefault() {
        val w = MuseumDemo.world(200, now)
        val rows = HistoryIndex.build(w.items, w.logs, w.hero)
        val notes = mapOf(w.items[0].id to "secret note")
        val text = JournalExport.render(rows, JournalExport.Parts(), clock, JournalExport.Format.TEXT, notes)
        assertFalse(text.contains("secret note"))
        rows.forEach { r -> assertFalse("id ${r.sourceId} leaked", text.contains(r.sourceId)) }
        assertFalse(text.contains("kill:"))
        // Each CSV row names the zone of its own time.
        assertTrue(JournalExport.render(rows, JournalExport.Parts(), clock, JournalExport.Format.CSV, notes).lines().drop(1).filter { it.isNotBlank() && !it.startsWith(",") }.all { "Europe/Brussels" in it })
        val withNotes = JournalExport.render(rows, JournalExport.Parts(notes = true), clock, JournalExport.Format.TEXT, notes)
        assertTrue(withNotes.contains("secret note"))
    }

    @Test fun exportSwitchesLeaveWholePartsOut() {
        val w = MuseumDemo.world(100, now)
        val rows = HistoryIndex.build(w.items, w.logs, w.hero)
        val onlyReal = JournalExport.pick(rows, JournalExport.Parts(game = false))
        assertTrue(onlyReal.all { it.real })
        val noFinishes = JournalExport.pick(rows, JournalExport.Parts(finishes = false))
        assertTrue(noFinishes.none { it.kind == HistoryIndex.Kind.FINISH || it.kind == HistoryIndex.Kind.REPLAY })
        val noStars = JournalExport.render(rows, JournalExport.Parts(ratings = false), clock, JournalExport.Format.TEXT)
        assertFalse(noStars.contains("★"))
        assertTrue(JournalExport.render(rows, JournalExport.Parts(false, false, false), clock, JournalExport.Format.TEXT).contains("Nothing selected"))
    }

    @Test fun csvQuotesAndNeutralisesFormulas() {
        assertEquals("\"a,b\"", JournalExport.csv("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", JournalExport.csv("say \"hi\""))
        assertEquals("'=1+1", JournalExport.csv("=1+1"))
        assertEquals("plain", JournalExport.csv("plain"))
        val rows = listOf(HistoryIndex.Row("item:1", HistoryIndex.Kind.FINISH, null, "=HYPERLINK(x)", "Manga"))
        val csv = JournalExport.render(rows, JournalExport.Parts(), clock, JournalExport.Format.CSV)
        assertTrue(csv.lines()[1].contains("'=HYPERLINK(x)"))
    }

    // ------------------------------------------------------------------ codex (spoiler wall, AC 4)

    @Test fun codexListsOnlyTheVisibleViewAndSearchesOnlyIt() {
        val view = StoryView(true, emptyList(), listOf(
            VisibleFact("fact_1", "character", "Mira, a lantern keeper", 1),
            VisibleFact("fact_2", "place", "The Salt Gate", 1),
            VisibleFact("fact_3", "weird", "Something new", 1),
        ), emptyList(), owed = 2)
        val c = Museum.codex(view)
        assertEquals(listOf("Characters", "Places", "Other"), c.map { it.title })
        assertEquals(listOf("The Salt Gate"), Museum.codex(view, "salt").flatMap { it.facts }.map { it.text })
        // A locked fact is not in the view at all, so no query can find it.
        assertTrue(Museum.codex(view, "hidden twist").isEmpty())
    }

    // ------------------------------------------------------------------ galleries (AC 5)

    @Test fun galleriesKeepCatchUpApartAndMarkPendingArt() {
        val hero = RpgState(heroClass = "MONK",
            stable = StableRewards(encounters = mapOf("1" to listOf(
                Encounter("a", 1, state = Encounters.WON, wonAt = now - day, cause = Encounters.FINISH),
                Encounter("b", 1, state = Encounters.WON, wonAt = now, cause = Encounters.CATCH_UP),
                Encounter("c", 1, state = Encounters.WON, wonAt = now, legacy = true),
            ))),
            wardrobe = WardrobeState(v = 1, looks = listOf(
                WardrobeLook("wlk_" + "a".repeat(32), Wardrobe.BASE, now - 3 * day, 1, state = Wardrobe.READY, asset = "evo.x.v1.base", version = 1),
                WardrobeLook("wlk_" + "b".repeat(32), "w2", now - day, 1),
            )),
        )
        val g = Galleries.build(listOf(item(1)), hero)
        assertEquals(listOf("b", "a"), g.bosses.map { it.id })
        assertEquals(listOf(true, false), g.bosses.map { it.catchUp })
        assertEquals(listOf("Starting look", "Weapon upgrade 2"), g.looks.map { it.name })
        assertEquals(1, g.pending)
    }

    @Test fun lockedSpoilerCardsShowNoNameUntilRevealed() {
        val id = "crd_" + "a".repeat(32)
        val book = CardBook(version = 1, cat = mapOf(id to CardCat("finish", "EPIC", 1, "The Twist Itself", spoiler = true)))
        val hero = RpgState(heroClass = "MONK", stickers = mapOf(id to 1), cards = book)
        val hidden = Galleries.build(emptyList(), hero).cards.single()
        assertTrue(hidden.locked)
        assertEquals(Galleries.HIDDEN, hidden.name)
        assertEquals(null, hidden.asset)
        val seen = hero.copy(cards = book.copy(seen = listOf(id)))
        assertFalse(CardShelf.locked(seen.cards, id))
        assertEquals("The Twist Itself", Galleries.build(emptyList(), seen).cards.single().name)
    }

    @Test fun everyOwnedCardIsInTheGalleryModel() {
        val all = Stickers.all.associate { it.id to 1 }
        assertEquals(all.size, Galleries.build(emptyList(), RpgState(heroClass = "MONK", stickers = all)).cards.size)
    }

    @Test fun homeUpgradesAreDatedFromStandingPurchasesOnly() {
        val e = listOf(
            LedgerEntry(1, "shop:home:2", Ledger.SPEND, now - 5 * day, Bal(gold = -50, home = 1)),
            LedgerEntry(2, "shop:home:3", Ledger.SPEND, now - 3 * day, Bal(gold = -80, home = 1)),
            LedgerEntry(3, "undo:shop:home:3", Ledger.CORRECTION, now - 3 * day + 1000, Bal(gold = 80, home = -1), link = "shop:home:3"),
            LedgerEntry(4, "shop:home:3:b2", Ledger.SPEND, now - day, Bal(gold = -80, home = 1)),
        )
        val hero = RpgState(heroClass = "MONK", home = 3, ledger = RewardLedger(version = Ledger.VERSION, seq = 4, entries = e))
        val h = Galleries.homes(hero)
        assertEquals(listOf(1, 2, 3), h.map { it.tier })
        assertEquals(listOf(null, now - 5 * day, now - day), h.map { it.at })
        assertTrue(Galleries.homes(RpgState(heroClass = "MONK")).isEmpty())
    }

    @Test fun journalFiltersByKindAndPeriod() {
        val w = MuseumDemo.world(400, now)
        val rows = HistoryIndex.build(w.items, w.logs, w.hero)
        val bosses = com.hobbies.tracker.ui.screens.MuseumUi.journal(rows, null, com.hobbies.tracker.ui.screens.MuseumUi.Kinds.BOSSES, com.hobbies.tracker.ui.screens.MuseumUi.Period.ALL, now)
        assertTrue(bosses.isNotEmpty() && bosses.all { it.kind == HistoryIndex.Kind.BOSS_WIN || it.kind == HistoryIndex.Kind.CATCH_UP })
        val month = com.hobbies.tracker.ui.screens.MuseumUi.journal(rows, null, com.hobbies.tracker.ui.screens.MuseumUi.Kinds.ALL, com.hobbies.tracker.ui.screens.MuseumUi.Period.MONTH, now)
        assertTrue(month.isNotEmpty() && month.size < rows.size && month.all { it.at != null && it.at!! >= now - 30 * day })
    }

    @Test fun longExportGoesAsAFile() {
        val w = MuseumDemo.world(5000, now)
        val text = JournalExport.render(HistoryIndex.build(w.items, w.logs, w.hero), JournalExport.Parts(), clock, JournalExport.Format.TEXT)
        assertTrue("5 000 rows are longer than the inline limit (${text.length})", text.length > JournalExport.INLINE_MAX)
    }

    @Test fun demoHistoryOf5000RowsPagesWithoutGapOrRepeat() {
        val w = MuseumDemo.world(5000, now)
        val rows = HistoryIndex.build(w.items, w.logs, w.hero)
        val seen = ArrayList<HistoryIndex.Row>()
        var page = HistoryIndex.page(rows, null, 100)
        while (page.isNotEmpty()) { seen += page; page = HistoryIndex.page(rows, HistoryIndex.keyOf(page.last()), 100) }
        assertEquals(rows.map { it.sourceId }, seen.map { it.sourceId })
    }

}

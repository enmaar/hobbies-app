package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.museum.Collections
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

/**
 * P6-08+09 save part (D262, D263, D265, D430, D443; backup format 29): collection claims, completion marks, the gold gift,
 * titles, the opt-out and the save. Made-up titles only.
 */
class CollectionBookTest {
    private var oldZone: TimeZone? = null
    private var oldShipped: List<Collections.Set> = emptyList()
    @Before fun setUp() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")); oldShipped = Collections.shipped; Collections.shipped = sets }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) }; Collections.shipped = oldShipped }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC

    /** Two small test sets: manga (milestones 1, 2) and a big game set (11 members, 500 gold). */
    private val catalog = """{"version":1,"sets":[
        {"slug":"t-manga","v":1,"name":"Test shelf","blurb":"x","rule":{"kind":"finish","type":"MANGA"},"milestones":[1,2],"monument":"TOWER"},
        {"slug":"t-games","v":1,"name":"Big games","blurb":"x","rule":{"kind":"finish","type":"GAME"},"milestones":[1,11],"monument":"STATUE"},
        {"slug":"t-cards","v":1,"name":"Two cards","blurb":"x","rule":{"kind":"cards","set":"FF9"},"milestones":[1,2],"monument":"SHRINE"}]}"""
    private val sets = Collections.sets(Collections.parse(catalog))

    private fun manga(id: Long, finishedAt: Long?, status: Status = Status.FINISHED) =
        Item(id = id, title = "Made-up Manga $id", type = MediaType.MANGA, moment = Moment.QUICK, status = status, finishedAt = finishedAt, addedAt = t0 - 60 * day)
    private fun game(id: Long, finishedAt: Long?) =
        Item(id = id, title = "Made-up Game $id", type = MediaType.GAME, moment = Moment.DECK, status = Status.FINISHED, finishedAt = finishedAt, addedAt = t0 - 60 * day)

    inner class Phone(vararg start: Item) {
        var now = t0
        val items = start.associateBy { it.id }.toMutableMap()
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 500)
        val paid = mutableListOf<RpgEvent>()
        /** The store's earlier ward steps (companions, cards) of the next round: they run after its pay, before collections. */
        var ward: (RpgState) -> RpgState = { it }
        fun snap() = Snapshot(items.values.toList(), emptyList<LogEntry>(), true, 0, emptySet(), asOf = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())
        /** As the store: the reward round, then the collection switch-on (its safety copy is the store's job) and the marks. */
        fun round(copied: Boolean = true): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            var base = h.state
            if (!(ev.isEmpty() && h.level == base.lastLevel)) {
                base = RewardRound.pay(base, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
                paid += ev
            }
            base = ward(base)
            if (copied) base = CollectionBook.activate(base, now)
            // ChatGPT F01: as the store's ward, after the round's pay: collection milestones paid on the settled hero, then marks.
            val (after, col) = CollectionBook.settleWith(base, items.values.toList(), sets, now)
            st = after
            paid += col
            return ev + col
        }
        fun later(h: Long = hour) { now += h }
        fun col() = paid.filter { it.kind == CollectionBook.KIND }
        fun hero() = Rpg.hero(snap(), st, emptySet(), true)
    }

    @Test fun activation_stampedOnceAfterTheRewardRules_onlyWithACopy_neverMoved() = runBlocking {
        val fresh = RpgState(heroClass = "MONK", name = "Test")
        assertSame("a hero still on stable version 0 is migrated first", fresh, CollectionBook.activate(fresh, t0))
        assertFalse(CollectionBook.needsStart(fresh))
        val p = Phone()
        p.round(copied = false)
        assertEquals("no safety copy, no stamp (fail closed)", 0L, p.st.stable.collectionsFrom)
        assertTrue(CollectionBook.needsStart(p.st))
        p.round()
        assertEquals(t0, p.st.stable.collectionsFrom)
        assertFalse(CollectionBook.needsStart(p.st))
        assertSame("never moved", p.st, CollectionBook.activate(p.st, t0 + day))
        val noHero = p.st.copy(heroClass = null, stable = p.st.stable.copy(collectionsFrom = 0))
        assertSame("no hero, no switch", noHero, CollectionBook.activate(noHero, t0))
        // The store's guard: a restore since the copy switches nothing on.
        val guard = MarkGuard(com.hobbies.tracker.data.RestoreEpoch())
        val token = guard.current()!!
        val off = p.st.copy(stable = p.st.stable.copy(collectionsFrom = 0))
        assertSame("no copy", off, CollectionBook.switchOn(off, t0, null, guard))
        guard.replacing { } // the hero replaced from the online profile after the copy was made
        assertEquals(0L, CollectionBook.switchOn(off, t0, token, guard).stable.collectionsFrom)
        assertEquals(t0, CollectionBook.switchOn(off, t0, guard.current()!!, guard).stable.collectionsFrom)
    }

    @Test fun historyBeforeTheStamp_paysNothing_butGetsItsMarkAndMonument_noTitle() {
        val p = Phone(manga(1, t0 - 10 * day), manga(2, t0 - 5 * day))
        p.round(); p.later(); p.round()
        assertTrue("nothing pays for old history (rule 5)", p.col().isEmpty())
        val mark = CollectionBook.done(p.st.stable, "t-manga")
        assertNotNull(mark); assertFalse(mark!!.paid)
        assertTrue(p.hero().titles.none { it.id == "col:t-manga" })
        assertNull("the game set isn't complete", CollectionBook.done(p.st.stable, "t-games"))
    }

    @Test fun milestonesAfterTheStamp_payOnce_completionGold150_ledgerClassCollection_titleAndMark() {
        val p = Phone()
        p.round()
        p.later(); p.items[1] = manga(1, p.now); val e1 = p.round()
        assertEquals(listOf("col:t-manga:1"), e1.filter { it.kind == CollectionBook.KIND }.map { it.id })
        assertEquals(0, e1.first { it.kind == CollectionBook.KIND }.gold)
        p.later(); p.items[2] = manga(2, p.now)
        val e2 = p.round().filter { it.kind == CollectionBook.KIND }
        assertEquals(listOf("col:t-manga:done"), e2.map { it.id })
        assertEquals(150, e2.single().gold)
        assertEquals("the finish pays its own rewards; the collection line is exactly 150", 150, p.st.ledger.entries.last { it.ref == "col:t-manga:done" }.d.gold)
        assertTrue("col:t-manga:done" in p.st.claimed)
        assertEquals(Ledger.COLLECTION, p.st.ledger.entries.last { it.ref == "col:t-manga:done" }.cls)
        assertTrue(Ledger.audit(p.st).ok)
        val mark = CollectionBook.done(p.st.stable, "t-manga")!!
        assertTrue(mark.paid)
        assertTrue(p.hero().titles.any { it.id == "col:t-manga" && "Test shelf" in it.text })
        // Again: nothing pays twice (retry, next round).
        p.later(); assertTrue(p.round().none { it.kind == CollectionBook.KIND })
        assertEquals(1, p.st.stable.colDone.size)
    }

    @Test fun d430_goldBySize_throughTheGoldRule_treasurePerkApplies_noXp() {
        assertEquals(150, CollectionBook.gold(1)); assertEquals(150, CollectionBook.gold(5))
        assertEquals(300, CollectionBook.gold(6)); assertEquals(300, CollectionBook.gold(10))
        assertEquals(500, CollectionBook.gold(11)); assertEquals(500, CollectionBook.gold(200))
        val p = Phone()
        p.st = p.st.copy(perks = mapOf(Perk.TREASURE.name to 2))
        p.round()
        p.later()
        for (i in 1L..11L) p.items[100 + i] = game(100 + i, p.now)
        val ev = p.round().filter { it.kind == CollectionBook.KIND }
        assertEquals(setOf("col:t-games:1", "col:t-games:done"), ev.map { it.id }.toSet())
        assertEquals(Math.round(500 * 1.3).toInt(), ev.first { it.id.endsWith(":done") }.gold)
        assertTrue(ev.all { it.shards == 0 && it.pull == null })
    }

    @Test fun undoKeepsClaimsAndMark_redoPaysNothing() {
        val p = Phone()
        p.round(); p.later()
        p.items[1] = manga(1, p.now); p.items[2] = manga(2, p.now)
        p.round()
        assertEquals(2, p.col().size)
        // Undo the last finish: progress drops, claims and the mark stay (the monument never leaves, D443).
        p.items[2] = manga(2, null, Status.ACTIVE); p.later(); p.round()
        assertNotNull(CollectionBook.done(p.st.stable, "t-manga"))
        assertTrue("col:t-manga:done" in p.st.claimed)
        p.items[2] = manga(2, p.now); p.later()
        assertTrue("redo pays nothing again", p.round().none { it.kind == CollectionBook.KIND })
    }

    @Test fun optOut_pausesClaimsAndMarks_keepsEarned_reOptInPaysCrossedOnce() {
        val p = Phone()
        p.round(); p.later()
        p.items[1] = manga(1, p.now); p.round()
        assertEquals(1, p.col().size)
        p.st = CollectionBook.setOff(p.st, true)
        assertFalse(CollectionBook.active(p.st.stable))
        p.later(); p.items[2] = manga(2, p.now)
        assertTrue("off: nothing new", p.round().none { it.kind == CollectionBook.KIND })
        assertNull("off: no mark", CollectionBook.done(p.st.stable, "t-manga"))
        assertTrue("earned stays", "col:t-manga:1" in p.st.claimed)
        p.st = CollectionBook.setOff(p.st, false); p.later()
        val back = p.round().filter { it.kind == CollectionBook.KIND }
        assertEquals("the milestone crossed meanwhile pays once", listOf("col:t-manga:done"), back.map { it.id })
        assertTrue(CollectionBook.done(p.st.stable, "t-manga")!!.paid)
        p.later(); assertTrue(p.round().none { it.kind == CollectionBook.KIND })
        assertSame(p.st, CollectionBook.setOff(p.st, false))
    }

    @Test fun aBiggerCatalogLater_neverPaysTheCompletionTwice_andCelebratesNoOldSteps() {
        val p = Phone()
        p.round(); p.later()
        p.items[1] = manga(1, p.now); p.items[2] = manga(2, p.now); p.round()
        // Catalog v2 grows the manga set to 3 (milestones 1, 2, 3): its completion id stays `done`.
        val v2 = Collections.sets(Collections.parse(catalog.replace("\"milestones\":[1,2]", "\"milestones\":[1,2,3]")))
        p.items[3] = manga(3, p.now + hour); p.later(2 * hour)
        val ev = CollectionBook.events(p.st, p.items.values.toList(), v2) { it }.filter { it.id !in p.st.claimed }
        assertTrue("no second completion gold, no old step again: $ev", ev.isEmpty())
    }

    @Test fun noCatalog_orOff_orNotStamped_meansNoEvents() {
        val p = Phone(manga(1, t0 + hour))
        p.round(); p.now = t0 + 2 * hour
        assertTrue(CollectionBook.events(p.st, p.items.values.toList(), emptyList()) { it }.isEmpty())
        val unstamped = p.st.copy(stable = p.st.stable.copy(collectionsFrom = 0))
        assertTrue(CollectionBook.events(unstamped, p.items.values.toList(), sets) { it }.isEmpty())
        assertSame(unstamped, CollectionBook.round(unstamped, p.items.values.toList(), sets, p.now))
    }

    @Test fun problem_refusesDamagedFields() {
        val ok = StableRewards(collectionsFrom = t0, colDone = listOf(CollDone("t-manga", t0, true)))
        val claims = setOf("col:t-manga:done")
        assertNull(CollectionBook.problem(ok, claims))
        assertNull(CollectionBook.problem(StableRewards(), emptySet()))
        assertNotNull(CollectionBook.problem(StableRewards(collectionsFrom = -1), emptySet()))
        assertNotNull(CollectionBook.problem(StableRewards(colDone = listOf(CollDone("t-manga", t0, false))), emptySet()))
        assertNotNull(CollectionBook.problem(ok.copy(colDone = listOf(CollDone("Bad Slug", t0, true))), setOf("col:Bad Slug:done")))
        assertNotNull(CollectionBook.problem(ok.copy(colDone = listOf(CollDone("x".repeat(41), t0, true))), setOf("col:${"x".repeat(41)}:done")))
        assertNotNull(CollectionBook.problem(ok.copy(colDone = ok.colDone + ok.colDone), claims))
        assertNotNull(CollectionBook.problem(ok.copy(colDone = listOf(CollDone("t-manga", 0, true))), claims))
    }

    @Test fun chatgptF03_aMarkMustAgreeWithItsClaim_bothWays_andTheBackupRefusesOneThatDoesnt() {
        val paid = StableRewards(collectionsFrom = t0, colDone = listOf(CollDone("t-manga", t0, true)))
        assertNotNull("paid without its done claim", CollectionBook.problem(paid, emptySet()))
        assertNotNull("paid with only a milestone claim", CollectionBook.problem(paid, setOf("col:t-manga:1")))
        val before = StableRewards(collectionsFrom = t0, colDone = listOf(CollDone("t-manga", t0, false)))
        assertNull(CollectionBook.problem(before, emptySet()))
        assertNotNull("before records, yet its reward was claimed", CollectionBook.problem(before, setOf("col:t-manga:done")))
        // In a backup: refused as a whole.
        val hero = RpgState(heroClass = "MONK", stable = paid)
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), hero, PortableSettings(), true, "test", t0))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Problem)
        val good = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), hero.copy(claimed = setOf("col:t-manga:done")), PortableSettings(), true, "test", t0))
        assertTrue(BackupCheck.inspect(good, true) is Inspection.Ok)
        // Online: a paid mark without its claim is not taken (the marks are rebuilt from the claims by the next round).
        assertTrue(CollectionBook.forReplace(paid, emptySet()).colDone.isEmpty())
        assertEquals(paid, CollectionBook.forReplace(paid, setOf("col:t-manga:done")))
    }

    @Test fun format29_holdsTheFieldsExactly_format28AppRefuses_olderFileWithFieldsRefused_emptyNotWritten() {
        val p = Phone()
        p.round(); p.later(); p.items[1] = manga(1, p.now); p.items[2] = manga(2, p.now); p.round()
        val st = CollectionBook.setOff(p.st, true)
        assertTrue(CollectionBook.present(st.stable))
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); 
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse("a format-28 app refuses the file", BackupCheck.inspect(text, true, current = 28) is Inspection.Ok)
        // A format-28 file carrying the new fields is not a file any Hobbies made: refused.
        val relabelled = BackupFormat.encode(BackupFormat.seal(ok.data.copy(version = 28, checksum = null)))
        assertTrue(BackupCheck.inspect(relabelled, true) is Inspection.Problem)
        // Damaged marks refuse the whole file.
        val bad = st.copy(stable = st.stable.copy(colDone = st.stable.colDone + st.stable.colDone))
        val badText = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), bad, PortableSettings(), true, "test", t0))
        assertTrue(BackupCheck.inspect(badText, true) is Inspection.Problem)
        // A hero without collections writes none of the fields.
        val plain = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(heroClass = "MONK"), PortableSettings(), true, "test", t0))
        val stable = ((BackupCheck.inspect(plain, true) as Inspection.Ok).data.rpg as JsonObject)["stable"] as JsonObject
        assertFalse(stable.containsKey("collectionsFrom") || stable.containsKey("colDone") || stable.containsKey("collectionsOff"))
    }

    @Test fun anOlderBackupFileCarriesNoCollectionFields_andOldHistoryNeverPaysAfterTheNewStamp() {
        val f = listOf(File("../test-fixtures/p5-05a/v20-before-wardrobe.json"), File("test-fixtures/p5-05a/v20-before-wardrobe.json")).first { it.exists() }
        val ok = BackupCheck.inspect(f.readText(), true) as Inspection.Ok
        val hero = BackupFormat.decodeHero(ok.data.rpg!!)
        assertFalse(CollectionBook.present(hero.stable))
        // Restored on a phone that had paid sets: the claims come back with the hero (none here), the stamp starts again,
        // and finishes from before the new stamp pay nothing.
        val p = Phone(manga(1, t0 - day), manga(2, t0 - hour))
        p.round(); p.later(); p.round()
        assertTrue(p.col().isEmpty())
    }

    @Test fun reviewF1_aSetCompleteBeforeTheClock_neverPaysAfterAReopenAndRefinish_orAReplacedMember() {
        val p = Phone(manga(1, t0 - 10 * day), manga(2, t0 - 5 * day))
        p.round(); p.later(); p.round()
        assertFalse(CollectionBook.done(p.st.stable, "t-manga")!!.paid)
        // Back to reading (finish time cleared, as "make current pick" does), then finished again after the clock.
        p.items[2] = manga(2, null, Status.ACTIVE); p.later(); p.round()
        p.items[2] = manga(2, p.now); p.later()
        assertTrue("no completion gold for an old set", p.round().none { it.kind == CollectionBook.KIND })
        // An old member deleted and a new one finished after the clock: still the old (unpaid) completion.
        p.items.remove(1L); p.items[3] = manga(3, p.now); p.later()
        assertTrue(p.round().none { it.kind == CollectionBook.KIND })
        assertTrue(p.hero().titles.none { it.id == "col:t-manga" })
        assertFalse(CollectionBook.done(p.st.stable, "t-manga")!!.paid)
    }

    @Test fun reviewF1_aTitleIsDatedByItsEarliestFinish_withdrawnRecordsIncluded() {
        val old = CompletionRecord("1:1", 1, 1, "Made-up Manga 1", MediaType.MANGA, Moment.QUICK, finishedAt = t0 - 9 * day, withdrawn = true)
        val hero = RpgState(heroClass = "MONK", stable = StableRewards(runs = mapOf("1" to TitleRuns(run = 2, records = listOf(old)))))
        val t = Collections.times(sets, listOf(manga(1, t0 + day)), hero)
        assertEquals(listOf(t0 - 9 * day), t[0])
        // No record and no time: before records (0).
        assertEquals(listOf(0L), Collections.times(sets, listOf(manga(2, null)), RpgState(heroClass = "MONK"))[0])
    }

    @Test fun reviewF3_anOlderSaveWithPaidClaims_restartsTheClock_andPaysNothingAgain() {
        val p = Phone()
        p.round(); p.later()
        p.items[1] = manga(1, p.now); p.items[2] = manga(2, p.now); p.round()
        assertTrue("col:t-manga:done" in p.st.claimed)
        // What an older backup (format 28) or a format-1 online hero brings back: the claims, without the new fields.
        p.st = p.st.copy(stable = p.st.stable.copy(collectionsFrom = 0, colDone = emptyList(), collectionsOff = false))
        val paidBefore = p.col().size
        p.later(); p.round(); p.later(); p.round()
        assertEquals("nothing pays again", paidBefore, p.col().size)
        assertTrue(p.st.stable.collectionsFrom > t0)
        // ChatGPT F03 (defined reconciliation): the marks are rebuilt from the claims: its done claim survived, so "paid".
        val mark = CollectionBook.done(p.st.stable, "t-manga")!!
        assertTrue("rebuilt as paid: its done claim survived", mark.paid)
        assertNull(CollectionBook.problem(p.st))
        assertTrue("the earned title stays (its done claim is there)", p.hero().titles.any { it.id == "col:t-manga" })
    }

    @Test fun reviewF2_anOnlineHeroReplacement_takesValidFieldsAsOneSet_andDropsDamagedOnes() {
        val p = Phone()
        p.round(); p.later()
        p.items[1] = manga(1, p.now); p.items[2] = manga(2, p.now); p.round()
        val local = RpgState(heroClass = "MONK", name = "Test")
        val good = TestReplace.pure(local, p.st)
        assertEquals(p.st.stable.collectionsFrom, good.stable.collectionsFrom)
        assertEquals(p.st.stable.colDone, good.stable.colDone)
        val damaged = p.st.copy(stable = p.st.stable.copy(colDone = p.st.stable.colDone + p.st.stable.colDone))
        val taken = TestReplace.pure(local, damaged)
        assertNull(CollectionBook.problem(taken))
        assertEquals(0L, taken.stable.collectionsFrom)
        assertTrue(taken.stable.colDone.isEmpty())
        assertTrue("claims still one source", "col:t-manga:done" in taken.claimed)
    }

    @Test fun fixCheckF1r_offBeforeTheFirstStamp_noClock_untilOn_thenOldSetsAreMarkedUnpaid() {
        val p = Phone(manga(1, t0 - 10 * day), manga(2, t0 - 5 * day))
        p.round(copied = false)
        p.st = CollectionBook.setOff(p.st, true)
        assertFalse(CollectionBook.needsStart(p.st))
        p.later(); p.round()
        assertEquals("no clock while off", 0L, p.st.stable.collectionsFrom)
        p.items.remove(1L); p.items[3] = manga(3, p.now); p.later(); p.round()
        p.st = CollectionBook.setOff(p.st, false); p.later(); p.round(); p.later(); p.round()
        assertTrue(p.st.stable.collectionsFrom > 0)
        assertTrue("the replaced member finished before the clock pays nothing", p.col().none { it.id.endsWith(":done") })
    }

    private val ff9 = Stickers.inSet(StickerSet.FF9).take(2).map { it.id }

    /** A grant the store's cards step makes inside the round (one ledger entry; HeroBook books it as card records). */
    private fun grant(x: RpgState, now: Long, ref: String, ids: List<String>): RpgState =
        Cards.note(Ledger.record(x, x.copy(stickers = x.stickers + ids.associateWith { (x.stickers[it] ?: 0) + 1 }), ref, Ledger.MILESTONE_CARD, now), now)

    /** A phone with the clock and the card book running (both after their checked copies). */
    private fun cardPhone(): Phone {
        val p = Phone()
        p.round()
        p.st = Cards.activate(p.st, p.now)
        assertTrue(Cards.active(p.st.cards))
        p.later()
        return p
    }

    @Test fun chatgptF01_cardsGrantedInTheSameRound_payTheirMilestonesInThatRound_andTheMarkMatchesItsClaim() {
        val p = cardPhone()
        p.ward = { x -> grant(x, p.now, "ent:card:test:1:r1:1", ff9) }
        val ev = p.round().filter { it.kind == CollectionBook.KIND }.map { it.id }
        assertEquals("both milestones, in the round that brought the cards", setOf("col:t-cards:1", "col:t-cards:done"), ev.toSet())
        val mark = CollectionBook.done(p.st.stable, "t-cards")!!
        assertTrue(mark.paid)
        assertTrue("col:t-cards:done" in p.st.claimed && "col:t-cards:1" in p.st.claimed)
        assertNull(CollectionBook.problem(p.st))
        assertEquals(150, p.st.ledger.entries.last { it.ref == "col:t-cards:done" }.d.gold)
        assertTrue(Ledger.audit(p.st).ok)
        assertTrue(Cards.invariant(p.st))
        p.ward = { it }; p.later()
        assertTrue("nothing again", p.round().none { it.kind == CollectionBook.KIND })
    }

    @Test fun chatgptF01_noMarkEverSaysPaidWithoutItsClaim_acrossManyRounds() {
        val p = cardPhone()
        p.ward = { x -> grant(x, p.now, "ent:card:test:1:r1:1", ff9.take(1)) }
        p.round(); p.later()
        p.ward = { x -> grant(x, p.now, "ent:card:test:2:r1:1", ff9.drop(1)) }
        p.round(); p.ward = { it }
        p.items[1] = manga(1, p.now); p.items[2] = manga(2, p.now); p.later(); p.round()
        for (d in p.st.stable.colDone) assertEquals(d.slug, d.paid, CollectionBook.claimId(d.slug, CollectionBook.DONE) in p.st.claimed)
        assertEquals(setOf("col:t-cards:1", "col:t-cards:done", "col:t-manga:1", "col:t-manga:done"), p.col().map { it.id }.toSet())
    }

    @Test fun chatgptF02_cardsAnOnlineReplacementBrings_countButNeverPay() {
        val p = cardPhone()
        // The online copy of this hero holds the two cards; the phone's own book has no record of them.
        val remote = p.st.copy(stickers = p.st.stickers + ff9.associateWith { 1 })
        val composed = TestReplace.pure(p.st, remote)
        // What HeroBook.replaceFromCloud does next: the card note books the unexplained copies (as imports, now).
        p.st = Cards.note(composed, p.now)
        assertTrue(p.st.cards.acq.filter { it.card in ff9 }.all { it.src == "import" })
        p.later()
        assertTrue("imported cards pay no milestones", p.round().none { it.kind == CollectionBook.KIND })
        assertEquals("they still count: the set is complete", 2, Collections.progress(sets, p.items.values.toList(), p.st).first { it.set.def.slug == "t-cards" }.have)
        assertFalse(CollectionBook.done(p.st.stable, "t-cards")!!.paid)
        assertTrue(p.hero().titles.none { it.id == "col:t-cards" })
        // An earned copy AFTER the import does not re-date the card (the import is its earliest evidence).
        p.ward = { x -> grant(x, p.now, "ent:card:test:3:r1:1", ff9) }
        p.later(); assertTrue(p.round().none { it.kind == CollectionBook.KIND })
    }

    @Test fun chatgptF05_foldedGainsKeepTheirFirstDate_importAndUseFoldsDont() {
        val p = cardPhone()
        p.st = CollectionBook.setOff(p.st, true)
        // Completed while collections are off.
        p.ward = { x -> grant(x, p.now, "ent:card:test:1:r1:1", ff9) }
        p.round(); p.ward = { it }
        assertNull(CollectionBook.done(p.st.stable, "t-cards"))
        val at = p.now
        // The book folds those records (as it does past its size limit): per card and source, first date kept.
        val c = p.st.cards
        p.st = p.st.copy(cards = c.copy(acq = c.acq.filter { it.card !in ff9 }, folded = c.folded + ff9.map { CardFold(it, "milestone", 1, at, at) }))
        assertEquals(listOf(at, at), Collections.times(sets, emptyList(), p.st).last())
        // Collections back on: the crossings made meanwhile pay once, dated by the folds.
        p.st = CollectionBook.setOff(p.st, false); p.later()
        assertEquals(setOf("col:t-cards:1", "col:t-cards:done"), p.round().filter { it.kind == CollectionBook.KIND }.map { it.id }.toSet())
        assertTrue(CollectionBook.done(p.st.stable, "t-cards")!!.paid)
        p.later(); assertTrue(p.round().none { it.kind == CollectionBook.KIND })
        // An import fold is no date; a use fold is ignored.
        val imp = p.st.copy(cards = p.st.cards.copy(folded = ff9.map { CardFold(it, "import", 1, at, at) } + ff9.map { CardFold(it, "-craft", 1, at - day, at - day) }))
        assertEquals(listOf(0L, 0L), Collections.times(sets, emptyList(), imp).last())
    }

    @Test fun chatgptF04_aPaidSetKeepsTitleAndMonument_afterARecoveryDroppedItsMarks_evenWhenNoLongerComplete() {
        val p = Phone()
        p.round(); p.later()
        p.items[1] = manga(1, p.now); p.items[2] = manga(2, p.now); p.round()
        // Online copy with damaged marks: the phone drops the fields, keeps the claims; and the set is no longer complete.
        val damaged = p.st.copy(stable = p.st.stable.copy(colDone = p.st.stable.colDone + p.st.stable.colDone))
        p.st = TestReplace.pure(RpgState(heroClass = "MONK", name = "Test"), damaged)
        assertTrue(p.st.stable.colDone.isEmpty())
        p.items.remove(2L); p.later(); p.round(); p.later(); p.round()
        assertNull("no mark invented", CollectionBook.done(p.st.stable, "t-manga"))
        assertTrue(CollectionBook.standing(p.st, "t-manga"))
        assertTrue(CollectionBook.earned(p.st, "t-manga"))
        assertTrue(p.hero().titles.any { it.id == "col:t-manga" })
        val prog = Collections.progress(sets, p.items.values.toList(), p.st).first { it.set.def.slug == "t-manga" }
        assertFalse(prog.complete)
        assertTrue("its monument stands", com.hobbies.tracker.ui.screens.standing(prog, p.st))
        assertFalse(CollectionBook.standing(p.st, "t-games"))
    }

    @Test fun chatgptF06_anOlderFileWithAnyCollectionKey_evenADefaultValue_isRefused() {
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(heroClass = "MONK"), PortableSettings(), true, "test", t0))
        val data = (BackupCheck.inspect(text, true) as Inspection.Ok).data
        for ((k, v) in listOf("collectionsFrom" to JsonPrimitive(0), "colDone" to JsonArray(emptyList()), "collectionsOff" to JsonPrimitive(false))) {
            val rpg = data.rpg as JsonObject
            val stable = JsonObject((rpg["stable"] as JsonObject) + (k to v))
            val withKey = JsonObject(rpg + ("stable" to stable))
            val old = BackupFormat.encode(BackupFormat.seal(data.copy(version = 28, rpg = withKey, checksum = null)))
            assertTrue("$k in a format 28 file", BackupCheck.inspect(old, true) is Inspection.Problem)
            val now29 = BackupFormat.encode(BackupFormat.seal(data.copy(rpg = withKey, checksum = null)))
            assertTrue("$k in a format 29 file is fine", BackupCheck.inspect(now29, true) is Inspection.Ok)
        }
        val plain28 = BackupFormat.encode(BackupFormat.seal(data.copy(version = 28, checksum = null)))
        assertTrue(BackupCheck.inspect(plain28, true) is Inspection.Ok)
    }

    @Test fun theShippedCatalogStillParses_andEveryClaimIdIsAValidId() {
        val text = listOf(File("src/main/assets/${Collections.ASSET}"), File("app/src/main/assets/${Collections.ASSET}")).first { it.exists() }.readText()
        val shipped = Collections.sets(Collections.parse(text))
        assertTrue(shipped.isNotEmpty())
        for (s in shipped) {
            assertTrue(com.hobbies.tracker.data.Ids.isNewKindId(CollectionBook.claimId(s.def.slug, CollectionBook.DONE)))
            for (m in s.milestones) assertTrue(com.hobbies.tracker.data.Ids.isNewKindId(CollectionBook.claimId(s.def.slug, m.toString())))
        }
    }
}

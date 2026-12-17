package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.RestoreEpoch
import com.hobbies.tracker.data.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Media cards A, ChatGPT closeout F01–F10 (review 7.6): one regression test (or more) per finding, each written to fail on
 * the code before the fix. Made-up titles and cards only ("Mcb ..."). Every state that is kept is checked the way a backup
 * checks it ([clean]: the hero's own check, the D139 ledger audit with no over-paid or unclaimed id and no new ledger issue)
 * and, where it matters, round-tripped through a real sealed backup ([roundTrip]).
 */
class MediaCardsCloseoutTest {
    private val t0 = 1_797_480_000_000L
    private val min = 60_000L

    @Before fun on() { assertTrue(MediaCards.approved) }
    @After fun off() { MediaCards.checkForTest = null }

    private fun hero(gold: Int = 10_000): RpgState {
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 4242L, gold = gold)
        st = Ledger.ensure(st, t0 - 100 * min, "update")
        return Cards.activate(st, t0 - 50 * min)
    }

    private fun m(id: Long, ch: Int, started: Boolean = ch > 0) =
        Item(id = id, title = "Mcb $id", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = ch, totalChapters = 100,
            startedAt = if (started) t0 - 10 * min else null)
    private fun done(id: Long) = m(id, 100).copy(status = Status.FINISHED, finishedAt = t0)

    private val tiers = listOf("COMMON", "RARE", "VERY_RARE", "EPIC", "LEGENDARY")

    /** Per step 5 cards; routed: k3 + k2 EARNED, k4 + k1 SHOP, k0 RANDOM (ord = step index * 5 + 1). */
    private fun list(): List<MediaCard> = MediaCards.STEPS.flatMapIndexed { si, step ->
        (0 until 5).map { k ->
            val ord = si * 5 + k + 1
            val r = if (step == 100 && k == 4) "DEITY" else if (k == 4 && step < 60) "VERY_RARE" else if (k == 4) "EPIC" else tiers[k % 4]
            MediaCard(ord, "Mcb card $ord", r, step, "EARNED", spoiler = step == 80 && k == 0)
        }
    }

    private fun installed(st: RpgState = hero(), vararg ids: Long): RpgState = ids.fold(st) { s, id -> MediaCards.install(s, id, list(), t0)!! }
    private fun round(st: RpgState, at: Long, vararg items: Item) = MediaCards.round(st, items.toList(), at, null, false)

    /** F08: what a kept state must pass (after the write's card records): own check, balanced books, no id paid twice/unclaimed. */
    private fun clean(st0: RpgState, now: Long, why: String = ""): RpgState {
        val st = Cards.note(st0, now)
        assertNull("$why problem", Cards.problem(st))
        assertTrue("$why invariant", Cards.invariant(st))
        val a = Ledger.audit(st)
        assertTrue("$why audit ${a.diff} ${a.overPaid} ${a.unclaimed}", a.ok && a.overPaid.isEmpty() && a.unclaimed.isEmpty())
        assertEquals("$why ledger issues", emptyList<String>(), st.ledger.issues)
        assertEquals("$why drift", 0, st.ledger.drift)
        return st
    }

    private fun sealed(st: RpgState): String = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
    private fun refused(st: RpgState): Boolean = BackupCheck.inspect(sealed(st), true) is Inspection.Problem

    /** Post-mutation backup inspection + round trip: a real sealed file is accepted and gives back exactly this hero. */
    private fun roundTrip(st: RpgState) {
        val ok = BackupCheck.inspect(sealed(st), true)
        assertTrue("backup accepted: $ok", ok is Inspection.Ok)
        assertEquals(st, BackupFormat.decodeHero((ok as Inspection.Ok).data.rpg!!))
    }

    private fun live(st: RpgState) = st.cards.media.ents.values.filter { !it.revoked }
    private fun x(item: Long, ord: Int) = MediaCards.cardOf(item, ord)

    // ------------------------------------------------------------------ F01

    @Test fun f01_aDropKeepsItsCard_noRedraw_onlineReplaceWithTheOriginalCopyStaysConsistent_undoRedoAfter() {
        var st = installed(hero(), 1, 2, 3)
        st = round(st, t0 + min, m(1, 1), m(2, 0, false), m(3, 0, false))
        st = round(st, t0 + 2 * min, m(1, 1), m(2, 1), m(3, 0, false))
        val d2 = st.cards.media.ents.getValue(MediaCards.dropId(2, 0))
        assertEquals("title 2's start drew title 1's start random card", x(1, 1), d2.card)
        val synced = clean(st, t0 + 2 * min, "synced")
        val online = synced.copy(cards = Cards.forCloud(synced.cards))
        // Undo title 2's start: its drop goes, its card is free.
        st = round(synced, t0 + 3 * min, m(1, 1), m(2, 0, false), m(3, 0, false))
        assertTrue(st.cards.media.ents.getValue(d2.id).revoked)
        assertEquals(0, st.stickers[d2.card] ?: 0)
        // Title 3 starts: before the fix its drop took the card bound to title 2's drop (then 2's redo drew another one).
        st = round(st, t0 + 4 * min, m(1, 1), m(2, 0, false), m(3, 1))
        assertTrue("the card stays bound to title 2's drop", live(st).none { it.card == d2.card })
        assertNull(st.cards.media.ents[MediaCards.dropId(3, 0)])
        assertTrue(MediaCards.dropId(3, 0) in st.cards.media.dry)
        st = clean(st, t0 + 4 * min, "before replace")
        // Replace with the original online copy: title 2's drop is held again ON ITS OWN CARD; title 3's start (not in that
        // copy) is taken back; counts match the records.
        var r = clean(HeroSections.compose(st, online, st.identity), t0 + 5 * min, "replaced")
        assertEquals(d2.card, r.cards.media.ents.getValue(d2.id).card)
        assertFalse(r.cards.media.ents.getValue(d2.id).revoked)
        assertEquals(1, r.stickers[d2.card])
        assertTrue(r.cards.media.ents.values.filter { it.ev == 3L }.all { it.revoked })
        roundTrip(r)
        // Undo and redo afterwards keep the same association.
        r = clean(round(r, t0 + 6 * min, m(1, 1), m(2, 0, false), m(3, 1)), t0 + 6 * min, "undo after replace")
        assertTrue(r.cards.media.ents.getValue(d2.id).revoked)
        r = clean(round(r, t0 + 7 * min, m(1, 1), m(2, 1), m(3, 1)), t0 + 7 * min, "redo after replace")
        assertEquals(d2.card, r.cards.media.ents.getValue(d2.id).card)
        assertFalse(r.cards.media.ents.getValue(d2.id).revoked)
        assertTrue(r.stickers.filterKeys { it.startsWith(Cards.KIND) }.values.all { it == 1 })
        roundTrip(r)
    }

    @Test fun f01_replaceRebuildsAClaimedEarnOrBuyTheBlockLacks_releasesAnUnprovableDrop_neverTwoOnOneCard() {
        var st = installed(hero(), 1, 2)
        st = round(st, t0 + min, m(1, 1), m(2, 1))
        val o = MediaCards.offer(st, 1, 0)!!
        st = clean((MediaCards.buy(st, o, 0, t0 + 2 * min) as MediaCards.Result.Ok).st, t0 + 2 * min)
        val online = st.copy(cards = Cards.forCloud(st.cards))
        // The phone lost its records (an older local restore): the online copy's claims are rebuilt where the list proves them.
        val earn = MediaCards.earnId(1, 4)
        val drop = live(st).first { it.how == "drop" }
        val bare = st.copy(cards = st.cards.copy(media = st.cards.media.copy(ents = emptyMap())), claimed = st.claimed.filterNot { MediaCards.isAnyRef(it) }.toSet())
        val r = clean(HeroSections.compose(bare, online, bare.identity), t0 + 3 * min, "rebuilt")
        assertFalse(r.cards.media.ents.getValue(earn).revoked)
        assertEquals(o.gold, r.cards.media.ents.getValue(MediaCards.buyId(1, o.ord)).gold)
        assertNull("a drop can't be rebuilt (its card is unknown): released", r.cards.media.ents[drop.id])
        assertFalse(drop.id in r.claimed)
        assertEquals(0, r.stickers[drop.card] ?: 0)
        roundTrip(r)
        // The released drop is judged again, once, by the next round.
        val again = clean(round(r, t0 + 4 * min, m(1, 1), m(2, 1)), t0 + 4 * min)
        assertTrue(drop.id in again.claimed)
        assertEquals(again, clean(round(again, t0 + 5 * min, m(1, 1), m(2, 1)), t0 + 5 * min))
    }

    @Test fun f01_recoveryOntoAPhoneWithoutTheLists_leavesNoUnexplainedCopy_andTheTitleCanBeInstalledAndPaidAgain() {
        var st = installed(hero(), 1, 2)
        st = clean(round(st, t0 + min, m(1, 1), m(2, 1)), t0 + min)
        val online = st.copy(cards = Cards.forCloud(st.cards))
        // A phone that never had the lists (reinstall, or an older local backup) takes the online copy.
        val fresh = hero()
        var r = clean(HeroSections.compose(fresh, online, fresh.identity), t0 + 2 * min, "recovered")
        assertTrue(r.claimed.none { MediaCards.isAnyRef(it) })
        // Earn copies went with their released claims; drop copies (card unknown from the id) are released at install.
        assertTrue(st.cards.media.ents.values.filter { it.how == "earn" }.all { (r.stickers[it.card] ?: 0) == 0 })
        r = clean(MediaCards.install(r, 1, list(), t0 + 3 * min)!!, t0 + 3 * min, "reinstall 1")
        r = clean(MediaCards.install(r, 2, list(), t0 + 3 * min)!!, t0 + 3 * min, "reinstall 2")
        assertTrue(r.stickers.keys.none { it.startsWith(Cards.KIND) })
        r = clean(round(r, t0 + 4 * min, m(1, 1), m(2, 1)), t0 + 4 * min, "paid again")
        assertEquals("each start pays once again", 6, live(r).size)
        assertTrue(r.stickers.filterKeys { it.startsWith(Cards.KIND) }.values.all { it == 1 })
        assertEquals(r, round(r, t0 + 5 * min, m(1, 1), m(2, 1)))
        roundTrip(r)
    }

    // ------------------------------------------------------------------ F02

    private fun good(): RpgState {
        var st = installed(hero(), 1, 2)
        st = round(st, t0 + min, m(1, 1), m(2, 0, false))
        st = round(st, t0 + 2 * min, m(1, 21), m(2, 1))
        st = (MediaCards.buy(st, MediaCards.offer(st, 2, 0)!!, 0, t0 + 3 * min) as MediaCards.Result.Ok).st
        return clean(st, t0 + 3 * min, "good")
    }

    @Test fun f02_semanticDamage_isRefusedWhole_resealed() {
        val g = good()
        assertFalse(refused(g))
        roundTrip(g)
        val mb = g.cards.media
        fun with(b: MediaBook) = g.copy(cards = g.cards.copy(media = b))
        val held = live(g).first { it.how == "drop" && it.ev == 2L } // title 2's start drew a card of title 1
        val cases = linkedMapOf<String, RpgState>(
            // ownership (counts are re-explained by the card records first, so only the media check can refuse)
            "count without its record" to Cards.note(g.copy(stickers = g.stickers - held.card), t0 + 4 * min),
            "a second copy" to Cards.note(g.copy(stickers = g.stickers + (held.card to 2)), t0 + 4 * min),
            // claims <-> records, both directions
            "a claim without its record" to g.copy(claimed = g.claimed + MediaCards.earnId(1, 30)),
            "a record without its claim" to g.copy(claimed = g.claimed - held.id),
            // one live record per card
            "held twice" to Cards.note(g.copy(
                stickers = g.stickers + (held.card to 2), claimed = g.claimed + MediaCards.dropId(2, 20),
                cards = g.cards.copy(media = mb.copy(ents = mb.ents + (MediaCards.dropId(2, 20) to held.copy(id = MediaCards.dropId(2, 20), evStep = 20))))), t0 + 4 * min),
            // baseline eligibility: title 1's 20 % cards were earned, a baseline of 20 says they can't be
            "earned at the baseline" to with(mb.copy(base = mb.base + (1L to 20))),
            // purchase eligibility: an EARNED card of a step that still pays is never sold
            "bought an earnable card" to Cards.note(g.copy(
                gold = g.gold, stickers = g.stickers + (x(2, 9) to 1), claimed = g.claimed + MediaCards.buyId(2, 9),
                cards = g.cards.copy(media = mb.copy(ents = mb.ents + (MediaCards.buyId(2, 9) to MediaEnt(MediaCards.buyId(2, 9), "buy", 2, 9, x(2, 9), t0 + 3 * min,
                    gold = Crafting.GOLD.getValue(Rarity.EPIC)))))), t0 + 4 * min),
            // triggering steps: a drop of a step its title never judged
            "a drop of an unjudged title" to with(mb.copy(base = mb.base - 2, reached = mb.reached - 2)),
            // canonical order
            "a list out of story order" to with(mb.copy(sets = mb.sets + (1L to mb.sets.getValue(1).copy(cards = mb.sets.getValue(1).cards.reversed())))),
            "a reached step of a title without a list" to with(mb.copy(reached = mb.reached + (77L to 0))),
            "a reached step that isn't one" to with(mb.copy(reached = mb.reached + (1L to 30))),
            "a judged-empty step that isn't a drop" to with(mb.copy(dry = (mb.dry + "ent:card:media-drop:1:s30").sorted())),
            "a judged-empty step that also drew" to with(mb.copy(dry = (mb.dry + held.id).sorted())),
            "judged-empty steps out of order" to with(mb.copy(dry = listOf(MediaCards.dropId(2, 40), MediaCards.dropId(1, 0)))),
            "a start before media cards existed" to with(mb.copy(from = MediaCards.EARLIEST - 1)),
            "a list older than the start" to with(mb.copy(sets = mb.sets + (1L to mb.sets.getValue(1).copy(at = mb.from - 1)))),
        )
        for ((why, bad) in cases) {
            assertNotNull("$why: the hero check names it", Cards.problem(bad))
            assertTrue("$why: the sealed backup is refused whole", refused(bad))
        }
    }

    // ------------------------------------------------------------------ F03

    @Test fun f03_capacity_titlesBounded_fullBookStaysBackupable() {
        var st = hero()
        for (id in 1L..MediaCards.MAX_TITLES) st = MediaCards.install(st, id, list(), t0)!!
        assertNull("one title too many", MediaCards.install(st, MediaCards.MAX_TITLES + 1L, list(), t0))
        val ids = (1L..MediaCards.MAX_TITLES)
        st = MediaCards.round(st, ids.map { m(it, 1) }, t0 + min, null, false)
        st = MediaCards.round(st, ids.map { done(it) }, t0 + 2 * min, null, false)
        val n = clean(st, t0 + 2 * min, "full")
        assertEquals("every EARNED card of every title", MediaCards.MAX_TITLES * 12, live(n).count { it.how == "earn" })
        assertTrue(n.cards.folded.size < Cards.MAX_FOLDED / 2)
        assertTrue(n.cards.media.ents.size <= MediaCards.MAX_ENTS)
        val text = sealed(n)
        assertTrue("backup ${text.length} bytes stays far below the 50 MB file bound", text.length < 20_000_000)
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
    }

    @Test fun f03_aWriteTheBackupCheckWouldRefuse_isRefusedWhole_noPartialRewardOrSpending() {
        val st = installed(hero(), 1, 2)
        MediaCards.checkForTest = { s -> if (s.cards.media.ents.isNotEmpty()) "the card book is full" else null }
        assertEquals("no claim, copy, ledger line or vault line", st, round(st, t0 + min, m(1, 1), m(2, 1)))
        MediaCards.checkForTest = null
        val paid = clean(round(st, t0 + min, m(1, 1), m(2, 1)), t0 + min)
        val o = MediaCards.offer(paid, 1, 0)!!
        MediaCards.checkForTest = { s -> if (s.gold < paid.gold) "the card book is full" else null }
        assertTrue(MediaCards.buy(paid, o, 0, t0 + 2 * min) is MediaCards.Result.No)
        MediaCards.checkForTest = { "the card book is full" }
        assertNull(MediaCards.install(paid, 3, list(), t0 + 2 * min))
        assertEquals("a later round grants nothing more either", paid, round(paid, t0 + 3 * min, m(1, 41), m(2, 41)))
    }

    // ------------------------------------------------------------------ F04

    @Test fun f04_anUndoJudgedBetweenTheShopsReadAndThePurchase_isHonoured() {
        var st = installed(hero(), 1)
        st = round(st, t0 + min, m(1, 1))
        st = round(st, t0 + 2 * min, m(1, 21))
        for (k in 0 until 2) st = (MediaCards.buy(st, MediaCards.offer(st, 1, 20)!!, 20, t0 + 3 * min) as MediaCards.Result.Ok).st
        val shown = MediaCards.offer(st, 1, 20)!!
        assertEquals("the next card on sale is a 20 % one", 20, st.cards.media.sets.getValue(1).cards.single { it.ord == shown.ord }.step)
        // The screen read 20 % (snapshot); then an Undo to 15 % was judged by a round before the purchase took the lock.
        val undone = round(st, t0 + 4 * min, m(1, 15))
        assertEquals(0, undone.cards.media.reached[1])
        assertTrue(MediaCards.buy(undone, shown, 20, t0 + 5 * min) is MediaCards.Result.No)
        assertTrue(MediaCards.waiting(undone, 1, 20).all { o -> undone.cards.media.sets.getValue(1).cards.single { it.ord == o.ord }.step == 0 })
        // Not judged yet: the purchase may still happen (it was made before the Undo); a later Undo keeps it (final).
        val ok = (MediaCards.buy(st, shown, 20, t0 + 5 * min) as MediaCards.Result.Ok).st
        val kept = clean(round(ok, t0 + 6 * min, m(1, 15)), t0 + 6 * min)
        assertEquals(1, kept.stickers[shown.card])
        roundTrip(kept)
    }

    // ------------------------------------------------------------------ F05

    @Test fun f05_anEmptyDrawIsJudgedOnce_neverDrawsFromALaterPool_alsoAfterUndoRedo() {
        var st = installed(hero(), 1, 2)
        st = round(st, t0 + min, m(1, 1), m(2, 0, false))
        val d1 = MediaCards.dropId(1, 0)
        assertNull(st.cards.media.ents[d1])
        assertEquals(listOf(d1), st.cards.media.dry)
        // Title 2 starts: its random cards join the pool. Title 1's start must not draw from it now.
        st = round(st, t0 + 2 * min, m(1, 1), m(2, 1))
        st = round(st, t0 + 3 * min, m(1, 1), m(2, 1))
        assertNull(st.cards.media.ents[d1])
        // Undo and redo title 1's start: still nothing.
        st = round(st, t0 + 4 * min, m(1, 0, false), m(2, 1))
        st = round(st, t0 + 5 * min, m(1, 1), m(2, 1))
        assertNull(st.cards.media.ents[d1])
        assertEquals("paid once", st, round(st, t0 + 6 * min, m(1, 1), m(2, 1)))
        roundTrip(clean(st, t0 + 6 * min))
    }

    // ------------------------------------------------------------------ F06

    @Test fun f06_clockRollbackNeverTakesBack_windowBoundaryExact_noStartBeforeMediaExisted() {
        val st = round(installed(hero(), 1), t0 + min, m(1, 1))
        val granted = live(st).map { it.id }.toSet()
        assertEquals(2, granted.size)
        fun revoked(at: Long) = round(st, at, m(1, 0, false)).cards.media.ents.values.filter { it.revoked }.map { it.id }.toSet()
        assertEquals("the clock set back before the grant: no take-back", emptySet<String>(), revoked(t0 + min - 1))
        assertEquals("one ms inside the window", granted, revoked(t0 + min + Surprises.UNDO_WINDOW_MS - 1))
        assertEquals("exactly the window: final", emptySet<String>(), revoked(t0 + min + Surprises.UNDO_WINDOW_MS))
        assertNull(MediaCards.install(hero(), 1, list(), MediaCards.EARLIEST - 1))
        assertNull("a list can't be written before the start", MediaCards.install(st, 2, list(), t0 - 1))
        assertNull(MediaCards.problem(st))
    }

    // ------------------------------------------------------------------ F07

    @Test fun f07_aRoundJudgesOnlyOnTheSaveAndOnlineHeroItRead_alsoWithoutAMark() = kotlinx.coroutines.runBlocking {
        val epoch = RestoreEpoch()
        val guard = MarkGuard(epoch)
        val t = guard.current()!!
        assertTrue(MediaCards.mayJudge(t, t.restore, guard))
        assertFalse("no token", MediaCards.mayJudge(null, t.restore, guard))
        assertFalse("another restore generation", MediaCards.mayJudge(t, t.restore + 1, guard))
        guard.replacing { assertFalse("during an online replacement", MediaCards.mayJudge(t, t.restore, guard)) }
        assertFalse("after an online replacement", MediaCards.mayJudge(t, t.restore, guard))
        val t2 = guard.current()!!
        epoch.active = true; epoch.active = false
        assertFalse("after a restore", MediaCards.mayJudge(t2, t2.restore, guard))
        // The store takes the token before it reads the history (every round) and checks it under the lock.
        val src = listOf(File("src/main/java/com/hobbies/tracker/rpg/RpgStore.kt"), File("app/src/main/java/com/hobbies/tracker/rpg/RpgStore.kt")).first { it.exists() }.readText()
        val take = src.indexOf("val mediaSave = markGuard.current()")
        assertTrue(take > 0 && take < src.indexOf("book.readOrdered { inTx -> repo.snapshotNow(inTx) }"))
        assertTrue(src.contains("if (MediaCards.mayJudge(mediaSave, restoreGen, markGuard)) MediaCards.round("))
        assertEquals("the only call of the media round", 1, Regex("MediaCards\\.round\\(").findAll(src).count())
    }

    // ------------------------------------------------------------------ F08

    @Test fun f08_theRedoOfADropIsDeterministic_andTheBooksStayClean() {
        var st = installed(hero(), 1, 2)
        st = round(st, t0 + min, m(1, 1), m(2, 1))
        val d = live(st).filter { it.how == "drop" }.associate { it.id to it.card }
        assertEquals(2, d.size)
        st = clean(round(st, t0 + 2 * min, m(1, 0, false), m(2, 0, false)), t0 + 2 * min, "undo")
        assertTrue(live(st).isEmpty())
        st = clean(round(st, t0 + 3 * min, m(1, 1), m(2, 1)), t0 + 3 * min, "redo")
        assertEquals(d, live(st).filter { it.how == "drop" }.associate { it.id to it.card })
        roundTrip(st)
    }

    // ------------------------------------------------------------------ F09

    @Test fun f09_publishingASaveWithoutLists_clearsTheShelvesAnEarlierSavePublished() {
        val keep = MediaShelf.sets
        try {
            val st = round(installed(hero(), 1), t0 + min, m(1, 1))
            val made = MediaShelf.Title("demo", "Made-up part B shelf", 0, emptyList())
            MediaShelf.sets = listOf(made)
            MediaCards.publish(st, listOf(m(1, 1)))
            assertEquals(listOf("t1"), MediaShelf.sets.map { it.key })
            MediaShelf.sets = MediaShelf.sets + made
            MediaCards.publish(hero(), listOf(m(1, 1))) // an empty book restored / another hero
            assertEquals(listOf("demo"), MediaShelf.sets.map { it.key })
        } finally { MediaShelf.sets = keep }
    }

    // ------------------------------------------------------------------ F10

    @Test fun f10_wipeOfTheMadeTitles_takesBackOnlyThose_andLeavesAConsistentHero() {
        var st = installed(hero(), 1, 2, 3)
        st = round(st, t0 + min, m(1, 1), m(2, 1), m(3, 1))
        st = (MediaCards.buy(st, MediaCards.offer(st, 1, 0)!!, 0, t0 + 2 * min) as MediaCards.Result.Ok).st
        st = clean(st, t0 + 2 * min)
        val w = clean(MediaCards.wipe(st, t0 + 3 * min, setOf(1L, 2L)), t0 + 3 * min, "wiped")
        assertEquals(setOf(3L), w.cards.media.sets.keys)
        assertTrue(w.cards.media.ents.values.all { it.item == 3L && it.ev == 3L })
        assertTrue(w.claimed.filter { MediaCards.isAnyRef(it) }.all { w.cards.media.ents[it]?.revoked == false })
        roundTrip(w)
        val all = clean(MediaCards.wipe(w, t0 + 4 * min), t0 + 4 * min, "all")
        assertTrue(all.cards.media.empty)
        assertTrue(all.claimed.none { MediaCards.isAnyRef(it) })
        assertTrue(all.stickers.keys.none { it.startsWith(Cards.KIND) })
    }
}

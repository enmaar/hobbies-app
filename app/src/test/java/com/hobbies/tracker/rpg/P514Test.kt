package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5-14 (D229/D230, owner numbers card "Mid + pity, Deity not craftable"): crafting, its Undo, duplicate protection
 * (pity 5), near-complete ½ and the retired pack. Kit cases B32-T01..T03, B36-T01..T03 (design §5 item 8).
 */
class P514Test {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L
    private fun of(r: Rarity) = Stickers.ofRarity(r).sortedBy { it.id }
    private val commons = of(Rarity.COMMON)
    private val N1 = "00000000000000a1"
    private val N2 = "00000000000000b2"
    private val rares = of(Rarity.RARE)

    /** A rolled-out hero owning [stickers] (all of it from before cards), with [gold]. */
    private fun hero(stickers: Map<String, Int>, gold: Int = 10_000): RpgState {
        val st = RpgState(heroClass = "MONK", name = "T", startedAt = t0 - 30 * 86_400_000L, seed = 42, gold = gold, goldEarned = gold, stickers = stickers)
        val on = Cards.activate(Ledger.ensure(st, t0 - min, "update"), t0 - min)
        assertTrue(Cards.active(on.cards))
        return on
    }

    private fun ok(r: Crafting.Result): RpgState = (r as? Crafting.Result.Ok)?.st ?: error("refused: ${(r as Crafting.Result.No).why}")

    private fun checks(st: RpgState) {
        assertTrue("legacy + acq - used = counts", Cards.invariant(st))
        assertNull(Cards.problem(st))
        val a = Ledger.audit(st)
        assertTrue("books balance", a.ok)
        assertTrue(a.overPaid.isEmpty() && a.unclaimed.isEmpty())
    }

    @Test fun quote_midPrices_sparesMostCopiedFirst_lastCopyNeverOffered() {
        val target = commons[0]
        val st = hero(mapOf(commons[1].id to 3, commons[2].id to 2, commons[3].id to 1, rares[0].id to 5))
        val q = Crafting.quote(st, target.id, t0)!!
        assertNull(q.why)
        assertEquals(60, q.gold)
        assertEquals(2, q.need)
        assertEquals("the most-copied card first, never its last copy", listOf(commons[1].id to 2), q.spares)
        assertEquals(3, q.have)
        assertEquals(listOf(180, 500, 1200, 3000), listOf(Rarity.RARE, Rarity.VERY_RARE, Rarity.EPIC, Rarity.LEGENDARY).map { Crafting.GOLD[it] })
        assertEquals(listOf(2, 2, 1, 1), listOf(Rarity.RARE, Rarity.VERY_RARE, Rarity.EPIC, Rarity.LEGENDARY).map { Crafting.SPARES[it] })
        assertFalse("Deity is not craftable (achievements only)", Crafting.craftable(Rarity.DEITY))
        assertNull("only sticker cards are craftable", Crafting.quote(st, "crd_" + "a".repeat(32), t0))
    }

    @Test fun craft_oneEntry_exactCost_noRefund_lastCopyKept_recordsBalance() {
        val target = commons[0]
        val st = hero(mapOf(commons[1].id to 2, commons[2].id to 2, rares[0].id to 1))
        val q = Crafting.quote(st, target.id, t0)!!
        assertEquals(listOf(commons[1].id to 1, commons[2].id to 1), q.spares)
        val after = ok(Crafting.craft(st, q, t0, N1))
        assertEquals(st.gold - 60, after.gold)
        assertEquals("spending spares gives no gold back", st.goldEarned, after.goldEarned)
        assertEquals(1, after.stickers[target.id])
        assertEquals(1, after.stickers[commons[1].id]); assertEquals(1, after.stickers[commons[2].id])
        assertTrue("no card lost its last copy", st.stickers.keys.all { (after.stickers[it] ?: 0) >= 1 })
        val e = after.ledger.entries.last()
        assertEquals("craft:1:$N1", e.ref); assertEquals(Ledger.CRAFT, e.cls); assertEquals(0, e.refund)
        assertEquals(Bal(gold = -60, stickers = mapOf(target.id to 1, commons[1].id to -1, commons[2].id to -1)), e.d)
        assertEquals(1, after.cards.crafts)
        assertEquals(1, after.ledger.entries.size - st.ledger.entries.size)
        assertEquals("craft", after.cards.acq.last { it.card == target.id }.src)
        assertEquals(setOf("craft"), after.cards.used.filter { it.ref == "craft:1:$N1" }.map { it.why }.toSet())
        assertEquals("Crafted", CardShelf.srcLabel("craft"))
        assertTrue(Cards.explained(after.cards)[target.id] == 1L)
        assertFalse("a craft is a spend, never a reward id", "craft:1:$N1" in after.claimed)
        checks(after)
        // The next craft gets the next ref.
        val q2 = Crafting.quote(after.copy(stickers = after.stickers + (commons[3].id to 4)), commons[4].id, t0)!!
        val after2 = ok(Crafting.craft(after.copy(stickers = after.stickers + (commons[3].id to 4)), q2, t0 + min, N2))
        assertEquals("craft:2:$N2", after2.ledger.entries.last().ref)
    }

    @Test fun refused_insufficientGold_spares_owned_deity_notRolledOut_nothingWritten() {
        val target = rares[0]
        val poor = hero(mapOf(rares[1].id to 3), gold = 179)
        val q = Crafting.quote(poor, target.id, t0)!!
        assertEquals("You need 180 gold.", q.why)
        assertTrue(Crafting.craft(poor, q, t0) is Crafting.Result.No)
        val noSpares = hero(mapOf(rares[1].id to 2))
        assertEquals("You need 2 spare rare copies (you have 1).", Crafting.quote(noSpares, target.id, t0)!!.why)
        val owned = hero(mapOf(target.id to 1, rares[1].id to 5))
        assertEquals("You already own this card.", Crafting.quote(owned, target.id, t0)!!.why)
        of(Rarity.DEITY).firstOrNull()?.let { deity ->
            assertEquals("Deity cards come only from real achievements.", Crafting.quote(hero(mapOf(commons[1].id to 1)), deity.id, t0)!!.why)
        }
        val raw = RpgState(heroClass = "MONK", gold = 9999, stickers = mapOf(rares[1].id to 5))
        assertEquals("Your card book isn't ready yet. Earn any reward first.", Crafting.quote(raw, target.id, t0)!!.why)
        // A quote that looked fine is refused when it is stale: nothing written.
        val st = hero(mapOf(rares[1].id to 3))
        val shown = Crafting.quote(st, target.id, t0)!!
        val changed = st.copy(stickers = st.stickers + (rares[2].id to 4))
        val r = Crafting.craft(changed, shown, t0)
        assertTrue("different spares now: refused", r is Crafting.Result.No)
        assertTrue("gold below the price now: refused", Crafting.craft(st.copy(gold = shown.gold - 1), shown, t0) is Crafting.Result.No)
        // A double tap: the second craft of the same quote finds the card owned.
        val once = ok(Crafting.craft(st, shown, t0))
        assertEquals("You already own this card.", (Crafting.craft(once, shown, t0) as Crafting.Result.No).why)
    }

    @Test fun nearComplete_setWithThreeOrFewerMissing_costsHalf() {
        val set = Stickers.inSet(StickerSet.FF9).sortedBy { it.id }
        val missing = set.first { it.rarity == Rarity.COMMON || it.rarity == Rarity.RARE }
        val spare = set.first { it.id != missing.id && it.rarity == missing.rarity }
        val gone = set.filter { it.id != missing.id && it.id != spare.id }.take(2).map { it.id }.toSet()
        val have = set.filter { it.id != missing.id && it.id !in gone }.associate { it.id to if (it.id == spare.id) 5 else 1 }
        val st = hero(have)
        val q = Crafting.quote(st, missing.id, t0)!!
        assertTrue("3 missing in the set", q.near)
        assertEquals(Crafting.GOLD.getValue(missing.rarity) / 2, q.gold)
        val far = hero(mapOf(spare.id to 5))
        assertFalse(Crafting.quote(far, missing.id, t0)!!.near)
    }

    @Test fun undo_withinFiveMinutes_exactlyBack_onlyOnce_notAfterLaterChange() {
        val target = commons[0]
        val st = hero(mapOf(commons[1].id to 3))
        val crafted = ok(Crafting.craft(st, Crafting.quote(st, target.id, t0)!!, t0, N1))
        assertNotNull(Crafting.undoable(crafted, t0 + 4 * min))
        assertNull("5 minutes", Crafting.undoable(crafted, t0 + 5 * min))
        assertTrue("ChatGPT F02: another craft's ref is refused", Crafting.undo(crafted, t0 + 2 * min, "craft:1:$N2") is Crafting.Result.No)
        val back = ok(Crafting.undo(crafted, t0 + 2 * min, "craft:1:$N1"))
        assertEquals(st.gold, back.gold); assertEquals(st.goldEarned, back.goldEarned)
        assertEquals(st.stickers, back.stickers)
        val c = back.ledger.entries.last()
        assertEquals("undo:craft:1:$N1", c.ref); assertEquals(Ledger.CORRECTION, c.cls); assertEquals("craft:1:$N1", c.link)
        assertEquals("the craft counter never goes back (no ref is reused)", 1, back.cards.crafts)
        assertEquals("undo", back.cards.acq.last().src)
        assertEquals("Given back by an Undo", CardShelf.srcLabel("undo"))
        checks(back)
        assertTrue("only once", Crafting.undo(back, t0 + 3 * min, "craft:1:$N1") is Crafting.Result.No)
        // A later change of one of its cards (here: a duplicate of the crafted card earned) blocks the Undo, so no refund is kept.
        var later = Ledger.post(crafted.copy(stickers = crafted.stickers + (target.id to 2), gold = crafted.gold + 5, goldEarned = crafted.goldEarned + 5),
            "quest:x", Ledger.QUEST, t0 + min, Bal(gold = 5, earned = 5, stickers = mapOf(target.id to 1)), refund = 5)
        later = later.copy(claimed = later.claimed + "quest:x")
        assertNull(Crafting.undoable(later, t0 + 2 * min))
        // A later change of unrelated cards doesn't.
        val other = Ledger.post(crafted.copy(stickers = crafted.stickers + (rares[0].id to 1)), "quest:y", Ledger.QUEST, t0 + min, Bal(stickers = mapOf(rares[0].id to 1)))
        assertNotNull(Crafting.undoable(other.copy(claimed = other.claimed + "quest:y"), t0 + 2 * min))
        assertTrue("no craft, nothing to undo", Crafting.undo(st, t0, "craft:1:$N1") is Crafting.Result.No)
    }

    @Test fun pity_fiveDuplicatesInARow_thenAMissingCardOfTheSameRarity() {
        val dup = commons[0]
        var have = mapOf(dup.id to 1)
        var pity = emptyMap<String, Int>()
        repeat(5) { i ->
            val (got, p) = Crafting.protect(dup, "quest:$i", have, pity, 7)
            assertEquals(dup, got); pity = p; have = have + (dup.id to (have[dup.id] ?: 0) + 1)
        }
        assertEquals(5, pity[Rarity.COMMON.name])
        val (x, p6) = Crafting.protect(dup, "quest:6", have, pity, 7)
        assertEquals(Rarity.COMMON, x.rarity)
        assertTrue("a missing card", (have[x.id] ?: 0) == 0)
        assertNull("the run starts over", p6[Rarity.COMMON.name])
        assertEquals("deterministic", x, Crafting.protect(dup, "quest:6", have, pity, 7).first)
        // A new card of the rarity resets the run; other rarities keep theirs.
        val (n, pn) = Crafting.protect(commons[1], "quest:7", have, pity + (Rarity.RARE.name to 3), 7)
        assertEquals(commons[1], n); assertNull(pn[Rarity.COMMON.name]); assertEquals(3, pn[Rarity.RARE.name])
        // A complete rarity: an ordinary duplicate, counter kept.
        val all = commons.associate { it.id to 2 }
        val (c, pc) = Crafting.protect(dup, "quest:8", all, mapOf(Rarity.COMMON.name to 5), 7)
        assertEquals(dup, c); assertEquals(5, pc[Rarity.COMMON.name])
        // A protected surprise is marked, so its redo after an Undo is protected again (counter untouched).
        val (s1, ps) = Crafting.protect(dup, "chest:99", have, pity, 7)
        assertTrue((have[s1.id] ?: 0) == 0)
        assertEquals(1, ps["${Crafting.MARK}chest:99#${s1.id}"])
        assertEquals(s1.id, Crafting.markOf(ps, "chest:99"))
        val (s2, ps2) = Crafting.protect(dup, "chest:99", have, ps + (Rarity.COMMON.name to 1), 7)
        assertEquals(s1, s2); assertEquals(1, ps2[Rarity.COMMON.name])
        assertNull(Crafting.problem(CardBook(version = 1, from = 1, pity = ps)))
    }

    @Test fun pity_inTheRealRewardRound_protectedDropPaysNoRefund_counterSaved() {
        val dup = commons[0]
        val st = hero(mapOf(dup.id to 1)).copy(cards = hero(mapOf(dup.id to 1)).cards.copy(pity = mapOf(Rarity.COMMON.name to 4)))
        val ev = (1..3).map { RpgEvent("quest:p$it", "quest", 0, 0, "daily", "Q$it") }
        val pay = RewardRound.pay(st, ev, t0, firstTime = false) { _, _ -> dup }
        val got = pay.got.map { it.second!! }
        assertEquals("5th duplicate in a row stays a duplicate", dup, got[0])
        assertTrue("then a missing card", got[1] != dup && got[1].rarity == Rarity.COMMON)
        assertEquals("the run starts over", dup, got[2])
        assertEquals(mapOf("quest:p1" to 5, "quest:p3" to 5), pay.refunds)
        assertEquals(1, pay.state.cards.pity[Rarity.COMMON.name])
        assertEquals(1, pay.state.stickers[got[1].id])
        checks(pay.state)
        // The hero's first (set-up) round never protects, and neither does a hero without a card book.
        val first = RewardRound.pay(st, ev, t0, firstTime = true) { _, _ -> dup }
        assertTrue(first.got.all { it.second == dup })
        val raw = RpgState(heroClass = "MONK", stickers = mapOf(dup.id to 1), cards = CardBook())
        assertTrue(RewardRound.pay(raw, ev, t0, firstTime = false) { _, _ -> dup }.got.all { it.second == dup })
    }

    @Test fun savedBook_bounds_andBackupRoundTrip() {
        val ok = CardBook(version = 1, from = 1, crafts = 3, pity = mapOf("RARE" to 2, "x:chest:1#${commons[0].id}" to 1))
        assertNull(Crafting.problem(ok))
        assertNotNull(Crafting.problem(ok.copy(crafts = -1)))
        assertNotNull(Crafting.problem(ok.copy(crafts = Crafting.MAX_CRAFTS + 1)))
        assertNotNull(Crafting.problem(ok.copy(pity = mapOf("RARE" to 6))))
        assertNotNull(Crafting.problem(ok.copy(pity = mapOf("RARE" to 0))))
        assertNotNull(Crafting.problem(ok.copy(pity = mapOf("MYTHIC" to 1))))
        assertNotNull(Crafting.problem(ok.copy(pity = (1..21).associate { "x:chest:$it#${commons[0].id}" to it })))
        // ChatGPT F05: a mark is ranked 1..20 (no overflow), names a catalog card, and each rank and event once.
        assertNotNull(Crafting.problem(ok.copy(pity = mapOf("x:chest:1#${commons[0].id}" to Int.MAX_VALUE))))
        assertNotNull(Crafting.problem(ok.copy(pity = mapOf("x:chest:1" to 1))))
        assertNotNull(Crafting.problem(ok.copy(pity = mapOf("x:chest:1#" to 1))))
        assertNull("a card no longer in the catalog never fails a backup", Crafting.problem(ok.copy(pity = mapOf("x:chest:1#gone:card" to 1))))
        assertNotNull(Crafting.problem(ok.copy(pity = mapOf("x:chest:1#${commons[0].id}" to 1, "x:chest:2#${commons[1].id}" to 1))))
        assertNotNull(Crafting.problem(ok.copy(pity = mapOf("x:chest:1#${commons[0].id}" to 1, "x:chest:1#${commons[1].id}" to 2))))
        assertNotNull("crafting without a rolled-out book", Crafting.problem(CardBook(crafts = 1)))
        assertNotNull(Cards.problem(CardBook(pity = mapOf("RARE" to 1))))
        // Hero file / backup: the counters survive exactly.
        val st = hero(mapOf(commons[1].id to 3))
        val crafted = ok(Crafting.craft(st, Crafting.quote(st, commons[0].id, t0)!!, t0, N1)).let { it.copy(cards = it.cards.copy(pity = mapOf("EPIC" to 2))) }
        val json = Json { encodeDefaults = false }
        val back = BackupFormat.decodeHero(json.encodeToJsonElement(RpgState.serializer(), crafted))
        assertEquals(crafted.cards, back.cards)
        assertNull(Cards.problem(back))
        // The online row never carries crafting state (phone only).
        assertEquals(0, Cards.forCloud(crafted.cards).crafts)
        assertTrue(Cards.forCloud(crafted.cards).pity.isEmpty())
    }

    @Test fun redoOfASurprise_isFrozen_undoRedoCannotFarmPity() {
        // Review A-F1/B-F1: a chest duplicate at counter 4, then ten Undo + add again cycles: the same card every time and
        // the counter stays where the first payment left it.
        val dup = commons[0]
        val base0 = hero(mapOf(dup.id to 1))
        var st = base0.copy(cards = base0.cards.copy(pity = mapOf(Rarity.COMMON.name to 4)))
        val ev = listOf(RpgEvent("chest:77", "chest", 0, 0, "daily", "Chest"))
        st = RewardRound.pay(st, ev, t0, firstTime = false) { _, _ -> dup }.state
        assertEquals(5, st.cards.pity[Rarity.COMMON.name])
        assertEquals(2, st.stickers[dup.id])
        repeat(10) { i ->
            // The Undo: the copy goes back with a correction linked to the surprise (as Surprises.revokeUndone books it).
            val back = st.copy(stickers = st.stickers + (dup.id to st.stickers.getValue(dup.id) - 1), claimed = st.claimed - "chest:77",
                gold = st.gold - 5, goldEarned = st.goldEarned - 5)
            st = Ledger.record(st, back, "undo:chest:77:${i + 1}", Ledger.CORRECTION, t0 + i, link = "chest:77")
            val pay = RewardRound.pay(st, ev, t0 + i, firstTime = false) { _, _ -> dup }
            assertEquals("the frozen outcome", dup, pay.got.single().second)
            st = pay.state
            assertEquals("counters never move on a redo", 5, st.cards.pity[Rarity.COMMON.name])
            checks(st)
        }
        // A genuinely new duplicate afterwards is the one the counter protects.
        val next = RewardRound.pay(st, listOf(RpgEvent("quest:n", "quest", 0, 0, "daily", "Q")), t0 + 20, firstTime = false) { _, _ -> dup }
        assertTrue(next.got.single().second != dup)
        // Review B-F3: the protected copy's record shows no odds (the pull didn't decide it).
        val rec = next.state.cards.acq.last()
        assertEquals("quest:n", rec.ref); assertNull(rec.pull)
        assertNull(CardShelf.odds(rec.pull, rec.luck, rec.let { Rarity.COMMON }))
    }

    @Test fun aCopyASurpriseCanStillTakeBack_isNeverASpare() {
        // Review B-F2: Y's second copy came from a chest 2 minutes ago (its log's Undo could take it back).
        val y = commons[1]
        val st = hero(mapOf(y.id to 2, commons[2].id to 3)).copy(recentSurprises = mapOf("chest:1" to SurpriseGift(t0 - 2 * min, sticker = y.id)))
        assertEquals(listOf(commons[2].id to 2), Crafting.sparesOf(st, Rarity.COMMON, t0))
        assertEquals("after the Undo window it is a spare again", listOf(commons[2].id to 2, y.id to 1), Crafting.sparesOf(st, Rarity.COMMON, t0 + 20 * min))
        val q = Crafting.quote(st, commons[0].id, t0)!!
        assertTrue(q.spares.none { it.first == y.id })
    }

    @Test fun crafts_neverBelowTheHighestCraftRef() {
        val st = hero(mapOf(commons[1].id to 3))
        val crafted = ok(Crafting.craft(st, Crafting.quote(st, commons[0].id, t0)!!, t0))
        assertNull(Crafting.problem(crafted))
        assertNotNull("a lowered counter is refused", Crafting.problem(crafted.copy(cards = crafted.cards.copy(crafts = 0))))
        assertNotNull(Cards.problem(crafted.copy(cards = crafted.cards.copy(crafts = 0))))
    }

    // ------------------------------------------------------------------ ChatGPT closeout (F01, F02, F03, F05, F06)

    @Test fun chatgptF01_restoreOfAnOlderBackup_neverReusesACraftOrUndoRef() {
        var st = hero(mapOf(commons[1].id to 9, commons[2].id to 9))
        val seen = HashSet<String>()
        fun craftNext(s: RpgState, at: Long): RpgState {
            val id = commons.drop(3).first { (s.stickers[it.id] ?: 0) <= 0 }.id
            val n = ok(Crafting.craft(s, Crafting.quote(s, id, at)!!, at))
            val r = n.ledger.entries.last().ref
            assertTrue("ref $r never used before", seen.add(r))
            return n
        }
        st = craftNext(st, t0)
        val backup = st // the backup holds craft 1
        st = craftNext(st, t0 + min)
        assertEquals(2, st.cards.crafts)
        // Restore the older backup: the count is 1 again, the next craft is number 2 again, with a new ref.
        st = backup
        st = craftNext(st, t0 + 2 * min)
        assertEquals(2, st.cards.crafts)
        assertEquals(2, seen.count { Crafting.countOf(it) == 2 })
        val undone = ok(Crafting.undo(st, t0 + 3 * min, st.ledger.entries.last().ref))
        assertTrue("its Undo is unique too", seen.add(undone.ledger.entries.last().ref))
        checks(undone)
        // Online recovery: the phone keeps its own card book, so its count (and so every later ref) never goes back.
        assertEquals(undone.cards.crafts, Cards.forReplace(undone.cards, Cards.forCloud(undone.cards)).crafts)
        // A nonce that isn't 16 hex characters makes no ref at all: refused.
        val q = Crafting.quote(backup, commons[5].id, t0 + 4 * min)!!
        assertTrue(Crafting.craft(backup, q, t0 + 4 * min, "zz") is Crafting.Result.No)
    }

    @Test fun chatgptF02_undoOnlyForTheCraftItWasShownFor() {
        val st = hero(mapOf(commons[1].id to 9))
        val c1 = ok(Crafting.craft(st, Crafting.quote(st, commons[3].id, t0)!!, t0, N1))
        val c2 = ok(Crafting.craft(c1, Crafting.quote(c1, commons[4].id, t0 + 1)!!, t0 + 1, N2))
        // A delayed Undo for craft 1 after craft 2: refused, nothing written.
        val r = Crafting.undo(c2, t0 + min, "craft:1:$N1")
        assertTrue(r is Crafting.Result.No)
        // Undo of craft 2 works; then craft 1 still can't be undone (it isn't the hero's latest craft any more).
        val back = ok(Crafting.undo(c2, t0 + min, "craft:2:$N2"))
        assertTrue(Crafting.undo(back, t0 + min, "craft:1:$N1") is Crafting.Result.No)
        checks(back)
    }

    @Test fun chatgptF03_aProtectedSurpriseRedoGivesTheSameCard_evenAfterTheCollectionChanged() {
        val dup = commons[0]
        val base0 = hero(mapOf(dup.id to 1))
        var st = base0.copy(cards = base0.cards.copy(pity = mapOf(Rarity.COMMON.name to 5)))
        val chest = listOf(RpgEvent("chest:77", "chest", 0, 0, "daily", "Chest"))
        st = RewardRound.pay(st, chest, t0, firstTime = false) { _, _ -> dup }.state
        val x = Crafting.markOf(st.cards.pity, "chest:77")!!
        assertEquals(1, st.stickers[x])
        // The real Undo (the log is gone), then the hero gets that card some other way, then the redo.
        st = Surprises.revokeUndone(st, emptySet(), t0 + min)
        assertEquals(0, st.stickers[x] ?: 0)
        st = Ledger.post(st.copy(stickers = st.stickers + (x to 1)), "quest:other", Ledger.QUEST, t0 + min, Bal(stickers = mapOf(x to 1)))
        st = st.copy(claimed = st.claimed + "quest:other")
        val redo = RewardRound.pay(st, chest, t0 + 2 * min, firstTime = false) { _, _ -> dup }
        assertEquals("the frozen card, not a new pick", x, redo.got.single().second!!.id)
        assertEquals("now a duplicate: its ordinary refund", 2, redo.state.stickers[x])
        assertTrue((redo.refunds["chest:77"] ?: 0) > 0)
        assertEquals("counters untouched", st.cards.pity, redo.state.cards.pity)
        checks(redo.state)
    }

    @Test fun chatgptF05_marksNeverOverflow_andDamagedCraftRecordsAreRefusedByTheBackupCheck() {
        // 25 protected surprises: the marks stay ranked 1..20 (the oldest go), and the book stays valid.
        var pity = emptyMap<String, Int>()
        val have = mapOf(commons[0].id to 2)
        repeat(25) { i -> pity = Crafting.protect(commons[0], "chest:$i", have, pity + (Rarity.COMMON.name to 5), 7).second }
        val marks = pity.filterKeys { it.startsWith(Crafting.MARK) }
        assertEquals(Crafting.MARKS_MAX, marks.size)
        assertEquals((1..Crafting.MARKS_MAX).toSet(), marks.values.toSet())
        assertNotNull("the newest is kept", Crafting.markOf(pity, "chest:24")); assertNull("the oldest went", Crafting.markOf(pity, "chest:0"))
        assertNull(Crafting.problem(CardBook(version = 1, from = 1, pity = pity)))
        // Damaged crafting records through the real backup inspection path: refused whole.
        val st = hero(mapOf(commons[1].id to 9))
        val crafted = ok(Crafting.craft(st, Crafting.quote(st, commons[3].id, t0)!!, t0, N1))
        val undone = ok(Crafting.undo(crafted, t0 + min, "craft:1:$N1"))
        fun inspect(s: RpgState) = BackupCheck.inspect(BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), s, PortableSettings(), true, "test", t0)), true)
        assertTrue(inspect(undone) is Inspection.Ok)
        fun ledger(s: RpgState, f: (LedgerEntry) -> LedgerEntry) = s.copy(ledger = s.ledger.copy(entries = s.ledger.entries.map(f)))
        val damaged = listOf(
            ledger(undone) { if (it.cls == Ledger.CRAFT) it.copy(ref = "craft:1") else it }, // old-style / malformed ref
            ledger(undone) { if (it.cls == Ledger.CRAFT) it.copy(ref = "craft:1:$N1:x") else it },
            ledger(undone) { if (it.cls == Ledger.CORRECTION && it.link?.startsWith("craft:") == true) it.copy(d = it.d.copy(gold = it.d.gold + 1)) else it }, // not the exact reverse
            ledger(undone) { if (it.cls == Ledger.CORRECTION && it.link?.startsWith("craft:") == true) it.copy(link = "craft:1:$N2", ref = "undo:craft:1:$N2") else it }, // links nothing
            ledger(undone) { if (it.cls == Ledger.CORRECTION && it.link?.startsWith("craft:") == true) it.copy(ref = "undo:other") else it },
            undone.copy(cards = undone.cards.copy(pity = mapOf("x:chest:1#${commons[0].id}" to Int.MAX_VALUE))),
        )
        for ((i, d) in damaged.withIndex()) {
            assertNotNull("case $i", Crafting.problem(d).let { it ?: Crafting.problem(d.cards) })
            assertTrue("case $i refused by the backup check", inspect(d) is Inspection.Problem)
        }
        // A second Undo of the same craft is refused too.
        val c = undone.ledger.entries.last()
        val twice = undone.copy(ledger = undone.ledger.copy(entries = undone.ledger.entries + c.copy(seq = c.seq + 1)))
        assertNotNull(Crafting.problem(twice))
    }

    @Test fun chatgptF05_aCraftFoldedIntoTheCheckpoint_itsLaterUndoStaysValid() {
        var st = hero(mapOf(commons[1].id to 9))
        fun fill(s: RpgState, k: Int, tag: String): RpgState { var x = s; repeat(k) { i -> x = Ledger.record(x, x.copy(gold = x.gold + 1, goldEarned = x.goldEarned + 1), "fix:$tag:$i", Ledger.COMP, t0) }; return x }
        st = fill(st, Ledger.FOLD_N - 1 - st.ledger.entries.size, "a")
        st = ok(Crafting.craft(st, Crafting.quote(st, commons[3].id, t0)!!, t0, N1))
        st = fill(st, Ledger.FOLD_AT - st.ledger.entries.size, "b")
        // The Undo is the write that crosses FOLD_AT: the hero write's guard folds the oldest entries, the craft among them.
        st = Ledger.guard(st, ok(Crafting.undo(st, t0 + min, "craft:1:$N1")), t0 + min)
        assertTrue("the craft was folded", st.ledger.entries.none { it.cls == Ledger.CRAFT } && (st.ledger.cp?.folded ?: 0) > 0)
        assertNull(Crafting.problem(st))
        // That Undo with a shape no craft can have (gold taken instead of given back): refused.
        assertNotNull(Crafting.problem(st.copy(ledger = st.ledger.copy(entries = st.ledger.entries.map { if (it.link == "craft:1:$N1") it.copy(d = it.d.copy(gold = -it.d.gold)) else it }))))
    }

    @Test fun chatgptF06_realSurpriseUndoAfterACraft_neverTakesALastCopy() {
        // A chest gives a duplicate of Y (Y = 2); a craft right after can't use that copy (it can still be taken back).
        val y = commons[1]
        val base = hero(mapOf(y.id to 1, commons[2].id to 3))
        val chest = listOf(RpgEvent("chest:5", "chest", 0, 0, "daily", "Chest"))
        var st = RewardRound.pay(base, chest, t0, firstTime = false) { _, _ -> y }.state
        assertEquals(2, st.stickers[y.id])
        val q = Crafting.quote(st, commons[0].id, t0 + min)!!
        assertTrue("the surprise copy is not a spare", q.spares.none { it.first == y.id })
        st = ok(Crafting.craft(st, q, t0 + min, N1))
        // The real Undo of the log takes the chest back, inside its window (with the card records booked in the same
        // write, as every hero write does): every card keeps at least one copy.
        st = Cards.note(Surprises.revokeUndone(st, emptySet(), t0 + 2 * min), t0 + 2 * min)
        assertEquals(1, st.stickers[y.id])
        assertTrue(base.stickers.keys.all { (st.stickers[it] ?: 0) >= 1 })
        assertEquals(1, st.stickers[commons[0].id])
        checks(st)
        // Window boundary: one ms before the end the copy is still held back; at the end it is a spare.
        val held = RewardRound.pay(base, chest, t0, firstTime = false) { _, _ -> y }.state
        assertTrue(Crafting.sparesOf(held, Rarity.COMMON, t0 + Surprises.UNDO_WINDOW_MS - 1).none { it.first == y.id })
        assertTrue(Crafting.sparesOf(held, Rarity.COMMON, t0 + Surprises.UNDO_WINDOW_MS).any { it.first == y.id })
        // A device clock set back: the copy stays held back (never offered early).
        assertTrue(Crafting.sparesOf(held, Rarity.COMMON, t0 - 60 * min).none { it.first == y.id })
    }
}

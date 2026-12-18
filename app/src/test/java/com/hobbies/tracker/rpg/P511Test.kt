package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P5-11 (D225–D228, D335, D336): the card migration on synthetic saves (made-up sticker counts, made-up titles), through the
 * real ledger, reward payment, Undo, album clean-up, backup check and online-row code.
 */
class P511Test {
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC
    private val min = 60_000L

    private fun stk(id: String, r: Rarity = Rarity.COMMON) = Sticker(id, StickerSet.entries.first { id.startsWith(it.name + ":") }, id, Kind.CHARACTER, r)

    /** A real-shaped synthetic hero: legacy stickers from before the ledger, then a ledger with real sticker payments. */
    private fun hero(extra: Map<String, Int> = emptyMap()): RpgState {
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 4242L, gold = 500,
            stickers = mapOf("FF9:alpha" to 2, "FFX:beta" to 1, "SO3:gamma" to 3) + extra)
        st = Ledger.ensure(st, t0 - 100 * min, "update")
        st = RewardRound.pay(st, listOf(RpgEvent("chest:11", "chest", 0, 0, "daily", "chest", day = "2026-11-29")), t0 - 90 * min, false) { _, _ -> stk("FF9:alpha") }.state
        st = RewardRound.pay(st, listOf(RpgEvent("raid:w48", "raid", 200, 2, "raid", "raid")), t0 - 80 * min, false) { _, _ -> stk("FFX:delta", Rarity.EPIC) }.state
        return st
    }

    private fun Map<String, Int>.clean() = filterValues { it != 0 }

    // ------------------------------------------------------------------ ids and the guard (D225)

    @Test fun ids_derivedRegisteredAndNeverASetPrefix() {
        assertTrue("crd" in Ids.KINDS && "ent" in Ids.KINDS)
        val e = Cards.entId("q25", 7, 1, 25)
        assertEquals("ent:card:q25:7:r1:25", e)
        assertTrue(Ids.isNewKindId(e))
        val c = Cards.cardOf(e)
        assertEquals(c, Cards.cardOf(e)) // the same every time (a redo lands on it)
        assertTrue(Regex("crd_[0-9a-f]{32}").matches(c) && Ids.isNewKindId(c))
        assertTrue(Cards.safeNewId(c))
        for (p in listOf("FF9:", "FFX:", "SO3:")) assertFalse(Cards.safeNewId(p + c))
        assertFalse("never in the drop pools", Stickers.byId.keys.any { it.startsWith("crd_") })
    }

    @Test fun oldClientAlbumCleanup_leavesNewCardsAlone() {
        // AC 2b: the album clean-up an older app runs on every load (unchanged code) on a post-P5-11 save.
        val card = Cards.cardOf(Cards.entId("finish", 3, 1, 1))
        val st = RpgState(heroClass = "MONK", gold = 10, stickers = mapOf(card to 1))
        val m = StickerMigration.migrate(st, known = emptyMap(), cleanSets = StickerSet.entries.toSet())
        assertFalse(m.changed)
        assertEquals(st, m.state)
    }

    // ------------------------------------------------------------------ the migration (D226, D228; B33-T01)

    @Test fun rollout_keepsEveryIdAndCount_backfillsRealRecords_restIsLegacy_twice() {
        val st = hero()
        val a = Cards.activate(st, t0)
        assertEquals(st.stickers, a.stickers)
        assertEquals(st.ledger, a.ledger)
        assertEquals(st.copy(cards = a.cards), a) // only the card book changed
        assertEquals(t0, a.cards.from)
        // Back-filled with their real refs, times and sources; nothing invented.
        val back = a.cards.acq
        assertEquals(listOf("chest:11" to "FF9:alpha", "raid:w48" to "FFX:delta"), back.map { it.ref to it.card })
        assertEquals(listOf("chest", "raid"), back.map { it.src })
        assertEquals(listOf(t0 - 90 * min, t0 - 80 * min), back.map { it.at })
        assertTrue(back.all { it.back })
        assertTrue("the chest's alpha was a duplicate", back[0].dup)
        assertEquals(mapOf("FF9:alpha" to 2, "FFX:beta" to 1, "SO3:gamma" to 3), a.cards.legacy)
        assertTrue(Cards.invariant(a))
        // Idempotent: a second run (and the same input again) changes nothing.
        assertEquals(a, Cards.activate(a, t0 + min))
        assertEquals(a, Cards.activate(st, t0))
        assertNull(Cards.problem(a))
    }

    @Test fun rollout_withoutLedgerEntries_allLegacy() {
        val st = Ledger.ensure(RpgState(heroClass = "MONK", stickers = mapOf("FF9:alpha" to 4)), t0, "update")
        val a = Cards.activate(st, t0)
        assertEquals(mapOf("FF9:alpha" to 4), a.cards.legacy)
        assertTrue(a.cards.acq.isEmpty() && Cards.invariant(a))
    }

    @Test fun afterRollout_payments_pack_undo_albumAndDrift_keepTheInvariant() {
        var st = Cards.activate(hero(), t0)
        // A reward payment: its record comes in the same write, with the event's odds table and the Lucky Star rank.
        st = st.copy(perks = mapOf(Perk.LUCKY.name to 2))
        st = Ledger.record(st, st, "noop", Ledger.SPEND, t0) // nothing changes: no entry
        st = RewardRound.pay(st, listOf(RpgEvent("kill:9", "kill", 300, 3, "kill3", "kill", 3)), t0 + min, false) { _, _ -> stk("SO3:eps", Rarity.LEGENDARY) }.state
        val k = st.cards.acq.last()
        assertEquals(listOf("kill:9", "SO3:eps", "kill", "kill3", 2, false), listOf(k.ref, k.card, k.src, k.pull, k.luck, k.dup))
        assertTrue(Cards.invariant(st))
        // A pack: three records (#2, #3 for the 2nd and 3rd card of one entry).
        var i = 0
        val (packed, _) = Shop.pack(st.copy(gold = 1000), t0 + 2 * min) { listOf(stk("FF9:alpha"), stk("FFX:beta"), stk("FFX:new"))[i++] }!!
        st = packed
        assertEquals(listOf("shop:pack:1", "shop:pack:1#2", "shop:pack:1#3"), st.cards.acq.takeLast(3).map { it.ref })
        assertTrue(st.cards.acq.takeLast(3).all { it.src == "pack" && it.pull == "pack" })
        assertTrue(Cards.invariant(st))
        // A surprise sticker undone within its window: a `used` line (undo); the invariant holds.
        st = RewardRound.pay(st, listOf(RpgEvent("chest:77", "chest", 0, 0, "daily", "chest", day = "2026-11-30")), t0 + 3 * min, false) { _, _ -> stk("FF9:zeta") }.state
        st = Cards.note(Surprises.revokeUndone(st, emptySet(), t0 + 4 * min), t0 + 4 * min)
        assertEquals(0, st.stickers["FF9:zeta"] ?: 0)
        assertEquals("undo", st.cards.used.last().why)
        assertTrue(Cards.invariant(st))
        // The album clean-up of a removed sticker (traded for gold, booked `fix:stickers:v1`): a `used` line (album).
        val known = (st.stickers.keys - "FF9:gone_monster").associateWith { stk(it) }
        var old = Cards.activate(hero().let { it.copy(stickers = it.stickers + ("FF9:gone_monster" to 2), ledger = Ledger.ensure(it.copy(ledger = RewardLedger(), stickers = it.stickers + ("FF9:gone_monster" to 2)), t0, "update").ledger) }, t0)
        assertTrue(Cards.invariant(old))
        old = Cards.note(StickerMigration.migrate(old, known = (old.stickers.keys - "FF9:gone_monster").associateWith { stk(it) }, cleanSets = StickerSet.entries.toSet(), now = t0 + 6 * min).state, t0 + 6 * min)
        assertTrue(old.cards.used.any { it.why == "album" && it.card == "FF9:gone_monster" && it.n == 2 })
        assertTrue(Cards.invariant(old))
        assertTrue(known.isNotEmpty())
        // A change the ledger never saw (an old file edited by hand): reconciled, never left unexplained.
        st = Cards.note(st.copy(stickers = st.stickers + ("FFX:beta" to 9)), t0 + 7 * min)
        assertTrue(Cards.invariant(st))
        assertEquals("import", st.cards.acq.last().src)
        assertNull(Cards.problem(st))
    }

    @Test fun beforeRollout_noteDoesNothing() {
        val st = hero()
        assertEquals(st, Cards.note(st, t0))
    }

    @Test fun records_foldAbove2000_exactTotals_acrossLedgerCheckpointFolds() {
        // ChatGPT additional check: 4,200 rewards through the ledger guard as HeroBook writes them, so the ledger folds its
        // checkpoint (above 4,000 entries) while the card records fold too. Every acquisition is counted exactly once.
        var st = Cards.activate(Ledger.ensure(RpgState(heroClass = "MONK"), t0, "update"), t0)
        val cpAt = st.ledger.cp!!.at
        val n = 4200
        repeat(n) { k ->
            val before = st
            val paid = RewardRound.pay(before, listOf(RpgEvent("chest:${k + 1}", "chest", 0, 0, "daily", "c")), t0 + k, false) { _, _ -> stk(if (k % 2 == 0) "FF9:alpha" else "FFX:beta") }.state
            st = Cards.note(Ledger.guard(before, paid, t0 + k), t0 + k)
        }
        assertTrue("the ledger folded", (st.ledger.cp?.folded ?: 0) > 0)
        assertEquals("a fold keeps the checkpoint time", cpAt, st.ledger.cp!!.at)
        assertTrue(st.cards.acq.size <= Cards.FOLD_AT)
        val gains = st.cards.acq.size + st.cards.folded.filter { !it.src.startsWith("-") }.sumOf { it.n }
        assertEquals(n, gains)
        assertTrue("no artificial removals", st.cards.used.isEmpty() && st.cards.folded.none { it.src.startsWith("-") })
        assertEquals("no reconciling", 0L, st.cards.rec)
        assertTrue(st.cards.acq.none { it.src == "import" } && st.cards.folded.none { it.src == "import" })
        assertEquals(mapOf("FF9:alpha" to n / 2, "FFX:beta" to n / 2), st.stickers)
        assertTrue(Cards.invariant(st))
        assertNull(Cards.problem(st))
    }

    @Test fun reconcileCount_isTakenBeforeFolding_andLargeDifferencesAreOneLine() {
        // ChatGPT F04: a reconcile that pushes the records over the fold threshold is still counted in full.
        var st = Cards.activate(Ledger.ensure(RpgState(heroClass = "MONK"), t0, "update"), t0)
        st = st.copy(stickers = mapOf("FF9:alpha" to 1990), cards = st.cards.copy(acq = List(1990) { CardAcq("chest:${it + 1}", "FF9:alpha", t0, "chest") }))
        assertTrue(Cards.invariant(st))
        val after = Cards.note(st.copy(stickers = mapOf("FF9:alpha" to 2040)), t0 + min)
        assertTrue("folded", after.cards.folded.isNotEmpty())
        assertEquals(50L, Cards.reconciled(st.cards, after.cards))
        assertTrue(Cards.invariant(after))
        // ChatGPT F01: a huge unexplained count is one folded line, never a million records.
        val big = Cards.note(st.copy(stickers = mapOf("FF9:alpha" to 1990 + 900_000)), t0 + min)
        assertTrue(big.cards.acq.size <= Cards.FOLD_AT)
        assertEquals(900_000L, Cards.reconciled(st.cards, big.cards))
        assertTrue(Cards.invariant(big))
    }

    @Test fun reconcileCount_survivesFoldingOfOlderReconcileRecords() {
        // Review A: older import records folded away in the same write must not hide the new ones.
        var st = Cards.activate(Ledger.ensure(RpgState(heroClass = "MONK"), t0, "update"), t0)
        st = st.copy(stickers = mapOf("FF9:alpha" to 1990), cards = st.cards.copy(acq = List(1990) { CardAcq("reconcile:0#${it + 1}", "FF9:alpha", t0, "import") }, rec = 1990))
        assertTrue(Cards.invariant(st))
        val after = Cards.note(st.copy(stickers = mapOf("FF9:alpha" to 2050)), t0 + min)
        assertTrue("older imports folded", after.cards.folded.any { it.src == "import" })
        assertEquals(60L, Cards.reconciled(st.cards, after.cards))
        assertTrue(Cards.invariant(after))
    }

    @Test fun oddCountsInAnOlderSave_neverRefused_neverRolledOut() {
        // Review A-F1: a save that hasn't rolled out keeps backing up and restoring even with an odd count.
        val odd = hero(mapOf("FF9:minus" to -1))
        assertNull(Cards.problem(odd))
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), odd, PortableSettings(), true, "test", t0))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
        assertEquals(odd, Cards.activate(odd, t0))
        assertFalse(Cards.active(Cards.note(Cards.activate(odd, t0), t0 + min).cards))
        // A rolled-out book with such a count is refused.
        val rolled = Cards.activate(hero(), t0)
        assertNotNull(Cards.problem(rolled.copy(stickers = rolled.stickers + ("FF9:minus" to -1))))
    }

    @Test fun heroBook_consistentImmediately_afterLoadCleanupReplaceAndRestart() = kotlinx.coroutines.runBlocking {
        // ChatGPT F02: no extra update needed; also after a restart, and the backup of that hero passes.
        val dir = kotlin.io.path.createTempDirectory("p511now").toFile()
        val now = t0 + min
        val rolled = Cards.activate(hero(mapOf("FF9:gone" to 2)), t0)
        HeroBook(dir, clock = { now }).replaceExact(rolled, "restore", imported = false)
        fun backupOk(st: RpgState) = BackupCheck.inspect(BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", now)), true) is Inspection.Ok
        val b = book(dir, { now }, known(rolled) - "FF9:gone")
        assertNull(b.state.value.stickers["FF9:gone"])
        assertTrue("album trade booked in the load write", Cards.invariant(b.state.value) && b.state.value.cards.used.any { it.why == "album" })
        assertTrue(backupOk(b.state.value))
        val restarted = book(dir, { now }, known(rolled) - "FF9:gone").state.value
        assertEquals(b.state.value, restarted)
        // The online copy replaces the hero: consistent before anything else is written, and after a restart.
        val online = Ledger.forCloud(restarted).let { it.copy(stickers = it.stickers + ("FFX:new" to 3) - "SO3:gamma") }
        assertTrue(b.replaceFromCloud(online))
        assertTrue(Cards.invariant(b.state.value))
        assertTrue(backupOk(b.state.value))
        val again = book(dir, { now }, known(rolled) + ("FFX:new" to stk("FFX:new"))).state.value
        assertTrue(Cards.invariant(again) && backupOk(again))
        // A damaged (hand-edited) file is reconciled in the load write, so its backups pass too.
        HeroBook(dir, clock = { now }).replaceExact(again.copy(stickers = again.stickers + ("FFX:beta" to 40)), "restore", imported = false)
        val healed = book(dir, { now }, known(again)).state.value
        assertTrue(Cards.invariant(healed) && backupOk(healed))
    }

    // ------------------------------------------------------------------ backup, online row, merge (AC 2)

    @Test fun backup_roundTripsFormat24_olderAppRefuses_andDamageIsRefused() {
        val st = Cards.activate(hero(), t0).let { it.copy(cards = it.cards.copy(fav = listOf("FF9:alpha"), seen = listOf("FFX:beta"), spoil = mapOf("FF9" to "hide"))) }
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse("a format-23 app refuses it", BackupCheck.inspect(text, true, current = 23) is Inspection.Ok)
        // An empty book is not written (older heroes stay byte-identical).
        val plain = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(heroClass = "MONK"), PortableSettings(), true, "test", t0))
        assertFalse(((BackupCheck.inspect(plain, true) as Inspection.Ok).data.rpg as JsonObject).containsKey("cards"))
        // Damaged books are refused (strict).
        fun refused(s: RpgState, version: Int = 24): Boolean {
            val d = BackupFormat.make(emptyList(), emptyList(), s, PortableSettings(), true, "test", t0).let { if (version == 24) it else BackupFormat.seal(it.copy(version = version, checksum = null)) }
            return BackupCheck.inspect(BackupFormat.encode(d), true) is Inspection.Problem
        }
        assertTrue(refused(st.copy(cards = st.cards.copy(legacy = mapOf("FF9:alpha" to -1)))))
        assertTrue(refused(st.copy(cards = st.cards.copy(version = 2))))
        assertTrue(refused(st.copy(cards = st.cards.copy(from = 0))))
        assertTrue(refused(st.copy(cards = st.cards.copy(fav = List(10) { "FF9:x$it" }))))
        // P5-14 (D229): crafting counters are valid now on a rolled-out book; a damaged one is still refused.
        assertTrue(refused(st.copy(cards = st.cards.copy(crafts = -1))))
        assertTrue(refused(st.copy(cards = st.cards.copy(pity = mapOf("RARE" to 99)))))
        assertTrue(refused(st.copy(cards = st.cards.copy(cat = mapOf("FF9:crd_x" to CardCat("q25", "COMMON", 1, "x"))))))
        // ChatGPT F01: counts that the records don't explain, oversized lists and absurd counts are refused whole.
        assertTrue(refused(st.copy(stickers = st.stickers + ("FFX:beta" to 9))))
        assertTrue(refused(st.copy(cards = st.cards.copy(acq = List(Cards.FOLD_AT + 1) { CardAcq("x$it", "FF9:alpha", t0, "import") }))))
        assertTrue(refused(st.copy(stickers = st.stickers + ("FF9:alpha" to Cards.MAX_COUNT + 1))))
        assertTrue(refused(st.copy(cards = st.cards.copy(used = listOf(CardUse("x", "FF9:alpha", t0, 1, "mystery"))))))
        val e = Cards.entId("q50", 4, 1, 50)
        val ent = CardEnt(e, "q50", 4, 1, 50, Cards.cardOf(e), "RARE", Cards.MS_FROM) // ChatGPT D338 F03: granted after the start
        assertTrue("ents while switched off", refused(st.copy(cards = st.cards.copy(ents = mapOf(e to ent)))))
        assertTrue("wrong card for its id", refused(st.copy(cards = st.cards.copy(msFrom = t0, ents = mapOf(e to ent.copy(card = Cards.cardOf("x")))))))
        val withCat = st.cards.copy(msFrom = Cards.MS_FROM, ents = mapOf(e to ent), cat = mapOf(ent.card to CardCat("q50", "RARE", 4, "Made-up")))
        // ChatGPT F03: an app with milestone grants off refuses any milestone state (an imported msFrom too).
        assertNotNull(Cards.problem(withCat, approved = false))
        assertNotNull(Cards.problem(st.cards.copy(msFrom = Cards.MS_FROM), approved = false))
        // D338: on, only the owner's fixed start is supported, and the rarity is the Rule A rarity of its kind.
        assertTrue("a hand-made start", refused(st.copy(cards = st.cards.copy(msFrom = t0))))
        assertNotNull(Cards.problem(withCat.copy(msFrom = Cards.MS_FROM + 1)))
        val epic = ent.copy(rarity = "EPIC")
        assertNotNull("an upgraded rarity", Cards.problem(withCat.copy(ents = mapOf(e to epic), cat = mapOf(ent.card to CardCat("q50", "EPIC", 4, "Made-up")))))
        // A consistent entitlement passes; an inconsistent one doesn't.
        assertNull(Cards.problem(withCat))
        assertNull(Cards.problem(withCat, approved = true))
        assertNotNull(Cards.problem(withCat.copy(cat = emptyMap()), approved = true))
        assertNotNull(Cards.problem(withCat.copy(cat = mapOf(ent.card to CardCat("q75", "RARE", 4, "Made-up"))), approved = true))
        assertTrue("cards in a format-23 file", refused(st, version = 23))
        assertFalse("an older file without cards", refused(st.copy(cards = CardBook()), version = 23))
    }

    @Test fun onlineRow_carriesOnlyTheShownParts_replaceKeepsThePhonesBook() {
        val local = Cards.activate(hero(), t0).let { it.copy(cards = it.cards.copy(fav = listOf("FF9:alpha"), seen = listOf("FFX:beta"))) }
        val cloud = Ledger.forCloud(local).cards
        assertTrue(cloud.acq.isEmpty() && cloud.legacy.isEmpty() && cloud.ents.isEmpty() && cloud.used.isEmpty() && cloud.from == 0L)
        assertEquals(local.cards.fav, cloud.fav)
        assertEquals(local.cards.cat, cloud.cat)
        assertNull(Cards.problem(cloud))
        // The online copy (with one more catalog line and other counts) over the rolled-out phone: the phone's book stays.
        val extra = Cards.cardOf("b") to CardCat("q50", "RARE", 2, "Other")
        val remote = Ledger.forCloud(local).let { it.copy(stickers = it.stickers + ("FFX:beta" to 5), cards = it.cards.copy(cat = it.cards.cat + extra)) }
        // P7-04a (D532): through the contract's replace, the only way an online hero arrives.
        val merged = TestReplace.pure(local, remote)
        assertEquals(local.cards.acq, merged.cards.acq)
        assertEquals(local.cards.legacy, merged.cards.legacy)
        // D336 + D338 review F2: a catalog line only the online copy has is taken (display only, Rule A rarity).
        assertTrue(extra.first in merged.cards.cat)
        assertFalse("a wrong rarity is not taken", Cards.cardOf("c") in Cards.forReplace(local.cards, remote.cards.copy(cat = mapOf(Cards.cardOf("c") to CardCat("q50", "EPIC", 2, "Other")))).cat)
        // The count difference is booked on the next write (nothing paid), so the invariant holds again.
        val after = Cards.note(Ledger.guard(local, merged, t0 + min), t0 + min)
        assertTrue(Cards.invariant(after))
        // A phone not rolled out yet takes the shown parts only (valid), and rolls out later itself.
        val fresh = Cards.forReplace(CardBook(), cloud)
        assertFalse(Cards.active(fresh))
        assertEquals(cloud, fresh)
        assertEquals(CardBook(), Cards.forReplace(CardBook(), cloud.copy(fav = List(12) { "x$it" })))
    }

    // ------------------------------------------------------------------ milestone cards (D227; on since D338)

    private val tm = Cards.MS_FROM
    private fun item(id: Long, title: String = "Made-up $id") = Item(id = id, title = title, type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 10, totalChapters = 100)
    private fun boss(i: Item, pct: Int, dead: Boolean = false, run: Int = 1) = Boss(i, 1000, 1000 - pct * 10, pct / 100f, 2, pct / 10, dead, run)

    @Test fun milestones_offWhileMsFromIsZero() {
        val st = Cards.activate(hero(), t0)
        val i = item(5)
        assertEquals(st, Cards.milestones(st, listOf(boss(i, 90, dead = true)), listOf(i), t0 + min, approved = true))
        // ChatGPT F03: with the switch off, a stamped msFrom never grants. D338: the switch is on, from the fixed start.
        val stamped = Cards.activateMilestones(st, listOf(boss(i, 10)), listOf(i), tm)
        assertTrue(Cards.MILESTONES_APPROVED)
        assertEquals(Cards.MS_FROM, stamped.cards.msFrom)
        assertEquals(stamped, Cards.milestones(stamped, listOf(boss(i, 90, dead = true)), listOf(i), tm + min, approved = false))
        // Before the fixed start (a clock set back) nothing is granted either.
        assertEquals(stamped, Cards.milestones(stamped, listOf(boss(i, 90, dead = true)), listOf(i), tm - min))
    }

    @Test fun milestones_afterActivation_onlyCrossingsAfterTheBaseline_overlapping_once() {
        val i = item(5)
        var st = Cards.activate(hero(), tm)
        st = Cards.activateMilestones(st, listOf(boss(i, 30)), listOf(i), tm)
        assertEquals(30, st.cards.msBase["5"])
        // 30 % -> finished in one log: 50, 75 and the finish = three entitlements (25 % was before the baseline).
        st = Cards.milestones(st, listOf(boss(i, 100, dead = true)), listOf(i), tm + min, "2026-11-30", approved = true)
        st = Cards.note(st, tm + min)
        val ids = st.cards.ents.keys
        assertEquals(setOf(Cards.entId("q50", 5, 1, 50), Cards.entId("q75", 5, 1, 75), Cards.entId("finish", 5, 1, 1)), ids)
        assertTrue(st.claimed.containsAll(ids))
        assertEquals(3, ids.count { st.stickers[Cards.cardOf(it)] == 1 })
        assertEquals(3, st.ledger.entries.count { it.cls == Ledger.MILESTONE_CARD })
        assertEquals("Made-up 5", st.cards.cat[Cards.cardOf(Cards.entId("finish", 5, 1, 1))]?.name)
        assertTrue(st.cards.acq.takeLast(3).all { it.src == "milestone" })
        assertTrue(Cards.invariant(st) && st.ledger.issues.isEmpty())
        // A retry / second round pays nothing again.
        val again = Cards.milestones(st, listOf(boss(i, 100, dead = true)), listOf(i), tm + 2 * min, approved = true)
        assertEquals(st, again)
        assertNull(Cards.problem(st, approved = true))
    }

    @Test fun milestones_titleSeenFirstAfterActivation_paysNothingForThePast() {
        val i = item(6)
        var st = Cards.activateMilestones(Cards.activate(hero(), tm), emptyList(), emptyList(), tm)
        st = Cards.milestones(st, listOf(boss(i, 60)), listOf(i), tm + min, approved = true)
        assertTrue(st.cards.ents.isEmpty())
        assertEquals(60, st.cards.msBase["6"])
        st = Cards.milestones(st, listOf(boss(i, 76)), listOf(i), tm + 2 * min, approved = true)
        assertEquals(setOf(Cards.entId("q75", 6, 1, 75)), st.cards.ents.keys)
    }

    @Test fun milestones_undoInsideTheWindowRevokes_redoSameCard_afterTheWindowKept() {
        val i = item(7)
        var st = Cards.activateMilestones(Cards.activate(hero(), tm), listOf(boss(i, 20)), listOf(i), tm)
        st = Cards.note(Cards.milestones(st, listOf(boss(i, 26)), listOf(i), tm + min, approved = true), tm + min)
        val id = Cards.entId("q25", 7, 1, 25)
        val card = Cards.cardOf(id)
        assertEquals(1, st.stickers[card])
        // Undo: back under 25 % within the window.
        st = Cards.note(Cards.milestones(st, listOf(boss(i, 24)), listOf(i), tm + 2 * min, approved = true), tm + 2 * min)
        assertNull(st.stickers[card])
        assertFalse(id in st.claimed)
        assertTrue(st.cards.ents[id]!!.revoked)
        assertTrue(Cards.invariant(st) && st.ledger.issues.isEmpty())
        // Redo: the same id, card and rarity, paid once.
        st = Cards.note(Cards.milestones(st, listOf(boss(i, 25)), listOf(i), tm + 3 * min, approved = true), tm + 3 * min)
        assertEquals(1, st.stickers[card])
        assertEquals(card, st.cards.ents[id]!!.card)
        assertFalse(st.cards.ents[id]!!.revoked)
        // After the Undo window it stays, whatever the progress does.
        val later = tm + 3 * min + Surprises.UNDO_WINDOW_MS
        st = Cards.milestones(st, listOf(boss(i, 5)), listOf(i), later, approved = true)
        assertEquals(1, st.stickers[card])
        assertTrue(Cards.invariant(Cards.note(st, later)))
    }

    @Test fun milestones_seasonEnds() {
        val s = Item(id = 8, title = "Made-up Series", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 2, episode = 1, seasonEpisodes = "10,10,10")
        var st = Cards.activateMilestones(Cards.activate(hero(), tm), emptyList(), listOf(s), tm)
        assertEquals(2, st.cards.msBase["s:8"])
        st = Cards.milestones(st, emptyList(), listOf(s.copy(season = 3)), tm + min, approved = true)
        assertEquals(setOf(Cards.entId("season", 8, 1, 2)), st.cards.ents.keys)
    }

    /** D520 review F1: a season of 0 or less (or a huge one) never writes a baseline the backup check refuses. */
    @Test fun milestones_seasonBaseAlwaysValid_d520() {
        for (season in listOf(0, -1, -7, Int.MIN_VALUE, 200_000, Int.MAX_VALUE)) {
            val s = Item(id = 8, title = "Made-up Series", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = season, episode = 1, seasonEpisodes = "10,10,10")
            // Seen at activation and seen for the first time in a later round: both baselines stay valid.
            var st = Cards.activateMilestones(Cards.activate(hero(), tm), emptyList(), listOf(s), tm)
            assertEquals(season.coerceIn(1, 100_000), st.cards.msBase["s:8"])
            assertNull("season $season at activation", Cards.problem(st))
            st = Cards.note(Cards.milestones(st, emptyList(), listOf(s.copy(id = 9)), tm + min, approved = true), tm + min)
            assertEquals(season.coerceIn(1, 100_000), st.cards.msBase["s:9"])
            assertNull("season $season in a round", Cards.problem(st))
            // Fixing the season to 1 or 2 afterwards pays only seasons that really ended after the baseline.
            st = Cards.note(Cards.milestones(st, emptyList(), listOf(s.copy(season = 2)), tm + 2 * min, approved = true), tm + 2 * min)
            assertEquals(if (season <= 1) setOf(Cards.entId("season", 8, 1, 1)) else emptySet<String>(), st.cards.ents.keys)
            assertNull(Cards.problem(st))
        }
        // Normal seasons keep their own baseline.
        assertEquals(3, Cards.seasonBase(Item(id = 1, title = "x", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 3)))
    }

    @Test fun newCardsNeverJoinTheDropPools() {
        // Review F3: the pools are the catalog's (Stickers.ofRarity); a crd_ card is never in them, whatever is owned.
        for (r in Rarity.entries) assertTrue(Stickers.ofRarity(r).none { it.id.startsWith("crd_") })
    }

    @Test fun luckIsClamped_soABackupIsNeverRefusedForIt() {
        // Review F1: a Lucky Star rank above today's max (an old online row) never makes a record the backup check refuses.
        var st = Cards.activate(hero(), tm).copy(perks = mapOf(Perk.LUCKY.name to 7))
        st = RewardRound.pay(st, listOf(RpgEvent("chest:5", "chest", 0, 0, "daily", "c")), tm + min, false) { _, _ -> stk("FF9:alpha") }.state
        assertEquals(Perk.LUCKY.max, st.cards.acq.last().luck)
        assertNull(Cards.problem(st, approved = true))
    }

    @Test fun milestones_aTitleLeavingTheRoundInsideTheWindowKeepsItsCard() {
        val i = item(9)
        var st = Cards.activateMilestones(Cards.activate(hero(), tm), listOf(boss(i, 20)), listOf(i), tm)
        st = Cards.milestones(st, listOf(boss(i, 30)), listOf(i), tm + min, approved = true)
        val card = Cards.cardOf(Cards.entId("q25", 9, 1, 25))
        assertEquals(1, st.stickers[card])
        st = Cards.milestones(st, emptyList(), emptyList(), tm + 2 * min, approved = true) // switched off / archived: not judged
        assertEquals(1, st.stickers[card])
    }

    // ------------------------------------------------------------------ D338: switched on (owner card Rule A)

    @Test fun d338_round_startsOnlyWithTheCopy_atTheFixedTime_payingNothingForThePast() {
        val i = item(5)
        val st = Cards.activate(hero(), t0)
        val bosses = listOf(boss(i, 40))
        assertEquals("no checked copy: nothing starts", st, Cards.round(st, bosses, listOf(i), tm, null, calm = false, startOk = false))
        val on = Cards.round(st, bosses, listOf(i), tm, null, calm = false, startOk = true)
        assertEquals(Cards.MS_FROM, on.cards.msFrom)
        assertEquals(listOf(40), on.cards.msBase.values.toList())
        assertTrue("no retroactive flood", on.cards.ents.isEmpty())
        assertEquals(st.vault, on.vault)
        assertEquals(st.stickers, on.stickers)
        assertNull(Cards.problem(on))
        assertFalse(Cards.needsStart(on))
        // A book that isn't rolled out yet never starts milestones.
        assertEquals(hero(), Cards.round(hero(), bosses, listOf(i), tm, null, calm = false, startOk = true))
    }

    @Test fun d338_grantsRuleARarities_withAVaultLine_calmWaits_undoRevokesTheLine_redoBringsItBack() {
        val i = item(5)
        var st = Cards.round(Cards.activate(hero(), t0), listOf(boss(i, 20)), listOf(i), tm, null, calm = false, startOk = true)
        st = Cards.round(st, listOf(boss(i, 30)), listOf(i), tm + min, "2026-12-16", calm = true, startOk = true)
        val e = Cards.entId("q25", 5, 1, 25)
        assertEquals("COMMON", st.cards.ents[e]!!.rarity)
        val line = st.vault.entries.single { it.reward == e }
        assertEquals("waits in the car / at night", Vault.WAITING, line.state)
        assertTrue(line.big)
        assertEquals(Cards.CARD_MOMENT, line.cls)
        assertEquals("COMMON", line.rarity)
        assertEquals("Milestone card", Vault.kindName(line.cls))
        // Undo inside the window (progress back below 25 %): the card goes back and its line turns revoked.
        st = Cards.round(st, listOf(boss(i, 20)), listOf(i), tm + 2 * min, null, calm = false, startOk = true)
        assertNull(st.stickers[Cards.cardOf(e)])
        assertEquals(Vault.REVOKED, st.vault.entries.single { it.reward == e }.state)
        // Redo: the same card and the same line, ready to play now.
        st = Cards.round(st, listOf(boss(i, 30)), listOf(i), tm + 3 * min, null, calm = false, startOk = true)
        assertEquals(1, st.stickers[Cards.cardOf(e)])
        assertEquals(Vault.READY, st.vault.entries.single { it.reward == e }.state)
        // Halfway Rare, 75 % Very rare, the true finish Epic (Rule A); never Legendary or Deity.
        st = Cards.round(st, listOf(boss(i, 100, dead = true)), listOf(i), tm + 4 * min, null, calm = false, startOk = true)
        assertEquals(mapOf("q25" to "COMMON", "q50" to "RARE", "q75" to "VERY_RARE", "finish" to "EPIC"), st.cards.ents.values.associate { it.kind to it.rarity })
        assertEquals(4, st.vault.entries.count { it.cls == Cards.CARD_MOMENT && it.state != Vault.REVOKED })
        // More rounds grant nothing again.
        assertEquals(st, Cards.round(st, listOf(boss(i, 100, dead = true)), listOf(i), tm + 5 * min, null, calm = false, startOk = true))
        // The whole hero stays consistent and backs up.
        val noted = Cards.note(st, tm + 5 * min)
        assertTrue(Cards.invariant(noted))
        assertNull(Cards.problem(noted))
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), noted, PortableSettings(), true, "test", tm + 5 * min))
        val back = BackupFormat.decodeHero((BackupCheck.inspect(text, true) as Inspection.Ok).data.rpg!!)
        assertEquals(noted.cards, back.cards)
    }

    @Test fun d338_anOlderBookRestored_restartsAtTheSameFixedTime_fromTodaysProgress() {
        val i = item(5)
        // A file from before the start (rolled out, msFrom 0) restored when the title is already at 60 %.
        val older = Cards.activate(hero(), t0)
        val on = Cards.round(older, listOf(boss(i, 60)), listOf(i), tm + 3 * Surprises.UNDO_WINDOW_MS, null, calm = false, startOk = true)
        assertEquals("never moved or switched off by a restore", Cards.MS_FROM, on.cards.msFrom)
        assertTrue(on.cards.ents.isEmpty())
        val next = Cards.round(on, listOf(boss(i, 70)), listOf(i), tm + 4 * Surprises.UNDO_WINDOW_MS, null, calm = false, startOk = true)
        assertTrue("70 % crosses nothing above a 60 % baseline", next.cards.ents.isEmpty())
    }

    private fun granted(): Pair<RpgState, RpgState> {
        val i = item(5)
        val before = Cards.round(Cards.activate(hero(), t0), listOf(boss(i, 20)), listOf(i), tm, null, calm = false, startOk = true)
        val after = Cards.note(Cards.round(before, listOf(boss(i, 30)), listOf(i), tm + min, null, calm = false, startOk = true), tm + min)
        return before to after
    }

    @Test fun d338_staleOnlineCopy_replace_entitlementsFollowTheClaims_backupsKeepWorking() = kotlinx.coroutines.runBlocking {
        // Review F1: a grant the online row never got; the hero is replaced from that older row (recovery / another phone).
        val (older, local) = granted()
        val e = Cards.entId("q25", 5, 1, 25)
        val dir = kotlin.io.path.createTempDirectory("p511stale").toFile()
        var now = tm + 2 * min
        HeroBook(dir, clock = { now }).replaceExact(local, "restore", imported = false)
        val b = book(dir, { now }, known(local))
        assertTrue(b.replaceFromCloud(Ledger.forCloud(older)))
        val st = b.state.value
        assertTrue(st.cards.ents[e]!!.revoked)
        assertNull(st.stickers[Cards.cardOf(e)])
        assertNull(Cards.problem(st))
        assertEquals(Vault.REVOKED, st.vault.entries.single { it.reward == e }.state)
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", now))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
        // After the Undo window, with the online progress below 25 %: still consistent (nothing left out of step).
        now = tm + 3 * Surprises.UNDO_WINDOW_MS
        val i = item(5)
        val later = b.update { x -> Cards.round(x, listOf(boss(i, 20)), listOf(i), now, null, calm = false, startOk = true) }.state
        assertNull(Cards.problem(later))
        // Progress past 25 % again: the same card comes back once (the claim was never in this hero).
        val again = b.update { x -> Cards.round(x, listOf(boss(i, 30)), listOf(i), now + min, null, calm = false, startOk = true) }.state
        assertEquals(1, again.stickers[Cards.cardOf(e)])
        assertNull(Cards.problem(again))
    }

    /**
     * One ordinary sync pull on the writer phone, through the REAL sync engine and database functions (P7-04a ChatGPT
     * closeout F06; a throwaway database, skipped only where none is set up, never in CI): the phone's hero is [local],
     * the online hero row is [online] (stale), and the engine must leave the phone's hero exactly as it was (P7-04a,
     * D532: the writer never takes or merges the online row). Then HeroBook.update's steps (Ledger.guard, the card
     * records) run on what the engine left, as on the phone.
     */
    private fun pull(local: RpgState, online: RpgState, now: Long): RpgState {
        val engineJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val mine = engineJson.encodeToJsonElement(RpgState.serializer(), local) as JsonObject
        val after = com.hobbies.tracker.cloud.WriterSync.pull(mine, engineJson.encodeToJsonElement(RpgState.serializer(), online) as JsonObject)
        assertEquals("the writer phone's hero is untouched by the stale online row", mine, after)
        val back = engineJson.decodeFromJsonElement(RpgState.serializer(), after)
        return Cards.note(Ledger.guard(local, back, now), now)
    }

    private fun exact(st: RpgState, card: String, held: Boolean, e: String) {
        assertEquals(if (held) 1 else null, st.stickers[card])
        assertEquals(held, e in st.claimed)
        assertEquals(!held, st.cards.ents[e]!!.revoked)
        assertTrue(Cards.invariant(st))
        assertNull(Cards.problem(st))
        val a = Ledger.audit(st)
        assertTrue("ledger ${a.diff} ${a.overPaid} ${a.unclaimed}", a.ok && a.overPaid.isEmpty() && a.unclaimed.isEmpty())
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", tm))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
    }

    @Test fun d338_closeoutF01_localUndo_beatsAStaleOnlineGrant_alsoAfterTheWindowAndRepeatedPulls() {
        val (_, granted) = granted()
        val e = Cards.entId("q25", 5, 1, 25); val card = Cards.cardOf(e)
        val i = item(5)
        // Undo on the phone (inside the window), not uploaded yet; the online row still has the card and its claim.
        val undone = Cards.note(Cards.round(granted, listOf(boss(i, 20)), listOf(i), tm + 2 * min, null, calm = false, startOk = true), tm + 2 * min)
        exact(undone, card, held = false, e)
        val online = Ledger.forCloud(granted)
        var st = pull(undone, online, tm + 3 * min)
        exact(st, card, held = false, e)
        assertEquals(Vault.REVOKED, st.vault.entries.single { it.reward == e }.state)
        // Repeated pulls of the same stale row, also after the Undo window: the phone's decision stays.
        st = pull(st, online, tm + 4 * min)
        val late = tm + 3 * Surprises.UNDO_WINDOW_MS
        st = Cards.note(Cards.round(st, listOf(boss(i, 20)), listOf(i), late, null, calm = false, startOk = true), late)
        st = pull(st, online, late + min)
        st = pull(st, online, late + 2 * min)
        exact(st, card, held = false, e)
        assertEquals(1, st.vault.entries.count { it.reward == e })
    }

    @Test fun d338_closeoutF01_localGrant_keptAgainstAnOlderOnlineRowWithoutIt() {
        val (older, granted) = granted()
        val e = Cards.entId("q25", 5, 1, 25); val card = Cards.cardOf(e)
        val st = pull(pull(granted, Ledger.forCloud(older), tm + 2 * min), Ledger.forCloud(older), tm + 3 * min)
        exact(st, card, held = true, e)
        assertEquals(granted.vault.entries.single { it.reward == e }, st.vault.entries.single { it.reward == e })
    }

    @Test fun d338_closeoutF01_legitimateRedo_afterSync_sameCardSameLine() {
        val (_, granted) = granted()
        val e = Cards.entId("q25", 5, 1, 25); val card = Cards.cardOf(e)
        val i = item(5)
        val undone = Cards.note(Cards.round(granted, listOf(boss(i, 20)), listOf(i), tm + 2 * min, null, calm = false, startOk = true), tm + 2 * min)
        val synced = pull(undone, Ledger.forCloud(granted), tm + 3 * min)
        val redo = Cards.note(Cards.round(synced, listOf(boss(i, 30)), listOf(i), tm + 4 * min, null, calm = false, startOk = true), tm + 4 * min)
        exact(redo, card, held = true, e)
        assertEquals(Vault.READY, redo.vault.entries.single { it.reward == e }.state)
        assertEquals(1, redo.vault.entries.count { it.reward == e })
        // A pull of the online row after the redo changes nothing.
        exact(pull(redo, Ledger.forCloud(granted), tm + 5 * min), card, held = true, e)
    }

    @Test fun d338_closeoutF02_explicitCloudReplacement_onlineWins_vaultLineReturnsWithoutReplay() = kotlinx.coroutines.runBlocking {
        val (older, granted) = granted()
        val e = Cards.entId("q25", 5, 1, 25); val card = Cards.cardOf(e)
        val i = item(5)
        val undone = Cards.note(Cards.round(granted, listOf(boss(i, 20)), listOf(i), tm + 2 * min, null, calm = false, startOk = true), tm + 2 * min)
        // D45: the online hero replaces this one (after the checked copy): its card and claim come back, the same line
        // returns as already seen (no second celebration).
        val dir = kotlin.io.path.createTempDirectory("p511repl").toFile()
        HeroBook(dir, clock = { tm + 3 * min }).replaceExact(undone, "restore", imported = false)
        val b = book(dir, { tm + 3 * min }, known(granted))
        assertTrue(b.replaceFromCloud(Ledger.forCloud(granted)))
        val st = b.state.value
        exact(st, card, held = true, e)
        assertEquals(1, st.vault.entries.count { it.reward == e })
        assertEquals(Vault.REVEALED, st.vault.entries.single { it.reward == e }.state)
        assertTrue(Vault.peekBig(st.vault).none { it.reward == e })
        // And the other way: an older online hero without the card takes it (and its line) away.
        val dir2 = kotlin.io.path.createTempDirectory("p511repl2").toFile()
        HeroBook(dir2, clock = { tm + 3 * min }).replaceExact(granted, "restore", imported = false)
        val b2 = book(dir2, { tm + 3 * min }, known(granted))
        assertTrue(b2.replaceFromCloud(Ledger.forCloud(older)))
        assertTrue(b2.state.value.cards.ents[e]!!.revoked)
        assertNull(b2.state.value.stickers[card])
        assertEquals(Vault.REVOKED, b2.state.value.vault.entries.single { it.reward == e }.state)
        assertNull(Cards.problem(b2.state.value))
    }

    @Test fun d338_closeoutF02_reactivatedLine_survivesAFullQueueOfUnseenCelebrations() {
        // Review L3: with the unseen-celebration queue full, the card's line comes back as seen and nothing is dropped.
        val (_, granted) = granted()
        val e = Cards.entId("q25", 5, 1, 25)
        val queue = (1..Vault.MAX_UNSEEN_BIG).fold(Vault.revoke(granted.vault, setOf(e))) { v, n ->
            Vault.big(v, "vault:other$n", null, BigMoment("level", "Level $n", "", null, tm + n), calm = false, now = tm + n) }
        val revoked = granted.copy(cards = granted.cards.copy(ents = granted.cards.ents.mapValues { it.value.copy(revoked = true) }), vault = queue)
        val back = Cards.alignEnts(revoked)
        assertFalse(back.cards.ents[e]!!.revoked)
        assertEquals(Vault.REVEALED, back.vault.entries.single { it.reward == e }.state)
        assertEquals(queue.folded, back.vault.folded)
        assertEquals(Vault.MAX_UNSEEN_BIG, back.vault.entries.count { it.id.startsWith("vault:other") && it.state == Vault.READY })
    }

    @Test fun d338_closeoutF03_impossibleMilestones_withConsistentIdsClaimsCatalogAndCounts_areRefused() {
        val (_, granted) = granted()
        val e = Cards.entId("q25", 5, 1, 25)
        val json = Json { encodeDefaults = false }
        val base = json.encodeToString(RpgState.serializer(), granted)
        fun forged(kind: String, ord: Int, at: Long? = null): RpgState {
            val e2 = Cards.entId(kind, 5, 1, ord)
            var t = base.replace(e, e2).replace(Cards.cardOf(e), Cards.cardOf(e2)).replace("\"kind\":\"q25\"", "\"kind\":\"$kind\"").replace("\"ord\":25", "\"ord\":$ord")
                // Review L2: the rarity is Rule A's for the forged kind too, so only the impossible moment is wrong.
                .replace("\"rarity\":\"COMMON\"", "\"rarity\":\"${Cards.rarityOf(kind).name}\"")
            val st = json.decodeFromString(RpgState.serializer(), t)
            return if (at == null) st else st.copy(cards = st.cards.copy(ents = st.cards.ents.mapValues { it.value.copy(at = at) }))
        }
        fun refused(st: RpgState) = BackupCheck.inspect(BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", tm)), true) !is Inspection.Ok
        assertFalse("the real one passes", refused(granted))
        assertNull(Cards.problem(forged("q25", 25)))
        assertTrue("25 % card at 30", refused(forged("q25", 30)))
        assertTrue("finish 2", refused(forged("finish", 2)))
        assertTrue("season 0", refused(forged("season", 0)))
        assertTrue("an unsupported kind", refused(forged("vol", 1)))
        assertTrue("granted before the start", refused(forged("q25", 25, at = Cards.MS_FROM - 1)))
        assertEquals("a milestone card for a moment that can't exist", Cards.problem(forged("finish", 2).cards))
        assertEquals("a milestone card for a moment that can't exist", Cards.problem(forged("season", 0).cards))
        assertEquals("a milestone card of an unsupported kind", Cards.problem(forged("vol", 1).cards))
        assertEquals("a milestone card from before milestone cards started", Cards.problem(forged("q25", 25, at = Cards.MS_FROM - 1).cards))
    }

    @Test fun d338_closeoutFreshPhoneRecovery_thenRoundAndBackup_noSecondGrant() = kotlinx.coroutines.runBlocking {
        val (_, granted) = granted()
        val e = Cards.entId("q25", 5, 1, 25); val card = Cards.cardOf(e)
        val i = item(5)
        val dir = kotlin.io.path.createTempDirectory("p511fresh").toFile()
        val b = book(dir, { tm + 2 * min }, known(granted))
        assertTrue(b.replaceFromCloud(Ledger.forCloud(granted)))
        // The first rounds on the new phone: rollout, start (fixed time), the title still past 25 %: nothing again.
        val st = b.update { x ->
            val rolled = Cards.activate(x, tm + 3 * min)
            Cards.round(rolled, listOf(boss(i, 40)), listOf(i), tm + 3 * min, null, calm = false, startOk = true)
        }.state
        val st2 = b.update { x -> Cards.round(x, listOf(boss(i, 45)), listOf(i), tm + 4 * min, null, calm = false, startOk = true) }.state
        assertEquals(Cards.MS_FROM, st2.cards.msFrom)
        assertEquals(1, st2.stickers[card])
        assertTrue(e in st2.claimed)
        assertTrue(st2.cards.ents.isEmpty())
        assertTrue(Cards.invariant(st2))
        assertNull(Cards.problem(st2))
        assertTrue(Ledger.audit(st2).ok)
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st2, PortableSettings(), true, "test", tm + 4 * min))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
        assertEquals(st.stickers, st2.stickers)
    }

    @Test fun d338_onlineRowWithMilestoneNames_restoresOnAFreshPhone() {
        // Review F2: the online row carries the cards' names (no entitlements); a fresh phone takes them and stays valid.
        val (_, granted) = granted()
        val cloud = Ledger.forCloud(granted)
        assertTrue(cloud.cards.cat.isNotEmpty())
        assertNull(Cards.problem(cloud.cards))
        val fresh = Cards.forReplace(CardBook(), cloud.cards)
        assertEquals(granted.cards.cat, fresh.cat)
        assertNull(Cards.problem(hero().copy(cards = fresh)))
        // A mismatched catalog line already there (a damaged online row) is replaced at the grant, never reused.
        val i = item(5)
        val e = Cards.entId("q25", 5, 1, 25)
        val bad = Cards.activate(hero(), t0).let { it.copy(cards = it.cards.copy(cat = mapOf(Cards.cardOf(e) to CardCat("q75", "VERY_RARE", 9, "Other")))) }
        var st = Cards.round(bad, listOf(boss(i, 20)), listOf(i), tm, null, calm = false, startOk = true)
        st = Cards.note(Cards.round(st, listOf(boss(i, 30)), listOf(i), tm + min, null, calm = false, startOk = true), tm + min)
        assertEquals("q25", st.cards.cat[Cards.cardOf(e)]!!.kind)
        assertNull(Cards.problem(st))
    }

    // ------------------------------------------------------------------ through the real HeroBook (review F3)

    private fun book(dir: java.io.File, clock: () -> Long, known: Map<String, Sticker>, reports: MutableList<String> = mutableListOf()) =
        HeroBook(dir, clock = clock, report = { w, _ -> reports += w }, migrate = { st, now -> StickerMigration.migrate(st, known = known, cleanSets = StickerSet.entries.toSet(), now = now) })

    private fun known(st: RpgState) = st.stickers.keys.filter { k -> StickerSet.entries.any { k.startsWith(it.name + ":") } }.associateWith { stk(it) }

    @Test fun heroBook_everyWriteBooksRecords_loadCleanupHealsOnTheNextWrite() = kotlinx.coroutines.runBlocking {
        val dir = kotlin.io.path.createTempDirectory("p511load").toFile()
        var now = t0
        val rolled = Cards.activate(hero(mapOf("FF9:gone" to 2)), t0)
        assertTrue(Cards.invariant(rolled))
        HeroBook(dir, clock = { now }).replaceExact(rolled, "restore", imported = false)
        // Load: the album clean-up trades the removed sticker (booked fix:stickers:v1) without card records yet.
        val b = book(dir, { now }, known(rolled) - "FF9:gone")
        assertNull(b.state.value.stickers["FF9:gone"])
        now += min
        val c = b.update { it }
        assertTrue(Cards.invariant(c.state))
        assertTrue(c.state.cards.used.any { it.why == "album" && it.card == "FF9:gone" && it.n == 2 })
        // A reward paid through update: its record lands in the same write.
        now += min
        val p = b.update { st -> RewardRound.pay(st, listOf(RpgEvent("chest:31", "chest", 0, 0, "daily", "c")), now, false) { _, _ -> stk("FFX:beta") }.state }
        assertEquals("chest:31", p.state.cards.acq.last().ref)
        assertTrue(Cards.invariant(p.state))
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), p.state, PortableSettings(), true, "test", now))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
    }

    @Test fun heroBook_replaceFromCloud_keepsTheBook_reconcilesInsideTheReplace_paysNothing() = kotlinx.coroutines.runBlocking {
        val dir = kotlin.io.path.createTempDirectory("p511cloud").toFile()
        var now = t0
        val local = Cards.activate(hero(), t0).let { it.copy(cards = it.cards.copy(fav = listOf("FF9:alpha"))) }
        HeroBook(dir, clock = { now }).replaceExact(local, "restore", imported = false)
        val reports = mutableListOf<String>()
        val b = book(dir, { now }, known(local) + ("FFX:new" to stk("FFX:new")), reports)
        val online = Ledger.forCloud(local).let { it.copy(stickers = it.stickers + ("FFX:new" to 1) - "SO3:gamma") }
        assertTrue(b.replaceFromCloud(online))
        // F02: reconciled inside the replace write itself: the old records stay, one import line for the new copy.
        val rep = b.state.value.cards
        assertEquals(local.cards.acq, rep.acq.take(local.cards.acq.size))
        assertEquals(listOf("FFX:new" to "import"), rep.acq.drop(local.cards.acq.size).map { it.card to it.src })
        assertTrue(rep.used.any { it.card == "SO3:gamma" && it.why == "reconcile" })
        assertEquals(listOf("FF9:alpha"), rep.fav)
        val replaced = b.state.value
        now += min
        val after = b.update { it }.state
        assertTrue(Cards.invariant(after))
        assertEquals("nothing left to reconcile on the next write", replaced.cards.acq, after.cards.acq)
        assertEquals(online.stickers, after.stickers)
        assertEquals(online.gold, after.gold)
        assertEquals(online.claimed, after.claimed)
        assertNull(Cards.problem(after))
        assertTrue("reconciling is reported, never silent", "card records" in reports)
        assertTrue("consistent right after the replace", Cards.invariant(b.state.value))
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), after, PortableSettings(), true, "test", now))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
    }

    @Test fun format23Backup_restoredExactly_thenRolloutPaysNothing() = kotlinx.coroutines.runBlocking {
        val pre = hero()
        val d = BackupFormat.make(emptyList(), emptyList(), pre, PortableSettings(), true, "test", t0)
        val old = BackupFormat.encode(BackupFormat.seal(d.copy(version = 23, checksum = null)))
        val ok = BackupCheck.inspect(old, true) as Inspection.Ok
        val restored = BackupFormat.decodeHero(ok.data.rpg!!)
        assertEquals(pre, restored)
        val dir = kotlin.io.path.createTempDirectory("p511restore").toFile()
        val b = book(dir, { t0 + min }, known(pre))
        b.replaceExact(restored, "restore", imported = true)
        val rolled = b.update { Cards.activate(it, t0 + min) }.state
        assertTrue(Cards.active(rolled.cards) && Cards.invariant(rolled))
        assertEquals(pre.stickers, rolled.stickers)
        assertEquals(pre.gold, rolled.gold)
        assertEquals(pre.claimed, rolled.claimed)
        assertEquals(pre.ledger.entries, rolled.ledger.entries)
    }

    @Test fun json_cardBookRoundTripsExactly() {
        val st = Cards.activate(hero(), t0)
        val j = Json { encodeDefaults = true }
        assertEquals(st.cards, j.decodeFromString(CardBook.serializer(), j.encodeToString(CardBook.serializer(), st.cards)))
        assertNotNull(st.cards.acq.firstOrNull())
    }
}

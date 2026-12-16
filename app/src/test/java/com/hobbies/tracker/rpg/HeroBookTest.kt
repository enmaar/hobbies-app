package com.hobbies.tracker.rpg

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * P4-07 closeout (external review of Hobbies Test 277): the hero file, its lock, the restore mark and the ledger copy
 * through [HeroBook], the same code [RpgStore] runs on the phone, with injected write failures and restarts.
 */
class HeroBookTest {
    private lateinit var dir: File
    private var now = 1_796_040_000_000L
    private val reports = mutableListOf<String>()
    private val oldOpen = HeroFile.open
    private val oldDelete = HeroFile.delete

    @Before fun setUp() { dir = kotlin.io.path.createTempDirectory("p407book").toFile() }
    @After fun tearDown() { HeroFile.open = oldOpen; HeroFile.delete = oldDelete; dir.deleteRecursively() }

    private fun book(migrate: ((RpgState, Long) -> StickerMigration.Result)? = null) =
        if (migrate == null) HeroBook(dir, clock = { now }, report = { w, _ -> reports += w })
        else HeroBook(dir, clock = { now }, report = { w, _ -> reports += w }, migrate = migrate)

    /** Every write to a file whose name contains [part] fails like a full disk. */
    private fun failWrites(part: String) {
        HeroFile.open = { f -> if (part in f.name) throw java.io.IOException("No space left on device") else oldOpen(f) }
    }
    private fun writesWork() { HeroFile.open = oldOpen }

    private fun hero(gold: Int = 500) = RpgState(heroClass = "MONK", name = "Test", startedAt = now - 86_400_000L, seed = 4242L, gold = gold, goldEarned = gold)

    /** A hero with a ledger and a few entries (gold paid by rewards). */
    private suspend fun withLedger(b: HeroBook): RpgState {
        b.replaceExact(hero(), "restore", imported = false)
        b.update { st -> RewardRound.pay(st, listOf(RpgEvent("drop:1:10", "drop", 40, 0, null, "loot", 1), RpgEvent("kill:1", "kill", 100, 2, null, "boss", 1)), now, false) { _, _ -> null }.state }
        return b.state.value
    }

    // ------------------------------------------------------------------ finding 2: writer handoff keeps the ledger

    @Test fun h01_beforeTheOnlineHeroReplacesThisOneItsFullLedgerIsKeptAndChecked() = runBlocking {
        val b = book()
        val mine = withLedger(b)
        assertTrue(mine.ledger.entries.size >= 2)
        // Nothing waited to be sent (the online fingerprint is the phone's own): the ledger is still kept.
        val online = Ledger.forCloud(mine).copy(name = "Online")
        assertEquals("the online row carries no ledger", RewardLedger(), online.ledger)
        assertTrue(b.replaceFromCloud(online))
        val kept = b.keptLedgers().single()
        val back = b.decode(kept.readText())
        assertEquals("the whole hero, ledger included", mine, back)
        assertEquals(mine.ledger, back.ledger)
        assertEquals("Online", b.state.value.name)
        assertEquals("the online hero is used as it is (no ledger)", 0, b.state.value.ledger.version)
        assertEquals("recovery", b.restoreMark()!!.why)
        // The phone's upload of it still has no ledger.
        assertEquals(RewardLedger(), Ledger.forCloud(b.state.value).ledger)
        // A second replacement (the next sync) has no ledger to keep: still one copy.
        assertTrue(b.replaceFromCloud(online.copy(gold = 9)))
        assertEquals(1, b.keptLedgers().size)
    }

    /** P5-03b: the online row never carries the vault; a recovery keeps this phone's vault exactly (also if a row had one). */
    @Test fun h01b_aRecoveryKeepsThePhonesVault() = runBlocking {
        val b = book()
        val mine = withLedger(b)
        val v = RewardVault(1, listOf(VaultEntry("vault:chest:1", "chest:1", "surprise", 1L, Vault.WAITING, Vault.PREVIEW, "Mystery chest!", "+5 gold")))
        b.update { it.copy(vault = v) }
        assertTrue(b.replaceFromCloud(Ledger.forCloud(b.state.value).copy(name = "Online")))
        assertEquals(v, b.state.value.vault)
        assertTrue(b.replaceFromCloud(Ledger.forCloud(b.state.value).copy(name = "Online2", vault = RewardVault(1, emptyList(), folded = 9))))
        assertEquals(v, b.state.value.vault)
    }

    @Test fun h02_whenTheLedgerCopyFailsNothingIsReplaced() = runBlocking {
        val b = book()
        val mine = withLedger(b)
        val bytes = b.file.readBytes()
        failWrites("hero-")
        assertFalse(b.replaceFromCloud(Ledger.forCloud(mine).copy(name = "Online")))
        assertEquals(mine, b.state.value)
        assertTrue("the hero file is byte for byte the same", bytes.contentEquals(b.file.readBytes()))
        assertNull("no mark", b.restoreMark())
        assertTrue(b.keptLedgers().isEmpty())
        assertTrue("hero ledger copy" in reports)
        // After a restart it is still the phone's own hero, ledger and all; with the disk working the handoff then works.
        writesWork()
        val again = book()
        assertEquals(mine, again.state.value)
        assertTrue(again.replaceFromCloud(Ledger.forCloud(mine).copy(name = "Online")))
        assertEquals(mine.ledger, again.decode(again.keptLedgers().single().readText()).ledger)
    }

    // ------------------------------------------------------------------ finding 3: legacy sticker clean-up

    private val known = mapOf("FF9:new_one" to Sticker("FF9:new_one", StickerSet.FF9, "New", Kind.CHARACTER, Rarity.RARE))
    private val clean: (RpgState, Long) -> StickerMigration.Result = { st, t -> StickerMigration.migrate(st, known, setOf(StickerSet.FF9), now = t) }

    @Test fun h03_stickerCleanUpCheckpointsTheOriginalBooksOnceAndOnlyShowsItAfterTheSave() = runBlocking {
        val legacy = hero(100).copy(stickers = mapOf("FF9:new_one" to 1, "FF9:old_monster" to 2))
        HeroFile.write(File(dir, "rpg_state.json"), book().encode(legacy))
        val bytes = File(dir, "rpg_state.json").readBytes()
        // The write of the cleaned hero fails: what is shown is exactly what is on disk.
        failWrites("rpg_state")
        val failed = book(clean)
        assertEquals(legacy, failed.state.value)
        assertTrue(bytes.contentEquals(failed.file.readBytes()))
        assertTrue("sticker clean-up save" in reports)
        // Restart with a working disk: cleaned, booked once, from a checkpoint of the original.
        writesWork()
        val ok = book(clean)
        val st = ok.state.value
        val cp = st.ledger.cp!!
        assertEquals("the checkpoint is the original hero", Ledger.balances(legacy), cp.bal)
        assertEquals(listOf("fix:stickers:v1"), st.ledger.entries.map { it.ref })
        assertEquals(mapOf("FF9:new_one" to 1), st.stickers)
        assertEquals(st.gold - legacy.gold, st.ledger.entries.single().d.gold)
        assertTrue(st.gold > legacy.gold)
        assertTrue(Ledger.audit(st).ok)
        assertEquals("on disk", st, ok.decode(ok.file.readText()))
        // Another restart: nothing more to clean, nothing booked again.
        assertEquals(st, book(clean).state.value)
    }

    @Test fun h04_aSaveRenamesThenFlushesTheFolder_andAFolderFlushErrorDoesNotUndoTheSave() {
        val f = File(dir, "x.json")
        var flushed: File? = null
        val oldSync = HeroFile.syncDir
        try {
            HeroFile.syncDir = { d -> flushed = d }
            HeroFile.write(f, "one")
            assertEquals(dir.absoluteFile, flushed)
            HeroFile.syncDir = { throw java.io.IOException("not supported") }
            HeroFile.write(f, "two")
            assertEquals("two", f.readText())
        } finally { HeroFile.syncDir = oldSync }
        // The real folder flush works on this system too.
        HeroFile.write(f, "three")
        assertEquals("three", f.readText())
    }

    // ------------------------------------------------------------------ finding 4: outcomes, perks under the lock

    @Test fun h05_updateSaysWhetherItWasSaved() = runBlocking {
        val b = book()
        b.replaceExact(hero(), "restore", imported = false)
        val before = b.state.value
        val bytes = b.file.readBytes()
        failWrites("rpg_state")
        val c = b.update { it.copy(name = "New") }
        assertEquals(HeroBook.Outcome.FAILED, c.outcome)
        assertFalse(c.ok)
        assertEquals(before, b.state.value)
        assertTrue(bytes.contentEquals(b.file.readBytes()))
        writesWork()
        assertEquals(HeroBook.Outcome.SAVED, b.update { it.copy(name = "New") }.outcome)
        assertEquals(HeroBook.Outcome.UNCHANGED, b.update { it }.outcome)
        val blocked = HeroBook(dir, clock = { now }, blocked = { true })
        assertEquals(HeroBook.Outcome.BLOCKED, blocked.update { it.copy(name = "x") }.outcome)
    }

    @Test fun h06_twoQuickTapsCanNotSpendTheSameSkillPointTwice() = runBlocking {
        val b = book()
        b.replaceExact(hero(), "restore", imported = false)
        // One point left: earned 1, spent = sum of ranks.
        val points: (RpgState) -> Int = { st -> 1 - st.perks.values.sum() }
        val r = (1..2).map { async { var ok = false; val c = b.update { st -> Shop.perkIfAllowed(st, Perk.SCHOLAR, now, points)?.also { ok = true } ?: st }; ok && c.saved } }.map { it.await() }
        assertEquals(listOf(true, false), r.sorted().reversed())
        assertEquals(1, b.state.value.perk(Perk.SCHOLAR))
        // A failed save is not a success.
        val b2 = HeroBook(File(dir, "two").also { it.mkdirs() }, clock = { now })
        b2.replaceExact(hero(), "restore", imported = false)
        failWrites("rpg_state")
        var ok = false
        val c = b2.update { st -> Shop.perkIfAllowed(st, Perk.SCHOLAR, now, points)?.also { ok = true } ?: st }
        assertTrue("allowed", ok)
        assertFalse("but not saved", c.saved)
        assertEquals(0, b2.state.value.perk(Perk.SCHOLAR))
    }

    @Test fun h07_aRecapRewardLeavesOnlyWhenTheSaveWorks() = runBlocking {
        val b = book()
        b.replaceExact(hero().copy(pending = listOf(BigMoment("kill", "Boss defeated!", "+100 gold", at = now, item = 7))), "restore", imported = false)
        failWrites("rpg_state")
        assertFalse(b.takeRecapReward(7) { true })
        assertEquals(7L, b.state.value.pending.single().item)
        writesWork()
        assertFalse("another save (a restore) in between", b.takeRecapReward(7) { false })
        assertTrue(b.takeRecapReward(7) { true })
        assertTrue(b.state.value.pending.isEmpty())
        assertTrue("nothing there any more: done", b.takeRecapReward(7) { true })
        // Round 2 (A-F3): while another phone writes the hero, the recap is acknowledged (its reward can't be removed
        // here and the online hero replaces this one), so it doesn't come back again and again.
        val ro = HeroBook(File(dir, "ro").also { it.mkdirs() }, clock = { now }, blocked = { true })
        assertTrue(ro.state.value.pending.isEmpty())
        HeroFile.write(ro.file, ro.encode(hero().copy(pending = listOf(BigMoment("kill", "Boss defeated!", "+1", at = now, item = 7)))))
        val ro2 = HeroBook(File(dir, "ro"), clock = { now }, blocked = { true })
        assertTrue(ro2.takeRecapReward(7) { true })
        assertFalse("not during a restore", ro2.takeRecapReward(7) { false })
    }

    // ------------------------------------------------------------------ finding 6: the restore mark (D142, DEF-20)

    private fun celebrations(at: Long) = listOf(
        BigMoment("level", "Level 9!", "from the file", at = at - 60_000),
        BigMoment("kill", "Boss defeated!", "tagged", at = at - 60_000, item = 5),
    )

    @Test fun h08_onlyAnImportedHeroGetsTheMarkAndOnlyItsOldCelebrationsGo() = runBlocking {
        val b = book()
        val imported = hero().copy(pending = celebrations(now))
        b.replaceExact(imported, "restore", imported = true)
        assertEquals("restore", b.restoreMark()!!.why)
        now += 5_000
        // The first change after it: a celebration earned now stays, the file's old untagged one goes.
        b.update { it.copy(pending = it.pending + BigMoment("level", "Level 10!", "earned now", at = now)) }
        assertEquals(listOf("tagged", "earned now"), b.state.value.pending.map { it.text })
        assertEquals("restore", b.state.value.ledger.cp!!.why)
        assertNull(b.restoreMark())
    }

    @Test fun h09_theHeroOfAHeroLessBackupOrARollbackKeepsItsCelebrations() = runBlocking {
        val b = book()
        val own = hero().copy(pending = celebrations(now))
        b.replaceExact(own, "restore", imported = false)
        assertNull(b.restoreMark())
        b.update { it.copy(name = "x") }
        assertEquals(own.pending, b.state.value.pending)
        // A rollback: the imported hero's mark is removed when the phone's own hero is put back.
        b.replaceExact(hero(9).copy(pending = celebrations(now)), "restore", imported = true)
        b.replaceExact(own, "restore", imported = false)
        assertNull(b.restoreMark())
        b.update { it.copy(name = "y") }
        assertEquals(own.pending, b.state.value.pending)
    }

    @Test fun h10_aMarkThatCanNotBeDeletedNeverActsOnALaterHero() = runBlocking {
        val b = book()
        HeroFile.delete = { false }
        b.replaceExact(hero().copy(pending = celebrations(now)), "restore", imported = true)
        // A rollback whose mark removal fails: the phone's own hero keeps its celebrations.
        val own = hero(7).copy(pending = celebrations(now))
        b.replaceExact(own, "restore", imported = false)
        // Final verification 4: a mark that can't be deleted is overwritten so it never acts again.
        assertNull("the mark no longer acts", b.restoreMark())
        assertEquals(HeroBook.VOID_MARK, b.markFile.readText())
        b.update { it.copy(name = "x") }
        assertEquals(own.pending, b.state.value.pending)
        assertEquals("update", b.state.value.ledger.cp!!.why)
        assertTrue("restore mark" in reports)
        // An imported hero, used once, whose mark can't be removed: a later celebration is not dropped by it.
        val b2 = HeroBook(File(dir, "two").also { it.mkdirs() }, clock = { now })
        b2.replaceExact(hero().copy(pending = celebrations(now)), "restore", imported = true)
        b2.update { it.copy(name = "first") }
        assertNull("used once, then void", b2.restoreMark())
        b2.update { it.copy(pending = it.pending + BigMoment("level", "Level 3!", "old-looking", at = now - 120_000)) }
        assertTrue(b2.state.value.pending.any { it.text == "old-looking" })
    }

    @Test fun h11_aMarkThatCanNotBeWrittenFailsTheImportBeforeTheHeroChanges() = runBlocking {
        val b = book()
        val own = hero().copy(pending = celebrations(now))
        b.replaceExact(own, "restore", imported = false)
        val bytes = b.file.readBytes()
        failWrites("rpg_restore_mark")
        try { b.replaceExact(hero(9), "restore", imported = true); fail("must throw (the restore then rolls back)") } catch (e: java.io.IOException) { }
        assertEquals(own, b.state.value)
        assertTrue(bytes.contentEquals(b.file.readBytes()))
        assertNull(b.restoreMark())
    }

    @Test fun h12_theMarkSurvivesARestart() = runBlocking {
        val b = book()
        b.replaceExact(hero().copy(pending = celebrations(now)), "recovery", imported = true)
        now += 10_000
        val again = book()
        again.update { it.copy(name = "after restart") }
        assertEquals(listOf("tagged"), again.state.value.pending.map { it.text })
        assertEquals("recovery", again.state.value.ledger.cp!!.why)
        assertEquals(now - 10_000, again.state.value.ledger.cp!!.at)
        assertNull(again.restoreMark())
    }

    // ------------------------------------------------------------------ P4-07 final verification (owner 2026-12-09, 280)

    @Test fun v1_theOrderOfPaymentsDoesNotUseTheWallClock() = runBlocking {
        // The clock runs backwards between the reads and the payments: the order stays right.
        var t = now
        val b = HeroBook(dir, clock = { t.also { t -= 60_000 } })
        val tickA = b.readTick() // round A starts reading its history
        val tickB = b.readTick() // round B reads after A (with the new log)
        b.update { it.copy(name = "round B") }.also { b.notePaid(listOf("chest:77"), tickB) }
        assertEquals("B read after A: A keeps B's surprise", setOf("chest:77"), b.paidAfter(tickA))
        val tickC = b.readTick() // a later round (a genuine Undo) reads after the payment
        assertTrue("a round that read after the payer may take it back", b.paidAfter(tickC).isEmpty())
        // Review A-F1: B reads (log there), the user taps Undo, C reads (log gone), THEN B pays: C may take it back.
        val tB2 = b.readTick(); val tC2 = b.readTick()
        b.notePaid(listOf("chest:78"), tB2)
        assertFalse("C read after B: not shielded from C", "chest:78" in b.paidAfter(tC2))
        // Bounded.
        repeat(HeroBook.PAID_KEEP + 50) { b.notePaid(listOf("chest:x$it"), b.readTick()) }
        assertTrue(b.paidAfter(0).size <= HeroBook.PAID_KEEP)
    }

    @Test fun v4_aRollbackToAByteIdenticalHeroWhoseMarkCanNotBeDeletedKeepsThePhonesCelebrationsAndOrigin() = runBlocking {
        val b = book()
        val same = hero().copy(pending = celebrations(now))
        b.replaceExact(same, "restore", imported = true)
        assertNotNull(b.restoreMark())
        // The restore is rolled back to the phone's own hero, which is byte for byte the imported one; deleting the mark fails.
        HeroFile.delete = { false }
        b.replaceExact(same, "restore", imported = false)
        assertTrue(b.hashOf(same) == b.hashOf(b.state.value))
        b.update { it.copy(name = "after the rollback") }
        assertEquals("the phone's own celebrations stay", same.pending, b.state.value.pending)
        assertEquals("checkpoint origin: not a restore", "update", b.state.value.ledger.cp!!.why)
        // After a restart too.
        val again = book()
        assertNull(again.restoreMark())
        assertEquals(same.pending, again.state.value.pending)
        // Delete AND overwrite failing: the mark still doesn't act in this app run.
        val b2 = HeroBook(File(dir, "two").also { it.mkdirs() }, clock = { now }, report = { w, _ -> reports += w })
        HeroFile.delete = oldDelete
        b2.replaceExact(same, "restore", imported = true)
        HeroFile.delete = { false }
        failWrites("rpg_restore_mark")
        b2.replaceExact(same, "restore", imported = false)
        b2.update { it.copy(name = "after the rollback") }
        assertEquals(same.pending, b2.state.value.pending)
        assertEquals("update", b2.state.value.ledger.cp!!.why)
        assertTrue("restore mark void" in reports)
    }

    @Test fun `D380 an unreadable hero file is copied aside before anything can write over it`() = runBlocking {
        val bad = "{\"heroClass\": \"MONK\", \"gold\": \"not a number\""
        File(dir, "rpg_state.json").writeText(bad)
        val b = book()
        assertEquals(RpgState(), b.state.value)
        val aside = dir.listFiles()!!.filter { it.name.startsWith("rpg_state.unreadable-") }
        assertEquals(1, aside.size)
        assertEquals(bad, aside.single().readText())
        assertTrue("hero load" in reports)
        // A later write of a new hero leaves the kept copy exactly as it was.
        b.replaceExact(hero(), "restore", imported = false)
        assertEquals(bad, aside.single().readText())
    }

    @Test fun `D380 a missing hero file is a fresh start, not an unreadable one`() {
        val b = book()
        assertEquals(RpgState(), b.state.value)
        assertTrue(dir.listFiles()!!.none { it.name.startsWith("rpg_state.unreadable-") })
        assertFalse("hero load" in reports)
    }
}

package com.hobbies.tracker.backup

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RewardLedger
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * P4-07 (D141, owner-approved 2026-12-09): backups carry the hero's audit ledger and are format 13. A format-12 app
 * refuses them before anything changes (it would drop the ledger without a word). Every format-12 file (no ledger)
 * still restores exactly, with its seal unchanged. A format-13 file restores the ledger exactly. Synthetic data.
 */
class LedgerBackupTest {
    private lateinit var dir: File
    @Before fun setUp() { dir = Files.createTempDirectory("p407").toFile() }

    private class Stores(var items: List<Item>, var hero: RpgState) : SaveStores {
        var logs: List<LogEntry> = emptyList()
        var settings = PortableSettings(dailyGoal = 2)
        var writes = 0
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) { writes++; this.items = items; this.logs = logs }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { writes++; settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { writes++; hero = s }
    }

    private var tick = 0L
    private fun engine(s: SaveStores) = RestoreEngine(s, dir, true, "test", clock = { 1_800_000_000_000L + tick++ })
    private fun manga() = Item(10, "Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, addedAt = 10L)
    private val t = 1_799_000_000_000L

    /** A hero with a ledger: checkpoint, a reward and a spend. */
    private fun ledgered(): RpgState {
        var st = Ledger.ensure(RpgState(heroClass = "MONK", name = "Test", gold = 500, stickers = mapOf("FF9:a" to 1), claimed = setOf("drop:10:1")), t, "update")
        val b = st
        st = Ledger.post(b.copy(gold = b.gold + 25, goldEarned = b.goldEarned + 25, claimed = b.claimed + "quest:x"), "quest:x", Ledger.QUEST, t + 1, com.hobbies.tracker.rpg.Bal(gold = 25, earned = 25))
        st = com.hobbies.tracker.rpg.RewardRound.buyFreeze(st.copy(gold = st.gold + 300, goldEarned = st.goldEarned + 300).let { Ledger.post(it, "level:2", Ledger.LEVEL, t + 2, com.hobbies.tracker.rpg.Bal(gold = 300, earned = 300)).copy(claimed = it.claimed + "level:2") }, t + 3)!!
        assertTrue(Ledger.audit(st).ok)
        return st
    }

    @Test fun l30_aBackupWithALedgerIsFormat13_andAFormat12AppRefusesIt() = runBlocking {
        val phone = Stores(listOf(manga()), ledgered())
        val text = BackupFormat.encode(engine(phone).snapshot())
        val d = BackupFormat.decode(text)
        assertTrue("format 13 or newer (P4-12a: 14)", d.version >= 13); assertEquals(BackupFormat.CURRENT, d.version)
        assertTrue("the file carries the ledger", d.rpg.toString().contains("\"ledger\""))
        val asOld = BackupCheck.inspect(text, true, current = 12)
        assertTrue(asOld is Inspection.Problem)
        assertTrue((asOld as Inspection.Problem).reason.contains("newer version"))
    }

    @Test fun l31_aFormat13BackupRestoresTheLedgerExactly() = runBlocking {
        val hero = ledgered()
        val phone = Stores(listOf(manga()), hero)
        val text = BackupFormat.encode(engine(phone).snapshot())
        val target = Stores(listOf(manga()), RpgState(heroClass = "KNIGHT", name = "Other", gold = 9))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertEquals(hero, target.hero)
        assertEquals(hero.ledger, target.hero.ledger)
        assertTrue(Ledger.audit(target.hero).ok)
    }

    @Test fun l32_aFormat12FileWithoutALedgerStillRestoresExactly_sealUnchanged() = runBlocking {
        val oldHero = RpgState(heroClass = "MONK", name = "Old", gold = 700, stickers = mapOf("FF9:a" to 2), claimed = setOf("kill:10"))
        val src = Stores(listOf(manga()), oldHero)
        val v13 = engine(src).snapshot()
        assertFalse("an empty ledger is not written", v13.rpg.toString().contains("\"ledger\""))
        // What a format-12 app wrote: the same contents labelled 12, sealed by that app.
        val v12 = BackupFormat.seal(v13.copy(version = 12, checksum = null))
        val text = BackupFormat.encode(v12)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(12, ok.data.version)
        val target = Stores(emptyList(), RpgState())
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertEquals(oldHero, target.hero)
        assertEquals(RewardLedger(), target.hero.ledger)
        // The phone then starts the ledger with a `restore` checkpoint of exactly that hero.
        val after = Ledger.afterRestore(target.hero, t, "restore")
        assertEquals("restore", after.ledger.cp!!.why)
        assertEquals(Ledger.balances(oldHero), after.ledger.cp!!.bal)
        assertEquals(oldHero, after.copy(ledger = RewardLedger()))
    }
}

package com.hobbies.tracker.rpg

import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.MemoryLibraryStore
import com.hobbies.tracker.pictures.PictureLibrary
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Phase 5 ChatGPT audit F06 (D585): a reinstall's fast path (the picture row is already READY with the card's SHA-256)
 * used to trust the row alone. Now it is taken only when the picture's file here reads back whole with those bytes
 * ([PictureLibrary.fileVerified]); a missing or damaged file is written again from the pack, and a registration conflict
 * on that path refuses the pack like on the normal path. Synthetic sample pack only; no picture source (no network).
 */
class CardPackReinstallTest {
    private lateinit var dir: File
    private lateinit var store: MemoryLibraryStore
    private lateinit var lib: PictureLibrary
    private var now = 1_000_000L
    private var sourced = 0

    @Before fun setUp() {
        dir = Files.createTempDirectory("f06packs").toFile()
        store = MemoryLibraryStore()
        lib = PictureLibrary(File(dir, "library"), store, source = { sourced++; null }, freeBytes = { 10L shl 30 }, generation = { 0L }, now = { now })
        PackCatalog.clear()
    }

    @After fun tearDown() { PackCatalog.clear(); dir.deleteRecursively() }

    private fun packs() = CardPackStore(File(dir, "card-packs"), { lib }, clock = { now })

    /** Installs the sample pack, removes it (pictures stay), and stages the same file again: a reinstall. */
    private suspend fun removedThenStaged(s: CardPackStore): CardPackStore.Staged {
        s.install(s.stage { CardPackSamples.pack().inputStream() }, drops = false)
        now += 10
        s.remove(CardPackSamples.NS)
        now += 10
        return s.stage { CardPackSamples.pack().inputStream() }.also { assertEquals(CardPacks.How.REINSTALL, it.plan.how) }
    }

    private fun cards(s: CardPackStore) = s.read().pack(CardPackSamples.NS)!!.cards

    private suspend fun assertWhole(s: CardPackStore, why: String) {
        for (c in cards(s)) {
            val id = CardPacks.assetId(CardPackSamples.NS, c.id)
            assertTrue("$why: ${c.id} reads back whole", lib.fileVerified(id, c.av, c.sha256))
            assertEquals(why, DownloadState.READY, lib.row(id, c.av)!!.state)
        }
    }

    @Test fun `a reinstall whose picture file is missing writes it again from the pack`() = runBlocking {
        val s = packs()
        val st = removedThenStaged(s)
        val c = cards(s).first()
        val blob = lib.blobFile(c.sha256)
        assertTrue(blob.delete())
        val rows = lib.rows().size
        val back = s.install(st, drops = false)
        assertTrue(back.pack(CardPackSamples.NS)!!.installed)
        assertTrue("the missing file is back", blob.isFile)
        assertWhole(s, "after the reinstall")
        assertEquals("no row added or taken away", rows, lib.rows().size)
        assertFalse(s.journalFile.exists())
        assertEquals("no network", 0, sourced)
    }

    @Test fun `a reinstall whose picture file is damaged sets it aside and writes the pack's bytes`() = runBlocking {
        val s = packs()
        val st = removedThenStaged(s)
        val c = cards(s).last()
        val blob = lib.blobFile(c.sha256)
        val good = blob.readBytes()
        blob.writeBytes(good.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        assertFalse("precondition: damaged", lib.fileVerified(CardPacks.assetId(CardPackSamples.NS, c.id), c.av, c.sha256))
        val written = store.events.count { it.first == "restore-file" }
        s.install(st, drops = false)
        assertEquals("exactly that one file written again", written + 1, store.events.count { it.first == "restore-file" })
        assertTrue("the pack's own bytes again", blob.readBytes().contentEquals(good))
        assertWhole(s, "after the reinstall")
        assertEquals("the damaged file is kept aside, never deleted", 1, lib.quarantine.listFiles().orEmpty().size)
        assertEquals("no network", 0, sourced)
    }

    @Test fun `a cut-off picture file is treated as damaged too`() = runBlocking {
        val s = packs()
        val st = removedThenStaged(s)
        val c = cards(s)[1]
        val blob = lib.blobFile(c.sha256)
        val good = blob.readBytes()
        blob.writeBytes(good.copyOf(good.size / 2))
        s.install(st, drops = false)
        assertTrue(blob.readBytes().contentEquals(good))
        assertWhole(s, "after the reinstall")
    }

    @Test fun `a registration conflict on the fast path refuses the pack and changes nothing`() = runBlocking {
        val s = packs()
        val st = removedThenStaged(s)
        val c = cards(s).first()
        val id = CardPacks.assetId(CardPackSamples.NS, c.id)
        // The row says READY with the card's SHA-256 and its file reads back whole, but its description differs (sides).
        val row = lib.row(id, c.av)!!
        store.rows[row.key] = row.copy(width = row.width + 1)
        assertTrue("precondition: the fast path is taken", lib.fileVerified(id, c.av, c.sha256))
        val reg = s.registryFile.readText()
        val rows = store.rows.toMap()
        try { s.install(st, drops = false); fail("a conflicting picture row was accepted") } catch (e: CardPacks.Refused) {
            assertTrue(e.message!!, e.message!!.contains("other pictures"))
        }
        assertEquals("the registry stays as it was", reg, s.registryFile.readText())
        assertFalse(s.read().pack(CardPackSamples.NS)!!.installed)
        assertEquals("no picture row changed", rows, store.rows.toMap())
        assertFalse(s.journalFile.exists())
    }

    @Test fun `a reinstall with whole files still takes the fast path and asks nothing`() = runBlocking {
        val s = packs()
        val st = removedThenStaged(s)
        val written = store.events.count { it.first == "restore-file" }
        s.install(st, drops = false)
        assertWhole(s, "after the reinstall")
        assertEquals("no file written again", written, store.events.count { it.first == "restore-file" })
        assertTrue(lib.quarantine.listFiles().isNullOrEmpty())
        assertEquals(0, sourced)
    }
}

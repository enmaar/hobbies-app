package com.hobbies.tracker.generation

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Test-gap pass 2 (tests only): the paid-picture list's damaged-file paths (an unreadable or other-format list reads as
 * empty and is set aside before a new one is written, never overwritten blind), the rollback's refusal of journal names
 * that aren't picture hashes, the look-name parsing and the pure id / painted-form rules.
 */
class PaidImportGapTest {
    private val tmp = File(System.getProperty("java.io.tmpdir"), "paidimportgap-${System.nanoTime()}").apply { mkdirs() }
    @org.junit.Before fun setUp() { PaidImport.failAtForTest = null }
    @After fun tearDown() { PaidImport.failAtForTest = null; tmp.deleteRecursively() }

    private fun hex(n: Int) = "%064x".format(n)
    private fun bytesOf(n: Int) = ByteArray(64 + n) { (it * 7 + n).toByte() }

    private fun packOf(n: Int): Pair<PaidPack.Manifest, Map<String, ByteArray>> {
        val slots = PaidPack.APPROVED.keys.filter { PaidPack.setOf(it) == "boss" }.take(n)
        val bytes = slots.mapIndexed { i, sl -> sl to bytesOf(i) }.toMap()
        val pics = slots.map { sl ->
            val b = bytes.getValue(sl)
            PaidPack.Picture(sl, "$sl.png", HeroPack.sha256(b), b.size.toLong(), 64, 64, "image/png", PaidPack.Source("v", "1", "k", "", PaidPack.APPROVED.getValue(sl), "grey"))
        }
        return PaidPack.Manifest(PaidPack.FORMAT, PaidPack.KIND, PaidPack.ROUTE, "boss", 1, pics, nonce = hex(1)) to bytes
    }

    @Test fun aMissingDamagedOrOtherFormatListReadsAsEmpty() {
        assertEquals(PaidImport.Stash(), PaidImport.readStash(tmp))
        PaidImport.stashFile(tmp).writeText("{broken")
        assertEquals(PaidImport.Stash(), PaidImport.readStash(tmp))
        PaidImport.stashFile(tmp).writeText("""{"format":2,"pictures":[]}""")
        assertEquals(PaidImport.Stash(), PaidImport.readStash(tmp))
    }

    @Test fun aDamagedListIsSetAsideNotOverwrittenBlind() {
        val damaged = "{broken but maybe precious"
        PaidImport.stashFile(tmp).writeText(damaged)
        val (m, bytes) = packOf(2)
        val st = PaidImport.commit(tmp, m) { bytes.getValue(it) }
        assertEquals(2, st.pictures.size)
        assertEquals(st, PaidImport.readStash(tmp))
        val aside = tmp.listFiles()!!.filter { it.name.startsWith("paid-pictures.unreadable-") }
        assertEquals(1, aside.size)
        assertEquals(damaged, aside.single().readText())
        assertFalse(File(tmp, "paid-pictures.json.part").exists())
    }

    @Test fun anOtherFormatListIsSetAsideToo() {
        PaidImport.stashFile(tmp).writeText("""{"format":9,"pictures":[]}""")
        val (m, bytes) = packOf(1)
        PaidImport.commit(tmp, m) { bytes.getValue(it) }
        assertEquals(1, tmp.listFiles()!!.count { it.name.startsWith("paid-pictures.unreadable-") })
    }

    @Test fun rollbackNeverDeletesByANameThatIsNotAPictureHash() {
        val real = HeroPack.sha256(bytesOf(5))
        HeroPack.keep(tmp, bytesOf(5))
        val kept = HeroPack.dir(tmp).listFiles()!!.map { it.name }.sorted()
        // Hostile or damaged journal entries naming the very picture that is there: upper case, path tricks, wrong length.
        val names = listOf(real.uppercase(), "$real/..", "../hero-packs/$real", real.take(63), real + "0", "*", "")
        PaidImport.journalFile(tmp).writeText("""{"format":1,"added":${names.joinToString(",", "[", "]") { "\"$it\"" }}}""")
        PaidImport.stashFile(tmp).writeText("""{"format":1}""")
        PaidImport.rollback(tmp)
        assertEquals(kept, HeroPack.dir(tmp).listFiles()!!.map { it.name }.sorted())
        assertTrue(PaidImport.stashFile(tmp).exists())
        assertFalse(PaidImport.journalFile(tmp).exists())
    }

    @Test fun rollbackRemovesAnUnlistedJournalPictureButKeepsOneTheListNames() {
        val named = HeroPack.sha256(bytesOf(1)); val loose = HeroPack.sha256(bytesOf(2))
        HeroPack.keep(tmp, bytesOf(1)); HeroPack.keep(tmp, bytesOf(2))
        PaidImport.stashFile(tmp).writeText("""{"format":1,"pictures":[{"slot":"s","sha256":"$named","bytes":65,"width":64,"height":64,"mime":"image/png","route":"r","variant":"v"}]}""")
        PaidImport.journalFile(tmp).writeText("""{"format":1,"added":["$named","$loose"]}""")
        PaidImport.rollback(tmp)
        assertTrue(HeroPack.file(tmp, named).isFile)
        assertFalse(HeroPack.file(tmp, loose).isFile)
        assertFalse(PaidImport.journalFile(tmp).exists())
        // Safe to repeat.
        PaidImport.rollback(tmp)
        assertTrue(HeroPack.file(tmp, named).isFile)
    }

    @Test fun importedTriggersSkipsOtherHeroesVersionsAndMalformedNames() {
        val hid = "hid_" + "c".repeat(32)
        val st = PaidImport.Stash(looks = mapOf(
            PaidImport.lookRef(hid, 1, "w4") to "t1",
            PaidImport.lookRef(hid, 1, "base") to "t2",
            PaidImport.lookRef(hid, 2, "w5") to "t3",
            PaidImport.lookRef("hid_" + "d".repeat(32), 1, "w6") to "t4",
            "$hid:1" to "t5",
            "$hid:1:w7:extra" to "t6",
        ))
        PaidImport.stashFile(tmp).writeText(kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToString(PaidImport.Stash.serializer(), st))
        assertEquals(setOf("w4", "base"), PaidImport.importedTriggers(tmp, hid, 1))
        assertEquals(setOf("w5"), PaidImport.importedTriggers(tmp, hid, 2))
        assertEquals(emptySet<String>(), PaidImport.importedTriggers(tmp, hid, 3))
    }

    @Test fun idsAndPaintedForms() {
        assertEquals("save-point-warden", PaidImport.slug("Save-Point Warden"))
        assertEquals("the-grind-golem", PaidImport.slug("  The Grind... Golem!! "))
        assertEquals("boss.paid.x.s2", PaidImport.bossAsset("x", 2))
        assertEquals("paid:boss:x:1", PaidImport.bossRef("x", 1))
        assertEquals("cmp.paid.7.f3", PaidImport.companionAsset(7, 3))
        assertEquals("paid:cmp:7:3", PaidImport.companionRef(7, 3))
        // One form: always the first painting; four forms map one to one; three and five spread over 1..4.
        assertEquals(1, PaidImport.paintedForm(0, 1)); assertEquals(1, PaidImport.paintedForm(5, 0))
        assertEquals(listOf(1, 2, 3, 4), (0..3).map { PaidImport.paintedForm(it, 4) })
        assertEquals(listOf(1, 3, 4), (0..2).map { PaidImport.paintedForm(it, 3) })
        assertEquals(listOf(1, 2, 3, 3, 4), (0..4).map { PaidImport.paintedForm(it, 5) })
        assertEquals(1, PaidImport.paintedForm(0, 5)); assertEquals(4, PaidImport.paintedForm(4, 5))
        // Out of range forms are clamped, never out of the four paintings.
        assertEquals(4, PaidImport.paintedForm(99, 4)); assertEquals(1, PaidImport.paintedForm(-3, 4))
        // The battered boss picture: past half the stages, or dead.
        assertEquals(1, PaidImport.bossStage(2, 4, false)); assertEquals(2, PaidImport.bossStage(3, 4, false))
        assertEquals(2, PaidImport.bossStage(0, 4, true)); assertEquals(1, PaidImport.bossStage(5, 0, false))
    }
}

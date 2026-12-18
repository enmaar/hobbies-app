package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.RestoreEngine
import com.hobbies.tracker.backup.RestoreResult
import com.hobbies.tracker.backup.SaveStores
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.MemoryLibraryStore
import com.hobbies.tracker.pictures.PictureLibrary
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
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
import java.io.IOException
import java.nio.file.Files

/**
 * P5-14b card packs (D236–D238, D475–D479, G20 rules): the sample pack (B37-T01), every hostile fixture refused with
 * nothing written, the install journal and its crash points, updates and their rules, remove/reinstall, drop pools by
 * moment (B37-T03: built-in cards and odds unchanged), crafting pack cards, set titles, the card book and the backup.
 */
class P514bTest {
    private class Killed : Error("killed")

    private lateinit var dir: File
    private lateinit var store: MemoryLibraryStore
    private lateinit var lib: PictureLibrary
    private var now = 1_000_000L
    private var free = 10L shl 30
    private var sourced = 0

    @Before fun setUp() {
        dir = Files.createTempDirectory("p514b").toFile()
        store = MemoryLibraryStore()
        // No picture source at all: an install that tried to download anything would fail (design AC6: no network).
        lib = PictureLibrary(File(dir, "library"), store, source = { sourced++; null }, freeBytes = { free }, generation = { 0L }, now = { now })
        PackCatalog.clear()
    }

    @After fun tearDown() { PackCatalog.clear(); dir.deleteRecursively() }

    private fun packs(checkpoint: (String) -> Unit = {}) = CardPackStore(File(dir, "card-packs"), { lib }, clock = { now }, checkpoint = checkpoint)

    private fun CardPackStore.stageBytes(b: ByteArray) = stage { b.inputStream() }

    private fun state(s: CardPackStore) = Triple(
        s.root.exists().toString() + ":" + s.registryFile.takeIf { it.isFile }?.readText(),
        s.staging.listFiles()?.map { it.name }.orEmpty() + listOfNotNull(s.journalFile.takeIf { it.exists() }?.name),
        runBlocking { lib.rows().size } to (File(dir, "library/blobs").listFiles()?.size ?: 0),
    )

    // ------------------------------------------------------------------ B37-T01: the sample pack

    @Test fun `the sample pack is checked, previewed and installed with every picture kept`() = runBlocking {
        val s = packs()
        val st = s.stageBytes(CardPackSamples.pack())
        val p = st.plan
        assertEquals(CardPacks.How.NEW, p.how)
        assertEquals(1, p.version)
        assertEquals(mapOf(Rarity.COMMON to 2, Rarity.RARE to 1, Rarity.VERY_RARE to 1, Rarity.EPIC to 2, Rarity.LEGENDARY to 1), p.perRarity)
        assertEquals(1, p.spoilers)
        // Spoiler names are never listed in the preview.
        assertFalse(p.added.contains("Night Queen"))
        assertFalse(p.dropsDefault) // D238: opt-in.
        val r = s.install(st, drops = false)
        assertEquals(1L, r.gen)
        val pack = r.pack(CardPackSamples.NS)!!
        assertEquals(7, pack.cards.size)
        assertTrue(pack.steps.isEmpty()) // Off: never in a drop pool.
        assertFalse(s.journalFile.exists())
        assertTrue(s.staging.listFiles().orEmpty().isEmpty())
        for (c in pack.cards) {
            val row = lib.row(CardPacks.assetId(pack.ns, c.id), c.av)!!
            assertEquals(DownloadState.READY, row.state)
            assertEquals(c.sha256, row.sha256)
            assertEquals(CardPackStore.KIND, row.kind)
            assertTrue(CardPacks.ref(pack.ns, c.id) in row.refs)
            assertTrue(lib.blobFile(c.sha256).isFile)
        }
        assertEquals(CardPacks.fingerprint(r), CardPacks.fingerprint(s.read()))
        assertEquals("no picture source asked (no network)", 0, sourced)
    }

    @Test fun `every hostile fixture is refused and nothing is written`() = runBlocking {
        val s = packs()
        val before = state(s)
        val all = CardPackSamples.hostile()
        assertEquals(28, all.size)
        for ((name, bytes) in all) {
            try {
                s.stageBytes(bytes)
                fail("$name was accepted")
            } catch (e: Exception) {
                assertTrue("$name: ${e::class.simpleName} ${e.message}", e is IOException || e is IllegalArgumentException || e is kotlinx.serialization.SerializationException)
            }
            assertEquals(name, before, state(s))
        }
        // The good pack still installs afterwards.
        s.install(s.stageBytes(CardPackSamples.pack()), drops = true)
        assertEquals(7, s.read().packs.single().cards.size)
    }

    @Test fun `a picture that the phone can't decode refuses the pack`() {
        val s = CardPackStore(File(dir, "card-packs"), { lib }, decodes = { false }, clock = { now })
        try { s.stageBytes(CardPackSamples.pack()); fail() } catch (e: CardPacks.Refused) { }
        assertTrue(s.staging.listFiles().orEmpty().isEmpty())
    }

    @Test fun `a pack larger than the limit is refused while it is copied`() {
        val s = packs()
        val big = object : java.io.InputStream() {
            var n = 0L
            override fun read(): Int = if (n++ > CardPacks.MAX_ZIP + 10) -1 else 0
            override fun read(b: ByteArray, off: Int, len: Int): Int { if (n > CardPacks.MAX_ZIP + 10) return -1; n += len; return len }
        }
        try { s.stage { big }; fail() } catch (e: CardPacks.Refused) { }
        assertTrue(s.staging.listFiles().orEmpty().isEmpty())
    }

    // ------------------------------------------------------------------ crash points (C03)

    @Test fun `a stop at any install step leaves the old or the new registry and a retry works`() = runBlocking {
        for (point in listOf("stage", "prepare", "assets", "commit", "cleanup")) {
            setUp()
            val first = packs()
            first.install(first.stageBytes(CardPackSamples.pack()), drops = true)
            val old = first.read()
            // An Error the install doesn't catch = the app killed there: its staging copy and journal really stay behind.
            val crash = packs { if (it == point) throw Killed() }
            try {
                crash.install(crash.stageBytes(CardPackSamples.pack(CardPackSamples.V2, 2)), drops = true)
                fail("no stop at $point")
            } catch (e: Killed) { }
            if (point in listOf("prepare", "assets", "commit")) assertTrue("journal left at $point", crash.journalFile.exists())
            File(crash.root, CardPackStore.REGISTRY + ".tmp").writeText("half")
            // Start-up after the stop.
            val again = packs()
            assertTrue(again.recover())
            assertFalse(File(again.root, CardPackStore.REGISTRY + ".tmp").exists())
            assertFalse(again.journalFile.exists())
            assertTrue(again.staging.listFiles().orEmpty().isEmpty())
            val now0 = again.read()
            assertNull(CardPacks.problem(now0))
            if (point == "cleanup" || point == "commit") {
                // The registry was written before the stop (commit happens before its checkpoint).
                assertEquals(2, now0.pack(CardPackSamples.NS)!!.version)
            } else {
                assertEquals(CardPacks.fingerprint(old), CardPacks.fingerprint(now0))
                // Retry installs cleanly (pictures already kept are reused).
                val r = again.install(again.stageBytes(CardPackSamples.pack(CardPackSamples.V2, 2)), drops = true)
                assertEquals(2, r.pack(CardPackSamples.NS)!!.version)
            }
            // Every card of the result has its picture.
            for (c in again.read().pack(CardPackSamples.NS)!!.cards)
                assertEquals(c.sha256, lib.row(CardPacks.assetId(CardPackSamples.NS, c.id), c.av)?.sha256)
            tearDown()
        }
        setUp()
    }

    // ChatGPT F08 (and F09: the update changes an existing card's art): what an unfinished install added goes again.
    private fun manifest() = runBlocking { lib.manifest().sorted() }

    @Test fun `a refused install takes away the picture rows it added, also between two pictures`() = runBlocking {
        val s = packs { if (it == "picture:2") throw java.io.IOException("disk full") }
        try { s.install(s.stageBytes(CardPackSamples.pack()), drops = true); fail() } catch (e: CardPacks.Refused) { }
        assertTrue(manifest().isEmpty())
        assertFalse(s.journalFile.exists())
        assertFalse(s.registryFile.exists())
        // Picture files stay (content-addressed); a retry reuses them and installs cleanly.
        val blobs = File(dir, "library/blobs").listFiles().orEmpty().size
        assertTrue(blobs >= 2)
        val r = packs().let { it.install(it.stageBytes(CardPackSamples.pack()), drops = true) }
        assertEquals(rowsOf(r).map { it.key }.sorted(), manifest().map { it.key })
        assertNull(BackupFormat.packPicturesProblem(r, manifest()))
    }

    @Test fun `a killed install is undone at the next start and a retry with corrected art works`() = runBlocking {
        val first = packs()
        first.install(first.stageBytes(CardPackSamples.pack()), drops = true)
        val before = manifest()
        val reg = first.read()
        // V2 with changed art for an existing card (a new picture version) and a new card; killed after one new picture.
        val changed = CardPackSamples.V2.map { if (it.id == "river-sage") it.copy(seed = 13) else it }
        val crash = packs { if (it == "picture:${changed.size - 1}") throw Killed() }
        try { crash.install(crash.stageBytes(CardPackSamples.pack(changed, 2)), drops = true); fail() } catch (e: Killed) { }
        assertTrue(crash.journalFile.exists())
        assertTrue("the stop left new rows", manifest().size > before.size)
        // Start-up: the rows it added go, the rows that were there stay exactly (also the card whose art changed).
        val again = packs()
        assertTrue(again.recover())
        assertEquals(before, manifest())
        assertEquals(CardPacks.fingerprint(reg), CardPacks.fingerprint(again.read()))
        assertNull(BackupFormat.packPicturesProblem(again.read(), manifest()))
        for (c in reg.pack(CardPackSamples.NS)!!.cards) {
            val row = lib.row(CardPacks.assetId(CardPackSamples.NS, c.id), c.av)!!
            assertEquals(c.sha256, row.sha256); assertTrue(lib.blobFile(c.sha256).isFile)
        }
        // The same version with corrected art now installs (no leftover row of the broken try is in its way).
        val fixed = CardPackSamples.V2.map { when (it.id) { "river-sage" -> it.copy(seed = 23); "tide-imp" -> it.copy(seed = 29); else -> it } }
        val r = again.install(again.stageBytes(CardPackSamples.pack(fixed, 2)), drops = true)
        assertEquals(2, r.pack(CardPackSamples.NS)!!.version)
        assertNull(BackupFormat.packPicturesProblem(r, manifest()))
        for (c in r.pack(CardPackSamples.NS)!!.cards)
            assertEquals(c.sha256, lib.row(CardPacks.assetId(CardPackSamples.NS, c.id), c.av)?.sha256)
    }

    @Test fun `pack rows the registry doesn't name go at start-up even when the journal was lost`() = runBlocking {
        val first = packs()
        first.install(first.stageBytes(CardPackSamples.pack()), drops = true)
        val good = manifest()
        val reg = first.read()
        val t = packs { if (it == "assets") throw Killed() }
        try { t.install(t.stageBytes(CardPackSamples.pack(CardPackSamples.V2.map { if (it.id == "river-sage") it.copy(seed = 13) else it }, 2)), drops = true); fail() } catch (e: Killed) { }
        t.journalFile.delete() // the journal is lost: its rows are orphans now
        assertNotNull(BackupFormat.packPicturesProblem(reg, manifest()))
        // A row a pack card shares with another owner is never touched.
        val other = manifest().first { it.key !in good.map { g -> g.key } }
        store.addRefs(other.assetId, other.version, setOf("hero:someone"))
        assertTrue(packs().recover())
        assertEquals((good.map { it.key } + other.key).sorted(), manifest().map { it.key })
        store.rows.remove(other.key)
        assertNull(BackupFormat.packPicturesProblem(reg, manifest()))
        // Nothing to do on a clean phone; the named rows (all versions up to the card's) stay.
        assertEquals(0, packs().removeOrphans())
        assertEquals(good, manifest())
    }

    @Test fun `an unfinished install keeps rows the registry names or that changed meanwhile`() = runBlocking {
        // Killed after the commit (before clean-up): the registry names every new row, so none goes.
        val s = packs { if (it == "commit") throw Killed() }
        try { s.install(s.stageBytes(CardPackSamples.pack()), drops = true); fail() } catch (e: Killed) { }
        val committed = manifest()
        assertTrue(packs().recover())
        assertEquals(committed, manifest())
        assertNull(BackupFormat.packPicturesProblem(packs().read(), manifest()))
        // Killed before the commit, then a new row got a second owner: that row stays, the others go.
        setUp()
        val t = packs { if (it == "assets") throw Killed() }
        try { t.install(t.stageBytes(CardPackSamples.pack()), drops = true); fail() } catch (e: Killed) { }
        val shared = manifest().first()
        store.addRefs(shared.assetId, shared.version, setOf("hero:someone"))
        assertTrue(packs().recover())
        assertEquals(listOf(shared.key), manifest().map { it.key })
        // A journal whose registry can't be read stays for the next try, and nothing is removed meanwhile.
        setUp()
        val u = packs { if (it == "assets") throw Killed() }
        try { u.install(u.stageBytes(CardPackSamples.pack()), drops = true); fail() } catch (e: Killed) { }
        val left = manifest()
        u.registryFile.writeText("{damaged")
        try { packs().recover(); fail() } catch (e: Exception) { }
        assertTrue(u.journalFile.exists())
        assertEquals(left, manifest())
    }

    @Test fun `a change of the registry between preview and confirm refuses the install`() = runBlocking {
        val s = packs()
        s.install(s.stageBytes(CardPackSamples.pack()), drops = false)
        val st = s.stageBytes(CardPackSamples.pack(CardPackSamples.V2, 2))
        s.setDrops(CardPackSamples.NS, true)
        try { s.install(st, drops = true); fail() } catch (e: CardPacks.Refused) { }
        assertEquals(1, s.read().pack(CardPackSamples.NS)!!.version)
        assertFalse(st.file.exists())
    }

    @Test fun `too little free space refuses before anything is kept`() = runBlocking {
        val s = packs()
        free = 0
        try { s.install(s.stageBytes(CardPackSamples.pack()), drops = false); fail() } catch (e: CardPacks.Refused) { }
        assertFalse(s.registryFile.exists())
        assertTrue(lib.rows().isEmpty())
        assertFalse(s.journalFile.exists())
    }

    // ------------------------------------------------------------------ updates, remove, reinstall

    @Test fun `an update keeps renamed and retired cards and refuses lower versions and rarity changes`() = runBlocking {
        val s = packs()
        s.install(s.stageBytes(CardPackSamples.pack()), drops = true)
        val st = s.stageBytes(CardPackSamples.pack(CardPackSamples.V2, 2))
        assertEquals(CardPacks.How.UPDATE, st.plan.how)
        assertEquals(listOf("River Sage the Elder"), st.plan.renamed)
        assertEquals(listOf("Moss Golem"), st.plan.retired)
        assertEquals(listOf("Tide Imp"), st.plan.added)
        assertTrue(st.plan.dropsDefault)
        now += 1000
        val r = s.install(st, drops = true)
        val p = r.pack(CardPackSamples.NS)!!
        assertTrue(p.card("moss-golem")!!.retired)
        assertEquals("River Sage the Elder", p.card("river-sage")!!.name)
        // Same picture bytes keep the old library version; the new card gets version 2.
        assertEquals(1, p.card("river-sage")!!.av)
        assertEquals(2, p.card("tide-imp")!!.av)
        // Drops follow the newest version (retired out, new in), from that moment only.
        assertEquals(2, p.steps.size)
        assertFalse("moss-golem" in p.steps.last().cards)
        assertTrue("tide-imp" in p.steps.last().cards)
        assertTrue("moss-golem" in p.steps.first().cards)
        // Same or lower version: refused.
        for (v in listOf(1, 2)) try { s.stageBytes(CardPackSamples.pack(CardPackSamples.V1, v)); fail("v$v") } catch (e: CardPacks.Refused) { }
        // A rarity change: refused (D477).
        val changed = CardPackSamples.V2.map { if (it.id == "ember-fox") it.copy(rarity = "RARE") else it }
        try { s.stageBytes(CardPackSamples.pack(changed, 3)); fail() } catch (e: CardPacks.Refused) { }
        // A mythic flag change: refused.
        val unmythic = CardPackSamples.V2.map { if (it.id == "first-star") it.copy(mythic = false) else it }
        try { s.stageBytes(CardPackSamples.pack(unmythic, 3)); fail() } catch (e: CardPacks.Refused) { }
        assertTrue(s.staging.listFiles().orEmpty().isEmpty())
    }

    @Test fun `the same version with other pictures is refused`() = runBlocking {
        val s = packs()
        s.install(s.stageBytes(CardPackSamples.pack()), drops = false)
        s.remove(CardPackSamples.NS)
        // Same version 1, but one picture differs: neither a reinstall of the same file nor a higher version.
        val other = CardPackSamples.V1.map { if (it.id == "ember-fox") it.copy(seed = 42) else it }
        try { s.stageBytes(CardPackSamples.pack(other, 1)); fail() } catch (e: CardPacks.Refused) { }
    }

    @Test fun `remove keeps history and pictures, reinstall brings the pack back`() = runBlocking {
        val s = packs()
        s.install(s.stageBytes(CardPackSamples.pack()), drops = true)
        now += 10
        val r = s.remove(CardPackSamples.NS)
        val p = r.pack(CardPackSamples.NS)!!
        assertFalse(p.installed)
        assertFalse(p.drops)
        assertTrue(p.steps.last().cards.isEmpty())
        assertEquals(7, lib.rows().size) // Pictures stay (owned copies still show).
        PackCatalog.load(r)
        assertTrue(PackCatalog.current.isEmpty())
        assertEquals(7, PackCatalog.byId.size)
        assertTrue(PackCatalog.byId.values.all { it.retired })
        // The same file again: a reinstall, drops off until switched on.
        now += 10
        val st = s.stageBytes(CardPackSamples.pack())
        assertEquals(CardPacks.How.REINSTALL, st.plan.how)
        assertFalse(st.plan.dropsDefault)
        val back = s.install(st, drops = false).pack(CardPackSamples.NS)!!
        assertTrue(back.installed)
        assertEquals(p.installedAt, back.installedAt)
        try { s.remove("not-there"); fail() } catch (e: CardPacks.Refused) { }
    }

    // ------------------------------------------------------------------ registry checks

    @Test fun `the registry refuses tampered files`() = runBlocking {
        val s = packs()
        val r = s.install(s.stageBytes(CardPackSamples.pack()), drops = true)
        val p = r.pack(CardPackSamples.NS)!!
        val bad = listOf(
            r.copy(format = 2),
            r.copy(gen = -1),
            r.copy(packs = listOf(p, p)),
            r.copy(packs = listOf(p.copy(ns = "ff9"))),
            r.copy(packs = listOf(p.copy(cards = p.cards.map { it.copy(rarity = "SUPER") }))),
            r.copy(packs = listOf(p.copy(cards = p.cards.map { it.copy(av = 2) }))),
            r.copy(packs = listOf(p.copy(cards = p.cards.map { it.copy(retired = true) }))),
            r.copy(packs = listOf(p.copy(drops = false))), // drops while off
            r.copy(packs = listOf(p.copy(steps = p.steps.map { it.copy(cards = it.cards + "first-star") }))), // mythic in a pool
            r.copy(packs = listOf(p.copy(steps = p.steps + CardPacks.Step(p.steps.last().at - 1, p.steps.last().cards)))), // out of order
            r.copy(packs = listOf(p.copy(sets = emptyList()))),
            r.copy(packs = listOf(p.copy(sha256 = "x"))),
        )
        for ((i, b) in bad.withIndex()) assertNotNull("case $i", CardPacks.problem(b))
        try { CardPacks.decode(CardPacks.encode(r).replace("\"gen\":", "\"extra\":1,\"gen\":")); fail() } catch (e: Exception) { }
        // A damaged file on the phone is never read as empty.
        s.registryFile.writeText("{")
        try { s.read(); fail() } catch (e: Exception) { }
    }

    @Test fun `the drop switch steps never go back in time`() {
        val c = CardPacks.read(File(dir, "p.zip").also { it.writeBytes(CardPackSamples.pack()) })
        var r = CardPacks.install(CardPacks.Registry(), c, true, 5000)
        r = CardPacks.setDrops(r, CardPackSamples.NS, false, 4000) // clock set back
        val steps = r.pack(CardPackSamples.NS)!!.steps
        assertEquals(listOf(5000L, 5000L), steps.map { it.at })
        assertNull(CardPacks.problem(r))
        assertEquals(r, CardPacks.setDrops(r, CardPackSamples.NS, false, 6000)) // no change, no step
    }

    // ------------------------------------------------------------------ drop pools (D238, D478; B37-T03)

    @Test fun `drop pools follow the moment of the event`() {
        val c = CardPacks.read(File(dir, "p.zip").also { it.writeBytes(CardPackSamples.pack()) })
        var r = CardPacks.install(CardPacks.Registry(), c, false, 1000)
        r = CardPacks.setDrops(r, CardPackSamples.NS, true, 2000)
        r = CardPacks.remove(r, CardPackSamples.NS, 3000)
        PackCatalog.load(r)
        assertTrue(CardPacks.poolAt(r, 1500).isEmpty())
        assertEquals(6, CardPacks.poolAt(r, 2500).size) // every non-mythic card
        assertFalse(CardPacks.fullId(CardPackSamples.NS, "first-star") in CardPacks.poolAt(r, 2500))
        assertTrue(CardPacks.poolAt(r, 3500).isEmpty())
        assertTrue(CardPacks.poolAt(r, 0).isEmpty())
        assertEquals(2, PackCatalog.pool(Rarity.COMMON, 2500).size)
        // Even after the pack was removed, an event of 2500 (a redo) sees the pool it had.
        assertEquals(listOf("sample-pack:sky-whale"), PackCatalog.pool(Rarity.LEGENDARY, 2500).map { it.id })
    }

    @Test fun `a redo after the pack was updated, retired a card or was removed draws the very same card`() {
        val v1 = CardPacks.read(File(dir, "p1.zip").also { it.writeBytes(CardPackSamples.pack()) })
        val v2 = CardPacks.read(File(dir, "p2.zip").also { it.writeBytes(CardPackSamples.pack(CardPackSamples.V2, 2)) })
        val on = CardPacks.install(CardPacks.Registry(), v1, true, 1000)
        // The first payment at 1500, seeded like the reward round (hero seed x event id).
        fun draw(r: CardPacks.Registry, seed: Long) = PackCatalog.load(r).let {
            Rpg.roll("chest", 2, java.util.Random(seed)) { rr -> PackCatalog.pool(rr, 1500) }.id
        }
        val seeds = (0L until 300L)
        val first = seeds.map { draw(on, it) }
        assertTrue("some first draws are pack cards", first.any { it.startsWith("sample-pack:") })
        // Then: update to v2 (moss-golem retired, tide-imp new), then removed; each after a restart (fresh catalog).
        val updated = CardPacks.install(on, v2, true, 2000)
        val removed = CardPacks.remove(updated, CardPackSamples.NS, 3000)
        for (later in listOf(updated, removed, CardPacks.decode(CardPacks.encode(removed)))) {
            PackCatalog.clear()
            assertEquals(first, seeds.map { draw(later, it) })
        }
        assertTrue("a retired card is still drawn for its old moment", "sample-pack:moss-golem" in first)
    }

    // ChatGPT F07: through the real reward round: pay, Undo, change the pack and the clock, redo = the very same card.
    private fun payOnce(st: RpgState, id: String, now: Long, firstTime: Boolean = false) =
        RewardRound.pay(st, listOf(RpgEvent(id, "chest", 10, 0, "chest", "test chest")), now, firstTime) { pull, eid ->
            PackCatalog.pull(st.ledger, eid, firstTime) { extra -> Rpg.roll(pull, 0, java.util.Random((st.seed xor eid.hashCode().toLong()) * 31 + eid.length), extra) }
        }

    @Test fun `a redo gives the first payment's card whatever happened to the pack or the clock`() {
        val r = loaded() // drops on from 1000
        // An event whose first payment is a pack card.
        val id = (1L..400L).map { "chest:$it" }.first { eid -> payOnce(RpgState(), eid, 5000).got.single().second!!.pack != null }
        val first = payOnce(RpgState(), id, 5000)
        val card = first.got.single().second!!
        assertTrue(card.id in first.state.stickers)
        for (change in listOf("remove", "drops-off", "update")) {
            // Undo (its log is gone) at 5100: the card is taken back, the ledger links the correction.
            val undone = Surprises.revokeUndone(first.state, emptySet(), 5100)
            assertFalse(id in undone.claimed)
            assertEquals(0, undone.stickers[card.id] ?: 0)
            val later = when (change) {
                "remove" -> CardPacks.remove(r, CardPackSamples.NS, 6000)
                "drops-off" -> CardPacks.setDrops(r, CardPackSamples.NS, false, 6000)
                else -> CardPacks.install(r, CardPacks.read(File(dir, "v2.zip").also { it.writeBytes(CardPackSamples.pack(CardPackSamples.V2, 2)) }), true, 6000)
            }
            PackCatalog.load(CardPacks.decode(CardPacks.encode(later))) // a restart reads the file again
            // The clock went back to 100 (before the pack ever existed): the redo still gives the same card.
            val redo = payOnce(undone, id, 100)
            assertEquals(change, card.id, redo.got.single().second!!.id)
            assertEquals(change, 1, redo.state.stickers[card.id])
            PackCatalog.load(r)
        }
    }

    @Test fun `new rewards use the pool committed now, also with the clock set back`() {
        val c = CardPacks.read(File(dir, "p.zip").also { it.writeBytes(CardPackSamples.pack()) })
        val on = CardPacks.install(CardPacks.Registry(), c, true, 5000)
        PackCatalog.load(on)
        // Clock at 100, before the "on" step: a fresh reward can still draw pack cards (they are in the pool now).
        val got = (1L..400L).map { payOnce(RpgState(), "chest:$it", 100).got.single().second!!.id }
        assertTrue(got.any { it.startsWith("sample-pack:") })
        // Switched off with the clock set back (the step is dated 5000, after "now"): no fresh reward draws a pack card.
        PackCatalog.load(CardPacks.setDrops(on, CardPackSamples.NS, false, 100))
        assertTrue((1L..400L).map { payOnce(RpgState(), "chest:$it", 100).got.single().second!!.id }.none { it.startsWith("sample-pack:") })
        // The set-up round never draws pack cards.
        PackCatalog.load(on)
        assertTrue((1L..400L).map { payOnce(RpgState(), "chest:$it", 100, firstTime = true).got.single().second!!.id }.none { it.startsWith("sample-pack:") })
    }

    @Test fun `a redo still finds its card when one of its two ledger entries was folded away`() {
        loaded()
        val card = "sample-pack:sky-whale"
        val onlyUndo = RewardLedger(entries = listOf(LedgerEntry(9, "undo:chest:1:1", Ledger.CORRECTION, 1600, d = Bal(stickers = mapOf(card to -1)), link = "chest:1")))
        assertEquals(card, PackCatalog.frozen(onlyUndo, "chest:1")?.id)
        val onlyPaid = RewardLedger(entries = listOf(
            LedgerEntry(1, "chest:1", Ledger.SURPRISE, 1500, d = Bal(stickers = mapOf(card to 1))),
            LedgerEntry(2, "undo:chest:1:1", Ledger.CORRECTION, 1600, link = "chest:1"),
        ))
        assertEquals(card, PackCatalog.frozen(onlyPaid, "chest:1")?.id)
        // Not a redo (no Undo on record): no frozen card, the pull is drawn.
        assertNull(PackCatalog.frozen(RewardLedger(entries = listOf(onlyPaid.entries.first())), "chest:1"))
    }

    @Test fun `built-in rarities and picks are unchanged when no pack card is in the pool`() {
        val c = CardPacks.read(File(dir, "p.zip").also { it.writeBytes(CardPackSamples.pack()) })
        val r = CardPacks.setDrops(CardPacks.install(CardPacks.Registry(), c, false, 1000), CardPackSamples.NS, true, 2000)
        PackCatalog.load(r)
        for (seed in 0L until 400L) for (pull in listOf("drop", "chest", "pack")) {
            val plain = Rpg.roll(pull, 0, java.util.Random(seed))
            val off = Rpg.roll(pull, 0, java.util.Random(seed)) { rr -> PackCatalog.pool(rr, 1500) }
            assertEquals(plain.id, off.id)
            val on = Rpg.roll(pull, 0, java.util.Random(seed)) { rr -> PackCatalog.pool(rr, 2500) }
            // B37-T03: the rarity roll never changes; pack cards only share their own rarity's pool.
            assertEquals(plain.rarity, on.rarity)
            assertTrue(on.set != null || on.pack == CardPackSamples.NS)
        }
        // Mythic cards never drop.
        val seen = (0L until 3000L).map { Rpg.roll("chest", 3, java.util.Random(it)) { rr -> PackCatalog.pool(rr, 2500) }.id }.toSet()
        assertFalse("sample-pack:first-star" in seen)
        // Built-in catalogue untouched.
        assertTrue(Stickers.all.none { it.pack != null })
        assertTrue(PackCatalog.current.all { it.set == null && it.pack == CardPackSamples.NS })
    }

    // ------------------------------------------------------------------ catalogue, crafting, titles, card book

    private fun loaded(): CardPacks.Registry {
        val c = CardPacks.read(File(dir, "p.zip").also { it.writeBytes(CardPackSamples.pack()) })
        return CardPacks.install(CardPacks.Registry(), c, true, 1000).also { PackCatalog.load(it) }
    }

    @Test fun `pack cards appear in the catalogue with their set labels`() {
        loaded()
        val fox = Stickers.card("sample-pack:ember-fox")!!
        assertEquals("Forest", fox.short)
        assertEquals("sample-pack/forest", fox.collection)
        assertEquals(PackCatalog.FRAME, fox.frame)
        assertEquals(3, Stickers.inCollection(fox).size)
        assertEquals("Forest", PackCatalog.label("sample-pack/forest"))
        assertNull(Stickers.card("sample-pack:nope"))
        // Built-in cards resolve first and are unchanged.
        val b = Stickers.all.first()
        assertEquals(b, Stickers.card(b.id))
    }

    @Test fun `a completed pack set gives only its cosmetic title`() {
        loaded()
        val forest = PackCatalog.inSet("sample-pack", "forest").map { it.id }.toSet()
        assertEquals(listOf("set:sample-pack:forest"), PackCatalog.setTitles(forest).map { it.first })
        assertTrue(PackCatalog.setTitles(forest - forest.first()).isEmpty())
    }

    @Test fun `pack cards can be crafted, removed or retired ones can't`() {
        val r = loaded()
        val st = RpgState(gold = 10_000, cards = CardBook(version = Cards.VERSION, from = 1), stickers = mapOf("sample-pack:moss-golem" to 3, "sample-pack:river-sage" to 1))
        val q = Crafting.quote(st, "sample-pack:ember-fox", 1000)
        assertNotNull(q)
        // Removed pack: its unowned cards can't be crafted.
        PackCatalog.load(CardPacks.remove(r, CardPackSamples.NS, 2000))
        val q2 = Crafting.quote(st, "sample-pack:ember-fox", 1000)!!
        assertEquals("This card's pack was removed, or the card isn't in its newest version.", q2.why)
    }

    @Test fun `pack spoiler cards are hidden like milestone spoilers`() {
        loaded()
        val queen = Stickers.card("sample-pack:night-queen")!!
        assertTrue(queen.spoiler)
        assertTrue(CardShelf.isPack(queen.collection))
        assertTrue(CardShelf.locked(CardBook(), queen.id))
        assertFalse(CardShelf.locked(CardBook(), "sample-pack:ember-fox"))
        assertFalse(CardShelf.locked(CardBook(spoil = mapOf(CardShelf.MS to CardShelf.SHOW)), queen.id))
        assertFalse(CardShelf.locked(CardBook(spoil = mapOf(queen.collection to CardShelf.SHOW)), queen.id))
        assertFalse(CardShelf.locked(CardBook(seen = listOf(queen.id)), queen.id))
        // The card book lists current pack cards, a retired one only while owned.
        val ids = CardShelf.entries(RpgState()).map { it.id }
        assertEquals(7, ids.count { it.startsWith("sample-pack:") })
    }

    @Test fun `the drop step is dated when the install commits, not when it started`() = runBlocking {
        val s = packs { if (it == "assets") now += 60_000 }
        val start = now
        val r = s.install(s.stageBytes(CardPackSamples.pack()), drops = true)
        val at = r.pack(CardPackSamples.NS)!!.steps.single().at
        assertEquals(start + 60_000, at)
        // A reward paid while the pictures were copied keeps the old (built-in only) pool on a redo.
        assertTrue(CardPacks.poolAt(r, start + 30_000).isEmpty())
    }

    @Test fun `the catalog is refreshed at the commit itself`() = runBlocking {
        var seen: CardPacks.Registry? = null
        val s = CardPackStore(File(dir, "card-packs"), { lib }, clock = { now }, published = { seen = it })
        val r = s.install(s.stageBytes(CardPackSamples.pack()), drops = false)
        assertEquals(r, seen)
    }

    @Test fun `a same-version reinstall with other pictures is refused even for older pictures`() = runBlocking {
        val s = packs()
        s.install(s.stageBytes(CardPackSamples.pack()), drops = false)
        now += 10
        s.install(s.stageBytes(CardPackSamples.pack(CardPackSamples.V2, 2)), drops = false)
        now += 10
        s.remove(CardPackSamples.NS)
        // Same pack.json (version 2), but ember-fox (picture version 1) has other bytes now.
        val other = CardPackSamples.V2.map { if (it.id == "ember-fox") it.copy(seed = 42) else it }
        try { s.stageBytes(CardPackSamples.pack(other, 2)); fail() } catch (e: CardPacks.Refused) { }
        // The very same file comes back.
        assertEquals(CardPacks.How.REINSTALL, s.stageBytes(CardPackSamples.pack(CardPackSamples.V2, 2)).plan.how)
    }

    @Test fun `pack set titles never go online`() {
        assertTrue(PackCatalog.isPackTitle("set:sample-pack:forest"))
        assertFalse(PackCatalog.isPackTitle("set:FF9"))
        assertEquals("Collector", PackCatalog.cloudTitle("set:sample-pack:forest", "Keeper of the Forest"))
        assertEquals("Hero of Gaia", PackCatalog.cloudTitle("set:FF9", "Hero of Gaia"))
        assertEquals("", PackCatalog.cloudTitle(null, null))
        assertTrue(CardPacks.reserved("run") && CardPacks.reserved("cpk") && CardPacks.reserved("Hobbies-x"))
    }

    @Test fun `a refused file leaves no folder on a phone without packs`() {
        val s = packs()
        try { s.stageBytes("not a zip".toByteArray()); fail() } catch (e: Exception) { }
        assertFalse(s.root.exists())
    }

    // ------------------------------------------------------------------ backup format 26

    private class Phone(var packs: CardPacks.Registry = CardPacks.Registry()) : SaveStores {
        var items = listOf(Item(id = 1, title = "Test 1", type = MediaType.MANGA, moment = Moment.QUICK, description = "Synthetic test title"))
        var logs = emptyList<LogEntry>(); var settings = PortableSettings(dailyGoal = 2)
        var hero = RpgState()
        var library = rowsOf(packs)
        var writes = 0
        var failPacks = false
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) { this.items = items; this.logs = logs }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { hero = s }
        override suspend fun readLibrary() = library
        override suspend fun replaceLibrary(entries: List<com.hobbies.tracker.pictures.PictureEntry>) { library = entries }
        override suspend fun readPacks() = packs
        override suspend fun replacePacks(r: CardPacks.Registry) { if (failPacks) { failPacks = false; throw IllegalStateException("disk") }; writes++; packs = r }
    }

    private fun tmp() = Files.createTempDirectory("p514b-b").toFile().also { it.deleteOnExit() }

    @Test fun `backup round trip is exact, damaged sections are refused, a failed write rolls back`() = runBlocking {
        val r = loaded()
        val a = Phone(r)
        val backup = RestoreEngine(a, tmp(), true, "t").snapshot()
        assertEquals(33, backup.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        val text = BackupFormat.encode(backup)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(1, ok.preview.cardPacks)
        assertTrue(BackupCheck.inspect(text, true, current = 25) is Inspection.Problem)
        val b = Phone()
        assertTrue(RestoreEngine(b, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(CardPacks.fingerprint(r), CardPacks.fingerprint(b.packs))
        // Damaged or tampered section: refused before anything changes.
        val sec = backup.extras.getValue(BackupFormat.EXTRA_PACKS).jsonObject
        for (bad in listOf(JsonObject(sec + ("extra" to JsonPrimitive(1))), JsonObject(sec + ("gen" to JsonPrimitive("1"))), JsonObject(sec + ("format" to JsonPrimitive(9))))) {
            val d = BackupFormat.seal(backup.copy(extras = backup.extras + (BackupFormat.EXTRA_PACKS to bad)))
            assertTrue(BackupCheck.inspect(BackupFormat.encode(d), true) is Inspection.Problem)
            val c = Phone(r)
            assertTrue(RestoreEngine(c, tmp(), true, "t").restore(d) is RestoreResult.NotStarted)
            assertEquals(0, c.writes)
        }
        // A failing pack write rolls the whole restore back; the phone keeps its own packs.
        val c = Phone(CardPacks.Registry()).also { it.failPacks = true }
        val res = RestoreEngine(c, tmp(), true, "t").restore(ok.data)
        assertFalse(res is RestoreResult.Restored)
        assertTrue(c.packs.empty)
    }

    @Test fun `a save without packs writes no section and restoring it clears the phone's packs`() = runBlocking {
        val empty = RestoreEngine(Phone(), tmp(), true, "t").snapshot()
        assertEquals(33, empty.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        assertFalse(BackupFormat.EXTRA_PACKS in empty.extras)
        val ok = BackupCheck.inspect(BackupFormat.encode(empty), true) as Inspection.Ok
        assertEquals(0, ok.preview.cardPacks)
        val c = Phone(loaded())
        assertTrue(RestoreEngine(c, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertTrue(c.packs.empty)
    }

    @Test fun `older backups leave the phone's packs alone and may not carry a packs section`() = runBlocking {
        val r = loaded()
        val snap = RestoreEngine(Phone(r), tmp(), true, "t").snapshot()
        val old = BackupFormat.seal(RestoreEngine(Phone(), tmp(), true, "t").snapshot().copy(version = 25))
        val ok = BackupCheck.inspect(BackupFormat.encode(old), true) as Inspection.Ok
        assertNull(ok.preview.cardPacks)
        val c = Phone(r)
        assertTrue(RestoreEngine(c, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(CardPacks.fingerprint(r), CardPacks.fingerprint(c.packs))
        // A format-25 file with a packs section is not something any app wrote: refused.
        val odd = BackupFormat.seal(snap.copy(version = 25))
        assertTrue(BackupCheck.inspect(BackupFormat.encode(odd), true) is Inspection.Problem)
        // A format-26 file with an empty section: refused (an app writes none).
        val emptySec = BackupFormat.seal(snap.copy(extras = snap.extras + (BackupFormat.EXTRA_PACKS to kotlinx.serialization.json.Json.parseToJsonElement(CardPacks.encode(CardPacks.Registry(gen = 3))))))
        assertTrue(BackupCheck.inspect(BackupFormat.encode(emptySec), true) is Inspection.Problem)
    }

    private fun entry(id: String, ref: String) = com.hobbies.tracker.pictures.PictureEntry(
        id, 1, "card", "a".repeat(64), 10, "image/png", 256, 256, "cpack:" + "a".repeat(64), createdAt = 1, refs = listOf(ref),
        need = com.hobbies.tracker.pictures.PictureEntry.NEED_PENDING)

    @Test fun `an older backup keeps the pack picture rows with the packs it leaves alone`() = runBlocking {
        val r = loaded()
        val snap = RestoreEngine(Phone(r), tmp(), true, "t").snapshot()
        val v25 = BackupFormat.seal(RestoreEngine(Phone(), tmp(), true, "t").snapshot().copy(version = 25))
        val c = Phone(r).also { it.library = rowsOf(r) + entry("hero.a", "hero:a") }
        val res = RestoreEngine(c, tmp(), true, "t").restore(v25); assertTrue(res.toString(), res is RestoreResult.Restored)
        // The backup had no pictures: the phone's own pictures go, its pack rows stay with its packs.
        assertEquals(rowsOf(r).sorted(), c.library.sorted())
        // A format-26 backup restores the picture rows exactly (its packs come with their own rows).
        val d = Phone(r).also { it.library = rowsOf(r) + entry("hero.a", "hero:a") }
        assertTrue(RestoreEngine(d, tmp(), true, "t").restore(snap) is RestoreResult.Restored)
        assertEquals(rowsOf(r).sorted(), d.library.sorted())
    }

    // ChatGPT F06: the registry and the picture rows are checked against each other in every backup and restore.
    @Test fun `a backup whose packs and pictures don't match is refused everywhere`() = runBlocking {
        val r = loaded()
        val snap = RestoreEngine(Phone(r), tmp(), true, "t").snapshot()
        val rows = rowsOf(r)
        assertTrue(rows.size >= 2)
        val first = rows.first()
        fun with(l: List<com.hobbies.tracker.pictures.PictureEntry>, version: Int = snap.version) = BackupFormat.seal(
            snap.copy(version = version, extras = snap.extras - BackupFormat.EXTRA_LIBRARY + BackupFormat.libraryExtras(l)))
        val bad = mapOf(
            "missing row" to with(rows.drop(1)),
            "no pictures at all" to with(emptyList()),
            "wrong hash" to with(listOf(first.copy(sha256 = "b".repeat(64))) + rows.drop(1)),
            "wrong size" to with(listOf(first.copy(bytes = first.bytes + 1)) + rows.drop(1)),
            "wrong version" to with(listOf(first.copy(version = first.version + 1)) + rows.drop(1)),
            "wrong ref" to with(listOf(first.copy(refs = listOf("cpk:other:card"))) + rows.drop(1)),
            "extra ref" to with(listOf(first.copy(refs = first.refs + "hero:a")) + rows.drop(1)),
            "wrong kind" to with(listOf(first.copy(kind = "hero")) + rows.drop(1)),
            "stray pack row" to with(rows + entry("pack.sample-pack.nobody", "cpk:sample-pack:nobody")),
            "stray cpk ref" to with(rows + entry("hero.b", "cpk:sample-pack:nobody")),
        )
        for ((why, d) in bad) {
            assertTrue(why, BackupCheck.inspect(BackupFormat.encode(d), true) is Inspection.Problem)
            val c = Phone(r)
            assertTrue(why, RestoreEngine(c, tmp(), true, "t").restore(d) is RestoreResult.NotStarted)
            assertEquals(why, 0, c.writes)
            assertEquals(why, rowsOf(r).sorted(), c.library.sorted())
        }
        // A file from before card packs may not carry pack pictures (they would override the phone's kept rows).
        val v25 = RestoreEngine(Phone(), tmp(), true, "t").snapshot()
        val oldWithRows = BackupFormat.seal(v25.copy(version = 25, extras = v25.extras + BackupFormat.libraryExtras(listOf(first.copy(sha256 = "c".repeat(64))))))
        assertTrue(BackupCheck.inspect(BackupFormat.encode(oldWithRows), true) is Inspection.Problem)
        val c = Phone(r)
        assertTrue(RestoreEngine(c, tmp(), true, "t").restore(oldWithRows) is RestoreResult.NotStarted)
        assertEquals(rowsOf(r).sorted(), c.library.sorted())
        // A phone whose own packs lost a picture row can't make a backup that would restore without it.
        val broken = Phone(r).also { it.library = rows.drop(1) }
        val made = RestoreEngine(broken, tmp(), true, "t").snapshot()
        assertTrue(BackupCheck.inspect(BackupFormat.encode(made), true) is Inspection.Problem)
        // A complete backup restores onto an empty phone with every pack picture row.
        val ok = BackupCheck.inspect(BackupFormat.encode(snap), true) as Inspection.Ok
        val e = Phone()
        assertTrue(RestoreEngine(e, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(CardPacks.fingerprint(r), CardPacks.fingerprint(e.packs))
        assertEquals(rows.sorted(), e.library.sorted())
        // Older picture versions of a card (kept after an update that changed its art) still belong to it.
        val s2 = packs()
        s2.install(s2.stageBytes(CardPackSamples.pack()), drops = true)
        s2.install(s2.stageBytes(CardPackSamples.pack(CardPackSamples.V2.map { if (it.id == "river-sage") it.copy(seed = 13) else it }, 2)), drops = true)
        val updated = s2.read()
        val sage = updated.pack(CardPackSamples.NS)!!.card("river-sage")!!
        assertTrue(sage.av > 1)
        val lib2 = manifest()
        assertTrue(lib2.any { it.assetId == CardPacks.assetId(CardPackSamples.NS, "river-sage") && it.version < sage.av })
        assertNull(BackupFormat.packPicturesProblem(updated, lib2))
        val u = Phone(updated).also { it.library = lib2 }
        val usnap = RestoreEngine(u, tmp(), true, "t").snapshot()
        assertTrue(BackupCheck.inspect(BackupFormat.encode(usnap), true) is Inspection.Ok)
    }

    @Test fun `restore through the store writes the registry exactly and an empty one on a phone without packs writes nothing`() {
        val s = packs()
        s.replaceForRestore(CardPacks.Registry())
        assertFalse(s.registryFile.exists())
        val r = loaded()
        s.replaceForRestore(r)
        assertEquals(CardPacks.fingerprint(r), CardPacks.fingerprint(s.read()))
        s.replaceForRestore(CardPacks.Registry(gen = r.gen + 1))
        assertTrue(s.read().empty)
        try { s.replaceForRestore(r.copy(format = 9)); fail() } catch (e: IllegalStateException) { }
    }
}

/** The picture rows that go with every card of [r] (one per card at its newest picture version), as an install writes them. */
internal fun List<com.hobbies.tracker.pictures.PictureEntry>.sorted() = sortedWith(compareBy({ it.assetId }, { it.version }))

internal fun rowsOf(r: CardPacks.Registry) = r.packs.flatMap { p ->
    p.cards.map { c ->
        com.hobbies.tracker.pictures.PictureEntry(
            CardPacks.assetId(p.ns, c.id), c.av, CardPackStore.KIND, c.sha256, c.bytes, c.mime, c.width, c.height, "cpack:" + c.sha256,
            createdAt = 1, refs = listOf(CardPacks.ref(p.ns, c.id)), need = com.hobbies.tracker.pictures.PictureEntry.NEED_PENDING)
    }
}

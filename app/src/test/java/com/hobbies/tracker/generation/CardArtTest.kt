package com.hobbies.tracker.generation

import com.hobbies.tracker.rpg.Stickers
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Sticker card pictures (D565–D567): the pack check ([CardArt.problem], [CardArt.read]) with real WebP pictures (the app's
 * own sticker files stand in for painted cards), the all-or-nothing keep ([CardArt.commit], [CardArt.rollback]), what the
 * card book shows ([CardArt.shows]), and, with `CARD_PACK=<zip>`, the owner's real pack against the pinned seal.
 * The device part is the smoke section CARDART.
 */
class CardArtTest {
    private val json = Json { encodeDefaults = true }
    private val tmp = File(System.getProperty("java.io.tmpdir"), "cardart-${System.nanoTime()}").apply { mkdirs() }
    private fun root(p: String) = listOf(File("src/main/assets/$p"), File("app/src/main/assets/$p")).first { it.exists() }

    /** The app's built-in stickers, as [CardArt.known] sees them on the phone. */
    private val known: Map<String, CardArt.Known> by lazy {
        val dir = root("stickers")
        dir.listFiles()!!.filter { File(it, "stickers.json").isFile }.flatMap { f ->
            Stickers.parse(File(f, "stickers.json").readText(), "stickers/${f.name}")!!.second
        }.associate { it.id to CardArt.Known(it.asset!!, it.rarity.name) }
    }
    private val ids by lazy { known.keys.sorted().take(3) }

    private fun card(n: Int, id: String): Pair<CardArt.Card, ByteArray> {
        val k = known.getValue(id)
        val b = root(k.asset).readBytes()
        val h = com.hobbies.tracker.pictures.ImageHeader.read(b.copyOfRange(0, 64))!!
        return CardArt.Card(id, k.asset, k.rarity, "c%03d.webp".format(n), HeroPack.sha256(b), b.size.toLong(), h.width, h.height, "image/webp",
            CardArt.Source("v", "1", "k-$n", "", "%064x".format(n + 1))) to b
    }

    private fun manifest(route: String = CardArt.SYNTHETIC, cards: List<CardArt.Card> = ids.mapIndexed { n, id -> card(n, id).first }) =
        CardArt.Manifest(CardArt.FORMAT, CardArt.KIND, route, "%064x".format(7), cards)

    private fun zip(m: CardArt.Manifest, extra: Map<String, ByteArray> = emptyMap(), edit: (String, ByteArray) -> ByteArray = { _, b -> b }): File {
        val f = File(tmp, "pack-${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("manifest.json")); z.write(json.encodeToString(CardArt.Manifest.serializer(), m).toByteArray()); z.closeEntry()
            for (c in m.cards) {
                val b = root(c.asset).readBytes()
                z.putNextEntry(ZipEntry(c.file)); z.write(edit(c.file, b)); z.closeEntry()
            }
            for ((n, b) in extra) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return f
    }

    private fun refused(f: File, synthetic: Boolean = true): String? = try { CardArt.read(f, { known[it] }, allowSynthetic = synthetic); null } catch (e: IOException) { e.message }

    @Test fun aMadeUpPackIsReadOnlyWhereAllowed() {
        val f = zip(manifest())
        assertEquals(3, CardArt.read(f, { known[it] }, allowSynthetic = true).manifest.cards.size)
        assertTrue(refused(f, synthetic = false)!!.contains("unknown picture route"))
    }

    @Test fun cardsMustBeTheAppsOwnStickersWithTheirRarity() {
        val m = manifest()
        assertNull(CardArt.problem(m, { known[it] }, allowSynthetic = true))
        val unknown = m.copy(cards = m.cards.mapIndexed { i, c -> if (i == 0) c.copy(card = "FF9:nobody") else c })
        assertTrue(CardArt.problem(unknown, { known[it] }, true)!!.contains("doesn't have"))
        val rarity = m.copy(cards = m.cards.mapIndexed { i, c -> if (i == 0) c.copy(rarity = if (c.rarity == "DEITY") "COMMON" else "DEITY") else c })
        assertTrue(CardArt.problem(rarity, { known[it] }, true)!!.contains("rarity"))
        val asset = m.copy(cards = m.cards.mapIndexed { i, c -> if (i == 0) c.copy(asset = m.cards[1].asset) else c })
        assertNotNull(CardArt.problem(asset, { known[it] }, true))
        val twice = m.copy(cards = m.cards + m.cards[0].copy(file = "c099.webp"))
        assertTrue(CardArt.problem(twice, { known[it] }, true)!!.contains("twice"))
        val png = m.copy(cards = m.cards.mapIndexed { i, c -> if (i == 0) c.copy(mime = "image/png") else c })
        assertNotNull(CardArt.problem(png, { known[it] }, true))
        val name = m.copy(cards = m.cards.mapIndexed { i, c -> if (i == 0) c.copy(file = "../x.webp") else c })
        assertNotNull(CardArt.problem(name, { known[it] }, true))
    }

    @Test fun aRealPackMustBeTheSealedOne() {
        val cards = ids.mapIndexed { n, id -> card(n, id).first.copy(width = 768, height = 1152) }
        val m = manifest(CardArt.ROUTE, cards)
        assertEquals("This card pack isn't the approved one.", CardArt.problem(m, { known[it] }))
        assertNull(CardArt.problem(m, { known[it] }, approved = CardArt.digest(m)))
        // Any change to a sealed fact breaks the seal: a picture, its paid source, the nonce.
        val seal = CardArt.digest(m)
        assertFalse(CardArt.problem(m.copy(cards = cards.mapIndexed { i, c -> if (i == 0) c.copy(sha256 = "%064x".format(99)) else c }), { known[it] }, approved = seal) == null)
        assertFalse(CardArt.problem(m.copy(cards = cards.mapIndexed { i, c -> if (i == 0) c.copy(source = c.source.copy(sha256 = "%064x".format(98))) else c }), { known[it] }, approved = seal) == null)
        assertFalse(CardArt.problem(m.copy(nonce = "%064x".format(8)), { known[it] }, approved = seal) == null)
        assertTrue(CardArt.problem(m.copy(nonce = ""), { known[it] }, approved = seal)!!.contains("seal"))
        // A real card is portrait 2:3.
        val square = m.copy(cards = cards.mapIndexed { i, c -> if (i == 0) c.copy(height = 768) else c })
        assertTrue(CardArt.problem(square, { known[it] }, approved = CardArt.digest(square))!!.contains("shape"))
        assertEquals(64, CardArt.APPROVED.length)
    }

    /** The builder's golden vector (`scripts/card-pack.py --self-test`): both canonical texts hash the same made-up pack alike. */
    @Test fun theBuilderAndTheAppSealAlike() {
        fun c(id: String, asset: String, rarity: String, file: String, n: Int, bytes: Long, key: String) =
            CardArt.Card(id, asset, rarity, file, "%064x".format(n), bytes, 768, 1152, "image/webp", CardArt.Source("v", "1", key, "", "%064x".format(n + 2)))
        val m = CardArt.Manifest(1, CardArt.KIND, CardArt.ROUTE, "%064x".format(7), listOf(
            c("FFX:b", "stickers/ffx/b.webp", "RARE", "c001.webp", 2, 22, "k-b-r2"),
            c("FF9:a", "stickers/ff9/a.webp", "COMMON", "c000.webp", 1, 11, "k-a"),
        ))
        assertEquals("cad47743642c802e47950f0529df40d415fb3f08ecca48924f4aea0d08e76712", CardArt.digest(m))
    }

    @Test fun aChangedOrExtraFileIsRefused() {
        val m = manifest()
        assertTrue(refused(zip(m) { n, b -> if (n == "c001.webp") b.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() } else b })!!.contains("doesn't match"))
        assertTrue(refused(zip(m, extra = mapOf("c050.webp" to byteArrayOf(1, 2))))!!.contains("unexpected"))
        assertTrue(refused(zip(m, extra = mapOf("notes.txt" to byteArrayOf(1))))!!.contains("unexpected"))
        val notZip = File(tmp, "x.zip").apply { writeText("hello") }
        assertTrue(refused(notZip)!!.contains("not a zip"))
        // The phone's own decode says no: refused.
        assertNotNull(runCatching { CardArt.read(zip(m), { known[it] }, true) { _, _ -> false } }.exceptionOrNull())
    }

    @Test fun keepingIsAllOrNothingAndReplacesTheOldList() {
        val base = File(tmp, "files-${System.nanoTime()}").apply { mkdirs() }
        val m = manifest()
        val pack = CardArt.read(zip(m), { known[it] }, true)
        // Killed while keeping the second picture: nothing new stays, no list, no journal.
        CardArt.failAtForTest = "keep:1"
        assertNotNull(runCatching { CardArt.commit(base, m) { pack.bytes(it) } }.exceptionOrNull())
        assertTrue(CardArt.readIndex(base).cards.isEmpty())
        assertEquals(0, CardArt.dir(base).listFiles()?.size ?: 0)
        assertFalse(CardArt.journalFile(base).exists())
        // Killed just before the list: same.
        CardArt.failAtForTest = "index"
        assertNotNull(runCatching { CardArt.commit(base, m) { pack.bytes(it) } }.exceptionOrNull())
        assertEquals(0, CardArt.dir(base).listFiles()?.size ?: 0)
        // A whole import.
        val idx = CardArt.commit(base, m) { pack.bytes(it) }
        assertEquals(ids.toSet(), idx.cards.keys)
        assertEquals(ids.toSet(), CardArt.available(base).keys)
        assertFalse(CardArt.journalFile(base).exists())
        // Again: same files, nothing new.
        val before = CardArt.dir(base).listFiles()!!.map { it.name }.toSet()
        CardArt.commit(base, m) { pack.bytes(it) }
        assertEquals(before, CardArt.dir(base).listFiles()!!.map { it.name }.toSet())
        // A smaller pack replaces the list; the picture no card names any more goes.
        val small = m.copy(cards = m.cards.take(1))
        CardArt.commit(base, small) { pack.bytes(it) }
        assertEquals(setOf(ids[0]), CardArt.available(base).keys)
        assertEquals(1, CardArt.dir(base).listFiles()!!.size)
        // A killed import from before (journal left behind) is undone at the next start: its new picture goes, the kept one stays.
        val stray = CardArt.file(base, "%064x".format(5)).apply { writeBytes(byteArrayOf(1)) }
        CardArt.journalFile(base).writeText("""{"format":1,"added":["${"%064x".format(5)}","${small.cards[0].sha256}"]}""")
        CardArt.rollback(base)
        assertFalse(stray.exists())
        assertEquals(setOf(ids[0]), CardArt.available(base).keys)
        // A truncated picture is not shown.
        CardArt.file(base, small.cards[0].sha256).writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(CardArt.available(base).isEmpty())
    }

    @Test fun onlyOwnedVisibleBuiltInCardsShowTheirPaintedPicture() {
        val files = mapOf("FF9:kuja" to "/x/a.webp")
        assertEquals("/x/a.webp", CardArt.shows(owned = true, locked = false, builtIn = true, id = "FF9:kuja", files = files))
        assertNull(CardArt.shows(owned = false, locked = false, builtIn = true, id = "FF9:kuja", files = files))
        assertNull(CardArt.shows(owned = true, locked = true, builtIn = true, id = "FF9:kuja", files = files))
        assertNull(CardArt.shows(owned = true, locked = false, builtIn = false, id = "FF9:kuja", files = files))
        assertNull(CardArt.shows(owned = true, locked = false, builtIn = true, id = "FF9:vivi", files = files))
    }

    /** The owner's real pack (private, never in the repository): `CARD_PACK=<zip> ./gradlew testDebugUnitTest --tests '*CardArtTest*'`. */
    @Test fun theOwnersRealPackMatchesTheSeal() {
        val path = System.getenv("CARD_PACK")
        assumeTrue(path != null && File(path).isFile)
        val pack = CardArt.read(File(path!!), { known[it] })
        assertEquals(CardArt.ROUTE, pack.manifest.route)
        assertEquals(known.size, pack.manifest.cards.size)
        assertEquals(known.keys, pack.manifest.cards.map { it.card }.toSet())
    }
}

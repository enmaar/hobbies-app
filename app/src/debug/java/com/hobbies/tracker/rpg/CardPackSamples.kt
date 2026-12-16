package com.hobbies.tracker.rpg

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * P5-14b (B37-T01), Hobbies Test and unit tests only: the synthetic sample card pack and the hostile fixtures, built in
 * code (made-up coloured shapes, no real art, nothing private), so the same files are checked on the JVM and on the
 * emulator. [zip] writes a ZIP by hand so a fixture can break exactly one rule (a name, a mode, a flag, a size, an overlap).
 */
object CardPackSamples {
    /** A plain RGB PNG of [w]×[h] (a soft gradient seeded by [seed]; real, whole and decodable). */
    fun png(w: Int, h: Int, seed: Int): ByteArray {
        val raw = ByteArrayOutputStream()
        for (y in 0 until h) {
            raw.write(0)
            for (x in 0 until w) {
                raw.write((x * 255 / maxOf(1, w - 1) + seed * 37) and 0xff)
                raw.write((y * 255 / maxOf(1, h - 1) + seed * 91) and 0xff)
                raw.write(((x + y) * 3 + seed * 53) and 0xff)
            }
        }
        val def = Deflater(9)
        def.setInput(raw.toByteArray()); def.finish()
        val z = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (!def.finished()) { val n = def.deflate(buf); z.write(buf, 0, n) }
        def.end()
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            out.write(be32(data.size.toLong()))
            val td = type.toByteArray(Charsets.US_ASCII) + data
            out.write(td)
            out.write(be32(CRC32().apply { update(td) }.value))
        }
        chunk("IHDR", be32(w.toLong()) + be32(h.toLong()) + byteArrayOf(8, 2, 0, 0, 0))
        chunk("IDAT", z.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun be32(v: Long) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    /** One ZIP entry; the overrides break exactly one rule for a hostile fixture. */
    data class Z(
        val name: String,
        val data: ByteArray,
        val deflate: Boolean = false,
        /** Unix mode written in the external attributes (0x81A4 = a plain file; 0xA1FF = a link). */
        val mode: Int = 0x81A4,
        val flags: Int = 0,
        /** Declared sizes / CRC instead of the real ones. */
        val size: Long? = null,
        val crc: Long? = null,
        /** The name written in the local header, when it should differ from the directory's. */
        val localName: String? = null,
    )

    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte())
    private fun le32(v: Long) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(9, true)
        d.setInput(b); d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (!d.finished()) { val n = d.deflate(buf); out.write(buf, 0, n) }
        d.end()
        return out.toByteArray()
    }

    /** A ZIP of [entries], written by hand. [overlap]: the second entry's local header points into the first's data. */
    fun zip(entries: List<Z>, overlap: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        val cd = ByteArrayOutputStream()
        var firstData = -1L
        for ((i, e) in entries.withIndex()) {
            val body = if (e.deflate) deflate(e.data) else e.data
            val crc = e.crc ?: CRC32().apply { update(e.data) }.value
            val size = e.size ?: e.data.size.toLong()
            val method = if (e.deflate) 8 else 0
            val local = if (overlap && i == 1) firstData else out.size().toLong()
            val ln = (e.localName ?: e.name).toByteArray(Charsets.US_ASCII)
            if (!(overlap && i == 1)) {
                out.write(le32(0x04034b50)); out.write(le16(20)); out.write(le16(e.flags)); out.write(le16(method))
                out.write(le16(0)); out.write(le16(0)); out.write(le32(crc)); out.write(le32(body.size.toLong())); out.write(le32(size))
                out.write(le16(ln.size)); out.write(le16(0)); out.write(ln)
                if (i == 0) firstData = local
                out.write(body)
            }
            val n = e.name.toByteArray(Charsets.US_ASCII)
            cd.write(le32(0x02014b50)); cd.write(le16((3 shl 8) or 20)); cd.write(le16(20)); cd.write(le16(e.flags)); cd.write(le16(method))
            cd.write(le16(0)); cd.write(le16(0)); cd.write(le32(crc)); cd.write(le32(body.size.toLong())); cd.write(le32(size))
            cd.write(le16(n.size)); cd.write(le16(0)); cd.write(le16(0)); cd.write(le16(0)); cd.write(le16(0))
            cd.write(le32(e.mode.toLong() shl 16)); cd.write(le32(local)); cd.write(n)
        }
        val cdOff = out.size().toLong()
        val cdBytes = cd.toByteArray()
        out.write(cdBytes)
        out.write(le32(0x06054b50)); out.write(le16(0)); out.write(le16(0)); out.write(le16(entries.size)); out.write(le16(entries.size))
        out.write(le32(cdBytes.size.toLong())); out.write(le32(cdOff)); out.write(le16(0))
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ the sample pack

    const val NS = "sample-pack"

    data class SampleCard(val id: String, val name: String, val set: String, val rarity: String, val kind: String = "CHARACTER", val spoiler: Boolean = false, val mythic: Boolean = false, val seed: Int)

    val V1 = listOf(
        SampleCard("ember-fox", "Ember Fox", "forest", "COMMON", "MONSTER", seed = 1),
        SampleCard("moss-golem", "Moss Golem", "forest", "COMMON", "MONSTER", seed = 2),
        SampleCard("river-sage", "River Sage", "forest", "RARE", seed = 3),
        SampleCard("dawn-knight", "Dawn Knight", "keep", "VERY_RARE", seed = 4),
        SampleCard("night-queen", "Night Queen", "keep", "EPIC", spoiler = true, seed = 5),
        SampleCard("sky-whale", "Sky Whale", "keep", "LEGENDARY", "SUMMON", seed = 6),
        SampleCard("first-star", "First Star", "keep", "EPIC", "SUMMON", mythic = true, seed = 7),
    )

    /** Version 2: one card renamed, one left out (retired), one new. Rarities never change. */
    val V2 = V1.filter { it.id != "moss-golem" }.map { if (it.id == "river-sage") it.copy(name = "River Sage the Elder") else it } +
        SampleCard("tide-imp", "Tide Imp", "forest", "COMMON", "MONSTER", seed = 8)

    fun manifest(cards: List<SampleCard>, version: Int, ns: String = NS, extra: String = "", title: String = "Sample pack"): String {
        val c = cards.joinToString(",") { s ->
            "{\"id\":\"${s.id}\",\"name\":\"${s.name}\",\"set\":\"${s.set}\",\"rarity\":\"${s.rarity}\",\"kind\":\"${s.kind}\",\"image\":\"cards/${s.id}.png\"" +
                (if (s.spoiler) ",\"spoiler\":true" else "") + (if (s.mythic) ",\"mythic\":true" else "") + "}"
        }
        val sets = cards.map { it.set }.distinct().joinToString(",") { "{\"id\":\"$it\",\"title\":\"${it.replaceFirstChar { ch -> ch.uppercase() }}\",\"completionTitle\":\"Keeper of the ${it.replaceFirstChar { ch -> ch.uppercase() }}\"}" }
        return "{\"format\":1,\"namespace\":\"$ns\",\"version\":$version,\"title\":\"$title\",\"rights\":\"Made-up shapes for tests\",\"sets\":[$sets],\"cards\":[$c]$extra}"
    }

    /** The entries of a good pack (manifest + one picture per card), so a fixture can change one of them. */
    fun entries(cards: List<SampleCard> = V1, version: Int = 1, ns: String = NS, side: Int = 256, manifest: String? = null): List<Z> =
        listOf(Z(CardPacks.MANIFEST, (manifest ?: manifest(cards, version, ns)).toByteArray(), deflate = true), Z(CardPacks.CARDS_DIR, ByteArray(0), mode = 0x41ED)) +
            cards.map { Z("cards/${it.id}.png", png(side, side, it.seed)) }

    fun pack(cards: List<SampleCard> = V1, version: Int = 1, ns: String = NS): ByteArray = zip(entries(cards, version, ns))

    /** B37-T01 hostile fixtures: name to ZIP bytes; every one must be refused with nothing written. */
    fun hostile(): Map<String, ByteArray> {
        val good = entries()
        fun with(vararg z: Z) = zip(good + z.toList())
        fun replaceManifest(text: String) = zip(listOf(Z(CardPacks.MANIFEST, text.toByteArray())) + good.drop(1))
        val bomb = ByteArray(3 * 1024 * 1024)
        return linkedMapOf(
            "traversal" to with(Z("cards/../../evil.png", png(256, 256, 9))),
            "absolute" to with(Z("/data/evil.png", png(256, 256, 9))),
            "backslash" to with(Z("cards\\evil.png", png(256, 256, 9))),
            "drive-letter" to with(Z("C:/evil.png", png(256, 256, 9))),
            "symlink" to zip(good.dropLast(1) + Z(good.last().name, "/etc/passwd".toByteArray(), mode = 0xA1FF)),
            "nested-archive" to with(Z("cards/inner.zip", pack())),
            "script" to with(Z("cards/run.sh", "echo hi".toByteArray())),
            "oversize" to zip(good.dropLast(1) + Z(good.last().name, good.last().data, size = CardPacks.MAX_IMAGE + 1)),
            "zip-bomb" to zip(good.dropLast(1) + Z(good.last().name, bomb, deflate = true)),
            "wrong-type" to zip(good.dropLast(1) + Z(good.last().name, "GIF89a not a picture at all, just text".toByteArray())),
            "bad-dimensions" to zip(good.dropLast(1) + Z(good.last().name, png(100, 100, 3))),
            "corrupt-manifest" to replaceManifest("{\"format\":1,\"namespace\":"),
            "unknown-field" to replaceManifest(manifest(V1, 1, extra = ",\"script\":\"run()\"")),
            "colliding-ids" to replaceManifest(manifest(V1 + V1.first(), 1)),
            "reserved-namespace" to zip(entries(ns = "ff9")),
            "reserved-hobbies" to zip(entries(ns = "hobbies-extra")),
            "duplicate-entry" to with(good.last()),
            "case-collision" to with(good.last().copy(name = good.last().name.uppercase().replace("CARDS/", "cards/").replace(".PNG", ".png"))),
            "encrypted" to zip(good.dropLast(1) + good.last().copy(flags = 1)),
            "unused-picture" to with(Z("cards/spare.png", png(256, 256, 11))),
            "missing-picture" to zip(good.dropLast(1)),
            "overlap" to zip(listOf(good[2], good[2].copy(name = "cards/ghost.png")) + good.take(2) + good.drop(3), overlap = true),
            "crc-mismatch" to zip(good.dropLast(1) + good.last().copy(crc = 1234L)),
            "size-lie" to zip(good.dropLast(1) + good.last().copy(size = good.last().data.size - 10L)),
            "local-name-differs" to zip(good.dropLast(1) + good.last().copy(localName = "cards/other.png")),
            "too-many-files" to zip(good + (1..CardPacks.MAX_ENTRIES).map { Z("cards/x$it.png", ByteArray(1)) }),
            "manifest-too-large" to replaceManifest(manifest(V1, 1, extra = ",\"pad\":\"" + "x".repeat(300 * 1024) + "\"")),
            "not-a-zip" to "just some text, not a zip".toByteArray(),
        )
    }
}

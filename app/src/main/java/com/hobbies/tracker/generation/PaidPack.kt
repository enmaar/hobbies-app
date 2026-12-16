package com.hobbies.tracker.generation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * P5-05b / P5-07b / P5-08b preparation (D375): a **paid picture pack** holds the owner-approved lab pictures of one set
 * (wardrobe looks, boss stages, companion looks + piece sheets), already cut out (D318) by `scripts/paid-pack.py` on a
 * private machine, each with the exact paid file's hash from its lab run's provenance record. The pictures never enter
 * the public repository (D317 route; owner card D376 pending); the owner imports a pack file.
 *
 * This file only READS and CHECKS a pack: nothing is stored, nothing touches the save, backups, sync or IDs. The import
 * into the app's picture library is [PaidImport] (D382); a real pack must hold exactly the owner-approved slots of its set,
 * each the exact approved paid file ([APPROVED]). Pure JVM (unit-tested); a phone check of the decoded
 * pictures comes in as [decodes]. A whole pack can be 60+ MB, so it is read from a [ZipFile] (random access): every
 * picture is streamed and checked once here, and the preview reads one picture at a time with [bytes] (checked again).
 */
object PaidPack {
    const val FORMAT = 1
    const val KIND = "hobbies-paid-pack"
    const val ROUTE = "lab-p5-paid"
    /** The tiny made-up pack of the Hobbies Test preview and the unit tests (`scripts/paid-pack.py --fixture`). */
    const val SYNTHETIC = "synthetic"
    val SETS = listOf("wardrobe", "boss", "companion")
    const val MAX_FILES = 40
    const val MAX_PICTURE = 12L * 1024 * 1024
    const val MAX_TOTAL = 160L * 1024 * 1024
    private val FILE = Regex("^[a-z0-9][a-z0-9_-]{0,47}\\.png$")
    private val HEX = Regex("^[0-9a-f]{64}$")
    private val WARDROBE = Regex("^wardrobe-(base|w[1-9]|a[1-3])$")
    private val BOSS = Regex("^boss-([a-z0-9]+(?:-[a-z0-9]+){0,4})-([12])$")
    private val COMPANION = Regex("^companion-(c[1-9])-(look|form[1-4])$")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Source(val variant: String, val run: String = "", val key: String, val logicalKey: String = "", val sha256: String, val profile: String)

    @Serializable
    data class Picture(
        val slot: String, val file: String, val sha256: String, val bytes: Long, val width: Int, val height: Int, val mime: String,
        val source: Source, val pieces: List<List<Int>> = emptyList(),
    )

    /** P5-08b (D383): which title a companion slot was painted for, and its rig template (the private slot map stays in the pack). */
    @Serializable
    data class PackCompanion(val item: Long, val plan: String)

    @Serializable
    data class Manifest(
        val format: Int, val kind: String, val route: String, val set: String, val tool: Int = 1, val pictures: List<Picture>,
        /** Wardrobe packs (D382): SHA-256 of the hero description the looks were painted from (binds them to that hero). */
        val hero: String = "",
        /** Companion packs (D383): slot (`c1`..) -> the title and rig template it was painted for. */
        val companions: Map<String, PackCompanion> = emptyMap(),
    )

    /** The rig templates a companion picture may be painted for (`BodyPlan` names). */
    val PLANS = setOf("QUAD", "BIRD")

    /**
     * D382 (paid picture import): the exact owner-approved set, pinned. Slot -> SHA-256 of the paid lab output it was cut
     * from (D204 wardrobe, D330 boss stage 1, D332 boss stage 2 repaint, D331 companions; = the run's provenance and
     * journal hash). A real pack holds exactly the slots of its set, each from exactly this paid file; nothing else is
     * ever imported. (Hashes of the paid files only: no picture or title is in this public file.)
     */
    val APPROVED: Map<String, String> = mapOf(
        "wardrobe-base" to "d59e224852883c82ed11c20902fbe4985cfd585b3244af8c46b04e1da87de704",
        "wardrobe-w4" to "bb4f5090028e181efc065d3928f91f421b5aa84585464ac352c028b2560650bd",
        "wardrobe-a2" to "8d255f592a16a4acc994ca2edc5197acb48300cff8b0eb4e511851a33e11d92f",
        "boss-chorus-gryphon-1" to "f0a0590a0f0c51d12789093290f40fb3abf7590f2f5e2423529a03535e1c2c7d",
        "boss-chorus-gryphon-2" to "456d8d47760ee34c99491ba7b3d0777a580672e42aeb8038641077862b42d0e5",
        "boss-brushstroke-kitsune-1" to "ec4d06786a091fa9aa93b30ad2e91e9e10318a9da1e323d391fd8ac65d3b72a7",
        "boss-brushstroke-kitsune-2" to "19c5beb660b50e6e5092f755cc3558e145a4ca692be763ef27832d35830af5bc",
        "boss-page-revenant-1" to "93b419b9b418fdb1a2dcff7be50124e99472344078d1e6a833f514aacd4ba195",
        "boss-page-revenant-2" to "f8cc339a129efab7037830b8fe32d8614c96e0f5e674e23ba3f8c6c57bbdcbf8",
        "boss-save-point-warden-1" to "d540a69c408b6da7b91ac699816703e6e58f71ea8dc521f31c0dd81e5f8bd9da",
        "boss-save-point-warden-2" to "906db92878b6f1582f683e2f8ce9afab36e5e66ffaa800f52ab5358695a3b03a",
        "boss-pixel-behemoth-1" to "6ca62a1dd89f8e304c47d978d05048892c52bf2be225f59ef1f83dd2da4a7c37",
        "boss-pixel-behemoth-2" to "18f91ee785218563344c24df9a429c880aae6d2a6d832dbd79596d093a77fcf0",
        "boss-season-basilisk-1" to "5991514c001c7a85ce15e0c55e127466f5763e18b067a1cd8d5bf510a61e0e64",
        "boss-season-basilisk-2" to "3e39bc24105e05d010caf3b0a5dc6e47d99125977ccaa1fe01fc48a01a71abdd",
        "companion-c1-look" to "d0f0d2a34427a665796ad4fe92fac3ec52aee2f1b89321862bde3196e3719c97",
        "companion-c1-form1" to "a093bf8edca608da956ce10c42397711f33873e3ae74bfe8f9d689805b2d686a",
        "companion-c1-form2" to "933b5c5a378de0565a9b54636066650600fbc8f1ac2eea820e8c4477f395392f",
        "companion-c1-form3" to "483f6807c34367d241a2bfc625495a1c0c9150fa5531d282dd0b3ec6f9fd9d55",
        "companion-c1-form4" to "b5e4e72ed592da920aa038df65192146b904930e8c400379c636c2486eaaab11",
        "companion-c2-look" to "6183c9add56846153ac5a670abfea922dce8007862abe86473e95635bdb1239d",
        "companion-c2-form1" to "f8006d80163633d67abef49f52f12628f5ef6e973fc406a6edd7eba57a93d83f",
        "companion-c2-form2" to "aa1765d26006800e598118612cb9b9bfa0a5cfaf8c97834df8e1413ac31dc2d3",
        "companion-c2-form3" to "ac15f25a4b1ddf91544e12b2ab4f9ebee3daf3f763dafabec9f89180c93e8e7c",
        "companion-c2-form4" to "9dd96c76cad503a87e56001facab1b0f6eb866e4c259cb2b0f0069de1ea374e3",
        "companion-c3-look" to "3f181445d1203d04e58714e85f9ad150f8c4c7cecc881be8dbf385158b4b045e",
        "companion-c3-form1" to "150cf5c228186945a92fd054bfa376d87f4256a00a5a35f57b9c80f895480a56",
        "companion-c3-form2" to "3c94c9f656a2f7f28d5da99c8e9f692c8524055a54d48c3a58cc076e01e26dd5",
        "companion-c3-form3" to "62c3877a37931f7022dfacd70126b14d61860ac8f669b8cc3261d38fbde93f38",
        "companion-c3-form4" to "691362056f4ec7df932d0eb7d5bf503aebead55210d7b28f5ef6f694d2400afe",
        "companion-c4-look" to "2f2d7da98b9c5eaa13091ddd8847da90b5b465b485fdc8c22d893c9b72c43e20",
        "companion-c4-form1" to "fd98f297a5c1818c877f03a6f8ee87fc3eb14327c2a7aa40e0b934e97129cc25",
        "companion-c4-form2" to "15d316d0363ade24a23239a0db7c755feda963218b9c6e0bea6c5257be93fc95",
        "companion-c4-form3" to "34a5be4bf5043992c37d05f2be7356a3e84dd52e5ad3204131c896ec5eb3e736",
        "companion-c4-form4" to "b124b6fa40f0a43caa97257406e1f00a4737a7df31ffa14ef979b2464b37389b",
        "companion-c5-look" to "0705f65712f898f313e238a10e024571e40a0b761bbca3d93de57617f5ac5e61",
        "companion-c5-form1" to "29b379be4f7fb1627a75c746a49c3d59a254840d8876a9e8241a45be12802b9e",
        "companion-c5-form2" to "2a110948ca0dc7e6cbae36217fb9964ba5340c71fcee3a9d882e2eb1951801a9",
        "companion-c5-form3" to "3f6ad1d9195a21fb3630d12861118cf6ed69d22d673cbc1e8641392b4c916cf7",
        "companion-c5-form4" to "b45a050a2d6dccdd8494cd70dfa2703da360511f9a3b2b1713510afdb57cd802",
        "companion-c6-look" to "713fbc699baf9ecc604f9d214e18e74cb60f553ab4a75ed888b8900333cb6035",
        "companion-c6-form1" to "07ced86eab3d5c522d8d278ce40fefe5aa031c10de5c542c7ddf20f7e3a4f216",
        "companion-c6-form2" to "095eb4f17d114def136f23505802bb7106ca38cc86dcbf24a877b6a5f5020a86",
        "companion-c6-form3" to "49ebfaf6a2065c2d74a3fc2363fb51709aff1888c8ddd463e965b77d53557d14",
        "companion-c6-form4" to "176129f0803aab2bab0d1191262fb30b13814f908044920c10a2d5d406a0ca0a",
    )

    /** Which set a slot belongs to, or null for an unknown slot. */
    fun setOf(slot: String): String? = when {
        WARDROBE.matches(slot) -> "wardrobe"
        BOSS.matches(slot) -> "boss"
        COMPANION.matches(slot) -> "companion"
        else -> null
    }

    /** A boss slot's creature (slug, e.g. "save-point-warden") and stage (1 or 2), or null. */
    fun boss(slot: String): Pair<String, Int>? = BOSS.matchEntire(slot)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

    /** A companion slot's id (c1..c9) and picture ("look" or "form1".."form4"), or null. */
    fun companion(slot: String): Pair<String, String>? = COMPANION.matchEntire(slot)?.let { it.groupValues[1] to it.groupValues[2] }

    /** The pack's bosses (creature slug -> both stage slots), companions (id -> look then forms), in a stable order. */
    fun bosses(m: Manifest): Map<String, List<String>> = m.pictures.mapNotNull { p -> boss(p.slot)?.let { it.first to p.slot } }
        .groupBy({ it.first }, { it.second }).toSortedMap().mapValues { (_, v) -> v.sortedBy { boss(it)!!.second } }

    fun companions(m: Manifest): Map<String, List<String>> = m.pictures.mapNotNull { p -> companion(p.slot)?.let { it.first to p.slot } }
        .groupBy({ it.first }, { it.second }).toSortedMap().mapValues { (_, v) -> v.sortedBy { s -> companion(s)!!.second.let { if (it == "look") "0" else it } } }

    /**
     * What is wrong with a manifest, or null. Real packs (route [ROUTE]) hold one set and are whole: each boss has both
     * stages, each companion its look and four piece sheets. Every picture is a PNG cut-out with its source's paid hash.
     */
    fun problem(m: Manifest, allowSynthetic: Boolean = false): String? {
        val slots = m.pictures.map { it.slot }
        val real = m.route == ROUTE
        return when {
            m.format != FORMAT || m.kind != KIND -> "This picture pack is from a newer or other app version."
            !real && !(allowSynthetic && m.route == SYNTHETIC) -> "This picture pack comes from an unknown picture route."
            real && m.set !in SETS -> "This picture pack holds an unknown set."
            m.pictures.isEmpty() || m.pictures.size >= MAX_FILES -> "This picture pack is empty or too large."
            slots.distinct().size != slots.size || m.pictures.map { it.file }.distinct().size != slots.size -> "This picture pack is damaged (a picture is in it twice)."
            m.pictures.any { setOf(it.slot) == null || (real && setOf(it.slot) != m.set) } -> "This picture pack holds a picture of an unknown kind."
            m.pictures.any { p ->
                p.file != "${p.slot}.png" || !FILE.matches(p.file) || !HEX.matches(p.sha256) || p.bytes <= 0 || p.bytes > MAX_PICTURE ||
                    p.width !in 1..com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE || p.height !in 1..com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE ||
                    p.mime != "image/png" || !HEX.matches(p.source.sha256) || p.source.profile !in setOf("grey", "green") || p.source.key.isBlank() || p.source.variant.isBlank()
            } -> "This picture pack is damaged (a picture's details are wrong)."
            m.pictures.any { p ->
                val sheet = companion(p.slot)?.second?.startsWith("form") == true
                (sheet && p.pieces.isEmpty()) || (!sheet && p.pieces.isNotEmpty()) || p.pieces.size > 12 ||
                    p.pieces.any { b -> b.size != 4 || b[0] < 0 || b[1] < 0 || b[2] <= 0 || b[3] <= 0 || b[0] + b[2] > p.width || b[1] + b[3] > p.height }
            } -> "This picture pack is damaged (a piece sheet's pieces are wrong)."
            bosses(m).values.any { it.size != 2 } -> "This picture pack is missing a boss stage."
            real && companions(m).values.any { it.size != 5 } -> "This picture pack is missing a companion picture."
            // D382: a real pack is exactly its set's approved pictures, each cut from exactly the paid file.
            real && slots.toSet() != APPROVED.keys.filter { setOf(it) == m.set }.toSet() -> "This picture pack doesn't hold the approved pictures."
            real && m.pictures.any { APPROVED[it.slot] != it.source.sha256 } -> "A picture in this pack isn't one of the approved paid pictures."
            real && m.set == "wardrobe" && !HEX.matches(m.hero) -> "This picture pack doesn't say which hero it was painted for."
            real && m.set != "wardrobe" && m.hero.isNotEmpty() -> "This picture pack is damaged (a hero for the wrong set)."
            m.companions.keys != companions(m).keys && (real || m.companions.isNotEmpty()) -> "This picture pack doesn't say which title each companion is for."
            m.companions.values.any { it.item <= 0 || it.plan !in PLANS } || m.companions.values.map { it.item }.distinct().size != m.companions.size ->
                "This picture pack is damaged (a companion's title is wrong)."
            else -> null
        }
    }

    /** A checked pack, kept as its file: the manifest, plus [bytes] to read one picture again (re-checked). */
    class Pack(val file: File, val manifest: Manifest) {
        fun picture(slot: String) = manifest.pictures.first { it.slot == slot }
        /** The picture's bytes, read again from the pack file and checked against the manifest (never trusted twice). */
        fun bytes(slot: String): ByteArray {
            val p = picture(slot)
            val b = ZipFile(file).use { z -> z.getEntry(p.file)?.let { e -> readBounded(z, e, p.bytes) } } ?: throw IOException("A picture is missing.")
            if (b.size.toLong() != p.bytes || HeroPack.sha256(b) != p.sha256) throw IOException("A picture changed since the check (${p.slot}).")
            return b
        }
    }

    private fun readBounded(z: ZipFile, e: java.util.zip.ZipEntry, max: Long): ByteArray = z.getInputStream(e).use { i ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("A picture in this pack is larger than it says.")
        }
        out.toByteArray()
    }

    /**
     * Reads and checks the pack in [file]; throws [IOException] with a plain reason. Never writes anything.
     * Every picture: exact length and SHA-256, PNG header size, whole-picture decode (chunks, CRCs, data length), an alpha
     * channel (D318: always a cut-out), and [decodes] (the phone: a real decode with see-through corners) answers true.
     */
    fun read(file: File, allowSynthetic: Boolean = false, decodes: (ByteArray, Picture) -> Boolean = { _, _ -> true }): Pack {
        if (file.length() > MAX_TOTAL) throw IOException("This picture pack is too large.")
        val zip = runCatching { ZipFile(file) }.getOrElse { throw IOException("This isn't a picture pack (not a zip file).") }
        zip.use { z ->
            val names = z.entries().toList()
            if (names.size > MAX_FILES) throw IOException("This picture pack has too many files.")
            if (names.any { it.isDirectory || (it.name != "manifest.json" && !FILE.matches(it.name)) }) throw IOException("This isn't a picture pack (unexpected file in it).")
            if (names.map { it.name }.distinct().size != names.size) throw IOException("This picture pack is damaged (a file is in it twice).")
            val me = z.getEntry("manifest.json") ?: throw IOException("This isn't a picture pack (no manifest).")
            val m = runCatching { json.decodeFromString(Manifest.serializer(), String(readBounded(z, me, 1024L * 1024), Charsets.UTF_8)) }.getOrNull()
                ?: throw IOException("This isn't a picture pack (no readable manifest).")
            problem(m, allowSynthetic)?.let { throw IOException(it) }
            if (names.any { e -> e.name != "manifest.json" && m.pictures.none { it.file == e.name } }) throw IOException("This picture pack has an unexpected file in it.")
            var total = 0L
            for (p in m.pictures) {
                val e = z.getEntry(p.file) ?: throw IOException("This picture pack is missing a picture (${p.slot}).")
                val b = readBounded(z, e, p.bytes)
                total += b.size
                if (total > MAX_TOTAL) throw IOException("This picture pack is too large.")
                val head = com.hobbies.tracker.pictures.ImageHeader.read(b.copyOfRange(0, minOf(b.size, 64)))
                if (b.size.toLong() != p.bytes || HeroPack.sha256(b) != p.sha256 || HeroPack.mimeOf(b) != "image/png" ||
                    head == null || head.mime != p.mime || head.width != p.width || head.height != p.height)
                    throw IOException("A picture in this pack doesn't match its check (${p.slot}).")
                if (HeroPack.decodeProblem(b, p.mime) != null) throw IOException("A picture in this pack is damaged and can't be shown (${p.slot}).")
                if (!HeroPack.hasAlpha(b)) throw IOException("A picture in this pack isn't cut out: it would show in a box (${p.slot}). Build the pack again.")
                if (!runCatching { decodes(b, p) }.getOrDefault(false)) throw IOException("A picture in this pack is damaged or not cut out cleanly (${p.slot}). Build the pack again.")
            }
            return Pack(file, m)
        }
    }
}

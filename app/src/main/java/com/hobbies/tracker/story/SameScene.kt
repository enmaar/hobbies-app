package com.hobbies.tracker.story

import com.hobbies.tracker.data.Ids
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * P6-02a same-scene reader prototype (G14, D516–D518), **Hobbies Test only**: the same synthetic scene (scene M1 of
 * `master-kit/content/story/SAMPLE_STORY.md`, the made-up Lantern Road) read as a novel page and as vertical manhwa
 * panels (D251) in the real readers, with the six panels the owner already paid for under D515. No new spending.
 *
 * - [build]: an in-memory story with one readable chapter through the real rules and the spoiler wall: the prose as the
 *   novel, the D241 panel script (captions and spoken lines from the scene's panel script) as the manga. Never story.db.
 * - [read]: the pack check. A pack (`scripts/story-sample-pack.py`, built on a private machine; the pictures never enter
 *   this public repository) is a zip of `manifest.json` + six PNG panels. Every panel's bytes must hash to the pinned
 *   value of its place ([APPROVED] = the exact paid files, checked against their lab journal by the script; [FIXTURE] =
 *   the tiny made-up pack of the smoke run), so no other picture can enter. Pure JVM, unit-tested.
 */
object SameScene {
    const val FORMAT = 1
    const val KIND = "hobbies-story-sample"
    const val SCENE = "M1"
    const val STYLE = "manhwa"
    const val ROUTE = "lab-p6-02a"
    const val SYNTHETIC = "synthetic"
    const val PANELS = 6
    const val MAX_PICTURE = 12L * 1024 * 1024
    const val MAX_TOTAL = 48L * 1024 * 1024
    const val MAX_SIDE = 4096

    /** SHA-256 of the six vertical-manhwa panels (lab run 49821761652, variant p6-02a-1; journal hash = file hash). */
    val APPROVED = listOf(
        "021b2363211d1aa29bd657b50c09f4e511bcf0ed6a2e2969d49caf70207e1b50",
        "f6cc51baa2efa08be7bd8d85b6bc3513cd13b1b1e366700487cd873e54a75ae8",
        "8ac6dc689417270f577dc7c2869629d597c226651868aff52aa1d98c2b031e77",
        "4f5453abd8e729553019fa8ba77951c2c8a6829a9b6e0a9cc54bbabfaf98afbe",
        "d54d0e01d42ddeb3913d93b212bdc56ec5c625a387d1ce42495a4aa6d871c3f1",
        "e2da0a71a04a157000451b027e318362e462cda2edb26e370fecfcd0b1d1d869",
    )

    /** SHA-256 of the made-up fixture panels (`scripts/story-sample-pack.py --fixture`, Hobbies Test asset). */
    val FIXTURE = listOf(
        "88d620d13f01a0ff7730a8e95b62073ab351e55ddd9170808550864b944f51bb",
        "a7a7e6b1aaa889b94ecc2dcb77074f88f0aa16dc78ebf2414d3a7287b7608985",
        "886db59496b0ea816e021e0c66cba2661c9f5e7ceb66b96fa9b712ccc5eea68b",
        "50ae9f669c34228ecfc848da7f421a889eec9773905409994aa716b705a30f49",
        "f7a056eba19e5a1cd25b75260e406d460ec57eeb1262ea3fe91c967366da4554",
        "f4a452955a03c236cab6d8a42c6b02785d28d6bfd75770d9208290089571085d",
    )

    /** The Hobbies Test asset holding the fixture pack. */
    const val FIXTURE_ASSET = "lab/p6-02a/story-sample-fixture.zip"

    private fun id(kind: String, n: Int) = kind + "_" + "6a" + "0".repeat(27) + "a%02x".format(n)
    /** The chapter's node id and its six picture ids (opaque, minted-format, fixed so a second load finds the same pictures). */
    val NODE = id(StoryRules.NODE, 1)
    val ART: List<String> = (1..PANELS).map { id(StoryRules.ASSET, it) }

    /** Short picture descriptions TalkBack reads with each panel (no names the wall hides; the scene is fully readable). */
    val ALT = listOf(
        "A long road of lanterns at night; one is dying above a small traveller.",
        "The dead lantern's cold glass; a small fox-like kit peeks from the pack.",
        "An old toll-woman at a crossroads fire; the traveller kneels opposite.",
        "Close on the toll-woman's sharp eye.",
        "The traveller's firelit face; the kit's ears flat.",
        "The road splits: a stone bridge to the left, a dark river path to the right.",
    )

    /** Scene M1's prose (the novel page), word for word from the sample story. */
    val PROSE = """
        The ninth lantern on the road died while Ilse was still looking at it.

        It did not gutter. It did not flicker. One moment it was burning, a small brave flame in a cage of black iron; the next it was a cold glass eye, and the dark came in around it like water closing over a stone. Somewhere behind her, back toward the villages, a dog stopped barking.

        "Nine," said the toll-woman at the crossroads. She did not look up from her fire. "Last winter it was two. The winter before, none."

        Ilse set her pack down. Cinder, small enough still to ride on it, pressed his nose against her neck and did not make a sound. He had learned, in the weeks since she found him half-frozen under a cart, that some silences were safer.

        "Who tends them?"

        "No one, now. The road tends itself, or it did." The toll-woman finally raised her eyes: one clouded, one sharp. "You want to know why they go out. Everyone who stops here wants to know. Most of them go on to the river and ask the old man at the ford, and most of them come back. Some of them take the bridge instead, because it is faster. Those, I do not see again."

        "Is that a warning?"

        "It is a toll. I have told you something true. That is the price of the road, girl: truths, coming and going." She turned back to her fire. "Bridge or ford. Choose before the tenth goes out."

        Behind them, far down the road, the tenth lantern was already burning low.
    """.trimIndent()

    /** Scene M1's panel script (D241) with the six pictures in order; captions and lines from the sample's panel table. */
    fun script(): List<Panel> {
        val sample = MockWriter.SAMPLES.getValue(SCENE)
        require(sample.panels.size == PANELS)
        return sample.panels.mapIndexed { i, p ->
            Panel(
                asset = ART[i], alt = ALT[i], caption = p.caption,
                lines = p.lines.map { (who, text) -> PanelLine(if (who.equals("Ilse", ignoreCase = true)) "hero" else who, text) },
            )
        }
    }

    /** The in-memory story: one readable main-story chapter (prose + panel script), through the real rules. */
    fun build(now: Long): StoryState {
        var s = StoryRules.activate(StoryState(), now - 10_000)
        s = StoryRules.ensureArc(s, StoryRules.MAIN)
        s = StoryRules.plan(s, Node(NODE, StoryRules.MAIN, 1, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1))
        s = StoryRules.prepare(s, NODE, PROSE, ART)
        val script = script()
        s = s.copy(nodes = s.nodes.map { if (it.id == NODE) it.copy(panels = script) else it })
        val ent = Entitlement(Ids.derived(StoryRules.ENT, "samescene", 1), "samescene", StoryRules.MAIN, StoryRules.PANELS, now - 5_000, StoryRules.OWED)
        s = s.copy(ents = s.ents + ent).sorted()
        return StoryRules.unlock(s, ent.id, NODE, now - 4_000)
    }

    // ------------------------------------------------------------------ the pack

    @Serializable
    data class Entry(val n: Int, val file: String, val sha256: String, val bytes: Long, val width: Int, val height: Int)

    @Serializable
    data class Manifest(val format: Int, val kind: String, val route: String, val scene: String, val style: String, val panels: List<Entry>)

    /** One checked panel: its place (1..6), the bytes and their facts. */
    class Checked(val n: Int, val sha256: String, val width: Int, val height: Int, val bytes: ByteArray)

    private val json = Json { ignoreUnknownKeys = false }
    private val FILE = Regex("^p[1-6]\\.png$")
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /**
     * Reads and checks a pack file. [allowFixture] = the made-up fixture is accepted too (only for the Hobbies Test asset).
     * Throws [IOException] with a calm message on anything unexpected; nothing is kept here.
     */
    fun read(zip: File, allowFixture: Boolean): List<Checked> {
        if (!zip.isFile || zip.length() > MAX_TOTAL) throw IOException("This sample file is too large or missing.")
        ZipFile(zip).use { z ->
            val names = z.entries().asSequence().map { it.name }.toList()
            if (names.size != PANELS + 1 || names.toSet().size != names.size || "manifest.json" !in names || names.any { it != "manifest.json" && !FILE.matches(it) })
                throw IOException("This isn't a story sample file.")
            val mEntry = z.getEntry("manifest.json")
            if (mEntry.size !in 1..64_000) throw IOException("This isn't a story sample file.")
            val m = try { json.decodeFromString(Manifest.serializer(), z.getInputStream(mEntry).use { String(readBounded(it, 64_000), Charsets.UTF_8) }) }
                catch (e: Exception) { throw IOException("This isn't a story sample file.") }
            if (m.format != FORMAT || m.kind != KIND || m.scene != SCENE || m.style != STYLE) throw IOException("This isn't the manga sample file.")
            val pinned = when {
                m.route == ROUTE -> APPROVED
                m.route == SYNTHETIC && allowFixture -> FIXTURE
                else -> throw IOException("This sample file isn't an approved one.")
            }
            if (m.panels.map { it.n } != (1..PANELS).toList()) throw IOException("This sample file isn't complete.")
            var total = 0L
            return m.panels.map { e ->
                if (e.file != "p${e.n}.png") throw IOException("This sample file isn't complete.")
                val entry = z.getEntry(e.file) ?: throw IOException("This sample file isn't complete.")
                if (e.bytes !in 1..MAX_PICTURE || entry.size != e.bytes) throw IOException("A picture in this sample file is the wrong size.")
                if (e.width !in 1..MAX_SIDE || e.height !in 1..MAX_SIDE) throw IOException("A picture in this sample file is the wrong size.")
                total += e.bytes
                if (total > MAX_TOTAL) throw IOException("This sample file is too large.")
                val b = z.getInputStream(entry).use { readBounded(it, e.bytes) }
                val sha = sha256(b)
                if (b.size.toLong() != e.bytes || sha != e.sha256 || sha != pinned[e.n - 1]) throw IOException("A picture in this sample file isn't the approved one.")
                if (b.size < PNG.size || !PNG.indices.all { b[it] == PNG[it] }) throw IOException("A picture in this sample file isn't a PNG.")
                Checked(e.n, sha, e.width, e.height, b)
            }
        }
    }

    private fun readBounded(i: java.io.InputStream, max: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw IOException("A picture in this sample file is the wrong size.")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

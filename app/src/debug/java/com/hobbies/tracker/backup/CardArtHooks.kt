package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.generation.CardArt
import com.hobbies.tracker.generation.HeroPack
import com.hobbies.tracker.pictures.ImageHeader
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * D565–D567 sticker card pictures (Hobbies Test only). A made-up card pack is built on the phone from the app's own sticker
 * pictures (no painted card leaves the owner's files) and goes through the real import. Comma-separated commands, then
 * KEY=value lines; never prints card names.
 *   reset      : forgets the kept card pictures (list, folder, journal).
 *   import     : imports a made-up pack of 3 cards: the cabinet's first, then other owned cards, then any stickers: IMPORT, ERROR.
 *   tampered   : the same pack with the last picture's last byte changed: refused, nothing kept (ERROR, KEPT).
 *   fault:<p>  : the next import fails at point <p> (`keep:0`..`keep:2`, `index`), as a full disk or a killed app would.
 *   get        : only the lines below.
 * Always printed last: KEPT (cards kept), FAILAT (a fault still armed), OWNED_SHOWN (owned cards that show a painted picture), JOURNAL (an import left open),
 * DIR_FILES (pictures in the folder), DRAWN (painted cards drawn on screen since start).
 */
object CardArtHooks {
    private val json = Json { encodeDefaults = true }

    fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "reset" -> CardArt.resetForTest(app)
            cmd == "import" || cmd == "tampered" -> {
                val pack = build(app, tamper = cmd == "tampered")
                val r = CardArt.import(app) { pack.inputStream() }
                pack.delete()
                line("IMPORT", r.ok); line("ERROR", if (r.ok) "none" else r.message)
            }
            cmd.startsWith("fault:") -> CardArt.failAtForTest = cmd.removePrefix("fault:")
            cmd == "get" -> {}
            else -> line("UNKNOWN", cmd)
        }
        CardArt.load(app, force = true)
        val base = app.filesDir
        val kept = CardArt.files.value
        val owned = app.rpgStore.state.value.stickers.filterValues { it > 0 }.keys
        line("KEPT", kept.size)
        line("FAILAT", CardArt.failAtForTest ?: "none")
        line("OWNED_SHOWN", kept.keys.count { it in owned })
        line("JOURNAL", CardArt.journalFile(base).exists())
        line("DIR_FILES", CardArt.dir(base).listFiles()?.count { it.name.endsWith(".webp") } ?: 0)
        line("DRAWN", CardArt.drawnForTest)
    }

    /** A made-up pack (route `synthetic`): the stickers' own WebP pictures stand in for painted cards. */
    private fun build(app: Context, tamper: Boolean): File {
        // The cabinet's cards first (they sit right under the card book's header, so the smoke can see them drawn), then
        // other owned cards, then any built-in stickers: always three cards.
        val st = app.rpgStore.state.value
        val owned = st.stickers.filterValues { it > 0 }.keys
        val all = Stickers.all.filter { it.set != null && it.asset != null }
        val byId = all.associateBy { it.id }
        val pick = (st.cards.fav.mapNotNull { byId[it] } + all.filter { it.id in owned }.sortedBy { it.id } + all).distinctBy { it.id }.take(3)
        val files = mutableMapOf<String, ByteArray>()
        val cards = pick.mapIndexed { n, s ->
            val b = app.assets.open(s.asset!!).use { it.readBytes() }
            val h = ImageHeader.read(b.copyOfRange(0, 64))!!
            val name = "c%03d.webp".format(n)
            files[name] = if (tamper && n == pick.size - 1) b.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() } else b
            CardArt.Card(s.id, s.asset!!, s.rarity.name, name, HeroPack.sha256(b), b.size.toLong(), h.width, h.height, "image/webp",
                CardArt.Source("synthetic", "0", "k-$n", "", "%064x".format(n + 1)))
        }
        val m = CardArt.Manifest(CardArt.FORMAT, CardArt.KIND, CardArt.SYNTHETIC, "", cards)
        val f = File(app.cacheDir, "cardart-hook-pack.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("manifest.json")); z.write(json.encodeToString(CardArt.Manifest.serializer(), m).toByteArray()); z.closeEntry()
            for ((n, b) in files) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return f
    }
}

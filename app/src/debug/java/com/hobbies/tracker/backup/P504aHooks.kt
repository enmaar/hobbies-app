package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.generation.HeroPack
import com.hobbies.tracker.generation.IdentityJobs
import com.hobbies.tracker.rpg.HeroIdentity
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityAnchor
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * P5-04a (D191–D195), Hobbies Test only: the hero creator on the real hero, queue (mock gateway), library, anchor and
 * backup. KEY=value lines; prints no description text. Commands, comma-separated, in order:
 *   fault:anchor the next anchor write fails (closeout F02: the change must then be refused, nothing saved)
 *   reset        TEST ONLY: the hero without an identity, the anchor removed (a repeatable start)
 *   fault:copy   the next first-identity safety copy fails (fail closed: no id is made)
 *   start        the creator's start (draft; mints the id once): START=<result>
 *   edit         made-up words + personality (synthetic, never the owner's): EDIT=<result>
 *   make         "Make pictures" / "Try again": MAKE=<result>
 *   pump         the queue runs again and READY pictures are attached (nothing is asked again)
 *   choose       picks the first candidate of the current round (then the sheet is asked): CHOOSE=<result>
 *   approve      "Use this hero": APPROVE=<result>
 *   show:class / show:<v>   the shown pointer: SHOW=<result>
 *   cancel       cancels the open draft: CANCEL=<result>
 *   oldbackup    a real backup now, kept as "the save from before the hero"
 *   restoreold   restores that backup through the real restore engine: RESTORE
 *   bring        "Bring back your hero": BRING=<result>
 *   backup       a real backup now: FILE_VERSION, FILE_SAME (identity), OLDER_APP_REFUSES (format 19)
 *   touch        empties the identity locally (the restore must bring it back)
 *   restore      restores the newest backup: RESTORE, RESTORED_SAME
 *   merge        P7-04a: an online copy WITHOUT the identity replaces the hero (replaceFromCloud; the old merge path is
 *                retired): MERGE_KEEPS (the identity stays)
 *   pack / pack:bad   P5-04b: imports a synthetic hero pack (bad = one picture changed, must be refused): PACK=ok|<reason>
 *   pack:damaged      closeout F04: one picture whose data can't be decoded, its checksum MATCHING (must be refused)
 *   pack:stop-reserve / pack:stop-register   closeout F02: the import stops right after its reservation / first picture
 *   pack:replace-mid  closeout F02: a hero replacement (the restore guard's generation) runs right after the reservation
 *   anchor:garbage    P5-04b: makes the anchor unreadable (the next change sets it aside and carries its numbers over)
 *   recover / recover:other   the real online replacement (replaceFromCloud) with no identity / another hero id: RECOVER, RECOVER_KEEPS
 * Always printed last: HID, VERSIONS, STATES, SHOWN, ROUND, CANDS, SHEET, JOBS (this hero's queue jobs), KEYS (distinct
 * logical keys), CLASS, LOOKS, FAV, GOLD, CLAIMS, AUDIT, SAFETY_N, ANCHOR, CLOUD_TEXT, CLOUD_BYTES, OTHER, FIGURE.
 */
object P504aHooks {
    private var mark: HeroIdentity? = null
    private fun oldFile(app: android.content.Context): File? = File(app.cacheDir, "p504a-old.json").takeIf { it.exists() }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        fun tok() = store.identityToken()
        fun ver() = Identity.open(store.state.value.identity) ?: store.state.value.identity.versions.lastOrNull()
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "reset" -> {
                store.identityCopyFor = null
                store.updateForTest { it.copy(identity = HeroIdentity()) }
                IdentityAnchor.file(app.filesDir).delete()
                IdentityAnchor.setAside(app.filesDir).forEach { it.delete() } // review N4/N5: a clean start on a used device
            }
            cmd == "fault:copy" -> store.failNextIdentityCopyForTest = true
            cmd == "fault:anchor" -> com.hobbies.tracker.rpg.IdentityAnchor.failNextKeepForTest = true
            cmd == "start" -> line("START", HeroCreator.start(app, tok()))
            cmd == "edit" -> line("EDIT", ver()?.let { HeroCreator.edit(app, tok(), it.v, "A tall traveller with a green cloak, short dark hair and a calm smile.", "calm", "mentor", null) })
            cmd == "make" -> line("MAKE", ver()?.let { HeroCreator.makeCandidates(app, tok(), it.v) })
            cmd == "pump" -> line("PUMP", ver()?.let { HeroCreator.pump(app, tok(), it.v) })
            cmd == "choose" -> line("CHOOSE", ver()?.let { v -> v.candidates.filter { it.round == v.round }.minByOrNull { it.slot }?.let { HeroCreator.choose(app, tok(), v.v, it.assetId) } })
            cmd == "approve" -> line("APPROVE", ver()?.let { HeroCreator.approve(app, tok(), it.v) })
            cmd == "cancel" -> line("CANCEL", Identity.open(store.state.value.identity)?.let { HeroCreator.cancel(app, tok(), it.v) })
            cmd.startsWith("show:") -> line("SHOW", HeroCreator.show(app, tok(), cmd.removePrefix("show:").toIntOrNull()))
            cmd == "oldbackup" -> { line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed"); newest()?.let { f -> f.copyTo(File(app.cacheDir, "p504a-old.json"), overwrite = true) } }
            cmd == "restoreold" -> {
                val i = oldFile(app)?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
            }
            cmd == "bring" -> line("BRING", HeroCreator.bringBack(app, tok()))
            cmd == "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                mark = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }?.identity
                line("FILE_SAME", mark != null && mark == store.state.value.identity)
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 19) !is Inspection.Ok }.getOrDefault(false))
            }
            cmd == "touch" -> store.updateForTest { it.copy(identity = HeroIdentity()) }
            cmd == "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && store.state.value.identity == mark)
            }
            cmd == "merge" -> {
                val before = store.state.value.identity
                val o = store.cloudJson() as JsonObject
                // P7-04a (D532): the only way an online hero arrives is the contract's replace.
                val ok = store.replaceFromCloud(JsonObject(o - "identity"))
                line("MERGE_KEEPS", ok && store.state.value.identity == before)
            }
            cmd == "recover" || cmd == "recover:other" -> {
                val before = store.state.value.identity
                val o = store.cloudJson() as JsonObject
                val e = if (cmd == "recover") JsonObject(o - "identity")
                    else JsonObject(o + ("identity" to JsonObject(mapOf("id" to JsonPrimitive("hid_" + "0".repeat(31) + "1")))))
                line("RECOVER", store.replaceFromCloud(e))
                line("RECOVER_KEEPS", store.state.value.identity.copy(otherOnline = null) == before.copy(otherOnline = null))
            }
            // P5-04b: a synthetic hero pack (made-up words, generated plain pictures) through the real import.
            cmd == "pack" || cmd == "pack:bad" || cmd == "pack:damaged" -> line("PACK", HeroCreator.importPack(app, tok()) {
                java.io.ByteArrayInputStream(syntheticPack(cmd == "pack:bad", cmd == "pack:damaged")) } ?: "ok")
            cmd == "pack:replace-mid" -> {
                HeroCreator.afterReserveForTest = { RpgStore.markGuard.replacing { } }
                line("PACK", HeroCreator.importPack(app, tok()) { java.io.ByteArrayInputStream(syntheticPack(false)) } ?: "ok")
                HeroCreator.afterReserveForTest = null
            }
            cmd == "pack:stop-reserve" || cmd == "pack:stop-register" -> {
                if (cmd == "pack:stop-reserve") HeroCreator.failAfterReserveForTest = true else HeroCreator.failAfterRegisterForTest = true
                line("PACK", HeroCreator.importPack(app, tok()) { java.io.ByteArrayInputStream(syntheticPack(false)) } ?: "ok")
                HeroCreator.failAfterReserveForTest = false; HeroCreator.failAfterRegisterForTest = false
            }
            cmd == "anchor:garbage" -> IdentityAnchor.file(app.filesDir).writeText(IdentityAnchor.file(app.filesDir).takeIf { it.isFile }?.readText()?.replace("\"approved\"", "\"draft\"") ?: "{}")
        }
        val st = store.state.value
        val id = st.identity
        line("ROUTE", (Identity.open(id) ?: id.versions.lastOrNull())?.route ?: "none")
        line("ANCHOR_ASIDE", IdentityAnchor.setAside(app.filesDir).size)
        line("PACK_READY", (Identity.open(id) ?: id.versions.lastOrNull())?.let { v -> (v.candidates + v.sheet).count { p ->
            runCatching { com.hobbies.tracker.pictures.Libraries.get(app).openReady(p.assetId, p.version) != null }.getOrDefault(false) } } ?: 0)
        line("HID", if (id.id.isEmpty()) "none" else if (Identity.ID.matches(id.id)) "ok:" + id.id.takeLast(6) else "bad")
        line("VERSIONS", id.versions.size)
        line("STATES", id.versions.joinToString("|") { it.state }.ifEmpty { "none" })
        line("SHOWN", id.shown ?: "class")
        val v = Identity.open(id) ?: id.versions.lastOrNull()
        line("ROUND", v?.round ?: 0)
        line("V", v?.v ?: 0)
        line("CANDS", v?.candidates?.size ?: 0)
        line("SHEET", v?.sheet?.size ?: 0)
        val jobs = Generation.get(app)?.jobs().orEmpty().filter { id.id.isNotEmpty() && it.targetAsset.startsWith("hero.${id.id}.") }
        line("JOBS", jobs.size)
        line("KEYS", jobs.map { it.requestKey }.toSet().size)
        line("CLASS", st.heroClass)
        line("LOOKS", st.stable.looks.size)
        line("FAV", st.stable.favs.size)
        line("GOLD", st.gold)
        line("CLAIMS", st.claimed.size)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
        line("SAFETY_N", File(app.filesDir, "backups").listFiles()?.filter { it.name.startsWith("before-${RpgStore.IDENTITY_TAG}-") }
            ?.maxOfOrNull { it.name.removePrefix("before-${RpgStore.IDENTITY_TAG}-").removeSuffix(".json").toLongOrNull() ?: 0L } ?: 0L)
        val anchor = HeroCreator.anchor(app)
        line("ANCHOR", anchor?.latest?.let { if (it == id.id) "same" else "other" } ?: "none")
        line("ANCHOR_HEROES", anchor?.heroes?.size ?: 0)
        line("RECOVERABLE", HeroCreator.recoverable(app, st))
        val cloud = store.cloudJson(st).toString()
        line("CLOUD_TEXT", v?.description?.isNotEmpty() == true && cloud.contains("\"identity\"") && cloud.contains(v.description) && cloud.contains("\"heroDescription\""))
        line("CLOUD_BYTES", cloud.contains("base64") || cloud.contains("iVBORw0KGgo"))
        line("OTHER", id.otherOnline != null)
        line("FIGURE", HeroCreator.figure(app, st) != null)
    }

    /** A pack of 8 small real PNGs (look, six sheet pictures, pieces) with made-up words; [bad] changes one picture's bytes. */
    private fun syntheticPack(bad: Boolean, damaged: Boolean = false): ByteArray {
        val slots = listOf("c1") + Identity.SHEET + HeroPack.PIECES
        val pics = slots.mapIndexed { i, slot ->
            val bmp = android.graphics.Bitmap.createBitmap(48, 64, android.graphics.Bitmap.Config.ARGB_8888)
            // D318: character pictures are cut-outs (see-through around the figure); portrait and card may be opaque.
            if (slot in HeroPack.CUTOUT) {
                bmp.eraseColor(android.graphics.Color.TRANSPARENT)
                android.graphics.Canvas(bmp).drawRect(12f, 8f, 36f, 58f, android.graphics.Paint().apply { color = android.graphics.Color.rgb(40 + i * 20, 90, 160 - i * 10) })
            } else bmp.eraseColor(android.graphics.Color.rgb(40 + i * 20, 90, 160 - i * 10))
            val o = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o)
            // Closeout F04: one IDAT byte changed and its chunk CRC fixed, so only a real decode can see the damage.
            val b = o.toByteArray().let { if (damaged && i == 3) brokenInside(it) else it }
            HeroPack.Picture(slot, "$slot.png", HeroPack.sha256(b), b.size.toLong(), 48, 64, "image/png") to b
        }
        val m = HeroPack.Manifest(HeroPack.FORMAT, HeroPack.KIND, HeroPack.ROUTE, "A broad-shouldered wanderer in a blue coat with a silver clasp.", pics.map { it.first })
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("manifest.json")); z.write(kotlinx.serialization.json.Json.encodeToString(HeroPack.Manifest.serializer(), m).toByteArray())
            pics.forEachIndexed { i, (p, b) -> z.putNextEntry(java.util.zip.ZipEntry(p.file)); z.write(if (bad && i == 2) b.copyOf().also { c: ByteArray -> c[c.size - 5] = (c[c.size - 5] + 1).toByte() } else b) }
        }
        return out.toByteArray()
    }

    /** [png] with a byte in the middle of its first IDAT changed and that chunk's CRC recomputed (checksums all valid). */
    private fun brokenInside(png: ByteArray): ByteArray {
        val b = png.copyOf()
        var o = 8
        while (o + 12 <= b.size) {
            val len = java.nio.ByteBuffer.wrap(b, o, 4).int
            if (String(b, o + 4, 4, Charsets.US_ASCII) == "IDAT" && len > 4) {
                val k = o + 8 + len / 2
                b[k] = (b[k].toInt() xor 0x5a).toByte()
                val crc = java.util.zip.CRC32().apply { update(b, o + 4, 4 + len) }.value
                java.nio.ByteBuffer.wrap(b, o + 8 + len, 4).putInt(crc.toInt())
                return b
            }
            o += 12 + len
        }
        error("no IDAT")
    }
}

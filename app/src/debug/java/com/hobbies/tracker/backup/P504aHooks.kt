package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.HeroCreator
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
 *   merge        an online copy WITHOUT the identity arrives through the app's own merge (applyRemote): MERGE_KEEPS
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
                store.applyRemote(JsonObject(o - "identity"))
                line("MERGE_KEEPS", store.state.value.identity == before)
            }
            cmd == "recover" || cmd == "recover:other" -> {
                val before = store.state.value.identity
                val o = store.cloudJson() as JsonObject
                val e = if (cmd == "recover") JsonObject(o - "identity")
                    else JsonObject(o + ("identity" to JsonObject(mapOf("id" to JsonPrimitive("hid_" + "0".repeat(31) + "1")))))
                line("RECOVER", store.replaceFromCloud(e))
                line("RECOVER_KEEPS", store.state.value.identity.copy(otherOnline = null) == before.copy(otherOnline = null))
            }
        }
        val st = store.state.value
        val id = st.identity
        line("HID", if (id.id.isEmpty()) "none" else if (Identity.ID.matches(id.id)) "ok:" + id.id.takeLast(6) else "bad")
        line("VERSIONS", id.versions.size)
        line("STATES", id.versions.joinToString("|") { it.state }.ifEmpty { "none" })
        line("SHOWN", id.shown ?: "class")
        val v = Identity.open(id) ?: id.versions.lastOrNull()
        line("ROUND", v?.round ?: 0)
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
}

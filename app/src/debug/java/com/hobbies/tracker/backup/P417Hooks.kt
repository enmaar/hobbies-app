package com.hobbies.tracker.backup

import android.content.Context
import android.graphics.BitmapFactory
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.generation.GenQueue
import com.hobbies.tracker.generation.GenRequest
import com.hobbies.tracker.generation.GenState
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.MockGenGateway
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.PictureLibrary
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.security.MessageDigest

/**
 * P4-17a (D164, C06 / I01): the Phase 4 vertical slice, Hobbies Test only, on the FREE in-app mock gateway. One synthetic
 * title goes the whole way: a real +1 (the +1 button's path) earns a stable reward id (`drop:<item>:<n>`, booked once in
 * the reward ledger) → that earned entitlement plans one picture job (reservation, budget, a held try) → the picture is
 * validated, stored and verified in the picture library → it opens from the phone's own file (network off) → exact
 * backup and restore → the later generic reveal ([SliceReveal]), which pays nothing. Stale callback: a late answer that
 * arrives while another save is on the phone is never stored into that save; the money already booked is never rewound by
 * a game restore. KEY=value lines. Commands, comma-separated, run in order:
 *   earn              : adds the synthetic title "P4-17 Slice <time>" (manga, 10 chapters, Quick moment, going) and gives
 *                       it +1 (up to three) until its first loot drop is claimed: SLICE_ITEM, ENT, PLUSES.
 *   plan              : plans the slice picture for the earned entitlement (category card, route mock-card); refused when
 *                       the entitlement is not earned in this save (preparation horizon 0): PLAN=ADDED|EXISTING|REVIVED|REFUSED*.
 *   run               : one queue pass (RUN_* counts).
 *   budget_full / budget_back : the mock month's cap just below / well above what the slice picture needs.
 *   script:<step>     : the mock's NEXT send does <step> (ok, timeout, ...).
 *   late              : the held try's late answer arrives at the journal WITH its picture (the reconciler's answer).
 *   other_save:<file> : writes files/p417-other.json = the backup files/<file> as another save (the hero's start time moved
 *                       by 1 ms: another save history; the seed's JSON value is never decoded), sealed again.
 *   kill_reveal       : the reveal is shown, then the app is halted (like a power cut) before the marker is written.
 *   reveal_kill       : the marker is written, then the app is halted at once (it must survive a cold start).
 *   reveal            : reveals every picture waiting ([SliceReveal]): REVEALED=<n>.
 *   get               : the slice's state (always printed last).
 */
object P417Hooks {
    private const val STATE = "p417-slice.txt"
    private const val TARGET_PREFIX = "slice.p4-17.card-"

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun saved(c: Context): Map<String, String> = File(c.filesDir, STATE).takeIf { it.isFile }?.readLines()
        ?.mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap() ?: emptyMap()

    private fun remember(c: Context, m: Map<String, String>) {
        val tmp = File(c.filesDir, "$STATE.tmp")
        tmp.writeText(m.entries.joinToString("\n") { "${it.key}=${it.value}" })
        check(tmp.renameTo(File(c.filesDir, STATE))) { "slice state not saved" }
    }

    /** Everything a reward can change: claims, the ledger's last seq and entry count, every balance. */
    private fun rewardPrint(c: Context): String {
        val s = c.rpgStore.state.value
        return sha("${s.claimed.sorted()}|${s.ledger.seq}|${s.ledger.entries.size}|${s.gold}|${s.ledger.cp?.bal}|${s.ledger.entries.sumOf { it.d.gold }}".toByteArray()).take(16)
    }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val q = Generation.get(app) ?: run { line("GEN", "disabled"); return }
        val mock = Generation.mock(app)!!
        val store = app.rpgStore
        var st = saved(app)
        suspend fun job() = st["target"]?.let { t -> q.jobs().filter { it.targetAsset == t }.maxByOrNull { it.ordinal * 10 + it.attempt } }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "earn" -> {
                    val now = System.currentTimeMillis()
                    val repo = app.repo
                    val id = repo.add("P4-17 Slice $now", MediaType.MANGA, Moment.QUICK)
                    repo.save(repo.get(id)!!.copy(totalChapters = 10))
                    repo.makeActive(id)
                    runCatching { store.process() }
                    var ent: String? = null
                    var pluses = 0
                    while (ent == null && pluses < 3) {
                        repo.plusOne(id); pluses++
                        runCatching { store.process() }
                        ent = store.state.value.claimed.filter { it.startsWith("drop:$id:") }.minOrNull()
                    }
                    line("SLICE_ITEM", id); line("PLUSES", pluses); line("ENT", ent ?: "none")
                    if (ent != null) { st = mapOf("item" to id.toString(), "ent" to ent, "target" to TARGET_PREFIX + id); remember(app, st) }
                }
                cmd == "plan" -> {
                    val ent = st["ent"]; val target = st["target"]
                    if (ent == null || target == null) { line("PLAN", "REFUSED_NO_SLICE"); continue }
                    if (ent !in store.state.value.claimed) { line("PLAN", "REFUSED_NOT_EARNED"); continue }
                    val before = job()?.state
                    when (val r = q.plan(GenRequest("card", target, ent, route = "mock-card"))) {
                        is GenQueue.Planned.Added -> line("PLAN", "ADDED")
                        is GenQueue.Planned.Existing -> line("PLAN", if (before == GenState.STALE_DEPENDENCY && r.job.state != before) "REVIVED" else "EXISTING")
                        is GenQueue.Planned.Refused -> line("PLAN", "REFUSED: " + r.reason)
                    }
                }
                cmd == "run" -> {
                    val r = q.runOnce()
                    line("RUN_ASKED", r.asked); line("RUN_READY", r.ready); line("RUN_DEFERRED", r.deferred); line("RUN_UNCERTAIN", r.uncertain)
                    line("RUN_UNREACHABLE", r.unreachable); line("RUN_REATTACHED", r.reattached)
                }
                cmd == "budget_full" -> {
                    // The slice picture's worst case (5 cents) no longer fits under the cap and its safety margin.
                    // Review B 5: room is needed to bring it back later under the 2000 cap (fail early, never clamp silently).
                    val cap = mock.state.committed + MockGenGateway.MARGIN + 4
                    if (cap + 1 > 2000 - 4) { line("BUDGET_ROOM", false); continue }
                    mock.setCeiling(cap); line("BUDGET_ROOM", true); line("CEILING_SET", cap)
                }
                cmd == "budget_back" -> { mock.setCeiling(2000); line("CEILING_SET", 2000) }
                cmd.startsWith("script:") -> mock.script(cmd.removePrefix("script:"))
                cmd == "late" -> line("LATE", job()?.let { mock.settleHeld(it.logicalKey, withPicture = true) } ?: false)
                cmd.startsWith("other_save:") -> {
                    val src = File(app.filesDir, cmd.removePrefix("other_save:"))
                    val d = BackupFormat.decode(src.readText())
                    val hero = d.rpg as? JsonObject
                    val started = (hero?.get("startedAt") as? JsonPrimitive)?.longOrNull
                    if (hero == null || started == null || started <= 0) { line("OTHER", "no hero in the file"); continue }
                    // Only the start time changes (a JSON number edit): the seed and every other field stay byte for byte.
                    val other = JsonObject(hero + ("startedAt" to JsonPrimitive(started + 1)))
                    File(app.filesDir, "p417-other.json").writeText(BackupFormat.encode(BackupFormat.seal(d.copy(rpg = other))))
                    line("OTHER", "written")
                }
                cmd == "kill_reveal" -> {
                    val waiting = SliceReveal.pending(Libraries.get(app).rows(), store.state.value.claimed.toSet())
                    if (waiting.isEmpty()) { line("KILL_REVEAL", "nothing waiting"); continue }
                    // The reveal is on the screen; the app dies before the marker is written.
                    File(app.filesDir, "p417-shown.txt").writeText(waiting.joinToString("\n") { it.key })
                    Runtime.getRuntime().halt(9)
                }
                cmd == "reveal_kill" -> {
                    // Review B 4: the marker is written, then the app dies at once: after a cold start it must still be there.
                    val lib = Libraries.get(app)
                    val waiting = SliceReveal.pending(lib.rows(), store.state.value.claimed.toSet())
                    if (waiting.isEmpty()) { line("REVEAL_KILL", "nothing waiting"); continue }
                    waiting.forEach { lib.reveal(it.assetId, it.version) }
                    Runtime.getRuntime().halt(9)
                }
                cmd == "reveal" -> {
                    val lib = Libraries.get(app)
                    val waiting = SliceReveal.pending(lib.rows(), store.state.value.claimed.toSet())
                    waiting.forEach { lib.reveal(it.assetId, it.version) }
                    line("REVEALED", waiting.size)
                }
                cmd == "get" -> Unit
                else -> line("UNKNOWN_COMMAND", cmd)
            }
        }
        // ---- the slice's state ----
        val s = store.state.value
        val ent = st["ent"]; val target = st["target"]
        line("SLICE", if (ent != null) "yes" else "none")
        line("ENT_CLAIMED", ent != null && ent in s.claimed)
        // Booked once in the ledger (live entries; never folded in a test save of this size).
        val booked = s.ledger.entries.filter { it.ref == ent }
        line("ENT_ENTRIES", booked.size)
        line("ENT_CLS", booked.firstOrNull()?.cls ?: "none")
        line("REWARD_PRINT", rewardPrint(app))
        line("HISTORY_SET", Generation.history(app) != null)
        val j = job()
        line("JOB_STATE", j?.state ?: "none")
        line("JOB_ATTEMPT", j?.attempt ?: 0)
        line("JOB_ORDINAL", j?.ordinal ?: 0)
        line("JOB_THIS_SAVE", j != null && j.history == Generation.history(app))
        line("JOB_COUNT", target?.let { t -> q.jobs().count { it.targetAsset == t } } ?: 0)
        val ms = mock.state
        val rec = j?.let { ms.records[it.logicalKey] }
        line("TRY", rec?.let { "${it.outcome}/${it.spentCents}/${it.heldCents}" } ?: "none")
        line("SLICE_TRIES", target?.let { t -> ms.records.keys.count { it.split(':').getOrNull(2) == t } } ?: 0)
        line("SENDS", ms.sends); line("COMMITTED", ms.committed); line("CEILING", ms.ceilingCents)
        // Review B 3: the slice's sends must be its own: no other job of this save may be waiting to be asked, and no
        // scripted mock step may be left over from an earlier section.
        val h = Generation.history(app)
        line("OTHER_ASKABLE", q.jobs().count { it.targetAsset != target && it.history == h && it.state.askable })
        line("SCRIPT_LEFT", ms.script.size)
        val lib = Libraries.get(app)
        val rows = target?.let { t -> lib.rows().filter { it.assetId == t } }.orEmpty()
        val row = rows.maxByOrNull { it.version }
        line("ROWS", rows.size)
        line("ROW_STATE", row?.state ?: "none")
        line("ROW_OWNED", row != null && ent != null && ent in row.refs && j != null && j.jobId in row.refs)
        line("ROW_REVEALED", row?.revealed ?: false)
        val f = row?.takeIf { it.state == DownloadState.READY }?.let { lib.blobFile(it.sha256) }
        line("FILE_OK", f != null && f.isFile && PictureLibrary.sha256(f) == row.sha256)
        // Offline display: the picture is decoded from the phone's own verified file (no network is used to show it).
        val bmp = f?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
        line("OPENS", if (bmp != null) "${bmp.width}x${bmp.height}" else "no")
        line("PENDING_REVEAL", SliceReveal.pending(rows, s.claimed.toSet()).size)
        line("SHOWN_BEFORE", File(app.filesDir, "p417-shown.txt").isFile)
        line("OTHER_ROWS", target?.let { t -> lib.rows().count { it.assetId == t && it.refs.none { r -> r == ent } } } ?: 0)
    }
}

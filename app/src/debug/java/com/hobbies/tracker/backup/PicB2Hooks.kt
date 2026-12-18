package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.generation.GenKeys
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.TextQueue
import com.hobbies.tracker.generation.TextRequest
import com.hobbies.tracker.generation.TextSink
import com.hobbies.tracker.generation.TextState
import com.hobbies.tracker.generation.TextWire
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * P5-PICb2 (D660-D668): the paid TEXT wire on the phone (Hobbies Test only, free in-app mock gateway). Made-up titles
 * only; never prints a title or a list entry. Comma-separated commands, then KEY=value lines.
 *   reset     : a new made-up title (new keys), the queue file forgotten, the mock's month limit opened for the test.
 *   plan      : plans the card list for the made-up title: PLAN (added | existing | refused).
 *   check     : plans the second check of the delivered list: PLAN.
 *   run       : one queue pass; the consumer saves what arrives (unless `nosave` came first): ASKED, UNREACHABLE.
 *   nosave    : the consumer says "not saved" on the next run (a crash before its save).
 *   script:<s>: the mock's next send is <s> (ok, bad_output, charged_failure, free_refusal, timeout).
 *   kill      : the app's queue object is dropped (as after a restart); its file stays.
 *   lose      : the queue file is gone too (a new phone, cleared data).
 *   redeliver : the consumer lost its list: the newest list job is asked again.
 *   done      : puts the mock's month limit back.
 * Always printed last: ENABLED, JOBS, STATES, SENDS and CENTS (since reset), SAVED (texts the consumer holds), ENTRIES
 * (entries of the saved list), VERDICTS, FILE (the queue file is in the no-backup folder and nowhere in the files folder).
 */
object PicB2Hooks {
    private var nonce = "0"
    private var sends0 = 0
    private var cents0 = 0L
    private var ceiling0: Long? = null
    private var noSave = false
    private val saved = LinkedHashMap<String, String>()

    private fun title() = "Made-up test title $nonce"
    private fun ent(kind: String) = (if (kind == "cardlist") "ml:" else "mc:") + GenKeys.sha256Hex("picb2-hook:$kind:$nonce").take(32)

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val gw = Generation.mock(app)
        if (gw == null) { line("ENABLED", false); return }
        fun q(): TextQueue = Generation.text(app)!!
        fun planned(p: TextQueue.Planned) = when (p) {
            is TextQueue.Planned.Added -> "added"; is TextQueue.Planned.Existing -> "existing"; is TextQueue.Planned.Refused -> "refused"
        }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "reset" -> {
                nonce = GenKeys.sha256Hex("picb2:" + System.nanoTime()).take(12)
                Generation.forgetTextForTest(app, file = true)
                saved.clear(); noSave = false
                if (ceiling0 == null) ceiling0 = gw.state.ceilingCents
                gw.setCeiling(2000); gw.setDown("mock-provider", false); gw.setUnreachable(false)
                sends0 = gw.state.sends; cents0 = gw.committedNow()
            }
            cmd == "plan" -> line("PLAN", planned(q().plan(TextRequest("cardlist", ent("cardlist"), mapOf("title" to title(), "media" to "game"), "mock-cardlist"))))
            cmd == "check" -> {
                val d = q().latest("cardlist", ent("cardlist"))
                line("PLAN", if (d?.sha256 == null) "nodraft" else planned(q().plan(TextRequest("cardcheck", ent("cardcheck"),
                    mapOf("title" to title(), "media" to "game", "draftKey" to TextWire.draftRef(d.logicalKey)!!, "draftSha" to d.sha256!!), "mock-cardcheck"))))
            }
            cmd == "run" -> {
                val no = noSave; noSave = false
                val r = q().runOnce(TextSink { j, body, ours -> if (no || !ours()) false else { saved[j.kind] = body; true } })
                line("ASKED", r.asked); line("UNREACHABLE", r.unreachable)
            }
            cmd == "nosave" -> noSave = true
            cmd.startsWith("script:") -> gw.script(cmd.removePrefix("script:"))
            cmd == "kill" -> Generation.forgetTextForTest(app, file = false)
            cmd == "lose" -> { Generation.forgetTextForTest(app, file = true); saved.clear() }
            cmd == "redeliver" -> { saved.clear(); line("PLAN", q().latest("cardlist", ent("cardlist"))?.let { planned(q().redeliver(it.jobId)) } ?: "nojob") }
            cmd == "done" -> { ceiling0?.let { gw.setCeiling(it) }; ceiling0 = null }
            cmd == "get" -> {}
            else -> line("UNKNOWN", cmd)
        }
        val jobs = q().jobs()
        fun count(body: String?, key: String) = body?.let { runCatching { Json.parseToJsonElement(it).jsonObject.getValue(key).jsonArray.size }.getOrNull() } ?: 0
        line("ENABLED", Generation.enabled)
        line("JOBS", jobs.size)
        line("STATES", jobs.sortedBy { it.createdAt }.joinToString("+") { it.state.name + ":t" + it.attempt }.ifEmpty { "none" })
        line("KEPT_BODIES", jobs.count { it.body != null && it.state != TextState.RECEIVED })
        line("SENDS", gw.state.sends - sends0)
        line("CENTS", gw.committedNow() - cents0)
        line("SAVED", saved.size)
        line("ENTRIES", count(saved["cardlist"], "entries"))
        line("VERDICTS", count(saved["cardcheck"], "verdicts"))
        val inNoBackup = File(app.noBackupFilesDir, "gen-text.json").isFile
        val inFiles = app.filesDir.walkTopDown().any { it.name.startsWith("gen-text") }
        line("FILE", if (inFiles) "in-files" else if (inNoBackup) "nobackup" else "none")
    }
}

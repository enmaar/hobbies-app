package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.habit.HabitIds
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.prayer.PrayerHabit
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.cloud
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

/**
 * P4-15 (D161), Hobbies Test only. Prayer through the real habit store on the real private box (switch the box on with
 * test_p412b first). A PUBLIC sample place only. KEY=value lines; never prints settings, places, times or dates.
 * Commands, comma-separated, in order:
 *   setup            : prayer on, all five prayers, a public sample place, the standard method.
 *   mark:<d>:<slot>  : marks <slot> on the date <d> days before today (the hook skips the window check; the app doesn't).
 *   unmark:<d>:<slot>: unmarks it.
 *   delete           : "Delete prayer data" (safety copy first).
 *   capture          : remembers the box generation now, like a screen that decided an action (closeout F01).
 *   markcaptured:<d>:<slot>, deletecaptured : that action, run later with the remembered generation.
 *   leakcheck        : no habit event id or record kind in any backed-up or shared place (backups, settings, databases,
 *                      crash files, the hero file).
 *   channels         : P4 safety closeout: a hash per public channel (the online-profile sync's outgoing rows, the status
 *                      row, the widget's data, the queued AI jobs every AI request is built from; on Hobbies Test the AI
 *                      queue is normally empty, so that channel is only checked to stay empty and free of needles) and whether any of them holds a
 *                      private needle (CHANNEL_LEAKS). Equal hashes before and after prayer marks = no interference.
 *   plant / unplant  : the NEGATIVE CONTROL: writes a private-looking needle into a public setting (the AniList user name,
 *                      sent by sync, shown in the status and read by the widget) and puts the saved value back.
 *   get              : always printed last.
 */
object P415Hooks {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var captured = -1L
    private var plantedOver: String? = null
    private const val NEEDLE = "habit:prayer:control"
    /** The widget parts of the last "channels" read, to name (never print) what moved between two reads. */
    private var lastWidget: Map<String, String> = emptyMap()

    /** The field names (text before '=') whose value differs between two data-class strings; values never printed. */
    private fun movedFields(a: String, b: String): List<String> {
        val ta = a.split(", ", "(", ")"); val tb = b.split(", ", "(", ")")
        // Only "name=value" tokens are named (a token without '=' could be part of a value, so it is shown as "?").
        return (0 until maxOf(ta.size, tb.size)).filter { ta.getOrNull(it) != tb.getOrNull(it) }
            .map { val t = ta.getOrNull(it) ?: tb.getOrNull(it).orEmpty(); if ('=' in t) t.substringBefore('=').takeLast(30) else "?" }.distinct().take(8)
    }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val today = LocalDate.now()
        fun heroHash() = sha(json.encodeToString(RpgState.serializer(), app.rpgStore.state.value.copy(pending = emptyList())))
        // The saved hero (what the phone writes, syncs and backs up) before and after this call's prayer commands.
        line("HERO_HASH_BEFORE", heroHash())
        Habits.refresh(app)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "setup" -> {
                    val s = PrayerHabit.Settings(on = true).withSetup(PrayerHabit.Setup(lat = 51.5, lng = -0.1), today)
                    line("SETUP", Habits.savePrayer(app, s, Habits.view.value.gen).code)
                }
                cmd.startsWith("mark:") || cmd.startsWith("unmark:") -> {
                    val p = cmd.split(':')
                    val d = today.minusDays(p.getOrNull(1)?.toLongOrNull() ?: 0)
                    val slot = p.getOrNull(2).orEmpty()
                    val r = if (p[0] == "mark") Habits.markPrayer(app, d, slot, ZoneId.systemDefault(), today, enforce = false, gen = Habits.view.value.gen) else Habits.unmarkPrayer(app, d, slot, enforce = false, gen = Habits.view.value.gen)
                    line(if (p[0] == "mark") "MARK" else "UNMARK", r.code)
                }
                cmd == "delete" -> line("DELETE", Habits.deletePrayer(app, Habits.view.value.gen).code)
                cmd == "capture" -> { Habits.refresh(app); captured = Habits.view.value.gen; line("CAPTURED", captured >= 0) }
                cmd.startsWith("markcaptured:") -> {
                    val p = cmd.split(':')
                    val d = today.minusDays(p.getOrNull(1)?.toLongOrNull() ?: 0)
                    line("MARK_CAPTURED", Habits.markPrayer(app, d, p.getOrNull(2).orEmpty(), ZoneId.systemDefault(), today, enforce = false, gen = captured).code)
                }
                cmd == "deletecaptured" -> line("DELETE_CAPTURED", Habits.deletePrayer(app, captured).code)
                cmd == "leakcheck" -> {
                    val roots = listOf(Backups.dir(app), File(app.filesDir.parentFile, "shared_prefs"), File(app.filesDir.parentFile, "databases"), app.filesDir)
                    val needles = listOf("habit:prayer", HabitIds.KIND_MARK, HabitIds.KIND_SETTINGS, "\"asrFactor\"")
                    var leaks = 0
                    roots.forEach { r -> r.walkTopDown().filter { it.isFile && it.length() < 50L * 1024 * 1024 && !it.path.contains("/no_backup/") }.forEach { f ->
                        val t = runCatching { String(f.readBytes(), Charsets.ISO_8859_1) }.getOrDefault("")
                        if (needles.any { t.contains(it) }) { leaks++; line("LEAK_FILE", f.name) }
                    } }
                    line("LEAKS", leaks)
                }
                cmd == "channels" -> {
                    val sync = app.cloud.outgoingForTest()
                    val status = app.cloud.statusTextForTest()
                    val w = com.hobbies.tracker.widget.WidgetData.load(app)
                    // The widget's data without pictures and the clock (both unrelated to private data). The snapshot's
                    // readAt is the moment of THIS read (P5-02b closeout), so it is a clock too and left out; otherwise
                    // two reads a second apart never match (P4-SAFE runs 49759686121, 49760657791).
                    val widget = "${w.active}|${w.snap.copy(readAt = 0)}|${w.settings}"
                    // Which widget part moved since the previous read (field names only, never values), for a failing P4-SAFE.
                    val parts = mapOf("active" to "${w.active}", "items" to "${w.snap.items}", "logs" to "${w.snap.logs}",
                        "snap" to w.snap.copy(items = emptyList(), logs = emptyList(), readAt = 0).toString(), "settings" to "${w.settings}")
                    if (lastWidget.isNotEmpty()) parts.forEach { (k, v) -> val o = lastWidget[k]; if (o != null && o != v) line("WIDGET_MOVED_$k", movedFields(o, v).joinToString("+")) }
                    lastWidget = parts
                    val jobs = com.hobbies.tracker.generation.Generation.get(app)?.jobs().orEmpty()
                    // Every AI request is built from these queued jobs only (GenWire.jobBatch), so their full contents stand for it.
                    val ai = jobs.joinToString("\n") { it.toString() }
                    val needles = listOf("habit:prayer", HabitIds.KIND_MARK, HabitIds.KIND_SETTINGS, "\"asrFactor\"", "privatebox", "prv_")
                    listOf("SYNC" to sync, "STATUS" to status, "WIDGET" to widget, "AI" to ai).forEach { (k, t) -> line("CHANNEL_$k", sha(t)) }
                    line("CHANNEL_LEAKS", listOf(sync, status, widget, ai).count { t -> needles.any { t.contains(it) } })
                    line("CHANNEL_AI_JOBS", jobs.size)
                }
                cmd == "plant" -> { if (plantedOver == null) plantedOver = app.repo.prefs.get().anilistUser; app.repo.prefs.setAnilistUser(NEEDLE); line("PLANTED", true) }
                cmd == "unplant" -> { plantedOver?.let { app.repo.prefs.setAnilistUser(it) }; plantedOver = null; line("PLANTED", false) }
                cmd == "get" -> {}
                else -> line("UNKNOWN", cmd)
            }
        }
        Habits.refresh(app)
        val v = Habits.view.value
        line("PRAYER_ON", Habits.prayer(v).on)
        line("PRIVATE_XP", v.privateXp)
        line("LIVE_MARKS", v.live(PrayerHabit.ID).size)
        line("MARK_CLAIMS", v.claims.keys.count { HabitIds.parse(it) != null })
        line("MILESTONES", v.unlocked(PrayerHabit.ID).size)
        line("GEN", v.gen)
        line("HERO_HASH", heroHash())
    }
}

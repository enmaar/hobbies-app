package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Stable
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.Json
import java.io.File

/**
 * P4-14b (D157, D158), Hobbies Test only: the favourite hobby and the Cozy switch through the real store (safety copy,
 * reward round, save), and backup format 15. KEY=value lines. Commands, comma-separated, in order:
 *   upgrade        : the hero the previous build left (files/rpg_state_prev.json) has no marks and gets none from the
 *                    update; the rates are the class rule.
 *   fav:<MOMENT>   : RpgStore.setFavourite (as the Hero screen's picker).
 *   cozy:on|off    : RpgStore.setCozy (as the Settings switch).
 *   fault:copy     : the next safety copy fails (proves fail closed: no mark, nothing changed).
 *   readonly:on|off : the hero is shown read-only (another phone writes it), as after a profile recovery.
 *   copycheck      : the newest before-p414b safety copy: its hero (taken BEFORE the first mark) has no marks.
 *   backupfile:<name> : reads files/backups/<name> through the real check: its format and whether it carries the hero's marks.
 *   look:next      : RpgStore.changeClass to the next class (a look mark once the hero is set up).
 *   restorefile:<name> : restores files/backups/<name> through the real Backups.restore and compares the hero's three
 *                    mark lists (and class) with the file's, exactly (ChatGPT closeout F05).
 *   get            : the hero's marks, rates, missed days, streak and books (always printed last).
 */
object P414bHooks {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "upgrade" -> {
                    val f = File(app.filesDir, "rpg_state_prev.json")
                    line("PREV_FOUND", f.exists())
                    if (!f.exists()) continue
                    val prevText = f.readText()
                    val prev = json.decodeFromString(RpgState.serializer(), prevText)
                    runCatching { store.process() }
                    val cur = store.state.value
                    val curText = File(app.filesDir, "rpg_state.json").takeIf { it.exists() }?.readText().orEmpty()
                    line("PREV_HAS_MARKS", listOf("\"favs\"", "\"looks\"", "\"modes\"").any { it in prevText })
                    line("UPGRADE_NO_MARKS", cur.stable.favs.isEmpty() && cur.stable.looks.isEmpty() && cur.stable.modes.isEmpty())
                    line("UPGRADE_FILE_NO_MARK_KEYS", listOf("\"favs\"", "\"looks\"", "\"modes\"").none { it in curText })
                    line("UPGRADE_CLASS_RATE", Moment.entries.all { m ->
                        val cls = cur.cls
                        val want = (if (cls != null && m in cls.bonusMoments) 1.2 else 1.0)
                        kotlin.math.abs(Stable.rate(m, cur.copy(perks = emptyMap()), 0) - want) < 1e-12
                    })
                    line("UPGRADE_CLASS_KEPT", cur.heroClass == prev.heroClass)
                }
                cmd.startsWith("fav:") -> {
                    val m = Moment.entries.firstOrNull { it.name == cmd.removePrefix("fav:") }
                    line("FAV_RESULT", if (m == null) "unknown" else store.setFavourite(m))
                }
                cmd.startsWith("cozy:") -> line("COZY_RESULT", store.setCozy(cmd.removePrefix("cozy:") == "on"))
                cmd == "fault:copy" -> { store.failNextCopyForTest = true; line("FAULT_COPY", "armed") }
                cmd.startsWith("readonly:") -> { store.setReadOnly(cmd.removePrefix("readonly:") == "on"); line("READONLY", store.readOnly.value) }
                cmd == "copycheck" -> {
                    val f = File(app.filesDir, "backups").listFiles()?.filter { it.name.startsWith("before-${RpgStore.SAFETY_TAG}-") }?.maxByOrNull { it.name }
                    val d = f?.let { runCatching { BackupFormat.decode(it.readText()) }.getOrNull() }
                    val h = d?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                    line("COPY_FOUND", f != null)
                    line("COPY_HAS_HERO", h?.cls != null)
                    line("COPY_HAS_NO_MARKS", h != null && h.stable.favs.isEmpty() && h.stable.looks.isEmpty() && h.stable.modes.isEmpty())
                }
                cmd.startsWith("backupfile:") -> {
                    val f = File(File(app.filesDir, "backups"), cmd.removePrefix("backupfile:"))
                    val i = runCatching { BackupCheck.inspect(f.readText(), true) }.getOrNull()
                    val d = (i as? Inspection.Ok)?.data
                    line("BACKUP_FORMAT", d?.version)
                    val h = d?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                    val cur = store.state.value
                    line("BACKUP_MARKS_EQUAL", h != null && h.stable.favs == cur.stable.favs && h.stable.modes == cur.stable.modes && h.stable.looks == cur.stable.looks)
                    line("BACKUP_HAS_MARKS", h != null && h.stable.favs.isNotEmpty() && h.stable.modes.isNotEmpty())
                    line("OLDER_APP_REFUSES", runCatching { BackupCheck.inspect(f.readText(), true, current = 14) is Inspection.Problem }.getOrDefault(false))
                }
                cmd == "look:next" -> {
                    val cur = store.state.value.cls
                    val next = com.hobbies.tracker.rpg.HeroClass.entries.let { e -> e[((cur?.ordinal ?: -1) + 1) % e.size] }
                    line("LOOK_RESULT", store.changeClass(next))
                }
                cmd.startsWith("restorefile:") -> {
                    val f = File(File(app.filesDir, "backups"), cmd.removePrefix("restorefile:"))
                    val d = (runCatching { Backups.inspectFile(f) }.getOrNull() as? Inspection.Ok)?.data
                    val h = d?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                    line("RESTORE_FILE_FORMAT", d?.version)
                    line("RESTORE_FILE_MARKS", h?.let { "${it.stable.favs.size}/${it.stable.looks.size}/${it.stable.modes.size}" })
                    if (d == null || h == null) { line("RESTORE_RESULT", "no file"); continue }
                    line("RESTORE_RESULT", Backups.restore(app, d).javaClass.simpleName)
                    val cur = store.state.value
                    line("RESTORED_MARKS_EXACT", cur.stable.favs == h.stable.favs && cur.stable.looks == h.stable.looks && cur.stable.modes == h.stable.modes)
                    line("RESTORED_CLASS_EXACT", cur.heroClass == h.heroClass)
                    line("RESTORED_HERO_EXACT", json.encodeToString(RpgState.serializer(), cur) == json.encodeToString(RpgState.serializer(), h))
                }
                cmd != "get" -> line("UNKNOWN", cmd)
            }
        }
        val st = store.state.value
        line("CAN_MARK", store.canMark())
        line("FAV", Stable.favourite(st))
        line("FAVS", st.stable.favs.size)
        line("FAV_CLASS", st.stable.favs.lastOrNull()?.cls)
        line("COZY", Stable.cozyNow(st))
        line("MODES", st.stable.modes.size)
        line("LOOKS", st.stable.looks.size)
        line("SAFETY_COPIES", File(app.filesDir, "backups").listFiles()?.count { it.name.startsWith("before-${RpgStore.SAFETY_TAG}-") } ?: 0)
        if (st.cls != null) {
            val h = store.hero(st)
            line("RATE_DECK", Stable.rate(Moment.DECK, st.copy(perks = emptyMap()), 0))
            line("RATE_QUICK", Stable.rate(Moment.QUICK, st.copy(perks = emptyMap()), 0))
            line("MISSED", h.missedDays.size)
            line("HP", h.hp)
            line("STREAK", app.repo.snapshotNow().currentStreak)
        }
        val a = Ledger.audit(st)
        line("BOOKS", a.ok && a.overPaid.isEmpty() && a.unclaimed.isEmpty())
    }
}

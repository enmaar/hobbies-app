package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.appScope
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.AscensionRanks
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.RanksPreview
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * P6-11 (D269 A, save-free part), Hobbies Test only: the endgame ranks on the real hero and settings. KEY=value lines;
 * never prints titles or the hero's name. Commands, comma-separated, in order:
 *   on | off           the Settings switch (this phone only)
 *   preview:<level>    show the ranks on Hero as if the hero were that level (memory only, never saved); preview: clears
 *   calc:<level>/<peak> RANK_CALC = the rank for that level and highest level (pure rules, nothing read or saved)
 * P6-11b (D685–D687), the opt-in marks through the real store (TEST ONLY helpers marked):
 *   lift:<level>       TEST ONLY: keeps the hero as it is now in memory, then sets its highest level (peakLevel, lastLevel,
 *                      level claims, so no round pays or celebrates the jump)
 *   unlift             TEST ONLY: writes the kept hero back exactly (the section leaves the device as it found it)
 *   ascend:<n> / cancel:<n>  the Overview card's taps (RpgStore.ascend / cancelAscend with a fresh token): RESULT
 *   delayed:<n>        Undo + take again, then a late Undo with what the first card saw: RESULT (must be REFUSED)
 *   stale:<n>          an ascend tap with a token from before a restore: RESULT (must be BLOCKED)
 *   failcopy           the next first-ascension safety copy fails (fail closed); nocopy forgets the copy made
 *   age                TEST ONLY: moves every mark 11 minutes back, order kept (the Undo window has passed)
 *   backup             a real backup: FILE_VERSION, FILE_SAME (marks), OLDER_APP_REFUSES (format 31)
 *   touch              TEST ONLY: clears the marks locally (the restore must bring them back)
 *   restore            the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 *   get (always printed last): RANKS_ON, PREVIEW, LEVEL, PEAK, RANK, NEXT_LEVEL, BADGE_SHOWN (what the badge would show
 *   now: none or the rank number), HERO_HASH_BEFORE / HERO_HASH (the saved hero before the commands and after
 *   working the ranks out 3 times: must be equal), CLAIMS_BEFORE / CLAIMS, GOLD_BEFORE / GOLD; P6-11b: HELD,
 *   AVAILABLE, UNDOABLE (none or the rank), MARKS (count), CANCELS, PROBLEM, ASC_TITLES, COPY_AT (newest p611 safety copy
 *   time, 0 = none), OTHER_BEFORE / OTHER_HASH (the saved hero without its marks before the commands and after: equal
 *   through ascend/cancel).
 */
object P611Hooks {
    private val json = Json { encodeDefaults = true }
    private var kept: RpgState? = null
    private var mark: String? = null
    private var staleToken: com.hobbies.tracker.rpg.MarkGuard.Token? = null
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    /** The hook's own entry (before the shared list): after the app's start-up work, like every other hook. */
    fun run(c: Context, arg: String) {
        val app = c.applicationContext
        app.appScope.launch {
            val out = StringBuilder()
            kotlinx.coroutines.withTimeoutOrNull(45_000) { (app as com.hobbies.tracker.HobbiesApp).startupDone.await() }
                ?: out.append((app as com.hobbies.tracker.HobbiesApp).startupStillRunning())
            runCatching { step(app, arg, out) }
                .onFailure { out.append("ERROR=").append(it.javaClass.simpleName).append(' ').append(it.message).append('\n') }
            java.io.File(app.filesDir, "test_hook_result.txt").writeText(out.toString())
        }
    }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        fun heroHash() = sha(json.encodeToString(RpgState.serializer(), app.rpgStore.state.value.copy(pending = emptyList())))
        line("HERO_HASH_BEFORE", heroHash())
        line("CLAIMS_BEFORE", app.rpgStore.state.value.claimed.size)
        fun otherHash(): String { val cur = app.rpgStore.state.value; return sha(json.encodeToString(RpgState.serializer(), cur.copy(pending = emptyList(), stable = cur.stable.copy(ascend = emptyList())))) }
        line("OTHER_BEFORE", otherHash())
        line("GOLD_BEFORE", app.rpgStore.state.value.gold)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val p = cmd.split(':', limit = 2)
            when (p[0]) {
                "on" -> app.repo.prefs.setRanks(true)
                "off" -> app.repo.prefs.setRanks(false)
                "preview" -> RanksPreview.level = p.getOrNull(1)?.toIntOrNull()
                "calc" -> {
                    val n = p.getOrNull(1).orEmpty().split('/').map { it.toIntOrNull() ?: 0 }
                    line("RANK_CALC", AscensionRanks.view(n.getOrElse(0) { 0 }, n.getOrElse(1) { 0 }).reached)
                }
                "lift" -> {
                    val lvl = p.getOrNull(1)?.toIntOrNull() ?: 52
                    if (kept == null) kept = app.rpgStore.state.value
                    staleToken = app.rpgStore.identityToken()
                    // Level rewards up to [lvl] counted as claimed and the level already celebrated, so the app's own rounds
                    // pay nothing and show no level-up while lifted (all of it goes back with `unlift`).
                    app.rpgStore.updateForTest { it.copy(lastLevel = maxOf(it.lastLevel, lvl), claimed = it.claimed + (2..lvl).map { l -> "level:$l" },
                        stable = it.stable.copy(peakLevel = maxOf(it.stable.peakLevel, lvl))) }
                }
                "unlift" -> { kept?.let { k -> app.rpgStore.updateForTest { k } }; kept = null; line("UNLIFT", "ok") }
                "ascend", "cancel" -> {
                    val n = p.getOrNull(1)?.toIntOrNull() ?: 0
                    val s = app.rpgStore
                    line("RESULT", (if (p[0] == "ascend") s.ascend(s.identityToken(), n) else s.cancelAscend(s.identityToken(), n)).name)
                }
                // ChatGPT F03: a card shows Undo for rank n; meanwhile Undo + take again; the old card's Undo arrives late.
                "delayed" -> {
                    val n = p.getOrNull(1)?.toIntOrNull() ?: 0
                    val s = app.rpgStore
                    val shown = com.hobbies.tracker.rpg.Ascension.seen(s.state.value)
                    line("DELAYED_STEPS", "${s.cancelAscend(s.identityToken(), n).name}/${s.ascend(s.identityToken(), n).name}")
                    line("RESULT", s.cancelAscend(s.identityToken(), n, shown).name)
                }
                "stale" -> line("RESULT", app.rpgStore.ascend(staleToken, p.getOrNull(1)?.toIntOrNull() ?: 0).name)
                "failcopy" -> app.rpgStore.failNextAscendCopyForTest = true
                "nocopy" -> app.rpgStore.ascendCopyFor = null
                "age" -> app.rpgStore.updateForTest { st ->
                    val m = st.stable.ascend
                    st.copy(stable = st.stable.copy(ascend = m.map { it.copy(at = it.at - 11 * 60_000L) }))
                }
                "backup" -> {
                    fun newest() = java.io.File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
                    line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                    val f = newest()
                    val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                    line("FILE_VERSION", i?.data?.version)
                    val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                    mark = h?.stable?.ascend?.toString()
                    line("FILE_SAME", h != null && mark == app.rpgStore.state.value.stable.ascend.toString())
                    line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 31) !is Inspection.Ok }.getOrDefault(false))
                }
                "touch" -> app.rpgStore.updateForTest { it.copy(stable = it.stable.copy(ascend = emptyList())) }
                "restore" -> {
                    val f = java.io.File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
                    val i = f?.let { Backups.inspectFile(it) }
                    line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                    line("RESTORED_SAME", mark != null && app.rpgStore.state.value.stable.ascend.toString() == mark)
                }
                "get" -> Unit
                else -> line("UNKNOWN", cmd)
            }
        }
        val prefs = app.repo.prefs.get()
        line("RANKS_ON", prefs.ranks)
        line("PREVIEW", RanksPreview.level ?: "none")
        val st = app.rpgStore.state.value
        if (st.cls == null) { line("RANK", "nohero"); return }
        val snap = app.repo.snapshot.first()
        var v = AscensionRanks.view(1, 0)
        repeat(3) { v = AscensionRanks.view(Rpg.hero(snap, st, prefs.unlocked, prefs.streakFreeze)) }
        line("LEVEL", v.level)
        line("PEAK", st.stable.peakLevel)
        line("RANK", v.reached)
        line("NEXT_LEVEL", v.next?.level ?: "none")
        val shownView = RanksPreview.level?.let { AscensionRanks.view(it, 0) } ?: v
        line("BADGE_SHOWN", if (prefs.ranks && shownView.current != null) shownView.reached else "none")
        val now = System.currentTimeMillis()
        line("HELD", com.hobbies.tracker.rpg.Ascension.held(st.stable))
        line("AVAILABLE", com.hobbies.tracker.rpg.Ascension.available(st) ?: "none")
        line("UNDOABLE", com.hobbies.tracker.rpg.Ascension.undoable(st, now) ?: "none")
        line("MARKS", st.stable.ascend.size)
        line("CANCELS", st.stable.ascend.count { it.cancel })
        line("PROBLEM", com.hobbies.tracker.rpg.Ascension.problem(st) ?: "none")
        line("ASC_TITLES", com.hobbies.tracker.rpg.Ascension.titles(st).size)
        val tag = "before-${com.hobbies.tracker.rpg.RpgStore.ASCEND_TAG}-"
        line("COPY_AT", java.io.File(app.filesDir, "backups").listFiles()?.filter { it.name.startsWith(tag) }
            ?.maxOfOrNull { it.name.removePrefix(tag).removeSuffix(".json").toLongOrNull() ?: 0L } ?: 0L)
        line("OTHER_HASH", otherHash())
        line("HERO_HASH", heroHash())
        line("CLAIMS", app.rpgStore.state.value.claimed.size)
        line("GOLD", app.rpgStore.state.value.gold)
    }
}

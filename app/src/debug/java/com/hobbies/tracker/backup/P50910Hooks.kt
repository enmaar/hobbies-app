package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Expeditions
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.story.StoryRules
import java.io.File

/**
 * P5-09 + P5-10 (D218, D219, D224), Hobbies Test only: the companion lifecycle and expeditions on the real hero, store and
 * backup. KEY=value lines; never prints titles. One made-up manga ("P5910 Manga <time>") as the quick pick. Commands,
 * comma-separated, in order:
 *   reset      removes the made-up manga and puts the quick pick back
 *   add        adds the made-up manga as the quick pick (chapter 10 of 100)
 *   round      one reward round
 *   gifton     TEST ONLY: switches expedition gifts on now (instead of 04:00 of the next game day)
 *   plus:<n>   n real +1 taps on the made-up manga (the +1 button's path, each with its reward round, 750 ms apart)
 *   abandon    moves it to Abandoned WITHOUT the confirm (what a sync or the web does): its companion must wait
 *   fall       the confirm's path: its companion falls through the store (bound to the current save)
 *   backdate   TEST ONLY: moves its last life event 11 minutes back (so a resume is a revival, not the Undo)
 *   resume     moves it back to Now (a round follows)
 *   backup     a real backup: FILE_SAME (companions + giftsFrom exactly), FILE_VERSION
 *   touch      clears its companion's life events locally (the restore must bring them back)
 *   restore    restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 * Always printed last: GIFTS_ON, LIFE (kinds, "f" fell / "r" revived / "u" undone fall), WHERE, WAITING, MEMORIAL, EXP
 * (paid expedition gifts in all), EXP_TODAY_MAX (the most paid on one game day), SCENES (companion story triggers live),
 * GOLD, CLAIMS, AUDIT (ledger clean).
 */
object P50910Hooks {
    private var item: Long? = null
    private var oldPick: Long? = null
    private var mark: Pair<Long, Map<String, com.hobbies.tracker.rpg.CompanionRec>>? = null
    private const val PREFIX = "P5910 Manga"

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        val repo = app.repo
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        fun fp(st: com.hobbies.tracker.rpg.RpgState) = st.stable.giftsFrom to st.stable.companions
        suspend fun mine(): Long? = item ?: repo.allItemsOnce().firstOrNull { it.title.startsWith(PREFIX) }?.id?.also { item = it }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "reset" -> {
                repo.allItemsOnce().filter { it.title.startsWith(PREFIX) }.forEach { repo.delete(it.id) }
                item = null
                oldPick?.let { id -> repo.get(id)?.let { repo.moveTo(it.id, Place.NOW) } }
                oldPick = null
            }
            cmd == "add" -> {
                oldPick = repo.activeNow().firstOrNull { it.moment == Moment.QUICK }?.id
                val id = repo.add("$PREFIX ${System.currentTimeMillis()}", MediaType.MANGA, Moment.QUICK)
                repo.save(repo.get(id)!!.copy(chapter = 10, totalChapters = 100, lastActivityAt = System.currentTimeMillis()))
                repo.moveTo(id, Place.NOW)
                item = id
                line("ADD", "ok")
            }
            cmd == "round" -> line("ROUND", store.process())
            cmd == "gifton" -> store.updateForTest { st -> if (Companions.active(st.stable)) st.copy(stable = st.stable.copy(giftsFrom = System.currentTimeMillis() - 1000)) else st }
            cmd.startsWith("plus:") -> mine()?.let { id ->
                var ok = 0
                val before = repo.snapshotNow().logs.count { it.itemId == id }
                repeat(cmd.removePrefix("plus:").toInt()) {
                    // Apart by more than the double-tap window (600 ms), so each one is its own log.
                    kotlinx.coroutines.delay(com.hobbies.tracker.data.DOUBLE_TAP_MS + 150)
                    if (repo.plusOne(id) != null) ok++; runCatching { store.process() }
                }
                line("PLUS", ok)
                line("PLUS_LOGS", repo.snapshotNow().logs.count { it.itemId == id } - before)
            }
            cmd == "abandon" -> mine()?.let { id -> repo.moveTo(id, Place.ABANDONED); runCatching { store.process() } }
            // ChatGPT F06: the app's own confirm path (LifeConfirm with the real ports), never Companions.fall directly.
            cmd == "fall" -> mine()?.let { id -> line("FALL", fallWord(com.hobbies.tracker.rpg.LifeConfirm.letGo(store.lifePorts(repo), id, store.identityToken()))) }
            cmd == "confirm" -> mine()?.let { id -> line("FALL", fallWord(com.hobbies.tracker.rpg.LifeConfirm.abandon(store.lifePorts(repo), id, store.identityToken()))); runCatching { store.process() } }
            cmd == "stalefall" -> mine()?.let { id ->
                // A token from before a restore generation moved: nothing at all changes (title and companion).
                val old = store.identityToken()
                com.hobbies.tracker.backup.RestoreGuard.active = true; com.hobbies.tracker.backup.RestoreGuard.active = false
                line("FALL", fallWord(com.hobbies.tracker.rpg.LifeConfirm.abandon(store.lifePorts(repo), id, old)))
                line("PLACE", repo.get(id)?.place)
            }
            cmd == "backdate" -> mine()?.let { id ->
                store.updateForTest { st ->
                    val cr = st.stable.companions[id.toString()] ?: return@updateForTest st
                    val life = cr.life.mapIndexed { n, e -> if (n == cr.life.lastIndex) e.copy(at = e.at - 11 * 60_000L) else e }
                    st.copy(stable = st.stable.copy(companions = st.stable.companions + (id.toString() to cr.copy(life = life))))
                }
            }
            cmd == "resume" -> mine()?.let { id -> repo.moveTo(id, Place.NOW); runCatching { store.process() } }
            cmd == "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val i = newest()?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                mark = h?.let { fp(it) }
                line("FILE_SAME", h != null && mark == fp(store.state.value))
            }
            cmd == "touch" -> mine()?.let { id ->
                store.updateForTest { st ->
                    val cr = st.stable.companions[id.toString()] ?: return@updateForTest st
                    st.copy(stable = st.stable.copy(companions = st.stable.companions + (id.toString() to cr.copy(life = emptyList()))))
                }
            }
            cmd == "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && fp(store.state.value) == mark)
            }
        }
        val st = store.state.value
        val sr = st.stable
        val items = repo.allItemsOnce()
        val id = mine()
        val comp = id?.let { sr.companions[it.toString()] }
        line("GIFTS_ON", sr.giftsFrom > 0 && sr.giftsFrom <= System.currentTimeMillis())
        line("LIFE", comp?.life?.joinToString("") { if (it.undone) "u" else if (it.kind == Companions.FELL) "f" else "r" }?.ifEmpty { "-" } ?: "none")
        line("WHERE", comp?.let { Companions.where(it, items.firstOrNull { i -> i.id == it.item }) } ?: "none")
        line("WAITING", Companions.waiting(sr, items).count { it.first.item == id })
        line("MEMORIAL", Companions.memorial(sr, items).count { it.first.item == id })
        line("EXP", Expeditions.trips(st))
        line("EXP_TODAY_MAX", st.stable.surpriseDays.values.maxOfOrNull { d -> d.seen.toSet().count { Expeditions.id(it) in st.claimed } } ?: 0)
        line("SCENES", StoryRules.triggers(st).filter { (it.kind == "cfell" || it.kind == "crise") && it.parts.firstOrNull() == id }.joinToString("") { (if (it.kind == "cfell") "F" else "R") + (if (it.live) "" else "-") }.ifEmpty { "-" })
        line("GOLD", st.gold)
        line("CLAIMS", st.claimed.size)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
    }

private fun fallWord(o: com.hobbies.tracker.rpg.LifeConfirm.Outcome) = when (o) {
    com.hobbies.tracker.rpg.LifeConfirm.Outcome.FELL -> "SAVED"
    else -> o.name
}
}

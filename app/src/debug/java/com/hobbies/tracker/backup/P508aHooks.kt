package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.CompanionScene
import java.io.File

/**
 * P5-08a (D215–D217, D322), Hobbies Test only: real companions on the real hero, store, scene and backup. KEY=value lines;
 * never prints titles. Uses one made-up manga ("P508 Manga <time>", 100 chapters) as the quick-moment pick. Commands,
 * comma-separated, in order:
 *   reset     removes the made-up manga, clears `stable.companions` and `companionsFrom` (TEST ONLY: the rollout runs again),
 *             puts the quick pick back
 *   failcopy  the next companion safety copy fails (fail closed: no rollout)
 *   add       adds the made-up manga as the quick pick at chapter 10 (form 1, the start)
 *   ch:<n>    sets its chapter (progress = n %)
 *   finish    finishes it (the Finish button's path)
 *   round     one reward round
 *   again     two more rounds; SAME = the companions didn't change (idempotent)
 *   rename:<word>  renames its companion through the store (the Rename dialog's path)
 *   shown     marks its waiting clips shown through the store (what the clip does when it ends)
 *   backup    a real backup now: FILE_VERSION, FILE_SAME (companions), OLDER_APP_REFUSES (format 22)
 *   touch     clears the companions and `companionsFrom` locally (the restore must bring both back)
 *   restore   restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 *   oldrestore  the newest backup as a format-22 save from before the rollout (no companions), restored: OLD_RESTORE
 * Always printed last: ON, COPY_TAG_FILES (safety copies with the p508a tag), ROLLED (every started title has a companion),
 * BASE_ONLY (every form from the rollout is baseline), MINE (`<form>:<waiting clips>:<name length>` of the made-up manga's
 * companion, or none), MINE_ID, COUNT, WITH_HERO, SCENE_FRAMES, SCENE_DRAWN (companions in the last scene frame), SCENE_ACTION,
 * NIGHT, CLAIMS, GOLD, AUDIT (ledger clean).
 */
object P508aHooks {
    private var mark: Pair<Long, Map<String, com.hobbies.tracker.rpg.CompanionRec>>? = null
    private var item: Long? = null
    private var oldPick: Long? = null
    private var rollout: Long = 0
    private const val PREFIX = "P508 Manga"

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        val repo = app.repo
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        // ChatGPT closeout: strict equality of the companion state (no hash).
        fun fp(st: com.hobbies.tracker.rpg.RpgState) = st.stable.companionsFrom to st.stable.companions
        suspend fun mine(): Long? = item ?: repo.allItemsOnce().firstOrNull { it.title.startsWith(PREFIX) }?.id?.also { item = it }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "reset" -> {
                repo.allItemsOnce().filter { it.title.startsWith(PREFIX) }.forEach { repo.delete(it.id) }
                item = null
                oldPick?.let { id -> repo.get(id)?.let { repo.moveTo(it.id, Place.NOW) } }
                oldPick = null
                store.updateForTest { st -> st.copy(stable = st.stable.copy(companions = emptyMap(), companionsFrom = 0, giftsFrom = 0)) }
                store.companionCopyFor = null
            }
            cmd == "failcopy" -> { store.companionCopyFor = null; store.failNextCompanionCopyForTest = true }
            cmd == "add" -> {
                oldPick = repo.activeNow().firstOrNull { it.moment == Moment.QUICK }?.id
                val id = repo.add("$PREFIX ${System.currentTimeMillis()}", MediaType.MANGA, Moment.QUICK)
                // Review r1 F3: as if read just now, so it is the newest title with the hero (first in the scene).
                repo.save(repo.get(id)!!.copy(chapter = 10, totalChapters = 100, lastActivityAt = System.currentTimeMillis()))
                repo.moveTo(id, Place.NOW)
                item = id
                line("ADD", "ok")
            }
            cmd.startsWith("ch:") -> mine()?.let { id -> repo.save(repo.get(id)!!.copy(chapter = cmd.removePrefix("ch:").toInt(), lastActivityAt = System.currentTimeMillis())) }
            cmd == "finish" -> mine()?.let { id -> line("FINISH", if (repo.finish(id) != null) "ok" else "none") }
            cmd == "round" -> { line("ROUND", store.process()); if (rollout == 0L) rollout = store.state.value.stable.companionsFrom }
            cmd == "again" -> {
                val before = fp(store.state.value)
                store.process(); store.process()
                line("SAME", fp(store.state.value) == before)
            }
            cmd.startsWith("rename:") -> mine()?.let { id ->
                line("RENAME", store.changeCompanions(store.identityToken()) { Companions.rename(it, id, cmd.removePrefix("rename:")) })
            }
            cmd == "shown" -> mine()?.let { id ->
                val ids = store.state.value.stable.companions[id.toString()]?.let { Companions.pendingClips(it).map { e -> e.id }.toSet() }.orEmpty()
                line("SHOWN", store.changeCompanions(store.identityToken()) { Companions.markShown(it, ids) })
            }
            cmd == "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                mark = h?.let { fp(it) }
                line("FILE_SAME", h != null && mark == fp(store.state.value))
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 22) !is Inspection.Ok }.getOrDefault(false))
            }
            cmd == "touch" -> store.updateForTest { st -> st.copy(stable = st.stable.copy(companions = emptyMap(), companionsFrom = 0, giftsFrom = 0)) }
            cmd == "oldrestore" -> {
                // AC12: a save from before the rollout (format 22, no companions) restored through the real restore engine.
                val i = newest()?.let { Backups.inspectFile(it) } as? Inspection.Ok
                val data = i?.data
                val hero = data?.rpg?.let { BackupFormat.decodeHero(it) }
                if (data == null || hero == null) line("OLD_RESTORE", "no-file") else {
                    // (P5-11 merged: a format-22 save has no card book either.)
                    // D437: a real format-22 file (also no look key, no packs), whatever earlier sections left.
                    val old = OldFileFixture.asFormat(data, 22) { it.copy(stable = it.stable.copy(companions = emptyMap(), companionsFrom = 0, giftsFrom = 0)) }
                    val checked = BackupCheck.inspect(BackupFormat.encode(old), true)
                    if (checked is Inspection.Problem) line("OLD_RESTORE_WHY", checked.reason)   // full-run fix: say why
                    val ok = checked as? Inspection.Ok
                    line("OLD_RESTORE", if (ok != null) P402Hooks.restoreExact(app, ok.data, StringBuilder()).javaClass.simpleName else "refused")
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
        line("ON", Companions.active(sr))
        line("COPY_TAG_FILES", File(app.filesDir, "backups").listFiles()?.count { it.name.contains(com.hobbies.tracker.rpg.RpgStore.COMPANION_TAG) } ?: 0)
        // Leftovers pass 5: local pruning keeps the count flat once enough backups exist (a targeted run with P4-13 first),
        // so the section compares the newest copy's time stamp instead of the count.
        line("COPY_TAG_NEWEST", File(app.filesDir, "backups").listFiles()?.filter { it.name.contains(com.hobbies.tracker.rpg.RpgStore.COMPANION_TAG) }
            ?.maxOfOrNull { it.name.substringAfterLast('-').substringBefore('.').toLongOrNull() ?: 0L } ?: 0L)
        val items = repo.allItemsOnce()
        line("ROLLED", items.filter { Companions.started(it) }.all { sr.companions.containsKey(it.id.toString()) })
        line("BASE_ONLY", sr.companions.values.flatMap { it.evos }.filter { it.at <= sr.companionsFrom }.all { it.base })
        val id = mine()
        val comp = id?.let { sr.companions[it.toString()] }
        line("MINE", comp?.let { "${it.form}:${Companions.pendingClips(it).size}:${it.name.length}" } ?: "none")
        line("MINE_ID", comp?.id ?: "none")
        line("COUNT", sr.companions.size)
        line("WITH_HERO", Companions.withHero(sr, items).size)
        line("SCENE_FRAMES", CompanionScene.frames)
        line("SCENE_DRAWN", CompanionScene.lastDrawn.split('|').count { it.startsWith("cmp:") })
        line("SCENE_MINE", comp != null && CompanionScene.lastDrawn.split('|').any { it.startsWith(comp.id + ":") })
        line("SCENE_ACTION", CompanionScene.lastAction)
        line("SCENE_POSE", CompanionScene.lastPose)
        line("NIGHT", com.hobbies.tracker.system.QuietHours.isQuiet())
        line("CLAIMS", st.claimed.size)
        line("GOLD", st.gold)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
    }
}

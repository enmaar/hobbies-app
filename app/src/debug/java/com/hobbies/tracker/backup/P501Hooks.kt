package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.StoryBackup
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.story.SyntheticWorld
import java.io.File

/**
 * P5-01 (D170), Hobbies Test only: the story rails on the device (story.db, reconcile on real hero changes, the Hobbies
 * backup and the real restore engine). KEY=value lines; never prints titles or story text. Commands, comma-separated:
 *   on          switch the story on (the only way in P5-01; the real app has no switch)
 *   seed        the synthetic world, on the first three titles (by id)
 *   finish      finish the first going title through the real repository, then the reward round and the story reconcile
 *   reconcile   the start-up reconcile again
 *   backup      a real backup now: FILE_VERSION, FILE_STORY (the section's fingerprint, or none)
 *   touch       changes the canon (a frontier for a made-up title), so a restore must really bring the backup back
 *   restore     restores the newest backup file through the real restore engine: RESTORE=<result>
 *   get (always last): DB (story.db exists), ACTIVE, ENTS, OWED, UNLOCKED, VISIBLE (unlocked nodes), FP (the canon's
 *   fingerprint, 16 chars), LEAK (the locked marker found in what the wall shows or in the crash log: must be 0)
 */
object P501Hooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "on" -> Story.update(app) { StoryRules.activate(it, System.currentTimeMillis()) }
            "seed" -> {
                val ids = app.repo.allItemsOnce().map { it.id }.sorted()
                val going = app.repo.activeNow().minByOrNull { it.id }?.id
                val three = (listOfNotNull(going) + ids.filter { it != going }).take(3)
                if (three.size == 3 && Story.readForBackup(app).nodes.isEmpty()) Story.update(app) { SyntheticWorld.build(it, it.storyFrom, three, mediaPos = 1.0) }
                line("SEEDED", three.size == 3)
            }
            "finish" -> {
                val item = app.repo.activeNow().minByOrNull { it.id }
                line("FINISHED", if (item == null) "none" else if (app.repo.finish(item.id) != null) "ok" else "refused")
                app.rpgStore.process()
                Story.reconcile(app)
            }
            "reconcile" -> Story.reconcile(app)
            "touch" -> Story.update(app) { StoryRules.raiseFrontiers(it, listOf(com.hobbies.tracker.story.Frontier(999_999_999L, 1, 1.0))) }
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val i = newest()?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                line("FILE_STORY", i?.let { BackupFormat.storyOf(it.data) }?.takeIf { !it.isEmpty }?.let { StoryBackup.fingerprint(it).take(16) } ?: "none")
            }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
            }
        }
        val s = Story.readForBackup(app)
        val v = Story.visibleStory(app)
        val crash = listOf("last_crash.txt", "last_error.txt").joinToString("\n") { n -> File(app.filesDir, n).takeIf { it.exists() }?.readText().orEmpty() }
        line("DB", Story.exists(app))
        line("ACTIVE", s.active)
        line("ENTS", s.ents.size)
        line("OWED", v.owed)
        line("UNLOCKED", s.unlocks.size)
        line("VISIBLE", v.nodes.size)
        line("FP", if (s.isEmpty) "empty" else StoryBackup.fingerprint(s).take(16))
        line("LEAK", listOf(v.toString(), crash).count { it.contains(SyntheticWorld.LOCKED_MARK) })
    }
}

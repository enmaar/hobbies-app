package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.PendingRelease
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Releases
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.ReleaseAlerts
import com.hobbies.tracker.system.ReleaseStore
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Hobbies Test only (P4-05, D118–D123). Lives in src/debug like [TestHooks]; the real app doesn't contain it. Every title
 * it makes is synthetic ("P405 …"); no key, account or network is used: provider answers are recorded fake answers fed
 * through the real release checker ([ReleaseAlerts.run]) and the real phone-only store (releases.json).
 *
 *   test_p405 run – synthetic provider sequences (high-water, game out/not out/out, consumed before the digest, off/on,
 *                   different-save restore through the real [Backups.restore], same save kept, date scope, file version).
 */
object P405Hooks {
    suspend fun step(app: Context, step: String, out: StringBuilder) {
        when (step) {
            "run" -> run(app, out)
            else -> out.append("P405=unknown step\n")
        }
    }

    private fun ani(next: Int, at: Long) =
        """{"data":{"Media":{"title":{"english":"P405 Anime"},"status":"RELEASING","episodes":48,"nextAiringEpisode":{"episode":$next,"airingAt":$at}}}}"""

    /** Review B-F1: AniList on a break: still airing but no next episode, so no count (an incomplete answer). */
    private const val ANI_NO_NEXT = """{"data":{"Media":{"title":{"english":"P405 Anime"},"status":"HIATUS","episodes":48,"nextAiringEpisode":null}}}"""

    private fun steam(out: Boolean) =
        """{"9103":{"success":true,"data":{"name":"P405 Game","release_date":{"coming_soon":${!out},"date":"${if (out) "8 Dec, 2026" else "Q2 2027"}"}}}}"""

    private suspend fun run(app: Context, out: StringBuilder) {
        val repo = app.repo
        val zone = ZoneId.systemDefault()
        val stamp = System.currentTimeMillis()
        val future = stamp / 1000 + 3 * 24 * 3600L
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }

        val aId = repo.add("P405 Anime $stamp", MediaType.ANIME, Moment.BEDTIME)
        repo.save(repo.get(aId)!!.copy(source = "anilist", externalId = "9101", episode = 10))
        repo.moveTo(aId, Place.CAUGHT_UP)
        val gId = repo.add("P405 Game $stamp", MediaType.GAME, Moment.DECK, someday = true)
        repo.save(repo.get(gId)!!.copy(source = "steam", externalId = "9103"))
        val mine = setOf(aId, gId)
        val all = repo.allItemsOnce()
        // Only this check's titles are followed (every other title is switched off in the test app's release file).
        ReleaseStore.update(app) { f0 ->
            var f = Releases.setEnabled(f0.copy(enabled = false), true).copy(notified = emptyList(), lastDigestDay = "")
            all.filter { it.id !in mine && Releases.eligible(it) }.forEach { f = f.withWatch(it.id, f.watch(it.id).copy(follow = false)) }
            f
        }
        var aniNext = 11
        var steamOut = false
        var noNext = false
        suspend fun check() = ReleaseAlerts.run(app, TestHooks.B25Fetch(mapOf(
            "https://graphql.anilist.co" to if (noNext) ANI_NO_NEXT else ani(aniNext, future),
            "https://store.steampowered.com/api/appdetails" to steam(steamOut),
        )), pause = 0, digest = false).queued
        suspend fun f() = ReleaseStore.get(app)
        suspend fun a() = repo.get(aId)!!

        line("FILE_VERSION", f().version)
        // D118: 10 (baseline) -> 8 (provider correction) -> 10 -> 11: one alert, for 11 only.
        line("HW_BASELINE_QUEUED", check())
        aniNext = 9; line("HW_LOWER_QUEUED", check())
        line("HW_HIGH_KEPT", f().watch(a()).high)
        aniNext = 11; line("HW_BACK_QUEUED", check())
        aniNext = 12; line("HW_RISE_QUEUED", check())
        line("HW_IDS", f().pending.filter { it.itemId == aId }.joinToString(",") { it.id })
        // Game: not out (baseline) -> out -> digest -> not out -> out: announced once.
        steamOut = true; line("GAME_OUT_QUEUED", check())
        val today = LocalDate.now(zone)
        val at1830 = today.atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
        val plan = Releases.digest(f(), repo.allItemsOnce(), at1830, zone, quiet = false, driving = false)
        line("DIGEST_LINES", plan?.lines?.size ?: 0)
        if (plan != null) ReleaseStore.update(app) { Releases.afterDigest(it, plan, today).copy(lastDigestDay = "") }
        steamOut = false; line("GAME_NOT_OUT_QUEUED", check())
        steamOut = true; line("GAME_AGAIN_QUEUED", check())
        // D118: even without the list of announced ids, a lower count and a rise back never repeat an alert.
        ReleaseStore.update(app) { it.copy(notified = emptyList()) }
        aniNext = 10; check(); aniNext = 12
        line("HW_NO_LIST_REPEAT_QUEUED", check())

        // D119: two new (12, 13 out; high 11), you watch 12 -> the line says only 13; you watch 13 -> it leaves the queue.
        aniNext = 14; line("CONSUME_QUEUED", check())
        repo.save(a().copy(episode = 12))
        val items1 = repo.allItemsOnce()
        line("CONSUME_PARTIAL_LINE", Releases.digest(f(), items1, at1830, zone, false, false)?.lines?.firstOrNull()?.substringAfter(": "))
        repo.save(a().copy(episode = 13))
        val consumedId = f().pending.firstOrNull { it.itemId == aId }?.id
        val items2 = repo.allItemsOnce()
        ReleaseStore.update(app) { Releases.dropConsumed(it, items2) }
        line("CONSUMED_DROPPED", f().pending.none { it.itemId == aId })
        line("CONSUMED_REMEMBERED", consumedId != null && consumedId in f().notified)
        line("CONSUMED_NO_DIGEST", Releases.digest(f(), repo.allItemsOnce(), at1830, zone, false, false) == null)
        line("CONSUMED_RECHECK_QUEUED", check())

        // D120: off -> releases happen -> on: the old queue is cleared and the next answer is a silent baseline.
        aniNext = 15; check()
        line("OFF_BEFORE_PENDING", f().pending.count { it.itemId == aId })
        ReleaseStore.setEnabled(app, false)
        aniNext = 17; line("OFF_CHECKED", check())
        line("OFF_QUEUE_KEPT", f().pending.count { it.itemId == aId })
        ReleaseStore.setEnabled(app, true)
        line("REENABLE_QUEUE_EMPTY", f().pending.isEmpty())
        line("REENABLE_REBASE", f().watch(a()).rebase)
        // Review B-F1: an answer without a count first (on a break) doesn't end the fresh start.
        noNext = true; line("REENABLE_INCOMPLETE_QUEUED", check())
        line("REENABLE_STILL_REBASE", f().watch(a()).rebase)
        noNext = false
        line("REENABLE_QUEUED", check())
        aniNext = 18; line("REENABLE_NEXT_QUEUED", check())

        // D121: game dates say where they come from.
        line("SCOPE_STEAM", Releases.dateScope(repo.get(gId)!!, f().watch(repo.get(gId)!!).link ?: Releases.linkFor(repo.get(gId)!!, f().watch(gId), false)))
        line("SCOPE_RAWG", Releases.dateScope(repo.get(gId)!!, com.hobbies.tracker.data.ReleaseLink("rawg", "1")))

        // D123: a different save restored through the real restore: the title under the anime's number is another
        // save's title (other added-at moment) -> its release memory and queue are dropped. Then the real save comes back
        // (same save: the game's memory is kept).
        line("BEFORE_RESTORE_PENDING_ANIME", f().pending.count { it.itemId == aId })
        line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
        val file = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        val ins = file?.let { Backups.inspectFile(it) }
        if (ins !is Inspection.Ok) { line("ERROR", "no backup to restore"); return }
        val original = ins.data
        val other = BackupFormat.seal(original.copy(items = original.items.map { if (it.id == aId) it.copy(title = "P405 Other save $stamp", addedAt = it.addedAt + 1) else it }))
        val gameHigh = f().watch(repo.get(gId)!!).gameOut
        line("OTHER_SAVE_RESTORE", Backups.restore(app, other).javaClass.simpleName)
        val afterOther = f()
        line("OTHER_SAVE_MEMORY_DROPPED", afterOther.watch(aId).info == null && afterOther.watch(aId).high == null)
        line("OTHER_SAVE_QUEUE_DROPPED", afterOther.pending.none { it.itemId == aId })
        line("SAME_TITLE_KEPT", afterOther.watch(repo.get(gId)!!).gameOut == gameHigh && afterOther.watch(gId).info != null)
        line("OTHER_SAVE_BASELINE_QUEUED", check())
        line("BACK_RESTORE", Backups.restore(app, original).javaClass.simpleName)
        line("BACK_TITLE", repo.get(aId)?.title?.startsWith("P405 Anime") == true)

        // Review round 2 (N1): while a restore / recovery holds the guard, the digest path changes nothing.
        val beforeGuard = f()
        RestoreGuard.active = true
        val postedDuringGuard = try { ReleaseAlerts.postIfDue(app, at1830) } finally { RestoreGuard.active = false }
        line("GUARD_NO_POST", postedDuringGuard == 0 && f() == beforeGuard)

        // Caught-up title never moved, finished or logged by any of this (D88).
        val aa = repo.get(aId)!!
        line("CAUGHT_UP_UNCHANGED", aa.place == Place.CAUGHT_UP && aa.finishedAt == null)
        line("NO_LOGS", repo.allLogsOnce().none { it.itemId in mine })
        line("ONE_PICK_PER_MOMENT", repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 })
        line("PENDING_IDS_STABLE", f().pending.map(PendingRelease::id).let { it.size == it.toSet().size })
        line("FILE_VERSION_SAVED", File(app.filesDir, ReleaseStore.FILE).readText().contains("\"version\":${Releases.FILE_VERSION}"))
    }
}

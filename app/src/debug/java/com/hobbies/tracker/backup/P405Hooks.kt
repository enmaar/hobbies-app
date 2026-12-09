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
import kotlinx.coroutines.async
import java.time.LocalDate
import java.time.ZoneId

/**
 * Hobbies Test only (P4-05, D118–D123). Lives in src/debug like [TestHooks]; the real app doesn't contain it. Every title
 * it makes is synthetic ("P405 …"); no key, account or network is used: provider answers are recorded fake answers fed
 * through the real release checker ([ReleaseAlerts.run]) and the real phone-only store (releases.json).
 *
 *   test_p405 run      – synthetic provider sequences (high-water, game out/not out/out, consumed before the digest, off/on,
 *                        different-save restore through the real [Backups.restore], same save kept, date scope, file version).
 *   test_p405 closeout – the closeout corrections on the device: a TVmaze season recount, Steam's empty release date,
 *                        a title leaving and coming back between checks (the library observer), and a real restore of
 *                        another save overtaking a running check whose provider answer is held back.
 *   test_p405 upgrade  – after updating over an older build (smoke update step): the release file that build left behind
 *                        (B25 format) is read, migrated and checked, and the same answers announce nothing twice.
 */
object P405Hooks {
    suspend fun step(app: Context, step: String, out: StringBuilder) {
        when (step) {
            "run" -> run(app, out)
            "closeout" -> closeout(app, out)
            "upgrade" -> upgrade(app, out)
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

    // ------------------------------------------------------------------ closeout (external review 8.2)

    private fun tvShow(per: List<Int>) = mapOf(
        "https://api.tvmaze.com/shows/9102/seasons" to per.indices.joinToString(",", "[", "]") { k -> """{"number":${k + 1},"episodeOrder":${if (k == per.lastIndex) 10 else per[k]}}""" },
        "https://api.tvmaze.com/shows/9102" to """{"id":9102,"name":"P405 Series","status":"Running","_embedded":{"previousepisode":{"season":${per.size},"number":${per.last()}}}}""",
    )

    private fun steam2(body: String) = """{"9104":{"success":true,"data":{"name":"P405 Game 2","release_date":$body}}}"""

    private suspend fun closeout(app: Context, out: StringBuilder) {
        val repo = app.repo
        val zone = ZoneId.systemDefault()
        val stamp = System.currentTimeMillis()
        val future = stamp / 1000 + 3 * 24 * 3600L
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }

        val sId = repo.add("P405 Series $stamp", MediaType.SERIES, Moment.BEDTIME)
        repo.save(repo.get(sId)!!.copy(source = "tvmaze", externalId = "9102", season = 2, episode = 1))
        repo.moveTo(sId, Place.UP_NEXT)
        val gId = repo.add("P405 Game 2 $stamp", MediaType.GAME, Moment.DECK, someday = true)
        repo.save(repo.get(gId)!!.copy(source = "steam", externalId = "9104"))
        val aId = repo.add("P405 Away $stamp", MediaType.ANIME, Moment.BEDTIME)
        repo.save(repo.get(aId)!!.copy(source = "anilist", externalId = "9105", episode = 10))
        repo.moveTo(aId, Place.CAUGHT_UP)
        val mine = setOf(sId, gId, aId)
        val all = repo.allItemsOnce()
        ReleaseStore.update(app) { f0 ->
            var f = Releases.setEnabled(f0.copy(enabled = false), true).copy(notified = emptyList(), lastDigestDay = "")
            all.filter { it.id !in mine && Releases.eligible(it) }.forEach { f = f.withWatch(it, f.watch(it).copy(follow = false)) }
            f
        }
        var per = listOf(10, 1)
        var steamBody = """{"coming_soon":true,"date":"Q2 2027"}"""
        var aniNext = 11
        fun answers(): Map<String, Any> = tvShow(per) + mapOf(
            "https://store.steampowered.com/api/appdetails" to steam2(steamBody),
            "https://graphql.anilist.co" to ani(aniNext, future),
        )
        suspend fun check() = ReleaseAlerts.run(app, TestHooks.B25Fetch(answers()), pause = 0, digest = false).queued
        suspend fun f() = ReleaseStore.get(app)
        line("FILE_VERSION", f().version)

        // Correction 3: TVmaze recounts season 1 between checks: S2 E2 and S2 E3 are each announced once.
        val tv = listOf(listOf(10, 1), listOf(10, 2), listOf(11, 2), listOf(11, 3)).map { per = it; check() }
        line("TV_QUEUED", tv.joinToString(","))
        line("TV_IDS", f().pending.filter { it.itemId == sId }.map { it.id }.sorted().joinToString(","))

        // Correction 4: Steam answers "release_date": {} (no state): unknown, never "out"; the real release still alerts.
        steamBody = "{}"; line("STEAM_EMPTY_QUEUED", check())
        val g = repo.get(gId)!!
        line("STEAM_EMPTY_UNKNOWN", f().watch(g).info?.released == null && !f().watch(g).gameOut && f().watch(g).based)
        steamBody = """{"coming_soon":false,"date":"8 Dec, 2026"}"""; line("STEAM_OUT_QUEUED", check())

        // Correction 5: the anime leaves its list and comes back between two checks (the library observer sees both):
        // what came out meanwhile stays silent, the next new episode alerts.
        repo.moveTo(aId, Place.SOMEDAY)
        var away = false
        repeat(20) { if (!away) { kotlinx.coroutines.delay(250); away = f().watch(repo.get(aId)!!).rebase } }
        line("AWAY_REBASE", away)
        repo.moveTo(aId, Place.CAUGHT_UP)
        kotlinx.coroutines.delay(500)
        aniNext = 13; line("AWAY_RETURN_QUEUED", check())
        aniNext = 14; line("AWAY_NEXT_QUEUED", check())
        line("AWAY_IDS", f().pending.filter { it.itemId == aId }.joinToString(",") { it.id })

        // Correction 1: a check is running (its provider answer held back) when another save is restored: the series'
        // number now holds another title. Right after the restore you link that title and switch the anime off. The
        // check then finishes: none of that is undone, and the game's queue and digest are intact.
        line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
        val file = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        val ins = file?.let { Backups.inspectFile(it) }
        if (ins !is Inspection.Ok) { line("ERROR", "no backup to restore"); return }
        val original = ins.data
        val other = BackupFormat.seal(original.copy(items = original.items.map { if (it.id == sId) it.copy(title = "P405 Other series $stamp", addedAt = it.addedAt + 1) else it }))
        val asked = java.util.concurrent.CountDownLatch(1)
        val go = java.util.concurrent.CountDownLatch(1)
        aniNext = 20; per = listOf(11, 5)
        val held = object : com.hobbies.tracker.net.Fetch {
            val inner = TestHooks.B25Fetch(answers())
            private fun hold() { asked.countDown(); go.await(60, java.util.concurrent.TimeUnit.SECONDS) }
            override fun get(url: String): String { hold(); return inner.get(url) }
            override fun post(url: String, body: String): String { hold(); return inner.post(url, body) }
        }
        val running = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { ReleaseAlerts.run(app, held, pause = 0, digest = false) }
        line("CHECK_HELD", asked.await(20, java.util.concurrent.TimeUnit.SECONDS))
        val gameQueue = f().pending.filter { it.itemId == gId }.map { it.id }
        val seriesA = repo.get(sId)!!
        line("OTHER_SAVE_RESTORE", Backups.restore(app, other).javaClass.simpleName)
        val otherTitle = repo.get(sId)!!
        val pick = com.hobbies.tracker.data.ReleaseLink("tvmaze", "9999", "Other")
        ReleaseStore.link(app, otherTitle, pick)
        ReleaseStore.setFollow(app, repo.get(aId)!!, false)
        // Review A-F5: let the library observer settle after the restore and these edits before taking the "before" state.
        kotlinx.coroutines.delay(1500)
        val before = f()
        go.countDown()
        val r = runCatching { running.await() }
        line("HELD_CHECK_FINISHED", r.isSuccess)
        val after = f()
        line("B_LINK_KEPT", after.watch(otherTitle).link == pick)
        line("B_SWITCH_KEPT", after.watch(repo.get(aId)!!).follow == false)
        line("B_QUEUE_KEPT", after.pending.filter { it.itemId == gId }.map { it.id } == gameQueue && gameQueue.isNotEmpty())
        // What a stale check could change: links, switches, snoozes, answers, highs and the queue (not the observer's own
        // rebaseline bookkeeping).
        fun view(x: com.hobbies.tracker.data.ReleaseFile) = x.titles.mapValues { (_, w) -> listOf(w.link, w.follow, w.snoozeUntil, w.info, w.high, w.hiS, w.hiE, w.gameOut, w.okAt) } to x.pending.map { it.id }
        line("B_UNCHANGED_BY_STALE_CHECK", view(after) == view(before))
        val today = LocalDate.now(zone)
        val at1830 = today.atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
        val bLines = Releases.digest(after, repo.allItemsOnce(), at1830, zone, false, false)?.lines.orEmpty()
        line("B_DIGEST_GAME", bLines.any { it.startsWith("P405 Game 2") && it.endsWith("is out 🎮") })

        // Closeout round 2 (correction 1): a screen or notification still holding save A's series (same number, now
        // another title): unlink, switch, snooze and the notification's Snooze are all refused; B keeps its link.
        line("A_UNLINK_REFUSED", !ReleaseStore.unlink(app, seriesA))
        line("A_SWITCH_REFUSED", !ReleaseStore.setFollow(app, seriesA, false))
        line("A_SNOOZE_REFUSED", !ReleaseStore.snooze(app, seriesA))
        line("A_NOTIFICATION_SNOOZE_REFUSED", !ReleaseAlerts.snoozeFromNotification(app, sId, Releases.fingerprint(seriesA)) && !ReleaseAlerts.snoozeFromNotification(app, sId, null))
        val afterA = f()
        line("B_KEPT_AFTER_A_ACTIONS", afterA.watch(otherTitle).link == pick && afterA.watch(otherTitle).snoozeUntil == 0L && afterA.watch(otherTitle).follow == after.watch(otherTitle).follow && afterA.pending == after.pending)
        line("B_OWN_SNOOZE_WORKS", ReleaseStore.snooze(app, otherTitle) && f().watch(otherTitle).snoozeUntil > 0)
        line("BACK_RESTORE", Backups.restore(app, original).javaClass.simpleName)
        line("BACK_TITLE", repo.get(sId)?.title?.startsWith("P405 Series") == true)
        line("NO_LOGS", repo.allLogsOnce().none { it.itemId in mine })
        line("ONE_PICK_PER_MOMENT", repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 })

        // Closeout round 2 (correction 3): the series (fresh memory after the two restores) gets its baseline, then leaves
        // its list and comes straight back (two writes, read at once, before the library observer has had its turn):
        // the write hook has marked it away, the episode that came out meanwhile stays silent, the next one alerts.
        per = listOf(11, 5); line("FAST_BASELINE_QUEUED", check())
        repo.moveTo(sId, Place.ABANDONED)
        repo.moveTo(sId, Place.UP_NEXT)
        line("FAST_AWAY_REBASE", f().watch(repo.get(sId)!!).rebase)
        per = listOf(11, 6); line("FAST_AWAY_SILENT", check())
        per = listOf(11, 7); line("FAST_AWAY_NEXT_QUEUED", check())
        line("FILE_VERSION_SAVED", File(app.filesDir, ReleaseStore.FILE).readText().contains("\"version\":${Releases.FILE_VERSION}"))
    }

    /**
     * After updating over an older build (P4-04 build 251 in the closeout run) whose B25 scenario left a populated
     * release file behind: it reads as that format, migrates without announcing anything, keeps every switch, snooze,
     * announced id and queued release, and the same provider answers queue nothing a second time.
     */
    private suspend fun upgrade(app: Context, out: StringBuilder) {
        val repo = app.repo
        val zone = ZoneId.systemDefault()
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        // Internal review A-F1: the app has already started (and migrated) by the time a hook runs, so the older build's
        // file is read from the copy the smoke script made on the device before the update.
        val raw = File(app.filesDir, "releases_prev.json").takeIf { it.exists() }?.readText()
        if (raw == null) { line("ERROR", "no copy of the older build's release file"); return }
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(com.hobbies.tracker.data.ReleaseFile.serializer(), raw)
        line("OLD_VERSION", old.version)
        line("OLD_TITLES", old.titles.size)
        line("OLD_NOTIFIED", old.notified.size)
        line("OLD_PENDING", old.pending.size)
        val f = ReleaseStore.get(app)
        val ids0 = repo.allItemsOnce().map { it.id.toString() }.toSet()
        line("MIGRATED_VERSION", f.version)
        line("ENABLED_KEPT", f.enabled == old.enabled)
        line("NOTIFIED_KEPT", f.notified == old.notified)
        line("PENDING_KEPT", f.pending.map { it.id } == old.pending.filter { it.itemId.toString() in ids0 }.map { it.id })
        line("SWITCHES_KEPT", old.titles.filterKeys { it in ids0 }.all { (k, w) -> f.titles[k]?.follow == w.follow && f.titles[k]?.snoozeUntil == w.snoozeUntil })
        val linked = f.titles.filter { it.value.info != null }
        // Closeout round 2 (correction 2): a cancelled answer is not a baseline; every trusted one is.
        line("BASELINES_KEPT", linked.isNotEmpty() && linked.values.filter { it.info?.cancelled != true }.all { it.based })
        line("HIGH_AT_LEAST_LAST", linked.values.all { w -> w.info?.out == null || (w.high ?: -1) >= w.info!!.out!! })
        val items = repo.allItemsOnce()
        val b25 = items.filter { it.title.startsWith("B25 ") }
        val anime = b25.firstOrNull { it.type == MediaType.ANIME }
        val show = b25.firstOrNull { it.type == MediaType.SERIES }
        if (anime == null || show == null) { line("ERROR", "no B25 titles from the older build"); return }
        line("SERIES_POSITION", f.watch(show).let { "${it.hiS}/${it.hiE}" })
        // The answers the older build saw last: nothing is announced again.
        val future = System.currentTimeMillis() / 1000 + 3 * 24 * 3600L
        fun answers(aniOut: Int, prevEp: Int): Map<String, Any> = mapOf(
            "https://graphql.anilist.co" to """{"data":{"Media":{"title":{"english":"B25 Anime"},"status":"RELEASING","episodes":24,"nextAiringEpisode":{"episode":${aniOut + 1},"airingAt":$future}}}}""",
            "https://api.tvmaze.com/shows/9002/seasons" to """[{"number":1,"episodeOrder":10}]""",
            "https://api.tvmaze.com/shows/9002" to """{"id":9002,"name":"B25 Show","status":"Running","_embedded":{"previousepisode":{"season":1,"number":$prevEp}}}""",
            "https://store.steampowered.com/api/appdetails" to """{"9003":{"success":true,"data":{"name":"B25 Game","release_date":{"coming_soon":false,"date":"8 Dec, 2026"}}}}""",
            "https://api.mangaupdates.com/v1/series/9004" to """{"series_id":9004,"title":"B25 Manga","latest_chapter":102,"completed":false}""",
        )
        suspend fun run(a: Map<String, Any>) = ReleaseAlerts.run(app, TestHooks.B25Fetch(a), pause = 0, digest = false)
        val pendingBefore = ReleaseStore.get(app).pending.map { it.id }
        line("REPEAT_QUEUED", run(answers(7, 4)).queued)
        line("PENDING_AFTER_REPEAT", ReleaseStore.get(app).pending.map { it.id }.filter { it !in pendingBefore }.joinToString(","))
        // A genuinely new episode after the update still alerts, under the new series identity.
        line("RISE_QUEUED", run(answers(8, 5)).queued)
        line("RISE_IDS", ReleaseStore.get(app).pending.map { it.id }.filter { it !in pendingBefore }.sorted().joinToString(","))
        // B25 entries still queued (no first-new count known): the digest line claims no number.
        val g = ReleaseStore.get(app)
        val legacy = g.pending.filter { it.base == null && it.from == null && !it.id.endsWith(":out") }
        line("LEGACY_PENDING", legacy.size)
        val today = LocalDate.now(zone)
        val at1830 = today.atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
        val unsnoozed = g.copy(lastDigestDay = "", titles = g.titles.mapValues { it.value.copy(snoozeUntil = 0, follow = null) })
        val lines = Releases.digest(unsnoozed, repo.allItemsOnce(), at1830, zone, false, false)?.lines.orEmpty()
        line("DIGEST_LINES", lines.joinToString(" | "))
        val legacyTitles = legacy.mapNotNull { p -> items.firstOrNull { it.id == p.itemId } }.map { Releases.shortTitle(it.title) }
        line("LEGACY_LINES_HONEST", lines.filter { l -> legacyTitles.any { l.startsWith(it) } }.none { Regex(": \\d+ new").containsMatchIn(it) })
        line("FILE_VERSION_SAVED", File(app.filesDir, ReleaseStore.FILE).readText().contains("\"version\":${Releases.FILE_VERSION}"))
    }
}

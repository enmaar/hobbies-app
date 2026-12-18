package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.generation.GenState
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.MediaJobs
import com.hobbies.tracker.generation.MediaListJobs
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.MediaCards
import com.hobbies.tracker.rpg.MediaLists
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * Media cards C1/C2 (D650–D657), Hobbies Test only: a made-up title ("MCC Saga") gets its list through the real C2 list
 * pass ([MediaListJobs.pass]: `cardlist` + `cardcheck` on the free in-app mock text routes, strict reading, settle, caps,
 * install, format 31 backs), then its owned cards are painted on the free mock picture route ([MediaJobs.pump]). No AI and
 * no money. KEY=value lines; never prints card names. Commands, in order:
 *   reset    takes back this hook's title (by its saved id), removes it and its list
 *   add      adds the made-up manga (100 chapters) at chapter 1 (started): WANTED (it wants a list)
 *   list     list passes until it is frozen (at most 4): ASKED, CHECKS, INSTALLED, LIST (ok|none), CARDS, BACKS (cards with a
 *            reason), SPOILERS_OK (D656), KEPT (files left: 0), WAITING
 *   again    one more pass: ASKED=0, INSTALLED=0 (nothing asked again)
 *   lose     M4: the list is taken out of the save (as an older restore would): SETS=0
 *   back     passes again: REDELIVERED >= 1, SAME (the identical list comes back, free), ASKED=0
 *   round    one reward round (the start's cards are earned)
 *   refuse   review C1 (D655 on the device): the mock's budget is reset and other queued work drained first; then ONE owned
 *            card's round 1 is planned alone and the mock refuses both its tries for free: OTHER_ASKABLE, R1_REFUSED
 *   paint    one picture pass: JOBS, READY, GENTLE (round 2 jobs), PICTURES (owned cards with a painted picture),
 *            ALL_PAINTED, ONE_EACH (one job per card, plus at most its one gentle round)
 *   repaint  one more pass: the same lines (JOBS unchanged = nothing asked again)
 *   fail     C3a (D659): a second made-up title ("MCC Saga Two") is asked, its list request is cancelled before it is sent;
 *            two passes: ASKED=0 (never asked again by itself), ENDED=true, RETRYABLE=1
 *   retry    the owner's "Try again" for it: RETRIED=1, then passes: INSTALLED=1, RETRYABLE=0
 * Always printed last: ON, SETS, OWNED, PROBLEM, INVARIANT, CLOUD_CLEAN, MADE.
 */
object MediaCHooks {
    private const val TITLE = "MCC Saga"

    private fun idsFile(c: Context) = File(c.filesDir, "test-mediac-ids.txt")
    private fun made(c: Context): Set<Long> = runCatching { idsFile(c).readLines().mapNotNull { it.trim().toLongOrNull() }.toSet() }.getOrDefault(emptySet())
    private fun remember(c: Context, ids: Set<Long>) { idsFile(c).writeText(ids.sorted().joinToString("\n")) }

    private var listPrint: String? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        val repo = app.repo
        suspend fun mine() = made(app).let { ids -> repo.allItemsOnce().filter { it.id in ids } }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "reset" -> {
                val ids = made(app)
                store.updateForTest { st -> MediaCards.wipe(st, System.currentTimeMillis(), ids) }
                ids.forEach { id -> repo.get(id)?.let { repo.delete(id) } }
                remember(app, emptySet())
                MediaCards.publish(store.state.value, repo.allItemsOnce())
            }
            "add" -> {
                if (mine().none { it.title == TITLE }) {
                    val id = repo.add(TITLE, MediaType.MANGA, Moment.QUICK, someday = true)
                    remember(app, made(app) + id)
                    val now = System.currentTimeMillis()
                    repo.save(repo.get(id)!!.copy(totalChapters = 100, chapter = 1, status = Status.ACTIVE, startedAt = now, lastActivityAt = now))
                }
                val ids = made(app)
                line("WANTED", MediaLists.wanted(store.state.value, repo.allItemsOnce()).count { it.id in ids })
            }
            "list", "again", "back" -> list(app, cmd, made(app), ::line)
            "fail", "retry" -> failRetry(app, cmd, ::line)
            "lose" -> store.updateForTest { st -> MediaCards.wipe(st, System.currentTimeMillis(), made(app)) }
            "round" -> line("ROUND", store.process())
            "refuse" -> refuse(app, made(app), ::line)
            "paint", "repaint" -> {
                line("PAINTED", MediaJobs.pump(app))
                val h = Generation.history(app)
                val ids = made(app)
                val jobs = Generation.get(app)?.jobs().orEmpty().filter { j -> j.history == h && MediaJobs.parse(j.targetAsset)?.first in ids }
                val owned = MediaJobs.owned(store.state.value).filter { it.first in ids }
                val pics = MediaJobs.pictures.value
                line("JOBS", jobs.size)
                line("READY", jobs.count { it.state == GenState.READY })
                line("GENTLE", jobs.count { MediaJobs.parse(it.targetAsset)?.third == 2 })
                line("PICTURES", owned.count { (i, o) -> MediaCards.cardOf(i, o) in pics })
                // Every owned card painted, one job per card plus its gentle round (never a third), files readable.
                line("ALL_PAINTED", owned.isNotEmpty() && owned.all { (i, o) -> pics[MediaCards.cardOf(i, o)]?.let { File(it).isFile } == true })
                line("ONE_EACH", jobs.size == owned.size + jobs.count { MediaJobs.parse(it.targetAsset)?.third == 2 } &&
                    jobs.none { j -> jobs.count { it.targetAsset == j.targetAsset && it.ordinal == j.ordinal && it.attempt == j.attempt } > 1 })
            }
            else -> {}
        }
        val st = store.state.value
        val ids = made(app)
        line("ON", MediaCards.approved)
        line("SETS", st.cards.media.sets.keys.count { it in ids })
        line("OWNED", MediaJobs.owned(st).count { it.first in ids })
        line("PROBLEM", Cards.problem(st) ?: "none")
        line("INVARIANT", Cards.invariant(st))
        val cloud = kotlinx.serialization.json.Json.encodeToString(com.hobbies.tracker.rpg.CardBook.serializer(), Cards.forCloud(st.cards))
        line("CLOUD_CLEAN", Cards.forCloud(st.cards).media.empty && !cloud.contains("Mock figure") && !cloud.contains(TITLE))
        line("MADE", ids.size)
    }

    private suspend fun list(app: Context, cmd: String, ids: Set<Long>, line: (String, Any?) -> Unit) {
        val store = app.rpgStore
        if (cmd == "list") calm(app, line)
        var p = MediaListJobs.Pass()
        repeat(if (cmd == "again") 1 else 4) {
            if (cmd != "again" && store.state.value.cards.media.sets.keys.any { it in ids }) return@repeat
            val r = MediaListJobs.pass(app, only = ids)
            p = MediaListJobs.Pass(p.asked + r.asked, p.checks + r.checks, p.installed + r.installed, p.refused + r.refused, p.redelivered + r.redelivered, r.waiting)
        }
        line("ASKED", p.asked); line("CHECKS", p.checks); line("INSTALLED", p.installed); line("REFUSED", p.refused)
        line("REDELIVERED", p.redelivered); line("WAITING", p.waiting)
        val set = store.state.value.cards.media.sets.entries.firstOrNull { it.key in ids }?.value
        line("LIST", if (set != null) "ok" else "none")
        if (set != null) {
            line("CARDS", set.cards.size)
            line("BACKS", set.cards.count { it.why.isNotEmpty() })
            // D656 both ways: no spoiler below Legendary or before 40 %, and every Legendary+ card from 60 % on is one.
            line("SPOILERS_OK", set.cards.none { it.spoiler && (Rarity.valueOf(it.rarity).ordinal < Rarity.LEGENDARY.ordinal || it.step < 40) } &&
                set.cards.all { it.spoiler || Rarity.valueOf(it.rarity).ordinal < Rarity.LEGENDARY.ordinal || it.step < 60 })
            val print = set.cards.map { Triple(it.ord, it.name.hashCode(), it.rarity) }.toString()
            if (cmd == "list") listPrint = print
            if (cmd == "back") line("SAME", listPrint != null && print == listPrint)
        }
        line("KEPT", java.io.File(app.noBackupFilesDir, "media-lists").listFiles()?.count { !it.name.endsWith(".refused") } ?: 0)
    }

    private suspend fun failRetry(app: Context, cmd: String, line: (String, Any?) -> Unit) {
        val q = Generation.text(app) ?: run { line("RETRIED", "no-queue"); return }
        val h = Generation.history(app) ?: return
        val store = app.rpgStore
        val repo = app.repo
        val files = MediaListJobs.Files(File(app.noBackupFilesDir, "media-lists"))
        val two = "MCC Saga Two"
        var id = repo.allItemsOnce().firstOrNull { it.id in made(app) && it.title == two }?.id
        if (cmd == "fail" && id == null) {
            id = repo.add(two, MediaType.MANGA, Moment.QUICK, someday = true)
            remember(app, made(app) + id)
            val now = System.currentTimeMillis()
            repo.save(repo.get(id)!!.copy(totalChapters = 100, chapter = 1, status = Status.ACTIVE, startedAt = now, lastActivityAt = now))
        }
        val only = setOfNotNull(id)
        if (only.isEmpty()) { line("RETRIED", "none"); return }
        var asked = 0
        if (cmd == "fail") {
            asked += MediaListJobs.pass(app, runs = 0, only = only).asked
            val ent = MediaListJobs.listEnt(store.state.value.seed, id!!)
            q.jobs().filter { it.history == h && it.entitlementRef == ent && it.kind == MediaListJobs.LIST && !it.state.final }.forEach { q.cancel(it.jobId) }
            repeat(2) { asked += MediaListJobs.pass(app, only = only).asked }
            line("ASKED_AFTER_CANCEL", asked - 1)
            line("ENDED", files.ended(ent))
        } else {
            line("RETRIED", MediaListJobs.retry(q, files, store.state.value, repo.allItemsOnce().filter { it.id in only }, h))
            var inst = 0
            repeat(4) { if (store.state.value.cards.media.sets.keys.none { it == id }) inst += MediaListJobs.pass(app, only = only).installed }
            line("INSTALLED", inst)
        }
        line("RETRYABLE", MediaListJobs.retryable(q, files, store.state.value, repo.allItemsOnce().filter { it.id in only }, h).size)
    }

    /**
     * Earlier sections may have lowered the mock's ceiling, marked a provider down, left work queued or left script steps
     * unused (which would answer this hook's asks): reset, drain, and use the steps up with throwaway test jobs (the mock's
     * own file is an owner-merge money file, so it gets no test-only clear).
     */
    private suspend fun calm(app: Context, line: (String, Any?) -> Unit) {
        val q = Generation.get(app) ?: return
        val mock = Generation.mock(app) ?: return
        mock.setCeiling(2000); mock.setUnreachable(false)
        listOf("mock-provider", "mock-provider-b").forEach { mock.setDown(it, false) }
        val h = Generation.history(app)
        repeat(4) { if (q.jobs().any { it.history == h && it.state.askable }) q.runOnce() }
        var k = 0
        while (mock.state.script.isNotEmpty() && k < 12) {
            k++
            q.plan(com.hobbies.tracker.generation.GenRequest("hero", "test.mediac.drain-$k-${System.currentTimeMillis()}", "ent_test:mediac:drain-$k", route = "mock-hero"))
            q.runOnce()
        }
        line("LEFTOVER_SCRIPT", mock.state.script.size)
    }

    private suspend fun refuse(app: Context, ids: Set<Long>, line: (String, Any?) -> Unit) {
        val q = Generation.get(app) ?: run { line("R1_REFUSED", "no-queue"); return }
        val mock = Generation.mock(app) ?: run { line("R1_REFUSED", "no-mock"); return }
        val h = Generation.history(app)
        calm(app, line)
        line("OTHER_ASKABLE", q.jobs().count { it.history == h && it.state.askable })
        val first = MediaJobs.owned(app.rpgStore.state.value).firstOrNull { it.first in ids } ?: run { line("R1_REFUSED", "none-owned"); return }
        if (MediaJobs.due(q.jobs(), first.first, first.second, h) != 1) { line("R1_REFUSED", "already-planned"); return }
        mock.script("free_refusal", "free_refusal")
        q.plan(MediaJobs.request(first.first, first.second, 1)!!)
        repeat(3) { q.runOnce() }
        val r1 = q.jobs().filter { it.history == h && it.targetAsset == MediaJobs.target(first.first, first.second, 1) }.maxByOrNull { it.attempt }
        line("R1_REFUSED", r1?.state == GenState.PERMANENT_FAILURE)
    }
}

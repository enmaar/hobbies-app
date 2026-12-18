package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.generation.GenState
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.MediaJobs
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.MediaCards
import com.hobbies.tracker.rpg.MediaLists
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * Media cards C1 (D650–D655), Hobbies Test only: a made-up title ("MCC Saga") gets its list through the C1 pipeline (the
 * request texts, a strict reading of made-up mock answers, the D547 settle step with one re-ask, the caps) into part A's
 * [MediaCards.install], then its owned cards are painted on the free mock picture route ([MediaJobs.pump]). No AI and no
 * money: the "answers" are written here. KEY=value lines; never prints card names. Commands, in order:
 *   reset    takes back this hook's title (by its saved id), removes it and its list
 *   add      adds the made-up manga (100 chapters) at chapter 1 (started): WANTED (it wants a list)
 *   list     the pipeline on mock answers: BRIEF_OK, ASKED (cards re-asked once), LIST, CARDS, DEITY, LEGENDARY, STEPS
 *   again    the same once more: LIST=exists (a list is written once)
 *   round    one reward round (the start's cards are earned)
 *   refuse   review C1 (D655 on the device): the mock's budget is reset and other queued work drained first; then ONE owned
 *            card's round 1 is planned alone and the mock refuses both its tries for free: OTHER_ASKABLE, R1_REFUSED
 *   paint    one picture pass: JOBS, READY, GENTLE (round 2 jobs), PICTURES (owned cards with a painted picture),
 *            ALL_PAINTED, ONE_EACH (one job per card, plus at most its one gentle round)
 *   repaint  one more pass: the same lines (JOBS unchanged = nothing asked again)
 * Always printed last: ON, SETS, OWNED, PROBLEM, INVARIANT, CLOUD_CLEAN, MADE.
 */
object MediaCHooks {
    private const val TITLE = "MCC Saga"

    private fun idsFile(c: Context) = File(c.filesDir, "test-mediac-ids.txt")
    private fun made(c: Context): Set<Long> = runCatching { idsFile(c).readLines().mapNotNull { it.trim().toLongOrNull() }.toSet() }.getOrDefault(emptySet())
    private fun remember(c: Context, ids: Set<Long>) { idsFile(c).writeText(ids.sorted().joinToString("\n")) }

    /** 14 made-up cards: 4 Deity (one too many) and 4 Legendary (cards 6, 8, 9, 10: one too many once a Deity steps down). */
    private fun draft(): List<MediaLists.Entry> = (1..14).map { k ->
        val tier = when { k >= 11 -> Rarity.DEITY; k >= 6 && k % 2 == 0 -> Rarity.LEGENDARY; k % 3 == 0 -> Rarity.RARE; else -> Rarity.COMMON }
        MediaLists.Entry("MCC card $k", tier, ((k - 1) * 100) / 13, k == 12, "made-up reason $k", listOf("https://example.org/mcc/$k"))
    }.let { d -> d.map { if (it.name == "MCC card 9") it.copy(tier = Rarity.LEGENDARY) else it } }

    private fun answer(es: List<MediaLists.Entry>) = """{"cards":[${es.joinToString(",") { it.json().toString() }}]}"""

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
                line("WANTED", MediaLists.wanted(store.state.value, repo.allItemsOnce(), "today").count { it.id in ids })
            }
            "list", "again" -> list(app, mine().firstOrNull { it.title == TITLE }, ::line)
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
        line("CLOUD_CLEAN", Cards.forCloud(st.cards).media.empty && !cloud.contains("MCC card"))
        line("MADE", ids.size)
    }

    private suspend fun list(app: Context, i: com.hobbies.tracker.data.Item?, line: (String, Any?) -> Unit) {
        val store = app.rpgStore
        val repo = app.repo
        if (i == null) { line("LIST", "no-title"); return }
        val brief = MediaLists.draftBrief(i.title, i.type)
        line("BRIEF_OK", brief.contains(TITLE) && brief.contains(MediaLists.GUIDE) && brief.length < 2_000)
        // Mock answers: the check moves card 2 one tier up with a source (taken), card 3 one tier up without (kept),
        // card 4 three tiers up (re-asked once; the re-ask settles it at Rare).
        val d = (MediaLists.parse(answer(draft())) as? MediaLists.Parsed.Ok)?.entries ?: run { line("LIST", "bad-draft"); return }
        val ch = d.mapIndexed { k, e ->
            when (k) { 1 -> e.copy(tier = Rarity.RARE); 2 -> e.copy(tier = Rarity.VERY_RARE, src = emptyList()); 3 -> e.copy(tier = Rarity.EPIC); else -> e }
        }
        val check = (MediaLists.parse(answer(ch)) as? MediaLists.Parsed.Ok)?.entries ?: run { line("LIST", "bad-check"); return }
        var settled = MediaLists.settle(d, check)
        var asked = 0
        if (settled is MediaLists.Settled.Ask) {
            asked = settled.gaps.size
            val re = settled.gaps.map { it.first.copy(tier = Rarity.RARE, why = "re-asked") }
            val reask = (MediaLists.parse(answer(re), min = 1) as? MediaLists.Parsed.Ok)?.entries
            settled = MediaLists.settle(d, check, reask)
        }
        line("ASKED", asked)
        val entries = (settled as? MediaLists.Settled.Done)?.entries ?: run { line("LIST", "not-settled"); return }
        val cards = MediaLists.cards(entries)
        line("CARDS", cards.size)
        line("DEITY", cards.count { it.rarity == Rarity.DEITY.name })
        line("LEGENDARY", cards.count { it.rarity == Rarity.LEGENDARY.name })
        line("STEPS", cards.map { it.step }.distinct().sorted().joinToString("-"))
        var r = "refused"
        store.updateForTest { st ->
            if (i.id in st.cards.media.sets) { r = "exists"; st } else MediaCards.install(st, i.id, cards, System.currentTimeMillis())?.also { r = "ok" } ?: st
        }
        MediaCards.publish(store.state.value, repo.allItemsOnce())
        line("LIST", r)
    }

    private suspend fun refuse(app: Context, ids: Set<Long>, line: (String, Any?) -> Unit) {
        val q = Generation.get(app) ?: run { line("R1_REFUSED", "no-queue"); return }
        val mock = Generation.mock(app) ?: run { line("R1_REFUSED", "no-mock"); return }
        // Earlier sections may have lowered the mock's ceiling, marked a provider down or left work queued.
        mock.setCeiling(2000); mock.setUnreachable(false)
        listOf("mock-provider", "mock-provider-b").forEach { mock.setDown(it, false) }
        val h = Generation.history(app)
        repeat(4) { if (q.jobs().any { it.history == h && it.state.askable }) q.runOnce() }
        line("OTHER_ASKABLE", q.jobs().count { it.history == h && it.state.askable })
        val first = MediaJobs.owned(app.rpgStore.state.value).firstOrNull { it.first in ids } ?: run { line("R1_REFUSED", "none-owned"); return }
        if (MediaJobs.due(q.jobs(), first.first, first.second, h) != 1) { line("R1_REFUSED", "already-planned"); return }
        // Script steps another hook left unused must not answer this card's tries: throwaway test jobs use them up first
        // (the mock's own file is an owner-merge money file, so it gets no test-only clear).
        var k = 0
        while (mock.state.script.isNotEmpty() && k < 12) {
            k++
            q.plan(com.hobbies.tracker.generation.GenRequest("hero", "test.mediac.drain-$k-${System.currentTimeMillis()}", "ent_test:mediac:drain-$k", route = "mock-hero"))
            q.runOnce()
        }
        line("LEFTOVER_SCRIPT", mock.state.script.size)
        mock.script("free_refusal", "free_refusal")
        q.plan(MediaJobs.request(first.first, first.second, 1)!!)
        repeat(3) { q.runOnce() }
        val r1 = q.jobs().filter { it.history == h && it.targetAsset == MediaJobs.target(first.first, first.second, 1) }.maxByOrNull { it.attempt }
        line("R1_REFUSED", r1?.state == GenState.PERMANENT_FAILURE)
    }
}

package com.hobbies.tracker.backup

import android.content.Context
import android.content.Intent
import com.hobbies.tracker.data.ConnectedApps
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.QuickAddRules
import com.hobbies.tracker.data.ScrollLearning
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.Wellbeing
import com.hobbies.tracker.data.WhatNow
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.LinkLookup
import com.hobbies.tracker.net.Lengths
import com.hobbies.tracker.net.LookupError
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.ShareLinks
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.ScrollCatches
import java.time.LocalDate
import java.time.ZoneId

/**
 * Hobbies Test only (P4-04, D111–D117). Lives in src/debug like [TestHooks]; the real app doesn't contain it. Every
 * title it makes is synthetic ("P404 …"); no key, account or network is used (look-ups get recorded fake answers).
 *
 *   test_p404 run    – the checks below, through the real repository, stores and rules; prints KEY=value lines.
 *   test_p404 card   – opens a real scroll card (InterceptActivity) with a new catch id; prints CATCH_ID.
 *   test_p404 card_state:<id> – how often that catch was recorded and what it says (after the card was re-created).
 */
object P404Hooks {
    suspend fun step(app: Context, step: String, out: StringBuilder) {
        when {
            step == "run" -> run(app, out)
            step == "card" -> card(app, out)
            step.startsWith("card_state:") -> {
                val id = step.removePrefix("card_state:")
                val recs = ScrollCatches.get(app).records.filter { it.id == id }
                out.append("CARD_RECORDED=").append(recs.size).append('\n')
                out.append("CARD_STYLE=").append(recs.firstOrNull()?.style ?: "").append('\n')
                out.append("CARD_ITEM=").append(recs.firstOrNull()?.itemId ?: "").append('\n')
                out.append("CARD_ANSWER=").append(recs.firstOrNull()?.answer ?: "").append('\n')
                // How each card of this catch was built: the first must plan, every later one replay the same suggestion.
                val made = ScrollCatches.creationsOf(id)
                out.append("CARD_CREATIONS=").append(made.joinToString("|")).append('\n')
                val first = made.firstOrNull()
                val again = made.drop(1)
                out.append("CARD_REPLAYED_SAME=").append(first != null && first.startsWith("plan:") && again.isNotEmpty() &&
                    again.all { it.startsWith("replay:") && it.substringAfter(':') == first.substringAfter(':') }).append('\n')
            }
            step == "meta_keep" -> metaKeep(app, out)
            step == "shorts_calm" -> shortsCalm(app, out)
            // Internal review round 1: a card shown while "Learn from pop-ups" is off records nothing; opened again
            // without saved state it still shows its first suggestion (from memory). Learning is switched back on.
            step == "card_nolearn" -> {
                ScrollCatches.setLearn(app, false)
                val id = ScrollCatches.newId()
                app.startActivity(
                    Intent(app, com.hobbies.tracker.ui.InterceptActivity::class.java)
                        .putExtra(com.hobbies.tracker.ui.InterceptActivity.EXTRA_PKG, "com.instagram.android")
                        .putExtra(com.hobbies.tracker.ui.InterceptActivity.EXTRA_CATCH, id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                )
                out.append("CATCH_ID=").append(id).append('\n')
            }
            step == "learn_on" -> { ScrollCatches.setLearn(app, true); out.append("LEARN=on\n") }
            step.startsWith("card_again:") -> {
                // The same catch opened again WITHOUT the card's saved state (as after the app was restarted).
                val id = step.removePrefix("card_again:")
                app.startActivity(
                    Intent(app, com.hobbies.tracker.ui.InterceptActivity::class.java)
                        .putExtra(com.hobbies.tracker.ui.InterceptActivity.EXTRA_PKG, "com.instagram.android")
                        .putExtra(com.hobbies.tracker.ui.InterceptActivity.EXTRA_CATCH, id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                )
                out.append("REOPENED=").append(id).append('\n')
            }
            else -> out.append("ERROR=unknown p404 step\n")
        }
    }

    /**
     * Closeout correction 1 (D112/D115), through the real repository: a saved title with its own numbers; while a cover
     * look-up runs, the person changes the chapter total; the look-up's answer (another name, other numbers, a cover)
     * then arrives. Only the cover and info may change: the title, the person's numbers and the in-flight edit stay.
     */
    private suspend fun metaKeep(app: Context, out: StringBuilder) {
        val repo = app.repo
        val now = System.currentTimeMillis()
        val id = repo.add("P404 Keep $now", MediaType.MANGA, Moment.QUICK, someday = true)
        repo.save(repo.get(id)!!.copy(totalChapters = 40, episodeMinutes = 12, totalMinutes = 300, creator = "P404 Own"))
        val before = repo.get(id)!!
        val gen = RestoreGuard.generation
        // The edit made while the look-up was running.
        repo.save(repo.get(id)!!.copy(totalChapters = 42))
        val wrote = repo.applyLookup(before, gen, MetaResult(title = "P404 Other Name", source = "anilist", externalId = "p404",
            coverUrl = "https://example.invalid/p404-cover.jpg", description = "P404 info", creator = "P404 Provider",
            totalChapters = 100, episodeMinutes = 30, seasonEpisodes = listOf(9, 9)))
        val after = repo.get(id)!!
        out.append("META_WROTE=").append(wrote).append('\n')
        out.append("META_COVER_UPDATED=").append(after.coverUrl == "https://example.invalid/p404-cover.jpg" && after.description == "P404 info").append('\n')
        out.append("META_TITLE_KEPT=").append(after.title == before.title).append('\n')
        out.append("META_EDIT_KEPT=").append(after.totalChapters == 42).append('\n')
        // The values the hero's boss lengths read (RpgEngine: totalChapters, episodeMinutes, totalMinutes) and the creator.
        out.append("META_OWN_KEPT=").append(after.episodeMinutes == 12 && after.totalMinutes == 300 && after.creator == "P404 Own").append('\n')
        out.append("META_EMPTY_FILLED=").append(after.seasonEpisodes == "9,9").append('\n')
    }

    /**
     * Closeout correction 4 (D116): a Shorts card whose recorded first suggestion (a manga) can no longer be suggested
     * (it is on the Someday shelf) is opened again without saved state: it shows the calm card, its button matches it,
     * and the catch stays recorded once.
     */
    private suspend fun shortsCalm(app: Context, out: StringBuilder) {
        val repo = app.repo
        val now = System.currentTimeMillis()
        ScrollCatches.setLearn(app, true)
        val mId = repo.add("P404 Gone $now", MediaType.MANGA, Moment.QUICK, someday = true)
        val id = ScrollCatches.newId()
        ScrollCatches.record(app, com.hobbies.tracker.data.Catch(id, now, ZoneId.systemDefault().id, "com.google.android.youtube",
            ScrollLearning.CARD_SHORTS, ScrollLearning.Style.MANGA.name, mId, Moment.QUICK.name, false))
        app.startActivity(
            Intent(app, com.hobbies.tracker.ui.BlockActivity::class.java)
                .putExtra(com.hobbies.tracker.ui.BlockActivity.EXTRA_PKG, "com.google.android.youtube")
                .putExtra(com.hobbies.tracker.ui.BlockActivity.EXTRA_CATCH, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        out.append("CATCH_ID=").append(id).append('\n')
    }

    private suspend fun card(app: Context, out: StringBuilder) {
        ScrollCatches.setLearn(app, true)
        val id = ScrollCatches.newId()
        app.startActivity(
            Intent(app, com.hobbies.tracker.ui.InterceptActivity::class.java)
                .putExtra(com.hobbies.tracker.ui.InterceptActivity.EXTRA_PKG, "com.instagram.android")
                .putExtra(com.hobbies.tracker.ui.InterceptActivity.EXTRA_CATCH, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        out.append("CATCH_ID=").append(id).append('\n')
    }

    private suspend fun run(app: Context, out: StringBuilder) {
        val repo = app.repo
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val logs0 = repo.allLogsOnce().size

        // ---- D117 (DEF-32): a log dated in the future is not counted yet (added in memory only; nothing saved).
        val items = repo.allItemsOnce()
        val logs = repo.allLogsOnce()
        val anyItem = items.firstOrNull()
        val today = LocalDate.now(zone)
        val week = Wellbeing.summary(Wellbeing.Period.WEEK, items, logs, today, zone, now)
        val future = anyItem?.let { LogEntry(itemId = it.id, moment = it.moment, type = it.type, at = now + 3_600_000L, minutes = 777, units = 1.0, kind = "PLUS") }
        val withFuture = Wellbeing.summary(Wellbeing.Period.WEEK, items, logs + listOfNotNull(future), today, zone, now)
        out.append("FUTURE_LEFT_OUT=").append(future != null && withFuture.time.total == week.time.total).append('\n')
        val atItsTime = Wellbeing.summary(Wellbeing.Period.ALL, items, logs + listOfNotNull(future), today, zone, now + 7_200_000L)
        out.append("FUTURE_COUNTS_LATER=").append(future != null && atItsTime.time.total >= 777).append('\n')

        // ---- D115 (DEF-28): a manga with only a looked-up chapter count, 2 chapters from the end.
        val mId = repo.add("P404 Manga $now", MediaType.MANGA, Moment.QUICK, someday = true)
        repo.setLength(mId) { it.copy(chapter = 38, length = LengthEstimate(minutes = 240, source = "anilist", confidence = "MEDIUM", at = now, chapters = 40)) }
        val m = repo.get(mId)!!
        out.append("LOOKUP_ALMOST=").append(WhatNow.almostDone(m, now)).append('\n')
        val ongoing = m.copy(length = m.length!!.copy(ongoing = true))
        out.append("ONGOING_NO_CLAIM=").append(WhatNow.almostDone(ongoing, now) == null).append('\n')
        val own = m.copy(totalChapters = 100)
        out.append("OWN_WINS=").append(WhatNow.almostDone(own, now) == null).append('\n')

        // ---- D112 (DEF-22): a store link whose name matches two different works: nothing chosen, Add blocked, save refused.
        val dune1 = MetaResult("P404 Dune", "openlibrary", "/works/A", creator = "Author One", year = "1965")
        val dune2 = MetaResult("P404 Dune", "openlibrary", "/works/B", creator = "Author Two", year = "2021")
        val lookup = LinkLookup(NoNet) { _, _ -> listOf(dune1, dune2) }
        val entry = ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries.first()
        val draft0 = QuickAddRules.drafts(listOf(entry)).first()
        val (looking, lookId) = QuickAddRules.startLookup(draft0.copy(title = "P404 Dune"))
        val info = lookup.byName("P404 Dune", MediaType.EBOOK)
        val d = QuickAddRules.applyLookup(looking, lookId, info)
        out.append("AMBIGUOUS_NOT_CHOSEN=").append(d.meta == null && d.needsChoice).append('\n')
        out.append("AMBIGUOUS_BLOCKED=").append(QuickAddRules.blocked(d, emptyList(), emptySet())).append('\n')
        val before = repo.allItemsOnce().size
        val refused = repo.quickAdd(listOf(QuickAddRules.saveOf(d, emptyList(), emptySet())))
        out.append("UNCHOSEN_NOT_SAVED=").append(refused !is com.hobbies.tracker.data.Repository.QuickResult.Added && repo.allItemsOnce().size == before).append('\n')
        val picked = QuickAddRules.pick(d, dune2)
        out.append("PICK_UNBLOCKS=").append(!QuickAddRules.blocked(picked, emptyList(), emptySet()) && picked.meta == dune2).append('\n')
        val clear = LinkLookup(NoNet) { _, _ -> listOf(dune1) }.byName("P404 Dune", MediaType.EBOOK)
        out.append("CLEAR_MATCH_USED=").append(clear.meta == dune1 && !clear.ambiguous).append('\n')

        // ---- D114 (DEF-24): the token request carries the key only in its body; a refused key answers plainly.
        val rec = Recorder()
        val check = Lengths(rec).checkIgdb(Lengths.Keys(igdbId = "p404-id", igdbSecret = "p404-secret-x"))
        out.append("KEY_CHECK=").append(check.name).append('\n')
        out.append("SECRET_NOT_IN_URL=").append(rec.urls.isNotEmpty() && rec.urls.none { it.contains("p404-secret-x") || it.contains("p404-id") }).append('\n')
        out.append("SECRET_IN_BODY=").append(rec.bodies.any { it.contains("client_secret=p404-secret-x") }).append('\n')
        out.append("CHECK_TEXT_NO_SECRET=").append(Lengths.KeyCheck.entries.none { it.text.contains("p404") }).append('\n')

        // ---- D111 (DEF-14): the overview from what is saved on this phone (no key is read into the rules).
        val sec = repo.prefs.secrets.get()
        val s = repo.prefs.get()
        val input = ConnectedApps.Input(anilistUser = s.anilistUser.isNotBlank(), rawgKey = sec.rawgKey.isNotBlank(),
            igdbId = sec.igdbId.isNotBlank(), igdbSecret = sec.igdbSecret.isNotBlank(), steamKey = sec.steamKey.isNotBlank(), steamId = s.steamId.isNotBlank())
        out.append("OVERVIEW_LINES=").append(ConnectedApps.overview(input).size).append('\n')

        // ---- D116 (DEF-30): the saved state of a card round-trips, and a re-created card shows the same title.
        val pick = repo.activeNow().filter { it.moment != Moment.CAR && it.moment !in s.ui.offMoments && !it.setAside }.minByOrNull { it.id }
        val shown = ScrollLearning.Shown(ScrollLearning.Style.BEST, pick?.moment ?: Moment.QUICK, pick?.id, "because")
        out.append("SHOWN_ROUNDTRIP=").append(ScrollLearning.Shown.fromStrings(shown.toStrings()) == shown).append('\n')
        val again = ScrollCatches.replay(app, shown)
        out.append("REPLAY_SAME=").append(pick != null && again.item?.id == pick.id && again.style == ScrollLearning.Style.BEST && again.catch == null).append('\n')
        // The Someday manga made above is not a pick or next up: a card that showed it falls back to the calm card.
        val gone = ScrollCatches.replay(app, ScrollLearning.Shown(ScrollLearning.Style.MANGA, Moment.QUICK, mId, null))
        out.append("REPLAY_INELIGIBLE_CALM=").append(gone.item == null && gone.style == ScrollLearning.Style.NONE && gone.catch == null).append('\n')

        out.append("NO_LOG_WRITTEN=").append(repo.allLogsOnce().size == logs0).append('\n')
        out.append("ONE_PICK_PER_MOMENT=").append(repo.allItemsOnce().filter { it.status == Status.ACTIVE }.groupBy { it.moment }.all { it.value.size == 1 }).append('\n')
    }

    /** No network at all: every address fails as "not found". */
    private object NoNet : Fetch {
        override fun get(url: String): String = throw LookupError("not found", notFound = true)
        override fun post(url: String, body: String): String = throw LookupError("not found", notFound = true)
    }

    /** Records what would be sent and answers like Twitch does for a wrong key (HTTP 400). */
    private class Recorder : Fetch {
        val urls = mutableListOf<String>()
        val bodies = mutableListOf<String>()
        override fun get(url: String): String { urls += url; throw LookupError("HTTP 400") }
        override fun post(url: String, body: String): String { urls += url; bodies += body; throw LookupError("HTTP 400") }
        override fun post(url: String, body: String, headers: Map<String, String>, contentType: String): String = post(url, body)
    }
}

package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.NextReward
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.withEpisodesThisSeason
import kotlinx.coroutines.flow.first

/**
 * D520 (season-0 fix), Hobbies Test only. KEY=value lines; never prints titles. Uses one made-up series
 * ("S0 Series <time>") as the bedtime pick, stored with season 0 exactly as a web or Claude edit could store it.
 * Commands, comma-separated, in order:
 *   reset    removes the made-up series and puts the old bedtime pick back
 *   add      adds the made-up series as the bedtime pick with season 0 (12,12 episodes, episode 3): SEASON
 *   round    one real reward round (RpgStore.process): ROUND = ok / false / ERROR
 *   plus     a real +1 on the made-up series, then a round: PLUS, ROUND
 *   hero     the hero and the next reward list from the real save: HERO = ok, NEXT = how many
 *   fraction Progress.fraction of the made-up series (as Home shows it): FRACTION
 *   negative stores season -1 on it (as a connector edit could): SEASON
 *   cards    the card book passes the check every backup runs (review F1): CARDS = ok or the problem; BASE = the
 *            series' milestone season baseline (1 for season <= 0 since D520; none while milestone cards aren't started)
 *   detail   the Detail editor's "Episodes this season" (12) on it, saved: SEASON_AFTER, COUNTS_AFTER
 */
object SeasonZeroHooks {
    private const val PREFIX = "S0 Series"
    private var oldPick: Long? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val repo = app.repo
        suspend fun mine() = repo.allItemsOnce().firstOrNull { it.title.startsWith(PREFIX) }
        suspend fun round() = runCatching { app.rpgStore.process() }.fold({ if (it) "ok" else "false" }, { "ERROR ${it.javaClass.simpleName}" })
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "reset" -> {
                repo.allItemsOnce().filter { it.title.startsWith(PREFIX) }.forEach { repo.delete(it.id) }
                oldPick?.let { id -> repo.get(id)?.let { repo.moveTo(it.id, Place.NOW) } }
                oldPick = null
                line("RESET", "ok")
            }
            "add" -> {
                oldPick = repo.activeNow().firstOrNull { it.moment == Moment.BEDTIME }?.id
                val id = repo.add("$PREFIX ${System.currentTimeMillis()}", MediaType.SERIES, Moment.BEDTIME)
                repo.makeActive(id)
                repo.save(repo.get(id)!!.copy(season = 0, episode = 3, seasonEpisodes = "12,12"))
                line("SEASON", repo.get(id)?.season)
            }
            "round" -> line("ROUND", round())
            "negative" -> {
                val i = mine()
                if (i != null) repo.save(i.copy(season = -1))
                line("SEASON", mine()?.season)
            }
            "cards" -> {
                val st = app.rpgStore.state.value
                line("CARDS", com.hobbies.tracker.rpg.Cards.problem(st) ?: "ok")
                line("BASE", mine()?.let { st.cards.msBase["s:${it.id}"] } ?: "none")
            }
            "plus" -> {
                val id = mine()?.id
                line("PLUS", if (id != null && repo.plusOne(id) != null) "ok" else "none")
                line("ROUND", round())
            }
            "hero" -> {
                val st = app.rpgStore.state.value
                if (st.cls == null) { line("HERO", "nohero"); continue }
                val prefs = repo.prefs.get()
                val r = runCatching { NextReward.candidates(Rpg.hero(repo.snapshot.first(), st, prefs.unlocked, prefs.streakFreeze)).size }
                line("HERO", r.fold({ "ok" }, { "ERROR ${it.javaClass.simpleName}" }))
                line("NEXT", r.getOrNull() ?: -1)
            }
            "fraction" -> line("FRACTION", mine()?.let { i -> runCatching { Progress.fraction(i) }.fold({ it.toString() }, { "ERROR ${it.javaClass.simpleName}" }) })
            "detail" -> {
                val i = mine()
                if (i == null) { line("SEASON_AFTER", "none"); continue }
                repo.save(withEpisodesThisSeason(i, 12))
                val after = repo.get(i.id)
                line("SEASON_AFTER", after?.season); line("COUNTS_AFTER", after?.seasonEpisodes)
            }
            else -> line("UNKNOWN", cmd)
        }
    }
}

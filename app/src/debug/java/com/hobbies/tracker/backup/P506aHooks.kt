package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P5-06a (D205–D208, D321), Hobbies Test only: encounters on the real hero, store and backup. KEY=value lines; never prints
 * titles. Uses one made-up running series ("P506 Series <time>", a synthetic tvmaze-like look-up: 3 aired episodes of
 * season 1, still running). Commands, comma-separated, in order:
 *   reset     removes the made-up series, clears `stable.encounters` and `encountersFrom` (TEST ONLY), puts the bedtime pick back
 *   on        stamps `stable.encountersFrom` = now (TEST ONLY; since P5-06b the reward round stamps it itself after its copy)
 *   failcopy  P5-06b: activation safety copies fail until `okcopy` or `reset` (fail closed)
 *   okcopy    P5-06b: safety copies work again
 *   add       adds the made-up series as the bedtime pick at episode 2 of 3
 *   ep:<n>    sets its episode (its own logged position)
 *   catchup   moves it to the Caught up shelf (the "Caught up?" answer)
 *   season    the look-up now says season 2 has 4 aired episodes (the series stays on the Caught up shelf, as in real life)
 *   resume    the series is resumed as the bedtime pick
 *   plus      a real +1 on it (the +1 button's path), then the reward round
 *   round     one reward round
 *   again     two more rounds; SAME = the encounters didn't change (idempotent rollout and round)
 *   backup    a real backup now: FILE_VERSION, FILE_SAME (encounters + claims), OLDER_APP_REFUSES (format 21)
 *   touch     clears the encounters and `encountersFrom` locally (the restore must bring both back)
 *   restore   restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 * Always printed last: ON, ROLLED (every title that is not Someday / abandoned / archived has a fight), FIGHTS (the made-up
 * series' fights as `s<ord>:<state>:<cause>`), FROZEN (segment 1's frozen drop cap, -1 = none), S2_RUN (its segment 2 has a
 * boss run), S1_CLAIMS (segment 1 drops paid), S2_CLAIMS (segment 2 drops paid), S1_OVER_CAP (segment 1 drops paid past its cap; must be 0), STAGES (stage
 * plan step of the open fight), ENC_CLAIMS (encounter wins paid), COPY_AT (P5-06b: the time
 * of the newest activation safety copy, 0 = none; the copy just made is never pruned), WIN_PAID / WIN_LEDGER (the series' paid catch-up wins and their VICTORY ledger lines), CLAIMS,
 * AUDIT (ledger clean).
 */
object P506aHooks {
    private var mark: String? = null
    private var item: Long? = null
    private var oldPick: Long? = null
    private const val PREFIX = "P506 Series"

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        val repo = app.repo
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        fun fp(st: com.hobbies.tracker.rpg.RpgState) = listOf(st.stable.encountersFrom, st.stable.encounters.toSortedMap().toString(),
            st.claimed.filter { it.startsWith("drop:") || it.startsWith("kill:") }.sorted()).hashCode().toString()
        suspend fun mine(): Long? = item ?: repo.allItemsOnce().firstOrNull { it.title.startsWith(PREFIX) }?.id?.also { item = it }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "reset" -> {
                repo.allItemsOnce().filter { it.title.startsWith(PREFIX) }.forEach { repo.delete(it.id) }
                item = null
                oldPick?.let { id -> repo.get(id)?.let { repo.moveTo(it.id, Place.NOW) } }
                oldPick = null
                store.updateForTest { st -> st.copy(stable = st.stable.copy(encounters = emptyMap(), encountersFrom = 0)) }
                // P5-06b: the next round activates again with a fresh safety copy (TEST ONLY).
                store.encCopyFor = null
                store.failEncounterCopyForTest = false
            }
            // P5-06b: the next activation's safety copy fails (fail closed: fights stay off, nothing stamped).
            cmd == "failcopy" -> store.failEncounterCopyForTest = true
            cmd == "okcopy" -> store.failEncounterCopyForTest = false
            cmd == "on" -> store.updateForTest { st -> st.copy(stable = st.stable.copy(encountersFrom = System.currentTimeMillis())) }
            cmd == "add" -> {
                oldPick = repo.activeNow().firstOrNull { it.moment == Moment.BEDTIME }?.id
                val id = repo.add("$PREFIX ${System.currentTimeMillis()}", MediaType.SERIES, Moment.BEDTIME)
                repo.save(repo.get(id)!!.copy(season = 1, episode = 2,
                    length = LengthEstimate(minutes = 72, source = "tvmaze", confidence = "HIGH", at = System.currentTimeMillis(), ongoing = true, episodes = listOf(3))))
                repo.moveTo(id, Place.NOW)
                item = id
                line("ADD", "ok")
            }
            // As the app's own progress path: the change is the title's latest activity (P5-06b closeout F02 reads it).
            cmd.startsWith("ep:") -> mine()?.let { id -> repo.save(repo.get(id)!!.copy(episode = cmd.removePrefix("ep:").toInt(), lastActivityAt = System.currentTimeMillis())) }
            cmd == "catchup" -> mine()?.let { id -> repo.moveTo(id, Place.CAUGHT_UP) }
            cmd == "season" -> mine()?.let { id ->
                val i = repo.get(id)!!
                repo.save(i.copy(length = i.length!!.copy(episodes = listOf(3, 4), at = System.currentTimeMillis())))
            }
            cmd == "resume" -> mine()?.let { id -> repo.moveTo(id, Place.NOW) }
            cmd == "plus" -> mine()?.let { id -> line("PLUS", if (repo.plusOne(id) != null) "ok" else "none"); runCatching { store.process() } }
            cmd == "round" -> line("ROUND", store.process())
            cmd == "again" -> {
                val before = fp(store.state.value)
                store.process(); store.process()
                line("SAME", fp(store.state.value) == before)
            }
            cmd == "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                mark = h?.let { fp(it) }
                line("FILE_SAME", h != null && mark == fp(store.state.value))
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 21) !is Inspection.Ok }.getOrDefault(false))
            }
            cmd == "touch" -> store.updateForTest { st -> st.copy(stable = st.stable.copy(encounters = emptyMap(), encountersFrom = 0)) }
            cmd == "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && fp(store.state.value) == mark)
            }
        }
        val st = store.state.value
        line("ON", Encounters.on(st.stable, System.currentTimeMillis()))
        // Diagnostics (read when a check fails): the hero's class and reward-rules version, and a dry round on this save.
        line("DIAG", "cls=${st.cls?.name} v=${st.stable.version}/${com.hobbies.tracker.rpg.Stable.VERSION} from=${st.stable.encountersFrom} " +
            runCatching { com.hobbies.tracker.rpg.Rpg.hero(repo.snapshotNow(), st, emptySet(), true).state.stable.encounters.size }.fold({ "dry=$it" }, { "dry=${it.javaClass.simpleName}:${it.message?.take(160)}" }))
        val lazy = setOf(Place.SOMEDAY, Place.ABANDONED)
        line("ROLLED", repo.allItemsOnce().filter { !(it.status == Status.ON_HOLD && (it.place in lazy || it.place.name.startsWith("ARCHIVED"))) }
            .all { st.stable.encounters[it.id.toString()].orEmpty().isNotEmpty() })
        val id = mine()
        val fights = id?.let { st.stable.encounters[it.toString()] }.orEmpty().sortedBy { it.ord }
        line("FIGHTS", fights.joinToString("|") { "s${it.ord}:${it.state}:${it.cause.ifEmpty { "-" }}" }.ifEmpty { "none" })
        val cap = fights.firstOrNull()?.frozenDrops ?: -1
        line("FROZEN", cap)
        line("S2_RUN", id != null && st.stable.bosses.containsKey("$id:s2"))
        line("S1_CLAIMS", id?.let { i -> st.claimed.count { it.startsWith("drop:$i:") && !it.startsWith("drop:$i:s") } } ?: 0)
        line("S2_CLAIMS", id?.let { i -> st.claimed.count { it.startsWith("drop:$i:s2:") } } ?: 0)
        line("S1_OVER_CAP", if (id == null || cap < 0) 0 else st.claimed.count { c -> c.startsWith("drop:$id:") && !c.startsWith("drop:$id:s") &&
            (c.substringAfterLast(':').toIntOrNull() ?: 0) > cap })
        line("STAGES", fights.lastOrNull()?.stagePct ?: 0)
        line("ENC_CLAIMS", st.claimed.count { it.startsWith("enc:") })
        // P5-06b: a checked activation safety copy exists; the paid catch-up wins (D209) and their gold matches 100 × tier.
        val tag = "before-${com.hobbies.tracker.rpg.RpgStore.ENCOUNTERS_TAG}-"
        line("COPY_AT", File(app.filesDir, "backups").listFiles()?.filter { it.name.startsWith(tag) }
            ?.maxOfOrNull { it.name.removePrefix(tag).removeSuffix(".json").toLongOrNull() ?: 0L } ?: 0L)
        line("WIN_PAID", id?.let { i -> st.claimed.count { it.startsWith("enc:$i:") && it.endsWith(":win") } } ?: 0)
        line("WIN_LEDGER", id?.let { i -> st.ledger.entries.count { e -> e.ref.startsWith("enc:$i:") && e.cls == Ledger.VICTORY } } ?: 0)
        line("CLAIMS", st.claimed.size)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
    }
}

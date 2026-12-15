package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.GoalBook
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.QuestBook
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Stable
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P5-02b (D182, D183), Hobbies Test only: saved quests and raids, the switch-over safety copy, swap / skip and personal
 * goals through the real store, and backup format 17 through the real backup and restore engine. KEY=value lines; never
 * prints titles or goal names. Commands, comma-separated, in order:
 *   unswitch    TEST ONLY: takes the switch-over back (no saved days, weeks or stamp) so the switch can be watched again
 *   fault:copy  the next safety copy fails (fail closed: no switch-over)
 *   unswitch-hero  TEST ONLY: the hero back to before the switch-over, keeping this run's copy record (closeout F04)
 *   round       one real reward round (RpgStore.process)
 *   pull        TEST ONLY: moves the switch-over to TODAY (the emulator can't wait for the next game day), then a round
 *   swap / skip RpgStore.questAction on the first quest that allows it (as the Hero screen's buttons)
 *   goal        adds a time goal on the first going title and a custom goal through RpgStore.addGoal
 *   backup      a real backup now: FILE_VERSION, FILE_SAME (its hero's saved quests, raids and goals = the live ones),
 *               OLDER_APP_REFUSES (a format-16 app refuses it)
 *   touch       TEST ONLY: drops the goals, so a restore must really bring them back
 *   restore     restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 *   get (always printed last): SWITCHED, QFROM_OK (the stamp is a day after the switch day or today after pull),
 *               ASSIGNED_TODAY, QUESTS, SKIPPED, SWAPPED, GOALS, GOLD, SAFETY (a before-p502b copy exists), AUDIT
 */
object P502bHooks {
    private var mark: String? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        fun fp(s: com.hobbies.tracker.rpg.StableRewards) = listOf(s.questsFrom, s.raidsFrom, s.assign, s.raids, s.goals).hashCode()
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "unswitch" -> {
                store.updateForTest { st -> st.copy(stable = st.stable.copy(questsFrom = "", raidsFrom = "", assign = emptyMap(), raids = emptyMap(), questFloor = "", raidFloor = "")) }
                store.switchCopyFor = null
            }
            // Closeout F04: the hero only (the switch-over copy made in this run stays recorded), to make an unswitched backup.
            "unswitch-hero" -> store.updateForTest { st -> st.copy(stable = st.stable.copy(questsFrom = "", raidsFrom = "", assign = emptyMap(), raids = emptyMap(), questFloor = "", raidFloor = "")) }
            "fault:copy" -> store.failNextCopyForTest = true
            "round" -> line("ROUND", store.process())
            "pull" -> {
                // Test only: today becomes a fresh saved day (as the next game day would), whatever the core set already
                // logged; a quest the core set already paid stays claimed, so it is locked and can't pay twice.
                val h = store.hero()
                val today = h.clock.gameDay(System.currentTimeMillis())
                val going = app.repo.activeNow().filter { it.status == Status.ACTIVE }.map { it.moment }.toSet()
                store.updateForTest { st ->
                    if (!QuestBook.switched(st.stable)) st
                    else st.copy(stable = st.stable.copy(questsFrom = Stable.dayKey(today), quests = st.stable.quests - Stable.dayKey(today),
                        assign = st.stable.assign + (Stable.dayKey(today) to QuestBook.assignDay(today, going, Stable.favourite(st)))))
                }
                line("ROUND", store.process())
            }
            // D291 (numbers follow-up): today becomes a fresh SIZED day (normal / easy / hard from the owner's history).
            "pull-sized" -> {
                val h = store.hero()
                val now = System.currentTimeMillis()
                val today = h.clock.gameDay(System.currentTimeMillis())
                val going = app.repo.activeNow().filter { it.status == Status.ACTIVE }.map { it.moment }.toSet()
                val logs = app.repo.snapshotNow().logs
                store.updateForTest { st ->
                    if (!QuestBook.switched(st.stable)) st
                    else st.copy(stable = st.stable.copy(questsFrom = Stable.dayKey(today), quests = st.stable.quests - Stable.dayKey(today),
                        assign = st.stable.assign + (Stable.dayKey(today) to QuestBook.assignDay(today, going, Stable.favourite(st)) { m -> QuestBook.typical(m, today, logs, h.clock::gameDay) }
                            // Review A11: count from now, so the core set's earlier +1 can't finish a quest before the busy check.
                            .let { d -> d.copy(slots = d.slots.map { it.copy(since = now) }) })))
                }
                line("ROUND", store.process())
            }
            "busy" -> line("BUSY", store.questAction("", replace = false, busy = true))
            "swap" -> {
                val q = store.hero().quests.firstOrNull { it.canReplace }
                line("CAN_SWAP", q != null)
                line("SWAP", q?.let { store.questAction(it.key, replace = true) } ?: "none")
            }
            "skip" -> {
                val h = store.hero()
                val today = h.clock.gameDay(System.currentTimeMillis())
                val claimed = store.state.value.claimed
                val q = h.quests.filter { !it.done && it.state == QuestBook.OPEN && "quest:$today:${it.key}" !in claimed }.let { l -> l.firstOrNull { !it.canReplace } ?: l.firstOrNull() }
                line("CAN_SKIP", q != null)
                line("SKIP", q?.let { store.questAction(it.key, replace = false) } ?: "none")
            }
            "goal" -> {
                val now = System.currentTimeMillis()
                val item = app.repo.activeNow().minByOrNull { it.id }
                val have = store.state.value.stable.goals
                val t = item?.let { GoalBook.create(GoalBook.TIME, "", it, null, 600.0, GoalBook.ONCE, null, now, have) }
                val custom = GoalBook.create(GoalBook.CUSTOM, "smoke goal", null, null, 0.0, GoalBook.ONCE, null, now, have)
                line("GOAL", listOfNotNull(t, custom).all { store.addGoal(it) } && t != null)
            }
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                line("FILE_SAME", h != null && fp(h.stable) == fp(store.state.value.stable))
                mark = h?.let { fp(it.stable).toString() }
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 16) !is Inspection.Ok }.getOrDefault(false))
            }
            "touch" -> store.updateForTest { st -> st.copy(stable = st.stable.copy(goals = emptyList())) }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && fp(store.state.value.stable).toString() == mark)
            }
        }
        val st = store.state.value
        val h = store.hero()
        val now = System.currentTimeMillis()
        val today = h.clock.gameDay(now)
        val a = st.stable.assign[Stable.dayKey(today)]
        line("SWITCHED", QuestBook.switched(st.stable))
        line("QFROM_OK", st.stable.questsFrom.isEmpty() || st.stable.questsFrom == Stable.dayKey(today) || st.stable.questsFrom == Stable.dayKey(today.plusDays(1)))
        line("ASSIGNED_TODAY", a?.slots?.size ?: "none")
        line("CLOSED", a?.let { QuestBook.closed(it) } ?: "none")
        // Distinct hobbies going (moments with an active pick that can get a quest), for "at most one quest per hobby".
        line("HOBBIES", app.repo.activeNow().filter { it.status == Status.ACTIVE }.map { it.moment }.toSet().count { it in QuestBook.KEYS })
        line("QUESTS", h.quests.size)
        line("SKIPPED", h.quests.count { it.skipped })
        line("SWAPPED", a?.slots?.count { it.swap } ?: 0)
        line("GOALS", st.stable.goals.count { it.state != GoalBook.SKIPPED })
        line("GOLD", st.gold)
        line("RULE", a?.rule ?: "none")
        line("TIERS", a?.slots?.filter { it.state != QuestBook.REPLACED }?.joinToString("+") { it.tier } ?: "none")
        line("QUEST_GOLD", h.quests.joinToString("+") { it.gold.toString() })
        line("BUSY_OPEN", h.questBusyOpen)
        line("BONUS_OPEN", h.questBonusOpen)
        line("SAFETY", File(app.filesDir, "backups").listFiles()?.any { it.name.startsWith("before-${RpgStore.SWITCH_TAG}-") } == true)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
        line("ACTIVE", app.repo.activeNow().count { it.status == Status.ACTIVE })
    }
}

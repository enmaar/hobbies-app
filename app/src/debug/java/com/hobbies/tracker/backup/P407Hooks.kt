package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.completions
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RewardLedger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Stable
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.Json
import java.io.File

/**
 * P4-07 (D139–D143), Hobbies Test only: the audit ledger on the real hero file, through the real store, backup and
 * restore. Answers are KEY=value lines; nothing here changes how the app works.
 *   test_p407 upgrade : the hero the previous build left (files/rpg_state_prev.json, copied by smoke.sh before the update)
 *                       against the hero now (checkpoint = exact old balances, claims kept, books balance).
 *   test_p407 run     : +1, shop spends, backup, exact restore of that backup, the books after each step.
 */
object P407Hooks {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun books(st: RpgState): String {
        val a = Ledger.audit(st)
        return "${a.ok && a.overPaid.isEmpty() && a.unclaimed.isEmpty()}"
    }

    suspend fun step(app: Context, step: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val store = app.rpgStore
        when (step) {
            "upgrade" -> {
                val f = File(app.filesDir, "rpg_state_prev.json")
                line("PREV_FOUND", f.exists())
                if (!f.exists()) return
                val prev = json.decodeFromString(RpgState.serializer(), f.readText())
                line("PREV_LEDGER_VERSION", prev.ledger.version)
                // The first reward round after the update made the checkpoint (it runs at start-up).
                runCatching { store.process() }
                val cur = store.state.value
                val cp = cur.ledger.cp
                line("LEDGER_VERSION", cur.ledger.version)
                line("CP_WHY", cp?.why)
                line("CP_EQUALS_PREV", cp?.bal == Ledger.balances(prev))
                line("CP_CLAIMED_EQUALS_PREV", cp?.claimed == prev.claimed.size)
                line("CLAIMS_KEPT", cur.claimed.containsAll(prev.claimed))
                line("LEVEL_KEPT", cur.lastLevel >= prev.lastLevel)
                line("NEW_CLAIMS_HAVE_ENTRIES", (cur.claimed - prev.claimed).all { c -> cur.ledger.entries.any { it.ref == c } })
                // D145 follow-up: an update from a build that already had the ledger (Hobbies Test 284+) must keep it as it was:
                // the same checkpoint and every older entry unchanged and in order; only entries after them are new.
                val prevEntries = prev.ledger.entries
                val entriesKept = cur.ledger.entries.size >= prevEntries.size && cur.ledger.entries.subList(0, prevEntries.size) == prevEntries
                val newEntries = if (entriesKept) cur.ledger.entries.drop(prevEntries.size) else cur.ledger.entries
                line("PREV_ENTRIES", prevEntries.size)
                line("PREV_ENTRIES_KEPT", entriesKept)
                line("CP_KEPT", prev.ledger.version > 0 && prev.ledger.cp != null && cur.ledger.cp == prev.ledger.cp)
                line("BOOKS", books(cur))
                line("DRIFT", cur.ledger.drift)
                // Apart from rewards paid since (each with an entry), the hero is the old one: same class, name, perks.
                line("IDENTITY_KEPT", cur.heroClass == prev.heroClass && cur.name == prev.name && cur.seed == prev.seed && cur.perks == prev.perks)
                line("SPEED_FROM_SET", cur.stable.speedFrom > 0)
                // P4-07 closeout (finding 7): the checkpoint against one worked out from the older file's JSON alone (not the
                // ledger code), its origin and time, and no unexpected payout since.
                val prevJson = json.parseToJsonElement(f.readText()) as kotlinx.serialization.json.JsonObject
                val copiedAt = f.lastModified()
                if (cp != null) {
                    val ind = P402Expect.independentCheckpoint(prevJson, cp.at, cp.why)
                    line("CP_BAL_INDEPENDENT", cp.bal == ind.bal)
                    line("CP_CLAIMS_HASH_INDEPENDENT", cp.claimed == ind.claimed && cp.claimedHash == ind.claimedHash)
                    line("CP_LEVEL_INDEPENDENT", cp.level == ind.level && cp.peakLevel == ind.peakLevel)
                    line("CP_XP_INDEPENDENT", kotlin.math.abs(cp.xpBook - ind.xpBook) < 1e-6)
                    line("CP_AT_AFTER_UPDATE", cp.at >= copiedAt && cp.at <= System.currentTimeMillis())
                }
                val prevClaims = prev.claimed
                val rewardCls = setOf(Ledger.LOOT, Ledger.VICTORY, Ledger.QUEST, Ledger.RAID, Ledger.SURPRISE, Ledger.LEVEL)
                // Unexpected: an entry paying something the older hero had already claimed, one not claimed now, or any
                // other kind of change (spend, correction, compensation, drift): nothing but new rewards ran since.
                // Only entries made since the update count (an older build's own ledger entries are checked by PREV_ENTRIES_KEPT).
                val unexpected = newEntries.count { e -> if (e.cls in rewardCls) e.ref in prevClaims || e.ref !in cur.claimed else true }
                line("UNEXPECTED_PAYOUTS", unexpected)
                line("NEW_REWARD_ENTRIES_EQUAL_NEW_CLAIMS", newEntries.count { it.cls in rewardCls } == (cur.claimed - prevClaims).size)
                // Gold now = the older hero's gold (read from its JSON) + exactly the gold the new entries paid.
                val prevGold = (prevJson["gold"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0
                line("GOLD_EXPLAINED", cur.gold == prevGold + newEntries.sumOf { it.d.gold })
                // P4-07 final verification 5: the older hero was settled by its own build before the update, so the update
                // must change nothing: exact claims, every balance, level, no new celebration, no entry; nothing delivered
                // that the older hero wasn't already waiting to show. A negative control mints one reward on a copy (never
                // saved) and must be caught.
                line("SETTLED_UPGRADE_CHANGES", P402Expect.upgradeChanges(prevJson, cur).joinToString(",").ifEmpty { "none" })
                // DEFERRED P4-07 final B-F6 (P4-17a): whole moments, not titles. Allowed: a moment the older hero was already
                // waiting to show, or the level moment the settle step makes from one of its waiting recaps.
                // Review A 1 / B 2: the settle step stamps a level moment it makes with the time it runs, so those are compared
                // without their time; every other moment must be exactly one the older hero was waiting to show.
                fun noTime(m: com.hobbies.tracker.rpg.BigMoment) = if (m.kind == "level") m.copy(at = 0) else m
                val waiting = (prev.pending + com.hobbies.tracker.rpg.RecapRewards.settle(prev.pending, emptySet()).show).map(::noTime).toSet()
                line("SETTLED_UPGRADE_NEW_DELIVERIES", store.deliveredForTest().count { noTime(it.second) !in waiting })
                val minted = com.hobbies.tracker.rpg.RewardRound.pay(cur, listOf(com.hobbies.tracker.rpg.RpgEvent("drop:p407neg:1", "drop", 25, 0, null, "negative control", 1)), System.currentTimeMillis(), false) { _, _ -> null }.state
                    .let { it.copy(pending = it.pending + com.hobbies.tracker.rpg.BigMoment("kill", "Negative control!", "never saved")) }
                // The negative control is measured against the hero as it is now, so it shows only what minting changed.
                val curJson = json.encodeToJsonElement(RpgState.serializer(), cur) as kotlinx.serialization.json.JsonObject
                line("SETTLED_UPGRADE_NEG_CONTROL", P402Expect.upgradeChanges(curJson, minted).joinToString(","))
                // Diagnostics (synthetic test data only): what the update paid or showed, if anything.
                line("SETTLED_UPGRADE_NEW_CLAIMS", (cur.claimed - prev.claimed).sorted().joinToString(","))
                line("SETTLED_UPGRADE_LOST_CLAIMS", (prev.claimed - cur.claimed).sorted().joinToString(","))
                line("SETTLED_UPGRADE_LEVEL", "${prev.lastLevel}->${cur.lastLevel}")
                line("SETTLED_UPGRADE_XP_BOOK", "${P402Expect.independentCheckpoint(prevJson, 0, "x").xpBook}->${P402Expect.independentCheckpoint(curJson, 0, "x").xpBook}")
                line("SETTLED_UPGRADE_ENTRIES", newEntries.joinToString(",") { "${it.cls}:${it.ref}:${it.d.gold}" })
                line("SETTLED_UPGRADE_NEW_PENDING", cur.pending.filter { p -> prev.pending.none { it == p } }.joinToString(",") { it.title })
            }
            "run" -> {
                if (store.state.value.cls == null) store.create(com.hobbies.tracker.rpg.HeroClass.MONK, "Ledger test")
                runCatching { store.process() }
                val s0 = store.state.value
                line("START_VERSION", s0.ledger.version)
                line("START_BOOKS", books(s0))
                // +1s until at least one reward is paid (at most 12): every new claim has its entry.
                val active = app.repo.activeNow().minByOrNull { it.id }
                var plus = 0
                while (active != null && plus < 12 && (store.state.value.claimed - s0.claimed).isEmpty()) {
                    app.repo.addProgress(active.id, 1.0); plus++
                    runCatching { store.process() }
                }
                val s1 = store.state.value
                line("PLUS_DONE", active != null)
                line("PLUS_TAPS", plus)
                line("PLUS_NEW_CLAIMS", (s1.claimed - s0.claimed).size)
                line("PLUS_NEW_ENTRIES", s1.ledger.seq - s0.ledger.seq)
                line("PLUS_NEW_CLAIMS_HAVE_ENTRIES", (s1.claimed - s0.claimed).all { c -> s1.ledger.entries.any { it.ref == c } })
                line("PLUS_BOOKS", books(s1))
                // Test gold, booked as a compensation entry (so the shop spends below always run).
                store.updateForTest { st ->
                    Ledger.record(st, st.copy(gold = st.gold + 1500, goldEarned = st.goldEarned + 1500), "fix:test:gold:${st.ledger.seq + 1}", Ledger.COMP, System.currentTimeMillis(), note = "Hobbies Test")
                }
                line("TEST_GOLD_BOOKS", books(store.state.value))
                val freeze = store.buyFreeze()
                val pack = store.buyPack()
                val s2 = store.state.value
                line("FREEZE", freeze is com.hobbies.tracker.rpg.RpgStore.Buy.Ok)
                line("FREEZE_ENTRY", if (freeze is com.hobbies.tracker.rpg.RpgStore.Buy.Ok) s2.ledger.entries.any { it.ref == "shop:freeze:${s2.freezesBought}" } else "n/a")
                line("PACK", pack is com.hobbies.tracker.rpg.RpgStore.Buy.Ok)
                line("PACK_ENTRY", if (pack is com.hobbies.tracker.rpg.RpgStore.Buy.Ok) s2.ledger.entries.any { it.ref == "shop:pack:${s2.packsOpened}" && it.cls == Ledger.SPEND } else "n/a")
                line("SHOP_BOOKS", books(s2))
                line("SUMMARY", Ledger.summary(s2))
                // Backup: the file's hero carries the same ledger (format 13).
                val ok = Backups.backupNow(app).isSuccess
                line("BACKUP", ok)
                val bf = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.lastModified() }
                val inspected = bf?.let { Backups.inspectFile(it) }
                val data = (inspected as? Inspection.Ok)?.data
                line("BACKUP_FORMAT", data?.version)
                val fileHero = data?.rpg?.let { BackupFormat.decodeHero(it) }
                val atBackup = store.state.value
                line("BACKUP_LEDGER_EQUAL", fileHero?.ledger == atBackup.ledger && fileHero != null && fileHero.ledger.version == Ledger.VERSION)
                // Exact restore of that backup: the ledger comes back exactly; the first change after it keeps it.
                if (data != null) {
                    val restoreAt = System.currentTimeMillis()
                    val r = Backups.restore(app, data)
                    line("RESTORE", r.javaClass.simpleName)
                    val restored = store.state.value
                    line("RESTORE_LEDGER_EQUAL", restored.ledger == fileHero!!.ledger)
                    runCatching { store.process() }
                    val after = store.state.value
                    line("AFTER_RESTORE_CP_KEPT", after.ledger.cp == fileHero.ledger.cp)
                    line("AFTER_RESTORE_BOOKS", books(after))
                    line("AFTER_RESTORE_OLD_CELEBRATIONS", after.pending.count { it.item == null && it.at <= restoreAt })
                }
                // D142 (DEF-20), free of the screen's own clean-up race (round 2 D-F1): an exact hero write (what a restore
                // does) of a hero holding an old celebration without a title. Whoever settles the moments first (this
                // hook or the screen) goes through the guarded update, which drops it before anything is handed out.
                // P4-07 closeout (finding 7): every hand-over is observed (also the screen's own), and a celebration earned
                // after the restore is the positive control: it is handed over exactly once.
                val old = com.hobbies.tracker.rpg.BigMoment("test", "P4-07 old celebration", "From before the restore", at = 1L)
                val handedBefore = store.deliveredSeqForTest()
                store.replaceExact(store.state.value.let { it.copy(pending = it.pending + old) })
                val shown = store.takePending(emptySet())
                val fresh = com.hobbies.tracker.rpg.BigMoment("test", "P4-07 new celebration", "Earned after the restore", at = System.currentTimeMillis() + 1)
                store.updateForTest { it.copy(pending = it.pending + fresh) }
                // Give the screen time to hand over (and play) what it may, then take the rest here.
                kotlinx.coroutines.delay(4_000)
                store.takePending(app.completions.heldItems())
                val handed = store.deliveredForTest().filter { it.first > handedBefore }.map { it.second }
                line("D142_OLD_SHOWN", shown.any { it.title == old.title })
                line("D142_OLD_DELIVERIES", handed.count { it.title == old.title })
                line("D142_NEW_DELIVERIES", handed.count { it == fresh })
                line("D142_OLD_LEFT", store.state.value.pending.any { it.title == old.title })
                line("D142_MARK_LEFT", store.restoreMark() != null)
                line("D142_BOOKS", books(store.state.value))
                val end = store.state.value
                line("DRIFT", end.ledger.drift)
                line("ENTRIES", end.ledger.entries.size)
                line("CLOUD_HAS_NO_LEDGER", !store.cloudJson().toString().contains("\"ledger\""))
            }
            "undo" -> {
                // D140: +1s until one gives a surprise (pity guarantees a chest within Surprises.PITY logs, if the day
                // has room), then Undo of that +1: the take-back is a correction linked to the surprise, its net is 0.
                runCatching { store.process() }
                val active = app.repo.activeNow().minByOrNull { it.id }
                if (active == null) { line("UNDO_TESTED", "no-active-title"); return }
                var id: String? = null
                var taps = 0
                val undoStart = System.currentTimeMillis()
                while (id == null && taps < com.hobbies.tracker.rpg.Surprises.PITY + 2) {
                    val before = store.state.value.recentSurprises.keys
                    app.repo.addProgress(active.id, 1.0); taps++
                    runCatching { store.process() }
                    id = (store.state.value.recentSurprises.keys - before).firstOrNull()
                }
                line("UNDO_TAPS", taps)
                // Round 2 D-F5: today's game-day count (not the highest of the window) and how many taps really logged.
                val today = Stable.clockOf(store.state.value, java.time.ZoneId.systemDefault()).gameDay(System.currentTimeMillis()).toString()
                line("TODAY_SURPRISES", store.state.value.stable.surpriseDays[today]?.count ?: 0)
                line("UNDO_LOGGED_TAPS", app.repo.allLogsOnce().count { it.itemId == active.id && it.at >= undoStart })
                if (id == null) { line("UNDO_TESTED", "no-surprise"); return }
                val paid = store.state.value
                line("SURPRISE_PAID_ENTRY", paid.ledger.entries.any { it.ref == id && it.cls == Ledger.SURPRISE })
                app.repo.undoLast()
                runCatching { store.process() }
                val st = store.state.value
                line("UNDO_TESTED", "true")
                line("UNDO_CORRECTION", st.ledger.entries.any { it.cls == Ledger.CORRECTION && it.link == id })
                line("UNDO_UNCLAIMED", id !in st.claimed)
                line("UNDO_NET_ZERO", (Ledger.net(st)[id] ?: 0) == 0)
                line("UNDO_BOOKS", books(st))
                line("UNDO_DRIFT", st.ledger.drift)
            }
            "state" -> {
                val st = store.state.value
                line("LEDGER_VERSION", st.ledger.version)
                line("CP_WHY", st.ledger.cp?.why)
                line("ENTRIES", st.ledger.entries.size)
                line("BOOKS", books(st))
                line("DRIFT", st.ledger.drift)
                line("EMPTY", st.ledger == RewardLedger())
            }
            else -> line("ERROR", "unknown step $step")
        }
    }
}

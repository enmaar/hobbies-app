package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RewardLedger
import com.hobbies.tracker.rpg.RpgState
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
                line("BOOKS", books(cur))
                line("DRIFT", cur.ledger.drift)
                // Apart from rewards paid since (each with an entry), the hero is the old one: same class, name, perks.
                line("IDENTITY_KEPT", cur.heroClass == prev.heroClass && cur.name == prev.name && cur.seed == prev.seed && cur.perks == prev.perks)
                line("SPEED_FROM_SET", cur.stable.speedFrom > 0)
            }
            "run" -> {
                if (store.state.value.cls == null) store.create(com.hobbies.tracker.rpg.HeroClass.MONK, "Ledger test")
                runCatching { store.process() }
                val s0 = store.state.value
                line("START_VERSION", s0.ledger.version)
                line("START_BOOKS", books(s0))
                // A +1: its rewards are entries.
                val active = app.repo.activeNow().minByOrNull { it.id }
                if (active != null) app.repo.addProgress(active.id, 1.0)
                runCatching { store.process() }
                val s1 = store.state.value
                line("PLUS_DONE", active != null)
                line("PLUS_NEW_CLAIMS_HAVE_ENTRIES", (s1.claimed - s0.claimed).all { c -> s1.ledger.entries.any { it.ref == c } })
                line("PLUS_BOOKS", books(s1))
                // Shop spends (only what the gold allows; nothing is given for the test).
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
                    // D142 (DEF-20): no celebration from before the restore is left to play.
                    line("AFTER_RESTORE_OLD_CELEBRATIONS", after.pending.count { it.item == null && it.at <= restoreAt })
                }
                val end = store.state.value
                line("DRIFT", end.ledger.drift)
                line("ENTRIES", end.ledger.entries.size)
                line("CLOUD_HAS_NO_LEDGER", !store.cloudJson().toString().contains("\"ledger\""))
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

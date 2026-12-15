package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.rpg.BigMoment
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RewardVault
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpg.VaultEntry
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P5-03b (D184, D187–D189), Hobbies Test only: the reward vault on the real hero, store and backup. KEY=value lines; never
 * prints titles. Commands, comma-separated, in order:
 *   pause/resume TEST ONLY: the screen's own hand-over (MainActivity) waits / goes on (no race with these checks)
 *   legacy      TEST ONLY: makes the hero look like one from before this build (vault not moved yet, two night-stash lines,
 *               one untagged big moment) and forgets this app run's vault copy, so the next round must make its own
 *   fault:copy  the next safety copy fails (fail closed: nothing moves)
 *   round       one reward round (the app's own; it moves the old lines after its checked copy)
 *   waitline    TEST ONLY: adds one waiting surprise line (as a night / car surprise leaves it; the producer is unit-tested)
 *   quiet       the app's lively-time hand-over (MainActivity): QUIET_SHOWN = lines handed over
 *   big         the app's big-moment hand-over (MainActivity): BIG_SHOWN = moments handed over
 *   token       keeps the vault card's save token (the card reads it when it shows)
 *   reveal      "Reveal all" with the kept token: REVEAL (true when saved)
 *   peek        PEEK_BIG / PEEK_QUIET: what the screen would show now, read only (nothing is used up)
 *   backup      a real backup now: FILE_VERSION, FILE_SAME (the vault), OLDER_APP_REFUSES (format 18)
 *   touch       empties the vault locally (the restore must bring it back)
 *   restore     restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 * Always printed last: VAULT_VERSION, ENTRIES, UNSEEN, WAITING, LEGACY, STASH, PENDING_PLAIN, SAFETY_N (time of the newest before-p503b copy, 0 = none), CLOUD_HAS_VAULT, FIRST_LINE, GOLD, CLAIMS, AUDIT (ledger clean).
 */
object P503bHooks {
    private var mark: RewardVault? = null // ChatGPT F05: the whole vault, compared structurally (==), never by hash
    private var token: com.hobbies.tracker.rpg.MarkGuard.Token? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "legacy" -> {
                store.vaultCopyFor = null
                val now = System.currentTimeMillis()
                store.updateForTest { st -> st.copy(vault = st.vault.copy(version = 0), stash = listOf("Mystery chest · +12 gold", "Critical hit · +5 gold"),
                    pending = st.pending + BigMoment("level", "Level test!", "smoke", at = now)) }
            }
"pause" -> store.screenHandOverPausedForTest = true
            "resume" -> store.screenHandOverPausedForTest = false
            "fault:copy" -> store.failNextVaultCopyForTest = true
            "round" -> line("ROUND", store.process())
            "waitline" -> { val now = System.currentTimeMillis()
                store.updateForTest { st -> st.copy(vault = Vault.put(st.vault, VaultEntry("vault:smoke:$now", null, "surprise", now, Vault.WAITING, Vault.PREVIEW, "Mystery chest!", "+1 gold"))) } }
            "quiet" -> line("QUIET_SHOWN", store.takeQuiet().size)
            "big" -> {
                // ChatGPT F02: what the screen does: the pending list settled, then each vault moment marked shown after it played.
                val shown = store.takePending((app as com.hobbies.tracker.HobbiesApp).completions.heldItems()).size
                val t = store.vaultToken()
                val vb = store.peekBig().count { store.markShown(it.first, t) }
                line("BIG_SHOWN", shown + vb)
            }
            "peek" -> { line("PEEK_BIG", store.peekBig().size); line("PEEK_QUIET", store.peekQuiet().size) }
            "token" -> token = store.vaultToken()
            "reveal" -> line("REVEAL", store.revealVault(null, token))
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                mark = h?.vault
                line("FILE_SAME", h != null && mark == store.state.value.vault)
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 18) !is Inspection.Ok }.getOrDefault(false))
            }
            "touch" -> store.updateForTest { st -> st.copy(vault = RewardVault(version = Vault.VERSION)) }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && store.state.value.vault == mark)
            }
        }
        val st = store.state.value
        line("VAULT_VERSION", st.vault.version)
        line("ENTRIES", st.vault.entries.size)
        line("UNSEEN", st.vault.entries.count { Vault.unseen(it) })
        line("WAITING", st.vault.entries.count { it.state == Vault.WAITING })
        line("LEGACY", st.vault.entries.count { it.id.startsWith("vault:legacy:") })
        line("STASH", st.stash.size)
        line("PENDING_PLAIN", st.pending.count { it.item == null })
        line("SAFETY_N", File(app.filesDir, "backups").listFiles()?.filter { it.name.startsWith("before-${RpgStore.VAULT_TAG}-") }
            ?.maxOfOrNull { it.name.removePrefix("before-${RpgStore.VAULT_TAG}-").removeSuffix(".json").toLongOrNull() ?: 0L } ?: 0L)
        line("CLOUD_HAS_VAULT", store.cloudJson(st).toString().contains("\"vault\""))
        // The real round's own line for today's first win (none / waiting / ready / revealed / revoked).
        val today = com.hobbies.tracker.rpg.Stable.dayKey(store.hero().clock.gameDay(System.currentTimeMillis()))
        line("FIRST_LINE", st.vault.entries.firstOrNull { it.id == Vault.idOf(com.hobbies.tracker.rpg.DayWins.firstId(today)) }?.let { "${it.state}:${it.cls}" } ?: "none")
        line("GOLD", st.gold)
        line("CLAIMS", st.claimed.size)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
    }
}

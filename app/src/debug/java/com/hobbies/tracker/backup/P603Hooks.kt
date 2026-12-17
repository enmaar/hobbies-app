package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.CelebrationStats
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpg.VaultEntry
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.QuietHours
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.screens.VaultReveal
import java.time.LocalTime

/**
 * P6-03 (D252, D254), Hobbies Test only: the celebration presentation on the real hero, store and screen. KEY=value
 * lines; never prints titles or reward names (only test lines' own made-up text, as ALT). Commands, comma-separated:
 *   pause | resume      TEST ONLY: the screen's own hand-over of vault lines (banner, big moments) waits / goes on
 *   clock:HH:MM | clock:real   TEST ONLY: the clock of the quiet-hours rule (so a run at any hour checks both cases)
 *   drive:1 | drive:0   the real drive-mode start (as the car Bluetooth sets it) / cleared
 *   line:<1..4>         TEST ONLY: adds a ready small line `vault:smoke603:<n>` at that level (made-up text), kept as LINE
 *   waitline            TEST ONLY: the same, waiting (as a night or car surprise leaves it)
 *   big:<kind>[:<RARITY>]  TEST ONLY: adds a ready big line `vault:smoke603big:<n>` (the screen plays it: build-up, card)
 *   open                the vault card's tap on LINE (VaultReveal.request): OPENED, MSG
 *   tap:next|all|later|done   a button of the open reveal (Reveal, Reveal all, Later, Done)
 *   revoke              TEST ONLY: Undo takes LINE back (its state becomes revoked)
 *   settle              TEST ONLY: marks unseen big moments left by earlier sections shown (the next played is the test's)
 *   settleall           TEST ONLY: reveals every unseen line (waiting/ready, big or small) left by earlier sections
 *   slow:<1..20>        TEST ONLY: stretches the big moments' build-up (so the real Back key can land inside it)
 *   clean               TEST ONLY: removes every smoke603 line; clock real, drive cleared, hand-over resumed
 *   get                 nothing
 * Always printed: STYLE, OPEN, LEVEL_SHOWN, STATE (LINE), BIG_STATE, OPENS, WAITS, FULL_SHOWN, SAVED, LATERS, BUILDS,
 * SOUNDS, STILL, ALT, CLOSED_BY_WAIT, PHASE, BIG_BUILDS, WIN_BUILDS, BIG_SKIPS, BIG_CARDS, QUIET_CARDS, BUILD_MS,
 * GOLD, CLAIMS, LEDGER (count), STICKERS (count).
 */
object P603Hooks {
    private var lineId: String? = null
    private var bigId: String? = null
    private var n = 0

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        suspend fun add(e: VaultEntry) { store.updateForTest { st -> st.copy(vault = Vault.put(st.vault, e)) } }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "pause" -> store.screenHandOverPausedForTest = true
            cmd == "resume" -> store.screenHandOverPausedForTest = false
            cmd == "clock:real" -> QuietHours.clockForTest = null
            cmd.startsWith("clock:") -> QuietHours.clockForTest = runCatching { LocalTime.parse(cmd.removePrefix("clock:")) }.getOrNull()
            cmd == "drive:1" -> app.repo.prefs.setDriveStart(System.currentTimeMillis())
            cmd == "drive:0" -> app.repo.prefs.setDriveStart(0)
            cmd.startsWith("line:") -> {
                val lv = cmd.removePrefix("line:").toIntOrNull()?.coerceIn(Vault.SECRET, Vault.FULL) ?: Vault.PREVIEW
                val id = "vault:smoke603:${System.currentTimeMillis()}:${++n}"
                add(VaultEntry(id, null, "surprise", System.currentTimeMillis(), Vault.READY, lv, "Test chest", "+1 test gold"))
                lineId = id
            }
            cmd == "waitline" -> {
                val id = "vault:smoke603:${System.currentTimeMillis()}:${++n}"
                add(VaultEntry(id, null, "surprise", System.currentTimeMillis(), Vault.WAITING, Vault.HINT, "Test chest", "+1 test gold"))
                lineId = id
            }
            cmd.startsWith("big:") -> {
                val parts = cmd.split(':')
                val kind = parts.getOrNull(1) ?: "level"
                val rarity = parts.getOrNull(2)?.let { r -> Rarity.entries.firstOrNull { it.name == r }?.name }
                val id = "vault:smoke603big:${System.currentTimeMillis()}:${++n}"
                add(VaultEntry(id, null, kind, System.currentTimeMillis(), Vault.READY, Vault.PREVIEW, "Test moment", "smoke", rarity, big = true))
                bigId = id
            }
            cmd == "open" -> {
                // Fix (first emulator run): a null answer means "opened", so the missing-line case is told apart first.
                val id = lineId
                val msg = if (id == null) "no line" else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { VaultReveal.request(app, id) }
                line("OPENED", msg == null)
                line("MSG", msg?.let { m -> when { m.contains("not driving") -> "driving"; m.contains("quiet hours") -> "quiet"; m.contains("Undo") -> "revoked"; m.contains("lively") -> "waiting"; else -> "other" } } ?: "")
            }
            cmd.startsWith("tap:") -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                line("TAPPED", VaultReveal.openId != null)
                if (VaultReveal.openId != null) VaultReveal.command = cmd.removePrefix("tap:")
            }
            cmd == "revoke" -> lineId?.let { id -> store.updateForTest { st -> st.copy(vault = st.vault.copy(entries = st.vault.entries.map { if (it.id == id) it.copy(state = Vault.REVOKED) else it })) } }
            cmd == "clean" -> {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { VaultReveal.close() }
                store.updateForTest { st -> st.copy(vault = st.vault.copy(entries = st.vault.entries.filter { !it.id.startsWith("vault:smoke603") })) }
                QuietHours.clockForTest = null
                app.repo.prefs.setDriveStart(0)
                store.screenHandOverPausedForTest = false
                CelebrationStats.slowForTest = 1
            }
            cmd.startsWith("slow:") -> CelebrationStats.slowForTest = cmd.removePrefix("slow:").toIntOrNull()?.coerceIn(1, 20) ?: 1
            cmd == "settle" -> {
                // TEST ONLY: unseen big moments left by earlier sections are marked shown, so the next one played is ours.
                store.updateForTest { st -> st.copy(vault = Vault.reveal(st.vault, st.vault.entries.filter { it.big && Vault.unseen(it) }.map { it.id }.toSet())) }
                line("SETTLED", true)
            }
            cmd == "settleall" -> {
                // TEST ONLY (P5-15 full run): every line earlier sections left unseen (waiting, ready; big or small) is
                // revealed, so no screen hand-over (wake, banner, big moment) changes the vault during a later section.
                store.updateForTest { st -> st.copy(vault = Vault.reveal(st.vault)) }
                line("SETTLED", true)
            }
            cmd == "get" -> Unit
            else -> line("ERR", "unknown command $cmd")
        }
        val st = store.state.value
        line("STYLE", Motion.celebrationNow(app))
        line("OPEN", VaultReveal.openId?.let { if (it == lineId) "line" else "other" } ?: "none")
        line("LEVEL_SHOWN", VaultReveal.levelShown)
        line("STATE", st.vault.entries.firstOrNull { it.id == lineId }?.state ?: "none")
        line("BIG_STATE", st.vault.entries.firstOrNull { it.id == bigId }?.state ?: "none")
        line("OPENS", VaultReveal.opens); line("WAITS", VaultReveal.waits)
        line("FULL_SHOWN", VaultReveal.fullShown); line("SAVED", VaultReveal.saved); line("LATERS", VaultReveal.laters)
        line("BUILDS", VaultReveal.builds); line("SOUNDS", VaultReveal.sounds); line("STILL", VaultReveal.lastStill)
        line("ALT", VaultReveal.lastAlt); line("CLOSED_BY_WAIT", VaultReveal.closedByWait)
        line("PHASE", CelebrationStats.phase.ifEmpty { "none" })
        line("BIG_BUILDS", CelebrationStats.builds); line("WIN_BUILDS", CelebrationStats.winBuilds)
        line("BIG_SKIPS", CelebrationStats.skips); line("BIG_CARDS", CelebrationStats.cards); line("QUIET_CARDS", CelebrationStats.quietCards)
        line("BUILD_MS", CelebrationStats.lastBuildMs)
        line("GOLD", st.gold); line("CLAIMS", st.claimed.size); line("LEDGER", st.ledger.entries.size); line("STICKERS", st.stickers.values.sum())
    }
}

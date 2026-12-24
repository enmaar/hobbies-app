package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.screens.DoneCard
import com.hobbies.tracker.ui.screens.DoneCardRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fresh-eyes idea 7 (D990-D993), Hobbies Test only: the done card. KEY=value lines.
 *   sample:<FULL|CALM|STILL>[:found]  opens a made-up card on the Quick pick (no save: a 45 min session with XP, gold,
 *                                     a streak and, with :found, one rare find), then: the state lines below
 *   stop                              the real in-app Save of the running timer (DoneCard.stop, the same call as the
 *                                     Save button), then: SAVED (minutes or null) and the state lines; TOAST when the
 *                                     card was replaced by the old toast (driving, nothing saved)
 *   slow:<N>                          the show runs N times slower (1 = normal), for the Skip check
 *   close                             closes the card (as "Done for now")
 *   state                             OPEN (yes/no), MODE, ACTION, PHASE (show/rest), OPENED, SKIPS, CLOSES, ONEMORE
 */
object DoneCardHooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        when {
            arg.startsWith("sample:") -> {
                val parts = arg.removePrefix("sample:").split(':')
                val mode = DoneCardRules.Mode.entries.firstOrNull { it.name == parts[0] } ?: DoneCardRules.Mode.FULL
                val pick = app.repo.allItemsOnce().firstOrNull { it.moment == Moment.QUICK && it.status == Status.ACTIVE }
                    ?: app.repo.allItemsOnce().firstOrNull()
                if (pick == null) { line("ERROR", "no title"); return }
                val before = DoneCardRules.Nums(11, 6000, 500, 1100, 1750, 7)
                val after = DoneCardRules.Nums(11, 6120, 620, 1100, 1785, 8)
                // CALM is the night card; "night" adds the night wording to another mode (night + Reduced motion = STILL).
                val night = mode == DoneCardRules.Mode.CALM || "night" in parts
                val finds = if ("found" in parts) listOf(
                    com.hobbies.tracker.rpg.VaultEntry("vault:test", "test", "sticker", 1L, com.hobbies.tracker.rpg.Vault.READY,
                        com.hobbies.tracker.rpg.Vault.PREVIEW, "Test card", "A made-up find", "EPIC"),
                ) else emptyList()
                withContext(Dispatchers.Main) { DoneCard.show(DoneCard.build(pick, 45, before, after, finds, mode, night)) }
            }
            arg == "stop" -> {
                var toast: String? = null
                val m = DoneCard.stop(app, null) { toast = it }
                line("SAVED", m)
                toast?.let { line("TOAST", it) }
            }
            arg.startsWith("slow:") -> DoneCard.slowForTest = arg.removePrefix("slow:").toIntOrNull() ?: 1
            arg == "close" -> withContext(Dispatchers.Main) { DoneCard.close() }
        }
        kotlinx.coroutines.delay(300)
        line("OPEN", if (DoneCard.current != null) "yes" else "no")
        line("MODE", DoneCard.current?.mode ?: "-")
        line("ACTION", DoneCard.current?.action ?: "-")
        line("LINES", DoneCard.current?.lines?.joinToString("+") { it.kind } ?: "-")
        line("PHASE", DoneCard.phase.ifEmpty { "-" })
        line("OPENED", DoneCard.opened); line("SKIPS", DoneCard.skips); line("CLOSES", DoneCard.closes); line("ONEMORE", DoneCard.oneMore)
    }
}

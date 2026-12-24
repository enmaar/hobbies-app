package com.hobbies.tracker.backup

import android.content.Context
import android.content.Intent
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ScrollDeal
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.ScrollCatches
import com.hobbies.tracker.system.ScrollDeals
import com.hobbies.tracker.ui.InterceptActivity

/**
 * Hobbies Test only (pop-up deal D1000/D1001, swipe D1002). Lives in src/debug like [TestHooks]; the real app doesn't
 * contain it. Works on the current made-up titles (test_p8home); KEY=value lines, never real titles.
 *
 *   test_popup run   – the deal through the real settings store, logs and +1: still to do (ASK), kept after a +1
 *                      (GRANT: 5 free minutes, deal ended), never at night (DROP), "Done" (+1 and 5 free minutes).
 *   test_popup card  – opens a real scroll card; prints NIGHT (the emulator clock is past bedtime: no deal then),
 *                      TITLES (how many titles the card can swipe through) and CATCH_ID.
 *   test_popup card_deal – opens the card with an open deal that isn't done yet (the "Your deal" card).
 *   test_popup reset – ends any deal and the pop-up's snooze.
 */
object PopupDealHooks {
    suspend fun step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val item = repo.activeNow().firstOrNull { ScrollDeal.offered(it) && it.moment != Moment.CAR }
        if (item == null && step != "reset") { out.append("ERROR=no current title for a deal\n"); return }
        when (step) {
            "run" -> {
                val it = item!!
                repo.prefs.setSnooze(0)
                var now = System.currentTimeMillis()
                ScrollDeals.start(app, it, now - 1_000)
                out.append("ASK=").append(ScrollDeals.check(app, now, night = false)).append('\n')
                out.append("ASK_KEEPS_DEAL=").append(repo.prefs.get().dealItem == it.id).append('\n')
                repo.plusOne(it.id)
                now = System.currentTimeMillis()
                out.append("AFTER_PLUS=").append(ScrollDeals.check(app, now, night = false)).append('\n')
                var s = repo.prefs.get()
                out.append("FREE_MIN=").append(Math.round((s.snoozeUntil - now) / 60_000.0)).append('\n')
                out.append("GRANT_ENDS_DEAL=").append(s.dealItem == 0L).append('\n')
                repo.prefs.setSnooze(0)
                ScrollDeals.start(app, it, System.currentTimeMillis())
                kotlinx.coroutines.delay(5)
                repo.plusOne(it.id)
                out.append("NIGHT=").append(ScrollDeals.check(app, System.currentTimeMillis(), night = true)).append('\n')
                s = repo.prefs.get()
                out.append("NIGHT_ENDS_DEAL=").append(s.dealItem == 0L && s.snoozeUntil == 0L).append('\n')
                ScrollDeals.start(app, it, System.currentTimeMillis())
                now = System.currentTimeMillis()
                out.append("DONE=").append(ScrollDeals.keep(app, it, now)).append('\n')
                s = repo.prefs.get()
                out.append("DONE_FREE_MIN=").append(Math.round((s.snoozeUntil - now) / 60_000.0)).append('\n')
                out.append("DONE_ENDS_DEAL=").append(s.dealItem == 0L).append('\n')
                repo.prefs.setSnooze(0)
            }
            "card", "card_deal" -> {
                repo.prefs.setSnooze(0)
                if (step == "card_deal") ScrollDeals.start(app, item!!, System.currentTimeMillis()) else ScrollDeals.drop(app)
                out.append("NIGHT=").append(ScrollDeals.night(app)).append('\n')
                out.append("TITLES=").append(ScrollCatches.swipeTitles(app, item!!).size).append('\n')
                val id = ScrollCatches.newId()
                app.startActivity(
                    Intent(app, InterceptActivity::class.java)
                        .putExtra(InterceptActivity.EXTRA_PKG, "com.instagram.android")
                        .putExtra(InterceptActivity.EXTRA_CATCH, id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                )
                out.append("CATCH_ID=").append(id).append('\n')
            }
            "reset" -> { ScrollDeals.drop(app); repo.prefs.setSnooze(0); out.append("RESET=ok\n") }
            else -> out.append("ERROR=unknown popup step\n")
        }
    }
}

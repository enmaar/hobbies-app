package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.DayWins
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.Stable
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P5-03a (D184–D186), Hobbies Test only: first win, combo and the streak tier on the real hero, store and backup. KEY=value
 * lines; never prints titles. Commands, comma-separated, in order:
 *   on          stamps `stable.winsFrom` = now (TEST ONLY: the app itself stamps 04:00 of the NEXT game day)
 *   off         sets it back to 0 (the next reward round with its safety copy stamps the next game day again)
 *   freshday    TEST ONLY: today's surprise record gets room again (count 0) and owed pity is cleared, so earlier smoke
 *               sections' +1s can't have filled the 3-a-day cap before the first win is checked
 *   plus        a real +1 (the +1 button's path) on the first current pick of a switched-on moment, then the reward round
 *   plus2       the same on a current pick of ANOTHER switched-on moment (for the combo), "none" when there is none
 *   round       one reward round
 *   backup      a real backup now: FILE_VERSION, FILE_SAME (winsFrom + today's day record + claims), OLDER_APP_REFUSES (format 17)
 *   touch       clears winsFrom, today's first-win/combo claims and today's frozen amounts locally (the restore must bring
 *               all three back)
 *   restore     restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 * Always printed last: ACTIVE_NOW (winsFrom set and not in the future), WINS_FROM_NEXT_DAY (stamped at 04:00 of a later
 * game day, the app's own activation), ROOM (slots left today in the 3-a-day cap), WINS_FROM_SET, FIRST_TODAY (claimed), FIRSTS_TODAY (count, never > 1), COMBO2_TODAY, MOMENTS
 * (distinct switched-on moments with a current pick), CLAIMS, GOLD, TIER (bronze/silver/gold/none of the visible streak),
 * TIER_VERSION, AUDIT (ledger clean).
 */
object P503aHooks {
    private var mark: String? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        suspend fun today() = Stable.dayKey(store.hero().clock.gameDay(System.currentTimeMillis()))
        suspend fun fp(st: com.hobbies.tracker.rpg.RpgState) = listOf(st.stable.winsFrom, st.stable.surpriseDays[today()]?.wins,
            st.claimed.filter { DayWins.isWin(it) }.sorted()).hashCode().toString()
        suspend fun plus(other: Boolean): String {
            val off = app.repo.prefs.get().ui.offMoments
            val active = app.repo.activeNow().filter { !it.setAside && it.moment !in off }.sortedBy { it.id }
            val first = active.firstOrNull() ?: return "none"
            val item = if (other) active.firstOrNull { it.moment != first.moment } ?: return "none" else first
            val r = app.repo.plusOne(item.id)
            runCatching { store.process() }
            return if (r != null) "ok" else "none"
        }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "on" -> store.updateForTest { st -> st.copy(stable = st.stable.copy(winsFrom = System.currentTimeMillis())) }
            "off" -> store.updateForTest { st -> st.copy(stable = st.stable.copy(winsFrom = 0)) }
            "freshday" -> { val d = today(); store.updateForTest { st -> st.copy(stable = st.stable.copy(pityOwed = 0,
                surpriseDays = st.stable.surpriseDays + (d to (st.stable.surpriseDays[d] ?: com.hobbies.tracker.rpg.SurpriseDay()).copy(count = 0)))) } }
            "plus" -> line("PLUS", plus(false))
            "plus2" -> line("PLUS2", plus(true))
            "round" -> line("ROUND", store.process())
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                mark = h?.let { fp(it) }
                line("FILE_SAME", h != null && mark == fp(store.state.value))
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 17) !is Inspection.Ok }.getOrDefault(false))
            }
            "touch" -> { val d = today(); store.updateForTest { st -> st.copy(claimed = st.claimed.filterNot { DayWins.isWin(it) && it.endsWith(":$d") }.toSet(),
                stable = st.stable.copy(winsFrom = 0, surpriseDays = st.stable.surpriseDays[d]?.let { st.stable.surpriseDays + (d to it.copy(wins = emptyMap())) } ?: st.stable.surpriseDays)) } }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && fp(store.state.value) == mark)
            }
        }
        val st = store.state.value
        val d = today()
        val off = app.repo.prefs.get().ui.offMoments
        val active = app.repo.activeNow().filter { !it.setAside && it.moment !in off }
        line("ROOM", com.hobbies.tracker.rpg.Surprises.DAILY_CAP - (st.stable.surpriseDays[d]?.count ?: 0))
        line("WINS_FROM_SET", st.stable.winsFrom > 0)
        val nowMs = System.currentTimeMillis()
        line("ACTIVE_NOW", st.stable.winsFrom in 1..nowMs)
        line("WINS_FROM_NEXT_DAY", st.stable.winsFrom > nowMs && java.time.Instant.ofEpochMilli(st.stable.winsFrom).atZone(java.time.ZoneId.systemDefault()).let { it.hour == com.hobbies.tracker.data.DayRules.RESET_HOUR && it.minute == 0 })
        line("FIRST_TODAY", DayWins.firstId(d) in st.claimed)
        line("FIRSTS_TODAY", st.ledger.entries.count { it.ref == DayWins.firstId(d) && it.cls == Ledger.FIRST_WIN } -
            st.ledger.entries.count { it.cls == Ledger.CORRECTION && it.link == DayWins.firstId(d) })
        line("COMBO2_TODAY", DayWins.comboId(2, d) in st.claimed)
        line("MOMENTS", active.map { it.moment }.distinct().size)
        line("CLAIMS", st.claimed.size)
        line("GOLD", st.gold)
        val tier = DayWins.tier(store.hero().streak)
        line("TIER", tier.tier.name.lowercase())
        line("TIER_VERSION", tier.version)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
    }
}

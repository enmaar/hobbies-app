package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.YearReview
import com.hobbies.tracker.ui.screens.YearProof
import java.time.LocalDate
import java.time.ZoneId

/**
 * P6-10 proof (early design §3), Hobbies Test only: the year in review page. KEY=value lines, numbers only (never a title,
 * note or goal text: the log of a public repository's check is public).
 *   test_p610 get                                  : ALLOWED, DEMO, YEAR, YEARS, LOGS, TOTAL, MEASURED, ESTIMATED, MONTH_SUM, LOG_SUM,
 *                                                    ACTIVE, DAYS, FIRSTS, REPLAYS, IMPORTED, FAVS, FUTURE, TALES, TALE_CLEAN, SHARE_CLEAN,
 *                                                    SHARE_NOTES_OFF, MEASURED_LOGS, NOTES_IN_SHARE, SHOWN_TOTAL, FRAMES, LIT (worked out again here from the same source).
 *   test_p610 set:demo=1|0,year=YYYY|0,month=1..12|0,scroll=N (card index; -1 none),parts=TOTALS+MOMENTS+FINISHED+FAVOURITES+NOTES : the page's in-memory choices
 *                                                    (parts joined with '+': a '|' would be a pipe in the adb shell command).
 */
object P610Hooks {
    suspend fun step(app: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "demo" -> YearProof.demo = v == "1"
                    "year" -> YearProof.year = v.toInt()
                    "month" -> YearProof.month = v.toInt()
                    "scroll" -> YearProof.scrollTo = v.toInt()
                    "parts" -> YearProof.parts = v.split('+', '|').filter { it.isNotBlank() }.map { YearReview.Part.valueOf(it) }.toSet()
                }
            }
        }
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val s = app.repo.snapshotNow()
        val demo = YearProof.demo
        val today = s.gameDayOf(now)
        val dayOf: (Long) -> LocalDate = if (demo) { t -> java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate() } else s::gameDayOf
        val year = YearProof.year.takeIf { it > 0 } ?: today.year
        val (items, logs) = if (demo) YearReview.Demo.build(year, zone, now) else s.items to s.logs
        val records = if (demo) emptyList() else app.rpgStore.state.value?.stable?.runs?.values?.flatMap { it.records }.orEmpty()
        val r = YearReview.of(year, items, logs, now, today, dayOf, records)
        // An independent sum of the same records (B42-T02): the year's logs, not in the future, every kind.
        val logSum = logs.filter { it.at <= now && dayOf(it.at).year == year }.sumOf { it.minutes }
        val measuredLogs = logs.filter { it.at <= now && dayOf(it.at).year == year && (it.kind == ProgressRules.KIND_TIMER || it.kind == ProgressRules.KIND_SYNC) }.sumOf { it.minutes }
        val tales = r.months.map { YearReview.adventure(it) }
        val titles = items.map { it.title }.filter { it.length >= 3 }
        val share = YearReview.shareText(r, YearProof.parts, items.mapNotNull { i -> i.note?.let { i.id to it } }.toMap())
        val idLike = Regex("""\b(goal|snd|ast|fact|op|kill|drop|chest)_[0-9a-f]{6,}|\b\d{7,}\b""")
        line("ALLOWED", YearProof.allowed)
        line("DEMO", demo)
        line("YEAR", year)
        line("YEARS", (if (demo) 2 else YearReview.years(items, logs, now, today, dayOf).size))
        line("LOGS", r.logs)
        line("TOTAL", r.total)
        line("MEASURED", r.measured)
        line("ESTIMATED", r.estimated)
        line("MONTH_SUM", r.months.sumOf { it.total })
        line("LOG_SUM", logSum)
        line("ACTIVE", r.activeDays)
        line("DAYS", "${r.daysSoFar}/${r.days}")
        line("FIRSTS", r.firsts.size)
        line("REPLAYS", r.replays.size)
        line("IMPORTED", r.imported.size)
        line("FAVS", r.favourites.size)
        line("FUTURE", r.future)
        line("TALES", tales.count { it.lines.isNotEmpty() })
        line("TALE_CLEAN", tales.none { t -> (listOf(t.title) + t.lines).any { l -> titles.any { l.contains(it) } || idLike.containsMatchIn(l) } })
        line("SHARE_CLEAN", !idLike.containsMatchIn(share))
        line("MEASURED_LOGS", measuredLogs)
        line("NOTES_IN_SHARE", items.mapNotNull { it.note }.filter { it.length >= 3 }.count { share.contains(it) })
        line("SHARE_NOTES_OFF", YearReview.Part.NOTES !in YearProof.parts && items.mapNotNull { it.note }.filter { it.length >= 3 }.none { share.contains(it) })
        line("SHOWN_TOTAL", YearProof.shown?.takeIf { it.year == year }?.total ?: -1)
        line("FRAMES", YearProof.frames)
        line("LIT", YearProof.lit)
        line("FINISH_LOGS", logs.count { it.kind == ProgressRules.KIND_FINISH })
    }
}

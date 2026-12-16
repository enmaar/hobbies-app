package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.YearReview
import com.hobbies.tracker.ui.screens.YearPage
import com.hobbies.tracker.ui.screens.YearShare
import java.time.LocalDate
import java.time.ZoneId

/**
 * P6-10 (design §3, D266-D268), Hobbies Test only: the year in review page. KEY=value lines, numbers only (never a title,
 * note or goal text: the log of a public repository's check is public).
 *   test_p610 get                                  : ALLOWED, DEMO, YEAR, YEARS, LOGS, TOTAL, MEASURED, ESTIMATED, MONTH_SUM, LOG_SUM,
 *                                                    ACTIVE, DAYS, FIRSTS, REPLAYS, IMPORTED, FAVS, FUTURE, TALES, TALE_CLEAN, SHARE_CLEAN,
 *                                                    SHARE_NOTES_OFF, MEASURED_LOGS, NOTES_IN_SHARE, SHOWN_TOTAL, FRAMES, LIT, PARTS, DEFAULT_PARTS,
 *                                                    HABIT_DAYS, SHARE_HABITS, SHARE_IMG, SHARE_LINES_DRAWN, PAGE_SHARE_SAME, WELCOME_ON, WELCOME_SHOWN, QUIET
 *                                                    (worked out again here from the same source).
 *   test_p610 set:demo=1|0,year=YYYY|0,month=1..12|0,scroll=N (card index; -1 none),parts=TOTALS+MOMENTS+FINISHED+FAVOURITES+HABITS+NOTES,
 *                 welcome=1|0,breakdays=N (Hobbies Test: pretend the last log was N days earlier) : the page's in-memory choices and the phone-only Welcome back switch
 *                                                    (parts joined with '+': a '|' would be a pipe in the adb shell command).
 */
object P610Hooks {
    suspend fun step(app: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "demo" -> YearPage.demo = v == "1"
                    "year" -> YearPage.year = v.toInt()
                    "month" -> YearPage.month = v.toInt()
                    "scroll" -> YearPage.scrollTo = v.toInt()
                    "welcome" -> com.hobbies.tracker.ui.screens.YearPrefs.setWelcome(app, v == "1")
                    "breakdays" -> YearPage.testBreakDays = v.toInt()
                    "parts" -> YearPage.parts = v.split('+', '|').filter { it.isNotBlank() }.map { YearReview.Part.valueOf(it) }.toSet()
                }
            }
        }
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val s = app.repo.snapshotNow()
        val demo = YearPage.demo
        val today = s.gameDayOf(now)
        val dayOf: (Long) -> LocalDate = if (demo) { t -> java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate() } else s::gameDayOf
        val year = YearPage.year.takeIf { it > 0 } ?: today.year
        val (items, logs) = if (demo) YearReview.Demo.build(year, zone, now) else s.items to s.logs
        val records = if (demo) emptyList() else app.rpgStore.state.value?.stable?.runs?.values?.flatMap { it.records }.orEmpty()
        val r = YearReview.of(year, items, logs, now, today, dayOf, records)
        // An independent sum of the same records (B42-T02): the year's logs, not in the future, every kind.
        val logSum = logs.filter { it.at <= now && dayOf(it.at).year == year }.sumOf { it.minutes }
        val measuredLogs = logs.filter { it.at <= now && dayOf(it.at).year == year && (it.kind == ProgressRules.KIND_TIMER || it.kind == ProgressRules.KIND_SYNC) }.sumOf { it.minutes }
        val tales = r.months.map { YearReview.adventure(it) }
        val titles = items.map { it.title }.filter { it.length >= 3 }
        val habitDays = if (demo) 0 else com.hobbies.tracker.ui.screens.habitDaysNow(year)
        val lines = YearReview.shareLines(r, YearPage.parts, items.mapNotNull { i -> i.note?.let { i.id to it } }.toMap(), habitDays)
        val share = lines.joinToString("\n")
        val img = YearShare.draw(year, lines).let { b -> "${b.width}x${b.height}".also { b.recycle() } }
        val drawn = YearPage.lastShareLines
        val idLike = Regex("""\b(goal|snd|ast|fact|op|kill|drop|chest)_[0-9a-f]{6,}|\b\d{7,}\b""")
        line("ALLOWED", YearPage.demoAllowed)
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
        line("SHARE_NOTES_OFF", YearReview.Part.NOTES !in YearPage.parts && items.mapNotNull { it.note }.filter { it.length >= 3 }.none { share.contains(it) })
        line("SHOWN_TOTAL", YearPage.shown?.takeIf { it.year == year }?.total ?: -1)
        line("FRAMES", YearPage.frames)
        line("LIT", YearPage.lit)
        line("PARTS", YearPage.parts.map { it.name }.sorted().joinToString("+"))
        line("DEFAULT_PARTS", YearReview.DEFAULT_PARTS.map { it.name }.sorted().joinToString("+"))
        line("HABIT_DAYS", habitDays)
        line("SHARE_HABITS", share.lines().count { it.startsWith("Habits kept") })
        line("SHARE_IMG", img)
        // Every preview line below the title made it onto the picture (none cut off), and the page's preview is this text.
        line("SHARE_LINES_DRAWN", "$drawn/${lines.size - 1}")
        line("PAGE_SHARE_SAME", YearPage.shareShown == share)
        line("WELCOME_SHOWN", YearPage.welcomeShown)
        line("QUIET", com.hobbies.tracker.ui.fx.Motion.nightOrDriving(app.repo.prefs.get()))
        line("WELCOME_ON", com.hobbies.tracker.ui.screens.YearPrefs.welcomeOn(app))
        line("FINISH_LOGS", logs.count { it.kind == ProgressRules.KIND_FINISH })
    }
}

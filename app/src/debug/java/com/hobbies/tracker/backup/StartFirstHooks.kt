package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.StartFirst
import com.hobbies.tracker.data.StartFirstStore
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo

/**
 * D970/D971 (Hobbies Test only). Notes a trip away for the Quick pick as Home's big "Read in Mihon" button does, without
 * opening Mihon (not on the emulator), so the run can check the way back; and a made-up Steam Deck game for the game
 * button. KEY=value lines, made-up titles only.
 *   away    the Quick pick was left 5 minutes ago at its current progress (coming back asks "How far?"): ITEM, MARK
 *   moved   the same, but noted at other progress, as if Trakt/AniList moved it meanwhile ("Already counted"): ITEM
 *   unarmed noted 5 minutes ago but never armed (Mihon couldn't open): the next return must ask nothing: ITEM
 *   state   the Quick pick's chapter, whether a trip is still noted, the last way back, the running timer:
 *           CHAPTER, PENDING, LAST, TIMER (item id or -1), GAME_HOURS
 *   landed  the Quick pick moves one chapter on now, as a late sync would while the question or sheet is open: CHAPTER
 *   clear   forgets any noted trip and the last way back: PENDING
 *   game    makes "P8 Start-first game" the Steam Deck pick (the old pick steps to Up next): GAME
 *   clean   removes the made-up game and gives the old Deck pick back: CLEAN_ITEMS
 */
object StartFirstHooks {
    private const val GAME = 8_800_000_040L
    private var oldDeck: Long? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val repo = app.repo
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val pick = repo.allItemsOnce().firstOrNull { it.moment == Moment.QUICK && it.status == Status.ACTIVE }
            when (cmd) {
                "unarmed" -> {
                    // As if the tap couldn't open Mihon: noted 5 minutes ago, Hobbies never left right after it.
                    if (pick == null) { line("ITEM", "none"); continue }
                    StartFirstStore.put(app, StartFirst.Away(pick.id, System.currentTimeMillis() - 5 * 60_000L, StartFirst.mark(pick)), left = false)
                    line("ITEM", pick.id)
                }
                "away", "moved" -> {
                    if (pick == null) { line("ITEM", "none"); continue }
                    val mark = if (cmd == "away") StartFirst.mark(pick) else "moved-by-a-linked-app"
                    // left = true: as if Mihon had opened (ON_STOP right after the tap).
                    StartFirstStore.put(app, StartFirst.Away(pick.id, System.currentTimeMillis() - 5 * 60_000L, mark), left = true)
                    line("ITEM", pick.id); line("MARK", mark)
                }
                "state" -> {
                    line("CHAPTER", pick?.chapter ?: "none"); line("PENDING", StartFirstStore.pending(app)); line("LAST", StartFirstStore.last(app).ifEmpty { "-" }); line("HELP_DONE", StartFirstStore.helpDone(app))
                    line("TIMER", repo.prefs.get().timerItemId.takeIf { it > 0 } ?: -1)
                    line("GAME_HOURS", repo.get(GAME)?.hoursPlayed ?: "none")
                }
                "landed" -> {
                    if (pick == null) { line("ITEM", "none"); continue }
                    repo.save(pick.copy(chapter = pick.chapter + 1)); line("CHAPTER", repo.get(pick.id)?.chapter)
                }
                "clear" -> { StartFirstStore.forget(app); line("PENDING", StartFirstStore.pending(app)) }
                "game" -> {
                    val all = repo.allItemsOnce()
                    if (all.none { it.id == GAME }) {
                        all.firstOrNull { it.moment == Moment.DECK && it.status == Status.ACTIVE }?.let { if (oldDeck == null) oldDeck = it.id }
                        val head = (all.filter { it.moment == Moment.DECK && it.status == Status.UP_NEXT }.minOfOrNull { it.queueOrder } ?: 1) - 1
                        val keep = all.map { if (it.moment == Moment.DECK && it.status == Status.ACTIVE) it.copy(status = Status.UP_NEXT, queueOrder = head) else it }
                        val g = Item(id = GAME, title = "P8 Start-first game", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE,
                            hoursPlayed = 3.0, addedAt = System.currentTimeMillis() - 86_400_000L)
                        repo.withProgressPaused { repo.replaceAll(keep + g, repo.allLogsOnce(), repo.allOpsOnce()) }
                    }
                    line("GAME", "ok")
                }
                "clean" -> {
                    if (repo.prefs.get().timerItemId == GAME) com.hobbies.tracker.system.Timer.cancel(app)
                    val all = repo.allItemsOnce()
                    val n = all.count { it.id == GAME }
                    if (n > 0) repo.withProgressPaused { repo.replaceAll(all.filter { it.id != GAME }, repo.allLogsOnce().filter { it.itemId != GAME }, repo.allOpsOnce()) }
                    val back = oldDeck?.let { repo.get(it) }
                        ?: repo.allItemsOnce().takeIf { l -> n > 0 && l.none { it.moment == Moment.DECK && it.status == Status.ACTIVE } }
                            ?.filter { it.moment == Moment.DECK && it.status == Status.UP_NEXT }?.minByOrNull { it.queueOrder }
                    back?.let { repo.moveTo(it.id, com.hobbies.tracker.data.Place.NOW) }
                    oldDeck = null
                    line("CLEAN_ITEMS", n)
                }
                else -> line("UNKNOWN", cmd)
            }
        }
    }
}

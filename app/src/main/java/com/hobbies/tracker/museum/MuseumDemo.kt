package com.hobbies.tracker.museum

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Bal
import com.hobbies.tracker.rpg.CompletionRecord
import com.hobbies.tracker.rpg.Encounter
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.LedgerEntry
import com.hobbies.tracker.rpg.RewardLedger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Runs
import com.hobbies.tracker.rpg.StableRewards
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.TitleRuns
import kotlin.random.Random

/**
 * P6-08p (proof): a made-up history, kept in memory only (never saved, synced or sent), so the museum can be shown and
 * load-tested (B39-T01: 5 000 rows) on a Hobbies Test without a real past. Neutral invented titles, no personal data.
 */
object MuseumDemo {
    data class World(val items: List<Item>, val logs: List<LogEntry>, val hero: RpgState)

    private val titles = listOf(
        "Ember Road", "The Quiet Lighthouse", "Starfall Academy", "Moss & Iron", "Paper Moons", "Crown of Tides",
        "The Long Winter", "Lantern Keepers", "Sky Orchard", "Glass Fox", "Echoes of Arden", "River of Clocks",
        "Ninth Gate", "Velvet Comet", "Salt and Sorcery", "Hollow Kings", "Amber Sea", "The Last Library",
    )
    private val types = listOf(MediaType.MANGA, MediaType.AUDIOBOOK, MediaType.GAME, MediaType.ANIME, MediaType.SERIES, MediaType.MANGA)

    fun world(rows: Int = 400, now: Long = System.currentTimeMillis(), seed: Int = 6_08): World {
        val rnd = Random(seed)
        val day = 86_400_000L
        val items = titles.mapIndexed { i, t ->
            val type = types[i % types.size]
            val moment = when (type) {
                MediaType.MANGA -> Moment.QUICK; MediaType.AUDIOBOOK -> Moment.CAR; MediaType.GAME -> if (i % 2 == 0) Moment.DECK else Moment.BIG_SCREEN
                else -> Moment.BEDTIME
            }
            val finished = i < 13
            // Title 12 was finished once and is being replayed now (Runs.reset: ACTIVE, no finish time; its record stays).
            val replaying = i == 12
            Item(
                id = 9_000L + i, title = t, type = type, moment = moment,
                status = if (replaying) Status.ACTIVE else if (finished) Status.FINISHED else Status.UP_NEXT,
                // One finished title without a recorded finish time (B38-T01: shown as "not recorded").
                finishedAt = if (finished && i != 7 && !replaying) now - (i * 9L + 2) * day else null,
                rating = if (finished) listOf(5, 4, 5, 3, 5, 4, 2, null, 5, 4, 5, 3, 4)[i] else null,
                note = if (finished && i % 3 == 0) "Loved the ending" else null,
            )
        }
        val logs = (0 until rows).map { n ->
            val it = items[rnd.nextInt(items.size)]
            LogEntry(id = 50_000L + n, itemId = it.id, moment = it.moment, type = it.type,
                at = now - rnd.nextLong(1, 180 * day), minutes = if (n % 17 == 0) 0 else rnd.nextInt(5, 90), units = 1.0,
                kind = if (n % 9 == 0) "TIMER" else "PLUS")
        }
        val won = items.filter { it.status == Status.FINISHED }.take(8)
        val enc = won.mapIndexed { k, it ->
            Encounter(id = "enc-demo-$k", item = it.id, state = Encounters.WON, wonAt = it.finishedAt ?: 0,
                cause = if (k == 5) Encounters.CATCH_UP else Encounters.FINISH, tier = 1 + k % 5)
        }.groupBy { it.item.toString() }
        // Title 0: finished twice (run 1 long ago, run 2 = the item's current finish, same record id as Runs makes it).
        // Title 12: finished once, being replayed now.
        val r0 = items[0]; val r12 = items[12]
        val firstAt = now - 120 * day
        val runs = mapOf(
            r0.id.toString() to TitleRuns(run = 2, records = listOf(
                CompletionRecord(Runs.recordId(r0.id, firstAt), r0.id, 1, r0.title, r0.type, r0.moment, finishedAt = firstAt, rating = 4),
                CompletionRecord(Runs.recordId(r0.id, r0.finishedAt!!), r0.id, 2, r0.title, r0.type, r0.moment, finishedAt = r0.finishedAt!!, progress = "Chapter 120", minutes = 310, rating = 5),
            )),
            r12.id.toString() to TitleRuns(run = 2, records = listOf(
                CompletionRecord(Runs.recordId(r12.id, now - 150 * day), r12.id, 1, r12.title, r12.type, r12.moment, finishedAt = now - 150 * day, rating = 4),
            )),
        )
        var seq = 0L
        val ledger = buildList {
            won.forEach { add(LedgerEntry(++seq, "kill:${it.id}", Ledger.VICTORY, it.finishedAt ?: now, Bal(gold = 40, earned = 40))) }
            (1..12).forEach { lv -> add(LedgerEntry(++seq, "level:$lv", Ledger.LEVEL, now - (60 - lv * 4L) * day, Bal(gold = 10 * lv, earned = 10 * lv))) }
            add(LedgerEntry(++seq, "shop:home:1", Ledger.SPEND, now - 30 * day, Bal(gold = -50, home = 1)))
            add(LedgerEntry(++seq, "drop:${won[1].id}:s1:3", Ledger.LOOT, now - 20 * day, Bal(gold = 15, earned = 15)))
            add(LedgerEntry(++seq, "fix:drop:${won[1].id}:s1:3", Ledger.CORRECTION, now - 19 * day, Bal(gold = -15, earned = -15), link = "drop:${won[1].id}:s1:3", note = "duplicate drop taken back"))
        }
        // Cards: a good part of every set, all of the first set (so one monument stands).
        val stickers = Stickers.all.mapIndexedNotNull { k, s -> if (s.set?.ordinal == 0 || k % 3 == 0) s.id to 1 else null }.toMap()
        val hero = RpgState(heroClass = "MONK", name = "Demo", stickers = stickers,
            stable = StableRewards(encounters = enc, runs = runs), ledger = RewardLedger(version = 1, seq = seq, entries = ledger))
        return World(items, logs, hero)
    }
}

package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore

/**
 * Phase 8 B1a Sanctuary Home (D788), Hobbies Test only: a made-up manga whose real fight is an Ink Wyrm, so the emulator
 * run and the review pictures show the owner's bundled Ink Wyrm portraits on Home through the app's own paths (encounters
 * switched on, a real +1, the real reward round). The creature kind follows the encounter id, so the made-up title gets a
 * fixed id in its own high band that the app's rule maps to an Ink Wyrm. KEY=value lines, never real titles.
 *   wyrm   switches encounters on, adds "P8 Sanctuary manga" as the quick pick (the old pick steps to Up next), +1, one
 *          round: KIND, HP, MAX
 *   oni    round 2 (F07/F11): the same with a second made-up manga whose fight is a Paper Oni (no bundled art yet), so
 *          the strip switches between two real boss identities and shows the truthful cover fallback: KIND
 *   long   B1b round 2 (F02): a made-up Bedtime series with a long title becomes the Bedtime pick and a second one with a
 *          longer title heads its Up next (the old pick steps to Up next, remembered once): LONG
 *   clean  removes the made-up titles and their logs and gives the quick pick back: CLEAN_ITEMS
 */
object P8HomeHooks {
    private const val PREFIX = "P8 Sanctuary manga"
    /** enc:8800000000:s1 is an Ink Wyrm (Encounters.originalBoss); far from every id Hobbies Test hands out. */
    private const val ID = 8_800_000_000L
    /** enc:8800000003:s1 is a Paper Oni (same rule); round 2 only. */
    private const val ONI = 8_800_000_003L
    private var oldPick: Long? = null
    /** B1b round 2: the made-up long-title Bedtime pick and its Up next head (same far band). */
    private const val LONG_NOW = 8_800_000_010L
    private const val LONG_NEXT = 8_800_000_011L
    private var oldBed: Long? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val repo = app.repo
        val store = app.rpgStore
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "wyrm" -> made(c, ID, PREFIX, ::line)
            "oni" -> made(c, ONI, "$PREFIX (oni)", ::line)
            "long" -> {
                val all = repo.allItemsOnce()
                if (all.none { it.id == LONG_NOW }) {
                    all.firstOrNull { it.moment == Moment.BEDTIME && it.status == Status.ACTIVE }?.let { if (oldBed == null) oldBed = it.id }
                    val head = (all.filter { it.moment == Moment.BEDTIME && it.status == Status.UP_NEXT }.minOfOrNull { it.queueOrder } ?: 1) - 2
                    val keep = all.map { if (it.moment == Moment.BEDTIME && it.status == Status.ACTIVE) it.copy(status = Status.UP_NEXT, queueOrder = head + 1) else it }
                    val now = System.currentTimeMillis() - 86_400_000L
                    val a = Item(id = LONG_NOW, title = "The Quiet Detectives of Holloway Lane", type = MediaType.SERIES, moment = Moment.BEDTIME,
                        status = Status.ACTIVE, season = 2, episode = 3, seasonEpisodes = "8,8", addedAt = now)
                    val b = Item(id = LONG_NEXT, title = "Holloway's Holistic Investigation Bureau", type = MediaType.SERIES, moment = Moment.BEDTIME,
                        status = Status.UP_NEXT, queueOrder = head, seasonEpisodes = "8", addedAt = now)
                    repo.withProgressPaused { repo.replaceAll(keep + a + b, repo.allLogsOnce(), repo.allOpsOnce()) }
                }
                line("LONG", "ok")
            }
            "clean" -> {
                val all = repo.allItemsOnce()
                val ids = setOf(ID, ONI, LONG_NOW, LONG_NEXT)
                val n = all.count { it.id in ids }
                if (n > 0) repo.withProgressPaused { repo.replaceAll(all.filter { it.id !in ids }, repo.allLogsOnce().filter { it.itemId !in ids }, repo.allOpsOnce()) }
                // Review A1/B3: the smoke run restarts the app between wyrm and clean (the kept id is gone then), so the head
                // of the Quick queue becomes the pick again when Quick has none; the made-up fight goes too.
                val back = oldPick?.let { repo.get(it) }
                    ?: repo.allItemsOnce().takeIf { l -> l.none { it.moment == Moment.QUICK && it.status == Status.ACTIVE } }
                        ?.filter { it.moment == Moment.QUICK && it.status == Status.UP_NEXT }?.minByOrNull { it.queueOrder }
                back?.let { repo.moveTo(it.id, com.hobbies.tracker.data.Place.NOW) }
                oldPick = null
                val bed = oldBed?.let { repo.get(it) }
                    ?: repo.allItemsOnce().takeIf { l -> all.any { it.id == LONG_NOW || it.id == LONG_NEXT } && l.none { it.moment == Moment.BEDTIME && it.status == Status.ACTIVE } }
                        ?.filter { it.moment == Moment.BEDTIME && it.status == Status.UP_NEXT }?.minByOrNull { it.queueOrder }
                bed?.let { repo.moveTo(it.id, com.hobbies.tracker.data.Place.NOW) }
                oldBed = null
                store.updateForTest { st -> st.copy(stable = st.stable.copy(encounters = st.stable.encounters - ID.toString() - ONI.toString() - LONG_NOW.toString() - LONG_NEXT.toString())) }
                line("CLEAN_ITEMS", n)
                line("PICK_BACK", if (back != null) "yes" else "no")
            }
            else -> line("UNKNOWN", cmd)
        }
    }

    /** A made-up manga [id] becomes the quick pick (the old pick steps to the head of Up next, remembered once), +1, one round. */
    private suspend fun made(c: Context, id: Long, title: String, line: (String, Any?) -> Unit) {
        val app = c.applicationContext
        val repo = app.repo
        val store = app.rpgStore
        store.updateForTest { st -> st.copy(stable = st.stable.copy(encountersFrom = System.currentTimeMillis() - 60_000)) }
        val all = repo.allItemsOnce()
        if (all.none { it.id == id }) {
            all.firstOrNull { it.moment == Moment.QUICK && it.status == Status.ACTIVE }?.let { if (oldPick == null && it.id != ID && it.id != ONI) oldPick = it.id }
            // The old pick goes to the head of the Quick queue (the app's own top-insert rule), so `clean` can find
            // it again after an app restart.
            val head = (all.filter { it.moment == Moment.QUICK && it.status == Status.UP_NEXT }.minOfOrNull { it.queueOrder } ?: 1) - 1
            val keep = all.map { if (it.moment == Moment.QUICK && it.status == Status.ACTIVE) it.copy(status = Status.UP_NEXT, queueOrder = head) else it }
            val made = Item(id = id, title = title, type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE,
                chapter = 30, totalChapters = 100, addedAt = System.currentTimeMillis() - 86_400_000L)
            repo.withProgressPaused { repo.replaceAll(keep + made, repo.allLogsOnce(), repo.allOpsOnce()) }
        } else repo.moveTo(id, com.hobbies.tracker.data.Place.NOW)
        line("PLUS", if (repo.plusOne(id) != null) "ok" else "none")
        runCatching { store.process() }
        val e = store.state.value.stable.encounters[id.toString()]?.lastOrNull()
        line("KIND", e?.boss?.kind ?: "none")
    }
}

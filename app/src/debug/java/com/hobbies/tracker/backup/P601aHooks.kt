package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.story.StoryShadow

/**
 * P6-01a (save-free), Hobbies Test only: the story engine on the real hero and library, in memory. KEY=value lines.
 *   test_p601a on       : switch on; scenes count from now (D243 scenesFrom)
 *   test_p601a on:all   : switch on; every recorded achievement and finish with a known time counts (device check only)
 *   test_p601a run      : one engine pass
 *   test_p601a off      : switch off (forgets everything)
 *   test_p601a get      : the report
 * Report: ON, PASSES, TITLES, PLANNED, PREPARED, READ, OWED, STORED, REFUSED, SCENES, EVENTS, LAST_PLANNED, LAST_STORED,
 * VALID, ERROR, LEAK (a locked text visible), STORY_DB (story.db exists: never created by this), SAME_DB (story.db's
 * canon unchanged across this hook's last step).
 *
 * Turn 2 (D447/D448), the STORED engine (story.db; a safety copy first):
 *   test_p601a store:on       : switch the stored engine on; scenes count from now
 *   test_p601a store:on:all   : the same, every recorded achievement with a known time counts (device check only)
 *   test_p601a store:run      : one stored pass (the app's own reconcile)
 *   test_p601a store:failcopy : the next story safety copy fails (fail-closed check)
 *   test_p601a store:v1       : only without a story.db: writes one as P5-01 did (version 1, switched on, the synthetic
 *                               world on the first three titles); SEEDED=true|false
 *   test_p601a store:orphan   : D597: a planned beat with an OPEN request no job answers (as an older backup brings
 *                               back), written straight to story.db; ORPHAN=true|false. The next store:run closes it.
 *   test_p601a store:paid:on|off : P6-01b (D696): the queued writer on the free mock story route, or the in-pass mock
 *   test_p601a store:paid:forget : the text queue's file and the story try list are deleted (a new phone; the mock
 *                               journal keeps every key)
 *   test_p601a store:get      : the stored report
 * Stored report: S_ON, S_VERSION (story.db rows' version, 0 = none), S_PLANNED, S_PREPARED, S_READ, S_OWED, S_SCENES,
 * S_TICKETS, S_OPEN, S_SRC (nodes with a provenance), S_PAGES / S_PAGES_READ (D1050 pages along the way, unlocked), S_REFUSED, S_VALID, S_LEAK, S_ERROR, STORY_DB, COPIES (story safety copies),
 * S_CANCELLED (cancelled requests), TRY_LINES / TRY_MAX (D596: this phone's try list outside every backup: lines, most
 * tries of one beat); P_ON, P_HISTORY (this save has a history: a hero), P_JOBS, P_READY, P_OPEN (story text jobs), P_SENDS (the mock gateway's paid sends so far).
 */
object P601aHooks {
    /** story.db as it was right before and right after the hook's own last step (the real Story.reconcile may change it
     *  between steps, e.g. after a +1: that is not the shadow's doing, so only this window counts). */
    @Volatile private var sameDb = true

    private suspend fun db(c: Context) = Story.exists(c) to StoryShadow.storyDbFingerprint(c)

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("store:")) return stored(c, arg.removePrefix("store:"), ::line)
        val before = db(c)
        when (arg) {
            "on" -> StoryShadow.switchOn(c)
            "on:all" -> StoryShadow.switchOn(c, scenesFromOverride = 1L)
            "run" -> StoryShadow.run(c)
            "off" -> StoryShadow.switchOff()
        }
        if (arg != "get") sameDb = before == db(c)
        val r = StoryShadow.status.value
        line("ON", r.on); line("PASSES", r.passes); line("TITLES", r.titles)
        line("PLANNED", r.planned); line("PREPARED", r.prepared); line("READ", r.read); line("OWED", r.owed)
        line("STORED", r.stored); line("REFUSED", r.refused); line("SCENES", r.scenes); line("EVENTS", r.events)
        line("LAST_PLANNED", r.lastPlanned); line("LAST_STORED", r.lastStored)
        line("VALID", r.valid); line("ERROR", r.error ?: "none")
        line("LEAK", leak())
        line("STORY_DB", Story.exists(c))
        line("SAME_DB", sameDb)
    }

    private suspend fun stored(c: Context, arg: String, line: (String, Any?) -> Unit) {
        var error = "none"
        try {
            when (arg) {
                "on" -> if (!Story.engineOn(c)) error = "refused"
                "on:all" -> if (!Story.engineOn(c, scenesFromOverride = 1L)) error = "refused"
                "run" -> Story.reconcile(c)
                "failcopy" -> Story.failNextCopyForTest = true
                "orphan" -> line("ORPHAN", Story.seedOrphanForTest(c))
                // P6-01b (D696): the queued writer on the free mock route (`mock-story`), or back to the in-pass mock.
                "paid:on" -> com.hobbies.tracker.story.PaidStoryWriter.onForTest = true
                "paid:off" -> com.hobbies.tracker.story.PaidStoryWriter.onForTest = false
                // A new phone: the text queue's file and the story try list are gone (the journal still knows every key).
                "paid:forget" -> {
                    com.hobbies.tracker.generation.Generation.forgetTextForTest(c, file = true)
                    java.io.File(c.applicationContext.noBackupFilesDir, "story-tries.txt").delete()
                }
                "v1" -> {
                    val app = c.applicationContext
                    val ids = app.repo.allItemsOnce().map { it.id }.sorted()
                    val going = app.repo.activeNow().minByOrNull { it.id }?.id
                    val three = (listOfNotNull(going) + ids.filter { it != going }).take(3)
                    val now = System.currentTimeMillis()
                    val base = StoryRules.activate(com.hobbies.tracker.story.StoryState(), now)
                    val s = if (three.size == 3) com.hobbies.tracker.story.SyntheticWorld.build(base, now, three, mediaPos = 1.0) else base
                    line("SEEDED", Story.seedV1ForTest(app, s))
                }
            }
        } catch (e: com.hobbies.tracker.story.StoryError) { error = e.code }
        val r = Story.engineReport(c)
        line("S_ON", r.on); line("S_VERSION", r.stored); line("S_PLANNED", r.planned); line("S_PREPARED", r.prepared)
        line("S_READ", r.read); line("S_OWED", r.owed); line("S_SCENES", r.scenes); line("S_TICKETS", r.tickets)
        line("S_OPEN", r.openTickets); line("S_SRC", r.withSrc); line("S_REFUSED", r.refused); line("S_VALID", r.valid)
        line("S_LEAK", r.leak); line("S_ERROR", error); line("STORY_DB", Story.exists(c))
        line("S_CANCELLED", r.cancelled); line("TRY_LINES", r.tryLines); line("TRY_MAX", r.tryMax)
        line("S_PAGES", r.pages); line("S_PAGES_READ", r.pagesRead)
        pageDiag(c, line)
        paidLines(c, line)
        line("COPIES", Backups.dir(c).listFiles().orEmpty().count { it.name.startsWith("before-${Story.SAFETY_TAG}-") })
    }

    /** D1055 device check aid (numbers only): what the page rule sees for the first title that is going. */
    private suspend fun pageDiag(c: Context, line: (String, Any?) -> Unit) {
        val app = c.applicationContext
        val i = app.repo.activeNow().minByOrNull { it.id } ?: return line("S_PG", "none")
        val logs = app.repo.snapshotNow().logs.filter { it.itemId == i.id }
        val tr = app.rpgStore.state.value.stable.runs[i.id.toString()]
        line("S_PG", Story.pageDiagForTest(app, i, logs.map { com.hobbies.tracker.story.StoryPages.Log(it.at, it.kind) }, tr))
        line("S_PG_START", Story.pageStartForTest(app, i.id, tr?.run ?: 1))
    }

    /** P6-01b: the story text jobs (numbers only) and the mock gateway's sends so far. */
    private suspend fun paidLines(c: Context, line: (String, Any?) -> Unit) {
        val q = com.hobbies.tracker.generation.Generation.text(c)
        val jobs = q?.jobs().orEmpty().filter { it.kind == com.hobbies.tracker.story.PaidStoryWriter.KIND }
        line("P_ON", com.hobbies.tracker.story.PaidStoryWriter.on)
        line("P_HISTORY", com.hobbies.tracker.generation.Generation.history(c) != null)
        line("P_JOBS", jobs.size); line("P_READY", jobs.count { it.state == com.hobbies.tracker.generation.TextState.READY })
        line("P_OPEN", jobs.count { !it.state.final })
        line("P_SENDS", com.hobbies.tracker.generation.Generation.mock(c)?.state?.sends ?: -1)
    }

    /**
     * True when any text the wall hides (a draft or future fact version, by name or text) shows in the visible view, as a
     * whole phrase. D437 (P5-15 full run): a plain substring test called "Side tale 1" (title 1, still locked) a leak inside
     * the visible "Side tale 12: …" once a phone has ten or more titles; letters or digits right before or after the
     * phrase mean it is another name, not the hidden one.
     */
    private fun leak(): Boolean {
        val v = StoryShadow.view()
        val shown = v.nodes.map { it.text } + v.facts.map { it.text }
        return StoryShadow.hiddenTexts().any { h -> shown.any { wholePhrase(it, h) } }
    }

    internal fun wholePhrase(text: String, phrase: String): Boolean =
        phrase.isNotEmpty() && Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(phrase) + "(?![\\p{L}\\p{N}])").containsMatchIn(text)
}

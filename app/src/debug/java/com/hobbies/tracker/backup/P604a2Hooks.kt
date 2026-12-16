package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.StoryError
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.story.Talk

/**
 * P6-04a save part (D244, D247, D403), Hobbies Test only: the characters' memories in story.db (story version 3, backup
 * format 28). KEY=value lines; numbers and fixed codes only (never a memory text, title or story text).
 *   test_p604m get        : the numbers below
 *   test_p604m v2         : story.db rewritten as P6-01a turn 2 left it (version 2), from the phone's own canon (or a story
 *                           switched on now); refused once memories exist
 *   test_p604m failcopy   : the next story safety copy fails (fail-closed check of the version-3 rewrite)
 *   test_p604m events     : the memory clock starts (once, set back by 1 hour so the smoke's +1 counts) and the significant
 *                           events are remembered
 *   test_p604m talk       : the automatic summary of "What happens next?" today (D247 C)
 *   test_p604m keep       : bookmarks one synthetic shown line
 *   test_p604m edit       : edits the newest active memory
 *   test_p604m del        : forgets the newest active memory (tombstone first)
 * Output: M_VERSION (stored story version), M_CLOCK (memory clock running), M_ACTIVE, M_DELETED, M_TALK, M_KEPT, M_EDITED,
 * M_TOMBS (this phone's tombstone lines), M_VALID (StoryRules.problem or ok), M_GONE (the last forgotten id is not active),
 * M_ERROR, STORY_DB, COPIES (story safety copies).
 */
object P604a2Hooks {
    @Volatile private var lastForgotten: String? = null
    private const val EDITED = "Edited synthetic memory."

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        var error = "none"
        try {
            when (arg) {
                "v2" -> line("SEEDED", Story.reseedV2ForTest(app) { s -> if (s.active) s else StoryRules.activate(s, System.currentTimeMillis()) })
                "failcopy" -> Story.failNextCopyForTest = true
                "events" -> line("REMEMBERED", Story.rememberEvents(app, clockAt = System.currentTimeMillis() - 3_600_000L, start = true))
                "talk" -> line("REMEMBERED", Story.rememberTalk(app, "hero", "ask.next", mapOf("hero" to "Synthetic hero")))
                "keep" -> line("REMEMBERED", Story.bookmark(app, "hero", "Synthetic hero",
                    Talk.Said(Talk.Speaker.HERO, "hero.calm.open.day.1", "A synthetic line worth keeping."), System.currentTimeMillis()))
                "edit" -> Story.memories(app).firstOrNull()?.let { line("CHANGED", Story.editMemory(app, it.id, EDITED)) }
                "del" -> Story.memories(app).firstOrNull()?.let { lastForgotten = it.id; line("CHANGED", Story.deleteMemory(app, it.id)) }
            }
        } catch (e: StoryError) { error = e.code }
        val r = Story.memoryReport(app)
        val active = Story.memories(app)
        line("M_VERSION", r.stored)
        line("M_CLOCK", r.clock)
        line("M_ACTIVE", active.size)
        line("M_DELETED", r.deleted)
        line("M_TALK", active.count { it.source == "talk" })
        line("M_KEPT", active.count { it.source == "bookmark" })
        line("M_EDITED", active.count { it.summary == EDITED })
        line("M_TOMBS", Story.memoryTombstones(app).size)
        line("M_VALID", r.valid)
        line("M_GONE", lastForgotten?.let { id -> active.none { it.id == id } } ?: "none")
        line("M_ERROR", error)
        line("STORY_DB", Story.exists(app))
        line("COPIES", Backups.dir(app).listFiles().orEmpty().count { it.name.startsWith("before-${Story.SAFETY_TAG}-") })
    }
}

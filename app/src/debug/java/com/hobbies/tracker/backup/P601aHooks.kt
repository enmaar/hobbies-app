package com.hobbies.tracker.backup

import android.content.Context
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
 * canon unchanged since switch-on).
 */
object P601aHooks {
    @Volatile private var dbAtOn: Pair<Boolean, Int>? = null

    private suspend fun db(c: Context) = Story.exists(c) to (if (Story.exists(c)) Story.readForBackup(c).hashCode() else 0)

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        when (arg) {
            "on" -> { dbAtOn = db(c); StoryShadow.switchOn(c) }
            "on:all" -> { dbAtOn = db(c); StoryShadow.switchOn(c, scenesFromOverride = 1L) }
            "run" -> StoryShadow.run(c)
            "off" -> { StoryShadow.switchOff(); dbAtOn = null }
        }
        val r = StoryShadow.status.value
        line("ON", r.on); line("PASSES", r.passes); line("TITLES", r.titles)
        line("PLANNED", r.planned); line("PREPARED", r.prepared); line("READ", r.read); line("OWED", r.owed)
        line("STORED", r.stored); line("REFUSED", r.refused); line("SCENES", r.scenes); line("EVENTS", r.events)
        line("LAST_PLANNED", r.lastPlanned); line("LAST_STORED", r.lastStored)
        line("VALID", r.valid); line("ERROR", r.error ?: "none")
        line("LEAK", leak())
        val now = db(c)
        line("STORY_DB", now.first)
        line("SAME_DB", dbAtOn?.let { it == now } ?: true)
    }

    /** True when any text the wall hides (a draft or future fact version, by name or text) shows in the visible view. */
    private fun leak(): Boolean {
        val v = StoryShadow.view()
        val shown = v.nodes.map { it.text } + v.facts.map { it.text }
        val hidden = StoryShadow.hiddenTexts()
        return hidden.any { h -> shown.any { it.contains(h) } }
    }
}

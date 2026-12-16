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
 * canon unchanged across this hook's last step).
 */
object P601aHooks {
    /** story.db as it was right before and right after the hook's own last step (the real Story.reconcile may change it
     *  between steps, e.g. after a +1: that is not the shadow's doing, so only this window counts). */
    @Volatile private var sameDb = true

    private suspend fun db(c: Context) = Story.exists(c) to StoryShadow.storyDbFingerprint(c)

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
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

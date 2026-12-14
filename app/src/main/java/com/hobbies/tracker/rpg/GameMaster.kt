package com.hobbies.tracker.rpg

import com.hobbies.tracker.story.StoryView
import com.hobbies.tracker.story.VisibleChoice
import java.time.LocalDate

/**
 * P5-02c (D181): the local game master. A narrator, never an authority: it may only propose a calm line of wording,
 * point at one of today's open quests, and name a story fact or an open story choice that the P5-01 spoiler wall already
 * shows. It has no field for XP, gold, items, targets, tiers, claims, unlocks or the save (a test checks the field names),
 * and nothing here writes anything. Local templates only: no network, no AI, no cost. An AI version comes later, through
 * the one financial gateway (C02, G07), and must pass the same [validate].
 */
object GameMaster {
    /** What a game master (these templates now, a model later) may propose. Refs only: the text of a fact or choice is
     *  always taken from the visible story at show time, never from the proposal. */
    data class Proposal(val line: String, val focus: String? = null, val factRef: String? = null, val choiceRef: String? = null)

    /** What it may look at: today's quests, the titles you are on, and only the visible story. */
    data class Input(val day: LocalDate, val quests: List<Quest>, val titles: List<String>, val story: StoryView?, val calm: Boolean)

    /** What the Hero screen shows after [validate]. [focusId] is a quest id of today; [fact] and [choice] come from the view. */
    data class Shown(val line: String, val focusId: String?, val fact: String?, val choice: VisibleChoice?)

    const val MAX_LINE = 140

    /** Words a line may never use: the game master can't promise, hint at or talk about rewards. */
    private val rewardWords = Regex("\\b(xp|gold|loot|stickers?|shards?|levels?|rewards?|claims?|bonus|unlock(s|ed)?|pay(s|out)?|coins?)\\b", RegexOption.IGNORE_CASE)

    private val withTitle = listOf(
        "The road is quiet today. %s is there when you are ready.",
        "No rush today. %s waits for you, if it fits.",
        "Whatever you pick today counts. %s is one good place to start.",
        "A calm day for an adventure. %s is close at hand.",
    )
    private val plain = listOf(
        "The road is quiet today. Any quest below is a fine start.",
        "No rush today. Pick whatever fits.",
        "Whatever you pick today counts.",
    )

    /** The quest key inside a quest id "quest:<day>:<key>" (works for every pool, old or new). */
    fun key(questId: String): String = questId.substringAfterLast(':')

    /** The local templates: the same proposal all day, picked from the day. Silent (null) at night, quiet hours or driving. */
    fun propose(i: Input): Proposal? {
        if (i.calm || i.quests.isEmpty()) return null
        val seed = Math.floorMod(i.day.toEpochDay(), 997L).toInt()
        val open = i.quests.filter { !it.done }
        val focus = open.getOrNull(seed % open.size.coerceAtLeast(1))
        // A title that itself contains a reward word ("Gold Rush") would make the whole line fail [validate]: leave it out.
        val titles = i.titles.map { Rpg.shortTitle(it) }.filter { it.isNotBlank() && !rewardWords.containsMatchIn(it) }.distinct()
        val line = if (open.isEmpty()) "All of today's quests are done. Rest well." else if (titles.isNotEmpty())
            withTitle[seed % withTitle.size].format(titles[seed % titles.size]) else plain[seed % plain.size]
        val v = i.story?.takeIf { it.active }
        val fact = v?.facts?.maxWithOrNull(compareBy({ it.v }, { it.id }))?.id
        val choice = v?.choices?.firstOrNull { it.pick == null && !it.locked }?.id
        return Proposal(line, focus?.let { key(it.id) }, fact, choice)
    }

    /**
     * The only way a proposal reaches the screen. Rejects (null = the plain quest list) any line that is empty, too long,
     * more than one line or about rewards; a focus that is not one of today's open quests; a fact or choice the spoiler
     * wall doesn't show (or any story ref while the story is off); and everything at night, quiet hours or driving.
     */
    fun validate(p: Proposal?, i: Input): Shown? {
        if (p == null || i.calm) return null
        val line = p.line.trim()
        if (line.isEmpty() || line.length > MAX_LINE || line.contains('\n') || rewardWords.containsMatchIn(line)) return null
        val focus = p.focus?.let { k -> i.quests.firstOrNull { key(it.id) == k && !it.done } ?: return null }
        val v = i.story?.takeIf { it.active }
        val fact = p.factRef?.let { r -> v?.facts?.firstOrNull { it.id == r } ?: return null }
        val choice = p.choiceRef?.let { r -> v?.choices?.firstOrNull { it.id == r && it.pick == null && !it.locked } ?: return null }
        return Shown(line, focus?.id, fact?.text, choice)
    }

    /** The inputs for a hero: its own game day, today's quests, the titles still being fought, the visible story only. */
    fun input(hero: Hero, story: StoryView?, calm: Boolean) = Input(
        day = hero.clock.gameDay(hero.asOf), quests = hero.quests,
        titles = hero.bosses.filter { it.fighting }.map { it.item.title }, story = story, calm = calm,
    )

    /** Propose with the local templates and validate: what the Hero screen calls. */
    fun shown(i: Input): Shown? = validate(propose(i), i)
}

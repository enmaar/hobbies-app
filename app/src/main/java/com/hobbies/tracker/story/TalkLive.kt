package com.hobbies.tracker.story

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * P6-04a, save-free part (design `master-kit/reports/P6-01_P6-04_design.md` §3.2): the characters' local talk on the real
 * Hero screen, from the real hero, companion, boss and the spoiler wall's view. Pure (no Android): every rule is
 * unit-tested. It reads; it never writes the hero, the save, choices, unlocks or the story, and it keeps nothing (no
 * transcript; memories are [Memories], stored by [Story], P6-04a save part). Free and offline:
 * only the local dialogue bank ([TalkBank]) and the visible story. Every line passes [Talk.check] before it shows.
 *
 * The character context holds only what the lines need: the hero's name, the creator's temperament and role words (they
 * choose local lines and never leave the phone, D194), the companion's name and form, the current boss's name, one title
 * name and prologue legends (title names). No prayer, fitness, place, log time, note or rating is in it (C04, G09).
 */
object TalkLive {
    /** "Right after" a +1, timer or finish (the same minute rule as `BossStages.hit`). */
    const val NOW_MS = 60_000L
    /** A car or bedtime event within this long, with nothing logged since, gets a quiet line at the next open (D188). */
    const val CALM_MS = 12 * 3_600_000L
    /** A +1 after this many days without a log is a welcome back (never guilt). */
    const val BACK_DAYS = 7L
    /** From this hour the greeting is the night one (quiet hours themselves are silent). */
    const val EVENING_HOUR = 18

    /** What just happened, decided from the logs alone. [item] = the title it is about (null: none yet). */
    data class Scene(val context: String, val moment: Talk.Moment, val item: Long?, val bossFell: Boolean = false)

    private fun calmMoment(m: Moment) = m == Moment.CAR || m == Moment.BEDTIME

    /**
     * The scene for [now]: SILENT while driving, at bedtime or in quiet hours ([silentNow]); right after a log, the
     * matching reaction (finish, boss, a welcome back after [BACK_DAYS] days, or progress); a recent car or bedtime event
     * with nothing since, a quiet line; otherwise a day or night greeting. [wonAt] gives a title's latest boss win time.
     */
    fun scene(logs: List<LogEntry>, now: Long, silentNow: Boolean, zone: ZoneId, wonAt: (Long) -> Long = { 0L }): Scene {
        val recent = logs.filter { it.at <= now }.sortedWith(compareBy({ it.at }, { it.id }))
        val last = recent.lastOrNull()
        val item = last?.itemId
        if (silentNow) return Scene("open.day", Talk.Moment.SILENT, item)
        val hour = Instant.ofEpochMilli(now).atZone(zone).hour
        val greet = if (hour >= EVENING_HOUR) "open.night" else "open.day"
        if (last == null) return Scene(greet, Talk.Moment.NORMAL, null)
        val age = now - last.at
        if (age <= NOW_MS) {
            val calm = if (calmMoment(last.moment)) Talk.Moment.CALM else Talk.Moment.NORMAL
            val fell = wonAt(last.itemId).let { it > 0 && now - it in 0..NOW_MS }
            val before = recent.getOrNull(recent.size - 2)
            val ctx = when {
                last.kind == "FINISH" -> "finish"
                fell -> "boss"
                before != null && last.at - before.at >= BACK_DAYS * 86_400_000L -> "back"
                else -> "progress"
            }
            return Scene(ctx, calm, item, bossFell = fell && calm == Talk.Moment.NORMAL)
        }
        if (age <= CALM_MS && calmMoment(last.moment)) return Scene(greet, Talk.Moment.CALM, item)
        return Scene(greet, Talk.Moment.NORMAL, item)
    }

    /** A name that can go into a line: no placeholder braces, no reward or guilt word ("Gold Rush" is left out), not blank. */
    fun safeName(raw: String?): String? = raw?.replace("{", "")?.replace("}", "")?.replace('\n', ' ')?.trim()
        ?.takeIf { it.isNotBlank() && !Talk.bannedWords(it) }

    /** The temperament and role the hero creator chose (newest live version that has them), else calm and companion. */
    fun words(st: RpgState): Pair<String, String> {
        val v = st.identity.versions.lastOrNull { it.state != Identity.CANCELLED && (it.personality.isNotBlank() || it.relationship.isNotBlank()) }
        val t = v?.personality?.trim()?.lowercase()?.takeIf { it in Identity.TEMPERAMENTS } ?: "calm"
        val r = v?.relationship?.trim()?.lowercase()?.takeIf { it in Identity.ROLES } ?: "companion"
        return t to r
    }

    /**
     * The one character context for [focus] (the title the scene is about). Its companion speaks only while it walks with
     * the hero (not fallen, companions switched on); its boss is named only while that fight is open (B30-T03: never a
     * future stage). Growth (D245) is derived from boss victories, evolutions and falls, never stored.
     */
    fun context(view: StoryView, st: RpgState, items: List<Item>, focus: Long?, legends: List<Legend>, victories: Int): Talk.Context {
        val (temperament, role) = words(st)
        val hero = safeName(st.name) ?: "Hero"
        val item = focus?.let { id -> items.firstOrNull { it.id == id } }
        val sr = st.stable
        val cmp = if (Companions.active(sr)) item?.let { sr.companions[it.id.toString()] }?.takeIf { !Companions.fallen(it) } else null
        val fight = if (Encounters.on(sr, Long.MAX_VALUE) && item != null)
            sr.encounters[item.id.toString()]?.lastOrNull { it.state == Encounters.ACTIVE && it.boss.spoilerSafe } else null
        val evolutions = sr.companions.values.sumOf { c -> c.evos.count { !it.base } }
        val losses = sr.companions.values.sumOf { Companions.falls(it).size }
        return Talk.Context(
            view = view, hero = hero, temperament = temperament, role = role,
            companion = cmp?.let { safeName(it.name) } ?: "", companionForm = (cmp?.form ?: 0) + 1,
            boss = fight?.let { safeName(it.boss.name) }, title = item?.let { safeName(Rpg.shortTitle(it.title)) },
            legends = legends.mapNotNull { l -> safeName(Rpg.shortTitle(l.title))?.let { t ->
                TalkBank.line("legend.prologue.1")!!.replace("{hero}", hero).replace("{title}", t) } }.take(3),
            growth = Growth.traits(temperament, victories, evolutions, losses),
        )
    }

    /**
     * The lines for [scene]: the hero, the companion (when one walks along) and, right after a boss fell, the boss's last
     * words. Each one checked ([Talk.show]); a refused line becomes the cached quiet one. SILENT gives nothing.
     */
    fun lines(c: Talk.Context, scene: Scene, day: LocalDate, locked: List<String>): List<Talk.Said> {
        if (scene.moment == Talk.Moment.SILENT) return emptyList()
        val ctx = scene.context
        val out = mutableListOf<Talk.Said?>(Talk.react(c, Talk.Speaker.HERO, ctx, scene.moment, day))
        if (c.companion.isNotBlank()) out += Talk.react(c, Talk.Speaker.COMPANION, ctx, scene.moment, day)
        if (scene.bossFell) out += Talk.react(c, Talk.Speaker.BOSS, "boss", scene.moment, day)
        return out.mapNotNull { Talk.show(c, it, locked) }
    }

    /** Question bubbles (mode 2): only in a normal moment (never in a quiet or silent one). */
    fun bubbles(c: Talk.Context, scene: Scene): List<String> = if (scene.moment == Talk.Moment.NORMAL) Talk.bubbles(c) else emptyList()

    /** The hero's checked answer to a bubble, or null when the moment no longer allows one. */
    fun answer(c: Talk.Context, scene: Scene, bubble: String, locked: List<String>): Talk.Said? =
        if (bubble in bubbles(c, scene)) Talk.show(c, Talk.answer(c, Talk.Speaker.HERO, bubble), locked) else null

    /** P6-04a save part (D247 C): the names a conversation summary may use (already safe names from the context). */
    fun summaryValues(c: Talk.Context): Map<String, String> = buildMap {
        put("hero", c.hero)
        if (c.companion.isNotBlank()) put("companion", c.companion)
        c.title?.let { put("title", it) }
        c.boss?.let { put("boss", it) }
    }

    /** Growth's victories (D245, from unlock records): boss fights won, not rollout ones. Screen and hook share it. */
    fun victories(st: RpgState): Int = st.stable.encounters.values.sumOf { l -> l.count { it.state == Encounters.WON && !it.legacy } }

    /** A title's latest boss win (encounters on: the win time; else nothing, a plain finish is a finish). */
    fun wonAt(st: RpgState, item: Long): Long = st.stable.encounters[item.toString()].orEmpty()
        .filter { it.state == Encounters.WON && !it.legacy }.maxOfOrNull { it.wonAt } ?: 0L
}

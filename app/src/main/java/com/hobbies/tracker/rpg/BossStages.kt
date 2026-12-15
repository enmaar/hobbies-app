package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Status

/**
 * P5-07a (D210–D212, D214 = A, D324): what the active boss screens show. Pure and unit-tested; nothing here is saved,
 * paid or sent. The stage plan itself is P5-06a's locked [Encounter.stagePct]; this file only reads it.
 *
 * Save-free on purpose (D324): stage ids are P5-06a's registered D128 kind `stage` ([Encounters.stageId], D321 pick 6,
 * which replaces D210's draft `bst`), derived and shown, never written here; stage art entitlements, the art jobs and the
 * short manga entitlement (I04 producer, prepare-ahead, D213) come with P5-07b, which needs the reach dates kept.
 */
object BossStages {
    /** What the boss screens show about one boss. [plan] = the stage step in % (0 = no plan: unknown length or no fight). */
    data class View(
        val stage: Int,
        val stages: Int,
        val plan: Int,
        /** The damage % at which the next stage starts, or null (no plan, or the last stage is reached). */
        val nextAt: Int?,
        /** Whether the plan is P5-06a's locked one (a fight exists) or only a preview (encounters still switched off). */
        val locked: Boolean,
        /** Stage ids of the reached stages (display keys; never saved in P5-07a). Empty without a fight (a preview has no ids). */
        val ids: List<String>,
    )

    /**
     * The stage view of a boss. With a fight its locked plan counts (D210: fractions of the run's fixed max HP, so a new
     * length estimate never moves a stage). Without one (encounters off) the same rule previews it, marked not locked.
     * Unknown length = no stages (G16, P5-06a: won on the finish only); a defeated boss shows every stage.
     */
    fun view(b: Boss, fight: Encounter?): View {
        val plan = fight?.stagePct?.takeIf { it > 0 } ?: if (fight == null) Encounters.stagePlan(b.item, b.tier) else 0
        if (plan <= 0) return View(0, 0, 0, null, fight != null, emptyList())
        val stages = (100 + plan - 1) / plan
        val pct = (b.fraction * 100).toInt().coerceIn(0, 100)
        val stage = if (b.dead || fight?.state?.let { it != Encounters.ACTIVE } == true) stages else (pct / plan).coerceIn(0, stages)
        val next = if (stage >= stages) null else ((stage + 1) * plan).coerceAtMost(100)
        return View(stage, stages, plan, next, fight != null, fight?.let { f -> (1..stage).map { Encounters.stageId(f, it) } }.orEmpty())
    }

    /** The label of a stage line: "Stage 3 of 7", or the plain fallback before the first stage. */
    fun label(v: View): String = when {
        v.stages == 0 -> "Length unknown · won on the finish"
        v.stage == 0 -> "Stage 0 of ${v.stages} · first stage at ${v.plan}%"
        else -> "Stage ${v.stage} of ${v.stages}" + (v.nextAt?.let { " · next at $it%" } ?: "")
    }

    /**
     * The mock picture (Hobbies Test lab pictures 1–4) for a stage: pristine before the first stage, damaged in the first
     * half, critical in the second, defeated only when the boss is dead. Real stage art replaces this in P5-07b.
     */
    fun mockPicture(stage: Int, stages: Int, dead: Boolean): Int = when {
        dead -> 4
        stages <= 0 || stage <= 0 -> 1
        stage * 2 <= stages -> 2
        else -> 3
    }

    /** The damage tint on the drawn fallback card for a stage (0 = none, up to 0.45 at the last stage). */
    fun damageTint(stage: Int, stages: Int): Float = if (stages <= 0) 0f else 0.45f * stage.coerceIn(0, stages) / stages

    /**
     * Which boss the Home card shows: the fighting boss of the title with the newest log, else the fighting boss of the
     * moment that fits now, else none. Only titles in progress (never a finished replay or a shelf title) in a moment Home shows.
     */
    fun homeBoss(bosses: List<Boss>, logs: List<LogEntry>, now: com.hobbies.tracker.data.Moment?, visible: Set<com.hobbies.tracker.data.Moment>? = null): Boss? {
        // Review B4: never a boss from a moment hidden from (or switched off on) Home.
        val fighting = bosses.filter { it.fighting && it.item.status == Status.ACTIVE && (visible == null || it.item.moment in visible) }
        if (fighting.isEmpty()) return null
        val newest = logs.filter { l -> fighting.any { it.item.id == l.itemId } }.maxByOrNull { it.at }
        return newest?.let { l -> fighting.first { it.item.id == l.itemId } }
            ?: fighting.firstOrNull { it.item.moment == now }
    }

    /**
     * Whether a hit effect plays (AC 9): only for a genuine new log of this title (a +1, timer or finish row that was not
     * there when the screen opened, made in the last minute), never on opening the app, a sync of old rows or a provider's
     * episode count, never while driving or at bedtime, and never with motion off.
     */
    fun hit(seenLogIds: Set<Long>?, logs: List<LogEntry>, item: Long, now: Long, calm: Boolean, motionOff: Boolean): Boolean {
        if (seenLogIds == null || calm || motionOff) return false
        return logs.any { it.itemId == item && it.id !in seenLogIds && it.kind in GENUINE && now - it.at in 0..60_000L }
    }
    private val GENUINE = setOf("PLUS", "TIMER", "FINISH")

    /** D212: the boss's line slots. Local templates only (story-aware lines are P6-04; no AI text here). */
    enum class Slot { INTRO, HIT, STAGE, LAST }

    private val LINES = mapOf(
        Slot.INTRO to listOf("So you've come for me at last.", "Another page, another challenger.", "I've waited for you here."),
        Slot.HIT to listOf("Is that all?", "A scratch, nothing more.", "You'll pay for that one."),
        Slot.STAGE to listOf("You're stronger than you look…", "My armour cracks, but I still stand.", "Enough! Now I fight for real."),
        Slot.LAST to listOf("One more blow and it ends…", "So this is how my story closes.", "Finish it, then, if you can."),
    )

    /** The slot that fits a boss now: last words near the end, a stage line once a stage is reached, else the intro. */
    fun slot(v: View, b: Boss): Slot = when {
        b.dead -> Slot.LAST
        b.fraction >= 0.9f -> Slot.LAST
        v.stage > 0 -> Slot.STAGE
        else -> Slot.INTRO
    }

    /** One line for a slot, stable for the same boss and stage (no flicker between screens); no spoilers (never the work's text). */
    fun line(slot: Slot, b: Boss, stage: Int): String {
        val list = LINES.getValue(slot)
        return list[Math.floorMod((b.item.id * 31 + b.run * 7 + b.seg * 3 + stage).toInt(), list.size)]
    }

    /** The stage gallery: reached stages (number, the damage % it starts at) and the count still locked (B30-T03: no art, name or hint). */
    data class Gallery(val reached: List<Pair<Int, Int>>, val locked: Int)

    fun gallery(v: View): Gallery = Gallery((1..v.stage).map { it to (it * v.plan).coerceAtMost(100) }, (v.stages - v.stage).coerceAtLeast(0))

    /** Whether the title's media progress line can show an exact % (G16: unknown length shows none). */
    fun exactProgress(i: Item): Boolean = Encounters.lengthKnown(i)
}

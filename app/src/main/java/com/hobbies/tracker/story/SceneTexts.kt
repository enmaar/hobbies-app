package com.hobbies.tracker.story

/**
 * P6-01 proof (P6-01p, D173/D243): the local short-scene templates from `master-kit/content/story/SCENES.md` (generic,
 * placeholders only, no facts: they can never spoil a locked chapter; no reward words). The variant is picked stably
 * from the trigger id, so the same event always shows the same scene. Free, offline.
 */
object SceneTexts {
    /** key → (text, panel description). Keys are stable; a wording change is a new version of the same key. */
    val ALL: Map<String, Pair<String, String>> = linkedMapOf(
        "scene.rank.1" to ("The fire had burned down to embers when {hero} noticed it: the old ache in the shoulders was gone. The pack weighed what it always had, but the road ahead looked shorter, and the dark at its edges looked a little less sure of itself. Nothing in the world had changed. Something in {hero} had. Far off, a wolf called once and did not call again." to "{hero} standing by dying embers, shadow stretched long and taller than the body casting it."),
        "scene.rank.2" to ("There is a moment, on a long road, when the walking stops being something you do and becomes something you are. {hero} felt it somewhere between one lantern and the next: no flash, no voice from the sky, only a steadiness in the hands and the knowledge that the next fight would end differently from the last." to "Close on {hero}'s hands tightening a strap, scars old and new."),
        "scene.rank.3" to ("The scars did not fade. They never would. But that night {hero} looked at them in the firelight and saw, for the first time, not wounds but a map of everything already survived. The road would ask for more. It always did. This time there would be more to give." to "{hero} by firelight, studying a scarred forearm, expression hard and calm."),
        "scene.streak.silver.1" to ("Seven nights on the road without turning back. {hero} had stopped counting after the third, but the road had not: the frost on the morning grass now parted a little where {hero} walked, as if the cold had learned the name of someone who would not stop." to "Frost on grass, a thin clear path where {hero} has walked."),
        "scene.streak.silver.2" to ("A week, unbroken. The lanterns did not burn brighter for it; lanterns do not care. But {companion} had started sleeping with its back to {hero} and its face to the dark, and that was a kind of trust worth more than light." to "{companion} asleep facing outward into the night, {hero} asleep behind it."),
        "scene.streak.gold.1" to ("Thirty days. Somewhere around the twentieth, {hero} had stopped feeling the road as a weight and started feeling it as a current. Tonight the campfire burned with a flame the colour of old brass, and would not be put out by rain. Travellers who passed it in the dark would talk about it for years." to "A campfire with a deep amber-golden flame in heavy rain, untouched by it."),
        "scene.streak.gold.2" to ("A month of nights, unbroken. The old stories say that whoever keeps faith with the road that long carries a little of the first traveller's light without knowing it. {hero} did not believe the old stories. {hero} did notice that the dark kept its distance now." to "{hero} walking at night, a faint warm glow around the feet; darkness held back at arm's length."),
        "scene.raid.1" to ("When it was over, the field was quiet in the way only a battlefield can be. {hero} stood among the broken shapes of the week's enemies, breathing hard, blood drying on one sleeve. Not all of it was theirs. Then {hero} cleaned the blade, and turned back to the road, because the road does not wait for anyone to feel victorious." to "{hero} cleaning a weapon in a misty field of fallen shadowy shapes."),
        "scene.raid.2" to ("The last of them broke and fled into the fog, and for the first time in seven days, the camp slept without a watch. {companion} kept one anyway, out of habit, and in the morning there were tracks circling the camp that came close and then, thinking better of it, went away." to "Dawn, {companion} sitting watch; claw tracks in the frost circling the camp at a distance."),
        "scene.evolve.2" to ("{companion} did not sleep that night. It lay shivering by the fire, and something moved under its skin, and once it cried out in a voice that was not its own. In the morning it stood taller than before, its eyes a shade darker, and it looked at {hero} as if seeing an equal for the first time." to "{companion} at dawn, larger, steam rising from its body, eyes newly bright."),
        "scene.evolve.3" to ("The change came in the middle of a storm. Lightning struck the ridge, and when {hero} could see again, {companion} was standing in the burnt grass where it had fallen, unhurt and no longer small. It shook the rain off a body that was half shadow now, and growled at the thunder until the thunder went quiet." to "{companion} on a burnt ridge in rain, much larger, part of its body fading into shadow, lightning behind."),
        "scene.evolve.final" to ("When the tale of {title} closed, {companion} walked to the edge of the last cliff and stood there a long time, looking back at all of it. Then it turned, and it was no longer a creature {hero} had found. It was a creature that had chosen to stay. The air around it bent with its weight. The road would remember it." to "{companion} in its final form on a cliff edge at dusk, colossal, majestic, looking back at {hero}."),
    )

    /** The template family of a scene trigger kind (streak tiers per tier). */
    fun family(kind: String, key: String): String = when (kind) {
        SceneTriggers.LEVEL -> "scene.rank."
        SceneTriggers.RAID -> "scene.raid."
        SceneTriggers.STREAK -> if (key.startsWith("streak:gold")) "scene.streak.gold." else "scene.streak.silver."
        else -> "scene.evolve."
    }

    /** The stable template key for one event (same event → same key). */
    fun pick(kind: String, key: String): String {
        // An evolution's form decides its scene (each form more epic, D314): `evolve:<companion>:<form 2|3|4>`.
        if (kind == SceneTriggers.EVOLVE) return when (key.substringAfterLast(':')) { "3" -> "scene.evolve.3"; "4" -> "scene.evolve.final"; else -> "scene.evolve.2" }
        val keys = ALL.keys.filter { it.startsWith(family(kind, key)) }
        return keys[Math.floorMod(key.hashCode(), keys.size)]
    }

    /** P6-01a: the scene's picture description with the placeholders filled (alt text for a reveal; generic, no facts). */
    fun alt(templateKey: String, hero: String, companion: String): String =
        (ALL[templateKey]?.second ?: "").replace("{hero}", hero).replace("{companion}", companion)

    /** The scene text with the placeholders filled ([title] only appears in the final evolution). */
    fun render(templateKey: String, hero: String, companion: String, title: String = ""): String =
        (ALL[templateKey]?.first ?: "").replace("{hero}", hero).replace("{companion}", companion).replace("{title}", title.ifBlank { "the old tale" })
}

# Short scenes and fixed story texts (generic templates)

Local, free, offline templates for P6-01a (D173 short scenes, D243 triggers) and the fixed story texts around them.
Generic only: placeholders, no facts, so they can never spoil a locked chapter. Tone: **dark epic** (D341).
Rules: [STYLE_GUIDE.md](STYLE_GUIDE.md). Each template has a stable `key`; a wording change is a new version of the
same key. Two or three variants per trigger; the build picks one stably from the trigger id (as `BossStages.line`
does), so the same event always shows the same scene.

**Triggers (D243):** level-up (`level:<N>`), streak tier silver or gold (`streak:<tier>:<first game day>`), raid clear
(`raid:<monday>`), companion evolution (P5-09 stable id). **Never** a fitness, prayer or other private habit trigger
(D174). Scenes grant nothing; the words of the reward validator are not used (no "level", "gold", "reward"...).

## 1. Hero grows stronger (level-up)

| key | Text (60 to 150 words) | Panel (one) |
|---|---|---|
| `scene.rank.1` | The fire had burned down to embers when {hero} noticed it: the old ache in the shoulders was gone. The pack weighed what it always had, but the road ahead looked shorter, and the dark at its edges looked a little less sure of itself. Nothing in the world had changed. Something in {hero} had. Far off, a wolf called once and did not call again. | {hero} standing by dying embers, shadow stretched long and taller than the body casting it. |
| `scene.rank.2` | There is a moment, on a long road, when the walking stops being something you do and becomes something you are. {hero} felt it somewhere between one lantern and the next: no flash, no voice from the sky, only a steadiness in the hands and the knowledge that the next fight would end differently from the last. | Close on {hero}'s hands tightening a strap, scars old and new. |
| `scene.rank.3` | The scars did not fade. They never would. But that night {hero} looked at them in the firelight and saw, for the first time, not wounds but a map of everything already survived. The road would ask for more. It always did. This time there would be more to give. | {hero} by firelight, studying a scarred forearm, expression hard and calm. |

## 2. Streak tier: silver (7 days) and the golden flame (30 days)

| key | Text | Panel |
|---|---|---|
| `scene.streak.silver.1` | Seven nights on the road without turning back. {hero} had stopped counting after the third, but the road had not: the frost on the morning grass now parted a little where {hero} walked, as if the cold had learned the name of someone who would not stop. | Frost on grass, a thin clear path where {hero} has walked. |
| `scene.streak.silver.2` | A week, unbroken. The lanterns did not burn brighter for it; lanterns do not care. But {companion} had started sleeping with its back to {hero} and its face to the dark, and that was a kind of trust worth more than light. | {companion} asleep facing outward into the night, {hero} asleep behind it. |
| `scene.streak.gold.1` | Thirty days. Somewhere around the twentieth, {hero} had stopped feeling the road as a weight and started feeling it as a current. Tonight the campfire burned with a flame the colour of old brass, and would not be put out by rain. Travellers who passed it in the dark would talk about it for years. | A campfire with a deep amber-golden flame in heavy rain, untouched by it. |
| `scene.streak.gold.2` | A month of nights, unbroken. The old stories say that whoever keeps faith with the road that long carries a little of the first traveller's light without knowing it. {hero} did not believe the old stories. {hero} did notice that the dark kept its distance now. | {hero} walking at night, a faint warm glow around the feet; darkness held back at arm's length. |

## 3. Raid cleared (weekly)

| key | Text | Panel |
|---|---|---|
| `scene.raid.1` | When it was over, the field was quiet in the way only a battlefield can be. {hero} stood among the broken shapes of the week's enemies, breathing hard, blood drying on one sleeve. Not all of it was theirs. Then {hero} cleaned the blade, and turned back to the road, because the road does not wait for anyone to feel victorious. | {hero} cleaning a weapon in a misty field of fallen shadowy shapes. |
| `scene.raid.2` | The last of them broke and fled into the fog, and for the first time in seven days, the camp slept without a watch. {companion} kept one anyway, out of habit, and in the morning there were tracks circling the camp that came close and then, thinking better of it, went away. | Dawn, {companion} sitting watch; claw tracks in the frost circling the camp at a distance. |

## 4. Companion evolution (forms 2, 3 and final)

Forms per D216/D222 (4 forms: start, 33 %, 66 %, final at true finish). Each form more epic than the last (D314).

| key | Text | Panel |
|---|---|---|
| `scene.evolve.2` | {companion} did not sleep that night. It lay shivering by the fire, and something moved under its skin, and once it cried out in a voice that was not its own. In the morning it stood taller than before, its eyes a shade darker, and it looked at {hero} as if seeing an equal for the first time. | {companion} at dawn, larger, steam rising from its body, eyes newly bright. |
| `scene.evolve.3` | The change came in the middle of a storm. Lightning struck the ridge, and when {hero} could see again, {companion} was standing in the burnt grass where it had fallen, unhurt and no longer small. It shook the rain off a body that was half shadow now, and growled at the thunder until the thunder went quiet. | {companion} on a burnt ridge in rain, much larger, part of its body fading into shadow, lightning behind. |
| `scene.evolve.final` | When the tale of {title} closed, {companion} walked to the edge of the last cliff and stood there a long time, looking back at all of it. Then it turned, and it was no longer a creature {hero} had found. It was a creature that had chosen to stay. The air around it bent with its weight. The road would remember it. | {companion} in its final form on a cliff edge at dusk, colossal, majestic, looking back at {hero}. |

**Bedtime/car (D188):** an evolution that happens then waits for the morning; the scene text never mentions the wait.

## 5. Fixed story texts

| key | Where | Text |
|---|---|---|
| `story.pending` | owed chapter, no ready node (C06) | A new chapter is being written. |
| `story.pending.many` | more than one owed | {n} new chapters are being written. |
| `story.offline` | reading with no network | Every chapter you have read is here, even offline. |
| `story.revised` | marked revision (D170 §3.6) | Revised. The earlier version is kept below. |
| `story.choice.prompt` | an open choice | The road splits. Which way? |
| `story.choice.locked` | choice after a dependent node opened | The road has already been taken. |
| `story.prologue.head` | prologue | Before the road had a name |
| `story.prologue.unknown` | legend with unknown data | The details of this tale are lost. |

## 6. Prologue legends (titles finished before `storyFrom`, B40-T01; grant nothing)

| key | Text (40 to 90 words) |
|---|---|
| `legend.1` | It is told that {hero} once walked through the tale of {title} and came out the other side changed. No one wrote down how. The scars, they say, are still there. |
| `legend.2` | Before this road, there was another. On it, {hero} faced whatever waited in {title}, and walked away. That is all the old songs agree on, and it is enough. |
| `legend.3` | The innkeepers along the old road still mention {title}, quietly, the way people mention storms they survived. They say {hero} was there. They say {hero} saw it to the end. |

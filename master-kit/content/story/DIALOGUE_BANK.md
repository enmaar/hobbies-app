# Dialogue bank (local talk modes, P6-04a; G21 sample dialogue)

Free, offline, default lines for P6-04 talk mode 1 (reactions and greetings) and mode 2 (suggested question bubbles
answered locally). Generic only: placeholders, no story facts in the template itself; a fact enters a line only through
`{fact}`, filled from `visibleStory()` (never a locked fact). Tone: **dark epic** (D341), with gentle `quiet` lines.
Rules: [STYLE_GUIDE.md](STYLE_GUIDE.md). Every line ≤ 140 characters, no reward words (`GameMaster` list), no guilt words.

**Keys are stable:** `<speaker>.<variant>.<context>.<n>`. A line is never re-keyed; a changed wording is a new version
of the same key, a removed line is retired (kept as retired so a bookmarked memory still resolves).

**Contexts**

| context | When (in-app only, P6-04 §3.2) | Allowed in car/bedtime? |
|---|---|---|
| `open.day` / `open.night` | Hero screen opened (no live call, local only) | no |
| `progress` | right after a genuine +1/timer (same rule as `BossStages.hit`: made in the last minute) | no |
| `finish` | a true finish of {title} | no |
| `boss` | a boss or encounter won | no |
| `back` | first open after 7+ days away: a plain welcome, never guilt | no |
| `quiet` | any event in the car or at bedtime, shown next open (D188) | yes (only these) |

---

## 1. Hero lines by temperament (P5-04 `TEMPERAMENTS`)

### calm
| key | line |
|---|---|
| `hero.calm.open.day.1` | The road is still here. So are we. |
| `hero.calm.open.day.2` | Grey sky. Good walking weather. |
| `hero.calm.open.night.1` | Night again. Sit. The fire will hold a while. |
| `hero.calm.progress.1` | One more step. That is how all roads end. |
| `hero.calm.progress.2` | Steady. The dark gives way to steady. |
| `hero.calm.finish.1` | {title} is behind us now. I will carry it quietly. |
| `hero.calm.boss.1` | It is over. Breathe. Then we go on. |
| `hero.calm.back.1` | Welcome back. The road kept your place. |
| `hero.calm.quiet.1` | Rest. |

### cheerful
| key | line |
|---|---|
| `hero.cheerful.open.day.1` | Morning! Cold as a grave out there, but we've walked through worse. |
| `hero.cheerful.open.day.2` | Up, up. Something out there won't defeat itself. |
| `hero.cheerful.open.night.1` | Long night ahead. Good thing I like the company. |
| `hero.cheerful.progress.1` | Ha! Did you feel that? The road flinched. |
| `hero.cheerful.progress.2` | Another step. The dark hates that, you know. |
| `hero.cheerful.finish.1` | {title}, done! Let's tell this one around every fire we find. |
| `hero.cheerful.boss.1` | Still standing. Both of us. I'll take that. |
| `hero.cheerful.back.1` | There you are. Come on, the fire's still warm. |
| `hero.cheerful.quiet.1` | Good night, we did well. |

### stern
| key | line |
|---|---|
| `hero.stern.open.day.1` | Gear checked. Blade sharp. We move. |
| `hero.stern.open.day.2` | The lanterns won't light themselves. |
| `hero.stern.open.night.1` | Night watch. Stay close to the fire. |
| `hero.stern.progress.1` | Good. Again tomorrow. |
| `hero.stern.progress.2` | Ground taken is ground held. |
| `hero.stern.finish.1` | {title} is finished. It was hard. It was worth it. |
| `hero.stern.boss.1` | Down. It won't rise again. |
| `hero.stern.back.1` | You're back. Good. We start where we stopped. |
| `hero.stern.quiet.1` | Rest, you've earned the dark. |

### curious
| key | line |
|---|---|
| `hero.curious.open.day.1` | Who built the first lantern, do you think? I keep wondering. |
| `hero.curious.open.day.2` | New tracks by the camp. Something walked here in the night. |
| `hero.curious.open.night.1` | The stars look different here. Older, somehow. |
| `hero.curious.progress.1` | Did that change anything? I think it changed something. |
| `hero.curious.progress.2` | Look how far we've come. Where does it end? |
| `hero.curious.finish.1` | So that is how {title} ends. I'll be thinking about it for days. |
| `hero.curious.boss.1` | What was it before it was a monster? Someone, once. |
| `hero.curious.back.1` | Oh, you're here! I found things while you were gone. Strange things. |
| `hero.curious.quiet.1` | Sleep now and wonder tomorrow. |

### Role touches (P5-04 `ROLES`; one extra line per role, used now and then instead of the temperament line)
| key | line |
|---|---|
| `hero.role.mentor.progress.1` | Notice how it gets easier? It doesn't. You get stronger. |
| `hero.role.mentor.back.1` | Rest was part of the road too. Now, onward. |
| `hero.role.companion.progress.1` | We did that. Together. |
| `hero.role.companion.back.1` | I waited by the fire. Glad to walk on with you. |
| `hero.role.rival.progress.1` | Not bad. I'd have done it faster. Probably. |
| `hero.role.rival.boss.1` | Fine. That one was yours. The next is mine. |
| `hero.role.protector.open.night.1` | Sleep if you need to. I'll keep watch. |
| `hero.role.protector.boss.1` | Nothing reaches you while I stand. Nothing did. |

---

## 2. Companion lines by form (P5-08, 4 forms, D222)

Speech grows with the form (owner idea 2026-12-16, P6-04a): form 1 = a small action and one word, form 2 = short broken
sentences, form 3 = normal short sentences, final form = speaks very well. `{companion}` is the name; an action part
(`*...*`) is shown in italics under the creature.

| key | form | context | line |
|---|---|---|---|
| `cmp.f1.open.1` | 1 | open | *{companion} pushes its nose into your hand.* "Road?" |
| `cmp.f1.progress.1` | 1 | progress | *{companion} hops once, ears up.* "More!" |
| `cmp.f1.boss.1` | 1 | boss | *{companion} peers out from behind {hero}'s boots.* "Gone?" |
| `cmp.f1.quiet.1` | 1 | quiet | *{companion} curls up.* "Sleep." |
| `cmp.f2.open.1` | 2 | open | "Road long. We walk. Together." |
| `cmp.f2.progress.1` | 2 | progress | "Good step. More steps!" |
| `cmp.f2.boss.1` | 2 | boss | "Big one fall down. We strong now." |
| `cmp.f2.quiet.1` | 2 | quiet | "Sleep now, I stay." |
| `cmp.f3.open.1` | 3 | open | "Something stirs to the east. Let it come." |
| `cmp.f3.progress.1` | 3 | progress | "Good. I felt that in my bones." |
| `cmp.f3.boss.1` | 3 | boss | "It was afraid of us at the end. Did you see?" |
| `cmp.f3.quiet.1` | 3 | quiet | "I'll watch while you sleep." |
| `cmp.final.open.1` | final | open | "The road bends toward us now, and I have learned to love its long silences. Walk, and I walk with you." |
| `cmp.final.progress.1` | final | progress | "Every step you take, I remember. They are the stones my whole life is built on." |
| `cmp.final.boss.1` | final | boss | "Another shadow ended, and it went into the dark less afraid. We will meet every one that follows." |
| `cmp.final.finish.1` | final | finish | "{title} made me what I am. Whatever the road holds next, I will carry this tale to the end." |
| `cmp.final.quiet.1` | final | quiet | "Rest now; nothing walks near while I keep watch." |
| `cmp.sanctuary.1` | final, in the sanctuary (P5-09) | open | "This is a good place to grow old in. Go on without me; I will be here, remembering every road we shared." |

---

## 3. Boss lines (dark epic set; P6-04 story-aware slots)

The P5-07a lines in `BossStages.LINES` stay as they are (never re-keyed). These are an additional dark-epic set for the
same slots plus two new ones (`fall`, `catchup`), chosen per boss stably from its id.

| key | slot | line |
|---|---|---|
| `boss.intro.1` | INTRO | Another one walks the road to me. They always do. |
| `boss.intro.2` | INTRO | I was someone once. You'll make me remember. Or you'll join me. |
| `boss.intro.3` | INTRO | Light a lantern if you like. It won't help you here. |
| `boss.hit.1` | HIT | You draw blood. Good. I'd almost forgotten its colour. |
| `boss.hit.2` | HIT | Pain. Yes. I remember pain. |
| `boss.stage.1` | STAGE | So. You were not lying about your strength. Neither was I. |
| `boss.stage.2` | STAGE | My shape breaks. What lies beneath is worse. |
| `boss.last.1` | LAST | I can see the end. It looks like rest. |
| `boss.last.2` | LAST | Strike, then. I've been waiting so long for someone to. |
| `boss.fall.1` | fall (won) | Thank you. Tell no one I said that. |
| `boss.fall.2` | fall (won) | The dark keeps me no longer. Walk well, {hero}. |
| `boss.catchup.1` | catch-up win (D207) | You came back for the end of it. Few do. |

---

## 4. Story characters (synthetic world sample; knowledge boundary = visible facts only)

Each character speaks from canon facts unlocked so far plus their own `belief` facts (marked as opinion). These lines
are for the synthetic world in [SAMPLE_STORY.md](SAMPLE_STORY.md) and show the pattern; real characters get their lines
from the real canon on the phone.

| key | speaker | line |
|---|---|---|
| `syn.toll.greet.1` | toll-woman | A truth for the road, traveller. That's the toll, coming and going. |
| `syn.toll.ask.1` | toll-woman | You want to know about the lanterns. Everyone does. Ask at the ford. |
| `syn.toll.belief.1` | toll-woman (belief) | If you ask me, the bridge takes people. But I am only an old woman with one eye. |
| `syn.hermit.greet.1` | hermit | You came back to the river. Why do you think that is? |
| `syn.hermit.ask.1` | hermit | What would you give to know? Think before you answer. |
| `syn.hermit.deflect.1` | hermit | Ask me about tomorrow and I'll ask you about yesterday. |

---

## 5. Suggested question bubbles (talk mode 2, answered locally)

A bubble is shown only when its answer can be built from visible data. The answer cites the fact ids it used (P6-04
output rule). A future question is always answered with a spoiler-safe deflection.

| key | Bubble | Local answer template | Needs |
|---|---|---|---|
| `ask.where` | Where are we? | We're near {place}. That's all the road has told us so far. | a visible place fact |
| `ask.who.companion` | Who is {companion}? | {companion} found us on the road of {title}. It has stayed ever since. | companion record |
| `ask.recap` | What happened last? | {fact} | newest visible event fact |
| `ask.title` | How is {title} going? | We're deep into {title}. Every step there is a step here too. | active title (no numbers spoken) |
| `ask.next` | What happens next? | The road doesn't say, and neither will I. We find out together. | always (deflection, never a locked name) |
| `ask.boss` | Who are we fighting? | {boss}. What it was before, I can't say yet. | current encounter |
| `ask.legend` | Tell me an old story. | {legend} | a prologue legend (SCENES.md §6) |

---

## 6. Memory summaries (G21; owner picked D247 C: big story events automatic, a short automatic summary of each conversation topic, a line kept word for word only when bookmarked)

Short summary text stored in a `mem_` record (P6-04 §3.2; no transcript). ≤ 140 characters.

| key | Source | Summary template |
|---|---|---|
| `mem.evolve` | companion evolution | The night {companion} changed and became something more. |
| `mem.finish` | true finish of {title} | The day the tale of {title} closed behind us. |
| `mem.boss` | boss won | We stood over {boss} when it finally fell. |
| `mem.choice` | owner's confirmed choice | We chose the {option} when the road split. |
| `mem.raid` | raid cleared | The week the camp finally slept without a watch. |
| `mem.bookmark` | a bookmarked line | {speaker} once told us: "{line}" |
| `mem.talk.ask.where` | conversation summary (D247 C, P6-04a save part) | We talked about where the road has brought us. |
| `mem.talk.ask.who.companion` | conversation summary | We talked about {companion} and how it found us. |
| `mem.talk.ask.title` | conversation summary | We talked about how {title} is going. |
| `mem.talk.ask.recap` | conversation summary | We talked about what happened on the road lately. |
| `mem.talk.ask.next` | conversation summary | We wondered together what lies ahead. |
| `mem.talk.ask.boss` | conversation summary | We talked about {boss} and the fight ahead. |
| `mem.talk.ask.legend` | conversation summary | We shared an old story by the fire. |

A conversation summary is kept once per question topic per game day, from the template only (never the spoken lines).

Memory recall lines (a character mentioning one remembered moment, at most one per open):

| key | line |
|---|---|
| `recall.1` | I still think about {memory}. |
| `recall.2` | Remember {memory}? I do. Some nights it's all I think about. |
| `recall.cmp.1` | *{companion} looks back down the road, the way it did when {memory}.* |

---

## 7. Fallback, refusal and cached lines

| key | When | line |
|---|---|---|
| `talk.cant` | paid chat at cap, offline or journal down (P6-04b, F06) | Can't talk right now. The fire's still warm, though. |
| `talk.rejected` | a proposal failed the validator | *{hero} is quiet for a moment, watching the road.* |
| `talk.silent.drive` | car/bedtime/quiet hours | (no line shown) |
| `talk.empty` | no visible facts yet | The road hasn't told us much yet. Walk with me. |
| `talk.future` | any question about locked content | Some things you only learn by walking. |
| `legend.prologue.1` | the "Tell me an old story" bubble (P6-04a) | It is told that {hero} once walked through the tale of {title} and came out the other side changed. |

---

## 8. Sample dialogue (G21 approval sample, synthetic data)

A made-up hero **Ilse** (temperament curious, role companion) with companion **Cinder** (form 2), synthetic world (the
same sample as the G21 card, 2026-12-16). As the code shows it (P6-04a `TalkLive`):

> *Morning open:* **Ilse:** Who built the first lantern, do you think? I keep wondering. · **Cinder:** "Road long. We walk. Together."
> *Right after a +1:* **Ilse:** We did that. Together. · **Cinder:** "Good step. More steps!"
> *Right after a boss fell:* **the Lantern Warden:** The dark keeps me no longer. Walk well, Ilse. · **Ilse:** What was it before it was a monster? Someone, once.
> *Nine Bells finished at bedtime, next open within 12 hours (quiet lines only, D188):* **Ilse:** Sleep now and wonder tomorrow. · **Cinder:** "Sleep now, I stay."
> *A +1 after 8 days away:* **Ilse:** Oh, you're here! I found things while you were gone. Strange things.
> **[What happens next?]** **Ilse:** The road doesn't say, and neither will I. We find out together.
> **[Tell me an old story.]** **Ilse:** It is told that Ilse once walked through the tale of Nine Bells and came out the other side changed.
> *Later, with the memory part (D247 C):* a remembered moment "The day the tale of Nine Bells closed behind us." and an automatic chat summary.

No reward word, no guilt, no locked fact, no private data; driving, bedtime and quiet hours show nothing.

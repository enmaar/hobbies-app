# Story style guide (P6-01 / P6-04 prep)

Generic voice and content rules for every story text in Hobbies: chapters, short scenes, panel scripts and character
lines. Synthetic and generic only (see [README.md](README.md)). Tone: **dark epic** (owner card 2026-12-15 23:43 UTC, D341).

## 1. The story in one paragraph

The hero walks one long road (the main story). Every title the owner starts opens a side adventure on that road: a
place, a creature, a stranger, a boss. What happens in a side adventure leaves a mark on the main road (a fact, a
friend, a scar, a key), and the main road gives each side adventure its reason to matter. The owner's real progress
moves the story; the story never asks for progress, never counts it out loud and never rewards it.

## 2. Tone

### 2.1 Cozy epic (not chosen)
- Warm, hopeful high fantasy. Danger is real and sometimes costly, but kindness and patience win more often than
  strength.
- Quiet humour from character, never from jokes at the owner's expense.
- Night, lanterns, hearths, rain on roofs, long roads, old stone: the app's dark, cozy look in words.
- Big moments are allowed to be big: a boss's fall, an evolution, a choice that changes the road.

### 2.2 Dark epic (CHOSEN, D341)
- Heavy weather: loss, sacrifice, hard bargains, characters who do not come back, victories that cost something.
- The world is old, cold and indifferent; warmth is rare and earned, which is why it matters (a lit lantern, a shared
  fire, a companion that stays).
- Villains have reasons. Bosses are tragic as often as they are cruel.
- Still no gore for its own sake, still non-sexual, still no despair or hopelessness aimed at the reader: the darkness
  is in the world, never in how the app treats the owner. Lines to the owner stay respectful and without guilt.
- Bedtime and car moments use only the quiet lines (§6), which stay gentle in every tone.

### 2.3 Light adventure (not chosen)
- Bright, playful, Saturday-morning. Low stakes, running jokes between the hero and companions.
- Bosses are rivals more than threats; defeats are funny, not tragic.

## 3. Voice

- **Novel text:** close third person on the hero, past tense. Short paragraphs (1 to 4 sentences). Concrete senses
  first (sound, light, smell), feelings shown through action.
- **Panel captions:** present tense, one short sentence, no more than 90 characters.
- **Dialogue:** each character has one verbal habit (the hermit answers questions with questions; the companion grows into speech:
  an action and one word in form 1, short broken sentences in form 2, normal short sentences in form 3, and very good
  speech in its final form; owner idea 2026-12-16).
- **Hero temperament** (P5-04 `TEMPERAMENTS`) colours the hero's lines: calm = few words, steady; cheerful = warm,
  quick; stern = clipped, dutiful; curious = questions, wonder. **Role** (`ROLES`) sets how the hero speaks to the
  owner: mentor = advice, companion = "we", friendly rival = playful challenge, protector = reassurance.
- English (`lang = en`); write so lines translate cleanly (no puns that carry the meaning, no idioms that hold a fact).

## 4. Lengths (per node kind, P5-01 `snd_` kinds)

| Kind | Length | Shape |
|---|---|---|
| Chapter (`CHAPTER`, side adventure, true finish) | 450 to 900 words | opening image, one turn, one closing image that points down the road |
| Panel sequence (`PANELS`, main arc beat) | 4 to 8 panels + a 150 to 300 word prose version of the same scene | same facts in both (G14: novel and manga from one canon) |
| Short scene (`SCENE`, big achievement, D173) | 60 to 150 words, 1 to 3 panels | no new canon facts, only a moment |
| Prologue legend | 40 to 90 words | past tense, "it is told that..." |
| Character line | 140 characters max | one sentence, two at most |

## 5. Content rules (validator and reviewer checklist)

1. **Original only.** No names, places, lines, plots or look of any existing book, film, game, manga or anime; no
   "in the style of" an author. A side adventure may echo the *genre* of its title (a mystery feels like a mystery), never
   its content.
2. **Frontier.** Nothing about the real work past the owner's logged progress; no outside knowledge of the real work at
   all beyond its genre and the progress fraction (D223: title and genre only).
3. **Spoiler wall.** A text may use only facts visible at its own unlock; a line may cite only visible facts (P6-04).
4. **No grants.** Story text never promises, names or hints at rewards, items, currencies or ranks to come.
5. **No guilt, no nagging.** No "you haven't...", no sadness about absence, no countdowns. A long gap is met with a
   plain welcome.
6. **No private life.** No habits, health, faith, fitness, places, times, people or notes of the owner, ever.
7. **Mature, non-sexual.** Violence is allowed at the level of a fantasy battle; no sexual content; no cruelty to
   animals or children shown on page.
8. **Fix forward.** If an unlocked chapter got something wrong, a later chapter explains it (D172); never rewrite the
   past silently.

## 6. Calm moments

- `quiet` lines: at most one short sentence, no exclamation marks, no sound cues. Used after events in the car or at
  bedtime (shown the next time the screen is opened, D188), never in quiet hours.
- Evolutions and boss falls that happen at bedtime wait for the morning (D188); the scene text does not mention the
  delay.

## 7. Placeholders

| Placeholder | Filled from | Never |
|---|---|---|
| `{hero}` | hero name from the identity record (P5-04) | personality or relationship text (D194) |
| `{companion}` | companion name of the title (P5-08) | |
| `{title}` | short title (`Rpg.shortTitle`) | provider metadata, episode or chapter names |
| `{boss}` | boss name of the current encounter (P5-06) | a future stage's name (B30-T03) |
| `{place}` | a visible place fact | a locked fact |

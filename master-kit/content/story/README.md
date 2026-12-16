# Story and dialogue content (prep for P6-01 and P6-04)

**Status:** CONTENT DRAFT, not wired into the app. Written 2026-12-15 by the thread "Write the story chapters and
dialogue" (coordinator prep, owner "oks tart them" 2026-12-15 23:41 UTC). No code, no save, sync, ID or app behaviour
change. Docs only.

## What is here

| File | What it is | Who uses it later |
|---|---|---|
| [STYLE_GUIDE.md](STYLE_GUIDE.md) | Voice, tone, length and content rules for every chapter, scene, panel script and line | P6-01a validator and mock writer, P6-01b/P6-04b paid text route, reviewers (G14 sample) |
| [SAMPLE_STORY.md](SAMPLE_STORY.md) | A full literary sample on the **synthetic** world from P5-01 (`SyntheticWorld.kt`): main arc with its choice, three side adventures, prologue, panel scripts | P6-01a golden fixtures and the G14 literary sample ("same scene as novel and panels"), P6-02 manga prototype |
| [SCENES.md](SCENES.md) | Short scenes for big achievements (D173/D243: level-up, silver and gold streak tier, raid clear, companion evolution), prologue legends, "chapter on its way" and offline texts | P6-01a local templates (free, offline fallback) |
| [DIALOGUE_BANK.md](DIALOGUE_BANK.md) | Local lines for the hero (4 temperaments x 4 roles), companions (by form), bosses (by slot and family), story characters, suggested question bubbles, memory summaries, refusal and cached lines | P6-04a talk modes 1 and 2 (free, offline, default) and the G21 sample dialogue |

## Rules this content follows (and why only these files are public)

- **Public repository (rule 0, rule 16, D170):** the public repo holds only the schema and **synthetic** or **generic**
  content. The real canon (the owner's own story, side adventures tied to real titles, the real world bible) is written
  later on the phone or arrives through a private route, and lives only in `story.db` and the owner's own backups.
  Nothing here names a real title, the owner's library, habits, places, times or the owner's hero.
- **Generic templates are safe to ship:** the scenes and dialogue lines carry placeholders (`{hero}`, `{companion}`,
  `{title}`, `{boss}`) and no story facts, so they can never spoil a locked chapter (spoiler wall, D170 §3.4).
- **No private habits (D174, D243, G09, C04):** no prayer, fitness, gym, place, routine or time appears in any line or
  trigger. Big-achievement scenes cover only level-up, streak tiers, raid clear and companion evolution.
- **No reward talk, no guilt (P5-02c `GameMaster.validate`, P6-04 §3.2):** no line uses the reward words of
  `GameMaster` (xp, gold, loot, sticker, shard, level, reward, claim, bonus, unlock, pay, coin) or guilt words (lonely,
  miss you, abandoned, disappointed, you forgot, where were you). Checked by script before commit (see the PR).
  Wording that would need those words is rephrased ("grew stronger", "a new rank", "the golden flame").
- **Line length:** every dialogue line is at most 140 characters (`GameMaster.MAX_LINE`).
- **Original fantasy only:** no imitation of an existing work, author or character; mature but non-sexual; no
  narration audio (A34, S40).
- **Calm moments:** lines marked `quiet` are the only ones allowed after an event that happened in the car or at
  bedtime, and nothing plays in quiet hours (D188, D212 pattern).

## Tone

**Dark epic** (owner card 2026-12-15 23:43 UTC, D341): heavier fantasy with loss, sacrifice and hard choices, still
non-sexual and never hostile or guilt-making toward the owner; quiet lines for the car and bedtime stay gentle. The two
tones not chosen stay described in STYLE_GUIDE.md §2 for reference only.

## How a build turns this into code

- P6-01a: the mock writer reads SAMPLE_STORY.md node by node into the synthetic fixture (text + `panels`), so the
  golden canon fixture stops being one-line placeholders; SCENES.md templates become the local scene writer.
- P6-04a: DIALOGUE_BANK.md tables become a resource keyed by the `key` column (stable keys: a line is never re-keyed,
  only retired); `GameMaster.validate` plus the guilt list runs on every line in a unit test.
- Every line has a stable key so a later revision of wording is a new version of the same key, not a new id.

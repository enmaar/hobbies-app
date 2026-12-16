# P6-04a report, save-free part: characters talk on the Hero screen (local, behind a switch)

**Batch:** the save-free part of P6-04a (design `reports/P6-01_P6-04_design.md` §3.2), built 2026-12-16 on owner request
("as much Phase 6 coding as possible before Friday", 2026-12-16 09:16 UTC, passed on by the coordinator). The G21
sample-dialogue card was posted to the owner before any code; until it is approved the talk is reachable only in
Hobbies Test (D401), so G21 still gates every real-app exposure. **Risk:** LOW-RISK (D144): no save format, backup, sync, ID kind,
reward, Room or story.db change; one new phone-only setting (not in `PortableSettings`, so not in backups). The memory
part (`mem_` records, D247 automatic summaries, tombstones, the backup format bump) stays for the save-chain turn of
P6-04a (RISKY, ChatGPT). **Gates:** G21 sample dialogue APPROVED by the owner 2026-12-16 10:36 UTC (D402); G21 stays OPEN for the memory half (D247 not built yet).
**D-numbers:** D400 (owner idea: companions grow into speech), D401 (switch offered in Hobbies Test only until G21 and the
memory part). D246/D247 are honoured: nothing is sent anywhere (no paid route exists), nothing is remembered yet.

## What was built
- `story/TalkLive.kt` (pure, unit-tested): the real character context and scene.
  - `scene`: SILENT while driving, at bedtime or in quiet hours; right after a log (1 minute, the `BossStages.hit` rule)
    a finish, boss (a win in that minute: the boss gets its last words), welcome back (a +1 after 7+ days, never guilt) or
    progress reaction; a car or bedtime event within 12 hours with nothing since: a quiet line only (D188); otherwise a
    day or night greeting. Decided from the logs alone: nothing is stored.
  - `context`: hero name, the creator's temperament and role words (D194: they choose local lines and never leave the
    phone; unknown words fall back to calm/companion), the title's companion only while it walks with the hero (not
    fallen, companions on), the boss only while its fight is open and spoiler-safe, the title name and prologue legends
    (title names, at most 3). Names with braces or reward/guilt words are left out. Growth (D245) derived from boss wins,
    evolutions and falls. No prayer, fitness, place, log time, note or rating field exists (field-name test).
  - `lines`, `bubbles`, `answer`: hero, companion and fallen boss lines and the question bubbles (mode 2), every line
    through `Talk.show`/`Talk.check` (refused → the cached quiet line); bubbles only in a normal moment.
- `Talk.check` also refuses an unfilled placeholder; bubble "Who is {companion}?" only when a companion walks along.
- `Story.lockedPhrases(c)`: the locked names/phrases for the check only (inside the story package; never shown or sent).
- `TalkBank`: D400 companion speech ladder (same keys, new wording) and `legend.prologue.1`.
- `ui/screens/TalkUi.kt`: `TalkLine` under the next reward bar on Hero (inside the existing `hero-next` item, so list
  positions stay); `CharacterTalkCard` in Settings (Hobbies Test only, D401). Display only; no transcript kept.
- Hook `test_p604a` (`P604aHooks`, one line in `TestHooks.solo`) and smoke section `scripts/smoke-sections/0710-P6-04a.sh`.
- Docs: `content/story/DIALOGUE_BANK.md` §2 and §7, `STYLE_GUIDE.md` voice line, DECISIONS D400/D401.

## Evidence
- Executed locally: full unit suite **2,022 tests, 0 failures** (also after the review fixes) (incl. `TalkLiveTest` 5 new, `TalkTest`); `assembleDebug` OK;
  `check-test-hooks.sh` clean; `smoke-select.sh --self-test` 0 failures; `.claude/hooks/test_hooks.py` 97/97.
- CI build + targeted emulator run `[smoke-only:P6-04a,P6-04p]` on the head commit: see the PR (evidence of record).

## Acceptance (design §5, the parts in this slice)
- AC7: future/locked questions deflect (existing `Talk.ask` + tests); malformed, oversized, placeholder or locked lines →
  cached line; reward and guilt words blocked; no field can write hero, save, choices or unlocks (field-name test).
- AC9 (local part): the context holds only the listed fields; no private field exists. The paid request body is P6-04b.
- AC10 (local part): no live call, no auto chat on open (lines are local templates); nothing paid.
- AC8 (memories) and AC11's `memories` emulator section: save-chain turn.

## Review (D110/D199, LOW-RISK one round)
Round 1: reviewer A **9.1** (accept with minor follow-up), reviewer B **8.6** (two bounded fixes). Fixed and verified by
unit tests (rule 29: LOW-RISK, fixes verified, no second round):
- B-F1 / A-L5: the smoke +1 lands on the save's car title (calm moment): the section now checks quiet lines only and no
  bubbles there, and a `get:normal` probe checks the bubbles and the "What happens next?" deflection.
- B-F2: the cached fallback line passes the check too (a hero name holding a locked phrase shows nothing); new test.
- A-L1 / B-F3: one `TalkLive.victories` for screen and hook.
- A-L2: a minute tick ends a reaction after its minute and silences an open screen when quiet hours start; titles are a key.
- A-L4: the bank's §8 sample now matches the code (bedtime finish → quiet lines at the next open).
- B-F4: quiet and boss lines shortened to the style guide; B-F7: the leak test also asserts lines are shown.
- A-M1: owner GO and the G21 order recorded (header, EXECUTION_ORDER, D401).
Fix check (reviewer B, fresh context, on 3b23ee4f): **9.2**, accept; N1 (the fallback test could not fail) fixed with a
test that forces the fallback; N2 (older two-sentence quiet lines) deferred. Final scores **9.1 / 9.2**.
Deferred (DEFERRED.md "P6-04a save-free"): A-L3 / B-F5 bedtime silence follows the app-wide quiet hours, not the bedtime
setting; B-F6 the line can change when the item scrolls back into view.

## D319 checklist
R1 n/a (nothing saved or synced but one phone-only switch) · R2 n/a (no write besides the switch) · R3 safe (talk grants
nothing) · R4 safe (only the bank and the wall's view are read; every line checked) · R5 safe (no new id kind) · R6 safe
(no private field in the context; synthetic names in tests and docs only).

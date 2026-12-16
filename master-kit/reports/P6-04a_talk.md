# P6-04a report, save-free part: characters talk on the Hero screen (local, behind a switch)

**Batch:** the save-free part of P6-04a (design `reports/P6-01_P6-04_design.md` §3.2), built 2026-12-16 on owner request
("as much Phase 6 coding as possible before Friday"). **Risk:** LOW-RISK (D144): no save format, backup, sync, ID kind,
reward, Room or story.db change; one new phone-only setting (not in `PortableSettings`, so not in backups). The memory
part (`mem_` records, D247 automatic summaries, tombstones, the backup format bump) stays for the save-chain turn of
P6-04a (RISKY, ChatGPT). **Gates:** G21 stays OPEN (sample dialogue card posted 2026-12-16; D247 memories not built yet).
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
- Hook `test_p604a` (`P604aHooks`, own small path) and smoke section `P6-04a`.
- Docs: `content/story/DIALOGUE_BANK.md` §2 and §7, `STYLE_GUIDE.md` voice line, DECISIONS D400/D401.

## Evidence
- Executed locally: full unit suite **2,022 tests, 0 failures** (incl. `TalkLiveTest` 5 new, `TalkTest`); `assembleDebug` OK;
  `check-test-hooks.sh` clean; `smoke-select.sh --self-test` 0 failures; `.claude/hooks/test_hooks.py` 97/97.
- CI build + targeted emulator run `[smoke-only:P6-04a,P6-04p]` on the head commit: see the PR (evidence of record).

## Acceptance (design §5, the parts in this slice)
- AC7: future/locked questions deflect (existing `Talk.ask` + tests); malformed, oversized, placeholder or locked lines →
  cached line; reward and guilt words blocked; no field can write hero, save, choices or unlocks (field-name test).
- AC9 (local part): the context holds only the listed fields; no private field exists. The paid request body is P6-04b.
- AC10 (local part): no live call, no auto chat on open (lines are local templates); nothing paid.
- AC8 (memories) and AC11's `memories` emulator section: save-chain turn.

## D319 checklist
R1 n/a (nothing saved or synced but one phone-only switch) · R2 n/a (no write besides the switch) · R3 safe (talk grants
nothing) · R4 safe (only the bank and the wall's view are read; every line checked) · R5 safe (no new id kind) · R6 safe
(no private field in the context; synthetic names in tests and docs only).

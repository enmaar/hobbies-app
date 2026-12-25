# Story pages along the way (D1050-D1053)

**Owner GO:** 2026-12-25 12:42 UTC, "ok good" to pages every 10 % with 25/50/75 % for short titles and a full chapter at the finish (thread "Plan my hero's manga story").
**Risk:** LOW-RISK (no Room schema, backup format, story version, sync, rewards or money change). It adds a new story trigger id (`sent:page:...`), so rule 19 asks for one external ChatGPT review on top of the two internal reviewers.
**Where it runs:** Hobbies Test only (the stored story engine is test-only, `Story.engineAllowed`); free mock writer; text only.

## What it does
- A title run earns an **opening page** at its first session after the engine's clock (`scenesFrom`).
- Then one page per step: **every 10 %** for a long title (9 pages), **25 / 50 / 75 %** for a short one (3 pages), or **every 3rd session** (at most 9) when the length is unknown.
- The **finish chapter** comes as before (`finish` trigger); the reader lists a title's pages first, then its chapters, numbered apart ("Page 1", "Chapter 1").
- Jumping ahead opens every skipped step in order; pages only move forward (Undo or a correction keeps them); history before the clock earns nothing; a later run counts only its own sessions.

## Where
- `story/StoryPages.kt` (new, pure): grid, `isShort`, `fractionAt`, `pageCount`, `triggers`, `validStep`.
- `story/StoryInputs.kt`: page triggers from the story's stored frontier to the position logged now; each title's sessions (time and kind only).
- `story/StoryEngine.kt` (`Inputs.pages`), `story/StoryPlanner.kt` (a page line per title, 3 ahead, capped; chapters counted in their own line).
- `story/StoryRules.kt`: page ids checked part by part (`ent-id`, `ent-page`); `rpg/HeroIdRefs.kt`: `page` is a story kind whose first part is a title.
- `story/Reader.kt`: pages first, `Chapter.page`, label "Page N".
- Hobbies Test: `test_p601a` reports `S_PAGES` / `S_PAGES_READ`; smoke section `PAGES` (`scripts/smoke-sections/0712-PAGES.sh`); P6-01a2 settle loop 24 passes.

## Not in this step
- Pictures: one painted image per page (D518 batch, own money card). Real-app switch-on of the story and the paid writer (D698, owner step). Ten new chapter pages at the finish need the writer's longer chapter form (paid writer step); the free mock writes one chapter text.

## Evidence
- Unit tests: `StoryPagesTest` (8 cases: long and short grids, unknown length by sessions, clock and runs, anime seasons, id checks, an engine pass that plans, writes and unlocks pages in order and keeps them after a lower position, short-title cap); story and `HeroIdRefsTest` suites green. Full local suite `testDebugUnitTest`: 3,091 tests, 0 failures, 0 errors (2026-12-25).
- Emulator: targeted run `[smoke][smoke-only:P6-01a,P6-01a2,PAGES]` on the head commit: see the PR.

## Recurring-findings checklist (R1-R6)
- R1 older data wins: the stored frontier only rises; a restored older story recomputes pages from its own frontier, never granting from the newer one.
- R2 crash mid-save: page entitlements, nodes and texts land in the one story write of the pass (as every engine pass); a lost pass recomputes the same crossing next time, because the frontier was not stored either.
- R3 paid twice: no money; one page per stable id.
- R4 loose import: dormant imported titles earn nothing (their sessions are left out with the title).
- R5 ID stability: new derived id kind only; existing ids unchanged; checked part by part.
- R6 privacy: only times and kinds of sessions are read; no title, note or place enters the story; synthetic titles in tests.

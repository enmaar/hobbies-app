# Story pages along the way (D1050-D1054)

**Owner GO:** 2026-12-25 12:42 UTC, "ok good" to pages every 10 % with 25/50/75 % for short titles and a full chapter at the finish (thread "Plan my hero's manga story").
**Risk:** LOW-RISK (no Room schema, backup format, story version, sync, rewards or money change). It adds a new story trigger id (`sent:page:...`), so rule 19 asks for one external ChatGPT review on top of the two internal reviewers.
**Where it runs:** Hobbies Test only (the stored story engine is test-only, `Story.engineAllowed`); free mock writer; text only.

## What it does
- A title run earns an **opening page** at its first session after the engine's clock (`scenesFrom`).
- Then one page per step: **every 10 %** for a long title (9 pages), **25 / 50 / 75 %** for a short one (3 pages), or **every 3rd session** (at most 9) when the length is unknown.
- The **finish chapter** comes as before (`finish` trigger); the reader lists a title's pages first, then its chapters, numbered apart ("Page 1", "Chapter 1").
- Jumping ahead opens every skipped step in order; a replay gets its own full set of pages; an imported title earns pages only from where the story first sees it; a game logged by hours keeps its session pages at the finish (D1054); pages only move forward (Undo or a correction keeps them); history before the clock earns nothing; a later run counts only its own sessions.

## Where
- `story/StoryPages.kt` (new, pure): grid, `isShort`, `fractionAt`, `pageCount`, `triggers`, `validStep`.
- `story/StoryInputs.kt`: page triggers from the story's stored frontier to the position logged now; each title's sessions (time and kind only).
- `story/StoryEngine.kt` (`Inputs.pages`), `story/StoryPlanner.kt` (a page line per title, 3 ahead, capped; chapters counted in their own line).
- `story/StoryRules.kt`: page ids checked part by part (`ent-id`, `ent-page`); `rpg/HeroIdRefs.kt`: `page` is a story kind whose first part is a title.
- `story/Reader.kt`: pages first, `Chapter.page`, label "Page N".
- Hobbies Test: `test_p601a` reports `S_PAGES` / `S_PAGES_READ`; smoke section `PAGES` (`scripts/smoke-sections/0712-PAGES.sh`); settle loops of P6-01a, P6-01a2, P6-01bs and P6-01b 24 passes.

## ChatGPT review (D1056)
- ChatGPT 8.2 (owner 2026-12-25 14:27 UTC): F01 pages missed when several sessions came before the first pass or on an imported replay; F02 earned pages unwritten with 6 active titles or a title that is gone; F03 a game finished after fewer than 3 hour sessions got 9 percentage pages, and a finish alone opened a page; F04 imported and future-dated sessions; F05 page id numbers outside the shared safe range; N01 the device check read the global count. All fixed in D1056 with regression tests (StoryPagesTest, `F01`-`F05` cases) and a title-specific device check. Internal check of the fixes: reviewers A 8.8 / B 8.6 found one slip (the 'already paging by sessions' check also matched the opening page `start`, which would have lost percentage pages of a title timed first); fixed with the tested helper `StoryPages.sessionPaged`, plus `perTitle`, a run-range id test, comments and a TalkBack live note, then verified. By D310 no second ChatGPT round.

## Seeing it on the test phone (D1055)
- Settings > Story > "Start the story from now" (Hobbies Test only), then log a session on a title; its opening page appears on that title's shelf ("Page 1"). "Write now" runs the engine at once. Free writer, nothing paid. A separate UI-only commit after the ChatGPT pack (the pack's diffs stay valid).

## Not in this step
- Pictures: one painted image per page (D518 batch, own money card). Real-app switch-on of the story and the paid writer (D698, owner step). Ten new chapter pages at the finish need the writer's longer chapter form (paid writer step); the free mock writes one chapter text.

## Review round (D110, one round, LOW-RISK; IDs so ChatGPT too)
- Reviewer A 8.7, reviewer B 8.3 on 42048ed: no critical item; fixes in D1054: page cap by what was earned (replays, length known later, grid changes), planning slot for titles with unwritten pages, imported titles and finished hour-logged games start no grid from 0, short-by-estimate titles 3 session pages, e-book without percent by sessions, `Locale.ROOT` ids, run boundary `>=`, wording "pages or chapters", HeroIdRefs page row, settle loops 24 in P6-01a/P6-01bs/P6-01b (added to the targeted run). Round 2: reviewers 9.3 / 9.1 (accept). The first emulator run (42048ed) failed `PAGES: every earned page is written and readable`: the free mock writer's plain beat said "Synthetic", a locked fact name in the synthetic test world, so pages were refused as "locked"; fixed in the mock writer with a regression test. Deferred: timer-only grid, money-safe planning for finished titles, stronger device check (DEFERRED.md, D1054 rows).

## Evidence
- Unit tests: `StoryPagesTest` (15 cases after the review round, adding imported titles, hour-logged games, short games by estimate, the page cap, a full replay through the engine and the planning slot; first 8: long and short grids, unknown length by sessions, clock and runs, anime seasons, id checks, an engine pass that plans, writes and unlocks pages in order and keeps them after a lower position, short-title cap); story and `HeroIdRefsTest` suites green. Full local suite `testDebugUnitTest`: 3,091 tests on 42048ed, 3,098 after the review round, 0 failures, 0 errors (2026-12-25).
- Emulator: targeted run `[smoke][smoke-only:P6-01a,P6-01a2,PAGES,P6-01bs,P6-01b]` on the head commit: see the PR.

## Recurring-findings checklist (R1-R8)
- R1 older data wins: the stored frontier only rises; a restored older story recomputes pages from its own frontier, never granting from the newer one.
- R2 crash mid-save: page entitlements, nodes and texts land in the one story write of the pass (as every engine pass); a lost pass recomputes the same crossing next time, because the frontier was not stored either.
- R3 paid twice: no money; one page per stable id.
- R4 loose import: dormant imported titles earn nothing (their sessions are left out with the title).
- R5 ID stability: new derived id kind only; existing ids unchanged; checked part by part.
- R6 privacy: only times and kinds of sessions are read; no title, note or place enters the story; synthetic titles in tests.
- R7 stale calculation: inputs are gathered outside the story lock, but page triggers are computed inside it against the freshly read frontier; either order of two passes grants the same ids once.
- R8 cross-platform parity: not applicable (story canon is phone-only and test-only; web and the connector don't read it).

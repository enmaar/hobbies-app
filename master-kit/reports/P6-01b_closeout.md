# P6-01b ChatGPT closeout (2026-12-18)

**ChatGPT:** 8.6, focused closeout F01–F03; F04/F05 registered as MUSTs before paid activation. Paid routes stay off (`approved: false`); €0.
**Risk:** LOW-RISK, money code (owner-merged). No architecture change.

| # | Finding | Fix | Regression test |
|---|---|---|---|
| F01 | A crash after the story saved a REFUSED ticket but before the queue noted the delivery replays the answer and makes a second refusal. | `PaidStoryWriter.receive`: a beat with any REFUSED ticket takes nothing more (handled, no change), so the replay is a no-op and the queue can drop it. | `PaidStoryWriterTest` "F01 - a refused answer offered again after a crash before the queue's acknowledgement…" (sink stores, then no acknowledgement; new queue object on the same file; exactly one refusal, no new send, job READY). |
| F02 | Queue loss, trimming or STALE recovery can reopen a refused beat. | One rule, `PaidStoryWriter.refused(s, node)`, read from the story (not the queue) in every step: `prepare` skips the beat (no plan, no redeliver), `Queued.canAsk` false (no ticket), `Queued.inFlight` false (an OPEN ticket next to a refusal is closed), `sendable` never allows a new send (a delivered answer may still be read for free; it lands as a no-op). | `PaidStoryWriterTest` "F02 - a refused beat is never reopened…" (queue lost, delivered job held, recorded OPEN ticket). |
| F03 | The server accepted whitespace-only picture, dialogue and fact text and invisible format characters. | `finance/recipes.mjs` `storyShownOk`: every shown text (prose, picture, non-empty caption, line, new fact) must not be blank and holds no control (prose keeps line breaks) and no `\p{Cf}` character, like `DraftCheck.problems`/`contentProblems`. An empty caption stays allowed. | `finance/tests/p6-01b.test.mjs` "closeout F03…" (14 refused vectors, empty caption fine, fixture mocks pass), Node + Deno. |
| F04 | Re-check ticket eligibility right before dispatch, with branch cancellation. | MUST in DEFERRED "P6-01b" (before the pilot). | — |
| F05 | Verify privacy provenance of the sent fact wording. | MUST in DEFERRED "P6-01b" (before the pilot). | — |

**Failing first:** on the old code the two new Kotlin tests fail (`PaidStoryWriterTest` 12 run, 2 failed) and the F03 finance test fails (6 passed, 1 failed). With the fixes: `PaidStoryWriterTest` 12/0, all story + generation unit tests green, finance `p6-01b` 7/0 (Node + Deno), `p5-picb2` 32/0, `p5-picb` 22/0, `closeout` 44/0.

**D699 (owner card 16:46 UTC):** pilot up to €2, 15 beats, approved; it starts only after this closeout is merged and F04/F05 + the DEFERRED pilot MUSTs are done.

**ChatGPT verification 9.3 (2026-12-18 17:26 UTC):** one F03 gap, C1 controls (U+0080–U+009F) in shown text. Fixed in `storyShownOk` (`[\p{Cf}\u0080-\u009f]`), with tests for U+0085 and U+009F in prose, picture, caption, line and new fact; empty captions and prose line breaks still pass. Failing first: `p6-01b` 6/1 on the old check; now 7/0 (Node + Deno), `p5-picb2` 32/0.

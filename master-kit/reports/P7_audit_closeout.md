# Phase 7 audit closeout (D782–D784)

**Audit:** ChatGPT Phase 7 phase-end audit, **8.5/10, ACCEPTED WITH CONDITIONS** (owner, 2026-12-19 16:36 UTC), pack
`P7_audit_summary.md` / `P7_audit_prompt.md` on `integration` `0707fc08`. One focused closeout, as the owner asked:
F01 and F02 fixed with executed evidence, F03–F05 and R8 recorded as documents only. Authorizes no deployment, switch-on,
spending, Phase 8 work or Bug Check, and is **not** the Phase 7 sign-off (that is the owner's).

**ChatGPT closeout verification (owner, 2026-12-19 19:22 UTC): 9.5/10, CLOSED WITH NOTES.** F01 and F02 verified closed;
all seven shards confirmed green; F02 reproduced (7 failures before, 0 after); connector copies verified; R1–R8 clear
within scope. Note: the emulator GPU limit is strongly supported, its exact cause not conclusively proven. No further
work on this closeout. Deferred items and gates unchanged. Owner phone check on Hobbies Test 1273: done (owner, 2026-12-20 10:29 UTC). **Phase 7 SIGNED OFF by the owner 2026-12-20 10:29 UTC (D785).**

## F01 (HIGH): emulator shard 7 dies in the P6-08p museum proof
Diagnosed and fixed in its own thread (coordinator split; root cause, fix and targeted run in that thread's report).
**Root cause: emulator limit, not an app regression.** The same app code passed shard 7's exact section order
(P7-07, P6-11, P6-05, P6-06, P5-14, P6-08p) in diagnostic run 50511473496 with normal app memory (~240 MB PSS, as in the
Phase 6 run). The CI emulator's software GPU sometimes gives out while drawing the museum on the phone's own history with
every card frame, cover and glow (the limit already known for HALLS).
**Fix (test script only, `scripts/smoke-sections/0710-P6-08p.sh`, PR #273 merged into this branch; no app code):** the
read-only browse of the phone's own history (proves: opens, every tab, hero file unchanged) draws without frames, covers
and glow, like HALLS; the framed look is still drawn, counted and screenshotted on the demo history, so no check is
removed. A lost device is now caught after each step, counts as a failure and prints the phone log, app CPU/frames and
runner memory.
**Evidence:** targeted run 50514874020 on 5fabdc7a green (P6-08p 0 failed); full seven-shard run: run 50518526729 on `b74dcb92` (F01 + F02 together): **all 7 shards green on the first try**, P6-08p 0 failed.

## F02 (MEDIUM): web and Claude counted imported history differently from the phone (D782)
**Root cause.** P7-08 (D720) taught the phone's readers to leave imported history out: `Snapshot` counts only awake
titles (`Imports.awake`) and rates only titles that were not imported (`data/Stats.kt`), and `Wellbeing.finishedBy` leaves
an imported finish out of a period's finishes and highlights (`data/Wellbeing.kt:69`). The web's achievements
(`web/fame.js` `values`) and Stats (`web/stats.js` `finishedBy`), built earlier in P7-05, had no such rule, and the
connector runs exact copies. So one imported, finished, rated manga with no sessions unlocked "The end", counted towards
"Critic" and the year's finishes on the web and in Claude, but not on the phone.

**Fix (web + connector only; no phone reward logic, save format, IDs or sync touched).**
- `web/imports.js` (new): a read-only port of the phone's `Imports.parse / isImported / baseOf / importedFinish / dormant /
  awake`, same strict marker reading (a damaged or non-text marker keeps the title dormant: fail closed).
- `web/fame.js` `values`: finished, finished audiobooks/e-books and rated read the awake titles; a rating counts only on a
  title that was not imported (exactly `Snapshot.finished()` / `rated()`). **Hall of fame unchanged:** like the phone's
  `hallOfFame`, it keeps every finished title, imported ones included.
- `web/stats.js` `finishedBy`: an imported finish is left out (exactly `Wellbeing.finishedBy`).
- Connector: `fame.ts`, `stats.ts`, `imports.ts` regenerated as exact copies (copy check now covers `imports`).

**Evidence (executed).**
- Shared fixture `test-fixtures/p7-audit/import-parity.json` (made-up titles): dormant, woken-and-finished, imported
  finished with and without a date, watched again with a session, finished again without one (dormant but a period
  finish, as on the phone), damaged marker, current pick, own title; plus the audit's exact one-title case.
- Phone: `P7AuditImportParityTest` 4/4 green **before** the web change (the expected values are the phone's answers).
- Web, failing first (before the fix): `7 FAILURES of 1684` (values and unlocks in both worlds, Stats MONTH/YEAR/ALL).
- After the fix: `PASS: 1685 web parity checks` (incl. the connector copy check), 364 shared ID cases, hero view/tool checks green.
- Reviewers (fresh context, R1–R8): A 9.3 / B 9.3, no blocker; both probed the edge cases (log at the import time, 0/0 log, v1 marker, damaged markers) against the Kotlin and found them equal; small leftovers moved to DEFERRED.
- Full unit suite and CI: `Build APK` green on `690e3c75` (run 50512869268, Hobbies Test 1270) and on the final code `b74dcb92` (run 50518526705, Hobbies Test 1273); unit tests run there and pass (never skipped).

## F03–F05 and R8: documentation dispositions
| Item | Disposition |
|---|---|
| F03 Phase 6 F03/F04 (custom bedtime consistency; calm mode at once when driving, quiet hours or reduced motion change) | Carried into Phase 8 (DEFERRED "Phase 7 audit closeout"), checked by Phase 8's targeted runs |
| F03 P7-09M four a11y nodes, A11Y-8 TalkBack check, Phase 6 F06 hidden-scene rendering | Carried into Phase 8 (same section); owner TalkBack step in the phone checklist below |
| F04 malformed `operations` / `privateBox` backup sections (`BackupFormat.kt:298–299, 402–403`), extreme ID-floor values | Registered for the Ultimate Bug Check (`RELEASE_GATE.md` "Phase 7 audit"); no backup code changed now |
| F05 P7-11 open items + traceability | `P7-11_open_items.md` §000 reconciled (statuses, I08/I09 consumers, I10/I11 parity, acceptance cases, P7-06 C3/C5/C6, P7-09h limits, switches) |
| R8 | Added to D319's checklist (`INDEPENDENT_REVIEW.md`, D783): cross-platform parity against the phone's expected outputs, exclusions and dormant history included. R1–R7 unchanged |
| Phase 8 guardrails | Recorded (D784, below and `P7-11_open_items.md` §000) |

## Phase 8 guardrails (D784)
Phase 8 changes the **look only**. It keeps: Room v8, backup format 33, hero format 5, every existing ID and ID kind,
WIRE 2, the phone as the only hero writer, sync and Undo protections, dormant imports (D720), accessibility (48 dp, AA,
TalkBack names, Motion Reduced/Off), the D770 speed targets (cold start under 2 s, p95 frames reported) and **every paid
switch OFF**. Visual effects never trigger rewards, jobs, network or writes. A Phase 8 batch that needs any of these to
change is reclassified at once and stops for the owner.

## Remaining blockers (unchanged)
B04b real-save read-back, the Ultimate Bug Check (after Phase 8 wave 2), every owner-only gate (G-gates, money cards,
live Supabase, signing, release). Nothing deployed.

## Owner phone checklist (one short session, after F01 lands; D165 style)
1. Install Hobbies Test 1273: https://github.com/enmaar/hobbies-app/releases/tag/hobbies-test-1273
2. Hero tab → Museum (or Hall of fame) → tap each tab (Trophies, Journal, Halls, Collections): every tab opens, no freeze.
3. Turn on TalkBack → Home: a loot or streak banner (log a +1) is read out once. Turn TalkBack off.
4. Settings → Motion: Reduced → Home: the banner stays still. Set it back.

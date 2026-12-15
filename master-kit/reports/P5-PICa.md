# P5-PICa report: buying pictures inside the app (code + mock only)

Batch: P5-PICa (design `reports/P5-PIC_design.md`, D300; owner cards D301-D304, D306). **Label: RISKY** (money route,
journal upgrade, server code). Rule 19: 2 internal reviewers + 1 external ChatGPT review (touches the journal and the
picture save path). **Nothing deployed, nothing spent**: the Supabase function, its bucket and its secrets go live only in
P5-PICb after its own owner card (rule 8, G07). The real app keeps the route OFF (`Generation.REAL_GATEWAY_URL = ""`,
C06) until the operational start. No save-format change (no backup format bump, no Room schema change).
Merge: **owner-merged** (D310: `supabase/`, money server code and `.github` are owner-only paths).

## What it does
- **Journal (finance/journal-p5-pic.sql, install.mjs, upgrade.mjs).** New login role `fin_app_gateway` (same rights as
  `fin_gateway` plus one function). New `fin.app_month_raise(total, shown_month, tap_at, words)`: the owner's in-app tap
  raises THIS Brussels month only, only to 12 / 15 / 20 EUR (D306), never lower than now, refused when the tap is older
  than 10 minutes or from the future. Loss-free upgrade from a P4-13a journal and from the oldest (P4-09b/P4-10) journal
  in one transaction; the strict contract check knows three stages (pre / p413 / post).
- **Gateway core (finance/app-gateway.mjs).** One web-standard handler used by the Supabase Edge Function (Deno) and the
  Node tests: POST only, off switch (`PICTURES_ENABLED`), 1 MB body cap, the owner's Supabase login, and the **install
  key** (closes P4-13a A-F4): every request is signed by the phone's Android Keystore key (ECDSA P-256 over
  `hobbies-pictures:v1`, time, nonce, body hash; 5-minute window). Hobbies Test, PRIVATE pictures and unknown routes are
  refused before anything is reserved. Actions: ask, status (5-minute signed link), ack, cancel, raise, budget.
  Housekeeping each request: the journal sweep, and server copies older than 30 days are removed (D303).
- **Supabase function (supabase/functions/pictures-gateway/, NOT deployed).** Thin Deno wrapper: journal over
  `FIN_APP_GATEWAY_URL`, private bucket `gen-results`, mock provider only when `PICTURES_MOCK=1` (no paid adapter here).
- **Phone.**
  - F04 (P4-13a final closeout, mandatory): the picture library no longer holds its lock while downloading. Three steps:
    a locked prepare, the download outside the lock, a locked commit that re-checks the generation, the guard and the row;
    a changed world quarantines the late bytes (`stale-`). One download at a time stays (own mutex).
  - Ack only after backup (D303): a delivered picture's server copy is released only when the phone's library has it
    READY and a folder backup has published a checked copy (`BackedUp`, filled by `FolderBackup.write`).
  - Never a paid try from missing bytes: a gone server copy (`GoneException`) is repaired from the backup folder
    (`PictureRepair`), else the job ends `PERMANENT_FAILURE` "Lost: no copy left. Try again buys it again" (only the
    owner's own Try again buys it again).
  - `HttpGenGateway` (https only, no redirects, bounded timeouts, 2 MB cap, signed calls) + `AndroidInstallKey`.
  - AI Workshop: an 8 EUR note, and at the cap a pop-up "raise this month to 12 / 15 / 20 EUR" or "Not now" (D306).
    Only on the AI Workshop page (calm in the car and at bedtime).

## Acceptance criteria (design §7)
| # | Evidence |
|---|---|
| 1 F04 | `PictureLibraryTest` 5 new tests (download outside the lock, restore during a download completes, late bytes quarantined, one-at-a-time kept) |
| 2 refusals | `p5-pic.test.mjs`: no login, wrong install key, tampered body, Hobbies Test, PRIVATE, unknown route, 1.1 MB body, off switch; provider calls 0 |
| 3 duplicates | `p5-pic.test.mjs` duplicates test (same key twice, one charge, one picture) + existing P4-13 journal tests |
| 4 timeout | `p5-pic.test.mjs`: timeout held by the sweep, never re-sent |
| 5 caps | `p5-pic.test.mjs` caps + raise (other month, stale tap, 25 EUR refused, operational gate); `GenQueueTest` raise/month; Workshop note/pop-up. Not proved at database-clock level: a `DEFERRED_BUDGET` job resuming next month (same key; the existing queue logic, unchanged) |
| 6 bad output | `p5-pic.test.mjs`: bad bytes rejected, charged, at most 2 tries |
| 7 ack / repair | `p5-pic.test.mjs` ack removes the copy, then 410, never re-bought; 30-day expiry. `GenQueueTest`: ack only after backup, repair from backup, lost = no paid try. Emulator `P5-PIC` section |
| 8 logs | `p5-pic.test.mjs` log scan (no prompt, key, token or link) |
| 9 upgrade | `p5-pic.test.mjs` upgrade from P4-13a (with charges) and from the oldest journal; `fin_app_gateway` can't approve, transfer, unfreeze or dispose; F01-F06 suites rerun green |
| 10 Hobbies Test | smoke section `P5-PIC` (free mock): no ack before a backup, ack after, nothing bought again, raise rules |
| 11 install key | `p5-pic.test.mjs` + `HttpGenGatewayTest` shared fixture (`finance/fixtures/p5-pic/`): the phone's canonical text and DER signature verify in Node and Deno |

The Deno run of the same tests and `deno check` of the function are in `build.yml`.

## Small build picks (D305, D198)
- Bucket copies are named by picture hash only (not job id + hash): two keys with the same bytes share one copy, which
  goes when every key is acked. Simpler, same privacy.
- Client timeouts 15 s connect / 120 s read (the design's 110 s gateway timeout sits inside that).
- The raise pop-up shows only on the AI Workshop page.

## For P5-PICb (activation, own owner cards)
Journal upgrade on Neon; deploy function + bucket + secrets (`FIN_APP_GATEWAY_URL`, `OWNER_USER_ID`,
`PICTURES_ENABLED`, `APP_INSTALL_KEY`, `APP_APPROVALS`, FX rate); the paid OpenAI adapter (awaited bucket write);
pinning the phone's install key; route approval (G07); the lab rehearsal (D304); `REAL_GATEWAY_URL` set at release.

## Deferred rows (design §6b)
See `DEFERRED.md` section "P5-PICa dispositions".

## Evidence (local, before push)
- `./gradlew testDebugUnitTest`: green. Finance: arith, f01-f02, f03, f04-f06, enforcement, round1, round2, closeout,
  p4-10, p4-13, p5-pic (15/15 Node, 15/15 Deno), restart before/after: green. `deno check` of the function: green.
- `run.test.mjs` "install (real mode)" fails locally on BOTH this branch and unchanged `integration` (local Postgres
  setup); CI is the evidence of record.
- CI build + targeted emulator run (`P5-PIC`): see the PR.

## Reviews
### Round 1 (2 internal reviewers, high effort): A 8.4, B 8.4, both BLOCK on one finding each. All fixed:
- A-1 (high): a storage outage was answered as "gone" (410) and could make a paid picture "Lost". Storage code moved to
  `supabase/functions/pictures-gateway/storage.ts`: only a confirmed not-found is "gone", everything else is a gateway
  error (the phone waits); `status` uses a cheap existence check. Tests: `storage.test.ts` (Deno, real code against a
  stand-in fetch) + p5-pic "storage outage on status is 500, never 410".
- B-1 (high, F04): the backup-folder repair read the folder inside the library lock. Now read first, adopt after;
  test: a restore completes during the folder read.
- B-2 (medium): a folder that can't be read now no longer makes a picture "Lost": the job waits (STORED) and retries
  each pass; LOST only when the folder was read and holds no good copy. Tests in PictureLibraryTest + GenQueueTest.
- B-3 (medium): the raise pop-up asks only on the gateway's 10 EUR flag, or with pictures waiting AND less than 1 EUR
  usable left; the read-out is refreshed when the AI Workshop page opens (no December read-out in January).
- A-2 / B-4 (medium): ack contract: the copy (named by hash) goes on the first ack, in the gateway and the mock alike;
  D305 row amended with the reason.
- A-3 (medium): the journal connection opens only after the off switch, login and install key (`lazyDb`, tested).
- A-4 (low): `fin.app_month_raise` takes the journal lock first (two taps at once never lower the cap).
- B-5 (low): the reattach path no longer skips the repair try (per-pass "repair tried" set, not the `again` flag).
- B-6 (low): a cancel right after the row turned DOWNLOADING puts it back in the queue.
- B-9 (low): unused `PictureRepair.broken` removed; repair tests added.
- Deferred (low, to P5-PICb / DEFERRED.md): A-5/B-10 nonce replay inside the 5-minute window (all actions idempotent),
  A-6 Deno install without a checksum in CI, A-9 `runBlocking` in the download source (IO dispatcher only), B-7 no
  overall download deadline (per-read timeouts only), B-8 recover() during step 2 (safe requeue, untested), B-11
  restored DISPATCHED job after an ack goes to NEEDS_REVIEW.
- A-7: DEFERRED dispositions completed (see `DEFERRED.md`).

### Round 2 (final, fixes only): A 9.3, B 9.0 = ACCEPTED internally (lower governs: 9.0)
All round-1 fixes verified on f254c2b (tests re-run by both reviewers). Their small new findings were applied and
verified internally (no third round, rule 19):
- A-N1: only Storage's object-not-found body counts as "gone"; a route 404 or "Bucket not found" is a gateway error
  (`storage.test.ts` cases added).
- B-N1: a backup-folder listing that may be incomplete (Drive loading/offline) counts as "can't read now", never "no
  copy" (repair and `pictureCopies`; test added).
- B-N2: a restore that runs during the slow folder read makes the repair answer "not now", never "lost".
- B-N3: refreshing the money read-out never crashes the page (any error keeps the last read-out).
Full `testDebugUnitTest` green after these; Deno storage tests 5/5.

## External ChatGPT review (owner, 2026-12-15 18:07 UTC): 7.4, closeout required
Failing-first: commit fbc53a4 added the F01-F05 regressions; on that code F02, F03, F04 and both F05 tests FAILED
(list: `/mnt/project-files/p5-pica/closeout-failing-first.txt`), the two F01 tests already passed (the existing
reattach + repair path) and now lock that behaviour in. All pass on the closeout code.

| # | Fix | Proof |
|---|---|---|
| F01 | An older save restored after the ack: the job keeps its trusted delivery record (sha, size, type, pixels) in the queue's own table, which a save restore never rewinds; the picture is registered again from it and put back from the backup folder; nothing is bought. With no copy anywhere it ends LOST, and only the owner's Try again buys it again, under a new key. | `GenQueueTest` closeout F01 ×2 |
| F02 | Right before the ack (which deletes the server copy) the phone's own file must read back with exactly the delivered bytes (`PictureLibrary.fileVerified`) AND the backup folder must hold an exact copy now (`PictureRepair.copyOk`: listed completely, read back, hashed). An old backup mark or a READY row alone never acks. | `GenQueueTest` closeout F02 ×2 |
| F03 | `PictureRepair.one` answers "lost" (false) only for a confirmed absence: no folder chosen, or a complete listing whose candidates all read fine and were the wrong bytes. A missing row, an unreadable or incomplete folder, a copy that can't be read, no space, or a restore in between = "try later" (the job waits). | `PictureLibraryTest` closeout F03, review B2 tests |
| F04 | Adopting the copy (`PictureLibrary.adoptIf`) and attaching it (`fetchIf`) are each checked against the restore generation and the job's save under the library lock; a restore during the slow folder read writes and attaches nothing. | `PictureLibraryTest` closeout F04 |
| F05 | Mock: tries are booked per Brussels month; a raise belongs to its own month (EUR 20 in December is EUR 10 on 1 January). Journal: `fin.app_month_raise` and the new `fin.app_budget` use the journal clock `fin._now()`; test crosses a real month end (journal test clock): EUR 20 back to EUR 10, nothing committed, last month's pop-up refused, the waiting picture goes under its original key (no new intent). | `GenQueueTest` closeout F05 ×2; `p5-pic.test.mjs` "closeout F05" |
| F06 | Read-out adds spent / reserved / held (adds up to committed; the page says how much is "still being settled"); a failed refresh never shows another month's numbers; a refused or failed raise changes nothing, shows the fresh read-out and may ask again (never "allowed"); "Not now" holds for the rest of that month, also after a restart. | `GenQueueTest` closeout F06; `p5-pic.test.mjs` F05 breakdown check |
| F07 | Added: category its route doesn't serve, unknown category, third try → nothing reserved or sent. Already covered: concurrent first dispatch (`p5-pic.test.mjs` duplicates: two asks at once, one intent, one charge), restart (`restart.test.mjs` before/after a real Postgres restart; `GenQueueTest` crash-after-send tests), max attempts (bad output: at most 2 tries), PRIVATE refused on phone and gateway. | `p5-pic.test.mjs` closeout F07 |
| F08 | Inside a restore's own work (`paused`, lock held by the caller) a network source (`gen:`, http/https) is never downloaded: the row goes back to the queue and the next normal pass downloads it outside the lock; local sources unchanged. | `PictureLibraryTest` closeout F08 |

Kept: D303 30-day expiry; no automatic repurchase anywhere. No save-format or journal-structure change (one new
function, `fin.app_budget`, and a changed `fin.app_month_raise` in the not-yet-deployed P5 SQL; contract list updated).
F05 resume with the original key is proven for waits within the journal's 4-day exchange-rate limit (month end to the
1st); longer waits: known limit 1.

### Internal verification of the closeout: A 9.0, B 9.3 = accepted
Both re-ran the tests; B ran the failing-first tests on the old code (F02, F03, F04, F05 ×2 and F08 fail there).
Applied from their low findings: the breakdown gets an "other" part so it always adds up; exact asserts in the F07 test;
"Not now" loaded before the read-out (no one-frame flash); the repair's save check also checks the restore generation.
Deferred (low): network-source check is a deny-list; the ack pass reads the folder per picture; lab pages show all-time
totals; a LOST picture is not re-tried when a different backup folder is chosen later.

### Known limits (in DEFERRED)
- A picture that waits for the budget longer than the journal's 4-day exchange-rate limit stays waiting ("exchange
  rate too old") under its key: the end-of-month case (waiting on the 31st, going on the 1st) works and is tested.
  A longer wait needs a journal entry that refreshes an unsent intent's rate: P5-PICb (Neon upgrade).
- The trusted delivery record lives in the phone's queue table, which a save restore keeps. If that table itself is
  lost (new phone without the old app data), the gateway answers "held" for a re-ask whose copy is gone; recovery then
  needs the owner. P5-PICb: the gateway also returns the delivered metadata with a "gone" flag.
- The EUR 8 line is a calm read-out on the AI Workshop page (shown while it applies), not a separate notification.

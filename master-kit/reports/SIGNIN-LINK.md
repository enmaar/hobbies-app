# Sign-in link check (D340) — report

**Status:** ACCEPTED for merge: ChatGPT review 8.6 → closeout F01–F05 done (below); internal re-check 9.3 / 9.2; build + SIGNIN emulator run green on every head since. **Risk:** LOW-RISK under D144 (no backup format, migration, signing or release); it touches sign-in and sync, so rule 19 adds one external ChatGPT review. **Origin:** P7-09 read-only pre-audit (`reports/P7-09_preaudit.md`), done early as its own small batch.

## Goal
The emailed sign-in link for the online profile must only sign the phone in when this phone asked for that link, and never replace an existing sign-in or attach the phone to a different account than the one requested. No server or redirect setting may change (owner-only).

## What changed
- `cloud/LoginLink.kt` (new, pure): `precheck` (signed out, request on this phone, at most 1 hour old, 5 minutes clock slack), `sameEmail`, `params` (strict since closeout F05: a damaged or ambiguous link is refused whole) and `take`, the whole decision in order: check request → refuse links with an error (fixed text) or no refresh token → server exchange → read the store again and require the same email → save.
- `cloud/CloudAuth.kt`: `sendLink` also stores `pending_at` (cleared with `pending_email`); `handleRedirect` runs `LoginLink.take` under a lock, exchanges the link's refresh token at `/auth/v1/token?grant_type=refresh_token` and saves only the server's answer (the link's own access token is never stored); the store write re-checks the same rule inside the single DataStore edit, so a cancel at the last moment wins. Each build answers only its own login scheme (`BuildConfig.LOGIN_SCHEME`).
- `MainActivity.kt`: the link is handled in the app-wide scope (a screen rebuild can't cut the exchange off), only `CloudError` texts are shown, anything else gets a fixed text, cancellation is not swallowed.
- `scripts/smoke.sh`: new section `SIGNIN` (device side; Hobbies Test has no online profile).
- Docs: D340 in DECISIONS, DEVELOPMENT_LOG line, RELEASE_GATE real-app check.

## Evidence
- Unit tests (local, `./gradlew testDebugUnitTest`): 1,697 tests, 0 failures; `LoginLinkTest` 17 tests: no request, expired/undated/future request, signed in (also half session), other email, no email from the server, change of mind during the exchange (other email, cancel), link errors (fixed text, unrequested link can't choose the text), missing refresh token, server failure saves nothing, scheme per build.
- CI `Build APK` and the targeted emulator run (`[smoke][smoke-only:SIGNIN]`): see the PR checks on the head commit.
- What the device run proves: the link reaches the app, the app keeps running, and no session is stored from an unrequested link carrying an unsigned token that names an account. The rules themselves are proved by the unit tests.

## Reviews (rule 19, D319 R1–R6)
Two fresh-context reviewers, round 1: **9.1 / 9.1** (both ACCEPT WITH MINOR FOLLOW-UP, no blocker, no bypass found). Findings and fixes:
| Finding | Fix |
|---|---|
| Unit tests covered only the helpers, not the order of the decision | Decision moved into `LoginLink.take`; tested with a fake store and server (10 new tests) |
| Emulator section could pass without the fix (token without account, intent result ignored, unreadable store reads as 0) | Unsigned token that names an account; `am start` output checked; store readable checked first; grep for `user_id/access/refresh` |
| Exchange could be cancelled by a screen rebuild | App-wide scope; cancellation rethrown |
| Link error text shown word for word, before the request check | Request check first; fixed text |
| "Try the 6-digit code" after a used-up link is a dead end | Texts now say "Send a new one from Settings" |
| Check and save were two steps | Same rule re-checked inside the store write |
| Non-sign-in errors shown raw | Fixed generic text |
| D340 not recorded | Recorded (DECISIONS, DEVELOPMENT_LOG, this report) |
R1–R6 (both reviewers): R1 safe (no restore/sync merge touched; cloud store left out of backups), R2 safe (one atomic store write, all checks before it), R3 n/a (no money/rewards), R4 safe (server answer required 2xx, email confirmed, refused whole), R5 safe (one new preference key, no item/log ids), R6 safe (no tokens in logs or texts; neutral wording).

## Deferred / known limits
- Pre-existing, outside this fix: "Send again" in Settings has no error catch (a network failure there can close the app) — added to `DEFERRED.md` for P7-09.
- The real-app sign-in can only be checked on the release candidate (RELEASE_GATE "D340").
- Other P7-09 pre-audit items stay with P7-09.

## Owner phone steps
None now (Hobbies Test has no online profile). Real-app check is in RELEASE_GATE for the Ultimate Bug Check.

## Corrective round (rule 19)
Both reviewers re-checked every fix on the final code: **9.3 / 9.3, accept**, no blocker. Small follow-ups applied without another round: the store-write check is a tested pure helper (`LoginLink.mayStore`), each single error key is tested, the emulator section requires a positive "Starting: Intent", the link handler holds no screen reference and logs unexpected errors through `CrashLog`, one store snapshot per check, neutral test addresses, D340 table cells. Info only: a session the server issues for a refused other-account link is dropped on the phone, not revoked on the server (it belongs to that other account and touches nothing here).

## ChatGPT review: 8.6, closeout F01–F05 (2026-12-16)
| # | Finding | Fix | Proof |
|---|---|---|---|
| F01 | Exchange and final write tied only to the email | "Send link" saves a random request id (`pending_id`); `take` and the in-write check (`mayStore`) require the very same request, so a cancel + new request for the same email before saving wins (`REPLACED`) | `aNewOrCancelledRequestDuringTheExchangeWins`, `theStoreWriteChecksTheSameRequestOnceMore`, `aRequestWithoutIdCountsAsTooOld` |
| F02 | Server answer not checked whole on the link path | `LoginLink.session`: non-blank access and refresh tokens (text), server user id (text), expiry a whole number 1 s – 7 days; otherwise refused, nothing saved. The link path saves only through `storeLink` | `anIncompleteOrOddServerAnswerIsRefused` (16 malformed 2xx answers), `serverFailureSavesNothing` |
| F03 | SIGNIN could pass falsely | Store state ABSENT / CLEAN / SESSION / READFAIL told apart (READFAIL fails); Hobbies Test logs a fixed refusal code, and the run requires one new `refused NOT_REQUESTED` after the link (proves the handler ran and refused at the first step) | emulator run on the head |
| F04 | Error log could carry server wording | An unexpected link error is logged only by its kind (`LoginLink.forLog`: no message, no cause); the log text also passes `Redact` | `unexpectedErrorsReachTheLogWithoutTheirWording` |
| F05 | Loose link parameters | A part without '=', an empty or encoded-duplicate name, a bad escape or two refresh tokens make the whole link `MALFORMED` (after the request check, before any server call) | `damagedOrAmbiguousLinksAreRefusedWhole`, `damagedLinksNeverReachTheServer`, `theServersRealLinkShapeIsTaken` |

Also: RELEASE_GATE gains wrong-account, cancelled-request and Send again checks. The 6-digit code path is unchanged (it saves through `store`, which also clears the request id). The "Send again" crash stays deferred. Unit tests: 1,702 green locally (`LoginLinkTest` 22).

Internal re-check of the closeout (two fresh reviewers): **9.3 / 9.2, accept**, no blocker. Applied without another round: a bare flag in the link (the server's `sb` marker) reads as an empty value instead of damage, with a test on the server's real link shape; a grep error in the SIGNIN store check now counts as READFAIL; the release-gate steps are phone-only with a 60-second wait between emails. Deferred (DEFERRED.md): the one-line store-write call has no Android-side test (its rule is tested); reopening from recents after the app was closed shows the link's "already signed in" text again (nothing is stored); the 6-digit code path keeps its older, looser answer parsing.

CI note (2026-12-16): after merging `integration`, the unrelated `QuickAddNetSafetyTest.theSearchByNameUsesTheTransportItIsGiven` failed once in CI: its test recorder added to a plain list from several IO threads at once (Metadata asks its sources in parallel), so one source's answer could be lost. The recorder now uses a thread-safe list; no app code changed.

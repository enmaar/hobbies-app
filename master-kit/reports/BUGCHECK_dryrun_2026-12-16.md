# Ultimate Bug Check: early dry run (2026-12-16)

**What this is:** an early, read-only rehearsal of parts of the P7-12 Ultimate Bug Check
([`P7-12_bugcheck_script_draft.md`](P7-12_bugcheck_script_draft.md)) on `integration` at `9e089fe`, to find bugs while they
are still cheap. It is **not** P7-12, closes no gate and authorizes no release (D380). Owner ask "Moto!!!"
(2026-12-16 01:10 UTC, overnight max parallel work).

**Risk:** LOW-RISK (no backup format, data migration, signing or release). Small safe fixes only; everything bigger is in
[`DEFERRED.md`](../DEFERRED.md) ("Bug Check dry run"). Security details are kept out of this public repository (rule 16):
they are in the owner's private project notes.

## 1. What ran (executed, not static)
| Check | Result |
|---|---|
| `./gradlew testDebugUnitTest` (local, rule 23) on `9e089fe` | **1,709 tests, 0 failures, 0 errors, 0 skipped** (140 test classes) |
| `python3 .claude/hooks/test_hooks.py` | 97/97 |
| `bash scripts/check-test-hooks.sh` | ok (31 debug files) |
| `node scripts/day-rules-check.mjs` | PASS (24 x 2 + zones) |
| `node scripts/progression-check.mjs` | PASS (99 web parity) |
| `node scripts/eligibility-check.mjs` | PASS (172) |
| `node scripts/ids-check.mjs` | PASS (300) |
| `bash scripts/check-private-boundary.sh`, `bash scripts/check-story-wall.sh` | ok |
| `node supabase/tests/http-body.test.mjs` | pass |
| Database tests (`sync-db`, `connector-db`, `p406-*`, `hero-readback`) | **not run** (need a disposable Postgres; P7-12 step 1) |
| Full emulator regression, phone checklists, real-save copy, staging | **not run** (P7-12 steps 2-9; owner stops) |

## 2. Independent review (three fresh-context reviewers, read-only)
Areas: (A) save, backup, restore, crash mid-save; (B) sync, IDs, web, connector, server; (C) rewards, money gateway,
crashes, widgets, permissions, day boundary. Each answered R1-R6 (INDEPENDENT_REVIEW.md).

| R | Result |
|---|---|
| R1 older data wins | Restore exact with checked safety copy + journal; floors only rise; server compare-and-set + epochs; online hero replaced whole. Found: an unreadable hero file silently became an empty hero (fixed, F2); a dormant merge path (`RewardRound.mergeRemote`, test hooks only) would let an older online hero lower gold (DEFERRED). |
| R2 crash mid-save | Hero, box and picture writes atomic with fsync; SaveGate + EditGate. Found: `LocalFiles.replace` deleted the target before a second rename (fixed, F4); the completions inbox write was not durable (fixed, F5). |
| R3 paid twice | Safe: stable claim IDs, claims and ledger in the same write, restore epoch drops stale rounds, server op ids. |
| R4 loose import | Strict overall. Found: restored bedtime hour/minute not range-checked, which could stop every app start (fixed, F3); malformed server rows read loosely (DEFERRED, sync). |
| R5 IDs stable | Safe: ids-check 300 cases, restore keeps IDs exactly, server refuses re-keying. |
| R6 privacy | Redact on crash log; secrets out of backups; prayer notifications hidden. Items found are in the private notes (two already fixed by open PRs #111 and #123). |

Money (rule 14): the real gateway is off (`REAL_GATEWAY_URL = ""`), the queue exists only in Hobbies Test, no widget
reaches generation. Android components: PendingIntents immutable and explicit (the one mutable proximity intent is
explicit and needed), exact-alarm fallback, notification permission checked, no foreground services, receivers use
`goAsync` with a handled scope.

## 3. Fixes (two PRs, because backup code needs the ChatGPT review under the merge rules; D381)
**PR A (this PR's code, auto-merge at both reviewers >= 9 and green checks):**
- **F1** "Back up now" on the private box lab page said "Backup made." even when the backup failed: it now shows the failure (`PrivateBoxPage.kt`).
- **F2** An unreadable `rpg_state.json` is copied aside byte for byte (`rpg_state.unreadable-<time>.json`) and reported (the error's kind only, never file contents) before anything can write a new hero over it (`HeroBook.load`). A missing file stays a fresh start. Tests: `HeroBookTest` D380 x2.
- **F5** The completions inbox uses the hero file's durable write (`HeroFile.write`); a failed write keeps the old file and is logged instead of thrown (`CompletionInbox.kt`).
- **F6** Level-up, boss and milestone notifications are not posted in the car (the reward round's own `calm` check, as at night); the vault keeps those moments in the app, they are not sent later (`RpgStore.kt`, rule 10).
- **F7** A bedtime alarm that can't be scheduled no longer stops the rest of the app start (`HobbiesApp.kt`).

**PR B (backup code; waits for the owner's ChatGPT review):**
- **F1b** A backup whose snapshot can't be made (save kept changing, picture or database read error) is returned and recorded as a failed backup, instead of crashing "Back up now" and leaving the daily job's health green (`Backups.backupGameLocked`).
- **F3** A backup with a bedtime outside 0-23 h / 0-59 min is refused whole (`BackupCheck.inspect`). Test: `BackupRestoreTest` D380. Review fix: the phone's own stored bedtime is clamped when read (`Prefs`), so the phone's own backups and safety copies always pass this check (also hardens the reminder, the boot receiver and the screens).
- **F4** `LocalFiles.replace` never deletes the target before replacing it (one atomic move instead; the old file stays on failure).
- **F8** Private box pruning fails closed when a phone backup can't be read (like `localNeeded`).

No backup format, sync protocol, ID, migration or reward-amount change in either PR.

## 3b. Fix reviews (two fresh reviewers, both commits)
Round 1: PR A 9.2 / 9.3 (accept with minor follow-up); PR B 8.6 (block: the new bedtime check also applies to the phone's
own backups, so a phone with an out-of-range stored bedtime would stop backing up) / 9.2. Fixes applied: decode error
reported by kind only (R6), CompletionInbox comment corrected, report wording; PR B: bedtime clamped on read in `Prefs`, a
damaged box pointer in a phone backup also stops pruning, a `LocalFiles.writeAtomic` replace test. Verified on the final code.

## 4. Deferred
See DEFERRED.md "Bug Check dry run (2026-12-16)" (severity per row) and the private notes for security items.

## Plain summary
I ran every automatic test (all 1,709 pass) and had three separate reviewers hunt for bugs. Nothing serious that isn't
already being fixed elsewhere. I fixed nine small things (a backup button that could crash or say "done" when it wasn't,
a damaged hero file that could be lost, a bedtime that could break app start, notifications that buzzed in the car) and
wrote the bigger ones down for later.

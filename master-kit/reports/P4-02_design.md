# P4-02 — Test harness and exact restore timing: design, fixtures and acceptance plan

**Status:** design for owner approval (P4-02 AUTHORIZED 2026-12-07, RISKY). Nothing below that changes behaviour or
architecture is built before the owner approves it. Base: `integration` at `fe3c7d4` (build-228 app code `1a310c4`).

## 0. Authorization record (C01)
| Field | Value |
|---|---|
| Owner instruction | "I now authorize P4-02 — Test harness and exact restore timing (RISKY)" (2026-12-07 10:06 UTC), with the minor documentation corrections and batch-specific requirements of the same message |
| Gate / stage | G01: documentation stage ACCEPTED; G01 itself stays OPEN until this batch's harness proof is accepted |
| Scope | test harness, synthetic fixtures, evidence register, the DEF-43 / DEF-44 fixes, direct legacy migration and restore tests, a **proposal only** for background testing (C09) |
| Out of scope | any background behaviour, live Supabase, real saves, production, `main`, spending, P4-03 |
| Spec files (hash-verified against `master-kit/v1.1/MANIFEST.tsv`, 12/12 match) | `prompts/P4-02.md`, `CLAUDE_CODE_ADDENDUM.md`, `TESTING_AND_ACCEPTANCE.md`, `DECISIONS_AND_GATES.md` (G01), `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C08, C09, C11), `specs/ARCHITECTURE_AND_DATA.md` §§1–6, `registers/ORIGINAL_BATCH_CROSSWALK.md` (B49), `registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/DEFERRED_RECONCILED.md` (DEF-43/44), `registers/REQUIREMENTS_RECONCILED.md` (A08), `AUDIT_AND_VERIFICATION.md`, `RELEASE_GATE_ADDENDUM.md` |
| Primary original cases | none (B49-T01…T03 belong to P7-11/P7-12; P4-02 only supplies supporting evidence) |
| Trace | B49; A08; DEF-43; DEF-44; C08; C09; AM-06 checks (1)–(3) |

## 1. What I found in the code (facts, checked)
1. **DEF-43 (hook compile slip).** `TestHooks.kt` keeps short value aliases for objects (`val W = …Wellbeing`, `val L = …ScrollLearning`, 7 in total). A *nested type* named through such a value (`W.Period.WEEK`) does not compile. It slipped three times (B22 `a8ebe43`, B23 `f98afdf`, B24 `84a7a6f`) and was only found by CI, because this container cannot compile Android code (Google's Maven is unreachable). A unit test cannot catch it: when the debug code does not compile, no test runs.
2. **DEF-44 (restore read race).** The restore hook calls `Backups.restore(...)` and *then* reads the save. `Backups.restore` lifts `RestoreGuard.active` in its `finally`. From that moment the screen (`MainActivity.BigMoments` → `RpgStore.takePending`) may tidy the hero's not-yet-shown moments queue (`pending`). If it does so before the hook reads, the strict fingerprint differs. Today the B04a core check works around it by comparing "without the queue" (weaker), and B19/B20/B21 compare strictly but can race.
3. **Read-back (B04b blocker).** The hero row read-back after "Replace my online profile" is strict in the app (`CloudRows.same`). The one known mismatch came from the emulator's test server splitting UTF-8 characters across chunks (fixed B22, `http-body.test.mjs`). The existing JDBC test `b19_heroWithEveryKindOfValueReadsBackIdentical` bypasses HTTP, and `http-body.test.mjs` bypasses the database. **No test runs the whole HTTP path with a large multi-byte hero.**
4. **Room.** Production (1.0.77) is Room v2, candidate is v7 (`MIGRATION_2_3`…`MIGRATION_6_7`, schemas 2–7 exported). **No migration test exists at all** (no `room-testing`, no Robolectric).
5. **Backup formats.** Production writes format 2, candidate reads up to 11. v2, v3, b03a-v3 and build-192 v9 fixtures exist and restore in unit tests; older-app refusal is tested only for single formats (7, 6, 10).
6. `.github/test-batch` still says `B18` (it names every Hobbies Test release).

## 2. Proposed design (decisions to approve)

### P1 — DEF-43: a pre-compile guard, not a rewrite
- New `scripts/check-test-hooks.sh` (plain grep, no Android SDK): it lists every value alias in `src/debug/**` (`val X = com.hobbies.tracker…`) and fails when `X.` is followed by a CamelCase name (a nested type). Constants (`L.CARD_OPEN`) and members (`W.summary`) stay allowed.
- Runs as the **first step** of `build.yml` and `smoke.yml` (before Gradle, so the error is one clear line), and locally before every push in this and later batches.
- **Failing-first:** a self-test with a tiny bad sample (`test-fixtures/p4-02/guard/bad-alias.kt.txt`) that must fail, and a good one that must pass.
- The existing aliases and the already-fixed lines stay as they are (no redo).

### P2 — DEF-44: read the exact state inside the restore, then check the clean-up separately
- **One small main-code seam:** `Backups.restore(c, data, beforeRelease: (suspend () -> Unit)? = null)`. When given, it runs right after a successful restore, **while the restore guard still holds** (sync drained, edits paused, `RpgStore.update` refusing changes), before the guard is lifted. The real app never passes it, so production behaviour is identical. A unit test proves the default path is unchanged.
- The restore hook passes a reader there and prints `EXACT_FINGERPRINT`, `EXACT_HERO_FIELDS`, `EXACT_PARTS` (the save as committed, `pending` included).
- New hook step `test_restore_settled` = exactly what the screen does (`takePending` with the waiting recaps), then prints the settled state, plus the **expected** settled state computed from the exact one (`RecapRewards.settle(exact.pending, held).keep`).
- **Every** core restore check in `smoke.sh` (B02b, B04a, B04b, B19, B20, B21) then asserts two things separately:
  1. `EXACT_FINGERPRINT` == the backup file's own fingerprint (strict, the queue **included**). The B04a "queue aside" fallback is removed.
  2. settled hero == expected settled hero (strict), and the only changed field is `pending`.
- No comparison is loosened. The old post-hoc `FINGERPRINT` stays printed for diagnostics only.
- **Failing-first:** a JVM test with a fake store that tidies `pending` the moment the guard lifts. The old read order sees the difference; the seam reads the exact state.
- *Alternatives rejected:* putting the app in the background before restoring (not deterministic), or copying the restore sequence into test code (it would test a copy, not the real path).

### P3 — Direct Room v2 → v7 migration (AM-06 check 1), mandatory
- **On the emulator, through the real app:** new hook `test_legacy_room run` writes a v2 database file `p402-legacy-v2.db` from the committed synthetic fixture. It uses the exact `createSql` of `app/schemas/…/2.json` plus `room_master_table` with the v2 identity hash and `user_version=2`. It then opens it with Room and the app's real `MIGRATION_2_3 … MIGRATION_6_7`. Room itself validates that the result matches the v7 schema exactly. The hook compares every row, column by column. It never touches `hobbies.db` and deletes its own file afterwards.
- Fixture `test-fixtures/p4-02/room-v2-legacy.json` (synthetic): 12 titles over all six moments and every status, 40 logs including several per title, unicode titles, nulls, the largest ids, ids with gaps, and one log whose title was deleted (orphan, which v2 allowed). Expected: every id, every v2 column and every log → title link unchanged; new columns (`extra`, `opId`, `quote`, `shelf`, `favorite`, `length`, `tags`) NULL; the `operations` and `outbox` tables empty; a second open is a no-op (idempotent).
- **JVM (unit) part:** the migration chain is contiguous from 2 to 7, schema files 2–7 exist, each step only adds (no `DROP`, `DELETE`, `UPDATE` or rename in a migration), and the fixture matches its SHA-256.
- *Alternative:* Robolectric plus `room-testing` in unit tests (two new test dependencies). I recommend the emulator route because it uses the real Android SQLite and adds no dependency.

### P4 — Backup format v2 → v11 exact restore, previous-Test update, older-app refusal (AM-06 checks 2 and 3), mandatory
- New JVM test `LegacyRestoreMatrixTest`:
  - every committed legacy fixture (v2, v3, b03a-v3, build-192 v9) plus a v10 and a v11 synthetic restores with the real `RestoreEngine`, read back **exactly**. Items and logs match byte for byte by fingerprint. For v2/v1, which carry no hero or settings, the hero and settings must be the **unchanged** current ones;
  - a format-11 file is refused by an app at every older format (2…10), and a format-12 file by the candidate, **with the save untouched** (fingerprint before = after) and no safety copy or journal left behind.
- **Emulator:** the update starts from the previous Hobbies Test (228). That build's own backup, made before the update, restores exactly in the new build (strict, through the P2 seam), and a v2 fixture restore keeps the hero.
- Fixtures are never resealed: a test checks each fixture's committed SHA-256 (`test-fixtures/p4-02/FIXTURES.sha256`).

### P5 — Strict synthetic B04b read-back (the real-save blocker stays open)
- Reuse `http-body.test.mjs` for the UTF-8 split itself (enough for that part).
- **Add** `supabase/tests/hero-readback.test.mjs` (CI, throwaway Postgres): it starts the real `test-server.mjs`, then replaces the online profile with a synthetic hero of about 256 KB. The hero holds a 64-bit seed, 2,000 claimed ids, multi-byte text (`·`, `ü`, emoji) placed so that chunk boundaries fall inside characters, plus doubles, nulls and empty objects. The body is sent in small chunks, then read back through the same HTTP path. Strict compare: the same JSON, the seed digits exact, no `U+FFFD`. Repeated 20 times with different chunk sizes, as one deterministic loop rather than reruns.
- **Failing-first:** the same test against a naive chunk reader (inside the test file only) must fail.
- The release gate box "B04b strict read-back on the isolated real-save copy" stays **OPEN** (only the Ultimate Bug Check can close it).

### P6 — Fixture and evidence harness
- `test-fixtures/p4-02/` (synthetic only) with `README.md` (what, made how, never resealed) and `FIXTURES.sha256`.
- Evidence register `master-kit/evidence/EVIDENCE.md`: one row per proof (ID, batch, check, fixture and hash, commit and build, CI run, result, executed or static). This batch fills the P4-02 rows; later batches append. It is the "evidence register" of C01/C08.
- `smoke.sh` gets a P4-02 section with the checks above and a short summary line per proof.

### P7 — Controlled background testing under C09 (proposal only, nothing enabled)
- Hobbies Test keeps **no** background reminders, backups or release checks.
- Proposed for a later approval (G01 now; the specific variant at P4-05/P4-13/P4-15/P7-02):
  1. **Emulator only, first:** a hook runs each background job's own `doWork()` on demand (manual trigger), using mock endpoints, a synthetic profile and an isolated folder. Doze, reboot, process death and permission-revoke are simulated with `adb` (`dumpsys deviceidle force-idle`, `am kill`, `pm revoke`), plus duplicate-job and stop/cleanup checks.
  2. **Physical phone, only with your explicit permission each time:** a time-limited switch in Hobbies Test (auto-off after N hours) with a kill switch, no real profile, backup or network, and cleanup proven afterwards.
- P4-02 adds **no** code for this.

### P8 — Small fixes
- `.github/test-batch` → `P4-02`.

## 3. Documentation corrections (owner-requested, no design needed)
1. `v1.1/MANIFEST.tsv`: the `drive_file_id` column is removed (paths, bytes, times and SHA-256 stay). The private id map lives only in the project files (`/mnt/project-files/p4-02/private/`), never in the repository. No history rewrite. **Access check:** the kit folder and the files I checked are shared with nobody but you (owner only, no link sharing). The ids already in public history therefore give nobody access.
2. G07, P4-10 dependencies and I14: P4-09b is the verified financial authority before any paid activation; P4-13 extends it (no second ledger).
3. AM-07: the direct Room 2→7 and backup 2→11 tests and the `.github/test-batch` fix are **mandatory** in P4-02 (moved out of "proposed").
4. `ROADMAP.csv` / `REQUIREMENTS.csv` marked as historical exports.
5. EXECUTION_ORDER: P4-01 docs stage accepted, P4-02 AUTHORIZED → IN PROGRESS. Project memory is not touched (per your instruction).

## 4. Acceptance plan (what "done" means)
| # | Proof | Where | Failing-first |
|---|---|---|---|
| A1 | guard script fails on the bad sample, passes on all real hooks | CI step + local | yes |
| A2 | exact pre-clean-up state == backup (strict, queue included) on every core restore | emulator | JVM race test |
| A3 | settled state == expected settled state, only `pending` changed | emulator | — |
| A4 | Room v2 → v7 direct: all ids, columns and links kept; Room schema validation passes; idempotent | emulator + JVM static | — |
| A5 | backup v2/v3/v9/v10/v11 exact restore; older apps refuse newer formats with the save untouched | JVM | — |
| A6 | update from Hobbies Test 228 + its own backup restores exactly | emulator | — |
| A7 | strict synthetic read-back over HTTP, 20 chunk patterns | CI (node + Postgres) | naive reader fails |
| A8 | core set: install, update, start, +1, backup/restore round trip | emulator | — |
| A9 | all unit tests pass (count reported from the executed run) | CI | — |
| A10 | no background behaviour added; Hobbies Test declarations unchanged (CI manifest check) | CI | — |

Risk: **RISKY** (touches restore code and its tests). One targeted emulator run at the end, on the final code, plus the core set (D32). No reruns to get green: a flaky step is fixed or replaced.

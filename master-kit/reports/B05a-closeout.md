# B05a closeout — SEC-01 (legacy direct-write authorization)

| | |
|---|---|
| Review | Independent review 9.3/10, one mandatory correction (SEC-01) plus carry-forwards (2026-12-01) |
| Branch / fix commit | `claude/project-thread-u0d7ni` @ `d797029` (docs commit follows) |
| Classification | RISKY batch; this correction is **server-only** (an undeployed migration file and tests). No app code changed, so the B05a emulator run 46693753407 and the owner phone test on build 134 stay valid (D32, D46) |
| Production | Nothing deployed, nothing merged. The live project still runs the pre-B04b schema, so SEC-01 never existed live |

## 1. The defect (confirmed)
`public.records_rev()` (`supabase/migrations/20261201120000_b04b_reliable_sync.sql`) is `SECURITY DEFINER` and a `BEFORE INSERT OR UPDATE` row trigger, so it runs before row level security's `WITH CHECK`. When it ended with `return null` (hero with a writer, or a replaced profile with a save history), the row was skipped, `WITH CHECK` never ran and the statement succeeded. For a hero row it had already moved the victim's change number (`sync_heads.rev`).

**Reproduced on the isolated PostgreSQL 16 before the fix** (new tests, unfixed trigger): `46 passed, 2 failed`:
- `FAIL SEC-01 user B can't change user A's head…`: user B's direct hero insert into user D's profile (D's phone owns the hero, never replaced) was accepted without an error and moved D's change number from 2 to 3. Into A's replaced profile, all four of B's inserts (hero, item, upsert, deleted log) were accepted silently (no row written, no head change, but no error).
- `FAIL SEC-01 not signed in (anon)…`: anonymous hero and item inserts naming A were accepted silently.
UPDATE and DELETE were never affected (row level security hides other profiles' rows before any trigger).

## 2. The correction
The first statement of `records_rev()` now checks ownership. When the caller is signed in or anonymous (JWT role other than `service_role`), it requires `auth.uid()` to be set, `new.user_id = auth.uid()` and, on UPDATE, `old.user_id = auth.uid()`. Otherwise it raises `This is not your profile.` (SQLSTATE 42501). This happens before the tombstone, save-history and hero rules, and before the head row lock and change-number step.
- **Hobbies functions:** the `hobbies_*` functions always write the caller's own profile (`hobbies_caller`), so they pass.
- **Not limited:** the connector's `service_role` and the database owner (no JWT: migrations, restore tooling).
- **Unchanged:** the quiet ignores of B04b for the owner's *own* older clients (tombstones, abandoned history, hero writer).

The fix is made in the B04b migration file itself, because that migration has never run on the live project. It is still a `create or replace function`, so applying it again is safe, and the B04b rollback file is unchanged (it drops the trigger).

## 3. Regression evidence
New tests in `supabase/tests/sync-db.test.mjs` run before the strict step, while direct writes are still open:
- **SEC-01 user B…** For two victims (D: hero writer, no history; A: replaced profile), B tries:
  - a direct hero insert, an item insert, an upsert onto an existing title, and a deleted log.
  - Each must be refused with an error. B's UPDATE and DELETE aimed at the victim change nothing.
  - The victim's head (change number, history, hero writer, hero generation) and all of its rows stay identical.
- **SEC-01 not signed in (anon)…** Anonymous inserts with and without a user id are refused. A's head and rows are unchanged, and no head row appears for a null user.
- **SEC-01 legitimate writes still work…** A fresh user E:
  - writes its own row directly, like a pre-B04b app. It is applied, gets a change number, and E's head moves.
  - inserts without `user_id` (the default `auth.uid()`) and it lands in E's own profile.
  - writes through `hobbies_write`, and the connector's service role writes for E. Both are applied.
  - claims the hero through the function. E's own later direct hero write from another device is still ignored quietly, and the hero and its writer stay unchanged.
- Existing restore, rollback and roll-forward, hero-ownership and isolation tests all still pass.

| Check | Result |
|---|---|
| sync-db, unfixed trigger | 46 passed, 2 failed (the reproduction above) |
| sync-db, fixed | **48 passed, 0 failed** (local PostgreSQL 16 and CI run 46727597935) |
| connector-db (the real connector on the same database) | PASS (32 database function calls) |
| Phone sync engine against the database (part of the unit tests, CI) | PASS (run 46727597935) |

## 4. Carry-forwards (recorded in RELEASE_GATE.md, section "B05a closeout")
- Secret injection only for signing runs.
- D47 clarified (manual runs are signing runs; only people with write access can start them).
- The Claude link secret in hosted logs: move it to a Bearer header, or rotate after the logs expire.
- Redaction of URL fragments (`#access_token=`), in the next app batch.
- A one-time review of older backups and diagnostics.
- Connector link revocation, pairing concurrency and rate limit, and Realtime cross-account isolation on staging.
- SEC-01 re-checked with real JWTs on staging.

## 5. CI
Run [46727597935](https://github.com/enmaar/Hobby-Tracker/actions/runs/46727597935) on `d797029`: **PASS**. sync-db `48 passed, 0 failed` (all three SEC-01 tests PASS), connector PASS (32 database function calls), all unit tests (279, including the phone sync engine against the same database) PASS, the fail-closed and isolation checks PASS. That run also published Hobbies Test build 139 ([hobbies-test-139](https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-139)), which has the same app code as build 134. There is nothing new to install or test on the phone.

## 6. Recommendation
SEC-01 is corrected with a reproduced failure and passing regression tests. No app code changed, so no new emulator run or owner phone test is needed. I recommend accepting B05a. B11 does not start until acceptance and the owner's approval.

# B18 final closeout report (review 9.3/10: C01, C02)

**Date:** 2026-12-03 · **Branch:** `claude/project-thread-hzsijf` · **Commit:** `c0ef903` (on top of `927d611`; build 178 = `9237b0f` was the reviewed code).
**Scope:** only the Claude connector (`supabase/functions/hobbies-mcp/index.ts`, **not deployed**), its database test, and `RELEASE_GATE.md`. No Android, web, Room (v5), backup-format (8), reward, D60 or D62 change. F01, F02, Android F04 and the three hardened smoke checks are untouched.

## B18-C01 — an explicit ON_HOLD means Paused
- `withShelf()` now clears a set shelf (to `""`, so it syncs) whenever the caller names `status: ON_HOLD` without a shelf, also when the title is already Someday or Abandoned. Changes that don't name the status (title, note, favourite, progress...) keep the shelf. Asking for a shelf (`shelf: SOMEDAY|ABANDONED`) still moves the title there. `update_item`'s description says so.
- **Tests (connector-db, real connector on the real database functions):** "Someday -> Paused with status ON_HOLD alone", "Abandoned -> Paused with status ON_HOLD alone" (together with a note change), "edits that don't name the status keep the shelf" (note, favourite, title and progress on a Someday title). No caller sends `shelf: ""`.

## B18-C02 — connector progress guard
- `log_progress`'s operation planner refuses a set-aside title (status ON_HOLD with shelf SOMEDAY or ABANDONED, the phone's `Item.setAside`) with `SET_ASIDE` **before** planning any write. The planner runs on the title as the server has it on every attempt, so a conflict retry (the title set aside on the phone between Claude's read and write) is refused too. Nothing is written: no progress, no log, so no reward (rewards come only from logs, on the phone).
- A retry of a session that was logged **before** the title was set aside (same `operation_id`, its log carries that id) still answers "duplicate" and changes nothing.
- Kept: Paused titles take sessions; `finish_item` (deliberate completion); progress corrections through `update_item` (no session); the shared planner `progress.ts` is unchanged, so the phone's replay of earlier operations and the golden cases are unaffected.
- **Tests:** refused on Someday and on Abandoned with the title's data **and change number** and the logs unchanged (with and without an amount + minutes); a Paused title still takes a session; a retried pre-set-aside session = duplicate, nothing new; a new session after setting it aside is refused; **race:** the phone sets the title aside during Claude's write → the conflict retry is refused, one write attempt only, no progress, no log; a deliberate finish of an abandoned title works (one FINISH log); a progress correction on a Someday title works without a session.

## Release gate
`RELEASE_GATE.md` (B18): the older-client limitations written out (clients that don't know `shelf`: Android before B18, an old web version, the connector as deployed today): they see Someday / Abandoned as plain On hold (never promoted, never a second pick) but (1) may still log a session on it, (2) may bring an old shelf back after moving a title out of On hold and back, (3) don't show the new places and an old app refuses format 8. Release the phone app and web together and deploy the connector with the owner's OK.

## D32 gate
- **Database suites (CI Build APK run 47102745891, `c0ef903`, build 179):** sync-db **55 passed, 0 failed**; connector on the isolated database **PASS** (76 database function calls), including all 14 new B18 C01/C02 checks; web/connector shared day and progress rules and the syncwrite copy check PASS.
- Locally (throwaway PostgreSQL 16, same test file): all 14 new C01/C02 checks PASS.
- **Unit tests:** same run, `testDebugUnitTest` BUILD SUCCESSFUL (427 tests, unchanged).
- **Emulator:** no Android app code changed since `36ec68c` (the connector does not run on the phone and the smoke run doesn't use it), so per D32 the targeted emulator evidence on build 178 stays valid and is not re-run: run 47071197838, PASS, 0 failures, update 175 → 178.
- Connector **not deployed** (needs the owner's OK).

## Carry-forwards (unchanged)
Mood filter → B22, real game lengths → B20, web parity → B45, connector deploy → owner OK.

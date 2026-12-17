# Phase 5 audit leftovers: F03, F06, R7 (tests + one small fix), 2026-12-17

**Risk:** LOW-RISK (tests, plus one save-free fix in the card pack install path). **Sync/IDs/save format:** no.
**Branch:** `claude/project-thread-6n6iig`. Coordinator brief: moto 2026-12-17 item 2 (D585-D589).

## Goal
Close three deferred items from the Phase 5 ChatGPT audit (`DEFERRED.md`, "Phase 5 ChatGPT audit"): F03 (a backup
compatibility matrix checked by a test), F06 (card pack reinstall fast path), and the closeout reviewers' R7 re-check
for surprises.

## What changed
- **F06 (D585), `rpg/CardPackStore.kt`:** the reinstall fast path is taken only when `PictureLibrary.fileVerified`
  says the picture file here reads back whole with the card's bytes. A missing, damaged or cut-off file now goes through
  the normal path: the pack's own bytes are written again and a damaged file is set aside in quarantine, never
  deleted. Both paths judge the registration the same way, so a conflicting row refuses the pack. Before, the fast path
  trusted the row alone and treated `Registered.Conflict` as success.
  Test: `rpg/CardPackReinstallTest` (5). With the code change reverted, 4 of 5 fail; the 5th is the control.
- **R7 (D586), `rpg/SurpriseStaleRoundTest` (3):** drives both save orders of a round that read before an Undo, plus
  a redo with a round that read before it. It uses the phone's pure code (`RewardRound`, `Surprises`, `Ledger.guard`)
  and a real `HeroBook` for the read order.
  **Result: the R7 shape does not occur for log-based surprises.** A stale round can't pay an undone surprise
  again because the log is already in its day's `seen` set and is never rolled again. A redo replays the same
  surprise id (frozen roll) and `paidAfter` shields it from older readers. Nothing was fixed; the tests guard it.
  (Correction to the deferred note: a redo pays the same id again, not a new one.)
  With `protect` removed, the redo test fails.
- **F03 (D587), `backup/BackupSectionMatrixTest` (5):** one table of sections. For each section it records the first
  format that may carry it, whether an older file carrying it is refused, and what an older file restores to. For
  every format from 16 to `CURRENT` it checks:
  1. a hero that really played carries exactly its format's sections;
  2. the file passes the check and restores exactly with the real `RestoreEngine`, with newer sections empty or off;
  3. a newer strict section (cards 24, look key 25, packs 26, collections 29, PR #210 now merged) in an older file is
     refused for that section's reason;
  4. the unguarded rows (17-23) are documented and read as saved;
  5. the app of the format before refuses the file whole;
  6. every format up to `CURRENT` has its line (a new format fails until it is added).
  It stays green before and after #210 (format 29): the collections plant is by key, and that row only runs once
  `CURRENT` reaches 29.

| Section (since) | Strict? | An older file restores to |
|---|---|---|
| story `extras.story` (16; v2 27, v3 28) | read by version | no story |
| saved quests/raids/goals (17) | no | not switched yet |
| first wins/combos `winsFrom` (18) | no | off |
| vault (19) | no | empty vault |
| identity (20) | no | none |
| wardrobe (21) | no | starts again next round |
| encounters (22) | no | off |
| companions (23) | no | rollout again |
| card book (24) | yes | not rolled out yet |
| look key (25) | yes | no key (phone's kept key) |
| card packs `extras.packs` (26) | yes | phone's packs stay |
| collections (29, PR #210, merged) | yes | clock off |

## Evidence
- Local `./gradlew testDebugUnitTest` on 095fa34a: 2517 tests, 0 failures. After the review fixes, the two changed
  classes are green again (8/8). CI `Build APK` and the targeted run `[smoke-only:P5-14b]` on the head are the evidence
  of record (see the PR).
- Failing-first: F06 4/5 red without the fix; R7 redo test red without `protect`.

## Reviews (D110, LOW-RISK: one round)
Two fresh-context reviewers: **9.3 / 9.2**, ACCEPT WITH MINOR FOLLOW-UP. Fixes applied (no second round):
- Strict refusals now assert the section's own reason.
- `Row.older` is marked as documentation.
- The R7 test's KDoc now lists the three orders and the result.
Deferred (`DEFERRED.md`, "Phase 5 audit leftovers"):
- R7 for first wins, combos and expedition gifts, and with a sticker-returning roll.
- A test for a restore racing the reinstall fast path (the code is guarded by `registerIf`'s generation check).

After #210 merged (format 29), row 29 got its `present` check and hero step; full unit suite 2541 tests green locally.

## R1-R7
- R1: no restore or sync code changed; the matrix proves exact restores 16-28.
- R2: the F06 slow path uses `adoptBody` (staged, fsync, atomic move, quarantine) and the existing journal; rows that
  were there before are never in `created`.
- R3: no reward code changed; books balance in every order.
- R4: stricter (bytes verified, conflict refuses).
- R5: n/a.
- R6: synthetic data only.
- R7: see above.

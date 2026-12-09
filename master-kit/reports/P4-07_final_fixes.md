# P4-07 final verification fixes (external final verification 8.6 on Hobbies Test 280)

**Batch:** P4-07, RISKY (save format). **Gates:** G04 and G05 stay OPEN.
**Verification of `d3ac5ad` / Hobbies Test 280:** 8.6. Corrections 3 and 4 resolved, the hero-less v2 result is correct, and the owner phone test of 280 passed. Five bounded fixes were requested.
**Final code:** app `fd578fd` (unchanged since) = Hobbies Test 282; final commit `e184156` (only the emulator script and a debug hook) = **Hobbies Test 284**.

| # | Fix | Code | Tests (failing first) |
|---|---|---|---|
| 1 | Stale-round protection independent of the wall clock | `HeroBook` keeps a per-app-run order. Each reward round takes its own increasing `readTick()` before it reads the history. A paid surprise is stamped with the **paying round's read tick**, so what counts is whose history read came first. A round keeps surprises paid by rounds that read after it (`paidAfter`). Nothing is saved: after a restart no older round can be running. **Lifetime gold earned** now goes down only by the gold really taken back on Undo. | LedgerTest c01: A reads; the clock is set back 10 minutes; B pays; A resumes. Claim, gift, gold, stickers, day count and ledger all survive, also after a restart. A genuine Undo and redo still work. c02: the 292 case shows purchasing power **292** and lifetime gold earned **+292** (was +42). HeroBookTest v1: order without the wall clock; a round that read before an Undo and pays after it does not shield its surprise from the round that read after the Undo. |
| 2 | `replaceHero(false)` stops profile recovery | `SyncEngine.recoverOnline`: the hero is replaced inside the transaction, before the settings. If it can't be replaced (its reward records copy failed), the transaction rolls back. The settings are untouched, nothing is claimed or adopted, the result is `Failed` ("Nothing was changed; try again"), and a retry works. A failure after the hero swap pauses syncing for a recovery, and the backup from just before is kept. `HeroBook.replaceFromCloud` removes the mark if the hero write fails. | P407RecoveryTest v2 (test database). The online hero's fields are exactly the phone's. Injected copy failure gives an explicit failure; titles, sessions, settings, hero and sync state are unchanged; no ids are reserved; phone A is still the writer. The retry is Done. On the old code the same test returned "Done … hero included". |
| 3 | Reconcile paid ids before paying | `Ledger.reconcileClaims`: an id the ledger shows as paid (net once) but not claimed is claimed again and noted (`unclaimed:`). This runs at the start of `RewardRound.prepare` and `pay`, and on every write. No currency moves. | LedgerTest v3: start from C05's state (a paid loot drop with its claim lost); the first operation is a real reward round. Result: 0 extra gold, stickers or entries, the issue is visible, the summary shows "to check", and Undo/redo still work. On the old code the round paid it twice (40 instead of 20 gold). |
| 4 | Mark delete failure during a rollback to a byte-identical hero | `HeroBook.dropMark`: if deleting fails, the mark is overwritten with a void mark, and it no longer acts in this app run. Each save tries to remove it again. | HeroBookTest v4: rollback to a byte-identical hero with the delete failing. The phone's pending celebrations stay, the checkpoint origin is `update`, and this holds after a restart too. When both the delete and the overwrite fail, it still holds within the app run. h10 updated. |
| 5 | Settled 272 upgrade check | The emulator first lets Hobbies Test 272 settle its own hero (the file must read the same twice, 10 s apart, or a FAILED line is printed). After the update, `P402Expect.upgradeChanges` compares from the JSON alone: exact claims, every balance (gold, earned, shards, freezes, packs, home, perks, stickers), level, no new celebration and no ledger entry; nothing new may be delivered. **Negative control:** one reward minted on a copy (never saved) must be caught as `claims,balances,celebrations,entries`. The core before-update capture moved after the settle step. All earlier checks stay (independent checkpoint, +1/Undo, delivery counters, hero-less v2). | P402ExpectTest p407_aSettledUpgrade… (an unchanged hero passes; a minted reward and each single change are caught). Emulator checks: see below. |

## Evidence (executed)
- **Failing first** (new tests on the previous code `d3ac5ad`, through an API-only shim: wall-clock read time, no-op payment order):
  - Reward tests: **6 of 52 fail**: c01 "the claim stays", c02 "+42 instead of 292", v3 "40 instead of 20 gold", h10, v4 and v1 (v1 only because of the shim).
  - P407RecoveryTest on the old SyncEngine: **fails**, returning "Done … hero included".
  - Full record: `P4-07_final_failing_first.txt`.
- **Local runs on the final code:**
  - Reward tests: **68 OK**.
  - Sync database tests (P407RecoveryTest, SyncEngineDbTest, P406 closeout and rounds 2/3) on a throwaway local Postgres: **72 OK**.
- **CI unit tests:** `fd578fd` and `e184156`: **995 run, 0 failed** (83 classes).
  - On `588ad49`, CI caught one test: StableRewardsTest c05 re-migrated a "legacy" save that still carried the new ledger. Fix 3 then correctly refused to pay twice. The test now uses a ledger-free legacy save.
- **Targeted emulator + core set** (update over a settled Hobbies Test 272). Three runs:
  1. **Run 48385081613** on Hobbies Test 282, the final app code. The complete suite ran: **892 OK / 2 failed / 0 app crashes**. Both failures were the new fix-5 checks.
  2. **Run 48393266207** (diagnostic printout) showed the cause of those two failures. The extra reward was `level:13` (+975 XP book, 260 gold), which Hobbies Test 272 itself still owed. The script had copied 272's hero before 272's start-up reward round had finished. The app was right; the test was early. This run hit the script's 33-minute limit, so its later checks didn't run.
  3. **Run 48401588088** on Hobbies Test 284, after the fix: the settle step now waits for 272's start-up to finish (a hook answers only then). Result:
     - `SETTLED_UPGRADE_CHANGES=none`: exact claims, every balance, level 14→14, XP book unchanged, no entries, no new celebration, 0 new deliveries.
     - **Negative control caught** (`claims,balances,celebrations,entries`).
     - **870 OK / 0 failed.** This run also hit the 33-minute limit, so the last ~24 checks didn't run: the legacy Room migration, screens and the final summary lines. All of them passed in run 1, and no app code changed between the two runs; only the script and a debug hook did. Per D32, run 1 stays the evidence for those checks. The emulator was slower in runs 2 and 3, where the first hooks timed out; the 33-minute limit could be raised later (deferred).
- **Internal review (D110):**
  - **A 9.0 / B 9.2**, both ACCEPT WITH MINOR FOLLOW-UP; no blocker.
  - Follow-ups applied in `fd578fd`:
    - A-F1: the order uses the payer's read tick, not its payment time. An Undo racing the paying round is now taken back.
    - A-F2: the mark is removed when a cloud hero write fails.
    - B-F2: a failure after the hero swap pauses syncing for a recovery.
    - B-F1 / A-F4: the emulator settle step reports itself, and the core capture comes after it.
  - The rest is in DEFERRED.md.

## Residual risks (DEFERRED.md)
- **Restore mark:** if both the mark delete and its void overwrite fail, and the app restarts before the next save, the mark can act once. It is logged. The only effect is that old celebrations may go.
- **Undo window:** it still uses the wall clock (`now - gift.at`, 10 min). If no round runs within the window after a racing Undo, the surprise stays (pre-existing).
- **Recovery is not one atomic step:** the hero file and the settings store sit outside the database transaction. A failure after the hero swap now pauses syncing for a recovery.

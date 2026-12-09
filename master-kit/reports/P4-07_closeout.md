# P4-07 closeout: corrections 1–7 of the external review of Hobbies Test 277

**Batch:** P4-07, auditable reward ledger and legacy migration. **Risk:** RISKY (save format). **Gates:** G04 and G05 stay OPEN.
**External review of `b32681e` / Hobbies Test 277:** 7.8, CLOSEOUT REQUIRED. The owner phone test of 277 passed.
**Final code:** `d3ac5ad` = Hobbies Test 280. The app code is unchanged since `f2651f7`; the last commit only touches a test.
**Owner decision (card, 2026-12-09 18:01 UTC):** "Close it now" for the spend → Undo → redo gold loophole (correction 1, last part).

## What changed, by correction

| # | Correction | Code | Tests (failing first) |
|---|---|---|---|
| 1 | Stale reward snapshots can't take back a live surprise | `RpgStore.process` records `readAt` before it reads the history. `Surprises.revokeUndone` keeps any gift paid at or after `readAt`. With no read time given, the guard is off. Undo/redo still works. **Loophole:** when an Undo can't take back gold already spent, the missing part is remembered (`StableRewards.undoShort`, kept 2 days) and kept back off the redo, refund included (`SurpriseGift.held`). | LedgerTest c01: round A pauses after its read, round B pays, A resumes; claim, gift, gold, stickers, day count and ledger all survive a restart; a genuine Undo (with a real read time) and the redo still work. c02: spend → Undo with too little gold → redo. c09: 3 cycles × every rarity with duplicate refunds. |
| 2 | Writer handoff keeps the outgoing full ledger | `HeroBook.replaceFromCloud` first writes `hero-ledgers/hero-<seq>-<sha>.json` and reads it back for exact equality. The hero is replaced only if that works, also when the cloud fingerprint is unchanged. The cloud row stays ledger-free (`forCloud`). | HeroBookTest h01 (copy kept and equal, unchanged fingerprint), h02 (injected copy failure leaves the original hero untouched). |
| 3 | Legacy sticker cleanup | `HeroBook.load → cleanStickers`: a dry run first; if anything changes, the original hero is checkpointed, the trade is booked once (`fix:stickers:v1`), and the result is published only after the save is durable. On a write failure the original stays both in memory and on disk, and the next start retries. **Durability:** write to a temp file, `fsync`, atomic rename, then `fsync` of the folder (`HeroFile.syncDir`). A folder-flush error after a successful rename does not undo the save. | h03 (checkpoint, booked once, publish after save, write failure → disk and memory equal the original → restart → retry books once), h04 (rename then folder flush). |
| 4 | Recap prepare/close follow the write outcome | `RecapFlow` ports return Boolean. A failed payout round leaves the recap unopened (`prepare` → null). A failed reward removal leaves it unacknowledged. `addPerk` re-checks eligibility under the lock and reports success only when the save commits. In read-only mode (another phone writes) the recap can still be closed. | RecapOutcomeTest r01/r02 (the real RecapFlow over HeroBook with injected failures, then retry), h05, h06 (two quick taps can't spend one skill point twice), h07. |
| 5 | All three D139 invariants on every write; repeated ids; repeated fold | `Ledger.guard` re-checks balances (drift), "each id paid once" and "each paid id claimed". It records issues (`twice:`, `unclaimed:`, `nocheckpoint`, last 50) without giving currency to repair them. Repeated event ids are paid once. The fold repeats until ≤ 4,000 entries remain, and stops safely if it can't shrink. The summary shows "· N to check". | c03 (repeated id), c04 (balanced but duplicate), c05 (missing claim), c06 (one write of 5,200 entries → ≤ 4,000), c10 (no checkpoint: no hang). |
| 6 | DEF-20 only for a hero actually imported; D142 boundary | The restore mark (`at why hash`) is written **before** the hero, and only when the backup really contains a hero. It acts only on that exact hero (hash). A hero-less v1 restore or a rollback writes no mark. Mark write failure fails the import before the hero changes. Mark delete failure is logged; the hash stops it acting on a later hero. Current-phone and new (tagged or later) celebrations are kept. D142: "added already finished" = `finishedAt <= addedAt` (strict; the 60 s grace is removed). The connector's `add_item` uses one timestamp (repo only, not deployed, D85). | h08–h12, l19 (strict boundary), c07 (DEF-20 boundary), c08 (D142 standalone celebration), BackupRestoreTest (v1 → no import, v2 → import, rollback → no mark). |
| 7 | Stronger 272-upgrade and P4-02 settled checks | `P402Expect.independentCheckpoint` rebuilds the checkpoint from the JSON fields alone (own hash and XP formula). The emulator now checks independent balances, claims and hash, level, checkpoint origin and time (with or without a mark), zero unexpected payouts, new reward entries equal new claims, and every delivery of the seeded old celebration: 0 old and exactly 1 new, counted by a sequence number. The full-state comparisons and the +1/Undo checks stay. | P402ExpectTest p407_…, smoke.sh `led`/`p407`/`settled` checks. |

### Purchasing power (correction 1, spend → Undo → redo)
One surprise worth **292** in gold:
- **Before:** spend it, Undo with too little gold left, then redo. Purchasing power **542** (one surprise paid almost twice).
- **After:** purchasing power **292**, exactly one surprise.

Both reviewers extended this: reviewer A covered every rarity at 0/30/70/100 % spend over 4 cycles (exactly equal); reviewer B ran 20,000 random cases (worst excess 0, never under-paid, books always balance).

## Evidence (executed)
- **Failing first:** the 47 new tests were run against the old logic of 277, through a shim that keeps the old behaviour behind the new API. **17 of 47 fail** there (c02 shows 542 instead of 292). RecapOutcomeTest cannot compile against the old recap API. The round-2 fixes were also failing first: on `34cc41b`, **3 of 49 fail** (c09 "215 for one surprise of 105", c10 timeout, h07); all pass on `f2651f7`.
- **Unit tests (CI):** `f2651f7`: **990 run, 0 failed** (82 classes). `d3ac5ad` (test-only change): **990 run, 0 failed** (82 classes).
- **Targeted emulator + core set** (one run on `d3ac5ad` = Hobbies Test 280, update over Hobbies Test 272; run 48369645090): **888 OK / 1 failed**, 0 app crashes. Key values: unexpected payouts 0; old seeded celebration delivered 0 times, new one exactly 1; every P4-02 exact-restore check passed (failed 0).
  - **The 1 failure was a stale expectation, not app behaviour.** The check "the v2 restore starts the ledger with a restore checkpoint" expected `new:restore`, the run got `none`. The v2 fixture has no hero and the step deletes the hero file first. The log shows `heroClass` = hash of `null` and `SETTLED_MARK_BEFORE=none`. So nothing was imported, no mark was written and no hero (so no ledger) exists. That is exactly what correction 6 asks for; 277 wrongly marked hero-less restores.
  - The expectation is updated in `scripts/smoke.sh` (now checks no mark and no ledger, both values already observed in this run). Per D32, a change that touches no app code doesn't re-run the emulator; the owner can ask for a re-run.
- **Internal review (D110):**
  - Round 1: A 8.6 / B 8.8, both BLOCK. Findings: a fold loop that could hang on a damaged ledger; a duplicate-sticker refund leaking through the redo; a read-only recap that re-shows; weak smoke counters; a vacuous origin check.
  - All fixed. Round 2: **A 9.2 / B 9.3, ACCEPT WITH MINOR FOLLOW-UP.** No new data-loss, corruption, double-pay or restore risk.
  - The one test follow-up (a genuine Undo with a real read time) was applied in `d3ac5ad`. The rest are in DEFERRED.md.

## Residual risks (in DEFERRED.md, none touch money or save data)
- **A restore mark that stops matching.** If a later sticker clean-up changes the hero, the mark no longer matches and stops acting. Old celebrations may then show once more.
- **Read-only recap leftover.** A recap closed in read-only mode can show its boss or level moment once more, later, after this phone becomes the writer again.
- **Damaged ledger with no checkpoint.** It is never folded, and drift entries keep growing. Nothing is paid, and the "nocheckpoint" issue is visible.
- **Clock steps backwards.** The stale-round guard uses the wall clock; if it jumps back, a stale round can take back a surprise. The next round pays it again from the same frozen roll.
- **Test check gaps.** The `MARK_SEEN` check is printed but not asserted. `normalize` depends on the clock in a debug hook.
- **Information only.** `goldEarned` is undercounted; it is a statistic only. Marks written by 277 are ignored.
- **Connector change not deployed.** It needs the owner's deploy OK (D85).

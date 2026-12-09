# P4-07 Auditable reward ledger and legacy migration: design for owner approval

**Status:** APPROVED by the owner 2026-12-09 14:33 UTC (decision card, "Approve as proposed").

RISKY (gates G04 + G05, stage "ledger-vs-D20 and C05 reward taxonomy proposal"). Branch `claude/project-thread-i7e0fe` from integration `5890bfa` (P4-06 merged, PR #7). Kit prompt `prompts/P4-07.md` and 9 supporting kit files read through the Drive connector; every hash matches `v1.1/MANIFEST.tsv`. No reward rate, odds, cap or gear/home price changes in this batch (those need the G05 simulations of P4-14).

## 1. Read-only inventory (what exists today)
| Part | Where | How it works now |
|---|---|---|
| Hero file | `filesDir/rpg_state.json` (`RpgState`) | one JSON file, written whole (temp file + rename) under one lock; also in every backup and (minus pending moments) in the online hero row |
| Rewards from activity | `RewardRound.prepare` / `pay` | derived from history (D20); every reward has a stable id (`drop:<title>:<n>`, `kill:<title>[:r<run>]`, `chest:/crit:/lucky:<log>`, `quest…`, `questall:<day>`, `raid…`, `level:<n>`, `comp:freeze:b03a`); paid once: gold, gear pieces, freezes, sticker and the id in `claimed` change in the same file write |
| Stable inputs | `RpgState.stable` (D31, B03a–B21) | XP book per title (rate frozen), level floor (D30), quests, golden days, boss tiers/HP, surprise days and pity, runs and completion records |
| Shop and skills | `RpgStore.buyHome/buyPack/buyFreeze/addPerk` | change gold/home/stickers/freezes/perks directly; no record of what was spent when |
| Corrections | `Surprises.revokeUndone` | a surprise whose +1 is undone within minutes is taken back (claim removed; gold never below 0) |
| Other writers | `StickerMigration` (on load), restore (`replaceExact`), profile recovery (`replaceFromCloud`) | replace or adjust balances without a record |
| Recap rewards | `RecapRewards.split` (B17) | lists a boss's gold, gear and stickers in its Boss defeated recap |

**What is missing (the batch's job):** there is no record of *why* the balances are what they are. A bug, a bypassed path or a bad restore could change gold or stickers and nothing would notice. Also open: DEF-03 (no ledger), DEF-18 (duplicate-sticker refund missing from the recap's gold), DEF-19 (a title added already finished, e.g. through Claude, gets a Boss defeated recap), DEF-20 (after a restore, old untagged celebrations from the backup play again), DEF-26 (an audiobook replay at 1.5–2× speed can never reach the 90 % replay kill, because only real listening minutes count). One hardening found: the hero file write does not check that the rename succeeded, so a failed save could leave the screen ahead of the file.

## 2. The choice (D20 amendment)
| Option | What it means | Risk |
|---|---|---|
| A. Full ledger | rewards are *computed from* an event ledger; the derived engine is rewritten | very high: rewrites B03a–B21 reward logic, every earlier proof re-run, flood/loss risk |
| **B. Audit ledger on the existing engine (recommended)** | the engine stays (D20/D31), but every change to gold, gold earned, gear pieces, freezes, packs, home, perks and stickers is written as a ledger entry **in the same file write** as the change, starting from an exact legacy checkpoint; the books must always balance | low–medium: additive, no rule or rate changes |
| C. Defer the ledger | keep only claimed ids; fix DEF-18/19/20/26 | low, but the kit then requires a proven equivalent contract and replanning P4-11/P4-13/P4-14/P5-xx, which depend on entitlement records |

## 3. Proposed decisions (D139–D143)

**D139 D20 amended: audit ledger (option B).** Rewards stay derived from history with the stable inputs of D31 and paid once per stable id (`claimed`, rule 5). New: the hero file carries `ledger` (version 1): a **checkpoint** and an append-only list of **entries**. Each entry: `seq` (1, 2, 3 … per save, never reused), `ref` (the reward's existing stable id, or a derived D128 text id for other actions, e.g. `shop:home:3`, `shop:pack:12`, `shop:freeze:5`, `perk:SCHOLAR:2`, `undo:chest:<log>:1`, `fix:stickers:v1`), `cls` (class, D140), `at`, game day, rule version, the source (title, run, log) and the exact change (gold, gold earned, gear pieces, freezes, packs, home, perk ranks, sticker id ± count, refund). Invariants, checked in tests and on every save:
1. checkpoint + all entries = the hero's balances now, field by field (gold, gold earned, gear pieces, freezes bought, packs, home, perks, every sticker count);
2. a reward id is paid at most once net (paid − undone ∈ {0, 1});
3. every paid reward id is in `claimed` (the existing exactly-once guard stays the gate).
If a check ever fails (a bug, or a path that bypassed the ledger), the difference is booked as a visible `drift` entry with the reason and logged (redacted), so the books balance again and the error is countable; nothing is paid or taken away because of it. Tests require zero drift entries on every path.

**D140 Reward taxonomy v1 (C05, G05 stage 1).** Every current source gets a class; future classes are reserved with their C05 rules, not built:
| Class | Today's ids | Cap / eligibility (unchanged) | Correction |
|---|---|---|---|
| `encounter-loot` | `drop:<title>[:r<run>]:<n>` (every 10 %) | boss run progress | none (stays) |
| `encounter-victory` | `kill:<title>[:r<run>]` | finish, or replay ≥ 90 % (D68) | wrong completion keeps the paid kill; the same run never pays twice |
| `quest` / `raid` | `quest…`, `questall:<day>`, `raid…` | persisted day/week sets (D31) | none |
| `surprise` | `chest:`, `crit:`, `lucky:<log>` | max 3 per game day incl. pity (D31/D33) | Undo within minutes → `undo` entry linked to the original; redo reuses the frozen roll |
| `level` | `level:<n>` | level floor (D30) | never taken back |
| `compensation` | `comp:freeze:b03a`, `fix:stickers:v1` | once per save history (D29) | — |
| `spend` | `shop:home/pack/freeze…`, `perk:…` | owner action, confirmed | none (no refund path today) |
| reserved | combo, milestone cards, manga checkpoints, companion, fitness, prayer, craft | C05 rows, each needs its own gate | — |
Base XP stays in the XP book (D31) and is not a currency entry; the checkpoint records XP, level and the highest level, and each level-up is an entry. Provider counts, metadata edits, opening the app, AI text and viewing/reveal never create an entry. Imported history: today's rule (a title added already finished pays its boss loot) is kept unchanged and listed for the P4-14 economy review, not changed here.

**D141 Where the ledger lives, migration and compatibility.**
- Inside the hero file, so the change and its entry are one atomic write (no second store to get out of step). The file write now checks the rename and fails closed: on a failed save nothing is shown, nothing is claimed, and the next round pays the same ids with the same frozen rolls.
- **Migration = checkpoint, nothing else.** The first save after the update (or after restoring a backup or recovering the profile without a ledger) writes a checkpoint with the exact balances, claims count + hash, XP, level and highest level, and why (`update`, `restore`, `recovery`). No balance, claim, XP or level changes; repeating it does nothing (idempotent). Unknown history stays unknown: no invented dates or acquisitions.
- **Phone only.** The ledger is left out of the online hero row (rule 6: one writer; keeps the row small and private) and out of the upload fingerprint. A recovery from the online profile starts a new checkpoint. Web and Claude are unchanged (no wire change).
- **Backups carry it exactly.** Backup format 13: an older app refuses the file ("made by a newer version") instead of silently dropping the ledger. Format 1–12 files still restore exactly (their seal unchanged); they get a `restore` checkpoint.
- **Size.** Entries above 4,000 are folded oldest-first (1,000 at a time) into the checkpoint: the totals, the count, the first/last `seq` and a SHA-256 of the folded entries are kept, so the books still balance and continuity is checkable.

**D142 Recap fixes (DEF-18, DEF-19, DEF-20).**
- DEF-18: the Boss defeated recap's gold line includes the duplicate-sticker refund of those rewards (read from the ledger entries), so it matches what the hero got.
- DEF-19: a title whose finish date is not after the moment it was added (added already finished, e.g. through Claude or the web) gets no Boss defeated recap; it is recorded quietly. Rewards unchanged (D140).
- DEF-20: an exact restore (backup or profile recovery) keeps every reward field exactly, but clears the *untagged* celebration queue that came with the old file (old level-ups, kills, stickers), so they don't play again; tagged recap rewards keep their B17 rules.

**D143 Audiobook replay at high speed (DEF-26).** For an audiobook with a known length, a replay run's progress = how far the book position moved in that run, counted only up to **2× the real listening minutes logged in that run** (a 2× player speed limit), so a typed "listened to the end" can't farm the kill, but listening at 1.25–2× and correcting the position reaches the 90 % kill. Real minutes still drive XP (unchanged). Other title types unchanged.

## 4. What changes (bounded)
- Phone: new `rpg/Ledger.kt` (pure: checkpoint, post, audit, fold); `RewardRound.pay`, `Surprises.revokeUndone`, shop/perk, `StickerMigration` and restore/recovery write entries; `RpgStore.write` fails closed; `RecapRewards` refund; `CompletionRules.reconcile` backfill rule; `Runs` audiobook rule; one read-only line in Settings › Backup & recovery ("Reward records: N · books balance") for the phone test; debug-only test hook `test_p407`.
- Backup: format 13 (`BackupFormat.CURRENT`), seal of older files unchanged.
- No Room change, no server/web/connector change, no wire change, no rates.

## 5. Proof plan (failing-first where a behaviour changes)
Unit (JVM, pure code): legacy fixtures (`LegacyHeroFixture`, pre-kit, B21/P4-06 heroes) — full before/after snapshot equality of every hero field and the derived hero (level, XP, stats, gear); checkpoint idempotent; duplicate retry (same round twice, process restart = same ids, same rolls); Undo/redo of a surprise (revoked entry + reused roll, no second net payment); overlapping events in one round (drop + kill + level + quest + surprise on one log, surprise cap reached); failed save (write throws → no claim, same payout next round); old claim and late sync (a log arriving days later pays only what is not claimed, with today's rules); exact restore (format 13 round trip, format 12 → `restore` checkpoint); older-app refusal (format 13 refused by a format-12 reader); no reward flood (migration on a large legacy save pays nothing); wrong completion and "Not finished yet"; replay kill stable; DEF-18/19/20/26 failing-first; fold keeps balance; drift detection; property test: random action sequences keep invariants 1–3.
Emulator (targeted, RISKY, on the final code, with the core set: install, update over Hobbies Test 272 with a populated hero, startup, +1, backup/restore round trip): checkpoint equality after the update, +1 → entry, shop spend → entry, Undo of a surprise, backup → restore exact (ledger equal), format-12 restore → `restore` checkpoint, zero drift.
Phone (owner, short): update over 272, check the hero's level, gold and stickers are unchanged, do a +1 and a backup/restore, see "books balance".

## 6. Risks
| Risk | Guard |
|---|---|
| A path changes balances without an entry | drift entry + test on every path; property test |
| Hero file grows | fold at 4,000 entries; phone-only |
| Migration changes the hero | checkpoint only; equality tests on legacy fixtures |
| Older app drops the ledger | backup format 13 refusal; cloud row has no ledger |
| Gate overreach | G05 stays OPEN: taxonomy v1 approved for the ledger only; rates, caps, crafting, packs, milestone cards remain P4-14/P5 work |

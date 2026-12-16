# Phase 5 summary for the ChatGPT phase-end audit (DRAFT)

**Status:** DRAFT written 2026-12-16 while Phase 5 is still finishing; **refreshed 2026-12-16 09:40 UTC on `integration` `8833982`** (P5-15 prep, `reports/P5-15_prep.md`).
Every line marked **[REFRESH]** must be updated after the last Phase 5 merges, before the pack goes to ChatGPT
(the checklist is in §8). Paper only: authorizes nothing (no batch, gate closure, spending or release).

Phase 5 = "Hero, rewards and collectibles": P5-01 … P5-15 plus the in-app picture route P5-PIC (Master Kit v1.1).
Phase 4 was signed off on 2026-12-14 18:24 UTC (ChatGPT Phase 4 audit 8.4, conditions closed by P4-SAFE #49).

## 1. Batches

| Batch | What it delivered | Risk | Save format | Reviews (internal final; ChatGPT first → closeout) | PR (merged, UTC) | Report |
|---|---|---|---|---|---|---|
| P5-01 | Story canon + media spoiler rails (D170–D174) | RISKY | 16 | 9.1 / 9.2 → ChatGPT 8.8 → closeout verified 9.3; phone test Hobbies Test 441 | #51 (12-14 21:45) | `P5-01.md` |
| P5-02a | Next reward bar on Hero (D178) | LOW | — | 9.4 / 9.2 | #45 (12-14 06:45, before the P4 sign-off) | `P5-02a.md` |
| P5-02c | Local game master, display only (D181) | LOW | — | 9.3 | #53 (12-14 22:43) | `P5-02c.md` |
| P5-02b | Saved daily quests / weekly raid, personal goals, folded-ledger id set (P4 audit item 7) (D182/D183) | RISKY | 17 | 9.3 / 9.3 → ChatGPT 8.5 → closeout 9.3; phone test 450 | #54 (12-15 00:02) | `P5-02b.md` |
| P5-02b numbers | Sized quests, busy day, sized raid, goal pay (D291 "Balanced") | LOW | — | ChatGPT 8.0 → closeout 9.3 / 9.2 | #64 (12-15 09:25) | `P5-02b-numbers.md` |
| P5-03a | First win, quiet combo, streak tiers 3/7/30, pay off at ship (D184–D186, D291) | RISKY | 18 | ChatGPT 8.2 → closeout 9.3 / 9.0; phone OK 470 | #62 (12-15 09:54) | `P5-03a.md` |
| P5-03b | Reward vault (car / bedtime rewards wait; night stash + big moments moved in once) (D187–D189) | RISKY | 19 | ChatGPT 8.6 → closeout 9.1 / 9.0 | #73 (12-15 11:45) | `P5-03b.md` |
| P5-04a | Universal hero creator: identity record, append-only versions, mock pictures (D191–D195, D316) | RISKY | 20 | ChatGPT 7.2 → closeout 9.2 / 9.2 | #77 (12-15 13:12) | `P5-04a.md` |
| P5-04b | Paid hero pictures by the lab route + pack import (D196 EUR 5 envelope, D197 look, D317, D318 cut-outs) | RISKY | — | ChatGPT 8.0 → closeout 9.1 / 9.4 | #82 (12-15 15:42); lab #81/#83 | `P5-04b.md` |
| P5-05a | Wardrobe: owned tiers, worn looks, home Undo, evolution looks, auras (D200–D203, D320) | RISKY | 21 | ChatGPT 7.5 → closeout 9.1 / 9.3 | #87 (12-15 17:51) | `P5-05a.md` |
| P5-PICa | In-app picture route, code + mock only, nothing deployed or spent (D300–D306) | RISKY | — | 9.3 / 9.0 → ChatGPT 7.4 → closeout 9.0 / 9.3 | #88 (12-15 19:19, owner-merged) | `P5-PICa.md` |
| P5-06a | Encounters per title, catch-up wins, new-season fights, shipped switched off (D205–D208, D321) | RISKY | 22 | ChatGPT 7.6 → closeout 9.2 / 9.3 | #90 (12-15 19:50) | `P5-06a.md` |
| P5-06b | Boss fights switched on; catch-up win pays like a boss kill (D209, D323) | RISKY-lite | — (22) | ChatGPT 8.2 → closeout 9.2 / 9.4 | #91 (12-15 21:49) | `P5-06b.md` |
| P5-07a | Boss on Home, boss overview, stage gallery, display only (D213, D214, D324) | LOW | — | 9.1 / 9.2 | #92 (12-15 20:58) | `P5-07a.md` |
| P5-08p | Companion rig proof (Hobbies Test only) + painted pieces lab run (D313, EUR ≤ 2) | LOW | — | 9.3 / 9.2 | #66, #76 | `P5-08p.md` |
| P5-08a | Real companions: one per title, forms, renames, clips (D215–D217, D222, D322) | RISKY | 23 | 8.7/8.6 → 9.3/9.1 → ChatGPT 7.8 → closeout 9.4 / 9.4 | #93 (12-15 23:01) | `P5-08a.md` |
| P5-11 | Card migration, ownership, milestone entitlements (grants shipped off) (D225–D228, D335–D337) | RISKY | 24 | 9.0 / 9.1 → fixes 9.3 → ChatGPT 7.8 → closeout 9.3 / 9.1 | #99 (12-16 01:36) | `P5-11.md` |
| D338 | Milestone cards switched on (owner numbers card "Rule A: up to Epic", G05/G19) | RISKY | — (24) | 8.5 / 8.5 → fixes → ChatGPT 8.2 → closeout 9.1 / 9.2 | #135 (12-16 08:24) | `P5-11.md` §D338 |
| P5-09+10 | Companion lifecycle, memorial, expeditions (D218/D219, D224, D325) | LOW (D144) + ChatGPT (save content, ids) | — (23 content) | 9.1 / 9.2 → ChatGPT 7.8 → closeout 9.3 / 9.3 | #110 (12-16 04:43) | `P5-09-10.md` |
| P5-14 sim | Crafting / duplicate protection / milestone-card numbers (test code only) | LOW | — | 9.2 / 9.3 | #116 (12-16 02:01); files dropped by the #136 merge, restored in PR #144 | — |
| P5-12+13 | Card book: collections, gold frames (D232), cabinet, spoilers, card history (D346) | LOW (display fields only) | — | 9.1 / 8.6 → fixes verified | #136 (12-16 02:53) | `P5-12-13.md` |
| P5-PAID prep | Paid picture packs: `paid-pack.py`, `PaidPack` reader, Hobbies Test preview (D375); D376 paid pictures stay private | LOW | — | 9.3 / 9.3 | #134, #141 (12-16) | `P5-PAID_prep.md` |
| Bug Check dry run | Early P7-12 dry run fixes (D380, D381); backup-path PR reclassified RISKY (D382) | LOW + RISKY | — | 9.2 / 9.3; #133 ChatGPT 8.8 → closeout 9.3 / 9.3 | #132, #133 (12-16) | `BUGCHECK_dryrun_2026-12-16.md` |
| Sign-in link fix | Sign-in link taken only when this phone asked for it (D340; P7-09 pre-audit S-1, details private) | LOW | — | 9.3 / 9.2 | #111 (12-16 04:21) | `DECISIONS` D340 |
| **[REFRESH]** paid picture import | P5-05b / P5-07b / P5-08b art as private packs + wardrobe look key (P5-05a F05) (D385–D387) | RISKY | 25 | 9.1 / 9.0 → 9.3 / 9.3; ChatGPT pending | #137 OPEN | `P5-PAID_import.md` |
| **[REFRESH]** P5-14 | Crafting and fair completion (D405; ledger ids `craft:<n>`) | LOW + ChatGPT (ids) | — | 9.2 / 9.2; ChatGPT pending | #144 OPEN | `P5-14.md` |
| **[REFRESH]** P5-14b | Secure versioned content packs (G20 rules A, sample pack) | RISKY | ? | not started | — | `P5-14b_design.md` |
| **[REFRESH]** P5-PICb | Deploy, Neon upgrade, route approval, rehearsal (own cards; owner decides at sign-off whether it stays in Phase 5) | RISKY | — | not started | — | — |
| **[REFRESH]** P5-15 | Phase polish + progression acceptance, full run in six shards (D435), owner evening session (D239) | LOW | — | prep done (`P5-15_prep.md`) | — | `P5-15_plan.md` |

Also on `integration` but **not Phase 5 scope** (Hobbies Test-only proofs and early Phase 7 work; diff parts G and F):
P6-01p/P6-04p #126, P6-02p #109, P6-05p #115, P6-06p #139, P6-07p #122, P6-10p #103, P7-02p #124, P6-11s #140,
P7-03 #138, P7-05a2/a3/c #125/#130 (web), P7-09a #123 (save-free hardening), test-gap tests #131, hotspot refactor (#143, pending).

Observation for the auditor: every RISKY batch's first ChatGPT review asked for a closeout (first scores 7.2–8.8);
the D319 recurring-findings checklist (R1–R6) was added on 2026-12-15 because the same kinds of findings kept coming back.

## 2. Save format history in Phase 5 (16 → 24, 25 pending)

Each step: a format-N−1 app refuses the new file (fail closed) instead of silently dropping the new field; v1…N−1 files
still restore exactly and mean "off / empty"; every activation stamps a `…From` time only after a checked safety copy.

| Format | Batch | New in the hero / backup |
|---|---|---|
| 16 | P5-01 | `extras.story` (story canon, owed/unlocked chapters, frontiers, `storyFrom`) |
| 17 | P5-02b | `stable.assign` / `raids`, `questsFrom` / `raidsFrom`, `goals` (`goal_<32 hex>`), quest/raid floors, ledger `foldedIds` |
| 18 | P5-03a | `stable.winsFrom`, per-day moments/wins, gift `log` / `need`, `winsFloor`, `undoShort` |
| 19 | P5-03b | `vault` (lines `vault:<rewardId>` etc., state, visibility, folded count) |
| 20 | P5-04a | `identity` (`hid_` id, append-only versions, picture ids + SHA-256, `shown`) |
| 21 | P5-05a | `wardrobe` (tiers, worn pointers, looks `wlk_<32 hex>`, home Undo, auras); fitness looks only in the private box |
| 22 | P5-06a | `stable.encounters` (`enc:<item>[:r<k>]:s<ord>`), `encountersFrom` |
| 23 | P5-08a | `stable.companions` (`cmp:<item>`, forms `cfm:<item>:<form>`), `companionsFrom`, `giftsFrom` |
| 24 | P5-11 (#99) | `cards` (card book, acquisitions, `ent:card:…` entitlements, derived `crd_` cards, milestone stamp off) |
| 25 **[REFRESH]** | paid picture import (PR #137) | wardrobe look key (`wardrobe-keys.json` write-ahead, then in the save), imported paid picture records |
| ? **[REFRESH]** | P5-14b | content packs |

## 3. Decisions taken in Phase 5

Full rows in `master-kit/DECISIONS.md` (search the D-number).

- **Designs and owner cards:** D170–D174 (P5-01), D177–D183 (P5-02), D184–D190 (P5-03), D191–D197 (P5-04),
  D200–D209 (P5-05/06), D210–D239 (P5-07 … P5-15 plan-ahead designs, incl. D213, D214, D221, D223, D231, D233, D237),
  D291 (quest numbers), D300–D309 (P5-PIC), D313–D314 (companion lab envelope, epic evolutions), D316–D318
  (P5-04a picks, P5-04b, figures are cut-outs), D320–D325 (build picks P5-05a, P5-06a, P5-08a, P5-06b, P5-07a, P5-09+10),
  D330–D332 (paid picture envelopes).
- **Process (owner):** D198 hands-off builds and auto-merge, D199 more speed, D290 → D310 every PR into `integration`
  auto-merges at green checks + reviewers ≥ 9.0 (+ ChatGPT line for RISKY/save work), D311 threads fix their own PR
  conflicts, D312 behind-but-separate PRs, D319 recurring-findings checklist R1–R6.
- **Numbering clash resolved:** D332 = boss-damage style / repaint envelope (#121); P5-11's build picks were renumbered D335–D337 before #99 merged. Same pattern later: the paid import's picks were renumbered D385–D387 (D382 = PR #133); PR #137's body still says D382–D384 **[REFRESH]**.
  open P5-11 PR #99 records its build picks as D332–D334. One of them must be renumbered when #99 merges.

## 4. Money (G07)

Envelopes approved in Phase 5: D196 (hero pictures, EUR 5, 24 pictures; 10 used), D313 (companion pieces, EUR ≤ 2),
D204 / D330 / D331 / D332 (wardrobe, boss stages, companion forms, boss repaint; lab pictures made, imported as private packs by PR #137, D375/D376) **[REFRESH]** with the final journal totals.
All spending goes through the financial journal (C02); the in-app route (P5-PICa) is code + mock only, nothing deployed.
The provider account has an enforced hard monthly limit (owner, 2026-12-14).

## 5. Deferred register

About **115 entries** in the Phase 5 sections of `master-kit/DEFERRED.md` at `9e089fe` (recount at phase end **[REFRESH]**) (largest: P5-02b 16,
P5-05a 13, P5-03b 11, P5-08a 10). Each says the batch that must take it (e.g. P5-PICb, P5-08b, P5-09, P5-15, P7-09).
Musts flagged in the register: P5-PICb exchange-rate refresh before any paid run; P5-08b `forReplace` for paid picture ids
before any `asset` is written; P5-11 milestone switch-on prerequisites (frozen denominator per run).

## 6. Evidence

- Per batch: unit tests green on the final commit (CI `Build APK`), a targeted emulator run (rule 22) green on the head,
  and for RISKY batches the ChatGPT closeout verification (scores above). Run ids and Hobbies Test numbers are in each report.
- Unit tests: 1,976 green after the Bug Check closeout (#133), 2,017 on the P5-14 head **[REFRESH]** final count; 24 new test files in Phase 5 (list in the diff pack INDEX).
- **[REFRESH]** Phase-end full sharded emulator run (P5-15, `[smoke]` as **six** shards on one commit, D435): not yet run; procedure in `P5-15_prep.md` §2.
- **[REFRESH]** Owner evening phone session for Phase 5 (P5-15 §4): not yet done.

## 7. Open gates and producers waiting for consumers

Gates touched in Phase 5 stay OPEN until evidence + owner approval: G05, G06, G07, G10, G11, G14–G20.
Producer-only items (built now, consumed in Phase 6): vault → P6-03 cinematic reveal; story owed chapters → P6-01;
companion memorial → P6-07 sanctuary. **[REFRESH]** with P5-15's C06 seam list.

## 8. Refresh checklist (before sending the pack)

1. Fill the **[REFRESH]** rows in §1–§7 from `EXECUTION_ORDER.md`, the batch reports and `DEFERRED.md`.
2. Re-run the diff generator (project files `p5-audit/make_pack.py`; groups A–G since 2026-12-16) on the final `integration` head.
3. Copy the final `CHATGPT_HANDOVER.md` and `DEFERRED.md` into the pack.
4. Put the full-run id and P5-15 report into §6.
5. Re-check that no private wording, real routine or save content is in any pack file (rule 16).

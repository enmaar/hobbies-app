# Phase 5 summary for the ChatGPT phase-end audit (DRAFT)

**Status:** FINAL for the audit, refreshed 2026-12-16 ~20:15 UTC by P5-15 (D438) after the last Phase 5 merge (P5-14b #173,
16:23 UTC), on the P5-15 branch head (integration + the P5-15 fixes, `reports/P5-15.md`). Paper only: authorizes nothing (no batch, gate closure, spending or release).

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
| paid picture import | P5-05b / P5-07b / P5-08b art as private packs + wardrobe look key (P5-05a F05) (D385–D387) | RISKY | 25 | 9.3 / 9.3 → ChatGPT 7.7 → closeout 9.2 / 9.2 | #137 (12-16 13:48) | `P5-PAID_import.md` |
| P5-14 | Crafting and fair completion (D405; ledger ids `craft:<n>:<nonce>`) | LOW + ChatGPT (ids) | — | 9.2 / 9.2 → ChatGPT 7.5 → closeout 9.3 / 9.3 | #144 (12-16 12:19) | `P5-14.md` |
| P5-14b | Card packs: secure versioned content packs (G20 rules A, sample pack) (D475–D479) | RISKY | 26 | 9.2 / 9.2 → ChatGPT 7.8 → closeout 9.2 / 9.0 | #173 (12-16 16:23) | `P5-14b.md` |
| P5-PICb1 | Journal FX refresh, sized route, paid adapter, gateway deployed **switched off** (D525–D528) | RISKY | — | 9.3 / 9.3 → ChatGPT 7.6 → closeout 9.2 / 9.2 | #178 (12-16 14:39, owner-merged) | `P5-PICb1.md` |
| P5-PICb rehearsal | The EUR 0.50 paid rehearsal (D527) | — | — | **not run yet** (owner decides at sign-off whether it belongs to Phase 5) | lab #180 | — |
| P5-15 | Phase end: full run in six shards (D435), full-run test fixes + a start-up crash fix from P6-03 (D438) | LOW | — | 9.5 / 9.6, 9.2 / 9.2, 9.2 / 9.3 | PR (after this audit) | `P5-15.md` |

Also on `integration` but **not Phase 5 scope** (Hobbies Test-only proofs and early Phase 7 work; diff parts G and F):
P6-01p/P6-04p #126, P6-02p #109, P6-05p #115, P6-06p #139, P6-07p #122, P6-10p #103, P7-02p #124, P6-11s #140,
P7-03 #138, P7-05a2/a3/c #125/#130 (web), P7-09a #123 (save-free hardening), test-gap tests #131, hotspot refactor (#143, pending).

Observation for the auditor: every RISKY batch's first ChatGPT review asked for a closeout (first scores 7.2–8.8);
the D319 recurring-findings checklist (R1–R6) was added on 2026-12-15 because the same kinds of findings kept coming back.

## 2. Save format history in Phase 5 (16 → 26)

(Format 27 = P6-01a turn 2, Phase 6, merged on 2026-12-16 after the Phase 5 end; not part of this audit.)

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
| 25 | paid picture import (PR #137) | wardrobe look key (`wardrobe-keys.json` write-ahead, then in the save), imported paid picture records |
| 26 | P5-14b (PR #173) | card packs (`extras.packs`: registry, journal, pictures `pack.<ns>.<id>`) |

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
- **Numbering clash resolved:** D332 = boss-damage style / repaint envelope (#121); P5-11's build picks were renumbered D335–D337 before #99 merged. Same pattern later: the paid import's picks were renumbered D385–D387 (D382 = PR #133); PR #137's body still said D382–D384 (DECISIONS is right). P5-15's commits say "D437" for work recorded as D438 (D437 = PR #163).
  open P5-11 PR #99 records its build picks as D332–D334. One of them must be renumbered when #99 merges.

## 4. Money (G07)

Envelopes approved in Phase 5: D196 (hero pictures, EUR 5, 24 pictures; 10 used), D313 (companion pieces, EUR ≤ 2),
D204 / D330 / D331 / D332 (wardrobe, boss stages, companion forms, boss repaint; lab pictures made, imported as private packs by PR #137, D375/D376). Totals per envelope are in the journal and each batch report (`P5-04b.md`, `P5-PAID_prep.md`); the in-app route (P5-PICb1) is deployed switched off and has spent nothing; the D527 EUR 0.50 rehearsal has not run.
All spending goes through the financial journal (C02); the in-app route (P5-PICa) is code + mock only, nothing deployed.
The provider account has an enforced hard monthly limit (owner, 2026-12-14).

## 5. Deferred register

About **160 entries** in the Phase 5 sections of `master-kit/DEFERRED.md` at the phase end (incl. the new "P5-15" section) (largest: P5-02b 16,
P5-05a 13, P5-03b 11, P5-08a 10). Each says the batch that must take it (e.g. P5-PICb, P5-08b, P5-09, P5-15, P7-09).
Musts flagged in the register: P5-PICb exchange-rate refresh before any paid run; P5-08b `forReplace` for paid picture ids
before any `asset` is written; P5-11 milestone switch-on prerequisites (frozen denominator per run).

## 6. Evidence

- Per batch: unit tests green on the final commit (CI `Build APK`), a targeted emulator run (rule 22) green on the head,
  and for RISKY batches the ChatGPT closeout verification (scores above). Run ids and Hobbies Test numbers are in each report.
- Unit tests: 2,252 green at the last Phase 5 merge (#173); 2,345 on the final P5-15 head (with later Phase 6 merges); 24 new test files in Phase 5 (list in the diff pack INDEX).
- Phase-end full sharded emulator run (P5-15, six shards, D435): four tries, see `P5-15.md` §1. Final full run: run 49913125981 on `50ff4669` (corrected candidate after the Phase 5 audit closeout): six of six shards green (shards 4 and 5 on attempt 2, after the emulator's launcher hung on attempt 1), 1,304 device checks ok, 0 failed, 0 app crashes; Build APK run 49913125968 green with 2,464 unit tests (0 failed); the first full run since 12-14 found test checks that only failed after other sections (all fixed, test-only) and one real start-up crash introduced by P6-03 #148 (fixed, D438).
- Owner phone session for Phase 5: optional since D310; not done at the time of the audit (`P5-15.md` §3).

## 7. Open gates and producers waiting for consumers

Gates touched in Phase 5 stay OPEN until evidence + owner approval: G05, G06, G07, G10, G11, G14–G20.
Producer-only items (built now, consumed in Phase 6): vault → P6-03 cinematic reveal; story owed chapters → P6-01;
companion memorial → P6-07 sanctuary; milestone spoiler covers → P6-08. P6-03 #148 (reveal) is integrated and is the vault's first consumer.

## 8. Refresh

Done 2026-12-16 by P5-15 (D438): rows filled, diff pack rebuilt on the final P5-15 head, handover and DEFERRED copied into
the pack, every pack file privacy-checked (rule 16).

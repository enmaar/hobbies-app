# Phase 6 summary for the ChatGPT phase-end audit

**Status:** refreshed 2026-12-19 by P6-12b on `integration` `632cc27b` (after every Phase 6 build merged; the Phase 6 app
code is final). Paper only: authorizes nothing.

Phase 6 = "Story, world and museum": P6-01 … P6-12 (Master Kit v1.1). Phase 5 sign-off: P5-15 (2026-12-16), ChatGPT
Phase 5 audit 8.5 → closeout → 9.5 accepted; Phase 5 pack commit `b0466a69`.

Note: early Phase 7 work runs in parallel on the same `integration` branch (P7-04 hero sync, P7-05 web, P7-08 history
import with Room v8 + backup format 33, P7-09 security pass). It is in the diff pack (groups A, E, F, G) but is NOT
Phase 6 scope: a Phase 7 audit covers it.

## 1. Batches

| Batch | What it delivered | Risk | Save format | Reviews (internal; ChatGPT → closeout) | PR (merged, UTC) | Report |
|---|---|---|---|---|---|---|
| P6-01p / P6-04p | Story engine + characters/memories proofs (Hobbies Test only) | LOW | — | see report | #126 | `P6-01p.md`, `P6-04p.md` |
| P6-02p | Cinematic scenes, reveal and readers proof (Hobbies Test only) | LOW | — | see report | #109 | `P6-02p.md` |
| P6-05p / P6-06p / P6-07p | Village look (D258 = A), regions, sanctuary/memorial/expedition grounds proofs | LOW | — | see reports | #115, #139, #122 | `P6-05p.md`, `P6-06p.md`, `P6-07p.md` |
| P6-08p | Museum proof (trophy room, journal, collections, monuments) | LOW | — | see report | #102 | `P6-08p.md` |
| P6-10p | Year in review proof (read only) | LOW | — | 9.2 / 9.1 | #103 | `P6-10p.md` |
| P6-11s / P6-11a | Prestige simulation; save-free ranks display (D269 = A, D450/D451) | LOW | — | 9.3 (after fixes); see report | #140, #150 | `P6-11s_report.md`, `P6-11a_report.md` |
| P6-09s | Collection gold simulation (D430 = 150/300/500 gold per set) | LOW | — | 9.2 / 9.1 | #157 | `P6-09s_report.md` |
| P6-01a turn 1 | Story engine core (save-free, D445/D446) | LOW | — | 9.1 / 9.2 | #153 (12-16 12:33) | `P6-01a.md` |
| P6-03 + P6-02b | Celebration reveal for the vault + story readers (D251 vertical scroll) | LOW | — | 9.2 / 9.1 | #148 (12-16 17:48) | `P6-03.md`, `P6-02b.md` |
| P6-04a talk | Local character talk on Hero, switch (D400/D401) | LOW | — | 9.1 / 9.2 | #151 (12-16 13:15) | `P6-04a_talk.md` |
| P6-10 | Year in review (yearly goals, share card D268, Welcome back) | LOW | — | 9.3 / 9.3 | #152 (12-16 14:21) | `P6-10.md` |
| P6-08 | Museum, journal, galleries, codex, collection progress (save-free, D440–D444) | LOW | — | 9.2 / 9.2 | #155 (12-16 22:54) | `P6-08.md` |
| P6-01a turn 2 | Story engine writes in the save chain (story v2) | RISKY | 27 | 9.2 / 9.2; ChatGPT 8.2 → F01–F05 → 9.3 | #189 (12-16 19:14) | `P6-01a_turn2.md` |
| P6-04a save part | Character memories (story v3) | RISKY | 28 | 9.2 / 9.4; ChatGPT 7.5 → F01–F06 → 9.4 | #198 (12-16 22:21) | `P6-04a_memories.md` |
| P6-08+09 save part | Collection rewards, marks, titles, opt-out, D430 gold | RISKY | 29 | 9.3 / 9.3; ChatGPT 7.8 → F01–F06 → 9.3 / 9.3 | #210 (12-17 00:48) | `P6-09.md` |
| P6-01b safety | Story-writer try limit outside every backup, orphan requests closed (D595–D598) | LOW | — | 9.2 / 9.3 | #219 (12-17 02:21) | `P6-01b_safety.md` |
| Media cards B / A / C1 / C2 / C3a (Phase 6 add-on, D535–D684) | Media-specific card shelves, saved media cards, mock card lists, AI-drafted lists (switched off / mock routes) | A, C2 RISKY | 30 (A), 31 (C2) | A 9.0 / 9.2, ChatGPT 7.6 → F01–F10 → 9.2; C2 9.3 / 9.3, ChatGPT 8.4 → F01–F06 → 9.3 | #209, #223, #225, #227, #228 | `MEDIA_CARDS_*.md` |
| P6-05 | Living world: village map + walking village from the save (Hobbies Test only until G06/G22) | LOW | — | 9.3 / 9.2 | #149 (12-18 13:26) | `P6-05.md` |
| P6-06+07 | Regions, sanctuary, memorial, expedition grounds views (Hobbies Test only) + switch-on prep (D670–D672) | LOW | — | 9.2 / 9.2; prep 9.3 / 9.3 | #229, #231 | `P6-06-07.md`, `P6-06-07_switch-on-prep.md` |
| P6-11b | Opt-in ascension marks, Undo, rank titles, monuments | RISKY | 32 | 9.2 / 9.1; ChatGPT 8.3 → F01–F03 → 9.3 (F04/F05 deferred) | #232 (12-18 15:17) | `P6-11b_report.md` |
| P6-01b | Paid story writer, built switched off (mock route only; D695–D699, D704) | LOW (money code, owner-merged) | — | 9.2 / 9.0; ChatGPT closeout F01–F03 | #238, #241, #242, #247, #249 | `P6-01b.md`, `P6-01b_pilot_ready.md` |
| P6-02a | Manga style sample (D515) + same-scene reader prototype (Hobbies Test only, €0) | LOW | — | 9.2 / 9.1 | #183, #240 | `P6-02a.md`, `P6-02a_reader.md` |
| P6-12a / P6-12b | Battery saver for living scenes, +1 bar in every village view, seam table; year lanterns, speed info, seven shards, full run | LOW | — | 9.2 / 9.2; 9.0 / 9.1 | #239, #245, #250 | `P6-12a.md`, `P6-12b.md` |

## 2. Save format history in Phase 6
Every step: new hero/backup fields with a `…From` stamp, an older-format file means "off/empty" for the new part, and an
older app refuses the newer file (backup check). Room stays at version 7 in Phase 6.

| Format | Batch (PR) | What is new in the save |
|---|---|---|
| 27 | P6-01a turn 2 (#189) | story.db story version 2: the story engine's turns and chapter state |
| 28 | P6-04a save part (#198) | story version 3: characters' memories (+ tombstones) |
| 29 | P6-08+09 save part (#210) | collection rewards, completion marks, titles, opt-out |
| 30 | Media cards A (#223) | media card block (lists, entitlements, drops, shop buys), switched off |
| 31 | Media cards C2 (#227) | AI-drafted media card lists, card backs |
| 32 | P6-11b (#232) | opt-in ascension marks, rank titles, monuments |
| (33) | P7-08 (#246, Phase 7) | history import, Room v8: Phase 7 scope, listed for completeness |

## 3. Seams (integration rows, from `P6-12a.md`)
| Row | Producer → consumer | Status | Evidence |
|---|---|---|---|
| I03 canon/spoiler frontier | P5-01 → P6-01, P6-02, P6-04 | ACTIVE | #153, #189 (27), readers #148, talk #151, memories #198 (28); `check-story-wall.sh`, smoke P6-01a/P6-01a2/P6-04a2 |
| I04 encounter/victory entitlement | P5-06/07 → P6-02, P6-03, P6-08 | ACTIVE | reveal #148; museum #155 + save part #210 (paid once by claimed IDs) |
| I05 companion identity/lifecycle | P5-08/09 → P6-07 | ACTIVE, Hobbies Test only | #229 (`SanctuaryFromSaveTest`) |
| I06 expedition gift | P5-10 → P6-07 | ACTIVE, Hobbies Test only | #229 reads gift history only, no regrant on render |
| I07 appearance/house tier | P5-05 → P6-05, P6-08 | ACTIVE, Hobbies Test only | #149 home = the save's worn home |
| I08 vault reveal | P5-03/P5-13 → P6-03 | ACTIVE | #148 (shows once, no new claim) |
| I09 story/world unlock | P5-01/P6-01 → P6-05, P6-06, P6-09 | ACTIVE, Hobbies Test only | unlocks derived from the save (#149/#229); monuments/marks #210, #232 |
| I12 scene manifest (producer) | P6-05 → P7-07 | producer ACTIVE / consumer Phase 7 | `World.manifest` (#149) |
| I13 outcome/habit projections | P4 → P6-10 | ACTIVE | #152 (read only, private habit data kept apart) |
| I14 job/finance envelope | P4-13 → P6-01, P6-04 | PENDING (P6-01b switched off; owner money call) | no spend; #219 |

## 4. Decisions
Phase 6 D-blocks: D400–D404 (P6-04a), D410–D414 (P6-05/06/07), D415–D419 (P6-10), D425–D429 (P6-03/P6-02b), D430–D434
(P6-09 sim), D440–D444 (P6-08), D445–D449 (P6-01a), D450–D454 (P6-11a), D480–D484 (P6-12 prep), D515–D519 (P6-02a),
D535–D549 + D570–D574 + D630–D684 (media cards), D575–D579 (P6-09 save), D595–D598 (P6-01b safety), D670–D672 (world
switch-on prep), D685–D687 (P6-11b), D695–D699 + D704 (P6-01b), D710–D714 (P6-12). Owner cards: D246–D248, D250–D252,
D258–D260, D263, D264, D268, D269, D430, D515/D519 (G14 manga look).

## 5. Money
The app made no paid AI call in Phase 6: every paid route (P6-01b story writer, media card lists C3, P6-02a chapter
pictures) is built switched off, and Hobbies Test never charges (D680). Lab tests ran only under owner-approved envelopes
through the financial gateway and its journal (rule 14). The D248 story pilot waits for its own envelope card (D699).

## 6. Evidence
- Every RISKY batch: two internal reviewers, one ChatGPT review and a verified closeout (≥ 9.0), plus a green targeted
  emulator run on its head (table in §1). LOW-RISK: two internal reviewers ≥ 9.0 + targeted run.
- Full run at the Phase 6 end (seven shards, D714): first try 2026-12-18, run 50376199110 on `d9aa3910`: shard 5 green,
  six shards with failures. Cause: the Hero screen's free mock media-list pass (media cards C2) drafted lists for
  ordinary titles in Hobbies Test, so later +1s paid media cards, and made-up older-format test files then failed the
  restore check ("a media card claim without its card"). Test fixes: PR #250 (MEDIA-A counts only its own titles) and PR #251 (older-format
  test files carry no media cards; smoke switches off automatic media lists). The re-run follows #251; result is added
  to `P6-12b.md` §5.
  #251's analysis: the real app is not at risk, because restore replaces the hero exactly, a real older file holds no
  media claims, and a `media` key below format 30 is refused. The failure came from the made-up older-format test
  files (`OldFileFixture`), which dropped the card book but kept its claims. Please check this reasoning (R1/R4).
- Speed baseline (G18; emulator, info only): cold start 1.9–2.3 s, +1 saved 0.3–0.4 s, reward round 0.1–0.2 s.
- Owner phone session for Phase 6 and G06/G18 sign-off: after this audit.

## 7. Refresh
Done 2026-12-19 by P6-12b (D713): rows filled, diff pack rebuilt on `632cc27b` (`make_pack.py b0466a69`), handover and
DEFERRED copied into the pack, every pack file privacy-checked (rule 16).

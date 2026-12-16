# Phase 6 summary for the ChatGPT phase-end audit (DRAFT)

**Status:** DRAFT skeleton written 2026-12-16 by the P6-12 prep (`reports/P6-12_prep.md`, D483), on `integration`
`7b51f7d`, while Phase 5 is still finishing. Every line marked **[REFRESH]** is filled by the P6-12 thread after the
last Phase 6 merge, before the pack goes to ChatGPT (checklist in §7). Paper only: authorizes nothing.

Phase 6 = "Story, world and museum": P6-01 … P6-12 (Master Kit v1.1). Phase 5 sign-off: **[REFRESH]** (P5-15 date,
ChatGPT Phase 5 audit score, `P5_END` commit of the Phase 5 pack).

## 1. Batches

| Batch | What it delivered | Risk | Save format | Reviews (internal; ChatGPT → closeout) | PR (merged, UTC) | Report |
|---|---|---|---|---|---|---|
| P6-01p / P6-04p | Story engine + characters/memories proofs (Hobbies Test only) | LOW | — | see report | #126 | `P6-01p.md`, `P6-04p.md` |
| P6-02p | Cinematic scenes, reveal and readers proof (Hobbies Test only) | LOW | — | see report | #109 | `P6-02p.md` |
| P6-05p / P6-06p / P6-07p | Village look (D258 = A), regions, sanctuary/memorial/expedition grounds proofs | LOW | — | see reports | #115, #139, #122 | `P6-05p.md`, `P6-06p.md`, `P6-07p.md` |
| P6-10p | Year in review proof (read only) | LOW | — | 9.2 / 9.1 | #103 | `P6-10p.md` |
| P6-11s / P6-11a | Prestige simulation; save-free ranks display (D269 = A, D450/D451) | LOW | — | 9.3 (after fixes); P6-11a see report | #140, #150 | `P6-11s_report.md`, `P6-11a_report.md` |
| P6-09s | Collection gold simulation (D430 = 150/300/500 gold per set) | LOW | — | 9.2 / 9.1 | #157 | `P6-09s_report.md` |
| P6-01a | Story engine core, turn 1 (save-free, D445/D446) | LOW | — | see report | #153 | `P6-01a.md` |
| **[REFRESH]** P6-03 + P6-02b | Celebration reveal + story readers | LOW | — | ? | #148 | ? |
| **[REFRESH]** P6-04a (talk) | Local character talk on Hero, switch (D400/D401) | LOW | — | ? | #151 | ? |
| **[REFRESH]** P6-05 | Living world: village map + walking village from the save | LOW | — | ? | #149 | ? |
| **[REFRESH]** P6-08 | Museum, journal, galleries, codex, collection progress (save-free, D440–D444) | LOW | — | ? | #102, #155 | ? |
| **[REFRESH]** P6-10 | Year in review (yearly goals, share card D268, Welcome back) | LOW | — | ? | #152 | ? |
| **[REFRESH]** P6-06+07 | Regions, sanctuary, memorial, expedition grounds (real app) | ? | ? | ? | ? | ? |
| **[REFRESH]** P6-01 turn 2 | Story writes in the save chain | RISKY | ? | ? | ? | ? |
| **[REFRESH]** P6-04 save part | Memories in the save | RISKY | ? | ? | ? | ? |
| **[REFRESH]** P6-08+09 save part | Collections, monuments, D430 gold | RISKY | ? | ? | ? | ? |
| **[REFRESH]** P6-11b | Opt-in prestige, marks, monument | RISKY | ? | ? | ? | ? |
| **[REFRESH]** P6-01b / P6-02a | Text pilot / manga pilot (paid, own envelopes D248/D250) or moved to Phase 7 | RISKY | — | ? | ? | ? |
| **[REFRESH]** P6-12 | Phase polish + world acceptance, full run, seam table, owner session | LOW | — | ? | ? | `P6-12.md` |

## 2. Save format history in Phase 6
**[REFRESH]** one row per format step (batch, new hero/backup fields, `…From` stamp, old-format files mean off/empty,
older app refuses the new file).

## 3. Seams (integration rows)
**[REFRESH]** copy the final seam table from the P6-12 report (start: `P6-12_prep.md` §4: I03–I09, I12 producer, I13, I14).

## 4. Decisions
Phase 6 D-blocks so far: D400–D404 (P6-04a), D410–D414 (P6-05), D415–D419 (P6-10), D425–D429 (P6-03/P6-02b), D430–D434
(P6-09 sim), D440–D444 (P6-08), D445–D449 (P6-01a), D450–D454 (P6-11), D480–D484 (P6-12). Owner cards: D246–D248,
D250, D252, D258, D259, D260, D263, D264, D268, D269, D430. **[REFRESH]** final list.

## 5. Money
**[REFRESH]** spending in Phase 6 (journal totals per envelope; expected none unless P6-01b / P6-02a envelopes were approved).

## 6. Evidence
**[REFRESH]** unit test count on the final head; full-run id (all shards, one commit, D480 shard count); owner phone
session date and result; ChatGPT reviews per save batch.

## 7. Refresh checklist (P6-12 thread)
- [ ] Fill every [REFRESH] line above after the last Phase 6 merge.
- [ ] `python3 -I /mnt/project-files/p6-audit/make_pack.py <P5_END> origin/integration`; paste `diffs/INDEX.md` into `P6_audit_prompt.md`.
- [ ] Copy the final `CHATGPT_HANDOVER.md` (Phase 6 section) and `DEFERRED.md` into the pack.
- [ ] Privacy check of every file (rule 16).

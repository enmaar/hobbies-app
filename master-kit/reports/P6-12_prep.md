# P6-12 prep: Phase 6 end checks made ready (paper only)

**Status:** PREP DONE 2026-12-16 (thread "Prepare the Phase 6 end checks", coordinator on the owner's "Moto" 12:37 UTC).
Paper only, like the P5-15 prep (`reports/P5-15_prep.md`): no app code, no smoke or CI change, no full run, no audit sent.
It authorizes no batch, gate closure, spending or release. P6-12 itself (`reports/P6-12_plan.md`, LOW-RISK, G06/G18)
starts only after the Phase 5 sign-off (P5-15) and the last Phase 6 save batch is merged, with its own GO.
D-numbers: D480 (shard plan), D481 (audit pack bases), D482 (seam table + owner checklist as P6-12 entry), D483 (this
prep); D484 reserved for P6-12.

## 1. What still lands before the Phase 6 end (snapshot `integration` 7b51f7d, 2026-12-16 ~13:00 UTC)

Already on `integration` (Phase 6 scope): P6-01p/P6-04p proofs #126, P6-02p #109, P6-05p #115, P6-06p #139, P6-07p
#122, P6-10p #103, P6-11s sim #140, P6-09s sim #157 (D430), P6-11a ranks display #150 (D450/D451), P6-01a story engine
turn 1 #153 (D445).

| Order | Item | State now | Must be merged before P6-12 |
|---|---|---|---|
| 0 | **P5-15 Phase 5 sign-off** (full run, ChatGPT P5 audit, owner stop) | prep done (`P5-15_prep.md`); waits for #137, P5-14b | yes: Phase 6 save batches start after it |
| 1 | PR #148 P6-03 celebration reveal + P6-02b story readers (LOW) | auto-merge label | yes |
| 2 | PR #151 P6-04a save-free part (local character talk, switch) | auto-merge label | yes |
| 3 | PR #152 P6-10 year in review (LOW, reads the save) | auto-merge label | yes |
| 4 | PR #149 P6-05 living world (Hobbies Test only) | auto-merge label | yes; the real-app switch-on is a separate part (P6-05 product, own GO) |
| 5 | PR #155 P6-08 museum save-free (stacked on #102 P6-08p) | `hold` (merge order) | yes, with #102 first |
| 6 | P6-06+07 product build (on #149; D495–D499 suggested) | not started | yes |
| 7 | P6-01 turn 2 (save chain, RISKY) | not started; after P5-14b | yes |
| 8 | P6-04 save part (memories in the save, RISKY) | not started; after P6-01 turn 2 | yes |
| 9 | P6-08+09 save part (collections, monuments, D430 gold, format bump) | not started | yes |
| 10 | P6-11b (opt-in prestige, marks, monument, format bump) | not started | yes |
| 11 | P6-02a manga pilot (own G07 envelope card, D250; D515–D519 suggested) | not started | **owner call** at sign-off: it spends money; can move to Phase 7 |
| 12 | P6-01b text pilot (own G07 envelope card, D248) | not started | **owner call** at sign-off (same reason) |

Save chain stays one at a time (rule 18): P5-14b → P6-01 turn 2 → P6-04 save → P6-08+09 → P6-11b → (P7-08 in Phase 7).

## 2. Full emulator run for the Phase 6 end (rule 22, D164/D435; plan D480)

**Measured today** (`scripts/smoke-times.py 250`, green runs only): **≈ 112 min** of sections over the six shards
(18–22 min each). 23 sections had no measurement in the last 250 green runs because no full run ran since 2026-12-14
(they are counted at 1.5 min); the P5-15 full run will measure all of them.

**Sections waiting in open PRs** (their newest targeted runs, measured from the job logs):

| PR | New section(s) | Minutes |
|---|---|---|
| #148 | P6-03, P6-02b | 4.7 + 2.8 |
| #149 | P6-05 | 4.4 |
| #155 / #102 | P6-08, P6-08p | 1.8 + 2.3 |
| #151 | P6-04a | 0.4 |
| #154 | P7-01 grows (build replaces proof) | +1.3 |
| #137 | P5-PAIDIMP | 1.7 |

≈ **+19.5 min → ≈ 133 min**. Phase 6 builds still to come (P5-14b, P6-01 turn 2, P6-04 save, P6-06+07, P6-08+09,
P6-11b, P6-12 itself; about 2 min each) → **≈ 150 min** at the phase end. Six shards would then hold ≈ 25 min of
sections + ≈ 7.5 min core set = ≈ 32.5 min per job: at the 33-minute script limit, no margin.

**Plan (D480, picked under D198 as the recommended option; tooling only, changeable by the owner):**
1. **Retire superseded proof sections first.** A Hobbies Test proof section whose checks are covered by its product
   section is removed in the product batch's own PR, with a side-by-side list (proof check → product check) that both
   reviewers confirm; no check is dropped silently (D32: redundant actions removed, meaningful coverage kept).
   Candidates and their measured time: P6-05p 6.1 (by P6-05), P6-07p 5.9 (by P6-06+07), P6-02p 5.1 (by P6-02b/P6-03),
   P6-08p 2.3 (by P6-08), P6-04p 0.9 (by P6-04a), P6-01p 0.5 (by P6-01a), P6-06p 0.5 (by P6-06+07). Up to ≈ 21 min,
   so ≈ 130 min at the phase end.
2. **Rebalance in P6-12** with the P5-15 full-run times: `python3 -I scripts/smoke-times.py`, move sections in
   `scripts/smoke-select.sh` so no shard passes ≈ 22 min of sections; keep `SMOKE_SHARD_TOGETHER` in one shard;
   `bash scripts/smoke-select.sh --self-test` 0 failures.
3. **Seventh shard only if needed:** if any shard still passes 22 min after steps 1–2, set `SMOKE_SHARDS=7` and add
   `SMOKE_SHARD_7` (smoke.yml reads the count, no workflow change). Root CLAUDE.md rule 22 says "six since D435", so that
   wording change goes in an owner-merged PR (rule 28: merge rules and CLAUDE.md stay the owner's). Cost: one more
   emulator job of ≈ 26 min per full run (GitHub Actions budget, rule 26).
4. **Procedure on the day** (same as P5-15 §2): final P6-12 commit with `[smoke]` alone (never a placeholder in
   `[smoke-only:…]`), build and unit tests on the same commit; evidence = "Full run result (all shards)" green on that
   one commit, each shard log `SMOKE MODE: FULL (shard n/N)`, shard 1 updates from Hobbies Test 228; a red shard →
   read its job log through `gh api …/actions/jobs/<id>/logs`, fix, rerun the **whole** run on the fixed commit.

## 3. ChatGPT Phase 6 audit pack (owner, manual, fresh chat at the phase end only; D481)

Draft in project files `p6-audit/` (not in the repo): `README.md` (upload order, refresh list), `make_pack.py`,
`diffs/` (12 parts on `7b51f7d` against the P5 pack snapshot `8833982`, a dry run), and copies of the two drafts below.

**Two diff bases (D481).** Much Phase 6 code landed before the Phase 5 end (proofs and save-free builds), and the
Phase 5 pack only skimmed it (group G). So `make_pack.py P5_END [HEAD]` diffs:
- **Phase 6 paths** (world, museum, rituals, year review, village/sanctuary, celebration, ranks, story engine, readers,
  scenes, talk; list `P6_PATHS`) from the Phase 4 sign-off `6e4568034`: ChatGPT sees those files **whole**;
- **all other files** (shared save/backup/ledger contracts, other main code) from `P5_END`, the commit of the final
  Phase 5 pack: only the Phase 6 changes.
Groups: A shared contracts, B story, C world, D museum/celebration/year/ranks, E other Phase 6 main code, F web/server
(Phase 7 parity work), G anything else (early Phase 7, skim only). UI screens, scripts and tests are listed, not
diffed. A file outside every group is listed at the end of `INDEX.md`, so a new Phase 6 file is never silently left out.

Repo drafts: `reports/P6_audit_summary.md`, `reports/P6_audit_prompt.md` (lines marked **[REFRESH]**).
Refresh steps (P6-12 thread, after the last merge): rerun `make_pack.py <P5_END> origin/integration` (full clone:
`git fetch --unshallow`), add any new Phase 6 file to `P6_PATHS`, fill the `[REFRESH]` lines, paste `diffs/INDEX.md`
into the prompt, copy the final `CHATGPT_HANDOVER.md` (Phase 6 section) and `DEFERRED.md` into the pack, privacy check of
every file (rule 16). The owner uploads the handover into a **new** ChatGPT chat only then.

## 4. Seam table P6-12 starts from (D482; `v1.1/INTEGRATION.md`, P6-12 plan AC 1)

Every row needs producer, consumer, fixture result and a status with evidence before the phase ends; "still PENDING"
needs a reason and the batch that will close it.

| Row | Producer → Phase 6 consumer | Evidence today | Expected closing evidence |
|---|---|---|---|
| I03 canon/spoiler frontier | P5-01 → P6-01, P6-02, P6-04 | P6-01a engine turn 1 (#153), readers in #148, talk in #151 read the frontier; no story writes yet | P6-01 turn 2 + P6-04 save part: multi-title branch change, same canon in reader and talk, old chapters unchanged |
| I04 encounter/victory entitlement | P5-06/P5-07 → P6-02, P6-03, P6-08 | P6-03 reveal in #148 (presentation only) | P6-03 + P6-08 save part: catch-up vs true finish, Undo/restore, late fulfil paid once |
| I05 companion identity/lifecycle | P5-08/P5-09 → P6-02, P6-04, P6-07 | P6-07p proof (#122), memorial pages from P5-09 | P6-06+07 product: abandon/revive while art pending, same identity, memorial reachable |
| I06 expedition gift | P5-10 → P6-07 | gift history from P5-10 | P6-06+07: only real hobby activity; no regrant on sanctuary render |
| I07 appearance/house tier | P5-05 → P6-05, P6-08 | P6-05 village in #149 reads owned tier | P6-05 product + P6-08: old look kept, day/night, restore keeps ownership |
| I08 vault reveal | P5-03/P5-13 → P6-03 | #148 reveal | P6-03: show once, interrupted/restarted reveal, spoiler-safe, no new claim |
| I09 story/world unlock | P5-01/P6-01 → P6-05, P6-06, P6-09 | none yet (unlock events come with P6-01 turn 2) | P6-06+07 + P6-08+09: region/monument stays unlocked; no walking rewards |
| I12 scene manifest (producer side) | P6-05 → P7-07 | P7-07 widget looks (#162) use the hero scene | P6-05 product: manifest stable; consumer side closes in Phase 7 |
| I13 outcome/habit projections | P4-04/P4-15/P4-16 → P6-10 | P6-10 in #152 (read only) | P6-10: privacy separation, no fake progress, totals match Stats |
| I14 job/finance envelope | P4-13 → P6-01, P6-04 | mock writer only; nothing spent | P6-01b / P6-02a envelopes (owner cards) or "disabled, PENDING to Phase 7" with reason |

## 5. Owner sign-off checklist (Phase 6 end; G06 + G18; owner stops only)

Asked in one evening where possible (rule 28 rhythm):
1. **Thresholds before measuring (G18):** approve the P6-12 numbers: time to +1 and Continue unchanged against the
   Phase 5 baseline, world idle draws no frames, battery mode follows Android battery saver (P6-12 plan §2.4).
2. **ChatGPT reviews still owed** (one per save batch, before its merge): P6-01 turn 2, P6-04 save part, P6-08+09,
   P6-11b (and P5-14b, still Phase 5). The coordinator links each thread.
3. **Money cards:** P6-01b text pilot envelope (D248) and P6-02a manga sample envelope (D250): approve, or move both to
   Phase 7 (then I14 stays PENDING with that reason).
4. **Phone session (D165, short, tap by tap; written by P6-12):** only what the emulator can't prove: the walking
   village and map on the real screen, celebration reveal feel, reader comfort (text size, page turns), the characters'
   tone in talk, museum/journal feel, year review share card look, battery saver on → calmer world, car and bedtime stay
   calm (no world motion or reveal pops up). Everything else is covered by the full run.
5. **Visual acceptance of the systems as a whole (G06):** one look at art coherence across world, museum, cards and
   companions; taste picks only.
6. **Seams still PENDING:** confirm the reasons in §4 (expected: I12 consumer → P7-07, I14 → money cards).
7. **ChatGPT Phase 6 audit:** new chat, the pack of §3, paste the result back; a closeout only for blocking findings.
8. **Phase 6 sign-off (G18):** the final stop; Phase 7 save batches (P7-04a, P7-08) start after it.

## 6. Evidence for this prep
- Section times: `python3 -I scripts/smoke-times.py 250` on 2026-12-16 (job logs via `gh api`); open-PR section times
  from each PR branch's newest smoke run (same log parsing, scratch script, not committed).
- `make_pack.py 8833982 origin/integration` dry run on `7b51f7d`: 12 parts (A 1, B 3, C 3, D 1, E 3, G 1), all files
  grouped; 9 new test files listed.
- No code, script or workflow changed.

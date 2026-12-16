# P7-11 / P7-12 prep — open gates, release blockers and deferred release items (read-only)

**Status:** PREP (paper only), written 2026-12-15 on the coordinator's ask ("start now what we would otherwise do later").
Not the P7-11 audit and not the Ultimate Bug Check: both stay **NOT AUTHORIZED** (P7-11 needs P7-10 integrated and its own GO;
P7-12 and P7-13 need the owner's own words, D289). Changes no code, closes no gate, approves nothing.
Companion files: [`P7-11_traceability.md`](P7-11_traceability.md) (generated matrix),
[`P7-12_bugcheck_script_draft.md`](P7-12_bugcheck_script_draft.md) (draft run script).
Snapshot: `integration` at `7a2b7ce` (PR #96), plus PRs #99 (P5-11), #100, #101 open.

## 1. Where the roadmap stands (from merged PRs)
- **Integrated:** all of Phase 4 (P4-01 … P4-17c, P4 safety closeout; signed off 2026-12-14), P5-01, P5-02 (a, b, c, numbers),
  P5-03 (a, b), P5-04 (a, b), P5-05a, P5-06 (a, b), P5-07a, P5-08p, P5-08a, P5-PICa.
- **In progress:** P5-11 (#99), P5-09+10, P7-03 (research + D275 done), P7-04 design (#101), P7-09 (read-only pre-audit done).
- **Not built:** P5-05b, P5-07b, P5-08b, P5-12 … P5-15, all of Phase 6, P7-01, P7-02, P7-05 … P7-13.
- Traceability (generated, static): of 73 original requirements 7 are BUILT, 43 PARTLY BUILT, 3 IN PROGRESS, 20 NOT BUILT;
  of 75 binding acceptance cases 18 have their batch integrated. Details and per-row evidence: `P7-11_traceability.md`.

## 2. Gates G01–G27 — what each still needs before it can close
Every gate except G01 is **OPEN** (v1.1/GATES.md). "Stages done" = owner-approved stages already recorded; nothing here closes a gate.

| Gate | Stages done | Still needed (proof → owner close) | Where |
|---|---|---|---|
| G01 | CLOSED 2026-12-07 | — | — |
| G02 | P4-03, P4-04 accepted | legacy/re-enable/filter proof on the release candidate | P7-12 |
| G03 | P4-05 accepted | **physical** background release check, digest, driving retry (C09) | P7-12 |
| G04 | P4-06 accepted | two-phone numbering revisit; writer decision; compatibility evidence | P7-04, P7-12 |
| G05 | P4-07, P4-14a/b; P5-02/03/06 per-source | P5-09/10/11/14, P6-09/11 per-source tests; final economy check | P5–P6, P7-11 |
| G06 | P4-08 provisional, P4-10 lab art, D197 hero look | each system's visual approval (wardrobe, boss stages, companions, cards, world, widgets) + phase checks | P5-15, P6-12, P7-10 |
| G07 | D148, P4-09b verified (AC4), OpenAI $100/month hard limit, envelopes D196/D204/D313/D330/D331 | GitHub reviewer / non-admin token part (DEFERRED "P4-09b closeout"); C02 F01–F06 on the candidate; after go-live the EUR 10–20 cap | P7-12, P7-13 |
| G08 | P4-11, P4-12a accepted | real Drive folder backup/readback/pruning **on a phone**; P7-08 export | P7-08, P7-12 |
| G09 | P4-12b, P4-15a/b, P4-17c accepted | inference proof + owner approval before any sync exposure (P7-04/05/06); key recovery on the candidate | P7-04, P7-12 |
| G10 | P4-13a/b, P4-17a slice | P6-01 branch tests | P6-01 |
| G11 | P4-14b, P5-04a/b | P5-05 evolution proof, P6-11 prestige | P5-05b, P6-11 |
| G12 | P4-15a/b | C09 physical background (reminders, reboot, Doze) | P7-12 |
| G13 | P4-16 integrated | **at-the-gym automatic visit** (owner deferred to app finish) | P7-12 |
| G14 | P5-01 | P6-01/02 story + reader tests and visual approval | P6-01, P6-02 |
| G15 | P5-03a/b | P6-03 cinematic/safety proof | P6-03 |
| G16 | P5-06a/b, P5-07a | P5-07b stage art; P6-02 chapter fulfilment | P5-07b, P6-02 |
| G17 | P5-08p, P5-08a | P5-08b art, P5-09 lifecycle, P5-10 gifts, P6-07 | P5-08b … P6-07 |
| G18 | D164 thresholds, Phase 4 full run, Phase 4 sign-off | Phase 5/6/7 checks; D287 thresholds card | P5-15, P6-12, P7-09/10 |
| G19 | — | P5-11 … P5-14 | P5-11 … P5-14 |
| G20 | — | P5-14b, P7-08 import fuzz/restore | P5-14b, P7-08 |
| G21 | — | P6-04 | P6-04 |
| G22 | — | P6-05 … P6-07 (walkable proof P6-05p in progress) | P6-05 … P6-07 |
| G23 | — | P7-01, P7-02 | P7-01, P7-02 |
| G24 | P7-03 research, D275 = A (links + manual) | physical integration or documented limitation | P7-01 build |
| G25 | — | P7-04 staging, P7-05/06 parity, P7-12 rehearsal | P7-04 … P7-12 |
| G26 | P7-09 pre-audit (no numbers yet) | measured before/after, P7-10 polish, P7-11 semantic audit | P7-09 … P7-11 |
| G27 | — | P7-11 audit, P7-12 rehearsal, P7-13 per-step owner approval | P7-11 … P7-13 |

## 3. Release blockers (must be closed before P7-13 step 1)
1. **B04b real-save hero read-back** — UNRESOLVED. Closes only with the strict compare on an isolated copy of the real save
   (P7-04 staging-only variant or a disposable local database on the owner's computer; never CI, never live; results as
   pass/fail + hashes only) **and** the owner's approval. Real-save access is an owner stop.
2. **D71 one-time reinstall** (new production key): rehearsal on the isolated copy first, then the owner's separate OK.
3. **B04b closeout staging checklist** (RELEASE_GATE "mandatory staging checklist"): not run yet; needs a staging project
   (P7-04). Includes real JWT isolation, RPC grants, Realtime, concurrent writes, legacy-client window, rollback.
4. **D85 deploy order** (migration → connector + website → phone → strict step), each step its own owner card; live
   Supabase changes need the owner's approval (rule 8).
5. **P7-09 S-1** (high, sign-in link): details kept out of this public repo (owner's private project file); fix before release,
   sync change → ChatGPT review.
6. **Ultimate Bug Check itself** (RELEASE_GATE steps 1–7), never sampled.

## 4. Physical / owner-phone checks still owed (nothing an emulator can prove)
| # | Check | Source | When |
|---|---|---|---|
| 1 | At the gym: Save this spot, Automatic check on, "Allow all the time", 30+ min stay, visit counted, XP up, gold/gear unchanged | RELEASE_GATE "P4-16 owner check"; DEFERRED L391, L408 | P7-12 (remind owner at app finish) |
| 2 | Background release check, daily digest, driving retry on a real device | DEFERRED L93 (B25), G03, C09 | P7-12 window |
| 3 | Real Google Drive folder: backup, readback, pruning, renamed-copy case | DEFERRED L240, L242 (P4-12a) | P7-12 |
| 4 | Full-motion night-stash handover after a restore | DEFERRED L121 (P4-02) | P7-12 |
| 5 | Human TalkBack (incl. Stats / Weekly recap), predictive Back, low-end rendering | DEFERRED L73; RELEASE_GATE v1.1 | P7-09 / P7-12 |
| 6 | "Use my location once" on API 26–30 | DEFERRED L372 (P4-15a) | P7-12 |
| 7 | Kobo favourite while Kobo is off; controls during a running restore; Cozy look on device | DEFERRED L302 (P4-14b) | P7-12 |
| 8 | Prayer reminders: re-arm after reboot / update / zone change, exact-alarm fallback, Doze | DEFERRED L427 (P4-15b) | P7-12 |
| 9 | B19 phone retests | RELEASE_GATE B19 | P7-12 |

## 5. DEFERRED register triage (260 rows still marked open)
Generated by a keyword sort of the "destination" and "status" columns (list: owner's project file `p7-11-prep/deferred-triage.txt`):
| Bucket | Rows |
|---|---|
| A. Release check (P7-12/13, Ultimate Bug Check) | 8 |
| B. Physical / owner-phone check | 5 |
| C. P7-09 hardening (the pre-audit already triaged 54) | 48 |
| D. Staging / web (P7-04 … P7-06) | 16 |
| E. A named later batch (P5-02b numbers, P7-02, P7-08) | 5 |
| F. Roadmap rethink / product review | 38 |
| G. Conditional trigger ("next sync change", "always-on gateway card", "first real reconciliation", …) | 140 |
Bucket A rows: L93, L121, L241, L356, L391, L408, L445, L465 (all folded into the Bug Check draft). **P7-11 must give every
row a disposition**; bucket G rows are not orphaned (each names the change that reopens it) but P7-11 has to confirm none
of those triggers already fired in Phase 5 without being picked up.

## 6. Register gaps found (fix in docs before P7-11, or let P7-11 fix them)
1. **RELEASE_GATE.md cumulative checklist stops at P4-07** (plus the P4-16 gym line). P4-08 … P5-08a never added their
   release lines. This prep adds a pointer section for them (RELEASE_GATE "Phase 4–5 batch checks"), so nothing is lost.
2. **`REQUIREMENTS.csv` Status column is stale** (e.g. O02 "NOT STARTED" though B23 was accepted; Phase 4/5 work never
   written back). P7-11 should rebuild it from the traceability matrix instead of trusting the column.
3. **`v1.1/ACCEPTANCE_CASES.md` Evidence column is OPEN for all 75 cases**, also those whose batch is integrated.
   P7-11 fills it from the per-case report citations in the matrix (§4 there).
4. **Two integrated cases have no report citing them:** B27-T03 (P5-05: missing asset, no destructive replacement; stances/
   auras gated) and B40-T01 (P5-01: milestones from legacy saves, duplicate claim). Check the P5-05a/P5-01 evidence or carry
   them to P5-05b / P5-11.
5. **Most acceptance cases are not named in any test** (only ~12 are): fine for a static map, but P7-11 must link each case
   to the exact test names in the batch report, not just to the batch.
6. **`master-kit/FINAL_AUDIT.md`** is the old B01–B49 audit prompt; P7-11 should treat it as historical and use the v1.1 P7-11
   prompt (private kit) plus this prep.
7. **I-rows (integration):** only I01 has both producer and consumer integrated; I02, I03, I10, I11, I13, I14 have ready
   producers and wait on consumers. Their fixtures cannot run before the consumers exist.

## 7. What P7-11 can now skip or start from
- Re-run `gen_traceability.py` (owner's project files `p7-11-prep/`; update `BATCH_STATUS` first) to refresh the matrix.
- Start the audit from §2–§6 above instead of rebuilding the lists.
- The Bug Check draft gives P7-12 its step order, evidence template and owner stops.

## Plain summary
The app is about half-way through the full plan (Phase 4 done, Phase 5 mostly done, Phases 6–7 not built). Every safety
gate except the first is still open, as expected. The biggest release blocker is still the old "hero read-back on a copy of
the real save" check. Nine checks need a real phone (gym, Drive, background, TalkBack). We also found that the release
checklist stopped being updated after P4-07; this prep adds the missing pointers so nothing is forgotten.

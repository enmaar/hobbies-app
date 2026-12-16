# P5-15 prep: Phase 5 end checks made ready (paper and tooling only)

**Status:** PREP DONE 2026-12-16 (thread "Get the Phase 5 end checks ready", owner "Ok do it" 09:14 UTC via the
coordinator). Paper and test tooling only: it runs no full emulator run, sends no audit, authorizes no batch, gate
closure, spending or release. P5-15 itself (D239, `reports/P5-15_plan.md`) starts when the last Phase 5 save batch is
merged. D-numbers: D435 (six shards), D436 (this prep); D437–D439 reserved for P5-15.

## 1. What still lands before the phase end (snapshot `integration` 8833982, 2026-12-16 09:15 UTC)

| Order | Item | State | Must be merged before P5-15 |
|---|---|---|---|
| 1 | PR #143 hotspot refactor (D390, smoke sections one file each) | auto-merge label | yes (smoke layout the full run uses) |
| 2 | PR #146 six shards (D435) | owner card; owner merges (`.github`, CLAUDE.md) | yes, or the full run times out (§2) |
| 3 | PR #137 paid picture import + wardrobe look key (RISKY, format 25, D385–D387) | waits for the owner's ChatGPT review; D376 answered | yes |
| 4 | PR #144 P5-14 crafting (LOW, ledger ids, D405) | `ChatGPT: pending`; also restores the P5-14 sim files that the #136 merge dropped | yes |
| 5 | P5-14b secure content packs (RISKY, G20 rules A, sample pack) | not built; starts after #144 | yes |
| 6 | P5-PICb (deploy, Neon upgrade, rehearsal) | not started; needs its own cards and owner deployment approval | **no**: owner choice at sign-off (it is a deployment, never automatic); see §4 |
| — | Open Hobbies Test-only proofs #102 P6-08p, #104 P7-01p, #113 P7-07p | Phase 6/7 scope | no (if merged first, their sections join the run) |

Small register clean-ups found (done in this PR unless noted): `EXECUTION_ORDER.md` P5-09 … P5-15 rows were stale and
13 stale duplicate P5 rows sat below the Phase 7 rows (fixed); PR #137's body still names D382–D384 although its
DECISIONS rows were renumbered to D385–D387 (D382 = PR #133); its thread fixes the body (not changed here).

## 2. Full emulator run (rule 22, D164 → six shards, D435)

**Why six:** `scripts/smoke-times.py` measured every section from CI job logs (newest green run per section): 68
sections ≈ **96 min** today, ≈ 110 min with P5-PAIDIMP, P5-14, P5-14b and the open proofs. Three shards would need
≈ 40 min of sections + 7.5 min core set each, past the 33-minute script limit. Six shards: 15–18 min of sections each
(≈ 25 min per job, side by side). PR #146 makes `smoke.yml` read the count from `SMOKE_SHARDS`.

**Procedure (P5-15 thread):**
1. Wait until every "must" row of §1 is merged. Create the P5-15 branch from that `integration` head.
2. `python3 -I scripts/smoke-times.py` and move sections so no shard passes ≈ 20 min of sections (new sections land in
   the last shard by default). `bash scripts/smoke-select.sh --self-test` must stay 0 failures.
3. Commit with `[smoke]` alone (no `[smoke-only:…]`, never a placeholder) on the final P5-15 commit. Unit tests and
   build in `build.yml` on the same commit.
4. Evidence of record: "Full run result (all shards)" green on that one commit; each shard log says
   `SMOKE MODE: FULL (shard n/6)`; shard 1 starts its update from Hobbies Test 228. Paste the run id into the P5-15
   report and `P5_audit_summary.md` §6.
5. A red shard: read its job log (`gh api …/actions/jobs/<id>/logs`; artifact downloads are blocked in cloud sessions),
   fix, and rerun the full run on the fixed commit (a partial rerun of one shard is not a full run).

## 3. ChatGPT phase-end audit pack (owner, manual, fresh chat at phase end only)

Draft pack in project files `/mnt/project-files/p5-audit/` (refreshed 2026-12-16 on `8833982`):
- `make_pack.py` now also splits out **G** (early Phase 6/7 Hobbies Test proofs, skim only) and **F** (sign-in link fix
  D340, P7-09a hardening, P7-03, widgets), so the Phase 5 parts stay focused; 35 parts, each ≤ 55 KB.
- Refresh steps (P5-15 thread, after the last merge): rerun `make_pack.py` on the final head; fill the remaining
  `[REFRESH]` lines of `P5_audit_summary.md` (P5-14, P5-14b, paid import, P5-15, unit test count, full-run id, owner
  session); paste the final `diffs/INDEX.md` table into `P5_audit_prompt.md`; copy the final `CHATGPT_HANDOVER.md` and
  `DEFERRED.md` into the pack; privacy check of every file (rule 16).
- The owner uploads `CHATGPT_HANDOVER.md` into a **new** ChatGPT chat only then (owner rule: no handover swap mid-phase).

## 4. Owner sign-off checklist (Phase 5 end, G18; owner stops)

The owner is asked only for these, in one evening where possible:
1. **Merge PR #146** (six shards) — or pick another option on the card.
2. **ChatGPT reviews still owed** before the last merges: PR #137 (paid import) and PR #144 (crafting), then P5-14b.
3. **Phone session (D165, short, tap by tap)** from `P5-15_plan.md` §4: card tiers and gold frames, boss and hero art,
   companion motion on the real screen, a car drive with the app open (nothing pops up; the vault keeps it), a bedtime
   check, one real +1 and Continue for feel, a TalkBack spot check on the card book. Everything else is covered by the
   full run.
4. **Speed thresholds (G18):** approve the cold start / +1 / Continue numbers before P5-15 measures them.
5. **Producer-only items:** confirm the list stays "coming later" (vault → P6-03, story owed chapters → P6-01,
   memorial → P6-07, milestone spoiler covers → P6-08).
6. **P5-PICb:** decide whether the in-app picture route deployment is part of Phase 5 or moves to Phase 6/7 (it needs a
   deployment approval and spending cards either way).
7. **ChatGPT Phase 5 audit:** new chat, the pack of §3, paste the result back; a closeout only for blocking findings.
8. **Phase 5 sign-off** (G18): the final owner stop; Phase 6 save batches (P6-01a …) start after it.

## 5. Evidence for this prep
- Section times: `scripts/smoke-times.py` over the green smoke runs since 2026-12-05 (job logs through `gh api`).
- `bash scripts/smoke-select.sh --self-test` 0 failures with six shards (PR #146); `.claude/hooks/test_hooks.py` 97/97.
- `make_pack.py` run on `8833982`: 35 parts written, `diffs/INDEX.md`.

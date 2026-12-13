# P4-17 preparation: Phase 4 finish plan (DESIGN, read-only)

**Status:** PREP, plan approved by the owner (D164, 2026-12-13 17:11 UTC); not P4-17 itself. Authorized 2026-12-13 17:02 UTC by the owner (card "Which designs should run
alongside the P4-15a build?" → "P4-16 design + P4-17 prep"; recorded in [EXECUTION_ORDER.md](../EXECUTION_ORDER.md)).
Scope of this prep: (1) the G18 phase-end checklist and benchmark proposal, (2) triage of the DEFERRED rows aimed at
P4-17, (3) the plan for the phase-end full emulator run and the owner phone checklist. Read-only: no code, fixtures,
builds, tests, CI runs or spending. **P4-17 itself stays NOT AUTHORIZED** and waits for P4-15a (P4-15b), P4-16 and its
own owner GO. No new D-number is taken here (D162–D163 are reserved by the P4-16 design thread); the choices in §7 get
numbers (D164 or higher) only when the owner decides them.

Branch `claude/project-thread-55myis` from `integration` `2f53cec` (after PR #33).

## 1. Sources read (rule 17)
Drive kit, downloaded and compared with [v1.1/MANIFEST.tsv](../v1.1/MANIFEST.tsv): all **SHA-256 equal**.
`prompts/P4-17.md`, `DECISIONS_AND_GATES.md` (G06, G18, FQ15), `TESTING_AND_ACCEPTANCE.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C06, C07, C11), `specs/ANDROID_UX_AND_QUALITY.md` (interaction contract,
measurable quality gates, end-of-phase checklist), `registers/INTEGRATION_ACTIVATION.md` (I01–I14),
`registers/ORIGINAL_BATCH_CROSSWALK.md` (B48, B49). Repository: EXECUTION_ORDER, DEFERRED, RELEASE_GATE, TESTING,
`scripts/smoke.sh` / `smoke-select.sh`, `.github/workflows/smoke.yml`, reports P4-10, P4-13, the smoke run history.
Not read yet (P4-17 will): `specs/ARCHITECTURE_AND_DATA.md` §§1–6, `specs/AI_GENERATION_AND_BUDGET.md` §§1–6,
`registers/ORIGINAL_ACCEPTANCE_CASES.md` supporting clauses (P4-17 has no primary cases).

## 2. What P4-17 must deliver (kit, in short)
- **Polish review (LOW, nonpersistent):** foundation UX, small screens, one-handed actions, AI Workshop readiness, habit
  separation, loading/offline/error states, speed, accessibility. No data change inside the LOW polish.
- **C06 vertical slice (mandatory before any Phase 5 activation):** isolated synthetic end-to-end
  +1 → stable entitlement → job with reservation → validated picture → offline display → exact backup/restore → later
  reveal, including a stale callback and budget recovery (a restore never rewinds spending). If code is needed it is a
  **separate child batch** with its own risk label, not hidden polish.
- **C07 capacity:** capacity report and feasibility disposition per asset class (proven / conditional / blocked),
  approved maximum delay per class and priority tie-break, before dependent builds.
- **G18:** physical Test walkthrough, measured comparison with the baseline, owner-approved thresholds, screenshots from
  the owner's phone, owner approval of phase and visual scope (G06/FQ15).
- **Gate and integration review:** gate dependencies, failed prototype assumptions revised before Phase 5, producer
  status of I01–I14 recorded (consumers stay PENDING with named owners), docs and handover updated.
- Plus the project rules: full emulator run at phase end (D145), ChatGPT phase-end audit (D110/D144), handover for a new
  reviewer chat at phase end (owner rule 2026-12-01).

## 3. Gap check: what already exists and what is missing
| Kit item | Already proven | Missing for P4-17 |
|---|---|---|
| C06 slice: entitlement → job → verified picture → restart → restore | P4-13a criterion 12 (unit, Node golden fixtures, emulator section P4-13) | The chain starts from **fixed lab entitlement refs** (`GenerationQueuePage`), not from a real **+1** and its reward-ledger event; no **reveal** step (show once, interrupted reveal, no new claim); no single run that also proves **spending is not rewound** by a game restore together with a stale callback |
| Offline display of owned pictures | P4-12 section: network off, every restored picture opens | Same check inside the slice run |
| C07 capacity | P4-10 §3: cost per image, latency p50/p95, sizes, 1/3/12-month cost table, per-class scores | Queue age / worst wait / rollout burst (first activation with many earned entitlements), priority starvation, storage and backup headroom, approved max delay per class |
| G18 baseline | Hobbies Test 228 APK is still on its release (`hobbies-test-228`) | No startup / frame / memory measurement exists in `smoke.sh`; no thresholds approved |
| Full emulator run | Last FULL run 2026-12-09 (run 48349326404, emulator step ≈ 33 min, green) | Since then 9 sections were added (P4-09b … P4-14b) and P4-15/P4-16 will add more: one job no longer fits (§5) |
| Phone checklists in RELEASE_GATE.md | B02a … P4-07 | No sections yet for P4-08 … P4-16 (they live in the reports) |

**Consequence:** the slice needs new test-only code (a hook that runs the whole chain from a +1, plus a reveal marker),
so P4-17 should be split (kit allows it, C06/C11-A16):
- **P4-17a — tooling + slice (code, Hobbies Test only).** Full-run sharding (§5), the C06 slice hook and its smoke
  section `P4-17`, the G18 measurement hook, the test-only DEFERRED fixes (§4). Label **LOW-RISK** under D144 *if* the
  reveal marker reuses existing storage without a new backup format or migration; **RISKY** (own design card, own phone
  test) if it needs a new persisted field. Decided at its design.
- **P4-17b — polish + phase acceptance (LOW).** Benchmark run, bounded nonpersistent fixes, phone walkthrough, capacity
  and gate review, registers, handover, ChatGPT phase-end audit.

## 4. DEFERRED triage (rows aimed at P4-17, and rows that P4-17's runs naturally cover)
| Row (DEFERRED.md) | Proposal | Why |
|---|---|---|
| P4-11 review A-E5 (low-space notice checked by reading only) | **Re-home** to "first real-app library UI (Phase 5)", stays info | The real app has no library UI in Phase 4 (generation off, D160 c); the WAITING_SPACE state is already device-checked |
| P4-12a review B-L3 (secrets test scope, source-text pause check, R01 unit only) | **Re-home** to Ultimate Bug Check only | Needs the release candidate's own stores; nothing P4-17 can add |
| P4-12a review A-F5 (real Drive SAF code not on the emulator; R03 unit only) | **Close the SAF part** with one Drive backup + restore round trip in the P4-17 phone test (§6); R03 stays unit-only → Ultimate Bug Check | Drive was already used on the phone in the P4-12a and P4-12b tests; a final Phase-4 build check closes it with evidence |
| closeout A-N6 (SAF loading/error/null cursor read-only) | **Keep info**, re-home to Ultimate Bug Check | Cannot be forced on a real phone safely |
| closeout B-5 / B-6 (smoke asserts "not the old save" instead of fingerprint equality; `ensure` "missing" path untested) | **Fix in P4-17a** (test-only) | Small, makes the restore evidence exact |
| P4-07 r2 A-N3 / B-N4 (`SETTLED_CP_MARK_SEEN` printed, not asserted) | **Fix in P4-17a** (test-only) | "next emulator-touching batch" |
| P4-07 final B-F6 (no-new-celebration count by title) | **Fix in P4-17a** (test-only) | same |
| P4-07 final runs (33-minute limit hit) | **Fix in P4-17a**: sharding (§5) | Blocks the phase-end full run otherwise |
| P4-14b r2 A F-b / B N4 (Kobo favourite while Kobo off, controls during restore, Cozy device asserts) | **Add** to the P4-17a smoke section or the phone test | "owner phone test / next emulator-touching batch" |
| B23 review (outcome calculation speed on 2,000 pop-ups) | **Measure** in the G18 benchmark (large-history fixture) | B48 → P4-17 per crosswalk |
| B24 review (Stats / Weekly recap TalkBack on a phone) | **Add** a short TalkBack step to the phone test | Kit asks for human TalkBack verification |
| P4-14b r2 A F-e / B N2 (controls look usable after an interrupted restore) and P4-05 A-F4/L3 ("Linked. Checking…" wording) | **Candidates** for the bounded nonpersistent polish list (owner picks) | UI text/state only, no data change |
| P4-12b B N4 / A N2 (`candidates` memory, `list()` vs `listComplete()`) | **Leave** with P4-15 (its activation precondition) | Not P4-17's |

## 5. Full emulator run plan (phase end, D145)
**Measured (smoke run history):** a targeted run with one section takes 8–14 min on the emulator step (core set ≈ 8 min);
the last full run (2026-12-09) used ≈ 33 min of the 33-minute script limit. Sections added since (P4-09b, P4-10, P4-10m,
P4-11, P4-12, P4-12b, P4-13, P4-13b, P4-14b) add ≈ 23 min by the same measure, P4-15 and P4-16 more. One job would need
≈ 60 min: over the `timeout 33m` script limit and the 45-minute job limit, and the DEFERRED row already shows the old
limit being hit.

**Proposal A (recommended): three shards in parallel on the same commit.** `smoke.yml` in FULL mode (`[smoke]` without
`[smoke-only:…]`) starts three jobs; each runs the core set plus a fixed third of the sections, balanced by measured time
(≈ 18 min of sections each, ≈ 26 min per job). Evidence of a FULL run = all three green on one commit, each log saying
"SMOKE MODE: FULL (shard n/3)", and a self-test that the three lists together are exactly all sections (nothing skipped,
nothing twice). Same Actions minutes as one long job, about a third of the waiting time, and a flaky shard is re-run alone.
Draft split (to verify in P4-17a, keeping sections that share state together, e.g. P4-11 + P4-12, P4-13 + P4-13b):
- Shard 1: B03a, B03b, B04a, B04b, B05a, B12-B14, B15-B16, B17, B18, B19, B20, B21
- Shard 2: B22, B23, B24, B25, P4-02, P4-03, P4-04, P4-05, P4-07, P4-10m, P4-11, P4-12, P4-12b
- Shard 3: P4-09b, P4-10, P4-13, P4-13b, P4-14b, P4-15, P4-16, P4-17, Screenshots

**Proposal B:** one job with the limits raised to ≈ 75 / 90 min. Smallest change, but one late flake costs the whole hour
and it is over the "ask before a run longer than about an hour" line (rule 26).

Both change RELEASE_GATE.md's definition of a FULL run (Proposal A) or a workflow limit, so the owner decides (§7).
**Update paths:** shard runs start from the previous Hobbies Test build as now; proposal: one shard starts from
**Hobbies Test 228** (`[smoke-from:hobbies-test-228]`, the Phase-3 baseline), so the phase also proves the direct
Phase 3 → Phase 4 update (C08) without an extra run. To confirm in P4-17a that every section of that shard tolerates it.

## 6. G18 checklist and benchmark proposal
**Benchmark (emulator, same runner, Hobbies Test 228 vs the final Phase-4 build, one P4-17b run, numbers in the log):**
| Measure | Method | Proposed threshold (owner approves) |
|---|---|---|
| Cold / warm start | `am start -W` TotalTime, 10 runs each, p50 / p95 | No p50 regression above 15 % vs 228 unless explained; kit target A44 < 2 s is checked on the phone (owner feel + one stopwatch-free check: first screen usable without waiting) |
| +1 feedback | Test hook: input → visible count, and → durable commit, 20 runs | Visible ≤ 100 ms p95 on the emulator; success never shown before the save |
| Navigation | Scripted interaction count on fixed paths | Find a title ≤ 3, timer start/stop ≤ 2, collection/Workshop ≤ 2, no path needs the Hero scene |
| Frames | `dumpsys gfxinfo` on Home scroll and Hero scene, p95 frame time and jank % | **Relative only** (CI emulator has no real GPU): no clear regression vs 228 on Home; Hero scene judged on the phone |
| Offscreen | gfxinfo frame count while the app is in the background with the Hero scene open | 0 new frames (no idle frame loop offscreen) |
| Memory | `dumpsys meminfo` PSS after Home, Hero, Workshop | No growth above 25 % vs 228 without a reason (pictures, motion) |
| Large history | 2,000 pop-ups + long log fixture: outcome calculation and Stats open time | Below 1 s p95 on the emulator; no ANR |
| APK size | release asset size | Reported, no threshold |

**Physical walkthrough (owner phone, one combined test on the final Phase-4 Hobbies Test):** ≈ 15 short steps, built
from the reports' phone steps:
1. Install over the previous Hobbies Test; data unchanged; start feels quick.
2. Home: +1 and Undo on two moments, start/stop a timer, Continue bar.
3. Backup to the Drive folder and restore it (closes the A-F5 SAF item); pictures still open with mobile data off.
4. Hero: living scene (Cinematic/Gentle), favourite hobby and Cozy switch, D57 edge-to-edge unchanged.
5. AI Workshop and Art lab (Hobbies Test only) open; nothing can be paid from them.
6. Private box: unlock, and the habits / prayer screens shown apart from hobbies (P4-15); Basic-Fit check-in (P4-16).
7. Kobo switch, connected apps / metadata, release tracking screens open and read right.
8. Accessibility: largest text + small window, one-handed reach of +1/Undo/timer, system Back on every new screen,
   "Remove animations" respected, TalkBack on Stats, Weekly recap and one Home card.
9. Screenshots (owner phone, about 8): Home, Hero scene, Library, Workshop, Settings › Backup, habits, a large-text Home,
   one error/offline state. Compared with the approved references (P4-08 D105–D108, D146 motion).

Owner rule kept: phone screenshots only for visual review (no emulator screenshots for taste).

**Also in P4-17b:** RELEASE_GATE.md gets the missing phone-checklist sections P4-08 … P4-16 (copied from the reports),
the capacity sheet (§3 row C07) with the per-class disposition from P4-10 (hero, equipment, boss stages, world layers,
rarity proven; manga panel and AI sprite strips conditional → P5-08 keeps code puppet motion per D146, P6-02 needs manga
prompt work), INTEGRATION.md producer status (I01 slice, I02 P4-16, I10/I13 P4-15, I11 P4-03/06/07/11 golden
contracts, I14 P4-13), GATES.md stage updates, handover, then the ChatGPT phase-end audit and phase approval.

## 7. Owner choices this plan needs
**Decided 2026-12-13 17:11 UTC: "Approve as proposed" = D164** (items 1–3 below).

1. Split P4-17 into **P4-17a** (tooling + C06 slice, test-only code) and **P4-17b** (polish + phase acceptance).
2. Full run as **three parallel shards** (Proposal A) instead of one long job (Proposal B).
3. The G18 thresholds in §6 as the starting calibration (they can be tightened after the 228 baseline is measured).
Later, at P4-17b: the bounded polish fix list, the max delay per picture class (C07), and the phase approval.

## 8. Order of work (no time estimates, owner rule 2026-12-09)
P4-15a merged → (P4-15b) → P4-16 merged → **P4-17a** (design card if RISKY, build, two internal reviewers, targeted
run `[smoke-only:P4-17]`) → **P4-17b** (FULL run in shards + benchmark, phone test, registers, ChatGPT phase-end audit,
owner phase approval) → Phase 5. P4-17a's tooling part (sharding, DEFERRED test fixes) touches no app code and could be
built earlier, beside P4-16, if the owner wants (rule 18: separate branch, no shared contract).

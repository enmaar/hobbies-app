# P6-12 plan: Phase 6 polish and fantasy-world acceptance (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Risk:** LOW-RISK (D144): polish only, **no new data writes**. Any fix that needs a data, save or sync change becomes
its own child batch with its own label.
**Gates:** G06 (system visuals as a whole), G18 (phase visual, UX and behaviour acceptance). **Contracts:** C01, C06,
C11. **Inherited cases:** none primary (B48, B49 supporting clauses; the build reads them in
`registers/ORIGINAL_ACCEPTANCE_CASES.md`). **Kit files read** (sha256 equal to `v1.1/MANIFEST.tsv`): `prompts/P6-12.md`,
`specs/NARRATIVE_AND_WORLD.md`. Not read here: `specs/ANDROID_UX_AND_QUALITY.md` (build reads the interaction contract
and quality gates). **D-numbers:** none new.
**Dependencies:** P6-03, P6-04, P6-07, P6-08, P6-09, P6-10, P6-11 integrated.

## 1. Goal
Check the whole Phase 6 loop as one experience (hobby activity → reward → encounter → story → world → museum), fix
small visual and interaction rough edges, and close every fantasy integration seam before the phase ends.

## 2. Plan
1. **Seam reconciliation:** for each I-row touched in Phase 6 (I03, I04, I05, I06, I07, I08, I09, I12 producer side,
   I13, I14; `v1.1/INTEGRATION.md`) record producer,
   consumer, fixture result and status (ACTIVE / still PENDING with reason) in the report.
2. **Loop walkthrough on Hobbies Test** with a synthetic save: log → reward → vault → chapter → world change → museum
   row → collection progress → year view.
3. **Polish list** (bounded): art coherence across systems, shortcut reachability (every tracker action ≤ 1 tap from
   world screens), reading ergonomics, motion and sound defaults, offline completeness of collections and galleries.
4. **Performance:** frame-time and battery check of the world with a lower-quality battery mode (fewer particles, no
   blur, lower frame cap) and no frame churn when idle or off screen. The mode follows Android's battery saver
   (`PowerManager.isPowerSaveMode`) and the existing Motion setting, so **no new stored setting** (a new `UiPrefs` key
   would be a synced, backed-up write, against "no new data writes"); a manual switch, if wanted, belongs in a P6-05
   follow-up part.
5. **Evidence:** full emulator suite `[smoke]` as three shards (rule 22, phase end), unit tests, one ChatGPT phase-end
   audit (rule 19), and the owner's physical phone walkthrough with sign-off or a blocker list (G18).
6. Update DEFERRED with what is left; Phase 7 does not start without phase completion approval.

## 3. Acceptance criteria
1. Every Phase 6 I-row has a recorded status with evidence; no silent PENDING.
2. Walkthrough completes offline; no core tracker action slowed (time to +1 unchanged vs Phase 5 baseline).
3. Battery mode follows battery saver (Test hook forces it); idle world draws no frames (Test hook frame counter).
4. Full smoke suite green; ChatGPT audit done; owner sign-off or blockers listed.
5. No data writes added (diff check: no changes in save, backup, sync or reward code).

## 4. Owner stops
Phase visual acceptance (G18), the phone walkthrough, phase completion. **Design check:** One independent reviewer (fresh context, code + kit checked) 2026-12-15: 2 findings (0 H / 2 M / 0 L); all taken:
F1 (M) seam list missed I03, I08, I14 consumed by P6-01–P6-04 (§2.1).
F2 (M) a battery-mode switch would be a new synced/backed-up pref, against "no new data writes": follows system battery saver (§2.4, AC 3).

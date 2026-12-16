# P5-15 plan: Phase 5 polish and progression acceptance (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Risk:** LOW-RISK (D144). **Gates:** G06, G15, G18 (all OPEN; owner approves phase thresholds and sign-off).
**Contracts:** C01, C06, C11. **Non-consumer** (no paid calls). **Inherited:** B48/B49 supporting clauses only (their
primary cases belong to P7-09/P7-11/P7-12). **Depends on:** P5-02, P5-03, P5-05, P5-07, P5-09, P5-10, P5-14, P5-14b
all integrated. **Kit files read** (sha256 equal to MANIFEST): `prompts/P5-15.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md`
(C06, C11), `DECISIONS_AND_GATES.md`. **D-number:** D239.

## 1. Goal

Check the whole Phase 5 loop (hero creator, quests/raids, first win/vault, wardrobe, bosses, companions, cards) on a
real phone against the approved designs, fix small look-and-feel issues, keep Home and Continue fast, and record
honestly which producers still wait for Phase 6 consumers. No save, schema or reward change.

## 2. What it checks

1. **Flows** vs each approved design: creator (P5-04), quests/raids/goals (P5-02), first win/combo/tiers/vault (P5-03),
   wardrobe (P5-05), bosses (P5-06/07), companions (P5-09/10), cards, book, cabinet, crafting, packs (P5-11..14b).
2. **Speed:** cold start to Home, +1 to saved, Continue tap; compared with the P4-17 baseline (G18 thresholds, owner
   approves the numbers before the run).
3. **Calm:** no reward pop-up while driving or at bedtime (D187/D188), vault catches everything, reduced motion and
   Android "Remove animations" honoured, no sound/buzz at night.
4. **Accessibility:** TalkBack labels on new screens, touch alternatives to tilt, large font, all densities, landscape.
5. **Seams (C06):** every Phase 5 integration row and producer-only item listed with state (e.g. I08 vault -> P6-03
   cinematic still PENDING; story/region links shown as "coming later", never as done).
6. **Fix scope:** only bounded UI polish (spacing, text, motion timing). Anything touching data, rewards or sync becomes
   its own child batch, labelled by D144 (RISKY only for a migration/new backup format), and leaves this batch (C11 A16).

## 3. Evidence

- Unit tests green on the final commit (CI `Build APK`).
- **Full emulator suite** (phase end, rule 22 / D164): `[smoke]` as parallel shards on one commit (three; **six since D435**, see `P5-15_prep.md` §2); all
  green = one full run. It contains every P5 section (`P5-01`.. `P5-14b`) plus the core set.
- **ChatGPT phase-end audit** (rule 19): one pack covering Phase 5.
- Activation register and integration rows updated with the real state; producer-only items signed off by the owner.
- Acceptance: (1) each §2 flow checked against its design, deviations fixed or deferred in `DEFERRED.md`; (2) speed numbers
  within the owner-approved G18 thresholds; (3) calm/accessibility lines pass on emulator + phone; (4) no change to save,
  schema, rewards or sync in the diff; (5) every C06 seam listed with its true state.

## 4. Owner phone session (one evening, D198/D165)

Short, tap by tap, only what the emulator can't prove: look and feel of card tiers, boss and hero art, sprite and card
motion on the real screen, a drive in the car with the app open (nothing pops up; vault holds it), bedtime check, one
real +1 and Continue for timing feel, TalkBack spot check on the card book. The report names the emulator lines that
cover the rest. Ends with the Phase 5 sign-off question (G18) as an owner stop.

## 5. Decision

| D | Question | Pick | Type |
|---|---|---|---|
| D239 | P5-15 shape | One LOW-RISK batch, no data changes; full sharded run (six shards since D435) + phase-end ChatGPT audit + one owner evening session; any data fix splits out as its own child batch (D144 label) | small (picked under D198) |

## 6. Design check

One independent reviewer (fresh context, code + kit checked) 2026-12-15: 2 findings (0 H / 0 M / 2 L); all taken:
F1 (L) "RISKY child" for any data fix conflicts with D144 -> child labelled by D144 (§2.6, D239);
F2 (L) no testable acceptance list -> five acceptance lines added (§3).

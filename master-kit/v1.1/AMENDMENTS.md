# Approved amendments to the adopted v1.1 kit

Each amendment governs only the future scope it names. The adopted Drive kit stays unchanged; just-in-time prompts must include every amendment that applies to their batch. Approved by the owner on 2026-12-07 (P4-01 acceptance and documentation-incorporation authorization, after independent reviews 9.2/10 and 9.7/10).

## AM-01 — N01 financial authority sequencing (required correction)
- **P4-09 is split** into **P4-09a Financial architecture approval** (DESIGN, read-only: journal model, F01–F06 rules, isolated non-production backend choice with any cost shown first, envelope/BUD-01 enforcement, restore/retry/idempotency) and **P4-09b Durable financial journal implementation and verification** (RISKY, isolated non-production backend, mock providers only, zero paid requests). G07 stays OPEN after both.
- **P4-10** (paid lab) may start only when: P4-09b is verified, C02 F01–F06 executed evidence is green, **and** the owner gives an explicit G07 spending approval naming the envelope. C02 is added to P4-10.
- **P4-13** extends the same journal authority, or migrates it with a tested loss-free migration: every historical charge, pending liability and budget balance carries over exactly. No second ledger.
- Parent ID, dependencies, gates, contracts, original cases and crosswalk rows are kept on both children.

## AM-02 — N02 one financial gateway for every generation path
- C02 and I14 apply to every batch classified in [INTEGRATION.md](INTEGRATION.md) as gateway, paid consumer or potential paid consumer (incl. P4-10, P5-01, P5-02, P5-04, P5-05, P5-07, P5-08, P5-09, P5-11, P5-12, P5-14, P5-14b, P6-01, P6-02, P6-03, P6-04, P6-05, P6-06, P6-07, P6-08, P6-09, P6-10, P6-11, P7-01, P7-06, AI Workshop manual requests in P4-13, and any future approved generation path).
- Every paid request, retry, background job, queue item and fallback goes through one gateway; no independent spending path.
- Entitlement producers never spend; cached-content readers never spend; **P7-07 widgets never trigger paid generation**.
- Verification needs both static checks and runtime authorization/dispatch verification (see INTEGRATION.md).
- No new feature and no spending permission is implied.

## AM-03 — N03 historical prompts and one register
- `master-kit/prompts/B26.md`–`B49.md` stay byte-identical and are historical (see [../prompts/README.md](../prompts/README.md)).
- EXECUTION_ORDER.md governs authorization and is the only live status register; the v1.1 roadmap governs scope and dependencies. No other file keeps a live P-batch status table.

## AM-04 — Privacy scope of owner decision 2
Public: habit features and their generic implementation. Not public: questionnaire history, actual routines, private records, real saves, credentials, screenshots, sensitive prompt wording. FQ05/G09/C04 unchanged.

## AM-05 — Acceptance safeguards
D32, D46 (as amended by D73) and D73 stay. No batch is accepted with an open critical financial, privacy or security failure, or a data-loss, corruption, update, restore or signing risk, whatever the score. Static test counts are never reported as executed tests. No runtime proof is marked complete without executed evidence.

## AM-06 — Legacy recovery is four separate checks
(1) synthetic Room 2 → candidate migration, (2) backup v2 → candidate exact restore, (3) ordinary Hobbies Test APK update, (4) the D71 new-certificate reinstall (isolated real-save copy first, then the phone with explicit owner approval). Never merged into one tick box; all existing release blockers and actual-phone checks stay ([../RELEASE_GATE.md](../RELEASE_GATE.md)).

## AM-07 — Mandatory direct legacy tests in P4-02 (owner, 2026-12-07, P4-02 authorization)
- P4-02 **must** include a direct synthetic Room v2 → v7 migration test (records and relationships preserved) and a direct backup format v2 → v11 exact-restore test, plus previous Hobbies Test update compatibility and older-version refusal of newer backups. These are no longer provisional.
- P4-02 corrects the stale `.github/test-batch` label.

## AM-01 clarification — verified financial authority (owner, 2026-12-07)
P4-09b is the **verified** financial authority before any paid activation: G07, P4-10's dependency and I14 all point to it (see [GATES.md](GATES.md) G07 note, [ROADMAP_INDEX.md](ROADMAP_INDEX.md) P4-10/P4-13, [INTEGRATION.md](INTEGRATION.md) I14). P4-13 extends that authority; it never adds a second ledger. No spending permission is implied.

## Proposed, NOT adopted (provisional until a separate owner approval)
- All other batch splits from the P4-01 report (P4-03, P4-04, P4-07, P4-12, P4-13, P4-14, P4-15, P4-16, P4-17, P5-06, P6-04, P6-05, P7-09).
- Moving G13/G24 read-only feasibility earlier; P4-03b depending on a rule 10 (Kobo) amendment.

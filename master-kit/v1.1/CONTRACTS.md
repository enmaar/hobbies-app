# v1.1 corrective contracts (index)

> Index only. The full, immutable adopted specification is the private Master Kit v1.1 in the owner's Drive (see [README.md](README.md)). Approved amendments ([AMENDMENTS.md](AMENDMENTS.md)) govern the future scope they name. Live status and authorization live only in [../EXECUTION_ORDER.md](../EXECUTION_ORDER.md).

Source (full binding text): `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (sha256 `7bfd7ac385ec…`). Related specs: `specs/AI_GENERATION_AND_BUDGET.md` (sha256 `e4b1b9b7f321…`), `specs/ARCHITECTURE_AND_DATA.md` (sha256 `28c4f030de44…`).

| Contract | Title | Batches citing it in the source registry |
|---|---|---|
| C01 | Staged approval and read-only entry (A01/A02) | P4-01, P4-02, P4-03, P4-04, P4-05, P4-06, P4-07, P4-08, P4-09, P4-10, P4-11, P4-12, P4-13, P4-14, P4-15, P4-16, P4-17, P5-01, P5-02, P5-03, P5-04, P5-05, P5-06, P5-07, P5-08, P5-09, P5-10, P5-11, P5-12, P5-13, P5-14, P5-14b, P5-15, P6-01, P6-02, P6-03, P6-04, P6-05, P6-06, P6-07, P6-08, P6-09, P6-10, P6-11, P6-12, P7-01, P7-02, P7-03, P7-04, P7-05, P7-06, P7-07, P7-08, P7-09, P7-10, P7-11, P7-12, P7-13 |
| C02 | Non-rewindable financial authority (A03) | P4-09, P4-10 (owner clarification 2026-12-07: every paid lab request goes through the P4-09b journal), P4-12, P4-13, P6-01, P6-04, P7-01, P7-08, P7-12 |
| C03 | Consistent snapshot and recovery across stores (A04) | P4-11, P4-12, P4-13, P5-14b, P7-08, P7-12 |
| C04 | Private prayer projection adversary model (A05) | P4-12, P4-15, P6-04, P7-04, P7-05, P7-06 |
| C05 | Unified reward and correction contract (A06) | P4-07, P4-14, P4-15, P4-16, P5-01, P5-02, P5-03, P5-06, P5-07, P5-09, P5-10, P5-11, P5-13, P5-14, P6-01, P6-02, P6-08, P6-09, P6-11 |
| C06 | Early vertical slice and activation boundary (A07) | P4-13, P4-16, P4-17, P5-01, P5-03, P5-04, P5-05, P5-06, P5-07, P5-08, P5-09, P5-10, P5-13, P5-15, P6-01, P6-02, P6-03, P6-04, P6-05, P6-06, P6-07, P6-08, P6-09, P6-10, P6-12, P7-01, P7-02, P7-06, P7-10, P7-11 |
| C07 | Whole-life capacity and feasibility (A08) | P4-01, P4-08, P4-10, P4-17, P7-09 |
| C08 | Incremental contracts and migration proof (A09) | P4-02, P4-03, P4-04, P4-05, P4-06, P4-07, P4-11, P4-12, P4-13, P4-15, P5-03, P5-06, P5-11, P7-04, P7-05, P7-06, P7-12 |
| C09 | Isolated background validation (A10) | P4-02, P4-05, P4-09, P4-13, P4-15, P6-03, P7-02, P7-07, P7-09, P7-12 |
| C10 | Release compatibility and recovery rehearsal (A11) | P4-01, P7-04, P7-11, P7-12, P7-13 |
| C11 | Scope and evidence corrections (A12–A16) | P4-01, P4-02, P4-03, P4-04, P4-05, P4-06, P4-07, P4-08, P4-09, P4-10, P4-11, P4-12, P4-13, P4-14, P4-15, P4-16, P4-17, P5-01, P5-02, P5-03, P5-04, P5-05, P5-06, P5-07, P5-08, P5-09, P5-10, P5-11, P5-12, P5-13, P5-14, P5-14b, P5-15, P6-01, P6-02, P6-03, P6-04, P6-05, P6-06, P6-07, P6-08, P6-09, P6-10, P6-11, P6-12, P7-01, P7-02, P7-03, P7-04, P7-05, P7-06, P7-07, P7-08, P7-09, P7-10, P7-11, P7-12, P7-13 |

C02 acceptance F01–F06 (financial journal never rewound by a game restore; no over-reservation across workers/caps; no uncontrolled retry after crash/ambiguous delivery; reinstall/new phone/provider switch/manual console/credential compromise; month and initial→operational transitions with late or uncertain liabilities; inaccessible journal fails closed) are binding as written in the source.

Amendments AM-01 (N01) and AM-02 (N02) extend C02 to every batch listed in [AMENDMENTS.md](AMENDMENTS.md); the source list above is unchanged.

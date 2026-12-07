# Master Kit v1.1 — authority model and file manifest

Adopted 2026-12-07 by the owner (P4-01 accepted; documentation incorporation authorized). This folder is an **index**, not the specification.

## Where things are authoritative
| What | Authoritative home | Notes |
|---|---|---|
| Full v1.1 specification (9 root docs, 8 specs, 10 registers, 58 batch prompts) | The owner's **private** Drive folder "Hobbies_Ultimate_Master_Development_Kit_v1.1" (read only, immutable as adopted) | Never copied wholesale into this public repository. Claude reads it through the Google Drive connector. |
| Approved amendments to future scope | [AMENDMENTS.md](AMENDMENTS.md) | Govern only the scope they name; later explicit owner amendments are added there. |
| Live status and authorization of every P-batch | [../EXECUTION_ORDER.md](../EXECUTION_ORDER.md) | The **only** live status register. |
| Scope and dependencies | v1.1 roadmap (Drive `ROADMAP_REVISED.md`, `registers/BATCH_REGISTRY.json`), indexed in [ROADMAP_INDEX.md](ROADMAP_INDEX.md) | Index has no status column on purpose. |
| Permanent operational rules | root [`CLAUDE.md`](../../CLAUDE.md) and [`master-kit/CLAUDE.md`](../CLAUDE.md) | |
| Accepted history B01–B25 | existing master-kit files and `reports/` | Unchanged. |
| Private sources (13 archived documents + 7 images) | Drive `private_sources/` only | Not indexed by content here. Their own hash list is Drive `registers/SOURCE_SHA256.txt` (sha256 of that list: `674f02cbe44c064a8071d2684393c77daf30525c63e6abe3063a5372dd254ce6`). |

Precedence for future work: (1) owner's latest explicit decision (DECISIONS.md, AMENDMENTS.md) → (2) the adopted Drive kit → (3) older repository plans (B26–B49, historical). Accepted B01–B25 behaviour and the permanent rules in root `CLAUDE.md` stay in force unless an amendment names them.

## Index files
| File | Content | Counts (must equal source) |
|---|---|---|
| [ROADMAP_INDEX.md](ROADMAP_INDEX.md) | batches: ID, risk, deps, gates, contracts, integration rows, cases, old batches | 58 + 2 N01 children |
| [GATES.md](GATES.md) | staged gates, FQ decisions, budget policy | G01–G27, FQ01–FQ15, BUD-01 |
| [CONTRACTS.md](CONTRACTS.md) | corrective contracts | C01–C11 (+ F01–F06 under C02) |
| [INTEGRATION.md](INTEGRATION.md) | integration rows + AI consumer roles (AM-02) | I01–I14; 59 batch roles |
| [ACCEPTANCE_CASES.md](ACCEPTANCE_CASES.md) | binding original acceptance cases | 75 |
| [CROSSWALK.csv](CROSSWALK.csv) | every ID → v1.1 destination | 73 requirements, 24 historical batches, 44 deferred, 12 owner ideas, 40 suggestions (S06, S14 rejected), 15 FQ, 75 cases |
| [MANIFEST.tsv](MANIFEST.tsv) | version/hash manifest of the 85 normative files (path, size, time, SHA-256; no Drive ids) | 85 |
| [AMENDMENTS.md](AMENDMENTS.md) | approved amendments | AM-01 … |

## Integrity rules
- **Manifest:** [MANIFEST.tsv](MANIFEST.tsv) lists every normative file by its path in the Drive kit, with size, Drive modified time and SHA-256, taken 2026-12-07 from the Drive copy (sizes verified equal to Drive). Since P4-02 (owner, 2026-12-07) it holds **no Drive file identifiers**: the private lookup table (path → Drive id) is kept outside this repository, in the owner's private project files. Earlier history still shows the ids; they grant no access (the kit is shared with the owner only; checked 2026-12-07) and history is not rewritten. `registers/QUESTIONNAIRE_INDEX.md` is listed by hash only: its content (original questionnaire answers) stays private.
- **Before each batch:** re-download the files that batch uses and compare SHA-256 with the manifest. A mismatch means the kit changed: stop and ask the owner (an intentional change becomes a recorded amendment and a manifest update).
- **Stop rule:** if a required authoritative specification cannot be accessed (Drive unavailable, file missing, hash mismatch), stop the affected work and report. Do not reconstruct a specification from memory or from this index.
- **Just-in-time prompts:** written only for a batch the owner has authorized (recorded in EXECUTION_ORDER.md). They copy the batch's adopted scope, acceptance criteria, gates, contracts, original cases and integration rows **verbatim** from the Drive source, add every applicable amendment, and pass a privacy check before commit. No summarising away requirements.
- **Privacy:** public files hold only approved, privacy-safe specifications and references. Habit features (prayer, fitness) and their generic implementation may be public (owner decision 2026-12-07). Never public: original questionnaire answers, sensitive prompt wording, actual routines or times, private records, real saves, credentials, keys, tokens, screenshots, identifying owner details. FQ05, G09 and C04 private-data inference protections are unchanged.

## Historical exports
`master-kit/ROADMAP.csv` and `master-kit/REQUIREMENTS.csv` are **historical v1.0 exports** (last updated for B01–B25). They are kept unchanged for traceability and are not maintained for v1.1: the live register is [../EXECUTION_ORDER.md](../EXECUTION_ORDER.md), scope is [ROADMAP_INDEX.md](ROADMAP_INDEX.md), and ID mapping is [CROSSWALK.csv](CROSSWALK.csv).

# P7-03 design: Mihon supported integration feasibility (early, paper only)

**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** G24 (bounded integration or fork only with evidence; otherwise an approved manual fallback). OPEN.
**Contracts:** C01, C11. NON-CONSUMER (no paid path). **I-rows:** none.
**Inherited cases:** no primary cases; supporting clauses of B45, B47 (crosswalk) reported per clause.
**Kit files read** (Drive, sha256 equal to MANIFEST): `prompts/P7-03.md`, `DECISIONS_AND_GATES.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/ANDROID_UX_AND_QUALITY.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`.
**D-numbers:** D275–D276.

## 1. Goal
Find out, from current primary evidence, whether Mihon offers a supported way to add a manga to the library and download
chapters from another app. If yes and the owner approves, use it. If not, give an honest manual path: Hobbies opens the
exact title (or source page) in Mihon and the owner taps Add / Download there. No accessibility tapping for add or
download, no scraping of sources, no "downloaded" claim Hobbies can't prove.

## 2. What exists today
- `system/AppLinks.kt`: opens Mihon with its public intent actions `eu.kanade.tachiyomi.SEARCH` (extra `query` = title),
  `SHOW_LIBRARY` and `SHOW_RECENTLY_READ`; the package name is a setting (`mihonPackage`, `data/Prefs.kt`).
- `system/MihonOpener.kt`: with the scroll catcher (accessibility helper) on, it types the title into Mihon's *library*
  search and taps the match, to land on the owner's own copy. This is the existing B-era "open" feature; it never adds
  or downloads anything.
- Progress comes in through AniList (`data/ConnectedApps.kt` ANILIST; Mihon syncs to AniList), with the B21 reread gate.
- Owner idea "Mihon auto-download" (idea pack 2026-12-05, `reports/PHASE3_CLOSEOUT.md`).
- Known from repo notes only (to re-verify, not assumed): Mihon has no documented intent to add a manga to the library or
  start a download; installed extensions may register their source URLs, so opening a source link can land on the
  manga page inside Mihon.

## 3. Design
**Step 1, read-only research (no code).** Check Mihon's current source (manifest intent filters, deep-link activity,
any content provider or broadcast), release notes and site docs at a named release tag; record the date, tag and file
paths as evidence. Same for fork health (Mihon itself, and whether any maintained fork exposes an add/download API).
Also check extension/source terms: Hobbies never fetches source pages itself.
**Step 2, outcome by evidence.**
- *A supported add/download contract exists:* a "Get in Mihon" action calls it, then shows "Sent to Mihon"; Hobbies
  never marks anything downloaded (it can't see Mihon's storage). Progress still arrives only via AniList.
- *No supported contract (expected):* "Open in Mihon" on the manga Detail page and on P7-01 discovery cards:
  (1) if the owner pastes a source page link in the sheet, open it (extension link handling; not stored); (2) else the
  existing `SEARCH` intent with the exact title; (3) Mihon missing → a short card with the Mihon site link and "Install Mihon, then try again".
  A one-line hint says "In Mihon, tap Add to library, then Download". Offline: Mihon handles it; Hobbies adds nothing.
- *Fork:* only an owner-approved, bounded feasibility note (maintenance, signing, updates); never built in P7-03 without a
  separate GO.
**Data.** No new records, ids, backup fields or sync rows. The title's `source` / `externalId` (`data/Model.kt:101-102`)
are metadata ids (AniList, Open Library…, `net/Metadata.kt:110-194`), not Mihon source URLs, so they are not used as
links; a stored source URL would be a new item field and is out of scope (no format change). No rewards involved (rule 5 untouched).
**Accessibility helper (D276).** `MihonOpener` stays as it is (opening only). It is never extended to tap Add or Download.
**Calm and privacy.** No background action, no notification, no car or bedtime prompt; only the title or source link is
passed to Mihon. No money.

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P7-03 research | Primary-evidence feasibility note (read-only) | DESIGN | 2 internal | G24 disposition card (D275) |
| P7-03 build | "Open in Mihon" / "Get in Mihon" action + fallbacks | LOW-RISK | 2 internal | combined phone test (real Mihon) |
Can be **combined** with the P7-01 build (D199 rule 4): same screens (Detail, discovery card), a few lines of code. If
P7-01 is already merged, it goes into the P7-02 build or stands alone.

## 5. Acceptance criteria and evidence
1. Research note names Mihon release/tag, files and date for every claim; no claim from memory.
2. With a supported contract: the call is exactly that contract, and no state says "downloaded".
3. Without: source-URL link, title search, Mihon-missing and wrong-source cases each have a unit test on the built intent
   and a test-hook check; wrong or missing source falls back to title search.
4. No accessibility action is added (static check: `MihonOpener` unchanged or only narrowed).
5. No network fetch of manga sources by Hobbies (static check).
6. Owner phone step: real Mihon opens on the right title; the hint text is correct.
Emulator section `[smoke-only:P7-03]` (core set + intent checks; Mihon itself is not installed on the emulator).

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D275 | G24 disposition if no supported add/download exists | **A (recommended): supported links + manual Add/Download in Mihon.** B: also fund a bounded fork feasibility study (no build). C: drop the Mihon action | OWNER CARD: scope (G24 gate approval) |
| D276 | Existing accessibility "open in library" helper | Keep as is for opening only; never used to add or download | small (picked under D198) |

## 7. Traceability
| Prompt clause / case / row | Section |
|---|---|
| Verify supported API/deep links, terms, fork sustainability | §3 Step 1, AC1 |
| Add/download via supported mechanism if approved | §3 Step 2, AC2, D275 |
| Exact title/source link + manual fallback | §3 Step 2, AC3 |
| No accessibility tapping, no source scraping | D276, AC4, AC5 |
| Wrong/missing source, offline, no phantom downloads | AC2, AC3 |
| Idea-A9 (Mihon auto-download) | §1, D275 |

**Depends on unwritten designs:** none (P7-01 design is in `P7-01-02_design.md`).

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 1 finding (H0/M1/L0); all taken:
F1 "known source URL" does not exist: `source`/`externalId` are metadata ids, not Mihon source links; step (1) now uses
only a pasted link, never stored (§3 Step 2, Data).

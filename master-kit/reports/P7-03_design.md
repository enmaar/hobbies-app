# P7-03 design: Mihon supported integration feasibility (early, paper only)

**Status:** DESIGN (paper only). Early design written 2026-12-15 by the roadmap planning thread; **Step 1 research done
2026-12-15** ([P7-03_research.md](P7-03_research.md): no supported add/download contract in Mihon v0.21.3 or `main`, nor
in the Komikku / TachiyomiSY forks), §3 Step 2 updated with the exact intents. Earlier status line: picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** G24 (bounded integration or fork only with evidence; otherwise an approved manual fallback). Disposition APPROVED by the owner = D275 A (2026-12-15 23:39 UTC: supported links + manual Add/Download; no fork). Gate stays OPEN until the build's evidence.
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
- Verified 2026-12-15 (research note §2–§3): Mihon has no intent, provider or broadcast to add a manga to the library
  or start a download. A source page link sent as `ACTION_SEARCH` / `SEND` opens that manga's page when an installed
  extension implements `ResolvableSource`; otherwise Mihon runs a global search with the text.

## 3. Design
**Step 1, read-only research (no code).** Check Mihon's current source (manifest intent filters, deep-link activity,
any content provider or broadcast), release notes and site docs at a named release tag; record the date, tag and file
paths as evidence. Same for fork health (Mihon itself, and whether any maintained fork exposes an add/download API).
Also check extension/source terms: Hobbies never fetches source pages itself.
**Step 2, outcome by evidence.**
- *A supported add/download contract exists:* a "Get in Mihon" action calls it, then shows "Sent to Mihon"; Hobbies
  never marks anything downloaded (it can't see Mihon's storage). Progress still arrives only via AniList.
- *No supported contract (expected):* "Open in Mihon" on the manga Detail page and on P7-01 discovery cards:
  **The sheet:** "Open in Mihon" opens a small bottom sheet with the title, an optional "Source link" text field (never
  pre-filled from the clipboard) and one button; what is typed is discarded when the sheet closes. Before any new path
  starts, `MihonOpener.cancel()` drops a pending helper request (it stays live 15 s, `MihonOpener.kt` l.19, l.29–31).
  (1) if a link is pasted: one pure function (e.g. `mihonTarget(paste, title)`) trims it and accepts it only if it is
  one `http`/`https` URL, at most 2,048 characters, one line, without user info (`user:pass@`); the fragment is
  dropped (accepted loss for the rare `#`-routed site: Mihon then runs a global search). Anything else falls back to (2). A valid link is sent as `Intent(ACTION_SEARCH).setPackage(pkg)` +
  `NEW_TASK` + extra `query` = the link (pkg = `mihonPackage`, so forks with the same filter work; Mihon's `MainActivity`
  also handles it). Mihon opens the manga page (reader for a chapter link; the owner's existing library entry if it is
  already there) when an extension built for the installed Mihon's API can resolve it, else runs a global search. The
  link is never stored or logged; any error text goes through `system/Redact.kt`. (2) else the existing
  `eu.kanade.tachiyomi.SEARCH` intent with extra `query` = the exact title (global search). The
  `eu.kanade.tachiyomi.SEARCH` action never resolves links, so a link must not go out with it. If starting (1) fails,
  try (2); if that fails, `Launcher.open` (the existing pattern, `AppLinks.kt` l.97).
  **Where:** every "Open in Mihon" shows the sheet. For a title that is the QUICK pick or in its Up next, an empty link
  field runs today's `openMihon` (helper lands on the owner's copy); for discovery cards and other titles it runs (2).
  (3) Mihon missing → a short card with the Mihon site link and "Install Mihon, then try again".
  A one-line hint says "In Mihon, tap Add to library, then Download. No result? Use title search". Offline: Mihon handles it; Hobbies adds nothing.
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
3. Without: the pure `mihonTarget` decision has unit tests for a valid link (→ `ACTION_SEARCH` + `query`), title only
   (→ `eu.kanade.tachiyomi.SEARCH` + `query`), non-http text, `javascript:`/`intent:` schemes, multi-line, too long,
   user info and fragment (all but the valid link → title search). The real `Intent` (action, package, extra, flags) and
   the Mihon-missing and start-failure fallbacks are checked through a Hobbies Test hook in `[smoke-only:P7-03]`
   (tests assert action and extra, not the component; the hook injects a failing starter for the start-failure case). A link no extension resolves is Mihon's own behaviour: owner
   phone step only.
4. No accessibility action is added (static check: `MihonOpener` unchanged or only narrowed), and every new path calls
   `MihonOpener.cancel()` before it starts.
5. No network fetch of manga sources by Hobbies (static check).
6. Owner phone step (names the Mihon version on the phone): real Mihon opens on the right title; a source link of a
   manga already in the library opens that entry; the hint text is correct.
Emulator section `[smoke-only:P7-03]` (core set + intent checks; Mihon itself is not installed on the emulator).

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D275 | G24 disposition if no supported add/download exists (research: none exists) | **OWNER CHOSE A (card 2026-12-15 23:39 UTC). A (recommended): supported links + manual Add/Download in Mihon; the build runs as LOW-RISK under D144 (the kit's RISKY label predates D144; no save, backup, migration or signing change).** B: also fund a bounded fork feasibility study (no build). C: drop the Mihon action | OWNER CARD: scope (G24 gate approval) |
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

**Research outcome (2026-12-15):** expected case confirmed, see [P7-03_research.md](P7-03_research.md) §5. Two ideas
from the research are not in scope and went to DEFERRED ("P7-03 research"): reading Mihon's own automatic backup for
offline progress, and a library-filter intent (Mihon has none). Writing a `.tachibk` to add a manga is rejected
(touches another app's data for one tap saved).

**Depends on unwritten designs:** none (P7-01 design is in `P7-01-02_design.md`).

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 1 finding (H0/M1/L0); all taken:
F1 "known source URL" does not exist: `source`/`externalId` are metadata ids, not Mihon source links; step (1) now uses
only a pasted link, never stored (§3 Step 2, Data).

## 9. Research review (rule 19, DESIGN)
Two fresh-context reviewers, 2026-12-15, given the diff, the Mihon source (v0.21.3 + `main` `2cf5477`) and the Hobbies
code, not each other's findings. Round 1: A 8.7, B 8.5 (16 findings, H0/M5/L11: API change between v0.21.3 and `main`,
link reaches the owner's library entry, link-path side effects, fork pins, citations; AC3 testability, pasted-link
privacy rules, `MihonOpener.cancel()`, start-failure fallbacks, chapter links, Detail routing, risk label, sheet). All
taken. Round 2 (final, verified on this text): **A 9.4, B 9.3**, all round-1 items fixed; 7 new LOW notes (citations,
fragment loss, "Where" wording, injectable starter) applied without another round. R1–R6: no records, writes, rewards,
imports or IDs; privacy checked (public facts only). Delegated technical acceptance of the research (D110); the G24
disposition stays the owner's D275 card.


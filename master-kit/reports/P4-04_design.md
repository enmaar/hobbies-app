# P4-04 — Metadata, connected apps and honest recommendation ranking: design and test plan

**Status:** design for owner approval (G02 stage "proposal", P4-04 half). P4-04 AUTHORIZED 2026-12-08 00:30 UTC (owner:
"GO step 2 + P4-04"; RISKY). Nothing below that changes behaviour is built before the owner approves it. Base:
`integration` at `6555ae3` (P4-03 folded; D109 backup format 12; D110 Fast plan 2.0 effective).

## 0. Authorization record (C01)
| Field | Value |
|---|---|
| Owner instruction | "GO step 2 + P4-04" (2026-12-08 00:30 UTC, after the coordinator's P4-04 proposal) |
| Gate / stage | G02 (tracker amendments): OPEN → this document is the P4-04 proposal ("safe metadata matching, optional HttpFetch and IGDB setup"); implementation only after owner approval; proof (source / matching / key tests, emulator) collected after the work, before acceptance |
| Scope | DEF-14, DEF-22, DEF-23, DEF-24, DEF-28, DEF-30, DEF-32 (the seven deferred items the kit assigns to P4-04), with failing-first fixtures per sub-scope |
| Out of scope | Room schema, backup format (stays 12), sync / connector / web wire contracts, rewards, live Supabase (rule 8, D85), `main`, real saves, spending, any new key or provider account, the safety-tools PR files (`.claude/`, hooks, skills) |
| Spec files (hash-verified against `master-kit/v1.1/MANIFEST.tsv`, 9/9 match) | `prompts/P4-04.md`, `specs/AUDIT_CORRECTIVE_CONTRACTS.md` (C01, C08, C11), `specs/ARCHITECTURE_AND_DATA.md` §§1–6, `DECISIONS_AND_GATES.md` (G02), `registers/ORIGINAL_BATCH_CROSSWALK.md`, `registers/ORIGINAL_ACCEPTANCE_CASES.md`, `registers/INTEGRATION_ACTIVATION.md` (I13), `registers/REQUIREMENTS_RECONCILED.md`, `registers/DEFERRED_RECONCILED.md` |
| Primary original cases | none (B28/B29 → P5-02, B42 → P6-10, B45 → P7-04…P7-06). This batch only keeps their supporting clauses true: unknown estimate never invented (B28-T01), totals equal underlying records (B42-T02), no cross-client wire change (B45-T01/T03) |
| Trace | B28, B29, B42, B45; O02, O03, O14, O17, O19, A11, A17, A18; DEF-14, 22, 23, 24, 28, 30, 32; C01, C08, C11; I13 |

## 1. What the code does today (checked on `6555ae3`)
| DEF | Finding in the code |
|---|---|
| **DEF-14** Connected apps page | One long page: "Your apps" card, then a long "App links" list (AniList, Trakt, Listen, Steam, PlayStation) with instructions as grey paragraphs, then a separate "Game info" card mixing the RAWG key and the IGDB key. No overview of what is set up; status only for services that have synced. |
| **DEF-22** Share by name | `LinkLookup.byName` takes the **first** search result as the match (`FOUND`). For store links, YouTube and Goodreads-without-id the title and cover of that first match are filled in. The person sees it and can change it, but a wrong first match ("Dune" → another edition, a remake) is one tap from being saved. IMDb movie links and store links without a name end with an empty title and a generic note. |
| **DEF-23** Add search transport | The normal Add search, "Refresh info" and the TVmaze season look-up still use `LegacyFetch` (no size cap, follows any redirect). Quick add already uses `HttpFetch` (https only, 1 MB cap, same-host redirects) on the **same** service addresses. |
| **DEF-24** IGDB key | Optional; without it RAWG (rough) or your own length. The Twitch **client secret is sent inside the token URL** (`?client_secret=…`). No way to check a pasted key; a wrong key just gives no lengths. No key is built into the app (checked: `build.gradle.kts` has no RAWG/IGDB value). |
| **DEF-28** Ranking vs B20 data | What now's "Almost done" / "Only 2 episodes left" reads only **your own** totals. The B20 look-up counts (chapters out, aired episodes per season, minutes per episode, a verified game length) are ignored, so a manga with a looked-up chapter count is never "almost done", and a 45-min episode is treated as the 24-min default when you pick "15 min". |
| **DEF-30** Pop-up re-created | Rotation or Android restarting the app re-runs the card's planning (it contains a random choice), so the card can **switch suggestion** while the recorded catch keeps the first one. |
| **DEF-32** Future logs | Stats "Week / Month / Year" and the week recap count every log dated inside the period, also logs dated **later than now** (wrong phone clock, a log from another device). |

## 2. Proposed decisions (to approve)

### D111 — Connected apps page, one card per service (DEF-14)
- Top: a short **overview** with one line per service and a plain status: "✓ Connected", "Not set up", "⚠ Needs attention" (e.g. PlayStation code expiring, Listen access off), worked out by one tested function from what is saved.
- Below: **one card per service** (Mihon/AniList, Nuvio/Trakt, Listen, Steam, PlayStation, Game info: RAWG, Game lengths: IGDB). Each card: what it does (one line), numbered steps, the fields, its status. Cards for services that are set up start folded.
- Same controls, same saved values, same keys store; only the layout changes. Look stays the B11 design system.

### D112 — Name look-ups never pick silently (DEF-22)
- A look-up by **id** (Steam, AniList, MyAnimeList, IMDb series, Goodreads by id) stays as it is: it is the exact page.
- A look-up by **name** (store links, YouTube, Goodreads without id, "Find cover & info") uses the top match **only when it is clearly the one**: its title equals the searched name (same rule as the duplicate check) and no other match has that same title. Otherwise the draft shows **"Which one is it?"** with the matches (year, creator, source shown) plus "Add without info".
- While a draft waits for that choice, **Add is blocked for that draft** until you tap a match or "Add without info". So an ambiguous match is never saved without your tap. Typing your own title keeps working as today.
- Links with no name (IMDb movies, store links without a name) say plainly what to do: "IMDb movies aren't in the free databases: type the title" / "This page shares no name: type the title".

### D113 — One safe transport for every title search (DEF-23)
- The normal Add search, "Refresh info" and the TVmaze season look-up move to `HttpFetch`; `LegacyFetch` is removed. All their addresses are already https and already work through `HttpFetch` in Quick add. Benefit: no huge answers, no redirects to other sites, one code path to test.

### D114 — IGDB stays optional; secret never in an address; "Check key" (DEF-24)
- Keep IGDB optional with **your own** free Twitch key (no shared or built-in key; no spending). Without it: RAWG rough average or your own length, as today.
- The Client ID and Secret go in the **request body**, never in the address (addresses can end up in logs).
- New **"Check key"** button: one token request, answers "Works ✓" or "Twitch didn't accept this key". The key is never shown, logged, put in an error text, a backup or a sync row (secrets store, as today).

### D115 — Ranking reuses look-up lengths, honestly (DEF-28)
- "Almost done" and "Only N left" also use the **B20 look-up counts** where you entered none: chapters out (manga, audiobook), aired episodes per season (shows). Your own numbers always win (manual override, B20).
- A show **still airing without a known plan** never gets "Only N left" from a look-up (unknown stays unknown).
- Games: "Almost done" from a length only when that length is **your own or HIGH/MEDIUM confidence** and you are 85 %+ through; a LOW-confidence or missing length gives no claim (missing stays missing, never 0).
- "Fits 15 min" uses the looked-up minutes per episode when yours is empty.
- Ranking stays a suggestion only: no reward, XP or saved data depends on it (rule 5 untouched).

### D116 — A pop-up keeps the suggestion it first showed (DEF-30)
- The card saves what it shows (style, title id, moment, reason) when Android re-creates it (rotation, or the app restarted in the background) and shows **the same** suggestion again instead of planning anew. The recorded catch is never written twice.
- If that title meanwhile became ineligible (finished, deleted, moment switched off), the card falls back to the calm "Quick pause" without recording again.
- Phone-only as before (D78): nothing new is stored in backups or sync.

### D117 — Period statistics never count the future (DEF-32)
- Stats Week / Month / Year / All time, the week view and the Sunday recap leave out logs and finish dates **later than now**. They are not deleted or changed; they count once their time has come. Totals still equal the underlying (non-future) records.

## 3. Risk, data and contracts
- **Classification: RISKY** (it changes how Quick add decides what gets saved, and the metadata transport). No Room version, no backup format change (stays 12), no new stored field, no ID change, no reward change, no sync / web / connector wire change (C08: no shared contract changes, so no new cross-client golden cases; the existing P4-03 golden cases must still pass).
- Privacy (rule 16): fixtures use invented titles only; no keys, no real saves, no screenshots in the repo.
- Rollback: each sub-scope is a separate commit; reverting one does not touch data.

## 4. Test plan (failing-first per sub-scope)
| Sub-scope | Unit tests (written to fail on `6555ae3` first) | Emulator (Hobbies Test hooks) |
|---|---|---|
| A. Connected apps (D111) | status rules: none / connected / needs-attention per service | Connected apps page opens, overview shows statuses |
| B. Share / metadata (D112, D113) | ambiguous name → CHOOSE + Add blocked; exact single match → FOUND; id look-up unchanged; pick / "Add without info" unblocks; IMDb movie / nameless notes; save re-check still refuses an un-chosen draft; Metadata uses `HttpFetch` (recorded answers) | share a store link with an ambiguous name: Add blocked until a choice; one with a unique name: filled |
| C. Keys (D114) | token request body carries id/secret, URL does not; error texts never contain the secret; no fallback key; Check key result texts | Check key with a fake key → "didn't accept" (no network secret used) |
| D. Ranking (D115) | look-up chapters/episodes give "Only N left"; own counts win; airing-without-plan gives none; game LOW / missing length gives none, HIGH gives "Almost done"; looked-up episode minutes change "Fits 15 min"; accepted B22 cases unchanged | What now shows "Only 2 chapters left" for a fixture manga with look-up chapters |
| E. Pop-up (D116) | snapshot round trip; replay = same plan; ineligible title → calm fallback; no second record | open the card, rotate / recreate: same title, one catch |
| F. Stats (D117) | a future log and a future finish are left out of Week/Month/Year/All and recap; past ones unchanged | Stats week total with a future-dated fixture log |
| Core set (D32) | all unit tests | install, update over Hobbies Test 244, startup, +1, backup/restore round trip |

Then two fresh-context reviewer subagents (both ≥ 9.0), report, ChatGPT prompt, owner phone checklist (D110: RISKY = one external ChatGPT review + phone test).

## 5. Estimate
Build + tests ~4–6 h, CI + emulator ~1 h, internal reviews + fixes ~1–2 h. Realistic total **7–9 h** of work after approval.

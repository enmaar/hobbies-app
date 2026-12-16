# P7-04 + P7-05 + P7-06 design: hero sync decision, staging and web/Claude parity (early, paper only)

**P7-04 superseded in detail by [`P7-04_design.md`](P7-04_design.md) (2026-12-15); where they differ for P7-04, that file wins.**
**Status:** EARLY DESIGN (paper only), written 2026-12-15 by the roadmap planning thread; picks marked (D198) were made
by Claude under the owner's standing D198 rule and can be changed by the owner before the build. Build needs the
dependencies integrated and its own GO (D198: approval of this plan = build GO after the batch before it merged).
**Gates:** G04 (writer revisit), G09 (privacy projection, re-approval before any sync exposure), G25 (staging and parity
scope; no live deployment), G06 (P7-06 visuals). All OPEN.
**Contracts:** C01, C04, C08, C11; C10 (P7-04); C06 (P7-06). P7-05 CACHED-CONTENT READER; P7-06 POTENTIAL PAID
CONSUMER + reader (AM-02: web never dispatches paid work).
**I-rows:** I10 (private-filtered projection), I11 (versioned wire, event/asset manifest).
**Inherited cases:** B45-T03 (P7-04), B45-T01 (P7-05), B27-T05 and B45-T02 (P7-06).
**Kit files read** (Drive, sha256 equal to MANIFEST): `prompts/P7-04.md`, `P7-05.md`, `P7-06.md`, `DECISIONS_AND_GATES.md`,
`specs/AUDIT_CORRECTIVE_CONTRACTS.md`, `specs/ANDROID_UX_AND_QUALITY.md`, `registers/INTEGRATION_ACTIVATION.md`,
`registers/ORIGINAL_ACCEPTANCE_CASES.md`, `RELEASE_GATE_ADDENDUM.md`.
**D-numbers:** D277–D281. **Sync work: one external ChatGPT review (rule 19), one pack for P7-04/05/06 (D198).**

## 1. Goal
Decide the hero sync architecture for the end state (P7-04), prove it on an isolated staging copy, then bring the web
and the Claude connector to parity: tracker features first (P7-05), then the read-only fantasy side: hero, cards,
trophies, world, story, galleries (P7-06). The phone stays the only hero writer; nothing goes live before P7-13.

## 2. What exists today
- Hero online: cloud row `rpg/hero` (kind `rpg`, `supabase/migrations/20261129100000_rpg_kind.sql`), written only by the
  phone (`cloud/CloudSync.kt`, `SyncEngine.kt`); hero is hobby-only online (D161 option R; private XP stays in the box).
- B04b operation contract, D36–D45 (D44 pause), wire v1 `master-kit/WIRE_CONTRACT.md` (D129), D128 ids, D130 one writer
  with a written merge trigger. Server: `20261201120000_b04b_reliable_sync.sql`, `20261209100000_p406_ids_wire.sql`;
  strict step waits in `supabase/deploy-later/` (D85).
- Web: `web/app.js`, `progress.js`, `syncwrite.js`, `ids.js`, `dayrules.js` (reads hero `stable.zones` only).
- Connector: `supabase/functions/hobbies-mcp/index.ts` (`get_hero` reads `rpg/hero` read-only; JSON parse loses the
  64-bit `seed`, harmless because it never writes back), `hobbies-pair`.
- Tests: disposable PostgreSQL path `supabase/tests/*` incl. `hero-readback.test.mjs` (strict synthetic read-back).
  The **B04b real-save hero read-back blocker stays OPEN** (RELEASE_GATE); this design does not close it.
- Deferred to P7-04: DEFERRED rows "per-row `invalid` verdicts" (P4-06 r1), "two active phones same new number"
  (D130 trigger), "create applied, answer lost, deleted elsewhere → pause".

## 3. Design
**P7-04 writer decision (D277).** Neither D130 trigger has happened (no off-phone hero action wanted; one phone).
So: phone stays the only hero writer, operation-level hero merge stays off, titles/sessions keep the B04b CAS contract.
Revisit only if a trigger fires. The two-phone number case stays a D44 pause (safe direction), documented.
**Hero view projection (D278).** The phone also writes a small display row `rpg/hero_view` (same kind, no schema change):
`v`, name/class/level, hobby XP, gold, gear names, title, sticker/card counts, boss summaries, asset manifest refs,
canon/story ids that are already unlocked. No `seed`, no claimed list, no ledger; every number beyond 2^53 is a string.
Web and connector read only this row; with an old phone (no row) they fall back to today's read of `rpg/hero`, read-only.
Checked: the server accepts any `rpg` id under the hero-writer gate, replace mode only (`p406_ids_wire.sql:201-208`), and
today's readers take only `id == "hero"` (`SyncEngine.kt:432`, `web/profile.js:142`, `hobbies-mcp/index.ts:433`), so
older Hobbies builds, web and connector ignore the new row. `hero_view` carries `heroGen` and the profile `epoch` it was
built for; web/connector compare them with `hobbies_head` and show "updating from your phone" on a mismatch (restore,
D37 "use online"), never stale numbers.
JS never parses-and-writes hero JSON (rule 6). Strict string-exact read-back test for `hero_view` in the disposable DB.
**Private data (C04, I10, D279).** Online stays hobby-only: no private XP, no prayer or gym fields, no private
cosmetics, no fitness-strength appearance stage, no private achievements. Adversary test: from many `hero_view` samples
+ public logs, private activity can't be derived (all values are functions of hobby logs only; test proves equality
with a recomputation that has no private input).
**Manifests (I11).** `hero_view` lists asset ids + checksums from the P4-11 manifest and story/canon ids. Asset bytes for
the web follow the D279 pick (private bucket, signed short-lived per-profile URLs, never prayer/private categories).
Upload (D279 A only): the phone uploads by asset id + checksum (same key = no second upload, retry-safe), only after the
row lists it, deletes objects no longer listed, and stops at a size cap below the free-plan storage with a plain notice.
**Staging (D280).** A separate isolated Supabase project (never the live one) with real Auth/JWT, RLS, both functions,
Security Advisor clean, synthetic profiles only. Free plan if possible. Hobbies Test has no online profile (debug
`SUPABASE_URL` is empty, `app/build.gradle.kts:73`), so P7-04 adds a staging-only Hobbies Test variant (test key, URL from
a CI secret, refuses the live project ref; build-setup change, never auto-merged). Production 1.0.77 can't be re-pointed:
"old phone" in the matrix is replayed from its recorded request shapes in the disposable DB and staging. The old/new matrix (old phone 1.0.77 / new
phone × old/new web × old/new connector × pre-migration / additive / strict) is run there and in the disposable DB.
**P7-05 tracker parity.** Web and connector: synced appearance/order, responsive Library, Continue and finish recap,
share target (PWA), lengths, tags, adaptive picks (same rules as `Suggest`/`WhatNow` via shared golden fixtures),
caught-up and release *history* views; top-of-Up-next insert as a CAS operation; D60 bedtime promotion parity, no
autoplay; disabled Kobo refusals (D104). D90 release data stays phone-only by default. Golden fixtures for +1, finish,
undo, correction, concurrent insert, auth expiry, offline reconnect, on phone/web/connector.
**P7-06 fantasy parity.** Read-only hero, cards/collection, trophies/history, world, story reader (spoiler rules of P5-01),
galleries; keyboard + touch, holo effects degrade to flat; missing art → painted fallback; low bandwidth → thumbnails.
No hero action on the web; no generate buttons (AM-02).
**Restore/hold.** After a phone restore the phone rewrites `hero_view`; until then web shows "updating from your phone".
**Deploy (D281).** Migrations, functions and web are written and tested in the repo and staging only. Live changes wait
for P7-13 in the D85 order, each step an owner card (rule 8).

## 4. Build split and risk
| Part | What | Risk (D144) | Review | Owner stop |
|---|---|---|---|---|
| P7-04 | Writer decision record, `hero_view` producer on phone, staging setup, matrix + adversary tests | LOW-RISK (no format/migration; server migration only if staging proves one needed → that part RISKY) | 2 internal + ChatGPT (sync) | D279, D280 cards; G25 |
| P7-05 | Web + connector tracker parity, CAS insert | LOW-RISK | 2 internal + ChatGPT (sync/IDs) | combined phone/web test |
| P7-06 | Web fantasy/collection read-only, scoped asset URLs | LOW-RISK | 2 internal + ChatGPT (asset manifest sync) | G06 visual check; web test |
Not combined: each is large and depends on the one before. ChatGPT: one pack for 04+05 before they merge, 06 with the
next pack. None auto-merges (sync, rule 28).

## 5. Acceptance criteria and evidence
1. Writer disposition recorded with both D130 triggers checked; no second hero writer in code (static check on web/connector).
2. `hero_view`: no seed/claimed/ledger; big numbers as strings; strict read-back exact over 20 chunk patterns.
3. Old phone + new web/connector: fallback read works, no write to `rpg/*` from web/connector (test).
4. Adversary test (C04): `hero_view` equals a recomputation with no private input; G09 re-approval recorded.
5. Concurrency/conflict/remote delete/lost connection/no cross-profile access/stale backup cases pass on staging (B45-T03).
6. Golden contract on three clients incl. +1/finish/undo/correction/concurrent insert/auth expiry/offline (B45-T01).
7. Disabled Kobo, bedtime no-autoplay, denied auth behave the same on all clients.
8. Asset URLs: other profile's URL refused, expired URL refused, private category never listed (cross-profile tests).
9. Responsive widths, keyboard navigation, missing art, Android/web parity matrix (B45-T02); same cosmetic choices (B27-T05).
10. No live deploy (CI hook + report); B04b real-save blocker still listed OPEN.
Emulator section `[smoke-only:P7-04]` (a test hook builds the `hero_view` payload from the fixture hero, no network;
the upload itself is proven on staging and in the DB job); web/connector proof runs in the Node/DB CI jobs.

## 6. Decisions
| D | Question | Pick | Type |
|---|---|---|---|
| D277 | Writer model | Phone stays only hero writer; no op-level hero merge; revisit on a D130 trigger | small (picked under D198) |
| D278 | How web/Claude read the hero | Phone-written display row `rpg/hero_view` (no seed, big numbers as strings), fallback to read-only `rpg/hero` | small (picked under D198) |
| D279 | What the online profile may show | **A (recommended): hobby-only numbers; own generated pictures via private bucket + short signed URLs, no private categories, no fitness appearance stage.** B: hobby-only numbers, no personal pictures online (bundled art only). C: also a coarse private level band (needs inference proof) | OWNER CARD: privacy |
| D280 | Staging environment | **A (recommended): separate free Supabase project for staging, synthetic data.** B: paid branch of the live project. C: local disposable DB only (does not meet the hosted-staging gate item) | OWNER CARD: money / provider setup |
| D281 | Deploy timing and web paid actions | Nothing live before P7-13 (D85 order, rule 8 cards then); web/connector never dispatch paid work | small (picked under D198) |

## 7. Traceability
| Prompt clause / case / row | Section |
|---|---|
| P7-04 re-evaluate merge, phone authoritative, D85 disposition | D277, §3, AC1 |
| P7-04 manifests/projections, prayer aggregate after audit | §3 Hero view, Private data, AC2, AC4 |
| P7-04 isolated staging, no live deployment, cross-client matrix | D280, D281, AC5, AC10, B45-T03 |
| P7-05 parity list, CAS, D60, D90 not uploaded | §3 P7-05, AC6, AC7, B45-T01 |
| P7-06 fantasy read, no second writer, scoped URLs, spoiler safe | §3 P7-06, AC8, AC9, B27-T05, B45-T02 |
| I10 / I11 | §3, AC2–AC4, AC8 |
| DEFERRED P4-06 rows | §2, §3 P7-04 |

**Depends on unwritten designs:** P5-05 wardrobe (assumed cosmetics are listed by id in the hero, so `hero_view` can carry
equipped look ids), P5-06 encounter/boss lifecycle (assumed boss state is derivable on the phone into a summary),
P6-12 (Phase 6 end state). Also P4-11 manifest and P5-01 canon/spoiler rules (approved).

## 8. Design check
One independent reviewer (fresh context, code + kit checked) 2026-12-15: 4 findings (H0/M3/L1); all taken:
F1 phone can't reach staging (empty debug URL) and 1.0.77 can't be re-pointed: staging-only test variant + replayed old
client (§3 Staging); F2 stale `hero_view` after restore/"use online" undetectable: carries `heroGen` + `epoch`, compared
with `hobbies_head` (§3); F3 asset upload path unspecified: id+checksum idempotent upload, delete, size cap (§3 Manifests);
F4 emulator section can't show a network write in Hobbies Test: hook builds the payload (§5); readers' `id=="hero"` filter
recorded as evidence.

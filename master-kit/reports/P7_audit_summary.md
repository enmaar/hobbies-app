# Phase 7 summary for the ChatGPT phase-end audit

**Status:** FINAL for the audit, refreshed 2026-12-19 (D781) on `integration` `0707fc08` (PR #269, the last Phase 7
build). Draft first written 2026-12-18 (D752). Agreed order (owner, 2026-12-19): this audit and the Phase 7 sign-off →
Phase 8 (look-only UI overhaul, two waves) → Ultimate Bug Check (P7-12) → launch (P7-13). So this audit asks for **no
release steps**; P7-12 and P7-13 stay not authorized. Paper only: authorizes nothing. Security details are not in this public
file (they stay in the owner's private project notes).

Phase 7 = "Everyday, web and release": P7-01 … P7-13 (Master Kit v1.1). Much of it was built early, during Phases 5
and 6 (the owner's "moto" sessions), so the audit sees most Phase 7 phone files **whole** (diff pack, D752).
Phase 6 sign-off: 2026-12-19 (D484): ChatGPT Phase 6 audit 8.6 accepted with conditions, F01 (full run, 2,908 checks)
and F02 (focused review 9.5) closed; `P6_END` = `632cc27b` (the commit the Phase 6 pack was built on).

## 1. Batches

| Batch | What it delivered | Risk | Save format | PR (merged) | Report |
|---|---|---|---|---|---|
| P7-01p / P7-01 | Discover: new titles ranked for you (D272 B, G23) | LOW | — | #104, #154 | `P7-01p.md`, `P7-01.md` |
| P7-02p / P7-02 | Rituals, gentle nudges, minimum adventure (D274 A) | LOW | — | #124, #154 | `P7-02p.md`, `P7-02.md` |
| P7-03 | Open in Mihon with exact intents (D275 A, no fork) | LOW | — | #138 | `P7-03.md` |
| P7-04a | Hero sync contract: one writer, section contract, `heroFormat` gate, WIRE 2, `hero_view` (no reader yet) | LOW + sync (ChatGPT) | gate only | #200 | `P7-04a.md` |
| P7-04b (drafts) | Server hero guards + wire 2 as `deploy-later/` drafts on a throwaway DB (ChatGPT 7.8 → closeout) | LOW + sync (ChatGPT) | — | #220, #222 | `P7-04b_server_drafts.md` |
| P7-04c | Hero sync phone half: bound claim, refusals end, strict rows (D745–D749); ChatGPT 7.8 → closeout → 8.8 → C01/C02 fixed | LOW + sync (ChatGPT) | — | #253 | `P7-04c.md` |
| P7-04b staging | Hosted Supabase staging rehearsal on a temporary project: 20/20 (D780; project paused, owner deletes it) | LOW (paper + script) | — | #270, #271 | `P7-04b_staging_rehearsal.md` |
| P7-05 Wave A | Web look, Library, sessions, What now, lengths, stats, tags, row-number fallback, Claude connector parity; F06 phone null-id fix | LOW (+ sync/IDs parts with ChatGPT) | — | #114, #125, #130, #160 | `P7-05a1/a2/a3_report.md`, `P7-05c_report.md`, `P7-05a3_F06_report.md` |
| P7-05b (Wave B) | Web Undo, SET, own length, top-insert witness (throwaway DB) | LOW + sync (ChatGPT) | — | #161 | `P7-05b_report.md` |
| P7-05e | Claude Undo of its own +1, corrections, own length; web Log time (D755–D760); ChatGPT 8.3 → closeout → 9.5 | LOW + IDs (ChatGPT) | — | #257 | `P7-05e_report.md` |
| P7-05d | Web achievements + Hall of fame; Claude `what_now` + `get_stats` (read only, connector not deployed) | LOW | — | #252, #254 | `P7-05d_report.md` |
| P7-06 | Web hero (D607 = A, no story): C1 display rows `hero_view` v2 + `hero_today` (ChatGPT 9.5), C2 web Hero tab, C4 Claude hero tools (ChatGPT 9.2). **C3 web Collection tab not built**; C5 story not built (D607); C6 pictures needs its own card | LOW (C1, C4: ChatGPT) | — | #259, #263, #264 | `P7-06_C1.md`, `P7-06_C2.md`, `P7-06_C4.md` |
| P7-07p / P7-07 | Widget looks, hero scene widget, wording (D283 A) | LOW | — | #113, #162 | `P7-07p.md`, `P7-07.md` |
| P7-08p / P7-08 | History import as dormant history; portable/asset export (D720–D725) | RISKY (ChatGPT 7.8 → closeout) | **Room v8, backup 33** | #176, #246 | `P7-08p.md`, `P7-08.md` |
| P7-09 slices | D340 sign-in link; 09a battery/+1/a11y; 09b private screens; 09c sync/crash texts; 09d/09e a11y + speed; 09f web sign-in links, CSP, lock-screen privacy (D717), widget set-up check; D580 start-up crash class | LOW (D340, 09c with ChatGPT) | — | #111, #123, #165, #167, #194, #217, #243, #215 | `P7-09a.md` … `P7-09f.md`, `D580_startup_crash_class.md` |
| P7-09 proper | 09g: measured pass (cold start 2381 → 1645 ms, +1 on a 20k-log library 1019 → 540 ms; D770 targets), a11y fixes; 09h: sync battery items, 408/429 sign-in, strict write answers, Listen gate (ChatGPT 8.5 → closeout D774, internal 9.3) | LOW (09h sync: ChatGPT) | — | #267, #269 | `P7-09g.md`, `P7-09h.md` |
| P7-10 | Integrated visual and interaction polish: **not built**; its look work moves into Phase 8 (owner order 2026-12-19, D781). Open a11y nodes from the P7-09M run are in DEFERRED | — | — | — | — |
| Media cards C3b-5 | Real app's card-list text queue + the two approved app text routes; still OFF everywhere (`MediaCards.APPROVED = false`, D634; server change only at the owner's redeploy) | LOW (money file, owner-merged) | — | #268 | DEFERRED / RELEASE_GATE D681 |
| P7-11 prep / P7-13 prep | Traceability matrix, open items, Bug Check draft, launch runbook, owner settings checklist (paper) | DESIGN | — | #106, #168, #213, this PR | `P7-11_*.md`, `P7-12_*.md`, `P7-13_*.md` |

## 2. Save format history in Phase 7
| Step | Batch | What | Old files |
|---|---|---|---|
| Room 7 → 8, backup 33 | P7-08 (D724) | `items.importId`, `items.importBase` (nullable); raw pre-migration copy kept once in `no_backup/pre-migration/to-v8` | a file < 33 restores with no import data; the older app refuses 33 |
| `heroFormat` gate | P7-04a | a phone never replaces, claims or uploads over a newer cloud hero format | — |
No later step: P7-04c, P7-06 and P7-09 proper change no save format (P7-06 display rows are server-side). The Phase 7 save chain
ended with P7-08; PRIV-9 (car Bluetooth name in backups) and P7-09r-1 (private box copy hygiene) are known limits (D766).

## 3. Seams (integration rows)
I10 (habits → web/Claude), I11 (ids, ledger, pictures → sync, web, import) and I13 (habits, gym, metadata → year review,
Discover, rituals) are the Phase 7 rows. Static map: `P7-11_traceability.md` (regenerated 2026-12-19 on `0707fc08`).
New Phase 7 seams to check: hero display rows written by the phone and read by web + Claude (C1/C2/C4: readers refuse
unknown versions and stale rows); Claude's Undo code (P7-05e) against later phone edits; P7-09h write answers.

## 4. Decisions
Phase 7 D-blocks: D272–D275, D279/D280, D283, D287 (cards); D340 (sign-in link); D342–D345, D455–D459, D465–D469,
D730–D734 (P7-05); D350–D355, D485–D489, D720–D729 (P7-08); D356, D470/D471, D555/D556, D580, D610/D611, D715–D719 (P7-09);
D420–D424 (P7-01/02); D460–D464 (P7-07); D530–D534, D600–D604, D745–D749 (P7-04); D605–D609 (P7-06); D490–D494, D620/D621,
D750–D754 (P7-11/13 prep), D755–D760 (P7-05e), D761–D769 (P7-06), D766 (known limits), D770–D774 (P7-09 proper),
D780 (staging rehearsal), D781 (this refresh; P7-10 into Phase 8).

## 5. Money
Phase 7 itself spends nothing. Paid parts built in Phases 5–6 stay switched off in the real app (pictures D528, text
D667, story writer, media-card lists D634). Lab spend during Phase 7 dates: story pilot about €0.04 of €2 (D699/D704),
media-card list text test (D680, €3 envelope). #268 approves two app text routes at owner prices but they stay OFF
(D634) until a switch-on card; the server takes them only at the owner's redeploy. Per-envelope totals: see each
lab report; no new spend in Phase 7 batches.

## 6. Evidence
- Unit tests on the last build head `fe36fc7c` (PR #269, same code as `0707fc08`): **3,033 run, 0 failed** (CI Build APK
  50499250635); hero read-back rehearsal green on the same head (50499250600).
- Full seven-shard emulator run on the Phase 7 head: run 50502307408 on `75589a0e` (this docs commit = integration `0707fc08`): **shards 1–6 green; shard 7 failed twice at the same step** (first try and one re-run): the emulator itself shuts down a few seconds after the P6-08p museum proof starts switching tabs on the phone's own history, so every later check in that shard gets no answer. The same section passed in the Phase 6 full run (`fb14b26b`). Not yet explained: **open finding for this audit** (the Phase 7 UI changes since then are in Fx.kt, Hero.kt, Home.kt, Components.kt; none touches the museum directly). It needs its own small fix batch before the Phase 7 sign-off.
- Database suites: run per batch on a disposable Postgres (see each report); hosted staging rehearsal 20/20 (D780).
- ChatGPT reviews per sync/IDs/save batch: P7-04c, P7-05e, P7-06 C1/C4, P7-08, P7-09h (scores in §1).
- Owner phone session for Phase 7: after this audit (short test, D165), with the sign-off.

## 7. Refresh
Done 2026-12-19 (D781): rows filled, diff pack rebuilt on `0707fc08` (`make_pack.py 632cc27b`, 27 parts), traceability
regenerated, P7-11_open_items §000 added, every pack file privacy-checked (rule 16). Security notes stay out of the pack.

## Plain summary
A one-page overview of everything Phase 7 built (Discover, rituals, Mihon, hero sync, web and Claude features, widgets,
history import, security, accessibility and speed fixes) for the final ChatGPT check before Phase 8.

# Phase 7 summary for the ChatGPT phase-end audit (DRAFT)

**Status:** DRAFT written 2026-12-18 (D752) on `integration` `7d16ef61`, while Phase 6 is still closing and P7-04c,
P7-06, P7-09 proper, P7-10 … P7-13 are still open. Lines marked **[REFRESH]** are filled after the last Phase 7 merge,
before the pack goes to ChatGPT (checklist §7). Paper only: authorizes nothing. Security details are not in this public
file (they stay in the owner's private project notes).

Phase 7 = "Everyday, web and release": P7-01 … P7-13 (Master Kit v1.1). Much of it was built early, during Phases 5
and 6 (the owner's "moto" sessions), so the audit sees most Phase 7 phone files **whole** (diff pack, D752).
Phase 6 sign-off: **[REFRESH]** (date, ChatGPT Phase 6 audit score, `P6_END` commit of the Phase 6 pack).

## 1. Batches

| Batch | What it delivered | Risk | Save format | PR (merged) | Report |
|---|---|---|---|---|---|
| P7-01p / P7-01 | Discover: new titles ranked for you (D272 B, G23) | LOW | — | #104, #154 | `P7-01p.md`, `P7-01.md` |
| P7-02p / P7-02 | Rituals, gentle nudges, minimum adventure (D274 A) | LOW | — | #124, #154 | `P7-02p.md`, `P7-02.md` |
| P7-03 | Open in Mihon with exact intents (D275 A, no fork) | LOW | — | #138 | `P7-03.md` |
| P7-04a | Hero sync contract: one writer, section contract, `heroFormat` gate, WIRE 2, `hero_view` (no reader yet) | LOW + sync (ChatGPT) | gate only | #200 | `P7-04a.md` |
| P7-04b (drafts) | Server hero guards + wire 2 as `deploy-later/` drafts on a throwaway DB (ChatGPT 7.8 → closeout) | LOW + sync (ChatGPT) | — | #220, #222 | `P7-04b_server_drafts.md` |
| **[REFRESH]** P7-04c | Hero sync phone half: bound claim, refusals end, strict rows (D745–D749) | LOW + sync (ChatGPT) | — | #253 (open 2026-12-18) | `P7-04c.md` |
| P7-05 Wave A | Web look, Library, sessions, What now, lengths, stats, tags, row-number fallback, Claude connector parity; F06 phone null-id fix | LOW (+ sync/IDs parts with ChatGPT) | — | #114, #125, #130, #160 | `P7-05a1/a2/a3_report.md`, `P7-05c_report.md`, `P7-05a3_F06_report.md` |
| P7-05b (Wave B) | Web Undo, SET, own length, top-insert witness (throwaway DB) | LOW + sync (ChatGPT) | — | #161 | `P7-05b_report.md` |
| P7-05d | Web achievements + Hall of fame; Claude `what_now` + `get_stats` (read only, connector not deployed) | LOW | — | #252, #254 | `P7-05d_report.md` |
| **[REFRESH]** P7-06 | Web hero and collections C1–C4 (D605–D609, D607 = A: web and Claude, no story) | LOW (C1 sync: ChatGPT) | — | ? | `P7-06_plan.md` + build reports |
| P7-07p / P7-07 | Widget looks, hero scene widget, wording (D283 A) | LOW | — | #113, #162 | `P7-07p.md`, `P7-07.md` |
| P7-08p / P7-08 | History import as dormant history; portable/asset export (D720–D725) | RISKY (ChatGPT 7.8 → closeout) | **Room v8, backup 33** | #176, #246 | `P7-08p.md`, `P7-08.md` |
| P7-09 slices | D340 sign-in link; 09a battery/+1/a11y; 09b private screens; 09c sync/crash texts; 09d/09e a11y + speed; 09f web sign-in links, CSP, lock-screen privacy (D717), widget set-up check; D580 start-up crash class | LOW (D340, 09c with ChatGPT) | — | #111, #123, #165, #167, #194, #217, #243, #215 | `P7-09a.md` … `P7-09f.md`, `D580_startup_crash_class.md` |
| **[REFRESH]** P7-09 proper | Measured before/after, TalkBack walkthrough, D287 thresholds | LOW | — | ? | ? |
| **[REFRESH]** P7-10 | Integrated visual and interaction polish | LOW | — | ? | ? |
| P7-11 prep / P7-13 prep | Traceability matrix, open items, Bug Check draft, launch runbook, owner settings checklist (paper) | DESIGN | — | #106, #168, #213, this PR | `P7-11_*.md`, `P7-12_*.md`, `P7-13_*.md` |

## 2. Save format history in Phase 7
| Step | Batch | What | Old files |
|---|---|---|---|
| Room 7 → 8, backup 33 | P7-08 (D724) | `items.importId`, `items.importBase` (nullable); raw pre-migration copy kept once in `no_backup/pre-migration/to-v8` | a file < 33 restores with no import data; the older app refuses 33 |
| `heroFormat` gate | P7-04a | a phone never replaces, claims or uploads over a newer cloud hero format | — |
**[REFRESH]** any later step (P7-06 display rows are server-side; P7-04c changes no save format).

## 3. Seams (integration rows)
I10 (habits → web/Claude), I11 (ids, ledger, pictures → sync, web, import) and I13 (habits, gym, metadata → year review,
Discover, rituals) are the Phase 7 rows. **[REFRESH]** the final seam table from the P7-11 report.

## 4. Decisions
Phase 7 D-blocks: D272–D275, D279/D280, D283, D287 (cards); D340 (sign-in link); D342–D345, D455–D459, D465–D469,
D730–D734 (P7-05); D350–D355, D485–D489, D720–D729 (P7-08); D356, D470/D471, D555/D556, D580, D610/D611, D715–D719 (P7-09);
D420–D424 (P7-01/02); D460–D464 (P7-07); D530–D534, D600–D604, D745–D749 (P7-04); D605–D609 (P7-06); D490–D494, D620/D621,
D750–D754 (P7-11/13 prep). **[REFRESH]** final list.

## 5. Money
Phase 7 itself spends nothing. Paid parts built in Phases 5–6 stay switched off in the real app (pictures D528, text
D667, story writer, media-card lists D634). Lab spend during Phase 7 dates: story pilot about €0.04 of €2 (D699/D704),
media-card list text test (D680, €3 envelope). **[REFRESH]** journal totals per envelope on the final head.

## 6. Evidence
**[REFRESH]** unit test count on the final head; full seven-shard run id on one commit (D714); database suites on a
disposable Postgres (P7-12 step 1 list); owner phone session date and result; ChatGPT reviews per sync/IDs/save batch.

## 7. Refresh checklist (P7-11 thread)
- [ ] Fill every [REFRESH] line after the last Phase 7 merge.
- [ ] `python3 -I /mnt/project-files/p7-audit/make_pack.py <P6_END> origin/integration` (full clone); paste `diffs/INDEX.md` into `P7_audit_prompt.md`.
- [ ] Copy the final `CHATGPT_HANDOVER.md` (Phase 7 section), `DEFERRED.md` and `P7-11_open_items.md` into the pack.
- [ ] Privacy check of every file (rule 16); security notes stay out of the pack.

## Plain summary
A one-page overview of everything Phase 7 built (Discover, rituals, Mihon, hero sync, web and Claude features, widgets,
history import, security and accessibility fixes) for the final ChatGPT check. The empty lines get filled once the last
Phase 7 work is merged.

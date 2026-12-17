# P7-11 / P7-12 prep — open gates, release blockers and deferred release items (read-only)

**Status:** PREP (paper only), written 2026-12-15 on the coordinator's ask ("start now what we would otherwise do later").
Not the P7-11 audit and not the Ultimate Bug Check: both stay **NOT AUTHORIZED** (P7-11 needs P7-10 integrated and its own GO;
P7-12 and P7-13 need the owner's own words, D289). Changes no code, closes no gate, approves nothing.
Companion files: [`P7-11_traceability.md`](P7-11_traceability.md) (generated matrix),
[`P7-12_bugcheck_script_draft.md`](P7-12_bugcheck_script_draft.md) (draft run script).
First snapshot: `integration` at `7a2b7ce` (2026-12-15). **Refreshed 2026-12-17 at `211faeff` (D620, §0).**

## 0. Refresh 2026-12-17 (D620–D622, after the Phase 5 sign-off D439)
Re-run on `integration` at `211faeff` (PR #212). Open PRs then: #149 (P6-05 living world), #209 (media cards B), #210
(P6-08+09 save part, format 29). Same rules as the first prep: paper only, closes no gate, authorizes neither P7-11 nor P7-12.
What changed since the 2026-12-15 snapshot is in §1, §2 (column "Since 2026-12-15") and §6; §3 and §4 still hold, with the
additions marked *new*.

## 1. Where the roadmap stands (from merged PRs, 2026-12-17)
- **Phase 4 signed off** (2026-12-14). **Phase 5 signed off** (G18 stage, D439, 2026-12-16 23:53 UTC; ChatGPT audit 9.5 after
  closeout). Integrated: P5-01 … P5-04, P5-05a, P5-06, P5-07a, P5-08p/a, P5-09+10 (#110), P5-11 + D338 (#99, #135),
  P5-12+13 (#136), P5-14 (#144), P5-14b (#173), P5-PICa, P5-PICb1 (#178, switched off), paid picture import (#137),
  sticker card pictures (#205), P5-15 (#203).
- **Phase 6, integrated:** P6-01a turn 1 + turn 2 (format 27; #153, #189), P6-02b + P6-03 (#148), P6-04a talk + memories
  (format 28; #151, #198; Hobbies Test only until G21), P6-08 save-free museum (#155, Hobbies Test switch), P6-10 (#152),
  P6-11a ranks display (#150, switched off); proofs P6-02p, P6-05p, P6-06p, P6-07p, P6-08p, P6-10p; sims P6-09s, P6-11s.
- **Phase 7, integrated:** P7-01 + P7-02 (#154), P7-03 (#138), P7-04a (#200), P7-05 Waves A + B (#114, #125, #130, #160,
  #161), P7-07 (#162), P7-08p (#176, Hobbies Test only), P7-09a–d slices (#123, #165, #167, #194); paper prep for P6-12,
  P7-11/12, P7-13.
- **Open / not built:** P5-05b, P5-07b, P5-08b, P5-PICb2; P6-01b, P6-02a (paid), P6-05 (#149), P6-06, P6-07 product builds,
  P6-08+09 save part (#210), P6-11b, P6-12; P7-04b, P7-05 Wave C, P7-06, P7-08 save-chain build, P7-09 proper, P7-10 … P7-13.
- **Traceability (generated, static), 2026-12-17 vs 2026-12-15:**

| Register | BUILT | PARTLY BUILT | IN PROGRESS | NOT BUILT |
|---|---|---|---|---|
| 73 original requirements | 24 (was 7) | 46 (was 43) | 3 (was 3) | 0 (was 20) |
| 75 binding acceptance cases | 45 (was 18) | 19 (was 3) | 9 (was 7) | 2 (was 47) |

  The 3 IN PROGRESS requirements: O22 + A37 (seasons → P6-09, PR #210) and A41 (final experience → P7-11 … P7-13).
  The 2 NOT BUILT cases: B27-T05 and B45-T02 (both P7-06, web fantasy parity; design only).
  PARTLY BUILT requirements wait most often on P7-05 Wave C (14), P7-09 proper (10), P7-12 (9), P6-08+09 (5), P7-04b (4).
- **"Integrated" is not "live in the real app".** These are on `integration` but switched off or Hobbies Test only, so the
  final audit must check each switch-on (or its documented "stays off at launch"): P5-PICb1 picture buying (D528),
  P6-04a talk + memories (G21), P6-08 museum (switch), P6-11a ranks (off), P7-08p import preview (Hobbies Test only),
  P6-05/06/07 proofs, media cards B (#209, off), and every `*p` proof screen.

## 2. Gates G01–G27 — what each still needs before it can close
Every gate except G01 is still **OPEN** (`v1.1/GATES.md`). "Stages done" = owner-approved or accepted stages recorded so far.

| Gate | Stages done | Since 2026-12-15 | Still needed (proof → owner close) | Where |
|---|---|---|---|---|
| G01 | CLOSED 2026-12-07 | — | — | — |
| G02 | P4-03, P4-04 | — | legacy/re-enable/filter proof on the release candidate | P7-12 |
| G03 | P4-05 | — | **physical** background release check, digest, driving retry (C09) | P7-12 |
| G04 | P4-06 | P7-04a sync contract, format gate, WIRE 2 (#200) | P7-04b server drafts (writer check on deletes, claim bound to rev, one-read function); compatibility evidence | P7-04b, P7-12 |
| G05 | P4-07, P4-14a/b, P5-02/03/06 | P5-09+10, P5-11, P5-14 per-source tests; P6-09s, P6-11s sims | P6-09 (#210), P6-11b per-source tests; final economy check | P6, P7-11 |
| G06 | P4-08, P4-10, D197 | P5-12+13 card book, P6-03, P7-07 looks | visual approval per system (wardrobe 05b, boss stages 07b, companions 08b, world P6-05…07, museum) + phase checks | P6-12, P7-10 |
| G07 | D148, P4-09b AC4, OpenAI limit, envelopes | P5-PICb1 built switched off (D525–D528); D515 manga envelope | non-admin token part; C02 F01–F06 on the candidate; P6-01b journal prerequisites (DEFERRED "MANDATORY P6-01b"); after go-live the EUR 10–20 cap | P6-01b, P7-12, P7-13 |
| G08 | P4-11, P4-12a | P7-08p export files (Hobbies Test) | real Drive folder on a phone; P7-08 save-chain import/export | P7-08, P7-12 |
| G09 | P4-12b, P4-15a/b, P4-17c | P7-09b/c privacy slices; P7-04a `hero_view` | owner re-approval before any web/connector reader of `hero_view` (P7-06 card); key recovery on the candidate | P7-06, P7-12 |
| G10 | P4-13a/b, P4-17a | P6-01a turn 1 + 2 | P6-01b branch + paid-writer tests | P6-01b |
| G11 | P4-14b, P5-04a/b | P6-11a display | P5-05b evolution proof, P6-11b prestige | P5-05b, P6-11b |
| G12 | P4-15a/b | — | C09 physical background (reminders, reboot, Doze) | P7-12 |
| G13 | P4-16 | — | **at-the-gym automatic visit** (owner deferred to app finish) | P7-12 |
| G14 | P5-01 | P6-01a, P6-02b readers, P6-04a memories | P6-02a same-scene prototype + visual approval; story switch-on | P6-02a, P6-12 |
| G15 | P5-03a/b | P6-03 reveal, P7-02 rituals, P7-07 | cinematic/safety proof on device | P6-12, P7-12 |
| G16 | P5-06a/b, P5-07a | P6-03 | P5-07b stage art; P6-02 chapter fulfilment | P5-07b, P6-02a |
| G17 | P5-08p/a | P5-09+10 | P5-08b art, P6-07 product build | P5-08b, P6-07 |
| G18 | D164, Phase 4 sign-off | **Phase 5 sign-off (D439)** | Phase 6 (P6-12) and Phase 7 checks; D287 thresholds card | P6-12, P7-10 |
| G19 | — | P5-11, P5-12+13, P5-14, P5-14b | P6-09 collections (#210); gate proof + owner close | P6-09, P7-11 |
| G20 | — | owner card: pack rules approved (2026-12-16 09:10 UTC); P5-14b built | P7-08 import fuzz/restore | P7-08 |
| G21 | — | P6-04a talk + memories (Hobbies Test only) | owner approval of the memory half before real-app exposure | P6-04 |
| G22 | — | P6-05p/06p/07p proofs; P6-05 PR #149 open | P6-05 … P6-07 product builds | P6-05 … P6-07 |
| G23 | — | design approval (owner card 2026-12-16 09:00 UTC); P7-01 + P7-02 built | C09 physical window (RELEASE_GATE "P7-01 / P7-02 background check") | P7-12 |
| G24 | P7-03 research, D275 | P7-03 built (#138) | owner phone step with real Mihon; P7-08 import | P7-08, P7-12 |
| G25 | — | P7-04a, P7-05 Waves A + B on the throwaway DB | hosted staging (D280, waits for a free Supabase slot), P7-05 Wave C, P7-06, P7-12 rehearsal | P7-04b … P7-12 |
| G26 | P7-09 pre-audit | P7-09a–d slices | measured before/after, P7-09 proper, P7-10 polish, P7-11 audit | P7-09 … P7-11 |
| G27 | — | P7-11/12 prep, P7-13 launch prep (paper) | P7-11 audit, P7-12 rehearsal, P7-13 per-step owner approval | P7-11 … P7-13 |

## 3. Release blockers (must be closed before P7-13 step 1)
1. **B04b real-save hero read-back** — UNRESOLVED. Closes only with the strict compare on an isolated copy of the real save
   (P7-04 staging-only variant or a disposable local database on the owner's computer; never CI, never live; results as
   pass/fail + hashes only) **and** the owner's approval. Real-save access is an owner stop.
2. **D71 one-time reinstall** (new production key): rehearsal on the isolated copy first, then the owner's separate OK.
3. **B04b closeout staging checklist** (RELEASE_GATE "mandatory staging checklist"): not run yet; needs a staging project
   (P7-04). Includes real JWT isolation, RPC grants, Realtime, concurrent writes, legacy-client window, rollback.
4. **D85 deploy order** (migration → connector + website → phone → strict step), each step its own owner card; live
   Supabase changes need the owner's approval (rule 8).
5. **P7-09 S-1** (high, sign-in link): details kept out of this public repo (owner's private project file); fix before release,
   sync change → ChatGPT review.
6. **Ultimate Bug Check itself** (RELEASE_GATE steps 1–7), never sampled.
7. *new* **Start-up crash class** (DEFERRED "P5-15", marked MUST before release): `RitualEngine` and `Discover` keep
   Compose state in a lazy `object` first touched off the main thread, the same shape as the QuietHours crash fixed in D438.
   Move to StateFlow + add a check (startable item 1, D580–D584).
8. *new* **P7-04b server drafts before any deploy**: the server delete path skips the rpg writer check, and the writer
   claim is not yet bound to the hero rev/epoch/generation (DEFERRED "P7-04a", L1013, L1015). Undeployed drafts on the
   throwaway DB first; live Supabase stays untouched (rule 8).
9. *new* **Database tests** (`supabase/tests/*-db*`, `hero-readback`) were not run in the 2026-12-16 Bug Check dry run;
   P7-12 step 1 runs them on a disposable Postgres (DEFERRED L656).
Status updates since 2026-12-15: item 1 has its rehearsal tooling on a throwaway local Supabase stack (#175, D505–D509;
the real-save run is still the owner's stop); item 5 (S-1) was fixed by PR #111 (D340, ChatGPT closeout) and now needs
only the real-app check in §4 row 11.

## 4. Physical / owner-phone checks still owed (nothing an emulator can prove)
| # | Check | Source | When |
|---|---|---|---|
| 1 | At the gym: Save this spot, Automatic check on, "Allow all the time", 30+ min stay, visit counted, XP up, gold/gear unchanged | RELEASE_GATE "P4-16 owner check"; DEFERRED L394, L414 | P7-12 (remind owner at app finish) |
| 2 | Background release check, daily digest, driving retry on a real device | DEFERRED L96 (B25), G03, C09 | P7-12 window |
| 3 | Real Google Drive folder: backup, readback, pruning, renamed-copy case | DEFERRED L243, L245 (P4-12a) | P7-12 |
| 4 | Full-motion night-stash handover after a restore | DEFERRED L124 (P4-02) | P7-12 |
| 5 | Human TalkBack (incl. Stats / Weekly recap), predictive Back, low-end rendering | DEFERRED L76; RELEASE_GATE v1.1 | P7-09 / P7-12 |
| 6 | "Use my location once" on API 26–30 | DEFERRED L375 (P4-15a) | P7-12 |
| 7 | Kobo favourite while Kobo is off; controls during a running restore; Cozy look on device | DEFERRED L305 (P4-14b) | P7-12 |
| 8 | Prayer reminders: re-arm after reboot / update / zone change, exact-alarm fallback, Doze | DEFERRED L433 (P4-15b) | P7-12 |
| 9 | B19 phone retests | RELEASE_GATE B19 | P7-12 |
| 10 | *new* C09 physical window for P7-01 Discover refresh + P7-02 ritual alarms (reboot, Doze, permission revoked) | RELEASE_GATE "P7-01 / P7-02 background check"; DEFERRED L853 | P7-12 |
| 11 | *new* Real sign-in link on the real app (D340): link, second tap, code path, wrong account, cancelled request | RELEASE_GATE "D340 sign-in link check" | P7-12 / P7-13 |
| 12 | *new* Widgets on a real launcher: 24 h update count, resize, deep-link taps, offline refresh (C09) | DEFERRED L900 (P7-07) | P7-12 |
| 13 | *new* Open in Mihon with the real Mihon app installed (G24) | reports/P7-03.md owner step | next phone session / P7-12 |
| 14 | *new* TalkBack / large text on the hero creator and story readers | DEFERRED L554 (P5-04a), L737 (P6-02b) | P7-09 / P7-12 |

## 5. DEFERRED register triage (refreshed 2026-12-17)
`DEFERRED.md` now has 372 table rows (276 not marked done) **plus 316 bullet items**: since P5 most batches write their
lows as bullet lists under a dated heading, which the 2026-12-15 count (260, table rows only) did not see. A keyword sort
of each open row or bullet (`p7-11-prep/triage.py`, list in the owner's project file `p7-11-prep/deferred-triage.txt`;
rough buckets, first match wins) gives 566 open entries:
| Bucket | 2026-12-17 | 2026-12-15 |
|---|---|---|
| A. Release check (P7-12/13, Ultimate Bug Check, "MUST before release") | 14 | 8 |
| B. Physical / owner-phone check | 11 | 5 |
| C. P7-09 / P7-10 hardening | 62 | 48 |
| D. Staging / web / sync (P7-04 … P7-06) | 36 | 16 |
| E. A named later Phase 5–7 build (05b/07b/08b, P6-xx, P7-0x, save chain, activation) | 67 | 5 |
| F. Roadmap rethink / later | 64 | 38 |
| G. Conditional trigger / other | 312 | 140 |
Two **mandatory** sections P7-11 must check by name, not by bucket: "MANDATORY P6-01b activation prerequisites" (journal
try limit, orphan tickets, job wire v2; DEFERRED L955) and "MUST before release (P7-09)" (§3 item 7). **P7-11 must still give
every row and bullet a disposition**; for bucket G it confirms that no trigger already fired without being picked up.
Suggestion for P7-11 (not a rule, adopts nothing): later batches keep writing lows as bullets, but each dated section starts with one line
"Destination: <batch or trigger>", so the next triage can sort by section instead of by keyword.

## 6. Register gaps found (fix in docs before P7-11, or let P7-11 fix them)
Status 2026-12-17 of the 2026-12-15 list, plus new gaps.
1. **RELEASE_GATE pointer lines** — the 2026-12-15 pointers stopped at P5-08a / P5-PICa. *Fixed in this refresh:* pointer
   lines for P5-09+10 … P7-09d added to RELEASE_GATE "Phase 4–7 batch checks" (D621).
2. **`REQUIREMENTS.csv` Status column is stale** — still open (e.g. O02 "NOT STARTED"). P7-11 rebuilds it from the matrix.
3. **`v1.1/ACCEPTANCE_CASES.md` Evidence column is OPEN for all 75 cases** — still open (now 64 cases have their batch at
   least partly integrated). P7-11 fills it from the reports.
4. **Integrated cases that no build report cites by ID** — grew from 2 to **26**: B27-T03 (P5-05), B31-T04, B41-T04,
   B46-T01/02/03 (P7-07), B32-T02/03, B36-T02/03 (P5-14), B33-T01 (P5-11), B33-T02/03 (P5-12), B34-T01/02/03, B35-T01/02
   (P5-13), B37-T01/02 (P5-14b), B40-T01 (P5-01), B41-T01 (P5-09), B41-T02 (P5-10), B44-T02/03 (P6-11), B45-T03 (P7-04).
   Most reports name their acceptance criteria, not the old case IDs, so this is likely a labelling gap, not missing
   tests. P7-11 maps each case to the exact test names (matrix §4) or carries it to the open part (05b, 6-11b, 7-04b).
5. **Acceptance cases named in a test**: 23 of 75 (was ~12). Same action as item 4.
6. **`master-kit/FINAL_AUDIT.md`** is the old B01–B49 audit prompt — still historical; use the v1.1 P7-11 prompt.
7. **I-rows (integration):** I01, I08 and I13 can now run their fixtures (both sides integrated, was I01 only); I02, I03, I06,
   I10, I11, I14 have ready producers; I04, I05, I07, I09, I12 wait on a producer (P5-05b, P5-07b, P5-08b, P6-01b, P6-05).
8. *new* **`EXECUTION_ORDER.md` had a second, stale status block** (25 rows P6-01 … P7-13 at the end of the status table,
   from a 2026-12-15 merge) saying e.g. "P7-01 NOT STARTED, NOT AUTHORIZED" next to the live row that says built and merged.
   *Fixed in this refresh:* the stale rows are removed (D621); every fact in them is also in the live rows above them.
9. *new* **The generator missed every smoke section** after the D390 refactor moved them to `scripts/smoke-sections/`.
   *Fixed* in `gen_traceability.py` (owner's project files): it now reads both places (87 sections).
10. *new* **Switched-off / Hobbies Test-only work** (§1 last bullet) is not marked anywhere as one list; P7-11 needs it to
    decide what is live at launch (P7-13 launch prep §G1–G8 already asks per switch).

## 7. What P7-11 can now skip or start from
- Re-run `gen_traceability.py` and `triage.py` (owner's project files `p7-11-prep/`; update `BATCH_STATUS` and `SUB`
  first; run from the repo root) to refresh the matrix and the DEFERRED buckets.
- Start the audit from §0–§6 above instead of rebuilding the lists.
- The Bug Check draft gives P7-12 its step order, evidence template and owner stops; add §3 items 7–9 and §4 rows 10–14.

## Plain summary
Refreshed 2026-12-17 after Phase 5 was signed off. Phases 4 and 5 are done, and a good part of Phases 6 and 7 is already in
the app (some of it still switched off or only in Hobbies Test). Of the 73 original wishes, 24 are fully built, 46 partly,
3 in progress and none untouched. Every safety gate except the first is still open, as expected. The biggest release
blocker is still the hero read-back on a copy of the real save. The to-do list for the final audit grew: 14 phone checks,
3 new release items, and the deferred list is much longer than the old count showed because newer items are written as
bullet lists. Two paperwork mistakes were fixed (a stale duplicate status list and missing release-checklist lines).

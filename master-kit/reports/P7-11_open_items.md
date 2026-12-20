# P7-11 / P7-12 prep — open gates, release blockers and deferred release items (read-only)

**Status:** PREP (paper only), written 2026-12-15 on the coordinator's ask ("start now what we would otherwise do later").
Not the P7-11 audit and not the Ultimate Bug Check: both stay **NOT AUTHORIZED** (P7-11 needs P7-10 integrated and its own GO;
P7-12 and P7-13 need the owner's own words, D289). Changes no code, closes no gate, approves nothing.
Companion files: [`P7-11_traceability.md`](P7-11_traceability.md) (generated matrix),
[`P7-12_bugcheck_script_draft.md`](P7-12_bugcheck_script_draft.md) (draft run script).
First snapshot: `integration` at `7a2b7ce` (2026-12-15). Refreshed 2026-12-17 at `211faeff` (D620, §0).
**Refreshed 2026-12-19 at `0707fc08` (D781, §000) and 2026-12-18 at `7d16ef61` (D750–D754, §00): read §000 and §00 first; §0–§7 below are the 2026-12-17 state, kept for history, with the
changed release blockers in §3 marked.**

## 000. Refresh 2026-12-19 (D781; Phase 7 end, paper only)
On `integration` `0707fc08` (PR #269). **All Phase 7 builds are merged**; §00.6 items 1–4 are done: P7-04c #253, P7-05e #257,
P7-06 C1 #259 / C2 #263 / C4 #264, P7-09 proper #267 / #269, media cards C3b-5 #268 (still off), hosted staging
rehearsal 20/20 (D780, #270/#271; temporary project paused, the owner deletes it). Phase 6 signed off (D484).
- **Not built:** P7-06 C3 (web Collection tab), C5 (story, D607), C6 (pictures, needs a card). **P7-10 polish moves into
  Phase 8** (owner order 2026-12-19: look only, no save or sync changes); the open a11y nodes from the P7-09M run stay in DEFERRED.
- **Order (owner, 2026-12-19):** Phase 7 ChatGPT audit (`P7_audit_prompt.md`) + full seven-shard run + owner sign-off →
  Phase 8 (two waves) → P7-12 Ultimate Bug Check on the final look → P7-13 launch. P7-12/P7-13 stay NOT AUTHORIZED (D289).
- **O5 done** (staging, D780). Still open from the staging run (DEFERRED "P7-04b hosted staging rehearsal"): mail, Realtime
  and the real web/connector deploy are checked live at P7-13 (L3).
- Traceability regenerated on `0707fc08` (`P7-11_traceability.md`).
- **Phase 7 audit (ChatGPT 8.5, accepted with conditions; closeout `P7_audit_closeout.md`, D782–D784):** F01 shard 7
  emulator death in P6-08p (own fix thread) and F02 web/Claude import parity (fixed) close before the owner's sign-off.
- **Reconciled statuses (audit F05):** P7-04, P7-05, P7-09 DONE; P7-06 PART (C1/C2/C4 built, **C3 web Collection tab not
  built, C5 story not built (D607), C6 pictures needs a card**); P7-10 moved into Phase 8; P7-11 this audit; P7-12/P7-13 not
  authorized. Traceability snapshot: requirements 50 built / 22 partly / 1 in progress; acceptance cases 63 / 9 / 3; the
  partly-built and in-progress cases stay **outstanding** until P7-12 reads their evidence.
- **Integration rows:** I08 consumers ready (P6-03); **I09 incomplete** (consumers P6-05/P6-06 Hobbies Test only, producer
  P6-01 partly); **I10 and I11 parity incomplete** (P7-06 C3 not built; web/Claude parity now checked against phone outputs
  for imports, R8, D782; the rest of I10/I11 at P7-12).
- **P7-09h known limits:** live join without any reply has no timeout; pre-Android-13 Listen off/on in one stretch records
  the stretch; a 408/429 token refresh shows "can't be reached" (DEFERRED "P7-09h").
- **Feature switches at launch (unchanged, all OFF unless the owner decides):** paid art (P5-05b/07b/08b), in-app pictures and
  text (P5-PICb1/b2), story writer (P6-01b), paid manga (P6-02a), character talk/memories (G21), living world (G22), museum
  switch (P6-08), ranks (P6-11a), media-card lists (D634).
- **Phase 8 guardrails (D784):** look only; Room v8, backup 33, hero format 5, IDs, WIRE 2, phone-only hero writer, sync/Undo
  protections, dormant imports, accessibility, D770 targets, all paid switches OFF; effects never pay, start jobs or write.

## 00. Refresh 2026-12-18 (D750–D754; paper only, after P7-08, P7-09f and P7-05d merged)
Re-run on `integration` at `7d16ef61` (PR #254). Open PRs then: #251 (full-run fix: older test files carry no media cards,
auto-merge) and #253 (P7-04c hero sync phone half, waits the owner's ChatGPT review). Same rules as before: closes no gate,
authorizes neither P7-11, P7-12 nor P7-13, changes no code. Security details stay in the owner's private project files.

### 00.1 What landed since 2026-12-17 (merged PRs #209–#254)
- **Phase 6:** P6-08+09 save part (format 29, #210), P6-05 living world (#149) and P6-06+07 regions + sanctuary (#229),
  world switch-on prep (#231), P6-11b ascension marks (format 32, HERO_FORMAT 5, #232), P6-01b paid story writer built
  switched off (#238, closeouts #241/#242) + pilot-ready (#247) + D704 sizing (#249, pilot about €0.04 of €2), P6-02a
  same-scene reader prototype (#240, Hobbies Test only), P6-12a (#239) and P6-12b part 1 (seven shards, #245, #250).
  Media cards A/B/C1/C2/C3a/C3b-1 (formats 30–31, switched off: #209, #223, #225, #227, #228, #234).
- **Phase 7:** P7-04b server drafts + ChatGPT closeout (#220, #222; `deploy-later/`, nothing deployed), **P7-08 history
  import as dormant history (Room v8, backup format 33, #246)**, P7-09e a11y/speed (#217), **P7-09f security pass (#243)**,
  P7-05d web achievements + Hall of fame (#252) and Claude `what_now`/`get_stats` (#254, connector not deployed).
- **Release-relevant fixes:** D580 start-up crash class (#215, §3 item 7 done), P5 audit leftovers (#216), P5-PICb2 paid
  text wire switched off (#226).
- **Phase 6 is not signed off yet:** the full seven-shard run on 2026-12-18 found that Hobbies Test drafted mock media-card
  lists for ordinary titles (+1 paid media cards, older-backup restore refused). Fix in #251; then one full re-run, the
  ChatGPT Phase 6 audit and the owner's G06/G18 sign-off (thread "Build the Phase 6 final polish batch").

### 00.2 Traceability (generated, static; `P7-11_traceability.md`)
| Register | BUILT | PARTLY BUILT | IN PROGRESS | NOT BUILT |
|---|---|---|---|---|
| 73 original requirements | 34 (was 24) | 38 (was 46) | 1 (was 3) | 0 |
| 75 binding acceptance cases | 58 (was 45) | 12 (was 19) | 5 (was 9) | 0 (was 2) |

The 1 IN PROGRESS requirement is A41 (final experience → P7-11 … P7-13). The 5 IN PROGRESS cases: B27-T05 and B45-T02
(P7-06 web fantasy parity, plan only), B49-T01/T02 (P7-12) and B49-T03 (P7-11). **27** integrated cases are still cited by
no build report (labelling gap, §6 item 4; P7-11 maps each to its tests). Integration rows: I01, I08 and I13 can run their
fixtures; I02, I03, I06, I10, I11 have a ready producer; I04, I05, I07, I09, I12 still wait on 07b, 08b, 05b and the
P6-01b/P6-05 switch-ons. DEFERRED triage (`triage.py`, same rough buckets as §5): **683** open entries (was 566): A release
check 29, B physical 13, C P7-09/10 hardening 66, D staging/web/sync 39, E named later build 89, F later 70, G other 377.

### 00.3 Gates — what changed since 2026-12-17 (the §2 table otherwise still holds)
| Gate | New since 2026-12-17 | Still needed |
|---|---|---|
| G04 | P7-04b server drafts closed out (#220/#222); P7-04c phone half built (PR #253) | owner ChatGPT on #253; deploy in the D85 order; C10 matrix on staging |
| G05 | P6-09 (#210) and P6-11b (#232) per-source tests | final economy check (P7-11) |
| G06 | P6-05/06/07 views + P6-12a (Hobbies Test) | owner visual approvals; Phase 6 sign-off; P7-10 |
| G07 | P5-PICb2 text wire off (#226); P6-01b off + pilot (D699/D704); media-card list lab test (D680, €3 envelope) | each switch-on card; lab `reconcile_total`; story prompt length before switch-on; P4-13a F04 lock before any remote picture download; after go-live the EUR 10–20 cap |
| G08 | P7-08 import/export built (#246) | real Drive folder on a phone; real own import on Hobbies Test |
| G09 | P7-09f lock-screen privacy (D717 owner pick); D607 = A (web and Claude, no story) | owner close after P7-06 C1 + P7-04c; key recovery on the candidate |
| G10 | P6-01b branch + paid-writer tests (#238, #247) | switch-on card; gate close |
| G11 | P6-11b ascension marks (#232) | P5-05b evolution proof; owner close |
| G14 | P6-02a same-scene prototype (#240, Hobbies Test) | owner visual approval; story switch-on |
| G17 | P6-07 sanctuary view (#229, Hobbies Test) | P5-08b art; owner close |
| G18 | P6-12a/12b part 1; seven shards (D714) | #251 + full re-run; ChatGPT Phase 6 audit; owner sign-off; Phase 7 checks |
| G19 | P6-09 collections (#210); media cards A–C3b-1 (off) | gate proof + owner close; media-card switch-on (D653/D654 cards) |
| G20 | P7-08 strict import with refuse-whole tests (#246) | owner close |
| G22 | P6-05/06/07 product builds + switch-on prep (#149, #229, #231) | owner G06/G22 approval before `WorldLive.live` |
| G24 | P7-08 built | owner phone step with the real Mihon app |
| G25 | P7-04b drafts; P7-05d (#252, #254) | hosted staging D280 (**parked**: waits for the owner's free Supabase slot); P7-06 C1–C4; P7-12 rehearsal |
| G26 | P7-09e (#217), P7-09f (#243) | P7-09 proper (measured before/after, TalkBack walkthrough, D287 thresholds card); P7-10; P7-11 |
| G27 | this refresh, P7-13 refresh (D753), Phase 7 audit pack draft (D752) | P7-11 audit; P7-12 rehearsal; P7-13 per-step owner approval |

### 00.4 Release blockers (§3) — status 2026-12-18
| # | Blocker | Status |
|---|---|---|
| 1 | B04b real-save hero read-back | **OPEN** (rehearsal tooling #175 ready; real-save run = owner stop S1) |
| 2 | D71 one-time reinstall | OPEN (rehearsal in P7-12 §4.7, then the owner's separate OK) |
| 3 | B04b closeout staging checklist | OPEN; hosted staging D280 **parked** (owner's free Supabase slot); the throwaway local DB covers drafts only |
| 4 | D85 deploy order | OPEN; order now: B04b migration → P4-06 ids wire → P7-04b hero guards → connector + website (P7-05 waves, 05d) → phone → wire 2 → strict step (§00.6) |
| 5 | S-1 sign-in link | fixed (#111); real-app check owed (RELEASE_GATE "D340") |
| 6 | Ultimate Bug Check | OPEN (P7-12, never sampled) |
| 7 | Start-up crash class | **DONE** (D580, #215); keep the P5-15 RELEASE_GATE start-up line |
| 8 | P7-04b server drafts before deploy | drafted + closed out (#220/#222); phone half P7-04c (#253) waits ChatGPT; still undeployed |
| 9 | Database tests in P7-12 step 1 | OPEN; the list grew: `p704b-db`, the P7-04c sync DB tests, `p705b-db`, `connector-db`, `sync-db` and the rest of `supabase/tests/*-db*` |
| 10 | *new* Phase 6 full-run regression (Hobbies Test media lists) | fix PR #251 open; full re-run owed before the Phase 6 sign-off |
| 11 | *new* Web before it goes live: vendor the pinned Supabase library into `web/` + narrow `connect-src` (D716 follow-up, owner-merged); connector hardening items in the owner's private notes (owner deploy) | OPEN (DEFERRED "P7-09f") |
| 12 | *new* Money stays off at launch unless the owner switches it on, each with its own card: picture buying (D528), paid text (D667), story writer (prompt length first), media-card lists (D653/D654); **P4-13a F04 lock before any remote picture download** | OPEN by design (D493) |

### 00.5 New owner-phone / physical checks (add to §4)
| # | Check | Source | When |
|---|---|---|---|
| 15 | A real own Goodreads or MyAnimeList import on Hobbies Test: titles come in dormant, hero unchanged, Undo works | RELEASE_GATE "P7-08" | next phone session / P7-12 |
| 16 | Lock screen: notifications and the Quick Settings tile show no title while locked ("Follow phone setting", D717) | reports/P7-09f.md | P7-12 |
| 17 | Living scenes slow down with Android battery saver on (P6-12a) | reports/P6-12a.md | P7-12 |
| 18 | Village, regions, sanctuary and the same-scene reader: look and calm (taste, G06/G22/G14) | reports/P6-05.md, P6-06-07.md, P6-02a_reader.md | Phase 6 sign-off session |
| 19 | Web after the P7-13 deploy: sign in, +1, open a cover with the browser console open (no policy errors) | DEFERRED "P7-09f" F5 | P7-13 L3 check |
| 20 | A real "One moment" widget's set-up screen still opens (P7-09f D718) | DEFERRED "P7-09f" A F3 | P7-12 |

### 00.6 What is left before the release (D754)
**Phase 6 close (blocks P7-11):** #251 merge → one full seven-shard run → ChatGPT Phase 6 audit (owner) → owner sign-off.
**Phase 7 builds still open:**
1. **P7-04c** hero sync phone half (#253): owner ChatGPT review → fix round if needed → auto-merge.
2. **P7-06** web hero and collections C1–C4 (authorized in order, D607 = A); C1 is sync-adjacent (own ChatGPT review);
   C5 story not built; C6 pictures needs its own card. Also left from P7-05: connector Undo/SET/own length, web log minutes (T25).
3. **P7-04b staging** (staging project + staging app variant, C10 matrix): **parked** on D280.
4. **P7-09 proper:** measured before/after, TalkBack walkthrough, D287 thresholds card; RISKY leftovers PRIV-9 (car
   Bluetooth) and box tombstones (P7-09r-1) = **known limits, not built (D766, owner 2026-12-19)**; D716 web vendoring (owner-merged).
5. **P7-10** integrated polish (look choices; the owner's wished-for "fewer buttons" clean-up fits after it).
6. **P7-11** audit (start from this file and the Phase 7 audit pack, D752) → **P7-12** Ultimate Bug Check → **P7-13** release.
Phase 5/6 parts that stay off or Hobbies Test-only at launch unless the owner decides otherwise (P7-11 lists each
disposition): P5-05b, P5-07b, P5-08b paid art; P5-PICb1/b2; P6-01b story writer; P6-02a paid manga; P6-04 talk +
memories (G21); P6-05/06/07 world (G22); P6-08 museum switch; P6-11a ranks; media cards (D634).

**Owner-only steps (nobody else can do them):**
| # | Step | When |
|---|---|---|
| O1 | ChatGPT reviews: P7-04c pack (`p7-04c/` in the project files), Phase 6 audit, Phase 7 audit (D752), P7-12 review | as each is ready |
| O2 | Merges that stay the owner's: `supabase/`, `.github/`, `finance/`, signing, release, merge-rule changes (e.g. the D716 vendoring follow-up) | per PR |
| O3 | Live Supabase (rule 8): each migration, the hero guards, wire 2, the strict step; deploy `hobbies-mcp` + `hobbies-pair`; `pictures-gateway` only if AI goes on; Auth redirect URLs | P7-13 L2/L3/L6 |
| O4 | Secrets: rotate the connector secret after moving it to the header (PRIV-8); any new function secret (never in the repo) | before or at P7-13 L3 |
| O5 | Staging D280: free a Supabase slot (the other project) or choose the local-database route for the B04b read-back | when the slot is free |
| O6 | Real-save access: the B04b read-back and the D71 rehearsal on an isolated copy (S1) | P7-12 |
| O7 | Phone sessions: §4 rows 1–14, §00.5 rows 15–20, the gym visit, the C09 background window (S2), the final phone test (S5) | P7-12 |
| O8 | Gate and taste approvals: G06/G22 world, G14 story, G21 memories, G18 phase sign-offs, every gate close | phase ends, P7-11 |
| O9 | Money cards: AI at launch (D493), each switch-on, the EUR 10–20 monthly cap, the provider hard limit, lab `reconcile_total` | P7-13 or later |
| O10 | Release: "merge" `integration` → `main` (rule 1), the separate D71 OK, the launch window, the web publish | P7-13 |
| O11 | Signing: nothing new to do (the D71 key stays; CI checks the pinned certificate); never a new key | — |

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
7. *new* ~~**Start-up crash class**~~ **DONE 2026-12-17 (D580, #215).** (DEFERRED "P5-15", marked MUST before release): `RitualEngine` and `Discover` keep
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
**2026-12-18 update (§00):** almost everything is built now (34 of 73 wishes fully, 38 partly, none untouched). What is
left: closing Phase 6, the hero-sync phone half, the web hero pages, the last hardening and polish, then the final audit,
the big bug check and the release. The biggest blocker is still the hero read-back on a copy of your real save; the test
server for it waits for a free Supabase slot. The paid AI parts stay off at launch unless you switch them on.

Refreshed 2026-12-17 after Phase 5 was signed off. Phases 4 and 5 are done, and a good part of Phases 6 and 7 is already in
the app (some of it still switched off or only in Hobbies Test). Of the 73 original wishes, 24 are fully built, 46 partly,
3 in progress and none untouched. Every safety gate except the first is still open, as expected. The biggest release
blocker is still the hero read-back on a copy of the real save. The to-do list for the final audit grew: 14 phone checks,
3 new release items, and the deferred list is much longer than the old count showed because newer items are written as
bullet lists. Two paperwork mistakes were fixed (a stale duplicate status list and missing release-checklist lines).

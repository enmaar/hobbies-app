# P7-13 prep: launch-day runbook and rollback plan (paper only)

**Status:** PREP (paper only), written 2026-12-16 by the thread "Plan launch day (P7-13 prep)" on the coordinator's
request after the owner's "Moto?" (2026-12-16 12:37 UTC). Docs only. **Authorizes nothing:** P7-13 itself, every live
step and every signing or release step need the owner's own words at the time (FQ01, rule 1, rule 8, D289). Nothing
here was executed. Decisions D490–D494. **Refreshed 2026-12-18 (D753)** against `integration` `7d16ef61`: new server
steps (P7-04b hero guards, wire 2), more connector tools, Room v8 + backup format 33, seven shards, more paid parts that
stay off; changed lines are marked *2026-12-18*.

**Read with:** `RELEASE_GATE.md` (how-to steps 1–7, the D71 block, B04b closeout order and rollback), `reports/P7-09-13_plan.md`
§3 (P7-13 steps 1–5, D288), `reports/P7-11_open_items.md` §3 (release blockers), `reports/P7-12_bugcheck_script_draft.md`,
`content/release/` (release notes and install note) and the owner checklist
[`P7-13_owner_settings_checklist.md`](P7-13_owner_settings_checklist.md).

**What P7-13 releases (facts checked 2026-12-16):**
- The real app on the phone today is **1.0.77** from the old private repository (Room v2, backup format v2, old
  certificate `791948e7…ba1bc3c4`). Its update button reads the old repository's `latest` release, so it will never see
  the new app.
- The new real app is built from `main` of `enmaar/hobbies-app` (`build.yml` publishes `Hobbies.apk` to the `latest`
  release there; no such release exists yet). It carries the new certificate `44df7f95…18cf8c9f4` (D71), so it
  **cannot install as an update over 1.0.77**: the one-time backup → uninstall → install → restore (D71 block).
- Live Supabase: at the last recorded check (2026-12-05, RELEASE_GATE B21 F04) it had only the early migrations;
  `20261201120000_b04b_reliable_sync.sql` and `20261209100000_p406_ids_wire.sql` are in the repo and not deployed
  (not re-checked here; L1 step 3 records the live list). `supabase/deploy-later/` holds the strict step and the
  B04b rollback, and *2026-12-18* the two P7-04b drafts `20261217120000_p704b_hero_guards.sql` (functions + one trigger,
  safe to run twice) and `20261217120100_p704b_wire2.sql` (server wire 2, never lowers; the **last** server step).
  Edge functions in the repo: `hobbies-mcp`, `hobbies-pair`, `pictures-gateway` (not deployed; P5-PICb). *2026-12-18:*
  `hobbies-mcp` now also carries the P7-05 parity tools (Waves A/B, `what_now`, `get_stats`), none deployed.
- *2026-12-18:* the new app's database is Room v8 (P7-08) and writes backup format 33; the 1.0.77 backup (format v2)
  restores into it (P7-12 §4 proves this on the isolated copy).
- AI pictures are **off in the real app** (`Generation.enabled` = Hobbies Test only); the AI Workshop page only appears
  where the queue exists. *2026-12-18:* the same holds for paid text (`Generation.text` null outside Hobbies Test; P5-PICb2),
  the story writer (P6-01b, route approved for the lab pilot only), and media-card lists (D634); each needs its own
  owner switch-on card.

## 1. Before launch day (go / no-go)

P7-13 step 1 starts only when every line below is true. Any "no" = no launch; the runbook stops here.

| # | Precondition | Evidence |
|---|---|---|
| G1 | P7-11 audit accepted (every requirement evidence or owner disposition) | P7-11 report + reviewers + ChatGPT |
| G2 | P7-12 Ultimate Bug Check passed on **one** release-candidate commit: unit tests, full seven-shard run (D714), every phone checklist, isolated real-save rehearsal (incl. the D71 path), C02 F01–F06, owner final phone test | P7-12 report with build, commit, hashes |
| G3 | Every release blocker of `P7-11_open_items.md` §3 closed, above all the **B04b real-save hero read-back** (owner approval recorded) | DECISIONS / RELEASE_GATE ticks |
| G4 | B04b closeout staging checklist run on the staging project (D280) | RELEASE_GATE "mandatory staging checklist" ticked |
| G5 | `integration` head = the P7-12 candidate commit; nothing merged since (launch freeze, D494) | `git log` |
| G6 | Release notes final (`[if built]` lines resolved at P7-11), version number chosen | `content/release/RELEASE_NOTES_DRAFT.md` |
| G7 | The owner has the pre-launch pack ready (checklist part A: keys, old APK, room on Drive, recovery-code place) | owner says "ready" |
| G8 | The owner picked a calm launch window: phone charged, on Wi-Fi, not before driving or bedtime | owner card |
| G9 | *2026-12-18:* Phase 6 and Phase 7 ChatGPT audits done and both phases signed off by the owner | DECISIONS / EXECUTION_ORDER |
| G10 | *2026-12-18:* web ready to go live: the pinned Supabase library vendored into `web/` and `connect-src` narrowed (D716 follow-up, owner-merged); connector hardening items from the owner's private notes done | PR links; DEFERRED "P7-09f" rows closed |

## 2. Launch day: the steps (D85 order, one owner card per live step)

Rules for every step (D490): Claude prepares and checks, the owner approves and presses; one step at a time; each step
ends with its **check**; a failed check = **stop**, nothing further, and go to the rollback row for that step (§3).
Every live approval is written into `EXECUTION_ORDER.md` with time, owner words, artifact (commit, APK hash, function
version) and migration version (P7-09-13 plan, acceptance 7). Nothing private goes into the repo: counts and hashes
only, never titles, saves or keys.

### L0 — Go / no-go card
Claude posts the §1 table with evidence links; the owner answers "go" (or picks another day).

### L1 — Safety copies (nothing changes yet)
1. **Owner, old app 1.0.77:** make a backup (its own backup button) and copy the file to Drive **and** to the
   computer. Keep it at least until launch acceptance + 30 days (D491).
2. **Owner, old app:** let the online profile sync (pull to refresh / open the app on Wi-Fi), then note on a private
   screenshot: number of titles per moment, hero level, XP, gold, streak, sticker count. This is the read-back reference
   (never posted in the repo).
3. **Claude, read-only:** record the live state: migration list, edge function names and versions, Auth URL settings,
   Security Advisor result. Save the **currently deployed function source** and a **row export of the live tables**
   (owner runs the export, or approves Claude running it) to the owner's private Drive folder, never the repo or the
   project files. The free plan has no restorable backups, so this export is the server-side safety copy.
4. **Owner:** download the 1.0.77 `Hobbies.apk` from the old repository's `latest` release and keep it on Drive (the
   only way back to the old app, §3 R4).

**Check:** backup file opens (size > 0, it is the dated file just made); export and function source saved; reference
screenshot taken. Then the launch freeze holds open PRs (`hold` label, D494).

### L2 — Live database migrations (rule 8; one owner card per file)
1. `20261201120000_b04b_reliable_sync.sql` (additive). **Check:** `hobbies_head` answers; a +1 on the **old** phone
   app still reaches the web version (legacy direct writes keep working, closeout "8 closeout"); Security Advisor shows
   no new warnings.
2. `20261209100000_p406_ids_wire.sql`, right after (same approval order). **Check:** `hobbies_head` answers `wire` 1 /
   `wireMin` 1; the old phone still syncs.
3. *2026-12-18:* `deploy-later/20261217120000_p704b_hero_guards.sql`, moved into `migrations/` by its own PR first (the
   two older test harnesses adapted, reports/P7-04b_server_drafts.md). **Check:** a phone at wire 1 still syncs; the
   delete path now runs the writer check; the claim is bound to the hero rev/epoch/generation.
4. Any later approved migration listed in the P7-12 report, in its own card. **Not yet:** `p704b_wire2.sql` (L4b).

### L3 — Connector and website (rule 8)
1. Deploy `hobbies-mcp` and `hobbies-pair` (the hardened B05a versions with the Caught up, eligibility and row-number
   rules, D85). `pictures-gateway` is **not** deployed here (P5-PICb / D493).
2. Publish the web version (the Cloudflare Pages project; P7-11 confirms which repository and branch it builds from).
3. **Check:** web sign-in, +1, finish and reorder on a test title; Claude reads the overview; the old phone app still
   syncs; Supabase Auth redirect URLs only `hobbies://login` and the web site. *2026-12-18:* also open the web with the
   browser console open: sign in, +1, open a cover, no policy (CSP) errors; Claude `what_now` and `get_stats` answer;
   the connector takes its secret from the header (PRIV-8), then the owner rotates it and makes a new Claude link.

### L4 — The new phone app (owner "merge", then a separate D71 OK)
1. **Owner says "merge"** (rule 1). The release PR `integration` → `main` is merged by the owner. **Check (CI log):**
   unit tests green, "Fail-closed check (B05a)" green, "Signing certificate of this build" = the pinned `44df7f95…`,
   `Hobbies.apk` in the `latest` release; Claude records the APK SHA-256.
2. **Owner gives the separate D71 OK**, then on the phone:
   1. Old app: one last sync, then a fresh backup (L1 step 1 again if anything changed since).
   2. Uninstall the old Hobbies (only the real app; **Hobbies Test stays**).
   3. Install `Hobbies.apk` from the new release page (link given by Claude at that moment).
   4. Open Settings › Backup & recovery › Restore from a file… › the backup from step 1. If Android brought back old
      data by itself on install, restore the file anyway: the file is the reference.
   5. Settings › Online profile: sign in, then the path the P7-12 rehearsal proved (recorded in its report).
3. **Check (read-back):** the counts from the L1 screenshot match (titles per moment, hero level, XP, gold, streak,
   stickers); a +1 reaches the web; the web +1 reaches the phone; Claude sees the change. Any difference = stop (R4).

### L4b — Server wire 2 (*2026-12-18*, own owner card)
Only when the new phone app (P7-04c), the web and the connector all speak wire 2: `deploy-later/20261217120100_p704b_wire2.sql`.
**Check:** `hobbies_head` answers `wire` 2; phone, web and Claude +1 still work; an old wire-1 client is refused with
its update message, nothing written. It never lowers a higher value, so its rollback is fix-forward only.

### L5 — Owner settings checklist (D288, D492)
The owner works through [`P7-13_owner_settings_checklist.md`](P7-13_owner_settings_checklist.md) part B. Claude ticks
nothing on the owner's behalf. **Check:** Backup & recovery shows a checked copy in the real Drive folder.

### L6 — Strict step (only when every client is updated)
Only after the old phone app is gone everywhere and web + connector write through the `hobbies_*` functions:
`deploy-later/20261201130000_b04b_strict.sql`, own owner card (it refuses to run while a profile has two current
picks in one moment). **Check:** direct writes refused, phone/web/Claude +1 still work, one current pick per moment.
This may be a later day; the holds lift only after its strict read-back (acceptance 7).

### L7 — After launch
- Day 1, day 3 and day 7: backups arriving in the Drive folder and checked; sync status calm; Settings › About &
  diagnostics shows no new crash notes; reminders, widgets and the car/bedtime calm still behave.
- Then the owner accepts P7-13 (G27). Afterwards: every later release installs as a normal update (same new key).
- Reminders the project keeps for "when the app is finished" are given then (the deferred gym visit check, the visual
  clean-up pass, parked ideas).

## 3. Rollback plan (D491)

**Default is fix-forward.** A rollback is only used when the step's own row allows it; otherwise a corrected change
is tested on an isolated database / Hobbies Test first and released through the normal route. Never delete the L1
copies during the window.

| Step | What can go wrong | Rollback | Allowed while | Owner stop |
|---|---|---|---|---|
| L1 | Backup or export fails | Nothing changed; fix and repeat L1 | always | — |
| L2 (B04b migration) | Function errors, old app can't sync | `deploy-later/20261201140000_b04b_rollback.sql` by hand | **only before any B04b client wrote** (the script checks and refuses after; then fix-forward with a tested `create or replace function`) | card |
| L2 (P4-06 ids wire) | New titles refused wrongly | Fix-forward with a tested function change (no rollback file exists) | — | card |
| L2 (P7-04b hero guards) | A hero write refused wrongly | Redeploy the function source saved in L1 (functions + one trigger only; no table or row change) | always | card |
| L4b (wire 2) | A client refused wrongly | Fix-forward only (the script never lowers wire); hotfix the client | — | card |
| L3 (functions) | Connector or pairing broken | Redeploy the function source saved in L1 | always (old phone keeps working directly) | card |
| L3 (website) | Web broken | Cloudflare Pages: roll back to the previous deployment | always | owner presses |
| L4.1 (merge) | CI red, wrong certificate | Nothing published (fail closed); fix on a `claude/**` branch, new release PR, new "merge" | always | "merge" again |
| L4.2 before uninstall | Anything | Stop; the old app is untouched | always | — |
| L4.2 after install (R4) | Restore fails or read-back differs | Uninstall the new app, reinstall 1.0.77 from the APK kept in L1, restore the L1 backup (format v2). Anything done in the new app after the restore is lost | until the strict step (L6). If the online profile was **replaced** by the new phone, the old app's direct writes are then ignored (save history), so 1.0.77 works on its own, unsynced, until the fix | card |
| L4 later (bug in the new app) | A bug after a good launch | Fix-forward: hotfix branch → `integration` → `main` on "merge"; installs over the top (same key) | always | "merge" |
| L6 (strict) | A client can't write | The rollback lines in the strict file's header (grant insert/update back, drop `records_one_pick`) | always | card |
| Money | Any unexpected AI spend | Not possible at launch (AI pictures, paid text, story writer and media-card lists all off, D493); once on: revoke the envelope / freeze the account in the journal, lower the provider hard limit | always | owner |

**Data protection during any rollback:** a restore always makes its own safety copy first; restores never pay rewards
twice and never rewind the money journal; Hobbies Test and its data are never touched; nothing from the real save is
uploaded anywhere new.

## 4. Decisions (D490–D494)

| D | Pick | Type |
|---|---|---|
| D490 | Launch runbook shape: §1 go/no-go table + L0–L7 steps in the D85 order, one owner card per live step, every step ends with a check, a failed check stops the run | small (picked under D198) |
| D491 | Rollback: fix-forward by default; per-step rollback table §3; L1 copies (old-app backup, live row export, deployed function source, 1.0.77 APK) kept privately until acceptance + 30 days | small (picked under D198) |
| D492 | Owner settings checklist: own file, part A before launch day, part B after restore; split into "comes back with the restore, check it" and "never comes back after a reinstall, set it again"; replaces the list sketched in D288 (D288 placement unchanged) | small (picked under D198) |
| D493 | AI pictures at launch: **recommended: launch with AI pictures off**; switch them on later as its own owner step (operational transition: standing monthly envelope EUR 10, raise up to EUR 20 max, plus a matching provider hard limit, then P5-PICb deploy). **Owner decides at P7-13** (money card then; nothing decided here) | owner card later (money) |
| D494 | Launch freeze: from L1 until L5 is checked, open PRs get the existing `hold` label and nothing merges into `integration` or `main` except the release PR; uses today's labels, changes no merge rule | small (picked under D198) |
| D753 | *2026-12-18 refresh:* P7-04b hero guards join L2 (after the P4-06 wire), wire 2 becomes its own step L4b after the phone; go/no-go gets G9 (Phase 6 + 7 audits signed off) and G10 (web hardening before it goes live); all paid parts named in the money row | small (picked under D198) |

## 5. In plain words
Launch day is a list of small steps in a fixed order: first safety copies, then the server, then the website, then the
new app on the phone, then the settings. Each step needs the owner's OK and ends with a check. If a check fails, we stop
and use the matching "undo" row. The new app can't update over the old one (new key), so the phone needs one backup,
uninstall, install and restore. AI pictures stay off at launch unless the owner says otherwise then.
*2026-12-18:* two more server steps were added (the hero safety guards early, and "wire 2" only after the new phone app
is in), and two more go/no-go lines (both phase audits done, the website hardened before it goes live).

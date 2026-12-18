# P7-12 Ultimate Bug Check — run script (DRAFT, paper only)

**Status:** DRAFT written 2026-12-15 as P7-11/P7-12 prep. **Runs nothing.** P7-12 is RISKY (release), never sampled, combined
or auto-merged (D289); it starts only on the owner's own words after P7-11 is accepted. This draft turns
[`RELEASE_GATE.md`](../RELEASE_GATE.md) steps 1–7, the D71 block, the v1.1 additions and the plan in
[`P7-09-13_plan.md`](P7-09-13_plan.md) §3 into one ordered script with owner stops and an evidence template, so P7-12 only
has to fill it in. Where this draft and RELEASE_GATE.md differ, **RELEASE_GATE.md wins**; nothing in it is dropped here.
Open items it draws from: [`P7-11_open_items.md`](P7-11_open_items.md) (read its §00 first).
**Refreshed 2026-12-18 (D750):** seven shards (D714), Room v8 + backup format 33 (P7-08), more database suites, the
P7-04b/P7-04c deploy steps and the new phone rows 15–20; changed lines are marked *2026-12-18*.

**Owner stops in this script (each its own card, never assumed):** S1 real-save access; S2 physical background window;
S3 staging project use; S4 the D71 reinstall on the real phone; S5 final phone test; S6 "merge" (that one belongs to P7-13).

## 0. Preconditions (stop if any is missing)
- [ ] *2026-12-18:* Phase 6 signed off (G18 stage: #251 + full re-run, ChatGPT Phase 6 audit, owner card) and the Phase 7
      ChatGPT audit done (pack D752, `P7_audit_prompt.md`).
- [ ] P7-11 accepted (two internal reviewers + ChatGPT phase audit), every traceability row has evidence or an owner disposition.
- [ ] All Phase 5–7 batches meant for release integrated; their RELEASE_GATE lines added (see RELEASE_GATE "Phase 4–5 batch
      checks" and the lines each later batch adds).
- [ ] Release-candidate commit `C` chosen on `integration`; no open PR changes app code after `C` (any later app change = restart at step 1).
- [ ] P7-04 staging project exists (for step 6–7), or the owner chose the disposable local database route for the B04b read-back.
- [ ] Hobbies Test build `N` from `C` published as `hobbies-test-N` (link it in every owner message).

## 1. Unit tests (RELEASE_GATE step 1)
- [ ] `build.yml` on `C`: step "Unit tests" green. Record run id, test count (executed, from the log; not a static count), duration.
- [ ] Local (rule 23): `./gradlew testDebugUnitTest` green on `C`.
- [ ] Script checks without SDK: `python3 .claude/hooks/test_hooks.py`, `bash scripts/check-test-hooks.sh`,
      `node scripts/day-rules-check.mjs`, `node scripts/progression-check.mjs`, `node scripts/eligibility-check.mjs`,
      `node scripts/ids-check.mjs`, `bash scripts/check-private-boundary.sh`, `bash scripts/check-story-wall.sh`;
      *2026-12-18:* `bash scripts/check-room-schemas.sh`, `node scripts/web-parity-check.mjs`, `node scripts/connector-check.mjs`,
      `node scripts/import-marks-check.mjs`, `node scripts/syncwrite-check.mjs`, `node scripts/web-signin-check.mjs`,
      `node scripts/lab-workflow-check.mjs`, and `finance/tests/*.test.mjs` (money gateway, mock only).
- [ ] Server tests: `node supabase/tests/connector-db.test.mjs` and every other `supabase/tests/*-db*` / `hero-readback` test
      on a disposable Postgres (isolated database only; not run in the 2026-12-16 dry run, DEFERRED "Bug Check dry run").
      *2026-12-18* list: `connector-db`, `sync-db`, `p406-ids-db`, `p406-closeout-db`, `p704b-db`, `p705a3-closeout-db`,
      `p705b-db`, `p705b-browser`, `hero-readback`, `disposable-db`, `http-body`, plus the P7-04c phone DB tests
      (`HOBBIES_TEST_PG`, with the `deploy-later/` drafts applied). Two older harnesses need adapting once the P7-04b drafts
      move into `migrations/` (`p406-ids-db`, `hero-readback`; reports/P7-04b_server_drafts.md).

## 2. Full emulator regression (RELEASE_GATE step 2; D164)
- [ ] Commit `C` with `[smoke]` alone (no `[smoke-only:…]`). All shards green **on `C`** (seven since D714; six from D435, three before 2026-12-16; `SMOKE_SHARDS` gives the count); each log says
      "SMOKE MODE: FULL (shard n/7)"; selector self-test "union … exactly every section" passed; shard 1's update started from
      `hobbies-test-228`; "Full run result (all shards)" green.
- [ ] Every section present today runs: B03a … B25, B04b, B05a, B12-B14, B15-B16, P4-02 … P4-17, P4-SAFE, P5-01 … P5-08a,
      P5-PIC, P5-09 … P5-15, P6-xx, P7-xx (87 sections on 2026-12-17, 99 on 2026-12-18 in `scripts/smoke-sections/`), plus every section later batches add. Unlisted sections fall in shard 3 (check the log lists them).
- [ ] Record every shard's run id, head sha, Hobbies Test build number. A re-run of a flaky step is noted, not hidden (D32).

## 3. Phone checklists on build `N` (RELEASE_GATE step 3; short form D165)
Owner, one evening session if possible, Hobbies Test only, next to the real app. Each line points to the report's tap-by-tap steps.
- [ ] Phase 1–3 checklists: RELEASE_GATE B02a … B25 sections (incl. **B19 phone retests**).
- [ ] Phase 4–7 checklists: RELEASE_GATE "Phase 4–5 batch checks" (pointer lines run to P7-09d since 2026-12-17) (P4-11 picture library, P4-12a Drive backup, P4-12b private
      box, P4-13 queue, P4-13b Workshop, P4-14b favourite, P4-15 prayer, P4-15b reminders, **P4-16 at the gym**, P4-17c key age,
      P5-01 backup on Drive, P5-02a/b/c, P5-03a, P5-05a, P5-06b, and every later batch).
- [ ] Physical items owed (P7-11_open_items §4): gym visit; background digest + driving retry; real Drive folder backup,
      readback, pruning and renamed copy; full-motion night-stash after restore; TalkBack (Stats, Weekly recap, all main
      screens); predictive Back; low-end rendering; "Use my location once" on API 26–30 if such a phone is available; Kobo
      favourite while off; prayer reminder re-arm after reboot/update/zone change; real sign-in link (D340); widgets on a real
      launcher; Open in Mihon with real Mihon; TalkBack on the hero creator and story readers. **S2** for the background window.
      *2026-12-18* (open items §00.5): a real own Goodreads/MyAnimeList import on Hobbies Test; lock-screen privacy of
      notifications and the tile (D717); battery saver slows the living scenes; one real "One moment" widget set-up.

## 4. Isolated copy of the real save (RELEASE_GATE step 4; D71; S1)
Never in CI, never in the repo, never on live sync. Results recorded as pass/fail and hashes only.
1. [ ] Owner makes a fresh backup in the **real app** (production 1.0.77, backup format v2); copies it only to their own phone/computer.
2. [ ] Owner restores it into **Hobbies Test `N-1`** (the previous test build; no online profile, own key).
3. [ ] Record "before" hashes in Hobbies Test (test hook / Settings › About): titles + ids, logs, ratings, history, XP, level, gold,
       gear, house, stickers, freezes, claimed ids count + hash, canon, assets, private records count.
4. [ ] Install Hobbies Test `N` **over** `N-1` (normal update). Open, wait for migrations (automatic safety backup made first).
       *2026-12-18:* the Room 7→8 step keeps a raw pre-migration copy once (`no_backup/pre-migration/to-v8`, P7-08 D724): check it exists.
5. [ ] Record "after" hashes; compare exactly (§5). The first reward round adds only the ledger checkpoint (P4-07 line).
6. [ ] Also restore the same v2 backup **directly** into a fresh Hobbies Test `N` (the D71 path the owner will use) and compare again.
7. [ ] Legacy recovery, four separate checks (AM-06): synthetic Room 2 → candidate; backup v2 → candidate exact; ordinary
       Test update; D71 reinstall rehearsal (backup → uninstall old-key app → install new-key app → restore) on test copies only.

## 5. Verify (RELEASE_GATE step 5) — exact compare table
| Area | Expect | Evidence |
|---|---|---|
| Migration | every Room db (`AppDatabase` v8 since P7-08, `LibraryDatabase`, `BoxDatabase`, `StoryDatabase`) at its exported schema; no data lost; imported titles stay dormant (D720) | hashes before/after |
| IDs | no item/log id re-keyed (rule 4); P4-06 wire ids unchanged | id list hash |
| Progression | XP, level, streak, tiers equal (no retro pay, nothing taken; rule 5) | hero fields |
| Inventories | gold, gear, house, stickers, freezes, wardrobe, encounters, companions, cards equal | hero fields |
| Rewards | claimed ids ⊇ before; nothing paid twice (replay one day: no new claims) | claimed count + hash |
| Backups | current format (33 since P7-08) round trip exact; formats 1–32 restore; older app refuses newest format | round-trip compare |
| Restore | C03 multi-store restore (game, pictures, private box, story) consistent; "Restore game only" leaves private records | per-store hashes |
| Money (C02) | F01–F06 on the candidate journal; a game restore never rewinds spending; widgets never dispatch; static + runtime gateway check | test ids + journal dump hash |
| Privacy (C04/G09) | prayer records local/encrypted; no private fields in backup extras, cloud rows, logs, notifications, widgets | scan result |
| Sync | B04b checks on staging only (§6); hero read-back (§7) | staging run ids |
| Signing | real app signed with `44df7f95…18cf8c9f4` (`[signing-check]` run); Hobbies Test only with the test key | run id + cert hash |

## 6. Staging (S3) — B04b closeout staging checklist + C10 matrix
- [ ] RELEASE_GATE "B04b closeout — mandatory staging checklist", every line, on the P7-04 staging project with synthetic data:
      real Auth + JWT isolation, RPC grants/`search_path`, website + connector, Realtime reconnect, concurrent writes / lost
      responses, legacy-data migration + strict step, old/new client window, backup/restore/new-device, secrets handling.
- [ ] B05a server lines: SEC-01 cross-user inserts refused, connector secret not in hosted logs, `hobbies-pair` error text.
- [ ] C10 compatibility matrix: old phone + new web, new phone + old web, old connector, stop at every step boundary, low
      space, network loss, wrong key, partial deploy, old client writes. Rollback script rehearsed (migrate → roll back → migrate).
- [ ] D85 order rehearsed on staging: migration → connector + website → phone → strict step. *2026-12-18 full order:* B04b
      migration → P4-06 ids wire → P7-04b hero guards → connector + website (P7-05 waves + 05d) → phone (P7-04c) → wire 2
      → strict step (reports/P7-04b_server_drafts.md "Not in this batch").

## 7. B04b strict hero read-back on the real-save copy (release blocker; S1)
- [ ] Route chosen by the owner: P7-04 staging-only variant against the isolated staging project, **or** a disposable local
      database on the owner's computer. Never CI (public logs), never live.
- [ ] Replace the (staging/local) online profile from the copy; read the hero back; compare field by field incl. the 64-bit
      `seed` (never through JavaScript, rule 6). Record pass/fail + hashes only.
- [ ] Owner approval recorded → blocker closed in RELEASE_GATE and EXECUTION_ORDER. Without it P7-13 cannot start.

## 8. Physical background (C09; S2)
- [ ] Owner-approved window on the owner's phone with Hobbies Test `N`: release check + digest, driving retry, prayer reminders
      (lock screen shows no text, reboot, Doze), automatic gym stay, daily backup job, Discover daily refresh and ritual alarms (P7-01/P7-02, G23). Battery note per P7-09 method.

## 9. Final owner phone test (step 6; S5)
- [ ] One short list, tap by tap: start, +1 in every moment, finish a title (recap once), Hero tab (scene, wardrobe, bosses,
      companions, cards), backup to the real folder + restore, look and feel at night and in the car (calm). Owner says "phone ok".

## 10. Output (readiness, not release)
- Report `reports/P7-12.md`: commit `C`, build `N`, run ids, the §5 table filled, every step pass/fail, residual risks,
  open items with owner dispositions, LAUNCH checklist (P7-13 step 4, D288) rebuilt from the release docs:
  backup folder (real Drive), automatic backups on, AI monthly cap EUR 10–20 (FQ06), notification permission, connected apps
  and keys, location "Allow all the time" only if gym auto-check wanted, accessibility + usage access for the scroll catcher,
  exact alarms, private box recovery code stored safely, Kobo switch, bedtime/quiet hours.
- Two internal reviewers (high effort) + one ChatGPT review. Then P7-13 waits for the owner's word.

## Evidence record template (copy per step)
```
Step: <n.m>   Result: PASS | FAIL | NOT RUN (why)   Executed: yes | static only
Commit: <sha>  Build: hobbies-test-<N>  Run id(s): <…>  Time (UTC): <…>
Compared: <fields>  Hash before: <…>  Hash after: <…>
Owner approval (if a stop): <quote + time>   Notes / residual risk: <…>
```

## Plain summary
This is the checklist the team will follow for the big final test before release: run every automatic test, the full
emulator run, every phone check, then try the update on a private copy of your real data (never online) and compare every
number. It also lists the moments where you must say yes yourself. Nothing runs now; it just saves time later.

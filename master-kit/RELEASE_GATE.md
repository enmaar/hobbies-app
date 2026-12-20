# Ultimate Bug Check — production release gate (cumulative)

Required before **any** production release (merge into `main`). Owner decision: D32 amendment, 2026-12-01.
Nothing here is skipped because an earlier batch passed. Each batch adds its own lines below when it is accepted.

## How to run it
1. **All unit tests** pass in CI on the release commit (`build.yml`, step "Unit tests").
2. **Full emulator regression suite** (`smoke.yml` on the release commit): every step of `scripts/smoke.sh`, 0 failures. A FULL run (`[smoke]` without `[smoke-only:…]`, log line "SMOKE MODE: FULL"); targeted runs (D145) never count here. Since D164 (2026-12-13) a FULL run is **all shards on the same commit** (three; six since D435; seven since D714; `smoke.yml` matrix from `SMOKE_SHARDS`, one emulator job each): it counts only when every shard is green on one commit ("Full run result (all shards)" green), each log says "SMOKE MODE: FULL (shard n/N)", the selector self-test "union: the shards together are exactly every section" passed, and shard 1's update test started from Hobbies Test 228 (Phase 3).
3. **Every earlier batch's phone checklist** (list below) on Hobbies Test built from the release commit.
4. **Upgrade from the current real app with an isolated copy of the owner's real save:**
   - Make a backup in the real app; copy it only to the owner's own phone/computer (never into logs, reports or the repo).
   - Restore it into Hobbies Test (separate package, own key, **no online profile**, so it can never reach live sync).
   - Install the release-candidate Hobbies Test over the previous one and check the data is unchanged.
5. **Verify:** migration, progression (XP, level), inventories (gold, gear, house, stickers, freezes), rewards (nothing paid
   twice, nothing taken), backups and restore (round trip exact), synchronization (B04b checks, isolated only) and signing
   (production certificate unchanged; Hobbies Test only with the test key).
6. **Final owner phone test** of the release candidate.
7. **Explicit owner approval** ("merge") before the release.

Never expose the copied save to live production synchronization. Never install a test build over the real app.

### D71 — first production release from the new public repository (one time only)
The repository moved to `enmaar/hobbies-app` with a **new production key** (D71). The first real app released from it
**cannot install as an update** over the real app on the phone (different certificate). For that one release only, step 4's
"install as update" and B05a's "installs as an update over the current real app" are replaced by:
- [ ] A `[signing-check]` or manual run on a `claude/**` branch shows the real app signed with the new pinned certificate `44df7f95…18cf8c9f4`.
- [ ] Rehearsal on the isolated copy of the real save: backup from the current real app restored into the release-candidate build, every title, log, hero, inventory and setting identical (the restore path the owner will use).
- [ ] Owner, only after an explicit OK: online profile synced and a fresh backup file saved outside the phone (e.g. Drive), then uninstall the old real app, install the new one, restore / sign in to the online profile, and check the hero, titles and streak.
- [ ] Afterwards: every later release installs as a normal update again (same new certificate).

## Cumulative checklist (add per accepted batch)

### B02a — Hobbies Test and CI gate
- [ ] Hobbies Test installs next to the real app; the real app and its data are untouched.
- [ ] Update over the previous Hobbies Test build keeps the data (same test key).
- [ ] CI blocks publishing when a unit test fails.

### B02b — Backup and restore
- [ ] Back up now → restore → the save is exactly the same (fingerprint).
- [ ] Older backup formats (v1–v4) restore; a newer format is refused with a clear message.
- [ ] After a restore the online profile waits for a tap (sync hold), also after a restart.
- [ ] Interrupted restore recovers the save from before.
- [ ] Folder backup to a real Google Drive folder (still to be checked on a phone).

### B03a — Stable rewards
- [ ] An older hero is migrated once: XP, level, gold, gear, house, stickers and claimed rewards unchanged.
- [ ] D29: freezes wrongly spent by the old rules are given back once, never again after restarts/restores.
- [ ] Exact XP preservation: the migration's XP equals what the old rules showed at that moment (`StableRewardsTest` on the pinned B03a fixture, plus the isolated copy of the owner's real save); the emulator check on the aging fixture only checks a range (B12–B14 final review).
- [ ] A bought freeze protects only days from its purchase on.
- [ ] Quests, golden days, boss tiers and surprises stay fixed; Undo/Redo never rolls again.
- [ ] Max 3 surprises per game day including pity; owed pity is paid once.

### B03b — One day rule (04:00)
- [ ] The update itself pays nothing and changes nothing earned; the streak shown is not lower than before.
- [ ] Hero, Home, Stats and widgets show the same streak; texts say "safe until 04:00" / "Next daily quests at 04:00".
- [ ] An episode after midnight counts for the evening before (streak, goal); history shows its real date.
- [ ] Backup format 5 is made and restores exactly; B03a builds refuse it.
- [ ] A time-zone change is recorded and moves no settled day.
- [ ] Mandatory carry-forward (B03b acceptance): a save **without a hero** keeps its switch-over moment (`Settings.dayRuleAt`) through backup and restore (fixed in B04a: backup `extras.dayRuleAt`; verify here).

### B04a — Same progress rules everywhere
- [ ] E-book +5% logs 20 minutes on the phone, the web and Claude; at 100% nothing is logged.
- [ ] Today's goal shows the same number (different moments) on the phone, the web and Claude.
- [ ] Finishing twice logs one FINISH; the phone only suggests the next title; the web and Claude never start a Bedtime show.
- [ ] Undo puts back the last +1 once and never overwrites a newer change; the same timer session is logged once.
- [ ] Claimed rewards, gold, XP and the day rule are unchanged after the update; no old log rewritten.
- [ ] Before deploying the web version or connector: the shared cases (`node scripts/progression-check.mjs`, `node supabase/tests/connector-db.test.mjs` on an isolated database) pass.
- [ ] Closeout: stopping the timer when the save fails keeps the timer running (nothing lost); Undo after a failed save still works once; a +1 right after Undo counts.

### Production blockers carried to B04b (from the B04a review; all must be done and checked here)
Implemented in B04b (reports/B04b.md §13 maps each to its tests); re-check each one in the Ultimate Bug Check.
- [ ] Durable operation IDs across app restarts.
- [ ] Claude `operation_id` and other unknown log fields kept by phone synchronization.
- [ ] Concurrent retries of the same remote operation applied once.
- [ ] Atomic, conflict-safe progress across phone, web and Claude.
- [ ] Remote writes during local progress transactions handled safely.
- [ ] One current pick per moment enforced across clients.
- [ ] Reward state, claimed IDs and inventory reconciled together.
- [ ] Time-zone history consistent across clients (daily goal after travel).
- [ ] Safe post-restore synchronization; new-device recovery.
- [ ] Sync cursors, tombstones and remote deletions.
- [ ] Real database integration tests in an isolated environment.
- [ ] All B02b, B03a and B03b safeguards still pass.

### B04b — Reliable, recoverable sync (check only against an isolated or staging profile, never the live one before approval)
- [ ] P4-06: deploy `20261209100000_p406_ids_wire.sql` right after the B04b migration (same order and owner approval); then `hobbies_head` answers `wire` 1 / `wireMin` 1, a new title/session with an unsafe or disagreeing number is refused, old rows stay editable; the real app updated from production numbers new titles and sessions below 10^14 (reports/P4-06.md).
- [ ] Deployment order followed: migration → connector + website → phone app → strict step last (reports/B04b.md §12), each with the owner's approval; checked first on a Supabase branch/staging project.
- [ ] Offline: +1, timer and drive time wait on the phone ("Offline — changes saved"), survive a restart, and arrive online exactly once.
- [ ] The same notification button or timer delivered again (also after a restart) adds nothing.
- [ ] A +1 on the phone and on the web at the same time: both count. A rename on the web and a +1 on the phone: both stay.
- [ ] A title deleted on one device does not come back from another.
- [ ] After a restore: sync paused; "Replace my online profile" shows a preview, asks to confirm, keeps a copy of the old online profile, and the online profile then equals the phone. "Use my online profile" makes a safety backup first.
- [ ] A new phone signing in recovers the profile (titles, history, hero with the same seed, claimed rewards, gold, stickers, freezes); nothing is paid twice; the old phone then shows the hero read-only.
- [ ] The web and Claude can't change the hero; their "today" goal equals the phone's after travelling.
- [ ] Backup format 6 restores exactly; format 1–5 backups still restore (their seals still match); B04a builds refuse format 6.
- [ ] The real app has no plain-http permission and no test server (only Hobbies Test, only 10.0.2.2).
- [ ] B04b closeout: every item below in "B04b closeout — mandatory staging checklist" done and recorded.

### B04b closeout — deployment window, legacy clients and rollback (owner-approved review, 2026-12-01)
**Order (each step only with the owner's approval, first on staging):** (1) additive migration `20261201120000_b04b_reliable_sync.sql`; (2) connector + website (they need step 1); (3) the phone app release; (4) the strict step `supabase/deploy-later/20261201130000_b04b_strict.sql` last, only after every client writes through the `hobbies_*` functions.

**While older clients still write `records` directly (between steps 1 and 4), checked by the isolated database tests (sync-db "8 closeout", "12 closeout"):**
- Older clients have no operation ids or save histories: their writes keep working on a profile that was never replaced, get change numbers (so B04b clients receive them) and can never bring a deleted row back (the trigger ignores it).
- After a profile was replaced on purpose (it has a save history), direct writes from older clients are ignored, like the functions refuse a stale history (`epoch`). Old devices must update before they can sync into it.
- The hero: once a B04b phone is the hero's writer, direct hero writes from anyone else (older phones included) are ignored, and B04b hero writes also carry the ownership generation (a write from before a transfer is refused).
- Known and accepted until step 4: two *older* clients writing the same row directly can still overwrite each other (today's behaviour, not made worse). Step 4 removes direct writes and adds the one-pick rule.

**Rollback:** before any B04b client has written, `supabase/deploy-later/20261201140000_b04b_rollback.sql` removes the functions and the trigger (tested: migrate → roll back → old behaviour → migrate again). It refuses to run once B04b clients have written (operation records, a save history, a hero writer, archive or staged rows exist): then roll **forward** with a corrected `create or replace function`, tested on an isolated database first, because removing the trigger would reopen deleted-row resurrection, lost updates and hero overwrites. Rolling back step 4: see the header of the strict file.

### Recovery copies (closeout §7) — procedure
- **On the phone:** before "Use my online profile" a sealed backup `before-recover-…json` is made (listed in Backup history as "Before using the online profile"; restorable like any backup; it holds unsent changes, D45). Before a restore: `before-restore-…json` (unsent changes are put back automatically if the restore is undone). Copies made by the sync (`recovery-online-profile-before-replace-…`, `recovery-deleted-elsewhere-…`, `recovery-hero-not-sent-…`) are sealed with a SHA-256 of their exact content (`RecoveryCopy.open` reports damage).
- **Online:** a replacement archives the previous profile row for row in `records_archive` (with its save history).
- **Putting a replaced profile back:** take the live rows of the copy (or of `records_archive` for that history), stage them with `hobbies_restore_stage`, commit with `hobbies_restore_commit` against the current change number. The old profile comes back exactly (hero seed digit for digit); retrying the same commit is answered `duplicate` and creates no extra history. Tested: SyncEngineDbTest `closeout7_…`, sync-db "7 closeout".

### B04b closeout — mandatory staging checklist (NOT run yet; must not be reported as passed until it is)
*Local rehearsal (D505-D509, 2026-12-16), not staging:* item 2 (real JWT isolation: direct table access, all six `hobbies_*` functions for another account's id, the archive), item 3 (anon refused on every function with 401/403 + 42501; `search_path` pinned on every owner-rights function), item 7 partly (migration on synthetic legacy rows, rollback allowed before and refused after B04b clients wrote, then the strict step; the one-pick rule is not exercised there) and the hero part of item 9 (replace online, use online, hero transfer) run on every relevant push on a throwaway local Supabase stack (`StackRehearsalTest`). Hosted staging stays required for these boxes; e-mail-link sign-in, Realtime, the real website and connector are not covered there.
Run on a separate staging Supabase project or branch with synthetic data only (no paid staging, account changes or deploys without the owner's approval; never the live profile):
- [ ] Real Supabase Auth and PostgREST (not the isolated test database): sign-in by email link and by computer code.
- [ ] Real JWT identity and account isolation: user A can't read or write user B's rows, functions or archive (direct table access and every `hobbies_*` function).
- [ ] RPC permissions: grants/revokes as in the migration; `security definer` functions with `search_path = ''`; `anon` refused; `service_role` only from the connector.
- [ ] The real website and the real connector against staging: +1, finish, reorder, delete, the stale-history message.
- [ ] Realtime: disconnect and reconnect (airplane mode, app in background) without missed or doubled changes.
- [ ] Concurrent writes and lost responses on real HTTP: phone + web + Claude +1 at once; a dropped answer retried.
- [ ] The migration on a copy of representative **synthetic** legacy data (old-style rows, tombstone-free, hero present), then the strict step; the one-pick check.
- [ ] New and old client compatibility during the window (old phone build + new web; new phone + old web), as described above.
- [ ] Backup, restore and new-device recovery end to end against staging (replace online, use online, hero transfer).
- [ ] Production secrets handled safely: no keys in the app, reports, logs or commits; staging keys separate from production.

### B05a — Security and privacy (signing, secrets, privacy; reports/B05a.md)
**Signing (every item before the first release from this branch):**
- [x] The owner added `HOBBIES_KEYSTORE_BASE64` (and keeps `HOBBIES_SIGNING_PASSWORD`); a `[signing-check]` run said "production-signed with the key file and password from the repository secrets" and the real APK carried the pinned certificate `791948e7…ba1bc3c4`. *(2026-12-01: secret added by the owner; check run 46706162626 (manual run on claude/project-thread-u0d7ni) printed that line and the real APK carried `791948e7…ba1bc3c4`, same as the published app.)*
- [x] `app/hobbies.keystore` removed from the repository only after that run (history keeps it, see D48); the owner confirmed a safe offline copy of the key file and password. *(2026-12-01: removed after run 46706162626; the owner keeps a private copy of the key file and password (Google Drive).)*
- [ ] On the release commit: the CI step "Fail-closed check (B05a)" passes (no secrets → the real app is refused); the main run builds with the secrets and the certificate check passes (pinned + published).
- [ ] The release APK installs as an **update** over the current real app on the phone (same certificate; never uninstall).
- [ ] Hobbies Test still carries only the test certificate `6abcf068…bd0e9e7c`.

**Privacy on the phone (check on the release candidate, real app after update):**
- [ ] A RAWG key saved before the update still works for game search, is shown as dots, and is no longer in the backed-up settings (emulator "B05a secrets and logs").
- [ ] Settings › last error and the online status show no keys, tokens or e-mail addresses; the status says "Car Bluetooth: set", not the car's name.
- [ ] A new backup holds no keys or tokens; Google's device backup rules still leave out `secrets` and `cloud` (PrivacyRulesTest).

**Server side (with the B04b deployment, each step with the owner's approval, first on staging):**
- [ ] Deploy the hardened connector (`hobbies-mcp`: encoded queries, secret format check) and `hobbies-pair` (no internal error text) together with the B04b connector.
- [ ] Every `hobbies_*` function on hosted Supabase: another account's `p_user` refused, `anon` refused (repeat the sync-db "B05a" checks with real JWTs; also in the B04b staging list).
- [ ] Supabase Security Advisor on staging and live: no table without RLS, no function executable by `anon`, no mutable `search_path` warnings.
- [ ] Supabase Auth URL settings: redirect URLs only `hobbies://login` and the pages.dev site; no others.
- [ ] Edge function logs: check whether request paths (the Claude link secret is in the path) are kept; if so, make a new Claude link after the log retention period and turn the old one off.
- [ ] Pairing codes: decide on a rate limit for `redeem` (today: 8 characters from 31, one use, 5 minutes, one live code per account; guessing is not practical, see reports/B05a.md §5.6).
- [ ] The repository stays private (D48); the old source export in the project files (`exports/hobbies-source-code.zip`, has the old password but not the key) is deleted or replaced, by the owner's choice.

### B05a closeout — carry-forwards from the independent review (9.3/10, 2026-12-01)
SEC-01 (fixed in the closeout, see reports/B05a-closeout.md): the `records_rev` trigger now refuses a direct write into another profile before any privileged step. Re-check on staging with real JWTs:
- [ ] SEC-01 on hosted Supabase: user B's direct `insert`/`upsert` into user A's `records` (hero, item, log) and anonymous inserts are refused with an error; A's `sync_heads` (change number, history, hero writer) and rows are unchanged. Own legacy writes, the functions and the connector still work.
- [ ] **Secret injection only for signing runs:** pass `HOBBIES_SIGNING_PASSWORD` / `HOBBIES_KEYSTORE_BASE64` to the build step only on `main`, on a manual run and on `[signing-check]` (today they reach the step on every branch run and the script removes them in unsigned mode). Consider a protected GitHub environment if the plan allows it.
- [ ] **Manual runs (D47):** "Run workflow" by hand is a signing run on any branch. Only people with write access can start it (today: the owner and this assistant's GitHub app). Keep it that way, or limit signing runs on manual dispatch to `main`.
- [ ] **Connector secret in hosted logs** (B05a acceptance: the final fix must stop continuing exposure of usable secrets, not only hide them): the Claude link secret is in the URL path. Check Supabase edge-function and API logs; if paths are kept, move the secret to an `Authorization: Bearer` header in Claude's connector settings (supported by `hobbies-mcp`) or make a new link after the old logs expire, and turn the old one off.
- [ ] **Redaction coverage:** add URL fragments (`#access_token=…`, used by sign-in links), `refresh_token`/`code` in fragments, and any new linked-app formats to `system/Redact.kt` with tests (app change; carried into B11 per the B05a acceptance).
- [ ] **Historical backups and diagnostics:** older backups made before B05a, the old single daily backup file and `last_error.txt`/status rows written before B05a may contain a RAWG key (Google device backup) or an unredacted error text. Review once: clear the online `status` row's old error (it is replaced on the next sync), and decide whether old Google device backups need anything (they stay in the owner's Google account).
- [ ] **Connector link revocation:** turning a link off in the web version removes its hash; verify on staging that the old link is refused immediately (no cache).
- [ ] **Pairing:** concurrent redeem of the same code gives one sign-in only (the code is deleted in one statement; verify on staging), plus the rate-limit decision above.
- [ ] **Realtime isolation:** user B's Realtime subscription never receives user A's `records` changes (row level security on Realtime, staging).

### B11 — Design system and categorized Settings (reports/B11.md)
- [ ] Every Settings category page opens and Back returns to the overview; every control of the old page is reachable (inventory in reports/B11.md §4).
- [ ] Settings at the largest font size and on a narrow phone: nothing cut off; bottom tab labels on one line.
- [ ] Keys and tokens in Connected apps show as dots; the eye button reveals them only on demand.
- [ ] An error text that contains a sign-in link with `#access_token=…` shows the token hidden (Redact.kt).
- [ ] The real app keeps all its settings after the update (same summaries on the overview as before).
- [ ] (B11 review) The real app refuses the Design system page (`settings/design` deep link opens nothing of it).
- [ ] (B11 review) Secret fields open the password keyboard with no suggestions; a key typed there never appears in keyboard suggestions afterwards.
- [ ] (B11 review) **TalkBack by a person:** the Settings overview, a page with switches and a stepper, and the bottom bar read clearly.


### B12–B14 — Appearance, Home order, Continue bar (reports/B12-B14.md)
- [ ] The real app after the update looks exactly as before (default look, classic order, all six moments shown).
- [ ] A backup from before B12 restores on the new build and keeps the current look; a backup with a look restores it exactly; older builds still restore a new backup.
- [ ] The look and Home order sync between phone and web profile (top-level prefs fields `ui.*`, closeout) without changing other settings; the web keeps the fields.
- [ ] On **hosted staging** with two devices: different appearance / Home-order changes made at the same time both survive, a reset to default reaches the other device, and an older client keeps the `ui.*` fields (closeout; checked locally on the real SQL functions only).
- [ ] Restricted motion (Reduced/Off, Remove animations, night, driving): no full-screen celebration, confetti or fanfare; rewards still paid once.
- [ ] Remove animations together with night or driving: big moments wait (nothing pops up) until the night or drive is over (B12-C01).
- [ ] Every card size, largest text and covers off: every moment card keeps +1 and its other actions.
- [ ] Hidden moments: titles in Library and search, not in the Continue bar; showing them again changes nothing else.
- [ ] Continue bar: never covers Home cards, Hero stats or the tabs (small phone, largest text, landscape, gesture navigation); a running timer always shows Stop and save.
- [ ] TalkBack by a person: Appearance choices, Move up/down on moments, the Continue bar ⋮ menu.

### B15–B16 — Hero navigation and motion (reports/B15-B16.md)
- [ ] Hero: all six parts reachable as tiles at the smallest and largest text on the owner's phone; nothing cut off; Back returns to the overview first.
- [ ] Break and streak freezes reachable from the Hero screen (link + dialog, or the break card while on a break).
- [ ] TalkBack by a person: Hero tiles (name, count, "showing"), the break dialog, the bottom tabs.
- [ ] Predictive back on a real Android 14+ phone: the page follows the swipe and Back still works everywhere.
- [ ] Motion Full / Reduced / Off and Android's Remove animations: screens change in ≤ 300 ms, instantly with Off; no action waits for an animation.
- [ ] Weapon flight, level glow and house crossfade: only with Motion Full, never at night or in the car; rewards paid once whatever is shown.
- [ ] Celebration sound and buzz: off at night, in the car and (sound) on a silent phone; the switches stay on the phone only.

### B17 — Completion and queue flow (reports/B17.md)
- [ ] Update from the real app on the isolated copy of the real save: Room 3 → 4 migration, all titles and logs unchanged, **no flood of old Boss defeated recaps**.
- [ ] One finish on the phone, the web and Claude (after the connector deploy): exactly one recap on the phone each, loot once, the first Up next title becomes current, nothing launched.
- [ ] Bedtime: "Saved. Goodnight." only, nothing promoted or started; the recap and promotion come after 04:00, once, also after a restart.
- [ ] Ratings, notes and quotes survive a backup/restore and sync to the web; editing them never changes gold, XP or logs.
- [ ] A restore never replays recaps or celebrations.
- [ ] `app/schemas/.../4.json` matches the generated schema.
- [ ] B17 closeout: a finish made offline arrives online with its promotion in one step (no finished title without a new pick, never two picks); a recap open when the app is closed comes back once, quietly, with the same loot; the next-day Bedtime pick happens after 04:00 even after a restart; an older app refuses a format 7 backup without changing anything.
- [ ] B17 final closeout: a promoted title put on hold or finished before the sync keeps that state on the phone and online; closing a recap left open across a restore changes nothing in the restored save; boss loot of a recap that disappears is cleaned up without a hero change; a linked-app "Did you finish it?" appears once its report is saved.

### B18 — Library search and Someday backlog (reports/B18.md)
- [ ] Update from the real app on the isolated copy of the real save: Room 4 → 5 migration, every title keeps its id, status and history; old On hold titles show as Paused.
- [ ] Someday and Abandoned titles are never promoted by a finish (phone, web, Claude after the connector deploy) and never become a second current pick.
- [ ] Someday / Paused / Abandoned and favourites survive a backup/restore (format 8) and sync to the web and back; an older app refuses a format 8 backup without changing anything.
- [ ] Library search, filters, Cover grid and drag reorder on the owner's phone at normal and very large text; TalkBack Move up / Move down / favourite / Move to Up next.
- [ ] (B18 closeout) Someday / Abandoned titles show no +1, timer or "Open in" on the phone, and a timer already running for one can still be stopped; changing the moment keeps Someday / Paused / Abandoned.
- [ ] (B18 closeout) **Older-client limitations** (documented, accepted; no new statuses, D62). Clients that don't know `shelf`: Android Hobbies before B18 (build ≤ 169 and the current real app), a web version from before B18, and the Claude connector as deployed today. Plain edits merge field by field, so they keep a shelf they don't know. To them a Someday or Abandoned title is plain "On hold": not in Up next, never promoted by a finish (D60), never a second current pick. But:
  1. they may still log a +1 / session on it (the B18 phone, web and connector refuse it);
  2. if one of them moves such a title out of On hold and later back into it, the old Someday / Abandoned shelf comes back (B18 clients clear it);
  3. they don't show Someday / Abandoned / favourites, and an app before B18 refuses a format 8 backup.
  Before release: install the phone app and deploy the web version together, and deploy the connector with the owner's OK, so no old client keeps writing; verify on the isolated copy of the real save that every title still has its status and no title shows a shelf it shouldn't.

### B19 — Quick add and metadata enrichment (reports/B19.md)
- [ ] On the real phone, share a link from each source the owner uses (Steam app, YouTube, AniList/MyAnimeList, Goodreads, a store) to the **real** Hobbies after the update: the preview fills in, Cancel adds nothing, Add puts the title in the chosen moment and place (Now / Up next / Someday), and it appears on the web.
- [ ] Duplicate check on the isolated copy of the real save: sharing a title that is already current, in Up next, Someday, Paused, Abandoned or Finished shows the warning and adds nothing without "Add it anyway".
- [ ] "Now" on a moment with a pick: the old pick is first in Up next with its progress, dates and history unchanged; Bedtime and finished titles untouched.
- [ ] Quick add offline and with a service down: the name from the link stays, Add still works.
- [ ] The Quick add long-press shortcut and the home-screen "+" on the owner's launcher (the real app's shortcut opens the real app, never Hobbies Test).
- [ ] The public services (Steam, AniList, YouTube oEmbed, Open Library, TVmaze) still answer as in the B19 live check; a changed answer only falls back to manual entry.
- [ ] (B19 closeout) On the real phone: editing a title after its info arrived drops that info ("tap a match"); the "Add it anyway" tick clears when the title or its matches change; Add can't be tapped twice and Cancel is off while saving.
- [ ] (B19 closeout) "Replace my online profile" on the isolated copy of the real save reads back identical, including the hero row (one unreproduced hero read-back mismatch in CI run 47154917261).
- [ ] (B19 acceptance, 2026-12-03) The owner phone checks of B19 (reports/B19_phone_steps.md, B19-closeout_phone_steps.md and the optional B19-final-closeout_phone_steps.md) were not confirmed before acceptance: run them on the owner's phone before release.
- [ ] **UNRESOLVED PRODUCTION RELEASE BLOCKER (B19 final closeout, 2026-12-03):** in CI run 47154917261 (build 184) "Replace my online profile" read back an `rpg:hero` row different from the one sent. Cause unknown, not reproduced (runs 47161697928, 47179366565 and earlier B19 runs passed; deterministic Postgres test `SyncEngineDbTest.b19_heroWithEveryKindOfValueReadsBackIdentical` passes). No production release until it is explained, or until the Ultimate Bug Check replace on the isolated copy of the real save passes and any mismatch report (field list in the error, `replace-check-*.json` recovery copy) is examined. The integrity comparison must not be weakened.
  - **B22 finding (2026-12-06): probable cause found and reproduced.** Emulator run 47588623798 hit the same mismatch with the new field report: hero log line `"… · +230 gold"` read back as `"… �� +230 gold"`. The emulator's isolated test server (`supabase/tests/test-server.mjs`) decoded each network chunk of a request body on its own (`s += chunk`), so a character whose two UTF-8 bytes arrived in two chunks became two replacement characters (only large rows like the hero span several chunks, hence intermittent). Reproduced locally and fixed in `542332e` (`http-body.mjs`, joined as bytes first; `http-body.test.mjs` in CI). The phone app, PostgREST and the live Supabase are not involved. The comparison was not changed. **2026-12-06: the independent reviewer accepted this explanation (B22 review, 9.4/10).** Box stays open until the owner approves and the Ultimate Bug Check replace on the isolated copy of the real save passes.
  - **Throwaway Supabase rehearsal (D505-D509, 2026-12-16; owner: "the hero read back test can use a throwaway").** `StackRehearsalTest` on a disposable local Supabase stack (`scripts/supabase-stack.sh`, workflow "Hero read-back rehearsal") runs the REAL phone code (SyncEngine + HttpRemote) through real GoTrue JWTs, PostgREST and Kong: "Replace my online profile" with a ~140 KB today-shaped synthetic hero reads back exactly (seed digit for digit, no U+FFFD, today's decoder returns the hero sent), a second phone recovers it, and it still reads back after the strict step. Failing-first: one broken character is reported as `rpg:hero: log[699]`. Synthetic evidence only: whether it replaces the real-save replace in the Ultimate Bug Check is the owner's decision there; until then this box stays open.

### B20 — Duration, pace and stable boss HP (reports/B20.md)
- [ ] Room v5 → v6 and backup format 9 on the isolated copy of the real save: every title, log and id kept; the hero's bosses show the same HP right after the update (runs created from today's values, no loot paid or lost).
- [ ] Changing a real game's length (look-up and your own) never gives boss HP back, never moves loot already paid, never pays twice.
- [ ] Release the phone app and web version together (the web keeps `length` untouched; an app before B20 refuses a format 9 backup).
- [ ] The owner's IGDB key (if added) stays only in the secrets store: not in backups, online rows, logs or error texts.
- [ ] Look-up services (IGDB, RAWG, AniList, TVmaze, Open Library, Google Books) still answer as on the owner's phone test; a failure only says "No length found".
- [ ] (B20 closeout) **Older phones and the boss-run map.** The hero file gains `stable.bosses` (one run per title: unit, denominator, progress, anchor). Older apps read the hero with unknown keys ignored, so an app before B20 opens it but drops the map on its next save and shows bosses with the old formula (HP can then move with a length or count change again); nothing earned is lost, because loot and kills stay paid once by their claimed ids and XP never used lengths. The phone is the only writer of the hero (rule 6): release the phone app first and don't run an older phone app on the same profile afterwards. A run saved by the first B20 test builds (190–192) has no unit yet and simply starts again from the boss as it is (max HP kept; unit-tested).
- [ ] (B20 closeout) Looked-up counts (aired / planned episodes, chapters, minutes per episode) live only inside `length`; on the isolated copy of the real save, confirm a look-up leaves every title's own counts, XP, tiers and claimed rewards unchanged.
- [ ] (B20 final closeout C01) **Backup seals across B20 builds.** Unset length counts (`episodes`, `planned`, `episodeMinutes`, `chapters`, `found`) are never written, so format 9 backups from **build 192** keep their seal (unit test on a backup sealed by build 192's own code, accepted for development). **The device restore of a backup made on the previous build was NOT RUN** (emulator run 47286633577: the hook on build 192 timed out after its cold start; the rerun with the fix `05d8fbf` was refused by GitHub billing). **Build-194 backups are NOT established as compatible:** build 194 wrote the then-new count fields as explicit nulls (`"episodes": null`), which newer builds no longer spell, so a build-194 backup holding a length may be refused as "damaged". Going back to an earlier B20 test build is not supported (accepted): a backup made now can fail the seal on builds 190–194 when a title holds counts or a remembered look-up, and builds 190–192 can't read the new boss-run shape. No production build ever had B20, and apps before B20 refuse format 9, so production is not affected.
- [x] (B20 carry-forward, Ultimate Bug Check; PASSED in B21 emulator run 47518362659: the format 9 backup made on Hobbies Test 201 restored on build 205, seal matching) **Run the previous-build device backup restore:** on the emulator, make a backup on the previous released/test build with lengths and boss runs, update, restore that file unchanged ("Restored", same length and boss run, file unchanged; `scripts/smoke.sh` B20 step). Also restore a fresh format 9 backup on the release candidate itself.

### B21 — Ongoing titles, replay and personal history (reports/B21.md)
- [ ] An app before B21 refuses a format 10 backup before changing anything; release the phone app first (the phone is the only writer of the hero, which now holds `stable.runs`). An older phone app would drop `runs` on its next save: don't run one on the same profile afterwards.
- [ ] On the isolated copy of the real save: the first reward round adds run-1 records for every finished title once, changes no XP, gold, tiers or claimed ids, and moves no title or pick.
- [ ] Web and Claude recognise Caught up (B21 closeout F04): the web shows it as its own set-aside place ("Caught up", no +1, `web/places.js`) and never promotes it; the Claude connector in the repository treats it as set aside (refuses a session, lists the shelf), but the deployed one does so only after the deployment below. Full web presentation stays B45; history is phone/hero only (Trophy Room B38).
- [ ] Linked apps (Mihon, Listen) during a reread/relisten: a stale report at the old end does not re-finish the title; the first lower report opens it.
- [ ] Replay the same day, double tap and Undo inside a replay on the release candidate: one run, nothing paid twice.
- [ ] (B21 closeout F04) **Deploy the Claude connector with the Caught up guard together with the phone release** (owner approval, rule 8). Until then the deployed connector shows Caught up titles as Paused and would log a session on them. **Owner APPROVED 2026-12-06 (decision card, D85): deploy with the first real release**, in the B04b order. Checked 2026-12-05: the live project still has only the 3 original migrations and the original connector (v3, 2026-11-28), and no title is Caught up online.
- [ ] (B21 final closeout C01) On the release candidate: a linked app (Mihon) syncing right while a reread is started, and after a restart in the middle of it: the old end never jumps the new run ahead; the first lower report counts.
- [ ] (B21 closeout F01) On the release candidate: a replay interrupted before and after its save, then a restart: only the saved one opens a run; an unrelated reopen never does.

### B22 — Tags, mood and adaptive What now? (reports/B22.md)
- [ ] An app before B22 refuses a format 11 backup before changing anything; the phone's database goes 6 → 7 (one empty `tags` column) on the isolated copy of the real save with every title, log and id unchanged.
- [ ] On the release candidate: tags typed on the phone reach the web/Claude rows and come back unchanged after a web or Claude edit of the same title (both keep the field; neither shows it yet, B45).
- [ ] Owner phone check: What now chips, reasons, "Another idea", night window (only Bedtime/Kobo), the car never suggested, "Smart What now?" off = the old behaviour; the Continue bar, Quick Settings tile and Now widget agree.

### B23 — Scroll catcher outcome learning (reports/B23.md)
- [ ] On the real phone with the real catcher: a pop-up over a picked app is remembered (Settings count goes up), a +1 within 15 minutes shows in the Stats SCROLL CATCHER card once its 15 minutes are over; at night the card is unchanged ("Phone down"); while driving nothing is remembered.
- [ ] After the update from the current real app, `files/scroll_catches.json` starts empty and is never in a Hobbies backup, the online profile or Android's system backup.

### B24 — Statistics, recaps and measured wellbeing (reports/B24.md)
- [ ] On the real phone after the update: Stats totals for the week match the owner's own sense of the week (timed vs estimated split shown), no "won back / saved / instead of scrolling" text anywhere, scrolling shown only with usage access ("measured by Android").
- [ ] The Sunday 19:00 recap arrives with best moment and highlights, silently if the phone is in quiet hours or driving; a kept weekly goal stays only on the phone (`files/week_goal.json` never in a Hobbies backup, the online profile or Android's system backup); achievements unlocked before the update stay unlocked.

### B25 — Release tracking and gentle notifications (reports/B25.md)
- [ ] On the real phone after the update: New releases is off until turned on; once on, the first check announces nothing that was already out; a real new episode (e.g. The Boys) arrives in one digest at the chosen time, never in quiet hours or while driving, and only once.
- [ ] `files/releases.json` is never in a Hobbies backup, the online profile or Android's system backup; a Caught up title is never moved, progressed or finished by a check.
- [ ] (B25 closeout F01/F04) On the real phone: the background check (12 h, network + battery not low) runs; a digest held back while driving comes about 30 minutes later (before quiet hours), and the next daily alarm doesn't cancel that retry; the same release never arrives twice, also when the alarm and Check now meet.

### P4-05 — Release tracking reliability (reports/P4-05.md)
- [ ] On the real phone after the update (isolated copy of the real save first): the B25 `releases.json` is read and moved to version 3 (P4-05 closeout; version 2 files too) without any alert; high-water marks come from the last answers and the releases already announced, so nothing already announced arrives again.
- [ ] Still pending from B25 (C09, P7-12): the real background check, the digest notification and the driving retry on the real phone, now also with D119 (a release watched before the digest time is not announced) and D120 (New releases off → on announces nothing from the pause).
- [ ] After restoring a different save on the release candidate (D123): titles from the other save start with a silent baseline; the same save restored keeps its links, snoozes and switches.
- [ ] P4-05 closeout (correction 1): a background check, digest or driving retry that overlaps a real restore on the phone never writes the old save's release state over the restored one (emulator proof: held check during a real restore, B_*_KEPT lines).
- [ ] P4-05 closeout (corrections 3–6): on the real phone, a TVmaze series whose earlier season is revised still announces each new episode once; a game with no date evidence stays silent until a trusted answer; partly announced B25 lines read without a number claim.

### P4-03 — Kobo switch-off and one eligibility rule (reports/P4-03.md)
- [ ] P4-03 closeout (D109): the release candidate writes backup format 12; verify the real app's update path reads the owner's format-2 save and every older format, and that a format-12 backup restores exactly (Kobo on and off).
- [ ] On the isolated copy of the real save: after the update Kobo reading is off, the real Kobo pick and Up next are in Library › Archived with their progress, nothing deleted, XP/gold/claims unchanged; switching Kobo on brings them back exactly.
- [ ] D85 deploy: the web (`places.js`, `app.js`) and the connector (`eligibility.ts`, `index.ts`) refusals go live with the first real release; until then live web/Claude show archived titles as Paused and the phone re-archives anything picked there.

### P4-04 — Metadata, connected apps and honest ranking (reports/P4-04.md)
- [ ] On the real phone with the owner's real keys: Settings › Connected apps shows the right status per service; IGDB "Check key" answers Works; release search and game lengths still find IGDB data (the key now travels only in the POST body).
- [ ] On the isolated copy of the real save: after the update no title's cover, info or length changed by itself (the stricter name rule only affects new look-ups); What now / "Only N left" claims are plausible for real titles.
- [ ] Physical TalkBack: the Connected apps card headers read "button, Open/Folded".
- [ ] P4-04 closeout: on the isolated copy of the real save, "Find cover & info" on a title with your own chapter/episode numbers keeps the title and those numbers (only empty values fill in).

### P4-07 — Auditable reward ledger (reports/P4-07.md)
- [ ] On the isolated copy of the real save: after the update, the first reward round adds only the ledger checkpoint (`why` update) whose balances, claim count + hash and level equal the old hero exactly; nothing is paid or taken back; Settings › Backup says "books balance".
- [ ] The release candidate writes backup format 13 (ledger in the hero); format 1–12 backups, the owner's real ones included, restore exactly and start the ledger with a `restore` checkpoint; older apps refuse format 13.
- [ ] The cloud hero row and its fingerprint never contain the ledger (web and Claude unchanged).
- [ ] Owner note (D142/DEF-19): finishing a title within a minute of adding it gives no recap (the reward is still paid).

### P7-05a3 / P7-05c — web tags, row-number fallback, Claude connector (reports/P7-05a3_report.md, P7-05c_report.md)
- [x] **Before the web and connector changes go live (P7-13 deploy), ChatGPT closeout F06:** the phone decodes a title
  or session stored with `"id": null` by its row key, and sets a session with `"itemId": null` aside (never refuses a
  recovery for it) (D455; A-F2 in DEFERRED "P7-05a3 F06 review leftovers" before the final D44 verification, `reports/P7-05a3_F06_report.md`); `P705a3FixtureTest` passes without its phoneNull exception.
  **Built 2026-12-16 (D455); ChatGPT 9.3 ACCEPT (set-aside accepted); PR #160 integrated 2026-12-16 with green build and targeted emulator run (core + B03a, B03b, B04b): DONE.**

### v1.1 additions (2026-12-07; nothing above removed or weakened)
- [ ] **FQ01:** one final production release only, after P7-12 (isolated real-save rehearsal) and with each live action approved in P7-13.
- [ ] **Production facts to start from (verified read-only in P4-01):** real app = build 1.0.77 from the old private repository, Room schema **v2**, backup format **v2**, old certificate `791948e7…ba1bc3c4`. New production certificate (D71) `44df7f95…18cf8c9f4`; signing evidence only: run 47519762404 (build 206). Not yet verified on the phone.
- [ ] **Legacy recovery, four separate checks (AM-06):** (1) synthetic Room 2 → candidate migration (P4-02: synthetic direct 2 → 7 passed on the emulator and in unit tests, E-P402-06/07; still to repeat on the release candidate); (2) backup v2 → candidate exact restore (P4-02: formats 1–11 exact and newer-format refusal in unit tests, v2/v3 fixtures exact on the emulator, E-P402-05/08); (3) ordinary Hobbies Test update (P4-02: 228 → 230 plus the previous build's own backup restored exactly, E-P402-09); (4) the D71 reinstall: backup → uninstall old-key app → install new-key app → restore, first on an isolated copy of the real save, then on the phone with explicit owner approval.
- [ ] **Financial journal (C02):** F01–F06 executed on the release candidate's journal; no game restore rewinds spending; every paid path goes through the gateway (static + runtime dispatch check); widgets never dispatch.
- [ ] **Privacy (C04/G09/FQ05):** identifiable prayer records stay local/encrypted; aggregate XP sync only after the inference proof and owner approval.
- P4-02 (2026-12-07) added strict synthetic hero read-back coverage over the isolated HTTP path (E-P402-02/03). That is test-path evidence only: the **B04b real-save blocker stays OPEN** until the isolated real-save replace check in the Ultimate Bug Check and the owner's approval.
- [ ] **P4-02 carry-forward:** after a restore, verify on a device at Full motion that the night stash is handed over exactly once (expected state per `P402Expect`; the emulator run only covered the "kept" branch).
- Still open and unchanged: B04b strict hero read-back (UNRESOLVED blocker), B19 phone retests, real Drive folder backup never verified on a phone, physical TalkBack / predictive Back / low-end / background-digest checks, D85 deploy order, full Ultimate Bug Check.

## Phase 4–5 batch checks (pointers added 2026-12-15, P7-11 prep; each report's steps are binding, nothing here replaces them)
The cumulative list above stopped at P4-07. Each line names what the Ultimate Bug Check repeats on the release candidate;
the tap-by-tap steps are in the report section named. Later batches add their own line here when accepted.
- [ ] **P4-08** design system: look matches `UI_UX_SPEC.md` on the candidate (reports/P4-08.md §13).
- [ ] **P4-09b / P4-13a** money: C02 F01–F06 on the candidate journal; mock queue failure, gateway off/back (reports/P4-13.md §7).
- [ ] **P4-10 / P4-10m** lab art and living scene: Cinematic motion calm in car/bedtime (reports/P4-10m.md).
- [ ] **P4-11** picture library: import, offline, "Check all" (reports/P4-11.md §7).
- [ ] **P4-12a** pictures in backups: real Drive folder backup, `hobbies-*-pictures`, simulated new phone, exact restore; renamed-copy case (reports/P4-12.md §7; DEFERRED P4-12a B-L2c, A-F5).
- [ ] **P4-12b / P4-17c** private box: code, wrong code refused, "Restore game only" keeps private records, new code + key age (reports/P4-12b.md §7, P4-17c.md §5).
- [ ] **P4-13b** AI Workshop: planned/cancel/retry, no names or codes shown (reports/P4-13b.md §7).
- [ ] **P4-14b** favourite hobby + Cozy: safety backup before the pick, +20 % only after it; Kobo favourite while off (reports/P4-14b.md §7; DEFERRED P4-14b round 2).
- [ ] **P4-15a / P4-15b** prayer: times vs local timetable, mark/undo once, nothing about missed prayers; reminders discreet on the lock screen, re-arm after reboot (reports/P4-15.md §7, P4-15b.md §6).
- [ ] **P4-16** gym: the deferred at-the-gym check below.
- [ ] **P4-SAFE**: none extra (emulator).
- [ ] **P5-01** story rails (format 16): off by default; backup to the real Drive folder + restore (reports/P5-01.md).
- [ ] **P5-02a/b/c + numbers** (format 17): next-reward line numbers right on real titles; quests after 04:00, Skip/Swap, Busy day; goals; game master switch (reports P5-02a/02b/02b-numbers/02c, owner steps).
- [ ] **P5-03a/b** (formats 18–19): streak tier text, first win, two-hobby combo, waits at night/car; reward vault (reports/P5-03a.md, P5-03b.md).
- [ ] **P5-04a/b** (format 20): hero creator, approved hero look/sheet, pack import refuses non-cut-out figures (D318) (reports/P5-04a.md, P5-04b.md).
- [ ] **P5-05a** (format 21): wardrobe older home at current sky, buy + Undo within 2 minutes (reports/P5-05a.md).
- [ ] **P5-06a/b** (format 22): fights won on catch-up pay once, restore keeps them (reports/P5-06a.md, P5-06b.md).
- [ ] **P5-07a**: boss on Home, overview, stage gallery; spoiler-locked stages (reports/P5-07a.md).
- [ ] **P5-08p / P5-08a** (format 23): companions, forms, scene; calm motion (reports/P5-08a.md).
- [ ] **P5-PICa**: in-app picture route stays mock/off until P5-PICb; no paid dispatch (reports/P5-PICa.md).
- [ ] Each newer backup format (14 … 28, and later) restores exactly on the candidate; the previous app refuses it.
Lines added 2026-12-17 (D621, P7-11 refresh after the Phase 5 sign-off); same rule: each report's steps are binding.
- [ ] **P5-09+10** (format 23 kept): companion lifecycle, memorial, expeditions; gifts paid once (reports/P5-09-10.md, owner steps).
- [ ] **P5-11 + D338** (format 24): card migration from stickers, milestone cards on; old history pays nothing again (reports/P5-11.md).
- [ ] **P5-12+13**: card book, gold frames, cabinet, spoiler covers, card history (reports/P5-12-13.md).
- [ ] **P5-14**: crafting and duplicate protection pay once per ref; restore keeps them (reports/P5-14.md).
- [ ] **P5-14b** (format 26): card pack file import refuses bad packs (G20 rules), own sets show (reports/P5-14b.md).
- [ ] **Paid picture import** (format 25) **+ sticker card pictures** (D565–D569): packs import, cut-outs only (D318), cards show in the book (reports/P5-PAID_import.md, CARDART.md).
- [ ] **P5-PICb1**: in-app picture buying stays switched off on the candidate unless the owner switched it on (D528); no paid dispatch otherwise (reports/P5-PICb1.md).
- [ ] **P5-PICb2**: paid AI text stays switched off on the candidate (text routes unapproved, no text queue in the real app) unless the owner approved and switched it on with its own cards (D667); no paid dispatch otherwise (reports/P5-PICb2.md).
- [ ] **Season-0 fix** (D520–D522): a title with season 0 no longer stops every reward round; the connector refuses seasons < 1 or > 1000 (reports/SEASON0_fix.md).
- [ ] **P5-15**: start-up without crash after an update (QuietHours, D438); the same check for `RitualEngine`/`Discover` once fixed (DEFERRED "P5-15").
- [ ] **P6-01a turn 1 + 2** (format 27): story engine stays off in the real app until its switch-on; story save restores exactly (reports/P6-01a.md, P6-01a_turn2.md).
- [ ] **P6-02b + P6-03**: story readers and the celebration reveal; calm in car and at bedtime (reports/P6-02b.md, P6-03.md).
- [ ] **P6-04a talk + memories** (format 28): Hobbies Test only until G21; the real app shows none of it (reports/P6-04a_talk.md, P6-04a_memories.md).
- [ ] **P6-05** (no format change): the village (Hero › Visit your village) shows the real home, companions and only earned places; locked places nameless; the Home preview off by default; the real app shows it only after the owner's G06/G22 approval switched `WorldLive.live` on (reports/P6-05.md).
- [ ] **P6-08 save-free museum**: behind its switch; nothing pays out (reports/P6-08.md).
- [ ] **P6-10**: Year in review, yearly goals, share card, Welcome back (reports/P6-10.md).
- [ ] **P6-11a**: ranks display stays off until P6-11b (reports/P6-11a_report.md).
- [ ] **P7-01 + P7-02**: Discover and rituals; the physical window below (reports/P7-01.md, P7-02.md).
- [ ] **P7-03**: Open in Mihon with the real Mihon app (reports/P7-03.md owner step).
- [ ] **P7-04a**: hero sync contract, format gate, WIRE 2: a phone never replaces, claims or uploads over a newer cloud hero format; `hero_view` has no reader until G09 (reports/P7-04a.md).
- [ ] **P7-05 Waves A + B**: web and Claude connector parity on the candidate server (reports/P7-05a1/a2/a3/c, P7-05a3_F06, P7-05b).
- [ ] **P7-07**: widget looks per widget, hero scene widget; real launcher checks (reports/P7-07.md; DEFERRED "P7-07").
- [x] **P7-08p**: import preview and export files stay Hobbies Test only until the P7-08 save-chain build (reports/P7-08p.md). Done by P7-08 (page in both apps).
- [ ] **P7-08**: owner phone check of a real own Goodreads/MyAnimeList import on Hobbies Test (hero unchanged, Undo works); Ultimate Bug Check upgrade from the real save verifies the Room 7→8 pre-migration copy (reports/P7-08.md).
- [ ] **P7-09a–d**: battery, privacy (no screenshots of private Habits screens, no keys in sync/crash texts), a11y and speed fixes (reports/P7-09a.md … P7-09d.md).
- [ ] **Bug Check dry run** (D380–D382): the fixes from #132/#133 hold on the candidate (reports/BUGCHECK_dryrun_2026-12-16.md).
Lines added 2026-12-18 (D751, P7-11 prep refresh); same rule: each report's steps are binding.
- [ ] **D580** start-up crash class: `RitualEngine`, `Discover` and `ReaderMarks` start without a crash after an update and a cold start (reports/D580_startup_crash_class.md); this ticks the P5-15 line's "once fixed" part.
- [ ] **P6-08+09 save part** (format 29): collection rewards and marks pay once per set; opt-out keeps history; restore exact (reports/P6-09.md).
- [ ] **Media cards A, B, C1, C2, C3a, C3b-1, C3b-5** (formats 30–31): stay switched off in the real app (`MediaCards.APPROVED = false`, paid lists closed) unless the owner's D653/D654 cards switched them on; older backups restore without media cards (fix #251) (reports/MEDIA_CARDS_*.md).
- [ ] **P6-05 / P6-06+07 / world switch-on prep**: village, regions and sanctuary stay Hobbies Test only until the owner's G06/G22 approval switches `WorldLive.live` on; they read the save and pay nothing (reports/P6-05.md, P6-06-07.md, P6-06-07_switch-on-prep.md).
- [ ] **P6-11b** (format 32, HERO_FORMAT 5): ascension marks are opt-in, change no level/XP/gold/gear/card, Undo within 10 minutes (reports/P6-11b_report.md).
- [ ] **P6-01b + pilot + D704**: the paid story writer stays off in the real app; the story route is approved for the lab pilot only; story prompt length tightened before any switch-on (reports/P6-01b.md, P6-01b_pilot_ready.md, P6-01b_pilot_results.md).
- [ ] **P6-02a reader prototype**: same-scene reader stays Hobbies Test only (reports/P6-02a_reader.md).
- [ ] **P6-12a / P6-12b**: living scenes and year lanterns slow down with Android battery saver; Continue bar in the village views (reports/P6-12a.md, P6-12b.md).
- [ ] **P7-04b drafts / P7-04c**: hero guards and wire 2 deployed only in the P7-13 order (L2, L4b) after the staging checks; the phone half's bound claim and refusals on the candidate (reports/P7-04b_server_drafts.md, P7-04c.md). P7-06 C1 (D763) changed the same draft: `hero_today` binding and `hobbies_hero_read` v2 + today (reports/P7-06_C1.md).
- [ ] **P7-06 C2**: after the web deploy, the Hero tab shows the phone's display rows (fresh, "as of the last hero save", another day, updating) and writes nothing; one short owner look in the phone's browser (reports/P7-06_C2.md AC 16). **Deploy order:** the phone build with C1 (view v2 + today rows) goes out before or together with this web, else the web shows "From an older Hobbies app".
- [ ] **P7-06 C4**: after the connector deploy (P7-13 order), `get_hero` / `get_quests` / `get_collection` / `get_title_history` read the display rows and write nothing; no look id, time zone, custom goal name or event line reaches Claude (reports/P7-06_C4.md; `scripts/hero-tools-check.mjs`, `supabase/tests/p706c4-db.test.mjs`). **Order:** the phone build with C1 (it writes the display rows) goes out before or together with this connector; deployed earlier, every call shows only the summary ("olderApp").
- [ ] **P7-05d**: web achievements and Hall of fame match the phone; Claude `what_now` and `get_stats` answer after the connector deploy (reports/P7-05d_report.md).
- [ ] **P7-05e**: after the connector deploy, Claude `undo_progress` takes back its own +1 within 5 minutes, `update_item` progress = a correction and `ownLength` sets/clears your own length; web "Log time" logs one session with the typed time (reports/P7-05e_report.md).
- [ ] **P7-09e / P7-09f**: a11y and speed items; web sign-in link only when this browser asked; no CSP errors on the live web; notifications and the tile follow the phone's lock-screen setting (D717); a real "One moment" widget set-up opens (reports/P7-09e.md, P7-09f.md).
- [ ] Backup formats now run to **33** (P7-08): each restores exactly on the candidate; the previous app refuses it.

## P4-16 owner check deferred to release (owner 2026-12-13 23:14 UTC)
- At the gym, on the release-candidate test build: Settings › Habits › Fitness › Save this spot (I'm at the gym now); Automatic check on, location "Allow all the time"; train 30+ minutes without opening the app; the Gym card shows "Visit counted automatically" and the Hero XP bar rose by the visit XP (gold and gear unchanged). Remind the owner at release.


## D340 sign-in link check (2026-12-15): real-app check at release
Hobbies Test has no online profile, so the real sign-in can only be checked on the release candidate (real app, owner's phone):
- Settings › Online profile: sign out (if signed in), type your email, Send link; open the email on the phone and tap the link: "Signed in to your online profile ✓" and sync works.
- Tap the same email link a second time: the app says you're already signed in and nothing changes.
- The 6-digit code path still signs in (sign out, Send link, type the code from the email).
Wait at least 60 seconds between two emails to the same address (the server refuses faster re-sends, and "Send again" has no error catch yet, DEFERRED). These checks send about 8 emails; mind the project's email limit.
- Wrong account (closeout F01-F05): sign out; Send link to a second address B you own; tap "Use another email"; Send link to your address A. Tap B's email link: the app says the link is for another email address and stays signed out. Tap A's link: signed in as A.
- Cancelled request: sign out, Send link, then "Use another email" (cancel) before tapping the link; tap the link: the app says it wasn't asked for on this phone and nothing changes. Send link again and use the newest email's link: signed in.
- Send again: Send link, wait 60 seconds, Send again; tapping the link from the newest email signs in.

## P7-01 / P7-02 background check (G23, C09; 2026-12-16)
Before the real app relies on them: one physical test window on the owner's phone (real app, not Hobbies Test) for the
daily Discover refresh and the ritual alarms: reboot re-arms, Doze delays but never doubles, a duplicate alarm/job the
same day does nothing, revoking notification permission turns a nudge into an in-app card only, removing every ritual
clears its alarm, and no production notification appears outside a ritual the owner made (D274 A).

## P7-13 launch prep (2026-12-16, D490–D494; paper only)
- The launch-day runbook (go/no-go G1–G8, steps L0–L7) and the per-step rollback table are in
  `reports/P7-13_launch_prep.md`; the owner's real-app settings checklist (D288 hook, part A before launch day, part B
  after the restore) is `reports/P7-13_owner_settings_checklist.md`. Nothing above is replaced; P7-11 re-checks both
  against the release candidate.

## Phase 7 audit (2026-12-19, D784): Ultimate Bug Check additions
- A backup whose `operations` or `privateBox` section is malformed (wrong type, missing or extra keys, oversize) is refused whole and the save stays untouched (`BackupFormat.kt:298–299, 402–403`).
- Extreme ID floors (near Long max, negative, mixed old/new kinds) survive restore and sync without lowering a floor or colliding.
- Web and Claude parity on a copy of the real save: finishes, ratings and Stats finishes match the phone (R8, D782).

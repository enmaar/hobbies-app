# P8 launch: how the new looks reach the real app (design, D895–D899)

*Design only, 2026-12-23. No code, no spending, nothing released. **Parked (owner 2026-12-23 20:32 UTC: launch "After Blender").** Nothing is built from it now; the owner picks the privacy option on a card when launch comes closer. Re-check the pack limits after the Blender wave (the pack will grow).*

## Why this is needed
- The real app is locked to the old look: `Skins.canSwitch` = `BuildConfig.IS_TEST` (`ui/theme/Skins.kt`). Other look
  switches check `IS_TEST` too (the Motion VI.2 picture check in `Vi2Home.kt`, the Hobbies Test card preview).
- The owner's private pictures (the Mythic and Motion VI.2 title scenes, the red-scarf hero media cards, the title bosses;
  about 13 MB) only reach local Hobbies Test builds through `-Phobbies.privateArt` (debug assets only). The real app is
  built by CI from this **public** repository, so those pictures can never be inside it. Without them the screens fall back
  to the bundled generic art (the art-pilot plates and the generic fallbacks built in P1).

## D895 — the looks are switched on in the real app
- `Skins.canSwitch` becomes true in both builds. Settings › Appearance › Look shows Arena, Archipelago, Orbit and
  "Classic" (today's look, kept as the safe way back for the first weeks after launch).
- On the first start after the update the real app shows **Arena** (owner's default, 2026-12-21). A phone that already
  stored a choice keeps it.
- The choice stays phone-only exactly as D812 says: its own `skin_local` file, not in UiPrefs, sync, Hobbies backups,
  save formats or Android backup (the existing unit test keeps checking it).
- The other `IS_TEST` look gates (Motion VI.2 scenes, character media cards on Home) turn on in the real app **when their
  pictures exist** (bundled or from the look pack). Test hooks, test cards with made-up data and lab screens stay
  Hobbies Test only.
- Without a look pack nothing breaks: every spot shows the bundled generic art or its drawn stand-in.

## D896 — private look pack, imported once (recommended option A)
- **Made privately.** A new script `scripts/look-pack.py` (public code, no pictures) builds `Hobbies_look_<date>.zip` on a
  private machine from the private art folders. Its `manifest.json` lists each picture's name, SHA-256 and size,
  plus `kind = "hobbies-look-pack"`, `format = 1` and a created date. No titles or personal data in the manifest beyond
  the picture file names the screens already use.
- **Delivered privately.** Same route as the private test APKs: a file on a branch of the private `Hobby-Tracker`
  repository (owner signed in on the phone browser), or the owner's own Drive. Never the public repo, CI, releases or
  the Supabase project.
- **Imported once.** Settings › Appearance › "Import look pack" opens Android's file picker. The app checks everything
  before keeping anything:
  - zip opened with random access; `kind`/`format` known; at most 400 files, 4 MB a picture, 40 MB in all;
  - names only `[a-z0-9_]{1,80}.webp` in the known picture families (`my_`, `vi2_`, `media_`, `titleboss_`, skin plates),
    no folders, no `..`, no duplicates; every file listed in the manifest and nothing else;
  - every hash matches and every picture decodes (bounds only, no full decode in memory);
  - all-or-nothing: unpacked into a temporary folder, then swapped in with one rename; a failed or cancelled import leaves
    the old pack (or none) untouched and shows a clear message.
- **Where it lives.** App-private `files/look-pack/` (only the app can read it). `SkinArt` reads that folder first, then
  the bundled `assets/skins/`; the cache stays as it is. "Remove look pack" deletes the folder and the screens fall back.
- **Outside every save.** Not in `rpg_state.json`, Room, Hobbies backups, the private box, sync or Android backup
  (`backup_rules.xml` lists only `database`, `datastore/`, `rpg_state.json`, `backups/`; a unit test will check that
  `look-pack/` is never included). A new phone or a reinstall imports the pack again; keep the file somewhere safe.
- **Later art** (Blender wave, more titles): a newer pack replaces the old one whole. Same names need no app update;
  new picture spots arrive with the app update that uses them.
- **No pinned hash in the app** (unlike the paid packs): a pack can only change pictures, never data, money, rewards or
  IDs, and pinning would need a public code change for every art round. The checks above stop broken or oversized files.
- **Risk: LOW-RISK.** No backup format, save format, migration, sync, IDs or signing change. Hobbies Test uses the same
  importer; the local `-Phobbies.privateArt` route may stay for picture runs.

## D897 — the options the owner chooses between (privacy card)
| Option | What it means | Risk |
|---|---|---|
| **A. Look pack, imported once (recommended)** | as D896; pictures never public; one extra import after launch and after a reinstall | LOW-RISK |
| B. Look pack + kept inside Hobbies backups | a restore brings the pictures back by itself | **changes the backup format: RISKY**, ChatGPT review, migration of older backups, bigger backups |
| C. Pictures inside the public real app | nothing to import | the APK is public: anyone could unzip your title pictures; breaks rule 16 |
| D. Launch with generic art only | no new code for pictures now | title scenes and media cards look generic until a later update |

## D898 — order of the work
1. The 5 screen fixes (own thread) and this switch-on + importer are separate builds; this one is about one small
   LOW-RISK build, started only after the Blender wave (launch "After Blender"), (Skins gate, `SkinArt` second root, importer + checks + Settings rows, `look-pack.py`, unit tests, one
   targeted smoke section with a synthetic pack made by the script's `--fixture` mode). It waits until PRs 286 → 288 → 294
   are merged, because it edits the same files.
2. The owner imports the real pack once on Hobbies Test to try it (private link), then the full check runs on the final look.

## D899 — what still stands between now and launch (who does it)
| # | Item | Who |
|---|---|---|
| 0 | Blender wave (Wave 2) finished and approved (owner order 2026-12-23 20:32 UTC: launch after Blender) | Owner + ChatGPT + Claude |
| 1 | 5 screen fixes (thread "Build the 5 screen fixes before launch") | Claude |
| 2 | Merge the Phase 8 stack PR 286 → 288 → 294 (they touch `.github` / `app/build.gradle.kts`) | Owner taps |
| 3 | D895/D896 build (after the card) + owner imports the pack on Hobbies Test once | Claude, then owner |
| 4 | Phase 8 full emulator run on the final look (D790) + Phase 8 ChatGPT phase-end audit + owner sign-off | Claude; owner pastes the audit and signs off |
| 5 | P7-11 refresh on the final look: traceability, release notes, owner settings checklist (new Appearance rows, look pack) | Claude |
| 6 | Web hardening before the website goes live (G10): pinned Supabase library vendored into `web/`, `connect-src` narrowed (still `https: wss:` today), private connector items | Claude builds; owner merges |
| 7 | Signing proof: a `[signing-check]` run shows the real app signed with the pinned new certificate | Claude starts; owner glance |
| 8 | P7-12 Ultimate Bug Check on one candidate commit: unit tests, full seven-shard run, every phone checklist, isolated real-save rehearsal (incl. the D71 key-move path), C02 F01–F06, owner final phone test | Owner authorizes; Claude runs; owner supplies the save copy and does the phone test |
| 9 | **B04b hero read-back** (release blocker): owner decides at the Bug Check whether the throwaway-stack rehearsal (PR #175, 8/8) is enough or the isolated real-save copy is used, then approves | Owner |
| 10 | Launch day P7-13: live deploy in D85 order (B04b migration → IDs wire → hero guards → connector + website → phone → wire 2 → strict step), each live step its own owner OK; first `latest` release exists only after the owner's "merge" into `main` | Owner approves each step; Claude runs them |
| 11 | Phone move (new signing key, D71): fresh backup to Drive, uninstall the old app, install, restore, sign in; then settings checklist parts A/B and the look pack import | Owner |
| 12 | Money switches stay OFF at launch (D493); each one later with its own card | Owner, later |
| 13 | Parked: the at-the-gym automatic visit test (P4-16) when the app is finished | Owner, after launch |

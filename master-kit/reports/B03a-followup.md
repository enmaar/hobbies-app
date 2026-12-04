# B03a follow-up — correction round after the independent review (9.0/10)

**Status: READY FOR FINAL INDEPENDENT REVIEW AND OWNER TESTING.** Risk class **RISKY** (D32). Not accepted, not merged, no
production release, no production data or Supabase touched, the owner's real save untouched, B03b not started.
Review text: `prompts/B03a-corrections-owner-relayed-2026-11-30.md`. Original report: `reports/B03a.md` (its wrong
statements are marked "[Corrected in the follow-up]").

Owner phone test of the first round: **Hobbies Test build 107, 9 of 9 manual checks PASSED** (2026-11-30), real app and
save unchanged.

## 1. Assessment of the findings
I agree with every finding; no disagreements. Two were real defects in my first round:
- **Undo/redo reroll** (finding 2): confirmed by reading the code. Undo took the surprise back, and the new +1 was a new log
  id, so it got a fresh roll. Worse than the review said: each undo/redo also moved the pity counter, so about 12 cycles
  would force a guaranteed chest. Both are fixed (§3).
- **"Downgrading loses nothing"** (finding 3): wrong. An app from before B03a reads a hero without `stable` and could later
  save or export it without these records. Fixed with backup format v4 (§4).
And one report error: the production-signed real APK is **not** a CI artifact on development branches (§8).

## 2. D29 and D30 (owner-approved)
**D29 — freeze compensation, option B.** After the migration, the freezes the old rules spent on past missed days
(`MigrationNote.freezesSpentOnPastDays`) are given back **once** as a reward event `comp:freeze:b03a`
(`RpgEngine.kt`, `events()`): no gold, new tokens dated at the payout (forward-only, like a bought freeze), the old days stay
protected (the old walk is kept as it was). The owner sees one celebration: "2 streak freezes given back ❄️ — A fix in the
app: freezes that an old bug spent on days before you bought them are yours again" (`RpgStore.process`).
- Never twice: the claim id lives in the hero, so restarts, repeated rounds, a remote hero (claims are united) and
  restoring a save that already has it pay nothing (test `c04_…`, `t04_…`).
- Restoring an **older** save (from before the update) is a different save history: the restore replaces the hero, that
  save is migrated and compensated once there, exactly like the first time; it is not a second payout on top
  (test `c04_…`: compensation tokens stay at 2 through every step).
- Honest limitation: purchase dates were never recorded, so some of the returned freezes may originally have been spent
  correctly (on a day after their purchase). The owner accepted this.
- Example: the test hero "veteran-monk" gets 2 back; on the emulator, the legacy-hero test save gets 2 back (smoke check).

**D30 — level floor.** Unchanged behaviour (it was already implemented), now explained on the Hero screen: when a
correction puts the fair XP below the start of the highest level reached, the level stays, XP rests at the level start,
and a small line says "XP paused after a correction: your level stays. The next N XP make up the difference first."
(`Hero.xpGap`, `Hero.kt`). New activity first closes the gap, then the bar moves. Missed-day penalties (which never cost a
level, existing rule) and the 3-day comeback still work on top (test `c07_levelFloorWithMissedDaysAndRecovery`). Gear,
houses, stickers and claimed rewards are never touched by a correction.

## 3. Undo/redo surprise stability
Fix (`StableRewards.kt`: `SurpriseDay.items`, `.replays`, `replayOf`, `liveRollIds`):
- Each rolled log now remembers its title. When a new log of the same title arrives on the same game day as an undone,
  rolled log, it **reuses that roll**: the dice are seeded by the log id, so it rolls with the undone log's id and gets the
  same result and the same surprise ids. A chain of undos always points back to the first roll.
- The pity counter doesn't move again for a replay, and a replay can't reach the guarantee early.
- Undo still works as before: within 10 minutes the surprise's gold, gear, sticker and chest freeze are taken back and the
  day's slot freed; an undone guaranteed chest is owed again. The redo pays the same chest again from the owed guarantee,
  so it is neither lost nor doubled.
- A genuinely new +1 beyond the undone ones gets its own roll. Limits: matching is per title and game day (an undo before
  04:00 and a redo after it gets a new roll once; negligible). Rolls made by build 102–107 have no title stored, so their
  undos are not matched (only on Hobbies Test).
- Tests: `c02_undoAndAddAgainNeverRollsAgain` (40 +1s, each undone and redone 5 times: same surprises, same gold, stickers,
  gear, freezes, pity counter, owed pity and day count as after the first +1; a new +1 still rolls) and
  `c02_undoAndAddAgainKeepsAGuaranteedChestExactlyOnce` (4 undo/redo cycles of a pity chest: owed 1 ↔ 0, paid once each
  time with the same gold; undo without redo keeps the guarantee for the next title's log).
- `levelThresholdsAndLongTermProgression` now allows the same surprise id to appear twice in the payout history only when
  Undo took it back in between (it checks that every id that appears twice is a surprise); before the fix a redo created a
  new id instead.

## 4. Backup format and downgrade policy
- **Backups are now format v4** (`BackupFormat.CURRENT = 4`, `BackupData.VERSION = 4`). Same layout as v3; the version marks
  that the hero carries `rpg.stable`. v1, v2, v3 still restore (v3 files from builds 102–107 that already hold `stable`
  restore exactly, test `c09_aV3FileFromTheB03aTestBuilds…`). Seal, environment label, recovery, safety copy and the
  post-restore sync hold are unchanged (B02b code untouched apart from the constant and the doc comment).
- **Checked with the real pre-B03a reader**: `test/.../backup/build101/Build101BackupReader.kt` is a verbatim copy of the
  build-101 reader (git `861a9c2`; only the package line changed). It refuses the v4 file with "This backup was made by a
  newer version of Hobbies. Update the app first." In that app a restore only starts after this check says Ok, so nothing
  changes. The same old reader still accepts the v2/v3 fixtures (test `c09_aV4BackupIsRefusedByTheBuild101Reader…`).
- **Downgrade policy (both kinds):**
  - Backup files: a v4 file can't be restored by an app before B03a (refused safely). To go back to an older app, restore a
    backup that older app made (v3 or older); it is migrated again when the B03a app returns.
  - Local hero state (`rpg_state.json`): Android refuses to install a lower build number over a higher one
    (`INSTALL_FAILED_VERSION_DOWNGRADE`), and uninstalling deletes the data, so an older app can't open the newer hero on
    a phone in normal use. If it ever happened (developer tools), the old app would ignore `stable` and drop it on its next
    save: the hero itself (gold, gear, stickers, claims) stays, the stable records are lost and rebuilt by a fresh
    migration later. This is **not lossless** and is not supported. Never downgrade the real app.
  - The online profile: the phone is the only writer; an older device's hero can't replace the stable records (§7).

## 5. Migration and pending rewards
A save can be taken between a +1 and its reward round. The migration now keeps **today and yesterday** open
(`Stable.PENDING_DAYS`), because a reward round runs on every app start and after every +1, so older days were processed:
- Boss loot: always derived from progress, so owed drops and kills are paid (unchanged).
- Quests of yesterday and today: fixed as the old rules chose them and paid if done. Older days stay closed.
- Surprises of logs from yesterday and today are rolled: the same log always rolls the same, and what was already given
  is in `claimed` and isn't paid again (it doesn't count towards the day's cap twice either). Older logs stay closed.
- Nothing claimed is paid again; restoring and migrating the same legacy save twice gives the same events.
- Limitation (documented, not invented): a log from yesterday that the old app rolled without result may, under the new
  cap/pity bookkeeping, now land differently in rare cases (same dice, but the counter is reconstructed from claims).
Test: `c05_aLegacySaveTakenBeforeItsRewardRoundGetsWhatIsOwedAndNothingMore`. The four legacy heroes still keep every value
(`t05_t21_…`); their only new payout is the D29 compensation.

## 6. Additional tests (quests, golden days, XP, late logs, cloud)
| Test | What it shows |
|---|---|
| `c06_comingBackAfterDaysAwayPaysNoOldQuestsAndClosedDaysStayClosed` | 6 days away pay nothing; those days get fixed quests; a late log for a closed day pays nothing, also after a restart; after 40 days, days outside the 35-day window are dropped and a log 38 days back pays no quest |
| `c06_expiredGoldenDaysCantChangeRolledSurprises` | 10 weeks later golden days older than 8 weeks are pruned; every surprise stays claimed and nothing pays again; a log older than 7 days earns XP but is never rolled |
| `c07_correctionThenNewActivityAndAClassChangeInBetween` | old minutes keep their rate across a class change; new minutes earn at the new class's rate |
| `c07_movingATitleOrEditingEstimatesDoesntRewriteXp` | moving a game to the Knight's bonus moment keeps old XP, new play gets the bonus; changing a manga's chapter count keeps XP |
| `c07_levelFloorWithMissedDaysAndRecovery` | deleting the title keeps the level and shows the gap; missed days on top; coming back closes the gap, then XP moves |
| `c07_lateAndBackdatedLogsEarnAtTheRateWhenTheyArriveAndDeletionThenReplay` | a log synced 3 days late earns at the rate when it arrives; deletion then a new copy earns through new logs |
| `c08_aRemoteHeroCantReplaceOrDropTheStableRecords` | `RewardRound.mergeRemote` (now pure, used by `RpgStore.applyRemote`) keeps the phone's stable records and unites claims |
| `c04_theFreezeCompensationIsPaidOncePerSaveHistoryAcrossRestores` | D29 across rounds, remote merge, newer and older backups |

**Late activity rate (finding 6):** a late or imported log earns at the class/perk/streak rate **when it is first
processed**, because the rates of the moment it happened were never recorded; we don't guess them.
**Seven-day surprise window:** logs that arrive up to 7 days late (web, Claude, linked-app syncs) are still rolled; older
ones earn XP and boss loot but no surprise. Linked-app syncs (`kind` SYNC) are not eligible for surprises at all (unchanged
rule). This is safe and kept: it stops old imports from paying out in bulk, and a normal phone sync arrives within days.

## 7. Cloud and B04b
`RpgStore.applyRemote` now calls the pure `RewardRound.mergeRemote`: a remote hero never replaces or drops a migrated
phone's `stable` records, and claims are united, so the compensation can't repeat. Sync itself is unchanged. Added to
ROADMAP B04b: StableRewards sync and restore, conflicts between older and newer hero states, claimed IDs / compensation /
stable outcomes, restoring a hero on a new device, web RPG compatibility. The post-restore hold stays. This branch is not
published to the production app before B04b is verified.

## 8. Other notes
- Production APK: the report said the real `Hobbies.apk` of the branch is "only a CI artifact". Wrong: `build.yml` uploads it
  only on `main` (B02a rule kept). Corrected in `reports/B03a.md`.
- Continue bar overlapping Hero content: tracked in ROADMAP (UI/UX, Phase 2), not changed in B03a.
- The emulator's "Monk" class tap fails on the small emulator screen (it prints "Could not find: Monk"; the next screens
  still open without crashes). Tracked in TESTING.md as a testing improvement; no check was weakened or removed.

## 9. Changed files (this round)
| File | Change |
|---|---|
| `rpg/StableRewards.kt` | `SurpriseDay.items/replays`, `replayOf`, `liveRollIds`, replay-aware `rollSurprises` (counter not moved, claimed not counted twice), migration keeps today+yesterday open, golden days pruned on every round, `COMP_FREEZE_ID`, `PENDING_DAYS` |
| `rpg/RpgEngine.kt` | `Hero.xpGap`; compensation event; live ids passed to the roll; `dayStart` public |
| `rpg/RewardRound.kt` | undo uses live roll ids; `mergeRemote` (pure) |
| `rpg/RpgStore.kt` | `applyRemote` uses `mergeRemote`; celebration for the compensation |
| `ui/screens/Hero.kt` | the D30 line under the XP bar (only when there is a gap) |
| `backup/BackupFormat.kt`, `data/Repository.kt` | format v4 |
| Tests | 10 new in `StableRewardsTest` (c02–c08), 3 new in `StableRewardsBackupTest` (c04, c09 ×2), `build101/Build101BackupReader.kt`; 4 tests updated for the approved behaviour changes (`t04`: D29 gives 2 back; `t05_t21`: the only new payout is D29; `migrationClosesOldQuestDays`: yesterday open; `levelThresholds…`: replayed surprise ids) |
| `scripts/smoke.sh` | device check: the legacy-hero save gets exactly 2 freezes back |

## 10. Test results (actual)
- Unit tests in the repo: **136** (123 before this round, 13 new: 10 in `StableRewardsTest`, 3 in `StableRewardsBackupTest`;
  4 existing tests updated only for the approved D29/pending-window/replay changes, none removed, skipped or weakened).
- Locally (JVM harness, reward and backup tests): 61 run, 0 failures.
- CI, commit `c3a7217` (all code of this round): [Build APK run 46535798728](https://github.com/enmaar/Hobby-Tracker/actions/runs/46535798728),
  `./gradlew testDebugUnitTest`: **PASS** (all 136, including `BackupRestoreTest` and `FixtureSaveTest`, which only run in CI).
- CI, final commit `4ee5cd6` (same code + registers): [Build APK run 46536271513](https://github.com/enmaar/Hobby-Tracker/actions/runs/46536271513)
  unit tests **PASS**, package/signing and manifest checks PASS.
- **Full emulator smoke check on the final code (RISKY, D32):** [smoke run 46536271239](https://github.com/enmaar/Hobby-Tracker/actions/runs/46536271239)
  on `4ee5cd6`: **PASS, 0 failures**, 33 OK lines, including: update over the previous test build, v2/v3 fixture restore,
  device backup round trip (same fingerprint, now a v4 file), back to the v3 save, interrupted-restore recovery, online-profile
  hold after restart, test hook refuses paths, legacy-hero restore and migration (stable version 1, XP 12721 and level 16 kept,
  gold 1840 kept), **D29: the 2 freezes spent on old days given back once**, second start: same freezes and same migration
  record, a bought freeze recorded with its time, 250 gold paid once.
- Not counted (same as the accepted first-round run 46528630491, see TESTING.md): the first-adventure tap chain prints
  "Could not find: Monk / Begin the adventure / Stickers" on the small emulator screen; the screens after it open without
  crashes. No check was weakened or removed.
- No new screenshots: the only UI change is one line under the XP bar that shows only after a correction (no fixture has one)
  and the one-time compensation celebration.

## 11. Hobbies Test APK
- **Hobbies Test build 109**, version `1.0.109-test`, package `com.hobbies.tracker.test`, from commit `4ee5cd6`
  (code `c3a7217`).
- Download: [pre-release hobbies-test-109](https://github.com/enmaar/Hobby-Tracker/releases/tag/hobbies-test-109) → `Hobbies-Test.apk`
- APK SHA-256: `c7f3095fb75f163bd36e438ab2012c2b09032993310fe6f5a0c9184fc8ae9cb0`
- Signing certificate (test key only, SHA-256): `6abcf06883f9f6433393e785afb1665b7fe55a89888d6cbfb18cff44bd0e9e7c`
- Test save on the same page: `synthetic-save-b03a-legacy-hero.json` (SHA-256 `d0e1cc3c…b233`).
- It updates build 107 in place; the real app (`com.hobbies.tracker`) is not touched. Nothing published to `latest`.

## 12. Owner phone steps (Hobbies Test only)
1. Install the new Hobbies Test build (link above). It updates build 107; the real app is not touched.
2. Your test hero: a message "N streak freezes given back ❄️" may appear once (only if the old bug spent freezes there).
   Close and reopen twice: it never comes again, and the number of ready freezes stays the same.
3. Restore `synthetic-save-b03a-legacy-hero.json` (release page) in Settings › Backup & recovery › Restore from a file.
   Test Monk, level 16, 1840 gold. After it opens: "2 streak freezes given back"; the Hero card shows 4 freezes ready.
4. Undo/redo: tap +1 on a title, then Undo, then +1 again, a few times. Gold and stickers end the same as after the first
   +1, and no new surprise pops up on the repeats (the same one can come back).
5. Create backup now, then Restore that backup: everything stays the same (it is now a format 4 backup).
6. Open the real app once to check it still works.

## 13. Remaining limitations and deferred work
- Calendar day vs game day for the visible streak (B03b).
- Estimate edits on books/series can still change the progress-based part of XP and tiers (honour system, R3).
- Logs more than 7 days late get no surprise; quest days older than 35 days are closed (documented policy).
- Compensated freezes may include some that were spent correctly (no purchase dates exist).
- Undo/redo matching is per title and game day; rolls from builds 102–107 are not matched.
- Downgrading an installed app is unsupported and not lossless (§4).
- Sync of the stable records between devices, conflicts and new-device restore: B04b.

## 14. Recommendation
Ready for final independent review and owner testing. Accept B03a if the reviewer agrees and the owner's phone checks pass.
Next batch after acceptance only: B03b.

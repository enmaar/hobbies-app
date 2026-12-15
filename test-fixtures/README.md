# Test fixtures

Synthetic data only: made-up titles, no real library, history, accounts or keys.

- `synthetic-save-v2.json`: a backup file in the old format 2 (as written by build 86 and earlier) with 10 titles across
  all six moments and a week of logs. It has no hero and no settings, so restoring it keeps your current hero and settings.
- `synthetic-save-v3.json` (B02b): the same library in the current format 3, with a Monk hero (345 gold, duplicate
  stickers, claimed rewards, a 64-bit seed), portable settings and achievements, the label `"environment": "test"` and
  a SHA-256 seal. The real Hobbies app refuses it on purpose (it comes from "Hobbies Test").

Use them only in **Hobbies Test**: Settings › Backup & recovery › "Restore from a file…" (download the file to the phone
first). Restoring replaces everything in Hobbies Test, after a safety copy that you can restore again from Backup history.

Checked by `app/src/test/java/com/hobbies/tracker/safety/FixtureSaveTest.kt` and
`app/src/test/java/com/hobbies/tracker/backup/BackupRestoreTest.kt`.

## B03a (`b03a/`)
- `legacy-heroes.json`: four made-up heroes (veteran Monk, a Knight at a level edge, a new Mage, a Paladin whose titles
  moved between moments) with their titles and history, worked out by the build-101 (pre-B03a) reward engine, plus the
  values that engine showed (XP, level, gold, gear, freezes, claimed rewards…). The B03a migration must keep them.
- `FixtureGen.kt.txt`: the program that made them (kept as text so it is not compiled into the app).
- `synthetic-save-b03a-legacy-hero.json`: the veteran Monk as a sealed v3 Hobbies Test backup **without** the new B03a
  data ("Test Monk", 1840 gold, level 16), for the emulator check and the owner's phone test of the migration.

Checked by `app/src/test/java/com/hobbies/tracker/rpg/StableRewardsTest.kt` and
`app/src/test/java/com/hobbies/tracker/backup/StableRewardsBackupTest.kt`.

## B20 final closeout (`b20/`)
- `build192-backup.json`: a sealed format 9 Hobbies Test backup written by **build 192's own backup code** (commit
  `1863ed2`, `BackupFormat.make` + `encode`, run on a plain JVM): a game with your own length of 10 h and its boss run,
  an airing anime with an AniList look-up, a manga, an audiobook with a page-count length, and a Monk hero whose boss
  runs have build 192's shape. Made-up titles only. It is read exactly as written (never resealed): its seal must still
  match on newer builds (C01).
- `Gen192.kt.txt`: the program that wrote it (kept as text so it is not compiled into the app).

Checked by `BackupRestoreTest.c01_aSealedBuild192BackupWithLengthsAndBossRunsRestoresWithoutResealing`. The emulator
check also restores a backup made on the real build 192 app during the update test (`scripts/smoke.sh`, B20 step).

## P4-02 (`p4-02/`)
The direct legacy checks: a synthetic Room v2 database (production schema) for the v2 → v7 migration on the emulator, the
hook-guard samples, and `FIXTURES.sha256`, which pins every legacy fixture (these files are evidence: never resealed or
regenerated in place). See [p4-02/README.md](p4-02/README.md).

## P5-03b (`p5-03b/`)
- `v18-legacy-queues.json`: a synthetic Hobbies Test backup written by the format-18 code (integration just before P5-03b,
  generator `WriteV18Fixture.kt.txt`): one made-up manga, one log, a Monk hero with three old night-stash lines, two
  untagged big moments (level, epic sticker) and one tagged boss reward. Proves restore and the one-time vault move
  (`P503bTest.f05_…`).

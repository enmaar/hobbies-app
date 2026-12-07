# P4-02 fixtures (synthetic only)

Made-up data only: no real titles, history, saves, accounts or keys. Pinned in `FIXTURES.sha256` (checked by
`app/src/test/java/com/hobbies/tracker/legacy/*`): never regenerate or reseal a pinned file in place; a new version is a
new file with its own hash line.

| File | What | Checked by |
|---|---|---|
| `room-v2-legacy.json` | A Room **v2** database (the production app's schema, build 1.0.77): the exact `CREATE` statements of `app/schemas/…/2.json`, 12 titles over every moment and status (unicode, nulls, id gaps, an id above 2^53) and 40 logs (several per title, one whose title was deleted). Made by `generate_room_v2.py`. | `LegacyRoomStaticTest` (JVM) and the emulator hook `test_legacy_room` (`scripts/smoke.sh`, section "P4-02"), which migrates it with the app's real migrations 2→7 |
| `guard/bad-alias.kt.txt`, `guard/good-alias.kt.txt` | Text samples (not compiled) for the Hobbies Test hook guard: the B24 compile slip, and the allowed uses | `scripts/check-test-hooks.sh --self-test` (first CI step) |
| `FIXTURES.sha256` | Hashes of these files and of the older legacy backup fixtures (`synthetic-save-v2.json`, `synthetic-save-v3.json`, `b03a/…legacy-hero.json`, `b20/build192-backup.json`) | `FixtureManifest` |

The backup format matrix (formats 1–11) uses the pinned legacy files as they are, plus current-format contents relabelled
as formats 1 and 4–8 and 10 inside the test (only fields those formats already had); see `LegacyRestoreMatrixTest`.

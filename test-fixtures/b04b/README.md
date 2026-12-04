# B04b synthetic fixtures (made-up data only)

- `zone-history.json` (+ `generate_zones.py`, independent Python): which time zone and game day a moment belongs to after
  travelling, and the daily goal over logs from the phone, the web and Claude. Run by the phone (`ZoneHistoryTest`), the
  web and the connector (`scripts/day-rules-check.mjs`).
- Synthetic online profiles are built by the tests themselves on a throwaway database, never copied from a real save:
  - `supabase/tests/sync-db.test.mjs`: a pre-B04b profile (titles, sessions, a tombstone-free table, a hero with the
    64-bit seed 9007199254740993 and claimed rewards, Claude `operation_id`s) migrated and then written by several clients.
  - `app/src/test/.../cloud/SyncEngineDbTest.kt` + `MemLocalSave.kt`: phones with their own saves (titles, sessions,
    operations, outbox, settings, a hero with that seed) syncing, going offline, restarting, restoring, recovering and
    transferring the hero, against the same database functions.
  - `supabase/tests/test-server.mjs`: the empty made-up profile the emulator's Hobbies Test syncs with.
- Backups: `test-fixtures/synthetic-save-v2.json`, `synthetic-save-v3.json` and `b03a/synthetic-save-b03a-legacy-hero.json`
  must keep restoring (their seals are checked unchanged); `SyncBackupTest` makes format-6 backups with operation records.

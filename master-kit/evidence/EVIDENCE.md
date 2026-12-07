# Evidence register (v1.1, C01/C08)

One row per proof. **Executed** = a test or check that actually ran, with its run; **static** = a reading or count, never
reported as executed. Later batches append their own rows; rows are never edited after acceptance except to add a link.
Synthetic data only. Live status of batches stays in [../EXECUTION_ORDER.md](../EXECUTION_ORDER.md).

| ID | Batch | Proof | Fixture (pinned hash) | Commit / build | Where it ran | Result | Kind |
|---|---|---|---|---|---|---|---|
| E-P402-01 | P4-02 | Hook guard catches the nested-type-through-value-alias slip (DEF-43): self-test with the bad sample, and the three historical failing versions of `TestHooks.kt` (before `a8ebe43`, `f98afdf`, `84a7a6f`) are each refused | `p4-02/guard/*.kt.txt` | `82cca64` | CI Build APK 47817425677 (step "Hobbies Test hook guard"); historical versions checked locally 2026-12-07 | PASS | executed |
| E-P402-02 | P4-02 | Strict synthetic hero read-back over the whole isolated HTTP path: 20 chunk patterns, 400 characters split across pieces, ~182 KB hero, seed 2^53+1 exact, no U+FFFD | generated in the test (deterministic) | `82cca64` | CI 47817425677 (`hero-readback.test.mjs`) | PASS | executed |
| E-P402-03 | P4-02 | Failing-first for E-P402-02: the pre-B22 chunk-by-chunk reader breaks the same transmission (in the test); the whole test FAILS at pattern 1 when the test server is switched back to the pre-B22 reader | — | `82cca64` | in-test: CI 47817425677; server swap: local throwaway PostgreSQL 16, 2026-12-07 (not committed) | PASS (fails as expected) | executed |
| E-P402-04 | P4-02 | DEF-44 failing-first (JVM): a save read after the guard lifts differs from the file; read in `afterCommit` it is exactly the file (moments queue included); `afterCommit` never runs on a failed restore and cannot change the outcome; without it the result is identical | v11 synthetic in the test | `82cca64` | CI unit tests (`LegacyRestoreMatrixTest.def44_*`) | see report | executed |
| E-P402-05 | P4-02 | Backup formats 1–11 restore exactly; apps at formats 1–10 refuse a format-11 file and the candidate refuses format 12, before anything changes | `synthetic-save-v2/v3`, `b03a/…`, `b20/build192-backup.json` | `82cca64` | CI unit tests (`LegacyRestoreMatrixTest`) | see report | executed |
| E-P402-06 | P4-02 | Room chain 2→7 complete, only additive SQL, added columns = v7 − v2, fixture = exported v2 schema | `p4-02/room-v2-legacy.json` | `82cca64` | CI unit tests (`LegacyRoomStaticTest`) | see report | executed |
| E-P402-07 | P4-02 | Direct Room v2→v7 on the emulator with the app's real migrations and Room's own schema check; every row/column/link; idempotent; app save untouched | `p4-02/room-v2-legacy.json` | final build | emulator run (report) | see report | executed |
| E-P402-08 | P4-02 | Every core restore: exact committed save == backup file (queue included), then strict settled check | device backups | final build | emulator run (report) | see report | executed |
| E-P402-09 | P4-02 | Update from Hobbies Test 228, its own backup restores exactly (AM-06 check 3) | device backup of build 228 | final build | emulator run (report) | see report | executed |

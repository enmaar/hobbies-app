# ChatGPT review prompt: B18 (Phase 3, RISKY)

Please review B18 "Library search and Someday backlog" as the independent reviewer. It is RISKY (D32): new save fields (Room v4 → v5), backup format 8 and new sync fields.

Read: `master-kit/reports/B18.md` on branch `claude/project-thread-hzsijf` (diff from the accepted B17 baseline `e59e642`; final code `b0a7ed2`, Hobbies Test build 175), `reports/B18_phone_steps.md` (owner phone test on build 175: OK, 2026-12-03) and any phone screenshots the owner attaches, `master-kit/DECISIONS.md` (D62 proposed).

Please check especially:
1. **Data model (D62):** Someday / Abandoned as `shelf` on ON_HOLD titles instead of new statuses (`Model.kt` `Item.place`, `Shelf`, `Place`). Safe for the web, the undeployed connector and older phones? Any path where a Someday or abandoned title becomes actionable, promoted (D60) or a second current pick?
2. **Moves:** `PlaceRules.move/reorder/toggleFavorite`, `Repository.moveTo/reorderQueue/toggleFavorite/add(someday)`, `putOnHold`, `makeActive`, `backToQueue` (shelf cleared to "" so it syncs).
3. **Migration and backups:** `MIGRATION_4_5` + `5.json`, `@EncodeDefault(NEVER)` (old seals unchanged), format 8 refused by older apps, v1–v7 still restore (ON_HOLD = Paused).
4. **Sync:** `CloudRows.itemKeys` (+ shelf, favorite), rebase/changed with "" and false; web `placeOf/withPlace`; connector `shelf`/`favorite` (not deployed).
5. **Library UI:** `Library.kt` (global search, place chips, filters/sort sheet, List / Compact / Cover grid, ☆, "→ Up next", ≡ drag + Move menu + TalkBack actions), `Detail.kt` actions, `Add.kt` "Add to Someday".
6. **Scope deviations:** mood filter deferred to B22 (no mood data yet), length estimated from existing data (games unknown until B20), platform = linked app.
7. Tests: 421 unit tests (19 new), Node DB suites, two green targeted emulator runs incl. the update from the accepted build 169 (Room 4 → 5) (report §5 and §9).

Return: score, defects (if any), short fix list / carry-forwards, and accept or closeout.

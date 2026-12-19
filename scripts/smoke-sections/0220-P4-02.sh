# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P4-02"; then
step "P4-02 direct legacy migration and harness summary"
# P4-02 (AM-06 check 1, AM-07): a SYNTHETIC Room v2 database (the production schema 1.0.77, built from the exported
# app/schemas/.../2.json) is opened by Room with the app's real migrations 2->3->...->8 in a separate file; every row and
# column is compared, the new columns are empty, every log keeps its title id, Room's own v8 schema check passes, a
# second open changes nothing, and the app's own save is untouched.
p402_fail=0
push_file test-fixtures/p4-02/room-v2-legacy.json room-v2-legacy.json
r=$(hook --es test_legacy_room room-v2-legacy.json); echo "$r"
p402 "Room v2 database built from the exported production schema" "$(val "$r" LEGACY_V2_BUILT)" "true"
p402 "Room migrated it directly to version 8" "$(val "$r" LEGACY_VERSION)" "8"
p402 "Room's own v8 schema check passed" "$(val "$r" LEGACY_SCHEMA_VALID)" "true"
p402 "every title and log, every column, exactly (new columns empty)" "$(val "$r" LEGACY_ROWS_EXACT)" "true"
p402 "rows compared (12 titles + 40 logs)" "$(val "$r" LEGACY_ROWS_CHECKED)" "52"
p402 "every log keeps its title id (also the orphan log)" "$(val "$r" LEGACY_LINKS_KEPT)" "true"
p402 "new tables (operations, outbox) start empty" "$(val "$r" LEGACY_NEW_TABLES_EMPTY)" "true"
p402 "the app's own DAOs read every title" "$(val "$r" LEGACY_DAO_ITEMS)" "12"
p402 "the app's own DAOs read every log" "$(val "$r" LEGACY_DAO_LOGS)" "40"
p402 "a second open changes nothing" "$(val "$r" LEGACY_REOPEN_SAME)" "true"
p402 "the test database file is removed" "$(val "$r" LEGACY_CLEANED)" "true"
p402 "the app's own save is untouched" "$(val "$r" APP_SAVE_UNTOUCHED)" "true"
r=$(hook --es test_legacy_room ../databases/hobbies.db); echo "$r"
p402 "the legacy hook refuses paths" "$(val "$r" LEGACY)" "Refused: not a plain file name"
if [ "$SMOKE_MODE" = full ]; then
  p402 "strict exact + settled restore checks ran (B02b, B04a, B19, B20, B20 previous build, B21, B04b)" "$([ "$p402_exact" -ge 7 ] && echo yes || echo "only $p402_exact")" "yes"
else
  echo "NOT CHECKED (targeted run): p402_exact count is $p402_exact; this total is checked only in a full run"
fi
if [ "$SMOKE_MODE" = full ]; then
  p402 "source == backup file checks ran (B02b, B04a, B19, B20, B21, B04b)" "$([ "$p402_source" -ge 6 ] && echo yes || echo "only $p402_source")" "yes"
else
  echo "NOT CHECKED (targeted run): p402_source count is $p402_source; this total is checked only in a full run"
fi
# Closeout F03: a settled check without a fresh capture of the latest restore must fail closed. The first call uses up
# any capture still waiting (a later step may have restored without a settled check); the second has none left.
hook --es test_restore_settled 1 > /dev/null
r=$(hook --es test_restore_settled 1); echo "$r"
p402 "a settled check without a fresh capture fails closed" "$(val "$r" SETTLED_OK | cut -d: -f1)" "false"
if [ -n "${p402_prev_backup:-}" ]; then
  p402 "the previous Hobbies Test's own backup restored exactly" "$p402_prev_backup" "true"
else
  echo "NOT RUN: the previous Hobbies Test's own backup (no backup from the previous build)"; p402_fail=$((p402_fail + 1))
fi
r=$(hook --es test_plus_one 1)
p402 "core: +1 after the legacy check" "$(val "$r" PLUS)" "ok"
echo "P4-02 SUMMARY: exact restore checks $p402_exact, source==backup checks $p402_source, legacy Room v2->v8 $( [ "$(val "$r" PLUS)" = ok ] && echo run), failed $p402_fail"
echo "P4-02 device checks failed: $p402_fail"
crashes=$((crashes + p402_fail))

fi

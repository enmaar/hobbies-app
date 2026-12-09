#!/usr/bin/env bash
# D145 (owner 2026-12-09): targeted emulator runs. Sourced by scripts/smoke.sh; also runnable on its own as a self-test.
#
# Full run (default): every section of smoke.sh runs, exactly as before.
# Targeted run: "[smoke-only:P4-07,B17]" in the commit message (next to "[smoke]") runs the CORE set plus only the named
# sections. The core set always runs: (1) installation, (2) update over the previous Hobbies Test build (with its own
# backup restored), (3) app startup (Hero tab, no hero yet, first adventure), (4) a +1, (5) the backup and restore round
# trip (B02b). Section names are the first word of each section title in smoke.sh (for example B17, P4-03, B12-B14).
# An unknown name stops the run (a typo must never silently run less). Skipped sections are listed in the log.
# The full run stays mandatory at each phase end and in the Ultimate Bug Check (RELEASE_GATE.md).

SMOKE_SCRIPT=${SMOKE_SCRIPT:-$(dirname "${BASH_SOURCE[0]}")/smoke.sh}

# The section names smoke.sh can skip or select, in order.
smoke_sections() { grep -o '^if smoke_want "[^"]*"' "$SMOKE_SCRIPT" | cut -d'"' -f2; }

# smoke_select "<commit message>": sets SMOKE_MODE (full|targeted) and SMOKE_ONLY (",A,B,"). Returns 2 on a bad list.
smoke_select() {
  local msg=$1 list name known
  SMOKE_MODE=full; SMOKE_ONLY=
  list=$(printf '%s' "$msg" | grep -o '\[smoke-only:[^]]*\]' | head -1 | sed 's/^\[smoke-only://; s/\]$//' | tr -d ' ')
  [ -z "$(printf '%s' "$msg" | grep -o '\[smoke-only:')" ] && return 0
  [ -z "$list" ] && { echo "SMOKE SELECT ERROR: [smoke-only:] names no section"; return 2; }
  known=",$(smoke_sections | tr '\n' ',')"
  for name in $(printf '%s' "$list" | tr ',' ' '); do
    case "$known" in *",$name,"*) ;; *) echo "SMOKE SELECT ERROR: unknown section '$name' (known: $(smoke_sections | tr '\n' ' '))"; return 2 ;; esac
  done
  SMOKE_MODE=targeted; SMOKE_ONLY=",$list,"
  return 0
}

# smoke_want <section>: true when the section runs in this mode.
smoke_want() {
  [ "${SMOKE_MODE:-full}" = full ] && return 0
  case "$SMOKE_ONLY" in *",$1,"*) return 0 ;; esac
  echo "SKIPPED (targeted run): section $1"
  return 1
}

smoke_self_test() {
  local fails=0
  t() { if [ "$2" = "$3" ]; then echo "ok: $1"; else echo "FAILED self-test: $1 (got '$2', expected '$3')"; fails=$((fails + 1)); fi; }
  t "smoke.sh has selectable sections" "$([ "$(smoke_sections | wc -l)" -ge 20 ] && echo yes)" "yes"
  t "the core sections are never selectable" "$(smoke_sections | grep -c -E '^(Hero|No|First|B02b)$')" "0"
  smoke_select "P4-07 fixes [smoke]"; t "no list = full run" "$SMOKE_MODE" "full"
  smoke_want B17 > /dev/null; t "full run wants every section" "$?" "0"
  smoke_select "x [smoke][smoke-only:P4-07,B17]"; t "list = targeted run" "$SMOKE_MODE/$SMOKE_ONLY" "targeted/,P4-07,B17,"
  smoke_want P4-07 > /dev/null; t "a named section runs" "$?" "0"
  smoke_want B18 > /dev/null; t "an unnamed section is skipped" "$?" "1"
  smoke_want P4-0 > /dev/null; t "no partial name match" "$?" "1"
  smoke_select "x [smoke-only:P4-07, B17] [smoke-from:hobbies-test-284]"; t "spaces are ignored" "$SMOKE_ONLY" ",P4-07,B17,"
  smoke_select "x [smoke-only:P4-7]" > /dev/null; t "an unknown name stops the run" "$?" "2"
  smoke_select "x [smoke-only:]" > /dev/null; t "an empty list stops the run" "$?" "2"
  smoke_select "docs: [smoke-only:<sections>] [smoke]" > /dev/null; t "a placeholder in the message stops the run (CI run 48417377623)" "$?" "2"
  echo "smoke-select self-test failures: $fails"
  return $fails
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  [ "${1:-}" = "--self-test" ] && { smoke_self_test; exit $?; }
  smoke_select "${HEAD_MSG:-}"; rc=$?; echo "SMOKE_MODE=$SMOKE_MODE SMOKE_ONLY=$SMOKE_ONLY"; exit $rc
fi

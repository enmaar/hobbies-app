#!/usr/bin/env bash
# P4-02 (DEF-43): catch the recurring Hobbies Test hook compile slip BEFORE Gradle runs.
# In Kotlin a value alias of an object (`val W = com.hobbies.tracker.data.Wellbeing`) can reach the object's members
# (`W.summary(...)`, `L.CARD_OPEN`) but NOT its nested types (`W.Period.WEEK` does not compile). This plain-text check
# needs no Android SDK, so it also runs on a computer that cannot build the app.
#   scripts/check-test-hooks.sh                 checks every Kotlin file under app/src/debug
#   scripts/check-test-hooks.sh FILE...         checks the given files (used by the self-test)
#   scripts/check-test-hooks.sh --self-test     the bad sample must fail and the good sample must pass
set -u
here=$(cd "$(dirname "$0")/.." && pwd)
check() {
  local bad=0 f alias line
  for f in "$@"; do
    # Value aliases: `val X = com.hobbies.tracker.<pkg>.<Object>` (X starts with a capital letter).
    while read -r alias; do
      [ -z "$alias" ] && continue
      # A nested type is a CamelCase name after the alias (constants are UPPER_SNAKE, members start lower-case).
      while IFS= read -r line; do
        echo "$f:$line"
        echo "  -> '$alias' is a value alias of an object; name its nested type in full (com.hobbies.tracker....) or use an import alias."
        bad=1
      done < <(grep -nE "(^|[^A-Za-z0-9_.])$alias\.[A-Z][a-z][A-Za-z0-9]*" "$f" | grep -vE "^[0-9]+:[[:space:]]*(//|\*)")
    done < <(grep -oE "val [A-Z][A-Za-z0-9]* = com\.hobbies\.tracker(\.[a-z][a-z0-9]*)+\.[A-Z][A-Za-z0-9]*[[:space:]]*$" "$f" | awk '{print $2}' | sort -u)
  done
  return $bad
}
if [ "${1:-}" = "--self-test" ]; then
  d="$here/test-fixtures/p4-02/guard"
  if check "$d/bad-alias.kt.txt" > /dev/null; then echo "SELF-TEST FAILED: the bad sample was not caught"; exit 1; fi
  if ! check "$d/good-alias.kt.txt"; then echo "SELF-TEST FAILED: the good sample was refused"; exit 1; fi
  echo "Hook guard self-test: bad sample caught, good sample passes."
  exit 0
fi
if [ $# -gt 0 ]; then files=("$@"); else mapfile -t files < <(find "$here/app/src/debug" -name '*.kt'); fi
if check "${files[@]}"; then echo "Hook guard: ${#files[@]} debug Kotlin file(s), no nested type named through a value alias."; else echo "Hook guard FAILED (DEF-43): fix the lines above before pushing."; exit 1; fi

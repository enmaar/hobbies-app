#!/usr/bin/env bash
# P4-02 (DEF-43): catch the recurring Hobbies Test hook compile slip BEFORE Gradle runs.
# In Kotlin a value alias of an object (`val W = com.hobbies.tracker.data.Wellbeing`) can reach the object's members
# (`W.summary(...)`, `L.CARD_OPEN`) but NOT its nested types (`W.Period.WEEK` does not compile). This plain-text check
# needs no Android SDK, so it also runs on a computer that cannot build the app.
#   scripts/check-test-hooks.sh                 checks every Kotlin file under app/src/debug
#   scripts/check-test-hooks.sh FILE...         checks the given files (used by the self-test)
#   scripts/check-test-hooks.sh --self-test     every bad sample and an unreadable file must fail; the good sample must pass
# Supported pattern (documented limit): the alias is declared on one line (`val X = com.hobbies.tracker.<pkg>.<Object>`,
# any spacing, optional `;` or `//` comment) and the nested type follows on the same line as `X.Type` (spaces around the
# dot allowed). A typed alias (`val X: T = ...`) or a chain split over lines is not recognised; the Gradle compile
# remains the final check for those.
set -u
here=$(cd "$(dirname "$0")/.." && pwd)
check() {
  local bad=0 f alias line
  for f in "$@"; do
    # Closeout: unreadable or missing input fails closed (it is never silently "clean").
    if [ ! -f "$f" ] || [ ! -r "$f" ]; then echo "$f: cannot be read"; bad=1; continue; fi
    # Value aliases: `val X = com.hobbies.tracker.<pkg>.<Object>` (X starts with a capital letter), any spacing around
    # `val` and `=`, optionally ending in `;` or a `//` comment.
    while read -r alias; do
      [ -z "$alias" ] && continue
      # A nested type is a CamelCase name after the alias (constants are UPPER_SNAKE, members start lower-case);
      # spaces around the dot are allowed too.
      while IFS= read -r line; do
        echo "$f:$line"
        echo "  -> '$alias' is a value alias of an object; name its nested type in full (com.hobbies.tracker....) or use an import alias."
        bad=1
      done < <(grep -nE "(^|[^A-Za-z0-9_.])$alias[[:space:]]*\.[[:space:]]*[A-Z][a-z][A-Za-z0-9]*" "$f" | grep -vE "^[0-9]+:[[:space:]]*(//|\*)")
    done < <(grep -oE "(^|[^A-Za-z0-9_])val[[:space:]]+[A-Z][A-Za-z0-9]*[[:space:]]*=[[:space:]]*com\.hobbies\.tracker(\.[a-z][a-z0-9]*)+\.[A-Z][A-Za-z0-9]*[[:space:]]*;?[[:space:]]*(//.*)?$" "$f" \
      | sed -E 's/^.*val[[:space:]]+([A-Z][A-Za-z0-9]*).*/\1/' | sort -u)
  done
  return $bad
}
if [ "${1:-}" = "--self-test" ]; then
  d="$here/test-fixtures/p4-02/guard"
  for b in "$d"/bad-*.kt.txt; do
    if check "$b" > /dev/null; then echo "SELF-TEST FAILED: the bad sample $(basename "$b") was not caught"; exit 1; fi
  done
  if check "$d/does-not-exist.kt" > /dev/null; then echo "SELF-TEST FAILED: an unreadable file was accepted"; exit 1; fi
  if ! check "$d/good-alias.kt.txt"; then echo "SELF-TEST FAILED: the good sample was refused"; exit 1; fi
  echo "Hook guard self-test: $(ls "$d"/bad-*.kt.txt | wc -l) bad samples caught, an unreadable file refused, the good sample passes."
  exit 0
fi
if [ $# -gt 0 ]; then files=("$@"); else mapfile -t files < <(find "$here/app/src/debug" -name '*.kt'); fi
# Fail closed when there is nothing to check (a moved folder must not look clean).
[ ${#files[@]} -eq 0 ] && { echo "Hook guard FAILED: no debug Kotlin files found"; exit 1; }
if check "${files[@]}"; then echo "Hook guard: ${#files[@]} debug Kotlin file(s), no nested type named through a value alias."; else echo "Hook guard FAILED (DEF-43): fix the lines above before pushing."; exit 1; fi

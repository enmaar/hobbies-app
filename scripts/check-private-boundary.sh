#!/usr/bin/env bash
# P4-12b (D159, G09): the private box must stay behind a small, known set of files.
# Plain text check (no Android SDK needed), run in CI before Gradle and locally.
#   1. Only allowlisted files may name the package com.hobbies.tracker.privatebox.
#   2. web/ and supabase/ never name it (the box never leaves the phone except as an encrypted .hbox copy).
#   3. The privatebox package itself uses no network, no Android Log and no CrashLog (errors go only to private/errors.txt).
#   scripts/check-private-boundary.sh            check the repository
#   scripts/check-private-boundary.sh --self-test  a planted bad file must fail, the clean tree must pass
set -u
here=$(cd "$(dirname "$0")/.." && pwd)
allow='^app/src/main/java/com/hobbies/tracker/privatebox/[A-Za-z]+\.kt$
^app/src/main/java/com/hobbies/tracker/backup/(Backups|BackupFormat|RestoreEngine|BoxRestore)\.kt$
^app/src/main/java/com/hobbies/tracker/HobbiesApp\.kt$
^app/src/main/java/com/hobbies/tracker/ui/screens/(BackupSection|PrivateBoxPage)\.kt$
^app/src/debug/java/com/hobbies/tracker/backup/(P412bHooks|TestHooks)\.kt$
^app/src/test/java/com/hobbies/tracker/privatebox/[A-Za-z]+\.kt$'
check() {
  local root=$1 bad=0 f
  cd "$root" || { echo "cannot enter $root"; return 1; }
  while IFS= read -r f; do
    [ -z "$f" ] && continue
    if ! grep -qE -f <(printf '%s\n' "$allow") <<<"$f"; then
      echo "$f: names com.hobbies.tracker.privatebox but is not on the allowlist"; bad=1
    fi
  done < <(grep -rlE 'tracker\.privatebox' --include='*.kt' --include='*.kts' --include='*.java' app/src 2>/dev/null | sort)
  if [ -d web ] || [ -d supabase ]; then
    while IFS= read -r f; do echo "$f: web/supabase must not know the private box"; bad=1
    done < <(grep -rliE 'privatebox|\.hbox|hobbies-private' web supabase 2>/dev/null)
  fi
  local pkg=app/src/main/java/com/hobbies/tracker/privatebox
  if [ ! -d "$pkg" ]; then echo "$pkg: missing (fail closed)"; return 1; fi
  while IFS= read -r f; do echo "$f"; echo "  -> no network, Log or CrashLog inside the private box package"; bad=1
  done < <(grep -nE 'java\.net\.|okhttp|ktor|HttpURLConnection|supabase|com\.hobbies\.tracker\.(cloud|sync)\.|android\.util\.Log|\bLog\.[dewiv]\(|CrashLog|printStackTrace|println\(' "$pkg"/*.kt | grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|\*)')
  return $bad
}
if [ "${1:-}" = "--self-test" ]; then
  tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
  cp -r "$here/app" "$tmp/app" 2>/dev/null || { echo "self-test: copy failed"; exit 1; }
  check "$tmp" >/dev/null || { echo "self-test: clean copy failed"; exit 1; }
  mkdir -p "$tmp/app/src/main/java/com/hobbies/tracker/ui"
  echo 'import com.hobbies.tracker.privatebox.PrivateBox' > "$tmp/app/src/main/java/com/hobbies/tracker/ui/Leak.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted import NOT caught"; exit 1; fi
  rm "$tmp/app/src/main/java/com/hobbies/tracker/ui/Leak.kt"
  echo 'fun x() { android.util.Log.d("a", "b") }' > "$tmp/app/src/main/java/com/hobbies/tracker/privatebox/Planted.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted Log NOT caught"; exit 1; fi
  echo "self-test ok"; exit 0
fi
check "$here" && echo "private box boundary ok"

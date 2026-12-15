#!/usr/bin/env bash
# P4-12b (D159, G09): the private box must stay behind a small, known set of files.
# Plain text check (no Android SDK needed), run in CI before Gradle and locally.
#   1. Only allowlisted files may name the package com.hobbies.tracker.privatebox.
#   2. web/ and supabase/ never name it (the box never leaves the phone except as an encrypted .hbox copy).
#   3. The privatebox package itself uses no network, no Android Log and no CrashLog (errors go only to private/errors.txt).
#   4. P4-15 (D161): the habit and prayer packages (private habits) follow the same rules: only allowlisted files name
#      them, web/ and supabase/ never do, they use no network, sync, cloud, generation, Log or CrashLog, and the hero,
#      sync, widget and generation code never imports them or the box.
#   5. P4-16 (D162): the fitness package (gym visits, spots, stay records) follows the same rules as habit/prayer.
#   7. P5-05a (D202): the strength-stage looks live in fitness/FitnessLooks.kt; the wardrobe pump (generation) reaches them
#      only through rpg.PrivateLooks (opaque job triggers); the Hobbies Test hook P505aHooks (debug only) is allowlisted.
#   6. P4-15b (D166): the prayer reminder alarm (prayer/PrayerReminderAlarms.kt) and its settings screen are allowlisted;
#      the shared Notifier never names the private packages (it gets only the neutral words).
#   scripts/check-private-boundary.sh            check the repository
#   scripts/check-private-boundary.sh --self-test  a planted bad file must fail, the clean tree must pass
set -u
here=$(cd "$(dirname "$0")/.." && pwd)
allow='^app/src/main/java/com/hobbies/tracker/privatebox/[A-Za-z]+\.kt$
^app/src/main/java/com/hobbies/tracker/backup/(Backups|BackupFormat|RestoreEngine|BoxRestore)\.kt$
^app/src/main/java/com/hobbies/tracker/HobbiesApp\.kt$
^app/src/main/java/com/hobbies/tracker/ui/screens/(BackupSection|PrivateBoxPage|PrayerSetup|FitnessUi)\.kt$
^app/src/main/java/com/hobbies/tracker/fitness/[A-Za-z0-9]+\.kt$
^app/src/main/java/com/hobbies/tracker/prayer/PrayerReminderAlarms\.kt$
^app/src/test/java/com/hobbies/tracker/fitness/[A-Za-z0-9]+\.kt$
^app/src/debug/java/com/hobbies/tracker/backup/(P412bHooks|P505aHooks|TestHooks)\.kt$
^app/src/test/java/com/hobbies/tracker/privatebox/[A-Za-z0-9]+\.kt$
^app/src/main/java/com/hobbies/tracker/habit/[A-Za-z0-9]+\.kt$
^app/src/test/java/com/hobbies/tracker/habit/[A-Za-z0-9]+\.kt$'
# Who may name the habit and prayer packages (P4-15): those packages, their screens, the Hero screen's XP bar (display only),
# the app start-up repair, and the Hobbies Test hooks.
allow_habit='^app/src/main/java/com/hobbies/tracker/(habit|prayer|fitness)/[A-Za-z0-9]+\.kt$
^app/src/test/java/com/hobbies/tracker/(habit|prayer|fitness)/[A-Za-z0-9]+\.kt$
^app/src/test/java/com/hobbies/tracker/rpg/sim/P416FitnessSimTest\.kt$
^app/src/main/java/com/hobbies/tracker/HobbiesApp\.kt$
^app/src/main/java/com/hobbies/tracker/system/Receivers\.kt$
^app/src/main/java/com/hobbies/tracker/ui/screens/(Habits|PrayerSetup|PrayerRemindersUi|Hero|FitnessUi)\.kt$
^app/src/debug/java/com/hobbies/tracker/backup/(P415Hooks|P415bHooks|P416Hooks|P505aHooks|TestHooks)\.kt$'
check() {
  local root=$1 bad=0 f
  cd "$root" || { echo "cannot enter $root"; return 1; }
  while IFS= read -r f; do
    [ -z "$f" ] && continue
    if ! grep -qE -f <(printf '%s\n' "$allow") <<<"$f"; then
      echo "$f: names com.hobbies.tracker.privatebox but is not on the allowlist"; bad=1
    fi
  done < <(grep -rlE 'tracker\.privatebox' --include='*.kt' --include='*.kts' --include='*.java' app/src 2>/dev/null | sort)
  while IFS= read -r f; do
    [ -z "$f" ] && continue
    if ! grep -qE -f <(printf '%s\n' "$allow_habit") <<<"$f"; then
      echo "$f: names com.hobbies.tracker.habit/prayer/fitness but is not on the allowlist"; bad=1
    fi
  done < <(grep -rlE 'tracker\.(habit|prayer|fitness)\b' --include='*.kt' --include='*.kts' --include='*.java' app/src 2>/dev/null | sort)
  if [ -d web ] || [ -d supabase ]; then
    while IFS= read -r f; do echo "$f: web/supabase must not know the private box or private habits"; bad=1
    done < <(grep -rliE 'privatebox|\.hbox|hobbies-private|tracker\.habit|tracker\.prayer|tracker\.fitness|habit\.mark|habit\.rest|habit\.presence' web supabase 2>/dev/null)
  fi
  # The hero, sync, cloud, widget and generation code never reads private habits or the box (D161 option R).
  while IFS= read -r f; do echo "$f: hero/sync/widget/generation code must not import private habits or the box"; bad=1
  done < <(grep -lE 'tracker\.(habit|prayer|fitness|privatebox)\b' app/src/main/java/com/hobbies/tracker/rpg/*.kt \
      app/src/main/java/com/hobbies/tracker/sync/*.kt app/src/main/java/com/hobbies/tracker/cloud/*.kt \
      app/src/main/java/com/hobbies/tracker/widget/*.kt app/src/main/java/com/hobbies/tracker/generation/*.kt 2>/dev/null)
  # Review A-F10/B-F8: the screen helpers that return private-derived values live in ui.screens, so name them here too.
  while IFS= read -r f; do echo "$f: hero/sync/widget/generation code must not call the private habit screen helpers"; bad=1
  done < <(grep -lE '\b(heroCosmetic|habitsOnHome|HabitsHomeCard|HabitCosmetic|HabitsHeroTile|HabitsScreen|habitSettingsItems|RecoveryCodeHost|privateXp|FitnessHubCards|FitnessSettingsCard|FitnessHomeLine|FitnessStage)\b' \
      app/src/main/java/com/hobbies/tracker/rpg/*.kt app/src/main/java/com/hobbies/tracker/sync/*.kt app/src/main/java/com/hobbies/tracker/cloud/*.kt \
      app/src/main/java/com/hobbies/tracker/widget/*.kt app/src/main/java/com/hobbies/tracker/generation/*.kt 2>/dev/null)
  # The private habit screens themselves log nothing and use no network (the box's own rule, extended to its screens).
  for f in app/src/main/java/com/hobbies/tracker/ui/screens/Habits.kt app/src/main/java/com/hobbies/tracker/ui/screens/PrayerSetup.kt app/src/main/java/com/hobbies/tracker/ui/screens/PrayerRemindersUi.kt app/src/main/java/com/hobbies/tracker/ui/screens/FitnessUi.kt; do
    [ -f "$f" ] || continue
    while IFS= read -r l; do echo "$f:$l"; echo "  -> no network, Log or CrashLog in the private habit screens"; bad=1
    done < <(grep -nE 'java\.net\.|okhttp|ktor|HttpURLConnection|supabase|android\.util\.Log|\bLog\.[dewiv]\(|CrashLog|printStackTrace|println\(' "$f" | grep -vE '^[0-9]+:[[:space:]]*(//|\*)')
  done
  local pkg
  for pkg in app/src/main/java/com/hobbies/tracker/privatebox app/src/main/java/com/hobbies/tracker/habit app/src/main/java/com/hobbies/tracker/prayer app/src/main/java/com/hobbies/tracker/fitness; do
    if [ ! -d "$pkg" ]; then echo "$pkg: missing (fail closed)"; return 1; fi
    while IFS= read -r f; do echo "$f"; echo "  -> no network, sync, generation, Log or CrashLog inside $pkg"; bad=1
    done < <(grep -nE 'java\.net\.|okhttp|ktor|HttpURLConnection|supabase|com\.hobbies\.tracker\.(cloud|sync|generation)\.|android\.util\.Log|\bLog\.[dewiv]\(|CrashLog|printStackTrace|println\(' "$pkg"/*.kt | grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|\*)')
  done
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
  rm "$tmp/app/src/main/java/com/hobbies/tracker/privatebox/Planted.kt"
  echo 'import com.hobbies.tracker.habit.HabitView' > "$tmp/app/src/main/java/com/hobbies/tracker/ui/Leak2.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted habit import NOT caught"; exit 1; fi
  rm "$tmp/app/src/main/java/com/hobbies/tracker/ui/Leak2.kt"
  mkdir -p "$tmp/app/src/main/java/com/hobbies/tracker/rpg"
  echo 'import com.hobbies.tracker.prayer.PrayerHabit' > "$tmp/app/src/main/java/com/hobbies/tracker/rpg/Leak3.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted prayer import in rpg NOT caught"; exit 1; fi
  rm "$tmp/app/src/main/java/com/hobbies/tracker/rpg/Leak3.kt"
  echo 'fun y() { println("x") }' > "$tmp/app/src/main/java/com/hobbies/tracker/prayer/Planted.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted println in prayer NOT caught"; exit 1; fi
  rm "$tmp/app/src/main/java/com/hobbies/tracker/prayer/Planted.kt"
  mkdir -p "$tmp/app/src/main/java/com/hobbies/tracker/widget"
  echo 'fun z() = heroCosmetic()' > "$tmp/app/src/main/java/com/hobbies/tracker/widget/Leak4.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted heroCosmetic() in widget NOT caught"; exit 1; fi
  rm "$tmp/app/src/main/java/com/hobbies/tracker/widget/Leak4.kt"
  # P4-16: the fitness package follows the same rules.
  echo 'import com.hobbies.tracker.fitness.FitnessView' > "$tmp/app/src/main/java/com/hobbies/tracker/widget/Leak5.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted fitness import in widget NOT caught"; exit 1; fi
  rm "$tmp/app/src/main/java/com/hobbies/tracker/widget/Leak5.kt"
  echo 'fun v() { android.util.Log.d("a", "b") }' > "$tmp/app/src/main/java/com/hobbies/tracker/fitness/Planted.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted Log in fitness NOT caught"; exit 1; fi
  rm "$tmp/app/src/main/java/com/hobbies/tracker/fitness/Planted.kt"
  echo 'fun w() { android.util.Log.d("a", "b") }' >> "$tmp/app/src/main/java/com/hobbies/tracker/ui/screens/Habits.kt"
  if check "$tmp" >/dev/null; then echo "self-test: planted Log in Habits.kt NOT caught"; exit 1; fi
  echo "self-test ok"; exit 0
fi
check "$here" && echo "private box and habit boundary ok"

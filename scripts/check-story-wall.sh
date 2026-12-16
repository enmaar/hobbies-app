#!/usr/bin/env bash
# P5-01 (D170): the spoiler wall. Code outside the story package reads the story only through Story.visibleStory /
# Story.prologue (and the backup through Story.readForBackup / replaceForRestore). Kotlin `internal` doesn't stop other
# packages of the same app module, so this plain-text check fails the build when another file names the story's
# database, DAO, rows, store or its write function. Runs without an Android SDK.
#   scripts/check-story-wall.sh              checks app/src (main, debug, release)
#   scripts/check-story-wall.sh --self-test  a planted bad file must fail, the real tree must pass
set -u
here=$(cd "$(dirname "$0")/.." && pwd)
pattern='\b(StoryDao|StoryDatabase|StoryRow|StoryMetaRow|StoryRows|RoomStoryStore|StoryStore)\b|\bStory\.update\b'
# The whole canon (locked parts too) only for the Hobbies backup and restore.
canon='\bStory\.(readForBackup|replaceForRestore)\b|\bstoryOf\(|\bStoryBackup\b'
check() {
  local root=$1 bad=0
  [ -d "$root" ] || { echo "$root: missing"; return 1; }
  while IFS= read -r f; do
    case "$f" in */com/hobbies/tracker/story/*) continue ;; esac
    # Hobbies Test's own story hook may drive the rules (debug build only, never in the real app).
    case "$f" in */src/debug/*/P501Hooks.kt) continue ;; esac
    if grep -nE "$pattern" "$f" | grep -vE '^[0-9]+:[[:space:]]*(//|\*)'; then echo "  -> $f reads the story past the spoiler wall"; bad=1; fi
    # P6-01a turn 2: the stored engine's counts (prepared/planned) only for Hobbies Test's own engine hook.
    case "$f" in */src/debug/*/P601aHooks.kt) ;; *)
      if grep -nE '\bStory\.engineReport\b' "$f" | grep -vE '^[0-9]+:[[:space:]]*(//|\*)'; then echo "  -> $f reads the engine's locked counts"; bad=1; fi ;; esac
    case "$f" in */com/hobbies/tracker/backup/BackupFormat.kt|*/com/hobbies/tracker/backup/RestoreEngine.kt|*/com/hobbies/tracker/backup/Backups.kt) continue ;; esac
    if grep -nE "$canon" "$f" | grep -vE '^[0-9]+:[[:space:]]*(//|\*)'; then echo "  -> $f reads the whole canon outside the backup"; bad=1; fi
  done < <(find "$root" -name '*.kt' -path '*/src/main/*' -o -name '*.kt' -path '*/src/debug/*' -o -name '*.kt' -path '*/src/release/*')
  return $bad
}
if [ "${1:-}" = "--self-test" ]; then
  t=$(mktemp -d); mkdir -p "$t/app/src/main/java/com/hobbies/tracker/ui"
  echo 'val x = com.hobbies.tracker.story.StoryDatabase.build(c)' > "$t/app/src/main/java/com/hobbies/tracker/ui/Leak.kt"
  if check "$t/app/src" > /dev/null; then echo "SELF-TEST FAILED: a planted DAO use was not caught"; rm -rf "$t"; exit 1; fi
  echo 'val x = com.hobbies.tracker.story.Story.readForBackup(c)' > "$t/app/src/main/java/com/hobbies/tracker/ui/Leak.kt"
  if check "$t/app/src" > /dev/null; then echo "SELF-TEST FAILED: a planted whole-canon read was not caught"; rm -rf "$t"; exit 1; fi
  rm -rf "$t"; echo "self-test ok"; exit 0
fi
check "$here/app/src" && echo "story wall ok"

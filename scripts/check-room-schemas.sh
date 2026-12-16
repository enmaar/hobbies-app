#!/usr/bin/env bash
# Room writes the schema of every database version to app/schemas. If it changed or is missing after a build,
# the new file must be committed (and a migration added) so old data can always be upgraded safely.
# (Moved from smoke.yml's "Database schema is saved in the repo" step, unchanged, 2026-12-16; runs after the debug APK.)
changed=$(git status --porcelain --untracked-files=all app/schemas)
if [ -n "$changed" ]; then
  echo "Room schema changed or missing. Commit these files and add a migration if the version went up:"
  echo "$changed"
  for f in $(git ls-files -o -m --exclude-standard app/schemas); do echo "===== $f"; echo "gzip+base64: $(gzip -9c "$f" | base64 -w0)"; done
  exit 1
fi
echo "Room schemas: all committed and unchanged."

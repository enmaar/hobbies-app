#!/usr/bin/env bash
# B04b hero read-back tooling (D505-D509): a THROWAWAY local Supabase stack for the release rehearsal.
#
#   bash scripts/supabase-stack.sh start <env-file>   start a fresh local stack, write its local addresses + local keys to <env-file>
#   bash scripts/supabase-stack.sh stop               stop it and delete its data
#
# What runs: the Supabase CLI (pinned below) starts the real Supabase Postgres image, GoTrue (sign-in, real JWTs),
# PostgREST and the Kong gateway on this machine only (127.0.0.1). Its project folder is a NEW empty temporary folder:
# no migrations are applied here (the rehearsal test applies them itself, in release order), and it is never linked to a
# hosted project. The keys it prints are the CLI's fixed local demo keys; they only open this throwaway stack, and they are
# written to <env-file> (mode 600) and never printed. Made-up users and saves only (StackRehearsalTest). Never point the
# rehearsal at the live project.
set -euo pipefail

CLI_VERSION="3.6.0"
# Containers the rehearsal does not use (no picture storage, studio, mail, edge functions, logs or realtime).
EXCLUDE="studio,imgproxy,storage-api,logflare,vector,supavisor,mailpit,edge-runtime,postgres-meta,realtime"
STATE="${HOBBIES_STACK_DIR:-${RUNNER_TEMP:-/tmp}/hobbies-stack}"
# Only ever delete a folder this script owns.
case "$STATE" in */hobbies-stack) ;; *) echo "Refusing: HOBBIES_STACK_DIR must end in /hobbies-stack" >&2; exit 2 ;; esac

# Never let a hosted-project login or link reach the CLI.
clean() { env -u SUPABASE_ACCESS_TOKEN -u SUPABASE_DB_PASSWORD -u SUPABASE_PROJECT_ID -u SUPABASE_PROJECT_REF \
  npx --yes "supabase@${CLI_VERSION}" "$@"; }
cli() { clean --workdir "$STATE" --agent no "$@"; }

case "${1:-}" in
  start)
    out="${2:?usage: supabase-stack.sh start <env-file>}"
    rm -rf "$STATE" && mkdir -p "$STATE"
    (cd "$STATE" && clean init --agent no >/dev/null)
    cli start -x "$EXCLUDE" > "$STATE/start.log" 2>&1 || { tail -n 40 "$STATE/start.log" | grep -v -i -E 'key|secret|jwt' >&2; exit 1; }
    umask 077
    # The status (it holds the local keys) goes through a pipe, never a command line or the log.
    cli status -o json 2>/dev/null | node -e '
      const s = JSON.parse(require("fs").readFileSync(0, "utf8"));
      const api = new URL(s.API_URL), db = new URL(s.DB_URL);
      const local = (h) => h === "127.0.0.1" || h === "localhost";
      if (!local(api.hostname) || !local(db.hostname)) { console.error("Refusing: the stack is not local"); process.exit(1); }
      const jdbc = `jdbc:postgresql://${db.hostname}:${db.port}${db.pathname}?user=${decodeURIComponent(db.username)}&password=${decodeURIComponent(db.password)}`;
      const lines = [`HOBBIES_STACK_API=${s.API_URL}`, `HOBBIES_STACK_ANON=${s.ANON_KEY}`, `HOBBIES_STACK_SERVICE=${s.SERVICE_ROLE_KEY}`, `HOBBIES_STACK_DB=${jdbc}`];
      require("fs").writeFileSync(process.argv[1], lines.join("\n") + "\n", { mode: 0o600 });
    ' "$out"
    echo "Throwaway local Supabase stack is up (addresses and local keys in $out; not printed)."
    ;;
  stop)
    [ -d "$STATE" ] && cli stop --no-backup >/dev/null 2>&1 || true
    rm -rf "$STATE"
    echo "Throwaway local Supabase stack stopped and deleted."
    ;;
  *) echo "usage: supabase-stack.sh start <env-file> | stop" >&2; exit 2 ;;
esac

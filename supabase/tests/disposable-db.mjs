// P4-02 closeout F04: POSITIVE proof that a test talks to an approved disposable database, not only "not the live host".
// All of these must hold, or the test refuses before it connects anywhere else or starts the test server:
//  1. an explicit opt-in:   HOBBIES_DISPOSABLE_DB=1 (set only by the CI step and by hand for a local throwaway server);
//  2. a local server only:  PGHOST is localhost / 127.0.0.1 / ::1 or a Unix socket path (CI: the postgres:16 service);
//  3. the server itself:    the login is a superuser (a hosted Supabase project never grants that) and the server has
//                           none of Supabase's own schemas (auth, storage, realtime, supabase_functions, extensions, vault).
// Synthetic data only; a refusal names every failed condition.
export const LOCAL_HOSTS = new Set(["localhost", "127.0.0.1", "::1"]);
export const SUPABASE_SCHEMAS = ["auth", "storage", "realtime", "supabase_functions", "extensions", "vault"];

/** Reasons the environment is not an approved disposable database (empty = fine). Pure, unit-tested. */
export function envProblems(env) {
  const out = [];
  if (env.HOBBIES_DISPOSABLE_DB !== "1") out.push("HOBBIES_DISPOSABLE_DB=1 is not set (explicit opt-in required)");
  const host = String(env.PGHOST ?? "localhost");
  if (!(LOCAL_HOSTS.has(host) || host.startsWith("/"))) out.push(`PGHOST '${host}' is not a local throwaway server`);
  return out;
}

/** Reasons the connected server is not disposable (empty = fine). Pure, unit-tested. */
export function serverProblems(facts) {
  const out = [];
  if (facts.superuser !== true) out.push("the login is not a superuser (a disposable local server is expected)");
  const found = (facts.schemas ?? []).filter((s) => SUPABASE_SCHEMAS.includes(s));
  if (found.length) out.push(`the server has Supabase schemas (${found.join(", ")})`);
  return out;
}

/** Checks both, connecting once with [pg] to the server's "postgres" database. Throws with every reason on refusal. */
export async function assertDisposable(pg, env = process.env) {
  const e = envProblems(env);
  if (e.length) throw new Error("Refusing (not an approved disposable database): " + e.join("; "));
  const c = new pg.Client({ host: env.PGHOST ?? "localhost", port: +(env.PGPORT ?? 5432), user: env.PGUSER ?? "postgres", password: env.PGPASSWORD, database: "postgres" });
  await c.connect();
  try {
    const su = await c.query("select rolsuper from pg_roles where rolname = current_user");
    const sc = await c.query("select nspname from pg_namespace");
    const s = serverProblems({ superuser: su.rows[0]?.rolsuper === true, schemas: sc.rows.map((r) => r.nspname) });
    if (s.length) throw new Error("Refusing (not an approved disposable database): " + s.join("; "));
  } finally { await c.end(); }
}

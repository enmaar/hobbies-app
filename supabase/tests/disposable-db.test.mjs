// P4-02 closeout F04: the disposable-database check refuses everything that is not positively a local throwaway server.
// Failing-first: the old guard (a hosted-name blacklist only) let each of the refused cases below through.
import assert from "node:assert/strict";
import { envProblems, serverProblems } from "./disposable-db.mjs";

const oldBlacklistAllows = (env) => !/supabase\.(co|com)/.test(String(env.PGHOST ?? ""));
const ok = { HOBBIES_DISPOSABLE_DB: "1", PGHOST: "localhost" };
const refused = [
  { HOBBIES_DISPOSABLE_DB: undefined, PGHOST: "localhost" },        // no opt-in
  { HOBBIES_DISPOSABLE_DB: "yes", PGHOST: "localhost" },            // not exactly "1"
  { HOBBIES_DISPOSABLE_DB: "1", PGHOST: "db.example.org" },         // a remote server
  { HOBBIES_DISPOSABLE_DB: "1", PGHOST: "aws-0-eu.pooler.supabase.com" },
  { HOBBIES_DISPOSABLE_DB: "1", PGHOST: "10.0.0.5" },               // another machine on the network
];
let n = 0;
for (const env of refused) {
  assert.ok(envProblems(env).length > 0, "refused: " + JSON.stringify(env)); n++;
}
assert.ok(refused.filter(oldBlacklistAllows).length >= 4, "failing-first: the old blacklist let these through");
for (const env of [ok, { ...ok, PGHOST: "127.0.0.1" }, { ...ok, PGHOST: "::1" }, { ...ok, PGHOST: "/var/run/postgresql" }]) {
  assert.deepEqual(envProblems(env), [], "allowed: " + JSON.stringify(env)); n++;
}
assert.deepEqual(serverProblems({ superuser: true, schemas: ["public", "pg_catalog", "information_schema"] }), []); n++;
assert.ok(serverProblems({ superuser: false, schemas: ["public"] }).length === 1); n++;
assert.ok(serverProblems({ superuser: true, schemas: ["public", "auth", "storage"] }).length === 1); n++;
assert.ok(serverProblems({}).length === 1); n++;
console.log(`PASS: disposable-database check, ${n} cases (failing-first: the old blacklist allowed ${refused.filter(oldBlacklistAllows).length} of ${refused.length} refused cases)`);

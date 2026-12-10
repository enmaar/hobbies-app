// P4-09b: the lab runner itself (install / selfcheck / export) against a local throwaway database in REAL mode,
// its refusal of any real provider, and that it never prints connection details or passwords.
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { test, run, eq, ok, rejects, pg } from "./harness.mjs";
import { assertDisposable } from "../../supabase/tests/disposable-db.mjs";
import { main, say, throwawaySecret } from "../run.mjs";
import { verifyExport } from "../verify.mjs";

const DB = "fin_runner";
const GW = "Gw" + "x".repeat(30), RC = "Rc" + "y".repeat(30);

test("runner: install (real mode) -> selfcheck -> export, nothing sensitive printed", async () => {
  await assertDisposable(pg);
  const root = new pg.Client({ host: "localhost", user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD, database: "postgres" });
  await root.connect();
  await root.query(`drop database if exists ${DB} with (force)`);
  await root.query(`create database ${DB}`);
  await root.end();
  Object.assign(process.env, {
    FIN_NEON_OWNER_URL: `postgres://${process.env.PGUSER ?? "postgres"}:${encodeURIComponent(process.env.PGPASSWORD ?? "")}@localhost:5432/${DB}`,
    FIN_DB_HOST: "localhost", FIN_DB_NAME: DB, FIN_EXPORT_FILE: "/tmp/fin-runner-export.jsonl",
  });
  // install needs no login secrets at all (lab-admin no longer gets them): it sets throwaway first logins.
  delete process.env.FIN_GATEWAY_PASSWORD; delete process.env.FIN_RECONCILER_PASSWORD;
  const su = new pg.Client({ host: "localhost", user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD, database: DB });
  const out = [];
  const log = console.log;
  console.log = (...a) => { out.push(a.join(" ")); log(...a); };
  let firstLogins;
  try {
    await main(["install"]);
    // What Neon now holds: a SCRAM verifier of a throwaway secret nobody knows, for each login role.
    await su.connect();
    firstLogins = (await su.query("select rolname, rolcanlogin, rolpassword from pg_authid where rolname in ('fin_gateway','fin_reconciler') order by 1")).rows;
    // The owner's "Reset" on Neon's Roles page (emulated here; Neon applies it as a verifier, never as statement text).
    await su.query(`alter role fin_gateway password '${GW}'`);
    await su.query(`alter role fin_reconciler password '${RC}'`);
    Object.assign(process.env, { FIN_GATEWAY_PASSWORD: GW, FIN_RECONCILER_PASSWORD: RC });
    await main(["selfcheck"]);
    await main(["export"]);
  } finally { console.log = log; }
  const text = out.join("\n");
  ok(/installed: real journal/.test(text), "installed");
  ok(/next: on Neon's Roles page press Reset for fin_gateway and for fin_reconciler/.test(text), "install names the owner's next step");
  eq(firstLogins.length, 2, "both login roles exist");
  for (const r of firstLogins) {
    ok(r.rolcanlogin, r.rolname + " can log in");
    ok(/^SCRAM-SHA-256\$/.test(r.rolpassword ?? ""), r.rolname + " has a first login (stored as a verifier)");
  }
  ok(firstLogins[0].rolpassword !== firstLogins[1].rolpassword, "two different throwaway logins");
  ok(/refused as expected: direct insert/.test(text), "probes");
  ok(/paid calls made: 0/.test(text), "zero paid calls");
  ok(!text.includes(GW) && !text.includes(RC) && !/postgres:\/\//.test(text), "no secret printed");
  ok(/mode: real; accounts: \d+; all within limits: yes; any account frozen: no/.test(text), "flags line");
  ok(!/EUR|ceiling|committed|\d+\.\d\d/.test(text), "no amounts or balances in the public log");
  ok(/head=[0-9a-f]{64}/.test(text), "full head hash printed");
  try {
    eq((await su.query("select count(*)::int n from pg_roles where rolname = 'fin_login_probe'")).rows[0].n, 0, "the probe role is gone");
    // Where the server checks passwords (CI: scram over TCP), a wrong password is refused.
    const bad = new pg.Client({ host: "localhost", user: "fin_gateway", password: "wrong-" + GW, database: DB });
    let refused = false;
    try { await bad.connect(); await bad.end(); } catch { refused = true; }
    const hba = (await su.query("select count(*)::int n from pg_hba_file_rules where auth_method = 'trust' and type = 'host'")).rows[0].n;
    if (hba === 0) ok(refused, "wrong password refused");
    else console.log("  (this local server trusts TCP logins, so the wrong-password check runs only in CI)");
  } finally { await su.end(); }
  const rows = readFileSync("/tmp/fin-runner-export.jsonl", "utf8").trim().split("\n").map((l) => JSON.parse(l));
  eq(verifyExport(rows).ok, true, "export verifies");
  eq(rows.length, 3, "genesis rows only (selfcheck moved no money)");
  await rejects(main(["install"]), /already exists/, "never installs twice");
});

test("runner: install as a non-superuser database owner, like Neon's neondb_owner (lab run 2)", async () => {
  await assertDisposable(pg);
  const NS = "fin_runner_ns", WHO = "fin_like_neon";
  const root = new pg.Client({ host: "localhost", user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD, database: "postgres" });
  await root.connect();
  try {
    await root.query(`drop database if exists ${NS} with (force)`);
    await root.query(`do $$ begin if exists (select 1 from pg_roles where rolname = '${WHO}') then drop owned by ${WHO}; drop role ${WHO}; end if; end $$`);
    // Neon's owner: LOGIN + CREATEROLE, not a superuser. On a fresh Neon database it creates the fin_* roles itself and so
    // holds ADMIN on them; here they may already exist from other tests, so give it exactly that.
    const pw = throwawaySecret(); // CI's postgres checks passwords over TCP (scram); this local one may trust
    await root.query(`create role ${WHO} login createrole password '${pw}'`);
    await root.query(`create database ${NS} owner ${WHO}`);
    for (const r of ["fin_owner", "fin_owner_admin", "fin_gateway", "fin_reconciler", "fin_reader"]) {
      await root.query(`do $$ begin if not exists (select 1 from pg_roles where rolname = '${r}') then create role ${r} nologin; end if; end $$`);
      await root.query(`grant ${r} to ${WHO} with admin true, inherit false, set false`);
    }
    eq((await root.query(`select rolsuper from pg_roles where rolname = '${WHO}'`)).rows[0].rolsuper, false, "installer is not a superuser");
    const saved = process.env.FIN_NEON_OWNER_URL;
    process.env.FIN_NEON_OWNER_URL = `postgres://${WHO}:${encodeURIComponent(pw)}@localhost:5432/${NS}`;
    const out = []; const log = console.log; console.log = (...a) => { out.push(a.join(" ")); log(...a); };
    try { await main(["install"]); } finally { console.log = log; process.env.FIN_NEON_OWNER_URL = saved; }
    ok(/installed: real journal, genesis written, chain ok=true seq=3/.test(out.join("\n")), "install completes, chain checked, as a non-superuser");
    ok(/next: on Neon's Roles page/.test(out.join("\n")), "owner's next step printed");
  } finally {
    await root.query(`drop database if exists ${NS} with (force)`);
    await root.query(`do $$ begin if exists (select 1 from pg_roles where rolname = '${WHO}') then drop owned by ${WHO}; drop role ${WHO}; end if; end $$`).catch(() => {});
    await root.end();
  }
});

test("runner: refuses any provider other than the mock (no real adapter exists)", async () => {
  await rejects(main(["selfcheck", "--provider=openai"]), /no real provider adapter/, "real provider");
  await rejects(main(["send"]), /usage/, "unknown command");
});

test("runner: throwaway first logins are random, strong and safe to quote", async () => {
  const a = throwawaySecret(), b = throwawaySecret();
  ok(a !== b, "different every time");
  for (const x of [a, b]) {
    ok(/^[A-Za-z0-9_-]{43}$/.test(x), "only letters, digits, _ and - (no quote can break the SQL)");
    ok(x.startsWith("Tq7"), "fixed prefix gives upper, lower and digit for Neon's strength check");
  }
});

test("runner: say() withholds lines with connection strings, hosts or passwords", async () => {
  process.env.FIN_GATEWAY_PASSWORD = GW; // a known secret value is withheld wherever it appears
  const out = []; const log = console.log; console.log = (s) => out.push(s);
  try {
    say("postgres://u:p@h/db"); say("x " + GW); say("ep-cool.neon.tech"); say("all good"); say("the password is hunter2");
    say("missing FIN_GATEWAY_PASSWORD (set it in the GitHub environment)");
  } finally { console.log = log; }
  eq(out.filter((l) => /withheld/.test(l)).length, 4, "four withheld");
  eq(out[3], "all good", "normal line printed");
  eq(out[5], "missing FIN_GATEWAY_PASSWORD (set it in the GitHub environment)", "a secret's NAME is shown (review round 2, B-F4)");
});

await run("runner");

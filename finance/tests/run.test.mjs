// P4-09b: the lab runner itself (install / selfcheck / export) against a local throwaway database in REAL mode,
// its refusal of any real provider, and that it never prints connection details or passwords.
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { test, run, eq, ok, rejects, pg } from "./harness.mjs";
import { assertDisposable } from "../../supabase/tests/disposable-db.mjs";
import { main, say, scramVerifier } from "../run.mjs";
import { pbkdf2Sync, createHmac } from "node:crypto";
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
    FIN_DB_HOST: "localhost", FIN_DB_NAME: DB, FIN_GATEWAY_PASSWORD: GW, FIN_RECONCILER_PASSWORD: RC, FIN_EXPORT_FILE: "/tmp/fin-runner-export.jsonl",
  });
  const out = [];
  const log = console.log;
  console.log = (...a) => { out.push(a.join(" ")); log(...a); };
  try {
    await main(["install"]);
    await main(["selfcheck"]);
    await main(["export"]);
  } finally { console.log = log; }
  const text = out.join("\n");
  ok(/installed: real journal/.test(text), "installed");
  ok(/refused as expected: direct insert/.test(text), "probes");
  ok(/paid calls made: 0/.test(text), "zero paid calls");
  ok(!text.includes(GW) && !text.includes(RC) && !/postgres:\/\//.test(text), "no secret printed");
  ok(/mode: real; accounts: \d+; all within limits: yes; any account frozen: no/.test(text), "flags line");
  ok(!/EUR|ceiling|committed|\d+\.\d\d/.test(text), "no amounts or balances in the public log");
  ok(/head=[0-9a-f]{64}/.test(text), "full head hash printed");
  // The server holds only a SCRAM verifier made from our password (the password itself was never sent).
  const su = new pg.Client({ host: "localhost", user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD, database: DB });
  await su.connect();
  try {
    for (const [role, pw] of [["fin_gateway", GW], ["fin_reconciler", RC]]) {
      const stored = (await su.query("select rolpassword p from pg_authid where rolname = $1", [role])).rows[0].p;
      const m = /^SCRAM-SHA-256\$(\d+):([^$]+)\$([^:]+):(.+)$/.exec(stored);
      ok(m, role + " stores a SCRAM verifier");
      const salted = pbkdf2Sync(Buffer.from(pw), Buffer.from(m[2], "base64"), +m[1], 32, "sha256");
      eq(createHmac("sha256", salted).update("Server Key").digest("base64"), m[4], role + " verifier matches its password");
    }
    eq((await su.query("select count(*)::int n from pg_roles where rolname = 'fin_scram_probe'")).rows[0].n, 0, "the SCRAM probe role is gone");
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

test("runner: refuses any provider other than the mock (no real adapter exists)", async () => {
  await rejects(main(["selfcheck", "--provider=openai"]), /no real provider adapter/, "real provider");
  await rejects(main(["send"]), /usage/, "unknown command");
});

test("runner: SCRAM verifier matches the RFC 7677 test vector", async () => {
  // RFC 7677 §3: password "pencil", salt W22ZaJ0SNY7soEsUEjb6gQ==, 4096 iterations.
  const v = scramVerifier("pencil", Buffer.from("W22ZaJ0SNY7soEsUEjb6gQ==", "base64"), 4096);
  const serverKey = Buffer.from(v.split(":").pop(), "base64");
  const nonce = "rOprNGfwEbeRWgbNEkqO%hvYDpWUa2RaTCAfuxFIlj)hNlF$k0";
  const authMessage = `n=user,r=rOprNGfwEbeRWgbNEkqO,r=${nonce},s=W22ZaJ0SNY7soEsUEjb6gQ==,i=4096,c=biws,r=${nonce}`;
  eq(createHmac("sha256", serverKey).update(authMessage).digest("base64"), "6rriTRBi23WpRR/wtup+mMhUZUn/dB5nLTJRsjl95G4=", "server signature");
});

test("runner: say() withholds lines with connection strings, hosts or passwords", async () => {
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

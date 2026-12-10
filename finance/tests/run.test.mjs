// P4-09b: the lab runner itself (install / selfcheck / export) against a local throwaway database in REAL mode,
// its refusal of any real provider, and that it never prints connection details or passwords.
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { test, run, eq, ok, rejects, pg } from "./harness.mjs";
import { assertDisposable } from "../../supabase/tests/disposable-db.mjs";
import { main, say } from "../run.mjs";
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
  const rows = readFileSync("/tmp/fin-runner-export.jsonl", "utf8").trim().split("\n").map((l) => JSON.parse(l));
  eq(verifyExport(rows).ok, true, "export verifies");
  eq(rows.length, 3, "genesis rows only (selfcheck moved no money)");
  await rejects(main(["install"]), /already exists/, "never installs twice");
});

test("runner: refuses any provider other than the mock (no real adapter exists)", async () => {
  await rejects(main(["selfcheck", "--provider=openai"]), /no real provider adapter/, "real provider");
  await rejects(main(["send"]), /usage/, "unknown command");
});

test("runner: say() withholds lines with connection strings, hosts or passwords", async () => {
  const out = []; const log = console.log; console.log = (s) => out.push(s);
  try { say("postgres://u:p@h/db"); say("x " + GW); say("ep-cool.neon.tech"); say("all good"); } finally { console.log = log; }
  eq(out.filter((l) => /withheld/.test(l)).length, 3, "three withheld");
  eq(out[3], "all good", "normal line printed");
});

await run("runner");

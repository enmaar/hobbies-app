// P4-09b test harness: each test file gets its own fresh database on an APPROVED DISPOSABLE Postgres
// (supabase/tests/disposable-db.mjs: opt-in HOBBIES_DISPOSABLE_DB=1, local host, superuser, no Supabase schemas).
// Synthetic data only. Never the live Supabase project, never Neon.
import { createRequire } from "node:module";
import { assertDisposable } from "../../supabase/tests/disposable-db.mjs";
import { install, loginRolesAt } from "../install.mjs";

const require = createRequire(import.meta.url);
export const pg = require("pg");

const base = () => ({ host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432) });
const ROLE_PW = (r) => "throwaway-" + r;

export async function freshJournal(name, { testMode = true, genesis = true, preP413ForUpgradeTest = false, preP5ForUpgradeTest = false, preP5bForUpgradeTest = false } = {}) {
  await assertDisposable(pg);
  const root = new pg.Client({ ...base(), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD, database: "postgres" });
  await root.connect();
  await root.query(`drop database if exists ${name} with (force)`);
  await root.query(`create database ${name}`);
  await root.end();
  const su = await connect(name, process.env.PGUSER ?? "postgres", process.env.PGPASSWORD);
  try { await install(su, { testMode, preP413ForUpgradeTest, preP5ForUpgradeTest, preP5bForUpgradeTest }); } catch (e) { await su.end().catch(() => {}); throw e; }
  for (const r of loginRolesAt(preP413ForUpgradeTest ? "pre" : preP5ForUpgradeTest ? "p413" : preP5bForUpgradeTest ? "p5pic" : "post")) {
    await su.query(`alter role ${r} login password '${ROLE_PW(r)}'`);
  }
  const clients = [];
  const as = async (role) => { const c = await connect(name, role, ROLE_PW(role)); clients.push(c); return c; };
  const admin = await as("fin_owner_admin");
  if (genesis) await admin.query("select fin.genesis()");
  return { name, su, admin, as, clients, async close() { for (const c of clients) await c.end().catch(() => {}); await su.end().catch(() => {}); } };
}

export async function connect(database, user, password) {
  const c = new pg.Client({ ...base(), user, password, database });
  await c.connect();
  return c;
}

// ---- tiny test runner (prints every result; exit code 1 on any failure; no test is ever skipped) ----
const tests = [];
export function test(name, fn) { tests.push({ name, fn }); }
export async function run(file) {
  // Zero real outbound calls: any real network fetch during the tests fails the run.
  let realCalls = 0;
  globalThis.fetch = async () => { realCalls++; throw new Error("real network call attempted in a P4-09b test"); };
  let failed = 0;
  for (const t of tests) {
    try { await t.fn(); console.log("PASS", file, "-", t.name); }
    catch (e) { failed++; console.log("FAIL", file, "-", t.name, "\n   ", e.stack?.split("\n").slice(0, 4).join("\n    ")); }
  }
  if (realCalls) { failed++; console.log("FAIL", file, "- real outbound calls:", realCalls); }
  console.log(`${file}: ${tests.length - failed} passed, ${failed} failed (executed ${tests.length})`);
  process.exitCode = failed ? 1 : 0;
}

export function eq(a, b, msg) { if (a !== b) throw new Error(`${msg}: expected ${JSON.stringify(b)}, got ${JSON.stringify(a)}`); }
export function ok(v, msg) { if (!v) throw new Error(msg); }
export async function rejects(p, re, msg) {
  try { await p; } catch (e) { if (re && !re.test(e.message)) throw new Error(`${msg}: wrong error "${e.message}"`); return e; }
  throw new Error(`${msg}: was accepted`);
}

// ---- common fixtures ----
export const DIMS = [{ name: "output_image", price: "0.04", max: "1" }, { name: "input_tokens", price: "0.000005", max: "1000" }];
export const today = () => new Date().toISOString().slice(0, 10);

/** An owner approval on LAB (or another account) with sensible limits. */
export async function approve(admin, { account = "INITIAL/LAB", amount = 3800, maxRequest = 500, maxRequests = 100, maxAttempts = 3,
  from = "-1 day", until = "+30 days", categories = ["lab_image", "manual"], provider = "mock-provider", model = "mock-image-1", standing = false } = {}) {
  const r = await admin.query(
    `select fin.approve($1, $2, $3, $4, $5, $6, $7, $8, now() + $9::interval, now() + $10::interval, 'test words', 'test fixture', $11) as id`,
    [account, amount, provider, model, categories, maxRequest, maxRequests, maxAttempts, from.replace("+", ""), until.replace("+", ""), standing]);
  return r.rows[0].id;
}

let keyN = 0;
export async function intent(gw, approval, { key, dims = DIMS, fee = 0, fx = "1.1600", fxDate = today(), category = "lab_image",
  provider = "mock-provider", model = "mock-image-1" } = {}) {
  const k = key ?? `lab_image:target${++keyN}:hd#1`;
  const r = await gw.query("select fin.create_intent($1, $2, $3, $4, $5, 'q-2026-12', $6, $7, $8, $9, $10, 'synthetic', null) as id",
    [k, approval, category, provider, model, fxDate, JSON.stringify(dims), fee, fx, fxDate]);
  return r.rows[0].id;
}

export async function balance(db, account) {
  const r = (await db.query("select * from fin.v_balance where account = $1", [account])).rows[0];
  return r && { ceiling: Number(r.ceiling_cents), committed: Number(r.committed_cents), reserved: Number(r.reserved_cents), held: Number(r.held_cents), frozen: r.frozen };
}
export async function attemptState(db, id) { return (await db.query("select state from fin.v_attempt where id = $1", [id])).rows[0]?.state; }
export async function head(db) { return (await db.query("select fin.verify_chain() v")).rows[0].v; }

// P7-06 C4 (plan §3.4, §3.5, §5 AC 17; D768, D769), SYNTHETIC ONLY: Claude's hero tools (the REAL connector,
// supabase/functions/hobbies-mcp/index.ts) on a REAL, ISOLATED PostgreSQL with made-up users and the phone's golden
// display rows (test-fixtures/p7-06/). It applies every migration and the UNDEPLOYED P7-04b drafts (deploy-later/, as
// p704b-db.test.mjs does), so the display rows are written the way the phone writes them (hobbies_write as the hero
// writer) and the connector's verdict can be compared with the draft server read hobbies_hero_read. Never the live
// project (rule 8): it creates and drops its own database. Checks:
//   - every state (fresh, today of another day, today not fresh, hero newer than the view, no hero) gives the same
//     freshness as hobbies_hero_read on the same rows; outputs stay inside each tool's written allow-list;
//   - cross-profile: another login's connector reads nothing of this hero, and a signed-in user can't select another
//     profile's display rows (row-level security);
//   - read only: no tool writes (no hobbies_write call, the rpg rows byte-identical).
//   PGHOST/PGPORT/PGUSER/PGPASSWORD  a throwaway server (CI: the postgres:16 service).  HOBBIES_DISPOSABLE_DB=1 required.
//   node supabase/tests/p706c4-db.test.mjs
import pg from "pg";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { createHash, randomUUID } from "node:crypto";
import { assertDisposable } from "./disposable-db.mjs";
import { gameDay } from "../../web/dayrules.js";

if (/supabase\.(co|com)/.test(String(process.env.PGHOST ?? ""))) throw new Error("Refusing: throwaway database only");
await assertDisposable(pg);

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_p706c4_test_${process.pid}`;
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };

let passed = 0, failed = 0;
async function check(name, fn) {
  try { await fn(); passed++; console.log(`PASS ${name}`); }
  catch (e) { failed++; console.log(`FAIL ${name}\n  ${e.stack}`); }
}
function eq(a, b, msg) { if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`${msg ?? "not equal"}: ${JSON.stringify(a)} !== ${JSON.stringify(b)}`); }
function ok(c, msg) { if (!c) throw new Error(msg ?? "expected true"); }

const admin = new pg.Client({ ...base, database: "postgres" });
await admin.connect();
await admin.query(`drop database if exists ${DB}`);
await admin.query(`create database ${DB}`);
const pool = new pg.Pool({ ...base, database: DB, max: 8 });
const sql = (f) => readFileSync(join(root, f), "utf8");
const su = (q, p) => pool.query(q, p);
await su(sql("tests/supabase-shim.sql"));
for (const f of readdirSync(join(root, "migrations")).filter((f) => f.endsWith(".sql")).sort()) await su(sql(`migrations/${f}`));
for (const f of ["deploy-later/20261217120000_p704b_hero_guards.sql", "deploy-later/20261217120100_p704b_wire2.sql"]) await su(sql(f));

async function asRole(claims, role, fn) {
  const c = await pool.connect();
  await c.query("begin");
  await c.query(`set local role ${role}`);
  await c.query("select set_config('request.jwt.claims', $1, true)", [JSON.stringify(claims)]);
  try { const r = await fn(c); await c.query("commit"); c.release(); return r; }
  catch (e) { await c.query("rollback").catch(() => {}); c.release(); throw e; }
}
const as = (user, fn) => asRole({ sub: user, role: "authenticated" }, "authenticated", fn);
const asService = (fn) => asRole({ role: "service_role" }, "service_role", fn);
const callFn = (c, name, args) => c.query(`select public.${name}(${Object.keys(args).map((k, i) => `${k} => $${i + 1}`).join(", ")}) as r`,
  Object.values(args).map((v) => (v !== null && typeof v === "object" ? JSON.stringify(v) : v))).then((x) => x.rows[0].r);
const call = (u, name, args = {}) => as(u, (c) => callFn(c, name, args));
async function newUser() { const u = randomUUID(); await su("insert into auth.users(id,email) values ($1,$2)", [u, `${u}@test.invalid`]); return u; }
const head = (u) => call(u, "hobbies_head");
const rpgText = async (u) => (await su("select id, data::text t, rev from public.records where user_id = $1 and kind = 'rpg' order by id", [u])).rows;
async function phone(u, writes) {
  const h = await head(u);
  return call(u, "hobbies_write", { p_writes: writes, p_atomic: true, p_epoch: h.epoch, p_device: "phoneA", p_source: "phone", p_hero_gen: null });
}
const rev = async (u, id) => Number((await su("select rev from public.records where user_id = $1 and kind = 'rpg' and id = $2", [u, id])).rows[0]?.rev ?? 0) || null;
const W = (id, data, baseRev) => ({ kind: "rpg", id, mode: "replace", base_rev: baseRev ?? null, data });

// ------------------------------------------------------------------ the connector, its PostgREST stand-in (service role)
const keys = new Map(); // sha256(secret) -> user
let hobbiesWrites = 0;
let handler = null;
let onRead = null; // { when(query), run() } (F04)
globalThis.Deno = { env: { get: (k) => (k === "SUPABASE_URL" ? "http://db.invalid" : "service-key") }, serve: (h) => { handler = h; } };
const TYPES = { p_writes: "jsonb", p_atomic: "boolean", p_user: "uuid", p_hero_gen: "integer" };
globalThis.fetch = async (url, init = {}) => {
  const u = new URL(url);
  const path = u.pathname.replace("/rest/v1/", "");
  const q = u.searchParams;
  const okR = (body) => new Response(body == null ? "" : JSON.stringify(body), { status: 200 });
  if (path === "claude_keys") return okR(init.method === "PATCH" ? null : (keys.has(q.get("token_hash")?.slice(3)) ? [{ user_id: keys.get(q.get("token_hash").slice(3)) }] : []));
  if (path.startsWith("rpc/")) {
    const fn = path.slice(4); const args = JSON.parse(init.body || "{}");
    if (fn === "hobbies_write") hobbiesWrites++;
    const names = Object.keys(args);
    const r = await asService((c) => c.query(`select public.${fn}(${names.map((n, i) => `${n} => $${i + 1}::${TYPES[n] ?? "text"}`).join(", ")}) as r`,
      names.map((n) => (args[n] !== null && typeof args[n] === "object" ? JSON.stringify(args[n]) : args[n]))));
    return okR(r.rows[0].r);
  }
  if (path !== "records") return new Response("no", { status: 404 });
  // ChatGPT closeout F04: a concurrent profile replacement, run once just before the matching records read is answered.
  if (onRead && onRead.when(q)) { const f = onRead.run; onRead = null; await f(); }
  const where = []; const vals = [];
  for (const [k, v] of q) {
    const m = /^(eq|is)\.(.*)$/.exec(v); if (!m || k === "select") continue;
    if (m[1] === "is") where.push(`${k} is ${m[2] === "false" ? "false" : "true"}`);
    else { vals.push(decodeURIComponent(m[2])); where.push(`${k}::text = $${vals.length}`); }
  }
  const extra = (q.get("select") ?? "").split(",").map((x) => /^([a-z_]+):data->>([A-Za-z]+)$/.exec(x)).filter(Boolean).map((m) => `, data ->> '${m[2]}' as ${m[1]}`).join("");
  const lim = q.get("limit") ? ` limit ${+q.get("limit")} offset ${+(q.get("offset") ?? 0)}` : "";
  const r = await asService((c) => c.query(`select kind, id, data, deleted, rev, updated_at${extra} from public.records ${where.length ? "where " + where.join(" and ") : ""} order by id${lim}`, vals));
  return okR(r.rows.map((x) => ({ ...x, rev: +x.rev })));
};
await import("../functions/hobbies-mcp/index.ts");
const HT = await import("../functions/hobbies-mcp/herotools.ts");
let n = 0;
function connectorFor(user) {
  const secret = `secret-${randomUUID().replaceAll("-", "")}`;
  keys.set(createHash("sha256").update(secret).digest("hex"), user);
  return async (name, args = {}) => {
    const res = await handler(new Request(`http://x/functions/v1/hobbies-mcp/${secret}`, { method: "POST", body: JSON.stringify({ jsonrpc: "2.0", id: ++n, method: "tools/call", params: { name, arguments: args } }) }));
    const out = (await res.json()).result;
    if (out.isError) return { error: out.content[0].text };
    return out.structuredContent ?? out.content?.[0]?.text;
  };
}
const TOOLS = ["get_hero", "get_quests", "get_collection", "get_title_history"];
async function allTools(claude) { const o = {}; for (const t of TOOLS) o[t] = await claude(t); return o; }
function inAllowList(outs) {
  for (const [t, o] of Object.entries(outs)) {
    if (o?.state === "noHero") continue;
    const extra = [...new Set(HT.pathsOf(o))].filter((p) => !HT.OUT[t].includes(p));
    eq(extra, [], `${t} keys outside its allow-list`);
  }
}

// ------------------------------------------------------------------ golden rows, as the phone writes them
const fx = (f) => JSON.parse(readFileSync(join(root, "..", "test-fixtures/p7-06", f), "utf8"));
const rich = fx("view-rich.json");
const NEVER = [...rich.view.sec.events.lines, "Custom goal words 7f3a", "Europe/Brussels", "secretclaim", String(rich.heroRow.seed), "wlk_"];
const today0 = fx("today.json");
// The hero row as the phone sends it, with a worn look id in its raw summary (never returned).
const heroData = (gold) => ({ ...rich.heroRow, gold, summary: { ...rich.heroRow.summary, look: "wlk_0123456789abcdef0123456789abcdef" } });
const nowDay = () => gameDay(Date.now(), "Europe/Brussels");
const viewOf = (h, extra = {}) => ({ ...rich.view, heroGen: h.heroGen, epoch: h.epoch, heroRev: null, ...extra });
const todayOf = (h, extra = {}) => ({ ...today0, heroGen: h.heroGen, epoch: h.epoch, heroRev: null, day: nowDay(), ...extra });

const A = await newUser();
const claudeA = connectorFor(A);
await su("insert into public.records(user_id,kind,id,data,updated_by) values ($1,'status','phone',$2::jsonb,'phone')", [A, JSON.stringify({ id: "phone", timeZone: "UTC" })]);
await su("insert into public.records(user_id,kind,id,data,updated_by) values ($1,'item','2',$2::jsonb,'phone')", [A, JSON.stringify({ id: 2, title: "Golden Game", type: "GAME", moment: "DECK", status: "FINISHED", queueOrder: 0 })]);

/** The connector's verdict and the draft server read on the same rows. */
async function both(u, claude) {
  const hero = await claude("get_hero");
  const read = await call(u, "hobbies_hero_read");
  return { hero, read };
}

await check("no hero yet: every tool gives the old answer", async () => {
  const outs = await allTools(claudeA);
  eq(Object.values(outs), Array(4).fill(HT.NO_HERO));
});

await check("fresh: hero, view and today in one phone call = fresh for the connector and for hobbies_hero_read; values are the rows'", async () => {
  eq((await phone(A, [W("hero", heroData(1))])).status, "applied");
  const h = await head(A);
  const dw = nowDay();
  const r = await phone(A, [W("hero", heroData(2), await rev(A, "hero")), W("hero_view", viewOf(h)), W("hero_today", todayOf(h, { day: dw }))]);
  eq(r.status, "applied", JSON.stringify(r));
  const { hero, read } = await both(A, claudeA);
  // Fix check N1: fresh is required, unless the game day really changed (04:00 Brussels) between the write and the read.
  const want = dw === nowDay() ? "fresh" : "otherDay";
  eq([read.fresh, read.todayFresh], [true, true], "server read");
  eq([hero.state, hero.today?.state, hero.name, hero.level, hero.today?.hp, hero.today?.xpToNextLevel], ["fresh", want, rich.view.name, rich.view.summary.level, today0.sec.numbers.hp, today0.sec.numbers.xpToNextLevel]);
  ok(!("look" in hero), "no look id");
  const outs = await allTools(claudeA);
  inAllowList(outs);
  const text = JSON.stringify(outs);
  for (const s of NEVER) ok(!text.includes(s), `never to Claude: ${s}`);
  eq(outs.get_title_history.runs.map((x) => x.title), ["Golden Game"], "titles named from the title rows");
  eq(outs.get_quests.gameMaster, today0.sec.gm.line);
});

await check("read only: the four tools write nothing (no hobbies_write call, the rpg rows byte-identical)", async () => {
  const before = await rpgText(A); const w = hobbiesWrites;
  await allTools(claudeA);
  await claudeA("get_title_history", { id: 2 });
  eq([await rpgText(A), hobbiesWrites], [before, w]);
});

await check("a newer hero row: the connector shows the summary only (updating), as hobbies_hero_read withholds the view", async () => {
  eq((await phone(A, [W("hero", heroData(3), await rev(A, "hero"))])).status, "applied");
  const { hero, read } = await both(A, claudeA);
  eq([read.fresh, read.todayFresh, "data" in read.view], [false, false, false], "server read");
  eq([hero.state, "words" in hero, "today" in hero, "perks" in hero, hero.name], ["updating", false, false, false, rich.heroRow.name]);
  const outs = await allTools(claudeA);
  inAllowList(outs);
  eq([outs.get_quests.state, outs.get_collection.state], ["updating", "updating"]);
  ok(!JSON.stringify(outs).includes("wlk_"), "the raw summary's look id stays out");
});

await check("view sent alone for this hero row: fresh; today's row still of the old hero row = today updating (both readers agree)", async () => {
  const h = await head(A);
  eq((await phone(A, [W("hero_view", viewOf(h, { heroRev: await rev(A, "hero") }), await rev(A, "hero_view"))])).status, "applied");
  const { hero, read } = await both(A, claudeA);
  eq([read.fresh, read.todayFresh], [true, false], "server read");
  eq([hero.state, hero.today.state], ["fresh", "updating"]);
});

await check("today sent alone for another day: the server calls it fresh (it has no day rule), the connector marks asOf", async () => {
  const h = await head(A);
  eq((await phone(A, [W("hero_today", todayOf(h, { heroRev: await rev(A, "hero"), day: "2026-11-30" }), await rev(A, "hero_today"))])).status, "applied");
  const { hero, read } = await both(A, claudeA);
  eq([read.fresh, read.todayFresh], [true, true], "server read");
  eq([hero.today.state, hero.today.asOf], ["otherDay", "2026-11-30"]);
  const q = await claudeA("get_quests");
  eq([q.today, q.asOf], ["otherDay", "2026-11-30"]);
});

await check("today sent alone for today: fresh again", async () => {
  const h = await head(A);
  const dw = nowDay();
  eq((await phone(A, [W("hero_today", todayOf(h, { heroRev: await rev(A, "hero"), day: dw }), await rev(A, "hero_today"))])).status, "applied");
  const { hero, read } = await both(A, claudeA);
  // Fresh is required, unless the game day really changed (04:00 Brussels) between the write and the read (fix check N1).
  const same = dw === nowDay();
  eq([read.todayFresh, hero.today.state, hero.today.gameDay], [true, same ? "fresh" : "otherDay", dw]);
});

await check("cross-profile: another login's connector reads none of this hero; row-level security hides the display rows", async () => {
  const B = await newUser();
  const claudeB = connectorFor(B);
  eq(Object.values(await allTools(claudeB)), Array(4).fill(HT.NO_HERO), "B's connector");
  const seen = await as(B, (c) => c.query("select id from public.records where kind = 'rpg' and user_id = $1", [A]));
  eq(seen.rows, [], "B selecting A's rpg rows");
  const own = await as(A, (c) => c.query("select id from public.records where kind = 'rpg' order by id"));
  eq(own.rows.map((x) => x.id), ["hero", "hero_today", "hero_view"], "A sees its own three rows");
  // B's rows don't leak into A's answers either.
  eq((await phone(B, [W("hero", { ...heroData(9), name: "Other Profile" })])).status, "applied");
  ok(!JSON.stringify(await allTools(claudeA)).includes("Other Profile"), "A's tools never show B's hero");
});

await check("title history of one title; an id that isn't a title number is refused", async () => {
  eq((await claudeA("get_title_history", { id: 2 })).runs.length, 1);
  eq((await claudeA("get_title_history", { id: 1 })).runs, []);
  for (const bad of ["007", true, 1.5, { n: 2 }]) ok(/No item with id/.test((await claudeA("get_title_history", { id: bad })).error ?? ""), JSON.stringify(bad));
});

// ------------------------------------------------------------------ ChatGPT closeout F04: no mixed history
// The phone replaces the profile (new save history and hero generation, as hobbies_replace does) while a tool is reading:
// the tool must not answer from a mix of the old head and newer rows (it says "updating" instead).
const replace = (u) => async () => { await su("update public.sync_heads set hero_gen = hero_gen + 1, epoch = md5(random()::text) where user_id = $1", [u]); };
await check("F04 a profile replacement while the title pages are read: get_quests says updating, nothing mixed", async () => {
  eq((await claudeA("get_quests")).state, "fresh", "fresh before");
  onRead = { when: (q) => q.get("kind") === "eq.item", run: replace(A) };
  const q = await claudeA("get_quests");
  eq([onRead, q], [null, HT.REPLACED]);
});
await check("F04 a profile replacement right after the hero row is read: get_hero says updating", async () => {
  // Make the rows fresh for the new head again, then replace once more during the read.
  const h = await head(A);
  const r = await phone(A, [W("hero", heroData(5), await rev(A, "hero")), W("hero_view", viewOf(h), await rev(A, "hero_view")), W("hero_today", todayOf(h), await rev(A, "hero_today"))]);
  eq(r.status, "applied", JSON.stringify(r));
  eq((await claudeA("get_hero")).state, "fresh", "fresh before");
  onRead = { when: (q) => q.get("kind") === "eq.rpg" && q.get("id") === "eq.hero", run: replace(A) };
  const o = await claudeA("get_hero");
  eq([onRead, o], [null, HT.REPLACED]);
  for (const t of ["get_collection", "get_title_history"]) {
    const h2 = await head(A);
    eq((await phone(A, [W("hero", heroData(6), await rev(A, "hero")), W("hero_view", viewOf(h2), await rev(A, "hero_view"))])).status, "applied");
    onRead = { when: (q) => q.get("kind") === "eq.item", run: replace(A) };
    eq(await claudeA(t), HT.REPLACED, t);
  }
});

await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
console.log(`\n${passed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);

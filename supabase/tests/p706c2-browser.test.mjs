// P7-06 C2 (plan §5 AC 13, 15): the REAL web page's Hero tab (web/index.html, app.js, profile.js, heroview.js, hero.js) in
// a real browser (Chromium through Playwright), with its database calls answered by a REAL, ISOLATED PostgreSQL (made-up
// users; it creates and drops its own database, never the live project). The phone's rows are written through the real
// hobbies_write as a phone would (invented hero from test-fixtures/p7-06/). Only the Supabase client library is a stand-in;
// every other network request is refused and counted. Covers the page states, a keyboard walk, the widths 360/768/1280,
// a title id the page doesn't know, the title sheet's finished runs and that nothing is written or fetched.
//   PGHOST/PGPORT/PGUSER (default localhost:5432 postgres) - a throwaway server.
//   node supabase/tests/p706c2-browser.test.mjs   (needs the `playwright` package and a Chromium; CI: build.yml installs both)
import pg from "pg";
import http from "node:http";
import { readFileSync, readdirSync, existsSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join, extname } from "node:path";
import { randomUUID } from "node:crypto";
import { createRequire } from "node:module";
import { PAGE_SELECT } from "../../web/profile.js";
import { gameDay } from "../../web/dayrules.js";

const require = createRequire(import.meta.url);
let chromium;
try { ({ chromium } = require("playwright")); } catch { ({ chromium } = await import("playwright")); }

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const webDir = join(here, "..", "..", "web");
const fx = (f) => JSON.parse(readFileSync(join(here, "..", "..", "test-fixtures", "p7-06", f), "utf8"));
const DB = `hobbies_p706c2_browser_${process.pid}`;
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

async function as(user, fn) {
  const c = await pool.connect();
  await c.query("begin");
  await c.query("set local role authenticated");
  await c.query("select set_config('request.jwt.claims', $1, true)", [JSON.stringify({ sub: user, role: "authenticated" })]);
  try { const r = await fn(c); await c.query("commit"); c.release(); return r; }
  catch (e) { await c.query("rollback").catch(() => {}); c.release(); throw e; }
}
const callFn = (c, name, args) => c.query(`select public.${name}(${Object.keys(args).map((k, i) => `${k} => $${i + 1}`).join(", ")}) as r`,
  Object.values(args).map((v) => (v !== null && typeof v === "object" ? JSON.stringify(v) : v))).then((x) => x.rows[0].r);
async function newUser() { const u = randomUUID(); await su("insert into auth.users(id,email) values ($1,$2)", [u, `${u}@test.invalid`]); return u; }
const writeAs = (u, args) => as(u, (c) => callFn(c, "hobbies_write", { p_device: "phone", p_source: "phone", ...args }));
const head = async (u) => (await su("select epoch, hero_gen from public.sync_heads where user_id = $1", [u])).rows[0];
const rowOf = async (u, kind, id) => (await su("select data, deleted, rev from public.records where user_id = $1 and kind = $2 and id = $3", [u, kind, String(id)])).rows[0];
const cols = PAGE_SELECT.split(",").map((x) => { const m = /^([a-z_]+):data->>([A-Za-z]+)$/.exec(x); return m ? `data ->> '${m[2]}' as ${m[1]}` : x; }).join(", ");
const title = (id, p = {}) => ({ id, title: `Synthetic ${id}`, type: "MANGA", moment: "QUICK", status: "ACTIVE", queueOrder: 0, chapter: 10, totalChapters: 200,
  minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null,
  addedAt: 1, startedAt: 2, finishedAt: null, lastActivityAt: 3, rating: null, note: null, ...p });

// The invented hero (its 64-bit seed swapped for a small number: this test never needs it, and JavaScript can't hold it).
const golden = fx("shown-cases.json");
const heroRow = { ...golden.hero, seed: 4242 };
const viewOf = (gen, epoch, day, p = {}) => {
  const v = structuredClone(golden.view.find((c) => c.name === "sent with its hero, newer rev").row);
  Object.assign(v, { heroGen: gen, epoch, heroRev: null }, p);
  v.sec.quests.days[0].day = day; // today's saved quests
  return v;
};
const todayOf = (gen, epoch, day) => {
  const t = structuredClone(golden.today.find((c) => c.name.startsWith("sent with its hero, today")).row);
  Object.assign(t, { heroGen: gen, epoch, heroRev: null, day });
  t.sec.progress.quests = [{ id: `quest:${day}:manga`, key: "manga", progress: 1, target: 1, done: true }];
  return t;
};
const DAY = gameDay(Date.now(), "Europe/Brussels"); // the hero's zone history says Brussels (the page uses the same rule)

/** The phone's sync, as it writes the three rows: the hero (claiming it), then hero + view + today in one call. */
async function phoneWrites(u, { view = true, today = true, day = DAY, viewPatch = {} } = {}) {
  await writeAs(u, { p_writes: [{ kind: "item", id: "2", mode: "create", data: title(2, { title: "Golden <Game>", type: "GAME", moment: "DECK" }) },
    { kind: "item", id: "1", mode: "create", data: title(1, { title: "Golden Manga" }) }] });
  let h = await rowOf(u, "rpg", "hero");
  await writeAs(u, { p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: h ? +h.rev : null, data: heroRow }] });
  const hd = await head(u);
  h = await rowOf(u, "rpg", "hero");
  const writes = [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +h.rev, data: heroRow }];
  if (view) writes.push({ kind: "rpg", id: "hero_view", mode: "replace", base_rev: (await rowOf(u, "rpg", "hero_view"))?.rev ?? null, data: viewOf(hd.hero_gen, hd.epoch, day, viewPatch) });
  if (today) writes.push({ kind: "rpg", id: "hero_today", mode: "replace", base_rev: (await rowOf(u, "rpg", "hero_today"))?.rev ?? null, data: todayOf(hd.hero_gen, hd.epoch, day) });
  const res = await writeAs(u, { p_writes: writes, p_hero_gen: hd.hero_gen });
  ok(["applied", "partial"].includes(res.status), `phone write: ${JSON.stringify(res).slice(0, 300)}`);
  for (const r of res.results) eq(r.status, "applied", `${r.id} applied`);
}

// ------------------------------------------------------------------ the page's static files and the Supabase stand-in
const server = http.createServer((req, res) => {
  const path = decodeURIComponent(new URL(req.url, "http://x").pathname).replace(/^\/+/, "") || "index.html";
  const file = join(webDir, path);
  if (!file.startsWith(webDir) || !existsSync(file)) { res.writeHead(404); res.end(); return; }
  const type = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".json": "application/json", ".svg": "image/svg+xml", ".png": "image/png", ".webmanifest": "application/manifest+json" }[extname(file)] ?? "application/octet-stream";
  res.writeHead(200, { "content-type": type }); res.end(readFileSync(file));
});
await new Promise((r) => server.listen(0, "127.0.0.1", r));
const origin = `http://127.0.0.1:${server.address().port}`;

const stub = (user) => `
const call = (op, a) => window.__db(JSON.stringify({ op, ...a })).then((t) => JSON.parse(t));
function from(table) {
  const q = { table, filters: [], op: "select" };
  const b = { select(c) { q.cols = c; return b; }, gt(k, v) { q.filters.push(["gt", k, v]); return b; }, eq(k, v) { q.filters.push(["eq", k, v]); return b; },
    order() { return b; }, limit(n) { q.limit = n; return b; }, insert() { q.op = "insert"; return b; }, delete() { q.op = "delete"; return b; },
    then(res, rej) { return call("from", { q }).then(res, rej); } };
  return b;
}
export function createClient() {
  const session = { user: { id: ${JSON.stringify(user)} }, access_token: "test" };
  return {
    auth: { getSession: async () => ({ data: { session } }), onAuthStateChange(f) { setTimeout(() => f("SIGNED_IN", session), 0); return { data: { subscription: { unsubscribe() {} } } }; }, signOut: async () => {} },
    rpc: (name, args) => call("rpc", { name, args }), from,
    channel() { const ch = { on(e, f, h) { window.__live = h; return ch; }, subscribe(s) { setTimeout(() => s("SUBSCRIBED"), 0); return ch; } }; return ch; },
    removeChannel() {}, realtime: { setAuth() {} },
  };
}`;

const browser = await chromium.launch();

async function openPage(user, { width = 1280 } = {}) {
  const ctx = await browser.newContext({ viewport: { width, height: 900 } });
  const page = await ctx.newPage();
  const errors = [], outside = [], calls = [];
  page.on("pageerror", (e) => errors.push(String(e)));
  page.on("console", (m) => { if (m.type() === "error") errors.push(m.text()); });
  await page.exposeFunction("__db", async (text) => {
    const m = JSON.parse(text);
    calls.push(m.op === "rpc" ? m.name : `${m.q.table}:${m.q.op}`);
    if (m.op === "rpc") {
      try { return JSON.stringify({ data: await as(user, (c) => callFn(c, m.name, m.args)), error: null }); }
      catch (e) { return JSON.stringify({ data: null, error: { message: e.message } }); }
    }
    const q = m.q;
    if (q.table !== "records" || q.op !== "select") return JSON.stringify({ data: [], error: null });
    const where = ["user_id = $1"], args = [user];
    for (const [op, k, v] of q.filters) { args.push(k === "rev" ? +v : String(v)); where.push(`${k} ${op === "gt" ? ">" : "="} $${args.length}`); }
    const r = await as(user, (c) => c.query(`select ${cols} from public.records where ${where.join(" and ")} order by rev limit ${q.limit ?? 1000}`, args));
    return JSON.stringify({ data: r.rows.map((x) => ({ ...x, rev: +x.rev })), error: null });
  });
  await page.route("**/*", (route) => {
    const url = route.request().url();
    if (url.startsWith("https://cdn.jsdelivr.net/npm/@supabase/supabase-js")) return route.fulfill({ contentType: "text/javascript", body: stub(user) });
    if (url === `${origin}/config.js`) return route.fulfill({ contentType: "text/javascript", body: `window.HOBBIES_CONFIG = { supabaseUrl: "${origin}/no-network", supabaseKey: "test" };` });
    if (url.startsWith(origin) && !url.startsWith(`${origin}/no-network`)) return route.continue();
    outside.push(url);
    return route.abort(); // nothing else, ever (no live project, no fonts, no pictures)
  });
  await page.goto(`${origin}/index.html`);
  await page.waitForSelector('nav button[data-tab="hero"]');
  return { ctx, page, errors, outside, calls };
}
const text = (page) => page.evaluate(() => document.querySelector("main").innerText);
async function heroTab(page) { await page.click('nav button[data-tab="hero"]'); await page.waitForSelector(".hv-state, .hv-empty"); }
const noOverflow = (page) => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1);

await check("C2 browser: fresh rows: the character sheet shows the hero, quests, raid, goals, words; nothing written or fetched outside", async () => {
  const u = await newUser(); await phoneWrites(u);
  const { ctx, page, errors, outside, calls } = await openPage(u);
  await heroTab(page);
  const t = await text(page);
  for (const s of ["Today's numbers from your phone", "Invented Hero", "Monk", "Level 1", "100/100", "A calm wanderer", "Read 1 chapter of manga", "✓ done",
    "Time together: 75 of 360 min", "19 XP to Level 2", "Iron Will", "Custom goal words 7f3a", "Finish “Golden <Game>”", "Event line 0"]) ok(t.includes(s), `shows ${s}`);
  ok(!/seed|claimed|wlk_|secretclaim/.test(await page.content()), "no hidden hero field on the page");
  eq(calls.filter((c) => !["hobbies_head", "records:select"].includes(c)), [], "only reads");
  eq([outside.filter((x) => !x.startsWith(`${origin}/no-network`)), errors], [[], []]);
  // The side card stays in view on a wide screen (sticky), next to the right column.
  const [side, col] = await page.$$eval(".hv-side, .hv-col", (els) => els.map((e) => e.getBoundingClientRect().left));
  ok(col > side + 200, "two columns at 1280");
  await ctx.close();
});

await check("C2 browser: widths 360 / 768 / 1280: nothing cut off sideways; one column on a phone", async () => {
  const u = await newUser(); await phoneWrites(u);
  for (const width of [360, 768, 1280]) {
    const { ctx, page, errors } = await openPage(u, { width });
    await heroTab(page);
    ok(await noOverflow(page), `no sideways scroll at ${width}`);
    const [side, col] = await page.$$eval(".hv-side, .hv-col", (els) => els.map((e) => e.getBoundingClientRect().left));
    if (width < 900) eq(Math.round(side), Math.round(col), `stacked at ${width}`);
    eq(errors, []); await ctx.close();
  }
});

await check("C2 browser: keyboard only: Tab to the Hero tab, Enter, then the events button", async () => {
  const u = await newUser(); await phoneWrites(u);
  const { ctx, page, errors } = await openPage(u);
  let found = false;
  for (let n = 0; n < 15 && !found; n++) { await page.keyboard.press("Tab"); found = await page.evaluate(() => document.activeElement?.dataset?.tab === "hero"); }
  ok(found, "the Hero tab is reachable by Tab");
  await page.keyboard.press("Enter");
  await page.waitForSelector(".hv-state");
  found = false;
  for (let n = 0; n < 30 && !found; n++) { await page.keyboard.press("Tab"); found = await page.evaluate(() => document.activeElement?.hasAttribute?.("data-heroevents")); }
  ok(found, "the Show all button is reachable by Tab");
  await page.keyboard.press("Enter");
  await page.waitForFunction(() => document.querySelectorAll(".hv-ev").length === 50);
  eq(errors, []); await ctx.close();
});

await check("C2 browser: hero written after its view (phone mid-sync): updating, summary only", async () => {
  const u = await newUser(); await phoneWrites(u);
  const h = await rowOf(u, "rpg", "hero"); const hd = await head(u);
  await writeAs(u, { p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +h.rev, data: { ...heroRow, gold: 421 } }], p_hero_gen: hd.hero_gen });
  const { ctx, page, errors } = await openPage(u);
  await heroTab(page);
  const t = await text(page);
  ok(t.includes("Updating from your phone") && t.includes("Invented Hero") && t.includes("Level 12"), t.slice(0, 300));
  for (const s of ["A calm wanderer", "Custom goal", "Iron Will", "Event line"]) ok(!t.includes(s), `hides ${s}`);
  eq(errors, []); await ctx.close();
});

await check("C2 browser: today's row of another day: greyed with its day; no today row: as of the last hero save", async () => {
  const u = await newUser(); await phoneWrites(u, { day: "2026-01-05" });
  let { ctx, page, errors } = await openPage(u);
  await heroTab(page);
  ok((await text(page)).includes("From ") && (await page.$$(".hv-old")).length > 0, "greyed");
  eq(errors, []); await ctx.close();
  const v = await newUser(); await phoneWrites(v, { today: false });
  ({ ctx, page, errors } = await openPage(v));
  await heroTab(page);
  const t = await text(page);
  ok(t.includes("As of the last hero save") && !t.includes("100/100"), "no today numbers");
  eq(errors, []); await ctx.close();
});

await check("C2 browser: older app (view v1), no hero, a section of a newer version, an unknown title id", async () => {
  const a = await newUser(); await phoneWrites(a, { viewPatch: { v: 1 } });
  let { ctx, page, errors } = await openPage(a); await heroTab(page);
  ok((await text(page)).includes("older Hobbies app"), "older app"); eq(errors, []); await ctx.close();
  const b = await newUser();
  ({ ctx, page, errors } = await openPage(b)); await heroTab(page);
  ok((await text(page)).includes("No hero yet"), "no hero"); eq(errors, []); await ctx.close();
  const c = await newUser(); await phoneWrites(c);
  const vr = await rowOf(c, "rpg", "hero_view"); const hd = await head(c);
  const later = structuredClone(vr.data); later.sec.goals.v = 9; later.sec.goals.list[1].item = 777; later.sec.events.lines[0] = "<b>bold?</b>";
  const h = await rowOf(c, "rpg", "hero");
  await writeAs(c, { p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +h.rev, data: heroRow }, { kind: "rpg", id: "hero_view", mode: "replace", base_rev: +vr.rev, data: later }], p_hero_gen: hd.hero_gen });
  ({ ctx, page, errors } = await openPage(c)); await heroTab(page);
  const t = await text(page);
  ok(t.includes("Newer on your phone") && t.includes("Iron Will") && t.includes("<b>bold?</b>"), "goals hidden, the rest shown, event text escaped");
  eq(await page.$$eval(".hv-ev b", (x) => x.length), 0, "no markup from an event line");
  eq(errors, []); await ctx.close();
  const d = await newUser(); await phoneWrites(d);
  const vd = await rowOf(d, "rpg", "hero_view"); const hdd = await head(d); const hh = await rowOf(d, "rpg", "hero");
  const unknown = structuredClone(vd.data); unknown.sec.goals.list[1].item = 777;
  await writeAs(d, { p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +hh.rev, data: heroRow }, { kind: "rpg", id: "hero_view", mode: "replace", base_rev: +vd.rev, data: unknown }], p_hero_gen: hdd.hero_gen });
  ({ ctx, page, errors } = await openPage(d)); await heroTab(page);
  ok((await text(page)).includes("Finish “a title”"), "unknown title id = a title"); eq(errors, []); await ctx.close();
});

await check("C2 browser: the title sheet lists the title's finished runs; the Now tab's hero words come from the view", async () => {
  const u = await newUser(); await phoneWrites(u);
  const { ctx, page, errors } = await openPage(u);
  await page.waitForSelector(".card h2");
  ok((await text(page)).includes("A calm wanderer"), "Now tab hero card");
  await page.evaluate(() => document.querySelector('[data-edit="2"]').click());
  await page.waitForSelector("dialog #e-save");
  const d = await page.$eval("dialog", (x) => x.innerText);
  ok(d.includes("Finished runs · 1") && d.includes("First run") && d.includes("Chapter 120"), d.slice(-400));
  await page.click("#e-cancel");
  eq(errors, []); await ctx.close();
});

await check("C2 browser: the live channel: a hero row written later turns the page to updating without a reload", async () => {
  const u = await newUser(); await phoneWrites(u);
  const { ctx, page, errors } = await openPage(u);
  await heroTab(page);
  ok((await text(page)).includes("Today's numbers"));
  const h = await rowOf(u, "rpg", "hero"); const hd = await head(u);
  await writeAs(u, { p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +h.rev, data: { ...heroRow, gold: 500 } }], p_hero_gen: hd.hero_gen });
  const nh = await rowOf(u, "rpg", "hero");
  await page.evaluate((row) => window.__live({ new: row }), { kind: "rpg", id: "hero", data: nh.data, deleted: false, rev: +nh.rev });
  await page.waitForFunction(() => document.querySelector("main").innerText.includes("Updating from your phone"));
  eq(errors, []); await ctx.close();
});

await browser.close();
server.close();
await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
console.log(failed === 0 ? `PASS: ${passed} P7-06 C2 Hero tab browser checks (real page, isolated database)` : `${failed} FAILURES (${passed} passed)`);
process.exit(failed ? 1 : 0);

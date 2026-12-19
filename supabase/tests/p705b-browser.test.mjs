// P7-05b ChatGPT closeout (F01-F05): the REAL web page (web/index.html, app.js, profile.js, opsb.js) in a real browser
// (Chromium through Playwright), with its database calls answered by a REAL, ISOLATED PostgreSQL (made-up users; it
// creates and drops its own database, never the live project). Only the Supabase client library is replaced by a small
// stand-in that passes each call to that database; every other network request is refused, so nothing can reach the
// live profile. Covers the changed failure paths as the person sees them: what the screen and the message show.
//   PGHOST/PGPORT/PGUSER (default localhost:5432 postgres) - a throwaway server.
//   node supabase/tests/p705b-browser.test.mjs   (needs the `playwright` package and a Chromium; CI: build.yml installs both)
import pg from "pg";
import http from "node:http";
import { readFileSync, readdirSync, existsSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join, extname } from "node:path";
import { randomUUID } from "node:crypto";
import { createRequire } from "node:module";
import { PAGE_SELECT } from "../../web/profile.js";
import { newWebId } from "../../web/ids.js";
import { canon } from "../../web/opsb.js";

const require = createRequire(import.meta.url);
let chromium;
try { ({ chromium } = require("playwright")); } catch { ({ chromium } = await import("playwright")); }

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const webDir = join(here, "..", "..", "web");
const DB = `hobbies_p705b_browser_${process.pid}`;
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };

let passed = 0, failed = 0;
async function check(name, fn) {
  try { await fn(); passed++; console.log(`PASS ${name}`); }
  catch (e) { failed++; console.log(`FAIL ${name}\n  ${e.stack}`); }
}
function eq(a, b, msg) { if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`${msg ?? "not equal"}: ${JSON.stringify(a)} !== ${JSON.stringify(b)}`); }
function ok(c, msg) { if (!c) throw new Error(msg ?? "expected true"); }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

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
const headEpoch = async (u) => (await su("select epoch from public.sync_heads where user_id = $1", [u])).rows[0]?.epoch ?? null;
const rowOf = async (u, kind, id) => (await su("select data, deleted, rev from public.records where user_id = $1 and kind = $2 and id = $3", [u, kind, String(id)])).rows[0];
const cols = PAGE_SELECT.split(",").map((x) => { const m = /^([a-z_]+):data->>([A-Za-z]+)$/.exec(x); return m ? `data ->> '${m[2]}' as ${m[1]}` : x; }).join(", ");
const title = (id, p = {}) => ({ id, title: `Synthetic ${id}`, type: "MANGA", moment: "QUICK", status: "ACTIVE", queueOrder: 0, chapter: 10, totalChapters: 200,
  minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null,
  addedAt: 1, startedAt: 2, finishedAt: null, lastActivityAt: 3, rating: null, note: null, ...p });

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

/** Opens the real page for [user]; [hooks] lets a test fail a read or act just before a write reaches the database. */
async function openPage(user, hooks = {}) {
  const ctx = await browser.newContext();
  const page = await ctx.newPage();
  const errors = [];
  page.on("pageerror", (e) => errors.push(String(e)));
  page.on("console", (m) => { if (m.type() === "error") errors.push(m.text()); });
  page.__errors = errors;
  await page.exposeFunction("__db", async (text) => {
    const m = JSON.parse(text);
    if (m.op === "rpc") {
      await hooks.beforeRpc?.(m.name, m.args);
      try { return JSON.stringify({ data: await as(user, (c) => callFn(c, m.name, m.args)), error: null }); }
      catch (e) { return JSON.stringify({ data: null, error: { message: e.message } }); }
    }
    const q = m.q;
    if (q.table !== "records" || q.op !== "select") return JSON.stringify({ data: [], error: null });
    if (hooks.selectFails?.(q)) return JSON.stringify({ data: null, error: { message: "injected: not read" } });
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
    return route.abort(); // nothing else, ever (no live project, no fonts, no covers)
  });
  await page.addInitScript(() => {
    window.__toasts = [];
    addEventListener("DOMContentLoaded", () => new MutationObserver(() => window.__toasts.push(document.getElementById("toast").firstChild?.textContent ?? "")).observe(document.getElementById("toast"), { childList: true }));
  });
  await page.goto(`${origin}/index.html`);
  return { ctx, page, errors };
}
const toastText = (page) => page.$eval("#toast", (t) => t.textContent);
async function waitToast(page, re, ms = 8000) {
  const end = Date.now() + ms;
  while (Date.now() < end) { const t = await toastText(page); if (re.test(t)) return t; await sleep(50); }
  throw new Error(`no toast like ${re}; last: ${await toastText(page)}; page errors: ${JSON.stringify(page.__errors)}; toasts: ${JSON.stringify(await page.evaluate(() => window.__toasts))}`);
}
const shown = (page, text) => page.evaluate((t) => document.querySelector("#app").textContent.includes(t), text);
async function openEditor(page, id) {
  await page.click(`[data-edit="${id}"] >> nth=0`);
  await page.waitForSelector("dialog #e-save");
}

// ------------------------------------------------------------------ F03: Undo
await check("browser F03: the session can't be read again: Undo says so, keeps the +1 and offers Undo again", async () => {
  const u = await newUser(); const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X) }] });
  let failLog = false;
  const { ctx, page, errors } = await openPage(u, { selectFails: (q) => failLog && q.filters.some(([, k, v]) => k === "kind" && v === "log") });
  await page.waitForSelector(`[data-plus="${X}"]`);
  await page.click(`[data-plus="${X}"]`);
  await waitToast(page, /Synthetic/);
  failLog = true;
  await page.click("#toast button");
  await waitToast(page, /Couldn't check that \+1 online, so nothing was undone/);
  eq([(await rowOf(u, "item", X)).data.chapter, await page.$eval("#toast button", (b) => b.textContent)], [11, "Undo"]);
  failLog = false;
  await page.click("#toast button");
  await waitToast(page, /Undone/);
  eq((await rowOf(u, "item", X)).data.chapter, 10);
  eq(errors, []); await ctx.close();
});
await check("browser F03: the session deleted elsewhere just before the Undo request: nothing changes, the message says why", async () => {
  const u = await newUser(); const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X) }] });
  let race = null;
  const { ctx, page, errors } = await openPage(u, { beforeRpc: async (name, args) => { if (name === "hobbies_write" && String(args.p_op_id ?? "").startsWith("web:undo") && race) { const r = race; race = null; await r(); } } });
  await page.waitForSelector(`[data-plus="${X}"]`);
  await page.click(`[data-plus="${X}"]`);
  await waitToast(page, /Synthetic/);
  const logId = (await su("select id from public.records where user_id = $1 and kind = 'log' and not deleted", [u])).rows[0].id;
  race = () => writeAs(u, { p_writes: [{ kind: "log", id: logId, mode: "delete" }], p_atomic: true, p_device: "claude", p_source: "claude" });
  await page.click("#toast button");
  await waitToast(page, /already undone or changed on another device/);
  eq([(await rowOf(u, "item", X)).data.chapter, (await rowOf(u, "log", logId)).deleted], [11, true]);
  eq(errors, []); await ctx.close();
});

// ------------------------------------------------------------------ F04: the editor after a failed save
await check("browser F04: a title deleted on another device while its editor is open leaves the screen after Save (never shown again)", async () => {
  const u = await newUser(); const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X, { title: "Deleted meanwhile" }) }] });
  const { ctx, page, errors } = await openPage(u);
  await page.waitForSelector(`[data-plus="${X}"]`);
  await openEditor(page, X);
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "delete" }], p_atomic: true });
  await page.fill('dialog [data-f="chapter"]', "40");
  await page.click("#e-save");
  await waitToast(page, /deleted on another device/);
  await sleep(200);
  eq([await shown(page, "Deleted meanwhile"), (await rowOf(u, "item", X)).deleted], [false, true]);
  eq(errors, []); await ctx.close();
});
await check("browser F04: the profile replaced from the phone while the editor is open: Save writes nothing and the old title isn't put back", async () => {
  const u = await newUser(); const X = newWebId(), Y = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X, { title: "Old profile title" }) }] });
  const { ctx, page, errors } = await openPage(u);
  await page.waitForSelector(`[data-plus="${X}"]`);
  await openEditor(page, X);
  // A restore on the phone: a new save history, and the old title is not in the restored profile.
  await su("delete from public.records where user_id = $1", [u]);
  await su("update public.sync_heads set epoch = $2 where user_id = $1", [u, `epoch-${randomUUID()}`]);
  // (Another moment than X's, so an old copy wrongly put back would be visible as QUICK's pick.)
  await writeAs(u, { p_writes: [{ kind: "item", id: String(Y), mode: "create", data: title(Y, { title: "Restored title", type: "GAME", moment: "DECK" }) }], p_epoch: await headEpoch(u) });
  await page.fill('dialog [data-f="chapter"]', "40");
  await page.click("#e-save");
  await waitToast(page, /Couldn't save; nothing was changed/); // the editor's final message (after the reload)
  ok((await page.evaluate(() => window.__toasts)).some((t) => /replaced from your phone/.test(t)), "the replacement was said");
  await page.waitForSelector(`[data-plus="${Y}"]`);
  await sleep(300);
  eq([await shown(page, "Old profile title"), await shown(page, "Restored title"), await rowOf(u, "item", X)], [false, true, undefined]);
  eq(errors, []); await ctx.close();
});

// ------------------------------------------------------------------ F01: Clear mine
await check("browser F01: Clear mine after another device already cleared it: the look-up that arrived stays, the message says so", async () => {
  const u = await newUser(); const X = newWebId();
  const igdb = { minutes: 1800, source: "igdb", confidence: "MEDIUM", at: 77 };
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X, { type: "GAME", moment: "DECK", chapter: 0, length: { minutes: 900, source: "manual", confidence: "HIGH", at: 99 } }) }] });
  const { ctx, page, errors } = await openPage(u);
  await page.waitForSelector(`[data-plus="${X}"]`);
  await openEditor(page, X);
  const r = await rowOf(u, "item", X);
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "replace", base_rev: +r.rev, data: { ...r.data, length: igdb } }], p_atomic: true });
  await page.check('dialog [data-len="clear"]');
  await page.click("#e-save");
  await waitToast(page, /already cleared on another device/);
  eq(canon((await rowOf(u, "item", X)).data.length), canon(igdb));
  eq(errors, []); await ctx.close();
});

// ------------------------------------------------------------------ F02/F05: a new title at the top
async function addAtTop(page, name) {
  await page.click('[data-add="QUICK"]');
  await page.fill("#a-title", name);
  await page.selectOption("#a-where", "top");
  await page.click("#a-ok");
}
await check("browser F05: the profile can't be read in full before a retry: the new title is not saved, the message says so", async () => {
  const u = await newUser(); const P = newWebId(), F = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(P), mode: "create", data: title(P) }, { kind: "item", id: String(F), mode: "create", data: title(F, { status: "UP_NEXT" }) }] });
  let broken = false;
  const { ctx, page, errors } = await openPage(u, {
    selectFails: (q) => broken && q.filters.some(([op, k]) => op === "gt" && k === "rev"),
    // Another client puts its own title at the top first (the page's witness is then stale), and the full read fails.
    beforeRpc: async (name, args) => {
      if (name === "hobbies_write" && args.p_writes?.some((w) => w.mode === "create" && w.data?.title === "Mine on top") && !broken) {
        broken = true;
        const f = await rowOf(u, "item", F); const O = newWebId();
        await writeAs(u, { p_writes: [{ kind: "item", id: String(O), mode: "create", data: title(O, { title: "Other on top", status: "UP_NEXT", queueOrder: -1 }) }, { kind: "item", id: String(F), mode: "replace", base_rev: +f.rev, data: f.data }], p_atomic: true });
      }
    },
  });
  await page.waitForSelector(`[data-plus="${P}"]`);
  await addAtTop(page, "Mine on top");
  await waitToast(page, /Couldn't read your online profile again, so nothing was saved/);
  eq((await su("select count(*)::int n from public.records where user_id = $1 and data->>'title' = 'Mine on top'", [u])).rows[0].n, 0);
  eq(errors, []); await ctx.close();
});
await check("browser F02: the profile replaced between a clash and the retry: nothing lands in the new profile", async () => {
  const u = await newUser(); const P = newWebId(), F = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(P), mode: "create", data: title(P) }, { kind: "item", id: String(F), mode: "create", data: title(F, { status: "UP_NEXT" }) }] });
  let stage = 0;
  const { ctx, page, errors } = await openPage(u, {
    beforeRpc: async (name, args) => {
      if (stage === 0 && name === "hobbies_write" && args.p_writes?.some((w) => w.mode === "create" && w.data?.title === "Mine on top")) {
        stage = 1; // the witness moves just before the first try: that try writes nothing (a clash)
        const f = await rowOf(u, "item", F);
        await writeAs(u, { p_writes: [{ kind: "item", id: String(F), mode: "replace", base_rev: +f.rev, data: f.data }], p_atomic: true });
      } else if (stage === 1 && name === "hobbies_head") {
        stage = 2; // and the profile is replaced from the phone before the page reads it again for the retry
        await su("update public.sync_heads set epoch = $2 where user_id = $1", [u, `epoch-${randomUUID()}`]);
      }
    },
  });
  await page.waitForSelector(`[data-plus="${P}"]`);
  await addAtTop(page, "Mine on top");
  await waitToast(page, /changed meanwhile, so nothing was saved/);
  eq(stage, 2, "the replacement came between the clash and the retry");
  await sleep(300);
  eq((await su("select count(*)::int n from public.records where user_id = $1 and data->>'title' = 'Mine on top'", [u])).rows[0].n, 0);
  eq(errors, []); await ctx.close();
});
await check("browser F05: the witness arriving live before the new title: the next top add reads everything first, no shared place", async () => {
  const u = await newUser(); const P = newWebId(), F = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(P), mode: "create", data: title(P) }, { kind: "item", id: String(F), mode: "create", data: title(F, { status: "UP_NEXT" }) }] });
  const { ctx, page, errors } = await openPage(u);
  await page.waitForSelector(`[data-plus="${P}"]`);
  // Another client: a new title at the top with F as its witness. The page hears only the witness row (live) so far.
  const f = await rowOf(u, "item", F); const O = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(O), mode: "create", data: title(O, { title: "Other on top", status: "UP_NEXT", queueOrder: -1 }) }, { kind: "item", id: String(F), mode: "replace", base_rev: +f.rev, data: f.data }], p_atomic: true });
  const f2 = await rowOf(u, "item", F);
  await page.evaluate((row) => window.__live({ new: row }), { kind: "item", id: String(F), data: f2.data, deleted: false, rev: +f2.rev });
  await sleep(300);
  await addAtTop(page, "Mine on top");
  await waitToast(page, /Added Mine on top/);
  const q = (await su("select data from public.records where user_id = $1 and kind = 'item' and not deleted and data->>'status' = 'UP_NEXT' order by (data->>'queueOrder')::int", [u])).rows.map((r) => r.data);
  eq(q.map((x) => x.title), ["Mine on top", "Other on top", `Synthetic ${F}`]);
  eq(new Set(q.map((x) => x.queueOrder)).size, 3);
  eq(errors, []); await ctx.close();
});

// ------------------------------------------------------------------ P7-05e (T25, D758): "Log time"
const sessionsOf = async (u, id) => (await su("select data from public.records where user_id = $1 and kind = 'log' and not deleted", [u])).rows.map((r) => r.data).filter((l) => String(l.itemId) === String(id));
await check("browser P7-05e: Log time with 45 minutes and 2 chapters: one +1 session with that time, and its Undo takes it back", async () => {
  const u = await newUser(); const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X) }] });
  const { ctx, page, errors } = await openPage(u);
  await page.waitForSelector(`[data-time="${X}"]`);
  await page.click(`[data-time="${X}"]`);
  await page.fill("dialog #t-min", "45");
  await page.fill("dialog #t-amount", "2");
  await page.click("dialog #t-ok");
  await waitToast(page, /Synthetic .*· 45 min/);
  const logs = await sessionsOf(u, X);
  eq([(await rowOf(u, "item", X)).data.chapter, logs.length, logs[0]?.minutes, logs[0]?.units, logs[0]?.kind], [12, 1, 45, 2, "PLUS"]);
  ok(String(logs[0].opId).startsWith("web:plus:"), "web operation id");
  await page.click("#toast button");
  await waitToast(page, /Undone/);
  eq([(await rowOf(u, "item", X)).data.chapter, (await sessionsOf(u, X)).length], [10, 0]);
  eq(errors, []); await ctx.close();
});
await check("browser P7-05e: Log time on a game: 90 minutes = 1.5 hours played; a time outside 1-1440 minutes writes nothing", async () => {
  const u = await newUser(); const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X, { type: "GAME", moment: "DECK", hoursPlayed: 4 }) }] });
  const { ctx, page, errors } = await openPage(u);
  await page.waitForSelector(`[data-time="${X}"]`);
  await page.click(`[data-time="${X}"]`);
  ok(!(await page.$("dialog #t-amount")), "a game asks only the time");
  await page.fill("dialog #t-min", "0");
  await page.click("dialog #t-ok");
  await waitToast(page, /whole minutes from 1 to 1440/);
  await page.fill("dialog #t-min", "1441");
  await page.click("dialog #t-ok");
  await waitToast(page, /whole minutes from 1 to 1440/);
  eq([(await rowOf(u, "item", X)).data.hoursPlayed, (await sessionsOf(u, X)).length], [4, 0]);
  await page.fill("dialog #t-min", "90");
  await page.click("dialog #t-ok");
  await waitToast(page, /· 90 min/);
  const logs = await sessionsOf(u, X);
  eq([(await rowOf(u, "item", X)).data.hoursPlayed, logs.length, logs[0]?.minutes, logs[0]?.units], [5.5, 1, 90, 1.5]);
  eq(errors, []); await ctx.close();
});

// ChatGPT closeout F02: a +1 planned again after a conflict is checked again on the newer title.
async function raceOnPlus(u, X, patch, clickTimed) {
  let race = null;
  const { ctx, page, errors } = await openPage(u, { beforeRpc: async (name, args) => { if (name === "hobbies_write" && String(args.p_op_id ?? "").startsWith("web:plus") && race) { const r = race; race = null; await r(); } } });
  await page.waitForSelector(`[data-plus="${X}"]`);
  const cur = await rowOf(u, "item", X);
  race = () => writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "replace", base_rev: +cur.rev, data: { ...cur.data, ...patch } }], p_atomic: true, p_device: "phoneA", p_source: "phone" });
  await clickTimed(page);
  return { ctx, page, errors };
}
await check("browser F02: a title set aside on another device while a +1 is saving: the retry logs nothing", async () => {
  const u = await newUser(); const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X) }] });
  const { ctx, page, errors } = await raceOnPlus(u, X, { status: "ON_HOLD", shelf: "SOMEDAY" }, (p) => p.click(`[data-plus="${X}"]`));
  await waitToast(page, /Someday|set aside|nothing was|isn't logged|no session/i);
  eq([(await rowOf(u, "item", X)).data.chapter, (await sessionsOf(u, X)).length], [10, 0]);
  eq(errors, []); await ctx.close();
});
await check("browser F02: the title's type changed on another device while a timed +1 is saving: the retry logs nothing", async () => {
  const u = await newUser(); const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: title(X) }] });
  const { ctx, page, errors } = await raceOnPlus(u, X, { type: "ANIME" }, async (p) => {
    await p.click(`[data-time="${X}"]`); await p.fill("dialog #t-min", "30"); await p.fill("dialog #t-amount", "2"); await p.click("dialog #t-ok");
  });
  await waitToast(page, /changed|nothing was/i);
  eq([(await rowOf(u, "item", X)).data.episode, (await rowOf(u, "item", X)).data.chapter, (await sessionsOf(u, X)).length], [0, 10, 0]);
  eq(errors, []); await ctx.close();
});

await browser.close();
server.close();
await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
console.log(failed === 0 ? `PASS: ${passed} Wave B + P7-05e browser checks (real page, isolated database)` : `${failed} FAILURES (${passed} passed)`);
process.exit(failed ? 1 : 0);

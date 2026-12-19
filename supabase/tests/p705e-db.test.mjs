// P7-05e (D755-D758): the Claude connector's Undo of its own +1 (undo_progress), corrections (SET) and own length
// (update_item ownLength), running the REAL connector (supabase/functions/hobbies-mcp/index.ts) against the REAL database
// functions on an ISOLATED, throwaway PostgreSQL (made-up user, synthetic data). Same PostgREST stand-in as
// connector-db.test.mjs. Never point this at the live project: it creates and drops its own database.
//   PGHOST/PGPORT/PGUSER/PGPASSWORD — a throwaway server (CI: the postgres:16 service container).
import pg from "pg";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_p705e_conn_${process.pid}`;
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };
const U = "33333333-3333-4333-8333-333333333333";
const U2 = "44444444-4444-4444-8444-444444444444";

const admin = new pg.Client({ ...base, database: "postgres" });
await admin.connect();
await admin.query(`drop database if exists ${DB}`);
await admin.query(`create database ${DB}`);
const pool = new pg.Pool({ ...base, database: DB, max: 4 });
const su = (q, p) => pool.query(q, p);
await su(readFileSync(join(root, "tests/supabase-shim.sql"), "utf8"));
for (const f of readdirSync(join(root, "migrations")).filter((f) => f.endsWith(".sql")).sort()) await su(readFileSync(join(root, "migrations", f), "utf8"));
await su("insert into auth.users(id, email) values ($1, 'c@test.invalid')", [U]);

// ------------------------------------------------------------------ PostgREST stand-in (HTTP → SQL), service role
const TYPES = { p_writes: "jsonb", p_rows: "jsonb", p_atomic: "boolean", p_expected_rev: "bigint", p_expected_gen: "integer", p_expected_count: "integer", p_user: "uuid" };
let failNextRpc = false;
let rpcCalls = 0;
async function asService(fn) {
  const c = await pool.connect();
  try {
    await c.query("begin"); await c.query("set local role service_role");
    await c.query("select set_config('request.jwt.claims', '{\"role\":\"service_role\"}', true)");
    const r = await fn(c); await c.query("commit"); return r;
  } catch (e) { await c.query("rollback").catch(() => {}); throw e; } finally { c.release(); }
}
let handler = null;
let keyUser = U; // the user the Claude link belongs to (review F4: a second user tries another user's undo code)
globalThis.Deno = { env: { get: (k) => (k === "SUPABASE_URL" ? "http://db.invalid" : "service-key") }, serve: (h) => { handler = h; } };
globalThis.fetch = async (url, init = {}) => {
  const u = new URL(url);
  const path = u.pathname.replace("/rest/v1/", "");
  const q = u.searchParams;
  const ok = (body) => new Response(body == null ? "" : JSON.stringify(body), { status: 200 });
  const err = (status, text) => new Response(text, { status });
  if (path === "claude_keys") return ok(init.method === "PATCH" ? null : [{ user_id: keyUser }]);
  if (path.startsWith("rpc/")) {
    rpcCalls++;
    if (failNextRpc) { failNextRpc = false; return err(500, "injected failure"); }
    const fn = path.slice(4); const args = JSON.parse(init.body || "{}");
    const names = Object.keys(args);
    const sql = `select public.${fn}(${names.map((n, i) => `${n} => $${i + 1}::${TYPES[n] ?? "text"}`).join(", ")}) as r`;
    try {
      const r = await asService((c) => c.query(sql, names.map((n) => (args[n] !== null && typeof args[n] === "object" ? JSON.stringify(args[n]) : args[n]))));
      return ok(r.rows[0].r);
    } catch (e) { return err(400, JSON.stringify({ message: e.message })); }
  }
  if (path !== "records") return err(404, "no");
  const where = []; const vals = [];
  for (const [k, v] of q) {
    if (k === "select") continue;
    const m = /^(eq|is)\.(.*)$/.exec(v); if (!m) continue;
    if (m[1] === "is") where.push(`${k} is ${m[2] === "false" ? "false" : "true"}`);
    else { vals.push(decodeURIComponent(m[2])); where.push(`${k}::text = $${vals.length}`); }
  }
  // P4-06 closeout: "alias:data->>field" in select= is PostgREST's text of a JSON field (read before JavaScript rounds it).
  const extra = (q.get("select") ?? "").split(",").map((x) => /^([a-z_]+):data->>([A-Za-z]+)$/.exec(x)).filter(Boolean).map((m) => `, data ->> '${m[2]}' as ${m[1]}`).join("");
  const r = await asService((c) => c.query(`select kind, id, data, deleted, rev, updated_at${extra} from public.records ${where.length ? "where " + where.join(" and ") : ""} order by rev`, vals));
  return ok(r.rows.map((x) => ({ ...x, rev: +x.rev })));
};

await import("../functions/hobbies-mcp/index.ts");
let n = 0;
async function call(name, args) {
  const res = await handler(new Request("http://x/functions/v1/hobbies-mcp/secret-secret-secret-123", { method: "POST", body: JSON.stringify({ jsonrpc: "2.0", id: ++n, method: "tools/call", params: { name, arguments: args } }) }));
  const out = (await res.json()).result;
  return out.isError ? { error: out.content[0].text } : out.structuredContent;
}
async function listTools() {
  const res = await handler(new Request("http://x/functions/v1/hobbies-mcp/secret-secret-secret-123", { method: "POST", body: JSON.stringify({ jsonrpc: "2.0", id: ++n, method: "tools/list", params: {} }) }));
  return (await res.json()).result?.tools;
}
const item = (p) => ({ id: 1, title: "T", type: "MANGA", moment: "QUICK", status: "ACTIVE", queueOrder: 0, chapter: 0, totalChapters: null, minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null, addedAt: 1, startedAt: 1, finishedAt: null, lastActivityAt: null, rating: null, note: null, ...p });
const put = (kind, data) => su("insert into public.records(user_id, kind, id, data, updated_by) values ($1, $2, $3, $4, 'phone') on conflict (user_id, kind, id) do update set data = excluded.data", [U, kind, String(data.id), JSON.stringify(data)]);
const logs = async () => (await su("select data from public.records where user_id = $1 and kind = 'log' and not deleted", [U])).rows.map((r) => r.data);
const get = async (id) => (await su("select data from public.records where user_id = $1 and kind = 'item' and id = $2 and not deleted", [U, String(id)])).rows[0]?.data;
/** The phone (B04b) making a +1 on its own: compare-and-set with its operation id. */
async function phonePlus(id) {
  const row = (await su("select data, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [U, String(id)])).rows[0];
  const after = { ...row.data, chapter: row.data.chapter + 1 };
  const head = (await su("select epoch from public.sync_heads where user_id = $1", [U])).rows[0];
  return asService((c) => c.query("select public.hobbies_write(p_writes => $1::jsonb, p_atomic => true, p_op_id => $2, p_op_hash => 'h', p_epoch => $3, p_device => 'phoneA', p_source => 'phone', p_user => $4::uuid) as r",
    [JSON.stringify([{ kind: "item", id: String(id), mode: "replace", base_rev: +row.rev, data: after }]), `phone:plus:${Math.random()}`, head?.epoch ?? null, U])).then((r) => r.rows[0].r.status);
}

let fail = 0;
const check = (name, cond, extra = "") => { console.log(`${cond ? "PASS" : "FAIL"} ${name}${cond ? "" : " " + extra}`); if (!cond) fail++; };

// P4-03 (D100): Kobo reading is off by default; the e-book check below uses Kobo, so the profile says it is on.
await put("prefs", { id: "main", "ui.momentOn.KOBO": true });


const logsOf = async (id) => (await logs()).filter((l) => String(l.itemId) === String(id));
const row = (kind, id) => su("select data, rev, deleted from public.records where user_id = $1 and kind = $2 and id = $3", [U, kind, String(id)]).then((x) => x.rows[0]);
/** Another device (phone or web) writing a title or a session with compare-and-set, as hobbies_write does for them. */
const other = (kind, id, patch, mode = "replace") => asService(async (c) => {
  const cur = (await c.query("select data, rev from public.records where user_id = $1 and kind = $2 and id = $3", [U, kind, String(id)])).rows[0];
  const head = (await c.query("select epoch from public.sync_heads where user_id = $1", [U])).rows[0];
  const w = mode === "delete" ? { kind, id: String(id), mode: "delete" } : { kind, id: String(id), mode: "replace", base_rev: +cur.rev, data: { ...cur.data, ...patch } };
  return (await c.query("select public.hobbies_write(p_writes => $1::jsonb, p_atomic => true, p_epoch => $2, p_device => 'phoneA', p_source => 'phone', p_user => $3::uuid) as r",
    [JSON.stringify([w]), head?.epoch ?? null, U])).rows[0].r.status;
});
/** Runs `during` once, right before the connector's first database write. */
async function beforeWrite(during, fn) {
  const orig = globalThis.fetch; let done = false;
  globalThis.fetch = async (url, init) => { if (!done && String(url).includes("rpc/hobbies_write")) { done = true; await during(); } return orig(url, init); };
  try { return await fn(); } finally { globalThis.fetch = orig; }
}
const progressKeys = ["chapter", "minutesLeft", "hoursPlayed", "percent", "season", "episode", "lastActivityAt", "achievementPct", "startedAt"];
const sameProgress = (a, b) => progressKeys.every((k) => JSON.stringify(a[k] ?? null) === JSON.stringify(b[k] ?? null));

// ------------------------------------------------------------------ D755: Undo of Claude's own +1
await put("item", item({ id: 1, title: "Undo manga", chapter: 5, lastActivityAt: 111 }));
let start = await get(1);
let r = await call("log_progress", { id: 1 });
check("U1 log_progress answers an undo code", typeof r.undo === "string" && r.undo.includes("."), JSON.stringify(r));
let code = r.undo;
r = await call("undo_progress", { undo: code });
let g = await get(1);
check("U2 undo puts the +1's fields back exactly and removes its session in the same step", r.undone === true && !r.duplicate && sameProgress(g, start) && (await logsOf(1)).length === 0, JSON.stringify([r, g]));
r = await call("undo_progress", { undo: code });
check("U3 the same undo twice undoes once (fixed operation id, the database answers duplicate)", r.undone === true && r.duplicate === true && sameProgress(await get(1), start), JSON.stringify(r));

await put("item", item({ id: 2, title: "Fresh start", status: "UP_NEXT", queueOrder: 3, chapter: 0, startedAt: null }));
r = await call("log_progress", { id: 2 });
check("U4 a first +1 sets the start time", (await get(2)).startedAt > 0);
r = await call("undo_progress", { undo: r.undo });
g = await get(2);
check("U4 and its undo clears it again (the title is as before the +1)", r.undone === true && g.startedAt == null && g.chapter === 0 && g.lastActivityAt == null, JSON.stringify(g));

await put("item", item({ id: 3, title: "Undo e-book", type: "EBOOK", moment: "KOBO", percent: 40, totalMinutes: 600, minutesLeft: 333 }));
start = await get(3);
r = await call("log_progress", { id: 3 });
check("U5 e-book +5% sets the time left from the total", (await get(3)).percent === 45 && (await get(3)).minutesLeft === 330);
r = await call("undo_progress", { undo: r.undo });
check("U5 undo puts percent AND the earlier time left (not a recomputed one) back", r.undone === true && sameProgress(await get(3), start), JSON.stringify(await get(3)));

await put("item", item({ id: 4, title: "Undo series", type: "SERIES", moment: "BEDTIME", season: 1, episode: 3, seasonEpisodes: "3,10" }));
start = await get(4);
r = await call("log_progress", { id: 4 });
check("U6 a +1 at a season's end goes to S2E1", (await get(4)).season === 2 && (await get(4)).episode === 1);
r = await call("undo_progress", { undo: r.undo });
check("U6 undo goes back to S1E3 exactly", r.undone === true && sameProgress(await get(4), start), JSON.stringify(await get(4)));

await put("item", item({ id: 5, title: "Race manga", chapter: 10 }));
r = await call("log_progress", { id: 5 });
code = r.undo;
await other("item", 5, { chapter: 12 }); // a +1 on the phone after Claude's +1
const l5 = (await logsOf(5)).length;
r = await call("undo_progress", { undo: code });
check("U7 a newer +1 elsewhere wins: nothing is undone (progress and session stay)", /changed since/.test(r.error ?? "") && (await get(5)).chapter === 12 && (await logsOf(5)).length === l5, JSON.stringify(r));

await put("item", item({ id: 6, title: "Race note", chapter: 20 }));
r = await call("log_progress", { id: 6 });
await other("item", 6, { note: "edited on the phone", rating: 4 });
r = await call("undo_progress", { undo: r.undo });
g = await get(6);
check("U8 an unrelated edit elsewhere stays; the +1 is still undone", r.undone === true && g.chapter === 20 && g.note === "edited on the phone" && g.rating === 4 && (await logsOf(6)).length === 0, JSON.stringify([r, g]));

await put("item", item({ id: 7, title: "Moved", chapter: 1 }));
r = await call("log_progress", { id: 7 });
code = r.undo;
await other("item", 7, { status: "ON_HOLD", shelf: "" });
r = await call("undo_progress", { undo: code });
check("U9 a title put on hold since: nothing is undone", /changed since/.test(r.error ?? "") && (await get(7)).chapter === 2 && (await logsOf(7)).length === 1, JSON.stringify(r));

await put("item", item({ id: 8, title: "Old session", chapter: 1 }));
r = await call("log_progress", { id: 8 });
code = r.undo;
const realNow = Date.now;
Date.now = () => realNow() + 5 * 60_000 + 2_000;
try { r = await call("undo_progress", { undo: code }); } finally { Date.now = realNow; }
check("U10 after 5 minutes the session stays (the window is taken from the session's own time)", /more than 5 minutes/.test(r.error ?? "") && (await get(8)).chapter === 2 && (await logsOf(8)).length === 1, JSON.stringify(r));

await put("item", item({ id: 9, title: "Forged", chapter: 1 }));
r = await call("log_progress", { id: 9 });
code = r.undo;
const [body, sig] = code.split(".");
const dec = JSON.parse(Buffer.from(body, "base64url").toString());
dec.before.chapter = 900;
const forged = `${Buffer.from(JSON.stringify(dec)).toString("base64url")}.${sig}`;
const bad = [await call("undo_progress", { undo: forged }), await call("undo_progress", { undo: "nonsense" }), await call("undo_progress", { undo: `${body}.${Buffer.from("x".repeat(32)).toString("base64url")}` }), await call("undo_progress", { undo: 42 })];
check("U11 a changed, made-up or badly signed code is refused and changes nothing", bad.every((x) => /isn't valid/.test(x.error ?? "")) && (await get(9)).chapter === 2 && (await logsOf(9)).length === 1, JSON.stringify(bad));

await put("item", item({ id: 11, title: "Deleted session", chapter: 1 }));
r = await call("log_progress", { id: 11 });
code = r.undo;
const lid = (await logsOf(11))[0].id;
await other("log", lid, null, "delete");
r = await call("undo_progress", { undo: code });
check("U12 a session removed elsewhere (e.g. the phone's Undo): nothing to undo, progress stays", /already undone or removed/.test(r.error ?? "") && (await get(11)).chapter === 2, JSON.stringify(r));

await put("item", item({ id: 12, title: "Racing delete", chapter: 1 }));
r = await call("log_progress", { id: 12 });
code = r.undo;
const lid12 = (await logsOf(12))[0].id;
r = await beforeWrite(() => other("log", lid12, null, "delete"), () => call("undo_progress", { undo: code }));
check("U13 a session removed between the read and the Undo request: the database's check refuses it; the +1 stays", !!r.error && (await get(12)).chapter === 2, JSON.stringify([r, await get(12)]));

await put("item", item({ id: 13, title: "Racing edit", chapter: 1 }));
r = await call("log_progress", { id: 13 });
code = r.undo;
r = await beforeWrite(() => other("item", 13, { chapter: 5 }), () => call("undo_progress", { undo: code }));
check("U14 a +1 elsewhere between the read and the write: planned again on the newer title, which wins (nothing undone)", /changed since/.test(r.error ?? "") && (await get(13)).chapter === 5 && (await logsOf(13)).length === 1, JSON.stringify([r, await get(13)]));

// A session another client made has no Claude operation id: even with Claude's own code for another session, a code
// that names it is refused (the code is bound to session, title and time).
await put("item", item({ id: 14, title: "Phone session", chapter: 1 }));
r = await call("log_progress", { id: 14 });
const l14 = (await logsOf(14))[0];
await su("update public.records set data = jsonb_set(data, '{opId}', '\"phone:plus:x\"') where user_id = $1 and kind = 'log' and id = $2", [U, String(l14.id)]);
r = await call("undo_progress", { undo: r.undo });
check("U15 only Claude's own +1 is undone here (a session with another device's operation id is refused)", /stays/.test(r.error ?? "") && (await get(14)).chapter === 2 && (await logsOf(14)).length === 1, JSON.stringify(r));

r = await call("log_progress", { id: 1, operation_id: "dup-1" });
const again = await call("log_progress", { id: 1, operation_id: "dup-1" });
check("U16 a repeated log_progress (duplicate) gives no second undo code", typeof r.undo === "string" && again.duplicate === true && again.undo === undefined, JSON.stringify(again));

// Review fixes (D759)
await su("insert into auth.users(id, email) values ($1, 'c2@test.invalid')", [U2]);
await put("item", item({ id: 15, title: "Other user's code", chapter: 1 }));
r = await call("log_progress", { id: 15 });
code = r.undo;
keyUser = U2;
try { r = await call("undo_progress", { undo: code }); } finally { keyUser = U; }
check("U17 a code made for one user is refused for another (the user is in the signature, not readable in the code)",
  /isn't valid/.test(r.error ?? "") && (await get(15)).chapter === 2 && !Buffer.from(code.split(".")[0], "base64url").toString().includes(U), JSON.stringify(r));
r = await call("undo_progress", { undo: code });
check("U17 the same code still works for its own user", r.undone === true && (await get(15)).chapter === 1, JSON.stringify(r));

await put("item", item({ id: 16, title: "Retry then undo", chapter: 5, lastActivityAt: 1 }));
r = await beforeWrite(() => other("item", 16, { chapter: 6, lastActivityAt: 77 }), () => call("log_progress", { id: 16 }));
check("U18 a +1 elsewhere while log_progress saves: both count", (await get(16)).chapter === 7, JSON.stringify(await get(16)));
r = await call("undo_progress", { undo: r.undo });
g = await get(16);
check("U18 the undo code holds the newer title: Undo goes back to the other device's +1 exactly", r.undone === true && g.chapter === 6 && g.lastActivityAt === 77, JSON.stringify([r, g]));

await put("item", item({ id: 17, title: "Namespace", chapter: 1 }));
r = await call("log_progress", { id: 17 });
code = r.undo;
const lid17 = (await logsOf(17))[0].id;
await call("update_item", { id: 17, changes: { note: "x", chapter: 2 }, operation_id: `undo:${lid17}` });
r = await call("undo_progress", { undo: code });
check("U19 a chosen operation_id like 'undo:<session>' can't block the real Undo (its own namespace)", r.undone === true && (await get(17)).chapter === 1, JSON.stringify(r));

await put("item", item({ id: 18, title: "Session edited", chapter: 1 }));
r = await call("log_progress", { id: 18 });
code = r.undo;
await other("log", (await logsOf(18))[0].id, { minutes: 99 });
r = await call("undo_progress", { undo: code });
check("U20 a session changed elsewhere after Claude logged it is not removed by the old code", /changed on another device/.test(r.error ?? "") && (await get(18)).chapter === 2 && (await logsOf(18))[0].minutes === 99, JSON.stringify(r));

await put("item", item({ id: 19, title: "Clock behind", chapter: 1 }));
r = await call("log_progress", { id: 19 });
code = r.undo;
Date.now = () => realNow() - 2_000;
try { r = await call("undo_progress", { undo: code }); } finally { Date.now = realNow; }
check("U21 a server clock a little behind the session's time still undoes (never 'too old')", r.undone === true && (await get(19)).chapter === 1, JSON.stringify(r));

// ------------------------------------------------------------------ D756: corrections (SET)
await put("item", item({ id: 20, title: "Correct me", chapter: 10, rating: 2 }));
r = await beforeWrite(() => other("item", 20, { chapter: 11, rating: 5, note: "phone" }), () => call("update_item", { id: 20, changes: { chapter: 40 } }));
g = await get(20);
check("S1 a correction over a +1 elsewhere: the correction wins, the other device's rating and note stay", !r.error && g.chapter === 40 && g.rating === 5 && g.note === "phone", JSON.stringify([r, g]));
r = await call("update_item", { id: 20, changes: { chapter: 2 ** 31 } });
check("S2 a number the phone can't hold is refused and nothing is written", /too big/.test(r.error ?? "") && (await get(20)).chapter === 40, JSON.stringify(r));
r = await call("update_item", { id: 20, changes: { chapter: 41 }, operation_id: "set-1" });
await other("item", 20, { chapter: 42, lastActivityAt: Date.now() }); // a real +1 elsewhere (review F1: also its time)
const r2 = await call("update_item", { id: 20, changes: { chapter: 41 }, operation_id: "set-1" });
const r3 = await call("update_item", { id: 20, changes: { chapter: 43 }, operation_id: "set-1" });
check("S3 the same operation_id twice applies once (a later +1 elsewhere stays); another request with it is refused", !r.error && r2.duplicate === true && (await get(20)).chapter === 42 && /different request/.test(r3.error ?? ""), JSON.stringify([r, r2, r3]));
await put("item", item({ id: 21, title: "Old pick", moment: "DECK", type: "GAME", hoursPlayed: 3 }));
await put("item", item({ id: 22, title: "New pick", moment: "DECK", type: "GAME", status: "UP_NEXT", queueOrder: 4, hoursPlayed: 1 }));
r = await call("update_item", { id: 22, changes: { status: "ACTIVE", hoursPlayed: 7.5 } });
check("S4 a correction that also makes the pick moves the old pick to Up next in the same step", !r.error && (await get(22)).status === "ACTIVE" && (await get(22)).hoursPlayed === 7.5 && (await get(21)).status === "UP_NEXT", JSON.stringify([r, await get(21)]));
const s4 = (await logsOf(22)).length;
check("S5 a correction is no session (no log)", s4 === 0);
r = await call("update_item", { id: 22, changes: { note: "plain" } });
const rv = await row("item", 22);
check("S6 a plain edit (no progress) stays a merge (unchanged behaviour)", !r.error && rv.data.note === "plain" && rv.data.hoursPlayed === 7.5);

// ------------------------------------------------------------------ D757: own length
await put("item", { ...item({ id: 30, title: "Length game", moment: "DECK", type: "GAME", status: "UP_NEXT", queueOrder: 9 }), length: { minutes: 500, source: "igdb", confidence: "MEDIUM", at: 5 } });
r = await call("update_item", { id: 30, changes: { ownLength: 600 } });
g = await get(30);
check("L1 ownLength sets the phone's manual length and remembers the look-up", !r.error && r.ownLength === 600 && g.length.minutes === 600 && g.length.source === "manual" && g.length.confidence === "HIGH" && g.length.found?.source === "igdb" && g.length.found?.minutes === 500, JSON.stringify(g.length));
r = await call("update_item", { id: 30, changes: { ownLength: null } });
g = await get(30);
check("L2 ownLength null clears it: back to the look-up", !r.error && r.ownLength === null && Object.keys(g.length).length === 4 && g.length.minutes === 500 && g.length.source === "igdb" && g.length.confidence === "MEDIUM" && g.length.at === 5, JSON.stringify(g.length));
r = await call("update_item", { id: 30, changes: { ownLength: null } });
check("L3 clearing when nothing of yours is left changes nothing", /no own length to clear/.test(r.error ?? "") && (await get(30)).length.source === "igdb", JSON.stringify(r));
const badL = [await call("update_item", { id: 30, changes: { ownLength: 0 } }), await call("update_item", { id: 30, changes: { ownLength: 120001 } }), await call("update_item", { id: 30, changes: { ownLength: 1.5 } }), await call("update_item", { id: 30, changes: { length: { minutes: 9 } } }),
  await call("update_item", { id: 30, changes: { ownLength: true } }), await call("update_item", { id: 30, changes: { ownLength: [5] } }), await call("update_item", { id: 30, changes: { ownLength: "1e3" } })];
check("L4 a length outside 1 minute to 2000 hours, true, a list, other text, or a raw length, is refused", badL.every((x) => !!x.error) && (await get(30)).length.source === "igdb", JSON.stringify(badL));
await put("item", { ...item({ id: 31, title: "Odd length", status: "UP_NEXT", queueOrder: 10 }), length: { minutes: "lots" } });
r = await call("update_item", { id: 31, changes: { ownLength: 60 } });
check("L5 a length the phone couldn't read is never edited here", /only be changed on your phone/.test(r.error ?? "") && (await get(31)).length.minutes === "lots", JSON.stringify(r));
r = await beforeWrite(() => other("item", 30, { length: { minutes: 450, source: "hltb", at: 9 } }), () => call("update_item", { id: 30, changes: { ownLength: 90 } }));
g = await get(30);
check("L6 a look-up that lands meanwhile is kept as the remembered look-up", !r.error && g.length.minutes === 90 && g.length.found?.source === "hltb", JSON.stringify(g.length));

// ------------------------------------------------------------------ ChatGPT closeout (8.3 BLOCK, F01-F05)
await put("item", item({ id: 40, title: "Retry note", chapter: 41, note: "x" }));
r = await call("update_item", { id: 40, changes: { chapter: 41, note: "old" }, operation_id: "f01-a" });
await other("item", 40, { note: "newer", lastActivityAt: Date.now() });
const f01a = await call("update_item", { id: 40, changes: { chapter: 41, note: "old" }, operation_id: "f01-a" });
check("F01 an explicit operation_id with progress already as asked is still one operation: its retry is a duplicate and keeps the newer note",
  !r.error && f01a.duplicate === true && (await get(40)).note === "newer" && (await get(40)).chapter === 41, JSON.stringify([r, f01a, await get(40)]));
await put("item", item({ id: 41, title: "Retry then plus", chapter: 41 }));
r = await call("update_item", { id: 41, changes: { chapter: 41, note: "a" }, operation_id: "f01-b" });
await other("item", 41, { chapter: 42, lastActivityAt: Date.now() });
const f01b = await call("update_item", { id: 41, changes: { chapter: 41, note: "a" }, operation_id: "f01-b" });
const f01c = await call("update_item", { id: 41, changes: { chapter: 41, note: "b" }, operation_id: "f01-b" });
check("F01 matching progress, then a +1 elsewhere: the retry is a duplicate (the +1 stays); the same id for another request is refused",
  f01b.duplicate === true && (await get(41)).chapter === 42 && (await get(41)).note === "a" && /different request/.test(f01c.error ?? ""), JSON.stringify([f01b, f01c, await get(41)]));
await put("item", item({ id: 42, title: "Plain merge", chapter: 3, note: "x" }));
r = await call("update_item", { id: 42, changes: { note: "y" } });
check("F01 an ordinary edit without operation_id stays a merge", !r.error && (await get(42)).note === "y" && (await get(42)).chapter === 3, JSON.stringify(r));

await put("item", item({ id: 43, title: "Session id", chapter: 1 }));
r = await call("log_progress", { id: 43, operation_id: "caller-text-xyz" });
code = r.undo;
check("F03 the undo code never shows the caller's operation id text", !Buffer.from(code.split(".")[0], "base64url").toString().includes("caller-text-xyz"));
await su("update public.records set data = jsonb_set(data, '{opId}', '\"claude:other\"') where user_id = $1 and kind = 'log' and id = $2", [U, String((await logsOf(43))[0].id)]);
r = await call("undo_progress", { undo: code });
check("F03 a session whose Claude operation id changed (claude:A -> claude:B) is not the one the code names", /stays/.test(r.error ?? "") && (await get(43)).chapter === 2 && (await logsOf(43)).length === 1, JSON.stringify(r));

await put("item", item({ id: 44, title: "Undo then stale plus", chapter: 1 }));
r = await call("log_progress", { id: 44 });
code = r.undo;
const staleRev = +(await row("item", 44)).rev;
r = await call("undo_progress", { undo: code });
const head44 = (await su("select epoch from public.sync_heads where user_id = $1", [U])).rows[0];
const late = await asService((c) => c.query("select public.hobbies_write(p_writes => $1::jsonb, p_atomic => true, p_epoch => $2, p_device => 'phoneA', p_source => 'phone', p_user => $3::uuid) as r",
  [JSON.stringify([{ kind: "item", id: "44", mode: "replace", base_rev: staleRev, data: { ...item({ id: 44, title: "Undo then stale plus" }), chapter: 3 } }]), head44?.epoch ?? null, U])).then((x) => x.rows[0].r.status);
check("Reverse order: Undo first, then a +1 planned on the title before the Undo: the late write is refused (compare-and-set), the Undo stands",
  r.undone === true && late === "conflict" && (await get(44)).chapter === 1, JSON.stringify([r, late, await get(44)]));

await put("item", { ...item({ id: 45, title: "Clear twice", status: "UP_NEXT", queueOrder: 40 }), length: { minutes: 500, source: "igdb", at: 5 } });
await call("update_item", { id: 45, changes: { ownLength: 600 } });
r = await call("update_item", { id: 45, changes: { ownLength: null }, operation_id: "f04-clear" });
await other("item", 45, { length: { minutes: 700, source: "manual", confidence: "HIGH", at: 9, found: { minutes: 500, source: "igdb", at: 5 } } });
const f04 = await call("update_item", { id: 45, changes: { ownLength: null }, operation_id: "f04-clear" });
check("F04 a retried clear is a duplicate success and keeps the newer own length set elsewhere",
  !r.error && f04.duplicate === true && (await get(45)).length.minutes === 700, JSON.stringify([r, f04, (await get(45)).length]));
await put("item", { ...item({ id: 48, title: "Clear retried at once", status: "UP_NEXT", queueOrder: 42 }), length: { minutes: 500, source: "igdb", at: 5 } });
await call("update_item", { id: 48, changes: { ownLength: 600 } });
r = await call("update_item", { id: 48, changes: { ownLength: null }, operation_id: "f04-again" });
const f04b = await call("update_item", { id: 48, changes: { ownLength: null }, operation_id: "f04-again" });
check("F04 the same clear retried right away (nothing of yours left now) is a duplicate success, not a refusal",
  !r.error && f04b.duplicate === true && (await get(48)).length.source === "igdb", JSON.stringify([r, f04b]));
await put("item", { ...item({ id: 47, title: "Nothing to clear", status: "UP_NEXT", queueOrder: 41 }), length: { minutes: 50, source: "igdb", at: 5 } });
r = await call("update_item", { id: 47, changes: { ownLength: null }, operation_id: "f04-new" });
check("F04 a genuinely new clear with nothing of yours to clear still refuses", /no own length to clear/.test(r.error ?? "") && (await get(47)).length.source === "igdb", JSON.stringify(r));

r = [await call("update_item", { id: 47, changes: { ownLength: "" } }), await call("update_item", { id: 47, changes: { ownLength: "clear" } })];
check("F05 only null clears: \"\" and \"clear\" are refused", r.every((x) => /ownLength/.test(x.error ?? "")), JSON.stringify(r));

await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
console.log(fail === 0 ? `PASS: P7-05e connector Undo, corrections and own length on the isolated database (${rpcCalls} database function calls)` : `${fail} FAILURES`);
process.exit(fail ? 1 : 0);

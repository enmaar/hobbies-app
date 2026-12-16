// B04b: runs the REAL Claude connector (supabase/functions/hobbies-mcp/index.ts) against the REAL database functions on
// an ISOLATED, throwaway PostgreSQL (made-up user, synthetic data). Only the HTTP layer of PostgREST is imitated here:
// "records?..." reads become SQL selects, "rpc/<fn>" calls become SQL function calls as the service role (as the
// connector's service key does). Never point this at the live project: it creates and drops its own database.
//   PGHOST/PGPORT/PGUSER/PGPASSWORD — a throwaway server (CI: the postgres:16 service container).
//   node supabase/tests/connector-db.test.mjs        (replaces the B04a in-memory scripts/connector-check.mjs)
import pg from "pg";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_b04b_conn_${process.pid}`;
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };
const U = "33333333-3333-4333-8333-333333333333";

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
globalThis.Deno = { env: { get: (k) => (k === "SUPABASE_URL" ? "http://db.invalid" : "service-key") }, serve: (h) => { handler = h; } };
globalThis.fetch = async (url, init = {}) => {
  const u = new URL(url);
  const path = u.pathname.replace("/rest/v1/", "");
  const q = u.searchParams;
  const ok = (body) => new Response(body == null ? "" : JSON.stringify(body), { status: 200 });
  const err = (status, text) => new Response(text, { status });
  if (path === "claude_keys") return ok(init.method === "PATCH" ? null : [{ user_id: U }]);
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

// P4-03 (D100): Kobo reading is off by default now. These older checks use Kobo titles, so the profile says it is on (as
// the phone sends it once the user switches it on); the P4-03 section below switches it off.
await put("prefs", { id: "main", "ui.momentOn.KOBO": true });

// ------------------------------------------------------------------ B04a behaviour, now through the safe writes
await put("item", item({ id: 10, title: "Book", type: "EBOOK", moment: "KOBO", percent: 12, totalMinutes: 600 }));
let r = await call("log_progress", { id: 10 });
check("e-book +5% logs 20 minutes and 5 units (same as the phone)", r.logged?.minutes === 20 && r.logged?.units === 5 && (await get(10)).percent === 17, JSON.stringify(r));
r = await call("log_progress", { id: 10, operation_id: "op-1" });
const before = (await logs()).length;
r = await call("log_progress", { id: 10, operation_id: "op-1" });
check("4 a retried call with the same operation_id adds nothing (checked by the database)", r.duplicate === true && (await logs()).length === before && (await get(10)).percent === 22, JSON.stringify(r));
r = await call("log_progress", { id: 10, operation_id: "op-1", amount: 3 });
check("5 the same operation_id for a different request is refused", /different request/.test(r.error ?? "") && (await get(10)).percent === 22, JSON.stringify(r));
r = await call("log_progress", { id: 10, amount: -3 });
check("a negative amount is refused and changes nothing", !!r.error && (await get(10)).percent === 22 && (await logs()).length === before);
await put("item", item({ id: 11, title: "Done book", type: "EBOOK", moment: "KOBO", percent: 100, status: "UP_NEXT" }));
r = await call("log_progress", { id: 11 });
check("an e-book at 100% logs nothing", !!r.error && (await logs()).filter((l) => l.itemId === 11).length === 0);
await put("item", item({ id: 12, title: "Last", type: "EBOOK", moment: "KOBO", percent: 98, status: "UP_NEXT" }));
r = await call("log_progress", { id: 12 });
check("partial final step: 98% + 5 = 2% and 8 minutes", r.logged?.units === 2 && r.logged?.minutes === 8 && (await get(12)).percent === 100, JSON.stringify(r));

failNextRpc = true;
const c0 = (await logs()).length, p0 = (await get(10)).percent;
r = await call("log_progress", { id: 10 });
check("12 a failed write leaves neither the progress nor a log", !!r.error && (await logs()).length === c0 && (await get(10)).percent === p0);

// ------------------------------------------------------------------ B04b: concurrency with the phone
await put("item", item({ id: 15, title: "Manga X", status: "UP_NEXT", chapter: 10, queueOrder: 5 }));
const origFetch = globalThis.fetch;
let raced = false;
globalThis.fetch = async (url, init) => {
  // The phone's +1 lands between Claude's read and Claude's write.
  if (!raced && String(url).includes("rpc/hobbies_write")) { raced = true; await phonePlus(15); }
  return origFetch(url, init);
};
r = await call("log_progress", { id: 15 });
globalThis.fetch = origFetch;
check("8 a +1 from the phone between Claude's read and write: both count", (await get(15)).chapter === 12, JSON.stringify(await get(15)));

await put("item", item({ id: 16, title: "Gone", status: "UP_NEXT", queueOrder: 6 }));
await asService((c) => c.query("select public.hobbies_write(p_writes => $1::jsonb, p_atomic => false, p_device => 'phoneA', p_user => $2::uuid)", [JSON.stringify([{ kind: "item", id: "16", mode: "delete" }]), U]));
r = await call("update_item", { id: 16, changes: { title: "Back?" } });
check("19 a deleted title can't be brought back by Claude", !!r.error && !(await get(16)), JSON.stringify(r));

await put("item", item({ id: 17, title: "Rename me", status: "UP_NEXT", queueOrder: 7, chapter: 3 }));
r = await call("update_item", { id: 17, changes: { title: "Renamed" } });
await phonePlus(17);
check("11 Claude's edit and the phone's +1 both stay", (await get(17)).title === "Renamed" && (await get(17)).chapter === 4, JSON.stringify(await get(17)));

// ------------------------------------------------------------------ finish
await put("item", item({ id: 20, title: "Manga A", status: "ACTIVE" }));
await put("item", item({ id: 21, title: "Manga B", status: "UP_NEXT", queueOrder: 2, startedAt: null }));
await put("item", item({ id: 22, title: "Manga C", status: "UP_NEXT", queueOrder: 1, startedAt: null }));
r = await call("finish_item", { id: 20 });
check("finish promotes the first of Up next", r.newCurrentPick === "Manga C" && (await get(22)).status === "ACTIVE" && (await get(21)).status === "UP_NEXT", JSON.stringify(r));
const f0 = (await logs()).filter((l) => l.kind === "FINISH").length;
r = await call("finish_item", { id: 20 });
check("finishing again: no second FINISH log, no second promotion", r.alreadyFinished === true && (await logs()).filter((l) => l.kind === "FINISH").length === f0 && (await get(21)).status === "UP_NEXT", JSON.stringify(r));
const actives = (await su("select count(*)::int n from public.records where user_id = $1 and kind = 'item' and not deleted and data->>'moment' = 'QUICK' and data->>'status' = 'ACTIVE'", [U])).rows[0].n;
check("10 one current pick per moment after finishing", actives === 1, String(actives));

await put("item", item({ id: 30, title: "Show", type: "SERIES", moment: "BEDTIME", status: "ACTIVE" }));
await put("item", item({ id: 31, title: "Next show", type: "SERIES", moment: "BEDTIME", status: "UP_NEXT", startedAt: null }));
r = await call("finish_item", { id: 30 });
check("Bedtime: the next show is not started, it waits in Up next", r.newCurrentPick === null && r.upNext === "Next show" && (await get(31)).status === "UP_NEXT", JSON.stringify(r));

await put("item", item({ id: 40, title: "Empty", moment: "DECK", type: "GAME", status: "ACTIVE" }));
r = await call("finish_item", { id: 40 });
check("finish with an empty queue", r.newCurrentPick === null && (await get(40)).status === "FINISHED" && (await get(40)).percent === 100, JSON.stringify(r));

// B17: the favourite quote travels with the finish, can be cleared later ("" so the removal syncs), and finishing only
// goes through finish_item (update_item / set_current_pick never finish a title without its FINISH log).
await put("item", item({ id: 50, title: "Quote book", moment: "KOBO", type: "EBOOK", status: "ACTIVE" }));
r = await call("finish_item", { id: 50, rating: 5, note: "Lovely", quote: "  So it goes.  " });
check("B17 finish keeps rating, note and quote", (await get(50)).quote === "So it goes." && (await get(50)).rating === 5 && (await get(50)).note === "Lovely", JSON.stringify(await get(50)));
r = await call("update_item", { id: 50, changes: { quote: "" } });
check("B17 a cleared quote is stored as an empty text", (await get(50)).quote === "" && (await get(50)).status === "FINISHED", JSON.stringify(await get(50)));
await put("item", item({ id: 51, title: "No quote", moment: "KOBO", type: "EBOOK", status: "UP_NEXT", startedAt: null }));
r = await call("update_item", { id: 51, changes: { quote: "" } });
check("B17 no quote field appears on a title that never had one", !("quote" in (await get(51))), JSON.stringify(await get(51)));
const fin51 = (await logs()).filter((l) => l.kind === "FINISH").length;
r = await call("update_item", { id: 51, changes: { status: "FINISHED" } });
check("B17 update_item refuses to finish (finish_item is the one path)", !!r.error && (await get(51)).status === "UP_NEXT" && (await logs()).filter((l) => l.kind === "FINISH").length === fin51, JSON.stringify(r));
await put("item", item({ id: 52, title: "Current book", moment: "KOBO", type: "EBOOK", status: "ACTIVE" }));
r = await call("set_current_pick", { id: 51, previous: "FINISHED" });
check("B17 set_current_pick won't finish the old pick without finish_item", !!r.error && (await get(51)).status === "UP_NEXT" && (await get(52)).status === "ACTIVE", JSON.stringify(r));
// B17 closeout F04 (D60): start_next no longer exists. An ordinary moment always promotes, Bedtime never promotes at finish.
await put("item", item({ id: 53, title: "Deck boss", moment: "DECK", type: "GAME", status: "ACTIVE" }));
await put("item", item({ id: 54, title: "Deck next", moment: "DECK", type: "GAME", status: "UP_NEXT", queueOrder: 0, startedAt: null }));
r = await call("finish_item", { id: 53, start_next: false });
check("B17 F04 start_next:false can't stop the D60 promotion", (await get(53)).status === "FINISHED" && (await get(54)).status === "ACTIVE" && r.newCurrentPick === "Deck next", JSON.stringify(r));
await put("item", item({ id: 55, title: "Bed show", moment: "BEDTIME", type: "SERIES", status: "ACTIVE" }));
await put("item", item({ id: 56, title: "Bed next", moment: "BEDTIME", type: "SERIES", status: "UP_NEXT", queueOrder: 0, startedAt: null }));
r = await call("finish_item", { id: 55, start_next: true });
check("B17 F04 start_next:true can't start a show at Bedtime", (await get(55)).status === "FINISHED" && (await get(56)).status === "UP_NEXT" && r.newCurrentPick === null, JSON.stringify(r));
// B18: Someday titles are ON_HOLD with shelf SOMEDAY: never promoted by a finish; shelf and favourite round-trip.
await put("item", item({ id: 60, title: "Car book", moment: "CAR", type: "AUDIOBOOK", status: "ACTIVE" }));
await put("item", item({ id: 61, title: "Someday book", moment: "CAR", type: "AUDIOBOOK", status: "ON_HOLD", shelf: "SOMEDAY", startedAt: null }));
r = await call("finish_item", { id: 60 });
check("B18 a Someday title is never promoted to current pick", r.newCurrentPick === null && (await get(61)).status === "ON_HOLD" && (await get(61)).shelf === "SOMEDAY", JSON.stringify(r));
r = await call("list_items", { moment: "CAR" });
check("B18 briefs show the shelf (Someday)", r.items?.find((x) => x.id === 61)?.shelf === "SOMEDAY", JSON.stringify(r));
r = await call("update_item", { id: 61, changes: { favorite: true, status: "UP_NEXT", shelf: "" } });
check("B18 favourite and leaving Someday are saved", (await get(61)).favorite === true && (await get(61)).status === "UP_NEXT" && (await get(61)).shelf === "", JSON.stringify(await get(61)));
r = await call("update_item", { id: 61, changes: { shelf: "LATER" } });
check("B18 an unknown shelf is refused", !!r.error && (await get(61)).shelf === "", JSON.stringify(r));
r = await call("update_item", { id: 61, changes: { favorite: false } });
check("B18 un-favouriting stores false (so it syncs)", (await get(61)).favorite === false, JSON.stringify(await get(61)));
// B18 closeout F03: shelves are normalised without the caller sending shelf: "" by hand.
await put("item", item({ id: 62, title: "Car queue 1", moment: "CAR", type: "AUDIOBOOK", status: "UP_NEXT", queueOrder: 5, startedAt: null }));
await put("item", item({ id: 63, title: "Car someday", moment: "CAR", type: "AUDIOBOOK", status: "ON_HOLD", shelf: "SOMEDAY", queueOrder: 0, startedAt: null }));
r = await call("update_item", { id: 63, changes: { status: "UP_NEXT" } });
check("B18 F03 Someday to Up next via Claude clears the shelf and goes to the end of the queue", (await get(63)).status === "UP_NEXT" && (await get(63)).shelf === "" && (await get(63)).queueOrder > (await get(62)).queueOrder, JSON.stringify(await get(63)));
r = await call("update_item", { id: 63, changes: { status: "ON_HOLD" } });
check("B18 F03 plain On hold is Paused (no old shelf comes back)", (await get(63)).status === "ON_HOLD" && (await get(63)).shelf === "", JSON.stringify(await get(63)));
r = await call("update_item", { id: 63, changes: { shelf: "ABANDONED" } });
check("B18 F03 asking only for a shelf moves the title there", (await get(63)).status === "ON_HOLD" && (await get(63)).shelf === "ABANDONED", JSON.stringify(await get(63)));
r = await call("set_current_pick", { id: 63 });
check("B18 F03 set_current_pick from Abandoned clears the shelf", (await get(63)).status === "ACTIVE" && (await get(63)).shelf === "", JSON.stringify(await get(63)));
await put("item", item({ id: 64, title: "Stale shelf", moment: "CAR", type: "AUDIOBOOK", status: "UP_NEXT", shelf: "SOMEDAY", queueOrder: 9, startedAt: null }));
await put("item", { ...(await get(63)), shelf: "ABANDONED" }); // a stale shelf left by an older client
r = await call("set_current_pick", { id: 64, previous: "ON_HOLD" });
const g63 = await get(63), g64 = await get(64);
check("B18 F03 an old pick put on hold by set_current_pick is Paused; the new pick has no stale shelf", g63.status === "ON_HOLD" && g63.shelf === "" && g64.status === "ACTIVE" && g64.shelf === "", JSON.stringify([g63, g64]));
r = await call("update_item", { id: 64, changes: { status: "UP_NEXT" } });
check("B18 F03 leaving the current pick for Up next goes to the end of the queue", (await get(64)).status === "UP_NEXT" && (await get(64)).queueOrder > (await get(62)).queueOrder, JSON.stringify(await get(64)));
// B18 final closeout C01: an explicit status ON_HOLD (no shelf given) is Paused, also from Someday or Abandoned.
await put("item", item({ id: 70, title: "C01 someday", moment: "KOBO", type: "EBOOK", status: "ON_HOLD", shelf: "SOMEDAY", startedAt: null }));
await put("item", item({ id: 71, title: "C01 abandoned", moment: "KOBO", type: "EBOOK", status: "ON_HOLD", shelf: "ABANDONED", startedAt: null }));
r = await call("update_item", { id: 70, changes: { status: "ON_HOLD" } });
check("B18 C01 Someday -> Paused with status ON_HOLD alone", (await get(70)).status === "ON_HOLD" && (await get(70)).shelf === "", JSON.stringify(await get(70)));
r = await call("update_item", { id: 71, changes: { status: "ON_HOLD", note: "later" } });
check("B18 C01 Abandoned -> Paused with status ON_HOLD alone", (await get(71)).status === "ON_HOLD" && (await get(71)).shelf === "" && (await get(71)).note === "later", JSON.stringify(await get(71)));
await put("item", item({ id: 72, title: "C01 keep", moment: "KOBO", type: "EBOOK", status: "ON_HOLD", shelf: "SOMEDAY", startedAt: null }));
r = await call("update_item", { id: 72, changes: { note: "a note", favorite: true, title: "C01 kept", percent: 10 } });
check("B18 C01 edits that don't name the status keep the shelf", (await get(72)).shelf === "SOMEDAY" && (await get(72)).status === "ON_HOLD" && (await get(72)).title === "C01 kept" && (await get(72)).percent === 10, JSON.stringify(await get(72)));

// B18 final closeout C02: log_progress takes no session on Someday or Abandoned titles; Paused still does.
const rowOf = async (id) => (await su("select data, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [U, String(id)])).rows[0];
await put("item", item({ id: 73, title: "C02 someday", status: "ON_HOLD", shelf: "SOMEDAY", chapter: 4, startedAt: null }));
await put("item", item({ id: 74, title: "C02 abandoned", status: "ON_HOLD", shelf: "ABANDONED", chapter: 9 }));
for (const id of [73, 74]) {
  const before = await rowOf(id); const n0 = (await logs()).length;
  r = await call("log_progress", { id, operation_id: `c02-${id}` });
  const after = await rowOf(id);
  check(`B18 C02 log_progress refused on ${before.data.shelf}: title, change number and logs unchanged`, !!r.error && JSON.stringify(after.data) === JSON.stringify(before.data) && +after.rev === +before.rev && (await logs()).length === n0 && !(await logs()).some((l) => l.itemId === id), JSON.stringify(r));
  r = await call("log_progress", { id, amount: 3, minutes: 30 });
  check(`B18 C02 an amount with minutes is refused too (${before.data.shelf})`, !!r.error && (await get(id)).chapter === before.data.chapter && (await logs()).length === n0, JSON.stringify(r));
}
// B21 closeout F04: a Caught up title (the phone's shelf for a title still running) takes no session either; its shelf is
// reported as CAUGHT_UP (not Paused) and kept by edits that don't name the status; an explicit finish still works.
await put("item", item({ id: 76, title: "F04 caught up", status: "ON_HOLD", shelf: "CAUGHT_UP", chapter: 12, startedAt: null }));
{
  const before = await rowOf(76); const n0 = (await logs()).length;
  r = await call("log_progress", { id: 76, operation_id: "f04-76" });
  const after = await rowOf(76);
  check("B21 F04 log_progress refused on CAUGHT_UP: title, change number and logs unchanged", !!r.error && /caught up/.test(r.error) && JSON.stringify(after.data) === JSON.stringify(before.data) && +after.rev === +before.rev && (await logs()).length === n0, JSON.stringify(r));
  r = await call("get_item", { id: 76 });
  check("B21 F04 get_item reports the Caught up shelf", JSON.stringify(r).includes("CAUGHT_UP"), JSON.stringify(r).slice(0, 300));
  r = await call("update_item", { id: 76, changes: { note: "waiting for vol. 30" } });
  check("B21 F04 an edit that doesn't name the status keeps Caught up", (await get(76)).shelf === "CAUGHT_UP" && (await get(76)).status === "ON_HOLD" && (await get(76)).note === "waiting for vol. 30", JSON.stringify(await get(76)));
  r = await call("finish_item", { id: 76 });
  check("B21 F04 an explicit finish still works from Caught up", !r.error && (await get(76)).status === "FINISHED", JSON.stringify(r));
}
await put("item", item({ id: 75, title: "C02 paused", status: "ON_HOLD", shelf: "", chapter: 1 }));
r = await call("log_progress", { id: 75, operation_id: "c02-replay" });
check("B18 C02 a Paused title still takes a session", !r.error && (await get(75)).chapter === 2 && (await logs()).filter((l) => l.itemId === 75).length === 1, JSON.stringify(r));
r = await call("update_item", { id: 75, changes: { shelf: "ABANDONED" } });
// B18 final closeout C03: after the title is set aside, only the SAME request (operation id + request hash, as the
// database checks it) is a duplicate; the same id for another amount, other minutes or another title is refused.
// None of these writes anything: same titles, logs, operation records and change number (so no reward either).
const state = async () => JSON.stringify([
  (await su("select id, data, rev from public.records where user_id = $1 and not deleted order by kind, id", [U])).rows,
  (await su("select op_id, op_hash, epoch from public.sync_ops where user_id = $1 order by op_id", [U])).rows,
  (await su("select rev from public.sync_heads where user_id = $1", [U])).rows,
]);
let s0 = await state();
r = await call("log_progress", { id: 75, operation_id: "c02-replay" });
check("B18 C03 the identical retry after abandonment is a duplicate and changes nothing", r.duplicate === true && (await state()) === s0, JSON.stringify(r));
r = await call("log_progress", { id: 75, operation_id: "c02-replay", amount: 2 });
check("B18 C03 same id with a different amount is refused, nothing changes", !!r.error && /different request/.test(r.error) && (await state()) === s0, JSON.stringify(r));
r = await call("log_progress", { id: 75, operation_id: "c02-replay", minutes: 30 });
check("B18 C03 same id with different minutes is refused, nothing changes", !!r.error && /different request/.test(r.error) && (await state()) === s0, JSON.stringify(r));
r = await call("log_progress", { id: 73, operation_id: "c02-replay" });
check("B18 C03 same id for a different (Someday) title is refused, nothing changes", !!r.error && /different request/.test(r.error) && (await state()) === s0, JSON.stringify(r));
r = await call("log_progress", { id: 62, operation_id: "c02-replay" });
check("B18 C03 same id for a different title that is not set aside is refused too", !!r.error && /different request/.test(r.error), JSON.stringify(r));
s0 = await state();
r = await call("log_progress", { id: 75, operation_id: "c02-new" });
check("B18 C02 a new session on it is refused and records no operation", !!r.error && /abandoned/.test(r.error) && (await state()) === s0, JSON.stringify(r));
r = await call("log_progress", { id: 75, operation_id: "c02-new" });
check("B18 C03 ...so the same new id is still refused the same way (not a duplicate)", !!r.error && /abandoned/.test(r.error) && (await state()) === s0, JSON.stringify(r));
// Conflict retry: the phone sets the title aside between Claude's read and Claude's write; the replanned write is refused.
await put("item", item({ id: 76, title: "C02 race", status: "UP_NEXT", chapter: 5, queueOrder: 7 }));
async function phoneSetAside(id) {
  const row = await rowOf(id);
  const head = (await su("select epoch from public.sync_heads where user_id = $1", [U])).rows[0];
  return asService((c) => c.query("select public.hobbies_write(p_writes => $1::jsonb, p_atomic => true, p_op_id => $2, p_op_hash => 'h', p_epoch => $3, p_device => 'phoneA', p_source => 'phone', p_user => $4::uuid) as r",
    [JSON.stringify([{ kind: "item", id: String(id), mode: "replace", base_rev: +row.rev, data: { ...row.data, status: "ON_HOLD", shelf: "SOMEDAY" } }]), `phone:move:${Math.random()}`, head?.epoch ?? null, U])).then((x) => x.rows[0].r.status);
}
let racedC02 = false; let raceWrites = 0;
globalThis.fetch = async (url, init) => {
  if (String(url).includes("rpc/hobbies_write")) { raceWrites++; if (!racedC02) { racedC02 = true; await phoneSetAside(76); } }
  return origFetch(url, init);
};
const n76 = (await logs()).length;
r = await call("log_progress", { id: 76 });
globalThis.fetch = origFetch;
check("B18 C02 set aside during Claude's write: the conflict retry is refused, no progress and no log", !!r.error && (await get(76)).chapter === 5 && (await get(76)).shelf === "SOMEDAY" && (await logs()).length === n76 && raceWrites === 1, JSON.stringify([r, raceWrites]));
r = await call("finish_item", { id: 74 });
check("B18 C02 a deliberate finish of an abandoned title still works", (await get(74)).status === "FINISHED" && (await logs()).filter((l) => l.itemId === 74 && l.kind === "FINISH").length === 1, JSON.stringify(r));
r = await call("update_item", { id: 73, changes: { chapter: 6 } });
check("B18 C02 a progress correction on a Someday title still works (no session)", (await get(73)).chapter === 6 && (await get(73)).shelf === "SOMEDAY" && !(await logs()).some((l) => l.itemId === 73), JSON.stringify(await get(73)));
const tools = await listTools();
check("B17 F04 finish_item has no start_next option", tools && !JSON.stringify(tools.find((t) => t.name === "finish_item")?.inputSchema ?? {}).includes("start_next"), "schema");

// get_overview: the daily goal counts different moments (B03b rule), on the time zone the phone reported.
await su("delete from public.records where user_id = $1 and kind = 'log'", [U]);
const now = Date.now();
for (const [i, m] of [[1, "QUICK"], [2, "QUICK"], [3, "QUICK"], [4, "KOBO"]]) await put("log", { id: 900 + i, itemId: 1, moment: m, type: "MANGA", at: now - i * 1000, minutes: 6, units: 1, kind: "PLUS" });
await put("status", { id: "phone", timeZone: "UTC" });
r = await call("get_overview", {});
const sameGameDay = new Date(now).getUTCHours() >= 4 || new Date(now - 5000).getUTCHours() < 4;
check("get_overview: daily goal counts 2 different moments for 4 logs", !sameGameDay || (r.today?.momentsDone === 2 && r.today?.sessions === 4), JSON.stringify(r.today));

// ------------------------------------------------------------------ the hero stays the phone's
await put("rpg", { id: "hero", heroClass: "MONK", seed: 9007199254740993n.toString(), gold: 5 });
await asService((c) => c.query("update public.sync_heads set hero_writer = 'phoneA' where user_id = $1", [U]));
const heroBefore = (await su("select data::text t from public.records where user_id = $1 and kind = 'rpg'", [U])).rows[0].t;
r = await call("get_hero", {});
check("6 Claude reads the hero, never writes it", (await su("select data::text t from public.records where user_id = $1 and kind = 'rpg'", [U])).rows[0].t === heroBefore);

// ------------------------------------------------------------------ settings and deleting
r = await call("update_settings", { changes: { dailyGoal: 4 } });
const prefs = (await su("select data from public.records where user_id = $1 and kind = 'prefs'", [U])).rows[0]?.data;
check("settings are saved through the safe writes", prefs?.dailyGoal === 4, JSON.stringify(r));
r = await call("delete_item", { id: 10 });
const left = (await su("select count(*)::int n from public.records where user_id = $1 and kind = 'log' and not deleted and data->>'itemId' = '10'", [U])).rows[0].n;
check("deleting a title deletes its sessions in the same step", !r.error && left === 0 && !(await get(10)), JSON.stringify(r));

// ------------------------------------------------------------------ P4-03: Kobo switched off (D100-D104)
{
  const cur = (await su("select data from public.records where user_id = $1 and kind = 'prefs'", [U])).rows[0]?.data ?? { id: "main" };
  await put("prefs", { ...cur, "ui.momentOn.KOBO": false });
  await put("item", item({ id: 60, title: "Archived pick", type: "EBOOK", moment: "KOBO", status: "ON_HOLD", shelf: "ARCHIVED_PICK", percent: 40 }));
  await put("item", item({ id: 61, title: "Archived next", type: "EBOOK", moment: "KOBO", status: "ON_HOLD", shelf: "ARCHIVED", queueOrder: 3, startedAt: null }));
  await put("item", item({ id: 62, title: "Kobo someday", type: "EBOOK", moment: "KOBO", status: "ON_HOLD", shelf: "SOMEDAY", startedAt: null }));
  r = await call("list_items", { moment: "KOBO" });
  const sh = Object.fromEntries((r.items ?? []).map((i) => [i.id, i.shelf]));
  check("P4-03 archived titles show as ARCHIVED", sh[60] === "ARCHIVED" && sh[61] === "ARCHIVED" && sh[62] === "SOMEDAY", JSON.stringify(r));
  r = await call("get_overview", {});
  const kobo = r.moments?.find((m) => m.moment === "KOBO");
  check("P4-03 overview says Kobo is switched off, with its archived count", kobo?.switchedOff === true && kobo?.archived === 2, JSON.stringify(kobo)); // (older Kobo titles of this test: the phone archives them, not Claude)
  const logs0 = (await logs()).length;
  r = await call("log_progress", { id: 60 });
  check("P4-03 no session on an archived title", /switched off/.test(r.error ?? "") && (await get(60)).percent === 40 && (await logs()).length === logs0, JSON.stringify(r));
  r = await call("set_current_pick", { id: 62 });
  check("P4-03 no current pick in a switched-off moment", /switched off/.test(r.error ?? "") && (await get(62)).status === "ON_HOLD", JSON.stringify(r));
  r = await call("update_item", { id: 61, changes: { status: "UP_NEXT" } });
  check("P4-03 no Up next in a switched-off moment", /switched off/.test(r.error ?? "") && (await get(61)).shelf === "ARCHIVED", JSON.stringify(r));
  r = await call("update_item", { id: 62, changes: { shelf: "ARCHIVED" } });
  check("P4-03 Claude never moves a title TO Archived", !!r.error && (await get(62)).shelf === "SOMEDAY", JSON.stringify(r));
  r = await call("update_item", { id: 60, changes: { note: "kept" } });
  check("P4-03 an ordinary edit keeps the archived pick on its shelf", !r.error && (await get(60)).shelf === "ARCHIVED_PICK" && (await get(60)).note === "kept", JSON.stringify(r));
  // P4-03 closeout F06: the FINAL record decides, after optional fields (status, shelf, moment).
  const nItems = async () => (await su("select count(*)::int n from public.records where user_id = $1 and kind = 'item' and not deleted", [U])).rows[0].n;
  r = await call("update_item", { id: 60, changes: { shelf: "ARCHIVED" } });
  check("F06 Claude never moves a title between the Archived shelves", !!r.error && (await get(60)).shelf === "ARCHIVED_PICK", JSON.stringify(r));
  // A transient Kobo pick and Up next (an older client, before the phone archives them): finishing promotes nothing.
  // (Other Kobo picks from older checks are paused first, so only the finish rule decides.)
  for (const row of (await su("select data from public.records where user_id = $1 and kind = 'item' and not deleted and data->>'moment' = 'KOBO' and data->>'status' = 'ACTIVE'", [U])).rows) await put("item", { ...row.data, status: "ON_HOLD", shelf: "" });
  await put("item", item({ id: 63, title: "Transient pick", type: "EBOOK", moment: "KOBO", status: "ACTIVE", percent: 90 }));
  await put("item", item({ id: 64, title: "Transient next", type: "EBOOK", moment: "KOBO", status: "UP_NEXT", queueOrder: 1, startedAt: null }));
  r = await call("finish_item", { id: 63 });
  check("F06 finishing in a switched-off moment makes no new pick", !r.error && r.newCurrentPick === null && !r.upNext && (await get(63)).status === "FINISHED" && (await get(64)).status === "UP_NEXT", JSON.stringify(r));
  r = await call("add_item", { title: "Override status", moment: "KOBO", status: "ON_HOLD", fields: { status: "ACTIVE" } });
  check("F06 a status override in fields can't make a Kobo pick", r.added?.status === "ON_HOLD" && r.added?.shelf === "SOMEDAY" && (await get(r.added?.id))?.startedAt == null, JSON.stringify(r));
  r = await call("add_item", { title: "Override moment", moment: "QUICK", type: "MANGA", status: "UP_NEXT", fields: { moment: "KOBO", type: "EBOOK" } });
  check("F06 a moment override in fields can't put a title in Kobo's Up next", r.added?.moment === "KOBO" && r.added?.status === "ON_HOLD" && r.added?.shelf === "SOMEDAY", JSON.stringify(r));
  const n0 = await nItems();
  r = await call("add_item", { title: "Override shelf", moment: "QUICK", status: "ON_HOLD", fields: { shelf: "ARCHIVED_PICK" } });
  check("F06 add_item can't put a title on an Archived shelf", !!r.error && (await nItems()) === n0, JSON.stringify(r));
  r = await call("add_item", { title: "Override shelf 2", moment: "KOBO", status: "ON_HOLD", fields: { shelf: "ARCHIVED" } });
  check("F06 ...under either shelf name", !!r.error && (await nItems()) === n0, JSON.stringify(r));
  r = await call("add_item", { title: "New Kobo book", moment: "KOBO" });
  check("P4-03 a new Kobo title waits in Someday", r.added?.status === "ON_HOLD" && r.added?.shelf === "SOMEDAY" && /Someday/.test(r.note ?? ""), JSON.stringify(r));
  r = await call("add_item", { title: "Forced", moment: "KOBO", status: "ACTIVE" });
  check("P4-03 even asked as current pick it waits in Someday", r.added?.status === "ON_HOLD" && r.added?.shelf === "SOMEDAY", JSON.stringify(r));
  r = await call("update_item", { id: 61, changes: { shelf: "SOMEDAY" } });
  check("P4-03 an archived title may go to Someday", !r.error && (await get(61)).shelf === "SOMEDAY", JSON.stringify(r));
  r = await call("update_item", { id: 60, changes: { moment: "QUICK" } });
  check("P4-03 an archived title that leaves Kobo is Paused there", !r.error && (await get(60)).moment === "QUICK" && (await get(60)).status === "ON_HOLD" && (await get(60)).shelf === "", JSON.stringify(r));
  await put("prefs", { ...cur, "ui.momentOn.KOBO": true });
  r = await call("set_current_pick", { id: 62 });
  check("P4-03 switched on again: a Kobo pick works", !r.error && (await get(62)).status === "ACTIVE", JSON.stringify(r));
}

// ------------------------------------------------------------------ B04b closeout: a retry across a replaced profile
await put("item", item({ id: 50, title: "Across", moment: "CAR", type: "AUDIOBOOK", status: "ACTIVE", chapter: 3 }));
r = await call("log_progress", { id: 50, operation_id: "op-across" });
check("closeout: Claude's +1 applied", (await get(50))?.chapter === 4, JSON.stringify(r));
// The phone replaces the online profile with a save from before that +1 (e.g. a restored backup).
const headNow = (await su("select rev from public.sync_heads where user_id = $1", [U])).rows[0];
await asService((c) => c.query("select public.hobbies_restore_stage(p_restore_id => 'restore-conn-1', p_rows => $1::jsonb, p_user => $2::uuid)", [JSON.stringify([{ kind: "item", id: "50", data: item({ id: 50, title: "Across", moment: "CAR", type: "AUDIOBOOK", status: "ACTIVE", chapter: 3 }) }]), U]));
const commit = await asService((c) => c.query("select public.hobbies_restore_commit(p_restore_id => 'restore-conn-1', p_expected_rev => $1, p_expected_count => 1, p_new_epoch => 'conn-history-2', p_device => 'phoneA', p_user => $2::uuid) as r", [+headNow.rev, U]));
check("closeout: profile replaced", commit.rows[0].r.status === "replaced", JSON.stringify(commit.rows[0].r));
r = await call("log_progress", { id: 50, operation_id: "op-across" });
check("closeout: Claude retrying that operation_id afterwards is told it isn't part of the profile now (not 'done', not applied twice)",
  /before your online profile was replaced/.test(r.error ?? "") && (await get(50)).chapter === 3, JSON.stringify(r));
r = await call("log_progress", { id: 50, operation_id: "op-across-2" });
check("closeout: a new operation after the replacement works normally", (await get(50)).chapter === 4, JSON.stringify(r));

// ------------------------------------------------------------------ P4-06 (D126, D127, D129)
{
  // The next web number made by the connector is forced once (secure random replaced for one call), so a clash can be
  // made on purpose: that number is already used online by another session / title.
  const realRandom = globalThis.crypto.getRandomValues.bind(globalThis.crypto);
  const forceNext = (byte) => { let once = true; globalThis.crypto.getRandomValues = (b) => { if (once && b.length === 7) { once = false; b.fill(byte); return b; } return realRandom(b); }; };
  const forced = (byte) => 2 ** 52 + (byte * (256 ** 6 - 1) / 255) * 16 + (byte & 15);
  const restoreRandom = () => { globalThis.crypto.getRandomValues = realRandom; };
  try {
    await put("item", item({ id: 6060, title: "Clash target", moment: "QUICK", type: "MANGA", status: "ACTIVE", chapter: 5, totalChapters: 100 }));
    const taken = forced(0x11);
    await put("log", { id: taken, itemId: 6060, moment: "QUICK", type: "MANGA", at: 1, minutes: 6, units: 1, kind: "PLUS" });
    forceNext(0x11);
    let r = await call("log_progress", { id: 6060, operation_id: "op-p406-clash" });
    check("P4-06: Claude's session number taken online: tried again with a fresh number, counted once", !r.error && (await get(6060)).chapter === 6, JSON.stringify(r));
    const mine = (await logs()).filter((l) => l.opId === "claude:op-p406-clash");
    check("P4-06: the new session has a fresh safe number, the other session is untouched", mine.length === 1 && mine[0].id !== taken && mine[0].id >= 2 ** 52 && Number.isSafeInteger(mine[0].id)
      && (await su("select data from public.records where user_id=$1 and kind='log' and id=$2", [U, String(taken)])).rows[0].data.opId === undefined, JSON.stringify(mine));
    r = await call("log_progress", { id: 6060, operation_id: "op-p406-clash" });
    check("P4-06: retrying that operation_id later still counts once", r.duplicate === true && (await get(6060)).chapter === 6, JSON.stringify(r));

    const takenTitle = forced(0x22);
    await put("item", item({ id: takenTitle, title: "Already here", moment: "DECK", type: "GAME", status: "UP_NEXT" }));
    forceNext(0x22);
    r = await call("add_item", { title: "Brand new", moment: "DECK" });
    const added = (await su("select id, data from public.records where user_id=$1 and kind='item' and data->>'title' = 'Brand new'", [U])).rows;
    check("P4-06: a new title whose number is taken gets a fresh number; the other title is untouched",
      !r.error && added.length === 1 && added[0].id !== String(takenTitle) && (await get(takenTitle)).title === "Already here", JSON.stringify(r));
  } finally { restoreRandom(); }

  // D126: a number in another spelling is not a title here.
  await su("set session_replication_role = replica");
  await su("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '060', $2, 'web')", [U, JSON.stringify(item({ id: 60, title: "Alias" }))]);
  await su("set session_replication_role = origin");
  let r = await call("get_item", { id: "060" });
  check("P4-06: an old row spelled 060 is not read as a title", !!r.error, JSON.stringify(r));
  r = await call("list_items", {});
  check("P4-06: list_items leaves the 060 row aside", !JSON.stringify(r).includes("Alias"), JSON.stringify(r).slice(0, 200));

  // P4-06 closeout (correction 4): an old row whose id field is a number JavaScript would round to the row's number
  // (7.0000000000000001 -> 7) is still set aside: the connector judges the exact text the server reads.
  {
    const c = await pool.connect();
    try {
      await c.query("alter table public.records disable trigger records_check_ids");
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '9070', $2::jsonb, 'web')", [U, '{"id": 9070.0000000000001, "title": "Near nine thousand seventy", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}']);
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '9071', $2::jsonb, 'web')", [U, '{"id": 9071, "title": "Plain nine thousand seventy-one", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}']);
    } finally { await c.query("alter table public.records enable trigger records_check_ids"); c.release(); }
  }
  r = await call("get_item", { id: 9070 });
  check("P4-06 closeout: a near-whole id field (9070.0000000000001) is not read as title 9070", !!r.error, JSON.stringify(r));
  r = await call("list_items", {});
  check("P4-06 closeout: list_items leaves it aside and keeps the plain row", !JSON.stringify(r).includes("Near nine") && JSON.stringify(r).includes("Plain nine"), JSON.stringify(r).slice(0, 200));

  // D129: a profile that needs a newer contract version gets nothing from this connector.
  await su("update public.hobbies_wire set wire = 3, wire_min = 3");
  const before = (await su("select count(*) n from public.records where user_id=$1", [U])).rows[0].n;
  r = await call("add_item", { title: "Too new", moment: "DECK" });
  const after = (await su("select count(*) n from public.records where user_id=$1", [U])).rows[0].n;
  check("P4-06: wire version 3 required (P7-04a: clients speak 2): the connector refuses to write and nothing is written", /newer version/.test(r.error ?? "") && before === after, JSON.stringify(r));
  await su("update public.hobbies_wire set wire = 1, wire_min = 1");
}

// ------------------------------------------------------------------ P7-05a3/c ChatGPT closeout (F01, F04, F05, F07)
{
  const raw = (id) => su("select data, data::text t from public.records where user_id = $1 and kind = 'item' and id = $2", [U, String(id)]).then((x) => x.rows[0]);
  /** Runs `during` once, right before (or after) the connector's first read that `match`es. */
  async function racing(match, during, fn, after = false) {
    const orig = globalThis.fetch; let done = false;
    globalThis.fetch = async (url, init) => {
      const hit = !done && match(String(url));
      if (hit) done = true;
      if (hit && !after) await during();
      const res = await orig(url, init);
      if (hit && after) await during();
      return res;
    };
    try { return await fn(); } finally { globalThis.fetch = orig; }
  }
  const listRead = (u) => u.includes("records?") && u.includes("kind=eq.item") && !u.includes("&id=eq.");
  const oneRead = (id) => (u) => u.includes("records?") && u.includes("kind=eq.item") && u.includes(`&id=eq.${id}&`);
  const phoneEdit = (id, patch) => asService(async (c) => {
    const row = (await c.query("select data, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [U, String(id)])).rows[0];
    const head = (await c.query("select epoch from public.sync_heads where user_id = $1", [U])).rows[0];
    return (await c.query("select public.hobbies_write(p_writes => $1::jsonb, p_atomic => true, p_epoch => $2, p_device => 'phoneA', p_source => 'phone', p_user => $3::uuid) as r",
      [JSON.stringify([{ kind: "item", id: String(id), mode: "replace", base_rev: +row.rev, data: { ...row.data, ...patch } }]), head?.epoch ?? null, U])).rows[0].r.status;
  });

  // F01: the phone's progress, rating, status, tags and a new optional field land between update_item's read of the title
  // and its read of the whole list: Claude's rename keeps every one of them (the edit is planned on the first read).
  await put("item", item({ id: 700, title: "Race me", status: "ON_HOLD", shelf: "", chapter: 5, rating: null, tags: "old" }));
  r = await racing(listRead, () => phoneEdit(700, { chapter: 6, rating: 4, status: "UP_NEXT", tags: "phone,new", note: "from phone" }),
    () => call("update_item", { id: 700, changes: { title: "Renamed by Claude" } }));
  let g = await get(700);
  check("F01 a phone edit between update_item's two reads stays (progress, rating, status, tags, new field) and the rename lands",
    !r.error && g.title === "Renamed by Claude" && g.chapter === 6 && g.rating === 4 && g.status === "UP_NEXT" && g.tags === "phone,new" && g.note === "from phone", JSON.stringify([r, g]));
  await put("item", item({ id: 701, title: "Race tags", status: "UP_NEXT", queueOrder: 3, chapter: 2 }));
  r = await racing(listRead, () => phoneEdit(701, { chapter: 3, tags: "phone" }), () => call("update_item", { id: 701, changes: { tags: ["claude"] } }));
  g = await get(701);
  check("F01 Claude's tag edit and the phone's +1 between the reads: both stay (tags = the last intentional edit, Claude's)",
    !r.error && g.tags === "claude" && g.chapter === 3, JSON.stringify([r, g]));
  // Also when Claude's edit moves the title (status, queue place, demotion of the old pick): only the moved fields are Claude's.
  await put("item", item({ id: 702, title: "Old pick", status: "ACTIVE", moment: "DECK", type: "GAME", hoursPlayed: 1 }));
  await put("item", item({ id: 703, title: "New pick", status: "UP_NEXT", moment: "DECK", type: "GAME", hoursPlayed: 2, queueOrder: 1 }));
  r = await racing(listRead, async () => { await phoneEdit(702, { hoursPlayed: 1.5 }); await phoneEdit(703, { hoursPlayed: 2.5, rating: 3 }); },
    () => call("update_item", { id: 703, changes: { status: "ACTIVE" } }));
  const g702 = await get(702), g703 = await get(703);
  check("F01 a status change with a demotion keeps the phone's newer play time and rating on both titles",
    !r.error && g703.status === "ACTIVE" && g703.hoursPlayed === 2.5 && g703.rating === 3 && g702.status === "UP_NEXT" && g702.hoursPlayed === 1.5, JSON.stringify([r, g702, g703]));

  // F05: missing, null and string ids: an ordinary edit keeps the stored id exactly as it was (no id field sent).
  {
    const c = await pool.connect();
    try {
      await c.query("alter table public.records disable trigger records_check_ids");
      const rest = JSON.stringify({ ...item({}), id: undefined, title: "No id" });
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '710', $2::jsonb, 'phone')", [U, rest]);
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '711', $2::jsonb, 'phone')", [U, JSON.stringify({ ...item({ title: "Null id" }), id: null })]);
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '712', $2::jsonb, 'phone')", [U, JSON.stringify({ ...item({ title: "Text id" }), id: "712" })]);
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '713', $2::jsonb, 'phone')", [U, JSON.stringify({ ...item({ title: "Wrong id" }), id: 714 })]);
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '715', $2::jsonb, 'phone')", [U, '{"id": 715.0, "title": "Float id", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}']);
    } finally { await c.query("alter table public.records enable trigger records_check_ids"); c.release(); }
  }
  for (const [id, want] of [[710, "absent"], [711, "null"], [712, "text"]]) {
    r = await call("update_item", { id, changes: { rating: 5, tags: ["kept"] } });
    const x = await raw(id);
    const idOk = want === "absent" ? !("id" in x.data) : want === "null" ? x.data.id === null : x.data.id === "712";
    check(`F05 an edit of a title with ${want === "absent" ? "no" : want === "null" ? "a null" : "a text"} id field keeps it that way`, !r.error && idOk && x.data.rating === 5 && x.data.tags === "kept", JSON.stringify([r, x.t]));
  }
  for (const [id, what] of [[713, "an id field naming another number"], [715, "an id written as 715.0"]]) {
    const t0 = (await raw(id)).t;
    r = await call("update_item", { id, changes: { title: "Should not land" } });
    const r2 = await call("log_progress", { id });
    check(`F05 ${what}: edit and +1 are refused, the row is unchanged`, !!r.error && !!r2.error && (await raw(id)).t === t0, JSON.stringify([r, r2]));
  }
  // +1 and Finish on a row without an id field, with the phone's +1 in between: one step each, one log each.
  {
    const c = await pool.connect();
    try {
      await c.query("alter table public.records disable trigger records_check_ids");
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '720', $2::jsonb, 'phone')", [U, JSON.stringify({ ...item({ title: "Bare plus", status: "UP_NEXT", queueOrder: 30, chapter: 10 }), id: undefined })]);
      await c.query("insert into public.records(user_id, kind, id, data, updated_by) values ($1, 'item', '721', $2::jsonb, 'phone')", [U, JSON.stringify({ ...item({ title: "Bare finish", moment: "DECK", type: "GAME", status: "UP_NEXT", queueOrder: 30 }), id: undefined })]);
    } finally { await c.query("alter table public.records enable trigger records_check_ids"); c.release(); }
  }
  const logsOf = async (id) => (await logs()).filter((l) => String(l.itemId) === String(id));
  let raced2 = false;
  const orig2 = globalThis.fetch;
  globalThis.fetch = async (url, init) => { if (!raced2 && String(url).includes("rpc/hobbies_write")) { raced2 = true; await phonePlus(720); } return orig2(url, init); };
  r = await call("log_progress", { id: 720, operation_id: "f05-bare-plus" });
  globalThis.fetch = orig2;
  check("F05 +1 on a row without an id field, phone +1 in between (conflict, planned again): both count, one Claude session",
    !r.error && (await get(720)).chapter === 12 && (await logsOf(720)).length === 1, JSON.stringify([r, await get(720), await logsOf(720)]));
  r = await call("log_progress", { id: 720, operation_id: "f05-bare-plus" });
  check("F05 the same +1 again is a duplicate (no second step or session)", r.duplicate === true && (await get(720)).chapter === 12 && (await logsOf(720)).length === 1, JSON.stringify(r));
  raced2 = false;
  globalThis.fetch = async (url, init) => { if (!raced2 && String(url).includes("rpc/hobbies_write")) { raced2 = true; await phoneEdit(721, { hoursPlayed: 9 }); } return orig2(url, init); };
  r = await call("finish_item", { id: 721 });
  globalThis.fetch = orig2;
  const fin721 = (await logsOf(721)).filter((l) => l.kind === "FINISH");
  check("F05 Finish on a row without an id field after a phone edit: finished once, one FINISH log, the phone's play time stays",
    !r.error && (await get(721)).status === "FINISHED" && (await get(721)).hoursPlayed === 9 && fin721.length === 1, JSON.stringify([r, await get(721), fin721]));
  r = await call("finish_item", { id: 721 });
  check("F05 finishing it again adds no second FINISH log", r.alreadyFinished === true && (await logsOf(721)).filter((l) => l.kind === "FINISH").length === 1, JSON.stringify(r));

  // Review round: a retried +1 (duplicate) reports the title as read now, not the operation's old answer.
  await put("item", item({ id: 725, title: "Dup report", status: "UP_NEXT", queueOrder: 40, chapter: 1 }));
  await call("log_progress", { id: 725, operation_id: "dup-725" });
  await phonePlus(725); await phonePlus(725);
  r = await call("log_progress", { id: 725, operation_id: "dup-725" });
  check("review: a duplicate +1 reports the current progress (chapter 4) and changes nothing", r.duplicate === true && r.item?.progress === "chapter 4" && (await get(725)).chapter === 4 && (await logsOf(725)).length === 1, JSON.stringify([r, await get(725)]));

  // F05: two intentional tag edits, the last one wins; list tags and future fields survive unrelated edits.
  await put("item", item({ id: 730, title: "Two edits", status: "UP_NEXT", queueOrder: 31 }));
  await call("update_item", { id: 730, changes: { tags: ["first"] } });
  await call("update_item", { id: 730, changes: { tags: "second, third" } });
  check("F05 two tag edits: the last one wins", (await get(730)).tags === "second,third", JSON.stringify(await get(730)));
  await put("item", { ...item({ id: 731, title: "Other client", status: "UP_NEXT", queueOrder: 32 }), tags: ["list", "tags"], futureField: { deep: [1, 2] }, zzNew: "x" });
  r = await call("update_item", { id: 731, changes: { title: "Renamed other", rating: 2 } });
  const x731 = await get(731);
  check("F05 an unrelated edit keeps list tags and unknown future fields exactly", !r.error && JSON.stringify(x731.tags) === '["list","tags"]' && JSON.stringify(x731.futureField) === '{"deep":[1,2]}' && x731.zzNew === "x" && x731.title === "Renamed other", JSON.stringify(x731));

  // F04: the online profile is replaced from the phone while Claude is working (a new save history that reuses the
  // same numbers for other titles). Nothing Claude planned on the old profile lands in the new one.
  const replace = async (rows) => {
    await su("update public.sync_heads set epoch = $2 where user_id = $1", [U, `epoch-${Math.random().toString(36).slice(2, 12)}`]);
    for (const [id, data] of rows) await su("update public.records set data = $3::jsonb where user_id = $1 and kind = 'item' and id = $2", [U, String(id), JSON.stringify(data)]);
  };
  await put("item", item({ id: 740, title: "Old history title", status: "UP_NEXT", queueOrder: 33, rating: null }));
  const newer740 = item({ id: 740, title: "New history title", status: "UP_NEXT", queueOrder: 33, rating: 1, chapter: 77 });
  r = await racing(oneRead(740), () => replace([[740, newer740]]), () => call("update_item", { id: 740, changes: { rating: 5, title: "Claude's rename" } }), true);
  g = await get(740);
  check("F04 update_item planned on the old profile is refused after a replacement; the new title is untouched",
    /replaced/.test(r.error ?? "") && g.title === "New history title" && g.rating === 1 && g.chapter === 77, JSON.stringify([r, g]));
  await put("item", item({ id: 741, title: "Old delete target", status: "UP_NEXT", queueOrder: 34 }));
  const newer741 = item({ id: 741, title: "New history keeper", status: "UP_NEXT", queueOrder: 34 });
  r = await racing(oneRead(741), () => replace([[741, newer741]]), () => call("delete_item", { id: 741 }), true);
  check("F04 delete_item planned on the old profile is refused; the new title with the same number stays",
    /replaced/.test(r.error ?? "") && (await get(741))?.title === "New history keeper", JSON.stringify([r, await get(741)]));
  await put("item", item({ id: 742, title: "Old plus", status: "UP_NEXT", queueOrder: 35, chapter: 1 }));
  const l742 = (await logsOf(742)).length;
  r = await racing(oneRead(742), () => replace([[742, item({ id: 742, title: "New plus", status: "UP_NEXT", queueOrder: 35, chapter: 50 })]]), () => call("log_progress", { id: 742 }), true);
  check("F04 a +1 planned on the old profile is refused: no step and no session in the new one",
    /replaced/.test(r.error ?? "") && (await get(742)).chapter === 50 && (await logsOf(742)).length === l742, JSON.stringify([r, await get(742)]));

  // F07: the favourites filter takes the same yes/no values as every other yes/no field.
  await put("item", item({ id: 750, title: "Fav filter", status: "UP_NEXT", queueOrder: 36, favorite: true }));
  const favs = async (v) => (await call("list_items", { favorite: v }));
  const [ft, fs, f1, ff, f0, fn, fbad] = [await favs(true), await favs("true"), await favs(1), await favs(false), await favs("false"), await favs(null), await favs("yes")];
  const onlyFav = (x) => x.items?.length > 0 && x.items.every((i) => i.favorite === true);
  check("F07 favorite true / \"true\" / 1 = only favourites; false / \"false\" / nothing = all; anything else is refused",
    onlyFav(ft) && onlyFav(fs) && onlyFav(f1) && ff.count > ft.count && f0.count === ff.count && fn.count === ff.count && /true or false/.test(fbad.error ?? ""), JSON.stringify([ft.count, fs.count, f1.count, ff.count, f0.count, fn.count, fbad]));
}

await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
console.log(fail === 0 ? `PASS: connector on the isolated database (${rpcCalls} database function calls)` : `${fail} FAILURES`);
process.exit(fail ? 1 : 0);

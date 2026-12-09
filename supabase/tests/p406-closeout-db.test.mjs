// P4-06 closeout (external review 7.8, corrections 1, 3, 4, 5): the web version's REAL profile code (web/profile.js:
// createTitle, save, loadAll, the live channel) and the server's own protections, on a REAL, ISOLATED PostgreSQL with
// made-up users (never the live project: it creates and drops its own database). Only the HTTP layer is imitated:
// rpc(...) becomes a SQL function call as the signed-in user, a page of rows becomes the same SQL select PostgREST runs.
//   PGHOST/PGPORT/PGUSER (default localhost:5432 postgres) - a throwaway server (CI: a postgres:16 service container).
//   node supabase/tests/p406-closeout-db.test.mjs
import pg from "pg";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { randomUUID } from "node:crypto";
import * as profileModule from "../../web/profile.js";
import { newWebId } from "../../web/ids.js";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_p406c_test_${process.pid}`;
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };
const fx = JSON.parse(readFileSync(join(root, "../test-fixtures/p4-06/ids-golden.json"), "utf8"));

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
/** An old client's row (the P4-06 check off for this one statement only). */
async function oldRow(user, kind, id, raw, deleted = false) {
  const c = await pool.connect();
  try {
    await c.query("alter table public.records disable trigger records_check_ids");
    await c.query("insert into public.records(user_id,kind,id,data,deleted,updated_by) values ($1,$2,$3,$4::jsonb,$5,'web')", [user, kind, id, raw, deleted]);
  } finally { await c.query("alter table public.records enable trigger records_check_ids"); c.release(); }
}
const snap = async (u, where = "true") => (await su(`select kind, id, data::text t, deleted, rev from public.records where user_id = $1 and (${where}) order by kind, id`, [u])).rows;
const live = async (u, kind = "item") => (await su("select id, data from public.records where user_id = $1 and kind = $2 and not deleted order by id", [u, kind])).rows;
const writeAs = (u, args) => as(u, (c) => callFn(c, "hobbies_write", { p_device: "web", p_source: "web", ...args }));
function item(id, p = {}) {
  return { id, title: `Title ${id}`, type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 0, chapter: 10, totalChapters: 200,
    minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null,
    addedAt: 1, startedAt: null, finishedAt: null, lastActivityAt: null, rating: null, note: null, ...p };
}

// The columns the web version reads with each row (web/profile.js PAGE_SELECT), as PostgREST runs them:
// "alias:data->>field" is the exact text of a JSON field.
const select = profileModule.PAGE_SELECT ?? "kind,id,data,deleted,rev,updated_at";
const cols = select.split(",").map((x) => { const m = /^([a-z_]+):data->>([A-Za-z]+)$/.exec(x); return m ? `data ->> '${m[2]}' as ${m[1]}` : x; }).join(", ");
const asRow = (x) => ({ ...x, rev: +x.rev });

/** The web page's profile for `user`: the real web/profile.js with this database behind it. */
function webPage(user, { headFails = () => false, writeHook = null } = {}) {
  const state = { items: new Map(), logs: new Map(), prefs: null, status: null };
  const toasts = [];
  const counts = { head: 0, write: 0 };
  const rpc = async (name, args) => {
    if (name === "hobbies_head") { counts.head++; if (headFails()) return { data: null, error: { message: "injected: no answer" } }; }
    if (name === "hobbies_write") { counts.write++; writeHook?.(args); }
    try { return { data: await as(user, (c) => callFn(c, name, args)), error: null }; } catch (e) { return { data: null, error: { message: e.message } }; }
  };
  const page = (since) => as(user, (c) => c.query(`select ${cols} from public.records where user_id = $1 and rev > $2 order by rev limit 1000`, [user, since]))
    .then((r) => ({ data: r.rows.map(asRow), error: null }), (e) => ({ data: null, error: { message: e.message } }));
  const one = (kind, id) => as(user, (c) => c.query(`select ${cols} from public.records where user_id = $1 and kind = $2 and id = $3`, [user, kind, id]))
    .then((r) => ({ data: r.rows.map(asRow), error: null }), (e) => ({ data: null, error: { message: e.message } }));
  const p = profileModule.makeProfile({ rpc, page, one, state, toast: (t) => toasts.push(t), source: "web" });
  return { p, state, toasts, counts };
}

// ================================================================== correction 1: a new web title always creates
await check("C1 createTitle: a new number that matches a cached LIVE title never touches it; one title is created", async () => {
  const u = await newUser();
  const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: item(X, { title: "Keep me" }) }] });
  const w = webPage(u); await w.p.loadAll();
  ok(w.p.seen.has(`item:${X}`), "the live title is cached");
  const before = await snap(u);
  let k = 0;
  const made = await w.p.createTitle(() => [item(++k === 1 ? X : newWebId(), { title: "Brand new" })]);
  ok(made && made.id !== X, `created with a fresh number: ${JSON.stringify(made)}`);
  const after = await snap(u);
  eq(after.filter((r) => r.id === String(X)), before.filter((r) => r.id === String(X)), "the cached title is unchanged online");
  eq(after.length, before.length + 1, "exactly one new row");
  eq(w.state.items.get(String(X))?.title, "Keep me", "the page still shows the cached title as it is");
  eq(w.state.items.get(String(made.id))?.title, "Brand new");
});

await check("C1 createTitle: a new number that matches a cached TOMBSTONE is retried with a fresh one; the tombstone stays", async () => {
  const u = await newUser();
  const X = newWebId();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "create", data: item(X, { title: "Gone" }) }] });
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "delete" }] });
  const w = webPage(u); await w.p.loadAll();
  ok(w.p.seen.get(`item:${X}`)?.deleted, "the tombstone is cached");
  const before = await snap(u);
  let k = 0;
  const made = await w.p.createTitle(() => [item(++k === 1 ? X : newWebId(), { title: "Brand new" })]);
  ok(made && made.id !== X, `created with a fresh number: ${JSON.stringify(made)}`);
  const after = await snap(u);
  eq(after.filter((r) => r.id === String(X)), before.filter((r) => r.id === String(X)), "the tombstone is unchanged");
  eq(after.length, before.length + 1, "exactly one new row");
  ok(!w.state.items.has(String(X)), "the deleted title isn't shown");
});

await check("C1 createTitle: three forced clashes (cached live, cached tombstone, live not cached) write nothing", async () => {
  const u = await newUser();
  const [L, T, N] = [newWebId(), newWebId(), newWebId()];
  await writeAs(u, { p_writes: [{ kind: "item", id: String(L), mode: "create", data: item(L, { title: "Live" }) }, { kind: "item", id: String(T), mode: "create", data: item(T, { title: "Tomb" }) }] });
  await writeAs(u, { p_writes: [{ kind: "item", id: String(T), mode: "delete" }] });
  const w = webPage(u); await w.p.loadAll();
  await writeAs(u, { p_writes: [{ kind: "item", id: String(N), mode: "create", data: item(N, { title: "Not cached" }) }] });
  const before = await snap(u);
  const ids = [L, T, N]; let k = 0;
  const made = await w.p.createTitle(() => [item(ids[k++], { title: "Brand new" })]);
  eq(made, null, "nothing created after three clashes");
  eq(k, 3, "three tries");
  eq(await snap(u), before, "nothing changed online");
  eq(w.state.items.get(String(L))?.title, "Live");
  ok(!w.state.items.has(String(T)));
  eq(w.state.items.get(String(N))?.title, "Not cached", "the page shows what is online again");
  ok(![...w.state.items.values()].some((i) => i.title === "Brand new"), "no unsaved title on screen");
});

await check("C1 createTitle: two clashes then a free number: exactly one title created, with the changes it brings", async () => {
  const u = await newUser();
  const [L, T] = [newWebId(), newWebId()];
  await writeAs(u, { p_writes: [{ kind: "item", id: String(L), mode: "create", data: item(L, { title: "Live", status: "ACTIVE" }) }, { kind: "item", id: String(T), mode: "create", data: item(T) }] });
  await writeAs(u, { p_writes: [{ kind: "item", id: String(T), mode: "delete" }] });
  const w = webPage(u); await w.p.loadAll();
  const before = await snap(u);
  const ids = [L, T, newWebId()]; let k = 0;
  const made = await w.p.createTitle(() => { const n = item(ids[k++], { title: "New pick", status: "ACTIVE" }); return [n, { ...w.state.items.get(String(L)) ?? item(L), status: "UP_NEXT", queueOrder: -1 }]; });
  ok(made && made.id === ids[2], JSON.stringify(made));
  const after = await snap(u);
  eq(after.length, before.length + 1, "exactly one new row");
  const rows = await live(u);
  eq(rows.filter((r) => r.data.status === "ACTIVE").map((r) => r.data.title), ["New pick"], "one current pick");
  eq(rows.find((r) => r.id === String(L)).data.title, "Live", "the old pick kept its title");
});

// ================================================================== correction 4: id reading before JavaScript rounds
await check("C4 web: rows are judged by the exact id texts (shared raw cases); a rounded number is never read as another title", async () => {
  for (const c of fx.rawRow.filter((c) => !c.deleted)) {
    const u = await newUser();
    if (c.kind === "log") await oldRow(u, "item", "3", JSON.stringify(item(3)));
    await oldRow(u, c.kind, c.id, c.raw);
    const w = webPage(u); await w.p.loadAll();
    const map = c.kind === "item" ? w.state.items : w.state.logs;
    eq(map.has(c.id), c.n != null, `${c.kind}:${c.id} ${c.raw} shown`);
  }
});

await check("C4 web: a row from the live channel is read again with its exact texts before it is shown", async () => {
  const u = await newUser();
  const w = webPage(u); await w.p.loadAll();
  await oldRow(u, "item", "7", '{"id": 7.0000000000000001, "title": "Near seven", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}');
  const r = (await su("select kind, id, data, deleted, rev, updated_at from public.records where user_id = $1 and id = '7'", [u])).rows[0];
  eq(r.data.id, 7, "JavaScript already rounded it (as the live channel's JSON would)");
  await w.p.live(asRow(r));
  ok(!w.state.items.has("7"), "not shown");
});

// ================================================================== correction 5: no web write without a good head
const editOf = (w, id) => ({ ...w.state.items.get(String(id)), note: "edited" });

await check("C5 web: no answer from the head at load: reads work, every write waits (nothing sent)", async () => {
  const u = await newUser();
  await writeAs(u, { p_writes: [{ kind: "item", id: "41", mode: "create", data: item(41) }] });
  const w = webPage(u, { headFails: () => true }); await w.p.loadAll();
  ok(w.state.items.has("41"), "read");
  const before = await snap(u);
  eq(await w.p.saveItems([editOf(w, 41)]), false, "not saved");
  eq(await w.p.createTitle(() => [item(newWebId())]), null, "no new title");
  eq(await snap(u), before, "nothing changed online");
  eq(w.counts.write, 0, "nothing sent");
});

await check("C5 web: a refresh whose head fails stops writes again until a good answer", async () => {
  const u = await newUser();
  await writeAs(u, { p_writes: [{ kind: "item", id: "42", mode: "create", data: item(42) }] });
  let fail = false;
  const w = webPage(u, { headFails: () => fail }); await w.p.loadAll();
  eq(await w.p.saveItems([editOf(w, 42)]), true, "saved while the head answered");
  fail = true; await w.p.loadAll();
  const before = await snap(u);
  eq(await w.p.saveItems([{ ...editOf(w, 42), note: "again" }]), false, "not saved after a failed refresh");
  eq(await snap(u), before);
  fail = false; await w.p.loadAll();
  eq(await w.p.saveItems([{ ...editOf(w, 42), note: "again" }]), true, "saved after a good answer");
});

await check("C5 web: a minimum version that rises while the page is open stops the next write (nothing sent)", async () => {
  const u = await newUser();
  await writeAs(u, { p_writes: [{ kind: "item", id: "43", mode: "create", data: item(43) }] });
  const w = webPage(u); await w.p.loadAll();
  await su("update public.hobbies_wire set wire = 2, wire_min = 2");
  try {
    const before = await snap(u);
    const writes0 = w.counts.write;
    eq(await w.p.saveItems([editOf(w, 43)]), false, "not saved");
    eq(await w.p.createTitle(() => [item(newWebId())]), null, "no new title");
    eq(await snap(u), before, "nothing changed online");
    eq(w.counts.write, writes0, "nothing sent");
    ok(w.toasts.some((t) => /newer version/.test(t)), w.toasts.join(" | "));
  } finally { await su("update public.hobbies_wire set wire = 1, wire_min = 1"); }
  eq(await w.p.saveItems([editOf(w, 43)]), true, "back to version 1: saved");
});

await check("C5 web: an older server without wire fields is version 1 (reads and writes work)", async () => {
  const u = await newUser();
  await writeAs(u, { p_writes: [{ kind: "item", id: "44", mode: "create", data: item(44) }] });
  await su("delete from public.hobbies_wire");
  try {
    const w = webPage(u); await w.p.loadAll();
    ok(w.state.items.has("44"));
    eq(await w.p.saveItems([editOf(w, 44)]), true);
  } finally { await su("insert into public.hobbies_wire(wire, wire_min) values (1, 1)"); }
});

// ================================================================== correction 4 (server): one reading, key and kind kept
await check("C4 server: hobbies_row_ok and the ->> texts agree with the shared raw cases (phone, web, connector)", async () => {
  for (const c of fx.rawRow) {
    const r = (await su("select $1::jsonb::text t, $1::jsonb ->> 'id' i, $1::jsonb ->> 'itemId' j, public.hobbies_row_ok($2, $3, $1::jsonb, $4) ok", [c.raw, c.kind, c.id, c.deleted])).rows[0];
    eq(r.t, c.raw, "the case is written exactly as PostgreSQL prints it");
    eq(r.i, c.idText, `${c.raw} ->> id`);
    eq(r.j, c.itemIdText, `${c.raw} ->> itemId`);
    eq(r.ok, c.n != null, `${c.kind}:${c.id} ${c.raw} readable`);
  }
});

await check("C4 server: other number spellings are stored in one printed form, which the shared raw cases judge", async () => {
  const raws = new Set(fx.rawRow.map((c) => c.raw));
  for (const c of fx.spelling.cases) {
    const r = (await su("select $1::jsonb::text t", [c.sent])).rows[0];
    eq(r.t, c.printed, `${c.sent} is printed as`);
    ok(raws.has(c.printed), `${c.printed} is a shared raw case`);
  }
});

await check("C4 server: a title or session row can't change its number or kind (an old row stays editable)", async () => {
  const u = await newUser();
  await oldRow(u, "item", "007", JSON.stringify(item(7)));
  await writeAs(u, { p_writes: [{ kind: "item", id: "8", mode: "create", data: item(8) }, { kind: "prefs", id: "main", mode: "merge", base: null, data: { dailyGoal: 2 } }] });
  const before = await snap(u);
  for (const [q, why] of [
    ["update public.records set id = '0008' where user_id = $1 and kind = 'item' and id = '8'", "8 -> 0008"],
    ["update public.records set id = '9' where user_id = $1 and kind = 'item' and id = '8'", "8 -> 9"],
    ["update public.records set id = '7' where user_id = $1 and kind = 'item' and id = '007'", "007 -> 7"],
    ["update public.records set kind = 'log' where user_id = $1 and kind = 'item' and id = '8'", "item -> log"],
    ["update public.records set kind = 'item' where user_id = $1 and kind = 'prefs' and id = 'main'", "prefs -> item"],
  ]) {
    let refused = false;
    try { await as(u, (c) => c.query(q, [u])); } catch (e) { refused = /keeps its kind and number/i.test(e.message); }
    ok(refused, `refused: ${why}`);
  }
  eq(await snap(u), before, "nothing changed");
  await as(u, (c) => c.query("update public.records set data = data || '{\"note\": \"kept\"}' where user_id = $1 and kind = 'item' and id = '007'", [u]));
  eq((await su("select data->>'note' n from public.records where user_id = $1 and id = '007'", [u])).rows[0].n, "kept", "the old row stays editable");
});

// ================================================================== correction 3 (server): set-aside rows untouched
await check("C3 server: a new current pick never demotes a set-aside row", async () => {
  const u = await newUser();
  await oldRow(u, "item", "07", JSON.stringify(item(7, { status: "ACTIVE" })));
  await oldRow(u, "item", "75", JSON.stringify(item(76, { status: "ACTIVE" })));
  await oldRow(u, "item", "77", '{"id": 77.0000000000000001, "title": "Near", "type": "MANGA", "moment": "QUICK", "status": "ACTIVE", "queueOrder": 0}');
  const before = await snap(u, "id in ('07', '75', '77')");
  await writeAs(u, { p_writes: [{ kind: "item", id: "5", mode: "create", data: item(5, { status: "ACTIVE" }) }] });
  await writeAs(u, { p_writes: [{ kind: "item", id: "6", mode: "create", data: item(6, { status: "ACTIVE" }) }] });
  eq(await snap(u, "id in ('07', '75', '77')"), before, "set-aside rows unchanged");
  eq((await su("select data->>'status' s from public.records where user_id = $1 and id = '5'", [u])).rows[0].s, "UP_NEXT", "the readable old pick moved to Up next");
});

await check("C3 server: deleting a title never cascades onto a set-aside session", async () => {
  const u = await newUser();
  await writeAs(u, { p_writes: [{ kind: "item", id: "5", mode: "create", data: item(5) }, { kind: "log", id: "6", mode: "create", data: { id: 6, itemId: 5, moment: "QUICK", type: "MANGA", at: 1, minutes: 6, units: 1, kind: "PLUS" } }] });
  await oldRow(u, "log", "06", '{"id": 6, "itemId": 5, "moment": "QUICK", "type": "MANGA", "at": 1, "minutes": 6, "units": 1, "kind": "PLUS"}');
  await oldRow(u, "log", "8", '{"id": 9, "itemId": 5, "moment": "QUICK", "type": "MANGA", "at": 1, "minutes": 6, "units": 1, "kind": "PLUS"}');
  const before = await snap(u, "kind = 'log' and id in ('06', '8')");
  await writeAs(u, { p_writes: [{ kind: "item", id: "5", mode: "delete" }] });
  eq(await snap(u, "kind = 'log' and id in ('06', '8')"), before, "set-aside sessions unchanged");
  eq((await su("select deleted from public.records where user_id = $1 and kind = 'log' and id = '6'", [u])).rows[0].deleted, true, "the readable session went with its title");
});

await check("C3 server: replacing the profile leaves set-aside rows as they are", async () => {
  const u = await newUser();
  await writeAs(u, { p_writes: [{ kind: "item", id: "5", mode: "create", data: item(5) }] });
  await oldRow(u, "item", "02", JSON.stringify(item(2)));
  await oldRow(u, "log", "8", '{"id": 9, "itemId": 5, "moment": "QUICK", "type": "MANGA", "at": 1, "minutes": 6, "units": 1, "kind": "PLUS"}');
  await oldRow(u, "item", "70", JSON.stringify(item(71)));
  await oldRow(u, "log", "72", '{"id": 72, "itemId": 70, "moment": "QUICK", "type": "MANGA", "at": 1, "minutes": 6, "units": 1, "kind": "PLUS"}');
  const before = await snap(u, "id in ('02', '8', '70', '72')");
  const head = await as(u, (c) => callFn(c, "hobbies_head", {}));
  const rid = "restore-" + randomUUID();
  await as(u, (c) => callFn(c, "hobbies_restore_stage", { p_restore_id: rid, p_rows: [{ kind: "item", id: "50", data: item(50) }] }));
  const r = await as(u, (c) => c.query("select public.hobbies_restore_commit(p_restore_id => $1, p_expected_rev => $2::bigint, p_expected_count => 1, p_new_epoch => $3, p_device => 'phoneB') as r", [rid, head.rev, "epoch-" + randomUUID()]).then((x) => x.rows[0].r));
  eq(r.status, "replaced", JSON.stringify(r));
  eq(await snap(u, "id in ('02', '8', '70', '72')"), before, "set-aside rows (and a valid session of a set-aside title) unchanged");
  eq((await su("select deleted from public.records where user_id = $1 and kind = 'item' and id = '5'", [u])).rows[0].deleted, true, "a readable row the save doesn't have became a tombstone");
});

console.log(`\n${passed} passed, ${failed} failed`);
await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
process.exit(failed ? 1 : 0);

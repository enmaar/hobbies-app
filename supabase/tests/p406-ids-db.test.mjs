// P4-06 (D125-D129): title and session numbers, create clashes and the wire version on a REAL, ISOLATED PostgreSQL with
// made-up users (never the live project: it creates and drops its own database).
//   PGHOST/PGPORT/PGUSER (default localhost:5432 postgres) - a throwaway server (CI: a postgres:16 service container).
//   node supabase/tests/p406-ids-db.test.mjs
// Needs the `pg` package (CI installs it in supabase/tests).
import pg from "pg";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { plus as planPlus } from "../../web/progress.js";
import { runOperation, newOpId } from "../../web/syncwrite.js";
import { newWebId } from "../../web/ids.js";
import { createClash, withFreshIds } from "../../web/syncwrite.js";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_p406_test_${process.pid}`;
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };
const A = "33333333-3333-4333-8333-333333333333";
const B = "44444444-4444-4444-8444-444444444444";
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
async function as(user, fn, { role = "authenticated" } = {}) {
  const c = await pool.connect();
  await c.query("begin");
  await c.query(`set local role ${role}`);
  await c.query("select set_config('request.jwt.claims', $1, true)", [JSON.stringify(user ? { sub: user, role } : { role })]);
  try { const r = await fn(c); await c.query("commit"); c.release(); return r; }
  catch (e) { await c.query("rollback").catch(() => {}); c.release(); throw e; }
}
const rpc = (c, name, args) => c.query(`select public.${name}(${Object.keys(args).map((k, i) => `${k} => $${i + 1}`).join(", ")}) as r`,
  Object.values(args).map((v) => (v !== null && typeof v === "object" ? JSON.stringify(v) : v))).then((x) => x.rows[0].r);
const write = (user, args) => as(user, (c) => rpc(c, "hobbies_write", { p_device: "web", p_source: "web", ...args }));
const tryWrite = (user, args) => write(user, args).then((r) => ({ r }), (e) => ({ error: e.message }));
const row = async (u, kind, id) => (await su("select * from public.records where user_id=$1 and kind=$2 and id=$3", [u, kind, String(id)])).rows[0];
const count = async (u) => +(await su("select count(*) n from public.records where user_id=$1", [u])).rows[0].n;
const head = (u) => as(u, (c) => rpc(c, "hobbies_head", {}));
function item(id, p = {}) {
  return { id, title: `Title ${id}`, type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 0, chapter: 10, totalChapters: 200,
    minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null,
    addedAt: 1, startedAt: null, finishedAt: null, lastActivityAt: null, rating: null, note: null, ...p };
}
const logRow = (id, itemId, opId) => ({ id, itemId, moment: "QUICK", type: "MANGA", at: 1800000000000, minutes: 6, units: 1, kind: "PLUS", ...(opId ? { opId } : {}) });

// ------------------------------------------------------------------ setup: every migration up to B04b, a legacy profile, then P4-06
await su(sql("tests/supabase-shim.sql"));
const migrations = readdirSync(join(root, "migrations")).filter((f) => f.endsWith(".sql")).sort();
const p406 = migrations.find((f) => f.includes("p406"));
ok(p406, "the P4-06 migration exists");
for (const f of migrations.filter((f) => f !== p406)) await su(sql(`migrations/${f}`));
await su("insert into auth.users(id,email) values ($1,'a@test.invalid'),($2,'b@test.invalid')", [A, B]);
// A profile from before P4-06: ordinary numbers, an old web number, and two rows an old client could have written in
// a spelling P4-06 no longer accepts (kept exactly; only new rows are checked).
const legacyRows = [["item", "1", item(1, { status: "ACTIVE" })], ["item", "2", item(2)], ["item", "1800000000000123", item(1800000000000123)],
  ["log", "11", logRow(11, 1)], ["item", "007", item(7, { title: "Old alias" })], ["item", "9007199254740993", { id: "9007199254740993", title: "Old big" }],
  ["rpg", "hero", { heroClass: "MONK", seed: "9007199254740993", claimed: ["drop:1:0", "kill:2"] }], ["prefs", "main", { dailyGoal: 2 }]];
for (const [k, id, d] of legacyRows) await su("insert into public.records(user_id,kind,id,data,updated_by) values ($1,$2,$3,$4,'phone')", [A, k, id, JSON.stringify(d)]);
const before = (await su("select kind,id,data::text,deleted,rev from public.records order by kind,id")).rows;
await su(sql(`migrations/${p406}`));

await check("P4-06 migration: every existing row, id spelling, tombstone and change number is unchanged (no re-key)", async () => {
  const after = (await su("select kind,id,data::text,deleted,rev from public.records order by kind,id")).rows;
  eq(after, before);
  eq((await su("select data->>'seed' s from public.records where kind='rpg'")).rows[0].s, "9007199254740993");
});
await check("P4-06 migration: running it again changes nothing", async () => {
  await su(sql(`migrations/${p406}`));
  eq((await su("select kind,id,data::text,deleted,rev from public.records order by kind,id")).rows, before);
});

// ------------------------------------------------------------------ D126: the server check, against the shared cases
await check("D126 server: a new title is accepted exactly for the safe spellings of the shared cases", async () => {
  for (const c of fx.number) {
    const id = c.s;
    const num = /^[0-9]+$/.test(id) ? id : "0";
    const r = await tryWrite(B, { p_writes: [{ kind: "item", id, mode: "create", data: { ...item(1), id: Number(num) > 0 && num.length <= 16 ? Number(num) : id } }] });
    if (c.n != null && c.n === id) {
      ok(r.r?.status === "applied", `${id} should be applied: ${JSON.stringify(r)}`);
    } else {
      ok((r.error && /not a safe/i.test(r.error)) || (r.r && r.r.status !== "applied"), `${JSON.stringify(id)} must be refused: ${JSON.stringify(r)}`);
      ok(!(await row(B, "item", id)), `${id} not written`);
    }
  }
});
await check("D126 server: the row's own id must equal its number; a session's title number must be safe", async () => {
  const r1 = await tryWrite(B, { p_writes: [{ kind: "item", id: "60", mode: "create", data: item(61) }] });
  ok(/not a safe|does not match/i.test(r1.error ?? ""), JSON.stringify(r1));
  const r2 = await tryWrite(B, { p_writes: [{ kind: "item", id: "61", mode: "create", data: { ...item(61), id: "61" } }] });
  eq(r2.r?.status, "applied", "the same number as text is the same number");
  // Through the safe function a session for an unknown (unsafe) title number is already refused; the direct path is
  // refused by the P4-06 check. Either way nothing is written.
  for (const [lid, itemId] of [["62", "9007199254740993"], ["63", 61.5]]) {
    const r = await tryWrite(B, { p_writes: [{ kind: "log", id: lid, mode: "create", data: { ...logRow(+lid, 61), itemId } }] });
    ok(r.error || r.r.status !== "applied", JSON.stringify(r));
    let refused = false;
    try { await as(B, (c) => c.query("insert into public.records(user_id,kind,id,data) values ($1,'log',$2,$3)", [B, lid, JSON.stringify({ ...logRow(+lid, 61), itemId })])); } catch (e) { refused = /not a safe/i.test(e.message); }
    ok(refused, `direct session ${lid} refused`);
    ok(!(await row(B, "log", lid)), `${lid} not written`);
  }
});
await check("D126 server: one bad number in a call writes nothing of it (no partial write), atomic or not", async () => {
  const n0 = await count(B);
  for (const atomic of [true, false]) {
    const r = await tryWrite(B, { p_atomic: atomic, p_writes: [{ kind: "item", id: "70", mode: "create", data: item(70) }, { kind: "item", id: "0071", mode: "create", data: item(71) }] });
    ok(r.error, `refused (atomic ${atomic})`);
    eq(await count(B), n0, "nothing written");
  }
});
await check("D126 server: old rows in an old spelling stay usable (edit, delete) but no new one can be made", async () => {
  const old = await row(A, "item", "007");
  const r = await write(A, { p_writes: [{ kind: "item", id: "007", mode: "merge", base: old.data, data: { ...old.data, note: "kept" } }] });
  eq(r.status, "applied");
  eq((await write(A, { p_writes: [{ kind: "item", id: "007", mode: "delete" }] })).status, "applied");
  eq((await row(A, "item", "007")).deleted, true);
  ok((await tryWrite(A, { p_writes: [{ kind: "item", id: "0007", mode: "create", data: item(7) }] })).error);
});
await check("D126 server (review round 1): an edit can't make a row's own id or a session's title number disagree; null = absent", async () => {
  const cur = await row(B, "item", "61");
  for (const mode of ["replace", "merge"]) {
    const r = await tryWrite(B, { p_writes: [{ kind: "item", id: "61", mode, base_rev: +cur.rev, base: cur.data, data: { ...cur.data, id: 62 } }] });
    ok(r.error || r.r.status !== "applied", `${mode} with another id refused: ${JSON.stringify(r)}`);
    eq(JSON.stringify((await row(B, "item", "61")).data), JSON.stringify(cur.data), "row unchanged");
  }
  let refused = false;
  try { await as(B, (c) => c.query("update public.records set data = jsonb_set(data, '{id}', '62') where user_id = $1 and kind = 'item' and id = '61'", [B])); } catch (e) { refused = /does not match/i.test(e.message); }
  ok(refused, "direct update refused");
  eq((await write(B, { p_writes: [{ kind: "log", id: "64", mode: "create", data: logRow(64, 61) }] })).status, "applied");
  const lg = await row(B, "log", "64");
  refused = false;
  try { await as(B, (c) => c.query("update public.records set data = jsonb_set(data, '{itemId}', '\"061\"') where user_id = $1 and kind = 'log' and id = '64'", [B])); } catch (e) { refused = /not a safe/i.test(e.message); }
  ok(refused, "a session's title number can't become unsafe");
  eq(JSON.stringify((await row(B, "log", "64")).data), JSON.stringify(lg.data));
  // An ordinary edit that leaves the fields alone is fine; JSON null id is treated as absent (as on every client).
  eq((await write(B, { p_writes: [{ kind: "item", id: "61", mode: "merge", base: cur.data, data: { ...cur.data, note: "ok" } }] })).status, "applied");
  eq((await write(B, { p_writes: [{ kind: "item", id: "65", mode: "create", data: { ...item(65), id: null } }] })).status, "applied");
});
await check("D126 server: a direct table insert (old app path) is checked too; other kinds are not numbers and are untouched", async () => {
  let refused = false;
  try { await as(B, (c) => c.query("insert into public.records(user_id,kind,id,data) values ($1,'item','08',$2)", [B, JSON.stringify(item(8))])); } catch (e) { refused = /not a safe/i.test(e.message); }
  ok(refused, "direct insert refused");
  eq((await write(B, { p_writes: [{ kind: "prefs", id: "main", mode: "create", data: { dailyGoal: 3 } }] })).status, "applied");
});
await check("D126 server: a replacement (restore) with one unsafe number is refused whole; the profile is unchanged", async () => {
  const snap = (await su("select kind,id,data::text,deleted from public.records where user_id=$1 order by kind,id", [A])).rows;
  const h = await head(A);
  const rows = [{ kind: "item", id: "1", data: item(1) }, { kind: "item", id: "02", data: item(2) }];
  await as(A, (c) => rpc(c, "hobbies_restore_stage", { p_restore_id: "p406-restore-1", p_rows: rows }));
  let err = null;
  let res = null;
  try { res = await as(A, (c) => rpc(c, "hobbies_restore_commit", { p_restore_id: "p406-restore-1", p_expected_rev: h.rev, p_expected_count: 2, p_new_epoch: "history-x1", p_device: "phoneR" })); } catch (e) { err = e.message; }
  if (!err) throw new Error(`commit not refused: ${JSON.stringify(res)}`);
  ok(err && /not a safe/i.test(err), `commit refused: ${err}`);
  eq((await su("select kind,id,data::text,deleted from public.records where user_id=$1 order by kind,id", [A])).rows, snap, "profile unchanged");
  eq((await head(A)).epoch, h.epoch, "same save history");
});

// ------------------------------------------------------------------ D129: wire version
await check("D129 head answers wire and wireMin (version 1); without the row it answers nothing (= 1)", async () => {
  const h = await head(B);
  eq([h.wire, h.wireMin], [1, 1]);
  await su("delete from public.hobbies_wire");
  const h2 = await head(B);
  eq([h2.wire ?? null, h2.wireMin ?? null], [null, null]);
  await su("insert into public.hobbies_wire(wire, wire_min) values (1, 1)");
});
await check("D129 the wire row is not writable by users", async () => {
  let denied = false;
  try { await as(B, (c) => c.query("update public.hobbies_wire set wire_min = 9")); } catch (e) { denied = /permission denied/.test(e.message); }
  ok(denied);
});

// ------------------------------------------------------------------ D127: concurrent create / retry / delete
await write(B, { p_writes: [{ kind: "item", id: "500", mode: "create", data: item(500, { status: "ACTIVE" }) }] });
const curOf = async (u, id) => { const r = await row(u, "item", id); return { data: r.data, rev: +r.rev, deleted: r.deleted }; };
const call = (u) => (args) => write(u, args);
function plusOp(u, logId, opId) {
  return runOperation({
    call: call(u), opId, intent: { kind: "PLUS", itemId: 500, logId }, source: "web",
    current: null,
    plan: (cur) => { const p = planPlus(cur, null, 1800000000000); return { writes: [{ kind: "item", id: "500", data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }] }; },
  });
}
await check("D127 a +1 whose new session number is already taken is a clash: nothing applied, and it is retried with fresh ids (counted once)", async () => {
  const taken = newWebId();
  await write(B, { p_writes: [{ kind: "log", id: String(taken), mode: "create", data: logRow(taken, 500) }] });
  const before = await curOf(B, 500);
  let first = true;
  const res = await withFreshIds(async () => {
    const logId = first ? taken : newWebId(); first = false;
    const opId = newOpId("web:plus");
    return runOperation({ call: call(B), opId, intent: { kind: "PLUS", itemId: 500, logId }, source: "web", current: await curOf(B, 500),
      plan: (cur) => { const p = planPlus(cur, null, 1800000000000); return { writes: [{ kind: "item", id: "500", data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }] }; } });
  });
  eq(res.status, "applied");
  eq(res.tries, 2, "second try with a fresh number");
  eq((await curOf(B, 500)).data.chapter, before.data.chapter + 1, "counted once");
  eq((await row(B, "log", taken)).data.opId, undefined, "the other session is untouched");
});
await check("D127 a clash on a deleted session number is also a clash (never brings it back), not 'title deleted'", async () => {
  const taken = newWebId();
  await write(B, { p_writes: [{ kind: "log", id: String(taken), mode: "create", data: logRow(taken, 500) }] });
  await write(B, { p_writes: [{ kind: "log", id: String(taken), mode: "delete" }] });
  const opId = newOpId("web:plus");
  const r = await runOperation({ call: call(B), opId, intent: { kind: "PLUS", itemId: 500, logId: taken }, source: "web", current: await curOf(B, 500),
    plan: (cur) => { const p = planPlus(cur, null, 1800000000000); return { writes: [{ kind: "item", id: "500", data: p.after }, { kind: "log", id: String(taken), mode: "create", data: { id: taken, ...p.log, opId } }] }; } });
  eq(r.status, "clash");
  eq((await row(B, "log", taken)).deleted, true, "still deleted");
});
await check("D127 a new title whose number is taken: refused as a clash, retried with a fresh number, the old title untouched", async () => {
  const taken = newWebId();
  await write(B, { p_writes: [{ kind: "item", id: String(taken), mode: "create", data: item(taken, { title: "Mine" }) }] });
  let n = 0;
  const res = await withFreshIds(async () => {
    const id = n++ === 0 ? taken : newWebId();
    const r = await write(B, { p_writes: [{ kind: "item", id: String(id), mode: "create", data: item(id, { title: "New" }) }] });
    const writes = [{ kind: "item", id: String(id), mode: "create" }];
    return createClash(r, writes) ? { status: "clash" } : { ...r, id };
  });
  eq(res.status, "applied"); eq(res.tries, 2);
  eq((await row(B, "item", taken)).data.title, "Mine");
  eq((await row(B, "item", res.id)).data.title, "New");
});
await check("D127 retry: the same +1 sent twice (lost answer) counts once; two real +1s at once both count", async () => {
  const c0 = (await curOf(B, 500)).data.chapter;
  const opId = newOpId("web:plus"); const logId = newWebId();
  const a = await runOperation({ call: call(B), opId, intent: { kind: "PLUS", itemId: 500, logId }, source: "web", current: await curOf(B, 500),
    plan: (cur) => { const p = planPlus(cur, null, 1800000000000); return { writes: [{ kind: "item", id: "500", data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }] }; } });
  const b = await runOperation({ call: call(B), opId, intent: { kind: "PLUS", itemId: 500, logId }, source: "web", current: await curOf(B, 500),
    plan: (cur) => { const p = planPlus(cur, null, 1800000000000); return { writes: [{ kind: "item", id: "500", data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }] }; } });
  eq([a.status, b.status], ["applied", "duplicate"]);
  eq((await curOf(B, 500)).data.chapter, c0 + 1);
  const both = await Promise.all([0, 1].map(async () => {
    const id = newWebId(); const op = newOpId("web:plus");
    return runOperation({ call: call(B), opId: op, intent: { kind: "PLUS", itemId: 500, logId: id }, source: "web", current: await curOf(B, 500),
      plan: (cur) => { const p = planPlus(cur, null, 1800000000000); return { writes: [{ kind: "item", id: "500", data: p.after }, { kind: "log", id: String(id), mode: "create", data: { id, ...p.log, opId: op } }] }; } });
  }));
  eq(both.map((x) => x.status), ["applied", "applied"]);
  eq((await curOf(B, 500)).data.chapter, c0 + 3);
});
await check("D127 two devices creating the same new number at the same moment: one wins, the other is a clash; neither overwritten", async () => {
  const id = newWebId();
  const rs = await Promise.all(["web", "claude"].map((who) => write(B, { p_device: who, p_source: who, p_writes: [{ kind: "item", id: String(id), mode: "create", data: item(id, { title: who }) }] }).catch((e) => ({ status: "error", e: e.message }))));
  const applied = rs.filter((r) => r.status === "applied").length;
  const clashes = rs.filter((r) => createClash(r, [{ kind: "item", id: String(id), mode: "create" }])).length;
  eq([applied, clashes], [1, 1], JSON.stringify(rs));
  ok(["web", "claude"].includes((await row(B, "item", id)).data.title));
});
await check("D127 delete racing a create of a session: the tombstone stays, nothing is resurrected", async () => {
  const id = newWebId();
  await write(B, { p_writes: [{ kind: "item", id: String(id), mode: "create", data: item(id) }] });
  await Promise.all([
    write(B, { p_writes: [{ kind: "item", id: String(id), mode: "delete" }] }),
    write(B, { p_writes: [{ kind: "log", id: String(id + 1), mode: "create", data: logRow(id + 1, id) }] }).catch(() => null),
  ]);
  eq((await row(B, "item", id)).deleted, true);
  const l = await row(B, "log", id + 1);
  ok(!l || l.deleted, "the session is gone with its title (or never written)");
});

console.log(`\n${passed} passed, ${failed} failed`);
await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
process.exit(failed ? 1 : 0);

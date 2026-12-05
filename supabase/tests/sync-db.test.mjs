// B04b: integration tests of the sync migration and RPC functions on a REAL, ISOLATED PostgreSQL with made-up users.
// Never point this at the live project: it creates and drops its own database.
//   PGHOST/PGPORT/PGUSER (default localhost:5432 postgres) — a throwaway server (CI: a postgres:16 service container).
//   node supabase/tests/sync-db.test.mjs
// Needs the `pg` package (CI installs it in supabase/tests).
import pg from "pg";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { plus as planPlus, finish as planFinish, nextAfterFinish } from "../../web/progress.js";
import { runOperation, newOpId } from "../../web/syncwrite.js";
import { placeOf, withPlace, setAside } from "../../web/places.js";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_b04b_test_${process.pid}`;
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };

const A = "11111111-1111-4111-8111-111111111111";
const B = "22222222-2222-4222-8222-222222222222";

let passed = 0, failed = 0;
const results = [];
async function check(name, fn) {
  try { await fn(); passed++; results.push(`PASS ${name}`); console.log(`PASS ${name}`); }
  catch (e) { failed++; results.push(`FAIL ${name}: ${e.message}`); console.log(`FAIL ${name}\n  ${e.stack}`); }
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

// Runs fn(client) as a signed-in user (role authenticated + JWT claims, as PostgREST does), in one transaction.
async function as(user, fn, { role = "authenticated", keepOpen = false } = {}) {
  const c = await pool.connect();
  await c.query("begin");
  await c.query(`set local role ${role}`);
  await c.query("select set_config('request.jwt.claims', $1, true)", [JSON.stringify(user ? { sub: user, role } : { role })]);
  try {
    const r = await fn(c);
    if (keepOpen) return { r, c };
    await c.query("commit"); c.release(); return r;
  } catch (e) { await c.query("rollback").catch(() => {}); c.release(); throw e; }
}
const rpc = (c, name, args) => c.query(`select public.${name}(${Object.keys(args).map((k, i) => `${k} => $${i + 1}`).join(", ")}) as r`,
  Object.values(args).map((v) => (v !== null && typeof v === "object" ? JSON.stringify(v) : v))).then((x) => x.rows[0].r);
const write = (user, args, opts) => as(user, (c) => rpc(c, "hobbies_write", { p_device: "phoneA", ...args }), opts);

function item(id, p = {}) {
  return { id, title: `Title ${id}`, type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 0, chapter: 0, totalChapters: null,
    minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, seasonEpisodes: null, episodeMinutes: null,
    addedAt: 1, startedAt: null, finishedAt: null, lastActivityAt: null, rating: null, note: null, ...p };
}
const row = async (user, kind, id) => (await su("select * from public.records where user_id=$1 and kind=$2 and id=$3", [user, kind, String(id)])).rows[0];
const items = async (user) => (await su("select id, data, rev from public.records where user_id=$1 and kind='item' and not deleted", [user])).rows;

// ------------------------------------------------------------------ 34. migration keeps existing records
await su(sql("tests/supabase-shim.sql"));
for (const f of ["20261128000000_online_profile.sql", "20261128150000_pair_codes.sql", "20261129100000_rpg_kind.sql"]) await su(sql(`migrations/${f}`));
await su("insert into auth.users(id,email) values ($1,'a@test.invalid'),($2,'b@test.invalid')", [A, B]);
// A legacy profile (written the old way), several rows with the SAME timestamp.
const legacy = [];
for (let n = 1; n <= 30; n++) legacy.push(["item", String(n), item(n, { status: n === 1 ? "ACTIVE" : "UP_NEXT", queueOrder: n })]);
for (let n = 1; n <= 40; n++) legacy.push(["log", String(1000 + n), { id: 1000 + n, itemId: (n % 30) + 1, moment: "QUICK", type: "MANGA", at: 1700000000000 + n, minutes: 6, units: 1, kind: "PLUS", opId: n === 5 ? "claude-op-5" : undefined }]);
legacy.push(["rpg", "hero", { heroClass: "MONK", name: "Hero", seed: "9007199254740993", gold: 120, claimed: ["a", "b"] }]);
legacy.push(["prefs", "main", { dailyGoal: 2 }]);
await su("alter table public.records disable trigger records_touch");
for (const [kind, id, data] of legacy) await su("insert into public.records(user_id,kind,id,data,updated_at,updated_by) values ($1,$2,$3,$4,'2026-11-30T10:00:00Z','phone')", [A, kind, id, JSON.stringify(data)]);
await su("alter table public.records enable trigger records_touch");
await su("update public.records set deleted = true where user_id=$1 and kind='item' and id='30'", [A]);
const before = (await su("select kind,id,data::text,deleted,updated_at from public.records order by kind,id")).rows;
await su(sql("migrations/20261201120000_b04b_reliable_sync.sql"));

await check("34 migration: every existing record, id, data, tombstone and timestamp is unchanged", async () => {
  const after = (await su("select kind,id,data::text,deleted,updated_at from public.records order by kind,id")).rows;
  eq(after.length, before.length, "row count");
  eq(JSON.stringify(after), JSON.stringify(before), "rows");
  const revs = (await su("select rev from public.records where user_id=$1 order by rev", [A])).rows.map((r) => +r.rev);
  eq(new Set(revs).size, revs.length, "unique change numbers");
  ok(revs.every((r) => r >= 1), "all numbered");
  const head = (await su("select rev from public.sync_heads where user_id=$1", [A])).rows[0];
  eq(+head.rev, Math.max(...revs), "head = highest change number");
});
await check("34 migration: the hero's 64-bit seed and Claude's operation_id are kept exactly", async () => {
  eq((await row(A, "log", 1005)).data.opId, "claude-op-5");
  eq((await su("select data->>'seed' s from public.records where kind='rpg'")).rows[0].s, "9007199254740993");
});
await check("34 migration: running it again changes nothing (idempotent)", async () => {
  const s1 = (await su("select kind,id,rev,data::text from public.records order by kind,id")).rows;
  await su(sql("migrations/20261201120000_b04b_reliable_sync.sql"));
  const s2 = (await su("select kind,id,rev,data::text from public.records order by kind,id")).rows;
  eq(JSON.stringify(s2), JSON.stringify(s1));
});

// ------------------------------------------------------------------ 35. account isolation and authorization
await check("35 a user can't read or write another user's profile, directly or through the functions", async () => {
  const seen = await as(B, (c) => c.query("select count(*)::int n from public.records").then((r) => r.rows[0].n));
  eq(seen, 0, "B sees none of A's rows");
  let refused = false;
  try { await as(B, (c) => rpc(c, "hobbies_write", { p_writes: [{ kind: "item", id: "1", mode: "merge", base: {}, data: { id: 1, title: "x" } }], p_user: A })); } catch (e) { refused = /not your profile/i.test(e.message); }
  ok(refused, "passing someone else's user id is refused");
  const r = await as(B, (c) => rpc(c, "hobbies_write", { p_writes: [{ kind: "item", id: "1", mode: "delete" }] }));
  eq(r.status, "applied");
  eq((await row(A, "item", 1)).deleted, false, "A's title untouched (B wrote its own row)");
  const heads = await as(B, (c) => c.query("select user_id from public.sync_heads").then((x) => x.rows.map((y) => y.user_id)));
  eq(heads, [B], "B sees only its own head");
});
await check("35 not signed in (anon) can't call the functions or read anything", async () => {
  let refused = 0;
  for (const f of [(c) => rpc(c, "hobbies_head", {}), (c) => rpc(c, "hobbies_write", { p_writes: [] })]) {
    try { await as(null, f, { role: "anon" }); } catch (e) { if (/permission denied|Not signed in/i.test(e.message)) refused++; }
  }
  eq(refused, 2);
  eq(await as(null, (c) => c.query("select count(*)::int n from public.records").then((r) => r.rows[0].n), { role: "anon" }), 0);
});
await check("35 the connector's service role acts only for the user it names; users can't write the new tables directly", async () => {
  const h = await as(null, (c) => rpc(c, "hobbies_head", { p_user: A }), { role: "service_role" });
  ok(+h.rev > 0 && h.items === 29, `head ${JSON.stringify(h)}`);
  for (const t of ["sync_heads", "sync_ops", "records_archive", "restore_stage"]) {
    let denied = false;
    try { await as(A, (c) => c.query(`delete from public.${t}`)); } catch (e) { denied = /permission denied/.test(e.message); }
    ok(denied, `${t} not writable by users`);
  }
});

// ------------------------------------------------------------------ helpers for A
const cur = async (id) => { const r = await row(A, "item", id); return { data: r.data, rev: +r.rev, deleted: r.deleted }; };
const call = (user, extra = {}) => (args) => write(user, { ...args, ...extra });
const progressPlan = (amount, now) => (it) => {
  const p = planPlus(it, amount, now);
  if (p.refused) return { refused: p.refused };
  return { writes: [{ kind: "item", id: String(it.id), data: p.after }, { kind: "log", id: String(5000 + now % 100000), mode: "create", data: { id: 5000 + now % 100000, ...p.log } }] };
};

// ------------------------------------------------------------------ 8. concurrent legitimate increments
await check("8 two clients +1 the same title from the same old view: both count (compare-and-set + plan again)", async () => {
  const start = await cur(2);
  const r1 = await runOperation({ call: call(A, { p_source: "web" }), opId: "op-web-1", intent: { t: "plus", id: 2 }, current: start, plan: progressPlan(null, 1001), source: "web" });
  const r2 = await runOperation({ call: call(A, { p_source: "claude" }), opId: "op-claude-1", intent: { t: "plus", id: 2 }, current: start, plan: progressPlan(null, 1002), source: "claude" });
  eq([r1.status, r2.status], ["applied", "applied"]);
  eq((await cur(2)).data.chapter, start.data.chapter + 2, "two increments, not one");
  const logs = (await su("select count(*)::int n from public.records where user_id=$1 and kind='log' and data->>'itemId'='2' and not deleted and id in ('6001','6002')", [A])).rows[0].n;
  eq(logs, 2, "both logs");
});
await check("8 truly simultaneous increments in two connections: both count", async () => {
  const start = await cur(3);
  await Promise.all([1, 2, 3].map((k) => runOperation({ call: call(A), opId: `op-par-${k}`, intent: { t: "plus", id: 3, k }, current: start, plan: progressPlan(null, 2000 + k), source: "phone" })));
  eq((await cur(3)).data.chapter, start.data.chapter + 3);
});

// ------------------------------------------------------------------ 4/5/6/15. retries and operation ids
await check("4/15 a retried request (answer lost) is applied once and answered from the first time", async () => {
  const start = await cur(4);
  const args = { call: call(A, { p_source: "claude" }), opId: "claude:retry-1", intent: { tool: "log_progress", id: 4 }, current: start, plan: progressPlan(null, 3001), source: "claude" };
  eq((await runOperation(args)).status, "applied");
  const again = await runOperation({ ...args, current: await cur(4) });
  eq(again.status, "duplicate");
  eq((await cur(4)).data.chapter, start.data.chapter + 1, "counted once");
});
await check("5 concurrent requests with the same operation id are applied at most once", async () => {
  const start = await cur(5);
  const w = [{ kind: "item", id: "5", mode: "replace", base_rev: start.rev, data: { ...start.data, chapter: start.data.chapter + 1 } }];
  const first = await write(A, { p_writes: w, p_op_id: "same-op", p_op_hash: "h" }, { keepOpen: true }); // holds the profile lock
  const second = write(A, { p_writes: w, p_op_id: "same-op", p_op_hash: "h" }); // waits for the lock
  await new Promise((r) => setTimeout(r, 300));
  await first.c.query("commit"); first.c.release();
  eq(first.r.status, "applied");
  eq((await second).status, "duplicate");
  eq((await cur(5)).data.chapter, start.data.chapter + 1);
});
await check("6 the same operation id with different parameters is refused, not treated as done", async () => {
  const start = await cur(6);
  const ok1 = await write(A, { p_writes: [{ kind: "item", id: "6", mode: "replace", base_rev: start.rev, data: { ...start.data, chapter: 1 } }], p_op_id: "op-x", p_op_hash: '["amount",1]' });
  eq(ok1.status, "applied");
  const r = await write(A, { p_writes: [{ kind: "item", id: "7", mode: "merge", base: {}, data: { id: 7, chapter: 99 } }], p_op_id: "op-x", p_op_hash: '["amount",5]' });
  eq(r.status, "mismatch");
  eq((await cur(7)).data.chapter, 0, "nothing written");
});
await check("6 distinct activities with different ids are not duplicates", async () => {
  const s = await cur(8);
  for (const k of [1, 2]) await runOperation({ call: call(A), opId: `distinct-${k}`, intent: { id: 8 }, current: await cur(8), plan: progressPlan(null, 4000 + k), source: "phone" });
  eq((await cur(8)).data.chapter, s.data.chapter + 2);
});

// ------------------------------------------------------------------ 9. concurrent finish and queue promotion
await check("9 two clients finish the same title at once: one FINISH, one promotion, never two picks", async () => {
  // Moment DECK: 101 is the pick, 102 and 103 in Up next.
  const mk = (id, status, q) => ({ kind: "item", id: String(id), mode: "create", data: item(id, { type: "GAME", moment: "DECK", status, queueOrder: q }) });
  eq((await write(A, { p_writes: [mk(101, "ACTIVE", 0), mk(102, "UP_NEXT", 1), mk(103, "UP_NEXT", 2)] })).status, "applied");
  const all = async () => (await items(A)).map((r) => r.data);
  const finishPlan = (now) => (it) => {
    const p = planFinish(it, now);
    if (p.refused) return { refused: p.refused };
    return { writes: [{ kind: "item", id: String(it.id), data: p.after }, { kind: "log", id: String(900000 + now), mode: "create", data: { id: 900000 + now, ...p.log } }] };
  };
  const start = await cur(101);
  // Each client promotes the next title after its finish, in a second step (as the web does with nextAfterFinish).
  const finishAndPromote = async (opId, now) => {
    const r = await runOperation({ call: call(A), opId, intent: { t: "finish", id: 101 }, current: start, plan: finishPlan(now), source: "web" });
    if (r.status !== "applied") return r;
    const next = nextAfterFinish({ ...start.data }, await all(), true, now);
    if (next) await write(A, { p_writes: [{ kind: "item", id: String(next.id), mode: "merge", base: (await cur(next.id)).data, data: next }] });
    return r;
  };
  const [x, y] = await Promise.all([finishAndPromote("fin-1", 7001), finishAndPromote("fin-2", 7002)]);
  eq([x.status, y.status].sort(), ["applied", "refused"]);
  const deck = (await all()).filter((i) => i.moment === "DECK");
  eq(deck.filter((i) => i.status === "ACTIVE").length, 1, "one pick");
  eq(deck.find((i) => i.status === "ACTIVE").id, 102);
  const fin = (await su("select count(*)::int n from public.records where user_id=$1 and kind='log' and data->>'itemId'='101' and data->>'kind'='FINISH'", [A])).rows[0].n;
  eq(fin, 1, "one FINISH log");
});

// ------------------------------------------------------------------ 10. one current pick across clients
await check("10 two clients each start a different title in one moment: the latest stays the pick, the other moves to the front of Up next", async () => {
  const a = await cur(102), b = await cur(103);
  await write(A, { p_writes: [{ kind: "item", id: "103", mode: "merge", base: b.data, data: { ...b.data, status: "ACTIVE" } }], p_source: "web" });
  const deck = (await items(A)).map((r) => r.data).filter((i) => i.moment === "DECK");
  eq(deck.filter((i) => i.status === "ACTIVE").map((i) => i.id), [103]);
  const old = deck.find((i) => i.id === 102);
  eq(old.status, "UP_NEXT");
  ok(old.queueOrder < 0, "front of Up next");
  void a;
});
await check("10 one call that makes two picks in one moment is refused as a whole", async () => {
  const r = await write(A, { p_writes: [
    { kind: "item", id: "201", mode: "create", data: item(201, { moment: "CAR", type: "AUDIOBOOK", status: "ACTIVE" }) },
    { kind: "item", id: "202", mode: "create", data: item(202, { moment: "CAR", type: "AUDIOBOOK", status: "ACTIVE" }) }] });
  eq(r.status, "invalid");
  eq(await row(A, "item", 201), undefined, "nothing written");
});

// ------------------------------------------------------------------ 11. stale updates keep newer unrelated changes
await check("11 a stale edit (rating from an old view) keeps the newer progress and note made elsewhere", async () => {
  const old = await cur(9);
  await write(A, { p_writes: [{ kind: "item", id: "9", mode: "merge", base: old.data, data: { ...old.data, chapter: 50, note: "great" } }], p_source: "web" });
  await write(A, { p_writes: [{ kind: "item", id: "9", mode: "merge", base: old.data, data: { ...old.data, rating: 5 } }], p_source: "claude" });
  const now = (await cur(9)).data;
  eq([now.chapter, now.note, now.rating], [50, "great", 5]);
});
await check("11 a progress write from a stale view is refused (conflict) instead of overwriting", async () => {
  const old = await cur(10);
  await write(A, { p_writes: [{ kind: "item", id: "10", mode: "replace", base_rev: old.rev, data: { ...old.data, chapter: 3 } }] });
  const r = await write(A, { p_writes: [{ kind: "item", id: "10", mode: "replace", base_rev: old.rev, data: { ...old.data, chapter: 1 } }] });
  eq(r.status, "conflict");
  eq(r.results[0].data.chapter, 3, "the newer title comes back");
  eq((await cur(10)).data.chapter, 3);
});

// ------------------------------------------------------------------ 12. title + log together
await check("12 progress and its log are atomic: a log that can't be written (bad data) leaves the title unchanged", async () => {
  const s = await cur(11);
  const r = await write(A, { p_writes: [{ kind: "item", id: "11", mode: "replace", base_rev: s.rev, data: { ...s.data, chapter: 9 } }, { kind: "log", id: "x", mode: "create", data: "not an object" }] });
  eq(r.status, "invalid");
  eq((await cur(11)).data.chapter, s.data.chapter);
});
await check("12 a log for a title that no longer exists online is refused (titles and logs stay consistent)", async () => {
  const r = await write(A, { p_writes: [{ kind: "log", id: "9999", mode: "create", data: { id: 9999, itemId: 424242 } }] });
  eq(r.status, "deleted");
});

// ------------------------------------------------------------------ 17/18. pagination and the cursor
await check("18 reading by change number never skips rows, also when many share a timestamp and rows arrive meanwhile", async () => {
  const seen = new Map(); let cursor = 0; let page = 0;
  while (true) {
    const rows = (await as(A, (c) => c.query("select kind,id,rev from public.records where rev > $1 order by rev limit 7", [cursor]))).rows;
    if (!rows.length) break;
    if (page === 1) await write(A, { p_writes: [{ kind: "item", id: "777", mode: "create", data: item(777) }] }); // arrives mid-pagination
    for (const r of rows) seen.set(`${r.kind}:${r.id}`, +r.rev);
    cursor = +rows[rows.length - 1].rev; page++;
  }
  const all = (await su("select kind,id from public.records where user_id=$1", [A])).rows;
  eq(all.filter((r) => !seen.has(`${r.kind}:${r.id}`)).length, 0, "every row seen");
  ok(seen.has("item:777"), "the row added during pagination too");
});
await check("17 change numbers of one profile commit in order (a slower writer can't commit a lower number later)", async () => {
  const s = await cur(12);
  const slow = await write(A, { p_writes: [{ kind: "item", id: "12", mode: "merge", base: s.data, data: { ...s.data, note: "slow" } }] }, { keepOpen: true });
  const fast = write(A, { p_writes: [{ kind: "item", id: "13", mode: "merge", base: (await cur(13)).data, data: { ...(await cur(13)).data, note: "fast" } }] });
  await new Promise((r) => setTimeout(r, 200));
  const visible = (await su("select max(rev)::int m from public.records where user_id=$1", [A])).rows[0].m;
  await slow.c.query("commit"); slow.c.release(); await fast;
  ok((await cur(13)).rev > (await cur(12)).rev, "the waiting writer got the higher number");
  ok(visible < (await cur(12)).rev, "nothing became visible out of order");
});

// ------------------------------------------------------------------ 19. deletions
await check("19 a deleted title and its logs are tombstones; an outdated client can't bring them back", async () => {
  const s = await cur(14);
  eq((await write(A, { p_writes: [{ kind: "item", id: "14", mode: "delete" }], p_source: "web" })).status, "applied");
  const logsLeft = (await su("select count(*)::int n from public.records where user_id=$1 and kind='log' and data->>'itemId'='14' and not deleted", [A])).rows[0].n;
  eq(logsLeft, 0, "its logs deleted too");
  const r = await write(A, { p_writes: [{ kind: "item", id: "14", mode: "merge", base: s.data, data: { ...s.data, chapter: 99 } }] });
  eq(r.status, "deleted", "new protocol: refused with 'deleted'");
  await as(A, (c) => c.query("update public.records set deleted=false, data=data||'{\"chapter\":98}' where kind='item' and id='14'")); // an OLD client writing directly
  const after = await row(A, "item", 14);
  eq([after.deleted, after.data.chapter], [true, s.data.chapter], "old client ignored: still deleted, data kept for recovery");
});
await check("19 explicit recovery brings a deleted title and its logs back", async () => {
  eq((await as(A, (c) => rpc(c, "hobbies_undelete", { p_kind: "item", p_id: "14" }))).status, "restored");
  eq((await row(A, "item", 14)).deleted, false);
});

// ------------------------------------------------------------------ 32/33. hero writer
await check("32 the first phone that writes the hero becomes its writer; the web/Claude/another phone can't overwrite it", async () => {
  const h = await row(A, "rpg", "hero");
  const w = (dev, data, rev = +h.rev) => write(A, { p_device: dev, p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: rev, data }] });
  eq((await w("phoneA", { ...h.data, gold: 130 })).status, "applied");
  eq((await as(A, (c) => rpc(c, "hobbies_head", {}))).heroWriter, "phoneA");
  const h2 = await row(A, "rpg", "hero");
  eq((await w("phoneB", { ...h2.data, gold: 999 }, +h2.rev)).status, "not_writer");
  eq((await w(null, { ...h2.data, gold: 999 }, +h2.rev)).status, "not_writer");
  await as(A, (c) => c.query("update public.records set data = data || '{\"gold\":5}' where kind='rpg'")); // old client, directly
  eq((await row(A, "rpg", "hero")).data.gold, 130);
});
await check("32 a hero without a class never replaces a real hero (an empty new phone)", async () => {
  await su("update public.sync_heads set hero_writer = null where user_id=$1", [A]);
  const h = await row(A, "rpg", "hero");
  eq((await write(A, { p_device: "fresh", p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +h.rev, data: { gold: 0 } }] })).status, "invalid");
  eq((await write(A, { p_device: "fresh", p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: null, data: { heroClass: "MONK" } }] })).status, "conflict", "without having seen the hero: conflict");
  await su("update public.sync_heads set hero_writer = 'phoneA' where user_id=$1", [A]);
});
await check("32/33 safe transfer: the new phone claims with the generation it saw; the old phone is then refused", async () => {
  const head = await as(A, (c) => rpc(c, "hobbies_head", {}));
  eq((await as(A, (c) => rpc(c, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: head.heroGen + 5 }))).status, "changed", "stale generation refused");
  eq((await as(A, (c) => rpc(c, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: head.heroGen }))).status, "claimed");
  const h = await row(A, "rpg", "hero");
  eq((await write(A, { p_device: "phoneA", p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +h.rev, data: { ...h.data, gold: 1 } }] })).status, "not_writer", "old phone refused");
  eq((await write(A, { p_device: "phoneB", p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +h.rev, data: { ...h.data, gold: 140 } }] })).status, "applied");
});

// ------------------------------------------------------------------ 27/28/29. replacing the online profile with a restored save
await check("27 replace the online profile with a restored save: exact, archived, new history, deleted rows are tombstones", async () => {
  const head = await as(A, (c) => rpc(c, "hobbies_head", {}));
  const save = [
    { kind: "item", id: "1", data: item(1, { status: "ACTIVE", chapter: 42 }) },
    { kind: "item", id: "500", data: item(500, { title: "Only in the backup" }) },
    { kind: "log", id: "1001", data: { id: 1001, itemId: 1, at: 1, minutes: 6, units: 1, kind: "PLUS", moment: "QUICK", type: "MANGA" } },
    { kind: "item", id: "14", data: item(14) },
    { kind: "rpg", id: "hero", data: { heroClass: "MONK", gold: 77, seed: "9007199254740993" } },
    { kind: "prefs", id: "main", data: { dailyGoal: 3 } },
  ];
  eq((await as(A, (c) => rpc(c, "hobbies_restore_stage", { p_restore_id: "restore-0001", p_rows: save.slice(0, 3) }))).count, 3);
  eq((await as(A, (c) => rpc(c, "hobbies_restore_stage", { p_restore_id: "restore-0001", p_rows: save.slice(3) }))).count, 6);
  const live = (await items(A)).length;
  const r = await as(A, (c) => rpc(c, "hobbies_restore_commit", { p_restore_id: "restore-0001", p_expected_rev: head.rev, p_expected_count: 6, p_new_epoch: "history-2", p_device: "phoneR" }));
  eq(r.status, "replaced");
  const alive = (await su("select kind,id,data from public.records where user_id=$1 and not deleted and kind in ('item','log','rpg','prefs') order by kind,id", [A])).rows;
  eq(alive.map((x) => `${x.kind}:${x.id}`), ["item:1", "item:14", "item:500", "log:1001", "prefs:main", "rpg:hero"]);
  eq(alive.find((x) => x.kind === "item" && x.id === "1").data.chapter, 42);
  const archived = (await su("select count(*)::int n from public.records_archive where user_id=$1 and archive_id='restore-0001' and not deleted and kind='item'", [A])).rows[0].n;
  eq(archived, live, "every replaced title archived");
  const h2 = await as(A, (c) => rpc(c, "hobbies_head", {}));
  eq([h2.epoch, h2.heroWriter], ["history-2", "phoneR"]);
});
await check("28 interrupted replacement: committing again is answered from the first commit, nothing happens twice", async () => {
  const r = await as(A, (c) => rpc(c, "hobbies_restore_commit", { p_restore_id: "restore-0001", p_expected_rev: 1, p_expected_count: 6, p_new_epoch: "history-2", p_device: "phoneR" }));
  eq(r.status, "duplicate");
  eq(r.result.status, "replaced");
});
await check("28 a changed profile after the preview, or a partial upload, is refused without changing anything", async () => {
  const head = await as(A, (c) => rpc(c, "hobbies_head", {}));
  await as(A, (c) => rpc(c, "hobbies_restore_stage", { p_restore_id: "restore-0002", p_rows: [{ kind: "item", id: "1", data: item(1) }] }));
  eq((await as(A, (c) => rpc(c, "hobbies_restore_commit", { p_restore_id: "restore-0002", p_expected_rev: head.rev - 1, p_expected_count: 1, p_new_epoch: "history-3", p_device: "phoneR" }))).status, "changed");
  eq((await as(A, (c) => rpc(c, "hobbies_restore_commit", { p_restore_id: "restore-0002", p_expected_rev: head.rev, p_expected_count: 2, p_new_epoch: "history-3", p_device: "phoneR" }))).status, "incomplete");
  eq((await as(A, (c) => rpc(c, "hobbies_head", {}))).epoch, "history-2");
});
await check("29 writes from the abandoned save history (old epoch) are refused after a replacement", async () => {
  const s = await cur(500);
  const r = await write(A, { p_epoch: null, p_writes: [{ kind: "item", id: "500", mode: "merge", base: s.data, data: { ...s.data, chapter: 3 } }] });
  eq(r.status, "epoch");
  eq((await write(A, { p_epoch: "history-2", p_writes: [{ kind: "item", id: "500", mode: "merge", base: s.data, data: { ...s.data, chapter: 3 } }] })).status, "applied");
});

// ------------------------------------------------------------------ closeout: operation ids across save histories (user B)
const C = "33333333-3333-4333-8333-333333333333";
await su("insert into auth.users(id,email) values ($1,'c@test.invalid')", [C]);
const headOf = (u) => as(u, (c) => rpc(c, "hobbies_head", {}));
const curOf = async (u, id) => { const r = await row(u, "item", id); return { data: r.data, rev: +r.rev, deleted: r.deleted }; };
const logRow = (id, itemId, opId) => ({ id, itemId, moment: "QUICK", type: "MANGA", at: 1800000000000 + id, minutes: 6, units: 1, kind: "PLUS", ...(opId ? { opId } : {}) });
const plusWrites = (cur, logId, opId) => [
  { kind: "item", id: String(cur.data.id), mode: "replace", base_rev: cur.rev, data: { ...cur.data, chapter: cur.data.chapter + 1 } },
  { kind: "log", id: String(logId), mode: "create", data: logRow(logId, cur.data.id, opId) }];
async function replaceProfile(u, restoreId, rows, epoch, device = "phoneB") {
  const head = await headOf(u);
  await as(u, (c) => rpc(c, "hobbies_restore_stage", { p_restore_id: restoreId, p_rows: rows }));
  return as(u, (c) => rpc(c, "hobbies_restore_commit", { p_restore_id: restoreId, p_expected_rev: head.rev, p_expected_count: rows.length, p_new_epoch: epoch, p_device: device }));
}
eq((await write(B, { p_writes: [{ kind: "item", id: "50", mode: "create", data: item(50, { status: "ACTIVE", chapter: 5 }) }] })).status, "applied");

await check("4/29 closeout: an operation applied before the profile was replaced is never acknowledged in the new history unless its effect is there", async () => {
  // Applied in B's first history (no epoch yet), answer lost.
  const before = await curOf(B, 50);
  eq((await write(B, { p_writes: plusWrites(before, 7001, "op-lost"), p_op_id: "op-lost", p_op_hash: "plus:1" })).status, "applied");
  // The profile is replaced by a save that does NOT have that +1 (e.g. a backup from before it).
  eq((await replaceProfile(B, "restore-b-0001", [{ kind: "item", id: "50", data: item(50, { status: "ACTIVE", chapter: 5 }) }], "b-history-2")).status, "replaced");
  // The retry, now in the new history: its stored answer must not be given, and nothing is applied twice or silently.
  const now1 = await curOf(B, 50);
  const r = await write(B, { p_epoch: "b-history-2", p_writes: plusWrites(now1, 7001, "op-lost"), p_op_id: "op-lost", p_op_hash: "plus:1" });
  eq(r.status, "stale", "not 'duplicate': the +1 isn't in this profile");
  eq((await curOf(B, 50)).data.chapter, 5, "nothing written");
  // Retried with the abandoned history: refused by the history check first.
  eq((await write(B, { p_epoch: null, p_writes: plusWrites(now1, 7001, "op-lost"), p_op_id: "op-lost", p_op_hash: "plus:1" })).status, "epoch");
  // Same id, different request: still a mismatch in any history.
  eq((await write(B, { p_epoch: "b-history-2", p_writes: plusWrites(now1, 7002, "op-lost"), p_op_id: "op-lost", p_op_hash: "plus:5" })).status, "mismatch");
  // A new, legitimate operation after the replacement is applied normally.
  eq((await write(B, { p_epoch: "b-history-2", p_writes: plusWrites(now1, 7003, "op-new"), p_op_id: "op-new", p_op_hash: "plus:1" })).status, "applied");
  eq((await curOf(B, 50)).data.chapter, 6);
});
await check("4/29 closeout: when the replacing save already holds the operation's session, the retry is acknowledged (counted once)", async () => {
  const c1 = await curOf(B, 50);
  eq((await write(B, { p_epoch: "b-history-2", p_writes: plusWrites(c1, 7004, "op-kept"), p_op_id: "op-kept", p_op_hash: "plus:1" })).status, "applied");
  const kept = await curOf(B, 50);
  // A restored save that already includes that +1 and its session (the phone had it).
  const save = [{ kind: "item", id: "50", data: kept.data }, { kind: "log", id: "7004", data: logRow(7004, 50, "op-kept") }];
  eq((await replaceProfile(B, "restore-b-0002", save, "b-history-3")).status, "replaced");
  const r = await write(B, { p_epoch: "b-history-3", p_writes: plusWrites(await curOf(B, 50), 7004, "op-kept"), p_op_id: "op-kept", p_op_hash: "plus:1" });
  eq(r.status, "duplicate");
  eq((await curOf(B, 50)).data.chapter, kept.data.chapter, "not counted again");
  eq((await write(B, { p_epoch: "b-history-3", p_writes: plusWrites(await curOf(B, 50), 7004, "op-kept"), p_op_id: "op-kept", p_op_hash: "plus:1" })).status, "duplicate", "and recorded for this history");
});
await check("7 closeout: the archive of a replaced profile holds exactly what was online before (a usable recovery copy)", async () => {
  const before = (await su("select kind,id,data,deleted from public.records where user_id=$1 and kind in ('item','log','prefs','rpg') order by kind,id", [B])).rows;
  eq((await replaceProfile(B, "restore-b-0003", [{ kind: "item", id: "2", data: item(2) }], "b-history-4")).status, "replaced");
  const arch = (await su("select kind,id,data,deleted from public.records_archive where user_id=$1 and archive_id='restore-b-0003' order by kind,id", [B])).rows;
  eq(JSON.stringify(arch), JSON.stringify(before), "archive = the profile before, row by row (tombstones included)");
  // Recovering it is an ordinary replacement with the archived rows (explicit, staged, checked); then it is back exactly.
  const live = before.filter((x) => !x.deleted).map((x) => ({ kind: x.kind, id: x.id, data: x.data }));
  eq((await replaceProfile(B, "restore-b-0004", live, "b-history-5")).status, "replaced");
  const back = (await su("select kind,id,data from public.records where user_id=$1 and not deleted and kind in ('item','log','prefs','rpg') order by kind,id", [B])).rows;
  eq(JSON.stringify(back), JSON.stringify(live.map(({ kind, id, data }) => ({ kind, id, data }))), "recovered exactly");
  const epochs = (await headOf(B)).epoch;
  eq(epochs, "b-history-5");
});

// ------------------------------------------------------------------ closeout: hero generation
await check("6 closeout: a hero write is checked against the writer AND its ownership generation (a late write is refused)", async () => {
  const hero = { heroClass: "MONK", gold: 10, seed: "9007199254740993" };
  const hw = (dev, gen, data, rev) => write(B, { p_epoch: "b-history-5", p_device: dev, p_hero_gen: gen, p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: rev, data }] });
  // The replacement made phoneB the writer.
  let h = await headOf(B);
  eq(h.heroWriter, "phoneB");
  eq((await hw("phoneB", h.heroGen, hero, null)).status, "applied");
  const genOld = h.heroGen;
  // phoneA takes over, then phoneB takes it back (recovery): phoneB now holds a newer generation.
  eq((await as(B, (c) => rpc(c, "hobbies_claim_hero", { p_device: "phoneA", p_expected_gen: genOld }))).status, "claimed");
  h = await headOf(B);
  eq((await as(B, (c) => rpc(c, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h.heroGen }))).status, "claimed");
  h = await headOf(B);
  ok(h.heroGen === genOld + 2);
  const r0 = await row(B, "rpg", "hero");
  // A write phoneB sent before it lost the hero, arriving late: same device, old generation → refused.
  eq((await hw("phoneB", genOld, { ...hero, gold: 999 }, +r0.rev)).status, "not_writer");
  eq((await row(B, "rpg", "hero")).data.gold, 10);
  // phoneA (no longer the writer) can't either, whatever generation it says.
  eq((await hw("phoneA", h.heroGen, { ...hero, gold: 998 }, +r0.rev)).status, "not_writer");
  const ok1 = await hw("phoneB", h.heroGen, { ...hero, gold: 11 }, +r0.rev);
  eq(ok1.status, "applied");
  eq(ok1.heroGen, h.heroGen, "the answer says the generation");
  eq((await row(B, "rpg", "hero")).data.seed, "9007199254740993", "seed exact");
});

// ------------------------------------------------------------------ closeout: old app versions during the deployment
await check("8 closeout: an old app's direct write still works on a profile that was never replaced (compatibility)", async () => {
  await su("insert into public.records(user_id,kind,id,data) values ($1,'item','1',$2)", [C, JSON.stringify(item(1, { chapter: 1 }))]);
  await as(C, (c) => c.query("update public.records set data = data || '{\"chapter\":2}' where kind='item' and id='1'"));
  eq((await row(C, "item", 1)).data.chapter, 2);
});
await check("8 closeout: after a replacement, an old app's direct writes (abandoned history) are ignored, the functions still work", async () => {
  const target = 50;
  const before = await curOf(B, target);
  await as(B, (c) => c.query(`update public.records set data = data || '{"chapter":77}' where kind='item' and id='${target}'`));
  await as(B, (c) => c.query("insert into public.records(user_id,kind,id,data) values ($1,'item','888',$2) on conflict do nothing", [B, JSON.stringify(item(888))]));
  eq((await curOf(B, target)).data.chapter, before.data.chapter, "direct update ignored");
  eq(await row(B, "item", 888), undefined, "direct insert ignored");
  eq((await write(B, { p_epoch: "b-history-5", p_writes: [{ kind: "item", id: String(target), mode: "merge", base: before.data, data: { ...before.data, chapter: 78 } }] })).status, "applied");
  eq((await curOf(B, target)).data.chapter, 78);
});

// ------------------------------------------------------------------ closeout: undelete and paging
await check("19 closeout: undeleting a title brings back only the sessions deleted with it, never one deleted on its own", async () => {
  const mk = (id) => ({ kind: "log", id: String(id), mode: "create", data: logRow(id, 1) });
  eq((await write(C, { p_writes: [mk(11), mk(12), mk(13)] })).status, "applied");
  eq((await write(C, { p_writes: [{ kind: "log", id: "12", mode: "delete" }] })).status, "applied");
  eq((await write(C, { p_writes: [{ kind: "item", id: "1", mode: "delete" }] })).status, "applied");
  eq((await as(C, (c) => rpc(c, "hobbies_undelete", { p_kind: "item", p_id: "1" }))).status, "restored");
  const alive = (await su("select id from public.records where user_id=$1 and kind='log' and not deleted order by id", [C])).rows.map((x) => x.id);
  eq(alive, ["11", "13"], "session 12 stays deleted");
});
await check("18 closeout: a page boundary inside one multi-row write skips nothing, and the cursor only moves past saved rows", async () => {
  const start = +(await headOf(C)).rev;
  const ws = [1, 2, 3, 4, 5].map((k) => ({ kind: "item", id: String(100 + k), mode: "create", data: item(100 + k) }));
  eq((await write(C, { p_writes: ws })).status, "applied");
  let cursor = start; const got = [];
  for (let pageNo = 0; pageNo < 10; pageNo++) {
    const rows = (await as(C, (c) => c.query("select id, rev from public.records where rev > $1 order by rev limit 2", [cursor]))).rows;
    if (!rows.length) break;
    if (pageNo === 1) continue; // this page "failed to save": the cursor doesn't move, the same rows come again
    got.push(...rows.map((r) => r.id)); cursor = +rows[rows.length - 1].rev;
  }
  eq(got, ["101", "102", "103", "104", "105"], "every row once, in order");
});

// ------------------------------------------------------------------ closeout: rollback (only before B04b clients wrote)
await check("12 closeout: the rollback refuses once B04b clients have written (fix forward instead)", async () => {
  let refused = false;
  try { await su(sql("deploy-later/20261201140000_b04b_rollback.sql")); } catch (e) { refused = /roll forward/.test(e.message); }
  ok(refused, "refused with a clear message");
  eq((await su("select count(*)::int n from pg_proc where proname='hobbies_write'")).rows[0].n, 1, "nothing removed");
});
await check("12 closeout: before any B04b client wrote, the rollback restores the old behaviour exactly and the migration can be applied again", async () => {
  const RB = `${DB}_rb`;
  await admin.query(`drop database if exists ${RB}`);
  await admin.query(`create database ${RB}`);
  const p2 = new pg.Pool({ ...base, database: RB, max: 2 });
  try {
    await p2.query(sql("tests/supabase-shim.sql"));
    for (const f of ["20261128000000_online_profile.sql", "20261128150000_pair_codes.sql", "20261129100000_rpg_kind.sql"]) await p2.query(sql(`migrations/${f}`));
    await p2.query("insert into auth.users(id) values ($1)", [A]);
    await p2.query("insert into public.records(user_id,kind,id,data) values ($1,'item','1',$2),($1,'rpg','hero','{\"gold\":5}')", [A, JSON.stringify(item(1))]);
    await p2.query("update public.records set deleted=true where kind='item'");
    const snap = async () => JSON.stringify((await p2.query("select kind,id,data,deleted from public.records order by kind,id")).rows);
    const s1 = await snap();
    await p2.query(sql("migrations/20261201120000_b04b_reliable_sync.sql"));
    await p2.query(sql("deploy-later/20261201140000_b04b_rollback.sql"));
    eq(await snap(), s1, "data unchanged by migrate + rollback");
    // Old behaviour is back: a direct undelete by an old app works again (it is ignored while B04b is in place).
    const c = await p2.connect();
    await c.query("begin"); await c.query("set local role authenticated");
    await c.query("select set_config('request.jwt.claims', $1, true)", [JSON.stringify({ sub: A, role: "authenticated" })]);
    await c.query("update public.records set deleted=false where kind='item' and id='1'");
    await c.query("commit"); c.release();
    eq((await p2.query("select deleted from public.records where kind='item'")).rows[0].deleted, false, "old behaviour");
    await p2.query(sql("migrations/20261201120000_b04b_reliable_sync.sql"));
    const revs = (await p2.query("select rev from public.records order by kind")).rows.map((r) => r.rev);
    ok(revs.every((r) => r !== null), "applied again: every row numbered");
  } finally { await p2.end(); await admin.query(`drop database if exists ${RB}`); }
});

// ------------------------------------------------------------------ strict step (deploy later)
// ------------------------------------------------------------------ B05a closeout SEC-01: direct writes into another profile
// The records_rev trigger is SECURITY DEFINER and runs BEFORE row level security's WITH CHECK. A direct insert into another
// account's profile must be refused before the trigger changes anything (head change number, hero writer, rows).
const secHead = async (u) => (await su("select rev::text, epoch, hero_writer, hero_gen from public.sync_heads where user_id=$1", [u])).rows;
const secRows = async (u) => (await su("select kind,id,rev::text,deleted,data::text from public.records where user_id=$1 order by kind,id", [u])).rows;
async function refusedDirect(user, role, q, params) {
  try { await as(user, (c) => c.query(q, params), { role }); return false; } catch (e) { return /permission denied|not your profile|row-level security|violates/i.test(e.message); }
}
await check("SEC-01 user B can't change user A's head, hero or rows with direct table writes", async () => {
  // A's hero has a writer (B04b), so before the fix a hero insert by B was silently skipped by the trigger AFTER it had
  // already moved A's change number.
  // Two victims: A (a replaced profile: has a save history) and D (never replaced, its phone owns the hero). Before the
  // fix, B's writes into either were accepted without an error, and into D they moved D's change number.
  const D = "d5d5d5d5-0000-4000-8000-00000000b05a";
  await su("insert into auth.users (id) values ($1) on conflict do nothing", [D]);
  eq((await as(D, (c) => rpc(c, "hobbies_write", { p_device: "phoneD", p_writes: [{ kind: "item", id: "1", mode: "create", data: { id: 1, title: "D" } }, { kind: "rpg", id: "hero", mode: "replace", base_rev: null, data: { seed: 7, heroClass: "MONK" } }] }))).status, "applied");
  eq((await secHead(D))[0].hero_writer, "phoneD");
  for (const V of [D, A]) {
  const head0 = await secHead(V), rows0 = await secRows(V);
  const tries = [
    ["insert into public.records (user_id, kind, id, data) values ($1, 'rpg', 'hero', '{\"x\":1}')", [A]],
    ["insert into public.records (user_id, kind, id, data) values ($1, 'item', 'sec01', '{\"id\":1}')", [A]],
    ["insert into public.records (user_id, kind, id, data) values ($1, 'item', '1', '{}') on conflict (user_id, kind, id) do update set data = excluded.data", [A]],
    ["insert into public.records (user_id, kind, id, data, deleted) values ($1, 'log', 'sec01', '{}', true)", [A]],
  ];
  const accepted = [];
  for (const [q] of tries) if (!(await refusedDirect(B, "authenticated", q, [V]))) accepted.push(q.slice(0, 60));
  // An update/delete aimed at the victim's rows touches nothing (row level security hides them).
  await as(B, (c) => c.query("update public.records set data = '{}' where user_id = $1", [V]));
  await as(B, (c) => c.query("delete from public.records where user_id = $1", [V]));
  eq(await secHead(V), head0, `${V === A ? "A" : "D"}: head (change number, history, hero writer) unchanged; B's writes accepted without error: ${JSON.stringify(accepted)}`);
  eq(await secRows(V), rows0, "victim's rows unchanged");
  eq(accepted, [], "every direct write into another profile is refused with an error");
  }
});
await check("SEC-01 not signed in (anon) can't change any profile with direct table writes", async () => {
  const head0 = await secHead(A), rows0 = await secRows(A);
  const accepted = [];
  for (const [q, p] of [
    ["insert into public.records (user_id, kind, id, data) values ($1, 'rpg', 'hero', '{}')", [A]],
    ["insert into public.records (user_id, kind, id, data) values ($1, 'item', 'sec01anon', '{}')", [A]],
    ["insert into public.records (kind, id, data) values ('item', 'sec01anon2', '{}')", []],
  ]) if (!(await refusedDirect(null, "anon", q, p))) accepted.push(q.slice(0, 70));
  eq(await secHead(A), head0, `A's head unchanged; anon writes accepted without error: ${JSON.stringify(accepted)}`);
  eq(await secRows(A), rows0, "A's rows unchanged");
  eq((await su("select count(*)::int n from public.sync_heads where user_id is null")).rows[0].n, 0, "no head for nobody");
  eq(accepted, [], "every anon direct write is refused with an error");
});
await check("SEC-01 legitimate writes still work: own legacy direct write, the functions, the connector's service role", async () => {
  // A fresh user E (never replaced, no hero writer) writes its own row directly, like an app version before B04b.
  const E = "e5e5e5e5-0000-4000-8000-00000000b05a";
  await su("insert into auth.users (id) values ($1) on conflict do nothing", [E]);
  await as(E, (c) => c.query("insert into public.records (user_id, kind, id, data) values ($1, 'item', '1', '{\"id\":1,\"title\":\"own\"}')", [E]));
  const r = await row(E, "item", 1);
  ok(r && +r.rev >= 1, "E's own direct write applied with a change number");
  eq((await secHead(E))[0].rev, r.rev, "E's head moved with it");
  // Default user_id (auth.uid()) works too.
  await as(E, (c) => c.query("insert into public.records (kind, id, data) values ('item', '2', '{\"id\":2}')"));
  ok(await row(E, "item", 2), "insert without user_id lands in E's own profile");
  // The functions and the service role (connector) still write.
  eq((await as(E, (c) => rpc(c, "hobbies_write", { p_device: "phoneE", p_writes: [{ kind: "item", id: "3", mode: "create", data: { id: 3, title: "rpc" } }] }))).status, "applied");
  eq((await as(null, (c) => rpc(c, "hobbies_write", { p_device: "claude", p_source: "claude", p_user: E, p_writes: [{ kind: "item", id: "4", mode: "create", data: { id: 4, title: "connector" } }] }), { role: "service_role" })).status, "applied");
  // A hero write by E's own phone through the function claims the writer; E's own later direct hero write from another
  // device is still ignored quietly (B04b behaviour for older clients of the same account), without an error.
  eq((await as(E, (c) => rpc(c, "hobbies_write", { p_device: "phoneE", p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: null, data: { seed: 1, heroClass: "MONK" } }] }))).status, "applied");
  const h = (await secHead(E))[0];
  await as(E, (c) => c.query("insert into public.records (user_id, kind, id, data) values ($1, 'rpg', 'hero', '{\"seed\":2}') on conflict (user_id, kind, id) do update set data = excluded.data", [E]));
  eq((await row(E, "rpg", "hero")).data.seed, 1, "hero kept by its writer");
  eq((await secHead(E))[0].hero_writer, h.hero_writer, "writer unchanged");
});

await check("strict step: refuses to run while two picks exist; afterwards users can't write directly and two picks can't commit", async () => {
  await su("update public.records set data = data || '{\"status\":\"ACTIVE\"}' where user_id=$1 and kind='item' and id='500'", [A]);
  let refused = false;
  try { await su(sql("deploy-later/20261201130000_b04b_strict.sql")); } catch (e) { refused = /two current picks/.test(e.message); }
  ok(refused, "refused with a clear message");
  await su("update public.records set data = data || '{\"status\":\"UP_NEXT\"}' where user_id=$1 and kind='item' and id='500'", [A]);
  await su(sql("deploy-later/20261201130000_b04b_strict.sql"));
  let denied = false;
  try { await as(A, (c) => c.query("update public.records set data='{}' where kind='item' and id='1'")); } catch (e) { denied = /permission denied/.test(e.message); }
  ok(denied, "direct writes closed");
  let blocked = false;
  try { await su("update public.records set data = data || '{\"status\":\"ACTIVE\"}' where user_id=$1 and kind='item' and id='500'", [A]); } catch (e) { blocked = /records_one_pick/.test(e.message); }
  ok(blocked, "two picks can't commit");
  const s = await cur(500);
  eq((await write(A, { p_epoch: "history-2", p_writes: [{ kind: "item", id: "500", mode: "merge", base: s.data, data: { ...s.data, status: "ACTIVE" } }] })).status, "applied", "the functions still work and swap the pick");
});

// ------------------------------------------------------------------ B05a: authorization of every B04b function
// Every hobbies_* function, called by user B with user A's id, is refused before it reads or changes anything;
// "not signed in" (anon) can't run any of them; and each one is SECURITY DEFINER with an empty search_path.
const B05A_CALLS = {
  hobbies_head: { p_user: A },
  hobbies_write: { p_writes: [{ kind: "item", id: "1", mode: "delete" }], p_user: A },
  hobbies_claim_hero: { p_device: "evil", p_expected_gen: 0, p_user: A },
  hobbies_restore_stage: { p_restore_id: "b05a-restore-x", p_rows: [], p_user: A },
  hobbies_restore_commit: { p_restore_id: "b05a-restore-x", p_expected_rev: 0, p_expected_count: 0, p_new_epoch: "evil", p_device: "evil", p_user: A },
  hobbies_undelete: { p_kind: "item", p_id: "1", p_user: A },
};
await check("B05a every function refuses another user's profile (user B naming user A) and changes nothing", async () => {
  const before = (await su("select kind,id,rev,deleted,data::text from public.records where user_id=$1 order by kind,id", [A])).rows;
  const headBefore = (await su("select rev,epoch,hero_writer,hero_gen from public.sync_heads where user_id=$1", [A])).rows;
  for (const [fn, args] of Object.entries(B05A_CALLS)) {
    let refused = false;
    try { await as(B, (c) => rpc(c, fn, args)); } catch (e) { refused = /not your profile/i.test(e.message); }
    ok(refused, `${fn} must refuse B acting on A`);
  }
  eq((await su("select kind,id,rev,deleted,data::text from public.records where user_id=$1 order by kind,id", [A])).rows, before, "A's rows unchanged");
  eq((await su("select rev,epoch,hero_writer,hero_gen from public.sync_heads where user_id=$1", [A])).rows, headBefore, "A's head unchanged");
});
await check("B05a not signed in (anon) can run none of the functions", async () => {
  for (const [fn, args] of Object.entries(B05A_CALLS)) {
    let refused = false;
    try { await as(null, (c) => rpc(c, fn, args), { role: "anon" }); } catch (e) { refused = /permission denied|Not signed in/i.test(e.message); }
    ok(refused, `${fn} must refuse anon`);
  }
  const grants = (await su(`select p.proname, has_function_privilege('anon', p.oid, 'execute') as anon_exec
    from pg_proc p join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public' and (p.proname like 'hobbies\\_%' or p.proname = 'records_rev')`)).rows;
  ok(grants.length >= 7, `found ${grants.length} functions`);
  eq(grants.filter((g) => g.anon_exec).map((g) => g.proname), [], "no function executable by anon");
});
await check("B05a every function is SECURITY DEFINER with an empty search_path; the trigger function can't be called directly", async () => {
  const fns = (await su(`select p.proname, p.prosecdef, p.proconfig from pg_proc p join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public' and (p.proname like 'hobbies\\_%' or p.proname = 'records_rev')`)).rows;
  for (const f of fns) {
    ok(f.prosecdef, `${f.proname} is security definer`);
    ok((f.proconfig ?? []).some((c) => c === 'search_path=""' || c === "search_path=''"), `${f.proname} pins search_path (got ${JSON.stringify(f.proconfig)})`);
  }
  const auth = (await su(`select has_function_privilege('authenticated', 'public.records_rev()', 'execute') as a`)).rows[0].a;
  eq(auth, false, "records_rev() not executable by users");
});
await check("B05a a user sees none of another user's operations, archive or staged rows", async () => {
  for (const t of ["sync_ops", "records_archive"]) {
    const other = await as(B, (c) => c.query(`select count(*)::int n from public.${t} where user_id = $1`, [A]).then((r) => r.rows[0].n));
    eq(other, 0, `B reads none of A's ${t}`);
  }
  let denied = false;
  try { await as(B, (c) => c.query("select count(*) from public.restore_stage")); } catch (e) { denied = /permission denied/.test(e.message); }
  ok(denied, "restore_stage not readable by users at all");
});

// ------------------------------------------------------------------------------------------------ B12/B13 closeout
// Two devices change different look / Home choices from the same starting point (each sends a field merge with the
// base it last saw). Reproduction first: with the look as ONE nested "ui" field (builds 146-152) the second change
// replaces the whole object and the first is lost. Fixed layout: every choice is its own top-level "ui.*" field.
const U = "77777777-7777-4777-8777-777777777777";
await su("insert into auth.users (id) values ($1) on conflict do nothing", [U]);
const prefsNow = async (u) => (await row(u, "prefs", "main"))?.data ?? null;
async function prefsMerge(u, base, data, source) {
  return write(u, { p_writes: [{ kind: "prefs", id: "main", mode: "merge", base, data }], p_source: source });
}
await check("B12 closeout reproduction: a nested ui object loses a concurrent appearance change (why the layout changed)", async () => {
  const start = { ...(await prefsNow(U) ?? {}), dailyGoal: 2, ui: {} };
  await prefsMerge(U, (await prefsNow(U)) ?? {}, start, "phoneA");
  const base = await prefsNow(U);
  await prefsMerge(U, base, { ...base, ui: { density: "COMPACT" } }, "phoneA");
  await prefsMerge(U, base, { ...base, ui: { accent: "ROSE" } }, "web");
  eq((await prefsNow(U)).ui, { accent: "ROSE" }, "old layout: the density change is gone");
});
await check("B12 closeout: appearance + appearance changes from two devices both stay (top-level ui.* fields)", async () => {
  const cur0 = await prefsNow(U);
  const start = { ...cur0, "ui.density": "NORMAL", "ui.accent": "VIOLET", "ui.momentOrder": ["CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN", "BEDTIME"], "ui.hidden.DECK": false, bedtimeHour: 22 };
  await prefsMerge(U, cur0, start, "phoneA");
  const base = await prefsNow(U);
  await prefsMerge(U, base, { ...base, "ui.density": "COMPACT" }, "phoneA");
  await prefsMerge(U, base, { ...base, "ui.accent": "ROSE" }, "phoneB");
  const p = await prefsNow(U);
  eq([p["ui.density"], p["ui.accent"]], ["COMPACT", "ROSE"]);
});
await check("B12/B13 closeout: appearance + Home order + hidden moment from three writers all stay; unrelated settings unchanged", async () => {
  const base = await prefsNow(U);
  await prefsMerge(U, base, { ...base, "ui.textSize": "LARGER" }, "phoneA");
  await prefsMerge(U, base, { ...base, "ui.momentOrder": ["BEDTIME", "CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN"] }, "phoneB");
  await prefsMerge(U, base, { ...base, "ui.hidden.DECK": true }, "web");
  const p = await prefsNow(U);
  eq([p["ui.textSize"], p["ui.momentOrder"][0], p["ui.hidden.DECK"], p["ui.density"], p["ui.accent"], p.bedtimeHour, p.dailyGoal],
     ["LARGER", "BEDTIME", true, "COMPACT", "ROSE", 22, 2]);
});
await check("B12 closeout: a reset to the default value is a change like any other and beats nothing else", async () => {
  const base = await prefsNow(U);
  await prefsMerge(U, base, { ...base, "ui.density": "NORMAL", "ui.hidden.DECK": false }, "phoneA");
  await prefsMerge(U, base, { ...base, "ui.accent": "TEAL" }, "phoneB");
  const p = await prefsNow(U);
  eq([p["ui.density"], p["ui.hidden.DECK"], p["ui.accent"], p["ui.textSize"]], ["NORMAL", false, "TEAL", "LARGER"]);
});
await check("B12 closeout: an older client (no ui.* fields) changing another setting keeps every ui.* field", async () => {
  const before = await prefsNow(U);
  const old = Object.fromEntries(Object.entries(before).filter(([k]) => !k.startsWith("ui")));
  await prefsMerge(U, old, { ...old, dailyGoal: 4 }, "phoneOld");
  const p = await prefsNow(U);
  eq(p.dailyGoal, 4);
  for (const [k, v] of Object.entries(before)) if (k.startsWith("ui.")) eq(p[k], v, k);
});

// B18 closeout F03/F04: the web's place rules (web/places.js, used by app.js).
await check("B18 F03 web: leaving a shelf clears it, plain On hold is Paused, no stale shelf comes back", async () => {
  const some = { status: "ON_HOLD", shelf: "SOMEDAY" };
  const active = withPlace({ ...some }, some, "ACTIVE");
  eq([active.status, active.shelf, placeOf(active)], ["ACTIVE", "", "ACTIVE"]);
  const stale = { status: "FINISHED", shelf: "ABANDONED" };
  eq(placeOf(stale), "FINISHED");
  const paused = withPlace({ ...stale }, stale, "PAUSED");
  eq([paused.status, paused.shelf, placeOf(paused)], ["ON_HOLD", "", "PAUSED"]);
  const fresh = { status: "UP_NEXT" };
  eq("shelf" in withPlace({ ...fresh }, fresh, "PAUSED"), false);
  eq(withPlace({ ...fresh }, fresh, "SOMEDAY").shelf, "SOMEDAY");
});
await check("B18 F04 web: only Someday and Abandoned are set aside", async () => {
  eq([{ status: "ON_HOLD", shelf: "SOMEDAY" }, { status: "ON_HOLD", shelf: "ABANDONED" }, { status: "ON_HOLD", shelf: "" }, { status: "ACTIVE", shelf: "SOMEDAY" }, { status: "UP_NEXT" }].map(setAside), [true, true, false, false, false]);
});
await check("B21 closeout F04 web: Caught up is its own place and is set aside (no +1, timer or app launch)", async () => {
  const cu = { status: "ON_HOLD", shelf: "CAUGHT_UP" };
  eq(placeOf(cu), "CAUGHT_UP");
  eq(setAside(cu), true);
  eq(setAside({ status: "ACTIVE", shelf: "CAUGHT_UP" }), false); // a stale shelf only counts while ON_HOLD
  const resumed = withPlace({ ...cu }, cu, "UP_NEXT");
  eq([resumed.status, resumed.shelf, placeOf(resumed), setAside(resumed)], ["UP_NEXT", "", "UP_NEXT", false]);
  const back = withPlace({ status: "ACTIVE" }, { status: "ACTIVE" }, "CAUGHT_UP");
  eq([back.status, back.shelf], ["ON_HOLD", "CAUGHT_UP"]);
});

console.log(`\n${passed} passed, ${failed} failed`);
await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
process.exit(failed ? 1 : 0);

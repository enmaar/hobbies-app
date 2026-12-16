// P7-05b (Wave B, D465-D468): the web version's REAL new operations (web/opsb.js undoOperation, editOperation, planTop)
// with its REAL profile code (web/profile.js save, createTitle, loadAll, write) and +1 (web/syncwrite.js runOperation,
// web/progress.js plus) on a REAL, ISOLATED PostgreSQL with made-up users (never the live project: it creates and drops
// its own database; supabase/tests/disposable-db.mjs rules). Only the HTTP layer and the browser are imitated. Covers the
// B45-T01 cases the web still missed: undo, correction (SET), concurrent top insert, auth expiry, offline reconnect;
// plus your own length and an undo the phone's reward rounds can see (the session is gone online).
//   PGHOST/PGPORT/PGUSER (default localhost:5432 postgres) - a throwaway server (CI: a postgres:16 service container).
//   node supabase/tests/p705b-db.test.mjs   (CI runs it after p705a3-closeout-db.test.mjs)
import pg from "pg";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { randomUUID } from "node:crypto";
import * as profileModule from "../../web/profile.js";
import { newWebId } from "../../web/ids.js";
import { runOperation, newOpId, withFreshIds } from "../../web/syncwrite.js";
import { plus as planPlus } from "../../web/progress.js";
import { withRowId } from "../../web/rowid.js";
import { undoOperation, editOperation, editSpec, needsOp, planTop, lengthOk, undoOpen, canon } from "../../web/opsb.js";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_p705b_test_${process.pid}`;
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
function webPage(user, { headFails = () => false, writeHook = null, oneFails = () => false, pageFails = () => false } = {}) {
  const hooks = { onHead: null }; // closeout review: runs once, inside the next head question (e.g. a reconnect reload)
  const state = { items: new Map(), logs: new Map(), prefs: null, status: null };
  const toasts = [];
  const counts = { head: 0, write: 0 };
  const rpc = async (name, args) => {
    if (name === "hobbies_head") { counts.head++; if (headFails()) return { data: null, error: { message: "injected: no answer" } }; const h = hooks.onHead; hooks.onHead = null; if (h) await h(); }
    if (name === "hobbies_write") { counts.write++; writeHook?.(args); }
    try { return { data: await as(user, (c) => callFn(c, name, args)), error: null }; } catch (e) { return { data: null, error: { message: e.message } }; }
  };
  const page = (since) => pageFails(since) ? Promise.resolve({ data: null, error: { message: "injected: page not read" } }) : as(user, (c) => c.query(`select ${cols} from public.records where user_id = $1 and rev > $2 order by rev limit 1000`, [user, since]))
    .then((r) => ({ data: r.rows.map(asRow), error: null }), (e) => ({ data: null, error: { message: e.message } }));
  const one = (kind, id) => oneFails(kind, id) ? Promise.resolve({ data: null, error: { message: "injected: row not read" } }) : as(user, (c) => c.query(`select ${cols} from public.records where user_id = $1 and kind = $2 and id = $3`, [user, kind, id]))
    .then((r) => ({ data: r.rows.map(asRow), error: null }), (e) => ({ data: null, error: { message: e.message } }));
  const p = profileModule.makeProfile({ rpc, page, one, state, toast: (t) => toasts.push(t), source: "web" });
  return { p, state, toasts, counts, hooks };
}



const rowOf = async (u, id) => (await su("select data, deleted, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(id)])).rows[0];
const logRow = async (u, id) => (await su("select data, deleted, rev from public.records where user_id = $1 and kind = 'log' and id = $2", [u, String(id)])).rows[0];
const logsOf = async (u, id) => (await su("select data from public.records where user_id = $1 and kind = 'log' and not deleted and data->>'itemId' = $2", [u, String(id)])).rows.map((r) => r.data);
const opsOf = async (u, prefix) => (await su("select op_id from public.sync_ops where user_id = $1 and op_id like $2", [u, `${prefix}%`])).rows.length;
const title = (id, p = {}) => ({ id, title: `Synthetic ${id}`, type: "MANGA", moment: "QUICK", status: "ACTIVE", queueOrder: 0, chapter: 10, totalChapters: 200,
  hoursPlayed: 0, percent: 0, season: 1, episode: 0, addedAt: 1, startedAt: 2, lastActivityAt: 3, ...p });
async function setup(rows, opts) {
  const u = await newUser();
  if (rows.length) await writeAs(u, { p_writes: rows.map((d) => ({ kind: "item", id: String(d.id), mode: "create", data: d })) });
  const w = webPage(u, opts); await w.p.loadAll();
  return { u, w };
}
/** app.js opCall: one atomic write in the profile the change was planned on, rows read back by their number. */
const opCallOf = (w, epoch = w.p.epoch) => async (args) => {
  const res = await w.p.write(args.p_writes, { atomic: true, opId: args.p_op_id, opHash: args.p_op_hash, epoch }).catch((e) => ({ status: "failed", message: e.message }));
  if (!Array.isArray(res?.results)) return res;
  return { ...res, results: res.results.map((r) => (r && r.data && (r.kind === "item" || r.kind === "log") ? { ...r, data: withRowId(r.kind, String(r.id), r.data, r.deleted) } : r)) };
};
/** app.js plusOne(): the +1 operation and the Undo note it leaves (null when there is nothing to undo). */
async function webPlus(w, id, now = Date.now()) {
  const key = String(id);
  const i = w.state.items.get(key);
  const epoch = w.p.epoch;
  const res = await withFreshIds(() => {
    const logId = newWebId();
    const opId = newOpId("web:plus");
    return runOperation({
      call: opCallOf(w, epoch), opId, intent: { kind: "PLUS", itemId: i.id, logId }, current: w.p.seen.get(`item:${key}`),
      plan: (cur) => { const p = planPlus(cur, null, now); return p.refused ? { refused: p.refused } : { writes: [{ kind: "item", id: key, data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }], after: p.after, before: cur, logId }; },
      source: "web",
    });
  });
  const wrote = res.status === "applied" ? (res.results ?? []).find((r) => r.kind === "item" && String(r.id) === key && r.status === "applied") : null;
  return { res, note: wrote ? { key, id: i.id, title: i.title, logId: res.plan.logId, before: res.plan.before, after: wrote.data, at: now, epoch } : null };
}
/** Another device (the phone or Claude) writing a title: a compare-and-set on the row as it is now. */
async function otherWrite(u, id, patch, { source = "phone", extra = [] } = {}) {
  const row = await rowOf(u, id);
  const head = (await su("select epoch from public.sync_heads where user_id = $1", [u])).rows[0];
  const r = await writeAs(u, { p_writes: [{ kind: "item", id: String(id), mode: "replace", base_rev: +row.rev, data: { ...row.data, ...patch } }, ...extra], p_atomic: true, p_epoch: head?.epoch ?? null, p_device: source, p_source: source });
  ok(r.status === "applied", `other write applied: ${JSON.stringify(r)}`);
  return r;
}
/** app.js undoPlus(): the session is read again first, then the Undo operation. */
const undo = async (w, note, opId = newOpId("web:undo"), call = opCallOf(w, note.epoch)) => {
  // ChatGPT closeout F03: as app.js, a session that couldn't be read again is never undone (nothing is sent).
  if ((await w.p.reread("log", String(note.logId))) === false) return { status: "unread" };
  return undoOperation({ call, note, seen: w.p.seen, opId });
};
const undoRaw = (w, note, opId = newOpId("web:undo")) => undoOperation({ call: opCallOf(w, note.epoch), note, seen: w.p.seen, opId });
const edit = (w, base, edited, length, opId = newOpId("web:set"), clock = Date.now, others = []) => editOperation({ call: opCallOf(w), id: edited.id, spec: editSpec(base, edited, length), others, seen: w.p.seen, opId, clock });

// ------------------------------------------------------------------ T10 undo
await check("undo: the +1 goes back and its session is deleted online in one request; a retried Undo counts once", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  ok(note && (await rowOf(u, X)).data.chapter === 11 && (await logsOf(u, X)).length === 1, "the +1 landed");
  const opId = newOpId("web:undo");
  // The first Undo lands online but its answer is lost (connection dropped): the page still thinks nothing happened.
  const lost = await undoOperation({ call: async (args) => { await writeAs(u, args); return { status: "failed", message: "answer lost" }; }, note, seen: w.p.seen, opId });
  eq(lost.status, "failed");
  const d = (await rowOf(u, X)).data;
  eq([d.chapter, d.lastActivityAt, (await logsOf(u, X)).length, (await logRow(u, note.logId)).deleted], [10, 3, 0, true]);
  // Tried again with the same id (a retry inside the operation, without reading again): the server answers "already
  // done"; nothing is applied twice.
  const again = await undoRaw(w, note, opId);
  eq(again.status, "duplicate", JSON.stringify(again));
  eq([(await rowOf(u, X)).data.chapter, await opsOf(u, "web:undo")], [10, 1], "applied once");
  // A second Undo tap (app.js reads the session again first): refused before anything is sent (the session is gone).
  const writes = w.counts.write;
  eq([(await undo(w, note)).reason, w.counts.write], ["NOTHING_TO_UNDO", writes]);
});
await check("undo: a +1 made elsewhere since then wins; nothing is undone and both sessions stay", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  await otherWrite(u, X, { chapter: 12, lastActivityAt: 99 });
  const r = await undo(w, note);
  eq([r.status, r.reason], ["refused", "STALE"], JSON.stringify(r));
  eq([(await rowOf(u, X)).data.chapter, (await logsOf(u, X)).length], [12, 1]);
});
await check("undo: an unrelated change meanwhile (a note) is kept and the +1 still goes back (planned again on the newer title)", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  await otherWrite(u, X, { note: "from the phone" });
  const r = await undo(w, note);
  eq(r.status, "applied", JSON.stringify(r));
  const d = (await rowOf(u, X)).data;
  eq([d.chapter, d.note, (await logsOf(u, X)).length], [10, "from the phone", 0]);
});
await check("undo: a session already deleted elsewhere (Claude) is not undone again; the title stays as it is", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  await writeAs(u, { p_writes: [{ kind: "log", id: String(note.logId), mode: "delete" }], p_atomic: true, p_device: "claude", p_source: "claude" });
  // Review L1/L3: no reload here; the Undo itself reads the session again before sending.
  const writes = w.counts.write;
  const r = await undo(w, note);
  eq(w.counts.write, writes, "nothing sent");
  eq([r.status, r.reason, (await rowOf(u, X)).data.chapter], ["refused", "NOTHING_TO_UNDO", 11]);
});
await check("undo: finished elsewhere meanwhile: nothing is undone (the FINISH and the +1 stay)", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  await otherWrite(u, X, { status: "FINISHED", finishedAt: 500 });
  const r = await undo(w, note);
  eq([r.status, r.reason, (await rowOf(u, X)).data.status, (await logsOf(u, X)).length], ["refused", "STALE", "FINISHED", 1]);
});
await check("undo: only within 5 minutes, and only a +1 this page saw applied", async () => {
  eq([undoOpen(1000, 1000 + 5 * 60_000), undoOpen(1000, 1000 + 5 * 60_000 + 1), undoOpen(2000, 1000)], [true, false, false]);
  const X = newWebId();
  const { w } = await setup([title(X)]);
  const opId = newOpId("web:plus");
  // A lost answer retried: the repeat says "duplicate" and leaves no Undo note (app.js keeps one only for "applied").
  const call = opCallOf(w);
  const L = newWebId();
  const plan = (cur) => { const p = planPlus(cur, null, 7); return { writes: [{ kind: "item", id: String(X), data: p.after }, { kind: "log", id: String(L), mode: "create", data: { id: L, ...p.log, opId } }] }; };
  const first = await runOperation({ call, opId, intent: { kind: "PLUS", itemId: X }, current: w.p.seen.get(`item:${X}`), plan, source: "web" });
  const repeat = await runOperation({ call, opId, intent: { kind: "PLUS", itemId: X }, current: w.p.seen.get(`item:${X}`), plan, source: "web" });
  eq([first.status, repeat.status], ["applied", "duplicate"]);
});
await check("undo: the phone's reward round can see it: the session row is deleted online (a tombstone), never just changed", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  const before = await logRow(u, note.logId);
  await undo(w, note);
  const after = await logRow(u, note.logId);
  ok(!before.deleted && after.deleted && +after.rev > +before.rev, JSON.stringify([before, after]));
});

// ------------------------------------------------------------------ T11 correction (SET)
await check("correction: typed progress is set on the online title (the latest correction wins), other fields merge; retried once", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const base = w.p.seen.get(`item:${X}`).data;
  await otherWrite(u, X, { chapter: 15, lastActivityAt: 50, rating: 4 }); // a +1 elsewhere and a rating, not seen yet
  const edited = { ...base, chapter: 40, note: "typed" };
  ok(needsOp(editSpec(base, edited, null)), "a correction is an operation");
  const opId = newOpId("web:set");
  const r = await edit(w, base, edited, null, opId);
  eq(r.status, "applied", JSON.stringify(r));
  const d = (await rowOf(u, X)).data;
  eq([d.chapter, d.lastActivityAt, d.rating, d.note], [40, 3, 4, "typed"], "SET wins for progress (as the phone's replay), the rating stays");
  const rev1 = (await rowOf(u, X)).rev;
  const again = await edit(w, base, edited, null, opId);
  eq([again.status, (await rowOf(u, X)).rev], ["duplicate", rev1], "nothing written the second time");
});
await check("correction: a plain edit without progress stays a merge (no operation)", async () => {
  const base = title(1); eq(needsOp(editSpec(base, { ...base, title: "New" }, null)), false);
});
await check("correction: a title deleted elsewhere is not brought back", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const base = w.p.seen.get(`item:${X}`).data;
  await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "delete" }], p_atomic: true, p_device: "phone", p_source: "phone" });
  const r = await edit(w, base, { ...base, chapter: 30 }, null);
  eq([r.status, (await rowOf(u, X)).deleted], ["deleted", true]);
});

// ------------------------------------------------------------------ T6 your own length
await check("length: your own length over a look-up that arrived meanwhile keeps THAT look-up for Clear mine; the phone can read it", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X, { type: "GAME", moment: "DECK", chapter: 0, hoursPlayed: 2 })]);
  const base = w.p.seen.get(`item:${X}`).data;
  const lookUp = { minutes: 1800, low: 1500, high: 2400, source: "igdb", confidence: "MEDIUM", at: 77, ongoing: null, note: "main story" };
  await otherWrite(u, X, { length: lookUp });
  const r = await edit(w, base, base, { minutes: 900 }, newOpId("web:length"), () => 4242);
  eq(r.status, "applied", JSON.stringify(r));
  const len = (await rowOf(u, X)).data.length;
  eq(canon(len), canon({ minutes: 900, source: "manual", confidence: "HIGH", at: 4242, found: lookUp }));
  ok(lengthOk(len), "readable by the phone");
  const r2 = await edit(w, w.p.seen.get(`item:${X}`).data, w.p.seen.get(`item:${X}`).data, { clear: true }, newOpId("web:length"));
  eq([r2.status, canon((await rowOf(u, X)).data.length)], ["applied", canon(lookUp)], "Clear mine brings the look-up back");
});
await check("length: a length the phone can't read is never edited from the web; nothing is written", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X, { length: { minutes: "lots" } })]);
  const rev0 = (await rowOf(u, X)).rev;
  const base = w.p.seen.get(`item:${X}`).data;
  const r = await edit(w, base, base, { minutes: 60 });
  eq([r.status, (await rowOf(u, X)).rev], ["refused", rev0]);
});

// ------------------------------------------------------------------ T12 concurrent top insert
/** app.js addTitle(where = "top") through profile.js createTitle, with planTop and the witness. */
function addTop(w, moment, name, { still = () => true } = {}) {
  const inMoment = (status) => [...w.state.items.values()].filter((x) => x.moment === moment && x.status === status);
  const confirmed = (x) => w.p.seen.get(`item:${x.id}`)?.data ?? x;
  // ChatGPT closeout F02: as app.js addTitle: the profile (epoch) and account at the ask; pick, status and place are
  // worked out inside make(), on the titles as last confirmed online (each try).
  return w.p.createTitle(() => {
    const status = inMoment("ACTIVE").length === 0 ? "ACTIVE" : "UP_NEXT";
    const q = inMoment("UP_NEXT").map(confirmed);
    const top = status === "UP_NEXT" ? planTop(q, inMoment("ACTIVE").map(confirmed)[0] ?? null) : null;
    const n = { id: newWebId(), title: name, type: "MANGA", moment, status, queueOrder: top ? top.queueOrder : Math.max(0, ...q.map((x) => x.queueOrder)) + 1, chapter: 0, hoursPlayed: 0, percent: 0, season: 1, episode: 0, addedAt: Date.now() };
    return [n, ...(top?.witness ? [{ id: top.witness, witness: true }] : [])];
  }, { epoch: w.p.epoch, still });
}
await check("top insert: two pages putting a title at the top in the same seconds never share a place; the later one is planned again", async () => {
  const P = newWebId(), F = newWebId();
  const { u, w } = await setup([title(P), title(F, { status: "UP_NEXT", queueOrder: 0 })]);
  const w2 = webPage(u); await w2.p.loadAll(); // a second page (or Claude), read at the same moment
  const a = await addTop(w, "QUICK", "From page A");
  const b = await addTop(w2, "QUICK", "From page B");
  ok(a && b, "both saved");
  const q = (await su("select data from public.records where user_id = $1 and kind = 'item' and not deleted and data->>'status' = 'UP_NEXT' order by (data->>'queueOrder')::int", [u])).rows.map((r) => r.data);
  eq(q.map((x) => x.title), ["From page B", "From page A", `Synthetic ${F}`], "B (added last) is first, A second, the old front third");
  eq(new Set(q.map((x) => x.queueOrder)).size, 3, "no two titles share a place");
  ok(w2.counts.write >= 2, "page B's first try wrote nothing and was planned again");
  ok(q.every((x) => !("witness" in x)), "a witness is never written as a field");
  const f = (await rowOf(u, F)).data; eq([f.title, f.queueOrder, f.status], [`Synthetic ${F}`, 0, "UP_NEXT"], "the witness title is unchanged");
});
await check("top insert: an empty Up next uses the current pick as the witness", async () => {
  const P = newWebId();
  const { u, w } = await setup([title(P)]);
  const w2 = webPage(u); await w2.p.loadAll();
  ok(await addTop(w, "QUICK", "A") && await addTop(w2, "QUICK", "B"), "both saved");
  const q = (await su("select data from public.records where user_id = $1 and kind = 'item' and not deleted and data->>'status' = 'UP_NEXT'", [u])).rows.map((r) => r.data.queueOrder);
  eq(new Set(q).size, 2, JSON.stringify(q));
});

await check("correction + new pick: a retry after a conflict never sends the old pick's older values over a newer change (review A M1)", async () => {
  const A = newWebId(), B = newWebId();
  const { u, w } = await setup([title(A), title(B, { status: "UP_NEXT", queueOrder: 1 })]);
  const baseB = w.p.seen.get(`item:${B}`).data;
  const demoted = { ...w.p.seen.get(`item:${A}`).data, status: "UP_NEXT", queueOrder: -1 }; // app.js demoteOthers
  // Meanwhile the phone: a +1 on A (the old pick) and on B (so the save conflicts and is planned again).
  await otherWrite(u, A, { chapter: 11, lastActivityAt: 77 });
  await otherWrite(u, B, { chapter: 11, lastActivityAt: 78 });
  const r = await edit(w, baseB, { ...baseB, status: "ACTIVE", chapter: 30 }, null, newOpId("web:set"), Date.now, [demoted]);
  eq(r.status, "applied", JSON.stringify(r));
  const a = (await rowOf(u, A)).data, b = (await rowOf(u, B)).data;
  eq([a.chapter, a.lastActivityAt, a.status, b.chapter, b.status], [11, 77, "UP_NEXT", 30, "ACTIVE"], "A keeps the phone's +1");
});
await check("top insert: an old front title without its own id field is never rewritten as a witness (review L1/L2)", async () => {
  const P = newWebId(), F = newWebId();
  const { u } = await setup([title(P)]);
  await oldRow(u, "item", String(F), JSON.stringify({ title: "Old row", type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 0, chapter: 1, addedAt: 1 }));
  const before = (await su("select data::text t, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(F)])).rows[0];
  const w = webPage(u); await w.p.loadAll();
  ok(await addTop(w, "QUICK", "New"), "saved");
  const after = (await su("select data::text t, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(F)])).rows[0];
  eq([after.t, after.rev], [before.t, before.rev], "the old row is byte-identical, same change number");
});
await check("top insert: a front title deleted meanwhile makes the add plan again (not a misleading 'deleted')", async () => {
  const P = newWebId(), F = newWebId();
  const { u, w } = await setup([title(P), title(F, { status: "UP_NEXT", queueOrder: 0 })]);
  await writeAs(u, { p_writes: [{ kind: "item", id: String(F), mode: "delete" }], p_atomic: true, p_device: "phone", p_source: "phone" });
  const n = await addTop(w, "QUICK", "After delete");
  ok(n, "saved after planning again");
  eq((await rowOf(u, n.id)).data.queueOrder, -1);
});
await check("witness: written back exactly as stored (byte-identical text) when the row needs no fix-up", async () => {
  const P = newWebId(), F = newWebId();
  const { u, w } = await setup([title(P), title(F, { status: "UP_NEXT", queueOrder: 0 })]);
  const before = (await su("select data::text t from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(F)])).rows[0].t;
  ok(await addTop(w, "QUICK", "X"), "saved");
  eq((await su("select data::text t from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(F)])).rows[0].t, before);
});

// ------------------------------------------------------------------ auth expiry, offline reconnect
await check("auth expiry: a write refused by the server (expired sign-in) changes nothing; the next try with a fresh sign-in lands once", async () => {
  const X = newWebId();
  let expired = true;
  const { u, w } = await setup([title(X)], { writeHook: () => { if (expired) { expired = false; throw new Error("JWT expired"); } } });
  const first = await webPlus(w, X);
  ok(first.res.status !== "applied" && !first.note, JSON.stringify(first.res));
  eq([(await rowOf(u, X)).data.chapter, (await logsOf(u, X)).length], [10, 0], "nothing landed");
  const second = await webPlus(w, X);
  eq([second.res.status, (await rowOf(u, X)).data.chapter, (await logsOf(u, X)).length], ["applied", 11, 1]);
});
await check("offline reconnect: changes made elsewhere while the page was offline are read on reconnect; a stale Undo is refused", async () => {
  const X = newWebId();
  let offline = false;
  const { u, w } = await setup([title(X)], { headFails: () => offline });
  const { note } = await webPlus(w, X);
  offline = true;
  const r0 = await undo(w, note);
  ok(r0.status !== "applied", "no write while offline: " + JSON.stringify(r0));
  await otherWrite(u, X, { chapter: 20, lastActivityAt: 600 }); // the phone, meanwhile
  offline = false;
  await w.p.loadAll(); // app.js goLive: SUBSCRIBED again -> loadAll
  eq(w.state.items.get(String(X)).chapter, 20, "the page shows the phone's change");
  const r = await undo(w, note);
  eq([r.status, r.reason, (await rowOf(u, X)).data.chapter, (await logsOf(u, X)).length], ["refused", "STALE", 20, 1]);
});
await check("offline reconnect: an Undo planned before the profile was replaced from the phone writes nothing", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  await su("update public.sync_heads set epoch = $2 where user_id = $1", [u, `epoch-${randomUUID()}`]);
  await w.p.loadAll();
  const r = await undo(w, note);
  ok(r.status !== "applied" && r.status !== "duplicate", JSON.stringify(r));
  eq([(await rowOf(u, X)).data.chapter, (await logsOf(u, X)).length], [11, 1]);
});

// ================================================================== ChatGPT closeout (7.8): F01-F05 regressions
const headEpoch = async (u) => (await su("select epoch from public.sync_heads where user_id = $1", [u])).rows[0]?.epoch ?? null;
const replaceProfile = (u) => su("update public.sync_heads set epoch = $2 where user_id = $1", [u, `epoch-${randomUUID()}`]);
const upNext = async (u, moment = "QUICK") => (await su("select id, data from public.records where user_id = $1 and kind = 'item' and not deleted and data->>'moment' = $2 and data->>'status' = 'UP_NEXT' order by (data->>'queueOrder')::int, (data->>'addedAt')::bigint", [u, moment])).rows;

// ---- F03: Undo and its session
await check("F03: a session that can't be read again is never undone (fail closed, nothing sent)", async () => {
  const X = newWebId();
  let unread = false;
  const { u, w } = await setup([title(X)], { oneFails: (kind) => unread && kind === "log" });
  const { note } = await webPlus(w, X);
  unread = true;
  const writes = w.counts.write;
  const r = await undo(w, note);
  eq([r.status, w.counts.write, (await rowOf(u, X)).data.chapter, (await logsOf(u, X)).length], ["unread", writes, 11, 1]);
  unread = false;
  eq((await undo(w, note)).status, "applied", "the next try (read works again) undoes it");
});
await check("F03: a session deleted elsewhere AFTER the page read it (just before the Undo request) makes the whole Undo write nothing", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  // The race: the page has read the session (alive); Claude deletes it before the Undo request reaches the database.
  const race = async (args) => { await writeAs(u, { p_writes: [{ kind: "log", id: String(note.logId), mode: "delete" }], p_atomic: true, p_device: "claude", p_source: "claude" }); return opCallOf(w, note.epoch)(args); };
  const revX = (await rowOf(u, X)).rev;
  const r = await undo(w, note, newOpId("web:undo"), race);
  eq(r.status, "logchanged", JSON.stringify(r));
  const d = await rowOf(u, X);
  eq([d.data.chapter, d.rev, (await logRow(u, note.logId)).deleted, await opsOf(u, "web:undo")], [11, revX, true, 0], "title untouched, no operation stored");
});
await check("F03: a session changed elsewhere after the page read it (newer change number) is not undone either", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  const L = await logRow(u, note.logId);
  const race = async (args) => { await writeAs(u, { p_writes: [{ kind: "log", id: String(note.logId), mode: "replace", base_rev: +L.rev, data: { ...L.data, note: "edited on the phone" } }], p_atomic: true, p_device: "phone", p_source: "phone" }); return opCallOf(w, note.epoch)(args); };
  const r = await undo(w, note, newOpId("web:undo"), race);
  eq([r.status, (await rowOf(u, X)).data.chapter, (await logRow(u, note.logId)).deleted], ["logchanged", 11, false], JSON.stringify(r));
});
await check("F03: the session is deleted in the same request as the title goes back (one tombstone, the right change numbers)", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  const r = await undo(w, note);
  eq(r.status, "applied", JSON.stringify(r));
  const L = await logRow(u, note.logId);
  eq([L.deleted, (await rowOf(u, X)).data.chapter, w.p.seen.get(`log:${note.logId}`)?.deleted], [true, 10, true]);
});
await check("F03: a session the page can't hold exactly (a number too big for JavaScript) is not undone from the web", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const { note } = await webPlus(w, X);
  await su(`update public.records set data = data || '{"big": 9007199254740993}'::jsonb where user_id = $1 and kind = 'log' and id = $2`, [u, String(note.logId)]);
  const writes = w.counts.write;
  const r = await undo(w, note);
  eq([r.status, r.reason, w.counts.write, (await rowOf(u, X)).data.chapter, (await logRow(u, note.logId)).deleted], ["refused", "UNSURE", writes, 11, false]);
});

// ---- F01: Clear mine on the length as it is online now
const igdbLen = { minutes: 1800, low: 1500, high: 2400, source: "igdb", confidence: "MEDIUM", at: 77, note: "main story" };
await check("F01: two pages clearing the same own length: the second (stale) clear keeps the look-up, writes nothing", async () => {
  const X = newWebId();
  const own = { minutes: 900, source: "manual", confidence: "HIGH", at: 99, found: igdbLen };
  const { u, w } = await setup([title(X, { type: "GAME", moment: "DECK", chapter: 0, length: own })]);
  const w2 = webPage(u); await w2.p.loadAll();
  const base1 = w.p.seen.get(`item:${X}`).data, base2 = w2.p.seen.get(`item:${X}`).data;
  eq((await edit(w, base1, base1, { clear: true }, newOpId("web:length"))).status, "applied");
  const rev1 = (await rowOf(u, X)).rev;
  const r = await edit(w2, base2, base2, { clear: true }, newOpId("web:length"));
  eq([r.status, canon((await rowOf(u, X)).data.length), (await rowOf(u, X)).rev], ["refused", canon(igdbLen), rev1], JSON.stringify(r));
});
await check("F01: a look-up that arrives between two clears is kept (never turned into 'unknown')", async () => {
  const X = newWebId();
  const own = { minutes: 900, source: "manual", confidence: "HIGH", at: 99 };
  const { u, w } = await setup([title(X, { type: "GAME", moment: "DECK", chapter: 0, length: own })]);
  const w2 = webPage(u); await w2.p.loadAll();
  const base1 = w.p.seen.get(`item:${X}`).data, base2 = w2.p.seen.get(`item:${X}`).data;
  eq((await edit(w, base1, base1, { clear: true }, newOpId("web:length"))).status, "applied");
  eq(canon((await rowOf(u, X)).data.length), canon({}), "first clear: unknown");
  await otherWrite(u, X, { length: igdbLen }); // the phone's look-up arrives
  const r = await edit(w2, base2, base2, { clear: true }, newOpId("web:length"));
  eq([r.status, canon((await rowOf(u, X)).data.length)], ["refused", canon(igdbLen)]);
});
await check("F01: a stale clear together with another edit saves that edit and leaves the online length alone", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X, { type: "GAME", moment: "DECK", chapter: 0, length: { minutes: 900, source: "manual", confidence: "HIGH", at: 99 } })]);
  const base = w.p.seen.get(`item:${X}`).data;
  await otherWrite(u, X, { length: igdbLen });
  const r = await edit(w, base, { ...base, hoursPlayed: 5 }, { clear: true }, newOpId("web:set"));
  const d = (await rowOf(u, X)).data;
  eq([r.status, d.hoursPlayed, canon(d.length)], ["applied", 5, canon(igdbLen)], JSON.stringify(r));
});

// ---- F02: a new title stays in the profile and account it was asked in
await check("F02: the profile replaced between a witness clash and the retry: the retry refuses, nothing lands in the new profile", async () => {
  const P = newWebId(), F = newWebId();
  let armed = true;
  const holder = {};
  const { u, w } = await setup([title(P), title(F, { status: "UP_NEXT", queueOrder: 0 })], { writeHook: () => { if (armed) { armed = false; holder.w.hooks.onHead = () => replaceProfile(u); } } });
  holder.w = w;
  const w2 = webPage(u); await w2.p.loadAll();
  ok(await addTop(w2, "QUICK", "Other page first"), "the other page's title");
  const e0 = w.p.epoch;
  const n = await addTop(w, "QUICK", "Must not land");
  const titles = (await live(u)).map((r) => r.data.title);
  eq([n, titles.includes("Must not land"), (await headEpoch(u)) !== e0, w.toasts.some((t) => /changed meanwhile|replaced/.test(t))], [null, false, true, true], JSON.stringify(w.toasts));
});
await check("F02: the account changed before a retry: nothing is saved", async () => {
  const P = newWebId(), F = newWebId();
  const { u, w } = await setup([title(P), title(F, { status: "UP_NEXT", queueOrder: 0 })]);
  const w2 = webPage(u); await w2.p.loadAll();
  ok(await addTop(w2, "QUICK", "Other page first"), "the other page's title");
  let tries = 0;
  const n = await addTop(w, "QUICK", "Must not land", { still: () => ++tries === 1 });
  eq([n, (await live(u)).some((r) => r.data.title === "Must not land")], [null, false]);
});

// ---- F05: incomplete reloads, live order, the pick changing during a retry
await check("F05: a retry after an incomplete read of the profile is refused (nothing planned on half a queue)", async () => {
  const P = newWebId(), F = newWebId();
  let broken = false;
  const { u, w } = await setup([title(P), title(F, { status: "UP_NEXT", queueOrder: 0 })], { pageFails: () => broken });
  const w2 = webPage(u); await w2.p.loadAll();
  ok(await addTop(w2, "QUICK", "Other page first"), "the other page's title");
  broken = true;
  const n = await addTop(w, "QUICK", "Must not land");
  broken = false;
  eq([n, (await live(u)).some((r) => r.data.title === "Must not land"), w.p.complete], [null, false, false]);
});
await check("F05 (verification A L1): a first add right after an incomplete earlier read reads everything first", async () => {
  const P = newWebId(), F = newWebId();
  let broken = false;
  const { u, w } = await setup([title(P), title(F, { status: "UP_NEXT", queueOrder: 0 })], { pageFails: () => broken });
  const w2 = webPage(u); await w2.p.loadAll();
  ok(await addTop(w2, "QUICK", "Other page first"), "the other page's title");
  broken = true; eq(await w.p.loadAll(), false, "the reconnect read was incomplete"); broken = false;
  const heads = w.counts.head;
  const n = await addTop(w, "QUICK", "Mine after a full read");
  ok(n && w.counts.head > heads && w.p.complete, "read again in full before planning");
  const q = await upNext(u);
  eq(q.map((r) => r.data.title), ["Mine after a full read", "Other page first", `Synthetic ${F}`]);
});
await check("F05: the witness arriving live BEFORE the new title it guards: the next top insert reads everything first, no shared place", async () => {
  const P = newWebId(), F = newWebId();
  const { u, w } = await setup([title(P), title(F, { status: "UP_NEXT", queueOrder: 0 })]);
  const w2 = webPage(u); await w2.p.loadAll();
  const a = await addTop(w2, "QUICK", "From page B");
  ok(a, "B saved");
  // Page A's live channel delivers the witness row (F, same data, newer number) first; the new title's event is late.
  const fRow = (await su("select kind, id, data, deleted, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(F)])).rows[0];
  await w.p.live({ ...fRow, rev: +fRow.rev });
  eq([w.p.queueStale, w.state.items.has(String(a.id))], [true, false], "A knows the witness moved but not yet the new title");
  const b = await addTop(w, "QUICK", "From page A");
  ok(b, "A saved");
  const q = await upNext(u);
  eq(q.map((r) => r.data.title), ["From page A", "From page B", `Synthetic ${F}`]);
  eq(new Set(q.map((r) => r.data.queueOrder)).size, 3, "no two titles share a place");
});
await check("F05: live rows are handled one at a time, in the order they came", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  await otherWrite(u, X, { chapter: 20 });
  const r1 = (await su("select kind, id, data, deleted, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(X)])).rows[0];
  await otherWrite(u, X, { chapter: 30 });
  const r2 = (await su("select kind, id, data, deleted, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(X)])).rows[0];
  await Promise.all([w.p.live({ ...r1, rev: +r1.rev }), w.p.live({ ...r2, rev: +r2.rev })]);
  eq([w.state.items.get(String(X)).chapter, w.p.seen.get(`item:${X}`).rev], [30, +r2.rev]);
});
await check("F05: the current pick changing during a retry: the add is planned again on the new pick and queue", async () => {
  const P = newWebId(), Q = newWebId();
  const { u, w } = await setup([title(P), title(Q, { status: "ON_HOLD", queueOrder: 0 })]);
  // Up next is empty: the pick P is the witness. Meanwhile the phone makes Q the pick (P goes to the front of Up next).
  const q0 = (await rowOf(u, Q));
  await writeAs(u, { p_writes: [{ kind: "item", id: String(Q), mode: "replace", base_rev: +q0.rev, data: { ...q0.data, status: "ACTIVE" } }], p_atomic: true, p_epoch: await headEpoch(u), p_device: "phone", p_source: "phone" });
  const n = await addTop(w, "QUICK", "New on top");
  ok(n, "saved after planning again");
  const q = await upNext(u);
  eq(q.map((r) => r.data.title), ["New on top", `Synthetic ${P}`]);
  const picks = (await live(u)).filter((r) => r.data.moment === "QUICK" && r.data.status === "ACTIVE").map((r) => r.id);
  eq(picks, [String(Q)], "one pick: the phone's");
});
await check("F05: the pick removed during a retry: the new title becomes the pick (eligibility worked out on the new read)", async () => {
  const P = newWebId();
  const { u, w } = await setup([title(P)]);
  await writeAs(u, { p_writes: [{ kind: "item", id: String(P), mode: "delete" }], p_atomic: true, p_epoch: await headEpoch(u), p_device: "phone", p_source: "phone" });
  const n = await addTop(w, "QUICK", "Becomes the pick");
  ok(n, "saved");
  eq((await rowOf(u, n.id)).data.status, "ACTIVE");
});
await check("F05: a correction the phone couldn't read (too big, not whole, not a number) is refused; nothing is written", async () => {
  const X = newWebId();
  const { u, w } = await setup([title(X)]);
  const rev0 = (await rowOf(u, X)).rev;
  const base = w.p.seen.get(`item:${X}`).data;
  for (const bad of [{ chapter: 2147483648 }, { chapter: NaN }, { percent: 1.5 }, { hoursPlayed: Infinity }, { lastActivityAt: 2 ** 63 }, { minutesLeft: -2147483649 }]) {
    const r = await edit(w, base, { ...base, ...bad }, null);
    eq([r.status, (await rowOf(u, X)).rev], ["refused", rev0], JSON.stringify(bad));
  }
  const okR = await edit(w, base, { ...base, chapter: 2147483647, hoursPlayed: 12.25 }, null);
  eq([okR.status, (await rowOf(u, X)).data.chapter], ["applied", 2147483647]);
});

await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
console.log(failed === 0 ? `PASS: ${passed} Wave B checks on the isolated database` : `${failed} FAILURES (${passed} passed)`);
process.exit(failed ? 1 : 0);

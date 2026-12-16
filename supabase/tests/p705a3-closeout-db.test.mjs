// P7-05a3/c ChatGPT closeout (F02, F03, F04, F05): the web title editor's REAL code (web/edit.js planEdit, editBase,
// formOf) and the web version's REAL profile code (web/profile.js save, loadAll, live, write) with the REAL progress
// operation (web/syncwrite.js runOperation, web/progress.js plus), on a REAL, ISOLATED PostgreSQL with made-up users
// (never the live project: it creates and drops its own database). Only the HTTP layer and the browser are imitated:
// the dialog's controls are formOf() (what they hold at open) with your changes typed over them, and webPlus() below is
// app.js plusOne()'s operation call line for line. Every persisted result is read back from the database.
// "failing-first" checks run the SAME scenario through the editor code from before this closeout (oldSave, copied from
// app.js at 305453d) and show the bug it had; they pass when the bug shows.
//   PGHOST/PGPORT/PGUSER (default localhost:5432 postgres) - a throwaway server (CI: a postgres:16 service container).
//   node supabase/tests/p705a3-closeout-db.test.mjs
import pg from "pg";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { randomUUID } from "node:crypto";
import * as profileModule from "../../web/profile.js";
import { newWebId } from "../../web/ids.js";
import { planEdit, editBase, formOf, memQuote } from "../../web/edit.js";
import { runOperation, newOpId, withFreshIds, mergeWrite } from "../../web/syncwrite.js";
import { plus as planPlus } from "../../web/progress.js";
import { withRowId } from "../../web/rowid.js";
import { placeOf, withPlace, refusesPlace, offText } from "../../web/places.js";
import { parse as parseTags, withTags } from "../../web/tags.js";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_p705c_test_${process.pid}`;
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
function webPage(user, { headFails = () => false, writeHook = null } = {}) {
  const hooks = { onHead: null }; // closeout review: runs once, inside the next head question (e.g. a reconnect reload)
  const state = { items: new Map(), logs: new Map(), prefs: null, status: null };
  const toasts = [];
  const counts = { head: 0, write: 0 };
  const rpc = async (name, args) => {
    if (name === "hobbies_head") { counts.head++; if (headFails()) return { data: null, error: { message: "injected: no answer" } }; const h = hooks.onHead; hooks.onHead = null; if (h) await h(); }
    if (name === "hobbies_write") { counts.write++; writeHook?.(args); }
    try { return { data: await as(user, (c) => callFn(c, name, args)), error: null }; } catch (e) { return { data: null, error: { message: e.message } }; }
  };
  const page = (since) => as(user, (c) => c.query(`select ${cols} from public.records where user_id = $1 and rev > $2 order by rev limit 1000`, [user, since]))
    .then((r) => ({ data: r.rows.map(asRow), error: null }), (e) => ({ data: null, error: { message: e.message } }));
  const one = (kind, id) => as(user, (c) => c.query(`select ${cols} from public.records where user_id = $1 and kind = $2 and id = $3`, [user, kind, id]))
    .then((r) => ({ data: r.rows.map(asRow), error: null }), (e) => ({ data: null, error: { message: e.message } }));
  const p = profileModule.makeProfile({ rpc, page, one, state, toast: (t) => toasts.push(t), source: "web" });
  return { p, state, toasts, counts, hooks };
}


// ------------------------------------------------------------------ the web page's pieces (app.js), in plain code
const MOMENTS = {
  CAR: { label: "In the car", types: ["AUDIOBOOK"] }, QUICK: { label: "Quick moments", types: ["MANGA"] }, KOBO: { label: "Kobo reading", types: ["EBOOK"] },
  DECK: { label: "Steam Deck", types: ["GAME"] }, BIG_SCREEN: { label: "Big screen", types: ["GAME"] }, BEDTIME: { label: "Bedtime", types: ["ANIME", "SERIES"] },
};
const EDIT_FIELDS = { MANGA: ["chapter", "totalChapters"], GAME: ["hoursPlayed", "percent"], SERIES: ["season", "episode", "seasonEpisodes", "episodeMinutes"] };
const inMoment = (w, moment, status) => [...w.state.items.values()].filter((x) => x.moment === moment && x.status === status);
const queueEnd = (w) => (moment, id) => Math.max(0, ...inMoment(w, moment, "UP_NEXT").filter((x) => String(x.id) !== String(id)).map((x) => x.queueOrder)) + 1;
/** The dialog: opened on the screen's copy of a title (as app.js editDialog does). */
function openDialog(w, user, id) {
  const i = w.state.items.get(String(id));
  return { i, before: formOf(i, EDIT_FIELDS[i.type]), opened: { epoch: w.p.epoch, user, key: String(i.id) } };
}
const typed = (dlg, changes) => ({ f: { ...dlg.before.f, ...(changes.f ?? {}) }, fav: changes.fav ?? dlg.before.fav, tags: changes.tags ?? dlg.before.tags });
/** app.js editDialog Save after this closeout (without the screen redraw). */
async function newSave(w, user, dlg, after) {
  const ok = editBase({ opened: dlg.opened, epoch: w.p.epoch, user, seen: w.p.seen });
  if (ok.refused) return { refused: ok.refused };
  const plan = planEdit({ base: ok.base, before: dlg.before, after, moments: MOMENTS, prefs: w.state.prefs, queueEnd: queueEnd(w) });
  if (plan.refused || !plan.changed) return plan;
  return { saved: await w.p.save("item", [{ id: plan.item.id, data: plan.item }], { epoch: dlg.opened.epoch }) };
}
/** app.js editDialog Save BEFORE this closeout (305453d), for the failing-first checks: fields read from the controls. */
async function oldSave(w, dlg, after) {
  const i = dlg.i;
  let u = { ...i };
  let place = placeOf(i);
  for (const [k, raw] of Object.entries(after.f)) {
    const v = raw.trim();
    if (k === "place") { if (v) place = v; continue; }
    if (["title", "moment", "type", "status"].includes(k)) { if (v) u[k] = v; continue; }
    if (k === "quote") { Object.assign(u, memQuote(v, i)); continue; }
    if (["note", "creator", "coverUrl", "seasonEpisodes"].includes(k)) { u[k] = v || null; continue; }
    if (v === "") { u[k] = ["chapter", "percent", "hoursPlayed", "episode"].includes(k) ? 0 : k === "season" ? 1 : null; continue; }
    const n = Number(v); u[k] = k === "hoursPlayed" ? n : Math.round(n);
  }
  if (!MOMENTS[u.moment].types.includes(u.type)) u.type = MOMENTS[u.moment].types[0];
  const wanted = place !== placeOf(i) ? place : placeOf(i) === "ARCHIVED" && u.moment !== i.moment ? "PAUSED" : placeOf(i);
  if ((wanted !== placeOf(i) || u.moment !== i.moment) && refusesPlace(w.state.prefs, u.moment, wanted)) return { refused: offText(MOMENTS[u.moment].label) };
  if (place !== placeOf(i)) withPlace(u, i, place);
  else if (u.moment !== i.moment && placeOf(i) === "ARCHIVED") u.shelf = "";
  const tagsNow = parseTags(after.tags);
  const tagsWere = parseTags(typeof i.tags === "string" ? i.tags : null);
  if (tagsNow.join(",") !== tagsWere.join(",")) u.tags = withTags(i, tagsNow).tags;
  if (after.fav !== (i.favorite === true)) u.favorite = after.fav;
  if (u.status === "UP_NEXT" && i.status !== "UP_NEXT" && u.moment === i.moment) u.queueOrder = Math.max(0, ...inMoment(w, u.moment, "UP_NEXT").map((x) => x.queueOrder)) + 1;
  if (u.status !== "FINISHED") u.finishedAt = null;
  if (u.status === "ACTIVE") u.startedAt ??= Date.now();
  const fresh = w.state.items.get(String(i.id));
  if (fresh && fresh !== i) {
    const out = { ...fresh };
    for (const k of new Set([...Object.keys(u), ...Object.keys(i)])) if (JSON.stringify(u[k]) !== JSON.stringify(i[k])) out[k] = u[k];
    u = out;
  }
  w.state.items.set(String(u.id), u);
  return { saved: await w.p.save("item", [{ id: u.id, data: u }]) };
}
/**
 * app.js plusOne(), line for line: the screen shows the +1 at once, then one operation (planned again on the newest
 * title if it changed meanwhile). Returns { started, finish(): the delayed rest }, so another write can come first.
 */
function webPlus(w, id, now = Date.now()) {
  const key = String(id);
  const i = w.state.items.get(key);
  const plan = planPlus(i, null, now);
  w.state.items.set(key, plan.after);
  const current = w.p.seen.get(`item:${key}`) ?? { data: i, rev: null };
  const epoch = w.p.epoch; // the profile the +1 was tapped on
  const opCall = async (args) => {
    const res = await w.p.write(args.p_writes, { atomic: true, opId: args.p_op_id, opHash: args.p_op_hash, epoch }).catch((e) => ({ status: "failed", message: e.message }));
    if (!Array.isArray(res?.results)) return res;
    return { ...res, results: res.results.map((r) => (r && r.data && (r.kind === "item" || r.kind === "log") ? { ...r, data: withRowId(r.kind, String(r.id), r.data, r.deleted) } : r)) };
  };
  return {
    finish: () => withFreshIds(() => {
      const logId = newWebId();
      const opId = newOpId("web:plus");
      return runOperation({
        call: opCall, opId, intent: { kind: "PLUS", itemId: i.id, logId }, current,
        plan: (cur) => { const p = planPlus(cur, null, now); return p.refused ? { refused: p.refused } : { writes: [{ kind: "item", id: key, data: p.after }, { kind: "log", id: String(logId), mode: "create", data: { id: logId, ...p.log, opId } }], after: p.after }; },
        source: "web",
      });
    }),
  };
}
/** The phone (another device) writing a title: a compare-and-set on the row as it is now. */
async function phoneWrite(u, id, patch, { drop = [] } = {}) {
  const row = (await su("select data, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(id)])).rows[0];
  const data = { ...row.data, ...patch }; for (const k of drop) delete data[k];
  const head = (await su("select epoch from public.sync_heads where user_id = $1", [u])).rows[0];
  const r = await writeAs(u, { p_writes: [{ kind: "item", id: String(id), mode: "replace", base_rev: +row.rev, data }], p_atomic: true, p_epoch: head?.epoch ?? null, p_device: "phone", p_source: "phone" });
  ok(r.status === "applied", `phone write applied: ${JSON.stringify(r)}`);
}
/** What the live channel hands the page for that row (app.js goLive -> profile.live). */
async function liveRow(w, u, id) {
  const r = (await su("select kind, id, data, deleted, rev, updated_at from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(id)])).rows[0];
  await w.p.live({ ...r, rev: +r.rev });
}
const rowOf = async (u, id) => (await su("select data, data::text t, deleted, rev from public.records where user_id = $1 and kind = 'item' and id = $2", [u, String(id)])).rows[0];
const logsOf = async (u, id) => (await su("select data from public.records where user_id = $1 and kind = 'log' and not deleted and data->>'itemId' = $2", [u, String(id)])).rows.map((r) => r.data);
/** A title with only the fields an older phone wrote (no rating, note, dates, creator, cover, quote, tags...). */
const sparse = (id, p = {}) => ({ id, title: `Sparse ${id}`, type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 1, chapter: 10, addedAt: 1, ...p });
async function setup(rows) {
  const u = await newUser();
  if (rows.length) await writeAs(u, { p_writes: rows.map((d) => ({ kind: "item", id: String(d.id), mode: "create", data: d })) });
  const w = webPage(u); await w.p.loadAll();
  return { u, w };
}
/** A replacement of the online profile from the phone: a new save history; the same numbers now hold other titles. */
async function replaceProfile(u, rows) {
  await su("update public.sync_heads set epoch = $2 where user_id = $1", [u, `epoch-${randomUUID()}`]);
  for (const d of rows) await su("update public.records set data = $3::jsonb where user_id = $1 and kind = 'item' and id = $2", [u, String(d.id), JSON.stringify(d)]);
}

// ================================================================== F02: untouched fields stay untouched
for (const which of ["new", "old"]) {
  await check(which === "new"
    ? "F02 a rename while the phone fills in missing fields: only the title is written; the phone's fields and the missing ones stay"
    : "F02 failing-first: the editor before this closeout wrote untouched missing fields (null/0/1) and undid the phone's edits", async () => {
    const X = newWebId();
    const { u, w } = await setup([sparse(X)]);
    const dlg = openDialog(w, u, X);
    await phoneWrite(u, X, { rating: 4, note: "phone note", chapter: 12, totalChapters: 300, tags: "phone" });
    await liveRow(w, u, X); // the page sees it while the dialog is open
    const after = typed(dlg, { f: { title: "Renamed on the web" } });
    const res = which === "new" ? await newSave(w, u, dlg, after) : await oldSave(w, dlg, after);
    const d = (await rowOf(u, X)).data;
    const good = res.saved === true && d.title === "Renamed on the web" && d.rating === 4 && d.note === "phone note" && d.chapter === 12 && d.totalChapters === 300 && d.tags === "phone"
      && !["creator", "coverUrl", "finishedAt", "startedAt", "quote", "favorite", "season", "episode", "percent", "hoursPlayed"].some((k) => k in d);
    if (which === "new") ok(good, JSON.stringify(d)); else ok(!good, `the old editor should show the bug: ${JSON.stringify(d)}`);
  });
}
await check("F02 the phone CLEARS a field while the dialog is open (rating removed): an unrelated web edit doesn't bring it back", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X, { rating: 3, note: "keep?" })]);
  const dlg = openDialog(w, u, X);
  await phoneWrite(u, X, {}, { drop: ["rating"] });
  await liveRow(w, u, X);
  const res = await newSave(w, u, dlg, typed(dlg, { tags: "cozy" }));
  const d = (await rowOf(u, X)).data;
  ok(res.saved === true && !("rating" in d) && d.note === "keep?" && d.tags === "cozy", JSON.stringify(d));
});
await check("F02 Save with nothing changed writes nothing (no new change number)", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X)]);
  const dlg = openDialog(w, u, X);
  const rev0 = (await rowOf(u, X)).rev;
  const res = await newSave(w, u, dlg, typed(dlg, {}));
  ok(res.changed === false && (await rowOf(u, X)).rev === rev0, JSON.stringify(res));
});
await check("F02 a status change writes only the status and what it brings (queue place); no dates for untouched fields", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X, { status: "ON_HOLD", shelf: "SOMEDAY", queueOrder: 0 })]);
  const dlg = openDialog(w, u, X);
  const res = await newSave(w, u, dlg, typed(dlg, { f: { place: "UP_NEXT" } }));
  const d = (await rowOf(u, X)).data;
  ok(res.saved === true && d.status === "UP_NEXT" && d.shelf === "" && d.queueOrder === 1 && !("finishedAt" in d) && !("startedAt" in d), JSON.stringify(d));
});

// ================================================================== F03: a +1 still being saved
for (const which of ["new", "old"]) {
  await check(which === "new"
    ? "F03 tag Save lands before a delayed +1 (conflict, planned again): exactly one step and one session; tags saved"
    : "F03 failing-first: the editor before this closeout saved the pending +1 without its session (two steps, one session)", async () => {
    const X = newWebId();
    const { u, w } = await setup([sparse(X)]);
    const op = webPlus(w, X); // the screen shows chapter 11; the request is still on its way
    const dlg = openDialog(w, u, X); // opened on the screen's copy (chapter 11)
    const after = typed(dlg, { tags: "cozy, short" });
    const res = which === "new" ? await newSave(w, u, dlg, after) : await oldSave(w, dlg, after);
    const pr = await op.finish();
    const d = (await rowOf(u, X)).data; const ls = await logsOf(u, X);
    const good = res.saved === true && pr.status === "applied" && d.chapter === 11 && ls.length === 1 && d.tags === "cozy,short";
    if (which === "new") ok(good, JSON.stringify([res, pr.status, d.chapter, ls.length, d.tags])); else ok(!good && d.chapter === 12 && ls.length === 1, `the old editor should show the double step: ${JSON.stringify([d.chapter, ls.length])}`);
  });
}
await check("F03 the delayed +1 lands first, then the tag Save: still one step and one session; tags saved", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X)]);
  const op = webPlus(w, X);
  const dlg = openDialog(w, u, X);
  const pr = await op.finish();
  const res = await newSave(w, u, dlg, typed(dlg, { tags: "cozy" }));
  const d = (await rowOf(u, X)).data;
  ok(pr.status === "applied" && res.saved === true && d.chapter === 11 && (await logsOf(u, X)).length === 1 && d.tags === "cozy", JSON.stringify(d));
});
await check("F03 the phone's +1 AND the web's pending +1 AND a web tag Save: both steps count, two sessions, tags saved", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X)]);
  const op = webPlus(w, X);
  const dlg = openDialog(w, u, X);
  await phoneWrite(u, X, { chapter: 11 }); // the phone's own +1 (its session is its own row; not counted here)
  await liveRow(w, u, X);
  const res = await newSave(w, u, dlg, typed(dlg, { tags: "cozy" }));
  const pr = await op.finish();
  const d = (await rowOf(u, X)).data;
  ok(res.saved === true && pr.status === "applied" && d.chapter === 12 && (await logsOf(u, X)).length === 1 && d.tags === "cozy", JSON.stringify([d, pr.status]));
});
await check("F03 a progress field you DID change wins over the pending +1's base, and the +1 is planned again on it", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X)]);
  const op = webPlus(w, X);
  const dlg = openDialog(w, u, X);
  const res = await newSave(w, u, dlg, typed(dlg, { f: { chapter: "40" } }));
  const pr = await op.finish();
  const d = (await rowOf(u, X)).data;
  ok(res.saved === true && pr.status === "applied" && d.chapter === 41 && (await logsOf(u, X)).length === 1, JSON.stringify([d.chapter, pr.status]));
});

// ================================================================== F04: the profile the dialog was opened on
for (const which of ["new", "old"]) {
  await check(which === "new"
    ? "F04 the page already reloaded the replaced profile: a Save from the old dialog is refused; the new title with the same number is untouched"
    : "F04 failing-first: the editor before this closeout wrote the old dialog's edit into the new profile's title", async () => {
    const X = newWebId();
    const { u, w } = await setup([sparse(X, { title: "Old history" })]);
    const dlg = openDialog(w, u, X);
    await replaceProfile(u, [sparse(X, { title: "New history", chapter: 77, rating: 1 })]);
    await w.p.loadAll(); // the page took the new profile over (live channel reconnect)
    const t0 = (await rowOf(u, X)).t;
    const after = typed(dlg, { f: { rating: "5" }, tags: "old" });
    const res = which === "new" ? await newSave(w, u, dlg, after) : await oldSave(w, dlg, after);
    const same = (await rowOf(u, X)).t === t0;
    if (which === "new") ok(!!res.refused && same, JSON.stringify(res)); else ok(!same, "the old editor should write into the new profile");
  });
}
await check("F04 the page doesn't know about the replacement yet: the database refuses the old history; nothing lands, the page reloads", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X, { title: "Old history" })]);
  const dlg = openDialog(w, u, X);
  await replaceProfile(u, [sparse(X, { title: "New history", chapter: 77 })]);
  const t0 = (await rowOf(u, X)).t;
  const res = await newSave(w, u, dlg, typed(dlg, { f: { rating: "5" } }));
  ok(res.saved === false && (await rowOf(u, X)).t === t0 && w.state.items.get(String(X))?.title === "New history", JSON.stringify([res, w.toasts]));
  // And the next Save from that same old dialog: refused by the page itself now.
  const again = await newSave(w, u, dlg, typed(dlg, { f: { rating: "5" } }));
  ok(!!again.refused && (await rowOf(u, X)).t === t0, JSON.stringify(again));
});
await check("F04 a dialog opened by another account (sign-out, sign-in) is refused", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X)]);
  const dlg = openDialog(w, u, X);
  const res = await newSave(w, "someone-else", dlg, typed(dlg, { f: { rating: "5" } }));
  ok(!!res.refused && !("rating" in (await rowOf(u, X)).data), JSON.stringify(res));
});
// (No failing-first twin here: before this closeout the server's tombstone already refused it; now the page refuses first.)
for (const which of ["new"]) {
  await check("F04/F05 a title deleted on the phone while the dialog is open is never brought back by Save (refused by the page, tombstone kept)", async () => {
    const X = newWebId();
    const { u, w } = await setup([sparse(X)]);
    const dlg = openDialog(w, u, X);
    await writeAs(u, { p_writes: [{ kind: "item", id: String(X), mode: "delete" }] });
    await liveRow(w, u, X);
    const res = await newSave(w, u, dlg, typed(dlg, { f: { title: "Back?" } }));
    const r = await rowOf(u, X);
    ok(!!res.refused && r.deleted === true && w.counts.write === 0, JSON.stringify([res, r, w.counts]));
  });
}

// ================================================================== F05: ids, tags and fields the editor doesn't know
await check("F05 web edits of titles stored with no id field, a null id and a text id keep that id exactly", async () => {
  const u = await newUser();
  const [A, B, C] = [newWebId(), newWebId(), newWebId()];
  await oldRow(u, "item", String(A), JSON.stringify({ ...sparse(A), id: undefined }));
  await oldRow(u, "item", String(B), JSON.stringify({ ...sparse(B), id: null }));
  await oldRow(u, "item", String(C), JSON.stringify({ ...sparse(C), id: String(C) }));
  const w = webPage(u); await w.p.loadAll();
  for (const X of [A, B, C]) {
    const dlg = openDialog(w, u, X);
    const res = await newSave(w, u, dlg, typed(dlg, { f: { rating: "4" }, tags: "kept" }));
    ok(res.saved === true, `saved ${X}: ${JSON.stringify([res, w.toasts])}`);
  }
  const [a, b, c] = [(await rowOf(u, A)).data, (await rowOf(u, B)).data, (await rowOf(u, C)).data];
  ok(!("id" in a) && a.rating === 4 && a.tags === "kept", `no id: ${JSON.stringify(a)}`);
  ok(b.id === null && b.rating === 4, `null id: ${JSON.stringify(b)}`);
  ok(c.id === String(C) && c.rating === 4, `text id: ${JSON.stringify(c)}`);
});
await check("F05 +1 on a stored title without an id field, with the phone's +1 in between: both steps count, one web session", async () => {
  const u = await newUser();
  const X = newWebId();
  await oldRow(u, "item", String(X), JSON.stringify({ ...sparse(X), id: undefined }));
  const w = webPage(u); await w.p.loadAll();
  const op = webPlus(w, X);
  await phoneWrite(u, X, { chapter: 11 });
  const pr = await op.finish();
  const d = (await rowOf(u, X)).data;
  ok(pr.status === "applied" && d.chapter === 12 && (await logsOf(u, X)).length === 1, JSON.stringify([pr.status, d]));
});
await check("F05 rows the page sets aside (an id field naming another number, 7.0-style text) are never shown or edited", async () => {
  const u = await newUser();
  const [X, Y] = [newWebId(), newWebId()];
  await oldRow(u, "item", String(X), JSON.stringify({ ...sparse(X), id: Y }));
  const c = await pool.connect();
  try {
    await c.query("alter table public.records disable trigger records_check_ids");
    await c.query("insert into public.records(user_id,kind,id,data,updated_by) values ($1,'item',$2,$3::jsonb,'web')", [u, String(Y), `{"id": ${Y}.0, "title": "Float", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}`]);
  } finally { await c.query("alter table public.records enable trigger records_check_ids"); c.release(); }
  const w = webPage(u); await w.p.loadAll();
  ok(!w.state.items.has(String(X)) && !w.state.items.has(String(Y)), "both set aside");
  // A stale dialog for such a number (opened before it was set aside) can't save either: no confirmed base.
  const res = editBase({ opened: { epoch: w.p.epoch, user: u, key: String(X) }, epoch: w.p.epoch, user: u, seen: { get: (k) => (k === `item:${X}` ? undefined : w.p.seen.get(k)) } });
  ok(!!res.refused, JSON.stringify(res));
});
await check("F05 two intentional tag edits (web, then web from an older dialog): the last one wins", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X)]);
  const d1 = openDialog(w, u, X), d2 = openDialog(w, u, X);
  await newSave(w, u, d1, typed(d1, { tags: "first" }));
  await newSave(w, u, d2, typed(d2, { tags: "second" }));
  ok((await rowOf(u, X)).data.tags === "second", JSON.stringify((await rowOf(u, X)).data));
});
await check("F05 an unrelated web edit keeps another client's list tags and unknown future fields exactly", async () => {
  const X = newWebId();
  const { u, w } = await setup([{ ...sparse(X), tags: ["list", "tags"], futureField: { deep: [1, 2] }, zzNew: "x" }]);
  const dlg = openDialog(w, u, X);
  ok(dlg.before.tags === "", "a list isn't shown as text tags");
  const res = await newSave(w, u, dlg, typed(dlg, { f: { title: "Renamed" } }));
  const d = (await rowOf(u, X)).data;
  ok(res.saved === true && JSON.stringify(d.tags) === '["list","tags"]' && JSON.stringify(d.futureField) === '{"deep":[1,2]}' && d.zzNew === "x" && d.title === "Renamed", JSON.stringify(d));
});

// ================================================================== review round: the write itself is bound to the history
for (const kind of ["Save", "Delete", "+1"]) {
  await check(`F04 a reconnect reload takes the replaced profile over WHILE the old ${kind} waits to be sent: nothing is sent, nothing lands`, async () => {
    const X = newWebId();
    const { u, w } = await setup([sparse(X, { title: "Old history", status: "ACTIVE" })]);
    const dlg = openDialog(w, u, X);
    const op = kind === "+1" ? webPlus(w, X) : null;
    // The page asks the head right before sending; the replacement and the page's reload happen just then.
    w.hooks.onHead = async () => { await replaceProfile(u, [sparse(X, { title: "New history", chapter: 77, status: "ACTIVE" })]); await w.p.loadAll(); };
    const t0 = async () => (await rowOf(u, X)).t;
    const writes0 = w.counts.write, logs0 = (await logsOf(u, X)).length;
    let res;
    if (kind === "Save") res = await newSave(w, u, dlg, typed(dlg, { f: { rating: "5" } }));
    else if (kind === "Delete") { ok(!editBase({ opened: dlg.opened, epoch: w.p.epoch, user: u, seen: w.p.seen }).refused, "passes the dialog check before the wait"); res = { saved: await w.p.save("item", [{ id: X, data: dlg.i, deleted: true }], { epoch: dlg.opened.epoch }) }; }
    else res = await op.finish();
    const d = (await rowOf(u, X));
    ok(w.counts.write === writes0 && d.data.title === "New history" && d.data.chapter === 77 && !d.deleted && !("rating" in d.data) && (await logsOf(u, X)).length === logs0, JSON.stringify([kind, res, d.data, w.counts]));
  });
}
await check("F04 a Save while the page reads the profile again is refused as \"still loading\" (not as deleted); nothing is written", async () => {
  const X = newWebId();
  const { u, w } = await setup([sparse(X)]);
  const dlg = openDialog(w, u, X);
  let during = null;
  w.hooks.onHead = async () => { during = editBase({ opened: dlg.opened, epoch: w.p.epoch, user: u, seen: w.p.seen, loading: w.p.loading }); };
  await w.p.loadAll();
  ok(/still loading/.test(during?.refused ?? ""), JSON.stringify(during));
  ok(!editBase({ opened: dlg.opened, epoch: w.p.epoch, user: u, seen: w.p.seen, loading: w.p.loading }).refused, "fine once loaded");
});

await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
console.log(failed === 0 ? `PASS: ${passed} web editor checks on the isolated database` : `${failed} FAILURES (${passed} passed)`);
if (failed) process.exit(1);
// P7-05b (Wave B): the web's undo, correction, length and top-insert checks run next on their own isolated database
// (chained here so the CI step that runs this file runs them too).
await import("./p705b-db.test.mjs");

// P7-04b server drafts (D600-D604), SYNTHETIC ONLY: the undeployed hero safety rules in
// supabase/deploy-later/20261217120000_p704b_hero_guards.sql and ..._p704b_wire2.sql, on a REAL, ISOLATED PostgreSQL
// with made-up users (it creates and drops its own database; never the live project, rule 8). It applies every migration,
// then both drafts (each twice: they must be safe to run twice) and checks:
//   D600 rpg rows are never deleted online (hobbies_write per-row 'invalid'; direct and service-role writes refused),
//   D601 per-row 'invalid' for a title/session number the database would refuse (no error for the whole call),
//   D602 heroFormat: an unreadable or older hero never replaces the online one (write and profile replacement),
//   D603 the writer claim bound to the inspected hero rev, save history and the caller's hero format,
//   D604 the narrowed head, the one-read function with its freshness rule, and wire version 2.
//   PGHOST/PGPORT/PGUSER/PGPASSWORD  a throwaway server (CI: the postgres:16 service).  HOBBIES_DISPOSABLE_DB=1 required.
//   node supabase/tests/p704b-db.test.mjs
import pg from "pg";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { randomUUID } from "node:crypto";
import { assertDisposable } from "./disposable-db.mjs";

if (/supabase\.(co|com)/.test(String(process.env.PGHOST ?? ""))) throw new Error("Refusing: throwaway database only");
await assertDisposable(pg);

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const DB = `hobbies_p704b_test_${process.pid}`;
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };
const GUARDS = "deploy-later/20261217120000_p704b_hero_guards.sql";
const WIRE2 = "deploy-later/20261217120100_p704b_wire2.sql";

let passed = 0, failed = 0;
async function check(name, fn) {
  try { await fn(); passed++; console.log(`PASS ${name}`); }
  catch (e) { failed++; console.log(`FAIL ${name}\n  ${e.stack}`); }
}
function eq(a, b, msg) { if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`${msg ?? "not equal"}: ${JSON.stringify(a)} !== ${JSON.stringify(b)}`); }
function ok(c, msg) { if (!c) throw new Error(msg ?? "expected true"); }
async function throws(p, re, msg) {
  let e = null; try { await p; } catch (x) { e = x; }
  ok(e && re.test(e.message), `${msg ?? "expected an error"} (${e ? e.message : "no error"})`);
}

const admin = new pg.Client({ ...base, database: "postgres" });
await admin.connect();
await admin.query(`drop database if exists ${DB}`);
await admin.query(`create database ${DB}`);
const pool = new pg.Pool({ ...base, database: DB, max: 8 });
const sql = (f) => readFileSync(join(root, f), "utf8");
const su = (q, p) => pool.query(q, p);
await su(sql("tests/supabase-shim.sql"));
for (const f of readdirSync(join(root, "migrations")).filter((f) => f.endsWith(".sql")).sort()) await su(sql(`migrations/${f}`));
for (const f of [GUARDS, GUARDS, WIRE2, WIRE2]) await su(sql(f)); // safe to run twice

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
const row = async (u, kind, id) => (await su("select data, deleted, rev from public.records where user_id = $1 and kind = $2 and id = $3", [u, kind, id])).rows[0] ?? null;
const head = (u) => call(u, "hobbies_head");
function item(id, p = {}) { return { id, title: `Title ${id}`, type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 0, chapter: 1, ...p }; }

// A synthetic hero (private-looking fields included, so the tests can prove they never leave the server).
function hero(n, extra = {}) {
  return { heroClass: "MONK", name: `Synthetic ${n}`, seed: 12345, gold: 100 + n, claimed: [`quest:${n}`], perks: ["p"],
    stable: { zones: [{ from: 0, zone: "UTC" }], vault: { secret: 1 } }, log: [{ at: 1, text: "x" }],
    summary: { class: "Monk", level: 3 + n, xp: 10, gold: 100 + n, title: "T", wornLook: "look:private", privateXp: 9, stickersOwned: 2 },
    ...extra };
}
/** Writes [writes] as the phone [device] (the save history and generation as they are now). */
async function phone(u, device, writes, atomic = true) {
  const h = await head(u);
  return call(u, "hobbies_write", { p_writes: writes, p_atomic: atomic, p_epoch: h.epoch, p_device: device, p_source: "phone", p_hero_gen: null });
}
const heroW = (data, baseRev) => ({ kind: "rpg", id: "hero", mode: "replace", base_rev: baseRev ?? null, data });
// P7-06 C1: the view is version 2 (hobbies_hero_read counts only v2 as fresh); today's row is version 1.
const VIEW_V = 2;
const viewW = (data, baseRev) => ({ kind: "rpg", id: "hero_view", mode: "replace", base_rev: baseRev ?? null, data });
async function heroRev(u) { const r = await row(u, "rpg", "hero"); return r ? Number(r.rev) : null; }
/** A user whose online hero (format [f], or no heroFormat key when f is undefined) was written by phoneA. */
async function withHero(f, extra = {}) {
  const u = await newUser();
  const data = hero(1, f === undefined ? extra : { heroFormat: f, ...extra });
  const r = await phone(u, "phoneA", [heroW(data)]);
  eq(r.status, "applied", JSON.stringify(r));
  return u;
}
/** A row exactly as given, written by the database owner with the device setting of the writer (as an old app could). */
async function rawHero(u, data, device = "phoneA") {
  const c = await pool.connect();
  try {
    await c.query("begin");
    await c.query("select set_config('hobbies.device', $1, true)", [device]);
    await c.query("select set_config('hobbies.rpc', 'on', true)"); // as the functions write (the direct-path backstop is tested on its own)
    await c.query("insert into public.records(user_id,kind,id,data,deleted,updated_by) values ($1,'rpg','hero',$2::jsonb,false,'phone') on conflict (user_id,kind,id) do update set data = excluded.data", [u, JSON.stringify(data)]);
    await c.query("commit");
  } finally { c.release(); }
}

// ================================================================== D600: the hero is never deleted online
await check("D600 hobbies_write: deleting the hero or its display row is 'invalid' (writer included), nothing changes", async () => {
  const u = await withHero(1);
  eq((await phone(u, "phoneA", [viewW({ v: VIEW_V, heroRev: await heroRev(u) })])).status, "applied");
  const before = [await row(u, "rpg", "hero"), await row(u, "rpg", "hero_view")];
  for (const id of ["hero", "hero_view", "other"]) {
    const r = await phone(u, "phoneA", [{ kind: "rpg", id, mode: "delete" }]);
    eq(r.status, "invalid", `${id}: ${JSON.stringify(r)}`);
  }
  eq([await row(u, "rpg", "hero"), await row(u, "rpg", "hero_view")], before, "both rows unchanged");
  eq(await row(u, "rpg", "other"), null, "no tombstone made for a missing rpg row");
});

await check("D600 hobbies_write non-atomic: the rpg delete is refused per row, the title in the same call is written", async () => {
  const u = await withHero(1);
  const r = await phone(u, "phoneA", [{ kind: "item", id: "11", mode: "create", data: item(11) }, { kind: "rpg", id: "hero", mode: "delete" }], false);
  eq(r.status, "partial", JSON.stringify(r));
  eq(r.results.map((x) => x.status), ["applied", "invalid"]);
  eq((await row(u, "rpg", "hero")).deleted, false);
});

await check("D600 trigger: a direct delete or kind change of the hero (signed-in user, service role, a deleted insert) is ignored, the B04b way; the rest of the statement still writes", async () => {
  // A profile WITHOUT a hero writer (records_rev's writer check doesn't apply), so only records_keep_rpg protects it.
  const u = await newUser();
  await su("insert into public.records(user_id,kind,id,data) values ($1,'rpg','hero',$2::jsonb)", [u, JSON.stringify(hero(1, { heroFormat: 1 }))]);
  await phone(u, "web", [{ kind: "item", id: "12", mode: "create", data: item(12) }]);
  eq((await head(u)).heroWriter, null);
  // An old client's "delete everything" in one direct statement: the title goes, the hero stays, no error.
  await as(u, (c) => c.query("update public.records set deleted = true where user_id = $1", [u]));
  eq([(await row(u, "item", "12")).deleted, (await row(u, "rpg", "hero")).deleted], [true, false]);
  await asService((c) => c.query("update public.records set deleted = true where user_id = $1 and kind = 'rpg' and id = 'hero'", [u]));
  await as(u, (c) => c.query("update public.records set kind = 'prefs' where user_id = $1 and kind = 'rpg' and id = 'hero'", [u]));
  await su("insert into public.records(user_id,kind,id,data,deleted) values ($1,'rpg','hero_view','{}',true)", [u]);
  eq([(await row(u, "rpg", "hero"))?.deleted, await row(u, "rpg", "hero_view"), await row(u, "prefs", "hero")], [false, null, null]);
  const r = await phone(u, "phoneA", [heroW(hero(2, { heroFormat: 1 }), await heroRev(u))]);
  eq(r.status, "applied", JSON.stringify(r));
});

await check("D602 trigger backstop: a direct write never lowers the hero's format or makes it unreadable; a same/newer one goes through", async () => {
  const u = await newUser();
  await su("insert into public.records(user_id,kind,id,data) values ($1,'rpg','hero',$2::jsonb)", [u, JSON.stringify(hero(1, { heroFormat: 3 }))]);
  for (const data of [hero(2, { heroFormat: 1 }), hero(2), hero(2, { heroFormat: "x" })]) {
    await as(u, (c) => c.query("update public.records set data = $2::jsonb where user_id = $1 and kind = 'rpg' and id = 'hero'", [u, JSON.stringify(data)]));
    eq((await row(u, "rpg", "hero")).data.heroFormat, 3, JSON.stringify(data.heroFormat));
  }
  await as(u, (c) => c.query("update public.records set data = $2::jsonb where user_id = $1 and kind = 'rpg' and id = 'hero'", [u, JSON.stringify(hero(4, { heroFormat: 3 }))]));
  eq((await row(u, "rpg", "hero")).data.name, "Synthetic 4");
});

await check("D600 a title delete still works and still cascades (only rpg rows are protected)", async () => {
  const u = await newUser();
  await phone(u, "phoneA", [{ kind: "item", id: "21", mode: "create", data: item(21) }, { kind: "log", id: "22", mode: "create", data: { id: 22, itemId: 21, at: 1 } }]);
  const r = await phone(u, "phoneA", [{ kind: "item", id: "21", mode: "delete" }]);
  eq(r.status, "applied", JSON.stringify(r));
  eq([(await row(u, "item", "21")).deleted, (await row(u, "log", "22")).deleted], [true, true]);
});

// ================================================================== D601: per-row 'invalid' for numbers the database refuses
await check("D601 unsafe new numbers, a disagreeing own id and an unsafe itemId answer 'invalid' per row (no error for the call)", async () => {
  const u = await newUser();
  const bad = [
    { kind: "item", id: "007", mode: "create", data: item("007") },
    { kind: "item", id: "9007199254740992", mode: "replace", data: item("9007199254740992") },
    { kind: "item", id: "1e3", mode: "delete" },
    { kind: "item", id: "31", mode: "create", data: item(32) },
    { kind: "log", id: "33", mode: "create", data: { id: 33, itemId: "-5", at: 1 } },
  ];
  for (const w of bad) {
    const r = await phone(u, "phoneA", [w]);
    eq(r.status, "invalid", `${w.kind}/${w.id}: ${JSON.stringify(r)}`);
    eq(r.results[0].status, "invalid");
  }
  const r = await phone(u, "phoneA", [{ kind: "item", id: "34", mode: "create", data: item(34) }, bad[0], bad[3]], false);
  eq(r.results.map((x) => x.status), ["applied", "invalid", "invalid"], JSON.stringify(r));
  eq((await su("select count(*)::int n from public.records where user_id = $1", [u])).rows[0].n, 1, "only the good title");
});

await check("D601 unchanged: a create onto an existing number is still 'conflict'; an old key spelling stays editable; merge keeps the database backstop", async () => {
  const u = await newUser();
  await phone(u, "phoneA", [{ kind: "item", id: "41", mode: "create", data: item(41) }]);
  eq((await phone(u, "phoneA", [{ kind: "item", id: "41", mode: "create", data: item(41, { title: "Other" }) }])).status, "conflict");
  // An old row in an old spelling (written before P4-06), edited without changing its own id.
  const c = await pool.connect();
  try {
    await c.query("alter table public.records disable trigger records_check_ids");
    await c.query("insert into public.records(user_id,kind,id,data) values ($1,'item','042',$2::jsonb)", [u, JSON.stringify(item("042"))]);
  } finally { await c.query("alter table public.records enable trigger records_check_ids"); c.release(); }
  const rev = (await row(u, "item", "042")).rev;
  eq((await phone(u, "phoneA", [{ kind: "item", id: "042", mode: "replace", base_rev: rev, data: item("042", { chapter: 2 }) }])).status, "applied");
  // ChatGPT closeout F06: a merge that would change the own id is a per-row 'invalid' now; the database trigger stays the backstop.
  eq((await phone(u, "phoneA", [{ kind: "item", id: "41", mode: "merge", base: { id: 41 }, data: { id: 99 } }])).status, "invalid");
  eq((await row(u, "item", "41")).data.id, 41);
  await throws(as(u, (c) => c.query("update public.records set data = jsonb_set(data, '{id}', '99') where user_id = $1 and kind = 'item' and id = '41'", [u])), /own id does not match/, "trigger backstop");
});

// ================================================================== D602: heroFormat on the server
await check("D602 write: an older or missing format never replaces a format-2 hero; the same or a newer one does", async () => {
  const u = await withHero(2);
  for (const data of [hero(2, { heroFormat: 1 }), hero(2)]) {
    const r = await phone(u, "phoneA", [heroW(data, await heroRev(u))]);
    eq(r.status, "invalid", JSON.stringify(r.status));
  }
  eq((await row(u, "rpg", "hero")).data.heroFormat, 2, "unchanged");
  for (const f of [2, "3", 3]) {
    const r = await phone(u, "phoneA", [heroW(hero(3, { heroFormat: f }), await heroRev(u))]);
    eq(r.status, "applied", `format ${f}: ${r.status}`);
  }
});

await check("D602 write: unreadable formats are refused (first hero too), read as the phone reads them (only ASCII whitespace trimmed)", async () => {
  const fresh = await newUser();
  for (const f of [null, "2.0", 2.5, -1, 0, "0", "x", true, [2], { v: 2 }, 1234567]) {
    const r = await phone(fresh, "phoneA", [heroW(hero(1, { heroFormat: f }))]);
    eq(r.status, "invalid", `format ${JSON.stringify(f)}: ${r.status}`);
  }
  eq(await row(fresh, "rpg", "hero"), null);
  const fmt = async (v) => (await su("select public.hobbies_hero_format($1::jsonb) f", [JSON.stringify(v)])).rows[0].f;
  eq([await fmt({}), await fmt({ heroFormat: 1 }), await fmt({ heroFormat: " 7 " }), await fmt({ heroFormat: "0003" }), await fmt({ heroFormat: 999999 }), await fmt(null), await fmt([1]), await fmt({ heroFormat: "\u00a07" }), await fmt({ heroFormat: 1e2 })],
     [1, 1, 7, 3, 999999, null, null, null, 100]);
});

await check("D602 write: an unreadable hero online is never overwritten by a write; the display row is not format-checked", async () => {
  const u = await withHero(1);
  await rawHero(u, hero(1, { heroFormat: "2.0" }));
  eq((await phone(u, "phoneA", [heroW(hero(2, { heroFormat: 9 }), await heroRev(u))])).status, "invalid");
  eq((await phone(u, "phoneA", [viewW({ v: VIEW_V, heroFormat: "anything", heroRev: await heroRev(u) })])).status, "applied");
});

async function replaceProfile(u, rows, device = "phoneA") {
  const h = await head(u);
  const rid = "restore-" + randomUUID();
  await call(u, "hobbies_restore_stage", { p_restore_id: rid, p_rows: rows });
  return as(u, (c) => c.query("select public.hobbies_restore_commit(p_restore_id => $1, p_expected_rev => $2::bigint, p_expected_count => $3, p_new_epoch => $4, p_device => $5) as r",
    [rid, h.rev, rows.length, "epoch-" + randomUUID(), device]).then((x) => x.rows[0].r));
}

await check("D602 replace: a save with an older or unreadable hero is refused (nothing replaced, epoch unchanged); same/newer replaces", async () => {
  const u = await withHero(2);
  const before = await head(u);
  for (const data of [hero(5, { heroFormat: 1 }), hero(5), hero(5, { heroFormat: null })]) {
    const r = await replaceProfile(u, [{ kind: "rpg", id: "hero", data }]);
    eq(r.status, "invalid", JSON.stringify(r));
  }
  const mid = await head(u);
  eq([mid.epoch, mid.heroGen, (await row(u, "rpg", "hero")).data.name], [before.epoch, before.heroGen, "Synthetic 1"]);
  const r = await replaceProfile(u, [{ kind: "rpg", id: "hero", data: hero(6, { heroFormat: 2 }) }]);
  eq(r.status, "replaced", JSON.stringify(r));
  eq((await row(u, "rpg", "hero")).data.name, "Synthetic 6");
});

await check("D602 replace: an unreadable hero online doesn't block the deliberate replacement; a save without a hero is unaffected", async () => {
  const u = await withHero(1);
  await rawHero(u, hero(1, { heroFormat: "x" }));
  eq((await replaceProfile(u, [{ kind: "rpg", id: "hero", data: hero(7, { heroFormat: 1 }) }])).status, "replaced");
  const v = await withHero(3);
  eq((await replaceProfile(v, [{ kind: "item", id: "51", data: item(51) }])).status, "replaced");
  eq((await row(v, "rpg", "hero")).data.heroFormat, 3, "the hero row stays (rpg rows are never tombstoned)");
});

// ================================================================== D603: the claim bound to what the phone inspected
await check("D603 claim: the B04b two-argument call works as before", async () => {
  const u = await withHero(1);
  const h = await head(u);
  const r = await call(u, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h.heroGen });
  eq(r.status, "claimed", JSON.stringify(r));
  eq((await head(u)).heroWriter, "phoneB");
});

await check("D603 claim: another hero rev or save history than inspected = 'changed', writer unchanged; the inspected one = 'claimed'", async () => {
  const u = await withHero(1);
  const h = await head(u);
  const rev = await heroRev(u);
  for (const extra of [{ p_hero_rev: rev - 1 }, { p_hero_rev: 0 }, { p_epoch: "another-history" }]) {
    const r = await call(u, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h.heroGen, ...extra });
    eq(r.status, "changed", `${JSON.stringify(extra)}: ${JSON.stringify(r)}`);
    eq(r.heroRev, rev);
  }
  eq((await head(u)).heroWriter, "phoneA");
  // The old writer sends a newer hero between the phone's read and its claim: the bound claim refuses.
  await phone(u, "phoneA", [heroW(hero(9, { heroFormat: 1 }), rev)]);
  eq((await call(u, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h.heroGen, p_hero_rev: rev, p_epoch: h.epoch, p_hero_format: 1 })).status, "changed");
  const r = await call(u, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h.heroGen, p_hero_rev: await heroRev(u), p_epoch: h.epoch, p_hero_format: 1 });
  eq(r.status, "claimed", JSON.stringify(r));
  eq((await head(u)).heroWriter, "phoneB");
});

await check("D603 claim: an online hero of a newer or unreadable format = 'newer' (even for the current writer); no hero row = rev 0", async () => {
  const u = await withHero(3);
  const h = await head(u);
  for (const [dev, f] of [["phoneB", 2], ["phoneA", 2]]) {
    const r = await call(u, "hobbies_claim_hero", { p_device: dev, p_expected_gen: h.heroGen, p_hero_rev: await heroRev(u), p_hero_format: f });
    eq(r.status, "newer", `${dev}: ${JSON.stringify(r)}`);
  }
  eq((await head(u)).heroWriter, "phoneA");
  eq((await call(u, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h.heroGen, p_hero_rev: await heroRev(u), p_hero_format: 3 })).status, "claimed");
  await rawHero(u, hero(1, { heroFormat: null }), "phoneB");
  eq((await call(u, "hobbies_claim_hero", { p_device: "phoneC", p_expected_gen: (await head(u)).heroGen, p_hero_format: 9 })).status, "newer", "unreadable");
  // An old deleted hero row counts as no live hero (rev 0), as the phone sees it.
  const old = await newUser();
  await su("alter table public.records disable trigger records_keep_rpg");
  await su("insert into public.records(user_id,kind,id,data,deleted) values ($1,'rpg','hero','{}',true)", [old]);
  await su("alter table public.records enable trigger records_keep_rpg");
  eq((await call(old, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: 0, p_hero_rev: 1 })).status, "changed");
  eq((await call(old, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: 0, p_hero_rev: 0, p_hero_format: 1 })).status, "claimed");
  const empty = await newUser();
  eq((await call(empty, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: 0, p_hero_rev: 0, p_hero_format: 1 })).status, "claimed");
  eq((await call(empty, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: 0, p_hero_rev: -1 })).status, "invalid");
});

await check("D603 claim: another profile can't be claimed; only the new claim signature exists", async () => {
  const a = await withHero(1); const b = await newUser();
  await throws(call(b, "hobbies_claim_hero", { p_device: "x", p_expected_gen: 0, p_user: a }), /not your profile/);
  const n = (await su("select count(*)::int n from pg_proc where proname = 'hobbies_claim_hero'")).rows[0].n;
  eq(n, 1, "one function, so PostgREST never sees two candidates");
  await throws(asRole({ role: "anon" }, "anon", (c) => callFn(c, "hobbies_claim_hero", { p_device: "x", p_expected_gen: 0 })), /permission denied/, "anon");
});

// ================================================================== D604: what readers may see
const PUBLIC_SUMMARY = ["class", "gold", "level", "stickersOwned", "title", "xp"];
await check("D604 head: the hero is the allow-list only (no seed, claims, stable, log, perks, look id or private numbers)", async () => {
  const u = await withHero(1);
  const h = (await head(u)).hero;
  eq(Object.keys(h).sort(), ["gold", "heroClass", "heroFormat", "name", "summary"]);
  eq(Object.keys(h.summary).sort(), PUBLIC_SUMMARY);
  eq([h.heroClass, h.summary.level, h.summary.gold], ["MONK", 4, 101], "the phone's recovery preview line still has its fields");
  const text = JSON.stringify(h);
  for (const bad of ["seed", "claimed", "vault", "look:private", "privateXp", "perks", "zones"]) ok(!text.includes(bad), `no ${bad}`);
});

await check("D604 head: a missing heroFormat stays missing (reads as 1, never as an unreadable null); a hero without a class is still a hero", async () => {
  const u = await withHero(undefined);
  ok(!("heroFormat" in (await head(u)).hero), "no heroFormat key");
  const v = await newUser();
  await phone(v, "phoneA", [heroW({ seed: 1, gold: 0 })]);
  eq((await head(v)).hero, { gold: 0 }, "an object, not null (the phone's first-contact check)");
  eq((await head(await newUser())).hero, null, "no hero row: null");
});

await check("D604 read: hero + fresh view from one call; fresh only while rev, generation and save history match", async () => {
  const u = await newUser();
  let h = await head(u);
  // The phone's first write claims the writer (generation +1); the view describes that generation, in the same call.
  const gen = h.heroGen + 1;
  let r = await phone(u, "phoneA", [heroW(hero(1, { heroFormat: 1 })), viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch, summary: { level: 4 } })]);
  eq(r.status, "applied", JSON.stringify(r));
  let read = await call(u, "hobbies_hero_read");
  eq(read.fresh, true, JSON.stringify(read));
  eq(Object.keys(read).sort(), ["fresh", "head", "hero", "today", "todayFresh", "view"]);
  eq(Object.keys(read.hero).sort(), ["deleted", "gold", "heroClass", "heroFormat", "name", "rev", "summary", "zones"]);
  eq(read.hero.zones, [{ from: 0, zone: "UTC" }]);
  eq(Object.keys(read.hero.summary).sort(), PUBLIC_SUMMARY);
  eq(read.view.data.summary.level, 4);
  ok(!JSON.stringify(read).match(/seed|claimed|vault|look:private|privateXp|heroWriter/), "nothing private");
  // A newer hero without a new view: not fresh ("updating from your phone"), and the old view's numbers are not given.
  await phone(u, "phoneA", [heroW(hero(2, { heroFormat: 1 }), await heroRev(u))]);
  read = await call(u, "hobbies_hero_read");
  eq([read.fresh, "data" in read.view, read.hero.name], [false, false, "Synthetic 2"]);
  // A view-only write (naming the current hero rev) brings it back.
  eq((await phone(u, "phoneA", [viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch, heroRev: await heroRev(u) }, (await row(u, "rpg", "hero_view")).rev)])).status, "applied");
  eq((await call(u, "hobbies_hero_read")).fresh, true);
  // Another generation, another view version or another save history: not fresh.
  // ChatGPT closeout F06: `v` or `heroGen` as text ("2") is not fresh either, and its data is withheld.
  for (const bad of [{ v: VIEW_V, heroGen: gen + 1, epoch: h.epoch }, { v: 1, heroGen: gen, epoch: h.epoch }, { v: 3, heroGen: gen, epoch: h.epoch }, { v: VIEW_V, heroGen: gen, epoch: "other" },
                     { v: String(VIEW_V), heroGen: gen, epoch: h.epoch }, { v: VIEW_V, heroGen: String(gen), epoch: h.epoch }]) {
    eq((await phone(u, "phoneA", [viewW({ ...bad, heroRev: await heroRev(u) }, (await row(u, "rpg", "hero_view")).rev)])).status, "applied");
    const rb = await call(u, "hobbies_hero_read");
    eq([rb.fresh, "data" in rb.view], [false, false], JSON.stringify(bad));
  }
});

await check("D604 read: a view left over from before a profile replacement is not fresh (P7-04a-2); no view or no hero = not fresh", async () => {
  const u = await newUser();
  const h = await head(u);
  await phone(u, "phoneA", [heroW(hero(1, { heroFormat: 1 })), viewW({ v: VIEW_V, heroGen: h.heroGen + 1, epoch: h.epoch })]);
  eq((await call(u, "hobbies_hero_read")).fresh, true);
  eq((await replaceProfile(u, [{ kind: "rpg", id: "hero", data: hero(2, { heroFormat: 1 }) }])).status, "replaced");
  const read = await call(u, "hobbies_hero_read");
  eq([read.fresh, read.view.deleted, read.hero.name], [false, false, "Synthetic 2"], "old view kept, shown as not fresh");
  const v = await withHero(1);
  const r2 = await call(v, "hobbies_hero_read");
  eq([r2.fresh, r2.view], [false, null]);
  const empty = await call(await newUser(), "hobbies_hero_read");
  eq([empty.fresh, empty.hero, empty.view, empty.head.rev], [false, null, null, 0]);
});

await check("D604 read: own profile only; the service role reads with p_user; anon can't; one snapshot (a stable SQL function)", async () => {
  const a = await withHero(1); const b = await newUser();
  await throws(call(b, "hobbies_hero_read", { p_user: a }), /not your profile/);
  const s = await asService((c) => callFn(c, "hobbies_hero_read", { p_user: a }));
  eq(s.hero.name, "Synthetic 1");
  await throws(asRole({ role: "anon" }, "anon", (c) => callFn(c, "hobbies_hero_read", {})), /permission denied/, "anon");
  const p = (await su("select provolatile, l.lanname from pg_proc p join pg_language l on l.oid = p.prolang where proname = 'hobbies_hero_read'")).rows[0];
  eq([p.provolatile, p.lanname], ["s", "sql"], "stable + one SQL statement = one consistent snapshot");
});

await check("D604 read (review F1): a view sent alone counts only for the hero rev it names; a refused hero never gets a view", async () => {
  const u = await newUser();
  const h = await head(u);
  const gen = h.heroGen + 1;
  await phone(u, "phoneA", [heroW(hero(1, { heroFormat: 1 })), viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch })]);
  const r1 = await heroRev(u);
  await phone(u, "phoneA", [heroW(hero(2, { heroFormat: 1 }), r1)]);
  const r2 = await heroRev(u);
  const vrev = async () => Number((await row(u, "rpg", "hero_view")).rev);
  // A view built from the OLDER hero row, sent alone after the newer hero: not fresh although view.rev > hero.rev.
  await phone(u, "phoneA", [viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch, heroRev: r1 }, await vrev())]);
  eq((await call(u, "hobbies_hero_read")).fresh, false, "names an older hero rev");
  await phone(u, "phoneA", [viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch, heroRev: String(r2) }, await vrev())]);
  eq((await call(u, "hobbies_hero_read")).fresh, false, "heroRev as text is not read as a number");
  await phone(u, "phoneA", [viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch, heroRev: r2 }, await vrev())]);
  eq((await call(u, "hobbies_hero_read")).fresh, true, "names this hero rev");
  // Non-atomic call: the hero is refused (unreadable format), the view in the same call is not applied.
  const before = await vrev();
  const r = await phone(u, "phoneA", [heroW(hero(3, { heroFormat: null }), r2), viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch }, before)], false);
  eq(r.results.map((x) => x.status), ["invalid", "not_applied"], JSON.stringify(r));
  eq([await vrev(), (await call(u, "hobbies_hero_read")).fresh], [before, true], "view unchanged, still the fresh view of hero rev r2");
});

await check("P7-06 C1 (D606) today row: bound to its hero like the view; hobbies_hero_read gives it only when fresh", async () => {
  const u = await newUser();
  const h = await head(u);
  const gen = h.heroGen + 1;
  const todayW = (data, baseRev) => ({ kind: "rpg", id: "hero_today", mode: "replace", base_rev: baseRev ?? null, data });
  const t = (extra = {}) => ({ v: 1, heroGen: gen, epoch: h.epoch, heroRev: null, day: "2026-12-19", sec: {}, ...extra });
  // Without its hero in the same call (and no heroRev): refused, like the view.
  eq((await phone(u, "phoneA", [heroW(hero(1, { heroFormat: 1 }))])).status, "applied");
  eq((await phone(u, "phoneA", [todayW(t())])).status, "invalid", "today without its hero and without heroRev");
  // Hero, view and today in one call, today last: fresh.
  let r = await phone(u, "phoneA", [heroW(hero(2, { heroFormat: 1 }), await heroRev(u)), viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch }), todayW(t())]);
  eq(r.status, "applied", JSON.stringify(r));
  let read = await call(u, "hobbies_hero_read");
  eq([read.fresh, read.todayFresh, read.today.data.day], [true, true, "2026-12-19"]);
  const trev = async () => Number((await row(u, "rpg", "hero_today")).rev);
  // A newer hero: the old today row is not fresh and its data is not given.
  await phone(u, "phoneA", [heroW(hero(3, { heroFormat: 1 }), await heroRev(u))]);
  read = await call(u, "hobbies_hero_read");
  eq([read.todayFresh, "data" in read.today], [false, false]);
  // Sent alone it must name the live hero rev: an older one is refused, the current one counts.
  eq((await phone(u, "phoneA", [todayW(t({ heroRev: 1 }), await trev())])).status, "invalid", "older heroRev");
  eq((await phone(u, "phoneA", [todayW(t({ heroRev: await heroRev(u) }), await trev())])).status, "applied");
  eq((await call(u, "hobbies_hero_read")).todayFresh, true);
  // Review A-F8: another device never writes today's row (the hero writer gate holds for it too).
  const other = await phone(u, "phoneB", [todayW(t({ heroRev: await heroRev(u) }), await trev())]);
  eq(other.status, "not_writer", JSON.stringify(other));
  // Another version, generation or save history: not fresh. Never deleted online (D600).
  // ChatGPT closeout F06: `v` or `heroGen` as text ("1") is not fresh either, and its data is withheld.
  for (const bad of [{ v: 2 }, { heroGen: gen + 1 }, { epoch: "other" }, { v: "1" }, { heroGen: String(gen) }]) {
    eq((await phone(u, "phoneA", [todayW(t({ heroRev: await heroRev(u), ...bad }), await trev())])).status, "applied");
    const rb = await call(u, "hobbies_hero_read");
    eq([rb.todayFresh, "data" in rb.today], [false, false], JSON.stringify(bad));
  }
  eq((await phone(u, "phoneA", [{ kind: "rpg", id: "hero_today", mode: "delete" }])).status, "invalid");
  // Non-atomic call whose hero is refused: today in the same call is not applied (D604).
  const before = await trev();
  const nr = await phone(u, "phoneA", [heroW(hero(4, { heroFormat: null }), await heroRev(u)), todayW(t(), before)], false);
  eq(nr.results.map((x) => x.status), ["invalid", "not_applied"], JSON.stringify(nr));
  eq(await trev(), before);
});

await check("D604 public part: text-only name and class, numbers beyond 2^53 as digits, zones only {from, zone}", async () => {
  const u = await withHero(1, { name: 7, heroClass: null, gold: 2 ** 60, summary: { level: 2 ** 60, xp: 1.5e300, gold: 3, title: "T" },
    stable: { zones: [{ from: 5, zone: "UTC", extra: "x" }, { from: -1, zone: "A" }, { from: 1.5, zone: "B" }, "bad", { from: 9, zone: 3 }] } });
  const h = (await head(u)).hero;
  const canon = (o) => JSON.stringify(o, (k, v) => (v && typeof v === "object" && !Array.isArray(v) ? Object.fromEntries(Object.entries(v).sort()) : v));
  // 2^60 as sent in JSON text ("1152921504606847000"): a whole number beyond 2^53 - 1 becomes digits; 1.5e300 doesn't fit a Long: left out.
  eq(canon(h), canon({ gold: "1152921504606847000", heroFormat: 1, summary: { gold: 3, level: "1152921504606847000", title: "T" } }));
  eq((await call(u, "hobbies_hero_read")).hero.zones, [{ from: 5, zone: "UTC" }]);
  const v = await withHero(1, { stable: { zones: [{ from: 5.5, zone: "A" }, { from: 6, zone: "" }, { from: 7, zone: "B" }] } });
  eq((await call(v, "hobbies_hero_read")).hero.zones, [{ from: 7, zone: "B" }], "fractions and empty zones left out");
  // JSON text, so the exact numbers reach the database (JavaScript would round them).
  const safe = async (j) => (await su("select public.hobbies_hero_safe($1::jsonb)::text t", [j])).rows[0].t;
  eq([await safe("9007199254740992.5"), await safe("9007199254740993"), await safe("1e400"), await safe("-9007199254740993"), await safe("true")],
     [null, '"9007199254740993"', null, '"-9007199254740993"', null]);
});

/** An open transaction as [user] (for the two-connection race tests). */
async function txn(user) {
  const c = await pool.connect();
  await c.query("begin");
  await c.query("set local role authenticated");
  await c.query("select set_config('request.jwt.claims', $1, true)", [JSON.stringify({ sub: user, role: "authenticated" })]);
  return c;
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

await check("D603 race: two bound claims at once: exactly one 'claimed', the other waits for the lock and gets 'changed'", async () => {
  const u = await withHero(1);
  const h = await head(u); const rev = await heroRev(u);
  const args = (d) => ({ p_device: d, p_expected_gen: h.heroGen, p_hero_rev: rev, p_epoch: h.epoch, p_hero_format: 1 });
  const a = await txn(u); const b = await txn(u);
  try {
    eq((await callFn(a, "hobbies_claim_hero", args("phoneB"))).status, "claimed");
    let done = false;
    const pb = callFn(b, "hobbies_claim_hero", args("phoneC")).then((r) => { done = true; return r; });
    await sleep(300);
    ok(!done, "the second claim waits for the profile lock");
    await a.query("commit");
    eq((await pb).status, "changed");
    await b.query("commit");
  } finally { a.release(); b.release(); }
  eq((await head(u)).heroWriter, "phoneB");
});

await check("D603 race: the old writer's hero write in flight, then a bound claim: the claim waits and gets 'changed'; reads see one snapshot", async () => {
  const u = await newUser();
  const h0 = await head(u);
  await phone(u, "phoneA", [heroW(hero(1, { heroFormat: 1 })), viewW({ v: VIEW_V, heroGen: h0.heroGen + 1, epoch: h0.epoch })]);
  const h = await head(u); const rev = await heroRev(u);
  const a = await txn(u); const b = await txn(u);
  try {
    // phoneA sends a newer hero (not committed yet).
    const w = await callFn(a, "hobbies_write", { p_writes: [heroW(hero(2, { heroFormat: 1 }), rev)], p_atomic: true, p_epoch: h.epoch, p_device: "phoneA", p_source: "phone", p_hero_gen: null });
    eq(w.status, "applied");
    // A reader meanwhile: the committed hero and its fresh view, from one snapshot.
    const read = await call(u, "hobbies_hero_read");
    eq([read.hero.name, read.fresh], ["Synthetic 1", true]);
    let done = false;
    const pb = callFn(b, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h.heroGen, p_hero_rev: rev, p_epoch: h.epoch, p_hero_format: 1 }).then((r) => { done = true; return r; });
    await sleep(300);
    ok(!done, "the claim waits for the writer's lock");
    await a.query("commit");
    eq((await pb).status, "changed", "the inspected hero is no longer the online one");
    await b.query("commit");
  } finally { a.release(); b.release(); }
  const after = await call(u, "hobbies_hero_read");
  eq([after.hero.name, after.fresh, (await head(u)).heroWriter], ["Synthetic 2", false, "phoneA"]);
});

// ================================================================== ChatGPT closeout (7.8): failing-first regression tests
await check("CF01 one call can't target the same row twice (hero format 3 then 1 with one base_rev; a title twice)", async () => {
  const u = await withHero(1);
  const r0 = await heroRev(u);
  const r = await phone(u, "phoneA", [heroW(hero(3, { heroFormat: 3 }), r0), heroW(hero(4, { heroFormat: 1 }), r0)]);
  eq(r.status, "conflict", JSON.stringify(r.status));
  eq((await row(u, "rpg", "hero")).data.name, "Synthetic 1", "nothing written");
  const n = await phone(u, "phoneA", [{ kind: "item", id: "81", mode: "create", data: item(81) }, { kind: "item", id: "81", mode: "create", data: item(81, { title: "Other" }) }], false);
  eq(n.results.map((x) => x.status), ["conflict", "conflict"], JSON.stringify(n));
  eq(await row(u, "item", "81"), null);
  // A title written and deleted in one call (either order) is refused; only a SESSION may be written then deleted
  // (the web Undo witness); a session delete before its write is refused.
  await phone(u, "phoneA", [{ kind: "item", id: "83", mode: "create", data: item(83, { status: "ACTIVE" }) }, { kind: "log", id: "84", mode: "create", data: { id: 84, itemId: 83, at: 1 } }]);
  const rv = Number((await row(u, "item", "83")).rev);
  for (const pair of [[{ kind: "item", id: "83", mode: "delete" }, { kind: "item", id: "83", mode: "replace", base_rev: rv, data: item(83) }],
                      [{ kind: "item", id: "83", mode: "replace", base_rev: rv, data: item(83) }, { kind: "item", id: "83", mode: "delete" }]]) {
    const d = await phone(u, "phoneA", pair, false);
    eq(d.results.map((x) => x.status), ["conflict", "conflict"], JSON.stringify(d));
  }
  eq([(await row(u, "item", "83")).deleted, (await row(u, "item", "83")).data.status], [false, "ACTIVE"]);
  const lr = Number((await row(u, "log", "84")).rev);
  eq((await phone(u, "phoneA", [{ kind: "log", id: "84", mode: "delete" }, { kind: "log", id: "84", mode: "replace", base_rev: lr, data: { id: 84, itemId: 83, at: 1 } }])).status, "conflict");
  eq((await phone(u, "phoneA", [{ kind: "log", id: "84", mode: "replace", base_rev: lr, data: { id: 84, itemId: 83, at: 1 } }, { kind: "log", id: "84", mode: "delete" }])).status, "applied");
  eq((await row(u, "log", "84")).deleted, true);
});

await check("CF02 a display row without heroRev is only taken in the same call, right after its hero; a delayed or misordered one never reads fresh", async () => {
  const u = await newUser();
  const h = await head(u); const gen = h.heroGen + 1;
  await phone(u, "phoneA", [heroW(hero(1, { heroFormat: 1 })), viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch })]);
  eq((await call(u, "hobbies_hero_read")).fresh, true, "same call, hero first");
  const r1 = await heroRev(u);
  await phone(u, "phoneA", [heroW(hero(2, { heroFormat: 1 }), r1)]);
  const vrev = async () => Number((await row(u, "rpg", "hero_view")).rev);
  for (const extra of [{}, { heroRev: null }]) {
    // A delayed view built from the OLD hero, sent alone after the newer hero, without (or with null) heroRev.
    const r = await phone(u, "phoneA", [viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch, ...extra }, await vrev())]);
    eq(r.status, "invalid", `standalone view ${JSON.stringify(extra)}: ${r.status}`);
    eq((await call(u, "hobbies_hero_read")).fresh, false);
  }
  // A view sent alone must name the CURRENT hero rev.
  eq((await phone(u, "phoneA", [viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch, heroRev: r1 }, await vrev())])).status, "invalid", "older heroRev");
  // Both input orders in one call: view before hero is refused; hero before view is taken and fresh.
  const r2 = await heroRev(u);
  eq((await phone(u, "phoneA", [viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch }, await vrev()), heroW(hero(3, { heroFormat: 1 }), r2)])).status, "invalid", "view first");
  eq((await row(u, "rpg", "hero")).data.name, "Synthetic 2");
  eq((await phone(u, "phoneA", [heroW(hero(3, { heroFormat: 1 }), r2), viewW({ v: VIEW_V, heroGen: gen, epoch: h.epoch }, await vrev())])).status, "applied", "hero first");
  eq((await call(u, "hobbies_hero_read")).fresh, true);
});

await check("CF03 staging shares the profile lock with the commit: a same-count substitution during a commit can't change what is applied; a finished replacement can't be staged again", async () => {
  const u = await withHero(3);
  const h = await head(u);
  const rid = "restore-" + randomUUID();
  await call(u, "hobbies_restore_stage", { p_restore_id: rid, p_rows: [{ kind: "rpg", id: "hero", data: hero(5, { heroFormat: 3 }) }] });
  // Slow the commit down AFTER its format check (records_archive is written next), so another connection can act.
  await su("create or replace function public.p704b_slow() returns trigger language plpgsql as $f$ begin perform pg_sleep(1.5); return null; end $f$");
  await su("create trigger p704b_slow before insert on public.records_archive for each statement execute function public.p704b_slow()");
  try {
    const commit = as(u, (c) => c.query("select public.hobbies_restore_commit(p_restore_id => $1, p_expected_rev => $2::bigint, p_expected_count => 1, p_new_epoch => $3, p_device => 'phoneA') as r",
      [rid, h.rev, "epoch-" + randomUUID()]).then((x) => x.rows[0].r));
    await sleep(400);
    // Same restore id, same count, an OLDER-format hero substituted while the commit runs.
    const sub = await call(u, "hobbies_restore_stage", { p_restore_id: rid, p_rows: [{ kind: "rpg", id: "hero", data: hero(6, { heroFormat: 1 }) }] }).catch((e) => ({ status: "error", message: e.message }));
    eq((await commit).status, "replaced");
    const online = (await row(u, "rpg", "hero")).data;
    eq([online.name, online.heroFormat], ["Synthetic 5", 3], "the validated save is what was applied");
    ok(sub.status !== "staged", `the substitution must not be staged: ${JSON.stringify(sub)}`);
  } finally {
    await su("drop trigger if exists p704b_slow on public.records_archive");
    await su("drop function if exists public.p704b_slow()");
  }
  eq((await su("select count(*)::int n from public.restore_stage where user_id = $1", [u])).rows[0].n, 0, "nothing left staged");
});

await check("CF04 claim: bindings are checked before the current-writer shortcut; a missing generation is invalid; bound epoch null means 'no save history'", async () => {
  const u = await withHero(1);
  const h = await head(u); const rev = await heroRev(u);
  eq((await call(u, "hobbies_claim_hero", { p_device: "phoneA", p_expected_gen: h.heroGen, p_hero_rev: rev - 1 })).status, "changed", "the writer with a stale rev");
  eq((await call(u, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: null })).status, "invalid", "no generation");
  // After a profile replacement the history has an epoch: a bound claim that inspected "no history" (null) is stale.
  eq((await replaceProfile(u, [{ kind: "rpg", id: "hero", data: hero(2, { heroFormat: 1 }) }])).status, "replaced");
  const h2 = await head(u); const rev2 = await heroRev(u);
  eq((await call(u, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h2.heroGen, p_hero_rev: rev2, p_epoch: null })).status, "changed", "bound, epoch null vs set");
  eq((await call(u, "hobbies_claim_hero", { p_device: "phoneB", p_expected_gen: h2.heroGen })).status, "claimed", "legacy two-argument call unchanged");
});

await check("CF05 non-atomic: a session whose title is refused or deleted in the same call is not written (no orphan)", async () => {
  const u = await newUser();
  const r = await phone(u, "phoneA", [{ kind: "item", id: "71", mode: "create", data: item(72) }, { kind: "log", id: "73", mode: "create", data: { id: 73, itemId: 71, at: 1 } }], false);
  eq(r.results.map((x) => x.status), ["invalid", "deleted"], JSON.stringify(r));
  eq(await row(u, "log", "73"), null);
  await phone(u, "phoneA", [{ kind: "item", id: "74", mode: "create", data: item(74) }]);
  const d = await phone(u, "phoneA", [{ kind: "item", id: "74", mode: "delete" }, { kind: "log", id: "75", mode: "create", data: { id: 75, itemId: 74, at: 1 } }], false);
  eq(d.results.map((x) => x.status), ["applied", "deleted"], JSON.stringify(d));
  eq(await row(u, "log", "75"), null);
  // Internal check N2b: a title create that clashes (another title owns the number online) never takes the session along.
  await phone(u, "phoneA", [{ kind: "item", id: "78", mode: "create", data: item(78, { title: "Other device" }) }]);
  const c = await phone(u, "phoneA", [{ kind: "item", id: "78", mode: "create", data: item(78, { title: "Mine" }) }, { kind: "log", id: "79", mode: "create", data: { id: 79, itemId: 78, at: 1 } }], false);
  eq(c.results.map((x) => x.status), ["conflict", "deleted"], JSON.stringify(c));
  eq(await row(u, "log", "79"), null);
  // Atomic call with a stale title (the web Undo after a +1 elsewhere): nothing is written and the session keeps its own
  // answer (not 'deleted'), so the web plans again on the newer title instead of reporting "the session changed".
  await phone(u, "phoneA", [{ kind: "item", id: "80", mode: "create", data: item(80) }, { kind: "log", id: "81", mode: "create", data: { id: 81, itemId: 80, at: 1 } }]);
  const lg = await row(u, "log", "81");
  const t = await row(u, "item", "80");
  await phone(u, "phoneA", [{ kind: "item", id: "80", mode: "replace", base_rev: +t.rev, data: item(80, { note: "elsewhere" }) }]);
  const a = await phone(u, "phoneA", [{ kind: "item", id: "80", mode: "replace", base_rev: +t.rev, data: item(80) },
    { kind: "log", id: "81", mode: "replace", base_rev: +lg.rev, data: lg.data }, { kind: "log", id: "81", mode: "delete" }], true);
  eq(a.results.map((x) => x.status === "deleted"), [false, false, false], JSON.stringify(a));
  eq(a.results[0].status, "conflict", JSON.stringify(a));
  eq([(await row(u, "log", "81")).deleted, (await row(u, "item", "80")).data.note], [false, "elsewhere"]);
});

await check("N1 a profile replacement never restores a display row (it would read as fresh over a hero it doesn't describe)", async () => {
  const u = await withHero(1);
  const h = await head(u);
  const rid = "restore-" + randomUUID();
  const st = await call(u, "hobbies_restore_stage", { p_restore_id: rid, p_rows: [{ kind: "rpg", id: "hero_view", data: { v: 1, heroGen: h.heroGen + 1, epoch: "x", name: "FAKE" } }] });
  eq(st.status, "invalid", JSON.stringify(st));
  // A row staged before this draft (or by hand): the commit refuses the whole save.
  await su("insert into public.restore_stage(user_id,restore_id,kind,id,data) values ($1,$2,'rpg','hero_view','{}'),($1,$2,'item','91',$3::jsonb)", [u, rid, JSON.stringify(item(91))]);
  const r = await as(u, (c) => c.query("select public.hobbies_restore_commit(p_restore_id => $1, p_expected_rev => $2::bigint, p_expected_count => 2, p_new_epoch => $3, p_device => 'phoneA') as r",
    [rid, h.rev, "epoch-" + randomUUID()]).then((x) => x.rows[0].r));
  eq(r.status, "invalid", JSON.stringify(r));
  eq([await row(u, "rpg", "hero_view"), await row(u, "item", "91"), (await head(u)).epoch], [null, null, h.epoch], "nothing replaced");
});

await check("CF06 merge: a merged payload with another own id or an unsafe title number is a per-row 'invalid' (no exception); a plain merge still works", async () => {
  const u = await newUser();
  await phone(u, "phoneA", [{ kind: "item", id: "76", mode: "create", data: item(76) }, { kind: "log", id: "77", mode: "create", data: { id: 77, itemId: 76, at: 1 } }]);
  const it = (await row(u, "item", "76")).data;
  const m1 = await phone(u, "phoneA", [{ kind: "item", id: "76", mode: "merge", base: it, data: { ...it, id: 99 } }], false);
  eq(m1.results[0].status, "invalid", JSON.stringify(m1));
  const m2 = await phone(u, "phoneA", [{ kind: "log", id: "77", mode: "merge", base: { itemId: 76 }, data: { itemId: "076" } }], false);
  eq(m2.results[0].status, "invalid", JSON.stringify(m2));
  const m3 = await phone(u, "phoneA", [{ kind: "item", id: "76", mode: "merge", base: it, data: { ...it, note: "ok" } }]);
  eq(m3.status, "applied");
  eq((await row(u, "item", "76")).data.id, 76);
});

await check("CF07 a direct write never changes an rpg row's id (signed-in user, service role)", async () => {
  const u = await newUser();
  await su("insert into public.records(user_id,kind,id,data) values ($1,'rpg','hero',$2::jsonb)", [u, JSON.stringify(hero(1, { heroFormat: 1 }))]);
  await as(u, (c) => c.query("update public.records set id = 'hero2' where user_id = $1 and kind = 'rpg' and id = 'hero'", [u]));
  await asService((c) => c.query("update public.records set id = 'hero3' where user_id = $1 and kind = 'rpg' and id = 'hero'", [u]));
  eq([(await row(u, "rpg", "hero"))?.data.name, await row(u, "rpg", "hero2"), await row(u, "rpg", "hero3")], ["Synthetic 1", null, null]);
});

await check("D604 wire 2: the head asks for version 2 (run twice, still 2; never lowered)", async () => {
  const h = await head(await newUser());
  eq([h.wire, h.wireMin], [2, 2]);
  await su("update public.hobbies_wire set wire = 3, wire_min = 3");
  await su(sql(WIRE2));
  const h2 = await head(await newUser());
  eq([h2.wire, h2.wireMin], [3, 3], "a later, higher version is kept");
  await su("update public.hobbies_wire set wire = 2, wire_min = 2");
});

console.log(`\n${passed} passed, ${failed} failed`);
await pool.end();
await admin.query(`drop database if exists ${DB}`);
await admin.end();
process.exit(failed ? 1 : 0);

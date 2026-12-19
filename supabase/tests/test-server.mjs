// B04b emulator check: an ISOLATED online profile for Hobbies Test. A throwaway PostgreSQL database with the real
// migrations and one made-up user, behind a small HTTP stand-in for PostgREST (only what the phone uses: reading
// "records" by change number and calling the hobbies_* database functions, as the signed-in user, with row security).
// It never talks to the live project: it creates its own database on a local/CI throwaway server and listens on
// this machine only. The emulator reaches it at http://10.0.2.2:<port>.
//
//   PGHOST/PGPORT/PGUSER/PGPASSWORD   a throwaway server (CI: the postgres:16 service container of smoke.yml)
//   node supabase/tests/test-server.mjs <port> <token-file>
//
// Control (from the test script on the same machine, never from the phone; the phone's requests need its token):
//   POST /__control/offline?on=1|0     every phone request answers 503 (no connection) while on
//   GET  /__control/state              counts, the epoch, the hero writer and the hero's seed exactly as stored
//   POST /__control/web_edit?id=N      the web version renames title N (a merge of one field), like a real edit
//   POST /__control/web_hero           the web version tries to write the hero (must be refused: not the writer)
//   POST /__control/elsewhere          another device replaces the online profile (new epoch) with a copy of it
//   POST /__control/p406_alias?id=N    P4-06: an OLD row "0N" (an alias of title N, as written before the P4-06 server check)
//   POST /__control/web_rows?item=N  P4-06: the web adds a title and a session for title N with new web numbers (2^52 +)
//   POST /__control/wire?min=N         P4-06: the online profile asks for wire version N or newer (D129)
import pg from "pg";
import http from "node:http";
import { randomBytes } from "node:crypto";
import { readFileSync, readdirSync, writeFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { readBody } from "./http-body.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const port = +(process.argv[2] ?? 54400);
const tokenFile = process.argv[3] ?? join(here, "test-server-token.txt");
const DB = "hobbies_b04b_emulator";
const base = { host: process.env.PGHOST ?? "localhost", port: +(process.env.PGPORT ?? 5432), user: process.env.PGUSER ?? "postgres", password: process.env.PGPASSWORD };
if (/supabase\.(co|com)/.test(String(base.host))) throw new Error("Refusing: this is for a throwaway database only");
const U = "44444444-4444-4444-8444-444444444444";
const TOKEN = "test-" + randomBytes(16).toString("hex");

const admin = new pg.Client({ ...base, database: "postgres" });
await admin.connect();
await admin.query(`drop database if exists ${DB}`);
await admin.query(`create database ${DB}`);
await admin.end();
const pool = new pg.Pool({ ...base, database: DB, max: 6 });
const su = (q, p) => pool.query(q, p);
await su(readFileSync(join(root, "tests/supabase-shim.sql"), "utf8"));
for (const f of readdirSync(join(root, "migrations")).filter((f) => f.endsWith(".sql")).sort()) await su(readFileSync(join(root, "migrations", f), "utf8"));
await su("insert into auth.users(id, email) values ($1, 'emulator@test.invalid')", [U]);
writeFileSync(tokenFile, TOKEN);

const TYPES = { p_writes: "jsonb", p_rows: "jsonb", p_atomic: "boolean", p_expected_rev: "bigint", p_expected_gen: "integer", p_hero_gen: "integer", p_expected_count: "integer", p_user: "uuid",
  // P7-04c: the bound writer claim's arguments (P7-04b D603).
  p_hero_rev: "bigint", p_hero_format: "integer" };
async function as(role, claims, fn) {
  const c = await pool.connect();
  try {
    await c.query("begin"); await c.query(`set local role ${role}`);
    await c.query("select set_config('request.jwt.claims', $1, true)", [JSON.stringify(claims)]);
    const r = await fn(c); await c.query("commit"); return r;
  } catch (e) { await c.query("rollback").catch(() => {}); throw e; } finally { c.release(); }
}
const asUser = (fn) => as("authenticated", { sub: U, role: "authenticated" }, fn);
const asService = (fn) => as("service_role", { role: "service_role" }, fn);
/**
 * Calls a database function with the request body passed to PostgreSQL as text: JavaScript never parses the values,
 * so a 64-bit number (the hero's seed) arrives digit for digit. The answer comes back as text for the same reason.
 */
async function rpc(runner, fn, bodyText) {
  if (!/^hobbies_[a-z_]+$/.test(fn)) throw Object.assign(new Error("not found"), { code: 404 });
  const names = Object.keys(JSON.parse(bodyText || "{}")).filter((n) => /^p_[a-z_]+$/.test(n));
  const arg = (n) => (TYPES[n] === "jsonb" ? `($1::jsonb)->'${n}'` : `(($1::jsonb)->>'${n}')::${TYPES[n] ?? "text"}`);
  const sql = `select public.${fn}(${names.map((n) => `${n} => ${arg(n)}`).join(", ")})::text as r from (select $1::jsonb as body) _`;
  const r = await runner((c) => c.query(sql, [bodyText || "{}"]));
  return r.rows[0].r;
}
const sendRaw = (res, status, text) => { res.writeHead(status, { "content-type": "application/json" }); res.end(text); };

let offline = false;
let requests = 0;
// B22: joined as bytes before decoding (see http-body.mjs); decoding chunk by chunk broke split characters.
const body = readBody;
const send = (res, status, obj) => { res.writeHead(status, { "content-type": "application/json" }); res.end(typeof obj === "string" ? obj : JSON.stringify(obj)); };

async function control(path, q, res) {
  if (path === "offline") { offline = q.get("on") === "1"; return send(res, 200, { offline }); }
  if (path === "state") {
    const n = (await su("select kind, count(*)::int n, count(*) filter (where deleted)::int del from public.records where user_id = $1 group by kind", [U])).rows;
    const head = (await su("select epoch, hero_writer, hero_gen, rev from public.sync_heads where user_id = $1", [U])).rows[0] ?? {};
    const hero = (await su("select data::text t from public.records where user_id = $1 and kind = 'rpg' and id = 'hero' and not deleted", [U])).rows[0]?.t ?? null;
    const ops = (await su("select count(*)::int n from public.sync_ops where user_id = $1", [U]).catch(() => ({ rows: [{ n: -1 }] }))).rows[0].n;
    const titles = (await su("select data->>'title' t from public.records where user_id = $1 and kind = 'item' and not deleted order by id", [U])).rows.map((r) => r.t);
    return send(res, 200, { kinds: n, ops, epoch: head.epoch ?? null, heroWriter: head.hero_writer ?? null, heroGen: head.hero_gen ?? 0, rev: +(head.rev ?? 0),
      heroSeed: hero ? (/"seed"\s*:\s*(-?\d+)/.exec(hero)?.[1] ?? null) : null, titles, requests });
  }
  if (path === "web_edit") {
    const id = q.get("id");
    const row = (await su("select data, rev from public.records where user_id = $1 and kind = 'item' and id = $2 and not deleted", [U, id])).rows[0];
    if (!row) return send(res, 404, { status: "missing" });
    const title = q.get("title") ?? "Renamed on the web";
    const r = await rpc(asService, "hobbies_write", JSON.stringify({ p_writes: [{ kind: "item", id, mode: "merge", base_rev: +row.rev, base: row.data, data: { ...row.data, title } }],
      p_atomic: true, p_device: "web-test", p_source: "web", p_user: U,
      p_epoch: (await su("select epoch from public.sync_heads where user_id = $1", [U])).rows[0]?.epoch ?? null }));
    return sendRaw(res, 200, r);
  }
  if (path === "web_hero") {
    const row = (await su("select data, rev from public.records where user_id = $1 and kind = 'rpg' and id = 'hero'", [U])).rows[0];
    const r = await rpc(asService, "hobbies_write", JSON.stringify({ p_writes: [{ kind: "rpg", id: "hero", mode: "replace", base_rev: +(row?.rev ?? 0), data: { heroClass: "MONK", gold: 999999 } }],
      p_atomic: true, p_device: "web-test", p_source: "web", p_user: U,
      p_epoch: (await su("select epoch from public.sync_heads where user_id = $1", [U])).rows[0]?.epoch ?? null }));
    return sendRaw(res, 200, r);
  }
  if (path === "elsewhere") {
    // Another phone restores a backup and replaces the online profile: same rows, a new epoch.
    const rows = (await su("select id from public.records where user_id = $1 and not deleted and kind <> 'status'", [U])).rows;
    const h = (await su("select rev from public.sync_heads where user_id = $1", [U])).rows[0];
    const rid = "elsewhere-" + Date.now();
    // (Copied as text: the hero's 64-bit seed must not pass through JavaScript numbers.)
    await asService((c) => c.query(`select public.hobbies_restore_stage(p_restore_id => $1, p_rows => (select coalesce(jsonb_agg(jsonb_build_object('kind', kind, 'id', id, 'data', data)), '[]'::jsonb)
      from public.records where user_id = $2 and not deleted and kind <> 'status'), p_user => $2::uuid)`, [rid, U]));
    const r = await rpc(asService, "hobbies_restore_commit", JSON.stringify({ p_restore_id: rid, p_expected_rev: +(h?.rev ?? 0), p_expected_count: rows.length, p_new_epoch: "epoch-elsewhere-" + Date.now(), p_device: "phone-other", p_user: U }));
    return sendRaw(res, 200, r);
  }
  if (path === "p406_alias") {
    // Written with only the P4-06 check trigger off, exactly as an old web row could have been before the check existed.
    const id = q.get("id");
    if (!/^[0-9]{1,15}$/.test(id ?? "")) return send(res, 400, { status: "bad id" });
    const row = (await su("select data from public.records where user_id = $1 and kind = 'item' and id = $2 and not deleted", [U, id])).rows[0];
    if (!row) return send(res, 404, { status: "missing" });
    await su("alter table public.records disable trigger records_check_ids");
    try {
      await su("insert into public.records(user_id, kind, id, data, deleted, updated_by) values ($1, 'item', $2, $3::jsonb, false, 'web')",
        [U, "0" + id, JSON.stringify({ ...row.data, title: "Alias row (P4-06 test)" })]);
    } finally { await su("alter table public.records enable trigger records_check_ids"); }
    return send(res, 200, { status: "ok", id: "0" + id });
  }
  if (path === "web_rows") {
    const item = q.get("item");
    if (!/^[0-9]{1,15}$/.test(item ?? "")) return send(res, 400, { status: "bad item" });
    const base = 4503599627370496 + 777; // 2^52 + 777: the new web band (exact in JavaScript)
    const epoch = (await su("select epoch from public.sync_heads where user_id = $1", [U])).rows[0]?.epoch ?? null;
    const it = { id: base, title: "Added on the web (P4-06 test)", type: "MANGA", moment: "QUICK", status: "ON_HOLD", shelf: "SOMEDAY", queueOrder: 0,
      chapter: 0, totalChapters: null, minutesLeft: null, totalMinutes: null, hoursPlayed: 0, percent: 0, season: 1, episode: 0, seasonEpisodes: null,
      episodeMinutes: null, addedAt: Date.now(), startedAt: null, finishedAt: null, lastActivityAt: null, rating: null, note: null };
    const lg = { id: base + 1, itemId: +item, moment: "QUICK", type: "MANGA", at: Date.now() - 3600000, minutes: 1, units: 0, kind: "TIMER" };
    const r = await rpc(asService, "hobbies_write", JSON.stringify({ p_writes: [{ kind: "item", id: String(base), mode: "create", data: it },
      { kind: "log", id: String(base + 1), mode: "create", data: lg }], p_atomic: true, p_device: "web-test", p_source: "web", p_user: U, p_epoch: epoch }));
    return sendRaw(res, 200, r);
  }
  if (path === "wire") {
    const min = Number(q.get("min") ?? "1");
    if (!Number.isInteger(min) || min < 1) return send(res, 400, { status: "bad min" });
    await su("update public.hobbies_wire set wire = greatest(1, $1::int), wire_min = $1::int", [min]);
    return send(res, 200, { status: "ok", wireMin: min });
  }
  return send(res, 404, { status: "unknown control" });
}

const server = http.createServer(async (req, res) => {
  try {
    const u = new URL(req.url, "http://x");
    if (u.pathname.startsWith("/__control/")) {
      // Only from this machine (the test script), never through the emulator's address.
      const from = req.socket.remoteAddress ?? "";
      if (!/^(::1|127\.0\.0\.1|::ffff:127\.0\.0\.1)$/.test(from)) return send(res, 403, { status: "forbidden" });
      return await control(u.pathname.slice("/__control/".length), u.searchParams, res);
    }
    requests++;
    if (req.headers.authorization !== `Bearer ${TOKEN}`) return send(res, 401, { message: "JWT invalid" });
    if (offline) return send(res, 503, { message: "test: offline" });
    const path = u.pathname.replace(/^\/rest\/v1\//, "");
    if (path.startsWith("rpc/") && req.method === "POST") {
      try { return sendRaw(res, 200, await rpc(asUser, path.slice(4), await body(req))); } catch (e) {
        // P7-04c: like PostgREST (PGRST202), a function that doesn't exist with these argument names answers 404
        // (PostgreSQL undefined_function 42883); the phone then falls back to the B04b claim.
        return send(res, e.code === 404 || e.code === "42883" ? 404 : 400, { message: e.message });
      }
    }
    if (path === "records" && req.method === "GET") {
      const where = []; const vals = []; let order = "rev"; let limit = 1000;
      for (const [k, v] of u.searchParams) {
        if (k === "select") continue;
        if (k === "order") { if (v === "rev.asc") order = "rev"; continue; }
        if (k === "limit") { limit = Math.max(1, Math.min(1000, +v || 1000)); continue; }
        if (!/^(kind|id|rev|deleted)$/.test(k)) continue;
        const m = /^(eq|gt|is)\.(.*)$/.exec(v); if (!m) continue;
        if (m[1] === "is") where.push(`${k} is ${m[2] === "false" ? "false" : "true"}`);
        else { vals.push(m[2]); where.push(k === "rev" ? `rev ${m[1] === "gt" ? ">" : "="} $${vals.length}::bigint` : `${k}::text = $${vals.length}`); }
      }
      // Built by PostgreSQL as JSON text (no JavaScript numbers in between, see [rpc]).
      const r = await asUser((c) => c.query(`select coalesce(json_agg(json_build_object('kind', kind, 'id', id, 'data', data, 'deleted', deleted, 'rev', rev, 'updated_by', updated_by) order by rev), '[]')::text t
        from (select * from public.records ${where.length ? "where " + where.join(" and ") : ""} order by ${order} limit ${limit}) x`, vals));
      return sendRaw(res, 200, r.rows[0].t);
    }
    return send(res, 404, { message: "not found" });
  } catch (e) {
    send(res, 500, { message: String(e.message ?? e) });
  }
});
server.listen(port, "0.0.0.0", () => console.log(`B04b test server on port ${port} (isolated database ${DB})`));

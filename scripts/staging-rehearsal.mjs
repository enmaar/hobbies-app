// P7-04b AC13-AC15 (D280): the HOSTED staging rehearsal, step by step, over HTTPS with REAL Supabase sign-ins (GoTrue
// JWTs), the real PostgREST API and the real hosted grants and row-level security. SYNTHETIC DATA ONLY.
//
//   node scripts/staging-rehearsal.mjs users <env-file>   print SQL that makes the two made-up test users (run it on staging)
//   node scripts/staging-rehearsal.mjs <phase> <env-file> run the checks of one release step:
//     base    after the live migrations (supabase/migrations/, release order L2.1-L2.2): old wire-1 phone shapes
//     guards  after deploy-later/20261217120000_p704b_hero_guards.sql (L2.3): B45-T03 cases + D600-D604
//     probe   after the staging-probe Edge Function is deployed (connector shape: service role + p_user, from the server)
//     wire2   after deploy-later/20261217120100_p704b_wire2.sql (L4b)
//     strict  after deploy-later/20261201130000_b04b_strict.sql (L6)
//
// <env-file> (mode 600, OUTSIDE the repository, never committed or printed) holds:
//   STAGING_URL=https://<staging ref>.supabase.co   STAGING_ANON=<publishable/anon key>   STAGING_PW_A=…   STAGING_PW_B=…
// The run REFUSES the live project (its ref from cloud.properties) and anything that isn't https://<ref>.supabase.co or a
// local stack (127.0.0.1, for trying the script out). It never needs a service key: users are made by SQL on staging.
// Each check prints `STAGING ok|FAIL <name>`; the exit code is the number of failures (0 = all passed).
import { readFileSync } from "node:fs";
import { randomUUID, createHash } from "node:crypto";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const [phase, envPath] = process.argv.slice(2);
if (!phase || !envPath) { console.error("usage: staging-rehearsal.mjs users|base|guards|probe|wire2|strict <env-file>"); process.exit(2); }
const env = Object.fromEntries(readFileSync(envPath, "utf8").split("\n").filter((l) => l.includes("=")).map((l) => [l.slice(0, l.indexOf("=")), l.slice(l.indexOf("=") + 1).trim()]));
const URL_ = (env.STAGING_URL ?? "").replace(/\/+$/, "");
const live = /supabase\.co/.test(readFileSync(join(root, "cloud.properties"), "utf8")) ? readFileSync(join(root, "cloud.properties"), "utf8").match(/https:\/\/([a-z0-9]+)\.supabase\.co/)?.[1] : null;
const host = (() => { try { return new URL(URL_).host; } catch { return ""; } })();
if (!live) { console.error("Refusing: can't read the live project ref to keep away from it"); process.exit(2); }
if (host.startsWith(live) || URL_.includes(live)) { console.error("Refusing: that is the LIVE project (rule 8). Staging only."); process.exit(2); }
if (!/^https:\/\/[a-z0-9]{20}\.supabase\.co$/.test(URL_) && !/^http:\/\/127\.0\.0\.1:\d+$/.test(URL_)) { console.error("Refusing: not a staging project URL"); process.exit(2); }

const A = { email: "staging-a@hobbies-staging.invalid", pw: env.STAGING_PW_A };
const B = { email: "staging-b@hobbies-staging.invalid", pw: env.STAGING_PW_B };

if (phase === "users") {
  // Made-up users with confirmed e-mail and a password (no mail is ever sent). Same columns GoTrue writes itself.
  for (const u of [A, B]) {
    if (!u.pw || u.pw.length < 20) { console.error("STAGING_PW_A/B missing or short"); process.exit(2); }
    const id = randomUUID();
    console.log(`insert into auth.users (instance_id, id, aud, role, email, encrypted_password, email_confirmed_at, raw_app_meta_data, raw_user_meta_data, created_at, updated_at, confirmation_token, recovery_token, email_change, email_change_token_new)
 values ('00000000-0000-0000-0000-000000000000', '${id}', 'authenticated', 'authenticated', '${u.email}', extensions.crypt('${u.pw}', extensions.gen_salt('bf')), now(), '{"provider":"email","providers":["email"]}', '{}', now(), now(), '', '', '', '');
insert into auth.identities (id, user_id, provider_id, identity_data, provider, created_at, updated_at, last_sign_in_at)
 values (gen_random_uuid(), '${id}', '${id}', jsonb_build_object('sub', '${id}', 'email', '${u.email}', 'email_verified', true), 'email', now(), now(), now());`);
  }
  process.exit(0);
}

let passed = 0, failed = 0;
async function check(name, fn) {
  try { await fn(); passed++; console.log(`STAGING ok   ${name}`); }
  catch (e) { failed++; console.log(`STAGING FAIL ${name}\n  ${String(e.message).slice(0, 600)}`); }
}
function eq(a, b, msg) { if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error(`${msg ?? "not equal"}: ${JSON.stringify(a)} !== ${JSON.stringify(b)}`); }
function ok(c, msg) { if (!c) throw new Error(msg ?? "expected true"); }

async function http(path, { method = "GET", token, body, raw = false, headers = {} } = {}) {
  const r = await fetch(URL_ + path, { method, headers: { apikey: env.STAGING_ANON, ...(token ? { Authorization: `Bearer ${token}` } : {}), ...(body !== undefined ? { "Content-Type": "application/json" } : {}), ...headers }, body: body === undefined ? undefined : (typeof body === "string" ? body : JSON.stringify(body)) });
  const text = await r.text();
  let json = null; try { json = JSON.parse(text); } catch { /* not JSON */ }
  return { status: r.status, text, json };
}
async function signIn(u) {
  const r = await http("/auth/v1/token?grant_type=password", { method: "POST", body: { email: u.email, password: u.pw } });
  ok(r.status === 200 && r.json?.access_token, `sign-in ${u.email}: ${r.status}`);
  const claims = JSON.parse(Buffer.from(r.json.access_token.split(".")[1], "base64url").toString());
  return { token: r.json.access_token, id: claims.sub, claims };
}
const rpc = (t, fn, args = {}) => http(`/rest/v1/rpc/${fn}`, { method: "POST", token: t, body: args });
const rows = async (t, q) => (await http(`/rest/v1/records?${q}`, { token: t })).json;
const head = async (t) => (await rpc(t, "hobbies_head")).json;
function item(id, p = {}) { return { id, title: `Staging title ${id}`, type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 0, chapter: 1, ...p }; }
// A made-up hero. The seed is beyond 2^53 on purpose (R4): it must come back as the same digits, never rounded.
const SEED = "9007199254740993";
function heroJson(n, fmt) {
  const f = fmt === undefined ? "" : `"heroFormat":${fmt},`;
  return `{${f}"heroClass":"MONK","name":"Synthetic ${n}","seed":${SEED},"gold":${100 + n},"claimed":["quest:${n}"],"summary":{"class":"Monk","level":${3 + n},"xp":10,"gold":${100 + n},"title":"T"}}`;
}
async function write(t, device, writes, extra = {}) {
  const h = await head(t);
  // Raw JSON text so the 64-bit seed reaches the server as written (the phone's own JSON, never a JS number).
  const body = `{"p_writes":[${writes.join(",")}],"p_atomic":${extra.atomic ?? true},"p_epoch":${JSON.stringify(h.epoch ?? null)},"p_device":${JSON.stringify(device)},"p_source":"phone"${extra.op ? `,"p_op_id":"${extra.op}","p_op_hash":"${extra.hash}"` : ""}}`;
  return (await http("/rest/v1/rpc/hobbies_write", { method: "POST", token: t, body })).json;
}
const W = (kind, id, mode, baseRev, dataJson) => `{"kind":"${kind}","id":"${id}","mode":"${mode}","base_rev":${baseRev ?? "null"}${dataJson ? `,"data":${dataJson}` : ""}}`;
const rev = async (t, kind, id) => { const r = await rows(t, `select=rev&kind=eq.${kind}&id=eq.${id}`); return r?.[0] ? Number(r[0].rev) : null; };
const tag = randomUUID().slice(0, 8);

const a = await signIn(A), b = await signIn(B);

if (phase === "base") {
  await check("real sign-in: both made-up users get a real GoTrue JWT (role authenticated, own sub)", async () => {
    eq([a.claims.role, b.claims.role], ["authenticated", "authenticated"]); ok(a.id !== b.id);
  });
  await check("anon (no sign-in) can't call hobbies_head or read records", async () => {
    const h = await rpc(null, "hobbies_head");
    ok(h.status === 401 || h.status === 403 || /42501|Not signed in/.test(h.text), `head as anon: ${h.status} ${h.text.slice(0, 120)}`);
    const r = await http("/rest/v1/records?select=id", {});
    ok(r.status >= 400 || (Array.isArray(r.json) && r.json.length === 0), `records as anon: ${r.status}`);
  });
  await check("wire 1 before the drafts (L2.2 check: head answers wire 1 / wireMin 1)", async () => {
    const h = await head(a.token); eq([h.wire, h.wireMin], [1, 1], JSON.stringify(h));
  });
  await check("old phone (1.0.77 shape): a DIRECT table write still works before the strict step", async () => {
    const r = await http("/rest/v1/records", { method: "POST", token: a.token, headers: { Prefer: "resolution=merge-duplicates,return=minimal" }, body: [{ kind: "item", id: "9001", data: item(9001), updated_by: "old-phone" }] });
    ok(r.status === 201 || r.status === 204 || r.status === 200, `direct upsert: ${r.status} ${r.text.slice(0, 200)}`);
    eq((await rows(a.token, "select=id&kind=eq.item&id=eq.9001")).length, 1);
  });
  await check("new phone: hobbies_write creates a title and the first hero (format key absent = 1); applied", async () => {
    const r = await write(a.token, "phoneA", [W("item", "9002", "replace", null, JSON.stringify(item(9002))), W("rpg", "hero", "replace", null, heroJson(1))]);
    eq(r.status, "applied", JSON.stringify(r));
  });
  await check("no cross-profile access: B sees none of A's rows, can't name A's profile, can't write into it", async () => {
    eq((await rows(b.token, "select=id")).length, 0, "B reads A's rows");
    const h = await rpc(b.token, "hobbies_head", { p_user: a.id });
    ok(h.status >= 400 && /42501|not your profile/i.test(h.text), `B heads A: ${h.status} ${h.text.slice(0, 120)}`);
    const d = await http("/rest/v1/records", { method: "POST", token: b.token, headers: { Prefer: "return=minimal" }, body: [{ user_id: a.id, kind: "item", id: "9100", data: item(9100) }] });
    ok(d.status >= 400, `B writes into A: ${d.status}`);
    const u = await http(`/rest/v1/records?user_id=eq.${a.id}`, { method: "PATCH", token: b.token, headers: { Prefer: "return=representation" }, body: { deleted: true } });
    ok(u.status >= 400 || (Array.isArray(u.json) && u.json.length === 0), `B patches A: ${u.status} ${u.text.slice(0, 120)}`);
    eq((await rows(a.token, "select=id&deleted=eq.false&kind=eq.item")).length >= 2, true, "A's titles still there");
  });
}

if (phase === "guards") {
  await check("concurrency: two edits of one title at once from the same base: exactly one applied, the other a conflict", async () => {
    const base = await rev(a.token, "item", "9002");
    const [x, y] = await Promise.all(["x", "y"].map((s) => write(a.token, "phoneA", [W("item", "9002", "replace", base, JSON.stringify(item(9002, { chapter: s === "x" ? 2 : 3 })))])));
    const st = [x.status, y.status].sort();
    ok(st.includes("applied") && !(x.status === "applied" && y.status === "applied"), `statuses ${JSON.stringify([x, y]).slice(0, 400)}`);
  });
  await check("lost connection: the same operation sent again (same op id) is a 'duplicate', nothing written twice", async () => {
    const base = await rev(a.token, "item", "9002");
    const op = `staging-${tag}`, w = [W("item", "9002", "replace", base, JSON.stringify(item(9002, { chapter: 7 })))];
    const hash = createHash("sha256").update(w.join()).digest("hex");
    const first = await write(a.token, "phoneA", w, { op, hash });
    eq(first.status, "applied", JSON.stringify(first));
    const r1 = await rev(a.token, "item", "9002");
    const again = await write(a.token, "phoneA", w, { op, hash });
    eq(again.status, "duplicate", JSON.stringify(again));
    eq(await rev(a.token, "item", "9002"), r1, "rev moved on the retry");
  });
  await check("conflict: an edit from an old base after a newer change is refused (nothing written)", async () => {
    const old = await rev(a.token, "item", "9002");
    eq((await write(a.token, "phoneA", [W("item", "9002", "replace", old, JSON.stringify(item(9002, { chapter: 8 })))])).status, "applied");
    const r = await write(a.token, "phoneA", [W("item", "9002", "replace", old, JSON.stringify(item(9002, { chapter: 99 })))]);
    ok(r.status !== "applied", JSON.stringify(r));
    eq((await rows(a.token, "select=data&kind=eq.item&id=eq.9002"))[0].data.chapter, 8);
  });
  await check("remote delete: a title deleted elsewhere stays deleted against a stale edit; the hero can't be deleted (D600)", async () => {
    eq((await write(a.token, "phoneA", [W("item", "9003", "replace", null, JSON.stringify(item(9003)))])).status, "applied");
    const r0 = await rev(a.token, "item", "9003");
    eq((await write(a.token, "web", [W("item", "9003", "delete", r0)])).status, "applied");
    const stale = await write(a.token, "phoneA", [W("item", "9003", "replace", r0, JSON.stringify(item(9003, { chapter: 5 })))]);
    ok(stale.status !== "applied", JSON.stringify(stale));
    eq((await rows(a.token, "select=deleted&kind=eq.item&id=eq.9003"))[0].deleted, true);
    const hd = await write(a.token, "phoneA", [W("rpg", "hero", "delete", await rev(a.token, "rpg", "hero"))]);
    ok(hd.status !== "applied" && /invalid/.test(JSON.stringify(hd)), JSON.stringify(hd));
    const direct = await http("/rest/v1/records?kind=eq.rpg&id=eq.hero", { method: "PATCH", token: a.token, headers: { Prefer: "return=minimal" }, body: { deleted: true } });
    ok(direct.status < 500, `direct delete answered ${direct.status}`);
    eq((await rows(a.token, "select=deleted&kind=eq.rpg&id=eq.hero"))[0].deleted, false, "hero deleted by a direct write");
  });
  await check("stale backup / older app: a hero of an OLDER format never replaces a newer one (D602); the same format does", async () => {
    eq((await write(a.token, "phoneA", [W("rpg", "hero", "replace", await rev(a.token, "rpg", "hero"), heroJson(2, 2))])).status, "applied");
    const older = await write(a.token, "phoneA", [W("rpg", "hero", "replace", await rev(a.token, "rpg", "hero"), heroJson(3, 1))]);
    ok(older.status !== "applied", JSON.stringify(older));
    const bad = await write(a.token, "phoneA", [W("rpg", "hero", "replace", await rev(a.token, "rpg", "hero"), heroJson(3, '"x"'))]);
    ok(bad.status !== "applied", JSON.stringify(bad));
    eq((await write(a.token, "phoneA", [W("rpg", "hero", "replace", await rev(a.token, "rpg", "hero"), heroJson(4, 2))])).status, "applied");
  });
  await check("old save history (epoch) is answered 'epoch', nothing written", async () => {
    const body = `{"p_writes":[${W("item", "9004", "replace", null, JSON.stringify(item(9004)))}],"p_epoch":"old-epoch-${tag}","p_device":"phoneA","p_source":"phone"}`;
    const h = await head(a.token);
    const r = (await http("/rest/v1/rpc/hobbies_write", { method: "POST", token: a.token, body })).json;
    eq(r.status, "epoch", JSON.stringify(r));
    eq(await rev(a.token, "item", "9004"), null, "written despite the old epoch");
    eq((await head(a.token)).epoch, h.epoch, "epoch changed");
  });
  await check("another phone isn't the hero writer: its hero write is 'not_writer' (handover stays the claim's job)", async () => {
    const r = await write(a.token, "phoneB", [W("rpg", "hero", "replace", await rev(a.token, "rpg", "hero"), heroJson(5, 2))]);
    ok(/not_writer/.test(JSON.stringify(r)), JSON.stringify(r));
  });
  await check("hero read-back over HTTPS: the 64-bit seed comes back as the same digits (R4); head shows the allow-list only (D604)", async () => {
    const r = await http("/rest/v1/records?select=data&kind=eq.rpg&id=eq.hero", { token: a.token });
    ok(r.text.includes(`"seed": ${SEED}`) || r.text.includes(`"seed":${SEED}`), `seed not exact: ${r.text.slice(0, 200)}`);
    const h = await head(a.token);
    ok(h.hero && !("seed" in h.hero) && !("claimed" in h.hero), JSON.stringify(h.hero));
  });
  await check("hobbies_hero_read: own profile only (B gets its own empty answer, never A's hero); anon refused", async () => {
    const ra = (await rpc(a.token, "hobbies_hero_read")).json;
    ok(ra && ra.hero, JSON.stringify(ra).slice(0, 200));
    const rb = (await rpc(b.token, "hobbies_hero_read")).json;
    ok(!rb?.hero, JSON.stringify(rb).slice(0, 200));
    const x = await rpc(b.token, "hobbies_hero_read", { p_user: a.id });
    ok(x.status >= 400, `B reads A's hero: ${x.status}`);
    ok((await rpc(null, "hobbies_hero_read")).status >= 400, "anon read");
  });
}

if (phase === "probe") {
  // The connector shape (service role + p_user) runs inside the staging-probe Edge Function: the service key never leaves the server.
  await check("connector shape (service role + p_user, source claude): writes for A only, reads A's head; refuses without a user", async () => {
    const r = await http("/functions/v1/staging-probe", { method: "POST", token: a.token, body: { user: a.id } });
    ok(r.status === 200, `probe: ${r.status} ${r.text.slice(0, 300)}`);
    eq(r.json.write?.status, "applied", JSON.stringify(r.json));
    eq(r.json.noUser, "refused", JSON.stringify(r.json));
    ok(r.json.head?.items >= 2, JSON.stringify(r.json.head));
    eq((await rows(b.token, "select=id")).length, 0, "B sees the connector's write");
  });
}

if (phase === "wire2") {
  await check("L4b: head asks for wire 2 / wireMin 2; phone writes still apply (WIRE 2 clients keep writing)", async () => {
    const h = await head(a.token); eq([h.wire, h.wireMin], [2, 2], JSON.stringify(h));
    eq((await write(a.token, "phoneA", [W("item", "9005", "replace", null, JSON.stringify(item(9005)))])).status, "applied");
  });
}

if (phase === "strict") {
  await check("L6 strict: a direct table write is refused (42501); hobbies_write still applies; reads still work", async () => {
    const d = await http("/rest/v1/records", { method: "POST", token: a.token, headers: { Prefer: "return=minimal" }, body: [{ kind: "item", id: "9006", data: item(9006) }] });
    ok(d.status === 401 || d.status === 403 || /42501/.test(d.text), `direct write after strict: ${d.status} ${d.text.slice(0, 160)}`);
    eq((await write(a.token, "phoneA", [W("item", "9007", "replace", null, JSON.stringify(item(9007)))])).status, "applied");
    ok((await rows(a.token, "select=id&kind=eq.item")).length >= 4);
  });
  await check("L6 strict: a new current pick moves the old one to Up next: still exactly one current pick per moment", async () => {
    eq((await write(a.token, "phoneA", [W("item", "9008", "replace", null, JSON.stringify(item(9008, { status: "ACTIVE", moment: "CAR" })))])).status, "applied");
    const two = await write(a.token, "phoneA", [W("item", "9009", "replace", null, JSON.stringify(item(9009, { status: "ACTIVE", moment: "CAR" })))]);
    eq(two.status, "applied", JSON.stringify(two));
    ok(two.results.some((x) => x.id === "9008" && x.status === "demoted"), "the old pick wasn't moved to Up next");
    eq((await rows(a.token, "select=id&kind=eq.item&deleted=eq.false&data->>status=eq.ACTIVE&data->>moment=eq.CAR")).length, 1);
  });
  await check("after every step the hero still reads back exactly (seed digits, format 2, own profile only)", async () => {
    const r = await http("/rest/v1/records?select=data&kind=eq.rpg&id=eq.hero", { token: a.token });
    ok(r.text.includes(SEED) && /"heroFormat": ?2/.test(r.text), r.text.slice(0, 200));
    eq((await rows(b.token, "select=id")).length, 0);
  });
}

console.log(`\nSTAGING ${phase}: ${passed} passed, ${failed} failed`);
process.exit(failed);

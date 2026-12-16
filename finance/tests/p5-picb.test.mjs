// P5-PICb1 (D525, plan master-kit/reports/P5-PICb_plan.md §5): the exchange-rate refresh (INTENT_FX), the ECB rate,
// the gone flag, the route-driven paid adapter (against a FAKE fetch: no key, no network, no money), bucket-write
// safety and the transparent-figure check, on a disposable journal. Runs under Node and Deno.
import { createHash, generateKeyPairSync, createSign, randomBytes } from "node:crypto";
import { Buffer } from "node:buffer";
import { deflateSync } from "node:zlib";
import { freshJournal, test, run, eq, ok, rejects, approve } from "./harness.mjs";
import { upgrade, contractProblems } from "../upgrade.mjs";
import { exportRows, verifyExport, compareWithLive, rebuild, canon } from "../verify.mjs";
import { logicalKey, loadRoutes, productMock, runBatch, checkRoutes } from "../product.mjs";
import { handle, canonical, REAL_APP } from "../app-gateway.mjs";
import { Gateway, FailClosed } from "../gateway.mjs";
import { openaiImages, costFromUsage, requestProblem, paidAppAllowed, APP_ACCOUNT } from "../openai-images.mjs";
import { ecbUsdRate, cachedEcbRate } from "../fx.mjs";
import { approveRehearsal, rehearse, rehearsalJob, cornersClear, earlierRun, ROUTE_ID as REH_ROUTE, SOURCE as REH_SOURCE } from "../lab-p5-picb.mjs";
import { decodePng, cutoutProblem } from "../png.mjs";

const ROUTES = loadRoutes();
const HISTORY = "h" + "0123456789abcdef01234567";
const OWNER = "00000000-0000-4000-8000-000000000002";
const TOKEN = "eyJ" + "c".repeat(60);
const KEY = "sk-test-" + "x".repeat(40);
const runId = (globalThis.Deno ? "d" : "n") + String(globalThis.process?.pid ?? 0);
const todayStr = () => new Date().toLocaleDateString("en-CA", { timeZone: "Europe/Brussels" });
const plusDays = (d, n) => new Date(Date.parse(d + "T12:00:00Z") + n * 86_400_000).toISOString().slice(0, 10);
let dbN = 0, jobN = 0;

function job(o = {}) {
  const j = { jobId: "job_" + randomBytes(16).toString("hex"), logicalKey: "", category: "hero", targetAsset: "hero.rehearsal" + (++jobN),
    targetVersion: 1, entitlementRef: "ent_picb:" + jobN, history: HISTORY, identityVersion: 1, canonVersion: 1, profile: "std",
    ordinal: 1, privacy: "ORDINARY", route: "mock-hero", priority: 0, attempt: 1, ...o };
  j.logicalKey = logicalKey(j);
  return j;
}
const batch = (jobs, app = REAL_APP) => ({ app, history: HISTORY, jobs });

// ---- PNG makers: RGBA (colour type 6, a real transparent picture) and RGB (type 2, opaque) ----
const CRC = (() => { const t = new Uint32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; } return t; })();
const crc32 = (b) => { let c = 0xffffffff; for (const x of b) c = CRC[(c ^ x) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; };
const chunk = (type, data) => { const l = Buffer.alloc(4); l.writeUInt32BE(data.length); const td = Buffer.concat([Buffer.from(type), data]); const c = Buffer.alloc(4); c.writeUInt32BE(crc32(td)); return Buffer.concat([l, td, c]); };
function png(alpha, seed = 1, w = 1024, h = 1024, edgesClear = alpha, solid = 255) {
  const bpp = alpha ? 4 : 3;
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = alpha ? 6 : 2;
  const row = Buffer.alloc(1 + w * bpp); for (let x = 0; x < w; x++) { row[1 + x * bpp] = seed & 255; if (alpha) row[4 + x * bpp] = x === 0 || (edgesClear && x === w - 1) ? 0 : solid; }
  const clearRow = Buffer.alloc(1 + w * bpp);   // a cut-out's top and bottom rows: fully transparent
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk("IHDR", ihdr),
    chunk("IDAT", deflateSync(Buffer.concat(Array.from({ length: h }, (_, y) => (edgesClear && (y === 0 || y === h - 1) ? clearRow : row))))), chunk("IEND", Buffer.alloc(0))]);
}

/** A fake OpenAI images endpoint: records every request, answers with [pngOf()] and fixed token counts. */
function fakeOpenAI({ pngOf = () => png(true, ++jobN), status = 200, usage = { input_tokens: 60, input_tokens_details: { text_tokens: 60, image_tokens: 0 }, output_tokens: 600 } } = {}) {
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, headers: init.headers, body: JSON.parse(init.body) });
    return { ok: status === 200, status, headers: { get: (k) => (k === "x-request-id" ? "req_" + randomBytes(6).toString("hex") : null) },
      json: async () => (status === 200 ? { data: [{ b64_json: pngOf().toString("base64") }], usage: typeof usage === "function" ? usage() : usage } : { error: { code: "moderation_blocked" } }) };
  };
  return { fetchImpl, calls };
}

/** A test copy of the rehearsal route, approved, on the app's own account (or the lab's). */
function paidRoutes({ account = APP_ACCOUNT, background = "transparent" } = {}) {
  const base = ROUTES.routes.find((r) => r.id === "openai-lab-flare-rehearsal");
  const r = { ...base, id: "t-paid", profile: "std", provider_account: account, approved: true, request: { ...base.request, background } };
  return checkRoutes({ ...ROUTES, routes: [...ROUTES.routes, r] });
}

function memoryStore() {
  const m = new Map(); let failures = 0;
  return { m, failNext(n) { failures = n; }, get: async (s) => m.get(s) ?? null,
    set: async (s, b) => { if (failures > 0) { failures--; throw new Error("bucket 503 (test)"); } m.set(s, b); } };
}

async function paidSetup({ fake = fakeOpenAI(), amount = 50, maxRequests = 6, env = { PICTURES_PAID: "1", OPENAI_API_KEY: KEY }, background } = {}) {
  const j = await freshJournal(`p5picb_${runId}_${++dbN}`);
  const db = await j.as("fin_app_gateway");
  const routes = paidRoutes({ background });
  const route = routes.routes.find((r) => r.id === "t-paid");
  const approval = await approve(j.admin, { account: "INITIAL/LAB", amount, maxRequest: 25, maxRequests, maxAttempts: 2,
    categories: ["hero"], provider: APP_ACCOUNT, model: route.model });
  const store = memoryStore();
  const provider = openaiImages(route, store, { apiKey: KEY, fetchImpl: fake.fetchImpl });
  const ctx = { db, routes, approvals: { "t-paid": approval }, providerFor: () => provider, store,
    fx: { rate: "1.1600", date: todayStr() }, worker: "picb-" + dbN, timeoutMs: 2000, paidLab: false, paidApp: true, env };
  const sound = async () => {
    const rows = await exportRows(j.admin);
    eq(verifyExport(rows).ok, true, "chain verifies independently");
    eq((await compareWithLive(j.admin, rows)).length, 0, "rebuild equals live (worst, rate and date included)");
  };
  return { j, db, ctx, store, fake, provider, route, approval, sound };
}

// ------------------------------------------------------------------------------------------------ money sizing (F-A)

test("the sized route's worst case: 24 cents at a 1.05 rate, 21 at 1.16, never above the EUR 0.25 per-picture maximum", async () => {
  const j = await freshJournal(`p5picb_${runId}_${++dbN}`);
  try {
    const app = ROUTES.routes.find((r) => r.id === "openai-app-flare");
    const wc = async (fx) => Number((await j.admin.query("select fin.worst_case($1, 0, $2) w", [JSON.stringify(app.dims), fx])).rows[0].w);
    eq(await wc("1.05"), 24, "at 1.05"); eq(await wc("1.16"), 21, "at 1.16"); eq(await wc("1.20"), 21, "at 1.20");
    ok((await wc("1.00")) <= 25, "still inside EUR 0.25 at parity");
    eq(app.approved, true, "approved by the owner (D526)"); eq(app.request, undefined, "and has no request (recipes are P5-PICb2)");
    const lab = ROUTES.routes.find((r) => r.id === "openai-lab-flare-rehearsal");
    eq(JSON.stringify(lab.dims), JSON.stringify(app.dims), "the rehearsal twin has the same maxima and prices");
    eq(lab.request.background, "transparent", "and asks for a transparent figure (D318)");
  } finally { await j.close(); }
});

// ------------------------------------------------------------------------------------------------ INTENT_FX (AC 1)

test("FX: a waiting, never-sent job older than 4 days gets today's rate once, then is bought under its ORIGINAL key", async () => {
  const t = await paidSetup();
  try {
    const jb = job({ route: "t-paid" });
    // The job's intent exists (created today) but could not reserve: the journal is frozen for a moment (owner check).
    await t.j.admin.query("select fin.freeze(null, 'test: owner looks first')");
    const r0 = await runBatch(batch([jb]), { ...t.ctx, fx: { rate: "1.1600", date: plusDays(todayStr(), -4) } });
    eq(r0[0].answer, "DEFERRED", "frozen: waits"); eq(t.fake.calls.length, 0, "nothing sent");
    const intent = (await t.db.query("select fin.job_status($1) s", [jb.logicalKey])).rows[0].s.intent;
    ok(intent, "the intent exists under the job's key");
    await t.j.admin.query("select fin.unfreeze(null, 'test: owner done')");
    // A day later (the journal's clock): the intent's 4-day-old rate is now too old for reserve. (The refresh date is the
    // real today, so the independent replay can check it against the entry's own wall-clock time: closeout F04.)
    await t.db.query("set fin.clock_offset = '1 day'");
    const later = todayStr();
    const r1 = await runBatch(batch([{ ...jb, jobId: "job_" + randomBytes(16).toString("hex") }]), { ...t.ctx, fx: { rate: "1.1700", date: later } });
    eq(r1[0].answer, "DELIVERED", "refreshed once, then bought"); eq(r1[0].intent, intent, "the same intent (original key)");
    eq(t.fake.calls.length, 1, "exactly one provider call");
    const fx = (await t.j.su.query("select type, amount, payload from fin.ledger where type = 'INTENT_FX'")).rows;
    eq(fx.length, 1, "one chained INTENT_FX entry"); eq(fx[0].payload.fx_date, later, "today's date"); eq(String(fx[0].payload.old_fx_rate), "1.16", "the old rate is kept in the entry");
    const vi = (await t.j.admin.query("select fx_rate::text r, to_char(fx_date,'YYYY-MM-DD') d, worst_cents::int w from fin.v_intent where id = $1", [intent])).rows[0];
    eq(vi.r, "1.1700", "the view shows the new rate"); eq(vi.d, later, "and date"); eq(vi.w, Number(fx[0].amount), "and the recomputed worst case");
    await t.sound();
  } finally { await t.db.query("reset fin.clock_offset").catch(() => {}); await t.j.close(); }
});

test("FX: refused (nothing written) while an attempt is reserved, after a try was sent, for an older or equal date; a >15 % jump freezes", async () => {
  const t = await paidSetup();
  try {
    const mk = async (o = {}) => {
      const jb = job({ route: "t-paid", ...o });
      const route = t.route;
      const jobJson = { job_id: jb.jobId, logical_key: jb.logicalKey, category: "hero", target_asset: jb.targetAsset, history: HISTORY, app: REAL_APP,
        entitlement_ref: jb.entitlementRef, privacy: "ORDINARY", profile: "std", ordinal: "1", try: "1", identity_version: "1", canon_version: "1" };
      await t.db.query("select fin.bind_job($1, $2, $3, $4)", [jb.jobId, jb.logicalKey, jb.entitlementRef, REAL_APP]);
      return (await t.db.query("select fin.create_job_intent($1, $2, $3, $4, $5) i", [JSON.stringify(jobJson), t.approval, JSON.stringify(route), "1.1600", plusDays(todayStr(), -3)])).rows[0].i;
    };
    const refresh = async (i, rate, date) => (await t.db.query("select fin.refresh_intent_fx($1, $2, $3) f", [i, rate, date])).rows[0].f;
    const n = async () => Number((await t.j.su.query("select count(*) n from fin.ledger where type = 'INTENT_FX'")).rows[0].n);
    await t.db.query("set fin.clock_offset = '1 day'");
    const d2 = todayStr();
    // (a) a reservation at the old rate is open
    const i1 = await mk();
    const res = (await t.db.query("select fin.reserve($1, $2) r", [i1, "lease-secret-" + randomBytes(8).toString("hex")])).rows[0].r;
    eq(res.ok, true, "reserved at the old rate");
    eq((await refresh(i1, "1.1700", d2)).ok, false, "a reserved attempt keeps its rate");
    // (b) a try that was sent and then released (a documented free refusal): its rate stays
    const i2 = await mk();
    const lease = "lease-secret-" + randomBytes(8).toString("hex");
    const a2 = (await t.db.query("select fin.reserve($1, $2) r", [i2, lease])).rows[0].r.attempt;
    eq((await t.db.query("select fin.mark_sending($1, $2, $3, $4) ok", [a2, lease, APP_ACCOUNT, t.route.model])).rows[0].ok, true, "sent");
    await t.db.query("select fin.release($1, $2, true, 'documented free refusal')", [a2, lease]);
    const f2 = await refresh(i2, "1.1700", d2);
    eq(f2.ok, false, "a sent try never gets another rate"); ok(/sent/.test(f2.reason), f2.reason);
    // (c) an older or equal date
    const i3 = await mk();
    eq((await refresh(i3, "1.1700", plusDays(todayStr(), -3))).ok, false, "same date: not newer");
    eq(await n(), 0, "nothing written so far");
    // (d) a jump above 15 %: refused and the journal freezes for the owner
    const f4 = await refresh(i3, "1.4000", d2);
    eq(f4.ok, false, "refused"); eq(f4.frozen, true, "and frozen");
    eq((await t.j.admin.query("select fin.frozen_of('INITIAL') f")).rows[0].f, true, "the journal is frozen");
    eq(await n(), 0, "no INTENT_FX written");
    await t.sound();
  } finally { await t.db.query("reset fin.clock_offset").catch(() => {}); await t.j.close(); }
});

test("FX: the upgrade from a P5-PICa journal is loss-free and the contract matches; the gateway may refresh, the reconciler may not", async () => {
  const j = await freshJournal(`p5picb_${runId}_${++dbN}`, { preP5bForUpgradeTest: true });
  try {
    const gw = await j.as("fin_gateway");
    const a = await approve(j.admin, { amount: 900, categories: ["lab_image"] });
    await gw.query(`select fin.create_intent('lab_image:t1:hd#1', $1, 'lab_image', 'mock-provider', 'mock-image-1', 'q', current_date,
      '[{"name":"image","price":"0.04","max":"1"}]', 0, 1.16, current_date, 'synthetic', null)`, [a]);
    const before = (await exportRows(j.admin)).length;
    const up = await upgrade(j.su);
    eq(up.upgraded, true, "upgraded"); eq(up.from, "p5pic", "from the P5-PICa stage"); eq(up.rows, before, "every row kept");
    eq((await contractProblems(j.su)).length, 0, "the installed functions are this contract");
    eq((await upgrade(j.su)).already, true, "a second run changes nothing");
    const rec = await j.as("fin_reconciler");
    await rejects(rec.query("select fin.refresh_intent_fx('x', 1.1, current_date)"), /permission denied/, "the reconciler can't refresh");
    eq((await gw.query("select fin.refresh_intent_fx('nope', 1.1, current_date) f")).rows[0].f.ok, false, "the lab gateway can (unknown intent: refused)");
  } finally { await j.close(); }
});

// ------------------------------------------------------------------------------------------------ ECB rate (AC 2)

test("ECB: strict parse, USD per 1 EUR; a stale or unreadable file gives no rate (never a default)", async () => {
  const xml = (d, r) => `<gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01"><Cube><Cube time='${d}'><Cube currency='USD' rate='${r}'/><Cube currency='JPY' rate='160.1'/></Cube></Cube></gesmes:Envelope>`;
  const f = (body, okk = true) => async () => ({ ok: okk, status: okk ? 200 : 503, text: async () => body });
  const r = await ecbUsdRate(f(xml("2026-12-15", "1.1702")));
  eq(r.rate, "1.1702", "USD per 1 EUR"); eq(r.date, "2026-12-15", "its date");
  await rejects(ecbUsdRate(f(xml("2026-12-15", "117.02"))), /ECB file refused/, "an implausible rate (wrong direction or unit)");
  await rejects(ecbUsdRate(f(xml("2026-12-15", "1.1") + xml("2026-12-14", "1.2"))), /ECB file refused/, "two days in one file");
  const now = () => Date.parse("2026-12-16T12:00:00Z");
  eq(await cachedEcbRate({ fetchImpl: f(xml("2026-12-10", "1.17")), now })(), null, "6 days old: no rate");
  eq(await cachedEcbRate({ fetchImpl: f("", false), now })(), null, "ECB down: no rate");
  let hits = 0;
  const c = cachedEcbRate({ fetchImpl: async () => { hits++; return { ok: true, text: async () => xml("2026-12-15", "1.17") }; }, now });
  await c(); await c();
  eq(hits, 1, "one read per instance and day");
  // Direction: at 1.16 USD per EUR, $0.02 is 3 cents gross (x1.21 VAT), never 3 euros.
  const j = await freshJournal(`p5picb_${runId}_${++dbN}`);
  try { eq(Number((await j.admin.query("select fin.gross_from_cost(0.02, 1.16) g")).rows[0].g), 3, "direction"); } finally { await j.close(); }
});

// ------------------------------------------------------------------------------------------------ paid adapter (AC 4-6)

test("paid adapter: the request is the route's (transparent PNG, medium, its maxima); the Gateway refuses it without the switch", async () => {
  const t = await paidSetup();
  try {
    const r = await runBatch(batch([job({ route: "t-paid" })]), t.ctx);
    eq(r[0].answer, "DELIVERED", "bought and delivered"); eq(r[0].charged, true, "charged");
    eq(t.fake.calls.length, 1, "one call");
    const c = t.fake.calls[0];
    eq(c.url, "https://api.openai.com/v1/images/generations", "generation endpoint");
    eq(JSON.stringify(Object.keys(c.body).sort()), JSON.stringify(["background", "model", "n", "output_format", "prompt", "quality", "size"]), "exactly these fields");
    eq(c.body.background, "transparent", "transparent"); eq(c.body.output_format, "png", "PNG"); eq(c.body.quality, "medium", "medium");
    eq(c.body.prompt, t.route.request.prompt, "the route's fixed text, nothing from the phone");
    ok(c.headers["Idempotency-Key"]?.length > 10, "idempotency key sent");
    const settle = (await t.j.su.query("select amount from fin.ledger where type = 'SETTLE'")).rows;
    eq(Number(settle[0].amount), 2, "settled from usage: 60 text + 600 image tokens = $0.0183 x 1.21 / 1.16 -> 2 cents");
    eq(costFromUsage(t.route, { input_tokens: 60, input_tokens_details: { text_tokens: 60, image_tokens: 0 }, output_tokens: 600 }), "0.018300000", "exact cost");
    // Without the switch the Gateway class itself refuses the adapter (defence in depth behind runBatch's paidApp).
    for (const env of [{}, { PICTURES_PAID: "0", OPENAI_API_KEY: KEY }, { PICTURES_PAID: "1" }]) {
      ok(!paidAppAllowed(env), "switch off");
      let threw = null;
      try { new Gateway({ db: t.db, provider: t.provider, worker: "x", env }); } catch (e) { threw = e; }
      ok(threw instanceof FailClosed, "Gateway refuses without PICTURES_PAID=1 + key");
    }
    const off = await runBatch(batch([job({ route: "t-paid" })]), { ...t.ctx, paidApp: false });
    eq(off[0].answer, "DEFERRED", "paidApp off: waits"); eq(t.fake.calls.length, 1, "no new call");
    // The real app route (no request yet) is never sent, even when approved and switched on.
    const appRoute = { ...ROUTES.routes.find((x) => x.id === "openai-app-flare"), approved: true };
    const routes2 = checkRoutes({ ...ROUTES, routes: ROUTES.routes.map((x) => (x.id === appRoute.id ? appRoute : x)) });
    const r3 = await runBatch(batch([job({ route: "openai-app-flare" })]), { ...t.ctx, routes: routes2, approvals: { "openai-app-flare": t.approval } });
    eq(r3[0].answer, "DEFERRED", "no recipe yet"); ok(/recipe/.test(r3[0].reason), r3[0].reason); eq(t.fake.calls.length, 1, "nothing sent");
    // Hobbies Test never charges.
    const r4 = await runBatch(batch([job({ route: "t-paid" })], "com.hobbies.tracker.test"), t.ctx);
    eq(r4[0].answer, "REFUSED", "test mode never charges"); eq(t.fake.calls.length, 1, "nothing sent");
    await t.sound();
  } finally { await t.j.close(); }
});

test("paid adapter: an opaque PNG for a transparent figure is a billed failure; try 2 runs and delivers (D318)", async () => {
  let n = 0;
  const t = await paidSetup({ fake: fakeOpenAI({ pngOf: () => png(++n > 1, n) }) });
  try {
    const j1 = job({ route: "t-paid" });
    const r1 = await runBatch(batch([j1]), t.ctx);
    eq(r1[0].answer, "FAILED_OUTPUT", "no alpha channel: refused"); eq(r1[0].charged, true, "but charged (counted)");
    const j2 = job({ ...j1, jobId: "job_" + randomBytes(16).toString("hex"), attempt: 2 });
    j2.logicalKey = logicalKey(j2);
    const r2 = await runBatch(batch([j2]), t.ctx);
    eq(r2[0].answer, "DELIVERED", "try 2 delivers a transparent picture"); eq(t.fake.calls.length, 2, "two calls in all");
    await t.sound();
  } finally { await t.j.close(); }
});

test("paid adapter: three failed bucket writes = a billed failure (never 'bytes not here' forever); try 2 then runs", async () => {
  const t = await paidSetup();
  try {
    t.store.failNext(3);
    const j1 = job({ route: "t-paid" });
    const r1 = await runBatch(batch([j1]), t.ctx);
    eq(r1[0].answer, "FAILED_OUTPUT", "billed failure"); eq(r1[0].charged, true, "charged");
    const j2 = job({ ...j1, jobId: "job_" + randomBytes(16).toString("hex"), attempt: 2 });
    j2.logicalKey = logicalKey(j2);
    const r2 = await runBatch(batch([j2]), t.ctx);
    eq(r2[0].answer, "DELIVERED", "try 2 runs and delivers"); ok(t.store.m.has(r2[0].asset.sha256), "its bytes are stored");
    // Two failed writes then a good one: delivered on the first try.
    t.store.failNext(2);
    const r3 = await runBatch(batch([job({ route: "t-paid" })]), t.ctx);
    eq(r3[0].answer, "DELIVERED", "bounded retry succeeds");
    await t.sound();
  } finally { await t.j.close(); }
});

test("paid adapter: a provider refusal is held at its worst case (never 'free'); the EUR 0.50 envelope stops after it is used", async () => {
  const t = await paidSetup({ fake: fakeOpenAI({ status: 400 }) });
  try {
    const r = await runBatch(batch([job({ route: "t-paid" })]), t.ctx);
    eq(r[0].answer, "UNCERTAIN", "held until reconciliation"); eq(r[0].charged, false, "not booked as spent yet");
    const held = (await t.j.admin.query("select sum(held_cents)::int h from fin.v_money")).rows[0].h;
    ok(held >= 21 && held <= 25, "held at the worst case: " + held);
    const r2 = await runBatch(batch([job({ route: "t-paid" })]), t.ctx);
    const r3 = await runBatch(batch([job({ route: "t-paid" })]), t.ctx);
    eq(r3[0].answer, "DEFERRED", "a third picture no longer fits the EUR 0.50 envelope: waits"); eq(r2[0].answer, "UNCERTAIN", "the second is held too");
    eq(t.fake.calls.length, 2, "exactly two calls");
    await t.sound();
  } finally { await t.j.close(); }
});

test("routes: a paid route's fixed request is strict; a free route never carries one", async () => {
  const base = ROUTES.routes.find((r) => r.id === "openai-lab-flare-rehearsal");
  const bad = (q) => requestProblem({ ...base, request: q });
  eq(bad(base.request), null, "the rehearsal request is fine");
  ok(bad({ ...base.request, extra: 1 }), "extra field"); ok(bad({ ...base.request, size: "4096x4096" }), "size");
  ok(bad({ ...base.request, prompt: "é" }), "non-ASCII"); ok(bad({ ...base.request, prompt: "x".repeat(1501) }), "too long");
  const free = { ...ROUTES.routes[0], request: base.request };
  let threw = null; try { checkRoutes({ ...ROUTES, routes: [free] }); } catch (e) { threw = e; }
  ok(threw && /free route has no request/.test(threw.message), "free route with a request refused");
});

// ------------------------------------------------------------------------------------------------ gateway (AC 2-4, logs)

async function gatewaySetup({ fxNow }) {
  const t = await paidSetup();
  const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const logs = [];
  const bucket = { m: t.store.m, get: t.store.get, put: t.store.set, exists: async (s) => t.store.m.has(s), remove: async (s) => t.store.m.delete(s),
    signedUrl: async (s) => "https://storage.invalid/x/" + s, expired: async () => [] };
  const deps = { db: t.db, routes: t.ctx.routes, approvals: t.ctx.approvals, providerFor: t.ctx.providerFor, fxNow, paidApp: true,
    gatewayEnv: t.ctx.env, worker: "gw-" + dbN, timeoutMs: 2000, bucket, now: () => Date.now(), log: (l) => logs.push(l),
    userOf: async (x) => (x === TOKEN ? OWNER : null),
    env: { OWNER_USER_ID: OWNER, PICTURES_ENABLED: "1", APP_INSTALL_KEY: publicKey.export({ type: "spki", format: "der" }).toString("base64") } };
  const send = async (body) => {
    const raw = Buffer.from(JSON.stringify(body)); const time = String(Date.now()); const nonce = randomBytes(16).toString("hex");
    const sig = createSign("SHA256").update(canonical(time, nonce, createHash("sha256").update(raw).digest("hex"))).sign(privateKey).toString("base64");
    const res = await handle(new Request("https://gw.invalid/p", { method: "POST", body: raw, headers: { authorization: "Bearer " + TOKEN,
      "x-hobbies-time": time, "x-hobbies-nonce": nonce, "x-hobbies-signature": sig } }), deps);
    const out = await res.json();
    return { status: res.status, ...out, results: out.results ? JSON.parse(out.results).results : undefined };
  };
  return { ...t, send, logs, bucket };
}
const ask = (jobs) => ({ action: "ask", batch: JSON.stringify({ formatVersion: 1, kind: "hobbies-gen-jobs", app: REAL_APP, history: HISTORY, jobs }) });

test("gateway: no fresh ECB rate = every job waits, nothing reserved or sent; with a rate it buys; a gone copy names its hash; no request text in logs", async () => {
  let fx = null;
  const t = await gatewaySetup({ fxNow: async () => fx });
  try {
    const j1 = job({ route: "t-paid" });
    const r0 = await t.send(ask([j1]));
    eq(r0.results[0].answer, "DEFERRED", "no rate: waits"); eq(t.fake.calls.length, 0, "nothing sent");
    eq(Number((await t.j.admin.query("select count(*) n from fin.v_intent")).rows[0].n), 0, "nothing reserved");
    fx = { rate: "1.1600", date: todayStr() };
    const r1 = await t.send(ask([{ ...j1, jobId: "job_" + randomBytes(16).toString("hex") }]));
    eq(r1.results[0].answer, "DELIVERED", "with a rate: bought"); const sha = r1.results[0].asset.sha256;
    eq((await t.send({ action: "ack", logicalKey: j1.logicalKey, sha256: sha })).acked, true, "acked: copy removed");
    const st = await t.send({ action: "status", logicalKey: j1.logicalKey, sha256: sha });
    eq(st.status, 410, "gone"); eq(st.gone, true, "gone flag"); eq(st.sha256, sha, "names its picture (the phone repairs by hash)");
    const all = t.logs.join("\n");
    ok(!all.includes("treasure") && !all.includes(KEY) && !all.includes("storage.invalid"), "no request text, key or link in the logs");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ review round 1 fixes

test("FX (A-2, A-3, B-3): refused while a try is in flight or held; refused while frozen; a >15 % jump freezes once per intent, never in a loop", async () => {
  const t = await paidSetup();
  try {
    const mk = async () => {
      const jb = job({ route: "t-paid" });
      const jobJson = { job_id: jb.jobId, logical_key: jb.logicalKey, category: "hero", target_asset: jb.targetAsset, history: HISTORY, app: REAL_APP,
        entitlement_ref: jb.entitlementRef, privacy: "ORDINARY", profile: "std", ordinal: "1", try: "1", identity_version: "1", canon_version: "1" };
      await t.db.query("select fin.bind_job($1, $2, $3, $4)", [jb.jobId, jb.logicalKey, jb.entitlementRef, REAL_APP]);
      return (await t.db.query("select fin.create_job_intent($1, $2, $3, $4, $5) i", [JSON.stringify(jobJson), t.approval, JSON.stringify(t.route), "1.1600", plusDays(todayStr(), -3)])).rows[0].i;
    };
    const refresh = async (i, rate, date) => (await t.db.query("select fin.refresh_intent_fx($1, $2, $3) f", [i, rate, date])).rows[0].f;
    const count = async (type) => Number((await t.j.su.query("select count(*) n from fin.ledger where type = $1", [type])).rows[0].n);
    await t.db.query("set fin.clock_offset = '1 day'");
    const d2 = todayStr();
    // in flight (SENDING): refused
    const i1 = await mk(); const l1 = "lease-secret-" + randomBytes(8).toString("hex");
    const a1 = (await t.db.query("select fin.reserve($1, $2) r", [i1, l1])).rows[0].r.attempt;
    await t.db.query("select fin.mark_sending($1, $2, $3, $4)", [a1, l1, APP_ACCOUNT, t.route.model]);
    eq((await refresh(i1, "1.1700", d2)).ok, false, "a try in flight keeps its rate");
    // held (no answer): refused
    await t.db.query("select fin.hold($1, 'test: no answer')", [a1]);
    eq((await refresh(i1, "1.1700", d2)).ok, false, "a held try keeps its rate");
    // a >15 % jump freezes ONCE for this intent
    const i2 = await mk();
    const f1 = await refresh(i2, "1.4000", d2);
    eq(f1.frozen, true, "first jump: frozen"); const freezes = await count("FREEZE");
    // while frozen: any refresh is refused without writing
    const i3 = await mk().catch(() => null);
    const fr = await refresh(i2, "1.1700", d2);
    eq(fr.ok, false, "frozen: refused"); eq(fr.reason, "frozen", fr.reason);
    await t.j.admin.query("select fin.unfreeze(null, 'test: owner looked')");
    // the same intent offered the same bad rate again: refused, no second freeze (no loop, no pile-up)
    const f2 = await refresh(i2, "1.4000", d2);
    eq(f2.ok, false, "refused again"); eq(f2.frozen, undefined, "without a new freeze"); eq(await count("FREEZE"), freezes, "one freeze row for this intent");
    eq((await t.j.admin.query("select fin.frozen_of('INITIAL') f")).rows[0].f, false, "the journal stays open for other jobs");
    eq(await count("INTENT_FX"), 0, "nothing refreshed");
    // a sane rate for that intent still works afterwards
    eq((await refresh(i2, "1.1700", d2)).ok, true, "a sane rate is taken");
    void i3;
    await t.sound();
  } finally { await t.db.query("reset fin.clock_offset").catch(() => {}); await t.j.close(); }
});

test("paid adapter (B-4): a model or maxima mismatch is found before sending: a free refusal, nothing leaves", async () => {
  const fake = fakeOpenAI();
  const base = ROUTES.routes.find((r) => r.id === "openai-lab-flare-rehearsal");
  const p = openaiImages(base, memoryStore(), { apiKey: KEY, fetchImpl: fake.fetchImpl });
  const maxima = Object.fromEntries(base.dims.map((d) => [d.name, Number(d.max)]));
  eq((await p.send({ model: "other-model", maxima, idemKey: "k1" })).kind, "free_refusal", "model mismatch");
  eq((await p.send({ model: base.model, maxima: { ...maxima, [base.dims[0].name]: 1 }, idemKey: "k2" })).kind, "free_refusal", "maxima mismatch");
  eq(fake.calls.length, 0, "nothing sent"); eq(p.calls, 0, "nothing counted as sent");
});

test("routes (B-5): the app's switch never runs a lab-account route, and a lab run never the app's account", async () => {
  const t = await paidSetup();
  try {
    const labRoutes = paidRoutes({ account: "openai:hobbies-lab" });
    const r1 = await runBatch(batch([job({ route: "t-paid" })]), { ...t.ctx, routes: labRoutes });
    eq(r1[0].answer, "DEFERRED", "app switch + lab account: waits"); ok(/app's own account/.test(r1[0].reason), r1[0].reason);
    const r2 = await runBatch(batch([job({ route: "t-paid" })]), { ...t.ctx, paidApp: false, paidLab: true });
    eq(r2[0].answer, "DEFERRED", "lab run + app account: waits"); ok(/never used by a lab run/.test(r2[0].reason), r2[0].reason);
    eq(t.fake.calls.length, 0, "nothing sent"); eq(Number((await t.j.admin.query("select count(*) n from fin.v_intent")).rows[0].n), 0, "no intent written");
  } finally { await t.j.close(); }
});

test("rehearsal tool (D527): one envelope only; 4 transparent pictures on the lab twin, corners checked; an opaque try 1 gets one try 2; a rerun sends nothing; stops at the first hold", async () => {
  const j = await freshJournal(`p5picb_${runId}_${++dbN}`);
  try {
    await j.admin.query("select fin.transfer('INITIAL', 'INITIAL/CREATION', 100, 'test: creation funds')").catch(() => {});
    const ap = await approveRehearsal(j.admin, { ownerWords: "Yes, up to €0.50" });
    await rejects(approveRehearsal(j.admin, { ownerWords: "again" }), /already exists/, "a second envelope is refused");
    await rejects(approveRehearsal(j.admin, { ownerWords: " " }), /exact words/, "words required");
    const v = (await j.admin.query("select amount_cents::int a, max_requests m, max_attempts t, source from fin.v_approval where id = $1", [ap])).rows[0];
    eq(v.a, 50, "EUR 0.50"); eq(v.m, 6, "6 requests"); eq(v.t, 2, "2 tries"); eq(v.source, REH_SOURCE, "its source");
    eq(cornersClear(png(true, 1, 8, 8, true)), true, "all four corners clear"); eq(cornersClear(png(true, 1, 8, 8, false)), false, "one corner opaque");
    eq(cornersClear(png(false, 1, 8, 8)), null, "an RGB picture can't pass"); eq(cornersClear(Buffer.from("nope")), null, "not a PNG");
    eq(rehearsalJob(1).logicalKey, rehearsalJob(1).logicalKey, "the same key on every run"); eq(rehearsalJob(1).route, REH_ROUTE, "the twin route");
    const db = await j.as("fin_gateway");
    const labEnv = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: KEY };
    let n = 0;
    const fake = fakeOpenAI({ pngOf: () => png(++n !== 2, n) });   // picture 2's first try comes back opaque
    // Real OpenAI cut-outs top out at alpha 254 (rehearsal 2026-12-16): a figure, not "empty"; alpha 249 is too faint.
    eq(cutoutProblem(decodePng(png(true, 1, 64, 64, true, 254))), null, "alpha 254 is a solid figure");
    eq(cutoutProblem(decodePng(png(true, 1, 64, 64, true, 249))), "the picture is empty", "alpha 249 everywhere is no figure");
    const kept = new Map();
    const out = await rehearse({ db, apiKey: KEY, fetchImpl: fake.fetchImpl, fx: { rate: "1.1600", date: todayStr() }, approval: ap, env: labEnv,
      keep: async (sha, b) => { kept.set(sha, b); } });
    eq(kept.size, 5, "every paid picture's bytes are handed out as soon as they exist (the opaque one too)");
    eq(out.pictures.length, 4, "four pictures"); ok(out.pictures.every((p) => p.cornersClear), "all corners transparent");
    eq(fake.calls.length, 5, "five requests (one try 2)"); eq(out.results.filter((r) => r.attempt === 2).length, 1, "one try 2");
    ok(fake.calls.every((c) => c.body.background === "transparent"), "transparent asked every time");
    // A rerun asks the journal: never pays twice.
    const again = await rehearse({ db, apiKey: KEY, fetchImpl: fake.fetchImpl, fx: { rate: "1.1600", date: todayStr() }, approval: ap, env: labEnv });
    eq(fake.calls.length, 5, "a rerun sends nothing new"); void again;
    const rows = await exportRows(j.admin);
    eq(verifyExport(rows).ok, true, "chain verifies"); eq((await compareWithLive(j.admin, rows)).length, 0, "rebuild equals live");
    // A provider refusal on picture 1: held, and the run stops (nothing more is sent).
    const j2 = await freshJournal(`p5picb_${runId}_${++dbN}`);
    try {
      await j2.admin.query("select fin.transfer('INITIAL', 'INITIAL/CREATION', 100, 'test: creation funds')").catch(() => {});
      const ap2 = await approveRehearsal(j2.admin, { ownerWords: "Yes, up to €0.50" });
      const f2 = fakeOpenAI({ status: 400 });
      const held = await rehearse({ db: await j2.as("fin_gateway"), apiKey: KEY, fetchImpl: f2.fetchImpl, fx: { rate: "1.1600", date: todayStr() }, approval: ap2, env: labEnv });
      eq(held.pictures.length, 0, "a refusal is held: no picture"); eq(f2.calls.length, 1, "and the run stops after one request");
      // A rerun after the hold: the held try is still open, so the run stops before asking anything (review 9.1/9.1).
      const db2 = await j2.as("fin_gateway");
      eq(await earlierRun(db2, 1), "open", "a held try from an earlier run is open");
      const again2 = await rehearse({ db: db2, apiKey: KEY, fetchImpl: f2.fetchImpl, fx: { rate: "1.1600", date: todayStr() }, approval: ap2, env: labEnv });
      eq(again2.pictures.length + again2.results.length, 0, "the rerun stops at once"); eq(f2.calls.length, 1, "and sends nothing");
    } finally { await j2.close(); }
    // A rerun after a stopped run (the real rehearsal, 2026-12-16): picture 1 used both tries in run 1 (pictures judged
    // empty), so run 2 skips it (its bytes live only in run 1's log), never asks or pays for it again, and continues.
    const j3 = await freshJournal(`p5picb_${runId}_${++dbN}`);
    try {
      await j3.admin.query("select fin.transfer('INITIAL', 'INITIAL/CREATION', 100, 'test: creation funds')").catch(() => {});
      const ap3 = await approveRehearsal(j3.admin, { ownerWords: "Yes, up to €0.50" });
      const db3 = await j3.as("fin_gateway");
      let m = 0;
      const f3 = fakeOpenAI({ pngOf: () => png(true, ++m, 1024, 1024, true, m <= 2 ? 249 : 254) });
      const go = () => rehearse({ db: db3, apiKey: KEY, fetchImpl: f3.fetchImpl, fx: { rate: "1.1600", date: todayStr() }, approval: ap3, env: labEnv });
      const r1 = await go();
      eq(r1.pictures.length, 0, "run 1: picture 1 failed twice"); eq(f3.calls.length, 2, "run 1: two requests, then it stops");
      eq(await earlierRun(db3, 1), "both tries used; a picture was booked, its bytes are in that run's output", "picture 1 is finished"); eq(await earlierRun(db3, 2), null, "picture 2 never ran");
      const r2 = await go();
      eq(r2.results[0].answer, "EARLIER_RUN", "run 2 skips picture 1"); eq(r2.skipped.join(), "1", "and says so"); eq(r2.results[0].charged, null, "not billed by this run"); eq(r2.pictures.map((p) => p.n).join(), "2,3,4", "and delivers 2-4");
      eq(f3.calls.length, 5, "three new requests, none for picture 1");
      await go();
      eq(f3.calls.length, 5, "a third run sends nothing");
      eq(verifyExport(await exportRows(j3.admin)).ok, true, "chain verifies");
    } finally { await j3.close(); }
  } finally { await j.close(); }
});

// ================================================================================================ ChatGPT closeout F01-F06

const GOOD_USAGE = () => ({ input_tokens: 60, input_tokens_details: { text_tokens: 60, image_tokens: 0 }, output_tokens: 600,
  output_tokens_details: { image_tokens: 600 }, total_tokens: 660 });
const BAD_USAGES = [
  ["a missing token count", () => ({ ...GOOD_USAGE(), input_tokens_details: { text_tokens: null, image_tokens: 0 } })],
  ["token counts as text", () => ({ ...GOOD_USAGE(), input_tokens: "60", input_tokens_details: { text_tokens: "60", image_tokens: 0 } })],
  ["a boolean token count", () => ({ ...GOOD_USAGE(), input_tokens: 61, input_tokens_details: { text_tokens: 60, image_tokens: true } })],
  ["a negative count", () => ({ ...GOOD_USAGE(), output_tokens: -1, output_tokens_details: { image_tokens: -1 }, total_tokens: 59 })],
  ["a fractional count", () => ({ ...GOOD_USAGE(), output_tokens: 600.5, output_tokens_details: { image_tokens: 600.5 }, total_tokens: 660.5 })],
  ["an unsafe integer", () => ({ ...GOOD_USAGE(), output_tokens: 2 ** 60, output_tokens_details: { image_tokens: 2 ** 60 }, total_tokens: 2 ** 60 + 60 })],
  ["input total not the sum of its parts", () => ({ ...GOOD_USAGE(), input_tokens: 600 })],
  ["no input total", () => { const u = GOOD_USAGE(); delete u.input_tokens; return u; }],
  ["no input breakdown", () => { const u = GOOD_USAGE(); delete u.input_tokens_details; return u; }],
  ["output breakdown that does not add up", () => ({ ...GOOD_USAGE(), output_tokens_details: { image_tokens: 500 } })],
  ["an unpriced output kind", () => ({ ...GOOD_USAGE(), output_tokens_details: { image_tokens: 600, text_tokens: 40 } })],
  ["an unknown output kind", () => ({ ...GOOD_USAGE(), output_tokens_details: { image_tokens: 600, audio_tokens: 0 } })],
  ["grand total that does not add up", () => ({ ...GOOD_USAGE(), total_tokens: 1 })],
  ["an unknown token kind", () => ({ ...GOOD_USAGE(), reasoning_tokens: 50 })],
  ["usage not an object", () => "660"],
];

test("closeout F01: usage numbers are strict (no coercion, consistent totals); unknown usage is never a zero-cost settlement", async () => {
  const route = ROUTES.routes.find((r) => r.id === "openai-lab-flare-rehearsal");
  eq(costFromUsage(route, GOOD_USAGE()), "0.018300000", "a well-formed answer is priced exactly");
  eq(costFromUsage(route, { ...GOOD_USAGE(), output_tokens_details: { image_tokens: 600, text_tokens: 0 } }), "0.018300000", "a documented zero text-output count is fine");
  for (const [why, u] of BAD_USAGES) eq(costFromUsage(route, u()), null, why + ": not attributable");
});

test("closeout F01: end to end, every malformed usage is HELD at its worst case (nothing settled at 0); usage above the maxima settles in full and freezes", async () => {
  let current = GOOD_USAGE;
  const t = await paidSetup({ fake: fakeOpenAI({ usage: () => current() }), amount: 1000, maxRequests: 40 });
  try {
    for (const [why, u] of BAD_USAGES) {
      current = u;
      const r = await runBatch(batch([job({ route: "t-paid" })]), t.ctx);
      eq(r[0].answer, "UNCERTAIN", why + ": held for reconciliation"); eq(r[0].charged, false, why + ": not booked as spent yet");
    }
    eq(Number((await t.j.su.query("select count(*) n from fin.ledger where type = 'SETTLE'")).rows[0].n), 0, "no settlement at all");
    const m = (await t.j.admin.query("select count(*) filter (where held_cents >= 21)::int n, sum(spent_cents)::int s from fin.v_money")).rows[0];
    eq(m.n, BAD_USAGES.length, "each held at its full worst case"); eq(m.s, 0, "nothing counted as a 0-cent spend");
    // Usage above the route's maxima: the real liability is booked in full (never capped at the worst case) and the
    // journal freezes for the owner (the existing overcharge safeguard).
    current = () => ({ ...GOOD_USAGE(), output_tokens: 20000, output_tokens_details: { image_tokens: 20000 }, total_tokens: 20060 });
    const r = await runBatch(batch([job({ route: "t-paid" })]), t.ctx);
    eq(r[0].charged, true, "charged");
    const settle = (await t.j.su.query("select amount::int a from fin.ledger where type = 'SETTLE'")).rows;
    eq(settle.length, 1, "settled once"); eq(settle[0].a, 63, "$0.6003 x 1.21 / 1.16 -> 63 cents, above the 21-cent worst case");
    eq((await t.j.admin.query("select fin.frozen_of('INITIAL') f")).rows[0].f, true, "the journal is frozen for the owner");
    eq((await t.j.admin.query("select sum(spent_cents)::int s from fin.v_money")).rows[0].s, 63, "the whole liability counts against the budget");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F02: the D527 envelope is written once even by simultaneous callers; its identity is fixed; rehearse() uses only that exact envelope", async () => {
  const j = await freshJournal(`p5picb_${runId}_${++dbN}`);
  try {
    const conns = await Promise.all(Array.from({ length: 5 }, () => j.as("fin_owner_admin")));
    const out = await Promise.allSettled(conns.map((c) => approveRehearsal(c, { ownerWords: "Yes, up to €0.50" })));
    eq(out.filter((o) => o.status === "fulfilled").length, 1, "exactly one of five simultaneous approvals is written");
    eq(Number((await j.admin.query("select count(*) n from fin.v_approval where source = $1", [REH_SOURCE])).rows[0].n), 1, "one D527 envelope");
    await rejects(approveRehearsal(j.admin, { ownerWords: "Yes", source: "another source" }), /fixed|already|source/, "the source can't be changed");
    const db = await j.as("fin_gateway");
    const labEnv = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: KEY };
    const fake = fakeOpenAI();
    const go = (approval) => rehearse({ db, apiKey: KEY, fetchImpl: fake.fetchImpl, fx: { rate: "1.1600", date: todayStr() }, approval, env: labEnv });
    // an unrelated approval on the same lab account and model
    const other = await approve(j.admin, { account: "INITIAL/LAB", amount: 100, maxRequest: 25, maxRequests: 6, maxAttempts: 2,
      categories: ["hero"], provider: "openai:hobbies-lab", model: "gpt-image-2.5-flare" });
    await rejects(go(other), /D527|rehearsal envelope/, "an unrelated approval id is refused");
    eq(fake.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
  // A second journal: an envelope with another source but the same limits, and one with the D527 source but other
  // limits (written around the tool): neither is the D527 envelope, so the rehearsal refuses to run.
  const k = await freshJournal(`p5picb_${runId}_${++dbN}`);
  try {
    const w = (source, amount) => k.admin.query(`select fin.approve('INITIAL/CREATION', $1, 'openai:hobbies-lab', 'gpt-image-2.5-flare', array['hero'],
      25, 6, 2, now(), now() + interval '7 days', 'test words', $2) id`, [amount, source]).then((r) => r.rows[0].id);
    const copy = await w(REH_SOURCE + " (copy)", 50);
    const spoof = await w(REH_SOURCE, 40);
    const db = await k.as("fin_gateway");
    const labEnv = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: KEY };
    const fake = fakeOpenAI();
    for (const ap of [copy, spoof, undefined]) {
      await rejects(rehearse({ db, apiKey: KEY, fetchImpl: fake.fetchImpl, fx: { rate: "1.1600", date: todayStr() }, approval: ap, env: labEnv }),
        /D527|rehearsal envelope/, "not the exact D527 envelope: refused");
    }
    eq(fake.calls.length, 0, "nothing sent");
    await rejects(approveRehearsal(k.admin, { ownerWords: "Yes" }), /already/, "a D527-named envelope already exists: no second one");
  } finally { await k.close(); }
});

// PNG fixtures for F03
const pngParts = (b) => { const out = []; let off = 8; while (off + 12 <= b.length) { const len = b.readUInt32BE(off); out.push({ off, len, type: b.subarray(off + 4, off + 8).toString("ascii") }); off += 12 + len; } return out; };
function headerOnly() { const b = png(true, 7); const ihdr = pngParts(b)[0]; return Buffer.concat([b.subarray(0, ihdr.off + 12 + ihdr.len), chunk("IEND", Buffer.alloc(0))]); }
function opaqueRgba() { // colour type 6, every pixel alpha 255
  const w = 1024, h = 1024; const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  const row = Buffer.alloc(1 + w * 4, 255); row[0] = 0;
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk("IHDR", ihdr),
    chunk("IDAT", deflateSync(Buffer.concat(Array.from({ length: h }, () => row)))), chunk("IEND", Buffer.alloc(0))]);
}
function roundedCard() { // an opaque box whose only transparent pixels are its four corners: not a cut-out
  const w = 1024, h = 1024; const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  const row = Buffer.alloc(1 + w * 4, 255); row[0] = 0; const edge = Buffer.from(row); edge[4] = 0; edge[w * 4] = 0;
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk("IHDR", ihdr),
    chunk("IDAT", deflateSync(Buffer.concat(Array.from({ length: h }, (_, y) => (y === 0 || y === h - 1 ? edge : row))))), chunk("IEND", Buffer.alloc(0))]);
}
function badCrc() { const b = Buffer.from(png(true, 9)); const idat = pngParts(b).find((p) => p.type === "IDAT"); b[idat.off + 8 + 2] ^= 0xff; return b; }
function emptyPicture() { // transparent everywhere: no figure at all
  const w = 1024, h = 1024; const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  const row = Buffer.alloc(1 + w * 4, 0);
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk("IHDR", ihdr),
    chunk("IDAT", deflateSync(Buffer.concat(Array.from({ length: h }, () => row)))), chunk("IEND", Buffer.alloc(0))]);
}

test("closeout F03: header-only, truncated, damaged, wrong-size, opaque-RGBA and empty pictures are billed failures; try 2 delivers a real cut-out", async () => {
  const cases = [["header only", headerOnly], ["truncated", () => png(true, 3).subarray(0, 400)], ["damaged data (CRC)", badCrc],
    ["wrong size for the route", () => png(true, 4, 512, 512)], ["opaque RGBA", opaqueRgba], ["empty (no figure)", emptyPicture], ["a box with clear corners only", roundedCard]];
  let next = null;
  const t = await paidSetup({ fake: fakeOpenAI({ pngOf: () => next() }), amount: 1000, maxRequests: 40 });
  try {
    for (const [why, make] of cases) {
      next = make;
      const j1 = job({ route: "t-paid" });
      const r1 = await runBatch(batch([j1]), t.ctx);
      eq(r1[0].answer, "FAILED_OUTPUT", why + ": not delivered"); eq(r1[0].charged, true, why + ": but billed");
      next = () => png(true, ++jobN);
      const j2 = job({ ...j1, jobId: "job_" + randomBytes(16).toString("hex"), attempt: 2 }); j2.logicalKey = logicalKey(j2);
      const r2 = await runBatch(batch([j2]), t.ctx);
      eq(r2[0].answer, "DELIVERED", why + ": try 2 delivers a real cut-out"); eq(r2[0].asset.width, 1024, "its real size");
    }
    eq(Number((await t.j.su.query("select count(*) n from fin.ledger where type = 'SETTLE'")).rows[0].n), cases.length * 2, "every try settled (billed)");
    await t.sound();
  } finally { await t.j.close(); }
});

/** Rewrites rows [from..] of an export so the chain is hash-consistent again (a forged but well-chained journal). */
function rechain(rows, from) {
  for (let k = from; k < rows.length; k++) {
    rows[k].prev_hash = k === 0 ? "0".repeat(64) : rows[k - 1].hash;
    rows[k].hash = createHash("sha256").update(canon(rows[k]), "utf8").digest("hex");
  }
  return rows;
}

test("closeout F04: the independent replay re-checks every INTENT_FX itself (worst case, previous fields, status, freshness, rate band) on hash-consistent forged journals", async () => {
  const t = await paidSetup();
  try {
    const jb = job({ route: "t-paid" });
    await t.j.admin.query("select fin.freeze(null, 'test: owner looks first')");
    await runBatch(batch([jb]), { ...t.ctx, fx: { rate: "1.1600", date: plusDays(todayStr(), -4) } });
    await t.j.admin.query("select fin.unfreeze(null, 'test: owner done')");
    await t.db.query("set fin.clock_offset = '1 day'");
    const r1 = await runBatch(batch([{ ...jb, jobId: "job_" + randomBytes(16).toString("hex") }]), { ...t.ctx, fx: { rate: "1.1700", date: todayStr() } });
    eq(r1[0].answer, "DELIVERED", "a legal refresh, then bought");
    const base = await exportRows(t.j.admin);
    eq(verifyExport(base).ok, true, "the real chain verifies"); rebuild(base);
    const at = base.findIndex((r) => r.type === "INTENT_FX");
    const forge = (edit) => {
      const rows = base.map((r) => ({ ...r }));
      const p = JSON.parse(rows[at].payload_text);
      const out = edit(p, rows[at]) ?? p;
      rows[at].payload_text = JSON.stringify(out);
      rechain(rows, at);
      eq(verifyExport(rows).ok, true, "the forged chain is hash-consistent");
      return rows;
    };
    const p0 = JSON.parse(base[at].payload_text);
    const bad = [
      ["worst case one cent low", (p, r) => { r.amount = String(Number(r.amount) - 1); p.worst_cents = Number(r.amount); }],
      ["previous rate not the intent's", (p) => { p.old_fx_rate = 1.2; }],
      ["previous date not the intent's", (p) => { p.old_fx_date = plusDays(todayStr(), -3); }],
      ["previous worst not the intent's", (p) => { p.old_worst_cents = 1; }],
      ["a rate jump above 15 %", (p, r) => { p.fx_rate = 1.4; r.amount = "18"; p.worst_cents = 18; }],
      ["a date after the entry was written", (p) => { p.fx_date = plusDays(todayStr(), 3); }],
      ["a date too old when written", (p) => { p.fx_date = plusDays(todayStr(), -9); }],
      ["not a real calendar date", (p) => { p.fx_date = "2026-02-30"; }],
      ["a rate that is not a decimal", (p) => { p.fx_rate = "1e0"; }],
    ];
    for (const [why, edit] of bad) {
      let threw = null; try { rebuild(forge(edit)); } catch (e) { threw = e; }
      ok(threw && /illegal exchange-rate refresh/.test(threw.message), why + ": refused by the replay (" + threw?.message + ")");
    }
    void p0;
    // An INTENT_FX appended (well chained) for an intent that is already DONE.
    const rows = base.map((r) => ({ ...r }));
    const last = rows[rows.length - 1];
    rows.push({ ...rows[at], seq: String(Number(last.seq) + 1), at: last.at });
    rechain(rows, rows.length - 1);
    eq(verifyExport(rows).ok, true, "hash-consistent");
    let threw = null; try { rebuild(rows); } catch (e) { threw = e; }
    ok(threw && /intent is DONE/.test(threw.message), "a refresh for a finished intent is refused by the replay (" + threw?.message + ")");
  } finally { await t.db.query("reset fin.clock_offset").catch(() => {}); await t.j.close(); }
});

test("closeout F05: the ECB reader parses the XML strictly (structure, date-rate binding, real dates); comments and malformed files give no rate", async () => {
  const doc = (inner) => `<?xml version="1.0" encoding="UTF-8"?>
<gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01" xmlns="http://www.ecb.int/vocabulary/2002-08-01/eurofxref">
	<gesmes:subject>Reference rates</gesmes:subject>
	<gesmes:Sender>
		<gesmes:name>European Central Bank</gesmes:name>
	</gesmes:Sender>
	<Cube>
${inner}
	</Cube>
</gesmes:Envelope>`;
  const day = (d, body) => `		<Cube time='${d}'>\n${body}\n		</Cube>`;
  const usd = (r) => `			<Cube currency='USD' rate='${r}'/>`;
  const jpy = `			<Cube currency='JPY' rate='160.12'/>`;
  const f = (body) => async () => ({ ok: true, status: 200, text: async () => body });
  const good = await ecbUsdRate(f(doc(day("2026-12-15", usd("1.1702") + "\n" + jpy))));
  eq(good.rate, "1.1702", "the real format"); eq(good.date, "2026-12-15", "its date");
  const swapped = await ecbUsdRate(f(doc(day("2026-12-15", `			<Cube rate='1.1702' currency='USD'/>\n` + jpy))));
  eq(swapped.rate, "1.1702", "attribute order does not matter");
  const bad = [
    ["USD only inside a comment", doc(day("2026-12-15", jpy) + "\n<!-- " + usd("1.17") + " -->")],
    ["a commented-out day", doc("<!-- " + day("2026-12-14", usd("1.9")) + " -->\n" + day("2026-12-15", usd("1.17")))],
    ["USD outside the dated cube", doc(day("2026-12-15", jpy) + "\n" + usd("1.17"))],
    ["not a real date", doc(day("2026-02-30", usd("1.17")))],
    ["unclosed element", doc(day("2026-12-15", usd("1.17"))).replace("</gesmes:Envelope>", "")],
    ["mismatched closing tag", doc(day("2026-12-15", usd("1.17"))).replace("</gesmes:Sender>", "</gesmes:Senders>")],
    ["two USD rates in one day", doc(day("2026-12-15", usd("1.17") + "\n" + usd("1.18")))],
    ["a rate in exponent form", doc(day("2026-12-15", usd("1.17e0")))],
    ["a DOCTYPE", doc(day("2026-12-15", usd("1.17"))).replace("<gesmes:Envelope", "<!DOCTYPE x>\n<gesmes:Envelope")],
    ["CDATA", doc(day("2026-12-15", usd("1.17") + "<![CDATA[x]]>"))],
    ["a duplicated attribute", doc(day("2026-12-15", `			<Cube currency='USD' rate='1.17' rate='1.9'/>`))],
    ["a day cube nested too deep", doc(`<Cube>${day("2026-12-15", usd("1.17"))}</Cube>`)],
    ["text where a cube belongs", doc(day("2026-12-15", "rate 1.17 " + usd("1.17")))],
  ];
  for (const [why, body] of bad) await rejects(ecbUsdRate(f(body)), /ECB/, why);
});

test("closeout F06: the Deno tool is installed from a tracked, integrity-pinned lockfile", async () => {
  const fs = await import("node:fs");
  const url = (p) => new URL("../deno-tool/" + p, import.meta.url);
  const lock = JSON.parse(fs.readFileSync(url("package-lock.json"), "utf8"));
  const pkg = JSON.parse(fs.readFileSync(url("package.json"), "utf8"));
  eq(pkg.dependencies?.deno ?? pkg.devDependencies?.deno, "2.9.9", "deno pinned exactly");
  const entries = Object.entries(lock.packages ?? {}).filter(([k]) => k);
  ok(entries.length >= 1, "lockfile lists packages");
  ok(entries.every(([, v]) => /^sha512-/.test(v.integrity ?? "")), "every package has a sha512 integrity hash");
  eq(lock.packages["node_modules/deno"]?.version, "2.9.9", "the locked deno is 2.9.9");
});

await run("p5-picb");

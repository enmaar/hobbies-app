// P5-PICa (D300-D306): the in-app picture gateway's core (finance/app-gateway.mjs) against the mock providers on a
// disposable journal, logged in as the new fin_app_gateway role. Free and offline (the harness fails the file on any
// real network call). Runs under Node AND under Deno (the Edge Function runtime): `deno run -A finance/tests/p5-pic.test.mjs`.
// Every case is one acceptance point of the design (§7).
import { createHash, generateKeyPairSync, createSign, randomBytes } from "node:crypto";
import { Buffer } from "node:buffer";
import { freshJournal, test, run, eq, ok, rejects, approve, connect } from "./harness.mjs";
import { upgrade, isUpgraded, contractProblems } from "../upgrade.mjs";
import { exportRows, verifyExport, compareWithLive } from "../verify.mjs";
import { parseJobBatch, logicalKey, loadRoutes, productMock, runBatch } from "../product.mjs";
import { handle, canonical, derToRaw, verifyInstall, KEEP_DAYS, REAL_APP } from "../app-gateway.mjs";

const FX = { rate: "1.1600", date: new Date().toISOString().slice(0, 10) };
const ROUTES = loadRoutes();
const HISTORY = "h" + "89abcdef0123456789abcdef";
const OWNER = "00000000-0000-4000-8000-000000000001";
const TOKEN = "eyJ" + "a".repeat(60);
const runId = (globalThis.Deno ? "d" : "n") + String(globalThis.process?.pid ?? 0);
let dbN = 0;
let jobN = 0;

function job(o = {}) {
  const j = { jobId: "job_" + randomBytes(16).toString("hex"), logicalKey: "", category: "hero", targetAsset: "hero.portrait" + (++jobN),
    targetVersion: 1, entitlementRef: "ent_pic:" + jobN, history: HISTORY, identityVersion: 1, canonVersion: 1, profile: "std",
    ordinal: 1, privacy: "ORDINARY", route: "mock-hero", priority: 0, attempt: 1, ...o };
  j.logicalKey = logicalKey(j);
  return j;
}
const batchText = (jobs, app = REAL_APP) => JSON.stringify({ formatVersion: 1, kind: "hobbies-gen-jobs", app, history: HISTORY, jobs });

/** The phone's install key (an Android Keystore key on the phone; a software key here) and its signed requests. */
function installKey() {
  const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  return { spki: publicKey.export({ type: "spki", format: "der" }).toString("base64"), privateKey };
}

/** An in-memory storage bucket with object ages (the Supabase private bucket in the real function). */
function memoryBucket(now) {
  const m = new Map();
  let failing = false;
  return {
    m,
    async get(sha) { return m.get(sha)?.bytes ?? null; },
    async exists(sha) { if (failing) throw new Error("storage 503 (test)"); return m.has(sha); },
    fail(v) { failing = v; },
    async put(sha, bytes) { m.set(sha, { bytes, at: now() }); },
    async remove(sha) { m.delete(sha); },
    async signedUrl(sha, s) { return `https://storage.invalid/sign/gen-results/${sha}?token=SIGNED${randomBytes(8).toString("hex")}&s=${s}`; },
    async expired(days) { return [...m].filter(([, v]) => now() - v.at > days * 86_400_000).map(([k]) => k); },
  };
}

async function setup({ operational = false, scripts = {}, routes = ROUTES, amount = 3000 } = {}) {
  const j = await freshJournal(`p5pic_${runId}_${++dbN}`);
  const db = await j.as("fin_app_gateway");
  if (operational) await j.admin.query("select fin.operational_start('test: go live')");
  let clock = Date.now();
  const now = () => clock;
  const bucket = memoryBucket(now);
  const approvals = {}; const providers = {};
  for (const r of routes.routes.filter((x) => x.approved && !x.paid)) {
    approvals[r.id] = await approve(j.admin, { account: operational ? "OPERATIONAL" : "INITIAL/LAB", amount: operational ? 2000 : amount,
      maxRequest: 500, maxRequests: 100, maxAttempts: 2, standing: operational, categories: [r.category], provider: r.provider_account, model: r.model });
    providers[r.provider_account + "/" + r.model] ??= productMock(r.model, scripts[r.provider_account] ?? [],
      { get: (s) => bucket.m.get(s)?.bytes, set: (s, b) => bucket.put(s, b) }, r.provider_account);
  }
  const key = installKey();
  const logs = [];
  const env = { OWNER_USER_ID: OWNER, PICTURES_ENABLED: "1", APP_INSTALL_KEY: key.spki };
  const deps = { db, routes, approvals, fx: FX, worker: "app-gw-" + dbN, timeoutMs: 500, bucket, env, now, log: (l) => logs.push(l),
    providerFor: (r) => providers[r.provider_account + "/" + r.model],
    userOf: async (t) => (t === TOKEN ? OWNER : t === "eyJ" + "b".repeat(60) ? "someone-else" : null) };
  const calls = () => Object.values(providers).reduce((n, p) => n + p.calls, 0);
  /** Sends one action the way the phone does (owner login + install-key signature), or with [o] overrides. */
  const send = async (body, o = {}) => {
    const raw = Buffer.from(typeof body === "string" ? body : JSON.stringify(body));
    const time = String(o.time ?? now());
    const nonce = o.nonce ?? randomBytes(16).toString("hex");
    const signer = o.privateKey ?? key.privateKey;
    const sig = createSign("SHA256").update(canonical(time, nonce, createHash("sha256").update(raw).digest("hex"))).sign(signer).toString("base64");
    const headers = { "content-type": "application/json", authorization: "Bearer " + (o.token ?? TOKEN) };
    if (!o.unsigned) Object.assign(headers, { "x-hobbies-time": time, "x-hobbies-nonce": nonce, "x-hobbies-signature": sig });
    const res = await handle(new Request("https://gw.invalid/pictures-gateway", { method: o.method ?? "POST", headers, body: o.method === "GET" ? undefined : raw }), deps);
    const out = await res.json();
    return { status: res.status, ...out, results: out.results ? JSON.parse(out.results).results : undefined };
  };
  const intents = async () => Number((await j.admin.query("select count(*) n from fin.v_intent")).rows[0].n);
  const sound = async () => {
    const rows = await exportRows(j.admin);
    eq(verifyExport(rows).ok, true, "chain verifies independently");
    eq((await compareWithLive(j.admin, rows)).length, 0, "rebuild equals live");
  };
  return { j, db, deps, env, bucket, send, calls, intents, sound, logs, key, tick: (ms) => { clock += ms; } };
}

// ------------------------------------------------------------------------------------------------ who may ask (AC 2, 11)

test("install key: the owner's login without the app's install key (web, connector, Hobbies Test) is refused; nothing reserved or sent", async () => {
  const t = await setup();
  try {
    const ask = { action: "ask", batch: batchText([job()]) };
    eq((await t.send(ask, { unsigned: true })).status, 403, "no signature (the web version / connector)");
    eq((await t.send(ask, { privateKey: installKey().privateKey })).status, 403, "another install's key (Hobbies Test is never registered)");
    eq((await t.send(ask, { time: Date.now() - 6 * 60_000 })).status, 403, "a stale signature");
    eq((await t.send(ask, { nonce: "short" })).status, 403, "a bad nonce");
    eq((await t.send(ask, { token: "eyJ" + "b".repeat(60) })).status, 401, "a foreign login");
    eq((await t.send(ask, { token: "not-a-token" })).status, 401, "no usable login");
    eq((await t.send(ask, { method: "GET" })).status, 405, "GET");
    // A signed body that was changed afterwards (signature over other bytes): refused.
    const raw = JSON.stringify(ask);
    const time = String(Date.now()); const nonce = randomBytes(16).toString("hex");
    const sig = createSign("SHA256").update(canonical(time, nonce, createHash("sha256").update(raw).digest("hex"))).sign(t.key.privateKey).toString("base64");
    const tampered = raw.replace("hero.portrait", "hero.portraiu");
    const res = await handle(new Request("https://gw.invalid/x", { method: "POST", body: tampered,
      headers: { authorization: "Bearer " + TOKEN, "x-hobbies-time": time, "x-hobbies-nonce": nonce, "x-hobbies-signature": sig } }), t.deps);
    eq(res.status, 403, "a body changed after signing");
    eq(t.calls(), 0, "nothing sent"); eq(await t.intents(), 0, "nothing reserved");
    const good = await t.send(ask);
    eq(good.status, 200, "the real app (login + registered install key) is answered");
    eq(good.results[0].answer, "DELIVERED", "and gets its picture");
  } finally { await t.j.close(); }
});

test("refusals: Hobbies Test's batch, a PRIVATE job, an unknown route, an oversize body, a switched-off gateway: nothing reserved, nothing sent", async () => {
  const t = await setup();
  try {
    eq((await t.send({ action: "ask", batch: batchText([job()], "com.hobbies.tracker.test") })).status, 403, "the test app never uses this gateway");
    const priv = await t.send({ action: "ask", batch: batchText([job({ privacy: "PRIVATE" })]) });
    eq(priv.results[0].answer, "REFUSED", "a PRIVATE job never leaves the phone (refused twice: phone and gateway)");
    const unk = await t.send({ action: "ask", batch: batchText([job({ route: "openai-flare-medium" })]) });
    eq(unk.results[0].answer, "DEFERRED", "an unapproved (paid) route waits");
    const other = await t.send({ action: "ask", batch: batchText([job({ route: "nope-route" })]) });
    eq(other.results[0].answer, "DEFERRED", "an unknown route waits");
    eq((await t.send({ action: "ask", batch: batchText([job()]), extra: "x".repeat(1_100_000) })).status, 413, "oversize body");
    eq((await t.send({ action: "ask", batch: "{not json" })).status, 400, "a malformed batch");
    eq((await t.send({ action: "ask", batch: batchText([job()]), prompt: "free text" })).status, 400, "no free text beside the batch");
    eq((await t.send({ action: "teleport" })).status, 400, "unknown action");
    t.env.PICTURES_ENABLED = "0";
    eq((await t.send({ action: "ask", batch: batchText([job()]) })).status, 503, "the off switch stops everything");
    eq(t.calls(), 0, "nothing sent"); eq(await t.intents(), 0, "nothing reserved");
  } finally { await t.j.close(); }
});

test("closeout F07: category and attempt limits: a category its route doesn't serve, an unknown category, a third try: nothing reserved, nothing sent", async () => {
  const t = await setup();
  try {
    const wrong = await t.send({ action: "ask", batch: batchText([job({ category: "boss" })]) });          // boss on the hero route
    eq(wrong.status, 200, "answered"); eq(wrong.results[0].answer, "DEFERRED", "category/route mismatch waits");
    ok(/no approved route/.test(wrong.results[0].reason), "because no approved route serves it: " + wrong.results[0].reason);
    const unknown = await t.send({ action: "ask", batch: batchText([job({ category: "diary", route: "mock-hero" })]) });
    eq(unknown.status, 200, "answered"); eq(unknown.results[0].answer, "DEFERRED", "an unknown category waits");
    ok(/no approved route/.test(unknown.results[0].reason), "same reason: " + unknown.results[0].reason);
    const third = await t.send({ action: "ask", batch: batchText([job({ attempt: 3 })]) });
    eq(third.status, 400, "a third try is refused at the door"); ok(/bad attempt/.test(third.error), third.error);
    eq(t.calls(), 0, "nothing sent"); eq(await t.intents(), 0, "nothing reserved");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ duplicates (AC 3)

test("duplicates: two phones, a restart, a restored old save and a repeated send for one logical key: one intent, one charge, one stored picture", async () => {
  const t = await setup();
  try {
    const a = job();
    const first = await t.send({ action: "ask", batch: batchText([a]) });
    eq(first.results[0].answer, "DELIVERED", "delivered");
    const b = { ...a, jobId: "job_" + randomBytes(16).toString("hex") };   // a second phone / restored save plans the same request
    for (const j of [a, b, a]) {
      const r = await t.send({ action: "ask", batch: batchText([j]) });
      eq(r.results[0].answer, "DELIVERED", "the same picture again");
      eq(r.results[0].asset.sha256, first.results[0].asset.sha256, "the same bytes");
    }
    // Two asks at the same time.
    const both = await Promise.all([t.send({ action: "ask", batch: batchText([a]) }), t.send({ action: "ask", batch: batchText([b]) })]);
    ok(both.every((r) => r.results[0].answer === "DELIVERED"), "parallel asks get the same result");
    eq(t.calls(), 1, "one provider call"); eq(await t.intents(), 1, "one intent");
    eq(t.bucket.m.size, 1, "one stored picture");
    await t.sound();
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ timeout (AC 4)

test("timeout: UNCERTAIN, the sweep keeps it held, asking again never re-sends", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    const a = job();
    eq((await t.send({ action: "ask", batch: batchText([a]) })).results[0].answer, "UNCERTAIN", "no answer in time");
    for (let i = 0; i < 3; i++) eq((await t.send({ action: "ask", batch: batchText([a]) })).results[0].answer, "UNCERTAIN", "still held");
    const t2 = { ...a, attempt: 2 }; t2.logicalKey = logicalKey(t2);
    eq((await t.send({ action: "ask", batch: batchText([t2]) })).results[0].answer, "UNCERTAIN", "try 2 waits while try 1 is held");
    eq(t.calls(), 1, "sent once");
    const held = (await t.j.admin.query("select count(*) n from fin.v_attempt where state = 'HELD'")).rows[0].n;
    eq(Number(held), 1, "held at its worst case");
    await t.sound();
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ caps and the in-app raise (AC 5)

const PRICEY = structuredClone(ROUTES);
for (const r of PRICEY.routes) if (!r.paid) r.dims = [{ name: "image", price: "2.60", max: "1" }];   // ~2.72 EUR worst case (with VAT)

test("caps: EUR 8 notice, a full month defers (same key later), the owner's tap raises to 15 (never 25, never a stale or other-month tap)", async () => {
  const t = await setup({ operational: true, routes: PRICEY, scripts: { "mock-provider": Array(8).fill({ kind: "ok", cost: "2.60" }) } });
  try {
    const jobs = [job(), job(), job(), job()];
    let r;
    for (const j of jobs.slice(0, 3)) { r = await t.send({ action: "ask", batch: batchText([j]) }); }
    ok(r.results[0].answer === "DELIVERED", "three pictures fit: " + JSON.stringify(r.results[0]));
    eq(r.budget.notice8, true, "the EUR 8 notice is on");
    eq(r.budget.ceilingCents, 1000, "standing EUR 10 month");
    const full = await t.send({ action: "ask", batch: batchText([jobs[3]]) });
    eq(full.results[0].answer, "DEFERRED", "the fourth does not fit: it waits, never dropped");
    eq(JSON.stringify(full.budget.offers), "[1200,1500,2000]", "the pop-up offers EUR 12 / 15 / 20");
    const month = full.budget.month;
    const raise = (cents, o = {}) => t.send({ action: "raise", newTotalCents: cents, shownMonth: o.month ?? month, tapAt: o.tapAt ?? Date.now() });
    eq((await raise(2500)).status, 409, "EUR 25 is refused by the database");
    eq((await raise(1300)).status, 409, "only the offered amounts");
    eq((await raise(1500, { tapAt: Date.now() - 11 * 60_000 })).status, 409, "a tap older than 10 minutes asks again");
    const [y, m] = month.split("-").map(Number);
    const next = m === 12 ? `${y + 1}-01` : `${y}-${String(m + 1).padStart(2, "0")}`;
    eq((await raise(1500, { month: next })).status, 409, "a pop-up shown for another month asks again");
    const ok15 = await raise(1500);
    eq(ok15.status, 200, "the owner's tap raises this month"); eq(ok15.budget.ceilingCents, 1500, "to EUR 15");
    eq((await raise(1200)).status, 409, "a lower amount is no raise");
    const later = await t.send({ action: "ask", batch: batchText([jobs[3]]) });
    eq(later.results[0].answer, "DELIVERED", "the waiting picture goes with the same key");
    const words = (await t.j.su.query("select actor, payload->>'owner_words' w from fin.ledger where type = 'RAISE'")).rows;
    eq(words.length, 1, "one raise booked"); eq(words[0].actor, "fin_app_gateway", "by the app gateway"); ok(/^app-owner-tap/.test(words[0].w), "marked as the owner's tap");
    eq((await raise(2000)).budget.ceilingCents, 2000, "up to EUR 20 total");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F05: the journal's month rollover: EUR 20 in this month is EUR 10 again next month, nothing committed; a waiting picture goes with its ORIGINAL key", async () => {
  const t = await setup({ operational: true, routes: PRICEY, scripts: { "mock-provider": Array(8).fill({ kind: "ok", cost: "2.60" }) } });
  // The journal's clock (fin._now, test mode only) goes to 22:00 on the LAST day of this month (Brussels), then to 02:00 on
  // the 1st. (A wait longer than the journal's 4-day exchange-rate limit is a known limit: see the report.)
  const shift = async (sql) => {
    const off = (await t.db.query(`select (${sql}) - now() as o`)).rows[0].o;
    const iv = typeof off === "string" ? off : Object.entries(off).map(([k, v]) => `${v} ${k}`).join(" ");
    await t.db.query(`set fin.clock_offset = '${iv}'`);
    return (await t.db.query("select to_char((now() + current_setting('fin.clock_offset')::interval) at time zone 'Europe/Brussels', 'YYYY-MM-DD') d")).rows[0].d;
  };
  try {
    const lastDay = await shift(`(date_trunc('month', now() at time zone 'Europe/Brussels') + interval '1 month' - interval '2 hours') at time zone 'Europe/Brussels'`);
    t.deps.fx = { ...t.deps.fx, date: lastDay };
    const jobs = [job(), job(), job(), job()];
    for (const j of jobs.slice(0, 3)) await t.send({ action: "ask", batch: batchText([j]) });
    const full = await t.send({ action: "ask", batch: batchText([jobs[3]]) });
    eq(full.results[0].answer, "DEFERRED", "this month is full: the fourth waits: " + JSON.stringify(full.results[0]));
    const before = await t.send({ action: "budget" });
    ok(before.budget.committedCents > 0, "money committed this month");
    eq(before.budget.spentCents + before.budget.reservedCents + before.budget.heldCents + before.budget.otherCents, before.budget.committedCents, "F06: the breakdown adds up");
    const r20 = await t.send({ action: "raise", newTotalCents: 2000, shownMonth: before.budget.month, tapAt: Date.now() + 0 });
    eq(r20.status, 409, "the phone's tap time is checked against the journal clock (here 'now' is hours off): asks again");
    const r20b = await t.send({ action: "raise", newTotalCents: 2000, shownMonth: before.budget.month,
      tapAt: new Date((await t.db.query("select now() + current_setting('fin.clock_offset')::interval n")).rows[0].n).getTime() });
    eq(r20b.budget.ceilingCents, 2000, "raised to EUR 20 for this month");
    await shift(`(date_trunc('month', now() at time zone 'Europe/Brussels') + interval '1 month' + interval '2 hours') at time zone 'Europe/Brussels'`);
    const next = await t.send({ action: "budget" });
    ok(next.budget.month !== before.budget.month, "a new month: " + next.budget.month);
    eq(next.budget.ceilingCents, 1000, "the standing EUR 10 again (a raise is for its own month only)");
    eq(next.budget.committedCents, 0, "nothing committed yet");
    eq((await t.send({ action: "raise", newTotalCents: 1500, shownMonth: before.budget.month, tapAt: Date.now() + 0 })).status, 409, "last month's pop-up asks again");
    const later = await t.send({ action: "ask", batch: batchText([jobs[3]]) });
    eq(later.results[0].answer, "DELIVERED", "the waiting picture goes in the new month: " + JSON.stringify(later.results[0]));
    eq(await t.intents(), 4, "under its original key: no new intent");
    eq((await t.send({ action: "budget" })).budget.committedCents > 0, true, "booked in the new month");
    await t.sound();
  } finally { await t.db.query("reset fin.clock_offset").catch(() => {}); await t.j.close(); }
});

test("the in-app raise: never before the operational start; the month always comes from the database clock", async () => {
  const t = await setup();
  try {
    const month = (await t.j.admin.query("select fin.brussels_month(now()) m")).rows[0].m;
    const r = await t.send({ action: "raise", newTotalCents: 1500, shownMonth: month, tapAt: Date.now() });
    eq(r.status, 409, "not operational yet"); ok(/not operational/.test(r.error), "says why");
    await rejects(t.db.query("select fin.app_month_raise(1500, '2026-13', now(), 'x')"), /month must be/, "a bad month");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ bad output (AC 6)

test("bad output: rejected, the charge stays booked, at most 2 tries", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "bad_output" }, { kind: "bad_output" }] } });
  try {
    const a = job();
    const r1 = await t.send({ action: "ask", batch: batchText([a]) });
    eq(r1.results[0].answer, "FAILED_OUTPUT", "damaged picture"); eq(r1.results[0].charged, true, "billed");
    const t2 = { ...a, attempt: 2 }; t2.logicalKey = logicalKey(t2);
    eq((await t.send({ action: "ask", batch: batchText([t2]) })).results[0].answer, "FAILED_OUTPUT", "try 2 also damaged");
    eq(t.calls(), 2, "two tries, never a third");
    await t.sound();
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ server copies (AC 7)

test("server copy: a 5-minute link only for this job's picture; ack removes it; afterwards NOTHING is bought again from missing bytes", async () => {
  const t = await setup();
  try {
    const a = job();
    const got = (await t.send({ action: "ask", batch: batchText([a]) })).results[0];
    const sha = got.asset.sha256;
    const st = await t.send({ action: "status", logicalKey: a.logicalKey, sha256: sha });
    eq(st.status, 200, "a link"); eq(st.seconds, 300, "5 minutes");
    eq((await t.send({ action: "status", logicalKey: a.logicalKey, sha256: "f".repeat(64) })).status, 404, "never another picture");
    eq((await t.send({ action: "ack", logicalKey: job().logicalKey, sha256: sha })).status, 404, "ack only for its own job");
    eq((await t.send({ action: "ack", logicalKey: a.logicalKey, sha256: sha })).acked, true, "acked");
    eq(t.bucket.m.size, 0, "the server copy is gone");
    const gone = await t.send({ action: "status", logicalKey: a.logicalKey, sha256: sha });
    eq(gone.status, 410, "status says gone"); eq(gone.gone, true, "explicitly");
    // Asked again (a restore, a second phone) and try 2: answered from the journal, never a paid try.
    eq((await t.send({ action: "ask", batch: batchText([a]) })).results[0].answer, "UNCERTAIN", "bytes gone: never re-sent");
    const t2 = { ...a, attempt: 2 }; t2.logicalKey = logicalKey(t2);
    const r2 = (await t.send({ action: "ask", batch: batchText([t2]) })).results[0];
    eq(r2.answer, "UNCERTAIN", "try 2 waits for try 1's picture"); ok(/try 2 waits/.test(r2.reason), "says so");
    eq(t.calls(), 1, "one provider call ever"); eq(await t.intents(), 1, "no new intent");
    await t.sound();
  } finally { await t.j.close(); }
});

test("review A-1: a storage outage on status is a gateway error (500), never 'gone' (410)", async () => {
  const t = await setup();
  try {
    const a = job();
    const sha = (await t.send({ action: "ask", batch: batchText([a]) })).results[0].asset.sha256;
    t.bucket.fail(true);
    const st = await t.send({ action: "status", logicalKey: a.logicalKey, sha256: sha });
    eq(st.status, 500, "an error, so the phone waits"); eq(st.gone, undefined, "never gone");
    t.bucket.fail(false);
    eq((await t.send({ action: "status", logicalKey: a.logicalKey, sha256: sha })).status, 200, "the copy is still there");
  } finally { await t.j.close(); }
});

test(`server copy never acked: removed after ${KEEP_DAYS} days; then never bought again`, async () => {
  const t = await setup();
  try {
    const a = job();
    await t.send({ action: "ask", batch: batchText([a]) });
    t.tick((KEEP_DAYS - 1) * 86_400_000);
    await t.send({ action: "budget" });
    eq(t.bucket.m.size, 1, "kept within the limit");
    t.tick(2 * 86_400_000);
    // The signature carries the phone's (moved) clock too.
    await t.send({ action: "budget" });
    eq(t.bucket.m.size, 0, "removed after the limit");
    eq((await t.send({ action: "ask", batch: batchText([a]) })).results[0].answer, "UNCERTAIN", "never bought again");
    eq(t.calls(), 1, "one call");
  } finally { await t.j.close(); }
});

test("cancel through the gateway: a delivered try is never undone; a fresh key has nothing to cancel", async () => {
  const t = await setup();
  try {
    const a = job();
    await t.send({ action: "ask", batch: batchText([a]) });
    const c = await t.send({ action: "cancel", logicalKey: a.logicalKey });
    eq(c.cancelled, false, "kept"); eq(c.delivered, true, "it already arrived");
    const n = await t.send({ action: "cancel", logicalKey: job().logicalKey });
    eq(n.cancelled, true, "a key never asked: nothing booked"); eq(n.sent, false, "nothing sent"); eq(n.nothing, true, "says nothing was there");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ logs (AC 8)

test("logs: no prompt text, key, login token, signature or signed link ever reaches a log line", async () => {
  const t = await setup();
  try {
    const a = job();
    const got = (await t.send({ action: "ask", batch: batchText([a]) })).results[0];
    const link = await t.send({ action: "status", logicalKey: a.logicalKey, sha256: got.asset.sha256 });
    await t.send({ action: "ask", batch: batchText([a]) }, { unsigned: true });
    await t.send({ action: "raise", newTotalCents: 9999, shownMonth: "2026-01", tapAt: 1 });
    await t.send({ action: "ack", logicalKey: a.logicalKey, sha256: got.asset.sha256 });
    const all = t.logs.join("\n");
    ok(t.logs.length >= 4, "something was logged");
    for (const bad of [TOKEN, t.key.spki.slice(0, 40), link.url, "SIGNED", a.entitlementRef, a.logicalKey, got.asset.sha256, "hero.portrait", "sk-"]) {
      ok(!all.includes(bad), "log leaks " + bad.slice(0, 12));
    }
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ journal upgrade + role (AC 9)

test("upgrade: a P4-13a journal with charges gets the app role and the raise; nothing moves; equal to a fresh install; once", async () => {
  const j = await freshJournal(`p5pic_${runId}_${++dbN}`, { preP5ForUpgradeTest: true });
  try {
    // A charge first (the lab's own role), as on Neon.
    const gw = await j.as("fin_gateway");
    const store = new Map();
    const approvals = { "mock-hero": await approve(j.admin, { categories: ["hero"], maxAttempts: 2 }) };
    const ctx = { db: gw, routes: ROUTES, approvals, store, fx: FX, worker: "lab", paidLab: false, providerFor: () => productMock("mock-image-1", [], store) };
    const b = parseJobBatch(batchText([job(), job()], "com.hobbies.tracker.test"));
    eq((await runBatch(b, ctx)).filter((r) => r.answer === "DELIVERED").length, 2, "two charges before the upgrade");
    const su = j.su;
    eq(await isUpgraded(su), false, "not yet");
    const before = (await exportRows(j.admin)).length;
    const up = await upgrade(su);
    eq(up.upgraded, true, "upgraded"); eq(up.from, "p413", "from the P4-13a stage"); eq(up.rows, before, "every row kept");
    eq((await contractProblems(su)).length, 0, "the contract equals a fresh install");
    eq((await upgrade(su)).already, true, "a second run changes nothing");
    await su.query("alter role fin_app_gateway login password 'throwaway-fin_app_gateway'");
    const app = await connect(j.name, "fin_app_gateway", "throwaway-fin_app_gateway");
    try {
      ok((await app.query("select fin.notices(fin.brussels_month(now())) n")).rows[0].n, "the app role reads its notices");
      for (const [sql, what] of [["select fin.approve('INITIAL/LAB', 1, 'mock-provider', 'mock-image-1', array['hero'], 1, 1, 1, now(), now() + interval '1 day', 'x', 'x', false)", "approve"],
        ["select fin.transfer('INITIAL/LAB', 'INITIAL/LAB', 1, 'x')", "transfer"], ["select fin.unfreeze(null, 'x')", "unfreeze"],
        ["select fin.dispose('fatt_x', 0, 'x')", "dispose"], ["select fin.operational_start('x')", "operational start"],
        ["select fin.raise_month('2026-12', 2000, 'x')", "the admin raise"]]) {
        await rejects(app.query(sql), /permission denied/, "fin_app_gateway may not " + what);
      }
    } finally { await app.end(); }
    await rejects(gw.query("select fin.app_month_raise(1500, '2026-12', now(), 'x')"), /permission denied/, "the lab gateway may not raise");
  } finally { await j.close(); }
});

test("upgrade from the oldest journal (P4-09b/P4-10) goes through both steps in one transaction", async () => {
  const j = await freshJournal(`p5pic_${runId}_${++dbN}`, { preP413ForUpgradeTest: true });
  try {
    const up = await upgrade(j.su);
    eq(up.upgraded, true, "upgraded"); eq(up.from, "pre", "from the first stage");
    eq((await contractProblems(j.su)).length, 0, "the full contract");
  } finally { await j.close(); }
});

test("shared fixture: the phone's canonical text and DER signature verify here (finance/fixtures/p5-pic)", async () => {
  const { readFileSync } = await import("node:fs");
  const f = JSON.parse(readFileSync(new URL("../fixtures/p5-pic/signed-request.json", import.meta.url), "utf8"));
  eq(canonical(f.time, f.nonce, createHash("sha256").update(f.body).digest("hex")), f.canonical, "same canonical text");
  const h = new Headers({ "x-hobbies-time": f.time, "x-hobbies-nonce": f.nonce, "x-hobbies-signature": f.signature });
  eq(await verifyInstall(h, new TextEncoder().encode(f.body), f.spki, Number(f.time)), true, "verifies");
  eq(await verifyInstall(h, new TextEncoder().encode(f.body + " "), f.spki, Number(f.time)), false, "another body does not");
  eq(await verifyInstall(h, new TextEncoder().encode(f.body), f.spki, Number(f.time) + 6 * 60_000), false, "too late");
});

test("the DER signature converter accepts Android's encoding and refuses junk", () => {
  const { privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  for (let i = 0; i < 20; i++) eq(derToRaw(createSign("SHA256").update("m" + i).sign(privateKey)).length, 64, "64 bytes");
  for (const junk of [new Uint8Array(0), new Uint8Array([0x30, 2, 2, 0]), new Uint8Array(80)]) {
    let threw = false; try { derToRaw(junk); } catch { threw = true; } ok(threw, "junk refused");
  }
});

await run(globalThis.Deno ? "p5-pic (deno)" : "p5-pic");
if (globalThis.Deno && globalThis.process?.exitCode) Deno.exit(1);

// P4-13a (D154): the generation queue's money core, against the mock providers on a disposable journal. Free, offline:
// the harness fails the file if a real network call happens. Every case is one acceptance point of the P4-13a design.
import { readFileSync } from "node:fs";
import { createHash, randomBytes } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects, approve, balance, today, connect } from "./harness.mjs";
import { install } from "../install.mjs";
import { Gateway } from "../gateway.mjs";
import { reconcile } from "../reconcile.mjs";
import { exportRows, verifyExport, compareWithLive, cents } from "../verify.mjs";
import { upgrade, isUpgraded } from "../upgrade.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { parseJobBatch, logicalKey, entitlementHash, loadRoutes, checkRoutes, productMock, runBatch, cancelJob, pngInfo, MOCK_ACCOUNTS, resultBatch, mockPng } from "../product.mjs";

const FX = { rate: "1.1600", date: today() };
const ROUTES = loadRoutes();
const HISTORY = "h" + "0123456789abcdef01234567";
let dbN = 0;
const dbName = () => `p413_${process.pid}_${++dbN}`;
let jobN = 0;

function job(o = {}) {
  const j = { jobId: "job_" + randomBytes(16).toString("hex"), logicalKey: "", category: "hero", targetAsset: "hero.portrait" + (++jobN),
    targetVersion: 1, entitlementRef: "ent_test:" + jobN, history: HISTORY, identityVersion: 1, canonVersion: 1, profile: "std",
    ordinal: 1, privacy: "ORDINARY", route: "mock-hero", priority: 0, attempt: 1, ...o };
  j.logicalKey = logicalKey(j);
  return j;
}
const batch = (jobs, app = "com.hobbies.tracker.test") => parseJobBatch(JSON.stringify({ formatVersion: 1, kind: "hobbies-gen-jobs", app, history: HISTORY, jobs }));

/** A journal with an owner approval per mock route (the mock accounts' own approvals) and a product context. */
async function setup({ scripts = {}, routes = ROUTES, account = "INITIAL/LAB", amount = 3000, maxRequest = 500, operational = false } = {}) {
  const j = await freshJournal(dbName());
  const gw = await j.as("fin_gateway");
  if (operational) await j.admin.query("select fin.operational_start('test: go live')");
  const approvals = {};
  const providers = {};
  const store = new Map();
  for (const r of routes.routes.filter((x) => x.approved && !x.paid)) {
    approvals[r.id] = await approve(j.admin, { account, amount, maxRequest, maxRequests: 100, maxAttempts: 2, standing: operational,
      categories: [r.category], provider: r.provider_account, model: r.model });
    providers[r.provider_account + "/" + r.model] ??= productMock(r.model, scripts[r.provider_account] ?? [], store, r.provider_account);
  }
  const ctx = { db: gw, routes, approvals, store, fx: FX, worker: "w-" + dbN, paidLab: false, down: new Set(),
    providerFor: (r) => providers[r.provider_account + "/" + r.model] };
  const calls = () => Object.values(providers).reduce((n, p) => n + p.calls, 0);
  const sound = async () => {
    const rows = await exportRows(j.admin);
    eq(verifyExport(rows).ok, true, "chain verifies independently");
    eq((await compareWithLive(j.admin, rows)).length, 0, "rebuild equals live");
  };
  return { j, gw, ctx, providers, calls, sound, store };
}

// ------------------------------------------------------------------------------------------------ wire and routes

test("golden fixture: the phone's job batch parses, every key recomputes, and the result batch has the agreed shape", () => {
  const text = readFileSync(new URL("../fixtures/p4-13/job-batch.v1.json", import.meta.url), "utf8");
  const b = parseJobBatch(text);
  eq(b.jobs.length, 3, "three jobs");
  eq(b.jobs[0].logicalKey, "gen:hero:ast_hero.portrait:" + entitlementHash("ent_hero:level-5") + ":" + b.history + ":1:1:std:t1#1", "key layout");
  eq(entitlementHash("ent_hero:level-5"), "a4d2fd6d535fcf8c", "entitlement hash is pinned (the phone's test pins the same value)");
  const res = JSON.parse(readFileSync(new URL("../fixtures/p4-13/result-batch.v1.json", import.meta.url), "utf8"));
  eq(res.kind, "hobbies-gen-results", "result kind");
  eq(resultBatch(res.results), readFileSync(new URL("../fixtures/p4-13/result-batch.v1.json", import.meta.url), "utf8").trimEnd(), "same bytes as the writer");
});

test("a bad job batch is refused as a whole: extra field, other history, wrong key, third try, duplicate, unknown app", () => {
  const good = JSON.parse(readFileSync(new URL("../fixtures/p4-13/job-batch.v1.json", import.meta.url), "utf8"));
  const bad = (f, re, what) => { const b = structuredClone(good); f(b); let e; try { parseJobBatch(JSON.stringify(b)); } catch (x) { e = x; } ok(e && re.test(e.message), what + ": " + e?.message); };
  bad((b) => { b.jobs[0].extra = 1; }, /missing or extra/, "extra field");
  bad((b) => { b.jobs[0].entitlementRef = "ent_a..b"; }, /'\.\.'/, "'..' in an entitlement (same rule as the phone)");
  bad((b) => { delete b.jobs[0].priority; }, /missing or extra/, "missing field");
  bad((b) => { b.extra = 1; }, /unexpected fields/, "extra top-level field");
  bad((b) => { b.jobs[0].history = "h" + "f".repeat(24); }, /another save history/, "other history");
  bad((b) => { b.jobs[0].ordinal = 2; }, /logical key does not match/, "key mismatch");
  bad((b) => { b.jobs[0].attempt = 3; }, /attempt/, "third try");
  bad((b) => { b.jobs.push(structuredClone(b.jobs[0])); }, /duplicate/, "duplicate");
  bad((b) => { b.app = "com.example"; }, /unknown app/, "unknown app");
  bad((b) => { b.formatVersion = 3; }, /unsupported/, "newer format");
  // P5-PICb2 (D661): version 2 exists now, but it is a whole-batch version whose jobs each carry a brief: these don't.
  bad((b) => { b.formatVersion = 2; }, /missing or extra/, "a v1 batch relabelled as v2");
  bad((b) => { b.jobs[0].privacy = "SECRET"; }, /privacy/, "unknown privacy");
});

test("the route table: free routes are mocks, paid routes are never mocks, every dimension is priced and bounded", () => {
  ok(ROUTES.routes.find((r) => r.id === "openai-flare-medium" && r.paid && !r.approved), "the paid route is listed but NOT approved");
  const t = () => structuredClone(ROUTES);
  const bad = (f, re, what) => { const x = t(); f(x); let e; try { checkRoutes(x); } catch (y) { e = y; } ok(e && re.test(e.message), what + ": " + e?.message); };
  bad((x) => { x.routes[0].provider_account = "openai:hobbies-lab"; }, /free route must be a mock/, "free non-mock");
  bad((x) => { x.routes[6].provider_account = "mock-provider"; }, /never paid/, "paid mock");
  bad((x) => { delete x.routes[0].dims[0].price; }, /unpriced or unbounded/, "unpriced");
  bad((x) => { x.routes[0].dims[0].max = "unlimited"; }, /unpriced or unbounded/, "unbounded");
  bad((x) => { x.routes[0].fallback = "mock-boss"; }, /fallback/, "fallback for another category");
  bad((x) => { x.routes[1].id = "mock-hero"; }, /duplicate/, "duplicate id");
  eq(MOCK_ACCOUNTS.length, 2, "two mock accounts");
});

// ------------------------------------------------------------------------------------------------ the run

test("a hero job is delivered once: a real checked picture, a receipt, and asking again sends nothing", async () => {
  const t = await setup();
  try {
    const j1 = job();
    const [r] = await runBatch(batch([j1]), t.ctx);
    eq(r.answer, "DELIVERED", "delivered: " + r.reason);
    eq(r.charged, true, "charged (mock money)");
    ok(/^[0-9a-f]{64}$/.test(r.asset.sha256) && r.asset.source === "gen:" + r.asset.sha256, "content address");
    eq(r.asset.width, 64, "width"); eq(r.asset.mime, "image/png", "mime");
    ok(pngInfo(t.store.get(r.asset.sha256)), "real PNG");
    ok(r.receipt.journalSeq > 0 && r.receipt.spentCents > 0, "receipt");
    const before = t.calls();
    for (let k = 0; k < 3; k++) {
      const [again] = await runBatch(batch([j1]), t.ctx);
      eq(again.answer, "DELIVERED", "asked again");
      eq(again.asset.sha256, r.asset.sha256, "same picture");
      eq(again.receipt.spentCents, r.receipt.spentCents, "same receipt");
    }
    eq(t.calls(), before, "no second provider call");
    await t.sound();
  } finally { await t.j.close(); }
});

test("two workers on the same job at once: one provider call, one intent, both end with the same picture", async () => {
  const t = await setup();
  try {
    const gw2 = await t.j.as("fin_gateway");
    const j1 = job();
    const b = batch([j1]);
    const [a, c] = await Promise.all([runBatch(b, t.ctx), runBatch(b, { ...t.ctx, db: gw2, worker: "w-other" })]);
    ok(["DELIVERED", "UNCERTAIN"].includes(a[0].answer) && ["DELIVERED", "UNCERTAIN"].includes(c[0].answer), `answers ${a[0].answer}/${c[0].answer}`);
    eq(t.calls(), 1, "one provider call");
    eq(Number((await t.gw.query("select count(*) n from fin.v_intent where logical_key = $1", [j1.logicalKey])).rows[0].n), 1, "one intent");
    const [again] = await runBatch(b, t.ctx);
    eq(again.answer, "DELIVERED", "settles to the picture");
    eq(t.calls(), 1, "still one call");
  } finally { await t.j.close(); }
});

test("a restored save or a new phone re-plans the job with a new job id: same key, same picture, nothing sent", async () => {
  const t = await setup();
  try {
    const j1 = job();
    const [r] = await runBatch(batch([j1]), t.ctx);
    const replanned = { ...j1, jobId: "job_" + randomBytes(16).toString("hex") };
    const [again] = await runBatch(batch([replanned]), t.ctx);
    eq(again.answer, "DELIVERED", "same result");
    eq(again.asset.sha256, r.asset.sha256, "same picture");
    eq(again.jobId, replanned.jobId, "answered for the new job id");
    eq(t.calls(), 1, "one call");
  } finally { await t.j.close(); }
});

test("a PRIVATE job never leaves the phone: refused by the runner AND by the journal itself", async () => {
  const t = await setup();
  try {
    const p = job({ privacy: "PRIVATE" });
    const [r] = await runBatch(batch([p]), t.ctx);
    eq(r.answer, "REFUSED", "refused");
    eq(t.calls(), 0, "nothing sent");
    eq(Number((await t.gw.query("select count(*) n from fin.v_intent")).rows[0].n), 0, "no intent");
    const route = ROUTES.routes.find((x) => x.id === "mock-hero");
    const row = { job_id: p.jobId, logical_key: p.logicalKey, category: "hero", target_asset: p.targetAsset, history: HISTORY,
      app: "com.hobbies.tracker.test", entitlement_ref: p.entitlementRef, privacy: "PRIVATE", profile: "std", ordinal: "1", try: "1" };
    await rejects(t.gw.query("select fin.create_job_intent($1,$2,$3,$4,$5)", [JSON.stringify(row), t.ctx.approvals["mock-hero"], JSON.stringify(route), FX.rate, FX.date]),
      /only ORDINARY/, "journal refuses PRIVATE");
    // The journal also re-checks the key against the job (a phone bug can't book one job's money on another key).
    const wrong = { ...row, privacy: "ORDINARY", target_asset: "someone.else" };
    await rejects(t.gw.query("select fin.create_job_intent($1,$2,$3,$4,$5)", [JSON.stringify(wrong), t.ctx.approvals["mock-hero"], JSON.stringify(route), FX.rate, FX.date]),
      /logical key does not match/, "journal refuses key mismatch");
  } finally { await t.j.close(); }
});

test("Hobbies Test can never reach a paid provider: the runner refuses, and the journal refuses even with an approval", async () => {
  const routes = structuredClone(ROUTES);
  routes.routes.find((r) => r.id === "openai-flare-medium").approved = true;   // pretend the owner approved it
  const t = await setup({ routes });
  try {
    const paid = routes.routes.find((r) => r.id === "openai-flare-medium");
    const apr = await approve(t.j.admin, { categories: ["hero"], provider: paid.provider_account, model: paid.model, maxRequest: 500 });
    const ctx = { ...t.ctx, approvals: { ...t.ctx.approvals, [paid.id]: apr }, paidLab: true };
    const p = job({ route: paid.id });
    const [r] = await runBatch(batch([p]), ctx);
    eq(r.answer, "REFUSED", "runner refuses test app on a paid route");
    eq(r.reason, "test mode never charges", "reason");
    const row = { job_id: p.jobId, logical_key: p.logicalKey, category: "hero", target_asset: p.targetAsset, history: HISTORY,
      app: "com.hobbies.tracker.test", entitlement_ref: p.entitlementRef, privacy: "ORDINARY", profile: "std", ordinal: "1", try: "1" };
    await rejects(t.gw.query("select fin.create_job_intent($1,$2,$3,$4,$5)", [JSON.stringify(row), apr, JSON.stringify(paid), FX.rate, FX.date]),
      /Hobbies Test job can only use the mock/, "journal refuses");
    // The real app on a paid route outside a paid lab run waits (DEFERRED), nothing sent, no intent.
    const [real] = await runBatch(batch([job({ route: paid.id })], "com.hobbies.tracker"), { ...ctx, paidLab: false });
    eq(real.answer, "DEFERRED", "real app outside a paid lab run waits");
    eq(Number((await t.gw.query("select count(*) n from fin.v_intent")).rows[0].n), 0, "no intent");
  } finally { await t.j.close(); }
});

test("an unapproved route, a route for another category, or a route without an envelope waits; nothing is booked", async () => {
  const t = await setup();
  try {
    const out = await runBatch(batch([
      job({ route: "openai-flare-medium" }),                   // listed, not approved
      job({ route: "mock-boss" }),                             // a boss route for a hero job
      job({ route: "no-such-route" }),
    ], "com.hobbies.tracker"), t.ctx);
    for (const r of out) eq(r.answer, "DEFERRED", "waits: " + r.reason);
    const noEnv = await runBatch(batch([job({ route: "mock-hero" })], "com.hobbies.tracker"), { ...t.ctx, approvals: {} });
    eq(noEnv[0].answer, "DEFERRED", "no envelope");
    eq(t.calls(), 0, "nothing sent");
    eq(Number((await t.gw.query("select count(*) n from fin.v_intent")).rows[0].n), 0, "no intent");
  } finally { await t.j.close(); }
});

test("priority: hero, then boss victories, then companion evolutions; a too-small budget defers the rest, never drops them", async () => {
  // One request fits: worst case of a mock request is 5 cents; the approval allows 3 requests in total.
  const t = await setup();
  try {
    const cap = await approve(t.j.admin, { categories: ["hero", "boss", "companion"], maxRequests: 1, maxRequest: 500 });
    const approvals = { "mock-hero": cap, "mock-boss": cap, "mock-companion": cap };
    const jobs = [job({ category: "companion", route: "mock-companion", priority: 2 }), job({ category: "boss", route: "mock-boss", priority: 1 }), job({ priority: 0 })];
    const out = await runBatch(batch(jobs), { ...t.ctx, approvals });
    eq(out.map((r) => r.jobId).join(), [jobs[2], jobs[1], jobs[0]].map((x) => x.jobId).join(), "hero first, boss, then companion");
    eq(out[0].answer, "DELIVERED", "hero delivered");
    ok(out.slice(1).every((r) => r.answer === "DEFERRED" || r.answer === "REFUSED"), "the others wait: " + out.map((r) => r.answer + " " + r.reason).join(" | "));
    eq(t.calls(), 1, "one call");
  } finally { await t.j.close(); }
});

test("P4-13b (D160): the owner's 'Do this first' companion, sent as priority 0 ahead of a hero job, runs first; the batch passes the check", async () => {
  const t = await setup();
  try {
    const cap = await approve(t.j.admin, { categories: ["hero", "companion"], maxRequests: 1, maxRequest: 500 });
    const approvals = { "mock-hero": cap, "mock-companion": cap };
    // The phone sends the marked job first and carries its priority as 0 (wire format 1 knows 0..9 only).
    const jobs = [job({ category: "companion", route: "mock-companion", priority: 0 }), job({ priority: 0 })];
    const out = await runBatch(batch(jobs), { ...t.ctx, approvals });
    eq(out.map((r) => r.jobId).join(), jobs.map((x) => x.jobId).join(), "the stable sort keeps the phone's order: companion, then hero");
    eq(out[0].answer, "DELIVERED", "the marked companion is delivered");
    ok(out[1].answer === "DEFERRED" || out[1].answer === "REFUSED", "the hero waits: " + out[1].answer);
    await rejects((async () => batch([job({ priority: -1 })]))(), /priority/, "a raw -1 would be refused: the phone never sends it");
  } finally { await t.j.close(); }
});

test("a frozen journal: every job waits (DEFERRED), nothing is sent; after the owner unfreezes it runs", async () => {
  const t = await setup();
  try {
    await t.j.admin.query("select fin.freeze(null, 'test: owner looks first')");
    const j1 = job();
    const [r] = await runBatch(batch([j1]), t.ctx);
    eq(r.answer, "DEFERRED", "waits: " + r.reason);
    eq(t.calls(), 0, "nothing sent");
    await t.j.admin.query("select fin.unfreeze(null, 'test: owner checked')");
    eq((await runBatch(batch([j1]), t.ctx))[0].answer, "DELIVERED", "runs after the unfreeze (same key, same intent)");
    eq(Number((await t.gw.query("select count(*) n from fin.v_intent")).rows[0].n), 1, "one intent");
  } finally { await t.j.close(); }
});

test("outage: a down provider waits (OFFLINE); an approved fallback serves a NEW job; an existing intent never switches provider", async () => {
  const t = await setup();
  try {
    t.ctx.down = new Set(["mock-provider"]);
    const [fb] = await runBatch(batch([job()]), t.ctx);
    eq(fb.answer, "DELIVERED", "fallback delivered: " + fb.reason);
    eq(fb.asset.provider, "mock-provider-b", "via the fallback provider");
    eq(fb.asset.model, "mock-image-2", "fallback model");
    // A job whose intent already exists on mock-hero (booked before the outage) waits instead of switching.
    const j2 = job();
    const route = ROUTES.routes.find((x) => x.id === "mock-hero");
    const row = payloadOf(j2);
    await t.gw.query("select fin.create_job_intent($1,$2,$3,$4,$5)", [JSON.stringify(row), t.ctx.approvals["mock-hero"], JSON.stringify(route), FX.rate, FX.date]);
    const [w] = await runBatch(batch([j2]), t.ctx);
    eq(w.answer, "OFFLINE", "waits: " + w.reason);
    // Both providers down: a new job waits too.
    t.ctx.down = new Set(MOCK_ACCOUNTS);
    eq((await runBatch(batch([job()]), t.ctx))[0].answer, "OFFLINE", "everything down");
    eq(t.calls(), 1, "only the fallback call");
    t.ctx.down = new Set();
    const [back] = await runBatch(batch([j2]), t.ctx);
    eq(back.answer, "DELIVERED", "after the outage the booked job runs on its own provider");
    eq(back.asset.provider, "mock-provider", "own provider");
  } finally { await t.j.close(); }
});

test("a damaged picture is billed but not delivered; the second try (its own key) delivers; there is no third try", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "bad_output" }] } });
  try {
    const t1 = job();
    const [r1] = await runBatch(batch([t1]), t.ctx);
    eq(r1.answer, "FAILED_OUTPUT", "damaged");
    eq(r1.charged, true, "billed");
    const [again] = await runBatch(batch([t1]), t.ctx);
    eq(again.answer, "FAILED_OUTPUT", "asking again keeps the answer, nothing re-sent");
    eq(t.calls(), 1, "one call");
    const t2 = job({ ...t1, attempt: 2 });
    ok(t2.logicalKey !== t1.logicalKey && t2.logicalKey.endsWith(":t2#1"), "own key");
    const [r2] = await runBatch(batch([t2]), t.ctx);
    eq(r2.answer, "DELIVERED", "second try delivered");
    let e; try { job({ ...t1, attempt: 3 }); batch([job({ ...t1, attempt: 3 })]); } catch (x) { e = x; }
    ok(e && /attempt/.test(e.message), "third try refused by the wire format");
    await t.sound();
  } finally { await t.j.close(); }
});

test("a billed provider failure and a free refusal: both end the try; only the billed one is charged", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "charged_failure" }, { kind: "free_refusal" }] } });
  try {
    const [a] = await runBatch(batch([job()]), t.ctx);
    eq(a.answer, "FAILED_OUTPUT", "billed failure"); eq(a.charged, true, "charged");
    const [b] = await runBatch(batch([job()]), t.ctx);
    eq(b.answer, "FAILED_OUTPUT", "free refusal"); eq(b.charged, false, "not charged");
    await t.sound();
  } finally { await t.j.close(); }
});

test("no answer from the provider: held at worst case (UNCERTAIN), and asking again never sends again", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    const j1 = job();
    const [r] = await runBatch(batch([j1]), { ...t.ctx, timeoutMs: 200 });
    eq(r.answer, "UNCERTAIN", "held");
    for (let k = 0; k < 2; k++) eq((await runBatch(batch([j1]), t.ctx))[0].answer, "UNCERTAIN", "still held");
    eq(t.calls(), 1, "never re-sent");
    ok((await balance(t.gw, "INITIAL/LAB")).held > 0, "held at worst case");
  } finally { await t.j.close(); }
});

test("cancel: nothing booked = nothing to do; a held try stays held (a cancel never assumes free); a delivered job is never undone", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    const fresh = job();
    eq((await cancelJob(t.ctx, fresh.logicalKey)).sent, false, "nothing was booked");
    const held = job();
    await runBatch(batch([held]), { ...t.ctx, timeoutMs: 200 });
    const c = await cancelJob(t.ctx, held.logicalKey);
    eq(c.cancelled, true, "cancelled");
    const [after] = await runBatch(batch([held]), t.ctx);
    eq(after.answer, "CANCELLED", "asking again answers cancelled");
    const done = job();
    eq((await runBatch(batch([done]), t.ctx))[0].answer, "DELIVERED", "delivered");
    const d = await cancelJob(t.ctx, done.logicalKey);
    eq(d.cancelled, false, "a delivered job is kept");
    eq((await runBatch(batch([done]), t.ctx))[0].answer, "DELIVERED", "still delivered");
    await t.sound();
  } finally { await t.j.close(); }
});

test("review A-F1: a picture that arrives after the timeout is this try's result: delivered after the invoice, never paid twice", async () => {
  const t = await setup();
  try {
    const rc = await t.j.as("fin_reconciler");
    let calls = 0; let idem;
    const late = { name: "mock", providerAccount: "mock-provider", model: "mock-image-1", async send(req) {
      calls++; idem = req.idemKey;
      const png = mockPng(req.idemKey);
      const sha = createHash("sha256").update(png).digest("hex"); t.store.set(sha, png);
      await new Promise((r) => setTimeout(r, 400));
      return { kind: "answer", requestId: "req_late_" + calls, usage: { cost: "0.04", currency: "USD" }, outputSha256: sha };
    } };
    const ctx = { ...t.ctx, providerFor: () => late, timeoutMs: 100 };
    const t1 = job();
    eq((await runBatch(batch([t1]), ctx))[0].answer, "UNCERTAIN", "timed out: held");
    await new Promise((r) => setTimeout(r, 700));
    eq((await runBatch(batch([t1]), ctx))[0].answer, "UNCERTAIN", "held with a late answer: still waits for the invoice");
    await reconcile(rc, { providerAccount: "mock-provider", source: "invoice", lines: [{ idemKey: idem, grossCents: 4, vatCents: 0, ref: "inv-late", final: true }] });
    const [r] = await runBatch(batch([t1]), ctx);
    eq(r.answer, "DELIVERED", "the late picture is delivered: " + r.reason);
    eq(r.charged, true, "charged once");
    eq(calls, 1, "one provider call");
    const t2 = job({ ...t1, attempt: 2 }); t2.logicalKey = logicalKey(t2);
    eq((await runBatch(batch([t2]), ctx))[0].answer, "DELIVERED", "a try 2 after a delivered try 1 gets that picture, never paid");
    eq(calls, 1, "still one provider call");
    await t.sound();
  } finally { await t.j.close(); }
});

test("review round 2 N1: the owner disposes a held try whose picture came late: that picture is delivered, try 2 never pays", async () => {
  const t = await setup();
  try {
    let calls = 0;
    const late = { name: "mock", providerAccount: "mock-provider", model: "mock-image-1", async send(req) {
      calls++;
      const png = mockPng(req.idemKey); const sha = createHash("sha256").update(png).digest("hex"); t.store.set(sha, png);
      await new Promise((r) => setTimeout(r, 400));
      return { kind: "answer", requestId: "req_disp_" + calls, usage: { cost: "0.04", currency: "USD" }, outputSha256: sha };
    } };
    const ctx = { ...t.ctx, providerFor: () => late, timeoutMs: 100 };
    const t1 = job();
    eq((await runBatch(batch([t1]), ctx))[0].answer, "UNCERTAIN", "timed out: held");
    await new Promise((r) => setTimeout(r, 700));
    const a = (await t.gw.query("select a.id from fin.v_attempt a join fin.v_intent i on i.id = a.intent where i.logical_key = $1", [t1.logicalKey])).rows[0].id;
    await t.j.admin.query("select fin.dispose($1, 5, 'test: no invoice came, owner books the worst case')", [a]);
    const [r] = await runBatch(batch([t1]), ctx);
    eq(r.answer, "DELIVERED", "the late picture is the disposed try's result: " + r.reason);
    eq(r.charged, true, "charged");
    const t2 = job({ ...t1, attempt: 2 }); t2.logicalKey = logicalKey(t2);
    eq((await runBatch(batch([t2]), ctx))[0].answer, "DELIVERED", "try 2 gets that picture");
    eq((await cancelJob(ctx, t1.logicalKey)).cancelled, false, "a delivered (disposed) try is never cancelled");
    eq(calls, 1, "one provider call");
    await t.sound();
  } finally { await t.j.close(); }
});

test("review round 2 N3: the journal itself refuses '..' in a target or an entitlement", async () => {
  const t = await setup();
  try {
    const route = ROUTES.routes.find((r) => r.id === "mock-hero");
    for (const o of [{ entitlementRef: "ent_a..b" }, { targetAsset: "hero..x" }]) {
      const j = job(o);
      const p = { job_id: j.jobId, logical_key: j.logicalKey, category: j.category, target_asset: j.targetAsset, history: j.history,
        app: "com.hobbies.tracker.test", entitlement_ref: j.entitlementRef, privacy: "ORDINARY", profile: j.profile, ordinal: "1", try: "1" };
      await rejects(t.gw.query("select fin.create_job_intent($1, $2, $3, $4, $5)", [JSON.stringify(p), t.ctx.approvals["mock-hero"], JSON.stringify(route), FX.rate, FX.date]),
        /bad entitlement ref or target asset/, "refused: " + JSON.stringify(o));
    }
  } finally { await t.j.close(); }
});

test("review A-F2: the JOURNAL refuses try 2 while try 1 is open or held, or never ran; it allows it after a billed failure", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }, { kind: "charged_failure" }, { kind: "ok" }] } });
  try {
    const held = job();
    eq((await runBatch(batch([held]), { ...t.ctx, timeoutMs: 200 }))[0].answer, "UNCERTAIN", "try 1 held");
    const h2 = job({ ...held, attempt: 2 }); h2.logicalKey = logicalKey(h2);
    const [r] = await runBatch(batch([h2]), t.ctx);
    eq(r.answer, "UNCERTAIN", "try 2 waits: " + r.reason);
    eq((await t.gw.query("select count(*)::int n from fin.v_intent where logical_key = $1", [h2.logicalKey])).rows[0].n, 0, "no try-2 intent");
    eq(t.calls(), 1, "no second provider call");
    const never = job(); const n2 = job({ ...never, attempt: 2 }); n2.logicalKey = logicalKey(n2);
    eq((await runBatch(batch([n2]), t.ctx))[0].answer, "UNCERTAIN", "try 2 without a try 1 is refused");
    const failed = job();
    const [f1] = await runBatch(batch([failed]), t.ctx);
    eq(f1.answer, "FAILED_OUTPUT", "try 1 billed failure");
    const f2 = job({ ...failed, attempt: 2 }); f2.logicalKey = logicalKey(f2);
    eq((await runBatch(batch([f2]), t.ctx))[0].answer, "DELIVERED", "try 2 runs after a billed failure");
    eq(t.calls(), 3, "three calls in all");
    await t.sound();
  } finally { await t.j.close(); }
});

test("review A-F3: the general create_intent can't mint a generation key or a PRIVATE request; the lab's own keys still work", async () => {
  const t = await setup();
  try {
    const apr = t.ctx.approvals["mock-hero"];
    const call = (key, cls) => t.gw.query(`select fin.create_intent($1, $2, 'hero', 'mock-provider', 'mock-image-1', 'q', $3, $4, 0, $5, $3, $6, null) as id`,
      [key, apr, FX.date, JSON.stringify([{ name: "image", price: "0.04", max: "1" }]), FX.rate, cls]);
    await rejects(call(job().logicalKey, "ORDINARY"), /create_job_intent/, "a gen: key");
    await rejects(call("hero:x:std#1", "PRIVATE"), /PRIVATE/, "a private request");
    await rejects(call("hero:y:std#1", "private-habit"), /PRIVATE/, "any private class");
    ok((await call("hero:z:std#1", "synthetic")).rows[0].id.startsWith("fint_"), "an ordinary lab key still works");
    await t.sound();
  } finally { await t.j.close(); }
});

test("review A-F6: the notice edges are exact: EUR 8.00, the EUR 10 question at EUR 9.00 (cap minus margin), 80 % and 100 % of a raise", async () => {
  const j = await freshJournal(dbName());
  try {
    const f = async (ceil, com) => (await j.su.query("select fin._notice_flags($1, $2) n", [ceil, com])).rows[0].n;
    eq((await f(1000, 799)).notice_8, false, "7.99: no notice"); eq((await f(1000, 800)).notice_8, true, "8.00: notice");
    eq((await f(1000, 899)).ask_raise_at_10, false, "8.99: not full"); eq((await f(1000, 900)).ask_raise_at_10, true, "9.00: full, ask");
    eq((await f(1000, 900)).usable_left_cents, 0, "nothing usable at 9.00");
    eq((await f(1500, 1199)).raised_80, false, "79.9 %"); eq((await f(1500, 1200)).raised_80, true, "80 %");
    eq((await f(1500, 1399)).raised_100, false, "13.99 of 15: not full"); eq((await f(1500, 1400)).raised_100, true, "14.00 of 15 (margin 1.00): full");
    eq((await f(2000, 1900)).raised_100, true, "20 month full at 19.00");
    eq((await f(1500, 1500)).ask_raise_at_10, false, "a raised month never asks again");
  } finally { await j.close(); }
});

// ------------------------------------------------------------------------------------------------ month notices

test("month notices: EUR 8 notice, ask to raise when EUR 10 is full, a raise is a new total, then 80 %; a full month defers", async () => {
  // A dear mock route (3.00 USD worst case a picture, 2.50 billed) so a few jobs fill the month; late invoice lines then
  // bring the booked amounts up to (never above) each worst case, which is how a month really becomes full.
  const routes = structuredClone(ROUTES);
  for (const r of routes.routes) if (r.id === "mock-hero") r.dims = [{ name: "image", price: "3.00", max: "1" }];
  const t = await setup({ routes, account: "OPERATIONAL", amount: 2000, maxRequest: 400, operational: true,
    scripts: { "mock-provider": Array.from({ length: 10 }, () => ({ kind: "ok", cost: "2.50" })) } });
  try {
    const rc = await t.j.as("fin_reconciler");
    const win = (await t.j.admin.query("select fin.brussels_month(now()) m")).rows[0].m;
    const notices = async () => (await t.gw.query("select fin.notices($1) n", [win])).rows[0].n;
    eq((await notices()).open, false, "no month yet");
    const jobs = [job(), job(), job(), job()];
    const answers = [];
    for (const x of jobs) answers.push((await runBatch(batch([x], "com.hobbies.tracker"), t.ctx))[0]);
    eq(answers.slice(0, 3).map((r) => r.answer).join(), "DELIVERED,DELIVERED,DELIVERED", "three fit under 10.00 minus the margin");
    eq(answers[3].answer, "DEFERRED", "the fourth waits for the owner: " + answers[3].reason);
    let n = await notices();
    ok(n.open && !n.ask_raise_at_10 && n.ceiling_cents === 1000, "standing 10.00, not full yet: " + JSON.stringify(n));
    // Late invoices: each picture costs a bit more than first booked (still within its worst case: no freeze).
    const lines = [];
    for (const [k, x] of jobs.slice(0, 3).entries()) {
      const a = (await t.gw.query(`select a.idem_key, m.spent_cents, a.worst_cents from fin.v_attempt a join fin.v_intent i on i.id = a.intent
                                   join fin.v_money m on m.attempt = a.id where i.logical_key = $1`, [x.logicalKey])).rows[0];
      lines.push({ idemKey: a.idem_key, grossCents: Number(a.worst_cents) - 5, vatCents: 0, ref: "late-" + k, final: true });
    }
    await reconcile(rc, { providerAccount: "mock-provider", source: "late invoice", lines });
    n = await notices();
    eq(n.frozen, true, "differences this large freeze the month until the owner looks (P4-09b rule), and the notice says so");
    await t.j.admin.query("select fin.unfreeze($1, 'test: owner checked the invoice')", ["OPERATIONAL/" + win]);
    await t.j.admin.query("select fin.unfreeze(null, 'test: owner checked the invoice')");
    n = await notices();
    ok(n.notice_8 && n.ask_raise_at_10 && !n.raised && !n.frozen, "EUR 8 notice and the EUR 10 question: " + JSON.stringify(n));
    eq(n.usable_left_cents, 0, "nothing usable left");
    await t.j.admin.query("select fin.raise_month($1, 1500, 'test: allow 15')", [win]);
    n = await notices();
    eq(n.ceiling_cents, 1500, "15 means 15: the raise is the new total");
    ok(n.raised && !n.raised_80, "raised, below 80 %: " + JSON.stringify(n));
    const r4 = (await runBatch(batch([jobs[3]], "com.hobbies.tracker"), t.ctx))[0];
    eq(r4.answer, "DELIVERED", "the waiting job runs after the raise (same key, nothing lost)");
    n = await notices();
    ok(n.raised_80 && !n.raised_100, "80 % notice: " + JSON.stringify(n));
    eq((await runBatch(batch([job()], "com.hobbies.tracker"), t.ctx))[0].answer, "DEFERRED", "the next one waits");
    eq(n.max_month_cents, 2000, "never above 20");
    ok(n.committed_cents <= 1400, "never past the cap minus its margin");
    await rejects(t.gw.query("select fin.notices('2026-13')"), /yyyy-mm/, "bad month");
    await t.sound();
  } finally { await t.j.close(); }
});

test("a late invoice line moves the job's receipt (ADJUST), the picture stays, nothing is sent again", async () => {
  const t = await setup();
  try {
    const rc = await t.j.as("fin_reconciler");
    const j1 = job();
    const [r] = await runBatch(batch([j1]), t.ctx);
    const idem = (await t.gw.query("select a.idem_key from fin.v_attempt a join fin.v_intent i on i.id = a.intent where i.logical_key = $1", [j1.logicalKey])).rows[0].idem_key;
    await reconcile(rc, { providerAccount: "mock-provider", source: "late invoice", lines: [{ idemKey: idem, grossCents: r.receipt.spentCents + 2, vatCents: 0, ref: "inv-1", final: true }] });
    const [again] = await runBatch(batch([j1]), t.ctx);
    eq(again.answer, "DELIVERED", "still delivered");
    eq(again.receipt.spentCents, r.receipt.spentCents + 2, "receipt follows the invoice");
    eq(t.calls(), 1, "nothing re-sent");
    await t.sound();
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ deferred items closed

test("V4-8: a documented free refusal arriving after an invoice settled the attempt is a CONTRADICTION and freezes the journal", async () => {
  const j = await freshJournal(dbName());
  try {
    const gw = await j.as("fin_gateway"); const rc = await j.as("fin_reconciler");
    const apr = await approve(j.admin, { amount: 3000 });
    const inner = mockProvider([{ kind: "free_refusal" }]);
    const prov = { ...inner, async send(req) {
      await reconcile(rc, { providerAccount: "mock-provider", source: "early invoice", lines: [{ idemKey: req.idemKey, grossCents: 6, vatCents: 1, ref: "early-1", final: true }] });
      return inner.send(req);
    } };
    const id = (await gw.query(`select fin.create_intent('lab_image:v48:hd#1', $1, 'lab_image', 'mock-provider', 'mock-image-1', 'q', $2,
      '[{"name":"i","price":"0.04","max":"1"}]', 0, 1.16, $2, 'synthetic', null) as id`, [apr, today()])).rows[0].id;
    const r = await new Gateway({ db: gw, provider: prov, worker: "w" }).run(id);
    eq(r.status, "contradiction", "gateway reports it (no exception)");
    eq((await gw.query("select fin.frozen_of('INITIAL/LAB') f")).rows[0].f, true, "journal frozen");
    eq(Number((await j.su.query("select count(*) n from fin.ledger where type = 'CONTRADICTION'")).rows[0].n), 1, "recorded once");
  } finally { await j.close(); }
});

test("V4-7: every exported amount is text, and the checker reads cents exactly (refusing fractions and unsafe sizes)", async () => {
  const t = await setup();
  try {
    await runBatch(batch([job()]), t.ctx);
    const rows = (await t.j.admin.query("select fin.export_rows() r")).rows.map((x) => x.r);
    ok(rows.length > 3 && rows.every((r) => typeof r.amount === "string"), "amounts are text");
    eq(cents("1250"), 1250, "text"); eq(cents(7), 7, "number");
    for (const bad of ["1.5", "9007199254740993", "", "1e3", 1.5, "abc"]) {
      let e; try { cents(bad); } catch (x) { e = x; } ok(e, "refused " + JSON.stringify(bad));
    }
    await t.sound();
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ upgrade

async function functionDefs(db) {
  return (await db.query(`select p.oid::regprocedure::text sig, md5(pg_get_functiondef(p.oid)) d, p.proacl::text acl
                          from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'fin' order by 1`)).rows;
}

test("upgrade: an existing journal with charges gets the queue functions with nothing moved, identical to a fresh install, once", async () => {
  const old = await freshJournal(dbName(), { preP413ForUpgradeTest: true });
  const fresh = await freshJournal(dbName());
  try {
    eq(await isUpgraded(old.su), false, "old journal has no queue functions");
    const gw = await old.as("fin_gateway");
    const apr = await approve(old.admin, { amount: 3000 });
    for (const [k, step] of [["a", { kind: "ok", cost: "0.04" }], ["b", { kind: "charged_failure", cost: "0.02" }], ["c", { kind: "timeout" }]]) {
      const id = (await gw.query(`select fin.create_intent($1, $2, 'lab_image', 'mock-provider', 'mock-image-1', 'q', $3,
        '[{"name":"i","price":"0.04","max":"1"}]', 0, 1.16, $3, 'synthetic', null) as id`, ["lab_image:up" + k + ":hd#1", apr, today()])).rows[0].id;
      await new Gateway({ db: gw, provider: mockProvider([step]), worker: "w", timeoutMs: 200 }).run(id);
    }
    const before = (await old.admin.query("select fin.verify_chain() v")).rows[0].v;
    const balBefore = await balance(old.admin, "INITIAL/LAB");
    const r = await upgrade(old.su);
    eq(r.upgraded, true, "upgraded");
    eq(r.seq, before.seq, "same last sequence"); eq(r.head, before.head, "same head");
    eq(JSON.stringify(await balance(old.admin, "INITIAL/LAB")), JSON.stringify(balBefore), "same balance");
    const again = await upgrade(old.su);
    eq(again.already, true, "second run changes nothing");
    eq(again.head, before.head, "head still the same");
    const a = await functionDefs(old.su), b = await functionDefs(fresh.su);
    eq(JSON.stringify(a.map((x) => [x.sig, x.d])), JSON.stringify(b.map((x) => [x.sig, x.d])), "function definitions identical to a fresh install");
    eq(JSON.stringify(a.map((x) => [x.sig, x.acl])), JSON.stringify(b.map((x) => [x.sig, x.acl])), "grants identical to a fresh install");
    // After the upgrade the old journal runs product jobs.
    const ctx = { db: gw, routes: ROUTES, store: new Map(), fx: FX, worker: "w2", paidLab: false, down: new Set(),
      approvals: { "mock-hero": await approve(old.admin, { amount: 500, categories: ["hero"], maxAttempts: 2 }) } };
    const p = productMock("mock-image-1", [], ctx.store);
    ctx.providerFor = () => p;
    eq((await runBatch(batch([job()]), ctx))[0].answer, "DELIVERED", "product job after the upgrade");
  } finally { await old.close(); await fresh.close(); }
});

test("upgrade refuses a journal whose chain does not verify, and changes nothing", async () => {
  const old = await freshJournal(dbName(), { preP413ForUpgradeTest: true });
  try {
    await approve(old.admin, { amount: 3000 });
    await old.su.query("alter table fin.ledger disable trigger user");
    await old.su.query("update fin.ledger set amount = amount + 1 where seq = (select max(seq) from fin.ledger)");
    await old.su.query("alter table fin.ledger enable trigger user");
    await rejects(upgrade(old.su), /does not verify/, "tampered chain");
    eq(await isUpgraded(old.su), false, "nothing applied");
  } finally { await old.close(); }
});

test("the test-only pre-P4-13 install is refused outside test mode", async () => {
  await rejects(freshJournal(dbName(), { testMode: false, preP413ForUpgradeTest: true }), /test/i, "refused");
});

// ------------------------------------------------------------------------------------------------ external review closeout (ChatGPT 7.6)

/** The job payload the runner hands to fin.create_job_intent (the same fields, for the deterministic race tests). */
function payloadOf(j, app = "com.hobbies.tracker.test") {
  return { job_id: j.jobId, logical_key: j.logicalKey, category: j.category, target_asset: j.targetAsset, history: j.history, app,
    entitlement_ref: j.entitlementRef, privacy: j.privacy, profile: j.profile, ordinal: String(j.ordinal), try: String(j.attempt),
    identity_version: String(j.identityVersion), canon_version: String(j.canonVersion) };
}
async function createIntent(t, p, routeId = "mock-hero") {
  const route = ROUTES.routes.find((r) => r.id === routeId);
  return (await t.gw.query("select fin.create_job_intent($1, $2, $3, $4, $5) as i", [JSON.stringify(p), t.ctx.approvals[routeId], JSON.stringify(route), FX.rate, FX.date])).rows[0].i;
}
/** Exact money of one logical key: spent, reserved and held cents over all its attempts. */
async function moneyOf(t, key) {
  const r = (await t.gw.query(`select coalesce(sum(m.spent_cents),0)::int spent, coalesce(sum(m.reserved_cents),0)::int reserved,
    coalesce(sum(m.held_cents),0)::int held, count(m.attempt)::int attempts
    from fin.v_intent i left join fin.v_money m on m.intent = i.id where i.logical_key = $1`, [key])).rows[0];
  return r;
}
/** A provider that answers [delayMs] after the request with a real picture (a late answer when the timeout is shorter). */
function slowProvider(t, delayMs, tag) {
  const p = { name: "mock", providerAccount: "mock-provider", model: "mock-image-1", calls: 0, async send(req) {
    p.calls++;
    const png = mockPng(req.idemKey + tag); const sha = createHash("sha256").update(png).digest("hex"); t.store.set(sha, png);
    await new Promise((r) => setTimeout(r, delayMs));
    return { kind: "answer", requestId: `req_${tag}_${p.calls}`, usage: { cost: "0.04", currency: "USD" }, outputSha256: sha };
  } };
  return p;
}
const attemptOf = async (t, key) => (await t.gw.query("select a.id from fin.v_attempt a join fin.v_intent i on i.id = a.intent where i.logical_key = $1 order by a.n", [key])).rows.map((x) => x.id);

test("closeout F01: worker A holds an intent before reserve; B's try is held, gets a late picture and is disposed; A then never pays again", async () => {
  const t = await setup();
  try {
    const slow = slowProvider(t, 400, "f01");
    const ctx = { ...t.ctx, providerFor: () => slow, timeoutMs: 100 };
    const t1 = job();
    const intentA = await createIntent(t, payloadOf(t1));                     // worker A: intent created, paused before reserve
    eq((await runBatch(batch([t1]), ctx))[0].answer, "UNCERTAIN", "worker B: timed out, held");
    await new Promise((r) => setTimeout(r, 700));                             // B's picture arrives late (LATE_ANSWER)
    const [att] = await attemptOf(t, t1.logicalKey);
    await t.j.admin.query("select fin.dispose($1, 5, 'test: owner books the worst case')", [att]);
    eq((await runBatch(batch([t1]), ctx))[0].answer, "DELIVERED", "a normal reread delivers the late picture");
    const r = await new Gateway({ db: t.gw, provider: slow, worker: "worker-a-lease-0001", timeoutMs: 100 }).run(intentA);   // A resumes
    ok(r.status !== "settled" && r.status !== "held", "worker A is refused: " + JSON.stringify(r));
    eq(slow.calls, 1, "one provider call on the intent");
    const m = await moneyOf(t, t1.logicalKey);
    eq(m.attempts, 1, "one attempt"); eq(m.spent, 5, "exactly the disposed 5 cents"); eq(m.reserved, 0, "nothing reserved"); eq(m.held, 0, "nothing held");
    eq((await runBatch(batch([t1]), ctx))[0].answer, "DELIVERED", "still delivered");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F01: a generation try that was released (free refusal) never gets a second attempt; a lab intent keeps its retry", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "free_refusal" }, { kind: "free_refusal" }, { kind: "ok" }] } });
  try {
    const t1 = job();
    const intent = await createIntent(t, payloadOf(t1));
    const prov = t.ctx.providerFor(ROUTES.routes.find((r) => r.id === "mock-hero"));
    eq((await new Gateway({ db: t.gw, provider: prov, worker: "worker-a-lease-0001" }).run(intent)).status, "released", "try released (free)");
    const again = await new Gateway({ db: t.gw, provider: prov, worker: "worker-b-lease-0002" }).run(intent);
    eq(again.status, "refused", "no second attempt on the same generation try: " + JSON.stringify(again));
    eq(prov.calls, 1, "one provider call");
    eq((await runBatch(batch([t1]), t.ctx))[0].answer, "FAILED_OUTPUT", "the try's answer stands (refused for free)");
    // The lab's own intents (P4-09b/P4-10 contract): a released attempt may be retried up to the approval's maximum.
    const apr = await approve(t.j.admin, { amount: 500 });
    const lab = (await t.gw.query(`select fin.create_intent('lab_image:retry:hd#1', $1, 'lab_image', 'mock-provider', 'mock-image-1', 'q', $2,
      '[{"name":"i","price":"0.04","max":"1"}]', 0, 1.16, $2, 'synthetic', null) as id`, [apr, today()])).rows[0].id;
    eq((await new Gateway({ db: t.gw, provider: prov, worker: "worker-c-lease-0003" }).run(lab)).status, "released", "lab try 1 released");
    eq((await new Gateway({ db: t.gw, provider: prov, worker: "worker-d-lease-0004" }).run(lab)).status, "settled", "lab try 2 allowed");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F02: a missing or malformed job field, a wrong entitlement hash or version is refused; try 2 can't skip the guard", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    const t1 = job();
    eq((await runBatch(batch([t1]), { ...t.ctx, timeoutMs: 200 }))[0].answer, "UNCERTAIN", "try 1 held");
    const t2 = job({ ...t1, attempt: 2 }); t2.logicalKey = logicalKey(t2);
    const bad = async (f, what) => { const p = payloadOf(t2); f(p); await rejects(createIntent(t, p), /fin:/, what); };
    await bad((p) => { delete p.try; }, "missing try (would skip the try-2 guard)");
    await bad((p) => { p.try = null; }, "null try");
    await bad((p) => { delete p.ordinal; }, "missing ordinal");
    await bad((p) => { delete p.category; }, "missing category");
    await bad((p) => { delete p.identity_version; }, "missing identity version");
    await bad((p) => { p.canon_version = "2"; }, "canon version not the key's");
    await bad((p) => { p.ordinal = "01"; }, "non-canonical ordinal");
    await bad((p) => { p.entitlement_ref = "ent_test:someone-else"; }, "entitlement hash does not match the key");
    await bad((p) => { p.try = "3"; }, "a third try");
    eq((await t.gw.query("select count(*)::int n from fin.v_intent where logical_key like $1", [t1.logicalKey.replace(/:t1#1$/, ":t2%")])).rows[0].n, 0, "no try-2 intent");
    eq(t.calls(), 1, "one provider call");
  } finally { await t.j.close(); }
});

test("closeout F02: a job id is bound to its request across batches; a second phone's new job id for the same key still works", async () => {
  const t = await setup();
  try {
    const a = job();
    eq((await runBatch(batch([a]), t.ctx))[0].answer, "DELIVERED", "job a delivered");
    const other = job({ jobId: a.jobId });                                    // same job id, another target and entitlement
    const [r] = await runBatch(batch([other]), t.ctx);
    ok(r.answer !== "DELIVERED", "the same job id with another request is refused: " + r.answer);
    eq((await t.gw.query("select count(*)::int n from fin.v_intent where logical_key = $1", [other.logicalKey])).rows[0].n, 0, "no intent for it");
    await rejects(createIntent(t, payloadOf(other)), /job id/, "the journal refuses it too");
    const phone2 = { ...a, jobId: "job_" + randomBytes(16).toString("hex") };
    eq((await runBatch(batch([phone2]), t.ctx))[0].answer, "DELIVERED", "a second phone re-plans with a new job id: same picture");
    eq(t.calls(), 1, "one provider call");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F03: timeout, then the owner disposes, then the late picture arrives: it is kept and delivered, try 2 never pays", async () => {
  const t = await setup();
  try {
    const slow = slowProvider(t, 500, "f03a");
    const ctx = { ...t.ctx, providerFor: () => slow, timeoutMs: 100 };
    const t1 = job();
    eq((await runBatch(batch([t1]), ctx))[0].answer, "UNCERTAIN", "held");
    const [att] = await attemptOf(t, t1.logicalKey);
    await t.j.admin.query("select fin.dispose($1, 5, 'test: owner books the worst case before the picture came')", [att]);
    await new Promise((r) => setTimeout(r, 800));                             // the late picture arrives after the disposal
    const late = (await t.gw.query("select late_answer from fin.v_attempt where id = $1", [att])).rows[0].late_answer;
    ok(late && late.output_sha256, "the late answer is kept on the disposed attempt");
    eq((await runBatch(batch([t1]), ctx))[0].answer, "DELIVERED", "delivered");
    const t2 = job({ ...t1, attempt: 2 }); t2.logicalKey = logicalKey(t2);
    eq((await runBatch(batch([t2]), ctx))[0].answer, "DELIVERED", "try 2 gets try 1's picture");
    eq(slow.calls, 1, "one provider call");
    const m = await moneyOf(t, t1.logicalKey);
    eq(m.spent, 5, "exactly the disposed 5 cents, moved once"); eq(m.held + m.reserved, 0, "nothing open");
    eq((await moneyOf(t, t2.logicalKey)).attempts, 0, "try 2 has no attempt");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F03: try 1 declared a picture whose bytes are not here: try 2 does not pay while it is recovered", async () => {
  const t = await setup();
  try {
    const t1 = job();
    const [r1] = await runBatch(batch([t1]), t.ctx);
    eq(r1.answer, "DELIVERED", "try 1 delivered");
    t.store.delete(r1.asset.sha256);                                          // the bytes are gone from the provider store
    eq((await runBatch(batch([t1]), t.ctx))[0].answer, "UNCERTAIN", "try 1 itself stays uncertain");
    const t2 = job({ ...t1, attempt: 2 }); t2.logicalKey = logicalKey(t2);
    const [r2] = await runBatch(batch([t2]), t.ctx);
    eq(r2.answer, "UNCERTAIN", "a direct try 2 waits: " + r2.reason);
    eq((await t.gw.query("select count(*)::int n from fin.v_intent where logical_key = $1", [t2.logicalKey])).rows[0].n, 0, "no try-2 intent");
    eq(t.calls(), 1, "one provider call");
  } finally { await t.j.close(); }
});

test("closeout F03: a cancel racing a delivery never abandons the delivered job; a held cancel reports the held money exactly", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    // A held try: the cancel says it was sent and what it holds; the money stays held at worst case.
    const held = job();
    eq((await runBatch(batch([held]), { ...t.ctx, timeoutMs: 200 }))[0].answer, "UNCERTAIN", "held");
    const c = await cancelJob(t.ctx, held.logicalKey);
    eq(c.cancelled, true, "cancelled"); eq(c.sent, true, "a held try counts as sent"); eq(c.heldCents, 5, "held 5 cents reported");
    eq(c.spentCents, 0, "nothing spent yet");
    const m = await moneyOf(t, held.logicalKey);
    eq(m.held, 5, "5 cents still held"); eq(m.spent, 0, "0 spent");
    // The race: the cancel starts while the try is in flight; the delivery finishes before the cancel acts.
    const slow = slowProvider(t, 300, "f03c");
    const ctx = { ...t.ctx, providerFor: () => slow, timeoutMs: 2000 };
    const d = job();
    const running = runBatch(batch([d]), ctx);
    for (let k = 0; k < 50 && (await attemptOf(t, d.logicalKey)).length === 0; k++) await new Promise((r) => setTimeout(r, 20));
    const cr = await cancelJob({ ...ctx, beforeCancel: () => running }, d.logicalKey);
    eq(cr.cancelled, false, "the delivered job is not cancelled: " + JSON.stringify(cr));
    eq((await runBatch(batch([d]), ctx))[0].answer, "DELIVERED", "still delivered");
    eq((await t.gw.query("select status from fin.v_intent where logical_key = $1", [d.logicalKey])).rows[0].status, "DONE", "intent not abandoned");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F07: upgrade fails closed on an upgraded journal whose chain broke, or whose installed functions differ", async () => {
  const a = await freshJournal(dbName());
  const b = await freshJournal(dbName());
  try {
    await approve(a.admin, { amount: 3000 });
    eq((await upgrade(a.su)).already, true, "a sound upgraded journal: nothing to do");
    await a.su.query("alter table fin.ledger disable trigger user");
    await a.su.query("update fin.ledger set amount = amount + 1 where seq = (select max(seq) from fin.ledger)");
    await a.su.query("alter table fin.ledger enable trigger user");
    await rejects(upgrade(a.su), /does not verify/, "tampered after the upgrade");
    await b.su.query("set role fin_owner");
    await b.su.query("create or replace function fin.job_status(p_logical_key text) returns jsonb language sql stable security definer set search_path = fin, pg_catalog as $$ select null::jsonb $$");
    await b.su.query("reset role");
    await rejects(upgrade(b.su), /contract/, "a changed function is not the installed contract");
  } finally { await a.close(); await b.close(); }
});

// ------------------------------------------------------------------------------------------------ internal verification round 1 (closeout)

test("closeout V-01: a cancel between the picture's arrival and its settlement is refused; the paid picture is delivered", async () => {
  const t = await setup();
  try {
    const gw2 = await t.j.as("fin_gateway");
    const d = job(); let cr = null;
    const proxy = { query: async (sql, args) => { const r = await t.gw.query(sql, args);
      if (!cr && /fin\.record_answer/.test(sql)) cr = await cancelJob({ ...t.ctx, db: gw2 }, d.logicalKey);
      return r; } };
    const [r1] = await runBatch(batch([d]), { ...t.ctx, db: proxy });
    eq(cr.cancelled, false, "the cancel is refused: the picture already arrived (" + JSON.stringify(cr) + ")");
    eq(r1.answer, "DELIVERED", "the try settles and delivers: " + r1.reason);
    eq(t.calls(), 1, "one provider call");
    const m = await moneyOf(t, d.logicalKey);
    eq(m.spent, 5, "exactly the settled 5 cents (0.04 USD at 1.16)"); eq(m.held + m.reserved, 0, "nothing open");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout V-02: a held try whose late picture already arrived can't be cancelled; after booking it is delivered", async () => {
  const t = await setup();
  try {
    const slow = slowProvider(t, 300, "v02");
    const ctx = { ...t.ctx, providerFor: () => slow, timeoutMs: 80 };
    const d = job();
    eq((await runBatch(batch([d]), ctx))[0].answer, "UNCERTAIN", "held");
    await new Promise((r) => setTimeout(r, 600));
    const cr = await cancelJob(ctx, d.logicalKey);
    eq(cr.cancelled, false, "refused: its picture arrived late (" + JSON.stringify(cr) + ")");
    const [att] = await attemptOf(t, d.logicalKey);
    await t.j.admin.query("select fin.dispose($1, 5, 'test: owner books the worst case')", [att]);
    eq((await runBatch(batch([d]), ctx))[0].answer, "DELIVERED", "delivered after booking");
    eq(slow.calls, 1, "one provider call");
    const m = await moneyOf(t, d.logicalKey);
    eq(m.spent, 5, "exactly 5 cents"); eq(m.held + m.reserved, 0, "nothing open");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout V-02: a picture that arrives after a cancel (held, then booked) is still delivered, never paid again", async () => {
  const t = await setup();
  try {
    const slow = slowProvider(t, 400, "v02b");
    const ctx = { ...t.ctx, providerFor: () => slow, timeoutMs: 80 };
    const d = job();
    eq((await runBatch(batch([d]), ctx))[0].answer, "UNCERTAIN", "held");
    const cr = await cancelJob(ctx, d.logicalKey);
    eq(cr.cancelled, true, "cancelled while nothing had come"); eq(cr.heldCents, 5, "5 cents held");
    await new Promise((r) => setTimeout(r, 700));                          // the picture arrives after the cancel
    const [att] = await attemptOf(t, d.logicalKey);
    await t.j.admin.query("select fin.dispose($1, 5, 'test: booked')", [att]);
    eq((await runBatch(batch([d]), ctx))[0].answer, "DELIVERED", "the paid picture is the job's result");
    eq(slow.calls, 1, "one provider call");
    eq((await moneyOf(t, d.logicalKey)).spent, 5, "exactly 5 cents");
  } finally { await t.j.close(); }
});

test("closeout M-01: a try whose only attempt was never sent (lease ran out after a crash) is not used up", async () => {
  const t = await setup();
  try {
    const d = job();
    const intent = await createIntent(t, payloadOf(d));
    const prov = t.ctx.providerFor(ROUTES.routes.find((r) => r.id === "mock-hero"));
    await rejects(new Gateway({ db: t.gw, provider: prov, worker: "worker-crash-00000001", crashAfter: "reserve" }).run(intent), /killed/, "crash after reserve");
    const [att] = await attemptOf(t, d.logicalKey);
    // The sweep releases the never-sent attempt once its lease has run out (the test-mode journal clock, 2 hours on).
    await t.gw.query("set fin.clock_offset = '2 hours'");
    await t.gw.query("select fin.sweep()");
    eq((await t.gw.query("select state from fin.v_attempt where id = $1", [att])).rows[0].state, "RELEASED", "released, never sent");
    const [r] = await runBatch(batch([d]), t.ctx);
    eq(r.answer, "DELIVERED", "the try runs (nothing was ever sent): " + r.reason);
    eq(prov.calls, 1, "one provider call");
  } finally { await t.j.close(); }
});

test("closeout M-02: upgrade refuses a journal whose base functions, security or grants differ from the contract", async () => {
  const cases = [
    ["alter function fin.reserve(text, text) security invoker", "reserve no longer security definer"],
    ["grant execute on function fin.dispose(text, bigint, text) to fin_gateway", "the gateway may dispose"],
    ["create or replace function fin.cancel(p_intent text, p_worker text, p_provider_confirmed_no_charge boolean) returns jsonb language plpgsql volatile security definer set search_path = fin, pg_catalog as $$ begin return '[]'::jsonb; end $$", "base fin.cancel replaced"],
    ["create or replace function fin._reserve_any(p_intent text, p_worker text) returns jsonb language plpgsql volatile security definer set search_path = fin, pg_catalog as $$ begin return '{}'::jsonb; end $$", "the core reserve replaced"],
  ];
  for (const [sql, what] of cases) {
    const a = await freshJournal(dbName());
    try {
      eq((await upgrade(a.su)).already, true, "sound before: " + what);
      await a.su.query("set role fin_owner"); await a.su.query(sql); await a.su.query("reset role");
      await rejects(upgrade(a.su), /contract/, what);
    } finally { await a.close(); }
  }
});

// ------------------------------------------------------------------------------------------------ final closeout (ChatGPT 8.4)

/** Try 1 times out (held, no picture yet), the owner disposes it at 5 cents: try 1 has ended, so try 2 may start. */
async function disposedTry1(t) {
  const t1 = job();
  eq((await runBatch(batch([t1]), { ...t.ctx, timeoutMs: 200 }))[0].answer, "UNCERTAIN", "try 1 held");
  const [att] = await attemptOf(t, t1.logicalKey);
  await t.j.admin.query("select fin.dispose($1, 5, 'test: owner books the worst case')", [att]);
  const t2 = job({ ...t1, attempt: 2 }); t2.logicalKey = logicalKey(t2);
  return { t1, t2, att };
}
/** Try 1's picture arrives late (recorded by the journal as a LATE_ANSWER, as the gateway does). */
async function lateT1Picture(t, att, tag) {
  const png = mockPng("late-" + tag); const sha = createHash("sha256").update(png).digest("hex"); t.store.set(sha, png);
  const r = (await t.gw.query("select fin.record_answer($1, 'mock-provider', $2, $3, $4, null) as r",
    [att, "req_late_" + tag, JSON.stringify({ cost: "0.04", currency: "USD" }), sha])).rows[0].r;
  eq(r, "LATE_ANSWER", "kept as try 1's late answer");
  return sha;
}

test("final closeout F02: a second phone's job id is bound when it retrieves a result; it can never name another request", async () => {
  const t = await setup();
  try {
    const a = job();
    eq((await runBatch(batch([a]), t.ctx))[0].answer, "DELIVERED", "phone 1 delivered");
    const phone2 = { ...a, jobId: "job_" + randomBytes(16).toString("hex") };
    eq((await runBatch(batch([phone2]), t.ctx))[0].answer, "DELIVERED", "phone 2 retrieves the same result with its own id");
    eq((await t.gw.query("select count(*)::int n from fin.v_intent where logical_key = $1", [a.logicalKey])).rows[0].n, 1, "no second financial intent");
    const other = job({ jobId: phone2.jobId });                               // phone 2's id, another request
    const [r] = await runBatch(batch([other]), t.ctx);
    eq(r.answer, "REFUSED", "phone 2's id can't name another request: " + r.reason);
    await rejects(createIntent(t, payloadOf(other)), /job id/, "the journal refuses it too");
    eq((await runBatch(batch([phone2]), t.ctx))[0].answer, "DELIVERED", "phone 2 still gets its own result");
    eq(t.calls(), 1, "one provider call");
    // Atomic: one new job id offered for two different requests at the same moment binds to exactly one of them.
    const gw2 = await t.j.as("fin_gateway");
    const id = "job_" + randomBytes(16).toString("hex");
    const x = job({ jobId: id }), y = job({ jobId: id });
    const [rx, ry] = await Promise.all([runBatch(batch([x]), t.ctx), runBatch(batch([y]), { ...t.ctx, db: gw2 })]);
    eq([rx[0].answer, ry[0].answer].filter((v) => v === "REFUSED").length, 1, "exactly one of the two is refused: " + rx[0].answer + "/" + ry[0].answer);
    await t.sound();
  } finally { await t.j.close(); }
});

test("final closeout F03: an undispatched try-2 intent never pays after try 1's late picture arrived; the picture is delivered", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    const { t1, t2, att } = await disposedTry1(t);
    await createIntent(t, payloadOf(t2));                                     // try 2's intent exists, not yet dispatched
    const sha = await lateT1Picture(t, att, "f03a");
    const [r] = await runBatch(batch([t2]), t.ctx);
    eq(r.answer, "DELIVERED", "try 1's late picture is the job's result: " + r.reason);
    eq(r.asset?.sha256, sha, "the late picture itself");
    eq(t.calls(), 1, "no second provider call");
    const m2 = await moneyOf(t, t2.logicalKey);
    eq(m2.attempts, 0, "try 2 never reserved"); eq(m2.spent + m2.reserved + m2.held, 0, "try 2 costs nothing");
    eq((await moneyOf(t, t1.logicalKey)).spent, 5, "try 1 exactly the disposed 5 cents");
    await t.sound();
  } finally { await t.j.close(); }
});

test("final closeout F03: try 1's late picture landing between the runner's check and the dispatch: no second call or charge", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    const { t2, att } = await disposedTry1(t);
    let sha = null;
    const ctx = { ...t.ctx, beforeDispatch: async () => { if (!sha) sha = await lateT1Picture(t, att, "f03b"); } };
    const [r] = await runBatch(batch([t2]), ctx);
    ok(sha, "the late picture landed inside the window");
    eq(r.answer, "DELIVERED", "re-checked: try 1's picture is delivered: " + r.reason);
    eq(r.asset?.sha256, sha, "the late picture itself");
    eq(t.calls(), 1, "no second provider call");
    const m2 = await moneyOf(t, t2.logicalKey);
    eq(m2.spent + m2.reserved + m2.held, 0, "try 2 costs nothing");
    await t.sound();
  } finally { await t.j.close(); }
});

test("final closeout F03: the journal refuses to send try 2 when try 1's picture arrived after try 2 was reserved", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    const { t2, att } = await disposedTry1(t);
    const i2 = await createIntent(t, payloadOf(t2));
    const seen = (await t.gw.query("select fin.job_status($1)->>'seen_seq' as s", [t2.logicalKey.replace(/:t2#/, ":t1#")])).rows[0].s;
    ok(seen !== null, "the runner's view of try 1 carries the journal position it saw");
    const lease = "test-lease-secret-f03c";
    const res = (await t.gw.query("select fin.reserve_try($1, $2, $3) as r", [i2, lease, seen])).rows[0].r;
    eq(res.ok, true, "reserved with the runner's view: " + JSON.stringify(res));
    await lateT1Picture(t, att, "f03c");
    const sent = (await t.gw.query("select fin.mark_sending($1, $2, 'mock-provider', 'mock-image-1') as ok", [res.attempt, lease])).rows[0].ok;
    eq(sent, false, "never sent");
    eq((await t.gw.query("select state from fin.v_attempt where id = $1", [res.attempt])).rows[0].state, "RELEASED", "released at once, free");
    const stale = (await t.gw.query("select fin.reserve_try($1, $2, $3) as r", [i2, lease + "x", seen])).rows[0].r;
    eq(stale.ok, false, "a reservation with the stale view is refused");
    eq((await t.gw.query("select fin.reserve($1, $2) as r", [i2, lease + "y"])).rows[0].r.ok, false, "a try 2 never reserves without the try-1 view");
    const [r] = await runBatch(batch([t2]), t.ctx);
    eq(r.answer, "DELIVERED", "the runner delivers try 1's picture");
    eq(t.calls(), 1, "one provider call in total");
    await t.sound();
  } finally { await t.j.close(); }
});

test("final closeout F07: the pre-upgrade contract is checked BEFORE anything is replaced (body or attributes of a replaced function)", async () => {
  const cases = [
    ["create or replace function fin.record_answer(p_attempt text, p_provider_account text, p_provider_request_id text, p_usage jsonb, p_output_sha256 text, p_lease text default null) returns text language plpgsql volatile security definer set search_path = fin, pg_catalog as $$ begin return 'DUPLICATE'; end $$", "replaced record_answer body"],
    ["alter function fin.record_answer(text, text, text, jsonb, text, text) set search_path = public, fin, pg_catalog", "record_answer search path"],
    ["alter function fin.create_intent(text,text,text,text,text,text,date,jsonb,numeric,numeric,date,text,text) set work_mem = '64kB'", "create_intent setting"],
    ["alter function fin.export_rows() volatile", "export_rows volatility"],
    ["grant execute on function fin.dispose(text, bigint, text) to fin_gateway", "pre-upgrade grant"],
  ];
  for (const [sql, what] of cases) {
    const old = await freshJournal(dbName(), { preP413ForUpgradeTest: true });
    try {
      await old.su.query("set role fin_owner"); await old.su.query(sql); await old.su.query("reset role");
      await rejects(upgrade(old.su), /before the upgrade/, what);
      eq(await isUpgraded(old.su), false, "nothing applied: " + what);
    } finally { await old.close(); }
  }
});

test("final closeout F07: the post-upgrade contract covers every function attribute (volatility, settings, strictness, cost, owner)", async () => {
  const cases = [
    ["alter function fin.job_status(text) volatile", "volatility"],
    ["alter function fin.job_status(text) set work_mem = '64kB'", "a setting"],
    ["alter function fin.cancel_job(text, text) reset search_path", "search path removed"],
    ["alter function fin.cancel_job(text, text) strict", "strictness"],
    ["alter function fin.notices(text) cost 1", "cost"],
    ["alter function fin.job_bound(text, text, text, text) leakproof", "leakproof"],
  ];
  for (const [sql, what] of cases) {
    const a = await freshJournal(dbName());
    try {
      eq((await upgrade(a.su)).already, true, "sound before: " + what);
      await a.su.query(sql);
      await rejects(upgrade(a.su), /contract/, what);
    } finally { await a.close(); }
  }
  const b = await freshJournal(dbName());
  try {
    await b.su.query("alter function fin.job_status(text) owner to postgres");
    await rejects(upgrade(b.su), /contract/, "owner");
  } finally { await b.close(); }
});

test("final closeout verification: the upgrade runs for a database-owner installer that is NOT a superuser (as on Neon)", async () => {
  const name = dbName(), user = "p413inst_" + process.pid;
  const root = await connect("postgres", process.env.PGUSER ?? "postgres", process.env.PGPASSWORD);
  await freshJournal(dbName()).then((j) => j.close());                      // the cluster's fin_* roles exist
  await root.query(`drop database if exists ${name} with (force)`);
  await root.query(`drop role if exists ${user}`);
  await root.query(`create role ${user} login password 'throwaway-inst' createrole`);
  await root.query(`create database ${name} owner ${user}`);
  for (const r of ["fin_owner", "fin_gateway", "fin_reconciler", "fin_owner_admin", "fin_reader"]) {
    await root.query(`grant ${r} to ${user} with admin option, inherit false, set false`);
  }
  const inst = await connect(name, user, "throwaway-inst");
  try {
    eq((await inst.query("select rolsuper from pg_roles where rolname = current_user")).rows[0].rolsuper, false, "not a superuser");
    await install(inst, { testMode: true, preP413ForUpgradeTest: true });
    await root.query("alter role fin_owner_admin login password 'throwaway-fin_owner_admin'");
    const admin = await connect(name, "fin_owner_admin", "throwaway-fin_owner_admin");
    try { await admin.query("select fin.genesis()"); } finally { await admin.end(); }
    const r = await upgrade(inst);
    eq(r.upgraded, true, "upgraded by the non-superuser installer");
    eq((await upgrade(inst)).already, true, "a second run reports a sound, already-upgraded journal");
    eq((await inst.query("select count(*)::int n from pg_namespace where nspname like 'fin_contract%'")).rows[0].n, 0, "no scratch schema left");
  } finally {
    await inst.end();
    await root.query(`drop database if exists ${name} with (force)`);
    await root.query(`drop owned by ${user}`).catch(() => {});
    await root.query(`drop role if exists ${user}`);
    await root.end();
  }
});

test("final closeout verification: reserve_try refuses a try-1 view from beyond the journal's head", async () => {
  const t = await setup({ scripts: { "mock-provider": [{ kind: "timeout" }] } });
  try {
    const { t2 } = await disposedTry1(t);
    const i2 = await createIntent(t, payloadOf(t2));
    const r = (await t.gw.query("select fin.reserve_try($1, 'test-lease-secret-forged', 999999999) as r", [i2])).rows[0].r;
    eq(r.ok, false, "a view from the future is refused: " + JSON.stringify(r));
    eq((await moneyOf(t, t2.logicalKey)).attempts, 0, "nothing reserved");
  } finally { await t.j.close(); }
});

await run("p4-13");

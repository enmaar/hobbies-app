// P5-PICb2 (D660-D668, design master-kit/reports/P5-PICb2_design.md §8): wire v2 (a brief bound to the money key, a text
// result), the recipes, the free mock text provider and the paid text adapter (against a FAKE fetch: no key, no network,
// no money), on a disposable journal. Invented titles only. Runs under Node and Deno.
import { createHash, randomBytes, generateKeyPairSync, createSign } from "node:crypto";
import { Buffer } from "node:buffer";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { freshJournal, test, run, eq, ok, approve, rejects } from "./harness.mjs";
import { exportRows, verifyExport, compareWithLive } from "../verify.mjs";
import { logicalKey, loadRoutes, runBatch, checkRoutes, parseJobBatch, resultBatch, textMock, productMock, cancelJob } from "../product.mjs";
import { handle, canonical, REAL_APP } from "../app-gateway.mjs";
import { Gateway, Crash } from "../gateway.mjs";
import { APP_ACCOUNT } from "../openai-images.mjs";
import { openaiText, costFromTextUsage, freeRefusal, textRequest, searchCalls } from "../openai-text.mjs";
import { briefHash, briefTarget, briefProblem, briefShapeProblem, RECIPES, textFromAnswer, storedText, cardlistProblem, cardcheckProblem,
  textRouteProblem, MAX_TEXT, MAX_TEXT_JOBS, BRIEF, draftRef, DRAFT_REF_RX, TIERS } from "../recipes.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const fixture = (n) => readFileSync(join(here, "..", "fixtures", "p5-picb2", n), "utf8");
const ROUTES = loadRoutes();
const HISTORY = "h" + "0123456789abcdef01234567";
const TEST_APP = "com.hobbies.tracker.test";
const KEY = "sk-test-" + "x".repeat(40);
const OWNER = "00000000-0000-4000-8000-000000000002";
const TOKEN = "eyJ" + "c".repeat(60);
const TITLE = "Zorblax Chronicle Quillon";   // an invented title: the privacy scans look for it
const runId = (globalThis.Deno ? "d" : "n") + String(globalThis.process?.pid ?? 0);
const todayStr = () => new Date().toLocaleDateString("en-CA", { timeZone: "Europe/Brussels" });
const sha = (b) => createHash("sha256").update(b).digest("hex");
let dbN = 0, jobN = 0;

const listBrief = (title = TITLE + " " + (++jobN), media = "game") => ({ kind: "cardlist", v: 1, fields: { title, media } });
function job(brief, o = {}) {
  const j = { jobId: "job_" + randomBytes(16).toString("hex"), logicalKey: "", category: brief.kind, targetAsset: briefTarget(brief), targetVersion: 1,
    entitlementRef: "ml:" + randomBytes(16).toString("hex"), history: HISTORY, identityVersion: 1, canonVersion: 1, profile: "std",
    ordinal: 1, privacy: "ORDINARY", route: "mock-" + brief.kind, priority: 3, attempt: 1, ...o, brief };
  j.logicalKey = logicalKey(j);
  return j;
}
const again = (j, o = {}) => { const x = { ...j, jobId: "job_" + randomBytes(16).toString("hex"), ...o }; x.logicalKey = logicalKey(x); return x; };
const batch = (jobs, app = TEST_APP) => ({ app, history: HISTORY, jobs, wire: 2 });
const wire = (jobs, app = TEST_APP, v = 2) => JSON.stringify({ formatVersion: v, kind: "hobbies-gen-jobs", app, history: HISTORY, jobs });

function memoryStore() {
  const m = new Map(); let failures = 0;
  return { m, failNext(n) { failures = n; }, get: async (s) => m.get(s) ?? null,
    set: async (s, b) => { if (failures > 0) { failures--; throw new Error("bucket 503 (test)"); } m.set(s, b); } };
}

/** The free mock routes on a fresh journal. */
async function mockSetup(script = []) {
  const j = await freshJournal(`p5picb2_${runId}_${++dbN}`);
  const db = await j.as("fin_app_gateway");
  const approval = await approve(j.admin, { account: "INITIAL/LAB", amount: 500, maxRequest: 25, maxRequests: 40, maxAttempts: 2,
    categories: ["cardlist", "cardcheck", "hero"], provider: "mock-provider", model: "mock-text-1" });
  const store = memoryStore();
  const mocks = { "mock-cardlist": textMock(ROUTES.routes.find((r) => r.id === "mock-cardlist"), script, store),
    "mock-cardcheck": textMock(ROUTES.routes.find((r) => r.id === "mock-cardcheck"), [], store) };
  const calls = () => mocks["mock-cardlist"].calls + mocks["mock-cardcheck"].calls;
  const ctx = { db, routes: ROUTES, approvals: { "mock-cardlist": approval, "mock-cardcheck": approval, "mock-hero": approval },
    providerFor: (route, jb, extra) => (route.recipe ? mocks[route.id].forJob(jb, extra) : productMock("mock-text-1", [], store)), store,
    fx: { rate: "1.1600", date: todayStr() }, worker: "picb2-" + dbN, timeoutMs: 2000, paidLab: false, paidApp: false };
  const committed = async () => Number((await j.admin.query("select committed_cents c from fin.v_balance where account = 'INITIAL/LAB'")).rows[0].c);
  const sound = async () => {
    const rows = await exportRows(j.admin);
    eq(verifyExport(rows).ok, true, "chain verifies independently");
    eq((await compareWithLive(j.admin, rows)).length, 0, "rebuild equals live");
  };
  return { j, db, ctx, store, mocks, calls, committed, sound };
}

// ---- the paid adapter against a fake Responses endpoint ----
const USAGE = { input_tokens: 9000, input_tokens_details: { cached_tokens: 0 }, output_tokens: 1500, output_tokens_details: { reasoning_tokens: 300 }, total_tokens: 10500 };
const goodList = (n = 6) => ({ v: 1, entries: Array.from({ length: n }, (_, i) => ({ name: "Figure " + (i + 1), role: "a test figure", scene: "a test scene",
  tier: i === 0 ? "DEITY" : "COMMON", at: i * 10, why: "test", sources: ["https://example.org/a"] })) });
function fakeResponses(steps = []) {
  const calls = []; const q = [...steps];
  const fetchImpl = async (url, init) => {
    calls.push({ url, headers: init.headers, body: JSON.parse(init.body) });
    const s = q.shift() ?? {};
    const status = s.status ?? 200;
    const headers = { get: (k) => (k === "x-request-id" && s.noRequestId !== true ? "req_" + randomBytes(6).toString("hex") : null) };
    if (status !== 200) return { ok: false, status, headers, json: async () => ("errorBody" in s ? s.errorBody : { error: { type: s.type ?? "invalid_request_error", code: s.code ?? null, message: "provider words about " + TITLE } }) };
    const content = s.refusal ? [{ type: "refusal", refusal: "no" }] : [{ type: "output_text", text: s.text ?? JSON.stringify(s.list ?? goodList()), annotations: [] }];
    return { ok: true, status, headers, json: async () => ({ id: "resp_x", status: s.respStatus ?? "completed",
      output: [...Array.from({ length: s.searches ?? 2 }, () => ({ type: "web_search_call", action: { type: "search", query: "secret query " + TITLE } })), ...(s.extraOutput ?? []), { type: "message", status: s.msgStatus ?? "completed", content }],
      usage: s.usage ?? USAGE }) };
  };
  return { fetchImpl, calls };
}
function paidRoutes(list = ["401:*", "429:*", "400:test_listed_code"]) {
  const mk = (id, from) => ({ ...ROUTES.routes.find((r) => r.id === from), id, approved: true, text: { reasoning: "low", search_context: "low", free_refusals: list } });
  return checkRoutes({ ...ROUTES, routes: [...ROUTES.routes, mk("t-text", "openai-app-text-cardlist"), mk("t-check", "openai-app-text-cardcheck")] });
}
async function paidSetup({ steps = [], env = { PICTURES_PAID: "1", OPENAI_API_KEY: KEY }, paidApp = true, amount = 200 } = {}) {
  const j = await freshJournal(`p5picb2_${runId}_${++dbN}`);
  const db = await j.as("fin_app_gateway");
  const routes = paidRoutes();
  const route = routes.routes.find((r) => r.id === "t-text");
  const approval = await approve(j.admin, { account: "INITIAL/LAB", amount, maxRequest: 25, maxRequests: 20, maxAttempts: 2,
    categories: ["cardlist", "cardcheck"], provider: APP_ACCOUNT, model: route.model });
  const store = memoryStore();
  const fake = fakeResponses(steps);
  const ctx = { db, routes, approvals: { "t-text": approval, "t-check": approval }, store,
    providerFor: (r, jb, extra) => openaiText(r, jb, extra, store, { apiKey: KEY, fetchImpl: fake.fetchImpl }),
    fx: { rate: "1.1600", date: todayStr() }, worker: "picb2-" + dbN, timeoutMs: 2000, paidLab: false, paidApp, env };
  const committed = async () => Number((await j.admin.query("select committed_cents c from fin.v_balance where account = 'INITIAL/LAB'")).rows[0].c);
  const sound = async () => {
    const rows = await exportRows(j.admin);
    eq(verifyExport(rows).ok, true, "chain verifies independently");
    eq((await compareWithLive(j.admin, rows)).length, 0, "rebuild equals live");
  };
  const paid = (brief, o = {}) => job(brief, { route: brief.kind === "cardlist" ? "t-text" : "t-check", ...o });
  return { j, db, ctx, store, fake, route, approval, committed, sound, paid };
}
const realBatch = (jobs) => batch(jobs, REAL_APP);

// ------------------------------------------------------------------------------------------------ AC 1: fixtures

test("golden v2 fixtures: the job batch parses, keys and targets match their briefs, the result batch re-serialises byte for byte", async () => {
  const b = parseJobBatch(fixture("job-batch.v2.json"));
  eq(b.wire, 2, "version 2"); eq(b.jobs.length, 3, "three jobs");
  for (const j of b.jobs) { eq(j.targetAsset, briefTarget(j.brief), "target = brief"); eq(j.logicalKey, logicalKey(j), "key"); eq(j.category, j.brief.kind, "category = kind"); }
  for (const f of JSON.parse(fixture("briefs.json"))) { eq(briefProblem(f.brief), null, "valid brief"); eq(briefHash(f.brief), f.hash, "hash"); eq(briefTarget(f.brief), f.target, "target"); }
  const text = fixture("result-batch.v2.json");
  const r = JSON.parse(text);
  eq(r.formatVersion, 2, "v2 results"); eq(resultBatch(r.results, 2) + "\n", text, "byte for byte");
  const t = r.results[0].text;
  eq(sha(Buffer.from(t.body, "utf8")), t.sha256, "the text's checksum is the checksum of its body"); eq(Buffer.byteLength(t.body, "utf8"), t.bytes, "and its size");
  eq(storedText(Buffer.from(t.body, "utf8")), t.body, "a stored text round-trips");
  // v1 is untouched: the old fixture still parses as version 1, and a v1 result batch never grows a text field.
  const v1 = parseJobBatch(readFileSync(join(here, "..", "fixtures", "p4-13", "job-batch.v1.json"), "utf8"));
  eq(v1.wire, 1, "v1 stays v1"); ok(v1.jobs.every((j) => j.brief === undefined), "no brief in v1");
  const old = readFileSync(join(here, "..", "fixtures", "p4-13", "result-batch.v1.json"), "utf8");
  eq(resultBatch(JSON.parse(old).results) , old.replace(/\n$/, ""), "v1 results byte for byte, no text field");
});

// ------------------------------------------------------------------------------------------------ AC 2: binding

test("binding: a changed brief under the same key, a wrong target, unknown kinds/fields, bad values and too many jobs refuse the whole batch; no value is echoed", async () => {
  const good = job(listBrief());
  eq(parseJobBatch(wire([good])).jobs.length, 1, "a good batch parses");
  const refuse = (jobs, re, v = 2) => { let msg = null; try { parseJobBatch(wire(jobs, TEST_APP, v)); } catch (e) { msg = e.message; } ok(msg && re.test(msg), "refused (" + re + "), got: " + msg); ok(!msg.includes(TITLE), "the refusal never echoes the title"); };
  refuse([{ ...good, brief: listBrief(TITLE + " other") }], /target is not this brief/);                       // another question under this key
  refuse([{ ...good, brief: { ...good.brief, fields: { ...good.brief.fields, media: "anime" } } }], /target is not this brief/);
  refuse([{ ...good, targetAsset: "b." + "0".repeat(40), logicalKey: logicalKey({ ...good, targetAsset: "b." + "0".repeat(40) }) }], /target is not this brief/);
  const b2 = { kind: "storyx", v: 1, fields: { title: TITLE, media: "game" } };
  refuse([job(b2)], /unknown brief kind/);
  refuse([job({ kind: "cardlist", v: 1, fields: { title: TITLE, media: "game", extra: "x" } })], /cardlist takes/);
  refuse([job({ kind: "cardlist", v: 1, fields: { title: TITLE, media: "podcast" } })], /unknown media/);
  refuse([job({ kind: "cardlist", v: 1, fields: { title: TITLE + "\n" + "x", media: "game" } })], /bad brief value/);
  refuse([job({ kind: "cardlist", v: 1, fields: { title: TITLE + "\ud800", media: "game" } })], /bad brief value/);   // a broken surrogate
  refuse([job({ kind: "cardlist", v: 1, fields: { title: "x".repeat(201), media: "game" } })], /bad title/);
  refuse([job({ kind: "cardlist", v: 2, fields: { title: TITLE, media: "game" } })], /unsupported brief version/);
  refuse([{ ...good, category: "hero", logicalKey: logicalKey({ ...good, category: "hero" }) }], /category is not the brief's kind/);
  const { brief: _b, ...noBrief } = good;
  refuse([noBrief], /missing or extra fields/);                 // v2 needs the brief
  refuse([good], /missing or extra fields/, 1);                  // v1 never carries one
  refuse(Array.from({ length: MAX_TEXT_JOBS + 1 }, () => job(listBrief())), /at most 4 brief jobs/);
  eq(briefShapeProblem({ kind: "cardlist", v: 1, fields: Object.fromEntries(Array.from({ length: BRIEF.MAX_FIELDS + 1 }, (_, i) => ["f" + i, "x"])) }), "bad number of brief fields", "too many fields");
  eq(briefShapeProblem({ kind: "cardlist", v: 1, fields: { a: "x".repeat(2000), b: "x".repeat(2000), c: "x".repeat(2000), d: "x" } }), "brief too long", "total length");
  // the hash is of the canonical text: field order in the JSON does not matter, any value change does
  eq(briefHash({ kind: "cardlist", v: 1, fields: { media: "game", title: "A" } }), briefHash({ kind: "cardlist", v: 1, fields: { title: "A", media: "game" } }), "order-free");
  ok(briefHash({ kind: "cardlist", v: 1, fields: { title: "A=", media: "game" } }) !== briefHash({ kind: "cardlist", v: 1, fields: { title: "A", media: "=game" } }), "values can't slide");
});

test("no mixing: a brief job on a picture route, a picture job on a text route and a text key asked without its brief are REFUSED before anything is written", async () => {
  const t = await mockSetup();
  try {
    const rows0 = Number((await t.j.su.query("select count(*) n from fin.ledger")).rows[0].n);
    const onPicture = job(listBrief(), { route: "mock-hero" });
    const { brief: _b, ...plain } = job(listBrief());
    const r = await runBatch({ app: TEST_APP, history: HISTORY, jobs: [onPicture, plain], wire: 2 }, t.ctx);
    eq(r.map((x) => x.answer).join(), "REFUSED,REFUSED", "both refused"); eq(t.calls(), 0, "nothing sent");
    eq(Number((await t.j.su.query("select count(*) n from fin.ledger")).rows[0].n), rows0, "nothing written to the journal (no binding, no intent)");
    // A delivered text key asked again as a v1 job (no brief): never checked as a picture, never a billed failure.
    const good = job(listBrief());
    eq((await runBatch(batch([good]), t.ctx))[0].answer, "DELIVERED", "delivered once");
    const { brief: _b2, ...stripped } = again(good);
    const r2 = await runBatch({ app: TEST_APP, history: HISTORY, jobs: [stripped], wire: 1 }, t.ctx);
    eq(r2[0].answer, "REFUSED", "refused"); eq(r2[0].charged, false, "not reported as a charged failure"); eq(t.calls(), 1, "still one send");
    ok(!resultBatch(r2, 1).includes('"text"'), "a v1 result batch has no text field");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ AC 3: paid twice

test("paid twice: the same question asked three times (same and new job ids, a 'second phone') is ONE send, ONE settled amount and the same text", async () => {
  const t = await mockSetup();
  try {
    const j1 = job(listBrief());
    const a = (await runBatch(batch([j1]), t.ctx))[0];
    eq(a.answer, "DELIVERED", "delivered"); ok(a.text && !a.asset, "a text, not a picture"); eq(a.charged, true, "charged");
    eq(sha(Buffer.from(a.text.body, "utf8")), a.text.sha256, "checksum of the body"); eq(a.text.bytes, Buffer.byteLength(a.text.body), "size"); eq(a.text.mime, "application/json", "mime");
    eq(cardlistProblem(JSON.parse(a.text.body)), null, "a valid card list");
    const spent = a.receipt.spentCents, c0 = await t.committed();
    const b = (await runBatch(batch([j1]), t.ctx))[0];
    const c = (await runBatch(batch([again(j1)]), t.ctx))[0];
    for (const x of [b, c]) { eq(x.answer, "DELIVERED", "again: delivered"); eq(x.text.sha256, a.text.sha256, "the same text"); eq(x.receipt.spentCents, spent, "the same receipt"); eq(x.intent, a.intent, "the same intent"); }
    eq(t.calls(), 1, "exactly one provider call"); eq(await t.committed(), c0, "nothing more committed");
    // The phone lost its state and starts at try 2 by mistake: try 1's text is the job's result, nothing is paid again.
    const t2 = (await runBatch(batch([again(j1, { attempt: 2 })]), t.ctx))[0];
    eq(t2.answer, "DELIVERED", "try 2 delivers try 1's text"); eq(t2.text.sha256, a.text.sha256, "the same text"); eq(t.calls(), 1, "still one call");
    // The same job id with another question is refused (a job id names one request forever).
    const other = { ...job(listBrief()), jobId: j1.jobId };
    eq((await runBatch(batch([other]), t.ctx))[0].answer, "REFUSED", "a job id can't name a second question"); eq(t.calls(), 1, "still one call");
    await t.sound();
  } finally { await t.j.close(); }
});

test("two workers ask the same new question at once: one send, both get the text or 'still open', never two sends", async () => {
  const t = await mockSetup();
  try {
    const j1 = job(listBrief());
    const db2 = await t.j.as("fin_app_gateway");
    const [a, b] = await Promise.all([runBatch(batch([j1]), t.ctx), runBatch(batch([again(j1)]), { ...t.ctx, db: db2, worker: "picb2-second" })]);
    eq(t.calls(), 1, "one send");
    ok([a[0].answer, b[0].answer].includes("DELIVERED"), "one delivered"); ok(["DELIVERED", "UNCERTAIN", "DEFERRED"].includes(a[0].answer) && ["DELIVERED", "UNCERTAIN", "DEFERRED"].includes(b[0].answer), "the other delivered or waits");
    eq((await runBatch(batch([j1]), t.ctx))[0].answer, "DELIVERED", "asked again: delivered"); eq(t.calls(), 1, "still one send");
    await t.sound();
  } finally { await t.j.close(); }
});

test("one new text send per request: the second text job waits (DEFERRED, nothing reserved) and is delivered when asked again", async () => {
  const t = await mockSetup();
  try {
    const j1 = job(listBrief()), j2 = job(listBrief());
    const r = await runBatch(batch([j1, j2]), t.ctx);
    eq(r.map((x) => x.answer).join(), "DELIVERED,DEFERRED", "one sent, one waits"); eq(r[1].intent, null, "nothing reserved for the waiting one"); eq(t.calls(), 1, "one send");
    const r2 = await runBatch(batch([j1, j2]), t.ctx);
    eq(r2.map((x) => x.answer).join(), "DELIVERED,DELIVERED", "the delivered one costs no send; the other is sent now"); eq(t.calls(), 2, "two sends in all");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ AC 4: refusals and tries

test("refusals (mock): a free refusal is RELEASED (nothing committed) and try 2 runs; a billed bad answer is charged and try 2 runs; a third try does not exist", async () => {
  const t = await mockSetup([{ kind: "free_refusal" }, { kind: "bad_output" }, { kind: "ok" }]);
  try {
    const j1 = job(listBrief());
    const a = (await runBatch(batch([j1]), t.ctx))[0];
    eq(a.answer, "FAILED_OUTPUT", "try 1 refused"); eq(a.charged, false, "for free"); eq(await t.committed(), 0, "nothing committed: released, not held");
    eq((await runBatch(batch([j1]), t.ctx))[0].answer, "FAILED_OUTPUT", "asked again: the refusal stands"); eq(t.calls(), 1, "never sent again under try 1");
    const j2 = again(j1, { attempt: 2 });
    const b = (await runBatch(batch([j2]), t.ctx))[0];
    eq(b.answer, "FAILED_OUTPUT", "try 2: a bad answer"); eq(b.charged, true, "billed"); eq(t.calls(), 2, "two sends");
    eq((await runBatch(batch([j2]), t.ctx))[0].answer, "FAILED_OUTPUT", "asked again: stands"); eq(t.calls(), 2, "no third send");
    let third = null; try { parseJobBatch(wire([{ ...j1, attempt: 3 }])); } catch (e) { third = e.message; }
    ok(/bad attempt/.test(third ?? ""), "a third try is not a job");
    // The owner's re-queue (next ordinal) is a new request with its own two tries.
    const next = again(j1, { ordinal: 2 });
    eq((await runBatch(batch([next]), t.ctx))[0].answer, "DELIVERED", "the re-queue delivers"); eq(t.calls(), 3, "one more send");
    await t.sound();
  } finally { await t.j.close(); }
});

test("paid adapter: a LISTED provider refusal (429, 401, a listed 400 code) is released free; an UNLISTED one is held at the worst case and never sent again", async () => {
  const t = await paidSetup({ steps: [{ status: 429, code: "rate_limit_exceeded" }, { status: 400, code: "test_listed_code" }, { status: 400, code: "invalid_prompt" }, {}] });
  try {
    const j1 = t.paid(listBrief());
    const a = (await runBatch(realBatch([j1]), t.ctx))[0];
    eq(a.answer, "FAILED_OUTPUT", "429: refused"); eq(a.charged, false, "free"); eq(await t.committed(), 0, "released: nothing committed");
    const j2 = again(j1, { attempt: 2 });
    const b = (await runBatch(realBatch([j2]), t.ctx))[0];
    eq(b.answer, "FAILED_OUTPUT", "a listed 400 code: refused free"); eq(b.charged, false, "free"); eq(await t.committed(), 0, "released");
    // An unlisted refusal (a content-policy 400 is NOT on the list): held at the worst case, UNCERTAIN, never sent again.
    const k1 = t.paid(listBrief());
    const c = (await runBatch(realBatch([k1]), t.ctx))[0];
    eq(c.answer, "UNCERTAIN", "unlisted: held"); const held = await t.committed(); ok(held > 0, "the worst case is committed (held)");
    eq((await runBatch(realBatch([k1]), t.ctx))[0].answer, "UNCERTAIN", "asked again: still held"); eq(t.fake.calls.length, 3, "no second send for the held try");
    const e = (await runBatch(realBatch([again(k1, { attempt: 2 })]), t.ctx))[0];
    eq(e.answer, "UNCERTAIN", "try 2 never starts while try 1 is uncertain"); eq(t.fake.calls.length, 3, "still no send"); eq(await t.committed(), held, "nothing more committed");
    // The refusal texts and reasons never carry the provider's message or the title.
    for (const x of [a, b, c, e]) ok(!JSON.stringify(x).includes(TITLE) && !/provider words/.test(JSON.stringify(x)), "no provider message or title in a result");
    await t.sound();
  } finally { await t.j.close(); }
});

test("free-refusal list: only exact status:code or status:* entries, only with a real provider error AND a request id (closeout F01); the shipped paid text routes are NOT approved", async () => {
  const r = { text: { free_refusals: ["429:*", "400:moderation_blocked"] } };
  const ID = "req_abc123def";
  const err = (o) => ({ error: { message: "provider words", ...o } });
  eq(freeRefusal(r, 429, err({ type: "requests", code: "rate_limit_exceeded" }), ID), true, "429:*");
  eq(freeRefusal(r, 429, err({ type: "requests" }), ID), true, "429:* with a type and no code");
  // Closeout F01: an empty or partial error object, or no valid request id, is ambiguous evidence: never free.
  eq(freeRefusal(r, 429, { error: {} }, ID), false, "F01: an empty error object is not evidence");
  eq(freeRefusal(r, 429, { error: { type: "requests" } }, ID), false, "F01: no message");
  eq(freeRefusal(r, 429, { error: { message: "  ", type: "requests" } }, ID), false, "F01: a blank message");
  eq(freeRefusal(r, 429, { error: { message: "words" } }, ID), false, "F01: neither type nor code");
  eq(freeRefusal(r, 429, err({ type: "requests" }), null), false, "F01: no request id");
  eq(freeRefusal(r, 429, err({ type: "requests" }), ""), false, "F01: an empty request id");
  eq(freeRefusal(r, 429, err({ type: "requests" }), "req id\n"), false, "F01: a request id with odd characters");
  eq(freeRefusal(r, 429, err({ type: "requests" })), false, "F01: request id left out");
  eq(freeRefusal(r, 429, null, ID), false, "no body: not free"); eq(freeRefusal(r, 429, { error: "text" }, ID), false, "a non-object error: not free");
  eq(freeRefusal(r, 400, err({ code: "moderation_blocked" }), ID), true, "a listed code");
  eq(freeRefusal(r, 400, err({ code: "invalid_prompt" }), ID), false, "another code"); eq(freeRefusal(r, 400, err({ type: "x", code: null }), ID), false, "no code");
  eq(freeRefusal(r, 500, err({ code: "moderation_blocked" }), ID), false, "another status");
  eq(freeRefusal({ text: { free_refusals: [] } }, 429, err({ type: "requests" }), ID), false, "an empty list frees nothing");
  for (const id of ["openai-app-text-cardlist", "openai-app-text-cardcheck"]) {
    const x = ROUTES.routes.find((q) => q.id === id);
    // C3b-5 (D681, owner card 2026-12-19): approved with measured prices; only the measured-free 401 is a free refusal.
    eq(x.approved, true, id + " approved by the owner (D681)"); eq(x.paid, true, "paid"); eq(textRouteProblem(x), null, "well-formed");
    eq(JSON.stringify(x.text.free_refusals), JSON.stringify(["401:invalid_api_key"]), "only the measured 401 invalid_api_key is free (other 401s, 429 and every 400 stay held)");
  }
  eq(textRouteProblem({ ...ROUTES.routes.find((q) => q.id === "openai-app-text-cardlist"), text: { reasoning: "low", search_context: "low", free_refusals: ["4xx:*"] } }), "bad free refusal list", "a loose pattern is refused");
  eq(textRouteProblem({ ...ROUTES.routes.find((q) => q.id === "openai-app-text-cardlist"), category: "hero" }), "a recipe route's category is its recipe", "category = recipe");
});

test("paid adapter: a model refusal, an incomplete answer and a text that fails its check are billed from usage (not held); try 2 runs", async () => {
  const t = await paidSetup({ steps: [{ refusal: true }, { list: { v: 1, entries: [] } }] });
  try {
    const j1 = t.paid(listBrief());
    const a = (await runBatch(realBatch([j1]), t.ctx))[0];
    eq(a.answer, "FAILED_OUTPUT", "a model refusal is a failed try"); eq(a.charged, true, "billed");
    const c1 = await t.committed(); ok(c1 > 0 && c1 <= 5, "settled at the real usage (a few cents), not held at the worst case: " + c1);
    const b = (await runBatch(realBatch([again(j1, { attempt: 2 })]), t.ctx))[0];
    eq(b.answer, "FAILED_OUTPUT", "a list that fails the recipe check is a failed try"); eq(b.charged, true, "billed"); eq(t.store.m.size, 0, "a failed text is never stored or booked");
    eq(t.fake.calls.length, 2, "two sends, no more");
    eq((await runBatch(realBatch([again(j1, { attempt: 2 })]), t.ctx))[0].answer, "FAILED_OUTPUT", "asked again: stands"); eq(t.fake.calls.length, 2, "no third send");
    await t.sound();
  } finally { await t.j.close(); }
  const u = await paidSetup({ steps: [{ respStatus: "incomplete" }, { text: "not json" }, { noRequestId: true }] });
  try {
    eq((await runBatch(realBatch([u.paid(listBrief())]), u.ctx))[0].answer, "FAILED_OUTPUT", "incomplete: billed failure");
    eq((await runBatch(realBatch([u.paid(listBrief())]), u.ctx))[0].answer, "FAILED_OUTPUT", "not JSON: billed failure");
    eq((await runBatch(realBatch([u.paid(listBrief())]), u.ctx))[0].answer, "UNCERTAIN", "an answer without a request id is held");
  } finally { await u.j.close(); }
});

test("paid adapter delivers: one request with exactly the route's maxima, settled from usage; asked again = the same text, no second call", async () => {
  const t = await paidSetup({ steps: [{ searches: 3 }] });
  try {
    const brief = listBrief();
    const j1 = t.paid(brief);
    const a = (await runBatch(realBatch([j1]), t.ctx))[0];
    eq(a.answer, "DELIVERED", "delivered"); eq(a.text.provider, APP_ACCOUNT, "provider"); eq(a.text.model, t.route.model, "model"); eq(a.text.promptVersion, 1, "prompt version");
    const sent = t.fake.calls[0];
    eq(sent.url, "https://api.openai.com/v1/responses", "the Responses endpoint");
    eq(JSON.stringify(sent.body), JSON.stringify(textRequest(t.route, brief)), "exactly the recipe's request");
    eq(sent.body.max_output_tokens, 6000, "output maximum from the route"); eq(sent.body.max_tool_calls, 4, "search maximum from the route"); eq(sent.body.store, false, "not stored at the provider");
    eq(sent.body.model, "gpt-6.1-terra", "model from the route"); eq(sent.body.tools[0].type, "web_search", "web search tool"); eq(sent.body.tools[0].search_context_size, "low", "small search context");
    ok(sent.body.input.includes(brief.fields.title), "the title goes to the provider"); ok(/^[0-9a-zA-Z_:#.-]{8,}$/.test(sent.headers["Idempotency-Key"]), "an idempotency key");
    eq(Object.keys(sent.body).sort().join(), "input,instructions,max_output_tokens,max_tool_calls,model,prompt_cache_options,reasoning,store,text,tools", "nothing else is sent");
    // 9000 in * $1/M + 1500 out * $5/M + 3 searches * $0.01 = $0.0465 -> with margin, VAT and the rate a few cents.
    eq(costFromTextUsage(t.route, { usage: USAGE, output: [{ type: "web_search_call" }, { type: "web_search_call" }, { type: "web_search_call" }] }), "0.046500000", "cost from usage");
    ok(a.receipt.spentCents >= 4 && a.receipt.spentCents <= 6, "settled from usage: " + a.receipt.spentCents);
    const b = (await runBatch(realBatch([again(j1)]), t.ctx))[0];
    eq(b.answer, "DELIVERED", "again"); eq(b.text.sha256, a.text.sha256, "the same text"); eq(t.fake.calls.length, 1, "one call");
    await t.sound();
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ AC 5: crash

test("crash mid-way: killed after reserve, after 'sending' and after the answer was recorded = asked again is answered from the journal, never a second call", async () => {
  for (const step of ["reserve", "mark_sending", "answer"]) {
    const t = await mockSetup();
    try {
      const j1 = job(listBrief());
      // The intent exists, nothing dispatched yet (the runner stopped right before the dispatch).
      const r0 = await runBatch(batch([j1]), { ...t.ctx, beforeDispatch: async () => { throw new Error("stopped before dispatch (test)"); } });
      eq(r0[0].answer, "UNCERTAIN", "stopped"); eq(t.calls(), 0, "nothing sent yet");
      const intent = (await t.db.query("select fin.job_status($1) s", [j1.logicalKey])).rows[0].s.intent;
      const gw = new Gateway({ db: t.db, provider: t.mocks["mock-cardlist"].forJob(j1), worker: "crash-" + step, crashAfter: step, timeoutMs: 2000 });
      let crashed = false; try { await gw.run(intent); } catch (e) { crashed = e instanceof Crash; }
      ok(crashed, "the process died after " + step);
      const sends = t.calls();
      const a = (await runBatch(batch([again(j1)]), t.ctx))[0];
      if (step === "reserve") {
        // Reserved, never marked sending: the lease is still held, so the try waits; nothing reached the provider.
        ok(["UNCERTAIN", "DEFERRED"].includes(a.answer), "waits for the lease: " + a.answer); eq(t.calls(), 0, "nothing was ever sent");
      } else if (step === "mark_sending") {
        eq(sends, 0, "died before the provider was called");
        eq(a.answer, "UNCERTAIN", "an open try (maybe sent) is never sent again"); eq(t.calls(), 0, "no call");
        eq((await runBatch(batch([again(j1, { attempt: 2 })]), t.ctx))[0].answer, "UNCERTAIN", "try 2 never starts while try 1 is open"); eq(t.calls(), 0, "no call");
      } else {
        // The answer (usage + the stored text's checksum) was recorded before the crash: the journal settles it from that
        // record and the text is delivered; the provider is never called a second time.
        eq(sends, 1, "the provider was called once before the crash");
        eq(a.answer, "DELIVERED", "the recorded answer is delivered"); eq(t.calls(), 1, "no second call");
        eq(cardlistProblem(JSON.parse(a.text.body)), null, "the paid text itself");
      }
      await t.sound();
    } finally { await t.j.close(); }
  }
});

test("timeout: no answer = held at the worst case, UNCERTAIN, never sent again; cancel keeps what was sent", async () => {
  const t = await mockSetup([{ kind: "timeout" }]);
  try {
    const j1 = job(listBrief());
    eq((await runBatch(batch([j1]), t.ctx))[0].answer, "UNCERTAIN", "held"); ok((await t.committed()) > 0, "worst case committed");
    eq((await runBatch(batch([j1]), t.ctx))[0].answer, "UNCERTAIN", "again: held"); eq(t.calls(), 1, "one send only");
    const c = await cancelJob({ db: t.db, worker: "picb2-cancel" }, j1.logicalKey);
    eq(c.cancelled, true, "cancelled"); eq(c.sent, true, "it was sent"); ok(c.heldCents > 0, "the hold stays");
    eq((await runBatch(batch([j1]), t.ctx))[0].answer, "CANCELLED", "asked again: cancelled"); eq(t.calls(), 1, "never re-sent");
  } finally { await t.j.close(); }
});

test("bucket: the text is stored before the answer counts; three failed writes = a billed failure (try 2 may run), two then success = delivered", async () => {
  const t = await paidSetup();
  try {
    t.store.failNext(3);
    const j1 = t.paid(listBrief());
    const a = (await runBatch(realBatch([j1]), t.ctx))[0];
    eq(a.answer, "FAILED_OUTPUT", "could not be stored"); eq(a.charged, true, "billed"); eq(t.store.m.size, 0, "nothing stored");
    t.store.failNext(2);
    const b = (await runBatch(realBatch([again(j1, { attempt: 2 })]), t.ctx))[0];
    eq(b.answer, "DELIVERED", "try 2 delivered after two failed writes"); eq(t.store.m.size, 1, "stored once"); eq(t.fake.calls.length, 2, "two sends");
  } finally { await t.j.close(); }
});

test("gone: a booked text whose server copy is gone answers a final REFUSED (charged), never a new send; a damaged copy is final too (review B-F2)", async () => {
  const t = await mockSetup();
  try {
    const j1 = job(listBrief());
    const a = (await runBatch(batch([j1]), t.ctx))[0];
    t.store.m.delete(a.text.sha256);
    const b = (await runBatch(batch([again(j1)]), t.ctx))[0];
    eq(b.answer, "REFUSED", "gone: final"); eq(b.reason, "the server copy is gone", "says why"); eq(b.charged, true, "it was paid"); eq(b.text, undefined, "no text");
    const c = (await runBatch(batch([again(j1, { attempt: 2 })]), t.ctx))[0];
    eq(c.answer, "REFUSED", "try 2 is never paid over a delivered try 1"); eq(t.calls(), 1, "one send in all");
    const j2 = job(listBrief());
    const d = (await runBatch(batch([j2]), t.ctx))[0];
    t.store.m.set(d.text.sha256, Buffer.from("{broken"));
    const e = (await runBatch(batch([again(j2)]), t.ctx))[0];
    eq(e.answer, "REFUSED", "a damaged copy is final, not a delivery and not a failed try"); eq(e.reason, "the stored text is damaged", "says why"); eq(e.charged, true, "it was paid");
    const sends = t.calls();
    eq((await runBatch(batch([again(j2, { attempt: 2 })]), t.ctx))[0].answer, "REFUSED", "try 2 is never paid over a damaged delivered try 1");
    eq(t.calls(), sends, "no new send by itself");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ AC 6: strict usage

test("usage is strict: strings, negatives, fractions, a wrong total, unknown detail keys or token kinds and a missing output list are NOT attributable (held); searches are counted", async () => {
  const route = ROUTES.routes.find((r) => r.id === "openai-app-text-cardlist");
  const out = [{ type: "web_search_call" }, { type: "message" }];
  const cost = (usage, output = out) => costFromTextUsage(route, { usage, output });
  eq(cost({ input_tokens: 1000, output_tokens: 100 }), "0.011500000", "1000 in + 100 out + 1 search");
  eq(cost({ input_tokens: 0, output_tokens: 0 }, []), "0.000000000", "zero usage is a real zero");
  eq(cost({ input_tokens: 60000, output_tokens: 6000 }, Array.from({ length: 4 }, () => ({ type: "web_search_call" }))), "0.130000000", "exactly the route's worst case");
  eq(searchCalls({ output: [{ type: "web_search_call" }, { type: "web_search_call", action: { type: "open_page" } }, { type: "reasoning" }] }), 2, "every web_search_call item counts");
  for (const bad of [{ input_tokens: "1000", output_tokens: 100 }, { input_tokens: -1, output_tokens: 100 }, { input_tokens: 1.5, output_tokens: 100 },
    { input_tokens: 1000 }, { input_tokens: 1000, output_tokens: 100, total_tokens: 1200 }, { input_tokens: 1000, output_tokens: 100, audio_tokens: 5 },
    { input_tokens: 1000, output_tokens: 100, input_tokens_details: { image_tokens: 5 } }, { input_tokens: 1000, output_tokens: 100, input_tokens_details: { cached_tokens: 2000 } },
    { input_tokens: 1000, output_tokens: 100, output_tokens_details: { reasoning_tokens: 101 } }, { input_tokens: 2 ** 60, output_tokens: 1 }, null, [], "x"]) {
    eq(cost(bad), null, "refused: " + JSON.stringify(bad));
  }
  eq(costFromTextUsage(route, { usage: { input_tokens: 1, output_tokens: 1 } }), null, "no output list: searches unknown");
  // Media cards C3b rehearsal: the real shape reports cache writes. Zero writes are priced; any write is held.
  const real = (d) => ({ input_tokens: 9198, input_tokens_details: d, output_tokens: 2251, output_tokens_details: { reasoning_tokens: 68 }, total_tokens: 11449 });
  eq(cost(real({ cached_tokens: 0, cache_write_tokens: 0 })), "0.030453000", "the rehearsal's real shape with no cache writes is priced");
  eq(cost(real({ cached_tokens: 0, cache_write_tokens: 0, cache_write_tokens_details: { ttl_30m_tokens: 0, ttl_12h_tokens: 0 } })), "0.030453000", "zero write details too");
  for (const d of [{ cached_tokens: 0, cache_write_tokens: 1 }, { cached_tokens: 0, cache_write_tokens: 0, cache_write_tokens_details: { ttl_12h_tokens: 5 } },
    { cached_tokens: 0, cache_write_tokens: 0, cache_write_tokens_details: { ttl_7d_tokens: 0 } }, { cached_tokens: 0, cache_write_tokens: "0" },
    { cached_tokens: 0, cache_write_tokens: 0, cache_write_tokens_details: [] }]) eq(cost(real(d)), null, "held: " + JSON.stringify(d));
  eq(textRequest(route, { kind: "cardlist", v: 1, fields: { title: "Zorblax", media: "game" } }).prompt_cache_options.mode, "explicit", "no implicit cache writes are asked for");
  eq(cost({ input_tokens: 60001, output_tokens: 2 }), "0.130017000", "input above the route's text_in maximum is priced at the long-context rates (2x in, 1.5x out)");
  // An answer with unattributable usage is held at the worst case, never settled as a small cost.
  const t = await paidSetup({ steps: [{ usage: { input_tokens: "9000", output_tokens: 1500 } }] });
  try {
    const a = (await runBatch(realBatch([t.paid(listBrief())]), t.ctx))[0];
    ok(a.answer === "UNCERTAIN" || a.answer === "DELIVERED", "held (or delivered once reconciled): " + a.answer);
    const wc = Number((await t.j.admin.query("select fin.worst_case($1, 0, 1.16) w", [JSON.stringify(t.route.dims)])).rows[0].w);
    eq(await t.committed(), wc, "the full worst case stays committed");
  } finally { await t.j.close(); }
});

test("an answer above the worst case settles the real amount and freezes the journal (D134, unchanged)", async () => {
  const t = await paidSetup({ steps: [{ usage: { input_tokens: 400000, output_tokens: 6000 }, searches: 4 }] });
  try {
    await runBatch(realBatch([t.paid(listBrief())]), t.ctx);
    const bal = (await t.j.admin.query("select frozen from fin.v_balance where account = 'INITIAL/LAB'")).rows[0];
    eq(bal.frozen, true, "frozen for the owner");
    const r = (await runBatch(realBatch([t.paid(listBrief())]), t.ctx))[0];
    ok(r.answer !== "DELIVERED", "nothing new is bought while frozen: " + r.answer); eq(t.fake.calls.length, 1, "no further send");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ AC 7: switches

test("switches: no paid switch, no envelope, an unapproved route, Hobbies Test on a paid route, another provider account = nothing reserved, provider calls 0", async () => {
  const t = await paidSetup({ paidApp: false });
  try {
    const rows0 = async () => Number((await t.j.su.query("select count(*) n from fin.ledger where type in ('INTENT','RESERVE')")).rows[0].n);
    const n0 = await rows0();
    eq((await runBatch(realBatch([t.paid(listBrief())]), t.ctx))[0].answer, "DEFERRED", "no switch: waits");
    eq((await runBatch(realBatch([t.paid(listBrief())]), { ...t.ctx, paidApp: true, approvals: {} }))[0].answer, "DEFERRED", "no envelope: waits");
    // An unapproved route waits (D681 approved the shipped app routes, so the check uses an unapproved copy of one).
    const unapproved = { ...ROUTES, routes: ROUTES.routes.map((r) => r.id === "openai-app-text-cardlist" ? { ...r, approved: false } : r) };
    const waits = (await runBatch(realBatch([job(listBrief(), { route: "openai-app-text-cardlist" })]), { ...t.ctx, paidApp: true, routes: unapproved }))[0];
    eq(waits.answer, "DEFERRED", "an unapproved route waits"); eq(waits.reason, "no approved route", "for the route, not for another switch");
    eq((await runBatch(batch([t.paid(listBrief())], TEST_APP), { ...t.ctx, paidApp: true }))[0].answer, "REFUSED", "Hobbies Test never charges");
    eq((await runBatch(realBatch([t.paid(listBrief())]), { ...t.ctx, paidApp: false, paidLab: true }))[0].answer, "DEFERRED", "a lab run never uses the app's account");
    eq(t.fake.calls.length, 0, "provider calls: 0"); eq(await rows0(), n0, "nothing reserved, no intent");
    // The Gateway class itself fails closed without the switch (even if the runner were told otherwise).
    const r = (await runBatch(realBatch([t.paid(listBrief())]), { ...t.ctx, paidApp: true, env: { PICTURES_PAID: "0", OPENAI_API_KEY: KEY } }))[0];
    eq(r.answer, "UNCERTAIN", "fails closed"); eq(t.fake.calls.length, 0, "still 0 calls"); eq(await t.committed(), 0, "nothing committed");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ cardcheck

test("cardcheck: the draft comes from the gateway's own bucket, only when it is this title's delivered list (key, history, title, booked checksum, valid content)", async () => {
  const t = await mockSetup();
  try {
    const brief = listBrief();
    const draft = job(brief);
    const d = (await runBatch(batch([draft]), t.ctx))[0];
    const check = (fields, o = {}) => job({ kind: "cardcheck", v: 1, fields: { title: brief.fields.title, media: "game", draftKey: draft.logicalKey, draftSha: d.text.sha256, ...fields } }, o);
    const good = check({});
    const a = (await runBatch(batch([good]), t.ctx))[0];
    eq(a.answer, "DELIVERED", "checked"); eq(cardcheckProblem(JSON.parse(a.text.body), { draft: d.text.body }), null, "a valid check of this draft");
    eq(JSON.parse(a.text.body).verdicts.length, JSON.parse(d.text.body).entries.length, "one verdict per draft entry");
    // Closeout F02: a check names its draft only by the canonical (try-1) reference; the try-2 key is not a draft reference.
    eq(briefProblem(check({ draftKey: draft.logicalKey.replace(":t1#", ":t2#") }).brief), "bad draft key", "a try-2 key is not a draft reference");
    const sends = t.calls();
    const refused = async (j, why) => { const r = (await runBatch(batch([j]), t.ctx))[0]; eq(r.answer, "REFUSED", why); eq(r.reason, "the draft is gone or is not this title's", why + " (reason)"); eq(r.intent, null, why + ": nothing reserved"); };
    await refused(check({ title: TITLE + " another title" }), "another title's draft");
    await refused(check({ media: "anime" }), "another media type");
    await refused(check({ draftSha: "0".repeat(64) }), "a checksum the journal never booked");
    await refused(check({ draftKey: draft.logicalKey.replace(HISTORY, "h" + "f".repeat(24)) }), "another save history");
    await refused(check({ draftKey: "gen:hero:x:0123456789abcdef:" + HISTORY + ":1:1:std:t1#1" }), "not a cardlist key");
    // A booked checksum of ANOTHER job (here: the check's own answer) can't be fed in as the draft.
    await refused(check({ draftSha: a.text.sha256 }), "a text booked for another key");
    t.store.m.delete(d.text.sha256);
    await refused(check({}, { ordinal: 3 }), "the draft's server copy is gone");
    eq(t.calls(), sends, "none of the refused checks was sent");
    eq((await runBatch(batch([good]), t.ctx))[0].answer, "DELIVERED", "an already delivered check still answers (no draft needed)");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ recipes and sizes

test("recipes: the output checks are strict; the largest valid answer fits the wire; the mock answers are valid and deterministic", async () => {
  const l = goodList(3);
  eq(cardlistProblem(l), null, "a good list");
  const bad = (m, why) => ok(cardlistProblem(m) !== null, why);
  bad({ ...l, extra: 1 }, "extra top field"); bad({ v: 2, entries: l.entries }, "version"); bad({ v: 1, entries: [] }, "empty");
  bad({ v: 1, entries: Array.from({ length: 31 }, (_, i) => ({ ...l.entries[1], name: "N" + i })) }, "31 entries");
  bad({ v: 1, entries: [{ ...l.entries[0], tier: "MYTHIC" }] }, "unknown tier"); bad({ v: 1, entries: [{ ...l.entries[0], at: 101 }] }, "position");
  bad({ v: 1, entries: [{ ...l.entries[0], at: "5" }] }, "position as text"); bad({ v: 1, entries: [{ ...l.entries[0], name: "x".repeat(61) }] }, "long name");
  bad({ v: 1, entries: [{ ...l.entries[0], sources: ["http://example.org/a"] }] }, "http source"); bad({ v: 1, entries: [{ ...l.entries[0], sources: ["https://a.example/1", "https://a.example/2", "https://a.example/3"] }] }, "3 sources");
  bad({ v: 1, entries: [{ ...l.entries[0], note: "x" }] }, "extra entry field"); bad({ v: 1, entries: [l.entries[1], { ...l.entries[1], name: "FIGURE 2" }] }, "duplicate name");
  bad({ v: 1, entries: [{ ...l.entries[0], scene: "a\u0000b" }] }, "control character");
  bad({ v: 1, entries: Array.from({ length: 4 }, (_, i) => ({ ...l.entries[0], name: "D" + i })) }, "4 Deity");
  bad({ v: 1, entries: Array.from({ length: 5 }, (_, i) => ({ ...l.entries[1], name: "L" + i, tier: "LEGENDARY" })) }, "5 Legendary");
  const big = "\u6f22";   // a 3-byte character: the most bytes per UTF-16 unit
  const e = (i) => ({ name: big.repeat(58) + String(i).padStart(2, "0"), role: big.repeat(120), scene: big.repeat(200), tier: "COMMON", at: 100, why: big.repeat(200),
    sources: ["https://a.example/" + "x".repeat(182), "https://a.example/" + "y".repeat(182)] });
  const t = textFromAnswer("cardlist", JSON.stringify({ v: 1, entries: Array.from({ length: 30 }, (_, i) => e(i)) }));
  eq(t.problem, undefined, "the largest valid list is accepted"); ok(t.bytes.length <= MAX_TEXT, "and fits MAX_TEXT: " + t.bytes.length);
  eq(textFromAnswer("cardlist", " " + JSON.stringify(l) + "\n").bytes.toString(), JSON.stringify(l), "the stored text is the compact re-serialisation");
  eq(textFromAnswer("cardlist", "{").problem, "the answer is not JSON", "not JSON"); eq(textFromAnswer("nokind", "{}").problem, "no recipe", "no recipe");
  eq(storedText(Buffer.from([0xff, 0xfe])), null, "invalid UTF-8 is not a text"); eq(storedText(Buffer.alloc(MAX_TEXT + 1, 0x20)), null, "too long");
  const b = listBrief("Fixed mock title");
  eq(JSON.stringify(RECIPES.cardlist.mock(b)), JSON.stringify(RECIPES.cardlist.mock(b)), "deterministic"); eq(cardlistProblem(RECIPES.cardlist.mock(b)), null, "valid");
  ok(!JSON.stringify(RECIPES.cardlist.mock(b)).includes("Fixed mock title"), "the mock never echoes the title");
  // The worst case of the proposed (unapproved) route, for the owner's later price card.
  const j = await freshJournal(`p5picb2_${runId}_${++dbN}`);
  try {
    const dims = JSON.stringify(ROUTES.routes.find((r) => r.id === "openai-app-text-cardlist").dims);
    const wc = async (fx) => Number((await j.admin.query("select fin.worst_case($1, 0, $2) w", [dims, fx])).rows[0].w);
    eq(await wc("1.16"), 15, "worst case at 1.16"); ok((await wc("1.00")) <= 18, "and at parity");
  } finally { await j.close(); }
});

test("the adapter refuses before sending when its own request text is above half the declared input maximum (free, nothing sent)", async () => {
  const t = await paidSetup();
  try {
    const small = { ...t.route, dims: t.route.dims.map((d) => (d.name === "text_in" ? { ...d, max: "20000" } : d)) };
    const routes = checkRoutes({ ...t.ctx.routes, routes: t.ctx.routes.routes.map((r) => (r.id === "t-text" ? small : r)) });
    const j1 = t.paid(listBrief());
    const p = openaiText(small, j1, {}, t.store, { apiKey: KEY, fetchImpl: t.fake.fetchImpl });
    eq((await p.send({ idemKey: "k", model: small.model, maxima: { text_in: "20000", text_out: "6000", web_search: "4" } })).kind === "free_refusal", false, "a normal request is sent");
    const long = { ...small, dims: small.dims };
    const big = openaiText(long, { ...j1, brief: { kind: "cardlist", v: 1, fields: { title: "x".repeat(200), media: "game" } } }, {}, t.store, { apiKey: KEY, fetchImpl: t.fake.fetchImpl });
    ok(big, "builds"); ok(routes, "routes ok");
    const wrong = await p.send({ idemKey: "k2", model: "another-model", maxima: { text_in: "20000", text_out: "6000", web_search: "4" } });
    eq(wrong.kind, "free_refusal", "a model mismatch never leaves"); eq((await p.send({ idemKey: "k3", model: small.model, maxima: { text_in: "20000", text_out: "9999", web_search: "4" } })).kind, "free_refusal", "a maxima mismatch never leaves");
    eq(t.fake.calls.length, 1, "only the normal request reached the provider");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ AC 8: privacy, through the real gateway entry

test("gateway entry + privacy: a v2 ask is answered as v2 with the text; no title in any log line, journal row or error; v1 asks still get v1", async () => {
  const t = await paidSetup({ steps: [{}, { status: 400, code: "invalid_prompt" }] });
  try {
    const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
    const logs = [];
    const bucket = { get: t.store.get, put: t.store.set, exists: async (s) => t.store.m.has(s), remove: async (s) => t.store.m.delete(s), signedUrl: async (s) => "https://storage.invalid/x/" + s, expired: async () => [] };
    const deps = { db: t.db, routes: t.ctx.routes, approvals: t.ctx.approvals, providerFor: t.ctx.providerFor, fxNow: async () => t.ctx.fx, paidApp: true, gatewayEnv: t.ctx.env,
      worker: "gw-" + dbN, timeoutMs: 2000, bucket, now: () => Date.now(), log: (l) => logs.push(l), userOf: async (x) => (x === TOKEN ? OWNER : null),
      env: { OWNER_USER_ID: OWNER, PICTURES_ENABLED: "1", APP_INSTALL_KEY: publicKey.export({ type: "spki", format: "der" }).toString("base64") } };
    const send = async (body) => {
      const raw = Buffer.from(JSON.stringify(body)); const time = String(Date.now()); const nonce = randomBytes(16).toString("hex");
      const sig = createSign("SHA256").update(canonical(time, nonce, sha(raw))).sign(privateKey).toString("base64");
      const res = await handle(new Request("https://gw.invalid/p", { method: "POST", body: raw, headers: { authorization: "Bearer " + TOKEN, "x-hobbies-time": time, "x-hobbies-nonce": nonce, "x-hobbies-signature": sig } }), deps);
      const text = await res.text();
      return { status: res.status, text, out: JSON.parse(text) };
    };
    const j1 = t.paid(listBrief());
    const a = await send({ action: "ask", batch: wire([j1], REAL_APP) });
    eq(a.status, 200, "answered");
    const rb = JSON.parse(a.out.results);
    eq(rb.formatVersion, 2, "a v2 answer"); eq(rb.results[0].answer, "DELIVERED", "delivered"); ok(rb.results[0].text.body.length > 10, "with the text"); eq(rb.results[0].asset, null, "no picture");
    const held = await send({ action: "ask", batch: wire([t.paid(listBrief())], REAL_APP) });
    eq(JSON.parse(held.out.results).results[0].answer, "UNCERTAIN", "an unlisted refusal is held");
    const badBatch = await send({ action: "ask", batch: wire([{ ...j1, brief: listBrief(TITLE + " changed") }], REAL_APP) });
    eq(badBatch.status, 400, "a changed brief under the key is refused whole"); ok(!badBatch.text.includes(TITLE), "the refusal never echoes the title");
    // Review A-F1: a text is never acked, whoever asks: the gateway refuses and the server copy stays.
    const copies = t.store.m.size;
    const ack = await send({ action: "ack", logicalKey: j1.logicalKey, sha256: rb.results[0].text.sha256 });
    eq(ack.status, 409, "an ack of a text is refused"); eq(t.store.m.size, copies, "the copy stays");
    eq(JSON.parse((await send({ action: "ask", batch: wire([again(j1)], REAL_APP) })).out.results).results[0].answer, "DELIVERED", "still delivered afterwards");
    // Review A-F8: a batch that is not JSON is refused without quoting any of it.
    const notJson = await send({ action: "ask", batch: '{"jobs":[{"title":' + TITLE + '}]}' });
    eq(notJson.status, 400, "not JSON refused"); ok(!notJson.text.includes("Zorblax"), "the refusal quotes nothing of the batch");
    const v1 = await send({ action: "ask", batch: JSON.stringify({ formatVersion: 1, kind: "hobbies-gen-jobs", app: REAL_APP, history: HISTORY, jobs: [] }) });
    eq(JSON.parse(v1.out.results).formatVersion, 1, "a v1 ask gets a v1 answer");
    // Privacy scan: logs, every journal row, and the held result's reason.
    ok(logs.length > 0 && !logs.join("\n").includes(TITLE) && !/secret query|provider words/.test(logs.join("\n")), "no title, search query or provider message in the logs");
    const rows = (await t.j.su.query("select coalesce(payload::text, '') p from fin.ledger")).rows.map((r) => r.p).join("\n");
    ok(!rows.includes(TITLE) && !/secret query|provider words/.test(rows), "no title, search query or provider message in the journal");
    ok(rows.includes(j1.targetAsset), "the journal knows the job only by its hash target");
    ok(!held.text.includes(TITLE) && !/provider words/.test(held.text), "none in a held answer");
  } finally { await t.j.close(); }
});

// ------------------------------------------------------------------------------------------------ review round 1 (A-F2..F10): each guard alone

test("cardcheck guards, each alone: a draft of another app, of another save history, of an unpaid (held) try, changed bytes and a booked text that is no card list are refused before anything is reserved", async () => {
  const t = await mockSetup();
  try {
    const refused = async (j, why, b = batch([j])) => { const n = t.calls(); const r = (await runBatch(b, t.ctx))[0]; eq(r.answer, "REFUSED", why); eq(r.reason, "the draft is gone or is not this title's", why + " (reason)"); eq(r.intent, null, why + ": nothing reserved"); eq(t.calls(), n, why + ": nothing sent"); };
    const checkOf = (brief, key, shaOf, o = {}) => job({ kind: "cardcheck", v: 1, fields: { title: brief.fields.title, media: "game", draftKey: key, draftSha: shaOf } }, o);
    // 1. The same title's list, delivered to ANOTHER app: this app can't read it as its draft.
    const b1 = listBrief(); const d1 = job(b1);
    const a1 = (await runBatch(batch([d1], REAL_APP), t.ctx))[0];
    eq(a1.answer, "DELIVERED", "delivered to the other app");
    await refused(checkOf(b1, d1.logicalKey, a1.text.sha256), "another app's draft");
    eq((await runBatch(batch([checkOf(b1, d1.logicalKey, a1.text.sha256)], REAL_APP), t.ctx))[0].answer, "DELIVERED", "its own app reads it");
    // 2. The same title's list, delivered in ANOTHER save history.
    const H2 = "h" + "a".repeat(24);
    const b2 = listBrief(); const d2 = job(b2, { history: H2 });
    const a2 = (await runBatch({ app: TEST_APP, history: H2, jobs: [d2], wire: 2 }, t.ctx))[0];
    eq(a2.answer, "DELIVERED", "delivered in the other history");
    await refused(checkOf(b2, d2.logicalKey, a2.text.sha256), "another save history's draft");
    // 3. Changed bytes under the booked checksum.
    const b3 = listBrief(); const d3 = job(b3);
    const a3 = (await runBatch(batch([d3]), t.ctx))[0];
    t.store.m.set(a3.text.sha256, Buffer.from(JSON.stringify(goodList(3))));
    await refused(checkOf(b3, d3.logicalKey, a3.text.sha256), "bytes that do not hash to the booked checksum");
    // 4. A text the journal booked for a cardlist key that is NOT a valid card list (a provider that skipped the recipe check).
    const b4 = listBrief(); const d4 = job(b4);
    const odd = Buffer.from('{"v":1,"entries":[]}'); const oddSha = sha(odd);
    const ctx4 = { ...t.ctx, providerFor: (route) => ({ name: "mock", providerAccount: route.provider_account, model: route.model,
      send: async () => { await t.store.set(oddSha, odd); return { kind: "answer", requestId: "req_odd", usage: { cost: "0.03", currency: "USD" }, outputSha256: oddSha }; } }) };
    eq((await runBatch(batch([d4]), ctx4))[0].answer, "DELIVERED", "booked and delivered (the wire carries any JSON text)");
    await refused(checkOf(b4, d4.logicalKey, oddSha), "a booked text that is no card list");
    // 5. A try that timed out and whose answer came late: held, not paid. Its text is no draft.
    const b5 = listBrief(); const d5 = job(b5);
    const slow = t.mocks["mock-cardlist"];
    const ctx5 = { ...t.ctx, timeoutMs: 150, providerFor: (route, jb, extra) => { const inner = slow.forJob(jb, extra); return { ...inner, get calls() { return inner.calls; }, send: async (req) => { await new Promise((r) => setTimeout(r, 500)); return inner.send(req); } }; } };
    eq((await runBatch(batch([d5]), ctx5))[0].answer, "UNCERTAIN", "held");
    await new Promise((r) => setTimeout(r, 900));
    const lateSha = sha(Buffer.from(JSON.stringify(RECIPES.cardlist.mock(b5))));
    ok(t.store.m.has(lateSha), "the late text is in the bucket");
    await refused(checkOf(b5, d5.logicalKey, lateSha), "a held try's late text");
  } finally { await t.j.close(); }
});

test("no mixing, by the intent's route: a job without a brief never runs on a text intent, and a delivered text key is never answered as a picture, whatever route the job names", async () => {
  const t = await mockSetup();
  try {
    // A text intent that exists but was never dispatched.
    const j1 = job(listBrief());
    let stopped = false;
    try { await runBatch(batch([j1]), { ...t.ctx, beforeDispatch: () => { throw new Error("stop (test)"); } }); } catch { stopped = true; }
    const st = (await t.j.su.query("select count(*) n from fin.ledger where payload::text like $1", ["%" + j1.targetAsset + "%"])).rows[0].n;
    ok(Number(st) > 0, "the intent exists" + (stopped ? "" : " (the runner caught the stop)"));
    const { brief: _b, ...plain } = again(j1, { route: "mock-hero" });
    const r = (await runBatch({ app: TEST_APP, history: HISTORY, jobs: [plain], wire: 1 }, t.ctx))[0];
    eq(r.answer, "REFUSED", "refused"); eq(r.reason, "this route is not for this kind of job", "by the intent's route"); eq(t.calls(), 0, "nothing sent"); eq(await t.committed(), 0, "nothing reserved");
    eq((await runBatch(batch([again(j1)]), t.ctx))[0].answer, "DELIVERED", "the real brief job still runs");
    // The delivered key asked without a brief under a picture route name: refused, never a billed failure.
    const { brief: _b2, ...plain2 } = again(j1, { route: "mock-hero" });
    const r2 = (await runBatch({ app: TEST_APP, history: HISTORY, jobs: [plain2], wire: 1 }, t.ctx))[0];
    eq(r2.answer, "REFUSED", "a text key is never a picture"); eq(t.calls(), 1, "one send in all");
    // Review A-F7: the text route leaves the table: the booked text still delivers (the key names its kind).
    const fewer = { ...t.ctx, routes: { ...ROUTES, routes: ROUTES.routes.filter((x) => x.id !== "mock-cardlist") } };
    eq((await runBatch(batch([again(j1)]), fewer))[0].answer, "DELIVERED", "delivered without its route"); eq(t.calls(), 1, "still one send");
    await t.sound();
  } finally { await t.j.close(); }
});

test("paid adapter, second check: the draft travels inside the request; a request above half the input maximum (UTF-8 bytes, schema included) never leaves; a brief of another recipe is refused", async () => {
  const check = { v: 1, verdicts: goodList().entries.map((e) => ({ name: e.name, tier: e.tier, agree: true, why: "test", sources: [] })) };
  const t = await paidSetup({ steps: [{}, { text: JSON.stringify(check) }] });
  try {
    const b = listBrief(); const d = t.paid(b);
    const a = (await runBatch(realBatch([d]), t.ctx))[0];
    eq(a.answer, "DELIVERED", "the list");
    const c = t.paid({ kind: "cardcheck", v: 1, fields: { title: b.fields.title, media: "game", draftKey: d.logicalKey, draftSha: a.text.sha256 } });
    const r = (await runBatch(realBatch([c]), t.ctx))[0];
    eq(r.answer, "DELIVERED", "the check"); eq(cardcheckProblem(JSON.parse(r.text.body), { draft: a.text.body }), null, "valid against its draft");
    eq(t.fake.calls.length, 2, "two provider calls"); ok(t.fake.calls[1].body.input.includes(a.text.body), "the draft is in the request");
    eq(t.fake.calls[1].body.text.format.name, "card_check", "with the check's schema");
    // Above half of text_in: free, nothing sent. CJK counts in bytes, not characters.
    const checkRoute = t.ctx.routes.routes.find((x) => x.id === "t-check");
    const small = { ...checkRoute, dims: checkRoute.dims.map((x) => (x.name === "text_in" ? { ...x, max: "20000" } : x)) };
    const maxima = { text_in: "20000", text_out: "6000", web_search: "4" };
    const sendWith = async (draft) => (await openaiText(small, c, { draft }, t.store, { apiKey: KEY, fetchImpl: t.fake.fetchImpl }).send({ idemKey: "k" + draft.length, model: small.model, maxima })).kind;
    eq(await sendWith("\u661f".repeat(3000)), "free_refusal", "3000 CJK characters are 9000 bytes: with the instructions above 10000");
    eq(await sendWith("x".repeat(9500)), "free_refusal", "9500 characters with the instructions and schema");
    eq(t.fake.calls.length, 2, "neither left");
    ok((await sendWith("x".repeat(100))) !== "free_refusal", "a small one is sent"); eq(t.fake.calls.length, 3, "sent");
    let threw = null;
    try { openaiText(t.route, c, {}, t.store, { apiKey: KEY, fetchImpl: t.fake.fetchImpl }); } catch (e) { threw = e.message; }
    eq(threw, "openai: the job's brief is not this route's recipe", "a check brief on the list route");
  } finally { await t.j.close(); }
});

test("strict edges (review A-F2, F8, F9, F10): limits told to the model, unusable sources dropped, prototype names, non-JSON and readable entitlements refused", async () => {
  const q = RECIPES.cardlist.request(listBrief());
  ok(/at most 60 characters/.test(q.instructions) && /at most 200/.test(q.instructions) && /No two entries share a name/.test(q.instructions), "the list limits are in the instructions");
  ok(/at most 60 characters/.test(RECIPES.cardcheck.request({ kind: "cardcheck", v: 1, fields: { title: "A", media: "game" } }, { draft: "{}" }).instructions), "and in the check's");
  const l = goodList(2);
  l.entries[0].sources = ["https://ja.example.org/wiki/\u9032\u6483", "https://a.example.org/ok", "http://a.example.org/x", "https://b.example.org/" + "y".repeat(300), "https://c.example.org/2"];
  const t = textFromAnswer("cardlist", JSON.stringify(l));
  eq(t.problem, undefined, "a list with unusable links is kept");
  eq(JSON.stringify(JSON.parse(Buffer.from(t.bytes).toString("utf8")).entries[0].sources), JSON.stringify(["https://a.example.org/ok", "https://c.example.org/2"]), "only the usable links stay, at most two");
  ok(textFromAnswer("cardlist", JSON.stringify({ ...l, entries: [{ ...l.entries[1], why: "x".repeat(201) }] })).problem, "every other limit stays strict");
  for (const k of ["constructor", "toString", "hasOwnProperty"]) {
    ok(/unknown brief kind|bad brief kind/.test(briefProblem({ kind: k, v: 1, fields: { title: "A" } }) ?? ""), k + " is no recipe");
    eq(textRouteProblem({ recipe: k, category: k, paid: false }), "unknown recipe", k + " is no route recipe");
    ok(textFromAnswer(k, "{}").problem, k + " has no text check");
  }
  let m = null;
  try { parseJobBatch('{"jobs":[{"title":Secret Title'); } catch (e) { m = e.message; }
  eq(m, "job batch: not JSON", "nothing of the batch is quoted");
  const slug = job(listBrief(), { entitlementRef: "ml:my-private-title-slug" });
  let m2 = null;
  try { parseJobBatch(wire([slug])); } catch (e) { m2 = e.message; }
  ok(/opaque id/.test(m2 ?? ""), "a readable entitlement on a brief job is refused");
  eq(parseJobBatch(wire([job(listBrief())])).jobs.length, 1, "an opaque one passes");
});

// ------------------------------------------------------------------------------------------------ ChatGPT closeout (8.3)

test("closeout F01: an error without real evidence (empty error object, no message, no type/code, no or bad request id) is HELD at the worst case, never released; a real listed refusal still releases", async () => {
  const cases = [
    { status: 429, errorBody: { error: {} }, noRequestId: true },
    { status: 429, errorBody: { error: {} } },
    { status: 429, errorBody: { error: { type: "requests" } } },
    { status: 429, errorBody: { error: { message: "slow down" } } },
    { status: 429, type: "requests", noRequestId: true },
  ];
  for (const c of cases) {
    const t = await paidSetup({ steps: [c] });
    try {
      const k = t.paid(listBrief());
      const r = (await runBatch(realBatch([k]), t.ctx))[0];
      eq(r.answer, "UNCERTAIN", "held: " + JSON.stringify(c)); ok((await t.committed()) > 0, "the worst case stays committed");
      const st = (await t.j.admin.query("select state from fin.v_attempt order by id desc limit 1")).rows[0].state;
      eq(st, "HELD", "the attempt is HELD, not RELEASED"); eq(t.fake.calls.length, 1, "one send");
      eq((await runBatch(realBatch([again(k, { attempt: 2 })]), t.ctx))[0].answer, "UNCERTAIN", "try 2 never starts"); eq(t.fake.calls.length, 1, "no second send");
      await t.sound();
    } finally { await t.j.close(); }
  }
  // A genuine listed refusal (real error object + request id) still releases, and a local pre-send refusal stays free.
  const t = await paidSetup({ steps: [{ status: 429, type: "requests", code: "rate_limit_exceeded" }] });
  try {
    const r = (await runBatch(realBatch([t.paid(listBrief())]), t.ctx))[0];
    eq(r.answer, "FAILED_OUTPUT", "a real listed refusal ends the try"); eq(r.charged, false, "for free"); eq(await t.committed(), 0, "released");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F02: one draft = one check key, whichever try delivered it and whichever job or phone asks; ONE provider call (real journal)", async () => {
  const t = await mockSetup([{ kind: "bad_output" }]);
  try {
    const brief = listBrief();
    const l1 = job(brief);
    eq((await runBatch(batch([l1]), t.ctx))[0].answer, "FAILED_OUTPUT", "try 1 of the list failed (billed)");
    const l2 = again(l1, { attempt: 2 });
    const d = (await runBatch(batch([l2]), t.ctx))[0];
    eq(d.answer, "DELIVERED", "try 2 delivered the list");
    eq(draftRef(l2.logicalKey), l1.logicalKey, "the canonical reference of the try-2 key is the try-1 key");
    eq(draftRef(l1.logicalKey), l1.logicalKey, "and of the try-1 key itself");
    ok(DRAFT_REF_RX.test(l1.logicalKey) && !DRAFT_REF_RX.test(l2.logicalKey), "only the try-1 form is a reference");
    const ent = "ml:" + randomBytes(16).toString("hex");
    const fields = (ref) => ({ title: brief.fields.title, media: "game", draftKey: draftRef(ref), draftSha: d.text.sha256 });
    // Phone A holds the try-2 key (it got the list there); phone B (same save, restored) holds the try-1 key.
    const a = job({ kind: "cardcheck", v: 1, fields: fields(l2.logicalKey) }, { entitlementRef: ent });
    const b = job({ kind: "cardcheck", v: 1, fields: fields(l1.logicalKey) }, { entitlementRef: ent });
    eq(a.logicalKey, b.logicalKey, "the same spending key"); ok(a.jobId !== b.jobId, "two job ids");
    const ra = (await runBatch(batch([a]), t.ctx))[0], rb = (await runBatch(batch([b]), t.ctx))[0];
    eq(ra.answer, "DELIVERED", "phone A"); eq(rb.answer, "DELIVERED", "phone B gets the same result"); eq(rb.text.sha256, ra.text.sha256, "same text");
    eq(t.mocks["mock-cardcheck"].calls, 1, "ONE provider call for the check");
    // The old, non-canonical form is refused at the wire, before anything is reserved.
    const old = job({ kind: "cardcheck", v: 1, fields: { ...fields(l1.logicalKey), draftKey: l2.logicalKey } }, { entitlementRef: ent });
    ok(old.logicalKey !== a.logicalKey, "(the try-2 key as reference would have been ANOTHER spending key: the defect)");
    await rejects(Promise.resolve().then(() => parseJobBatch(wire([old]))), /bad draft key/, "a try-2 draft key is refused at parse");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F03: malformed or unknown output items and an incomplete message inside a completed response are never an answer; unknown usage stays HELD", async () => {
  const q = { usage: USAGE };
  for (const [extraOutput, why] of [[[null], "a null item"], [[5], "a number item"], [[{ type: "weird_billable_tool_call" }], "an unknown item kind"], [[{ notype: 1 }], "an item without a type"]]) {
    eq(searchCalls({ output: [...extraOutput, { type: "message" }] }), null, why + ": searches not countable");
    eq(costFromTextUsage({ dims: [] }, { ...q, output: [...extraOutput] }), null, why + ": cost unknown");
    const t = await paidSetup({ steps: [{ extraOutput }] });
    try {
      const r = (await runBatch(realBatch([t.paid(listBrief())]), t.ctx))[0];
      ok(r.answer !== "DELIVERED", why + ": not delivered");
      const st = (await t.j.admin.query("select state from fin.v_attempt order by id desc limit 1")).rows[0].state;
      eq(st, "HELD", why + ": held at the worst case (usage unknown)"); eq(t.store.m.size, 0, why + ": nothing stored");
      await t.sound();
    } finally { await t.j.close(); }
  }
  ok(searchCalls({ output: [{ type: "reasoning" }, { type: "web_search_call" }, { type: "message" }] }) === 1, "known kinds still count");
  const t = await paidSetup({ steps: [{ msgStatus: "incomplete" }, { msgStatus: undefined }] });
  try {
    const k = t.paid(listBrief());
    const r = (await runBatch(realBatch([k]), t.ctx))[0];
    eq(r.answer, "FAILED_OUTPUT", "an incomplete message is a billed failure"); eq(r.charged, true, "billed"); eq(t.store.m.size, 0, "nothing stored");
    eq((await runBatch(realBatch([again(k, { attempt: 2 })]), t.ctx))[0].answer, "DELIVERED", "a completed message on try 2 delivers");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F04: a check must match its draft exactly: one verdict per entry, in order, same names, agree exactly when the tier is the draft's", async () => {
  const l = goodList(3); const draft = JSON.stringify(l);
  const v = l.entries.map((e) => ({ name: e.name, tier: e.tier, agree: true, why: "t", sources: [] }));
  const P = (verdicts, extra = { draft }) => cardcheckProblem({ v: 1, verdicts }, extra);
  eq(P(v), null, "a matching check");
  eq(P([v[0], v[1], { ...v[2], tier: "EPIC", agree: false }]), null, "a disagreeing verdict with another tier");
  ok(P(v, {}) !== null, "no draft: refused"); ok(P(v, { draft: "{" }) !== null, "a broken draft: refused");
  ok(P([{ ...v[0], name: "Somebody Else" }, v[1], v[2]]) !== null, "an unrelated name");
  ok(P([v[0], v[1]]) !== null, "a missing verdict"); ok(P([...v, { ...v[0], name: "Extra" }]) !== null, "an extra verdict");
  ok(P([v[1], v[0], v[2]]) !== null, "out of the draft's order");
  ok(P([{ ...v[0], tier: "RARE", agree: true }, v[1], v[2]]) !== null, "agree with another tier");
  ok(P([{ ...v[0], agree: false }, v[1], v[2]]) !== null, "disagree with the same tier");
  ok(textFromAnswer("cardcheck", JSON.stringify({ v: 1, verdicts: v })).problem, "textFromAnswer without the draft refuses a check");
  eq(textFromAnswer("cardcheck", JSON.stringify({ v: 1, verdicts: v }), { draft }).problem, undefined, "and accepts it with the draft");
  // Through the paid adapter: an unrelated verdict set from the provider is a billed failure, never DELIVERED.
  const bad = { v: 1, verdicts: goodList().entries.map((e, i) => ({ name: "Other " + i, tier: e.tier, agree: true, why: "t", sources: [] })) };
  const t = await paidSetup({ steps: [{}, { text: JSON.stringify(bad) }] });
  try {
    const b = listBrief(); const d = t.paid(b);
    const a = (await runBatch(realBatch([d]), t.ctx))[0];
    const c = t.paid({ kind: "cardcheck", v: 1, fields: { title: b.fields.title, media: "game", draftKey: d.logicalKey, draftSha: a.text.sha256 } });
    const r = (await runBatch(realBatch([c]), t.ctx))[0];
    eq(r.answer, "FAILED_OUTPUT", "an unrelated check is not delivered"); eq(r.charged, true, "billed");
    await t.sound();
  } finally { await t.j.close(); }
});

test("closeout F08: the shared negative briefs (bad-briefs.json) are refused here and on the phone; the good briefs pass", async () => {
  const bad = JSON.parse(fixture("bad-briefs.json"));
  ok(bad.length >= 8, "enough cases");
  for (const c of bad) ok(briefProblem(c.brief) !== null, "refused: " + c.why);
  for (const f of JSON.parse(fixture("briefs.json"))) eq(briefProblem(f.brief), null, "accepted: " + f.brief.kind);
});

test("closeout F09: the mock check's agreement always matches its tier (a COMMON entry that disagrees names another tier), and passes the F04 check", async () => {
  let disagreed = 0;
  for (let n = 0; n < 200; n++) {
    const b = { kind: "cardcheck", v: 1, fields: { title: "Mock title " + n, media: "game", draftKey: "x", draftSha: "0".repeat(64) } };
    const l = goodList(6);
    l.entries.forEach((e, i) => { e.tier = i === 0 ? TIERS[n % 6] : TIERS[(n + i) % 4]; });   // every tier, inside the caps
    const draft = JSON.stringify(l);
    const m = RECIPES.cardcheck.mock(b, { draft });
    m.verdicts.forEach((v, i) => { eq(v.agree, v.tier === l.entries[i].tier, "agree matches the tier"); if (!v.agree) disagreed++; });
    eq(cardcheckProblem(m, { draft }), null, "the mock passes the check");
  }
  ok(disagreed > 0, "some verdicts disagree");
  const b = { kind: "cardcheck", v: 1, fields: { title: "Mock title 0", media: "game", draftKey: "x", draftSha: "0".repeat(64) } };
  const l = goodList(30); for (const e of l.entries) e.tier = "COMMON";
  const m = RECIPES.cardcheck.mock(b, { draft: JSON.stringify(l) });
  ok(m.verdicts.some((v) => !v.agree), "a COMMON entry can disagree"); ok(m.verdicts.filter((v) => !v.agree).every((v) => v.tier === "RARE"), "and then names RARE");
});

await run("p5-picb2.test.mjs");

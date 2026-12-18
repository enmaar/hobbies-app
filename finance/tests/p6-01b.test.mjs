// P6-01b (D695-D699): the story recipe on wire v2: brief fields bound to the node (D598), the free mock story route,
// the answer check against the brief, and the paid text adapter for `story` against a FAKE fetch (no key, no network,
// no money), on a disposable journal. Invented content only. Runs under Node and Deno.
import { createHash, randomBytes } from "node:crypto";
import { Buffer } from "node:buffer";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { freshJournal, test, run, eq, ok, approve } from "./harness.mjs";
import { exportRows, verifyExport } from "../verify.mjs";
import { logicalKey, loadRoutes, runBatch, checkRoutes, textMock } from "../product.mjs";
import { APP_ACCOUNT } from "../openai-images.mjs";
import { REAL_APP } from "../app-gateway.mjs";
import { openaiText, textRequest } from "../openai-text.mjs";
import { briefHash, briefTarget, briefProblem, RECIPES, textFromAnswer, storyProblem, storyFact, textRouteProblem } from "../recipes.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const FIX = JSON.parse(readFileSync(join(here, "..", "fixtures", "p6-01b", "story.json"), "utf8"));
const ROUTES = loadRoutes();
const HISTORY = "h" + "0123456789abcdef01234567";
const TEST_APP = "com.hobbies.tracker.test";
const KEY = "sk-test-" + "x".repeat(40);
const SECRET = "Quillmoor Vantablack";   // an invented fact text: the privacy scan looks for it
const runId = (globalThis.Deno ? "d" : "n") + String(globalThis.process?.pid ?? 0);
const todayStr = () => new Date().toLocaleDateString("en-CA", { timeZone: "Europe/Brussels" });
const sha = (b) => createHash("sha256").update(b).digest("hex");
let dbN = 0;

const A = "fact_" + "0a1b2c3d".repeat(4), C = "fact_" + "5e5e5e5e".repeat(4);
const brief = (o = {}) => ({ kind: "story", v: 1, fields: { arc: "main", beat: "3", form: "panels", reach: "none",
  f1: `${A} character ${SECRET}: an invented ferryman`, f2: `${C} place The Sunken Ford: an invented crossing`, ...o } });
/** One node = one request: entitlement from the node's hex, ordinal 1, target from the brief (D598, D695). */
function job(b, o = {}) {
  const j = { jobId: "job_" + randomBytes(16).toString("hex"), logicalKey: "", category: "story", targetAsset: briefTarget(b), targetVersion: 1,
    entitlementRef: "story:" + "77".repeat(16), history: HISTORY, identityVersion: 1, canonVersion: 1, profile: "std",
    ordinal: 1, privacy: "ORDINARY", route: "mock-story", priority: 3, attempt: 1, ...o, brief: b };
  j.logicalKey = logicalKey(j);
  return j;
}
const again = (j, o = {}) => { const x = { ...j, jobId: "job_" + randomBytes(16).toString("hex"), ...o }; x.logicalKey = logicalKey(x); return x; };
const batch = (jobs, app = TEST_APP) => ({ app, history: HISTORY, jobs, wire: 2 });
const realBatch = (jobs) => batch(jobs, REAL_APP);
const memoryStore = () => { const m = new Map(); return { m, get: async (s) => m.get(s) ?? null, set: async (s, b) => { m.set(s, b); } }; };
const goodDraft = (o = {}) => ({ text: "The hero waded in.\n\nThe companion followed.", panels: [{ picture: "A ford at night.", caption: "", lines: [{ speaker: A, text: "Who comes?" }] }],
  cites: [A, C], speakers: [A], reach: null, facts: [{ kind: "place", text: "The Far Bank: an invented shore" }], ...o });

async function mockSetup(script = []) {
  const j = await freshJournal(`p601b_${runId}_${++dbN}`);
  const db = await j.as("fin_app_gateway");
  const approval = await approve(j.admin, { account: "INITIAL/LAB", amount: 500, maxRequest: 25, maxRequests: 40, maxAttempts: 2,
    categories: ["story"], provider: "mock-provider", model: "mock-text-1" });
  const store = memoryStore();
  const mock = textMock(ROUTES.routes.find((r) => r.id === "mock-story"), script, store);
  const ctx = { db, routes: ROUTES, approvals: { "mock-story": approval }, store, providerFor: (route, jb, extra) => mock.forJob(jb, extra),
    fx: { rate: "1.1600", date: todayStr() }, worker: "p601b-" + dbN, timeoutMs: 2000, paidLab: false, paidApp: false };
  return { j, ctx, store, mock };
}

const USAGE = { input_tokens: 1500, input_tokens_details: { cached_tokens: 0 }, output_tokens: 2500, output_tokens_details: { reasoning_tokens: 200 }, total_tokens: 4000 };
function fakeResponses(steps = []) {
  const calls = []; const q = [...steps];
  const fetchImpl = async (url, init) => {
    calls.push({ url, body: JSON.parse(init.body) });
    const s = q.shift() ?? {};
    const headers = { get: (k) => (k === "x-request-id" ? "req_" + randomBytes(6).toString("hex") : null) };
    return { ok: true, status: 200, headers, json: async () => ({ id: "resp_x", status: "completed",
      output: [{ type: "message", status: "completed", content: [{ type: "output_text", text: JSON.stringify(s.draft ?? goodDraft()), annotations: [] }] }], usage: USAGE }) };
  };
  return { fetchImpl, calls };
}
async function paidSetup(steps) {
  const j = await freshJournal(`p601b_${runId}_${++dbN}`);
  const db = await j.as("fin_app_gateway");
  const routes = checkRoutes({ ...ROUTES, routes: [...ROUTES.routes, { ...ROUTES.routes.find((r) => r.id === "openai-lab-text-story"), id: "t-story",
    provider_account: APP_ACCOUNT, approved: true }] });
  const route = routes.routes.find((r) => r.id === "t-story");
  const approval = await approve(j.admin, { account: "INITIAL/LAB", amount: 200, maxRequest: 25, maxRequests: 20, maxAttempts: 2,
    categories: ["story"], provider: APP_ACCOUNT, model: route.model });
  const store = memoryStore();
  const fake = fakeResponses(steps);
  const ctx = { db, routes, approvals: { "t-story": approval }, store, providerFor: (r, jb, extra) => openaiText(r, jb, extra, store, { apiKey: KEY, fetchImpl: fake.fetchImpl }),
    fx: { rate: "1.1600", date: todayStr() }, worker: "p601b-" + dbN, timeoutMs: 2000, paidLab: false, paidApp: true, env: { PICTURES_PAID: "1", OPENAI_API_KEY: KEY } };
  return { j, ctx, store, fake, route };
}

test("fixtures (shared with the phone): every good brief passes with its hash, target and exact mock answer; every bad brief is refused", async () => {
  for (const g of FIX.good) {
    eq(briefProblem(g.brief), null, "good brief");
    eq(briefHash(g.brief), g.hash, "hash"); eq(briefTarget(g.brief), g.target, "target");
    eq(JSON.stringify(RECIPES.story.mock(g.brief)), g.mock, "the mock answer, byte for byte");
    const t = textFromAnswer("story", g.mock, { brief: g.brief });
    eq(t.problem, undefined, "the mock answer passes the story check"); eq(t.bytes.toString("utf8"), g.mock, "stored exactly as answered");
  }
  for (const f of FIX.bad) ok(briefProblem({ kind: "story", v: 1, fields: f }) !== null, "bad brief refused: " + Object.keys(f).join());
  eq(storyFact(`${A} character Kael: x`)[0], A, "fact field parts");
});

test("D598: the key is a function of the node's brief: the same beat on another phone / after a restore = the same key; a changed fact text = another key", async () => {
  const j1 = job(brief()), j2 = again(j1);
  eq(j2.logicalKey, j1.logicalKey, "new job id, same key");
  const j3 = job(brief());   // rebuilt from scratch (a second phone)
  eq(j3.logicalKey, j1.logicalKey, "rebuilt: same key");
  ok(job(brief({ beat: "4" })).logicalKey !== j1.logicalKey, "another beat: another key");
  ok(!j1.logicalKey.includes("Quillmoor"), "no fact text in the key");
});

test("mock route: a story beat is delivered once; asked again (new job id, try 2 by mistake) = the same text, one provider call", async () => {
  const t = await mockSetup();
  try {
    const j1 = job(brief());
    const a = (await runBatch(batch([j1]), t.ctx))[0];
    eq(a.answer, "DELIVERED", "delivered"); eq(sha(Buffer.from(a.text.body, "utf8")), a.text.sha256, "checksum");
    eq(storyProblem(JSON.parse(a.text.body), { brief: j1.brief }), null, "a valid draft");
    for (const x of [job(brief()), again(j1, { attempt: 2 })]) {
      const b = (await runBatch(batch([x]), t.ctx))[0];
      eq(b.answer, "DELIVERED", "again: delivered"); eq(b.text.sha256, a.text.sha256, "the same text");
    }
    eq(t.mock.calls, 1, "exactly one provider call");
    ok(verifyExport(await exportRows(t.j.admin)).ok, "journal chain verifies");
    const rows = JSON.stringify((await t.j.su.query("select * from fin.ledger")).rows);
    ok(!rows.includes("Quillmoor") && !rows.includes("Sunken"), "no fact text in the journal");
  } finally { await t.j.close(); }
});

test("answer check: exact fields, cites = the brief's facts, speakers from the brief, panels for a panels beat, reach inside the beat, new facts strict", async () => {
  const b = brief(), x = { brief: b };
  eq(storyProblem(goodDraft(), x), null, "good");
  const bad = [
    goodDraft({ xp: 50 }), goodDraft({ cites: [A] }), goodDraft({ cites: [A, C, "fact_" + "1".repeat(32)] }), goodDraft({ cites: [A, A] }),
    goodDraft({ speakers: ["stranger"] }), goodDraft({ speakers: [C] }),
    goodDraft({ panels: [] }), goodDraft({ panels: [{ picture: "", caption: "", lines: [] }] }),
    goodDraft({ panels: [{ picture: "p", caption: "", lines: [{ speaker: "hero", text: "x" }] }] }),
    goodDraft({ panels: [{ picture: "p", caption: "", lines: [{ speaker: A, text: "two\nlines" }] }] }),
    goodDraft({ reach: 3 }), goodDraft({ facts: [{ kind: "person", text: "x" }] }), goodDraft({ facts: [1, 2, 3, 4].map(() => ({ kind: "place", text: "x" })) }),
    goodDraft({ text: "" }), goodDraft({ text: "x".repeat(12_001) }), goodDraft({ text: "bell\u0007" }),
  ];
  for (const d of bad) ok(storyProblem(d, x) !== null, "refused: " + JSON.stringify(d).slice(0, 60));
  ok(storyProblem(goodDraft(), {}) !== null, "no brief = no pass");
  eq(storyProblem(goodDraft({ reach: 12 }), { brief: brief({ reach: "12.500" }) }), null, "reach inside the beat");
  eq(storyProblem(goodDraft({ panels: [] , speakers: []}), { brief: brief({ form: "chapter" }) }), null, "a chapter needs no panels");
});

test("closeout F03: shown text is never blank and holds no control or invisible format character (DraftCheck), an empty caption stays allowed", async () => {
  const x = { brief: brief() };
  const panel = (o) => [{ picture: "A ford at night.", caption: "", lines: [{ speaker: A, text: "Who comes?" }], ...o }];
  const bad = [
    goodDraft({ text: "  \n\n \t" }), goodDraft({ text: "\u00a0\u2003" }), goodDraft({ text: "The hero\u200b waded in." }),
    goodDraft({ text: "\u202eThe hero waded in." }), goodDraft({ text: "\ufeffThe hero waded in." }),
    goodDraft({ panels: panel({ picture: "   " }) }), goodDraft({ panels: panel({ picture: "\u00a0" }) }), goodDraft({ panels: panel({ picture: "A ford\u200d at night." }) }),
    goodDraft({ panels: panel({ caption: "  " }) }), goodDraft({ panels: panel({ caption: "Night\u2066" }) }),
    goodDraft({ panels: panel({ lines: [{ speaker: A, text: " " }] }) }), goodDraft({ panels: panel({ lines: [{ speaker: A, text: "Who\u200b comes?" }] }) }),
    goodDraft({ facts: [{ kind: "place", text: "   " }] }), goodDraft({ facts: [{ kind: "place", text: "The Far Bank\u00ad: a shore" }] }),
    // C1 controls (final verification): U+0085 (next line) and U+009F in every shown text.
    goodDraft({ text: "The hero waded in.\u0085The companion followed." }), goodDraft({ text: "The hero waded in.\u009f" }),
    goodDraft({ panels: panel({ picture: "A ford\u0085 at night." }) }), goodDraft({ panels: panel({ caption: "Night\u009f" }) }),
    goodDraft({ panels: panel({ lines: [{ speaker: A, text: "Who\u0085 comes?" }] }) }), goodDraft({ facts: [{ kind: "place", text: "The Far Bank\u009f: a shore" }] }),
  ];
  for (const d of bad) ok(storyProblem(d, x) !== null, "refused: " + JSON.stringify(d).slice(0, 80));
  eq(storyProblem(goodDraft({ panels: panel({ caption: "" }) }), x), null, "an empty caption is fine");
  eq(storyProblem(goodDraft({ panels: panel({ caption: "The ford is cold." }) }), x), null, "a caption is fine");
  eq(storyProblem(goodDraft({ text: "The hero waded in.\n\nThe companion followed. \u00e9t\u00e9" }), x), null, "prose keeps line breaks and letters");
  // The free mock answer passes the stricter check (both sides' fixtures).
  for (const g of FIX.good) eq(storyProblem(JSON.parse(g.mock), { brief: g.brief }), null, "fixture mock " + g.brief.fields.beat);
});

test("paid adapter (fake fetch): no web search tool, the route's output maximum, the beat's facts in the input; a draft citing the wrong facts is a billed failure and try 2 delivers", async () => {
  const t = await paidSetup([{ draft: goodDraft({ cites: [A] }) }, {}]);
  try {
    const j1 = job(brief(), { route: "t-story" });
    const a = (await runBatch(realBatch([j1]), t.ctx))[0];
    eq(a.answer, "FAILED_OUTPUT", "a broken draft is a failed try"); eq(a.charged, true, "billed");
    const b = (await runBatch(realBatch([again(j1, { attempt: 2 })]), t.ctx))[0];
    eq(b.answer, "DELIVERED", "try 2 delivers"); eq(t.fake.calls.length, 2, "two sends");
    const body = t.fake.calls[0].body;
    eq(body.tools, undefined, "no web search tool"); eq(body.max_output_tokens, 3000, "the route's output maximum (D704)"); eq(body.store, false, "not stored at the provider");
    ok(body.input.includes(A) && body.input.includes("The Sunken Ford"), "the beat's facts are the input");
    eq(body.text.format.name, "story_beat", "the story schema");
    eq(JSON.stringify(textRequest(t.route, j1.brief)), JSON.stringify(body), "the request is exactly textRequest");
    eq((await runBatch(realBatch([again(j1, { attempt: 2 })]), t.ctx))[0].answer, "DELIVERED", "asked again: the same text"); eq(t.fake.calls.length, 2, "no third send");
  } finally { await t.j.close(); }
});

test("routes: mock-story is free and approved; the paid story route is the lab account, NOT approved, no web search, an empty free-refusal list", async () => {
  const m = ROUTES.routes.find((r) => r.id === "mock-story");
  eq(m.recipe, "story", "mock recipe"); eq(m.paid, false, "free");
  const p = ROUTES.routes.find((r) => r.id === "openai-lab-text-story");
  eq(p.approved, false, "not approved"); eq(p.provider_account, "openai:hobbies-lab", "lab account"); eq(textRouteProblem(p), null, "a valid text route");
  eq(p.dims.find((d) => d.name === "web_search").max, "0", "no web search"); eq(p.text.free_refusals.length, 0, "no free refusals before the pilot");
  // D704 (owner card 2026-12-18 19:58 UTC), sized from the D699 pilot; input 8,000 so the largest possible request fits the byte check.
  eq(p.version, 2, "re-sized route version"); eq(p.dims.find((d) => d.name === "text_in").max, "8000", "input maximum"); eq(p.dims.find((d) => d.name === "text_out").max, "3000", "output maximum");
  eq(textRouteProblem({ ...p, dims: p.dims.map((d) => d.name === "text_in" ? { ...d, max: "3999" } : d) }), "text maxima out of range", "below the no-search floor");
  eq(textRouteProblem({ ...p, dims: p.dims.map((d) => d.name === "web_search" ? { ...d, max: "1" } : d) }), "text maxima out of range", "web search needs 20,000 in");
  // The largest request the story recipe can build (six 240-character facts of 3-byte letters) fits the input maximum in UTF-8 bytes.
  const big = { arc: "side", beat: "999999", form: "chapter", reach: "999999999.999" };
  for (let i = 1; i <= 6; i++) big["f" + i] = `fact_${String(i).padStart(32, "0")} character ${"\u16a0".repeat(240)}`;
  const req = textRequest(p, { v: 2, kind: "story", fields: big });
  const own = Buffer.byteLength(req.instructions + req.input + JSON.stringify(req.text.format));
  ok(own <= 8000, "largest story request is " + own + " bytes, within the input maximum");
});

test("D704 adapter: a no-search route sends its own request up to the whole input maximum and refuses above it for free (nothing sent)", async () => {
  const t = await paidSetup([{}]);
  try {
    const f = { arc: "side", beat: "999999", form: "chapter", reach: "999999999.999" };
    for (let i = 1; i <= 6; i++) f["f" + i] = `fact_${String(i).padStart(32, "0")} character ${"\u16a0".repeat(240)}`;
    const j1 = job({ kind: "story", v: 1, fields: f }, { route: "t-story" });
    const maxima = (r) => Object.fromEntries(r.dims.map((d) => [d.name, d.max]));
    const own = (() => { const q = textRequest(t.route, j1.brief); return Buffer.byteLength(q.instructions + q.input + JSON.stringify(q.text.format)); })();
    ok(own > 4000 && own <= 8000, "the largest story request (" + own + " bytes) is above half and within the whole input maximum");
    const sent = await openaiText(t.route, j1, {}, t.store, { apiKey: KEY, fetchImpl: t.fake.fetchImpl }).send({ idemKey: "k1", model: t.route.model, maxima: maxima(t.route) });
    ok(sent.kind !== "free_refusal", "sent: above half of 8,000 is fine without web search"); eq(t.fake.calls.length, 1, "one send");
    const tight = { ...t.route, dims: t.route.dims.map((d) => (d.name === "text_in" ? { ...d, max: "4000" } : d)) };
    eq(textRouteProblem(tight), null, "4,000 in is a valid no-search route");
    const refused = await openaiText(tight, j1, {}, t.store, { apiKey: KEY, fetchImpl: t.fake.fetchImpl }).send({ idemKey: "k2", model: tight.model, maxima: maxima(tight) });
    eq(refused.kind, "free_refusal", "above the whole input maximum: refused for free"); eq(t.fake.calls.length, 1, "nothing more sent");
  } finally { await t.j.close(); }
});

await run("p6-01b.test.mjs");

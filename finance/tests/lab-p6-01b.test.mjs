// P6-01b story pilot (D699, D702): the lab driver against a FAKE Responses endpoint (no key, no network, no money), on a
// disposable journal. Proves: the pilot twin route and the app route's state; the envelope is the exact D699 one, written
// once; the 15 beats are the pinned phone briefs; at most 2 tries a beat (try 2 only after a billed failed check); an
// unclear answer stops everything after it; a rerun sends nothing; the log carries no draft, fact or key; spending stays
// inside EUR 2.
import { randomBytes } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects } from "./harness.mjs";
import { loadRoutes, checkRoutes } from "../product.mjs";
import { RECIPES } from "../recipes.mjs";
import { approveEnvelope, envelopeId, pilot, measuringFetch, summary, totals, safeReason, loadBeats, jobOf, draftNumbers,
  ROUTE, ENVELOPE, BEATS } from "../lab-p6-01b.mjs";

const KEY = "sk-test-" + "z".repeat(40);
const labEnv = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: KEY };
const runId = (globalThis.Deno ? "d" : "n") + String(globalThis.process?.pid ?? 0);
const todayStr = () => new Date().toLocaleDateString("en-CA", { timeZone: "Europe/Brussels" });
let dbN = 0;
const WORDS = "Up to €2, 15 story beats";
const SOURCE = "owner card 2026-12-18 16:46 UTC";
const USAGE = { input_tokens: 2400, input_tokens_details: { cached_tokens: 0, cache_write_tokens: 0 }, output_tokens: 1300, output_tokens_details: { reasoning_tokens: 300 }, total_tokens: 3700 };
const BEATS_ = loadBeats();
/** The draft the free mock would write for a beat (a valid draft for its brief). */
const good = (n) => JSON.stringify(RECIPES.story.mock(BEATS_[n - 1].brief));

/**
 * A fake Responses endpoint. [steps] in order: { beat } answers that beat's valid draft, { text } a raw text, { status } an
 * HTTP error. With no steps left it answers the draft of the beat whose brief is in the request.
 */
function fake(steps = []) {
  const q = [...steps]; const seen = [];
  const fetchImpl = async (url, init) => {
    const body = JSON.parse(init.body); seen.push(body);
    const headers = { get: (k) => (k === "x-request-id" ? "req_" + randomBytes(6).toString("hex") : null) };
    const s = q.shift() ?? {};
    if (s.status && s.status !== 200) return { ok: false, status: s.status, headers, json: async () => ({ error: { type: "server_error", code: null, message: "x" } }), clone() { return this; } };
    const n = s.beat ?? 1;
    const text = s.text ?? good(n);
    const res = { id: "resp_x", status: "completed", output: [{ type: "message", status: "completed", content: [{ type: "output_text", text, annotations: [] }] }], usage: s.usage ?? USAGE };
    return { ok: true, status: 200, headers, json: async () => res, clone() { return this; } };
  };
  return { fetchImpl, seen };
}

async function setup() {
  const j = await freshJournal(`labp601b_${runId}_${++dbN}`);
  const db = await j.as("fin_gateway");
  return { j, db };
}
const go = (db, f, log, o = {}) => pilot({ db, apiKey: KEY, fetchImpl: f, fx: { rate: "1.1600", date: todayStr() }, env: labEnv, log, routes: loadRoutes(), ...o });
const committed = async (j) => Number((await j.admin.query("select committed_cents c from fin.v_balance where account = 'INITIAL/LAB'")).rows[0].c);
const inOrder = () => BEATS_.map((b) => ({ beat: b.n }));

test("the pilot twin is the app route's model, prices and maxima on the lab account, approved; the app route stays unapproved", async () => {
  const r = checkRoutes(loadRoutes());
  const twin = r.routes.find((y) => y.id === ROUTE), app = r.routes.find((y) => y.id === "openai-lab-text-story");
  eq(twin.provider_account, "openai:hobbies-lab", "lab account");
  eq(twin.approved, true, "the twin is approved (D699)");
  eq(app.approved, false, "the proposed route stays unapproved until the sizing card");
  eq(twin.recipe, "story", "story recipe");
  eq(twin.text.free_refusals.length, 0, "no free refusals");
  eq(JSON.stringify(twin.dims), JSON.stringify(app.dims), "the same prices and maxima as the app route");
  eq(twin.model, app.model, "the same model");
});

test("the 15 beats are the pinned phone briefs: valid, distinct keys, no owner data; each beat has its own two money keys", () => {
  eq(BEATS_.length, BEATS, "15 beats");
  const keys = new Set(BEATS_.flatMap((b) => [jobOf(b, 1).logicalKey, jobOf(b, 2).logicalKey]));
  eq(keys.size, BEATS * 2, "30 different keys");
  ok(BEATS_.some((b) => b.brief.fields.form === "panels") && BEATS_.some((b) => b.brief.fields.form === "chapter"), "both forms");
  for (const b of BEATS_) for (const v of Object.values(b.brief.fields)) ok(!/Hero|Companion|Side tale [0-9]/.test(v), "no names or title ids");
});

test("the D699 envelope: exact words, written once, fixed limits; the pilot runs only on it; worst cases fit", async () => {
  const { j, db } = await setup();
  try {
    await rejects(go(db, measuringFetch(fake().fetchImpl), () => {}), /no exact, live D699/, "no envelope: nothing runs");
    await rejects(approveEnvelope(j.admin, { ownerWords: "Up to €5, 40 story beats", source: SOURCE }), /aren't the owner's D699 words/, "other words refused");
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS, source: SOURCE, amountCents: 900 }), /fixed/, "limits can't be passed in");
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS, source: " " }), /source/, "source required");
    const id = await approveEnvelope(j.admin, { ownerWords: WORDS, source: SOURCE });
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS, source: "again" }), /already written/, "a second envelope is refused");
    eq(await envelopeId(db), id, "the exact envelope is found");
    // The journal's own worst case (x1.05 margin, x1.21 VAT) of one try at 1.16 and at 1.01 fits the per-request limit.
    for (const rate of [1.16, 1.01]) ok((20000 * 0.000001 + 8000 * 0.000005) * 1.05 * 1.21 / rate * 100 <= ENVELOPE.maxRequestCents, `worst case fits at ${rate}`);
    eq(ENVELOPE.maxRequests, 30, "15 beats x 2 tries"); eq(ENVELOPE.amountCents, 200, "EUR 2 hard limit");
  } finally { await j.close(); }
});

test("a clean run: 15 beats, one try each, numbers only in the log; a rerun sends nothing; inside EUR 2", async () => {
  const { j, db } = await setup();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS, source: SOURCE });
    const f = measuringFetch(fake(inOrder()).fetchImpl);
    const lines = []; const kept = [];
    const out = await go(db, f, (s) => lines.push(s), { keep: async (sha, b) => kept.push(b) });
    eq(f.sent(), 15, "15 calls");
    eq(out.stopped, false, "not stopped");
    eq(out.results.filter((r) => r.answer === "DELIVERED").length, 15, "15 delivered");
    ok(out.results.every((r) => r.attempt === 1), "no try 2");
    eq(kept.length, 15, "15 drafts kept for the encrypted output");
    eq(out.results[0].call.usage.input, 2400, "input tokens measured");
    ok(out.results.some((r) => r.numbers.panels > 0), "panels counted");
    const all = [...lines, ...summary(out.results), JSON.stringify(totals(out.results))].join("\n");
    for (const b of BEATS_) for (const [k, v] of Object.entries(b.brief.fields)) if (/^f[0-9]/.test(k)) ok(!all.includes(v.split(" ").slice(2).join(" ")), "no fact wording in the log");
    for (const d of kept) ok(!all.includes(JSON.parse(d).text.slice(0, 30)), "no draft text in the log");
    ok(!all.includes(KEY), "no key in the log");
    ok(summary(out.results).every((l) => l.includes('"overMax":[]')), "nothing above the maxima");
    eq(totals(out.results).beatsDelivered, 15, "totals: 15 beats delivered");
    ok(await committed(j) <= 200, "never more than EUR 2 committed");
    const f2 = measuringFetch(fake().fetchImpl);
    const again = await go(db, f2, () => {});
    eq(f2.sent(), 0, "a rerun sends nothing (it runs once)");
    eq(again.earlier, true, "and says an earlier run asked");
  } finally { await j.close(); }
});

test("a billed failed check gets try 2 (its own key), a second failure moves on, never a third try; an unclear answer stops the rest", async () => {
  const { j, db } = await setup();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS, source: SOURCE });
    const bad = "{\"text\":\"x\"}";
    const steps = [{ text: bad }, { beat: 1 }, { text: bad }, { text: bad }, { beat: 3 }, { status: 500 }];
    const f = measuringFetch(fake(steps).fetchImpl);
    const out = await go(db, f, () => {});
    const r = out.results.map((x) => `${x.beat}.${x.attempt}:${x.answer}`);
    eq(r.slice(0, 5).join(" "), "1.1:FAILED_OUTPUT 1.2:DELIVERED 2.1:FAILED_OUTPUT 2.2:FAILED_OUTPUT 3.1:DELIVERED", "tries");
    ok(out.results[0].charged === true, "the failed check was billed");
    ok(typeof out.results[0].problem === "string" && out.results[0].problem !== "other", "the check's own words are recorded: " + out.results[0].problem);
    eq(out.stopped, true, "the 500 stops the run");
    eq(f.sent(), 6, "nothing after the unclear answer");
    eq(totals(out.results).secondTries, 2, "two second tries");
    const f2 = measuringFetch(fake().fetchImpl);
    const again = await go(db, f2, () => {});
    eq(f2.sent(), 0, "a re-run after a stop sends nothing");
    eq(again.earlier, true, "it says an earlier run stopped");
    ok(await committed(j) <= 200, "inside EUR 2");
  } finally { await j.close(); }
});

test("at a very low exchange rate the worst case is above the per-request limit: the journal refuses, nothing is sent", async () => {
  const { j, db } = await setup();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS, source: SOURCE });
    const f = measuringFetch(fake().fetchImpl);
    const out = await pilot({ db, apiKey: KEY, fetchImpl: f, fx: { rate: "0.9000", date: todayStr() }, env: labEnv, log: () => {}, routes: loadRoutes() });
    eq(f.sent(), 0, "nothing sent");
    eq(out.stopped, true, "stopped");
    ok(/per-request|maximum/.test(out.results[0].reason ?? ""), "the journal's fixed reason is shown: " + out.results[0].reason);
  } finally { await j.close(); }
});

test("safe reasons and draft numbers never carry words of a brief or a draft", () => {
  const fact = BEATS_.find((b) => b.brief.fields.f1).brief.fields.f1;
  eq(safeReason("gateway error: " + fact), "other", "a free-text error is never logged");
  eq(safeReason("approval amount would be passed"), "approval amount would be passed", "a fixed journal sentence is kept");
  const clean = BEATS_.flatMap((b) => Object.values(b.brief.fields)).map((v) => v.split(" ").slice(2).join(" ")).find((t) => /^[A-Za-z0-9 ,.:]{20,}$/.test(t));
  ok(clean, "a fact with plain words");
  eq(safeReason(clean), "other", "a fact's words are never a reason");
  eq(draftNumbers("not json").unreadable, true, "unreadable");
  const n = draftNumbers(good(1));
  ok(!JSON.stringify(n).includes("Mock"), "numbers only");
});

await run("lab-p6-01b.test.mjs");

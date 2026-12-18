// Media cards C3b rehearsal (D680): the lab driver against a FAKE Responses endpoint (no key, no network, no money), on a
// disposable journal. Proves: the envelope is the exact D680 one, written once; 6 questions + 1 fake-key call at most,
// one try each, never re-sent on a rerun; a billed failure goes on, an unclear answer stops; the fake-key call is held
// (no free-refusal list); the log lines carry no title, name or key; total reservations fit the EUR 3 envelope.
import { randomBytes } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects } from "./harness.mjs";
import { loadRoutes, checkRoutes } from "../product.mjs";
import { approveEnvelope, envelopeId, rehearse, measuringFetch, summary, safeReason, VARIANT_2, TITLES, ROUTES, FAKE_KEY, ENVELOPE, repeatsAfterTidy, textNumbers } from "../lab-c3b.mjs";

const KEY = "sk-test-" + "y".repeat(40);
const labEnv = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: KEY };
const runId = (globalThis.Deno ? "d" : "n") + String(globalThis.process?.pid ?? 0);
const todayStr = () => new Date().toLocaleDateString("en-CA", { timeZone: "Europe/Brussels" });
let dbN = 0;
const WORDS = "Yes, up to €3";
const USAGE = { input_tokens: 21000, input_tokens_details: { cached_tokens: 0 }, output_tokens: 3100, output_tokens_details: { reasoning_tokens: 900 }, total_tokens: 24100 };
const NAMES = ["Mock figure 1", "Mock figure 2", "Mock figure 3"];
const list = () => ({ v: 1, entries: NAMES.map((name, i) => ({ name, role: "a test figure", scene: "a test scene", tier: i === 0 ? "EPIC" : "COMMON", at: i * 30,
  why: "test", sources: ["https://example.org/a"] })) });
const check = () => ({ v: 1, verdicts: NAMES.map((name, i) => ({ name, tier: i === 0 ? "EPIC" : "COMMON", agree: true, why: "test", sources: [] })) });

/** A fake Responses endpoint: answers from [steps] in order; a call with the fake key gets the provider's 401. */
function fake(steps = []) {
  const q = [...steps]; const seen = [];
  const fetchImpl = async (url, init) => {
    const body = JSON.parse(init.body); seen.push(body);
    const headers = { get: (k) => (k === "x-request-id" ? "req_" + randomBytes(6).toString("hex") : null) };
    if (init.headers.Authorization === "Bearer " + FAKE_KEY || init.headers.authorization === "Bearer " + FAKE_KEY)
      return { ok: false, status: 401, headers, json: async () => ({ error: { type: "invalid_request_error", code: "invalid_api_key", message: "Incorrect API key provided: not-a-r***********" } }), clone() { return this; } };
    const s = q.shift() ?? {};
    if (s.status && s.status !== 200) return { ok: false, status: s.status, headers, json: async () => ({ error: { type: "server_error", code: null, message: "x" } }), clone() { return this; } };
    const isCheck = body.text?.format?.name === "cardcheck" || JSON.stringify(body).includes("verdicts");
    const text = s.text ?? JSON.stringify(isCheck ? check() : list());
    const res = { id: "resp_x", status: "completed", output: [{ type: "web_search_call", action: { type: "search", query: "q" } }, { type: "message", status: "completed", content: [{ type: "output_text", text, annotations: [] }] }], usage: s.usage ?? USAGE };
    return { ok: true, status: 200, headers, json: async () => res, clone() { return this; } };
  };
  return { fetchImpl, seen };
}

async function setup() {
  const j = await freshJournal(`labc3b_${runId}_${++dbN}`);
  const db = await j.as("fin_gateway");
  return { j, db };
}
const go = (db, f, log) => rehearse({ db, apiKey: KEY, fetchImpl: f, fx: { rate: "1.1600", date: todayStr() }, env: labEnv, log, routes: loadRoutes() });

test("the lab twins are valid paid text routes on the lab account, wide maxima, no free refusals; the app routes stay unapproved", async () => {
  const r = checkRoutes(loadRoutes());
  for (const id of Object.values(ROUTES)) {
    const x = r.routes.find((y) => y.id === id);
    eq(x.provider_account, "openai:hobbies-lab", id + " lab account");
    eq(x.approved, true, id + " approved (D680)");
    eq(x.text.free_refusals.length, 0, id + " no free refusals");
    eq(x.dims.find((d) => d.name === "text_in").max, "200000", id + " wide text_in");
  }
  for (const id of ["openai-app-text-cardlist", "openai-app-text-cardcheck"]) eq(r.routes.find((y) => y.id === id).approved, false, id + " still not approved");
});

test("the D680 envelope: exact words, written once, fixed limits; the rehearsal runs only on it", async () => {
  const { j, db } = await setup();
  try {
    await rejects(rehearse({ db, apiKey: KEY, fetchImpl: measuringFetch(fake().fetchImpl), fx: { rate: "1.1600", date: todayStr() }, env: labEnv }), /no exact, live D680/, "no envelope: nothing runs");
    await rejects(approveEnvelope(j.admin, { ownerWords: "Yes, up to €30", source: "card" }), /aren't the owner's D680 words/, "other words refused");
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS, source: "card", amountCents: 900 }), /fixed/, "limits can't be passed in");
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS, source: " " }), /source/, "source required");
    const id = await approveEnvelope(j.admin, { ownerWords: WORDS, source: "owner card 2026-12-18 13:30 UTC" });
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS, source: "again" }), /already written/, "a second envelope is refused");
    eq(await envelopeId(db), id, "the exact envelope is found");
    // Review B2: the journal's own worst case (x1.05 margin, x1.21 VAT) of one request at 1.16 fits the per-request limit;
    // 7 of them fit the amount.
    const worst = (200000 * 0.000001 + 16000 * 0.000005 + 4 * 0.01) * 1.05 * 1.21 / 1.16 * 100;
    ok(worst <= ENVELOPE.maxRequestCents, "one worst case fits the per-request limit");
    ok(Math.ceil(worst) * ENVELOPE.maxRequests <= ENVELOPE.amountCents, "7 worst cases fit EUR 3");
  } finally { await j.close(); }
});

test("a clean run: 3 lists + 3 checks + 1 fake-key call (held), numbers only in the log; a rerun sends nothing", async () => {
  const { j, db } = await setup();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS, source: "owner card 2026-12-18 13:30 UTC" });
    const f = measuringFetch(fake().fetchImpl);
    const lines = [];
    const out = await go(db, f, (s) => lines.push(s));
    eq(f.sent(), 7, "7 calls");
    eq(out.stopped, false, "not stopped");
    eq(out.results.filter((r) => r.answer === "DELIVERED").length, 6, "6 delivered");
    const last = out.results.at(-1);
    eq(last.label, "fake key", "the fake-key call comes last");
    eq(last.call.status, 401, "401 measured");
    eq(last.call.error.code, "invalid_api_key", "its code is recorded");
    ok(last.answer !== "DELIVERED" && last.charged !== true, "the fake-key call delivers nothing and is not booked as spent");
    eq(out.results[0].numbers.entries, 3, "entries counted");
    eq(out.results[1].numbers.agree, 3, "agreements counted");
    eq(out.results[0].call.usage.input, 21000, "input tokens measured");
    const all = [...lines, ...summary(out.results)].join("\n");
    for (const t of TITLES) ok(!all.includes(t.title), "no title in the log");
    for (const n of NAMES) ok(!all.includes(n), "no name in the log");
    ok(!all.includes(KEY) && !all.includes(FAKE_KEY) && !/Incorrect API key|\*\*\*/.test(all), "no key, no error message in the log");
    const committed = Number((await j.admin.query("select committed_cents c from fin.v_balance where account = 'INITIAL/LAB'")).rows[0].c);
    ok(committed <= 300, "never more than EUR 3 committed");
    const f2 = measuringFetch(fake().fetchImpl);
    const again = await go(db, f2, () => {});
    eq(f2.sent(), 0, "a rerun sends nothing (it runs once)");
    eq(again.earlier, true, "and says an earlier run asked");
    ok(summary(out.results).every((l) => l.includes('"overMax":[]')), "nothing above the maxima");
  } finally { await j.close(); }
});

test("a billed failure goes on (no check for that title); an unclear answer stops everything after it", async () => {
  const { j, db } = await setup();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS, source: "owner card 2026-12-18 13:30 UTC" });
    const f = measuringFetch(fake([{ text: "{\"v\":1}" }, {}, {}, { status: 500 }]).fetchImpl);
    const out = await go(db, f, () => {});
    eq(out.results[0].answer, "FAILED_OUTPUT", "title 1's list fails the recipe (billed)");
    eq(out.results[1].label, "title 2", "title 1 has no check; title 2 goes on");
    eq(out.stopped, true, "the 500 stops the run");
    eq(f.sent(), 4, "nothing after the unclear answer, no fake-key call");
    eq(out.results[0].problem, "not a card list", "the recipe's own problem words are recorded for a billed failure");
    // Review A1: a re-run after a stop sends nothing (not title 3, not the fake-key call).
    const f2 = measuringFetch(fake().fetchImpl);
    const again = await go(db, f2, () => {});
    eq(f2.sent(), 0, "a re-run after a stop sends nothing");
    eq(again.earlier, true, "it says an earlier run stopped");
  } finally { await j.close(); }
});

test("review B2: at a low exchange rate the worst case is above the per-request limit: the journal refuses and nothing is sent", async () => {
  const { j, db } = await setup();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS, source: "owner card 2026-12-18 13:30 UTC" });
    const f = measuringFetch(fake().fetchImpl);
    const lines = [];
    const out = await rehearse({ db, apiKey: KEY, fetchImpl: f, fx: { rate: "1.0100", date: todayStr() }, env: labEnv, log: (s) => lines.push(s), routes: loadRoutes() });
    eq(f.sent(), 0, "nothing sent");
    eq(out.stopped, true, "stopped");
    ok(/per-request|maximum/.test(out.results[0].reason ?? ""), "the journal's fixed reason is shown: " + out.results[0].reason);
    eq(safeReason("gateway error: something " + TITLES[0].title), "other", "a free-text error is never logged");
  } finally { await j.close(); }
});

test("part 2: after part 1 held title 1's list (cache writes in its usage), titles 2-3 and the fake-key call run once from the same envelope", async () => {
  const { j, db } = await setup();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS, source: "owner card 2026-12-18 13:30 UTC" });
    const writes = { ...USAGE, input_tokens_details: { cached_tokens: 0, cache_write_tokens: 9000 } };
    const f1 = measuringFetch(fake([{ usage: writes }]).fetchImpl);
    const p1 = await go(db, f1, () => {});
    eq(p1.results[0].answer, "UNCERTAIN", "a cache-write answer is held (its cost is unknown)");
    eq(f1.sent(), 1, "part 1 stopped after title 1");
    const real = { ...USAGE, input_tokens_details: { cached_tokens: 0, cache_write_tokens: 0 } };
    const f2 = measuringFetch(fake([{ usage: real }, { usage: real }, { usage: real }, { usage: real }]).fetchImpl);
    const lines = [];
    const p2 = await rehearse({ db, apiKey: KEY, fetchImpl: f2, fx: { rate: "1.1600", date: todayStr() }, env: labEnv, log: (x) => lines.push(x), routes: loadRoutes(), variant: VARIANT_2 });
    eq(f2.sent(), 5, "titles 2-3 (list + check) and the fake-key call");
    eq(p2.results.filter((r) => r.answer === "DELIVERED").length, 4, "4 delivered with the real usage shape");
    eq(p2.results[0].label, "title 2", "starts at title 2");
    ok(p2.results[0].call.usage.inKeys.includes("cache_write_tokens"), "detail keys are measured");
    const f3 = measuringFetch(fake().fetchImpl);
    await rehearse({ db, apiKey: KEY, fetchImpl: f3, fx: { rate: "1.1600", date: todayStr() }, env: labEnv, routes: loadRoutes(), variant: VARIANT_2 });
    eq(f3.sent(), 0, "part 2 runs once");
    eq(p2.results.at(-1).label, "fake key", "the fake-key call comes last");
    const f4 = measuringFetch(fake().fetchImpl);
    await rehearse({ db, apiKey: KEY, fetchImpl: f4, fx: { rate: "1.1600", date: todayStr() }, env: labEnv, routes: loadRoutes() });
    eq(f4.sent(), 0, "part 1 never runs again");
    const committed = Number((await j.admin.query("select committed_cents c from fin.v_balance where account = 'INITIAL/LAB'")).rows[0].c);
    ok(committed <= 300, "inside EUR 3");
  } finally { await j.close(); }
});

test("C2-9 repeats after tidying and text numbers never read names into the result", () => {
  eq(repeatsAfterTidy(["A  b", "a b", "C"]), 1, "a repeat after tidying");
  eq(textNumbers("cardlist", "not json").unreadable, true, "unreadable text");
  ok(!JSON.stringify(textNumbers("cardlist", JSON.stringify(list()))).includes("Mock"), "no names in the numbers");
});

await run("lab-c3b.test.mjs");

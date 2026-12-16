// P4-10 stage 1: the OpenAI adapter, the owner's envelope and the 18-image run, all against a FAKE fetch on a
// disposable journal. No key, no network: the harness fails the file if a real fetch happens.
import { mkdtempSync, readFileSync, existsSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createHash, randomBytes } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects, balance } from "./harness.mjs";
import { Gateway, FailClosed } from "../gateway.mjs";
import { openaiProvider, costFromUsage, paidLabAllowed, dims, MAXIMA, OPENAI_PROVIDER_ACCOUNT } from "../openai-provider.mjs";
import { loadJobs, checkJobs, approveEnvelope, generate, ecbUsdRate, ENVELOPE, logicalKey, reconcileTotal, COMPARE, compareJobs, checkCompareJobs } from "../lab-p4-10.mjs";

const LAB_ENV = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: "test-key-not-real-0123456789" };
const KEY = LAB_ENV.OPENAI_API_KEY;
const FX = { rate: "1.1600", date: new Date().toISOString().slice(0, 10) };
const PNG = Buffer.from("89504e470d0a1a0a0000000d4948445200000001000000010806000000", "hex");
const USAGE = { input_tokens: 2600, input_tokens_details: { text_tokens: 300, image_tokens: 2300 }, output_tokens: 1750, total_tokens: 4350 };
let dbN = 0;
const dbName = () => `p410_${process.pid}_${++dbN}`;

/** A fake OpenAI: answers in order from a script; records every call (url, headers, body kind). */
function fakeOpenAI(script = []) {
  const calls = [];
  const f = async (url, init) => {
    calls.push({ url, auth: init.headers.Authorization, form: init.body instanceof FormData ? init.body : null, json: typeof init.body === "string" ? JSON.parse(init.body) : null });
    const step = script.shift() ?? { status: 200 };
    if (step.throw) throw new Error("socket hang up");
    if (step.hang) await new Promise((r) => setTimeout(r, step.hang));
    const headers = new Map([["x-request-id", step.noId ? null : "req_" + randomBytes(6).toString("hex")]]);
    return { ok: step.status < 300, status: step.status, headers: { get: (k) => headers.get(k) ?? null },
      json: async () => { if (step.html) throw new SyntaxError("Unexpected token <");
        return step.status < 300 ? { data: step.noImage ? [] : [{ b64_json: PNG.toString("base64") }], usage: step.usage === undefined ? USAGE : step.usage }
        : { error: { code: step.code ?? "moderation_blocked", message: "no" } }; } };
  };
  f.calls = calls;
  return f;
}

async function labJournal() {
  const j = await freshJournal(dbName());
  const gw = await j.as("fin_gateway");
  return { j, gw };
}

test("the gateway refuses the OpenAI adapter outside an owner-started lab-send run on the lab branch", async () => {
  const { j, gw } = await labJournal();
  try {
    const job = loadJobs(".")[0];
    const p = openaiProvider(job, { apiKey: KEY, fetchImpl: fakeOpenAI(), repoRoot: "." });
    for (const [why, env] of [["no flags", {}], ["not lab branch", { ...LAB_ENV, GITHUB_REF: "refs/heads/integration" }],
      ["not in Actions", { ...LAB_ENV, GITHUB_ACTIONS: "" }], ["no paid flag", { ...LAB_ENV, HOBBIES_PAID_LAB: "0" }],
      ["no key", { ...LAB_ENV, OPENAI_API_KEY: "" }]]) {
      let refused = false;
      try { new Gateway({ db: gw, provider: p, worker: "w", env }); } catch (e) { refused = e instanceof FailClosed; }
      ok(refused, "accepted with " + why);
      eq(paidLabAllowed(env), false, why);
    }
    ok(new Gateway({ db: gw, provider: p, worker: "w", env: LAB_ENV }), "lab env accepted");
    // A look-alike provider with another account is refused even in the lab.
    let refused = false;
    try { new Gateway({ db: gw, provider: { ...p, providerAccount: "openai:other" }, worker: "w", env: LAB_ENV }); } catch { refused = true; }
    ok(refused, "other provider account accepted");
  } finally { await j.close(); }
});

test("cost from usage is exact (tokens x dated prices) and missing numbers give no cost", () => {
  eq(costFromUsage(USAGE), "0.072400000", "300x5 + 2300x8 + 1750x30 micro-cents");
  eq(costFromUsage({ input_tokens_details: { text_tokens: 0, image_tokens: 0 }, output_tokens: 0 }), "0.000000000", "zero");
  eq(costFromUsage(null), null, "null");
  eq(costFromUsage({ output_tokens: 5 }), null, "no input details");
  eq(costFromUsage({ input_tokens_details: { text_tokens: -1, image_tokens: 0 }, output_tokens: 1 }), null, "negative");
  eq(costFromUsage({ input_tokens_details: { text_tokens: 1.5, image_tokens: 0 }, output_tokens: 1 }), null, "fraction");
  eq(costFromUsage({ ...USAGE, input_tokens: 9999 }), null, "unattributed input tokens are not priced as free");
  eq(costFromUsage({ ...USAGE, output_tokens_details: { image_tokens: 1700, text_tokens: 50 } }), null, "unpriced output kind");
  eq(costFromUsage({ ...USAGE, output_tokens_details: { image_tokens: 1750 } }), "0.072400000", "image-only output details are fine");
});

test("the committed job list matches the envelope exactly and bad lists are refused", () => {
  const jobs = loadJobs(".");
  eq(jobs.length, 18, "18 images (D108)");
  for (const e of ENVELOPE) eq(jobs.filter((x) => x.model === e.model).length, e.requests, e.model);
  eq(ENVELOPE.reduce((s, e) => s + e.amountCents, 0), 1080, "envelope total EUR 10.80");
  const bad = (mut) => { const c = structuredClone(jobs); mut(c); try { checkJobs(c); return false; } catch { return true; } };
  ok(bad((c) => c.pop()), "one job missing");
  ok(bad((c) => c.push({ ...c[0], key: "extra" })), "one job too many");
  ok(bad((c) => { c[0].background = "transparent"; }), "transparency on 2.6");
  ok(bad((c) => { c[0].refs = ["../secrets.png"]; }), "reference outside the hero art");
  ok(bad((c) => { c[0].refs = ["app/src/main/assets/hero/../../x.png"]; }), "dot-dot reference");
  ok(bad((c) => { c[0].refs = ["@output:" + c[17].key]; }), "output reference to a later job");
  ok(bad((c) => { c[1].key = c[0].key; }), "duplicate key");
  ok(bad((c) => { c[0].quality = "max"; }), "quality outside the plan");
  ok(bad((c) => { c[0].size = "1536x512"; }), "sprite size on 2.6");
  ok(bad((c) => { c[0].prompt = "x".repeat(3001); }), "prompt over the declared maximum (one char per token)");
  ok(bad((c) => { c[0].prompt = "monk \u00e9\u00e9"; }), "non-ASCII prompt (no character-per-token bound)");
  ok(bad((c) => { c[0].model = "gpt-image-2"; }), "model outside the plan");
});

test("the worst case per request stays under the approved per-request limit at today's kind of rate", async () => {
  const { j, gw } = await labJournal();
  try {
    const w = Number((await gw.query("select fin.worst_case($1, 0, $2) w", [JSON.stringify(dims()), FX.rate])).rows[0].w);
    ok(w <= 60, "worst case " + w + " cents > 60");
    eq(MAXIMA.image_out, 8000, "output maximum (review F1)");
    const low = Number((await gw.query("select fin.worst_case($1, 0, $2) w", [JSON.stringify(dims()), "1.0500"])).rows[0].w);
    ok(low <= 60, "worst case at a weak dollar (1.05) " + low + " cents > 60");
  } finally { await j.close(); }
});

test("envelope: two approvals with the owner's words; a second envelope and empty words are refused", async () => {
  const { j } = await labJournal();
  try {
    await rejects(approveEnvelope(j.admin, { ownerWords: " ", source: "card" }), /exact words/, "empty words");
    const ids = await approveEnvelope(j.admin, { ownerWords: "Approve plan + EUR 11 limit", source: "test card" });
    eq(ids.length, 2, "two approvals");
    const rows = (await j.admin.query("select model, amount_cents, max_requests, max_attempts, owner_words from fin.v_approval order by model")).rows;
    eq(rows.map((r) => `${r.model}:${r.amount_cents}:${r.max_requests}:${r.max_attempts}`).join(","),
      "gpt-image-2.5-sunburst:300:5:2,gpt-image-2.6-sunburst:780:13:2", "limits");
    eq(rows[0].owner_words, "Approve plan + EUR 11 limit", "words kept");
    await rejects(approveEnvelope(j.admin, { ownerWords: "again", source: "x" }), /already exists/, "second envelope");
  } finally { await j.close(); }
});

test("the full run settles 18 images through the journal; a re-run pays nothing and sends nothing", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: "Approve", source: "test" });
    const out = mkdtempSync(join(tmpdir(), "p410-"));
    const fetchImpl = fakeOpenAI();
    const jobs = loadJobs(".");
    const res = await generate(gw, { jobs, apiKey: KEY, fetchImpl, fx: FX, outDir: out, env: LAB_ENV });
    eq(res.filter((r) => r.status === "settled").length, 18, "all settled");
    eq(fetchImpl.calls.length, 18, "one call per image");
    ok(fetchImpl.calls.every((c) => c.auth === "Bearer " + KEY), "key only in the Authorization header");
    // Boss stage 2 sends the stage-1 output as its reference (consistency test), the plain boss has none.
    const i1 = jobs.findIndex((x) => x.key === "boss-1-pristine"), i2 = jobs.findIndex((x) => x.key === "boss-2-damaged");
    ok(fetchImpl.calls[i1].json && fetchImpl.calls[i1].url.endsWith("/generations"), "boss 1 is a generation");
    ok(fetchImpl.calls[i2].form && fetchImpl.calls[i2].form.getAll("image[]").length === 1, "boss 2 sends one reference");
    for (const r of res) {
      ok(existsSync(join(out, r.file)), "file " + r.file);
      eq(createHash("sha256").update(readFileSync(join(out, r.file))).digest("hex"), r.sha256, "checksum " + r.key);
    }
    const resultsFile = readFileSync(join(out, "results.json"), "utf8");
    ok(!/cents|eur|amount|cost|tokens/i.test(resultsFile), "results file carries no money and no token counts (review F5)");
    const b = await balance(gw, "INITIAL/LAB");
    eq(b.reserved + b.held, 0, "nothing left reserved or held");
    // 0.0724 USD x 1.21 / 1.16 = 7.55 -> 8 cents each
    eq(b.committed, 18 * 8, "settled gross");
    const again = fakeOpenAI();
    const res2 = await generate(gw, { jobs, apiKey: KEY, fetchImpl: again, fx: FX, outDir: out, env: LAB_ENV });
    eq(again.calls.length, 0, "re-run sends nothing");
    ok(res2.every((r) => r.status === "already_done"), "all already done");
    eq((await balance(gw, "INITIAL/LAB")).committed, 18 * 8, "re-run pays nothing");
  } finally { await j.close(); }
});

test("a refusal is held at its worst case and stops the run; a re-run does not send it again", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: "Approve", source: "test" });
    const out = mkdtempSync(join(tmpdir(), "p410-"));
    const fetchImpl = fakeOpenAI([{ status: 200 }, { status: 200 }, { status: 400, code: "moderation_blocked" }]);
    const jobs = loadJobs(".");
    const res = await generate(gw, { jobs, apiKey: KEY, fetchImpl, fx: FX, outDir: out, env: LAB_ENV });
    eq(res.length, 3, "stopped at the third job");
    eq(res[2].status, "held", "held");
    eq(fetchImpl.calls.length, 3, "nothing sent after the refusal");
    const b = await balance(gw, "INITIAL/LAB");
    ok(b.held > 0, "held at worst case");
    const again = fakeOpenAI();
    const res2 = await generate(gw, { jobs, apiKey: KEY, fetchImpl: again, fx: FX, outDir: out, env: LAB_ENV });
    eq(again.calls.length, 0, "the held request is not sent again (D135)");
    ok(!res2.some((r) => r.status === "settled"), "nothing new settles");
  } finally { await j.close(); }
});

test("network failure, missing usage and missing request id never count as free", async () => {
  for (const [why, step, want] of [["network", { throw: true }, "held"], ["no usage", { status: 200, usage: null }, "held"],
    ["no request id", { status: 200, noId: true }, "held"]]) {
    const { j, gw } = await labJournal();
    try {
      await approveEnvelope(j.admin, { ownerWords: "Approve", source: "test" });
      const res = await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: fakeOpenAI([step]), fx: FX,
        outDir: mkdtempSync(join(tmpdir(), "p410-")), env: LAB_ENV });
      eq(res[0].status, want, why);
      eq(res.length, 1, why + ": stops");
    } finally { await j.close(); }
  }
});

test("a missing reference stops the job before anything is reserved or sent", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: "Approve", source: "test" });
    const jobs = loadJobs(".");
    const stage2 = jobs.find((x) => x.key === "boss-2-damaged");
    const fetchImpl = fakeOpenAI();
    await rejects(generate(gw, { jobs: [stage2], apiKey: KEY, fetchImpl, fx: FX, outDir: mkdtempSync(join(tmpdir(), "p410-")), env: LAB_ENV }),
      /ENOENT|no such file|needs the image/, "missing output reference");
    eq(fetchImpl.calls.length, 0, "nothing sent");
    eq((await gw.query("select count(*)::int n from fin.v_attempt")).rows[0].n, 0, "no attempt reserved");
    eq((await gw.query("select count(*)::int n from fin.v_intent")).rows[0].n, 0, "no intent written");
  } finally { await j.close(); }
});

test("without an envelope nothing is sent", async () => {
  const { j, gw } = await labJournal();
  try {
    const fetchImpl = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl, fx: FX, outDir: mkdtempSync(join(tmpdir(), "p410-")), env: LAB_ENV }),
      /exactly one live approval/, "no envelope");
    eq(fetchImpl.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("ECB rate parsing takes the USD rate and its date, and refuses a file without one", async () => {
  const xml = `<gesmes:Envelope xmlns:gesmes="http://www.gesmes.org/xml/2002-08-01"><Cube><Cube time='2026-12-10'><Cube currency='JPY' rate='170.1'/><Cube currency='USD' rate='1.1612'/></Cube></Cube></gesmes:Envelope>`;
  const r = await ecbUsdRate(async () => ({ ok: true, text: async () => xml }));
  eq(r.rate, "1.1612", "rate"); eq(r.date, "2026-12-10", "date");
  await rejects(ecbUsdRate(async () => ({ ok: true, text: async () => "<Cube/>" })), /ECB file refused/, "no rate");
  await rejects(ecbUsdRate(async () => ({ ok: false, status: 503 })), /not available/, "down");
});

test("the adapter refuses a model or maxima the intent did not declare, before any call", async () => {
  const job = loadJobs(".")[0];
  const fetchImpl = fakeOpenAI();
  const p = openaiProvider(job, { apiKey: KEY, fetchImpl, repoRoot: "." });
  await rejects(p.send({ idemKey: "k", model: "gpt-image-2.5-sunburst", maxima: MAXIMA }), /model mismatch/, "model");
  await rejects(p.send({ idemKey: "k", model: job.model, maxima: { ...MAXIMA, image_out: 99999 } }), /maxima mismatch/, "maxima");
  eq(fetchImpl.calls.length, 0, "no call");
  let threw = false;
  try { openaiProvider(job, { apiKey: "", fetchImpl }); } catch { threw = true; }
  ok(threw, "no key refused");
  eq(OPENAI_PROVIDER_ACCOUNT, "openai:hobbies-lab", "account");
  eq(logicalKey(job), `lab_image:p4-10/${job.key}:s1#1`, "logical key format");
});

test("total reconciliation (D148): within EUR 0.10 matches; above freezes the lab account; bad input refused", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: "Approve", source: "test" });
    await generate(gw, { jobs: loadJobs(".").slice(0, 3), apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: mkdtempSync(join(tmpdir(), "p410-")), env: LAB_ENV });
    const rec = await j.as("fin_reconciler");
    // journal = 3 x 0.0724 = 0.2172 USD
    await rejects(reconcileTotal(rec, { ownerUsd: "abc" }), /plain dollar amount/, "bad input");
    let r = await reconcileTotal(rec, { ownerUsd: "0.30" });   // 0.0828 USD x 1.21 / 1.16 = 8.6 -> 9 cents
    eq(r.match, true, "within 10 cents"); eq(r.diffCents, 9, "diff"); eq((await balance(rec, "INITIAL/LAB")).frozen, false, "not frozen");
    r = await reconcileTotal(rec, { ownerUsd: "0.33" });
    eq(r.match, false, "above 10 cents"); eq((await balance(rec, "INITIAL/LAB")).frozen, true, "frozen");
  } finally { await j.close(); }
});

test("comparison run (D149): same 18 prompts on the cheaper model at medium, own envelope and keys, never re-pays the main run", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: "Approve", source: "test" });
    const out = mkdtempSync(join(tmpdir(), "p410-"));
    await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: out, env: LAB_ENV });
    const cmp = loadJobs(".", undefined, { variant: "compare" });
    eq(cmp.length, 18, "18 images");
    ok(cmp.every((x) => x.model === COMPARE.model && x.quality === "medium" && x.key.startsWith("c-")), "model, quality, keys");
    const main = loadJobs(".");
    ok(cmp.every((x, i) => x.prompt === main[i].prompt && x.size === main[i].size && x.background === main[i].background), "same prompts, sizes, backgrounds");
    eq(cmp.find((x) => x.key === "c-boss-2-damaged").refs[0], "@output:c-boss-1-pristine", "its own chain");
    const f0 = fakeOpenAI();
    await rejects(generate(gw, { jobs: cmp, apiKey: KEY, fetchImpl: f0, fx: FX, outDir: out, env: LAB_ENV }), /exactly one live approval/, "no compare envelope yet");
    eq(f0.calls.length, 0, "nothing sent");
    await approveEnvelope(j.admin, { ownerWords: "i already approve it from now, if it stays under the 10 dollar limit", source: "test", variant: "compare" });
    await rejects(approveEnvelope(j.admin, { ownerWords: "again", source: "x", variant: "compare" }), /already exists/, "second compare envelope");
    const f = fakeOpenAI();
    const res = await generate(gw, { jobs: cmp, apiKey: KEY, fetchImpl: f, fx: FX, outDir: out, env: LAB_ENV });
    eq(res.filter((r) => r.status === "settled").length, 18, "all settled");
    eq(f.calls.length, 18, "18 calls");
    ok(f.calls.every((c) => (c.json?.model ?? c.form.get("model")) === COMPARE.model && (c.json?.quality ?? c.form.get("quality")) === "medium"), "sent as the cheaper model at medium");
    const lim = (await gw.query("select amount_cents, max_requests from fin.v_approval_limits where model = $1", [COMPARE.model])).rows[0];
    eq(`${lim.amount_cents}/${lim.max_requests}`, "400/18", "envelope EUR 4.00 for 18");
    const again = fakeOpenAI();
    await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: again, fx: FX, outDir: out, env: LAB_ENV });
    eq(again.calls.length, 0, "the main run is not paid again");
  } finally { await j.close(); }
});

const lab = async () => { const { j, gw } = await labJournal(); await approveEnvelope(j.admin, { ownerWords: "Approve", source: "test" }); return { j, gw, out: mkdtempSync(join(tmpdir(), "p410-")) }; };

test("an overcharge settles, freezes the lab account and stops the run (D134, D136)", async () => {
  const { j, gw, out } = await lab();
  try {
    const big = { ...USAGE, input_tokens: undefined, output_tokens: 30000 };
    const fetchImpl = fakeOpenAI([{ status: 200, usage: big }]);
    const res = await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl, fx: FX, outDir: out, env: LAB_ENV });
    eq(fetchImpl.calls.length, 1, "nothing is sent after the overcharge");
    eq(res[1].status, "refused", "the next job is refused by the frozen account");
    eq(res.length, 2, "and the run stops there");
    eq((await balance(gw, "INITIAL/LAB")).frozen, true, "frozen");
  } finally { await j.close(); }
});

test("a timeout is held at worst case and stops the run; the late answer is recorded, not settled", async () => {
  const { j, gw, out } = await lab();
  try {
    const gateways = [];
    const res = await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: fakeOpenAI([{ status: 200, hang: 400 }]), fx: FX, outDir: out,
      env: LAB_ENV, timeoutMs: 100, gateways });
    eq(res.length, 1, "stops"); eq(res[0].status, "held", "held"); eq(res[0].why, "timeout", "reason");
    await Promise.allSettled(gateways.flatMap((g) => g.lateAnswers));
    const late = (await gw.query("select late_answer is not null l, state from fin.v_attempt")).rows[0];
    ok(late.l, "late answer recorded"); eq(late.state, "HELD", "still held");
  } finally { await j.close(); }
});

test("provider errors keep their status for the owner; an HTML error page is held too", async () => {
  for (const [step, want] of [[{ status: 429, code: "insufficient_quota" }, "status 429 insufficient_quota"], [{ status: 401, code: "invalid_api_key" }, "status 401 invalid_api_key"],
    [{ status: 500, html: true }, "status 500"]]) {
    const { j, gw, out } = await lab();
    try {
      const res = await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: fakeOpenAI([step]), fx: FX, outDir: out, env: LAB_ENV });
      eq(res[0].status, "held", want); eq(res[0].why, want, "reason kept");
      ok(readFileSync(join(out, "results.json"), "utf8").includes(want), "reason in results.json");
    } finally { await j.close(); }
  }
});

test("an answer with usage but no image settles (it was billed) and stops the run", async () => {
  const { j, gw, out } = await lab();
  try {
    const fetchImpl = fakeOpenAI([{ status: 200, noImage: true }]);
    const res = await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl, fx: FX, outDir: out, env: LAB_ENV });
    eq(res.length, 1, "stops"); eq(res[0].status, "settled_without_image", "flagged"); eq(fetchImpl.calls.length, 1, "nothing more sent");
  } finally { await j.close(); }
});

test("a re-run that lacks an earlier run's image stops before sending, and results.json is still written", async () => {
  const { j, gw, out } = await lab();
  try {
    const jobs = loadJobs(".");
    const upto = jobs.findIndex((x) => x.key === "boss-1-pristine");
    await generate(gw, { jobs: jobs.slice(0, upto + 1), apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: out, env: LAB_ENV });
    const fresh = mkdtempSync(join(tmpdir(), "p410-"));   // a new runner: earlier images are not there
    const fetchImpl = fakeOpenAI();
    await rejects(generate(gw, { jobs, apiKey: KEY, fetchImpl, fx: FX, outDir: fresh, env: LAB_ENV }), /needs the image of boss-1-pristine/, "preflight");
    eq(fetchImpl.calls.length, 0, "nothing sent");
    ok(existsSync(join(fresh, "results.json")), "results.json written on a stop");
    // With the earlier image present (same checksum) the re-run goes on and skips what is done.
    writeFileSync(join(fresh, "boss-1-pristine.png"), PNG);
    for (const x of jobs.slice(0, upto + 1)) writeFileSync(join(fresh, x.key + ".png"), PNG);
    const res = await generate(gw, { jobs, apiKey: KEY, fetchImpl, fx: FX, outDir: fresh, env: LAB_ENV });
    eq(res.filter((r) => r.status === "already_done").length, upto + 1, "earlier ones skipped");
    eq(res.filter((r) => r.status === "settled").length, 18 - upto - 1, "rest settled");
  } finally { await j.close(); }
});

test("the runner's generate command refuses outside the lab and withholds a key-shaped line", async () => {
  const { main, say } = await import("../run.mjs");
  const saved = { ...process.env };
  try {
    for (const k of ["HOBBIES_PAID_LAB", "GITHUB_REF", "OPENAI_API_KEY"]) delete process.env[k];
    await rejects(main(["generate"]), /paid run refused/, "outside the lab");
    process.env.OPENAI_API_KEY = "sk-proj-abcdefghijklmnop";
    const lines = []; const orig = console.log; console.log = (x) => lines.push(String(x));
    try { say("oops sk-proj-abcdefghijklmnop"); say("an sk-otherkey12345678 slipped"); } finally { console.log = orig; }
    ok(lines.every((l) => !l.includes("sk-")), "key-shaped text withheld");
  } finally { for (const k of Object.keys(process.env)) if (!(k in saved)) delete process.env[k]; Object.assign(process.env, saved); }
});

test("the comparison list has its own whitelist (review B6): model, quality, count, keys, sizes, references", () => {
  const cmp = loadJobs(".", undefined, { variant: "compare" });
  eq(cmp.length, 18, "18 comparison jobs");
  ok(cmp.every((j) => j.model === COMPARE.model && j.quality === "medium" && j.key.startsWith("c-")), "D149 model/quality/keys");
  const bad = (f) => { const c = cmp.map((j) => ({ ...j })); f(c); return () => checkCompareJobs(c); };
  for (const [why, f] of [
    ["other model", (c) => { c[0].model = "gpt-image-2.6-sunburst"; }],
    ["high quality", (c) => { c[0].quality = "high"; }],
    ["odd size", (c) => { c[0].size = "4096x4096"; }],
    ["bad background", (c) => { c[0].background = "glass"; }],
    ["main-run key", (c) => { c[0].key = "id-card"; }],
    ["reference to the main run", (c) => { const b = c.find((j) => (j.refs ?? []).some((r) => r.startsWith("@output:"))); b.refs = ["@output:boss-1-pristine"]; }],
    ["one job too many", (c) => { c.push({ ...c[0], key: "c-extra" }); }],
  ]) { let threw = false; try { bad(f)(); } catch { threw = true; } ok(threw, "refused: " + why); }
  let threw = false; try { compareJobs(cmp.slice(0, 17).map((j) => ({ ...j, key: j.key.slice(2) }))); } catch { threw = true; }
  ok(threw, "a short main list cannot become a comparison run");
});

await run("p4-10");

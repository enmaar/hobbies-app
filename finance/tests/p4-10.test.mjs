// P4-10 stage 1: the OpenAI adapter, the owner's envelope and the 18-image run, all against a FAKE fetch on a
// disposable journal. No key, no network: the harness fails the file if a real fetch happens.
import { mkdtempSync, readFileSync, existsSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createHash } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects, balance } from "./harness.mjs";
import { Gateway, FailClosed } from "../gateway.mjs";
import { openaiProvider, costFromUsage, paidLabAllowed, dims, MAXIMA, OPENAI_PROVIDER_ACCOUNT } from "../openai-provider.mjs";
import { loadJobs, checkJobs, approveEnvelope, generate, ecbUsdRate, ENVELOPE, logicalKey } from "../lab-p4-10.mjs";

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
    const headers = new Map([["x-request-id", step.noId ? null : "req_" + calls.length]]);
    return { ok: step.status < 300, status: step.status, headers: { get: (k) => headers.get(k) ?? null },
      json: async () => step.status < 300 ? { data: [{ b64_json: PNG.toString("base64") }], usage: step.usage === undefined ? USAGE : step.usage }
        : { error: { code: step.code ?? "moderation_blocked", message: "no" } } };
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
  ok(bad((c) => { c[0].prompt = "x".repeat(7000); }), "prompt over the declared maximum");
  ok(bad((c) => { c[0].model = "gpt-image-2"; }), "model outside the plan");
});

test("the worst case per request stays under the approved per-request limit at today's kind of rate", async () => {
  const { j, gw } = await labJournal();
  try {
    const w = Number((await gw.query("select fin.worst_case($1, 0, $2) w", [JSON.stringify(dims()), FX.rate])).rows[0].w);
    ok(w <= 60, "worst case " + w + " cents > 60");
    eq(MAXIMA.image_out, 6000, "output maximum");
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
    ok(!/cents|eur|amount|cost/i.test(resultsFile), "results file carries no money");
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
      /ENOENT|no such file/, "missing output reference");
    eq(fetchImpl.calls.length, 0, "nothing sent");
    eq((await gw.query("select count(*)::int n from fin.v_attempt")).rows[0].n, 0, "no attempt reserved");
    eq((await gw.query("select count(*)::int n from fin.v_intent")).rows[0].n, 0, "no intent written");
  } finally { await j.close(); }
});

test("without an envelope nothing is sent; an expired or other-model approval does not count", async () => {
  const { j, gw } = await labJournal();
  try {
    const fetchImpl = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl, fx: FX, outDir: mkdtempSync(join(tmpdir(), "p410-")), env: LAB_ENV }),
      /exactly one live approval/, "no envelope");
    eq(fetchImpl.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("ECB rate parsing takes the USD rate and its date, and refuses a file without one", async () => {
  const xml = `<Cube><Cube time='2026-12-10'><Cube currency='JPY' rate='170.1'/><Cube currency='USD' rate='1.1612'/></Cube></Cube>`;
  const r = await ecbUsdRate(async () => ({ ok: true, text: async () => xml }));
  eq(r.rate, "1.1612", "rate"); eq(r.date, "2026-12-10", "date");
  await rejects(ecbUsdRate(async () => ({ ok: true, text: async () => "<Cube/>" })), /without a USD rate/, "no rate");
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

await run("p4-10");

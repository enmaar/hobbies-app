// P5-08p lab part (D313): 10 companion piece pictures on the cheap model, own envelope and category, against a FAKE
// fetch on a disposable journal. No key, no network.
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { randomBytes } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects } from "./harness.mjs";
import * as p410 from "../lab-p4-10.mjs";
import { loadJobs, checkJobs, approveEnvelope, generate, ENVELOPE, MODEL, CATEGORY, logicalKey } from "../lab-p5-08p.mjs";

const LAB_ENV = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: "test-key-not-real-0123456789" };
const KEY = LAB_ENV.OPENAI_API_KEY;
const FX = { rate: "1.1600", date: new Date().toISOString().slice(0, 10) };
const PNG = Buffer.from("89504e470d0a1a0a0000000d4948445200000001000000010806000000", "hex");
const USAGE = { input_tokens: 2600, input_tokens_details: { text_tokens: 300, image_tokens: 2300 }, output_tokens: 1750, total_tokens: 4350 };
let dbN = 0;
const dbName = () => `p508p_${process.pid}_${++dbN}`;
const out = () => mkdtempSync(join(tmpdir(), "p508p-"));

function fakeOpenAI(script = []) {
  const calls = [];
  const f = async (url, init) => {
    calls.push({ url, form: init.body instanceof FormData ? init.body : null, json: typeof init.body === "string" ? JSON.parse(init.body) : null });
    const step = script.shift() ?? { status: 200 };
    const headers = new Map([["x-request-id", "req_" + randomBytes(6).toString("hex")]]);
    return { ok: step.status < 300, status: step.status, headers: { get: (k) => headers.get(k) ?? null },
      json: async () => step.status < 300 ? { data: [{ b64_json: PNG.toString("base64") }], usage: USAGE }
        : { error: { code: step.code ?? "moderation_blocked", message: "no" } } };
  };
  f.calls = calls;
  return f;
}
async function labJournal() { const j = await freshJournal(dbName()); return { j, gw: await j.as("fin_gateway") }; }
const sent = (c, k) => c.json?.[k] ?? c.form?.get(k);

test("the committed job list is the D313 plan: 10 pictures, cheap model, medium, opaque, earlier refs only", () => {
  const jobs = loadJobs(".");
  eq(jobs.length, 10, "10 pictures");
  ok(jobs.every((x) => x.model === MODEL && x.quality === "medium" && (x.background ?? "opaque") === "opaque"), "model/quality/background");
  eq(MODEL, "gpt-image-2.5-flare", "D151 cheap model");
  eq(jobs.filter((x) => x.key.endsWith("-look")).length, 2, "two look sheets");
  eq(jobs.filter((x) => /-form[1-4]$/.test(x.key)).length, 8, "2 creatures x 4 forms");
  for (const [why, bad] of [["9 jobs", jobs.slice(1)], ["other model", jobs.map((x, i) => i ? x : { ...x, model: "gpt-image-2.6-sunburst" })],
    ["high quality", jobs.map((x, i) => i ? x : { ...x, quality: "high" })], ["transparent", jobs.map((x, i) => i ? x : { ...x, background: "transparent" })],
    ["forward ref", jobs.map((x, i) => i ? x : { ...x, refs: ["@output:bird-look"] })], ["outside ref", jobs.map((x, i) => i ? x : { ...x, refs: ["app/x.png"] })],
    ["duplicate", jobs.map((x, i) => i === 1 ? { ...x, key: jobs[0].key } : x)]]) {
    let threw = false; try { checkJobs(bad); } catch { threw = true; }
    ok(threw, "accepted " + why);
  }
  eq(logicalKey(jobs[0]), `lab_companion:p5-08p/${jobs[0].key}:s1#1`, "own category in the key");
});

test("envelope: EUR 2 for 10, 2 tries, owner's words required, a second envelope refused", async () => {
  const { j, gw } = await labJournal();
  try {
    await rejects(approveEnvelope(j.admin, { ownerWords: " ", source: "x" }), /exact words/, "empty words");
    await approveEnvelope(j.admin, { ownerWords: "A: up to EUR 2, 10 pictures", source: "test" });
    await rejects(approveEnvelope(j.admin, { ownerWords: "again", source: "x" }), /already exists/, "second envelope");
    const lim = (await gw.query("select amount_cents, max_requests, max_attempts, categories from fin.v_approval_limits where model = $1", [MODEL])).rows;
    eq(lim.length, 1, "one approval");
    eq(`${lim[0].amount_cents}/${lim[0].max_requests}/${lim[0].max_attempts}`, `${ENVELOPE.amountCents}/10/2`, "limits");
    eq(lim[0].categories.join(","), CATEGORY, "category");
  } finally { await j.close(); }
});

test("without its own envelope nothing is sent, even when a P4-10 comparison approval on the same model is live", async () => {
  const { j, gw } = await labJournal();
  try {
    await p410.approveEnvelope(j.admin, { ownerWords: "compare", source: "test", variant: "compare" });
    const f = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live companion approval/, "no envelope");
    eq(f.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("the full run settles 10 through the journal, sends refs to earlier pictures, and a re-run pays nothing", async () => {
  const { j, gw } = await labJournal();
  try {
    await p410.approveEnvelope(j.admin, { ownerWords: "compare", source: "test", variant: "compare" });
    await approveEnvelope(j.admin, { ownerWords: "A: up to EUR 2, 10 pictures", source: "test" });
    const dir = out();
    const f = fakeOpenAI();
    const res = await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV });
    eq(res.filter((r) => r.status === "settled").length, 10, "all settled");
    eq(f.calls.length, 10, "10 calls");
    ok(f.calls.every((c) => sent(c, "model") === MODEL && sent(c, "quality") === "medium"), "cheap model at medium");
    eq(f.calls.filter((c) => c.form).length, 8, "the 8 form sheets go with their look sheet attached");
    const spent = (await gw.query("select a.categories, count(*)::int n from fin.v_intent i join fin.v_approval_limits a on a.id = i.approval group by a.categories")).rows;
    eq(spent.length, 1, "only one approval used");
    eq(spent[0].categories.join(","), CATEGORY, "the companion approval, not the P4-10 one");
    const again = fakeOpenAI();
    const res2 = await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: again, fx: FX, outDir: dir, env: LAB_ENV });
    eq(again.calls.length, 0, "nothing sent again");
    ok(res2.every((r) => r.status === "already_done"), "all skipped");
  } finally { await j.close(); }
});

test("a refusal stops the run at that picture", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: "A", source: "test" });
    const f = fakeOpenAI([{ status: 200 }, { status: 400 }]);
    const res = await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV });
    eq(res.length, 2, "stops after the second");
    eq(f.calls.length, 2, "nothing more sent");
    ok(res[1].status !== "settled", "second not settled");
  } finally { await j.close(); }
});

test("epic repaint (D315): own envelope and category next to the spent first one; never re-pays or reuses the first run", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: "A: up to EUR 2, 10 pictures", source: "test" });
    const dir = out();
    await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: dir, env: LAB_ENV });
    const epic = loadJobs(".", undefined, { variant: "epic" });
    eq(epic.length, 10, "10 pictures");
    ok(epic.every((x) => x.key.startsWith("e-")), "own keys");
    eq(logicalKey(epic[0], "epic"), `lab_companion_epic:p5-08p/${epic[0].key}:s1#1`, "own category in the key");
    const f0 = fakeOpenAI();
    await rejects(generate(gw, { jobs: epic, apiKey: KEY, fetchImpl: f0, fx: FX, outDir: dir, env: LAB_ENV, variant: "epic" }), /exactly one live companion approval/, "no epic envelope yet");
    eq(f0.calls.length, 0, "nothing sent");
    await approveEnvelope(j.admin, { ownerWords: "A: Repaint all 10, up to EUR 2", source: "test", variant: "epic" });
    await rejects(approveEnvelope(j.admin, { ownerWords: "again", source: "x", variant: "epic" }), /already exists/, "second epic envelope");
    const f = fakeOpenAI();
    const res = await generate(gw, { jobs: epic, apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV, variant: "epic" });
    eq(res.filter((r) => r.status === "settled").length, 10, "all settled");
    eq(f.calls.length, 10, "10 calls");
    const used = (await gw.query("select a.categories, count(*)::int n from fin.v_intent i join fin.v_approval_limits a on a.id = i.approval group by a.categories order by 1")).rows;
    eq(used.map((r) => `${r.categories.join(",")}=${r.n}`).join(" "), "lab_companion=10 lab_companion_epic=10", "each run on its own envelope");
    const again = fakeOpenAI();
    await generate(gw, { jobs: loadJobs("."), apiKey: KEY, fetchImpl: again, fx: FX, outDir: dir, env: LAB_ENV });
    eq(again.calls.length, 0, "the first run is not paid again");
    let threw = false; try { loadJobs(".", "lab/p5-08p/jobs.json", { variant: "epic" }); } catch { threw = true; }
    ok(threw, "first-run jobs refused under the epic variant");
  } finally { await j.close(); }
});

await run("p5-08p");

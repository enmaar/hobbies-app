// P5-05b / P5-07b / P5-08b lab part (D204, D330, D331): the first real paid pictures, each run in its own category and
// envelope written once ever, against a FAKE fetch on a disposable journal. No key, no network.
import { mkdtempSync, writeFileSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { randomBytes, createHash } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects } from "./harness.mjs";
import * as heroes from "../lab-p5-04b.mjs";
import { RUNS, VARIANT_NAMES, MODEL, HERO_PICK, loadJobs, checkJobs, approveEnvelope, generate, logicalKey, runOf } from "../lab-p5-paid.mjs";

const LAB_ENV = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: "test-key-not-real-0123456789" };
const KEY = LAB_ENV.OPENAI_API_KEY;
const FX = { rate: "1.1600", date: new Date().toISOString().slice(0, 10) };
const PNG = Buffer.from("89504e470d0a1a0a0000000d4948445200000001000000010806000000", "hex");
const USAGE = { input_tokens: 2600, input_tokens_details: { text_tokens: 300, image_tokens: 2300 }, output_tokens: 1750, total_tokens: 4350 };
let dbN = 0;
const dbName = () => `p5paid_${process.pid}_${++dbN}`;
const out = () => mkdtempSync(join(tmpdir(), "p5paid-"));
const WORDS = { wardrobe: "A: up to EUR 2, 8 pictures", boss: "A: up to EUR 3, 12 pictures", companion: "A: up to EUR 7, 30 pictures" };
const FIRST = { wardrobe: "p5-05b-r1", boss: "p5-07b", companion: "p5-08b" };

function fakeOpenAI(script = []) {
  const calls = [];
  const f = async (url, init) => {
    calls.push({ url, form: init.body instanceof FormData ? init.body : null, json: typeof init.body === "string" ? JSON.parse(init.body) : null });
    const step = script.shift() ?? { status: 200 };
    const headers = new Map([["x-request-id", "req_" + randomBytes(6).toString("hex")]]);
    return { ok: step.status < 300, status: step.status, headers: { get: (k) => headers.get(k) ?? null },
      json: async () => step.status < 300 ? { data: [{ b64_json: Buffer.concat([PNG, randomBytes(8)]).toString("base64") }], usage: USAGE }
        : { error: { code: step.code ?? "moderation_blocked", message: "no" } } };
  };
  f.calls = calls;
  return f;
}
async function labJournal() { const j = await freshJournal(dbName()); return { j, gw: await j.as("fin_gateway") }; }
const sent = (c, k) => c.json?.[k] ?? c.form?.get(k);
/** Never a title, note, rating, date, habit or the owner in a public prompt (D223, hobbies-privacy-guard). */
const PRIVATE = /personality|relationship|gym|fitness|prayer|salat|rating|note|owner|202\d|chapter|episode|season \d/i;
const withPick = (dir) => writeFileSync(join(dir, `hero-${HERO_PICK}.png`), Buffer.concat([PNG, randomBytes(16)]));

test("the committed jobs are the card plans: 3 + 3 wardrobe, 12 boss, 30 companion; cheap model, medium, opaque, grey for the cut-out", () => {
  const n = Object.fromEntries(Object.keys(RUNS).map((k) => [k, 0]));
  for (const v of VARIANT_NAMES) {
    const jobs = loadJobs(".", undefined, { variant: v });
    n[runOf(v).name] += jobs.length;
    ok(jobs.every((x) => x.model === MODEL && x.quality === "medium" && (x.background ?? "opaque") === "opaque"), v + " model/quality/background");
    ok(jobs.every((x) => !PRIVATE.test(x.prompt)), v + ": no private words in a public prompt");
  }
  eq(`${n.wardrobe}/${n.boss}/${n.companion}`, "6/12/30", "planned pictures");
  for (const [k, r] of Object.entries(RUNS)) ok(n[k] <= r.requests, k + " within its envelope");
  eq(`${RUNS.wardrobe.amountCents}/${RUNS.boss.amountCents}/${RUNS.companion.amountCents}`, "200/300/700", "the card amounts");
  const w = loadJobs(".", undefined, { variant: "p5-05b-r1" });
  ok(w.every((x) => x.refs[0] === `@output:hero-${HERO_PICK}` && x.refs.length === 2), "every wardrobe look draws on the chosen hero + one app art piece");
  const b = loadJobs(".", undefined, { variant: "p5-07b" });
  ok(b.filter((x) => x.key.endsWith("-st2")).every((x) => x.refs[0] === `@output:${x.key.replace("-st2", "-st1")}`), "stage 2 draws on its stage 1");
  const c = loadJobs(".", undefined, { variant: "p5-08b" });
  ok(c.filter((x) => /form/.test(x.key)).every((x) => x.refs[0] === `@output:${x.key.split("-")[0]}-look`), "piece sheets draw on their own evolution sheet");
  const raw = (v) => JSON.parse(readFileSync(runOf(v).v.file, "utf8")).jobs;
  for (const [why, bad, v] of [
    ["2 jobs", raw("p5-05b-r1").slice(1), "p5-05b-r1"], ["other model", raw("p5-07b").map((x, i) => i ? x : { ...x, model: "gpt-image-2.6-sunburst" }), "p5-07b"],
    ["high", raw("p5-08b").map((x, i) => i ? x : { ...x, quality: "high" }), "p5-08b"], ["round 2 keys in round 1", raw("p5-05b-r2"), "p5-05b-r1"],
    ["no pick", raw("p5-05b-r1").map((x, i) => i ? x : { ...x, refs: x.refs.slice(1) }), "p5-05b-r1"],
    ["outside art", raw("p5-05b-r1").map((x, i) => i ? x : { ...x, refs: ["@pick", "web/x.png"] }), "p5-05b-r1"],
    ["escape art", raw("p5-05b-r1").map((x, i) => i ? x : { ...x, refs: ["@pick", "app/src/main/assets/hero/../../x"] }), "p5-05b-r1"],
    ["boss repo ref", raw("p5-07b").map((x, i) => i ? x : { ...x, refs: ["app/src/main/assets/hero/monk/body_a.webp"] }), "p5-07b"],
    ["stage 2 from another boss", raw("p5-07b").map((x, i) => i === 3 ? { ...x, refs: ["@output:" + raw("p5-07b")[0].key] } : x), "p5-07b"],
    ["piece sheet from another look", raw("p5-08b").map((x, i) => i === 6 ? { ...x, refs: ["@output:c1-look"] } : x), "p5-08b"],
    ["no grey", raw("p5-08b").map((x, i) => i ? x : { ...x, prompt: "a creature" }), "p5-08b"],
    ["duplicate", raw("p5-07b").map((x, i) => i === 2 ? { ...x, key: raw("p5-07b")[0].key } : x), "p5-07b"]]) {
    let threw = false; try { checkJobs(bad, v); } catch { threw = true; }
    ok(threw, "accepted " + why);
  }
  eq(logicalKey(b[0], "p5-07b"), `lab_boss:p5-07b/${b[0].key}:s1#1`, "own category in the key");
});

test("each envelope: the card amount, 2 tries, exact words, written once ever (also when expired, revoked or raced)", async () => {
  for (const [name, r] of Object.entries(RUNS)) {
    const { j, gw } = await labJournal();
    try {
      const v = FIRST[name];
      await rejects(approveEnvelope(j.admin, { ownerWords: " ", source: "x", variant: v }), /exact words/, name + " empty words");
      for (const other of Object.values(WORDS).filter((w) => w !== WORDS[name]))
        await rejects(approveEnvelope(j.admin, { ownerWords: other, source: "x", variant: v }), new RegExp(`aren't the owner's ${r.decision.id} words`), name + " another card's words");
      const second = await j.as("fin_owner_admin");
      const res = await Promise.allSettled([approveEnvelope(j.admin, { ownerWords: WORDS[name], source: "a", variant: v }),
        approveEnvelope(second, { ownerWords: WORDS[name], source: "b", variant: v })]);
      eq(res.filter((x) => x.status === "fulfilled").length, 1, name + ": one of two runs started together writes it");
      const [lim] = (await gw.query("select id, amount_cents, max_requests, max_attempts from fin.v_approval_limits where $1 = any(categories)", [r.category])).rows;
      eq(`${lim.amount_cents}/${lim.max_requests}/${lim.max_attempts}`, `${r.amountCents}/${r.requests}/2`, name + " limits");
      await j.admin.query("select fin.revoke($1, $2)", [lim.id, "test revoke"]);
      await rejects(approveEnvelope(j.admin, { ownerWords: WORDS[name], source: "again", variant: v }), /already written/, name + ": never again after a revoke");
      const past = await labJournal();
      try {
        await approveEnvelope(past.j.admin, { ownerWords: WORDS[name], source: "old", variant: v, now: new Date(Date.now() - 30 * 86400000) });
        await rejects(approveEnvelope(past.j.admin, { ownerWords: WORDS[name], source: "again", variant: v }), /already written/, name + ": never again after expiry");
      } finally { await past.j.close(); }
      const all = (await j.admin.query("select source from fin.v_approval where $1 = any(categories)", [r.category])).rows;
      ok(all.length === 1 && all[0].source.startsWith(r.decision.id + ": "), name + ": the approval names its decision");
    } finally { await j.close(); }
  }
});

test("no run pays from another run's envelope (nor from D196's hero envelope): nothing is sent", async () => {
  const { j, gw } = await labJournal();
  try {
    await heroes.approveEnvelope(j.admin, { ownerWords: heroes.DECISION.words, source: "test" });
    await approveEnvelope(j.admin, { ownerWords: WORDS.boss, source: "test", variant: "p5-07b" });
    for (const v of ["p5-05b-r1", "p5-08b"]) {
      const f = fakeOpenAI(); const dir = out(); withPick(dir);
      await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: v }), variant: v, apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV }), /exactly one live/, v + " without its envelope");
      eq(f.calls.length, 0, v + ": nothing sent");
    }
  } finally { await j.close(); }
});

test("wardrobe: without the chosen look on the runner nothing is sent; with it every look carries it; re-runs pay nothing", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.wardrobe, source: "test", variant: "p5-05b-r1" });
    const none = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-05b-r1" }), variant: "p5-05b-r1", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /cache missing/, "no pick");
    eq(none.calls.length, 0, "nothing sent without the pick");
    const dir = out(); withPick(dir);
    const f = fakeOpenAI();
    const res = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-05b-r1" }), variant: "p5-05b-r1", apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV });
    eq(res.filter((r) => r.status === "settled").length, 3, "3 looks");
    ok(f.calls.every((c) => c.form && c.form.getAll("image[]").length === 2 && sent(c, "model") === MODEL), "pick + art attached, cheap model");
    const again = fakeOpenAI();
    await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-05b-r1" }), variant: "p5-05b-r1", apiKey: KEY, fetchImpl: again, fx: FX, outDir: dir, env: LAB_ENV });
    eq(again.calls.length, 0, "not paid again");
    const p = JSON.parse(readFileSync(join(dir, "paid-provenance.json"), "utf8"));
    const h = (f2) => createHash("sha256").update(readFileSync(f2)).digest("hex");
    eq(p.pickSha256, h(join(dir, `hero-${HERO_PICK}.png`)), "provenance names the exact pick");
  } finally { await j.close(); }
});

test("companions: 30 through the journal, each piece sheet with its sheet attached, provenance matches; a refusal stops the run", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.companion, source: "test", variant: "p5-08b" });
    const dir = out(); const f = fakeOpenAI();
    const res = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-08b" }), variant: "p5-08b", apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV });
    eq(res.filter((r) => r.status === "settled").length, 30, "30 settled");
    eq(f.calls.filter((c) => c.form && c.form.getAll("image[]").length === 1).length, 24, "24 piece sheets with their evolution sheet");
    const p = JSON.parse(readFileSync(join(dir, "paid-provenance.json"), "utf8"));
    ok(p.outputs.length === 30 && p.outputs.every((o) => o.journalSha256 === o.fileSha256), "each file is what the journal recorded");
    const used = (await gw.query("select a.categories, count(*)::int n from fin.v_intent i join fin.v_approval_limits a on a.id = i.approval group by a.categories")).rows;
    eq(used.map((r) => `${r.categories.join(",")}=${r.n}`).join(" "), "lab_companion_real=30", "only the companion envelope used");
  } finally { await j.close(); }
  const b = await labJournal();
  try {
    await approveEnvelope(b.j.admin, { ownerWords: WORDS.boss, source: "test", variant: "p5-07b" });
    const f = fakeOpenAI([{ status: 200 }, { status: 400 }]);
    const res = await generate(b.gw, { jobs: loadJobs(".", undefined, { variant: "p5-07b" }), variant: "p5-07b", apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV });
    eq(res.length, 2, "stops after the refused picture"); eq(f.calls.length, 2, "nothing more sent");
    // A re-run on a fresh runner: stage 1 is done, but stage 2's earlier picture is not on this runner, so nothing is sent.
    const f2 = fakeOpenAI();
    const r2 = await generate(b.gw, { jobs: loadJobs(".", undefined, { variant: "p5-07b" }), variant: "p5-07b", apiKey: KEY, fetchImpl: f2, fx: FX, outDir: out(), env: LAB_ENV });
    ok(r2.some((r) => r.status === "stopped"), "stopped"); eq(f2.calls.length, 0, "nothing sent without the earlier picture");
  } finally { await b.j.close(); }
});

await run("p5-paid");

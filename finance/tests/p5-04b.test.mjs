// P5-04b lab part (D196): the hero pictures, up to 24 on the cheap model, own envelope and category, rounds c1-c3 and
// s1-s2, against a FAKE fetch on a disposable journal. No key, no network.
import { mkdtempSync, copyFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { randomBytes } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects } from "./harness.mjs";
import * as companions from "../lab-p5-08p.mjs";
import { loadJobs, checkJobs, approveEnvelope, generate, ENVELOPE, MODEL, CATEGORY, logicalKey, VARIANTS, seal, open, pickIn, looksOut, DECISION } from "../lab-p5-04b.mjs";
import { createHash } from "node:crypto";
import { writeFileSync, readFileSync, readdirSync, existsSync } from "node:fs";

const LAB_ENV = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: "test-key-not-real-0123456789" };
const KEY = LAB_ENV.OPENAI_API_KEY;
const FX = { rate: "1.1600", date: new Date().toISOString().slice(0, 10) };
const PNG = Buffer.from("89504e470d0a1a0a0000000d4948445200000001000000010806000000", "hex");
const USAGE = { input_tokens: 2600, input_tokens_details: { text_tokens: 300, image_tokens: 2300 }, output_tokens: 1750, total_tokens: 4350 };
let dbN = 0;
const dbName = () => `p504b_${process.pid}_${++dbN}`;
const out = () => mkdtempSync(join(tmpdir(), "p504b-"));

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
const PRIVATE = /personality|relationship|mentor|companion|rival|protector|temperament/i;

test("the committed rounds are the D196 plan: 3 x 4 looks + 2 x 6 sheet pictures = 24, cheap model, medium, opaque", () => {
  let n = 0;
  for (const v of Object.keys(VARIANTS)) {
    const jobs = loadJobs(".", undefined, { variant: v, heroPick: "c1-r1" });
    n += jobs.length;
    ok(jobs.every((x) => x.model === MODEL && x.quality === "medium" && (x.background ?? "opaque") === "opaque"), v + " model/quality/background");
    ok(jobs.every((x) => !PRIVATE.test(x.prompt)), v + ": no personality, relationship or owner words in a prompt (D194)");
  }
  eq(n, ENVELOPE.requests, "24 requests at most");
  eq(MODEL, "gpt-image-2.5-flare", "D151 cheap model");
  const s1 = loadJobs(".", undefined, { variant: "s1", heroPick: "c3-r2" });
  ok(s1.every((x) => x.refs.length === 1 && x.refs[0] === "@output:hero-c3-r2"), "every sheet picture draws on the pick");
  eq(s1.map((x) => x.key.split("-")[2]).join(","), "portrait,front,side,back,scene,pieces", "six sheet pictures incl. the rig pieces");
  ok(loadJobs(".", undefined, { variant: "c1" }).every((x) => x.refs.every((r) => r.startsWith("app/src/main/assets/hero/"))), "looks draw only on the app's own art");
  const c1 = loadJobs(".", undefined, { variant: "c1" });
  for (const [why, bad, v] of [["3 jobs", c1.slice(1), "c1"], ["other model", c1.map((x, i) => i ? x : { ...x, model: "gpt-image-2.6-sunburst" }), "c1"],
    ["high quality", c1.map((x, i) => i ? x : { ...x, quality: "high" }), "c1"], ["other round", c1, "c2"],
    ["outside ref", c1.map((x, i) => i ? x : { ...x, refs: ["web/x.png"] }), "c1"], ["escape ref", c1.map((x, i) => i ? x : { ...x, refs: ["app/src/main/assets/hero/../../x"] }), "c1"],
    ["pick in a look round", c1.map((x, i) => i ? x : { ...x, refs: ["@pick"] }), "c1"], ["duplicate", c1.map((x, i) => i === 1 ? { ...x, key: c1[0].key } : x), "c1"]]) {
    let threw = false; try { checkJobs(bad, v); } catch { threw = true; }
    ok(threw, "accepted " + why);
  }
  for (const p of [undefined, "c5-r1", "c1-r4", "../x"]) {
    let threw = false; try { loadJobs(".", undefined, { variant: "s1", heroPick: p }); } catch { threw = true; }
    ok(threw, "sheet accepted pick " + p);
  }
  eq(logicalKey(c1[0]), `lab_hero:p5-04b/${c1[0].key}:s1#1`, "own category in the key");
});

test("envelope: EUR 5 for 24, 2 tries, owner's words required, a second envelope refused", async () => {
  const { j, gw } = await labJournal();
  try {
    await rejects(approveEnvelope(j.admin, { ownerWords: " ", source: "x" }), /exact words/, "empty words");
    await approveEnvelope(j.admin, { ownerWords: "A: up to EUR 5, 24 pictures", source: "test" });
    await rejects(approveEnvelope(j.admin, { ownerWords: "again", source: "x" }), /aren't the owner's D196 words/, "other words");
    await rejects(approveEnvelope(j.admin, { ownerWords: DECISION.words, source: "x" }), /already written/, "second envelope");
    const lim = (await gw.query("select amount_cents, max_requests, max_attempts, categories from fin.v_approval_limits where $1 = any(categories)", [CATEGORY])).rows;
    eq(lim.length, 1, "one approval");
    eq(`${lim[0].amount_cents}/${lim[0].max_requests}/${lim[0].max_attempts}`, "500/24/2", "limits");
  } finally { await j.close(); }
});

test("without its own envelope nothing is sent, even with the companion envelope live on the same model", async () => {
  const { j, gw } = await labJournal();
  try {
    await companions.approveEnvelope(j.admin, { ownerWords: "A", source: "test" });
    const f = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "c1" }), apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live hero approval/, "no envelope");
    eq(f.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("looks then sheet: settled through the journal, the pick is attached, re-runs pay nothing, a missing pick sends nothing", async () => {
  const { j, gw } = await labJournal();
  try {
    await companions.approveEnvelope(j.admin, { ownerWords: "A", source: "test" });
    await approveEnvelope(j.admin, { ownerWords: "A: up to EUR 5, 24 pictures", source: "test" });
    const dir = out();
    const f = fakeOpenAI();
    const res = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "c1" }), apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV });
    eq(res.filter((r) => r.status === "settled").length, 4, "4 looks");
    ok(f.calls.every((c) => c.form && sent(c, "model") === MODEL && sent(c, "quality") === "medium"), "cheap model at medium, with the app art");
    // A sheet run on a fresh runner without the cached pick stops before sending.
    const none = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "s1", heroPick: "c2-r1" }), apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /cache missing/, "no pick");
    eq(none.calls.length, 0, "nothing sent without the pick");
    const sheetDir = out();
    copyFileSync(join(dir, "hero-c2-r1.png"), join(sheetDir, "hero-c2-r1.png"));
    const s = fakeOpenAI();
    const r2 = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "s1", heroPick: "c2-r1" }), apiKey: KEY, fetchImpl: s, fx: FX, outDir: sheetDir, env: LAB_ENV });
    eq(r2.filter((r) => r.status === "settled").length, 6, "6 sheet pictures");
    ok(s.calls.every((c) => c.form && c.form.getAll("image[]").length === 1), "each with the pick attached");
    const used = (await gw.query("select a.categories, count(*)::int n from fin.v_intent i join fin.v_approval_limits a on a.id = i.approval group by a.categories")).rows;
    eq(used.map((r) => `${r.categories.join(",")}=${r.n}`).join(" "), "lab_hero=10", "only the hero envelope used");
    const again = fakeOpenAI();
    await generate(gw, { jobs: loadJobs(".", undefined, { variant: "c1" }), apiKey: KEY, fetchImpl: again, fx: FX, outDir: dir, env: LAB_ENV });
    eq(again.calls.length, 0, "the looks are not paid again");
    ok(logicalKey(loadJobs(".", undefined, { variant: "s1", heroPick: "c2-r1" })[0]).includes("-from-c2-r1"), "the sheet key names its pick");
    // The same sheet round from another look: refused before anything is sent (never a mixed sheet).
    copyFileSync(join(dir, "hero-c3-r1.png"), join(sheetDir, "hero-c3-r1.png"));
    const mix = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "s1", heroPick: "c3-r1" }), apiKey: KEY, fetchImpl: mix, fx: FX, outDir: sheetDir, env: LAB_ENV }), /started from the look c2-r1/, "other pick");
    eq(mix.calls.length, 0, "nothing sent for another pick");
  } finally { await j.close(); }
});

test("a refusal stops the run at that picture", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: DECISION.words, source: "test" });
    const f = fakeOpenAI([{ status: 200 }, { status: 400 }]);
    const res = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "c1" }), apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV });
    eq(res.length, 2, "stops after the second");
    eq(f.calls.length, 2, "nothing more sent");
  } finally { await j.close(); }
});

test("the look cache: sealed (never the plain picture), checked, only the right key opens it, the pick comes back", () => {
  const png = Buffer.concat([PNG, randomBytes(64)]);
  const box = seal(png, KEY);
  ok(!box.includes(png.subarray(0, 16)), "no plain bytes");
  eq(open(box, KEY).toString("hex"), png.toString("hex"), "opens with the key");
  let threw = false; try { open(box, "another-key"); } catch { threw = true; }
  ok(threw, "another key can't open it");
  const bad = Buffer.from(box); bad[bad.length - 1] ^= 1;
  threw = false; try { open(bad, KEY); } catch { threw = true; }
  ok(threw, "a changed file is refused");
  const o = out(), cache = out();
  writeFileSync(join(o, "hero-c2-r1.png"), png); writeFileSync(join(o, "results.json"), "{}");
  eq(looksOut(o, cache, KEY), 1, "only looks are cached");
  eq(readdirSync(cache).join(","), "hero-c2-r1.png.h5c", "sealed name");
  const o2 = out();
  pickIn(cache, o2, "c2-r1", KEY);
  eq(readFileSync(join(o2, "hero-c2-r1.png")).toString("hex"), png.toString("hex"), "the pick is back");
  threw = false; try { pickIn(cache, out(), "c3-r1", KEY); } catch { threw = true; }
  ok(threw, "a look not in the cache stops the run");
  threw = false; try { pickIn(cache, out(), "../x", KEY); } catch { threw = true; }
  ok(threw, "a bad pick is refused");
});


test("closeout F03: D196 is written once, ever: never again after it expired or was revoked, also not by two runs at once", async () => {
  for (const how of ["expired", "revoked", "together"]) {
    const { j, gw } = await labJournal();
    try {
      if (how === "together") {
        const second = await j.as("fin_owner_admin");
        const r = await Promise.allSettled([approveEnvelope(j.admin, { ownerWords: DECISION.words, source: "a" }),
          approveEnvelope(second, { ownerWords: DECISION.words, source: "b" })]);
        eq(r.filter((x) => x.status === "fulfilled").length, 1, "exactly one of two runs started together writes it");
        ok(/already written/.test(r.find((x) => x.status === "rejected").reason.message), "the other is refused");
      } else {
        const past = new Date(Date.now() - 30 * 86400000);
        const [id] = await approveEnvelope(j.admin, { ownerWords: DECISION.words, source: "test", now: how === "expired" ? past : new Date() });
        if (how === "revoked") await j.admin.query("select fin.revoke($1, $2)", [id, "test revoke"]);
        const live = (await gw.query("select count(*)::int n from fin.v_approval_limits where $1 = any(categories) and not revoked and valid_until > now()", [CATEGORY])).rows[0].n;
        eq(live, 0, how + ": nothing live");
        await rejects(approveEnvelope(j.admin, { ownerWords: DECISION.words, source: "again" }), /already written/, how + ": no fresh EUR 5");
      }
      const all = (await j.admin.query("select source from fin.v_approval where $1 = any(categories)", [CATEGORY])).rows;
      eq(all.length, 1, how + ": one D196 approval in the journal");
      ok(all[0].source.startsWith("D196: "), "the approval names its decision");
    } finally { await j.close(); }
  }
});

test("closeout F05: every run leaves a provenance record: what it made, the journal key, and the exact pick a sheet drew on", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: DECISION.words, source: "test" });
    const dir = out();
    await generate(gw, { jobs: loadJobs(".", undefined, { variant: "c1" }), apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: dir, env: LAB_ENV });
    const looks = JSON.parse(readFileSync(join(dir, "hero-provenance.json"), "utf8"));
    eq(looks.outputs.length, 4, "4 looks recorded"); eq(looks.pick, null, "a look round has no pick");
    const h = (f) => createHash("sha256").update(readFileSync(f)).digest("hex");
    ok(looks.outputs.every((o) => o.fileSha256 === h(join(dir, o.key + ".png"))), "file hashes");
    ok(looks.outputs.every((o) => o.journalSha256 === o.fileSha256), "each file is what the journal recorded");
    const sheetDir = out();
    copyFileSync(join(dir, "hero-c2-r1.png"), join(sheetDir, "hero-c2-r1.png"));
    await generate(gw, { jobs: loadJobs(".", undefined, { variant: "s1", heroPick: "c2-r1" }), apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: sheetDir, env: LAB_ENV });
    const sheet = JSON.parse(readFileSync(join(sheetDir, "hero-provenance.json"), "utf8"));
    eq(sheet.pick, "c2-r1", "the pick");
    eq(sheet.pickSha256, looks.outputs.find((o) => o.key === "hero-c2-r1").fileSha256, "the sheet drew on exactly that look");
    eq(sheet.outputs.length, 6, "six sheet pictures");
    ok(sheet.outputs.every((o) => o.logicalKey.includes("-from-c2-r1:")), "each journal key names the pick");
  } finally { await j.close(); }
});

await run("p5-04b");

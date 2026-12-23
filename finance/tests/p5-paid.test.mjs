// P5-05b / P5-07b / P5-08b lab part (D204, D330, D331): the first real paid pictures, each run in its own category and
// envelope written once ever, against a FAKE fetch on a disposable journal. No key, no network.
import { mkdtempSync, writeFileSync, readFileSync, existsSync, readdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { randomBytes, createHash } from "node:crypto";
import { freshJournal, test, run, eq, ok, rejects } from "./harness.mjs";
import * as heroes from "../lab-p5-04b.mjs";
import { MEDIA_HERO_REF, MAX_MISSES, writeEmbeddedRefs, RUNS, NO_WORDS, VARIANT_NAMES, MODEL, HERO_PICK, HERO_PICK_SHA256, SKIN_NO_TEXT, SKIN_PILOT_FIGURE, SKIN_R2_FIGURE, PRIVATE_JOBS_ENV, loadJobs, checkJobs, approveEnvelope, generate, logicalKey, runOf, seal, open, cacheIn, cacheOut } from "../lab-p5-paid.mjs";

const LAB_ENV = { HOBBIES_PAID_LAB: "1", GITHUB_REF: "refs/heads/lab", GITHUB_ACTIONS: "true", OPENAI_API_KEY: "test-key-not-real-0123456789" };
const KEY = LAB_ENV.OPENAI_API_KEY;
const FX = { rate: "1.1600", date: new Date().toISOString().slice(0, 10) };
const PNG = Buffer.from("89504e470d0a1a0a0000000d4948445200000001000000010806000000", "hex");
const USAGE = { input_tokens: 2600, input_tokens_details: { text_tokens: 300, image_tokens: 2300 }, output_tokens: 1750, total_tokens: 4350 };
let dbN = 0;
const dbName = () => `p5paid_${process.pid}_${++dbN}`;
const out = () => mkdtempSync(join(tmpdir(), "p5paid-"));
const WORDS = { wardrobe: "A: up to EUR 2, 8 pictures", boss: "A: up to EUR 3, 12 pictures", companion: "A: up to EUR 7, 30 pictures", bossRedo: "A: up to EUR 2, 8 pictures",
  stickerSample: "you may use openai api to show me a few examples of the card remakes", manga: "the euro limit for the manga is 12", stickerCards: "A: up to EUR 8, 220 pictures", stickerCardsRedo: "A: Redo all 76, limit EUR 10", mediaCards: "Yes, up to EUR 2 (30 cards)", mediaCardsMore: "Yes, new limit up to €3", mediaCardsLast: "Yes, up to €2 more", mediaCardsFix: "Yes, limit €1 for the 4 repaints", titleArt: "Yes, as described (max €15)", skinPilot: "I pre-approve the three-skin artwork pilot with a HARD TOTAL CAP of €5, including retries", skinR2: "Yes, full round 2, max €8", mediaPano: "Max 150", mediaHero: "Max 150", bodyGuide: "Yes, 12 pictures, max €2" };
const FIRST = { wardrobe: "p5-05b-r1", boss: "p5-07b", companion: "p5-08b-1", bossRedo: "p5-07b-r2", stickerSample: "p5-12s", manga: "p6-02a-1", stickerCards: "p5-12c-1", stickerCardsRedo: "p5-12c-r4", mediaCards: "p5-12m-1", mediaCardsMore: "p5-12n-1", mediaCardsLast: "p5-12o-1", mediaCardsFix: "p5-12p-1", titleArt: "p8-ta-1", skinPilot: "p8-sp-1", skinR2: "p8-r2-1", mediaPano: "p8-mp-1", mediaHero: "p8-mh-a", bodyGuide: "p8-bg-1" };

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
const PICK_PNG = Buffer.concat([PNG, randomBytes(16)]);
const PICK_SHA = createHash("sha256").update(PICK_PNG).digest("hex");
const withPick = (dir) => writeFileSync(join(dir, `hero-${HERO_PICK}.png`), PICK_PNG);
const CREATURES = ["Echo Sphinx", "Whispering Owlbear", "Murmur Leviathan", "Chorus Gryphon", "Ink Wyrm", "Paper Oni", "Brushstroke Kitsune", "Scroll Golem",
  "Neon Tengu", "Frame Phantom", "Cel Dragon", "Starlit Kappa", "Cliffhanger Hydra", "Reel Wraith", "Twilight Chimera", "Season Basilisk",
  "Glyph Serpent", "Page Revenant", "Margin Imp", "Lantern Golem", "Pixel Behemoth", "Save-Point Warden", "Respawn Wraith", "Boss-Rush Minotaur"];

test("the committed jobs are the card plans: 3 + 3 wardrobe, 12 boss, 30 companion; cheap model, medium, opaque, grey for the cut-out", () => {
  const n = Object.fromEntries(Object.keys(RUNS).map((k) => [k, 0]));
  for (const v of VARIANT_NAMES) {
    if (runOf(v).v.privateFile) continue; // D830: a private list exists only decrypted on the runner (own test below)
    const jobs = loadJobs(".", undefined, { variant: v });
    n[runOf(v).name] += jobs.length;
    ok(jobs.every((x) => x.model === MODEL && x.quality === "medium" && (x.background ?? "opaque") === "opaque"), v + " model/quality/background");
    ok(jobs.every((x) => !PRIVATE.test(x.prompt)), v + ": no private words in a public prompt");
  }
  eq(`${n.wardrobe}/${n.boss}/${n.companion}/${n.manga}`, "6/12/30/28", "planned pictures");
  // Review A5: an allow-list, not a deny-list. Bosses are the app's own kinds (Encounters.CREATURES); companions are
  // "an original ..." creatures; wardrobe words are the app's own gear.
  ok(loadJobs(".", undefined, { variant: "p5-07b" }).every((x) => CREATURES.some((c) => x.prompt.includes(`the ${c}: a`))), "every boss is one of the app's own kinds");
  ok(["p5-08b-1", "p5-08b-2"].every((v) => loadJobs(".", undefined, { variant: v }).every((x) => /(sheet of|evolution sheet:) an original /.test(x.prompt))), "every companion is an original creature");
  eq(HERO_PICK_SHA256.length, 64, "the approved look is pinned by its hash");
  for (const [k, r] of Object.entries(RUNS)) ok(n[k] <= r.requests, k + " within its envelope");
  eq(`${RUNS.wardrobe.amountCents}/${RUNS.boss.amountCents}/${RUNS.companion.amountCents}/${RUNS.manga.amountCents}`, "200/300/700/1200", "the card amounts");
  const w = loadJobs(".", undefined, { variant: "p5-05b-r1" });
  ok(w.every((x) => x.refs[0] === `@output:hero-${HERO_PICK}` && x.refs.length === 2), "every wardrobe look draws on the chosen hero + one app art piece");
  const b = loadJobs(".", undefined, { variant: "p5-07b" });
  ok(b.filter((x) => x.key.endsWith("-st2")).every((x) => x.refs[0] === `@output:${x.key.replace("-st2", "-st1")}`), "stage 2 draws on its stage 1");
  const c = ["p5-08b-1", "p5-08b-2"].flatMap((v) => loadJobs(".", undefined, { variant: v }));
  ok(c.filter((x) => /form/.test(x.key)).every((x) => x.refs[0] === `@output:${x.key.split("-")[0]}-look`), "piece sheets draw on their own evolution sheet");
  const raw = (v) => JSON.parse(readFileSync(runOf(v).v.file, "utf8")).jobs;
  for (const [why, bad, v] of [
    ["2 jobs", raw("p5-05b-r1").slice(1), "p5-05b-r1"], ["other model", raw("p5-07b").map((x, i) => i ? x : { ...x, model: "gpt-image-2.6-sunburst" }), "p5-07b"],
    ["high", raw("p5-08b-1").map((x, i) => i ? x : { ...x, quality: "high" }), "p5-08b"], ["round 2 keys in round 1", raw("p5-05b-r2"), "p5-05b-r1"],
    ["no pick", raw("p5-05b-r1").map((x, i) => i ? x : { ...x, refs: x.refs.slice(1) }), "p5-05b-r1"],
    ["outside art", raw("p5-05b-r1").map((x, i) => i ? x : { ...x, refs: ["@pick", "web/x.png"] }), "p5-05b-r1"],
    ["escape art", raw("p5-05b-r1").map((x, i) => i ? x : { ...x, refs: ["@pick", "app/src/main/assets/hero/../../x"] }), "p5-05b-r1"],
    ["boss repo ref", raw("p5-07b").map((x, i) => i ? x : { ...x, refs: ["app/src/main/assets/hero/monk/body_a.webp"] }), "p5-07b"],
    ["stage 2 from another boss", raw("p5-07b").map((x, i) => i === 3 ? { ...x, refs: ["@output:" + raw("p5-07b")[0].key] } : x), "p5-07b"],
    ["piece sheet from another look", raw("p5-08b-1").map((x, i) => i === 6 ? { ...x, refs: ["@output:c1-look"] } : x), "p5-08b-1"],
    ["no key colour", raw("p5-08b-1").map((x, i) => i ? x : { ...x, prompt: "a creature" }), "p5-08b-1"],
    ["other key colour", raw("p5-08b-1").map((x, i) => i ? x : { ...x, prompt: x.prompt.replace("#C8C8C8", "#FFFFFF") }), "p5-08b-1"],
    ["no border", raw("p5-08b-1").map((x, i) => i ? x : { ...x, prompt: x.prompt.replace("inside the frame with a clear empty border", "big") }), "p5-08b-1"],
    ["creature 4 in run 1", raw("p5-08b-2"), "p5-08b-1"],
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
      // D204 and D332 share the same words; their envelopes stay apart by variant, category and the once-only write.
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
    for (const v of ["p5-05b-r1", "p5-08b-1"]) {
      const f = fakeOpenAI(); const dir = out(); withPick(dir);
      await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: v }), variant: v, apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV, pickSha256: PICK_SHA }), /exactly one live/, v + " without its envelope");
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
    const wrong = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-05b-r1" }), variant: "p5-05b-r1", apiKey: KEY, fetchImpl: wrong, fx: FX, outDir: dir, env: LAB_ENV }), /isn't the approved one/, "another look than the pinned one");
    eq(wrong.calls.length, 0, "nothing sent with a look that isn't the approved one");
    const f = fakeOpenAI();
    const res = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-05b-r1" }), variant: "p5-05b-r1", apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV, pickSha256: PICK_SHA });
    eq(res.filter((r) => r.status === "settled").length, 3, "3 looks");
    ok(f.calls.every((c) => c.form && c.form.getAll("image[]").length === 2 && sent(c, "model") === MODEL), "pick + art attached, cheap model");
    const again = fakeOpenAI();
    await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-05b-r1" }), variant: "p5-05b-r1", apiKey: KEY, fetchImpl: again, fx: FX, outDir: dir, env: LAB_ENV, pickSha256: PICK_SHA });
    eq(again.calls.length, 0, "not paid again");
    const p = JSON.parse(readFileSync(join(dir, "paid-provenance.json"), "utf8"));
    const h = (f2) => createHash("sha256").update(readFileSync(f2)).digest("hex");
    eq(p.pickSha256, h(join(dir, `hero-${HERO_PICK}.png`)), "provenance names the exact pick");
  } finally { await j.close(); }
});

test("companions: both runs share D331 (30 pictures), piece sheets carry their sheet, provenance matches", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.companion, source: "test", variant: "p5-08b-1" });
    let settled = 0, withSheet = 0;
    for (const v of ["p5-08b-1", "p5-08b-2"]) {
      const dir = out(); const f = fakeOpenAI();
      const res = await generate(gw, { jobs: loadJobs(".", undefined, { variant: v }), variant: v, apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV });
      settled += res.filter((r) => r.status === "settled").length;
      withSheet += f.calls.filter((c) => c.form && c.form.getAll("image[]").length === 1).length;
      const p = JSON.parse(readFileSync(join(dir, "paid-provenance.json"), "utf8"));
      ok(p.outputs.length === 15 && p.outputs.every((o) => o.journalSha256 === o.fileSha256), v + ": each file is what the journal recorded");
    }
    eq(`${settled}/${withSheet}`, "30/24", "30 settled, 24 piece sheets with their evolution sheet");
    const used = (await gw.query("select a.categories, count(*)::int n from fin.v_intent i join fin.v_approval_limits a on a.id = i.approval group by a.categories")).rows;
    eq(used.map((r) => `${r.categories.join(",")}=${r.n}`).join(" "), "lab_companion_real=30", "only the companion envelope used");
  } finally { await j.close(); }
});

test("bosses end to end: a stop, then a re-run on a fresh runner resumes from the encrypted cache and pays nothing twice", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.boss, source: "test", variant: "p5-07b" });
    const jobs = loadJobs(".", undefined, { variant: "p5-07b" });
    const cache = out(), d1 = out();
    // The first runner ends after boss 1 (cancelled or timed out between pictures).
    const f = fakeOpenAI();
    const r1 = await generate(gw, { jobs: jobs.slice(0, 2), variant: "p5-07b", apiKey: KEY, fetchImpl: f, fx: FX, outDir: d1, env: LAB_ENV });
    eq(r1.filter((r) => r.status === "settled").length, 2, "boss 1 stage 1 + 2 settled");
    ok(f.calls.every((c, i) => (c.form?.getAll("image[]").length ?? 0) === i), "stage 2 carries stage 1");
    eq(cacheOut(d1, cache, KEY), 2, "both settled pictures sealed");
    // Fresh runner: the cache brings boss 1 back; the rest is made, boss 1 is not paid again.
    const d2 = out();
    eq(cacheIn(cache, d2, KEY), 2, "two pictures back");
    const f2 = fakeOpenAI();
    const r2 = await generate(gw, { jobs, variant: "p5-07b", apiKey: KEY, fetchImpl: f2, fx: FX, outDir: d2, env: LAB_ENV });
    eq(r2.filter((r) => r.status === "already_done").length, 2, "boss 1 not paid again");
    eq(r2.filter((r) => r.status === "settled").length, 10, "the other 10 made");
    eq(f2.calls.length, 10, "10 requests");
    const p = (await gw.query("select count(*)::int n from fin.v_intent")).rows[0].n;
    eq(p, 12, "12 intents, never a second one per picture");
    // A re-run without the cache: every remaining dependent job is skipped unsent.
    const d3 = out(); const f3 = fakeOpenAI();
    const r3 = await generate(gw, { jobs, variant: "p5-07b", apiKey: KEY, fetchImpl: f3, fx: FX, outDir: d3, env: LAB_ENV });
    eq(f3.calls.length, 0, "everything already done");
    ok(r3.every((r) => r.status === "already_done"), "all done");
  } finally { await j.close(); }
});

test("a missing earlier picture skips only that creature; the others still run", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.companion, source: "test", variant: "p5-08b-1" });
    const jobs = loadJobs(".", undefined, { variant: "p5-08b-1" }).map((x) => x.key === "c1-look" ? { ...x, refs: [] } : x);
    // Pretend c1-look was made on an earlier runner and is not here: mark it DONE by running it alone, then drop its file.
    const d0 = out();
    await generate(gw, { jobs: jobs.slice(0, 1), variant: "p5-08b-1", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: d0, env: LAB_ENV });
    const f = fakeOpenAI();
    const res = await generate(gw, { jobs, variant: "p5-08b-1", apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV });
    eq(res.filter((r) => r.status === "skipped").length, 4, "c1's 4 piece sheets skipped");
    eq(res.filter((r) => r.status === "settled").length, 10, "c2 and c3 made");
    eq(f.calls.length, 10, "nothing sent for the skipped ones");
  } finally { await j.close(); }
});

test("the output cache: sealed, only lab-send's key opens it, a changed file is refused, only run pictures are kept", () => {
  const png = Buffer.concat([PNG, randomBytes(64)]);
  const box = seal(png, KEY);
  ok(!box.includes(png.subarray(0, 16)), "no plain bytes");
  eq(open(box, KEY).toString("hex"), png.toString("hex"), "opens");
  let threw = false; try { open(box, "other"); } catch { threw = true; } ok(threw, "another key can't open it");
  const bad = Buffer.from(box); bad[bad.length - 1] ^= 1;
  threw = false; try { open(bad, KEY); } catch { threw = true; } ok(threw, "a changed file is refused");
  const o = out(), c = out();
  for (const n of ["b-ink-wyrm-st1.png", "c2-form3.png", `hero-${HERO_PICK}.png`, "results.json", "paid-provenance.json"]) writeFileSync(join(o, n), png);
  eq(cacheOut(o, c, KEY), 2, "only boss/companion pictures are cached (never the hero look or the records)");
});

test("D332 stage-2 repaint: own envelope, draws on the first run's stage 1 from the cache, never pays from D330 or D204", async () => {
  const jobs = loadJobs(".", undefined, { variant: "p5-07b-r2" });
  eq(jobs.length, 6, "6 repaints");
  ok(jobs.every((x) => x.refs.length === 1 && x.refs[0] === `@output:${x.key.replace("-st2-r2", "-st1")}` && x.size === "1024x1536"), "each from its own stage 1, portrait");
  ok(jobs.every((x) => /badly beaten/.test(x.prompt) && /no gore/.test(x.prompt)), "dramatic, mature damage, no gore");
  const raw = JSON.parse(readFileSync("lab/p5-07b/jobs-r2.json", "utf8")).jobs;
  let threw = false; try { checkJobs(raw.map((x, i) => i ? x : { ...x, refs: ["@output:b-pixel-behemoth-st1"] }), "p5-07b-r2"); } catch { threw = true; }
  ok(threw, "accepted a repaint from another boss's stage 1");
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.boss, source: "test", variant: "p5-07b" });
    await approveEnvelope(j.admin, { ownerWords: WORDS.wardrobe, source: "test", variant: "p5-05b-r1" });
    const none = fakeOpenAI();
    await rejects(generate(gw, { jobs, variant: "p5-07b-r2", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_boss_redo/, "no D332 yet");
    eq(none.calls.length, 0, "D330/D204 never pay for it");
    await approveEnvelope(j.admin, { ownerWords: WORDS.bossRedo, source: "test", variant: "p5-07b-r2" });
    // First boss run made stage 1 pictures and kept them in the cache; a fresh runner gets them back.
    const d1 = out(), cache = out();
    await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-07b" }), variant: "p5-07b", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: d1, env: LAB_ENV });
    eq(cacheOut(d1, cache, KEY), 12, "first run cached");
    const d2 = out(); eq(cacheIn(cache, d2, KEY), 12, "back on the new runner");
    const f = fakeOpenAI();
    const res = await generate(gw, { jobs, variant: "p5-07b-r2", apiKey: KEY, fetchImpl: f, fx: FX, outDir: d2, env: LAB_ENV });
    eq(res.filter((r) => r.status === "settled").length, 6, "6 repaints settled");
    ok(f.calls.every((c) => c.form && c.form.getAll("image[]").length === 1), "each with its stage 1 attached");
    eq(cacheOut(d2, out(), KEY), 18, "repaints are cached too");
    const without = fakeOpenAI();
    const r3 = await generate(gw, { jobs, variant: "p5-07b-r2", apiKey: KEY, fetchImpl: without, fx: FX, outDir: out(), env: LAB_ENV });
    ok(r3.every((r) => r.status === "already_done"), "not paid again"); eq(without.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("D510 sample cards: own envelope under EUR 2, one per tier, each from exactly one app sticker; never pays from another envelope", async () => {
  const sr = RUNS.stickerSample;
  eq(sr.amountCents, 200, "under EUR 2"); eq(sr.requests, 8, "6 cards + 2 retries");
  const jobs = loadJobs(".", undefined, { variant: "p5-12s" });
  eq(jobs.length, 6, "six samples");
  eq(new Set(jobs.map((x) => x.key.split("-")[1])).size, 6, "one per rarity tier");
  ok(jobs.every((x) => x.refs.length === 1 && x.refs[0].startsWith("app/src/main/assets/stickers/") && x.size === "1024x1536" && x.model === MODEL && x.quality === "medium"), "one app sticker, portrait, cheap model");
  ok(jobs.every((x) => !PRIVATE.test(x.prompt)), "no private words");
  const raw = JSON.parse(readFileSync("lab/p5-12s/jobs.json", "utf8")).jobs;
  for (const bad of [["app/src/main/assets/hero/body_a.webp"], ["app/src/main/assets/stickers/../hero/x.webp"], ["@output:s-rare-x"], [], [raw[0].refs[0], raw[1].refs[0]]]) {
    let threw = false; try { checkJobs(raw.map((x, i) => i ? x : { ...x, refs: bad }), "p5-12s"); } catch { threw = true; }
    ok(threw, "accepted a card reference " + JSON.stringify(bad));
  }
  let threw = false; try { checkJobs(raw.slice(1), "p5-12s"); } catch { threw = true; } ok(threw, "accepted 5 jobs");
  const { j, gw } = await labJournal();
  try {
    await rejects(approveEnvelope(j.admin, { ownerWords: "yes", source: "test", variant: "p5-12s" }), /D510/, "other words refused");
    await approveEnvelope(j.admin, { ownerWords: WORDS.companion, source: "test", variant: "p5-08b-1" });
    const none = fakeOpenAI();
    await rejects(generate(gw, { jobs, variant: "p5-12s", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_sticker_sample/, "no D510 yet");
    eq(none.calls.length, 0, "D331 never pays for it");
    await approveEnvelope(j.admin, { ownerWords: WORDS.stickerSample, source: "test", variant: "p5-12s" });
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.stickerSample, source: "test", variant: "p5-12s" }), /never written again/, "once ever");
    const f = fakeOpenAI(), d = out();
    const res = await generate(gw, { jobs, variant: "p5-12s", apiKey: KEY, fetchImpl: f, fx: FX, outDir: d, env: LAB_ENV });
    eq(res.filter((r) => r.status === "settled").length, 6, "6 cards settled");
    ok(f.calls.every((c) => c.form && c.form.getAll("image[]").length === 1 && c.form.getAll("image[]")[0].type === "image/webp"), "each with its sticker attached");
    const prov = JSON.parse(readFileSync(join(d, "paid-provenance.json"), "utf8"));
    eq(prov.outputs.length, 6, "provenance lists all six");
    const again = fakeOpenAI();
    const r2 = await generate(gw, { jobs, variant: "p5-12s", apiKey: KEY, fetchImpl: again, fx: FX, outDir: out(), env: LAB_ENV });
    ok(r2.every((r) => r.status === "already_done"), "not paid again"); eq(again.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("P6-02a manga sample (D515): 4 styles x (line-up + 6 panels) in 2 runs, panels draw on their own line-up, no words, EUR 12 cap, one envelope", async () => {
  const jobs = [...loadJobs(".", undefined, { variant: "p6-02a-1" }), ...loadJobs(".", undefined, { variant: "p6-02a-2" })];
  eq(jobs.length, 28, "28 pictures");
  ok(jobs.filter((x) => /-p[16]$/.test(x.key)).every((x) => x.size === "1024x1536"), "panels 1 and 6 tall (vertical scroll)");
  ok(jobs.filter((x) => x.key.endsWith("-cast")).every((x) => /no haze, no blur, no particles/.test(x.prompt)), "line-ups keep a clean background for the cut-out");
  for (const st of ["seinen", "manhwa", "novel", "hd2d"]) {
    const cast = jobs.filter((x) => x.key === `m-${st}-cast`);
    eq(cast.length, 1, st + " line-up");
    ok(cast[0].refs.length === 0 && /#C8C8C8/.test(cast[0].prompt), st + ": line-up on flat grey for the cut-out (D318), draws on nothing");
    const p = jobs.filter((x) => x.key.startsWith(`m-${st}-p`));
    eq(p.length, 6, st + " panels");
    ok(p.every((x) => x.refs.length === 1 && x.refs[0] === `@output:m-${st}-cast`), st + ": each panel draws on its own line-up");
    ok(p.every((x) => !/Background: one flat/.test(x.prompt)), st + ": panels are full scenes");
  }
  ok(jobs.every((x) => x.prompt.includes(NO_WORDS) && /no gore/.test(x.prompt)), "no words (D253), dark but no gore (D341)");
  ok(jobs.every((x) => /Ilse|toll-woman|Cinder/.test(x.prompt)), "only the made-up characters");
  eq(`${RUNS.manga.amountCents}/${RUNS.manga.requests}`, "1200/28", "EUR 12 hard cap, one request per picture");
  const raw = JSON.parse(readFileSync("lab/p6-02a/jobs-1.json", "utf8")).jobs;
  const raw2 = JSON.parse(readFileSync("lab/p6-02a/jobs-2.json", "utf8")).jobs;
  for (const [why, bad] of [
    ["panel from another style", raw.map((x) => x.key === "m-seinen-p2" ? { ...x, refs: ["@output:m-manhwa-cast"] } : x)],
    ["line-up with a ref", raw.map((x) => x.key === "m-manhwa-cast" ? { ...x, refs: ["@output:m-seinen-cast"] } : x)],
    ["panel before its line-up", [raw[1], raw[0], ...raw.slice(2)]],
    ["no-words line missing", raw.map((x, i) => i === 3 ? { ...x, prompt: x.prompt.replace("No text, no letters, no speech bubbles", "with speech bubbles") } : x)],
    ["words beside the no-words line", raw.map((x, i) => i === 3 ? { ...x, prompt: x.prompt + " Add a caption box." } : x)],
    ["line-up without key colour", raw.map((x, i) => i === 0 ? { ...x, prompt: x.prompt.replace("#C8C8C8", "#FFFFFF") } : x)],
    ["panel on a key colour", raw.map((x, i) => i === 2 ? { ...x, prompt: x.prompt + " Background: one flat, plain, even light grey colour (#C8C8C8) everywhere" } : x)],
    ["other model", raw.map((x, i) => i === 5 ? { ...x, model: "gpt-image-2.6-sunburst" } : x)],
    ["style 3 in run 1", raw2],
    ["a 15th picture", [...raw, { ...raw[1], key: "m-seinen-p7" }]]]) {
    let threw = false; try { checkJobs(bad, "p6-02a-1"); } catch { threw = true; }
    ok(threw, "accepted " + why);
  }
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.companion, source: "test", variant: "p5-08b-1" });
    const none = fakeOpenAI();
    await rejects(generate(gw, { jobs: jobs.slice(0, 14), variant: "p6-02a-1", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_manga/, "no D515 yet");
    eq(none.calls.length, 0, "another envelope never pays for it");
    await approveEnvelope(j.admin, { ownerWords: WORDS.manga, source: "test", variant: "p6-02a-2" });
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.manga, source: "again", variant: "p6-02a-1" }), /already written/, "one D515 envelope for both runs");
    // Run 1 stops after the seinen style; a re-run on a fresh runner resumes from the encrypted cache and pays nothing twice.
    const r1jobs = loadJobs(".", undefined, { variant: "p6-02a-1" });
    const d1 = out(), cache = out();
    const r1 = await generate(gw, { jobs: r1jobs.slice(0, 7), variant: "p6-02a-1", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: d1, env: LAB_ENV });
    eq(r1.filter((r) => r.status === "settled").length, 7, "seinen settled before the stop");
    eq(cacheOut(d1, cache, KEY), 7, "kept in the cache");
    const d2 = out(); eq(cacheIn(cache, d2, KEY), 7, "back on the new runner");
    const f = fakeOpenAI();
    const r2 = await generate(gw, { jobs: r1jobs, variant: "p6-02a-1", apiKey: KEY, fetchImpl: f, fx: FX, outDir: d2, env: LAB_ENV });
    eq(r2.filter((r) => r.status === "already_done").length, 7, "seinen not paid again");
    eq(r2.filter((r) => r.status === "settled").length, 7, "manhwa made");
    ok(f.calls.filter((c) => c.form).every((c) => c.form.getAll("image[]").length === 1), "each panel with its line-up attached");
    eq(f.calls.filter((c) => c.json).length, 1, "the manhwa line-up sent without a reference");
    const f2 = fakeOpenAI();
    const r3 = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p6-02a-2" }), variant: "p6-02a-2", apiKey: KEY, fetchImpl: f2, fx: FX, outDir: out(), env: LAB_ENV });
    eq(r3.filter((r) => r.status === "settled").length, 14, "run 2 shares the same envelope");
    // The 28 requests are used up: a 29th picture is never paid, even with money left under EUR 12.
    const extra = { ...r1jobs[1], key: "m-seinen-p7" };
    const f3 = fakeOpenAI();
    const r4 = await generate(gw, { jobs: [extra], variant: "p6-02a-1", apiKey: KEY, fetchImpl: f3, fx: FX, outDir: d2, env: LAB_ENV });
    eq(f3.calls.length, 0, "nothing sent past the envelope"); ok(r4[0].status !== "settled", "the extra picture is refused");
    const spent = (await gw.query("select coalesce(sum(spent_cents),0)::int s from fin.v_money")).rows[0].s;
    ok(spent > 0 && spent <= 1200, "spent stays within EUR 12: " + spent);
    // The manga envelope never pays for another run.
    const f4 = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-07b" }), variant: "p5-07b", apiKey: KEY, fetchImpl: f4, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_boss/, "D515 never pays for bosses");
    eq(f4.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("D800 title-fitted art: 6 original bosses x 4 stages + 6 companions x 5 in 4 runs, later pictures draw on their own first, EUR 15, one envelope", async () => {
  const B = ["p8-ta-1", "p8-ta-2"].flatMap((v) => loadJobs(".", undefined, { variant: v }));
  const C = ["p8-ta-3", "p8-ta-4"].flatMap((v) => loadJobs(".", undefined, { variant: v }));
  eq(`${B.length}/${C.length}`, "24/30", "24 boss stages, 30 companion sheets");
  eq(new Set([...B, ...C].map((x) => x.key)).size, 54, "every key once");
  ok(B.every((x) => x.size === "1024x1024"), "boss stages are square (Home slot)");
  ok(B.filter((x) => x.key.endsWith("-st1")).every((x) => x.refs.length === 0), "stage 1 draws on nothing");
  ok(B.filter((x) => !x.key.endsWith("-st1")).every((x) => x.refs.length === 1 && x.refs[0] === `@output:${x.key.replace(/-st[2-4]$/, "-st1")}`), "stages 2-4 draw on their own stage 1");
  ok(C.filter((x) => /form/.test(x.key)).every((x) => x.refs.length === 1 && x.refs[0] === `@output:${x.key.split("-")[0]}-look`), "piece sheets draw on their own evolution sheet");
  ok([...B, ...C].every((x) => /not a copy of any existing character/.test(x.prompt) && /no logos/.test(x.prompt)), "original creatures, no logos");
  ok(B.every((x) => /EPIC legendary final-boss/.test(x.prompt)), "owner 06:15 UTC: every boss epic");
  ok([...B, ...C].every((x) => /#(C8C8C8|00B140)/.test(x.prompt)), "flat key colour for the cut-out (D318)");
  eq(`${RUNS.titleArt.amountCents}/${RUNS.titleArt.requests}`, "1500/70", "EUR 15 cap, 54 + 16 spare");
  // Run #76 retry: the same three companions, the turtle under the new slot tp7 (its held tp4 attempt is never re-sent).
  const r5 = loadJobs(".", undefined, { variant: "p8-ta-5" }), r4 = loadJobs(".", undefined, { variant: "p8-ta-4" });
  eq(r5.length, 15, "15 retry pictures");
  ok(r5.every((x) => !x.key.startsWith("tp4-")), "never the held tp4 keys again");
  ok(r4.every((x) => r5.some((y) => y.key === x.key.replace(/^tp4-/, "tp7-") && y.prompt === x.prompt && y.size === x.size)), "same pictures as p8-ta-4");
  const raw = JSON.parse(readFileSync("lab/p8-ta/jobs-1.json", "utf8")).jobs;
  const raw3 = JSON.parse(readFileSync("lab/p8-ta/jobs-3.json", "utf8")).jobs;
  for (const [why, bad, v] of [
    ["stage 3 drawing on another boss", raw.map((x) => x.key === "tb1-st3" ? { ...x, refs: ["@output:tb2-st1"] } : x), "p8-ta-1"],
    ["stage 1 with a ref", raw.map((x) => x.key === "tb2-st1" ? { ...x, refs: ["@output:tb1-st1"] } : x), "p8-ta-1"],
    ["stage 2 before its stage 1", [raw[1], raw[0], ...raw.slice(2)], "p8-ta-1"],
    ["portrait boss", raw.map((x, i) => i === 0 ? { ...x, size: "1024x1536" } : x), "p8-ta-1"],
    ["boss 4 in run 1", raw.map((x, i) => i === 0 ? { ...x, key: "tb4-st1" } : x), "p8-ta-1"],
    ["piece without its sheet", raw3.map((x) => x.key === "tp1-form2" ? { ...x, refs: [] } : x), "p8-ta-3"],
    ["look with a ref", raw3.map((x) => x.key === "tp2-look" ? { ...x, refs: ["@output:tp1-look"] } : x), "p8-ta-3"],
    ["no key colour", raw3.map((x, i) => i === 0 ? { ...x, prompt: x.prompt.replace("#C8C8C8", "#FFFFFF") } : x), "p8-ta-3"],
    ["a 16th picture", [...raw3, { ...raw3[1], key: "tp3-form5" }], "p8-ta-3"]]) {
    let threw = false; try { checkJobs(bad, v); } catch { threw = true; }
    ok(threw, "accepted " + why);
  }
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.manga, source: "test", variant: "p6-02a-1" });
    const none = fakeOpenAI();
    await rejects(generate(gw, { jobs: B.slice(0, 12), variant: "p8-ta-1", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_title_art/, "no D800 yet");
    eq(none.calls.length, 0, "another envelope never pays for it");
    await rejects(approveEnvelope(j.admin, { ownerWords: "Yes, as described", source: "test", variant: "p8-ta-1" }), /D800 words/, "only the exact card words");
    await approveEnvelope(j.admin, { ownerWords: WORDS.titleArt, source: "test", variant: "p8-ta-3" });
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.titleArt, source: "again", variant: "p8-ta-1" }), /already written/, "one D800 envelope for all four runs");
    // Run 1 stops after boss 1; a re-run on a fresh runner resumes from the encrypted cache and pays nothing twice.
    const r1jobs = loadJobs(".", undefined, { variant: "p8-ta-1" });
    const d1 = out(), cache = out();
    const r1 = await generate(gw, { jobs: r1jobs.slice(0, 4), variant: "p8-ta-1", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: d1, env: LAB_ENV });
    eq(r1.filter((r) => r.status === "settled").length, 4, "boss 1 settled before the stop");
    eq(cacheOut(d1, cache, KEY), 4, "kept in the cache");
    const d2 = out(); eq(cacheIn(cache, d2, KEY), 4, "back on the new runner");
    const f = fakeOpenAI();
    const r2 = await generate(gw, { jobs: r1jobs, variant: "p8-ta-1", apiKey: KEY, fetchImpl: f, fx: FX, outDir: d2, env: LAB_ENV });
    eq(r2.filter((r) => r.status === "already_done").length, 4, "boss 1 not paid again");
    eq(r2.filter((r) => r.status === "settled").length, 8, "bosses 2-3 made");
    ok(f.calls.filter((c) => c.form).every((c) => c.form.getAll("image[]").length === 1), "each later stage with its stage 1 attached");
    eq(f.calls.filter((c) => c.json).length, 2, "stage 1 sent without a reference");
    const f2 = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "p8-ta-4" }), variant: "p8-ta-4", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: out(), env: LAB_ENV }), /retired/, "p8-ta-4 is retired after run #76");
    const r3 = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p8-ta-5" }), variant: "p8-ta-5", apiKey: KEY, fetchImpl: f2, fx: FX, outDir: out(), env: LAB_ENV });
    eq(r3.filter((r) => r.status === "settled").length, 15, "a companion run shares the same envelope");
    const spent = (await j.admin.query("select coalesce(sum(m.spent_cents),0)::int s from fin.v_money m join fin.v_approval a on a.id = m.approval where 'lab_title_art' = any(a.categories)")).rows[0].s;
    ok(spent > 0 && spent <= 1500, "D800 spend stays within EUR 15: " + spent);
    const f4 = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-07b" }), variant: "p5-07b", apiKey: KEY, fetchImpl: f4, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_boss/, "D800 never pays for the old boss run");
    eq(f4.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("D817 three-skin art pilot: 18 generic pictures, only tier 2 draws on tier 1, figures on a key colour, hard cap EUR 5 incl. retries", async () => {
  const P = loadJobs(".", undefined, { variant: "p8-sp-1" });
  eq(P.length, 18, "18 pictures"); eq(new Set(P.map((x) => x.key)).size, 18, "every key once");
  eq(`${RUNS.skinPilot.amountCents}/${RUNS.skinPilot.requests}`, "500/25", "EUR 5 hard cap on 25 requests (18 + 7 retries)");
  ok(P.every((x) => x.prompt.includes(SKIN_NO_TEXT) && /not a copy of any existing/.test(x.prompt)), "no lettering, original art");
  ok(P.filter((x) => SKIN_PILOT_FIGURE.test(x.key)).every((x) => /#(C8C8C8|00B140)/.test(x.prompt)), "figures on a flat key colour (D318)");
  ok(P.filter((x) => !SKIN_PILOT_FIGURE.test(x.key)).every((x) => !/Background: one flat/.test(x.prompt)), "plates are full scenes");
  ok(P.every((x) => x.key === "sp-kn-t2" ? x.refs.length === 1 && x.refs[0] === "@output:sp-kn-t1" : x.refs.length === 0), "only tier 2 draws on tier 1");
  const raw = JSON.parse(readFileSync("lab/p8-sp/jobs.json", "utf8")).jobs;
  const at = (k, f) => raw.map((x) => x.key === k ? f(x) : x);
  for (const [why, bad] of [
    ["a plate with a reference", at("sp-ar-stage", (x) => ({ ...x, refs: ["@output:sp-kn-t1"] }))],
    ["an outside reference", at("sp-kn-t2", (x) => ({ ...x, refs: ["app/src/main/assets/hero/body_a.webp"] }))],
    ["tier 2 before tier 1", [...raw.filter((x) => x.key !== "sp-kn-t1"), raw.find((x) => x.key === "sp-kn-t1")]],
    ["a figure without key colour", at("sp-or-ring", (x) => ({ ...x, prompt: x.prompt.replace("#00B140", "#FFFFFF") }))],
    ["a plate on a key colour", at("sp-or-smoke", (x) => ({ ...x, prompt: x.prompt + " Background: one flat, plain, even green colour (#00B140) everywhere." }))],
    ["a landscape plate", at("sp-ap-map", (x) => ({ ...x, size: "1536x1024" }))],
    ["lettering allowed", at("sp-ar-m-car", (x) => ({ ...x, prompt: x.prompt.replace(SKIN_NO_TEXT, "") }))],
    ["a 19th picture", [...raw, { ...raw[3], key: "sp-ar-m-tv" }]],
    ["a key outside the plan", at("sp-ar-m-bed", (x) => ({ ...x, key: "sp-ar-m-tv" }))],
    ["a non-square thumbnail", at("sp-ar-m-deck", (x) => ({ ...x, size: "1024x1536" }))],
    ["a landscape knight tier 2", at("sp-kn-t2", (x) => ({ ...x, size: "1536x1024" }))],
    ["high quality", at("sp-ap-hero", (x) => ({ ...x, quality: "high" }))]]) {
    let threw = false; try { checkJobs(bad, "p8-sp-1"); } catch { threw = true; }
    ok(threw, "accepted " + why);
  }
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.titleArt, source: "test", variant: "p8-ta-1" });
    const none = fakeOpenAI();
    await rejects(generate(gw, { jobs: P, variant: "p8-sp-1", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_skin_pilot/, "no pilot envelope yet");
    eq(none.calls.length, 0, "the D800 envelope never pays for the pilot");
    await rejects(approveEnvelope(j.admin, { ownerWords: "Up to EUR 45, 230 pictures", source: "test", variant: "p8-sp-1" }), /D817 words/, "the wider card is not the pilot's yes");
    await approveEnvelope(j.admin, { ownerWords: WORDS.skinPilot, source: "test", variant: "p8-sp-1" });
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.skinPilot, source: "again", variant: "p8-sp-1" }), /already written/, "written once ever");
    // Stop after the first 17; a fresh runner resumes from the encrypted cache and pays nothing twice; tier 2 gets tier 1.
    const d1 = out(), cache = out();
    const lines = [];
    const r1 = await generate(gw, { jobs: P.slice(0, 17), variant: "p8-sp-1", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: d1, env: LAB_ENV, log: (m) => lines.push(m) });
    ok(lines.filter((m) => /settled .* spent \d+ cents$/.test(m)).length === 17, "each settled picture logs its real cost: " + lines[0]);
    eq(r1.filter((r) => r.status === "settled").length, 17, "17 settled before the stop");
    eq(cacheOut(d1, cache, KEY), 17, "kept in the cache");
    const d2 = out(); eq(cacheIn(cache, d2, KEY), 17, "back on the new runner");
    const f = fakeOpenAI();
    const r2 = await generate(gw, { jobs: P, variant: "p8-sp-1", apiKey: KEY, fetchImpl: f, fx: FX, outDir: d2, env: LAB_ENV });
    eq(r2.filter((r) => r.status === "already_done").length, 17, "nothing paid twice");
    eq(r2.filter((r) => r.status === "settled").length, 1, "tier 2 made");
    ok(f.calls.length === 1 && f.calls[0].form && f.calls[0].form.getAll("image[]").length === 1, "tier 2 sent with tier 1 attached");
    const spent = (await j.admin.query("select coalesce(sum(m.spent_cents),0)::int s from fin.v_money m join fin.v_approval a on a.id = m.approval where 'lab_skin_pilot' = any(a.categories)")).rows[0].s;
    ok(spent > 0 && spent <= 500, "pilot spend stays within EUR 5: " + spent);
    const f4 = fakeOpenAI();
    await rejects(generate(gw, { jobs: loadJobs(".", undefined, { variant: "p5-07b" }), variant: "p5-07b", apiKey: KEY, fetchImpl: f4, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_boss/, "the pilot envelope never pays for another run");
    eq(f4.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("D830 round 2: 10 generic pictures in public, 18 title scenes only from a private list; piece sheets draw on the pilot knights; EUR 8, one envelope", async () => {
  const G = loadJobs(".", undefined, { variant: "p8-r2-1" });
  eq(G.length, 10, "10 generic pictures");
  ok(G.every((x) => x.prompt.includes(SKIN_NO_TEXT)), "no lettering");
  ok(G.filter((x) => /^r2-ar-m-/.test(x.key)).every((x) => /No people, no figures/.test(x.prompt)), "thumbnails show no people (pilot review)");
  ok(G.filter((x) => SKIN_R2_FIGURE.test(x.key)).every((x) => /#(C8C8C8|00B140)/.test(x.prompt)), "figures on a key colour");
  ok(G.every((x) => /-pieces$/.test(x.key) ? x.refs.length === 1 && x.refs[0] === `@output:sp-${x.key.slice(3, 8)}` : x.refs.length === 0), "only piece sheets draw on their own pilot knight");
  eq(`${RUNS.skinR2.amountCents}/${RUNS.skinR2.requests}`, "800/60", "EUR 8 cap");
  // The private list: never readable without the runner's decrypted copy; a committed plain list is impossible by design.
  const old = process.env[PRIVATE_JOBS_ENV];
  delete process.env[PRIVATE_JOBS_ENV];
  await rejects(Promise.resolve().then(() => loadJobs(".", undefined, { variant: "p8-r2-2" })), /private job list isn't on this runner/, "no private list: nothing loads");
  ok(!existsSync("lab/p8-r2/title-scenes.json"), "no plain title-scene list in the repository");
  ok(readFileSync("lab/p8-r2/title-scenes.json.age").subarray(0, 21).toString() === "age-encryption.org/v1", "the committed list is age-encrypted");
  const dir = out(), priv = join(dir, "private-jobs.json");
  const mk = (n, k, sk) => ({ key: `r2-ts-t${n}-${k}`, model: MODEL, size: "1024x1024", quality: "medium", background: "opaque", refs: [],
    prompt: `${sk === "fig" ? "An island. No people, no figures. Background: one flat, plain, even green colour (#00B140) everywhere, The whole figure stays inside the frame with a clear empty border on every side." : "A scene. No people, no figures, no animals."} ${SKIN_NO_TEXT} Original artwork, not a copy of any existing game.` });
  const T = [1, 2, 3, 4, 5, 6].flatMap((n) => [mk(n, "ar"), mk(n, "ap", "fig"), mk(n, "or")]);
  writeFileSync(priv, JSON.stringify({ jobs: T }));
  process.env[PRIVATE_JOBS_ENV] = priv;
  const pin = createHash("sha256").update(readFileSync(priv)).digest("hex");
  try {
    await rejects(Promise.resolve().then(() => loadJobs(".", undefined, { variant: "p8-r2-2" })), /isn't the reviewed one/, "a list other than the reviewed one is refused");
    eq(RUNS.skinR2.variants["p8-r2-2"].sha256.length, 64, "the reviewed list is pinned by its hash");
    eq(loadJobs(".", undefined, { variant: "p8-r2-2", privateSha256: pin }).length, 18, "the decrypted list loads");
    writeFileSync(priv, "{ Secret words that are not JSON");
    await rejects(Promise.resolve().then(() => loadJobs(".", undefined, { variant: "p8-r2-2", privateSha256: createHash("sha256").update(readFileSync(priv)).digest("hex") })),
      /^this run's private job list is unreadable; nothing was sent\. Tell Claude\.$/, "a broken list never quotes itself in the public log");
    writeFileSync(priv, JSON.stringify({ jobs: T }));
    for (const [why, bad] of [["a 19th", [...T, mk(1, "ar")]], ["18 with a duplicate", [...T.slice(1), mk(1, "or")]],
      ["an island with people", T.map((x, i) => i === 1 ? { ...x, prompt: x.prompt.replace("No people, no figures. ", "") } : x)], ["a ref", T.map((x, i) => i === 0 ? { ...x, refs: ["@output:sp-kn-t1"] } : x)],
      ["people allowed", T.map((x, i) => i === 0 ? { ...x, prompt: x.prompt.replace("No people, no figures, no animals.", "") } : x)],
      ["a figure without key", T.map((x, i) => i === 1 ? { ...x, prompt: x.prompt.replace("#00B140", "#FFFFFF") } : x)]]) {
      let threw = false; try { checkJobs(bad, "p8-r2-2"); } catch { threw = true; }
      ok(threw, "accepted " + why);
    }
    const raw = JSON.parse(readFileSync("lab/p8-r2/jobs-generic.json", "utf8")).jobs;
    for (const [why, bad] of [["pieces on the wrong knight", raw.map((x) => x.key === "r2-kn-t1-pieces" ? { ...x, refs: ["@output:sp-kn-t2"] } : x)],
      ["a thumbnail with a ref", raw.map((x) => x.key === "r2-ar-m-tv" ? { ...x, refs: ["@output:sp-ar-stage"] } : x)],
      ["square pieces", raw.map((x) => x.key === "r2-kn-t2-pieces" ? { ...x, size: "1024x1024" } : x)]]) {
      let threw = false; try { checkJobs(bad, "p8-r2-1"); } catch { threw = true; }
      ok(threw, "accepted " + why);
    }
    const { j, gw } = await labJournal();
    try {
      await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.skinPilot, source: "test", variant: "p8-r2-1" }), /D830 words/, "the pilot's words don't open round 2");
      await approveEnvelope(j.admin, { ownerWords: WORDS.skinR2, source: "test", variant: "p8-r2-2" });
      await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.skinR2, source: "again", variant: "p8-r2-1" }), /already written/, "one envelope for both parts");
      // Piece sheets without the pilot knights on the runner: skipped unsent.
      const f0 = fakeOpenAI();
      const r0 = await generate(gw, { jobs: G, variant: "p8-r2-1", apiKey: KEY, fetchImpl: f0, fx: FX, outDir: out(), env: LAB_ENV });
      eq(r0.filter((r) => r.status === "skipped").length, 2, "pieces skipped without the pilot knights");
      eq(r0.filter((r) => r.status === "settled").length, 8, "the rest made");
      const d = out(); writeFileSync(join(d, "sp-kn-t1.png"), PNG); writeFileSync(join(d, "sp-kn-t2.png"), PNG);
      const f1 = fakeOpenAI();
      const r1 = await generate(gw, { jobs: G, variant: "p8-r2-1", apiKey: KEY, fetchImpl: f1, fx: FX, outDir: d, env: LAB_ENV });
      eq(`${r1.filter((r) => r.status === "already_done").length}/${r1.filter((r) => r.status === "settled").length}`, "8/2", "nothing paid twice; pieces made with their knight");
      ok(f1.calls.length === 2 && f1.calls.every((c) => c.form && c.form.getAll("image[]").length === 1), "each piece sheet sent with one picture (which knight: checkJobs test above)");
      const r2 = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p8-r2-2", privateSha256: pin }), variant: "p8-r2-2", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: out(), env: LAB_ENV });
      eq(r2.filter((r) => r.status === "settled").length, 18, "title scenes share the envelope");
      const spent = (await j.admin.query("select coalesce(sum(m.spent_cents),0)::int s from fin.v_money m join fin.v_approval a on a.id = m.approval where 'lab_skin_r2' = any(a.categories)")).rows[0].s;
      ok(spent > 0 && spent <= 800, "round 2 stays within EUR 8: " + spent);
      ok(!VARIANT_NAMES.some((v) => /^p8-r2g/.test(v)) && Object.values(RUNS).filter((r) => r.decision.id === "D830").length === 1, "only the option the owner picked has an envelope");
    } finally { await j.close(); }
  } finally { if (old === undefined) delete process.env[PRIVATE_JOBS_ENV]; else process.env[PRIVATE_JOBS_ENV] = old; }
});

test("D511 all sticker cards: every app sticker exactly once over nine runs, one envelope of EUR 8 / 220, never another's", async () => {
  const sc = RUNS.stickerCards;
  eq(sc.amountCents, 800, "EUR 8"); eq(sc.requests, 220, "164 + 56 spare");
  const parts = VARIANT_NAMES.filter((v) => /^p5-12c-[1-9]$/.test(v));
  eq(parts.length, 9, "nine runs");
  const all = parts.flatMap((v) => loadJobs(".", undefined, { variant: v }));
  ok(parts.every((v) => loadJobs(".", undefined, { variant: v }).length <= 19), "at most 19 per run (log size)");
  eq(all.length, 164, "164 cards"); eq(new Set(all.map((x) => x.key)).size, 164, "unique keys");
  const files = ["so3", "ff9", "ffx"].flatMap((g) => ((d) => Array.isArray(d) ? d : d.stickers)(JSON.parse(readFileSync(`app/src/main/assets/stickers/${g}/stickers.json`, "utf8")))
    .filter((x) => x.file).map((x) => `app/src/main/assets/stickers/${g}/${x.file}`));
  eq(files.length, 164, "the app has 164 sticker pictures");
  eq(JSON.stringify(all.map((x) => x.refs[0]).sort()), JSON.stringify(files.sort()), "each app sticker exactly once");
  ok(all.every((x) => x.refs.length === 1 && x.size === "1024x1536" && x.model === MODEL && x.quality === "medium" && /no gore/.test(x.prompt)), "card plan");
  ok(all.every((x) => !PRIVATE.test(x.prompt)), "no private words");
  const raw = JSON.parse(readFileSync("lab/p5-12c/jobs-1.json", "utf8")).jobs;
  let threw = false; try { checkJobs(raw.map((x, i) => i ? x : { ...x, refs: ["app/src/main/assets/hero/body_a.webp"] }), "p5-12c-1"); } catch { threw = true; }
  ok(threw, "accepted a non-sticker reference");
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.stickerSample, source: "test", variant: "p5-12s" });
    const none = fakeOpenAI();
    const p1 = loadJobs(".", undefined, { variant: "p5-12c-1" });
    await rejects(generate(gw, { jobs: p1, variant: "p5-12c-1", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_sticker_cards/, "no D511 yet");
    eq(none.calls.length, 0, "D510 never pays for it");
    await approveEnvelope(j.admin, { ownerWords: WORDS.stickerCards, source: "test", variant: "p5-12c-1" });
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.stickerCards, source: "test", variant: "p5-12c-9" }), /never written again/, "one envelope for all nine runs");
    const r1 = await generate(gw, { jobs: p1, variant: "p5-12c-1", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: out(), env: LAB_ENV });
    eq(r1.filter((r) => r.status === "settled").length, 19, "part 1 settled");
    const p9 = loadJobs(".", undefined, { variant: "p5-12c-9" });
    const r9 = await generate(gw, { jobs: p9, variant: "p5-12c-9", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: out(), env: LAB_ENV });
    eq(r9.filter((r) => r.status === "settled").length, p9.length, "part 9 pays from the same envelope");
    const again = fakeOpenAI();
    const r1b = await generate(gw, { jobs: p1, variant: "p5-12c-1", apiKey: KEY, fetchImpl: again, fx: FX, outDir: out(), env: LAB_ENV });
    ok(r1b.every((r) => r.status === "already_done"), "not paid again"); eq(again.calls.length, 0, "nothing sent");
  } finally { await j.close(); }
});

test("D511: a refused card is held and the rest of its part still runs (cards don't depend on each other)", async () => {
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.stickerCards, source: "test", variant: "p5-12c-9" });
    const p9 = loadJobs(".", undefined, { variant: "p5-12c-9" });
    const f = fakeOpenAI([{ status: 400, code: "moderation_blocked" }]);
    const r = await generate(gw, { jobs: p9, variant: "p5-12c-9", apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV });
    ok(r[0].status !== "settled", "the first card was refused");
    eq(r.filter((x) => x.status === "settled").length, p9.length - 1, "every other card of the part settled");
    const again = fakeOpenAI();
    const r2 = await generate(gw, { jobs: p9, variant: "p5-12c-9", apiKey: KEY, fetchImpl: again, fx: FX, outDir: out(), env: LAB_ENV });
    eq(r2.filter((x) => x.status === "already_done").length, p9.length - 1, "settled cards never paid again");
    eq(again.calls.length, 0, "the held card waits for the reconcile; nothing else is sent");
    ok(r[0].status === "held" && r2[0].status === "refused", "the held card waits for the reconcile and never stops the others");
  } finally { await j.close(); }
});

test("D512 redo: the first 76 cards once more with their own scene, 56 from D511's spare and 20 from D512; never the old keys", async () => {
  const first = ["p5-12c-1", "p5-12c-2", "p5-12c-3", "p5-12c-4"].flatMap((v) => loadJobs(".", undefined, { variant: v }));
  const redo = ["p5-12c-r1", "p5-12c-r2", "p5-12c-r3", "p5-12c-r4"].flatMap((v) => loadJobs(".", undefined, { variant: v }));
  eq(JSON.stringify(redo.map((x) => x.key)), JSON.stringify(first.map((x) => x.key + "-r2")), "each of the first 76 once, new keys");
  eq(JSON.stringify(redo.map((x) => x.refs[0])), JSON.stringify(first.map((x) => x.refs[0])), "same sticker as its first card");
  eq(["p5-12c-r1", "p5-12c-r2", "p5-12c-r3"].reduce((n, v) => n + runOf(v).v.count, 0), RUNS.stickerCards.requests - 164, "D511's spare exactly");
  eq(runOf("p5-12c-r4").name, "stickerCardsRedo", "the last 20 pay from D512");
  let bad = false; try { checkJobs(JSON.parse(readFileSync("lab/p5-12c/jobs-1.json", "utf8")).jobs.map((x, i) => i ? x : { ...x, key: x.key + "-r2" }), "p5-12c-1"); } catch { bad = true; }
  ok(bad, "a first card can't carry a redo key");
  const later = ["p5-12c-5", "p5-12c-9"].flatMap((v) => loadJobs(".", undefined, { variant: v }));
  ok([...redo, ...later].every((x) => /^A premium fantasy trading card/.test(x.prompt) && /It is the figure from the reference picture/.test(x.prompt)), "own scene in every new card");
  ok([...redo, ...later].every((x) => !/nudity|mature|captive|flesh|little|young|girl|boy/i.test(x.prompt)), "no wording likely to be refused");
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.stickerCards, source: "test", variant: "p5-12c-1" });
    const none = fakeOpenAI();
    const r4 = loadJobs(".", undefined, { variant: "p5-12c-r4" });
    await rejects(generate(gw, { jobs: r4, variant: "p5-12c-r4", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_sticker_cards_redo/, "no D512 yet");
    eq(none.calls.length, 0, "D511 never pays for the last 20");
    await approveEnvelope(j.admin, { ownerWords: WORDS.stickerCardsRedo, source: "test", variant: "p5-12c-r4" });
    const f = fakeOpenAI();
    // The fake answer costs about 6 cents (more than twice a real card), so EUR 2 with its worst-case reservation
    // stops at the last card: the envelope holds, nothing is paid past it.
    const rr4 = await generate(gw, { jobs: r4, variant: "p5-12c-r4", apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV });
    ok(rr4.filter((r) => r.status === "settled").length >= 19, "the last 20 pay from D512");
    ok(rr4.filter((r) => r.status !== "settled").every((r) => r.status === "deferred" && /approval amount/.test(r.why)), "only the D512 amount ever stops one");
    const r1 = loadJobs(".", undefined, { variant: "p5-12c-r1" });
    eq((await generate(gw, { jobs: r1, variant: "p5-12c-r1", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: out(), env: LAB_ENV })).filter((r) => r.status === "settled").length, 19, "redo 1 from D511");
    const p1 = loadJobs(".", undefined, { variant: "p5-12c-1" });
    const again = fakeOpenAI();
    eq((await generate(gw, { jobs: p1, variant: "p5-12c-1", apiKey: KEY, fetchImpl: again, fx: FX, outDir: out(), env: LAB_ENV })).filter((r) => r.status === "settled").length, 19, "first cards are their own jobs");
  } finally { await j.close(); }
});

test("D538 media card test set: 30 cards in story order, no picture shown, one envelope of EUR 2 / 40, never another's", async () => {
  const mc = RUNS.mediaCards;
  eq(mc.amountCents, 200, "EUR 2"); eq(mc.requests, 40, "30 + 10 spare");
  const all = ["p5-12m-1", "p5-12m-2"].flatMap((v) => loadJobs(".", undefined, { variant: v }));
  eq(all.length, 30, "30 cards"); eq(new Set(all.map((x) => x.key)).size, 30, "unique keys");
  for (const s of [0, 20, 40, 60, 80, 100]) eq(all.filter((x) => x.step === s).length, 5, "5 cards at " + s + " %");
  ok(all.every((x, i) => i === 0 || x.step >= all[i - 1].step), "story order (D537)");
  const tier = (x) => /the word ([A-Z ]+?) in small/.exec(x.prompt)[1];
  ok(all.filter((x) => ["LEGENDARY", "DEITY"].includes(tier(x))).every((x) => x.step >= 60), "Legendary and Deity only from 60 %");
  ok(all.every((x) => x.refs.length === 0 && x.size === "1024x1536" && x.model === MODEL && x.quality === "medium" && /no gore/.test(x.prompt) && /^A premium fantasy trading card/.test(x.prompt)), "card plan");
  ok(all.every((x) => !PRIVATE.test(x.prompt)), "no private words");
  ok(all.every((x) => !/nudity|mature|captive|flesh|little|young|girl|boy/i.test(x.prompt)), "no wording likely to be refused");
  const raw = JSON.parse(readFileSync("lab/p5-12m/jobs-1.json", "utf8")).jobs;
  for (const [why, bad] of [["a picture", { refs: ["app/src/main/assets/stickers/ff9/vivi.webp"] }], ["a step", { step: 50 }], ["a square", { size: "1024x1024" }], ["a sticker key", { key: "k-ff9-vivi" }]]) {
    let threw = false; try { checkJobs(raw.map((x, i) => i ? x : { ...x, ...bad }), "p5-12m-1"); } catch { threw = true; }
    ok(threw, "accepted " + why);
  }
  // D545 review F1: both D538 parts are retired after run #46; nothing is ever sent for them again.
  const none = fakeOpenAI();
  for (const v of ["p5-12m-1", "p5-12m-2"]) {
    ok(!/[ ,]p5-12[mn]-/.test(readFileSync(".github/workflows/lab.yml", "utf8").split("options: [main")[1].split("]")[0]), "not offered in the workflow");
    await rejects(generate(null, { jobs: loadJobs(".", undefined, { variant: v }), variant: v, apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /retired; nothing was sent/, v + " retired");
  }
  eq(none.calls.length, 0, "nothing sent");
});

test("D545 more: the rest of the media set from a fresh EUR 3 envelope; refused keys never again, D538 never pays", async () => {
  const mm = RUNS.mediaCardsMore;
  eq(mm.amountCents, 300, "EUR 3"); eq(mm.category, "lab_media_cards_more", "own category");
  const first = loadJobs(".", undefined, { variant: "p5-12m-1" });
  const more = loadJobs(".", undefined, { variant: "p5-12n-1" });
  const settled = ["k-ff7-cloud-strife", "k-ff7-barret-wallace", "k-ff7-aerith-gainsborough", "k-ff7-red-xiii"];
  const refused = ["k-ff7-tifa-lockhart", "k-ff7-reno", "k-ff7-guard-scorpion"];
  eq(more.length, 11, "8 deferred + 3 reworded");
  ok(more.every((x) => !settled.includes(x.key) && !refused.includes(x.key)), "never a painted or refused key");
  ok(refused.every((k) => more.some((x) => x.key === k + "-r2" && x.prompt !== first.find((f) => f.key === k).prompt)), "refused cards reworded under -r2");
  const plain = more.filter((x) => !x.key.endsWith("-r2"));
  ok(plain.every((x, i) => i === 0 || x.step >= plain[i - 1].step), "story order");
  ok(more.slice(8).every((x) => x.key.endsWith("-r2")), "reworded cards last: a repeat refusal never pushes out a card never tried");
  const p2keys = loadJobs(".", undefined, { variant: "p5-12n-2" }).map((x) => x.key);
  ok(more.every((x) => !p2keys.includes(x.key)), "part 1 and part 2 never overlap");
  ok(!first.some((f) => p2keys.includes(f.key)), "part 2 holds no D538 part-1 card");
  let off = false; try { checkJobs(JSON.parse(readFileSync("lab/p5-12m/more-1.json", "utf8")).jobs.map((x, i) => i ? x : { ...x, key: "k-ff7-cloud-strife" }), "p5-12n-1"); } catch { off = true; }
  ok(off, "a painted key is refused at run time");
  ok(more.every((x) => x.refs.length === 0 && !PRIVATE.test(x.prompt) && !/nudity|mature|captive|flesh|little|young|girl|boy|charging|falling|laser/i.test(x.prompt)), "gentle, no picture");
  eq(runOf("p5-12n-2").v.file, runOf("p5-12m-2").v.file, "part 2 is the same cards");
  let bad = false; try { checkJobs(JSON.parse(readFileSync("lab/p5-12m/jobs-1.json", "utf8")).jobs.map((x, i) => i ? x : { ...x, key: x.key + "-r2" }), "p5-12m-1"); } catch { bad = true; }
  ok(bad, "a D538 card can't carry a retry key");
  // D546: both D545 parts are retired after runs #53/#54; nothing is ever sent for them again.
  const none = fakeOpenAI();
  for (const v of ["p5-12n-1", "p5-12n-2"])
    await rejects(generate(null, { jobs: loadJobs(".", undefined, { variant: v }), variant: v, apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /retired; nothing was sent/, v + " retired");
  eq(none.calls.length, 0, "nothing sent");
});

test("D546 last: the 9 never-tried cards from a fresh EUR 2 envelope; nothing painted, refused or retired again", async () => {
  const ml = RUNS.mediaCardsLast;
  eq(ml.amountCents, 200, "EUR 2"); eq(ml.category, "lab_media_cards_last", "own category");
  const last = loadJobs(".", undefined, { variant: "p5-12o-1" });
  const p2 = loadJobs(".", undefined, { variant: "p5-12n-2" });
  const painted = ["k-ff7-tseng", "k-ff7-elena", "k-ff7-zack-fair", "k-ff7-sephiroth", "k-ff7-scarlet"], held = ["k-ff7-jenova"];
  eq(last.length, 9, "9 cards");
  ok(last.every((x) => p2.some((y) => y.key === x.key && y.step === x.step) && !painted.includes(x.key) && !held.includes(x.key)), "only part 2's never-tried cards");
  eq(new Set([...last.map((x) => x.key), ...painted, ...held]).size, 15, "with the painted and held ones: all of part 2");
  ok(last.every((x) => !/Final Fantasy/.test(x.prompt) && /^A premium fantasy trading card/.test(x.prompt) && x.refs.length === 0 && !PRIVATE.test(x.prompt)), "no franchise phrase (fewer refusals), no picture, no private words");
  ok(last.every((x) => !/nudity|mature|captive|flesh|little|young|girl|boy|charging|falling|laser|monstrous|alien/i.test(x.prompt)), "gentle wording (fewer refusals)");
  eq(last[last.length - 1].key, "k-ff7-bizarro-sephiroth", "the most refusal-prone card last");
  ok(!/[ ,]p5-12[mno]-/.test(readFileSync(".github/workflows/lab.yml", "utf8").split("options: [main")[1].split("]")[0]), "D546's part is no longer offered (run #56 painted 9 of 9)");
  let off = false; try { checkJobs(JSON.parse(readFileSync("lab/p5-12m/last-1.json", "utf8")).jobs.map((x, i) => i ? x : { ...x, key: "k-ff7-sephiroth" }), "p5-12o-1"); } catch { off = true; }
  ok(off, "a painted key is refused at run time");
  ok(RUNS.mediaCardsLast.variants["p5-12o-1"].retired, "retired after run #56");
  await rejects(generate(null, { jobs: last, variant: "p5-12o-1", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: out(), env: LAB_ENV }), /is retired; nothing was sent/, "never sent again");
});

test("D548/D549 fix: repaint exactly the 4 web-checked cards with their new tier, from a fresh EUR 1 envelope", async () => {
  const mf = RUNS.mediaCardsFix;
  eq(mf.amountCents, 100, "EUR 1"); eq(mf.category, "lab_media_cards_fix", "own category"); eq(mf.decision.id, "D549", "D549");
  const fix = loadJobs(".", undefined, { variant: "p5-12p-1" });
  const tier = { "k-ff7-ultima-weapon-r2": "EPIC", "k-ff7-emerald-weapon-r2": "DEITY", "k-ff7-ruby-weapon-r2": "DEITY", "k-ff7-bizarro-sephiroth-r2": "LEGENDARY" };
  eq(fix.length, 4, "4 cards");
  const old = loadJobs(".", undefined, { variant: "p5-12o-1" });
  for (const x of fix) {
    ok(tier[x.key] && new RegExp(`the word ${tier[x.key]} in small capital letters`).test(x.prompt), x.key + " gets its web-checked tier");
    const was = old.find((y) => y.key + "-r2" === x.key);
    ok(was && was.step === x.step, x.key + " same card, same unlock step");
    eq(x.prompt.split("Inside the frame")[1], was.prompt.split("Inside the frame")[1], x.key + " same scene");
    ok(!/Final Fantasy/.test(x.prompt) && x.refs.length === 0 && !PRIVATE.test(x.prompt), x.key + " no franchise phrase, no picture, no private words");
    ok(!/nudity|mature|captive|flesh|little|young|girl|boy|charging|falling|laser|monstrous|alien/i.test(x.prompt), x.key + " gentle wording");
  }
  const lab = readFileSync(".github/workflows/lab.yml", "utf8").split("options: [main")[1].split("]")[0];
  ok(/p5-12p-1/.test(lab) && !/[ ,]p5-12[mno]-/.test(lab), "only the fix part is offered");
  let off = false; try { checkJobs(JSON.parse(readFileSync("lab/p5-12m/fix-1.json", "utf8")).jobs.map((x, i) => i ? x : { ...x, key: "k-ff7-ultima-weapon" }), "p5-12p-1"); } catch { off = true; }
  ok(off, "an already painted key is refused at run time");
  const { j, gw } = await labJournal();
  try {
    await approveEnvelope(j.admin, { ownerWords: WORDS.mediaCardsLast, source: "test", variant: "p5-12o-1" });
    const none = fakeOpenAI();
    await rejects(generate(gw, { jobs: fix, variant: "p5-12p-1", apiKey: KEY, fetchImpl: none, fx: FX, outDir: out(), env: LAB_ENV }), /exactly one live lab_media_cards_fix/, "no D549 yet");
    eq(none.calls.length, 0, "D546 never pays for it");
    await approveEnvelope(j.admin, { ownerWords: WORDS.mediaCardsFix, source: "test", variant: "p5-12p-1" });
    await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.mediaCardsFix, source: "test", variant: "p5-12p-1" }), /never written again/, "once ever");
    const f = fakeOpenAI();
    const r = await generate(gw, { jobs: fix, variant: "p5-12p-1", apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV });
    eq(r.filter((x) => x.status === "settled").length, 4, "EUR 1 fits all 4 when none is refused (worst-case hold included)");
    eq(f.calls.length, 4, "one call per card"); ok(f.calls.every((c) => /generations$/.test(c.url)), "generations route");
    const again = fakeOpenAI();
    const r2 = await generate(gw, { jobs: fix, variant: "p5-12p-1", apiKey: KEY, fetchImpl: again, fx: FX, outDir: out(), env: LAB_ENV });
    eq(r2.filter((x) => x.status === "already_done").length, 4, "never paid twice"); eq(again.calls.length, 0, "nothing re-sent");
  } finally { await j.close(); }
  const k = await labJournal();
  try {
    await approveEnvelope(k.j.admin, { ownerWords: WORDS.mediaCardsFix, source: "test", variant: "p5-12p-1" });
    const f = fakeOpenAI([{ status: 200 }, { status: 200 }, { status: 200 }, { status: 400, code: "moderation_blocked" }]);
    const r = await generate(k.gw, { jobs: fix, variant: "p5-12p-1", apiKey: KEY, fetchImpl: f, fx: FX, outDir: out(), env: LAB_ENV });
    eq(r.filter((x) => x.status === "settled").length, 3, "a refusal on the last card (Bizarro) still leaves the other 3 painted");
    eq(f.calls.length, 4, "one call per card, the refused one is not retried");
  } finally { await k.j.close(); }
});


test("D860 media banners: 15 from a private list only; wide full scenes, invented characters, no refs; EUR 3, own envelope", async () => {
  eq(`${RUNS.mediaPano.amountCents}/${RUNS.mediaPano.requests}`, "300/30", "EUR 3 cap");
  eq(RUNS.mediaPano.variants["p8-mp-1"].sha256.length, 64, "the reviewed list is pinned by its hash");
  ok(!existsSync("lab/p8-mp/media-panos.json"), "no plain list in the repository");
  ok(readFileSync("lab/p8-mp/media-panos.json.age").subarray(0, 21).toString() === "age-encryption.org/v1", "the committed list is age-encrypted");
  const old = process.env[PRIVATE_JOBS_ENV];
  delete process.env[PRIVATE_JOBS_ENV];
  await rejects(Promise.resolve().then(() => loadJobs(".", undefined, { variant: "p8-mp-1" })), /private job list isn't on this runner/, "no private list: nothing loads");
  const dir = out(), priv = join(dir, "private-jobs.json");
  const mk = (t, k) => ({ key: `mp-t${t}-${k}`, model: MODEL, size: "1536x1024", quality: "medium", background: "opaque", refs: [],
    prompt: `Wide media banner, a character on the left. ${SKIN_NO_TEXT} Original artwork, not a copy of any existing game. An invented character, never a likeness of a real person, actor or celebrity.` });
  const T = [1, 3, 4, 5, 6].flatMap((t) => ["ar", "ap", "or"].map((k) => mk(t, k)));
  writeFileSync(priv, JSON.stringify({ jobs: T }));
  process.env[PRIVATE_JOBS_ENV] = priv;
  const pin = createHash("sha256").update(readFileSync(priv)).digest("hex");
  try {
    await rejects(Promise.resolve().then(() => loadJobs(".", undefined, { variant: "p8-mp-1" })), /isn't the reviewed one/, "a list other than the reviewed one is refused");
    eq(loadJobs(".", undefined, { variant: "p8-mp-1", privateSha256: pin }).length, 15, "the decrypted list loads");
    for (const [why, bad] of [["a 16th", [...T, mk(1, "ar")]], ["the slot with an official banner", T.map((x, i) => i === 0 ? { ...x, key: "mp-t2-ar" } : x)],
      ["square", T.map((x, i) => i === 0 ? { ...x, size: "1024x1024" } : x)], ["a ref", T.map((x, i) => i === 0 ? { ...x, refs: ["@output:mp-t1-ap"] } : x)],
      ["a real person allowed", T.map((x, i) => i === 0 ? { ...x, prompt: x.prompt.replace(" An invented character, never a likeness of a real person, actor or celebrity.", "") } : x)],
      ["lettering allowed", T.map((x, i) => i === 0 ? { ...x, prompt: x.prompt.replace(SKIN_NO_TEXT, "") } : x)],
      ["a key colour", T.map((x, i) => i === 0 ? { ...x, prompt: "Background: one flat, plain, even green colour (#00B140) everywhere. " + x.prompt } : x)]]) {
      let threw = false; try { checkJobs(bad, "p8-mp-1"); } catch { threw = true; }
      ok(threw, "accepted " + why);
    }
    const { j, gw } = await labJournal();
    try {
      await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.skinR2, source: "test", variant: "p8-mp-1" }), /D860 words/, "round 2's words don't open the banners");
      await approveEnvelope(j.admin, { ownerWords: WORDS.mediaPano, source: "test", variant: "p8-mp-1" });
      await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.mediaPano, source: "again", variant: "p8-mp-1" }), /already written/, "written once ever");
      const jobs = loadJobs(".", undefined, { variant: "p8-mp-1", privateSha256: pin });
      const d = out();
      const r = await generate(gw, { jobs, variant: "p8-mp-1", apiKey: KEY, fetchImpl: fakeOpenAI(), fx: FX, outDir: d, env: LAB_ENV });
      eq(r.filter((x) => x.status === "settled").length, 15, "15 banners made");
      const f2 = fakeOpenAI();
      const r2 = await generate(gw, { jobs, variant: "p8-mp-1", apiKey: KEY, fetchImpl: f2, fx: FX, outDir: d, env: LAB_ENV });
      eq(`${r2.filter((x) => x.status === "already_done").length}/${f2.calls.length}`, "15/0", "nothing paid twice");
      const spent = (await j.admin.query("select coalesce(sum(m.spent_cents),0)::int s from fin.v_money m join fin.v_approval a on a.id = m.approval where 'lab_media_pano' = any(a.categories)")).rows[0].s;
      ok(spent > 0 && spent <= 300, "the banners stay within EUR 3: " + spent);
    } finally { await j.close(); }
  } finally { if (old === undefined) delete process.env[PRIVATE_JOBS_ENV]; else process.env[PRIVATE_JOBS_ENV] = old; }
});

test("D861 hero media cards: 3 private variants (one per hero choice), pinned reference, no panels, EUR 10 / 80, one envelope", async () => {
  eq(`${RUNS.mediaHero.amountCents}/${RUNS.mediaHero.requests}`, "1000/80", "EUR 10 cap");
  for (const x of ["a", "b", "c"]) {
    ok(readFileSync(`lab/p8-mh/jobs-${x}.json.age`).subarray(0, 21).toString() === "age-encryption.org/v1", "list " + x + " is age-encrypted");
    ok(!existsSync(`lab/p8-mh/jobs-${x}.json`), "no plain list " + x);
  }
  for (const x of ["a", "b"]) ok(readFileSync(`lab/p8-mh/ref-${x}.png.age`).subarray(0, 21).toString() === "age-encryption.org/v1", "reference " + x + " is age-encrypted");
  ok(!RUNS.mediaHero.variants["p8-mh-c"].refFile, "the title's own lead needs no reference");
  const old = process.env[PRIVATE_JOBS_ENV];
  const dir = out(), priv = join(dir, "private-jobs.json");
  const mk = (p, t, k, ref) => ({ key: `mh${p}-t${t}-${k}`, model: MODEL, size: "1536x1024", quality: "medium", background: "opaque", refs: ref ? ["@output:" + MEDIA_HERO_REF] : [],
    prompt: `A wide banner. One continuous scene from edge to edge: no panels, no boxes, no rectangles. ${SKIN_NO_TEXT} Original artwork, not a copy of any existing game. Never a likeness of a real person, actor or celebrity.` });
  const T = (p, ref) => [1, 2, 3, 4, 5, 6].flatMap((t) => ["ar", "ap", "or"].map((k) => mk(p, t, k, ref)));
  try {
    for (const [why, bad, v] of [["a 19th", [...T("a", 1), mk("a", 1, "ar", 1)], "p8-mh-a"], ["b keys in a", T("b", 1), "p8-mh-a"], ["a without its reference", T("a", 0), "p8-mh-a"],
      ["c with a reference", T("c", 1), "p8-mh-c"], ["panels allowed", T("a", 1).map((x, i) => i === 0 ? { ...x, prompt: x.prompt.replace("no panels", "panels ok") } : x), "p8-mh-a"],
      ["a real person allowed", T("b", 1).map((x, i) => i === 0 ? { ...x, prompt: x.prompt.replace("Never a likeness of a real person", "") } : x), "p8-mh-b"],
      ["square", T("c", 0).map((x, i) => i === 0 ? { ...x, size: "1024x1024" } : x), "p8-mh-c"]]) {
      let threw = false; try { checkJobs(bad, v); } catch { threw = true; }
      ok(threw, "accepted " + why);
    }
    checkJobs(T("a", 1), "p8-mh-a"); checkJobs(T("c", 0), "p8-mh-c");
    writeFileSync(priv, JSON.stringify({ jobs: T("a", 1) }));
    process.env[PRIVATE_JOBS_ENV] = priv;
    const pin = createHash("sha256").update(readFileSync(priv)).digest("hex");
    await rejects(Promise.resolve().then(() => loadJobs(".", undefined, { variant: "p8-mh-a" })), /isn't the reviewed one/, "a list other than the reviewed one is refused");
    const jobs = loadJobs(".", undefined, { variant: "p8-mh-a", privateSha256: pin });
    const { j, gw } = await labJournal();
    try {
      await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.skinR2, source: "test", variant: "p8-mh-a" }), /D861 words/, "other words don't open it");
      await approveEnvelope(j.admin, { ownerWords: WORDS.mediaHero, source: "test", variant: "p8-mh-b" });
      await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.mediaHero, source: "again", variant: "p8-mh-a" }), /already written/, "one envelope for all three");
      const d0 = out(), f0 = fakeOpenAI();
      await rejects(generate(gw, { jobs, variant: "p8-mh-a", apiKey: KEY, fetchImpl: f0, fx: FX, outDir: d0, env: LAB_ENV }), /hero reference isn't on this runner/, "no reference: nothing sent");
      writeFileSync(join(d0, MEDIA_HERO_REF + ".png"), PNG);
      await rejects(generate(gw, { jobs, variant: "p8-mh-a", apiKey: KEY, fetchImpl: f0, fx: FX, outDir: d0, env: LAB_ENV }), /isn't the pinned one/, "another picture: nothing sent");
      eq(f0.calls.length, 0, "nothing sent");
      eq(cacheOut(d0, out(), KEY), 0, "the hero reference is never sealed into the cache");
      // With the pinned picture (test: patch the pin to the fake's hash through a copy of the run entry is not possible: frozen), so prove the send path on variant c.
      const C = T("c", 0);
      writeFileSync(priv, JSON.stringify({ jobs: C }));
      const pinC = createHash("sha256").update(readFileSync(priv)).digest("hex");
      const f1 = fakeOpenAI();
      const r = await generate(gw, { jobs: loadJobs(".", undefined, { variant: "p8-mh-c", privateSha256: pinC }), variant: "p8-mh-c", apiKey: KEY, fetchImpl: f1, fx: FX, outDir: out(), env: LAB_ENV });
      eq(r.filter((x) => x.status === "settled").length, 18, "18 cards made");
      const spent = (await j.admin.query("select coalesce(sum(m.spent_cents),0)::int s from fin.v_money m join fin.v_approval a on a.id = m.approval where 'lab_media_hero' = any(a.categories)")).rows[0].s;
      ok(spent > 0 && spent <= 1000, "within EUR 10: " + spent);
    } finally { await j.close(); }
  } finally { if (old === undefined) delete process.env[PRIVATE_JOBS_ENV]; else process.env[PRIVATE_JOBS_ENV] = old; }
});

test("D900 body guides: 12 pictures from a private list that carries its own pinned input pictures; transparent; a refused one doesn't stop the rest; EUR 2, one envelope", async () => {
  const V = "p8-bg-1", { run: r0, v } = runOf(V);
  eq(`${r0.amountCents}/${r0.requests}/${v.count}`, "200/12/12", "EUR 2, 12 pictures");
  ok(readFileSync("lab/p8-bg/jobs.json.age").subarray(0, 21).toString() === "age-encryption.org/v1", "the list is age-encrypted");
  eq(readdirSync("lab/p8-bg").join(), "jobs.json.age", "nothing readable next to it");
  const yml = readFileSync(".github/workflows/lab.yml", "utf8");
  ok(/!startsWith\(inputs\.variant, 'p8-bg'\)/.test(yml.split("actions/upload-artifact@").at(-1)), "never a plain artifact");
  ok(yml.includes('"$OUT"/bg-*.png') && !yml.includes("bgr-"), "only the results reach the (encrypted) log, never the input pictures");
  // The wiring around the code: decrypt the right list, bring the inputs, keep and print the results.
  const step = (name) => yml.split(/\n      - /).find((x) => x.includes(name)) ?? "";
  ok(/if: .*inputs\.variant == 'p8-bg-1'/.test(step("private job list (decrypted on this runner only)")) && yml.includes(`p8-bg-1) LIST=${v.privateFile};;`), "the runner decrypts this run's own list");
  for (const s of ["earlier pictures (encrypted cache)", "save the cache\n        if: always() && (startsWith(inputs.variant, 'p5-07b')", "encrypted to Claude's lab viewing key"])
    ok(/if: .*startsWith\(inputs\.variant, 'p8-bg'\)/.test(step(s)), "this run is part of: " + s.split("\n")[0]);
  ok(/writeEmbeddedRefs\(outDir, \{ variant: pv \}\);[\s\S]*await paid\.generate\(/.test(readFileSync("finance/run.mjs", "utf8")), "the runner puts the input pictures down before the run");
  ok(v.independent === true && v.embedded === true, "independent pictures, own inputs");
  const h = (b) => createHash("sha256").update(b).digest("hex");
  const pic = Object.fromEntries([...["pet", "boss", "parts"].flatMap((k) => ["clay", "ink", "flat"].map((l) => `bgr-${k}-${l}`)), "bgr-style-a", "bgr-style-b"].map((n) => [n, Buffer.concat([PNG, randomBytes(8)])]));
  const mk = (kind, look) => {
    const refs = [`bgr-${kind}-${look === "stranger" ? "clay" : look}`, (kind === "pet") !== (look === "stranger") ? "bgr-style-a" : "bgr-style-b"];
    return { key: `bg-${kind}-${look}`, model: MODEL, size: kind === "pet" ? "1536x1024" : "1024x1024", quality: "medium", background: "transparent", refs: refs.map((x) => "@output:" + x), refSha256: refs.map((x) => h(pic[x])),
      prompt: "The first image is an exact placement template only. A test creature. no text, no letters, no numbers, no logos, no watermark, no frame. An original creature, not a copy of any existing character." };
  };
  const T = () => ["clay", "ink", "flat", "stranger"].flatMap((l) => ["pet", "boss", "parts"].map((k) => mk(k, l)));
  const first = (o) => T().map((x, i) => (i === 0 ? { ...x, ...o(x) } : x));
  checkJobs(T(), V);
  for (const [why, bad] of [["a 13th", [...T(), mk("pet", "clay")]], ["11", T().slice(1)], ["a key outside the run", first(() => ({ key: "bg-hero-clay" }))], ["opaque", first(() => ({ background: "opaque" }))], ["no background", first(() => ({ background: undefined }))],
    ["high quality", first(() => ({ quality: "high" }))], ["another model", first(() => ({ model: "gpt-image-2.6-sunburst" }))], ["another size", first(() => ({ size: "1024x1024" }))],
    ["style card first", first((x) => ({ refs: [...x.refs].reverse() }))], ["another body's guide", first((x) => ({ refs: ["@output:bgr-boss-clay", x.refs[1]] }))], ["the other style card", first((x) => ({ refs: [x.refs[0], "@output:bgr-style-b"] }))],
    ["only the guide", first((x) => ({ refs: x.refs.slice(0, 1) }))], ["an unpinned picture", first((x) => ({ refSha256: x.refSha256.slice(0, 1) }))], ["lettering allowed", first((x) => ({ prompt: x.prompt.replace("no text, ", "") }))],
    ["not original", first((x) => ({ prompt: x.prompt.replace("An original creature, ", "") }))], ["a long recipe", first((x) => ({ prompt: x.prompt.replace("A test", "A" + "a".repeat(1500) + " test") }))]]) {
    let threw = false; try { checkJobs(bad, V); } catch { threw = true; }
    ok(threw, "accepted " + why);
  }
  const old = process.env[PRIVATE_JOBS_ENV];
  try {
    delete process.env[PRIVATE_JOBS_ENV];
    await rejects(Promise.resolve().then(() => writeEmbeddedRefs(out(), { variant: V })), /private job list isn't on this runner/, "no private list: nothing written");
    eq(writeEmbeddedRefs(out(), { variant: "p8-mh-a" }), 0, "other runs carry no pictures");
    const priv = join(out(), "private-jobs.json");
    const put = (o) => { writeFileSync(priv, JSON.stringify(o)); return h(readFileSync(priv)); };
    process.env[PRIVATE_JOBS_ENV] = priv;
    const images = Object.fromEntries(Object.entries(pic).map(([n, b]) => [n, b.toString("base64")]));
    const evil = put({ jobs: T(), images: { ...images, "../x": "AAAA" } });
    await rejects(Promise.resolve().then(() => writeEmbeddedRefs(out(), { variant: V, privateSha256: evil })), /wrong name/, "a picture can't be written anywhere else");
    const pin = put({ jobs: T(), images });
    await rejects(Promise.resolve().then(() => writeEmbeddedRefs(out(), { variant: V })), /isn't the reviewed one/, "another list writes nothing");
    await rejects(Promise.resolve().then(() => loadJobs(".", undefined, { variant: V })), /isn't the reviewed one/, "another list loads nothing");
    const jobs = loadJobs(".", undefined, { variant: V, privateSha256: pin });
    const { j, gw } = await labJournal();
    const go = (f, dir) => generate(gw, { jobs, variant: V, apiKey: KEY, fetchImpl: f, fx: FX, outDir: dir, env: LAB_ENV });
    try {
      await rejects(approveEnvelope(j.admin, { ownerWords: WORDS.mediaHero, source: "test", variant: V }), /D900 words/, "other words don't open it");
      await approveEnvelope(j.admin, { ownerWords: WORDS.bodyGuide, source: "test", variant: V });
      const d = out(), f0 = fakeOpenAI();
      await rejects(go(f0, d), /an input picture isn't on this runner/, "no input pictures: nothing sent");
      eq(writeEmbeddedRefs(d, { variant: V, privateSha256: pin }), 11, "11 input pictures on the runner");
      writeFileSync(join(d, "bgr-style-b.png"), PNG);
      await rejects(go(f0, d), /isn't the pinned one/, "a changed input picture: nothing sent");
      eq(f0.calls.length, 0, "nothing sent yet");
      writeEmbeddedRefs(d, { variant: V, privateSha256: pin });
      eq(cacheOut(d, out(), KEY), 0, "input pictures are never sealed into the cache");
      // The 2nd picture is refused: the other 11 are still made; a re-run sends nothing (the miss stays held until it is reconciled).
      const f1 = fakeOpenAI([{ status: 200 }, { status: 400 }]);
      const r1 = await go(f1, d);
      eq(`${r1.filter((x) => x.status === "settled").length}/${r1.length}/${f1.calls.length}`, "11/12/12", "a refused picture doesn't stop the others");
      const c = f1.calls[0];
      ok(c.url.endsWith("/v1/images/edits") && sent(c, "background") === "transparent" && sent(c, "output_format") === "png" && sent(c, "model") === MODEL && sent(c, "quality") === "medium", "transparent PNG through the edit route");
      const got = c.form.getAll("image[]");
      eq((await Promise.all(got.map(async (x) => h(Buffer.from(await x.arrayBuffer()))))).join(), jobs[0].refSha256.join(), "the guide first, the style card second, byte for byte");
      eq(cacheOut(d, out(), KEY), 11, "the 11 results are cached");
      const f2 = fakeOpenAI();
      const r2 = await go(f2, d);
      eq(`${r2.filter((x) => x.status === "already_done").length}/${f2.calls.length}`, "11/0", "nothing paid twice, and a held miss isn't sent again");
      const spent = (await j.admin.query("select coalesce(sum(m.spent_cents),0)::int s from fin.v_money m join fin.v_approval a on a.id = m.approval where 'lab_body_guide' = any(a.categories)")).rows[0].s;
      ok(spent > 0 && spent <= 200, "within EUR 2: " + spent);
    } finally { await j.close(); }
    const two = await labJournal();
    try {
      await approveEnvelope(two.j.admin, { ownerWords: WORDS.bodyGuide, source: "test", variant: V });
      const d = out(); writeEmbeddedRefs(d, { variant: V, privateSha256: pin });
      const f = fakeOpenAI(Array.from({ length: 12 }, () => ({ status: 400, code: "invalid_request" })));
      const r = await generate(two.gw, { jobs, variant: V, apiKey: KEY, fetchImpl: f, fx: FX, outDir: d, env: LAB_ENV });
      eq(`${f.calls.length}/${r.length}`, `${MAX_MISSES}/${MAX_MISSES}`, "everything refused: stopped after 3, not 12");
    } finally { await two.j.close(); }
  } finally { if (old === undefined) delete process.env[PRIVATE_JOBS_ENV]; else process.env[PRIVATE_JOBS_ENV] = old; }
});

await run("p5-paid");

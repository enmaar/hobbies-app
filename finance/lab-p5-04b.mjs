// P5-04b (D196 = owner card 2026-12-15 13:18 UTC "A: up to EUR 5, 24 pictures"; design P5-04 §3.5 route A, D192):
// the paid pictures of the universal hero, through the same journal, gateway and adapter as P4-10 and P5-08p, in its
// own category and envelope (so no other approval can pay for it and it can never pay for another run).
// Rounds: up to 3 candidate rounds of 4 full-body looks (c1, c2, c3) and up to 2 sheet rounds of 6 pictures (s1, s2):
// 3 x 4 + 2 x 6 = 24 requests at most. A sheet round draws on the candidate the owner picked (run input `hero_pick`),
// which the candidate runs keep only in an encrypted workflow cache (pictures never public, D194).
// Words: generic, from the app's own public Monk art (D193 "words + app art only"); no personality, relationship, owner
// name or hobby ever leaves (D194, hobbies-privacy-guard).
import { readFileSync, writeFileSync, mkdirSync, existsSync, readdirSync } from "node:fs";
import { createHash, createCipheriv, createDecipheriv, randomBytes } from "node:crypto";
import { join } from "node:path";
import { Gateway } from "./gateway.mjs";
import { openaiProvider, dims, OPENAI_PROVIDER_ACCOUNT, QUOTE_VERSION, QUOTE_DATE, safeName, promptFits } from "./openai-provider.mjs";

export const CATEGORY = "lab_hero";
export const MODEL = "gpt-image-2.5-flare";
/** D196: at most EUR 5 for 24 pictures, at most 2 tries each; worst case per request as in P4-10 (60 cents). */
export const ENVELOPE = Object.freeze({ model: MODEL, requests: 24, maxRequestCents: 60, amountCents: 500 });
export const MAX_ATTEMPTS = 2;
export const VALID_DAYS = 14;
export const SIZES = ["1024x1024", "1024x1536", "1536x1024"];
/** The app's own hero art (public in this repository) that a job may show the model (D193). */
export const ART_DIR = "app/src/main/assets/hero/";
export const VARIANTS = Object.freeze({
  c1: { file: "lab/p5-04b/jobs-c1.json", count: 4, key: /^hero-c[1-4]-r1$/ },
  c2: { file: "lab/p5-04b/jobs-c2.json", count: 4, key: /^hero-c[1-4]-r2$/ },
  c3: { file: "lab/p5-04b/jobs-c3.json", count: 4, key: /^hero-c[1-4]-r3$/ },
  s1: { file: "lab/p5-04b/jobs-s1.json", count: 6, key: /^hero-s-(portrait|front|side|back|scene|pieces)-r1$/ },
  s2: { file: "lab/p5-04b/jobs-s2.json", count: 6, key: /^hero-s-(portrait|front|side|back|scene|pieces)-r2$/ },
});
export const PICK = /^c[1-4]-r[1-3]$/;
const pick = (v) => { const x = VARIANTS[v]; if (!x) throw new Error("unknown hero variant"); return x; };
export const isSheet = (v) => v.startsWith("s");

/** The jobs of one round, checked; for a sheet round "@pick" becomes the owner's picked candidate. */
export function loadJobs(repoRoot = ".", file, { variant, heroPick } = {}) {
  const v = pick(variant);
  const jobs = JSON.parse(readFileSync(join(repoRoot, file ?? v.file), "utf8")).jobs;
  checkJobs(jobs, variant, repoRoot);
  if (!isSheet(variant)) return jobs;
  if (!PICK.test(heroPick ?? "")) throw new Error("a sheet round needs the picked candidate, like c2-r1");
  return jobs.map((j) => ({ ...j, refs: (j.refs ?? []).map((r) => (r === "@pick" ? `@output:hero-${heroPick}` : r)) }));
}

/** Exactly the planned jobs of the round: cheap model, medium, opaque; references only to the app's art or the pick. */
export function checkJobs(jobs, variant, repoRoot = ".") {
  const v = pick(variant);
  if (!Array.isArray(jobs)) throw new Error("jobs: not a list");
  if (jobs.length !== v.count) throw new Error(`jobs: ${jobs.length} jobs, this round allows exactly ${v.count}`);
  const keys = new Set();
  for (const j of jobs) {
    if (!v.key.test(j.key ?? "")) throw new Error("jobs: key outside this round " + j.key);
    if (keys.has(j.key)) throw new Error("jobs: duplicate key " + j.key);
    if (j.model !== MODEL) throw new Error("jobs: model outside the plan in " + j.key);
    if (!SIZES.includes(j.size)) throw new Error("jobs: size outside the plan in " + j.key);
    if (j.quality !== "medium") throw new Error("jobs: quality outside the plan in " + j.key);
    if ((j.background ?? "opaque") !== "opaque") throw new Error("jobs: background must be opaque in " + j.key);
    if (!promptFits(j.prompt)) throw new Error("jobs: prompt empty or too long in " + j.key);
    const refs = j.refs ?? [];
    if (refs.length > 2) throw new Error("jobs: more than 2 references in " + j.key);
    for (const r of refs) {
      if (r === "@pick") { if (!isSheet(variant)) throw new Error("jobs: only a sheet round uses the pick, in " + j.key); continue; }
      if (!r.startsWith(ART_DIR) || r.includes("..") || !existsSync(join(repoRoot, r))) throw new Error("jobs: a reference must be the app's own hero art, in " + j.key);
    }
    if (isSheet(variant) && !refs.includes("@pick")) throw new Error("jobs: a sheet picture must draw on the pick, in " + j.key);
    keys.add(j.key);
  }
}

/** Review A-F4: a sheet picture's key names the pick it draws on (a sheet round is made from ONE look). */
const pickOf = (job) => (job.refs ?? []).map((r) => /^@output:hero-(c[1-4]-r[1-3])$/.exec(r)?.[1]).find(Boolean) ?? null;
export const logicalKey = (job) => { const p = pickOf(job); return `${CATEGORY}:p5-04b/${job.key}${p ? "-from-" + p : ""}:s1#1`; };
export const ALL_PICKS = [1, 2, 3, 4].flatMap((c) => [1, 2, 3].map((r) => `c${c}-r${r}`));

/**
 * D196, word for word (owner card 2026-12-15 13:18 UTC). External review closeout F03: this decision can be written into
 * the journal ONCE, ever. Any earlier hero approval (live, expired or revoked) refuses a new one, so an expired or revoked
 * D196 never turns into a fresh EUR 5: more needs a new owner decision AND a lab change (a new category or decision here).
 */
export const DECISION = Object.freeze({ id: "D196", words: "A: up to EUR 5, 24 pictures" });
/** One approve at a time for this decision (two runs started together can't both write it). */
const LOCK_KEY = 504196;

/** lab-admin: the D196 approval with the owner's exact card words; one per category, once (all five rounds share it). */
export async function approveEnvelope(admin, { ownerWords, source, now = new Date() }) {
  if (!ownerWords || !ownerWords.trim() || !source || !source.trim()) throw new Error("the owner's exact words and their source are required");
  if (ownerWords.trim() !== DECISION.words) throw new Error(`these aren't the owner's ${DECISION.id} words ("${DECISION.words}"); a new envelope needs a new owner decision`);
  const from = now.toISOString(), until = new Date(now.getTime() + VALID_DAYS * 86400000).toISOString();
  const e = ENVELOPE;
  await admin.query("begin");
  try {
    await admin.query("select pg_advisory_xact_lock($1)", [LOCK_KEY]);
    const ever = (await admin.query(
      `select count(*)::int n, count(*) filter (where revoked)::int revoked, count(*) filter (where valid_until <= now())::int expired
         from fin.v_approval where $1 = any(categories)`, [CATEGORY])).rows[0];
    if (ever.n) throw new Error(`${DECISION.id} was already written into the journal (${ever.n} hero approval(s), ${ever.revoked} revoked, ` +
      `${ever.expired} expired); it is never written again. A new envelope needs a new owner decision.`);
    const r = await admin.query(
      "select fin.approve('INITIAL/LAB', $1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, false) as id",
      [e.amountCents, OPENAI_PROVIDER_ACCOUNT, e.model, [CATEGORY], e.maxRequestCents, e.requests, MAX_ATTEMPTS, from, until,
        DECISION.words, `${DECISION.id}: ${source.trim()}`]);
    await admin.query("commit");
    return [r.rows[0].id];
  } catch (err) {
    await admin.query("rollback").catch(() => {});
    throw err;
  }
}

async function approvalId(gw) {
  const r = (await gw.query(
    `select id from fin.v_approval_limits where provider_account = $1 and model = $2 and $3 = any(categories) and not revoked
       and valid_from <= now() and valid_until > now() and account = 'INITIAL/LAB'`, [OPENAI_PROVIDER_ACCOUNT, MODEL, CATEGORY])).rows;
  if (r.length !== 1) throw new Error(`expected exactly one live hero approval, found ${r.length}`);
  return r[0].id;
}

/**
 * lab-send: one pass over the round's jobs; settled jobs are skipped (never paid twice); stops at the first unclear
 * answer. A sheet round whose picked candidate isn't on this runner (no cache) stops before anything is sent.
 */
export async function generate(gwDb, { jobs, apiKey, fetchImpl = globalThis.fetch, fx, outDir, repoRoot = ".", env = process.env,
  timeoutMs = 300000, log = () => {}, gateways = [] }) {
  const results = [];
  try {
    for (const j of jobs) for (const r of j.refs ?? []) {
      if (r.startsWith("@output:") && !existsSync(join(outDir ?? "", safeName(r.slice(8)) + ".png")))
        throw new Error("the picked candidate isn't on this runner (cache missing); nothing was sent. Tell Claude.");
    }
    // Review A-F4: a sheet round already started from another look is never finished from this one (no mixed sheet).
    for (const j of jobs) {
      const p = pickOf(j);
      if (!p) continue;
      for (const other of ALL_PICKS.filter((x) => x !== p)) {
        const k = logicalKey({ ...j, refs: [`@output:hero-${other}`] });
        if ((await gwDb.query("select fin.intent_by_key($1) as i", [k])).rows[0].i)
          throw new Error(`this sheet round was started from the look ${other}; nothing was sent. Tell Claude.`);
      }
    }
    const approval = await approvalId(gwDb);
    for (const job of jobs) {
      const key = logicalKey(job);
      const intent = (await gwDb.query("select fin.intent_by_key($1) as i", [key])).rows[0].i;
      if (intent && intent.status === "DONE") { results.push({ key: job.key, status: "already_done" }); log(`${job.key}: already done, skipped`); continue; }
      if (intent && intent.status !== "ACTIVE") { results.push({ key: job.key, status: "stopped", reason: "intent " + intent.status }); break; }
      const provider = openaiProvider(job, { apiKey, fetchImpl, outDir, repoRoot });
      const id = intent ? intent.id : (await gwDb.query(
        "select fin.create_intent($1, $2, $3, $4, $5, $6, $7, $8, 0, $9, $10, 'synthetic-lab-art', null) as id",
        [key, approval, CATEGORY, OPENAI_PROVIDER_ACCOUNT, job.model, QUOTE_VERSION, QUOTE_DATE, JSON.stringify(dims()), fx.rate, fx.date])).rows[0].id;
      const gw = new Gateway({ db: gwDb, provider, worker: "p5-04b-lab", timeoutMs, env });
      gateways.push(gw);
      const t0 = Date.now();
      const r = await gw.run(id);
      const ms = Date.now() - t0;
      const att = r.attempt ? (await gwDb.query("select output_sha256 from fin.v_attempt where id = $1", [r.attempt])).rows[0] : null;
      const status = r.status === "settled" && !att?.output_sha256 ? "settled_without_image" : r.status;
      results.push({ key: job.key, status, ms, why: r.why ?? r.reason ?? null, sha256: att?.output_sha256 ?? null,
        file: status === "settled" ? safeName(job.key) + ".png" : null });
      log(`${job.key}: ${status}${r.why ? " (" + r.why + ")" : ""} in ${(ms / 1000).toFixed(1)} s`);
      if (status !== "settled") break;
    }
  } finally {
    if (outDir) {
      mkdirSync(outDir, { recursive: true });
      writeFileSync(join(outDir, "results.json"), JSON.stringify({ quote: QUOTE_VERSION, fxDate: fx?.date, results }, null, 2));
      try { writeFileSync(join(outDir, "hero-provenance.json"), JSON.stringify(provenance(jobs, results, outDir, env), null, 1)); }
      catch (e) { log(`provenance NOT written (${e.message}); tell Claude`); }
    }
  }
  return results;
}

const sha = (f) => createHash("sha256").update(readFileSync(f)).digest("hex");

/**
 * External review closeout F05: what this run made, from what. For every picture settled now: its key, its journal key
 * (a sheet key names the pick), the journal's output hash and the hash of the file on the runner; for a sheet round also
 * the hash of the picked look it drew on. scripts/hero-pack.py only builds a pack whose files match this record.
 * Hashes and keys only (no picture, no words); it travels encrypted with the pictures.
 */
export function provenance(jobs, results, outDir, env = process.env) {
  const picks = [...new Set(jobs.map(pickOf).filter(Boolean))];
  const pickFile = picks.length === 1 ? join(outDir, `hero-${picks[0]}.png`) : null;
  return {
    kind: "p5-04b-provenance", format: 1, run: env.GITHUB_RUN_ID ?? null, variant: env.FIN_RUN_VARIANT ?? null,
    pick: picks.length === 1 ? picks[0] : null,
    pickSha256: pickFile && existsSync(pickFile) ? sha(pickFile) : null,
    outputs: results.filter((r) => r.status === "settled" && r.file && existsSync(join(outDir, r.file))).map((r) => ({
      key: r.key, logicalKey: logicalKey(jobs.find((j) => j.key === r.key)), journalSha256: r.sha256, fileSha256: sha(join(outDir, r.file)),
    })),
  };
}

// ------------------------------------------------------------------ the encrypted look cache (D194: never public)

const cacheKey = (apiKey) => createHash("sha256").update("p5-04b-hero-cache|" + apiKey).digest();
const MAGIC = Buffer.from("H5C1");

/** AES-256-GCM (authenticated): magic | iv | tag | data. */
export function seal(png, apiKey) {
  const iv = randomBytes(12);
  const c = createCipheriv("aes-256-gcm", cacheKey(apiKey), iv);
  const data = Buffer.concat([c.update(png), c.final()]);
  return Buffer.concat([MAGIC, iv, c.getAuthTag(), data]);
}

export function open(buf, apiKey) {
  if (buf.length < 32 || !buf.subarray(0, 4).equals(MAGIC)) throw new Error("not a hero cache file");
  const d = createDecipheriv("aes-256-gcm", cacheKey(apiKey), buf.subarray(4, 16));
  d.setAuthTag(buf.subarray(16, 32));
  return Buffer.concat([d.update(buf.subarray(32)), d.final()]);
}

/** Sheet run: the picked look from the cache onto this runner (checked; a changed file is refused). */
export function pickIn(cacheDir, outDir, heroPick, apiKey) {
  if (!PICK.test(heroPick ?? "")) throw new Error("a sheet round needs the picked candidate, like c2-r1");
  const f = join(cacheDir, `hero-${heroPick}.png.h5c`);
  if (!existsSync(f)) throw new Error(`the look ${heroPick} isn't in the cache; nothing was sent. Tell Claude.`);
  mkdirSync(outDir, { recursive: true });
  writeFileSync(join(outDir, `hero-${heroPick}.png`), open(readFileSync(f), apiKey));
}

/** Look run: every new look into the cache (earlier ones restored by the workflow stay). Returns how many. */
export function looksOut(outDir, cacheDir, apiKey) {
  mkdirSync(cacheDir, { recursive: true });
  let n = 0;
  for (const name of existsSync(outDir) ? readdirSync(outDir) : []) {
    if (!/^hero-c[1-4]-r[1-3]\.png$/.test(name)) continue;
    writeFileSync(join(cacheDir, name + ".h5c"), seal(readFileSync(join(outDir, name)), apiKey));
    n++;
  }
  return n;
}

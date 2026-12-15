// P5-08p lab part (D313, owner card 2026-12-15 11:40 UTC "A: up to EUR 2, 10 pictures"): painted puppet pieces for
// the two P5-08p test companions (a four-legged one and a bird), 4 forms each (D222) plus one look sheet each, on the
// D151 cheap model. Same journal, gateway and adapter as P4-10 (finance/lab-p4-10.mjs); its own category, keys and
// envelope, so the P4-10 approvals can never pay for it and it can never pay for P4-10.
// approveEnvelope runs in lab-admin (owner role); generate runs in lab-send and stops at the first unclear answer.
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { join } from "node:path";
import { Gateway } from "./gateway.mjs";
import { openaiProvider, dims, OPENAI_PROVIDER_ACCOUNT, QUOTE_VERSION, QUOTE_DATE, safeName, promptFits } from "./openai-provider.mjs";

export const CATEGORY = "lab_companion";
/** D315 (owner card 2026-12-15 12:34 UTC "A: Repaint all 10, up to EUR 2"): the epic repaint (D314), own category. */
export const VARIANTS = Object.freeze({
  first: { category: "lab_companion", file: "lab/p5-08p/jobs.json", prefix: "" },
  epic: { category: "lab_companion_epic", file: "lab/p5-08p/jobs-epic.json", prefix: "e-" },
});
const pick = (variant = "first") => { const v = VARIANTS[variant]; if (!v) throw new Error("unknown companion variant"); return v; };
export const MODEL = "gpt-image-2.5-flare";
/** D313: at most EUR 2 for 10 pictures, at most 2 tries each; worst case per request as in P4-10 (60 cents). */
export const ENVELOPE = Object.freeze({ model: MODEL, requests: 10, maxRequestCents: 60, amountCents: 200 });
export const MAX_ATTEMPTS = 2;
export const VALID_DAYS = 14;
export const SIZES = ["1024x1024", "1536x1024"];
export const JOBS_FILE = "lab/p5-08p/jobs.json";

export function loadJobs(repoRoot = ".", file, { variant = "first" } = {}) {
  const v = pick(variant);
  const jobs = JSON.parse(readFileSync(join(repoRoot, file ?? v.file), "utf8")).jobs;
  checkJobs(jobs);
  if (!jobs.every((j) => j.key.startsWith(v.prefix) && (v.prefix || !j.key.startsWith("e-")))) throw new Error("jobs: keys do not match the variant");
  return jobs;
}

/** Exactly the 10 planned jobs on the cheap model, opaque, medium; references only to earlier outputs of this run. */
export function checkJobs(jobs) {
  if (!Array.isArray(jobs)) throw new Error("jobs: not a list");
  if (jobs.length !== ENVELOPE.requests) throw new Error(`jobs: ${jobs.length} jobs, the envelope allows exactly ${ENVELOPE.requests}`);
  const keys = new Set();
  for (const j of jobs) {
    if (!/^[a-z0-9_-]{3,40}$/.test(j.key ?? "")) throw new Error("jobs: bad key " + j.key);
    if (keys.has(j.key)) throw new Error("jobs: duplicate key " + j.key);
    if (j.model !== MODEL) throw new Error("jobs: model outside the plan in " + j.key);
    if (!SIZES.includes(j.size)) throw new Error("jobs: size outside the plan in " + j.key);
    if (j.quality !== "medium") throw new Error("jobs: quality outside the plan in " + j.key);
    if ((j.background ?? "opaque") !== "opaque") throw new Error("jobs: background must be opaque in " + j.key);
    if (!promptFits(j.prompt)) throw new Error("jobs: prompt empty or too long in " + j.key);
    for (const r of j.refs ?? []) {
      if (!r.startsWith("@output:") || !keys.has(r.slice(8))) throw new Error("jobs: a reference must name an EARLIER job of this run in " + j.key);
    }
    if ((j.refs ?? []).length > 2) throw new Error("jobs: more than 2 references in " + j.key);
    keys.add(j.key);
  }
}

export const logicalKey = (job, variant = "first") => `${pick(variant).category}:p5-08p/${job.key}:s1#1`;

/** lab-admin: the D313 approval with the owner's exact card words. Refuses a second live envelope for this category. */
export async function approveEnvelope(admin, { ownerWords, source, now = new Date(), variant = "first" }) {
  const category = pick(variant).category;
  if (!ownerWords || !ownerWords.trim() || !source || !source.trim()) throw new Error("the owner's exact words and their source are required");
  const live = (await admin.query(
    `select count(*)::int n from fin.v_approval where provider_account = $1 and model = $2 and $3 = any(categories)
       and not revoked and valid_until > now()`, [OPENAI_PROVIDER_ACCOUNT, MODEL, category])).rows[0].n;
  if (live) throw new Error("an envelope for this run already exists; a new one needs a new owner decision");
  const from = now.toISOString(), until = new Date(now.getTime() + VALID_DAYS * 86400000).toISOString();
  const e = ENVELOPE;
  const r = await admin.query(
    "select fin.approve('INITIAL/LAB', $1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, false) as id",
    [e.amountCents, OPENAI_PROVIDER_ACCOUNT, e.model, [category], e.maxRequestCents, e.requests, MAX_ATTEMPTS, from, until, ownerWords, source]);
  return [r.rows[0].id];
}

/** The one live D313 approval (by category, so the P4-10 comparison approval on the same model is never used). */
async function approvalId(gw, category) {
  const r = (await gw.query(
    `select id from fin.v_approval_limits where provider_account = $1 and model = $2 and $3 = any(categories) and not revoked
       and valid_from <= now() and valid_until > now() and account = 'INITIAL/LAB'`, [OPENAI_PROVIDER_ACCOUNT, MODEL, category])).rows;
  if (r.length !== 1) throw new Error(`expected exactly one live companion approval, found ${r.length}`);
  return r[0].id;
}

/** lab-send: one pass over the jobs; settled jobs are skipped (never paid twice); stops at the first unclear answer. */
export async function generate(gwDb, { jobs, apiKey, fetchImpl = globalThis.fetch, fx, outDir, repoRoot = ".", env = process.env,
  timeoutMs = 300000, log = () => {}, gateways = [], variant = "first" }) {
  const results = [];
  const category = pick(variant).category;
  try {
    const approval = await approvalId(gwDb, category);
    for (const job of jobs) {
      const key = logicalKey(job, variant);
      const intent = (await gwDb.query("select fin.intent_by_key($1) as i", [key])).rows[0].i;
      if (intent && intent.status === "DONE") { results.push({ key: job.key, status: "already_done" }); log(`${job.key}: already done, skipped`); continue; }
      if (intent && intent.status !== "ACTIVE") { results.push({ key: job.key, status: "stopped", reason: "intent " + intent.status }); break; }
      // A job that draws on an earlier picture needs that file on this runner: a re-run on a new runner stops unsent.
      const provider = openaiProvider(job, { apiKey, fetchImpl, outDir, repoRoot });
      const id = intent ? intent.id : (await gwDb.query(
        "select fin.create_intent($1, $2, $3, $4, $5, $6, $7, $8, 0, $9, $10, 'synthetic-lab-art', null) as id",
        [key, approval, category, OPENAI_PROVIDER_ACCOUNT, job.model, QUOTE_VERSION, QUOTE_DATE, JSON.stringify(dims()), fx.rate, fx.date])).rows[0].id;
      const gw = new Gateway({ db: gwDb, provider, worker: "p5-08p-lab", timeoutMs, env });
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
    if (outDir) { mkdirSync(outDir, { recursive: true }); writeFileSync(join(outDir, "results.json"), JSON.stringify({ quote: QUOTE_VERSION, fxDate: fx?.date, results }, null, 2)); }
  }
  return results;
}

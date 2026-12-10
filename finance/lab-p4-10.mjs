// P4-10 stage 1 (design reports/P4-10_design.md, D108): the owner's envelope and the 18-image run.
// approveEnvelope runs in lab-admin (owner role); generate runs in lab-send (gateway role) and sends every image
// through the journal one by one, stopping at the first answer that is not a clean settlement.
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { join } from "node:path";
import { Gateway } from "./gateway.mjs";
import { openaiProvider, dims, MODELS, OPENAI_PROVIDER_ACCOUNT, QUOTE_VERSION, QUOTE_DATE, safeName, promptFits } from "./openai-provider.mjs";

export const CATEGORY = "lab_image";
/** Design §4: one approval per model; amounts in euro cents. */
export const ENVELOPE = Object.freeze([
  { model: "gpt-image-2.6-sunburst", requests: 13, maxRequestCents: 60, amountCents: 780 },
  { model: "gpt-image-2.5-sunburst", requests: 5, maxRequestCents: 60, amountCents: 300 },
]);
export const MAX_ATTEMPTS = 2;
export const VALID_DAYS = 14;
export const SIZES = ["1024x1024", "1536x1024", "1024x1536"];
export const SPRITE_SIZE = "1536x512";   // custom sizes are documented for the 2.5 line only

/** Loads and checks the committed job list: exactly the planned counts per model, safe keys, refs inside the repo. */
export function loadJobs(repoRoot = ".", file = "lab/p4-10/jobs.json") {
  const jobs = JSON.parse(readFileSync(join(repoRoot, file), "utf8")).jobs;
  checkJobs(jobs);
  return jobs;
}

export function checkJobs(jobs) {
  if (!Array.isArray(jobs)) throw new Error("jobs: not a list");
  const keys = new Set();
  for (const j of jobs) {
    if (!/^[a-z0-9_-]{3,40}$/.test(j.key ?? "")) throw new Error("jobs: bad key " + j.key);
    if (keys.has(j.key)) throw new Error("jobs: duplicate key " + j.key);
    keys.add(j.key);
    if (!MODELS.includes(j.model)) throw new Error("jobs: model outside the plan in " + j.key);
    if (!SIZES.includes(j.size) && !(j.size === SPRITE_SIZE && j.model === "gpt-image-2.5-sunburst")) throw new Error("jobs: size outside the plan in " + j.key);
    if (!["medium", "high"].includes(j.quality)) throw new Error("jobs: quality outside the plan in " + j.key);
    if (!["auto", "opaque", "transparent"].includes(j.background ?? "auto")) throw new Error("jobs: bad background in " + j.key);
    if (j.background === "transparent" && j.model !== "gpt-image-2.5-sunburst") throw new Error("jobs: transparency only on 2.5 in " + j.key);
    if (!promptFits(j.prompt)) throw new Error("jobs: prompt empty or too long in " + j.key);
    for (const r of j.refs ?? []) {
      if (r.startsWith("@output:")) {
        if (!keys.has(r.slice(8)) || r.slice(8) === j.key) throw new Error("jobs: an output reference must name an EARLIER job in " + j.key);
        continue;
      }
      if (!/^app\/src\/main\/assets\/hero\/[a-z0-9_/]+\.(webp|png)$/.test(r) || r.includes("..")) throw new Error("jobs: reference outside the hero art in " + j.key);
    }
    if ((j.refs ?? []).length > 4) throw new Error("jobs: more than 4 references in " + j.key);
  }
  for (const e of ENVELOPE) {
    const n = jobs.filter((j) => j.model === e.model).length;
    if (n !== e.requests) throw new Error(`jobs: ${n} jobs for ${e.model}, the envelope allows exactly ${e.requests}`);
  }
}

export const logicalKey = (job) => `${CATEGORY}:p4-10/${job.key}:s1#1`;

/** ECB reference rate (USD per 1 EUR) and its date, from the ECB daily file. */
export async function ecbUsdRate(fetchImpl = globalThis.fetch) {
  const res = await fetchImpl("https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml");
  if (!res.ok) throw new Error("ECB rate not available (status " + res.status + ")");
  const xml = await res.text();
  const date = (xml.match(/time=['"](\d{4}-\d{2}-\d{2})['"]/) ?? [])[1];
  const rate = (xml.match(/currency=['"]USD['"]\s+rate=['"]([0-9.]+)['"]/) ?? [])[1];
  if (!date || !rate) throw new Error("ECB file without a USD rate");
  return { rate, date };
}

/** lab-admin: writes the two approvals with the owner's exact card words (owner role). Refuses a second envelope. */
export async function approveEnvelope(admin, { ownerWords, source, now = new Date() }) {
  if (!ownerWords || !ownerWords.trim() || !source || !source.trim()) throw new Error("the owner's exact words and their source are required");
  const live = (await admin.query(
    "select count(*)::int n from fin.v_approval where provider_account = $1 and not revoked and valid_until > now()", [OPENAI_PROVIDER_ACCOUNT])).rows[0].n;
  if (live) throw new Error("an OpenAI envelope already exists; a new one needs a new owner decision");
  const from = now.toISOString(), until = new Date(now.getTime() + VALID_DAYS * 86400000).toISOString();
  const ids = [];
  for (const e of ENVELOPE) {
    const r = await admin.query(
      "select fin.approve('INITIAL/LAB', $1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, false) as id",
      [e.amountCents, OPENAI_PROVIDER_ACCOUNT, e.model, [CATEGORY], e.maxRequestCents, e.requests, MAX_ATTEMPTS, from, until, ownerWords, source]);
    ids.push(r.rows[0].id);
  }
  return ids;
}

async function approvalFor(gw, model) {
  const r = (await gw.query(
    `select id from fin.v_approval_limits where provider_account = $1 and model = $2 and not revoked
       and valid_from <= now() and valid_until > now() and account = 'INITIAL/LAB'`, [OPENAI_PROVIDER_ACCOUNT, model])).rows;
  if (r.length !== 1) throw new Error(`expected exactly one live approval for ${model}, found ${r.length}`);
  return r[0].id;
}

/**
 * lab-send: one pass over the job list. Already-settled jobs are skipped (a re-run never pays twice: the logical key
 * is unique in the journal). Stops at the first job that does not settle cleanly. Returns per-job results without
 * amounts (the public log and artifact never show money; the encrypted export does).
 */
export async function generate(gwDb, { jobs, apiKey, fetchImpl = globalThis.fetch, fx, outDir, repoRoot = ".", env = process.env,
  timeoutMs = 300000, log = () => {} }) {
  const results = [];
  const approvals = {};
  for (const m of MODELS) approvals[m] = await approvalFor(gwDb, m);
  for (const job of jobs) {
    const key = logicalKey(job);
    let intent = (await gwDb.query("select fin.intent_by_key($1) as i", [key])).rows[0].i;
    if (intent && intent.status === "DONE") { results.push({ key: job.key, status: "already_done" }); log(`${job.key}: already done, skipped`); continue; }
    if (intent && intent.status !== "ACTIVE") { results.push({ key: job.key, status: "stopped", reason: "intent " + intent.status }); break; }
    // The adapter reads its reference images first: a missing file stops here, before any journal write.
    const provider = openaiProvider(job, { apiKey, fetchImpl, outDir, repoRoot });
    const id = intent ? intent.id : (await gwDb.query(
      "select fin.create_intent($1, $2, $3, $4, $5, $6, $7, $8, 0, $9, $10, 'synthetic-lab-art', null) as id",
      [key, approvals[job.model], CATEGORY, OPENAI_PROVIDER_ACCOUNT, job.model, QUOTE_VERSION, QUOTE_DATE,
       JSON.stringify(dims()), fx.rate, fx.date])).rows[0].id;
    const gw = new Gateway({ db: gwDb, provider, worker: "p4-10-lab", timeoutMs, env });
    const t0 = Date.now();
    const r = await gw.run(id);
    const ms = Date.now() - t0;
    const att = r.attempt ? (await gwDb.query("select usage, output_sha256 from fin.v_attempt where id = $1", [r.attempt])).rows[0] : null;
    results.push({ key: job.key, model: job.model, status: r.status, ms, tokens: att?.usage?.tokens ?? null,
      sha256: att?.output_sha256 ?? null, file: r.status === "settled" && att?.output_sha256 ? safeName(job.key) + ".png" : null });
    log(`${job.key}: ${r.status} in ${(ms / 1000).toFixed(1)} s`);
    if (r.status !== "settled") break;   // fail closed: nothing after an uncertain or refused request is sent
  }
  if (outDir) { mkdirSync(outDir, { recursive: true }); writeFileSync(join(outDir, "results.json"), JSON.stringify({ quote: QUOTE_VERSION, fxDate: fx.date, results }, null, 2)); }
  return results;
}

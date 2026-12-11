// P4-10 stage 1 (design reports/P4-10_design.md, D108): the owner's envelope and the 18-image run.
// approveEnvelope runs in lab-admin (owner role); generate runs in lab-send (gateway role) and sends every image
// through the journal one by one, stopping at the first answer that is not a clean settlement.
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { createHash } from "node:crypto";
import { join } from "node:path";
import { Gateway } from "./gateway.mjs";
import { openaiProvider, dims, MODELS, OPENAI_PROVIDER_ACCOUNT, QUOTE_VERSION, QUOTE_DATE, safeName, promptFits } from "./openai-provider.mjs";

export const CATEGORY = "lab_image";
/** Design §4: one approval per model; amounts in euro cents. */
export const ENVELOPE = Object.freeze([
  { model: "gpt-image-2.6-sunburst", requests: 13, maxRequestCents: 60, amountCents: 780 },
  { model: "gpt-image-2.5-sunburst", requests: 5, maxRequestCents: 60, amountCents: 300 },
]);
/** D149: the cheaper comparison run, the same 18 prompts on gpt-image-2.5-flare at medium quality. */
export const COMPARE = Object.freeze({ model: "gpt-image-2.5-flare", quality: "medium", requests: 18, maxRequestCents: 60, amountCents: 400 });
export const MAX_ATTEMPTS = 2;
export const VALID_DAYS = 14;
export const SIZES = ["1024x1024", "1536x1024", "1024x1536"];
export const SPRITE_SIZE = "1536x512";   // custom sizes are documented for the 2.5 line only

/** Loads and checks the committed job list: exactly the planned counts per model, safe keys, refs inside the repo. */
export function loadJobs(repoRoot = ".", file = "lab/p4-10/jobs.json", { variant = "main" } = {}) {
  const jobs = JSON.parse(readFileSync(join(repoRoot, file), "utf8")).jobs;
  checkJobs(jobs);
  if (variant === "main") return jobs;
  if (variant === "compare") return compareJobs(jobs);
  throw new Error("unknown variant " + variant);
}

/** The comparison run: same prompts, references and sizes; cheaper model and quality; its own keys and chain. */
export function compareJobs(jobs) {
  const out = jobs.map((j) => ({ ...j, key: "c-" + j.key, model: COMPARE.model, quality: COMPARE.quality,
    refs: (j.refs ?? []).map((r) => (r.startsWith("@output:") ? "@output:c-" + r.slice(8) : r)) }));
  checkCompareJobs(out);
  return out;
}

/** The comparison list has its own whitelist (review B6): only the D149 model and quality, the planned count, sizes
 *  and backgrounds of the 2.5 line, keys "c-…" and references inside the comparison's own outputs. */
export function checkCompareJobs(jobs) {
  if (!Array.isArray(jobs) || jobs.length !== COMPARE.requests) throw new Error("compare: expected " + COMPARE.requests + " jobs");
  const keys = new Set(jobs.map((j) => j.key));
  for (const j of jobs) {
    if (!/^c-[a-z0-9_-]{3,40}$/.test(j.key ?? "")) throw new Error("compare: bad key " + j.key);
    if (j.model !== COMPARE.model || j.quality !== COMPARE.quality) throw new Error("compare: model or quality outside D149 in " + j.key);
    if (!SIZES.includes(j.size) && j.size !== SPRITE_SIZE) throw new Error("compare: size outside the plan in " + j.key);
    if (!["auto", "opaque", "transparent"].includes(j.background ?? "auto")) throw new Error("compare: bad background in " + j.key);
    for (const r of j.refs ?? []) if (r.startsWith("@output:") && !keys.has(r.slice(8))) throw new Error("compare: reference outside the comparison in " + j.key);
  }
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
    if (j.model === COMPARE.model) throw new Error("jobs: the comparison model is made from the main list, never listed in " + j.key);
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
export async function approveEnvelope(admin, { ownerWords, source, now = new Date(), variant = "main" }) {
  if (!ownerWords || !ownerWords.trim() || !source || !source.trim()) throw new Error("the owner's exact words and their source are required");
  const plan = variant === "main" ? ENVELOPE : variant === "compare" ? [COMPARE] : null;
  if (!plan) throw new Error("unknown variant " + variant);
  const live = (await admin.query(
    "select count(*)::int n from fin.v_approval where provider_account = $1 and model = any($2) and not revoked and valid_until > now()",
    [OPENAI_PROVIDER_ACCOUNT, plan.map((e) => e.model)])).rows[0].n;
  if (live) throw new Error("an envelope for this run already exists; a new one needs a new owner decision");
  const from = now.toISOString(), until = new Date(now.getTime() + VALID_DAYS * 86400000).toISOString();
  const ids = [];
  for (const e of plan) {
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
  timeoutMs = 300000, log = () => {}, gateways = [] }) {
  const results = [];
  try {
    const approvals = {};
    for (const m of new Set(jobs.map((j) => j.model))) approvals[m] = await approvalFor(gwDb, m);
    await preflight(gwDb, jobs, outDir);
    await runJobs(gwDb, { jobs, apiKey, fetchImpl, fx, outDir, repoRoot, env, timeoutMs, log, gateways, approvals, results });
  } finally {
    // Always written, also when the run stops on an error (review B5). Status words only: no amounts, no tokens.
    if (outDir) { mkdirSync(outDir, { recursive: true }); writeFileSync(join(outDir, "results.json"), JSON.stringify({ quote: QUOTE_VERSION, fxDate: fx?.date, results }, null, 2)); }
  }
  return results;
}

/** A job that needs an earlier image (boss stages, midground plate) needs that exact file, checked against the
 *  journal's checksum, before anything is sent: a re-run on a new runner can't silently draw from scratch (review B1). */
async function preflight(gwDb, jobs, outDir) {
  for (const job of jobs) {
    const mine = (await gwDb.query("select fin.intent_by_key($1) as i", [logicalKey(job)])).rows[0].i;
    if (mine && mine.status === "DONE") continue;
    for (const r of job.refs ?? []) {
      if (!r.startsWith("@output:")) continue;
      const src = jobs.find((x) => x.key === r.slice(8));
      if (!src) throw new Error(`${job.key} needs the image of ${r.slice(8)}, which is not in this run's job list; nothing was sent.`);
      const si = (await gwDb.query("select fin.intent_by_key($1) as i", [logicalKey(src)])).rows[0].i;
      if (!si || si.status !== "DONE") continue;   // made later in this run
      const sha = (await gwDb.query("select output_sha256 from fin.v_attempt where intent = $1 and state = 'SETTLED'", [si.id])).rows[0]?.output_sha256;
      let have = null;
      try { have = createHash("sha256").update(readFileSync(join(outDir ?? "", safeName(src.key) + ".png"))).digest("hex"); } catch { have = null; }
      if (!sha || have !== sha) {
        throw new Error(`${job.key} needs the image of ${src.key} from an earlier run (missing or different here); nothing was sent. Tell Claude.`);
      }
    }
  }
}

async function runJobs(gwDb, { jobs, apiKey, fetchImpl, fx, outDir, repoRoot, env, timeoutMs, log, gateways, approvals, results }) {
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
    gateways.push(gw);   // the caller waits for late answers before closing the connection (review B4)
    const t0 = Date.now();
    const r = await gw.run(id);
    const ms = Date.now() - t0;
    const att = r.attempt ? (await gwDb.query("select usage, output_sha256 from fin.v_attempt where id = $1", [r.attempt])).rows[0] : null;
    const status = r.status === "settled" && !att?.output_sha256 ? "settled_without_image" : r.status;
    results.push({ key: job.key, model: job.model, status, ms, why: r.why ?? r.reason ?? null,
      sha256: att?.output_sha256 ?? null, file: status === "settled" ? safeName(job.key) + ".png" : null });
    log(`${job.key}: ${status}${r.why ? " (" + r.why + ")" : ""} in ${(ms / 1000).toFixed(1)} s`);
    // fail closed: nothing after an uncertain, refused or image-less answer is sent (review B3)
    if (status !== "settled") break;
  }
}

/**
 * lab-reconcile (D148): OpenAI gives no per-request invoice lines, so the stage is reconciled by TOTAL. The owner reads
 * the hobbies-lab project's cost (USD) on OpenAI's usage page; this compares it with the sum of the settled usage
 * costs in the journal. A difference above EUR 0.10 (gross, at the intents' rate) freezes INITIAL/LAB; only the owner
 * unfreezes. Held attempts are reported, never guessed: the owner disposes them separately.
 */
export async function reconcileTotal(db, { ownerUsd }) {
  if (!/^\d{1,4}(\.\d{1,4})?$/.test(String(ownerUsd ?? ""))) throw new Error("the usage total must be a plain dollar amount like 3.42");
  const rows = (await db.query(
    `select a.state, a.usage->>'cost' as cost, i.fx_rate from fin.v_attempt a join fin.v_intent i on i.id = a.intent
      where i.provider_account = $1`, [OPENAI_PROVIDER_ACCOUNT])).rows;
  if (!rows.length) throw new Error("no OpenAI attempts in the journal yet");
  // The lowest rate gives the largest euro difference: the conservative choice when re-runs used other days' rates.
  const fx = Math.min(...rows.map((r) => Number(r.fx_rate)));
  // Exact sums in nano-dollars (costs have at most 9 decimals).
  const nano = (v) => { const [a, b = ""] = String(v).split("."); return BigInt(a) * 1000000000n + BigInt((b + "000000000").slice(0, 9)); };
  const journal = rows.filter((r) => r.state === "SETTLED" && r.cost != null).reduce((t, r) => t + nano(r.cost), 0n);
  const held = rows.filter((r) => r.state === "HELD").length;
  const diffNano = nano(ownerUsd) - journal;
  const absNano = diffNano < 0n ? -diffNano : diffNano;
  const diffCents = Math.ceil(Number(absNano) * 1.21 / fx / 1e7);
  const match = diffCents <= 10;
  if (!match) await db.query("select fin.freeze('INITIAL/LAB', $1)", [`P4-10 total reconciliation: OpenAI usage differs from the journal by ${diffCents} cents`]);
  return { match, diffCents, held, attempts: rows.length };
}

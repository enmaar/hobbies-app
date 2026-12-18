// P6-01b story pilot (D248, D699 owner card 2026-12-18 16:46 UTC "Up to €2, 15 story beats"; D702): the paid story
// writer's first real calls, run by the owner from the lab branch. The product core (runBatch -> Gateway -> journal) with
// the route-driven text adapter (openai-text.mjs) on the lab twin `openai-lab-text-story-pilot` (the app's proposed route
// `openai-lab-text-story`: same model, prices and maxima, worst $0.06 a try; no free refusals).
//   - The 15 beats are the briefs the PHONE builds (finance/fixtures/p6-01b/pilot.json, pinned to the app's
//     PaidStoryWriter.brief by app PilotBriefsTest): a synthetic story, invented titles and facts, no owner data.
//   - Per beat at most two tries, each its own money key (the app's rule): try 2 only after a BILLED failed try 1 (a
//     draft the answer check refused). A delivered draft ends the beat. Never re-sent.
//   - The run stops at the first unclear answer (UNCERTAIN, DEFERRED, REFUSED, OFFLINE): nothing after it is sent.
//   - It runs ONCE: if an earlier run asked any pilot key, nothing is sent (a stop stays a stop).
// = at most 30 requests (15 beats x 2 tries, each held at its worst case of about 7 cents until it settles) inside the one
// D699 envelope (EUR 2, 30 requests, 1 attempt a key, 8 cents a request, 7 days, category story on the lab account,
// written once ever). 30 worst cases would be about EUR 2.10, so the EUR 2 is the real cap: the journal refuses any try
// whose worst case would pass it (real tries settle far lower, so in practice all 30 fit). A try the gateway released
// before sending still counts its one attempt: the pilot then stops (fails closed).
// The log carries only states and numbers: answers, tokens, latency, output kinds, statuses, refusal `status:code`, and
// per draft its counts (prose length, panels, lines, new facts). Never a draft, a fact, the brief or the key: the
// delivered texts go to the output folder only, which the workflow encrypts to the lab viewing key.
import { createHash } from "node:crypto";
import { Buffer } from "node:buffer";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { runBatch, logicalKey, loadRoutes } from "./product.mjs";
import { openaiText } from "./openai-text.mjs";
import { LAB_ACCOUNT } from "./openai-images.mjs";
import { briefHash, briefTarget, briefProblem, textFromAnswer } from "./recipes.mjs";
import { measuringFetch, safeReason as c3bSafeReason } from "./lab-c3b.mjs";

export { measuringFetch };
export const VARIANT = "p6-01b-pilot";
export const ROUTE = "openai-lab-text-story-pilot";
export const MODEL = "gpt-6.1-terra";
export const DECISION = Object.freeze({ id: "D699", words: "Up to €2, 15 story beats" });
export const SOURCE = "P6-01b story pilot (D699)";
export const BEATS = 15;
export const MAX_TRIES = 2;
export const ENVELOPE = Object.freeze({ account: "INITIAL/LAB", amountCents: 200, maxRequestCents: 8, maxRequests: BEATS * MAX_TRIES, maxAttempts: 1, days: 7,
  categories: Object.freeze(["story"]) });
const LOCK = 512699;
const HISTORY = "h" + "601b601b601b601b601b601b";   // a fixed, synthetic history: these jobs belong to no save
const APP = "com.hobbies.tracker";                   // the product core refuses paid routes for Hobbies Test

const here = dirname(fileURLToPath(import.meta.url));

/**
 * The pilot's beats from the committed fixture, checked: exactly 15, each a valid story brief whose hash and target are
 * the fixture's, one opaque `story:<32 hex>` entitlement each, all different.
 */
export function loadBeats(file = join(here, "fixtures", "p6-01b", "pilot.json")) {
  const f = JSON.parse(readFileSync(file, "utf8"));
  const beats = (f.briefs ?? []).map((e, i) => {
    const b = e.brief;
    if (briefProblem(b) !== null) throw new Error(`pilot beat ${i + 1}: not a valid story brief`);
    if (b.kind !== "story" || briefHash(b) !== e.hash || briefTarget(b) !== e.target) throw new Error(`pilot beat ${i + 1}: hash or target differs`);
    if (!/^story:[0-9a-f]{32}$/.test(e.entitlement)) throw new Error(`pilot beat ${i + 1}: bad entitlement`);
    return Object.freeze({ n: i + 1, entitlement: e.entitlement, brief: b });
  });
  if (beats.length !== BEATS || new Set(beats.map((b) => b.entitlement)).size !== BEATS) throw new Error(`the pilot is exactly ${BEATS} different beats`);
  return beats;
}

/**
 * lab-admin: writes the D699 envelope (the owner's exact card words), once ever: under an advisory lock, refused when any
 * approval for the story category on the lab account exists. Nothing about the envelope can be passed in.
 */
export async function approveEnvelope(admin, { ownerWords, source, now = new Date(), ...other } = {}) {
  if (Object.keys(other).length) throw new Error("the D699 envelope is fixed: only the owner's words and their source are given");
  if (typeof ownerWords !== "string" || ownerWords.trim() !== DECISION.words) throw new Error(`these aren't the owner's ${DECISION.id} words ("${DECISION.words}")`);
  if (typeof source !== "string" || !source.trim()) throw new Error("the source of the owner's words is required");
  const e = ENVELOPE;
  const from = now.toISOString(), until = new Date(now.getTime() + e.days * 86400000).toISOString();
  await admin.query("begin");
  try {
    await admin.query("select pg_advisory_xact_lock($1)", [LOCK]);
    const ever = (await admin.query("select count(*)::int n from fin.v_approval where provider_account = $1 and categories && $2::text[]",
      [LAB_ACCOUNT, [...e.categories]])).rows[0];
    if (ever.n) throw new Error(`${DECISION.id} was already written into the journal; it is never written again. A new envelope needs a new owner decision.`);
    const r = await admin.query("select fin.approve($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, false) as id",
      [e.account, e.amountCents, LAB_ACCOUNT, MODEL, [...e.categories], e.maxRequestCents, e.maxRequests, e.maxAttempts, from, until,
        DECISION.words, `${SOURCE}: ${source.trim()}`]);
    await admin.query("commit");
    return r.rows[0].id;
  } catch (err) {
    await admin.query("rollback").catch(() => {});
    throw err;
  }
}

/** The one exact D699 envelope (live, unrevoked, every limit as ENVELOPE), or an error: the pilot runs on no other. */
export async function envelopeId(db) {
  const e = ENVELOPE;
  const rows = (await db.query(
    `select id, account, amount_cents, max_request_cents, max_requests, max_attempts, model, categories, revoked, standing,
            extract(epoch from valid_until - valid_from)::int secs, valid_from <= now() and valid_until > now() live
       from fin.v_approval_limits where provider_account = $1 and categories && $2::text[]`, [LAB_ACCOUNT, [...e.categories]])).rows;
  const ok = rows.length === 1 && ((a) => !a.revoked && !a.standing && a.live && a.account === e.account && Number(a.amount_cents) === e.amountCents
    && Number(a.max_request_cents) === e.maxRequestCents && Number(a.max_requests) === e.maxRequests && Number(a.max_attempts) === e.maxAttempts
    && a.model === MODEL && [...a.categories].sort().join() === [...e.categories].sort().join() && Number(a.secs) === e.days * 86400)(rows[0]);
  if (!ok) throw new Error("no exact, live D699 envelope (one, unrevoked, with the D699 limits)");
  return rows[0].id;
}

/** The job of [beat] try [attempt] (ordinal 1, as the phone asks it). Same key forever: a rerun asks the journal, never pays twice. */
export function jobOf(beat, attempt = 1) {
  const j = { jobId: "", logicalKey: "", category: "story", targetAsset: briefTarget(beat.brief), targetVersion: 1, entitlementRef: beat.entitlement,
    history: HISTORY, identityVersion: 1, canonVersion: 1, profile: "std", ordinal: 1, privacy: "ORDINARY", route: ROUTE,
    priority: 3, attempt, brief: beat.brief };
  j.logicalKey = logicalKey(j);
  j.jobId = "job_" + createHash("sha256").update(j.logicalKey).digest("hex").slice(0, 32);
  return j;
}

/** Why a request did not run, only when it is one of the gateway's or journal's own fixed sentences; else "other". */
export function safeReason(reason, beats = loadBeats()) {
  const r = c3bSafeReason(reason);
  if (r === null || r === "other") return r;
  const texts = beats.flatMap((b) => Object.values(b.brief.fields).map(String).filter((v) => v.length > 8));
  return texts.some((t) => r.includes(t) || t.includes(r)) ? "other" : r;
}

/** Whether an earlier run already touched this key (any try, any state): then it is never asked again. */
async function touched(db, key) {
  const s = (await db.query("select fin.job_status($1) as s", [key])).rows[0].s;
  return (s?.attempts ?? []).length > 0;
}

/** Numbers only from a delivered draft (never its words): prose length, panels, lines, speakers, cites, new facts, reach set. */
export function draftNumbers(body) {
  try {
    const d = JSON.parse(body);
    const panels = Array.isArray(d.panels) ? d.panels : [];
    return { proseChars: typeof d.text === "string" ? [...d.text].length : null, paragraphs: typeof d.text === "string" ? d.text.split(/\n\s*\n/).length : null,
      panels: panels.length, lines: panels.reduce((s, p) => s + (Array.isArray(p?.lines) ? p.lines.length : 0), 0),
      speakers: Array.isArray(d.speakers) ? d.speakers.length : null, cites: Array.isArray(d.cites) ? d.cites.length : null,
      newFacts: Array.isArray(d.facts) ? d.facts.length : null, reachSet: d.reach !== null && d.reach !== undefined };
  } catch { return { unreadable: true }; }
}

/**
 * lab-send: runs the pilot. ctx: { db (fin_gateway), apiKey, fetchImpl (a measuringFetch), fx, env, routes?, keep?, log, beats? }.
 * Beat by beat: try 1; a delivered draft ends the beat; a billed failed try 1 (the answer check refused the draft) gets
 * try 2; any unclear answer stops the whole run (nothing after it is sent).
 */
export async function pilot(ctx) {
  const beats = ctx.beats ?? loadBeats();
  const approval = await envelopeId(ctx.db);
  const routes = ctx.routes ?? loadRoutes();
  const store = new Map();
  const keepNow = async (sha, b) => { store.set(sha, b); if (ctx.keep) await ctx.keep(sha, b); };
  const log = ctx.log ?? (() => {});
  const run = (job) => runBatch({ app: APP, history: HISTORY, jobs: [job], wire: 2 }, { db: ctx.db, routes, approvals: { [ROUTE]: approval },
    providerFor: (route, jb, extra) => openaiText(route, jb, extra, { get: async (s) => store.get(s) ?? null, set: keepNow }, { apiKey: ctx.apiKey, fetchImpl: ctx.fetchImpl }),
    store: { get: async (s) => store.get(s) ?? null, set: keepNow }, fx: ctx.fx, worker: "lab-p6-01b", timeoutMs: 110_000, paidLab: true, env: ctx.env });
  const results = [];
  const step = async (beat, attempt) => {
    const job = jobOf(beat, attempt);
    const before = ctx.fetchImpl.sent();
    const r = (await run(job))[0];
    const call = ctx.fetchImpl.sent() > before ? ctx.fetchImpl.calls[ctx.fetchImpl.calls.length - 1] : null;
    const body = r.text?.body ?? null;
    const rec = { beat: beat.n, attempt, form: beat.brief.fields.form, facts: Object.keys(beat.brief.fields).filter((k) => /^f[0-9]+$/.test(k)).length,
      answer: r.answer, charged: r.charged ?? null, call, numbers: body ? draftNumbers(body) : null, sha: r.text?.sha256 ?? null,
      reason: r.answer === "DELIVERED" ? null : safeReason(r.reason, beats) };
    // A billed answer that failed the story check: its problem (the recipe's own fixed words) and the raw text, saved to
    // the encrypted output folder only (to measure what the model gets wrong).
    if (r.answer === "FAILED_OUTPUT" && call?.raw) {
      try { rec.problem = safeReason(textFromAnswer("story", call.raw, { brief: beat.brief }).problem ?? "passes locally", beats); } catch { rec.problem = "other"; }
      if (ctx.keep) { const b = Buffer.from(call.raw, "utf8"); await ctx.keep(createHash("sha256").update(b).digest("hex"), b); }
    }
    results.push(rec);
    log(`beat ${beat.n} try ${attempt} (${rec.form}, ${rec.facts} facts): ${r.answer}${r.charged ? " (billed)" : ""}${call ? `; status ${call.status ?? "none"}, ${call.ms} ms` : "; nothing sent"}${rec.reason ? `; ${rec.reason}` : ""}${rec.problem ? `; check: ${rec.problem}` : ""}`);
    return r;
  };
  await ctx.db.query("select fin.sweep()");
  // The pilot runs ONCE: if an earlier run asked any of its keys (finished, stopped or held), nothing is sent now.
  for (const b of beats) for (let a = 1; a <= MAX_TRIES; a++) if (await touched(ctx.db, jobOf(b, a).logicalKey)) {
    log("an earlier run already asked (or stopped); the pilot runs once: nothing is sent. Tell Claude.");
    return { results, stopped: true, earlier: true };
  }
  let stopped = false;
  for (const b of beats) {
    let r = await step(b, 1);
    if (r.answer === "FAILED_OUTPUT" && r.charged) r = await step(b, 2);
    if (r.answer !== "DELIVERED" && !(r.answer === "FAILED_OUTPUT" && r.charged)) { stopped = true; break; }
  }
  if (stopped) log("an unclear answer: the pilot stops here (nothing after it is sent)");
  return { results, stopped };
}

/** The numbers table for the log (one line per call; no words of any draft or brief). */
export function summary(results, routes = loadRoutes()) {
  const max = Object.fromEntries((routes.routes.find((x) => x.id === ROUTE)?.dims ?? []).map((d) => [d.name, Number(d.max)]));
  return results.map((r) => {
    const c = r.call ?? {};
    const overMax = [["text_in", c.usage?.input], ["text_out", c.usage?.output]].filter(([n, v]) => typeof v === "number" && v > max[n]).map(([n]) => n);
    return `beat ${r.beat} try ${r.attempt}: ${JSON.stringify({ form: r.form, facts: r.facts, answer: r.answer, charged: r.charged, reason: r.reason, problem: r.problem,
      status: c.status, ms: c.ms, ownBytes: c.ownBytes, usage: c.usage, overMax, output: c.output, response: c.response, message: c.message, content: c.content,
      error: c.error, network: c.network, unreadable: c.unreadable, numbers: r.numbers })}`;
  });
}

/** Totals for the owner's sizing card: delivered beats, tries, the largest and average tokens and latency (numbers only). */
export function totals(results) {
  const calls = results.filter((r) => r.call?.usage);
  const nums = (f) => calls.map(f).filter((v) => typeof v === "number");
  const stat = (xs) => (xs.length ? { max: Math.max(...xs), avg: Math.round(xs.reduce((a, b) => a + b, 0) / xs.length) } : null);
  return { beatsDelivered: new Set(results.filter((r) => r.answer === "DELIVERED").map((r) => r.beat)).size, tries: results.length,
    secondTries: results.filter((r) => r.attempt === 2).length, failedChecks: results.filter((r) => r.answer === "FAILED_OUTPUT").length,
    input: stat(nums((r) => r.call.usage.input)), output: stat(nums((r) => r.call.usage.output)), reasoning: stat(nums((r) => r.call.usage.reasoning)),
    ms: stat(results.map((r) => r.call?.ms).filter((v) => typeof v === "number")) };
}

/** The lab account's money state after the run (numbers and states only). */
export async function moneyState(db) {
  const b = (await db.query("select * from fin.v_balance where account = 'INITIAL/LAB'")).rows[0] ?? {};
  const pick = (k) => (k in b ? String(b[k]) : undefined);
  return { committed_cents: pick("committed_cents"), held_cents: pick("held_cents"), reserved_cents: pick("reserved_cents"), spent_cents: pick("spent_cents"), frozen: pick("frozen") };
}

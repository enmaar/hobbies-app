// P5-PICb1 rehearsal (D304, D527): the in-app route's product core (runBatch -> Gateway -> journal) with the
// route-driven OpenAI adapter (openai-images.mjs) on the lab twin route `openai-lab-flare-rehearsal`, run by the owner
// from the lab branch. Up to 4 transparent pictures of a fixed generic item (no app data), at most 6 requests (a failed
// try 1 gets one try 2), EUR 0.50 from INITIAL/CREATION, 7 days. The run stops at the first answer that is not a clean
// delivery or a billed failure (nothing is ever re-sent). The Gateway delivers only a fully decoded, real cut-out
// (finance/png.mjs); every delivered picture is decoded again here and counted only when its four corners are fully
// transparent (D318), else the run stops. It runs only on the one exact D527 envelope (fin.rehearsal_approval).
// Never logs the request text, the key or the bytes.
import { createHash } from "node:crypto";
import { decodePng } from "./png.mjs";
import { runBatch, logicalKey, loadRoutes } from "./product.mjs";
import { openaiImages, LAB_ACCOUNT } from "./openai-images.mjs";

export const ROUTE_ID = "openai-lab-flare-rehearsal";
export const SOURCE = "P5-PICb1 rehearsal (D527)";
export const ENVELOPE = Object.freeze({ account: "INITIAL/CREATION", amountCents: 50, maxRequestCents: 25, maxRequests: 6, maxAttempts: 2, days: 7 });
export const PICTURES = 4;
const HISTORY = "h" + "5b1c0de5b1c0de5b1c0de5b1";   // a fixed, synthetic history: these jobs belong to no save
const APP = "com.hobbies.tracker";                   // the product core refuses paid routes for Hobbies Test

/**
 * lab-admin: writes the D527 envelope (the owner's exact card words) through fin.approve_rehearsal_d527: once ever,
 * under the journal lock, with the fixed identity and limits of ENVELOPE (ChatGPT closeout F02). Nothing about the
 * envelope can be passed in: any other option is refused.
 */
export async function approveRehearsal(admin, { ownerWords, ...other } = {}) {
  if (Object.keys(other).length) throw new Error("the D527 envelope is fixed: only the owner's words are given");
  if (typeof ownerWords !== "string" || !ownerWords.trim()) throw new Error("the owner's exact words are required");
  return (await admin.query("select fin.approve_rehearsal_d527($1) id", [ownerWords])).rows[0].id;
}

/** The one exact D527 envelope (fin.rehearsal_approval), or an error: the rehearsal never runs on any other approval. */
export async function rehearsalApproval(db, given) {
  const id = (await db.query("select fin.rehearsal_approval() id")).rows[0].id;
  if (!id) throw new Error("no exact D527 rehearsal envelope (one, unrevoked, with the D527 limits)");
  if (given !== undefined && given !== id) throw new Error("that approval is not the D527 rehearsal envelope");
  return id;
}

/** The rehearsal job of picture [n] (1..4), try [attempt]. Same key forever: a rerun asks the journal, never pays twice. */
export function rehearsalJob(n, attempt = 1, jobId) {
  const j = { jobId, logicalKey: "", category: "hero", targetAsset: `rehearsal.item${n}`, targetVersion: 1, entitlementRef: `p5picb:rehearsal:${n}`,
    history: HISTORY, identityVersion: 0, canonVersion: 0, profile: "rehearsal", ordinal: 1, privacy: "ORDINARY", route: ROUTE_ID,
    priority: 0, attempt };
  j.logicalKey = logicalKey(j);
  if (!jobId) j.jobId = "job_" + createHash("sha256").update(j.logicalKey).digest("hex").slice(0, 32);
  return j;
}

/** A complete, valid PNG with alpha has its four corners fully clear and its border almost clear: true / false; null if not one. */
export function cornersClear(png) {
  const info = decodePng(png);
  if (!info || !info.hasAlpha) return null;
  return info.cornersClear && info.borderMax < 16;
}

const ENDED = Object.freeze(["SETTLED", "DISPOSED", "RELEASED"]);

/**
 * What an earlier run left for picture [n] (from the journal, never from the provider): null = nothing finished, it runs
 * (also try 2 after a billed try 1); "open" = a try is still open or held (the run stops); otherwise why it is finished
 * ("both tries used...", or "try 1's picture was booked"): a booked picture, good or refused, is in that run's output.
 */
export async function earlierRun(db, n) {
  const st = async (attempt) => (await db.query("select fin.job_status($1) as s", [rehearsalJob(n, attempt).logicalKey])).rows[0].s;
  const tries = [await st(1), await st(2)];
  const attempts = tries.flatMap((s) => s?.attempts ?? []);
  if (attempts.some((a) => !ENDED.includes(a.state))) return "open";
  const sent = (s) => (s?.attempts ?? []).some((a) => a.sent);
  if (tries[1] && sent(tries[1])) return tries[1].attempts.some((a) => a.output_sha256 || a.late_sha256) ? "both tries used; a picture was booked, its bytes are in that run's output" : "both tries used";
  // Try 1 brought a picture in an earlier run: its bytes are only in that run's log, so it can't be checked again here;
  // it is never paid over by a try 2 (conservative: at worst one try 2 is not used).
  if (tries[0]?.attempts?.some((a) => a.output_sha256 || a.late_sha256)) return "try 1's picture was booked; its bytes are in that run's output";
  return null;
}

/**
 * lab-send: runs the rehearsal. ctx: { db (fin_gateway), apiKey, fetchImpl?, fx {rate,date}, approval? (must be the D527 id if given), env (the
 * lab-send env; the Gateway re-checks paidLabAllowed), routes?, log }. Returns { pictures: [{ n, sha, bytes }], results, skipped: [n of pictures an earlier run finished] }.
 */
export async function rehearse(ctx) {
  const approval = await rehearsalApproval(ctx.db, ctx.approval);   // closeout F02: only the exact D527 envelope
  const routes = ctx.routes ?? loadRoutes();
  const route = routes.routes.find((r) => r.id === ROUTE_ID);
  const store = new Map();
  // Every picture's bytes leave this process as soon as they exist (ctx.keep, e.g. a file in the run's output folder),
  // before the answer is recorded: a paid picture is never lost when the run dies later (review round 2 N-1).
  const keepNow = async (sha, b) => { store.set(sha, b); if (ctx.keep) await ctx.keep(sha, b); };
  const provider = openaiImages(route, { set: keepNow }, { apiKey: ctx.apiKey, fetchImpl: ctx.fetchImpl });
  const run = (job) => runBatch({ app: APP, history: HISTORY, jobs: [job] }, { db: ctx.db, routes, approvals: { [ROUTE_ID]: approval },
    providerFor: () => provider, store: { get: async (s) => store.get(s) ?? null, set: keepNow },
    fx: ctx.fx, worker: "lab-p5-picb", timeoutMs: 110_000, paidLab: true, env: ctx.env });
  const log = ctx.log ?? (() => {});
  const pictures = [], results = [], skipped = [];
  // Review (9.1/9.1): end expired leases first, so a crashed run's reserved or answered try is released, held or settled
  // before the earlier-run check below (else every rerun would stop on it). The same call runBatch makes.
  await ctx.db.query("select fin.sweep()");
  for (let n = 1; n <= PICTURES; n++) {
    // A rerun: a picture an earlier run finished (delivered, or both tries used) is skipped, not asked again: its bytes
    // live only in that run's log, so asking would answer "bytes not here" and stop the run. Any open try stops it.
    const before = await earlierRun(ctx.db, n);
    if (before === "open") { log(`picture ${n}: a try from an earlier run is still open; the rehearsal stops here`); break; }
    if (before) { log(`picture ${n}: finished in an earlier run (${before}); skipped`); results.push({ n, attempt: 0, answer: "EARLIER_RUN", charged: null }); skipped.push(n); continue; }
    let r = (await run(rehearsalJob(n, 1)))[0];
    results.push({ n, attempt: 1, answer: r.answer, charged: r.charged });
    if (r.answer === "FAILED_OUTPUT" && r.charged) {
      r = (await run(rehearsalJob(n, 2)))[0];
      results.push({ n, attempt: 2, answer: r.answer, charged: r.charged });
    }
    if (r.answer !== "DELIVERED") { log(`picture ${n}: ${r.answer}; the rehearsal stops here (nothing is re-sent)`); break; }
    const bytes = store.get(r.asset.sha256);
    const clear = bytes ? cornersClear(bytes) : null;
    if (clear !== true) {
      // Closeout F03: a picture whose corners are not clear is never counted as a clean delivery (the Gateway already
      // refuses one; this is the second, independent check). The run stops here.
      log(`picture ${n}: delivered but its corners are not transparent; the rehearsal stops here`);
      results.push({ n, attempt: 0, answer: "CORNERS_NOT_CLEAR", charged: true, sha: r.asset.sha256 });
      break;
    }
    log(`picture ${n}: delivered, ${r.asset.width}x${r.asset.height}, corners transparent: yes`);
    pictures.push({ n, sha: r.asset.sha256, bytes, cornersClear: true });
  }
  return { pictures, results, skipped };
}

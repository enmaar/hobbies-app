// Media cards C3b (D680, owner card 2026-12-18 13:30 UTC "Yes, up to €3"; plan reports/MEDIA_CARDS_C_design.md §9):
// the measuring rehearsal of the paid AI text wire (P5-PICb2) before any price card. The product core (runBatch ->
// Gateway -> journal) with the route-driven text adapter (openai-text.mjs) on the lab twins `openai-lab-text-cardlist` /
// `-cardcheck` (wide measuring maxima, no free refusals), run by the owner from the lab branch.
//   - 3 public, well-known titles chosen by Claude (not from the owner's library): per title one card list, then one
//     check of that list. One try per request (never a try 2, never re-sent): 6 requests.
//   - Then ONE call with an obviously fake key: expected to be rejected before processing (free); with no free-refusal
//     list it is HELD at its worst case until the owner's reconciliation shows what was billed.
// = 7 reservations of at most ~EUR 0.30 each inside the one D680 envelope (EUR 3, 7 requests, 1 try, 7 days, own
// categories cardlist/cardcheck on the lab account, written once ever).
// The log carries only states and numbers (public): answers, tokens, searches, latency, output item kinds, statuses,
// refusal `status:code`, entry/verdict counts. Never a title, a name, a body, a message, the key or a list: the
// delivered texts go to the output folder only, which the workflow encrypts to the lab viewing key.
import { createHash } from "node:crypto";
import { Buffer } from "node:buffer";
import { runBatch, logicalKey, loadRoutes } from "./product.mjs";
import { openaiText } from "./openai-text.mjs";
import { LAB_ACCOUNT } from "./openai-images.mjs";
import { briefTarget, draftRef, textFromAnswer } from "./recipes.mjs";

export const VARIANT = "media-c3b-rehearsal";
/**
 * Part 2 (2026-12-18): part 1 (run #67) asked title 1's list; the answer was good but its usage reported prompt-cache
 * writes, which the strict parser can't price, so it is HELD (correct). With the adapter fix (explicit cache mode, a
 * zero write count is priced) part 2 asks titles 2 and 3 (list + check each) and the fake-key call, inside the same D680
 * envelope: 5 more requests (6 of 7 in all). Part 1 is retired (its first key is asked; it would send nothing).
 */
export const VARIANT_2 = "media-c3b-rehearsal-2";
export const PART_TITLES = Object.freeze({ [VARIANT]: [0, 1, 2], [VARIANT_2]: [1, 2] });
export const ROUTES = Object.freeze({ cardlist: "openai-lab-text-cardlist", cardcheck: "openai-lab-text-cardcheck" });
export const MODEL = "gpt-6.1-terra";
export const DECISION = Object.freeze({ id: "D680", words: "Yes, up to €3" });
export const SOURCE = "Media cards C3b rehearsal (D680)";
export const ENVELOPE = Object.freeze({ account: "INITIAL/LAB", amountCents: 300, maxRequestCents: 40, maxRequests: 7, maxAttempts: 1, days: 7,
  categories: Object.freeze(["cardlist", "cardcheck"]) });
const LOCK = 512680;
/** Public, well-known titles (the owner allowed public title and character names in lab code for the FF7 test). */
export const TITLES = Object.freeze([
  Object.freeze({ title: "Final Fantasy VII", media: "game" }),
  Object.freeze({ title: "Fullmetal Alchemist: Brotherhood", media: "anime" }),
  Object.freeze({ title: "The Hobbit", media: "book" }),
]);
/** The fake-key call's brief: a made-up title, so it never shares a money key with a real question. */
export const WRONG_KEY_BRIEF = Object.freeze({ kind: "cardlist", v: 1, fields: Object.freeze({ title: "Rehearsal key check", media: "game" }) });
/** Obviously fake; never printed (and it does not look like a real key to the workflow's log check). */
export const FAKE_KEY = "not-a-real-key-media-c3b-rehearsal";
const HISTORY = "h" + "c3bc3bc3bc3bc3bc3bc3bc3b";   // a fixed, synthetic history: these jobs belong to no save
const APP = "com.hobbies.tracker";                   // the product core refuses paid routes for Hobbies Test

/**
 * lab-admin: writes the D680 envelope (the owner's exact card words), once ever: under an advisory lock, refused when any
 * approval for these categories on the lab account exists. Nothing about the envelope can be passed in.
 */
export async function approveEnvelope(admin, { ownerWords, source, now = new Date(), ...other } = {}) {
  if (Object.keys(other).length) throw new Error("the D680 envelope is fixed: only the owner's words and their source are given");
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

/** The one exact D680 envelope (live, unrevoked, every limit as ENVELOPE), or an error: the rehearsal runs on no other. */
export async function envelopeId(db) {
  const e = ENVELOPE;
  const rows = (await db.query(
    `select id, account, amount_cents, max_request_cents, max_requests, max_attempts, model, categories, revoked, standing,
            extract(epoch from valid_until - valid_from)::int secs, valid_from <= now() and valid_until > now() live
       from fin.v_approval_limits where provider_account = $1 and categories && $2::text[]`, [LAB_ACCOUNT, [...e.categories]])).rows;
  const ok = rows.length === 1 && ((a) => !a.revoked && !a.standing && a.live && a.account === e.account && Number(a.amount_cents) === e.amountCents
    && Number(a.max_request_cents) === e.maxRequestCents && Number(a.max_requests) === e.maxRequests && Number(a.max_attempts) === e.maxAttempts
    && a.model === MODEL && [...a.categories].sort().join() === [...e.categories].sort().join() && Number(a.secs) === e.days * 86400)(rows[0]);
  if (!ok) throw new Error("no exact, live D680 envelope (one, unrevoked, with the D680 limits)");
  return rows[0].id;
}

export const entitlement = (n, kind = "cardlist") => (kind === "cardlist" ? "ml:" : "mc:") + createHash("sha256").update(`hobbies-c3b-rehearsal:${kind}:${n}`).digest("hex").slice(0, 32);

/** The job for [brief] (always try 1, ordinal 1). Same key forever: a rerun asks the journal, never pays twice. */
export function jobOf(brief, n) {
  const j = { jobId: "", logicalKey: "", category: brief.kind, targetAsset: briefTarget(brief), targetVersion: 1, entitlementRef: entitlement(n, brief.kind),
    history: HISTORY, identityVersion: 1, canonVersion: 1, profile: "std", ordinal: 1, privacy: "ORDINARY", route: ROUTES[brief.kind],
    priority: 3, attempt: 1, brief };
  j.logicalKey = logicalKey(j);
  j.jobId = "job_" + createHash("sha256").update(j.logicalKey).digest("hex").slice(0, 32);
  return j;
}
export const listBrief = (t) => ({ kind: "cardlist", v: 1, fields: { title: t.title, media: t.media } });
export const checkBrief = (t, listJob, draftSha) => ({ kind: "cardcheck", v: 1,
  fields: { title: t.title, media: t.media, draftKey: draftRef(listJob.logicalKey), draftSha } });

/**
 * Review B1: why a request did not run, only when it is one of the gateway's or journal's own fixed sentences (they
 * never carry a brief value); anything else (a provider or network error text) is reported as "other".
 */
export function safeReason(reason) {
  if (typeof reason !== "string") return null;
  if (reason.startsWith("gateway error") || !/^[A-Za-z0-9 ,;.'()_:-]{1,200}$/.test(reason) || TITLES.some((t) => reason.includes(t.title))) return "other";
  return reason;
}

/** Whether an earlier run already touched this key (any try, any state): then it is never asked again. */
async function touched(db, key) {
  const s = (await db.query("select fin.job_status($1) as s", [key])).rows[0].s;
  return (s?.attempts ?? []).length > 0;
}

/** C2-9: names that become equal after the phone's tidying (NFKC, trimmed, spaces collapsed, case folded). */
export function repeatsAfterTidy(names) {
  const seen = new Set(); let n = 0;
  for (const x of names) { const k = String(x).normalize("NFKC").trim().replace(/\s+/g, " ").toLowerCase(); if (seen.has(k)) n++; else seen.add(k); }
  return n;
}

/** Numbers only from a delivered text (never a name): entries, tiers, sources, repeats; or verdicts and agreements. */
export function textNumbers(kind, body) {
  try {
    const t = JSON.parse(body);
    if (kind === "cardlist") {
      const e = t.entries ?? [];
      const tiers = {}; for (const x of e) tiers[x.tier] = (tiers[x.tier] ?? 0) + 1;
      return { entries: e.length, tiers, sources: e.reduce((s, x) => s + (x.sources?.length ?? 0), 0), repeatsAfterTidy: repeatsAfterTidy(e.map((x) => x.name)) };
    }
    const v = t.verdicts ?? [];
    return { verdicts: v.length, agree: v.filter((x) => x.agree === true).length };
  } catch { return { unreadable: true }; }
}

/**
 * Measures each provider call (numbers and states only) and keeps every request in flight, so a late answer after the
 * Gateway's timeout is still waited for. measure.calls = one record per call, in order.
 */
const num = (v) => (v === undefined ? undefined : typeof v === "number" && Number.isFinite(v) ? v : "non-number");
/** Review: only numbers from a provider object reach the public log (its keys, each value a number or "non-number"). */
const plainNums = (o) => (o === undefined ? undefined : o === null || typeof o !== "object" || Array.isArray(o) ? "not an object"
  : Object.fromEntries(Object.keys(o).slice(0, 8).map((k) => [String(k).replace(/[^a-z0-9_]/gi, "").slice(0, 40), num(o[k])])));
export function measuringFetch(fetchImpl = globalThis.fetch) {
  const pending = new Set(), calls = [];
  const f = async (url, init) => {
    const rec = { n: calls.length + 1 }; calls.push(rec);
    // Review A3: the request's own size (the adapter's ownBytes rule) against text_in; search content comes on top.
    try { const q = JSON.parse(init.body); rec.ownBytes = new TextEncoder().encode(q.instructions + q.input + JSON.stringify(q.text?.format ?? {})).length; } catch { rec.ownBytes = null; }
    let done; const tracked = new Promise((r) => { done = r; }); pending.add(tracked);
    const t0 = Date.now();
    try {
      const res = await fetchImpl(url, init);
      rec.ms = Date.now() - t0; rec.status = res.status;
      try {
        const b = await res.clone().json();
        if (res.status === 200) {
          const u = b?.usage ?? {};
          rec.usage = { input: u.input_tokens, cached: u.input_tokens_details?.cached_tokens, output: u.output_tokens,
            reasoning: u.output_tokens_details?.reasoning_tokens, total: u.total_tokens, keys: Object.keys(u).sort(),
            inKeys: Object.keys(u.input_tokens_details ?? {}).sort(), outKeys: Object.keys(u.output_tokens_details ?? {}).sort(),
            cacheWrite: num(u.input_tokens_details?.cache_write_tokens),
            cacheWriteDetails: plainNums(u.input_tokens_details?.cache_write_tokens_details) };
          const kinds = {}; for (const o of b?.output ?? []) kinds[o?.type] = (kinds[o?.type] ?? 0) + 1;
          rec.output = kinds;
          rec.response = b?.status;
          rec.message = (b?.output ?? []).filter((o) => o?.type === "message").map((o) => o.status);
          rec.content = (b?.output ?? []).filter((o) => o?.type === "message").flatMap((o) => (o.content ?? []).map((c) => c?.type));
          // Kept in memory only (never logged): a failed answer is checked again locally and saved encrypted (review A2).
          Object.defineProperty(rec, "raw", { enumerable: false, value: (b?.output ?? []).filter((o) => o?.type === "message")
            .flatMap((o) => (o.content ?? []).filter((c) => c?.type === "output_text").map((c) => c.text)).join("") });
        } else {
          // Only the error's type and code (never its message: it may echo a key tail or the request).
          rec.error = { type: typeof b?.error?.type === "string" ? b.error.type.slice(0, 60) : null, code: typeof b?.error?.code === "string" ? b.error.code.slice(0, 60) : null };
        }
      } catch { rec.unreadable = true; }
      return res;
    } catch (e) {
      rec.ms = Date.now() - t0; rec.network = true;
      throw e;
    } finally {
      setTimeout(() => { pending.delete(tracked); done(); }, 15_000);
    }
  };
  f.pending = pending; f.calls = calls; f.sent = () => calls.length;
  return f;
}

/**
 * lab-send: runs the rehearsal. ctx: { db (fin_gateway), apiKey, fetchImpl (a measuringFetch), fx, env, routes?, keep?, log }.
 * A title whose list was touched by an earlier run is skipped whole (its text is in that run's output). The run goes on
 * after a billed failure (it is data) and stops at the first unclear answer (UNCERTAIN, DEFERRED, REFUSED, OFFLINE):
 * nothing after it is sent. The fake-key call comes last and only when nothing stopped the run.
 */
export async function rehearse(ctx) {
  const part = PART_TITLES[ctx.variant ?? VARIANT];
  if (!part) throw new Error("unknown rehearsal part");
  const approval = await envelopeId(ctx.db);
  const routes = ctx.routes ?? loadRoutes();
  const store = new Map();
  const keepNow = async (sha, b) => { store.set(sha, b); if (ctx.keep) await ctx.keep(sha, b); };
  const storeGet = async (s) => store.get(s) ?? null;
  const log = ctx.log ?? (() => {});
  const approvals = { [ROUTES.cardlist]: approval, [ROUTES.cardcheck]: approval };
  const run = (job, apiKey) => runBatch({ app: APP, history: HISTORY, jobs: [job], wire: 2 }, { db: ctx.db, routes, approvals,
    providerFor: (route, jb, extra) => openaiText(route, jb, extra, { get: async (s) => store.get(s) ?? null, set: keepNow }, { apiKey, fetchImpl: ctx.fetchImpl }),
    store: { get: async (s) => store.get(s) ?? null, set: keepNow }, fx: ctx.fx, worker: "lab-c3b", timeoutMs: 110_000, paidLab: true, env: ctx.env });
  const results = [];
  const step = async (label, kind, job, apiKey) => {
    const before = ctx.fetchImpl.sent();
    const r = (await run(job, apiKey))[0];
    const call = ctx.fetchImpl.sent() > before ? ctx.fetchImpl.calls[ctx.fetchImpl.calls.length - 1] : null;
    const body = r.text?.body ?? null;
    const rec = { label, kind, answer: r.answer, charged: r.charged ?? null, call, numbers: body ? textNumbers(kind, body) : null, sha: r.text?.sha256 ?? null,
      reason: r.answer === "DELIVERED" ? null : safeReason(r.reason) };
    // Review A2: a billed answer that failed the recipe: its problem (the recipe's own fixed words) and the raw text,
    // saved to the encrypted output folder only.
    if (r.answer === "FAILED_OUTPUT" && call?.raw) {
      const extra = kind === "cardcheck" ? { draft: (await storeGet(job.brief.fields.draftSha))?.toString("utf8") ?? "" } : undefined;
      try { rec.problem = safeReason(textFromAnswer(kind, call.raw, extra).problem ?? "passes locally"); } catch { rec.problem = "other"; }
      if (ctx.keep) { const b = Buffer.from(call.raw, "utf8"); await ctx.keep(createHash("sha256").update(b).digest("hex"), b); }
    }
    results.push(rec);
    log(`${label} ${kind}: ${r.answer}${r.charged ? " (billed)" : ""}${call ? `; status ${call.status ?? "none"}, ${call.ms} ms` : "; nothing sent"}${rec.reason ? `; ${rec.reason}` : ""}${rec.problem ? `; recipe: ${rec.problem}` : ""}`);
    return { r, rec };
  };
  const clear = (a) => a === "DELIVERED" || a === "FAILED_OUTPUT";
  await ctx.db.query("select fin.sweep()");
  // Review A1 / B4: the rehearsal runs ONCE. If an earlier run asked anything (finished, stopped or held), nothing is
  // sent now, so a stop stays a stop (a "re-run failed jobs" never sends what came after it).
  const firstKeys = [...part.map((i) => jobOf(listBrief(TITLES[i]), i + 1).logicalKey), jobOf(WRONG_KEY_BRIEF, 0).logicalKey];
  for (const k of firstKeys) if (await touched(ctx.db, k)) {
    log("an earlier run already asked (or stopped); this rehearsal runs once: nothing is sent. Tell Claude.");
    return { results, stopped: true, earlier: true };
  }
  let stopped = false;
  for (const i of part) {
    if (stopped) break;
    const t = TITLES[i], label = `title ${i + 1}`;
    const lj = jobOf(listBrief(t), i + 1);
    const { r } = await step(label, "cardlist", lj, ctx.apiKey);
    if (!clear(r.answer)) { stopped = true; break; }
    if (r.answer !== "DELIVERED") continue;   // a billed failure is data; this title has no list to check
    const { r: c } = await step(label, "cardcheck", jobOf(checkBrief(t, lj, r.text.sha256), i + 1), ctx.apiKey);
    if (!clear(c.answer)) stopped = true;
  }
  if (stopped) log("an unclear answer: the rehearsal stops here (nothing after it is sent; the fake-key call is not made)");
  else {
    await step("fake key", "cardlist", jobOf(WRONG_KEY_BRIEF, 0), FAKE_KEY);
  }
  return { results, stopped };
}

/** The numbers table for the log (one line per call; no names, no text). */
export function summary(results, routes = loadRoutes()) {
  return results.filter((r) => r.call || r.numbers || r.reason).map((r) => {
    const c = r.call ?? {};
    // Review B3: any measured amount above the lab route's own maximum (the money margin may hide it from the journal).
    const max = Object.fromEntries((routes.routes.find((x) => x.id === ROUTES[r.kind])?.dims ?? []).map((d) => [d.name, Number(d.max)]));
    const overMax = [["text_in", c.usage?.input], ["text_out", c.usage?.output], ["web_search", c.output?.web_search_call]]
      .filter(([n, v]) => typeof v === "number" && v > max[n]).map(([n]) => n);
    return `${r.label} ${r.kind}: ${JSON.stringify({ answer: r.answer, charged: r.charged, reason: r.reason, problem: r.problem, status: c.status, ms: c.ms,
      ownBytes: c.ownBytes, usage: c.usage, overMax, output: c.output, response: c.response, message: c.message, content: c.content, error: c.error,
      network: c.network, unreadable: c.unreadable, numbers: r.numbers })}`;
  });
}

/** Review B1: the lab account's money state after the run (numbers and states only). */
export async function moneyState(db) {
  const b = (await db.query("select * from fin.v_balance where account = 'INITIAL/LAB'")).rows[0] ?? {};
  const pick = (k) => (k in b ? String(b[k]) : undefined);
  return { committed_cents: pick("committed_cents"), held_cents: pick("held_cents"), reserved_cents: pick("reserved_cents"), spent_cents: pick("spent_cents"), frozen: pick("frozen") };
}

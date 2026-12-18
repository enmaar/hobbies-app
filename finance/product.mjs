// P4-13a (D154): the product side of the gateway. It takes a phone's JOB BATCH (wire format 1, the same strict format the
// app writes: app/.../generation/GenWire.kt, golden fixture finance/fixtures/p4-13/), runs every job through the ONE
// journal (finance/journal.sql + journal-p4-13.sql) and the gateway (finance/gateway.mjs), and answers with a RESULT
// BATCH. Mock provider only in this batch: a paid route is refused unless the owner approved it (routes.json) AND the run
// is a paid lab run; a Hobbies Test job never reaches a paid provider (also refused inside the journal).
//
// Asking about a job is always safe: a job's logical key has exactly one intent, so asking again (after a restart, a
// restore, a second phone or a repeated callback) returns what the journal already knows and never sends a second time.
import { createHash, randomBytes } from "node:crypto";
import { Buffer } from "node:buffer";   // explicit, so the Deno function (P5-PICa) imports this file unchanged
import { deflateSync } from "node:zlib";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { Gateway } from "./gateway.mjs";
import { MOCK_PROVIDER_ACCOUNT } from "./mock-provider.mjs";
import { requestProblem, APP_ACCOUNT } from "./openai-images.mjs";
import { decodePng, cutoutProblem } from "./png.mjs";
import { isRecipe, RECIPES, briefProblem, briefTarget, textFromAnswer, storedText, textRouteProblem, MAX_TEXT_JOBS, TEXT_MIME, DRAFT_REF_RX } from "./recipes.mjs";

/** The free mock providers (a second one stands in for "another provider" in the outage / fallback tests). */
export const MOCK_ACCOUNTS = Object.freeze([MOCK_PROVIDER_ACCOUNT, "mock-provider-b"]);

const here = dirname(fileURLToPath(import.meta.url));
export const WIRE = 1;
/** P5-PICb2 (D661): wire v2 = every job carries a brief, every result has a `text` slot. A batch is v1 or v2 as a whole. */
export const WIRE2 = 2;
export const APPS = Object.freeze(["com.hobbies.tracker", "com.hobbies.tracker.test"]);
export const TEST_APP = "com.hobbies.tracker.test";
export const MAX_ATTEMPTS = 2;   // D154 (d): at most 2 attempts per job, then only an owner re-queue (next ordinal)
export const ANSWERS = Object.freeze(["DELIVERED", "DEFERRED", "REFUSED", "OFFLINE", "UNCERTAIN", "FAILED_OUTPUT", "CANCELLED"]);

// ------------------------------------------------------------------------------------------------ route table

export function loadRoutes(file = join(here, "routes.json")) { return checkRoutes(JSON.parse(readFileSync(file, "utf8"))); }

export function checkRoutes(t) {
  if (t?.formatVersion !== 1 || !Array.isArray(t.routes)) throw new Error("routes: unsupported format");
  const ids = new Set();
  for (const r of t.routes) {
    if (!/^[a-z0-9-]{3,40}$/.test(r.id ?? "") || ids.has(r.id)) throw new Error("routes: bad or duplicate id " + r.id);
    ids.add(r.id);
    if (!Number.isInteger(r.version) || r.version < 1) throw new Error("routes: bad version in " + r.id);
    if (!/^[a-z]{2,16}$/.test(r.category ?? "") || !/^[a-z0-9-]{1,32}$/.test(r.profile ?? "")) throw new Error("routes: bad category/profile in " + r.id);
    if (typeof r.paid !== "boolean" || typeof r.approved !== "boolean") throw new Error("routes: paid/approved must be booleans in " + r.id);
    if (!r.paid && !MOCK_ACCOUNTS.includes(r.provider_account)) throw new Error("routes: a free route must be a mock in " + r.id);
    if (r.paid && MOCK_ACCOUNTS.includes(r.provider_account)) throw new Error("routes: a mock is never paid in " + r.id);
    if (!Array.isArray(r.dims) || r.dims.length === 0) throw new Error("routes: no billable dimensions in " + r.id);
    for (const d of r.dims) if (!/^[0-9]+(\.[0-9]+)?$/.test(d.price ?? "") || !/^[0-9]+$/.test(d.max ?? "")) throw new Error("routes: unpriced or unbounded dimension in " + r.id);
    // P5-PICb1: a paid route's fixed request is strict (exactly its fields); a free route never carries one.
    if (r.request !== undefined && !r.paid) throw new Error("routes: a free route has no request in " + r.id);
    // P5-PICb2: a recipe route (text) is checked by its recipe; it never carries a fixed request.
    const bad = r.recipe !== undefined ? textRouteProblem(r) : r.paid ? requestProblem(r) : null;
    if (bad) throw new Error("routes: " + bad + " in " + r.id);
  }
  for (const r of t.routes) {
    if (r.fallback === undefined) continue;
    const f = t.routes.find((x) => x.id === r.fallback);
    if (!f || f.category !== r.category || f.profile !== r.profile || f.id === r.id) throw new Error("routes: fallback must be another route for the same category and profile in " + r.id);
  }
  return t;
}

// ------------------------------------------------------------------------------------------------ wire format

const S = (v, re, what) => { if (typeof v !== "string" || !re.test(v)) throw new Error("job batch: bad " + what); return v; };
const I = (v, lo, hi, what) => { if (!Number.isInteger(v) || v < lo || v > hi) throw new Error("job batch: bad " + what); return v; };
export const JOB_FIELDS = ["jobId", "logicalKey", "category", "targetAsset", "targetVersion", "entitlementRef", "history",
  "identityVersion", "canonVersion", "profile", "ordinal", "privacy", "route", "priority", "attempt"];
export const ENT_HASH_RX = /^[0-9a-f]{16}$/;

/** Reads a job batch strictly (every field present, typed, nothing extra): one bad job refuses the whole batch. */
export function parseJobBatch(text) {
  // Review A-F8: a parser message quotes the text around the error; a refusal never repeats any of the batch (D668).
  let b;
  try { b = JSON.parse(text); } catch { throw new Error("job batch: not JSON"); }
  if (b === null || typeof b !== "object" || Array.isArray(b)) throw new Error("job batch: not an object");
  if ((b.formatVersion !== WIRE && b.formatVersion !== WIRE2) || b.kind !== "hobbies-gen-jobs") throw new Error("job batch: unsupported format");
  const v2 = b.formatVersion === WIRE2;
  const fields = v2 ? [...JOB_FIELDS, "brief"] : JOB_FIELDS;
  if (!APPS.includes(b.app)) throw new Error("job batch: unknown app");
  S(b.history, /^h[0-9a-f]{24}$/, "history");
  if (!Array.isArray(b.jobs) || b.jobs.length > 500) throw new Error("job batch: jobs is not a list (at most 500)");
  if (Object.keys(b).sort().join() !== ["app", "formatVersion", "history", "jobs", "kind"].join()) throw new Error("job batch: unexpected fields");
  const seen = new Set();
  const jobs = b.jobs.map((j, i) => {
    if (j === null || typeof j !== "object" || Array.isArray(j)) throw new Error("job batch: job " + i + " is not an object");
    if (Object.keys(j).sort().join() !== [...fields].sort().join()) throw new Error("job batch: job " + i + " has missing or extra fields");
    S(j.jobId, /^job_[0-9a-f]{32}$/, "jobId");
    S(j.category, /^[a-z]{2,16}$/, "category");
    S(j.targetAsset, /^[a-z0-9][a-z0-9._-]{0,127}$/, "targetAsset");
    I(j.targetVersion, 1, 1_000_000, "targetVersion");
    S(j.entitlementRef, /^[A-Za-z0-9:._@/-]{1,200}$/, "entitlementRef");
    // Same rule as the phone (GenRules.problem) and the journal: no ".." in a target or an entitlement (review A-F9).
    if (j.targetAsset.includes("..") || j.entitlementRef.includes("..")) throw new Error("job batch: '..' in a target or entitlement");
    if (j.history !== b.history) throw new Error("job batch: a job from another save history");
    I(j.identityVersion, 0, 999_999, "identityVersion"); I(j.canonVersion, 0, 999_999, "canonVersion");
    S(j.profile, /^[a-z0-9-]{1,32}$/, "profile");
    I(j.ordinal, 1, 999_999, "ordinal");
    S(j.privacy, /^(ORDINARY|PRIVATE)$/, "privacy");
    S(j.route, /^[a-z0-9-]{3,40}$/, "route");
    I(j.priority, 0, 9, "priority"); I(j.attempt, 1, MAX_ATTEMPTS, "attempt");
    // Review A-F10 (D666/D668): a brief job's entitlement is an opaque id, never a readable title (the journal stores it).
    if (v2 && !/^[a-z]{2,12}:[0-9a-f]{16,64}$/.test(j.entitlementRef)) throw new Error("job batch: a brief job's entitlement is an opaque id");
    if (v2) {
      // D662: the brief is strict (grammar, a known recipe, its exact fields) and bound to the money key: the job's
      // category is the brief's kind and its target IS the brief's hash. The problem text never echoes a value (D668).
      const bad = briefProblem(j.brief);
      if (bad) throw new Error("job batch: job " + i + ": " + bad);
      if (j.category !== j.brief.kind) throw new Error("job batch: job " + i + ": the category is not the brief's kind");
      if (j.targetAsset !== briefTarget(j.brief)) throw new Error("job batch: job " + i + ": the target is not this brief");
    }
    if (j.logicalKey !== logicalKey(j)) throw new Error("job batch: logical key does not match the job " + j.jobId);
    if (seen.has(j.logicalKey) || seen.has(j.jobId)) throw new Error("job batch: duplicate job");
    seen.add(j.logicalKey); seen.add(j.jobId);
    return j;
  });
  if (jobs.filter((j) => j.brief).length > MAX_TEXT_JOBS) throw new Error("job batch: at most " + MAX_TEXT_JOBS + " brief jobs a batch");
  return { app: b.app, history: b.history, jobs, wire: b.formatVersion };
}

/** The logical key of one paid try of a job, exactly as the phone builds it (GenKeys.logicalKey). */
export function entitlementHash(ref) { return createHash("sha256").update("hobbies-ent:v1:" + ref, "utf8").digest("hex").slice(0, 16); }
export function logicalKey(j) {
  return `gen:${j.category}:${j.targetAsset}:${entitlementHash(j.entitlementRef)}:${j.history}:${j.identityVersion}:${j.canonVersion}:${j.profile}:t${j.attempt}#${j.ordinal}`;
}

/** The result batch in the version the phone asked in: v1 results have exactly the 8 v1 fields, v2 adds `text`. */
export function resultBatch(results, wire = WIRE) {
  const rows = wire === WIRE2 ? results.map((r) => ({ ...r, text: r.text ?? null })) : results.map(({ text: _text, ...r }) => r);
  return JSON.stringify({ formatVersion: wire === WIRE2 ? WIRE2 : WIRE, kind: "hobbies-gen-results", results: rows }, null, 1);
}

// ------------------------------------------------------------------------------------------------ mock pictures

const CRC_TABLE = (() => { const t = new Uint32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; } return t; })();
function crc32(buf) { let c = 0xffffffff; for (const b of buf) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; }
function chunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type, "ascii"), data]);
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(td));
  return Buffer.concat([len, td, crc]);
}
/** A small solid-colour PNG (the same encoder as the app's MockPng): a real picture the library checks and decodes. */
export function mockPng(seed, w = 64, h = 64) {
  const col = createHash("sha256").update(String(seed)).digest();
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 2; ihdr[10] = 0; ihdr[11] = 0; ihdr[12] = 0;
  const row = Buffer.alloc(1 + w * 3); for (let x = 0; x < w; x++) { row[1 + x * 3] = col[0]; row[2 + x * 3] = col[1]; row[3 + x * 3] = col[2]; }
  const raw = Buffer.concat(Array.from({ length: h }, () => row));
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk("IHDR", ihdr), chunk("IDAT", deflateSync(raw)), chunk("IEND", Buffer.alloc(0))]);
}

/**
 * The product mock provider (free, offline): like finance/mock-provider.mjs, but every answer carries real picture bytes
 * (kept in [store] by SHA-256) so the phone side can check them. Script steps: ok, bad_output (billed, bytes don't match
 * their checksum), charged_failure, free_refusal, timeout (held), down (the provider is unreachable before anything is sent).
 */
export function productMock(model, script = [], store = new Map(), providerAccount = MOCK_PROVIDER_ACCOUNT) {
  const steps = [...script];
  const sent = [];
  const usageLog = [];
  return {
    name: "mock", providerAccount, model, sent, usageLog, store,
    get calls() { return sent.length; },
    async send(req) {
      sent.push(req);
      const step = steps.shift() ?? { kind: "ok" };
      const requestId = "req_" + randomBytes(8).toString("hex");
      const bill = (cost) => usageLog.push({ idemKey: req.idemKey, requestId, cost, currency: "USD", ref: "line_" + randomBytes(8).toString("hex") });
      const png = mockPng(req.idemKey);
      const sha = createHash("sha256").update(png).digest("hex");
      switch (step.kind) {
        case "ok": { const cost = step.cost ?? "0.04"; bill(cost); store.set(sha, png); return { kind: "answer", requestId, usage: { cost, currency: "USD" }, outputSha256: sha }; }
        case "bad_output": bill("0.04"); store.set(sha, Buffer.concat([png.subarray(0, 40), Buffer.from("broken")])); return { kind: "answer", requestId, usage: { cost: "0.04", currency: "USD" }, outputSha256: sha };
        case "charged_failure": bill("0.02"); return { kind: "charged_failure", requestId, usage: { cost: "0.02", currency: "USD" } };
        case "free_refusal": return { kind: "free_refusal", requestId };
        case "timeout": bill("0.04"); throw Object.assign(new Error("timeout"), { code: "TIMEOUT" });
        default: throw new Error("product mock: unknown step " + step.kind);
      }
    },
  };
}

/**
 * P5-PICb2: the free mock TEXT provider (mock routes with a recipe). `forJob(job, extra)` gives the provider for one job;
 * all of them share the script, the sent list and the store. Script steps: ok, bad_output (billed, the text fails its
 * recipe check), charged_failure, free_refusal, timeout (held).
 */
export function textMock(route, script = [], store = new Map()) {
  const steps = [...script];
  const sent = [];
  return {
    sent, store,
    get calls() { return sent.length; },
    forJob(job, extra = {}) {
      return {
        name: "mock", providerAccount: route.provider_account, model: route.model, sent, store,
        get calls() { return sent.length; },
        async send(req) {
          sent.push(req);
          const step = steps.shift() ?? { kind: "ok" };
          const requestId = "req_" + randomBytes(8).toString("hex");
          const usage = { cost: step.cost ?? "0.03", currency: "USD" };
          switch (step.kind) {
            case "ok": {
              const t = textFromAnswer(route.recipe, JSON.stringify(RECIPES[route.recipe].mock(job.brief, extra)), extra);
              if (t.problem) return { kind: "charged_failure", requestId, usage };
              await store.set(t.sha256, t.bytes);
              return { kind: "answer", requestId, usage, outputSha256: t.sha256 };
            }
            case "bad_output": return textFromAnswer(route.recipe, "{\"v\":1}").problem ? { kind: "charged_failure", requestId, usage } : { kind: "answer", requestId, usage };
            case "charged_failure": return { kind: "charged_failure", requestId, usage: { cost: "0.01", currency: "USD" } };
            case "free_refusal": return { kind: "free_refusal", requestId };
            case "timeout": throw Object.assign(new Error("timeout"), { code: "TIMEOUT" });
            default: throw new Error("text mock: unknown step " + step.kind);
          }
        },
      };
    },
  };
}

/**
 * Reads a picture fully (ChatGPT closeout F03: finance/png.mjs decodes and checks the whole file, never the header
 * alone): { mime, width, height, alpha, info } or null for anything that is not a complete, valid PNG.
 */
export function pngInfo(buf) {
  const info = decodePng(buf);
  return info && { mime: "image/png", width: info.width, height: info.height, alpha: info.hasAlpha, info };
}

// ------------------------------------------------------------------------------------------------ the run

const OPEN = Object.freeze(["HELD", "SENDING", "RECEIVED", "RESERVED"]);
const answer = (j, kind, extra = {}) => ({ jobId: j.jobId, logicalKey: j.logicalKey, answer: kind, reason: extra.reason ?? null,
  charged: extra.charged ?? false, intent: extra.intent ?? null, asset: extra.asset ?? null, receipt: extra.receipt ?? null,
  ...(extra.text ? { text: extra.text } : {}) });

/**
 * Runs a parsed job batch. ctx: {
 *   db            pg client as fin_gateway,
 *   routes        loadRoutes() result,
 *   approvals     { routeId: approval id },
 *   providerFor   (route) => provider (productMock for mock routes; a paid adapter only inside a paid lab run),
 *   store         Map sha256 -> bytes the provider delivered,
 *   down          Set of provider accounts that are unreachable right now (an outage known before sending),
 *   fx            { rate, date }: provider currency (USD) per 1 EUR, ECB (the journal's direction, fin.worst_case); null =
 *                 no fresh rate: nothing new is reserved (the job waits, DEFERRED),
 *   worker, paidLab (boolean: an owner-started lab-send run on the lab branch),
 *   paidApp (boolean, P5-PICb1: the in-app function runs with PICTURES_PAID=1 and its key), env (the Gateway's switch env) }
 * Jobs run in priority order (hero, then boss victories, then companion evolutions, then the rest), oldest first.
 */
export async function runBatch(batch, ctx) {
  const out = [];
  // P5-PICb2: per-request state: the one new text send (design check M2).
  ctx = { ...ctx, textSends: new Set() };
  await ctx.db.query("select fin.sweep()");   // ends expired leases first, so an abandoned reservation never blocks a job
  const jobs = [...batch.jobs].sort((a, b) => a.priority - b.priority);   // stable: the phone already orders by age
  for (const j of jobs) {
    try { out.push(await runJob(batch, j, ctx)); }
    catch (e) { out.push(answer(j, "UNCERTAIN", { reason: "gateway error: " + String(e.message).slice(0, 160) })); }
  }
  return out;
}

/** Attempt states whose money is booked (spent): settled from usage/invoice, or disposed by the owner. */
const PAID = Object.freeze(["SETTLED", "DISPOSED"]);

async function status(ctx, key) { return (await ctx.db.query("select fin.job_status($1) as s", [key])).rows[0].s; }

function routeOf(ctx, id) { return ctx.routes.routes.find((r) => r.id === id) ?? null; }

function usable(ctx, batch, r) {
  if (!r || !r.approved) return "no approved route";
  if (r.paid && batch.app === TEST_APP) return "test mode never charges";
  if (r.paid && !ctx.paidLab && !ctx.paidApp) return "a paid route runs only inside an owner-started paid lab run or behind the app's switch";
  // Review B-5: each switch serves only its own provider account (the app's function never builds a lab-key job, and
  // a lab run never a job on the app's account), so no intent is written that its Gateway would then refuse.
  if (r.paid && ctx.paidApp && !ctx.paidLab && r.provider_account !== APP_ACCOUNT) return "this route is not the app's own account";
  if (r.paid && ctx.paidLab && !ctx.paidApp && r.provider_account === APP_ACCOUNT) return "the app's account is never used by a lab run";
  // P5-PICb1: a paid route without a fixed request needs a recipe (P5-PICb2): never reserved or sent from here.
  if (r.paid && !r.request && !r.recipe) return "no recipe yet for this route";
  if (!ctx.approvals?.[r.id]) return "no owner envelope for this route";
  return null;
}

async function deliverFrom(ctx, j, st) {
  // A settled try's picture: its own answer, or one that arrived late (after a timeout, or by callback) and was kept as
  // LATE_ANSWER. Both are this try's result: delivered, never paid for again (review A-F1).
  // SETTLED by usage or invoice, or DISPOSED by the owner (a held try with no invoice): both are paid, so a picture it
  // brought (on time or late) is its result (review round 2, N1).
  const done = st.attempts.filter((a) => PAID.includes(a.state) && (a.output_sha256 || a.late_sha256));
  if (!done.length) return null;
  const a = done[done.length - 1];
  const want = a.output_sha256 || a.late_sha256;
  const r = { intent: st.intent, receipt: { journalSeq: Number(st.receipt.journal_seq), spentCents: Number(st.receipt.spent_cents) } };
  // P5-PICb2 (design check M4): whether this key's result is a text or a picture comes from the route recorded on its
  // intent, never from how it is asked. A text key delivers only to a brief job of its own kind.
  // Review A-F7: a text route that left the table still delivers its booked texts: the key's own category names the kind.
  const kind = routeOf(ctx, st.job?.route)?.recipe ?? (isRecipe(j.category) ? j.category : undefined);
  if (kind || j.brief) return deliverText(ctx, j, st, want, r, kind);
  // P5-PICa: the store may be the gateway's storage bucket (asynchronous); a Map works the same.
  const bytes = await ctx.store.get(want);
  // The provider's bytes must be exactly what it declared and a real picture; otherwise it was billed but is not delivered.
  if (!bytes) return answer(j, "UNCERTAIN", { ...r, reason: "the result's bytes are not here (fetch them again from the provider store)", charged: true });
  const sha = createHash("sha256").update(bytes).digest("hex");
  const info = pngInfo(bytes);
  if (sha !== want || !info) return answer(j, "FAILED_OUTPUT", { ...r, reason: "the provider's picture is damaged", charged: true });
  const route = routeOf(ctx, st.job?.route) ?? {};
  // ChatGPT closeout F03: a route with a fixed request delivers only a picture of exactly the size it asked for, and a
  // transparent-figure route (D318) only a real cut-out: every pixel's alpha rebuilt, the four corners fully clear and
  // a figure present. Otherwise the try was billed but is not delivered (FAILED_OUTPUT, charged): try 2 may run.
  if (route.request) {
    const [w, h] = String(route.request.size).split("x").map(Number);
    if (info.width !== w || info.height !== h) return answer(j, "FAILED_OUTPUT", { ...r, reason: "the picture has the wrong size", charged: true });
  }
  if (route.request?.background === "transparent") {
    const bad = cutoutProblem(info.info);
    if (bad) return answer(j, "FAILED_OUTPUT", { ...r, reason: bad, charged: true });
  }
  return answer(j, "DELIVERED", { ...r, charged: true, asset: { sha256: sha, bytes: bytes.length, mime: info.mime, width: info.width,
    height: info.height, source: "gen:" + sha, provider: route.provider_account ?? null, model: route.model ?? null, promptVersion: 1 } });
}

/**
 * P5-PICb2 (D663): a settled try's TEXT. The recipe checked it once before it was stored and booked (design check M5),
 * so here only what the wire needs is checked: the bytes are the booked ones and are text this wire can carry. The
 * server copy is never acked away; after its 30 days (D303) a booked text is GONE: a final refusal, never a reason for
 * a new paid try by itself (bucket.get answers null only for a confirmed "not found"; any other storage problem throws).
 */
async function deliverText(ctx, j, st, want, r, kind) {
  if (!kind || !j.brief || j.brief.kind !== kind) return answer(j, "REFUSED", { ...r, reason: "this key is not a job of this kind" });
  const bytes = await ctx.store.get(want);
  if (!bytes) return answer(j, "REFUSED", { ...r, charged: true, reason: "the server copy is gone" });
  const sha = createHash("sha256").update(bytes).digest("hex");
  const body = storedText(bytes);
  // Review B-F2: a damaged copy of a booked text is final like a gone one (D663): the phone never moves to a paid try 2
  // by itself for a text that was already delivered once; only the owner's re-queue buys it again.
  if (sha !== want || body === null) return answer(j, "REFUSED", { ...r, reason: "the stored text is damaged", charged: true });
  const route = routeOf(ctx, st.job?.route) ?? {};
  return answer(j, "DELIVERED", { ...r, charged: true, text: { sha256: sha, bytes: bytes.length, mime: TEXT_MIME, body,
    provider: route.provider_account ?? null, model: route.model ?? null, promptVersion: RECIPES[kind].promptVersion } });
}

/**
 * P5-PICb2 (design §4, design check H2): the draft a `cardcheck` job names, from the gateway's OWN bucket, only when it
 * is this title's delivered card list: the draft key is the CANONICAL reference (the try-1 cardlist key, closeout F02:
 * one draft = one spending key, whichever try delivered it) of the same save history whose target is the brief hash of
 * this check's own title and media; the journal booked the checksum for try 1 or try 2 of that list; the bytes hash to
 * it and are a valid list. Anything else is a final refusal before anything is reserved.
 */
async function draftFor(ctx, batch, j) {
  const f = j.brief.fields;
  const m = DRAFT_REF_RX.exec(f.draftKey);
  const gone = { refuse: "the draft is gone or is not this title's" };
  if (!m || m[2] !== batch.history || m[1] !== briefTarget({ kind: "cardlist", v: 1, fields: { title: f.title, media: f.media } })) return gone;
  let booked = false;
  for (const k of [f.draftKey, f.draftKey.replace(/:t1#(\d+)$/, ":t2#$1")]) {
    const s = await status(ctx, k);
    if (s && s.job?.app === batch.app && s.attempts.some((a) => PAID.includes(a.state) && [a.output_sha256, a.late_sha256].includes(f.draftSha))) booked = true;
  }
  if (!booked) return gone;
  const bytes = await ctx.store.get(f.draftSha);
  if (!bytes || createHash("sha256").update(bytes).digest("hex") !== f.draftSha) return gone;
  const draft = storedText(bytes);
  if (draft === null || textFromAnswer("cardlist", draft).problem) return gone;
  return { draft };
}

async function runJob(batch, j, ctx, depth = 0) {
  if (j.privacy !== "ORDINARY") return answer(j, "REFUSED", { reason: "a private job never leaves the phone" });
  // P5-PICb2 (design check M4): a brief job belongs on a recipe route of its own kind and a picture job on a route
  // without a recipe; a mismatch is refused before anything is written, bound or checked as the other kind.
  const named = routeOf(ctx, j.route);
  if (named && (j.brief ? named.recipe !== j.brief.kind : named.recipe !== undefined)) {
    return answer(j, "REFUSED", { reason: "this route is not for this kind of job" });
  }
  // External review F02: a job id names one request forever (across batches); a second phone plans with its own job id.
  // Final closeout F02: the binding is written in the same locked step as the check, before anything else (also when the
  // job only retrieves a result another job id already has), so an accepted id can never later name another request.
  const bound = (await ctx.db.query("select fin.bind_job($1, $2, $3, $4) as b", [j.jobId, j.logicalKey, j.entitlementRef, batch.app])).rows[0].b;
  if (!bound) return answer(j, "REFUSED", { reason: "this job id already names another request" });
  let st = await status(ctx, j.logicalKey);
  if (st) {
    // The key already carries the save history; a restored save or a new phone re-plans the same job under the same key
    // (with its own new job id) and gets what the journal already has: the result, or the failed try to move past.
    if (st.job && st.job.history !== j.history) return answer(j, "REFUSED", { reason: "this key belongs to another save history" });
    const got = await deliverFrom(ctx, j, st);
    // Internal verification V-02: a cancelled try whose held attempt later got its picture and was booked delivers that
    // paid picture (never lost, never paid again); otherwise a cancelled try answers CANCELLED.
    if (st.status === "ABANDONED") return got && got.answer === "DELIVERED" ? got : answer(j, "CANCELLED", { intent: st.intent, reason: "cancelled" });
    if (got && got.answer === "DELIVERED") return got;   // asked again: the same result, nothing sent, nothing charged again
    if (st.attempts.some((a) => OPEN.includes(a.state))) {
      return answer(j, "UNCERTAIN", { intent: st.intent, reason: "an attempt is still open or held; it is never sent again" });
    }
    // This try failed (billed, or refused for free) or never got an attempt: its answer stands. The phone counts the
    // failure and asks for the next try (its own key and intent), at most MAX_ATTEMPTS tries per job.
    if (got) return got;
    // An attempt released before it was ever sent cost nothing and reached no provider: the try is not used up, it
    // simply runs (internal verification M-01). A sent attempt's outcome stands.
    if (st.attempts.some((a) => a.sent)) {
      const charged = st.attempts.some((a) => PAID.includes(a.state));
      return answer(j, "FAILED_OUTPUT", { intent: st.intent, charged, reason: charged ? "this try failed (billed)" : "this try was refused for free" });
    }
  }
  // Try 2 of a job whose try 1 actually delivered a good picture (for example one that arrived late): that picture is
  // the job's result; nothing is paid again (review A-F1). The journal itself refuses try 2 while try 1 is open (A-F2).
  // Final closeout F03: checked before EVERY dispatch of try 2, also when its intent already exists (created earlier,
  // never dispatched); the journal position of this check goes with the reservation (fin.reserve_try), so a try-1
  // picture recorded after this check is never paid over.
  let t1Seen;
  if (j.attempt === 2) {
    const k1 = j.logicalKey.replace(/:t2#(\d+)$/, ":t1#$1");
    const s1 = await status(ctx, k1);
    t1Seen = s1 ? Number(s1.seen_seq) : null;
    const got = s1 && (await deliverFrom(ctx, j, s1));
    if (got && got.answer === "DELIVERED") return got;
    // External review F03: try 1 declared a picture whose bytes are not here (yet): it is being recovered, so try 2
    // waits; it is never paid while try 1 may still be the job's result.
    if (got && got.answer === "UNCERTAIN") return answer(j, "UNCERTAIN", { intent: st?.intent ?? null, reason: "try 1's picture is being recovered; try 2 waits" });
    // P5-PICb2: try 1 delivered a text whose server copy is gone (or this is not its kind): final, never paid over.
    if (got && got.answer === "REFUSED") return got;
  }
  // Choose the route: the job's own, or its approved fallback while the provider is down. Once an intent exists its
  // provider and model are fixed (a provider switch then needs a new job: the owner's re-queue).
  let route = st ? routeOf(ctx, st.job?.route) : routeOf(ctx, j.route);
  if (!route || route.category !== j.category || route.profile !== j.profile) return answer(j, "DEFERRED", { reason: "no approved route for this job" });
  // Review A-F5: the route the INTENT is on decides, not only the one the job names: a job without a brief never runs
  // on a text intent (and the reverse), whatever route name it carries. Nothing is reserved or sent.
  if ((route.recipe ?? null) !== (j.brief?.kind ?? null)) return answer(j, "REFUSED", { intent: st?.intent ?? null, reason: "this route is not for this kind of job" });
  if (ctx.down?.has(route.provider_account)) {
    const fb = !st && route.fallback ? routeOf(ctx, route.fallback) : null;
    if (fb && !ctx.down.has(fb.provider_account) && !usable(ctx, batch, fb)) route = fb;
    else return answer(j, "OFFLINE", { intent: st?.intent ?? null, reason: "the provider is unreachable; the job waits (nothing sent)" });
  }
  const why = usable(ctx, batch, route);
  if (why) return answer(j, why === "test mode never charges" ? "REFUSED" : "DEFERRED", { reason: why });
  // P5-PICb1: no fresh ECB rate = nothing new is reserved (the job waits under its key); never a guessed rate.
  if (!ctx.fx) return answer(j, "DEFERRED", { intent: st?.intent ?? null, reason: "no fresh exchange rate; the job waits" });
  // P5-PICb2: what the recipe needs beside the brief (cardcheck: the draft), found before anything is reserved; and at
  // most ONE new text send per request (design check M2: a web-search answer can take most of the function's time).
  let extra = {};
  if (route.recipe) {
    if (RECIPES[route.recipe].needsDraft) {
      const d = await draftFor(ctx, batch, j);
      if (d.refuse) return answer(j, "REFUSED", { intent: st?.intent ?? null, reason: d.refuse });
      extra = { draft: d.draft };
    }
    // P6-01b (D697): the story check reads the brief it answers (cited facts, speakers, form, reach).
    if (RECIPES[route.recipe].needsBrief) extra = { ...extra, brief: j.brief };
    if (!ctx.textSends.has(j.logicalKey) && ctx.textSends.size >= 1) return answer(j, "DEFERRED", { intent: st?.intent ?? null, reason: "one text request at a time; asked again" });
    ctx.textSends.add(j.logicalKey);
  }
  let intent = st?.intent;
  if (!intent) {
    const job = { job_id: j.jobId, logical_key: j.logicalKey, category: j.category, target_asset: j.targetAsset, history: j.history,
      app: batch.app, entitlement_ref: j.entitlementRef, privacy: j.privacy, profile: j.profile, ordinal: String(j.ordinal), try: String(j.attempt),
      identity_version: String(j.identityVersion), canon_version: String(j.canonVersion) };
    try {
      intent = (await ctx.db.query("select fin.create_job_intent($1, $2, $3, $4, $5) as i",
        [JSON.stringify(job), ctx.approvals[route.id], JSON.stringify(route), ctx.fx.rate, ctx.fx.date])).rows[0].i;
    } catch (e) {
      if (e.code === "23505") return runJob(batch, j, ctx);   // another worker created it first: ask again
      // Try 2 while try 1 has not ended (journal check, A-F2): wait for try 1's answer; never a second paid call.
      if (e.code === "P0413") return answer(j, "UNCERTAIN", { reason: "try 1 has not ended; it is never retried while uncertain" });
      if (e.code === "P0414") return answer(j, "REFUSED", { reason: "this job id already names another request" });
      return answer(j, "DEFERRED", { reason: "the journal refused the job: " + String(e.message).replace(/^.*fin: /, "").slice(0, 160) });
    }
  }
  const provider = ctx.providerFor(route, j, extra);
  const gw = new Gateway({ db: ctx.db, provider, worker: ctx.worker, timeoutMs: ctx.timeoutMs ?? 2000,
    ...(ctx.env ? { env: ctx.env } : {}) });
  if (ctx.beforeDispatch) await ctx.beforeDispatch(j);   // tests only: a deterministic point between the check and the dispatch
  let r = await gw.run(intent, j.attempt === 2 ? { t1Seen } : {});
  // P5-PICb1 (closes the P5-PICa known limit 1): a waiting intent whose rate became too old gets today's rate once (only
  // if none of its attempts was ever sent; the journal decides in one locked step), then reserves under its own key.
  if (r.status === "refused" && r.reason === "exchange rate too old" && depth < 1) {
    const f = (await ctx.db.query("select fin.refresh_intent_fx($1, $2, $3) as f", [intent, ctx.fx.rate, ctx.fx.date])).rows[0].f;
    if (!f.ok) return answer(j, "DEFERRED", { intent, reason: "exchange rate too old; " + String(f.reason).slice(0, 120) });
    r = await gw.run(intent, j.attempt === 2 ? { t1Seen } : {});
  }
  st = await status(ctx, j.logicalKey);
  switch (r.status) {
    case "settled": case "already_done": {
      const got = await deliverFrom(ctx, j, st);
      return got ?? answer(j, "UNCERTAIN", { intent, reason: "settled without a result" });
    }
    case "charged_failure": return answer(j, "FAILED_OUTPUT", { intent, charged: true, reason: "the provider failed (billed)" });
    case "released": return answer(j, "FAILED_OUTPUT", { intent, charged: false, reason: "the provider refused for free" });
    case "deferred": return answer(j, "DEFERRED", { intent, reason: r.reason ?? "not enough budget" });
    case "refused": {
      // External review F01: this try already had its one attempt (another worker ran it while this one waited): the
      // journal's record of that attempt is the answer, never a second attempt.
      // Final closeout F03: try 1's picture arrived after this run looked: look again (it is delivered if it is good).
      if (/one attempt|try 1's picture arrived/.test(r.reason ?? "") && depth < 1) return runJob(batch, j, ctx, depth + 1);
      // Another worker may own this try right now (or just finished it): the journal's state decides, never a resend.
      const got = await deliverFrom(ctx, j, st);
      if (got && got.answer === "DELIVERED") return got;
      if (st.attempts.some((a) => OPEN.includes(a.state))) return answer(j, "UNCERTAIN", { intent, reason: "another worker has this try open; it is never sent twice" });
      if (/attempt limit/.test(r.reason ?? "")) return answer(j, "REFUSED", { intent, reason: r.reason });
      return answer(j, "DEFERRED", { intent, reason: r.reason ?? "refused" });
    }
    case "not_sent": {
      // The journal refused to send (final closeout F03: try 1's picture arrived after the reservation, which was
      // released free; or the approval, freeze or lease changed). Nothing reached the provider: look again once.
      if (depth < 1) return runJob(batch, j, ctx, depth + 1);
      return answer(j, "DEFERRED", { intent, reason: "not sent (the journal refused); asked again later" });
    }
    default: return answer(j, "UNCERTAIN", { intent, reason: "held until it is reconciled (never sent again)" });
  }
}

/**
 * Cancels a job's current try (owner or phone "cancel") in ONE locked journal step (external review F03): a try whose
 * booked attempt already carries its picture is never cancelled (a delivery that won a race stays delivered). Otherwise
 * nothing reserved = nothing to do; reserved but not sent = released; sent = held at worst case until reconciliation (a
 * cancel never assumes "free"). The intent becomes ABANDONED, so asking again answers CANCELLED; a new try needs the
 * owner's re-queue (next ordinal). The answer says exactly what stays booked: held and spent cents.
 * ctx.beforeCancel (tests only) runs right before that one step.
 */
export async function cancelJob(ctx, key) {
  if (ctx.beforeCancel) await ctx.beforeCancel();
  const r = (await ctx.db.query("select fin.cancel_job($1, $2) as r", [key, ctx.worker])).rows[0].r;
  if (!r.cancelled) return { cancelled: false, reason: r.reason, intent: r.intent };
  return { cancelled: true, sent: r.sent, intent: r.intent, heldCents: Number(r.held_cents), spentCents: Number(r.spent_cents) };
}

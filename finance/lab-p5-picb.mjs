// P5-PICb1 rehearsal (D304, D527): the in-app route's product core (runBatch -> Gateway -> journal) with the
// route-driven OpenAI adapter (openai-images.mjs) on the lab twin route `openai-lab-flare-rehearsal`, run by the owner
// from the lab branch. Up to 4 transparent pictures of a fixed generic item (no app data), at most 6 requests (a failed
// try 1 gets one try 2), EUR 0.50 from INITIAL/CREATION, 7 days. The run stops at the first answer that is not a clean
// delivery or a billed failure (nothing is ever re-sent). Every delivered picture is decoded here and its four corners'
// transparency (D318) is reported per picture (the Gateway already refused any PNG without an alpha channel). Never logs the request text, the key or the bytes.
import { createHash } from "node:crypto";
import { Buffer } from "node:buffer";
import { inflateSync } from "node:zlib";
import { runBatch, logicalKey, loadRoutes } from "./product.mjs";
import { openaiImages, LAB_ACCOUNT } from "./openai-images.mjs";

export const ROUTE_ID = "openai-lab-flare-rehearsal";
export const SOURCE = "P5-PICb1 rehearsal (D527)";
export const ENVELOPE = Object.freeze({ account: "INITIAL/CREATION", amountCents: 50, maxRequestCents: 25, maxRequests: 6, maxAttempts: 2, days: 7 });
export const PICTURES = 4;
const HISTORY = "h" + "5b1c0de5b1c0de5b1c0de5b1";   // a fixed, synthetic history: these jobs belong to no save
const APP = "com.hobbies.tracker";                   // the product core refuses paid routes for Hobbies Test

/** lab-admin: writes the D527 envelope once (the owner's exact card words). Refuses a second one. */
export async function approveRehearsal(admin, { ownerWords, source = SOURCE, routes = loadRoutes(), now = new Date() }) {
  if (!ownerWords?.trim()) throw new Error("the owner's exact words are required");
  const route = routes.routes.find((r) => r.id === ROUTE_ID);
  if (!route?.approved || route.provider_account !== LAB_ACCOUNT) throw new Error("the rehearsal route is not approved for the lab account");
  const had = (await admin.query("select count(*)::int n from fin.v_approval where source = $1", [source])).rows[0].n;
  if (had) throw new Error("the rehearsal envelope already exists (D527 authorizes one)");
  const until = new Date(now.getTime() + ENVELOPE.days * 86_400_000);
  return (await admin.query("select fin.approve($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, false) id",
    [ENVELOPE.account, ENVELOPE.amountCents, route.provider_account, route.model, [route.category], ENVELOPE.maxRequestCents,
     ENVELOPE.maxRequests, ENVELOPE.maxAttempts, now, until, ownerWords, source])).rows[0].id;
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

/** Decodes an 8-bit RGBA, non-interlaced PNG far enough to read the alpha of its four corners; null if it can't. */
export function cornersClear(png) {
  try {
    const b = Buffer.from(png);
    if (b.readUInt32BE(0) !== 0x89504e47) return null;
    let off = 8, w = 0, h = 0, ct = -1, depth = 0, interlace = 0; const idat = [];
    while (off + 8 <= b.length) {
      const len = b.readUInt32BE(off), type = b.subarray(off + 4, off + 8).toString("ascii"), data = b.subarray(off + 8, off + 8 + len);
      if (type === "IHDR") { w = data.readUInt32BE(0); h = data.readUInt32BE(4); depth = data[8]; ct = data[9]; interlace = data[12]; }
      else if (type === "IDAT") idat.push(data);
      else if (type === "IEND") break;
      off += 12 + len;
    }
    if (ct !== 6 || depth !== 8 || interlace !== 0 || !w || !h) return null;
    const raw = inflateSync(Buffer.concat(idat)); const bpp = 4, stride = w * bpp;
    const rows = []; let prev = Buffer.alloc(stride);
    for (let y = 0; y < h; y++) {
      const f = raw[y * (stride + 1)]; if (f > 4) return null; const line = Buffer.from(raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1)));
      for (let x = 0; x < stride; x++) {
        const a = x >= bpp ? line[x - bpp] : 0, up = prev[x], c = x >= bpp ? prev[x - bpp] : 0;
        const p = a + up - c, pa = Math.abs(p - a), pb = Math.abs(p - up), pc = Math.abs(p - c);
        const add = f === 0 ? 0 : f === 1 ? a : f === 2 ? up : f === 3 ? ((a + up) >> 1) : (pa <= pb && pa <= pc ? a : pb <= pc ? up : c);
        line[x] = (line[x] + add) & 255;
      }
      rows.push(line); prev = line;
    }
    const alpha = (x, y) => rows[y][x * bpp + 3];
    return [alpha(0, 0), alpha(w - 1, 0), alpha(0, h - 1), alpha(w - 1, h - 1)].every((v) => v === 0);
  } catch { return null; }
}

/**
 * lab-send: runs the rehearsal. ctx: { db (fin_gateway), apiKey, fetchImpl?, fx {rate,date}, approval (id), env (the
 * lab-send env; the Gateway re-checks paidLabAllowed), routes?, log }. Returns { pictures: [{ n, sha, bytes }], results }.
 */
export async function rehearse(ctx) {
  const routes = ctx.routes ?? loadRoutes();
  const route = routes.routes.find((r) => r.id === ROUTE_ID);
  const store = new Map();
  const provider = openaiImages(route, { set: async (sha, b) => { store.set(sha, b); } }, { apiKey: ctx.apiKey, fetchImpl: ctx.fetchImpl });
  const run = (job) => runBatch({ app: APP, history: HISTORY, jobs: [job] }, { db: ctx.db, routes, approvals: { [ROUTE_ID]: ctx.approval },
    providerFor: () => provider, store: { get: async (s) => store.get(s) ?? null, set: async (s, b) => { store.set(s, b); } },
    fx: ctx.fx, worker: "lab-p5-picb", timeoutMs: 110_000, paidLab: true, env: ctx.env });
  const log = ctx.log ?? (() => {});
  const pictures = [], results = [];
  for (let n = 1; n <= PICTURES; n++) {
    let r = (await run(rehearsalJob(n, 1)))[0];
    results.push({ n, attempt: 1, answer: r.answer, charged: r.charged });
    if (r.answer === "FAILED_OUTPUT" && r.charged) {
      r = (await run(rehearsalJob(n, 2)))[0];
      results.push({ n, attempt: 2, answer: r.answer, charged: r.charged });
    }
    if (r.answer !== "DELIVERED") { log(`picture ${n}: ${r.answer}; the rehearsal stops here (nothing is re-sent)`); break; }
    const bytes = store.get(r.asset.sha256);
    const clear = bytes ? cornersClear(bytes) : null;
    log(`picture ${n}: delivered, ${r.asset.width}x${r.asset.height}, corners transparent: ${clear === true ? "yes" : "NO"}`);
    pictures.push({ n, sha: r.asset.sha256, bytes, cornersClear: clear === true });
  }
  return { pictures, results };
}

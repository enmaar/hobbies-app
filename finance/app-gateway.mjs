// P5-PICa (D300-D306, design master-kit/reports/P5-PIC_design.md §2-§5): the in-app picture gateway's core.
//
// One plain module, web-standard only (Request/Response, WebCrypto) plus the shared product core (product.mjs, the same
// money and queue rules the lab runner uses). Everything that touches the outside is injected: the journal connection
// (logged in as fin_app_gateway), the provider, the storage bucket and the login check. The Deno function
// (supabase/functions/pictures-gateway) and the Node/Deno tests import it unchanged. P5-PICb1: a paid route runs only
// when the function says so (deps.paidApp: PICTURES_PAID=1 + its own key) AND the route is owner-approved with a fixed
// request (no phone text until P5-PICb2's recipes); the exchange rate comes from ECB each day (deps.fxNow), never a default.
//
// Who may ask: the owner's login (OWNER_USER_ID) AND a request signed by the real app's own install key (an Android
// Keystore key whose public half the owner registered once as the APP_INSTALL_KEY secret). The web version and the
// Claude connector share the login but have no install key; Hobbies Test is never registered (closes P4-13a A-F4).
// Nothing here logs a prompt, picture bytes, a key, a token or a signed link.
import { parseJobBatch, runBatch, resultBatch, cancelJob } from "./product.mjs";
import { isRecipe } from "./recipes.mjs";

export const REAL_APP = "com.hobbies.tracker";
export const MAX_BODY = 1024 * 1024;         // a full job batch (500 jobs, GenWire.MAX_JOBS) is about 300 KB
export const SKEW_MS = 5 * 60 * 1000;        // a signed request is accepted within 5 minutes of its own time
export const LINK_SECONDS = 300;             // D305: a signed download link lives 5 minutes and is never stored
export const KEEP_DAYS = 30;                 // D303: a server copy lives until the phone has it in a backup, at most 30 days
export const SIG_PREFIX = "hobbies-pictures:v1";
export const ACTIONS = Object.freeze(["ask", "status", "ack", "cancel", "raise", "budget"]);
const SHA_RX = /^[0-9a-f]{64}$/;
const KEY_RX = /^gen:[a-z]{2,16}:[a-z0-9][a-z0-9._-]{0,127}:[0-9a-f]{16}:h[0-9a-f]{24}:[0-9]{1,6}:[0-9]{1,6}:[a-z0-9-]{1,32}:t[12]#[0-9]{1,6}$/;
const NONCE_RX = /^[A-Za-z0-9_-]{16,64}$/;
const MONTH_RX = /^[0-9]{4}-(0[1-9]|1[0-2])$/;

const enc = new TextEncoder();
const hex = (buf) => [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
export async function sha256Hex(bytes) { return hex(await crypto.subtle.digest("SHA-256", bytes)); }
function b64ToBytes(s) { const bin = atob(s); const out = new Uint8Array(bin.length); for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i); return out; }

/** The text a phone signs: prefix, its own time, a random nonce and the SHA-256 of the exact body bytes. */
export function canonical(time, nonce, bodySha) { return `${SIG_PREFIX}\n${time}\n${nonce}\n${bodySha}`; }

/** An ASN.1 DER ECDSA signature (what Android's SHA256withECDSA writes) as the 64-byte r||s WebCrypto verifies. */
export function derToRaw(der) {
  const d = der instanceof Uint8Array ? der : new Uint8Array(der);
  if (d.length < 8 || d[0] !== 0x30 || d[1] !== d.length - 2 || d[2] !== 0x02) throw new Error("bad signature");
  const rl = d[3]; const r = d.subarray(4, 4 + rl);
  if (d[4 + rl] !== 0x02) throw new Error("bad signature");
  const sl = d[5 + rl]; const s = d.subarray(6 + rl, 6 + rl + sl);
  if (6 + rl + sl !== d.length || rl < 1 || sl < 1 || rl > 33 || sl > 33) throw new Error("bad signature");
  const fit = (x) => { let v = x; while (v.length > 32 && v[0] === 0) v = v.subarray(1); if (v.length > 32) throw new Error("bad signature"); const o = new Uint8Array(32); o.set(v, 32 - v.length); return o; };
  const out = new Uint8Array(64); out.set(fit(r), 0); out.set(fit(s), 32);
  return out;
}

/** True only when [headers] carry a fresh signature of [raw] by the registered install key (SPKI, base64). */
export async function verifyInstall(headers, raw, spkiB64, now) {
  if (!spkiB64) return false;
  const time = headers.get("x-hobbies-time") ?? "";
  const nonce = headers.get("x-hobbies-nonce") ?? "";
  const sig = headers.get("x-hobbies-signature") ?? "";
  if (!/^[0-9]{10,16}$/.test(time) || !NONCE_RX.test(nonce) || !/^[A-Za-z0-9+/=]{16,200}$/.test(sig)) return false;
  if (Math.abs(now - Number(time)) > SKEW_MS) return false;
  try {
    const key = await crypto.subtle.importKey("spki", b64ToBytes(spkiB64), { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
    const msg = enc.encode(canonical(time, nonce, await sha256Hex(raw)));
    return await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, key, derToRaw(b64ToBytes(sig)), msg);
  } catch { return false; }
}

const json = (status, body) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json", "cache-control": "no-store" } });
const refuse = (status, why) => json(status, { error: why });

/** The month's read-out (D132/D133 notices: EUR 8 notice, the raise question when EUR 10 is full). Amounts only. */
export async function budget(db) {
  const n = (await db.query("select fin.app_budget() as n")).rows[0].n;
  if (!n.open) return { month: n.month, open: false };
  return { month: n.month, open: true, frozen: n.frozen, ceilingCents: Number(n.ceiling_cents), committedCents: Number(n.committed_cents),
    usableLeftCents: Number(n.usable_left_cents), spentCents: Number(n.spent_cents), reservedCents: Number(n.reserved_cents),
    heldCents: Number(n.held_cents), otherCents: Number(n.other_cents), notice8: n.notice_8, askRaise: n.ask_raise_at_10, raised: n.raised,
    raised80: n.raised_80, raised100: n.raised_100, maxMonthCents: Number(n.max_month_cents), offers: [1200, 1500, 2000].filter((c) => c > Number(n.ceiling_cents)) };
}

/** The sha256 of every picture a logical key's try delivered (on time or late), from the journal. */
async function deliveredShas(db, key) {
  const st = (await db.query("select fin.job_status($1) as s", [key])).rows[0].s;
  if (!st) return { st: null, shas: [] };
  const shas = st.attempts.filter((a) => ["SETTLED", "DISPOSED"].includes(a.state)).flatMap((a) => [a.output_sha256, a.late_sha256]).filter(Boolean);
  return { st, shas };
}

/**
 * Handles one request. deps = {
 *   db            pg-like client logged in as fin_app_gateway,
 *   routes, approvals, providerFor, worker, timeoutMs   (product.mjs runBatch context),
 *   fxNow         async () -> { rate, date } | null   (P5-PICb1: today's ECB rate; null = jobs wait, nothing reserved),
 *   paidApp       boolean (P5-PICb1: PICTURES_PAID=1 and the function holds its key), gatewayEnv (the Gateway's switch env),
 *   bucket        { get(sha) -> bytes|null, put(sha, bytes), remove(sha), signedUrl(sha, seconds) -> url, expired(days) -> [sha] },
 *   userOf        async (bearer token) -> user id | null   (the login check),
 *   env           { OWNER_USER_ID, PICTURES_ENABLED, APP_INSTALL_KEY },
 *   now           () -> ms,
 *   log           (safe line) -> void }
 */
export async function handle(req, deps) {
  const log = deps.log ?? (() => {});
  try {
    if (req.method !== "POST") return refuse(405, "POST only");
    // Off switch (design §3): the secret PICTURES_ENABLED=0 stops every action at once, server-side.
    if (deps.env.PICTURES_ENABLED !== "1") return refuse(503, "pictures are switched off");
    const declared = Number(req.headers.get("content-length") ?? "0");
    if (declared > MAX_BODY) return refuse(413, "request too large");
    const raw = new Uint8Array(await req.arrayBuffer());
    if (raw.length > MAX_BODY) return refuse(413, "request too large");
    const auth = req.headers.get("authorization") ?? "";
    const token = /^Bearer [A-Za-z0-9._-]{20,4096}$/.test(auth) ? auth.slice(7) : null;
    const user = token ? await deps.userOf(token).catch(() => null) : null;
    if (!user || !deps.env.OWNER_USER_ID || user !== deps.env.OWNER_USER_ID) { log("refused: not the owner's login"); return refuse(401, "not the owner's login"); }
    if (!(await verifyInstall(req.headers, raw, deps.env.APP_INSTALL_KEY, deps.now()))) { log("refused: no registered install key"); return refuse(403, "this install is not registered"); }
    let body;
    try { body = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(raw)); } catch { return refuse(400, "not JSON"); }
    if (body === null || typeof body !== "object" || !ACTIONS.includes(body.action)) return refuse(400, "unknown action");
    const db = deps.db;
    // Each request first ends expired leases and deletes server copies past the D303 limit (no scheduler, design §5).
    await housekeeping(deps, log);
    switch (body.action) {
      case "ask": {
        if (Object.keys(body).sort().join() !== "action,batch" || typeof body.batch !== "string") return refuse(400, "bad ask");
        let batch;
        try { batch = parseJobBatch(body.batch); } catch (e) { return refuse(400, String(e.message).slice(0, 120)); }
        // Only the real app buys pictures here: Hobbies Test is never registered, and never charges (P4-13a rule).
        if (batch.app !== REAL_APP) { log("refused: not the real app"); return refuse(403, "only the real app uses this gateway"); }
        // P5-PICb1: a paid route only behind the function's switch (paidApp); the lab flag never comes from here.
        const fx = deps.fxNow ? await deps.fxNow().catch(() => null) : (deps.fx ?? null);
        const ctx = { db, routes: deps.routes, approvals: deps.approvals, providerFor: deps.providerFor, fx,
          worker: deps.worker ?? "app-gateway", timeoutMs: deps.timeoutMs ?? 110_000, paidLab: false, paidApp: deps.paidApp === true,
          ...(deps.gatewayEnv ? { env: deps.gatewayEnv } : {}),
          store: { get: (sha) => deps.bucket.get(sha), set: (sha, b) => deps.bucket.put(sha, b) } };
        const results = await runBatch(batch, ctx);
        log(`ask: ${results.length} job(s): ` + results.map((r) => r.answer).join(","));
        return json(200, { results: resultBatch(results, batch.wire), budget: await budget(db) });
      }
      case "status": {
        // A 5-minute signed link to a delivered picture's server copy, only for a sha the journal booked for this key.
        if (!KEY_RX.test(body.logicalKey ?? "") || !SHA_RX.test(body.sha256 ?? "")) return refuse(400, "bad status");
        const { shas } = await deliveredShas(db, body.logicalKey);
        if (!shas.includes(body.sha256)) return refuse(404, "no such picture for this job");
        // P5-PICb1 (closes the P5-PICa known limit 2): a gone copy names its picture, so a phone that lost its queue table
        // still repairs it from the backup folder by hash (the journal keeps only the hash; never a paid try).
        if (!(await deps.bucket.exists(body.sha256))) return json(410, { error: "the server copy is gone", gone: true, sha256: body.sha256 });
        return json(200, { url: await deps.bucket.signedUrl(body.sha256, LINK_SECONDS), seconds: LINK_SECONDS });
      }
      case "ack": {
        // D303: the phone confirms once the picture is READY and copied into a backup at least once; the copy goes.
        if (!KEY_RX.test(body.logicalKey ?? "") || !SHA_RX.test(body.sha256 ?? "")) return refuse(400, "bad ack");
        // P5-PICb2 (D663, review A-F1): a text is never acked. Its server copy stays its 30 days (a restore, a new phone
        // and the second check read it again), whoever asks. A text key's category is its recipe.
        if (isRecipe(body.logicalKey.split(":")[1])) return refuse(409, "a text is never acked");
        const { shas } = await deliveredShas(db, body.logicalKey);
        if (!shas.includes(body.sha256)) return refuse(404, "no such picture for this job");
        await deps.bucket.remove(body.sha256);
        log("ack: server copy removed");
        return json(200, { acked: true });
      }
      case "cancel": {
        if (!KEY_RX.test(body.logicalKey ?? "")) return refuse(400, "bad cancel");
        const r = await cancelJob({ db, worker: deps.worker ?? "app-gateway" }, body.logicalKey);
        return json(200, { cancelled: r.cancelled, reason: r.reason ?? null, sent: r.sent ?? false, nothing: r.cancelled && !r.intent,
          delivered: !r.cancelled && /picture/.test(r.reason ?? "") });
      }
      case "raise": {
        // D306: this month only (database clock), EUR 12/15/20, a tap at most 10 minutes old.
        if (!Number.isInteger(body.newTotalCents) || !MONTH_RX.test(body.shownMonth ?? "") || !Number.isInteger(body.tapAt)) return refuse(400, "bad raise");
        try {
          await db.query("select fin.app_month_raise($1, $2, to_timestamp($3 / 1000.0), $4)", [body.newTotalCents, body.shownMonth, body.tapAt, "in-app pop-up"]);
        } catch (e) {
          const why = String(e.message ?? "").replace(/^.*fin: /, "").slice(0, 120);
          log("raise refused");
          return json(409, { error: why, budget: await budget(db) });
        }
        log("raise: month cap raised by the owner's tap");
        return json(200, { raised: true, budget: await budget(db) });
      }
      case "budget": return json(200, { budget: await budget(db) });
    }
    return refuse(400, "unknown action");
  } catch (e) {
    log("error: " + String(e?.code ?? e?.name ?? "unknown"));
    return refuse(500, "gateway error");
  }
}

async function housekeeping(deps, log) {
  await deps.db.query("select fin.sweep()");
  const old = await deps.bucket.expired(KEEP_DAYS).catch(() => []);
  for (const sha of old) if (SHA_RX.test(sha)) await deps.bucket.remove(sha).catch(() => {});
  if (old.length) log(`housekeeping: ${old.length} server copy(ies) past ${KEEP_DAYS} days removed`);
}

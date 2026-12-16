// P5-PICb1 (D525, plan §3.3): the route-driven OpenAI image adapter of the product gateway (the in-app route and its lab
// rehearsal twin). Unlike the P4-10 lab adapter (fixed lab maxima, files on disk), everything comes from the approved
// route: model, request (size, quality, background, the fixed request text of a recipe-less route), the billable
// maxima and the provider account. It is accepted by finance/gateway.mjs only behind its switch (in-app: PICTURES_PAID=1
// with a key; lab: an owner-started lab-send run), and only for a route that carries a fixed `request` (P5-PICb1 has no
// phone text at all; recipes and the phone's brief are P5-PICb2).
//
// The picture is written to the store (the private bucket) BEFORE the answer is recorded: if every write fails, the
// answer is reported as a billed failure, so the try is settled as charged and try 2 may run (design check F8); a paid
// picture is never left "bytes not here" forever. Nothing here logs the request text, a key, the bytes or a link.
import { createHash } from "node:crypto";
import { Buffer } from "node:buffer";

export const APP_ACCOUNT = "openai:hobbies-app";
export const LAB_ACCOUNT = "openai:hobbies-lab";
export const ACCOUNTS = Object.freeze([APP_ACCOUNT, LAB_ACCOUNT]);
const SIZES = Object.freeze(["1024x1024", "1024x1536", "1536x1024"]);
const QUALITIES = Object.freeze(["low", "medium", "high"]);
const DIMS = Object.freeze(["text_in", "image_in", "image_out"]);

/** Checks a paid route's fixed request (strict: exactly these fields). Returns the problem or null. */
export function requestProblem(route) {
  const q = route?.request;
  if (q === undefined) return null;   // no fixed request = a route that needs a recipe (P5-PICb2): never sent from here
  if (q === null || typeof q !== "object" || Array.isArray(q)) return "request is not an object";
  if (Object.keys(q).sort().join() !== "background,prompt,quality,size") return "request has missing or extra fields";
  if (!SIZES.includes(q.size) || !QUALITIES.includes(q.quality) || !["transparent", "opaque"].includes(q.background)) return "request size, quality or background not allowed";
  if (typeof q.prompt !== "string" || !/^[\x20-\x7e]{1,1500}$/.test(q.prompt)) return "request text must be 1-1500 printable ASCII characters";
  const max = Object.fromEntries((route.dims ?? []).map((d) => [d.name, Number(d.max)]));
  if (route.dims?.length !== 3 || DIMS.some((n) => !Number.isInteger(max[n]))) return "a paid image route declares exactly text_in, image_in, image_out";
  // At most one character per declared text token (P4-10 review F4: a real upper bound, not a guess).
  if (q.prompt.length > max.text_in) return "request text longer than the declared text maximum";
  return null;
}

/** Exact decimal cost (USD, 9 places) from an answer's usage at the route's own prices; null when not attributable. */
export function costFromUsage(route, u) {
  if (!u || typeof u !== "object") return null;
  const d = u.input_tokens_details ?? {};
  const t = Number(d.text_tokens), i = Number(d.image_tokens), o = Number(u.output_tokens);
  if (![t, i, o].every((n) => Number.isInteger(n) && n >= 0)) return null;
  if (u.input_tokens !== undefined && Number(u.input_tokens) !== t + i) return null;
  const od = u.output_tokens_details;
  if (od && typeof od === "object" && Object.entries(od).some(([k, v]) => k !== "image_tokens" && Number(v) !== 0)) return null;
  const price = Object.fromEntries(route.dims.map((x) => [x.name, x.price]));
  // integer nano-dollars per token from the route's decimal prices (no floating point)
  const nano = (p) => { const [w, f = ""] = String(p).split("."); return BigInt(w) * 1_000_000_000n + BigInt((f + "000000000").slice(0, 9)); };
  const total = BigInt(t) * nano(price.text_in) + BigInt(i) * nano(price.image_in) + BigInt(o) * nano(price.image_out);
  const s = total.toString().padStart(10, "0");
  return `${s.slice(0, -9)}.${s.slice(-9)}`;
}

/**
 * route: an approved paid route with a fixed `request`; store: { set(sha, bytes) } (awaited; the bucket).
 * opts: { apiKey, fetchImpl, storeTries = 3 }.
 * @param {any} route
 * @param {{ set: (sha: string, bytes: Uint8Array) => any }} store
 * @param {{ apiKey?: string, fetchImpl?: typeof fetch, storeTries?: number }} [opts]
 */
export function openaiImages(route, store, { apiKey, fetchImpl = globalThis.fetch, storeTries = 3 } = {}) {
  if (!apiKey || apiKey.length < 20) throw new Error("openai: no key for this route");
  if (!route?.paid || !ACCOUNTS.includes(route.provider_account)) throw new Error("openai: not a paid OpenAI route");
  if (!route.request) throw new Error("openai: this route has no request yet (recipes are P5-PICb2)");
  const bad = requestProblem(route);
  if (bad) throw new Error("openai: " + bad);
  const maxima = Object.fromEntries(route.dims.map((d) => [d.name, Number(d.max)]));
  const sent = [];
  return {
    name: "openai-images",
    providerAccount: route.provider_account,
    model: route.model,
    sent,
    get calls() { return sent.length; },
    async send(req) {
      // Review B-4: a mismatch is found before anything leaves: nothing was sent, so it is a documented free refusal
      // (the Gateway releases the reservation in one locked step), never a hold at the worst case.
      if (req.model !== route.model) return { kind: "free_refusal", requestId: null };
      for (const [k, v] of Object.entries(maxima)) if (Number(req.maxima?.[k]) !== v) return { kind: "free_refusal", requestId: null };
      sent.push({ idemKey: req.idemKey });
      let res;
      try {
        res = await fetchImpl("https://api.openai.com/v1/images/generations", {
          method: "POST",
          headers: { Authorization: `Bearer ${apiKey}`, "Content-Type": "application/json", "Idempotency-Key": req.idemKey },
          body: JSON.stringify({ model: route.model, prompt: route.request.prompt, size: route.request.size, quality: route.request.quality,
            background: route.request.background, output_format: "png", n: 1 }) });
      } catch {
        throw Object.assign(new Error("network failure"), { code: "UNKNOWN" });   // may have reached OpenAI: never "free"
      }
      const requestId = res.headers?.get?.("x-request-id") ?? null;
      let body = null;
      try { body = await res.json(); } catch { body = null; }
      if (!res.ok) {
        // Any refusal (a moderation refusal too) is held at its worst case until reconciliation (D135, unchanged).
        throw Object.assign(new Error(`provider status ${res.status}`), { code: "UNKNOWN", status: res.status,
          errorCode: typeof body?.error?.code === "string" ? body.error.code.slice(0, 60) : null });
      }
      if (!requestId) throw Object.assign(new Error("answer without a request id"), { code: "UNKNOWN" });
      const cost = costFromUsage(route, body?.usage);
      const usage = cost === null ? null : { cost, currency: "USD" };
      const b64 = body?.data?.[0]?.b64_json;
      if (typeof b64 !== "string" || !b64.length) return { kind: "charged_failure", requestId, usage };
      const png = Buffer.from(b64, "base64");
      const sha = createHash("sha256").update(png).digest("hex");
      for (let k = 1; k <= storeTries; k++) {
        try { await store.set(sha, png); return { kind: "answer", requestId, usage, outputSha256: sha }; }
        catch { /* bounded retry; the bytes exist only in this answer */ }
      }
      // Every write failed: the picture can't be delivered later (OpenAI keeps no copy): a billed failure, try 2 may run.
      return { kind: "charged_failure", requestId, usage, reason: "the picture could not be stored" };
    },
  };
}

/** The in-app switch (mirrors paidLabAllowed): the function runs with PICTURES_PAID=1 and holds its own key. */
export function paidAppAllowed(env) {
  return env?.PICTURES_PAID === "1" && typeof env.OPENAI_API_KEY === "string" && env.OPENAI_API_KEY.length >= 20;
}
